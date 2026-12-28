/*
 * Copyright 2024 - 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package st.orm.core.repository.impl;

import static java.lang.Integer.MAX_VALUE;
import static java.util.Objects.requireNonNull;
import static java.util.Spliterators.spliteratorUnknownSize;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * Helper class for working with streams.
 *
 * @since 1.7
 */
public final class StreamSupport {
    private StreamSupport() {
    }

    /**
     * Generates a stream of slices, each containing a subset of elements from the original stream up to a specified
     * size. This method is designed to facilitate batch processing of large streams by dividing the stream into
     * smaller manageable slices, which can be processed independently.
     *
     * <p>If the specified size is equal to {@code Integer.MAX_VALUE}, this method will return a single slice containing
     * the original stream, effectively bypassing the slicing mechanism. This is useful for operations that can handle
     * all elements at once without the need for batching.</p>
     *
     * @param <X> the type of elements in the stream.
     * @param stream the original stream of elements to be sliced.
     * @param size the maximum number of elements to include in each slice. If {@code size} is
     * {@code Integer.MAX_VALUE}, only one slice will be returned.
     * @return a stream of slices, where each slice contains up to {@code size} elements from the original stream.
     */
    public static <X> Stream<List<X>> chunked(Stream<X> stream, int size) {
        if (size <= 0) throw new IllegalArgumentException("size must be > 0");
        if (size == MAX_VALUE) {
            return Stream.of(stream.toList());
        }
        // We're lifting the resource closing logic from the input stream to the output stream.
        final Iterator<X> iterator = stream.iterator();
        var it = new Iterator<List<X>>() {
            @Override
            public boolean hasNext() {
                return iterator.hasNext();
            }

            @Override
            public List<X> next() {
                Iterator<X> sliceIterator = new Iterator<>() {
                    private int count = 0;

                    @Override
                    public boolean hasNext() {
                        return count < size && iterator.hasNext();
                    }

                    @Override
                    public X next() {
                        if (count >= size) {
                            throw new IllegalStateException("Size exceeded.");
                        }
                        count++;
                        return iterator.next();
                    }
                };
                return java.util.stream.StreamSupport.stream(spliteratorUnknownSize(sliceIterator, 0), false).toList();
            }
        };
        return java.util.stream.StreamSupport.stream(spliteratorUnknownSize(it, 0), false)
                .onClose(stream::close);
    }

    /**
     * A partition produced by {@link #partitioned(Stream, int, Function)} or its overloads.
     * Each partition contains a key and a chunk of elements associated with that key.
     *
     * @param key the partition key.
     * @param chunk the elements belonging to this partition, in encounter order.
     */
    public record Partition<K, V>(K key, List<V> chunk) {}

    /**
     * Partitions a stream into keyed chunks of a fixed maximum size.
     *
     * <p>Elements are grouped by {@code partitionFunction}. For each key, elements are accumulated into chunks of at
     * most {@code size} elements. Chunks are emitted as soon as they reach {@code size}. When the input stream is
     * exhausted, any remaining partial chunks are flushed.</p>
     *
     * <p>This overload does not limit the number of distinct keys.</p>
     *
     * @param stream the input stream.
     * @param size the maximum number of elements per partition chunk.
     * @param partitionFunction function used to derive the partition key from an element.
     * @param <K> the partition key type.
     * @param <V> the element type.
     * @return a stream of partitions.
     * @throws IllegalArgumentException if {@code size <= 0}.
     * @since 1.7
     */
    public static <K, V> Stream<Partition<K, V>> partitioned(
            Stream<V> stream,
            int size,
            Function<V, K> partitionFunction
    ) {
        return partitions(stream, new Partitioner<>(size, partitionFunction, key -> false, MAX_VALUE, null));
    }

    /**
     * Partitions a stream into keyed chunks of a fixed maximum size, with a limit on the number of keys of one kind.
     *
     * <p>Elements are grouped by {@code partitionFunction}. For each key, elements are accumulated into chunks of at
     * most {@code size} elements. Chunks are emitted as soon as they reach {@code size}. When the input stream is
     * exhausted, any remaining partial chunks are flushed.</p>
     *
     * <p>At most {@code maxLimitedKeys} of the keys accepted by {@code limitedKeys} get partitions of their own, and
     * the elements of the others are assigned to {@code overflowKey}. The limit does not concern the overflow key or
     * the keys that {@code limitedKeys} does not accept.</p>
     *
     * <p>When there are more keys than the limit allows, the ones with the most elements are kept. Keys with the same
     * number of elements are kept or assigned to the overflow key together, so the result depends on the elements and
     * not on their order. The choice is made when {@code size} elements wait for it, or at the end of the stream. A key
     * that gets partitions of its own keeps them for the rest of the stream.</p>
     *
     * <p>The encounter order of partitions is stable: keys are emitted in encounter order of their first appearance.
     * The overflow key will appear at the point where it is first needed.</p>
     *
     * @param stream the input stream.
     * @param size the maximum number of elements per partition chunk.
     * @param partitionFunction function used to derive the partition key from an element.
     * @param limitedKeys accepts the keys the limit applies to.
     * @param maxLimitedKeys the maximum number of these keys that get partitions of their own.
     * @param overflowKey the key of the elements whose own key exceeds the limit.
     * @param <K> the partition key type.
     * @param <V> the element type.
     * @return a stream of partitions.
     * @throws IllegalArgumentException if {@code size <= 0} or {@code maxLimitedKeys <= 0}.
     * @since 1.18
     */
    public static <K, V> Stream<Partition<K, V>> partitioned(
            Stream<V> stream,
            int size,
            Function<V, K> partitionFunction,
            Predicate<K> limitedKeys,
            int maxLimitedKeys,
            K overflowKey
    ) {
        requireNonNull(overflowKey, "overflowKey");
        return partitions(stream, new Partitioner<>(size, partitionFunction,
                key -> limitedKeys.test(key) && !key.equals(overflowKey), maxLimitedKeys, overflowKey));
    }

    private static <K, V> Stream<Partition<K, V>> partitions(Stream<V> stream, Partitioner<K, V> partitioner) {
        final Iterator<V> iterator = stream.iterator();
        var out = new Iterator<Partition<K, V>>() {
            @Override
            public boolean hasNext() {
                while (partitioner.ready.isEmpty() && iterator.hasNext()) {
                    partitioner.add(iterator.next());
                }
                if (partitioner.ready.isEmpty()) {
                    partitioner.flush();
                }
                return !partitioner.ready.isEmpty();
            }

            @Override
            public Partition<K, V> next() {
                hasNext();
                // Throws a NoSuchElementException when there are no more elements.
                return partitioner.ready.removeFirst();
            }
        };
        return java.util.stream.StreamSupport.stream(spliteratorUnknownSize(out, 0), false)
                .onClose(stream::close);
    }

    /**
     * The elements of one key that are not in a partition yet.
     */
    private static final class Group<K, V> {
        private final K key;
        private final List<V> elements = new ArrayList<>();

        /** Whether it is still to be decided that the key gets partitions of its own. */
        private boolean waiting;

        Group(K key, boolean waiting) {
            this.key = key;
            this.waiting = waiting;
        }
    }

    /**
     * Assigns elements to partitions.
     */
    private static final class Partitioner<K, V> {
        private final int size;
        private final Function<V, K> partitionFunction;
        private final Predicate<K> limitedKeys;
        private final int maxLimitedKeys;
        private final @Nullable K overflowKey;

        /** The partitions that can be processed. */
        private final Deque<Partition<K, V>> ready = new ArrayDeque<>();

        /** The groups in encounter order of their keys, without the keys that were assigned to the overflow key. */
        private final Map<K, Group<K, V>> groups = new LinkedHashMap<>();

        /** The number of limited keys that have partitions of their own. */
        private int admittedKeys = 0;

        /** The number of elements in groups that wait for a decision. */
        private int waitingElements = 0;

        Partitioner(int size, Function<V, K> partitionFunction, Predicate<K> limitedKeys, int maxLimitedKeys,
                    @Nullable K overflowKey) {
            if (size <= 0) {
                throw new IllegalArgumentException("size must be > 0");
            }
            if (maxLimitedKeys <= 0) {
                throw new IllegalArgumentException("maxLimitedKeys must be > 0");
            }
            this.size = size;
            this.partitionFunction = requireNonNull(partitionFunction, "partitionFunction");
            this.limitedKeys = requireNonNull(limitedKeys, "limitedKeys");
            this.maxLimitedKeys = maxLimitedKeys;
            this.overflowKey = overflowKey;
        }

        void add(V element) {
            Group<K, V> group = group(partitionFunction.apply(element));
            group.elements.add(element);
            if (!group.waiting) {
                emitIfFull(group);
            } else if (++waitingElements == size) {
                admit();
            }
        }

        void flush() {
            admit();
            groups.values().stream()
                    .filter(group -> !group.elements.isEmpty())
                    .forEach(this::emit);
        }

        private Group<K, V> group(K key) {
            var group = groups.get(key);
            if (group != null) {
                return group;
            }
            boolean limited = limitedKeys.test(key);
            if (limited && admittedKeys == maxLimitedKeys) {
                return group(overflowKey);
            }
            group = new Group<>(key, limited);
            groups.put(key, group);
            return group;
        }

        /**
         * Decides which of the waiting keys get partitions of their own. When there are more than the limit leaves
         * room for, those are the keys with more elements than the largest key there is no room for.
         */
        private void admit() {
            var waiting = groups.values().stream().filter(group -> group.waiting).toList();
            int room = maxLimitedKeys - admittedKeys;
            int excess = waiting.size() <= room ? 0 : waiting.stream()
                    .map(group -> group.elements.size())
                    .sorted(Comparator.reverseOrder())
                    .toList()
                    .get(room);
            for (var group : waiting) {
                if (group.elements.size() > excess) {
                    group.waiting = false;
                    admittedKeys++;
                    emitIfFull(group);
                } else {
                    groups.remove(group.key);
                    var overflow = group(overflowKey);
                    for (V element : group.elements) {
                        overflow.elements.add(element);
                        emitIfFull(overflow);
                    }
                }
            }
            waitingElements = 0;
        }

        private void emitIfFull(Group<K, V> group) {
            if (group.elements.size() == size) {
                emit(group);
            }
        }

        private void emit(Group<K, V> group) {
            ready.addLast(new Partition<>(group.key, List.copyOf(group.elements)));
            group.elements.clear();
        }
    }
}
