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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.Operator.EQUALS;
import static st.orm.core.template.SqlInterceptor.observe;
import static st.orm.core.template.TemplateString.raw;

import java.util.ArrayList;
import java.util.List;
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
import st.orm.DbIgnore;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.PK;
import st.orm.Pageable;
import st.orm.Projected;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.ProjectionQuery;
import st.orm.Ref;
import st.orm.core.model.Owner;
import st.orm.core.model.Pet;
import st.orm.core.model.PetType;
import st.orm.core.template.ORMTemplate;

/**
 * Projections of a type that is no entity: one that maps a table, and one that maps a query.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class ProjectionSourceIntegrationTest {

    /** A table that no entity is needed for. */
    @DbTable("pet")
    public record PetRow(@PK Integer id, @DbColumn("name") String label, @Nullable @FK Ref<Owner> owner)
            implements Data {}

    @ProjectionOf(PetRow.class)
    public record PetLabel(String label) implements Data {}

    public record PetCountKey(int ownerId, int typeId) {}

    /** The number of pets per owner and type, which only the query knows. */
    @ProjectionQuery("""
            SELECT owner_id, type_id, COUNT(*) AS pets
            FROM pet
            WHERE owner_id IS NOT NULL
            GROUP BY owner_id, type_id""")
    public record PetCount(@PK PetCountKey id, @FK Ref<Owner> owner, @FK PetType type, int pets)
            implements Projection<PetCountKey> {}

    @ProjectionOf(PetCount.class)
    public record PetCountView(@PK PetCountKey id, int pets) implements Projection<PetCountKey> {}

    /** A view of a query that joins a table by a foreign key of the query, and leaves out its key. */
    @ProjectionOf(PetCount.class)
    public record PetsOfType(@FK PetType type, int pets) implements Data {}

    @ProjectionOf(Owner.class)
    public record OwnerView(@PK Integer id, List<PetLabel> labels, List<PetsOfType> counts)
            implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerJoined(@PK Integer id, List<PetLabel> labels, @Projected(through = PetCount.class, joined = true) List<PetsOfType> counts)
            implements Projection<Integer> {}

    /** The parents are the rows of a query, and the foreign key of their children refers to that query. */
    @ProjectionQuery("SELECT id, first_name, last_name FROM owner WHERE id <= 3")
    public record FirstOwner(@PK Integer id, String firstName, String lastName) implements Projection<Integer> {}

    @DbTable("pet")
    public record PetOfFirstOwner(@PK Integer id, String name, @Nullable @FK("owner_id") FirstOwner owner)
            implements Data {}

    @ProjectionOf(PetOfFirstOwner.class)
    public record PetName(String name) implements Data {}

    @ProjectionOf(FirstOwner.class)
    public record FirstOwnerName(@PK Integer id, String firstName) implements Projection<Integer> {}

    @ProjectionOf(FirstOwner.class)
    public record FirstOwnerView(@PK Integer id, String firstName, List<PetName> pets) implements Projection<Integer> {}

    @ProjectionOf(FirstOwner.class)
    public record FirstOwnerJoined(@PK Integer id, String firstName, @Projected(through = PetOfFirstOwner.class, joined = true) List<PetName> pets)
            implements Projection<Integer> {}

    @ProjectionOf(PetOfFirstOwner.class)
    public record PetWithOwnerName(@PK Integer id, @Nullable @FK FirstOwnerName owner) implements Data {}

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

    private List<Pet> pets(Integer owner) {
        return orm.entity(Pet.class).findAll().stream()
                .filter(pet -> pet.owner() != null && pet.owner().id().equals(owner)).toList();
    }

    private List<PetCountView> counts(Integer owner) {
        return pets(owner).stream().map(pet -> (int) pet.type().id()).distinct().sorted()
                .map(type -> new PetCountView(new PetCountKey(owner, type),
                        (int) pets(owner).stream().filter(pet -> pet.type().id().equals(type)).count()))
                .toList();
    }

    @Test
    void projectionOfADataTypeReadsItsTable() {
        var labels = capture(() -> orm.selectFrom(PetLabel.class)
                .where(ProjectionSourceIntegrationTest_.PetLabel_.label, EQUALS, "Leo").getResultList());
        assertEquals(List.of(new PetLabel("Leo")), labels);
        assertEquals(List.of("SELECT pl.name\nFROM pet pl\nWHERE pl.name = ?"), statements);
    }

    @Test
    void projectionOfAQuerySelectsFromTheQuery() {
        var repository = orm.projection(PetCountView.class);
        var id = ProjectionSourceIntegrationTest_.PetCountView_.id;
        var expected = orm.entity(Owner.class).findAll().stream().flatMap(owner -> counts(owner.id()).stream())
                .sorted((left, right) -> left.id().ownerId() != right.id().ownerId()
                        ? left.id().ownerId() - right.id().ownerId()
                        : left.id().typeId() - right.id().typeId())
                .toList();
        assertFalse(expected.isEmpty());
        assertEquals(expected, repository.select().orderBy(id).getResultList());
        assertEquals(expected.size(), repository.count());
        assertEquals(expected.getFirst(), repository.getById(expected.getFirst().id()));
        assertTrue(repository.existsById(expected.getFirst().id()));
        assertEquals(expected.subList(0, 2), repository.page(Pageable.ofSize(2).sortBy(id)).content());
        assertEquals(expected.stream().mapToInt(PetCountView::pets).sum(),
                orm.selectFrom(PetsOfType.class).getResultList().stream().mapToInt(PetsOfType::pets).sum());
    }

    @Test
    void queryOfAProjectionIsCountedAndSearchedLikeATable() {
        var owners = orm.projection(FirstOwner.class);
        assertTrue(owners.existsById(1));
        assertFalse(owners.existsById(4));
        assertEquals(1, owners.selectCount()
                .where(ProjectionSourceIntegrationTest_.FirstOwner_.firstName, EQUALS, "Betty").getSingleResult());
        assertEquals(1, owners.select()
                .where(ProjectionSourceIntegrationTest_.FirstOwner_.firstName, EQUALS, "Betty").getResultCount());
    }

    @Test
    void listHoldsTheRowsOfATableAndOfAQuery() {
        var owners = capture(() -> orm.projection(OwnerView.class).select()
                .orderBy(ProjectionSourceIntegrationTest_.OwnerView_.id).getResultList());
        assertEquals(3, statements.size(), statements::toString);
        for (var owner : owners) {
            assertEquals(pets(owner.id()).stream().map(pet -> new PetLabel(pet.name())).toList(), owner.labels());
            assertEquals(counts(owner.id()).stream()
                    .map(count -> new PetsOfType(orm.entity(PetType.class).getById(count.id().typeId()), count.pets()))
                    .toList(), owner.counts());
        }
        var joined = capture(() -> orm.projection(OwnerJoined.class).select()
                .orderBy(ProjectionSourceIntegrationTest_.OwnerJoined_.id).getResultList());
        assertEquals(2, statements.size(), statements::toString);
        assertEquals(owners, joined.stream()
                .map(owner -> new OwnerView(owner.id(), owner.labels(), owner.counts())).toList());
    }

    @Test
    void rowsOfAQueryHoldLists() {
        var owners = capture(() -> orm.projection(FirstOwnerView.class).findAll());
        assertEquals(2, statements.size(), statements::toString);
        assertEquals(List.of(1, 2, 3), owners.stream().map(FirstOwnerView::id).toList());
        for (var owner : owners) {
            assertEquals(pets(owner.id()).stream().map(pet -> new PetName(pet.name())).toList(), owner.pets());
        }
        var joined = capture(() -> orm.projection(FirstOwnerJoined.class).findAll());
        assertEquals(1, statements.size(), statements::toString);
        assertEquals(owners, joined.stream()
                .map(owner -> new FirstOwnerView(owner.id(), owner.firstName(), owner.pets())).toList());
        var page = orm.projection(FirstOwnerJoined.class)
                .page(Pageable.ofSize(2).sortBy(ProjectionSourceIntegrationTest_.FirstOwnerJoined_.id));
        assertEquals(joined.subList(0, 2), page.content());
        assertEquals(3, page.totalCount());
    }

    @Test
    void foreignKeyJoinsAProjectionOfAQuery() {
        var pets = orm.selectFrom(PetWithOwnerName.class)
                .where(ProjectionSourceIntegrationTest_.PetWithOwnerName_.owner.firstName, EQUALS, "Betty").getResultList();
        assertFalse(pets.isEmpty());
        assertEquals(pets(1).stream().map(pet -> new PetWithOwnerName(pet.id(), new FirstOwnerName(1, "Betty"))).toList(), pets);
    }

    @Test
    void queryJoinsAProjectionOfAQuery() {
        var owners = capture(() -> orm.entity(Owner.class).select()
                .innerJoin(PetCountView.class).on(raw("\0.id = \0.owner_id", Owner.class, PetCountView.class))
                .where(raw("\0.pets > \0", PetCountView.class, 1))
                .getResultList());
        assertEquals(orm.entity(Owner.class).findAll().stream()
                        .flatMap(owner -> counts(owner.id()).stream().filter(count -> count.pets() > 1)
                                .map(count -> owner.id())).toList(),
                owners.stream().map(Owner::id).sorted().toList());
        assertTrue(statements.getFirst().contains("GROUP BY owner_id, type_id"), statements::toString);
    }

    @DbIgnore
    @DbTable("absent")
    public record Absent(@PK Integer id, String name) implements Entity<Integer> {}

    @ProjectionOf(Absent.class)
    public record AbsentName(String name) implements Data {}

    /** A misspelled column of a table is reported, while a query and an ignored table have none to compare with. */
    @DbTable("pet")
    public record PetWithoutColumn(@PK Integer id, String nickname) implements Data {}

    @ProjectionOf(PetWithoutColumn.class)
    public record Nickname(String nickname) implements Data {}

    @Test
    void schemaValidationChecksTheTableOfTheSource() {
        assertEquals(List.of(), orm.validateSchema(List.of(PetLabel.class, PetCountView.class, PetsOfType.class, OwnerView.class,
                FirstOwnerView.class, PetWithOwnerName.class, AbsentName.class)));
        assertEquals(1, orm.validateSchema(List.of(Nickname.class)).size());
    }
}
