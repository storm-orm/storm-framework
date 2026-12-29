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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IS_NOT_NULL;
import static st.orm.core.template.SqlInterceptor.observe;
import static st.orm.core.template.TemplateString.raw;
import static st.orm.core.template.Templates.column;
import static st.orm.core.template.Templates.delete;
import static st.orm.core.template.Templates.from;
import static st.orm.core.template.Templates.set;
import static st.orm.core.template.Templates.table;
import static st.orm.core.template.Templates.update;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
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
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.Pageable;
import st.orm.PersistenceException;
import st.orm.Projected;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.QueryColumn;
import st.orm.Ref;
import st.orm.UK;
import st.orm.core.model.Address;
import st.orm.core.model.City;
import st.orm.core.model.Owner;
import st.orm.core.model.OwnerPrimaryPet;
import st.orm.core.model.Pet;
import st.orm.core.model.PetPair;
import st.orm.core.model.PetType;
import st.orm.core.model.Pet_;
import st.orm.core.model.Specialty;
import st.orm.core.model.Vet;
import st.orm.core.model.VetSpecialtyPK;
import st.orm.core.model.Visit;
import st.orm.core.model.VisitWithCompoundFK;
import st.orm.core.model.polymorphic.Cat;
import st.orm.core.template.ORMTemplate;

/**
 * A component of a projection can name the component of the source it reads with {@link Projected}, across the foreign keys
 * of the source, and a list can name the path from its elements to the projection.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class ProjectionPathIntegrationTest {

    /** The tables of the model with their foreign keys as references, which leave the joins to the paths. */
    @DbTable("owner")
    public record LeanOwner(@PK Integer id, String firstName, String lastName, @Nullable @FK Ref<City> city)
            implements Entity<Integer> {}

    @DbTable("pet")
    public record LeanPet(@PK Integer id, String name, @FK Ref<PetType> type, @Nullable @FK Ref<LeanOwner> owner)
            implements Entity<Integer> {}

    @DbTable("visit")
    public record LeanVisit(@PK Integer id, LocalDate visitDate, @FK Ref<LeanPet> pet) implements Entity<Integer> {}

    @ProjectionOf(Pet.class)
    public record PetLine(@Projected("name") String petName,
                          @Nullable @Projected("owner.lastName") String ownerLastName,
                          @Nullable @Projected("owner.address.city.name") String cityName) implements Data {}

    public record PlainLine(String petName, @Nullable String ownerLastName, @Nullable String cityName) {}

    @ProjectionOf(LeanVisit.class)
    public record VisitLine(Integer id, LocalDate visitDate, @Projected("pet.name") String petName,
                            @Nullable @Projected("pet.owner.lastName") String ownerLastName,
                            @Nullable @Projected("pet.owner.city.name") String cityName) implements Projection<Integer> {}

    @Autowired
    private DataSource dataSource;
    private ORMTemplate orm;
    private final List<String> statements = new ArrayList<>();

    @BeforeEach
    void setUp() {
        orm = ORMTemplate.of(dataSource);
    }

    private <T> T capture(Supplier<T> supplier) {
        statements.clear();
        return observe(sql -> statements.add(sql.statement()), supplier);
    }

    private String statement(Supplier<?> supplier) {
        capture(supplier);
        assertEquals(1, statements.size());
        return statements.getFirst();
    }

    private <T> List<T> rows(Class<T> type, String statement) {
        return orm.query(statement).getResultList(type);
    }

    private List<PlainLine> plain(List<PetLine> lines) {
        return lines.stream().map(line -> new PlainLine(line.petName(), line.ownerLastName(), line.cityName())).toList();
    }

    private List<PlainLine> expectedLines(String condition) {
        return rows(PlainLine.class, """
                SELECT p.name, o.last_name, c.name FROM pet p
                LEFT JOIN owner o ON p.owner_id = o.id LEFT JOIN city c ON o.city_id = c.id""" + condition + " ORDER BY p.id");
    }

    @Test
    void componentReadsTheColumnItsPathLeadsTo() {
        var lines = capture(() -> orm.entity(Pet.class).select(PetLine.class).orderBy(Pet_.id).getResultList());
        assertEquals(expectedLines(""), plain(lines));
        assertTrue(lines.stream().anyMatch(line -> line.ownerLastName() == null));
    }

    @Test
    void statementIsTheOneOfTheSameColumnsInATemplate() {
        var madison = Metamodel.of(Pet.class, "owner.address.city.name");
        String mapped = statement(() -> orm.entity(Pet.class).select(PetLine.class).where(madison, EQUALS, "Madison").getResultList());
        assertEquals(statement(() -> orm.entity(Pet.class).select(PlainLine.class, raw("\0, \0, \0",
                Pet_.name, Pet_.owner.lastName, madison)).where(madison, EQUALS, "Madison").getResultList()), mapped);
    }

    @Test
    void queryOnTheProjectionReadsItsSource() {
        var lines = capture(() -> orm.selectFrom(PetLine.class)
                .where(Metamodel.of(PetLine.class, "cityName"), EQUALS, "Madison")
                .orderBy(Metamodel.of(PetLine.class, "ownerLastName"), Metamodel.of(PetLine.class, "petName"))
                .getResultList());
        assertEquals("""
                SELECT p.name, o.last_name, c.name
                FROM pet p
                LEFT JOIN owner o ON p.owner_id = o.id
                LEFT JOIN city c ON o.city_id = c.id
                WHERE c.name = ?
                ORDER BY o.last_name, p.name""", statements.getFirst());
        assertFalse(lines.isEmpty());
        assertTrue(lines.stream().allMatch(line -> "Madison".equals(line.cityName())));
    }

    @Test
    void pathPassesReferences() {
        var expected = rows(VisitLine.class, """
                SELECT v.id, v.visit_date, p.name, o.last_name, c.name FROM visit v JOIN pet p ON v.pet_id = p.id
                LEFT JOIN owner o ON p.owner_id = o.id LEFT JOIN city c ON o.city_id = c.id ORDER BY v.id""");
        assertEquals(expected, orm.entity(LeanVisit.class).select(VisitLine.class)
                .orderBy(Metamodel.of(LeanVisit.class, "id")).getResultList());
        assertEquals(expected, orm.selectFrom(VisitLine.class).orderBy(Metamodel.of(VisitLine.class, "id")).getResultList());
        assertTrue(expected.stream().anyMatch(line -> line.cityName() != null));
    }

    @Test
    void repositoryReadsTheProjection() {
        var visits = orm.projection(VisitLine.class);
        var all = visits.findAll();
        assertEquals(orm.entity(Visit.class).count(), visits.count());
        assertEquals(all.size(), visits.count());
        assertEquals(all.getFirst(), visits.getById(all.getFirst().id()));
        assertEquals(List.of(all.get(1)), visits.findAllById(List.of(all.get(1).id())));
        assertTrue(visits.existsById(all.getFirst().id()));
        assertEquals(all.getFirst(), visits.select().where(all.getFirst()).getSingleResult());
        assertEquals(all.subList(0, 2), visits.select().where(all.subList(0, 2)).orderBy(Metamodel.of(VisitLine.class, "id")).getResultList());
        var ref = visits.ref(all.getFirst().id());
        assertEquals(all.getFirst(), visits.getByRef(ref));
        assertEquals(all.getFirst(), visits.select().where(ref).getSingleResult());
        assertEquals(all.size(), visits.selectRef().getResultList().size());
    }

    @Test
    void projectionIsPagedAndGroupedByItsPaths() {
        Metamodel<PetLine, String> lastName = Metamodel.of(PetLine.class, "ownerLastName");
        Metamodel<PetLine, String> petName = Metamodel.of(PetLine.class, "petName");
        var page = orm.selectFrom(PetLine.class).orderBy(petName).page(Pageable.ofSize(3));
        assertEquals(3, page.content().size());
        assertEquals(orm.entity(Pet.class).count(), page.totalCount());
        record Count(String lastName, long pets) {}
        var counts = orm.selectFrom(PetLine.class, Count.class, raw("\0, COUNT(*)", lastName))
                .where(lastName, IS_NOT_NULL).groupBy(lastName).orderBy(lastName).getResultList();
        assertEquals(rows(Count.class, """
                SELECT o.last_name, COUNT(*) FROM pet p JOIN owner o ON p.owner_id = o.id
                GROUP BY o.last_name ORDER BY o.last_name"""), counts);
        assertEquals(counts.size(), orm.selectFrom(PetLine.class, String.class, raw("\0", lastName)).where(lastName, IS_NOT_NULL)
                .distinct().getResultList().size());
    }

    @ProjectionOf(LeanPet.class)
    public record PetKeys(@Projected("id") Integer petId,
                          @Nullable @Projected("owner") Ref<LeanOwner> keeper,
                          @Nullable @Projected("owner.id") Integer ownerId,
                          @Nullable @Projected("owner.city") Ref<City> city,
                          @Nullable @Projected("owner.city.id") Integer cityId) implements Projection<Integer> {}

    @Test
    void keyBeyondAForeignKeyIsReadFromTheRowThatHasTheForeignKey() {
        var pets = capture(() -> orm.selectFrom(PetKeys.class).orderBy(Metamodel.of(PetKeys.class, "petId")).getResultList());
        assertEquals("""
                SELECT lp.id, lp.owner_id, lp.owner_id, lo.city_id, lo.city_id
                FROM pet lp
                LEFT JOIN owner lo ON lp.owner_id = lo.id
                ORDER BY lp.id""", statements.getFirst());
        assertTrue(pets.stream().allMatch(pet -> Objects.equals(pet.ownerId(), pet.keeper() == null ? null : pet.keeper().id())));
        assertTrue(pets.stream().allMatch(pet -> Objects.equals(pet.cityId(), pet.city() == null ? null : pet.city().id())));
        assertEquals(pets.getFirst(), orm.projection(PetKeys.class).getById(pets.getFirst().petId()));
    }

    @Test
    void renamedForeignKeyIsAForeignKey() {
        var keeper = Metamodel.<PetKeys, LeanOwner>of(PetKeys.class, "keeper");
        var owner = orm.entity(LeanOwner.class).getById(1);
        var expected = rows(Integer.class, "SELECT id FROM pet WHERE owner_id = 1 ORDER BY id");
        assertFalse(expected.isEmpty());
        assertEquals(expected, orm.selectFrom(PetKeys.class).where(keeper, EQUALS, owner)
                .orderBy(Metamodel.of(PetKeys.class, "petId")).getResultList().stream().map(PetKeys::petId).toList());
        assertEquals(expected, orm.selectFrom(PetKeys.class).whereRef(keeper, EQUALS, Ref.of(owner))
                .orderBy(Metamodel.of(PetKeys.class, "petId")).getResultList().stream().map(PetKeys::petId).toList());
        // A reference of the projection is resolved in the same statement when the query asks for it.
        var fetched = capture(() -> orm.selectFrom(PetKeys.class).fetch(keeper)
                .where(Metamodel.of(PetKeys.class, "petId"), EQUALS, 1).getSingleResult());
        assertEquals(1, statements.size());
        assertEquals(owner, fetched.keeper().getOrNull());
    }

    @ProjectionOf(Pet.class)
    public record PetPlace(Integer id,
                           @Nullable @Projected("owner.address") Address address,
                           @Nullable @Projected("owner.address.city") City city,
                           @Nullable @Projected("owner") OwnerName keeper) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerName(Integer id, String lastName) implements Projection<Integer> {}

    @Test
    void pathLeadsToARecord() {
        var places = orm.projection(PetPlace.class).findAll();
        assertEquals(orm.entity(Pet.class).count(), places.size());
        for (var place : places) {
            var pet = orm.entity(Pet.class).getById(place.id());
            if (pet.owner() == null) {
                assertNull(place.keeper());
                assertNull(place.city());
                assertNull(place.address());
            } else {
                assertEquals(pet.owner().address(), place.address());
                assertEquals(pet.owner().address().city(), place.city());
                assertEquals(new OwnerName(pet.owner().id(), pet.owner().lastName()), place.keeper());
            }
        }
        var city = Metamodel.<PetPlace, String>of(PetPlace.class, "city.name");
        var addressCity = Metamodel.<PetPlace, String>of(PetPlace.class, "address.city.name");
        var lastName = Metamodel.<PetPlace, String>of(PetPlace.class, "keeper.lastName");
        assertEquals(orm.selectFrom(PetPlace.class).where(city, EQUALS, "Madison").getResultList(),
                orm.selectFrom(PetPlace.class).where(addressCity, EQUALS, "Madison").getResultList());
        assertEquals(2, orm.selectFrom(PetPlace.class).where(lastName, EQUALS, "Rodriquez").getResultList().size());
    }

    @ProjectionOf(Pet.class)
    public record PetCard(Integer id, String name, @Nullable @Projected("owner.lastName") String ownerLastName,
                          @Nullable @Projected("owner.address.city.name") String cityName) implements Projection<Integer> {}

    @ProjectionOf(Visit.class)
    public record VisitSummary(Integer id, PetCard pet) implements Projection<Integer> {}

    @ProjectionOf(Visit.class)
    public record VisitOfOwner(Integer id, @Nullable @Projected("pet.owner") OwnerPlace owner) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerPlace(Integer id, @Nullable @Projected("address.city.name") String cityName) implements Projection<Integer> {}

    @Test
    void projectionHoldsAProjectionThatMapsPaths() {
        var visits = orm.projection(VisitSummary.class).findAll();
        assertEquals(orm.entity(Visit.class).count(), visits.size());
        for (var visit : visits) {
            var pet = orm.entity(Visit.class).getById(visit.id()).pet();
            assertEquals(new PetCard(pet.id(), pet.name(), pet.owner() == null ? null : pet.owner().lastName(),
                    pet.owner() == null ? null : pet.owner().address().city().name()), visit.pet());
        }
        var cityName = Metamodel.<VisitSummary, String>of(VisitSummary.class, "pet.cityName");
        assertEquals(visits.stream().filter(visit -> "Madison".equals(visit.pet().cityName())).toList(),
                orm.selectFrom(VisitSummary.class).where(cityName, EQUALS, "Madison")
                        .orderBy(Metamodel.of(VisitSummary.class, "id")).getResultList());
        var owners = orm.projection(VisitOfOwner.class).findAll();
        assertTrue(owners.stream().anyMatch(visit -> visit.owner() != null && "Madison".equals(visit.owner().cityName())));
    }

    @Test
    void projectionJoinsAndIsJoined() {
        var expected = rows(String.class, """
                SELECT DISTINCT p.name FROM visit v JOIN pet p ON v.pet_id = p.id JOIN owner o ON p.owner_id = o.id
                WHERE o.last_name = 'Coleman' ORDER BY p.name""");
        assertFalse(expected.isEmpty());
        Metamodel<PetLine, String> petName = Metamodel.of(PetLine.class, "petName");
        assertEquals(expected, orm.selectFrom(PetLine.class, String.class, raw("\0", petName)).innerJoin(Visit.class).on(PetLine.class)
                .where(Metamodel.of(PetLine.class, "ownerLastName"), EQUALS, "Coleman")
                .orderBy(petName).distinct().getResultList());
        assertEquals(expected, orm.entity(Pet.class).select(PetLine.class).innerJoin(Visit.class).on(Pet.class)
                .where(Pet_.owner.lastName, EQUALS, "Coleman").distinct().getResultList().stream()
                .map(PetLine::petName).sorted().toList());
        assertEquals(orm.entity(Visit.class).count(),
                orm.selectFrom(Visit.class).innerJoin(PetKeys.class).on(Visit.class).getResultCount());
    }

    /** A projection that maps a component by path is read from its source, which has one place in a query. */
    @Test
    void joinOfAProjectionWhoseSourceTheQueryHoldsIsRefused() {
        String cannotJoin = "Cannot join PetCard: it maps a component by path and is read from the rows of Pet, ";
        String remedy = ". A path of PetCard names those rows, and not the rows of the join. Leave the join out, or join Pet to "
                + "add other rows of it.";
        var held = assertThrows(PersistenceException.class,
                () -> orm.selectFrom(Visit.class).innerJoin(PetCard.class).on(Visit.class));
        assertEquals(cannotJoin + "which Visit holds at 'pet'" + remedy, held.getMessage());
        var heldTwice = assertThrows(PersistenceException.class,
                () -> orm.selectFrom(PetPair.class).innerJoin(PetCard.class).on(PetPair.class));
        assertEquals(cannotJoin + "which PetPair holds at 'first', 'second'" + remedy, heldTwice.getMessage());
        var own = assertThrows(PersistenceException.class,
                () -> orm.selectFrom(Pet.class).innerJoin(PetCard.class).on(Pet.class));
        assertEquals(cannotJoin + "which the query selects from" + remedy, own.getMessage());
        var ownProjection = assertThrows(PersistenceException.class,
                () -> orm.selectFrom(PetCard.class).leftJoin(PetCard.class).on(PetCard.class));
        assertEquals(cannotJoin + "which the query selects from" + remedy, ownProjection.getMessage());
        // A table with an alias in a template is such a join.
        var template = assertThrows(PersistenceException.class, () -> orm.query(raw("SELECT \0 FROM \0 INNER JOIN \0 ON c.id = v.id",
                PetCard.class, from(Visit.class, "v", true), table(PetCard.class, "c"))).getResultList(PetCard.class));
        assertTrue(messages(template).contains(cannotJoin + "which Visit holds at 'pet'" + remedy), () -> messages(template));
        var ownTemplate = assertThrows(PersistenceException.class, () -> orm.query(raw("SELECT COUNT(*) FROM \0 INNER JOIN \0 ON c.id = p.id",
                from(Pet.class, "p", false), table(PetCard.class, "c"))).getSingleResult(Long.class));
        assertTrue(messages(ownTemplate).contains(cannotJoin + "which the query selects from" + remedy), () -> messages(ownTemplate));
        // A semi-join reads its rows in a query of its own, and the pets of the visits are read without a join.
        assertEquals(orm.entity(Visit.class).count(),
                orm.selectFrom(Visit.class).semiJoin(PetCard.class).on(Visit.class).getResultCount());
        assertEquals(orm.entity(Visit.class).count(), orm.entity(Visit.class).select(PetCard.class).getResultList().size());
    }

    @Test
    void templateNamesTheProjection() {
        var lines = orm.query(raw("SELECT \0 FROM \0 WHERE \0 = 'Madison' ORDER BY \0", PetLine.class, PetLine.class,
                Metamodel.of(PetLine.class, "cityName"), Metamodel.of(PetLine.class, "petName"))).getResultList(PetLine.class);
        assertEquals(orm.selectFrom(PetLine.class).where(Metamodel.of(PetLine.class, "cityName"), EQUALS, "Madison")
                .orderBy(Metamodel.of(PetLine.class, "petName")).getResultList(), lines);
        assertFalse(lines.isEmpty());
    }

    public record LineWithVisits(PetLine line, long visits) {}

    @Test
    void groupedSelectOfAProjectionNamesItsTables() {
        var id = Metamodel.<Pet, Integer>of(Pet.class, "id");
        var lines = orm.entity(Pet.class).select(LineWithVisits.class, raw("\0, COUNT(*)", PetLine.class))
                .innerJoin(Visit.class).on(Pet.class).groupBy(id).orderBy(id).getResultList();
        assertEquals(rows(Long.class, "SELECT COUNT(*) FROM visit GROUP BY pet_id ORDER BY pet_id"),
                lines.stream().map(LineWithVisits::visits).toList());
    }

    @Test
    void writeSetsTheColumnsOfTheSourceAlone() {
        var name = Metamodel.<PetCard, String>of(PetCard.class, "name");
        var lastName = Metamodel.<PetCard, String>of(PetCard.class, "ownerLastName");
        assertEquals(1, orm.updateFrom(PetCard.class).set(name, "Leonardo").where(name, EQUALS, "Leo").executeUpdate());
        assertEquals(1, orm.entity(Pet.class).select().where(Pet_.name, EQUALS, "Leonardo").getResultCount());
        var exception = assertThrows(PersistenceException.class,
                () -> orm.updateFrom(PetCard.class).set(lastName, "Smith").where(name, EQUALS, "Leonardo").executeUpdate());
        assertTrue(messages(exception).contains("ownerLastName"), () -> messages(exception));
        // A condition can name a column of another table, which the statement reaches from the rows it writes.
        assertEquals(rows(Integer.class, "SELECT p.id FROM pet p JOIN owner o ON p.owner_id = o.id WHERE o.last_name = 'Coleman'").size(),
                orm.updateFrom(PetCard.class).set(name, "Max").where(lastName, EQUALS, "Coleman").executeUpdate());
    }

    @ProjectionOf(LeanOwner.class)
    public record WithVisits(Integer id, @Projected("pet.owner") List<VisitLine> visits) implements Projection<Integer> {}

    @ProjectionOf(LeanOwner.class)
    public record WithJoinedVisits(Integer id, @Projected(value = "pet.owner", joined = true) List<VisitLine> visits)
            implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record WithEntityVisits(Integer id, @Projected("pet.owner") List<Visit> visits) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record WithJoinedEntityVisits(Integer id, @Projected(value = "pet.owner", joined = true) List<Visit> visits)
            implements Projection<Integer> {}

    private List<Integer> visitsOf(Integer owner) {
        return rows(Integer.class, "SELECT v.id FROM visit v JOIN pet p ON v.pet_id = p.id WHERE p.owner_id = %d ORDER BY v.id"
                .formatted(owner));
    }

    @Test
    void listFollowsAPathOfMoreThanOneForeignKey() {
        var owners = capture(() -> orm.selectFrom(WithVisits.class).orderBy(Metamodel.of(WithVisits.class, "id")).getResultList());
        assertEquals(2, statements.size());
        assertEquals(orm.entity(Owner.class).count(), owners.size());
        owners.forEach(owner -> assertEquals(visitsOf(owner.id()), owner.visits().stream().map(VisitLine::id).toList()));
        assertTrue(owners.stream().flatMap(owner -> owner.visits().stream()).anyMatch(visit -> "Madison".equals(visit.cityName())));
        var joined = capture(() -> orm.selectFrom(WithJoinedVisits.class).orderBy(Metamodel.of(WithJoinedVisits.class, "id"))
                .getResultList());
        assertEquals(1, statements.size());
        assertEquals(owners.stream().map(WithVisits::visits).toList(), joined.stream().map(WithJoinedVisits::visits).toList());
        var paged = orm.selectFrom(WithJoinedVisits.class).orderBy(Metamodel.of(WithJoinedVisits.class, "id"))
                .page(Pageable.ofSize(4)).content();
        assertEquals(joined.subList(0, 4), paged);
    }

    @Test
    void listOfEntitiesFollowsAPath() {
        var owners = orm.selectFrom(WithEntityVisits.class).orderBy(Metamodel.of(WithEntityVisits.class, "id")).getResultList();
        owners.forEach(owner -> assertEquals(visitsOf(owner.id()), owner.visits().stream().map(Visit::id).toList()));
        assertEquals(owners.stream().map(WithEntityVisits::visits).toList(),
                orm.selectFrom(WithJoinedEntityVisits.class).orderBy(Metamodel.of(WithJoinedEntityVisits.class, "id")).getResultList().stream().map(WithJoinedEntityVisits::visits).toList());
    }

    @ProjectionOf(Pet.class)
    public record PetWithLines(@Projected("id") Integer petId, @Nullable @Projected("owner.lastName") String ownerLastName,
                               List<VisitDay> visits) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    public record PetWithJoinedLines(@Projected("id") Integer petId, @Nullable @Projected("owner.lastName") String ownerLastName,
                                     @Projected(joined = true) List<VisitDay> visits) implements Projection<Integer> {}

    @ProjectionOf(Visit.class)
    public record VisitDay(Integer id, @Projected("visitDate") LocalDate day) implements Projection<Integer> {}

    @Test
    void projectionWithPathsHasLists() {
        var pets = orm.projection(PetWithLines.class).findAll();
        assertEquals(orm.entity(Pet.class).count(), pets.size());
        pets.forEach(pet -> assertEquals(rows(Integer.class, "SELECT id FROM visit WHERE pet_id = %d ORDER BY id".formatted(pet.petId())),
                pet.visits().stream().map(VisitDay::id).toList()));
        assertTrue(pets.stream().anyMatch(pet -> pet.ownerLastName() != null && !pet.visits().isEmpty()));
        var joined = capture(() -> orm.selectFrom(PetWithJoinedLines.class)
                .where(Metamodel.of(PetWithJoinedLines.class, "ownerLastName"), IS_NOT_NULL)
                .orderBy(Metamodel.of(PetWithJoinedLines.class, "petId")).getResultList());
        assertEquals(1, statements.size());
        assertEquals(pets.stream().filter(pet -> pet.ownerLastName() != null).map(PetWithLines::visits).toList(),
                joined.stream().map(PetWithJoinedLines::visits).toList());
        assertEquals(joined, orm.entity(Pet.class).select(PetWithJoinedLines.class).where(Pet_.owner, IS_NOT_NULL)
                .orderBy(Pet_.id).getResultList());
    }

    @DbTable("pet")
    public record PetLink(@PK Integer id, @Nullable @FK Ref<Owner> owner, @FK Ref<PetType> type) implements Entity<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerWithTypes(Integer id, @Projected(value = "owner", through = PetLink.class) List<PetType> types)
            implements Projection<Integer> {}

    @ProjectionOf(City.class)
    public record CityWithTypes(Integer id, @Projected(value = "owner.city", through = LeanPet.class, joined = true) List<PetType> types)
            implements Projection<Integer> {}

    @Test
    void listFollowsAPathFromTheTypeItGoesThrough() {
        orm.projection(OwnerWithTypes.class).findAll().forEach(owner -> assertEquals(
                rows(Integer.class, "SELECT DISTINCT type_id FROM pet WHERE owner_id = %d".formatted(owner.id())).stream().sorted().toList(),
                owner.types().stream().map(PetType::id).sorted().toList()));
        var cities = orm.projection(CityWithTypes.class).findAll();
        cities.forEach(city -> assertEquals(
                rows(Integer.class, "SELECT DISTINCT p.type_id FROM pet p JOIN owner o ON p.owner_id = o.id WHERE o.city_id = %d".formatted(city.id()))
                        .stream().sorted().toList(),
                city.types().stream().map(PetType::id).sorted().toList()));
        assertTrue(cities.stream().anyMatch(city -> !city.types().isEmpty()));
    }

    @ProjectionOf(Specialty.class)
    public record SpecialtyName(Integer id, String name) implements Projection<Integer> {}

    @ProjectionOf(Vet.class)
    public record VetWithSpecialties(Integer id, List<SpecialtyName> specialties) implements Projection<Integer> {}

    @ProjectionOf(Vet.class)
    public record VetWithJoinedSpecialties(Integer id, @Projected(joined = true) List<SpecialtyName> specialties)
            implements Projection<Integer> {}

    @Test
    void joinedListNeedsNoType() {
        var vets = orm.projection(VetWithSpecialties.class).findAll();
        var joined = capture(() -> orm.projection(VetWithJoinedSpecialties.class).findAll());
        assertEquals(1, statements.size());
        assertEquals(vets.stream().map(VetWithSpecialties::specialties).toList(),
                joined.stream().map(VetWithJoinedSpecialties::specialties).toList());
        assertTrue(joined.stream().anyMatch(vet -> !vet.specialties().isEmpty()));
    }

    @DbTable("visit")
    public record VisitOfLine(@PK Integer id, @FK Ref<PetKeys> pet) implements Entity<Integer> {}

    @Test
    void entityRefersToAProjectionThatMapsPathsByReference() {
        var visit = orm.entity(VisitOfLine.class).select().orderBy(Metamodel.of(VisitOfLine.class, "id")).getResultList().getFirst();
        assertEquals(visit.pet().id(), visit.pet().fetch().petId());
        var beyond = Metamodel.<VisitOfLine, Integer>of(VisitOfLine.class, "pet.cityId");
        var exception = assertThrows(PersistenceException.class,
                () -> orm.entity(VisitOfLine.class).select().where(beyond, EQUALS, 1).getResultList());
        assertTrue(messages(exception).contains("Cannot resolve 'pet.cityId' on VisitOfLine: PetKeys maps 'cityId' by path, so only a "
                + "query on PetKeys or its source LeanPet reads it. Refer to LeanPet in place of PetKeys."), () -> messages(exception));
        var pet = Metamodel.<VisitOfLine, PetKeys>of(VisitOfLine.class, "pet");
        var fetch = assertThrows(PersistenceException.class,
                () -> orm.entity(VisitOfLine.class).select().fetch(pet).getResultList());
        assertTrue(messages(fetch).contains("Cannot resolve 'pet' on VisitOfLine: it references PetKeys, which maps a component by path "
                + "and is read from the rows of LeanPet. Refer to LeanPet, or fetch it on demand."), () -> messages(fetch));
    }

    private static String messages(Throwable exception) {
        var messages = new StringBuilder();
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            messages.append(cause.getMessage()).append(System.lineSeparator());
        }
        return messages.toString();
    }

    @DbTable("adoption")
    public record CatAdoption(@PK Integer id, @FK Cat animal) implements Entity<Integer> {}

    @ProjectionOf(CatAdoption.class)
    public record CatAdoptionView(Integer id, @Projected("animal") Cat cat) implements Projection<Integer> {}

    @Test
    void pathToASubtypeReadsItsDiscriminator() {
        var adoption = capture(() -> orm.projection(CatAdoptionView.class).getById(1));
        assertEquals(new Cat(1, "Whiskers", true), adoption.cat());
        assertEquals("""
                SELECT ca.id, ca.animal_id, c.name, c.indoor, c.dtype
                FROM adoption ca
                INNER JOIN animal c ON ca.animal_id = c.id
                WHERE ca.id = ?""", statements.getFirst());
        // The row is of another subtype than the component declares.
        assertThrows(PersistenceException.class, () -> orm.projection(CatAdoptionView.class).getById(2));
    }

    @Test
    void joinNamesThePathsOfTheProjection() {
        Metamodel<PetKeys, Integer> petId = Metamodel.of(PetKeys.class, "petId");
        Metamodel<PetKeys, Integer> ownerId = Metamodel.of(PetKeys.class, "ownerId");
        assertEquals(orm.entity(Visit.class).count(), orm.selectFrom(PetKeys.class).innerJoin(Visit.class)
                .on(it -> it.where(Metamodel.<Visit, Integer>of(Visit.class, "pet.id"), EQUALS, petId)).getResultCount());
        assertEquals(rows(Long.class, "SELECT COUNT(*) FROM pet WHERE owner_id IS NOT NULL").getFirst(),
                orm.selectFrom(PetKeys.class).innerJoin(Owner.class)
                        .on(it -> it.where(ownerId, EQUALS, Metamodel.<Owner, Integer>of(Owner.class, "id"))).getResultCount());
    }

    @ProjectionOf(Pet.class)
    public record OwnerOfPet(@Nullable @Projected("owner") OwnerName owner) implements Data {}

    public record PetsOfOwner(@Nullable OwnerOfPet pet, long pets) {}

    public record PetsOfType(TypeOfPet pet, long pets) {}

    @ProjectionOf(Pet.class)
    public record TypeOfPet(@Projected("type") Ref<PetType> type) implements Data {}

    /** A group names the key of the owner when the columns of the owner are selected, and the foreign key otherwise. */
    @Test
    void groupNamesTheKeyThatIsSelected() {
        var owners = capture(() -> orm.entity(Pet.class).select(PetsOfOwner.class, raw("\0, COUNT(*)", OwnerOfPet.class))
                .where(Pet_.owner, IS_NOT_NULL).groupBy(Pet_.owner).getResultList());
        assertTrue(statements.getFirst().contains("GROUP BY o.id"), statements.getFirst());
        assertEquals(rows(Long.class, "SELECT COUNT(DISTINCT owner_id) FROM pet").getFirst(), owners.size());
        var types = capture(() -> orm.entity(Pet.class).select(PetsOfType.class, raw("\0, COUNT(*)", TypeOfPet.class))
                .groupBy(Pet_.type).getResultList());
        assertTrue(statements.getFirst().contains("GROUP BY p.type_id"), statements.getFirst());
        assertEquals(rows(Long.class, "SELECT COUNT(DISTINCT type_id) FROM pet").getFirst(), types.size());
    }

    @QueryColumn(field = "lastNameFolded", type = String.class)
    @ProjectionOf(Owner.class)
    public record OwnerCity(@PK @Projected("id") Integer ownerId, String lastName, @Nullable @Projected("address.city.name") String cityName)
            implements Projection<Integer> {}

    @Test
    void queryColumnOfTheSourceSelectsTheProjection() {
        var folded = Metamodel.<OwnerCity, String>of(OwnerCity.class, "lastNameFolded");
        var owners = orm.projection(OwnerCity.class).select().where(folded, EQUALS, "davis").getResultList();
        assertEquals(List.of("Davis", "Davis"), owners.stream().map(OwnerCity::lastName).toList());
        assertEquals(owners.getFirst(), orm.projection(OwnerCity.class).getById(owners.getFirst().ownerId()));
    }

    /** The source refers to a projection, which leaves its columns and keys to its own source. */
    @DbTable("pet")
    public record PetOfOwnerName(@PK Integer id, String name, @Nullable @FK Ref<OwnerName> owner) implements Entity<Integer> {}

    @ProjectionOf(PetOfOwnerName.class)
    public record PetOfOwnerLine(Integer id, @Nullable @Projected("owner.lastName") String ownerLastName,
                                 @Nullable @Projected("owner.id") Integer ownerId) implements Projection<Integer> {}

    @Test
    void pathPassesAProjectionThatTheSourceRefersTo() {
        var pets = capture(() -> orm.projection(PetOfOwnerLine.class).select().orderBy(Metamodel.of(PetOfOwnerLine.class, "id"))
                .getResultList());
        assertEquals("""
                SELECT poon.id, "on".last_name, poon.owner_id
                FROM pet poon
                LEFT JOIN owner "on" ON poon.owner_id = "on".id
                ORDER BY poon.id""", statements.getFirst());
        assertEquals(rows(String.class, "SELECT o.last_name FROM pet p LEFT JOIN owner o ON p.owner_id = o.id ORDER BY p.id"),
                pets.stream().map(PetOfOwnerLine::ownerLastName).toList());
    }

    /** The primary key of the type the path passes is a foreign key, which the column of the pet refers to as well. */
    @DbTable("pet")
    public record PetOfPrimary(@PK Integer id, @Nullable @FK("owner_id") Ref<OwnerPrimaryPet> primary) implements Entity<Integer> {}

    @ProjectionOf(PetOfPrimary.class)
    public record PetOfPrimaryLine(Integer id, @Nullable @Projected("primary.owner") Ref<Owner> owner) implements Projection<Integer> {}

    @Test
    void keyThatIsAForeignKeyIsReadFromTheRowThatHasTheForeignKey() {
        var id = Metamodel.<PetOfPrimaryLine, Integer>of(PetOfPrimaryLine.class, "id");
        var pets = capture(() -> orm.projection(PetOfPrimaryLine.class).select().orderBy(id).getResultList());
        assertEquals("""
                SELECT pop.id, pop.owner_id
                FROM pet pop
                ORDER BY pop.id""", statements.getFirst());
        assertEquals(rows(Integer.class, "SELECT owner_id FROM pet ORDER BY id"),
                pets.stream().map(pet -> pet.owner() == null ? null : (Integer) pet.owner().id()).toList());
    }

    @Test
    void statementsOfATemplateNameTheProjection() {
        Metamodel<PetLine, String> petName = Metamodel.of(PetLine.class, "petName");
        assertEquals(1, orm.query(raw("UPDATE \0 SET name = 'Leon' WHERE \0 = 'Leo'", update(PetLine.class), petName)).executeUpdate());
        assertEquals(1, orm.query(raw("SELECT COUNT(DISTINCT p.id) FROM \0 RIGHT JOIN \0 ON v.pet_id = p.id WHERE \0 = 'Leon'",
                from(Visit.class, "v", false), table(PetLine.class, "p"), column(petName))).getSingleResult(Long.class));
        var id = Metamodel.<PetCard, Integer>of(PetCard.class, "id");
        var pet = orm.projection(PetCard.class).getById(2);
        // The columns of other tables are not written.
        assertEquals(1, orm.query(raw("UPDATE \0 SET \0 WHERE \0 = 2", update(PetCard.class),
                set(new PetCard(2, "Rosemary", "Nobody", pet.cityName())), id)).executeUpdate());
        assertEquals(new PetCard(2, "Rosemary", pet.ownerLastName(), pet.cityName()), orm.projection(PetCard.class).getById(2));
        // The same statement with a record of the source sets every column of the source.
        var basil = orm.entity(Pet.class).getById(2);
        var entity = new Pet(2, "Rose", basil.birthDate(), basil.type(), orm.entity(Owner.class).getById(3));
        assertEquals(1, orm.query(raw("UPDATE \0 SET \0 WHERE \0 = 2", update(PetCard.class), set(entity), id)).executeUpdate());
        assertEquals(entity, orm.entity(Pet.class).getById(2));
        // Not every database deletes by alias, so the statement does not have to run here.
        statements.clear();
        assertThrows(PersistenceException.class, () -> observe(sql -> statements.add(sql.statement()),
                () -> orm.query(raw("DELETE \0 FROM \0 WHERE \0 = 1", delete(VisitDay.class), from(VisitDay.class, false),
                        Metamodel.of(VisitDay.class, "id"))).executeUpdate()));
        assertEquals(List.of("DELETE v FROM visit v WHERE v.id = 1"), statements);
    }

    @Test
    void recordOfTheProjectionNamesItsRow() {
        var visit = orm.projection(VisitDay.class).getById(1);
        assertEquals(1, orm.deleteFrom(VisitDay.class).where(it -> it.where(visit)).executeUpdate());
        assertEquals(1, orm.deleteFrom(VisitDay.class).where(it -> it.whereRef(Ref.of(VisitDay.class, 2))).executeUpdate());
        assertTrue(orm.entity(Visit.class).findById(1).isEmpty());
        assertTrue(orm.entity(Visit.class).findById(2).isEmpty());
    }

    /** The key of the pet is the foreign key column of the visit, and the date is a column of the visit as well. */
    @ProjectionOf(Visit.class)
    public record VisitKeys(Integer id, @UK @Projected("pet.id") Integer petId, @UK @Projected("visitDate") LocalDate day)
            implements Projection<Integer> {}

    @Test
    void uniqueKeyOnAColumnOfTheRowItselfIsKept() {
        var visits = orm.projection(VisitKeys.class).findAll();
        assertEquals(rows(Integer.class, "SELECT pet_id FROM visit ORDER BY id"),
                visits.stream().sorted(Comparator.comparing(VisitKeys::id)).map(VisitKeys::petId).toList());
    }

    /** The visit holds both columns of the compound key. */
    @ProjectionOf(VisitWithCompoundFK.class)
    public record VisitCompoundKey(Integer id, @UK @Nullable @Projected("vetSpecialty.id") VetSpecialtyPK vetSpecialtyId)
            implements Projection<Integer> {}

    @Test
    void uniqueKeyOnACompoundKeyThatTheRowHoldsIsKept() {
        assertEquals(rows(Integer.class, "SELECT id FROM visit ORDER BY id"),
                orm.projection(VisitCompoundKey.class).findAll().stream().map(VisitCompoundKey::id).sorted().toList());
    }

    @Test
    void schemaOfTheProjectionIsTheOneOfItsOwnColumns() {
        assertEquals(List.of(), orm.validateSchema(List.of(PetLine.class, VisitLine.class, PetKeys.class, PetPlace.class,
                VisitSummary.class, WithVisits.class)));
    }
}
