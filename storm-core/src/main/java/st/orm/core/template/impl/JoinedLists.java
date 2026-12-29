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
import static java.util.stream.IntStream.range;
import static java.util.stream.IntStream.rangeClosed;
import static st.orm.core.template.TemplateString.wrap;
import static st.orm.core.template.Templates.from;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.Element;
import st.orm.Metamodel;
import st.orm.PersistenceException;
import st.orm.Projected;
import st.orm.SqlFunction;
import st.orm.SqlTemplateException;
import st.orm.core.spi.ProjectionSource;
import st.orm.core.template.QueryTemplate;
import st.orm.core.template.TemplateString;
import st.orm.core.template.impl.Elements.DerivedSelect;
import st.orm.core.template.impl.Elements.Subquery;
import st.orm.core.template.impl.ProjectionLists.ProjectionList;

/**
 * One statement that reads a projection together with its {@link Projected#joined() joined} list, and with the one of
 * the elements in turn. The other lists are read by statements of their own.
 *
 * <p>Every level is a derived table with its own joins, and each level is joined to the one before it. A derived table
 * selects the columns of its projection, {@code c1} and on, and the keys the statement joins and orders by, {@code k1}
 * and on:</p>
 *
 * <pre>{@code
 * SELECT r.c1, r.c2, l1.c1, l1.c2
 * FROM (SELECT o.id AS c1, o.first_name AS c2, o.id AS k1, o.first_name AS k2
 *       FROM owner o ORDER BY o.first_name LIMIT 10) r
 * LEFT JOIN (SELECT p.id AS c1, p.name AS c2, p.owner_id AS k1, p.id AS k2 FROM pet p) l1 ON l1.k1 = r.k1
 * ORDER BY r.k2, r.k1, l1.k2
 * }</pre>
 *
 * <p>The rows of the query are paged before their lists are joined, and a row without elements stays in the result. A
 * level joins what its elements refer to inside its own derived table, so a required foreign key of an element does not
 * remove the row that holds the list. The primary key of each level keeps the rows of one record together. The
 * statement returns that key among the columns of the projection, and as a column of its own only where the projection
 * leaves the key out.</p>
 *
 * <p>A list that goes through a link joins the keys of the link first, and then the elements to those. Each join is an
 * outer join by one key, which leaves the database free to read the elements in the way that suits their number:</p>
 *
 * <pre>{@code
 * LEFT JOIN (SELECT vs.vet_id AS k1, vs.specialty_id AS k2 FROM vet_specialty vs) t1 ON t1.k1 = r.k1
 * LEFT JOIN (SELECT s.id AS c1, s.name AS c2, s.id AS k1 FROM specialty s) l1 ON l1.k1 = t1.k2
 * }</pre>
 *
 * <p>Only the rows and their order differ between the queries that select a projection. The {@link Lists} are the same
 * for each of them, and are worked out once per projection.</p>
 *
 * @param statement the statement, without the hints of a dialect that puts them at its end.
 * @param levels where the columns of each level are found, from the rows of the query to the innermost elements.
 * @param cursor the positions of the values read alongside each row of the query, one list per value.
 * @since 1.18
 */
record JoinedLists(TemplateString statement, List<Level> levels, List<List<Integer>> cursor) {

    /** The alias of the derived table with the rows of the query. */
    private static final String ROWS = "r";

    private static final ClassValue<Lists> LISTS = new ClassValue<>() {
        @Override
        @SuppressWarnings("unchecked")
        protected Lists computeValue(Class<?> type) {
            var lists = findJoined(type);
            try {
                return lists.isEmpty() ? Lists.NONE : Lists.of((Class<? extends Data>) type, lists);
            } catch (SqlTemplateException e) {
                throw new PersistenceException(e);
            }
        }
    };

    /**
     * A level of the result.
     *
     * @param type the projection of the level.
     * @param offset the number of columns before the ones of the projection.
     * @param columnCount the number of columns of the projection.
     * @param keyTypes the types of the columns that tell the records of the level apart: the primary key, and then the
     *                 key of the link for a list that can hold an element more than once.
     * @param keyPositions the positions of those columns in the result, among the columns of the projection or after
     *                     them.
     */
    record Level(Class<? extends Data> type, int offset, int columnCount, List<Class<?>> keyTypes,
                 List<Integer> keyPositions) {}

    /**
     * A path the query orders its rows by.
     *
     * @param path the path, or a function call on one.
     * @param descending whether the rows are in descending order of it.
     */
    record SortKey(Metamodel<?, ?> path, boolean descending) {}

    /**
     * Returns the lists one statement reads together with a projection: its joined list, the one of the
     * elements of that list, and so on.
     *
     * @param from the query's own table.
     * @param type the projection.
     * @return the lists from the outermost to the innermost, empty when the projection joins none, or when the query
     *         reads the projection from another table than its own.
     * @throws PersistenceException if a key cannot be resolved.
     */
    static List<ProjectionList> joined(Class<? extends Data> from, Class<? extends Data> type) {
        var lists = LISTS.get(type);
        return from == type || from == lists.rowType() ? lists.lists() : List.of();
    }

    private static List<ProjectionList> findJoined(Class<?> type) {
        var joined = new ArrayList<ProjectionList>();
        for (var list = firstJoined(type); list.isPresent(); list = firstJoined(list.get().elementType())) {
            joined.add(list.get());
        }
        return joined;
    }

    private static Optional<ProjectionList> firstJoined(Class<?> type) {
        return ProjectionLists.of(type).stream().filter(ProjectionList::joined).findFirst();
    }

    /**
     * Builds the statement.
     *
     * @param template the template that resolves the columns.
     * @param type the projection the query selects, which joins at least one list.
     * @param query builds the query of the rows from its select list.
     * @param order the order of the query, empty for a query without one.
     * @param columns the columns to read alongside each row of the query.
     * @throws SqlTemplateException if a key cannot be resolved.
     */
    static JoinedLists of(QueryTemplate template,
                          Class<? extends Data> type,
                          UnaryOperator<TemplateString> query,
                          List<SortKey> order,
                          List<? extends Metamodel<?, ?>> columns) throws SqlTemplateException {
        var lists = LISTS.get(type);
        var primaryKey = lists.lists().getFirst().key();
        var rows = new DerivedTable(ROWS, type, type, true);
        var key = rows.addKey(primaryKey, lists.levels().getFirst().keyTypes().size());
        var orderBy = new ArrayList<String>();
        boolean ordersByKey = false;
        for (var sortKey : order) {
            boolean isKey = isKey(sortKey.path(), primaryKey);
            var sortColumns = isKey ? key : rows.addKey(sortKey.path(), columnCount(template, sortKey.path()));
            for (var column : sortColumns) {
                orderBy.add(sortKey.descending() ? column + " DESC" : column);
            }
            ordersByKey |= isKey;
        }
        // The rows of one record follow each other, also where the order of the query leaves records equal.
        if (!ordersByKey) {
            orderBy.addAll(key);
        }
        orderBy.addAll(lists.orderBy());
        var select = new ArrayList<>(lists.select());
        var cursor = new ArrayList<List<Integer>>();
        for (var column : columns) {
            cursor.add(append(select, rows.addKey(column, columnCount(template, column))));
        }
        var statement = TemplateString.combine(
                TemplateString.of("SELECT " + String.join(", ", select) + "\nFROM "),
                rows.toTemplateString(query),
                lists.joins(),
                TemplateString.of("\nORDER BY " + String.join(", ", orderBy)));
        return new JoinedLists(statement, lists.levels(), List.copyOf(cursor));
    }

    /** Adds columns to a select list, and returns the positions they are read at. */
    private static List<Integer> append(List<String> select, List<String> columns) {
        int first = select.size() + 1;
        select.addAll(columns);
        return rangeClosed(first, select.size()).boxed().toList();
    }

    /**
     * What the statement holds for a projection, whichever query selects it.
     *
     * @param rowType the type whose rows a query on the source of the projection reads the projection from: the source,
     *                unless it refers to the projection itself.
     * @param lists the lists from the outermost to the innermost.
     * @param levels where the columns of each level are found.
     * @param select the columns of the levels, and the keys their projections leave out.
     * @param joins the derived tables of the lists, each joined to the level before it.
     * @param orderBy the keys that keep the rows of one element together.
     */
    private record Lists(@Nullable Class<? extends Data> rowType, List<ProjectionList> lists, List<Level> levels,
                         List<String> select, TemplateString joins, List<String> orderBy) {

        /** The lists of a type that joins none. */
        static final Lists NONE = new Lists(null, List.of(), List.of(), List.of(), TemplateString.EMPTY, List.of());

        static Lists of(Class<? extends Data> type, List<ProjectionList> lists) throws SqlTemplateException {
            var builder = new Builder();
            builder.addRows(type, lists.getFirst().key());
            for (var list : lists) {
                builder.addElements(list);
            }
            return new Lists(QueryTables.of(ProjectionSource.find(type).orElseThrow()).heldType(type), List.copyOf(lists),
                    List.copyOf(builder.levels), List.copyOf(builder.select), builder.joins,
                    List.copyOf(builder.orderBy));
        }
    }

    /** Collects the levels, each joined to the one before it. */
    private static final class Builder {
        private final List<Level> levels = new ArrayList<>();
        private final List<String> select = new ArrayList<>();
        private final List<String> orderBy = new ArrayList<>();
        private TemplateString joins = TemplateString.EMPTY;

        /** The primary key columns of the last level, which the next one refers to. */
        private List<String> key = List.of();

        /** Adds the rows of the query, whose derived table is the one the statement starts with. */
        void addRows(Class<? extends Data> type, Metamodel<?, ?> primaryKey) throws SqlTemplateException {
            var keyTypes = keyTypes(type);
            key = new DerivedTable(ROWS, type, type, true).addKey(primaryKey, keyTypes.size());
            addLevel(ROWS, type, keyTypes, List.of(), List.of());
        }

        /** Joins the elements of a list to the level that holds it, by way of the link the list goes through. */
        void addElements(ProjectionList list) throws SqlTemplateException {
            var elements = new DerivedTable("l" + levels.size(), list.elementType(), list.elementTable(), true);
            var elementKeyTypes = keyTypes(list.elementType());
            var parentKey = key;
            List<Class<?>> linkKeyTypes = List.of();
            List<String> linkKey = List.of();
            // A foreign key has the columns of the primary key it refers to.
            var link = list.link();
            if (link == null) {
                var foreignKey = elements.addKey(list.foreignKey(), parentKey.size());
                key = elements.addKey(list.elementKey(), elementKeyTypes.size());
                join(elements, foreignKey, parentKey);
            } else {
                var links = new DerivedTable("t" + levels.size(), link.type(), link.type(), false);
                var foreignKey = links.addKey(list.foreignKey(), parentKey.size());
                var linkedKey = links.addKey(link.elementKey(), elementKeyTypes.size());
                // Two rows of a link can refer to the same element, which is then in the list once for each.
                if (!link.distinct()) {
                    linkKeyTypes = keyTypes(link.type());
                    linkKey = links.addKey(link.key(), linkKeyTypes.size());
                }
                key = elements.addKey(list.elementKey(), elementKeyTypes.size());
                join(links, foreignKey, parentKey);
                join(elements, key, linkedKey);
            }
            orderBy.addAll(key);
            orderBy.addAll(linkKey);
            addLevel(elements.alias, list.elementType(), elementKeyTypes, linkKeyTypes, linkKey);
        }

        private void join(DerivedTable table, List<String> columns, List<String> references) {
            var condition = range(0, columns.size())
                    .mapToObj(i -> "%s = %s".formatted(columns.get(i), references.get(i)))
                    .collect(joining(" AND "));
            joins = TemplateString.combine(joins, TemplateString.of("\nLEFT JOIN "),
                    table.toTemplateString(select -> TemplateString.combine(TemplateString.of("SELECT "), select,
                            TemplateString.raw("\nFROM \0", from(table.table, true)))),
                    TemplateString.of(" ON " + condition));
        }

        /**
         * Adds a level, which selects the columns of its projection. The primary key is read among those columns, or
         * after them where the projection leaves it out.
         */
        private void addLevel(String alias, Class<? extends Data> type, List<Class<?>> keyTypes,
                              List<Class<?>> linkKeyTypes, List<String> linkKey) throws SqlTemplateException {
            int offset = select.size();
            int columnCount = RecordMapper.getColumnCount(type);
            append(select, rangeClosed(1, columnCount).mapToObj(column -> "%s.c%d".formatted(alias, column)).toList());
            int keyOffset = RecordMapper.getKeyOffset(type, key.size());
            var keyPositions = keyOffset < 0
                    ? append(select, key)
                    : rangeClosed(offset + keyOffset + 1, offset + keyOffset + key.size()).boxed().toList();
            levels.add(new Level(type, offset, columnCount, concat(keyTypes, linkKeyTypes),
                    concat(keyPositions, append(select, linkKey))));
        }

        private static <E> List<E> concat(List<E> first, List<E> second) {
            return Stream.concat(first.stream(), second.stream()).toList();
        }
    }

    /** The derived table of a level or a link, which selects the columns of a projection and then the keys added to it. */
    private static final class DerivedTable {
        private final String alias;
        private final Class<? extends Data> type;
        private final Class<? extends Data> table;
        private final boolean selectsColumns;
        private final List<Metamodel<?, ?>> keys = new ArrayList<>();
        private int keyColumnCount;

        /**
         * @param alias the alias of the derived table.
         * @param type the type whose rows it holds.
         * @param table the type whose table the rows are read from: the type itself or its source.
         * @param selectsColumns whether it selects the columns of the type, or the keys alone.
         */
        DerivedTable(String alias, Class<? extends Data> type, Class<? extends Data> table, boolean selectsColumns) {
            this.alias = alias;
            this.type = type;
            this.table = table;
            this.selectsColumns = selectsColumns;
        }

        /** Selects a path that spans the given number of columns, and returns the names of those columns. */
        List<String> addKey(Metamodel<?, ?> path, int columnCount) {
            keys.add(path);
            int first = keyColumnCount + 1;
            keyColumnCount += columnCount;
            return rangeClosed(first, keyColumnCount).mapToObj(column -> alias + ".k" + column).toList();
        }

        /**
         * Returns the derived table.
         *
         * @param query builds its query from the select list.
         */
        TemplateString toTemplateString(UnaryOperator<TemplateString> query) {
            var select = wrap((Element) new DerivedSelect(selectsColumns ? type : null, keys));
            return TemplateString.combine(TemplateString.of("("),
                    wrap((Element) new Subquery(query.apply(select), false)),
                    TemplateString.of(") " + alias));
        }
    }

    /**
     * Returns whether a path the query orders by is the primary key of its rows, named on the projection or on its
     * source.
     */
    private static boolean isKey(Metamodel<?, ?> path, Metamodel<?, ?> primaryKey) {
        return !(path instanceof SqlFunction.Call<?, ?>)
                && path.fieldPath().equals(primaryKey.fieldPath())
                && ProjectionSource.sourceOf(path.root()) == ProjectionSource.sourceOf(primaryKey.root());
    }

    /** Returns the types of the primary key columns of a type, or of its source. */
    private static List<Class<?>> keyTypes(Class<? extends Data> type) throws SqlTemplateException {
        return RecordReflection.getPkLeaves(ProjectionSource.sourceOf(type)).stream()
                .<Class<?>>map(leaf -> leaf.field().type()).toList();
    }

    /** Returns the number of columns a path selects: those of a compound key, or the one a function computes. */
    private static int columnCount(QueryTemplate template, Metamodel<?, ?> path) throws SqlTemplateException {
        if (path instanceof SqlFunction.Call<?, ?>) {
            return 1;
        }
        var column = MetamodelFactory.canonical(path);
        return template.model(column.tableType(), false).getColumns(column).size();
    }
}
