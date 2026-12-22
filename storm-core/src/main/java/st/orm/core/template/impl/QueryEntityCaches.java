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

import static st.orm.UpdateMode.OFF;
import static st.orm.core.repository.impl.DirtySupport.getUpdateMode;
import static st.orm.core.template.impl.RecordReflection.getRecordType;

import java.util.Arrays;
import org.jspecify.annotations.Nullable;
import st.orm.Entity;
import st.orm.StormConfig;
import st.orm.core.spi.EntityCache;
import st.orm.core.spi.RowIdentity;
import st.orm.core.spi.StormConfigHelper;
import st.orm.core.spi.TransactionContext;

/**
 * The entity caches of the transaction a query's rows are read in, resolved once for the query.
 *
 * <p>A row mapper needs the cache of the top-level entity and of every nested entity of every row. Whether the
 * transaction returns the instances it holds, whether it is read-only, and which cache an entity type has, do not
 * change while the rows of one query are read, so each is resolved on first use and held for the rows that follow.
 * A subtype of a sealed entity resolves to the cache of its sealed type, as {@link RowIdentity#entityType(Class)}
 * states.</p>
 *
 * <p>The configuration of the template the query belongs to decides how an entity is cached, as it does for the
 * repository that writes the entity: the retention of a cache the query creates, and whether a row is kept for the
 * dirty check of its update mode. A cache is kept per transaction rather than per template, so a cache another
 * template of the transaction created is kept current by every query that reads its entity, whatever the update
 * mode of the query's own template.</p>
 *
 * <p>A transaction that is read-only until it ends refuses every update, so no dirty check follows in it and a
 * query keeps no row for one, see {@link TransactionContext#isTransactionReadOnly()}. A row the application has
 * dropped can then be collected while the transaction runs, as a transaction that streams a table needs.</p>
 *
 * <p>A query reads a handful of entity types, so the caches are kept in the order they were first asked for and
 * found by identity, which allocates nothing until an entity is read.</p>
 */
final class QueryEntityCaches {

    private static final int INITIAL_CAPACITY = 4;
    private static final Class<?>[] NO_TYPES = new Class<?>[0];
    @SuppressWarnings("unchecked")
    private static final EntityCache<Entity<?>, ?>[] NO_CACHES = new EntityCache[0];

    private final TransactionContext context;
    private final StormConfig config;
    private final boolean readEnabled;
    /** Whether an update can follow in the transaction; a row is kept for its dirty check only then. */
    private final boolean updatable;
    /** The entity types asked for, in the order they were first asked for. */
    private Class<?>[] types = NO_TYPES;
    /**
     * The cache of each type in {@link #types}, or {@code null} for a type the query does not keep the rows of
     * itself, until another template of the transaction creates its cache.
     */
    private @Nullable EntityCache<Entity<?>, ?>[] caches = NO_CACHES;
    private int size;

    private QueryEntityCaches(TransactionContext context, StormConfig config) {
        this.context = context;
        this.config = config;
        this.readEnabled = context.isRepeatableRead();
        this.updatable = !context.isTransactionReadOnly();
    }

    /**
     * Returns the entity caches of the given transaction, or {@code null} for a query outside a transaction, which
     * has none.
     *
     * @param context the transaction the rows are read in, or {@code null} if not in a transaction.
     * @param config the configuration of the template the query belongs to.
     */
    static @Nullable QueryEntityCaches of(@Nullable TransactionContext context, StormConfig config) {
        return context == null ? null : new QueryEntityCaches(context, config);
    }

    /**
     * Returns whether a read returns the instance the transaction holds, which it does at {@code REPEATABLE_READ}
     * or higher.
     */
    boolean readEnabled() {
        return readEnabled;
    }

    /**
     * Returns the cache the rows of the given entity type are read from and kept in, or {@code null} if the query
     * does neither.
     *
     * <p>A query keeps the rows of an entity type when it reads the instances the transaction holds, see
     * {@link #readEnabled()}, or when the update mode of the type compares a write against the row as read and
     * the transaction accepts that write. An entity whose update mode is {@code OFF}, or one read in a transaction
     * that is read-only until it ends, is kept only in a cache the transaction already holds, so that cache is not
     * left with a row older than the one read. The cache is never {@code null} while {@link #readEnabled()}
     * holds.</p>
     *
     * @param type the entity type, or a subtype of a sealed entity.
     * @return the entity cache, or {@code null} if the query does not keep the rows of the type.
     */
    @Nullable EntityCache<Entity<?>, ?> get(Class<?> type) {
        for (int i = 0; i < size; i++) {
            if (types[i] == type) {
                var cache = caches[i];
                if (cache == null) {
                    // Another template of the transaction may have created the cache since it was last looked for.
                    cache = existing(type);
                    caches[i] = cache;
                }
                return cache;
            }
        }
        return resolve(type);
    }

    /**
     * Returns the cache the transaction holds for the given type, or {@code null} if it holds none.
     */
    @SuppressWarnings("unchecked")
    private @Nullable EntityCache<Entity<?>, ?> existing(Class<?> type) {
        return (EntityCache<Entity<?>, ?>) context.findEntityCache(
                RowIdentity.entityType((Class<? extends Entity<?>>) type));
    }

    @SuppressWarnings("unchecked")
    private @Nullable EntityCache<Entity<?>, ?> resolve(Class<?> type) {
        EntityCache<Entity<?>, ?> cache;
        if (readEnabled || (updatable && getUpdateMode(getRecordType(type), config) != OFF)) {
            cache = (EntityCache<Entity<?>, ?>) context.entityCache(
                    RowIdentity.entityType((Class<? extends Entity<?>>) type),
                    StormConfigHelper.cacheRetention(config));
        } else {
            cache = existing(type);
        }
        if (size == types.length) {
            int capacity = size == 0 ? INITIAL_CAPACITY : size * 2;
            types = Arrays.copyOf(types, capacity);
            caches = Arrays.copyOf(caches, capacity);
        }
        types[size] = type;
        caches[size] = cache;
        size++;
        return cache;
    }
}
