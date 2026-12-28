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
 * Names the type whose rows connect a list of a projection to that projection, and the foreign key the list follows.
 *
 * <p>A list of a projection holds the rows that refer to the projection's row. Storm finds the connection itself where
 * there is one answer: the elements have one foreign key to the source of the projection, or one coupling table
 * connects the two, which is an entity whose primary key is a foreign key to each side. This annotation states the
 * connection where there is more than one answer, or none that Storm can pick.</p>
 *
 * <p>The named type has a foreign key to the source of the projection. The list holds its rows when the elements are of
 * that type or a projection of it, and otherwise the rows they refer to:</p>
 *
 * <p>Java:
 * <pre>{@code
 * record Review(@PK Integer id, @FK User user, @FK Product product, int stars) implements Entity<Integer> {}
 * record Message(@PK Integer id, @FK User sender, @FK User recipient, String text) implements Entity<Integer> {}
 *
 * @ProjectionOf(User.class)
 * record UserView(Integer id,
 *                 @Through(Review.class) List<Product> reviewed,
 *                 @Through(value = Message.class, by = "recipient") List<Message> inbox
 * ) implements Projection<Integer> {}
 * }</pre>
 *
 * <p>Kotlin:
 * <pre>{@code
 * data class Review(@PK val id: Int, @FK val user: User, @FK val product: Product, val stars: Int) : Entity<Int>
 * data class Message(@PK val id: Int, @FK val sender: User, @FK val recipient: User, val text: String) : Entity<Int>
 *
 * @ProjectionOf(User::class)
 * data class UserView(
 *     val id: Int,
 *     @Through(Review::class) val reviewed: List<Product>,
 *     @Through(Message::class, by = "recipient") val inbox: List<Message>
 * ) : Projection<Int>
 * }</pre>
 *
 * <p>The named type maps a table or a query by itself. A list that holds the rows it refers to needs a type that maps a
 * table, with a primary key and one foreign key to the elements besides the one the list follows. An element is in such
 * a list once for every row that refers to it, in the order of the primary key of the elements.</p>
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
 *                  @Through(value = Pet.class, joined = true) List<PetView> pets
 * ) implements Projection<Integer> {}
 * }</pre>
 *
 * <p>Kotlin:
 * <pre>{@code
 * @ProjectionOf(Owner::class)
 * data class OwnerView(
 *     val id: Int,
 *     val firstName: String,
 *     @Through(Pet::class, joined = true) val pets: List<PetView>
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
 * @see ProjectionOf
 * @since 1.18
 */
@Target({RECORD_COMPONENT, PARAMETER})
@Retention(RUNTIME)
public @interface Through {

    /**
     * The type whose rows refer to the projection.
     */
    Class<? extends Data> value();

    /**
     * The foreign key of that type which the list follows: the name of its component, or the path to it through an
     * inline record. It is needed where the type refers to the source of the projection by more than one foreign key.
     */
    String by() default "";

    /**
     * Whether the list is read in the statement that reads the projection, instead of by a statement of its own.
     */
    boolean joined() default false;
}
