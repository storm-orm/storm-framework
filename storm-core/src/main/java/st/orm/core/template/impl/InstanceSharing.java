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

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.Ref;
import st.orm.core.spi.WeakInterner;

/**
 * The refs and records of one JSON read, so that equal ones among its values are one instance, as they are among
 * the rows of a query.
 *
 * <p>Sharing never changes what a value reads as, only how many instances carry it:</p>
 * <ul>
 *   <li>An unloaded ref, read from an id, is shared with the unloaded refs of the same type and id. It stays
 *       unloaded when the same read also holds the loaded form of that ref.</li>
 *   <li>A loaded ref is shared with the loaded refs read from equal JSON for the same type, so the record is
 *       decoded once.</li>
 *   <li>A record is shared with the records read from equal JSON for the same type, whether it is held directly
 *       or by a loaded ref.</li>
 * </ul>
 *
 * <p>Equal JSON, not an equal primary key, is what makes two loaded refs or two records one: a document can hold a
 * row twice with different content, such as a record before and after a change, and each keeps its own.</p>
 *
 * <p>Instances are held weakly: a read that streams its values keeps only what its caller still holds. This class
 * is not thread-safe; an instance serves one read on one thread.</p>
 *
 * @since 1.17
 */
public final class InstanceSharing {

    private final WeakInterner unloaded = new WeakInterner();
    private final Table<Ref<?>> loaded = new Table<>();
    private final Table<Data> records = new Table<>();

    /**
     * Returns the instance that stands for the given unloaded ref in this read: the first one seen with its type
     * and id.
     *
     * @param ref the ref read from an id, or {@code null} for no ref.
     * @return the shared instance, or {@code null} for {@code null}.
     * @param <T> the data type.
     */
    public <T extends Data> @Nullable Ref<T> unloaded(@Nullable Ref<T> ref) {
        return ref == null ? null : unloaded.intern(ref);
    }

    /**
     * Returns the loaded ref this read has decoded from JSON equal to the given source, for the given type.
     *
     * @param type the data type the ref points at.
     * @param source the JSON the ref is read from, as a tree with value equality.
     * @return the shared instance, or {@code null} if this is the first occurrence.
     */
    public @Nullable Ref<?> loaded(Class<?> type, Object source) {
        return loaded.get(type, source);
    }

    /**
     * Records the loaded ref decoded from the given source, to be returned for equal JSON read later.
     *
     * @param type the data type the ref points at.
     * @param source the JSON the ref was read from, as a tree with value equality.
     * @param ref the ref decoded from it, or {@code null} for no ref.
     * @return the given ref.
     * @param <R> the type of the ref.
     */
    public <R extends Ref<?>> @Nullable R loaded(Class<?> type, Object source, @Nullable R ref) {
        return loaded.put(type, source, ref);
    }

    /**
     * Returns the record this read has decoded from JSON equal to the given source, for the given type.
     *
     * @param type the data type the record is read as.
     * @param source the JSON the record is read from, as a tree with value equality.
     * @return the shared instance, or {@code null} if this is the first occurrence.
     */
    public @Nullable Data record(Class<?> type, Object source) {
        return records.get(type, source);
    }

    /**
     * Records the record decoded from the given source, to be returned for equal JSON read later.
     *
     * @param type the data type the record was read as.
     * @param source the JSON the record was read from, as a tree with value equality.
     * @param record the record decoded from it, or {@code null} for none.
     * @return the given record.
     * @param <T> the type of the record.
     */
    public <T extends Data> @Nullable T record(Class<?> type, Object source, @Nullable T record) {
        return records.put(type, source, record);
    }

    /**
     * The instances decoded from a source, by the type they were read as and the JSON they were read from.
     */
    private static final class Table<V> {

        private @Nullable Map<Source, Entry<V>> entries;
        private @Nullable ReferenceQueue<V> queue;

        @Nullable V get(Class<?> type, Object json) {
            if (entries == null) {
                return null;
            }
            drainQueue();
            Entry<V> entry = entries.get(new Source(type, json));
            return entry == null ? null : entry.get();
        }

        <T extends V> @Nullable T put(Class<?> type, Object json, @Nullable T value) {
            if (value == null) {
                return null;
            }
            if (entries == null) {
                entries = new HashMap<>();
                queue = new ReferenceQueue<>();
            }
            Source source = new Source(type, json);
            entries.put(source, new Entry<>(source, value, requireNonNull(queue)));
            return value;
        }

        /**
         * Removes the entries whose instance is no longer held, so their JSON is released with it.
         */
        @SuppressWarnings("unchecked")
        private void drainQueue() {
            var entries = requireNonNull(this.entries);
            var queue = requireNonNull(this.queue);
            Entry<V> entry;
            while ((entry = (Entry<V>) queue.poll()) != null) {
                // The two-argument remove leaves an entry that was recorded again for the same source.
                entries.remove(entry.source, entry);
            }
        }
    }

    private record Source(Class<?> type, Object json) {}

    private static final class Entry<V> extends WeakReference<V> {
        final Source source;

        Entry(Source source, V referent, ReferenceQueue<V> queue) {
            super(referent, queue);
            this.source = source;
        }
    }
}
