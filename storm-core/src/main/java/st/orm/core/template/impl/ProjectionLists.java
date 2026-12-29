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

import static java.util.Comparator.comparing;
import static java.util.Objects.requireNonNull;
import static java.util.function.BinaryOperator.minBy;
import static java.util.stream.Collectors.joining;
import static st.orm.core.spi.Providers.getORMConverter;
import static st.orm.core.template.impl.RecordReflection.findPkField;
import static st.orm.core.template.impl.RecordReflection.getPkLeaves;
import static st.orm.core.template.impl.RecordReflection.getRecordFields;
import static st.orm.core.template.impl.RecordReflection.getReferredType;
import static st.orm.core.template.impl.RecordReflection.isRecord;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import st.orm.Convert;
import st.orm.Data;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Json;
import st.orm.Metamodel;
import st.orm.PersistenceException;
import st.orm.Projected;
import st.orm.ProjectionOf;
import st.orm.ProjectionQuery;
import st.orm.Ref;
import st.orm.SqlTemplateException;
import st.orm.core.spi.ProjectionSource;
import st.orm.core.spi.TypeDiscovery;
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
 * <p>The elements refer to the projection themselves, or the rows of another type refer to both: a coupling table, or
 * the type that {@link Projected#through()} names. The foreign key to the projection is the one there is, or the one at
 * the end of the path from the elements or from that type.</p>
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
     * @param foreignKey the foreign key that refers to the source of the projection, by its path from the elements or
     *                   their source, or from the link for a list that goes through one.
     * @param elementKey the primary key of the elements, or of their source, which orders the list.
     * @param link the type the list goes through, or {@code null} for a list whose elements refer to the projection
     *             themselves.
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
                          @Nullable Link link,
                          boolean joined) {

        /**
         * Returns the table the elements are read from: the one of the elements themselves, and the one of their source
         * for a foreign key of another table, which the source leads to whatever the elements hold.
         */
        Class<? extends Data> elementTable() {
            return link == null && !foreignKey.path().isEmpty() ? foreignKey.root() : elementType;
        }

        /**
         * Returns whether more than one row can lead from a projection to the same element, which is in the list once.
         */
        boolean repeats() {
            return link != null && !link.distinct();
        }

        @Override
        public String toString() {
            return "%s.%s".formatted(declaringType.getSimpleName(), name);
        }
    }

    /**
     * The type a list goes through: its rows refer to the projection and to the elements of the list.
     *
     * @param type the coupling table, or the type that {@link Projected#through()} names.
     * @param elementKey the primary key of the elements as the foreign key of the type holds it.
     * @param distinct whether the type connects a pair once, as a coupling table does.
     */
    record Link(Class<? extends Data> type, Metamodel<?, ?> elementKey, boolean distinct) {}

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
            if (bound instanceof Class<?> row && ProjectionSource.isEntityOrProjection(row)) {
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
     * How a list is connected to its projection.
     *
     * @param holder the type whose rows refer to the source of the projection: the source of the elements, or the type
     *               the list goes through.
     * @param parentKey the foreign key of the holder that the list follows, by its path.
     * @param elementKey the foreign key of the holder that refers to the elements, by its path, or {@code null} when
     *                   the elements are rows of the holder.
     */
    record Connection(Class<? extends Data> holder, String parentKey, @Nullable String elementKey) {}

    /**
     * Returns whether a list is read in the statement that reads its projection.
     *
     * @param field a field of any record type.
     * @return {@code true} if {@link Projected#joined()} joins the list.
     */
    static boolean isJoined(RecordField field) {
        var projected = field.getAnnotation(Projected.class);
        return projected != null && projected.joined();
    }

    /**
     * Returns the type that {@link Projected#through()} names for a list.
     *
     * @param field a field of any record type.
     * @return the type, or {@code null} for a field that names none.
     */
    static @Nullable Class<? extends Data> throughType(RecordField field) {
        var projected = field.getAnnotation(Projected.class);
        return projected == null || projected.through() == Data.class ? null : projected.through();
    }

    /**
     * Returns whether a type is a record whose rows are read without the other types of a sealed hierarchy.
     *
     * @param type any type.
     * @return {@code true} if a list can hold the type or go through it.
     */
    static boolean isReadByItself(Class<?> type) {
        return isRecord(type) && RecordReflection.findJoinedSealedParent(type).isEmpty()
                && RecordReflection.findSingleTableSealedParent(type).isEmpty();
    }

    /**
     * Resolves how a list is connected to its projection: which type leads to the projection, by which foreign key the
     * list follows it, and which other key leads to the elements when they are not rows of that type.
     *
     * @param field a list of a projection.
     * @return the connection.
     * @throws SqlTemplateException if nothing connects the list, or more than one thing does.
     */
    @SuppressWarnings("unchecked")
    static Connection connect(RecordField field) throws SqlTemplateException {
        String path = "%s.%s".formatted(field.declaringType().getSimpleName(), field.name());
        Class<?> parent = ProjectionSource.sourceOf(field.declaringType());
        var elementSource = (Class<? extends Data>) ProjectionSource.sourceOf(requireNonNull(elementType(field)));
        var through = throughType(field);
        String parentPath = ProjectionSource.findPath(field);
        var holder = through != null
                ? requireHolder(path, through)
                : parentPath != null ? elementSource : holder(path, field, parent, elementSource);
        String parentKey = parentPath != null
                ? requireParentKey(path, parentPath, holder, parent)
                : parentKey(path, holder, parent, holder != elementSource);
        return new Connection(holder, parentKey,
                holder == elementSource ? null : elementKey(path, holder, parentKey, elementSource));
    }

    /**
     * Returns the type whose rows refer to the projection when no annotation names it: the source of the elements when
     * it has a foreign key to the source of the projection, and the one coupling table between the two otherwise.
     */
    private static Class<? extends Data> holder(String path, RecordField field, Class<?> parent,
                                                Class<? extends Data> elementSource) throws SqlTemplateException {
        return foreignKeysTo(elementSource, parent).isEmpty()
                ? couplingTable(path, field.declaringType().getClassLoader(), parent, elementSource)
                : elementSource;
    }

    /** Returns the type that {@link Projected#through()} names, whose rows refer to the projection. */
    private static Class<? extends Data> requireHolder(String path, Class<? extends Data> holder)
            throws SqlTemplateException {
        if (!isReadByItself(holder) || ProjectionSource.find(holder).isPresent()) {
            throw new SqlTemplateException("%s cannot go through %s. The type to go through is a record or data class that maps a table or a query by itself, and not a sealed entity, one of its subtypes or a type with @ProjectionOf."
                    .formatted(path, holder.getSimpleName()));
        }
        return holder;
    }

    /**
     * Returns the path of a list, which leads from the holder to a foreign key to the source of the projection.
     */
    private static String requireParentKey(String path, String parentPath, Class<?> holder, Class<?> parent)
            throws SqlTemplateException {
        String message = ProjectionPaths.validatePath(path, holder, parentPath);
        if (!message.isEmpty()) {
            throw new SqlTemplateException(message);
        }
        var parentKey = ProjectionSource.follow(holder, parentPath).getLast();
        if (!parentKey.isAnnotationPresent(FK.class)) {
            throw new SqlTemplateException("%1$s follows the path '%2$s' from %3$s, which is no foreign key. The path of a list ends at a foreign key to %4$s."
                    .formatted(path, parentPath, holder.getSimpleName(), parent.getSimpleName()));
        }
        var referred = getReferredType(parentKey);
        if (ProjectionSource.sourceOf(referred) != parent) {
            throw new SqlTemplateException("%1$s follows the path '%2$s' from %3$s, which refers to %4$s. The path of a list ends at a foreign key to %5$s."
                    .formatted(path, parentPath, holder.getSimpleName(), referred.getSimpleName(), parent.getSimpleName()));
        }
        return parentPath;
    }

    /**
     * Returns the one foreign key of the holder that refers to the source of the projection.
     *
     * @param through whether the list goes through the holder, which the path of the list then starts at.
     */
    private static String parentKey(String path, Class<?> holder, Class<?> parent, boolean through)
            throws SqlTemplateException {
        var foreignKeys = foreignKeysTo(holder, parent);
        if (foreignKeys.isEmpty()) {
            throw new SqlTemplateException("%1$s cannot be read: %2$s declares no foreign key to %3$s. Name the path from %2$s to the foreign key with @Projected(\"...\")."
                    .formatted(path, holder.getSimpleName(), parent.getSimpleName()));
        }
        if (foreignKeys.size() > 1) {
            throw new SqlTemplateException("%1$s is ambiguous: %2$s refers to %3$s by more than one foreign key: %4$s. Name the one to follow: @Projected(\"%5$s\"%6$s)."
                    .formatted(path, holder.getSimpleName(), parent.getSimpleName(), names(holder, foreignKeys),
                            foreignKeys.getFirst(), through ? ", through = " + holder.getSimpleName() : ""));
        }
        return foreignKeys.getFirst();
    }

    /**
     * Returns the foreign key by which the rows of a holder refer to the elements of a list, for a list that holds
     * other rows than those of the holder. It is the one key to the source of the elements besides the key the list
     * follows.
     */
    private static String elementKey(String path, Class<? extends Data> holder, String parentKey,
                                     Class<?> elementSource) throws SqlTemplateException {
        String holderName = holder.getSimpleName();
        if (holder.isAnnotationPresent(ProjectionQuery.class)) {
            // The rows of a query are joined by a condition the query is given, and not by a foreign key.
            throw new SqlTemplateException("%1$s cannot go through %2$s, which reads a query. Declare a list of %2$s instead, or of a projection of it."
                    .formatted(path, holderName));
        }
        if (findPkField(holder).isEmpty()) {
            throw new SqlTemplateException("%1$s cannot go through %2$s, which has no primary key. Declare the key of %2$s with @PK."
                    .formatted(path, holderName));
        }
        var foreignKeys = foreignKeysTo(holder, elementSource).stream().filter(key -> !key.equals(parentKey)).toList();
        if (foreignKeys.isEmpty()) {
            throw new SqlTemplateException("%1$s cannot be read: %2$s declares no foreign key to %3$s. The list holds rows of the type it goes through, or the rows they refer to."
                    .formatted(path, holderName, elementSource.getSimpleName()));
        }
        if (foreignKeys.size() > 1) {
            throw new SqlTemplateException("%1$s is ambiguous: %2$s refers to %3$s by more than one foreign key: %4$s. Declare a list of %2$s instead, or of a projection of it, which holds the keys it shows."
                    .formatted(path, holderName, elementSource.getSimpleName(), names(holder, foreignKeys)));
        }
        return foreignKeys.getFirst();
    }

    /** Returns the foreign keys by which a type refers to another type, or to a projection of it, by their paths. */
    private static List<String> foreignKeysTo(Class<?> type, Class<?> source) throws SqlTemplateException {
        return foreignKeys(type, "", target -> ProjectionSource.sourceOf(target) == source);
    }

    private static String names(Class<?> holder, List<String> foreignKeys) {
        return foreignKeys.stream().map(key -> "%s.%s".formatted(holder.getSimpleName(), key)).collect(joining(", "));
    }

    /**
     * Returns the one coupling table between two types: an entity whose primary key is a foreign key to each of them.
     *
     * <p>The entities are those of the type index, which the metamodel processor writes. Two rows of such a table
     * cannot connect the same pair, so it adds nothing to a list but the other side. Entities that map the same table
     * by the same columns are one coupling table, read through the first of them by name.</p>
     *
     * @param classLoader the class loader of the projection, by which every thread finds the same entities.
     */
    private static Class<? extends Data> couplingTable(String path, ClassLoader classLoader, Class<?> parent,
                                                       Class<?> elementSource) throws SqlTemplateException {
        var found = new TreeMap<String, Class<? extends Data>>();
        if (parent != elementSource) {
            for (var type : TypeDiscovery.getDataTypes(classLoader)) {
                String key = couplingKey(type, parent, elementSource);
                if (key != null) {
                    found.merge(key, type, minBy(comparing(Class::getName)));
                }
            }
        }
        if (found.isEmpty() && !TypeDiscovery.isIndexAvailable(classLoader)) {
            throw new SqlTemplateException("%1$s cannot be read: %2$s declares no foreign key to %3$s, and a coupling table between the two cannot be found without the type index, which the metamodel processor writes. Let the processor run for the entities, name the type that connects them with @Projected(through = ...), or the path from %2$s to %3$s with @Projected(\"...\")."
                    .formatted(path, elementSource.getSimpleName(), parent.getSimpleName()));
        }
        if (found.isEmpty()) {
            throw new SqlTemplateException("%1$s cannot be read: %2$s declares no foreign key to %3$s, and no entity whose primary key is a foreign key to each of them connects the two. Name the type that connects them with @Projected(through = ...), or the path from %2$s to %3$s with @Projected(\"...\")."
                    .formatted(path, elementSource.getSimpleName(), parent.getSimpleName()));
        }
        if (found.size() > 1) {
            throw new SqlTemplateException("%s is ambiguous: %s each connect %s and %s. Name one of them with @Projected(through = ...)."
                    .formatted(path,
                            found.values().stream().map(Class::getSimpleName).sorted().collect(joining(" and ")),
                            parent.getSimpleName(), elementSource.getSimpleName()));
        }
        return found.firstEntry().getValue();
    }

    /**
     * Returns what identifies a type as a coupling table between two types, its table and its key columns, or
     * {@code null} for a type that is none. A coupling table is an entity with one foreign key to each of the two,
     * whose columns are those of its primary key. The names are the ones the type declares, or the default names. An
     * entity that cannot be read connects nothing, and is reported when it is used itself.
     */
    private static @Nullable String couplingKey(Class<? extends Data> type, Class<?> parent, Class<?> elementSource) {
        if (!Entity.class.isAssignableFrom(type) || !isReadByItself(type) || ProjectionSource.find(type).isPresent()) {
            return null;
        }
        try {
            var parentKeys = foreignKeysTo(type, parent);
            var elementKeys = foreignKeysTo(type, elementSource);
            if (parentKeys.size() != 1 || elementKeys.size() != 1) {
                return null;
            }
            var model = new ModelBuilderImpl().build(type, true);
            var primaryKey = new TreeSet<String>();
            var parentColumns = new TreeSet<String>();
            var elementColumns = new TreeSet<String>();
            for (var column : model.declaredColumns()) {
                if (column.primaryKey()) {
                    primaryKey.add(column.name());
                }
                if (column.foreignKey() && column.metamodel().fieldPath().equals(parentKeys.getFirst())) {
                    parentColumns.add(column.name());
                }
                if (column.foreignKey() && column.metamodel().fieldPath().equals(elementKeys.getFirst())) {
                    elementColumns.add(column.name());
                }
            }
            var foreignKeys = new TreeSet<>(parentColumns);
            foreignKeys.addAll(elementColumns);
            return primaryKey.equals(foreignKeys)
                    ? "%s.%s%s%s".formatted(model.schema(), model.name(), parentColumns, elementColumns)
                    : null;
        } catch (SqlTemplateException | PersistenceException e) {
            return null;
        }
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
                if (target.test(getReferredType(field))) {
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
                var field = fields.get(i);
                var elementType = elementType(field);
                if (elementType == null) {
                    continue;
                }
                var source = (Class<? extends Data>) ProjectionSource.sourceOf(elementType);
                var connection = connect(field);
                var holder = connection.holder();
                lists.add(new ProjectionList(declaringType, i, keyComponent, compoundKey, field.name(), key,
                        elementType, Metamodel.of(holder, connection.parentKey()), keyOf(source),
                        link(connection, ProjectionSource.sourceOf(type), source), isJoined(field)));
            }
            return List.copyOf(lists);
        } catch (SqlTemplateException e) {
            throw new PersistenceException(e);
        }
    }

    /**
     * Returns the link of a connection whose holder is another type than the source of the elements, or {@code null}
     * for a list that holds the rows of the holder.
     */
    private static @Nullable Link link(Connection connection, Class<?> parent, Class<? extends Data> elementSource) {
        String elementKey = connection.elementKey();
        if (elementKey == null) {
            return null;
        }
        var holder = connection.holder();
        String keyName = findPkField(elementSource).orElseThrow().name();
        return new Link(holder, Metamodel.of(holder, "%s.%s".formatted(elementKey, keyName)),
                couplingKey(holder, parent, elementSource) != null);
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
