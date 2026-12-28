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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.GREATER_THAN;
import static st.orm.Polymorphic.Strategy.JOINED;

import java.sql.SQLException;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import st.orm.Convert;
import st.orm.Converter;
import st.orm.Data;
import st.orm.DbTable;
import st.orm.Discriminator;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Inline;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.Polymorphic;
import st.orm.Ref;
import st.orm.SqlTemplateException;
import st.orm.core.repository.EntityRepository;
import st.orm.core.template.Column;
import st.orm.core.template.ORMTemplate;

/**
 * Subtypes of a joined hierarchy can declare a field of the same name. Unless every subtype declares it, each has the
 * field in its own table, so it is read, compared and joined from the table of the subtype the path names.
 */
class JoinedSubtypeFieldsIntegrationTest {

    public record City(@PK(generation = NONE) Integer id, String name) implements Entity<Integer> {}
    public record Owner(@PK(generation = NONE) Integer id, String name, @FK City city) implements Entity<Integer> {}
    public record Clinic(@PK(generation = NONE) Integer id, String name) implements Entity<Integer> {}
    public record Size(@Nullable Integer height, @Nullable Integer length) {}

    @Discriminator @Polymorphic(JOINED) @DbTable("animal")
    public sealed interface Animal extends Entity<Integer> permits Cat, Dog, Bird {}
    @DbTable("cat")
    public record Cat(@PK(generation = NONE) Integer id, String name, @Nullable Integer weight, @Nullable @FK Owner owner,
                      @Nullable @FK Ref<Clinic> clinic, @Inline Size size) implements Animal {}
    @DbTable("dog")
    public record Dog(@PK(generation = NONE) Integer id, String name, @Nullable @FK Owner owner, @Nullable Integer weight,
                      @Inline Size size, @Nullable @FK Ref<Clinic> clinic) implements Animal {}
    @DbTable("bird")
    public record Bird(@PK(generation = NONE) Integer id, String name, int wings) implements Animal {}

    /** A hierarchy that knows the subtype of a row by the table that holds it. */
    @Polymorphic(JOINED) @DbTable("vehicle")
    public sealed interface Vehicle extends Entity<Integer> permits Car, Van, Bike {}
    @DbTable("car")
    public record Car(@PK(generation = NONE) Integer id, String name, @Nullable @FK City home, @Nullable Integer doors,
                      @Nullable @FK City garage) implements Vehicle {}
    @DbTable("van")
    public record Van(@PK(generation = NONE) Integer id, String name, @Nullable @FK City home, @Nullable Integer doors,
                      @Nullable @FK City garage) implements Vehicle {}
    @DbTable("bike")
    public record Bike(@PK(generation = NONE) Integer id, String name, @Nullable @FK City home) implements Vehicle {}

    public record Frame(int height) {}
    public record Text(@Nullable String value) {}

    public static class TextConverter implements Converter<String, Text> {
        @Override
        public @Nullable String toDatabase(@Nullable Text text) {
            return text == null ? null : text.value();
        }

        @Override
        public Text fromDatabase(@Nullable String value) {
            return new Text(value);
        }
    }

    /** A hierarchy with subtypes that each require a value in their own table. */
    @Discriminator @Polymorphic(JOINED) @DbTable("work")
    public sealed interface Work extends Entity<Integer> permits Painting, Statue, Poem {}
    @DbTable("painting")
    public record Painting(@PK(generation = NONE) Integer id, @Inline Frame frame) implements Work {}
    @DbTable("statue")
    public record Statue(@PK(generation = NONE) Integer id, @FK City city) implements Work {}
    @DbTable("poem")
    public record Poem(@PK(generation = NONE) Integer id, @Convert(converter = TextConverter.class) Text text) implements Work {}

    public record Visit(@PK(generation = NONE) Integer id, @FK Ref<Animal> animal) implements Entity<Integer> {}
    public record ClinicRoom(@PK(generation = NONE) Integer id, @FK Ref<Clinic> clinic) implements Entity<Integer> {}

    private static final City UTRECHT = new City(1, "Utrecht");
    private static final City LEIDEN = new City(2, "Leiden");
    private static final Owner ANN = new Owner(1, "ann", UTRECHT);
    private static final Owner BOB = new Owner(2, "bob", LEIDEN);
    private static final Clinic NORTH = new Clinic(1, "north");
    private static final Clinic SOUTH = new Clinic(2, "south");
    private static final Cat TOM = new Cat(1, "tom", 7, ANN, Ref.of(Clinic.class, 1), new Size(20, 40));
    private static final Dog REX = new Dog(2, "rex", BOB, 9, new Size(60, 90), Ref.of(Clinic.class, 2));
    private static final Dog BLU = new Dog(3, "blu", ANN, 3, new Size(20, 30), Ref.of(Clinic.class, 1));
    private static final Bird TWEETY = new Bird(4, "tweety", 2);

    private ORMTemplate orm;
    private EntityRepository<Animal, Integer> animals;

    @BeforeEach
    void setUp() throws SQLException {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:joined_subtype_fields;DB_CLOSE_DELAY=-1");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("""
                    DROP ALL OBJECTS;
                    CREATE TABLE city (id INTEGER PRIMARY KEY, name VARCHAR(10) NOT NULL);
                    CREATE TABLE owner (id INTEGER PRIMARY KEY, name VARCHAR(10) NOT NULL, city_id INTEGER NOT NULL);
                    CREATE TABLE clinic (id INTEGER PRIMARY KEY, name VARCHAR(10) NOT NULL);
                    CREATE TABLE animal (id INTEGER PRIMARY KEY, dtype VARCHAR(10) NOT NULL, name VARCHAR(10) NOT NULL);
                    CREATE TABLE cat (id INTEGER PRIMARY KEY, weight INTEGER, owner_id INTEGER, clinic_id INTEGER, height INTEGER, length INTEGER);
                    CREATE TABLE dog (id INTEGER PRIMARY KEY, weight INTEGER, owner_id INTEGER, clinic_id INTEGER, height INTEGER, length INTEGER);
                    CREATE TABLE bird (id INTEGER PRIMARY KEY, wings INTEGER NOT NULL);
                    CREATE TABLE vehicle (id INTEGER PRIMARY KEY, name VARCHAR(10) NOT NULL, home_id INTEGER);
                    CREATE TABLE car (id INTEGER PRIMARY KEY, doors INTEGER, garage_id INTEGER);
                    CREATE TABLE van (id INTEGER PRIMARY KEY, doors INTEGER, garage_id INTEGER);
                    CREATE TABLE bike (id INTEGER PRIMARY KEY);
                    CREATE TABLE work (id INTEGER PRIMARY KEY, dtype VARCHAR(10) NOT NULL);
                    CREATE TABLE painting (id INTEGER PRIMARY KEY, height INTEGER);
                    CREATE TABLE statue (id INTEGER PRIMARY KEY, city_id INTEGER);
                    CREATE TABLE poem (id INTEGER PRIMARY KEY, text VARCHAR(10));
                    CREATE TABLE visit (id INTEGER PRIMARY KEY, animal_id INTEGER NOT NULL);
                    """);
        }
        orm = ORMTemplate.of(dataSource);
        orm.entity(City.class).insert(List.of(UTRECHT, LEIDEN));
        orm.entity(Owner.class).insert(List.of(ANN, BOB));
        orm.entity(Clinic.class).insert(List.of(NORTH, SOUTH));
        animals = orm.entity(Animal.class);
        animals.insert(TOM);
        animals.insert(List.of(REX, BLU, TWEETY));
        orm.entity(Visit.class).insert(List.of(new Visit(1, Ref.of(Animal.class, 1)), new Visit(2, Ref.of(Animal.class, 2)),
                new Visit(3, Ref.of(Animal.class, 4))));
    }

    /** A path of a subtype, which a query of the hierarchy accepts. */
    @SuppressWarnings("unchecked")
    private static <V> Metamodel<Animal, V> path(Class<? extends Data> subtype, String path) {
        return (Metamodel<Animal, V>) (Metamodel<?, ?>) Metamodel.of(subtype, path);
    }

    private static final Metamodel<Animal, Integer> NAME_ORDER = path(Cat.class, "id");

    @Test
    void eachSubtypeIsReadFromItsOwnTable() {
        assertEquals(List.of(TOM, REX, BLU, TWEETY), animals.select().orderBy(NAME_ORDER).getResultList());
        assertEquals(REX, animals.getById(2));
        assertEquals(List.of(TOM, REX), animals.findAllById(List.of(1, 2)));
        assertEquals(4, animals.count());
        assertEquals(3, animals.select().orderBy(NAME_ORDER).page(0, 3).content().size());
    }

    @Test
    void fieldsOfASubtypeCanAllBeNull() {
        var ghost = new Cat(5, "ghost", null, null, null, new Size(null, null));
        animals.insert(ghost);
        var read = (Cat) animals.getById(5);
        assertEquals("ghost", read.name());
        assertEquals(null, read.owner());
        assertEquals(4, animals.select().where(NAME_ORDER, EQUALS, 5).getResultCount() + 3);
    }

    @Test
    void rowIsUpdatedAndRemovedInTheTableOfItsSubtype() {
        var heavier = new Dog(2, "rex", ANN, 10, new Size(61, 91), Ref.of(Clinic.class, 1));
        animals.update(heavier);
        assertEquals(List.of(TOM, heavier, BLU, TWEETY), animals.select().orderBy(NAME_ORDER).getResultList());
        animals.remove(BLU);
        assertEquals(List.of(TOM, heavier, TWEETY), animals.select().orderBy(NAME_ORDER).getResultList());
    }

    private void assertFound(List<? extends Animal> expected, Metamodel<Animal, ?> path, Object value) {
        @SuppressWarnings("unchecked")
        var typed = (Metamodel<Animal, Object>) path;
        assertEquals(expected, animals.select().where(typed, EQUALS, value).orderBy(NAME_ORDER).getResultList());
        assertEquals(expected.size(), animals.select().where(typed, EQUALS, value).getResultCount());
        assertEquals(expected, animals.select(expected.getFirst().getClass()).where(typed, EQUALS, value).orderBy(NAME_ORDER).getResultList());
    }

    @Test
    void conditionReadsTheTableOfTheSubtypeItNames() {
        assertEquals(List.of(REX), animals.select().where(path(Dog.class, "weight"), GREATER_THAN, 5).getResultList());
        assertEquals(List.of(TOM), animals.select().where(path(Cat.class, "weight"), GREATER_THAN, 5).getResultList());
        assertFound(List.of(BLU), path(Dog.class, "size.height"), 20);
        assertFound(List.of(TOM), path(Cat.class, "size.height"), 20);
        assertFound(List.of(BLU), path(Dog.class, "size"), new Size(20, 30));
    }

    @Test
    void conditionFollowsTheForeignKeyOfTheSubtypeItNames() {
        assertFound(List.of(BLU), path(Dog.class, "owner"), ANN);
        assertFound(List.of(TOM), path(Cat.class, "owner"), ANN);
        assertFound(List.of(BLU), path(Dog.class, "owner.id"), 1);
        assertFound(List.of(REX), path(Dog.class, "owner.name"), "bob");
        assertFound(List.of(TOM), path(Cat.class, "owner.name"), "ann");
        assertFound(List.of(BLU), path(Dog.class, "owner.city.name"), "Utrecht");
        assertFound(List.of(TOM), path(Cat.class, "owner.city"), UTRECHT);
        assertFound(List.of(BLU), path(Dog.class, "clinic.id"), 1);
        assertFound(List.of(REX), path(Dog.class, "clinic.name"), "south");
        assertFound(List.of(TOM), path(Cat.class, "clinic.name"), "north");
    }

    @Test
    void orderReadsTheTableOfTheSubtypeItNames() {
        assertEquals(List.of(BLU, REX), animals.select(Dog.class).orderBy(path(Dog.class, "weight")).getResultList());
        assertEquals(List.of(REX, BLU), animals.select(Dog.class).orderByDescending(path(Dog.class, "owner.name")).getResultList());
    }

    @Test
    void subtypeIsSelectedFromTheHierarchy() {
        assertEquals(List.of(REX, BLU), animals.select(Dog.class).orderBy(NAME_ORDER).getResultList());
        assertEquals(List.of(TOM), animals.select(Cat.class).getResultList());
        assertEquals(2, animals.select(Dog.class).getResultCount());
    }

    @Test
    void joinedHierarchyReadsTheTableOfEachSubtype() {
        assertEquals(List.of(TOM, REX, TWEETY), orm.selectFrom(Visit.class, Animal.class)
                .innerJoin(Animal.class).on(Visit.class)
                .orderBy(Metamodel.<Visit, Integer>of(Visit.class, "id")).getResultList());
        assertEquals(List.of(REX), orm.selectFrom(Visit.class, Dog.class)
                .innerJoin(Animal.class).on(Visit.class).getResultList());
    }

    private List<Integer> visits(Metamodel<Animal, ?> path, Object value) {
        @SuppressWarnings("unchecked")
        var typed = (Metamodel<Visit, Object>) (Metamodel<?, ?>) path;
        return orm.entity(Visit.class).select().innerJoin(Animal.class).on(Visit.class)
                .where(typed, EQUALS, value).getResultList().stream().map(Visit::id).toList();
    }

    @Test
    void conditionOnAJoinedHierarchyReadsTheTableOfTheSubtypeItNames() {
        assertEquals(List.of(2), visits(path(Dog.class, "weight"), 9));
        assertEquals(List.of(), visits(path(Cat.class, "weight"), 9));
        assertEquals(List.of(2), visits(path(Dog.class, "owner"), BOB));
        assertEquals(List.of(), visits(path(Cat.class, "owner"), BOB));
        assertEquals(List.of(2), visits(path(Dog.class, "owner.name"), "bob"));
        assertEquals(List.of(1), visits(path(Cat.class, "owner.city.name"), "Utrecht"));
        assertEquals(List.of(), visits(path(Dog.class, "owner.city.name"), "Utrecht"));
        assertEquals(List.of(2), visits(path(Dog.class, "clinic.name"), "south"));
    }

    @Test
    void tableThatTwoSubtypesReferToIsNamedByThePathOfASubtype() {
        @SuppressWarnings("unchecked")
        var ownerName = (Metamodel<Animal, Object>) (Metamodel<?, ?>) Metamodel.of(Owner.class, "name");
        var exception = assertThrows(PersistenceException.class,
                () -> animals.select().where(ownerName, EQUALS, "ann").getResultList());
        assertTrue(exception.getMessage().contains("'Cat.owner', 'Dog.owner'"), exception.getMessage());
    }

    @Test
    void joinOnAKeyOfTwoSubtypesAsksWhichOne() {
        var exception = assertThrows(PersistenceException.class,
                () -> animals.select(Clinic.class).innerJoin(Clinic.class).on(Animal.class).getResultList());
        assertTrue(exception.getMessage().contains("(fields: Cat.clinic, Dog.clinic). Name the one to join on: on(Cat_.clinic.id eq Clinic_.id)"),
                exception.getMessage());
        assertEquals(List.of(NORTH, SOUTH), animals.select(Clinic.class)
                .innerJoin(Clinic.class).on(it -> it.where(JoinedSubtypeFieldsIntegrationTest.<Integer>path(Dog.class, "clinic.id"), EQUALS, Metamodel.<Clinic, Integer>of(Clinic.class, "id")))
                .orderBy(Metamodel.<Clinic, Integer>of(Clinic.class, "id")).getResultList());
    }

    @Test
    void semiJoinOnAKeyOfTwoSubtypesAsksWhichOne() {
        var owners = orm.entity(Owner.class);
        var exception = assertThrows(PersistenceException.class,
                () -> owners.select().semiJoin(Animal.class).on(Owner.class).getResultList());
        assertTrue(exception.getMessage().contains("(Cat.owner, Dog.owner)"), exception.getMessage());
        assertTrue(exception.getMessage().contains("on(Cat_.owner.id eq Owner_.id)"), exception.getMessage());
        assertEquals(List.of(ANN), owners.select()
                .semiJoin(Animal.class).on(it -> it.where(JoinedSubtypeFieldsIntegrationTest.<Integer>path(Cat.class, "owner.id"), EQUALS, Metamodel.<Owner, Integer>of(Owner.class, "id"))).getResultList());
        assertEquals(List.of(ANN, BOB), owners.select()
                .semiJoin(Animal.class).on(it -> it.where(JoinedSubtypeFieldsIntegrationTest.<Integer>path(Dog.class, "owner.id"), EQUALS, Metamodel.<Owner, Integer>of(Owner.class, "id")))
                .orderBy(Metamodel.of(Owner.class, "id")).getResultList());
    }

    @Test
    void semiJoinFromTheHierarchyUsesTheKeyOfTheSubtypeItNames() {
        assertEquals(List.of(REX, BLU), animals.select()
                .semiJoin(Clinic.class).on(it -> it.where(JoinedSubtypeFieldsIntegrationTest.<Integer>path(Dog.class, "clinic.id"), EQUALS, Metamodel.<Clinic, Integer>of(Clinic.class, "id")))
                .orderBy(NAME_ORDER).getResultList());
        assertEquals(List.of(TOM), animals.select()
                .semiJoin(Clinic.class).on(it -> it.where(JoinedSubtypeFieldsIntegrationTest.<Integer>path(Cat.class, "clinic.id"), EQUALS, Metamodel.<Clinic, Integer>of(Clinic.class, "id")))
                .getResultList());
    }

    @Test
    void joinOfTheHierarchyByTheKeyOfASubtypeIsRefused() {
        var exception = assertThrows(PersistenceException.class, () -> orm.entity(Owner.class).select()
                .innerJoin(Animal.class).on(it -> it.where(JoinedSubtypeFieldsIntegrationTest.<Integer>path(Dog.class, "owner.id"), EQUALS, Metamodel.<Owner, Integer>of(Owner.class, "id")))
                .getResultList());
        assertTrue(exception.getMessage().contains("Cannot join Animal on Owner by Dog.owner"), exception.getMessage());
    }

    @Test
    void hierarchyWithoutADiscriminatorReadsTheTableOfEachSubtype() {
        var vehicles = orm.entity(Vehicle.class);
        List<Vehicle> rows = List.of(new Car(1, "car", UTRECHT, 4, LEIDEN), new Van(2, "van", UTRECHT, 2, UTRECHT),
                new Van(3, "empty", null, null, null), new Bike(4, "bike", LEIDEN));
        vehicles.insert(rows);
        assertEquals(rows, vehicles.select().orderBy(Metamodel.of(Vehicle.class, "id")).getResultList());
        assertFalse(vehicles.existsById(5));
        assertEquals(List.of(rows.get(1)), vehicles.select().where(vehicle(Van.class, "garage.name"), EQUALS, "Utrecht").getResultList());
        assertEquals(List.of(rows.get(3)), vehicles.select().where(vehicle(Van.class, "home.name"), EQUALS, "Leiden").getResultList());
    }

    @SuppressWarnings("unchecked")
    private static <V> Metamodel<Vehicle, V> vehicle(Class<? extends Data> root, String path) {
        return (Metamodel<Vehicle, V>) (Metamodel<?, ?>) Metamodel.of(root, path);
    }

    @Test
    void tableThatTheHierarchyAndItsSubtypesReferToIsNamedByAPath() {
        var exception = assertThrows(PersistenceException.class,
                () -> orm.entity(Vehicle.class).select().where(vehicle(City.class, "name"), EQUALS, "Leiden").getResultList());
        assertTrue(exception.getMessage().contains("'home', 'Car.garage', 'Van.garage'"), exception.getMessage());
    }

    @Test
    void columnsOfAPathAreThoseOfTheSubtypeItStartsAt() throws SqlTemplateException {
        var model = orm.entity(Vehicle.class).model();
        assertEquals(List.of("home_id"), model.getColumns(vehicle(Van.class, "home.id")).stream().map(Column::name).toList());
        assertEquals(List.of(Van.class), model.getColumns(vehicle(Van.class, "garage.id")).stream()
                .<Class<?>>map(column -> column.metamodel().root()).toList());
        var ownerId = Metamodel.of(Owner.class, "id");
        var exception = assertThrows(SqlTemplateException.class, () -> animals.model().getColumns(ownerId));
        assertTrue(exception.getMessage().startsWith("Ambiguous column mapping"), exception.getMessage());
    }

    @Test
    void rowOfASubtypeThatRequiresAValueIsRefusedWithoutARowInItsTable() throws SQLException {
        var works = orm.entity(Work.class);
        List<Work> rows = List.of(new Painting(1, new Frame(3)), new Statue(2, LEIDEN), new Poem(3, new Text("ode")));
        works.insert(rows);
        assertEquals(rows, works.select().orderBy(Metamodel.of(Work.class, "id")).getResultList());
        for (var table : List.of("painting", "statue", "poem")) {
            orm.query("DELETE FROM " + table).unsafe().executeUpdate();
        }
        for (var id : List.of(1, 2, 3)) {
            var exception = assertThrows(PersistenceException.class, () -> works.getById(id));
            assertTrue(exception.getMessage().contains("no matching extension row was found"), exception.getMessage());
        }
    }

    @Test
    void semiJoinThroughAFilteredHierarchyAsksWhichKeyToFollow() {
        var exception = assertThrows(PersistenceException.class, () -> orm.entity(Visit.class).select()
                .semiJoin(Animal.class).on(Visit.class)
                .semiJoin(Clinic.class).on(Animal.class).getResultList());
        assertTrue(exception.getMessage().contains("Cat.clinic, Dog.clinic"), exception.getMessage());
        exception = assertThrows(PersistenceException.class, () -> orm.entity(Visit.class).select()
                .semiJoin(Animal.class).on(Visit.class)
                .semiJoin(ClinicRoom.class).on(Clinic.class).getResultList());
        assertTrue(exception.getMessage().contains("Clinic is reached through more than one foreign key of the filtered tables (Cat.clinic, Dog.clinic)"),
                exception.getMessage());
    }
}
