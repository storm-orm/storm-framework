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

import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IN;

import java.util.List;
import st.orm.Data;
import st.orm.Navigable;
import st.orm.Operator;
import st.orm.PersistenceException;
import st.orm.Ref;
import st.orm.SqlTemplateException;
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
 * var adults = where(User_.city, city)
 *         .and(where(User_.role, adminRole)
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
     * A predicate that compares the path with the values, using the operator.
     *
     * @param path the path to compare.
     * @param operator the operator.
     * @param values the values to compare with.
     * @param <T> the root table of the path.
     * @param <V> the type of the path.
     * @return the predicate.
     * @throws PersistenceException if a value is null.
     */
    @SafeVarargs
    public static <T extends Data, V> PredicateBuilder<T, ?, ?> where(Navigable<T, V> path,
                                                                     Operator operator,
                                                                     V... values) {
        List<V> list;
        try {
            list = List.of(values);
        } catch (NullPointerException e) {
            throw new PersistenceException(new SqlTemplateException("Null value not allowed."));
        }
        return of(PredicateBuilderFactory.<T, Object, V>create(path.asMetamodel(), operator, list));
    }

    /**
     * A predicate that compares the path with the values, using the operator.
     *
     * @param path the path to compare.
     * @param operator the operator.
     * @param values the values to compare with.
     * @param <T> the root table of the path.
     * @param <V> the type of the path.
     * @return the predicate.
     */
    @SuppressWarnings("unchecked")
    public static <T extends Data, V> PredicateBuilder<T, ?, ?> where(Navigable<T, V> path,
                                                                     Operator operator,
                                                                     Iterable<? extends V> values) {
        return of(PredicateBuilderFactory.<T, Object, V>create(path.asMetamodel(), operator, (Iterable<V>) values));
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
                                                                     Operator operator,
                                                                     Navigable<?, V> other) {
        return of(PredicateBuilderFactory.<T, Object, V>compare(path.asMetamodel(), operator, other.asMetamodel()));
    }

    /**
     * A predicate that matches the rows with the value at the path: a plain value, or a record the path refers to. It
     * is the short form of {@link Operator#EQUALS}; every other comparison names its operator.
     *
     * @param path the path to match.
     * @param value the value to match.
     * @param <T> the root table of the path.
     * @param <V> the type of the path.
     * @return the predicate.
     */
    public static <T extends Data, V> PredicateBuilder<T, ?, ?> where(Navigable<T, V> path, V value) {
        // A path whose type is inferred, such as an inline Metamodel.of(...), accepts an operator as its value.
        if (value instanceof Operator operator) {
            return where(path, operator, List.<V>of());
        }
        return where(path, EQUALS, value);
    }

    /**
     * A predicate that matches the rows with one of the values at the path: plain values, or records the path refers
     * to. It is the short form of {@link Operator#IN}.
     *
     * @param path the path to match.
     * @param values the values to match.
     * @param <T> the root table of the path.
     * @param <V> the type of the path.
     * @return the predicate.
     */
    public static <T extends Data, V> PredicateBuilder<T, ?, ?> where(Navigable<T, V> path,
                                                                     Iterable<? extends V> values) {
        return where(path, IN, values);
    }

    /**
     * A predicate that matches the rows whose path refers to the record of the ref.
     *
     * @param path the path to a record.
     * @param ref the ref to match.
     * @param <T> the root table of the path.
     * @param <V> the type of the record.
     * @return the predicate.
     */
    public static <T extends Data, V extends Data> PredicateBuilder<T, ?, ?> where(Navigable<T, V> path, Ref<V> ref) {
        return of(PredicateBuilderFactory.<T, Object, V>createRef(path.asMetamodel(), EQUALS, List.of(ref)));
    }

    /**
     * A predicate that matches the rows whose path refers to the record of one of the refs.
     *
     * @param path the path to a record.
     * @param refs the refs to match.
     * @param <T> the root table of the path.
     * @param <V> the type of the record.
     * @return the predicate.
     */
    @SuppressWarnings("unchecked")
    public static <T extends Data, V extends Data> PredicateBuilder<T, ?, ?> whereRef(
            Navigable<T, V> path,
            Iterable<? extends Ref<V>> refs
    ) {
        return of(PredicateBuilderFactory.<T, Object, V>createRef(path.asMetamodel(), IN, (Iterable<Ref<V>>) refs));
    }

    private static <T extends Data, R, ID> PredicateBuilder<T, R, ID> of(
            st.orm.core.template.PredicateBuilder<T, R, ID> core
    ) {
        return PredicateBuilderImpl.of(core);
    }
}
