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

import static st.orm.core.spi.Providers.getORMConverter;
import static st.orm.core.template.impl.RecordReflection.findPkField;
import static st.orm.core.template.impl.RecordReflection.getFkTargetType;
import static st.orm.core.template.impl.RecordReflection.getPkLeaves;
import static st.orm.core.template.impl.RecordReflection.getRecordFields;
import static st.orm.core.template.impl.RecordReflection.isRecord;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import st.orm.Convert;
import st.orm.Data;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Joined;
import st.orm.Json;
import st.orm.Metamodel;
import st.orm.PersistenceException;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.Ref;
import st.orm.SqlTemplateException;
import st.orm.core.spi.ProjectionSource;
import st.orm.mapping.RecordField;

/**
 * The lists of a projection: the components that hold the rows that refer to the projection's row.
 *
 * <p>A {@code List} component is one of these when the projection names its source with {@link ProjectionOf},
 * the elements are entities or projections, and neither {@link Json} nor {@link Convert} maps the component to a column.
 * A default converter does not, so what a component means follows from its declaration and not from the converters on
 * the class path. {@link ProjectionMapping} refuses the lists that cannot be read, such as one whose elements have no
 * foreign key to the projection.</p>
 *
 * @since 1.18
 */
public final class ProjectionLists {

    /**
     * A list of a projection.
     *
     * @param declaringType the projection that declares the list.
     * @param component the position of the list among the components of the projection.
     * @param keyComponent the position of the primary key among the components of the projection.
     * @param compoundKey whether the primary key spans more than one column.
     * @param name the name of the component.
     * @param key the primary key of the source of the projection.
     * @param elementType the entity or projection the list holds.
     * @param foreignKey the foreign key of the elements, or of their source, that refers to the source of the projection.
     * @param elementKey the primary key of the elements, or of their source, which orders the list.
     * @param joined whether the statement that reads the projection reads the list as well.
     */
    record ProjectionList(Class<? extends Data> declaringType,
                          int component,
                          int keyComponent,
                          boolean compoundKey,
                          String name,
                          Metamodel<?, ?> key,
                          Class<? extends Data> elementType,
                          Metamodel<?, ?> foreignKey,
                          Metamodel<?, ?> elementKey,
                          boolean joined) {

        @Override
        public String toString() {
            return "%s.%s".formatted(declaringType.getSimpleName(), name);
        }
    }

    /** The lists per type, in declaration order; a type that cannot be read has no entry. */
    private static final ClassValue<List<ProjectionList>> LISTS = new ClassValue<>() {
        @Override
        protected List<ProjectionList> computeValue(Class<?> type) {
            return isRecord(type) ? resolve(type) : List.of();
        }
    };

    private ProjectionLists() {
    }

    /**
     * Returns the lists a type declares, in declaration order.
     *
     * @param type the type of a result.
     * @return the lists, empty for a type that declares none.
     * @throws PersistenceException if the mapping of the type is invalid, or if a component of the type holds a
     *                              projection with lists.
     */
    static List<ProjectionList> of(Class<?> type) {
        return LISTS.get(type);
    }

    /**
     * Refuses to stream the rows of a projection with lists, which are complete only once their lists are read.
     *
     * @param type the type of a result.
     * @throws PersistenceException if the type declares a list.
     */
    static void requireStreamable(Class<?> type) {
        var lists = of(type);
        if (!lists.isEmpty()) {
            throw new PersistenceException("%s is a list, which is read once the rows of %s are complete, so the result cannot be streamed. Read a result list, a page, or windows, which are complete one by one."
                    .formatted(lists.getFirst(), type.getSimpleName()));
        }
    }

    /**
     * Returns whether a field is a list of a projection rather than a column.
     *
     * @param field a field of any record type.
     * @return {@code true} if the field holds rows of another table.
     */
    static boolean isList(RecordField field) {
        return elementType(field) != null;
    }

    /**
     * Returns whether a type declares a list.
     *
     * @param type any type.
     * @return {@code true} if one of the components of the type is a list of a projection.
     */
    public static boolean hasLists(Class<?> type) {
        return ProjectionSource.find(type).isPresent() && isRecord(type)
                && getRecordFields(type).stream().anyMatch(ProjectionLists::isList);
    }

    /**
     * Returns whether a type is an entity or a projection. A type that names its source is a projection,
     * whether it implements {@link Projection} or {@link Data} alone.
     *
     * @param type any type.
     * @return {@code true} if the type is read from a table or a query.
     */
    static boolean isEntityOrProjection(Class<?> type) {
        return Entity.class.isAssignableFrom(type) || Projection.class.isAssignableFrom(type)
                || ProjectionSource.find(type).isPresent();
    }

    /**
     * Returns the entity or projection a list of a projection holds, or {@code null} for a field that is not such a
     * list.
     */
    static @Nullable Class<? extends Data> elementType(RecordField field) {
        return field.type() == List.class && ProjectionSource.find(field.declaringType()).isPresent()
                ? rowType(field)
                : null;
    }

    /**
     * Returns the entity or projection that a field holds rows of, in a collection, a map or an array and whatever the
     * type that declares it, or {@code null} for any other field and for one that {@link Json} or {@link Convert} maps to
     * a column.
     */
    @SuppressWarnings("unchecked")
    static @Nullable Class<? extends Data> rowType(RecordField field) {
        var type = field.type();
        var held = type.isArray()
                ? new Type[] {type.getComponentType()}
                : (Iterable.class.isAssignableFrom(type) || Map.class.isAssignableFrom(type))
                        && field.genericType() instanceof ParameterizedType parameterized
                        ? parameterized.getActualTypeArguments()
                        : new Type[0];
        for (var argument : held) {
            var bound = argument instanceof WildcardType wildcard ? wildcard.getUpperBounds()[0] : argument;
            if (bound instanceof Class<?> row && isEntityOrProjection(row)) {
                return isColumn(field) ? null : (Class<? extends Data>) row;
            }
        }
        return null;
    }

    private static boolean isColumn(RecordField field) {
        return (field.isAnnotationPresent(Json.class) || field.isAnnotationPresent(Convert.class))
                && getORMConverter(field).isPresent();
    }

    /**
     * Returns the foreign keys that a list can follow, by their paths from the source of its elements. The list follows
     * the only foreign key that refers to the source of the projection, which the element may leave out. Where there are
     * more, it follows the one by which the element refers back to the projection itself. A key that refers to the parent
     * as anything else is shown and does not decide, so without one key that refers back the list is ambiguous.
     *
     * @param elementType the type of the elements.
     * @param declaringType the projection that declares the list.
     * @return the paths, one for a list that can be read.
     */
    static List<String> foreignKeys(Class<?> elementType, Class<?> declaringType) throws SqlTemplateException {
        var parent = ProjectionSource.sourceOf(declaringType);
        var foreignKeys = foreignKeys(ProjectionSource.sourceOf(elementType), "",
                target -> ProjectionSource.sourceOf(target) == parent);
        if (foreignKeys.size() > 1) {
            var back = foreignKeys(elementType, "", target -> target == declaringType);
            if (back.size() == 1) {
                return back;
            }
        }
        return foreignKeys;
    }

    /**
     * Returns the foreign keys of a type whose target is accepted. The ones of an inline record are foreign keys of the
     * type itself.
     */
    private static List<String> foreignKeys(Class<?> type, String prefix, Predicate<Class<?>> target)
            throws SqlTemplateException {
        var foreignKeys = new ArrayList<String>();
        for (var field : getRecordFields(type)) {
            if (field.isAnnotationPresent(FK.class)) {
                if (target.test(getFkTargetType(field))) {
                    foreignKeys.add(prefix + field.name());
                }
            } else if (isRecord(field.type()) && getORMConverter(field).isEmpty()) {
                foreignKeys.addAll(foreignKeys(field.type(), prefix + field.name() + ".", target));
            }
        }
        return foreignKeys;
    }

    @SuppressWarnings("unchecked")
    private static List<ProjectionList> resolve(Class<?> type) {
        String useMessage = ProjectionMapping.validateUse(type);
        if (!useMessage.isEmpty()) {
            throw new PersistenceException(useMessage);
        }
        try {
            if (Data.class.isAssignableFrom(type)) {
                RecordValidation.validateDataType((Class<? extends Data>) type, false);
            }
            var nested = findNested(type, type.getSimpleName());
            if (nested.isPresent()) {
                throw new PersistenceException("%s is a list of a projection that is read as part of another type. A projection with lists is read by itself or as the element of a list."
                        .formatted(nested.get()));
            }
            if (!hasLists(type)) {
                return List.of();
            }
            var declaringType = (Class<? extends Data>) type;
            var fields = getRecordFields(type);
            int keyComponent = fields.indexOf(findPkField(type).orElseThrow());
            boolean compoundKey = getPkLeaves(type).size() > 1;
            var key = keyOf(ProjectionSource.find(type).orElseThrow());
            var lists = new ArrayList<ProjectionList>();
            for (int i = 0; i < fields.size(); i++) {
                var elementType = elementType(fields.get(i));
                if (elementType == null) {
                    continue;
                }
                var source = (Class<? extends Data>) ProjectionSource.sourceOf(elementType);
                var foreignKey = foreignKeys(elementType, type).getFirst();
                lists.add(new ProjectionList(declaringType, i, keyComponent, compoundKey, fields.get(i).name(), key,
                        elementType, Metamodel.of(source, foreignKey), keyOf(source),
                        fields.get(i).isAnnotationPresent(Joined.class)));
            }
            return List.copyOf(lists);
        } catch (SqlTemplateException e) {
            throw new PersistenceException(e);
        }
    }

    private static Metamodel<?, ?> keyOf(Class<? extends Data> source) {
        return Metamodel.of(source, findPkField(source).orElseThrow().name());
    }

    /** Returns the path of the first list that a component of the type holds, at any depth a row is mapped to. */
    private static Optional<String> findNested(Class<?> type, String path) {
        for (var field : getRecordFields(type)) {
            if (Ref.class.isAssignableFrom(field.type()) || !isRecord(field.type())
                    || getORMConverter(field).isPresent()) {
                continue;
            }
            String fieldPath = path + "." + field.name();
            var list = hasLists(field.type())
                    ? getRecordFields(field.type()).stream().filter(ProjectionLists::isList).findFirst()
                    : Optional.<RecordField>empty();
            if (list.isPresent()) {
                return Optional.of(fieldPath + "." + list.get().name());
            }
            var nested = findNested(field.type(), fieldPath);
            if (nested.isPresent()) {
                return nested;
            }
        }
        return Optional.empty();
    }
}
