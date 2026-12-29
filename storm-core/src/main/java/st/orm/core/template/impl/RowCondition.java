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

import static java.util.Arrays.asList;
import static st.orm.core.template.impl.ProjectionPaths.tableOf;
import static st.orm.core.template.impl.RecordReflection.isRootedAt;
import static st.orm.core.template.impl.TemplatePreparation.toColumnMetamodel;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.Element;
import st.orm.Navigable;
import st.orm.Ref;
import st.orm.core.spi.ORMReflection;
import st.orm.core.spi.Providers;
import st.orm.core.template.TemplateString;
import st.orm.core.template.impl.Elements.Alias;
import st.orm.core.template.impl.Elements.BindVar;
import st.orm.core.template.impl.Elements.Column;
import st.orm.core.template.impl.Elements.Expression;
import st.orm.core.template.impl.Elements.ObjectExpression;
import st.orm.core.template.impl.Elements.Param;
import st.orm.core.template.impl.Elements.PathExpression;
import st.orm.core.template.impl.Elements.PositionExpression;
import st.orm.core.template.impl.Elements.RankingExpression;
import st.orm.core.template.impl.Elements.SearchExpression;
import st.orm.core.template.impl.Elements.TemplateExpression;
import st.orm.core.template.impl.Elements.Unsafe;
import st.orm.core.template.impl.Elements.Where;
import st.orm.core.template.impl.PredicateNode.Group;
import st.orm.core.template.impl.PredicateNode.Scope;
import st.orm.core.template.impl.PredicateNode.Search;
import st.orm.core.template.impl.PredicateNode.Term;

/**
 * Tells the conditions of an UPDATE or DELETE that name nothing but the columns of the table it writes from those that
 * reach the rows through other tables.
 *
 * <p>The statement tests a condition on its own table on the row itself, so a row that another transaction changed
 * while the statement waited for it is written only if it still meets the condition. In a subquery that matches the
 * rows by primary key, the condition is tested on the row as it was when the statement started.</p>
 *
 * <p>A condition counts as one on the written table only where everything it holds is known to name that table. Any
 * other condition, such as a path to a related table or a subquery, reaches the rows through other tables.</p>
 *
 * @since 1.17
 */
final class RowCondition {

    /**
     * The conditions of a statement, joined by AND, set apart by the tables they name.
     *
     * @param row the conditions that name the written table alone.
     * @param related the other conditions.
     */
    record Split(List<Where> row, List<Where> related) {}

    private static final ORMReflection REFLECTION = Providers.getORMReflection();

    /** A text value, whose words name nothing. */
    private static final Pattern TEXT_VALUE = Pattern.compile("'(?:[^']|'')*'");

    /**
     * A word of a text written by hand, with the parenthesis that makes it the name of a function. The exponent of a
     * number is no word, and neither is a name behind a dot, which whatever stands before the dot decides.
     */
    private static final Pattern WORD = Pattern.compile("(?<![\\p{L}\\p{N}_$.])[\\p{L}_\"`\\[][\\p{L}\\p{N}_$\"`\\]]*(\\s*\\()?");

    /** The words of a condition that name neither a table nor a column. */
    private static final Set<String> OPERATOR_WORDS = Set.of(
            "AND", "OR", "NOT", "IS", "NULL", "IN", "LIKE", "BETWEEN", "ESCAPE", "DISTINCT", "FROM", "TRUE", "FALSE");

    private final Class<? extends Data> table;

    /** Whether the statement names no other table, so a name written by hand is one of the written table. */
    private final boolean alone;

    private RowCondition(Class<? extends Data> table, boolean alone) {
        this.table = table;
        this.alone = alone;
    }

    /**
     * Sets the conditions on the written table apart from the others. The operands of a condition joined by AND are
     * set apart one by one.
     *
     * @param table the table the statement writes.
     * @param joined whether the statement joins other tables.
     * @param conditions the conditions of the statement, joined by AND.
     * @return the conditions, set apart by the tables they name.
     */
    static Split split(Class<? extends Data> table, boolean joined, List<Where> conditions) {
        if (!joined && conditions.stream().allMatch(new RowCondition(table, true)::isOnRow)) {
            return new Split(conditions, List.of());
        }
        return new RowCondition(table, false).split(conditions);
    }

    private Split split(List<Where> conditions) {
        var row = new ArrayList<Where>();
        var related = new ArrayList<Where>();
        for (var condition : conditions) {
            if (isOnRow(condition)) {
                row.add(condition);
            } else if (condition.expression() instanceof TemplateExpression(var ignore, var predicate)
                    && predicate instanceof Group(var and, var operands) && and) {
                var others = new ArrayList<PredicateNode>();
                for (var operand : operands) {
                    if (isOnRow(operand)) {
                        row.add(where(operand));
                    } else {
                        others.add(operand);
                    }
                }
                related.add(where(PredicateNode.and(others)));
            } else {
                related.add(condition);
            }
        }
        return new Split(row, related);
    }

    private static Where where(PredicateNode node) {
        return new Where(new TemplateExpression(node.toTemplate(), node), null);
    }

    private boolean isOnRow(Where condition) {
        return (condition.expression() == null || isOnRow(condition.expression()))
                && (condition.bindVarsKey() == null || isColumn(condition.bindVarsKey()));
    }

    private boolean isOnRow(Expression expression) {
        return switch (expression) {
            case ObjectExpression(var path, var ignore, var object) -> path == null ? isKey(object) : isColumn(path);
            case PathExpression(var path, var ignore, var other) -> isColumn(path) && isColumn(other);
            case SearchExpression search -> isColumn(search.match().path());
            case RankingExpression(var comparison) -> isOnRow(comparison);
            case PositionExpression(var comparison) -> isOnRow(comparison);
            case TemplateExpression(var template, var predicate) -> predicate == null ? isOnRow(template) : isOnRow(predicate);
        };
    }

    private boolean isOnRow(PredicateNode node) {
        return switch (node) {
            case Term(var template, var ignore) -> isOnRow(template);
            case Group(var ignore, var operands) -> operands.stream().allMatch(this::isOnRow);
            case Scope(var inner, var ignore) -> isOnRow(inner);
            case Search search -> search.fields().stream().allMatch(field -> isColumn(field.path())
                    && (field.fallback() == null || isColumn(field.fallback().path())));
        };
    }

    private boolean isOnRow(TemplateString template) {
        return template.fragments().stream().allMatch(this::isOnRow)
                && template.values().stream().allMatch(this::isOnRow);
    }

    /**
     * Returns whether a text written by hand names the written table alone. Next to another table, a name in it may
     * be a column or an alias of that table, so the text names the row only where it holds no name: nothing but
     * operators, functions, numbers and text values.
     */
    private boolean isOnRow(String text) {
        return alone || WORD.matcher(TEXT_VALUE.matcher(text).replaceAll("")).results()
                .allMatch(word -> word.group(1) != null || OPERATOR_WORDS.contains(word.group().toUpperCase(Locale.ROOT)));
    }

    /**
     * Returns whether a value of a template names the written table alone. A value that names no table is one the
     * statement binds.
     */
    private boolean isOnRow(@Nullable Object value) {
        return switch (value) {
            case null -> true;
            case Navigable<?, ?> path -> isColumn(path);
            case Expression expression -> isOnRow(expression);
            case Data record -> isKey(record);
            case Ref<?> ref -> isKey(ref);
            case Column column -> isColumn(column.field());
            case Alias alias -> tableOf(alias.table()) == table;
            case Unsafe(var sql) -> isOnRow(sql);
            case Param ignore -> true;
            case BindVar ignore -> true;
            case Element ignore -> false;
            case Subqueryable ignore -> false;
            case Object type when REFLECTION.isSupportedType(type) -> tableOf(REFLECTION.getDataType(type)) == table;
            default -> true;
        };
    }

    /**
     * Returns whether the path names a column of the table itself: a field of its own, or the primary key of a table
     * it references, which is its foreign key.
     */
    private boolean isColumn(Navigable<?, ?> path) {
        var column = toColumnMetamodel(path);
        if (OuterPaths.isOuter(column)) {
            return false;
        }
        var resolved = MetamodelFactory.canonical(FunctionCalls.column(column));
        return isRootedAt(table, resolved.root()) && resolved.path().isEmpty();
    }

    /**
     * Returns whether an object that is compared without a path stands for the primary key of the table: a plain
     * value, a record of the table or a ref to one. A record of another table names the foreign key to it, wherever
     * that is.
     */
    private boolean isKey(Object object) {
        return switch (object) {
            case Data record -> table.isInstance(record) || tableOf(record.getClass()) == table;
            case Ref<?> ref -> table.isAssignableFrom(ref.type()) || tableOf(ref.type()) == table;
            case Object[] values -> isKey(asList(values));
            case Iterable<?> values -> {
                for (var value : values) {
                    if (value != null && !isKey(value)) {
                        yield false;
                    }
                }
                yield true;
            }
            default -> true;
        };
    }
}
