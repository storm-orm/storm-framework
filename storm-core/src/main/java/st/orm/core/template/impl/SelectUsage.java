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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.Element;
import st.orm.Metamodel;
import st.orm.SqlTemplateException;
import st.orm.core.template.TemplateString;
import st.orm.core.template.impl.Elements.Columns;

/**
 * Records what a select list built from a template reads: the columns of the query's own table it names through the
 * metamodel, and whether it names every column it reads, which decides whether an index that holds those columns is
 * known to serve the select without reading the table.
 *
 * <p>A select names every column it reads when its values are paths, parameters or bind variables and its text names
 * no column: words in it are function names, keywords, type names or aliases. A word that could be a column, a quoted
 * identifier, a value that is a template of its own, or a bare {@code *} outside a function leaves the select partly
 * opaque, and the advice hedges. The decision is made once per statement shape, as the statement compiles.</p>
 *
 * @since 1.16
 */
final class SelectUsage {

    private SelectUsage() {
    }

    /** A word, a quoted identifier, a string literal, or a star. */
    private static final Pattern TOKEN = Pattern.compile(
            "[A-Za-z_][A-Za-z0-9_$]*|\"(?:[^\"]|\"\")*\"|`(?:[^`]|``)*`|\\[[^\\]]*]|'(?:[^']|'')*'|\\*");

    /** Words a select list uses without naming a column. */
    private static final Set<String> KEYWORDS = Set.of(
            "DISTINCT", "AS", "CASE", "WHEN", "THEN", "ELSE", "END", "NULL", "AND", "OR", "NOT", "IS", "IN",
            "TRUE", "FALSE", "CAST", "INTERVAL", "LIKE", "ESCAPE", "BETWEEN", "ASC", "DESC", "OVER", "PARTITION",
            "BY", "ORDER", "ROWS", "RANGE", "UNBOUNDED", "PRECEDING", "FOLLOWING", "CURRENT", "ROW", "ALL",
            "SEPARATOR", "FROM", "FOR", "FILTER", "WHERE", "COLLATE", "YEAR", "MONTH", "DAY", "HOUR", "MINUTE",
            "SECOND", "INTEGER", "INT", "BIGINT", "SMALLINT", "VARCHAR", "CHAR", "TEXT", "DECIMAL", "NUMERIC",
            "DATE", "TIME", "TIMESTAMP", "DOUBLE", "FLOAT", "REAL", "BOOLEAN", "PRECISION", "VARYING", "CHARACTER",
            "WITH", "WITHOUT", "ZONE", "SIGNED", "UNSIGNED", "NULLS", "FIRST", "LAST");

    /**
     * What a select list names. The values of its template are not part of it, as a compiled statement keeps it.
     *
     * @param fragments the text of the select list.
     * @param fields the columns it names through the metamodel.
     * @param complete whether it holds nothing else that can read a column.
     */
    record NamedColumns(List<String> fragments, List<Metamodel<?, ?>> fields, boolean complete) {

        /**
         * Returns what a select list names.
         *
         * @param select the select template.
         */
        static NamedColumns of(TemplateString select) {
            var fields = new ArrayList<Metamodel<?, ?>>();
            boolean complete = true;
            for (var value : select.values()) {
                switch (value) {
                    case Metamodel<?, ?> metamodel -> fields.add(metamodel);
                    case Columns columns -> fields.addAll(columns.fields());
                    case Element ignored -> complete = false;
                    case Record ignored -> complete = false;
                    case null, default -> {
                    }
                }
            }
            return new NamedColumns(select.fragments(), fields, complete);
        }
    }

    /**
     * Records what the select list reads: the columns of the query's own table it names through the metamodel, as
     * a whole select where it names every column it reads.
     *
     * @param select what the select list names.
     * @param compiler the compiler of the statement.
     * @throws SqlTemplateException if a column's model cannot be built.
     */
    static void record(NamedColumns select, TemplateCompiler compiler) throws SqlTemplateException {
        var queryModel = compiler.findQueryModel().orElse(null);
        if (queryModel == null) {
            return;
        }
        Class<? extends Data> fromType = queryModel.getTable().type();
        var paths = select.fields().stream()
                .<Metamodel<?, ?>>map(ProjectionPaths::atSource)
                .filter(field -> field.tableType() == fromType)
                .toList();
        boolean whole = select.complete() && namesNoColumn(select.fragments());
        var kind = whole ? IndexUsage.Kind.WHOLE_SELECT : IndexUsage.Kind.SELECT;
        if (paths.isEmpty()) {
            if (whole && !ColumnUsage.inJoinedHierarchy(fromType)) {
                compiler.recordIndexUse(compiler.getModel(fromType), "", kind);
            }
            return;
        }
        for (var path : paths) {
            var metamodel = MetamodelFactory.canonical(path);
            ColumnUsage.record(compiler.getModel(metamodel.tableType()).getColumns(metamodel), kind, compiler);
        }
    }

    /**
     * Returns whether the text of a select names no column: every word in it is followed by a parenthesis, as a
     * function name is, follows {@code AS}, as an alias does, or is a keyword or type name; a star stands inside a
     * function only; and no identifier is quoted.
     */
    static boolean namesNoColumn(List<String> fragments) {
        for (var fragment : fragments) {
            var matcher = TOKEN.matcher(fragment);
            @Nullable String previous = null;
            while (matcher.find()) {
                String token = matcher.group();
                char first = token.charAt(0);
                if (first == '\'') {
                    previous = null;
                    continue;
                }
                if (first == '*') {
                    if (!precededByParenthesis(fragment, matcher.start())) {
                        return false;
                    }
                    previous = null;
                    continue;
                }
                if (first == '"' || first == '`' || first == '[') {
                    if (!"AS".equals(previous)) {
                        return false;
                    }
                    previous = null;
                    continue;
                }
                String word = token.toUpperCase(Locale.ROOT);
                boolean call = followedByParenthesis(fragment, matcher.end());
                if (!call && !KEYWORDS.contains(word) && !"AS".equals(previous)) {
                    return false;
                }
                previous = call ? null : word;
            }
        }
        return true;
    }

    private static boolean precededByParenthesis(String text, int position) {
        for (int i = position - 1; i >= 0; i--) {
            char ch = text.charAt(i);
            if (!Character.isWhitespace(ch)) {
                return ch == '(';
            }
        }
        return false;
    }

    private static boolean followedByParenthesis(String text, int position) {
        for (int i = position; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (!Character.isWhitespace(ch)) {
                return ch == '(';
            }
        }
        return false;
    }
}
