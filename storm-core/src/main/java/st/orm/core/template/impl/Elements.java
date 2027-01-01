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
import static st.orm.Operator.EQUALS;
import static st.orm.SelectMode.NESTED;

import java.util.Collection;
import java.util.List;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import st.orm.BindVars;
import st.orm.Data;
import st.orm.Element;
import st.orm.Match;
import st.orm.Metamodel;
import st.orm.Operator;
import st.orm.ResolveScope;
import st.orm.SelectMode;
import st.orm.core.template.TemplateString;
import st.orm.mapping.RecordField;

/**
 * The typed placeholders a SQL template is compiled from.
 *
 * <p>Anything dynamic in a template is an element. Values interpolated into a template resolve to elements, and the
 * query builder contributes elements directly. Each element is compiled to SQL text by its processor (see
 * {@code ElementRouter}) when the query is built, so rendering can use the model, the resolved aliases, and the SQL
 * dialect, none of which exist when the query is written.</p>
 */
public final class Elements {

    private Elements() {
    }

    /**
     * Renders the SELECT column list for a table.
     *
     * <p>The mode picks the column set: {@link SelectMode#PK} selects the identifying columns only,
     * {@link SelectMode#DECLARED} the columns declared on the table itself, and {@link SelectMode#NESTED} the full
     * hierarchical column set needed to materialize the record, expanding foreign key relationships.</p>
     *
     * <p>The references a statement resolves as part of its select list are not part of this element: they are
     * carried by {@link Fetch} and read from the compiler, so the select element states only what a template author
     * means — which table, which column set.</p>
     */
    public record Select(Class<? extends Data> table, SelectMode mode) implements Element {
        public Select {
            requireNonNull(table, "table");
            requireNonNull(mode, "mode");
        }
        public Select(Class<? extends Data> table) {
            this(table, NESTED);
        }
    }

    /**
     * Stands for the select whose rows a statement counts or tests, where that select would return them.
     *
     * <p>Renders nothing. The statement is prepared as the select is: it holds the joins the select reads its rows
     * from, so a row without the first record of the select list is not a row of the result, and it resolves the columns
     * the select reads, so it is refused wherever the select is. No column is read, which leaves a join the rows do not
     * depend on out of the statement.</p>
     *
     * @param select the select the statement counts or tests the rows of.
     * @param leading whether it is the first record of the select list, which each row of the result has.
     * @since 1.18
     */
    public record SelectedRows(Select select, boolean leading) implements Element {
        public SelectedRows {
            requireNonNull(select, "select");
        }
    }

    /**
     * The references the statement resolves as part of its select list, named by field path relative to the
     * selected record.
     *
     * <p>Renders nothing. The compiler collects this element before compiling, so its position in the template does
     * not matter: the select list rendering and the row mapper read the plan from the compiler. Plans that resolve
     * the same references compare equal and share a compiled statement, however their paths were spelled.</p>
     *
     * @since 1.13
     */
    record Fetch(FetchPlan plan) implements Element {
        Fetch {
            requireNonNull(plan, "plan");
        }
    }

    /**
     * Names fields whose values are read from each row alongside the mapped result, without widening the select
     * list for a field it already carries.
     *
     * <p>The element follows the select clause. A column the select list already carries is read where it is; a
     * column it lacks is appended after it, so the statement returns every value exactly once and the leading
     * columns map to the result type as they would without the cursor. Where each value is found is reported
     * through {@link st.orm.core.template.Sql#cursorColumns()}. A multi-column path (an inline record) expands to
     * each of its columns, in model column order. A scroll window reads its sort and key values this way.</p>
     *
     * <p>A cursor also reads expressions, each one value appended after the fields: the rank an
     * {@code orderFirst} key gives a row, which a scroll window carries in its position like a sort field.</p>
     *
     * @param fields the fields to read, in the order their values are wanted.
     * @param expressions the expressions to read after the fields, in the order their values are wanted.
     * @since 1.16
     */
    public record Cursor(List<Metamodel<?, ?>> fields, List<TemplateString> expressions) implements Element {
        public Cursor {
            fields = List.copyOf(requireNonNull(fields, "fields"));
            expressions = List.copyOf(requireNonNull(expressions, "expressions"));
            if (fields.isEmpty() && expressions.isEmpty()) {
                throw new IllegalArgumentException("A cursor names at least one field.");
            }
        }

        public Cursor(List<Metamodel<?, ?>> fields) {
            this(fields, List.of());
        }
    }

    /**
     * Renders the select list of a derived table: the columns of a nested select, then the columns of the given paths.
     *
     * <p>Every column has a name of its own, {@code c1}, {@code c2} and so on for the select and {@code k1},
     * {@code k2} for the paths, since the columns of joined tables can have the same name and the statement around the
     * derived table addresses the paths by theirs.</p>
     *
     * @param table the selected type, or {@code null} for a derived table that selects the paths alone.
     * @param keys the paths to select after its columns.
     * @since 1.18
     */
    public record DerivedSelect(@Nullable Class<? extends Data> table, List<Metamodel<?, ?>> keys) implements Element {
        public DerivedSelect {
            keys = List.copyOf(requireNonNull(keys, "keys"));
        }
    }

    /**
     * Renders the INSERT target: the table name and its insertable column list.
     *
     * <p>{@code ignoreAutoGenerate} includes auto-generated primary key columns, so caller-supplied keys are written
     * verbatim. {@code returningKeys} makes the statement hand back the generated keys, using the mechanism the
     * dialect provides.</p>
     */
    public record Insert(Class<? extends Data> table, boolean ignoreAutoGenerate,
                         boolean returningKeys) implements Element {
        public Insert(Class<? extends Data> table) {
            this(table, false, false);
        }
        public Insert(Class<? extends Data> table, boolean ignoreAutoGenerate) {
            this(table, ignoreAutoGenerate, false);
        }
        public Insert {
            requireNonNull(table, "table");
        }
    }

    /**
     * Renders the VALUES rows of an INSERT: one row per record, or a single placeholder row bound through
     * {@code bindVars} for batch execution.
     *
     * <p>{@code ignoreAutoGenerate} mirrors {@link Insert}: the supplied primary key values are bound instead of
     * omitted.</p>
     */
    public record Values(@Nullable Iterable<? extends Data> records, @Nullable BindVars bindVars, boolean ignoreAutoGenerate) implements Element {
        public Values(@Nullable Iterable<? extends Data> records, @Nullable BindVars bindVars) {
            this(records, bindVars, false);
        }
    }

    /**
     * Renders the UPDATE target: the table name under the given alias. An empty alias lets the template derive one.
     */
    public record Update(Class<? extends Data> table, String alias) implements Element {
        public Update {
            requireNonNull(table, "table");
            requireNonNull(alias, "alias");
        }
        public Update(Class<? extends Data> table) {
            this(table, "");
        }
    }

    /**
     * Names the table an UPDATE writes where a {@link From} element renders that table, its alias and its joins, as
     * an UPDATE through other tables does on the databases that join into one. Renders nothing itself.
     *
     * @since 1.16
     */
    public record UpdateTarget(Class<? extends Data> table) implements Element {
        public UpdateTarget {
            requireNonNull(table, "table");
        }
    }

    /**
     * Renders the table an UPDATE or DELETE writes, under an alias the template derives, for a statement that names
     * no other table outside its subqueries.
     *
     * @since 1.17
     */
    public record WrittenTable(Class<? extends Data> table, String alias) implements Element {
        public WrittenTable {
            requireNonNull(table, "table");
            requireNonNull(alias, "alias");
        }
        public WrittenTable(Class<? extends Data> table) {
            this(table, "");
        }
    }

    /**
     * Renders the SET clause of an UPDATE: assignments taken from the record's columns, or placeholder assignments
     * bound through {@code bindVars} for batch execution. A non-empty {@code fields} restricts the assignments to
     * those columns (a partial update).
     */
    public record Set(@Nullable Data record, @Nullable BindVars bindVars, Collection<Metamodel<?, ?>> fields) implements Element {
        public Set {
            fields = java.util.Set.copyOf(fields);
        }
    }

    /** A condition contributed to a WHERE or HAVING clause: either value-based or a template fragment. */
    public sealed interface Expression {}

    /**
     * A value comparison: the path compared against the object using the operator. The object may be a value, a
     * collection of values, a record, a reference, or a primary key; a multi-column path expands component-wise.
     * When the metamodel is {@code null}, the object is matched against the table's primary key.
     */
    public record ObjectExpression(@Nullable Metamodel<?, ?> metamodel, Operator operator, Object object)
            implements Expression {
        public ObjectExpression(Operator operator, Object object) {
            this(null, operator, object);
        }
        public ObjectExpression(Object object) {
            this(null, EQUALS, object);
        }
        public ObjectExpression {
            requireNonNull(object, "object");
            requireNonNull(operator, "operator");
        }
    }

    /**
     * A value comparison that ranks the rows rather than selecting them, such as the condition an {@code orderFirst}
     * orders by. It compiles as the comparison does, but an index on its column spares no read, so it asks for none.
     * A word of a search that ranks the rows states so itself; see {@link SearchExpression#ranking()}.
     *
     * @param comparison the comparison.
     * @since 1.16
     */
    public record RankingExpression(ObjectExpression comparison) implements Expression {
        public RankingExpression {
            requireNonNull(comparison, "comparison");
        }
    }

    /**
     * A value comparison against a value read from a row of the table, as a keyset position holds one. The value is
     * in the column's own form already, so it is compared as it is, without the function a query column names for
     * the values a caller supplies.
     *
     * @param comparison the comparison.
     * @since 1.16
     */
    public record PositionExpression(ObjectExpression comparison) implements Expression {
        public PositionExpression {
            requireNonNull(comparison, "comparison");
        }
    }

    /**
     * A word of a {@code search} or {@code suggest} matched against a text column in the column's match form. The
     * form decides the comparison: a {@code LIKE} on the lowered column for a match anywhere, the dialect's word-start
     * comparison, or a {@code LIKE} or an equality on the bare column against the lowered word. The comparison asks
     * no ordinary index for its column; the search advice decides, per column and form, what serves it.
     *
     * @param match the column with its match form.
     * @param word the typed word, as the input holds it.
     * @param ranking {@code true} for a word that ranks the rows the query found, as the condition an
     *                {@code orderFirst} orders by does. An index on its column spares no read, so the search advice
     *                asks for none.
     * @since 1.16
     */
    public record SearchExpression(Match<?> match, String word, boolean ranking) implements Expression {
        public SearchExpression {
            requireNonNull(match, "match");
            requireNonNull(word, "word");
        }

        /**
         * A word that selects rows.
         *
         * @param match the column with its match form.
         * @param word the typed word, as the input holds it.
         */
        public SearchExpression(Match<?> match, String word) {
            this(match, word, false);
        }
    }

    /**
     * A comparison of two columns of the query: the path compared against the other path using the operator. Each
     * path resolves as it does in a value comparison, to a table of the query or to a path joined on demand. A
     * multi-column path compares component-wise with a path of as many columns, as a value comparison does.
     *
     * @param path the path to the column, or columns, on the left of the operator.
     * @param operator the operator.
     * @param other the path to the column, or columns, on the right of the operator.
     * @since 1.16
     */
    public record PathExpression(Metamodel<?, ?> path, Operator operator, Metamodel<?, ?> other) implements Expression {
        public PathExpression {
            requireNonNull(path, "path");
            requireNonNull(operator, "operator");
            requireNonNull(other, "other");
        }
    }

    /**
     * A condition written as a template fragment, rendered with its interpolations in place.
     *
     * @param template the condition.
     * @param predicate the condition's boolean structure when a predicate builder built it, which a query with a
     *                  semi-join or anti-join needs to place its terms; {@code null} for a template written directly.
     */
    public record TemplateExpression(TemplateString template, @Nullable PredicateNode predicate) implements Expression {
        public TemplateExpression(TemplateString template) {
            this(template, null);
        }
    }

    /**
     * Takes the place of the WHERE clause in a statement without a condition on the table of a single-table hierarchy.
     *
     * <p>The table holds the rows of every subtype. The clause selects the rows of the subtype the statement reads, by
     * the discriminator, and renders nothing when the statement reads the rows of them all. Which of the two it is
     * depends on what the statement selects, so it is decided where the statement as a whole is known.</p>
     *
     * @param subtype the subtype the statement reads, or {@code null} for the rows of every subtype.
     * @since 1.18
     */
    public record SubtypeRows(@Nullable Class<? extends Data> subtype) implements Element {
        public SubtypeRows() {
            this(null);
        }
    }

    /**
     * Marks the place of the joins of the FROM element, where the statement has something between the two. The joins
     * follow the table itself in a statement without it.
     *
     * @since 1.18
     */
    public record JoinedTables() implements Element {}

    /**
     * States that the rows of the statement are distinct, and renders nothing. The ordering that follows can then only
     * name columns of the select list.
     *
     * @since 1.18
     */
    public record DistinctRows() implements Element {}

    /**
     * Renders a WHERE condition from the expression, or from {@code bindVars} placeholders for batch execution.
     *
     * <p>{@code bindVarsKey} compiles the bind-vars condition for a specific key, so a raw key value can supply
     * every column; query plans use this to bind key lookups without a full record.</p>
     *
     * @param subtype the subtype of a single-table hierarchy whose rows the condition is tested on, or {@code null} for
     *                the rows of the whole table.
     */
    public record Where(@Nullable Expression expression, @Nullable BindVars bindVars,
                        @Nullable Metamodel<?, ?> bindVarsKey, @Nullable Class<? extends Data> subtype) implements Element {
        public Where(@Nullable Expression expression, @Nullable BindVars bindVars) {
            this(expression, bindVars, null);
        }
        public Where(@Nullable Expression expression, @Nullable BindVars bindVars,
                     @Nullable Metamodel<?, ?> bindVarsKey) {
            this(expression, bindVars, bindVarsKey, null);
        }

        /**
         * Returns this condition carrying the discriminator of a subtype of a single-table hierarchy: the rendered
         * WHERE clause selects the subtype's rows before it tests the condition. A condition without expression and bind
         * variables renders the discriminator alone.
         *
         * @param subtype the subtype whose rows the statement reads or writes.
         */
        public Where withDiscriminator(Class<? extends Data> subtype) {
            return new Where(expression, bindVars, bindVarsKey, subtype);
        }
    }

    /**
     * Renders the DELETE target: the table name under the given alias. An empty alias lets the template derive one.
     */
    public record Delete(Class<? extends Data> table, String alias) implements Element {
        public Delete {
            requireNonNull(table, "table");
            requireNonNull(alias, "alias");
        }
        public Delete(Class<? extends Data> table) {
            this(table, "");
        }
    }

    /** What a FROM clause or join reads from: a mapped table, or a template such as a subquery. */
    public sealed interface Source {

        /** The type whose rows the source holds, or {@code null} for a template that stands for no type. */
        @Nullable Class<? extends Data> type();
    }
    public record TableSource(Class<? extends Data> table) implements Source {
        @Override
        public Class<? extends Data> type() {
            return table;
        }
    }

    /**
     * @param template the template to read from.
     * @param type the type whose query the template is, or {@code null} for a template that stands for no type.
     */
    public record TemplateSource(TemplateString template, @Nullable Class<? extends Data> type) implements Source {
        public TemplateSource(TemplateString template) {
            this(template, null);
        }
    }

    /** What a join joins onto: a table whose join condition is derived, or a template supplying the ON clause. */
    public sealed interface Target {}

    /**
     * @param table the table to join against.
     * @param sourceKey the foreign key of the joined table the join matches, or {@code null} when the table joined on
     *                  holds the key, or the key is resolved from the table types.
     * @param targetKey the foreign key of the table joined on the join matches, resolved for a graph-derived join or
     *                  named by the join, or {@code null} when the joined table holds the key, or the key is resolved
     *                  from the table types. With {@code sourceKey}, both keys reference one table and the join
     *                  matches them with each other.
     * @param condition a condition the ON clause adds to the derived one, or {@code null} for none.
     */
    public record TableTarget(Class<? extends Data> table,
                              @Nullable RecordField sourceKey,
                              @Nullable RecordField targetKey,
                              @Nullable PredicateNode condition) implements Target {
        public TableTarget {
            requireNonNull(table, "table");
        }
        public TableTarget(Class<? extends Data> table) {
            this(table, null, null, null);
        }
    }
    /** An ON condition supplied as a template fragment. */
    public record TemplateTarget(TemplateString template) implements Target {}
    /**
     * An ON condition supplied as a predicate that relates the joined table through no key the join could resolve,
     * so the predicate is the whole condition.
     *
     * @param predicate the predicate.
     */
    public record PredicateTarget(PredicateNode predicate) implements Target {
        public PredicateTarget {
            requireNonNull(predicate, "predicate");
        }
    }

    /**
     * Renders the FROM clause: the source under the given alias (empty derives one). With {@code autoJoin}, the
     * root table's foreign key graph is expanded into derived joins, so the statement can select and reference the
     * related tables.
     */
    public record From(Source source, String alias, boolean autoJoin) implements Element {
        public From {
            requireNonNull(source, "source");
            requireNonNull(alias, "alias");
        }
        public From(Class<? extends Data> table, boolean autoJoin) {
            this(new TableSource(table), "", autoJoin);
        }
        public From(TemplateString template) {
            this(new TemplateSource(template), "", false);
        }
    }

    /**
     * Renders the qualified table name, followed by the alias when one is given. Used to name a table verbatim
     * inside a template, for example in a custom join or correlation.
     */
    public record Table(Class<? extends Data> table, String alias) implements Element {
        public Table {
            requireNonNull(table, "table");
            requireNonNull(alias, "alias");
        }
        public Table(Class<? extends Data> table) {
            this(table, "");
        }
    }

    /**
     * Renders the alias the table resolved to, looked up by type within the given scope. The scope selects where
     * the lookup may resolve: the current template, the enclosing template of a correlated subquery, or both.
     */
    public record Alias(Class<? extends Data> table, ResolveScope scope) implements Element {
        public Alias {
            requireNonNull(table, "table");
            requireNonNull(scope, "scope");
        }
    }

    /**
     * Renders exactly one column: the alias-qualified column the path resolves to, resolved like a predicate would
     * resolve it, so a foreign key names its foreign key column on the referencing table. A bare metamodel
     * interpolated into a template becomes this element.
     *
     * <p>A path that resolves to more than one column is rejected: this placeholder may sit in arbitrary SQL, where
     * splicing in a column list would produce broken statements. List contexts use {@link Columns} instead.</p>
     *
     * <p>A path named in the enclosing query through {@code Metamodel.outer} resolves there,
     * whatever scope it is given.</p>
     */
    public record Column(Metamodel<?, ?> field, ResolveScope scope) implements Element {
        public Column {
            requireNonNull(field, "field");
            requireNonNull(scope, "scope");
            if (OuterPaths.isOuter(field)) {
                field = OuterPaths.strip(field);
                scope = ResolveScope.OUTER;
            }
        }
    }

    /**
     * Renders every column the metamodel resolves to, comma-separated, for list contexts such as GROUP BY and
     * ORDER BY.
     *
     * <p>A single-column path renders exactly like {@link Column}. A multi-column path (a foreign key to a table
     * with a compound primary key, or an inline record) expands to each of its columns. Resolution matches
     * predicate resolution: the columns are the ones the metamodel resolves to on the table that holds them, so a
     * foreign key expands to its foreign key column(s) on the referencing table without joining the referenced
     * table.</p>
     *
     * <p>A single element carries every path the clause renders at that position, so a path the statement
     * requires but the caller did not write can be added where the grouping is resolved.</p>
     *
     * <p>{@code clause} states where the columns land and, for ORDER BY, in which direction. It carries the
     * direction rather than a separate flag because sort direction is meaningless in a GROUP BY, and because the
     * two clauses resolve a key reached through a foreign key differently: see {@link Clause#GROUP_BY}.</p>
     *
     * @since 1.13
     */
    public record Columns(List<Metamodel<?, ?>> fields, ResolveScope scope, Clause clause) implements Element {
        public Columns {
            fields = List.copyOf(requireNonNull(fields, "fields"));
            if (fields.isEmpty()) {
                throw new IllegalArgumentException("Columns requires at least one path.");
            }
            requireNonNull(scope, "scope");
            requireNonNull(clause, "clause");
        }
    }

    /**
     * The clause a {@link Columns} element renders into, and for ORDER BY the sort direction.
     *
     * @since 1.14
     */
    public enum Clause {
        /**
         * GROUP BY. A path naming the primary key of a table reached through a foreign key resolves to the
         * referenced table's own key column when that table is part of the query, instead of collapsing to the
         * foreign key column on the referencing table.
         *
         * <p>The two columns hold the same value, guaranteed by the foreign key constraint, so which one is named
         * is a matter of the statement the database will accept. Grouping is where that matters: functional
         * dependency is resolved syntactically and per table, so a statement that projects the referenced table's
         * columns while grouping by the referencing table's foreign key column is rejected by every dialect that
         * enforces the rule, even though the grouping determines exactly one row. Naming the referenced table's key
         * costs nothing, because a query that projects its columns has already joined it.</p>
         */
        GROUP_BY,

        /**
         * ORDER BY, ascending. Ordering places no requirement on which of two equal columns is named, so the
         * foreign key column on the referencing table is used, sparing a join where the referenced table is not
         * otherwise part of the query. Where the rows are grouped or distinct, it names the column that the grouping or
         * the select list names.
         */
        ORDER_BY_ASCENDING,

        /**
         * ORDER BY, descending: as {@link #ORDER_BY_ASCENDING}, with every expanded column followed by
         * {@code DESC}.
         */
        ORDER_BY_DESCENDING;

        /**
         * Returns whether this clause sorts descending.
         */
        public boolean isDescending() {
            return this == ORDER_BY_DESCENDING;
        }
    }

    /**
     * A bind parameter: positional ({@code ?}) when unnamed, named ({@code :name}) otherwise. Holds the
     * database-ready value; conversions are applied when the element is created.
     */
    public record Param(@Nullable String name, @Nullable Object dbValue) implements Element {
        public Param(@Nullable String name, @Nullable Object value, Function<Object, ?> converter) {
            this(name, requireNonNull(converter, "converter").apply(value));
        }

        @Override
        public String toString() {
            return name == null ? "?" : ":%s".formatted(name);
        }
    }

    /**
     * One bind-variable slot in a batch template: the extractor reads the value from each record at execution time,
     * so the same compiled statement serves every record in the batch.
     */
    public record BindVar(BindVars bindVars, Function<Data, ?> extractor) implements Element {
        public BindVar {
            requireNonNull(bindVars, "bindVars");
            requireNonNull(extractor, "extractor");
        }
    }

    /**
     * Renders a nested template as a subquery. With {@code correlate}, the subquery may resolve aliases from the
     * enclosing template; without it, the subquery is self-contained.
     */
    public record Subquery(TemplateString template, boolean correlate) implements Element {}

    /**
     * Renders the columns by which a table takes part in a relation: the foreign key columns on the table holding the
     * foreign key, or the primary key columns on the table it references. The columns are qualified with the table's
     * alias, resolved in the given scope.
     *
     * @param table the table whose columns render.
     * @param foreignKey the foreign key field of the relation.
     * @param holdsKey {@code true} if {@code table} holds the foreign key, {@code false} if it is referenced by it.
     * @param scope where the table's alias resolves.
     * @since 1.16
     */
    public record RelationKey(Class<? extends Data> table, RecordField foreignKey, boolean holdsKey, ResolveScope scope) implements Element {
        public RelationKey {
            requireNonNull(table, "table");
            requireNonNull(foreignKey, "foreignKey");
            requireNonNull(scope, "scope");
        }
    }

    /**
     * Renders the condition that relates a row of a subquery's table to a row of the enclosing query: each key column
     * of the inner table equal to its counterpart on the outer table.
     *
     * <p>With an {@code outerForeignKey}, the outer table is not the table the relation references but a table holding
     * a foreign key to it: the inner table's foreign key columns equal the outer table's columns of that foreign key, so
     * the referenced table is related without being read.</p>
     *
     * @param inner the subquery's table, whose alias resolves in the subquery.
     * @param outer the enclosing query's table, whose alias resolves in the enclosing query.
     * @param foreignKey the foreign key field of the relation.
     * @param innerHoldsKey {@code true} if {@code inner} holds the foreign key, {@code false} if {@code outer} does.
     * @param outerForeignKey the foreign key field of {@code outer} that references the same table as
     *                        {@code foreignKey}, or {@code null} when {@code outer} is the table of the relation itself.
     * @since 1.16
     */
    public record Correlation(Class<? extends Data> inner,
                              Class<? extends Data> outer,
                              RecordField foreignKey,
                              boolean innerHoldsKey,
                              @Nullable RecordField outerForeignKey) implements Element {
        public Correlation {
            requireNonNull(inner, "inner");
            requireNonNull(outer, "outer");
            requireNonNull(foreignKey, "foreignKey");
            if (outerForeignKey != null && !innerHoldsKey) {
                throw new IllegalArgumentException("A correlation through a foreign key of the outer table needs the inner table to hold the foreign key.");
            }
        }

        public Correlation(Class<? extends Data> inner, Class<? extends Data> outer, RecordField foreignKey, boolean innerHoldsKey) {
            this(inner, outer, foreignKey, innerHoldsKey, null);
        }
    }

    /** Raw SQL rendered verbatim, bypassing the template's safety checks. */
    public record Unsafe(String sql) implements Element {
        public Unsafe {
            requireNonNull(sql, "sql");
        }
    }
}
