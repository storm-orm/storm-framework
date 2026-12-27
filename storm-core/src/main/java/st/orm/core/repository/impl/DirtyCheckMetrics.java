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

import java.lang.management.ManagementFactory;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.stream.Collectors;
import javax.management.MBeanServer;
import javax.management.ObjectName;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Singleton JMX MBean for dirty checking metrics.
 *
 * <p>Registered as {@code st.orm:type=DirtyCheckMetrics} in the platform MBean server. All {@link DirtySupport}
 * instances report to this single metrics collector. If JMX registration fails, metrics are still collected in-memory
 * and accessible via {@link #getInstance()}.</p>
 *
 * @since 1.9
 */
public final class DirtyCheckMetrics implements DirtyCheckMetricsMXBean {

    private static final Logger LOGGER = LoggerFactory.getLogger(DirtyCheckMetrics.class);

    private static final class Holder {
        static final DirtyCheckMetrics INSTANCE = new DirtyCheckMetrics();
    }

    /**
     * Returns the singleton metrics instance.
     */
    public static DirtyCheckMetrics getInstance() {
        return Holder.INSTANCE;
    }

    // Entity-level outcome counters.
    private final LongAdder checks = new LongAdder();
    private final LongAdder clean = new LongAdder();
    private final LongAdder dirty = new LongAdder();
    private final LongAdder identityMatches = new LongAdder();
    private final LongAdder cacheMisses = new LongAdder();

    // Update mode breakdown.
    private final LongAdder entityModeChecks = new LongAdder();
    private final LongAdder fieldModeChecks = new LongAdder();

    // Dirty check strategy breakdown.
    private final LongAdder instanceStrategyChecks = new LongAdder();
    private final LongAdder valueStrategyChecks = new LongAdder();

    // Field-level counters.
    private final LongAdder fieldComparisons = new LongAdder();
    private final LongAdder fieldClean = new LongAdder();
    private final LongAdder fieldDirty = new LongAdder();

    // Shape counters.
    private final LongAdder shapes = new LongAdder();
    private final ConcurrentMap<String, LongAdder> shapesPerEntity = new ConcurrentHashMap<>();

    // Per-entity configuration.
    record EntityConfig(String updateMode, String dirtyCheck, int maxShapes) {}
    private final ConcurrentMap<String, EntityConfig> entityConfigs = new ConcurrentHashMap<>();

    private DirtyCheckMetrics() {
        try {
            MBeanServer server = ManagementFactory.getPlatformMBeanServer();
            ObjectName name = new ObjectName("st.orm:type=DirtyCheckMetrics");
            if (!server.isRegistered(name)) {
                server.registerMBean(this, name);
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to register DirtyCheckMetrics MBean: {}", e.getMessage());
        }
    }

    // -- Registration methods --

    /**
     * Registers the effective dirty check configuration for the given entity type.
     *
     * @param entityType the simple class name of the entity type.
     * @param updateMode the effective update mode name.
     * @param dirtyCheck the effective dirty check strategy name.
     * @param maxShapes the configured maximum number of update shapes.
     */
    public void registerEntity(String entityType, String updateMode, String dirtyCheck, int maxShapes) {
        entityConfigs.put(entityType, new EntityConfig(updateMode, dirtyCheck, maxShapes));
    }

    // -- Recording methods --

    public void recordClean() {
        checks.increment();
        clean.increment();
    }

    public void recordCleanIdentityMatch() {
        checks.increment();
        clean.increment();
        identityMatches.increment();
    }

    public void recordDirty() {
        checks.increment();
        dirty.increment();
    }

    public void recordDirtyCacheMiss() {
        checks.increment();
        dirty.increment();
        cacheMisses.increment();
    }

    public void recordEntityModeCheck() {
        entityModeChecks.increment();
    }

    public void recordFieldModeCheck() {
        fieldModeChecks.increment();
    }

    public void recordInstanceStrategyCheck() {
        instanceStrategyChecks.increment();
    }

    public void recordValueStrategyCheck() {
        valueStrategyChecks.increment();
    }

    public void recordFieldClean() {
        fieldComparisons.increment();
        fieldClean.increment();
    }

    public void recordFieldDirty() {
        fieldComparisons.increment();
        fieldDirty.increment();
    }

    public void recordNewShape(String entityType) {
        shapes.increment();
        shapesPerEntity.computeIfAbsent(entityType, k -> new LongAdder()).increment();
    }

    // -- MXBean getters --

    @Override
    public long getChecks() {
        return checks.sum();
    }

    @Override
    public long getClean() {
        return clean.sum();
    }

    @Override
    public long getDirty() {
        return dirty.sum();
    }

    @Override
    public long getCleanRatioPercent() {
        long c = clean.sum();
        long d = dirty.sum();
        long total = c + d;
        return total == 0 ? 0 : (c * 100 / total);
    }

    @Override
    public long getIdentityMatches() {
        return identityMatches.sum();
    }

    @Override
    public long getCacheMisses() {
        return cacheMisses.sum();
    }

    @Override
    public long getEntityModeChecks() {
        return entityModeChecks.sum();
    }

    @Override
    public long getFieldModeChecks() {
        return fieldModeChecks.sum();
    }

    @Override
    public long getInstanceStrategyChecks() {
        return instanceStrategyChecks.sum();
    }

    @Override
    public long getValueStrategyChecks() {
        return valueStrategyChecks.sum();
    }

    @Override
    public long getFieldComparisons() {
        return fieldComparisons.sum();
    }

    @Override
    public long getFieldClean() {
        return fieldClean.sum();
    }

    @Override
    public long getFieldDirty() {
        return fieldDirty.sum();
    }

    @Override
    public long getEntityTypes() {
        return shapesPerEntity.size();
    }

    @Override
    public long getShapes() {
        return shapes.sum();
    }

    @Override
    public Map<String, Long> getShapesPerEntity() {
        return shapesPerEntity.entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().sum()));
    }

    @Override
    public Map<String, String> getUpdateModePerEntity() {
        return entityConfigs.entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().updateMode()));
    }

    @Override
    public Map<String, String> getDirtyCheckPerEntity() {
        return entityConfigs.entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().dirtyCheck()));
    }

    @Override
    public Map<String, Integer> getMaxShapesPerEntity() {
        return entityConfigs.entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().maxShapes()));
    }

    @Override
    public void reset() {
        checks.reset();
        clean.reset();
        dirty.reset();
        identityMatches.reset();
        cacheMisses.reset();
        entityModeChecks.reset();
        fieldModeChecks.reset();
        instanceStrategyChecks.reset();
        valueStrategyChecks.reset();
        fieldComparisons.reset();
        fieldClean.reset();
        fieldDirty.reset();
        shapes.reset();
        shapesPerEntity.clear();
    }
}
