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
package st.orm.core.template.impl;

import static java.util.Objects.requireNonNull;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * A cache of a bounded size for values that are read far more often than they are added.
 *
 * <p>A read takes no lock and, once an entry is marked as read, writes nothing, so threads that read the same entry do
 * not wait for each other. Adding an entry takes a lock.</p>
 *
 * <p>A full cache evicts the oldest entry that was not read since it was last considered for eviction: an entry that
 * was read is kept for another round. An entry in use therefore stays, and one that was added and never read again
 * goes first.</p>
 *
 * <p>A value is published safely: whatever a thread wrote to a value before adding it is visible to every thread that
 * reads the value from the cache.</p>
 *
 * @param <K> key type.
 * @param <V> value type.
 * @since 1.18
 */
public final class BoundedCache<K, V> {

    private final int maxSize;
    private final ConcurrentHashMap<K, Entry<K, V>> entries = new ConcurrentHashMap<>();

    /** The entries in the order in which they are considered for eviction; guards the adding of entries. */
    private final Queue<Entry<K, V>> candidates = new ArrayDeque<>();

    /**
     * Creates a cache.
     *
     * @param maxSize the maximum number of entries; must be {@code > 0}.
     * @throws IllegalArgumentException if {@code maxSize <= 0}.
     */
    public BoundedCache(int maxSize) {
        if (maxSize <= 0) {
            throw new IllegalArgumentException("maxSize must be > 0.");
        }
        this.maxSize = maxSize;
    }

    /**
     * Returns the value of the given key.
     *
     * @param key the key.
     * @return the value, or {@code null} if the cache holds none.
     */
    public @Nullable V get(K key) {
        var entry = entries.get(key);
        return entry == null ? null : entry.read();
    }

    /**
     * Adds a value unless the cache holds one for the key.
     *
     * @param key the key.
     * @param value the value to add.
     * @return the value the cache holds for the key already, or {@code null} if the given value was added.
     */
    public @Nullable V putIfAbsent(K key, V value) {
        var entry = new Entry<>(key, requireNonNull(value));
        synchronized (candidates) {
            var existing = entries.putIfAbsent(key, entry);
            if (existing != null) {
                return existing.read();
            }
            if (candidates.size() == maxSize) {
                evict();
            }
            candidates.add(entry);
            return null;
        }
    }

    /**
     * Returns the value of the given key, adding the supplied value if the cache holds none.
     *
     * <p>The value is computed outside the lock, so threads that miss at the same time may each compute it. They all
     * receive the one that was added.</p>
     *
     * @param key the key.
     * @param supplier supplies the value when the cache holds none.
     * @return the value the cache holds for the key.
     */
    public V getOrCompute(K key, Supplier<? extends V> supplier) {
        V value = get(key);
        if (value != null) {
            return value;
        }
        V computed = supplier.get();
        V existing = putIfAbsent(key, computed);
        return existing != null ? existing : computed;
    }

    /**
     * Removes one entry. Each entry is passed over at most once, so entries that are read in the meantime cannot keep
     * this from ending.
     */
    private void evict() {
        for (int passes = candidates.size(); ; passes--) {
            var candidate = candidates.remove();
            if (passes == 0 || !candidate.read) {
                entries.remove(candidate.key);
                return;
            }
            candidate.read = false;
            candidates.add(candidate);
        }
    }

    private static final class Entry<K, V> {
        private final K key;
        private final V value;

        /** Whether the entry was read since it was last considered for eviction. */
        private volatile boolean read;

        private Entry(K key, V value) {
            this.key = key;
            this.value = value;
        }

        private V read() {
            if (!read) {    // A write for every read would have the threads that share the entry contend for it.
                read = true;
            }
            return value;
        }
    }
}
