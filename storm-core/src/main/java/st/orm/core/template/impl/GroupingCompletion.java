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
import static st.orm.DefaultJoinType.INNER;
import static st.orm.DefaultJoinType.LEFT;
import static st.orm.DefaultJoinType.RIGHT;
import static st.orm.core.template.impl.QueryTables.isUnique;
import static st.orm.core.template.impl.RecordReflection.findPkField;
import static st.orm.core.template.impl.RecordReflection.getRecordField;
import static st.orm.core.template.impl.RecordReflection.getSealedFields;
import static st.orm.core.template.impl.RecordReflection.selectedOccurrences;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.Metamodel;
import st.orm.SqlFunction;
import st.orm.SqlTemplateException;
import st.orm.core.template.impl.QueryTables.KeyJoin;
import st.orm.core.template.impl.QueryTables.Place;
import st.orm.mapping.RecordField;

/**
 * Completes a grouping with the keys of the tables that it determines and the select list carries.
 *
 * <p>A grouping states what one row stands for. Expressing that in SQL takes more columns than the caller wrote, because
 * functional dependency is resolved syntactically and per table: grouping an owner's key determines that owner's city,
 * since a foreign key is to-one, but no engine carries the dependency across the join. So every table of the select
 * list that the grouping determines contributes its key too.</p>
 *
 * <p>The same holds for a single column of such a table, in the select list or in what the statement computes for a
 * group. Its table is not in the select list, so the column itself is added.</p>
 *
 * <p>Adding a key or a column cannot change what the statement returns. It is reached from a grouped table by to-one
 * edges alone, so it holds one value per group and splits nothing: it is the same grouping, spelled so an engine accepts
 * it. What the grouping does not determine is never added, as that would split the groups.</p>
 *
 * <p>The edges are the foreign keys of the model, and the joins that match one. Paths are compared by the place in the
 * query they lead to, so the outcome depends neither on the order of the grouped paths nor on the table that each of
 * them starts from.</p>
 *
 * @since 1.18
 */
final class GroupingCompletion {

    private final List<Class<? extends Data>> selected;
    private final QueryTables queryTables;
    private final List<KeyJoin> joins;

    /** The joins that match in every row of the query. */
    private final Set<KeyJoin> innerJoins;

    /** The identities the caller groups by, as a message names them. */
    private final Set<String> written = new LinkedHashSet<>();

    /** The places of the identities the caller groups by. */
    private final Set<Place> grouped = new LinkedHashSet<>();

    /** The occurrences whose own key is in the grouping. */
    private final Set<Place> named = new HashSet<>();

    /** The occurrences whose own key the caller groups by, which is not so for a key that is added. */
    private final Set<Place> keyed = new HashSet<>();

    /** The columns and function calls in the grouping. */
    private final Set<Value> values = new HashSet<>();

    /**
     * @param selected the types of the select list, in order.
     * @param queryTables the tables the query holds.
     */
    GroupingCompletion(List<Class<? extends Data>> selected, QueryTables queryTables) throws SqlTemplateException {
        this.selected = selected;
        this.queryTables = queryTables;
        this.joins = queryTables.keyJoins();
        this.innerJoins = findInnerJoins();
    }

    /**
     * Returns the joins that match in every row of the query: the inner joins, and the outer joins that leave no row
     * without a match. Each row of the query has the first record it selects, whose join is an inner join for that
     * reason, and so is a right join of another table that has no condition next to its key. A row that an inner join
     * matches has the table it is joined on.
     */
    private Set<KeyJoin> findInnerJoins() throws SqlTemplateException {
        var leading = selected.isEmpty() ? null : queryTables.placeOf(queryTables.heldType(selected.getFirst()), "");
        boolean ownRows = leading == null || leading.equals(new Place(null, ""));
        var inner = new HashSet<KeyJoin>();
        for (var join : joins) {
            boolean joinsLeading = !ownRows && Objects.equals(join.joined().joined(), leading.joined());
            // A condition next to the key can leave a row of the other table without a match.
            boolean rightJoin = !ownRows && !joinsLeading && join.type() != LEFT && !join.conditional();
            if (join.type() == INNER || (joinsLeading && join.type() == LEFT) || rightJoin) {
                inner.add(join);
            }
        }
        boolean added = true;
        while (added) {
            added = false;
            for (var join : joins) {
                if (join.type() == LEFT && inner.stream().anyMatch(it -> it.on().joined() == join.joined().joined())) {
                    added |= inner.add(join);
                }
            }
        }
        return inner;
    }

    /**
     * Adds a path to the grouping, and returns the metamodel to group by. A foreign key and the key it refers to hold
     * the same value, and a statement has to group by the one it selects. So the path of a foreign key becomes the key
     * of the table it refers to where the select list carries that table, named as the select list reads it.
     *
     * @param path the path, where the key of a table reached through a foreign key is the foreign key.
     */
    Metamodel<?, ?> group(Metamodel<?, ?> path) throws SqlTemplateException {
        values.add(valueOf(path));
        // Only an identity grouping determines anything: grouping a value says nothing about other tables.
        String identity = path instanceof SqlFunction.Call<?, ?> ? null : MetamodelFactory.identityPath(path);
        if (identity == null) {
            return path;
        }
        written.add(describe(path.root(), identity));
        var place = queryTables.placeOf(path.root(), identity);
        var occurrence = queryTables.occurrenceAt(place);
        // The foreign key by which a joined table refers to the query's own table is a column of the joined table, which
        // a row without a match does not have. Every path beyond it starts at the query's own table.
        boolean refersToOwnTable = !occurrence.equals(place) && occurrence.path().isEmpty();
        if (!refersToOwnTable) {
            place = occurrence;
        }
        grouped.add(place);
        addHolders(place);
        if (MetamodelFactory.referencedKey(path) == null) {
            named.add(place);
            keyed.add(place);
            return path;
        }
        var target = selectedTarget(place, refersToOwnTable, true);
        if (target == null) {
            return path;
        }
        named.add(target.table());
        keyed.add(target.table());
        return target.key();
    }

    /**
     * Returns whether the caller groups by the key of a table, so that a path to a foreign key can name that key.
     */
    boolean namesKeys() {
        return !keyed.isEmpty();
    }

    /**
     * Returns the key that the grouping names for the value of a foreign key, or the path itself. A foreign key and the
     * key it refers to hold the same value. Where the caller groups by the one, what the statement computes for a group
     * names it for the other as well, whatever the path by which the grouping or the foreign key is written. A key that
     * is added to the grouping is not among them, as its table has one row for each row of the table that refers to it.
     *
     * @param path a path in its canonical form, which is the column that a function call is applied to.
     */
    Metamodel<?, ?> groupedKey(Metamodel<?, ?> path) throws SqlTemplateException {
        var target = MetamodelFactory.referencedKey(path) == null ? null : targetOf(path, true);
        return target != null && keyed.contains(target.table()) ? target.key() : path;
    }

    /**
     * Returns the key of the selected table that a foreign key refers to, for a statement that selects distinct rows,
     * or {@code null} where the foreign key refers to no selected table. Only a table that the select list names itself
     * has its key there. A table that a selected one refers to is selected with the foreign key column of the selected
     * one, which is the column that the path names already.
     *
     * @param path a path in its canonical form.
     */
    @Nullable Metamodel<?, ?> distinctKey(Metamodel<?, ?> path) throws SqlTemplateException {
        var target = MetamodelFactory.referencedKey(path) == null ? null : targetOf(path, false);
        return target == null ? null : target.key();
    }

    /**
     * Returns the table of the select list that the foreign key of a path refers to, from whatever table the path
     * starts.
     *
     * @param nested whether a table that a selected one refers to counts as well.
     */
    private @Nullable Target targetOf(Metamodel<?, ?> path, boolean nested) throws SqlTemplateException {
        var place = queryTables.placeOf(path.root(), path.fieldPath());
        var occurrence = queryTables.occurrenceAt(place);
        boolean refersToOwnTable = !occurrence.equals(place) && occurrence.path().isEmpty();
        return selectedTarget(refersToOwnTable ? place : occurrence, refersToOwnTable, nested);
    }

    /**
     * A table of the select list that a foreign key refers to.
     *
     * @param table the occurrence of the table.
     * @param key its key, named as the select list reads it.
     */
    private record Target(Place table, Metamodel<?, ?> key) {}

    /**
     * Returns the table of the select list that the foreign key at a place refers to, or {@code null} where the select
     * list carries no such table.
     *
     * @param place the place of the foreign key.
     * @param refersToOwnTable whether the foreign key is the one by which a joined table refers to the query's own
     *                         table, whose place is not that of the table it refers to.
     * @param nested whether a table that a selected one refers to counts as well.
     */
    private @Nullable Target selectedTarget(Place place, boolean refersToOwnTable, boolean nested)
            throws SqlTemplateException {
        var targets = new HashSet<Place>();
        if (!refersToOwnTable) {
            targets.add(place);
        }
        for (var join : joins) {
            if (join.key().equals(place) && hasOneRow(join, !join.holderJoined())) {
                targets.add(join.table());
            }
        }
        for (var type : selected) {
            var held = queryTables.heldType(type);
            var heldPlace = queryTables.placeOf(held, "");
            for (var relative : nested ? selectedOccurrences(type).keySet() : Set.of("")) {
                var table = queryTables.occurrenceAt(heldPlace.at(relative));
                var key = targets.contains(table) ? keyOf(held, heldPlace, relative) : null;
                if (key != null) {
                    return new Target(table, key);
                }
            }
        }
        return null;
    }

    /**
     * A column of a table that the query holds, or a function call on one.
     *
     * @param table the table that holds the column.
     * @param sql the field of the column, with the calls around it.
     */
    private record Value(Place table, String sql) {

        /** Returns whether the other value is this one, or a column of the inline record that this one is. */
        boolean covers(Value other) {
            return table.equals(other.table) && (other.sql.equals(sql) || other.sql.startsWith(sql + "."));
        }
    }

    private Value valueOf(Metamodel<?, ?> path) throws SqlTemplateException {
        var column = FunctionCalls.column(path);
        return new Value(queryTables.occurrenceAt(queryTables.placeOf(column.root(), column.path())),
                FunctionCalls.render(path, column.field()));
    }

    /**
     * Returns what to add to the grouping: the keys of the tables that the select list carries, and the columns of any
     * other table that the statement computes for a group, where the grouping determines them without naming them.
     *
     * @param computed the columns and function calls that the statement computes for a group, in their canonical form. A
     *                 column that can have more than one value in a group is left to the database.
     * @throws SqlTemplateException if the select list carries a table that the grouping does not determine.
     */
    List<Metamodel<?, ?>> additions(Collection<Metamodel<?, ?>> computed) throws SqlTemplateException {
        if (grouped.isEmpty()) {
            return List.of();
        }
        var determined = determined();
        var additions = keysToAdd(determined);
        // A key covers the other columns of its table, so the keys come first.
        var keysFirst = computed.stream().sorted(comparing(path -> !isKey(FunctionCalls.column(path)))).toList();
        for (var path : keysFirst) {
            var column = FunctionCalls.column(path);
            var value = valueOf(column);
            if (isGrouped(value) || isGrouped(valueOf(path))
                    || determined.stream().noneMatch(place -> place.determines(value.table()))) {
                continue;
            }
            additions.add(column);
            values.add(value);
            if (isKey(column)) {
                named.add(value.table());
            }
        }
        return additions;
    }

    private boolean isGrouped(Value value) {
        return named.contains(value.table()) || values.stream().anyMatch(it -> it.covers(value));
    }

    /** Returns whether the path names the key of the table it starts from. */
    private static boolean isKey(Metamodel<?, ?> path) {
        return MetamodelFactory.referencedKey(path) == null && MetamodelFactory.identityPath(path) != null;
    }

    /**
     * Returns the keys to add to the grouping: those of the tables that the select list carries and the grouping
     * determines without naming them.
     *
     * @param determined the places that have one row per group.
     * @throws SqlTemplateException if the select list carries a table that the grouping does not determine.
     */
    private List<Metamodel<?, ?>> keysToAdd(Set<Place> determined) throws SqlTemplateException {
        var keys = new ArrayList<Metamodel<?, ?>>();
        for (var type : selected) {
            var held = queryTables.heldType(type);
            var heldPlace = queryTables.placeOf(held, "");
            for (var occurrence : selectedOccurrences(type).entrySet()) {
                var table = queryTables.occurrenceAt(heldPlace.at(occurrence.getKey()));
                var key = named.contains(table) ? null : keyOf(held, heldPlace, occurrence.getKey());
                if (key == null) {
                    continue;
                }
                if (determined.stream().anyMatch(place -> place.determines(table))) {
                    keys.add(key);
                    named.add(table);
                } else if (findPkField(occurrence.getValue()).isPresent() && isRelated(table)) {
                    // The select list carries this table and the grouping neither names it nor determines it, so the
                    // statement asks for columns that hold many values per group. Reported here rather than left to the
                    // database: the permissive products return an arbitrary row instead of refusing, and the model says
                    // enough to know the query has no answer whichever product runs it.
                    throw new SqlTemplateException(
                            ("Grouping does not determine %s, whose columns the select list carries. Group by %s as well, "
                                    + "or select fewer columns. Grouped: %s.")
                                    .formatted(occurrence.getValue().getSimpleName(), describe(table),
                                            String.join(", ", written)));
                }
            }
        }
        return keys;
    }

    /**
     * Records the tables whose own row the grouping fixes by a foreign key that no two of their rows share, as the key
     * of a one-to-one relationship.
     */
    private void addHolders(Place place) throws SqlTemplateException {
        var root = baseOf(place);
        String path = place.path();
        while (!path.isEmpty()) {
            var field = getRecordField(root, path);
            String holder = path.contains(".") ? path.substring(0, path.lastIndexOf('.')) : "";
            if (!isUnique(field) || field.nullable()
                    || (!holder.isEmpty() && MetamodelFactory.referencedKey(MetamodelFactory.of(root, holder)) == null)) {
                return;
            }
            grouped.add(queryTables.occurrenceAt(new Place(place.joined(), holder)));
            path = holder;
        }
    }

    /** Returns the places that have one row per group: the grouped ones, and those a join leads to from there. */
    private Set<Place> determined() {
        var determined = new HashSet<>(grouped);
        boolean added = true;
        while (added) {
            added = false;
            for (var join : joins) {
                if (hasOneRow(join, !join.holderJoined())
                        && determined.stream().anyMatch(place -> place.determines(join.key()))) {
                    added |= determined.add(join.table());
                }
                if (join.unique() && hasOneRow(join, join.holderJoined())
                        && determined.stream().anyMatch(place -> place.determines(join.table()))) {
                    added |= determined.add(join.holder());
                }
            }
        }
        return determined;
    }

    /**
     * Returns whether the rows with one value of the key that a join matches all have the same row of one of its tables.
     * They do in an inner join. An outer join keeps the rows of one table that have no match, and those have no row of
     * the other table. So it holds for that other table, unless the join has a condition next to the key, which can
     * match one row and not the next.
     *
     * @param join the join.
     * @param joined whether the table is the one that is joined, and not the one it is joined on.
     */
    private boolean hasOneRow(KeyJoin join, boolean joined) {
        return innerJoins.contains(join)
                || (join.type() == (joined ? LEFT : RIGHT) && !join.conditional());
    }

    /**
     * Returns whether the model tells how each grouped table relates to the given one: the foreign keys of the model and
     * the joins that match one lead from the one to the other, in either direction. For a join on a condition of its own
     * it does not tell, and the database decides whether the query has an answer.
     */
    private boolean isRelated(Place table) {
        var related = new HashSet<@Nullable Class<?>>();
        related.add(table.joined());
        boolean added = true;
        while (added) {
            added = false;
            for (var join : joins) {
                if (related.contains(join.holder().joined()) || related.contains(join.table().joined())) {
                    added |= related.add(join.holder().joined()) | related.add(join.table().joined());
                }
            }
        }
        return grouped.stream().allMatch(place -> related.contains(place.joined()));
    }

    /**
     * Returns the metamodel naming the key of the table at a path from the selected type, or {@code null} without one.
     * Where the query's own table leads to a type that a join names as well, the select list reads the one at that path,
     * so the path names its key.
     */
    private @Nullable Metamodel<?, ?> keyOf(Class<? extends Data> selected, Place place, String path) {
        return path.isEmpty() && place.joined() == null && !place.path().isEmpty() && queryTables.isNamed(selected)
                ? keyOf(requireNonNull(queryTables.root()), place.path())
                : keyOf(selected, path);
    }

    private static @Nullable Metamodel<?, ?> keyOf(Class<? extends Data> selected, String path) {
        return path.isEmpty()
                ? findPkField(selected).<Metamodel<?, ?>>map(key -> MetamodelFactory.of(selected, key.name())).orElse(null)
                : MetamodelFactory.referencedKey(MetamodelFactory.of(rootOf(selected, path), path));
    }

    /**
     * Returns the type whose metamodel has a path from a selected type: the type itself, or for a sealed entity the
     * subtype that declares the field the path starts with.
     */
    private static Class<? extends Data> rootOf(Class<? extends Data> selected, String path) {
        String field = path.contains(".") ? path.substring(0, path.indexOf('.')) : path;
        for (var sealed : getSealedFields(selected)) {
            if (sealed.field().name().equals(field)) {
                return sealed.owner();
            }
        }
        return selected;
    }

    /** Renders a place the way a caller writes it, so a message names something they can paste back. */
    private String describe(Place place) {
        return describe(baseOf(place), place.path());
    }

    /** Returns the table that the path of a place starts from. */
    private Class<? extends Data> baseOf(Place place) {
        return place.joined() == null ? requireNonNull(queryTables.root()) : place.joined();
    }

    private static String describe(Class<? extends Data> root, String path) {
        // A nested type's metamodel is nested in its enclosing type's: Clinic_.Pet_ for Clinic.Pet.
        String name = root.getName();
        String metamodel = name.substring(name.lastIndexOf('.') + 1).replace("$", "_.") + "_";
        return metamodel + "." + (path.isEmpty() ? findPkField(root).map(RecordField::name).orElse("id") : path);
    }
}
