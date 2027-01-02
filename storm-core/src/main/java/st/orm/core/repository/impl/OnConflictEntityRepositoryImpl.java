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
package st.orm.core.repository.impl;

import static java.util.function.Predicate.not;
import static st.orm.core.template.SqlInterceptor.intercept;
import static st.orm.core.template.TemplateString.combine;
import static st.orm.core.template.TemplateString.raw;
import static st.orm.core.template.Templates.table;
import static st.orm.core.template.impl.BatchRowCounts.allSucceeded;
import static st.orm.core.template.impl.StringTemplates.flatten;
import static st.orm.spi.SqlOperation.INSERT;

import java.math.BigInteger;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.Entity;
import st.orm.NoResultException;
import st.orm.NonUniqueResultException;
import st.orm.PersistenceException;
import st.orm.core.repository.EntityRepository;
import st.orm.core.spi.EntityCache;
import st.orm.core.template.Column;
import st.orm.core.template.Model;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.PreparedQuery;
import st.orm.core.template.Query;
import st.orm.core.template.TemplateString;
import st.orm.core.template.impl.ConsumedQueries;

/**
 * Implementation of {@link EntityRepository} for dialects that upsert through the
 * {@code INSERT ... ON CONFLICT (<primary_keys>) DO UPDATE SET ...} clause with the {@code EXCLUDED}
 * pseudo-table.
 *
 * @since 1.14
 */
public class OnConflictEntityRepositoryImpl<E extends Entity<ID>, ID>
        extends EntityRepositoryImpl<E, ID> {

    protected OnConflictEntityRepositoryImpl(ORMTemplate ormTemplate, Model<E, ID> model) {
        super(ormTemplate, model);
    }

    private TemplateString getVersionString(Class<? extends Data> type, Column column) {
        TemplateString columnName = TemplateString.of(column.qualifiedName(ormTemplate.dialect()));
        TemplateString updateExpression = switch (column.type()) {
            case Class<?> c when Integer.TYPE.isAssignableFrom(c)
                    || Long.TYPE.isAssignableFrom(c)
                    || Integer.class.isAssignableFrom(c)
                    || Long.class.isAssignableFrom(c)
                    || BigInteger.class.isAssignableFrom(c) -> raw("\0.\0 + 1", table(type), columnName);
            case Class<?> c when Instant.class.isAssignableFrom(c)
                    || Date.class.isAssignableFrom(c)
                    || Calendar.class.isAssignableFrom(c)
                    || Timestamp.class.isAssignableFrom(c) -> TemplateString.of(ormTemplate.dialect().currentTimestamp());
            default ->
                    throw new PersistenceException("Unsupported version type: %s.".formatted(column.type().getSimpleName()));
        };
        return flatten(raw("\0 = \0", columnName, updateExpression));
    }

    /**
     * Constructs the conflict clause for an upsert.
     *
     * <p>This method builds an "ON CONFLICT (&lt;primary_keys&gt;) DO UPDATE SET ..." clause.
     * For non-primary key columns, it assigns the value from the EXCLUDED pseudo-table.
     * Version columns are updated using {@link #getVersionString(Class, Column)}.</p>
     *
     * @param versionAware a flag that will be set if a version column is encountered.
     * @return the conflict clause as a TemplateString.
     */
    protected TemplateString onConflictClause(AtomicBoolean versionAware) {
        var dialect = ormTemplate.dialect();
        // Determine the conflict target from primary key columns.
        String conflictTarget = model.declaredColumns().stream()
                .filter(Column::primaryKey)
                .map(c -> c.qualifiedName(dialect))
                .reduce("%s, %s"::formatted)
                .orElseThrow(() -> new PersistenceException("No primary key defined."));
        // Build the assignment list for non-primary key updatable columns.
        var assignments = model.declaredColumns().stream()
                .filter(not(Column::primaryKey))
                .filter(Column::updatable)
                .map(column -> {
                    if (column.version()) {
                        versionAware.setPlain(true);
                        return getVersionString(model.type(), column);
                    }
                    return TemplateString.of("%s = EXCLUDED.%s".formatted(column.qualifiedName(dialect), column.qualifiedName(dialect)));
                })
                .reduce((left, right) -> combine(left, TemplateString.of(", "), right))
                .map(st -> combine(TemplateString.of("DO UPDATE SET "), st))
                .orElse(TemplateString.of("DO NOTHING"));
        return flatten(combine(TemplateString.of("\nON CONFLICT ("), TemplateString.of(conflictTarget), raw(") \0", assignments)));
    }

    /**
     * Creates the upsert of the entities as one multi-row statement that returns the primary key of each row it
     * writes, in the order of the entities, whether the statement inserted the row or updated it.
     *
     * @param entities the entities to upsert.
     * @return the query that upserts the entities and returns their primary keys.
     * @since 1.16
     */
    protected Query upsertReturningQuery(Iterable<E> entities) {
        var versionAware = new AtomicBoolean();
        // Keys read back from the statement are generated keys, and a generated key is a single column.
        String primaryKeyName = primaryKeyColumns.getFirst().qualifiedName(ormTemplate.dialect());
        return intercept(sql -> sql.upsert(true).versionAware(versionAware.getPlain()), () ->
                ormTemplate.query(flatten(raw("""
                    INSERT INTO \0
                    VALUES \0\0
                    RETURNING %s""".formatted(primaryKeyName), model.type(), entities,
                        onConflictClause(versionAware)))).managed());
    }

    @Override
    protected void doUpsert(E entity) {
        validateUpsert(entity);
        entityCache().ifPresent(cache -> {
            if (!model.isDefaultPrimaryKey(entity.id())) {
                cache.remove(entity.id());
            }
        });
        var versionAware = new AtomicBoolean();
        intercept(sql -> sql.upsert(true).versionAware(versionAware.getPlain()), () -> {
            var query = ormTemplate.query(flatten(raw("""
                    INSERT INTO \0
                    VALUES \0\0""", model.type(), entity, onConflictClause(versionAware)))).managed();
            query.executeUpdate();
        });
    }

    /**
     * Performs the upsert and reads the primary key back through the driver's generated keys. Dialects with
     * an id-returning path for sequence-generated keys override this method and fall back to this
     * implementation for the other generation strategies.
     */
    @Override
    protected ID doUpsertAndFetchId(E entity) {
        validateUpsert(entity);
        entityCache().ifPresent(cache -> {
            if (!model.isDefaultPrimaryKey(entity.id())) {
                cache.remove(entity.id());
            }
        });
        var versionAware = new AtomicBoolean();
        return intercept(sql -> sql.upsert(true).versionAware(versionAware.getPlain()), () -> {
            try (var query = ConsumedQueries.prepare(ormTemplate.query(flatten(raw("""
                        INSERT INTO \0
                        VALUES \0\0""", model.type(), entity, onConflictClause(versionAware)))).managed())) {
                query.executeUpdate();
                if (isAutoGeneratedPrimaryKey()) {
                    try (var stream = query.getGeneratedKeys(model.primaryKeyType())) {
                        return stream.reduce((ignore1, ignore2) -> {
                            throw failure(INSERT, new NonUniqueResultException("Expected single result, but found more than one."));
                        }).orElseThrow(() -> failure(INSERT, new NoResultException("Expected single result, but found none.")));
                    }
                }
                return entity.id();
            }
        });
    }

    @Override
    protected PreparedQuery prepareUpsertQuery() {
        var bindVars = ormTemplate.createBindVars();
        var versionAware = new AtomicBoolean();
        return intercept(sql -> sql.upsert(true).versionAware(versionAware.getPlain()), () ->
                ConsumedQueries.prepare(ormTemplate.query(flatten(raw("""
                    INSERT INTO \0
                    VALUES \0\0""", model.type(), bindVars, onConflictClause(versionAware)))).managed()));
    }

    @Override
    protected void doUpsertBatch(List<E> batch, PreparedQuery query,
                                 @Nullable EntityCache<E, ID> cache) {
        if (batch.isEmpty()) {
            return;
        }
        batch.stream().map(this::validateUpsert).forEach(query::addBatch);
        if (cache != null) {
            batch.stream()
                    .filter(e -> !model.isDefaultPrimaryKey(e.id()))
                    .forEach(e -> cache.remove(e.id()));
        }
        int[] result = query.executeBatch();
        if (!allSucceeded(result, 0, 1, 2)) {
            throw failure(INSERT, new PersistenceException(upsertFailureMessage(batch.size())));
        }
    }

    @Override
    protected List<ID> doUpsertAndFetchIdsBatch(List<E> batch, PreparedQuery query,
                                                @Nullable EntityCache<E, ID> cache) {
        if (batch.isEmpty()) {
            return List.of();
        }
        batch.stream().map(this::validateUpsert).forEach(query::addBatch);
        if (cache != null) {
            batch.stream()
                    .filter(e -> !model.isDefaultPrimaryKey(e.id()))
                    .forEach(e -> cache.remove(e.id()));
        }
        int[] result = query.executeBatch();
        if (!allSucceeded(result, 0, 1, 2)) {
            throw failure(INSERT, new PersistenceException(upsertFailureMessage(batch.size())));
        }
        if (isAutoGeneratedPrimaryKey()) {
            try (var generatedKeys = query.getGeneratedKeys(model.primaryKeyType())) {
                return generatedKeys.toList();
            }
        }
        return batch.stream().map(Entity::id).toList();
    }
}
