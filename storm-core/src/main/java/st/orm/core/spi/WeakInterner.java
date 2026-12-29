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
package st.orm.core.spi;

import static java.util.Objects.requireNonNull;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.Entity;
import st.orm.Ref;

/**
 * A weak interner that ensures canonical instances of objects while holding them weakly to permit garbage collection.
 *
 * <p>This class interns an object by what identifies it:</p>
 * <ul>
 *   <li><b>Entities</b>: Keyed by concrete type and primary key.</li>
 *   <li><b>References</b>: Keyed by the type they refer to and the row identity of their id, which is what makes two
 *       references equal.</li>
 *   <li><b>Other objects</b>: Uses object equality-based lookup via {@link WeakHashMap}.</li>
 * </ul>
 *
 * <p>The key-based lookup avoids potentially expensive deep equality checks on complex entity objects, while
 * maintaining correct identity semantics (same type and primary key = same canonical instance). It also finds an
 * entity or a reference from the key alone, so a row that repeats one creates no object to look it up with.</p>
 *
 * <p>Weak references are cleared only when their referent is no longer strongly reachable, which makes interning a
 * guarantee rather than a best-effort optimization: as long as a caller retains a strong reference to an interned
 * instance, later equivalent objects resolve to that same instance. A caller in a position to compare two duplicates
 * necessarily still holds the first one, which is exactly what keeps its entry alive, so duplicates can never be
 * observed as distinct instances.</p>
 *
 * <p>A {@link Ref} equals any other reference to the same record, loaded or not, and interning never trades a loaded
 * reference for an unloaded one. A row can build both: an unloaded reference while mapping a record that points back
 * at the referenced row, and a loaded one when the referenced record itself is in the fetch plan. The loaded
 * reference is the canonical instance from the moment it is interned, so later rows share the resolved record, and
 * an unloaded reference meeting a loaded one receives the loaded instance. A record built earlier with the unloaded
 * instance keeps it, since its own field was not in the plan.</p>
 *
 * <p>This class is not thread-safe. A new instance is expected to be created for each result set processing call,
 * ensuring that interning is scoped to a single query execution.</p>
 */
public final class WeakInterner {

    /** Map for objects without a key, using object equality for lookup. Keys are held weakly. */
    private @Nullable Map<Object, WeakReference<Object>> map;

    /** The entities, by concrete type and primary key. */
    private @Nullable KeyedInstances<Entity<?>> entities;

    /** The references, by the type they refer to and the row identity of their id. */
    private @Nullable KeyedInstances<Ref<?>> refs;

    /**
     * Creates a new weak interner.
     *
     * <p>The internal structures are initialized lazily: an interner is created per query, and queries without
     * record or entity results never intern anything.</p>
     */
    public WeakInterner() {
    }

    /**
     * Interns the given object, ensuring that only one canonical instance exists. If an equivalent object is already
     * present, returns the existing instance. Otherwise, adds the new object to the interner and returns it.
     *
     * <p>For {@link Entity} instances, lookup is performed using the entity's type and primary key, and for
     * {@link Ref} instances using the type and the row identity of the id. For all other objects, lookup is based on
     * object equality.</p>
     *
     * @param object the object to intern.
     * @param <T> the type of the object.
     * @return the canonical instance of the object.
     * @throws NullPointerException if {@code object} is {@code null}.
     */
    @SuppressWarnings("unchecked")
    public <T> T intern(T object) {
        requireNonNull(object, "Cannot intern null object.");
        if (object instanceof Entity<?> entity) {
            return (T) intern(entity, entity.id());
        }
        if (object instanceof Ref<?> ref) {
            return (T) internRef(ref);
        }
        return internObject(object);
    }

    /**
     * Retrieves a cached entity by its type and primary key, if available.
     *
     * <p>This method enables early cache lookups before constructing nested objects. If an entity with the given
     * type and primary key was previously interned and is still reachable, it is returned.</p>
     *
     * @param entityType the entity class.
     * @param pk the primary key value.
     * @param <E> the entity type.
     * @return the cached entity, or {@code null} if not found or already garbage collected.
     */
    @SuppressWarnings("unchecked")
    public <E extends Entity<?>> @Nullable E get(Class<E> entityType, Object pk) {
        return entities == null ? null : (E) entities.get(entityType, pk);
    }

    /**
     * Interns an entity using its type and primary key for efficient lookup, for a caller that has the primary key at
     * hand.
     *
     * <p>This avoids expensive deep equality checks on complex entity objects.</p>
     *
     * @param entity the entity to intern.
     * @param pk the primary key of the entity, equal to its {@link Entity#id() id}.
     * @param <E> the entity type.
     * @return the canonical instance for the entity's primary key.
     */
    @SuppressWarnings("unchecked")
    public <E extends Entity<?>> E intern(E entity, Object pk) {
        if (entities == null) {
            entities = new KeyedInstances<>();
        }
        Class<?> type = entity.getClass();
        Entity<?> existing = entities.get(type, pk);
        if (existing != null) {
            return (E) existing;
        }
        entities.put(type, pk, entity);
        return entity;
    }

    /**
     * Retrieves the reference to a row by the type it refers to and the primary key of the row, if available.
     *
     * @param type the type the reference refers to.
     * @param pk the primary key of the row.
     * @param <T> the type the reference refers to.
     * @return the interned reference, or {@code null} if not found or already garbage collected.
     * @since 1.18
     */
    @SuppressWarnings("unchecked")
    public <T extends Data> @Nullable Ref<T> getRef(Class<T> type, Object pk) {
        return refs == null ? null : (Ref<T>) refs.get(type, RowIdentity.normalize(pk));
    }

    /**
     * Returns the reference to a row: the interned one, loaded or not, or else a new reference, which is interned.
     *
     * @param type the type the reference refers to.
     * @param pk the primary key of the row.
     * @param refFactory creates the reference if none is interned.
     * @param <T> the type the reference refers to.
     * @return the canonical reference to the row.
     * @since 1.18
     */
    @SuppressWarnings("unchecked")
    public <T extends Data> Ref<T> internRef(Class<T> type, Object pk, RefFactory refFactory) {
        if (refs == null) {
            refs = new KeyedInstances<>();
        }
        Object rowId = RowIdentity.normalize(pk);
        Ref<?> existing = refs.get(type, rowId);
        if (existing != null) {
            return (Ref<T>) existing;
        }
        Ref<T> ref = refFactory.create(type, pk);
        refs.put(type, rowId, ref);
        return ref;
    }

    /**
     * Interns a reference. A loaded reference takes over from an unloaded one as the canonical instance, whichever
     * implementation carries it.
     */
    private Ref<?> internRef(Ref<?> ref) {
        if (refs == null) {
            refs = new KeyedInstances<>();
        }
        Object rowId = RowIdentity.normalize(ref.id());
        Ref<?> existing = refs.get(ref.type(), rowId);
        if (existing != null && (existing.isLoaded() || !ref.isLoaded())) {
            return existing;
        }
        refs.put(ref.type(), rowId, ref);
        return ref;
    }

    /**
     * Interns an object without a key using object equality for lookup.
     *
     * <p>Uses {@link WeakHashMap} which automatically removes entries when keys are garbage collected.</p>
     *
     * @param object the object to intern.
     * @param <T> the type of the object.
     * @return the canonical instance.
     * @throws IllegalArgumentException if an equivalent object of a different class is already interned.
     */
    @SuppressWarnings("unchecked")
    private <T> T internObject(T object) {
        if (map == null) {
            map = new WeakHashMap<>();
        }
        WeakReference<Object> reference = map.get(object);
        Object existing = reference == null ? null : reference.get();
        if (existing != null) {
            if (existing.getClass() != object.getClass()) {
                throw new IllegalArgumentException("Cannot intern objects of different classes.");
            }
            return (T) existing;
        }
        map.put(object, new WeakReference<>(object));
        return object;
    }

    /**
     * Instances held weakly by type and key, in a hash table whose entries are the weak references themselves.
     *
     * <p>A row looks up every record and reference it holds, so a lookup is one probe with the type and the key at
     * hand, and an instance costs no object besides its weak reference.</p>
     *
     * @param <T> the type of the instances.
     */
    private static final class KeyedInstances<T> {
        /** The first entry of each bucket. The length is a power of two. */
        private @Nullable KeyedReference<T>[] buckets = newBuckets(16);
        private int size;

        /** Queue for tracking garbage-collected instances to enable lazy cleanup of {@link #buckets}. */
        private final ReferenceQueue<T> queue = new ReferenceQueue<>();

        /** Returns the instance, or {@code null} if there is none or it is garbage collected. */
        @Nullable
        T get(Class<?> type, @Nullable Object key) {
            var reference = find(type, key, hash(type, key));
            return reference == null ? null : reference.get();
        }

        /** Stores the instance, in place of any other with its type and key. */
        void put(Class<?> type, @Nullable Object key, T instance) {
            removeCollected();
            int hash = hash(type, key);
            var existing = find(type, key, hash);
            if (existing != null) {
                remove(existing);
            }
            if (size == buckets.length) {
                grow();
            }
            int bucket = hash & (buckets.length - 1);
            buckets[bucket] = new KeyedReference<>(type, key, hash, instance, queue, buckets[bucket]);
            size++;
        }

        private @Nullable KeyedReference<T> find(Class<?> type, @Nullable Object key, int hash) {
            for (var reference = buckets[hash & (buckets.length - 1)]; reference != null; reference = reference.next) {
                if (reference.isFor(type, key, hash)) {
                    return reference;
                }
            }
            return null;
        }

        /** Removes the entries of instances that are garbage collected. */
        private void removeCollected() {
            for (var collected = queue.poll(); collected != null; collected = queue.poll()) {
                remove((KeyedReference<?>) collected);
            }
        }

        /** Removes this exact entry, and never a newer one that has the same type and key. */
        private void remove(KeyedReference<?> reference) {
            int bucket = reference.hash & (buckets.length - 1);
            KeyedReference<T> previous = null;
            for (var current = buckets[bucket]; current != null; previous = current, current = current.next) {
                if (current == reference) {
                    if (previous == null) {
                        buckets[bucket] = current.next;
                    } else {
                        previous.next = current.next;
                    }
                    size--;
                    return;
                }
            }
        }

        private void grow() {
            var grown = KeyedInstances.<T>newBuckets(buckets.length * 2);
            for (var first : buckets) {
                for (var reference = first; reference != null; ) {
                    var next = reference.next;
                    int bucket = reference.hash & (grown.length - 1);
                    reference.next = grown[bucket];
                    grown[bucket] = reference;
                    reference = next;
                }
            }
            buckets = grown;
        }

        private static int hash(Class<?> type, @Nullable Object key) {
            // Called on the key itself: Objects.hashCode serves objects of every type, which makes its call slower.
            int hash = 31 * type.hashCode() + (key == null ? 0 : key.hashCode());
            // The bucket follows from the low bits only, so the high bits take part in them.
            return hash ^ (hash >>> 16);
        }

        @SuppressWarnings("unchecked")
        private static <T> @Nullable KeyedReference<T>[] newBuckets(int length) {
            return (KeyedReference<T>[]) new KeyedReference<?>[length];
        }
    }

    /**
     * A weak reference to an instance that retains what it is found by, and links the entries of a bucket.
     */
    private static final class KeyedReference<T> extends WeakReference<T> {
        final Class<?> type;
        final @Nullable Object key;
        final int hash;
        @Nullable KeyedReference<T> next;

        KeyedReference(Class<?> type,
                       @Nullable Object key,
                       int hash,
                       T instance,
                       ReferenceQueue<? super T> queue,
                       @Nullable KeyedReference<T> next) {
            super(instance, queue);
            this.type = type;
            this.key = key;
            this.hash = hash;
            this.next = next;
        }

        boolean isFor(Class<?> type, @Nullable Object key, int hash) {
            return this.hash == hash && this.type == type && (key == null ? this.key == null : key.equals(this.key));
        }
    }
}
