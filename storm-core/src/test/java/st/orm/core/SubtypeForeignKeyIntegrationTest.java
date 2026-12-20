package st.orm.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static st.orm.core.template.SqlInterceptor.observe;

import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.Ref;
import st.orm.core.model.polymorphic.Cat;
import st.orm.core.model.polymorphic.JoinedCat;
import st.orm.core.template.ORMTemplate;

/**
 * A foreign key to a subtype of a single-table entity joins the hierarchy's table on the primary key, which
 * identifies a row of any subtype. The row carries the discriminator after the subtype's columns, and a row of
 * another subtype is refused rather than read as the subtype the field declares.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class SubtypeForeignKeyIntegrationTest {

    private static final String REFUSED =
            "%s.animal refers to the Animal row with primary key 3, which is a Dog rather than the Cat the field declares.";

    @Autowired
    private DataSource dataSource;

    @DbTable("adoption")
    public record CatAdoption(@PK Integer id, @FK Cat animal) implements Entity<Integer> {
    }

    @DbTable("animal_visit")
    public record CatVisit(@PK Integer id, @FK @Nullable Cat animal) implements Entity<Integer> {
    }

    @DbTable("adoption")
    public record CatAdoptionRef(@PK Integer id, @FK Ref<Cat> animal) implements Entity<Integer> {
    }

    @DbTable("animal_visit")
    public record AdoptionVisit(@PK Integer id, @FK("animal_id") CatAdoption adoption) implements Entity<Integer> {
    }

    @DbTable("joined_adoption")
    // Private, so the type index, which the runtime validates at startup, leaves it to this test.
    private record JoinedCatAdoption(@PK Integer id, @FK JoinedCat animal) implements Entity<Integer> {
    }

    @DbTable("joined_adoption")
    public record JoinedCatAdoptionRef(@PK Integer id, @FK Ref<JoinedCat> animal) implements Entity<Integer> {
    }

    private List<String> statements(Runnable action) {
        var statements = new ArrayList<String>();
        observe(sql -> statements.add(sql.statement().replaceAll("\\s+", " ")), action::run);
        return statements;
    }

    private static String rootMessage(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause.getMessage();
    }

    @Test
    void rowOfTheSubtypeIsReadWithItsDiscriminator() {
        var adoptions = ORMTemplate.of(dataSource).entity(CatAdoption.class);
        var statements = statements(() -> assertEquals(new Cat(1, "Whiskers", true), adoptions.getById(1).animal()));
        assertEquals(List.of("SELECT ca.id, ca.animal_id, c.name, c.indoor, c.dtype FROM adoption ca INNER JOIN animal c ON ca.animal_id = c.id WHERE ca.id = ?"),
                statements);
    }

    @Test
    void rowOfAnotherSubtypeIsRefused() {
        var adoptions = ORMTemplate.of(dataSource).entity(CatAdoption.class);
        var failure = assertThrows(PersistenceException.class, () -> adoptions.getById(2));
        assertEquals(REFUSED.formatted("CatAdoption"), rootMessage(failure));
    }

    @Test
    void outerForeignKeyReadsNoRowAsNoRecordAndRefusesAnotherSubtype() {
        var visits = ORMTemplate.of(dataSource).entity(CatVisit.class);
        assertEquals(new Cat(1, "Whiskers", true), visits.getById(1).animal());
        assertNull(visits.getById(2).animal());
        var failure = assertThrows(PersistenceException.class, () -> visits.getById(3));
        assertEquals(REFUSED.formatted("CatVisit"), rootMessage(failure));
    }

    @Test
    void fetchedReferenceRefusesAnotherSubtype() {
        var adoptions = ORMTemplate.of(dataSource).entity(CatAdoptionRef.class);
        var animal = Metamodel.<CatAdoptionRef, Cat>of(CatAdoptionRef.class, "animal");
        var first = adoptions.select().fetch(animal).where(1).getSingleResult();
        assertEquals(new Cat(1, "Whiskers", true), first.animal().getOrNull());
        var failure = assertThrows(PersistenceException.class,
                () -> adoptions.select().fetch(animal).where(2).getSingleResult());
        assertEquals(REFUSED.formatted("CatAdoptionRef"), rootMessage(failure));
    }

    @Test
    void foreignKeyReachedThroughAnotherReadsTheSubtype() {
        var visits = ORMTemplate.of(dataSource).entity(AdoptionVisit.class);
        assertEquals(new CatAdoption(1, new Cat(1, "Whiskers", true)), visits.getById(1).adoption());
    }

    @Test
    void rowOfAnUnknownDiscriminatorIsRefused() {
        // The test's transaction rolls the change back.
        new JdbcTemplate(dataSource).update("UPDATE animal SET dtype = 'Hamster' WHERE id = 3");
        var adoptions = ORMTemplate.of(dataSource).entity(CatAdoption.class);
        var failure = assertThrows(PersistenceException.class, () -> adoptions.getById(2));
        assertEquals("CatAdoption.animal refers to the Animal row with primary key 3, which is of discriminator 'Hamster' rather than the Cat the field declares.",
                rootMessage(failure));
    }

    @Test
    void foreignKeyToASubtypeOfAJoinedHierarchyIsRefused() {
        var orm = ORMTemplate.of(dataSource);
        var failure = assertThrows(PersistenceException.class, () -> orm.entity(JoinedCatAdoption.class));
        assertEquals("Foreign key JoinedCatAdoption.animal refers to JoinedCat, a subtype of the joined inheritance hierarchy JoinedAnimal, whose rows span the hierarchy's tables and are read only through JoinedAnimal. Refer to JoinedAnimal with @FK Ref<JoinedAnimal> and dispatch on JoinedCat.",
                rootMessage(failure));
    }

    @Test
    void fetchOfAReferenceToASubtypeOfAJoinedHierarchyIsRefused() {
        var adoptions = ORMTemplate.of(dataSource).entity(JoinedCatAdoptionRef.class);
        var animal = Metamodel.<JoinedCatAdoptionRef, JoinedCat>of(JoinedCatAdoptionRef.class, "animal");
        // Held as a key, the reference reads.
        assertEquals(1, adoptions.getById(1).animal().id());
        var failure = assertThrows(PersistenceException.class,
                () -> adoptions.select().fetch(animal).where(1).getSingleResult());
        assertEquals("Cannot resolve 'animal' on JoinedCatAdoptionRef: it references JoinedCat, a subtype of the joined inheritance hierarchy JoinedAnimal, whose rows span the hierarchy's tables and are read only through JoinedAnimal. Refer to JoinedAnimal and fetch it on demand.",
                rootMessage(failure));
    }
}
