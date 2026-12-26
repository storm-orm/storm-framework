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
 * Reads a list of a projection in the statement that reads the projection.
 *
 * <p>A list of a projection is read by a statement of its own, for all rows of the projection at once. A list with
 * this annotation is joined to those rows instead, which saves the round trip to the database. The result is the
 * same:</p>
 *
 * <p>Java:
 * <pre>{@code
 * @ProjectionOf(Owner.class)
 * record OwnerWithPets(@PK Integer id, String firstName, @Joined List<PetName> pets) implements Projection<Integer> {}
 * }</pre>
 *
 * <p>Kotlin:
 * <pre>{@code
 * @ProjectionOf(Owner::class)
 * data class OwnerWithPets(@PK val id: Int, val firstName: String, @Joined val pets: List<PetName>) : Projection<Int>
 * }</pre>
 *
 * <p>It suits a projection that is read a few rows at a time, such as one row or a page, with short lists. Every row of
 * the list repeats the columns of the row that holds it, and a statement that joins the lists of many rows can make the
 * database read the whole table of the elements. Such a read is faster without the annotation.</p>
 *
 * <p>The annotation applies to the list it is on. A list inside the elements is joined to them when it carries the
 * annotation as well. One list of a projection can carry it, because two would multiply each other's rows.</p>
 *
 * <p>A query whose rows cannot be joined to a list reads the list by a statement of its own. That is a query that is
 * distinct or grouped, that joins a table explicitly, that locks its rows or carries a hint, that fetches a reference,
 * that orders its rows by an expression, or that is written as a SQL template.</p>
 *
 * @see ProjectionOf
 * @since 1.18
 */
@Target({RECORD_COMPONENT, PARAMETER})
@Retention(RUNTIME)
public @interface Joined {}
