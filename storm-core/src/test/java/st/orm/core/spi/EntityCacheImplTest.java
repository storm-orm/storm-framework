package st.orm.core.spi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import st.orm.Entity;
import st.orm.PK;

/**
 * Tests for {@link EntityCacheImpl}.
 */
public class EntityCacheImplTest {

    record TestEntity(@PK Integer id, String name) implements Entity<Integer> {}

    // Private, so the type index, which the runtime validates at startup, leaves it to this test.
    private record TestEntityTag(@PK TestEntity entity, String tag) implements Entity<TestEntity> {}

    @BeforeEach
    public void resetMetrics() {
        EntityCacheMetrics.getInstance().reset();
    }

    @Test
    public void testInternReturnsEntityWhenCacheEmpty() {
        EntityCacheImpl<TestEntity, Integer> cache = new EntityCacheImpl<>(CacheRetention.DEFAULT);
        TestEntity entity = new TestEntity(1, "Alice");
        TestEntity interned = cache.intern(entity);
        assertSame(entity, interned, "Should return the same entity when cache is empty");
    }

    @Test
    public void testInternReturnsCachedInstanceForEqualEntity() {
        EntityCacheImpl<TestEntity, Integer> cache = new EntityCacheImpl<>(CacheRetention.DEFAULT);
        TestEntity entity1 = new TestEntity(1, "Alice");
        TestEntity entity2 = new TestEntity(1, "Alice");

        TestEntity interned1 = cache.intern(entity1);
        TestEntity interned2 = cache.intern(entity2);
        assertSame(interned1, interned2, "Should return cached instance for equal entity");
    }

    @Test
    public void testInternReplacesWhenEntityDiffers() {
        EntityCacheImpl<TestEntity, Integer> cache = new EntityCacheImpl<>(CacheRetention.DEFAULT);
        TestEntity entity1 = new TestEntity(1, "Alice");
        TestEntity entity2 = new TestEntity(1, "Updated Alice");

        cache.intern(entity1);
        TestEntity interned2 = cache.intern(entity2);
        assertSame(entity2, interned2, "Should replace cache entry when entities differ");
    }

    @Test
    public void testGetReturnsEntityAfterIntern() {
        EntityCacheImpl<TestEntity, Integer> cache = new EntityCacheImpl<>(CacheRetention.DEFAULT);
        TestEntity entity = new TestEntity(1, "Alice");
        cache.intern(entity);

        Optional<TestEntity> result = cache.get(1);
        assertTrue(result.isPresent());
        assertSame(entity, result.get());
    }

    @Test
    public void testGetReturnsEmptyForMissingKey() {
        EntityCacheImpl<TestEntity, Integer> cache = new EntityCacheImpl<>(CacheRetention.DEFAULT);
        Optional<TestEntity> result = cache.get(999);
        assertTrue(result.isEmpty());
    }

    @Test
    public void testRemoveEntry() {
        EntityCacheImpl<TestEntity, Integer> cache = new EntityCacheImpl<>(CacheRetention.DEFAULT);
        TestEntity entity = new TestEntity(1, "Alice");
        cache.intern(entity);
        cache.remove(1);

        Optional<TestEntity> result = cache.get(1);
        assertTrue(result.isEmpty(), "Should be empty after removal");
    }

    @Test
    public void testGetHitsForDivergentEntityTypedKey() {
        EntityCacheImpl<TestEntityTag, TestEntity> cache = new EntityCacheImpl<>(CacheRetention.DEFAULT);
        TestEntityTag tag = new TestEntityTag(new TestEntity(1, "Alice"), "gold");
        cache.intern(tag);

        // The key entity diverges in a non-key column; the cache resolves by row identity.
        Optional<TestEntityTag> result = cache.get(new TestEntity(1, "Alice B."));
        assertTrue(result.isPresent());
        assertSame(tag, result.get());
    }

    @Test
    public void testRemoveWithDivergentEntityTypedKey() {
        EntityCacheImpl<TestEntityTag, TestEntity> cache = new EntityCacheImpl<>(CacheRetention.DEFAULT);
        cache.intern(new TestEntityTag(new TestEntity(1, "Alice"), "gold"));

        cache.remove(new TestEntity(1, "Alice B."));
        assertTrue(cache.get(new TestEntity(1, "Alice")).isEmpty());
    }

    @Test
    public void testClearRemovesAllEntries() {
        EntityCacheImpl<TestEntity, Integer> cache = new EntityCacheImpl<>(CacheRetention.DEFAULT);
        cache.intern(new TestEntity(1, "Alice"));
        cache.intern(new TestEntity(2, "Bob"));
        cache.intern(new TestEntity(3, "Charlie"));

        cache.clear();
        assertTrue(cache.get(1).isEmpty());
        assertTrue(cache.get(2).isEmpty());
        assertTrue(cache.get(3).isEmpty());
    }

    @Test
    public void testMultipleEntities() {
        EntityCacheImpl<TestEntity, Integer> cache = new EntityCacheImpl<>(CacheRetention.DEFAULT);
        TestEntity alice = new TestEntity(1, "Alice");
        TestEntity bob = new TestEntity(2, "Bob");

        cache.intern(alice);
        cache.intern(bob);

        assertSame(alice, cache.get(1).orElseThrow());
        assertSame(bob, cache.get(2).orElseThrow());
    }

    @Test
    public void testLightRetention() {
        EntityCacheImpl<TestEntity, Integer> cache = new EntityCacheImpl<>(CacheRetention.LIGHT);
        TestEntity entity = new TestEntity(1, "Alice");
        TestEntity interned = cache.intern(entity);
        assertSame(entity, interned);

        // Should still be retrievable immediately.
        Optional<TestEntity> result = cache.get(1);
        assertTrue(result.isPresent());
        assertSame(entity, result.get());
    }

    @Test
    public void testMetricsGetHitRecording() {
        EntityCacheImpl<TestEntity, Integer> cache = new EntityCacheImpl<>(CacheRetention.DEFAULT);
        cache.intern(new TestEntity(1, "Alice"));
        cache.get(1);

        EntityCacheMetrics metrics = EntityCacheMetrics.getInstance();
        assertEquals(1, metrics.getGetHits());
    }

    @Test
    public void testMetricsGetMissRecording() {
        EntityCacheImpl<TestEntity, Integer> cache = new EntityCacheImpl<>(CacheRetention.DEFAULT);
        cache.get(999);

        EntityCacheMetrics metrics = EntityCacheMetrics.getInstance();
        assertEquals(1, metrics.getGetMisses());
    }

    @Test
    public void testMetricsInternHitRecording() {
        EntityCacheImpl<TestEntity, Integer> cache = new EntityCacheImpl<>(CacheRetention.DEFAULT);
        cache.intern(new TestEntity(1, "Alice"));
        cache.intern(new TestEntity(1, "Alice"));

        EntityCacheMetrics metrics = EntityCacheMetrics.getInstance();
        assertEquals(1, metrics.getInternHits());
        assertEquals(1, metrics.getInternMisses());
    }

    @Test
    public void testMetricsInternMissRecording() {
        EntityCacheImpl<TestEntity, Integer> cache = new EntityCacheImpl<>(CacheRetention.DEFAULT);
        cache.intern(new TestEntity(1, "Alice"));

        EntityCacheMetrics metrics = EntityCacheMetrics.getInstance();
        assertEquals(1, metrics.getInternMisses());
    }

    @Test
    public void testMetricsRemovalRecording() {
        EntityCacheImpl<TestEntity, Integer> cache = new EntityCacheImpl<>(CacheRetention.DEFAULT);
        cache.intern(new TestEntity(1, "Alice"));
        cache.remove(1);

        EntityCacheMetrics metrics = EntityCacheMetrics.getInstance();
        assertEquals(1, metrics.getRemovals());
    }

    @Test
    public void testMetricsClearRecording() {
        EntityCacheImpl<TestEntity, Integer> cache = new EntityCacheImpl<>(CacheRetention.DEFAULT);
        cache.intern(new TestEntity(1, "Alice"));
        cache.clear();

        EntityCacheMetrics metrics = EntityCacheMetrics.getInstance();
        assertEquals(1, metrics.getClears());
    }

    @Test
    public void testLightRetentionInternReplacesWhenEntityDiffers() {
        // With LIGHT retention, interning an entity with same PK but different content should replace.
        EntityCacheImpl<TestEntity, Integer> cache = new EntityCacheImpl<>(CacheRetention.LIGHT);
        TestEntity entity1 = new TestEntity(1, "Alice");
        TestEntity entity2 = new TestEntity(1, "Updated Alice");

        cache.intern(entity1);
        TestEntity interned2 = cache.intern(entity2);
        assertSame(entity2, interned2);
    }

    @Test
    public void testLightRetentionInternReturnsCachedForEqual() {
        // With LIGHT retention, interning an equal entity should return the cached instance.
        EntityCacheImpl<TestEntity, Integer> cache = new EntityCacheImpl<>(CacheRetention.LIGHT);
        TestEntity entity1 = new TestEntity(1, "Alice");
        TestEntity entity2 = new TestEntity(1, "Alice");

        TestEntity interned1 = cache.intern(entity1);
        TestEntity interned2 = cache.intern(entity2);
        assertSame(interned1, interned2, "Equal entities should intern to the same instance");
    }

    @Test
    public void testGetReturnsEmptyAfterClearWithLightRetention() {
        EntityCacheImpl<TestEntity, Integer> cache = new EntityCacheImpl<>(CacheRetention.LIGHT);
        cache.intern(new TestEntity(1, "Alice"));
        cache.clear();
        assertTrue(cache.get(1).isEmpty());
    }

    @Test
    public void testRemoveWithLightRetention() {
        EntityCacheImpl<TestEntity, Integer> cache = new EntityCacheImpl<>(CacheRetention.LIGHT);
        cache.intern(new TestEntity(1, "Alice"));
        cache.remove(1);
        assertTrue(cache.get(1).isEmpty());
    }

    @Test
    public void testDefaultRetentionReplacesWhenNotEqual() {
        // When cached entity differs (not equal), intern should replace and record miss.
        EntityCacheImpl<TestEntity, Integer> cache = new EntityCacheImpl<>(CacheRetention.DEFAULT);
        TestEntity entity1 = new TestEntity(1, "Alice");
        TestEntity entity2 = new TestEntity(1, "Bob");

        cache.intern(entity1);
        TestEntity interned2 = cache.intern(entity2);
        assertSame(entity2, interned2, "Non-equal entity should replace cached instance");

        EntityCacheMetrics metrics = EntityCacheMetrics.getInstance();
        assertEquals(2, metrics.getInternMisses());
    }

    @Test
    public void testMultipleEntitiesWithLightRetention() {
        EntityCacheImpl<TestEntity, Integer> cache = new EntityCacheImpl<>(CacheRetention.LIGHT);
        TestEntity alice = new TestEntity(1, "Alice");
        TestEntity bob = new TestEntity(2, "Bob");
        TestEntity charlie = new TestEntity(3, "Charlie");

        cache.intern(alice);
        cache.intern(bob);
        cache.intern(charlie);

        assertSame(alice, cache.get(1).orElseThrow());
        assertSame(bob, cache.get(2).orElseThrow());
        assertSame(charlie, cache.get(3).orElseThrow());
    }

    @Test
    public void testGetMissAfterRemoveRecordedInMetrics() {
        EntityCacheImpl<TestEntity, Integer> cache = new EntityCacheImpl<>(CacheRetention.DEFAULT);
        cache.intern(new TestEntity(1, "Alice"));
        cache.remove(1);
        cache.get(1);

        EntityCacheMetrics metrics = EntityCacheMetrics.getInstance();
        // One removal plus one get-miss after removal.
        assertEquals(1, metrics.getRemovals());
        assertEquals(1, metrics.getGetMisses());
    }

    @Test
    public void testRetentionIsTheLongestAskedFor() {
        Map<String, EntityCacheImpl<TestEntity, Integer>> caches = new HashMap<>();
        var light = EntityCacheImpl.entityCache(caches, "light", CacheRetention.LIGHT);
        var upgraded = EntityCacheImpl.entityCache(caches, "upgraded", CacheRetention.LIGHT);
        var kept = EntityCacheImpl.entityCache(caches, "kept", CacheRetention.DEFAULT);
        WeakReference<TestEntity> collected = internUnreferenced(light, 1);
        internUnreferenced(upgraded, 2);
        internUnreferenced(kept, 3);
        // A caller asking for a longer retention than the cache was created with retains what it already holds.
        assertSame(upgraded, EntityCacheImpl.entityCache(caches, "upgraded", CacheRetention.DEFAULT));
        // A caller asking for a shorter retention does not shorten it.
        assertSame(kept, EntityCacheImpl.entityCache(caches, "kept", CacheRetention.LIGHT));
        for (int i = 0; i < 20 && collected.get() != null; i++) {
            System.gc();
        }
        assumeTrue(collected.get() == null, "The JVM collected nothing on request.");
        assertTrue(light.get(1).isEmpty());
        assertTrue(upgraded.get(2).isPresent());
        assertTrue(kept.get(3).isPresent());
    }

    /**
     * Interns an entity the caller holds no reference to, and returns a reference that clears once it is collected.
     */
    private static WeakReference<TestEntity> internUnreferenced(EntityCacheImpl<TestEntity, Integer> cache, int id) {
        var entity = new TestEntity(id, "Entity " + id);
        cache.intern(entity);
        return new WeakReference<>(entity);
    }
}
