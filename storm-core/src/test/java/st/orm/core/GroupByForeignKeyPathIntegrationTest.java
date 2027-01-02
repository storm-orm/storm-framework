package st.orm.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.Metamodel.outer;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IS_NOT_NULL;
import static st.orm.core.template.TemplateString.raw;
import static st.orm.core.template.impl.PredicateBuilderFactory.create;
import static st.orm.core.template.impl.PredicateBuilderFactory.createRef;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.Metamodel;
import st.orm.PersistenceException;
import st.orm.Ref;
import st.orm.Scrollable;
import st.orm.SqlFunction;
import st.orm.Window;
import st.orm.core.model.City;
import st.orm.core.model.Owner;
import st.orm.core.model.Owner_;
import st.orm.core.model.Pet;
import st.orm.core.model.PetType;
import st.orm.core.model.Pet_;
import st.orm.core.model.Tenant;
import st.orm.core.model.Tenant_;
import st.orm.core.model.Visit;
import st.orm.core.model.Visit_;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.QueryBuilder;
import st.orm.core.template.SqlInterceptor;
import st.orm.core.template.impl.PredicateBuilderFactory;

/**
 * A path naming the key of a table reached through a foreign key resolves to the foreign key column on the
 * referencing table, which spares a join. In GROUP BY that column is the wrong one to name whenever the referenced
 * table also contributes columns to the SELECT list: the grouping determines exactly one row, but functional
 * dependency is resolved syntactically and per table, so every dialect that enforces the rule rejects the statement.
 *
 * <p>These tests pin which column each clause names. The dialect modules cover the statements against the databases
 * that enforce the rule.</p>
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class GroupByForeignKeyPathIntegrationTest {

    @Autowired
    private DataSource dataSource;

    private record OwnerPetCount(Owner owner, int petCount) {}

    private record PetVisitCount(Pet pet, int visitCount) {}

    private String captureSql(Runnable action) {
        List<String> statements = new ArrayList<>();
        SqlInterceptor.intercept(sql -> {
            statements.add(sql.statement());
            return sql;
        }, action);
        assertFalse(statements.isEmpty(), "Expected a statement to be captured.");
        return statements.getFirst();
    }

    /**
     * The referenced table is joined because the SELECT projects its columns, so the grouping names its key.
     */
    @Test
    public void groupByKeyThroughForeignKeyNamesTheReferencedKeyWhenTheTableIsProjected() {
        var results = new ArrayList<OwnerPetCount>();
        String sql = captureSql(() -> results.addAll(ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .groupBy(Pet_.owner.id)
                .getResultList()));
        String groupBy = sql.substring(sql.toUpperCase().indexOf("GROUP BY"));
        assertFalse(groupBy.contains("owner_id"),
                "GROUP BY must not name the foreign key column when the referenced table is projected: " + sql);
        assertTrue(groupBy.matches("(?i)GROUP BY \\w+\\.id\\b.*"),
                "GROUP BY must name the referenced table's key: " + sql);
        assertFalse(results.isEmpty());
    }

    /**
     * One owner has many pets, so a grouping on the owner fixes no pet. The statement has no answer on any database:
     * the strict products refuse it and the permissive ones return an arbitrary pet, so it is refused here instead.
     */
    @Test
    public void groupingByAnOwnerWhileSelectingPetsIsRejected() {
        record OwnerPets(Pet pet, int count) {}
        var exception = assertThrows(PersistenceException.class, () -> ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, OwnerPets.class, raw("\0, COUNT(*)", Pet.class))
                .groupBy(Pet_.owner)
                .getResultList());
        String message = exception.getMessage() + String.valueOf(exception.getCause());
        assertTrue(message.contains("Grouping does not determine Pet"), message);
        assertTrue(message.contains("Pet_.id"), "The message must name the path to add: " + message);
        assertTrue(message.contains("Pet_.owner"), "The message must state what is grouped: " + message);
    }

    /**
     * The foreign key field and the key beyond it name the same relationship, so they resolve alike.
     */
    @Test
    public void groupByTheForeignKeyFieldResolvesLikeTheKeyBeyondIt() {
        var results = new ArrayList<OwnerPetCount>();
        String sql = captureSql(() -> results.addAll(ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .groupBy(Pet_.owner)
                .getResultList()));
        String groupBy = sql.substring(sql.toUpperCase().indexOf("GROUP BY"));
        assertFalse(groupBy.contains("owner_id"),
                "groupBy(Pet_.owner) must resolve like groupBy(Pet_.owner.id): " + sql);
        assertTrue(groupBy.matches("(?i)GROUP BY \\w+\\.id\\b.*"),
                "GROUP BY must name the referenced table's key: " + sql);
        assertFalse(results.isEmpty());
    }

    /**
     * The same spelling keeps naming the foreign key column when nothing selects the referenced table.
     */
    @Test
    public void groupByTheForeignKeyFieldKeepsTheForeignKeyColumnWhenTheTableIsNotSelected() {
        record OwnerIdCount(@Nullable Integer ownerId, int petCount) {}
        var results = new ArrayList<OwnerIdCount>();
        String sql = captureSql(() -> results.addAll(ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, OwnerIdCount.class, raw("\0, COUNT(*)", Pet_.owner))
                .groupBy(Pet_.owner)
                .getResultList()));
        String groupBy = sql.substring(sql.toUpperCase().indexOf("GROUP BY"));
        assertTrue(groupBy.contains("owner_id"), "GROUP BY should name the foreign key column: " + sql);
        assertFalse(results.isEmpty());
    }

    /**
     * Nothing projects the referenced table, so the foreign key column is named and no join is paid for.
     */
    @Test
    public void groupByKeyThroughForeignKeyNamesTheForeignKeyColumnWhenTheTableIsNotProjected() {
        // Pet.owner is nullable, so the projected foreign key column is too.
        record OwnerIdCount(@Nullable Integer ownerId, int petCount) {}
        var results = new ArrayList<OwnerIdCount>();
        String sql = captureSql(() -> results.addAll(ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, OwnerIdCount.class, raw("\0, COUNT(*)", Pet_.owner.id))
                .groupBy(Pet_.owner.id)
                .getResultList()));
        String groupBy = sql.substring(sql.toUpperCase().indexOf("GROUP BY"));
        assertTrue(groupBy.contains("owner_id"),
                "GROUP BY should name the foreign key column when the referenced table is not projected: " + sql);
        assertFalse(results.isEmpty());
    }

    /**
     * A reference states a to-one relationship like an entity foreign key does, so grouping by one is the same
     * identity and has to name the referenced table's key when the select list carries that table.
     *
     * <p>The key beyond a reference is rewritten onto the reference itself as the metamodel is built, so the path
     * from the query root cannot express that key; the grouping has to reach it another way.</p>
     */
    @Test
    public void groupByAReferenceFieldNamesTheReferencedKeyWhenTheTableIsSelected() {
        var results = new ArrayList<PetVisitCount>();
        String sql = captureSql(() -> results.addAll(ORMTemplate.of(dataSource)
                .selectFrom(Visit.class, PetVisitCount.class, raw("\0, COUNT(*)", Pet.class))
                .groupBy(Visit_.pet)
                .getResultList()));
        String groupBy = sql.substring(sql.toUpperCase().indexOf("GROUP BY"));
        assertFalse(groupBy.contains("pet_id"),
                "GROUP BY must name the pet's key, not the reference column, when Pet is selected: " + sql);
        assertTrue(groupBy.matches("(?i)GROUP BY \\w+\\.id\\b.*"),
                "GROUP BY must name the referenced table's key: " + sql);
        assertEquals(8, results.size());
    }

    /**
     * Nothing selects the referenced table, so the reference keeps naming its own column and stays unresolved.
     */
    @Test
    public void groupByAReferenceFieldKeepsTheReferenceColumnWhenTheTableIsNotSelected() {
        record PetIdCount(@Nullable Integer petId, int visitCount) {}
        var results = new ArrayList<PetIdCount>();
        String sql = captureSql(() -> results.addAll(ORMTemplate.of(dataSource)
                .selectFrom(Visit.class, PetIdCount.class, raw("\0, COUNT(*)", Visit_.pet))
                .groupBy(Visit_.pet)
                .getResultList()));
        String groupBy = sql.substring(sql.toUpperCase().indexOf("GROUP BY"));
        assertTrue(groupBy.contains("pet_id"), "GROUP BY should name the reference column: " + sql);
        assertFalse(results.isEmpty());
    }

    /**
     * The ordering of the groups names the column the grouping names, in both spellings of the relationship.
     */
    @Test
    public void orderByAGroupedForeignKeyNamesTheReferencedKeyWhenTheTableIsSelected() {
        for (var path : List.<Metamodel<Pet, ?>>of(Pet_.owner, Pet_.owner.id)) {
            var results = new ArrayList<OwnerPetCount>();
            String sql = captureSql(() -> results.addAll(ORMTemplate.of(dataSource)
                    .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                    .groupBy(Pet_.owner)
                    .orderByDescending(path)
                    .getResultList()));
            String orderBy = sql.substring(sql.toUpperCase().indexOf("ORDER BY"));
            assertTrue(orderBy.matches("(?i)ORDER BY \\w+\\.id DESC"),
                    "ORDER BY must name the key the grouping names: " + sql);
            var ids = results.stream().map(result -> result.owner().id()).toList();
            assertEquals(ids.stream().sorted(Comparator.reverseOrder()).toList(), ids);
        }
    }

    /**
     * The grouping determines the city of the owner, so an ordering by it keeps the column on the owner's table.
     */
    @Test
    public void orderByAForeignKeyTheGroupingDoesNotNameKeepsItsColumn() {
        String sql = captureSql(() -> ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .groupBy(Pet_.owner)
                .orderBy(Pet_.owner.address.city)
                .getResultList());
        String orderBy = sql.substring(sql.toUpperCase().indexOf("ORDER BY"));
        assertTrue(orderBy.contains("city_id"), "ORDER BY should keep naming the foreign key column: " + sql);
    }

    /**
     * Nothing selects the referenced table, so the ordering keeps the foreign key column the grouping names.
     */
    @Test
    public void orderByAGroupedForeignKeyKeepsItsColumnWhenTheTableIsNotSelected() {
        record OwnerIdCount(@Nullable Integer ownerId, int petCount) {}
        String sql = captureSql(() -> ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, OwnerIdCount.class, raw("\0, COUNT(*)", Pet_.owner))
                .groupBy(Pet_.owner)
                .orderBy(Pet_.owner)
                .getResultList());
        String orderBy = sql.substring(sql.toUpperCase().indexOf("ORDER BY"));
        assertTrue(orderBy.contains("owner_id"), "ORDER BY should name the foreign key column: " + sql);
    }

    /**
     * A function call orders by the value it computes, so the grouping does not change the column it reads.
     */
    @Test
    public void orderByAFunctionOfAGroupedValueKeepsItsColumn() {
        var lower = SqlFunction.<String>of("lower");
        String sql = captureSql(() -> ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .groupBy(Pet_.owner)
                .orderBy(lower.apply(Pet_.owner.lastName))
                .getResultList());
        String orderBy = sql.substring(sql.toUpperCase().indexOf("ORDER BY"));
        assertTrue(orderBy.matches("(?i)ORDER BY LOWER\\(\\w+\\.last_name\\)"), sql);
    }

    /**
     * A scroll orders by the grouped type and reads the cursor from it, so neither names the foreign key column.
     */
    @Test
    public void scrollByAGroupedForeignKeyNamesTheReferencedKeyWhenTheTableIsSelected() {
        record TypePetCount(PetType type, int petCount) {}
        var orm = ORMTemplate.of(dataSource);
        var windows = new ArrayList<Window<TypePetCount>>();
        String sql = captureSql(() -> windows.add(orm
                .selectFrom(Pet.class, TypePetCount.class, raw("\0, COUNT(*)", PetType.class))
                .groupBy(Pet_.type)
                .scroll(Scrollable.of(Metamodel.key(Pet_.type), 2))));
        assertFalse(sql.substring(0, sql.toUpperCase().indexOf("FROM")).contains("type_id"),
                "The cursor must read the key the grouping names: " + sql);
        assertTrue(sql.matches("(?is).*ORDER BY \\w+\\.id\\b.*"), "ORDER BY must name the grouped key: " + sql);
        var first = windows.getFirst();
        var second = orm.selectFrom(Pet.class, TypePetCount.class, raw("\0, COUNT(*)", PetType.class))
                .groupBy(Pet_.type)
                .scroll(first.next());
        var expected = orm.selectFrom(Pet.class, TypePetCount.class, raw("\0, COUNT(*)", PetType.class))
                .groupBy(Pet_.type)
                .orderBy(Pet_.type)
                .getResultList();
        assertEquals(expected.subList(0, 2), first.content());
        assertEquals(expected.subList(2, 4), second.content());
    }

    /**
     * The rows that a condition puts first have a rank, which a scroll reads with the cursor in the select list. The
     * rank is computed for a group, as the ordering is, so it names the key of the grouping there as well.
     */
    @Test
    public void scrollWithRowsPutFirstNamesTheGroupedKeyInTheCursor() {
        record TypePetCount(PetType type, int petCount) {}
        var orm = ORMTemplate.of(dataSource);
        var windows = new ArrayList<Window<TypePetCount>>();
        String sql = captureSql(() -> windows.add(orm
                .selectFrom(Pet.class, TypePetCount.class, raw("\0, COUNT(*)", PetType.class))
                .groupBy(Pet_.type)
                .orderFirst(it -> it.where(Pet_.type.id, EQUALS, 2))
                .scroll(Scrollable.of(Metamodel.key(Pet_.type), 2))));
        assertFalse(sql.contains("WHEN p.type_id"), "The rank must name the key the grouping names: " + sql);
        assertTrue(sql.substring(0, sql.toUpperCase().indexOf("FROM")).matches("(?is).*CASE WHEN \\w+\\.id = \\?.*"), sql);
        assertEquals(2, windows.getFirst().content().getFirst().type().id());
    }

    /**
     * A condition on the groups names the column the grouping names, by itself, within a compound condition and where it
     * compares with a column.
     */
    @Test
    public void havingOnAGroupedForeignKeyNamesTheReferencedKeyWhenTheTableIsSelected() {
        var owner = ORMTemplate.of(dataSource).entity(Owner.class).getById(3);
        var conditions = List.<Function<QueryBuilder<Pet, OwnerPetCount, ?>, QueryBuilder<Pet, OwnerPetCount, ?>>>of(
                query -> query.having(Pet_.owner, EQUALS, owner),
                query -> query.having(Pet_.owner.id, EQUALS, 3),
                query -> query.having(createRef(Pet_.owner, EQUALS, List.of(Ref.of(owner)))),
                query -> query.having(PredicateBuilderFactory.<Pet, Object, Integer>create(Pet_.owner.id, EQUALS, List.of(3))
                        .or(create(Pet_.owner.id, EQUALS, List.of(3)))),
                query -> query.having(Pet_.owner, EQUALS, Pet_.owner).having(Pet_.owner.id, EQUALS, 3));
        for (var condition : conditions) {
            var results = new ArrayList<OwnerPetCount>();
            String sql = captureSql(() -> results.addAll(condition.apply(ORMTemplate.of(dataSource)
                    .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                    .where(Pet_.owner, IS_NOT_NULL)
                    .groupBy(Pet_.owner)).getResultList()));
            String upper = sql.toUpperCase();
            assertTrue(sql.substring(upper.indexOf("WHERE"), upper.indexOf("GROUP BY")).contains("owner_id"),
                    "WHERE should keep naming the foreign key column: " + sql);
            assertFalse(sql.substring(upper.indexOf("HAVING")).contains("owner_id"),
                    "HAVING must name the key the grouping names: " + sql);
            assertEquals(List.of(3), results.stream().map(result -> result.owner().id()).toList());
        }
    }

    /**
     * Nothing selects the referenced table, so a condition on the groups keeps the foreign key column.
     */
    @Test
    public void havingOnAGroupedForeignKeyKeepsItsColumnWhenTheTableIsNotSelected() {
        record OwnerIdCount(@Nullable Integer ownerId, int petCount) {}
        String sql = captureSql(() -> ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, OwnerIdCount.class, raw("\0, COUNT(*)", Pet_.owner))
                .groupBy(Pet_.owner)
                .having(Pet_.owner.id, EQUALS, 3)
                .getResultList());
        assertTrue(sql.substring(sql.toUpperCase().indexOf("HAVING")).contains("owner_id"), sql);
    }

    /**
     * A distinct query can only be ordered by what it selects: the key of the owner, not the column of the pet.
     */
    @Test
    public void distinctQueryOrdersByTheKeyOfTheSelectedTable() {
        var results = new ArrayList<Owner>();
        String sql = captureSql(() -> results.addAll(ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, Owner.class)
                .where(Pet_.owner, IS_NOT_NULL)
                .distinct()
                .orderByDescending(Pet_.owner)
                .getResultList()));
        assertTrue(sql.matches("(?is).*ORDER BY \\w+\\.id DESC.*"), sql);
        var ids = results.stream().map(Owner::id).toList();
        assertEquals(ids.stream().distinct().sorted(Comparator.reverseOrder()).toList(), ids);
    }

    /**
     * The pet is selected with its foreign key column, which a distinct query is ordered by, and so is the city of a
     * selected owner.
     */
    @Test
    public void distinctQueryKeepsTheForeignKeyColumnTheSelectListNames() {
        String pets = captureSql(() -> ORMTemplate.of(dataSource)
                .selectFrom(Pet.class)
                .distinct()
                .orderBy(Pet_.owner)
                .getResultList());
        assertTrue(pets.substring(pets.toUpperCase().indexOf("ORDER BY")).contains("owner_id"), pets);
        String owners = captureSql(() -> ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, Owner.class)
                .distinct()
                .orderBy(Pet_.owner.address.city)
                .getResultList());
        assertTrue(owners.substring(owners.toUpperCase().indexOf("ORDER BY")).contains("city_id"), owners);
    }

    /**
     * The type of a pet is a reference, which the query joins to select the types. The ordering names their key.
     */
    @Test
    public void distinctQueryOrdersByTheKeyOfATableSelectedThroughAReference() {
        var results = new ArrayList<PetType>();
        String sql = captureSql(() -> results.addAll(ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, PetType.class)
                .distinct()
                .orderByDescending(Pet_.type)
                .getResultList()));
        assertTrue(sql.matches("(?is).*ORDER BY \\w+\\.id DESC.*"), sql);
        var ids = results.stream().map(PetType::id).toList();
        assertFalse(ids.isEmpty());
        assertEquals(ids.stream().distinct().sorted(Comparator.reverseOrder()).toList(), ids);
    }

    /**
     * A path in a template of HAVING or ORDER BY names the column the grouping names, as a path by itself does.
     */
    @Test
    public void templateOnAGroupedForeignKeyNamesTheReferencedKeyWhenTheTableIsSelected() {
        var results = new ArrayList<OwnerPetCount>();
        String sql = captureSql(() -> results.addAll(ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .where(Pet_.owner, IS_NOT_NULL)
                .groupBy(Pet_.owner)
                .having(raw("\0 > 3", Pet_.owner))
                .orderBy(raw("COUNT(*) DESC, \0 DESC", Pet_.owner.id))
                .getResultList()));
        String upper = sql.toUpperCase();
        assertTrue(sql.substring(upper.indexOf("WHERE"), upper.indexOf("GROUP BY")).contains("owner_id"),
                "WHERE should keep naming the foreign key column: " + sql);
        assertFalse(sql.substring(upper.indexOf("HAVING")).contains("owner_id"),
                "HAVING and ORDER BY must name the key the grouping names: " + sql);
        assertEquals(List.of(6, 10, 9, 8, 7, 5, 4), results.stream().map(result -> result.owner().id()).toList());
    }

    /**
     * Nothing selects the referenced table, so a path in a template keeps the foreign key column the grouping names.
     */
    @Test
    public void templateOnAGroupedForeignKeyKeepsItsColumnWhenTheTableIsNotSelected() {
        record OwnerIdCount(@Nullable Integer ownerId, int petCount) {}
        String sql = captureSql(() -> ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, OwnerIdCount.class, raw("\0, COUNT(*)", Pet_.owner))
                .groupBy(Pet_.owner)
                .having(raw("\0 > 3", Pet_.owner))
                .getResultList());
        assertTrue(sql.substring(sql.toUpperCase().indexOf("HAVING")).contains("owner_id"), sql);
    }

    /**
     * A distinct query is ordered by what it selects, also where a template names the path, next to a value of its own.
     */
    @Test
    public void templateOrderingOfADistinctQueryNamesTheKeyOfTheSelectedTable() {
        var results = new ArrayList<Owner>();
        String sql = captureSql(() -> results.addAll(ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, Owner.class)
                .where(Pet_.owner, IS_NOT_NULL)
                .distinct()
                .orderBy(raw("\0 DESC LIMIT \0", Pet_.owner, 3))
                .getResultList()));
        assertTrue(sql.matches("(?is).*ORDER BY \\w+\\.id DESC.*"), sql);
        assertEquals(List.of(10, 9, 8), results.stream().map(Owner::id).toList());
    }

    /**
     * A function in the ordering of the groups is applied to the column the grouping names.
     */
    @Test
    public void orderByAFunctionOfAGroupedForeignKeyNamesTheReferencedKey() {
        var abs = SqlFunction.<Integer>of("abs");
        var results = new ArrayList<OwnerPetCount>();
        String sql = captureSql(() -> results.addAll(ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .where(Pet_.owner, IS_NOT_NULL)
                .groupBy(Pet_.owner)
                .orderByDescending(abs.apply(Pet_.owner.id))
                .getResultList()));
        String orderBy = sql.substring(sql.toUpperCase().indexOf("ORDER BY"));
        assertTrue(orderBy.matches("(?i)ORDER BY ABS\\(\\w+\\.id\\) DESC"), sql);
        var ids = results.stream().map(result -> result.owner().id()).toList();
        assertEquals(ids.stream().sorted(Comparator.reverseOrder()).toList(), ids);
    }

    /**
     * A subquery in HAVING is computed for a group, so a path it names in the grouped query names the column the
     * grouping names. A subquery in WHERE is computed for a row, and keeps the foreign key column.
     */
    @Test
    public void subqueryOnAGroupedForeignKeyNamesTheReferencedKeyInHaving() {
        var orm = ORMTemplate.of(dataSource);
        var results = new ArrayList<OwnerPetCount>();
        String sql = captureSql(() -> results.addAll(orm
                .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .whereExists(orm.selectFrom(Visit.class)
                        .where(it -> it.where(Visit_.pet.owner, EQUALS, outer(Pet_.owner))))
                .groupBy(Pet_.owner)
                .havingExists(orm.selectFrom(Visit.class)
                        .where(it -> it.where(Visit_.pet.owner, EQUALS, outer(Pet_.owner))))
                .getResultList()));
        String upper = sql.toUpperCase();
        String where = sql.substring(upper.indexOf("WHERE"), upper.indexOf("GROUP BY"));
        String having = sql.substring(upper.indexOf("HAVING"));
        assertTrue(where.matches("(?is).*= p\\.owner_id.*"), "WHERE should keep naming the foreign key column: " + sql);
        assertTrue(having.matches("(?is).*= o\\.id.*"), "HAVING must name the key the grouping names: " + sql);
        assertFalse(having.contains("p.owner_id"), sql);
        assertFalse(results.isEmpty());
    }

    /**
     * A subquery inside a subquery of HAVING names the grouped query beyond the one that holds it, and is computed for
     * a group as well.
     */
    @Test
    public void subqueryWithinASubqueryOfHavingNamesTheReferencedKey() {
        var orm = ORMTemplate.of(dataSource);
        var results = new ArrayList<OwnerPetCount>();
        String sql = captureSql(() -> results.addAll(orm
                .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .groupBy(Pet_.owner)
                .havingExists(orm.selectFrom(City.class)
                        .whereExists(orm.selectFrom(Pet.class)
                                .where(it -> it.where(Pet_.owner, EQUALS, outer(Pet_.owner)))))
                .getResultList()));
        String having = sql.substring(sql.toUpperCase().indexOf("HAVING"));
        assertTrue(having.matches("(?is).*\\.owner_id = o\\.id.*"), "HAVING must name the key the grouping names: " + sql);
        assertFalse(results.isEmpty());
    }

    /**
     * The grouping names the key of the owner by a path from the owner. The foreign key of the pet holds the same value,
     * so an ordering and a condition by it name that key, as they do where the grouping is written by the foreign key.
     */
    @Test
    public void foreignKeyNamesTheKeyThatTheGroupingNamesByAPathFromTheReferencedTable() {
        var orm = ORMTemplate.of(dataSource);
        var results = new ArrayList<OwnerPetCount>();
        String sql = captureSql(() -> results.addAll(orm
                .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .widen()
                .groupBy(Owner_.id)
                .having(raw("\0 > 3", Pet_.owner))
                .orderBy(Pet_.owner)
                .getResultList()));
        String computed = sql.substring(sql.toUpperCase().indexOf("HAVING"));
        assertTrue(computed.matches("(?is)HAVING \\(?o\\.id > 3\\)?\\s+ORDER BY o\\.id"), "HAVING and ORDER BY must name the key the grouping names: " + sql);
        assertFalse(results.isEmpty());
        assertTrue(results.stream().allMatch(result -> result.owner().id() > 3));
    }

    /**
     * A joined table reaches the owner by a path of its own. The grouping and what is computed for a group can each be
     * written by either path, and name the same key.
     */
    @Test
    public void foreignKeyNamesTheKeyThatTheGroupingNamesByAPathFromAJoinedTable() {
        var orm = ORMTemplate.of(dataSource);
        String groupedByVisit = captureSql(() -> orm
                .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .innerJoin(Visit.class).on(Pet.class)
                .groupBy(Visit_.pet.owner)
                .orderBy(Pet_.owner)
                .getResultList());
        assertTrue(groupedByVisit.matches("(?is).*GROUP BY o\\.id.*ORDER BY o\\.id"), groupedByVisit);
        String groupedByPet = captureSql(() -> orm
                .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .innerJoin(Visit.class).on(Pet.class)
                .groupBy(Pet_.owner)
                .having(raw("\0 > 3", Visit_.pet.owner))
                .getResultList());
        assertTrue(groupedByPet.matches("(?is).*GROUP BY o\\.id.*HAVING \\(?o\\.id > 3\\)?"), groupedByPet);
    }

    /**
     * The subquery reads the table of the key itself. The key is one of the grouped query, so it has the alias of that
     * query, and the subquery stays tied to the group.
     */
    @Test
    public void subqueryThatHoldsTheTableOfTheGroupedKeyNamesTheKeyOfTheGroupedQuery() {
        var orm = ORMTemplate.of(dataSource);
        var results = new ArrayList<OwnerPetCount>();
        String sql = captureSql(() -> results.addAll(orm
                .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .groupBy(Pet_.owner)
                .havingExists(orm.selectFrom(Owner.class)
                        .where(raw("\0 = \0 AND \0 = 'Davis'", Owner_.id, Pet_.owner, Owner_.lastName)))
                .getResultList()));
        String having = sql.substring(sql.toUpperCase().indexOf("HAVING"));
        assertTrue(having.matches("(?is).*o1\\.id = o\\.id AND.*"), "HAVING must name the key of the grouped query: " + sql);
        assertEquals(List.of("Davis", "Davis"), results.stream().map(result -> result.owner().lastName()).toList());
    }

    /**
     * A subquery between the grouped query and the one that names its path reads the table of the key as well. The key
     * keeps the alias of the grouped query.
     */
    @Test
    public void subqueryBeyondOneThatHoldsTheTableOfTheGroupedKeyNamesTheKeyOfTheGroupedQuery() {
        var orm = ORMTemplate.of(dataSource);
        var expected = orm
                .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .groupBy(Pet_.owner)
                .havingExists(orm.selectFrom(Visit.class)
                        .where(it -> it.where(Visit_.pet.owner, EQUALS, outer(Pet_.owner))))
                .getResultList();
        var results = new ArrayList<OwnerPetCount>();
        String sql = captureSql(() -> results.addAll(orm
                .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .groupBy(Pet_.owner)
                .havingExists(orm.selectFrom(Tenant.class)
                        .whereExists(orm.selectFrom(Visit.class)
                                .where(it -> it.where(Visit_.pet.owner, EQUALS, outer(Pet_.owner)))))
                .getResultList()));
        String having = sql.substring(sql.toUpperCase().indexOf("HAVING"));
        assertTrue(having.matches("(?is).*\\.owner_id = o\\.id.*"), "HAVING must name the key of the grouped query: " + sql);
        assertEquals(expected, results);
    }

    /**
     * A joined table reaches the selected owner by a path of its own. The ordering of the distinct rows names the key
     * of the owner by that path as well.
     */
    @Test
    public void distinctQueryOrdersByTheKeyOfTheSelectedTableByAPathFromAJoinedTable() {
        var results = new ArrayList<Owner>();
        String sql = captureSql(() -> results.addAll(ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, Owner.class)
                .innerJoin(Visit.class).on(Pet.class)
                .distinct()
                .orderBy(Visit_.pet.owner)
                .getResultList()));
        assertTrue(sql.matches("(?is).*ORDER BY o\\.id"), "ORDER BY must name the key the select list names: " + sql);
        var ids = results.stream().map(Owner::id).toList();
        assertFalse(ids.isEmpty());
        assertEquals(ids.stream().sorted().distinct().toList(), ids);
    }

    /**
     * A template can ask for distinct rows itself. Its ordering names the key of the selected table, as it does where
     * the builder asks for them.
     */
    @Test
    public void distinctWrittenInTheSelectTemplateOrdersByTheKeyOfTheSelectedTable() {
        var results = new ArrayList<Owner>();
        String sql = captureSql(() -> results.addAll(ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, Owner.class, raw("DISTINCT \0", Owner.class))
                .orderBy(Pet_.owner)
                .getResultList()));
        assertTrue(sql.matches("(?is).*ORDER BY o\\.id"), "ORDER BY must name the key the select list names: " + sql);
        var ids = results.stream().map(Owner::id).toList();
        assertEquals(ids.stream().sorted().distinct().toList(), ids);
    }

    /**
     * The query reads the owner of each pet, and joins the owners once more. The select list reads the owner of the pet,
     * so the ordering and the grouping name the key of that one.
     */
    @Test
    public void keyOfASelectedTableThatIsJoinedTooIsTheOneTheSelectListReads() {
        record OwnerPetCount(Owner owner, int petCount) {}
        var orm = ORMTemplate.of(dataSource);
        var expected = orm.entity(Pet.class).select().where(Pet_.owner, IS_NOT_NULL).getResultList().stream()
                .map(pet -> pet.owner().id()).distinct().sorted().toList();
        var joined = orm.selectFrom(Pet.class, Owner.class).innerJoin(Owner.class).on(Pet.class);
        var template = orm.selectFrom(Pet.class, Owner.class, raw("DISTINCT \0", Owner.class)).innerJoin(Owner.class).on(Pet.class);
        for (var query : List.of(joined.distinct(), template)) {
            var owners = new ArrayList<Owner>();
            String sql = captureSql(() -> owners.addAll(query.orderBy(Pet_.owner).getResultList()));
            assertTrue(sql.matches("(?is)SELECT DISTINCT (\\w+)\\.id.*ORDER BY \\1\\.id"), sql);
            assertEquals(expected, owners.stream().map(Owner::id).toList());
        }
        var counts = new ArrayList<OwnerPetCount>();
        String sql = captureSql(() -> counts.addAll(orm
                .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .innerJoin(Owner.class).on(Pet.class)
                .groupBy(Pet_.owner)
                .orderBy(Pet_.owner)
                .getResultList()));
        assertTrue(sql.matches("(?is)SELECT (\\w+)\\.id.*GROUP BY \\1\\.id.*ORDER BY \\1\\.id"), sql);
        assertEquals(expected, counts.stream().map(count -> count.owner().id()).toList());
    }

    /**
     * {@code DISTINCT ON} keeps one row for each value of the columns it names, and the rows are ordered by the same
     * columns. So the ordering is not that of a distinct query, and keeps the column of the path.
     */
    @Test
    public void distinctOnOrdersByTheColumnItNames() {
        var owners = new ArrayList<Owner>();
        String sql = captureSql(() -> owners.addAll(ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, Owner.class, raw("DISTINCT ON (\0) \0", Pet_.owner, Owner.class))
                .orderBy(Pet_.owner)
                .getResultList()));
        assertTrue(sql.matches("(?is)SELECT DISTINCT ON \\(p\\.owner_id\\) .*ORDER BY p\\.owner_id"), sql);
        var ids = owners.stream().map(Owner::id).toList();
        assertFalse(ids.isEmpty());
        assertEquals(ids.stream().distinct().sorted().toList(), ids);
    }

    /**
     * The tenants are selected from the join that names them, with the foreign key column of their owner. The ordering
     * of the distinct query names that column, as the select list does.
     */
    @Test
    public void distinctQueryOfAJoinedTableKeepsTheForeignKeyColumnOfThatTable() {
        String sql = captureSql(() -> ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, Tenant.class)
                .innerJoin(Tenant.class).on(Owner.class)
                .distinct()
                .orderBy(Tenant_.owner)
                .getResultList());
        String upper = sql.toUpperCase();
        String orderBy = sql.substring(upper.indexOf("ORDER BY"));
        assertTrue(orderBy.contains("owner_id"), sql);
        assertTrue(sql.substring(0, upper.indexOf("FROM")).contains(orderBy.substring("ORDER BY ".length()).strip()),
                "The select list must hold the column of the ordering: " + sql);
    }

    /**
     * A select list can hold more than one record. The grouping names the key of each, and so do the ordering and a
     * condition on the groups.
     */
    @Test
    public void groupingByTwoSelectedTablesNamesTheKeyOfEach() {
        record OwnerTypeCount(Owner owner, PetType type, int petCount) {}
        var results = new ArrayList<OwnerTypeCount>();
        String sql = captureSql(() -> results.addAll(ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, OwnerTypeCount.class, raw("\0, \0, COUNT(*)", Owner.class, PetType.class))
                .where(Pet_.owner, IS_NOT_NULL)
                .groupBy(Pet_.owner, Pet_.type)
                .having(raw("\0 >= 0", Pet_.type))
                .orderBy(Pet_.owner, Pet_.type)
                .getResultList()));
        String grouped = sql.substring(sql.toUpperCase().indexOf("GROUP BY"));
        assertFalse(grouped.contains("owner_id") || grouped.contains("type_id"),
                "GROUP BY, HAVING and ORDER BY must name the keys of the selected tables: " + sql);
        assertFalse(results.isEmpty());
        var pairs = results.stream().map(result -> List.of(result.owner().id(), result.type().id())).toList();
        assertEquals(pairs.stream().distinct().sorted(Comparator.comparing((List<Integer> pair) -> pair.get(0))
                .thenComparing(pair -> pair.get(1))).toList(), pairs);
    }

    /**
     * The second record of a distinct select list is selected with its key as well, which the ordering names.
     */
    @Test
    public void distinctQueryOrdersByTheKeyOfEachSelectedTable() {
        record OwnerType(Owner owner, PetType type) {}
        var results = new ArrayList<OwnerType>();
        String sql = captureSql(() -> results.addAll(ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, OwnerType.class, raw("\0, \0", Owner.class, PetType.class))
                .where(Pet_.owner, IS_NOT_NULL)
                .distinct()
                .orderBy(Pet_.type, Pet_.owner)
                .getResultList()));
        String orderBy = sql.substring(sql.toUpperCase().indexOf("ORDER BY"));
        assertFalse(orderBy.contains("owner_id") || orderBy.contains("type_id"), sql);
        assertFalse(results.isEmpty());
        var pairs = results.stream().map(result -> List.of(result.type().id(), result.owner().id())).toList();
        assertEquals(pairs.stream().distinct().sorted(Comparator.comparing((List<Integer> pair) -> pair.get(0))
                .thenComparing(pair -> pair.get(1))).toList(), pairs);
    }

    /**
     * ORDER BY places no requirement on which of the two equal columns is named, so it keeps the foreign key column.
     */
    @Test
    public void orderByKeyThroughForeignKeyKeepsNamingTheForeignKeyColumn() {
        String sql = captureSql(() -> ORMTemplate.of(dataSource)
                .selectFrom(Pet.class)
                .orderBy(Pet_.owner.id)
                .getResultList());
        String orderBy = sql.substring(sql.toUpperCase().indexOf("ORDER BY"));
        assertTrue(orderBy.contains("owner_id"), "ORDER BY should keep naming the foreign key column: " + sql);
    }

    /**
     * Direction now travels with the clause rather than a separate flag, so descending ordering still renders DESC.
     */
    @Test
    public void orderByDescendingThroughForeignKeyStillRendersDesc() {
        String sql = captureSql(() -> ORMTemplate.of(dataSource)
                .selectFrom(Pet.class)
                .orderByDescending(Pet_.owner.id)
                .getResultList());
        String orderBy = sql.substring(sql.toUpperCase().indexOf("ORDER BY"));
        assertTrue(orderBy.contains("owner_id"), "ORDER BY should keep naming the foreign key column: " + sql);
        assertTrue(orderBy.toUpperCase().contains("DESC"), "Descending ordering must render DESC: " + sql);
    }

    /**
     * A reference is not joined unless a query element navigates beyond it, and grouping by the key alone does not,
     * so the foreign key column is named and the reference stays unresolved.
     */
    @Test
    public void groupByKeyThroughReferenceNamesTheForeignKeyColumn() {
        var results = new ArrayList<PetVisitCount>();
        String sql = captureSql(() -> results.addAll(ORMTemplate.of(dataSource)
                .selectFrom(Visit.class, PetVisitCount.class, raw("\0, COUNT(*)", Pet.class))
                .groupBy(Visit_.pet.id)
                .getResultList()));
        String groupBy = sql.substring(sql.toUpperCase().indexOf("GROUP BY"));
        assertTrue(groupBy.contains("pet_id") || groupBy.matches("(?i)GROUP BY \\w+\\.id\\b.*"),
                "Unexpected GROUP BY shape: " + sql);
        assertEquals(8, results.size());
    }

    /**
     * The address is an inline record of the owner, so its columns are columns of the owner.
     */
    @Test
    public void aColumnOfAnInlineRecordIsAddedToTheGroupingUnlessTheRecordIsGrouped() {
        record CityCount(@Nullable Integer cityId, long count) {}
        var query = ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, CityCount.class, raw("\0, COUNT(*)", Pet_.owner.address.city));
        String added = captureSql(() -> query.groupBy(Pet_.owner).getResultList());
        assertTrue(added.contains("GROUP BY p.owner_id, o.city_id"), added);
        String covered = captureSql(() -> query.groupBy(Pet_.owner, Pet_.owner.address).getResultList());
        assertTrue(covered.contains("GROUP BY p.owner_id, o.address, o.city_id"), covered);
    }

    /**
     * A grouping by a value says nothing about the other columns of the row, so nothing is added to it.
     */
    @Test
    public void nothingIsAddedToAGroupingByAValue() {
        record NameCount(String name, long count) {}
        String sql = captureSql(() -> ORMTemplate.of(dataSource)
                .selectFrom(Owner.class, NameCount.class, raw("\0, COUNT(*)", Owner_.lastName))
                .groupBy(Owner_.lastName)
                .orderBy(Owner_.lastName)
                .getResultList());
        assertTrue(sql.contains("GROUP BY o.last_name\n"), sql);
    }

    private record NameCount(@Nullable String name, long count) {}

    /**
     * The key of a table covers its other columns, so it is the only column added, in whatever order they are named.
     */
    @Test
    public void theKeyOfAReferencedTableCoversItsOtherColumns() {
        var orm = ORMTemplate.of(dataSource);
        String added = captureSql(() -> orm
                .selectFrom(Pet.class, NameCount.class, raw("CONCAT(\0, \0), COUNT(*)", Owner_.lastName, Owner_.id))
                .groupBy(Pet_.owner)
                .getResultList());
        assertTrue(added.contains("GROUP BY p.owner_id, o.id"), added);
        assertFalse(added.contains("o.id, o.last_name"), added);
        String named = captureSql(() -> orm
                .selectFrom(Pet.class, OwnerPetCount.class, raw("\0, COUNT(*)", Owner.class))
                .groupBy(Pet_.owner)
                .orderBy(Pet_.owner.lastName)
                .getResultList());
        assertFalse(named.substring(named.indexOf("GROUP BY"), named.indexOf("ORDER BY")).contains("last_name"), named);
    }

    /**
     * A column or a function call that the caller groups by is not added once more.
     */
    @Test
    public void whatIsGroupedAlreadyIsNotAdded() {
        var lower = SqlFunction.<String>of("LOWER").apply(Pet_.owner.lastName);
        var query = ORMTemplate.of(dataSource).selectFrom(Pet.class, NameCount.class, raw("\0, COUNT(*)", lower));
        String column = captureSql(() -> query.groupBy(Pet_.owner, Pet_.owner.lastName).getResultList());
        assertTrue(column.endsWith("GROUP BY p.owner_id, o.last_name"), column);
        String call = captureSql(() -> query.groupBy(Metamodel.of(Pet.class, "owner"), lower).getResultList());
        assertTrue(call.endsWith("GROUP BY p.owner_id, LOWER(o.last_name)"), call);
    }

    /**
     * An owner has many pets, so a column of the pet is left to the database, which refuses it.
     */
    @Test
    public void aColumnWithMoreValuesPerGroupIsNotAdded() {
        var query = ORMTemplate.of(dataSource)
                .selectFrom(Pet.class, NameCount.class, raw("\0, COUNT(*)", Pet_.name))
                .groupBy(Pet_.owner);
        var exception = assertThrows(PersistenceException.class, query::getResultList);
        assertTrue(String.valueOf(exception.getCause()).contains("must be in the GROUP BY list"), exception.toString());
    }
}
