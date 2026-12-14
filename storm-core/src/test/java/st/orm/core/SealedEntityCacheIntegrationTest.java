package st.orm.core;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.transaction.annotation.Isolation.REPEATABLE_READ;
import static org.springframework.transaction.annotation.Propagation.REQUIRED;
import static st.orm.Operator.EQUALS;
import static st.orm.UpdateMode.FIELD;
import static st.orm.UpdateMode.OFF;
import static st.orm.core.template.SqlInterceptor.observe;
import static st.orm.core.template.TemplateString.raw;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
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
import st.orm.FK;
import st.orm.Metamodel;
import st.orm.OptimisticLockException;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.Version;
import st.orm.core.model.City;
import st.orm.core.model.polymorphic.Animal;
import st.orm.core.model.polymorphic.Cat;
import st.orm.core.model.polymorphic.Checkup;
import st.orm.core.model.polymorphic.Dog;
import st.orm.core.model.polymorphic.JoinedAnimal;
import st.orm.core.model.polymorphic.JoinedCat;
import st.orm.core.model.polymorphic.JoinedDog;
import st.orm.core.model.polymorphic.Treatment;
import st.orm.core.repository.impl.EntityRepositoryImpl;
import st.orm.core.spi.CacheRetention;
import st.orm.core.spi.EntityCache;
import st.orm.core.spi.JdbcTransactionContext;
import st.orm.core.spi.RowIdentity;
import st.orm.core.template.ORMTemplate;

/**
 * A sealed entity is read as one of its subtypes and written through the repository of its sealed type. Both sides
 * keep the state of a row under the sealed type, so a write evicts the entity it wrote and the dirty check finds the
 * state the entity was read with.
 */
@SuppressWarnings("ALL")
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class SealedEntityCacheIntegrationTest {

    private static final String FULL_ANIMAL_UPDATE =
            "UPDATE animal SET dtype = ?, name = ?, indoor = ?, weight = ? WHERE id = ?";

    @Autowired
    private DataSource dataSource;

    @DynamicUpdate(FIELD)
    @Discriminator
    @DbTable("animal")
    public sealed interface FieldAnimal extends Entity<Integer> permits FieldCat, FieldDog {
    }

    @Discriminator("Cat")
    public record FieldCat(@PK Integer id, String name, boolean indoor) implements FieldAnimal {
    }

    @Discriminator("Dog")
    public record FieldDog(@PK Integer id, String name, int weight) implements FieldAnimal {
    }

    public record Name(String name) {
    }

    @Discriminator
    @DbTable("animal")
    public sealed interface NamedAnimal extends Entity<Integer> permits NamedCat, NamedDog {
    }

    @Discriminator("Cat")
    public record NamedCat(@PK Integer id, Name name, boolean indoor) implements NamedAnimal {
    }

    @Discriminator("Dog")
    public record NamedDog(@PK Integer id, Name name, int weight) implements NamedAnimal {
    }

    @Discriminator
    @DbTable("versioned_animal")
    public sealed interface VersionedAnimal extends Entity<Integer> permits VersionedCat, VersionedDog {
    }

    @Discriminator("Cat")
    public record VersionedCat(@PK Integer id, String name, boolean indoor, @Version int version)
            implements VersionedAnimal {
    }

    @Discriminator("Dog")
    public record VersionedDog(@PK Integer id, String name, int weight, @Version int version)
            implements VersionedAnimal {
    }

    @DynamicUpdate(FIELD)
    @Discriminator
    @DbTable("versioned_animal")
    public sealed interface FieldVersionedAnimal extends Entity<Integer>
            permits FieldVersionedCat, FieldVersionedDog {
    }

    @Discriminator("Cat")
    public record FieldVersionedCat(@PK Integer id, String name, boolean indoor, @Version int version)
            implements FieldVersionedAnimal {
    }

    @Discriminator("Dog")
    public record FieldVersionedDog(@PK Integer id, String name, int weight, @Version int version)
            implements FieldVersionedAnimal {
    }

    @DbTable("adoption")
    public record CatAdoption(@PK Integer id, @FK Cat animal) implements Entity<Integer> {
    }

    @DynamicUpdate(OFF)
    @DbTable("animal")
    public record UncheckedAnimal(@PK Integer id, String name) implements Entity<Integer> {
    }

    @DbTable("adoption")
    public record UncheckedAdoption(@PK Integer id, @FK UncheckedAnimal animal) implements Entity<Integer> {
    }

    /** Exposes the entity cache the repository of a subtype works with. */
    private static final class CatRepository extends EntityRepositoryImpl<Cat, Integer> {

        CatRepository(ORMTemplate orm) {
            super(orm, orm.entity(Cat.class).model());
        }

        EntityCache<Cat, Integer> cache() {
            return entityCache().orElseThrow();
        }
    }

    private List<String> statements(Runnable action) {
        var statements = new ArrayList<String>();
        observe(sql -> statements.add(sql.statement().replaceAll("\\s+", " ")), action::run);
        return statements;
    }

    // The type a row is kept under.

    @Test
    void entityTypeOfSubtypeIsItsSealedType() {
        assertSame(Animal.class, RowIdentity.entityType(Cat.class));
        assertSame(JoinedAnimal.class, RowIdentity.entityType(JoinedDog.class));
    }

    @Test
    void entityTypeOfSealedTypeAndOfPlainEntityIsItself() {
        assertSame(Animal.class, RowIdentity.entityType(Animal.class));
        assertSame(City.class, RowIdentity.entityType(City.class));
    }

    @Test
    void onlyASubtypeOfASealedEntityIsASealedSubtype() {
        assertTrue(RowIdentity.isSealedSubtype(Cat.class));
        assertFalse(RowIdentity.isSealedSubtype(Animal.class));
        assertFalse(RowIdentity.isSealedSubtype(City.class));
    }

    @Test
    void requireEntityTypeAcceptsTheTypeARowIsKeptUnder() {
        assertDoesNotThrow(() -> RowIdentity.requireEntityType(Animal.class));
        assertDoesNotThrow(() -> RowIdentity.requireEntityType(City.class));
    }

    @Test
    void requireEntityTypeRefusesASubtype() {
        var exception = assertThrows(IllegalArgumentException.class, () -> RowIdentity.requireEntityType(Cat.class));
        assertEquals("The rows of %s are kept under its sealed type %s; resolve the type with RowIdentity.entityType first."
                .formatted(Cat.class.getName(), Animal.class.getName()), exception.getMessage());
    }

    @Test
    void transactionContextRefusesTheCacheOfASubtype() {
        var context = new JdbcTransactionContext();
        assertThrows(IllegalArgumentException.class, () -> context.entityCache(Cat.class, CacheRetention.DEFAULT));
        assertThrows(IllegalArgumentException.class, () -> context.getEntityCache(Cat.class));
        assertThrows(IllegalArgumentException.class, () -> context.findEntityCache(Cat.class));
        // The sealed type is accepted, and fails on the transaction this context has not begun.
        assertThrows(IllegalStateException.class, () -> context.getEntityCache(Animal.class));
    }

    // Reading after a write, where the transaction returns the instances it holds.

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void joinedUpdateIsReadBack() {
        var animals = ORMTemplate.of(dataSource).entity(JoinedAnimal.class);
        assertEquals(new JoinedCat(1, "Whiskers", true), animals.getById(1));
        animals.update(new JoinedCat(1, "Shadow", false));
        assertEquals(new JoinedCat(1, "Shadow", false), animals.getById(1));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void joinedBatchUpdateIsReadBack() {
        var animals = ORMTemplate.of(dataSource).entity(JoinedAnimal.class);
        assertEquals(new JoinedCat(1, "Whiskers", true), animals.getById(1));
        assertEquals(new JoinedDog(3, "Rex", 30), animals.getById(3));
        animals.update(List.of(new JoinedCat(1, "Shadow", false), new JoinedDog(3, "Bruno", 12)));
        assertEquals(new JoinedCat(1, "Shadow", false), animals.getById(1));
        assertEquals(new JoinedDog(3, "Bruno", 12), animals.getById(3));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void joinedTypeChangeAndBackReadsTheLastSubtypeWritten() {
        var animals = ORMTemplate.of(dataSource).entity(JoinedAnimal.class);
        assertEquals(new JoinedDog(3, "Rex", 30), animals.getById(3));
        animals.update(new JoinedCat(3, "Rex", true));
        assertEquals(new JoinedCat(3, "Rex", true), animals.getById(3));
        animals.update(new JoinedDog(3, "Bruno", 12));
        assertEquals(new JoinedDog(3, "Bruno", 12), animals.getById(3));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void joinedReadIsServedFromTheCache() {
        var animals = ORMTemplate.of(dataSource).entity(JoinedAnimal.class);
        var animal = animals.getById(1);
        assertEquals(List.of(), statements(() -> assertSame(animal, animals.getById(1))));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void singleTableUpdateIsReadBack() {
        var animals = ORMTemplate.of(dataSource).entity(Animal.class);
        assertEquals(new Cat(1, "Whiskers", true), animals.getById(1));
        animals.update(new Cat(1, "Shadow", false));
        assertEquals(new Cat(1, "Shadow", false), animals.getById(1));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void singleTableBatchUpdateIsReadBack() {
        var animals = ORMTemplate.of(dataSource).entity(Animal.class);
        assertEquals(new Cat(1, "Whiskers", true), animals.getById(1));
        assertEquals(new Dog(3, "Rex", 30), animals.getById(3));
        animals.update(List.of(new Cat(1, "Shadow", false), new Dog(3, "Bruno", 12)));
        assertEquals(new Cat(1, "Shadow", false), animals.getById(1));
        assertEquals(new Dog(3, "Bruno", 12), animals.getById(3));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void singleTableTypeChangeAndBackReadsTheLastSubtypeWritten() {
        var animals = ORMTemplate.of(dataSource).entity(Animal.class);
        assertEquals(new Dog(3, "Rex", 30), animals.getById(3));
        animals.update(new Cat(3, "Rex", true));
        assertEquals(new Cat(3, "Rex", true), animals.getById(3));
        animals.update(new Dog(3, "Bruno", 12));
        assertEquals(new Dog(3, "Bruno", 12), animals.getById(3));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void templateNamingTheSealedTypeIsReadBack() {
        var orm = ORMTemplate.of(dataSource);
        var animals = orm.entity(Animal.class);
        assertEquals(new Cat(1, "Whiskers", true), animals.getById(1));
        orm.query(raw("UPDATE \0 SET name = 'Shadow' WHERE id = 1", Animal.class)).executeUpdate();
        assertEquals(new Cat(1, "Shadow", true), animals.getById(1));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void updateBuilderOfASubtypeIsReadBack() {
        var orm = ORMTemplate.of(dataSource);
        var animals = orm.entity(Animal.class);
        assertEquals(new Cat(1, "Whiskers", true), animals.getById(1));
        orm.entity(Cat.class).update()
                .set(Metamodel.of(Cat.class, "name"), "Shadow")
                .where(Metamodel.of(Cat.class, "id"), EQUALS, 1)
                .executeUpdate();
        assertEquals(new Cat(1, "Shadow", true), animals.getById(1));
    }

    // The repository of a subtype, which shares the cache of its sealed type.

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void subtypeRepositoryUpdateIsReadBackThroughTheSealedType() {
        var orm = ORMTemplate.of(dataSource);
        var animals = orm.entity(Animal.class);
        assertEquals(new Cat(1, "Whiskers", true), animals.getById(1));
        orm.entity(Cat.class).update(new Cat(1, "Shadow", false));
        assertEquals(new Cat(1, "Shadow", false), animals.getById(1));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void subtypeRepositoryReadsTheInstanceTheSealedTypeRead() {
        var orm = ORMTemplate.of(dataSource);
        var animal = orm.entity(Animal.class).getById(1);
        var cats = orm.entity(Cat.class);
        assertEquals(List.of(), statements(() -> assertSame(animal, cats.getById(1))));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void subtypeRepositoryDoesNotReadARowOfAnotherSubtype() {
        var orm = ORMTemplate.of(dataSource);
        assertInstanceOf(Dog.class, orm.entity(Animal.class).getById(3));
        assertEquals(Optional.empty(), orm.entity(Cat.class).findById(3));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void subtypeRepositoryCachesTheInstanceTheSealedTypeReads() {
        var orm = ORMTemplate.of(dataSource);
        var cat = new Cat(1, "Whiskers", true);
        assertSame(cat, new CatRepository(orm).cache().intern(cat));
        var animals = orm.entity(Animal.class);
        assertEquals(List.of(), statements(() -> assertSame(cat, animals.getById(1))));
    }

    @Test
    void subtypeRepositoryUpdateOfTheInstanceTheSealedTypeReadIsSuppressed() {
        var orm = ORMTemplate.of(dataSource);
        var cat = (Cat) orm.entity(Animal.class).getById(1);
        var cats = orm.entity(Cat.class);
        assertEquals(List.of(), statements(() -> cats.update(cat)));
    }

    // A row the transaction holds as another subtype than the one it is read as.

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void rowCachedAsAnotherSubtypeIsReadFromItsColumns() {
        var orm = ORMTemplate.of(dataSource);
        var animals = orm.entity(Animal.class);
        assertEquals(new Dog(3, "Rex", 30), animals.getById(3));
        // A write Storm does not see leaves the Dog in the cache.
        new JdbcTemplate(dataSource).update("UPDATE animal SET dtype = 'Cat', indoor = true, weight = NULL WHERE id = 3");
        var cats = orm.entity(Cat.class).select().getResultList();
        assertTrue(cats.contains(new Cat(3, "Rex", true)), cats.toString());
        assertTrue(animals.select().getResultList().contains(new Cat(3, "Rex", true)));
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void nestedRowCachedAsAnotherSubtypeIsReadFromItsColumns() {
        var orm = ORMTemplate.of(dataSource);
        var adoptions = orm.entity(CatAdoption.class);
        // The adoption with id 2 is of a Dog, which does not read as the Cat the field declares.
        var cold = assertThrows(PersistenceException.class, () -> adoptions.getById(2));
        assertEquals(new Dog(3, "Rex", 30), orm.entity(Animal.class).getById(3));
        var warm = assertThrows(PersistenceException.class, () -> adoptions.getById(2));
        assertEquals(cold.getMessage(), warm.getMessage());
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void nestedRowOfTheSubtypeIsTheInstanceTheSealedTypeRead() {
        var orm = ORMTemplate.of(dataSource);
        var cat = orm.entity(Animal.class).getById(1);
        assertSame(cat, orm.entity(CatAdoption.class).getById(1).animal());
    }

    @Transactional(propagation = REQUIRED, isolation = REPEATABLE_READ)
    @Test
    void entityOutsideAHierarchyIsTheInstanceTheTransactionHolds() {
        var cities = ORMTemplate.of(dataSource).entity(City.class);
        var first = cities.select().getResultList();
        var second = cities.select().getResultList();
        assertEquals(first.size(), second.size());
        for (int i = 0; i < first.size(); i++) {
            assertSame(first.get(i), second.get(i));
        }
    }

    @Test
    void nestedEntityThatIsNotDirtyCheckedIsNotCachedBelowRepeatableRead() {
        var orm = ORMTemplate.of(dataSource);
        var adoption = orm.entity(UncheckedAdoption.class).getById(1);
        assertEquals(new UncheckedAnimal(1, "Whiskers"), adoption.animal());
        var ref = orm.ref(UncheckedAnimal.class, 1);
        assertEquals(1, statements(ref::fetch).size());
    }

    // References, which resolve from the cache at any isolation level.

    @Test
    void refOfTheSealedTypeResolvesToTheInstanceThatWasRead() {
        var orm = ORMTemplate.of(dataSource);
        var animal = orm.entity(Animal.class).getById(1);
        var ref = orm.ref(Animal.class, 1);
        assertEquals(List.of(), statements(() -> assertSame(animal, ref.fetch())));
    }

    @Test
    void refOfASubtypeResolvesToTheInstanceThatWasRead() {
        var orm = ORMTemplate.of(dataSource);
        var animal = orm.entity(Animal.class).getById(1);
        var ref = orm.ref(Cat.class, 1);
        assertEquals(List.of(), statements(() -> assertSame(animal, ref.fetch())));
    }

    @Test
    void refOfAnotherSubtypeThanTheRowIsNotServedFromTheCache() {
        var orm = ORMTemplate.of(dataSource);
        assertInstanceOf(Dog.class, orm.entity(Animal.class).getById(3));
        var ref = orm.ref(Cat.class, 3);
        assertThrows(PersistenceException.class, ref::fetch);
    }

    // The dirty check of a single-table entity.

    @Test
    void singleTableUpdateOfTheInstanceThatWasReadIsSuppressed() {
        var animals = ORMTemplate.of(dataSource).entity(Animal.class);
        var animal = animals.getById(1);
        assertEquals(List.of(), statements(() -> animals.update(animal)));
    }

    @Test
    void singleTableUpdateOfAnUnchangedCopyIsSuppressed() {
        var animals = ORMTemplate.of(dataSource).entity(Animal.class);
        var dog = (Dog) animals.getById(3);
        assertEquals(List.of(), statements(() -> animals.update(new Dog(dog.id(), dog.name(), dog.weight()))));
    }

    @Test
    void singleTableUpdateOfAChangeWritesTheRow() {
        var animals = ORMTemplate.of(dataSource).entity(Animal.class);
        var cat = (Cat) animals.getById(1);
        assertEquals(List.of(FULL_ANIMAL_UPDATE),
                statements(() -> animals.update(new Cat(cat.id(), "Shadow", cat.indoor()))));
        assertEquals(new Cat(1, "Shadow", true), animals.getById(1));
    }

    @Test
    void singleTableUpdateAsAnotherSubtypeWritesTheRow() {
        var animals = ORMTemplate.of(dataSource).entity(Animal.class);
        var dog = (Dog) animals.getById(3);
        assertEquals(List.of(FULL_ANIMAL_UPDATE),
                statements(() -> animals.update(new Cat(dog.id(), dog.name(), true))));
        assertEquals(new Cat(3, "Rex", true), animals.getById(3));
    }

    @Test
    void singleTableEntityWithForeignKeysIsDirtyChecked() {
        var treatments = ORMTemplate.of(dataSource).entity(Treatment.class);
        var checkup = (Checkup) treatments.getById(1);
        assertEquals(List.of(), statements(() -> treatments.update(
                new Checkup(checkup.id(), checkup.pet(), checkup.treatmentDate(), checkup.vet(), checkup.notes()))));
        var statements = statements(() -> treatments.update(
                new Checkup(checkup.id(), checkup.pet(), LocalDate.of(2024, 5, 14), checkup.vet(), checkup.notes())));
        assertEquals(1, statements.size());
        assertTrue(statements.getFirst().startsWith("UPDATE treatment SET "), statements.getFirst());
        assertEquals(LocalDate.of(2024, 5, 14), treatments.getById(1).treatmentDate());
    }

    @Test
    void singleTableEntityWithAnInlineRecordIsDirtyChecked() {
        var animals = ORMTemplate.of(dataSource).entity(NamedAnimal.class);
        var cat = (NamedCat) animals.getById(1);
        assertEquals(List.of(), statements(() -> animals.update(new NamedCat(cat.id(), cat.name(), cat.indoor()))));
        var dog = (NamedDog) animals.getById(3);
        assertEquals(List.of(FULL_ANIMAL_UPDATE),
                statements(() -> animals.update(new NamedDog(dog.id(), new Name("Bruno"), dog.weight()))));
        assertEquals(new NamedDog(3, new Name("Bruno"), 30), animals.getById(3));
    }

    // Upsert, which routes an entity with a primary key to the update.

    @Test
    void upsertOfTheInstanceThatWasReadIsSuppressed() {
        var animals = ORMTemplate.of(dataSource).entity(Animal.class);
        var animal = animals.getById(1);
        assertEquals(List.of(), statements(() -> animals.upsert(animal)));
    }

    // The version of a single-table entity.

    @Test
    void versionedUpdateIncrementsTheVersionAndRefusesAStaleOne() {
        var animals = ORMTemplate.of(dataSource).entity(VersionedAnimal.class);
        var cat = (VersionedCat) animals.getById(1);
        assertEquals(List.of(), statements(() -> animals.update(
                new VersionedCat(cat.id(), cat.name(), cat.indoor(), cat.version()))));
        animals.update(new VersionedCat(cat.id(), "Shadow", cat.indoor(), cat.version()));
        assertEquals(new VersionedCat(1, "Shadow", true, cat.version() + 1), animals.getById(1));
        assertThrows(OptimisticLockException.class,
                () -> animals.update(new VersionedCat(cat.id(), "Misty", cat.indoor(), cat.version())));
    }

    @Test
    void fieldModeVersionedUpdateWritesTheChangedColumnAndTheVersion() {
        var animals = ORMTemplate.of(dataSource).entity(FieldVersionedAnimal.class);
        var dog = (FieldVersionedDog) animals.getById(2);
        var statements = statements(() -> animals.update(
                new FieldVersionedDog(dog.id(), "Bruno", dog.weight(), dog.version())));
        assertEquals(1, statements.size());
        assertTrue(statements.getFirst().startsWith("UPDATE versioned_animal SET name = ?, version = "),
                statements.getFirst());
        assertEquals(new FieldVersionedDog(2, "Bruno", 30, dog.version() + 1), animals.getById(2));
        assertThrows(OptimisticLockException.class,
                () -> animals.update(new FieldVersionedDog(dog.id(), "Buddy", dog.weight(), dog.version())));
    }

    // Field mode, configured on the sealed type.

    @Test
    void fieldModeWritesTheChangedColumnOfTheSubtypeThatRootsIt() {
        var animals = ORMTemplate.of(dataSource).entity(FieldAnimal.class);
        var cat = (FieldCat) animals.getById(1);
        assertEquals(List.of("UPDATE animal SET name = ? WHERE id = ?"),
                statements(() -> animals.update(new FieldCat(cat.id(), "Shadow", cat.indoor()))));
        assertEquals(new FieldCat(1, "Shadow", true), animals.getById(1));
    }

    @Test
    void fieldModeWritesTheChangedColumnOfAnotherSubtype() {
        var animals = ORMTemplate.of(dataSource).entity(FieldAnimal.class);
        var dog = (FieldDog) animals.getById(3);
        assertEquals(List.of("UPDATE animal SET name = ? WHERE id = ?"),
                statements(() -> animals.update(new FieldDog(dog.id(), "Bruno", dog.weight()))));
        var renamed = (FieldDog) animals.getById(3);
        assertEquals(List.of("UPDATE animal SET weight = ? WHERE id = ?"),
                statements(() -> animals.update(new FieldDog(renamed.id(), renamed.name(), 12))));
        assertEquals(new FieldDog(3, "Bruno", 12), animals.getById(3));
    }

    @Test
    void fieldModeSuppressesAnUnchangedUpdate() {
        var animals = ORMTemplate.of(dataSource).entity(FieldAnimal.class);
        var dog = (FieldDog) animals.getById(3);
        assertEquals(List.of(), statements(() -> animals.update(new FieldDog(dog.id(), dog.name(), dog.weight()))));
    }

    @Test
    void fieldModeWritesTheRowOfAnotherSubtype() {
        var animals = ORMTemplate.of(dataSource).entity(FieldAnimal.class);
        var dog = (FieldDog) animals.getById(3);
        assertEquals(List.of(FULL_ANIMAL_UPDATE),
                statements(() -> animals.update(new FieldCat(dog.id(), dog.name(), true))));
        assertEquals(new FieldCat(3, "Rex", true), animals.getById(3));
    }

    // Joined Table is not dirty-checked.

    @Test
    void joinedUpdateOfTheInstanceThatWasReadWritesBothTables() {
        var animals = ORMTemplate.of(dataSource).entity(JoinedAnimal.class);
        var animal = animals.getById(1);
        assertEquals(List.of(
                "UPDATE joined_animal SET dtype = ?, name = ? WHERE id = ?",
                "UPDATE joined_cat SET indoor = ? WHERE id = ?"), statements(() -> animals.update(animal)));
    }
}
