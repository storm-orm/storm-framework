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
package st.orm;

import static java.lang.annotation.ElementType.TYPE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;

/**
 * Projection records marked with this annotation type can specify a SQL query that represents the projection.
 *
 * <p>Schema validation has the database check the query: the query has to be valid, and to return a column for each
 * component of the record, of a type that fits it. A column that is always null takes its type from a cast, as in
 * {@code CAST(NULL AS DATE)}. {@link DbIgnore} on the record leaves the query out of the check.</p>
 *
 * <p>Usage examples:
 *
 * <p>Define a projection record with a SQL query.
 *
 * <p>Java:
 * <pre>{@code
 * @ProjectionQuery("""
 *     SELECT b.id AS basket_id, COUNT(bi.id) AS item_count, COALESCE(SUM(bi.price), 0) AS total_price
 *     FROM basket b
 *       LEFT JOIN basket_item bi ON b.id = bi.basket_id
 *     GROUP BY b.id""")
 * record BasketWithTotals(@PK @FK Basket basket,
 *                         int itemCount,
 *                         BigDecimal totalPrice
 * ) implements Projection<Integer> {}
 * }</pre>
 *
 * <p>Kotlin:
 * <pre>{@code
 * @ProjectionQuery("""
 *     SELECT b.id AS basket_id, COUNT(bi.id) AS item_count, COALESCE(SUM(bi.price), 0) AS total_price
 *     FROM basket b
 *       LEFT JOIN basket_item bi ON b.id = bi.basket_id
 *     GROUP BY b.id""")
 * data class BasketWithTotals(@PK @FK val basket: Basket,
 *                             val itemCount: Int,
 *                             val totalPrice: BigDecimal
 * ) : Projection<Int>
 * }</pre>
 *
 * <p>Then, you can use the projection in a query like this:
 * <pre>{@code
 * List<BasketWithTotals> baskets = ORMTemplate.of(dataSource).projection(BasketWithTotals.class)
 *     .select()
 *     .where(BasketWithTotals_.itemCount, GREATER_THAN, 0)   // Type-safe metamodel.
 *     .getResultList();
 * }</pre>
 *
 * <p>Or use it as a foreign key in an entity.
 *
 * <p>Java:
 * <pre>{@code
 * record User(@PK Integer id,
 *             @FK("basket_id") BasketWithTotals basket
 * ) implements Entity<Integer> {}
 * }</pre>
 *
 * <p>Kotlin:
 * <pre>{@code
 * data class User(@PK val id: Int,
 *                 @FK("basket_id") val basket: BasketWithTotals
 * ) : Entity<Int>
 * }</pre>
 *
 * <p>Then, you can query all users having a basket with at least 1 item:</p>
 * <pre>{@code
 * List<User> users = ORMTemplate.of(dataSource).entity(User.class)
 *     .select()
 *     .where(User_.basket.itemCount, GREATER_THAN, 0)   // Type-safe metamodel.
 *     .getResultList();
 * }</pre>
 */
@Target({TYPE})
@Retention(RUNTIME)
public @interface ProjectionQuery {

    /**
     * The SQL query that represents the projection.
     */
    String value();
}
