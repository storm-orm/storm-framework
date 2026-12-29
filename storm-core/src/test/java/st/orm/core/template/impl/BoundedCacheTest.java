package st.orm.core.template.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link BoundedCache}.
 */
public class BoundedCacheTest {

    @Test
    public void testGetReturnsNullForAMissingKey() {
        assertNull(new BoundedCache<String, String>(100).get("a"));
    }

    @Test
    public void testPutIfAbsentAddsTheValue() {
        var cache = new BoundedCache<String, String>(100);
        assertNull(cache.putIfAbsent("a", "alpha"));
        assertEquals("alpha", cache.get("a"));
    }

    @Test
    public void testPutIfAbsentKeepsTheExistingValue() {
        var cache = new BoundedCache<String, String>(100);
        cache.putIfAbsent("a", "alpha");
        assertEquals("alpha", cache.putIfAbsent("a", "beta"));
        assertEquals("alpha", cache.get("a"));
    }

    @Test
    public void testPutIfAbsentOfAnExistingKeyEvictsNothing() {
        var cache = new BoundedCache<String, String>(2);
        cache.putIfAbsent("a", "alpha");
        cache.putIfAbsent("b", "beta");
        cache.putIfAbsent("b", "gamma");
        assertEquals("alpha", cache.get("a"));
        assertEquals("beta", cache.get("b"));
    }

    @Test
    public void testGetOrComputeAddsTheComputedValue() {
        var cache = new BoundedCache<String, String>(100);
        assertEquals("computed", cache.getOrCompute("a", () -> "computed"));
        assertEquals("computed", cache.get("a"));
    }

    @Test
    public void testGetOrComputeDoesNotComputeAnExistingValue() {
        var cache = new BoundedCache<String, String>(100);
        cache.putIfAbsent("a", "alpha");
        var computed = new AtomicInteger();
        assertEquals("alpha", cache.getOrCompute("a", () -> "computed" + computed.incrementAndGet()));
        assertEquals(0, computed.get());
    }

    @Test
    public void testGetOrComputeReturnsTheValueAddedInTheMeantime() {
        var cache = new BoundedCache<String, String>(100);
        assertEquals("alpha", cache.getOrCompute("a", () -> {
            cache.putIfAbsent("a", "alpha");
            return "computed";
        }));
        assertEquals("alpha", cache.get("a"));
    }

    @Test
    public void testNullValueIsRefused() {
        var cache = new BoundedCache<String, String>(100);
        assertThrows(NullPointerException.class, () -> cache.putIfAbsent("a", null));
        assertThrows(NullPointerException.class, () -> cache.getOrCompute("a", () -> null));
        assertNull(cache.get("a"));
    }

    @Test
    public void testSizeMustBePositive() {
        assertThrows(IllegalArgumentException.class, () -> new BoundedCache<>(0));
        assertThrows(IllegalArgumentException.class, () -> new BoundedCache<>(-1));
    }

    @Test
    public void testAFullCacheEvictsTheOldestEntry() {
        var cache = new BoundedCache<Integer, String>(3);
        IntStream.rangeClosed(1, 4).forEach(i -> cache.putIfAbsent(i, "value-" + i));
        assertNull(cache.get(1));
        assertEquals("value-2", cache.get(2));
        assertEquals("value-3", cache.get(3));
        assertEquals("value-4", cache.get(4));
    }

    @Test
    public void testAnEntryThatWasReadOutlivesNewerOnes() {
        var cache = new BoundedCache<Integer, String>(3);
        cache.putIfAbsent(0, "in use");
        for (int i = 1; i <= 100; i++) {
            assertEquals("in use", cache.get(0));
            cache.putIfAbsent(i, "value-" + i);
        }
        assertEquals("in use", cache.get(0));
        assertNull(cache.get(98));
        assertEquals("value-99", cache.get(99));
        assertEquals("value-100", cache.get(100));
    }

    @Test
    public void testAnEntryThatIsNoLongerReadIsEvicted() {
        var cache = new BoundedCache<Integer, String>(2);
        cache.putIfAbsent(1, "one");
        cache.get(1);
        cache.putIfAbsent(2, "two");
        cache.putIfAbsent(3, "three");    // Passes over 1, evicts 2.
        cache.putIfAbsent(4, "four");     // 1 was not read again.
        assertNull(cache.get(1));
        assertNull(cache.get(2));
        assertEquals("three", cache.get(3));
        assertEquals("four", cache.get(4));
    }

    @Test
    public void testTheOldestEntryGoesWhenAllWereRead() {
        var cache = new BoundedCache<Integer, String>(3);
        IntStream.rangeClosed(1, 3).forEach(i -> cache.putIfAbsent(i, "value-" + i));
        IntStream.rangeClosed(1, 3).forEach(cache::get);
        cache.putIfAbsent(4, "value-4");
        assertNull(cache.get(1));
        assertEquals("value-2", cache.get(2));
        assertEquals("value-3", cache.get(3));
        assertEquals("value-4", cache.get(4));
    }

    @Test
    public void testACacheOfOneHoldsTheNewestEntry() {
        var cache = new BoundedCache<String, String>(1);
        cache.putIfAbsent("a", "alpha");
        assertEquals("alpha", cache.get("a"));
        cache.putIfAbsent("b", "beta");
        assertNull(cache.get("a"));
        assertEquals("beta", cache.get("b"));
    }

    @Test
    public void testAnEntryGoesWhenTheJvmNeedsTheMemory() {
        var cache = new BoundedCache<List<String>, Object>(3);
        cache.putIfAbsent(List.of("a"), new Object());
        assertNotNull(cache.get(List.of("a")));
        SoftReferences.clear();
        assertNull(cache.get(List.of("a")));
        assertNull(cache.putIfAbsent(List.of("a"), "again"));
        assertEquals("again", cache.get(List.of("a")));
    }

    @Test
    public void testAnEntryStaysAtAnOrdinaryCollection() {
        var cache = new BoundedCache<List<String>, Object>(3);
        cache.putIfAbsent(List.of("a"), new Object());
        assertNotNull(cache.get(List.of("a")));
        System.gc();
        assertNotNull(cache.get(List.of("a")));
    }

    /** An entry that the JVM took back leaves room for another: it does not have one in use evicted. */
    @Test
    public void testAnEntryThatIsGoneTakesNoRoom() {
        var cache = new BoundedCache<Integer, String>(3);
        IntStream.rangeClosed(1, 2).forEach(i -> cache.putIfAbsent(i, "value-" + i));
        IntStream.rangeClosed(1, 2).forEach(cache::get);
        SoftReferences.clear();
        cache.putIfAbsent(3, "in use");
        assertEquals("in use", cache.get(3));
        IntStream.rangeClosed(4, 6).forEach(i -> cache.putIfAbsent(i, "value-" + i));
        assertEquals("in use", cache.get(3));
    }

    /**
     * Threads that add and read more keys than the cache holds always read the value that belongs to the key, and
     * leave no more entries than the cache may hold.
     */
    @Test
    public void testConcurrentUse() throws Exception {
        int threads = 8;
        int keys = 64;
        int size = 16;
        var cache = new BoundedCache<Integer, String>(size);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(threads)) {
            var results = new ArrayList<Future<?>>();
            for (int thread = 0; thread < threads; thread++) {
                int offset = thread * 7;
                results.add(executor.submit(() -> {
                    start.await();
                    for (int i = 0; i < 20_000; i++) {
                        int key = (i + offset) % keys;
                        assertEquals("value-" + key, cache.getOrCompute(key, () -> "value-" + key));
                    }
                    return null;
                }));
            }
            start.countDown();
            for (var result : results) {
                result.get();
            }
        }
        long held = IntStream.range(0, keys).filter(key -> cache.get(key) != null).count();
        assertEquals(size, held);
    }

    /**
     * Threads that miss the same key at the same time all receive the one value that was added.
     */
    @Test
    public void testConcurrentMissesShareOneValue() throws Exception {
        int threads = 8;
        var cache = new BoundedCache<String, Object>(100);
        var computing = new CountDownLatch(threads);
        try (var executor = Executors.newFixedThreadPool(threads)) {
            var results = new ArrayList<Future<Object>>();
            for (int thread = 0; thread < threads; thread++) {
                results.add(executor.submit(() -> cache.getOrCompute("a", () -> {
                    computing.countDown();
                    try {
                        computing.await();    // Every thread has missed by now.
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                    return new Object();
                })));
            }
            var value = results.getFirst().get();
            for (var result : results) {
                assertSame(value, result.get());
            }
            assertSame(value, cache.get("a"));
        }
    }
}
