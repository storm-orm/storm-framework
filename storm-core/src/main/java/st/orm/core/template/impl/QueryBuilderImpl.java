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

import static java.util.Objects.requireNonNull;
import static st.orm.JoinType.cross;
import static st.orm.JoinType.inner;
import static st.orm.JoinType.left;
import static st.orm.JoinType.right;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.GREATER_THAN;
import static st.orm.Operator.IN;
import static st.orm.Operator.LESS_THAN;
import static st.orm.core.template.TemplateString.combine;
import static st.orm.core.template.TemplateString.wrap;
import static st.orm.core.template.Templates.from;
import static st.orm.core.template.Templates.subquery;
import static st.orm.core.template.impl.ProjectionPaths.tableOf;
import static st.orm.core.template.impl.RecordReflection.getRecordType;
import static st.orm.core.template.impl.RecordReflection.isRecord;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.JoinType;
import st.orm.Metamodel;
import st.orm.Navigable;
import st.orm.Operator;
import st.orm.Order;
import st.orm.PersistenceException;
import st.orm.Ref;
import st.orm.Scrollable;
import st.orm.SqlTemplateException;
import st.orm.Window;
import st.orm.core.spi.PositionFactory;
import st.orm.core.template.Column;
import st.orm.core.template.JoinBuilder;
import st.orm.core.template.Model;
import st.orm.core.template.PredicateBuilder;
import st.orm.core.template.QueryBuilder;
import st.orm.core.template.QueryTemplate;
import st.orm.core.template.SubqueryTemplate;
import st.orm.core.template.TemplateString;
import st.orm.core.template.TypedJoinBuilder;
import st.orm.core.template.WhereBuilder;
import st.orm.core.template.impl.Elements.Expression;
import st.orm.core.template.impl.Elements.ObjectExpression;
import st.orm.core.template.impl.Elements.PositionExpression;
import st.orm.core.template.impl.Elements.PredicateTarget;
import st.orm.core.template.impl.Elements.RankingExpression;
import st.orm.core.template.impl.Elements.SearchExpression;
import st.orm.core.template.impl.Elements.Subquery;
import st.orm.core.template.impl.Elements.SubtypeRows;
import st.orm.core.template.impl.Elements.TableSource;
import st.orm.core.template.impl.Elements.TableTarget;
import st.orm.core.template.impl.Elements.TemplateExpression;
import st.orm.core.template.impl.Elements.TemplateSource;
import st.orm.core.template.impl.Elements.TemplateTarget;
import st.orm.core.template.impl.Elements.Where;
import st.orm.mapping.RecordField;

/**
 * Abstract query builder implementation.
 *
 * @param <T> the type of the table being queried.
 * @param <R> the type of the result.
 * @param <ID> the type of the primary key.
 */
abstract class QueryBuilderImpl<T extends Data, R, ID> extends QueryBuilder<T, R, ID> implements Subqueryable {

    protected final QueryTemplate queryTemplate;
    protected final Class<T> fromType;
    protected final List<Join> join;
    protected final List<Where> where;
    protected final List<TemplateString> groupBy;
    protected final List<TemplateString> having;
    protected final List<TemplateString> orderBy;
    protected final List<String> hints;
    /** How many of the ORDER BY keys rank the rows by a condition, as {@code orderFirst} adds them, at the front. */
    protected final int orderFirstKeys;
    protected final Supplier<Model<T, ID>> modelSupplier;

    protected QueryBuilderImpl(QueryTemplate queryTemplate,
                               Class<T> fromType,
                               List<Join> join,
                               List<Where> where,
                               List<TemplateString> groupBy,
                               List<TemplateString> having,
                               List<TemplateString> orderBy,
                               List<String> hints,
                               int orderFirstKeys,
                               Supplier<Model<T, ID>> modelSupplier) {
        this.queryTemplate = queryTemplate;
        this.fromType = fromType;
        this.join = List.copyOf(join);
        this.where = List.copyOf(where);
        this.groupBy = List.copyOf(groupBy);
        this.having = List.copyOf(having);
        this.orderBy = List.copyOf(orderBy);
        this.hints = List.copyOf(hints);
        this.orderFirstKeys = orderFirstKeys;
        this.modelSupplier = requireNonNull(modelSupplier, "modelSupplier");
    }

    /**
     * Executes the query reading the given columns from its first rows alongside the mapped result, without selecting
     * a column the select list already carries again.
     *
     * @param columns the cursor columns, in the order their values are wanted.
     * @param size the maximum number of rows to return.
     * @return the rows with their cursor values, and whether the result holds more.
     */
    abstract KeyedQuery.Rows<R> getKeyedRows(List<Metamodel<T, ?>> columns, List<TemplateString> expressions, int size);

    @Override
    @SuppressWarnings("unchecked")
    public final Window<R> scroll(Scrollable<T> scrollable) {
        requireNonNull(scrollable, "scrollable");
        // The keys orderFirst added lead the ordering. Each ranks a row 0 or 1, a value the window reads from the row
        // and carries in its position after the values of the sort fields and the key, like a sort field of its own.
        var ranks = orderBy;
        if (orderFirstKeys != ranks.size()) {
            throw new PersistenceException("scroll manages ORDER BY internally; remove explicit orderBy calls. Rows a condition puts first go through orderFirst, which scroll follows.");
        }
        validateKey(scrollable.key());
        for (var order : scrollable.sort()) {
            validateSortField(order.field());
        }
        var orders = scrollable.orders();
        var position = scrollable.position();
        // A window before a row is read in the reversed ordering and turned around, so it comes back in the
        // request's sort order like every other window.
        boolean reverse = position != null && !position.after();
        QueryBuilder<T, R, ID> query = copyWith(queryTemplate, fromType, join, where, groupBy, having, List.of(), hints, 0);
        if (position != null) {
            var values = PositionImpl.of(position).values();
            if (values.size() != orders.size() + ranks.size()) {
                throw new IllegalArgumentException(ranks.isEmpty()
                        ? "A position carries one value per sort field and one for the key: expected %d values, got %d."
                                .formatted(orders.size(), values.size())
                        : "A position carries one value per sort field, one for the key and one per orderFirst: expected %d values, got %d."
                                .formatted(orders.size() + ranks.size(), values.size()));
            }
            query = query.where(wb -> keysetPredicate(wb, ranks, orders, values, reverse));
        }
        for (var rank : ranks) {
            query = ((QueryBuilderImpl<T, R, ID>) query).orderFirstKey(reverse
                    ? TemplateString.combine(rank, TemplateString.of(" DESC"))
                    : rank);
        }
        for (var order : orders) {
            var field = (Metamodel<T, Object>) order.field();
            query = order.descending() ^ reverse ? query.orderByDescending(field) : query.orderBy(field);
        }
        int size = scrollable.size();
        var limited = (QueryBuilderImpl<T, R, ID>) query.limit(size + 1);
        var columns = new ArrayList<Metamodel<T, ?>>(orders.size());
        for (var order : orders) {
            columns.add((Metamodel<T, ?>) order.field());
        }
        var result = limited.getKeyedRows(columns, ranks, size);
        boolean more = result.more();
        var rows = reverse ? result.content().reversed() : result.content();
        List<R> content = rows.stream().map(KeyedQuery.Row::value).toList();
        Scrollable<T> next = null;
        Scrollable<T> previous = null;
        if (!rows.isEmpty()) {
            next = at(scrollable, List.of(rows.getLast().cursor()), true);
            previous = at(scrollable, List.of(rows.getFirst().cursor()), false);
        }
        // The anchor row of a position lies on the side the request continued from, so that side has rows; the
        // other side is decided by the extra row fetched.
        boolean hasNext = reverse || more;
        boolean hasPrevious = reverse ? more : position != null;
        return new Window<>(content, hasNext, hasPrevious, next, previous);
    }

    /**
     * Returns the request positioned after or before a row, from the values the window read from it: one per sort
     * field and one for the key, then the rank of each orderFirst key, which {@link Scrollable#after} does not take.
     */
    private static <T extends Data> Scrollable<T> at(Scrollable<T> scrollable, List<Object> values, boolean after) {
        return new Scrollable<>(scrollable.key(), scrollable.keyDescending(), scrollable.sort(), scrollable.size(),
                PositionFactory.position(values, after));
    }

    /**
     * Builds the keyset predicate for continuing from a row: for each key in precedence, the keys before it equal
     * the row's values and the key itself lies beyond the row's value in its direction, all joined by OR. The ranks
     * of orderFirst keys lead, ascending, compared as the expressions they are; the sort fields and the key follow.
     * Reversing flips every comparison, which reads the rows on the other side of the row.
     *
     * @param values the row's values: one per sort field and one for the key, then one per rank.
     */
    @SuppressWarnings("unchecked")
    private static <T extends Data, R, ID> PredicateBuilder<T, ?, ?> keysetPredicate(WhereBuilder<T, R, ID> wb,
                                                                                    List<TemplateString> ranks,
                                                                                    List<Order> orders,
                                                                                    List<Object> values,
                                                                                    boolean reverse) {
        int keys = ranks.size() + orders.size();
        PredicateBuilder<T, R, ID> chain = null;
        for (int i = 0; i < keys; i++) {
            PredicateBuilder<T, R, ID> term = null;
            for (int j = 0; j < i; j++) {
                var equal = compare(wb, ranks, orders, values, j, "=", EQUALS);
                term = term == null ? equal : term.and(equal);
            }
            boolean descending = (i >= ranks.size() && orders.get(i - ranks.size()).descending()) ^ reverse;
            var beyond = compare(wb, ranks, orders, values, i, descending ? "<" : ">",
                    descending ? LESS_THAN : GREATER_THAN);
            term = term == null ? beyond : term.and(beyond);
            chain = chain == null ? term : chain.or(term);
        }
        return requireNonNull(chain);
    }

    /**
     * Compares the key at the given precedence with the row's value for it: a rank as its expression, a sort field
     * or the key through its operator.
     */
    @SuppressWarnings("unchecked")
    private static <T extends Data, R, ID> PredicateBuilder<T, R, ID> compare(WhereBuilder<T, R, ID> wb,
                                                                             List<TemplateString> ranks,
                                                                             List<Order> orders,
                                                                             List<Object> values,
                                                                             int index,
                                                                             String symbol,
                                                                             Operator operator) {
        if (index < ranks.size()) {
            var value = values.get(orders.size() + index);
            return wb.where(TemplateString.combine(ranks.get(index), TemplateString.of(" " + symbol + " "), wrap(value)));
        }
        int field = index - ranks.size();
        // The value was read from a row, so it is in the column's form already and is compared as it is, without the
        // function a query column names for the values a caller supplies.
        return new PredicateBuilderImpl<>(wrap(new PositionExpression(new ObjectExpression(orders.get(field).field(), operator, new Object[] {values.get(field)}))));
    }

    /**
     * Validates that the key can address a row: it must not allow NULL, because {@code WHERE key > cursor} silently
     * excludes NULL rows, and an inline record key must be buildable from its own columns, because its value is read
     * from the row. A component holding an entity or projection takes that record's columns, which the key's columns
     * are not; a reference component takes its key column and is fine.
     */
    private static <T extends Data> void validateKey(Metamodel.Key<T, ?> key) {
        if (key.isNullable()) {
            throw new PersistenceException(
                    ("Scrolling requires a non-nullable unique key, but '%s' allows NULL values. "
                    + "SQL comparisons with NULL silently exclude rows from the result set. "
                    + "Either make the field non-nullable (or a primitive type), or set "
                    + "@UK(nullsDistinct = false) if the database constraint prevents duplicate NULLs.")
                    .formatted(key.fieldPath()));
        }
        if (key.isInline()) {
            var component = dataComponent(key.fieldType(), "");
            if (component != null) {
                throw new PersistenceException(
                        ("Scrolling by the inline key '%s' reads the key from the row, but its component '%s' holds a "
                        + "%s, which the key's columns cannot rebuild. Reference it as a Ref, or scroll by a "
                        + "single-column key.")
                                .formatted(key.fieldPath(), component.name(), component.type().getSimpleName()));
            }
        }
    }

    /**
     * Returns the first component of the record, searched depth-first, that holds an entity or projection, or
     * {@code null} when every component is a column or a reference.
     */
    private static @Nullable RecordField dataComponent(Class<?> recordType, String prefix) {
        for (var field : getRecordType(recordType).fields()) {
            if (Data.class.isAssignableFrom(field.type())) {
                return field;
            }
            if (isRecord(field.type())) {
                var nested = dataComponent(field.type(), prefix + field.name() + ".");
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    /**
     * Validates that a sort field can position a row: a single column that cannot be NULL.
     */
    private static void validateSortField(Metamodel<?, ?> field) {
        if (field.isInline()) {
            throw new PersistenceException(
                    "Scrolling sorts by columns, but '%s' is an inline record.".formatted(field.fieldPath()));
        }
        if (MetamodelFactory.isNullable(field)) {
            throw new PersistenceException(
                    ("Scrolling requires non-nullable sort fields, but '%s' allows NULL values. "
                    + "SQL comparisons with NULL silently exclude rows from the result set.")
                    .formatted(field.fieldPath()));
        }
    }

    @Override
    protected Optional<Metamodel<T, ?>> getPrimaryKeyMetamodel() {
        return modelSupplier.get().getPrimaryKeyMetamodel().map(metamodel -> metamodel);
    }

    @Override
    protected Class<T> getFromType() {
        return fromType;
    }

    /**
     * Returns a typed query builder for the specified primary key type.
     *
     * @param pkType the primary key type.
     * @return the typed query builder.
     * @param <X> the type of the primary key.
     * @throws PersistenceException if the pk type is not valid.
     * @since 1.14
     */
    @Override
    public <X> QueryBuilder<T, R, X> typedId(Class<X> pkType) {
        requireNonNull(pkType, "pkType");
        Model<T, ID> model = modelSupplier.get();
        if (model.primaryKeyType() != pkType) {
            throw new PersistenceException("Primary key type mismatch: expected %s, got %s.".formatted(model.primaryKeyType().getName(), pkType.getName()));
        }
        //noinspection unchecked
        return (QueryBuilder<T, R, X>) this;
    }

    /**
     * Returns a query builder rooted at the specified type.
     *
     * @param rootType the type this query is rooted at.
     * @return the query builder, rooted at {@code rootType}.
     * @since 1.14
     */
    @Override
    @SuppressWarnings("unchecked")
    public <X extends Data> QueryBuilder<X, R, ID> narrow(Class<X> rootType) {
        requireNonNull(rootType, "rootType");
        if (fromType != rootType) {
            throw new PersistenceException("Root type mismatch: expected %s, got %s.".formatted(fromType.getName(), rootType.getName()));
        }
        return (QueryBuilder<X, R, ID>) this;
    }

    /**
     * Widens the query as a join does, without joining.
     *
     * @return the query builder, accepting paths from any entity in the query.
     * @since 1.14
     */
    @Override
    @SuppressWarnings("unchecked")
    public QueryBuilder<Data, R, ID> widen() {
        return (QueryBuilder<Data, R, ID>) this;
    }

    /**
     * Returns a new query builder instance with the specified parameters.
     *
     * @param queryTemplate the query template.
     * @param fromType the type of the table being queried.
     * @param join the list of joins.
     * @param where the list of where clauses.
     * @param hints the optimizer hints.
     * @return a new query builder.
     */
    abstract QueryBuilder<T, R, ID> copyWith(QueryTemplate queryTemplate,
                                             Class<T> fromType,
                                             List<Join> join,
                                             List<Where> where,
                                             List<TemplateString> groupBy,
                                             List<TemplateString> having,
                                             List<TemplateString> orderBy,
                                             List<String> hints,
                                             int orderFirstKeys);

    /**
     * Adds an optimizer hint to the statement this builder builds.
     *
     * @param hint the hint text, as the database reads it.
     * @return a new query builder.
     * @since 1.15
     */
    @Override
    public QueryBuilder<T, R, ID> hint(String hint) {
        requireNonNull(hint, "hint");
        if (hint.isBlank()) {
            throw new PersistenceException("An optimizer hint cannot be blank.");
        }
        if (hint.contains("*/")) {
            throw new PersistenceException("An optimizer hint must not contain the comment terminator '*/', which would end the comment that carries it: %s".formatted(hint));
        }
        if (hint.indexOf(';') >= 0) {
            throw new PersistenceException("An optimizer hint must not contain a semicolon, which would end the statement: %s".formatted(hint));
        }
        List<String> copy = new ArrayList<>(hints);
        copy.add(hint.strip());
        return copyWith(queryTemplate, fromType, join, where, groupBy, having, orderBy, copy, orderFirstKeys);
    }

    /**
     * Returns the hints as the dialect renders them right after the statement's leading keyword, preceded by a space,
     * or an empty string when the builder has none, the dialect renders them at the end of the statement, or the
     * database has no hint syntax.
     */
    protected final String hintAfterKeyword() {
        if (hints.isEmpty() || !queryTemplate.dialect().applyOptimizerHintAfterKeyword()) {
            return "";
        }
        String rendered = queryTemplate.dialect().optimizerHint(hints);
        return rendered.isEmpty() ? "" : " " + rendered;
    }

    /**
     * Returns the hints as the dialect renders them at the end of the statement, preceded by a line break, or an empty
     * string when the builder has none, the dialect renders them after the leading keyword, or the database has no
     * hint syntax.
     */
    protected final String hintAtEnd() {
        if (hints.isEmpty() || queryTemplate.dialect().applyOptimizerHintAfterKeyword()) {
            return "";
        }
        String rendered = queryTemplate.dialect().optimizerHint(hints);
        return rendered.isEmpty() ? "" : "\n" + rendered;
    }

    /**
     * Returns true to indicate that the query supports joins, false otherwise.
     *
     * @return true if the query supports joins, false otherwise.
     */
    protected abstract boolean supportsJoin();

    /**
     * Returns whether a subquery in the WHERE clause may read the table the statement targets. A semi-join reads it to
     * match the statement's rows through their own columns, which some databases refuse inside an UPDATE or DELETE of
     * that table; there, the rows are matched in the statement itself.
     *
     * @return {@code true} if a subquery may read the statement's table, {@code false} otherwise.
     */
    protected boolean subqueriesMayReadTable() {
        return true;
    }

    /**
     * Refuses an UPDATE or DELETE of a type of a joined inheritance hierarchy, the sealed base type or one of its
     * subtypes: the rows of such a type span the base table and an extension table, and a single statement writes one
     * table.
     *
     * @param operation the statement, {@code "UPDATE"} or {@code "DELETE"}.
     * @throws PersistenceException if the type is part of a joined inheritance hierarchy.
     */
    protected final void refuseJoinedInheritance(String operation) {
        if (modelSupplier.get().isJoinedInheritance() || RecordReflection.findJoinedSealedParent(fromType).isPresent()) {
            throw new PersistenceException("Cannot %s %s through the %s builder: its rows span the tables of a joined inheritance hierarchy, and the statement writes one table."
                    .formatted(operation.toLowerCase(), fromType.getSimpleName(), operation.toLowerCase()));
        }
    }

    /**
     * Returns whether the statement has a condition: a WHERE condition, or a semi-join or anti-join, which filters the
     * rows as one.
     *
     * @return {@code true} if the statement filters its rows, {@code false} otherwise.
     */
    protected final boolean hasCondition() {
        return !where.isEmpty() || join.stream().anyMatch(FilterJoinPlacement::isFilterJoin);
    }

    /**
     * Appends the registered joins and the WHERE clause, with multiple where-conditions AND-ed together, to the
     * given template. A condition is in parentheses only where it may join terms by OR.
     */
    protected final TemplateString appendJoinsAndWhere(TemplateString template) {
        return appendJoinsAndWhere(template, where);
    }

    private TemplateString appendJoinsAndWhere(TemplateString template, List<Where> conditions) {
        var parts = new ArrayList<TemplateString>();
        parts.add(template);
        addJoinsAndWhere(parts, conditions);
        return TemplateString.combine(parts);
    }

    /**
     * Adds the joins and the WHERE clause to the parts of a statement.
     *
     * @param parts the parts of the statement up to its joins.
     * @param conditions the conditions of the WHERE clause.
     */
    protected final void addJoinsAndWhere(List<TemplateString> parts, List<Where> conditions) {
        boolean hasFilterJoin = false;
        for (var it : join) {
            if (FilterJoinPlacement.isFilterJoin(it)) {
                hasFilterJoin = true;
            } else {
                parts.add(wrap(it));
            }
        }
        TemplateString condition = null;
        if (hasFilterJoin) {
            var clauses = new ArrayList<TemplateString>(groupBy.size() + having.size() + orderBy.size());
            clauses.addAll(groupBy);
            clauses.addAll(having);
            clauses.addAll(orderBy);
            // The placement resolves the searches, since a semi-join takes no part where a search leaves out its columns.
            var whereClause = FilterJoinPlacement.where(queryTemplate, tableOf(fromType), join, conditions, clauses, subqueriesMayReadTable());
            // The composed condition is one WHERE element, so a subtype of a single-table hierarchy carries its
            // discriminator in front of it.
            condition = wrap(new Where(new TemplateExpression(whereClause), null));
        } else if (!conditions.isEmpty()) {
            var where = resolveSearches(conditions);
            condition = where.size() == 1
                    ? wrap(where.getFirst())
                    : and(where.stream().map(QueryBuilderImpl::operand).toList());
        }
        if (condition != null) {
            parts.add(TemplateString.of("\nWHERE "));
            parts.add(condition);
        } else if (isSingleTableSubtype() || RecordReflection.isSingleTableEntity(fromType)) {
            // Without a condition, a statement on the table of a single-table hierarchy may still have to select the
            // rows of the subtype it reads.
            parts.add(wrap(new SubtypeRows()));
        }
    }

    /**
     * Returns the condition as an operand of AND, in parentheses where it may join terms by OR.
     */
    private static TemplateString operand(Where where) {
        return where.expression() instanceof TemplateExpression(var ignore, var predicate) && predicate.grouped(true)
                ? TemplateString.combine(TemplateString.of("("), wrap(where), TemplateString.of(")"))
                : wrap(where);
    }

    private static TemplateString and(List<TemplateString> operands) {
        return TemplateString.join("\n  AND ", operands);
    }

    /**
     * Appends the WHERE clause of an UPDATE or DELETE that names the table it writes alone. The conditions on that
     * table are tested on the row itself. The joins and the conditions that reach the rows through other tables go in
     * a subquery that matches the rows by primary key.
     *
     * @param template the statement up to its WHERE clause.
     * @return the statement with its WHERE clause.
     */
    protected final TemplateString appendRowMatch(TemplateString template) {
        var conditions = RowCondition.split(tableOf(fromType), !join.isEmpty(), where);
        if (join.isEmpty() && conditions.related().isEmpty()) {
            return appendJoinsAndWhere(template);
        }
        var select = appendJoinsAndWhere(TemplateString.combine(TemplateString.of("SELECT "), getPrimaryKeyTemplate(),
                TemplateString.raw("\nFROM \0", from(fromType, true))), conditions.related());
        var operands = new ArrayList<TemplateString>();
        if (conditions.row().isEmpty() && isSingleTableSubtype()) {
            // The first condition carries the discriminator of a subtype of a single-table hierarchy.
            operands.add(wrap(new Where(null, null)));
        }
        resolveSearches(conditions.row()).stream().map(QueryBuilderImpl::operand).forEach(operands::add);
        operands.add(TemplateString.combine(TemplateString.of("("), getPrimaryKeyTemplate(), TemplateString.of(") IN ("),
                wrap(subquery(select, false)), TemplateString.of(")")));
        return TemplateString.combine(template, TemplateString.of("\nWHERE "), and(operands));
    }

    /**
     * Returns the primary key columns of the statement's table, each qualified with the table's alias.
     */
    private TemplateString getPrimaryKeyTemplate() {
        return modelSupplier.get().declaredColumns().stream()
                .filter(Column::primaryKey)
                .map(column -> TemplateString.combine(wrap(fromType), TemplateString.of("."),
                        TemplateString.of(column.qualifiedName(queryTemplate.dialect()))))
                .reduce((a, b) -> TemplateString.combine(a, TemplateString.of(", "), b))
                .orElseThrow(() -> new PersistenceException("No primary key found for table: %s.".formatted(fromType.getSimpleName())));
    }

    /**
     * Returns whether the statement's table is a subtype of a single-table hierarchy, whose statements select the
     * subtype's rows by the discriminator their WHERE clause carries.
     */
    protected final boolean isSingleTableSubtype() {
        return RecordReflection.findSingleTableSealedParent(fromType).isPresent();
    }

    /**
     * Returns the WHERE conditions with each search in them resolved, or the conditions themselves when none holds a
     * search.
     */
    private static List<Where> resolveSearches(List<Where> where) {
        List<Where> resolved = null;
        for (int i = 0; i < where.size(); i++) {
            var condition = where.get(i);
            if (condition.expression() instanceof TemplateExpression(var ignore, var predicate)
                    && predicate != null && PredicateNode.holdsSearch(predicate)) {
                if (resolved == null) {
                    resolved = new ArrayList<>(where);
                }
                var node = PredicateNode.resolve(predicate);
                resolved.set(i, new Where(new TemplateExpression(node.toTemplate(), node), condition.bindVars()));
            }
        }
        return resolved == null ? where : resolved;
    }

    /**
     * Resolving a reference selects the referenced table's columns into the row that holds the reference, which only a
     * statement that selects rows can do.
     */
    @Override
    public QueryBuilder<T, R, ID> fetch(List<? extends Navigable<T, ? extends Data>> paths) {
        throw new PersistenceException("Cannot resolve references for this query: only a select carries the referenced record back into the row that holds the reference.");
    }

    /**
     * Returns a new query builder instance with the specified {@code join} added to the list of joins.
     *
     * @param join the join to add.
     * @return a new query builder.
     */
    @SuppressWarnings("unchecked")
    private QueryBuilder<Data, R, ID> addJoin(Join join) {
        if (join.source() instanceof TableSource(var table) && !(join.type() instanceof FilterJoinType)) {
            // The rows of a semi-join or anti-join are those of a query of its own, in which the table has its own place.
            String message;
            try {
                message = ProjectionPaths.validateNamed(table, fromType, true);
            } catch (SqlTemplateException e) {
                throw new PersistenceException(e);
            }
            if (!message.isEmpty()) {
                throw new PersistenceException(message);
            }
        }
        var added = ProjectionPaths.atSource(join);
        FilterJoinPlacement.verify(queryTemplate, tableOf(fromType), this.join, added);
        List<Join> copy = new ArrayList<>(this.join);
        copy.add(added);
        return (QueryBuilder<Data, R, ID>) copyWith(queryTemplate, fromType, copy, where, groupBy, having, orderBy, hints, orderFirstKeys);
    }

    /**
     * Returns the factory this query builds its subqueries with.
     *
     * @return the subquery factory for this query.
     * @since 1.13
     */
    @Override
    public SubqueryTemplate subqueryTemplate() {
        return queryTemplate;
    }

    /**
     * Returns a new query builder instance with the specified {@code where} added to the list of where clauses.
     *
     * @param where the where clause to add.
     * @return a new query builder.
     */
    private QueryBuilder<T, R, ID> addWhere(Where where) {
        List<Where> copy = new ArrayList<>(this.where);
        copy.add(where);
        return copyWith(queryTemplate, fromType, join, copy, groupBy, having, orderBy, hints, orderFirstKeys);
    }

    /**
     * Returns a new query builder with the condition added to its WHERE clause, keeping the condition's structure.
     *
     * @param condition the condition to add.
     * @return a new query builder.
     */
    QueryBuilderImpl<T, R, ID> withCondition(PredicateNode condition) {
        return (QueryBuilderImpl<T, R, ID>) addWhere(new Where(new TemplateExpression(condition.toTemplate(), condition), null));
    }

    /**
     * Adds an ORDER BY clause to the query using a string template. Multiple calls to this method append additional
     * columns to the ORDER BY clause.
     *
     * @param template the template to order by.
     * @return the query builder.
     * @since 1.2
     */
    public QueryBuilder<T, R, ID> orderBy(TemplateString template) {
        List<TemplateString> copy = new ArrayList<>(orderBy);
        copy.add(template);
        return copyWith(queryTemplate, fromType, join, where, groupBy, having, copy, hints, orderFirstKeys);
    }

    /**
     * Adds an ORDER BY key that ranks the rows by a condition, counted as one {@code orderFirst} added.
     */
    private QueryBuilder<T, R, ID> orderFirstKey(TemplateString key) {
        List<TemplateString> copy = new ArrayList<>(orderBy);
        copy.add(key);
        return copyWith(queryTemplate, fromType, join, where, groupBy, having, copy, hints, orderFirstKeys + 1);
    }

    @Override
    public QueryBuilder<T, R, ID> orderFirst(PredicateBuilder<? extends T, ?, ?> predicate) {
        requireNonNull(predicate, "predicate");
        // A search without a word to match, as an empty search box gives one, and a list without values tell no row
        // from another, so a predicate either decides adds no key: the keys around it order the rows, and the
        // ORDER BY clause holds no constant, which not every database accepts there.
        if (PredicateNode.constant(((PredicateBuilderImpl<?, ?, ?>) predicate).node()) != null) {
            return this;
        }
        return orderFirstKey(TemplateString.combine(TemplateString.of("CASE WHEN "),
                ranking(((PredicateBuilderImpl<?, ?, ?>) predicate).asTemplate()), TemplateString.of(" THEN 0 ELSE 1 END")));
    }

    /**
     * Refuses a predicate that holds a search or a suggestion where the query neither filters nor ranks its rows by
     * it. A search is what a user typed to find rows: {@code where} and the condition of a semi-join or anti-join
     * filter the rows by it, and {@code orderFirst} ranks the rows found.
     */
    private static void refuseSearch(PredicateNode node, String clause, String fix) {
        if (PredicateNode.holdsSearch(node)) {
            throw new PersistenceException("%s takes no search or suggest, which filter the query's rows by what a user typed. %s"
                    .formatted(clause, fix));
        }
    }

    /**
     * Returns the condition with its comparisons marked as ranking the rows rather than selecting them, so they ask no
     * index for their columns.
     */
    private static TemplateString ranking(TemplateString condition) {
        var values = condition.values();
        var ranked = new ArrayList<Object>(values.size());
        boolean changed = false;
        for (var value : values) {
            // A predicate carries its comparisons as object expressions and the words of a search as search
            // expressions; the rest of its values render as they are.
            switch (value) {
                case ObjectExpression expression -> {
                    ranked.add(new RankingExpression(expression));
                    changed = true;
                }
                case SearchExpression(var match, var word, var ignore) -> {
                    ranked.add(new SearchExpression(match, word, true));
                    changed = true;
                }
                case null, default -> ranked.add(value);
            }
        }
        return changed ? TemplateString.of(condition.fragments(), ranked) : condition;
    }

    @Override
    public QueryBuilder<T, R, ID> orderFirst(Function<WhereBuilder<T, R, ID>, PredicateBuilder<T, ?, ?>> predicate) {
        requireNonNull(predicate, "predicate");
        return orderFirst(predicate.apply(new WhereBuilderImpl<>(this)));
    }

    /**
     * Returns {@code true} if an ORDER BY key of this query builder ranks the rows by a condition, as
     * {@code orderFirst} adds one.
     */
    protected final boolean hasOrderFirst() {
        return orderFirstKeys > 0;
    }

    /**
     * Adds a GROUP BY clause to the query using a string template. Multiple calls to this method append additional
     * columns to the GROUP BY clause.
     *
     * @param template the template to group by.
     * @return the query builder.
     * @since 1.2
     */
    public QueryBuilder<T, R, ID> groupBy(TemplateString template) {
        List<TemplateString> copy = new ArrayList<>(groupBy);
        copy.add(template);
        return copyWith(queryTemplate, fromType, join, where, copy, having, orderBy, hints, orderFirstKeys);
    }

    /**
     * Adds a HAVING clause to the query using the specified expression. Multiple calls to this method are combined
     * using AND.
     *
     * @param template the expression to add.
     * @return the query builder.
     * @since 1.2
     */
    public QueryBuilder<T, R, ID> having(TemplateString template) {
        List<TemplateString> copy = new ArrayList<>(having);
        copy.add(template);
        return copyWith(queryTemplate, fromType, join, where, groupBy, copy, orderBy, hints, orderFirstKeys);
    }

    @Override
    public QueryBuilder<T, R, ID> havingExists(QueryBuilder<?, ?, ?> subquery) {
        return having(TemplateString.raw("EXISTS (\0)", existsSubquery(subquery)));
    }

    @Override
    public QueryBuilder<T, R, ID> havingNotExists(QueryBuilder<?, ?, ?> subquery) {
        return having(TemplateString.raw("NOT EXISTS (\0)", existsSubquery(subquery)));
    }

    /**
     * Returns the subquery of an existence test as a correlated subquery element, selecting a constant where the
     * query selects a record's columns.
     *
     * @param subquery the query to test for existence.
     * @return the subquery element, or the query itself when it does not render as a subquery.
     */
    static Object existsSubquery(QueryBuilder<?, ?, ?> subquery) {
        return subquery instanceof Subqueryable subqueryable
                ? new Subquery(subqueryable.getExistsSubquery(), true)
                : subquery;
    }

    /**
     * Returns {@code true} if any ORDER BY columns have been added to this query builder.
     *
     * @return {@code true} if ORDER BY columns are present, {@code false} otherwise.
     * @since 1.9
     */
    public boolean hasOrderBy() {
        return !orderBy.isEmpty();
    }

    /**
     * Adds a cross join to the query.
     *
     * @param relation the relation to join.
     * @return the query builder.
     */
    @Override
    public QueryBuilder<Data, R, ID> crossJoin(Class<? extends Data> relation) {
        return join(cross(), relation, "").on(TemplateString.EMPTY);
    }

    /**
     * Adds an inner join to the query.
     *
     * @param relation the relation to join.
     * @return the query builder.
     */
    @Override
    public TypedJoinBuilder<T, R, ID> innerJoin(Class<? extends Data> relation) {
        return join(inner(), relation, "");
    }

    /**
     * Adds a left join to the query.
     *
     * @param relation the relation to join.
     * @return the query builder.
     */
    @Override
    public TypedJoinBuilder<T, R, ID> leftJoin(Class<? extends Data> relation) {
        return join(left(), relation, "");
    }

    /**
     * Adds a right join to the query.
     *
     * @param relation the relation to join.
     * @return the query builder.
     */
    @Override
    public TypedJoinBuilder<T, R, ID> rightJoin(Class<? extends Data> relation) {
        return join(right(), relation, "");
    }

    /**
     * Adds a semi-join to the query: the query keeps the rows that have a related row in the given table matching the
     * conditions that name it.
     *
     * @param relation the relation to filter by.
     * @return the join builder.
     * @since 1.16
     */
    @Override
    public TypedJoinBuilder<T, R, ID> semiJoin(Class<? extends Data> relation) {
        return join(FilterJoinType.SEMI, relation, "");
    }

    /**
     * Adds an anti-join to the query: the query keeps the rows that have no related row in the given table matching
     * the condition stated on the join.
     *
     * @param relation the relation to filter by.
     * @return the join builder.
     * @since 1.16
     */
    @Override
    public TypedJoinBuilder<T, R, ID> antiJoin(Class<? extends Data> relation) {
        return join(FilterJoinType.ANTI, relation, "");
    }

    /**
     * Adds a join of the specified type to the query using a template.
     *
     * @param type the join type.
     * @param template the template to join.
     * @param alias the alias to use for the joined relation.
     * @return the query builder.
     */
    @Override
    public JoinBuilder<T, R, ID> join(JoinType type, TemplateString template, String alias) {
        requireNonNull(type, "type");
        requireNonNull(type, "template");
        requireNonNull(alias, "alias");
        return onTemplate -> addJoin(new Join(new TemplateSource(template), alias, new TemplateTarget(onTemplate), type));
    }

    /**
     * Adds a join of the specified type to the query using a subquery.
     *
     * @param type the join type.
     * @param subquery the subquery to join.
     * @param alias the alias to use for the joined relation.
     * @return the query builder.
     */
    @Override
    public JoinBuilder<T, R, ID> join(JoinType type, QueryBuilder<?, ?, ?> subquery, String alias) {
        requireNonNull(type, "type");
        requireNonNull(type, "subquery");
        requireNonNull(alias, "alias");
        return onTemplate -> addJoin(new Join(new TemplateSource(wrap(subquery)), alias, new TemplateTarget(onTemplate), type));
    }

    /**
     * Adds a cross join to the query.
     *
     * @param template the template to join.
     * @return the query builder.
     */
    @Override
    public QueryBuilder<Data, R, ID> crossJoin(TemplateString template) {
        return join(cross(), template, "").on(TemplateString.EMPTY);
    }

    /**
     * Adds an inner join to the query.
     *
     * @param template the template to join.
     * @param alias the alias to use for the joined relation.
     * @return the query builder.
     */
    @Override
    public JoinBuilder<T, R, ID> innerJoin(TemplateString template, String alias) {
        return join(inner(), template, alias);
    }

    /**
     * Adds a left join to the query.
     *
     * @param template the template to join.
     * @param alias the alias to use for the joined relation.
     * @return the query builder.
     */
    @Override
    public JoinBuilder<T, R, ID> leftJoin(TemplateString template, String alias) {
        return join(left(), template, alias);
    }

    /**
     * Adds a right join to the query.
     *
     * @param template the template to join.
     * @param alias the alias to use for the joined relation.
     * @return the query builder.
     */
    @Override
    public JoinBuilder<T, R, ID> rightJoin(TemplateString template, String alias) {
        return join(right(), template, alias);
    }

    /**
     * Adds a join of the specified type to the query.
     *
     * @param type the type of the join (e.g., INNER, LEFT, RIGHT).
     * @param relation the relation to join.
     * @param alias the alias to use for the joined relation.
     * @return the query builder.
     */
    @Override
    public TypedJoinBuilder<T, R, ID> join(JoinType type, Class<? extends Data> relation, String alias) {
        // A semi-join or anti-join renders in the WHERE clause, so it needs no join support.
        if (!supportsJoin() && !(type instanceof FilterJoinType)) {
            throw new UnsupportedOperationException("Joins are not supported in this query.");
        }
        requireNonNull(type, "type");
        requireNonNull(relation, "relation");
        requireNonNull(alias, "alias");
        return new TypedJoinBuilder<>() {
            @Override
            public QueryBuilder<Data, R, ID> on(Class<? extends Data> onRelation) {
                return addJoin(new Join(new TableSource(relation), alias, new TableTarget(onRelation), type));
            }

            @Override
            public QueryBuilder<Data, R, ID> on(Class<? extends Data> onRelation,
                                                Function<WhereBuilder<Data, R, ID>, PredicateBuilder<Data, ?, ?>> condition) {
                requireNonNull(onRelation, "onRelation");
                requireNonNull(condition, "condition");
                var node = node(condition);
                refuseSearchInJoin(node);
                return addJoin(new Join(new TableSource(relation), alias, new TableTarget(onRelation, null, null, node), type));
            }

            @Override
            public QueryBuilder<Data, R, ID> on(Function<WhereBuilder<Data, R, ID>, PredicateBuilder<Data, ?, ?>> predicate) {
                requireNonNull(predicate, "predicate");
                var node = node(predicate);
                refuseSearchInJoin(node);
                var resolved = JoinKeys.resolve(queryTemplate, tableOf(relation), tableOf(fromType), node);
                if (resolved.keys() == null) {
                    if (type instanceof FilterJoinType filterJoinType) {
                        throw new PersistenceException("%1$s(%2$s): the predicate equates no key of %2$s with a key of another table, so it relates %2$s to no row of the query. State the relation as a key comparison: on(%2$s_.<key>.id eq <Table>_.id), or on(%2$s_.<key> eq <Table>_.<key>) where both keys reference one table."
                                .formatted(filterJoinType.method(), relation.getSimpleName()));
                    }
                    return addJoin(new Join(new TableSource(relation), alias, new PredicateTarget(node), type));
                }
                var keys = resolved.keys();
                var target = new TableTarget(keys.table(), keys.sourceKey(), keys.targetKey(), resolved.condition());
                return addJoin(new Join(new TableSource(relation), alias, target, type));
            }

            @SuppressWarnings("unchecked")
            /**
             * Refuses a search in the condition of a join that adds rows. A semi-join or anti-join filters the query's
             * rows by its condition, and resolves a search in it as {@code where} does.
             */
            private void refuseSearchInJoin(PredicateNode node) {
                if (!(type instanceof FilterJoinType)) {
                    refuseSearch(node, "A join condition", "Use them in where, or in the condition of a semiJoin or antiJoin.");
                }
            }

            private PredicateNode node(Function<WhereBuilder<Data, R, ID>, PredicateBuilder<Data, ?, ?>> condition) {
                var whereBuilder = new WhereBuilderImpl<>((QueryBuilderImpl<Data, R, ID>) widen());
                return ((PredicateBuilderImpl<?, ?, ?>) condition.apply(whereBuilder)).node();
            }

            @Override
            public QueryBuilder<Data, R, ID> on(TemplateString onTemplate) {
                if (type instanceof FilterJoinType filterJoinType) {
                    throw new PersistenceException("%s(%s) relates the tables through their foreign key, so it takes the table to join on, on(%s.class), or a predicate equating the keys."
                            .formatted(filterJoinType.method(), relation.getSimpleName(), fromType.getSimpleName()));
                }
                return addJoin(new Join(new TableSource(relation), alias, new TemplateTarget(onTemplate), type));
            }
        };
    }

    // Define the raw templates
    private static final TemplateString RAW_AND = TemplateString.of(" AND ");
    private static final TemplateString RAW_OR = TemplateString.of(" OR ");
    private static final TemplateString RAW_OPEN = TemplateString.of("(");
    private static final TemplateString RAW_CLOSE = TemplateString.of(")");

    /**
     * An immutable predicate: combining it with another returns a new predicate and leaves both operands unchanged, so
     * a predicate kept in a variable can be combined more than once.
     */
    static class PredicateBuilderImpl<TX extends Data, RX, IDX> implements PredicateBuilder<TX, RX, IDX> {
        private final List<TemplateString> templates;
        private final boolean safe;
        /** The operator joining the terms at the top level, or {@code null} for a single term. */
        private final @Nullable TemplateString operator;
        /** The boolean structure of the predicate, which a query with a semi-join or anti-join places by its terms. */
        private final PredicateNode node;

        PredicateBuilderImpl(TemplateString template) {
            this(template, true);
        }

        PredicateBuilderImpl(TemplateString template, boolean safe) {
            this(List.of(requireNonNull(template, "template")), safe, null, new PredicateNode.Term(template, safe));
        }

        /**
         * Creates a predicate from its structure, rendered as one template that is grouped in parentheses wherever it
         * is combined.
         */
        PredicateBuilderImpl(PredicateNode node) {
            this(List.of(node.toTemplate()), false, null, node);
        }

        private PredicateBuilderImpl(List<TemplateString> templates,
                                     boolean safe,
                                     @Nullable TemplateString operator,
                                     PredicateNode node) {
            this.templates = templates;
            this.safe = safe;
            this.operator = operator;
            this.node = node;
        }

        @Override
        public PredicateBuilder<TX, RX, IDX> and(PredicateBuilder<? extends TX, ?, ?> predicate) {
            var other = ((PredicateBuilderImpl<?, ?, ?>) predicate).node;
            return combineWith(RAW_AND, operand(RAW_AND, predicate), PredicateNode.and(List.of(node, other)));
        }

        @Override
        public PredicateBuilder<TX, RX, IDX> and(TemplateString template) {
            // Always wrap a template in parentheses as we don't know if it's a single expression or a complex one.
            return combineWith(RAW_AND, combine(RAW_OPEN, template, RAW_CLOSE),
                    PredicateNode.and(List.of(node, new PredicateNode.Term(template, false))));
        }

        @Override
        public PredicateBuilder<TX, RX, IDX> or(PredicateBuilder<? extends TX, ?, ?> predicate) {
            var other = ((PredicateBuilderImpl<?, ?, ?>) predicate).node;
            return combineWith(RAW_OR, operand(RAW_OR, predicate), PredicateNode.or(List.of(node, other)));
        }

        @Override
        public PredicateBuilder<TX, RX, IDX> or(TemplateString template) {
            return combineWith(RAW_OR, combine(RAW_OPEN, template, RAW_CLOSE),
                    PredicateNode.or(List.of(node, new PredicateNode.Term(template, false))));
        }

        /**
         * Returns the predicate marked to be matched on its own: on a semi-joined table, its comparisons are answered
         * by a related row of their own. It renders as the predicate does.
         */
        PredicateBuilderImpl<TX, RX, IDX> scope() {
            return new PredicateBuilderImpl<>(templates, safe, operator, new PredicateNode.Scope(node));
        }

        /**
         * Returns the boolean structure of the predicate.
         */
        PredicateNode node() {
            return node;
        }

        /**
         * Returns the predicate as the right-hand operand of a combination under the given operator, in parentheses
         * when it joins its terms with another operator or is a single template that may hold several terms.
         */
        private static TemplateString operand(TemplateString operator, PredicateBuilder<?, ?, ?> predicate) {
            var other = (PredicateBuilderImpl<?, ?, ?>) predicate;
            assert !other.templates.isEmpty();
            boolean group = other.templates.size() == 1 ? !other.safe : operator != other.operator;
            if (!group) {
                return other.templates.size() == 1 ? other.templates.getFirst() : combine(other.templates);
            }
            var wrap = new ArrayList<TemplateString>(other.templates.size() + 2);
            wrap.add(RAW_OPEN);
            wrap.addAll(other.templates);
            wrap.add(RAW_CLOSE);
            return combine(wrap);
        }

        /**
         * Returns a new predicate joining this one and the operand. This predicate is grouped in parentheses when the
         * operator differs from the one joining its own terms, so {@code (a or b) and c} renders as written, and when
         * it is a single template that may hold several terms.
         */
        private PredicateBuilderImpl<TX, RX, IDX> combineWith(TemplateString operator, TemplateString operand, PredicateNode combined) {
            boolean group = templates.size() == 1 ? !safe : operator != this.operator;
            var parts = new ArrayList<TemplateString>(templates.size() + 4);
            if (group) {
                parts.add(RAW_OPEN);
            }
            parts.addAll(templates);
            if (group) {
                parts.add(RAW_CLOSE);
            }
            parts.add(operator);
            parts.add(operand);
            return new PredicateBuilderImpl<>(parts, true, operator, combined);
        }

        /**
         * Returns the predicate as a single template, for a clause that carries its conditions as templates rather
         * than as {@link Where} elements.
         */
        private TemplateString asTemplate() {
            return combine(templates);
        }
    }

    static class WhereBuilderImpl<TX extends Data, RX, IDX> extends WhereBuilder<TX, RX, IDX> {
        private final QueryBuilderImpl<TX, RX, IDX> queryBuilder;

        WhereBuilderImpl(QueryBuilderImpl<TX, RX, IDX> queryBuilder) {
            this.queryBuilder = queryBuilder;
        }

        @Override
        public <F extends Data> QueryBuilder<F, ?, ?> subquery(Class<F> fromType, TemplateString template) {
            return queryBuilder.queryTemplate.subquery(fromType, template);
        }

        @Override
        public PredicateBuilder<TX, RX, IDX> exists(QueryBuilder<?, ?, ?> subquery) {
            return new PredicateBuilderImpl<>(TemplateString.raw("EXISTS (\0)", existsSubquery(subquery)));
        }

        @Override
        public PredicateBuilder<TX, RX, IDX> notExists(QueryBuilder<?, ?, ?> subquery) {
            return new PredicateBuilderImpl<>(TemplateString.raw("NOT EXISTS (\0)", existsSubquery(subquery)));
        }

        /**
         * Returns the root primary-key metamodel to pin on id/ref predicates, or {@code null} when the model has no
         * single primary-key path. Pinning lets binding resolve the target column directly instead of re-deriving it
         * from the value's runtime type on every execution; passing {@code null} falls back to that derivation, so the
         * behavior is identical to the unpinned path for models without a primary key.
         */
        @Nullable
        private Metamodel<?, ?> primaryKeyMetamodel() {
            return queryBuilder.modelSupplier.get().getPrimaryKeyMetamodel().orElse(null);
        }

        @Override
        public PredicateBuilder<TX, RX, IDX> whereId(IDX id) {
            // whereId targets the root primary key by contract, so pin its metamodel.
            return new PredicateBuilderImpl<>(wrap(new ObjectExpression(primaryKeyMetamodel(), EQUALS, id)));
        }

        @Override
        public PredicateBuilder<TX, RX, IDX> whereRef(Ref<TX> ref) {
            // A ref to the root entity resolves to its primary key, so pin the primary-key metamodel.
            return new PredicateBuilderImpl<>(wrap(new ObjectExpression(primaryKeyMetamodel(), EQUALS, ref)));
        }

        @Override
        public PredicateBuilder<TX, RX, IDX> where(TX record) {
            return new PredicateBuilderImpl<>(wrap(new ObjectExpression(EQUALS, record)));
        }

        @Override
        public PredicateBuilder<TX, RX, IDX> whereId(Iterable<? extends IDX> it) {
            // whereId targets the root primary key by contract, so pin its metamodel.
            return new PredicateBuilderImpl<>(wrap(new ObjectExpression(primaryKeyMetamodel(), IN, it)));
        }

        @Override
        public PredicateBuilder<TX, RX, IDX> whereRef(Iterable<? extends Ref<TX>> it) {
            // Refs to the root entity resolve to its primary key, so pin the primary-key metamodel.
            return new PredicateBuilderImpl<>(wrap(new ObjectExpression(primaryKeyMetamodel(), IN, it)));
        }

        @Override
        public PredicateBuilder<TX, RX, IDX> where(Iterable<? extends TX> it) {
            return new PredicateBuilderImpl<>(wrap(new ObjectExpression(IN, it)));
        }

        @Override
        public PredicateBuilder<TX, RX, IDX> where(TemplateString template) {
            return new PredicateBuilderImpl<>(template, false);
        }

        private Object unwrap(TemplateString template) {
            if (template.fragments().equals(List.of("", ""))) {
                return template.values().getFirst();
            }
            return null;
        }

        private QueryBuilder<TX, RX, IDX> build(PredicateBuilderImpl<?, ?, ?> predicate) {
            var template = predicate.asTemplate();
            Where where;
            // A search keeps its structure, since its words are resolved for the dialect when the query is built.
            if (!PredicateNode.holdsSearch(predicate.node()) && unwrap(template) instanceof Expression expression) {
                where = new Where(expression, null);
            } else {
                where = new Where(new TemplateExpression(template, predicate.node()), null);
            }
            return queryBuilder.addWhere(where);
        }
    }

    /**
     * Adds a WHERE clause to the query using a {@link WhereBuilder}.
     *
     * @param predicate the predicate to add.
     * @return the query builder.
     */
    @Override
    public QueryBuilder<T, R, ID> where(Function<WhereBuilder<T, R, ID>, PredicateBuilder<T, ?, ?>> predicate) {
        requireNonNull(predicate, "predicate");
        var whereBuilder = new WhereBuilderImpl<>(this);
        return whereBuilder.build((PredicateBuilderImpl<?, ?, ?>) predicate.apply(whereBuilder));
    }

    /**
     * Adds a HAVING clause to the query for the specified predicate.
     *
     * @param predicate the predicate to add.
     * @return the query builder.
     * @since 1.13
     */
    @Override
    public QueryBuilder<T, R, ID> having(PredicateBuilder<? extends T, ?, ?> predicate) {
        return addHaving(predicate);
    }

    /**
     * Appends the predicate to the HAVING clause, which carries its conditions as templates rather than as
     * {@code Where} elements.
     */
    private QueryBuilder<T, R, ID> addHaving(PredicateBuilder<?, ?, ?> predicate) {
        requireNonNull(predicate, "predicate");
        refuseSearch(((PredicateBuilderImpl<?, ?, ?>) predicate).node(), "having", "Use them in where.");
        return having(((PredicateBuilderImpl<?, ?, ?>) predicate).asTemplate());
    }
}
