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

import java.util.Arrays;
import org.jspecify.annotations.Nullable;
import st.orm.Entity;
import st.orm.StormConfig;
import st.orm.core.spi.CacheRetention;
import st.orm.core.spi.EntityCache;
import st.orm.core.spi.RowIdentity;
import st.orm.core.spi.StormConfigHelper;
import st.orm.core.spi.TransactionContext;

/**
 * The entity caches of the transaction a query's rows are read in, resolved once for the query.
 *
 * <p>A row mapper needs the cache of the top-level entity and of every nested entity of every row. Whether the
 * transaction returns the instances it holds, and which cache an entity type has, do not change while the rows of
 * one query are read, so both are resolved on first use and held for the rows that follow. A subtype of a sealed
 * entity resolves to the cache of its sealed type, as {@link RowIdentity#entityType(Class)} states.</p>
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
    private final boolean readEnabled;
    private Class<?>[] types = NO_TYPES;
    private EntityCache<Entity<?>, ?>[] caches = NO_CACHES;
    private int size;

    private QueryEntityCaches(TransactionContext context) {
        this.context = context;
        this.readEnabled = context.isRepeatableRead();
    }

    /**
     * Returns the entity caches of the given transaction, or {@code null} for a query outside a transaction, which
     * has none.
     */
    static @Nullable QueryEntityCaches of(@Nullable TransactionContext context) {
        return context == null ? null : new QueryEntityCaches(context);
    }

    /**
     * Returns whether a read returns the instance the transaction holds, which it does at {@code REPEATABLE_READ}
     * or higher.
     */
    boolean readEnabled() {
        return readEnabled;
    }

    /**
     * Returns the cache the rows of the given entity type are kept in.
     *
     * @param type the entity type, or a subtype of a sealed entity.
     * @return the entity cache.
     */
    EntityCache<Entity<?>, ?> get(Class<?> type) {
        for (int i = 0; i < size; i++) {
            if (types[i] == type) {
                return caches[i];
            }
        }
        return resolve(type);
    }

    @SuppressWarnings("unchecked")
    private EntityCache<Entity<?>, ?> resolve(Class<?> type) {
        CacheRetention retention = StormConfigHelper.cacheRetention(StormConfig.defaults());
        var cache = (EntityCache<Entity<?>, ?>) context.entityCache(
                RowIdentity.entityType((Class<? extends Entity<?>>) type), retention);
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
