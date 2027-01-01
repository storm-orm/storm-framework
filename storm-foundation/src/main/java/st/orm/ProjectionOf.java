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
 * Names the source of a projection, whose rows and mapping the projection reads through.
 *
 * <p>The source is a type that maps a table or a query by itself: an {@link Entity}, a {@link Projection}, with or
 * without a {@link ProjectionQuery}, or a {@link Data} type. The projection reads the rows of its source, and a component
 * takes its column, its role as a key and its value mapping from the source component of the same name, a renamed column
 * and a converter included:</p>
 *
 * <p>Java:
 * <pre>{@code
 * @ProjectionOf(Owner.class)
 * record OwnerSummary(Integer id, String firstName, String lastName) implements Projection<Integer> {}
 * }</pre>
 *
 * <p>Kotlin:
 * <pre>{@code
 * @ProjectionOf(Owner::class)
 * data class OwnerSummary(val id: Int, val firstName: String, val lastName: String) : Projection<Int>
 * }</pre>
 *
 * <p>The annotated type implements {@link Projection}, which has a repository and names the type of the primary key, or
 * {@link Data} alone. A type that is only selected, or only read as the element of a list, needs no more than
 * {@code Data}, and leaves the primary key out where nothing uses it. Both are projections of the source.</p>
 *
 * <p>Every component, a list apart, has the name of a component of the source, or names one by its path with
 * {@link Projected}, which can lead to another table: {@code @Projected("owner.city.name")}. It is a {@link PK}, {@link FK} or
 * {@link UK} where the component of the source is, so the projection does not need to repeat these annotations. A foreign
 * key refers to the type that the key of the source refers to or to a projection of it, and is nullable where that key
 * is.</p>
 *
 * <h2>Lists</h2>
 *
 * <p>A {@code List} of projections or entities holds the rows that refer to the projection's row. The foreign key that
 * connects them is the one the entity of the elements declares, or their source. Where the elements do not refer to the
 * projection, the list holds the rows that the one coupling table connects to it, which is an entity whose primary key
 * is a foreign key to each side. Where there is more than one answer, {@link Projected} names the foreign key to follow
 * or the connecting type:</p>
 *
 * <p>Java:
 * <pre>{@code
 * @ProjectionOf(Owner.class)
 * record OwnerView(Integer id, String firstName, List<PetView> pets) implements Projection<Integer> {}
 *
 * @ProjectionOf(Pet.class)
 * record PetView(Integer id, String name, Ref<Owner> owner) implements Projection<Integer> {}
 *
 * List<OwnerView> owners = orm.projection(OwnerView.class).findAll();
 * }</pre>
 *
 * <p>Kotlin:
 * <pre>{@code
 * @ProjectionOf(Owner::class)
 * data class OwnerView(val id: Int, val firstName: String, val pets: List<PetView>) : Projection<Int>
 *
 * @ProjectionOf(Pet::class)
 * data class PetView(val id: Int, val name: String, val owner: Ref<Owner>) : Projection<Int>
 *
 * val owners = orm.projection(OwnerView::class).findAll()
 * }</pre>
 *
 * <p>One such view per entity, next to the entity, serves every read that needs the children. The lists that few reads
 * need go in a projection of their own, such as {@code CityWithOwners}.</p>
 *
 * <p>The component is a {@code List}, and no other collection. A row without children has an empty list. The lists are
 * unmodifiable and hold every child once, ordered by its primary key, and pagination applies to the rows of the query.
 * Each list is read by one statement for all rows at once, or in the statement of the query when
 * {@link Projected#joined()} says so. A list that {@link Json} maps is a column. The elements, or their source, have a
 * primary key.</p>
 *
 * <p>An entity in a list is read with everything it refers to, which includes the parent when it holds the parent
 * inline. A projection leaves out what the read does not need.</p>
 *
 * <p>The annotation cannot be combined with {@link DbTable} or {@link ProjectionQuery}, which belong to the source. The
 * source is a record or data class, not a sealed entity or one of its subtypes, and not a type with this annotation.</p>
 *
 * @see Projection
 * @see Data
 * @see Projected
 * @since 1.18
 */
@Target({TYPE})
@Retention(RUNTIME)
public @interface ProjectionOf {

    /**
     * The type whose rows the projection reads.
     */
    Class<? extends Data> value();
}
