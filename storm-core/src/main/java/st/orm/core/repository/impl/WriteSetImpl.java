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

import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.groupingBy;

import java.lang.invoke.MethodType;
import java.lang.reflect.ParameterizedType;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.Entity;
import st.orm.FK;
import st.orm.GenerationStrategy;
import st.orm.PK;
import st.orm.Persist;
import st.orm.PersistenceException;
import st.orm.Ref;
import st.orm.WriteSet;
import st.orm.core.repository.EntityRepository;
import st.orm.core.repository.RepositoryLookup;
import st.orm.core.spi.ORMReflection;
import st.orm.core.spi.Providers;
import st.orm.core.spi.RowIdentity;
import st.orm.core.template.Column;
import st.orm.core.template.Model;
import st.orm.core.template.ORMTemplate;
import st.orm.mapping.RecordField;
import st.orm.mapping.RecordType;

/**
 * Default implementation of {@link WriteSet}.
 *
 * <p>Resolves the dependency graph of the passed entities, partitions it into topological levels, and delegates each
 * level to the existing per-type repository batch operations. Generated primary keys are propagated to dependent
 * records by rebuilding the immutable records with the keyed instances, correlated by instance identity. For FK
 * components whose column value is carried by a component of the primary key (the junction table pattern), the
 * generated key is additionally written into the carrying key component.</p>
 *
 * <p>Instances are stateless per call (all resolution state is method-local; the per-type metadata cache is
 * concurrent) and can safely be shared across threads.</p>
 *
 * @since 1.13
 */
public final class WriteSetImpl implements WriteSet {

    private static final ORMReflection REFLECTION = Providers.getORMReflection();

    /** How the write set treats entities that are reachable but not part of the set. */
    private enum Action { INSERT, UPSERT, UPDATE, REMOVE }

    private final RepositoryLookup lookup;

    /**
     * Whether the lookup this write set writes through registers entity callbacks. A template without callbacks
     * never fires one, so the write paths skip the thread-scoped callback bookkeeping. A lookup that is not a
     * template cannot be inspected and is treated as callback-bearing.
     */
    private final boolean entityCallbacksRegistered;
    private final ConcurrentMap<Class<?>, TypeInfo> typeInfoCache = new ConcurrentHashMap<>();

    public WriteSetImpl(RepositoryLookup lookup) {
        this.lookup = requireNonNull(lookup, "lookup");
        this.entityCallbacksRegistered = !(lookup instanceof ORMTemplate template)
                || !template.entityCallbacks().isEmpty();
    }

    @Override
    public void insert(Iterable<? extends Entity<?>> entities) {
        // The caller asked for nothing back. Keys retrieved to satisfy dependent rows stay out of the entity
        // callbacks, so what a callback observes follows the method that was called rather than the shape of the
        // dependency graph.
        withoutObservedKeys(() -> executeOrdered(entities, Action.INSERT, false));
    }

    @Override
    public List<Entity<?>> insertAndFetch(Iterable<? extends Entity<?>> entities) {
        return fetchAndFire(() -> executeOrdered(entities, Action.INSERT, true));
    }

    @Override
    public <ID> List<ID> insertAndFetchIds(Iterable<? extends Entity<ID>> entities) {
        Execution execution = executeOrdered(entities, Action.INSERT, true);
        return fetchIds(execution);
    }

    @Override
    public void upsert(Iterable<? extends Entity<?>> entities) {
        withoutObservedKeys(() -> executeOrdered(entities, Action.UPSERT, false));
    }

    @Override
    public List<Entity<?>> upsertAndFetch(Iterable<? extends Entity<?>> entities) {
        return fetchAndFire(() -> executeOrdered(entities, Action.UPSERT, true));
    }

    @Override
    public <ID> List<ID> upsertAndFetchIds(Iterable<? extends Entity<ID>> entities) {
        Execution execution = executeOrdered(entities, Action.UPSERT, true);
        return fetchIds(execution);
    }

    @Override
    public void update(Iterable<? extends Entity<?>> entities) {
        executeUpdate(entities);
    }

    @Override
    public List<Entity<?>> updateAndFetch(Iterable<? extends Entity<?>> entities) {
        return fetchAndFire(() -> executeUpdate(entities));
    }

    @Override
    public void remove(Iterable<? extends Entity<?>> entities) {
        executeRemove(entities);
    }

    //
    // Graph resolution and execution for insert / upsert.
    //

    /**
     * The outcome of an executed write set: the passed entities in input order and the persisted view of every node,
     * keyed by instance identity, for id resolution during fetch.
     */
    private record Execution(List<Object> inputs, IdentityHashMap<Object, Object> persistedView) {}

    /**
     * A node of the resolved graph: the entity, whether it was passed explicitly, its unsaved dependencies (which
     * require key propagation) and its ordering-only dependencies on other set members (keyed rows that must be
     * written first, correlated by primary key).
     */
    static final class Node {
        final Object entity;
        boolean passed;
        final List<Dependency> dependencies = new ArrayList<>(4);
        final List<Node> orderingDependencies = new ArrayList<>(2);
        int level = -1;

        Node(Object entity, boolean passed) {
            this.entity = entity;
            this.passed = passed;
        }
    }

    /** An unsaved entity referenced through an FK component, together with the component to rebuild. */
    private record Dependency(FkEdge edge, Object target) {}

    private Execution executeOrdered(Iterable<? extends Entity<?>> entities, Action action,
                                     boolean fetchKeys) {
        var inputs = new ArrayList<>();
        entities.forEach(inputs::add);
        // Discover the members to write: explicit members plus unsaved entities transitively reachable through
        // insertable foreign key fields.
        var nodes = new IdentityHashMap<Object, Node>();
        var discoveryOrder = new ArrayList<Node>();
        var queue = new ArrayDeque<Node>();
        for (Object input : inputs) {
            Node node = nodes.get(input);
            if (node == null) {
                node = new Node(input, true);
                nodes.put(input, node);
                discoveryOrder.add(node);
                queue.add(node);
            } else {
                node.passed = true;
            }
        }
        while (!queue.isEmpty()) {
            Node node = queue.poll();
            TypeInfo info = typeInfo(node.entity.getClass());
            for (FkEdge edge : info.fkEdges) {
                Object target = resolveTarget(node.entity, edge, action);
                if (target == null || !isUnsaved(target)) {
                    continue;
                }
                if (!edge.written) {
                    throw new PersistenceException(("Foreign key component '%s.%s' is not insertable but references " +
                            "an unsaved %s, and no insertable primary key component carries its column value, so " +
                            "the write set cannot propagate the generated key. Persist the %s first and set its id " +
                            "explicitly.").formatted(
                                    node.entity.getClass().getSimpleName(), edge.name,
                                    target.getClass().getSimpleName(), target.getClass().getSimpleName()));
                }
                Node targetNode = nodes.get(target);
                if (targetNode == null) {
                    targetNode = new Node(target, false);
                    nodes.put(target, targetNode);
                    discoveryOrder.add(targetNode);
                    queue.add(targetNode);
                }
                node.dependencies.add(new Dependency(edge, target));
            }
        }
        linkOrderingDependencies(discoveryOrder, action);
        assignLevels(nodes, discoveryOrder);
        // A node's generated key is only fetched when something consumes it: a dependent node (key propagation) or
        // the caller (AndFetch). Everything else is written without fetch mode, keeping the write compatible with
        // dialects that cannot return generated keys for every generation strategy.
        var keyConsumers = new IdentityHashMap<Object, Boolean>();
        for (Node node : discoveryOrder) {
            for (Dependency dependency : node.dependencies) {
                keyConsumers.put(dependency.target(), Boolean.TRUE);
            }
        }
        // Execute level by level, batched per type. Discovered members are always inserted; explicit members are
        // inserted or upserted according to the action.
        var persistedView = new IdentityHashMap<>();
        for (var byType : groupByLevelAndType(discoveryOrder)) {
            for (var entry : byType.entrySet()) {
                TypeInfo info = typeInfo(entry.getKey());
                if (action == Action.UPSERT) {
                    // Discovered members are inserted; only explicit members carry upsert semantics.
                    persistBatch(info, entry.getValue().stream().filter(node -> !node.passed).toList(),
                            persistedView, Action.INSERT, fetchKeys, keyConsumers);
                    persistBatch(info, entry.getValue().stream().filter(node -> node.passed).toList(),
                            persistedView, Action.UPSERT, fetchKeys, keyConsumers);
                } else {
                    persistBatch(info, entry.getValue(), persistedView, Action.INSERT, fetchKeys, keyConsumers);
                }
            }
        }
        return new Execution(inputs, persistedView);
    }

    /**
     * Records ordering-only dependencies between set members correlated by primary key. A member with a preserved
     * primary key may be referenced by another member through its key rather than by instance; such a reference
     * carries no key propagation, but the referenced row must be written first to satisfy foreign key constraints.
     * A key is preserved when it is not generated, or when the member receives upsert semantics: an upsert matches
     * on the provided key instead of generating a new one, so an explicitly passed keyed member of an upsert set is
     * orderable even when its key column is auto-generated. A member whose key propagation still writes into its
     * primary key (a junction row awaiting a parent's generated key) carries a transient key and is not registered.
     */
    private void linkOrderingDependencies(List<Node> discoveryOrder, Action action) {
        var keyedMembers = new HashMap<TypeIdKey, Node>();
        for (Node node : discoveryOrder) {
            TypeInfo info = typeInfo(node.entity.getClass());
            boolean keyPreserved = !info.autoGeneratedPrimaryKey || (action == Action.UPSERT && node.passed);
            if (keyPreserved && node.dependencies.stream().noneMatch(dependency ->
                    writesPrimaryKey(info, dependency.edge()))) {
                Object id = ((Entity<?>) node.entity).id();
                if (!REFLECTION.isDefaultValue(id)) {
                    keyedMembers.put(new TypeIdKey(node.entity.getClass(), id), node);
                }
            }
        }
        if (keyedMembers.isEmpty()) {
            return;
        }
        for (Node node : discoveryOrder) {
            TypeInfo info = typeInfo(node.entity.getClass());
            for (FkEdge edge : info.fkEdges) {
                Object targetId = resolveTargetId(node.entity, edge);
                if (targetId == null || REFLECTION.isDefaultValue(targetId)) {
                    continue;
                }
                Node keyedMember = keyedMembers.get(new TypeIdKey(edge.targetType, targetId));
                if (keyedMember != null && keyedMember != node) {
                    node.orderingDependencies.add(keyedMember);
                }
            }
        }
    }

    /** Groups the nodes into per-level maps of type to nodes, preserving discovery order within each group. */
    private static List<Map<Class<?>, List<Node>>> groupByLevelAndType(List<Node> nodes) {
        int maxLevel = nodes.stream().mapToInt(node -> node.level).max().orElse(-1);
        var levels = new ArrayList<Map<Class<?>, List<Node>>>(maxLevel + 1);
        for (int level = 0; level <= maxLevel; level++) {
            levels.add(new LinkedHashMap<>());
        }
        for (Node node : nodes) {
            levels.get(node.level).computeIfAbsent(node.entity.getClass(), type -> new ArrayList<>()).add(node);
        }
        return levels;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void persistBatch(TypeInfo info,
                              List<Node> nodes,
                              IdentityHashMap<Object, Object> persistedView,
                              Action action,
                              boolean fetchKeys,
                              IdentityHashMap<Object, Boolean> keyConsumers) {
        if (nodes.isEmpty()) {
            return;
        }
        var prepared = new ArrayList<>(nodes.size());
        for (Node node : nodes) {
            prepared.add(propagateKeys(node, persistedView));
        }
        EntityRepository repository = info.repository;
        boolean keysNeeded = info.autoGeneratedPrimaryKey && nodes.stream().anyMatch(
                node -> keyConsumers.containsKey(node.entity) || (fetchKeys && node.passed));
        if (keysNeeded) {
            // The fetch-ids operations return the ids in input order; the same positional contract is relied upon
            // by the repository implementations themselves (see JoinedEntityHelper).
            List<?> ids = action == Action.UPSERT
                    ? repository.upsertAndFetchIds(prepared)
                    : repository.insertAndFetchIds(prepared);
            for (int i = 0; i < nodes.size(); i++) {
                persistedView.put(nodes.get(i).entity, withPrimaryKey(info, prepared.get(i), ids.get(i)));
            }
        } else {
            if (action == Action.UPSERT) {
                repository.upsert(prepared);
            } else {
                repository.insert(prepared);
            }
            for (int i = 0; i < nodes.size(); i++) {
                persistedView.put(nodes.get(i).entity, prepared.get(i));
            }
        }
    }

    /**
     * Rebuilds the node's entity with every unsaved FK reference replaced by its persisted counterpart.
     *
     * <p>The rebuild descends the component paths of the recorded dependencies, whose intermediate components are
     * non-null: a dependency is only recorded where {@link #valueAt(Object, int[])} resolved a non-null target
     * through the same path, and records are immutable.</p>
     */
    private Object propagateKeys(Node node, IdentityHashMap<Object, Object> persistedView) {
        Object entity = node.entity;
        for (Dependency dependency : node.dependencies) {
            Object persisted = persistedView.get(dependency.target());
            if (persisted == null) {
                // Level ordering guarantees dependencies are persisted first; this indicates an internal error.
                throw new PersistenceException("Internal error: dependency %s of %s has not been persisted."
                        .formatted(dependency.target().getClass().getSimpleName(),
                                entity.getClass().getSimpleName()));
            }
            FkEdge edge = dependency.edge();
            // Wrapping the persisted instance preserves its concrete type (which may be a subtype of the declared
            // component type) and hands dependents a loaded ref rather than an id-only one.
            Object newValue = edge.ref
                    ? Ref.of((Entity<?>) persisted)
                    : persisted;
            entity = RecordRebuilder.withComponent(entity, edge.path, newValue);
            if (edge.keyPath != null) {
                // The component's column value is carried by the primary key; write the generated key into the
                // carrier so the insert binds it.
                entity = RecordRebuilder.withComponent(entity, edge.keyPath, ((Entity<?>) persisted).id());
            }
        }
        return entity;
    }

    /**
     * Determines whether propagating the given edge rewrites the entity's primary key: either the edge itself is a
     * primary key component (a key that is also a foreign key) or its generated key is carried by a primary key
     * component (a junction row).
     */
    private static boolean writesPrimaryKey(TypeInfo info, FkEdge edge) {
        if (info.primaryKeyIndex < 0) {
            return false;
        }
        return edge.path[0] == info.primaryKeyIndex
                || (edge.keyPath != null && edge.keyPath[0] == info.primaryKeyIndex);
    }

    //
    // Update.
    //

    private Execution executeUpdate(Iterable<? extends Entity<?>> entities) {
        var inputs = new ArrayList<>();
        var byType = new LinkedHashMap<Class<?>, List<Object>>();
        for (var entity : entities) {
            if (isUnsaved(entity)) {
                throw new PersistenceException(("Cannot update unsaved %s. Its primary key is the default value; " +
                        "insert it instead, or use upsert.").formatted(entity.getClass().getSimpleName()));
            }
            inputs.add(entity);
            byType.computeIfAbsent(entity.getClass(), type -> new ArrayList<>()).add(entity);
        }
        for (var entry : byType.entrySet()) {
            update(typeInfo(entry.getKey()).repository, entry.getValue());
        }
        var persistedView = new IdentityHashMap<>();
        for (Object input : inputs) {
            persistedView.put(input, input);
        }
        return new Execution(inputs, persistedView);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void update(EntityRepository repository, List<Object> batch) {
        repository.update(batch);
    }

    //
    // Remove.
    //

    private void executeRemove(Iterable<? extends Entity<?>> entities) {
        // Members are correlated by primary key rather than instance identity: two instances describing the same row
        // are removed once, and dependencies hold regardless of which instance a member embeds.
        var members = new LinkedHashMap<TypeIdKey, Object>();
        for (var entity : entities) {
            if (isUnsaved(entity)) {
                throw new PersistenceException(("Cannot remove unsaved %s. Its primary key is the default value, " +
                        "so it does not describe a database row.").formatted(entity.getClass().getSimpleName()));
            }
            members.putIfAbsent(new TypeIdKey(entity.getClass(), entity.id()), entity);
        }
        // Build member-to-member dependencies via FK values; children must be removed before their parents.
        var nodes = new IdentityHashMap<Object, Node>();
        var order = new ArrayList<Node>();
        for (Object member : members.values()) {
            Node node = new Node(member, true);
            nodes.put(member, node);
            order.add(node);
        }
        for (Node node : order) {
            TypeInfo info = typeInfo(node.entity.getClass());
            for (FkEdge edge : info.fkEdges) {
                Object targetId = resolveTargetId(node.entity, edge);
                if (targetId == null) {
                    continue;
                }
                Object parent = members.get(new TypeIdKey(edge.targetType, targetId));
                if (parent != null && parent != node.entity) {
                    node.orderingDependencies.add(nodes.get(parent));
                }
            }
        }
        assignLevels(nodes, order);
        // Reverse level order: the deepest dependents go first, their referenced members last.
        List<Map<Class<?>, List<Node>>> levels = groupByLevelAndType(order);
        for (int level = levels.size() - 1; level >= 0; level--) {
            for (var entry : levels.get(level).entrySet()) {
                remove(typeInfo(entry.getKey()).repository,
                        entry.getValue().stream().map(node -> node.entity).toList());
            }
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void remove(EntityRepository repository, List<Object> batch) {
        repository.remove(batch);
    }

    /**
     * Key correlating members by database row rather than by instance. The id is normalized through
     * {@link RowIdentity}: comparing raw ids would make row identity depend on every non-key column of an
     * entity-typed key, so two representations of the same row would fail to correlate whenever such a column does
     * not round-trip bit-exact (a second-precision timestamp column, a database-managed column, a numeric scale
     * difference).
     */
    private record TypeIdKey(Class<?> type, Object id) {
        TypeIdKey {
            id = RowIdentity.normalize(id);
        }
    }

    //
    // Shared machinery.
    //

    /**
     * Assigns each node the length of its longest dependency chain, so that a node always lands on a higher level
     * than everything it depends on. Fails fast when a dependency cycle prevents an ordering.
     */
    static void assignLevels(IdentityHashMap<Object, Node> nodes, List<Node> order) {
        var remaining = new ArrayList<>(order);
        while (!remaining.isEmpty()) {
            boolean progressed = false;
            var next = new ArrayList<Node>();
            for (Node node : remaining) {
                int level = 0;
                boolean ready = true;
                for (Dependency dependency : node.dependencies) {
                    Node dependencyNode = nodes.get(dependency.target());
                    if (dependencyNode.level < 0) {
                        ready = false;
                        break;
                    }
                    level = Math.max(level, dependencyNode.level + 1);
                }
                for (Node dependencyNode : node.orderingDependencies) {
                    if (!ready) {
                        break;
                    }
                    if (dependencyNode.level < 0) {
                        ready = false;
                        break;
                    }
                    level = Math.max(level, dependencyNode.level + 1);
                }
                if (ready) {
                    node.level = level;
                    progressed = true;
                } else {
                    next.add(node);
                }
            }
            if (!progressed) {
                String cycle = next.stream()
                        .limit(8)
                        .map(node -> "%s@%08x".formatted(node.entity.getClass().getSimpleName(),
                                System.identityHashCode(node.entity)))
                        .reduce((a, b) -> a + ", " + b)
                        .orElse("");
                throw new PersistenceException(("Cannot determine a valid write order: the foreign key dependencies " +
                        "among [%s] form a cycle. Break the cycle by persisting one side first, or by referencing " +
                        "one side through an id-only Ref.").formatted(cycle));
            }
            remaining = next;
        }
    }

    /**
     * Resolves the entity instance referenced by the given FK component, or {@code null} when nothing is referenced
     * or the reference is keyed by id only. Id-only refs carrying a default id cannot be discovered and fail fast
     * for insert and upsert.
     */
    @Nullable
    private Object resolveTarget(Object entity, FkEdge edge, Action action) {
        Object value = valueAt(entity, edge.path);
        if (value == null) {
            return null;
        }
        if (edge.ref) {
            Ref<?> ref = (Ref<?>) value;
            Object wrapped = ref.getOrNull();
            if (wrapped != null) {
                return wrapped;
            }
            if ((action == Action.INSERT || action == Action.UPSERT) && REFLECTION.isDefaultValue(ref.id())) {
                throw new PersistenceException(("Foreign key component '%s.%s' holds an id-only Ref with a default " +
                        "id. An id-only Ref cannot describe a new %s; wrap the instance instead: Ref.of(entity).")
                        .formatted(entity.getClass().getSimpleName(), edge.name,
                                edge.targetType.getSimpleName()));
            }
            return null;
        }
        return value;
    }

    /** Resolves the primary key value referenced by the given FK component, or {@code null}. */
    @Nullable
    private Object resolveTargetId(Object entity, FkEdge edge) {
        Object value = valueAt(entity, edge.path);
        if (value == null) {
            return null;
        }
        if (edge.ref) {
            return ((Ref<?>) value).id();
        }
        return ((Entity<?>) value).id();
    }

    private boolean isUnsaved(Object entity) {
        TypeInfo info = typeInfo(entity.getClass());
        return info.autoGeneratedPrimaryKey && isDefaultPrimaryKey(info.model, ((Entity<?>) entity).id());
    }

    @SuppressWarnings("unchecked")
    private static <ID> boolean isDefaultPrimaryKey(Model<?, ID> model, @Nullable Object id) {
        return model.isDefaultPrimaryKey((ID) id);
    }

    @Nullable
    private Object valueAt(Object record, int[] path) {
        Object current = record;
        for (int index : path) {
            if (current == null) {
                return null;
            }
            current = REFLECTION.getRecordValue(current, index);
        }
        return current;
    }

    /** Rebuilds the entity with the given primary key. */
    private Object withPrimaryKey(TypeInfo info, Object entity, Object pk) {
        return RecordRebuilder.withComponent(entity, info.primaryKeyIndex, pk);
    }

    //
    // Fetch support.
    //

    /** Reports the primary keys of the passed entities from the persisted view, in input order. */
    @SuppressWarnings("unchecked")
    private <ID> List<ID> fetchIds(Execution execution) {
        var result = new ArrayList<ID>(execution.inputs().size());
        for (Object input : execution.inputs()) {
            Object persisted = requireNonNull(execution.persistedView().get(input), "persisted view");
            result.add((ID) ((Entity<?>) persisted).id());
        }
        return result;
    }

    /**
     * Reports the passed entities as they exist in the database after the write, firing the entity callbacks against
     * the rows that were read back.
     *
     * <p>When callbacks are waiting, every member the execution wrote is read back rather than only the passed ones.
     * A write set pulls in unsaved entities reachable from those it is given, and a callback must not observe
     * something different depending on whether its entity was passed or reached by discovery.</p>
     */
    private List<Entity<?>> fetchAndFire(Supplier<Execution> write) {
        if (!entityCallbacksRegistered) {
            Execution execution = write.get();
            return report(execution, readRows(passedMembers(execution)));
        }
        var observed = new ArrayList<Entity<?>>();
        return CallbackSupport.fetchAndFire(() -> {
            Execution execution = write.get();
            Collection<Object> members = CallbackSupport.hasDeferred()
                    ? execution.persistedView().values()
                    : passedMembers(execution);
            var rows = readRows(members);
            observed.addAll(rows.values());
            return report(execution, rows);
        }, result -> observed);
    }

    /** Runs the write with retrieved keys withheld from the callbacks, skipping the scope when none are registered. */
    private void withoutObservedKeys(Supplier<Execution> write) {
        if (entityCallbacksRegistered) {
            CallbackSupport.withoutObservedKeys(write);
        } else {
            write.get();
        }
    }

    /**
     * The persisted views of the passed entities, carrying the keys the database assigned, so rows are read back
     * through them rather than through the instances that were passed in.
     */
    private List<Object> passedMembers(Execution execution) {
        return execution.inputs().stream()
                .map(input -> requireNonNull(execution.persistedView().get(input), "persisted view"))
                .toList();
    }

    /** Reads the given members back from the database, indexed by type and primary key. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private Map<TypeIdKey, Entity<?>> readRows(Collection<Object> members) {
        // Collect the ids per type, preserving first-seen type order.
        var idsByType = new LinkedHashMap<Class<?>, List<Object>>();
        for (Object member : members) {
            idsByType.computeIfAbsent(member.getClass(), type -> new ArrayList<>())
                    .add(((Entity<?>) member).id());
        }
        var rows = new HashMap<TypeIdKey, Entity<?>>();
        for (var entry : idsByType.entrySet()) {
            EntityRepository repository = typeInfo(entry.getKey()).repository;
            for (Object entity : (List<Object>) repository.findAllById(entry.getValue())) {
                Entity<?> row = (Entity<?>) entity;
                rows.put(new TypeIdKey(entry.getKey(), row.id()), row);
            }
        }
        return rows;
    }

    /** Reports the passed entities from the rows that were read back, in input order. */
    private List<Entity<?>> report(Execution execution, Map<TypeIdKey, Entity<?>> rows) {
        var result = new ArrayList<Entity<?>>(execution.inputs().size());
        for (Object input : execution.inputs()) {
            Object id = ((Entity<?>) requireNonNull(execution.persistedView().get(input), "persisted view")).id();
            Entity<?> row = rows.get(new TypeIdKey(input.getClass(), id));
            if (row == null) {
                throw new PersistenceException("Failed to fetch %s with id %s after write."
                        .formatted(input.getClass().getSimpleName(), id));
            }
            result.add(row);
        }
        return result;
    }

    //
    // Per-type metadata.
    //

    /**
     * An FK component of an entity type: the component path from the root record, its kind and its target type.
     * A component whose column value is carried by the primary key (typically a field of a composite key, as in a
     * junction table) records the carrier's path as {@code keyPath}; generated keys propagate into the carrier rather
     * than through the component itself. {@code written} tells whether the value of the component reaches the row, in
     * a column of its own or in the key.
     */
    private record FkEdge(int[] path, String name, String fieldPath, boolean ref, Class<? extends Data> targetType,
                          boolean written, int @Nullable [] keyPath) {}

    private static final class TypeInfo {
        final Model<?, ?> model;
        @SuppressWarnings("rawtypes")
        final EntityRepository repository;
        final boolean autoGeneratedPrimaryKey;
        final int primaryKeyIndex;
        final List<FkEdge> fkEdges;

        @SuppressWarnings("unchecked")
        TypeInfo(RepositoryLookup lookup, Class<?> type) {
            this.repository = lookup.entity((Class<Entity<Object>>) type);
            this.model = repository.model();
            this.autoGeneratedPrimaryKey = model.declaredColumns().stream()
                    .filter(Column::primaryKey)
                    .anyMatch(column -> column.generation() != GenerationStrategy.NONE);
            RecordType recordType = REFLECTION.getRecordType(type);
            int primaryKeyFieldIndex = -1;
            List<RecordField> fields = recordType.fields();
            for (int i = 0; i < fields.size(); i++) {
                if (fields.get(i).isAnnotationPresent(PK.class)) {
                    primaryKeyFieldIndex = i;
                    break;
                }
            }
            if (autoGeneratedPrimaryKey && primaryKeyFieldIndex < 0) {
                throw new PersistenceException(("Cannot use %s in a write set: its primary key is auto-generated " +
                        "but no @PK component was found to carry the generated key.").formatted(type.getSimpleName()));
            }
            this.primaryKeyIndex = primaryKeyFieldIndex;
            var edges = new ArrayList<FkEdge>();
            collectFkEdges(recordType, new ArrayList<>(), new ArrayList<>(), true, edges);
            resolveKeyCarriers(recordType, edges);
            this.fkEdges = List.copyOf(edges);
        }

        /**
         * Resolves, for each FK component whose column the primary key writes, the key component that carries the value,
         * as in a junction table whose key columns live inside a composite primary key. Components with a carrier can
         * join insert discovery; the generated key is propagated into the carrier instead of through the component
         * itself. A key component that is a reference itself needs no carrier, as it is discovered on its own.
         */
        private void resolveKeyCarriers(RecordType recordType, List<FkEdge> edges) {
            if (primaryKeyIndex < 0) {
                return;
            }
            List<Column> primaryKeyColumns = model.declaredColumns().stream()
                    .filter(Column::primaryKey)
                    .toList();
            var carrierByColumnName = carriersByColumnName(recordType, primaryKeyColumns);
            // Group the FK columns by the component they belong to; a component mapping to multiple columns
            // references a composite key, which cannot be carried by a single primary key field.
            var foreignKeyColumnsByFieldPath = model.declaredColumns().stream()
                    .filter(Column::foreignKey)
                    .collect(groupingBy(column -> column.metamodel().fieldPath()));
            for (int i = 0; i < edges.size(); i++) {
                FkEdge edge = edges.get(i);
                List<Column> edgeColumns = foreignKeyColumnsByFieldPath.getOrDefault(edge.fieldPath, List.of());
                if (edgeColumns.size() != 1 || edgeColumns.getFirst().insertable()) {
                    continue;
                }
                Column edgeColumn = edgeColumns.getFirst();
                var primaryKeyColumn = primaryKeyColumns.stream()
                        .filter(column -> column.name().equals(edgeColumn.name()))
                        .findFirst();
                if (primaryKeyColumn.isPresent()) {
                    boolean sameType = wrap(primaryKeyColumn.get().persistedType()).equals(wrap(edgeColumn.persistedType()));
                    int[] carrier = sameType ? carrierByColumnName.get(edgeColumn.name()) : null;
                    edges.set(i, new FkEdge(edge.path, edge.name, edge.fieldPath, edge.ref, edge.targetType,
                            carrier != null || primaryKeyColumn.get().foreignKey(), carrier));
                }
            }
        }

        /**
         * Returns the path of the primary key field that holds the value of each key column. The result is empty where
         * the fields and the columns of the key do not correspond one to one.
         */
        private Map<String, int[]> carriersByColumnName(RecordType recordType, List<Column> primaryKeyColumns) {
            List<int[]> leafPaths = primaryKeyLeafPaths(recordType.fields().get(primaryKeyIndex), primaryKeyIndex);
            if (leafPaths == null || leafPaths.size() != primaryKeyColumns.size()) {
                return Map.of();
            }
            var carrierByColumnName = new HashMap<String, int[]>();
            for (int i = 0; i < primaryKeyColumns.size(); i++) {
                Column column = primaryKeyColumns.get(i);
                RecordField leafField = fieldAt(recordType, leafPaths.get(i));
                // The leaf fields correspond to the primary key columns by declaration order; a type mismatch
                // indicates the correspondence does not hold, in which case no carriers are resolved.
                if (!wrap(leafField.type()).equals(wrap(column.persistedType()))) {
                    return Map.of();
                }
                carrierByColumnName.put(column.name(), leafPaths.get(i));
            }
            return carrierByColumnName;
        }
    }

    /**
     * Returns the paths of the scalar leaf components of the primary key field, in declaration order, or
     * {@code null} when the key contains entity, ref or FK components: such keys carry their own edges and need
     * no carrier resolution.
     */
    @Nullable
    private static List<int[]> primaryKeyLeafPaths(RecordField primaryKeyField, int primaryKeyIndex) {
        var leaves = new ArrayList<int[]>();
        var path = new ArrayList<Integer>();
        path.add(primaryKeyIndex);
        if (!collectScalarLeaves(primaryKeyField, path, leaves)) {
            return null;
        }
        return leaves;
    }

    private static boolean collectScalarLeaves(RecordField field,
                                               List<Integer> path,
                                               List<int[]> leaves) {
        if (field.isAnnotationPresent(FK.class)
                || Entity.class.isAssignableFrom(field.type())
                || Ref.class.isAssignableFrom(field.type())) {
            return false;
        }
        var nested = REFLECTION.findRecordType(field.type());
        if (nested.isEmpty()) {
            leaves.add(toArray(path));
            return true;
        }
        List<RecordField> fields = nested.get().fields();
        for (int i = 0; i < fields.size(); i++) {
            path.add(i);
            boolean scalar = collectScalarLeaves(fields.get(i), path, leaves);
            path.removeLast();
            if (!scalar) {
                return false;
            }
        }
        return true;
    }

    /** Returns the record field at the given component path, descending through nested records. */
    private static RecordField fieldAt(RecordType rootType, int[] path) {
        RecordField field = rootType.fields().get(path[0]);
        for (int depth = 1; depth < path.length; depth++) {
            RecordField parent = field;
            // Every path element but the last addresses a nested record; a non-record here means the path is malformed.
            RecordType nested = REFLECTION.findRecordType(parent.type()).orElseThrow(() ->
                    new PersistenceException("Cannot resolve component path: '%s' is not a record.".formatted(parent.name())));
            field = nested.fields().get(path[depth]);
        }
        return field;
    }

    /** Returns the wrapper type for primitives, the type itself otherwise. */
    private static Class<?> wrap(Class<?> type) {
        if (!type.isPrimitive()) {
            return type;
        }
        return MethodType.methodType(type).wrap().returnType();
    }

    private TypeInfo typeInfo(Class<?> type) {
        return typeInfoCache.computeIfAbsent(type, key -> new TypeInfo(lookup, key));
    }

    /**
     * Collects the FK components of the given record type, recursing into inline records. The {@code insertable}
     * flag tracks inherited {@code @Persist} semantics: an inline component marked non-insertable propagates to its
     * children.
     */
    private static void collectFkEdges(RecordType recordType,
                                List<Integer> path,
                                List<String> nameParts,
                                boolean insertable,
                                List<FkEdge> edges) {
        List<RecordField> fields = recordType.fields();
        for (int i = 0; i < fields.size(); i++) {
            RecordField field = fields.get(i);
            Persist persist = field.getAnnotation(Persist.class);
            boolean fieldInsertable = insertable && (persist == null || persist.insertable());
            if (field.isAnnotationPresent(FK.class)) {
                path.add(i);
                nameParts.add(field.name());
                String fieldPath = String.join(".", nameParts);
                if (Ref.class.isAssignableFrom(field.type())) {
                    // Only refs to entities can act as write-set edges; refs to projections merely bind their id.
                    Class<? extends Data> targetType = refTargetType(field);
                    if (Entity.class.isAssignableFrom(targetType)) {
                        edges.add(new FkEdge(toArray(path), field.name(), fieldPath, true, targetType,
                                fieldInsertable, null));
                    }
                } else if (field.isDataType() && Entity.class.isAssignableFrom(field.type())) {
                    //noinspection unchecked
                    edges.add(new FkEdge(toArray(path), field.name(), fieldPath, false,
                            (Class<? extends Data>) field.type(), fieldInsertable, null));
                }
                nameParts.removeLast();
                path.removeLast();
                continue;
            }
            if (Entity.class.isAssignableFrom(field.type()) || Ref.class.isAssignableFrom(field.type())) {
                // Entity and Ref components without @FK are not write-set edges.
                continue;
            }
            // Recurse into inline records (including composite primary keys), which may carry FK components.
            var nested = REFLECTION.findRecordType(field.type());
            if (nested.isPresent()) {
                path.add(i);
                nameParts.add(field.name());
                collectFkEdges(nested.get(), path, nameParts, fieldInsertable, edges);
                nameParts.removeLast();
                path.removeLast();
            }
        }
    }

    private static int[] toArray(List<Integer> path) {
        int[] result = new int[path.size()];
        for (int i = 0; i < path.size(); i++) {
            result[i] = path.get(i);
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private static Class<? extends Data> refTargetType(RecordField field) {
        if (field.genericType() instanceof ParameterizedType parameterizedType
                && parameterizedType.getActualTypeArguments().length == 1
                && parameterizedType.getActualTypeArguments()[0] instanceof Class<?> targetType
                && Data.class.isAssignableFrom(targetType)) {
            return (Class<? extends Data>) targetType;
        }
        throw new PersistenceException("Cannot determine the target type of Ref component '%s.%s'; found '%s'."
                .formatted(field.declaringType().getSimpleName(), field.name(), field.genericType()));
    }
}
