package st.orm.spi.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static st.orm.Metamodel.outer;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IS_NOT_NULL;
import static st.orm.core.template.SqlInterceptor.observe;
import static st.orm.core.template.TemplateString.raw;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.JoinType;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.Projection;
import st.orm.Ref;
import st.orm.Scrollable;
import st.orm.SqlFunction;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.QueryBuilder;
import st.orm.tck.ContainerDataSource;
import st.orm.test.StormTest;

/**
 * PostgreSQL enforces the GROUP BY rule, so it is where naming the wrong one of two equal columns is visible.
 *
 * <p>A path to a referenced table's key normally resolves to the foreign key column on the referencing table. When
 * the SELECT also projects the referenced table, grouping by that foreign key column leaves the projected key
 * ungrouped, and PostgreSQL rejects the statement: it resolves functional dependency syntactically and per table, so
 * the equality the join establishes does not carry it. These tests run the statements rather than only inspecting
 * them, so the rule is checked by the database.</p>
 *
 * @since 1.14
 */
@Testcontainers
@StormTest(scripts = "/data.sql")
public class PostgreSQLGroupByForeignKeyPathTest {

    @SuppressWarnings("resource")
    @Container
    public static PostgreSQLContainer<?> postgresContainer = new PostgreSQLContainer<>("postgres:17")
            .withDatabaseName("test")
            .withUsername("test")
            .withPassword("test")
            .waitingFor(Wait.forListeningPort());

    public static DataSource dataSource() {
        return ContainerDataSource.of(postgresContainer.getJdbcUrl(), postgresContainer.getUsername(),
                postgresContainer.getPassword());
    }

    private DataSource dataSource;

    @BeforeEach
    void bindDataSource(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public record City(
            @PK Integer id,
            String name
    ) implements Entity<Integer> {}

    public record Owner(
            @PK Integer id,
            String firstName,
            String lastName,
            @Nullable String telephone,
            @Nullable @FK City city
    ) implements Entity<Integer> {}

    public record Pet(
            @PK Integer id,
            String name,
            @Nullable LocalDate birthDate,
            @Nullable @FK Owner owner
    ) implements Entity<Integer> {}

    /** A pet that has an owner, so that its owner is a key to scroll by. */
    @DbTable("pet")
    public record OwnedPet(
            @PK Integer id,
            @FK Owner owner
    ) implements Entity<Integer> {}

    /** A pet whose owner is a reference, which a query joins to select the owners. */
    @DbTable("pet")
    public record ReferringPet(
            @PK Integer id,
            @FK Ref<Owner> owner
    ) implements Entity<Integer> {}

    public record PetType(
            @PK Integer id,
            String name
    ) implements Entity<Integer> {}

    @DbTable("pet")
    public record PetName(
            @PK Integer id,
            String name
    ) implements Projection<Integer> {}

    /** A pet with its type next to its owner, so that a query selects two tables it refers to. */
    @DbTable("pet")
    public record TypedPet(
            @PK Integer id,
            @FK PetType type,
            @FK Owner owner
    ) implements Entity<Integer> {}

    public record Visit(
            @PK Integer id,
            @FK Pet pet
    ) implements Entity<Integer> {}

    private record PetVisitCount(Pet pet, long visitCount) {}

    private record VisitCount(Visit visit, long count) {}

    private record OwnerPetCount(Owner owner, long petCount) {}

    private record OwnerTypeCount(Owner owner, PetType type, long petCount) {}

    private record OwnerType(Owner owner, PetType type) {}

    private record OwnerIdCount(@Nullable Integer ownerId, long petCount) {}

    private static final Metamodel<Pet, Integer> OWNER_ID = Metamodel.of(Pet.class, "owner.id");
    private static final Metamodel<Pet, String> OWNER_FIRST_NAME = Metamodel.of(Pet.class, "owner.firstName");
    private static final Metamodel<Pet, String> OWNER_LAST_NAME = Metamodel.of(Pet.class, "owner.lastName");
    private static final Metamodel<Pet, String> OWNER_TELEPHONE = Metamodel.of(Pet.class, "owner.telephone");

    /**
     * The SELECT projects the owner, so the grouping has to name the owner's own key. PostgreSQL rejects the
     * statement outright when it names {@code pet.owner_id} instead, so reaching the assertions is the result.
     */
    @Test
    public void groupingByAProjectedOwnersKeyIsAcceptedByPostgreSQL() {
        var orm = ORMTemplate.of(dataSource);
        observe(sql -> {
            String groupBy = sql.statement().substring(sql.statement().toUpperCase().indexOf("GROUP BY"));
            assertFalse(groupBy.contains("owner_id"),
                    "GROUP BY must name the owner's key, not the foreign key column: " + sql.statement());
        }, () -> {
            var counts = orm.selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                    .groupBy(OWNER_ID)
                    .getResultList();
            assertFalse(counts.isEmpty());
            assertTrue(counts.stream().allMatch(count -> count.petCount() > 0));
        });
    }

    /**
     * Ordering carries no such rule, so the foreign key column stays, sparing the join.
     */
    @Test
    public void orderingByTheOwnersKeyKeepsTheForeignKeyColumn() {
        var orm = ORMTemplate.of(dataSource);
        observe(sql -> {
            String statement = sql.statement();
            if (statement.toUpperCase().contains("ORDER BY")) {
                String orderBy = statement.substring(statement.toUpperCase().indexOf("ORDER BY"));
                assertTrue(orderBy.contains("owner_id"),
                        "ORDER BY should keep naming the foreign key column: " + statement);
            }
        }, () -> assertFalse(orm.selectFrom(Pet.class).orderBy(OWNER_ID).getResultList().isEmpty()));
    }

    /**
     * Nothing projects the owner, so the foreign key column is grouped and the owner table is never joined.
     */
    @Test
    public void groupingWithoutProjectingTheOwnerKeepsTheForeignKeyColumn() {
        var orm = ORMTemplate.of(dataSource);
        observe(sql -> {
            String statement = sql.statement();
            // The SELECT projects the foreign key column, so the grouping has to name that same column.
            assertTrue(statement.substring(statement.toUpperCase().indexOf("GROUP BY")).contains("owner_id"),
                    "GROUP BY must name the column the SELECT projects: " + statement);
        }, () -> {
            var counts = orm.selectFrom(Pet.class, OwnerIdCount.class, raw("\0, COUNT(*)", OWNER_ID))
                    .groupBy(OWNER_ID)
                    .getResultList();
            assertFalse(counts.isEmpty());
        });
    }

    /**
     * The selected graph spans two tables: grouping the owner determines the city, because a foreign key is to-one,
     * but PostgreSQL resolves functional dependency per table and will not carry it across the join. The grouping
     * has to name the city's key too, and naming it is the generator's job rather than the caller's.
     */
    @Test
    public void groupingAnOwnerCoversTheCityItDetermines() {
        var orm = ORMTemplate.of(dataSource);
        observe(sql -> {
            String groupBy = sql.statement().substring(sql.statement().toUpperCase().indexOf("GROUP BY"));
            assertEquals(2, groupBy.split(",").length,
                    "The grouping must carry the keys of both selected tables: " + sql.statement());
        }, () -> {
            var counts = orm.selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                    .groupBy(OWNER_ID)
                    .getResultList();
            assertFalse(counts.isEmpty());
        });
    }

    /**
     * Grouping by every projected column of the referenced table is legal everywhere and must keep working.
     */
    @Test
    public void groupingByEveryProjectedColumnRemainsAccepted() {
        var orm = ORMTemplate.of(dataSource);
        var counts = orm.selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .groupBy(OWNER_ID, OWNER_FIRST_NAME, OWNER_LAST_NAME, OWNER_TELEPHONE)
                .getResultList();
        assertFalse(counts.isEmpty());
        assertEquals(counts.size(), counts.stream().map(count -> count.owner().id()).distinct().count());
    }

    /**
     * The ordering of the groups names the column that is grouped.
     */
    @Test
    public void orderingByAProjectedOwnerIsAcceptedByPostgreSQL() {
        var counts = ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .groupBy(OWNER_ID)
                .orderByDescending(OWNER_ID)
                .getResultList();
        var ids = counts.stream().map(count -> count.owner().id()).toList();
        assertFalse(ids.isEmpty());
        assertEquals(ids.stream().sorted(Comparator.reverseOrder()).toList(), ids);
    }

    /**
     * The scroll orders by the grouped owner and reads the cursor from it, so both name the column that is grouped.
     */
    @Test
    public void scrollingByAProjectedOwnerIsAcceptedByPostgreSQL() {
        var orm = ORMTemplate.of(dataSource);
        var owner = Metamodel.<OwnedPet, Owner>of(OwnedPet.class, "owner");
        var expected = orm.selectFrom(OwnedPet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .groupBy(owner)
                .orderBy(owner)
                .getResultList();
        var first = orm.selectFrom(OwnedPet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .groupBy(owner)
                .scroll(Scrollable.of(Metamodel.key(owner), 2));
        var second = orm.selectFrom(OwnedPet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .groupBy(owner)
                .scroll(first.next());
        assertEquals(expected.subList(0, 2), first.content());
        assertEquals(expected.subList(2, 4), second.content());
    }

    /**
     * A condition on the groups names the column that is grouped.
     */
    @Test
    public void havingOnAProjectedOwnerIsAcceptedByPostgreSQL() {
        var counts = ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .groupBy(OWNER_ID)
                .having(OWNER_ID, EQUALS, 3)
                .getResultList();
        assertEquals(List.of(3), counts.stream().map(count -> count.owner().id()).toList());
    }

    /**
     * A distinct query can only be ordered by what it selects.
     */
    @Test
    public void orderingDistinctOwnersByTheirKeyIsAcceptedByPostgreSQL() {
        var ids = ORMTemplate.of(dataSource)
                .selectFrom(OwnedPet.class, Owner.class)
                .distinct()
                .orderBy(Metamodel.of(OwnedPet.class, "owner"))
                .getResultList().stream().map(Owner::id).toList();
        assertFalse(ids.isEmpty());
        assertEquals(ids.stream().distinct().sorted().toList(), ids);
    }

    /**
     * The owners are selected through a reference, and the ordering names their key.
     */
    @Test
    public void orderingDistinctOwnersSelectedThroughAReferenceIsAcceptedByPostgreSQL() {
        var ids = ORMTemplate.of(dataSource)
                .selectFrom(ReferringPet.class, Owner.class)
                .distinct()
                .orderByDescending(Metamodel.of(ReferringPet.class, "owner"))
                .getResultList().stream().map(Owner::id).toList();
        assertFalse(ids.isEmpty());
        assertEquals(ids.stream().distinct().sorted(Comparator.reverseOrder()).toList(), ids);
    }

    /**
     * A path in a template of HAVING or ORDER BY names the column that is grouped.
     */
    @Test
    public void aTemplateOnAProjectedOwnerIsAcceptedByPostgreSQL() {
        var counts = ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .groupBy(OWNER_ID)
                .having(raw("\0 > 3", OWNER_ID))
                .orderBy(raw("COUNT(*) DESC, \0 DESC", OWNER_ID))
                .getResultList();
        assertFalse(counts.isEmpty());
        assertTrue(counts.stream().allMatch(count -> count.owner().id() > 3));
        assertEquals(counts.stream()
                .sorted(Comparator.comparing(OwnerPetCount::petCount)
                        .thenComparing(count -> count.owner().id()).reversed())
                .toList(), counts);
    }

    /**
     * A function in the ordering of the groups is applied to the column that is grouped.
     */
    @Test
    public void orderingByAFunctionOfAProjectedOwnerIsAcceptedByPostgreSQL() {
        var ids = ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .groupBy(OWNER_ID)
                .orderByDescending(SqlFunction.<Integer>of("abs").apply(OWNER_ID))
                .getResultList().stream().map(count -> count.owner().id()).toList();
        assertFalse(ids.isEmpty());
        assertEquals(ids.stream().sorted(Comparator.reverseOrder()).toList(), ids);
    }

    /**
     * A subquery in HAVING names the owner of the group by the column that is grouped.
     */
    @Test
    public void aSubqueryInHavingOnAProjectedOwnerIsAcceptedByPostgreSQL() {
        var orm = ORMTemplate.of(dataSource);
        var all = orm.selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .groupBy(OWNER_ID)
                .getResultList();
        var counts = orm.selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .groupBy(OWNER_ID)
                .havingExists(orm.selectFrom(Pet.class).where(it -> it.where(OWNER_ID, EQUALS, outer(OWNER_ID))))
                .getResultList();
        assertFalse(counts.isEmpty());
        assertEquals(all.size(), counts.size());
    }

    /**
     * The visits reach the selected owners by a path of their own, and the ordering of the distinct rows by that path
     * names the key that is selected.
     */
    @Test
    public void orderingDistinctOwnersByAPathFromAJoinedTableIsAcceptedByPostgreSQL() {
        var ids = ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, Owner.class)
                .innerJoin(Visit.class).on(Pet.class)
                .distinct()
                .orderBy(Metamodel.of(Visit.class, "pet.owner"))
                .getResultList().stream().map(Owner::id).toList();
        assertFalse(ids.isEmpty());
        assertEquals(ids.stream().distinct().sorted().toList(), ids);
    }

    /**
     * The visits refer to the pet, and the query reads another entity of that table. The path through the visit reads
     * the row that the join matched, so the owner it leads to is the one that is selected.
     */
    @Test
    public void orderingDistinctOwnersThroughAnotherEntityOfTheTableIsAcceptedByPostgreSQL() {
        var ids = ORMTemplate.of(dataSource)
                .selectFrom(OwnedPet.class, Owner.class)
                .innerJoin(Visit.class).on(OwnedPet.class)
                .distinct()
                .orderBy(Metamodel.of(Visit.class, "pet.owner"))
                .getResultList().stream().map(Owner::id).toList();
        assertFalse(ids.isEmpty());
        assertEquals(ids.stream().distinct().sorted().toList(), ids);
    }

    /**
     * The select template asks for the distinct rows itself, and its ordering names the key that is selected.
     */
    @Test
    public void orderingDistinctOwnersOfATemplateIsAcceptedByPostgreSQL() {
        var ids = ORMTemplate.of(dataSource)
                .selectFrom(OwnedPet.class, Owner.class, raw("DISTINCT \0", Owner.class))
                .orderBy(Metamodel.of(OwnedPet.class, "owner"))
                .getResultList().stream().map(Owner::id).toList();
        assertFalse(ids.isEmpty());
        assertEquals(ids.stream().distinct().sorted().toList(), ids);
    }

    /**
     * PostgreSQL has an ordering start with the columns that {@code DISTINCT ON} names, so it keeps the column of the
     * path, in a template of the builder and in one of the whole query.
     */
    @Test
    public void orderingByTheColumnOfDistinctOnIsAcceptedByPostgreSQL() {
        var orm = ORMTemplate.of(dataSource);
        var owner = Metamodel.<OwnedPet, Owner>of(OwnedPet.class, "owner");
        var template = orm.selectFrom(OwnedPet.class, Owner.class, raw("DISTINCT ON (\0) \0", owner, Owner.class))
                .orderBy(owner).getResultList();
        var query = orm.query(raw("SELECT DISTINCT ON (\0) \0 FROM \0 ORDER BY \0", owner, Owner.class, OwnedPet.class, owner))
                .getResultList(Owner.class);
        var ids = template.stream().map(Owner::id).toList();
        assertFalse(ids.isEmpty());
        assertEquals(ids.stream().distinct().sorted().toList(), ids);
        assertEquals(template, query);
    }

    /**
     * PostgreSQL has the condition of a join name only tables that come before it. The condition reads the pet of the
     * query and the owner beyond it, and is refused before it is sent where the query does not reach the owner.
     */
    @Test
    public void conditionOfAJoinNamesTablesThatComeBeforeIt() {
        var orm = ORMTemplate.of(dataSource);
        var name = Metamodel.<Visit, String>of(Visit.class, "pet.name");
        var lastName = Metamodel.<Visit, String>of(Visit.class, "pet.owner.lastName");
        for (var type : List.of(JoinType.inner(), JoinType.left(), JoinType.right())) {
            for (var pet : List.of(Pet.class, PetName.class)) {
                var joined = orm.selectFrom(pet).join(type, Visit.class, "").on(pet, it -> it.where(name, IS_NOT_NULL)).widen();
                assertFalse(joined.getResultList().isEmpty());
                assertFalse(joined.where(name, IS_NOT_NULL).getResultList().isEmpty());
            }
            var owners = orm.selectFrom(Pet.class).join(type, Visit.class, "").on(Pet.class, it -> it.where(lastName, IS_NOT_NULL)).widen();
            assertFalse(owners.getResultList().isEmpty());
            assertFalse(owners.where(lastName, IS_NOT_NULL).getResultList().isEmpty());
            var refused = orm.selectFrom(PetName.class).join(type, Visit.class, "").on(PetName.class, it -> it.where(lastName, IS_NOT_NULL)).widen();
            observe(sql -> fail("The statement is sent: " + sql.statement()), () -> {
                for (var query : List.of(refused, refused.where(lastName, IS_NOT_NULL))) {
                    var exception = assertThrows(PersistenceException.class, query::getResultList);
                    assertTrue(exception.getMessage().contains("The condition of the join of Visit names a column of Owner at 'pet.owner'"), exception.getMessage());
                }
            });
        }
    }

    /**
     * The query joins the owners next to the owner of each pet. The select list reads the owner of the pet, whose key
     * the ordering of the distinct rows and the grouping name.
     */
    @Test
    public void keyOfAnOwnerThatIsJoinedTooIsAcceptedByPostgreSQL() {
        var orm = ORMTemplate.of(dataSource);
        var owner = Metamodel.<OwnedPet, Owner>of(OwnedPet.class, "owner");
        var owners = orm.selectFrom(OwnedPet.class, Owner.class)
                .innerJoin(Owner.class).on(OwnedPet.class)
                .distinct().orderBy(owner).getResultList().stream().map(Owner::id).toList();
        assertFalse(owners.isEmpty());
        assertEquals(owners.stream().distinct().sorted().toList(), owners);
        var counts = orm.selectFrom(OwnedPet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .innerJoin(Owner.class).on(OwnedPet.class)
                .groupBy(owner).orderBy(owner).getResultList();
        assertEquals(owners, counts.stream().map(count -> count.owner().id()).toList());
    }

    /**
     * The rank of the rows that a condition puts first is read with the cursor, and names the column that is grouped.
     */
    @Test
    public void scrollingWithRowsPutFirstIsAcceptedByPostgreSQL() {
        var owner = Metamodel.<OwnedPet, Owner>of(OwnedPet.class, "owner");
        var ownerId = Metamodel.<OwnedPet, Integer>of(OwnedPet.class, "owner.id");
        var first = ORMTemplate.of(dataSource)
                .selectFrom(OwnedPet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .groupBy(owner)
                .orderFirst(it -> it.where(ownerId, EQUALS, 3))
                .scroll(Scrollable.of(Metamodel.key(owner), 2));
        assertEquals(List.of(3, 1), first.content().stream().map(count -> count.owner().id()).toList());
    }

    /**
     * The subquery in HAVING reads the owners itself. The key it is tied to is the one of the grouped query, which
     * leaves one owner for each group.
     */
    @Test
    public void aSubqueryOfOwnersInHavingIsTiedToTheOwnerOfTheGroup() {
        var ownerKey = Metamodel.<Owner, Integer>of(Owner.class, "id");
        var lastName = Metamodel.<Owner, String>of(Owner.class, "lastName");
        var orm = ORMTemplate.of(dataSource);
        var counts = orm.selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .groupBy(OWNER_ID)
                .havingExists(orm.selectFrom(Owner.class)
                        .where(raw("\0 = \0 AND \0 = 'Davis'", ownerKey, OWNER_ID, lastName)))
                .getResultList();
        assertFalse(counts.isEmpty());
        assertTrue(counts.stream().allMatch(count -> count.owner().lastName().equals("Davis")), counts.toString());
    }

    /**
     * The grouping names the key of the owner by a path from the owner. The ordering and the condition name the
     * foreign key of the pet, which holds the same value, and get the column that is grouped.
     */
    @Test
    public void aForeignKeyOfAnOwnerGroupedByItsOwnKeyIsAcceptedByPostgreSQL() {
        var ownerKey = Metamodel.<Owner, Integer>of(Owner.class, "id");
        var counts = ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .widen()
                .groupBy(ownerKey)
                .having(raw("\0 > 3", OWNER_ID))
                .orderByDescending(OWNER_ID)
                .getResultList();
        var ids = counts.stream().map(count -> count.owner().id()).toList();
        assertFalse(ids.isEmpty());
        assertTrue(ids.stream().allMatch(id -> id > 3), ids.toString());
        assertEquals(ids.stream().sorted(Comparator.reverseOrder()).toList(), ids);
    }

    /**
     * The select list holds two records, and the grouping, the condition on the groups and the ordering name the key of
     * each.
     */
    @Test
    public void groupingByTwoProjectedTablesIsAcceptedByPostgreSQL() {
        var owner = Metamodel.<TypedPet, Owner>of(TypedPet.class, "owner");
        var type = Metamodel.<TypedPet, PetType>of(TypedPet.class, "type");
        var counts = ORMTemplate.of(dataSource)
                .selectFrom(TypedPet.class, OwnerTypeCount.class, raw("\0, \0, COUNT(*)", Owner.class, PetType.class))
                .groupBy(owner, type)
                .having(raw("\0 >= 0", type))
                .orderBy(owner, type)
                .getResultList();
        assertFalse(counts.isEmpty());
        var pairs = counts.stream().map(count -> List.of(count.owner().id(), count.type().id())).toList();
        assertEquals(pairs.stream().distinct().sorted(Comparator.comparing((List<Integer> pair) -> pair.get(0))
                .thenComparing(pair -> pair.get(1))).toList(), pairs);
    }

    /**
     * The ordering of distinct rows names the key of each record of the select list.
     */
    @Test
    public void orderingDistinctRowsOfTwoTablesIsAcceptedByPostgreSQL() {
        var owner = Metamodel.<TypedPet, Owner>of(TypedPet.class, "owner");
        var type = Metamodel.<TypedPet, PetType>of(TypedPet.class, "type");
        var rows = ORMTemplate.of(dataSource)
                .selectFrom(TypedPet.class, OwnerType.class, raw("\0, \0", Owner.class, PetType.class))
                .distinct()
                .orderBy(type, owner)
                .getResultList();
        assertFalse(rows.isEmpty());
        var pairs = rows.stream().map(row -> List.of(row.type().id(), row.owner().id())).toList();
        assertEquals(pairs.stream().distinct().sorted(Comparator.comparing((List<Integer> pair) -> pair.get(0))
                .thenComparing(pair -> pair.get(1))).toList(), pairs);
    }

    /**
     * PostgreSQL wants the key of each table of the select list, whichever path comes first and whichever table it
     * starts from.
     */
    @Test
    public void groupingInAnyOrderIsAcceptedByPostgreSQL() {
        var owner = Metamodel.<TypedPet, Owner>of(TypedPet.class, "owner");
        var type = Metamodel.<TypedPet, PetType>of(TypedPet.class, "type");
        var ownerId = Metamodel.<Owner, Integer>of(Owner.class, "id");
        var typeId = Metamodel.<PetType, Integer>of(PetType.class, "id");
        var query = ORMTemplate.of(dataSource)
                .selectFrom(TypedPet.class, OwnerTypeCount.class, raw("\0, \0, COUNT(*)", Owner.class, PetType.class))
                .widen();
        var counts = Set.copyOf(query.groupBy(owner, type).getResultList());
        assertFalse(counts.isEmpty());
        assertEquals(counts, Set.copyOf(query.groupBy(type, owner).getResultList()));
        assertEquals(counts, Set.copyOf(query.groupBy(typeId, ownerId).getResultList()));
    }

    /**
     * A visit has one pet, and a pet has one owner, so the key of a joined visit determines both.
     */
    @Test
    public void groupingByAJoinedTableIsAcceptedByPostgreSQL() {
        var visitId = Metamodel.<Visit, Integer>of(Visit.class, "id");
        var visitedPet = Metamodel.<Visit, Pet>of(Visit.class, "pet");
        var orm = ORMTemplate.of(dataSource);
        long visits = orm.entity(Visit.class).count();
        var pets = orm.selectFrom(Pet.class, PetVisitCount.class, raw("\0, COUNT(*)", Pet.class))
                .innerJoin(Visit.class).on(Pet.class);
        assertEquals(visits, pets.groupBy(visitId).getResultList().size());
        assertEquals(visits, pets.groupBy(visitedPet).getResultList().stream().mapToLong(PetVisitCount::visitCount).sum());
        var visited = orm.selectFrom(Pet.class, VisitCount.class, raw("\0, COUNT(*)", Visit.class))
                .leftJoin(Visit.class).on(Pet.class);
        assertEquals(visits, visited.groupBy(visitId).getResultList().size());
        var owners = orm.selectFrom(Owner.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .innerJoin(Pet.class).on(Owner.class)
                .innerJoin(Visit.class).on(Pet.class);
        assertEquals(visits, owners.groupBy(visitId).getResultList().size());
    }

    /**
     * For a join on a condition of its own, the grouping stays as it is written, and PostgreSQL decides.
     */
    @Test
    public void groupingByATableJoinedOnAConditionIsDecidedByPostgreSQL() {
        var visitId = Metamodel.<Visit, Integer>of(Visit.class, "id");
        var owners = ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .innerJoin(Visit.class).on(raw("\0.pet_id = \0.id", Visit.class, Pet.class));
        assertFalse(owners.groupBy(visitId, Metamodel.<Pet, Owner>of(Pet.class, "owner")).getResultList().isEmpty());
        // The refusal ends the transaction, so it comes last.
        var exception = assertThrows(PersistenceException.class, () -> owners.groupBy(visitId).getResultList());
        assertTrue(String.valueOf(exception.getCause()).contains("must appear in the GROUP BY clause"), exception.toString());
    }

    /** A projection that maps the table of the owner. */
    @DbTable("owner")
    public record OwnerSummary(@PK Integer id, String firstName) implements Projection<Integer> {}

    private record OwnerSummaryCount(OwnerSummary owner, long petCount) {}

    /**
     * A foreign key refers to an entity, and matches a projection that maps the same table.
     */
    @Test
    public void groupingWithAProjectionOfTheReferencedTableIsAcceptedByPostgreSQL() {
        var petId = Metamodel.<Pet, Integer>of(Pet.class, "id");
        var owner = Metamodel.<Pet, Owner>of(Pet.class, "owner");
        var orm = ORMTemplate.of(dataSource);
        var joined = orm.selectFrom(Pet.class, OwnerSummaryCount.class, raw("\0, COUNT(*)", OwnerSummary.class))
                .innerJoin(OwnerSummary.class).on(Pet.class)
                .widen();
        var own = orm.selectFrom(OwnerSummary.class, OwnerSummaryCount.class, raw("\0, COUNT(*)", OwnerSummary.class))
                .innerJoin(Pet.class).on(OwnerSummary.class)
                .widen();
        for (var query : List.of(joined, own)) {
            var byPet = query.groupBy(petId).getResultList();
            var byOwner = query.groupBy(owner).getResultList();
            assertFalse(byOwner.isEmpty());
            assertEquals(byPet.size(), byOwner.stream().mapToLong(OwnerSummaryCount::petCount).sum());
        }
    }

    private static final Metamodel<Pet, Owner> OWNER = Metamodel.of(Pet.class, "owner");

    private record OwnerRefCount(@Nullable Ref<Owner> owner, long petCount) {}

    private record NameCount(@Nullable String name, long count) {}

    /** Runs the query and returns the columns that its statement groups by. */
    private static String groupingOf(QueryBuilder<?, ?, ?> query) {
        var groupings = new ArrayList<String>();
        observe(sql -> groupings.add(sql.statement().replaceAll("(?s).*GROUP BY ([^\n]+).*", "$1")),
                () -> assertFalse(query.getResultList().isEmpty()));
        return groupings.getFirst();
    }

    /**
     * A group of pets has one owner, and so one last name. Owners with the same last name stay apart.
     */
    @Test
    public void aColumnOfTheOwnerOfAGroupIsAcceptedByPostgreSQL() {
        var query = ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, NameCount.class, raw("\0, COUNT(*)", OWNER_LAST_NAME))
                .groupBy(OWNER);
        assertEquals("p.owner_id, o.last_name", groupingOf(query));
        var names = query.getResultList().stream().map(NameCount::name).toList();
        assertEquals(2, names.stream().filter("Davis"::equals).count());
        assertEquals(names.size(), query.getResultCount());
        assertEquals(names.size(), query.page(0, 2).totalCount());
    }

    /**
     * The order, a condition on the groups and a scroll name a column of the owner that is not selected.
     */
    @Test
    public void orderingGroupsByAColumnOfTheOwnerIsAcceptedByPostgreSQL() {
        var query = ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, OwnerRefCount.class, raw("\0, COUNT(*)", OWNER))
                .where(OWNER, IS_NOT_NULL)
                .groupBy(OWNER);
        assertEquals("p.owner_id", groupingOf(query));
        assertEquals("p.owner_id, o.last_name", groupingOf(query.orderBy(OWNER_LAST_NAME)));
        assertEquals("p.owner_id, o.last_name", groupingOf(query.having(OWNER_LAST_NAME, EQUALS, "Davis")));
        assertEquals(2, query.having(OWNER_LAST_NAME, EQUALS, "Davis").getResultCount());
    }

    /**
     * A scroll sorts the groups by a column of the owner, and reads it from each row for the next window.
     */
    @Test
    public void scrollingGroupsByAColumnOfTheOwnerIsAcceptedByPostgreSQL() {
        var owner = Metamodel.<OwnedPet, Owner>of(OwnedPet.class, "owner");
        var lastName = Metamodel.<OwnedPet, String>of(OwnedPet.class, "owner.lastName");
        var query = ORMTemplate.of(dataSource)
                .selectFrom(OwnedPet.class, OwnerRefCount.class, raw("\0, COUNT(*)", owner))
                .where(owner, IS_NOT_NULL)
                .groupBy(owner);
        var scrolled = new ArrayList<OwnerRefCount>();
        var window = query.scroll(Scrollable.of(Metamodel.key(owner), 3).sortBy(lastName));
        scrolled.addAll(window.content());
        while (window.hasNext()) {
            window = query.scroll(window.next());
            scrolled.addAll(window.content());
        }
        assertTrue(scrolled.size() > 3);
        assertEquals(query.orderBy(lastName, owner).getResultList(), scrolled);
    }

    /**
     * A function takes one value of a group, and an aggregate takes the values of its rows.
     */
    @Test
    public void onlyAColumnOutsideAnAggregateIsAddedToTheGrouping() {
        var orm = ORMTemplate.of(dataSource);
        assertEquals("p.owner_id, o.telephone", groupingOf(orm
                .selectFrom(Pet.class, NameCount.class, raw("COALESCE(\0, 'none'), COUNT(*)", OWNER_TELEPHONE)).groupBy(OWNER)));
        assertEquals("p.owner_id, o.last_name", groupingOf(orm
                .selectFrom(Pet.class, NameCount.class, raw("\0, COUNT(*)", SqlFunction.<String>of("LOWER").apply(OWNER_LAST_NAME))).groupBy(OWNER)));
        assertEquals("p.owner_id", groupingOf(orm
                .selectFrom(Pet.class, NameCount.class, raw("MAX(\0), COUNT(DISTINCT \0)", OWNER_LAST_NAME, OWNER_FIRST_NAME)).groupBy(OWNER)));
    }

    /**
     * The grouping leads on to the city of the owner, whatever table the path starts from.
     */
    @Test
    public void aColumnBehindTheOwnerOfAGroupIsAcceptedByPostgreSQL() {
        var orm = ORMTemplate.of(dataSource);
        var petId = Metamodel.<Pet, Integer>of(Pet.class, "id");
        for (var cityName : List.of(Metamodel.of(Pet.class, "owner.city.name"), Metamodel.of(City.class, "name"))) {
            var cities = orm.selectFrom(Pet.class, NameCount.class, raw("\0, COUNT(*)", cityName));
            assertEquals("p.owner_id, c.name", groupingOf(cities.groupBy(OWNER)));
            assertEquals("p.id, c.name", groupingOf(cities.groupBy(petId)));
        }
    }

    /**
     * The key of a table covers its other columns, so a statement that names the key names nothing else of the table.
     */
    @Test
    public void aColumnOfATableWhoseKeyIsGroupedIsNotAdded() {
        var orm = ORMTemplate.of(dataSource);
        var ownerId = Metamodel.<Owner, Integer>of(Owner.class, "id");
        var lastName = Metamodel.<Owner, String>of(Owner.class, "lastName");
        assertEquals("o.id", groupingOf(orm.selectFrom(Owner.class, NameCount.class, raw("\0, COUNT(*)", lastName))
                .innerJoin(Pet.class).on(Owner.class).groupBy(ownerId)));
        assertEquals("o.id, c.id", groupingOf(orm.selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .groupBy(OWNER).orderBy(OWNER_LAST_NAME)));
        // The key of the owner is another column than the foreign key that refers to it.
        assertEquals("p.owner_id, o.id", groupingOf(orm
                .selectFrom(Pet.class, NameCount.class, raw("CONCAT(\0, \0), COUNT(*)", lastName, ownerId)).groupBy(OWNER)));
    }

    /**
     * What the caller groups by is not added once more.
     */
    @Test
    public void aColumnThatIsGroupedAlreadyIsNotAdded() {
        var lower = SqlFunction.<String>of("LOWER").apply(OWNER_LAST_NAME);
        var orm = ORMTemplate.of(dataSource);
        assertEquals("p.owner_id, o.last_name", groupingOf(orm
                .selectFrom(Pet.class, NameCount.class, raw("\0, COUNT(*)", lower)).groupBy(OWNER, OWNER_LAST_NAME)));
        assertEquals("p.owner_id, LOWER(o.last_name)", groupingOf(orm
                .selectFrom(Pet.class, NameCount.class, raw("\0, COUNT(*)", lower)).groupBy(OWNER, lower)));
    }

    /**
     * A subquery names a column of the group as one of the query around it.
     */
    @Test
    public void aSubqueryOnAColumnOfTheOwnerOfAGroupIsAcceptedByPostgreSQL() {
        var orm = ORMTemplate.of(dataSource);
        var firstName = Metamodel.<Owner, String>of(Owner.class, "firstName");
        var query = orm.selectFrom(Pet.class, OwnerRefCount.class, raw("\0, COUNT(*)", OWNER))
                .where(OWNER, IS_NOT_NULL)
                .groupBy(OWNER);
        assertEquals("p.owner_id, o.first_name", groupingOf(query
                .havingExists(orm.selectFrom(Owner.class).where(it -> it.where(firstName, EQUALS, outer(OWNER_FIRST_NAME))))));
    }

    /**
     * A join leads to the owner of a group as a foreign key of the model does.
     */
    @Test
    public void aColumnOfAJoinedOwnerIsAcceptedByPostgreSQL() {
        var orm = ORMTemplate.of(dataSource);
        var lastName = Metamodel.<Owner, String>of(Owner.class, "lastName");
        assertEquals("p.owner_id, o.last_name", groupingOf(orm
                .selectFrom(Owner.class, NameCount.class, raw("\0, COUNT(*)", lastName))
                .innerJoin(Pet.class).on(Owner.class).groupBy(OWNER)));
        assertEquals("rp.owner_id, o.last_name", groupingOf(orm
                .selectFrom(ReferringPet.class, NameCount.class, raw("\0, COUNT(*)", lastName))
                .innerJoin(Owner.class).on(ReferringPet.class).groupBy(Metamodel.<ReferringPet, Ref<Owner>>of(ReferringPet.class, "owner"))));
    }

    /**
     * An owner has many pets, so a column of the pet stays as it is written, and PostgreSQL decides.
     */
    @Test
    public void aColumnWithMoreValuesPerGroupIsRefusedByPostgreSQL() {
        var query = ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, NameCount.class, raw("\0, COUNT(*)", Metamodel.of(Pet.class, "name")))
                .groupBy(OWNER);
        var exception = assertThrows(PersistenceException.class, query::getResultList);
        assertTrue(String.valueOf(exception.getCause()).contains("must appear in the GROUP BY clause"), exception.toString());
    }
}
