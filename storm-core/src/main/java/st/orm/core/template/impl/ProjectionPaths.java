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

import static java.util.stream.Collectors.joining;
import static st.orm.core.spi.Providers.getORMConverter;
import static st.orm.core.template.impl.RecordReflection.getRecordFields;
import static st.orm.core.template.impl.RecordReflection.getRecordType;
import static st.orm.core.template.impl.RecordReflection.isRecord;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map.Entry;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.Element;
import st.orm.FK;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.Projected;
import st.orm.SqlTemplateException;
import st.orm.core.spi.ProjectionSource;
import st.orm.core.template.impl.Elements.Delete;
import st.orm.core.template.impl.Elements.From;
import st.orm.core.template.impl.Elements.Table;
import st.orm.core.template.impl.Elements.TableSource;
import st.orm.core.template.impl.Elements.TableTarget;
import st.orm.core.template.impl.Elements.Update;
import st.orm.core.template.impl.Elements.UpdateTarget;
import st.orm.core.template.impl.Elements.WrittenTable;
import st.orm.mapping.RecordField;
import st.orm.mapping.RecordType;

/**
 * The projections that map a component by path, with {@link Projected}, and the places of their components in the source.
 *
 * <p>Such a component can be a column of a table that the projection does not hold, but its source leads to. A statement
 * on the projection therefore names the source as its table, whose foreign keys join the tables on the way, and a path
 * that starts at the projection stands for the path from the source:</p>
 *
 * <pre>{@code
 * @ProjectionOf(Pet.class)
 * record PetSummary(@Projected("name") String petName, @Projected("owner.lastName") String ownerLastName) implements Data {}
 *
 * PetSummary_.ownerLastName    stands for    Pet_.owner.lastName
 * }</pre>
 *
 * <p>The projection is still what a query selects and what its columns, its records and its generated paths belong to.
 * Every other type is its own table, and its paths stand for themselves.</p>
 *
 * @since 1.18
 */
final class ProjectionPaths {

    /** Whether a type maps a component by path, itself or in a record it holds. */
    private static final ClassValue<Boolean> MAPS_PATHS = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            return ProjectionSource.find(type).isPresent() && mapsPaths(type, new HashSet<>());
        }
    };

    /** The paths from the source, per projection and path from the projection. */
    private static final ClassValue<ConcurrentMap<String, Metamodel<?, ?>>> SOURCE_PATHS = new ClassValue<>() {
        @Override
        protected ConcurrentMap<String, Metamodel<?, ?>> computeValue(Class<?> type) {
            return new ConcurrentHashMap<>();
        }
    };

    private ProjectionPaths() {
    }

    /**
     * Returns whether a type is a projection that maps a component by path, itself or in a record it holds.
     *
     * @param type any type.
     */
    static boolean mapsPaths(Class<?> type) {
        return MAPS_PATHS.get(type);
    }

    private static boolean mapsPaths(Class<?> type, Set<Class<?>> visited) {
        if (!isRecord(type) || !visited.add(type)) {
            return false;
        }
        for (var field : getRecordFields(type)) {
            if (!ProjectionLists.isList(field)
                    && (ProjectionSource.findPath(field) != null || isPartOfRow(field) && mapsPaths(field.type(), visited))) {
                return true;
            }
        }
        return false;
    }

    /** Returns whether a field holds a record whose components are read with the row. */
    private static boolean isPartOfRow(RecordField field) {
        return isRecord(field.type()) && getORMConverter(field).isEmpty();
    }

    /**
     * Returns the type that stands for the table of a type in a statement: the source of a projection that maps a
     * component by path, and the type itself otherwise.
     *
     * @param type any type.
     */
    static Class<? extends Data> tableOf(Class<? extends Data> type) {
        return mapsPaths(type) ? ProjectionSource.find(type).orElseThrow() : type;
    }

    /**
     * Returns an element that names a table with the type that stands for it. An element that selects a type keeps it, as
     * the type decides which columns are read.
     *
     * @param element any element.
     */
    static Element atSource(Element element) {
        return switch (element) {
            case From(TableSource(var table), var alias, var autoJoin) when mapsPaths(table) ->
                    new From(new TableSource(tableOf(table)), alias, autoJoin);
            case Table(var table, var alias) when mapsPaths(table) -> new Table(tableOf(table), alias);
            case WrittenTable(var table, var alias) when mapsPaths(table) -> new WrittenTable(tableOf(table), alias);
            case Update(var table, var alias) when mapsPaths(table) -> new Update(tableOf(table), alias);
            case UpdateTarget(var table) when mapsPaths(table) -> new UpdateTarget(tableOf(table));
            case Delete(var table, var alias) when mapsPaths(table) -> new Delete(tableOf(table), alias);
            case Join join -> atSource(join);
            default -> element;
        };
    }

    /**
     * Returns a join that names the types that stand for its tables.
     *
     * @param join the join.
     */
    static Join atSource(Join join) {
        var source = join.source() instanceof TableSource(var table) && mapsPaths(table)
                ? new TableSource(tableOf(table))
                : join.source();
        var target = join.target() instanceof TableTarget(var table, var sourceKey, var targetKey, var condition)
                && mapsPaths(table)
                ? new TableTarget(tableOf(table), sourceKey, targetKey, condition)
                : join.target();
        return source == join.source() && target == join.target()
                ? join
                : new Join(source, join.sourceAlias(), target, join.targetAlias(), join.type(), join.autoJoin(),
                        join.subtype());
    }

    /**
     * Validates that a query which names a projection that maps a component by path, by a join or by a table with an
     * alias, does not hold the source of that projection already. Such a projection is read from the rows of its source,
     * and a type has one place in a query: the query's own table, or the table that a foreign key of it leads to. A path
     * of the projection names that place, so nothing can be read from the rows the query adds by naming the projection.
     *
     * @param named the type the query names.
     * @param from the type the query selects from.
     * @param autoJoin whether the query joins the tables that its own table refers to.
     * @return an empty string if the query can read the type from where it names it, otherwise an error message.
     * @throws SqlTemplateException if a converter cannot be resolved.
     */
    static String validateNamed(Class<? extends Data> named, Class<? extends Data> from, boolean autoJoin)
            throws SqlTemplateException {
        if (!mapsPaths(named)) {
            return "";
        }
        var source = tableOf(named);
        var table = tableOf(from);
        var paths = RecordReflection.selectedOccurrences(table).entrySet().stream()
                .filter(occurrence -> occurrence.getValue() == source && (autoJoin || occurrence.getKey().isEmpty()))
                .map(Entry::getKey)
                .toList();
        if (paths.isEmpty()) {
            return "";
        }
        String place = paths.contains("")
                ? "which the query selects from"
                : "which %s holds at %s".formatted(table.getSimpleName(),
                        paths.stream().map("'%s'"::formatted).collect(joining(", ")));
        return "Cannot join %1$s: it maps a component by path and is read from the rows of %2$s, %3$s. A path of %1$s names those rows, and not the rows of the join. Leave the join out, or join %2$s to add other rows of it."
                .formatted(named.getSimpleName(), source.getSimpleName(), place);
    }

    /**
     * Returns the path from the source for a path from a projection that maps a component by path, and any other path as
     * it is.
     *
     * @param metamodel a path of a query, without function calls around it.
     */
    static Metamodel<?, ?> atSource(Metamodel<?, ?> metamodel) {
        var root = metamodel.root();
        return mapsPaths(root)
                ? SOURCE_PATHS.get(root).computeIfAbsent(metamodel.fieldPath(),
                        path -> Metamodel.of(tableOf(root), sourcePath(root, path)))
                : metamodel;
    }

    /**
     * Returns the names a path from a type passes in the source of that type. A component that is mapped by path adds the
     * names of that path, and any other one its own.
     *
     * @param type the type the path starts at.
     * @param path the path, empty for the type itself.
     */
    static String sourcePath(Class<?> type, String path) {
        var names = new ArrayList<String>();
        Class<?> current = type;
        for (String name : path.split("\\.")) {
            var field = findField(current, name);
            String mapped = field == null ? null : ProjectionSource.findPath(field);
            names.add(mapped == null ? name : mapped);
            current = field == null ? Void.class : ProjectionSource.referredType(field);
        }
        return String.join(".", names);
    }

    private static @Nullable RecordField findField(Class<?> type, String name) {
        return isRecord(type)
                ? getRecordFields(type).stream().filter(field -> field.name().equals(name)).findFirst().orElse(null)
                : null;
    }

    /**
     * Validates that a path that {@link Projected} names leads to a component.
     *
     * @param component the component that has the annotation, for the message.
     * @param start the type the path starts at.
     * @param path the path.
     * @return an empty string if the path leads to a component that a statement can read, otherwise an error message.
     * @throws SqlTemplateException if a converter cannot be resolved.
     */
    static String validatePath(String component, Class<?> start, String path) throws SqlTemplateException {
        String follows = "%s follows the path '%s' from %s, but ".formatted(component, path, start.getSimpleName());
        Class<?> current = start;
        RecordField previous = null;
        for (String name : path.split("\\.", -1)) {
            if (current.isSealed()) {
                return follows + "%s is a sealed type, whose components differ per row. End the path at the foreign key to it."
                        .formatted(current.getSimpleName());
            }
            if (previous != null && (!isRecord(current)
                    || !previous.isAnnotationPresent(FK.class) && getORMConverter(previous).isPresent())) {
                return follows + "'%s' is one column, which has no components.".formatted(previous.name());
            }
            var field = findField(current, name);
            if (field == null) {
                return follows + "%s has no component '%s'.".formatted(current.getSimpleName(), name);
            }
            if (ProjectionLists.isList(field)) {
                return follows + "'%s' is a list of %s, which holds rows of another table."
                        .formatted(name, current.getSimpleName());
            }
            if (ProjectionSource.findPath(field) != null) {
                return follows + "%s maps '%s' by path itself. Refer to %s in place of %1$s."
                        .formatted(current.getSimpleName(), name, ProjectionSource.sourceOf(current).getSimpleName());
            }
            previous = field;
            current = ProjectionSource.referredType(field);
        }
        return "";
    }

    /**
     * Returns the component of a type that holds a projection which maps a component by path. The components of its inline
     * records are among those of the type.
     *
     * @param type any record type.
     * @return the component, or {@code null} for a type that holds none.
     * @throws SqlTemplateException if a converter cannot be resolved.
     */
    static @Nullable RecordField findHeldProjection(Class<?> type) throws SqlTemplateException {
        for (var field : getRecordFields(type)) {
            if (!isPartOfRow(field)) {
                continue;
            }
            if (mapsPaths(field.type())) {
                return field;
            }
            var held = field.isAnnotationPresent(FK.class) ? null : findHeldProjection(field.type());
            if (held != null) {
                return held;
            }
        }
        return null;
    }

    /**
     * Refuses a path that passes a reference to a projection and names a component which that projection maps by path. The
     * type that holds the reference leads to the table of the projection, and not to the ones its components are read
     * from.
     *
     * @param type the type the path starts at, which maps no component by path itself.
     * @param path the path.
     * @throws PersistenceException if the path names such a component.
     */
    static void requireReachable(Class<?> type, String path) {
        Class<?> current = type;
        for (String name : path.split("\\.")) {
            var field = findField(current, name);
            if (field == null) {
                return;
            }
            if (ProjectionSource.findPath(field) != null) {
                throw new PersistenceException("Cannot resolve '%1$s' on %2$s: %3$s maps '%4$s' by path, so only a query on %3$s or its source %5$s reads it. Refer to %5$s in place of %3$s."
                        .formatted(path, type.getSimpleName(), current.getSimpleName(), name,
                                ProjectionSource.sourceOf(current).getSimpleName()));
            }
            current = ProjectionSource.referredType(field);
        }
    }

    /**
     * Returns the foreign key whose column a component reads that names the primary key of the row it refers to, such as
     * {@code @Projected("owner.id")}. The row that has the foreign key holds the value, so no other table is read for it.
     *
     * @param field a component of any record type.
     * @return the foreign key, or {@code null} for a component that reads a column of the row its path leads to.
     * @throws SqlTemplateException if the path cannot be resolved.
     */
    static @Nullable RecordField findKeyReference(RecordField field) throws SqlTemplateException {
        String path = ProjectionSource.findPath(field);
        if (path == null) {
            return null;
        }
        var source = ProjectionSource.find(field.declaringType()).orElseThrow();
        String column = MetamodelFactory.canonical(Metamodel.of(source, path)).fieldPath();
        return column.equals(path) ? null : RecordReflection.getRecordField(source, column);
    }

    /**
     * Returns whether a component reads its column from another table than the one of the source: its path passes a
     * foreign key, and does not end at the key which that foreign key holds.
     *
     * @param field a component of any record type.
     */
    static boolean readsOtherTable(RecordField field) {
        String path = ProjectionSource.findPath(field);
        return path != null && !MetamodelFactory.canonical(
                Metamodel.of(ProjectionSource.find(field.declaringType()).orElseThrow(), path)).path().isEmpty();
    }

    /**
     * Adds the paths of the tables a select of a record type reads besides the one of the type itself: those of the
     * foreign keys it holds as records, and those of the components it maps by path. The paths start at the table the
     * record is selected from, which is the source of a projection.
     *
     * @param type the record type.
     * @param prefix the path the record is selected at, empty for the query's own table or an explicitly joined one.
     * @param paths the paths to add to.
     * @throws SqlTemplateException if a converter cannot be resolved.
     */
    static void addTablePaths(RecordType type, String prefix, Set<String> paths) throws SqlTemplateException {
        for (var field : type.fields()) {
            if (ProjectionLists.isList(field)) {
                continue;
            }
            String path = ProjectionSource.findPath(field);
            if (path != null) {
                var source = ProjectionSource.find(type.type()).orElseThrow();
                String tablePath = MetamodelFactory.canonical(Metamodel.of(source, path)).path();
                if (!tablePath.isEmpty()) {
                    paths.add(join(prefix, tablePath));
                }
            }
            if (!isRecord(field.type())) {
                continue;
            }
            String fieldPath = join(prefix, path == null ? field.name() : path);
            if (field.isAnnotationPresent(FK.class)) {
                paths.add(fieldPath);
                addTablePaths(getRecordType(field.type()), fieldPath, paths);
            } else if (!field.isAnnotationPresent(PK.class) && getORMConverter(field).isEmpty()) {
                addTablePaths(getRecordType(field.type()), fieldPath, paths);
            }
        }
    }

    private static String join(String prefix, String path) {
        return prefix.isEmpty() ? path : prefix + "." + path;
    }

    /**
     * Returns the paths of the tables a select of a projection reads, from its source, without the one of the source
     * itself.
     *
     * @param type a projection that maps a component by path.
     * @throws SqlTemplateException if a converter cannot be resolved.
     */
    static Set<String> tablePaths(Class<? extends Data> type) throws SqlTemplateException {
        var paths = new LinkedHashSet<String>();
        addTablePaths(getRecordType(type), "", paths);
        return paths;
    }
}
