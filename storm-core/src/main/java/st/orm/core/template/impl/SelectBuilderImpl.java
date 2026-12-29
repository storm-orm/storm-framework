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
import static java.util.stream.Collectors.joining;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IN;
import static st.orm.SelectMode.NESTED;
import static st.orm.SelectMode.PK;
import static st.orm.core.template.TemplateString.wrap;
import static st.orm.core.template.Templates.from;
import static st.orm.core.template.Templates.select;
import static st.orm.core.template.impl.ExceptionHelper.getExceptionTransformer;
import static st.orm.core.template.impl.LinkJoinType.LINK;
import static st.orm.core.template.impl.ProjectionPaths.tableOf;
import static st.orm.core.template.impl.RecordReflection.findRecordFields;
import static st.orm.core.template.impl.RecordReflection.getFkFields;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.DefaultJoinType;
import st.orm.Metamodel;
import st.orm.Navigable;
import st.orm.NoResultException;
import st.orm.NonUniqueResultException;
import st.orm.PersistenceException;
import st.orm.Ref;
import st.orm.Slice;
import st.orm.SqlTemplateException;
import st.orm.core.template.Model;
import st.orm.core.template.Query;
import st.orm.core.template.QueryBuilder;
import st.orm.core.template.QueryPlan;
import st.orm.core.template.QueryTemplate;
import st.orm.core.template.TemplateString;
import st.orm.core.template.impl.Elements.Columns;
import st.orm.core.template.impl.Elements.Cursor;
import st.orm.core.template.impl.Elements.DerivedSelect;
import st.orm.core.template.impl.Elements.Fetch;
import st.orm.core.template.impl.Elements.JoinedTables;
import st.orm.core.template.impl.Elements.ObjectExpression;
import st.orm.core.template.impl.Elements.Select;
import st.orm.core.template.impl.Elements.TableSource;
import st.orm.core.template.impl.Elements.TableTarget;
import st.orm.core.template.impl.Elements.Where;
import st.orm.core.template.impl.JoinedLists.SortKey;
import st.orm.core.template.impl.ProjectionLists.ProjectionList;
import st.orm.spi.SqlOperation;

/**
 * A query builder for SELECT queries.
 *
 * @param <T> the type of the table being queried.
 * @param <R> the type of the result.
 * @param <ID> the type of the primary key.
 */
public class SelectBuilderImpl<T extends Data, R, ID> extends QueryBuilderImpl<T, R, ID> {
    private final TemplateString forLock;
    private final TemplateString selectTemplate;
    private final Class<R> selectType;
    private final boolean distinct;
    private final @Nullable Integer limit;
    private final @Nullable Integer offset;
    private final boolean subquery;
    private final @Nullable Class<? extends Data> refType;
    private final @Nullable Class<?> pkType;
    private final FetchPlan fetchPlan;

    public SelectBuilderImpl(QueryTemplate queryTemplate,
                             Class<T> fromType,
                             Class<R> selectType,
                             TemplateString selectTemplate,
                             boolean subquery,
                             Supplier<Model<T, ID>> modelSupplier) {
        this(queryTemplate, fromType, selectType, false, List.of(), List.of(), null, null, TemplateString.EMPTY, selectTemplate, List.of(), List.of(), List.of(), List.of(), 0, subquery, null, null, FetchPlan.NONE, modelSupplier);
    }

    public SelectBuilderImpl(QueryTemplate queryTemplate,
                             Class<T> fromType,
                             Class<? extends Data> refType,
                             Class<?> pkType,
                             Supplier<Model<T, ID>> modelSupplier) {
        //noinspection unchecked
        this(queryTemplate, fromType, (Class<R>) Ref.class, false, List.of(), List.of(), null, null, TemplateString.EMPTY, wrap(select(refType, PK)), List.of(), List.of(), List.of(), List.of(), 0, false, requireNonNull(refType), requireNonNull(pkType), FetchPlan.NONE, modelSupplier);
    }

    private SelectBuilderImpl(QueryTemplate ormTemplate,
                              Class<T> fromType,
                              Class<R> selectType,
                              boolean distinct,
                              List<Join> join,
                              List<Where> where,
                              @Nullable Integer limit,
                              @Nullable Integer offset,
                              TemplateString forLock,
                              TemplateString selectTemplate,
                              List<TemplateString> groupBy,
                              List<TemplateString> having,
                              List<TemplateString> orderBy,
                              List<String> hints,
                              int orderFirstKeys,
                              boolean subquery,
                              @Nullable Class<? extends Data> refType,
                              @Nullable Class<?> pkType,
                              FetchPlan fetchPlan,
                              Supplier<Model<T, ID>> modelSupplier) {
        super(ormTemplate, fromType, join, where, groupBy, having, orderBy, hints, orderFirstKeys, modelSupplier);
        this.forLock = forLock;
        this.selectType = selectType;
        this.distinct = distinct;
        this.selectTemplate = selectTemplate;
        this.limit = limit;
        this.offset = offset;
        this.subquery = subquery;
        this.refType = refType;
        this.pkType = pkType;
        this.fetchPlan = fetchPlan;
    }

    /**
     * Returns a query builder that does not require a WHERE clause for UPDATE and DELETE queries.
     *
     * <p>This method is used to prevent accidental updates or deletions of all records in a table when a WHERE clause
     * is not provided.</p>
     *
     * @since 1.2
     */
    @Override
    public QueryBuilder<T, R, ID> unsafe() {
        return this;
    }

    @Override
    public <V> QueryBuilder<T, R, ID> set(Metamodel<? extends T, V> field, @Nullable V value) {
        throw new PersistenceException("Cannot use SET in a SELECT query.");
    }

    @Override
    public <V extends Data> QueryBuilder<T, R, ID> set(Metamodel<? extends T, V> field, Ref<V> ref) {
        throw new PersistenceException("Cannot use SET in a SELECT query.");
    }

    @Override
    public QueryBuilder<T, R, ID> set(Metamodel<? extends T, ?> field, TemplateString template) {
        throw new PersistenceException("Cannot use SET in a SELECT query.");
    }

    /**
     * Returns a new query builder instance with the specified parameters.
     *
     * @param queryTemplate the query template.
     * @param fromType the type of the table being queried.
     * @param join the list of joins.
     * @param where the list of where clauses.
     * @return a new query builder.
     */
    @Override
    QueryBuilder<T, R, ID> copyWith(QueryTemplate queryTemplate,
                                    Class<T> fromType,
                                    List<Join> join,
                                    List<Where> where,
                                    List<TemplateString> groupBy,
                                    List<TemplateString> having,
                                    List<TemplateString> orderBy,
                                    List<String> hints,
                                    int orderFirstKeys) {
        return new SelectBuilderImpl<>(queryTemplate, fromType, selectType, distinct, join, where, limit, offset, forLock,
                selectTemplate, groupBy, having, orderBy, hints, orderFirstKeys, subquery, refType, pkType, fetchPlan, modelSupplier);
    }

    /**
     * Returns true to indicate that the query supports joins, false otherwise.
     *
     * @return true if the query supports joins, false otherwise.
     */
    @Override
    protected boolean supportsJoin() {
        return true;
    }

    /**
     * Marks the current query as a distinct query.
     *
     * @return the query builder.
     */
    @Override
    public QueryBuilder<T, R, ID> distinct() {
        return new SelectBuilderImpl<>(queryTemplate, fromType, selectType, true, join, where, limit, offset, forLock,
                selectTemplate, groupBy, having, orderBy, hints, orderFirstKeys, subquery, refType, pkType, fetchPlan, modelSupplier);
    }

    /**
     * Resolves the references at the specified field paths as part of this query.
     *
     * <p>The paths are validated here rather than at execution, so a path that names something the query cannot
     * resolve is reported where it was written. Paths accumulate across calls.</p>
     *
     * @param paths the field paths of the references to resolve, relative to the selected type.
     * @return the query builder.
     * @since 1.13
     */
    @Override
    public QueryBuilder<T, R, ID> fetch(List<? extends Navigable<T, ? extends Data>> paths) {
        if (subquery) {
            throw new PersistenceException("Cannot resolve references in a subquery: a subquery selects columns, not records.");
        }
        if (refType != null) {
            throw new PersistenceException("Cannot resolve references for a ref result: the query selects primary keys, and the records they identify are what a ref defers. Select the record itself to resolve references within it.");
        }
        if (selectType != fromType) {
            throw new PersistenceException("Cannot resolve references for %s: the paths name references of %s, which this query selects from but does not select. Select %s itself to resolve references within it."
                    .formatted(selectType.getSimpleName(), fromType.getSimpleName(), fromType.getSimpleName()));
        }
        if (!isNestedSelectOf(selectType)) {
            throw new PersistenceException("Cannot resolve references for %s: the query selects a custom column list, which has no reference to expand. Select the record itself to resolve references within it."
                    .formatted(selectType.getSimpleName()));
        }
        if (paths.isEmpty()) {
            throw new PersistenceException("At least one path must be provided to fetch.");
        }
        //noinspection unchecked
        var selectDataType = (Class<? extends Data>) selectType;
        var fieldPaths = new ArrayList<String>(paths.size());
        for (var path : paths) {
            if (OuterPaths.isOuter(path.asMetamodel())) {
                // A fetch names its path as a field path, which resolves no columns that would refuse it.
                throw new PersistenceException(OuterPaths.message(path.asMetamodel()));
            }
            fieldPaths.add(path.fieldPath());
        }
        return new SelectBuilderImpl<>(queryTemplate, fromType, selectType, distinct, join, where, limit, offset, forLock,
                selectTemplate, groupBy, having, orderBy, hints, orderFirstKeys, subquery, refType, pkType, fetchPlan.with(selectDataType, fieldPaths), modelSupplier);
    }

    /**
     * Returns whether a select clause selects an entity or projection, whose columns the select element names: every
     * column of the type, which no index is advised to hold.
     */
    private static boolean selectsEntity(TemplateString selectClause) {
        for (var value : selectClause.values()) {
            if (value instanceof Select || value instanceof DerivedSelect || value instanceof Class<?>) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns whether the select clause is the plain nested select of the given type, the only shape in which a
     * reference occupies a position that can be expanded into the referenced table's columns.
     */
    private boolean isNestedSelectOf(Class<?> type) {
        if (!Data.class.isAssignableFrom(type)) {
            return false;
        }
        if (selectTemplate.values().size() != 1
                || !selectTemplate.fragments().stream().allMatch(String::isEmpty)) {
            return false;
        }
        return switch (selectTemplate.values().getFirst()) {
            case Class<?> selected -> selected == type;
            case Select(var table, var mode) -> table == type && mode == NESTED;
            case null, default -> false;
        };
    }

    /**
     * Executes the query reading the given columns from each row alongside the mapped result. A column the select
     * list carries is read where it is and one it lacks is appended, so the leading columns map to the result type
     * exactly as they do without the cursor, and an entity, a projection, a ref and a custom select type all read
     * the values the same way.
     */
    @Override
    @SuppressWarnings("unchecked")
    KeyedQuery.Rows<R> getKeyedRows(List<Metamodel<T, ?>> columns, List<TemplateString> expressions, int size) {
        Class<?>[] types = new Class<?>[columns.size() + expressions.size()];
        for (int i = 0; i < columns.size(); i++) {
            types[i] = cursorValueType(columns.get(i));
        }
        // An expression is the rank of an orderFirst key: 0 for a row matching its condition, 1 otherwise.
        for (int i = columns.size(); i < types.length; i++) {
            types[i] = Integer.class;
        }
        var facts = new StatementFacts.Collector();
        var lists = joinedLists(columns, facts);
        var query = keyedQuery(lists, columns, expressions, facts);
        if (refType != null) {
            assert pkType != null : "Primary key type must be specified for ref queries.";
            return (KeyedQuery.Rows<R>) (KeyedQuery.Rows<?>) query.getKeyedRefRows(refType, pkType, types, size);
        }
        return query.getKeyedRows(selectType, lists, types, size);
    }

    /**
     * Executes the query reading the given columns from each row alongside the mapped result, except for a row with the
     * same values in those columns as the row before it.
     */
    List<KeyedQuery.Row<R>> getDistinctRows(List<Metamodel<T, ?>> columns) {
        Class<?>[] types = columns.stream().map(SelectBuilderImpl::cursorValueType).toArray(Class<?>[]::new);
        return keyedQuery(null, columns, List.of(), new StatementFacts.Collector()).getDistinctRows(selectType, types);
    }

    /**
     * Creates the query of the statement that joins the given lists, or of the one that selects the rows of this
     * builder with the given columns and expressions alongside them.
     */
    private KeyedQuery keyedQuery(@Nullable JoinedLists lists, List<Metamodel<T, ?>> columns,
                                  List<TemplateString> expressions, StatementFacts.Collector facts) {
        TemplateString template;
        if (lists != null) {
            template = lists.statement();
        } else {
            var select = columns.isEmpty() && expressions.isEmpty()
                    ? selectClause()
                    : TemplateString.combine(selectClause(), wrap(new Cursor(List.copyOf(columns), expressions)));
            template = toTemplateString(select, true, facts);
        }
        // The rows are read within the call, which gains nothing from fetching them in parts.
        var query = QueryTemplateImpl.query(queryTemplate, statement(template), facts.build()).withoutFetchSize();
        if (!(query instanceof KeyedQuery keyed)) {
            throw new PersistenceException(selectsLists()
                    ? "The query template does not support reading %s.".formatted(ProjectionLists.of(selectType).getFirst())
                    : "The query template does not support reading cursor columns.");
        }
        return keyed;
    }

    /** Returns whether the result is a projection with lists, which is read as a whole rather than row by row. */
    private boolean selectsLists() {
        return refType == null && !ProjectionLists.of(selectType).isEmpty();
    }

    /**
     * Builds the statement that reads the result together with its joined lists, or returns {@code null} when the
     * lists are read by statements of their own.
     *
     * <p>The rows of the query become a derived table, in which a primary key stands for one record. That holds for a
     * query that selects the projection as it is and orders it by columns: a query that shapes its rows, locks them,
     * joins a table that can repeat them, orders them by an expression or hints how its statement is run stays the
     * statement it is.</p>
     *
     * @param columns the columns to read alongside each row.
     * @param facts collects what the query asserts beside its statement.
     */
    private @Nullable JoinedLists joinedLists(List<Metamodel<T, ?>> columns, StatementFacts.Collector facts) {
        if (!selectsLists() || !isNestedSelectOf(selectType) || distinct
                || !groupBy.isEmpty() || !having.isEmpty() || !hints.isEmpty() || !fetchPlan.isEmpty()
                || !join.isEmpty() || hasLockHint()) {
            return null;
        }
        var order = sortKeys().orElse(null);
        if (order == null) {
            return null;
        }
        try {
            @SuppressWarnings("unchecked")
            var projection = (Class<? extends Data>) selectType;
            // A row of the result has to be a row of the query's own table, read as its type or as a projection of it.
            var lists = JoinedLists.joined(fromType, projection);
            if (lists.isEmpty()) {
                return null;
            }
            if (!readsFewRows()) {
                facts.advise(Advice.JOINED_LIST.format(lists.stream().map(Object::toString).collect(joining(" and "))));
            }
            for (var list : lists) {
                adviseWideRead(list.elementType(), facts);
            }
            // A derived table has no order, so the query orders its rows only to choose which ones it returns.
            boolean paged = limit != null || offset != null;
            return JoinedLists.of(queryTemplate, projection, select -> toTemplateString(select, paged, facts), order,
                    columns);
        } catch (SqlTemplateException e) {
            throw new PersistenceException(e);
        }
    }

    /**
     * Returns whether the query is known to read at most {@link Advice#JOINED_LIST_ROWS} rows, by its limit or by the
     * keys it selects. It holds for a query without joins, which reads a row once.
     */
    private boolean readsFewRows() {
        if (limit != null && limit <= Advice.JOINED_LIST_ROWS) {
            return true;
        }
        return where.stream().anyMatch(condition ->
                condition.expression() instanceof ObjectExpression(var path, var operator, var value)
                        && (path == null || path instanceof Metamodel.Key && path.path().isEmpty())
                        && (operator == EQUALS || operator == IN && value instanceof Collection<?> keys
                                && keys.size() <= Advice.JOINED_LIST_ROWS));
    }

    /**
     * Returns the paths the query orders by, or empty when it orders by an expression of its own.
     */
    private Optional<List<SortKey>> sortKeys() {
        var keys = new ArrayList<SortKey>();
        for (var clause : orderBy) {
            boolean columnsOnly = clause.fragments().stream().allMatch(fragment -> fragment.isEmpty() || fragment.equals(", "))
                    && clause.values().stream().allMatch(Columns.class::isInstance);
            if (!columnsOnly) {
                return Optional.empty();
            }
            for (var value : clause.values()) {
                var columns = (Columns) value;
                columns.fields().forEach(path -> keys.add(new SortKey(path, columns.clause().isDescending())));
            }
        }
        return Optional.of(keys);
    }

    /**
     * Returns the query that selects the elements of a list, before a condition or an order. A list that goes through
     * a link joins the rows of the link, which hold the foreign key to the rows of the projection.
     *
     * @param template the template the query runs on.
     * @param list the list.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static <E extends Data> SelectBuilderImpl<E, E, ?> selectElements(QueryTemplate template, ProjectionList list) {
        var elementType = (Class<E>) list.elementType();
        var elements = new SelectBuilderImpl<E, E, Object>(template, (Class) list.elementTable(), elementType,
                wrap(select(elementType)), false, () -> (Model) template.model(elementType, false));
        var link = list.link();
        if (link == null) {
            return elements;
        }
        // The keys are those of the sources, so the join does not depend on what the elements map.
        Metamodel linkedKey = link.elementKey();
        Metamodel elementKey = list.elementKey();
        return (SelectBuilderImpl<E, E, ?>) elements.join(LINK, link.type(), "")
                .on(ignore -> PredicateBuilderFactory.compareWithId(linkedKey, EQUALS, elementKey));
    }

    @Override
    protected Slice<R> readSlice(int size, boolean hasPrevious) {
        if (!selectsLists()) {
            return super.readSlice(size, hasPrevious);
        }
        var rows = ((SelectBuilderImpl<T, R, ID>) limit(size + 1)).getKeyedRows(List.of(), List.of(), size);
        return Slice.of(rows.content().stream().map(KeyedQuery.Row::value).toList(), rows.more(), hasPrevious);
    }

    /**
     * Returns the type a cursor column's value decodes to. A reference field's column carries the referenced
     * table's key, so the value takes that key's type rather than the field's own. A key that is a reference itself
     * carries the key of the table it refers to in turn.
     */
    private static Class<?> cursorValueType(Metamodel<?, ?> column) {
        Metamodel<?, ?> key = column;
        for (var referenced = MetamodelFactory.referencedKey(key); referenced != null;
                referenced = MetamodelFactory.referencedKey(key)) {
            key = referenced;
        }
        return key.fieldType();
    }

    /**
     * Returns the select clause: the select template, or the nested select of the result type with its fetch
     * plan when references are resolved in the same statement.
     */
    @SuppressWarnings("unchecked")
    private TemplateString selectClause() {
        // A resolved reference is carried by the fetch element; the compiler collects it from the template before
        // any element renders, so the element's position does not matter and the referenced table's columns take
        // the place its foreign key column would have occupied.
        return fetchPlan.isEmpty()
                ? selectTemplate
                : TemplateString.combine(wrap(select((Class<? extends Data>) selectType, NESTED)), wrap(new Fetch(fetchPlan)));
    }

    private TemplateString toTemplateString(StatementFacts.Collector facts) {
        return toTemplateString(selectClause(), true, facts);
    }

    /**
     * Completes a template as a statement of its own, adding the hints a dialect renders at the end of the statement.
     * A subquery is not completed: its hints can only go after its own leading keyword.
     */
    private TemplateString statement(TemplateString template) {
        String hint = hintAtEnd();
        return hint.isEmpty() ? template : TemplateString.combine(template, TemplateString.of(hint));
    }

    /**
     * Builds the statement, collecting what it asserts beside its template: its advice, what its select reads and
     * the order an index serves its limited result in.
     */
    private TemplateString toTemplateString(TemplateString selectClause, boolean withOrderBy,
                                            StatementFacts.Collector facts) {
        if (distinct && withOrderBy && hasOrderFirst()) {
            throw new PersistenceException("orderFirst cannot order a distinct query: the database orders a distinct result only by the columns it selects. A semiJoin filters by a related table without repeating rows, so the query needs no distinct.");
        }
        TemplateString template = TemplateString.of("SELECT" + hintAfterKeyword() + " " + (distinct ? "DISTINCT " : ""));
        if (distinct && selectedRecordType() == fromType) {
            Class<? extends Data> repeating = repeatingJoin();
            if (repeating != null) {
                facts.advise(Advice.DISTINCT_OVER_JOIN.format(repeating.getSimpleName()));
            }
        }
        if (!subquery && selectedRecordType() == fromType) {
            adviseWideRead(fromType, facts);
        }
        if (queryTemplate.dialect().applyLimitAfterSelect()) {
            if (limit != null && offset == null) {
                template = TemplateString.combine(
                        template,
                        TemplateString.of(queryTemplate.dialect().limit(limit)),
                        TemplateString.of(" "));
            }
        }
        // What a select built from a template reads, which an index that holds it serves without reading the table,
        // is decided as the statement compiles, once per shape. A select of the entity reads all of its columns,
        // which no index is advised to hold.
        if (!selectsEntity(selectClause)) {
            facts.select(selectClause);
        }
        template = TemplateString.combine(template, selectClause, TemplateString.raw("\nFROM \0", from(fromType, true)));
        boolean hasLock = hasLockHint();
        if (hasLock && queryTemplate.dialect().applyLockHintAfterFrom()) {
            template = TemplateString.combine(template, TemplateString.of("\n"), forLock, wrap(new JoinedTables()));
        }
        template = appendJoinsAndWhere(template);
        if (!groupBy.isEmpty()) {
            template = TemplateString.combine(template, TemplateString.of("\nGROUP BY "), TemplateString.join(", ", groupBy));
        }
        if (!having.isEmpty()) {
            if (having.size() == 1) {
                template = TemplateString.combine(template, TemplateString.of("\nHAVING "), having.getFirst());
            } else {
                var operands = having.stream()
                        .map(h -> TemplateString.combine(TemplateString.of("("), h, TemplateString.of(")")))
                        .toList();
                template = TemplateString.combine(template, TemplateString.of("\nHAVING "), TemplateString.join("\n  AND ", operands));
            }
        }
        if (withOrderBy && !orderBy.isEmpty()) {
            template = TemplateString.combine(template, TemplateString.of("\nORDER BY "), TemplateString.join(", ", orderBy));
        }
        if ((!withOrderBy || orderBy.isEmpty()) && offset != null) {
            // An offset on an unordered result is refused by some databases; the dialect says what ordering, if
            // any, satisfies them. A distinct result is only ordered by what it selects.
            String orderByForOffset = queryTemplate.dialect().orderByForOffset();
            if (orderByForOffset != null) {
                template = TemplateString.combine(template, TemplateString.of("\n"),
                        TemplateString.of(distinct ? "ORDER BY 1" : orderByForOffset));
            }
        }
        if (!queryTemplate.dialect().applyLimitAfterSelect()) {
            if (limit != null && offset == null) {
                template = TemplateString.combine(template, TemplateString.of("\n"), TemplateString.of(queryTemplate.dialect().limit(limit)));
            }
        }
        if (limit != null && offset != null) {
            template = TemplateString.combine(template, TemplateString.of("\n"), TemplateString.of(queryTemplate.dialect().limit(offset, limit)));
        } else if (offset != null) {
            template = TemplateString.combine(template, TemplateString.of("\n"), TemplateString.of(queryTemplate.dialect().offset(offset)));
        }
        // A limited result read in the order of an index stops at the limit, where one in any other order sorts every
        // matching row first. Only an order on the query's own table can be read that way, and only for rows that
        // are not grouped or made distinct first, which reads every matching row whatever the order.
        // A grouped result is read in group order whatever its limit, and an ORDER BY on its group columns is served by
        // the same index, which the GROUP BY columns record as they render.
        if (withOrderBy && !distinct && (groupBy.isEmpty() ? limit != null : !orderBy.isEmpty())) {
            var sortedBy = sortedBy(orderBy, tableOf(fromType));
            if (!sortedBy.isEmpty()) {
                facts.sortedBy(sortedBy);
            }
        }
        // A limit of one asks for any matching row, which needs no order.
        if (withOrderBy && orderBy.isEmpty() && (offset != null || (limit != null && limit > 1))) {
            facts.advise(Advice.UNORDERED_LIMIT.format());
        }
        // The offset is inlined as a literal, so the advice belongs to this statement alone, not to every page.
        if (offset != null && offset >= Advice.DEEP_OFFSET_ROWS) {
            facts.advise(Advice.DEEP_OFFSET.format(offset));
        }
        if (hasLock && !queryTemplate.dialect().applyLockHintAfterFrom()) {
            template = TemplateString.combine(template, TemplateString.of("\n"), forLock);
        }
        return template;
    }

    /**
     * Advises a {@link Ref} for an entity whose read spans many tables. Whether the width of a read costs too much shows
     * in real use, so a slow read says what a reference would save.
     */
    private static void adviseWideRead(Class<? extends Data> type, StatementFacts.Collector facts) {
        String wideRead = EntityGraph.wideReadAdvice(type);
        if (wideRead != null) {
            facts.advise(wideRead);
        }
    }

    @Override
    public TemplateString getSubquery() {
        return subquery(selectClause(), true);
    }

    @Override
    public TemplateString getExistsSubquery() {
        // The database only tests for a row, so the record's columns are replaced by a constant, which lets it answer
        // from an index on the joining key; a select list of the query's own is kept, and so are the columns that
        // tell apart the distinct rows an offset skips.
        boolean decidesRows = selectedRecordType() == null || (distinct && offset != null);
        // The order does not decide whether there is a row, nor do duplicates, unless an offset skips them.
        return with(distinct && offset != null, limit, offset)
                .subquery(decidesRows ? selectClause() : selectList().rows("1"), false);
    }

    private TemplateString subquery(TemplateString selectClause, boolean withOrderBy) {
        if (!hintAtEnd().isEmpty()) {
            throw new PersistenceException("%s takes optimizer hints once per statement, at its end, so a subquery cannot carry one. Put the hint on the outer query."
                    .formatted(queryTemplate.dialect().name()));
        }
        // A subquery asserts nothing to the statement that embeds it.
        return toTemplateString(selectClause, withOrderBy, new StatementFacts.Collector());
    }

    /** Returns this query with the given limit and offset, selecting distinct rows or not. */
    private SelectBuilderImpl<T, R, ID> with(boolean distinct, @Nullable Integer limit, @Nullable Integer offset) {
        return new SelectBuilderImpl<>(queryTemplate, fromType, selectType, distinct, join, where, limit, offset, forLock,
                selectTemplate, groupBy, having, orderBy, hints, orderFirstKeys, subquery, refType, pkType, fetchPlan, modelSupplier);
    }

    /**
     * Adds an OFFSET clause to the query.
     *
     * @param offset the offset.
     * @return the query builder.
     * @since 1.2
     */
    @Override
    public QueryBuilder<T, R, ID> offset(int offset) {
        return with(distinct, limit, offset);
    }

    /**
     * Adds a LIMIT clause to the query.
     *
     * @param limit the maximum number of records to return.
     * @return the query builder.
     * @since 1.2
     */
    @Override
    public QueryBuilder<T, R, ID> limit(int limit) {
        return with(distinct, limit, offset);
    }

    /**
     * Locks the selected rows for reading.
     *
     * @return the query builder.
     * @throws PersistenceException if the database does not support the specified lock mode, or if the lock mode is
     * not supported for the current query.
     * @since 1.2
     */
    @Override
    public QueryBuilder<T, R, ID> forShare() {
        return forLock(TemplateString.of(queryTemplate.dialect().forShareLockHint()));
    }

    /**
     * Locks the selected rows for reading.
     *
     * @return the query builder.
     * @throws PersistenceException if the database does not support the specified lock mode, or if the lock mode is
     * not supported for the current query.
     * @since 1.2
     */
    @Override
    public QueryBuilder<T, R, ID> forUpdate() {
        return forLock(TemplateString.of(queryTemplate.dialect().forUpdateLockHint()));
    }

    /**
     * Locks the selected rows using a custom lock mode.
     *
     * <p><strong>Note:</strong> This method results in non-portable code, as the lock mode is specific to the
     * underlying database.</p>
     *
     * @return the query builder.
     * @throws PersistenceException if the lock mode is not supported for the current query.
     * @since 1.2
     */
    @Override
    public QueryBuilder<T, R, ID> forLock(TemplateString template) {
        return new SelectBuilderImpl<>(queryTemplate, fromType, selectType, distinct, join, where, limit, offset,
                template, selectTemplate, groupBy, having, orderBy, hints, orderFirstKeys, subquery, refType, pkType, fetchPlan, modelSupplier);
    }

    /**
     * Builds the query based on the current state of the query builder.
     *
     * @return the constructed query.
     */
    @Override
    public Query build() {
        if (subquery) {
            throw new PersistenceException("Cannot build a query from a subquery.");
        }
        var facts = new StatementFacts.Collector();
        var template = statement(toTemplateString(facts));
        return QueryTemplateImpl.query(queryTemplate, template, facts.build());
    }

    /**
     * Compiles this query into a reusable plan.
     *
     * @return a reusable plan for this query.
     */
    @Override
    public QueryPlan plan() {
        if (subquery) {
            throw new PersistenceException("Cannot compile a plan from a subquery.");
        }
        var facts = new StatementFacts.Collector();
        var template = statement(toTemplateString(facts));
        return QueryTemplateImpl.plan(queryTemplate, template, facts.build());
    }

    /**
     * Returns whether a lock hint has been set via {@code forShare()}, {@code forUpdate()} or {@code forLock()}.
     */
    private boolean hasLockHint() {
        return forLock.fragments().size() == 1 && !forLock.fragments().getFirst().isEmpty();
    }

    /**
     * Returns the record type whose column set forms the select clause, or {@code null} when the select clause is a
     * custom template. A custom template is opaque: it may aggregate, so the number of rows it produces cannot be
     * derived from the FROM clause alone.
     */
    @Nullable
    private Class<? extends Data> selectedRecordType() {
        if (refType != null) {
            return refType;
        }
        if (selectTemplate.values().size() != 1
                || !selectTemplate.fragments().stream().allMatch(String::isEmpty)) {
            return null;
        }
        return switch (selectTemplate.values().getFirst()) {
            case Class<?> selected when Data.class.isAssignableFrom(selected) -> selected.asSubclass(Data.class);
            case Select(var table, var ignore) -> table;
            case null, default -> null;
        };
    }

    /** Returns the select list of this query, as far as it decides which rows the query returns. */
    private SelectList selectList() {
        return SelectList.of(selectTemplate, fromType, queryTemplate.dialect());
    }

    /**
     * Returns the count query for this builder, or {@code null} when no count query can express this query's result
     * count and the results must be fetched and counted instead.
     *
     * <p>A select of records and fields without row-shaping clauses counts the rows of its own FROM/JOIN/WHERE shape,
     * so the select clause is replaced by {@code COUNT(*)}. Row-shaping clauses (DISTINCT, GROUP BY, HAVING, limit and
     * offset) and SQL a template writes in the select clause determine what a row is, so those queries are counted as a
     * derived table instead. ORDER BY does not affect a count and is omitted.</p>
     */
    @Nullable
    private TemplateString toCountTemplateString(@Nullable String advisory, StatementFacts.Collector facts) {
        TemplateString count = toCountTemplateString(facts);
        if (count != null && advisory != null) {
            facts.advise(advisory);
        }
        return count;
    }

    @Nullable
    private TemplateString toCountTemplateString(StatementFacts.Collector facts) {
        var selectList = selectList();
        if (selectsEachRow(selectList) && limit == null && offset == null) {
            return statement(toTemplateString(selectList.rows("COUNT(*)"), false, facts));
        }
        TemplateString derived = derivedTable(selectList, facts);
        return derived == null ? null : statement(TemplateString.combine(
                TemplateString.of("SELECT COUNT(*)\nFROM (\n"),
                derived,
                TemplateString.of("\n) c")));
    }

    /**
     * Returns whether every row of the FROM/JOIN/WHERE shape that has the selected records is a row of this query,
     * apart from its limit and offset.
     */
    private boolean selectsEachRow(SelectList selectList) {
        return !distinct && groupBy.isEmpty() && having.isEmpty() && selectList.keepsRows();
    }

    /**
     * Returns this query as a derived table that has its rows, selecting no more than decides which rows there are,
     * or {@code null} if no select list tells its distinct rows apart. It has no order, which decides on no row.
     */
    @Nullable
    private TemplateString derivedTable(SelectList selectList, StatementFacts.Collector facts) {
        TemplateString selectClause = selectsEachRow(selectList)
                ? selectList.rows(SelectList.CONSTANT)
                : selectList.derived(distinct, queryTemplate.dialect());
        return selectClause == null ? null : toTemplateString(selectClause, false, facts);
    }

    /**
     * Returns the number of results of this query by executing a dedicated count query derived from this builder.
     *
     * <p>Queries that lock rows fetch and count the results instead, so the requested locks are acquired, as does the
     * rare shape no count query can express (a DISTINCT select of a record without a primary key).</p>
     *
     * @return the total number of results of this query as a long value.
     * @throws PersistenceException if the query operation fails due to underlying database issues, such as
     * connectivity.
     */
    @Override
    public long getResultCount() {
        return count(null);
    }

    /**
     * Returns whether this query has a result by executing a statement derived from this builder that stops at the
     * first matching row.
     *
     * <p>A select of records and fields selects a constant instead, limited to one row, so the database stops at the
     * first matching row and may answer from an index alone. DISTINCT does not decide whether a row exists and is left
     * out. GROUP BY, HAVING, limit, offset and SQL a template writes in the select clause do, so those queries are
     * tested as a derived table, limited to one row. Queries that lock rows read the first result instead, so the
     * requested locks are acquired, as does the rare shape no such table can express (a DISTINCT select of a record
     * without a primary key, after an offset).</p>
     *
     * @return {@code true} if the query has at least one result.
     * @throws PersistenceException if the query operation fails due to underlying database issues, such as
     * connectivity.
     */
    @Override
    public boolean exists() {
        if (subquery) {
            throw new PersistenceException("Cannot build a query from a subquery.");
        }
        var facts = new StatementFacts.Collector();
        TemplateString existsTemplate = hasLockHint() ? null : toExistsTemplateString(facts);
        if (existsTemplate == null) {
            try (var rows = getRowsWithoutLists()) {
                return rows.findAny().isPresent();
            }
        }
        // Read to its end, which the one-row limit makes the first row, so the execution reports how many rows it
        // produced.
        return QueryTemplateImpl.query(queryTemplate, existsTemplate, facts.build()).withoutFetchSize()
                .getOptionalResult().isPresent();
    }

    /**
     * Returns the statement that tests whether this query has a result: the query itself selecting a constant,
     * limited to one row, or the query as a derived table when its shape decides whether a row comes back.
     */
    @Nullable
    private TemplateString toExistsTemplateString(StatementFacts.Collector facts) {
        var selectList = selectList();
        boolean rowShape = limit != null || offset != null || !groupBy.isEmpty() || !having.isEmpty();
        if (!rowShape && selectList.keepsRows()) {
            return statement(with(false, 1, null).toTemplateString(selectList.rows("1"), false, facts));
        }
        TemplateString derived = derivedTable(selectList, facts);
        if (derived == null) {
            return null;
        }
        var dialect = queryTemplate.dialect();
        String limitAfterSelect = dialect.applyLimitAfterSelect() ? dialect.limit(1) + " " : "";
        String limitAtEnd = dialect.applyLimitAfterSelect() ? "" : "\n" + dialect.limit(1);
        return statement(TemplateString.combine(
                TemplateString.of("SELECT " + limitAfterSelect + "1\nFROM (\n"),
                derived,
                TemplateString.of("\n) e" + limitAtEnd)));
    }

    /**
     * Counts the results for a page, as {@link #getResultCount()} does, with advice for the slow statement log that
     * the count serves a page, and that a slice reads the same page without one. A page has a limit and an offset of
     * its own, which replace those of this query.
     */
    @Override
    protected long getPageTotal() {
        return with(distinct, null, null).count(Advice.PAGE_COUNT.format());
    }

    private long count(@Nullable String advisory) {
        if (subquery) {
            throw new PersistenceException("Cannot build a query from a subquery.");
        }
        var facts = new StatementFacts.Collector();
        TemplateString countTemplate = hasLockHint() ? null : toCountTemplateString(advisory, facts);
        if (countTemplate == null) {
            try (var rows = getRowsWithoutLists()) {
                return rows.count();
            }
        }
        return QueryTemplateImpl.query(queryTemplate, countTemplate, facts.build()).withoutFetchSize()
                .getSingleResult(Long.class);
    }

    /**
     * Returns the table of the first inner join that repeats the query's rows, one per related row: a join to the
     * many side of a relation, whose table holds the foreign key to the table it is joined on while that table holds
     * none to it, the order in which the join resolves its ON clause. Returns {@code null} when no join repeats rows.
     */
    private @Nullable Class<? extends Data> repeatingJoin() {
        try {
            for (var candidate : join) {
                if (candidate.autoJoin() || candidate.type() != DefaultJoinType.INNER
                        || !(candidate.source() instanceof TableSource(var table))
                        || !(candidate.target() instanceof TableTarget target)
                        || target.sourceKey() != null || target.targetKey() != null) {
                    continue;
                }
                var anchor = target.table();
                if (findRecordFields(getFkFields(anchor).toList(), table).isEmpty()
                        && !findRecordFields(getFkFields(table).toList(), anchor).isEmpty()) {
                    return table;
                }
            }
            return null;
        } catch (SqlTemplateException e) {
            throw new PersistenceException(e);
        }
    }

    /**
     * Executes the query and returns a stream of results.
     *
     * <p>The resulting stream is lazily loaded, meaning that the records are only retrieved from the database as they
     * are consumed by the stream. This approach is efficient and minimizes the memory footprint, especially when
     * dealing with large volumes of records.</p>
     *
     * <p><strong>Note:</strong> Calling this method does trigger the execution of the underlying query, so it should
     * only be invoked when the query is intended to run. Since the stream holds resources open while in use, it must be
     * closed after usage to prevent resource leaks. As the stream is {@code AutoCloseable}, it is recommended to use it
     * within a {@code try-with-resources} block.</p>
     *
     * @return a stream of results.
     * @throws PersistenceException if the query operation fails due to underlying database issues, such as
     * connectivity.
     */
    @Override
    public Stream<R> getResultStream() {
        if (refType == null) {
            ProjectionLists.requireStreamable(selectType);
        }
        return getResultStream(build(), false);
    }

    /**
     * Executes without the fetch-size hint: eagerly consumed results gain nothing from cursor-based fetching, and
     * on dialects where cursors require a transaction this avoids wrapping auto-commit queries in a transaction.
     */
    @Override
    protected Stream<R> getMaterializedResultStream() {
        if (selectsLists()) {
            return getKeyedRows(List.of(), List.of(), Integer.MAX_VALUE).content().stream().map(KeyedQuery.Row::value);
        }
        return getResultStream(build().withoutFetchSize(), true);
    }

    /**
     * Returns the rows of the query without the lists of a projection, which locking and counting the rows does not
     * need.
     */
    private Stream<?> getRowsWithoutLists() {
        return selectsLists() ? build().withoutFetchSize().getResultStream() : getResultStream();
    }

    /**
     * Returns the rows of the query as a stream. A stream handed to the caller is watched for a missing close; one an
     * eager terminal consumes and closes in the same call is not, where the query is Storm's own.
     *
     * @param consumed whether the stream is consumed and closed in the call that asks for it.
     */
    @SuppressWarnings("unchecked")
    private Stream<R> getResultStream(Query query, boolean consumed) {
        if (refType != null) {
            assert pkType != null : "Primary key type must be specified for ref queries.";
            return (Stream<R>) (consumed && query instanceof QueryImpl impl
                    ? impl.consumedRefStream(refType, pkType)
                    : query.getRefStream(refType, pkType));
        }
        return consumed && query instanceof QueryImpl impl
                ? impl.consumedResultStream(selectType)
                : query.getResultStream(selectType);
    }

    @Override
    protected R singleResultInternal() {
        if (refType != null || selectsLists()) {
            // Neither a ref nor a record with lists is read by the single-row query path.
            return singleOfStream(true).orElseThrow();
        }
        return build().withoutFetchSize().getSingleResult(selectType);
    }

    @Override
    protected Optional<R> optionalResultInternal() {
        if (refType != null || selectsLists()) {
            // Neither a ref nor a record with lists is read by the single-row query path.
            return singleOfStream(false);
        }
        return build().withoutFetchSize().getOptionalResult(selectType);
    }

    /**
     * Reads the single value of the materialized result, reading a second only to enforce uniqueness. A missing or
     * non-unique result is a failure Storm detects after the statement ran, and passes through the template's
     * exception mapper like a failure the database reported.
     *
     * @param required whether a missing value is a failure rather than an empty result.
     */
    private Optional<R> singleOfStream(boolean required) {
        // A select affects no type, as the context of a failure the database reported for a select names none.
        var failure = getExceptionTransformer(queryTemplate, SqlOperation.SELECT, null);
        try (var stream = getMaterializedResultStream()) {
            var iterator = stream.iterator();
            if (!iterator.hasNext()) {
                if (required) {
                    throw failure.apply(new NoResultException("Expected single result, but found none."));
                }
                return Optional.empty();
            }
            R result = iterator.next();
            if (iterator.hasNext()) {
                throw failure.apply(new NonUniqueResultException("Expected single result, but found more than one."));
            }
            return Optional.of(result);
        }
    }

    /**
     * Returns the paths the statement sorts by on the query's own table, in order, as far as an index can read them:
     * up to the first path on another table or built from a raw template, and none where the directions differ, which
     * an index serves only when it was declared in the same directions.
     */
    private static List<Metamodel<?, ?>> sortedBy(List<TemplateString> orderBy, Class<?> fromType) {
        List<Metamodel<?, ?>> paths = List.of();
        Elements.Clause direction = null;
        for (var clause : orderBy) {
            var values = clause.values();
            if (values.isEmpty()) {
                return paths;
            }
            // The columns of an ordering key are ordering columns: the builder adds them in an ascending or
            // descending clause, one element per path.
            for (var value : values) {
                if (!(value instanceof Columns columns)) {
                    return paths;
                }
                if (direction != null && direction != columns.clause()) {
                    return List.of();
                }
                direction = columns.clause();
                for (var named : columns.fields()) {
                    var field = ProjectionPaths.atSource(named);
                    if (field.tableType() != fromType) {
                        return paths;
                    }
                    if (paths.isEmpty()) {
                        paths = new ArrayList<>();
                    }
                    paths.add(field);
                }
            }
        }
        return paths;
    }}
