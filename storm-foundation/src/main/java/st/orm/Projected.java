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

import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.ElementType.RECORD_COMPONENT;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;

/**
 * States how a component of a projection is read from the source, where its name and type do not tell.
 *
 * <p>Most components of a projection with {@link ProjectionOf} need no annotation. A component takes its column from the
 * component of the source that has the same name, and a list holds the rows that refer to the projection. With this
 * annotation a component takes the column at a path from the source, which gives a column another name, or reads it from
 * a table that a foreign key leads to:</p>
 *
 * <p>Java:
 * <pre>{@code
 * @ProjectionOf(Pet.class)
 * record PetSummary(Integer id,
 *                   @Projected("name") String petName,
 *                   @Projected("owner.lastName") String ownerLastName,
 *                   @Projected("owner.city.name") String cityName
 * ) implements Projection<Integer> {}
 * }</pre>
 *
 * <p>Kotlin:
 * <pre>{@code
 * @ProjectionOf(Pet::class)
 * data class PetSummary(
 *     val id: Int,
 *     @Projected("name") val petName: String,
 *     @Projected("owner.lastName") val ownerLastName: String,
 *     @Projected("owner.city.name") val cityName: String,
 * ) : Projection<Int>
 * }</pre>
 *
 * <p>The path is the one a query on the source uses, as in {@link Metamodel#of(Class, String)}. It follows foreign
 * keys, those that are held as a {@link Ref} included, and inline records, and the query joins the tables on the way.
 * It can lead to a foreign key, whose component holds the record, a projection of it, or a {@code Ref}. A component is
 * nullable when a foreign key on the way to it is, as a row without that key has no value for it.</p>
 *
 * <h2>Lists</h2>
 *
 * <p>Storm finds what connects a list to the projection where there is one answer: the elements have one foreign key to
 * the source of the projection, or one coupling table connects the two, which is an entity whose primary key is a
 * foreign key to each side. In any other case this annotation names the connection:</p>
 *
 * <ul>
 *     <li>The path leads from the elements to the projection. It is needed where more than one foreign key does, or
 *     where the key is further away.</li>
 *     <li>{@link #through()} names the type whose rows connect the two, where Storm cannot tell which one. The path, if
 *     there is one, starts at that type.</li>
 * </ul>
 *
 * <p>Java:
 * <pre>{@code
 * record Review(@PK Integer id, @FK User user, @FK Product product, int stars) implements Entity<Integer> {}
 * record Follow(@PK Integer id, @FK User follower, @FK User followed) implements Entity<Integer> {}
 *
 * @ProjectionOf(User.class)
 * record UserView(Integer id,
 *                 @Projected("recipient") List<Message> inbox,
 *                 @Projected("order.customer") List<OrderLine> purchases,
 *                 @Projected(through = Review.class) List<Product> reviewed,
 *                 @Projected(value = "followed", through = Follow.class) List<UserName> followers
 * ) implements Projection<Integer> {}
 * }</pre>
 *
 * <p>Kotlin:
 * <pre>{@code
 * data class Review(@PK val id: Int, @FK val user: User, @FK val product: Product, val stars: Int) : Entity<Int>
 * data class Follow(@PK val id: Int, @FK val follower: User, @FK val followed: User) : Entity<Int>
 *
 * @ProjectionOf(User::class)
 * data class UserView(
 *     val id: Int,
 *     @Projected("recipient") val inbox: List<Message>,
 *     @Projected("order.customer") val purchases: List<OrderLine>,
 *     @Projected(through = Review::class) val reviewed: List<Product>,
 *     @Projected("followed", through = Follow::class) val followers: List<UserName>,
 * ) : Projection<Int>
 * }</pre>
 *
 * <h2>Joined lists</h2>
 *
 * <p>A list is read by a statement of its own, for all rows of the projection at once. With {@link #joined()} it is
 * joined to those rows instead, which saves the round trip to the database. The result is the same:</p>
 *
 * <p>Java:
 * <pre>{@code
 * @ProjectionOf(Owner.class)
 * record OwnerView(Integer id,
 *                  String firstName,
 *                  @Projected(joined = true) List<PetView> pets
 * ) implements Projection<Integer> {}
 * }</pre>
 *
 * <p>Kotlin:
 * <pre>{@code
 * @ProjectionOf(Owner::class)
 * data class OwnerView(
 *     val id: Int,
 *     val firstName: String,
 *     @Projected(joined = true) val pets: List<PetView>,
 * ) : Projection<Int>
 * }</pre>
 *
 * <p>It suits a projection that is read a few rows at a time, such as one row or a page, with short lists. Every row of
 * the list repeats the columns of the row that holds it, and a statement that joins the lists of many rows can make the
 * database read the whole table of the elements. Such a read is faster without it.</p>
 *
 * <p>One list of a projection can be joined, because two would multiply each other's rows. A list inside the elements
 * is joined to them when it is joined as well. A query whose rows cannot be joined to a list reads the list by a
 * statement of its own: one that is distinct or grouped, that joins a table explicitly, that locks its rows or carries
 * a hint, that fetches a reference, that orders its rows by an expression, or that is written as a SQL template.</p>
 *
 * <p>An annotation that does not apply, or whose path leads nowhere or to a column of another type than the component,
 * is refused: by the metamodel processor where the declarations tell, and when the projection is validated, before a
 * statement runs.</p>
 *
 * @see ProjectionOf
 * @since 1.18
 */
@Target({RECORD_COMPONENT, PARAMETER})
@Retention(RUNTIME)
public @interface Projected {

    /**
     * The path to follow, as the names of the components it passes separated by dots: {@code "owner.city.name"}. For a
     * column it starts at the source of the projection. For a list it starts at the elements, or at the type that
     * {@link #through()} names, and ends at the foreign key to the projection.
     */
    String value() default "";

    /**
     * The type whose rows connect a list to the projection. The default, {@link Data} itself, names none: Storm finds
     * the connection.
     *
     * <p>The list holds the rows of the type when the elements are of that type or a projection of it, and otherwise the
     * rows they refer to. The type maps a table or a query by itself. A list that holds the rows it refers to needs a
     * type that maps a table, with a primary key and one foreign key to the elements besides the one the list follows.
     * An element is in such a list once for every row that refers to it, in the order of the primary key of the
     * elements.</p>
     */
    Class<? extends Data> through() default Data.class;

    /**
     * Whether a list is read in the statement that reads the projection, instead of by a statement of its own.
     */
    boolean joined() default false;
}
