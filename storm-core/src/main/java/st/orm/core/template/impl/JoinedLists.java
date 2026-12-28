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

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.Element;
import st.orm.Metamodel;
import st.orm.SqlFunction;
import st.orm.SqlTemplateException;
import st.orm.Through;
import st.orm.core.spi.ProjectionSource;
import st.orm.core.template.QueryTemplate;
import st.orm.core.template.TemplateString;
import st.orm.core.template.impl.Elements.DerivedSelect;
import st.orm.core.template.impl.Elements.Subquery;
import st.orm.core.template.impl.ProjectionLists.ProjectionList;

/**
 * One statement that reads a projection together with its {@link Through#joined() joined} list, and with the one of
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
 * @param statement the statement, without the hints of a dialect that puts them at its end.
 * @param levels where the columns of each level are found, from the rows of the query to the innermost elements.
 * @param cursor the positions of the values read alongside each row of the query, one list per value.
 * @since 1.18
 */
record JoinedLists(TemplateString statement, List<Level> levels, List<List<Integer>> cursor) {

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
     * @param type the projection.
     * @return the lists from the outermost to the innermost, empty when the projection joins none.
     */
    static List<ProjectionList> joined(Class<?> type) {
        var joined = new ArrayList<ProjectionList>();
        for (var list = findJoined(type); list.isPresent(); list = findJoined(list.get().elementType())) {
            joined.add(list.get());
        }
        return joined;
    }

    private static Optional<ProjectionList> findJoined(Class<?> type) {
        return ProjectionLists.of(type).stream().filter(ProjectionList::joined).findFirst();
    }

    /**
     * Builds the statement.
     *
     * @param template the template that resolves the columns.
     * @param type the projection the query selects.
     * @param lists the lists to join, from the outermost to the innermost.
     * @param query builds the query of a level from its select list.
     * @param order the order of the query, empty for a query without one.
     * @param columns the columns to read alongside each row of the query.
     * @throws SqlTemplateException if a key cannot be resolved.
     */
    static JoinedLists of(QueryTemplate template,
                          Class<? extends Data> type,
                          List<ProjectionList> lists,
                          LevelQuery query,
                          List<SortKey> order,
                          List<? extends Metamodel<?, ?>> columns) throws SqlTemplateException {
        var builder = new Builder(template, query);
        builder.addRows(type, lists.getFirst().key(), order, columns);
        for (var list : lists) {
            builder.addElements(list);
        }
        return builder.build();
    }

    /** Builds the query of a level from its select list. */
    @FunctionalInterface
    interface LevelQuery {

        /**
         * Returns the query of a level.
         *
         * @param list the list whose elements the level holds, or {@code null} for the rows of the query itself.
         * @param select the select list of the level.
         */
        TemplateString of(@Nullable ProjectionList list, TemplateString select);
    }

    /** Builds the statement level by level, each joined to the one before it. */
    private static final class Builder {
        private final QueryTemplate template;
        private final LevelQuery query;
        private final List<Level> levels = new ArrayList<>();
        private final List<List<Integer>> cursor = new ArrayList<>();
        private final List<String> select = new ArrayList<>();
        private final List<String> orderBy = new ArrayList<>();
        private TemplateString from = TemplateString.EMPTY;

        /** The primary key columns of the last level, which the next one refers to. */
        private List<String> key = List.of();

        Builder(QueryTemplate template, LevelQuery query) {
            this.template = template;
            this.query = query;
        }

        /** Adds the rows of the query, in its order and with the columns to read alongside each. */
        void addRows(Class<? extends Data> type, Metamodel<?, ?> primaryKey, List<SortKey> order,
                     List<? extends Metamodel<?, ?>> columns) throws SqlTemplateException {
            var rows = new DerivedTable("r", type, null);
            int offset = select.size();
            int columnCount = RecordMapper.getColumnCount(type);
            var keyTypes = keyTypes(type);
            key = rows.addKey(primaryKey, keyTypes.size());
            addColumns(rows, columnCount);
            levels.add(new Level(type, offset, columnCount, keyTypes, selectKey(type, offset, key)));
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
            for (var column : columns) {
                var values = rows.addKey(column, columnCount(template, column));
                cursor.add(rangeClosed(select.size() + 1, select.size() + values.size()).boxed().toList());
                select.addAll(values);
            }
            from = rows.toTemplateString(query);
        }

        /** Joins the elements of a list to the level that holds it. */
        void addElements(ProjectionList list) throws SqlTemplateException {
            var elements = new DerivedTable("l" + levels.size(), list.elementType(), list);
            var link = list.link();
            int offset = select.size();
            int columnCount = RecordMapper.getColumnCount(list.elementType());
            // The foreign key has the columns of the primary key it refers to.
            var parentKey = key;
            var foreignKey = elements.addKey(list.foreignKey(), parentKey.size());
            var keyTypes = new ArrayList<>(keyTypes(list.elementType()));
            key = elements.addKey(list.elementKey(), keyTypes.size());
            addColumns(elements, columnCount);
            var keyPositions = new ArrayList<>(selectKey(list.elementType(), offset, key));
            orderBy.addAll(key);
            // Two rows of a link can refer to the same element, which is then in the list once for each.
            if (link != null && !link.distinct()) {
                var linkKeyTypes = keyTypes(link.type());
                var linkKey = elements.addKey(link.key(), linkKeyTypes.size());
                keyTypes.addAll(linkKeyTypes);
                keyPositions.addAll(rangeClosed(select.size() + 1, select.size() + linkKey.size()).boxed().toList());
                select.addAll(linkKey);
                orderBy.addAll(linkKey);
            }
            levels.add(new Level(list.elementType(), offset, columnCount, List.copyOf(keyTypes),
                    List.copyOf(keyPositions)));
            from = TemplateString.combine(from, TemplateString.of("\nLEFT JOIN "), elements.toTemplateString(query),
                    TemplateString.of(" ON %s".formatted(range(0, parentKey.size())
                            .mapToObj(i -> "%s = %s".formatted(foreignKey.get(i), parentKey.get(i)))
                            .collect(joining(" AND ")))));
        }

        /** Selects the columns of the projection of a level. */
        private void addColumns(DerivedTable table, int columnCount) {
            rangeClosed(1, columnCount).forEach(column -> select.add("%s.c%d".formatted(table.alias, column)));
        }

        /**
         * Selects the primary key of a level where its projection leaves the key out, and returns the positions the
         * key is read at: among the columns of a projection that maps it, and otherwise after them.
         */
        private List<Integer> selectKey(Class<? extends Data> type, int offset, List<String> key)
                throws SqlTemplateException {
            int keyOffset = RecordMapper.getKeyOffset(type, key.size());
            if (keyOffset < 0) {
                keyOffset = select.size() - offset;
                select.addAll(key);
            }
            int first = offset + keyOffset + 1;
            return rangeClosed(first, first + key.size() - 1).boxed().toList();
        }

        JoinedLists build() {
            var statement = TemplateString.combine(
                    TemplateString.of("SELECT %s\nFROM ".formatted(String.join(", ", select))), from,
                    TemplateString.of("\nORDER BY %s".formatted(String.join(", ", orderBy))));
            return new JoinedLists(statement, List.copyOf(levels), List.copyOf(cursor));
        }
    }

    /** The derived table of a level, which selects the columns of its projection and then the keys added to it. */
    private static final class DerivedTable {
        private final String alias;
        private final Class<? extends Data> type;
        private final @Nullable ProjectionList list;
        private final List<Metamodel<?, ?>> keys = new ArrayList<>();
        private int keyColumnCount;

        /**
         * @param alias the alias of the derived table.
         * @param type the type whose columns it selects.
         * @param list the list whose elements it holds, or {@code null} for the rows of the query itself.
         */
        DerivedTable(String alias, Class<? extends Data> type, @Nullable ProjectionList list) {
            this.alias = alias;
            this.type = type;
            this.list = list;
        }

        /** Selects a path that spans the given number of columns, and returns the names of those columns. */
        List<String> addKey(Metamodel<?, ?> path, int columnCount) {
            keys.add(path);
            int first = keyColumnCount + 1;
            keyColumnCount += columnCount;
            return rangeClosed(first, keyColumnCount).mapToObj(column -> "%s.k%d".formatted(alias, column)).toList();
        }

        TemplateString toTemplateString(LevelQuery query) {
            var select = wrap((Element) new DerivedSelect(type, keys));
            return TemplateString.combine(TemplateString.of("("),
                    wrap((Element) new Subquery(query.of(list, select), false)),
                    TemplateString.of(") %s".formatted(alias)));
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
