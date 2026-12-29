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

import static java.util.List.copyOf;
import static st.orm.core.spi.Providers.getORMConverter;
import static st.orm.core.template.impl.RecordReflection.findSealedParent;
import static st.orm.core.template.impl.RecordReflection.findSingleTableSealedParent;
import static st.orm.core.template.impl.RecordReflection.getRecordType;
import static st.orm.core.template.impl.RecordReflection.getRefDataType;
import static st.orm.core.template.impl.RecordReflection.isRecord;
import static st.orm.core.template.impl.RecordReflection.isSealedEntity;
import static st.orm.core.template.impl.RecordReflection.selectedOccurrences;
import static st.orm.core.template.impl.TemplatePreparation.toPathString;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.Element;
import st.orm.FK;
import st.orm.PK;
import st.orm.Ref;
import st.orm.SqlTemplateException;
import st.orm.core.spi.ProjectionSource;
import st.orm.core.template.impl.Elements.From;
import st.orm.core.template.impl.Elements.Table;
import st.orm.core.template.impl.Elements.WrittenTable;
import st.orm.mapping.RecordField;
import st.orm.mapping.RecordType;

/**
 * The tables a query holds: its own table, the tables the foreign keys of that table lead to, and the tables the query
 * names itself, by a join or an alias of their own.
 *
 * <p>A query reads a selected type from the table it holds for that type, which {@link #heldType(Class)} returns. The
 * joins, the grouping and the columns of a statement all depend on it, so the statement has one instance that each of
 * them asks.</p>
 */
final class QueryTables {

    private final @Nullable Class<? extends Data> root;
    private final boolean autoJoin;
    private final Set<Class<? extends Data>> named;
    private final Set<Class<? extends Data>> linked;
    private final Map<Class<? extends Data>, Class<? extends Data>> heldTypes = new ConcurrentHashMap<>();
    private final Map<Class<? extends Data>, Set<String>> selectedPaths = new ConcurrentHashMap<>();

    private QueryTables(@Nullable Class<? extends Data> root, boolean autoJoin, Set<Class<? extends Data>> named,
                        Set<Class<? extends Data>> linked) {
        this.root = root;
        this.autoJoin = autoJoin;
        this.named = named;
        this.linked = linked;
    }

    /**
     * Returns the tables of a query without joins.
     *
     * @param root the query's own table.
     */
    static QueryTables of(Class<? extends Data> root) {
        return new QueryTables(root, true, Set.of(), Set.of());
    }

    /**
     * Returns the tables of a statement.
     *
     * @param elements the elements of the statement, in which the joins are at the place they were written.
     */
    static QueryTables of(List<Element> elements) {
        Class<? extends Data> root = null;
        boolean autoJoin = false;
        Set<Class<? extends Data>> named = new HashSet<>();
        Set<Class<? extends Data>> linked = new HashSet<>();
        for (Element element : elements) {
            switch (element) {
                case From from -> {
                    root = from.source().type();
                    autoJoin = from.autoJoin();
                }
                case WrittenTable(var table, var ignore) -> root = table;
                case Table(var table, var ignore) -> named.add(table);
                case Join join when join.source().type() != null -> {
                    named.add(join.source().type());
                    if (join.type() == LinkJoinType.LINK) {
                        linked.add(join.source().type());
                    }
                }
                default -> {
                }
            }
        }
        return new QueryTables(root, autoJoin, named, linked);
    }

    /**
     * Returns whether the query names a table itself. Such an occurrence carries its own alias, so a type reference to
     * it is already satisfied and deriving a second occurrence would make the type ambiguous.
     */
    boolean isNamed(Class<? extends Data> table) {
        return named.contains(table);
    }

    /**
     * Returns whether the query's own table is a projection of the given type. Both read the same rows, so the type
     * names the query's own table, whichever other rows of it the graph of the projection holds, unless the query joins
     * the type itself.
     */
    boolean isRootSource(Class<? extends Data> type) {
        return root != null && !isNamed(type) && ProjectionSource.find(root).filter(type::equals).isPresent();
    }

    /**
     * Returns the type the query holds for a selected type: the type itself, or the source of a projection the query
     * does not hold. Such a projection is read from the rows of its source, whose components its own are named after,
     * so a path in the projection leads to the same table in the source. A path the source does not reach, because it
     * holds a projection that leaves the table out, has no alias and is reported when the columns are resolved. A
     * projection that maps a component by path is always read from its source, which leads to the tables on that path.
     *
     * <p>The query can hold neither of the two, in which case it cannot select the type.</p>
     *
     * @param selected the selected type.
     */
    Class<? extends Data> heldType(Class<? extends Data> selected) throws SqlTemplateException {
        var source = ProjectionSource.find(selected);
        if (source.isEmpty()) {
            return selected;
        }
        var held = heldTypes.get(selected);
        if (held == null) {
            held = !ProjectionPaths.mapsPaths(selected) && (isNamed(selected) || !pathsTo(selected).isEmpty())
                    ? selected
                    : source.get();
            heldTypes.put(selected, held);
        }
        return held;
    }

    /**
     * Returns whether a type is a subtype whose rows are in the query's own table: the table of a single-table
     * hierarchy, which holds the rows of every subtype and tells them apart by the discriminator. Such a type is read
     * from the query's own table as the hierarchy itself is, and a join onto the same table is another occurrence of
     * it, from which nothing is selected.
     *
     * @param type the type.
     */
    boolean ownTableHolds(Class<? extends Data> type) {
        return findSingleTableSealedParent(type).filter(parent -> parent == root).isPresent();
    }

    /**
     * Returns the sealed entity whose table a query reads the rows of a subtype from, or {@code null} for a type that
     * is no subtype or that the query holds by itself. The query's own table comes first, and then a hierarchy the
     * query joins, unless a join or a foreign key names the subtype.
     *
     * @param type the type.
     */
    @Nullable Class<? extends Data> hierarchyOf(Class<? extends Data> type) throws SqlTemplateException {
        var hierarchy = findSealedParent(type).orElse(null);
        if (hierarchy == null || hierarchy == root) {
            return hierarchy;
        }
        return isNamed(hierarchy) && !isNamed(type) && pathsTo(type).isEmpty() ? hierarchy : null;
    }

    /**
     * Returns the paths at which the query reads a type from the graph of its own table, with the empty path for the
     * table itself, or no path for a type the query reads from the join that names it, or does not hold.
     *
     * <p>A type has one place in a query, whatever else the query names. The query's own table comes first, which a
     * projection is of its source as well. The graph comes next where it holds the type without being asked, which is at
     * a foreign key held as a record. A join that names the type comes after that, and before the graph for the rows a
     * list goes through. A reference is followed last, as a path beyond one joins the table on demand. More than one
     * path leaves the type ambiguous, which alias resolution reports.</p>
     *
     * @param table the type.
     */
    Set<String> selectedPathsTo(Class<? extends Data> table) throws SqlTemplateException {
        var paths = selectedPaths.get(table);
        if (paths == null) {
            paths = Set.copyOf(findSelectedPathsTo(table));
            selectedPaths.put(table, paths);
        }
        return paths;
    }

    private Set<String> findSelectedPathsTo(Class<? extends Data> table) throws SqlTemplateException {
        if (table == root || isRootSource(table)) {
            return Set.of("");
        }
        if (linked.contains(table)) {
            return Set.of();
        }
        var eager = eagerPathsTo(table);
        if (!eager.isEmpty() || isNamed(table)) {
            return eager;
        }
        return pathsTo(table);
    }

    /**
     * Returns the paths at which the graph of the query's own table holds a type without crossing a reference: the
     * occurrences the query joins whether or not an element names them. There are none when the graph is not derived
     * in full.
     */
    private Set<String> eagerPathsTo(Class<? extends Data> table) throws SqlTemplateException {
        Set<String> paths = new HashSet<>();
        if (root != null && autoJoin) {
            selectedOccurrences(root).forEach((path, type) -> {
                if (type == table) {
                    paths.add(path);
                }
            });
        }
        return paths;
    }

    /**
     * Returns the paths at which the graph of the query's own table holds a type, with the empty path for the table
     * itself. References are followed, as a path beyond one joins the table on demand.
     *
     * <p>Every path is returned when a type is reachable at more than one, because the query has not said which one it
     * means. Alias resolution reports the ambiguity, and a derived join that ends up unreferenced is pruned by
     * {@link JoinProcessor}.</p>
     */
    Set<String> pathsTo(Class<? extends Data> table) throws SqlTemplateException {
        if (table == root) {
            return Set.of("");
        }
        Set<String> paths = new HashSet<>();
        if (root != null && !isSealedEntity(root)) {
            // A type already on the path terminates the walk: references may be cyclic, and a table repeated on one
            // path is not aliased per occurrence, so a deeper occurrence would not be addressable anyway.
            Set<Class<? extends Data>> visited = new HashSet<>();
            visited.add(root);
            addPathsTo(getRecordType(root), table, List.of(), visited, paths);
        }
        return paths;
    }

    private static void addPathsTo(RecordType type,
                                   Class<? extends Data> table,
                                   List<RecordField> path,
                                   Set<Class<? extends Data>> visited,
                                   Set<String> paths) throws SqlTemplateException {
        for (var field : type.fields()) {
            var list = new ArrayList<>(path);
            list.add(field);
            var copy = copyOf(list);
            if (field.isAnnotationPresent(FK.class)) {
                Class<? extends Data> target;
                if (Ref.class.isAssignableFrom(field.type())) {
                    target = getRefDataType(field);
                } else if (isRecord(field.type())) {
                    target = getRecordType(field.type()).requireDataType();
                } else {
                    continue;
                }
                if (target.isSealed()) {
                    // A reference to a sealed type names no single table to join, so no path leads to or beyond it.
                    continue;
                }
                if (target == table) {
                    paths.add(toPathString(copy));
                }
                if (visited.add(target)) {
                    addPathsTo(getRecordType(target), table, copy, visited, paths);
                    visited.remove(target);
                }
            } else if (isRecord(field.type())
                    && !field.isAnnotationPresent(PK.class)
                    && getORMConverter(field).isEmpty()) {
                // An inline record stays on the same table, so it extends the path without contributing a join.
                addPathsTo(getRecordType(field.type()), table, copy, visited, paths);
            }
        }
    }
}
