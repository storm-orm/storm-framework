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

import static java.util.Optional.empty;
import static st.orm.core.template.impl.RecordReflection.getRecordType;
import static st.orm.core.template.impl.RecordReflection.isRecord;
import static st.orm.core.template.impl.RecordReflection.isSealedEntity;
import static st.orm.core.template.impl.RecordValidation.validateDataType;

import java.lang.annotation.Annotation;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Parameter;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.PK;
import st.orm.SqlTemplateException;
import st.orm.StormConfig;
import st.orm.core.spi.Instantiators;
import st.orm.core.spi.Nullability;
import st.orm.core.spi.RefFactory;
import st.orm.mapping.Instantiator;

/**
 * Factory for creating instances of a specific type.
 */
public final class ObjectMapperFactory {

    private ObjectMapperFactory() {
    }

    /**
     * Returns a factory for creating instances of the specified type.
     *
     * @param columnCount the number of columns to use as constructor arguments.
     * @param type the type of the instance to create.
     * @param refFactory the factory for creating ref instances for entities and projections.
     * @param config the configuration of the template the rows are read for, which decides how a transaction keeps
     *               the entities read.
     * @return a factory for creating instances of the specified type.
     * @param <T> the type of the instance to create.
     * @throws SqlTemplateException if the factory could not be created.
     */
    public static <T> Optional<ObjectMapper<T>> getObjectMapper(int columnCount,
                                                                Class<T> type,
                                                                RefFactory refFactory,
                                                                StormConfig config) throws SqlTemplateException {
        return getObjectMapper(columnCount, type, refFactory, FetchPlan.NONE, config);
    }

    /**
     * Returns a factory for creating instances of the specified type, consuming the columns of the references the
     * statement resolved.
     *
     * @param columnCount the number of columns to use as constructor arguments.
     * @param type the type of the instance to create.
     * @param refFactory the factory for creating ref instances for entities and projections.
     * @param fetchPlan the references the statement resolved as part of its select list.
     * @param config the configuration of the template the rows are read for, which decides how a transaction keeps
     *               the entities read.
     * @return a factory for creating instances of the specified type.
     * @param <T> the type of the instance to create.
     * @throws SqlTemplateException if the factory could not be created.
     * @since 1.13
     */
    static <T> Optional<ObjectMapper<T>> getObjectMapper(int columnCount,
                                                         Class<T> type,
                                                         RefFactory refFactory,
                                                         FetchPlan fetchPlan,
                                                         StormConfig config) throws SqlTemplateException {
        if (type.isPrimitive()) {
            return PrimitiveMapper.getFactory(columnCount, type);
        }
        if (Data.class.isAssignableFrom(type)) {
            //noinspection unchecked
            validateDataType((Class<? extends Data>) type, false);
        }
        if (isSealedEntity(type)) {
            return RecordMapper.getSealedFactory(columnCount, type, refFactory,
                    QueryEntityCaches.of(refFactory.transactionContext(), config));
        }
        if (isRecord(type)) {
            return RecordMapper.getFactory(columnCount, getRecordType(type), refFactory,
                    QueryEntityCaches.of(refFactory.transactionContext(), config), fetchPlan);
        }
        if (type.isEnum()) {
            return EnumMapper.getFactory(columnCount, type);
        }
        // Leaf value types (UUID, String, BigDecimal, boxed primitives, java.time.*, etc.) are
        // produced as-is by the column reader. Skip the constructor scan so we don't try to
        // reflect into JDK-private constructors like UUID(byte[]).
        if (ValueMapper.isValueType(type)) {
            return ValueMapper.getFactory(columnCount, type);
        }
        for (Constructor<?> constructor : type.getDeclaredConstructors()) {
            int parameterCount = constructor.getParameterTypes().length;
            if (parameterCount == columnCount) {
                return Optional.of(wrapConstructor(constructor));
            }
        }
        return empty();
    }

    /**
     * Returns the failure of reading a result as a type that takes another number of columns, for which
     * {@link #getObjectMapper} has no mapper.
     *
     * @param columnCount the number of columns of the result.
     * @param type the type the result is read as.
     * @param refFactory the factory for creating ref instances for entities and projections.
     * @param fetchPlan the references the statement resolved as part of its select list.
     * @return the failure.
     * @throws SqlTemplateException if the columns of the type could not be determined.
     * @since 1.18
     */
    static SqlTemplateException columnMismatch(int columnCount,
                                               Class<?> type,
                                               RefFactory refFactory,
                                               FetchPlan fetchPlan) throws SqlTemplateException {
        var expected = getColumnCount(type, refFactory, fetchPlan);
        if (expected.isEmpty()) {
            return new SqlTemplateException("%s has no constructor that takes %s."
                    .formatted(type.getSimpleName(), columns(columnCount)));
        }
        return new SqlTemplateException("%s takes %s, but the result has %d."
                .formatted(type.getSimpleName(), columns(expected.getAsInt()), columnCount));
    }

    /**
     * Returns the number of columns a result has that is read as the given type, or an empty value for a class that is
     * no record: each of its constructors takes a number of columns of its own.
     *
     * @param type the type the result is read as.
     * @param refFactory the factory for creating ref instances for entities and projections.
     * @param fetchPlan the references the statement resolves as part of its select list.
     * @return the number of columns.
     * @throws SqlTemplateException if the columns of the type could not be determined.
     * @since 1.18
     */
    static OptionalInt getColumnCount(Class<?> type,
                                      RefFactory refFactory,
                                      FetchPlan fetchPlan) throws SqlTemplateException {
        if (isSealedEntity(type)) {
            return OptionalInt.of(RecordMapper.getSealedColumnCount(type, refFactory));
        }
        if (isRecord(type)) {
            return OptionalInt.of(RecordMapper.getColumnCount(type, fetchPlan));
        }
        return type.isPrimitive() || type.isEnum() || ValueMapper.isValueType(type) ? OptionalInt.of(1) : OptionalInt.empty();
    }

    private static String columns(int count) {
        return count == 1 ? "1 column" : "%d columns".formatted(count);
    }

    /**
     * Wraps the specified constructor in a factory.
     *
     * @param constructor the constructor to wrap.
     * @return a factory for creating instances using the specified constructor.
     * @param <T> the type of the instance to create.
     */
    private static <T> ObjectMapper<T> wrapConstructor(Constructor<?> constructor) {
        // Replace StringBuilder with String in the constructor for max JDBC compatibility.
        Class<?>[] parameterTypes = constructor.getParameterTypes();
        BitSet stringBuilders = new BitSet(parameterTypes.length);
        for (int i = 0; i < parameterTypes.length; i++) {
            if (parameterTypes[i] == StringBuilder.class) {
                stringBuilders.set(i);
                parameterTypes[i] = String.class;
            }
        }
        @SuppressWarnings("unchecked")
        Construction<T> construction = construction((Constructor<T>) constructor);
        if (stringBuilders.isEmpty()) {
            return new ObjectMapper<>() {
                @Override public Class<?>[] getParameterTypes() { return parameterTypes; }

                @Override public T newInstance(Object[] args) throws SqlTemplateException {
                    return construction.construct(args, 0);
                }
            };
        }
        return new ObjectMapper<>() {
            @Override public Class<?>[] getParameterTypes() { return parameterTypes; }

            @Override public T newInstance(Object[] args) throws SqlTemplateException {
                for (int i = stringBuilders.nextSetBit(0); i >= 0; i = stringBuilders.nextSetBit(i + 1)) {
                    args[i] = new StringBuilder(args[i].toString());
                }
                return construction.construct(args, 0);
            }
        };
    }

    /**
     * Constructs a new instance of the specified type using the specified constructor and arguments.
     *
     * @param constructor the constructor to use for creating the instance.
     * @param args the arguments to pass to the constructor.
     * @param offset the parameter offset of the top-level input.
     * @return a new instance of the specified type using the specified constructor and arguments.
     * @param <T> the type of the instance to create.
     * @throws SqlTemplateException if the instance could not be created.
     */
    static <T> T construct(Constructor<T> constructor, Object[] args, int offset) throws SqlTemplateException {
        return construction(constructor).construct(args, offset);
    }

    /**
     * Returns the means to construct instances through the given constructor, with its metadata resolved now. A
     * caller that constructs through the same constructor for every row holds it, so a row looks nothing up.
     *
     * @param constructor the constructor to construct instances through.
     * @return the construction.
     * @param <T> the type of the instances.
     */
    static <T> Construction<T> construction(Constructor<T> constructor) {
        return new Construction<>(constructor, CONSTRUCTOR_META.get(constructor.getDeclaringClass()).get(constructor));
    }

    /**
     * Constructs instances through one constructor, with its metadata resolved once.
     *
     * @param <T> the type of the instances.
     */
    static final class Construction<T> {
        private final Constructor<T> constructor;
        private final ConstructorMeta meta;

        private Construction(Constructor<T> constructor, ConstructorMeta meta) {
            this.constructor = constructor;
            this.meta = meta;
        }

        /**
         * Constructs a new instance from the given arguments.
         *
         * @param args the arguments to pass to the constructor.
         * @param offset the parameter offset of the top-level input, for error messages.
         * @return the new instance.
         * @throws SqlTemplateException if the instance could not be created.
         */
        T construct(Object[] args, int offset) throws SqlTemplateException {
            try {
                boolean[] nonNull = meta.nonNull();
                boolean[] primitive = meta.primitive();
                for (int i = 0; i < nonNull.length; i++) {
                    if (args[i] == null) {
                        if (nonNull[i]) {
                            throw new SqlTemplateException("Database returned NULL for non-nullable field '%s.%s' at column position %d. Either %s, ensure the column has a NOT NULL constraint with a default value, or verify the query returns the expected data."
                                    .formatted(constructor.getDeclaringClass().getSimpleName(), meta.parameterNames()[i], offset + i + 1, nullableHint(constructor.getDeclaringClass())));
                        }
                        if (primitive[i]) {
                            throw new SqlTemplateException("Database returned NULL for primitive field '%s.%s' at column position %d. Primitive types cannot hold null values. Change the field type to its wrapper class (e.g., int to Integer) and %s, or ensure the column is NOT NULL."
                                    .formatted(constructor.getDeclaringClass().getSimpleName(), meta.parameterNames()[i], offset + i + 1, nullableHint(constructor.getDeclaringClass())));
                        }
                    }
                }
                var instantiator = meta.instantiator();
                if (instantiator != null) {
                    // Generated instantiator: constructs through the canonical constructor without reflection.
                    //noinspection unchecked
                    return (T) instantiator.instantiate(args);
                }
                try {
                    // The cached constructor instance: its accessible flag was set before the entry was published
                    // through the cache's volatile array, which makes the flag visible to every thread.
                    //noinspection unchecked
                    return (T) meta.constructor().newInstance(args);
                } catch (InvocationTargetException e) {
                    throw e.getTargetException();
                }
            } catch (SqlTemplateException e) {
                throw e;
            } catch (Throwable t) {
                throw new SqlTemplateException("Failed to create a new instance of %s.".formatted(constructor.getDeclaringClass().getSimpleName()), t);
            }
        }
    }

    /**
     * Precomputed constructor metadata for the row mapping hot path.
     *
     * @param constructor the constructor with its accessible flag set.
     * @param parameterNames the parameter names, for error messages.
     * @param nonNull whether each parameter is marked as non-null.
     * @param primitive whether each parameter is a primitive type.
     * @param instantiator the generated instantiator for the constructor, or null to construct reflectively.
     */
    private record ConstructorMeta(Constructor<?> constructor,
                                   String[] parameterNames,
                                   boolean[] nonNull,
                                   boolean[] primitive,
                                   @Nullable Instantiator<?> instantiator) {}

    /**
     * The metadata of a declaring class's constructors, looked up for every row. A caller passes the same
     * {@link Constructor} instance row after row, so the instance a caller passed is kept with its metadata and
     * found by identity, without the hashing and parameter-type comparison a map keyed by constructor costs; a class
     * has few constructors, so the entries are a small array, replaced as a whole when one is added.
     */
    private static final class ConstructorMetas {

        /** A constructor instance a caller passed, with its metadata. */
        private record Entry(Constructor<?> constructor, ConstructorMeta meta) {}

        private volatile Entry[] entries = new Entry[0];

        ConstructorMeta get(Constructor<?> constructor) {
            for (var entry : entries) {
                if (entry.constructor() == constructor) {
                    return entry.meta();
                }
            }
            return add(constructor);
        }

        private synchronized ConstructorMeta add(Constructor<?> constructor) {
            ConstructorMeta meta = null;
            for (var entry : entries) {
                if (entry.constructor() == constructor) {
                    return entry.meta();
                }
                if (meta == null && entry.constructor().equals(constructor)) {
                    // Another instance of a constructor already seen: its metadata is shared.
                    meta = entry.meta();
                }
            }
            if (meta == null) {
                meta = constructorMeta(constructor);
            }
            var grown = Arrays.copyOf(entries, entries.length + 1);
            grown[entries.length] = new Entry(constructor, meta);
            entries = grown;
            return meta;
        }
    }

    /**
     * Precomputed constructor metadata per declaring class. {@link ClassValue} ties each entry to the lifetime of the
     * declaring class, so cached constructors never pin the class or its class loader.
     */
    private static final ClassValue<ConstructorMetas> CONSTRUCTOR_META = new ClassValue<>() {
        @Override
        protected ConstructorMetas computeValue(Class<?> type) {
            return new ConstructorMetas();
        }
    };

    private static ConstructorMeta constructorMeta(Constructor<?> constructor) {
        Class<?>[] parameterTypes = constructor.getParameterTypes();
        Parameter[] parameters = constructor.getParameters();
        String[] parameterNames = new String[parameters.length];
        boolean[] nonNull = new boolean[parameters.length];
        boolean[] primitive = new boolean[parameters.length];
        for (int i = 0; i < parameters.length; i++) {
            parameterNames[i] = parameters[i].getName();
            nonNull[i] = isNonnull(parameters[i]);
            primitive[i] = parameterTypes[i].isPrimitive();
        }
        constructor.setAccessible(true);
        return new ConstructorMeta(constructor, parameterNames, nonNull, primitive, findInstantiator(constructor));
    }

    /**
     * Returns the generated instantiator for the given constructor, or {@code null} if none is registered or the
     * constructor is not the one the instantiator was generated for.
     *
     * <p>Instantiators are generated for the canonical constructor of records and the primary constructor of
     * Kotlin data classes. For records the constructor is verified against the record components; for non-record
     * classes the registered instantiator is trusted, as the reflection provider resolves the primary
     * constructor.</p>
     */
    @Nullable
    private static Instantiator<?> findInstantiator(Constructor<?> constructor) {
        Class<?> declaringClass = constructor.getDeclaringClass();
        Instantiator<?> instantiator = Instantiators.find(declaringClass);
        if (instantiator == null) {
            return null;
        }
        if (declaringClass.isRecord()) {
            RecordComponent[] components = declaringClass.getRecordComponents();
            Class<?>[] parameterTypes = constructor.getParameterTypes();
            if (components.length != parameterTypes.length) {
                return null;
            }
            for (int i = 0; i < components.length; i++) {
                if (components[i].getType() != parameterTypes[i]) {
                    return null;
                }
            }
        }
        return instantiator;
    }

    @SuppressWarnings("unchecked")
    private static final Class<? extends Annotation> KOTLIN_METADATA = ((Supplier<Class<? extends Annotation>>) () -> {
        try {
            return (Class<? extends Annotation>) Class.forName("kotlin.Metadata");
        } catch (ClassNotFoundException e) {
            return null;
        }
    }).get();

    /**
     * Returns {@code true} if the specified class is a Kotlin class (i.e. annotated with {@code kotlin.Metadata}).
     */
    static boolean isKotlinClass(Class<?> clazz) {
        return KOTLIN_METADATA != null && clazz.isAnnotationPresent(KOTLIN_METADATA);
    }

    /**
     * Returns language-appropriate guidance for making a field nullable.
     *
     * @param clazz the declaring class of the field.
     * @return a hint string for Java ({@code @Nullable}) or Kotlin (nullable type syntax).
     */
    static String nullableHint(Class<?> clazz) {
        return isKotlinClass(clazz)
                ? "make the property nullable (e.g., String?)"
                : "annotate the field with @Nullable (org.jspecify.annotations or jakarta.annotation), or opt the class or package out of null-marked defaults with @NullUnmarked";
    }


    /**
     * Returns true if the specified parameter is marked as non-null, false otherwise.
     *
     * <p>Only called when building {@link ConstructorMeta}, which caches the result per constructor parameter.</p>
     *
     * @param parameter the parameter to check for a non-null characteristics.
     * @return true if the specified parameter is marked as non-null, false otherwise.
     */
    static boolean isNonnull(Parameter parameter) {
        return parameter.isAnnotationPresent(PK.class)
                || Nullability.isNonNull(parameter, parameter.getAnnotatedType(), parameter.getDeclaringExecutable(),
                        parameter.getDeclaringExecutable().getDeclaringClass());
    }
}
