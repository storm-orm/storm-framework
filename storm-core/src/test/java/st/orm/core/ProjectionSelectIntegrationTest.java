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
import static java.util.stream.Collectors.toSet;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.Operator.EQUALS;
import static st.orm.core.template.SqlInterceptor.observe;
import static st.orm.core.template.TemplateString.raw;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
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
import st.orm.DbColumn;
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
import st.orm.ProjectionQuery;
import st.orm.Ref;
import st.orm.Scrollable;
import st.orm.core.model.Address;
import st.orm.core.model.City;
import st.orm.core.model.Owner;
import st.orm.core.model.Owner_;
import st.orm.core.model.Pet;
import st.orm.core.model.PetOwnerRef;
import st.orm.core.model.PetType;
import st.orm.core.model.Pet_;
import st.orm.core.model.Specialty;
import st.orm.core.model.Tenant;
import st.orm.core.model.Vet;
import st.orm.core.model.VetSpecialty;
import st.orm.core.model.VetSpecialtyPK;
import st.orm.core.model.Visit;
import st.orm.core.model.polymorphic.Adoption;
import st.orm.core.model.polymorphic.Animal;
import st.orm.core.model.polymorphic.Comment;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.QueryBuilder;

/**
 * Tests that a projection with {@link ProjectionOf} is selected wherever the query holds its source: the query's own
 * table, a table it joins by a foreign key, or one it joins explicitly.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class ProjectionSelectIntegrationTest {

    @Autowired
    private DataSource dataSource;

    private ORMTemplate orm;

    private final List<String> statements = new ArrayList<>();

    @ProjectionOf(Owner.class)
    public record OwnerName(@PK Integer id, String firstName) implements Projection<Integer> {}

    /** A projection that is not read by its key, and holds a table its source joins. */
    @ProjectionOf(Owner.class)
    public record OwnerAddress(String firstName, Address address) implements Data {}

    @ProjectionOf(Visit.class)
    public record VisitView(@PK Integer id) implements Projection<Integer> {}

    /** Holds the type as a record, which the entity refers to. */
    @ProjectionOf(Pet.class)
    public record PetView(@PK Integer id, String name, @FK PetType type, List<VisitView> visits)
            implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerView(@PK Integer id, String firstName, List<PetView> pets) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerJoined(@PK Integer id, String firstName, @Projected(through = Pet.class, joined = true) List<PetView> pets)
            implements Projection<Integer> {}

    /** Holds a projection where the entity holds the entity. */
    @ProjectionOf(Pet.class)
    public record PetWithOwner(@PK Integer id, @Nullable @FK OwnerName owner) implements Projection<Integer> {}

    @DbTable("pet")
    public record PetOfOwnerName(@PK Integer id, @Nullable @FK @DbColumn("owner_id") OwnerName owner)
            implements Entity<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerLastName(@PK Integer id, String lastName) implements Projection<Integer> {}

    /** Holds another projection of the owner than its source does. */
    @ProjectionOf(PetOfOwnerName.class)
    public record PetOfOwnerLastName(@PK Integer id, @Nullable @FK OwnerLastName owner) implements Projection<Integer> {}

    /** Holds the owner with its city, which the projection its source holds leaves out. */
    @ProjectionOf(PetOfOwnerName.class)
    public record PetOfOwner(@PK Integer id, @Nullable @FK Owner owner) implements Projection<Integer> {}

    /** Holds its owner as a record, and refers to the owner as well. */
    @DbTable("pet")
    public record PetOfOwnerTwice(@PK Integer id, @Nullable @FK("owner_id") Owner owner,
                                  @Nullable @FK("owner_id") Ref<Owner> former) implements Entity<Integer> {}

    @DbTable("pet")
    public record PetOfTwoOwners(@PK Integer id, @Nullable @FK("owner_id") Ref<Owner> first,
                                 @Nullable @FK("owner_id") Ref<Owner> second) implements Entity<Integer> {}

    @ProjectionQuery("SELECT o.id, o.first_name, o.last_name FROM owner o WHERE o.id < 4")
    public record FirstOwners(@PK Integer id, String firstName, String lastName) implements Projection<Integer> {}

    @ProjectionOf(FirstOwners.class)
    public record FirstOwnerName(@PK Integer id, String lastName) implements Projection<Integer> {}

    @ProjectionQuery("SELECT MIN(id) AS id, owner_id, COUNT(*) AS pets FROM pet GROUP BY owner_id")
    public record PetCount(@PK Integer id, @Nullable @FK Ref<Owner> owner, int pets) implements Projection<Integer> {}

    @ProjectionQuery("SELECT MIN(id) AS id, type_id, owner_id, COUNT(*) AS pets FROM pet GROUP BY type_id, owner_id")
    public record TypeCount(@PK Integer id, @FK PetType type, @Nullable @FK Ref<Owner> owner, int pets)
            implements Projection<Integer> {}

    /** Refers to a projection of its own table, in a column of which not every value is the key of a row. */
    @DbTable("pet")
    public record PetNode(@PK Integer id, String name, @Nullable @FK("type_id") Ref<PetNodeView> next)
            implements Entity<Integer> {}

    @DbTable("visit")
    public record NodeVisit(@PK Integer id, @FK("pet_id") Ref<PetNode> node) implements Entity<Integer> {}

    @ProjectionOf(NodeVisit.class)
    public record NodeVisitView(@PK Integer id) implements Projection<Integer> {}

    @ProjectionOf(PetNode.class)
    public record PetNodeView(@PK Integer id, String name, @Projected(through = NodeVisit.class, joined = true) List<NodeVisitView> visits)
            implements Projection<Integer> {}

    /** Holds a compound key, whose record is not a table of its own. */
    @ProjectionOf(VetSpecialty.class)
    public record VetSpecialtyName(@PK VetSpecialtyPK id, @FK Specialty specialty) implements Projection<VetSpecialtyPK> {}

    /** Leaves out a reference to one of several tables. */
    @ProjectionOf(Comment.class)
    public record CommentText(@PK Integer id, String text) implements Projection<Integer> {}

    /** Leaves out a reference to a sealed entity. */
    @ProjectionOf(Adoption.class)
    public record AdoptionKey(@PK Integer id) implements Projection<Integer> {}

    record OwnerCount(OwnerName owner, long count) {}

    /** No table, and not a projection of one. */
    public record PetHolder(Pet pet) implements Data {}

    /** No table either, and it holds a projection where {@link PetHolder} holds an entity. */
    public record OwnerHolder(OwnerName owner, long pets) implements Data {}

    @BeforeEach
    void setUp() {
        orm = ORMTemplate.of(dataSource);
    }

    private <R> R capture(Supplier<R> query) {
        statements.clear();
        return observe(sql -> statements.add(sql.statement().replaceAll("\\s+", " ")), query);
    }

    @Test
    void anEntityRepositorySelectsAProjectionOfItsEntity() {
        var owners = capture(() -> orm.entity(Owner.class).select(OwnerName.class).getResultList());
        assertEquals(orm.projection(OwnerName.class).findAll(), owners);
        assertEquals(List.of("SELECT o.id, o.first_name FROM owner o"), statements);
    }

    @Test
    void aTemplateSelectsAProjectionAsARepositoryDoes() {
        var expected = orm.entity(Owner.class).select(OwnerView.class).getResultList();
        assertEquals(expected, orm.selectFrom(Owner.class, OwnerView.class).getResultList());
        assertEquals(expected.stream().map(OwnerView::id).toList(),
                orm.query(raw("SELECT \0 FROM \0", OwnerName.class, Owner.class)).getResultList(OwnerName.class)
                        .stream().map(OwnerName::id).toList());
    }

    @Test
    void theQueryFiltersAndSortsByThePathsOfTheEntity() {
        var owners = capture(() -> orm.entity(Owner.class).select(OwnerView.class)
                .where(Owner_.address.city.name, EQUALS, "Madison")
                .orderBy(Owner_.address.city.name, Owner_.lastName)
                .getResultList());
        var expected = orm.entity(Owner.class).select()
                .where(Owner_.address.city.name, EQUALS, "Madison")
                .orderBy(Owner_.lastName)
                .getResultList();
        assertFalse(expected.isEmpty());
        assertEquals(expected.stream().map(Owner::id).toList(), owners.stream().map(OwnerView::id).toList());
        for (var owner : owners) {
            assertEquals(orm.projection(OwnerView.class).getById(owner.id()), owner);
        }
        // The owners, their pets and the visits of those pets.
        assertEquals(3, statements.size());
        assertTrue(statements.getFirst().startsWith("SELECT o.id, o.first_name FROM owner o LEFT JOIN city c"),
                statements.getFirst());
    }

    @Test
    void aProjectionHoldsATableItsSourceRefersTo() {
        var pets = capture(() -> orm.entity(Pet.class).select(PetView.class).orderBy(Pet_.id).getResultList());
        assertEquals(13, pets.size());
        assertEquals(orm.projection(PetView.class).select().widen().orderBy(Pet_.id).getResultList(), pets);
        assertEquals("SELECT p.id, p.name, p.type_id, pt.name FROM pet p INNER JOIN pet_type pt ON p.type_id = pt.id ORDER BY p.id",
                statements.getFirst());
    }

    @Test
    void aProjectionHoldsAProjectionWhereItsSourceHoldsTheEntity() {
        var pets = orm.entity(Pet.class).select(PetWithOwner.class).orderBy(Pet_.id).getResultList();
        assertEquals(orm.projection(PetWithOwner.class).select().widen().orderBy(Pet_.id).getResultList(), pets);
        assertEquals(12, pets.stream().filter(pet -> pet.owner() != null).count());
    }

    @Test
    void aProjectionHoldsAnotherProjectionThanItsSourceHolds() {
        var pets = orm.entity(PetOfOwnerName.class).select(PetOfOwnerLastName.class).getResultList();
        assertEquals(Set.copyOf(orm.projection(PetOfOwnerLastName.class).findAll()), Set.copyOf(pets));
        assertEquals(13, pets.size());
    }

    @Test
    void aProjectionThatHoldsATableItsSourceDoesNotReachIsRefused() {
        assertRefused(orm.entity(PetOfOwnerName.class).select(PetOfOwner.class),
                "City is not part of this query rooted at PetOfOwnerName");
        assertEquals(13, orm.projection(PetOfOwner.class).findAll().size());
    }

    @Test
    void aQuerySelectsAProjectionOfATableItJoins() {
        var owners = capture(() -> orm.entity(Pet.class).select(OwnerView.class).getResultList());
        // One row per pet that has an owner, as for the entity itself.
        assertEquals(orm.entity(Pet.class).select(Owner.class).getResultList().stream().map(Owner::id).toList(),
                owners.stream().map(OwnerView::id).toList());
        assertEquals(Set.copyOf(orm.projection(OwnerView.class).findAll()), Set.copyOf(owners));
        assertEquals("SELECT o.id, o.first_name FROM pet p INNER JOIN owner o ON p.owner_id = o.id", statements.getFirst());
        assertEquals(3, statements.size());
    }

    @Test
    void aCountAgreesWithTheRowsOfAProjection() {
        var owners = orm.entity(Owner.class);
        var pets = orm.entity(Pet.class);
        for (var query : List.of(owners.select(OwnerView.class), pets.select(OwnerView.class),
                pets.select(OwnerName.class).distinct(), pets.select(OwnerAddress.class).distinct(),
                pets.selectRef(OwnerName.class), pets.select(OwnerName.class).where(13),
                owners.select(PetView.class).innerJoin(Pet.class).on(Owner.class))) {
            var rows = query.getResultList().size();
            assertEquals(rows, query.getResultCount());
            assertEquals(rows > 0, query.exists());
        }
        capture(owners.select(OwnerView.class)::getResultCount);
        assertEquals(List.of("SELECT COUNT(*) FROM owner o"), statements);
        var query = orm.entity(Vet.class).select(OwnerName.class);
        assertThrows(PersistenceException.class, query::getResultCount);
    }

    @Test
    void aProjectionOfAJoinedTableHoldsATableItsSourceRefersTo() {
        var pets = orm.entity(Visit.class).select(PetView.class).distinct().getResultList();
        var expected = orm.entity(Visit.class).select(Pet.class).distinct().getResultList();
        assertEquals(expected.stream().map(Pet::id).sorted().toList(), pets.stream().map(PetView::id).sorted().toList());
        assertTrue(pets.stream().noneMatch(pet -> pet.visits().isEmpty()));
    }

    @Test
    void aProjectionOfAJoinedTableIsReadAtThePathOfItsSource() {
        // The tenant has a city of its own beside the one of its owner.
        var owners = orm.entity(Tenant.class).select(OwnerAddress.class).getResultList();
        var expected = orm.entity(Tenant.class).select(Owner.class).getResultList();
        assertEquals(expected.stream().map(owner -> new OwnerAddress(owner.firstName(), owner.address())).toList(), owners);
    }

    @Test
    void anExplicitJoinSuppliesTheSource() {
        var pets = orm.entity(Owner.class).select(PetView.class).innerJoin(Pet.class).on(Owner.class).getResultList();
        assertEquals(orm.entity(Pet.class).select(PetView.class).getResultList().stream()
                        .filter(pet -> pet.id() != 13).map(PetView::id).sorted().toList(),
                pets.stream().map(PetView::id).sorted().toList());
        assertEquals("cat", pets.stream().filter(pet -> pet.id() == 1).findFirst().orElseThrow().type().name());
    }

    @Test
    void anExplicitJoinSuppliesTheTableItIsJoinedTo() {
        var pets = capture(() -> orm.entity(Owner.class).select(PetWithOwner.class)
                .innerJoin(Pet.class).on(Owner.class).getResultList());
        assertEquals(12, pets.size());
        assertEquals("Betty", pets.stream().filter(pet -> pet.id() == 1).findFirst().orElseThrow().owner().firstName());
        assertEquals(List.of("SELECT p.id, p.owner_id, o.first_name FROM owner o INNER JOIN pet p ON p.owner_id = o.id"),
                statements);
    }

    @Test
    void anExplicitJoinOfAProjectionSuppliesTheProjectionItself() {
        var pets = orm.entity(Owner.class).select(PetWithOwner.class).innerJoin(PetWithOwner.class).on(Owner.class);
        var expected = orm.entity(Owner.class).select(PetWithOwner.class).innerJoin(Pet.class).on(Owner.class);
        assertEquals(Set.copyOf(expected.getResultList()), Set.copyOf(pets.getResultList()));
        assertEquals(12, pets.getResultCount());
    }

    @Test
    void aJoinWrittenInSqlLeavesTheProjectionInItsPlace() {
        var owners = orm.entity(Pet.class).select(OwnerName.class)
                .innerJoin(raw("SELECT pet_id FROM visit"), "visited").on(raw("visited.pet_id = \0", Pet_.id));
        assertEquals(14, owners.getResultList().size());
        assertEquals(14, owners.getResultCount());
    }

    @Test
    void aProjectionHoldsTheCompoundKeyOfItsSource() {
        var specialties = orm.entity(VetSpecialty.class).select(VetSpecialtyName.class).getResultList();
        assertEquals(Set.copyOf(orm.projection(VetSpecialtyName.class).findAll()), Set.copyOf(specialties));
        assertFalse(specialties.isEmpty());
    }

    @Test
    void aJoinedListIsReadInTheStatementOfTheQuery() {
        var owners = capture(() -> orm.entity(Owner.class).select(OwnerJoined.class)
                .where(Owner_.address.city.name, EQUALS, "Madison")
                .orderBy(Owner_.lastName)
                .limit(3)
                .getResultList());
        // The owners with their pets, and the visits of those pets.
        assertEquals(2, statements.size());
        assertTrue(statements.getFirst().contains("LEFT JOIN ( SELECT"), statements.getFirst());
        assertFalse(owners.isEmpty());
        for (var owner : owners) {
            assertEquals(orm.projection(OwnerJoined.class).getById(owner.id()), owner);
        }
    }

    @Test
    void aJoinedListOfAJoinedTableIsReadByAStatementOfItsOwn() {
        var owners = capture(() -> orm.entity(Pet.class).select(OwnerJoined.class).getResultList());
        assertEquals(12, owners.size());
        assertEquals(3, statements.size());
    }

    @Test
    void pagesAndWindowsTakeThePathsOfTheEntity() {
        var owners = orm.entity(Owner.class);
        var page = owners.select(OwnerView.class).page(Pageable.ofSize(4).sortBy(Owner_.lastName).sortBy(Owner_.id));
        assertEquals(10, page.totalCount());
        assertEquals(owners.page(Pageable.ofSize(4).sortBy(Owner_.lastName).sortBy(Owner_.id)).content().stream().map(Owner::id).toList(),
                page.content().stream().map(OwnerView::id).toList());
        var window = owners.select(OwnerView.class).scroll(Scrollable.of(Owner_.id, 4));
        assertEquals(List.of(1, 2, 3, 4), window.content().stream().map(OwnerView::id).toList());
        assertEquals(List.of(5, 6, 7, 8),
                owners.select(OwnerView.class).scroll(window.next()).content().stream().map(OwnerView::id).toList());
    }

    @Test
    void aQuerySelectsRefsOfAProjection() {
        assertEquals(orm.projection(OwnerName.class).findAllRef(),
                orm.entity(Owner.class).selectRef(OwnerName.class).getResultList());
        assertEquals(12, orm.entity(Pet.class).selectRef(OwnerName.class).getResultList().size());
    }

    @Test
    void aGroupingDeterminesAProjection() {
        var counts = capture(() -> orm.entity(Pet.class)
                .select(OwnerCount.class, raw("\0, COUNT(*)", OwnerName.class))
                .groupBy(Pet_.owner)
                .getResultList());
        assertEquals(10, counts.size());
        assertEquals(12, counts.stream().mapToLong(OwnerCount::count).sum());
        assertTrue(statements.getFirst().contains("GROUP BY o.id"), statements.getFirst());
    }

    @Test
    void aProjectionIsSelectedFromTheQueryOfItsSource() {
        var owners = orm.projection(FirstOwners.class).select(FirstOwnerName.class).getResultList();
        assertEquals(orm.projection(FirstOwnerName.class).findAll(), owners);
        assertEquals(3, owners.size());
    }

    @Test
    void aProjectionTheQueryHoldsIsSelectedAsItself() {
        var owners = capture(() -> orm.entity(PetOfOwnerName.class).select(OwnerName.class).getResultList());
        assertEquals(12, owners.size());
        assertEquals(1, statements.size());
    }

    @Test
    void aProjectionTheEntityRefersToIsReadFromTheRowsItRefersTo() {
        var nodes = orm.entity(PetNode.class);
        var views = orm.projection(PetNodeView.class).findAll().stream().collect(toMap(PetNodeView::id, identity()));
        var expected = nodes.findAll().stream().map(node -> views.get(node.next().id())).filter(Objects::nonNull).toList();
        assertNotEquals(nodes.count(), expected.size());
        assertTrue(expected.stream().anyMatch(view -> !view.visits().isEmpty()));
        var query = nodes.select(PetNodeView.class).orderBy(Metamodel.of(PetNode.class, "id"));
        // The rows repeat a pet that others refer to, so its visits are not joined to them.
        assertEquals(expected, capture(query::getResultList));
        assertEquals(2, statements.size(), statements::toString);
        assertEquals(expected.size(), query.getResultCount());
    }

    @Test
    void aQueryProjectionIsSelectedFromTheJoinThatNamesIt() {
        var join = raw("o.id = pc.owner_id AND pc.pets > 1");
        var owners = orm.entity(Owner.class);
        var expected = orm.projection(PetCount.class).findAll().stream()
                .filter(count -> count.owner() != null && count.pets() > 1).collect(toSet());
        assertEquals(2, expected.size());
        for (var query : List.of(owners.select(PetCount.class).innerJoin(PetCount.class).on(join),
                owners.select(PetCount.class).leftJoin(PetCount.class).on(join))) {
            assertEquals(expected, Set.copyOf(query.getResultList()));
            assertEquals(2, query.getResultCount());
        }
        assertEquals(10, owners.select().leftJoin(PetCount.class).on(join).getResultCount());
    }

    @Test
    void aQueryProjectionSelectedFromAJoinHoldsItsForeignKeys() {
        var join = raw("o.id = tc.owner_id");
        var owners = orm.entity(Owner.class);
        var expected = orm.projection(TypeCount.class).findAll().stream()
                .filter(count -> count.owner() != null).collect(toSet());
        assertFalse(expected.isEmpty());
        for (var query : List.of(owners.select(TypeCount.class).innerJoin(TypeCount.class).on(join),
                owners.select(TypeCount.class).leftJoin(TypeCount.class).on(join))) {
            assertEquals(expected, Set.copyOf(query.getResultList()));
            assertEquals(expected.size(), query.getResultCount());
        }
        var type = expected.iterator().next().type();
        var ofType = owners.select(TypeCount.class).innerJoin(TypeCount.class).on(join)
                .widen()
                .where(Metamodel.<TypeCount, String>of(TypeCount.class, "type.name"), EQUALS, type.name());
        assertEquals(expected.stream().filter(count -> count.type().equals(type)).collect(toSet()), Set.copyOf(ofType.getResultList()));
    }

    @Test
    void aSourceThatRefersToASealedTypeIsRead() {
        assertEquals(List.of("Nice post!", "Great photo!", "Love it!"),
                orm.entity(Comment.class).select(CommentText.class).getResultList().stream().map(CommentText::text).toList());
        assertEquals(orm.projection(AdoptionKey.class).findAll(),
                orm.entity(Animal.class).select(AdoptionKey.class).innerJoin(Adoption.class).on(Animal.class).getResultList());
        var animals = orm.entity(Adoption.class).select(Animal.class);
        var exception = assertThrows(PersistenceException.class, () -> capture(animals::getResultList));
        assertTrue(exception.getMessage().contains("is not part of this query rooted at Adoption"), exception.getMessage());
        assertEquals(List.of(), statements);
    }

    @Test
    void aSourceTheQueryHoldsTwiceIsAmbiguous() {
        var query = orm.entity(PetOfTwoOwners.class).select(OwnerName.class);
        var exception = assertThrows(PersistenceException.class, query::getResultList);
        assertTrue(exception.getMessage().contains("Multiple paths found for Owner"), exception.getMessage());
    }

    @Test
    void aProjectionOfATableTheQueryDoesNotHoldIsRefused() {
        assertRefused(orm.entity(Vet.class).select(OwnerName.class), "Cannot select OwnerName: it is a projection of "
                + "Owner, and Owner is not part of this query rooted at Vet. Join Owner or select a projection of Vet.");
        assertRefused(orm.entity(City.class).select(OwnerAddress.class), "Cannot select OwnerAddress: it is a "
                + "projection of Owner, and Owner is not part of this query rooted at City. Join Owner or select a "
                + "projection of City.");
        assertRefused(orm.projection(OwnerView.class).select(OwnerName.class), "Cannot select OwnerName: it is a "
                + "projection of Owner, and Owner is not part of this query rooted at OwnerView. Join Owner or select "
                + "a projection of OwnerView.");
        assertThrows(PersistenceException.class,
                () -> capture(() -> orm.query(raw("SELECT \0 FROM \0", OwnerName.class, Vet.class)).getResultList()));
        assertEquals(List.of(), statements);
    }

    @Test
    void aTableTheQueryDoesNotHoldIsRefused() {
        assertRefused(orm.entity(Vet.class).select(Owner.class), "Cannot select Owner: Owner is not part of this query "
                + "rooted at Vet. Join Owner or select a type the query holds.");
        assertRefused(orm.entity(Vet.class).selectRef(Owner.class), "Cannot select Owner: Owner is not part of this "
                + "query rooted at Vet. Join Owner or select a type the query holds.");
    }

    @Test
    void aClassThatIsNoTableIsRefusedWithTheFormThatFillsItByPosition() {
        assertRefused(orm.selectFrom(Pet.class, PetHolder.class), "Cannot select PetHolder: PetHolder is not part of "
                + "this query rooted at Pet. Join PetHolder or select a type the query holds. A projection of an entity "
                + "names that entity with @ProjectionOf. A class that is no table of the query is filled by position from a select list of its own: select(PetHolder, template) or "
                + "selectFrom(Pet, PetHolder, template).");
        assertEquals(13, orm.selectFrom(Pet.class, PetHolder.class, raw("\0", Pet.class)).getResultList().size());
    }

    /** Meant as a projection of the pets, but it names no entity, so it maps a table of its own. */
    public record PetSummary(@PK Integer id, String name) implements Projection<Integer> {}

    /** Names the table it maps, so it is not a projection of an entity of the query. */
    @DbTable("pet_type")
    public record TypeName(@PK Integer id, String name) implements Projection<Integer> {}

    @Test
    void aProjectionThatNamesNoEntityIsRefusedWithTheAnnotation() {
        assertRefused(orm.entity(Pet.class).select(PetSummary.class), "Cannot select PetSummary: PetSummary is not "
                + "part of this query rooted at Pet. Join PetSummary or select a type the query holds. A projection of "
                + "an entity names that entity with @ProjectionOf.");
    }

    @Test
    void aTypeThatNamesItsRowsIsRefusedWithoutTheAnnotation() {
        for (var type : List.<Class<? extends Data>>of(Owner.class, TypeName.class, TypeCount.class)) {
            var query = orm.entity(Vet.class).select(type);
            var exception = assertThrows(PersistenceException.class, query::getResultList);
            assertTrue(exception.getMessage().contains("is not part of this query rooted at Vet"), exception.getMessage());
            assertFalse(exception.getMessage().contains("@ProjectionOf"), exception.getMessage());
        }
    }

    @Test
    void aDataTypeHoldsAProjectionNextToAnAggregate() {
        var holders = orm.entity(Pet.class)
                .select(OwnerHolder.class, raw("\0, COUNT(*)", OwnerName.class))
                .groupBy(Pet_.owner)
                .getResultList();
        assertEquals(10, holders.size());
        assertEquals(12, holders.stream().mapToLong(OwnerHolder::pets).sum());
    }

    @Test
    void aTableOnlyAConditionReachesIsSelected() {
        // The vets hold no city. The path of the condition joins the city of the owner, which the select then reads.
        var cities = orm.entity(Vet.class).select(City.class).innerJoin(Owner.class).on(raw("1 = 1"));
        assertRefused(cities, "Cannot select City: City is not part of this query rooted at Vet. Join City or select a "
                + "type the query holds.");
        var madison = cities.where(Owner_.address.city.name, EQUALS, "Madison");
        var rows = capture(madison::getResultList);
        assertEquals(List.of("SELECT c.id, c.name FROM vet v INNER JOIN owner o ON 1 = 1 INNER JOIN city c ON o.city_id = c.id "
                + "WHERE c.name = ?"), statements);
        assertEquals(Set.of("Madison"), rows.stream().map(City::name).collect(toSet()));
        assertEquals(rows.size(), madison.getResultCount());
    }

    @Test
    void aConditionThroughAReferenceLeavesTheJoinedTableInItsPlace() {
        Metamodel<PetOwnerRef, String> lastName = Metamodel.of(PetOwnerRef.class, "owner.lastName");
        var pets = orm.entity(PetOwnerRef.class);
        // The pet refers to its owner, so the owner is read from the join, with or without a path through the reference.
        var owners = pets.select(Owner.class).innerJoin(Owner.class).on(PetOwnerRef.class);
        var addresses = pets.select(OwnerAddress.class).innerJoin(Owner.class).on(PetOwnerRef.class);
        assertEquals(12, owners.getResultList().size());
        assertEquals(12, addresses.getResultList().size());
        var davis = capture(owners.where(lastName, EQUALS, "Davis")::getResultList);
        assertEquals(List.of("SELECT o.id, o.first_name, o.last_name, o.address, o.city_id, c.name, o.telephone, o.version "
                + "FROM pet por LEFT JOIN owner o1 ON por.owner_id = o1.id INNER JOIN owner o ON por.owner_id = o.id "
                + "LEFT JOIN city c ON o.city_id = c.id WHERE o1.last_name = ?"), statements);
        assertEquals(List.of("Betty", "Harold"), davis.stream().map(Owner::firstName).sorted().toList());
        assertEquals(davis.stream().map(owner -> new OwnerAddress(owner.firstName(), owner.address())).collect(toSet()),
                Set.copyOf(capture(addresses.where(lastName, EQUALS, "Davis")::getResultList)));
        assertEquals(List.of("SELECT o.first_name, o.address, o.city_id, c.name FROM pet por LEFT JOIN owner o1 ON "
                + "por.owner_id = o1.id INNER JOIN owner o ON por.owner_id = o.id LEFT JOIN city c ON o.city_id = c.id "
                + "WHERE o1.last_name = ?"), statements);
        // The join names its table by type, which is the join itself.
        var named = raw("\0.id = \0.owner_id", Owner.class, PetOwnerRef.class);
        for (var query : List.of(owners.where(lastName, EQUALS, "Davis"), addresses.where(lastName, EQUALS, "Davis"),
                pets.select(Owner.class).innerJoin(Owner.class).on(named).where(lastName, EQUALS, "Davis"))) {
            assertEquals(2, query.getResultList().size());
            assertEquals(2, query.getResultCount());
            assertTrue(query.exists());
        }
    }

    @Test
    void aTableHeldAsARecordIsReadThereWhenAReferenceLeadsToItToo() {
        Metamodel<PetOfOwnerTwice, String> lastName = Metamodel.of(PetOfOwnerTwice.class, "former.lastName");
        var pets = orm.entity(PetOfOwnerTwice.class);
        assertEquals(12, capture(pets.select(Owner.class)::getResultList).size());
        assertTrue(statements.getFirst().endsWith("INNER JOIN owner o ON poot.owner_id = o.id LEFT JOIN city c ON o.city_id = c.id"),
                statements.getFirst());
        // The reference is joined for the condition, and the owner is read where the pet holds it, as without it.
        var davis = pets.select(Owner.class).where(lastName, EQUALS, "Davis").widen().where(Owner_.firstName, EQUALS, "Betty");
        assertEquals(List.of(1), capture(davis::getResultList).stream().map(Owner::id).toList());
        assertTrue(statements.getFirst().startsWith("SELECT o.id, o.first_name, "), statements.getFirst());
        assertTrue(statements.getFirst().endsWith("LEFT JOIN owner o1 ON poot.owner_id = o1.id WHERE o1.last_name = ? AND o.first_name = ?"),
                statements.getFirst());
        assertEquals(1, davis.getResultCount());
    }

    /** Asserts that a query, its count and its page are refused alike, before a statement is sent. */
    private void assertRefused(QueryBuilder<?, ?, ?> query, String message) {
        for (Supplier<?> read : List.<Supplier<?>>of(query::getResultList, query::getResultCount, query::exists,
                () -> query.page(Pageable.ofSize(3)), query.distinct()::getResultCount, query.limit(3)::getResultCount)) {
            var exception = assertThrows(PersistenceException.class, () -> capture(read));
            assertTrue(exception.getMessage().contains(message), exception.getMessage());
            assertEquals(List.of(), statements);
        }
    }
}
