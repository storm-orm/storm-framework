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
package st.orm.core.template;

import java.util.List;
import st.orm.Data;
import st.orm.Navigable;
import st.orm.Operator;
import st.orm.Operator.Check;
import st.orm.Operator.Comparison;
import st.orm.Operator.Membership;
import st.orm.Operator.Range;
import st.orm.PersistenceException;
import st.orm.Ref;
import st.orm.SqlTemplateException;
import st.orm.core.template.impl.PredicateBuilderFactory;

/**
 * A builder for constructing the WHERE clause of the query.
 *
 * @param <T>  the type of the table being queried.
 * @param <R>  the type of the result.
 * @param <ID> the type of the primary key.
 */
public abstract class WhereBuilder<T extends Data, R, ID> implements SubqueryTemplate {

    /**
     * A predicate that always evaluates to true.
     *
     * <p>It renders as {@code 1 = 1}, a comparison every database reads as a condition, where a boolean literal is
     * not one on SQL Server or on Oracle before 23.</p>
     */
    public final PredicateBuilder<T, R, ID> TRUE() {
        return where(TemplateString.of("1 = 1"));
    }

    /**
     * A predicate that always evaluates to false.
     *
     * <p>It renders as {@code 1 <> 1}, a comparison every database reads as a condition, where a boolean literal is
     * not one on SQL Server or on Oracle before 23.</p>
     */
    public final PredicateBuilder<T, R, ID> FALSE() {
        return where(TemplateString.of("1 <> 1"));
    }

    /**
     * Adds an <code>EXISTS</code> condition to the WHERE clause using the specified subquery.
     *
     * <p>This method appends an <code>EXISTS</code> clause to the current query's WHERE condition.
     * It checks whether the provided subquery returns any rows, allowing you to filter results based
     * on the existence of related data. This is particularly useful for constructing queries that need
     * to verify the presence of certain records in a related table or subquery.
     *
     * @param subquery the subquery to check for existence.
     * @return the updated {@link PredicateBuilder} with the EXISTS condition applied.
     */
    public abstract PredicateBuilder<T, R, ID> exists(QueryBuilder<?, ?, ?> subquery);

    /**
     * Adds an <code>NOT EXISTS</code> condition to the WHERE clause using the specified subquery.
     *
     * <p>This method appends an <code>NOT EXISTS</code> clause to the current query's WHERE condition.
     * It checks whether the provided subquery returns any rows, allowing you to filter results based
     * on the existence of related data. This is particularly useful for constructing queries that need
     * to verify the absence of certain records in a related table or subquery.
     *
     * @param subquery the subquery to check for existence.
     * @return the updated {@link PredicateBuilder} with the NOT EXISTS condition applied.
     */
    public abstract PredicateBuilder<T, R, ID> notExists(QueryBuilder<?, ?, ?> subquery);

    /**
     * Adds a condition to the WHERE clause that matches the specified primary key of the table.
     *
     * @param id the id to match.
     * @return the predicate builder.
     */
    public abstract PredicateBuilder<T, R, ID> whereId(ID id);

    /**
     * Adds a condition to the WHERE clause that matches the specified primary key of the table, expressed by a ref.
     *
     * @param ref the ref to match.
     * @return the predicate builder.
     * @since 1.3
     */
    public abstract PredicateBuilder<T, R, ID> whereRef(Ref<T> ref);

    /**
     * Adds a condition to the WHERE clause that matches the specified record.
     *
     * @param record the record to match.
     * @return the predicate builder.
     */
    public abstract PredicateBuilder<T, R, ID> where(T record);

    /**
     * Adds a condition to the WHERE clause that matches the specified primary keys of the table.
     *
     * @param it the ids to match.
     * @return the predicate builder.
     * @since 1.2
     */
    public abstract PredicateBuilder<T, R, ID> whereId(Iterable<? extends ID> it);

    /**
     * Adds a condition to the WHERE clause that matches the specified primary keys of the table, expressed by a ref.
     *
     * @param it the refs to match.
     * @return the predicate builder.
     * @since 1.3
     */
    public abstract PredicateBuilder<T, R, ID> whereRef(Iterable<? extends Ref<T>> it);

    /**
     * Adds a condition to the WHERE clause that matches the specified records.
     *
     * @param it the records to match.
     * @return the predicate builder.
     */
    public abstract PredicateBuilder<T, R, ID> where(Iterable<? extends T> it);

    /**
     * Adds a condition to the WHERE clause that tests the column at the specified path with an operator that takes
     * no value, such as {@link Operator#IS_NULL}.
     *
     * @param path     the path to the column in the table graph.
     * @param operator the operator to test the column with.
     * @param <V>      the type of the column.
     * @return the predicate builder.
     * @since 1.17
     */
    public final <V> PredicateBuilder<T, R, ID> where(Navigable<? extends T, V> path, Check operator) {
        return values(path, operator, List.of());
    }

    /**
     * Adds a condition to the WHERE clause that compares the column at the specified path with a value, such as with
     * {@link Operator#EQUALS}. The value is of the type of the path: a plain value, or a record for a path to a
     * related table.
     *
     * @param path     the path to the column in the table graph.
     * @param operator the operator to use for the comparison.
     * @param value    the value to compare with.
     * @param <V>      the type of the column.
     * @return the predicate builder.
     * @throws PersistenceException if the value is null.
     * @since 1.17
     */
    public final <V> PredicateBuilder<T, R, ID> where(Navigable<? extends T, V> path,
                                                      Comparison operator,
                                                      V value) {
        return values(path, operator, operands(value));
    }

    /**
     * Adds a condition to the WHERE clause that compares the column at the specified path with a lower and an upper
     * bound, such as with {@link Operator#BETWEEN}.
     *
     * @param path     the path to the column in the table graph.
     * @param operator the operator to use for the comparison.
     * @param lower    the lower bound.
     * @param upper    the upper bound.
     * @param <V>      the type of the column.
     * @return the predicate builder.
     * @throws PersistenceException if a bound is null.
     * @since 1.17
     */
    public final <V> PredicateBuilder<T, R, ID> where(Navigable<? extends T, V> path,
                                                      Range operator,
                                                      V lower,
                                                      V upper) {
        return values(path, operator, operands(lower, upper));
    }

    /**
     * Adds a condition to the WHERE clause that compares the column at the specified path with a list of values,
     * such as with {@link Operator#IN}. The values are of the type of the path: plain values, or records for a path
     * to a related table.
     *
     * @param path     the path to the column in the table graph.
     * @param operator the operator to use for the comparison.
     * @param values   the values to compare with.
     * @param <V>      the type of the column.
     * @return the predicate builder.
     * @since 1.17
     */
    public final <V> PredicateBuilder<T, R, ID> where(Navigable<? extends T, V> path,
                                                      Membership operator,
                                                      Iterable<? extends V> values) {
        return values(path, operator, values);
    }

    /**
     * Adds a condition to the WHERE clause that compares the column at the specified path with the column at another
     * path of the query, such as a foreign key with a foreign key to the same table. Both paths resolve as they do in
     * a value comparison: to a table of the query, or to a path joined on demand; a path on a table outside the query
     * is refused when the query is built. A multi-column path compares component-wise with a path of as many columns.
     *
     * @param path     the path to the column on the left of the operator.
     * @param operator the operator to use for the comparison.
     * @param other    the path to the column on the right of the operator.
     * @param <V>      the type of the value both columns hold.
     * @return the predicate builder.
     * @since 1.16
     */
    public final <V> PredicateBuilder<T, R, ID> where(Navigable<? extends T, V> path,
                                                      Comparison operator,
                                                      Navigable<?, V> other) {
        return PredicateBuilderFactory.compareWithId(path.asMetamodel(), operator, other.asMetamodel());
    }

    /**
     * Adds a condition to the WHERE clause that compares the related table at the specified path with a ref, such as
     * with {@link Operator#EQUALS}.
     *
     * @param path     the path to the related table in the table graph.
     * @param operator the operator to use for the comparison.
     * @param ref      the ref to compare with.
     * @param <V>      the type of the related table.
     * @return the predicate builder.
     * @throws PersistenceException if the ref is null.
     * @since 1.17
     */
    public final <V extends Data> PredicateBuilder<T, R, ID> whereRef(Navigable<? extends T, V> path,
                                                                     Comparison operator,
                                                                     Ref<V> ref) {
        return refs(path, operator, operands(ref));
    }

    /**
     * Adds a condition to the WHERE clause that compares the related table at the specified path with a list of
     * refs, such as with {@link Operator#IN}.
     *
     * @param path     the path to the related table in the table graph.
     * @param operator the operator to use for the comparison.
     * @param refs     the refs to compare with.
     * @param <V>      the type of the related table.
     * @return the predicate builder.
     * @since 1.17
     */
    public final <V extends Data> PredicateBuilder<T, R, ID> whereRef(Navigable<? extends T, V> path,
                                                                     Membership operator,
                                                                     Iterable<? extends Ref<V>> refs) {
        return refs(path, operator, refs);
    }

    private <V> PredicateBuilder<T, R, ID> values(Navigable<? extends T, V> path,
                                                  Operator operator,
                                                  Iterable<? extends V> values) {
        return PredicateBuilderFactory.createWithId(path.asMetamodel(), operator, values);
    }

    private <V extends Data> PredicateBuilder<T, R, ID> refs(Navigable<? extends T, V> path,
                                                             Operator operator,
                                                             Iterable<? extends Ref<V>> refs) {
        return PredicateBuilderFactory.createRefWithId(path.asMetamodel(), operator, refs);
    }

    @SafeVarargs
    static <V> List<V> operands(V... operands) {
        try {
            return List.of(operands);
        } catch (NullPointerException e) {
            throw new PersistenceException(new SqlTemplateException("Null value not allowed."));
        }
    }

    /**
     * Appends a custom expression to the WHERE clause.
     *
     * @param template the expression to add.
     * @return the predicate builder.
     */
    public abstract PredicateBuilder<T, R, ID> where(TemplateString template);
}
