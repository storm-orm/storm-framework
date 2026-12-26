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
package st.orm.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.Operator.EQUALS;
import static st.orm.template.Predicates.where;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.Data;
import st.orm.FK;
import st.orm.PK;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.ProjectionQuery;
import st.orm.Ref;
import st.orm.template.model.City;
import st.orm.template.model.Owner;
import st.orm.template.model.Owner_;
import st.orm.template.model.Pet;
import st.orm.template.model.Pet_;
import st.orm.template.model.Visit;

/** The ways to select, order, limit and count the children that a projection holds. */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@SpringBootTest
@Sql("/data.sql")
public class ProjectionListShapesTest {

    @ProjectionOf(Visit.class)
    public record VisitItem(@PK Integer id, LocalDate visitDate) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    public record PetWithVisits(@PK Integer id, String name, List<VisitItem> visits) implements Projection<Integer> {
        List<VisitItem> newestFirst() {
            return visits.stream().sorted(Comparator.comparing(VisitItem::visitDate).reversed()).toList();
        }
    }

    /** The pets that a condition leaves in, as the source of a list. */
    @ProjectionQuery("SELECT id, name, owner_id FROM pet WHERE birth_date >= DATE '2020-01-01'")
    public record YoungPet(@PK Integer id, String name, @FK Ref<Owner> owner) implements Projection<Integer> {}

    @ProjectionOf(YoungPet.class)
    public record YoungPetName(String name) implements Data {}

    @ProjectionOf(Owner.class)
    public record OwnerWithYoungPets(@PK Integer id, String firstName, List<YoungPetName> youngPets)
            implements Projection<Integer> {}

    /** The last visit of each pet, as the element of a list. */
    @ProjectionQuery("""
            SELECT id, visit_date, pet_id
            FROM (
                SELECT id, visit_date, pet_id,
                       ROW_NUMBER() OVER (PARTITION BY pet_id ORDER BY visit_date DESC, id DESC) AS recency
                FROM visit
            ) ranked
            WHERE recency <= 1
            """)
    public record RecentVisit(@PK Integer id, LocalDate visitDate, @FK Ref<Pet> pet) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    public record PetWithRecentVisits(@PK Integer id, String name, List<RecentVisit> recentVisits)
            implements Projection<Integer> {}

    @ProjectionQuery("""
            SELECT o.id, o.first_name, COUNT(p.id) AS pet_count
            FROM owner o
            LEFT JOIN pet p ON p.owner_id = o.id
            GROUP BY o.id, o.first_name
            """)
    public record OwnerWithPetCount(@PK Integer id, String firstName, int petCount) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    public record PetName(String name) implements Data {}

    @ProjectionOf(Owner.class)
    public record OwnerWithPets(@PK Integer id, String firstName, List<PetName> pets) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerWithPetEntities(@PK Integer id, String firstName, List<Pet> pets) implements Projection<Integer> {}

    /** A pet as it is read on its own, which refers to its owner, and in the list of that owner. */
    @ProjectionOf(Pet.class)
    public record PetView(@PK Integer id, String name, @Nullable @FK Ref<OwnerView> owner) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerView(@PK Integer id, String firstName, String lastName, List<PetView> pets)
            implements Projection<Integer> {}

    private final ORMTemplate orm;

    ProjectionListShapesTest(@Autowired DataSource dataSource) {
        this.orm = ORMTemplate.of(dataSource);
    }

    @Test
    void methodOrdersACompleteList() {
        var pet = orm.projection(PetWithVisits.class).getById(7);
        assertTrue(pet.visits().size() > 1);
        assertEquals(pet.visits().reversed(), pet.newestFirst());
    }

    @Test
    void querySelectsTheRowsOfAList() {
        var pets = orm.entity(Pet.class).findAll();
        var owners = orm.projection(OwnerWithYoungPets.class).findAll();
        assertEquals(10, owners.size());
        assertTrue(owners.stream().anyMatch(owner -> owner.youngPets().isEmpty()));
        for (var owner : owners) {
            var expected = pets.stream()
                    .filter(pet -> pet.owner() != null && pet.owner().id().equals(owner.id()))
                    .filter(pet -> !pet.birthDate().isBefore(LocalDate.of(2020, 1, 1)))
                    .map(pet -> new YoungPetName(pet.name()))
                    .toList();
            assertEquals(expected, owner.youngPets());
        }
    }

    @Test
    void queryLimitsTheRowsOfAList() {
        var pet = orm.projection(PetWithRecentVisits.class).getById(7);
        var newest = orm.projection(PetWithVisits.class).getById(7).newestFirst().getFirst();
        assertEquals(List.of(new RecentVisit(newest.id(), newest.visitDate(), Ref.of(Pet.class, 7))), pet.recentVisits());
    }

    @Test
    void entityOfAListIsWrittenBack() {
        var owner = orm.projection(OwnerWithPetEntities.class).getById(6);
        assertEquals(orm.entity(Pet.class).findAll(where(Pet_.owner.id, EQUALS, 6)).stream()
                .sorted(Comparator.comparing(Pet::id)).toList(), owner.pets());
        var renamed = Pet_.builder(owner.pets().getFirst()).name("Renamed").build();
        orm.entity(Pet.class).update(renamed);
        assertEquals(renamed, orm.projection(OwnerWithPetEntities.class).getById(6).pets().getFirst());
    }

    @Test
    void viewsAreBuiltFromEachOther() {
        var pet = orm.projection(PetView.class).getById(7);
        var owner = pet.owner().fetch();
        assertEquals("Jean", owner.firstName());
        assertEquals(2, owner.pets().size());
        assertEquals(pet, owner.pets().getFirst());
    }

    @Test
    void queryCountsTheChildrenOfEveryParent() {
        var counts = orm.projection(OwnerWithPetCount.class).select()
                .orderBy(ProjectionListShapesTest_.OwnerWithPetCount_.id)
                .getResultList();
        var expected = orm.projection(OwnerWithPets.class).select()
                .orderBy(ProjectionListShapesTest_.OwnerWithPets_.id)
                .getResultList().stream()
                .map(owner -> new OwnerWithPetCount(owner.id(), owner.firstName(), owner.pets().size()))
                .toList();
        assertEquals(expected, counts);
    }

    @Test
    void queryFiltersByAForeignKeyThatTheProjectionLeavesOut() {
        var city = orm.entity(City.class).getById(2);
        var expected = orm.entity(Owner.class).findAll(where(Owner_.address.city, EQUALS, city)).stream()
                .sorted(Comparator.comparing(Owner::lastName))
                .map(Owner::firstName)
                .toList();
        assertTrue(expected.size() > 1);
        var owners = orm.projection(OwnerWithPets.class).select()
                .widen()
                .where(Owner_.address.city, EQUALS, city)
                .orderBy(Owner_.lastName)
                .getResultList();
        assertEquals(expected, owners.stream().map(OwnerWithPets::firstName).toList());
    }
}
