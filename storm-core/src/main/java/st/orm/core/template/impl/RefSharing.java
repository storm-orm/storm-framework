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
 * The refs of one JSON read, so that equal refs among its values are one instance, as they are among the rows of
 * a query.
 *
 * <p>Sharing never changes what a value reads as, only how many instances carry it:</p>
 * <ul>
 *   <li>An unloaded ref, read from an id, is shared with the unloaded refs of the same type and id. It stays
 *       unloaded when the same read also holds the loaded form of that ref.</li>
 *   <li>A loaded ref is shared with the loaded refs read from equal JSON for the same type, so the record is
 *       decoded once. Two loaded forms with the same id and different content, such as a record before and after
 *       a change, stay two refs with their own record.</li>
 * </ul>
 *
 * <p>Refs are held weakly: a read that streams its values keeps only the refs its caller still holds. This class
 * is not thread-safe; an instance serves one read on one thread.</p>
 *
 * @since 1.17
 */
public final class RefSharing {

    private final WeakInterner unloaded = new WeakInterner();

    private @Nullable Map<Source, LoadedReference> loaded;
    private @Nullable ReferenceQueue<Ref<?>> queue;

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
        if (loaded == null) {
            return null;
        }
        drainQueue();
        LoadedReference reference = loaded.get(new Source(type, source));
        return reference == null ? null : reference.get();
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
        if (ref == null) {
            return null;
        }
        if (loaded == null) {
            loaded = new HashMap<>();
            queue = new ReferenceQueue<>();
        }
        Source key = new Source(type, source);
        loaded.put(key, new LoadedReference(key, ref, requireNonNull(queue)));
        return ref;
    }

    /**
     * Removes the entries whose ref is no longer held, so their JSON is released with it.
     */
    private void drainQueue() {
        var loaded = requireNonNull(this.loaded);
        var queue = requireNonNull(this.queue);
        LoadedReference reference;
        while ((reference = (LoadedReference) queue.poll()) != null) {
            // The two-argument remove leaves an entry that was recorded again for the same source.
            loaded.remove(reference.source, reference);
        }
    }

    private record Source(Class<?> type, Object json) {}

    private static final class LoadedReference extends WeakReference<Ref<?>> {
        final Source source;

        LoadedReference(Source source, Ref<?> referent, ReferenceQueue<Ref<?>> queue) {
            super(referent, queue);
            this.source = source;
        }
    }
}
