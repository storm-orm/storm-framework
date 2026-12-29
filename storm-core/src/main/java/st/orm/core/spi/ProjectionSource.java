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
package st.orm.core.spi;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import st.orm.Convert;
import st.orm.Data;
import st.orm.Entity;
import st.orm.Json;
import st.orm.Projected;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.Ref;
import st.orm.mapping.RecordField;

/**
 * Resolves the source a projection names with {@link ProjectionOf}, and the fields it maps its columns by.
 *
 * @since 1.18
 */
public final class ProjectionSource {

    /** The source per projection type; empty for a type that names none. */
    private static final ClassValue<Optional<Class<? extends Data>>> SOURCE = new ClassValue<>() {
        @Override
        protected Optional<Class<? extends Data>> computeValue(Class<?> type) {
            return Optional.ofNullable(type.getAnnotation(ProjectionOf.class)).map(ProjectionOf::value);
        }
    };

    private ProjectionSource() {
    }

    /**
     * Returns the source of a projection.
     *
     * @param type the type to inspect.
     * @return the source, or empty when the type names none.
     */
    public static Optional<Class<? extends Data>> find(Class<?> type) {
        return SOURCE.get(type);
    }

    /**
     * Returns the type whose rows a type reads: the source of a projection that names one, and the type itself
     * otherwise.
     *
     * @param type the type to inspect.
     * @return the source, or the type itself.
     */
    public static Class<?> sourceOf(Class<?> type) {
        var source = find(type);
        return source.isPresent() ? source.get() : type;
    }

    /**
     * Returns the path that {@link Projected} names for a component of a projection.
     *
     * @param field a field of any record type.
     * @return the path, or {@code null} for a field that names none, and for one whose type names no source.
     */
    public static @Nullable String findPath(RecordField field) {
        var projected = field.getAnnotation(Projected.class);
        return projected == null || projected.value().isEmpty() || find(field.declaringType()).isEmpty()
                ? null
                : projected.value();
    }

    /**
     * Returns the component of the source that a field of a projection reads: the one at the path that
     * {@link Projected} names, and the one of the same name otherwise.
     *
     * @param field a field of any record type.
     * @return the component, or {@code null} when the declaring type names no source, when the source leads to no such
     *         component, and for a list, whose path starts at its elements.
     */
    public static @Nullable RecordField findField(RecordField field) {
        return findField(Providers.getORMReflection(), field);
    }

    static @Nullable RecordField findField(ORMReflection reflection, RecordField field) {
        var source = find(field.declaringType()).orElse(null);
        if (source == null) {
            return null;
        }
        String path = findPath(field);
        if (path != null && holdsRows(field)) {
            return null;
        }
        var fields = follow(reflection, source, path == null ? field.name() : path);
        return fields.isEmpty() ? null : fields.getLast();
    }

    /** Returns whether a component is a list of entities or projections, and does not map them to a column itself. */
    private static boolean holdsRows(RecordField field) {
        if (field.type() != List.class || field.isAnnotationPresent(Json.class) || field.isAnnotationPresent(Convert.class)
                || !(field.genericType() instanceof ParameterizedType type)) {
            return false;
        }
        var argument = type.getActualTypeArguments()[0];
        return (argument instanceof WildcardType wildcard ? wildcard.getUpperBounds()[0] : argument) instanceof Class<?> element
                && isEntityOrProjection(element);
    }

    /**
     * Returns whether a type is an entity or a projection. A type that names its source is a projection,
     * whether it implements {@link Projection} or {@link Data} alone.
     *
     * @param type any type.
     * @return {@code true} if the type is read from a table or a query.
     */
    public static boolean isEntityOrProjection(Class<?> type) {
        return Entity.class.isAssignableFrom(type) || Projection.class.isAssignableFrom(type) || find(type).isPresent();
    }

    /**
     * Returns the components a path passes, the one it leads to included. It follows a foreign key that is held as a
     * record or as a {@link Ref}, and an inline record.
     *
     * @param type the type the path starts at.
     * @param path the names of the components, separated by dots.
     * @return the components, or an empty list when the path leads nowhere.
     */
    public static List<RecordField> follow(Class<?> type, String path) {
        return follow(Providers.getORMReflection(), type, path);
    }

    private static List<RecordField> follow(ORMReflection reflection, Class<?> type, String path) {
        var fields = new ArrayList<RecordField>();
        Class<?> current = type;
        for (String name : path.split("\\.", -1)) {
            var field = reflection.findRecordType(current).stream()
                    .flatMap(recordType -> recordType.fields().stream())
                    .filter(candidate -> candidate.name().equals(name))
                    .findFirst();
            if (field.isEmpty()) {
                return List.of();
            }
            fields.add(field.get());
            current = referredType(field.get());
        }
        return fields;
    }

    /**
     * Returns the type of a field, or the type a {@link Ref} refers to.
     *
     * @param field a field of any record type.
     * @return the type that holds the components beyond the field.
     */
    public static Class<?> referredType(RecordField field) {
        return Ref.class.isAssignableFrom(field.type())
                && field.genericType() instanceof ParameterizedType type
                && type.getActualTypeArguments()[0] instanceof Class<?> referred
                ? referred
                : field.type();
    }

    /**
     * Returns the field a column is named by: the component of the source for a field of a projection that names one,
     * and the field itself otherwise. The source's own field goes to the name resolvers, so a projection and its source
     * always name the same column.
     *
     * @param field a field of any record type.
     * @return the field to resolve the column name of.
     */
    public static RecordField columnField(RecordField field) {
        var source = findField(field);
        if (source == null) {
            return field;
        }
        // A path can lead to a component of a projection that the source refers to, whose column has a source as well.
        var origin = findField(source);
        return origin != null ? origin : source;
    }

    /**
     * Returns a field with the annotations that its own type declares, and without those that a projection takes from its
     * source.
     *
     * @param field a field of any record type.
     * @return the field as its type declares it.
     */
    public static RecordField declaredField(RecordField field) {
        return Providers.projectionReflection().declaredField(field);
    }

    /**
     * Returns whether a field states itself how its value is read, through a converter, a JSON or an enum mapping. A
     * component of a projection that states none takes the value mapping of its source.
     *
     * @param field a field of any record type.
     * @return {@code true} if the type that declares the field also declares its value mapping.
     */
    public static boolean declaresValueMapping(RecordField field) {
        return Providers.projectionReflection().declaresValueMapping(field);
    }
}
