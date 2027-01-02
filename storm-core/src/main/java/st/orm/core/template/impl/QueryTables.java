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
import static java.util.Objects.requireNonNull;
import static st.orm.core.spi.Providers.getORMConverter;
import static st.orm.core.template.impl.Elements.Clause.GROUP_BY;
import static st.orm.core.template.impl.RecordReflection.findRecordFields;
import static st.orm.core.template.impl.RecordReflection.findSealedParent;
import static st.orm.core.template.impl.RecordReflection.findSingleTableSealedParent;
import static st.orm.core.template.impl.RecordReflection.getForeignKeys;
import static st.orm.core.template.impl.RecordReflection.getRecordType;
import static st.orm.core.template.impl.RecordReflection.getRefDataType;
import static st.orm.core.template.impl.RecordReflection.getSealedFields;
import static st.orm.core.template.impl.RecordReflection.isRecord;
import static st.orm.core.template.impl.RecordReflection.isSealedEntity;
import static st.orm.core.template.impl.RecordReflection.selectedOccurrences;
import static st.orm.core.template.impl.TemplatePreparation.namedPathsFrom;
import static st.orm.core.template.impl.TemplatePreparation.toPathString;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.DefaultJoinType;
import st.orm.Element;
import st.orm.FK;
import st.orm.JoinType;
import st.orm.PK;
import st.orm.Ref;
import st.orm.SqlTemplateException;
import st.orm.UK;
import st.orm.core.spi.ProjectionSource;
import st.orm.core.template.SqlTemplate;
import st.orm.core.template.impl.Elements.Columns;
import st.orm.core.template.impl.Elements.Distinct;
import st.orm.core.template.impl.Elements.From;
import st.orm.core.template.impl.Elements.Table;
import st.orm.core.template.impl.Elements.TableTarget;
import st.orm.core.template.impl.Elements.WrittenTable;
import st.orm.core.template.impl.JoinKeys.TableNames;
import st.orm.core.template.impl.RecordReflection.SealedField;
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
    private final Map<Class<? extends Data>, List<Join>> joins;
    private final Set<Class<? extends Data>> joinedToEveryRow;
    private final boolean mergesRows;
    private final @Nullable SqlTemplate template;
    private final Map<Class<? extends Data>, Class<? extends Data>> heldTypes = new ConcurrentHashMap<>();
    private final Map<Class<? extends Data>, Set<String>> selectedPaths = new ConcurrentHashMap<>();
    private final Map<Class<? extends Data>, Set<String>> namedPaths = new HashMap<>();

    private QueryTables(@Nullable Class<? extends Data> root, boolean autoJoin, Set<Class<? extends Data>> named,
                        Set<Class<? extends Data>> linked, Map<Class<? extends Data>, List<Join>> joins,
                        Set<Class<? extends Data>> joinedToEveryRow, boolean mergesRows,
                        @Nullable SqlTemplate template) {
        this.root = root;
        this.autoJoin = autoJoin;
        this.named = named;
        this.linked = linked;
        this.joins = joins;
        this.joinedToEveryRow = joinedToEveryRow;
        this.mergesRows = mergesRows;
        this.template = template;
    }

    /**
     * Returns the tables of a query without joins.
     *
     * @param root the query's own table.
     */
    static QueryTables of(Class<? extends Data> root) {
        return new QueryTables(root, true, Set.of(), Set.of(), Map.of(), Set.of(), false, null);
    }

    /**
     * Returns the tables of a statement.
     *
     * @param elements the elements of the statement, in which the joins are at the place they were written.
     * @param template the template of the statement, which names the tables and the foreign keys a join can match.
     */
    static QueryTables of(List<Element> elements, SqlTemplate template) throws SqlTemplateException {
        Class<? extends Data> root = null;
        boolean autoJoin = false;
        Set<Class<? extends Data>> named = new HashSet<>();
        Set<Class<? extends Data>> linked = new HashSet<>();
        Map<Class<? extends Data>, List<Join>> joins = new LinkedHashMap<>();
        // Only a left join keeps every row of the query's own table for the joins after it.
        Set<Class<? extends Data>> joinedToEveryRow = new HashSet<>();
        boolean everyRow = true;
        // A distinct or a grouped statement makes one row of the rows that have the same values.
        boolean mergesRows = false;
        for (Element element : elements) {
            if (element instanceof Join join) {
                if (everyRow && join.source().type() != null) {
                    joinedToEveryRow.add(join.source().type());
                }
                everyRow &= join.type() == DefaultJoinType.LEFT;
            }
            switch (element) {
                case From from -> {
                    root = from.source().type();
                    autoJoin = from.autoJoin();
                }
                case WrittenTable(var table, var ignore) -> root = table;
                case Table(var table, var ignore) -> named.add(table);
                case Distinct ignore -> mergesRows = true;
                case Columns columns when columns.clause() == GROUP_BY -> mergesRows = true;
                case Join join when join.source().type() != null -> {
                    named.add(join.source().type());
                    joins.computeIfAbsent(join.source().type(), ignore -> new ArrayList<>()).add(join);
                    if (join.type() == LinkJoinType.LINK) {
                        linked.add(join.source().type());
                    }
                }
                default -> {
                }
            }
        }
        var queryTables = new QueryTables(root, autoJoin, named, linked, joins, joinedToEveryRow, mergesRows, template);
        // The paths are read here, as a statement in the cache keeps its tables, and the elements hold the values of a call.
        for (var table : joins.keySet()) {
            queryTables.namedPaths.put(table, namedPathsFrom(table, elements, queryTables));
        }
        queryTables.nameMatchedRows();
        return queryTables;
    }

    /**
     * Adds the paths that a joined table names by reading the row of an earlier one to those of that table: a path
     * {@code Visit_.pet.owner.lastName} names {@code Pet_.owner.lastName} where the visits are joined on the pet. The
     * last join comes first, as the row it matches can be that of a table which reads the row of another one in turn.
     */
    private void nameMatchedRows() throws SqlTemplateException {
        for (var table : List.copyOf(joins.keySet()).reversed()) {
            var join = joinOf(table);
            if (join == null || namedPaths(table).isEmpty()) {
                continue;
            }
            var matched = matchedRow(table, join);
            if (matched != null && !matched.ownTable() && readsMatchedRow(table, join, matched)) {
                requireNonNull(namedPaths.get(matched.table())).addAll(pathsBeyond(matched, namedPaths(table)));
            }
        }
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
     * Where the query holds a table: at a path from its own table, or at a path from a table that a join names.
     *
     * @param joined the table the path starts from, or {@code null} for the query's own table.
     * @param path the path to the table, which is empty for the table it starts from.
     */
    record Place(@Nullable Class<? extends Data> joined, String path) {

        /** Returns the place at a path from this one. */
        Place at(String relative) {
            return new Place(joined, path.isEmpty() || relative.isEmpty() ? path + relative : path + "." + relative);
        }

        /**
         * Returns whether one row at this place has one row at the other place. Every foreign key leads to one row, so
         * that holds for each place the path of this one leads to.
         */
        boolean determines(Place other) {
            return joined == other.joined
                    && (path.isEmpty() || other.path.equals(path) || other.path.startsWith(path + "."));
        }
    }

    /**
     * Returns the query's own table, or {@code null} for a statement without one.
     */
    @Nullable Class<? extends Data> root() {
        return root;
    }

    /**
     * Returns where the query holds the table at a path from a type: see {@link #selectedPathsTo(Class)}. A type that
     * the query does not hold at one path from its own table is at the join that names it, or at the one path by which
     * a joined table leads to it.
     *
     * @param start the type the path starts from.
     * @param path the path to the table, which is empty for the type itself.
     */
    Place placeOf(Class<? extends Data> start, String path) throws SqlTemplateException {
        var hierarchy = hierarchyOf(start);
        var table = hierarchy == null ? start : hierarchy;
        var paths = selectedPathsTo(table);
        if (paths.size() == 1) {
            return new Place(null, paths.iterator().next()).at(path);
        }
        if (paths.isEmpty() && !isNamed(table)) {
            // Two joined tables lead to one row where the one reads the row of the other.
            var places = new HashSet<Place>();
            for (var joined : joins.keySet()) {
                for (var occurrence : selectedOccurrences(joined).entrySet()) {
                    if (occurrence.getValue() == table) {
                        places.add(occurrenceAt(new Place(joined, occurrence.getKey())));
                    }
                }
            }
            if (places.size() == 1) {
                return places.iterator().next().at(path);
            }
        }
        return new Place(table, "").at(path);
    }

    /**
     * Returns the occurrence a selected type reads at a place: the place itself, or the place of the row that a join
     * matched, for a path through the foreign key by which the joined table refers to it, where such a path reads that
     * row and the tables its paths reach. The matched row can be that of another joined table, whose own foreign key
     * can lead to the row that its join matched in turn.
     *
     * @throws SqlTemplateException if the keys of a join cannot be resolved.
     */
    Place occurrenceAt(Place place) throws SqlTemplateException {
        var matched = matchedPlace(place);
        return matched == null ? place : occurrenceAt(matched);
    }

    /**
     * Returns the place of the table that holds the column of a foreign key, with the key as its path. The foreign key
     * by which a joined table refers to the row that its join matched is a column of the joined table, which a row
     * without a match does not have. Every path beyond it starts at the matched row.
     *
     * @param foreignKey the place of the foreign key.
     * @throws SqlTemplateException if the keys of a join cannot be resolved.
     */
    Place columnAt(Place foreignKey) throws SqlTemplateException {
        var matched = matchedPlace(foreignKey);
        return matched == null || matched.path().isEmpty() ? foreignKey : columnAt(matched);
    }

    /**
     * Returns the place from the row that a join matched for a path through the key it matches, or {@code null} for any
     * other path.
     */
    private @Nullable Place matchedPlace(Place place) throws SqlTemplateException {
        var join = place.joined() == null ? null : joinOf(place.joined());
        var matched = join == null ? null : matchedRow(place.joined(), join);
        if (matched == null || !(place.path() + ".").startsWith(matched.key().name() + ".")
                || !readsMatchedRow(place.joined(), join, matched)) {
            return null;
        }
        String rest = place.path().substring(Math.min(matched.key().name().length() + 1, place.path().length()));
        return reaches(matched.table(), matched.referenced(), rest)
                ? new Place(matched.ownTable() ? null : matched.table(), rest)
                : null;
    }

    /**
     * Returns the paths from a matched row that the paths from the table joined to it lead to through the key the join
     * matches, without those that only the type of the key reaches.
     *
     * @param matched the matched row.
     * @param paths the paths from the joined table.
     */
    Set<String> pathsBeyond(MatchedRow matched, Set<String> paths) throws SqlTemplateException {
        String prefix = matched.key().name() + ".";
        var beyond = new HashSet<String>();
        for (String path : paths) {
            if (path.startsWith(prefix) && reaches(matched.table(), matched.referenced(), path.substring(prefix.length()))) {
                beyond.add(path.substring(prefix.length()));
            }
        }
        return beyond;
    }

    /**
     * Returns whether a type reaches the table that a path from another type of the same table leads to. Both types read
     * the same row, so they do where each foreign key on the path is the same column of both, and leads to the same type.
     * Two types can give one name to different columns, such as the home team and the away team of a game, and then the
     * path leads to another row.
     *
     * @param table the type by which the query holds the table.
     * @param type the type the path starts from, which maps the same table.
     * @param path the path to the table, which is empty for the table itself.
     */
    boolean reaches(Class<? extends Data> table, Class<? extends Data> type, String path) throws SqlTemplateException {
        Class<?> own = table;
        Class<?> other = type;
        if (path.isEmpty() || own == other) {
            return true;
        }
        for (String name : path.split("\\.")) {
            var ownField = findField(own, name);
            var otherField = findField(other, name);
            if (ownField == null || otherField == null || !hasSameColumns(ownField, otherField)) {
                return false;
            }
            own = referencedType(ownField);
            other = referencedType(otherField);
            if (own == other) {
                return true;
            }
        }
        return false;
    }

    private static @Nullable RecordField findField(Class<?> type, String name) {
        return !isRecord(type) ? null : getRecordType(type).fields().stream()
                .filter(field -> field.name().equals(name))
                .findFirst()
                .orElse(null);
    }

    private static Class<?> referencedType(RecordField field) throws SqlTemplateException {
        return Ref.class.isAssignableFrom(field.type()) ? getRefDataType(field) : field.type();
    }

    /**
     * Returns whether two fields of one table read the same columns: both are foreign keys with the same column names,
     * or both are records whose own fields have the columns.
     */
    private boolean hasSameColumns(RecordField first, RecordField second) throws SqlTemplateException {
        boolean foreignKey = first.isAnnotationPresent(FK.class);
        return foreignKey == second.isAnnotationPresent(FK.class)
                && (!foreignKey || foreignKeyColumns(first).equals(foreignKeyColumns(second)));
    }

    private List<String> foreignKeyColumns(RecordField field) throws SqlTemplateException {
        var template = requireNonNull(this.template);
        return getForeignKeys(field, template.foreignKeyResolver(), template.columnNameResolver()).stream()
                .map(ColumnName::name)
                .toList();
    }

    /**
     * A join that matches a foreign key with the key of the table it refers to.
     *
     * @param type the type of the join.
     * @param conditional whether the join has a condition next to the key.
     * @param key the place of the foreign key.
     * @param table the place of the table the key refers to.
     * @param holder the place of the table that holds the key.
     * @param unique whether no two rows of the holder have the same key.
     * @param holderJoined whether the join joins the holder of the key, and not the table the key refers to.
     */
    record KeyJoin(JoinType type, boolean conditional, Place key, Place table, Place holder, boolean unique, boolean holderJoined) {

        /** Returns the place of the table that is joined. */
        Place joined() {
            return holderJoined ? holder : table;
        }

        /** Returns the place of the table it is joined on. */
        Place on() {
            return holderJoined ? table : holder;
        }
    }

    /**
     * Returns the joins of the query that match a foreign key with the key of the table it refers to. A join on a
     * condition of its own is not among them, nor is a join that matches a key of each table with the other, nor a join
     * of a table that the query holds elsewhere too, as a path to that table does not lead to the joined rows.
     *
     * @throws SqlTemplateException if the keys of a join cannot be resolved.
     */
    List<KeyJoin> keyJoins() throws SqlTemplateException {
        var keyJoins = new ArrayList<KeyJoin>();
        for (var table : joins.keySet()) {
            var join = joinOf(table);
            if (join == null || !(join.type() instanceof DefaultJoinType) || !(join.target() instanceof TableTarget target)) {
                continue;
            }
            var keys = JoinKeys.keysOf(table, target, tableNames());
            var joined = placeOf(table, "");
            if (keys == null || (keys.sourceKey() != null && keys.targetKey() != null) || joined.joined() != table) {
                continue;
            }
            boolean holderJoined = keys.sourceKey() != null;
            var key = requireNonNull(holderJoined ? keys.sourceKey() : keys.targetKey());
            var on = placeOf(target.table(), "");
            var holder = holderJoined ? joined : on;
            var path = pathOf(holderJoined ? table : target.table(), key);
            if (path != null) {
                keyJoins.add(new KeyJoin(join.type(), target.condition() != null, holder.at(path), holderJoined ? on : joined,
                        holder, isUnique(key), holderJoined));
            }
        }
        return keyJoins;
    }

    /**
     * Returns the table of the first inner join that repeats rows, one per related row: the joined table holds the
     * foreign key, which more than one of its rows can have. There is none when each join adds at most one row.
     *
     * @throws SqlTemplateException if the keys of a join cannot be resolved.
     */
    @Nullable Class<? extends Data> repeatingJoin() throws SqlTemplateException {
        for (var table : joins.entrySet()) {
            for (var join : table.getValue()) {
                if (join.type() != DefaultJoinType.INNER || !(join.target() instanceof TableTarget target)) {
                    continue;
                }
                var keys = JoinKeys.keysOf(table.getKey(), target, tableNames());
                if (keys != null && keys.sourceKey() != null && !isUnique(keys.sourceKey())) {
                    return table.getKey();
                }
            }
        }
        return null;
    }

    /**
     * Returns whether no two rows of a table have the same value in a field that is not null.
     */
    static boolean isUnique(RecordField field) {
        return field.isAnnotationPresent(PK.class) || field.isAnnotationPresent(UK.class);
    }

    /**
     * Returns the one join that names a table, or {@code null} when none does or more than one.
     */
    private @Nullable Join joinOf(Class<? extends Data> table) {
        var named = joins.getOrDefault(table, List.of());
        return named.size() == 1 ? named.getFirst() : null;
    }

    /**
     * The row that a join matches by a foreign key of the joined table: a row of the query's own table, or of a table
     * that an earlier join names.
     *
     * @param key the foreign key, which the joined table declares itself.
     * @param table the type by which the query holds the table that the key refers to.
     * @param ownTable whether that is the query's own table.
     */
    record MatchedRow(RecordField key, Class<? extends Data> table, boolean ownTable) {

        /**
         * Returns the type the key refers to: the type by which the query holds the table, or another type that maps the
         * same table and reads the same row.
         */
        Class<? extends Data> referenced() throws SqlTemplateException {
            return requireNonNull(JoinKeys.referenced(key));
        }
    }

    /**
     * Returns the row that a join matches by a foreign key of the joined table. It is a key to the type by which the
     * query holds the other table, or to another type that maps the same table, such as the entity where the query reads
     * a projection. The columns of the other type are those of the same row. Only a key that the joined table declares
     * itself counts: a key of an inline record is reached by a longer path.
     *
     * @param table the joined table.
     * @param join the explicit join.
     * @return the row, or {@code null} when the join matches the tables otherwise.
     * @throws SqlTemplateException if the keys of the join cannot be resolved.
     */
    @Nullable MatchedRow matchedRow(Class<? extends Data> table, Join join) throws SqlTemplateException {
        if (!(join.target() instanceof TableTarget target)) {
            return null;
        }
        var matched = target.table();
        if (matched != root && !isJoinedBefore(matched, table)) {
            return null;
        }
        var keys = JoinKeys.keysOf(table, target, tableNames());
        var key = keys == null || keys.targetKey() != null ? null : keys.sourceKey();
        return key != null && key.name().equals(pathOf(table, key)) && refersToRow(key, matched)
                ? new MatchedRow(key, matched, matched == root)
                : null;
    }

    /**
     * Returns whether a type names the rows of one join, which comes before the one join of another table. A type that
     * the query reads at a path from its own table names the row at that path.
     */
    private boolean isJoinedBefore(Class<? extends Data> type, Class<? extends Data> table) throws SqlTemplateException {
        if (type == table || joinOf(type) == null || joinOf(table) == null) {
            return false;
        }
        for (var joined : joins.keySet()) {
            if (joined == type) {
                return placeOf(type, "").equals(new Place(type, ""));
            }
            if (joined == table) {
                return false;
            }
        }
        return false;
    }

    /**
     * Returns the table whose row the condition of a join can name: the table that the join states to join on, or the
     * query's own table where it states none.
     *
     * @param table the joined table.
     */
    @Nullable Class<? extends Data> joinedOn(Class<? extends Data> table) {
        var join = joinOf(table);
        return join != null && join.target() instanceof TableTarget target ? target.table() : root;
    }

    /**
     * Returns the paths from a joined table that the statement names, each up to the table that holds the column. The
     * paths that a selected record reads are among them only if the record has no key, as its key tells whether there is
     * a joined row. Those in the condition of the join itself are not, as it reads the rows that the join matches.
     *
     * @param table the joined table.
     */
    Set<String> namedPaths(Class<? extends Data> table) {
        return namedPaths.getOrDefault(table, Set.of());
    }

    /**
     * Returns whether the paths through the key that a join matches read the matched row, so that its table is not
     * joined again. They do if each row of the query has the two rows that the join matches, or none of them.
     *
     * <ul>
     *   <li>An inner join has no row without a match.</li>
     *   <li>A right join keeps the joined rows without a match. Their key refers to no row of the query's own table,
     *       unless the join has a condition next to the key, or comes after a join that leaves out rows of that table:
     *       then it can refer to a row that the query does not have. So can a key to another joined table, of which the
     *       query only has the rows that its join matched.</li>
     *   <li>A left join keeps the rows of the other table without a match. A path through the joined table has no value
     *       there, where the other table has one. A joined record that is selected is absent there, which its own key
     *       tells, so it can be read from the query's own table if nothing else names such a path. A distinct or a
     *       grouped statement compares the columns of that record, also where it is absent, so they have to be without a
     *       value there. A statement can be distinct or grouped by text of its own as well, so the record is not read
     *       from another joined table in any statement.</li>
     * </ul>
     *
     * @param table the joined table.
     * @param join the explicit join.
     * @param matched the row that the join matches.
     */
    boolean readsMatchedRow(Class<? extends Data> table, Join join, MatchedRow matched) {
        if (join.type() == DefaultJoinType.LEFT) {
            return matched.ownTable() && !mergesRows
                    && namedPaths(table).stream().noneMatch(path -> (path + ".").startsWith(matched.key().name() + "."));
        }
        if (join.type() == DefaultJoinType.RIGHT) {
            return matched.ownTable() && joinedToEveryRow.contains(table)
                    && ((TableTarget) join.target()).condition() == null;     // A key is only matched on a table.
        }
        return !join.type().isOuter();
    }

    private TableNames tableNames() {
        return TableNames.of(requireNonNull(template));
    }

    /**
     * Returns whether a foreign key that a join matches with a table refers to the row of that table: to its type, or to
     * another type that maps the table. The types of a sealed hierarchy are left out, as their rows span more than that
     * table.
     */
    private static boolean refersToRow(RecordField key, Class<? extends Data> table) throws SqlTemplateException {
        if (!findRecordFields(List.of(key), table).isEmpty()) {
            return true;
        }
        return isPlainTable(requireNonNull(JoinKeys.referenced(key))) && isPlainTable(table);
    }

    private static boolean isPlainTable(Class<? extends Data> type) {
        return !isSealedEntity(type) && findSealedParent(type).isEmpty();
    }

    /**
     * Returns the path to a foreign key that a type declares, in an inline record included, or {@code null} when the
     * type has the inline record more than once.
     */
    private static @Nullable String pathOf(Class<?> type, RecordField key) {
        var paths = new ArrayList<String>();
        collectPathsOf(type, key, "", paths);
        return paths.size() == 1 ? paths.getFirst() : null;
    }

    private static void collectPathsOf(Class<?> type, RecordField key, String prefix, List<String> paths) {
        var fields = isSealedEntity(type)
                ? getSealedFields(type).stream().map(SealedField::field).toList()
                : getRecordType(type).fields();
        for (var field : fields) {
            if (field.equals(key)) {
                paths.add(prefix + field.name());
            } else if (!field.isAnnotationPresent(FK.class) && isRecord(field.type()) && getORMConverter(field).isEmpty()) {
                collectPathsOf(field.type(), key, prefix + field.name() + ".", paths);
            }
        }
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
                    // A sealed type is named by its path, and is not looked up by type beyond a key that refers to it.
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
