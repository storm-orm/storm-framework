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
package st.orm.core;

import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static st.orm.core.template.TemplateString.raw;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.Data;
import st.orm.Entity;
import st.orm.FK;
import st.orm.PK;
import st.orm.Pageable;
import st.orm.PersistenceException;
import st.orm.Projected;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.core.model.Address;
import st.orm.core.model.City;
import st.orm.core.model.Owner;
import st.orm.core.model.Pet;
import st.orm.core.model.PetType;
import st.orm.core.model.Pet_;
import st.orm.core.model.Tenant;
import st.orm.core.model.Visit;
import st.orm.core.model.Visit_;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.QueryBuilder;

/**
 * Tests every query over the model against the same query on the entity: a projection is read from the same rows, a
 * query that is refused for the entity is refused for the projection, and the counts agree with the rows.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class ProjectionSelectConsistencyTest {

    @ProjectionOf(Visit.class)
    public record VisitView(@PK Integer id) implements Projection<Integer> {}

    /** Holds the type as a record, which the entity refers to. */
    @ProjectionOf(Pet.class)
    public record PetView(@PK Integer id, String name, @FK PetType type, List<VisitView> visits)
            implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerView(@PK Integer id, String firstName, Address address, List<PetView> pets)
            implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerJoined(@PK Integer id, String firstName, Address address, @Projected(through = Pet.class, joined = true) List<PetView> pets)
            implements Projection<Integer> {}

    @ProjectionOf(City.class)
    public record CityView(@PK Integer id, String name) implements Projection<Integer> {}

    @ProjectionOf(PetType.class)
    public record PetTypeView(@PK Integer id, String name) implements Projection<Integer> {}

    /** A projection, its entity, and the projection made in code from an instance of the entity. */
    private record View<E extends Entity<Integer>, V>(Class<E> entity, Class<V> type, Function<E, V> expected) {}

    /**
     * A query of a table, for its last pet alone, or with an inner or outer join of another table. A query of the pets
     * with a join can test the type of the pet, which the pet refers to.
     */
    private record Shape(Class<? extends Data> root, boolean last, @Nullable Class<? extends Data> joined, boolean outer,
                         boolean typed) {}

    private static final List<Class<? extends Data>> TABLES =
            List.of(Owner.class, Pet.class, City.class, PetType.class, Visit.class, Tenant.class);

    @Autowired
    private DataSource dataSource;

    private ORMTemplate orm;

    private Map<Integer, PetType> types;

    private List<Pet> pets;

    private List<Visit> visits;

    @BeforeEach
    void setUp() {
        orm = ORMTemplate.of(dataSource);
        types = orm.entity(PetType.class).findAll().stream().collect(toMap(PetType::id, identity()));
        pets = orm.entity(Pet.class).select().orderBy(Pet_.id).getResultList();
        visits = orm.entity(Visit.class).select().orderBy(Visit_.id).getResultList();
    }

    private PetView petView(Pet pet) {
        return new PetView(pet.id(), pet.name(), types.get(pet.type().id()), visits.stream()
                .filter(visit -> Objects.equals(visit.pet().id(), pet.id()))
                .map(visit -> new VisitView(visit.id()))
                .toList());
    }

    private List<PetView> petViews(Owner owner) {
        return pets.stream()
                .filter(pet -> pet.owner() != null && Objects.equals(pet.owner().id(), owner.id()))
                .map(this::petView)
                .toList();
    }

    @Test
    void aProjectionIsReadFromTheRowsOfItsEntity() {
        test(new View<>(Owner.class, OwnerView.class,
                owner -> new OwnerView(owner.id(), owner.firstName(), owner.address(), petViews(owner))));
        test(new View<>(Owner.class, OwnerJoined.class,
                owner -> new OwnerJoined(owner.id(), owner.firstName(), owner.address(), petViews(owner))));
        test(new View<>(Pet.class, PetView.class, this::petView));
        test(new View<>(Visit.class, VisitView.class, visit -> new VisitView(visit.id())));
        test(new View<>(City.class, CityView.class, city -> new CityView(city.id(), city.name())));
        test(new View<>(PetType.class, PetTypeView.class, type -> new PetTypeView(type.id(), type.name())));
    }

    private static Stream<Shape> shapes() {
        return TABLES.stream().flatMap(root -> Stream.concat(
                // The last pet has no owner.
                Stream.of(new Shape(root, false, null, false, false), new Shape(root, true, null, false, false)),
                TABLES.stream().filter(joined -> joined != root).flatMap(joined -> Stream.of(false, true)
                        // Every pet has a type, so the condition through the reference keeps the rows.
                        .filter(typed -> !typed || root == Pet.class)
                        .flatMap(typed -> Stream.of(
                                new Shape(root, false, joined, false, typed), new Shape(root, false, joined, true, typed))))));
    }

    private <R extends Data> QueryBuilder<?, R, ?> query(Shape shape, Class<R> selected) {
        var query = orm.selectFrom(shape.root(), selected);
        if (shape.last()) {
            return query.where(raw("\0.id = 13", shape.root()));
        }
        if (shape.joined() == null) {
            return query;
        }
        var joined = (shape.outer() ? query.leftJoin(shape.joined()) : query.innerJoin(shape.joined())).on(shape.root());
        return shape.typed() ? joined.where(raw("\0 IS NOT NULL", Pet_.type.name)) : joined;
    }

    private <E extends Entity<Integer>, V extends Data> void test(View<E, V> view) {
        shapes().forEach(shape -> test(shape, view));
    }

    private <E extends Entity<Integer>, V extends Data> void test(Shape shape, View<E, V> view) {
        String name = view.type().getSimpleName() + " of " + shape;
        List<E> entities;
        try {
            entities = query(shape, view.entity()).getResultList();
        } catch (PersistenceException e) {
            assertThrows(PersistenceException.class, () -> query(shape, view.type()).getResultList(), name);
            assertThrows(PersistenceException.class, () -> query(shape, view.entity()).getResultCount(), name);
            assertThrows(PersistenceException.class, () -> query(shape, view.type()).getResultCount(), name);
            return;
        }
        assertEquals(sorted(entities.stream().map(view.expected())),
                sorted(query(shape, view.type()).getResultList().stream()), name);
        for (var query : List.of(query(shape, view.entity()), query(shape, view.type()))) {
            assertEquals(entities.size(), query.getResultCount(), name);
            assertEquals(!entities.isEmpty(), query.exists(), name);
            assertEquals(entities.size(), query.page(Pageable.ofSize(3)).totalCount(), name);
            assertEquals(Math.min(4, entities.size()), query.limit(4).getResultCount(), name);
            assertEquals(entities.stream().distinct().count(), query.distinct().getResultCount(), name);
        }
    }

    /** The rows of a query without an order, in the order of their text. */
    private static List<String> sorted(Stream<?> rows) {
        return rows.map(Object::toString).sorted().toList();
    }
}
