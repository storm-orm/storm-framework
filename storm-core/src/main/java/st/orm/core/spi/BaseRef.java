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
import static java.util.concurrent.atomic.AtomicReferenceFieldUpdater.newUpdater;

import java.util.concurrent.atomic.AtomicReferenceFieldUpdater;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.Entity;
import st.orm.Ref;
import st.orm.core.repository.EntityRepository;

/**
 * Base implementation for the attached {@link Ref} implementations: holds the record type, the primary key, the
 * record once it is fetched and the factory it is fetched through. Refs are created per row, so a ref holds these
 * itself rather than through a supplier object. Identity semantics are left to the subclasses, which differ
 * in whether they cache a normalized row identity.
 *
 * @param <T> record type.
 * @param <ID> primary key type.
 * @since 1.14
 */
abstract class BaseRef<T extends Data, ID> implements Ref<T> {
    @SuppressWarnings("rawtypes")
    private static final AtomicReferenceFieldUpdater<BaseRef, Data> RECORD =
            newUpdater(BaseRef.class, Data.class, "record");

    private final RefFactoryImpl factory;
    private final Class<T> type;
    private final ID pk;
    private volatile @Nullable T record;

    BaseRef(RefFactoryImpl factory, Class<T> type, ID pk, @Nullable T record) {
        this.factory = requireNonNull(factory, "factory");
        this.type = requireNonNull(type, "type");
        this.pk = requireNonNull(pk, "pk");
        if (record != null) {    // A ref without its record, as a row creates, takes no volatile write.
            this.record = record;
        }
    }

    /**
     * The type of the record.
     *
     * @return the type of the record.
     */
    @Override
    public Class<T> type() {
        return type;
    }

    /**
     * Returns the record if it has already been fetched, without triggering a database call.
     *
     * @return the record if already loaded, or {@code null} if not yet fetched.
     * @since 1.7
     */
    @Nullable
    @Override
    public T getOrNull() {
        return record;
    }

    /**
     * Returns the primary key of the record.
     *
     * <p>This method is provided for convenience. If the type of the id is known, you can cast it to the appropriate
     * type.</p>
     *
     * @return the primary key as an Object.
     */
    @Override
    public ID id() {
        return pk;
    }

    /**
     * Fetches the record from the database if the record has not been fetched yet. The record will be fetched at most
     * once. Threads that fetch it at the same time may each query for it, and all return the same record.
     *
     * @return the fetched record.
     * @since 1.7
     */
    @Override
    public T fetchOrNull() {
        T record = this.record;
        if (record != null) {
            return record;
        }
        T fetched = factory.fetch(type, pk);
        return RECORD.compareAndSet(this, null, fetched) ? fetched : this.record;
    }

    /**
     * Returns whether this ref is attached to a database context and capable of fetching the record on demand.
     *
     * <p>A fetchable ref has access to a database connection and can attempt to retrieve the record when
     * {@link #fetch()} or {@link #fetchOrNull()} is called. A non-fetchable (detached) ref can only return
     * data that was already loaded at the time of its creation.</p>
     *
     * <p>Note that this method indicates the <em>capability</em> to fetch, not a guarantee of success. A fetchable
     * ref may still fail to retrieve a record if it has been deleted from the database or if the connection
     * encounters an error.</p>
     *
     * @return {@code true} if this ref can attempt to fetch from the database, {@code false} if it is detached.
     * @since 1.7
     */
    @Override
    public boolean isFetchable() {
        return true;
    }

    /**
     * Returns a detached ref with the same identity but without data. The returned ref is not attached to a database
     * context. To obtain an attached ref that can re-fetch the record, use
     * {@link EntityRepository#unload(Entity) EntityRepository.unload()} instead.
     *
     * @return a detached ref with the same type and primary key but without cached data.
     */
    @Override
    public Ref<T> unload() {
        return Ref.of(type, pk);
    }
}
