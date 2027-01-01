import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

# Frequently Asked Questions

## General

### What databases does Storm support?

Storm works with any JDBC-compatible database. Dialect packages provide optimized support for PostgreSQL, MySQL, MariaDB, Oracle, MS SQL Server, SQLite, and H2. See [Database Dialects](dialects.md).

### Can I use Storm with Spring Boot?

Yes. See [Spring Integration](spring-integration.md).

### Is Storm production-ready?

Yes. Storm is used in production environments and follows semantic versioning for stable releases.

### Does Storm support schema validation?

Yes. Storm can validate your entity definitions against the actual database schema, catching mismatches like missing tables, missing columns, type incompatibilities, type narrowing (potential precision loss), nullability differences, primary key mismatches, missing sequences, missing unique constraints, and missing foreign key constraints. This works similarly to Hibernate's `ddl-auto=validate`, but Storm never modifies the schema.

Enable it in Spring Boot:

```yaml
storm:
  validation:
    schema-mode: fail   # or "warn", "load" or "none"
```

Or call it programmatically:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
orm.validateSchemaOrThrow()
```

</TabItem>
<TabItem value="java" label="Java">

```java
orm.validateSchemaOrThrow();
```

</TabItem>
</Tabs>

See [Configuration: Schema Validation](configuration.md#schema-validation) for full details.

---

## What Storm Does Not Do

Storm is intentionally scoped. The following are conscious design decisions, not missing features. Each reflects a trade-off that keeps the framework simple, predictable, and free of hidden behavior.

### No Schema Generation or Migration

Storm never issues DDL statements (CREATE TABLE, ALTER TABLE, DROP TABLE). It reads and writes data, but never modifies the database structure. For schema management, use dedicated migration tools like [Flyway](https://flywaydb.org/) or [Liquibase](https://www.liquibase.org/). Storm's [schema validation](validation.md) can verify that your entities match the database at startup, serving as a safety net alongside your migration tool.

### No Lazy-Loading Proxies

Storm does not use bytecode manipulation or runtime proxies to intercept field access. This eliminates `LazyInitializationException`, hidden database queries, and session-dependent entity behavior. Relationships declared with `@FK` are loaded eagerly in a single query. When you need deferred loading (for example, a rarely-accessed large sub-graph), use `Ref<T>` to make the database access explicit and intentional. See [Refs: Deferred Loading](refs.md#deferred-loading) for details.

### No Second-Level Cache

Storm maintains only a transaction-scoped entity cache for identity guarantees and dirty checking. There is no cross-transaction or application-wide cache. This avoids cache invalidation complexity, stale data bugs, and the configuration burden of managing cache regions. For caching reference data or frequently-read entities, use Spring's `@Cacheable` annotation or a dedicated caching layer (Redis, Caffeine) at the service level, where cache scope and invalidation strategy are explicit.

### No Bytecode Manipulation

Storm does not enhance, instrument, or proxy your entity classes at build time or runtime. Entities are plain Kotlin data classes or Java records with no hidden behavior. The metamodel is generated at compile time by a KSP plugin (Kotlin) or annotation processor (Java), but this is standard code generation, not bytecode rewriting.

---

## Entities

### Why use records/data classes instead of regular classes?

Storm entities are pure data carriers. They never need to intercept method calls, track dirty fields, or manage lifecycle state. Data classes (Kotlin) and records (Java) are the natural fit because the language enforces immutability and generates `equals`, `hashCode`, and `toString` for free. This eliminates an entire category of bugs related to mutable shared state, identity confusion, and missing boilerplate.

- **Immutability:** Prevents accidental state changes.
- **Simplicity:** No boilerplate getters/setters.
- **Equality:** Value-based equals/hashCode by default.
- **Transparency:** No hidden proxy magic.

### How do I modify a Java record entity?

Since Java records are immutable, you need to create a new instance with the changed values. Storm does not care how the instance is made, so the approach is yours to choose. Common ones:

**The generated builder:** The metamodel processor generates a builder on the record's metamodel. It needs no annotation and no library, and it is the one the examples in these docs use. See [Modifying Entities](entities.md#modifying-entities).

```java
var updated = User_.builder(user).email("new@example.com").build();
orm.entity(User.class).update(updated);
```

The canonical constructor works too, but it repeats every field of the record for each change. Lombok's `@Builder(toBuilder = true)` works as well, if a project already uses it.

**Future: JEP 468 (Derived Record Creation):** Java has proposed language-level support through [JEP 468](https://openjdk.org/jeps/468), which would allow concise copy-with-modification syntax without any external tooling:

```java
// Proposed syntax (not yet available)
var updated = user with { email = "new@example.com"; }
```

Once derived record creation is available in a released JDK, the examples that copy a record move to it. The generated builder stays for creating a record without passing `null` for its generated primary key. Which approach an application uses remains its own choice.

:::note
Kotlin data classes have a built-in `copy()` method that handles this naturally: `user.copy(email = "new@example.com")`.
:::

### Can I use inheritance with Storm entities?

Kotlin data classes and Java records cannot extend other classes, but Storm supports polymorphic entity hierarchies using sealed interfaces. A sealed interface defines the type hierarchy, and each permitted subtype is a record or data class. Storm provides three inheritance strategies: **Single-Table** (all subtypes in one table), **Joined Table** (base table plus extension tables), and **Polymorphic FK** (independent tables referenced via a two-column foreign key). See the [Polymorphism](polymorphism.md) guide for details.

To share fields across unrelated entities (without a polymorphic hierarchy), extract them into an embedded record or data class and include it as a field.

### Which discriminator type should I use (STRING, INTEGER, CHAR)?

Storm supports three discriminator column types via the `type()` attribute on `@Discriminator`:

- **STRING** (default): Uses a `VARCHAR` column. Values are human-readable strings like the class name (`"Cat"`, `"Dog"`) or custom labels. This is the best choice for most new schemas because the discriminator values are self-documenting in the database.
- **INTEGER**: Uses an `INTEGER` column. Each subtype must declare an explicit numeric value (e.g., `@Discriminator("1")`). Use this when your schema already has a numeric type code column, or when you need compact discriminator storage on high-volume tables.
- **CHAR**: Uses a `CHAR(1)` column. Each subtype must declare a single-character value (e.g., `@Discriminator("C")`). This provides a compact, fixed-width discriminator that is still somewhat readable.

If you are designing a new schema, `STRING` is the simplest choice. If you are integrating with an existing schema that uses integer or character type codes, use `INTEGER` or `CHAR` to match. See [Polymorphism: Discriminator Types](polymorphism.md#discriminator-types) for code examples.

### Why does the Polymorphic FK sealed interface extend `Data` instead of `Entity`?

In Storm, `Entity<ID>` represents a type backed by a specific database table. For Polymorphic FK, the sealed interface does not correspond to any table. It groups unrelated entities under a common type so they can be referenced by a two-column foreign key (discriminator + ID). Because the interface has no table, it extends `Data` (a marker for types that participate in SQL generation without owning a table). Each subtype independently implements `Entity<ID>` because each one maps to its own independent table.

This design ensures that Storm treats the sealed interface as a type constraint rather than a table reference. The discriminator column in the referencing entity identifies which subtype (and therefore which table) the foreign key points to, while the ID column identifies the specific row.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Data: no table, just a type grouping
sealed interface Commentable : Data {
    // Entity: has its own table
    data class Post(@PK val id: Int = 0, val title: String) : Commentable, Entity<Int>
    data class Photo(@PK val id: Int = 0, val url: String) : Commentable, Entity<Int>
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Data: no table, just a type grouping
sealed interface Commentable extends Data permits Post, Photo {}

// Entity: has its own table
record Post(@PK Integer id, String title) implements Commentable, Entity<Integer> {}
record Photo(@PK Integer id, String url) implements Commentable, Entity<Integer> {}
```

</TabItem>
</Tabs>

See [Polymorphism: Polymorphic Foreign Keys](polymorphism.md#polymorphic-foreign-keys) for the full explanation.

### How do I handle auto-generated IDs?

Storm detects auto-generated IDs by checking whether the primary key is set to its default value (Kotlin) or `null` (Java). When inserting an entity with a null or default-valued primary key, Storm omits the ID from the INSERT statement and lets the database assign it. `orm insert` in Kotlin, and `insertAndFetch` on a repository, return the entity with its ID.

```kotlin
data class User(@PK val id: Int = 0, val name: String) : Entity<Int>

val user = orm insert User(name = "Alice")  // id will be populated
```

### Can I use UUID primary keys?

Yes. `UUID` is one of the [types a primary key can have](validation.md#record-validation). When using UUIDs, you typically generate the ID on the client side rather than relying on database auto-increment. This works well for distributed systems where coordination-free ID generation is important.

```kotlin
data class User(@PK(generation = NONE) val id: UUID = UUID.randomUUID(), val name: String) : Entity<UUID>
```

`generation = NONE` says that the application provides the key.

If the column holds 16 bytes or text instead of the `UUID` type of your database, declare that with [`@DbUuid`](entities.md#uuids).

### How do I validate input?

Each rule has one home. Product rules go on the request type, invariants in the record's constructor, column limits stay in the schema and are checked with `validate` or `validateOrThrow`, and rules that depend on other rows stay in the database, which Storm reports as an `IntegrityViolationException` naming the kind and the field. See [Validating Data](data-validation.md).

---

## Data Classes

### When should I use Data vs Entity vs Projection vs plain records?

| Use case | Type | Example |
|----------|------|---------|
| Rows that you write, and read as the table has them | `Entity<ID>` | `User`, `Order` |
| Rows that you only read, in a shape the entity does not have: lists of children, other relationships, fewer columns | `Projection<ID>` | `OrderView`, `UserWithOrders` |
| A type for one query, or the element of a list, for which Storm writes the columns and joins | `Data` | `OrderLine` |
| The result of SQL that you write yourself | Plain data class or record | A count per city, a CTE |

`Entity` and `Projection` have a repository, and both extend `Data`. Start with the entity, and add another type where a read needs something the entity does not give. [Which Type to Use](projections.md#which-type-to-use) has the full table.

---

## Queries

### How do I prevent N+1 queries?

Every database call is a line of code you can see, and the types you read decide [how many statements it takes](relationships.md#statements-per-call), not the number of rows. Nothing about this is configured.

**Storm issues no query you did not ask for.** There are no proxies and there is no persistence context, so reading a field never triggers a statement behind your back. A `Ref` loads when your code calls `fetch()`. A *hidden* N+1, the kind that appears in production because a template touched a relationship, cannot occur.

**The graph you declared travels with the read.** Relationships declared with `@FK` are joined into the same statement and hydrated from one result set, so for those the problem never arises. That join is cheap: it is the join you would otherwise write by hand, across indexed foreign keys, and it replaces N round trips with one.

What Storm does not do is stop you writing a loop. Calling a repository once per record still issues one statement per record. The difference is that the loop is in your code, where you can read it, rather than in the framework. Batch it with `findAllById` or an `inList` predicate (`IN` in Java), and read parents with their children as a [projection with a list](one-to-many.md), which takes one statement for the children of all parents; raising the `st.orm.sql.perf` logger shows the repetition as a row with a high execution multiplier in the [per-call summary](sql-logging.md#the-performance-log).

If you want a relationship that does *not* travel with the entity, declare it `Ref<T>` and resolve it deliberately: `fetch()` on the reference, or [`fetch(User_.city)`](refs.md#resolving-a-ref-as-part-of-the-query) on the query when the read already knows it needs the record, which brings it back in the same statement.

### Can I write raw SQL?

Yes. Use SQL templates for raw queries:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
orm.query { "SELECT * FROM user WHERE email = $email" }
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
orm.query(sql("SELECT * FROM user WHERE email = ${email}"))
    .getResultList();
```

</TabItem>
</Tabs>

Interpolated values like `email` are automatically converted to bind variables (`?`) in the generated SQL, preventing SQL injection.

### What happens to `sql(...)` when Java gets string templates?

Nothing has to change, and a template can move whenever you like. Storm's template model is the one of Java's string templates: a template is a value with fragments and values, and the library that receives it decides what happens to each value. When Java delivers the feature, Storm accepts the language's template value wherever it accepts a `sql(...)` template, with the same template elements and the same generated SQL. `sql(...)` keeps working next to it. The `${` of `sql(...)` is not a preference over the `\{` of string templates; it is the form that compiles on current Java versions. See [Built for Java String Templates](string-templates.md#built-for-java-string-templates).

### How do I handle pagination?

Storm supports two strategies. **Offset-based pagination** uses `offset()` and `limit()` on the query builder, which translates directly to SQL `OFFSET` and `LIMIT`. This works well for small tables or when users need to jump to arbitrary page numbers.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val page = orm.entity(User::class)
    .select()
    .orderByDescending(User_.createdAt)
    .offset(20)
    .limit(10)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
var page = orm.entity(User.class)
    .select()
    .orderByDescending(User_.createdAt)
    .offset(20)
    .limit(10)
    .getResultList();
```

</TabItem>
</Tabs>

For large tables where users scroll through results sequentially, prefer **scrolling** via `scroll()` with a `Scrollable`. This is available directly on repositories and on the query builder, and remains performant regardless of how deep into the result set you are. `Window` intentionally does not include a total element count, since a separate `COUNT(*)` visits every row that matches, which can be expensive on large result sets. Total counts are also inherently unstable, as rows may be inserted or deleted while a user navigates through pages. If you need a total count separately, use `resultCount` (Kotlin) or `getResultCount()` (Java) on the query builder. See [Pagination and Scrolling: Scrolling](pagination-and-scrolling.md#scrolling) for a full explanation.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val window = users.scroll(Scrollable.of(User_.id, 20))
// next() is null when the window is empty.
// hasNext() is informational; the developer decides whether to follow the cursor.
val next = window.next<User>()?.let { users.scroll(it) }
```

</TabItem>
<TabItem value="java" label="Java">

```java
Window<User> window = users.scroll(Scrollable.of(User_.id, 20));
// next() is non-null when the window has content.
// hasNext() is informational; the developer decides whether to follow the cursor.
Window<User> next = users.scroll(window.next());
```

</TabItem>
</Tabs>

### Why does my DELETE without a WHERE clause throw an exception?

By default, the `delete()` and `update()` query builders reject a statement without a condition, throwing a `PersistenceException`. A WHERE clause, a semi-join or an anti-join counts as a condition. This is a safety mechanism that prevents accidental deletion or modification of every row in a table.

This protection is particularly valuable because `QueryBuilder` is immutable. If you accidentally ignore the return value of `where()` on a delete or update builder, the WHERE clause is silently lost and the query would affect all rows. The safety check catches this at runtime:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// This throws PersistenceException: the where() return value is discarded,
// so the delete has no WHERE clause and Storm blocks it.
val builder = users.delete()
builder.where(User_.city eq city)
builder.executeUpdate()

// Correct: chain the calls so the WHERE clause is included.
users.delete()
    .where(User_.city eq city)
    .executeUpdate()
```

</TabItem>
<TabItem value="java" label="Java">

```java
// This throws PersistenceException: the where() return value is discarded,
// so the delete has no WHERE clause and Storm blocks it.
var builder = users.delete();
builder.where(User_.city, EQUALS, city);
builder.executeUpdate();

// Correct: chain the calls so the WHERE clause is included.
users.delete()
    .where(User_.city, EQUALS, city)
    .executeUpdate();
```

</TabItem>
</Tabs>

If you genuinely need to delete all rows from a table, use the `removeAll()` convenience method:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
users.removeAll()
```

</TabItem>
<TabItem value="java" label="Java">

```java
users.removeAll();
```

</TabItem>
</Tabs>

Alternatively, you can use the builder approach and call `unsafe()` to opt out of the safety check:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
users.delete().unsafe().executeUpdate()
```

</TabItem>
<TabItem value="java" label="Java">

```java
users.delete().unsafe().executeUpdate();
```

</TabItem>
</Tabs>

The `unsafe()` method signals that the absence of a condition is intentional, for a DELETE and an UPDATE alike. Without it, Storm assumes the missing condition is a mistake. The `removeAll()` convenience method calls `unsafe()` internally.

### Can I use database-specific functions?

Yes. Use SQL templates for database-specific SQL:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
orm.query { "SELECT * FROM user WHERE SOUNDEX(name) = SOUNDEX($name)" }
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
orm.query(sql("SELECT * FROM user WHERE SOUNDEX(name) = SOUNDEX(${name})"))
    .getResultList();
```

</TabItem>
</Tabs>

A template is for what the query builder has no operator for. Comparing text whatever its case has one, on every database, so it needs no `LOWER(...)` template; see the next question.

### How do I search text ignoring case?

With the operators that ignore case. `eq`, `contains`, `startsWith` and `endsWith` compare text as the column's collation does, which ignores case on MySQL, MariaDB and SQL Server by default and not on PostgreSQL, Oracle and H2. Their `IgnoreCase` forms have the database lower the column and the value alike, so the same query gives the same answer on every database, and the text ones still match what was typed literally, a `%` or `_` included:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val users = orm.findAll(User_.name containsIgnoreCase searchText)
val user = orm.find(User_.email eqIgnoreCase email)
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<User> users = orm.entity(User.class)
    .select()
    .where(User_.name, CONTAINS_IGNORE_CASE, searchText)
    .getResultList();
```

</TabItem>
</Tabs>

They ignore case, and accents follow the column's collation: MySQL and MariaDB ignore them under their default collations, and the other databases compare them as they are. To ignore accents on those, have the database remove them through a function an index is built on, applied with `SqlFunction`; see [Ignoring Accents](search.md#ignoring-accents). A plain index does not serve a lowered column, so index the lowered expression where the comparison must be served by one, and keep the plain operators on a column whose collation ignores case already. A search that matches inside words needs an index built for substring matching; see [Indexing a Search](search.md#indexing-a-search). See [Queries](queries.md) for the full list.

---

## Relationships

### How do I model one-to-many relationships?

Storm does not store collections on entities. This is intentional: collection fields on entities are the root cause of lazy loading, N+1 queries, and unpredictable fetch behavior in JPA. Query the "many" side instead, which gives you full control over filtering, ordering, and pagination of the related records:

```kotlin
// Instead of user.orders (not supported)
val orders = orm.findAll(Order_.user eq user)
```

To read parents together with their children, declare a projection with a list. The children of all users are read by one statement, and the result is complete when the call returns:

```kotlin
@ProjectionOf(User::class)
data class UserWithOrders(val id: Int, val name: String, val orders: List<OrderView>) : Projection<Int>

@ProjectionOf(Order::class)
data class OrderView(val id: Int, val status: String, val user: Ref<User>) : Projection<Int>

val users = orm.projection(UserWithOrders::class).findAll()
```

The user holds the orders as a list, and an order holds its user as a `Ref`. See [Designing Projections with Lists](one-to-many.md#designing-projections-with-lists) for the type to choose for each relationship, and [One Projection per Entity](projections.md#one-projection-per-entity) for keeping the number of classes small.

### How do I add a child to a parent, or a role to a user?

Write the entity that holds the foreign key. A list in a projection is read-only, so there is no collection to add to:

```kotlin
// One-to-many: the order names its user
orm insert Order(user = user, status = "NEW")

// Many-to-many: a row of the join entity is the link
orm insert UserRole(user, role)
orm remove UserRole(user, role)
```

`UserRole` has a composite key. Give it a [constructor that takes the two entities](entities.md#composite-primary-keys), so the code never passes the key. See [Creating and Removing Links](relationships.md#creating-links).

### Does Storm support lazy loading?

Storm has deferred loading instead. A foreign key field declared as `Ref<T>` holds only the key, and the entity loads when your code calls [`fetch()`](refs.md#deferred-loading). Use it for a relationship that most reads do not need, such as a large sub-graph. A field declared with the entity type is always loaded, in the same query.

```kotlin
data class User(@PK val id: Int = 0, @FK val department: Ref<Department>) : Entity<Int>
```

Lazy loading works through proxies, where reading a field can run a query. Storm does not have it, because it hides database access, makes an entity depend on the session that loaded it, and is the source of `LazyInitializationException` in JPA applications.

### How do I handle circular references?

Circular references (such as an employee who references a manager, who is also an employee) would cause infinite recursion during eager loading. Use `Ref<T>` to break the cycle. The `Ref` stores only the foreign key ID, preventing Storm from recursively loading the full graph. You can fetch the referenced entity on demand when needed.

```kotlin
data class Employee(@PK val id: Int = 0, @FK val manager: Ref<Employee>?) : Entity<Int>
```

---

## Transactions

### How do transactions work in Kotlin?

Storm provides a `transaction {}` block that wraps its body in a JDBC transaction. The block commits automatically on successful completion and rolls back on any exception. You can nest transactions with propagation modes (such as `NESTED` for savepoints or `REQUIRES_NEW` for independent transactions). Inside the block, all Storm operations share the same connection and participate in the same transaction.

```kotlin
transaction {
    orm insert User(name = "Alice")
    // Commits on success, rolls back on exception
}
```

### Can I use Spring's @Transactional?

Yes. With the Spring Boot starter, a `transactionBlocking { }` block in Kotlin or `transaction(...)` in Java joins the transaction of a `@Transactional` method. Without the starter, create the template with `springOrmTemplate` in Kotlin or `SpringOrmTemplate.of` in Java. See [Transaction Integration](spring-integration.md#transaction-integration).

### How do I do nested transactions?

Use propagation modes:

```kotlin
transaction(propagation = REQUIRED) {
    transaction(propagation = NESTED) {
        // Creates savepoint; can rollback independently
    }
}
```

---

## Performance

### Is Storm fast?

Yes. Storm adds minimal overhead on top of JDBC. There are no runtime proxies, no bytecode enhancement, and no reflection on the hot path (when using the generated metamodel). The framework generates SQL at query build time and executes it directly through JDBC prepared statements. Key performance features:
- Single-query entity graph loading
- Batch insert/update/delete
- Streaming for large result sets
- Connection pooling support

### How do I optimize large result sets?

Loading millions of rows into a `List` consumes proportional memory and delays processing until the entire result set is fetched. Streaming processes rows one at a time as the database returns them, keeping memory usage constant regardless of result set size. In Kotlin, Storm exposes streams as `Flow`, which integrates naturally with coroutines.

```kotlin
val users: Flow<User> = orm.entity(User::class).select().resultFlow
users.collect { processUser(it) }
```

### How does dirty checking work?

When you read an entity within a transaction, Storm stores the original field values in the entity cache. When you later call `update()` with a modified copy, Storm compares the new values against the cached original. Only the changed columns appear in the UPDATE statement, and no statement is sent when nothing changed. An entity that was not read in the same transaction is written in full. See [Dirty Checking](dirty-checking.md) for the other update modes.

---

## Troubleshooting

### My where/orderBy/limit clause has no effect

`QueryBuilder` is immutable. Every builder method returns a *new* instance with the modification applied, leaving the original unchanged. If you call a method like `where()`, `orderBy()`, or `limit()` and ignore the return value, the change is silently lost.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Wrong: the where clause is discarded
val builder = users.select()
builder.where(User_.email like "%@example.com")   // returns a new builder, but it's ignored
builder.resultList                    // executes without the WHERE clause

// Correct: chain the calls
val results = users.select()
    .where(User_.email like "%@example.com")
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Wrong: the where clause is discarded
var builder = users.select();
builder.where(User_.email, LIKE, "%@example.com");   // returns a new builder, but it's ignored
builder.getResultList();                      // executes without the WHERE clause

// Correct: chain the calls
var results = users.select()
        .where(User_.email, LIKE, "%@example.com")
        .getResultList();
```

</TabItem>
</Tabs>

This applies to all builder methods: `where()`, `orderBy()`, `limit()`, `offset()`, `distinct()`, `groupBy()`, `having()`, joins, and locking methods like `forUpdate()`. Always use the returned builder.

For DELETE and UPDATE queries, this mistake is especially dangerous because a lost WHERE clause means the operation applies to every row in the table. Storm guards against this by default: executing a DELETE or UPDATE without a condition (a WHERE clause, semi-join or anti-join) throws a `PersistenceException`. See [Why does my DELETE without a WHERE clause throw an exception?](#why-does-my-delete-without-a-where-clause-throw-an-exception) above for details.

### My entity isn't mapping correctly

Storm maps entity fields to database columns by converting field names from camelCase to snake_case. If your schema uses a different convention, explicit column annotations are required. The most common mapping issues stem from missing annotations or name mismatches.

1. Check that `@PK` is present on the primary key field.
2. Verify field names match database columns (or use `@DbColumn`).
3. Ensure the entity implements `Entity<T>` for repository operations.

### I'm getting "column not found" errors

Storm uses snake_case by default. `birthDate` maps to `birth_date`. Use `@DbColumn` for custom mappings:

```kotlin
@DbColumn("dateOfBirth") val birthDate: LocalDate
```

### Upsert isn't working

Upsert (INSERT ... ON CONFLICT) is a database-specific feature. Storm delegates to the dialect module for your database to generate the correct SQL. Without the dialect dependency, Storm cannot produce the upsert syntax.

1. Ensure you have included the dialect dependency for your database.
2. Verify your table has a primary key constraint. Upsert resolves the conflict on the primary key; on MySQL and MariaDB any unique key also triggers the update.
3. Assign the key on the entity (`@PK(generation = NONE)`) when the row is identified by a value from the source. With a generated key, the default `0` (Kotlin) or `null` (Java) always inserts and a set id updates. A row identified by another unique column needs a [SQL template](upserts.md#rows-identified-by-another-unique-column).

### Refs won't fetch

A `Ref` that Storm read from the database can fetch, inside a transaction or outside one. A `Ref` created with `Ref.of(Type.class, id)` holds only the type and the key, so `fetch()` throws a `PersistenceException`. Pass it to `findByRef` or `getByRef` of the repository.

### Streams are empty or already closed

Storm's Java streams are backed by a JDBC `ResultSet`, which is tied to the database connection. The stream must be consumed within the scope that opened it. Returning an unconsumed stream from a try-with-resources block closes the underlying `ResultSet` before the caller can read any rows. Either consume the stream inside the block or ensure the caller is responsible for closing it.

```java
// Wrong: stream closed before consumption
Stream<User> getUsers() {
    try (var users = orm.entity(User.class).select().getResultStream()) {
        return users;  // Stream is closed when method returns
    }
}

// Right: consume within the block
List<User> getUsers() {
    try (var users = orm.entity(User.class).select().getResultStream()) {
        return users.toList();
    }
}
```

### How do I see the SQL Storm generates?

Raise the `st.orm.sql` logger:

```yaml
logging:
  level:
    st.orm.sql: DEBUG
```

Every executed statement is logged, whichever repository, query builder or template issued it. To see executable SQL with actual parameter values instead of `?` placeholders, raise it to `TRACE`. Values are database values, so `TRACE` is the level to keep out of production.

See [SQL Logging](sql-logging.md) for the full guide.

### The Kotlin compiler crashes with "Unexpected FirPlaceholderProjectionImpl"

This is a Kotlin 2.0.x compiler bug, fixed in **Kotlin 2.1.0**. It reports an unresolved call as an internal error
rather than a diagnostic, whenever the call uses `_` type-argument placeholders:

```
org.jetbrains.kotlin.util.FileAnalysisException: While analysing Foo.kt:12:9:
    Unexpected FirPlaceholderProjectionImpl
```

On 2.1.0 and later the same code reports `Unresolved reference 'select'`, which names the real problem. Upgrading
the Kotlin version is the fix; nothing about Storm changes.

If you are on 2.0.x, read the crash as "something in this call does not resolve". It names nothing you wrote, so it
can stand in for any resolution failure at that call site. Two causes account for most of them.

**A dependency compiled by a newer Kotlin.** A 2.0.x compiler cannot read metadata from Kotlin 2.2 or later, so every
call into that library becomes unresolved. Look for this line above the crash, which is the one that actually explains
it:

```
Module was compiled with an incompatible version of Kotlin.
The binary version of its metadata is 2.2.0, expected version is 2.0.0.
```

A 2.1-built dependency is fine; 2.2 is where it breaks.

**A missing import**, because repository operations are top-level extension functions:

```kotlin
import st.orm.repository.*
```

`import st.orm.template.*` does not bring them in, since they live in `st.orm.repository`. Import both packages with
wildcards rather than naming functions individually. Without it, a call such as `select<UserSummary, _, _> { ... }`
has no applicable candidate at all: the extension is out of scope, and no `select` member matches a call that passes
a template lambda and three type arguments. Replacing the placeholders with explicit type arguments turns the crash
back into a readable error on 2.0.x, which is a quick way to find the cause without upgrading.

### My application does not start because schema validation fails

At startup, Storm compares your entities and projections with the database, and stops when they do not match:

```
Schema validation failed with 1 error(s):
  - OwnerSummary [TYPE_INCOMPATIBLE]: Column 'last_visit' in the result of the query: Java type 'LocalDate' is not compatible with SQL type 'int' (4).
If intentional, use @DbIgnore to exclude specific types or fields from validation.
```

Look up the error kind, here `TYPE_INCOMPATIBLE`, in [Resolving Findings](validation.md#resolving-findings). It gives the fix for each kind, and the annotation to use when the mismatch is intended.

If the column of a `@ProjectionQuery` is written as `NULL AS last_visit`, [give it a type with a cast](validation.md#a-column-that-is-always-null).

### Schema validation warns about type narrowing

A `TYPE_NARROWING` warning means that a value can lose something, or can fail, on its way from the column to the field. A Kotlin `Int` on a `DOUBLE PRECISION` column loses the fraction, for example. In a `@ProjectionQuery`, it also means that the driver converts the value, as with a text that is read as a `LocalDate`. The application starts, because the mapping works for the values that fit.

To resolve it, give the field the type of the column, or cast the column in the SQL of the `@ProjectionQuery`. If every value fits, leave the field out of the check:

```kotlin
data class User(
    @PK val id: Int = 0,
    @DbIgnore("Holds whole numbers only")
    val score: Int
) : Entity<Int>
```

To treat these warnings as errors, enable strict mode:

```yaml
storm:
  validation:
    strict: true
```

See [Configuration: Schema Validation](configuration.md#schema-validation) for details.

### Can I use Storm without Spring?

Yes. Storm has no dependency on Spring. Create an `ORMTemplate` from any JDBC `DataSource`:

```kotlin
val orm = ORMTemplate.of(dataSource)
```

Spring integration is optional via the `storm-spring` or `storm-kotlin-spring` modules.
