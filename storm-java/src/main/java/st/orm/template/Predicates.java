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
package st.orm.template;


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
import st.orm.core.template.impl.PredicateBuilderFactory;
import st.orm.template.impl.QueryBuilderImpl.PredicateBuilderImpl;

/**
 * Builds predicates as values, outside a query builder.
 *
 * <p>A predicate built here is stored, reused and combined with {@link PredicateBuilder#and} and
 * {@link PredicateBuilder#or}, and passed to the methods that take a predicate: {@link QueryBuilder#where},
 * {@link QueryBuilder#having}, {@link QueryBuilder#orderFirst} and the repository methods such as {@code findAll}
 * and {@code count}.
 *
 * <pre>{@code
 * import static st.orm.template.Predicates.where;
 *
 * var adults = where(User_.city, EQUALS, city)
 *         .and(where(User_.role, EQUALS, adminRole)
 *                 .or(where(User_.birthDate, LESS_THAN_OR_EQUAL, cutoff)));
 *
 * List<User> found = users.findAll(adults);
 * long count = users.count(adults);
 * }</pre>
 *
 * <p>The methods mirror the path forms of {@link WhereBuilder}, which builds the same predicates inside
 * {@code where(it -> ...)}.
 *
 * @since 1.17
 */
public final class Predicates {

    private Predicates() {
    }

    /**
     * A predicate that tests the path with an operator that takes no value, such as {@link Operator#IS_NULL}.
     *
     * @param path the path to test.
     * @param operator the operator.
     * @param <T> the root table of the path.
     * @param <V> the type of the path.
     * @return the predicate.
     */
    public static <T extends Data, V> PredicateBuilder<T, ?, ?> where(Navigable<T, V> path, Check operator) {
        return values(path, operator, List.of());
    }

    /**
     * A predicate that compares the path with a value, such as with {@link Operator#EQUALS}. The value is of the type
     * of the path: a plain value, or a record for a path to a related table.
     *
     * @param path the path to compare.
     * @param operator the operator.
     * @param value the value to compare with.
     * @param <T> the root table of the path.
     * @param <V> the type of the path.
     * @return the predicate.
     * @throws PersistenceException if the value is null.
     */
    public static <T extends Data, V> PredicateBuilder<T, ?, ?> where(Navigable<T, V> path,
                                                                     Comparison operator,
                                                                     V value) {
        return values(path, operator, WhereBuilder.operands(value));
    }

    /**
     * A predicate that compares the path with a lower and an upper bound, such as with {@link Operator#BETWEEN}.
     *
     * @param path the path to compare.
     * @param operator the operator.
     * @param lower the lower bound.
     * @param upper the upper bound.
     * @param <T> the root table of the path.
     * @param <V> the type of the path.
     * @return the predicate.
     * @throws PersistenceException if a bound is null.
     */
    public static <T extends Data, V> PredicateBuilder<T, ?, ?> where(Navigable<T, V> path,
                                                                     Range operator,
                                                                     V lower,
                                                                     V upper) {
        return values(path, operator, WhereBuilder.operands(lower, upper));
    }

    /**
     * A predicate that compares the path with a list of values, such as with {@link Operator#IN}. The values are of
     * the type of the path: plain values, or records for a path to a related table.
     *
     * @param path the path to compare.
     * @param operator the operator.
     * @param values the values to compare with.
     * @param <T> the root table of the path.
     * @param <V> the type of the path.
     * @return the predicate.
     */
    public static <T extends Data, V> PredicateBuilder<T, ?, ?> where(Navigable<T, V> path,
                                                                     Membership operator,
                                                                     Iterable<? extends V> values) {
        return values(path, operator, values);
    }

    /**
     * A predicate that compares the path with another path, using the operator.
     *
     * @param path the path to compare.
     * @param operator the operator.
     * @param other the path to compare with.
     * @param <T> the root table of the path.
     * @param <V> the type of both paths.
     * @return the predicate.
     */
    public static <T extends Data, V> PredicateBuilder<T, ?, ?> where(Navigable<T, V> path,
                                                                     Comparison operator,
                                                                     Navigable<?, V> other) {
        return of(PredicateBuilderFactory.<T, Object, V>compare(path.asMetamodel(), operator, other.asMetamodel()));
    }

    /**
     * A predicate that compares the related table at the path with a ref, such as with {@link Operator#EQUALS}.
     *
     * @param path the path to a related table.
     * @param operator the operator.
     * @param ref the ref to compare with.
     * @param <T> the root table of the path.
     * @param <V> the type of the related table.
     * @return the predicate.
     * @throws PersistenceException if the ref is null.
     */
    public static <T extends Data, V extends Data> PredicateBuilder<T, ?, ?> whereRef(Navigable<T, V> path,
                                                                                     Comparison operator,
                                                                                     Ref<V> ref) {
        return refs(path, operator, WhereBuilder.operands(ref));
    }

    /**
     * A predicate that compares the related table at the path with a list of refs, such as with
     * {@link Operator#IN}.
     *
     * @param path the path to a related table.
     * @param operator the operator.
     * @param refs the refs to compare with.
     * @param <T> the root table of the path.
     * @param <V> the type of the related table.
     * @return the predicate.
     */
    public static <T extends Data, V extends Data> PredicateBuilder<T, ?, ?> whereRef(
            Navigable<T, V> path,
            Membership operator,
            Iterable<? extends Ref<V>> refs
    ) {
        return refs(path, operator, refs);
    }

    private static <T extends Data, V> PredicateBuilder<T, ?, ?> values(Navigable<T, V> path,
                                                                        Operator operator,
                                                                        Iterable<? extends V> values) {
        return of(PredicateBuilderFactory.<T, Object, Object, V>createWithId(path.asMetamodel(), operator, values));
    }

    private static <T extends Data, V extends Data> PredicateBuilder<T, ?, ?> refs(
            Navigable<T, V> path,
            Operator operator,
            Iterable<? extends Ref<V>> refs
    ) {
        return of(PredicateBuilderFactory.<T, Object, Object, V>createRefWithId(path.asMetamodel(), operator, refs));
    }

    private static <T extends Data, R, ID> PredicateBuilder<T, R, ID> of(
            st.orm.core.template.PredicateBuilder<T, R, ID> core
    ) {
        return PredicateBuilderImpl.of(core);
    }
}
