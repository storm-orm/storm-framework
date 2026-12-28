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
import static st.orm.Operator.IS_NOT_NULL;
import static st.orm.Operator.IS_NULL;
import static st.orm.Polymorphic.Strategy.JOINED;
import static st.orm.core.template.SqlInterceptor.observe;
import static st.orm.core.template.TemplateString.raw;
import static st.orm.core.template.TemplateString.wrap;
import static st.orm.core.template.Templates.select;
import static st.orm.core.template.Templates.where;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import st.orm.DbTable;
import st.orm.Discriminator;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.Pageable;
import st.orm.PersistenceException;
import st.orm.Polymorphic;
import st.orm.Ref;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.QueryBuilder;
import st.orm.core.template.TemplateString;

/**
 * Which rows a query returns: with more than one record in its select list, joins of each type, a condition that names a
 * type the query does not hold, and a subtype that shares its table. The count, the test for a row and the page of a query
 * agree with its rows.
 */
public class QueryRowsIntegrationTest {

    @DbTable("qr_city")
    public record City(@PK(generation = NONE) Integer id, String name) implements Entity<Integer> {}
    @DbTable("qr_owner")
    public record Owner(@PK(generation = NONE) Integer id, String name, @FK City city, @Nullable @FK("work_city_id") City workCity) implements Entity<Integer> {}
    @DbTable("qr_kind")
    public record Kind(@PK(generation = NONE) Integer id, String name) implements Entity<Integer> {}
    @DbTable("qr_pet")
    public record Pet(@PK(generation = NONE) Integer id, String name, int weight, @Nullable @FK Owner owner, @FK Ref<Kind> kind) implements Entity<Integer> {}
    @DbTable("qr_walk")
    public record Walk(@PK(generation = NONE) Integer id, @FK Pet pet, @Nullable @FK("walker_id") Ref<Owner> walker) implements Entity<Integer> {}
    @DbTable("qr_house")
    public record House(@PK(generation = NONE) Integer id, @FK City city, String street) implements Entity<Integer> {}
    /** Refers to two owners and to a city of its own. */
    @DbTable("qr_deal")
    public record Deal(@PK(generation = NONE) Integer id, @FK("seller_id") Owner seller, @FK("buyer_id") Owner buyer, @FK City city) implements Entity<Integer> {}

    /** The key of a slot has two columns, and so has a foreign key to it. */
    public record SlotKey(int room, int bed) {}
    public record Price(int amount, String currency) {}
    @DbTable("qr_slot")
    public record Slot(@PK(generation = NONE) SlotKey id, String label, Price price) implements Entity<SlotKey> {}
    @DbTable("qr_booking")
    public record Booking(@PK(generation = NONE) Integer id, @Nullable @FK Slot slot) implements Entity<Integer> {}
    /** A stay goes on in another one, and each of them is booked for a slot of its own. */
    @DbTable("qr_stay")
    public record Stay(@PK(generation = NONE) Integer id, @FK House house, @Nullable @FK Ref<Stay> next) implements Entity<Integer> {}
    @DbTable("qr_booking")
    public record BookingRef(@PK(generation = NONE) Integer id, @Nullable @FK Ref<Slot> slot) implements Entity<Integer> {}
    /** The key of a profile is a foreign key to its owner. */
    @DbTable("qr_profile")
    public record Profile(@PK(generation = NONE) @FK Owner owner, String text) implements Entity<Owner> {}
    @DbTable("qr_post")
    public record Post(@PK(generation = NONE) Integer id, @FK("profile_id") Profile profile) implements Entity<Integer> {}

    /** The subtypes share a table. */
    @Discriminator @DbTable("qr_animal")
    public sealed interface Animal extends Entity<Integer> permits Cat, Dog {
        String name();
    }
    public record Cat(@PK(generation = NONE) Integer id, String name, @Nullable Boolean indoor) implements Animal {}
    public record Dog(@PK(generation = NONE) Integer id, String name, @Nullable Integer weight) implements Animal {}

    /** Each subtype has a table of its own as well. */
    @Discriminator @Polymorphic(JOINED) @DbTable("qr_vehicle")
    public sealed interface Vehicle extends Entity<Integer> permits Car, Truck {
        String name();
    }
    @DbTable("qr_car")
    public record Car(@PK(generation = NONE) Integer id, String name, int seats, @Nullable @FK Owner owner) implements Vehicle {}
    @DbTable("qr_truck")
    public record Truck(@PK(generation = NONE) Integer id, String name, int payload) implements Vehicle {}

    public record PetAndOwner(Pet pet, @Nullable Owner owner) {}
    public record OwnerAndPet(Owner owner, @Nullable Pet pet) {}

    private static final Metamodel<Pet, Integer> PET_ID = Metamodel.of(Pet.class, "id");
    private static final Metamodel<Pet, String> PET_NAME = Metamodel.of(Pet.class, "name");
    private static final Metamodel<Owner, String> OWNER_CITY = Metamodel.of(Owner.class, "city.name");
    private static final Metamodel<Cat, String> CAT_NAME = Metamodel.of(Cat.class, "name");

    private ORMTemplate orm;

    @BeforeEach
    void setUp() throws SQLException {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:query_rows;DB_CLOSE_DELAY=-1");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("""
                    DROP ALL OBJECTS;
                    CREATE TABLE qr_city (id INT PRIMARY KEY, name VARCHAR(50) NOT NULL);
                    CREATE TABLE qr_owner (id INT PRIMARY KEY, name VARCHAR(50) NOT NULL, city_id INT NOT NULL, work_city_id INT);
                    CREATE TABLE qr_kind (id INT PRIMARY KEY, name VARCHAR(50) NOT NULL);
                    CREATE TABLE qr_pet (id INT PRIMARY KEY, name VARCHAR(50) NOT NULL, weight INT NOT NULL, owner_id INT, kind_id INT NOT NULL);
                    CREATE TABLE qr_walk (id INT PRIMARY KEY, pet_id INT NOT NULL, walker_id INT);
                    CREATE TABLE qr_house (id INT PRIMARY KEY, city_id INT NOT NULL, street VARCHAR(50) NOT NULL);
                    CREATE TABLE qr_deal (id INT PRIMARY KEY, seller_id INT NOT NULL, buyer_id INT NOT NULL, city_id INT NOT NULL);
                    CREATE TABLE qr_slot (room INT NOT NULL, bed INT NOT NULL, label VARCHAR(50) NOT NULL, amount INT NOT NULL, currency VARCHAR(3) NOT NULL, PRIMARY KEY (room, bed));
                    CREATE TABLE qr_booking (id INT PRIMARY KEY, room INT, bed INT);
                    CREATE TABLE qr_profile (owner_id INT PRIMARY KEY, text VARCHAR(50) NOT NULL);
                    CREATE TABLE qr_post (id INT PRIMARY KEY, profile_id INT NOT NULL);
                    CREATE TABLE qr_animal (id INT PRIMARY KEY, dtype VARCHAR(20) NOT NULL, name VARCHAR(50) NOT NULL, indoor BOOLEAN, weight INT);
                    CREATE TABLE qr_vehicle (id INT PRIMARY KEY, dtype VARCHAR(20) NOT NULL, name VARCHAR(50) NOT NULL);
                    CREATE TABLE qr_car (id INT PRIMARY KEY, seats INT NOT NULL, owner_id INT);
                    CREATE TABLE qr_truck (id INT PRIMARY KEY, payload INT NOT NULL);
                    INSERT INTO qr_city VALUES (1, 'Ams'), (2, 'Bru'), (3, 'Cph');
                    INSERT INTO qr_owner VALUES (1, 'Ann', 1, 2), (2, 'Bob', 2, NULL), (3, 'Cat', 3, 1), (4, 'Dan', 1, 1);
                    INSERT INTO qr_kind VALUES (1, 'cat'), (2, 'dog');
                    INSERT INTO qr_pet VALUES (1, 'Leo', 3, 1, 1), (2, 'Max', 5, 1, 2), (3, 'Sly', 7, NULL, 1), (4, 'Kit', 3, 3, 2);
                    INSERT INTO qr_walk VALUES (1, 1, 2), (2, 1, NULL), (3, 2, 2), (4, 3, 3), (5, 4, 1);
                    INSERT INTO qr_house VALUES (1, 1, 's1'), (2, 1, 's2'), (3, 3, 's3');
                    INSERT INTO qr_deal VALUES (1, 1, 2, 3), (2, 3, 1, 1);
                    INSERT INTO qr_slot VALUES (1, 1, 'x', 10, 'EUR'), (1, 2, 'y', 20, 'EUR'), (2, 1, 'z', 10, 'USD');
                    CREATE TABLE qr_stay (id INT PRIMARY KEY, house_id INT NOT NULL, next_id INT);
                    INSERT INTO qr_stay VALUES (1, 1, 2), (2, 3, NULL);
                    INSERT INTO qr_booking VALUES (1, 1, 1), (2, NULL, NULL), (3, 2, 1), (4, 1, 2);
                    INSERT INTO qr_profile VALUES (1, 'p'), (2, 'q');
                    INSERT INTO qr_post VALUES (1, 1), (2, 2), (3, 1);
                    INSERT INTO qr_animal VALUES (1, 'Cat', 'Tom', TRUE, NULL), (2, 'Dog', 'Rex', NULL, 30), (3, 'Cat', 'Sue', FALSE, NULL), (4, 'Dog', 'Ace', NULL, 10);
                    INSERT INTO qr_vehicle VALUES (1, 'Car', 'Fiat'), (2, 'Truck', 'Daf');
                    INSERT INTO qr_car VALUES (1, 4, 1);
                    INSERT INTO qr_truck VALUES (2, 900);
                    """);
        }
        orm = ORMTemplate.of(dataSource);
    }

    /** Asserts the rows of a query, and that its count, its test for a row and its page agree with them. */
    private static <R> void assertRows(List<String> expected, QueryBuilder<?, R, ?> query, Function<R, String> name) {
        var rows = query.getResultList();
        assertEquals(expected, rows.stream().map(name).map(String::valueOf).sorted().toList());
        assertEquals(expected.size(), query.getResultCount());
        assertEquals(!expected.isEmpty(), query.exists());
        assertEquals(expected.size(), query.page(Pageable.ofSize(1)).totalCount());
    }

    private static void assertRefused(String message, Executable query) {
        var exception = assertThrows(PersistenceException.class, query);
        assertTrue(exception.getMessage().contains(message), exception::getMessage);
    }

    // More than one record in the select list.

    @Test
    void theSecondRecordOfATemplateCanBeAbsent() {
        TemplateString both = raw("\0, \0", Pet.class, Owner.class);
        assertRows(List.of("Kit Cat", "Leo Ann", "Max Ann", "Sly null"), orm.selectFrom(Pet.class, PetAndOwner.class, both),
                row -> row.pet().name() + " " + (row.owner() == null ? null : row.owner().name()));
        assertEquals(4, orm.query(raw("SELECT \0, \0 FROM \0", Pet.class, Owner.class, Pet.class)).getResultList(PetAndOwner.class).size());
    }

    @Test
    void theSecondRecordOfATemplateCanBeAbsentFromAJoin() {
        var owners = orm.selectFrom(Owner.class, OwnerAndPet.class, raw("\0, \0", Owner.class, Pet.class))
                .leftJoin(Pet.class).on(Owner.class);
        assertRows(List.of("Ann Leo", "Ann Max", "Bob null", "Cat Kit", "Dan null"), owners,
                row -> row.owner().name() + " " + (row.pet() == null ? null : row.pet().name()));
    }

    @Test
    void theFirstRecordOfATemplateIsThere() {
        assertRows(List.of("Ann", "Ann", "Cat"), orm.selectFrom(Pet.class, Owner.class, wrap(Owner.class)), Owner::name);
        assertRows(List.of("Ann Leo", "Ann Max", "Cat Kit"), orm.selectFrom(Pet.class, OwnerAndPet.class, raw("\0, \0", Owner.class, Pet.class)),
                row -> row.owner().name() + " " + Objects.requireNonNull(row.pet()).name());
    }

    public record HouseAndCat(House house, @Nullable Cat cat) {}

    /** The join matches the rows of the subtype only, and a row without one stays. */
    @Test
    void aSubtypeThatIsTheSecondRecordCanBeAbsent() {
        var houses = orm.selectFrom(House.class, HouseAndCat.class, raw("\0, \0", House.class, Cat.class))
                .leftJoin(Animal.class).on(raw("\0 = \0", Metamodel.of(Animal.class, "id"), Metamodel.of(House.class, "id")));
        assertRows(List.of("s1 Tom", "s2 null", "s3 Sue"), houses,
                row -> row.house().street() + " " + (row.cat() == null ? null : row.cat().name()));
    }

    @Test
    void distinctRowsOfTwoRecordsAreCounted() {
        var pets = orm.selectFrom(Walk.class, PetAndOwner.class, raw("\0, \0", Pet.class, Owner.class)).distinct();
        assertRows(List.of("Kit", "Leo", "Max", "Sly"), pets, row -> row.pet().name());
        var selects = orm.selectFrom(Walk.class, PetAndOwner.class, raw("\0, \0", select(Pet.class), select(Owner.class))).distinct();
        assertRows(List.of("Kit", "Leo", "Max", "Sly"), selects, row -> row.pet().name());
    }

    // Right joins.

    @Test
    void aRightJoinKeepsTheRowsOfTheSelectedType() {
        assertRows(List.of("Kit", "Leo", "Max", "Sly"),
                orm.selectFrom(Owner.class, Pet.class, wrap(Pet.class)).rightJoin(Pet.class).on(Owner.class), Pet::name);
    }

    @Test
    void aRightJoinOfAnotherOccurrenceAddsNoRowWithoutTheSelectedType() {
        assertRows(List.of("Ann", "Ann", "Cat"),
                orm.selectFrom(Pet.class, Owner.class, wrap(Owner.class)).rightJoin(Owner.class).on(Pet.class), Owner::name);
    }

    // The count of a derived table, which needs a name for each column.

    public record NameAndNumber(String name, int number) {}
    public record TwoNames(String name, String other) {}
    public record ThreeNumbers(int first, int second, long third) {}

    @Test
    void columnsWithTheSameNameAreCounted() {
        assertRows(List.of("Kit", "Leo", "Max", "Sly"), orm.selectFrom(Pet.class, NameAndNumber.class,
                raw("\0 AS column_2, \0", PET_NAME, Metamodel.of(Pet.class, "weight"))).distinct(), NameAndNumber::name);
        assertRows(List.of("Kit", "Leo", "Max", "Sly"), orm.selectFrom(Pet.class, TwoNames.class, raw("name, name")).distinct(), TwoNames::name);
        assertRows(List.of("1"), orm.selectFrom(Pet.class, ThreeNumbers.class, raw("1, 1, COUNT(*) OVER ()")).distinct(),
                row -> String.valueOf(row.first()));
    }

    // A test for a row.

    /** The order of the rows does not decide whether there is one, and neither does whether they differ from each other. */
    @Test
    void testForARowLeavesOutWhatDoesNotDecideIt() {
        QueryBuilder<Pet, Pet, ?> pets = orm.selectFrom(Pet.class).distinct().orderBy(PET_NAME);
        var statements = new ArrayList<String>();
        observe(sql -> statements.add(sql.statement()), () -> {
            orm.selectFrom(Kind.class).whereExists(pets).getResultCount();
            return orm.selectFrom(Kind.class).whereExists(pets.offset(3)).getResultCount();
        });
        assertEquals(2, statements.size());
        assertFalse(statements.get(0).contains("DISTINCT") || statements.get(0).contains("ORDER BY"), statements.get(0));
        assertTrue(statements.get(1).contains("DISTINCT"), statements.get(1));
    }

    @Test
    void anOrderedDistinctQueryIsTestedForARow() {
        QueryBuilder<Pet, Pet, ?> pets = orm.selectFrom(Pet.class).distinct().orderBy(PET_NAME);
        assertEquals(2, orm.selectFrom(Kind.class).whereExists(pets).getResultCount());
        assertEquals(2, orm.selectFrom(Kind.class).whereExists(pets.limit(1)).getResultCount());
        assertEquals(2, orm.selectFrom(Kind.class).whereExists(pets.offset(3)).getResultCount());
        assertEquals(0, orm.selectFrom(Kind.class).whereExists(pets.offset(4)).getResultCount());
        // Four pets of two kinds, so an offset of two skips every distinct kind and not every pet.
        var kinds = orm.selectFrom(Pet.class, Integer.class, raw("\0", Metamodel.of(Pet.class, "kind"))).distinct();
        assertEquals(0, orm.selectFrom(Kind.class).whereExists(kinds.offset(2)).getResultCount());
        assertEquals(2, orm.selectFrom(Kind.class).whereExists(kinds.offset(1)).getResultCount());
    }

    @Test
    void theLimitOfAPageReplacesTheOneOfTheQuery() {
        var page = orm.selectFrom(Pet.class).orderBy(PET_ID).limit(1).offset(1).page(Pageable.ofSize(3));
        assertEquals(List.of("Leo", "Max", "Sly"), page.content().stream().map(Pet::name).toList());
        assertEquals(4, page.totalCount());
    }

    // A path from a type the query does not hold, or holds more than once.

    @Test
    void aPathOfATypeThatTheQueryDoesNotHoldIsRefused() {
        assertRefused("City is not part of", () -> orm.selectFrom(House.class).widen().where(OWNER_CITY, EQUALS, "Ams").getResultList());
        assertRefused("City is not part of", () -> orm.selectFrom(House.class).widen().orderBy(OWNER_CITY).getResultList());
        assertRefused("City is not part of", () -> orm.updateFrom(House.class).set(Metamodel.of(House.class, "street"), "x").widen().where(OWNER_CITY, EQUALS, "Ams").executeUpdate());
        assertRefused("City is not part of", () -> orm.deleteFrom(House.class).widen().where(OWNER_CITY, EQUALS, "Ams").executeUpdate());
        assertEquals(3, orm.entity(House.class).count());
    }

    @Test
    void aPathOfATypeThatTheQueryHoldsTwiceIsRefused() {
        assertRefused("'buyer', 'seller'", () -> orm.selectFrom(Deal.class).widen().where(OWNER_CITY, EQUALS, "Ams").getResultList());
        assertRefused("'buyer', 'seller'", () -> orm.selectFrom(Deal.class).widen().orderBy(OWNER_CITY).getResultList());
        assertRows(List.of("1"), orm.selectFrom(Deal.class).where(Metamodel.<Deal, String>of(Deal.class, "seller.city.name"), EQUALS, "Ams"),
                deal -> deal.id().toString());
    }

    /** The owner of a walk has two foreign keys to a city, and the path tells which one. */
    /** A stay that is read with the next one reaches two houses, and the house of a stay is the one it names itself. */
    @Test
    void aPathOfATypeIsTheOneReachedWithoutTheSameTableTwice() {
        Metamodel<Stay, Stay> next = Metamodel.of(Stay.class, "next");
        Metamodel<House, String> city = Metamodel.of(House.class, "city.name");
        assertRows(List.of("1"), orm.selectFrom(Stay.class).fetch(next).widen().where(city, EQUALS, "Ams"), stay -> ((Stay) stay).id().toString());
        assertEquals(List.of(2, 1), orm.selectFrom(Stay.class).fetch(next).widen().orderByDescending(city).getResultList().stream()
                .map(stay -> ((Stay) stay).id()).toList());
    }

    @Test
    void theKeyOfOneOfTwoForeignKeysIsNamedBeyondAReference() {
        Metamodel<Walk, Integer> city = Metamodel.of(Walk.class, "walker.city.id");
        Metamodel<Walk, Integer> workCity = Metamodel.of(Walk.class, "walker.workCity.id");
        assertRows(List.of("1", "3"), orm.selectFrom(Walk.class).where(city, EQUALS, 2), walk -> walk.id().toString());
        assertRows(List.of("5"), orm.selectFrom(Walk.class).where(workCity, EQUALS, 2), walk -> walk.id().toString());
        assertRows(List.of("4", "5"), orm.selectFrom(Walk.class).where(workCity, IS_NOT_NULL), walk -> walk.id().toString());
    }

    @Test
    void aFieldOfACompoundKeyIsNamedThroughItsForeignKey() {
        Metamodel<Booking, Integer> room = Metamodel.of(Booking.class, "slot.id.room");
        assertRows(List.of("1", "4"), orm.selectFrom(Booking.class).where(room, EQUALS, 1), row -> row.id().toString());
        Metamodel<BookingRef, Integer> bed = Metamodel.of(BookingRef.class, "slot.id.bed");
        assertRows(List.of("1", "3"), orm.selectFrom(BookingRef.class).where(bed, EQUALS, 1), row -> row.id().toString());
        assertEquals(List.of(3, 1, 4), orm.selectFrom(Booking.class).where(room, IS_NOT_NULL).orderByDescending(room)
                .orderBy(Metamodel.of(Booking.class, "slot.id.bed")).getResultList().stream().map(Booking::id).toList());
    }

    @Test
    void aCompoundForeignKeyIsTestedForNull() {
        Metamodel<Booking, Slot> slot = Metamodel.of(Booking.class, "slot");
        assertRows(List.of("1", "3", "4"), orm.selectFrom(Booking.class).where(slot, IS_NOT_NULL), row -> row.id().toString());
        assertRows(List.of("2"), orm.selectFrom(Booking.class).where(slot, IS_NULL), row -> row.id().toString());
        Metamodel<BookingRef, SlotKey> key = Metamodel.of(BookingRef.class, "slot.id");
        assertRows(List.of("2"), orm.selectFrom(BookingRef.class).where(key, IS_NULL), row -> row.id().toString());
    }

    @Test
    void noCompoundKeysMatchNoRow() {
        var key = new SlotKey(1, 2);
        assertRows(List.of(), orm.entity(Slot.class).select().whereId(List.of()), Slot::label);
        assertRows(List.of(), orm.entity(Slot.class).select().whereRef(List.of()), Slot::label);
        assertRows(List.of("y"), orm.entity(Slot.class).select().whereId(List.of(key)), Slot::label);
    }

    @Test
    void anInlineRecordIsNamedThroughAForeignKey() {
        Metamodel<Booking, Price> price = Metamodel.of(Booking.class, "slot.price");
        assertRows(List.of("1"), orm.selectFrom(Booking.class).where(price, EQUALS, new Price(10, "EUR")), row -> row.id().toString());
        Metamodel<BookingRef, Price> beyond = Metamodel.of(BookingRef.class, "slot.price");
        assertRows(List.of("4"), orm.selectFrom(BookingRef.class).where(beyond, EQUALS, new Price(20, "EUR")), row -> row.id().toString());
    }

    @Test
    void theKeyOfARowThatIsTheKeyOfAForeignKeyIsNamed() {
        Metamodel<Post, Integer> owner = Metamodel.of(Post.class, "profile.owner.id");
        assertRows(List.of("1", "3"), orm.selectFrom(Post.class).where(owner, EQUALS, 1), row -> row.id().toString());
        assertEquals(List.of(2, 1, 3), orm.selectFrom(Post.class).orderByDescending(owner).orderBy(Metamodel.of(Post.class, "id"))
                .getResultList().stream().map(Post::id).toList());
    }

    // A subtype.

    @Test
    void aConditionBesideTheWhereElementDoesNotReachTheRowsOfAnotherSubtype() {
        var nobody = where(CAT_NAME, EQUALS, "Nobody");
        for (var template : List.of("\0 OR name = 'Ace'", "name = 'Ace' OR \0", "name = 'Ace' OR name = 'Rex' AND \0",
                "NOT \0", "NOT (\0)", "(\0) OR name = 'Ace'", "name <> 'x' AND (name = 'Ace' OR (\0))",
                "id IN (SELECT id FROM qr_animal WHERE \0)", "\0 /* or */ or name = 'Ace'")) {
            assertRefused("can be true without its where element",
                    () -> orm.query(raw("DELETE FROM \0 WHERE " + template, Cat.class, nobody)).executeUpdate());
        }
        assertEquals(4, orm.selectFrom(Animal.class).getResultCount());
    }

    @Test
    void aConditionThatNarrowsTheWhereElementIsAccepted() {
        var tom = where(CAT_NAME, EQUALS, "Tom");
        for (var template : List.of("\0", "(\0)", "\0 AND name <> 'or'", "id < 4 AND ((\0) AND id > 0)", "(name = 'x' OR id = 1) AND \0",
                "\0 ORDER BY id", "id IN (SELECT id FROM qr_animal WHERE id = 1 OR id = 2) AND \0", "\0 -- or\n")) {
            var cats = orm.query(raw("SELECT \0 FROM \0 WHERE " + template, Cat.class, Cat.class, tom)).getResultList(Cat.class);
            assertEquals(List.of("Tom"), cats.stream().map(Cat::name).toList(), template);
        }
        assertEquals(1, orm.query(raw("DELETE FROM \0 WHERE \0 AND id > 0", Cat.class, tom)).executeUpdate());
        assertFalse(orm.selectFrom(Cat.class).where(CAT_NAME, EQUALS, "Tom").exists());
    }

    /** The table of the subtype does not hold its name. */
    @Test
    void aSubtypeWithATableOfItsOwnIsNotSelectedFromAJoinOfThatTable() {
        assertRefused("Join Vehicle instead",
                () -> orm.selectFrom(Owner.class, Car.class, wrap(Car.class)).innerJoin(Car.class).on(Owner.class).getResultList());
        assertRefused("Join Vehicle instead",
                () -> orm.selectFrom(Owner.class, Car.class, wrap(Car.class)).innerJoin(Car.class).on(Owner.class).getResultCount());
        assertRows(List.of("Ann"), orm.selectFrom(Owner.class).innerJoin(Car.class).on(Owner.class)
                .where(Metamodel.<Car, Integer>of(Car.class, "seats"), EQUALS, 4), Owner::name);
    }
}
