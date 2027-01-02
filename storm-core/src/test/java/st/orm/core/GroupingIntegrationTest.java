package st.orm.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IS_NOT_NULL;
import static st.orm.Operator.LESS_THAN;
import static st.orm.core.template.SqlInterceptor.observe;
import static st.orm.core.template.TemplateString.raw;
import static st.orm.core.template.Templates.select;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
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
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Inline;
import st.orm.JoinType;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.SelectMode;
import st.orm.SqlFunction;
import st.orm.UK;
import st.orm.core.model.City;
import st.orm.core.model.City_;
import st.orm.core.model.Owner;
import st.orm.core.model.Owner_;
import st.orm.core.model.Pet;
import st.orm.core.model.PetExtension;
import st.orm.core.model.PetExtension_;
import st.orm.core.model.PetPair;
import st.orm.core.model.PetPair_;
import st.orm.core.model.PetType;
import st.orm.core.model.PetType_;
import st.orm.core.model.Pet_;
import st.orm.core.model.Specialty_;
import st.orm.core.model.Vet;
import st.orm.core.model.VetSpecialty;
import st.orm.core.model.VetSpecialty_;
import st.orm.core.model.Vet_;
import st.orm.core.model.Visit;
import st.orm.core.model.Visit_;
import st.orm.core.model.polymorphic.JoinedAnimal;
import st.orm.core.model.polymorphic.JoinedCat_;
import st.orm.core.model.polymorphic.Treatment;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.QueryBuilder;

/**
 * A grouping states what one row stands for. Where it determines an entity of the select list, the keys that a database
 * asks for are added. Where it does not, the query is refused. Where the model does not tell, the grouping stays as it
 * is written. Neither the order of the paths nor the table they start from matters.
 *
 * <p>H2 accepts a grouping that misses a key as long as no group holds two values, so these tests look at the keys that
 * the statement names.</p>
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class GroupingIntegrationTest {

    public record CityCount(City city, long count) {}

    public record OwnerCount(Owner owner, long count) {}

    public record PetCount(Pet pet, long count) {}

    public record PetTypeCount(PetType type, long count) {}

    public record VisitCount(Visit visit, long count) {}

    public record ExtensionCount(PetExtension extension, long count) {}

    public record VetSpecialtyCount(VetSpecialty vetSpecialty, long count) {}

    public record OwnerTypeCount(Owner owner, @Nullable PetType type, long count) {}

    public record VisitOwnerCount(Visit visit, Owner owner, long count) {}

    @Autowired
    private DataSource dataSource;

    private ORMTemplate orm;
    private String statement;

    @BeforeEach
    void createTemplate() {
        orm = ORMTemplate.of(dataSource);
    }

    /** Runs a query, and returns its rows and keeps its statement. */
    private <R> List<R> run(QueryBuilder<?, R, ?> query) {
        var statements = new ArrayList<String>();
        var rows = new ArrayList<R>();
        observe(sql -> statements.add(sql.statement()), () -> rows.addAll(query.getResultList()));
        statement = statements.getFirst();
        return rows;
    }

    /** Returns the columns the last query groups by. */
    private List<String> grouped() {
        return List.of(statement.substring(statement.indexOf("GROUP BY ") + 9).strip().split(", "));
    }

    private void assertGrouping(QueryBuilder<?, ?, ?> query, String... columns) {
        assertFalse(run(query).isEmpty());
        assertEquals(List.of(columns), grouped(), statement);
    }

    private void assertRefused(Supplier<QueryBuilder<?, ?, ?>> query, String entity, String path, String grouped) {
        var exception = assertThrows(PersistenceException.class, () -> query.get().getResultList());
        String message = exception.getMessage();
        assertTrue(message.contains("Grouping does not determine %s, whose columns the select list carries. Group by %s as well, or select fewer columns. Grouped: %s."
                .formatted(entity, path, grouped)), message);
    }

    private QueryBuilder<Pet, OwnerCount, ?> owners() {
        return orm.selectFrom(Pet.class, OwnerCount.class, raw("\0, COUNT(*)", Owner.class));
    }

    private QueryBuilder<Pet, PetCount, ?> pets() {
        return orm.selectFrom(Pet.class, PetCount.class, raw("\0, COUNT(*)", Pet.class));
    }

    private QueryBuilder<Pet, OwnerTypeCount, ?> ownersAndTypes() {
        return orm.selectFrom(Pet.class, OwnerTypeCount.class, raw("\0, \0, COUNT(*)", Owner.class, PetType.class));
    }

    @Test
    void orderOfThePathsDoesNotMatter() {
        var owned = ownersAndTypes().where(Pet_.owner, IS_NOT_NULL);
        var first = Set.copyOf(run(owned.groupBy(Pet_.owner, Pet_.type)));
        assertEquals(List.of("o.id", "pt.id", "c.id"), grouped(), statement);
        var second = Set.copyOf(run(owned.groupBy(Pet_.type, Pet_.owner)));
        assertEquals(List.of("pt.id", "o.id", "c.id"), grouped(), statement);
        assertEquals(first, second);
    }

    @Test
    void tableThatAPathStartsFromDoesNotMatter() {
        var owned = ownersAndTypes().where(Pet_.owner, IS_NOT_NULL).widen();
        var rows = Set.copyOf(run(owned.groupBy(Pet_.owner, Pet_.type)));
        assertEquals(rows, Set.copyOf(run(owned.groupBy(Owner_.id, PetType_.id))));
        assertEquals(List.of("o.id", "pt.id", "c.id"), grouped(), statement);
        assertEquals(rows, Set.copyOf(run(owned.groupBy(PetType_.id, Pet_.owner.id))));
        assertEquals(List.of("pt.id", "o.id", "c.id"), grouped(), statement);
    }

    @Test
    void keyThatTheGroupingNamesIsNotAdded() {
        assertGrouping(owners().widen().groupBy(City_.id, Pet_.owner), "c.id", "o.id");
        assertGrouping(pets().widen().groupBy(Pet_.id, Owner_.id), "p.id", "o.id", "c.id");
    }

    @Test
    void entityThatTheGroupingDoesNotDetermineIsRefused() {
        assertRefused(() -> owners().widen().groupBy(Pet_.type, City_.id), "Owner", "Pet_.owner", "Pet_.type, City_.id");
        assertRefused(() -> owners().widen().groupBy(City_.id), "Owner", "Pet_.owner", "City_.id");
        assertRefused(() -> owners().widen().groupBy(Pet_.birthDate, City_.id), "Owner", "Pet_.owner", "City_.id");
        assertRefused(() -> ownersAndTypes().groupBy(Pet_.type), "Owner", "Pet_.owner", "Pet_.type");
    }

    /** The row itself states what its key states, so its grouping is completed and checked in the same way. */
    @Test
    void rowItselfGroupsAsItsKey() {
        assertGrouping(pets().groupBy(Pet_.id), "p.id", "o.id", "c.id");
        assertGrouping(pets().groupBy(Metamodel.root(Pet.class)), "p.id", "o.id", "c.id");
        assertGrouping(owners().groupBy(Metamodel.root(Pet.class)), "p.id", "o.id", "c.id");
        assertRefused(() -> pets().widen().groupBy(Metamodel.root(Owner.class)), "Pet", "Pet_.id", "Owner_.id");
    }

    /** A right join with a condition keeps the rows that the condition does not match, which have no pet. */
    @Test
    void rightJoinWithAConditionDoesNotDetermineTheTableItIsJoinedOn() {
        assertGrouping(owners().rightJoin(Visit.class).on(Pet.class).groupBy(Visit_.pet), "v.pet_id", "o.id", "c.id");
        assertRefused(() -> owners().rightJoin(Visit.class)
                .on(Pet.class, it -> it.where(Visit_.id, EQUALS, 1)).groupBy(Visit_.pet), "Owner", "Pet_.owner", "Visit_.pet");
    }

    /** A count and a test of the rows agree with the rows, also where the grouping does not determine them. */
    @Test
    void countAndExistsCountTheGroups() {
        assertRefused(() -> ownersAndTypes().groupBy(Pet_.owner), "PetType", "Pet_.type", "Pet_.owner");
        long owners = run(owners().groupBy(Pet_.owner)).size();
        assertEquals(owners, owners().groupBy(Pet_.owner).getResultCount());
        assertEquals(owners, orm.selectFrom(Pet.class, Owner.class).groupBy(Pet_.owner).getResultCount());
        assertTrue(owners().groupBy(Pet_.owner).exists());
        assertThrows(PersistenceException.class, ownersAndTypes().groupBy(Pet_.owner)::getResultCount);
        assertThrows(PersistenceException.class, ownersAndTypes().groupBy(Pet_.owner)::exists);
    }

    /** A sealed entity has the fields of its subtypes, and the tables that those refer to. */
    @Test
    void sealedEntityIsGroupedWithTheTablesOfItsSubtypes() {
        var query = orm.selectFrom(Treatment.class).groupBy(Metamodel.of(Treatment.class, "id"));
        assertEquals(orm.entity(Treatment.class).count(), run(query).size());
        // The vet is the surgeon of a surgery, which a checkup does not have.
        assertEquals(List.of("t.id", "p.id", "o.id", "c.id", "v.id"), grouped(), statement);
    }

    /** A key can be the argument of an aggregate, so the grouping does not have to determine its table. */
    @Test
    void recordInsideAnAggregateIsNotSelected() {
        record TypeOwners(PetType type, long owners) {}
        var query = orm.selectFrom(Pet.class, TypeOwners.class,
                        raw("\0, COUNT(DISTINCT \0)", PetType.class, select(Owner.class, SelectMode.PK)))
                .groupBy(Pet_.type);
        assertGrouping(query, "pt.id");
        assertTrue(statement.contains("COUNT(DISTINCT o.id)"), statement);
        assertEquals(orm.entity(PetType.class).count(), run(query).size());
    }

    @Test
    void joinedTableDeterminesTheTablesItRefersTo() {
        long visits = orm.entity(Visit.class).count();
        assertGrouping(pets().innerJoin(Visit.class).on(Pet.class).groupBy(Visit_.id), "v.id", "p.id", "o.id", "c.id");
        assertEquals(visits, run(pets().innerJoin(Visit.class).on(Pet.class).groupBy(Visit_.id)).size());
        assertGrouping(owners().innerJoin(Visit.class).on(Pet.class).groupBy(Visit_.id), "v.id", "o.id", "c.id");
        assertGrouping(owners().innerJoin(Visit.class).on(Pet.class).groupBy(Visit_.pet), "v.pet_id", "o.id", "c.id");
        assertGrouping(owners().rightJoin(Visit.class).on(Pet.class).groupBy(Visit_.id), "v.id", "o.id", "c.id");
    }

    @Test
    void foreignKeyToTheSelectedTableIsGroupedByTheKeyOfThatTable() {
        assertGrouping(pets().innerJoin(Visit.class).on(Pet.class).groupBy(Visit_.pet), "p.id", "o.id", "c.id");
        assertGrouping(owners().innerJoin(Visit.class).on(Pet.class).groupBy(Visit_.pet.owner), "o.id", "c.id");
    }

    @Test
    void joinsAreFollowedOneAfterTheOther() {
        var query = orm.selectFrom(Owner.class, OwnerCount.class, raw("\0, COUNT(*)", Owner.class))
                .innerJoin(Pet.class).on(Owner.class)
                .innerJoin(Visit.class).on(Pet.class);
        assertGrouping(query.groupBy(Visit_.id), "v.id", "o.id", "c.id");
        assertRefused(() -> query.groupBy(Visit_.pet.type), "Owner", "Owner_.id", "Visit_.pet.type");
    }

    /** The pet of the visit is the joined pet, and the owner of that pet is the owner of the query. */
    @Test
    void pathBackToAJoinedTableIsThatTable() {
        var query = orm.selectFrom(Owner.class, OwnerCount.class, raw("\0, COUNT(*)", Owner.class))
                .innerJoin(Pet.class).on(Owner.class)
                .innerJoin(Visit.class).on(Pet.class);
        assertGrouping(query.groupBy(Visit_.pet.owner), "o.id", "c.id");
        assertFalse(statement.contains("p1"), statement);
        assertGrouping(query.groupBy(Owner_.id, Visit_.pet.owner), "o.id", "o.id", "c.id");
        assertFalse(statement.contains("p1"), statement);
        assertGrouping(query.groupBy(Visit_.pet), "v.pet_id", "o.id", "c.id");
        var visits = orm.selectFrom(Owner.class, VisitOwnerCount.class, raw("\0, \0, COUNT(*)", Visit.class, Owner.class))
                .innerJoin(Pet.class).on(Owner.class)
                .innerJoin(Visit.class).on(Pet.class);
        assertRefused(() -> visits.groupBy(Visit_.pet.owner), "Visit", "Visit_.id", "Visit_.pet.owner");
    }

    /** A visit that no pet of the query matches has a pet of its own, which the owner of the query says nothing about. */
    @Test
    void pathThroughAnOuterJoinIsNotTheJoinedTable() {
        var query = orm.selectFrom(Owner.class, OwnerCount.class, raw("\0, COUNT(*)", Owner.class))
                .innerJoin(Pet.class).on(Owner.class)
                .leftJoin(Visit.class).on(Pet.class);
        assertRefused(() -> query.groupBy(Visit_.pet.owner), "Owner", "Owner_.id", "Visit_.pet.owner");
        assertGrouping(query.groupBy(Pet_.owner, Visit_.pet.owner), "o.id", "p1.owner_id", "c.id");
    }

    @Test
    void joinedTableThatTheGroupingDoesNotDetermineIsRefused() {
        var query = orm.selectFrom(Pet.class, VisitCount.class, raw("\0, COUNT(*)", Visit.class))
                .innerJoin(Visit.class).on(Pet.class);
        assertRefused(() -> query.groupBy(Pet_.id), "Visit", "Visit_.id", "Pet_.id");
    }

    @Test
    void joinedTableThatTheQueryRefersToIsDetermined() {
        var types = orm.selectFrom(Pet.class, PetTypeCount.class, raw("\0, COUNT(*)", PetType.class))
                .innerJoin(PetType.class).on(Pet.class);
        assertGrouping(types.groupBy(Pet_.type), "pt.id");
        assertGrouping(types.groupBy(Pet_.id), "p.id", "pt.id");
        assertRefused(() -> owners().innerJoin(PetType.class).on(Pet.class).groupBy(PetType_.id), "Owner", "Pet_.owner", "PetType_.id");
    }

    @Test
    void foreignKeyInAnInlineRecordIsFollowed() {
        assertGrouping(orm.selectFrom(City.class, CityCount.class, raw("\0, COUNT(*)", City.class))
                .innerJoin(Owner.class).on(City.class).groupBy(Owner_.id), "o.id", "c.id");
    }

    /** A pet without a visit has no key of a visit, so the rows of all those pets are one group. */
    @Test
    void leftJoinDoesNotDetermineTheTableItIsJoinedOn() {
        assertRefused(() -> pets().leftJoin(Visit.class).on(Pet.class).groupBy(Visit_.id), "Pet", "Pet_.id", "Visit_.id");
        assertRefused(() -> pets().leftJoin(Visit.class).on(Pet.class).groupBy(Visit_.pet), "Pet", "Pet_.id", "Visit_.pet");
        assertRefused(() -> owners().leftJoin(Visit.class).on(Pet.class).groupBy(Visit_.pet.owner), "Owner", "Pet_.owner", "Visit_.pet.owner");
        assertGrouping(pets().leftJoin(PetType.class).on(Pet.class).groupBy(Pet_.id, PetType_.id), "p.id", "pt.id", "o.id", "c.id");
    }

    /** Each row has the first record of the select list, which makes its join an inner join. */
    @Test
    void joinOfTheFirstSelectedRecordMatchesInEveryRow() {
        assertGrouping(orm.selectFrom(Pet.class, VisitCount.class, raw("\0, COUNT(*)", Visit.class))
                .leftJoin(Visit.class).on(Pet.class).groupBy(Visit_.id), "v.id", "p1.id", "o1.id", "c1.id");
        assertGrouping(orm.selectFrom(Owner.class, VisitOwnerCount.class, raw("\0, \0, COUNT(*)", Visit.class, Owner.class))
                .leftJoin(Pet.class).on(Owner.class)
                .leftJoin(Visit.class).on(Pet.class).groupBy(Visit_.id), "v.id", "p1.id", "o1.id", "c1.id", "o.id", "c.id");
    }

    /** With a condition, one pet of a type can have the joined type where another pet of that type has none. */
    @Test
    void leftJoinWithAConditionDoesNotDetermineTheJoinedTable() {
        var query = ownersAndTypes().leftJoin(PetType.class);
        assertGrouping(query.on(Pet.class).groupBy(Pet_.owner, Pet_.type), "o.id", "pt.id", "c.id");
        assertRefused(() -> ownersAndTypes().leftJoin(PetType.class)
                .on(Pet.class, it -> it.where(Pet_.name, EQUALS, "Leo")).groupBy(Pet_.owner, Pet_.type),
                "PetType", "PetType_.id", "Pet_.owner, Pet_.type");
    }

    @Test
    void joinOnAConditionOfItsOwnLeavesTheGroupingAsWritten() {
        var query = owners().innerJoin(Visit.class).on(raw("\0.pet_id = \0.id", Visit.class, Pet.class));
        assertGrouping(query.groupBy(Visit_.id), "v.id");
        assertGrouping(query.groupBy(Pet_.owner, Visit_.id), "o.id", "v.id", "c.id");
        assertRefused(() -> query.groupBy(Pet_.type), "Owner", "Pet_.owner", "Pet_.type");
        var dates = owners().innerJoin(Visit.class).on(it -> it.where(Pet_.birthDate, LESS_THAN, Visit_.visitDate));
        assertGrouping(dates.groupBy(Pet_.owner, Visit_.id), "o.id", "v.id", "c.id");
        assertRefused(() -> dates.groupBy(Pet_.type), "Owner", "Pet_.owner", "Pet_.type");
        var exception = assertThrows(PersistenceException.class, () -> run(dates.groupBy(Visit_.id)));
        assertInstanceOf(SQLException.class, exception.getCause(), "a visit has many owners here, which the database reports");
    }

    @Test
    void oneToOneRelationshipIsDeterminedFromBothSides() {
        var extensions = orm.selectFrom(PetExtension.class, ExtensionCount.class, raw("\0, COUNT(*)", PetExtension.class));
        assertGrouping(extensions.groupBy(PetExtension_.pet), "p.id", "pe.pet_id", "o.id", "c.id");
        assertGrouping(extensions.widen().groupBy(Pet_.id), "p.id", "pe.pet_id", "o.id", "c.id");
        assertRefused(() -> extensions.groupBy(PetExtension_.pet.owner), "PetExtension", "PetExtension_.pet", "PetExtension_.pet.owner");
        assertGrouping(orm.selectFrom(Pet.class, ExtensionCount.class, raw("\0, COUNT(*)", PetExtension.class))
                .innerJoin(PetExtension.class).on(Pet.class).groupBy(Pet_.id), "p.id", "pe.pet_id", "o.id", "c.id");
    }

    @Test
    void tableThatAJoinedTableRefersToIsPartOfTheQuery() {
        var query = orm.selectFrom(Vet.class, VetSpecialtyCount.class, raw("\0, COUNT(*)", VetSpecialty.class))
                .innerJoin(VetSpecialty.class).on(Vet.class);
        assertRefused(() -> query.groupBy(Specialty_.id), "VetSpecialty", "VetSpecialty_.id", "Specialty_.id");
        assertRefused(() -> query.groupBy(VetSpecialty_.specialty, Specialty_.id),
                "VetSpecialty", "VetSpecialty_.id", "VetSpecialty_.specialty, Specialty_.id");
    }

    /** The query holds the pet of the visit, and joins the pets of its owner. */
    @Test
    void joinOfATableThatTheQueryRefersToIsNotFollowed() {
        assertGrouping(orm.selectFrom(Visit.class, OwnerCount.class, raw("\0, COUNT(*)", Owner.class))
                .innerJoin(Pet.class).on(Owner.class).groupBy(Visit_.pet), "v.pet_id", "o.id", "c.id");
    }

    @Test
    void joinThatNamesItsKeyIsFollowed() {
        assertGrouping(orm.selectFrom(Owner.class, OwnerCount.class, raw("\0, COUNT(*)", Owner.class))
                .innerJoin(Pet.class).on(it -> it.where(Pet_.owner.id, EQUALS, Owner_.id)).groupBy(Pet_.id), "p.id", "o.id", "c.id");
        assertGrouping(orm.selectFrom(Pet.class, PetTypeCount.class, raw("\0, COUNT(*)", PetType.class))
                .innerJoin(PetType.class).on(it -> it.where(Pet_.type.id, EQUALS, PetType_.id)).groupBy(Pet_.id), "p.id", "pt.id");
    }

    @Test
    void semiJoinDoesNotChangeWhatTheGroupingDetermines() {
        assertGrouping(owners().semiJoin(Visit.class).on(Pet.class).groupBy(Pet_.id), "p.id", "o.id", "c.id");
        assertRefused(() -> owners().semiJoin(Visit.class).on(Pet.class).groupBy(Pet_.type), "Owner", "Pet_.owner", "Pet_.type");
    }

    @Test
    void tableThatIsJoinedTwiceLeavesTheOtherPathsAsTheyAre() {
        var query = owners().innerJoin(Visit.class).on(Pet.class).innerJoin(Visit.class).on(Pet.class);
        assertGrouping(query.groupBy(Pet_.id), "p.id", "o.id", "c.id");
        assertRefused(() -> query.groupBy(Pet_.type), "Owner", "Pet_.owner", "Pet_.type");
    }

    /** A checkup that a pet has once. */
    @DbTable("visit")
    public record Checkup(@PK Integer id, @UK @FK Pet pet) implements Entity<Integer> {}

    /** A checkup that is planned once for a pet, or for no pet yet. */
    @DbTable("visit")
    public record PlannedCheckup(@PK Integer id, @Nullable @UK @FK Pet pet) implements Entity<Integer> {}

    public record CheckupCount(Checkup checkup, long count) {}

    public record PlannedCheckupCount(PlannedCheckup checkup, long count) {}

    /** More than one row can have no value for a unique key, so the key does not determine the row. */
    @Test
    void uniqueKeyThatIsNeverNullDeterminesItsRow() {
        var checkups = orm.selectFrom(Checkup.class, CheckupCount.class, raw("\0, COUNT(*)", Checkup.class));
        assertGrouping(checkups.groupBy(Metamodel.<Checkup, Pet>of(Checkup.class, "pet")), "p.id", "c.id", "o.id", "c1.id");
        assertRefused(() -> checkups.groupBy(Metamodel.<Checkup, Owner>of(Checkup.class, "pet.owner")),
                "Checkup", "GroupingIntegrationTest_.Checkup_.id", "GroupingIntegrationTest_.Checkup_.pet.owner");
        var planned = orm.selectFrom(PlannedCheckup.class, PlannedCheckupCount.class, raw("\0, COUNT(*)", PlannedCheckup.class));
        assertRefused(() -> planned.groupBy(Metamodel.<PlannedCheckup, Pet>of(PlannedCheckup.class, "pet")),
                "PlannedCheckup", "GroupingIntegrationTest_.PlannedCheckup_.id", "GroupingIntegrationTest_.PlannedCheckup_.pet");
    }

    /** A projection that maps the table of the owner, to which the keys of the other tables refer. */
    @DbTable("owner")
    public record OwnerSummary(@PK Integer id, String firstName) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerCard(@PK Integer id, String firstName) implements Projection<Integer> {}

    public record OwnerSummaryCount(OwnerSummary owner, long count) {}

    public record OwnerCardCount(OwnerCard owner, long count) {}

    /**
     * The pets refer to the owner, and the query reads a projection that maps its table. The ordering of the distinct
     * rows by that foreign key names the key of the projection, which the select list has.
     */
    @Test
    void distinctProjectionIsOrderedByTheForeignKeyThatRefersToIt() {
        var summaries = run(orm.selectFrom(OwnerSummary.class)
                .innerJoin(Pet.class).on(OwnerSummary.class).distinct().orderBy(Pet_.owner));
        assertTrue(statement.endsWith("ORDER BY os.id"), statement);
        assertEquals(summaries.stream().map(OwnerSummary::id).sorted().distinct().toList(),
                summaries.stream().map(OwnerSummary::id).toList());
        var cards = run(orm.selectFrom(OwnerCard.class)
                .innerJoin(Pet.class).on(OwnerCard.class).distinct().orderBy(Pet_.owner));
        assertTrue(statement.endsWith("ORDER BY oc.id"), statement);
        assertEquals(summaries.size(), cards.size());
    }

    @Test
    void projectionOfTheReferencedTableIsGroupedAsTheEntityIs() {
        var summaries = orm.selectFrom(Pet.class, OwnerSummaryCount.class, raw("\0, COUNT(*)", OwnerSummary.class))
                .innerJoin(OwnerSummary.class).on(Pet.class);
        assertGrouping(summaries.groupBy(Pet_.id), "p.id", "os.id");
        assertGrouping(summaries.groupBy(Pet_.owner), "os.id");
        assertRefused(() -> summaries.groupBy(Pet_.type), "OwnerSummary", "GroupingIntegrationTest_.OwnerSummary_.id", "Pet_.type");
        var names = orm.selectFrom(Pet.class, OwnerCardCount.class, raw("\0, COUNT(*)", OwnerCard.class))
                .innerJoin(OwnerCard.class).on(Pet.class);
        assertGrouping(names.groupBy(Pet_.id), "p.id", "oc.id");
        assertGrouping(names.groupBy(Pet_.owner), "oc.id");
        assertRefused(() -> names.groupBy(Pet_.type), "OwnerCard", "GroupingIntegrationTest_.OwnerCard_.id", "Pet_.type");
    }

    @Test
    void tableThatIsJoinedOnAProjectionDeterminesIt() {
        var id = Metamodel.<OwnerSummary, Integer>of(OwnerSummary.class, "id");
        var owners = orm.selectFrom(OwnerSummary.class, OwnerSummaryCount.class, raw("\0, COUNT(*)", OwnerSummary.class));
        var derived = owners.innerJoin(Pet.class).on(OwnerSummary.class).widen();
        var named = owners.innerJoin(Pet.class).on(it -> it.where(Pet_.owner.id, EQUALS, id)).widen();
        for (var query : List.of(derived, named)) {
            assertGrouping(query.groupBy(Pet_.id), "p.id", "os.id");
            assertGrouping(query.groupBy(Pet_.owner), "os.id");
            assertRefused(() -> query.groupBy(Pet_.type), "OwnerSummary", "GroupingIntegrationTest_.OwnerSummary_.id", "Pet_.type");
        }
    }

    /** A table that the query does not hold, or holds at more than one place, has no column to group by. */
    @Test
    void tableWithoutOnePlaceInTheQueryCannotBeGrouped() {
        var absent = assertThrows(PersistenceException.class, () -> owners().widen().groupBy(Specialty_.id).getResultList());
        assertTrue(absent.getMessage().contains("Specialty is not part of this query"), absent.getMessage());
        var pairs = orm.selectFrom(Vet.class, Long.class, raw("COUNT(*)"))
                .innerJoin(PetPair.class).on(raw("\0 = \0", PetPair_.id, Vet_.id));
        var ambiguous = assertThrows(PersistenceException.class, () -> pairs.groupBy(Pet_.id).getResultList());
        assertTrue(ambiguous.getMessage().contains("Pet"), ambiguous.getMessage());
    }

    /** The fields of a subtype are those of its hierarchy, which is the table of the query. */
    @Test
    void pathFromASubtypeGroupsTheRowsOfItsHierarchy() {
        assertGrouping(orm.selectFrom(JoinedAnimal.class).widen().groupBy(JoinedCat_.id), "ja.id");
    }

    /** A function of a column says nothing about the row that holds it. */
    @Test
    void functionOfAColumnDeterminesNothing() {
        SqlFunction<String> upper = SqlFunction.of("UPPER");
        assertGrouping(owners().widen().groupBy(Pet_.owner, upper.apply(Pet_.name)), "o.id", "UPPER(p.name)", "c.id");
        assertRefused(() -> owners().widen().groupBy(upper.apply(Pet_.name), Pet_.type), "Owner", "Pet_.owner", "Pet_.type");
    }

    /** An inner join that follows a left join leaves no row without the table it is joined on. */
    @Test
    void innerJoinAfterALeftJoinLeavesNoRowWithoutAMatch() {
        var query = orm.selectFrom(Owner.class, OwnerCount.class, raw("\0, COUNT(*)", Owner.class))
                .leftJoin(Pet.class).on(Owner.class);
        assertRefused(() -> query.groupBy(Pet_.id), "Owner", "Owner_.id", "Pet_.id");
        assertGrouping(query.innerJoin(PetType.class).on(Pet.class).groupBy(Pet_.id), "p.id", "o.id", "c.id");
    }

    /** A right join has a row for each visit, and the visit leads to its pet. */
    @Test
    void rightJoinOfTheFirstSelectedRecordDeterminesTheTableItRefersTo() {
        assertGrouping(orm.selectFrom(Pet.class, VisitCount.class, raw("\0, COUNT(*)", Visit.class))
                .rightJoin(Visit.class).on(Pet.class).groupBy(Visit_.id), "v.id", "p.id", "o.id", "c.id");
    }

    /** What a join type of its own does with a row without a match is not known, so nothing is added across it. */
    @Test
    void joinTypeOfItsOwnLeavesTheGroupingAsWritten() {
        record OtherJoin(String sql) implements JoinType {}
        assertGrouping(owners().join(new OtherJoin("INNER JOIN"), Visit.class, "").on(Pet.class).groupBy(Visit_.id), "v.id");
    }

    /** The two tables hold a key to the same pet. Neither key refers to the other table. */
    @Test
    void joinOfTwoForeignKeysLeavesTheGroupingAsWritten() {
        assertGrouping(orm.selectFrom(Visit.class, OwnerCount.class, raw("\0, COUNT(*)", Owner.class))
                .innerJoin(PetExtension.class).on(it -> it.where(PetExtension_.pet.id, EQUALS, Visit_.pet.id))
                .groupBy(PetExtension_.pet), "pe.pet_id");
    }

    @Test
    void joinOfUnrelatedTablesIsRefusedInAGroupedQuery() {
        var exception = assertThrows(PersistenceException.class,
                () -> owners().innerJoin(Vet.class).on(Pet.class).groupBy(Pet_.owner).getResultList());
        assertTrue(exception.getMessage().contains("Failed to join Vet with Pet"), exception.getMessage());
    }

    /** The joins that lead on from a table that is joined on a condition of its own are not related to the pets. */
    @Test
    void joinsBeyondAConditionOfItsOwnLeaveTheGroupingAsWritten() {
        assertGrouping(owners().innerJoin(Vet.class).on(raw("\0 = \0", Vet_.id, Pet_.id))
                .innerJoin(VetSpecialty.class).on(Vet.class).groupBy(Vet_.id), "v.id");
    }

    public record PetExtensionCount(Pet pet, @Nullable PetExtension extension, long count) {}

    /** A pet has one extension at most, and with a condition next to the key it can have none. */
    @Test
    void oneToOneRelationshipInALeftJoinIsDeterminedWithoutACondition() {
        var query = orm.selectFrom(Pet.class, PetExtensionCount.class, raw("\0, \0, COUNT(*)", Pet.class, PetExtension.class))
                .leftJoin(PetExtension.class);
        assertGrouping(query.on(Pet.class).groupBy(Pet_.id), "p.id", "o.id", "c.id", "pe.pet_id", "p1.id", "o1.id", "c1.id");
        assertRefused(() -> query.on(Pet.class, it -> it.where(PetExtension_.notes, EQUALS, "Good cat")).groupBy(Pet_.id),
                "PetExtension", "PetExtension_.pet", "Pet_.id");
        assertRefused(() -> orm.selectFrom(Pet.class, ExtensionCount.class, raw("\0, COUNT(*)", PetExtension.class))
                .innerJoin(PetExtension.class).on(Pet.class).groupBy(Pet_.type), "PetExtension", "PetExtension_.pet", "Pet_.type");
    }

    /** A visit that refers to its pet by the extension of that pet. */
    @DbTable("visit")
    public record ExtensionVisit(@PK Integer id, @FK("pet_id") PetExtension extension) implements Entity<Integer> {}

    public record PetLink(@UK @FK Pet pet) {}

    /** A checkup that a pet has once, with its key in an inline record. */
    @DbTable("visit")
    public record LinkedCheckup(@PK Integer id, @Inline PetLink link) implements Entity<Integer> {}

    public record LinkedCheckupCount(LinkedCheckup checkup, long count) {}

    /** An owner in a model that has one owner per city. */
    @DbTable("owner")
    public record OnlyOwner(@PK Integer id, @UK @FK City city) implements Entity<Integer> {}

    @DbTable("pet")
    public record OnlyOwnerPet(@PK Integer id, @FK OnlyOwner owner) implements Entity<Integer> {}

    public record OnlyOwnerCount(OnlyOwner owner, long count) {}

    /** The key that no two rows share can be that of a table beyond the query's own, or lie in an inline record. */
    @Test
    void uniqueKeyOnALongerPathDeterminesTheTableThatHoldsIt() {
        assertGrouping(orm.selectFrom(ExtensionVisit.class, ExtensionCount.class, raw("\0, COUNT(*)", PetExtension.class))
                .groupBy(Metamodel.<ExtensionVisit, Pet>of(ExtensionVisit.class, "extension.pet")), "pe.pet_id", "p.id", "o.id", "c.id");
        assertGrouping(orm.selectFrom(OnlyOwnerPet.class, OnlyOwnerCount.class, raw("\0, COUNT(*)", OnlyOwner.class))
                .groupBy(Metamodel.<OnlyOwnerPet, City>of(OnlyOwnerPet.class, "owner.city")), "c.id", "oo.id");
        assertRefused(() -> orm.selectFrom(LinkedCheckup.class, LinkedCheckupCount.class, raw("\0, COUNT(*)", LinkedCheckup.class))
                        .groupBy(Metamodel.<LinkedCheckup, Pet>of(LinkedCheckup.class, "link.pet")),
                "LinkedCheckup", "GroupingIntegrationTest_.LinkedCheckup_.id", "GroupingIntegrationTest_.LinkedCheckup_.link.pet");
    }

    /** What orders the distinct rows of a grouped query names the key that the grouping names. */
    @Test
    void distinctGroupedQueryIsOrderedByTheKeyOfTheGrouping() {
        var counts = run(owners().distinct().groupBy(Pet_.owner).orderBy(Pet_.owner));
        assertTrue(statement.endsWith("ORDER BY o.id"), statement);
        assertEquals(counts.stream().map(count -> count.owner().id()).sorted().toList(),
                counts.stream().map(count -> count.owner().id()).toList());
    }

    public record CityLink(@FK City city) {}

    /** An owner with the same inline record twice, so its key to the city is at two paths. */
    @DbTable("owner")
    public record TwiceLinkedOwner(@PK Integer id, @Inline CityLink home, @Inline CityLink work) implements Entity<Integer> {}

    @Test
    void keyAtTwoPathsOfTheJoinedTableLeavesTheGroupingAsWritten() {
        var home = Metamodel.<TwiceLinkedOwner, Integer>of(TwiceLinkedOwner.class, "home.city.id");
        assertGrouping(orm.selectFrom(City.class, CityCount.class, raw("\0, COUNT(*)", City.class))
                .innerJoin(TwiceLinkedOwner.class).on(it -> it.where(home, EQUALS, City_.id))
                .groupBy(Metamodel.<TwiceLinkedOwner, Integer>of(TwiceLinkedOwner.class, "id")), "tlo.id");
    }
}
