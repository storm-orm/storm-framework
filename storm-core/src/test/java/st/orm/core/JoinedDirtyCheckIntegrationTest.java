package st.orm.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.transaction.annotation.Isolation.REPEATABLE_READ;
import static org.springframework.transaction.annotation.Propagation.REQUIRED;
import static st.orm.Polymorphic.Strategy.JOINED;
import static st.orm.StormConfig.UPDATE_MAX_SHAPES;
import static st.orm.UpdateMode.ENTITY;
import static st.orm.UpdateMode.OFF;
import static st.orm.core.template.SqlInterceptor.observe;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.transaction.annotation.Transactional;
import st.orm.DbTable;
import st.orm.Discriminator;
import st.orm.DynamicUpdate;
import st.orm.Entity;
import st.orm.OptimisticLockException;
import st.orm.PK;
import st.orm.Polymorphic;
import st.orm.StormConfig;
import st.orm.UnexpectedRowCountException;
import st.orm.Version;
import st.orm.core.model.polymorphic.JoinedAnimal;
import st.orm.core.model.polymorphic.JoinedCat;
import st.orm.core.model.polymorphic.JoinedDog;
import st.orm.core.template.ORMTemplate;

/**
 * A Joined Table entity lives in a base table and an extension table, written by two statements. An update compares
 * the entity with the state it was read with in the transaction, per table: a table without a change is not written.
 */
@SuppressWarnings("ALL")
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class JoinedDirtyCheckIntegrationTest {

    private static final String BASE = "UPDATE joined_animal SET dtype = ?, name = ? WHERE id = ?";
    private static final String BASE_NAME = "UPDATE joined_animal SET name = ? WHERE id = ?";
    private static final String CAT = "UPDATE joined_cat SET indoor = ? WHERE id = ?";
    private static final String DOG = "UPDATE joined_dog SET weight = ? WHERE id = ?";
    private static final String VERSIONED_BASE =
            "UPDATE versioned_joined_animal SET dtype = ?, name = ?, version = version + 1 WHERE id = ? AND version = ?";
    private static final String VERSIONED_CAT = "UPDATE versioned_joined_cat SET indoor = ?, lives = ? WHERE id = ?";
    private static final String VERSION =
            "UPDATE versioned_joined_animal SET version = version + 1 WHERE id = ? AND version = ?";

    @Autowired
    private DataSource dataSource;

    @DynamicUpdate(ENTITY)
    @Discriminator
    @Polymorphic(JOINED)
    @DbTable("joined_animal")
    public sealed interface FullJoinedAnimal extends Entity<Integer> permits FullJoinedCat, FullJoinedDog {
    }

    @Discriminator("JoinedCat")
    @DbTable("joined_cat")
    public record FullJoinedCat(@PK Integer id, String name, boolean indoor) implements FullJoinedAnimal {
    }

    @Discriminator("JoinedDog")
    @DbTable("joined_dog")
    public record FullJoinedDog(@PK Integer id, String name, int weight) implements FullJoinedAnimal {
    }

    @DynamicUpdate(OFF)
    @Discriminator
    @Polymorphic(JOINED)
    @DbTable("joined_animal")
    public sealed interface UncheckedJoinedAnimal extends Entity<Integer>
            permits UncheckedJoinedCat, UncheckedJoinedDog {
    }

    @Discriminator("JoinedCat")
    @DbTable("joined_cat")
    public record UncheckedJoinedCat(@PK Integer id, String name, boolean indoor) implements UncheckedJoinedAnimal {
    }

    @Discriminator("JoinedDog")
    @DbTable("joined_dog")
    public record UncheckedJoinedDog(@PK Integer id, String name, int weight) implements UncheckedJoinedAnimal {
    }

    @Discriminator
    @Polymorphic(JOINED)
    @DbTable("versioned_joined_animal")
    public sealed interface VersionedJoinedAnimal extends Entity<Integer>
            permits VersionedJoinedCat, VersionedJoinedDog {
    }

    @Discriminator("Cat")
    @DbTable("versioned_joined_cat")
    public record VersionedJoinedCat(@PK Integer id, String name, boolean indoor, int lives, @Version int version)
            implements VersionedJoinedAnimal {
    }

    @Discriminator("Dog")
    @DbTable("versioned_joined_dog")
    public record VersionedJoinedDog(@PK Integer id, String name, int weight, @Version int version)
            implements VersionedJoinedAnimal {
    }

    @DynamicUpdate(ENTITY)
    @Discriminator
    @Polymorphic(JOINED)
    @DbTable("versioned_joined_animal")
    public sealed interface FullVersionedJoinedAnimal extends Entity<Integer>
            permits FullVersionedJoinedCat, FullVersionedJoinedDog {
    }

    @Discriminator("Cat")
    @DbTable("versioned_joined_cat")
    public record FullVersionedJoinedCat(@PK Integer id, String name, boolean indoor, int lives,
                                         @Version int version) implements FullVersionedJoinedAnimal {
    }

    @Discriminator("Dog")
    @DbTable("versioned_joined_dog")
    public record FullVersionedJoinedDog(@PK Integer id, String name, int weight, @Version int version)
            implements FullVersionedJoinedAnimal {
    }

    private List<String> statements(Runnable action) {
        var statements = new ArrayList<String>();
        observe(sql -> statements.add(sql.statement().replaceAll("\\s+", " ")), action::run);
        return statements;
    }

    private ORMTemplate orm() {
        return ORMTemplate.of(dataSource);
    }

    /** Changes a row behind the back of the transaction's entity cache. */
    private void execute(String sql) {
        new JdbcTemplate(dataSource).execute(sql);
    }

    // One entity, written as a whole table (the default mode).

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void unchangedEntityWritesNothing() {
        var animals = orm().entity(JoinedAnimal.class);
        var cat = (JoinedCat) animals.getById(1);
        assertEquals(List.of(), statements(() -> animals.update(cat)));
        assertEquals(List.of(), statements(() -> animals.update(new JoinedCat(cat.id(), cat.name(), cat.indoor()))));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void changeOfABaseColumnWritesTheBaseTable() {
        var animals = orm().entity(JoinedAnimal.class);
        var cat = (JoinedCat) animals.getById(1);
        assertEquals(List.of(BASE_NAME), statements(() -> animals.update(new JoinedCat(cat.id(), "Shadow", cat.indoor()))));
        assertEquals(new JoinedCat(1, "Shadow", true), animals.getById(1));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void changeOfAnExtensionColumnWritesTheExtensionTable() {
        var animals = orm().entity(JoinedAnimal.class);
        var cat = (JoinedCat) animals.getById(1);
        assertEquals(List.of(CAT), statements(() -> animals.update(new JoinedCat(cat.id(), cat.name(), false))));
        assertEquals(new JoinedCat(1, "Whiskers", false), animals.getById(1));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void changeInBothTablesWritesBoth() {
        var animals = orm().entity(JoinedAnimal.class);
        var cat = (JoinedCat) animals.getById(1);
        assertEquals(List.of(BASE_NAME, CAT), statements(() -> animals.update(new JoinedCat(cat.id(), "Shadow", false))));
        assertEquals(new JoinedCat(1, "Shadow", false), animals.getById(1));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void anotherSubtypeThanTheOneReadMovesTheRow() {
        var animals = orm().entity(JoinedAnimal.class);
        var dog = (JoinedDog) animals.getById(3);
        assertEquals(List.of(
                BASE,
                CAT,
                "DELETE FROM joined_dog WHERE id = ?",
                "INSERT INTO joined_cat (id, indoor) VALUES (?, ?)"),
                statements(() -> animals.update(new JoinedCat(dog.id(), dog.name(), true))));
        assertEquals(new JoinedCat(3, "Rex", true), animals.getById(3));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void entityThatWasNotReadWritesBothTables() {
        var animals = orm().entity(JoinedAnimal.class);
        assertEquals(List.of(BASE, CAT), statements(() -> animals.update(new JoinedCat(1, "Shadow", false))));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void uncheckedEntityWritesBothTables() {
        var animals = orm().entity(UncheckedJoinedAnimal.class);
        var cat = animals.getById(1);
        assertEquals(List.of(BASE, CAT), statements(() -> animals.update(cat)));
    }

    // One entity whose tables are written in full.

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void entityModeWritesTheChangedTablesInFull() {
        var animals = orm().entity(FullVersionedJoinedAnimal.class);
        var cat = (FullVersionedJoinedCat) animals.getById(1);
        assertEquals(List.of(VERSIONED_BASE, VERSIONED_CAT), statements(() -> animals.update(
                new FullVersionedJoinedCat(cat.id(), "Shadow", cat.indoor(), 8, cat.version()))));
        assertEquals(new FullVersionedJoinedCat(1, "Shadow", true, 8, 1), animals.getById(1));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void entityModeWritesOnlyTheTableThatChanged() {
        var animals = orm().entity(FullJoinedAnimal.class);
        var cat = (FullJoinedCat) animals.getById(1);
        assertEquals(List.of(BASE), statements(() -> animals.update(
                new FullJoinedCat(cat.id(), "Shadow", cat.indoor()))));
        var renamed = (FullJoinedCat) animals.getById(1);
        assertEquals(List.of(CAT), statements(() -> animals.update(
                new FullJoinedCat(renamed.id(), renamed.name(), false))));
        assertEquals(new FullJoinedCat(1, "Shadow", false), animals.getById(1));
    }

    // The version is in the base table and guards the whole entity.

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void changeOfAnExtensionColumnIncrementsTheVersion() {
        var animals = orm().entity(VersionedJoinedAnimal.class);
        var cat = (VersionedJoinedCat) animals.getById(1);
        assertEquals(List.of(VERSION, "UPDATE versioned_joined_cat SET lives = ? WHERE id = ?"),
                statements(() -> animals.update(
                        new VersionedJoinedCat(cat.id(), cat.name(), cat.indoor(), 8, cat.version()))));
        assertEquals(new VersionedJoinedCat(1, "Whiskers", true, 8, 1), animals.getById(1));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void entityModeIncrementsTheVersionForAChangeOfAnExtensionColumn() {
        var animals = orm().entity(FullVersionedJoinedAnimal.class);
        var cat = (FullVersionedJoinedCat) animals.getById(1);
        assertEquals(List.of(VERSIONED_BASE, VERSIONED_CAT), statements(() -> animals.update(
                new FullVersionedJoinedCat(cat.id(), cat.name(), cat.indoor(), 8, cat.version()))));
        assertEquals(new FullVersionedJoinedCat(1, "Whiskers", true, 8, 1), animals.getById(1));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void staleVersionFailsTheOptimisticLock() {
        var animals = orm().entity(VersionedJoinedAnimal.class);
        var cat = (VersionedJoinedCat) animals.getById(1);
        execute("UPDATE versioned_joined_animal SET version = 5 WHERE id = 1");
        assertThrows(OptimisticLockException.class, () -> animals.update(
                new VersionedJoinedCat(cat.id(), cat.name(), cat.indoor(), 8, cat.version())));
    }

    @Test
    void staleVersionFailsTheOptimisticLockWithoutObservedState() {
        var animals = orm().entity(VersionedJoinedAnimal.class);
        assertThrows(OptimisticLockException.class,
                () -> animals.update(new VersionedJoinedCat(1, "Whiskers", true, 8, 5)));
    }

    // A row that is gone.

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void missingBaseRowIsReported() {
        var animals = orm().entity(JoinedAnimal.class);
        var cat = (JoinedCat) animals.getById(2);
        execute("DELETE FROM joined_cat WHERE id = 2");
        execute("DELETE FROM joined_animal WHERE id = 2");
        assertThrows(UnexpectedRowCountException.class,
                () -> animals.update(new JoinedCat(cat.id(), "Shadow", cat.indoor())));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void missingExtensionRowIsReported() {
        var animals = orm().entity(JoinedAnimal.class);
        var cat = (JoinedCat) animals.getById(2);
        execute("DELETE FROM joined_cat WHERE id = 2");
        assertThrows(UnexpectedRowCountException.class,
                () -> animals.update(new JoinedCat(cat.id(), cat.name(), true)));
    }

    // Batches.

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void batchWritesTheTablesEachEntityChanged() {
        var animals = orm().entity(JoinedAnimal.class);
        var whiskers = (JoinedCat) animals.getById(1);
        var luna = (JoinedCat) animals.getById(2);
        var rex = (JoinedDog) animals.getById(3);
        assertEquals(List.of(BASE_NAME, DOG), statements(() -> animals.update(List.of(
                new JoinedCat(whiskers.id(), "Shadow", whiskers.indoor()),
                luna,
                new JoinedDog(rex.id(), rex.name(), 12)))));
        assertEquals(new JoinedCat(1, "Shadow", true), animals.getById(1));
        assertEquals(new JoinedCat(2, "Luna", false), animals.getById(2));
        assertEquals(new JoinedDog(3, "Rex", 12), animals.getById(3));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void batchOfUnchangedEntitiesWritesNothing() {
        var animals = orm().entity(JoinedAnimal.class);
        var whiskers = animals.getById(1);
        var rex = animals.getById(3);
        assertEquals(List.of(), statements(() -> animals.update(List.of(whiskers, rex))));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void batchOfChangesInTheExtensionTablesIncrementsTheVersions() {
        var animals = orm().entity(VersionedJoinedAnimal.class);
        var whiskers = (VersionedJoinedCat) animals.getById(1);
        var luna = (VersionedJoinedCat) animals.getById(2);
        var rex = (VersionedJoinedDog) animals.getById(3);
        assertEquals(List.of(
                VERSION,
                CAT.replace("joined_cat", "versioned_joined_cat"),
                VERSION,
                "UPDATE versioned_joined_dog SET weight = ? WHERE id = ?"),
                statements(() -> animals.update(List.of(
                        new VersionedJoinedCat(whiskers.id(), whiskers.name(), false, 9, whiskers.version()),
                        new VersionedJoinedCat(luna.id(), luna.name(), true, 7, luna.version()),
                        new VersionedJoinedDog(rex.id(), rex.name(), 12, rex.version())))));
        assertEquals(new VersionedJoinedCat(1, "Whiskers", false, 9, 1), animals.getById(1));
        assertEquals(new VersionedJoinedCat(2, "Luna", true, 7, 1), animals.getById(2));
        assertEquals(new VersionedJoinedDog(3, "Rex", 12, 1), animals.getById(3));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void entityModeBatchOfOneChangeAcrossSubtypesWritesEachExtensionTable() {
        var animals = orm().entity(FullVersionedJoinedAnimal.class);
        var whiskers = (FullVersionedJoinedCat) animals.getById(1);
        var rex = (FullVersionedJoinedDog) animals.getById(3);
        assertEquals(List.of(
                VERSIONED_BASE,
                VERSIONED_CAT,
                "UPDATE versioned_joined_dog SET weight = ? WHERE id = ?"),
                statements(() -> animals.update(List.of(
                        new FullVersionedJoinedCat(whiskers.id(), whiskers.name(), false, 9, whiskers.version()),
                        new FullVersionedJoinedDog(rex.id(), rex.name(), 12, rex.version())))));
        assertEquals(new FullVersionedJoinedCat(1, "Whiskers", false, 9, 1), animals.getById(1));
        assertEquals(new FullVersionedJoinedDog(3, "Rex", 12, 1), animals.getById(3));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void batchPastTheNumberOfCombinationsWritesBothTables() {
        var animals = ORMTemplate.of(dataSource, StormConfig.of(Map.of(UPDATE_MAX_SHAPES, "1")))
                .entity(JoinedAnimal.class);
        var whiskers = (JoinedCat) animals.getById(1);
        var luna = (JoinedCat) animals.getById(2);
        var rex = (JoinedDog) animals.getById(3);
        assertEquals(List.of(BASE, CAT, DOG), statements(() -> animals.update(List.of(
                new JoinedCat(whiskers.id(), "Shadow", whiskers.indoor()),
                new JoinedDog(rex.id(), rex.name(), 12),
                luna))));
        assertEquals(new JoinedCat(1, "Shadow", true), animals.getById(1));
        assertEquals(new JoinedDog(3, "Rex", 12), animals.getById(3));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void batchOfEntitiesThatWereNotReadWritesBothTables() {
        var animals = orm().entity(JoinedAnimal.class);
        assertEquals(List.of(BASE, CAT, DOG), statements(() -> animals.update(List.of(
                new JoinedCat(1, "Shadow", false),
                new JoinedDog(3, "Bruno", 12)))));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void batchWithAStaleVersionFailsTheOptimisticLock() {
        var animals = orm().entity(VersionedJoinedAnimal.class);
        var whiskers = (VersionedJoinedCat) animals.getById(1);
        var luna = (VersionedJoinedCat) animals.getById(2);
        execute("UPDATE versioned_joined_animal SET version = 5 WHERE id = 2");
        assertThrows(OptimisticLockException.class, () -> animals.update(List.of(
                new VersionedJoinedCat(whiskers.id(), whiskers.name(), whiskers.indoor(), 8, whiskers.version()),
                new VersionedJoinedCat(luna.id(), luna.name(), luna.indoor(), 6, luna.version()))));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void batchWithAMissingExtensionRowIsReported() {
        var animals = orm().entity(JoinedAnimal.class);
        var whiskers = (JoinedCat) animals.getById(1);
        var luna = (JoinedCat) animals.getById(2);
        execute("DELETE FROM joined_cat WHERE id = 2");
        assertThrows(UnexpectedRowCountException.class, () -> animals.update(List.of(
                new JoinedCat(whiskers.id(), whiskers.name(), false),
                new JoinedCat(luna.id(), luna.name(), true))));
    }
}
