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
package st.orm.spring.impl;

import java.util.Map;
import org.jspecify.annotations.Nullable;
import st.orm.core.spi.CacheRetention;
import st.orm.core.spi.EntityCache;
import st.orm.core.spi.EntityCacheImpl;
import st.orm.core.spi.RowIdentity;

/**
 * The entity-cache bookkeeping shared by the Spring transaction contexts: each context owns one cache map
 * per physical transaction, keyed by entity type. The subtypes of a sealed entity share the cache of their sealed
 * type, so a subtype is refused as a key.
 *
 * @since 1.14
 */
public final class EntityCaches {

    private EntityCaches() {
    }

    /**
     * Returns the cache for the entity type, creating it with the given retention on first use. The cache retains its
     * entities as long as the longest retention asked for, as {@link EntityCacheImpl#entityCache} states.
     */
    public static <K extends Class<?>, C extends EntityCache<?, ?>> C entityCache(Map<K, C> caches,
                                                                                  K entityType,
                                                                                  CacheRetention retention) {
        RowIdentity.requireEntityType(entityType);
        return EntityCacheImpl.entityCache(caches, entityType, retention);
    }

    /**
     * Returns the cache for the entity type, failing when none exists.
     */
    public static <K extends Class<?>, C extends EntityCache<?, ?>> C getEntityCache(Map<K, C> caches,
                                                                                     K entityType) {
        var cache = findEntityCache(caches, entityType);
        if (cache == null) {
            throw new IllegalStateException("No entity cache exists for " + entityType.getName() + ".");
        }
        return cache;
    }

    /**
     * Returns the cache for the entity type, or {@code null} when none exists.
     */
    public static <K extends Class<?>, C extends EntityCache<?, ?>> @Nullable C findEntityCache(Map<K, C> caches,
                                                                                               K entityType) {
        RowIdentity.requireEntityType(entityType);
        return caches.get(entityType);
    }

    /**
     * Clears every cache in the map.
     */
    public static void clearAll(Map<?, ? extends EntityCache<?, ?>> caches) {
        caches.values().forEach(EntityCache::clear);
    }
}
