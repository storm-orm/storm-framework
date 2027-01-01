# Repositories

import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

An entity repository is the entry point for working with one entity type: create, read, update, and delete, plus querying and filtering.

---

## Getting a Repository

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

Storm provides two ways to obtain a repository. The generic `entity()` method returns a built-in repository with standard CRUD operations. For custom query methods, define your own interface extending `EntityRepository` and retrieve it with `repository()` (covered below in Custom Repositories).

```kotlin
val orm = ORMTemplate.of(dataSource)

// Generic entity repository: EntityRepository<User, Int>, the ID type inferred from User
val users = orm.entity(User::class)
```

</TabItem>
<TabItem value="java" label="Java">

The Java API follows the same pattern as Kotlin. The generic `entity()` method provides standard CRUD operations; custom interfaces use `repository()`.

```java
var orm = ORMTemplate.of(dataSource);

// Generic entity repository
EntityRepository<User, Integer> users = orm.entity(User.class);
```

</TabItem>
</Tabs>

---

## Reading Method Names

Repository method names follow a grammar, so you can mostly construct the name you need rather than searching for it:

| Part | Meaning |
|---|---|
| `find` | yields nothing when there is no match: `null` in Kotlin, an empty `Optional` in Java |
| `get` | throws when there is no match |
| `findAll` | yields a list |
| `Ref` before `By` | returns a `Ref` in place of the entity |
| `Id` | selects on the primary key |

A ref argument is an overload rather than a separate method. The same name takes a value or a ref, and the compiler picks by argument type:

```kotlin
users.findAllBy(User_.city, city)      // List<User>      selected by a City
users.findAllBy(User_.city, cityRef)   // List<User>      selected by a Ref<City>
users.findAllRefBy(User_.city, city)   // List<Ref<User>> selected by a City
```

The `ByRef` suffix marks the two cases where a distinct name is unavoidable. Selecting on a *collection* of refs erases to the same signature on the JVM as a collection of values, so the ref form needs its own name:

```kotlin
users.findAllBy(User_.city, cities)       // List<User> selected by City values
users.findAllByRef(User_.city, cityRefs)  // List<User> selected by Ref<City> values
```

Selecting on the entity's own refs takes the suffix for the same reason, as in `findByRef(ref)`, `findAllByRef(refs)` and `removeByRef(ref)`.

---

## Basic CRUD Operations

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

All CRUD operations use the entity's primary key (marked with `@PK`) for identity. Insert returns the entity with any database-generated fields populated (such as auto-increment IDs). Update and remove match by primary key. Query methods accept metamodel-based filter expressions that compile to parameterized WHERE clauses.

```kotlin
// Create
val user = orm insert User(
    email = "alice@example.com",
    name = "Alice",
    birthDate = LocalDate.of(1990, 5, 15)
)

// Read
val found: User? = orm.entity(User::class).findById(user.id)
val alice: User? = orm.find(User_.name eq "Alice")
val all: List<User> = orm.findAll(User_.city eq city)

// Update
orm update user.copy(name = "Alice Johnson")

// Remove
orm remove user

// Remove by condition
orm.removeAllBy(User_.city, city)

// Remove by predicate
orm.removeAll(User_.postalCode.isNull())

// Remove all
orm.removeAll<User>()

// Delete all (builder approach, requires unsafe() to confirm intent)
orm.entity(User::class).delete().unsafe().executeUpdate()
```

</TabItem>
<TabItem value="java" label="Java">

Java CRUD operations use the fluent builder pattern. Since Java records are immutable, an update passes a new record; the generated `User_.builder(user)` copies the record and changes only the fields you set.

```java
// Insert
User user = users.insertAndFetch(User_.builder()
    .email("alice@example.com")
    .name("Alice")
    .birthDate(LocalDate.of(1990, 5, 15))
    .city(city)
    .build());

// Read
Optional<User> found = users.select()
    .where(User_.id, EQUALS, user.id())
    .getOptionalResult();

List<User> all = users.select()
    .where(User_.city, EQUALS, city)
    .getResultList();

// Update
users.update(User_.builder(user).name("Alice Johnson").build());

// Remove
users.remove(user);

// Remove all
users.removeAll();

// Delete all (builder approach, requires unsafe() to confirm intent)
users.delete().unsafe().executeUpdate();
```

</TabItem>
</Tabs>

:::warning Safety Check
Storm rejects a DELETE or UPDATE built without a condition, throwing a `PersistenceException`; a WHERE clause, a semi-join or an anti-join counts as a condition. This prevents accidental bulk deletions and updates, which is especially important because `QueryBuilder` is immutable and a lost `where()` return value would silently drop the filter. Call `unsafe()` to opt out of this check when you intentionally want to affect all rows. The `removeAll()` convenience method calls `unsafe()` internally.
:::

An update writes the columns that changed since the transaction read the row, and nothing when none did. A row that the transaction did not read is written in full. See [Dirty Checking](dirty-checking.md).

A write the database refuses for a constraint throws an `IntegrityViolationException` naming the kind of rule and the entity's fields, and `validate(entity)` checks an entity against its columns before the write. See [Integrity Violations](error-handling.md#integrity-violations).

### Removing by Id or Ref

`remove(entity)` and `remove(entities)` are strict: holding an entity implies that its row exists, so a row that is gone throws an `UnexpectedRowCountException`. `removeById` and `removeByRef` are their idempotent counterparts: an id or ref without a row is not an error. Use them for a removal that may race with a concurrent delete or may run more than once. Both take a single key or many: a collection, a Java `Stream` or a Kotlin `Flow`, removed in batches with one DELETE per batch.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val users = orm.entity(User::class)
users.removeById(userId)
users.removeById(listOf(1, 2, 3))
users.removeByRef(userRefs)
```

</TabItem>
<TabItem value="java" label="Java">

```java
var users = orm.entity(User.class);
users.removeById(userId);
users.removeById(List.of(1, 2, 3));
users.removeByRef(userRefs);
```

</TabItem>
</Tabs>

### Updating Columns by Condition

`update(entity)` writes an entity you read. To set a few columns on rows you have not read, use the `update()` builder, the counterpart of `delete()`: `set` names the columns through the metamodel and the conditions select the rows, in one statement.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
pets.update {
    set(Pet_.owner, newOwner)
    where(Pet_.owner eq previousOwner)
}.executeUpdate()
```

</TabItem>
<TabItem value="java" label="Java">

```java
pets.update()
    .set(Pet_.owner, newOwner)
    .where(Pet_.owner, EQUALS, previousOwner)
    .executeUpdate();
```

</TabItem>
</Tabs>

Which to use depends on whether the transaction read the rows. Rows it did not read take the builder. An entity it did read takes `update(entity)`, which writes only the columns that changed. Either way the table keeps one entity: a second, partial entity mapping the same table for writes is not needed. Like `delete()`, the builder requires a condition unless `unsafe()` is called; it also increments the `@Version` field, fires no entity callbacks, and evicts the entities of its type from the transaction's entity cache. See [Updating Rows by Condition](queries.md#updating-rows-by-condition) for what `set` takes and refuses and the SQL each database runs.

---

## Streaming

A [projection with lists](one-to-many.md#what-a-list-does-not-do) cannot be streamed, because its lists are read once the parents are known. Read it with `windows(size)`, where each window is complete.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

For result sets that may be large, streaming avoids loading all rows into memory at once. Kotlin's `Flow` provides automatic resource management through structured concurrency: the underlying database cursor and connection are released when the flow completes or is cancelled, without requiring explicit cleanup.

```kotlin
val stream: Flow<User> = users.select().resultFlow
val count = stream.count()

// Collect to list
val userList: List<User> = stream.toList()
```

A flow is one open statement, and the connection it reads from is consume-only until its last row is emitted or collection is cancelled: a query, a `Ref.fetch()` or a write from inside the collector is refused inside a transaction, on every database. A loop that needs the connection iterates in windows instead, one closed statement per window:

```kotlin
users.windows(1000).collect { window ->
    users.update(window.content().map { it.copy(email = it.email.lowercase()) })
}
```

</TabItem>
<TabItem value="java" label="Java">

Java streams over database results hold open a database cursor and connection. You must close the stream explicitly, either with try-with-resources or by calling `close()`. Failing to close the stream leaks database connections.

```java
try (Stream<User> stream = users.select().getResultStream()) {
    List<Integer> userIds = stream.map(User::id).toList();
}
```

A stream is one open statement, and the connection it reads from is consume-only until it is read to its end or closed: a query, a `Ref.fetch()` or a write from inside the loop is refused inside a transaction, on every database. A loop that needs the connection iterates in windows instead, one closed statement per window, with nothing to close:

```java
users.windows(1000).forEach(window ->
    users.update(window.content().stream()
        .map(user -> User_.builder(user).email(user.email().toLowerCase()).build())
        .toList()));
```

</TabItem>
</Tabs>

See [Batch Processing & Streaming](batch-streaming.md#streaming) for the two shapes side by side.

---

## Unique Key Lookups

When a field is annotated with `@UK`, the metamodel generates a `Metamodel.Key` instance that enables type-safe single-result lookups:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val user: User? = users.findBy(User_.email, "alice@example.com")
val user: User = users.getBy(User_.email, "alice@example.com")  // throws if not found
```

</TabItem>
<TabItem value="java" label="Java">

```java
Optional<User> user = users.findBy(User_.email, "alice@example.com");
User user = users.getBy(User_.email, "alice@example.com");  // throws if not found
```

</TabItem>
</Tabs>

Since `@PK` implies `@UK`, primary key fields also work with `findBy` and `getBy`.

Entities loaded within a transaction are cached. See [Entity Cache](entity-cache.md) for details.

---

## Offset-Based Pagination

Storm provides built-in `Page` and `Pageable` types for offset-based pagination. These eliminate the need to write manual `LIMIT`/`OFFSET` queries or define your own page wrapper. The repository handles the count query and result slicing automatically. For query-builder-level pagination (manual offset/limit, Page with query builder), see [Pagination and Scrolling: Pagination](pagination-and-scrolling.md#pagination).

### Page and Pageable

A `Pageable` describes a pagination request: which page to fetch, how many results per page, and an optional sort order. A `Page` holds the results along with metadata such as the total number of matching results, the total number of pages, and navigation helpers.

| `Page` field / method | Description |
|---|---|
| `content` | The list of results for this page |
| `totalCount` | Total number of matching rows across all pages |
| `pageNumber()` | Zero-based index of the current page |
| `pageSize()` | Maximum number of elements per page |
| `totalPages()` | Total number of pages |
| `hasNext()` | Whether a next page exists |
| `hasPrevious()` | Whether a previous page exists |
| `next()` | Returns a `Pageable` for the next page (preserves sort orders) |
| `previous()` | Returns a `Pageable` for the previous page (preserves sort orders), or `null` on the first page |

Create a `Pageable` using one of the factory methods:

- `Pageable.ofSize(pageSize)` creates a request for the first page (page 0) with the given size.
- `Pageable.of(pageNumber, pageSize)` creates a request for a specific page.
- Chain `.sortBy(field)` or `.sortByDescending(field)` to add sort orders.

### Basic Usage

The simplest way to paginate is to call `page(pageNumber, pageSize)` on a repository. For more control over sorting, construct a `Pageable` and pass it to `page(pageable)`.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// First page of 20 users
val page1: Page<User> = users.page(0, 20)

// Using Pageable with sort order
val pageable = Pageable.ofSize(20).sortBy(User_.name)
val page: Page<User> = users.page(pageable)

// Navigate to next page
if (page.hasNext()) {
    val nextPage = users.page(page.next())
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
// First page of 20 users
Page<User> page1 = users.page(0, 20);

// Using Pageable with sort order
Pageable pageable = Pageable.ofSize(20).sortBy(User_.name);
Page<User> page = users.page(pageable);

// Navigate to next page
if (page.hasNext()) {
    Page<User> nextPage = users.page(page.next());
}
```

</TabItem>
</Tabs>

### Slices

`slice` is `page` without the count query: the same `Pageable`, one row beyond the page size to decide `hasNext`, and the request's `next()` and `previous()` to navigate. Use it for a "load more" that needs no total.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val pageable = Pageable.ofSize(20).sortBy(User_.email)
val slice: Slice<User> = users.slice(pageable)
if (slice.hasNext()) {
    val more = users.slice(pageable.next())
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
Pageable pageable = Pageable.ofSize(20).sortBy(User_.email);
Slice<User> slice = users.slice(pageable);
if (slice.hasNext()) {
    Slice<User> more = users.slice(pageable.next());
}
```

</TabItem>
</Tabs>

### Ref Variants

Use `pageRef` and `sliceRef` to load only primary keys instead of full entities, returning a `Page<Ref<E>>` or a `Slice<Ref<E>>`. This is useful when you need identifiers for a subsequent batch operation without the overhead of fetching full entity data.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val refPage: Page<Ref<User>> = users.pageRef(0, 20)
```

</TabItem>
<TabItem value="java" label="Java">

```java
Page<Ref<User>> refPage = users.pageRef(0, 20);
```

</TabItem>
</Tabs>

---

## Scrolling

Repositories provide convenience methods for scrolling through result sets by keyset, where a unique column value (typically the primary key) makes every row addressable. This approach avoids the performance issues of `OFFSET` on large tables, because the database can seek directly to a row using an index rather than scanning and discarding skipped rows.

The key parameter must be a `Metamodel.Key`, which is generated for fields annotated with `@UK` or `@PK`. See [Metamodel](metamodel.md#unique-keys-uk-and-metamodelkey) for details.

The `scroll` method accepts a `Scrollable<E>`, which states the ordering, the window size and optionally the position to continue from, and returns a `Window<E>`: the content in the request's sort order, informational `hasNext`/`hasPrevious` flags, and `Scrollable<E>` navigation tokens for the adjacent windows. Navigation tokens (`next()`, `previous()`) are always present when the window has content; they are only `null` when the window is empty. The flags say whether rows existed after and before the window at query time, but they do not gate access to the tokens. Since new data may appear after the query, the developer decides whether to follow a token.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// First window of 20 users ordered by id
val window: Window<User> = users.scroll(Scrollable.of(User_.id, 20))

// The window after it, and the window before that, both in id order
val next = window.next<User>()?.let { users.scroll(it) }
val previous = next?.previous<User>()?.let { users.scroll(it) }

// Newest first: the key descending
val latest: Window<User> = users.scroll(Scrollable.of(User_.id, 20).descending())

// Optionally check hasNext/hasPrevious to decide whether to follow a token.
// These flags reflect a snapshot at query time; new data may appear afterward.
if (window.hasNext()) {
    // more rows existed after this window when the query ran
}
```

To scroll through a filtered subset, use the query builder with `scroll` as a terminal operation. The filter and the keyset condition are combined with AND.

```kotlin
val cityWindow = users.select()
    .where(User_.city eq city)
    .scroll(Scrollable.of(User_.id, 20))
val nextInCity = cityWindow.next<User>()?.let {
    users.select()
        .where(User_.city eq city)
        .scroll(it)
}
```

The request owns the ordering, so the scroll methods reject explicit `orderBy()` calls. Every window comes back in the request's sort order, the one reached through `previous()` included. See [Pagination and Scrolling: Scrolling](pagination-and-scrolling.md#scrolling) for full details.

</TabItem>
<TabItem value="java" label="Java">

The same scrolling methods described in the Kotlin section are available on Java repositories. The `scroll` method accepts a `Scrollable<E>` and returns a `Window<E>` containing the `content()`, informational `hasNext()`/`hasPrevious()` flags, and `Scrollable<E>` navigation tokens (`next()`, `previous()`) that are always present when the window has content.

```java
// First window of 20 users ordered by id
Window<User> window = users.scroll(Scrollable.of(User_.id, 20));

// The window after it, and the window before that, both in id order
Window<User> next = users.scroll(window.next());
Window<User> previous = users.scroll(next.previous());

// Newest first: the key descending
Window<User> latest = users.scroll(Scrollable.of(User_.id, 20).descending());

// Optionally check hasNext/hasPrevious to decide whether to follow a token.
// These flags reflect a snapshot at query time; new data may appear afterward.
if (window.hasNext()) {
    // more rows existed after this window when the query ran
}
```

For filtered results, use the query builder and call `scroll` as a terminal operation. The filter and the keyset condition are combined with AND.

```java
Window<User> cityWindow = users.select()
    .where(User_.city, EQUALS, city)
    .scroll(Scrollable.of(User_.id, 20));
```

As with Kotlin, the request owns the ordering, so the scroll methods reject explicit `orderBy()` calls, and every window comes back in the request's sort order. See [Pagination and Scrolling: Scrolling](pagination-and-scrolling.md#scrolling) for full details.

</TabItem>
</Tabs>

### Scrolling with Sort

When you need to sort by a non-unique column (for example, a date or status), add sort fields to the request with `sortBy` and `sortByDescending`. They order before the key, each in its own direction, and the key stays the tiebreaker, so paging is deterministic even when sort values repeat. Sort fields must not allow NULL values.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Oldest first: creation date ascending, id as tiebreaker
val window: Window<Post> = posts.scroll(Scrollable.of(Post_.id, 20).sortBy(Post_.createdAt))

// Newest first: creation date descending, key descending to match
val latest: Window<Post> = posts.scroll(Scrollable.of(Post_.id, 20).sortByDescending(Post_.createdAt).descending())

// City, then birth date, then id
val byName: Window<User> = users.scroll(Scrollable.of(User_.id, 20).sortBy(User_.city).sortBy(User_.birthDate))

// Next window
val next = window.next<Post>()?.let { posts.scroll(it) }

// With filter (use query builder)
val matching = posts.select()
    .where(Post_.title like "%storm%")
    .scroll(Scrollable.of(Post_.id, 20).sortBy(Post_.createdAt))
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Oldest first: creation date ascending, id as tiebreaker
Window<Post> window = posts.scroll(Scrollable.of(Post_.id, 20).sortBy(Post_.createdAt));

// Newest first: creation date descending, key descending to match
Window<Post> latest = posts.scroll(Scrollable.of(Post_.id, 20).sortByDescending(Post_.createdAt).descending());

// City, then birth date, then id
Window<User> byName = users.scroll(Scrollable.of(User_.id, 20).sortBy(User_.city).sortBy(User_.birthDate));

// Next window
Window<Post> next = posts.scroll(window.next());
```

</TabItem>
</Tabs>

The `Window` carries navigation tokens (`next()`, `previous()`) that hold the row's sort and key values, so the client does not need to extract them. The values are read from the row alongside the result, which is why `scrollRef` and `selectRef().scroll(...)` navigate exactly like a window of entities. For REST APIs, `nextCursor()` and `previousCursor()` provide a serialized form: `nextCursor()` returns `null` when `hasNext` is false, and `previousCursor()` returns `null` when `hasPrevious` is false.

For queries that need joins, projections, or more complex filtering, use the query builder and call `scroll` as a terminal operation. See [Pagination and Scrolling: Scrolling](pagination-and-scrolling.md#scrolling) for full details on how scrolling composes with WHERE clauses, including indexing recommendations.

## Pagination vs. Scrolling

Storm supports two strategies for traversing large result sets. The table below summarizes the trade-offs to help you choose.

| Factor | Pagination (`page`) | Scrolling (`scroll`) |
|---|---|---|
| Request type | `Pageable` | `Scrollable<T>` |
| Result type | `Page` | `Window` |
| Navigation | page number | cursor |
| Count query | yes | no |
| Random access | yes | no |
| Performance at page 1 | Good | Good |
| Performance at page 1,000 | Degrades (database must skip rows) | Consistent (index seek) |
| Handles concurrent inserts | Rows may shift between pages | Stable cursor |
| Navigate forward | `page.next()` | `window.next()` |
| Navigate backward | `page.previous()` | `window.previous()`, same order as forward |

Use pagination when you need random page access or a total count (for example, displaying "Page 3 of 12" in a UI). Use scrolling when you need consistent performance over deep result sets or when the data changes frequently between requests.

---

## Refs

Refs are lightweight identifiers that carry only the record type and primary key. Selecting refs instead of full entities reduces memory usage and network bandwidth when you only need IDs for subsequent operations, such as batch lookups or filtering. See [Refs](refs.md) for a detailed discussion.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Select refs (lightweight identifiers)
val refs: List<Ref<User>> = users.selectRef().resultList

// Load the records of refs
val loaded: List<User> = users.findAllByRef(refs)

// Or read them as a flow of rows
val flow: Flow<User> = users.select().whereRef(refs).resultFlow
```

</TabItem>
<TabItem value="java" label="Java">

Refs carry only the primary key and record type, making them suitable for batch operations where loading full records would be wasteful. A result stream must be closed.

```java
// Select refs (lightweight identifiers)
List<Ref<User>> refs = users.selectRef().getResultList();

// Load the records of refs
List<User> loaded = users.findAllByRef(refs);

// Or read them as a stream of rows
try (Stream<User> stream = users.select().whereRef(refs).getResultStream()) {
    // Process users
}
```

</TabItem>
</Tabs>

---

## Custom Repositories

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

Custom repositories let you encapsulate domain-specific queries behind a typed interface. Define an interface that extends `EntityRepository`, add methods with default implementations that use the inherited query API, and retrieve it from `orm.repository()`. This keeps query logic in a single place and makes it testable through interface substitution.

The advantage over using the generic `entity()` repository is that custom methods express domain intent (e.g., `findByEmail`) rather than exposing raw query construction to callers.

```kotlin
interface UserRepository : EntityRepository<User, Int> {

    // Custom query method
    fun findByEmail(email: String): User? =
        find(User_.email eq email)

    // Custom query with multiple conditions
    fun findByNameInCity(name: String, city: City): List<User> =
        findAll((User_.city eq city) and (User_.name eq name))
}
```

Get the repository:

```kotlin
val userRepository: UserRepository = orm.repository<UserRepository>()
```

</TabItem>
<TabItem value="java" label="Java">

Java custom repositories follow the same pattern as Kotlin, using `default` methods to provide implementations. The fluent builder API chains `where`, `and`, and `or` calls to construct type-safe filter expressions.

```java
interface UserRepository extends EntityRepository<User, Integer> {

    // Custom query method
    default Optional<User> findByEmail(String email) {
        return select()
            .where(User_.email, EQUALS, email)
            .getOptionalResult();
    }

    // Custom query with multiple conditions
    default List<User> findByNameInCity(String name, City city) {
        return select()
            .where(it -> it.where(User_.city, EQUALS, city)
                    .and(it.where(User_.name, EQUALS, name)))
            .getResultList();
    }
}
```

Get the repository:

```java
UserRepository userRepository = orm.repository(UserRepository.class);
```

</TabItem>
</Tabs>

A repository is about one kind of row, and its methods return that row in the shape the caller needs: the entity, a [projection of it](projections.md#in-the-repository-of-the-entity), or a [result class](queries.md#selecting-another-type) for a count or a sum. A projection of an entity therefore needs no repository of its own:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
interface OwnerRepository : EntityRepository<Owner, Int> {

    fun findViewById(id: Int): OwnerView? =
        select(OwnerView::class).where(id).optionalResult
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
interface OwnerRepository extends EntityRepository<Owner, Integer> {

    default Optional<OwnerView> findViewById(int id) {
        return select(OwnerView.class).where(id).getOptionalResult();
    }
}
```

</TabItem>
</Tabs>

A repository can also extend an interface of your own that extends `EntityRepository`, so repositories can share methods. Storm follows the type arguments to the entity, wherever that interface declares them.

On Java 24 and up, `repository()` returns an instance of a class Storm writes for the interface the first time it is asked for, named after it with `$Storm` and placed in its package. Each method calls the built-in repository or the interface's own method body directly, so stack traces show the interface's methods and no proxy frames, and in a [native image](graalvm.md) the class is written during the build. Nothing is written to your sources or build output. On Java 21 to 23 the repository is a JDK proxy, and the two behave the same. In a modular application, Storm writes the class only where the interface's package is open to it, `opens com.example.repository to storm.core;`; otherwise the repository stays a proxy, which calls the methods of a public interface in an exported package.

Kotlin does not ask you to declare a checked exception, such as an `IOException`. Annotate a repository method with `@Throws` when its caller catches one:

```kotlin
interface OwnerRepository : EntityRepository<Owner, Int> {
    @Throws(IOException::class)
    fun export(path: Path) {
        Files.writeString(path, findAll().toString())
    }
}
```

Without the annotation the caller can get an `UndeclaredThrowableException` with the `IOException` as its cause. The JDK wraps the exception where the repository is a proxy, and Spring does so where it applies advice to the repository, such as `@Transactional`.

---

## Repository with Spring

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

Repositories can be injected using Spring's dependency injection:

```kotlin
@Service
class UserService(
    private val userRepository: UserRepository
) {
    fun findUser(email: String): User? =
        userRepository.findByEmail(email)
}
```

</TabItem>
<TabItem value="java" label="Java">

Repositories can be injected using Spring's dependency injection:

```java
@Service
public class UserService {

    private final UserRepository userRepository;

    public UserService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    public Optional<User> findUser(String email) {
        return userRepository.findByEmail(email);
    }
}
```

</TabItem>
</Tabs>

---

## Spring Configuration

Storm repositories are plain interfaces, so Spring cannot discover them through component scanning. The `RepositoryBeanFactoryPostProcessor` bridges this gap by scanning specified packages for interfaces that extend `EntityRepository` or `ProjectionRepository` and registering proxy implementations as Spring beans. Once registered, you can inject repositories through standard constructor injection. See [Spring Integration](spring-integration.md) for full configuration details.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@Configuration
class AcmeRepositoryBeanFactoryPostProcessor : RepositoryBeanFactoryPostProcessor() {

    override fun getRepositoryBasePackages(): Array<String> =
        arrayOf("com.acme.repository")
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
@Configuration
public class AcmeRepositoryBeanFactoryPostProcessor extends RepositoryBeanFactoryPostProcessor {

    @Override
    public String[] getRepositoryBasePackages() {
        return new String[] { "com.acme.repository" };
    }
}
```

</TabItem>
</Tabs>

## Tips

1. **Use custom repositories.** Encapsulate domain-specific queries in repository interfaces.
2. **Close streams.** Always close `Stream` results to release database resources.
3. **Prefer Kotlin Flow.** Kotlin's Flow automatically handles resource cleanup.
4. **Use Spring injection.** Let Spring manage repository lifecycle for cleaner code.
