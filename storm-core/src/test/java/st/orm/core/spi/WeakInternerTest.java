package st.orm.core.spi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import st.orm.Data;
import st.orm.Entity;
import st.orm.PK;
import st.orm.Ref;

/**
 * Tests for {@link WeakInterner}.
 */
public class WeakInternerTest {

    // Simple entity for testing.
    record TestEntity(@PK Integer id, String name) implements Entity<Integer> {}

    // A non-entity record for testing.
    record SimpleData(String value) {}

    @Test
    public void testInternNonEntityReturnsCanonicalInstance() {
        WeakInterner interner = new WeakInterner();
        SimpleData data1 = new SimpleData("hello");
        SimpleData data2 = new SimpleData("hello");

        SimpleData interned1 = interner.intern(data1);
        SimpleData interned2 = interner.intern(data2);
        assertSame(interned1, interned2, "Should return the same canonical instance for equal objects");
    }

    @Test
    public void testInternEntityReturnsCanonicalInstance() {
        WeakInterner interner = new WeakInterner();
        TestEntity entity1 = new TestEntity(1, "Alice");
        TestEntity entity2 = new TestEntity(1, "Alice");

        TestEntity interned1 = interner.intern(entity1);
        TestEntity interned2 = interner.intern(entity2);
        assertSame(interned1, interned2, "Should return the same canonical instance for equal entities");
    }

    @Test
    public void testInternEntityDifferentPrimaryKeyReturnsDifferentInstances() {
        WeakInterner interner = new WeakInterner();
        TestEntity entity1 = new TestEntity(1, "Alice");
        TestEntity entity2 = new TestEntity(2, "Bob");

        TestEntity interned1 = interner.intern(entity1);
        TestEntity interned2 = interner.intern(entity2);
        assertSame(entity1, interned1);
        assertSame(entity2, interned2);
    }

    @Test
    public void testInternEntitySamePkReturnsCachedInstance() {
        WeakInterner interner = new WeakInterner();
        TestEntity entity1 = new TestEntity(1, "Alice");
        TestEntity entity2 = new TestEntity(1, "Updated Alice");

        TestEntity interned1 = interner.intern(entity1);
        assertSame(entity1, interned1);
        // entity2 has the same PK, so the interner returns the existing cached instance.
        TestEntity interned2 = interner.intern(entity2);
        assertSame(entity1, interned2, "Should return cached entity for same PK");
    }

    @Test
    public void testInternNullThrowsException() {
        WeakInterner interner = new WeakInterner();
        assertThrows(NullPointerException.class, () -> interner.intern(null));
    }

    @Test
    public void testGetEntityByTypeAndPk() {
        WeakInterner interner = new WeakInterner();
        TestEntity entity = new TestEntity(1, "Alice");
        interner.intern(entity);

        TestEntity cached = interner.get(TestEntity.class, 1);
        assertNotNull(cached, "Should find cached entity");
        assertSame(entity, cached);
    }

    @Test
    public void testInternEntityByGivenPk() {
        WeakInterner interner = new WeakInterner();
        TestEntity first = new TestEntity(1, "Alice");
        assertSame(first, interner.intern(first, 1));
        assertSame(first, interner.intern(new TestEntity(1, "Bob"), 1));
        assertSame(first, interner.intern(new TestEntity(1, "Carol")));
    }

    @Test
    public void testGetEntityReturnsNullWhenNotCached() {
        WeakInterner interner = new WeakInterner();
        TestEntity cached = interner.get(TestEntity.class, 999);
        assertNull(cached, "Should return null when entity is not cached");
    }

    @Test
    public void testInternDifferentNonEntityValues() {
        WeakInterner interner = new WeakInterner();
        SimpleData data1 = new SimpleData("hello");
        SimpleData data2 = new SimpleData("world");

        SimpleData interned1 = interner.intern(data1);
        SimpleData interned2 = interner.intern(data2);
        assertSame(data1, interned1);
        assertSame(data2, interned2);
    }

    @Test
    public void testInternStringReturnsCanonicalInstance() {
        WeakInterner interner = new WeakInterner();
        // Use new String() to avoid the JVM string pool.
        String string1 = new String("test");
        String string2 = new String("test");

        String interned1 = interner.intern(string1);
        String interned2 = interner.intern(string2);
        assertSame(interned1, interned2, "Should intern equal strings to the same instance");
    }

    @Test
    public void testInternMultipleEntitiesDifferentTypes() {
        // Test entity of another type.
        record OtherEntity(@PK Integer id, String label) implements Entity<Integer> {}

        WeakInterner interner = new WeakInterner();
        TestEntity testEntity = new TestEntity(1, "Alice");
        OtherEntity otherEntity = new OtherEntity(1, "Other");

        TestEntity internedTest = interner.intern(testEntity);
        OtherEntity internedOther = interner.intern(otherEntity);
        assertSame(testEntity, internedTest);
        assertSame(otherEntity, internedOther);
    }

    @Test
    public void testGetEntityForDifferentTypeReturnsNull() {
        record OtherEntity(@PK Integer id, String label) implements Entity<Integer> {}

        WeakInterner interner = new WeakInterner();
        TestEntity entity = new TestEntity(1, "Alice");
        interner.intern(entity);

        // Looking up with a different entity type but same PK should return null
        // because the Ref includes the entity type.
        OtherEntity result = interner.get(OtherEntity.class, 1);
        assertNull(result, "Should return null when looking up different entity type");
    }

    @Test
    public void testGetEntityAfterInternReturnsCorrectInstance() {
        WeakInterner interner = new WeakInterner();
        TestEntity entity1 = new TestEntity(1, "Alice");
        TestEntity entity2 = new TestEntity(2, "Bob");
        interner.intern(entity1);
        interner.intern(entity2);

        assertSame(entity1, interner.get(TestEntity.class, 1));
        assertSame(entity2, interner.get(TestEntity.class, 2));
        assertNull(interner.get(TestEntity.class, 3));
    }

    @Test
    public void testLoadedRefMeetingAnUnloadedRefBecomesTheCanonicalInstance() {
        WeakInterner interner = new WeakInterner();
        Ref<TestEntity> unloaded = Ref.of(TestEntity.class, 1);
        Ref<TestEntity> loaded = Ref.of(new TestEntity(1, "Alice"));
        assertSame(unloaded, interner.intern(unloaded));

        // The loaded reference is handed back, not the unloaded one interned a moment earlier.
        assertSame(loaded, interner.intern(loaded));
        // The loaded reference is the canonical instance from then on: an unloaded reference to the same record
        // resolves to it.
        Ref<TestEntity> later = Ref.of(TestEntity.class, 1);
        assertSame(loaded, interner.intern(later));
        assertTrue(interner.intern(later).isLoaded());
    }

    @Test
    public void testUnloadedRefMeetingALoadedRefReceivesTheLoadedInstance() {
        WeakInterner interner = new WeakInterner();
        Ref<TestEntity> loaded = Ref.of(new TestEntity(1, "Alice"));
        Ref<TestEntity> unloaded = Ref.of(TestEntity.class, 1);
        assertSame(loaded, interner.intern(loaded));
        assertSame(loaded, interner.intern(unloaded));
    }

    @Test
    public void testTwoUnloadedRefsKeepTheFirst() {
        WeakInterner interner = new WeakInterner();
        Ref<TestEntity> first = Ref.of(TestEntity.class, 1);
        Ref<TestEntity> second = Ref.of(TestEntity.class, 1);
        assertSame(first, interner.intern(first));
        assertSame(first, interner.intern(second));
        assertFalse(interner.intern(second).isLoaded());
    }

    @Test
    public void testTwoLoadedRefsKeepTheFirst() {
        WeakInterner interner = new WeakInterner();
        Ref<TestEntity> first = Ref.of(new TestEntity(1, "Alice"));
        Ref<TestEntity> second = Ref.of(new TestEntity(1, "Alice"));
        assertSame(first, interner.intern(first));
        assertSame(first, interner.intern(second));
    }

    /** A key that holds a reference, whose row identity is the id the reference holds. */
    record RefKey(Ref<TestEntity> entity, int number) {}

    /** Creates detached references and records the id of each. */
    private static final class CountingRefFactory implements RefFactory {
        final List<Object> created = new ArrayList<>();

        @Override
        public <T extends Data, ID> Ref<T> create(Class<T> type, ID pk) {
            created.add(pk);
            return Ref.of(type, pk);
        }

        @Override
        public <T extends Data, ID> Ref<T> create(T record, ID pk) {
            throw new UnsupportedOperationException();
        }
    }

    @Test
    public void testGetRefFindsTheReferenceByTypeAndKey() {
        WeakInterner interner = new WeakInterner();
        assertNull(interner.getRef(TestEntity.class, 1));
        Ref<TestEntity> ref = interner.intern(Ref.of(TestEntity.class, 1));
        assertSame(ref, interner.getRef(TestEntity.class, 1));
        assertNull(interner.getRef(TestEntity.class, 2));
        assertNull(interner.getRef(SimpleReferenced.class, 1));
    }

    /** Another type with the same key values. */
    record SimpleReferenced(@PK Integer id) implements Entity<Integer> {}

    @Test
    public void testAReferenceIsCreatedOncePerRow() {
        WeakInterner interner = new WeakInterner();
        var factory = new CountingRefFactory();
        Ref<TestEntity> first = interner.internRef(TestEntity.class, 1, factory);
        assertSame(first, interner.internRef(TestEntity.class, 1, factory));
        Ref<TestEntity> second = interner.internRef(TestEntity.class, 2, factory);
        assertEquals(2, second.id());
        assertEquals(List.of(1, 2), factory.created);
    }

    @Test
    public void testInternRefReturnsTheLoadedReference() {
        WeakInterner interner = new WeakInterner();
        var factory = new CountingRefFactory();
        interner.internRef(TestEntity.class, 1, factory);
        Ref<TestEntity> loaded = Ref.of(new TestEntity(1, "Alice"));
        assertSame(loaded, interner.intern(loaded));
        assertSame(loaded, interner.internRef(TestEntity.class, 1, factory));
        assertSame(loaded, interner.getRef(TestEntity.class, 1));
        assertEquals(List.of(1), factory.created);
    }

    @Test
    public void testAReferenceIsFoundByTheRowIdentityOfItsKey() {
        WeakInterner interner = new WeakInterner();
        var factory = new CountingRefFactory();
        var unloadedKey = new RefKey(Ref.of(TestEntity.class, 1), 7);
        var loadedKey = new RefKey(Ref.of(new TestEntity(1, "Alice")), 7);
        Ref<TestEntity> first = interner.internRef(TestEntity.class, unloadedKey, factory);
        assertSame(first, interner.internRef(TestEntity.class, loadedKey, factory));
        assertSame(first, interner.getRef(TestEntity.class, loadedKey));
        assertSame(first, interner.intern(Ref.of(TestEntity.class, loadedKey)));
        assertEquals(List.of(unloadedKey), factory.created);
    }

    @Test
    public void testAnEntryDoesNotKeepItsInstance() throws InterruptedException {
        WeakInterner interner = new WeakInterner();
        var factory = new CountingRefFactory();
        interner.intern(new TestEntity(1000, "Alice"));
        interner.internRef(TestEntity.class, 1000, factory);
        for (int i = 0; i < 100 && (interner.get(TestEntity.class, 1000) != null
                || interner.getRef(TestEntity.class, 1000) != null); i++) {
            System.gc();
            Thread.sleep(10);
        }
        assertNull(interner.get(TestEntity.class, 1000));
        assertNull(interner.getRef(TestEntity.class, 1000));
        // The place of a collected reference is free for the next one.
        Ref<TestEntity> next = interner.internRef(TestEntity.class, 1000, factory);
        assertSame(next, interner.getRef(TestEntity.class, 1000));
        assertEquals(List.of(1000, 1000), factory.created);
    }

    @Test
    public void testManyKeysOfTwoTypesKeepTheirInstances() {
        WeakInterner interner = new WeakInterner();
        List<Entity<Integer>> entities = new ArrayList<>();
        for (int i = 0; i < 1_000; i++) {
            entities.add(interner.intern(new TestEntity(i, "Entity" + i)));
            entities.add(interner.intern(new SimpleReferenced(i)));
        }
        for (int i = 0; i < 1_000; i++) {
            assertSame(entities.get(2 * i), interner.get(TestEntity.class, i));
            assertSame(entities.get(2 * i + 1), interner.get(SimpleReferenced.class, i));
        }
        assertNull(interner.get(TestEntity.class, 1_000));
    }

    @Test
    public void testEntitiesWithoutAKeyShareTheFirst() {
        WeakInterner interner = new WeakInterner();
        TestEntity first = interner.intern(new TestEntity(null, "Alice"));
        assertSame(first, interner.intern(new TestEntity(null, "Bob")));
        TestEntity withKey = interner.intern(new TestEntity(0, "Carol"));
        assertNotSame(first, withKey);
        assertSame(withKey, interner.get(TestEntity.class, 0));
    }

    /** An entity with a text key, of which many have the same hash code. */
    record TextKeyEntity(@PK String id) implements Entity<String> {}

    @Test
    public void testKeysWithTheSameHashCodeAreToldApart() {
        // "Aa" and "BB" have the same hash code, and so has every text that is composed of them.
        List<String> keys = List.of("AaAa", "AaBB", "BBAa", "BBBB");
        assertEquals(1, keys.stream().map(String::hashCode).distinct().count());
        WeakInterner interner = new WeakInterner();
        List<Ref<TextKeyEntity>> refs = new ArrayList<>();
        for (String key : keys) {
            refs.add(interner.intern(Ref.of(TextKeyEntity.class, key)));
        }
        // A loaded reference takes the place of the unloaded one, wherever that is among the others.
        for (int i : List.of(1, 0, 3, 2)) {
            Ref<TextKeyEntity> loaded = Ref.of(new TextKeyEntity(keys.get(i)));
            assertSame(loaded, interner.intern(loaded));
            refs.set(i, loaded);
        }
        for (int i = 0; i < keys.size(); i++) {
            assertSame(refs.get(i), interner.getRef(TextKeyEntity.class, keys.get(i)));
        }
        assertNull(interner.getRef(TextKeyEntity.class, "CCCC"));
    }

    @Test
    public void testACollectedInstanceLeavesTheOthersInPlace() throws InterruptedException {
        List<String> keys = List.of("AaAa", "AaBB", "BBAa", "BBBB");
        WeakInterner interner = new WeakInterner();
        TextKeyEntity first = interner.intern(new TextKeyEntity(keys.get(0)));
        interner.intern(new TextKeyEntity(keys.get(1)));
        interner.intern(new TextKeyEntity(keys.get(2)));
        TextKeyEntity last = interner.intern(new TextKeyEntity(keys.get(3)));
        for (int i = 0; i < 100 && (interner.get(TextKeyEntity.class, keys.get(1)) != null
                || interner.get(TextKeyEntity.class, keys.get(2)) != null); i++) {
            System.gc();
            Thread.sleep(10);
        }
        assertNull(interner.get(TextKeyEntity.class, keys.get(1)));
        assertNull(interner.get(TextKeyEntity.class, keys.get(2)));
        TextKeyEntity again = interner.intern(new TextKeyEntity(keys.get(1)));
        assertSame(first, interner.get(TextKeyEntity.class, keys.get(0)));
        assertSame(again, interner.get(TextKeyEntity.class, keys.get(1)));
        assertSame(last, interner.get(TextKeyEntity.class, keys.get(3)));
    }
}
