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

import static st.orm.DirtyCheck.INSTANCE;
import static st.orm.DirtyCheck.VALUE;
import static st.orm.StormConfig.*;
import static st.orm.UpdateMode.ENTITY;
import static st.orm.UpdateMode.FIELD;
import static st.orm.UpdateMode.OFF;
import static st.orm.core.spi.StormConfigHelper.*;

import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import st.orm.Data;
import st.orm.DirtyCheck;
import st.orm.DynamicUpdate;
import st.orm.Entity;
import st.orm.Metamodel;
import st.orm.StormConfig;
import st.orm.UpdateMode;
import st.orm.core.spi.EntityCache;
import st.orm.core.spi.ORMReflection;
import st.orm.core.spi.Providers;
import st.orm.core.spi.RowIdentity;
import st.orm.core.template.Column;
import st.orm.core.template.Model;
import st.orm.mapping.RecordField;
import st.orm.mapping.RecordType;

/**
 * Determines which fields of an entity are considered dirty for update purposes.
 *
 * <p>This class compares the current entity instance with the state that was observed when the entity was read within
 * the same transaction.</p>
 *
 * <p>The result of this comparison is interpreted according to {@link UpdateMode}:</p>
 * <ul>
 *   <li>{@link UpdateMode#ENTITY}: column-level dirty checking is used only to decide whether any change exists; if so,
 *       a full-row UPDATE is generated.</li>
 *   <li>{@link UpdateMode#FIELD}: column-level dirty checking is used to select which columns are included in the
 *       UPDATE.</li>
 * </ul>
 *
 * <p>The default update mode can be configured via the {@code storm.update.default_mode} property
 * (see {@link StormConfig}).</p>
 *
 * <p>When dynamic updates are enabled, different UPDATE statement shapes may be generated depending on which fields are
 * dirty. The {@code storm.update.max_shapes} property limits the number of distinct shapes that may be generated.
 * Once the limit is exceeded, a full-entity update is used to preserve batching efficiency.</p>
 *
 * <p>Dirty checking is performed for all <strong>updatable columns</strong> of the entity. This includes any record
 * components that map to columns that can be updated (as defined by {@link Column#updatable()}). Non-updatable columns
 * are ignored.</p>
 *
 * <p>Dirty checks are performed via the entity {@link Metamodel} for each updatable column. If a generated metamodel
 * implementation is available (Java annotation processor / Kotlin KSP), the generated, type-specific equality checks
 * are used to avoid reflection and prevent boxing for primitive fields. If no generated implementation is available,
 * reflective accessors are used and type-appropriate equality checks for primitive fields are applied where possible.</p>
 *
 * <p>By default, dirty checking is based on <em>identity</em>. A field is considered dirty as soon as its extracted
 * value is no longer identical. Value-based dirty checking can be enabled by setting the
 * {@code storm.update.dirty_check} property to {@code value} (see {@link StormConfig}). In this mode, values are
 * compared by semantic equality after a fast identity
 * check when applicable.</p>
 *
 * <p>The dirty checking strategy can also be configured per entity using {@link DynamicUpdate#dirtyCheck()}.</p>
 *
 * <p>A sealed entity is configured on its sealed type, and its subtypes share the observed state of the hierarchy.
 * Two records of the same subtype are compared through the fields that subtype declares; a record of another subtype
 * than the one that was read is a change of every column.</p>
 *
 * <p>When performing dynamic updates, the version field is always included if present.</p>
 *
 * @param <E> the entity type
 * @param <ID> the entity identifier type
 * @since 1.7
 */
@SuppressWarnings("OptionalUsedAsFieldOrParameterType")
public final class DirtySupport<E extends Entity<ID>, ID> {

    private static final Logger LOGGER = LoggerFactory.getLogger(DirtySupport.class);
    private static final ORMReflection REFLECTION = Providers.getORMReflection();
    private static final DirtyCheckMetrics dirtyCheckMetrics = DirtyCheckMetrics.getInstance();

    // Implementation note: dirty field checks can be performed efficiently due to the immutable record types.

    /**
     * Marker for a clean entity (no dirty fields).
     */
    private static final Optional<Set<Metamodel<?, ?>>> CLEAN = Optional.empty();

    /**
     * Marker indicating that at least one field is dirty, without enumerating specific fields.
     *
     * <p>This marker is used for {@link UpdateMode#OFF} and {@link UpdateMode#ENTITY} (where the existence of a change
     * is sufficient), and as a fallback when field enumeration is not available.</p>
     */
    private static final Optional<Set<Metamodel<?, ?>>> DIRTY = Optional.of(Set.of());

    private final Model<E, ID> model;
    private final UpdateMode updateMode;
    private final DirtyCheck dirtyCheck;
    private final Column versionColumn;
    private final ConcurrentMap<BitSet, Set<Metamodel<?, ?>>> dirtyFieldsCache = new ConcurrentHashMap<>();

    /**
     * Whether the model is of a sealed entity, whose columns are rooted at the subtype that first declares their
     * field rather than at the record being compared.
     */
    private final boolean sealed;

    /**
     * The metamodels a record of a subtype of a sealed entity reads the declared columns through, aligned to
     * {@link Model#declaredColumns()}: {@code null} for the discriminator, which maps no field, and for a column
     * whose field the subtype does not declare.
     */
    private final ConcurrentMap<Class<?>, Metamodel<Data, ?>[]> subtypeMetamodels = new ConcurrentHashMap<>();
    private final boolean updatable;
    private final UpdateMode defaultUpdateMode;
    private final DirtyCheck defaultDirtyCheck;
    private final int maxShapes;

    DirtySupport(Model<E, ID> model, StormConfig config) {
        this.model = model;
        this.defaultUpdateMode = getEnum(config, UPDATE_DEFAULT_MODE, UpdateMode.class, UpdateMode.ENTITY);
        this.defaultDirtyCheck = getEnum(config, UPDATE_DIRTY_CHECK, DirtyCheck.class, DirtyCheck.INSTANCE);
        this.maxShapes = Math.max(1, getInt(config, UPDATE_MAX_SHAPES, 5));
        RecordType recordType = model.recordType();
        this.sealed = model.type().isSealed();
        this.updateMode = getUpdateMode(recordType);
        this.dirtyCheck = getDirtyCheck(recordType);
        this.updatable = model.declaredColumns().stream().anyMatch(Column::updatable);
        this.versionColumn = model.declaredColumns().stream().filter(Column::version).findAny().orElse(null);
        dirtyCheckMetrics.registerEntity(model.type().getName(), updateMode.name(), dirtyCheck.name(), maxShapes);
        LOGGER.debug("{}: updateMode={}, dirtyCheck={}, maxShapes={}", model.type().getSimpleName(), updateMode, dirtyCheck, maxShapes);
    }

    /**
     * Returns the {@link DynamicUpdate} annotation that applies to the given record type, or {@code null} if there
     * is none. The subtypes of a sealed entity are written through the model of the sealed type, so the annotation
     * of the sealed type applies to each of them.
     */
    @SuppressWarnings("unchecked")
    private static @Nullable DynamicUpdate dynamicUpdate(RecordType recordType) {
        Class<?> type = recordType.type();
        if (RowIdentity.isSealedSubtype(type)) {
            return RowIdentity.entityType((Class<? extends Entity<?>>) type).getAnnotation(DynamicUpdate.class);
        }
        return recordType.getAnnotation(DynamicUpdate.class);
    }

    /**
     * Returns the metamodels a record of the given subtype of a sealed entity reads the declared columns through.
     */
    @SuppressWarnings("unchecked")
    private Metamodel<Data, ?>[] subtypeMetamodels(Class<?> subtype) {
        Set<String> fieldNames = new HashSet<>();
        for (RecordField field : REFLECTION.getRecordType(subtype).fields()) {
            fieldNames.add(field.name());
        }
        List<Column> columns = model.declaredColumns();
        var metamodels = new Metamodel[columns.size()];
        for (int i = 0; i < metamodels.length; i++) {
            Metamodel<Data, ?> metamodel = columns.get(i).metamodel();
            String fieldPath = metamodel.fieldPath();
            int dot = fieldPath.indexOf('.');
            if (!fieldNames.contains(dot < 0 ? fieldPath : fieldPath.substring(0, dot))) {
                continue;
            }
            metamodels[i] = metamodel.root() == subtype
                    ? metamodel
                    : Metamodel.of((Class<? extends Data>) subtype, fieldPath);
        }
        return metamodels;
    }

    /**
     * Returns the effective {@link UpdateMode} for the given record type using the given config for defaults.
     *
     * <p>If the record type is annotated with {@link DynamicUpdate}, the annotation value is used. Otherwise, the
     * configured default update mode applies.</p>
     *
     * @param recordType the entity record type.
     * @param config the Storm configuration to use for the default update mode.
     * @return the effective update mode for the given record type.
     */
    public static UpdateMode getUpdateMode(RecordType recordType, StormConfig config) {
        DynamicUpdate dynamicUpdate = dynamicUpdate(recordType);
        if (dynamicUpdate != null) {
            return dynamicUpdate.value();
        }
        return getEnum(config, UPDATE_DEFAULT_MODE, UpdateMode.class, UpdateMode.ENTITY);
    }

    /**
     * Returns the effective {@link UpdateMode} for the given record type.
     *
     * <p>If the record type is annotated with {@link DynamicUpdate}, the annotation value is used. Otherwise, the
     * globally configured default update mode applies.</p>
     *
     * <p>The default update mode can be configured via the {@code storm.update.default_mode} property
     * (see {@link StormConfig}). If the property is not set, the default is {@link UpdateMode#ENTITY}.</p>
     *
     * @param recordType the entity record type.
     * @return the effective update mode for the given record type.
     */
    public UpdateMode getUpdateMode(RecordType recordType) {
        DynamicUpdate dynamicUpdate = dynamicUpdate(recordType);
        return dynamicUpdate == null ? defaultUpdateMode : dynamicUpdate.value();
    }

    /**
     * Returns the effective {@link DirtyCheck} strategy for the given record type.
     *
     * <p>If the record type is annotated with {@link DynamicUpdate} and the {@link DynamicUpdate#dirtyCheck()}
     * attribute is set to a value other than {@link DirtyCheck#DEFAULT}, that value is used.</p>
     *
     * <p>Otherwise, the globally configured dirty check strategy applies.</p>
     *
     * <p>The default dirty check strategy can be configured via the {@code storm.update.dirty_check} property
     * (see {@link StormConfig}). If the property is not set, the default strategy is
     * {@link DirtyCheck#INSTANCE}.</p>
     *
     * @param recordType the entity record type.
     * @return the effective dirty check strategy for the given record type.
     */
    public DirtyCheck getDirtyCheck(RecordType recordType) {
        DynamicUpdate dynamicUpdate = dynamicUpdate(recordType);
        if (dynamicUpdate == null) {
            return defaultDirtyCheck;
        }
        DirtyCheck configured = dynamicUpdate.dirtyCheck();
        return configured == DirtyCheck.DEFAULT ? defaultDirtyCheck : configured;
    }

    /**
     * Returns the maximum number of distinct update shapes that may be generated when dynamic updates are enabled.
     *
     * <p>This value is configured via the {@code storm.update.max_shapes} property (see {@link StormConfig}). It limits the number of
     * different column combinations that UPDATE statements may be generated for.</p>
     *
     * <p>If the limit is exceeded, a full-entity update is used to avoid excessive statement fan-out and preserve
     * batching efficiency.</p>
     *
     * @return the maximum number of allowed update shapes
     */
    public int getMaxShapes() {
        return maxShapes;
    }

    private boolean fieldsEqual(Metamodel<Data, ?> metamodel, E a, E b) {
        return switch (dirtyCheck) {
            case INSTANCE -> metamodel.isIdentical(a, b);
            case VALUE -> metamodel.isSame(a, b);
            case DEFAULT -> switch (defaultDirtyCheck) {
                case INSTANCE -> metamodel.isIdentical(a, b);
                case VALUE -> metamodel.isSame(a, b);
                case DEFAULT -> throw new IllegalStateException("Invalid default dirty check mode.");
            };
        };
    }

    /**
     * Whether an update has a column to write. A row that consists of its key has none, so it is never dirty.
     */
    boolean isUpdatable() {
        return updatable;
    }

    /**
     * Returns the set of fields that are considered dirty for this entity instance.
     *
     * <p>The comparison is performed against the cached state of the same entity within the current transaction. Only
     * fields that map to updatable columns are evaluated.</p>
     *
     * <p>Each field is compared using its associated {@link Metamodel}, and a field is marked dirty as soon as its
     * extracted value differs according to the configured {@link DirtyCheck} strategy.</p>
     *
     * <p>For fields backed by nested record components, the comparison is performed at the level of the top-level field
     * that maps to the column. Nested records are treated as a single logical unit.</p>
     *
     * <p>The returned optional is interpreted as follows:</p>
     * <ul>
     *   <li>An empty optional indicates that no fields are dirty.</li>
     *   <li>A non-empty optional containing an empty set indicates that at least one field is dirty, but the specific
     *       fields are not enumerated (for example in {@link UpdateMode#OFF} or {@link UpdateMode#ENTITY}).</li>
     *   <li>A non-empty optional containing a non-empty set enumerates the dirty fields (used for
     *       {@link UpdateMode#FIELD}). When present, the version field is included as well.</li>
     * </ul>
     *
     * @param entity the entity to check
     * @param cache the entity cache holding the previously observed state
     * @return an optional describing the dirty state, or an empty optional if no fields are dirty
     */
    Optional<Set<Metamodel<?, ?>>> getDirty(E entity,
                                            @Nullable EntityCache<E, ID> cache) {
        if (!updatable) {
            dirtyCheckMetrics.recordClean();
            return CLEAN;
        }
        if (updateMode == OFF) {
            // Update mode is OFF, treat all fields as dirty.
            dirtyCheckMetrics.recordDirty();
            return DIRTY;
        }
        if (cache == null) {
            // No cache available, assume all fields are dirty.
            dirtyCheckMetrics.recordDirtyCacheMiss();
            return DIRTY;
        }
        // The cache keys by row identity (see RowIdentity), so the lookup hits even when an entity-typed key
        // diverges from the cached state in a non-key column. A miss falls through to the conservative answer:
        // treat every field as dirty and issue a full update.
        var cached = cache.get(entity.id()).orElse(null);
        if (cached == null) {
            // Not cached, assume all fields are dirty.
            dirtyCheckMetrics.recordDirtyCacheMiss();
            return DIRTY;
        }
        if (cached == entity) {
            // Cached, no fields are dirty.
            dirtyCheckMetrics.recordCleanIdentityMatch();
            return CLEAN;
        }
        if (cached.getClass() != entity.getClass()) {
            // A sealed entity written as another subtype than it was read as: every column is written.
            dirtyCheckMetrics.recordDirty();
            return DIRTY;
        }
        // Record update mode and dirty check strategy for checks that reach field comparison.
        recordModeAndStrategy();
        BitSet dirtyFields = updateMode == ENTITY ? null : new BitSet();
        List<Column> columns = model.declaredColumns();
        Metamodel<Data, ?>[] metamodels = sealed
                ? subtypeMetamodels.computeIfAbsent(entity.getClass(), this::subtypeMetamodels)
                : null;
        for (int i = 0; i < columns.size(); i++) {
            Column column = columns.get(i);
            if (!column.updatable()) {
                continue;
            }
            Metamodel<Data, ?> metamodel = metamodels == null ? column.metamodel() : metamodels[i];
            if (metamodel == null) {
                continue;   // The discriminator, or a column the subtype does not hold.
            }
            if (fieldsEqual(metamodel, entity, cached)) {
                dirtyCheckMetrics.recordFieldClean();
                continue;
            }
            dirtyCheckMetrics.recordFieldDirty();
            if (dirtyFields == null) {
                dirtyCheckMetrics.recordDirty();
                return DIRTY;
            }
            dirtyFields.set(column.index() - 1);
        }
        if (dirtyFields == null || dirtyFields.isEmpty()) {
            dirtyCheckMetrics.recordClean();
            return CLEAN;
        }
        dirtyCheckMetrics.recordDirty();
        return Optional.of(dirtyFields(dirtyFields));
    }

    /**
     * Returns the fields of the given dirty columns, with the version field when the entity has one.
     *
     * @param dirtyFields the dirty columns, by their zero-based index in {@link Model#columns()}.
     * @return the fields an update of these columns writes.
     */
    private Set<Metamodel<?, ?>> dirtyFields(BitSet dirtyFields) {
        // A map lookup does not retain its key, so the mutable bit set probes the cache directly; the defensive
        // copy and the new-shape bookkeeping are only needed when the shape is actually inserted. Put-if-absent
        // keeps the new-shape metric exact when two threads race on the same shape: only the winning insert
        // records it.
        var fields = dirtyFieldsCache.get(dirtyFields);
        if (fields == null) {
            Set<Metamodel<?, ?>> set = new HashSet<>();
            for (int i = dirtyFields.nextSetBit(0); i >= 0; i = dirtyFields.nextSetBit(i + 1)) {
                set.add(model.columns().get(i).metamodel());
            }
            if (versionColumn != null) {
                set.add(versionColumn.metamodel());
            }
            var candidate = Set.copyOf(set);
            var existing = dirtyFieldsCache.putIfAbsent((BitSet) dirtyFields.clone(), candidate);
            if (existing == null) {
                dirtyCheckMetrics.recordNewShape(model.type().getSimpleName());
                fields = candidate;
            } else {
                fields = existing;
            }
        }
        return fields;
    }

    /**
     * What an update of a Joined Table entity writes. The entity lives in two tables that are written by two
     * statements, so each table has a dirty state of its own, read as the result of {@link #getDirty}: empty when the
     * table is not written, an empty set when it is written in full, and otherwise the fields that are written.
     *
     * @param base the dirty state of the base table.
     * @param extension the dirty state of the extension table of the entity's subtype.
     * @param observed whether the entity was read as this subtype in this transaction. When it was not, the state is
     *                 unknown: both tables are written in full and the write finds out which subtype the row holds.
     */
    record JoinedDirty(Optional<Set<Metamodel<?, ?>>> base,
                       Optional<Set<Metamodel<?, ?>>> extension,
                       boolean observed) {

        private static final JoinedDirty UNOBSERVED = new JoinedDirty(DIRTY, DIRTY, false);
        private static final JoinedDirty UNCHANGED = new JoinedDirty(CLEAN, CLEAN, true);

        /** Both tables written in full, for an entity whose state in this transaction is not known. */
        static JoinedDirty unobserved() {
            return UNOBSERVED;
        }

        /** Whether neither table is written. */
        boolean isClean() {
            return base.isEmpty() && extension.isEmpty();
        }
    }

    /**
     * Returns what an update of the given Joined Table entity writes to its base table and to the extension table of
     * its subtype, compared with the state the entity was read with in this transaction.
     *
     * <p>In {@link UpdateMode#ENTITY} a table with a changed column is written in full and a table without one is not
     * written. In {@link UpdateMode#FIELD} each table is written with its changed columns. The version lives in the
     * base table and guards the whole entity, so for a versioned entity the base table is written whenever anything
     * is.</p>
     *
     * @param entity the entity to check.
     * @param cache the entity cache holding the previously observed state.
     * @param subtypeModel the model of the entity's subtype, which holds the columns of its extension table.
     * @return what the update writes.
     */
    @SuppressWarnings("unchecked")
    JoinedDirty getJoinedDirty(E entity, @Nullable EntityCache<E, ID> cache, Model<?, ?> subtypeModel) {
        if (updateMode == OFF) {
            dirtyCheckMetrics.recordDirty();
            return JoinedDirty.UNOBSERVED;
        }
        var cached = cache == null ? null : cache.get(entity.id()).orElse(null);
        if (cached == null) {
            dirtyCheckMetrics.recordDirtyCacheMiss();
            return JoinedDirty.UNOBSERVED;
        }
        if (cached == entity) {
            dirtyCheckMetrics.recordCleanIdentityMatch();
            return JoinedDirty.UNCHANGED;
        }
        if (cached.getClass() != entity.getClass()) {
            // Written as another subtype than it was read as: the write moves the row to the other extension table.
            dirtyCheckMetrics.recordDirty();
            return JoinedDirty.UNOBSERVED;
        }
        recordModeAndStrategy();
        boolean fieldMode = updateMode == FIELD;
        // The base table: the updatable columns of the sealed type's model.
        boolean baseChanged = false;
        BitSet baseFields = fieldMode ? new BitSet() : null;
        List<Column> columns = model.declaredColumns();
        Metamodel<Data, ?>[] metamodels = subtypeMetamodels.computeIfAbsent(entity.getClass(), this::subtypeMetamodels);
        for (int i = 0; i < columns.size(); i++) {
            Column column = columns.get(i);
            Metamodel<Data, ?> metamodel = metamodels[i];
            if (!column.updatable() || metamodel == null) {
                continue;   // Not written by an update, the discriminator, or a column of the extension table.
            }
            if (fieldsEqual(metamodel, entity, cached)) {
                dirtyCheckMetrics.recordFieldClean();
                continue;
            }
            dirtyCheckMetrics.recordFieldDirty();
            baseChanged = true;
            if (baseFields != null) {
                baseFields.set(column.index() - 1);
            }
        }
        // The extension table: the updatable columns of the subtype's model.
        boolean extensionChanged = false;
        Set<Metamodel<?, ?>> extensionFields = fieldMode ? new HashSet<>() : null;
        for (Column column : subtypeModel.declaredColumns()) {
            if (!column.updatable()) {
                continue;   // The primary key, or a column of the base table.
            }
            if (fieldsEqual(column.metamodel(), entity, cached)) {
                dirtyCheckMetrics.recordFieldClean();
                continue;
            }
            dirtyCheckMetrics.recordFieldDirty();
            extensionChanged = true;
            if (extensionFields != null) {
                extensionFields.add(column.metamodel());
            }
        }
        if (!baseChanged && !extensionChanged) {
            dirtyCheckMetrics.recordClean();
            return JoinedDirty.UNCHANGED;
        }
        dirtyCheckMetrics.recordDirty();
        Optional<Set<Metamodel<?, ?>>> base;
        if (baseChanged) {
            base = baseFields == null ? DIRTY : Optional.of(dirtyFields(baseFields));
        } else if (versionColumn == null) {
            base = CLEAN;
        } else {
            // Only the extension table changed. The version is in the base table, so the base statement runs to
            // check and increment it.
            base = baseFields == null ? DIRTY : Optional.of(Set.of(versionColumn.metamodel()));
        }
        Optional<Set<Metamodel<?, ?>>> extension;
        if (!extensionChanged) {
            extension = CLEAN;
        } else {
            extension = extensionFields == null ? DIRTY : Optional.of(Set.copyOf(extensionFields));
        }
        return new JoinedDirty(base, extension, true);
    }

    /**
     * Records the update mode and dirty check strategy for this entity type.
     */
    private void recordModeAndStrategy() {
        if (updateMode == ENTITY) {
            dirtyCheckMetrics.recordEntityModeCheck();
        } else if (updateMode == FIELD) {
            dirtyCheckMetrics.recordFieldModeCheck();
        }
        DirtyCheck effectiveStrategy = dirtyCheck == DirtyCheck.DEFAULT ? defaultDirtyCheck : dirtyCheck;
        if (effectiveStrategy == INSTANCE) {
            dirtyCheckMetrics.recordInstanceStrategyCheck();
        } else if (effectiveStrategy == VALUE) {
            dirtyCheckMetrics.recordValueStrategyCheck();
        }
    }
}
