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
import java.util.function.BiFunction;
import st.orm.Data;
import st.orm.Element;
import st.orm.Joined;
import st.orm.Metamodel;
import st.orm.SqlFunction;
import st.orm.SqlTemplateException;
import st.orm.core.spi.ProjectionSource;
import st.orm.core.template.QueryTemplate;
import st.orm.core.template.TemplateString;
import st.orm.core.template.impl.Elements.DerivedSelect;
import st.orm.core.template.impl.Elements.Subquery;
import st.orm.core.template.impl.ProjectionLists.ProjectionList;

/**
 * One statement that reads a projection together with its {@link Joined} list, and with the one of the elements in
 * turn. The other lists are read by statements of their own.
 *
 * <p>Every level is a derived table with its own joins, and each level is joined to the one before it. A derived table
 * selects the columns of its projection, {@code c1} and on, and the keys the statement joins and orders by, {@code k1}
 * and on:</p>
 *
 * <pre>{@code
 * SELECT r.c1, r.c2, r.k1, l1.c1, l1.c2, l1.k2
 * FROM (SELECT o.id AS c1, o.first_name AS c2, o.id AS k1, o.first_name AS k2
 *       FROM owner o ORDER BY o.first_name LIMIT 10) r
 * LEFT JOIN (SELECT p.id AS c1, p.name AS c2, p.owner_id AS k1, p.id AS k2 FROM pet p) l1 ON l1.k1 = r.k1
 * ORDER BY r.k2, r.k1, l1.k2
 * }</pre>
 *
 * <p>The rows of the query are paged before their lists are joined, and a row without elements stays in the result. A
 * level joins what its elements refer to inside its own derived table, so a required foreign key of an element does not
 * remove the row that holds the list. The primary key of each level keeps the rows of one record together.</p>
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
     * @param keyTypes the types of the primary key columns, which follow those of the projection.
     */
    record Level(Class<? extends Data> type, int offset, int columnCount, List<Class<?>> keyTypes) {}

    /**
     * A path the query orders its rows by.
     *
     * @param path the path, or a function call on one.
     * @param descending whether the rows are in descending order of it.
     */
    record SortKey(Metamodel<?, ?> path, boolean descending) {}

    /**
     * Returns the lists one statement reads together with a projection: its {@link Joined} list, the one of the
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
     * @param query builds the query of a level from its select list: the query itself for {@code type}, and the select
     *              of every element for the type a list holds.
     * @param order the order of the query, empty for a query without one.
     * @param columns the columns to read alongside each row of the query.
     * @throws SqlTemplateException if a key cannot be resolved.
     */
    static JoinedLists of(QueryTemplate template,
                          Class<? extends Data> type,
                          List<ProjectionList> lists,
                          BiFunction<Class<? extends Data>, TemplateString, TemplateString> query,
                          List<SortKey> order,
                          List<? extends Metamodel<?, ?>> columns) throws SqlTemplateException {
        var builder = new Builder(template, query);
        builder.addRows(type, lists.getFirst().key(), order, columns);
        for (var list : lists) {
            builder.addElements(list);
        }
        return builder.build();
    }

    /** Builds the statement level by level, each joined to the one before it. */
    private static final class Builder {
        private final QueryTemplate template;
        private final BiFunction<Class<? extends Data>, TemplateString, TemplateString> query;
        private final List<Level> levels = new ArrayList<>();
        private final List<List<Integer>> cursor = new ArrayList<>();
        private final List<String> select = new ArrayList<>();
        private final List<String> orderBy = new ArrayList<>();
        private TemplateString from = TemplateString.EMPTY;

        /** The primary key columns of the last level, which the next one refers to. */
        private List<String> key = List.of();

        Builder(QueryTemplate template, BiFunction<Class<? extends Data>, TemplateString, TemplateString> query) {
            this.template = template;
            this.query = query;
        }

        /** Adds the rows of the query, in its order and with the columns to read alongside each. */
        void addRows(Class<? extends Data> type, Metamodel<?, ?> primaryKey, List<SortKey> order,
                     List<? extends Metamodel<?, ?>> columns) throws SqlTemplateException {
            var rows = new DerivedTable("r", type);
            var level = level(type, select.size());
            key = rows.addKey(primaryKey, level.keyTypes().size());
            addLevel(rows, level);
            for (var sortKey : order) {
                for (var column : rows.addKey(sortKey.path(), columnCount(template, sortKey.path()))) {
                    orderBy.add(sortKey.descending() ? column + " DESC" : column);
                }
            }
            // The rows of one record follow each other, also where the order of the query leaves records equal.
            orderBy.addAll(key);
            for (var column : columns) {
                var values = rows.addKey(column, columnCount(template, column));
                cursor.add(rangeClosed(select.size() + 1, select.size() + values.size()).boxed().toList());
                select.addAll(values);
            }
            from = rows.toTemplateString(query);
        }

        /** Joins the elements of a list to the level that holds it. */
        void addElements(ProjectionList list) throws SqlTemplateException {
            var elements = new DerivedTable("l" + levels.size(), list.elementType());
            var level = level(list.elementType(), select.size());
            // The foreign key has the columns of the primary key it refers to.
            var parentKey = key;
            var foreignKey = elements.addKey(list.foreignKey(), parentKey.size());
            key = elements.addKey(list.elementKey(), level.keyTypes().size());
            addLevel(elements, level);
            orderBy.addAll(key);
            from = TemplateString.combine(from, TemplateString.of("\nLEFT JOIN "), elements.toTemplateString(query),
                    TemplateString.of(" ON %s".formatted(range(0, parentKey.size())
                            .mapToObj(i -> "%s = %s".formatted(foreignKey.get(i), parentKey.get(i)))
                            .collect(joining(" AND ")))));
        }

        /** Selects the columns of a level and then its primary key. */
        private void addLevel(DerivedTable table, Level level) {
            levels.add(level);
            rangeClosed(1, level.columnCount()).forEach(column -> select.add("%s.c%d".formatted(table.alias, column)));
            select.addAll(key);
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
        private final List<Metamodel<?, ?>> keys = new ArrayList<>();
        private int keyColumnCount;

        DerivedTable(String alias, Class<? extends Data> type) {
            this.alias = alias;
            this.type = type;
        }

        /** Selects a path that spans the given number of columns, and returns the names of those columns. */
        List<String> addKey(Metamodel<?, ?> path, int columnCount) {
            keys.add(path);
            int first = keyColumnCount + 1;
            keyColumnCount += columnCount;
            return rangeClosed(first, keyColumnCount).mapToObj(column -> "%s.k%d".formatted(alias, column)).toList();
        }

        TemplateString toTemplateString(BiFunction<Class<? extends Data>, TemplateString, TemplateString> query) {
            var select = wrap((Element) new DerivedSelect(type, keys));
            return TemplateString.combine(TemplateString.of("("),
                    wrap((Element) new Subquery(query.apply(type, select), false)),
                    TemplateString.of(") %s".formatted(alias)));
        }
    }

    private static Level level(Class<? extends Data> type, int offset) throws SqlTemplateException {
        return new Level(type, offset, RecordMapper.getColumnCount(type),
                RecordReflection.getPkLeaves(ProjectionSource.sourceOf(type)).stream()
                        .<Class<?>>map(leaf -> leaf.field().type()).toList());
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
