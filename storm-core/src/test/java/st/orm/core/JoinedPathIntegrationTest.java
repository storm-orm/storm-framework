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
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IS_NOT_NULL;
import static st.orm.Operator.IS_NULL;
import static st.orm.core.template.SqlInterceptor.observe;
import static st.orm.core.template.TemplateString.raw;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.DbColumn;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Inline;
import st.orm.JoinType;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.Projected;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.ProjectionQuery;
import st.orm.Ref;
import st.orm.core.model.Owner;
import st.orm.core.model.Owner_;
import st.orm.core.model.Pet;
import st.orm.core.model.PetType;
import st.orm.core.model.Pet_;
import st.orm.core.model.Visit;
import st.orm.core.model.Visit_;
import st.orm.core.model.polymorphic.Adoption;
import st.orm.core.model.polymorphic.Adoption_;
import st.orm.core.model.polymorphic.Animal;
import st.orm.core.model.polymorphic.Cat;
import st.orm.core.model.polymorphic.JoinedAdoption;
import st.orm.core.model.polymorphic.JoinedAnimal;
import st.orm.core.model.polymorphic.JoinedCat_;
import st.orm.core.model.polymorphic.JoinedTreatment;
import st.orm.core.model.polymorphic.Treatment;
import st.orm.core.template.ORMTemplate;

/**
 * A path from a table the query joins explicitly joins the table it reaches on demand, as a path from the root does.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class JoinedPathIntegrationTest {

    @Autowired
    private DataSource dataSource;

    private final List<String> statements = new ArrayList<>();

    public record LastNameAndType(String lastName, String type) {}

    private ORMTemplate orm() {
        return ORMTemplate.of(dataSource);
    }

    private <T> T capture(Supplier<T> query) {
        statements.clear();
        var result = new ArrayList<T>(1);
        observe(sql -> statements.add(sql.statement()), () -> result.add(query.get()));
        return result.getFirst();
    }

    private String statement() {
        return statements.getFirst().replaceAll("\\s+", " ");
    }

    @Test
    public void pathFromJoinedTableFiltersThroughTheTableItReaches() {
        var owners = capture(() -> orm().entity(Owner.class).select()
                .innerJoin(Pet.class).on(Owner.class)
                .where(Pet_.type.name, EQUALS, "dog")
                .getResultList());
        assertEquals(4, owners.size());
        assertEquals(Set.of(3, 8, 10), owners.stream().map(Owner::id).collect(Collectors.toSet()));
        assertTrue(statement().contains("INNER JOIN pet p ON p.owner_id = o.id INNER JOIN pet_type pt ON p.type_id = pt.id"), statement());
        assertTrue(statement().contains("WHERE pt.name = ?"), statement());
    }

    @Test
    public void pathFromJoinedTableSelectsThroughTheTableItReaches() {
        var rows = orm().selectFrom(Owner.class, LastNameAndType.class, raw("\0, \0", Owner_.lastName, Pet_.type.name))
                .innerJoin(Pet.class).on(Owner.class)
                .getResultList();
        assertEquals(12, rows.size());
        assertEquals(List.of("cat", "lizard"), rows.stream()
                .filter(row -> row.lastName().equals("Davis"))
                .map(LastNameAndType::type)
                .sorted()
                .toList());
    }

    @Test
    public void pathFromJoinedTableGroupsThroughTheTableItReaches() {
        var counts = orm().selectFrom(Owner.class, Long.class, raw("COUNT(*)"))
                .innerJoin(Pet.class).on(Owner.class)
                .groupBy(Pet_.type.name)
                .getResultList();
        assertEquals(6, counts.size());
        assertEquals(12L, counts.stream().mapToLong(Long::longValue).sum());
    }

    @Test
    public void pathFromJoinedTableOrdersThroughTheTableItReaches() {
        var rows = orm().selectFrom(Owner.class, LastNameAndType.class, raw("\0, \0", Owner_.lastName, Pet_.type.name))
                .innerJoin(Pet.class).on(Owner.class)
                .orderBy(Pet_.type.name)
                .getResultList();
        var types = rows.stream().map(LastNameAndType::type).toList();
        assertEquals(types.stream().sorted().toList(), types);
    }

    @Test
    public void pathFromLeftJoinedTableJoinsTheTableItReachesWithALeftJoin() {
        var owners = capture(() -> orm().entity(Owner.class).select()
                .leftJoin(Pet.class).on(Owner.class)
                .where(Pet_.type.name, EQUALS, "dog")
                .getResultList());
        assertEquals(4, owners.size());
        assertTrue(statement().contains("LEFT JOIN pet p ON p.owner_id = o.id LEFT JOIN pet_type pt ON p.type_id = pt.id"), statement());
    }

    @Test
    public void selectedJoinedEntityIsHydratedWithItsEagerForeignKeys() {
        var pets = capture(() -> orm().entity(Owner.class).select(Pet.class)
                .innerJoin(Pet.class).on(Owner.class)
                .getResultList());
        assertEquals(12, pets.size());
        assertTrue(pets.stream().allMatch(pet -> pet.owner() != null && pet.owner().lastName() != null));
        assertTrue(statement().contains("o.last_name, o.address, o.city_id, c.name, o.telephone, o.version FROM owner o LEFT JOIN city c ON o.city_id = c.id INNER JOIN pet p ON p.owner_id = o.id"), statement());
        assertFalse(statement().contains("o1"), statement());
    }

    @Test
    public void keyEquatedToTheQueryTableByAPredicateIsNotJoinedAgain() {
        var pets = capture(() -> orm().entity(Owner.class).select(Pet.class)
                .innerJoin(Pet.class).on(it -> it.where(Pet_.owner.id, EQUALS, Owner_.id))
                .where(Pet_.owner.lastName, EQUALS, "Davis")
                .getResultList());
        assertEquals(2, pets.size());
        assertTrue(statement().contains("INNER JOIN pet p ON p.owner_id = o.id"), statement());
        assertTrue(statement().contains("WHERE o.last_name = ?"), statement());
        assertFalse(statement().contains("o1"), statement());
    }

    @Test
    public void pathFromJoinedTableReachesTwoLevelsDeep() {
        var count = capture(() -> orm().selectFrom(Owner.class, Long.class, raw("COUNT(*)"))
                .innerJoin(Pet.class).on(Owner.class)
                .innerJoin(Visit.class).on(Pet.class)
                .where(Visit_.pet.type.name, EQUALS, "cat")
                .getSingleResult());
        assertEquals(6L, count);
        assertTrue(statement().contains("INNER JOIN pet p1 ON v.pet_id = p1.id INNER JOIN pet_type pt ON p1.type_id = pt.id"), statement());
    }

    @Test
    public void pathFromATableJoinedTwiceNamesTheJoins() {
        var e = assertThrows(PersistenceException.class, () -> orm().entity(Owner.class).select()
                .innerJoin(Pet.class).on(Owner.class)
                .innerJoin(Pet.class).on(Owner.class)
                .where(Pet_.type.name, EQUALS, "dog")
                .getResultList());
        var message = e.getCause().getMessage();
        assertTrue(message.contains("Multiple joins found for Pet: p, p1"), message);
    }

    /** Another entity of the table of the pet, which has its owner and leaves out the other columns. */
    @DbTable("pet")
    public record OwnedPet(@PK Integer id, @FK Owner owner) implements Entity<Integer> {}

    public record OwnerVisitCount(Owner owner, long count) {}

    /**
     * The visits refer to the pet, and the query reads another entity of that table. A path through the visit reads
     * the row that the join matched: the pet is not joined again, and the owner is the one the query selects.
     */
    @Test
    public void keyEquatedToAnotherEntityOfTheQueryTableReadsTheSameRow() {
        var visits = orm().selectFrom(OwnedPet.class, Owner.class).innerJoin(Visit.class).on(OwnedPet.class);
        var named = capture(() -> visits.where(Visit_.pet.name, EQUALS, "Leo").getResultList());
        assertTrue(statement().endsWith("INNER JOIN visit v ON v.pet_id = op.id WHERE op.name = ?"), statement());
        assertFalse(named.isEmpty());
        var owners = capture(() -> visits.distinct().orderBy(Visit_.pet.owner).getResultList());
        assertTrue(statement().endsWith("INNER JOIN visit v ON v.pet_id = op.id ORDER BY o.id"), statement());
        assertEquals(owners.stream().map(Owner::id).sorted().distinct().toList(), owners.stream().map(Owner::id).toList());
        var counts = capture(() -> orm()
                .selectFrom(OwnedPet.class, OwnerVisitCount.class, raw("\0, COUNT(*)", Owner.class))
                .innerJoin(Visit.class).on(OwnedPet.class)
                .groupBy(Metamodel.of(OwnedPet.class, "owner"))
                .having(raw("\0 > 3", Visit_.pet.owner))
                .getResultList());
        assertTrue(statement().matches("(?s).*GROUP BY o\\.id, c\\.id HAVING \\(?o\\.id > 3\\)?"), statement());
        assertTrue(counts.stream().allMatch(count -> count.owner().id() > 3));
    }

    /** A projection that leaves out most columns of the owner, and the foreign key to the city. */
    @DbTable("owner")
    public record OwnerSummary(@PK Integer id, String firstName) implements Projection<Integer> {}

    /**
     * The query's own table is that of the owner, but its type does not have what the paths through the pet name. The
     * join has matched the row, so its columns are read from the query's own table, and a table that only the entity
     * reaches is joined from there.
     */
    @Test
    public void keyEquatedToAProjectionOfTheQueryTableLeadsToTheEntity() {
        var id = Metamodel.<OwnerSummary, Integer>of(OwnerSummary.class, "id");
        var derived = orm().selectFrom(OwnerSummary.class).innerJoin(Pet.class).on(OwnerSummary.class).widen();
        var named = orm().selectFrom(OwnerSummary.class).innerJoin(Pet.class).on(it -> it.where(Pet_.owner.id, EQUALS, id)).widen();
        for (var query : List.of(derived, named)) {
            var owners = capture(() -> query.where(Pet_.owner.lastName, EQUALS, "Davis").getResultList());
            assertEquals(2, owners.size());
            assertTrue(statement().endsWith("FROM owner os INNER JOIN pet p ON p.owner_id = os.id WHERE os.last_name = ?"), statement());
            assertEquals(12, capture(() -> query.orderBy(Pet_.owner.address.city.name).getResultList()).size());
            assertTrue(statement().endsWith("LEFT JOIN city c ON os.city_id = c.id ORDER BY c.name"), statement());
        }
        var pets = orm().selectFrom(OwnerSummary.class, Pet.class)
                .innerJoin(Pet.class).on(it -> it.where(Pet_.owner.id, EQUALS, id)).getResultList();
        assertEquals(12, pets.size());
        assertEquals(Set.copyOf(orm().entity(Pet.class).select().innerJoin(Owner.class).on(Pet.class).getResultList()), Set.copyOf(pets));
    }

    @DbTable("country_city")
    public record Town(@PK Integer id, String name) implements Entity<Integer> {}

    /** The countries with their capital. */
    @DbTable("country")
    public record Country(@PK Integer id, String name, @FK("capital_id") Town city) implements Entity<Integer> {}

    /** The countries with their largest city, under the name that the entity has for the capital. */
    @DbTable("country")
    public record LargestCity(@PK Integer id, @FK("largest_city_id") Town city) implements Projection<Integer> {}

    /** The countries with a reference to their capital, by the column of the entity. */
    @DbTable("country")
    public record CapitalReference(@PK Integer id, @FK("capital_id") Ref<Town> city) implements Projection<Integer> {}

    @DbTable("app_user")
    public record Resident(@PK Integer id, String name, @FK Country country) implements Entity<Integer> {}

    /**
     * Two types of a table can give one name to different columns. The path from the joined table leads through the
     * column of its own type, so a table is shared only where both types reach it by the same column.
     */
    @Test
    public void fieldOfTheSameNameOnAnotherColumnLeadsToAnotherRow() {
        var cityName = Metamodel.<Resident, String>of(Resident.class, "country.city.name");
        var residents = orm().entity(Resident.class).findAll();
        assertEquals(Set.of("Amsterdam", "Brussels"), residents.stream().map(it -> it.country().city().name()).collect(Collectors.toSet()));
        var largest = orm().selectFrom(LargestCity.class, Resident.class).innerJoin(Resident.class).on(LargestCity.class);
        assertEquals(Set.copyOf(residents), Set.copyOf(capture(largest::getResultList)));
        assertTrue(statement().contains(" ON lc.capital_id = "), statement());
        assertEquals(1, largest.widen().where(cityName, EQUALS, "Amsterdam").getResultList().size());
        assertEquals(0, largest.widen().where(cityName, EQUALS, "Rotterdam").getResultList().size());
        var reference = orm().selectFrom(CapitalReference.class, Resident.class).innerJoin(Resident.class).on(CapitalReference.class);
        assertEquals(Set.copyOf(residents), Set.copyOf(capture(reference::getResultList)));
        assertEquals(2, statement().split("JOIN country_city ", -1).length, statement());
        assertEquals(1, reference.widen().where(cityName, EQUALS, "Amsterdam").getResultList().size());
    }

    @DbTable("country_city")
    public record TownName(@PK Integer id, String name) implements Projection<Integer> {}

    /** The countries with the name of their capital, read by another type than that of the entity. */
    @DbTable("country")
    public record CapitalName(@PK Integer id, @FK("capital_id") TownName city) implements Projection<Integer> {}

    /** The countries with the key of their capital as a number. */
    @DbTable("country")
    public record CapitalKey(@PK Integer id, @DbColumn("capital_id") Integer city) implements Projection<Integer> {}

    @DbTable("app_user")
    public record CapitalKeyResident(@PK Integer id, @FK("country_id") CapitalKey country) implements Entity<Integer> {}

    /** The types of a table can differ in what they have at a path, and then the joined table keeps its own tables. */
    @Test
    public void tableIsSharedOnlyWhereBothTypesLeadToTheSameType() {
        var cityName = Metamodel.<Resident, String>of(Resident.class, "country.city.name");
        var names = orm().selectFrom(CapitalName.class, Resident.class).innerJoin(Resident.class).on(CapitalName.class);
        assertEquals(Set.copyOf(orm().entity(Resident.class).findAll()), Set.copyOf(names.getResultList()));
        assertEquals(1, names.widen().where(cityName, EQUALS, "Amsterdam").getResultList().size());
        var keys = orm().selectFrom(Country.class, CapitalKeyResident.class).innerJoin(CapitalKeyResident.class).on(Country.class);
        assertEquals(Set.copyOf(orm().entity(CapitalKeyResident.class).findAll()), Set.copyOf(keys.getResultList()));
    }

    /** The largest city of a country is not its capital, so a grouping by the one does not determine the other. */
    @Test
    public void groupingByAPathOnAnotherColumnDoesNotDetermineTheTable() {
        var city = Metamodel.<Resident, Town>of(Resident.class, "country.city");
        var query = orm().selectFrom(LargestCity.class, Town.class).innerJoin(Resident.class).on(LargestCity.class).widen();
        var exception = assertThrows(PersistenceException.class, () -> query.groupBy(city).getResultList());
        assertTrue(exception.getMessage().contains("Grouping does not determine Town"), exception.getMessage());
    }

    /** An owner with its address as text, where the entity has a record with a city. */
    @DbTable("owner")
    public record OwnerLine(@PK Integer id, String address) implements Projection<Integer> {}

    @DbTable("pet")
    public record AddressedPet(@PK Integer id, @Nullable @FK OwnerLine owner) implements Entity<Integer> {}

    public record OwnerLink(@Nullable @FK Owner owner) {}

    @DbTable("pet")
    public record LinkedPet(@PK Integer id, @Inline OwnerLink link) implements Entity<Integer> {}

    /** The key of an inline record is reached by a longer path, which has tables of its own. */
    @Test
    public void joinedTableWithAnotherShapeIsReadAsItsOwnType() {
        long pets = orm().entity(Pet.class).select().where(Pet_.owner, IS_NOT_NULL).getResultCount();
        var addressed = capture(() -> orm().selectFrom(Owner.class, AddressedPet.class)
                .innerJoin(AddressedPet.class).on(Owner.class).getResultList());
        assertEquals(pets, addressed.size());
        assertTrue(addressed.stream().allMatch(pet -> pet.owner() != null && !pet.owner().address().isEmpty()));
        var lastName = Metamodel.<LinkedPet, String>of(LinkedPet.class, "link.owner.lastName");
        var linked = orm().selectFrom(Owner.class, LinkedPet.class).innerJoin(LinkedPet.class).on(Owner.class).widen();
        assertEquals(pets, linked.getResultList().size());
        assertEquals(orm().entity(Pet.class).select().where(Pet_.owner.lastName, EQUALS, "Davis").getResultCount(),
                linked.where(lastName, EQUALS, "Davis").getResultCount());
    }

    @DbTable("pet")
    public record PetReference(@PK Integer id, String name, @Nullable @FK Ref<Owner> owner) implements Projection<Integer> {}

    /** The owner is a reference for the query's own type, and a record for the pet of the selected visit. */
    @Test
    public void recordOfAJoinedTableIsReadAsAWholeWhereAPathBeyondAReferenceIsNamed() {
        var visits = orm().entity(Visit.class).findAll();
        var query = orm().selectFrom(PetReference.class, Visit.class).innerJoin(Visit.class).on(PetReference.class).widen();
        assertEquals(Set.copyOf(visits), Set.copyOf(capture(query::getResultList)));
        assertEquals(visits.stream().filter(visit -> visit.pet().owner().lastName().equals("Davis")).collect(Collectors.toSet()),
                Set.copyOf(capture(() -> query.where(Visit_.pet.owner.lastName, EQUALS, "Davis").getResultList())));
        assertTrue(statement().contains("FROM pet pr LEFT JOIN owner o ON pr.owner_id = o.id "), statement());
        assertEquals(2, statement().split("JOIN owner ", -1).length, statement());
    }

    /** The condition of a join can name a path from the query's own table beyond a reference that nothing else names. */
    @Test
    public void conditionOfAJoinNamesAPathBeyondAReference() {
        var lastName = Metamodel.<PetReference, String>of(PetReference.class, "owner.lastName");
        var query = orm().selectFrom(PetReference.class).leftJoin(Visit.class)
                .on(PetReference.class, it -> it.where(raw("\0 = 'Davis'", lastName))).widen();
        long rows = capture(query::getResultCount);
        assertTrue(statement().endsWith("FROM pet pr LEFT JOIN owner o ON pr.owner_id = o.id LEFT JOIN visit v ON v.pet_id = pr.id AND (o.last_name = 'Davis')"), statement());
        assertEquals(rows, orm().entity(Pet.class).select().leftJoin(Visit.class)
                .on(Pet.class, it -> it.where(raw("\0 = 'Davis'", Pet_.owner.lastName))).getResultCount());
    }

    /** The query's own table refers to the joined one here, so a table beyond the joined one is joined after it. */
    @Test
    public void conditionOfAJoinIsRefusedForATableThatIsJoinedLater() {
        for (var type : List.of(JoinType.inner(), JoinType.left())) {
            var joined = orm().selectFrom(Owner.class).crossJoin(Visit.class)
                    .join(type, Pet.class, "").on(Visit.class, it -> it.where(Pet_.owner.lastName, EQUALS, "Davis")).widen();
            var template = orm().selectFrom(Owner.class)
                    .join(type, Pet.class, "").on(raw("\0 = \0 AND \0 = 'Davis'", Pet_.owner, Owner_.id, Pet_.owner.lastName)).widen();
            for (var query : List.of(joined, joined.where(Pet_.owner.lastName, IS_NOT_NULL), template, template.where(Pet_.owner.lastName, IS_NOT_NULL))) {
                var exception = assertThrows(PersistenceException.class, query::getResultList);
                assertTrue(exception.getMessage().contains("The condition of the join of Pet names a column of Owner at 'owner', a table beyond the rows the join adds"), exception.getMessage());
            }
        }
    }

    /** The table of a subtype is joined after that of its hierarchy, whose condition has only the shared columns. */
    @Test
    public void conditionOfAJoinIsRefusedForAColumnOfASubtypeTable() {
        for (var type : List.of(JoinType.inner(), JoinType.left())) {
            var animals = orm().selectFrom(JoinedAdoption.class).join(type, JoinedAnimal.class, "");
            var indoor = animals.on(JoinedAdoption.class, it -> it.where(raw("\0 = TRUE", JoinedCat_.indoor))).widen();
            for (var query : List.of(indoor, indoor.where(JoinedCat_.indoor, EQUALS, true))) {
                var exception = assertThrows(PersistenceException.class, query::getResultList);
                assertTrue(exception.getMessage().contains("The condition of the join of JoinedAnimal names a column of JoinedCat at 'indoor', a table beyond the rows the join adds"), exception.getMessage());
            }
            var shared = orm().selectFrom(JoinedAdoption.class).join(type, JoinedAnimal.class, "")
                    .on(JoinedAdoption.class, it -> it.where(raw("\0 IS NOT NULL", JoinedCat_.name)));
            assertEquals(orm().entity(JoinedAdoption.class).count(), capture(shared::getResultCount));
        }
    }

    /** A pet as its name and that of its owner. */
    @ProjectionOf(Pet.class)
    public record PetLine(@PK Integer id, String name, @Nullable @Projected("owner.lastName") String ownerName) implements Projection<Integer> {}

    /** A projection of the joined table maps a column of the owner, which is read from the query's own table. */
    @Test
    public void projectionOfAJoinedTableMapsAColumnOfTheQueryTable() {
        var expected = orm().entity(Pet.class).findAll().stream().filter(pet -> pet.owner() != null)
                .map(pet -> new PetLine(pet.id(), pet.name(), pet.owner().lastName())).collect(Collectors.toSet());
        var lines = capture(() -> orm().selectFrom(OwnerSummary.class, PetLine.class)
                .innerJoin(Pet.class).on(OwnerSummary.class).getResultList());
        assertEquals(expected, Set.copyOf(lines));
        assertTrue(statement().endsWith("FROM owner os INNER JOIN pet p ON p.owner_id = os.id"), statement());
    }

    /** A pet with its type as a record, and its owner as a reference. */
    @DbTable("pet")
    public record TypedPet(@PK Integer id, String name, @FK PetType type, @Nullable @FK Ref<Owner> owner) implements Entity<Integer> {}

    /** The joined table holds the key that the join matches as a reference, to another type than that of the query. */
    @Test
    public void pathBeyondAMatchedReferenceReadsTheRowOfTheQuery() {
        var pets = orm().selectFrom(OwnerSummary.class).innerJoin(TypedPet.class).on(OwnerSummary.class).widen();
        var typeName = Metamodel.<TypedPet, String>of(TypedPet.class, "type.name");
        capture(() -> pets.where(typeName, EQUALS, "cat").getResultList());
        assertTrue(statement().endsWith("FROM owner os INNER JOIN pet tp ON tp.owner_id = os.id INNER JOIN pet_type pt ON tp.type_id = pt.id WHERE pt.name = ?"), statement());
        var city = JoinedPathIntegrationTest_.TypedPet_.owner.address.city.name;
        capture(() -> pets.where(raw("\0 = 'Madison'", city)).getResultList());
        assertTrue(statement().endsWith("FROM owner os INNER JOIN pet tp ON tp.owner_id = os.id LEFT JOIN city c ON os.city_id = c.id WHERE c.name = 'Madison'"), statement());
    }

    @DbTable("animal")
    public record AnimalName(@PK Integer id, String name) implements Projection<Integer> {}

    @DbTable("adoption")
    public record NamedAdoption(@PK Integer id, @FK("animal_id") AnimalName animal) implements Entity<Integer> {}

    /** The rows of a sealed hierarchy span more than its table, so its types keep tables of their own. */
    @Test
    public void matchedKeyOfASealedHierarchyLeadsToATableOfItsOwn() {
        var animalId = Metamodel.<NamedAdoption, Integer>of(NamedAdoption.class, "animal.id");
        var animalName = Metamodel.<NamedAdoption, String>of(NamedAdoption.class, "animal.name");
        var id = Metamodel.<Animal, Integer>of(Animal.class, "id");
        var animals = orm().selectFrom(Animal.class).innerJoin(NamedAdoption.class).on(it -> it.where(animalId, EQUALS, id)).widen();
        assertEquals(List.of(3), capture(() -> animals.where(animalName, EQUALS, "Rex").getResultList()).stream().map(Animal::id).toList());
        assertTrue(statement().endsWith("FROM animal a INNER JOIN adoption na ON na.animal_id = a.id INNER JOIN animal an ON na.animal_id = an.id WHERE an.name = ?"), statement());
        @SuppressWarnings("unchecked")
        var animal = (Metamodel<Adoption, Integer>) (Metamodel<?, ?>) Adoption_.animal;
        var nameId = Metamodel.<AnimalName, Integer>of(AnimalName.class, "id");
        var names = capture(() -> orm().selectFrom(AnimalName.class)
                .innerJoin(Adoption.class).on(it -> it.where(animal, EQUALS, nameId)).widen()
                .where(Adoption_.animal, IS_NOT_NULL).getResultList());
        assertEquals(List.of("Rex", "Whiskers"), names.stream().map(AnimalName::name).sorted().toList());
        assertTrue(statement().endsWith("FROM animal an INNER JOIN adoption a ON a.animal_id = an.id WHERE a.animal_id IS NOT NULL"), statement());
    }

    @ProjectionQuery("SELECT id, last_name FROM owner WHERE city_id = 1")
    public record SunPrairieOwner(@PK Integer id, String lastName) implements Projection<Integer> {}

    @DbTable("pet")
    public record SunPrairiePet(@PK Integer id, @Nullable @FK("owner_id") SunPrairieOwner owner) implements Entity<Integer> {}

    /** A projection with a query of its own maps no table, so a comparison with its key is a condition as written. */
    @Test
    public void comparisonWithTheKeyOfAQueryIsTheConditionOfTheJoin() {
        var ownerId = Metamodel.<SunPrairieOwner, Integer>of(SunPrairieOwner.class, "id");
        long pets = orm().entity(Pet.class).select().where(Pet_.owner.address.city.id, EQUALS, 1).getResultCount();
        assertTrue(pets > 0);
        assertEquals(pets, orm().selectFrom(SunPrairieOwner.class)
                .innerJoin(Pet.class).on(it -> it.where(Pet_.owner.id, EQUALS, ownerId)).getResultList().size());
        var petOwnerId = Metamodel.<SunPrairiePet, Integer>of(SunPrairiePet.class, "owner.id");
        assertEquals(12, orm().selectFrom(Owner.class)
                .innerJoin(SunPrairiePet.class).on(it -> it.where(petOwnerId, EQUALS, Owner_.id)).getResultList().size());
    }

    @DbTable("adoption")
    public record CatAdoption(@PK Integer id, @FK("animal_id") Cat animal) implements Entity<Integer> {}

    /** A subtype has the rows of its hierarchy that are its own, also where the row of the query is known. */
    @Test
    public void matchedKeyOfASubtypeLeadsToATableOfItsOwn() {
        var catId = Metamodel.<CatAdoption, Integer>of(CatAdoption.class, "animal.id");
        var catIndoor = Metamodel.<CatAdoption, Boolean>of(CatAdoption.class, "animal.indoor");
        var nameId = Metamodel.<AnimalName, Integer>of(AnimalName.class, "id");
        var names = capture(() -> orm().selectFrom(AnimalName.class)
                .innerJoin(CatAdoption.class).on(it -> it.where(catId, EQUALS, nameId)).widen()
                .where(catIndoor, EQUALS, true).getResultList());
        assertEquals(List.of("Whiskers"), names.stream().map(AnimalName::name).toList());
        assertTrue(statement().contains("INNER JOIN adoption ca ON ca.animal_id = an.id INNER JOIN animal c ON ca.animal_id = c.id"), statement());
    }

    /** A sealed entity has a table of its own, which a path beyond a reference to it joins. */
    @Test
    public void pathBeyondAReferenceToASealedEntityJoinsItsTable() {
        var animalName = Metamodel.<Adoption, String>of(Adoption.class, "animal.name");
        var named = capture(() -> orm().selectFrom(Adoption.class).where(animalName, EQUALS, "Rex").getResultList());
        assertEquals(List.of(2), named.stream().map(Adoption::id).toList());
        assertTrue(statement().endsWith("FROM adoption a INNER JOIN animal a1 ON a.animal_id = a1.id WHERE a1.name = ?"), statement());
        var ordered = capture(() -> orm().selectFrom(Adoption.class).orderBy(animalName).getResultList());
        assertEquals(List.of(2, 1), ordered.stream().map(Adoption::id).toList());
        var names = capture(() -> orm().selectFrom(Adoption.class, String.class, raw("\0", animalName)).getResultList());
        assertEquals(List.of("Rex", "Whiskers"), names.stream().sorted().toList());
    }

    /** The row a left join leaves empty has no animal, which the row of the query cannot tell. */
    @Test
    public void pathThroughAnOuterJoinToASealedEntityReadsTheRowItLeadsTo() {
        var animalName = Metamodel.<Adoption, String>of(Adoption.class, "animal.name");
        var adoptionId = Metamodel.<Adoption, Integer>of(Adoption.class, "id");
        var adopted = orm().selectFrom(Animal.class).leftJoin(Adoption.class).on(Animal.class).widen();
        assertEquals(2, capture(() -> adopted.where(animalName, IS_NULL).getResultCount()));
        assertTrue(statement().endsWith("FROM animal a LEFT JOIN adoption a1 ON a1.animal_id = a.id LEFT JOIN animal a2 ON a1.animal_id = a2.id WHERE a2.name IS NULL"), statement());
        assertEquals(2, capture(() -> adopted.where(animalName, IS_NOT_NULL).getResultCount()));
        var ordered = capture(() -> adopted.orderBy(animalName).getResultList());
        assertEquals(List.of("Rex", "Whiskers"), ordered.stream().map(Animal::name).skip(2).toList());
        var first = orm().selectFrom(Animal.class).rightJoin(Adoption.class)
                .on(Animal.class, it -> it.where(adoptionId, EQUALS, 1)).widen();
        assertEquals(2, capture(() -> first.where(animalName, IS_NOT_NULL).getResultCount()));
        assertTrue(statement().endsWith("RIGHT JOIN adoption a1 ON a1.animal_id = a.id AND (a1.id = ?) LEFT JOIN animal a2 ON a1.animal_id = a2.id WHERE a2.name IS NOT NULL"), statement());
        var matched = orm().selectFrom(Animal.class).innerJoin(Adoption.class).on(Animal.class).widen();
        assertEquals(2, capture(() -> matched.where(animalName, IS_NOT_NULL).getResultCount()));
        assertTrue(statement().endsWith("FROM animal a INNER JOIN adoption a1 ON a1.animal_id = a.id WHERE a.name IS NOT NULL"), statement());
    }

    @DbTable("adoption")
    public record TreatedAdoption(@PK Integer id, @FK("animal_id") Ref<Treatment> treatment) implements Entity<Integer> {}

    @DbTable("adoption")
    public record JoinedTreatedAdoption(@PK Integer id, @FK("animal_id") Ref<JoinedTreatment> treatment) implements Entity<Integer> {}

    /** A foreign key the sealed entity declares is in its own table, also where its subtypes have tables of their own. */
    @Test
    public void pathBeyondAReferenceToASealedEntityFollowsItsForeignKeys() {
        var petName = Metamodel.<TreatedAdoption, String>of(TreatedAdoption.class, "treatment.pet.name");
        var names = capture(() -> orm().selectFrom(TreatedAdoption.class, String.class, raw("\0", petName)).orderBy(petName).getResultList());
        assertEquals(List.of("Leo", "Rosy"), names);
        assertEquals("SELECT p.name FROM adoption ta INNER JOIN treatment t ON ta.animal_id = t.id INNER JOIN pet p ON t.pet_id = p.id ORDER BY p.name", statement());
        var joinedPetName = Metamodel.<JoinedTreatedAdoption, String>of(JoinedTreatedAdoption.class, "treatment.pet.name");
        var joinedNames = capture(() -> orm().selectFrom(JoinedTreatedAdoption.class, String.class, raw("\0", joinedPetName)).getResultList());
        assertEquals(List.of("Leo"), joinedNames);
        assertEquals("SELECT p.name FROM adoption jta INNER JOIN joined_treatment jt ON jta.animal_id = jt.id INNER JOIN pet p ON jt.pet_id = p.id", statement());
        var untreated = capture(() -> orm().selectFrom(JoinedTreatment.class)
                .leftJoin(JoinedTreatedAdoption.class).on(JoinedTreatment.class).widen()
                .where(joinedPetName, IS_NULL).getResultCount());
        assertEquals(orm().entity(JoinedTreatment.class).count() - 1, untreated);
    }
}
