package st.orm.core.repository.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import st.orm.core.repository.impl.StreamSupport.Partition;

/**
 * Tests for {@link StreamSupport} covering chunked and partitioned stream operations.
 */
class StreamSupportTest {

    // chunked tests

    @Test
    void testChunkedBasic() {
        var chunks = StreamSupport.chunked(Stream.of(1, 2, 3, 4, 5), 2).toList();
        assertEquals(3, chunks.size());
        assertEquals(List.of(1, 2), chunks.get(0));
        assertEquals(List.of(3, 4), chunks.get(1));
        assertEquals(List.of(5), chunks.get(2));
    }

    @Test
    void testChunkedExactMultiple() {
        var chunks = StreamSupport.chunked(Stream.of(1, 2, 3, 4), 2).toList();
        assertEquals(2, chunks.size());
        assertEquals(List.of(1, 2), chunks.get(0));
        assertEquals(List.of(3, 4), chunks.get(1));
    }

    @Test
    void testChunkedSingleElement() {
        var chunks = StreamSupport.chunked(Stream.of(1), 3).toList();
        assertEquals(1, chunks.size());
        assertEquals(List.of(1), chunks.get(0));
    }

    @Test
    void testChunkedEmptyStream() {
        var chunks = StreamSupport.chunked(Stream.empty(), 5).toList();
        assertEquals(0, chunks.size());
    }

    @Test
    void testChunkedMaxValue() {
        // Integer.MAX_VALUE should return a single slice.
        var chunks = StreamSupport.chunked(Stream.of(1, 2, 3), Integer.MAX_VALUE).toList();
        assertEquals(1, chunks.size());
        assertEquals(List.of(1, 2, 3), chunks.get(0));
    }

    @Test
    void testChunkedInvalidSize() {
        assertThrows(IllegalArgumentException.class, () -> StreamSupport.chunked(Stream.of(1), 0));
        assertThrows(IllegalArgumentException.class, () -> StreamSupport.chunked(Stream.of(1), -1));
    }

    @Test
    void testChunkedStreamCloses() {
        var closed = new boolean[]{false};
        var stream = Stream.of(1, 2, 3).onClose(() -> closed[0] = true);
        var result = StreamSupport.chunked(stream, 2);
        result.close();
        assertTrue(closed[0]);
    }

    // partitioned tests (without overflow)

    @Test
    void testPartitionedBasic() {
        var partitions = StreamSupport.partitioned(
                Stream.of("a1", "b1", "a2", "b2", "a3"),
                2,
                s -> s.substring(0, 1)
        ).toList();

        // "a" should have chunks: [a1, a2] and [a3]
        // "b" should have chunk: [b1, b2]
        long aChunks = partitions.stream().filter(p -> p.key().equals("a")).count();
        long bChunks = partitions.stream().filter(p -> p.key().equals("b")).count();
        assertEquals(2, aChunks); // a has 3 elements, split into chunks of 2
        assertEquals(1, bChunks); // b has 2 elements, one full chunk
    }

    @Test
    void testPartitionedSingleKey() {
        var partitions = StreamSupport.partitioned(
                Stream.of(1, 2, 3, 4, 5),
                3,
                x -> "all"
        ).toList();

        assertEquals(2, partitions.size());
        assertEquals(List.of(1, 2, 3), partitions.get(0).chunk());
        assertEquals(List.of(4, 5), partitions.get(1).chunk());
    }

    @Test
    void testPartitionedEmptyStream() {
        var partitions = StreamSupport.partitioned(
                Stream.<String>empty(),
                5,
                s -> s
        ).toList();

        assertTrue(partitions.isEmpty());
    }

    @Test
    void testPartitionedMaxValueSize() {
        var partitions = StreamSupport.partitioned(
                Stream.of(1, 2, 3),
                Integer.MAX_VALUE,
                x -> "key"
        ).toList();

        assertEquals(1, partitions.size());
        assertEquals(List.of(1, 2, 3), partitions.get(0).chunk());
    }

    @Test
    void testPartitionedInvalidSize() {
        assertThrows(IllegalArgumentException.class,
                () -> StreamSupport.partitioned(Stream.of(1), 0, x -> "key"));
    }

    // partitioned tests (with a limit on the keys)

    /**
     * Partitions words by their first letter, with a limit on the lower case letters. The words of the letters that
     * exceed the limit have the key "*".
     */
    private static List<String> limited(int size, int maxKeys, String... words) {
        return StreamSupport.partitioned(Stream.of(words), size, word -> word.substring(0, 1),
                        key -> Character.isLowerCase(key.charAt(0)), maxKeys, "*")
                .map(partition -> partition.key() + partition.chunk())
                .toList();
    }

    @Test
    void testPartitionedKeepsEveryKeyWithinTheLimit() {
        assertEquals(List.of("a[a1, a2]", "b[b1]"), limited(10, 2, "a1", "b1", "a2"));
    }

    @Test
    void testPartitionedKeepsTheKeysWithTheMostElements() {
        assertEquals(List.of("b[b1, b2]", "c[c1, c2, c3]", "*[a1, d1]"),
                limited(10, 2, "a1", "b1", "c1", "d1", "c2", "b2", "c3"));
    }

    @Test
    void testPartitionedDoesNotChooseBetweenKeysOfTheSameSize() {
        assertEquals(List.of("*[a1, b1, c1]"), limited(10, 2, "a1", "b1", "c1"));
        assertEquals(List.of("b[b1, b2]", "*[a1, c1]"), limited(10, 2, "a1", "b1", "c1", "b2"));
        assertEquals(List.of("b[b1, b2]", "*[c1, a1]"), limited(10, 2, "c1", "b1", "a1", "b2"));
    }

    @Test
    void testPartitionedLimitsOnlyTheKeysTheLimitAppliesTo() {
        // The letters X and Y are not limited, wherever they come.
        assertEquals(List.of("X[X1, X2]", "Y[Y1]", "*[a1, b1, c1]"),
                limited(10, 1, "X1", "a1", "b1", "c1", "Y1", "X2"));
    }

    @Test
    void testPartitionedOverflowKeyDoesNotCount() {
        assertEquals(List.of("*[*1]", "a[a1]", "b[b1]"), limited(10, 2, "*1", "a1", "b1"));
        assertEquals(List.of("*[*1, a1, b1, c1]"), limited(10, 2, "*1", "a1", "b1", "c1"));
        // The overflow key can be one the limit would otherwise apply to.
        assertEquals(List.of("o", "a"), StreamSupport.partitioned(Stream.of("o1", "a1"), 10, word -> word.substring(0, 1),
                key -> true, 1, "o").map(Partition::key).toList());
    }

    @Test
    void testPartitionedDecidesWhenAChunkOfElementsWaits() {
        // Three elements wait after a3: a is kept, and takes the only place for the rest of the stream.
        assertEquals(List.of("a[a1, a2, a3]", "*[b1, b2, b3]", "a[a4]", "*[c1]"),
                limited(3, 1, "a1", "a2", "a3", "b1", "b2", "a4", "b3", "c1"));
        // After c1 none of the three is larger than another. The place is still free for d.
        assertEquals(List.of("*[a1, b1, c1]", "d[d1, d2, d3]", "*[a2]"),
                limited(3, 1, "a1", "b1", "c1", "d1", "d2", "d3", "a2"));
    }

    @Test
    void testPartitionedLimitWithoutElements() {
        assertEquals(List.of(), limited(10, 1));
    }

    @Test
    void testPartitionedInvalidLimit() {
        assertThrows(IllegalArgumentException.class, () -> limited(1, 0, "a1"));
        assertThrows(NullPointerException.class,
                () -> StreamSupport.partitioned(Stream.of(1), 1, x -> "key", key -> true, 2, null));
    }

    @Test
    void testPartitionedHasNoMoreElementsAtTheEnd() {
        var iterator = StreamSupport.partitioned(Stream.of("a1"), 10, word -> word.substring(0, 1)).iterator();
        assertEquals("a", iterator.next().key());
        assertThrows(NoSuchElementException.class, iterator::next);
    }

    @Test
    void testPartitionedStreamCloses() {
        var closed = new boolean[]{false};
        var stream = Stream.of("a1", "b1").onClose(() -> closed[0] = true);
        var result = StreamSupport.partitioned(stream, 10, s -> s.substring(0, 1));
        result.close();
        assertTrue(closed[0]);
    }

    @Test
    void testPartitionRecord() {
        Partition<String, Integer> partition = new Partition<>("key", List.of(1, 2, 3));
        assertEquals("key", partition.key());
        assertEquals(List.of(1, 2, 3), partition.chunk());
    }
}
