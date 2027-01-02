---
name: storm-repository-kotlin
description: Write Storm repositories in Kotlin, covering EntityRepository, custom repository interfaces, CRUD, batching, transactions, and entity lifecycle callbacks. Use when adding or changing a repository in Kotlin.
---

Help the user write a Storm repository using Kotlin.

**Use Storm's own `EntityRepository` API with a JDBC `DataSource`.** Storm can run on top of JPA, but generated repository code never uses `EntityManager`, `@PersistenceContext`, or Spring Data JPA repositories.

## Key Imports

```kotlin
import st.orm.repository.*                       // EntityRepository, plus every repository extension:
                                                 //   repository<UserRepository>(),
                                                 //   findBy, findAllBy, insert, writeSet,
                                                 //   exists, count, ...
                                                 // Use the wildcard: these are top-level extensions, and naming
                                                 // them one by one is how an import ends up missing.
import st.orm.template.*                         // ORMTemplate, QueryBuilder, orm, ref, eq, neq, etc.
import st.orm.Operator.*                         // escape hatch: only when the operator is chosen at runtime
import st.orm.Ref                                // Reference with deferred loading
import st.orm.Page                               // Offset-based pagination result
import st.orm.Pageable                           // Pagination request
import st.orm.Scrollable                         // Keyset scrolling cursor (single type param: Scrollable<T>)
import st.orm.Window                             // Keyset scrolling result (Window<R>)
import st.orm.EntityCallback                     // Entity lifecycle callback on the write path
import st.orm.EntityCallbacks                    // Declares an entity's callbacks on the entity
import st.orm.test.StormTest                     // Test annotation
import st.orm.test.SqlCapture                    // SQL capture for verification
import st.orm.test.CapturedSql.Operation         // SELECT, INSERT, UPDATE, DELETE, UNDEFINED
import org.junit.jupiter.api.Assertions.*        // assertEquals, assertTrue, assertFalse
```

Ask: which entity, what custom queries?

**Repository rule: every database query lives in a repository interface.** Services orchestrate by calling repository methods and never build queries directly. When a skill or tool generates a query, place it in the appropriate repository interface.

**Layering rule: follow the codebase's existing convention first.** If handlers already use repositories directly, or a service layer is consistently in place, match that style rather than introduce a competing one.

Absent a clear stance (new code, greenfield), promote controller → service → repository: controllers never inject repositories, and services own the transaction boundaries and return view-model types. Never mix styles: layer-skipping controllers undermine the service layer's cross-cutting concerns (transactions, caching, authorization).

**One repository per entity, whatever its methods return.** A method returns the entity, a projection of it, or a result class. Do not add a `ProjectionRepository` for a projection with `@ProjectionOf` an entity: select it in the repository of that entity.

```kotlin
interface OwnerRepository : EntityRepository<Owner, Int> {
    fun findViewByRef(owner: Ref<Owner>): OwnerView? = select(OwnerView::class).where(owner).optionalResult

    fun findAllViewByCity(city: Ref<City>): List<OwnerView> = select(OwnerView::class)
        .where(Owner_.address.city eq city)
        .orderBy(Owner_.lastName)
        .resultList
}
```

- Conditions and order take the paths of the entity (`Owner_`), also for tables the projection leaves out.
- Name the shape before `By`, where `Ref` goes: `findAllByCity` returns `Owner`, `findAllViewByCity` returns `OwnerView`, `findAllSummaryByCity` returns `OwnerSummary`.
- Before you add a projection for a method, load /storm-projection-kotlin: it says whether one is needed and how it is named.
- Extend `ProjectionRepository` only for a projection without an entity (a database view, a `@ProjectionQuery`).

**Result types are plain data classes, never `Data`.** Custom query result types (aggregation DTOs, computed shapes) do NOT implement `Data`, which is reserved for table-backed types. Define them top-level in the repository file whose queries return them, not in the model package, and document each one as a query result shape:

```kotlin
/**
 * Query result shape: user count per city. Not backed by a database table
 * or view, so it is a plain data class, deliberately not a Data type.
 */
data class CityUserCount(val city: City, val userCount: Long)
```

**Detect the framework from the build file** (pom.xml or build.gradle.kts). `storm-kotlin-spring-boot-starter` or `spring-boot-starter` means Spring Boot; `storm-ktor` or `ktor-server-core` means Ktor; neither means standalone. Suggest the matching repository registration pattern below.

**In Spring Boot or Ktor, inject repositories.** Prefer constructor-injected repositories over `orm.entity(User::class)` or `orm.repository<UserRepository>()` lookups. Lookup via `orm` is for standalone (non-DI) use and tests only; in DI environments, repositories are beans or components.

## Getting a Repository

### Spring Boot (preferred in DI environments)

Inject repositories through the constructor. The Spring Boot Starter (or a `RepositoryBeanFactoryPostProcessor`) registers repository interfaces as beans:

```kotlin
@Service
class UserService(private val userRepository: UserRepository) {
    fun findUser(email: String) = userRepository.findByEmail(email)
}

// For generic entity access without a custom repository, inject EntityRepository directly:
@Service
class CityService(private val cities: EntityRepository<City, Int>) {
    fun findAll() = cities.findAll()
}
```

### Ktor

Installing the `Storm` plugin registers the repositories from the compile-time index. Access them with a bare `repository<T>()` in route handlers:

```kotlin
get("/users/{email}") {
    val userRepository = repository<UserRepository>()
    call.respond(userRepository.findByEmail(call.parameters.getOrFail("email")))
}
```

### Standalone / Tests

Create repositories directly from the `ORMTemplate` (no DI container):

```kotlin
// Generic entity access (no custom interface needed)
val users = orm.entity(User::class)          // EntityRepository<User, Int>: the ID type is inferred from User

// Custom repository (interface with explicit query method bodies)
val userRepository = orm.repository<UserRepository>()  // import st.orm.repository.repository
```

**Prefer the reified form unless it needs `_` placeholders; then use the class literal.** A join and its `on` use the same form. Repositories are looked up by class, `orm.entity(User::class)`, which infers the ID type, and a different result type is selected by class, `users.select(City::class)`.

```kotlin
// ⚠️ Repository interfaces MUST import the predicate operators: they are Kotlin extension functions.
// import st.orm.template.eq   (and neq, like, greater, less, etc.), or simply import st.orm.template.*
// Without the import, `eq` etc. will not resolve in the interface file.
// (`and`/`or` between two predicates are extensions in the same package: import st.orm.template.* brings them in.
// Without it, `and` fails with an argument type mismatch rather than an unresolved reference.)

interface UserRepository : EntityRepository<User, Int> {
    fun findByEmail(email: String): User? = find(User_.email eq email)
    fun findByCity(city: City): List<User> = findAll(User_.city eq city)
    fun findExampleUsersInCity(city: City): List<User> =
        findAll((User_.city eq city) and (User_.email like "%@example.com"))
}
```

Key rules:
1. **ALL query methods have EXPLICIT BODIES.** Storm does NOT derive queries from method names.
2. Inherited CRUD: insert, update, remove, removeById, removeByRef, removeAll, findById, findBy(Key), count, existsById, page, scroll, windows.
3. Descriptive variable names: `val users = orm.entity(User::class)`, not `val repo`.
4. **QueryBuilder is IMMUTABLE.** Always chain or capture the return value, or use the `select { }` DSL, which handles this automatically.
5. **Stream with `select().resultFlow`**, a `Flow` with automatic resource cleanup. A collector that queries or writes per row uses `windows(size)` instead (see Flows and the Connection).
6. DELETE/UPDATE without WHERE throws. Use `unsafe()` for intentional bulk ops.
7. Pagination: `page(0, 20)` for offset-based. `scroll(Scrollable.of(User_.id, 20))` for keyset on large tables (see Pagination and Scrolling).
8. **Prefer entity/metamodel-based methods over templates.** For joins, use `innerJoin<Entity, OnEntity>()` in the block DSL, or `.innerJoin<Entity>().on<OnEntity>()` in the chained API. Fall back to template lambdas only when QueryBuilder cannot express the query.
   - **Template joins are a code smell.** A template ON clause (`.innerJoin<T>().on { "..." }`) or a full `orm.query { }` for a join that follows a database FK constraint means the entity is missing an `@FK` annotation. Fix the entity first: add the `@FK` (/storm-entity-kotlin), and the join becomes `.innerJoin<Entity>().on<OnEntity>()`, pure code with no templates. Where the database has no FK constraint, state the condition as a predicate: `.on(Transfer_.to.id eq Owner_.id)`. A template is for a condition no predicate can express.
   - **Projections join like entities.** `.on<ProjectionType>()` resolves the foreign key by matching the referenced entity's table against the projection's table. When multiple foreign keys reference that table, the join is ambiguous: Storm fails with an error naming the candidate fields. State the key as a predicate: `.innerJoin<Transfer>().on(Transfer_.to.id eq Owner_.id)`.
9. **Use `Ref`, never a raw id, to refer to a row.** Map keys, set members, identity lookups, and every reference passed between services as a parameter or return value are `Ref<Entity>`: `.ref()`, or `refById<T>(id)` where an id enters the program. A `Ref` is type-safe where an id is not, and its `equals`/`hashCode` are on the type and primary key. When a projection already returns `Ref<T>`, use it directly without calling `.ref()` again.
10. **Prefer typed parameters over raw IDs, full entities by default.**
   - Take the full entity for FK parameters when callers naturally hold one (the common case): predicates like `eq` and `inList` accept entities directly, so call sites need no `.ref()` conversion.
   - Take `Ref<Entity>` for identity-only flows, where callers hold refs (e.g. from `Ref<T>` fields) or only an id, converted at the system boundary with `refById<T>(id)` (import `st.orm.template.refById`).
   - Never accept raw IDs like `String` or `Int`: they are untyped and lose the entity association.
11. **Typed ID from `Ref`:** use `ref.entityId()` (import `st.orm.template.entityId`) to extract a type-safe ID. Avoid `ref.id()`: it returns `Any` and requires an unsafe cast.

## API Design: Prefer the Simplest Approach

Four levels, from simplest to most powerful. Always prefer the simplest that works:

| Level | Approach | Best for |
|-------|----------|----------|
| 1 | Convenience methods (`find`, `findAll`, `removeAll`, `count`, `exists`) | Simple lookups and operations |
| 2 | Builder with predicate (`select(predicate)`, `delete(predicate)`) | Filtered queries needing ordering, pagination, or joins |
| 3 | Block DSL (`select { }`, `update { }`, `delete { }`) | Complex queries with multiple joins and conditions |
| 4 | SQL Templates (/storm-sql-kotlin) | CTEs, window functions, database-specific features |

**Level 1: convenience methods** execute immediately and return results directly:
- **Read:** `findById()`, `findByRef()`, `findAll()`, `findAllRef()`, `findAll(predicate)`, `findAllById()`, `findAllByRef()`, `findBy(key, value)`, `findAllBy(field, value)`, `findRefBy(...)`, `findAllRefBy(...)`
- **Read (throw):** `getById()`, `getByRef()`, `getBy(key, value)`
- **Exists/Count:** `count()`, `count(predicate)`, `exists()`, `exists(predicate)`, `existsById()`, `existsByRef()`, `existsBy(field, value)`, `countBy(field, value)`. Prefer the `exists` forms over a count for a yes/no question: `exists` stops at the first matching row, a count visits every match, so `exists` is faster and never slower. Never write `count(...) > 0` or `resultCount > 0`.
- **Write:** `insert()`, `insertAndFetch()`, `update()`, `updateAndFetch()`, `upsert()`, `upsertAndFetch()`
- **Remove:** `remove(entity)`, `removeById(id)`, `removeByRef(ref)`, `removeAll()`, `removeAll(predicate)`, `removeAllBy(field, value)`, `remove(Iterable)`, `removeById(Iterable)`, `removeByRef(Iterable)`, `remove(Flow)`, `removeById(Flow)`, `removeByRef(Flow)`
- **Pagination:** `page()`, `pageRef()`, `scroll()`, `windows()`

**Level 2: builder with predicate** returns `QueryBuilder` for chaining ordering, pagination, or joins:
```kotlin
users.select(User_.city eq city)
    .orderBy(User_.name)
    .resultList

users.delete(User_.postalCode.isNull())
    .executeUpdate()
```

`select()` chained with `.where()` is equivalent, a style preference:
```kotlin
users.select()
    .where(User_.city eq city)
    .orderBy(User_.name)
    .resultList
```

**Level 3: block DSL** for complex queries with multiple joins and conditions:
```kotlin
users.select {
    where(User_.email like "%@example.com")
    orderBy(User_.name)
}.resultList

users.delete {
    where(User_.score less 10)
}.executeUpdate()
```

Terminal operations: `.resultList`, `.singleResult`, `.optionalResult`, `.resultFlow`, `.resultStream`, `.windows(size)`, `.resultCount`, `.exists()`, `.page()`, `.scroll()`, `.executeUpdate()`

**`find` returns nullable, `get` throws.** No result gives `null` from `find` and a `NoResultException` from `get`, which surfaces as `EmptyResultDataAccessException` under the Spring Boot starters.

**A write expects one row per entity.** An `insert`, `update` or `remove` that affects another count throws `UnexpectedRowCountException` with both counts; a `@Version` update that affects none throws `OptimisticLockException`. Under the Spring Boot starters these surface as `IncorrectUpdateSemanticsDataAccessException` and `OptimisticLockingFailureException`, and every other statement failure as a `DataAccessException`.

**`remove` is strict, `removeById` and `removeByRef` are idempotent.** `remove(entity)` and `remove(entities)` throw `UnexpectedRowCountException` when a row is gone: holding the entity implies it exists. `removeById` and `removeByRef`, single or bulk, skip a key without a row, so use them for a removal that may race with a concurrent delete or run more than once. Each batch of keys is one `DELETE` with an `IN` list.

**`remove` acts on what you hold, `delete` builds a query.** `remove` operates on entities or ids you already have and executes immediately. `delete` builds a query that deletes rows by criteria and returns `QueryBuilder`:
```kotlin
// remove: you have the entity/id, execute immediately
users.remove(user)
users.removeById(42)
users.removeAll()

// remove: with predicate (convenience, executes immediately)
val removed: Int = users.removeAll(User_.postalCode.isNull())

// delete: build a query with filtering (returns QueryBuilder)
users.delete(User_.postalCode.isNull()).executeUpdate()
users.delete { where(User_.score less 10) }.executeUpdate()
```

> ⚠️ There is **no** `delete(entity)` or `delete(id)` overload (unlike JPA / Spring Data `CrudRepository`). Every `delete(...)` returns a `QueryBuilder`, so a bare `users.delete(entity)` treats the entity as a predicate argument and does **not** compile as an immediate delete. To delete an entity or id you already hold, use `remove(entity)` / `removeById(id)` / `removeByRef(ref)`.

**The same split holds for updates.** `update(entity)` writes an entity you hold. The `update()` builder sets columns on the rows its conditions select, in one statement, without reading them. `set` names each column through the metamodel, so the table's own entity serves the write:
```kotlin
// update(entity): you read the entity in this transaction, write it back
users.update(user.copy(name = "Alice Johnson"))

// update builder: set columns on rows you did not read
pets.update {
    set(Pet_.owner, newOwner)
    where(Pet_.owner eq previousOwner)
}.executeUpdate()

visits.update()
    .set(Visit_.description, "Rescheduled")
    .where(Visit_.visitDate eq closedDay)
    .executeUpdate()

// a value computed from the row
owners.update {
    set(Owner_.lastName) { "UPPER(${Owner_.lastName})" }
    where(Owner_.address.city eq city)
}.executeUpdate()
```

- **`set` takes** a value typed by the field, `null` for a nullable field, the entity or a `Ref` for a foreign key, a record for an inline record (each of its columns), or a template lambda computing one column.
- **`set` refuses**, naming the field: the primary key, `@Persist(updatable = false)` fields, the `@Version` field, a path into a related table (`Owner_.address.city.name`), and a field set twice.
- **The builder** requires a WHERE clause (or a semi-join/anti-join) unless `unsafe()` is called. It increments the `@Version` column, fires **no** entity callbacks (there is no entity), and evicts the entities of its type from the transaction's entity cache.
- **Conditions** through a path, an explicit join, `semiJoin` or `antiJoin` work on every database.
- **Both builders refuse a Joined Table entity** (sealed type or subtype), whose rows span two tables.
- **A subtype of a Single-Table hierarchy is an entity of its own**, with its own repository: every statement on it carries the discriminator, so a select, `findById`, `count`, `update()`, `delete()` and `removeAll` see its rows only, and an insert writes the discriminator. A SQL template on it needs a `where` element to carry the discriminator; one with its condition written out as text is refused. Write an `OR` inside that element: text next to it is not limited to the subtype, so a `DELETE` with `OR` after the element can remove rows of other subtypes.

**Never create a second, partial entity for a table that already has one** just to write a few of its columns. Rows the transaction did not read take the `update()` builder. An entity it did read takes `update(entity)`, which writes only the changed columns.

**Compute a change from a column's current value in `set`.** A counter, a stock level or a balance is an `update()` with the computation in `set`, never a read, a change in application code and `update(entity)`:

```kotlin
products.update {
    set(Product_.stock) { "${Product_.stock} - 1" }
    where(Product_.id eq productId)
}.executeUpdate()
```

One statement that reads nothing first cannot lose a concurrent writer's change and never needs a retry. A read-and-write-back loses one of two concurrent changes, and `@Version` would only turn the loss into an exception to retry. `@Version` is for the other shape of lost update, a record edited across two requests (/storm-entity-kotlin).

## Order, Rank and Group in the Query

**A repository method returns rows in the order and the shape its caller needs, and the statement does that work.** A `sortedBy` after the read, a comparator ranking the list, or a `groupBy`/`groupingBy`/`associateBy` that counts or collects rows is work the query should have done: the database orders with its indexes and returns only what `limit`, `page` or `scroll` asks for, while a sort in code reads every row first, and a `take` before it returns the wrong rows.

```kotlin
// ❌ sorted in code: every user of the city is read, then the JVM sorts and cuts
val firstPage = users.findAllBy(User_.city, city)
    .sortedBy { it.name }
    .take(20)

// ✅ ordered by the database, through its index, 20 rows read
val firstPage = users.select(User_.city eq city)
    .orderBy(User_.name)
    .limit(20)
    .resultList

// ❌ ranked in code: the users of one city first, then by name
val ranked = cityUsers.sortedWith(compareBy<User> { it.city != city }.thenBy { it.name })

// ✅ orderFirst puts the rows matching a condition first; the keys after it order each part
val ranked = users.select(User_.email like "%@example.com")
    .orderFirst(User_.city eq city)
    .orderBy(User_.name)
    .resultList

// ❌ grouped in code: every user is read to count per city
val perCity = users.findAll().groupingBy { it.city }.eachCount()

// ✅ grouped by the database: one row per city
data class UsersPerCity(val city: Ref<City>, val userCount: Long)

val perCity = users.select(UsersPerCity::class) { "${User_.city}, COUNT(*)" }
    .groupBy(User_.city)
    .resultList
```

- `orderBy`, `orderByDescending` and `orderFirst` each append a sort key, so they apply in the order they are called. `orderFirst` takes any predicate `where` takes; keyset `scroll` follows it (see /storm-query-kotlin under **Search**).
- A parent with its children, an owner with their pets, is a projection of the parent, `OwnerView`, with `@ProjectionOf` and a `List` (/storm-projection-kotlin) that every such read reuses. It is not JSON aggregation, and not a read of the parents and a `groupBy` over a read of the children.
- A count or another aggregate per group is `groupBy` with a plain result data class (/storm-query-kotlin under **Aggregation**).
- Leave it in code only for a good reason, and state it in a comment: an order or grouping no column, `SqlFunction` or template can express, a result already in memory for another reason, or a shape one statement cannot give without a worse plan.

## CRUD Operations

```kotlin
// Insert (infix, returns inserted entity with generated ID)
val user = orm insert User(email = "alice@example.com", name = "Alice", city = city)

// Insert with fetch (returns entity with generated PK and DB defaults)
val user: User = users.insertAndFetch(User(email = "alice@example.com", name = "Alice", city = city))
val id: Int = users.insertAndFetchId(User(email = "alice@example.com", name = "Alice", city = city))

// Read
val found: User? = users.findById(user.id)                   // nullable
val fetched: User = users.getById(user.id)                    // throws NoResultException
val found: User? = users.findByRef(userRef)                   // by Ref
val fetched: User = users.getByRef(userRef)                   // throws if not found

// Update (infix; entities are immutable, use copy())
orm update user.copy(name = "Alice Johnson")
val updated: User = users.updateAndFetch(user.copy(name = "Alice Johnson"))

// Upsert (insert or update), resolved on the primary key on every dialect; MySQL/MariaDB also on any unique key.
// Generated key: id 0 inserts, a set id updates. A row identified by another unique column needs a SQL template.
orm upsert User(id = 1, email = "alice@example.com", name = "Alice", city = city)
val upserted: User = users.upsertAndFetch(User(id = 1, email = "alice@example.com", name = "Alice", city = city))

// Remove
orm remove user
users.removeById(userId)
users.removeByRef(userRef)
users.removeById(listOf(1, 2, 3))    // bulk, an id without a row is skipped
```

## Integrity Violations and Validation

A write the database refuses for a constraint throws `IntegrityViolationException`. Match on the metamodel field and the violation's record type, never on a SQL state or a constraint name:

```kotlin
try {
    users.insert(user)
} catch (e: IntegrityViolationException) {
    if (e.violations(User_.email).any { it is IntegrityViolation.Unique }) {
        // The email is taken.
    }
    throw e
}
```

`IntegrityViolation` is sealed: `Unique`, `ForeignKey`, `Referenced` (a remove of a row other rows reference), `NotNull`, `Check`, `Length`, `NumericRange`; a `when` over them is exhaustive. The fields are set only where the database names the column or the constraint. A database reports one violation per write.

At a web endpoint a violation answers 400 for a value that breaks its own rule, 409 for a conflict with other rows and 500 for a null the database refused. Spring MVC applies this without code; a handler reads the fields from the `IntegrityViolationException` cause of `DataIntegrityViolationException`. Ktor: `install(StatusPages) { stormIntegrityViolations() }` answers with the status and a JSON body of the field errors.

Rules that depend on other rows (unique keys, a foreign key's target) are the database's: never run an exists-query before an insert; let the write fail and catch the violation. Column limits come from the schema, never from an annotation: `validate` checks an entity against them without writing it and returns every violation, with `maxLength()` or `precision()` and `scale()` on each. The schema must be loaded at startup (`schema-mode` other than `none`, or `loadSchema()`), or `validate` throws and a constraint resolves to no field.

```kotlin
val violations: List<IntegrityViolation> = users.validate(user)  // empty: every value fits
users.validateOrThrow(user)                                        // IntegrityViolationException with every violation
```

## ORMTemplate Convenience Functions

`ORMTemplate` (via `RepositoryLookup`) provides reified extension functions for quick access without creating a repository first:

```kotlin
// Read shortcuts (reified: type inferred from predicate)
val alice: User? = orm.find(User_.name eq "Alice")
val all: List<User> = orm.findAll(User_.city eq city)
val all: List<User> = orm.findAll<User>()

// Select with predicate (returns QueryBuilder for chaining)
val users: List<User> = orm.select(User_.city eq city).resultList

// Field-based lookups
val user: User? = orm.findBy(User_.email, "alice@example.com")
val user: User = orm.getBy(User_.email, "alice@example.com")
val cityUsers: List<User> = orm.findAllBy(User_.city, city)

// Streaming (use select() builder + resultFlow terminal)
val allFlow: Flow<User> = orm.select<User>().resultFlow
val cityFlow: Flow<User> = orm.select(User_.city eq city).resultFlow

// Ref variants
val refs: List<Ref<User>> = orm.findAllRef<User>()

// Remove by field
orm.removeAllBy(User_.city, city)
```

## Ref-Based Operations

```kotlin
// Create a Ref directly from an entity (no repository needed)
val ref: Ref<User> = user.ref()            // import st.orm.template.ref

// Create a Ref from a type and ID (no entity instance needed)
val ref: Ref<City> = refById<City>(cityId)     // import st.orm.template.refById

// Or via repository
val ref: Ref<User> = users.ref(user)
val ref: Ref<User> = users.ref(userId)     // from ID only

// Unload an entity to a lightweight Ref (discards entity data, keeps PK)
val ref: Ref<User> = users.unload(user)

// Lookup by Ref
val found: User? = users.findByRef(ref)
val fetched: User = users.getByRef(ref)
users.removeByRef(ref)
orm removeByRef ref   // infix

// Batch Ref operations
users.removeByRef(listOf(ref1, ref2, ref3))
val entities: List<User> = users.findAllByRef(listOf(ref1, ref2))
```

**Document what a query resolves.** When a repository query names references with `fetch(...)`, its doc names the references it resolves and says `getOrThrow()` returns them without querying. Callers cannot see the plan from the signature. Without the note they fall back to `fetch()`, which quietly reverts the query to one statement per row.

```kotlin
/** Users in a country. The city is resolved, so `getOrThrow()` returns it without querying. */
fun findByCountry(country: Country) =
    select().fetch(User_.city).where(User_.city.country eq country).resultList
```

At a call site, note it only where the repeated read is not obvious from the code, trailing the query:

```kotlin
val users = userRepository.findByCountry(country)   // city resolved
users.forEach { render(it.city.getOrThrow()) }
```

**The convenience reads resolve nothing.** `findById`, `findAllById`, `getById`, `findAll`, and the predicate and `Ref` lookups carry no fetch plan. Every `Ref` on the rows they return comes back unloaded, and `getOrThrow()` on one of them throws. A read whose caller reads a reference needs a query that names it.

## Predicate-Based Queries

Use predicates for quick lookups without building a full QueryBuilder chain:

```kotlin
// Single result (nullable)
val alice: User? = users.find(User_.email eq "alice@example.com")

// Single result (throws NoResultException if not found)
val alice: User = users.get(User_.email eq "alice@example.com")

// List of results
val exampleUsers: List<User> = users.findAll(User_.email like "%@example.com")

// Compare by entity: use the FK field directly, don't extract the ID
val cityUsers: List<User> = users.findAll(User_.city eq city)

// Repository methods take typed parameters, the full entity by default:
// ✅ fun findByCity(city: City): List<User> = findAll(User_.city eq city)
// ✅ fun findByCity(city: Ref<City>): List<User> = findAll(User_.city eq city)  // for identity-only flows
// ❌ fun findByCity(cityId: Int): List<User> = ...  // untyped, loses entity association

// For the Ref variant, callers holding only an id convert at the boundary:
// val users = userRepository.findByCity(refById<City>(cityId))

// Ref variants (return Ref<User> instead of User: lightweight, only loads PK)
val ref: Ref<User>? = users.findRef(User_.email eq "alice@example.com")
val refs: List<Ref<User>> = users.findAllRef(User_.email like "%@example.com")

// Count by predicate
val exampleCount: Long = users.count(User_.email like "%@example.com")

// Exists by predicate
val hasExampleUsers: Boolean = users.exists(User_.email like "%@example.com")

// Remove by predicate
val removed: Int = users.removeAll(User_.postalCode.isNull())
```

**Pass predicates in parentheses, never braces.** These methods accept a `PredicateBuilder` built with infix operators; braces are reserved for the block DSL (see Block-Based Query DSL).

## Field-Based Lookups

Query by a specific metamodel field without writing a full predicate:

```kotlin
// Find by field value
val user: User? = users.findBy(User_.email, "alice@example.com")
val user: User = users.getBy(User_.email, "alice@example.com")   // throws if not found

// Find all by field value
val cityUsers: List<User> = users.findAllBy(User_.city, city)

// Count / Exists by field
val count: Long = users.countBy(User_.city, city)
val exists: Boolean = users.existsBy(User_.email, "alice@example.com")

// Remove by field
val deleted: Int = users.removeAllBy(User_.city, city)
```

All field-based methods also accept `Ref<V>` as the value parameter for FK lookups.

## Batch Operations

```kotlin
// Batch insert/update/remove with iterables
orm insert listOf(user1, user2, user3)
orm update listOf(user1, user2)
orm remove listOf(user1, user2)

// With fetch (returns inserted/updated entities with generated values)
val inserted: List<User> = users.insertAndFetch(listOf(user1, user2))
val updated: List<User> = users.updateAndFetch(listOf(user1, user2))
val ids: List<Int> = users.insertAndFetchIds(listOf(user1, user2))

// Upsert (insert or update)
users.upsert(listOf(user1, user2))
val upserted: List<User> = users.upsertAndFetch(listOf(user1, user2))
```

## Dirty Checking and Update Suppression

**Inside a transaction, Storm drops updates that change nothing.** Storm observes entity state as it reads and compares against it when `update()` is called. The observed state lives in the transaction context, never on the entity, and is discarded at commit. For an entity read in the same transaction:

- **Nothing changed: no UPDATE.** `users.update(user)` with an unmodified instance executes no statement, so read-modify-write code can pass entities back unconditionally. `orm update user` returns the row as it is stored, so it reads the row back. That is a SELECT, unless nothing changed and the transaction runs at `REPEATABLE_READ` or higher.
- **Anything changed: an UPDATE of the changed columns** (default `FIELD` mode). Two transactions that change different columns of a row both keep their change.

**Treat this as an optimization, not a guarantee.** It applies inside a transaction, to entities read in that same transaction, through entity-repository updates. Outside a transaction, for an entity constructed rather than read, or once the observed state is gone, Storm writes the full row. To write only what a request changed, read the entity in the transaction and copy the new values into it. Joined-inheritance entities (`@Polymorphic(JOINED)` hierarchies) are checked per table: an unchanged entity writes nothing and a change in the base or the extension table writes that table only.

**Delete-and-reinsert and dirty checking are mutually exclusive.** Inserts are never dirty-checked, and freshly constructed rows carry no observed state, so clearing rows and re-inserting the desired set writes every row every time.

**To make a table match a desired state, update the instances that were read.** Update the full set and let Storm suppress the unchanged rows. Reserve `insert`/`remove` (or a write set) for actual additions and removals. Batch updates apply this per entity: clean entities are dropped from the batch and only dirty ones are written.

**The update mode decides what a dirty entity writes.** Set it with `@DynamicUpdate` on the entity (/storm-entity-kotlin) or `storm.update.default_mode` globally:

- `FIELD` (default): only the changed columns are written (plus the `@Version` column when present); no change writes nothing. In a batch, rows that change the same columns share a statement. At most `storm.update.max_shapes` combinations of columns (default 5) get a statement of their own; the most common ones keep theirs, and the other rows are written in full by one more statement. The rows are written per statement, so sorting the list does not prevent a deadlock between two batches: use `retries` on the transaction.
- `ENTITY`: any change writes the full row; no change writes nothing. A batch always takes one statement. Use it for columns that belong together on an entity without a `@Version`, or for large batches in which the rows change many different columns.
- `OFF`: no comparison; always write all columns. Predictable unconditional writes for batch/ETL paths.

**The dirty check decides how a field compares.** Set it with `@DynamicUpdate(dirtyCheck = ...)` per entity or `storm.update.dirty_check` globally:

- `INSTANCE` (default): a field is dirty when its reference changed. `copy()` reuses the references of untouched fields, so unchanged fields compare clean at pointer cost.
- `VALUE`: compares with `equals()`. It differs only when code rebuilds equal values in new instances, e.g. mapping the same data back from a form or DTO.

**Foreign keys compare by id, not by content.** The dirty check follows the column.

- Under `VALUE`, an `@FK` field compares only the referenced entity's primary key (the generated metamodel emits `a.city.id == b.city.id`). A referenced `City` whose own fields changed does not make the referencing `User` dirty, because the `city_id` column is unchanged, and updating the `User` would not write the `City`'s fields anyway. To persist changes inside a referenced entity, update that entity.
- Under `INSTANCE`, substituting a different instance with the same id marks the FK column dirty and costs a redundant write of the same value.
- `Ref<T>` fields compare by the id the ref carries.

**Dirty checking decides what to write; it does not detect concurrent writers.** Writing only the changed columns narrows what a stale write overwrites but does not prevent it: the last change of a column wins, and columns that belong together can end up with one value of each writer. Lost-update protection is `@Version` (optimistic locking) for a record edited across two requests, and a computation in the database (the `update()` builder, above) for a change made from a column's current value. No setting in this section changes either.

**Bulk mutations bypass dirty checking**, and Storm invalidates observed state so later comparisons stay truthful:

- A mutation with a known entity type (`update()` and `delete()` builders, template mutations naming the type) clears the observed state of that type.
- A raw SQL mutation clears all observed state in the transaction.
- Updates after such a mutation fall back to full-row writes.

**Re-read the rows an `update()` builder touched before writing them as entities.** An entity read before the builder ran still holds its old values, so its full-row write puts them back over the columns the builder set. A versioned one fails its optimistic lock check instead, since the builder incremented the version.

## Entity Lifecycle Callbacks

**Use `EntityCallback<E>` to hook the write path**, so an audit field or a check lives in one place instead of in every service method. The type parameter selects the entity type, and `EntityCallback<Entity<*>>` fires for every type.

- `beforeInsert` / `beforeUpdate` / `beforeUpsert` return the entity to persist (`copy()` it).
- `afterInsert` / `afterUpdate` / `afterUpsert` / `afterRemove` observe what the calling method reports.
- `beforeRemove` and `afterRemove` fire only where the operation carries an entity: `remove(entity)` and its batch forms, never `removeById`, `removeAll` or a `delete()` builder.
- `beforeUpdate` / `afterUpdate` never fire for the `update()` builder, which carries no entity: an audit column it should stamp is `set` in the builder.

```kotlin
class PostAuditCallback : EntityCallback<Post> {
    override fun beforeInsert(entity: Post): Post = entity.copy(createdAt = Instant.now())
}
```

**Prefer declaring the callback on the entity** with `@EntityCallbacks`. Storm creates it through its no-argument constructor and applies it wherever the entity is written, in Spring Boot, Ktor and standalone alike, with nothing registered anywhere. Generate this form for audit fields, normalization and checks:

```kotlin
@EntityCallbacks(PostAuditCallback::class)
data class Post(@PK val id: Int = 0, val title: String, val createdAt: Instant) : Entity<Int>
```

Declared callbacks fire before registered ones, in the order listed. A callback whose type parameter does not cover the annotated entity, or that Storm cannot create, fails when the repository is created.

**Register an instance instead** when the callback takes collaborators, spans entity types (`EntityCallback<Entity<*>>`), or must apply to some templates and not others. Registering an instance of a declared type replaces the declared one, so it never fires twice:

- **Spring Boot:** declare it as a bean (`@Component` or `@Bean`). The starter wires every `EntityCallback` bean into the auto-configured `ORMTemplate`, and constructor injection is available here.
- **Ktor:** `install(Storm) { entityCallback(PostAuditCallback()) }`. Declared inside a `database("name") { }` block, it applies to that database in addition to the plugin-level callbacks.
- **Standalone:** `dataSource.orm.withEntityCallback(PostAuditCallback())`. The template is immutable, so create repositories from the returned one.

**Callbacks run inline** on the writing thread and its connection, inside whatever transaction the caller opened, and never fire recursively. A callback that performs database work of its own reaches the template through `ORMTemplate.current()`, never a captured or injected one.

**Register an irreversible effect as a commit callback.** An "after" callback runs before the commit, so an effect that cannot be taken back (publishing an event, invalidating a cache) goes in a commit callback. A callback is not a suspend context, so it joins with `transactionBlocking { }`:

```kotlin
class PostPublishingCallback(private val events: Events) : EntityCallback<Post> {
    override fun afterInsert(entities: List<Post>) {
        transactionBlocking {
            onCommit { entities.forEach { events.publish(PostPublished(it)) } }
        }
    }
}
```

**Override the `List<E>` form of an "after" callback** whenever the callback writes or registers work. Storm delivers every write through it (a single write as a list of one), so a batch costs a fixed number of statements and one commit callback rather than one per row.

## Write Sets (Mixed-Type Graphs)

**Use a write set to apply one write operation to entities of multiple types.** Storm orders the writes by foreign-key dependencies, batches per type per dependency level, and propagates generated keys.

- For insert and upsert, unsaved entities held in the passed entities' foreign-key fields are discovered and inserted automatically (insert discovery).
- Children link to a new parent by holding the same instance; two equal but distinct unsaved instances describe two rows.
- An entity is unsaved when its primary key is the default value on an auto-generated key.

```kotlin
val owner = Owner(firstName = "Alice", lastName = "Bond", address = address)   // unsaved
val wolfie = Pet(name = "Wolfie", birthDate = date, type = dog, owner = owner) // same owner instance
val rex = Pet(name = "Rex", birthDate = date, type = dog, owner = owner)
val visit = Visit(visitDate = today, description = "Check-up", pet = wolfie)

orm.writeSet().insert(listOf(wolfie, rex, visit))   // owner discovered and inserted first

// Typed single-root variant: whole graph in, keyed root out
val fetched: Visit = orm.writeSet().insertAndFetch(visit)

// Keys only, in input order, no re-read: the middle tier between insert and insertAndFetch
val ids: List<Long> = orm.writeSet().insertAndFetchIds(visits)
val two: List<Long> = orm.writeSet().insertAndFetchIds(wolfie, visit)   // vararg extension; one shared id type

// Scoped block; each verb executes immediately
transaction {
    orm.writeSet {
        insert(newPets)
        update(changedOwners)      // update/remove write only the entities passed, no discovery
        remove(staleVisits)        // children are removed before parents
    }
}
```

Wrap write sets in a transaction when atomicity across the calls is required. Repositories offer `users.writeSet()` too; it delegates to the template and is not scoped to the repository's type.

## Flow-Based Streaming

**Use Kotlin `Flow` for memory-efficient processing of large datasets:**

```kotlin
// Stream all entities lazily (builder method + terminal)
val allUsers: Flow<User> = users.select().resultFlow

// Stream with filter (builder method + terminal)
val exampleUsers: Flow<User> = users.select(User_.email like "%@example.com").resultFlow

// A flow with rows still to emit is one open statement: its connection is consume-only, so inside transaction { }
// a query, Ref.fetch() or write from the collector throws. Loops that need the database use windows:
// keyset windows over the primary key, one closed statement per window, connection free in between.
users.select(User_.city eq city).windows(1000).collect { window ->
    users.update(window.content().map { it.copy(email = it.email.lowercase()) })   // one batched statement per window
}
users.select(User_.city eq city).windows(1000).rows().collect { user ->            // or row by row, connection free at each
    audit.insert(AuditEntry(user = user.ref(), checkedAt = now))
}

// Count via Flow
val count: Long = users.countById(idFlow)
val count: Long = users.countByRef(refFlow, chunkSize = 500)

// Batch insert/update/remove via Flow (suspending). Feed an in-memory flow; a resultFlow of the same
// transaction is refused as soon as a batch executes while that flow still has rows to emit.
users.insert(userFlow, batchSize = 100)
users.update(userFlow, batchSize = 100)
users.remove(userFlow, batchSize = 100)

// Remove by id or Ref via Flow; a key without a row is skipped
users.removeById(idFlow, batchSize = 100)
users.removeByRef(refFlow, batchSize = 100)

// Insert via Flow with fetch (returns Flow of results)
val insertedFlow: Flow<User> = users.insertAndFetch(userFlow)
val idFlow: Flow<Int> = users.insertAndFetchIds(userFlow, batchSize = 500)
```

Flow operations are lazy: entities are retrieved and processed as consumed. `batchSize`/`chunkSize` control how many items go to the database per batch; the default batch size applies when omitted.

## Flows and the Connection

**A `resultFlow` is cold.** Building it runs nothing; the query runs when the flow is collected, and each collection runs it again. Several flows may therefore be built up front and collected one after the other, and a flow that is never collected holds no connection.

**Never issue a statement from a `resultFlow` collector inside `transaction { }`.** Once collected, a `resultFlow` is one open statement. While it still has rows to emit, the connection it reads from is consume-only, on every database. Inside `transaction { }` every statement shares the transaction's connection, so these all throw `PersistenceException` from the collector:

```kotlin
transaction {
    users.select().resultFlow.collect { user ->
        orm update user.copy(email = user.email.lowercase())   // ❌ write while the flow has rows left
        user.city.fetch()                        // ❌ Ref.fetch() is a statement too
        cities.count()                           // ❌ any query
    }
    users.update(users.select().resultFlow)      // ❌ batched write fed by a flow of the same transaction
}
```

**Never feed a `resultFlow` of the current transaction into a batch write.** The last line above is the trap that passes small tests. The flow completes and closes when its last row is emitted, so a batch that executes after the flow has been read to its end is allowed, and a batch that executes while rows remain is refused. The outcome depends on batch size versus row count. This applies to `insert`, `update`, `upsert`, `remove`, `removeById`, `removeByRef`, `insertAndFetch` and `countById`. Feed them an in-memory flow, or iterate in windows.

**Use `windows(size)` for a loop that needs the database.** Each window is fetched by one statement that has closed before the window is emitted, so the collector may query, fetch refs and write. One batched write per window costs one statement rather than one per row:

```kotlin
// One transaction for the whole walk:
transaction {
    users.select(User_.city eq city).windows(1000).collect { window ->
        users.update(window.content().map { it.copy(email = it.email.lowercase()) })
    }
}

// Or a transaction per window, so progress is durable and locks are short-lived:
users.windows(1000).collect { window ->
    transaction { users.update(window.content().map { it.copy(email = it.email.lowercase()) }) }
}

// Resume after a restart from a stored cursor:
users.windows(Scrollable.of(User_.id, 1000).from(storedCursor)).collect { window ->
    process(window.content())
    store(window.nextCursor())
}
```

Rules for `windows`:
- The key is the primary key (or the `Scrollable`'s key), which must be unique and non-null. A compound key works when its components are columns or a `Ref`.
- No `orderBy()` on the query.
- Every result type works: the entity, a projection, also with lists, `selectRef()` or a result class. The key is read from the row.
- Each window is its own statement and sees the committed state at that moment.

**`windows(size).rows()` reads the windows as one `Flow<R>`**, for a loop that handles one row at a time. Each row comes from a window whose statement has already closed, so the connection is free at every row, memory stays bounded by the window size, and the rows arrive in key order. It is the one-token switch for a `resultFlow` loop the guard refuses. Where the loop writes, the per-window form above batches better:

```kotlin
transaction {
    users.select(User_.city eq city).windows(1000).rows().collect { user ->
        audit.insert(AuditEntry(user = user.ref(), checkedAt = now))   // a statement per row, allowed
    }
}
```

**What stays fine with `resultFlow`:** consuming it (`collect`, `toList()`, `count()`, `map`, `filter`), stopping early (`first()`, `take(n)` cancel the flow and close the statement), and, once it has completed, any statement. Load a `Ref` the loop needs by naming it in the fetch plan (`select().fetch(...)`) instead of calling `fetch()` per row. Outside `transaction { }` a collected flow holds a pooled connection of its own for as long as it is collected.

## Count, Exists, Remove

```kotlin
val count: Long = users.count()
val exists: Boolean = users.existsById(userId)
val existsByRef: Boolean = users.existsByRef(userRef)
users.removeById(userId)
users.removeByRef(userRef)
users.removeAll()   // removes all entities
```

## Pagination and Scrolling

Pick the read by what the caller needs to know:

| Read | Method | Result | Count query | Needs |
|---|---|---|---|---|
| Page | `page(pageable)` | `Page<R>` | yes | an ordering |
| Slice | `slice(pageable)` | `Slice<R>` | no | an ordering; a page without the count query, the only read for a query without a unique key |
| Scroll | `scroll(scrollable)` | `Window<R>` | no | a unique key; constant cost at any depth |
| Windows | `windows(size)` | `Flow<Window<R>>` | no | a primary key; one closed statement per window, so the loop may write |

```kotlin
// Offset-based pagination (executes count + select)
// Page numbers are 0-based: page 0 is the first page.
// When accepting 1-based page numbers from a URL (e.g., ?page=1), pass page - 1.
val page: Page<User> = users.page(0, 20)
val page: Page<User> = users.page(Pageable.ofSize(20).sortBy(User_.name))
val nextPage = users.page(page.next())

// Page API: Page is a Java record; ALL accessors are methods, call with ()
// page.content()       : List<User> of results for this page
// page.totalPages()    : total number of pages
// page.totalCount()    : total number of elements across all pages
// page.pageNumber()    : current page number (0-based)
// page.pageSize()      : page size
// page.hasNext()       : whether a next page exists
// page.hasPrevious()   : whether a previous page exists
// page.next()          : Pageable for the next page

// Slice: page without the count query; same Pageable, hasNext from one extra row
val pageable = Pageable.ofSize(20).sortBy(User_.name)
val slice: Slice<User> = users.slice(pageable)
val more = users.slice(pageable.next())               // the request navigates
val refSlice: Slice<Ref<User>> = users.sliceRef(0, 20)

// Keyset scrolling (better for large tables: no COUNT, cursor-based)
// Scrollable<T> takes a single type parameter (the entity type)
// ⚠️ Scrollable manages ORDER BY internally: do NOT add orderBy() when using scroll(Scrollable)
//    Rows a condition puts first go through orderFirst(), which scroll follows
// ⚠️ The key must be a non-nullable unique key (e.g. @PK or @UK). The components of a compound
//    (inline record) key are columns or a Ref, never an entity.
val window = users.scroll(Scrollable.of(User_.id, 20))

// Sort fields before the key, in any number, each in its own direction; descending() flips the key
// ⚠️ Sort fields must be non-nullable too: a NULL never compares, so such a row would fall out of
//    every window; Storm throws a PersistenceException rather than skip it silently.
val window = users.scroll(Scrollable.of(User_.id, 20).sortBy(User_.email))
val latest = users.scroll(Scrollable.of(Post_.id, 20).sortByDescending(Post_.createdAt).descending())

// Refs navigate too: the key is read from the row
val refs = users.scrollRef(Scrollable.of(User_.id, 20))

// First request vs subsequent: the ordering and the size are code, the position is
// the client's cursor. The cursor is opaque (the row's values and after/before, under
// a fingerprint of the ordering): clients echo it back unchanged. Server-side code
// never needs it: window.next()/previous() are ready-to-use Scrollable<T> requests.
val request = Scrollable.of(User_.id, 20).sortBy(User_.email)
val window = users.scroll(if (cursor != null) request.from(cursor) else request)

// Window<R> is a Slice: iterate it directly (for (user in window)), every window is in sort order.
// Window is a Java record; the accessors are methods, call with ()
// window.content(): List<User> of results
// window.hasNext() / window.hasPrevious(): rows exist after / before the window
// window.nextCursor() / window.previousCursor(): opaque cursors for REST APIs (see above)
// window.next() / window.previous(): typed Scrollable<T> for the adjacent window, same order
```

## Framework-Specific Repository Registration

### Spring Boot
**With `storm-kotlin-spring-boot-starter`, repository interfaces are discovered and registered as beans automatically:** no configuration, just inject them. Only with plain `storm-kotlin-spring` (no starter) do you switch scanning on with `@EnableStormRepositories(basePackages = [...])`, or define `RepositoryBeanFactoryPostProcessor(basePackages = ..., ormTemplateBeanName = ..., repositoryPrefix = ...)` beans when multiple repository sets bind to different templates.
```kotlin
@Service
class UserService(private val userRepository: UserRepository) {
    fun findUser(email: String) = userRepository.findByEmail(email)
}
```

### Ktor
**Repositories register at `install(Storm)` from the compile-time index.** Narrow the scan with `repositories("com.myapp")` in the plugin config, or disable it with `autoRegisterRepositories = false`. Access repositories in routes with a bare `repository<T>()`:
```kotlin
fun Application.module() {
    install(Storm)
    routing {
        get("/users/{email}") {
            val userRepository = repository<UserRepository>()
            call.respond(userRepository.findByEmail(call.parameters.getOrFail("email")))
        }
    }
}
```

**With a service layer, use Ktor's built-in dependency injection.** The plugin registers every repository under its own interface type, so services declare repositories as constructor parameters and are provided in the dependency container:
```kotlin
class UserService(private val userRepository: UserRepository) { ... }

fun Application.module() {
    install(Storm)
    dependencies {
        provide { UserService(resolve()) }
    }
    routing {
        val userService: UserService by dependencies
        get("/users/{email}") { call.respond(userService.find(call.parameters.getOrFail("email"))) }
    }
}
```
Koin users bridge the same repository registry with a few lines of application code; the Ktor integration docs include the recipe.

### Standalone
Create repositories directly from the `ORMTemplate`:
```kotlin
val userRepository = orm.repository<UserRepository>()
```

## Transactions

**Related writes go in one transaction.** A write to an entity whose foreign key references an entity the same unit of work just wrote, such as an owner and then its pet, runs inside `transaction { }` with that earlier write, so a failure rolls back what came before it. Outside a transaction each write commits on its own, and the owner stays without its pet.

The performance log reports the pattern as `writes-without-transaction` advice. Where the second write stands on its own by design (an audit record, an outbox row), `@AcceptAdvice("writes-without-transaction")` on that entity accepts it.

**Respect an existing stance first.** When the codebase has settled on a convention (declarative `@Transactional` throughout, no coroutines at all, or fully suspend), Storm code follows it rather than introduce a competing style. The preference below applies when the project has no clear stance (new code, greenfield modules).

**Prefer Storm's programmatic transactions over declarative `@Transactional`**, in every environment, including Spring Boot:

- The boundary is explicit code, so there are no AOP proxy pitfalls (self-invocation and non-public methods silently skip `@Transactional`).
- It is coroutine-native.
- The `Transaction` receiver exposes `setRollbackOnly()`, `onCommit { }`, and `onRollback { }` as typed API.

In Spring Boot, suspend mode requires disabling Storm's Spring transaction integration (see below); Storm then manages transactions directly on the DataSource. Declarative `@Transactional` remains fully supported for teams standardized on it. In that mode, use `transactionBlocking { }` instead of suspend mode.

**Use the top-level suspend function `transaction { }`** (import `st.orm.template.transaction`):

- It is NOT a method on `ORMTemplate`: never write `orm.transaction { }` or `call.orm.transaction { }`.
- The lambda receiver is a `Transaction`, which does NOT provide `entity(...)`. Use repositories or `orm` captured from the enclosing scope.
- Optional parameters: `propagation`, `isolation`, `timeoutSeconds`, `readOnly`, and `retries` (e.g. `transaction(isolation = REPEATABLE_READ, readOnly = true) { }` around a read of several statements that must see one snapshot, such as a projection with lists; `readOnly` alone gives no snapshot).

Two placement rules apply, and they are separate concerns:

- **Transactions open at the service level**, in the method that represents one business operation, never in controllers or route handlers, which handle HTTP and delegate. Controllers that only read directly from repositories do not open transactions. In minimal route-based apps without a service layer, the route handler doubles as the operation boundary.
- **`suspend` propagates toward the start of the call stack.** Services and any intermediate functions that open a `transaction { }` are `suspend`. Never use `runBlocking` merely to wrap a `transaction { }` deeper in the stack; the bridge to blocking code, if one is needed at all, belongs at the entry point.

**`runBlocking` belongs at entry points only.** When a non-suspend framework callback starts the call chain (a Spring MVC handler, an `ApplicationRunner`, a `@Scheduled` method, a message listener, a test), bridge with `runBlocking { }` at that entry point and keep everything below it suspend. Never bury `runBlocking` inside services or repositories.

- In coroutine-native servers (Ktor, WebFlux) the handler itself is suspend and no bridge is needed.
- For Spring MVC, prefer non-suspend handlers with `runBlocking` over suspend handlers. MVC is a blocking servlet stack: with virtual threads the blocking bridge is cheap, whereas suspend MVC handlers require `kotlinx-coroutines-reactor` and route responses through async dispatch machinery that buys nothing there.
- `transactionBlocking { }` exists for code that is genuinely outside any coroutine context.

**A transaction does one thing at a time.** Its single connection serves one caller, so never run statements of one transaction concurrently with `launch` or `async`: Storm refuses a statement issued while another coroutine still holds the connection (`Concurrent access on ...`). `withContext(Dispatchers.IO)` is fine, because it suspends the caller until it returns. Await each unit before starting the next, or give parallel work its own transactions.

**Rerun with `retries`, never by hand.** `transaction(retries = 2) { }` and `transactionBlocking(retries = 2) { }` rerun the block up to two more times on a transient failure: a deadlock, a serialization failure or an optimistic lock conflict (`TransientPersistenceException`, `OptimisticLockException` is a subtype), whether a statement or the commit reports it. Each attempt is its own transaction, with its own timeout and callbacks; `onCommit` fires for the committing attempt only. Only a block that starts its transaction takes a count: `REQUIRES_NEW`, or `REQUIRED`/`NESTED` with no transaction active. A joined block (including one inside a Spring-managed transaction) or one without a transaction throws `IllegalTransactionStateException`; put the count on the outer block. `retries` is not a transaction default and is never inherited. A lock wait timeout and a lost connection, including one lost during the commit, are not transient and are never rerun. Under the Spring Boot starters the failure surfaces as a `TransientDataAccessException`, and `retries` still reruns on it. Never write a rerun loop by hand.

**A block that may be rerun touches nothing outside the database except through `onCommit { }`.** A side effect that must not be lost goes into an outbox row written in the transaction: `onCommit` runs at most once, and a crash between the commit and the callback loses it. State the block mutates outside itself (a captured list or counter) and writes outside the database made from the block itself repeat once per attempt. Each failed attempt fires its own `onRollback`, so a counter there counts attempts.

### Spring Boot

**Exclude Storm's Spring transaction integration when using suspend `transaction { }`.** Spring's transaction context is thread-bound and coroutines are not, so Storm fails fast with "Suspend mode is not supported with Spring-managed transactions". Keep the integration (the default) when using `@Transactional` or `transactionBlocking { }` that must join Spring-managed transactions:

```yaml
spring:
  autoconfigure:
    exclude:
      - st.orm.spring.boot.StormTransactionAutoConfiguration
```

```kotlin
@Service
class UserService(private val userRepository: UserRepository) {
    suspend fun createUser(email: String, city: City): User = transaction {
        userRepository.insertAndFetch(User(email = email, city = city))
    }
}

@RestController
class UserController(private val userService: UserService) {
    // The MVC handler is the entry point: bridge with runBlocking here and
    // keep the call chain below it suspend.
    @PostMapping("/users")
    fun createUser(@RequestBody request: CreateUserRequest): User = runBlocking {
        userService.createUser(request.email, request.city)
    }
}
```

**With the integration excluded, `@Transactional` does not reach Storm.** Each statement in such a method takes a connection of its own and commits on its own; the advice log reports it as `unjoined-transaction`. Blocking code there opens its transaction with `transactionBlocking { }`. Declarative `@Transactional` on service methods works when the integration is kept, for teams that prefer it.

### Ktor

```kotlin
get("/users") {
    val userRepository = repository<UserRepository>()
    transaction {
        // All operations within the block share the same transaction.
        call.respond(userRepository.findAll())
    }
}
```

Transaction options are also available globally via `withTransactionOptions { }` (isolation via `TransactionIsolation`, propagation via `TransactionPropagation`).

## Block-Based Query DSL

**Prefer the chained API for linear queries.** A straight filter/order/limit pipeline reads best as a chain: `select(predicate).orderBy(...).limit(...).resultList`, or `select().where { template }...` when the condition needs a template. Use the `select { }` block only when you need its structure: conditional predicates or joins (`if`/`when` inside the block), or queries with many clauses where the scoped layout helps.

**`select { }` and `delete { }` are builder methods that return `QueryBuilder`**; they never execute immediately. Inside the block, scope methods like `where()`, `orderBy()` and `limit()` construct the query. Then call a terminal operation to execute:

```kotlin
interface UserRepository : EntityRepository<User, Int> {
    fun findExampleDomain(): List<User> = select { where(User_.email like "%@example.com") }.resultList

    fun findExampleUsersByCity(city: City): List<User> = select {
        where((User_.email like "%@example.com") and (User_.address.city eq city))
        orderBy(User_.name)
    }.resultList

    fun deleteWithoutPostalCode(): Int = delete { where(User_.postalCode.isNull()) }.executeUpdate()
}
```

Pick the terminal: `.resultList`, `.singleResult`, `.optionalResult`, `.narrow<User>().scroll(scrollable)`, `.page(0, 20)`, `.resultFlow`, `.resultCount` or `.exists()` (for select), or `.executeUpdate()` (for delete). **Do NOT combine `orderBy()` with `.scroll(Scrollable)`** (see Pagination and Scrolling).

**There is no `select(ResultType::class) { block }` form.** The block DSL always returns the root entity type; in `select(ResultType::class) { ... }` the trailing lambda is a SQL template for the SELECT clause, not a block DSL. To select a different result type, use the chained API:
```kotlin
// ❌ Not valid: no block DSL overload for result type
fun findExampleCities(): List<City> = select(City::class) {
    where(User_.email like "%@example.com")
}.resultList

// ✅ Use chained API. Note: joins use .innerJoin<A>().on<B>(), not the two-type-arg form
fun findExampleCities(): List<City> = select(City::class)
    .distinct()
    .where(User_.email like "%@example.com")
    .resultList
```

**What `select(ResultType::class)` is for:** selecting a different result type from the query.
- It works for a type the query joins (e.g., `select(City::class)` from a `User` query), for a projection with `@ProjectionOf` the repository's entity or a joined one, and for any other class with a template (`select(Summary::class) { template }`), whose columns fill the class by position. `orm.selectFrom<User, City>()` follows the same rule.
- A column subset of an entity is a `Projection<ID>` or `Data` type with `@ProjectionOf(User::class)`. A plain class with some of the `User` fields does not compile without a template.

**Select only a type that the query holds.** Any other entity or projection is refused: "Cannot select City: City is not part of this query rooted at Vet". Join it, or put the query on its own repository.

**Conditional logic inside the block:** the block is a regular Kotlin lambda, so `if`, `when` and loops compose queries dynamically. Shared parts (ordering, pagination, terminals) stay in one place:
```kotlin
interface UserRepository : EntityRepository<User, Int> {
    fun findByCity(city: Ref<City>?, page: Int, size: Int): Page<User> =
        select {
            if (city != null) {
                where(User_.city eq city)
            }
            orderBy(User_.name)
        }.page(page, size)
}
```

This also works with conditional joins:
```kotlin
fun findFiltered(city: Ref<City>?, page: Int, size: Int): Page<User> =
    select {
        if (city != null) {
            innerJoin<UserAddress, User>()
            where(UserAddress_.city eq city)
        }
        orderByDescending(User_.createdAt)
    }.page(page, size)
```

Predicate variants also return `QueryBuilder`:
```kotlin
// select(predicate) returns QueryBuilder
users.select(User_.email like "%@example.com").resultList

// delete(predicate) returns QueryBuilder
users.delete(User_.postalCode.isNull()).executeUpdate()
```

**There is no `orm.select<T> { block }` reified form.** For standalone use via `ORMTemplate`, get the entity repository first:
```kotlin
val users = orm.entity(User::class).select {
    where(User_.name eq "Alice")
    orderBy(User_.email)
    limit(10)
}.resultList
```

## Verification

**After writing repository methods, write a `@StormTest` with `SqlCapture`** to verify that schema, generated SQL, and intent are aligned.

**Tell the user what you are doing and why.** `SqlCapture` records every SQL statement Storm generates. The goal is not to test Storm itself, but to verify that the repository method produces the intended query: correct tables joined, correct columns filtered, correct ordering, correct number of statements. This is Storm's verify-then-trust pattern.

```kotlin
// Leading "/" resolves scripts from the classpath root (src/test/resources/).
// Without it, paths resolve relative to the test class's package.
@StormTest(scripts = ["/schema.sql", "/data.sql"])
class UserRepositoryTest {
    @Test
    fun findByCity(orm: ORMTemplate, capture: SqlCapture) {
        val userRepository = orm.repository<UserRepository>()
        val city = orm.entity(City::class).getById(1)
        val users = capture.execute { userRepository.findByCity(city) }
        // Verify intent: single query, filtered by city, returns expected data.
        assertEquals(1, capture.count(Operation.SELECT))
        assertFalse(users.isEmpty())
        assertTrue(users.all { it.city == city })
    }
}
```

**Keep the verification loop on the in-memory database `@StormTest` provides by default.** It answers in milliseconds and needs no Docker, which keeps verify-and-fix iterations cheap. Escalate to the database the project deploys on only:

- when the in-memory database cannot run the SQL involved (dialect-specific functions, JSON operators, upsert or sequence syntax the target database defines differently);
- when the user asks for it;
- as a final pass before finishing a larger piece of work.

To escalate, add `database = ...` to `@StormTest`, using the constant for the project's database from `st.orm.test.TestDatabase`. The same test then runs in a Testcontainers-managed container of that database, at the cost of a container start per test run and a Docker requirement. Nothing else in the test changes. The class needs the database's Testcontainers module and JDBC driver in test scope (see /storm-setup).

**Run the test and show the user the captured SQL**, explaining how it aligns with the intended behavior. If a query produces unexpected SQL or the right approach is unclear, ask the user for feedback before changing the query.

**SQL visibility outside tests:** raise the `st.orm.sql` logger to `DEBUG` to log every executed statement at runtime, or to `TRACE` to render parameter values into it. This helps debugging without a test harness.

**Finding what a call costs:** statement logging answers what ran; the SQL log summary answers what a unit of work cost. Raise `st.orm.sql.perf` to `INFO`, and each web controller request, scheduled task or listener invocation reports one line: how many statements it took, the summed database time against how long the call took, and a row per distinct statement ranked by total time. Read it for the usual wins:

- A row with a high execution multiplier (`7x`) is one statement issued once per record. Storm hides no query, so the repetition is a loop in application code: batch it with `findAllById` or an `inList` predicate, and read parents with their children as a projection with a `List`.
- A row marked `fetch` is a reference resolved on demand. Naming it in the query's fetch plan (`select().fetch(path)`) folds the load into the parent statement, and `getOrThrow()` then reads it without querying.
- A read that joins many tables and maps many columns for a call that uses few of them says the type materializes more graph than the read needs. Declare a `Ref` on the branches that read does not need, or use a projection.
- Database time far below total time says the bottleneck is not the database, so stop optimizing queries.
- `n from cache` counts reads the transaction's entity cache served without a statement, which is work already avoided rather than work to do.

**Summary and slow-statement settings:**

- `storm.sql-log.performance.call-sites: true` names the application frame behind each row.
- In production, configure a statement or duration threshold under `storm.sql-log.performance.threshold`, so only calls that exceed one report, at `WARN`. Summaries carry no parameter values at any level, so they are safe to leave enabled there.
- `storm.sql-log.slow.threshold: 200ms` adds one line per execution that exceeds it under `st.orm.sql.slow`, naming the statement a summary can only total.
- A transaction that held its connection idle for more than a second, such as one that calls another service or sends mail before it commits, is reported by default under `st.orm.sql.slow` with the call site that began it, and says whether the time came before its first statement, between its statements or after its last. It is reported at `WARN` only where the idle time is a quarter of the hold or more, or row locks were held idle for a second or more; below that, at `TRACE`. `storm.sql-log.slow.transaction` retunes the second. Time at the edges: move that work before the transaction or after it commits (an `onCommit` callback). Time between the statements: the advice names the longest gap from the statement before it to the one that ended it, with their call sites, and counts the gaps; one gap is one slow step, many are per-row work in a loop. Where the writes need not see the reads under the same transaction, read and compute first, then write in a short transaction; a read-only transaction reads inside and computes after it returns. Never widen the pool to make room for it.

**The advice log, `st.orm.sql.advice`, says what to change about a statement**, fast or slow. Each line links to its section of https://orm.st/docs/advice.

- Advice on correctness, such as a `limit` without an ORDER BY, reports at `INFO`, once per piece of advice, everywhere.
- In development (Spring Boot DevTools on the classpath, Ktor development mode, every `@StormTest`), advice on design and performance reports too. A development profile without such a mode sets `storm.advice.categories: correctness, design, performance`.
- `DEBUG` reports once per statement shape.
- Every line states the database time and rows of the execution that drew it, and its call site.
- What a transaction repeats (`repeated-select`, `repeated-write`, `repeated-fetch`: the same single-row read or write ten or more times, or ten or more fetches of one type) reports as one `SQL advice (transaction)` block when the transaction completes, under the call site that began it, once per call site at `INFO`, each line with the time the executions spent and the call site of the statement. Repeats that span transactions, such as a loop that opens a transaction per item, report in the performance log summary with the transactions they ran in: `in N transactions of their own` where each held only that statement, and a batch across those commits the rows together, which may or may not be wanted; a write run about once in each of transactions that ran other statements, or a read run about once in each of transactions that also wrote, is the loop over units of work, which no query or batch merges without taking it out of its transaction, and is advised only where each execution costs 10 ms or more, with no fix for the loop; a read in transactions that only read keeps the fix of one query for all of them; `in N transactions, M in each` (or a range, `2 to 16 in each`) is a loop inside the transactions, and its fix is per transaction: `findAllById` over the keys of one transaction, one batch of its rows. Across transactions a fix is named only where every transaction was identified and counted; otherwise the repeat reports only a `cost:` line, from 10 ms per execution. A read or write a built-in repository method made is named by the method (`getById of Visit ran 12 times`, `existsById`, `insert`), and its remedy is the list form: `findAllById` over the keys, which for `existsById` reads the ones that exist. A call site names the caller and the repository method it called (`ReminderService.kt:52 -> VisitRepository.findByPet`, or `-> OwnerRepository.getById` for a built-in call): change the loop at the caller, and add a list variant next to the repository method. Concurrent repeats state the time they covered on the clock next to their sum, which is the figure to weigh. From 10 ms per execution the statement itself is the cost: look at it before the loop, and at the `missing-index` line that follows where the schema is loaded. A repeated write by condition becomes one statement whose condition covers all of them (`inList`), not a list overload; a repeated count of your own becomes one query with `IN` that selects the keys that exist, grouped only where the counts themselves are used. A write the advice says is `spread ... with work outside the database between them` sits in a loop around a remote call (other statements in the gaps do not count as that work, and a read is never said to be spread): collect the rows and write them after the loop, never wrap the loop in a transaction. A repeated `UPSERT` on rows that mostly exist: read the rows first and write only the new or changed ones; a batch comes second. A repeat under 50 ms on the clock carries no advice (`storm.advice.repeat_floor`, `0` for every repeat).

**Read an advice line top down.** The first line states the problem; each indented line below holds one part: `fix:` what to change, `or:` an alternative, and facts (`at:` call site, `cost:`, `index:`, `covering:`, `longest idle:`); `see:` links to the docs section. Act on `fix:` unless the facts point at the alternative.

**Fix what the advice reports rather than silencing it.** Treat advice lines as feedback on the code just written. Treat design advice from real use (`repeated-fetch`, `wide-entity-read`) as evidence from realistic runs, not a reason to redesign entities ahead of time.

**Suggest `@AcceptAdvice` only where a statement looks intended.** Put `@AcceptAdvice("<anchor>")` on the method that issues it (a repository's own method, or the service method that builds the query), or on the entity or repository. Add it only when the user confirms, and treat an existing `@AcceptAdvice` as the user's settled decision.

**Test isolation:** `SqlCapture` accumulates SQL across the entire test method. With multiple verification tests in one class, call `capture.clear()` between logical operations, or put each verification in its own `@Test` method. To avoid order-dependent failures, make assertions idempotent (don't assume specific row counts from prior inserts in other test methods), or use `@TestMethodOrder(MethodOrderer.OrderAnnotation::class)` with `@Order` if test ordering matters.

**The test can be temporary:** verify and remove it, or keep it as a regression test. Ask the user which they prefer.
