import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

# Storm vs Other Frameworks

There is no universally "best" database framework. Each has strengths suited to different situations, team preferences, and project requirements. Teams approach data access differently, including using frameworks at various abstraction levels or even plain SQL. This page provides a comparison to help you evaluate whether Storm fits your needs, particularly if you value explicit and predictable behavior and fast development. We encourage you to explore the linked documentation for each framework and form your own conclusions.

## Feature Comparison

The following tables provide a side-by-side comparison of concrete features across all frameworks discussed on this page. "Yes" and "No" indicate built-in support; "Manual" means the feature is achievable but requires explicit effort from the developer.

_All comparisons on this page last reviewed 2026-12-30, for Storm 1.18.0 against: Hibernate ORM 7.4.18, Spring Data JPA 4.2.1, MyBatis 3.6.0, jOOQ 3.21.10, JDBI 3.56.0, Jimmer 0.12.7, Exposed 1.6.2, and Ktorm 4.2.1._

### Entity & Data Modeling

| Feature | Storm | JPA | Spring Data | MyBatis | jOOQ | JDBI | Jimmer | Exposed | Ktorm |
|---------|-------|-----|-------------|---------|------|------|--------|---------|-------|
| Lines per entity<sup>1</sup> | 4 to 8 | 10 to 36<sup>2</sup> | Via JPA | Class and SQL | Generated | Class and SQL | 6 to 14 | 5 to 17 | 4 to 17 |
| Immutable entities | Yes | No<sup>3</sup> | No<sup>3</sup> | Yes | Optional (generated POJOs) | Yes | Yes | DSL; read-only in the DAO | Optional<sup>4</sup> |
| State between calls | Entity cache per transaction | Persistence context<sup>5</sup> | Via JPA | Local cache per session | None; records track their changes | None | None | Entity cache per transaction (DAO) | Changes tracked per entity |
| Polymorphism | Yes<sup>6</sup> | Yes | Via JPA | Discriminator (reads) | Manual | Manual | Yes<sup>7</sup> | No | No |
| Automatic relationships | Yes | Yes<sup>8</sup> | Via JPA | No | Foreign-key paths | No | Yes | DAO only | To-one only |
| Lifecycle callbacks | Yes | Yes | Via JPA | No | Yes | No | Yes | DAO only | No |

<sup>1</sup> Counted on the tables of the side-by-side on the [comparison page](https://orm.st/comparison), without blank lines and with the table definition where a library has one.

<sup>2</sup> 8 to 26 with Lombok, 8 to 18 in Kotlin.

<sup>3</sup> Java records work as embeddables, id classes and query results, not as entities. Hibernate's `@Immutable` makes an entity read-only; the class itself stays mutable.

<sup>4</sup> Ktorm recommends mutable entity interfaces. Data classes work too, without references to other entities and without change tracking.

<sup>5</sup> Hibernate's `StatelessSession` works without a persistence context.

<sup>6</sup> Storm supports Single-Table, Joined Table, and Polymorphic FK strategies using sealed types. JPA additionally supports Table-per-Class and multi-level inheritance hierarchies.

<sup>7</sup> Jimmer supports single-table and joined inheritance, declared with `@Inheritance` and `@Discriminator` on the root entity. Joined inheritance can have multiple levels.

<sup>8</sup> JPA relationships are runtime-managed via proxies or bytecode enhancement.

### Querying & Data Access

| Feature | Storm | JPA | Spring Data | MyBatis | jOOQ | JDBI | Jimmer | Exposed | Ktorm |
|---------|-------|-----|-------------|---------|------|------|--------|---------|-------|
| Type-safe queries | Yes | Criteria; checked HQL<sup>9</sup> | Specifications, Querydsl | MyBatis Dynamic SQL | Yes | No | Yes | Yes | Yes |
| SQL / SQL templates | Yes<sup>10</sup> | Native queries | `@NativeQuery` | XML/Ann | Yes | Yes | Native<sup>11</sup> | exec() | Raw JDBC |
| N+1 prevention | Yes | Manual | Manual | Manual | Manual | Manual | Yes | Manual | To-one only |
| Parents with lists of children | `@ProjectionOf` | Fetch join, batch fetching | Via JPA | Nested result maps | `MULTISET` | Row reducers | Fetchers | Eager loading (DAO) | Manual |
| Query across relations | Implicit joins | Implicit joins (HQL), Criteria | Derived/JPQL | Manual SQL | Path joins | Manual SQL | Implicit joins | Joins, `ON` from the foreign key | Reference tables |
| Lazy loading | Refs | Yes | Yes | Nested selects (opt-in) | No | No | Fetchers | DAO only | No |
| Keyset scrolling | Yes | Hibernate (incubating) | Yes | No | Yes | No | No | Batches only | No |
| JSON columns | Module | Yes<sup>12</sup> | Via JPA | Manual | Yes | Module | Yes | Module | Module |
| JSON aggregation | SQL function into a typed collection | HQL functions<sup>13</sup> | Via JPA | Manual | Yes | SQL function, read with the JSON module | No | No | No |

<sup>9</sup> Hibernate Processor and the Query Validator check HQL at compile time.

<sup>10</sup> Storm's compiler plugins turn each value in a template into a bind variable and check the quotes, parentheses and comments of its SQL.

<sup>11</sup> Jimmer has no SQL template engine, but native SQL fragments can be embedded in its type-safe DSL via `sql(...)`.

<sup>12</sup> Hibernate 6.0+; older versions need a third-party library or custom `AttributeConverter`.

<sup>13</sup> Incubating in Hibernate 7, and enabled with a setting.

### Writes & Transactions

| Feature | Storm | JPA | Spring Data | MyBatis | jOOQ | JDBI | Jimmer | Exposed | Ktorm |
|---------|-------|-----|-------------|---------|------|------|--------|---------|-------|
| Cascade persist | Write sets<sup>14</sup> | Yes | Yes | No | No | No | Yes | No | No |
| Columns an update writes | Changed<sup>15</sup> | All; changed with `@DynamicUpdate` | Via JPA | Hand-written | Assigned | Hand-written | Assigned | Changed (DAO), assigned (DSL) | Changed or assigned |
| Upsert | Yes | Hibernate | Via Hibernate | Hand-written | Yes | Hand-written | Yes | DSL | PostgreSQL, MySQL, SQLite |
| Programmatic and declarative transactions | Yes | Yes | Yes | Yes | Yes | Yes | Yes | Yes<sup>16</sup> | Yes |
| Rerun after a deadlock or serialization failure | `retries`<sup>17</sup> | No | Via Spring | No | No | `SerializableTransactionRunner` | No | `maxAttempts` | No |
| Database violation reported as | Typed, with fields<sup>18</sup> | Exception with constraint name and kind (Hibernate) | Spring data access types | Wrapped driver exception | Integrity exception with SQL state | Wrapped driver exception | Typed, with path and fields | Wrapped driver exception | Driver exception |

<sup>14</sup> Storm persists entity graphs through [write sets](write-sets.md): dependency-ordered, mixed-type batch writes with generated-key propagation, declared explicitly at the call site (`orm.writeSet()`) rather than configured on the mapping.

<sup>15</sup> Compared with the row that the transaction read. A row that it did not read is [written in full](dirty-checking.md).

<sup>16</sup> Exposed requires `transaction {}` blocks natively, but supports declarative `@Transactional` via its Spring integration module.

<sup>17</sup> Storm reruns a block after a deadlock or a serialization failure, when `retries` is set. Exposed reruns it after any `SQLException`, with three attempts by default. JDBI's runner reruns after a serialization failure. Spring's `@Retryable` can rerun a `@Transactional` method of any library that takes part in Spring's transactions.

<sup>18</sup> Storm reads column limits from the database schema for `validate`. A library that checks limits before the write declares them itself: on the entity, in a table definition, or in generated code.

### Runtime & Ecosystem

| Feature | Storm | JPA | Spring Data | MyBatis | jOOQ | JDBI | Jimmer | Exposed | Ktorm |
|---------|-------|-----|-------------|---------|------|------|--------|---------|-------|
| Schema validation | Yes | Yes | Via JPA | No | N/A<sup>19</sup> | No | Yes (opt-in) | Yes | No |
| Query diagnostics | Slow query log, [advice](advice.md), statement totals per call | Slow query log, statistics | Via JPA | Statement log | Repeated and duplicate statements (opt-in) | Statement log, JFR, OpenTelemetry | Statement log | Slow query log, statement counts | Statement log |
| Java support | Yes (21+) | Yes | Yes | Yes | Yes | Yes | Yes | No | No |
| Kotlin support | First-class | Good | Good | Good | Good | Good | First-class | Native | Native |
| Coroutines | Yes | No | No | No | Module | Experimental | No | Yes | No |
| Spring integration | Yes | Yes | Native | Yes | Yes | Yes | Yes | Yes | Yes |
| Runtime mechanism | Codegen<sup>20</sup> | Bytecode | Bytecode | Reflection | Codegen | Reflection | Codegen | Kotlin objects, some reflection | Dynamic proxies |
| GraalVM native images | Native support<sup>21</sup> | Via Spring AOT / Quarkus | Via Spring AOT | Manual | Manual<sup>22</sup> | Experimental (GraalVM 25+) | Manual | Via Spring Boot | Manual |
| Community | New | Huge | Huge | Large | Medium | Medium | Small | Medium | Small |

<sup>19</sup> jOOQ generates code from the database schema, so schema validation is inherent in its code generation step.

<sup>20</sup> Storm uses codegen with reflection fallback.

<sup>21</sup> Storm ships its reachability metadata and registers entities and repositories from the compile-time type index, through Spring AOT hints on Spring Boot and through a built-in GraalVM feature elsewhere. See [GraalVM Native Images](graalvm.md).

<sup>22</sup> jOOQ's generated record classes need reflection configuration, which framework tooling or the tracing agent can produce.

---

## Storm vs JPA/Hibernate

JPA (typically implemented by Hibernate) is the most widely used persistence framework in the Java ecosystem. It provides a full object-relational mapping layer with managed entities and second-level caching. Storm takes a fundamentally different approach: entities are plain values with no managed state, and database interactions are explicit rather than implicit. This makes Storm simpler to reason about, at the cost of JPA's more automated features.

_Comparison reviewed against Hibernate ORM 7.4.18. Last reviewed: 2026-12-30._

| Aspect | Storm | JPA/Hibernate                            |
|--------|-------|------------------------------------------|
| **Entities** | Immutable records/data classes | Mutable classes with getters/setters     |
| **Polymorphism** | Sealed types (Single-Table, Joined, Polymorphic FK); STRING, INTEGER, CHAR discriminators | Class hierarchy (Single-Table, Joined, Table-per-Class); STRING, INTEGER, CHAR discriminators |
| **State** | Stateless; no persistence context | Managed entities                         |
| **Loading** | [One statement for the entity graph](relationships.md#statements-per-call), one more per list | Lazy loading common              |
| **Graph persistence** | Write sets: explicit, dependency-ordered, call-local | Cascade annotations on mappings |
| **N+1 Problem** | Prevented by design; requires explicit opt-in | Common pitfall; prevented per query with a fetch join, an entity graph or batch fetching |
| **Queries** | Type-safe DSL, SQL Templates | JPQL/HQL, Criteria API, native SQL; HQL checked at compile time with Hibernate Processor |
| **Updates** | The changed columns, by default | All columns; the changed ones with `@DynamicUpdate` |
| **Caching** | [Transaction-scoped entity cache](entity-cache.md) that follows the isolation level | First/second level cache                 |
| **Transactions** | Programmatic + `@Transactional` (Spring); JTA through Spring's `JtaTransactionManager` | Programmatic (`EntityTransaction`, `runInTransaction`), `@Transactional`, JTA, container-managed |
| **Schema Validation** | [At startup](validation.md) with Spring Boot and Ktor, programmatic elsewhere | At startup (`hbm2ddl.auto=validate`) or programmatic (`SchemaManager.validate()`) |
| **Learning Curve** | Gentle; SQL-like | Steep; many concepts                     |
| **Runtime mechanism** | Plain objects; generated code builds them from the rows | Proxies, bytecode enhancement            |

**Polymorphism differences.** Storm and JPA overlap on Single-Table and Joined Table, but diverge beyond that. Storm adds [Polymorphic FK](polymorphism.md#polymorphic-foreign-keys), a two-column foreign key (type + id) that references independent tables with no shared base. This has no JPA equivalent (Hibernate offers the non-standard `@Any` annotation for a similar purpose). JPA adds Table-per-Class (optional in the specification, supported by Hibernate), which duplicates all fields into per-subtype tables and queries the base type via `UNION ALL`, and multi-level inheritance (e.g., `Animal` → `Pet` → `Cat`). Storm intentionally limits hierarchies to a single sealed level, which covers the vast majority of real-world use cases while keeping SQL generation predictable.

### When to Choose Storm

- You want predictable, explicit database behavior
- You want concise entity definitions with minimal boilerplate
- N+1 queries have been a recurring problem
- You prefer immutable data structures
- You value simplicity over complexity
- You want a lightweight, minimal dependency footprint
- You're using Kotlin and want idiomatic APIs

### When to Choose JPA/Hibernate

- You rely on second-level caching
- You have complex multi-level inheritance hierarchies (Storm supports [single-level sealed type polymorphism](polymorphism.md))
- You have an existing JPA codebase to maintain
- You need JPA compliance for vendor reasons
- You want access to a large community and extensive resources

## Storm vs Spring Data JPA

Spring Data JPA wraps JPA with a repository abstraction that derives query implementations from method names. It reduces boilerplate and keeps JPA's runtime model (proxies, managed state, lazy loading). Storm's Spring integration provides similar repository convenience with explicit query bodies instead of naming conventions.

_Comparison reviewed against Spring Data JPA 4.2.1. Last reviewed: 2026-12-30._

| Aspect | Storm | Spring Data JPA |
|--------|-------|-----------------|
| **Foundation** | Custom ORM | JPA/Hibernate |
| **Polymorphism** | Sealed types (Single-Table, Joined, Polymorphic FK) | Via JPA |
| **Repositories** | Interface with default methods | Interface with derived methods, `@Query`, Specifications, Querydsl, Query by Example |
| **Query Methods** | Explicit DSL in method body | Derived from method names, `@Query`, `@NativeQuery` |
| **Entities** | Records/data classes | JPA entities |
| **State** | Stateless | Managed |
| **Transactions** | Programmatic + `@Transactional` (Spring) | `@Transactional` or `TransactionTemplate` (Spring-managed) |

### When to Choose Storm

- You want stateless, immutable entities with minimal boilerplate
- You prefer explicit query logic over naming conventions
- You want to avoid JPA's complexity
- You want a lightweight, minimal dependency footprint

### When to Choose Spring Data JPA

- You need JPA features (lazy loading, caching)
- You like query derivation from method names
- You're already invested in the JPA ecosystem

## Storm vs MyBatis

MyBatis is a SQL mapper that gives you full control over every query. You write SQL in XML files or annotations; columns map to properties by name, and result maps describe nested objects. Storm sits at a higher abstraction level, inferring SQL from entity definitions while still allowing raw SQL when needed. The trade-off is flexibility vs. automation: MyBatis itself does not generate SQL (its separate Generator and Dynamic SQL libraries can), while Storm handles the common cases and lets you drop to raw SQL for complex queries.

_Comparison reviewed against MyBatis 3.6.0. Last reviewed: 2026-12-30._

| Aspect | Storm | MyBatis |
|--------|-------|---------|
| **Approach** | Stateless ORM | SQL mapper |
| **Polymorphism** | Sealed types (Single-Table, Joined, Polymorphic FK) | `<discriminator>` in result maps, for reads |
| **SQL Definition** | Inferred from entities, SQL Templates (optional) | XML files or annotations |
| **Result Mapping** | Automatic from entity definitions | By column name; result maps for nested objects |
| **Entities** | Records/data classes with annotations | POJOs or records |
| **Relationships** | Automatic via `@FK` | Nested selects or joins, described in a result map |
| **Type Safety** | Compile-time checked | String SQL; a typed DSL with MyBatis Dynamic SQL |
| **N+1 Problem** | Prevented by design; requires explicit opt-in | Manual: nested results from one join |
| **Transactions** | Programmatic + `@Transactional` (Spring) | Manual or Spring `@Transactional` |
| **Dynamic SQL** | Kotlin/Java code | XML tags (`<if>`, `<foreach>`), or MyBatis Dynamic SQL |
| **Learning Curve** | Gentle; annotation-based | Moderate; XML knowledge helpful |

### When to Choose Storm

- You want automatic entity mapping without XML and minimal boilerplate
- You prefer type-safe queries over string SQL
- You want relationships handled automatically
- You value compile-time safety
- You're starting a new project without legacy SQL

### When to Choose MyBatis

- You have complex SQL that doesn't fit ORM patterns
- You need fine-grained control over every query
- You're working with legacy databases or stored procedures
- You need XML-based SQL externalization

## Storm vs jOOQ

jOOQ generates Java code from your database schema, providing a type-safe SQL DSL that mirrors the structure of your tables. Storm also treats the database schema as the source of truth, but instead of generating code from the schema, you write entity definitions that reflect it, and the metamodel is generated from those entities. Both frameworks provide compile-time type safety, but queries look very different. jOOQ excels at complex SQL (window functions, CTEs, recursive queries) where its DSL closely follows SQL syntax: you select the columns and write the conditions, and generated foreign-key paths can replace explicit joins. Storm queries are more concise: the metamodel and automatic join derivation from `@FK` annotations let you write queries that focus on what you want rather than how to join it. Storm excels at entity-oriented operations where automatic relationship handling and repository patterns reduce boilerplate.

_Comparison reviewed against jOOQ 3.21.10. Last reviewed: 2026-12-30._

| Aspect | Storm | jOOQ |
|--------|-------|------|
| **Approach** | Schema-reflective ORM | Schema-driven code generation |
| **Polymorphism** | Sealed types (Single-Table, Joined, Polymorphic FK) | Manual (via SQL DSL) |
| **Type Safety** | Metamodel from entities | Generated from schema |
| **Setup** | Define entities, code generation | Schema, code generation |
| **Entities** | Records/data classes with `Entity` | Generated records, POJOs, Java records or Kotlin data classes |
| **Query Style** | Repository + ORM DSL + SQL Templates | SQL-like DSL |
| **Query Verbosity** | Concise; columns and joins follow from the entity | SQL-shaped; explicit columns and conditions, path joins from foreign keys |
| **Relationships** | Automatic from `@FK` | Generated foreign-key paths; `MULTISET` for lists |
| **Transactions** | Programmatic + `@Transactional` (Spring) | Lambda API with nesting, or Spring `@Transactional` |
| **License** | Apache 2.0 | Apache 2.0; commercial for Oracle, SQL Server, Db2 and others |

### When to Choose Storm

- You prefer writing entity definitions that reflect the schema over generating code from it
- You want concise, type-safe queries with automatic join derivation
- You want automatic relationship handling
- You value convention over configuration
- You want an open-source license on every database, including Oracle and SQL Server

### When to Choose jOOQ

- You prefer pure SQL control
- You want native DSL support for advanced SQL features (window functions, CTEs)
- You want a thin layer over SQL with minimal runtime overhead

## Storm vs JDBI

JDBI is a lightweight SQL convenience library that sits just above JDBC. It handles parameter binding, result mapping, and connection management without imposing an object model. Storm provides more structure with entity definitions, automatic relationship loading, and a repository pattern. Choose JDBI when you want minimal abstraction and full SQL control; choose Storm when you want the framework to handle common patterns while still allowing raw SQL escape hatches.

_Comparison reviewed against JDBI 3.56.0. Last reviewed: 2026-12-30._

| Aspect | Storm | JDBI |
|--------|-------|------|
| **Level** | Stateless ORM | Low-level SQL mapping |
| **Polymorphism** | Sealed types (Single-Table, Joined, Polymorphic FK) | Manual |
| **Entities** | Data classes/records with annotations | Records, beans or data classes, mapped by column name |
| **Relationships** | Automatic via `@FK` | Joins with a row reducer |
| **Type Safety** | Metamodel DSL | String SQL |
| **Transactions** | Programmatic + `@Transactional` (Spring) | Lambda API, `@Transaction` annotation, or Spring |

### When to Choose Storm

- You want automatic entity mapping with concise entity definitions
- You need relationship handling
- You prefer type-safe queries over raw SQL

### When to Choose JDBI

- You want full SQL control
- You prefer minimal abstraction
- You have mostly complex queries that don't fit ORM patterns

## Storm vs Jimmer

Jimmer is a modern Kotlin and Java ORM that, like Storm, is built on immutable entities and a stateless model with no persistence context, and it eliminates the N+1 problem by design. The two frameworks share a great deal of philosophy, and differ in how a type and a query are written. In Jimmer, entities are interfaces that you create and copy through generated drafts, a property that was not fetched throws when you read it, and a query that loads related objects names them in an object fetcher. That fetcher, together with Jimmer's dedicated DTO language, is a genuine strength for shape-controlled API responses. In Storm, an entity is a plain data class whose foreign keys are part of the query, and another shape is another data class, a [projection](projections.md).

_Comparison reviewed against Jimmer 0.12.7. Last reviewed: 2026-12-30._

Defining an entity:

```kotlin
// Jimmer
@Entity
interface Book {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long
    val name: String
    val price: BigDecimal

    @ManyToOne
    val store: BookStore?
}

// Storm
data class Book(
    @PK val id: Long = 0,
    val name: String,
    val price: BigDecimal,
    @FK val store: BookStore?
) : Entity<Long>
```

Loading a book together with its store:

```kotlin
// Jimmer: the fetcher names what to load; by default the store comes with a second, batched query
val manningBooks = sqlClient.createQuery(Book::class) {
    where(table.store.name eq "Manning")
    select(table.fetchBy {
        allScalarFields()
        store { allScalarFields() }
    })
}.execute()

// Storm: the store is loaded in the same query
val manningBooks = books.findAll(Book_.store.name eq "Manning")
```

| Aspect | Storm | Jimmer |
|--------|-------|--------|
| **Entities** | Immutable data classes, constructed directly | Immutable interfaces, constructed and copied via generated drafts |
| **Foreign-key id** | `book.store?.id`, always available | `book.store?.id`, when the query fetched the reference; `@IdView` can add a `storeId` property |
| **Simple query** | `findAll(Book_.store.name eq "...")` | `createQuery { where(...); select(table.fetchBy { ... }) }.execute()`, or `findAll(fetcher) { where(...) }` |
| **Result shaping** | `@ProjectionOf` shapes an entity in a data class, with nested lists; a SQL template fills any data class | Object fetchers and a dedicated `.dto` language |
| **Polymorphism** | Sealed types (Single-Table, Joined, Polymorphic FK) | Single-Table and Joined, with multiple levels |
| **N+1 Problem** | Prevented via a single joined query, and one statement per list of a projection | Prevented via batched separate queries; a to-one reference can join the main query (`JOIN_ALWAYS`) |
| **State** | Stateless; no persistence context | Stateless; no persistence context |
| **Caching** | Transaction-scoped identity cache | Multi-level cache with automatic invalidation |
| **Languages** | Kotlin + Java | Kotlin + Java |
| **License** | Apache 2.0 | Apache 2.0 |

### When to Choose Storm

- You want one-line queries, without a fetcher per query
- Your reads mostly map to entities and projections
- You prefer plain data classes over interfaces and generated drafts
- You want an entity and everything behind its foreign keys loaded in one statement by default

### When to Choose Jimmer

- You want GraphQL-style dynamic object fetching with precise shape control
- Its DTO language for typed, reusable projections fits your API contracts
- You rely on its multi-level caching with automatic invalidation
- You want to save arbitrary object graphs with its save command

---

## Kotlin-Only Frameworks

The following frameworks are Kotlin-only. Storm supports both Kotlin and Java.

## Storm vs Exposed

Exposed is JetBrains' official Kotlin database framework. It offers two APIs: a DSL that mirrors SQL syntax and a DAO layer for ORM-style access. Exposed defines tables as Kotlin objects rather than annotations on data classes. Storm and Exposed share the goal of idiomatic Kotlin database access but differ in entity design (DAO entities that extend a base class, usually mutable, vs. immutable data classes) and relationship loading strategy (Storm loads an entity graph in a single query; Exposed uses explicit joins with `ResultRow` mapping in the DSL, and lazy or eager relationship delegates in the DAO).

_Comparison reviewed against Exposed 1.6.2. Last reviewed: 2026-12-30._

| Aspect | Storm | Exposed |
| --- | --- | --- |
| **Language** | Kotlin + Java | Kotlin only |
| **Polymorphism** | Sealed types (Single-Table, Joined, Polymorphic FK) | No |
| **APIs** | Unified ORM + SQL Templates | DSL (SQL) + DAO (ORM) |
| **Table Definition** | Annotations on data classes | DSL objects (`object Users : Table()`) |
| **Entities (DAO)** | Immutable data classes (Kotlin) / records (Java) | Extend the `Entity` class; mutable by default, read-only with `ImmutableEntityClass` |
| **Relationships** | [One statement for the entity graph](relationships.md#statements-per-call), one more per list | DSL: explicit joins, with the `ON` clause derived from the foreign key; DAO: relationship delegates with lazy/eager loading options |
| **N+1 Problem** | Prevented by design; requires explicit opt-in | Possible with DAO; prevented per query with eager loading (`with`, `load`) or a join in the DSL |
| **Coroutines** | First-class from the start | Suspend transaction APIs (JDBC and R2DBC) |
| **Type Safety** | Metamodel DSL | Column references |
| **Transactions** | Optional, programmatic + declarative | `transaction {}` block, declarative via Spring module |
| **Retries** | `retries` per block, off by default; reruns after a deadlock or serialization failure | `maxAttempts`, 3 by default; reruns after any `SQLException` |

#### Transaction Propagation

Both Storm and Exposed use a `transaction { }` block for programmatic transaction management, but they differ significantly in propagation support.

Exposed's native API supports three behaviors: an inner block joins the outer transaction (the default), runs in a savepoint (with `useNestedTransactions = true`), or runs in an independent transaction (`inTopLevelTransaction`). For other propagation behaviors, Exposed relies on Spring's `@Transactional` through its Spring integration module.

Storm supports seven Spring-style transaction propagation modes natively in its `transaction { }` block, without requiring Spring. These behaviors are familiar from Spring's `@Transactional`; they are conventions from that world rather than SQL or JDBC standards:

| Propagation | Storm | Exposed |
|-------------|-------|---------|
| `REQUIRED` | Yes | Yes (default behavior) |
| `REQUIRES_NEW` | Yes | Yes (`inTopLevelTransaction`) |
| `NESTED` | Yes | Yes (`useNestedTransactions`) |
| `MANDATORY` | Yes | Via Spring |
| `SUPPORTS` | Yes | Via Spring |
| `NOT_SUPPORTED` | Yes | Via Spring |
| `NEVER` | Yes | Via Spring |

Both can write an audit log in a transaction of its own (`REQUIRES_NEW`). Storm's programmatic API also expresses defensive boundary enforcement (`MANDATORY`, `NEVER`) and non-transactional operations (`NOT_SUPPORTED`) directly in code, for which Exposed needs its Spring integration. See [Transactions](transactions.md) for details and examples of each propagation mode.

#### Transaction Callbacks

Both frameworks allow running logic after a transaction commits or rolls back, but the APIs differ significantly.

Storm provides `onCommit`, `onRollback` and `onCompletion` callbacks on the `Transaction` object. Callbacks accept suspend functions, execute in registration order, and are resilient to individual failures (remaining callbacks still run). When a callback is registered inside a joined scope (`REQUIRED`, `NESTED`), it is automatically deferred to the outermost physical transaction's commit or rollback, so it only fires when data is actually durable:

```kotlin
transaction {
    orders.insert(order)
    onCommit { emailService.sendConfirmation(order) }  // Fires after physical commit
}
```

Exposed uses a `StatementInterceptor` interface with lifecycle methods (`beforeCommit`, `afterCommit`, `beforeRollback`, `afterRollback`, among others) that is registered on the transaction via `registerInterceptor()`. Global interceptors can be registered via Java `ServiceLoader`. This approach is well suited for cross-cutting concerns that apply to many transactions:

```kotlin
transaction {
    // Exposed: register an interceptor
    registerInterceptor(object : StatementInterceptor {
        override fun afterCommit(transaction: Transaction) {
            emailService.sendConfirmation(order)
        }
    })
    OrderTable.insert { it[id] = order.id }
}
```

| Aspect | Storm | Exposed |
|--------|-------|---------|
| API style | Lambda (`onCommit { }`, `onRollback { }`, `onCompletion { }`) | Interface (`StatementInterceptor`) |
| Suspend callbacks | Yes (JDBC) | Suspend interceptors are R2DBC only (`SuspendStatementInterceptor`) |
| Nested transaction behavior | Deferred to outer physical commit | By default after the outer commit; with `useNestedTransactions` when the inner block ends, before the outer commit |
| Callback failure handling | Remaining callbacks still run; first error surfaced | The first exception skips the remaining `afterCommit` calls |
| Global interceptors | No | Yes (via `ServiceLoader`) |
| Additional hooks | No | `beforeCommit`, `beforeRollback`, `beforeExecution`, `afterExecution` |

The most significant difference is where callbacks bind with nested transactions. By default, an inner Exposed block shares the outer transaction, so `afterCommit` runs after the outer commit. With `useNestedTransactions` enabled, the inner block is a savepoint, and its `afterCommit` runs when that block ends, also if the outer transaction rolls back later. Storm explicitly defers joined and nested callbacks to the outer physical transaction, so a callback registered inside a nested scope only runs once that outer transaction is durably committed.

Storm's callback failure handling (remaining callbacks still execute when one fails) follows the same approach as Spring's `TransactionSynchronization`, where post-commit and post-completion callbacks are invoked independently. Since callbacks fire after the transaction outcome is final, there is nothing to undo, so Storm runs every registered callback and surfaces the first exception rather than skipping the rest.

Exposed's `StatementInterceptor` also provides hooks that Storm intentionally does not offer: `beforeCommit`, `beforeRollback`, and statement-level interceptors (`beforeExecution`, `afterExecution`). In Storm's stateless model, pre-commit logic belongs at the end of the `transaction { }` block itself, since there is no persistence context to flush or dirty state to reconcile before the commit. Statement-level observability is covered by Storm's [SQL loggers](sql-logging.md), which include a slow statement log, by [statement advice](advice.md) and by the `SqlCapture` test utility, rather than by a general interceptor mechanism.

#### Schema Migration

Exposed provides built-in schema management through `SchemaUtils` and `MigrationUtils`. You can create tables and generate migration statements programmatically:

```kotlin
transaction {
    SchemaUtils.create(UsersTable, OrdersTable)          // CREATE TABLE IF NOT EXISTS
    SchemaUtils.addMissingColumnsStatements(UsersTable)  // Returns ALTER TABLE ... without executing
    MigrationUtils.statementsRequiredForDatabaseMigration(UsersTable, OrdersTable)  // Returns all DDL, may include DROP
}
```

`MigrationUtils` comes with the migration modules for JDBC and R2DBC (`exposed-migration-jdbc` and `exposed-migration-r2dbc`). Gradle and Maven plugins generate migration scripts by comparing table definitions against the live database schema. Generated migrations must be reviewed and integrated into an execution workflow such as Flyway, Liquibase, or manual deployment; Exposed does not automatically apply generated migrations. See JetBrains' [migrations guide](https://www.jetbrains.com/help/exposed/migrations.html) for the full workflow.

Storm intentionally provides schema validation but no schema-generation or migration facilities. Schema management is expected to be handled externally using tools like Flyway, Liquibase, or plain SQL scripts. Storm's [schema validation](validation.md) feature can verify at startup that entity definitions match the database schema, catching mismatches early without modifying the schema itself.

### When to Choose Storm

- You need Kotlin and Java support
- You want concise, immutable entities without base class inheritance
- You prefer annotation-based entity definitions
- N+1 queries are a concern
- You want relationships loaded automatically
- You need all transaction propagation modes without Spring

### When to Choose Exposed

- You like the JetBrains ecosystem integration
- You prefer a SQL-oriented DSL for table definitions and queries
- You want an optional DAO API alongside the DSL
- You need R2DBC for reactive, non-blocking database access* (its DAO API on R2DBC is experimental since 1.6)
- You want built-in schema and migration tooling (`SchemaUtils`, `MigrationUtils`, the Gradle and Maven plugins)
- You value a mature Kotlin community and ecosystem

*Storm uses blocking JDBC, which can be executed efficiently on JVM virtual threads, rather than a non-blocking R2DBC driver.

## Storm vs Ktorm

Ktorm is a lightweight Kotlin ORM that uses entity interfaces and DSL-based table definitions. It requires no code generation, has minimal dependencies, and its sequence API joins referenced entities automatically. Storm differs primarily in its immutable data classes that hold their relationships, in projections with lists of children, and in its support for Java.

_Comparison reviewed against Ktorm 4.2.1. Last reviewed: 2026-12-30._

| Aspect | Storm | Ktorm |
| --- | --- | --- |
| **Language** | Kotlin + Java | Kotlin only |
| **Polymorphism** | Sealed types (Single-Table, Joined, Polymorphic FK) | No |
| **Entities** | Data classes with annotations | Interfaces extending `Entity` (recommended), or data classes |
| **Table Definition** | Annotations on data classes | DSL objects (`object Users : Table<User>`), or generated from annotated entities (KSP) |
| **Query Style** | ORM DSL + SQL Templates | Sequence API, DSL |
| **Relationships** | Automatic loading; lists through projections | References, left joined automatically; collections are manual |
| **N+1 Problem** | Prevented by design; requires explicit opt-in | Prevented for references; collections are manual |
| **Code Generation** | Optional metamodel | Optional (KSP) |
| **Immutability** | Immutable data classes | Mutable entity interfaces; data classes without references |
| **Coroutines** | First-class support | No |
| **Transactions** | Programmatic + `@Transactional` (Spring) | `useTransaction {}` block, or `@Transactional` with its Spring support |

### When to Choose Storm

- You need Kotlin and Java support
- You want immutable entities that hold their relationships
- You want parents with their lists of children without manual mapping
- You want coroutine support, with transactions that follow the coroutine

### When to Choose Ktorm

- You like the Sequence API style
- You prefer DSL-based table definitions

## Summary

Storm is a newer framework, so community resources and third-party tutorials are still growing. The API should read familiarly if you know SQL and either Kotlin or modern Java.

Choose Storm if you value:
- **Simplicity** over complexity
- **Predictability** over magic
- **Immutability** over managed state
- **Explicit** over implicit behavior
- **Kotlin and modern Java** development with first-class support for both

Ready to try it? See the [Getting Started](getting-started.md) guide.

## Framework Links

- [Hibernate ORM](https://hibernate.org/orm/)
- [Spring Data JPA](https://spring.io/projects/spring-data-jpa)
- [MyBatis](https://mybatis.org/mybatis-3/)
- [jOOQ](https://www.jooq.org/)
- [JDBI](https://jdbi.org/)
- [Exposed](https://github.com/JetBrains/Exposed)
- [Ktorm](https://www.ktorm.org/)
- [Jimmer](https://github.com/babyfish-ct/jimmer)
