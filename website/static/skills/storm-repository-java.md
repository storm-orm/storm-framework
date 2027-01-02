---
name: storm-repository-java
description: Write Storm repositories in Java, covering EntityRepository, custom repository interfaces, CRUD, batching, transactions, and entity lifecycle callbacks. Use when adding or changing a repository in Java.
---

Help the user write a Storm repository using Java.

**Use Storm's own `EntityRepository` API with a JDBC `DataSource`.** Storm can run on top of JPA, but generated repository code never uses `EntityManager`, `@PersistenceContext`, or Spring Data JPA repositories.

## Key Imports

```java
import st.orm.repository.EntityRepository;        // Repository base interface
import st.orm.template.ORMTemplate;               // ORM entry point
import st.orm.template.QueryBuilder;              // Query builder
import st.orm.Operator;                           // EQUALS, NOT_EQUALS, IN, etc.
import static st.orm.Operator.*;                  // Static import for operator constants
import static st.orm.template.Templates.sql;      // sql("..."): a SQL template, as in select(CityUserCount.class, sql("..."))
import st.orm.Ref;                                // Reference with deferred loading
import st.orm.Page;                               // Offset-based pagination result
import st.orm.Pageable;                           // Pagination request
import st.orm.Scrollable;                         // Keyset scrolling cursor
import st.orm.Window;                             // Keyset scrolling result
import st.orm.EntityCallback;                     // Entity lifecycle callback on the write path
import st.orm.EntityCallbacks;                    // Declares an entity's callbacks on the entity
import st.orm.test.StormTest;                     // Test annotation
import st.orm.test.SqlCapture;                    // SQL capture for verification
import st.orm.test.CapturedSql.Operation;         // SELECT, INSERT, UPDATE, DELETE, UNDEFINED
```

**Do NOT import from `st.orm.core.*`.** Those are Storm's internal core-engine packages. The Java API lives in `st.orm.repository` and `st.orm.template`; shared types (`Operator`, `Ref`, `Page`, `Metamodel`, ...) live in `st.orm`. `Operator` is an interface with static constants, not an enum, so the static import works as shown.

Ask: which entity, what custom queries?

**Repository rule: every database query lives in a repository interface.** Services orchestrate by calling repository methods and never build queries directly. When a skill or tool generates a query, place it in the appropriate repository interface.

**Layering rule: follow the codebase's existing convention first.** If handlers already use repositories directly, or a service layer is consistently in place, match that style rather than introduce a competing one.

Absent a clear stance (new code, greenfield), promote controller → service → repository: controllers never inject repositories, and services own the transaction boundaries (e.g. `@Transactional` on service methods) and return view-model types. Never mix styles: layer-skipping controllers undermine the service layer's cross-cutting concerns (transactions, caching, authorization).

**One repository per entity, whatever its methods return.** A method returns the entity, a projection of it, or a result class. Do not add a `ProjectionRepository` for a projection with `@ProjectionOf` an entity: select it in the repository of that entity.

```java
interface OwnerRepository extends EntityRepository<Owner, Integer> {
    default Optional<OwnerView> findViewByRef(Ref<Owner> owner) {
        return select(OwnerView.class).where(owner).getOptionalResult();
    }

    default List<OwnerView> findAllViewByCity(City city) {
        return select(OwnerView.class)
                .where(Owner_.address.city, EQUALS, city)
                .orderBy(Owner_.lastName)
                .getResultList();
    }
}
```

- Conditions and order take the paths of the entity (`Owner_`), also for tables the projection leaves out.
- Name the shape before `By`, where `Ref` goes: `findAllByCity` returns `Owner`, `findAllViewByCity` returns `OwnerView`, `findAllSummaryByCity` returns `OwnerSummary`.
- Before you add a projection for a method, load /storm-projection-java: it says whether one is needed and how it is named.
- Extend `ProjectionRepository` only for a projection without an entity (a database view, a `@ProjectionQuery`).

**Result types are plain records, never `Data`.** Custom query result types (aggregation DTOs, computed shapes) do NOT implement `Data`, which is reserved for table-backed types. Define them in or beside the repository whose queries return them, not in the entity package, and document each one as a query result shape:

```java
/**
 * Query result shape: user count per city. Not backed by a database table
 * or view, so it is a plain record, deliberately not a Data type.
 */
record CityUserCount(City city, long userCount) {}
```

**Detect the framework from the build file** (pom.xml or build.gradle). `storm-spring-boot-starter` or `spring-boot-starter` means Spring Boot; neither means standalone. Suggest the matching repository registration pattern.

**In Spring Boot, inject repositories.** Prefer constructor-injected repositories over `orm.entity(T.class)` or `orm.repository(T.class)` lookups. Lookup via `orm` is for standalone (non-DI) use and tests only; in DI environments, repositories are beans.

## Getting a Repository

### Spring Boot (preferred in DI environments)

Inject repositories through the constructor. The Spring Boot Starter (or a `RepositoryBeanFactoryPostProcessor`) registers repository interfaces as beans:

```java
@Service
public class UserService {
    private final UserRepository userRepository;
    public UserService(UserRepository userRepository) { this.userRepository = userRepository; }
    public Optional<User> findUser(String email) { return userRepository.findByEmail(email); }
}

// For generic entity access without a custom repository, inject EntityRepository directly:
@Service
public class CityService {
    private final EntityRepository<City, Integer> cities;
    public CityService(EntityRepository<City, Integer> cities) { this.cities = cities; }
}
```

### Standalone / Tests

Create repositories directly from the `ORMTemplate` (no DI container):

```java
// Generic entity access (no custom interface needed)
var users = orm.entity(User.class);  // EntityRepository<User, Integer>

// Custom repository (interface with explicit default method bodies)
var userRepository = orm.repository(UserRepository.class);
```

```java
interface UserRepository extends EntityRepository<User, Integer> {
    default Optional<User> findByEmail(String email) {
        return select().where(User_.email, EQUALS, email).getOptionalResult();
    }
    default List<User> findByCity(City city) {
        return select().where(User_.city, EQUALS, city).getResultList();
    }
}
```

Key rules:
1. **ALL query methods have EXPLICIT BODIES with the `default` keyword.** Storm does NOT derive queries from method names.
2. Inherited CRUD: insert, insertAndFetch, update, remove, removeById, removeByRef, removeAll, findById, getById, findBy(Key), findAll, findAllRef, count, existsById, page, pageRef, scroll, windows.
3. Descriptive variable names: `var users = orm.entity(User.class)`, not `var repo`.
4. **QueryBuilder is IMMUTABLE.** Always chain or capture the return value.
5. **Close every `getResultStream()` with try-with-resources** to avoid connection leaks. A loop that queries or writes per row uses `windows(size)` instead (see Streams and the Connection).
6. DELETE/UPDATE without WHERE throws. Use `unsafe()` for intentional bulk ops.
7. Pagination: `page(0, 20)` for offset-based. `scroll(scrollable)` for keyset on large tables.
8. **Prefer entity/metamodel-based methods over templates.** Use `.innerJoin(Entity.class).on(OtherEntity.class)` for joins unless entity classes cannot express the join. Fall back to template lambdas only when QueryBuilder cannot express the query.
   - **Auto-join types follow FK nullability.** A `@FK` record component is non-null by default, so its auto-join is an INNER JOIN. Mark the component `@Nullable` (JSpecify `org.jspecify.annotations.Nullable` or `jakarta.annotation.Nullable`) when the FK column allows NULL; that produces a LEFT JOIN. An INNER JOIN where you expect a LEFT JOIN means the FK component is missing `@Nullable`.
   - **Template joins are a code smell.** A template ON clause (`.innerJoin(T.class).on(sql("..."))`) or a full `orm.query(sql("..."))` for a join that follows a database FK constraint means the entity is missing an `@FK` annotation. Fix the entity first: add the `@FK` (/storm-entity-java), and the join becomes `.innerJoin(Entity.class).on(OtherEntity.class)`, pure code with no templates. Where the database has no FK constraint, state the condition as a predicate: `.on(it -> it.where(Transfer_.to.id, EQUALS, Owner_.id))`. A template is for a condition no predicate can express.
   - **Projections join like entities.** `.on(ProjectionType.class)` resolves the foreign key by matching the referenced entity's table against the projection's table. When multiple foreign keys reference that table, the join is ambiguous: Storm fails with an error naming the candidate fields. State the key as a predicate: `.innerJoin(Transfer.class).on(it -> it.where(Transfer_.to.id, EQUALS, Owner_.id))`.
9. **Use `Ref`, never a raw id, to refer to a row.** Map keys, set members, identity lookups, and every reference passed between services as a parameter or return value are `Ref<Entity>`: `Ref.of(entity)`, or `Ref.of(Entity.class, id)` where an id enters the program. A `Ref` is type-safe where an id is not, and its `equals`/`hashCode` are on the type and primary key. When a projection already returns `Ref<T>`, use it directly.
10. **Prefer typed parameters over raw IDs, full entities by default.**
   - Take the full entity for FK parameters when callers naturally hold one (the common case): predicates accept entities directly, so call sites need no ref conversion.
   - Take `Ref<Entity>` for identity-only flows, where callers hold refs (e.g. from `Ref<T>` fields) or only an id, converted at the system boundary with `Ref.of(Entity.class, id)`.
   - Never accept raw IDs like `String` or `int`: they are untyped and lose the entity association.
11. **Typed ID from `Ref`:** use `Ref.entityId(ref)` to extract a type-safe ID, and `Ref.projectionId(ref)` for projections. Avoid `ref.id()`: it returns `Object` and requires an unsafe cast.

## API Design: Prefer the Simplest Approach

Three levels, from simplest to most powerful. Always prefer the simplest that works:

| Level | Approach | Best for |
|-------|----------|----------|
| 1 | Convenience methods (`findBy`, `findAllBy`, `removeAllBy`, `countBy`, `existsBy`) | Simple lookups and operations |
| 2 | Builder chained (`select().where(...)`, `update().set(...).where(...)`, `delete().where(...)`) | Most application queries needing ordering, pagination, or joins |
| 3 | SQL Templates (/storm-sql-java) | CTEs, window functions, database-specific features |

`select`, `delete`, `findAll`, `find`, `get`, `count`, `exists` and `removeAll` also take a predicate, made with `Predicates.where(...)` (`import static st.orm.template.Predicates.where`): `users.findAll(where(User_.city, EQUALS, city))`. Java has no block DSL.

**Level 1: convenience methods** execute immediately and return results directly:
- **Read:** `findById()`, `findByRef()`, `findAll()`, `findAllRef()`, `findAllById()`, `findAllByRef()`, `findBy(key, value)`, `findAllBy(field, value)`, `findRefBy(...)`, `findAllRefBy(...)`
- **Read (throw):** `getById()`, `getByRef()`, `getBy(key, value)`
- **Exists/Count:** `count()`, `exists()`, `existsById()`, `existsByRef()`, `existsBy(field, value)`, `countBy(field, value)`. Prefer the `exists` forms over a count for a yes/no question: `exists` stops at the first matching row, a count visits every match, so `exists` is faster and never slower. Never write `countBy(...) > 0` or `getResultCount() > 0`.
- **Write:** `insert()`, `insertAndFetch()`, `update()`, `updateAndFetch()`, `upsert()`, `upsertAndFetch()`
- **Remove:** `remove(entity)`, `removeById(id)`, `removeByRef(ref)`, `removeAll()`, `removeAllBy(field, value)`, `remove(Iterable)`, `removeById(Iterable)`, `removeByRef(Iterable)`, `remove(Stream)`, `removeById(Stream)`, `removeByRef(Stream)`
- **Pagination:** `page()`, `pageRef()`, `scroll()`, `windows()`

**Level 2: the builder** returns `QueryBuilder` for chaining ordering, pagination, or joins:
```java
users.select().where(User_.city, EQUALS, city)
    .orderBy(User_.name).getResultList();
```

Terminal operations: `.getResultList()`, `.getSingleResult()`, `.getOptionalResult()`, `.getResultStream()`, `.windows(size)`, `.getResultCount()`, `.exists()`, `.page()`, `.scroll()`, `.executeUpdate()`

**`find` returns `Optional`, `get` throws.** No result gives an empty `Optional` from `find` and a `NoResultException` from `get`, which surfaces as `EmptyResultDataAccessException` under the Spring Boot starters.

**A write expects one row per entity.** An `insert`, `update` or `remove` that affects another count throws `UnexpectedRowCountException` with both counts; a `@Version` update that affects none throws `OptimisticLockException`. Under the Spring Boot starters these surface as `IncorrectUpdateSemanticsDataAccessException` and `OptimisticLockingFailureException`, and every other statement failure as a `DataAccessException`.

**`remove` is strict, `removeById` and `removeByRef` are idempotent.** `remove(entity)` and `remove(entities)` throw `UnexpectedRowCountException` when a row is gone: holding the entity implies it exists. `removeById` and `removeByRef`, single or bulk, skip a key without a row, so use them for a removal that may race with a concurrent delete or run more than once. Each batch of keys is one `DELETE` with an `IN` list.

**`remove` acts on what you hold, `delete` builds a query.** `remove` operates on entities or ids you already have and executes immediately. `delete` builds a query that deletes rows by criteria and returns `QueryBuilder`:
```java
// remove: you have the entity/id, execute immediately
users.remove(user);
users.removeById(42);
users.removeAll();

// delete: build a query with filtering
users.delete().where(User_.postalCode, IS_NULL).executeUpdate();
```

> ⚠️ There is **no** `delete(entity)` or `delete(id)` overload (unlike JPA / Spring Data `CrudRepository`). `delete()` returns a `QueryBuilder`, so it takes no entity argument. To delete an entity or id you already hold, use `remove(entity)` / `removeById(id)` / `removeByRef(ref)`.

**The same split holds for updates.** `update(entity)` writes an entity you hold. The `update()` builder sets columns on the rows its conditions select, in one statement, without reading them. `set` names each column through the metamodel, so the table's own entity serves the write:
```java
// update(entity): you read the entity in this transaction, write it back
users.update(User_.builder(user).name("Alice Johnson").build());

// update builder: set columns on rows you did not read
pets.update()
    .set(Pet_.owner, newOwner)
    .where(Pet_.owner, EQUALS, previousOwner)
    .executeUpdate();

visits.update()
    .set(Visit_.description, "Rescheduled")
    .where(Visit_.visitDate, EQUALS, closedDay)
    .executeUpdate();

// a value computed from the row
owners.update()
    .set(Owner_.lastName, sql("UPPER(${Owner_.lastName})"))
    .where(Owner_.address.city, EQUALS, city)
    .executeUpdate();
```

- **`set` takes** a value typed by the field, the entity or a `Ref` for a foreign key, a record for an inline record (each of its columns), or a template computing one column. `setNull(field)` sets a nullable field to `NULL`; a bare `null` is ambiguous between the overloads.
- **`set` refuses**, naming the field: the primary key, `@Persist(updatable = false)` fields, the `@Version` field, a path into a related table (`Owner_.address.city.name`), and a field set twice.
- **The builder** requires a WHERE clause (or a semi-join/anti-join) unless `unsafe()` is called. It increments the `@Version` column, fires **no** entity callbacks (there is no entity), and evicts the entities of its type from the transaction's entity cache.
- **Conditions** through a path, an explicit join, `semiJoin` or `antiJoin` work on every database.
- **Both builders refuse a Joined Table entity** (sealed type or subtype), whose rows span two tables.
- **A subtype of a Single-Table hierarchy is an entity of its own**, with its own repository: every statement on it carries the discriminator, so a select, `findById`, `count`, `update()`, `delete()` and `removeAll` see its rows only, and an insert writes the discriminator. A SQL template on it needs a `where` element to carry the discriminator; one with its condition written out as text is refused. Write an `OR` inside that element: text next to it is not limited to the subtype, so a `DELETE` with `OR` after the element can remove rows of other subtypes.

**Never create a second, partial entity for a table that already has one** just to write a few of its columns. Rows the transaction did not read take the `update()` builder. An entity it did read takes `update(entity)`, which writes only the changed columns.

**Compute a change from a column's current value in `set`.** A counter, a stock level or a balance is an `update()` with the computation in `set`, never a read, a change in application code and `update(entity)`:

```java
products.update()
    .set(Product_.stock, sql("${Product_.stock} - 1"))
    .where(Product_.id, EQUALS, productId)
    .executeUpdate();
```

One statement that reads nothing first cannot lose a concurrent writer's change and never needs a retry. A read-and-write-back loses one of two concurrent changes, and `@Version` would only turn the loss into an exception to retry. `@Version` is for the other shape of lost update, a record edited across two requests (/storm-entity-java).

## Order, Rank and Group in the Query

**A repository method returns rows in the order and the shape its caller needs, and the statement does that work.** A `sorted` after the read, a comparator ranking the list, or a `Collectors.groupingBy` that counts or collects rows is work the query should have done: the database orders with its indexes and returns only what `limit`, `page` or `scroll` asks for, while a sort in code reads every row first, and a `limit` before it returns the wrong rows.

```java
// ❌ sorted in code: every user of the city is read, then the JVM sorts and cuts
List<User> firstPage = users.findAllBy(User_.city, city).stream()
    .sorted(Comparator.comparing(User::name))
    .limit(20)
    .toList();

// ✅ ordered by the database, through its index, 20 rows read
List<User> firstPage = users.select()
    .where(User_.city, EQUALS, city)
    .orderBy(User_.name)
    .limit(20)
    .getResultList();

// ❌ ranked in code: the users of one city first, then by name
cityUsers.sort(Comparator.comparing((User user) -> !user.city().equals(city)).thenComparing(User::name));

// ✅ orderFirst puts the rows matching a condition first; the keys after it order each part
List<User> ranked = users.select()
    .where(User_.email, LIKE, "%@example.com")
    .orderFirst(it -> it.where(User_.city, EQUALS, city))
    .orderBy(User_.name)
    .getResultList();

// ❌ grouped in code: every user is read to count per city
var perCity = users.findAll().stream()
    .collect(groupingBy(User::city, counting()));

// ✅ grouped by the database: one row per city
record UsersPerCity(Ref<City> city, long userCount) {}

List<UsersPerCity> perCity = users.select(UsersPerCity.class, sql("${User_.city}, COUNT(*)"))
    .groupBy(User_.city)
    .getResultList();
```

- `orderBy`, `orderByDescending` and `orderFirst` each append a sort key, so they apply in the order they are called. `orderFirst` takes any predicate `where` takes; keyset `scroll` follows it (see /storm-query-java under **Search**).
- A parent with its children, an owner with their pets, is a projection of the parent, `OwnerView`, with `@ProjectionOf` and a `List` (/storm-projection-java) that every such read reuses. It is not JSON aggregation, and not a read of the parents and a `groupingBy` over a read of the children.
- A count or another aggregate per group is `groupBy` with a plain result record (/storm-query-java under **Aggregation**).
- Leave it in code only for a good reason, and state it in a comment: an order or grouping no column, `SqlFunction` or template can express, a result already in memory for another reason, or a shape one statement cannot give without a worse plan.

## CRUD Operations

```java
// Insert
users.insert(User_.builder().email("alice@example.com").name("Alice").city(city).build());

// Insert with fetch (returns entity with generated PK and DB defaults)
User user = users.insertAndFetch(User_.builder().email("alice@example.com").name("Alice").city(city).build());
int id = users.insertAndFetchId(User_.builder().email("alice@example.com").name("Alice").city(city).build());

// Read
Optional<User> found = users.findById(user.id());        // nullable via Optional
User fetched = users.getById(user.id());                  // throws NoResultException
Optional<User> found = users.findByRef(userRef);          // by Ref
User fetched = users.getByRef(userRef);                   // throws if not found

// Update
users.update(User_.builder(user).name("Alice Johnson").build());
User updated = users.updateAndFetch(User_.builder(user).name("Alice Johnson").build());

// Upsert (insert or update), resolved on the primary key on every dialect; MySQL/MariaDB also on any unique key.
// Generated key: null id inserts, a set id updates. A row identified by another unique column needs a SQL template.
var alice = User_.builder().id(1).email("alice@example.com").name("Alice").city(city).build();
users.upsert(alice);
User upserted = users.upsertAndFetch(alice);
int id = users.upsertAndFetchId(alice);

// Remove
users.remove(user);
users.removeById(user.id());
users.removeByRef(userRef);
users.removeById(List.of(1, 2, 3));     // bulk, an id without a row is skipped
users.removeAll();
```

Java records are immutable. Copy a record with the builder the metamodel processor generates, `User_.builder(user).name("Alice Johnson").build()`, and create one with `User_.builder()`, leaving out the generated primary key instead of passing `null`. Where the project already copies records another way (Lombok, constructors), follow it. Do not copy a record field by field through its constructor, and do not add hand-written `with` methods to an entity.

## Integrity Violations and Validation

A write the database refuses for a constraint throws `IntegrityViolationException`. Match on the metamodel field and the violation's record type, never on a SQL state or a constraint name:

```java
try {
    users.insert(user);
} catch (IntegrityViolationException e) {
    if (e.violations(User_.email).stream().anyMatch(v -> v instanceof IntegrityViolation.Unique)) {
        // The email is taken.
    }
    throw e;
}
```

`IntegrityViolation` is sealed: `Unique`, `ForeignKey`, `Referenced` (a remove of a row other rows reference), `NotNull`, `Check`, `Length`, `NumericRange`; a pattern switch over them is exhaustive. The fields are set only where the database names the column or the constraint. A database reports one violation per write.

At a web endpoint a violation answers 400 for a value that breaks its own rule, 409 for a conflict with other rows and 500 for a null the database refused. Spring MVC applies this without code; a handler reads the fields from the `IntegrityViolationException` cause of `DataIntegrityViolationException`.

Rules that depend on other rows (unique keys, a foreign key's target) are the database's: never run an exists-query before an insert; let the write fail and catch the violation. Column limits come from the schema, never from an annotation: `validate` checks an entity against them without writing it and returns every violation, with `maxLength()` or `precision()` and `scale()` on each. The schema must be loaded at startup (`schema-mode` other than `none`, or `loadSchema()`), or `validate` throws and a constraint resolves to no field.

```java
List<IntegrityViolation> violations = users.validate(user);  // empty: every value fits
users.validateOrThrow(user);                                  // IntegrityViolationException with every violation
```

## Ref-Based Operations

```java
// Create a Ref from a type and ID (no entity or repository needed)
Ref<City> ref = Ref.of(City.class, cityId);

// Create a Ref from an entity (attached: can fetch from DB)
Ref<User> ref = users.ref(user);
Ref<User> ref = users.ref(userId);     // from ID only, via repository

// Unload an entity to a lightweight Ref (discards entity data, keeps PK)
Ref<User> ref = users.unload(user);

// Lookup by Ref
Optional<User> found = users.findByRef(ref);
User fetched = users.getByRef(ref);
users.removeByRef(ref);

// Batch Ref operations
users.removeByRef(List.of(ref1, ref2, ref3));
List<User> entities = users.findAllByRef(List.of(ref1, ref2));
```

**Document what a query resolves.** When a repository query names references with `fetch(...)`, its doc names the references it resolves and says `getOrThrow()` returns them without querying. Callers cannot see the plan from the signature. Without the note they fall back to `fetch()`, which quietly reverts the query to one statement per row.

```java
/** Users in a country. The city is resolved, so {@code getOrThrow()} returns it without querying. */
default List<User> findByCountry(Country country) {
    return select().fetch(User_.city).where(User_.city.country, EQUALS, country).getResultList();
}
```

At a call site, note it only where the repeated read is not obvious from the code, trailing the query:

```java
List<User> users = userRepository.findByCountry(country);   // city resolved
users.forEach(user -> render(user.city().getOrThrow()));
```

**The convenience reads resolve nothing.** `findById`, `findAllById`, `getById`, `findAll`, and the predicate and `Ref` lookups carry no fetch plan. Every `Ref` on the rows they return comes back unloaded, and `getOrThrow()` on one of them throws. A read whose caller reads a reference needs a query that names it.

## Field-Based Lookups

Query by a specific metamodel field without writing a full QueryBuilder chain:

```java
// Find by field value
Optional<User> user = users.findBy(User_.email, "alice@example.com");
User user = users.getBy(User_.email, "alice@example.com");   // throws if not found

// Find all by field value: pass the entity or a Ref for FK fields
List<User> cityUsers = users.findAllBy(User_.city, city);
List<User> byRef = users.findAllBy(User_.city, Ref.of(City.class, cityId));
List<User> byNames = users.findAllBy(User_.name, List.of("Alice", "Bob"));

// Count / Exists by field
long count = users.countBy(User_.city, Ref.of(city));
boolean exists = users.existsBy(User_.email, "alice@example.com");

// Remove by field
int deleted = users.removeAllBy(User_.city, Ref.of(city));
```

Field-based methods accept a `Ref<V>` value for FK fields. Unique-key fields (`@PK`/`@UK`, a `@UK @FK` foreign key included) also have `Metamodel.Key`-typed overloads (`findBy`, `getBy`), which take a value or, for a foreign key, a `Ref<V>`.

## Batch Operations

```java
// Batch insert/update/remove with iterables
users.insert(List.of(user1, user2, user3));
users.update(List.of(user1, user2));
users.remove(List.of(user1, user2));

// With fetch (returns inserted/updated entities with generated values)
List<User> inserted = users.insertAndFetch(List.of(user1, user2));
List<User> updated = users.updateAndFetch(List.of(user1, user2));
List<Integer> ids = users.insertAndFetchIds(List.of(user1, user2));

// Upsert batch
users.upsert(List.of(user1, user2));
List<User> upserted = users.upsertAndFetch(List.of(user1, user2));
List<Integer> ids = users.upsertAndFetchIds(List.of(user1, user2));

// Batch by IDs/Refs
List<User> found = users.findAllById(List.of(1, 2, 3));
List<User> found = users.findAllByRef(List.of(ref1, ref2));
```

## Dirty Checking and Update Suppression

**Inside a transaction, Storm drops updates that change nothing.** Storm observes entity state as it reads and compares against it when `update()` is called. The observed state lives in the transaction context, never on the entity, and is discarded at commit. For an entity read in the same transaction:

- **Nothing changed: no SQL at all.** `users.update(user)` with an unmodified instance executes no statement, so read-modify-write code can pass entities back unconditionally.
- **Anything changed: an UPDATE of the changed columns** (default `FIELD` mode). Two transactions that change different columns of a row both keep their change.

**Treat this as an optimization, not a guarantee.** It applies inside a transaction, to entities read in that same transaction, through entity-repository updates. Outside a transaction, for an entity constructed rather than read, or once the observed state is gone, Storm writes the full row. To write only what a request changed, read the entity in the transaction and copy the new values into it. Joined-inheritance entities (`@Polymorphic(JOINED)` hierarchies) are checked per table: an unchanged entity writes nothing and a change in the base or the extension table writes that table only.

**Delete-and-reinsert and dirty checking are mutually exclusive.** Inserts are never dirty-checked, and freshly constructed rows carry no observed state, so clearing rows and re-inserting the desired set writes every row every time.

**To make a table match a desired state, update the instances that were read.** Update the full set and let Storm suppress the unchanged rows. Reserve `insert`/`remove` (or a write set) for actual additions and removals. Batch updates apply this per entity: clean entities are dropped from the batch and only dirty ones are written.

**The update mode decides what a dirty entity writes.** Set it with `@DynamicUpdate` on the entity (/storm-entity-java) or `storm.update.default_mode` globally:

- `FIELD` (default): only the changed columns are written (plus the `@Version` column when present); no change writes nothing. In a batch, rows that change the same columns share a statement. At most `storm.update.max_shapes` combinations of columns (default 5) get a statement of their own; the most common ones keep theirs, and the other rows are written in full by one more statement. The rows are written per statement, so sorting the list does not prevent a deadlock between two batches: use `retries` on the transaction.
- `ENTITY`: any change writes the full row; no change writes nothing. A batch always takes one statement. Use it for columns that belong together on an entity without a `@Version`, or for large batches in which the rows change many different columns.
- `OFF`: no comparison; always write all columns. Predictable unconditional writes for batch/ETL paths.

**The dirty check decides how a field compares.** Set it with `@DynamicUpdate(dirtyCheck = ...)` per entity or `storm.update.dirty_check` globally:

- `INSTANCE` (default): a field is dirty when its reference changed. Rebuilding a record (the generated builder or a constructor call) passes the untouched components through by reference, so unchanged fields compare clean at pointer cost.
- `VALUE`: compares with `equals()`. It differs only when code rebuilds equal values in new instances, e.g. mapping the same data back from a form or DTO.

**Foreign keys compare by id, not by content.** The dirty check follows the column.

- Under `VALUE`, an `@FK` field compares only the referenced entity's primary key (the generated metamodel compares `city().id()` on both sides). A referenced `City` whose own fields changed does not make the referencing `User` dirty, because the `city_id` column is unchanged, and updating the `User` would not write the `City`'s fields anyway. To persist changes inside a referenced entity, update that entity.
- Under `INSTANCE`, substituting a different instance with the same id marks the FK column dirty and costs a redundant write of the same value.
- `Ref<T>` fields compare by the id the ref carries.

**Dirty checking decides what to write; it does not detect concurrent writers.** Writing only the changed columns narrows what a stale write overwrites but does not prevent it: the last change of a column wins, and columns that belong together can end up with one value of each writer. Lost-update protection is `@Version` (optimistic locking) for a record edited across two requests, and a computation in the database (the `update()` builder, above) for a change made from a column's current value. No setting in this section changes either.

**Bulk mutations bypass dirty checking**, and Storm invalidates observed state so later comparisons stay truthful:

- A mutation with a known entity type (`update()` and `delete()` builders, template mutations naming the type) clears the observed state of that type.
- A raw SQL mutation clears all observed state in the transaction.
- Updates after such a mutation fall back to full-row writes.

**Re-read the rows an `update()` builder touched before writing them as entities.** An entity read before the builder ran still holds its old values, so its full-row write puts them back over the columns the builder set. A versioned one fails its optimistic lock check instead, since the builder incremented the version.

## Entity Lifecycle Callbacks

**Use `EntityCallback<E>` to hook the write path**, so an audit field or a check lives in one place instead of in every service method. The type parameter selects the entity type, and `EntityCallback<Entity<?>>` fires for every type.

- `beforeInsert` / `beforeUpdate` / `beforeUpsert` return the entity to persist.
- `afterInsert` / `afterUpdate` / `afterUpsert` / `afterRemove` observe what the calling method reports.
- `beforeRemove` and `afterRemove` fire only where the operation carries an entity: `remove(entity)` and its batch forms, never `removeById`, `removeAll` or a `delete()` builder.
- `beforeUpdate` / `afterUpdate` never fire for the `update()` builder, which carries no entity: an audit column it should stamp is `set` in the builder.

```java
public class PostAuditCallback implements EntityCallback<Post> {
    @Override
    public Post beforeInsert(Post entity) {
        // Entities are records: return the copy to persist.
        return Post_.builder(entity).createdAt(Instant.now()).build();
    }
}
```

**Prefer declaring the callback on the entity** with `@EntityCallbacks`. Storm creates it through its no-argument constructor and applies it wherever the entity is written, in Spring Boot and standalone alike, with nothing registered anywhere. Generate this form for audit fields, normalization and checks:

```java
@EntityCallbacks(PostAuditCallback.class)
public record Post(@PK Integer id, String title, String author, Instant createdAt) implements Entity<Integer> {}
```

Declared callbacks fire before registered ones, in the order listed. A callback whose type parameter does not cover the annotated entity, or that Storm cannot create, fails when the repository is created.

**Register an instance instead** when the callback takes collaborators, spans entity types (`EntityCallback<Entity<?>>`), or must apply to some templates and not others. Registering an instance of a declared type replaces the declared one, so it never fires twice:

- **Spring Boot:** declare it as a bean (`@Component` or `@Bean`). The starter wires every `EntityCallback` bean into the auto-configured `ORMTemplate`, and constructor injection is available here.
- **Standalone:** `ORMTemplate.of(dataSource).withEntityCallback(new PostAuditCallback())`. The template is immutable, so create repositories from the returned one.

**Callbacks run inline** on the writing thread and its connection, inside whatever transaction the caller opened, and never fire recursively. A callback that performs database work of its own reaches the template through `ORMTemplate.current()`, never a captured or injected one.

**Register an irreversible effect as a commit callback.** An "after" callback runs before the commit, so an effect that cannot be taken back (publishing an event, invalidating a cache) goes in a commit callback (`import static st.orm.template.Transactions.transaction;`):

```java
public class PostPublishingCallback implements EntityCallback<Post> {
    @Override
    public void afterInsert(List<Post> entities) {
        transaction(tx -> {
            tx.onCommit(() -> entities.forEach(post -> events.publish(new PostPublished(post))));
            return null;
        });
    }
}
```

**Override the `List<E>` form of an "after" callback** whenever the callback writes or registers work. Storm delivers every write through it (a single write as a list of one), so a batch costs a fixed number of statements and one commit callback rather than one per row.

## Write Sets (Mixed-Type Graphs)

**Use a write set to apply one write operation to entities of multiple types.** Storm orders the writes by foreign-key dependencies, batches per type per dependency level, and propagates generated keys.

- For insert and upsert, unsaved entities held in the passed entities' foreign-key fields are discovered and inserted automatically (insert discovery).
- Children link to a new parent by holding the same instance; two equal but distinct unsaved instances describe two rows.
- An entity is unsaved when its primary key is the default value on an auto-generated key.

```java
var owner = Owner_.builder().firstName("Alice").lastName("Bond").address(address).build();  // unsaved
var wolfie = Pet_.builder().name("Wolfie").birthDate(date).type(dog).owner(owner).build();  // same owner instance
var rex = Pet_.builder().name("Rex").birthDate(date).type(dog).owner(owner).build();
var visit = Visit_.builder().visitDate(today).description("Check-up").pet(wolfie).build();

orm.writeSet().insert(List.of(wolfie, rex, visit));        // owner discovered and inserted first

// Typed single-root variant: whole graph in, keyed root out
Visit fetched = orm.writeSet().insertAndFetch(visit);

// Keys only, in input order, no re-read: the middle tier between insert and insertAndFetch
List<Long> ids = orm.writeSet().insertAndFetchIds(List.of(visit));

// update/remove write only the entities passed, no discovery; children are removed before parents
orm.writeSet().update(List.of(changedOwner, changedPet));
orm.writeSet().remove(List.of(visit, pet, owner));
```

Wrap write sets in a transaction when atomicity across the calls is required. Repositories offer `users.writeSet()` too; it delegates to the template and is not scoped to the repository's type.

## Stream-Based Operations

**Use Java `Stream` for memory-efficient processing of large datasets, and ALWAYS use try-with-resources** to avoid connection leaks:

```java
// Stream all entities lazily (builder method + terminal)
try (Stream<User> stream = users.select().getResultStream()) {
    stream.forEach(System.out::println);
}

// Stream with filter (builder method + terminal)
try (Stream<User> stream = users.select()
        .where(User_.email, LIKE, "%@example.com")
        .getResultStream()) {
    stream.forEach(System.out::println);
}

// A stream with rows still unread is one statement: its connection is consume-only, so inside a transaction a query,
// Ref.fetch() or write from the loop throws. Loops that need the database use windows: keyset windows
// over the primary key, one closed statement per window, connection free in between, nothing to close.
users.select().where(User_.city, EQUALS, city).windows(1000).forEach(window ->
    users.update(window.content().stream().map(user -> /* copy with changes */ user).toList()));

// Count via Stream
long count = users.countById(idStream);
long count = users.countByRef(refStream, chunkSize);

// Batch insert/update/remove via Stream. Feed an in-memory stream; a getResultStream() of the same
// transaction is refused as soon as a batch executes while that stream still has rows unread.
users.insert(userStream);
users.insert(userStream, batchSize);
users.update(userStream);
users.update(userStream, batchSize);
users.remove(userStream);
users.remove(userStream, batchSize);
users.upsert(userStream);
users.upsert(userStream, batchSize);
users.removeById(idStream);
users.removeById(idStream, batchSize);
users.removeByRef(refStream);
users.removeByRef(refStream, batchSize);

// Fetching writes via Stream: written batch by batch, returned as a list. The ids come from the
// writes; the entities are fetched once the last batch is written.
List<Integer> ids = users.insertAndFetchIds(userStream);
List<Integer> ids = users.insertAndFetchIds(userStream, batchSize);
List<User> inserted = users.insertAndFetch(userStream);
List<User> inserted = users.insertAndFetch(userStream, batchSize);
List<User> updated = users.updateAndFetch(userStream);
List<User> updated = users.updateAndFetch(userStream, batchSize);
List<Integer> ids = users.upsertAndFetchIds(userStream);
List<Integer> ids = users.upsertAndFetchIds(userStream, batchSize);
List<User> upserted = users.upsertAndFetch(userStream);
List<User> upserted = users.upsertAndFetch(userStream, batchSize);
```

Stream operations are lazy: entities are retrieved and processed as consumed. `batchSize`/`chunkSize` control how many items go to the database per batch; the forms without one take the default of 1000. A batch written as one multi-row statement also stays within the database's bind parameter limit, so it may take fewer rows than `batchSize`.

## Streams and the Connection

**Never issue a statement from a `getResultStream()` loop inside a transaction.** A `getResultStream()` is one open statement. While it still has unread rows, the connection it reads from is consume-only, on every database. Inside a transaction every statement shares the transaction's connection, so these all throw `PersistenceException` from the loop:

```java
transaction(tx -> {
    try (var stream = users.select().getResultStream()) {
        stream.forEach(user -> {
            users.update(...);        // ❌ write while the stream has rows left
            user.city().fetch();      // ❌ Ref.fetch() is a statement too
            cities.count();           // ❌ any query
        });
    }
    users.update(users.select().getResultStream());   // ❌ batched write fed by a stream of the same transaction
    return null;
});
```

**Never feed a `getResultStream()` of the current transaction into a batch write.** The last line above is the trap that passes small tests. A batch that executes after the stream has been read to its end is allowed, and a batch that executes while rows remain is refused, so the outcome depends on batch size versus row count. This applies to `insert`, `update`, `upsert`, `remove`, `removeById`, `removeByRef`, `insertAndFetch` and `countById`. Feed them an in-memory stream, or iterate in windows.

**Use `windows(size)` for a loop that needs the database.** Each window is fetched by one statement that has closed before the window is handed over, and there is nothing to close. One batched write per window costs one statement rather than one per row:

```java
transaction(tx -> {
    users.select().where(User_.city, EQUALS, city).windows(1000).forEach(window ->
        users.update(window.content().stream().map(user -> /* copy with changes */ user).toList()));
    return null;
});

// Resume after a restart from a stored cursor:
users.windows(Scrollable.of(User_.id, 1000).from(storedCursor)).forEach(window -> {
    process(window.content());
    store(window.nextCursor());
});
```

Rules for `windows`:
- The key is the primary key (or the `Scrollable`'s key), which must be unique and non-null. A compound key works when its components are columns or a `Ref`.
- No `orderBy()` on the query.
- Every result type works: the entity, a projection, also with lists, `selectRef()` or a result class. The key is read from the row.
- Each window is its own statement and sees the committed state at that moment.

**`windows(size).flatMap(Slice::stream)` reads the windows as one `Stream<R>`**, for a loop that handles one row at a time. Every row comes from a window whose statement has closed, so the connection is free at each row and memory stays bounded by the window size. It carries no database resource and needs no closing. Where the loop writes, the per-window form batches better.

**What stays fine with `getResultStream()`:** consuming it (`forEach`, `toList()`, `count()`, `map`, `filter`), stopping early (`findFirst()`, `limit(n)`, then closing it), and, once it has been read to its end, any statement. Load a `Ref` the loop needs by naming it in the fetch plan (`select().fetch(...)`) instead of calling `fetch()` per row. Outside a transaction a stream holds a pooled connection of its own until it is closed.

## Count, Exists, Remove

```java
long count = users.count();
boolean exists = users.exists();
boolean exists = users.existsById(userId);
boolean exists = users.existsByRef(userRef);
users.removeById(userId);
users.removeByRef(userRef);
users.removeAll();
```

## Pagination and Scrolling

Pick the read by what the caller needs to know:

| Read | Method | Result | Count query | Needs |
|---|---|---|---|---|
| Page | `page(pageable)` | `Page<R>` | yes | an ordering |
| Slice | `slice(pageable)` | `Slice<R>` | no | an ordering; a page without the count query, the only read for a query without a unique key |
| Scroll | `scroll(scrollable)` | `Window<R>` | no | a unique key; constant cost at any depth |
| Windows | `windows(size)` | `Stream<Window<R>>` | no | a primary key; one closed statement per window, so the loop may write |

```java
// Offset-based pagination (executes count + select)
Page<User> page = users.page(0, 20);
Page<User> page = users.page(Pageable.ofSize(20).sortBy(User_.name));
Page<User> next = users.page(page.next());

// Page API (record accessors):
// page.content()       : List<User> of results for this page
// page.totalPages()    : total number of pages
// page.totalCount()    : total number of elements across all pages
// page.pageNumber()    : current page number (0-based)
// page.pageSize()      : page size
// page.hasNext()       : whether a next page exists
// page.hasPrevious()   : whether a previous page exists
// page.next()          : Pageable for the next page

// Ref-based pagination
Page<Ref<User>> refPage = users.pageRef(0, 20);

// Slice: page without the count query; same Pageable, hasNext from one extra row
Pageable pageable = Pageable.ofSize(20).sortBy(User_.name);
Slice<User> slice = users.slice(pageable);
Slice<User> more = users.slice(pageable.next());       // the request navigates
Slice<Ref<User>> refSlice = users.sliceRef(0, 20);

// Keyset scrolling (better for large tables: no COUNT, cursor-based)
// ⚠️ The request owns ORDER BY: do NOT add orderBy() when using scroll(Scrollable)
//    Rows a condition puts first go through orderFirst(), which scroll follows
// ⚠️ The key must be a non-nullable unique key (Metamodel.Key, e.g. @PK or @UK). The components of a
//    compound (inline record) key are columns or a Ref, never an entity.
var window = users.scroll(Scrollable.of(User_.id, 20));    // prefer var: avoids Window<User> verbosity

// Sort fields before the key, in any number, each in its own direction; descending() flips the key
// ⚠️ Sort fields must be non-nullable too: a NULL never compares, so such a row would fall out of
//    every window; Storm throws a PersistenceException rather than skip it silently.
var window = users.scroll(Scrollable.of(User_.id, 20).sortBy(User_.email));
var latest = posts.scroll(Scrollable.of(Post_.id, 20).sortByDescending(Post_.createdAt).descending());

// Refs navigate too: the key is read from the row
var refs = users.scrollRef(Scrollable.of(User_.id, 20));

// First request vs subsequent: the ordering and the size are code, the position is
// the client's cursor. The cursor is opaque (the row's values and after/before, under
// a fingerprint of the ordering): clients echo it back unchanged. Server-side code
// never needs it: window.next()/previous() are ready-to-use Scrollable<T> requests.
var request = Scrollable.of(User_.id, 20).sortBy(User_.email);
var window = users.scroll(cursor != null ? request.from(cursor) : request);

// Window<R> is a Slice: iterate it directly, every window is in sort order.
// window.content(): List<User>
// window.hasNext() / window.hasPrevious(): rows exist after / before the window
// window.nextCursor() / window.previousCursor(): opaque cursors for REST APIs (see above)
// window.next() / window.previous(): typed Scrollable<T> for the adjacent window, same order
```

## Framework-Specific Repository Registration

### Spring Boot
**With `storm-spring-boot-starter`, repository interfaces are discovered and registered as beans automatically:** no configuration, just inject them. Only with plain `storm-spring` (no starter) do you switch scanning on with `@EnableStormRepositories(basePackages = ...)`, or define `RepositoryBeanFactoryPostProcessor(basePackages, ormTemplateBeanName, repositoryPrefix)` beans when multiple repository sets bind to different templates:
```java
@Service
public class UserService {
    private final UserRepository userRepository;
    public UserService(UserRepository userRepository) { this.userRepository = userRepository; }
}
```

### Standalone
Create repositories directly from the `ORMTemplate`:
```java
UserRepository userRepository = orm.repository(UserRepository.class);
```

## Transactions

**Related writes go in one transaction.** A write to an entity whose foreign key references an entity the same unit of work just wrote, such as an owner and then its pet, runs inside `transaction(tx -> ...)` with that earlier write, so a failure rolls back what came before it. Outside a transaction each write commits on its own, and the owner stays without its pet.

The performance log reports the pattern as `writes-without-transaction` advice. Where the second write stands on its own by design (an audit record, an outbox row), `@AcceptAdvice("writes-without-transaction")` on that entity accepts it.

**Use `Transactions.transaction(...)` for programmatic transactions** (Storm 1.13 and later). It has the same semantics as Kotlin's `transaction { }` blocks:

- all seven propagation modes, isolation, timeout, read-only, rollback-only, retries on transient failures, and commit/rollback callbacks;
- the block is value-returning (void blocks `return null`);
- checked exceptions propagate to the caller unchanged;
- the transaction binds to the first `ORMTemplate` that executes inside it.

```java
import static st.orm.template.Transactions.transaction;
import static st.orm.TransactionPropagation.REQUIRES_NEW;

User created = transaction(tx -> userRepository.insertAndFetch(User_.builder().email(email).name("Alice").city(city).build()));

transaction(REQUIRES_NEW, tx -> {
    tx.onCommit(() -> log.info("audit committed"));
    return auditRepository.insertAndFetch(entry);
});
```

**Keep a transaction's work on its thread.** A transaction is bound to the thread that runs it. Work handed to an `ExecutorService` or a parallel stream runs outside it: its statements commit on their own and do not see the transaction's uncommitted changes. Keep the work on the transaction's thread, or open a transaction inside the task.

**Rerun with `retries`, never by hand.** `transaction(2, tx -> ...)`, `transaction(REQUIRES_NEW, 2, tx -> ...)` and `transaction(options, 2, tx -> ...)` rerun the block up to two more times on a transient failure: a deadlock, a serialization failure or an optimistic lock conflict (`TransientPersistenceException`, `OptimisticLockException` is a subtype), whether a statement or the commit reports it. Each attempt is its own transaction, with its own timeout and callbacks; `onCommit` fires for the committing attempt only. Only a block that starts its transaction takes a count: `REQUIRES_NEW`, or `REQUIRED`/`NESTED` with no transaction active. A joined block (including one inside a Spring-managed transaction) or one without a transaction throws `IllegalTransactionStateException`; put the count on the outer block. The count is not part of `TransactionOptions` and is never inherited. A lock wait timeout and a lost connection, including one lost during the commit, are not transient and are never rerun. Under the Spring Boot starters the failure surfaces as a `TransientDataAccessException`, and `retries` still reruns on it. Never write a rerun loop by hand.

**A block that may be rerun touches nothing outside the database except through `tx.onCommit(...)`.** A side effect that must not be lost goes into an outbox row written in the transaction: `onCommit` runs at most once, and a crash between the commit and the callback loses it. State the block mutates outside itself (a captured list or counter) and writes outside the database made from the block itself repeat once per attempt. Each failed attempt fires its own `onRollback`, so a counter there counts attempts.

### Spring Boot
**Both styles work and cooperate.** `@Transactional` on service methods is first-class. Storm's `transaction(...)` blocks run through Spring's transaction managers when the template is Spring-composed (the starter does this automatically), so a Storm block inside a `@Transactional` method joins it. A template built with `ORMTemplate.of(dataSource)` is not Spring-composed: inside `@Transactional` its statements take connections of their own and commit on their own, and the advice log reports them as `unjoined-transaction`. Use the starter's template or `SpringOrmTemplate.of`.
```java
@Service
public class UserService {
    @Transactional
    public User createUser(String email, City city) {
        return userRepository.insertAndFetch(User_.builder().email(email).name("Alice").city(city).build());
    }
}
```

### Standalone
Without Spring, `Transactions.transaction(...)` manages real JDBC transactions directly on the template's `DataSource`. No framework transaction manager is involved, and the blocking API is virtual-thread friendly.

## Verification

**After writing repository methods, write a `@StormTest` with `SqlCapture`** to verify that schema, generated SQL, and intent are aligned.

**Tell the user what you are doing and why.** `SqlCapture` records every SQL statement Storm generates. The goal is not to test Storm itself, but to verify that the repository method produces the intended query: correct tables joined, correct columns filtered, correct ordering, correct number of statements. This is Storm's verify-then-trust pattern.

```java
// Leading "/" resolves scripts from the classpath root (src/test/resources/).
// Without it, paths resolve relative to the test class's package.
@StormTest(scripts = {"/schema.sql", "/data.sql"})
class UserRepositoryTest {
    @Test
    void findByCity(ORMTemplate orm, SqlCapture capture) {
        var userRepository = orm.repository(UserRepository.class);
        City city = orm.entity(City.class).findById(1).orElseThrow();
        List<User> users = capture.execute(() -> userRepository.findByCity(city));
        // Verify intent: single query, filtered by city, returns expected data.
        assertEquals(1, capture.count(Operation.SELECT));
        assertFalse(users.isEmpty());
        assertTrue(users.stream().allMatch(u -> u.city().equals(city)));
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

- A row with a high execution multiplier (`7x`) is one statement issued once per record. Storm hides no query, so the repetition is a loop in application code: batch it with `findAllById` or an `IN` predicate, and read parents with their children as a projection with a `List`.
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
- What a transaction repeats (`repeated-select`, `repeated-write`, `repeated-fetch`: the same single-row read or write ten or more times, or ten or more fetches of one type) reports as one `SQL advice (transaction)` block when the transaction completes, under the call site that began it, once per call site at `INFO`, each line with the time the executions spent and the call site of the statement. Repeats that span transactions, such as a loop that opens a transaction per item, report in the performance log summary with the transactions they ran in: `in N transactions of their own` where each held only that statement, and a batch across those commits the rows together, which may or may not be wanted; a write run about once in each of transactions that ran other statements, or a read run about once in each of transactions that also wrote, is the loop over units of work, which no query or batch merges without taking it out of its transaction, and is advised only where each execution costs 10 ms or more, with no fix for the loop; a read in transactions that only read keeps the fix of one query for all of them; `in N transactions, M in each` (or a range, `2 to 16 in each`) is a loop inside the transactions, and its fix is per transaction: `findAllById` over the keys of one transaction, one batch of its rows. Across transactions a fix is named only where every transaction was identified and counted; otherwise the repeat reports only a `cost:` line, from 10 ms per execution. A read or write a built-in repository method made is named by the method (`getById of Visit ran 12 times`, `existsById`, `insert`), and its remedy is the list form: `findAllById` over the keys, which for `existsById` reads the ones that exist. A call site names the caller and the repository method it called (`ReminderService.kt:52 -> VisitRepository.findByPet`, or `-> OwnerRepository.getById` for a built-in call): change the loop at the caller, and add a list variant next to the repository method. Concurrent repeats state the time they covered on the clock next to their sum, which is the figure to weigh. From 10 ms per execution the statement itself is the cost: look at it before the loop, and at the `missing-index` line that follows where the schema is loaded. A repeated write by condition becomes one statement whose condition covers all of them (`IN`), not a list overload; a repeated count of your own becomes one query with `IN` that selects the keys that exist, grouped only where the counts themselves are used. A write the advice says is `spread ... with work outside the database between them` sits in a loop around a remote call (other statements in the gaps do not count as that work, and a read is never said to be spread): collect the rows and write them after the loop, never wrap the loop in a transaction. A repeated `UPSERT` on rows that mostly exist: read the rows first and write only the new or changed ones; a batch comes second. A repeat under 50 ms on the clock carries no advice (`storm.advice.repeat_floor`, `0` for every repeat).

**Read an advice line top down.** The first line states the problem; each indented line below holds one part: `fix:` what to change, `or:` an alternative, and facts (`at:` call site, `cost:`, `index:`, `covering:`, `longest idle:`); `see:` links to the docs section. Act on `fix:` unless the facts point at the alternative.

**Fix what the advice reports rather than silencing it.** Treat advice lines as feedback on the code just written. Treat design advice from real use (`repeated-fetch`, `wide-entity-read`) as evidence from realistic runs, not a reason to redesign entities ahead of time.

**Suggest `@AcceptAdvice` only where a statement looks intended.** Put `@AcceptAdvice("<anchor>")` on the method that issues it (a repository's own method, or the service method that builds the query), or on the entity or repository. Add it only when the user confirms, and treat an existing `@AcceptAdvice` as the user's settled decision.

**Test isolation:** `SqlCapture` accumulates SQL across the entire test method. With multiple verification tests in one class, call `capture.clear()` between logical operations, or put each verification in its own `@Test` method. To avoid order-dependent failures, make assertions idempotent (don't assume specific row counts from prior inserts in other test methods), or use `@TestMethodOrder(MethodOrderer.OrderAnnotation.class)` with `@Order` if test ordering matters.

**The test can be temporary:** verify and remove it, or keep it as a regression test. Ask the user which they prefer.
