import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

# Entity Cache

Storm maintains a transaction-scoped entity cache that optimizes database interactions. The cache is a pure performance optimization: it never changes the semantics of your transactions. What you read from the database is exactly what you would read without caching; the cache simply avoids redundant work.

## Design Principles

**Semantics-preserving:** The cache is carefully designed to align with your chosen transaction isolation level. At `READ_COMMITTED` or lower, you see fresh data on every read; the cache won't return stale instances. At `REPEATABLE_READ` or higher, returning cached instances is safe and matches what the database guarantees.

**Transparent:** You don't need to manage the cache. It's automatically scoped to the transaction and cleared on commit or rollback. There's no flush, no detach, no merge. Just predictable behavior aligned with your isolation level.

**Multi-purpose:** The cache serves four complementary goals:

1. **Query optimization:** Avoid redundant database round-trips for the same entity
2. **Hydration optimization:** Skip entity construction when a cached instance exists
3. **Identity preservation:** Same database row returns the same object instance
4. **Dirty checking:** Track observed state for efficient updates

## How It Works

When you read an entity within a transaction, Storm stores it in a transaction-local cache keyed by primary key:

```
┌─────────────────────────────────────────────────────────────────────────┐
│                        Transaction Scope                                │
│                                                                         │
│   ┌──────────────┐                      ┌──────────────────────────┐    │
│   │   Database   │                      │      Entity Cache        │    │
│   └──────┬───────┘                      │  ┌────────┬───────────┐  │    │
│          │                              │  │   PK   │  Entity   │  │    │
│          │  SELECT                      │  ├────────┼───────────┤  │    │
│          ▼                              │  │   1    │  User(1)  │  │    │
│   ┌──────────────┐    cache write       │  │   2    │  User(2)  │  │    │
│   │  User(id=1)  │ ─────────────────────▶  │   42   │  City(42) │  │    │
│   └──────────────┘                      │  └────────┴───────────┘  │    │
│                                         └──────────────────────────┘    │
│                                                    │                    │
│   ┌──────────────┐    cache read                   │                    │
│   │ findById(1)  │ ◀───────────────────────────────┘                    │
│   └──────────────┘    (no SQL)                                          │
│                                                                         │
└─────────────────────────────────────────────────────────────────────────┘
```

---

## Cache Behavior

Whether Storm returns cached instances depends on the transaction isolation level:

| Isolation Level | Cache Write | Cache Read |
|-----------------|-------------|------------|
| `READ_COMMITTED` or lower | If dirty checking enabled and the transaction accepts writes | No |
| `REPEATABLE_READ` or higher | Yes | Yes |

At `READ_COMMITTED` or lower, Storm fetches fresh data on every read. At `REPEATABLE_READ` or higher, cached instances are returned. This matches what the database guarantees at each isolation level.

When no isolation level is explicitly set, Storm uses the database default and fetches fresh data on each read. Most databases default to `READ_COMMITTED`.

A [read-only transaction](transactions.md#read-only-transactions) at `READ_COMMITTED` or lower keeps no rows. Storm refuses every `update` in it, so there is nothing to compare a row against, and a row the application has dropped can be collected while the transaction runs. A read-only transaction that streams a large table holds only the rows the application holds. The rule follows the transaction that owns the connection: a block that declares `readOnly = true` inside a read-write transaction joins it and keeps its rows, because an update can follow once the block ends.

---

## Query Optimization

The primary benefit of the entity cache is avoiding redundant database round-trips. When your code reads the same entity multiple times within a transaction, the cache short-circuits the second read. This matters most in business logic that navigates entity graphs, where the same parent entity may be reached through multiple paths.

### Repository Lookups

Repository methods that fetch by primary key check the cache first:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
transaction(isolation = REPEATABLE_READ) {
    val user = users.getById(1)      // Database query, result cached

    // ... other operations ...

    val sameUser = users.getById(1)  // Cache hit, no query
    // user === sameUser
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
transaction(TransactionOptions.defaults().withIsolation(REPEATABLE_READ), tx -> {
    var user = users.getById(1);      // Database query, result cached

    // ... other operations ...

    var sameUser = users.getById(1);  // Cache hit, no query
    // user == sameUser: the same instance
    return null;
});
```

</TabItem>
</Tabs>

This applies to:
- `findById()` / `getById()`
- `findByRef()` / `getByRef()`
- `findAllById()` / `findAllByRef()`

### Ref Resolution

When you call `fetch()` on a `Ref`, Storm checks the cache before querying:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
transaction(isolation = REPEATABLE_READ) {
    val order = orders.getById(orderId)

    // If the customer was already loaded in this transaction,
    // this returns the cached instance without a query
    val customer = order.customer.fetch()
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
transaction(TransactionOptions.defaults().withIsolation(REPEATABLE_READ), tx -> {
    var order = orders.getById(orderId);

    // If the customer was already loaded in this transaction,
    // this returns the cached instance without a query
    var customer = order.customer().fetch();
    return null;
});
```

</TabItem>
</Tabs>

This is particularly useful when navigating entity graphs where the same entity might be referenced multiple times.

A reference finds a row only where the transaction keeps one. In a read-only transaction at `READ_COMMITTED` or lower, which keeps none, `fetch()` queries the database. The references of one query result that point to the same row still share one fetch; a reference from a later query fetches the row again.

### Select Operations

Batch select operations benefit from cache-aware splitting. When you request multiple entities by ID, Storm partitions the IDs into cache hits and cache misses, queries the database only for the misses, and merges the results. This is transparent to the caller and reduces query size when some entities have already been loaded.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
transaction(isolation = REPEATABLE_READ) {
    // Load some users
    val user1 = users.getById(1)  // Cached
    val user2 = users.getById(2)  // Cached

    // Select users 1, 2, 3, 4, 5
    val loaded = users.findAllById(listOf(1, 2, 3, 4, 5))
    // Only queries for IDs 3, 4, 5 - returns cached instances for 1, 2
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
transaction(TransactionOptions.defaults().withIsolation(REPEATABLE_READ), tx -> {
    // Load some users
    var user1 = users.getById(1);  // Cached
    var user2 = users.getById(2);  // Cached

    // Select users 1, 2, 3, 4, 5
    var loaded = users.findAllById(List.of(1, 2, 3, 4, 5));
    // Only queries for IDs 3, 4, 5 - returns cached instances for 1, 2
    return null;
});
```

</TabItem>
</Tabs>

---

## Entity Identity

At `REPEATABLE_READ` and above, the cache ensures consistent entity identity within a transaction:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
transaction(isolation = REPEATABLE_READ) {
    val user1 = users.getById(1)
    val user2 = users.getById(1)

    // Same instance
    check(user1 === user2)

    // Also applies to entities loaded via relationships
    val order = orders.getById(orderId)
    val orderUser = order.user.fetch()

    if (order.user.id() == 1) {
        check(orderUser === user1)  // Same instance
    }
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
transaction(TransactionOptions.defaults().withIsolation(REPEATABLE_READ), tx -> {
    var user1 = users.getById(1);
    var user2 = users.getById(1);

    // Same instance
    assert user1 == user2;

    // Also applies to entities loaded via relationships
    var order = orders.getById(orderId);
    var orderUser = order.user().fetch();

    if (order.user().id() == 1) {
        assert orderUser == user1;  // Same instance
    }
    return null;
});
```

</TabItem>
</Tabs>

This identity guarantee simplifies application logic: you can use reference equality (`===` in Kotlin, `==` in Java) to check if two variables refer to the same database row.

The subtypes of a [sealed entity](polymorphism.md) share one cache, kept for the sealed type: a row read through the repository of the sealed type and through the repository of a subtype is the same instance, and a write through either invalidates it for both.

---

## Cache Invalidation

The cache must stay consistent with the database. Rather than trying to predict what the database will store after a mutation (which is impossible when triggers, computed columns, or version increments are involved), Storm invalidates the cache entry for any mutated entity. The next read fetches the authoritative state from the database.

### After Mutations

Insert, update, upsert, and delete operations invalidate the cache entry for the affected entity:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
transaction {
    val user = users.getById(1)     // Cached

    users.update(user.copy(name = "New Name"))
    // Cache entry invalidated

    val freshUser = users.getById(1) // Database query
    // freshUser has the database state (including any trigger modifications)
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
transaction(tx -> {
    var user = users.getById(1);     // Cached

    users.update(User_.builder(user).name("New Name").build());
    // Cache entry invalidated

    var freshUser = users.getById(1); // Database query
    // freshUser has the database state (including any trigger modifications)
    return null;
});
```

</TabItem>
</Tabs>

Why invalidate rather than update? The database may modify data in ways not visible to the application:
- Triggers can change values after INSERT/UPDATE
- Version fields are incremented by the database
- Default values and computed columns
- `ON UPDATE CURRENT_TIMESTAMP` constraints

By invalidating, the next read fetches the actual persisted state.

The [`update()`](queries.md#updating-rows-by-condition) and [`delete()`](queries.md#deleting-rows-by-condition) query builders name a table, not rows: they change the rows their conditions select without reading them. Once the statement runs, Storm evicts all entities of the builder's type observed in the transaction; entities of other types stay cached.

### Raw SQL Mutations

When you execute raw SQL mutations, Storm cannot determine which entities were affected:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
transaction {
    val user = users.getById(1)   // Cached
    val city = cities.getById(42)  // Cached

    // Raw SQL - Storm doesn't know what was affected
    orm.query("UPDATE user SET status = 'inactive' WHERE last_login < DATE '2025-01-01'").executeUpdate()

    // All caches cleared for safety
    val freshUser = users.getById(1)  // Database query
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
transaction(tx -> {
    var user = users.getById(1);   // Cached
    var city = cities.getById(42);  // Cached

    // Raw SQL - Storm doesn't know what was affected
    orm.query("UPDATE user SET status = 'inactive' WHERE last_login < DATE '2025-01-01'").executeUpdate();

    // All caches cleared for safety
    var freshUser = users.getById(1);  // Database query
    return null;
});
```

</TabItem>
</Tabs>

To preserve cache efficiency, prefer repository methods, and for a change to many rows the [`update()` builder](queries.md#updating-rows-by-condition): it names its type, so only the entities of that type are evicted.

---

## Memory Management

The entity cache is scoped to a single transaction and automatically discarded when the transaction commits or rolls back. You don't need to manage cache lifecycle; it's tied to the transaction boundary.

Within a transaction, memory is managed automatically based on what your code is using:

- Entities you're actively using stay cached
- Entities you've moved past can be reclaimed
- Memory usage stays proportional to your working set

### Retention Modes

The retention mode controls how long the JVM retains cached entities within a transaction.

The `default` mode retains entities for the duration of the transaction, which provides reliable dirty checking. The JVM may still reclaim entries under memory pressure. Switch to `light` only if you have memory-constrained transactions that load a very large number of entities and you are willing to trade dirty-checking accuracy for lower memory usage.

Configure retention behavior via `StormConfig` or system property:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val config = StormConfig.of(mapOf(ENTITY_CACHE_RETENTION to "light"))
val orm = ORMTemplate.of(dataSource, config)
```

</TabItem>
<TabItem value="java" label="Java">

```java
var config = StormConfig.of(Map.of(ENTITY_CACHE_RETENTION, "light"));
var orm = ORMTemplate.of(dataSource, config);
```

</TabItem>
</Tabs>

```bash
-Dstorm.entity_cache.retention=default   # Default
-Dstorm.entity_cache.retention=light
```

| Mode | Behavior | Use Case |
|------|----------|----------|
| `default` | Entries retained for the transaction duration (reclaimable under memory pressure) | Most applications |
| `light` | Entries may be cleaned up when entity is no longer referenced | Memory-constrained bulk operations |

### Impact on Dirty Checking

If an entity's cache entry is cleaned up before you call `update()`, Storm falls back to a full-row update. This is correct but less optimal. With the `default` retention mode, this rarely happens. If you use `light` retention and observe frequent fallbacks, consider:

- Switching to `default` retention
- Keeping references to entities until update
- Restructuring code to update sooner after reading

---

## Dirty Checking Integration

The entity cache serves a dual purpose beyond query optimization: it stores the original state of entities at the time they were read. This original state is the baseline for dirty checking. When you update an entity, Storm compares the new values against the cached original to determine which fields changed, producing a minimal UPDATE statement. Without the cache, Storm falls back to updating all columns.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
transaction {
    val user = users.getById(1)  // State observed and cached

    // Modify the entity
    val updated = user.copy(name = "New Name")

    // Storm compares against cached state
    users.update(updated)
    // With FIELD mode: UPDATE user SET name = ? WHERE id = ?
    // With ENTITY mode: Full row update, but skipped if unchanged
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
transaction(tx -> {
    var user = users.getById(1);  // State observed and cached

    // Modify the entity
    var updated = User_.builder(user).name("New Name").build();

    // Storm compares against cached state
    users.update(updated);
    // With FIELD mode: UPDATE user SET name = ? WHERE id = ?
    // With ENTITY mode: Full row update, but skipped if unchanged
    return null;
});
```

</TabItem>
</Tabs>

Cache writes for dirty checking occur at all isolation levels when dirty checking is enabled for the entity type, except in a read-only transaction, which refuses the update the original state is kept for. See [Dirty Checking & Update Modes](dirty-checking.md) for details on configuring update behavior.

---

## Transaction Boundaries

The entity cache is scoped to a single transaction. When the transaction commits or rolls back, all cached state is discarded. This ensures that no stale data leaks across transaction boundaries.

### Nested Transactions

Cache behavior with nested transactions follows from the underlying transaction semantics. Propagation modes that share the parent transaction also share the parent cache, and its isolation level: a joined block runs at the level of the transaction that owns the connection, so a joined block inside a `REPEATABLE_READ` transaction returns cached instances even when it states no level of its own, and a joined block may not state a stricter level than that transaction (see [Isolation in Joined Blocks](transactions.md#isolation-in-joined-blocks)). Propagation modes that create a new transaction (or suspend the current one) start with a fresh, empty cache; a block outside any transaction reads no snapshot and returns fresh instances whatever level it states.

| Propagation | Cache Behavior |
|-------------|----------------|
| `REQUIRED`, `SUPPORTS`, `MANDATORY` | Shares parent's cache |
| `NESTED` | Shares parent's cache; cleared on savepoint rollback |
| `REQUIRES_NEW` | Fresh cache (separate transaction) |
| `NOT_SUPPORTED`, `NEVER` | Fresh cache (no transaction) |

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
transaction(isolation = REPEATABLE_READ) {
    val user = users.getById(1)  // Cached in outer transaction

    transaction(propagation = NESTED) {
        val sameUser = users.getById(1)  // Cache hit from outer, at the outer's REPEATABLE_READ
        // sameUser === user
    }

    transaction(propagation = REQUIRES_NEW) {
        val differentUser = users.getById(1)  // Fresh query, new cache
        // differentUser !== user (different transaction, different instance)
    }
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
transaction(TransactionOptions.defaults().withIsolation(REPEATABLE_READ), tx -> {
    var user = users.getById(1);  // Cached in outer transaction

    transaction(NESTED, nested -> {
        var sameUser = users.getById(1);  // Cache hit from outer, at the outer's REPEATABLE_READ
        // sameUser == user
        return null;
    });

    transaction(REQUIRES_NEW, inner -> {
        var differentUser = users.getById(1);  // Fresh query, new cache
        // differentUser != user (different transaction, different instance)
        return null;
    });
    return null;
});
```

</TabItem>
</Tabs>

---

## Configuration Reference

| Property | Default | Description |
|----------|---------|-------------|
| `storm.entity_cache.retention` | `default` | Cache retention: `default` or `light` |

---

## Query-Level Identity

Even without transaction-level caching, Storm preserves entity identity within a single query result. When the same entity appears multiple times in one query (e.g., through joins), Storm interns these to the same object instance. This happens automatically during result set hydration.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Even at READ_COMMITTED in a read-write transaction:
val pending = orders.findAll(Order_.status eq "pending")

// If order1 and order2 have the same customer, they share the instance
val customer1 = pending[0].customer
val customer2 = pending[1].customer  // Same instance if same customer
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Even at READ_COMMITTED in a read-write transaction:
var pending = orders.findAllBy(Order_.status, "pending");

// If order1 and order2 have the same customer, they share the instance
var customer1 = pending.get(0).customer();
var customer2 = pending.get(1).customer();  // Same instance if same customer
```

</TabItem>
</Tabs>

**Why this matters:**
- **Memory efficiency:** Duplicate entities in a result set share one instance
- **Consistent identity:** Within a query, reference equality (`===` in Kotlin, `==` in Java) works as expected for same-row entities

**Relationship with transaction-level caching:**
- At `READ_COMMITTED` or lower: Identity preserved within each query, but separate queries may return different instances
- At `REPEATABLE_READ` or higher: Query-level identity is extended transaction-wide via the cache

For details on how the query interner works during hydration, see [Hydration](hydration.md#query-level-identity-interning).

---

## Best Practices

### 1. Choose the Right Isolation Level

When no isolation level is explicitly set, Storm uses the database default (typically `READ_COMMITTED` for most databases). Use higher isolation levels only when you have a specific consistency requirement:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Database default: Fresh data on each read
transaction {
    val user = users.getById(1)
    // ... later ...
    val freshUser = users.getById(1)  // Fresh database query
}

// REPEATABLE_READ: Consistent snapshot, cached instances, more locking
transaction(isolation = REPEATABLE_READ) {
    val user = users.getById(1)
    val sameUser = users.getById(1)  // Cache hit, same instance
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Database default: Fresh data on each read
transaction(tx -> {
    var user = users.getById(1);
    // ... later ...
    var freshUser = users.getById(1);  // Fresh database query
    return null;
});

// REPEATABLE_READ: Consistent snapshot, cached instances, more locking
transaction(TransactionOptions.defaults().withIsolation(REPEATABLE_READ), tx -> {
    var user = users.getById(1);
    var sameUser = users.getById(1);  // Cache hit, same instance
    return null;
});
```

</TabItem>
</Tabs>

See [Transactions](transactions.md#isolation-levels) for guidance on choosing isolation levels.

### 2. Let Ref.fetch() Use the Cache

When navigating relationships, `Ref.fetch()` automatically uses the cache:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
transaction(isolation = REPEATABLE_READ) {
    // Load orders with their users
    val pending = orders.findAll(Order_.status eq "pending")

    // If multiple orders share the same user, only one query per unique user
    pending.forEach { order ->
        val user = order.user.fetch()  // Cached after first fetch per user
        println("${order.id} belongs to ${user.name}")
    }
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
transaction(TransactionOptions.defaults().withIsolation(REPEATABLE_READ), tx -> {
    // Load orders with their users
    var pending = orders.findAllBy(Order_.status, "pending");

    // If multiple orders share the same user, only one query per unique user
    for (var order : pending) {
        var user = order.user().fetch();  // Cached after first fetch per user
        System.out.println(order.id() + " belongs to " + user.name());
    }
    return null;
});
```

</TabItem>
</Tabs>

### 3. Batch Lookups for Cache Efficiency

When you need multiple entities, use batch lookups to optimize cache interaction:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
transaction(isolation = REPEATABLE_READ) {
    // Efficient: single query for cache misses
    val loaded = users.findAllById(userIds)

    // Less efficient: N queries (though cached results help)
    val usersOneByOne = userIds.map { users.getById(it) }
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
transaction(TransactionOptions.defaults().withIsolation(REPEATABLE_READ), tx -> {
    // Efficient: single query for cache misses
    var loaded = users.findAllById(userIds);

    // Less efficient: N queries (though cached results help)
    var usersOneByOne = userIds.stream().map(users::getById).toList();
    return null;
});
```

</TabItem>
</Tabs>

### 4. Keep Transactions Focused

Since the cache is transaction-scoped, long-running transactions accumulate cached entities. Keep transactions focused on specific operations to maintain predictable memory usage.
