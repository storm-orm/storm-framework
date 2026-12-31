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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.SequencedMap;
import java.util.Set;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import st.orm.Operator;
import st.orm.SqlTemplateException;
import st.orm.core.spi.JsonString;
import st.orm.core.template.Column;
import st.orm.core.template.SqlDialect;

/**
 * The single source of truth for rendering a column comparison in a WHERE clause. One column renders as the plain
 * {@code column OP (?...)} form; multiple columns render through the dialect's multi-column form, which is a tuple
 * comparison on dialects that support one and an {@code AND} expansion otherwise. A column that holds JSON is compared
 * for equality with the condition the dialect has for it.
 *
 * <p>Both the value-based WHERE (values known at compile time) and the bind-variables WHERE (values bound per
 * execution) render their comparisons here. Routing them through one decision is what keeps a compiled
 * {@link st.orm.core.template.QueryPlan} from diverging from the per-call statement it replaces: a plan reuses the
 * bind-variables WHERE, so were this single-versus-multi-column decision duplicated across the two paths, they could
 * drift and a plan could emit different SQL, for example {@code (id) = (?)} where the per-call path emits
 * {@code id = ?}. There is nothing to keep in sync because there is one renderer.</p>
 */
final class ColumnComparison {

    private ColumnComparison() {
    }

    /** Returns whether the column holds the JSON of its field. */
    static boolean storesJson(Column column) {
        return column.parameterType() == JsonString.class;
    }

    /** Returns whether the operator compares for equality, with one value or with each value of a list. */
    static boolean comparesEquality(Operator operator) {
        return operator == Operator.EQUALS || operator == Operator.IN || isNegated(operator);
    }

    private static boolean isNegated(Operator operator) {
        return operator == Operator.NOT_EQUALS || operator == Operator.NOT_IN;
    }

    /**
     * Renders a comparison over one or more columns.
     *
     * <p>The comparison is rendered from one of two inputs. When {@code rows} is empty the caller supplies the
     * column and its already rendered placeholders directly, and the comparison renders as
     * {@code column OP (placeholders)}. When {@code rows} is non-empty each row maps columns to values: rows that
     * all resolve to a single column render as {@code column OP (?...)}, while rows spanning multiple columns render
     * through the dialect's multi-column form. In both non-empty cases {@code parameterFunction} produces each
     * placeholder; the value-based path passes a function that binds the value and returns a placeholder, the
     * bind-variables path passes one that returns a placeholder without binding.</p>
     *
     * @param operator the comparison operator.
     * @param singleColumn the column for the {@code rows}-empty form, or {@code null} otherwise.
     * @param singleColumnPlaceholders the rendered placeholders for the {@code rows}-empty form.
     * @param rows the column-to-value rows, empty when the column and placeholders are supplied directly.
     * @param jsonColumns the columns of the comparison that hold JSON.
     * @param parameterFunction renders a parameter for each value in {@code rows}.
     * @param dialect the SQL dialect.
     * @return the rendered comparison.
     * @throws SqlTemplateException if the dialect cannot render the comparison.
     */
    static String render(Operator operator,
                         @Nullable String singleColumn,
                         List<String> singleColumnPlaceholders,
                         List<SequencedMap<String, Object>> rows,
                         Set<String> jsonColumns,
                         Function<Object, String> parameterFunction,
                         SqlDialect dialect) throws SqlTemplateException {
        if (comparesEquality(operator) && !jsonColumns.isEmpty()) {
            if (!rows.isEmpty()) {
                return renderJson(operator, rows, jsonColumns, parameterFunction, dialect);
            }
            if (jsonColumns.contains(singleColumn) && !singleColumnPlaceholders.isEmpty()) {
                return renderJson(operator, singleColumnPlaceholders.stream()
                        .map(placeholder -> row(singleColumn, placeholder))
                        .toList(), jsonColumns, String.class::cast, dialect);
            }
        }
        if (rows.isEmpty()) {
            // The value-based path supplies its single column and already rendered placeholders directly.
            return operator.format(singleColumn, singleColumnPlaceholders.toArray(new String[0]));
        }
        if (rows.stream().allMatch(row -> row.size() == 1)) {
            // One column across the rows renders plain; routing it through the dialect's multi-column form would
            // wrap a single column in a tuple, e.g. "(id) = (?)".
            String column = rows.getFirst().firstEntry().getKey();
            String[] placeholders = rows.stream()
                    .map(row -> parameterFunction.apply(row.firstEntry().getValue()))
                    .toArray(String[]::new);
            return operator.format(column, placeholders);
        }
        return dialect.multiColumnExpression(operator, rows, parameterFunction);
    }

    private static SequencedMap<String, Object> row(String column, Object value) {
        SequencedMap<String, Object> row = new LinkedHashMap<>();
        row.put(column, value);
        return row;
    }

    /**
     * Renders a comparison for equality of columns that hold JSON. A list or a tuple cannot hold the condition of the
     * dialect, so each value has a condition of its own. The values keep the order of the rows, which is the order the
     * dialect renders them in for other columns.
     */
    private static String renderJson(Operator operator,
                                     List<SequencedMap<String, Object>> rows,
                                     Set<String> jsonColumns,
                                     Function<Object, String> parameterFunction,
                                     SqlDialect dialect) {
        String condition = rows.stream()
                .map(row -> row.entrySet().stream()
                        .map(entry -> {
                            String parameter = parameterFunction.apply(entry.getValue());
                            return jsonColumns.contains(entry.getKey())
                                    ? dialect.jsonEquals(entry.getKey(), parameter)
                                    : Operator.EQUALS.format(entry.getKey(), parameter);
                        })
                        .collect(joining(" AND ")))
                .collect(joining(" OR "));
        if (isNegated(operator)) {
            return "NOT (%s)".formatted(condition);
        }
        return rows.size() == 1 ? condition : "(%s)".formatted(condition);
    }
}
