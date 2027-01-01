import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

# Batch Processing & Streaming

Database performance often degrades when applications issue many individual SQL statements in a loop. Each statement incurs network latency, server-side parsing, and transaction log overhead. Batch processing and streaming solve two sides of this problem: batch processing reduces the cost of writing many rows, and streaming reduces the memory cost of reading many rows.

- **Batch processing** groups multiple insert/update/delete operations into a single database round-trip, reducing network overhead. JDBC batching sends a prepared statement once and supplies multiple parameter sets, which the database can execute as a unit. This is significantly faster than issuing individual statements.
- **Streaming** processes query results row by row without loading the entire result set into memory. This is essential when result sets are too large to fit in memory, or when you want to begin processing before the query has finished returning all rows.

---

## Batch Processing

When you pass a list of entities to Storm's insert, update, remove, or upsert methods, Storm automatically uses JDBC batch statements. The framework groups rows together and sends them to the database in a single round-trip, rather than issuing one statement per entity.

### Batch Insert

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val users = listOf(
    User(email = "alice@example.com", name = "Alice", city = city),
    User(email = "bob@example.com", name = "Bob", city = city),
    User(email = "charlie@example.com", name = "Charlie", city = city)
)

orm.entity(User::class).insert(users)
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<User> users = List.of(
    User_.builder().email("alice@example.com").name("Alice").city(city).build(),
    User_.builder().email("bob@example.com").name("Bob").city(city).build(),
    User_.builder().email("charlie@example.com").name("Charlie").city(city).build()
);

orm.entity(User.class).insert(users);
```

</TabItem>
</Tabs>

### Batch Update

Pass a list of modified entities and Storm generates a batched UPDATE statement. Each entity in the list produces one row in the batch. This is especially useful when you need to apply a transformation to many entities you have read. Rows the code has not read take the [`update()` builder](queries.md#updating-rows-by-condition) instead, which sets their columns in one statement without reading them.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val updatedUsers = users.map { it.copy(active = true) }
orm.entity(User::class).update(updatedUsers)
```

</TabItem>
<TabItem value="java" label="Java">

Since Java records are immutable, you create modified copies, here with the builder the metamodel processor generates. Storm batches the resulting UPDATE statements.

```java
List<User> updatedUsers = users.stream()
    .map(u -> User_.builder(u).active(true).build())
    .toList();

orm.entity(User.class).update(updatedUsers);
```

</TabItem>
</Tabs>

An update writes only the columns that changed since the transaction read the row, so the batch has one statement for the rows that change the same columns. The example above changes one column, and takes one statement. When the rows change many different columns, the most common combinations get a statement of their own and the other rows are written in full by one more. See [Changes in a Batch](dirty-checking.md#changes-in-a-batch).

Each entity's update expects one row. A driver may answer a batch entry with `Statement.SUCCESS_NO_INFO`, a success whose row count it does not report, which a plain update accepts. A `@Version` update, and the update of a Joined Table subtype's extension row, need the count, since zero rows marks a conflict or a changed subtype: such a batch fails with a `PersistenceException` saying the check cannot be verified.

### Batch Remove

Batch removes delete multiple entities in a single round-trip. Storm generates a batched DELETE using each entity's primary key. Like `remove(entity)`, a batch remove is strict: holding an entity implies that its row exists, so an entity whose row is gone fails the batch with an `UnexpectedRowCountException`.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
orm remove users

// Or remove all entities of a type
orm.removeAll<User>()
```

</TabItem>
<TabItem value="java" label="Java">

```java
orm.entity(User.class).remove(users);
```

</TabItem>
</Tabs>

When a row may already be gone, remove by id or by ref. `removeById` and `removeByRef` are the idempotent counterparts of `remove`: an id or ref without a row is not an error, so they suit a removal that may race with a concurrent delete or may run more than once. Both take a collection, a stream in Java and a flow in Kotlin, and remove each batch of keys with one DELETE.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val users = orm.entity(User::class)
users.removeById(listOf(1, 2, 3))
users.removeByRef(userRefs)
users.removeById(idFlow, 500)
```

</TabItem>
<TabItem value="java" label="Java">

```java
var users = orm.entity(User.class);
users.removeById(List.of(1, 2, 3));
users.removeByRef(userRefs);
users.removeById(idStream, 500);
```

</TabItem>
</Tabs>

### Batch Upsert

Batch upserts combine insert and update semantics for a list of entities. Each entity is either inserted (if no row with its primary key exists) or updated (if one does). This is useful for data synchronization scenarios where you receive a batch of records from an external source and need to merge them into your database. The `Country` below has a primary key assigned by the source; see [Upserts](upserts.md) for its definition and for how conflict detection works per database.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val countries = listOf(
    Country(code = "NL", name = "Netherlands"),
    Country(code = "BE", name = "Belgium")
)

orm upsert countries  // Inserts new, updates existing
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<Country> countries = List.of(
    Country_.builder().code("NL").name("Netherlands").build(),
    Country_.builder().code("BE").name("Belgium").build()
);

orm.entity(Country.class).upsert(countries);  // Inserts new, updates existing
```

</TabItem>
</Tabs>

### Batch Size

Storm automatically groups batch operations for optimal performance, in batches of 1000 by default. The stream form of a batch operation in Java and its flow form in Kotlin accept a batch size parameter, giving you control over how many rows are grouped together before being sent to the database. Smaller batches reduce memory usage, while larger batches reduce network round-trips. The default batch size works well for most cases.

The fetching writes, `insertAndFetchIds`, `insertAndFetch`, `updateAndFetch`, `upsertAndFetchIds` and `upsertAndFetch`, take a batch size the same way. In Java they consume the stream batch by batch and return a list: the ids come from the writes, and the entities are fetched once the last batch is written. In Kotlin the flow emits the results of each batch once that batch is written.

Where Storm writes a batch as one multi-row statement, that statement carries the values of all its rows, so it takes at most the batch size in rows and at most the rows whose values fit the database's bind parameter limit.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val users = orm.entity(User::class)
// Insert in batches of 500
users.insert(newUsers.asFlow(), 500)
// Insert in batches of 2500 and read the inserted users back
val inserted = users.insertAndFetch(newUsers.asFlow(), 2500).toList()
```

</TabItem>
<TabItem value="java" label="Java">

```java
var users = orm.entity(User.class);
// Insert in batches of 500
users.insert(newUsers.stream(), 500);
// Insert in batches of 2500 and read the inserted users back
List<User> inserted = users.insertAndFetch(newUsers.stream(), 2500);
```

</TabItem>
</Tabs>

---

## Streaming

When a query returns thousands or millions of rows, loading them all into a `List` can exhaust memory. Storm offers two streaming shapes, and they differ in what the connection may do while the rows are read.

- **A result stream** (`resultFlow`, `getResultStream()`) is one open statement. Rows are read from the database as they are consumed, so memory stays bounded, and the statement stays open until the stream is closed. Until the stream has been read to its end or closed, the connection it reads from is consume-only.
- **Windows** (`windows(size)`) run one closed statement per window of rows. Between windows the connection is free, so the loop may query, fetch references and write. This is the shape for a loop that does more than consume.

A [projection with lists](one-to-many.md) is read with windows. Its lists are read once the parents are known, so it cannot be a result stream, and Storm refuses that. Each window is complete, with the lists of its rows.

### Result streams

:::warning Stream Lifecycle
Streams returned by Storm must be closed after use. Use `.use {}` (Kotlin) or try-with-resources (Java) to ensure proper cleanup. Failing to close a stream will leak database resources (cursors, connections). Kotlin's `Flow` closes itself when collection completes or is cancelled.
:::

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

Kotlin uses `Flow` for streaming. The flow is cold: building it runs nothing, the query executes when the flow is collected, and the statement closes when the collection completes or the coroutine is cancelled, without explicit cleanup code. Several flows may be built up front and collected one after the other, a flow that is never collected holds no connection, and each collection runs the query again.

```kotlin
val users: Flow<User> = orm.entity(User::class).select().resultFlow

// Process one at a time -- only one row in memory
users.collect { user ->
    processUser(user)
}

// Transform and collect
val emails: List<String> = users
    .map { it.email }
    .toList()

// Count without loading all entities
val count: Int = users.count()
```

</TabItem>
<TabItem value="java" label="Java">

Java uses `Stream` for streaming. Unlike Kotlin's Flow, Java streams do not have automatic resource management through structured concurrency. You must explicitly close streams to release database resources (cursors, connections). **Always use try-with-resources** to ensure cleanup happens even if an exception occurs.

```java
// Process one at a time
try (Stream<User> users = orm.entity(User.class).select().getResultStream()) {
    users.forEach(user -> processUser(user));
}

// Transform and collect
try (Stream<User> users = orm.entity(User.class).select().getResultStream()) {
    List<String> emails = users
        .map(User::email)
        .toList();
}

// Count without loading all entities
try (Stream<User> users = orm.entity(User.class).select().getResultStream()) {
    long count = users.count();
}
```

</TabItem>
</Tabs>

#### The connection is consume-only while a stream is open

A result stream reads its rows from one open statement, and the rows not yet consumed live on the database server. What the connection may do in the meantime is up to the JDBC driver: PostgreSQL and Oracle interleave a second statement with the open result, MySQL Connector/J rejects it, and MariaDB Connector/J and the SQL Server driver read the rest of the open result into application memory before running the second statement, which turns the stream back into a whole-table list without any signal.

Storm makes this one rule on every database: **a statement on a connection whose result stream still has unread rows is refused** with a `PersistenceException` that names the open stream, the refused statement and the windows form. A stream read to its end blocks nothing, closed or not, and a Kotlin flow closes itself when its last row is emitted. Inside a transaction every statement shares the transaction's connection, so a query, a `Ref.fetch()` or a write issued from inside the loop is refused there. Outside a transaction the stream holds a connection of its own, and other statements run on other connections. Because the rule does not depend on the dialect, a loop that passes its tests on H2 behaves the same in production on any database.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
transaction {
    orm.select<User>().resultFlow.collect { user ->
        orm update user.copy(email = user.email.lowercase())   // PersistenceException: a result stream is still open
    }
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
var users = orm.entity(User.class);
transaction(tx -> {
    try (Stream<User> stream = users.select().getResultStream()) {
        stream.forEach(user ->
            users.update(User_.builder(user).email(user.email().toLowerCase()).build()));   // PersistenceException: a result stream is still open
    }
    return null;
});
```

</TabItem>
</Tabs>

The loop above needs the connection while it iterates. That is what windows are for.

### Windows

`windows(size)` iterates the query in windows of `size` rows ordered by the primary key. Each window is fetched by its own statement, which has returned and closed before the window is handed to the loop, so between windows the connection is free. The loop may query, fetch references and write, inside one transaction or with a transaction per window, and a batched write per window costs one statement instead of one per row.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val users = orm.entity(User::class)
transaction {
    users.select()
        .where(User_.city eq city)
        .windows(1000)
        .collect { window ->
            users.update(window.content().map { it.copy(email = it.email.lowercase()) })
        }
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
var users = orm.entity(User.class);
transaction(tx -> {
    users.select()
        .where(User_.city, EQUALS, city)
        .windows(1000)
        .forEach(window ->
            users.update(window.content().stream()
                .map(user -> User_.builder(user).email(user.email().toLowerCase()).build())
                .toList()));
    return null;
});
```

</TabItem>
</Tabs>

For a loop that handles one row at a time, `windows(size).rows()` in Kotlin and `windows(size).flatMap(Slice::stream)` in Java read the windows as one stream of rows. Every row comes from a window whose statement has closed, so the connection is free at each row while memory stays bounded by the window size; where the loop writes, the per-window form batches better.

The stream of windows carries no database resource, so it needs no closing. Each element is a `Window`, the same type `scroll` returns: `content()` holds the rows, `hasNext()` says whether more rows existed when the window was read, and `next()` is a `Scrollable` that resumes the iteration after the window. A long-running job can persist `window.nextCursor()` after each window and resume from it after a restart with `windows(Scrollable.of(User_.id, 1000).from(cursor))`.

Windows are keyset windows, so the rules of [scrolling](pagination-and-scrolling.md#scrolling) apply:

- The query must not carry an `orderBy` of its own; the request orders. `windows(Scrollable.of(User_.id, 1000).sortBy(User_.birthDate))` sorts by a non-unique field with the key as tiebreaker, and `.descending()` iterates in descending key order.
- The key must be a non-nullable unique key. `windows(size)` uses the primary key.
- The key is read from each row alongside the result, so refs and custom select types iterate too. A key or sort field the select list already carries is read where it is; one it lacks is appended to the statement. An inline record key is built from its columns the way a row is, so its components are columns or refs, not entities.
- Each window is its own statement. It runs the query's `WHERE` clause again from the position, so the key should be indexed, which a primary or unique key is. Under `READ COMMITTED` a later window sees rows committed after the previous one; rows the loop writes and that it has passed are never visited again.

### Choosing between them

| | Result stream | Windows |
|---|---|---|
| Statements | One, open until the stream closes | One closed statement per window |
| Connection while iterating | Consume-only | Free |
| Snapshot | One, for the whole result | One per window |
| Requires | Nothing; any query, including templates | A unique key and no `orderBy` of its own |
| Projections with lists | Refused | Yes, each window with the lists of its rows |
| Resource to close | The stream (Java); the Flow closes itself | None |
| Resumable | No | Yes, from `window.next()` or a cursor string |

Use a result stream to consume a large result: export it, aggregate it, map it to a file. Use windows when the loop needs the database: reading a related record, fetching a reference, writing per row. The reasoning behind the two shapes and the refusal is on [Streaming: Design Notes](streaming-design.md).

---

## Tips

1. **Always close Java streams** - use try-with-resources to prevent resource leaks (database cursors, connections)
2. **A result stream is consume-only** - a query, `Ref.fetch()` or write from inside the loop is refused on every database while rows remain unread; use `windows(size)` for loops that need the connection
3. **Use streaming for large datasets** - avoid loading millions of rows into a list
4. **Batch operations are automatic** - Storm handles JDBC batching internally for bulk inserts/updates/deletes
5. **Write per window, not per row** - inside `windows(size)` one batched `update` per window costs one statement instead of one per row
6. **Wrap in transactions** - batch operations within a transaction commit atomically and perform better; a long window loop may also commit per window so its progress is durable
7. **Tune batch size for large imports** - use the batch size parameter for datasets with thousands of rows
