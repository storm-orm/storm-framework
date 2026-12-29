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

import static java.lang.System.arraycopy;
import static java.util.Collections.addAll;
import static java.util.Optional.empty;
import static java.util.Optional.ofNullable;
import static st.orm.EnumType.NAME;
import static st.orm.core.spi.Providers.getORMConverter;
import static st.orm.core.template.impl.ObjectMapperFactory.nullableHint;
import static st.orm.core.template.impl.RecordReflection.findPkField;
import static st.orm.core.template.impl.RecordReflection.findSingleTableSealedParent;
import static st.orm.core.template.impl.RecordReflection.getDiscriminatorColumnJavaType;
import static st.orm.core.template.impl.RecordReflection.getDiscriminatorType;
import static st.orm.core.template.impl.RecordReflection.getDiscriminatorValue;
import static st.orm.core.template.impl.RecordReflection.getRecordType;
import static st.orm.core.template.impl.RecordReflection.getRefDataType;
import static st.orm.core.template.impl.RecordReflection.getRefPkType;
import static st.orm.core.template.impl.RecordReflection.isExtensionField;
import static st.orm.core.template.impl.RecordReflection.isPolymorphicData;
import static st.orm.core.template.impl.RecordReflection.isRecord;
import static st.orm.core.template.impl.RecordReflection.normalizeDiscriminatorValue;
import static st.orm.core.template.impl.RecordReflection.resolveConcreteType;
import static st.orm.core.template.impl.RecordValidation.validateResultType;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.DbEnum;
import st.orm.Discriminator;
import st.orm.Entity;
import st.orm.EnumType;
import st.orm.FK;
import st.orm.Ref;
import st.orm.SqlTemplateException;
import st.orm.core.spi.EntityCache;
import st.orm.core.spi.RefFactory;
import st.orm.core.spi.RowIdentity;
import st.orm.core.spi.WeakInterner;
import st.orm.mapping.RecordField;
import st.orm.mapping.RecordType;

/**
 * Factory for creating {@link ObjectMapper} instances that construct Java records from JDBC result set columns.
 *
 * <p>This class handles the complex mapping from flat JDBC column arrays to nested record structures, including:</p>
 * <ul>
 *   <li>Recursive expansion of nested records</li>
 *   <li>Custom type converters via {@code @Convert} annotation</li>
 *   <li>Enum mapping (by name or ordinal)</li>
 *   <li>{@link Ref} creation for entity references</li>
 *   <li>Nullable field handling</li>
 * </ul>
 *
 * <h2>Compilation and Caching</h2>
 * <p>Record mapping plans are compiled once per record type and cached globally. The compilation produces:</p>
 * <ul>
 *   <li>An {@link ArgumentPlan} containing {@link Step} instances for each constructor parameter</li>
 *   <li>Expanded parameter types reflecting the flattened JDBC column structure</li>
 * </ul>
 *
 * <h2>Interning and Caching</h2>
 * <p>To ensure object identity consistency and reduce memory usage, constructed records are interned:</p>
 * <ul>
 *   <li><b>Entities within a transaction</b>: Interned via {@link EntityCache} (transaction-scoped)</li>
 *   <li><b>Other records and entities</b>: Interned via {@link WeakInterner} (query-scoped)</li>
 * </ul>
 *
 * <h3>Entity Cache Scoping</h3>
 * <p>The entity cache is transaction-scoped. Its behavior depends on the transaction isolation level:</p>
 * <ul>
 *   <li>At {@code REPEATABLE_READ} or higher: Cached instances are returned, providing object identity consistency</li>
 *   <li>At {@code READ_COMMITTED} or lower: Fresh data is fetched from the database on each read</li>
 * </ul>
 *
 * <p>The entity cache serves two purposes:</p>
 * <ul>
 *   <li><b>Dirty tracking</b>: The cached state serves as the baseline for detecting changes when updating entities
 *       (see {@link st.orm.DynamicUpdate}). Cache writes occur at all isolation levels when dirty tracking is enabled,
 *       except in a transaction that is read-only until it ends, which refuses the update the baseline is for.</li>
 *   <li><b>Identity preservation</b>: At {@code REPEATABLE_READ}+, entities already in cache are returned directly,
 *       ensuring the same database row returns the same object instance within a transaction.</li>
 * </ul>
 *
 * <p>The entity cache is <em>not</em> available when there is no active transaction (e.g., {@code NOT_SUPPORTED}
 * propagation).</p>
 *
 * <h2>Early Cache Lookup Optimization</h2>
 * <p>For both top-level and nested entities, the mapper extracts the primary key directly from the flat column array
 * <em>before</em> constructing the entity or its nested objects. If a cached entity with that PK exists, construction
 * is skipped entirely, improving performance for queries that return duplicate entity references.</p>
 *
 * @see ObjectMapper
 * @see EntityCache
 * @see WeakInterner
 */
final class RecordMapper {

    private RecordMapper() {
    }

    /**
     * Returns a factory for creating instances of the specified record type.
     *
     * @param columnCount the number of columns to use as constructor arguments.
     * @param type the record type of the instance to create.
     * @param refFactory the factory for creating ref instances for entities and projections.
     * @param caches the entity caches of the transaction the rows are read in, or null if not in a transaction.
     * @param fetchPlan the references the statement resolved as part of its select list, whose targets the mapper
     *                  consumes in place of their foreign key column.
     * @return a factory for creating instances of the specified type.
     * @param <T> the type of the instance to create.
     * @throws SqlTemplateException if an error occurred while creating the factory.
     */
    static <T> Optional<ObjectMapper<T>> getFactory(int columnCount,
                                                    RecordType type,
                                                    RefFactory refFactory,
                                                    @Nullable QueryEntityCaches caches,
                                                    FetchPlan fetchPlan) throws SqlTemplateException {
        // The compiled plan already holds the flat column count (its parameterTypes length), cached per type and
        // fetch plan. Reuse it instead of re-walking the record structure on every query, as getParameterCount would.
        if (compiledFor(type, refFactory, fetchPlan).parameterTypes().length == columnCount) {
            return Optional.of(wrapConstructor(type, refFactory, caches, fetchPlan));
        }
        return empty();
    }

    /**
     * Returns a factory that reads rows of the specified record type without constructing the records that hold lists,
     * which are complete once every row is read. A type without lists is read as {@link #getFactory} reads it, so an
     * entity in a list takes part in the entity cache.
     *
     * @param columnCount the number of columns to use as constructor arguments.
     * @param type the record type of the records to read.
     * @param refFactory the factory for creating ref instances for entities and projections.
     * @param caches the entity caches of the transaction the rows are read in, or null if not in a transaction.
     * @param fetchPlan the references the statement resolved as part of its select list.
     * @return a factory for reading records of the specified type.
     * @param <T> the type of the records.
     * @throws SqlTemplateException if an error occurred while creating the factory.
     * @since 1.18
     */
    static <T> Optional<ObjectMapper<PendingRecord<T>>> getPendingFactory(int columnCount,
                                                                          RecordType type,
                                                                          RefFactory refFactory,
                                                                          @Nullable QueryEntityCaches caches,
                                                                          FetchPlan fetchPlan)
            throws SqlTemplateException {
        Compiled compiled = compiledFor(type, refFactory, fetchPlan);
        if (compiled.parameterTypes().length != columnCount) {
            return empty();
        }
        if (ProjectionLists.of(type.type()).isEmpty()) {
            return Optional.of(constructed(wrapConstructor(type, refFactory, caches, fetchPlan)));
        }
        var interner = new WeakInterner();
        boolean cacheReadEnabled = caches != null && caches.readEnabled();
        // A record with lists is a projection, which no entity cache holds; the entities it refers to are cached.
        var columnSkipper = createColumnSkipper(type, compiled, cacheReadEnabled, null, interner, caches);
        @SuppressWarnings("unchecked")
        var construction = ObjectMapperFactory.construction((Constructor<T>) type.constructor());
        PendingRecord.Construction<T> withLists = arguments -> construction.construct(arguments, 0);
        return Optional.of(new ObjectMapper<>() {
            @Override
            public Class<?>[] getParameterTypes() {
                return compiled.parameterTypes();
            }

            @Override
            public @Nullable ColumnSkipper columnSkipper() {
                return columnSkipper;
            }

            @Override
            public String componentOf(int column) throws SqlTemplateException {
                return RecordMapper.componentOf(type, column, fetchPlan);
            }

            @Override
            public PendingRecord<T> newInstance(Object[] args) throws SqlTemplateException {
                return new PendingRecord<>(compiled.plan()
                        .adapt(args, new Step.Offset(0), false, refFactory, interner, caches), withLists);
            }
        });
    }

    /** Returns a mapper of records without lists, which the given mapper constructs. */
    private static <T> ObjectMapper<PendingRecord<T>> constructed(ObjectMapper<T> mapper) {
        return new ObjectMapper<>() {
            @Override
            public Class<?>[] getParameterTypes() throws SqlTemplateException {
                return mapper.getParameterTypes();
            }

            @Override
            public @Nullable ColumnSkipper columnSkipper() {
                return mapper.columnSkipper();
            }

            @Override
            public @Nullable String componentOf(int column) throws SqlTemplateException {
                return mapper.componentOf(column);
            }

            @Override
            public PendingRecord<T> newInstance(Object[] args) throws SqlTemplateException {
                return PendingRecord.of(mapper.newInstance(args));
            }
        };
    }

    /**
     * Returns a factory for creating instances from a sealed entity type (single-table or joined).
     * The factory reads a discriminator column to determine which concrete subtype to instantiate.
     *
     * @param columnCount the number of columns (including discriminator).
     * @param sealedType the sealed entity interface class.
     * @param refFactory the factory for creating ref instances.
     * @param caches the entity caches of the transaction the rows are read in, or null if not in a transaction.
     * @return a factory for creating instances of the concrete subtypes.
     * @param <T> the sealed entity interface type.
     * @throws SqlTemplateException if compilation fails.
     */
    @SuppressWarnings("unchecked")
    static <T> Optional<ObjectMapper<T>> getSealedFactory(int columnCount,
                                                          Class<T> sealedType,
                                                          RefFactory refFactory,
                                                          @Nullable QueryEntityCaches caches) throws SqlTemplateException {
        SealedCompiled sealedCompiled = sealedCompiledFor(sealedType, refFactory);
        if (sealedCompiled.totalColumnCount() != columnCount) {
            return empty();
        }
        // Create per-subtype ObjectMappers with a shared interner so that nested records
        // (e.g., a City referenced by both Car and Truck) are deduplicated across subtypes.
        var interner = new WeakInterner();
        Map<Object, ObjectMapper<?>> subtypeMappers = new HashMap<>();
        for (var entry : sealedCompiled.subtypeInfo().entrySet()) {
            Object discriminatorValue = entry.getKey();
            SubtypeInfo info = entry.getValue();
            subtypeMappers.put(discriminatorValue, wrapConstructor(info.recordType(), refFactory, caches, interner));
        }
        var discriminatorType = getDiscriminatorType(sealedType);
        return Optional.of(new ObjectMapper<>() {
            @Override
            public Class<?>[] getParameterTypes() {
                return sealedCompiled.parameterTypes();
            }

            @Override
            public T newInstance(Object[] args) throws SqlTemplateException {
                // First column is always the discriminator.
                Object discriminatorRaw = args[sealedCompiled.discriminatorOffset()];
                if (discriminatorRaw == null) {
                    throw new SqlTemplateException("Discriminator column is null for sealed type %s."
                            .formatted(sealedType.getSimpleName()));
                }
                Object discriminatorValue = normalizeDiscriminatorValue(discriminatorRaw, discriminatorType);
                SubtypeInfo info = sealedCompiled.subtypeInfo().get(discriminatorValue);
                if (info == null) {
                    throw new SqlTemplateException("Unknown discriminator value '%s' for sealed type %s."
                            .formatted(discriminatorValue, sealedType.getSimpleName()));
                }
                ObjectMapper<?> mapper = subtypeMappers.get(discriminatorValue);
                // Extract subtype-specific args from the union args.
                Object[] subtypeArgs = new Object[info.columnCount()];
                for (int i = 0; i < info.columnOffsets().length; i++) {
                    subtypeArgs[i] = args[info.columnOffsets()[i]];
                }
                // The table of a subtype that requires a value holds one for each of its rows. Without any, the row is
                // likely missing (data corruption).
                if (info.extensionColumnIndices().length > 0) {
                    boolean allExtensionColumnsNull = true;
                    for (int idx : info.extensionColumnIndices()) {
                        if (subtypeArgs[idx] != null) {
                            allExtensionColumnsNull = false;
                            break;
                        }
                    }
                    if (allExtensionColumnsNull) {
                        throw new SqlTemplateException(
                                ("Discriminator indicates type '%s' for sealed type %s, but no matching extension row" +
                                    " was found. This may indicate data corruption (missing extension table row).")
                                        .formatted(discriminatorValue, sealedType.getSimpleName()));
                    }
                }
                return (T) mapper.newInstance(subtypeArgs);
            }
        });
    }

    /**
     * Holds compiled information for a sealed entity hierarchy.
     */
    private record SealedCompiled(
            Class<?>[] parameterTypes,
            int totalColumnCount,
            int discriminatorOffset,
            Map<Object, SubtypeInfo> subtypeInfo
    ) {}

    /**
     * Information about a single concrete subtype in a sealed hierarchy.
     */
    private record SubtypeInfo(
            RecordType recordType,
            Object discriminatorValue,
            int columnCount,
            int[] columnOffsets,  // Maps subtype column index -> union column index
            int[] extensionColumnIndices  // Subtype column indices of its own table in a joined hierarchy, if one requires a value
    ) {}

    /**
     * Sealed entity compiled plans, held per sealed interface class. {@link ClassValue} ties each plan to the
     * lifetime of the sealed class, so cached plans never pin the class or its class loader. The holder starts
     * empty because the plan is compiled with a {@link RefFactory}, which is not available to
     * {@link ClassValue#computeValue}.
     */
    private static final ClassValue<AtomicReference<SealedCompiled>> SEALED_COMPILED = new ClassValue<>() {
        @Override
        protected AtomicReference<SealedCompiled> computeValue(Class<?> type) {
            return new AtomicReference<>();
        }
    };

    /**
     * Returns the compiled sealed entity information, creating and caching it if necessary.
     */
    private static SealedCompiled sealedCompiledFor(Class<?> sealedType,
                                                     RefFactory refFactory) throws SqlTemplateException {
        AtomicReference<SealedCompiled> holder = SEALED_COMPILED.get(sealedType);
        SealedCompiled compiled = holder.get();
        if (compiled == null) {
            // Concurrent first calls may compile the plan more than once; the first published plan wins and the
            // compilation is a pure function of the sealed type, so every candidate is equivalent.
            compiled = compileSealedPlan(sealedType, refFactory);
            if (!holder.compareAndSet(null, compiled)) {
                compiled = holder.get();
            }
        }
        return compiled;
    }

    /**
     * Compiles a plan for a sealed entity hierarchy. Determines the union of columns across all subtypes,
     * including the discriminator column.
     */
    private static SealedCompiled compileSealedPlan(Class<?> sealedType,
                                                     RefFactory refFactory) throws SqlTemplateException {
        Class<?>[] permittedArray = sealedType.getPermittedSubclasses();
        if (permittedArray == null) {
            throw new SqlTemplateException("Sealed type %s has no permitted subclasses.".formatted(sealedType.getSimpleName()));
        }
        List<Class<?>> subtypes = List.of(permittedArray);
        if (subtypes.isEmpty()) {
            throw new SqlTemplateException("Sealed type %s has no permitted subclasses.".formatted(sealedType.getSimpleName()));
        }
        // Build the union column list. For single-table, the union is:
        // [discriminator] + [union of all subtype fields]
        // For each subtype, compute its columns and their offsets in the union.
        // First, build a map of field -> union offset. Fields shared by multiple subtypes occupy the same offset.
        List<String> unionFieldNames = new ArrayList<>();
        List<Class<?>> unionFieldTypes = new ArrayList<>();
        // Add discriminator column first.
        unionFieldNames.add(RecordReflection.getDiscriminatorColumn(sealedType));
        unionFieldTypes.add(getDiscriminatorColumnJavaType(sealedType));
        int discriminatorOffset = 0;
        // Track field to union index mapping.
        Map<String, Integer> fieldToUnionIndex = new HashMap<>();
        for (Class<?> subtype : subtypes) {
            RecordType subRecordType = getRecordType(subtype);
            Class<?>[] subtypeParamTypes = expandParameterTypes(subRecordType, refFactory, FetchPlan.NONE);
            List<RecordField> fields = subRecordType.fields();
            int flatIndex = 0;
            for (RecordField field : fields) {
                int fieldColumnCount = getFieldColumnCount(field, FetchPlan.NONE);
                for (int col = 0; col < fieldColumnCount; col++) {
                    String key = unionKey(sealedType, subtype, field, col);
                    if (!fieldToUnionIndex.containsKey(key)) {
                        fieldToUnionIndex.put(key, unionFieldNames.size());
                        unionFieldNames.add(key);
                        unionFieldTypes.add(subtypeParamTypes[flatIndex]);
                    }
                    flatIndex++;
                }
            }
        }
        // Now build SubtypeInfo for each subtype.
        Map<Object, SubtypeInfo> subtypeInfoMap = new HashMap<>();
        for (Class<?> subtype : subtypes) {
            RecordType subRecordType = getRecordType(subtype);
            Object discriminatorValue = RecordReflection.getDiscriminatorValue(subtype, sealedType);
            Class<?>[] subtypeParamTypes = expandParameterTypes(subRecordType, refFactory, FetchPlan.NONE);
            List<RecordField> fields = subRecordType.fields();
            int[] offsets = new int[subtypeParamTypes.length];
            List<Integer> extensionIndices = new ArrayList<>();
            boolean valueRequired = false;
            int flatIndex = 0;
            for (RecordField field : fields) {
                int fieldColumnCount = getFieldColumnCount(field, FetchPlan.NONE);
                boolean isExtension = isExtensionField(sealedType, field.name());
                valueRequired |= isExtension && requiresValue(field);
                for (int col = 0; col < fieldColumnCount; col++) {
                    offsets[flatIndex] = fieldToUnionIndex.get(unionKey(sealedType, subtype, field, col));
                    if (isExtension) {
                        extensionIndices.add(flatIndex);
                    }
                    flatIndex++;
                }
            }
            subtypeInfoMap.put(discriminatorValue, new SubtypeInfo(
                    subRecordType, discriminatorValue, subtypeParamTypes.length, offsets,
                    valueRequired ? extensionIndices.stream().mapToInt(Integer::intValue).toArray() : new int[0]));
        }
        return new SealedCompiled(
                unionFieldTypes.toArray(new Class<?>[0]),
                unionFieldNames.size(),
                discriminatorOffset,
                Map.copyOf(subtypeInfoMap));
    }

    /**
     * Returns the key of a column in the union of the subtypes' columns. Subtypes share the column of a field, unless
     * each has the field in its own table.
     */
    private static String unionKey(Class<?> sealedType, Class<?> subtype, RecordField field, int column) {
        String key = "%s.%d".formatted(field.name(), column);
        return isExtensionField(sealedType, field.name()) ? "%s.%s".formatted(subtype.getName(), key) : key;
    }

    /**
     * Returns whether a row always holds a value for a field. An inline record requires one when a component of it does.
     */
    private static boolean requiresValue(RecordField field) {
        if (field.nullable()) {
            return false;
        }
        return !isRecord(field.type()) || field.isAnnotationPresent(FK.class) || getORMConverter(field).isPresent()
                || getRecordType(field.type()).fields().stream().anyMatch(RecordMapper::requiresValue);
    }

    /**
     * Holds the compiled mapping plan and expanded parameter types for a record type.
     *
     * @param plan the compiled argument plan for adapting flat JDBC args to constructor args.
     * @param parameterTypes the expanded JDBC column types (flattened from nested records).
     * @param skipRegions the column regions of nested entities eligible for skipping decode on cache hits.
     */
    private record Compiled(ArgumentPlan plan,
                            Class<?>[] parameterTypes,
                            PkInfo pkInfo,
                            List<ColumnSkipper.SkipRegion> skipRegions) {}

    /**
     * Compiled plans per record class, keyed by the references the statement resolves. A resolved reference
     * consumes the referenced table's columns rather than its foreign key column alone, so a plan compiled for one
     * set of resolved references cannot read a row shaped by another. {@link ClassValue} ties the plans to the
     * lifetime of the record class, so they never pin the class or its class loader.
     */
    private static final ClassValue<ConcurrentMap<FetchPlan, Compiled>> COMPILED = new ClassValue<>() {
        @Override
        protected ConcurrentMap<FetchPlan, Compiled> computeValue(Class<?> type) {
            return new ConcurrentHashMap<>();
        }
    };

    /**
     * Returns the compiled plan for the given record type, creating and caching it if necessary.
     *
     * @param type the record type to compile.
     * @param refFactory the factory for resolving Ref parameter types.
     * @param fetchPlan the references the statement resolves as part of its select list.
     * @return the compiled plan.
     * @throws SqlTemplateException if compilation fails.
     */
    private static Compiled compiledFor(RecordType type,
                                        RefFactory refFactory,
                                        FetchPlan fetchPlan) throws SqlTemplateException {
        try {
            return COMPILED.get(type.type()).computeIfAbsent(fetchPlan, t -> {
                try {
                    if (!Data.class.isAssignableFrom(type.type())) {
                        validateResultType(type);
                    }
                    PkInfo pkInfo = Entity.class.isAssignableFrom(type.type())
                            ? calculatePkInfo(type, fetchPlan)
                            : PkInfo.NONE;
                    List<ColumnSkipper.SkipRegion> skipRegions = new ArrayList<>();
                    collectSkipRegions(type, 0, skipRegions, fetchPlan);
                    return new Compiled(compilePlan(type, fetchPlan),
                            expandParameterTypes(type, refFactory, fetchPlan), pkInfo,
                            List.copyOf(skipRegions));
                } catch (SqlTemplateException e) {
                    throw new RuntimeException(e);
                }
            });
        } catch (RuntimeException e) {
            if (e.getCause() instanceof SqlTemplateException ste) throw ste;
            throw e;
        }
    }

    /**
     * Returns the number of columns a row of the given type has, without references that are resolved with it.
     *
     * @param type the record type.
     * @return the number of columns.
     * @throws SqlTemplateException if a component cannot be analyzed.
     */
    static int getColumnCount(Class<?> type) throws SqlTemplateException {
        return getParameterCount(getRecordType(type), FetchPlan.NONE);
    }

    /**
     * Returns the number of parameters for the specified record type. This method takes into account its components
     * recursively.
     *
     * @param type the record type to calculate the number of parameters for.
     * @return the number of parameters for the specified record type.
     */
    private static int getParameterCount(RecordType type, FetchPlan fetchPlan) throws SqlTemplateException {
        int count = 0;
        for (RecordField field : type.fields()) {
            count += getFieldColumnCount(field, fetchPlan);
        }
        return count;
    }

    /** Returns the number of columns the given record takes, with the references the statement resolved. */
    static int getColumnCount(Class<?> type, FetchPlan fetchPlan) throws SqlTemplateException {
        return getParameterCount(getRecordType(type), fetchPlan);
    }

    /** Returns the number of columns the given sealed entity takes, those of all its subtypes. */
    static int getSealedColumnCount(Class<?> sealedType, RefFactory refFactory) throws SqlTemplateException {
        return sealedCompiledFor(sealedType, refFactory).totalColumnCount();
    }

    /** Returns the component of a record that takes the column at the given index, as a path from the record. */
    private static String componentOf(RecordType type, int column, FetchPlan fetchPlan) throws SqlTemplateException {
        return "%s.%s".formatted(type.type().getSimpleName(), componentPath(type, column, fetchPlan));
    }

    private static String componentPath(RecordType type, int column, FetchPlan fetchPlan) throws SqlTemplateException {
        var fields = type.fields().iterator();
        var field = fields.next();
        int offset = column;
        int columnCount = getFieldColumnCount(field, fetchPlan);
        while (offset >= columnCount) {
            offset -= columnCount;
            field = fields.next();
            columnCount = getFieldColumnCount(field, fetchPlan);
        }
        if (!isRecord(field.type()) || getORMConverter(field).isPresent()) {
            return field.name();
        }
        var nested = getRecordType(field.type());
        var nestedPlan = fetchPlan.descend(field.name());
        // The discriminator of a foreign key follows the columns of the record it refers to.
        return offset < getParameterCount(nested, nestedPlan)
                ? "%s.%s".formatted(field.name(), componentPath(nested, offset, nestedPlan))
                : field.name();
    }

    /**
     * Wraps the specified constructor in a factory.
     *
     * @param type the type holding the constructor to wrap.
     * @param refFactory the bridge for creating supplier instances for records.
     * @return a factory for creating instances using the specified constructor.
     * @param <T> the type of the instance to create.
     */
    private static <T> ObjectMapper<T> wrapConstructor(RecordType type,
                                                       RefFactory refFactory,
                                                       @Nullable QueryEntityCaches caches,
                                                       FetchPlan fetchPlan) throws SqlTemplateException {
        return wrapConstructor(type, refFactory, caches, new WeakInterner(), fetchPlan);
    }

    private static <T> ObjectMapper<T> wrapConstructor(RecordType type,
                                                       RefFactory refFactory,
                                                       @Nullable QueryEntityCaches caches,
                                                       WeakInterner interner) throws SqlTemplateException {
        return wrapConstructor(type, refFactory, caches, interner, FetchPlan.NONE);
    }

    private static <T> ObjectMapper<T> wrapConstructor(RecordType type,
                                                       RefFactory refFactory,
                                                       @Nullable QueryEntityCaches caches,
                                                       WeakInterner interner,
                                                       FetchPlan fetchPlan) throws SqlTemplateException {
        Compiled compiled = compiledFor(type, refFactory, fetchPlan);
        boolean isEntity = Entity.class.isAssignableFrom(type.type());
        // Cache read: return cached instances (identity preservation), only at REPEATABLE_READ or higher.
        // Cache write: store for dirty tracking or for identity preservation. Only entities in a transaction are
        // cached, and the caches decide whether the query keeps the rows of this type.
        boolean cacheReadEnabled = caches != null && caches.readEnabled();
        // The cache of a sealed entity holds every subtype, so a hit is checked to be of the subtype being read.
        boolean sealedSubtype = RowIdentity.isSealedSubtype(type.type());
        EntityCache<Entity<?>, ?> entityCache = caches != null && isEntity ? caches.get(type.type()) : null;
        PkInfo pkInfo = compiled.pkInfo();
        @Nullable ColumnSkipper columnSkipper = createColumnSkipper(type, compiled, cacheReadEnabled, entityCache,
                interner, caches);
        // Resolved once for the query rather than for every row.
        @SuppressWarnings("unchecked")
        var construction = ObjectMapperFactory.construction((Constructor<T>) type.constructor());
        return new ObjectMapper<>() {
            @Override
            public Class<?>[] getParameterTypes() {
                return compiled.parameterTypes();
            }

            @Override
            public @Nullable ColumnSkipper columnSkipper() {
                return columnSkipper;
            }

            @Override
            public String componentOf(int column) throws SqlTemplateException {
                return RecordMapper.componentOf(type, column, fetchPlan);
            }

            @SuppressWarnings("unchecked")
            @Override
            public T newInstance(Object[] args) throws SqlTemplateException {
                // Early cache lookup optimization for top-level entities.
                // If we can extract the PK early, check the cache before constructing nested objects.
                // Only perform cache lookup if cache read is enabled (identity preservation).
                if (entityCache != null && cacheReadEnabled && pkInfo.offset >= 0) {
                    Object pk = extractPk(args, pkInfo);
                    if (pk != null) {
                        //noinspection unchecked,rawtypes
                        Optional<Entity<?>> cached = ((EntityCache) entityCache).get(pk);
                        // A row cached as another subtype of a sealed entity is read from its columns.
                        if (cached.isPresent() && (!sealedSubtype || type.type().isInstance(cached.get()))) {
                            // Cache hit - skip construction entirely.
                            return (T) cached.get();
                        }
                    }
                }
                Object[] adaptedArgs = compiled.plan()
                        .adapt(args, new Step.Offset(0), false, refFactory, interner, caches);
                // Don't intern top level records.
                T record;
                try {
                    record = construction.construct(adaptedArgs, 0);
                } catch (SqlTemplateException e) {
                    // A constructor that rejects the row's values names the row, so the data can be found.
                    throw pkInfo.offset >= 0 ? forRow(e, extractPk(args, pkInfo)) : e;
                }
                if (entityCache != null) {
                    // Intern for dirty tracking and/or identity preservation.
                    Entity<?> interned = entityCache.intern((Entity<?>) record);
                    // Only return cached instance if cache read is enabled.
                    if (cacheReadEnabled) {
                        return (T) interned;
                    }
                }
                return record;
            }

            /**
             * Returns the failure of a row's construction naming the row's primary key, when the row has one.
             */
            private SqlTemplateException forRow(SqlTemplateException failure, @Nullable Object primaryKey) {
                if (primaryKey == null) {
                    return failure;
                }
                return new SqlTemplateException("%s for primary key %s.".formatted(
                        failure.getMessage().replaceAll("\\.$", ""), primaryKey), failure.getCause());
            }

            /**
             * Extracts the primary key from args at the configured offset.
             *
             * @param args the flat argument array.
             * @param pkInfo the PK offset and column count information.
             * @return the PK value, or null if any PK column is null or PK cannot be extracted.
             */
            private @Nullable Object extractPk(Object[] args, PkInfo pkInfo) throws SqlTemplateException {
                int pkStart = pkInfo.offset;
                int pkColumnCount = pkInfo.columnCount;
                if (pkColumnCount == 1) {
                    // Simple PK - just return the value.
                    return args[pkStart];
                }
                // Composite PK - construct from columns.
                if (pkInfo.constructor == null) {
                    // Cannot construct composite PK without constructor.
                    return null;
                }
                Object[] pkArgs = new Object[pkColumnCount];
                for (int i = 0; i < pkColumnCount; i++) {
                    Object arg = args[pkStart + i];
                    if (arg == null) {
                        return null;  // Null in composite PK means no valid PK.
                    }
                    pkArgs[i] = arg;
                }
                return ObjectMapperFactory.construct(pkInfo.constructor, pkArgs, pkStart);
            }
        };
    }

    /**
     * Creates the column skipper for the given compiled plan, or {@code null} when no column region can ever be
     * skipped for the mapped type.
     *
     * <p>The top-level region mirrors the early cache lookup in the mapper's {@code newInstance}: it only applies
     * when cache reads are enabled, as top-level records are never interned.</p>
     *
     * @param type the mapped record type.
     * @param compiled the compiled plan for the mapped type.
     * @param cacheReadEnabled whether transaction-scoped cache reads are enabled.
     * @param entityCache the entity cache for the top-level record, or null if not applicable.
     * @param interner the query-scoped interner, shared with the mapper.
     * @param caches the entity caches of the transaction, or null if not in a transaction.
     * @return the column skipper, or {@code null} if no region is eligible.
     */
    private static @Nullable ColumnSkipper createColumnSkipper(RecordType type,
                                                     Compiled compiled,
                                                     boolean cacheReadEnabled,
                                                     @Nullable EntityCache<Entity<?>, ?> entityCache,
                                                     WeakInterner interner,
                                                     @Nullable QueryEntityCaches caches) {
        PkInfo pkInfo = compiled.pkInfo();
        boolean topLevel = entityCache != null && cacheReadEnabled && pkInfo.offset() >= 0
                && (pkInfo.columnCount() == 1 || pkInfo.constructor() != null);
        List<ColumnSkipper.SkipRegion> skipRegions = compiled.skipRegions();
        if (!topLevel && skipRegions.isEmpty()) {
            return null;
        }
        List<ColumnSkipper.SkipRegion> regions;
        if (topLevel) {
            regions = new ArrayList<>(skipRegions.size() + 1);
            //noinspection unchecked
            regions.add(new ColumnSkipper.SkipRegion(0, compiled.parameterTypes().length, pkInfo.offset(),
                    pkInfo.columnCount(), pkInfo.constructor(), (Class<? extends Entity<?>>) type.type(),
                    RowIdentity.isSealedSubtype(type.type()), true));
            regions.addAll(skipRegions);
        } else {
            regions = skipRegions;
        }
        return new ColumnSkipper(regions, interner, caches, entityCache, cacheReadEnabled);
    }

    /**
     * Expands the specified parameter types to include the types of record components.
     *
     * @param type the record type that holds the constructor to expand the parameter types for.
     * @return the expanded parameter types.
     * @throws SqlTemplateException if an error occurred while expanding the parameter types.
     */
    private static Class<?>[] expandParameterTypes(RecordType type,
                                                   RefFactory refFactory,
                                                   FetchPlan fetchPlan) throws SqlTemplateException {
        List<Class<?>> expandedTypes = new ArrayList<>();
        var fields = type.fields();
        var parameterTypes = type.constructor().getParameterTypes();
        for (int i = 0; i < parameterTypes.length; i++) {
            var field = fields.get(i);
            if (ProjectionLists.isList(field)) {
                continue;
            }
            var converter = getORMConverter(field);
            if (converter.isPresent()) {
                expandedTypes.addAll(converter.get().getParameterTypes());
                continue;
            }
            if (isRecord(parameterTypes[i])) {
                // Recursively expand record components.
                addAll(expandedTypes, expandParameterTypes(getRecordType(parameterTypes[i]), refFactory,
                        fetchPlan.descend(field.name())));
                addDiscriminatorType(expandedTypes, field, parameterTypes[i]);
            } else if (Ref.class.isAssignableFrom(parameterTypes[i]) && fetchPlan.fetches(field.name())) {
                // A resolved reference occupies the referenced record's columns rather than a single key column.
                addAll(expandedTypes, expandParameterTypes(getRecordType(getRefDataType(field)), refFactory,
                        fetchPlan.descend(field.name())));
                addDiscriminatorType(expandedTypes, field, getRefDataType(field));
            } else if (Ref.class.isAssignableFrom(parameterTypes[i])) {
                Class<? extends Data> refDataType = getRefDataType(fields.get(i));
                if (isPolymorphicData(refDataType)) {
                    // Polymorphic FK: discriminator (String) + PK type.
                    expandedTypes.add(String.class);
                    expandedTypes.add(getRefPkType(fields.get(i)));
                } else {
                    // Regular Ref: just the key of the row it refers to.
                    var keyField = referencedKeyField(refDataType);
                    if (isRecord(keyField.type())) {
                        addAll(expandedTypes, expandParameterTypes(getRecordType(keyField.type()), refFactory, FetchPlan.NONE));
                    } else {
                        expandedTypes.add(keyField.type());
                    }
                }
            } else {
                // Non-record type, add directly.
                expandedTypes.add(parameterTypes[i]);
            }
        }
        return expandedTypes.toArray(new Class<?>[0]);
    }

    /** Pattern for validating ordinal enum values. */
    private static final Pattern INT_PATTERN = Pattern.compile("\\d+");

    /**
     * A single step in the argument adaptation process, responsible for processing one constructor parameter.
     *
     * <p>Steps are composed into an {@link ArgumentPlan}. Each step type handles a specific kind of
     * constructor parameter:</p>
     * <ul>
     *   <li>{@link PlainStep}: Simple pass-through for primitive/simple types</li>
     *   <li>{@link ConverterStep}: Custom type conversion via {@code @Convert}</li>
     *   <li>{@link EnumStep}: Enum mapping by name or ordinal</li>
     *   <li>{@link RefStep}: Creates {@link Ref} instances for entity references</li>
     *   <li>{@link RecordStep}: Recursive construction of nested records/entities</li>
     * </ul>
     */
    private interface Step {

        /**
         * Applies this step to extract and transform a value from the flat args array.
         *
         * @param flatArgs the flat array of JDBC column values.
         * @param offset mutable offset tracker into flatArgs.
         * @param parentNullable whether the parent context allows null values.
         * @param refFactory factory for creating {@link Ref} instances.
         * @param interner interner for deduplicating records and entities.
         * @param caches the entity caches of the transaction, or null if not in a transaction.
         * @return the processed value for this constructor parameter.
         * @throws SqlTemplateException if processing fails.
         */
        Object apply(Object[] flatArgs,
                     Offset offset,
                     boolean parentNullable,
                     RefFactory refFactory,
                     WeakInterner interner,
                     @Nullable QueryEntityCaches caches) throws SqlTemplateException;

        /**
         * Mutable offset holder to track position in flatArgs across steps.
         *
         * <p>Using a mutable holder avoids allocating result pairs for each step.</p>
         */
        final class Offset {
            int i;
            Offset(int i) { this.i = i; }
        }
    }

    /**
     * A compiled, reusable plan for adapting flat JDBC column values into constructor arguments.
     *
     * <p>An argument plan is compiled once per record type and cached. It transforms a flat array of JDBC
     * column values (in declaration order) into properly nested constructor arguments, handling type
     * conversion, nullable fields, and recursive record construction. Each step corresponds to one constructor
     * parameter of the target record type.</p>
     */
    private static final class ArgumentPlan {
        private final RecordType type;
        private final Step[] steps;
        /** True when every step is a one-column pass-through, so the flat args line up with the constructor params. */
        private final boolean trivial;
        /** Whether each component is nullable on its own, read once rather than for every row. */
        private final boolean[] nullable;

        private ArgumentPlan(RecordType type, Step[] steps) {
            this.type = type;
            this.steps = steps;
            this.nullable = new boolean[steps.length];
            for (int p = 0; p < steps.length; p++) {
                nullable[p] = type.fields().get(p).nullable();
            }
            boolean allPlain = true;
            for (Step step : steps) {
                if (!(step instanceof PlainStep)) {
                    allPlain = false;
                    break;
                }
            }
            this.trivial = allPlain;
        }

        /**
         * Adapts flat JDBC column values into constructor arguments for a record type.
         *
         * @param flatArgs the flat array of JDBC column values.
         * @param offset mutable offset tracker into flatArgs, moved past the record's columns.
         * @param parentNullable whether the parent context allows null values.
         * @param refFactory factory for creating {@link Ref} instances.
         * @param interner interner for deduplicating records and entities.
         * @param caches the entity caches of the transaction, or null if not in a transaction.
         * @return the constructor arguments ready for record instantiation.
         * @throws SqlTemplateException if adaptation fails due to null constraint violations.
         */
        Object[] adapt(Object[] flatArgs,
                       Step.Offset offset,
                       boolean parentNullable,
                       RefFactory refFactory,
                       WeakInterner interner,
                       @Nullable QueryEntityCaches caches) throws SqlTemplateException {
            if (trivial && offset.i == 0 && flatArgs.length == steps.length) {
                // Every step is a one-column pass-through and the flat args already line up one-to-one with the
                // constructor parameters, so validate non-null components in place and reuse the array directly
                // instead of allocating and copying into a second one.
                for (int p = 0; p < steps.length; p++) {
                    checkNull(flatArgs[p], p, parentNullable);
                }
                offset.i += steps.length;
                return flatArgs;
            }
            Object[] constructorArgs = new Object[steps.length];
            for (int p = 0; p < steps.length; p++) {
                Object v = steps[p].apply(flatArgs, offset, parentNullable, refFactory, interner, caches);
                checkNull(v, p, parentNullable);
                constructorArgs[p] = v;
            }
            return constructorArgs;
        }

        /**
         * Refuses {@code null} for a component that is not nullable, unless the record itself may be absent.
         */
        private void checkNull(@Nullable Object value, int component, boolean parentNullable)
                throws SqlTemplateException {
            if (value == null && !parentNullable && !nullable[component]) {
                throw new SqlTemplateException(
                        "Database returned NULL for non-nullable component '%s.%s'. Either %s, or ensure the corresponding column is NOT NULL in the database."
                                .formatted(type.type().getSimpleName(), type.fields().get(component).name(),
                                        nullableHint(type.type())));
            }
        }

        /**
         * Returns whether any component that is not nullable is {@code null} among the given constructor arguments.
         */
        boolean lacksValue(Object[] constructorArgs) {
            for (int p = 0; p < constructorArgs.length; p++) {
                if (constructorArgs[p] == null && !nullable[p]) {
                    return true;
                }
            }
            return false;
        }

        /**
         * Returns whether the given component is a single column value, passed through unchanged.
         */
        boolean isPlain(RecordField component) {
            return steps[type.fields().indexOf(component)] instanceof PlainStep;
        }
    }

    /**
     * Step that passes a single column value through unchanged.
     *
     * <p>Used for simple types (primitives, strings, etc.) that don't require conversion.</p>
     */
    private static final class PlainStep implements Step {
        @Override
        public Object apply(Object[] flatArgs,
                            Offset offset,
                            boolean parentNullable,
                            RefFactory refFactory,
                            WeakInterner interner,
                            @Nullable QueryEntityCaches caches) {
            return flatArgs[offset.i++];
        }
    }

    /**
     * Step for a list of a projection, which has no column. The elements take the place of the empty list before the
     * record is constructed.
     */
    private static final class ListStep implements Step {
        @Override
        public Object apply(Object[] flatArgs,
                            Offset offset,
                            boolean parentNullable,
                            RefFactory refFactory,
                            WeakInterner interner,
                            @Nullable QueryEntityCaches caches) {
            return List.of();
        }
    }

    /**
     * Step that applies a custom type converter to one or more columns.
     *
     * <p>Used for fields annotated with {@code @Convert}. The converter may consume multiple
     * columns (e.g., for composite types) as specified by its parameter count.</p>
     */
    private static final class ConverterStep implements Step {
        private final Object converter;
        private final int paramCount;

        private ConverterStep(Object converter, int paramCount) {
            this.converter = converter;
            this.paramCount = paramCount;
        }

        @Override
        public Object apply(Object[] flatArgs,
                            Offset offset,
                            boolean parentNullable,
                            RefFactory refFactory,
                            WeakInterner interner,
                            @Nullable QueryEntityCaches caches) throws SqlTemplateException {
            Object[] slice = new Object[paramCount];
            arraycopy(flatArgs, offset.i, slice, 0, paramCount);
            offset.i += paramCount;
            return ((ConverterInvoker) converter).fromDatabase(slice, refFactory);
        }

        /**
         * Functional interface for invoking converters without reflection at runtime.
         *
         * <p>The actual converter is wrapped in this interface during compilation.</p>
         */
        @FunctionalInterface
        interface ConverterInvoker {
            @Nullable Object fromDatabase(@Nullable Object[] args, RefFactory refFactory) throws SqlTemplateException;
        }
    }

    /**
     * Step that maps a column value to an enum constant.
     *
     * <p>Supports two mapping strategies via {@link DbEnum} annotation:</p>
     * <ul>
     *   <li>{@link EnumType#NAME}: Maps string values to enum constants by name (default)</li>
     *   <li>{@link EnumType#ORDINAL}: Maps integer values to enum constants by ordinal</li>
     * </ul>
     */
    private static final class EnumStep implements Step {
        private final EnumType mapping;
        private final String ownerSimpleName;
        private final String fieldName;
        private final ObjectMapper<?> enumMapper;

        private EnumStep(Class<?> enumType, EnumType mapping, String ownerSimpleName, String fieldName) {
            this.mapping = mapping;
            this.ownerSimpleName = ownerSimpleName;
            this.fieldName = fieldName;
            // Resolved once at plan compilation; the factory lookup is too costly to repeat per row.
            this.enumMapper = EnumMapper.getFactory(1, enumType).orElseThrow();
        }

        @Override
        public Object apply(Object[] flatArgs,
                            Offset offset,
                            boolean parentNullable,
                            RefFactory refFactory,
                            WeakInterner interner,
                            @Nullable QueryEntityCaches caches) throws SqlTemplateException {
            Object raw = flatArgs[offset.i++];
            Object v = switch (mapping) {
                case NAME -> raw;
                case ORDINAL -> {
                    if (raw == null) {
                        yield null;
                    }
                    if (raw instanceof String s && INT_PATTERN.matcher(s).matches()) {
                        yield Integer.parseInt(s);
                    }
                    throw new SqlTemplateException(
                            "Cannot map value '%s' to ordinal enum field '%s.%s'. Expected a numeric string representing the enum ordinal."
                                    .formatted(raw, ownerSimpleName, fieldName)
                    );
                }
            };
            return enumMapper.newInstance(new Object[]{v});
        }
    }

    /**
     * Step that creates a {@link Ref} instance from the columns of a primary key.
     *
     * <p>Refs are lazy references to entities or projections. The actual entity is not loaded
     * until the ref is dereferenced. This step consumes the key columns and delegates to
     * {@link RefFactory} for ref creation and interning.</p>
     */
    private static final class RefStep implements Step {
        private final Class<? extends Data> dataType;
        private final KeyReader keyReader;

        private RefStep(Class<? extends Data> dataType, KeyReader keyReader) {
            this.dataType = dataType;
            this.keyReader = keyReader;
        }

        @Override
        public Object apply(Object[] flatArgs,
                            Offset offset,
                            boolean parentNullable,
                            RefFactory refFactory,
                            WeakInterner interner,
                            @Nullable QueryEntityCaches caches) throws SqlTemplateException {
            Object pk = keyReader.read(flatArgs, offset.i, refFactory, interner, caches);
            offset.i += keyReader.columnCount();
            if (pk == null) {
                return null;
            }
            return interner.internRef(dataType, pk, refFactory);
        }
    }

    /**
     * Step that creates a {@link Ref} instance for a polymorphic foreign key.
     *
     * <p>Consumes two columns: a discriminator value and a primary key value.
     * Uses the discriminator to determine the concrete entity type, then creates a Ref
     * pointing to that type.</p>
     */
    private static final class PolymorphicRefStep implements Step {
        private final Class<?> sealedType;
        private final Discriminator.DiscriminatorType discriminatorType;

        private PolymorphicRefStep(Class<?> sealedType) {
            this.sealedType = sealedType;
            this.discriminatorType = getDiscriminatorType(sealedType);
        }

        @Override
        public Object apply(Object[] flatArgs,
                            Offset offset,
                            boolean parentNullable,
                            RefFactory refFactory,
                            WeakInterner interner,
                            @Nullable QueryEntityCaches caches) throws SqlTemplateException {
            Object discriminatorRaw = flatArgs[offset.i++];
            Object pk = flatArgs[offset.i++];
            if (discriminatorRaw == null || pk == null) {
                return null;
            }
            Object discriminatorValue = normalizeDiscriminatorValue(discriminatorRaw, discriminatorType);
            @SuppressWarnings("unchecked")
            Class<? extends Data> concreteType = (Class<? extends Data>) resolveConcreteType(sealedType, discriminatorValue);
            return interner.internRef(concreteType, pk, refFactory);
        }
    }

    /**
     * Step that recursively constructs a nested record or entity from multiple columns.
     *
     * <p>This step handles the most complex case: nested record types that may themselves contain
     * further nested records. It delegates to a sub-{@link ArgumentPlan} for recursive construction.</p>
     *
     * <h2>Early Cache Lookup Optimization</h2>
     * <p>For entity types, this step can extract the primary key directly from the flat column array
     * <em>before</em> constructing the entity and its nested objects. If a cached entity with that PK
     * exists (in {@link EntityCache} or {@link WeakInterner}), construction is skipped entirely.</p>
     *
     * <p>This optimization is particularly valuable for queries that return duplicate entity references
     * (e.g., joins that repeat the same entity across multiple rows).</p>
     *
     * <h2>Interning</h2>
     * <p>After construction, entities are interned to ensure identity consistency:</p>
     * <ul>
     *   <li>Entities with dirty tracking: via {@link EntityCache} (transaction-scoped)</li>
     *   <li>Other entities and records: via {@link WeakInterner} (query-scoped)</li>
     * </ul>
     */
    private static final class RecordStep implements Step {
        private final RecordField field;
        private final RecordType subType;
        private final ArgumentPlan subPlan;
        private final boolean subIsEntity;
        /** Whether the nested entity is a subtype of a sealed entity, whose cache holds every subtype. */
        private final boolean subIsSealedSubtype;
        /** The check of the discriminator that follows the record's columns, or {@code null} if none follows. */
        private final @Nullable SubtypeCheck subtypeCheck;

        // Fields for early PK cache lookup optimization.

        /** Offset within this record's flatArgs where PK starts (-1 if not applicable). */
        private final int pkFlatOffset;
        /** Number of columns the PK spans. */
        private final int pkColumnCount;
        /** Whether the PK column's value is the entity's id, rather than a value the id is built from. */
        private final boolean pkIsId;
        /** Total columns this record consumes (for skipping on cache hit). */
        private final int totalColumnCount;
        /** Constructor for composite PKs (null for simple single-column PKs). */
        private final Constructor<?> pkConstructor;
        /** Constructs the nested record, its constructor's metadata resolved once for every row. */
        private final ObjectMapperFactory.Construction<?> construction;

        private RecordStep(RecordField field,
                           RecordType subType,
                           ArgumentPlan subPlan,
                           int pkFlatOffset,
                           int pkColumnCount,
                           boolean pkIsId,
                           int totalColumnCount,
                           @Nullable Constructor<?> pkConstructor,
                           @Nullable SubtypeCheck subtypeCheck) {
            this.field = field;
            this.subType = subType;
            this.subPlan = subPlan;
            this.subIsEntity = Entity.class.isAssignableFrom(subType.type());
            this.subIsSealedSubtype = RowIdentity.isSealedSubtype(subType.type());
            this.pkFlatOffset = pkFlatOffset;
            this.pkColumnCount = pkColumnCount;
            this.pkIsId = pkIsId;
            this.totalColumnCount = totalColumnCount;
            this.pkConstructor = pkConstructor;
            this.subtypeCheck = subtypeCheck;
            this.construction = ObjectMapperFactory.construction(subType.constructor());
        }

        @Override
        public Object apply(Object[] flatArgs,
                            Offset offset,
                            boolean parentNullable,
                            RefFactory refFactory,
                            WeakInterner interner,
                            @Nullable QueryEntityCaches caches) throws SqlTemplateException {
            boolean nullableHere = parentNullable || field.nullable();
            int start = offset.i;
            // Cache read: return cached instances (identity preservation), only at REPEATABLE_READ or higher.
            // Cache write: store for dirty tracking or for identity preservation, as the caches decide for the type.
            boolean cacheReadEnabled = caches != null && caches.readEnabled();
            EntityCache<Entity<?>, ?> entityCache = caches != null && subIsEntity ? caches.get(subType.type()) : null;
            if (subtypeCheck != null) {
                // The discriminator is the region's last column. A region the column skipper left undecoded holds a
                // cached instance of the subtype, and reads NULL here. The subtype is an entity, so its key is located.
                subtypeCheck.check(flatArgs[start + totalColumnCount - 1], extractPk(flatArgs, start + pkFlatOffset));
            }
            Object pk = null;
            if (subIsEntity && pkFlatOffset >= 0) {
                pk = extractPk(flatArgs, start + pkFlatOffset);
                if (pk != null) {
                    if (entityCache != null && cacheReadEnabled) {
                        // Cache read enabled: use EntityCache for transaction-scoped identity.
                        //noinspection unchecked,rawtypes
                        Optional<Entity<?>> cached = ((EntityCache) entityCache).get(pk);
                        // A row cached as another subtype of a sealed entity is read from its columns.
                        if (cached.isPresent()
                                && (!subIsSealedSubtype || subType.type().isInstance(cached.get()))) {
                            // Cache hit - skip construction entirely.
                            offset.i = start + totalColumnCount;
                            return cached.get();
                        }
                    } else {
                        // Cache read disabled or no entity cache: use WeakInterner for query-scoped identity.
                        //noinspection unchecked
                        Entity<?> cached = interner.get((Class<Entity<?>>) subType.type(), pk);
                        if (cached != null) {
                            // Cache hit - skip construction entirely.
                            offset.i = start + totalColumnCount;
                            return cached;
                        }
                    }
                }
            }
            Object[] childArgs = subPlan.adapt(flatArgs, offset, nullableHere, refFactory, interner, caches);
            if (subtypeCheck != null) {
                // The discriminator after the record's columns was checked above.
                offset.i++;
            }
            if (field.nullable()) {
                boolean allNull = true;
                for (int i = start; i < offset.i; i++) {
                    if (flatArgs[i] != null) {
                        allNull = false;
                        break;
                    }
                }
                if (allNull) {
                    return null;
                }
            }
            // Where the record may be absent, the plan lets a missing component through, and the record is absent.
            if (nullableHere && subPlan.lacksValue(childArgs)) {
                return null;
            }
            // Construct nested record.
            Object record = construction.construct(childArgs, start);
            if (entityCache != null) {
                // Intern for dirty tracking and/or identity preservation.
                Entity<?> interned = entityCache.intern((Entity<?>) record);
                if (cacheReadEnabled) {
                    // Return cached instance for transaction-scoped identity.
                    return interned;
                }
            }
            // Query-scoped identity only; with cache reads disabled, the entity cache holds it for dirty tracking.
            return pkIsId && pk != null ? interner.intern((Entity<?>) record, pk) : interner.intern(record);
        }

        /**
         * Extracts the primary key from flatArgs at the given offset.
         *
         * @param flatArgs the flat argument array.
         * @param pkStart the starting offset for PK columns.
         * @return the PK value, or null if any PK column is null or PK cannot be extracted.
         */
        private @Nullable Object extractPk(Object[] flatArgs, int pkStart) throws SqlTemplateException {
            if (pkColumnCount == 1) {
                // Simple PK - just return the value.
                return flatArgs[pkStart];
            }
            // Composite PK - construct from columns.
            if (pkConstructor == null) {
                // Cannot construct composite PK without constructor.
                return null;
            }
            Object[] pkArgs = new Object[pkColumnCount];
            for (int i = 0; i < pkColumnCount; i++) {
                Object arg = flatArgs[pkStart + i];
                if (arg == null) {
                    return null;  // Null in composite PK means no valid PK.
                }
                pkArgs[i] = arg;
            }
            return ObjectMapperFactory.construct(pkConstructor, pkArgs, pkStart);
        }
    }

    /**
     * Compiles an argument plan for the given record type.
     *
     * <p>This method analyzes the record's constructor parameters and creates an appropriate
     * {@link Step} for each one. The resulting plan can be reused across multiple row mappings.</p>
     *
     * <p>Step selection is based on parameter type:</p>
     * <ul>
     *   <li>Fields with {@code @Convert}: {@link ConverterStep}</li>
     *   <li>Nested records: {@link RecordStep} (recursive)</li>
     *   <li>Enums: {@link EnumStep}</li>
     *   <li>{@link Ref} types: {@link RefStep}</li>
     *   <li>All other types: {@link PlainStep}</li>
     * </ul>
     *
     * @param type the record type to compile a plan for.
     * @return the compiled argument plan.
     * @throws SqlTemplateException if compilation fails.
     */
    private static ArgumentPlan compilePlan(RecordType type, FetchPlan fetchPlan) throws SqlTemplateException {
        Class<?>[] paramTypes = type.constructor().getParameterTypes();
        Step[] steps = new Step[paramTypes.length];
        for (int i = 0; i < paramTypes.length; i++) {
            RecordField field = type.fields().get(i);
            if (ProjectionLists.isList(field)) {
                steps[i] = new ListStep();
                continue;
            }
            var converterOpt = getORMConverter(field);
            if (converterOpt.isPresent()) {
                var converter = converterOpt.get();
                int parameterCount = converter.getParameterCount();
                // Wrap converter call once to keep ConverterStep fast at runtime.
                ConverterStep.ConverterInvoker invoker = converter::fromDatabase;
                steps[i] = new ConverterStep(invoker, parameterCount);
                continue;
            }
            Class<?> p = paramTypes[i];
            if (isRecord(p)) {
                steps[i] = recordStep(field, getRecordType(p), fetchPlan.descend(field.name()));
            } else if (p.isEnum()) {
                EnumType enumType = ofNullable(field.getAnnotation(DbEnum.class)).map(DbEnum::value).orElse(NAME);
                steps[i] = new EnumStep(p, enumType, type.type().getSimpleName(), field.name());
            } else if (Ref.class.isAssignableFrom(p)) {
                Class<? extends Data> refDataType = getRefDataType(field);
                if (fetchPlan.fetches(field.name())) {
                    // The statement carries the referenced record, laid out as an entity foreign key. Build it through
                    // the nested-record step, which already handles the outer join's all-null row, the entity cache and
                    // interning, then wrap it in a loaded reference.
                    FetchPlan subPlan = fetchPlan.descend(field.name());
                    RecordType refRecordType = getRecordType(refDataType);
                    steps[i] = new FetchedRefStep(recordStep(field, refRecordType, subPlan), refDataType,
                            keyReader(refRecordType, subPlan));
                } else if (isPolymorphicData(refDataType)) {
                    // Polymorphic FK: two columns (discriminator + PK).
                    steps[i] = new PolymorphicRefStep(refDataType);
                } else {
                    steps[i] = new RefStep(refDataType, KeyReader.of(refDataType, referencedKeyField(refDataType), 0));
                }
            } else {
                steps[i] = new PlainStep();
            }
        }
        return new ArgumentPlan(type, steps);
    }

    /**
     * Builds the step that constructs the nested record held by the given field.
     */
    private static RecordStep recordStep(RecordField field,
                                         RecordType sub,
                                         FetchPlan fetchPlan) throws SqlTemplateException {
        ArgumentPlan subPlan = compilePlan(sub, fetchPlan);
        // Calculate PK information for early cache lookup optimization.
        PkInfo pkInfo = calculatePkInfo(sub, fetchPlan);
        SubtypeCheck subtypeCheck = discriminatorColumnCount(field, sub.type()) == 0
                ? null
                : SubtypeCheck.of(field, sub.type());
        int totalColumnCount = getParameterCount(sub, fetchPlan) + (subtypeCheck == null ? 0 : 1);
        boolean pkIsId = pkInfo.offset >= 0 && findPkField(sub.type()).filter(subPlan::isPlain).isPresent();
        return new RecordStep(field, sub, subPlan, pkInfo.offset, pkInfo.columnCount, pkIsId, totalColumnCount,
                pkInfo.constructor, subtypeCheck);
    }

    /**
     * Returns the number of columns a relation the row carries reads after the columns of its target: one for the
     * discriminator of a subtype of a single-table entity, and none otherwise.
     *
     * <p>A foreign key joins the hierarchy's table on the primary key, which identifies a row of any subtype, so the
     * select list carries the discriminator after the relation's columns; see {@link ModelImpl.SubtypeRelation}.</p>
     *
     * @param field the field holding the relation, an inline foreign key or a reference the statement resolves.
     * @param target the type the relation targets.
     * @return the number of columns after the target's own.
     */
    private static int discriminatorColumnCount(RecordField field, Class<?> target) {
        return field.isAnnotationPresent(FK.class) && SubtypeDiscriminator.isSingleTableSubtype(target) ? 1 : 0;
    }

    /**
     * Adds the type of the discriminator column a relation reads after the columns of its target, if it reads one.
     */
    private static void addDiscriminatorType(List<Class<?>> types, RecordField field, Class<?> target) {
        if (discriminatorColumnCount(field, target) == 1) {
            types.add(getDiscriminatorColumnJavaType(findSingleTableSealedParent(target).orElseThrow()));
        }
    }

    /**
     * Refuses a row of another subtype than the one a relation to a subtype of a single-table entity declares.
     *
     * <p>The database cannot keep a foreign key to the hierarchy's table pointing at rows of one subtype, so the row
     * the relation joins may be of another. Read as the declared subtype, its columns would make a record of the
     * wrong type, or fail on a column the declared subtype does not leave NULL.</p>
     *
     * @param field the field holding the relation.
     * @param subtype the subtype the relation declares.
     * @param sealedType the single-table entity the subtype belongs to.
     * @param value the subtype's discriminator value.
     */
    private record SubtypeCheck(RecordField field, Class<?> subtype, Class<?> sealedType, Object value) {

        static SubtypeCheck of(RecordField field, Class<?> subtype) {
            Class<?> sealedType = findSingleTableSealedParent(subtype).orElseThrow();
            return new SubtypeCheck(field, subtype, sealedType, getDiscriminatorValue(subtype, sealedType));
        }

        /**
         * Checks the discriminator of the joined row. A NULL discriminator is the row an outer join did not find, which
         * the nested record step reads as no record.
         *
         * @param discriminator the discriminator the row carries, or {@code null}.
         * @param primaryKey the primary key of the row, or {@code null} when it cannot be read from the row.
         * @throws SqlTemplateException if the row is of another subtype.
         */
        void check(@Nullable Object discriminator, @Nullable Object primaryKey) throws SqlTemplateException {
            if (discriminator == null) {
                return;
            }
            Object found = normalizeDiscriminatorValue(discriminator, getDiscriminatorType(sealedType));
            if (found.equals(value)) {
                return;
            }
            String foundType = null;
            for (Class<?> permitted : sealedType.getPermittedSubclasses()) {
                if (found.equals(getDiscriminatorValue(permitted, sealedType))) {
                    foundType = "a " + permitted.getSimpleName();
                    break;
                }
            }
            throw new SqlTemplateException("%s.%s refers to the %s row%s, which is %s rather than the %s the field declares."
                    .formatted(field.declaringType().getSimpleName(), field.name(), sealedType.getSimpleName(),
                            primaryKey == null ? "" : " with primary key " + primaryKey,
                            foundType != null ? foundType : "of discriminator '%s'".formatted(found),
                            subtype.getSimpleName()));
        }
    }

    /**
     * Returns the offset of the primary key among the columns of a type, or {@code -1} when the type maps no primary
     * key, or maps it by another number of columns than the key has, as a key that is a record of another table does.
     *
     * @param type the record type.
     * @param keyColumnCount the number of columns of the primary key.
     * @return the number of columns before the primary key, or {@code -1}.
     * @throws SqlTemplateException if the type cannot be analyzed.
     */
    static int getKeyOffset(Class<?> type, int keyColumnCount) throws SqlTemplateException {
        var pkField = findPkField(type).orElse(null);
        if (pkField == null || getFieldColumnCount(pkField, FetchPlan.NONE) != keyColumnCount) {
            return -1;
        }
        return pkColumnOffset(getRecordType(type), pkField, FetchPlan.NONE);
    }

    /**
     * Returns the flat column offset of the primary key field: the sum of the column counts of all fields
     * preceding it.
     */
    private static int pkColumnOffset(RecordType type, RecordField pkField, FetchPlan fetchPlan)
            throws SqlTemplateException {
        int offset = 0;
        for (RecordField field : type.fields()) {
            if (field.name().equals(pkField.name())) {
                break;
            }
            offset += getFieldColumnCount(field, fetchPlan);
        }
        return offset;
    }

    /**
     * Locates the primary key of a resolved reference's target within the row, so the reference can be created with
     * the identity it is compared by.
     *
     * <p>The key is read from the flat columns rather than from the constructed record, because a projection carries
     * no accessor for it. Entities do, but reading both alike keeps one path.</p>
     *
     * @param type the record type the reference points at.
     * @param fetchPlan the plan in effect for that type.
     * @return the reader for the target's primary key.
     * @throws SqlTemplateException if the type declares no primary key.
     */
    private static KeyReader keyReader(RecordType type, FetchPlan fetchPlan) throws SqlTemplateException {
        Class<?> target = type.type();
        int offset = 0;
        while (true) {
            RecordField pkField = requirePkField(type.type());
            offset += pkColumnOffset(type, pkField, fetchPlan);
            Class<? extends Data> next = referredType(pkField);
            if (next == null) {
                return KeyReader.of(target, pkField, offset);
            }
            if (Ref.class.isAssignableFrom(pkField.type()) && !fetchPlan.fetches(pkField.name())) {
                return KeyReader.of(target, referencedKeyField(next), offset);
            }
            // The row holds the record that the key refers to, and the key is among its columns.
            fetchPlan = fetchPlan.descend(pkField.name());
            type = getRecordType(next);
        }
    }

    /**
     * Returns the field that declares the key by which a reference to the given type identifies a row. A key that is a
     * foreign key has the value of the key it refers to.
     */
    private static RecordField referencedKeyField(Class<? extends Data> type) throws SqlTemplateException {
        RecordField pkField = requirePkField(type);
        for (var next = referredType(pkField); next != null; next = referredType(pkField)) {
            pkField = requirePkField(next);
        }
        return pkField;
    }

    private static RecordField requirePkField(Class<?> type) throws SqlTemplateException {
        return findPkField(type).orElseThrow(() -> new SqlTemplateException(
                "Cannot resolve a reference to %s: the type declares no primary key.".formatted(type.getSimpleName())));
    }

    /** Returns the type of the row that a key refers to, or {@code null} for a key that is no foreign key. */
    @SuppressWarnings("unchecked")
    private static @Nullable Class<? extends Data> referredType(RecordField pkField) throws SqlTemplateException {
        if (Ref.class.isAssignableFrom(pkField.type())) {
            return getRefDataType(pkField);
        }
        return Data.class.isAssignableFrom(pkField.type()) ? (Class<? extends Data>) pkField.type() : null;
    }

    /**
     * Reads a record's primary key out of the flat columns of the row it occupies.
     *
     * @param offset the offset of the key columns, relative to the start of the record.
     * @param columnCount the number of columns the key spans.
     * @param plan the plan that builds a compound key, or {@code null} for a single-column key.
     */
    private record KeyReader(int offset, int columnCount, @Nullable ArgumentPlan plan) {

        /**
         * Returns the reader of a key.
         *
         * @param target the type a reference refers to.
         * @param keyField the field that declares the key.
         * @param offset the offset of the key columns, relative to the start of the record.
         */
        static KeyReader of(Class<?> target, RecordField keyField, int offset) throws SqlTemplateException {
            if (!isRecord(keyField.type())) {
                return new KeyReader(offset, 1, null);
            }
            var keyType = getRecordType(keyField.type());
            return new KeyReader(offset, getParameterCount(keyType, FetchPlan.NONE), compilePlan(keyType, FetchPlan.NONE));
        }

        /** Returns the key, or {@code null} if one of its columns is null, as a foreign key then refers to no row. */
        @Nullable
        Object read(Object[] flatArgs,
                    int start,
                    RefFactory refFactory,
                    WeakInterner interner,
                    @Nullable QueryEntityCaches caches) throws SqlTemplateException {
            if (plan == null) {
                return flatArgs[start + offset];
            }
            var keyArgs = Arrays.copyOfRange(flatArgs, start + offset, start + offset + columnCount);
            for (Object arg : keyArgs) {
                if (arg == null) {
                    return null;
                }
            }
            return ObjectMapperFactory.construct(plan.type.constructor(),
                    plan.adapt(keyArgs, new Step.Offset(0), false, refFactory, interner, caches), start + offset);
        }
    }

    /**
     * Step that creates a loaded {@link Ref} from the referenced record's own columns.
     *
     * <p>A reference normally consumes a single key column and defers the record to {@link Ref#fetch()}. When the
     * statement resolves the reference, its target is selected alongside the row that holds it, so the record is built
     * here and the reference is handed back already loaded: {@code fetch()} returns it without querying.</p>
     */
    private static final class FetchedRefStep implements Step {
        private final RecordStep recordStep;
        private final Class<? extends Data> dataType;
        private final KeyReader keyReader;

        private FetchedRefStep(RecordStep recordStep,
                               Class<? extends Data> dataType,
                               KeyReader keyReader) {
            this.recordStep = recordStep;
            this.dataType = dataType;
            this.keyReader = keyReader;
        }

        @Override
        public Object apply(Object[] flatArgs,
                            Offset offset,
                            boolean parentNullable,
                            RefFactory refFactory,
                            WeakInterner interner,
                            @Nullable QueryEntityCaches caches) throws SqlTemplateException {
            int start = offset.i;
            Object pk = keyReader.read(flatArgs, start, refFactory, interner, caches);
            Ref<?> present = pk == null ? null : interner.getRef(dataType, pk);
            if (present != null && present.isLoaded()) {
                // An earlier row holds the reference, and the reference holds the record.
                offset.i = start + recordStep.totalColumnCount;
                return present;
            }
            Object record = recordStep.apply(flatArgs, offset, parentNullable, refFactory, interner, caches);
            if (record == null) {
                return null;
            }
            if (pk == null) {
                throw new SqlTemplateException("Database returned NULL for the primary key of %s, which the query resolves as a reference. A reference is identified by that key, so it cannot be null while the referenced row is present."
                        .formatted(dataType.getSimpleName()));
            }
            return interner.intern(refFactory.create((Data) record, pk));
        }
    }

    /**
     * Holds primary key location and construction information for an entity type.
     *
     * <p>This information enables the early cache lookup optimization in {@link RecordStep}.</p>
     *
     * @param offset the offset into flatArgs where the PK columns start (-1 if not applicable).
     * @param columnCount the number of columns the PK spans.
     * @param constructor the constructor for composite PKs (null for simple single-column PKs).
     */
    private record PkInfo(int offset, int columnCount, @Nullable Constructor<?> constructor) {
        /** Sentinel value indicating no PK information is available (non-entity types). */
        static final PkInfo NONE = new PkInfo(-1, 0, null);
    }

    /**
     * Calculates the primary key offset, column count, and constructor for the given record type.
     *
     * <p>This information enables early cache lookups by extracting the PK directly from flatArgs
     * before constructing nested objects.</p>
     *
     * @param type the record type to analyze.
     * @return PkInfo containing offset, column count, and constructor (for composite PKs).
     */
    private static PkInfo calculatePkInfo(RecordType type, FetchPlan fetchPlan) throws SqlTemplateException {
        // Only entities have PKs.
        if (!Entity.class.isAssignableFrom(type.type())) {
            return PkInfo.NONE;
        }
        // Find the PK field.
        Optional<RecordField> pkFieldOpt = findPkField(type.type());
        if (pkFieldOpt.isEmpty()) {
            return PkInfo.NONE;
        }
        RecordField pkField = pkFieldOpt.get();
        int offset = pkColumnOffset(type, pkField, fetchPlan);
        // Calculate how many columns the PK spans.
        int pkColumnCount = getFieldColumnCount(pkField, fetchPlan);
        // For composite PKs (record types), we need the constructor.
        Constructor<?> pkConstructor = null;
        if (isRecord(pkField.type()) && pkColumnCount > 1) {
            var pkRecordType = getRecordType(pkField.type());
            // The shortcut only applies to flat key records, whose components are the values of the columns. Any
            // other key must be built through the regular argument plan; the early cache lookup is skipped then.
            if (pkRecordType.fields().stream().allMatch(RecordMapper::isPlain)) {
                pkConstructor = pkRecordType.constructor();
            }
        }
        return new PkInfo(offset, pkColumnCount, pkConstructor);
    }

    /** Returns whether a component is the value of one column as the database returns it. */
    private static boolean isPlain(RecordField field) {
        return getORMConverter(field).isEmpty() && !isRecord(field.type()) && !field.type().isEnum()
                && !Ref.class.isAssignableFrom(field.type());
    }

    /**
     * Collects the flat column regions of nested entities that are eligible for the early cache lookup, in
     * ascending column order with outer regions preceding the regions they contain.
     *
     * <p>These regions allow the row reader to skip decoding the non-key columns of an entity that is already
     * cached; see {@link ColumnSkipper}. A region is only eligible when the primary key can be extracted directly
     * from the flat columns, mirroring the conditions of the early cache lookup in {@link RecordStep}.</p>
     *
     * @param type the record type to analyze.
     * @param base the absolute column offset at which the record type starts.
     * @param out the list to add the regions to.
     */
    private static void collectSkipRegions(RecordType type,
                                           int base,
                                           List<ColumnSkipper.SkipRegion> out,
                                           FetchPlan fetchPlan) throws SqlTemplateException {
        int cursor = base;
        for (RecordField field : type.fields()) {
            int columnCount = getFieldColumnCount(field, fetchPlan);
            boolean fetchedRef = Ref.class.isAssignableFrom(field.type()) && fetchPlan.fetches(field.name());
            if ((isRecord(field.type()) || fetchedRef) && getORMConverter(field).isEmpty()) {
                RecordType sub = getRecordType(fetchedRef ? getRefDataType(field) : field.type());
                FetchPlan subPlan = fetchPlan.descend(field.name());
                if (Entity.class.isAssignableFrom(sub.type())) {
                    PkInfo pkInfo = calculatePkInfo(sub, subPlan);
                    if (pkInfo.offset() >= 0 && (pkInfo.columnCount() == 1 || pkInfo.constructor() != null)) {
                        //noinspection unchecked
                        out.add(new ColumnSkipper.SkipRegion(cursor, cursor + columnCount,
                                cursor + pkInfo.offset(), pkInfo.columnCount(), pkInfo.constructor(),
                                (Class<? extends Entity<?>>) sub.type(),
                                RowIdentity.isSealedSubtype(sub.type()), false));
                    }
                }
                collectSkipRegions(sub, cursor, out, subPlan);
            }
            cursor += columnCount;
        }
    }

    /**
     * Returns the number of JDBC columns a field consumes in the flat args array.
     *
     * <p>This accounts for:</p>
     * <ul>
     *   <li>Custom converters that may consume multiple columns</li>
     *   <li>References, which consume the columns of the key they hold</li>
     *   <li>Nested records that expand to multiple columns recursively</li>
     *   <li>Lists of a projection, which hold rows of another table and consume none</li>
     *   <li>Simple fields that consume exactly one column</li>
     * </ul>
     *
     * @param field the field to calculate column count for.
     * @return the number of columns the field consumes.
     * @throws SqlTemplateException if the field type cannot be analyzed.
     */
    private static int getFieldColumnCount(RecordField field, FetchPlan fetchPlan) throws SqlTemplateException {
        if (ProjectionLists.isList(field)) {
            return 0;
        }
        var converter = getORMConverter(field);
        if (converter.isPresent()) {
            return converter.get().getParameterCount();
        }
        if (isRecord(field.type())) {
            return getParameterCount(getRecordType(field.type()), fetchPlan.descend(field.name()))
                    + discriminatorColumnCount(field, field.type());
        }
        if (Ref.class.isAssignableFrom(field.type()) && fetchPlan.fetches(field.name())) {
            // A resolved reference consumes the referenced record's columns, exactly as an entity foreign key.
            return getParameterCount(getRecordType(getRefDataType(field)), fetchPlan.descend(field.name()))
                    + discriminatorColumnCount(field, getRefDataType(field));
        }
        if (Ref.class.isAssignableFrom(field.type()) && isPolymorphicData(getRefDataType(field))) {
            // Polymorphic FK: discriminator + PK columns.
            return 2;
        }
        if (Ref.class.isAssignableFrom(field.type())) {
            var keyField = referencedKeyField(getRefDataType(field));
            return isRecord(keyField.type()) ? getParameterCount(getRecordType(keyField.type()), FetchPlan.NONE) : 1;
        }
        return 1;
    }
}
