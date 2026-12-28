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

import static java.util.Locale.ROOT;
import static java.util.stream.Collectors.joining;
import static st.orm.SelectMode.PK;
import static st.orm.core.template.TemplateString.wrap;
import static st.orm.core.template.impl.FunctionCalls.isCall;
import static st.orm.core.template.impl.RecordReflection.findPkField;
import static st.orm.core.template.impl.SqlParser.clearQuotedText;
import static st.orm.core.template.impl.SqlParser.removeComments;
import static st.orm.core.template.impl.SqlParser.rewriteStatementText;
import static st.orm.core.template.impl.SqlParser.startsWithKeyword;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.Element;
import st.orm.Navigable;
import st.orm.core.template.SqlDialect;
import st.orm.core.template.TemplateString;
import st.orm.core.template.impl.Elements.Select;
import st.orm.core.template.impl.Elements.SelectedRows;

/**
 * The select list a template writes, as far as it decides which rows a query returns. A statement that counts or tests
 * those rows selects no more than that, under names of its own: two columns of the list can have the same name, which
 * not every database accepts in a derived table.
 *
 * <ul>
 *   <li>A field does not decide on the rows.</li>
 *   <li>The first record does: a row without it is not returned. Any other record can be absent.</li>
 *   <li>SQL the template writes can, as an aggregate makes one row of all.</li>
 * </ul>
 *
 * @param fromType the table of the query, whose rows it reads whatever it selects of them.
 * @param items the items of the list.
 * @param distinct whether the template itself asks for distinct rows.
 * @since 1.18
 */
record SelectList(Class<? extends Data> fromType, List<TemplateString> items, boolean distinct) {

    /** A column for a derived table that needs none. Named, since not every database accepts one without a name. */
    static final String CONSTANT = "1 AS one";

    private static final String DISTINCT = "DISTINCT";

    /** Separates the items; no SQL text has it. */
    private static final char SEPARATOR = '\u0001';

    /** Stands for a value of the template, as in {@link TemplateString#raw(String, Object...)}. */
    private static final String VALUE = "\0";

    /**
     * The end of an expression that has no name of its own: a parenthesis, a value or a column with its table. An
     * expression without a space has none either, whatever it is.
     */
    private static final Pattern UNNAMED = Pattern.compile("(?:\\)|\0|\\.[^\\s.,()*]+)$|^[^\\s*]+$");

    /** The start of the names given to the columns of a derived table. */
    private static final String NAME = "column_";

    static SelectList of(TemplateString template, Class<? extends Data> fromType, SqlDialect dialect) {
        if (isValue(template)) {
            return new SelectList(fromType, List.of(template), false);
        }
        String sql = removeComments(String.join(VALUE, template.fragments()), dialect).strip();
        if (sql.chars().filter(character -> character == VALUE.charAt(0)).count() != template.values().size()) {
            // A comment holds a value, so the text cannot be told apart from it.
            return new SelectList(fromType, List.of(template), false);
        }
        boolean distinct = startsWithKeyword(sql, DISTINCT);
        String list = distinct ? sql.substring(DISTINCT.length()) : sql;
        var values = template.values().iterator();
        var items = new ArrayList<TemplateString>();
        for (String item : separate(list, dialect).split(String.valueOf(SEPARATOR))) {
            var fragments = List.of(item.strip().split(VALUE, -1));
            var itemValues = new ArrayList<@Nullable Object>();
            for (int i = 1; i < fragments.size(); i++) {
                itemValues.add(values.next());
            }
            items.add(TemplateString.of(fragments, itemValues));
        }
        return new SelectList(fromType, items, distinct);
    }

    /** Replaces the commas between the items, which are not inside parentheses, by the separator. */
    private static String separate(String sql, SqlDialect dialect) {
        var depth = new int[1];
        return rewriteStatementText(sql, dialect, text -> {
            var result = new StringBuilder(text);
            for (int i = 0; i < text.length(); i++) {
                switch (text.charAt(i)) {
                    case '(', '[' -> depth[0]++;
                    case ')', ']' -> depth[0]--;
                    case ',' -> {
                        if (depth[0] == 0) {
                            result.setCharAt(i, SEPARATOR);
                        }
                    }
                    default -> { }
                }
            }
            return result.toString();
        });
    }

    /** Returns whether the list only has fields and records, so that it makes no other rows of those of the query. */
    boolean keepsRows() {
        return !distinct && items.stream().allMatch(item -> isField(item) || record(item) != null);
    }

    /**
     * Returns the select clause that selects the given expression for each row of this list.
     *
     * @param expression the expression, which can be empty.
     */
    TemplateString rows(String expression) {
        var clause = TemplateString.of(expression);
        boolean leading = true;
        for (var item : items) {
            var record = record(item);
            if (record == null) {
                continue;
            }
            if (record.table() != fromType) {
                clause = TemplateString.combine(clause, wrap(new SelectedRows(record, leading)));
            }
            leading = false;
        }
        return clause;
    }

    /**
     * Returns the select clause that gives the rows of this list as a derived table, with a name for each column.
     *
     * @param distinct whether the query selects distinct rows, which its records are part of.
     * @param dialect the dialect the SQL of the template is written for.
     * @return the select clause, or {@code null} if a distinct record has no primary key to tell it apart by.
     */
    @Nullable
    TemplateString derived(boolean distinct, SqlDialect dialect) {
        var columns = new ArrayList<TemplateString>();
        String name = unusedName();
        for (var item : items) {
            var record = record(item);
            if (record == null) {
                columns.add(named(item, name + (columns.size() + 1), dialect));
            } else if (distinct || this.distinct) {
                if (findPkField(record.table()).isEmpty()) {
                    return null;
                }
                columns.add(named(wrap(new Select(record.table(), PK)), name + (columns.size() + 1), dialect));
            }
        }
        if (columns.isEmpty()) {
            return rows(CONSTANT);
        }
        return TemplateString.combine(TemplateString.of(this.distinct ? DISTINCT + " " : ""),
                TemplateString.join(", ", columns), rows(""));
    }

    /** Returns a start for the names of columns that the template does not have in a name of its own. */
    private String unusedName() {
        String sql = items.stream().flatMap(item -> item.fragments().stream()).collect(joining(VALUE)).toLowerCase(ROOT);
        String name = NAME;
        while (sql.contains(name)) {
            name += "_";
        }
        return name;
    }

    /** Names the column, unless it can have a name already. */
    private static TemplateString named(TemplateString item, String name, SqlDialect dialect) {
        String sql = clearQuotedText(String.join(VALUE, item.fragments()), dialect);
        boolean unnamed = UNNAMED.matcher(sql).find() && !(sql.endsWith(VALUE) && isSql(item.values().getLast()));
        return unnamed ? TemplateString.combine(item, TemplateString.of(" AS " + name)) : item;
    }

    /** Returns whether the value stands for SQL that can hold names or more than one column. */
    private static boolean isSql(@Nullable Object value) {
        boolean column = value instanceof Navigable || (value instanceof Select select && select.mode() == PK);
        return !column && (value instanceof Element || value instanceof Class<?>);
    }

    /** Returns whether the item is the value of a field, without SQL around it. A call can be to an aggregate. */
    private static boolean isField(TemplateString item) {
        return isValue(item)
                && item.values().getFirst() instanceof Navigable<?, ?> field
                && !isCall(field);
    }

    /** Returns the select of the record the item is, or {@code null} if it is something else. */
    private static @Nullable Select record(TemplateString item) {
        if (!isValue(item)) {
            return null;
        }
        return switch (item.values().getFirst()) {
            case Class<?> type when Data.class.isAssignableFrom(type) -> new Select(type.asSubclass(Data.class));
            case Select select -> select;
            case null, default -> null;
        };
    }

    private static boolean isValue(TemplateString item) {
        return item.values().size() == 1 && item.fragments().stream().allMatch(String::isEmpty);
    }
}
