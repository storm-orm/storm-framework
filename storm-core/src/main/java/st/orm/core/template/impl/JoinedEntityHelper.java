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

import static st.orm.core.template.TemplateString.raw;
import static st.orm.core.template.impl.BatchRowCounts.allSucceeded;
import static st.orm.core.template.impl.BatchRowCounts.anyUnknown;
import static st.orm.core.template.impl.BatchRowCounts.knownAffected;
import static st.orm.core.template.impl.BatchRowCounts.unverifiedFailure;
import static st.orm.core.template.impl.RecordReflection.getExtensionFieldNames;
import static st.orm.core.template.impl.RecordReflection.hasDiscriminator;
import static st.orm.spi.SqlOperation.DELETE;
import static st.orm.spi.SqlOperation.INSERT;
import static st.orm.spi.SqlOperation.UPDATE;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.Entity;
import st.orm.Metamodel;
import st.orm.OptimisticLockException;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.Ref;
import st.orm.SqlTemplateException;
import st.orm.UnexpectedRowCountException;
import st.orm.core.spi.ORMReflection;
import st.orm.core.spi.Providers;
import st.orm.core.template.Column;
import st.orm.core.template.Model;
import st.orm.core.template.QueryTemplate;
import st.orm.core.template.Templates;
import st.orm.spi.SqlOperation;

/**
 * Utility for handling multi-table DML operations for joined sealed entity types (Joined Table inheritance).
 *
 * <p>In joined table inheritance, the base table stores common fields and a discriminator, while each permitted
 * subclass has its own extension table with subtype-specific fields. DML operations must target multiple tables:</p>
 * <ul>
 *   <li><b>INSERT</b>: insert into the base table first (to get the generated PK), then into the extension table.</li>
 *   <li><b>UPDATE</b>: update the base table and extension table separately.</li>
 *   <li><b>DELETE</b>: delete from the extension table first (FK constraint), then from the base table.</li>
 * </ul>
 *
 * <p>DML operations use the template engine with partition-aware models. The sealed model (base table) has
 * extension-specific columns marked as non-insertable/non-updatable, so INSERT/UPDATE via the sealed model
 * automatically touches only base fields and the discriminator. The concrete subtype model (extension table)
 * has base non-PK fields marked as non-insertable/non-updatable and PK generation set to NONE, so INSERT/UPDATE
 * via the concrete model touches only PK and extension fields.</p>
 *
 * @since 1.9
 */
public final class JoinedEntityHelper {

    private static final ORMReflection REFLECTION = Providers.getORMReflection();

    private JoinedEntityHelper() {
    }

    /**
     * Inserts a joined entity into both the base and extension tables.
     *
     * @param queryTemplate the query template for executing SQL.
     * @param model the model describing the sealed entity.
     * @param entity the entity to insert.
     * @param <E> the entity type (sealed interface).
     * @param <ID> the primary key type.
     * @throws PersistenceException if the insert fails.
     */
    public static <E extends Entity<ID>, ID> void insert(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            E entity
    ) {
        try {
            insertJoined(queryTemplate, model, entity);
        } catch (SqlTemplateException e) {
            throw new PersistenceException("Failed to construct insert statement for joined entity %s.".formatted(model.type().getSimpleName()), e);
        }
    }

    /**
     * Inserts a joined entity and returns the generated primary key.
     *
     * @param queryTemplate the query template for executing SQL.
     * @param model the model describing the sealed entity.
     * @param entity the entity to insert.
     * @param <E> the entity type (sealed interface).
     * @param <ID> the primary key type.
     * @return the generated primary key.
     * @throws PersistenceException if the insert fails.
     */
    public static <E extends Entity<ID>, ID> ID insertAndFetchId(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            E entity
    ) {
        try {
            return insertJoined(queryTemplate, model, entity);
        } catch (SqlTemplateException e) {
            throw new PersistenceException("Failed to construct insert-and-fetch-id statement for joined entity %s.".formatted(model.type().getSimpleName()), e);
        }
    }

    /**
     * Updates a joined entity in both the base and extension tables.
     *
     * @param queryTemplate the query template for executing SQL.
     * @param model the model describing the sealed entity.
     * @param entity the entity to update.
     * @param <E> the entity type (sealed interface).
     * @param <ID> the primary key type.
     * @throws PersistenceException if the update fails.
     */
    public static <E extends Entity<ID>, ID> void update(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            E entity
    ) {
        try {
            updateJoined(queryTemplate, model, entity);
        } catch (SqlTemplateException e) {
            throw new PersistenceException("Failed to construct update statement for joined entity %s.".formatted(model.type().getSimpleName()), e);
        }
    }

    /**
     * Updates a joined entity that was read as its subtype in this transaction, writing each of its two tables only
     * as far as it changed.
     *
     * <p>A table whose fields are empty is not written, a table with an empty set of fields is written in full, and
     * a table with fields is written with those. The row of the extension table is known to exist, since the entity
     * was read as this subtype, so a table that is not written is not asked whether its row is there.</p>
     *
     * @param queryTemplate the query template for executing SQL.
     * @param model the model describing the sealed entity.
     * @param entity the entity to update.
     * @param base the fields to write to the base table.
     * @param extension the fields to write to the extension table of the entity's subtype.
     * @param <E> the entity type (sealed interface).
     * @param <ID> the primary key type.
     * @throws PersistenceException if the update fails.
     * @since 1.17
     */
    public static <E extends Entity<ID>, ID> void update(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            E entity,
            Optional<Set<Metamodel<?, ?>>> base,
            Optional<Set<Metamodel<?, ?>>> extension
    ) {
        try {
            updateObserved(queryTemplate, model, entity, base, extension);
        } catch (SqlTemplateException e) {
            throw new PersistenceException("Failed to construct update statement for joined entity %s.".formatted(model.type().getSimpleName()), e);
        }
    }

    /**
     * Removes a joined entity from both the extension and base tables.
     *
     * @param queryTemplate the query template for executing SQL.
     * @param model the model describing the sealed entity.
     * @param entity the entity to remove.
     * @param <E> the entity type (sealed interface).
     * @param <ID> the primary key type.
     * @throws PersistenceException if the remove fails.
     */
    public static <E extends Entity<ID>, ID> void remove(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            E entity
    ) {
        try {
            deleteJoined(queryTemplate, model, entity.getClass(), entity.id());
        } catch (SqlTemplateException e) {
            throw new PersistenceException("Failed to construct remove statement for joined entity %s.".formatted(model.type().getSimpleName()), e);
        }
    }

    /**
     * Removes a joined entity by primary key from all extension and base tables.
     *
     * @param queryTemplate the query template for executing SQL.
     * @param model the model describing the sealed entity.
     * @param id the primary key of the entity to remove.
     * @param <E> the entity type (sealed interface).
     * @param <ID> the primary key type.
     * @throws PersistenceException if the remove fails.
     */
    public static <E extends Entity<ID>, ID> void removeById(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            ID id
    ) {
        try {
            deleteJoined(queryTemplate, model, null, id);
        } catch (SqlTemplateException e) {
            throw new PersistenceException("Failed to construct remove-by-id statement for joined entity %s.".formatted(model.type().getSimpleName()), e);
        }
    }

    // ---- Batch operations ----

    /**
     * Inserts a batch of joined entities into both the base and extension tables.
     *
     * <p>Phase 1 inserts all entities into the base table (sealed type), collecting generated keys if applicable.
     * Phase 2 partitions entities by concrete subtype and inserts into the corresponding extension tables.</p>
     *
     * @param queryTemplate the query template for executing SQL.
     * @param model the model describing the sealed entity.
     * @param entities the entities to insert (already validated and transformed by callbacks).
     * @param <E> the entity type (sealed interface).
     * @param <ID> the primary key type.
     * @return the list of generated (or provided) primary keys, one per entity.
     * @throws PersistenceException if the insert fails.
     * @since 1.9
     */
    public static <E extends Entity<ID>, ID> List<ID> insertBatch(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            List<E> entities
    ) {
        if (entities.isEmpty()) {
            return List.of();
        }
        try {
            return insertJoinedBatch(queryTemplate, model, entities);
        } catch (SqlTemplateException e) {
            throw new PersistenceException("Failed to construct batch insert statement for joined entity %s.".formatted(model.type().getSimpleName()), e);
        }
    }

    /**
     * Inserts extension table rows for a batch of joined entities. This method performs Phase 2 of the joined
     * entity batch insert: it partitions the entities by concrete subtype and inserts into the corresponding
     * extension tables.
     *
     * <p>This method is intended for use by dialect-specific implementations that need to perform the base table
     * insert (Phase 1) using a different mechanism (such as an output clause on the insert statement) while
     * reusing the standard extension table insert logic.</p>
     *
     * @param queryTemplate the query template for executing SQL.
     * @param model the model describing the sealed entity.
     * @param entities the entities to insert (already validated and transformed by callbacks).
     * @param ids the primary keys for the entities, in the same order as the entities list.
     * @param <E> the entity type (sealed interface).
     * @param <ID> the primary key type.
     * @throws PersistenceException if the insert fails.
     * @since 1.9
     */
    public static <E extends Entity<ID>, ID> void insertExtensionTables(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            List<E> entities,
            List<ID> ids
    ) {
        if (entities.isEmpty()) {
            return;
        }
        boolean autoGeneratedPrimaryKey = model.declaredColumns().stream()
                .filter(Column::primaryKey)
                .anyMatch(c -> c.generation() != st.orm.GenerationStrategy.NONE);
        try {
            insertExtensionTablesBatch(queryTemplate, model, entities, ids, autoGeneratedPrimaryKey);
        } catch (SqlTemplateException e) {
            throw new PersistenceException("Failed to construct extension table batch insert statement for joined entity %s.".formatted(model.type().getSimpleName()), e);
        }
    }

    /**
     * Updates a batch of joined entities in both the base and extension tables.
     *
     * <p>Phase 1 updates all entities in the base table (sealed type). Phase 2 partitions entities by concrete
     * subtype and updates the corresponding extension tables (only for subtypes with extension fields).</p>
     *
     * @param queryTemplate the query template for executing SQL.
     * @param model the model describing the sealed entity.
     * @param entities the entities to update (already validated and transformed by callbacks).
     * @param <E> the entity type (sealed interface).
     * @param <ID> the primary key type.
     * @throws PersistenceException if the update fails.
     * @since 1.9
     */
    public static <E extends Entity<ID>, ID> void updateBatch(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            List<E> entities
    ) {
        if (entities.isEmpty()) {
            return;
        }
        try {
            updateJoinedBatch(queryTemplate, model, entities);
        } catch (SqlTemplateException e) {
            throw new PersistenceException("Failed to construct batch update statement for joined entity %s.".formatted(model.type().getSimpleName()), e);
        }
    }

    /**
     * Updates a batch of joined entities that were each read as their subtype in this transaction and that write
     * the same fields, as {@link #update(QueryTemplate, Model, Entity, Optional, Optional)} does for one entity.
     *
     * @param queryTemplate the query template for executing SQL.
     * @param model the model describing the sealed entity.
     * @param entities the entities to update (already validated and transformed by callbacks).
     * @param base the fields to write to the base table.
     * @param extension the fields to write to the extension table of each entity's subtype.
     * @param <E> the entity type (sealed interface).
     * @param <ID> the primary key type.
     * @throws PersistenceException if the update fails.
     * @since 1.17
     */
    public static <E extends Entity<ID>, ID> void updateBatch(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            List<E> entities,
            Optional<Set<Metamodel<?, ?>>> base,
            Optional<Set<Metamodel<?, ?>>> extension
    ) {
        try {
            updateObservedBatch(queryTemplate, model, entities, base, extension);
        } catch (SqlTemplateException e) {
            throw new PersistenceException("Failed to construct batch update statement for joined entity %s.".formatted(model.type().getSimpleName()), e);
        }
    }

    /**
     * Removes a batch of joined entities from both extension and base tables.
     *
     * <p>Phase 1 deletes from extension tables first (FK constraints), partitioned by concrete subtype.
     * Phase 2 deletes all entities from the base table.</p>
     *
     * @param queryTemplate the query template for executing SQL.
     * @param model the model describing the sealed entity.
     * @param entities the entities to remove (already validated).
     * @param <E> the entity type (sealed interface).
     * @param <ID> the primary key type.
     * @throws PersistenceException if the remove fails.
     * @since 1.9
     */
    public static <E extends Entity<ID>, ID> void removeBatch(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            List<E> entities
    ) {
        if (entities.isEmpty()) {
            return;
        }
        try {
            deleteJoinedBatch(queryTemplate, model, entities);
        } catch (SqlTemplateException e) {
            throw new PersistenceException("Failed to construct batch remove statement for joined entity %s.".formatted(model.type().getSimpleName()), e);
        }
    }

    /**
     * Removes a batch of joined entities by reference from all extension and base tables.
     *
     * <p>When the concrete type is unknown, attempts DELETE from all extension tables for all IDs
     * (at most one will match per entity), then deletes from the base table.</p>
     *
     * @param queryTemplate the query template for executing SQL.
     * @param model the model describing the sealed entity.
     * @param refs the entity references to remove.
     * @param <E> the entity type (sealed interface).
     * @param <ID> the primary key type.
     * @throws PersistenceException if the remove fails.
     * @since 1.9
     */
    public static <E extends Entity<ID>, ID> void removeBatchByRef(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            List<Ref<E>> refs
    ) {
        if (refs.isEmpty()) {
            return;
        }
        try {
            deleteJoinedBatchByKey(queryTemplate, model, refs);
        } catch (SqlTemplateException e) {
            throw new PersistenceException("Failed to construct batch remove-by-ref statement for joined entity %s.".formatted(model.type().getSimpleName()), e);
        }
    }

    /**
     * Removes a batch of joined entities by primary key from all extension and base tables.
     *
     * <p>As the concrete type is unknown, attempts DELETE from all extension tables for all IDs (at most one will
     * match per entity), then deletes from the base table. An id without a row is not an error.</p>
     *
     * @param queryTemplate the query template for executing SQL.
     * @param model the model describing the sealed entity.
     * @param ids the primary keys of the entities to remove.
     * @param <E> the entity type (sealed interface).
     * @param <ID> the primary key type.
     * @throws PersistenceException if the remove fails.
     * @since 1.16
     */
    public static <E extends Entity<ID>, ID> void removeBatchById(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            List<ID> ids
    ) {
        if (ids.isEmpty()) {
            return;
        }
        try {
            deleteJoinedBatchByKey(queryTemplate, model, ids);
        } catch (SqlTemplateException e) {
            throw new PersistenceException("Failed to construct batch remove-by-id statement for joined entity %s.".formatted(model.type().getSimpleName()), e);
        }
    }

    // ---- Internal implementation ----

    private static boolean hasExtensionFields(Class<?> concreteType, Class<?> sealedType) {
        return !getExtensionFieldNames(concreteType, sealedType).isEmpty();
    }

    /**
     * Deletes extension table rows from all subtypes except the specified concrete type. Used during update to
     * clean up old extension rows when an entity's type has changed.
     *
     * @return the total number of rows deleted across all extension tables.
     */
    private static <ID> int deleteOtherExtensionRows(
            QueryTemplate queryTemplate,
            Class<?> sealedType,
            Class<?> currentConcreteType,
            ID id
    ) throws SqlTemplateException {
        int totalDeleted = 0;
        List<? extends Class<?>> permitted = REFLECTION.getPermittedSubclasses(sealedType);
        for (Class<?> subtype : permitted) {
            if (subtype == currentConcreteType) {
                continue;
            }
            // Skip subtypes without extension fields only when a discriminator exists.
            // When no discriminator, every subtype has an extension table (even PK-only) as type marker.
            if (!hasExtensionFields(subtype, sealedType) && hasDiscriminator(sealedType)) {
                continue;
            }
            totalDeleted += queryTemplate.query(raw("""
                    DELETE FROM \0
                    WHERE \0""", subtype, id))
                    .managed().executeUpdate();
        }
        return totalDeleted;
    }

    /**
     * Deletes the extension table rows of the ids from the extension tables of every subtype except the given one,
     * with one statement per extension table.
     *
     * @return the number of rows deleted.
     */
    private static int deleteExtensionRows(
            QueryTemplate queryTemplate,
            Class<?> sealedType,
            Class<?> exceptType,
            List<?> ids
    ) throws SqlTemplateException {
        int totalDeleted = 0;
        for (Class<?> subtype : REFLECTION.getPermittedSubclasses(sealedType)) {
            if (subtype == exceptType) {
                continue;
            }
            // Skip subtypes without extension fields only when a discriminator exists.
            // When no discriminator, every subtype has an extension table (even PK-only) as type marker.
            if (!hasExtensionFields(subtype, sealedType) && hasDiscriminator(sealedType)) {
                continue;
            }
            totalDeleted += queryTemplate.query(raw("""
                    DELETE FROM \0
                    WHERE \0""", subtype, ids))
                    .managed().executeUpdate();
        }
        return totalDeleted;
    }

    private static <E extends Entity<ID>, ID> List<ID> ids(List<E> entities) {
        return entities.stream().map(Entity::id).toList();
    }

    @SuppressWarnings("unchecked")
    private static <E> E reconstructWithPk(E entity, Object generatedPk) {
        var recordType = REFLECTION.getRecordType(entity.getClass());
        var fields = recordType.fields();
        Object[] args = new Object[fields.size()];
        for (int i = 0; i < fields.size(); i++) {
            args[i] = fields.get(i).isAnnotationPresent(PK.class)
                    ? generatedPk
                    : REFLECTION.getRecordValue(entity, i);
        }
        try {
            var constructor = recordType.constructor();
            constructor.setAccessible(true);
            return (E) constructor.newInstance(args);
        } catch (Exception e) {
            throw new PersistenceException("Failed to reconstruct entity %s with generated key.".formatted(entity.getClass().getSimpleName()), e);
        }
    }

    private static <E extends Entity<ID>, ID> ID insertJoined(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            E entity
    ) throws SqlTemplateException {
        Class<E> sealedType = model.type();
        Class<? extends Data> concreteType = (Class<? extends Data>) entity.getClass();
        boolean autoGeneratedPk = model.declaredColumns().stream()
                .filter(Column::primaryKey)
                .anyMatch(c -> c.generation() != st.orm.GenerationStrategy.NONE);
        boolean extensionFields = hasExtensionFields(concreteType, sealedType);
        boolean needsExtensionInsert = extensionFields || !hasDiscriminator(sealedType);
        // Step 1: Base table INSERT (sealed model handles discriminator, filters to base columns).
        ID id;
        if (autoGeneratedPk) {
            try (var query = ConsumedQueries.prepare(queryTemplate.query(raw("""
                    INSERT INTO \0
                    VALUES \0""", sealedType, entity))
                    .managed())) {
                int affected = query.executeUpdate();
                if (affected != 1) {
                    throw rowCountFailure(queryTemplate, INSERT, sealedType, "Insert into base table '%s' failed for entity %s. This may indicate a constraint violation, trigger interference, or that the target row does not exist. %d rows were affected.".formatted(model.name(), sealedType.getSimpleName(), affected), 1, affected);
                }
                try (Stream<ID> keys = query.getGeneratedKeys(model.primaryKeyType())) {
                    id = keys.findFirst().orElseThrow(
                            () -> new PersistenceException("Failed to retrieve generated key."));
                }
            }
        } else {
            int affected = queryTemplate.query(raw("""
                    INSERT INTO \0
                    VALUES \0""", sealedType, entity))
                    .managed().executeUpdate();
            if (affected != 1) {
                throw rowCountFailure(queryTemplate, INSERT, sealedType, "Insert into base table '%s' failed for entity %s. This may indicate a constraint violation, trigger interference, or that the target row does not exist. %d rows were affected.".formatted(model.name(), sealedType.getSimpleName(), affected), 1, affected);
            }
            id = entity.id();
        }
        // Step 2: Extension table INSERT (concrete model filters to PK + extension columns).
        // Always insert into extension table when no discriminator (even if only PK),
        // because the extension table row serves as the type marker.
        if (needsExtensionInsert) {
            E entityWithPk = autoGeneratedPk ? reconstructWithPk(entity, id) : entity;
            int affected = queryTemplate.query(raw("""
                    INSERT INTO \0
                    VALUES \0""", concreteType, entityWithPk))
                    .managed().executeUpdate();
            if (affected != 1) {
                throw rowCountFailure(queryTemplate, INSERT, sealedType, "Insert into extension table failed for entity %s (subtype %s). This may indicate a constraint violation, trigger interference, or that the target row does not exist. %d rows were affected.".formatted(sealedType.getSimpleName(), concreteType.getSimpleName(), affected), 1, affected);
            }
        }
        return id;
    }

    /**
     * Whether an update writes to the base table. A base table that holds the key alone has no column to write, and it
     * has no discriminator, so each of its rows has a row in the extension table of its subtype.
     */
    private static boolean isBaseUpdatable(Model<?, ?> model) {
        return model.declaredColumns().stream().anyMatch(Column::updatable);
    }

    /**
     * Updates the row of the base table with the given fields, or with every field when there are none given. The
     * version lives in this table: a versioned update that matches no row lost its optimistic lock.
     */
    private static <E extends Entity<ID>, ID> void updateBase(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            E entity,
            Set<Metamodel<?, ?>> fields
    ) throws SqlTemplateException {
        if (!isBaseUpdatable(model)) {
            return;
        }
        Class<E> sealedType = model.type();
        var query = queryTemplate.query(raw("""
                UPDATE \0
                SET \0
                WHERE \0""", sealedType, Templates.set(entity, fields), entity))
                .managed();
        int affected = query.executeUpdate();
        if (query.isVersionAware() && affected == 0) {
            throw ExceptionHelper.getExceptionTransformer(queryTemplate, UPDATE, sealedType)
                    .apply(new OptimisticLockException("Update of %s failed due to optimistic lock. The entity may have been modified or deleted by another transaction.".formatted(sealedType.getSimpleName()), null, entity));
        }
        if (affected != 1) {
            throw rowCountFailure(queryTemplate, UPDATE, sealedType, "Update of base table '%s' failed for entity %s. This may indicate a constraint violation, trigger interference, or that the target row does not exist. %d rows were affected.".formatted(model.name(), sealedType.getSimpleName(), affected), 1, affected);
        }
    }

    @SuppressWarnings("unchecked")
    private static <E extends Entity<ID>, ID> void updateObserved(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            E entity,
            Optional<Set<Metamodel<?, ?>>> base,
            Optional<Set<Metamodel<?, ?>>> extension
    ) throws SqlTemplateException {
        if (base.isPresent()) {
            updateBase(queryTemplate, model, entity, base.get());
        }
        if (extension.isPresent()) {
            Class<E> sealedType = model.type();
            Class<? extends Data> concreteType = (Class<? extends Data>) entity.getClass();
            int affected = queryTemplate.query(raw("""
                    UPDATE \0
                    SET \0
                    WHERE \0""", concreteType, Templates.set(entity, extension.get()), entity))
                    .managed().executeUpdate();
            if (affected != 1) {
                throw rowCountFailure(queryTemplate, UPDATE, sealedType, "Update of extension table failed for entity %s (subtype %s). This may indicate a constraint violation, trigger interference, or that the target row does not exist. %d rows were affected.".formatted(sealedType.getSimpleName(), concreteType.getSimpleName(), affected), 1, affected);
            }
        }
    }

    private static <E extends Entity<ID>, ID> void updateJoined(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            E entity
    ) throws SqlTemplateException {
        Class<E> sealedType = model.type();
        Class<? extends Data> concreteType = (Class<? extends Data>) entity.getClass();
        boolean extensionFields = hasExtensionFields(concreteType, sealedType);
        boolean needsExtensionTable = extensionFields || !hasDiscriminator(sealedType);
        // Step 1: Base table UPDATE (sealed model: only base non-PK fields in SET).
        updateBase(queryTemplate, model, entity, Set.of());
        // Step 2: Extension table handling.
        // The extension row may or may not exist independently of the base row: it exists when
        // the entity's subtype hasn't changed, but is absent when the entity's type has changed
        // (e.g., Cat -> Dog). Try UPDATE first; if the row doesn't exist, clean up old extension
        // rows and INSERT into the correct extension table.
        if (needsExtensionTable) {
            boolean extensionRowExists = false;
            if (extensionFields) {
                extensionRowExists = queryTemplate.query(raw("""
                        UPDATE \0
                        SET \0
                        WHERE \0""", concreteType, entity, entity))
                        .managed().executeUpdate() == 1;
            }
            if (!extensionRowExists) {
                // Extension row doesn't exist for the current subtype. Clean up any old extension
                // table rows from other subtypes (handles type changes).
                int deleted = deleteOtherExtensionRows(queryTemplate, sealedType, concreteType, entity.id());
                if (extensionFields && deleted != 1 && !isBaseUpdatable(model)) {
                    throw missingRowFailure(queryTemplate, model, 1, deleted);
                }
                // Insert into the current extension table if there are extension fields (the UPDATE
                // returned 0, so the row doesn't exist) or if the type changed (old rows were
                // deleted from other extension tables, so a new type marker is needed).
                if (extensionFields || deleted > 0) {
                    int extensionRowCount = queryTemplate.query(raw("""
                            INSERT INTO \0
                            VALUES \0""", concreteType, entity))
                            .managed().executeUpdate();
                    if (extensionRowCount != 1) {
                        throw rowCountFailure(queryTemplate, INSERT, sealedType, "Insert into extension table failed for entity %s (subtype %s). This may indicate a constraint violation, trigger interference, or that the target row does not exist. %d rows were affected.".formatted(sealedType.getSimpleName(), concreteType.getSimpleName(), extensionRowCount), 1, extensionRowCount);
                    }
                }
            }
        }
    }

    private static <E extends Entity<ID>, ID> void deleteJoined(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            @Nullable Class<?> concreteTypeOrNull,
            ID id
    ) throws SqlTemplateException {
        Class<E> sealedType = model.type();
        // Step 1: DELETE from extension table(s) first (FK constraint).
        List<? extends Class<?>> permitted = REFLECTION.getPermittedSubclasses(sealedType);
        for (Class<?> subtype : permitted) {
            if (concreteTypeOrNull != null && concreteTypeOrNull != subtype) {
                continue;
            }
            // Skip subtypes without extension fields only when a discriminator exists.
            // When no discriminator, every subtype has an extension table (even PK-only) as type marker.
            if (!hasExtensionFields(subtype, sealedType) && hasDiscriminator(sealedType)) {
                continue;
            }
            if (concreteTypeOrNull != null) {
                // Known concrete type: expect exactly one row deleted.
                int affected = queryTemplate.query(raw("""
                        DELETE FROM \0
                        WHERE \0""", subtype, id))
                        .managed().executeUpdate();
                if (affected != 1) {
                    throw rowCountFailure(queryTemplate, DELETE, sealedType, "Delete from extension table failed for entity %s (subtype %s). This may indicate a constraint violation, trigger interference, or that the target row does not exist. %d rows were affected.".formatted(sealedType.getSimpleName(), subtype.getSimpleName(), affected), 1, affected);
                }
            } else {
                // Unknown concrete type: delete from all extension tables (at most one will match).
                queryTemplate.query(raw("""
                        DELETE FROM \0
                        WHERE \0""", subtype, id))
                        .managed().executeUpdate();
            }
        }
        // Step 2: DELETE from base table.
        int baseResult = queryTemplate.query(raw("""
                DELETE FROM \0
                WHERE \0""", sealedType, id))
                .managed().executeUpdate();
        if (concreteTypeOrNull != null && baseResult != 1) {
            throw rowCountFailure(queryTemplate, DELETE, sealedType, "Delete from base table '%s' failed for entity %s. This may indicate a constraint violation, trigger interference, or that the target row does not exist. %d rows were affected.".formatted(model.name(), sealedType.getSimpleName(), baseResult), 1, baseResult);
        }
    }

    private static <E extends Entity<ID>, ID> List<ID> insertJoinedBatch(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            List<E> entities
    ) throws SqlTemplateException {
        Class<E> sealedType = model.type();
        boolean autoGeneratedPrimaryKey = model.declaredColumns().stream()
                .filter(Column::primaryKey)
                .anyMatch(c -> c.generation() != st.orm.GenerationStrategy.NONE);
        // Phase 1: Base table INSERT.
        List<ID> ids;
        var baseBindVars = queryTemplate.createBindVars();
        try (var baseQuery = ConsumedQueries.prepare(queryTemplate.query(raw("""
                INSERT INTO \0
                VALUES \0""", sealedType, baseBindVars))
                .managed())) {
            entities.forEach(baseQuery::addBatch);
            int[] result = baseQuery.executeBatch();
            if (!allSucceeded(result, 1)) {
                throw batchRowCountFailure(queryTemplate, INSERT, sealedType, "Batch insert into base table '%s' failed for entity %s. This may indicate a constraint violation, trigger interference, or that the target row does not exist.".formatted(model.name(), sealedType.getSimpleName()), result);
            }
            if (autoGeneratedPrimaryKey) {
                try (Stream<ID> keys = baseQuery.getGeneratedKeys(model.primaryKeyType())) {
                    ids = keys.toList();
                }
            } else {
                ids = entities.stream().map(Entity::id).toList();
            }
        }
        // Phase 2: Extension table INSERTs, partitioned by concrete subtype.
        insertExtensionTablesBatch(queryTemplate, model, entities, ids, autoGeneratedPrimaryKey);
        return ids;
    }

    @SuppressWarnings("unchecked")
    private static <E extends Entity<ID>, ID> void insertExtensionTablesBatch(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            List<E> entities,
            List<ID> ids,
            boolean autoGeneratedPrimaryKey
    ) throws SqlTemplateException {
        Class<E> sealedType = model.type();
        Map<Class<?>, List<Integer>> subtypeIndices = new LinkedHashMap<>();
        for (int i = 0; i < entities.size(); i++) {
            subtypeIndices.computeIfAbsent(entities.get(i).getClass(), k -> new ArrayList<>()).add(i);
        }
        for (var entry : subtypeIndices.entrySet()) {
            Class<? extends Data> concreteType = (Class<? extends Data>) entry.getKey();
            boolean extensionFields = hasExtensionFields(concreteType, sealedType);
            boolean needsExtensionInsert = extensionFields || !hasDiscriminator(sealedType);
            if (!needsExtensionInsert) {
                continue;
            }
            var extensionBindVars = queryTemplate.createBindVars();
            try (var extensionQuery = ConsumedQueries.prepare(queryTemplate.query(raw("""
                    INSERT INTO \0
                    VALUES \0""", concreteType, extensionBindVars))
                    .managed())) {
                for (int index : entry.getValue()) {
                    E entity = entities.get(index);
                    E entityWithPrimaryKey = autoGeneratedPrimaryKey
                            ? reconstructWithPk(entity, ids.get(index)) : entity;
                    extensionQuery.addBatch(entityWithPrimaryKey);
                }
                int[] extensionResult = extensionQuery.executeBatch();
                if (!allSucceeded(extensionResult, 1)) {
                    throw batchRowCountFailure(queryTemplate, INSERT, sealedType, "Batch insert into extension table failed for entity %s (subtype %s). This may indicate a constraint violation, trigger interference, or that the target row does not exist.".formatted(sealedType.getSimpleName(), concreteType.getSimpleName()), extensionResult);
                }
            }
        }
    }

    /**
     * Updates the rows of the base table with the given fields, or with every field when there are none given, as
     * {@link #updateBase} does for one entity.
     */
    private static <E extends Entity<ID>, ID> void updateBaseBatch(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            List<E> entities,
            Set<Metamodel<?, ?>> fields
    ) throws SqlTemplateException {
        if (!isBaseUpdatable(model)) {
            return;
        }
        Class<E> sealedType = model.type();
        var bindVars = queryTemplate.createBindVars();
        try (var query = ConsumedQueries.prepare(queryTemplate.query(raw("""
                UPDATE \0
                SET \0
                WHERE \0""", sealedType, Templates.set(bindVars, fields), bindVars))
                .managed())) {
            entities.forEach(query::addBatch);
            int[] result = query.executeBatch();
            if (query.isVersionAware() && anyUnknown(result)) {
                throw ExceptionHelper.getExceptionTransformer(queryTemplate, UPDATE, sealedType)
                        .apply(unverifiedFailure(sealedType, "optimistic locking"));
            }
            if (query.isVersionAware() && IntStream.of(result).anyMatch(count -> count == 0)) {
                throw ExceptionHelper.getExceptionTransformer(queryTemplate, UPDATE, sealedType)
                        .apply(new OptimisticLockException("Batch update of %s failed due to optimistic lock. One or more entities may have been modified or deleted by another transaction.".formatted(sealedType.getSimpleName())));
            }
            if (!allSucceeded(result, 1)) {
                throw batchRowCountFailure(queryTemplate, UPDATE, sealedType, "Batch update of base table '%s' failed for entity %s. This may indicate a constraint violation, trigger interference, or that the target row does not exist.".formatted(model.name(), sealedType.getSimpleName()), result);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static <E extends Entity<ID>, ID> void updateObservedBatch(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            List<E> entities,
            Optional<Set<Metamodel<?, ?>>> base,
            Optional<Set<Metamodel<?, ?>>> extension
    ) throws SqlTemplateException {
        if (base.isPresent()) {
            updateBaseBatch(queryTemplate, model, entities, base.get());
        }
        if (extension.isEmpty()) {
            return;
        }
        Class<E> sealedType = model.type();
        Map<Class<?>, List<E>> subtypes = new LinkedHashMap<>();
        for (E entity : entities) {
            subtypes.computeIfAbsent(entity.getClass(), ignore -> new ArrayList<>()).add(entity);
        }
        for (var entry : subtypes.entrySet()) {
            Class<? extends Data> concreteType = (Class<? extends Data>) entry.getKey();
            var bindVars = queryTemplate.createBindVars();
            try (var query = ConsumedQueries.prepare(queryTemplate.query(raw("""
                    UPDATE \0
                    SET \0
                    WHERE \0""", concreteType, Templates.set(bindVars, extension.get()), bindVars))
                    .managed())) {
                entry.getValue().forEach(query::addBatch);
                int[] result = query.executeBatch();
                if (!allSucceeded(result, 1)) {
                    throw batchRowCountFailure(queryTemplate, UPDATE, sealedType, "Batch update of extension table failed for entity %s (subtype %s). This may indicate a constraint violation, trigger interference, or that the target row does not exist.".formatted(sealedType.getSimpleName(), concreteType.getSimpleName()), result);
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static <E extends Entity<ID>, ID> void updateJoinedBatch(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            List<E> entities
    ) throws SqlTemplateException {
        Class<E> sealedType = model.type();
        // Phase 1: Base table UPDATE.
        updateBaseBatch(queryTemplate, model, entities, Set.of());
        // Phase 2: Extension table handling, partitioned by concrete subtype.
        Map<Class<?>, List<E>> subtypeMap = new LinkedHashMap<>();
        for (E entity : entities) {
            subtypeMap.computeIfAbsent(entity.getClass(), k -> new ArrayList<>()).add(entity);
        }
        for (var entry : subtypeMap.entrySet()) {
            Class<? extends Data> concreteType = (Class<? extends Data>) entry.getKey();
            boolean extensionFields = hasExtensionFields(concreteType, sealedType);
            boolean needsExtensionTable = extensionFields || !hasDiscriminator(sealedType);
            if (!needsExtensionTable) {
                continue;
            }
            List<E> subtypeEntities = entry.getValue();
            List<E> needInsert;
            if (extensionFields) {
                // Try batch UPDATE for entities with extension fields.
                var extensionBindVars = queryTemplate.createBindVars();
                try (var extQuery = ConsumedQueries.prepare(queryTemplate.query(raw("""
                        UPDATE \0
                        SET \0
                        WHERE \0""", concreteType, extensionBindVars, extensionBindVars))
                        .managed())) {
                    subtypeEntities.forEach(extQuery::addBatch);
                    int[] extResult = extQuery.executeBatch();
                    if (anyUnknown(extResult)) {
                        throw ExceptionHelper.getExceptionTransformer(queryTemplate, UPDATE, sealedType)
                                .apply(unverifiedFailure(sealedType, "the subtype of each row"));
                    }
                    needInsert = new ArrayList<>();
                    for (int i = 0; i < extResult.length; i++) {
                        if (extResult[i] == 0) {
                            needInsert.add(subtypeEntities.get(i));
                        } else if (extResult[i] != 1) {
                            throw rowCountFailure(queryTemplate, UPDATE, sealedType, "Batch update of extension table failed for entity %s (subtype %s). This may indicate a constraint violation, trigger interference, or that the target row does not exist. %d rows were affected.".formatted(sealedType.getSimpleName(), concreteType.getSimpleName(), extResult[i]), 1, extResult[i]);
                        }
                    }
                    if (!needInsert.isEmpty()) {
                        // The type changed: the row of the previous subtype goes, the row of this one is inserted below.
                        int deleted = deleteExtensionRows(queryTemplate, sealedType, concreteType, ids(needInsert));
                        if (deleted != needInsert.size() && !isBaseUpdatable(model)) {
                            throw missingRowFailure(queryTemplate, model, needInsert.size(), deleted);
                        }
                    }
                }
            } else {
                // PK-only extension table (no discriminator). Check if type changed by deleting
                // from other extension tables.
                needInsert = new ArrayList<>();
                for (E entity : subtypeEntities) {
                    int deleted = deleteOtherExtensionRows(queryTemplate, sealedType, concreteType, entity.id());
                    if (deleted > 0) {
                        needInsert.add(entity);
                    }
                }
            }
            // Insert extension rows for entities where the UPDATE returned 0 (type changed).
            if (!needInsert.isEmpty()) {
                var insertBindVars = queryTemplate.createBindVars();
                try (var insertQuery = ConsumedQueries.prepare(queryTemplate.query(raw("""
                        INSERT INTO \0
                        VALUES \0""", concreteType, insertBindVars))
                        .managed())) {
                    needInsert.forEach(insertQuery::addBatch);
                    int[] insertResult = insertQuery.executeBatch();
                    if (!allSucceeded(insertResult, 1)) {
                        throw batchRowCountFailure(queryTemplate, INSERT, sealedType, "Batch insert into extension table failed for entity %s (subtype %s). This may indicate a constraint violation, trigger interference, or that the target row does not exist.".formatted(sealedType.getSimpleName(), concreteType.getSimpleName()), insertResult);
                    }
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static <E extends Entity<ID>, ID> void deleteJoinedBatch(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            List<E> entities
    ) throws SqlTemplateException {
        Class<E> sealedType = model.type();
        // Phase 1: DELETE from extension tables first (FK constraint).
        Map<Class<?>, List<E>> subtypeMap = new LinkedHashMap<>();
        for (E entity : entities) {
            subtypeMap.computeIfAbsent(entity.getClass(), k -> new ArrayList<>()).add(entity);
        }
        for (var entry : subtypeMap.entrySet()) {
            Class<? extends Data> concreteType = (Class<? extends Data>) entry.getKey();
            if (!hasExtensionFields(concreteType, sealedType) && hasDiscriminator(sealedType)) {
                continue;
            }
            var extBindVars = queryTemplate.createBindVars();
            try (var extQuery = ConsumedQueries.prepare(queryTemplate.query(raw("""
                    DELETE FROM \0
                    WHERE \0""", concreteType, extBindVars))
                    .managed())) {
                entry.getValue().forEach(extQuery::addBatch);
                int[] extResult = extQuery.executeBatch();
                if (!allSucceeded(extResult, 1)) {
                    throw batchRowCountFailure(queryTemplate, DELETE, sealedType, "Batch delete from extension table failed for entity %s (subtype %s). This may indicate a constraint violation, trigger interference, or that the target row does not exist.".formatted(sealedType.getSimpleName(), concreteType.getSimpleName()), extResult);
                }
            }
        }
        // Phase 2: DELETE from base table.
        var baseBindVars = queryTemplate.createBindVars();
        try (var baseQuery = ConsumedQueries.prepare(queryTemplate.query(raw("""
                DELETE FROM \0
                WHERE \0""", sealedType, baseBindVars))
                .managed())) {
            entities.forEach(baseQuery::addBatch);
            int[] result = baseQuery.executeBatch();
            if (!allSucceeded(result, 1)) {
                throw batchRowCountFailure(queryTemplate, DELETE, sealedType, "Batch delete from base table '%s' failed for entity %s. This may indicate a constraint violation, trigger interference, or that the target row does not exist.".formatted(model.name(), sealedType.getSimpleName()), result);
            }
        }
    }

    /**
     * Deletes the rows identified by the keys, ids or refs, from all extension tables and the base table.
     */
    private static <E extends Entity<ID>, ID> void deleteJoinedBatchByKey(
            QueryTemplate queryTemplate,
            Model<E, ID> model,
            List<?> keys
    ) throws SqlTemplateException {
        Class<E> sealedType = model.type();
        List<? extends Class<?>> permitted = REFLECTION.getPermittedSubclasses(sealedType);
        // Phase 1: DELETE from all extension tables (unknown concrete type).
        for (Class<?> subtype : permitted) {
            if (!hasExtensionFields(subtype, sealedType) && hasDiscriminator(sealedType)) {
                continue;
            }
            queryTemplate.query(raw("""
                    DELETE FROM \0
                    WHERE \0""", subtype, keys))
                    .managed().executeUpdate();
        }
        // Phase 2: DELETE from base table.
        queryTemplate.query(raw("""
                DELETE FROM \0
                WHERE \0""", sealedType, keys))
                .managed().executeUpdate();
    }

    /**
     * Maps a statement of a joined entity write that affected another number of rows than it expected to the
     * exception thrown to the caller, through the template's exception mapper.
     */
    private static RuntimeException rowCountFailure(QueryTemplate queryTemplate, SqlOperation operation,
                                                    Class<? extends Data> type, String message,
                                                    int expectedRowCount, int actualRowCount) {
        return ExceptionHelper.getExceptionTransformer(queryTemplate, operation, type)
                .apply(new UnexpectedRowCountException(message, expectedRowCount, actualRowCount));
    }

    /**
     * The failure of an update that found no row in any extension table, where the base table has no column whose
     * update reports the missing row.
     */
    private static RuntimeException missingRowFailure(QueryTemplate queryTemplate, Model<? extends Data, ?> model,
                                                      int expectedRowCount, int actualRowCount) {
        return rowCountFailure(queryTemplate, UPDATE, model.type(), "Update of %s failed. The target row does not exist in the table of any subtype. %d rows were found.".formatted(model.type().getSimpleName(), actualRowCount), expectedRowCount, actualRowCount);
    }

    /**
     * Maps a batch of a joined entity write in which one or more statements did not affect exactly one row to the
     * exception thrown to the caller, through the template's exception mapper. The actual row count is the sum of
     * the counts the driver reported per statement.
     */
    private static RuntimeException batchRowCountFailure(QueryTemplate queryTemplate, SqlOperation operation,
                                                         Class<? extends Data> type, String message, int[] result) {
        int affected = knownAffected(result);
        return rowCountFailure(queryTemplate, operation, type,
                "%s %d rows were affected for a batch of %d.".formatted(message, affected, result.length),
                result.length, affected);
    }
}
