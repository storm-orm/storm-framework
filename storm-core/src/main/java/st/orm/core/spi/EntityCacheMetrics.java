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

import java.lang.management.ManagementFactory;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.LongAdder;
import javax.management.MBeanServer;
import javax.management.ObjectName;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Singleton JMX MBean for entity cache metrics.
 *
 * <p>Registered as {@code st.orm:type=EntityCacheMetrics} in the platform MBean server. All transaction-scoped
 * {@link EntityCacheImpl} instances report to this single metrics collector. If JMX registration fails, metrics are
 * still collected in-memory and accessible via {@link #getInstance()}.</p>
 *
 * @since 1.9
 */
public final class EntityCacheMetrics implements EntityCacheMetricsMXBean {

    private static final Logger LOGGER = LoggerFactory.getLogger(EntityCacheMetrics.class);

    private static final class Holder {
        static final EntityCacheMetrics INSTANCE = new EntityCacheMetrics();
    }

    /**
     * Returns the singleton metrics instance.
     */
    public static EntityCacheMetrics getInstance() {
        return Holder.INSTANCE;
    }

    // Get counters.
    private final LongAdder gets = new LongAdder();
    private final LongAdder getHits = new LongAdder();
    private final LongAdder getMisses = new LongAdder();

    // Intern counters.
    private final LongAdder interns = new LongAdder();
    private final LongAdder internHits = new LongAdder();
    private final LongAdder internMisses = new LongAdder();

    // Mutation counters.
    private final LongAdder removals = new LongAdder();
    private final LongAdder clears = new LongAdder();
    private final LongAdder evictions = new LongAdder();

    // Per-entity configuration.
    private final ConcurrentMap<String, String> retentionPerEntity = new ConcurrentHashMap<>();

    private EntityCacheMetrics() {
        try {
            MBeanServer server = ManagementFactory.getPlatformMBeanServer();
            ObjectName name = new ObjectName("st.orm:type=EntityCacheMetrics");
            if (!server.isRegistered(name)) {
                server.registerMBean(this, name);
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to register EntityCacheMetrics MBean: {}", e.getMessage());
        }
    }

    /**
     * Registers the effective cache retention for the given entity type.
     *
     * @param entityType the simple class name of the entity type.
     * @param retention the effective cache retention mode name.
     */
    public void registerEntity(String entityType, String retention) {
        retentionPerEntity.put(entityType, retention);
    }

    public void recordGetHit() {
        gets.increment();
        getHits.increment();
    }

    public void recordGetMiss() {
        gets.increment();
        getMisses.increment();
    }

    public void recordInternHit() {
        interns.increment();
        internHits.increment();
    }

    public void recordInternMiss() {
        interns.increment();
        internMisses.increment();
    }

    public void recordRemoval() {
        removals.increment();
    }

    public void recordClear() {
        clears.increment();
    }

    public void recordEviction() {
        evictions.increment();
    }

    @Override
    public long getGets() {
        return gets.sum();
    }

    @Override
    public long getGetHits() {
        return getHits.sum();
    }

    @Override
    public long getGetMisses() {
        return getMisses.sum();
    }

    @Override
    public long getGetHitRatioPercent() {
        long h = getHits.sum();
        long m = getMisses.sum();
        long total = h + m;
        return total == 0 ? 0 : (h * 100 / total);
    }

    @Override
    public long getInterns() {
        return interns.sum();
    }

    @Override
    public long getInternHits() {
        return internHits.sum();
    }

    @Override
    public long getInternMisses() {
        return internMisses.sum();
    }

    @Override
    public long getInternHitRatioPercent() {
        long h = internHits.sum();
        long m = internMisses.sum();
        long total = h + m;
        return total == 0 ? 0 : (h * 100 / total);
    }

    @Override
    public long getRemovals() {
        return removals.sum();
    }

    @Override
    public long getClears() {
        return clears.sum();
    }

    @Override
    public long getEvictions() {
        return evictions.sum();
    }

    @Override
    public Map<String, String> getRetentionPerEntity() {
        return Map.copyOf(retentionPerEntity);
    }

    @Override
    public void reset() {
        gets.reset();
        getHits.reset();
        getMisses.reset();
        interns.reset();
        internHits.reset();
        internMisses.reset();
        removals.reset();
        clears.reset();
        evictions.reset();
    }
}
