/*
 * Copyright 2024 - 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package st.orm.core.template.impl;

import static java.util.Comparator.comparingInt;
import static java.util.Objects.requireNonNull;
import static st.orm.core.template.IntegrityFailure.Kind.CHECK;
import static st.orm.core.template.IntegrityFailure.Kind.FOREIGN_KEY;
import static st.orm.core.template.IntegrityFailure.Kind.REFERENCED;
import static st.orm.core.template.impl.ObjectMapperFactory.nullableHint;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import st.orm.Data;
import st.orm.IntegrityViolation;
import st.orm.IntegrityViolation.Check;
import st.orm.IntegrityViolation.ForeignKey;
import st.orm.IntegrityViolation.Length;
import st.orm.IntegrityViolation.NotNull;
import st.orm.IntegrityViolation.NumericRange;
import st.orm.IntegrityViolation.Referenced;
import st.orm.IntegrityViolation.Unique;
import st.orm.IntegrityViolationException;
import st.orm.Metamodel;
import st.orm.SqlTemplateException;
import st.orm.core.template.Column;
import st.orm.core.template.IntegrityFailure;
import st.orm.core.template.IntegrityFailure.Kind;
import st.orm.core.template.Model;
import st.orm.core.template.SqlDialect;
import st.orm.core.template.SqlFailureClassifier;
import st.orm.core.template.impl.DatabaseSchema.DbForeignKey;
import st.orm.core.template.impl.DatabaseSchema.DbIndex;
import st.orm.core.template.impl.DatabaseSchema.DbUniqueKey;
import st.orm.spi.SqlOperation;

/**
 * Reports a value that breaks a rule of its table in terms of the entity.
 *
 * <p>A failure the database reported is classified by the dialect's {@link SqlFailureClassifier}, which reads
 * the kind of rule and the names the error carries, and resolved here to the entity's fields: a column the error
 * names is looked up in the model, a constraint it names in the schema loaded at startup. No metadata is read here.
 * Where the schema is not loaded, or the template runs on a connection rather than a data source, a violation keeps
 * the names the error carries, and a constraint resolves to no field.</p>
 *
 * @since 1.16
 */
public final class IntegrityViolations {

    private static final Logger LOGGER = LoggerFactory.getLogger("st.orm.validation");

    private final SqlFailureClassifier classifier;
    private final @Nullable DataSource dataSource;
    private final @Nullable ModelBuilder modelBuilder;

    /**
     * Creates the resolution for a template.
     *
     * @param dialect the dialect whose classifier reads the failures.
     * @param dataSource the data source whose loaded schema resolves a constraint to its fields, or {@code null} for
     *                   a template without one.
     * @param modelBuilder the models of the entities, or {@code null} when no entity is known.
     */
    public IntegrityViolations(SqlDialect dialect, @Nullable DataSource dataSource, @Nullable ModelBuilder modelBuilder) {
        this.classifier = requireNonNull(dialect.sqlFailureClassifier(), "sqlFailureClassifier");
        this.dataSource = dataSource;
        this.modelBuilder = modelBuilder;
    }

    /**
     * Creates the resolution for a failure that names no entity, such as the failure of a commit: the violation
     * carries the kind of rule and the names the error carries, and no field.
     *
     * @param dialect the dialect whose classifier reads the failures.
     * @return the resolution.
     */
    public static IntegrityViolations of(SqlDialect dialect) {
        return new IntegrityViolations(dialect, null, null);
    }

    /**
     * Returns the failure as an {@link IntegrityViolationException} when the classifier recognises an error in its
     * chain as an integrity violation, and the failure itself otherwise. The chain is walked through the causes and,
     * for each {@code SQLException}, the next exceptions a driver chains to it; the first error classified decides.
     *
     * @param failure the failure a statement or a commit reported.
     * @param operation the operation the failure belongs to.
     * @param upsert whether the statement inserts a row or updates the one that exists, whatever its operation.
     * @param type the entity type the statement writes, or {@code null} when it writes none.
     * @return the integrity violation, with the failure as its cause, or the failure.
     */
    public Throwable translate(Throwable failure, SqlOperation operation, boolean upsert,
                               @Nullable Class<? extends Data> type) {
        if (failure instanceof IntegrityViolationException) {
            return failure;
        }
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = failure; cause != null && visited.add(cause); cause = cause.getCause()) {
            if (cause instanceof SQLException sqlException) {
                SQLException next = sqlException;
                do {
                    Optional<IntegrityFailure> classified;
                    try {
                        classified = classifier.integrityFailure(next);
                    } catch (RuntimeException classificationFailure) {
                        // Never let classification mask the original exception; it travels along with it.
                        failure.addSuppressed(classificationFailure);
                        return failure;
                    }
                    if (classified.isPresent()) {
                        var violation = resolve(classified.get(), operation, upsert, type);
                        return new IntegrityViolationException(
                                "%s refused by the database: %s".formatted(describe(operation), describe(violation)),
                                List.of(violation), failure);
                    }
                    next = next.getNextException();
                } while (next != null && visited.add(next));
            }
        }
        return failure;
    }

    private static String describe(SqlOperation operation) {
        return switch (operation) {
            case INSERT -> "Insert";
            case UPDATE -> "Update";
            case DELETE -> "Delete";
            default -> "Write";
        };
    }

    /**
     * Resolves the names a failure carries to the entity's fields.
     */
    private IntegrityViolation resolve(IntegrityFailure failure, SqlOperation operation, boolean upsert,
                                       @Nullable Class<? extends Data> type) {
        Model<?, ?> model = model(type);
        if (model == null) {
            return violation(failure.kind(), failure.constraint(), failure.table(), type, List.of());
        }
        String table = failure.table();
        String constraint = failure.constraint();
        boolean insertsOnly = operation == SqlOperation.INSERT && !upsert;
        var schema = constraint == null || failure.kind() == CHECK ? null : schema(model.schema());
        Kind kind = failure.kind();
        if (kind == FOREIGN_KEY && (operation == SqlOperation.DELETE
                || (!insertsOnly && table != null && refersToRow(table, constraint, model.name(), schema)))) {
            // A delete breaks no foreign key of the row itself, and an insert no reference to it. For any other
            // operation the table the error names tells.
            kind = REFERENCED;
        }
        List<Metamodel<?, ?>> fields = List.of();
        if (!failure.columns().isEmpty()) {
            fields = fieldsOf(model, failure.columns());
        } else if (failure.primaryKey()) {
            fields = model.columns().stream().filter(Column::primaryKey).map(IntegrityViolations::field).toList();
        } else if (schema != null) {
            fields = fieldsOf(model, constrainedColumns(schema, model.name(), constraint, kind));
            if (table == null && (kind == REFERENCED || (kind == FOREIGN_KEY && fields.isEmpty() && !insertsOnly))) {
                // The constraint can belong to a table that references this one: the row is still referenced. Where
                // several tables hold a constraint of the same name, none of them is certain to be the one.
                var referencing = referencingTables(schema, model.name(), constraint);
                if (!referencing.isEmpty()) {
                    kind = REFERENCED;
                    if (referencing.size() == 1) {
                        table = referencing.getFirst();
                    }
                }
            }
        }
        if (schema != null && fields.isEmpty() && kind != REFERENCED) {
            // The database named a constraint the loaded schema does not know: a misread name, or a constraint added
            // since the load. Either way the violation resolves to no field, which is worth a word to a developer.
            LOGGER.debug("Constraint {} reported for {} is not known for table {}; the violation resolves to no field.",
                    constraint, type.getSimpleName(), model.name());
        }
        if (table == null && kind != REFERENCED) {
            table = model.name();
        }
        return violation(kind, constraint, table, type, fields);
    }

    /**
     * Returns whether the foreign key an error names is one that references a row of the entity's table, rather than
     * one the row holds. A foreign key of another table references the row, unless that table is a partition, which
     * holds the row itself: a partition has the foreign key of its table, under the same name and on the same columns.
     *
     * @param table the table the error names.
     * @param constraint the foreign key the error names, or {@code null} when it names none.
     * @param entityTable the table of the entity.
     * @param schema the loaded schema, or {@code null}, in which case any other table counts as one that references
     *               the row.
     */
    private static boolean refersToRow(String table, @Nullable String constraint, String entityTable,
                                       @Nullable DatabaseSchema schema) {
        if (table.equalsIgnoreCase(entityTable)) {
            return false;
        }
        if (schema == null || constraint == null) {
            return true;
        }
        var ownColumns = constrainedColumns(schema, entityTable, constraint, FOREIGN_KEY);
        if (ownColumns.isEmpty()) {
            return true;
        }
        // A partition can live in a schema that is not loaded, so a table without the foreign key counts as one.
        var columns = constrainedColumns(schema, table, constraint, FOREIGN_KEY);
        return !columns.isEmpty() && !Set.copyOf(columns).equals(Set.copyOf(ownColumns));
    }

    /**
     * Returns the columns of the constraint of the given name on a table, or an empty list when the table has none.
     */
    private static List<String> constrainedColumns(DatabaseSchema schema, String table, String constraint, Kind kind) {
        if (kind == FOREIGN_KEY) {
            return schema.getForeignKeys(table).stream()
                    .filter(key -> constraint.equalsIgnoreCase(key.constraintName()))
                    .map(DbForeignKey::fkColumnName)
                    .toList();
        }
        var columns = schema.getUniqueKeys(table).stream()
                .filter(key -> constraint.equalsIgnoreCase(key.indexName()))
                .sorted(comparingInt(DbUniqueKey::ordinalPosition))
                .map(DbUniqueKey::columnName)
                .toList();
        // A unique index that is no constraint, and the primary key on a database that reports it under the name of
        // its index, are listed as an index alone.
        return columns.isEmpty() ? uniqueIndexColumns(schema.getIndexes(table), constraint) : columns;
    }

    /**
     * Returns the tables that reference the given table by a foreign key of the given name, which a database can hold
     * once per table.
     */
    private static List<String> referencingTables(DatabaseSchema schema, String table, String constraint) {
        return schema.tableNames().stream()
                .filter(name -> schema.getForeignKeys(name).stream()
                        .anyMatch(key -> constraint.equalsIgnoreCase(key.constraintName())
                                && table.equalsIgnoreCase(key.pkTableName())))
                .toList();
    }

    /**
     * Returns the columns of the unique index of the given name, in index order. A position that holds an expression
     * names no column.
     */
    static List<String> uniqueIndexColumns(List<DbIndex> indexes, String name) {
        return indexes.stream()
                .filter(index -> index.unique() && name.equalsIgnoreCase(index.indexName())
                        && index.columnName() != null)
                .sorted(comparingInt(DbIndex::ordinalPosition))
                .map(DbIndex::columnName)
                .toList();
    }

    /**
     * Returns the violation of the given kind, without a limit: a database reports none. A kind that names no
     * constraint or no field leaves out what the failure carried for it.
     */
    private static IntegrityViolation violation(Kind kind,
                                                @Nullable String constraint,
                                                @Nullable String table,
                                                @Nullable Class<? extends Data> type,
                                                List<Metamodel<?, ?>> fields) {
        return switch (kind) {
            case UNIQUE -> new Unique(constraint, table, type, fields);
            case FOREIGN_KEY -> new ForeignKey(constraint, table, type, fields);
            case REFERENCED -> new Referenced(constraint, table, type);
            case NOT_NULL -> new NotNull(table, type, fields);
            case CHECK -> new Check(constraint, table, type);
            case LENGTH -> new Length(table, type, fields, null);
            case NUMERIC_RANGE -> new NumericRange(table, type, fields, null, null);
        };
    }

    private static List<Metamodel<?, ?>> fieldsOf(Model<?, ?> model, List<String> columnNames) {
        List<Metamodel<?, ?>> fields = new ArrayList<>(columnNames.size());
        for (var columnName : columnNames) {
            model.columns().stream()
                    .filter(column -> column.name().equalsIgnoreCase(columnName))
                    .findFirst()
                    .map(IntegrityViolations::field)
                    .ifPresent(fields::add);
        }
        return List.copyOf(fields);
    }

    private static Metamodel<?, ?> field(Column column) {
        return column.metamodel();
    }

    private @Nullable Model<?, ?> model(@Nullable Class<? extends Data> type) {
        if (type == null || modelBuilder == null) {
            return null;
        }
        try {
            return modelBuilder.build(type, false);
        } catch (SqlTemplateException | RuntimeException e) {
            return null;
        }
    }

    /**
     * Returns the schema the entities of the template live in, or {@code null} when the template has no data source
     * or the schema is not loaded.
     */
    private @Nullable DatabaseSchema schema(String entitySchema) {
        return dataSource == null ? null : SchemaCache.cached(dataSource, entitySchema);
    }

    /**
     * Returns the exception for a null in a field whose column refuses it, found while the values of a write are
     * read from the entity.
     *
     * @param type the entity type.
     * @param table the entity's table.
     * @param column the column that refuses the null.
     * @return the exception.
     */
    static IntegrityViolationException nullValue(Class<? extends Data> type, String table, Column column) {
        var violation = new NotNull(table, type, List.of(column.metamodel()));
        return new IntegrityViolationException(
                "Cannot write NULL to non-nullable column '%s' of %s. Ensure the entity field has a value before inserting or updating, or %s if NULL is intended."
                        .formatted(column.name(), type.getSimpleName(), nullableHint(type)),
                List.of(violation));
    }

    /**
     * Returns the violation as a sentence naming the kind, the fields, the type, the table, the constraint and the
     * limit, for the message of the exception that carries it.
     *
     * @param violation the violation.
     * @return the description.
     */
    public static String describe(IntegrityViolation violation) {
        var description = new StringBuilder(switch (violation) {
            case Unique ignored -> "Duplicate value";
            case ForeignKey ignored -> "Reference to a missing row";
            case Referenced ignored -> "Row still referenced";
            case NotNull ignored -> "Null value";
            case Check ignored -> "Value rejected by a check";
            case Length ignored -> "Value too long";
            case NumericRange ignored -> "Value out of range";
        });
        if (!violation.fields().isEmpty()) {
            description.append(" for ")
                    .append(violation.fields().stream().map(Metamodel::fieldPath).collect(Collectors.joining(", ")));
        }
        if (violation.type() != null) {
            description.append(" of ").append(violation.type().getSimpleName());
        }
        if (violation.table() != null) {
            description.append(violation instanceof Referenced ? " by " : " in ").append(violation.table());
        }
        if (violation.constraint() != null) {
            description.append(" (").append(violation.constraint()).append(')');
        }
        if (violation instanceof Length length && length.maxLength() != null) {
            description.append(": at most ").append(length.maxLength()).append(" characters");
        }
        if (violation instanceof NumericRange range && range.precision() != null) {
            description.append(": at most ").append(range.precision() - (range.scale() == null ? 0 : range.scale()))
                    .append(" digits before the decimal point");
        }
        return description.append('.').toString();
    }
}
