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

import static st.orm.core.template.impl.RecordReflection.isPolymorphicData;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.ByteBuffer;
import java.sql.Connection;
import java.sql.JDBCType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import st.orm.Data;
import st.orm.DbIgnore;
import st.orm.Entity;
import st.orm.FK;
import st.orm.GenerationStrategy;
import st.orm.PK;
import st.orm.ProjectionQuery;
import st.orm.Ref;
import st.orm.SqlTemplateException;
import st.orm.StormConfig;
import st.orm.UK;
import st.orm.UuidType;
import st.orm.core.spi.ProjectionSource;
import st.orm.core.spi.Providers;
import st.orm.core.template.Column;
import st.orm.core.template.Model;
import st.orm.core.template.SqlDialect;
import st.orm.core.template.impl.DatabaseSchema.ConstraintKind;
import st.orm.core.template.impl.DatabaseSchema.DbColumn;
import st.orm.core.template.impl.DatabaseSchema.DbForeignKey;
import st.orm.core.template.impl.DatabaseSchema.DbIndex;
import st.orm.core.template.impl.DatabaseSchema.DbUniqueKey;
import st.orm.core.template.impl.QueryDescriber.ColumnDescription;
import st.orm.core.template.impl.QueryDescriber.QueryDescription;
import st.orm.core.template.impl.SchemaValidationError.ErrorKind;
import st.orm.core.template.impl.TypeCompatibility.Compatibility;
import st.orm.mapping.RecordField;

/**
 * Validates entity and projection definitions against the actual database schema.
 *
 * <p>This validator compares Storm's {@link Model}/{@link Column} metadata (built from entity classes) against the
 * database's {@link java.sql.DatabaseMetaData}. It detects mismatches such as missing tables, missing columns,
 * type incompatibilities, nullability mismatches, primary key mismatches, and missing sequences.</p>
 *
 * <p>The query of a {@link ProjectionQuery} is checked by the database itself: it has to be valid, and to return the
 * columns of its projection with types that fit. The check returns no rows, but some databases compute an aggregate
 * without {@code GROUP BY} for it. {@link DbIgnore} on the projection leaves the query out.</p>
 *
 * <p>Usage example:</p>
 * <pre>{@code
 * SchemaValidator validator = SchemaValidator.of(dataSource);
 * validator.validateOrThrow();  // throws SchemaValidationException on mismatch
 * }</pre>
 *
 * @since 1.9
 */
public final class SchemaValidator {

    private static final Logger LOGGER = LoggerFactory.getLogger("st.orm.validation");

    /** The SQL types of a text whose column has a length. */
    private static final Set<Integer> SIZED_TEXT_TYPES = Set.of(
            Types.CHAR, Types.VARCHAR, Types.LONGVARCHAR, Types.NCHAR, Types.NVARCHAR, Types.LONGNVARCHAR);

    /** The number of characters of a UUID as a text. */
    private static final int UUID_LENGTH = 36;

    /** The number of bytes of a UUID. */
    private static final int UUID_BYTES = 16;

    /** The Java types whose values are written as a date and time in UTC. */
    private static final Set<Class<?>> TIMESTAMP_JAVA_TYPES = Set.of(
            Instant.class, OffsetDateTime.class, ZonedDateTime.class, LocalDateTime.class,
            Timestamp.class, Date.class, Calendar.class);

    private final DataSource dataSource;
    private final ModelBuilder modelBuilder;
    private final TypeCompatibility typeCompatibility;
    /** The dialect to validate with, or {@code null} to resolve it from the connection when validating. */
    private final @Nullable SqlDialect sqlDialect;

    private SchemaValidator(
            DataSource dataSource,
            ModelBuilder modelBuilder,
            TypeCompatibility typeCompatibility,
            @Nullable SqlDialect sqlDialect
    ) {
        this.dataSource = dataSource;
        this.modelBuilder = modelBuilder;
        this.typeCompatibility = typeCompatibility;
        this.sqlDialect = sqlDialect;
    }

    /**
     * Creates a new schema validator with the default model builder.
     *
     * @param dataSource the data source to validate against.
     * @return a new schema validator.
     */
    public static SchemaValidator of(DataSource dataSource) {
        return new SchemaValidator(dataSource, ModelBuilder.newInstance(), TypeCompatibility.defaultCompatibility(),
                null);
    }

    /**
     * Creates a new schema validator with the specified model builder.
     *
     * @param dataSource   the data source to validate against.
     * @param modelBuilder the model builder to use for constructing entity models.
     * @return a new schema validator.
     */
    public static SchemaValidator of(DataSource dataSource, ModelBuilder modelBuilder) {
        return new SchemaValidator(dataSource, modelBuilder, TypeCompatibility.defaultCompatibility(), null);
    }

    /**
     * Creates a new schema validator with the specified model builder and SQL dialect.
     *
     * @param dataSource   the data source to validate against.
     * @param modelBuilder the model builder to use for constructing entity models.
     * @param sqlDialect   the SQL dialect to use for database-specific behavior.
     * @return a new schema validator.
     */
    public static SchemaValidator of(DataSource dataSource, ModelBuilder modelBuilder,
                                     SqlDialect sqlDialect) {
        return new SchemaValidator(dataSource, modelBuilder, TypeCompatibility.defaultCompatibility(), sqlDialect);
    }

    /**
     * Validates all entity and projection types discovered on the classpath via {@link TypeDiscovery}.
     *
     * @return the list of validation errors (empty if all entities match the database schema).
     */
    public List<SchemaValidationError> validate() {
        return validate(ExposedDataTypes.get());
    }

    /**
     * Validates the specified entity and projection types against the database schema.
     *
     * @param types the types to validate.
     * @return the list of validation errors (empty if all types match the database schema).
     */
    public List<SchemaValidationError> validate(Iterable<Class<? extends Data>> types) {
        List<SchemaValidationError> errors = new ArrayList<>();
        try (Connection connection = dataSource.getConnection()) {
            var reads = new SchemaReads(connection);
            for (Class<? extends Data> type : tablesOf(types)) {
                validateType(type, reads, errors);
            }
            // Validation has read the schema, so the slow statement log can check statements against its indexes
            // without a read of its own.
            reads.publish();
        } catch (SQLException e) {
            throw new st.orm.PersistenceException("Failed to read database schema for validation.", e);
        }
        return errors;
    }

    /**
     * Loads the database schema for all entity and projection types discovered on the classpath via
     * {@link TypeDiscovery}, without validating them, and keeps it for the data source.
     *
     * @see #load(Iterable)
     * @since 1.16
     */
    public void load() {
        load(ExposedDataTypes.get());
    }

    /**
     * Loads the database schema the specified types map to, without validating them, and keeps it for the data
     * source. The connection's default schema is always loaded, and each schema a type names besides it.
     *
     * <p>Loading the schema is optional. Every template on the data source shares what it loads and uses it for
     * advice and optimization: the slow statement log, for example, checks a slow statement against the indexes the
     * schema holds, and names an index the statement lacks. {@link #validate(Iterable)} loads the schema as it
     * validates, so an application that validates needs no separate load. Each load reads the schema anew and
     * replaces what an earlier load or validation kept for the same schemas.</p>
     *
     * @param types the types whose schemas to load.
     * @throws st.orm.PersistenceException if the schema cannot be read.
     * @since 1.16
     */
    public void load(Iterable<Class<? extends Data>> types) {
        try (Connection connection = dataSource.getConnection()) {
            var reads = new SchemaReads(connection);
            reads.resolve("");
            for (Class<? extends Data> type : tablesOf(types)) {
                var model = modelOf(type);
                if (model != null && RecordReflection.findProjectionQuery(type).isEmpty()) {
                    reads.resolve(model.schema());
                }
            }
            reads.publish();
            LOGGER.debug("Loaded the database schema.");
        } catch (SQLException e) {
            throw new st.orm.PersistenceException("Failed to load the database schema.", e);
        }
    }

    /**
     * Returns the types to check, one per table: a subtype of a single-table hierarchy shares its table with the
     * sealed type and the other subtypes, so the hierarchy is checked once, through the sealed type, however many
     * of its types the list names. The sealed type's model holds the union of the subtypes' columns and the
     * discriminator.
     */
    private static Set<Class<? extends Data>> tablesOf(Iterable<Class<? extends Data>> types) {
        Set<Class<? extends Data>> tables = new LinkedHashSet<>();
        for (Class<? extends Data> type : types) {
            tables.add(RecordReflection.findSingleTableSealedParent(type).orElse(type));
        }
        return tables;
    }

    /**
     * The schemas one validation or load reads, on one connection, each read once.
     */
    private final class SchemaReads {
        private final Connection connection;
        private final SqlDialect dialect;
        private final @Nullable String defaultCatalog;
        private final @Nullable String defaultSchema;
        /** The schemas read, per schema name (case-insensitive), to avoid redundant metadata reads. */
        private final SortedMap<String, DatabaseSchema> schemaCache = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        /** The schemas read, per schema as the models name it ({@code ""} for the default schema). */
        private final SortedMap<String, DatabaseSchema> byModelSchema = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        private final QueryDescriber queryDescriber;
        private final ParameterCheck parameterCheck;
        /** The queries that are reported because the database does not accept them. */
        private final Set<String> refusedQueries = new HashSet<>();
        /** The time zone of the session, once a column asked for it. */
        private @Nullable String sessionTimeZone;

        SchemaReads(Connection connection) throws SQLException {
            this.connection = connection;
            this.queryDescriber = new QueryDescriber(connection);
            this.defaultCatalog = connection.getCatalog();
            this.defaultSchema = connection.getSchema();
            // The strategies a dialect reads constraints and sequences with are vendor-specific, so a dialect that
            // does not match the database reads the schema with queries the database does not understand. Unless a
            // dialect was supplied, it comes from the database on the other end of this connection.
            this.dialect = sqlDialect != null
                    ? sqlDialect
                    : Providers.getSqlDialect(connection, StormConfig.defaults());
            this.parameterCheck = new ParameterCheck(connection, dialect);
        }

        /**
         * Returns the schema a model names, reading it on first use.
         */
        DatabaseSchema resolve(String entitySchema) throws SQLException {
            var schema = resolveSchema(connection, dialect, defaultCatalog, defaultSchema, entitySchema, schemaCache);
            byModelSchema.put(entitySchema, schema);
            return schema;
        }

        /**
         * Returns the time zone of the session where it shifts a point in time that is written to a column with a time
         * zone, and empty where such a value stays the same.
         */
        Optional<String> shiftingTimeZone() throws SQLException {
            String query = dialect.sessionTimeZoneQuery();
            if (query == null) {
                return Optional.empty();
            }
            if (sessionTimeZone == null) {
                try (Statement statement = connection.createStatement();
                     ResultSet resultSet = statement.executeQuery(query)) {
                    resultSet.next();
                    sessionTimeZone = resultSet.getString(1);
                }
            }
            return Optional.of(sessionTimeZone).filter(timeZone -> !isUtc(timeZone));
        }

        private static boolean isUtc(String timeZone) {
            try {
                return ZoneId.of(timeZone).getRules().equals(ZoneOffset.UTC.getRules());
            } catch (DateTimeException e) {
                return false;  // A zone that Java does not know by this name is not UTC.
            }
        }

        /**
         * Publishes the schemas read for the data source, and their indexes, for what needs them after startup.
         */
        void publish() {
            if (!byModelSchema.isEmpty()) {
                byModelSchema.forEach((entitySchema, schema) -> SchemaCache.publish(dataSource, entitySchema, schema));
                IndexCatalog.publish(dataSource, IndexCatalog.of(byModelSchema, dialect));
            }
        }
    }

    /**
     * Returns the model of a type to check against the database, or {@code null} for a type that has nothing to check:
     * an interface that is not a sealed entity, a type that cannot be modeled, or one annotated with
     * {@link DbIgnore}. A sealed entity checks its own table: the single table of a single-table hierarchy, or the
     * base table of a joined one, whose subtypes check their extension tables.
     */
    private @Nullable Model<?, ?> modelOf(Class<? extends Data> type) {
        // A joined hierarchy's sealed type checks the base table; each subtype checks its extension table.
        boolean sealedEntity = type.isSealed() && RecordReflection.isSealedEntity(type);
        if (!sealedEntity && (type.isInterface() || (type.isSealed() && !type.isRecord()))) {
            return null;
        }
        boolean requirePrimaryKey = Entity.class.isAssignableFrom(type);
        Model<?, ?> model;
        try {
            model = modelBuilder.build(type, requirePrimaryKey);
        } catch (SqlTemplateException e) {
            // Type cannot be modeled (e.g., invalid record structure). Skip; RecordValidation handles this.
            return null;
        }
        // A projection has nothing to check where the source it names has nothing.
        if (model.recordType().isAnnotationPresent(DbIgnore.class)
                || ProjectionSource.find(type).filter(source -> source.isAnnotationPresent(DbIgnore.class)).isPresent()) {
            return null;
        }
        return model;
    }

    /**
     * Validates all discovered types and throws if any errors are found. Warnings are logged.
     *
     * @throws SchemaValidationException if one or more validation errors are detected.
     */
    public void validateOrThrow() throws SchemaValidationException {
        validateOrThrow(false);
    }

    /**
     * Validates all discovered types and throws if any errors are found.
     *
     * <p>In strict mode, all findings (including warnings like type narrowing and nullability mismatches) are treated
     * as errors. In non-strict mode, warnings are logged at WARN level.</p>
     *
     * @param strict whether to treat warnings as errors.
     * @throws SchemaValidationException if one or more validation errors are detected.
     * @since 1.18
     */
    public void validateOrThrow(boolean strict) throws SchemaValidationException {
        List<Class<? extends Data>> types = ExposedDataTypes.get();
        List<SchemaValidationError> errors = errorsOf(validate(types), strict);
        if (!errors.isEmpty()) {
            throw new SchemaValidationException(errors);
        }
        logSuccess("Successfully validated {} Data types against the database schema.", types.size());
    }

    /**
     * Validates the specified types and throws if any errors are found. Warnings are logged.
     *
     * @param types the types to validate.
     * @throws SchemaValidationException if one or more validation errors are detected.
     */
    public void validateOrThrow(Iterable<Class<? extends Data>> types) throws SchemaValidationException {
        List<SchemaValidationError> errors = errorsOf(validate(types), false);
        if (!errors.isEmpty()) {
            throw new SchemaValidationException(errors);
        }
    }

    /**
     * Validates all discovered types, logs each finding, and returns the error messages.
     *
     * <p>In strict mode, all findings (including warnings like type narrowing and nullability mismatches) are treated
     * as errors. In non-strict mode, warnings are logged at WARN level but excluded from the returned error list.</p>
     *
     * @param strict whether to treat warnings as errors.
     * @return the list of error messages (empty on success).
     */
    public List<String> validateAndReport(boolean strict) {
        LOGGER.debug("Validating Data types for schema compatibility.");
        List<Class<? extends Data>> types = ExposedDataTypes.get();
        return reportErrors(validate(types), strict, types.size());
    }

    /**
     * Validates discovered types matching the filter, logs each finding, and returns the error messages.
     *
     * <p>Discovers all entity and projection types via the classpath index, applies the given filter, and validates
     * the matching types.</p>
     *
     * <p>In strict mode, all findings (including warnings like type narrowing and nullability mismatches) are treated
     * as errors. In non-strict mode, warnings are logged at WARN level but excluded from the returned error list.</p>
     *
     * @param filter predicate to select which discovered types to validate.
     * @param strict whether to treat warnings as errors.
     * @return the list of error messages (empty on success).
     * @since 1.11
     */
    public List<String> validateAndReport(Predicate<Class<? extends Data>> filter, boolean strict) {
        LOGGER.debug("Validating Data types for schema compatibility.");
        List<Class<? extends Data>> types = ExposedDataTypes.get().stream()
                .filter(filter)
                .toList();
        return reportErrors(validate(types), strict, types.size());
    }

    /**
     * Validates the specified types, logs each finding, and returns the error messages.
     *
     * <p>In strict mode, all findings (including warnings like type narrowing and nullability mismatches) are treated
     * as errors. In non-strict mode, warnings are logged at WARN level but excluded from the returned error list.</p>
     *
     * @param types  the types to validate.
     * @param strict whether to treat warnings as errors.
     * @return the list of error messages (empty on success).
     */
    public List<String> validateAndReport(Iterable<Class<? extends Data>> types, boolean strict) {
        LOGGER.debug("Validating Data types for schema compatibility.");
        return reportErrors(validate(types), strict, countTypes(types));
    }

    /**
     * Validates all discovered types and logs the mismatches: errors at ERROR level, warnings at WARN level.
     *
     * <p>This is a convenience method for "warn" mode: validation issues are logged but never cause an exception.</p>
     */
    public void validateOrWarn() {
        validateAndReport(false);
    }

    /**
     * Validates all discovered types, reports errors with logging, and throws if any errors remain.
     *
     * @param strict whether to treat warnings as errors.
     * @throws st.orm.PersistenceException if one or more validation errors are detected after reporting.
     */
    public void validateReportAndThrow(boolean strict) {
        List<String> errors = validateAndReport(strict);
        if (!errors.isEmpty()) {
            throw new st.orm.PersistenceException(formatErrors(errors));
        }
    }

    /**
     * Validates discovered types matching the filter, reports errors with logging, and throws if any errors remain.
     *
     * @param filter predicate to select which discovered types to validate.
     * @param strict whether to treat warnings as errors.
     * @throws st.orm.PersistenceException if one or more validation errors are detected after reporting.
     * @since 1.11
     */
    public void validateReportAndThrow(Predicate<Class<? extends Data>> filter, boolean strict) {
        List<String> errors = validateAndReport(filter, strict);
        if (!errors.isEmpty()) {
            throw new st.orm.PersistenceException(formatErrors(errors));
        }
    }

    private static List<String> reportErrors(
            List<SchemaValidationError> validationErrors,
            boolean strict,
            int typeCount
    ) {
        if (validationErrors.isEmpty()) {
            logSuccess("Successfully validated {} Data types for schema compatibility.", typeCount);
            return List.of();
        }
        List<String> errors = errorsOf(validationErrors, strict).stream()
                .map(SchemaValidationError::toString)
                .toList();
        errors.forEach(LOGGER::error);
        if (errors.isEmpty()) {
            LOGGER.info("Successfully validated {} Data types for schema compatibility (with warnings).", typeCount);
        } else {
            LOGGER.warn("Schema validation found {} issue(s).", errors.size());
        }
        return errors;
    }

    /**
     * Returns the findings that are errors, and logs the others. In strict mode, every finding is an error.
     */
    private static List<SchemaValidationError> errorsOf(List<SchemaValidationError> findings, boolean strict) {
        if (strict) {
            return findings;
        }
        List<SchemaValidationError> errors = new ArrayList<>();
        for (SchemaValidationError finding : findings) {
            if (finding.kind().warning()) {
                LOGGER.warn(finding.toString());
            } else {
                errors.add(finding);
            }
        }
        return errors;
    }

    /**
     * Logs a successful validation: at info when it covered types, at debug when there were none to validate.
     */
    private static void logSuccess(String message, int typeCount) {
        if (typeCount == 0) {
            LOGGER.debug(message, typeCount);
        } else {
            LOGGER.info(message, typeCount);
        }
    }

    private static int countTypes(Iterable<?> types) {
        if (types instanceof Collection<?> collection) {
            return collection.size();
        }
        int count = 0;
        for (var ignored : types) {
            count++;
        }
        return count;
    }

    static String formatErrors(List<String> errors) {
        return "Schema validation failed with %d error(s):\n%s\nIf intentional, use @DbIgnore to exclude specific types or fields from validation.".formatted(
                errors.size(),
                String.join("\n", errors.stream().map(e -> "  - " + e).toList()));
    }

    /**
     * Resolves the {@link DatabaseSchema} for the given entity schema, reading from the database if not already cached.
     *
     * <p>On databases that use catalogs as schemas (as indicated by {@link SqlDialect#useCatalogAsSchema()}), the
     * {@code @DbTable(schema = ...)} value represents a database name, which maps to the JDBC catalog. In that case,
     * the entity schema is passed as the catalog parameter instead of the schema pattern.</p>
     */
    private DatabaseSchema resolveSchema(
            Connection connection,
            SqlDialect dialect,
            @Nullable String defaultCatalog,
            @Nullable String defaultSchema,
            String entitySchema,
            SortedMap<String, DatabaseSchema> schemaCache
    ) throws SQLException {
        // Use the entity's schema if specified, otherwise fall back to the connection's default schema.
        String schemaKey = entitySchema.isEmpty()
                ? (defaultSchema != null ? defaultSchema : "")
                : entitySchema;
        DatabaseSchema cached = schemaCache.get(schemaKey);
        if (cached != null) {
            return cached;
        }
        String catalog;
        String schemaPattern;
        if (!entitySchema.isEmpty() && dialect.useCatalogAsSchema()) {
            // Database uses catalogs as schemas. The entity's schema represents a
            // database name, which maps to the JDBC catalog.
            catalog = entitySchema;
            schemaPattern = null;
        } else {
            catalog = defaultCatalog;
            schemaPattern = entitySchema.isEmpty() ? defaultSchema : entitySchema;
        }
        DatabaseSchema databaseSchema = DatabaseSchema.read(connection, catalog, schemaPattern,
                    DatabaseSchema.Discovery.of(dialect));
        schemaCache.put(schemaKey, databaseSchema);
        return databaseSchema;
    }

    /**
     * Validates a single type against the database schema.
     */
    private void validateType(
            Class<? extends Data> type,
            SchemaReads reads,
            List<SchemaValidationError> errors
    ) {
        Model<?, ?> model = modelOf(type);
        if (model == null) {
            return;
        }
        Optional<ProjectionQuery> projectionQuery = RecordReflection.findProjectionQuery(type);
        if (projectionQuery.isPresent()) {
            validateQuery(type, model, projectionQuery.get().value(), reads, errors);
            return;
        }
        boolean requirePrimaryKey = Entity.class.isAssignableFrom(type);
        String tableName = model.name();
        String entitySchema = model.schema();
        DatabaseSchema schema = schemaOf(model, reads);
        // Use schema-qualified table name in error messages when a custom schema is specified.
        String qualifiedTableName = entitySchema.isEmpty()
                ? tableName
                : entitySchema + "." + tableName;
        // 1. Table existence.
        if (!schema.tableExists(tableName)) {
            errors.add(new SchemaValidationError(type, ErrorKind.TABLE_NOT_FOUND,
                    "Table '%s' not found in database.".formatted(qualifiedTableName)));
            return;  // No point checking columns if the table doesn't exist.
        }
        // 2-4. Column existence, type compatibility, nullability.
        // Track all column names (including @DbIgnore) for the unmapped column check (step 9).
        List<Column> columns = tableColumns(type, model);
        Set<String> mappedColumns = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        List<Column> fittingColumns = new ArrayList<>();
        for (Column column : columns) {
            mappedColumns.add(column.name());
            if (isIgnored(type, column)) {
                continue;
            }
            if (validateColumn(type, column, reads, schema, tableName, qualifiedTableName, errors)) {
                fittingColumns.add(column);
            }
        }
        // A query column is checked as a declared column is. It stays out of the mapped set: every insert leaves it
        // out, so the unmapped column check (step 9) covers it as it covers a column no field maps.
        for (Column column : model.queryColumns()) {
            if (validateColumn(type, column, reads, schema, tableName, qualifiedTableName, errors)) {
                fittingColumns.add(column);
            }
        }
        if (reads.dialect.checksParameterTypes()) {
            validateParameters(type, model, fittingColumns, reads, schema, qualifiedTableName, errors);
        }
        // 5. Primary key match. Skipped when this table's primary key could not be read: an empty result would
        // otherwise read as "the table has no primary key".
        if (requirePrimaryKey && schema.isDiscovered(tableName, ConstraintKind.PRIMARY_KEY)) {
            Set<String> entityPkColumns = columns.stream()
                    .filter(Column::primaryKey)
                    .map(column -> column.name().toUpperCase())
                    .collect(Collectors.toCollection(() -> new TreeSet<>(String.CASE_INSENSITIVE_ORDER)));
            Set<String> dbPkColumns = schema.getPrimaryKeys(tableName).stream()
                    .map(pk -> pk.columnName().toUpperCase())
                    .collect(Collectors.toCollection(() -> new TreeSet<>(String.CASE_INSENSITIVE_ORDER)));
            if (dbPkColumns.isEmpty() && !entityPkColumns.isEmpty()) {
                // No PK constraint in the database. Only warn if @PK(constraint = true).
                boolean validatePkConstraint = model.recordType().fields().stream()
                        .filter(field -> field.isAnnotationPresent(PK.class))
                        .findFirst()
                        .map(field -> field.getAnnotation(PK.class))
                        .map(PK::constraint)
                        .orElse(true);
                if (validatePkConstraint) {
                    errors.add(new SchemaValidationError(type, ErrorKind.PRIMARY_KEY_MISSING,
                            "No primary key constraint found in table '%s', but entity defines primary key columns %s. If intentional, use @PK(constraint = false) to suppress this check."
                                    .formatted(qualifiedTableName, entityPkColumns)));
                }
            } else if (!dbPkColumns.isEmpty() && !entityPkColumns.equals(dbPkColumns)) {
                // PK constraint exists but differs: always a hard error regardless of constraint flag.
                errors.add(new SchemaValidationError(type, ErrorKind.PRIMARY_KEY_MISMATCH,
                        "Primary key mismatch for table '%s': entity defines %s, database has %s."
                                .formatted(qualifiedTableName, entityPkColumns, dbPkColumns)));
            }
        }
        // 6. Sequence existence. Only validated when sequences were actually discovered: a dialect that cannot
        // enumerate sequences leaves them unknown, and unknown must not be reported as missing.
        if (schema.sequencesDiscovered()) {
            for (Column column : columns) {
                if (isIgnored(type, column)) {
                    continue;
                }
                if (column.generation() == GenerationStrategy.SEQUENCE) {
                    String sequenceName = column.sequence();
                    if (!sequenceName.isEmpty() && !schema.sequenceExists(sequenceName)) {
                        errors.add(new SchemaValidationError(type, ErrorKind.SEQUENCE_NOT_FOUND,
                                "Sequence '%s' not found in database (referenced by column '%s' in table '%s')."
                                        .formatted(sequenceName, column.name(), qualifiedTableName)));
                    }
                }
            }
        }
        // 7. Unique key validation.
        validateUniqueKeys(type, model, columns, schema, tableName, qualifiedTableName, errors);
        // 8. Foreign key validation.
        if (requirePrimaryKey) {
            validateForeignKeys(type, model, columns, reads, schema, tableName, qualifiedTableName, errors);
        }
        // 9. Unmapped column check: detect NOT NULL columns without a default that are not mapped in the entity.
        // Only applies to Entity types (projections intentionally select a subset of columns).
        if (requirePrimaryKey) {
            validateUnmappedColumns(type, schema, tableName, qualifiedTableName, mappedColumns, errors);
        }
    }

    /**
     * Validates a type that reads the rows of a {@link ProjectionQuery}: the database accepts the query, and the query
     * returns each column of the type, with a type that can be read. A query that several types read is reported once.
     *
     * <p>Nullability is left out, as it is for a view: a driver reports a column of a query as the column of the table
     * it comes from, also where an outer join makes it null, or reports every column as nullable.</p>
     */
    private void validateQuery(
            Class<? extends Data> type,
            Model<?, ?> model,
            String query,
            SchemaReads reads,
            List<SchemaValidationError> errors
    ) {
        SqlDialect dialect = reads.dialect;
        List<Column> columns = Stream.concat(model.declaredColumns().stream(), model.queryColumns().stream())
                .filter(column -> !isIgnored(type, column))
                .toList();
        QueryDescription description = reads.queryDescriber.describe(query,
                columns.stream().map(column -> column.qualifiedName(dialect)).toList());
        if (description.refusal() != null) {
            if (reads.refusedQueries.add(query)) {
                errors.add(new SchemaValidationError(ProjectionSource.sourceOf(type), ErrorKind.QUERY_INVALID,
                        "The database does not accept the query: %s".formatted(description.refusal())));
            }
            return;
        }
        for (Column column : columns) {
            ColumnDescription result = description.columns().get(column.qualifiedName(dialect));
            if (result.refusal() != null) {
                errors.add(new SchemaValidationError(type, ErrorKind.COLUMN_NOT_FOUND,
                        "Column '%s' cannot be selected from the query: %s".formatted(column.name(), result.refusal())));
            } else if (dialect.reportsExpressionTypes() && result.dataType() != Types.NULL) {
                // A column that is NULL in every row, NULL AS remark, has no type to check. A database that gives such
                // a column a type of its own needs a cast in the query, as nothing in the result tells the two apart.
                int typeCode = typeCode(dialect, result.dataType(), result.typeName());
                String typeName = dialect.jdbcTypeName(result.typeName());
                Compatibility compatibility = check(typeCompatibility::checkResult, column, typeCode, typeName);
                reportType(type, column, compatibility, result.dataType(), result.typeName(),
                        "the result of the query", formHint(column, typeCode, typeName), errors);
            }
        }
    }

    /**
     * Validates unique key alignment between {@code @UK}-annotated fields and database unique constraints.
     *
     * <p>Forward check: for each {@code @UK} field, verifies a matching constraint exists in the database
     * (unless suppressed by {@code @UK(constraint = false)}).</p>
     *
     * <p>Reverse check: for each single-column unique constraint in the database, warns if the corresponding
     * entity field is not annotated with {@code @UK}. Composite (multi-column) constraints are not flagged,
     * since modeling them requires structural changes (inline records) that should be a deliberate choice.</p>
     */
    /**
     * Returns the columns of the table a type checks. A joined hierarchy splits its columns over tables: the sealed
     * type checks the base table, which holds the discriminator and the fields every subtype declares, and a subtype
     * checks its extension table, which holds the primary key and the fields only some subtypes declare. Any other
     * type checks all of its declared columns.
     */
    private static List<Column> tableColumns(Class<? extends Data> type, Model<?, ?> model) {
        if (type.isSealed() && RecordReflection.isJoinedEntity(type)) {
            boolean discriminator = RecordReflection.hasDiscriminator(type);
            return model.declaredColumns().stream()
                    .filter(column -> column.metamodel().fieldPath().isEmpty()
                            ? discriminator
                            : RecordReflection.isCommonField(type, column.metamodel().fieldPath()))
                    .toList();
        }
        var joinedParent = RecordReflection.findJoinedSealedParent(type);
        if (joinedParent.isPresent()) {
            return model.declaredColumns().stream()
                    .filter(column -> column.primaryKey()
                            || !RecordReflection.isCommonField(joinedParent.get(), column.metamodel().fieldPath()))
                    .toList();
        }
        return model.declaredColumns();
    }

    /**
     * Returns the fields whose keys a type checks: the union of the subtypes' fields for a sealed type, since a key
     * a later subtype declares is a key of the shared table too, and the record's fields otherwise.
     */
    private static List<RecordField> tableFields(Class<? extends Data> type, Model<?, ?> model) {
        return type.isSealed() && RecordReflection.isSealedEntity(type)
                ? RecordReflection.getTableFields(type)
                : model.recordType().fields();
    }

    private void validateUniqueKeys(
            Class<? extends Data> type,
            Model<?, ?> model,
            List<Column> columns,
            DatabaseSchema schema,
            String tableName,
            String qualifiedTableName,
            List<SchemaValidationError> errors
    ) {
        if (!schema.isDiscovered(tableName, ConstraintKind.UNIQUE_KEY)) {
            // This table's unique keys could not be read, so nothing can be said about them.
            return;
        }
        // Build a map of unique index name -> set of column names from the database.
        List<DbUniqueKey> dbUniqueKeys = schema.getUniqueKeys(tableName);
        SortedMap<String, SortedSet<String>> indexColumnsByName = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (DbUniqueKey uk : dbUniqueKeys) {
            indexColumnsByName.computeIfAbsent(uk.indexName(), k -> new TreeSet<>(String.CASE_INSENSITIVE_ORDER))
                    .add(uk.columnName());
        }
        // A unique index enforces uniqueness as a unique constraint does, and a database can have one without the
        // other. An index on an expression, or on part of the rows, does not make the columns unique.
        SortedSet<String> partialIndexes = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        SortedMap<String, SortedSet<String>> uniqueIndexes = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (DbIndex index : schema.getIndexes(tableName)) {
            if (!index.unique()) {
                continue;
            }
            if (index.partial() || index.columnName() == null) {
                partialIndexes.add(index.indexName());
                continue;
            }
            uniqueIndexes.computeIfAbsent(index.indexName(), k -> new TreeSet<>(String.CASE_INSENSITIVE_ORDER))
                    .add(index.columnName());
        }
        uniqueIndexes.forEach((indexName, indexColumns) -> {
            if (!partialIndexes.contains(indexName)) {
                indexColumnsByName.putIfAbsent(indexName, indexColumns);
            }
        });
        // Forward check: @UK fields must have a matching database constraint.
        for (RecordField field : tableFields(type, model)) {
            if (field.isAnnotationPresent(DbIgnore.class)) continue;
            if (!field.isAnnotationPresent(UK.class)) continue;
            if (field.isAnnotationPresent(PK.class)) continue;
            UK ukAnnotation = field.getAnnotation(UK.class);
            if (ukAnnotation == null) continue;
            if (!ukAnnotation.constraint()) continue;
            SortedSet<String> expectedColumns = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for (Column column : columns) {
                String fieldPath = column.metamodel().fieldPath();
                if (fieldPath.equals(field.name()) || fieldPath.startsWith(field.name() + ".")) {
                    expectedColumns.add(column.name());
                }
            }
            if (expectedColumns.isEmpty()) continue;
            boolean found = indexColumnsByName.values().stream()
                    .anyMatch(indexColumns -> indexColumns.equals(expectedColumns));
            if (!found) {
                String columnDescription = expectedColumns.size() == 1
                        ? "column '%s'".formatted(expectedColumns.first())
                        : "columns %s".formatted(expectedColumns);
                errors.add(new SchemaValidationError(type, ErrorKind.UNIQUE_KEY_MISSING,
                        "No unique constraint found on %s in table '%s' for @UK field '%s'. If intentional, use @UK(constraint = false) to suppress this check."
                                .formatted(columnDescription, qualifiedTableName, field.name())));
            }
        }
    }

    /**
     * Validates that {@code @FK}-annotated fields have a matching foreign key constraint in the database.
     */
    private void validateForeignKeys(
            Class<? extends Data> type,
            Model<?, ?> model,
            List<Column> columns,
            SchemaReads reads,
            DatabaseSchema schema,
            String tableName,
            String qualifiedTableName,
            List<SchemaValidationError> errors
    ) {
        if (!schema.isDiscovered(tableName, ConstraintKind.FOREIGN_KEY)) {
            // This table's foreign keys could not be read, so nothing can be said about them.
            return;
        }
        List<DbForeignKey> dbForeignKeys = schema.getForeignKeys(tableName);
        for (RecordField field : tableFields(type, model)) {
            if (field.isAnnotationPresent(DbIgnore.class)) {
                continue;
            }
            if (!field.isAnnotationPresent(FK.class)) {
                continue;
            }
            // Determine the target entity type.
            Class<?> targetType = field.type();
            if (Ref.class.isAssignableFrom(targetType)) {
                Type genericType = field.genericType();
                if (genericType instanceof ParameterizedType parameterizedType) {
                    Type[] typeArgs = parameterizedType.getActualTypeArguments();
                    if (typeArgs.length > 0 && typeArgs[0] instanceof Class<?> refTarget) {
                        targetType = refTarget;
                    }
                }
            }
            if (!Data.class.isAssignableFrom(targetType)) {
                continue;
            }
            // Polymorphic FK: the target is a sealed Data interface whose subtypes are independent
            // entities in separate tables. Standard DB foreign key constraints cannot express this
            // (the FK id column can reference any of the target tables, determined by the
            // discriminator column at runtime), so skip FK constraint validation for these fields.
            if (isPolymorphicData(targetType)) {
                continue;
            }
            Optional<String> targetTable;
            try {
                targetTable = referencedTable(targetType.asSubclass(Data.class), reads);
            } catch (SqlTemplateException e) {
                continue;
            }
            // Find the FK column(s) for this field in the current model.
            List<String> fkColumnNames = new ArrayList<>();
            for (Column column : columns) {
                if (!column.foreignKey()) {
                    continue;
                }
                String fieldPath = column.metamodel().fieldPath();
                if (fieldPath.equals(field.name()) || fieldPath.startsWith(field.name() + ".")) {
                    fkColumnNames.add(column.name());
                }
            }
            if (fkColumnNames.isEmpty()) {
                continue;
            }
            // Check if the @FK annotation requests constraint validation.
            FK fkAnnotation = field.getAnnotation(FK.class);
            boolean validateFkConstraint = fkAnnotation == null || fkAnnotation.constraint();
            // Check if the database has matching FK constraints for each FK column.
            for (String fkColumnName : fkColumnNames) {
                List<String> referencedTables = dbForeignKeys.stream()
                        .filter(fk -> fk.fkColumnName().equalsIgnoreCase(fkColumnName))
                        .map(DbForeignKey::pkTableName)
                        .toList();
                if (referencedTables.isEmpty()) {
                    // No FK constraint at all: only warn if constraint validation is enabled.
                    if (validateFkConstraint) {
                        errors.add(new SchemaValidationError(type, ErrorKind.FOREIGN_KEY_MISSING,
                                "No foreign key constraint found on column '%s' in table '%s'%s. If intentional, use @FK(constraint = false) to suppress this check."
                                        .formatted(fkColumnName, qualifiedTableName,
                                                targetTable.map(" referencing table '%s'"::formatted).orElse(""))));
                    }
                } else if (targetTable.isPresent()
                        && referencedTables.stream().noneMatch(targetTable.get()::equalsIgnoreCase)) {
                    // FK constraint exists but points to the wrong table: always a hard error.
                    errors.add(new SchemaValidationError(type, ErrorKind.FOREIGN_KEY_MISMATCH,
                            "Foreign key mismatch on column '%s' in table '%s': entity expects reference to table '%s', but database references table '%s'."
                                    .formatted(fkColumnName, qualifiedTableName, targetTable.get(),
                                            referencedTables.getFirst())));
                }
            }
        }
    }

    /**
     * Returns the table that the constraint of a foreign key to the given type refers to, or empty where the mapping
     * does not tell.
     *
     * <p>A constraint refers to a table, never to a view or a query. The rows of a view or a query whose primary key is
     * a foreign key have the key of the type it refers to, so the constraint refers to the table of that type. A key
     * that is a plain column can come from any table.</p>
     */
    private Optional<String> referencedTable(
            Class<? extends Data> type,
            SchemaReads reads
    ) throws SqlTemplateException {
        Model<?, ?> model = modelBuilder.build(type, Entity.class.isAssignableFrom(type));
        if (RecordReflection.findProjectionQuery(type).isEmpty() && !schemaOf(model, reads).isView(model.name())) {
            return Optional.of(model.name());
        }
        Optional<RecordField> key = RecordReflection.findPkField(ProjectionSource.sourceOf(type))
                .filter(field -> field.isAnnotationPresent(FK.class));
        return key.isPresent()
                ? referencedTable(RecordReflection.getReferredType(key.get()).asSubclass(Data.class), reads)
                : Optional.empty();
    }

    /**
     * Validates that the database table does not contain NOT NULL columns without a default value that are not mapped
     * in the entity.
     *
     * <p>Such columns would cause INSERT failures at runtime because the database requires a value that Storm cannot
     * provide. Columns that are nullable, have a default value, or are auto-incremented are safe to omit.</p>
     *
     * @param mappedColumns the set of entity-mapped column names (case-insensitive), collected during column validation.
     */
    private void validateUnmappedColumns(
            Class<? extends Data> type,
            DatabaseSchema schema,
            String tableName,
            String qualifiedTableName,
            Set<String> mappedColumns,
            List<SchemaValidationError> errors
    ) {
        for (DbColumn dbColumn : schema.getColumns(tableName)) {
            if (mappedColumns.contains(dbColumn.columnName())) {
                continue;  // Column is mapped in the entity.
            }
            // Skip columns that are safe to omit: nullable, has a default, auto-incremented, or generated.
            if (dbColumn.nullable() || dbColumn.hasDefault() || dbColumn.autoIncrement() || dbColumn.generated()) {
                continue;
            }
            errors.add(new SchemaValidationError(type, ErrorKind.UNMAPPED_COLUMN,
                    "Column '%s' in table '%s' is NOT NULL without a default value, but is not mapped in entity '%s'. Inserts will fail. If intentional, use @DbIgnore to suppress this check."
                            .formatted(dbColumn.columnName(), qualifiedTableName, type.getSimpleName())));
        }
    }

    private static DatabaseSchema schemaOf(Model<?, ?> model, SchemaReads reads) {
        try {
            return reads.resolve(model.schema());
        } catch (SQLException e) {
            throw new st.orm.PersistenceException(
                    "Failed to read database schema '%s' for validation.".formatted(model.schema()), e);
        }
    }

    private static Optional<String> shiftingTimeZone(SchemaReads reads) {
        try {
            return reads.shiftingTimeZone();
        } catch (SQLException e) {
            throw new st.orm.PersistenceException("Failed to read the time zone of the session for validation.", e);
        }
    }

    /**
     * Checks that a column exists in the table with a compatible type and nullability, and returns whether the type of
     * the field fits that of the column.
     */
    private boolean validateColumn(
            Class<? extends Data> type,
            Column column,
            SchemaReads reads,
            DatabaseSchema schema,
            String tableName,
            String qualifiedTableName,
            List<SchemaValidationError> errors
    ) {
        String columnName = column.name();
        Optional<DbColumn> dbColumn = schema.getColumn(tableName, columnName);
        if (dbColumn.isEmpty()) {
            errors.add(new SchemaValidationError(type, ErrorKind.COLUMN_NOT_FOUND,
                    "Column '%s' not found in table '%s'.".formatted(columnName, qualifiedTableName)));
            return false;
        }
        DbColumn dbCol = dbColumn.get();
        // Type compatibility check against the type of the value, so foreign key columns are validated
        // against the referenced key's terminal type rather than being skipped as unknown entity types.
        int typeCode = typeCode(reads.dialect, dbCol.dataType(), dbCol.typeName());
        String typeName = reads.dialect.jdbcTypeName(dbCol.typeName());
        Compatibility compatibility = ColumnComparison.storesJson(column) && reads.dialect.acceptsJson(dbCol.typeName())
                ? Compatibility.COMPATIBLE
                : check(typeCompatibility::check, column, typeCode, typeName);
        reportType(type, column, compatibility, dbCol.dataType(), dbCol.typeName(),
                "table '%s'".formatted(qualifiedTableName), formHint(column, typeCode, typeName), errors);
        if (compatibility != Compatibility.INCOMPATIBLE && reads.dialect.enforcesColumnSizes()
                && SIZED_TEXT_TYPES.contains(typeCode) && dbCol.columnSize() > 0) {
            validateLength(type, column, dbCol, qualifiedTableName, errors);
        }
        if (compatibility != Compatibility.INCOMPATIBLE && reads.dialect.enforcesColumnSizes()
                && storesUuid(column, ByteBuffer.class) && dbCol.columnSize() > 0) {
            validateByteLength(type, column, dbCol, typeCode, qualifiedTableName, errors);
        }
        if (compatibility != Compatibility.INCOMPATIBLE
                && TIMESTAMP_JAVA_TYPES.contains(column.valueType()) && dbCol.typeName().endsWith(" TIME ZONE")) {
            shiftingTimeZone(reads).ifPresent(timeZone ->
                    errors.add(new SchemaValidationError(type, ErrorKind.TYPE_INCOMPATIBLE,
                            "Column '%s' in table '%s': a value is written in UTC, and SQL type '%s' takes it to be in the time zone of the session, '%s', which stores another point in time. Run the application at UTC, or use a column type without a time zone."
                                    .formatted(columnName, qualifiedTableName, dbCol.typeName(), timeZone))));
        }
        // Nullability check: entity field is non-nullable but database column allows NULL.
        // We only flag the case where the entity says non-null but the DB says nullable,
        // since the reverse (entity nullable, DB not null) is safe. A view's columns read as nullable
        // whatever its query returns, so they carry no answer to check against.
        if (!column.nullable() && dbCol.nullable() && !schema.isView(tableName)) {
            errors.add(new SchemaValidationError(type, ErrorKind.NULLABILITY_MISMATCH,
                    "Column '%s' in table '%s': entity field is non-nullable but database column allows NULL."
                            .formatted(columnName, qualifiedTableName)));
        }
        return compatibility != Compatibility.INCOMPATIBLE;
    }

    /**
     * Checks that a text column is long enough for the values whose length is known: a UUID and the names of an enum.
     */
    private static void validateLength(
            Class<? extends Data> type,
            Column column,
            DbColumn dbColumn,
            String qualifiedTableName,
            List<SchemaValidationError> errors
    ) {
        int size = dbColumn.columnSize();
        if (column.valueType() == UUID.class && size < UUID_LENGTH) {
            errors.add(new SchemaValidationError(type, ErrorKind.TYPE_INCOMPATIBLE,
                    "Column '%s' in table '%s': SQL type '%s' holds %d characters, and a UUID takes %d."
                            .formatted(column.name(), qualifiedTableName, dbColumn.typeName(), size, UUID_LENGTH)));
        }
        if (storesEnumName(column) && isWritten(type, column)) {
            var constants = column.valueType().getEnumConstants();
            var names = Stream.of(constants)
                    .map(constant -> ((Enum<?>) constant).name())
                    .filter(name -> name.codePointCount(0, name.length()) > size)
                    .toList();
            if (!names.isEmpty()) {
                // The other constants can be written.
                ErrorKind kind = names.size() == constants.length ? ErrorKind.TYPE_INCOMPATIBLE : ErrorKind.TYPE_NARROWING;
                errors.add(new SchemaValidationError(type, kind,
                        "Column '%s' in table '%s': SQL type '%s' holds %d characters, which is too short for %s of enum '%s'."
                                .formatted(column.name(), qualifiedTableName, dbColumn.typeName(), size,
                                        String.join(", ", names), column.valueType().getSimpleName())));
            }
        }
    }

    /**
     * Checks that a binary column holds the 16 bytes of a UUID. A column of a fixed length must have that length, as the
     * database fills up a longer one, which is then no UUID.
     */
    private static void validateByteLength(
            Class<? extends Data> type,
            Column column,
            DbColumn dbColumn,
            int typeCode,
            String qualifiedTableName,
            List<SchemaValidationError> errors
    ) {
        int size = dbColumn.columnSize();
        // A column without a length reports the largest one.
        boolean tooLong = typeCode == Types.BINARY && size > UUID_BYTES && size != Integer.MAX_VALUE;
        boolean tooShort = (typeCode == Types.BINARY || typeCode == Types.VARBINARY) && size < UUID_BYTES;
        if (tooLong || tooShort) {
            errors.add(new SchemaValidationError(type, ErrorKind.TYPE_INCOMPATIBLE,
                    "Column '%s' in table '%s': SQL type '%s' holds %d bytes, and a UUID takes %d."
                            .formatted(column.name(), qualifiedTableName, dbColumn.typeName(), size, UUID_BYTES)));
        }
    }

    /**
     * Reports the columns that the database does not compare with a value of their field. A column that is only read
     * works as long as no query compares it.
     */
    private void validateParameters(
            Class<? extends Data> type,
            Model<?, ?> model,
            List<Column> columns,
            SchemaReads reads,
            DatabaseSchema schema,
            String qualifiedTableName,
            List<SchemaValidationError> errors
    ) {
        for (Column column : reads.parameterCheck.findRefused(model.qualifiedName(reads.dialect), columns)) {
            boolean required = isWritten(type, column) || model.queryColumns().contains(column);
            DbColumn dbColumn = schema.getColumn(model.name(), column.name()).orElseThrow();
            errors.add(new SchemaValidationError(type, required ? ErrorKind.TYPE_INCOMPATIBLE : ErrorKind.TYPE_NARROWING,
                    "Column '%s' in table '%s': the database does not compare SQL type '%s' (%d) with a value of Java type %s.%s"
                            .formatted(column.name(), qualifiedTableName, dbColumn.typeName(), dbColumn.dataType(),
                                    describeType(column), uuidHint(column, typeCode(reads.dialect, dbColumn.dataType(), dbColumn.typeName()),
                                            reads.dialect.jdbcTypeName(dbColumn.typeName())))));
        }
    }

    /** Returns whether an insert or an update writes the column. */
    private static boolean isWritten(Class<? extends Data> type, Column column) {
        return Entity.class.isAssignableFrom(type)
                && (column.primaryKey() || column.insertable() || column.updatable());
    }

    /**
     * Returns the type code of a column. Where the code of the driver does not tell the type, it is the code of the
     * type that the dialect names. A database that types the values rather than the columns holds what the code of the
     * driver says as well.
     */
    private static int typeCode(SqlDialect dialect, int dataType, String typeName) {
        String jdbcTypeName = dialect.jdbcTypeName(typeName);
        return jdbcTypeName.equals(typeName) || !dialect.reportsExpressionTypes()
                ? dataType
                : JDBCType.valueOf(jdbcTypeName).getVendorTypeNumber();
    }

    /** Checks a type of a field with that of a column, or of a column of a result. */
    @FunctionalInterface
    private interface TypeCheck {

        Compatibility check(Class<?> javaType, int typeCode, String typeName);
    }

    /** Checks whether a column holds the values of its field in the form in which they are stored. */
    private static Compatibility check(TypeCheck check, Column column, int typeCode, String typeName) {
        if (storesUuid(column, String.class)) {
            return checkUuidText(check, typeCode, typeName);
        }
        if (ColumnComparison.storesJson(column)) {
            // JSON is a text, for a column that has no type for it.
            return check.check(String.class, typeCode, typeName);
        }
        return check.check(storesEnumName(column) ? column.valueType() : column.parameterType(), typeCode, typeName);
    }

    /** Checks whether a column holds a UUID as a text, which the type that the database has for a UUID does not. */
    private static Compatibility checkUuidText(TypeCheck check, int typeCode, String typeName) {
        Compatibility compatibility = check.check(UUID.class, typeCode, typeName);
        return compatibility == Compatibility.COMPATIBLE
                ? check.check(String.class, typeCode, typeName)
                : compatibility;
    }

    /** Returns whether a column holds a UUID that is bound as the given type. */
    private static boolean storesUuid(Column column, Class<?> parameterType) {
        return column.valueType() == UUID.class && column.parameterType() == parameterType;
    }

    private static boolean storesEnumName(Column column) {
        return column.valueType().isEnum() && column.parameterType() == String.class;
    }

    /** Returns the type of a column as a message names it, with the form in which an enum or a UUID is stored. */
    private static String describeType(Column column) {
        String name = "'%s'".formatted(column.valueType().getSimpleName());
        if (storesUuid(column, String.class)) {
            return "%s (stored as text)".formatted(name);
        }
        if (storesUuid(column, ByteBuffer.class)) {
            return "%s (stored as 16 bytes)".formatted(name);
        }
        if (!column.valueType().isEnum()) {
            return name;
        }
        return "%s (stored by its %s)".formatted(name, storesEnumName(column) ? "name" : "ordinal");
    }

    /** Returns what to change where the column holds the value in another form, and an empty text for any other. */
    private String formHint(Column column, int typeCode, String typeName) {
        return column.valueType().isEnum()
                ? enumHint(column, typeCode, typeName)
                : uuidHint(column, typeCode, typeName);
    }

    /** Returns which form of a UUID fits the column, and an empty text if none does or the field is no UUID. */
    private String uuidHint(Column column, int typeCode, String typeName) {
        if (column.valueType() != UUID.class) {
            return "";
        }
        UuidType form;
        // A text column takes a text on every database, also where the default is another type.
        if (checkUuidText(typeCompatibility::check, typeCode, typeName) == Compatibility.COMPATIBLE) {
            form = UuidType.TEXT;
        } else if (typeCompatibility.check(UUID.class, typeCode, typeName) == Compatibility.COMPATIBLE) {
            form = UuidType.NATIVE;
        } else if (typeCompatibility.check(ByteBuffer.class, typeCode, typeName) == Compatibility.COMPATIBLE) {
            form = UuidType.BINARY;
        } else {
            return "";
        }
        return " Declare @DbUuid(%s) on %s to use this column.".formatted(form,
                column.foreignKey() ? "the key it refers to," : "the field");
    }

    /** Returns what to change for an enum that the column holds in its other form. */
    private String enumHint(Column column, int typeCode, String typeName) {
        boolean byName = storesEnumName(column);
        Class<?> otherType = byName ? Integer.class : column.valueType();
        if (typeCompatibility.check(otherType, typeCode, typeName) != Compatibility.COMPATIBLE) {
            return "";
        }
        return " Declare @DbEnum(%s) on %s to use its %s.".formatted(byName ? "ORDINAL" : "NAME",
                column.foreignKey() ? "the key it refers to," : "the field", byName ? "ordinal" : "name");
    }

    /**
     * Reports a type of a field that does not fit the type of its column.
     *
     * @param location where the column is, as the message names it.
     * @param hint what to change where the types are not compatible; empty where there is nothing to suggest.
     */
    private static void reportType(
            Class<? extends Data> type,
            Column column,
            Compatibility compatibility,
            int dataType,
            String typeName,
            String location,
            String hint,
            List<SchemaValidationError> errors
    ) {
        String javaType = describeType(column);
        switch (compatibility) {
            case COMPATIBLE -> { }
            case NARROWING -> errors.add(new SchemaValidationError(type, ErrorKind.TYPE_NARROWING,
                    "Column '%s' in %s: Java type %s mapped to SQL type '%s' (%d) may involve precision or range loss."
                            .formatted(column.name(), location, javaType, typeName, dataType)));
            case CONVERTED -> errors.add(new SchemaValidationError(type, ErrorKind.TYPE_NARROWING,
                    "Column '%s' in %s: Java type %s is read from SQL type '%s' (%d), which fails for a value that the driver cannot convert. A cast in the query avoids this."
                            .formatted(column.name(), location, javaType, typeName, dataType)));
            case INCOMPATIBLE -> errors.add(new SchemaValidationError(type, ErrorKind.TYPE_INCOMPATIBLE,
                    "Column '%s' in %s: Java type %s is not compatible with SQL type '%s' (%d).%s"
                            .formatted(column.name(), location, javaType, typeName, dataType, hint)));
        }
    }

    /**
     * Returns whether a column is left out of the check: the field that maps it, or a field that holds that one, such as
     * an inline record, is annotated with {@link DbIgnore}.
     */
    private static boolean isIgnored(Class<? extends Data> type, Column column) {
        String fieldPath = column.metamodel().fieldPath();
        int end = 0;
        while (end < fieldPath.length()) {
            int separator = fieldPath.indexOf('.', end + 1);
            end = separator == -1 ? fieldPath.length() : separator;
            try {
                if (RecordReflection.getRecordField(type, fieldPath.substring(0, end)).isAnnotationPresent(DbIgnore.class)) {
                    return true;
                }
            } catch (SqlTemplateException e) {
                return false;  // A column that no field of the type maps has no annotation.
            }
        }
        return false;
    }
}
