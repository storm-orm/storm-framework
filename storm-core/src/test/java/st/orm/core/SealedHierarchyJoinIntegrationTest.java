package st.orm.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.DefaultJoinType.CROSS;
import static st.orm.DefaultJoinType.INNER;
import static st.orm.DefaultJoinType.LEFT;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.GREATER_THAN;
import static st.orm.core.template.SqlInterceptor.observe;
import static st.orm.core.template.TemplateString.raw;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import javax.sql.DataSource;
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
import st.orm.JoinType;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.Ref;
import st.orm.core.model.Pet;
import st.orm.core.model.Pet_;
import st.orm.core.model.Vet;
import st.orm.core.model.polymorphic.Adoption;
import st.orm.core.model.polymorphic.Animal;
import st.orm.core.model.polymorphic.Cat;
import st.orm.core.model.polymorphic.Cat_;
import st.orm.core.model.polymorphic.Checkup;
import st.orm.core.model.polymorphic.Checkup_;
import st.orm.core.model.polymorphic.JoinedCheckup_;
import st.orm.core.model.polymorphic.JoinedSurgery;
import st.orm.core.model.polymorphic.JoinedSurgery_;
import st.orm.core.model.polymorphic.JoinedTreatment;
import st.orm.core.model.polymorphic.NodscAnimal;
import st.orm.core.model.polymorphic.NodscAnimal_;
import st.orm.core.model.polymorphic.NodscBird;
import st.orm.core.model.polymorphic.Surgery;
import st.orm.core.model.polymorphic.Surgery_;
import st.orm.core.model.polymorphic.Treatment;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.QueryBuilder;
import st.orm.core.template.TemplateString;

/**
 * Sealed hierarchies and their subtypes in a query rooted at another table: joined explicitly, or reached through a
 * foreign key that names a subtype.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class SealedHierarchyJoinIntegrationTest {

    @DbTable("adoption")
    public record CatAdoption(@PK Integer id, @FK @DbColumn("animal_id") Cat cat) implements Entity<Integer> {}

    @DbTable("adoption")
    public record CatRefAdoption(@PK Integer id, @FK @DbColumn("animal_id") Ref<Cat> cat) implements Entity<Integer> {}

    /** A join type of a caller's own that takes an ON clause. */
    private static final JoinType PLAIN = () -> "JOIN";

    /** A join type of a caller's own that takes no ON clause. */
    private static final JoinType NATURAL = new JoinType() {
        @Override
        public String sql() {
            return "NATURAL JOIN";
        }

        @Override
        public boolean hasOnClause() {
            return false;
        }
    };

    @Autowired
    private DataSource dataSource;

    private final List<String> statements = new ArrayList<>();

    private ORMTemplate orm() {
        return ORMTemplate.of(dataSource);
    }

    private <T> T capture(Supplier<T> query) {
        statements.clear();
        return observe(sql -> statements.add(sql.statement()), query);
    }

    private String statement() {
        return statements.getFirst().replaceAll("\\s+", " ");
    }

    private <R extends Data> QueryBuilder<Data, R, Integer> petsJoining(Class<R> selected, Class<? extends Data> joined) {
        return orm().entity(Pet.class).select(selected).innerJoin(joined).on(Pet.class);
    }

    private <R extends Data> QueryBuilder<Data, R, Integer> petsLeftJoining(Class<R> selected, Class<? extends Data> joined) {
        return orm().entity(Pet.class).select(selected).leftJoin(joined).on(Pet.class);
    }

    /** Pet and animal rows share their ids, which makes a relation between tables that hold no key to each other. */
    private <R extends Data> QueryBuilder<Data, R, Integer> petsJoiningAnimals(Class<R> selected) {
        return orm().entity(Pet.class).select(selected)
                .innerJoin(NodscAnimal.class).on(raw("\0 = \0", Pet_.id, NodscAnimal_.id));
    }

    private static List<Integer> sortedIds(List<? extends Entity<Integer>> entities) {
        return entities.stream().map(Entity::id).sorted().toList();
    }

    private static String message(Supplier<?> query) {
        return assertThrows(PersistenceException.class, query::get).getMessage();
    }

    // Single-Table: the hierarchy joined.

    @Test
    public void selectOfAJoinedHierarchyReadsEachRowAsItsSubtype() {
        var expected = orm().entity(Treatment.class).findAll();
        assertEquals(4, expected.size());
        var treatments = petsJoining(Treatment.class, Treatment.class);
        var actual = capture(treatments::getResultList);
        assertEquals(List.of(1, 2, 3, 4), sortedIds(actual));
        assertTrue(actual.containsAll(expected), actual::toString);
        assertEquals(4, treatments.getResultCount());
        assertEquals(4, orm().entity(Pet.class).selectRef(Treatment.class).innerJoin(Treatment.class).on(Pet.class)
                .getResultList().size());
    }

    @Test
    public void selectOfALeftJoinedHierarchyReadsTheRowsThatExist() {
        var treatments = petsLeftJoining(Treatment.class, Treatment.class);
        assertEquals(List.of(1, 2, 3, 4), sortedIds(treatments.getResultList()));
        assertEquals(4, capture(treatments::getResultCount));
        assertTrue(statement().contains("INNER JOIN treatment"), statement());
    }

    @Test
    public void selectOfASubtypeReadsItsRowsOfAJoinedHierarchy() {
        var expected = orm().entity(Surgery.class).findAll();
        assertEquals(2, expected.size());
        for (var surgeries : List.of(petsJoining(Surgery.class, Treatment.class), petsLeftJoining(Surgery.class, Treatment.class))) {
            var actual = capture(surgeries::getResultList);
            assertEquals(List.of(3, 4), sortedIds(actual));
            assertTrue(actual.containsAll(expected), actual::toString);
            assertTrue(statement().contains("INNER JOIN treatment t ON t.pet_id = p.id AND t.kind = 'Surgery'"), statement());
            assertEquals(2, capture(surgeries::getResultCount));
            assertEquals("SELECT COUNT(*) FROM pet p INNER JOIN treatment t ON t.pet_id = p.id AND t.kind = 'Surgery'", statement());
        }
    }

    @Test
    public void aHierarchyAndItsSubtypeJoinedTogetherAreTwoOccurrences() {
        // Pet 1 has a checkup and a surgery, and pet 3 a surgery.
        var treatments = orm().entity(Pet.class).select(Treatment.class)
                .innerJoin(Treatment.class).on(Pet.class)
                .innerJoin(Surgery.class).on(Pet.class);
        assertEquals(List.of(1, 3, 4), sortedIds(treatments.getResultList()));
        assertEquals(3, treatments.getResultCount());
        var surgeries = orm().entity(Pet.class).select(Surgery.class)
                .innerJoin(Treatment.class).on(Pet.class)
                .innerJoin(Surgery.class).on(Pet.class);
        assertEquals(List.of(3, 4, 4), sortedIds(surgeries.getResultList()));
        assertEquals(3, surgeries.getResultCount());
    }

    @Test
    public void aSubtypeAndItsHierarchyJoinedToItAreTwoOccurrences() {
        // Surgery 4 is of the pet that checkup 1 is of.
        var otherTreatment = raw("\0.pet_id = \0.pet_id AND \0.id <> \0.id",
                Surgery.class, Treatment.class, Surgery.class, Treatment.class);
        var surgeries = orm().entity(Surgery.class).select().innerJoin(Treatment.class).on(otherTreatment)
                .where(Surgery_.duration, GREATER_THAN, 0);
        assertEquals(List.of(4), sortedIds(surgeries.getResultList()));
        assertEquals(1, surgeries.getResultCount());
        var treatments = orm().entity(Surgery.class).select(Treatment.class).innerJoin(Treatment.class).on(otherTreatment);
        assertEquals(List.of(1), sortedIds(treatments.getResultList()));
        assertEquals(1, treatments.getResultCount());
    }

    @Test
    public void aSubtypeAndItsHierarchySelectedTogetherAreTheRowsOfTheSubtype() {
        for (var selected : List.of(raw("\0, \0", Treatment.class, Surgery.class), raw("\0, \0", Surgery.class, Treatment.class))) {
            var rows = capture(() -> orm().entity(Pet.class).select(Object[].class, selected)
                    .innerJoin(Treatment.class).on(Pet.class).build().getResultList());
            assertTrue(statement().contains("INNER JOIN treatment t ON t.pet_id = p.id AND t.kind = 'Surgery'"), statement());
            assertEquals(2, rows.size());
        }
    }

    @Test
    public void twoSubtypesOfAJoinedHierarchySelectedTogetherAreRefused() {
        for (var selected : List.of(raw("\0, \0", Surgery.class, Checkup.class), raw("\0, \0", Checkup.class, Surgery.class))) {
            var both = orm().entity(Pet.class).select(Object[].class, selected).innerJoin(Treatment.class).on(Pet.class);
            String message = message(() -> capture(() -> both.build().getResultList()));
            assertTrue(message.contains("a row of Treatment is one of them. Select Treatment and dispatch on the subtype."), message);
            assertTrue(message.contains("Cannot select both Surgery and Checkup") || message.contains("Cannot select both Checkup and Surgery"), message);
            assertEquals(List.of(), statements);
        }
    }

    @Test
    public void aSubtypeNamesTheQueryOfItsHierarchyWhenTheSubtypeIsJoinedToo() {
        // Surgery 4 is of the pet that checkup 1 is of.
        var samePet = raw("\0.pet_id = \0.pet_id AND \0.id <> \0.id", Surgery.class, Treatment.class, Surgery.class, Treatment.class);
        var treatments = orm().entity(Treatment.class).select().innerJoin(Surgery.class).on(samePet);
        String joined = "INNER JOIN treatment s ON s.pet_id = t.pet_id AND s.id <> t.id AND s.kind = 'Surgery'";
        capture(treatments.orderBy(Surgery_.duration)::getResultList);
        assertTrue(statement().endsWith(joined + " ORDER BY t.duration"), statement());
        capture(treatments.where(Surgery_.duration, GREATER_THAN, 0)::getResultList);
        assertTrue(statement().endsWith(joined + " WHERE t.duration > ?"), statement());
    }

    @Test
    public void aFieldOfASubtypeIsAFieldOfTheJoinedHierarchy() {
        assertEquals(List.of("Rosy"), petsJoining(Pet.class, Treatment.class)
                .where(Surgery_.duration, GREATER_THAN, 60)
                .getResultList().stream().map(Pet::name).toList());
        assertEquals(List.of("Rosy"), petsJoining(Pet.class, Treatment.class)
                .where(Surgery_.surgeon.lastName, EQUALS, "Leary")
                .getResultList().stream().map(Pet::name).toList());
        // A subtype names the table of the hierarchy by its type as well.
        assertEquals(List.of("Rosy"), petsJoining(Pet.class, Treatment.class)
                .where(raw("\0.duration > 60", Surgery.class))
                .getResultList().stream().map(Pet::name).toList());
        // A field every subtype declares, named through any of them.
        assertEquals(List.of("Basil"), petsJoining(Pet.class, Treatment.class)
                .where(Checkup_.pet.owner.lastName, EQUALS, "Franklin")
                .getResultList().stream().map(Pet::name).toList());
        assertEquals(1, petsLeftJoining(Pet.class, Treatment.class)
                .where(Surgery_.duration, GREATER_THAN, 60)
                .getResultCount());
        var treatments = petsJoining(Treatment.class, Treatment.class)
                .where(Checkup_.notes, EQUALS, "Shots")
                .getResultList();
        assertEquals(List.of(2), sortedIds(treatments));
    }

    @Test
    public void aJoinedHierarchyIsOrderedByAFieldOfASubtype() {
        var longest = petsJoining(Pet.class, Treatment.class)
                .where(Surgery_.duration, GREATER_THAN, 0)
                .orderByDescending(Surgery_.duration)
                .getResultList();
        assertEquals(List.of("Rosy", "Leo"), longest.stream().map(Pet::name).toList());
        var bySurgeon = petsJoining(Pet.class, Treatment.class)
                .where(Surgery_.duration, GREATER_THAN, 0)
                .orderBy(Surgery_.surgeon.lastName)
                .getResultList();
        assertEquals(List.of("Leo", "Rosy"), bySurgeon.stream().map(Pet::name).toList());
    }

    @Test
    public void aHierarchyIsOrderedByAFieldOfASubtype() {
        var treatments = orm().entity(Treatment.class).select().widen()
                .where(Surgery_.duration, GREATER_THAN, 0)
                .orderBy(Surgery_.duration)
                .getResultList();
        assertEquals(List.of(4, 3), treatments.stream().map(Treatment::id).toList());
        // The query's own table is the one ordered by when the query also joins the hierarchy.
        capture(() -> orm().entity(Treatment.class).select().widen()
                .join(INNER, Treatment.class, "other").on(TemplateString.of("1 = 1"))
                .orderBy(Surgery_.duration)
                .getResultList());
        assertTrue(statement().endsWith("ORDER BY t.duration"), statement());
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    public void aSemiJoinOntoAHierarchyTakesAConditionOnASubtype() {
        Metamodel surgeonName = Metamodel.of(Surgery.class, "surgeon.lastName");
        List<Pet> pets = orm().entity(Pet.class).select()
                .semiJoin(Treatment.class).on(Pet.class, it -> it.where(surgeonName, EQUALS, "Leary"))
                .getResultList();
        assertEquals(List.of("Rosy"), pets.stream().map(Pet::name).toList());
    }

    @Test
    public void aCrossJoinOntoASubtypeReturnsItsRowsOnly() {
        long pets = orm().entity(Pet.class).count();
        var surgeries = capture(() -> orm().entity(Pet.class).select(Surgery.class)
                .join(CROSS, Surgery.class, "surgery").on(TemplateString.of(""))
                .getResultList());
        assertTrue(statement().contains("INNER JOIN treatment surgery ON surgery.kind = 'Surgery'"), statement());
        assertEquals(2 * pets, surgeries.size());
    }

    @Test
    public void aJoinThatCannotSelectTheRowsOfASubtypeIsRefused() {
        var surgeries = orm().entity(Pet.class).select().join(NATURAL, Surgery.class, "surgery").on(TemplateString.of(""));
        assertTrue(message(surgeries::getResultList).contains("NATURAL JOIN has no ON clause, so it cannot select the rows of Surgery"));
    }

    @Test
    public void aJoinOfAHierarchyKeepsItsTypeWhenASubtypeIsSelected() {
        var pets = orm().entity(Pet.class);
        capture(pets.select(Surgery.class).join(PLAIN, Treatment.class, "t").on(raw("t.pet_id = \0", Pet_.id))::getResultList);
        assertTrue(statement().contains(" JOIN treatment t ON t.pet_id = p.id AND t.kind = 'Surgery'"), statement());
        assertFalse(statement().contains("INNER JOIN treatment"), statement());
        // An outer join is the one type that changes, as the rows of the subtype have to exist.
        capture(pets.select(Surgery.class).join(LEFT, Treatment.class, "t").on(raw("t.pet_id = \0", Pet_.id))::getResultList);
        assertTrue(statement().contains("INNER JOIN treatment t ON t.pet_id = p.id AND t.kind = 'Surgery'"), statement());
        // A cross join has no ON clause, and returns the same rows as an inner join on the discriminator alone.
        long count = pets.count();
        var crossed = pets.select(Surgery.class).join(CROSS, Treatment.class, "t").on(TemplateString.of(""));
        assertEquals(2 * count, capture(crossed::getResultList).size());
        assertTrue(statement().contains("INNER JOIN treatment t ON t.kind = 'Surgery'"), statement());
        assertEquals(2 * count, crossed.getResultCount());
    }

    @Test
    public void aJoinOfAHierarchyThatCannotSelectTheRowsOfASubtypeIsRefused() {
        var surgeries = orm().entity(Pet.class).select(Surgery.class).join(NATURAL, Treatment.class, "t").on(TemplateString.of(""));
        for (Supplier<?> read : List.<Supplier<?>>of(surgeries::getResultList, surgeries::getResultCount, surgeries::exists)) {
            assertTrue(message(() -> capture(read)).contains("NATURAL JOIN has no ON clause, so it cannot select the rows of Surgery"));
            assertEquals(List.of(), statements);
        }
    }

    // Joined Table: the hierarchy joined.

    @Test
    public void selectOfAJoinedTableHierarchyReadsItsExtensionTables() {
        var expected = orm().entity(JoinedTreatment.class).findAll();
        assertEquals(2, expected.size());
        for (var treatments : List.of(petsJoining(JoinedTreatment.class, JoinedTreatment.class),
                petsLeftJoining(JoinedTreatment.class, JoinedTreatment.class))) {
            var actual = treatments.getResultList();
            assertEquals(List.of(1, 2), sortedIds(actual));
            assertTrue(actual.containsAll(expected), actual::toString);
            assertEquals(2, capture(treatments::getResultCount));
            assertEquals("SELECT COUNT(*) FROM pet p INNER JOIN joined_treatment jt ON jt.pet_id = p.id", statement());
        }
    }

    @Test
    public void selectOfASubtypeReadsItsRowsOfAJoinedTableHierarchy() {
        var surgeries = petsJoining(JoinedSurgery.class, JoinedTreatment.class);
        var surgery = surgeries.getSingleResult();
        assertEquals("Rosy", surgery.pet().name());
        assertEquals("Leary", surgery.surgeon().lastName());
        assertEquals(1, capture(surgeries::getResultCount));
        assertEquals("SELECT COUNT(*) FROM pet p INNER JOIN joined_treatment jt ON jt.pet_id = p.id INNER JOIN joined_surgery js ON js.id = jt.id", statement());
        // The hierarchy selects its subtype as well.
        var ofHierarchy = orm().entity(JoinedTreatment.class).select(JoinedSurgery.class);
        assertEquals(List.of(surgery), ofHierarchy.getResultList());
        assertEquals(1, ofHierarchy.getResultCount());
    }

    @Test
    public void aFieldOfASubtypeIsReadFromItsExtensionTable() {
        assertEquals(List.of("Leo"), petsJoining(Pet.class, JoinedTreatment.class)
                .where(JoinedCheckup_.notes, EQUALS, "Healthy")
                .getResultList().stream().map(Pet::name).toList());
        assertEquals(List.of("Rosy"), petsJoining(Pet.class, JoinedTreatment.class)
                .where(JoinedSurgery_.surgeon.lastName, EQUALS, "Leary")
                .getResultList().stream().map(Pet::name).toList());
        capture(() -> petsJoining(Pet.class, JoinedTreatment.class)
                .orderBy(JoinedCheckup_.notes, JoinedCheckup_.id)
                .getResultList());
        assertTrue(statement().endsWith("ORDER BY jc.notes, jt.id"), statement());
        assertFalse(statement().contains("joined_surgery"), "A table no column of which is read is not joined: " + statement());
        // The hierarchy as the query's own table.
        var ofHierarchy = orm().entity(JoinedTreatment.class).select().widen()
                .where(JoinedCheckup_.notes, EQUALS, "Healthy");
        assertEquals(List.of(1), sortedIds(ofHierarchy.getResultList()));
        assertEquals(1, ofHierarchy.getResultCount());
        capture(() -> orm().entity(JoinedTreatment.class).select().widen()
                .orderBy(JoinedCheckup_.notes, JoinedCheckup_.id)
                .getResultList());
        assertTrue(statement().endsWith("ORDER BY jc.notes, jt.id"), statement());
    }

    @Test
    public void aJoinedTableHierarchyIsJoinedTwice() {
        var pets = orm().entity(Pet.class).select()
                .join(INNER, JoinedTreatment.class, "earlier").on(raw("earlier.pet_id = \0", Pet_.id))
                .join(INNER, JoinedTreatment.class, "later").on(raw("later.pet_id = \0", Pet_.id));
        assertEquals(List.of("Leo", "Rosy"), pets.getResultList().stream().map(Pet::name).sorted().toList());
        assertEquals(2, pets.getResultCount());
    }

    @Test
    public void aCountOfAJoinedTableHierarchyReadsItsOwnTableOnly() {
        assertEquals(2, capture(() -> orm().entity(JoinedTreatment.class).count()));
        assertEquals("SELECT COUNT(*) FROM joined_treatment jt", statement());
        assertEquals(4, capture(() -> orm().entity(NodscAnimal.class).count()));
        assertEquals("SELECT COUNT(*) FROM nodsc_animal na", statement());
    }

    @Test
    public void aTableIsJoinedOnAKeyOfASubtype() {
        var surgeries = orm().entity(JoinedTreatment.class).select()
                .innerJoin(Vet.class).on(JoinedTreatment.class)
                .getResultList();
        assertEquals(List.of(2), sortedIds(surgeries));
        var ofPets = orm().entity(Pet.class).select(Vet.class)
                .innerJoin(JoinedTreatment.class).on(Pet.class)
                .innerJoin(Vet.class).on(JoinedTreatment.class)
                .getResultList();
        assertEquals(List.of("Leary"), ofPets.stream().map(Vet::lastName).toList());
        var surgeons = orm().entity(JoinedTreatment.class).select(Vet.class).innerJoin(Vet.class).on(JoinedTreatment.class);
        assertEquals(List.of("Leary"), surgeons.getResultList().stream().map(Vet::lastName).toList());
        assertEquals(1, surgeons.getResultCount());
        // The key is in a table that is joined after the hierarchy's own, so it cannot join the hierarchy.
        var treatments = orm().entity(Vet.class).select().innerJoin(JoinedTreatment.class).on(Vet.class);
        assertTrue(message(treatments::getResultList).contains("Cannot join JoinedTreatment on Vet by JoinedSurgery.surgeon"));
    }

    @Test
    public void aSemiJoinIsMatchedOnAKeyOfASubtype() {
        // Treatment 2 is a surgery, and treatment 1 a checkup, which has no surgeon.
        var treatments = orm().entity(JoinedTreatment.class);
        assertEquals(List.of(2), sortedIds(treatments.select().semiJoin(Vet.class).on(JoinedTreatment.class).getResultList()));
        assertEquals(List.of(1), sortedIds(treatments.select().antiJoin(Vet.class).on(JoinedTreatment.class).getResultList()));
        var vets = orm().entity(Vet.class);
        var surgeons = vets.select().semiJoin(JoinedTreatment.class).on(Vet.class).getResultList();
        assertEquals(List.of("Leary"), surgeons.stream().map(Vet::lastName).toList());
        var others = vets.select().antiJoin(JoinedTreatment.class).on(Vet.class).getResultList();
        assertEquals(vets.count() - 1, others.size());
        assertTrue(others.stream().noneMatch(surgeons::contains));
    }

    @Test
    public void aJoinedTableHierarchyWithoutADiscriminatorTellsItsRowsByTheirTables() {
        var expected = orm().entity(NodscAnimal.class).findAll();
        assertEquals(4, expected.size());
        assertEquals(List.copyOf(expected), petsJoiningAnimals(NodscAnimal.class).orderBy(Pet_.id).getResultList());
        assertEquals(4, petsJoiningAnimals(NodscAnimal.class).getResultCount());
    }

    @Test
    public void aSubtypeWithoutColumnsOfItsOwnIsReadThroughItsTable() {
        for (var birds : List.of(petsJoiningAnimals(NodscBird.class), orm().entity(NodscAnimal.class).select(NodscBird.class))) {
            assertEquals(List.of(new NodscBird(4, "Tweety")), birds.getResultList());
            assertEquals(1, birds.getResultCount());
        }
    }

    // A foreign key that names a subtype.

    @Test
    public void selectOfASubtypeAForeignKeyNamesReadsItsRowsOnly() {
        // One of the two adoptions is of a dog.
        for (var cats : List.of(orm().entity(CatAdoption.class).select(Cat.class), orm().entity(CatRefAdoption.class).select(Cat.class))) {
            assertEquals(List.of("Whiskers"), cats.getResultList().stream().map(Cat::name).toList());
            assertEquals(1, cats.getResultCount());
        }
        assertEquals(List.of(1), orm().entity(CatAdoption.class).selectRef(Cat.class).getResultList().stream().map(Ref::id).toList());
        // The adoption itself holds the animal, so a dog in place of the cat is reported.
        assertTrue(message(() -> orm().entity(CatAdoption.class).findAll()).contains("which is a Dog rather than the Cat"));
    }

    @Test
    public void aSubtypeAForeignKeyNamesIsReadThroughTheKeyWhenItsHierarchyIsJoinedToo() {
        // The joined row is a dog, whichever adoption it is matched with.
        var cats = orm().entity(CatAdoption.class).select(Cat.class).innerJoin(Animal.class).on(raw("\0.id = 4", Animal.class));
        assertEquals(List.of(1), sortedIds(cats.getResultList()));
        assertEquals(1, cats.getResultCount());
    }

    @Test
    public void aFieldOfASubtypeAForeignKeyNamesIsAFieldOfTheRowOfTheKeyWhenItsHierarchyIsJoinedToo() {
        // The joined row is a cat that lives outdoors, whichever adoption it is matched with. The adopted cat lives indoors.
        var luna = raw("\0.id = 2", Animal.class);
        var adoptions = orm().entity(CatAdoption.class);
        var references = orm().entity(CatRefAdoption.class);
        Metamodel<CatRefAdoption, Boolean> indoor = Metamodel.of(CatRefAdoption.class, "cat.indoor");
        for (var indoors : List.of(
                adoptions.select().innerJoin(Animal.class).on(luna).where(Cat_.indoor, EQUALS, true),
                adoptions.select(Cat.class).innerJoin(Animal.class).on(luna).where(Cat_.indoor, EQUALS, true),
                references.select(Cat.class).innerJoin(Animal.class).on(luna).where(Cat_.indoor, EQUALS, true),
                references.select().innerJoin(Animal.class).on(luna).where(indoor, EQUALS, true))) {
            assertEquals(1, indoors.getResultCount());
            assertEquals(1, indoors.getResultList().size());
        }
        // A reference is joined by a path through it or by a select of its table, with or without the hierarchy.
        for (var unjoined : List.of(references.select().widen().where(Cat_.indoor, EQUALS, true),
                references.select().innerJoin(Animal.class).on(luna).where(Cat_.indoor, EQUALS, true))) {
            for (Supplier<?> read : List.<Supplier<?>>of(unjoined::getResultList, unjoined::getResultCount)) {
                assertTrue(message(() -> capture(read)).contains("Cat is not part of this query rooted at CatRefAdoption"));
                assertEquals(List.of(), statements);
            }
        }
    }

    @Test
    public void selectOfASubtypeReadsItsRowsOfAHierarchyJoinedThroughAReference() {
        var cats = orm().entity(Adoption.class).select(Cat.class).innerJoin(Animal.class).on(Adoption.class);
        assertEquals(List.of("Whiskers"), cats.getResultList().stream().map(Cat::name).toList());
        assertEquals(1, cats.getResultCount());
        var animals = orm().entity(Adoption.class).select(Animal.class).innerJoin(Animal.class).on(Adoption.class);
        assertEquals(List.of(1, 3), sortedIds(animals.getResultList()));
    }
}
