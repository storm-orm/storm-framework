import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

# Dirty Checking

An update of an entity writes only the columns that changed since the transaction read the row. When nothing changed, no statement is sent.

```kotlin
transaction {
    val owner = orm.get(Owner_.id eq 1)
    orm update owner.copy(telephone = "555-0101")
    // UPDATE owner SET telephone=? WHERE id=?
}
```

A row that the transaction did not read is written in full, because Storm does not know what changed.

## How It Works

Storm's entities are **stateless** and **immutable** by design: plain Kotlin data classes or Java records with no proxies, no bytecode manipulation, and no hidden state. Instead of tracking changes on the entity, Storm:

1. **Observes** the state of an entity when the transaction reads it
2. **Compares** the entity with that state when you call `update()` in the same transaction
3. **Writes** the columns that differ, or nothing when none do

The observed state is part of the transaction, not of the entity.

```
┌─────────────────────────────────────────────────────────────────┐
│                      Transaction Scope                          │
│                                                                 │
│   ┌─────────┐         ┌──────────────┐         ┌─────────┐      │
│   │  READ   │────────▶│   Observed   │────────▶│ UPDATE  │      │
│   │ Entity  │         │    State     │         │ Called  │      │
│   └─────────┘         │   (cached)   │         └────┬────┘      │
│                       └──────────────┘              │           │
│                              │                      │           │
│                              ▼                      ▼           │
│                       ┌──────────────────────────────┐          │
│                       │    Compare current entity    │          │
│                       │    with observed state       │          │
│                       └──────────────┬───────────────┘          │
│                                      │                          │
│                    ┌─────────────────┼─────────────────┐        │
│                    ▼                 ▼                 ▼        │
│              ┌──────────┐     ┌──────────────┐   ┌──────────┐   │
│              │ Nothing  │     │ Some columns │   │ State    │   │
│              │ changed  │     │ changed      │   │ unknown  │   │
│              └────┬─────┘     └──────┬───────┘   └────┬─────┘   │
│                   ▼                  ▼                ▼         │
│              No UPDATE         UPDATE of these   UPDATE of the  │
│                                columns           whole row      │
│                                                                 │
└─────────────────────────────────────────────────────────────────┘
```

Once the transaction ends, all observed state is discarded. This keeps memory usage predictable and avoids the complexity of managing detached entities.

### When the Whole Row Is Written

An update has nothing to compare with, and writes every column, when:

- The transaction did not read the row, for example when the entity comes from a request, or when there is no transaction.
- The observed state is gone. An update of a row removes its state, a statement that writes rows by a condition removes the state of its type, and [raw SQL](#2-raw-sql-mutations-clear-all-observed-state) removes all of it. With the `light` [cache retention](entity-cache.md) it can also be reclaimed.
- A [sealed entity](#5-sealed-entities-are-checked-per-table) is written as another subtype than it was read as.

Read the row in the transaction that updates it to write only what changes. In a batch with very many combinations of changed columns, some rows [are written in full](#changes-in-a-batch) as well.

---

## Update Modes

The update mode decides what an update writes. `FIELD` is the default, and `@DynamicUpdate` or a [property](#configuration-reference) selects another one:

| Mode | Nothing changed | Something changed |
|------|-----------------|-------------------|
| `FIELD` (default) | No UPDATE | The changed columns |
| `ENTITY` | No UPDATE | The whole row |
| `OFF` | The whole row | The whole row |

---

## UpdateMode.FIELD (Default)

`FIELD` compares each column and writes the ones that changed. An entity with a `@Version` field also writes its version.

```kotlin
val owner = orm.get(Owner_.id eq 1)  // {id=1, firstName="Alice", lastName="Smith", ..., telephone="555-0100"}

owners.update(owner)
// No SQL: nothing changed

owners.update(owner.copy(telephone = "555-0101"))
// UPDATE owner SET telephone=? WHERE id=?
```

The short form `orm update owner` returns the row as the database holds it, like `updateAndFetch`. It reads the row after the update, also when nothing changed. In a transaction at `REPEATABLE_READ` or higher, the [entity cache](entity-cache.md) answers that read when nothing changed.

Unchanged columns are not sent to the database. That matters most for a table with many columns, or with a large text or JSON column:

```kotlin
// Article has 20 columns, including a large 'content' column
val article = orm.get(Article_.id eq articleId)
orm update article.copy(title = "New title")
// UPDATE article SET title=? WHERE id=?
```

Triggers and indexes on the other columns have no work to do either.

### Two Transactions That Change the Same Row

When two transactions change different columns of a row, both changes are kept:

| Transaction A | Transaction B |
|---|---|
| reads the owner | reads the owner |
| `owner.copy(telephone = "555-0101")` | `owner.copy(lastName = "Jones")` |
| `UPDATE owner SET telephone=?` | `UPDATE owner SET last_name=?` |

This does not detect a conflict. When both change the same column, the last one wins, and neither transaction knows about the other. Use [`@Version`](entities.md#versioning-optimistic-locking) where that matters.

It matters in particular for **columns that belong together**, such as the start and the end of a period, or an amount and its currency. Each transaction can write a valid combination, while the row ends up with one column of each. With a `@Version` the second transaction fails instead.

### Changes in a Batch

Rows share a batch statement when they change the same columns. A batch in which 200 rows change `telephone` and 100 rows change `last_name` takes two statements:

```kotlin
owners.update(changedOwners)
// UPDATE owner SET telephone=? WHERE id=?   (200 rows)
// UPDATE owner SET last_name=? WHERE id=?   (100 rows)
```

To keep the number of statements small, at most five combinations of changed columns get a statement of their own. When there are more, the most common ones keep theirs, and the other rows are written in full by one more statement. Combinations with the same number of rows are treated the same, so the result does not depend on the order of the rows. For more rows than the [batch size](batch-streaming.md#batch-size) the choice is made on the first batch, and a combination that has a statement keeps it for the rows that follow.

`storm.update.max_shapes` sets another number. A higher number writes fewer columns, a lower number sends fewer statements. It applies to batches only: an update of one entity always writes the columns that changed.

A batch whose rows all change the same columns takes one statement and writes the rows in the order of the list. With more statements the rows are written per statement. Two transactions that update the same rows in such batches at the same time can therefore end in a [deadlock](error-handling.md#deadlocks-and-serialization-failures), also when both sort their list. The database then ends one of them, and `retries` runs that transaction again, with the rows as they are by then:

```kotlin
transaction(retries = 2) {
    val batch = owners.findAllById(corrections.keys)
    owners.update(batch.map { corrections.getValue(it.id).applyTo(it) })
}
```

### Values Changed in Place

A change is found by comparing two values, so replace a value instead of changing it. When code changes a `Date` inside an entity, the observed state holds the same object, and the change is not written:

```kotlin
val visit = orm.get(Visit_.id eq 1)
visit.startedAt.time = 0
visits.update(visit)
// No SQL: the Date is the one that was read

visits.update(visit.copy(startedAt = Date(0)))
// UPDATE visit SET started_at=? WHERE id=?
```

The types of `java.time` cannot be changed in place. Binary data is a `ByteBuffer`, which is replaced in the same way.

---

## UpdateMode.ENTITY

`ENTITY` skips the update when nothing changed, and writes the whole row when anything did.

```kotlin
owners.update(owner)
// No SQL: nothing changed

owners.update(owner.copy(telephone = "555-0101"))
// UPDATE owner SET first_name=?, last_name=?, street=?, city_id=?, telephone=? WHERE id=?
```

Every update has the same statement, so a batch takes one, whatever its rows change.

Use it for:

- **An entity whose columns belong together and that has no `@Version`.** The row always holds what one transaction wrote. The last transaction still overwrites the others without an error, so a `@Version` is the better choice where you can add one.
- **Large batches in which the rows change many different columns.** One statement for all rows can be faster than a statement for each combination.

---

## UpdateMode.OFF

`OFF` does not compare. Every call to `update()` writes all columns, also when nothing changed.

```kotlin
orm update owner
// UPDATE owner SET first_name=?, last_name=?, street=?, city_id=?, telephone=? WHERE id=?
```

Use it when the update itself has to happen, for example for a trigger that has to fire, or to increment the `@Version` of a row without another change. Storm also keeps no observed state for the entity then, which saves memory in a transaction that reads many rows. At `REPEATABLE_READ` and higher the rows stay in the [entity cache](entity-cache.md), which returns them when they are read again.

---

## Configuring Update Mode Per Entity

`@DynamicUpdate` selects the update mode of one entity:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@DynamicUpdate(ENTITY)
data class Reservation(
    @PK val id: Int = 0,
    val room: String,
    val arrival: LocalDate,
    val departure: LocalDate
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
@DynamicUpdate(ENTITY)
record Reservation(@PK Integer id,
                   String room,
                   LocalDate arrival,
                   LocalDate departure
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

Storm resolves the effective update mode once, when the repository for an entity type is initialized: an entity-level `@DynamicUpdate` annotation takes precedence over the configured default. Individual updates then use the precomputed mode without further lookups.

A [sealed entity](polymorphism.md) takes `@DynamicUpdate` on its sealed interface, and the mode applies to every subtype. The annotation is refused on a subtype.

The field comparisons themselves run through the generated metamodel classes (KSP for Kotlin, annotation processor for Java), which provide type-specific equality checks with no reflection and no boxing for primitive fields. Without a generated metamodel, Storm falls back to reflective accessors.

---

## Dirty Checking Strategy

When comparing an entity to its observed state, Storm needs to determine whether each field has changed. Storm supports two strategies for this comparison. Both strategies are correct; this is purely a performance tuning choice.

### Instance-Based (Default)

Instance-based checking treats a field as changed when the object reference differs (identity comparison). This is the fastest option because reference comparison is a single pointer check with no method dispatch. It works correctly in the vast majority of cases because Kotlin's `copy()` and Java's `with...()` patterns create new instances for modified fields while reusing the same references for unchanged fields.

The only scenario where instance-based checking produces a false positive is when a field value is rebuilt as a distinct but equal instance. For example, mapping a submitted form or DTO back onto an entity reconstructs field values that may be equal to the current ones without being the same instances. The cost is an extra column in the UPDATE.

### Value-Based

Value-based checking compares field values using `equals()`. This avoids false positives from the scenario described above, at the cost of calling `equals()` on every field during comparison. For entities with simple fields (primitives, strings), the overhead is minimal. For entities with complex nested objects or large collections, the `equals()` calls can become measurable.

Choose value-based checking when your update patterns frequently reconstruct fields with identical values, and you want to minimize unnecessary column writes. In most applications, instance-based checking is sufficient.

**Enabling Value-Based Checking**

Per entity:

```kotlin
@DynamicUpdate(FIELD, dirtyCheck = VALUE)
data class Owner(
    @PK val id: Int = 0,
    val firstName: String,
    val lastName: String,
    val address: Address,
    val telephone: String?
) : Entity<Int>
```

Globally via `StormConfig` or system property:

```kotlin
val config = StormConfig.of(mapOf(UPDATE_DIRTY_CHECK to "VALUE"))
```

```bash
-Dstorm.update.dirty_check=VALUE
```

### Foreign Keys Compare by Id

For a foreign key field, dirty checking follows the column rather than the object graph. Under value-based checking, the referenced entity is compared by primary key only: a referenced `City` whose own fields changed does not make the referencing `Owner` dirty, because the `city_id` column is unchanged. Updating the `Owner` would not write the `City`'s fields anyway; to persist changes inside a referenced entity, update that entity itself.

Under instance-based checking, substituting a different instance with the same id marks the foreign key column dirty and costs a redundant write of the same value. A `Ref<T>` field follows the same rule: value-based checking compares the id, instance-based checking the `Ref` object.

---

## Configuration Reference

Storm's dirty checking behavior can be configured at multiple levels: via `StormConfig`, system properties, or per-entity annotations. Entity-level configuration always takes precedence over `StormConfig` defaults, and `StormConfig` values take precedence over system properties.

### Properties

| Property | Default | Description |
|----------|---------|-------------|
| `storm.update.default_mode` | `FIELD` | Update mode for entities without `@DynamicUpdate` (`FIELD`, `ENTITY` or `OFF`) |
| `storm.update.dirty_check` | `INSTANCE` | Default dirty check strategy (`INSTANCE` or `VALUE`) |
| `storm.update.max_shapes` | `5` | Combinations of changed columns that get [a statement of their own](#changes-in-a-batch) in a batch |

For cache retention settings, see [Entity Cache Configuration](entity-cache.md#configuration-reference).

**Example: Setting properties**

```kotlin
// Via StormConfig
val config = StormConfig.of(mapOf(
    UPDATE_DEFAULT_MODE to "ENTITY",
    UPDATE_DIRTY_CHECK to "VALUE",
    UPDATE_MAX_SHAPES to "10"
))
val orm = ORMTemplate.of(dataSource, config)
```

```bash
# Or via JVM arguments (used as fallback when not set in StormConfig)
java -Dstorm.update.default_mode=ENTITY \
     -Dstorm.update.dirty_check=VALUE \
     -Dstorm.update.max_shapes=10 \
     -jar myapp.jar
```

### Per-Entity Annotation

The `@DynamicUpdate` annotation provides fine-grained control per entity:

```kotlin
@DynamicUpdate(FIELD)                         // The changed columns (default)
@DynamicUpdate(ENTITY)                        // The whole row, when something changed
@DynamicUpdate(OFF)                           // The whole row, always
@DynamicUpdate(FIELD, dirtyCheck = VALUE)     // The changed columns, compared by value
```

### Configuration Precedence

```
┌─────────────────────────────────────────────────────────────┐
│                 Configuration Precedence                    │
├─────────────────────────────────────────────────────────────┤
│                                                             │
│  1. @DynamicUpdate annotation on entity class               │
│     ↓ (if not present)                                      │
│  2. StormConfig property                                    │
│     ↓ (if not set)                                          │
│  3. System property (-Dstorm.update.default_mode)           │
│     ↓ (if not set)                                          │
│  4. Built-in default (FIELD mode, INSTANCE checking)        │
│                                                             │
└─────────────────────────────────────────────────────────────┘
```

Entity-level annotations always override global settings.

---

## Entity Cache Integration

Dirty checking relies on Storm's [entity cache](entity-cache.md), which stores observed entity state within a transaction. The cache serves multiple purposes beyond dirty checking. See the [Entity Cache](entity-cache.md) documentation for details on:

- Cache behavior at different isolation levels
- Memory management and retention configuration
- Query optimization and cache-first lookups

**Key point for dirty checking:** Cache writes for observed state occur at all isolation levels when dirty checking is enabled. This means dirty checking works even at `READ_COMMITTED` and `READ_UNCOMMITTED`, where cached instances are not returned on reads. A read-only transaction refuses every update, so Storm stores no observed state in it at those levels. The update is refused before the dirty check, so it is refused whether or not the entity changed.

---

## Important Notes

### 1. Dirty Checking Is Not Optimistic Locking

A common misconception is that dirty checking prevents concurrent modification conflicts. **It does not.**

Dirty checking determines *what to update*. Optimistic locking determines *whether the update is safe* based on concurrent modifications by other transactions.

```kotlin
// This does NOT prevent lost updates:
val owner = orm.get(Owner_.id eq 1)
// ... another transaction changes the telephone of the same owner ...
orm update owner.copy(telephone = "555-0101")  // Overwrites the other transaction's change!

// For conflict detection, use @Version:
data class Owner(
    @PK val id: Int = 0,
    val firstName: String,
    val lastName: String,
    val address: Address,
    val telephone: String?,
    @Version val version: Int = 0  // Incremented on each update
) : Entity<Int>

// Now concurrent modifications are detected:
orm update owner.copy(telephone = "555-0101")
// Throws OptimisticLockException if version changed since read
```

A field update narrows what a stale write overwrites, to the columns the writer changed, but does not prevent it. Which remedy a lost update takes depends on its shape: `@Version` for a record edited across two requests, a computation in the database for a change made from a column's current value. See [Choosing the Remedy for a Lost Update](entities.md#lost-updates).

### 2. Raw SQL Mutations Clear All Observed State

Storm tracks which entity types are affected by each mutation so it can selectively invalidate observed state. For template-based updates (using `orm update entity`), Storm knows the entity type and only clears observed state of that type. However, when you execute raw SQL mutations without entity type information, Storm cannot determine which entities may have been affected. Rather than risk stale comparisons that could silently skip a necessary UPDATE, Storm clears all observed state in the current transaction:

```kotlin
val owner = orm.get(Owner_.id eq 1)   // Storm observes Owner state
val city = orm.get(City_.id eq 100)   // Storm observes City state

// Raw SQL mutation - Storm clears all observed state
orm.query("UPDATE owner SET telephone = '555-0199' WHERE id = 1").executeUpdate()

// All observed state is now invalidated
orm update owner.copy(lastName = "Jones")  // Falls back to full-row update
orm update city.copy(name = "New City")    // Also falls back to full-row update
```

This ensures correctness at the cost of losing dirty checking optimization for the remainder of the transaction.

The [`update()`](queries.md#updating-rows-by-condition) and [`delete()`](queries.md#deleting-rows-by-condition) query builders name the table they write, so they clear the observed state of that type only. After an `update()` builder sets columns on rows the transaction read, the entities read before it still hold their old values: re-read the entities the statement touched before writing them back. An `update(entity)` of a copy read before the statement writes its full row, putting its stale values back over the columns the statement set; a versioned entity fails its optimistic lock check instead, since the statement incremented the version.

### 3. Nested Records Are Inspected

Storm's dirty checking is not limited to top-level fields. When entities contain embedded records or value objects, Storm flattens the nested structure and inspects individual columns. This means that changing a single field inside a nested record produces a targeted UPDATE rather than rewriting the entire nested structure.

```kotlin
data class Address(
    val street: String? = null,
    @FK val city: City? = null
)

data class Owner(
    @PK val id: Int = 0,
    val firstName: String,
    val lastName: String,
    val address: Address,
    val telephone: String?
) : Entity<Int>

val owner = orm.get(Owner_.id eq 1)
orm update owner.copy(address = owner.address.copy(street = "12 Elm Street"))
// UPDATE owner SET street=? WHERE id=?
```

### 4. Generated Metamodel Improves Performance

Storm uses compile-time generated metamodel classes for dirty checking operations. This provides several advantages:

- **No reflection:** Field access is direct, not reflective
- **No boxing:** Primitive values are compared without boxing overhead
- **Type safety:** Comparison operations are type-checked at compile time
- **Optimized paths:** The generated code is specialized for each entity

Ensure your build is configured to run the KSP (Kotlin) or annotation processor (Java) to generate metamodel classes. If the metamodel is not available, Storm falls back to reflection.

### 5. Sealed Entities Are Checked per Table

A Single-Table entity is dirty-checked like any other entity, whether it is written through the repository of its sealed type or of a subtype.

An entity in a [Joined Table hierarchy](polymorphism.md#joined-table-inheritance) lives in a base table and an extension table, and an update writes them with two statements. Each table is checked on its own: an unchanged entity writes nothing, and a change in one table writes that table only. In `FIELD` mode a table is written with its changed columns, in `ENTITY` mode in full. A `@Version` lives in the base table and guards the whole entity, so for a versioned entity the base table is written whenever anything is.

An entity written as another subtype than it was read as writes in full, since the columns of the previous subtype go and those of the new one come.

---

## Best Practices

### 1. Read and Update in One Transaction

An update writes the changed columns of a row that its transaction read. Code that receives a changed entity from elsewhere, such as a request, gets the same result when it reads the row and copies the new values into it:

```kotlin
transaction {
    val owner = orm.get(Owner_.id eq form.ownerId)
    orm update owner.copy(telephone = form.telephone)
}
```

To change columns without reading the rows, use the [`update()` builder](queries.md#updating-rows-by-condition).

### 2. Update in Place, Don't Delete-and-Reinsert

Delete-and-reinsert and dirty checking are mutually exclusive. Inserts are never dirty-checked, and freshly constructed rows carry no observed state, so a write path that clears rows and re-inserts the desired set writes every row every time. To make a table match a desired state, keep the instances that were read: update the full set and let Storm suppress the unchanged rows, reserving insert and remove for actual additions and removals.

### 3. Use @Version Where Records Are Edited Concurrently

Dirty checking answers "what changed?" but not "did someone else change this?"

```kotlin
data class Owner(
    @PK val id: Int = 0,
    val firstName: String,
    val lastName: String,
    @Version val version: Int = 0  // Edited through a form: the version travels to the client and back
) : Entity<Int>
```

Without `@Version`, two edits of the same column silently overwrite each other, and edits of columns that belong together can mix. A change computed from a column's current value, such as a balance or a stock level, takes the other remedy, a computation in the database; an entity no one edits concurrently needs neither. See [Choosing the Remedy for a Lost Update](entities.md#lost-updates).

### 4. Keep the Default Unless You Have a Reason

| Situation | Mode |
|---|---|
| Most entities, including wide tables and rows that many transactions change | `FIELD` (default) |
| Columns that belong together, on an entity without a `@Version` | `ENTITY` |
| Large batches in which the rows change many different columns | `ENTITY`, or a higher `storm.update.max_shapes` |
| An update that has to reach the database when nothing changed | `OFF` |

The [dirty check metrics](metrics.md#dirty-check-metrics) show how many combinations of columns an application changes per entity, and how often an update had no observed state to compare with.
