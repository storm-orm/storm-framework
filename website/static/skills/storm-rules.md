## Storm ORM

This project uses the [Storm ORM framework](https://orm.st) for database access.
Storm is a modern SQL Template and ORM for Kotlin 2.0+ and Java 21+, built around
immutable data classes and records instead of proxied entities.

**These rules apply to code you change as well as to code you write.** When an edit touches an entity, a repository
method or a query, check all of it against them, not only the lines the edit is about, and fix what breaks one in the
same change.

### Load the Skill Before Writing Storm Code

The rules below are the ones that hold everywhere. The API itself is in the skills: the methods a repository inherits
(`find`, `findBy`, `getBy`, `findAll`, `exists`), the forms of a query, the annotations of an entity. **Before writing
or changing Storm code, load the skill for that kind of code and write from it.** Do this on your own, without being
asked, each time a task first touches that kind of code, also for a one-line method. Do not write Storm code from
memory or by copying the nearest code in the project: both miss the shorter form the skill names.

| Before you write or change | Load |
|---|---|
| An entity or a field of one | /storm-entity-kotlin or /storm-entity-java |
| A projection, a list of related rows, a DTO, or any class that holds what a read returns | /storm-projection-kotlin or /storm-projection-java |
| A repository, a repository method, a transaction or an entity callback | /storm-repository-kotlin or /storm-repository-java |
| A query: joins, predicates, ordering, paging, scrolling | /storm-query-kotlin or /storm-query-java |
| A SQL template, where the QueryBuilder cannot express the query | /storm-sql-kotlin or /storm-sql-java |
| A JSON column or JSON aggregation | /storm-json-kotlin or /storm-json-java |
| Serialization of entities for an API, a cache or a message | /storm-serialization-kotlin or /storm-serialization-java |
| A Flyway or Liquibase migration | /storm-migration |
| Build configuration, or a project with no Storm dependencies yet | /storm-setup |
| Anything the skills above leave open | /storm-docs, the full documentation |

A task that touches several kinds loads each: a new table is the migration, the entity and the repository skill, and a page that shows owners with their pets is the projection and the repository skill. When
the user asks about a Storm topic, answer from the skill and name it.

### Storm Annotations and API

Storm can run on top of JPA, but when generating code, always use Storm's own annotations and JDBC-based API:
- Use `@PK`, not `@Id` or `@GeneratedValue`
- Use `@FK`, not `@ManyToOne` or `@JoinColumn`
- Use `@DbTable`, not `@Table` or `@Entity`
- Use `@DbColumn`, not `@Column`
- Use `@UK`, not `@UniqueConstraint`
- Use `@Version` from `st.orm`, not from `jakarta.persistence`
- Use `@EntityCallbacks(AuditCallback::class)` with an `EntityCallback` implementation, not `@EntityListeners`, `@PrePersist`, `@PreUpdate` or `@PreRemove`; the hooks live in the callback class, never as methods on the entity
- Use `DataSource.orm` or `ORMTemplate.of(dataSource)`, not `EntityManager`
- Do not add `jakarta.persistence-api`, Hibernate, or any JPA implementation unless the project already uses them

Storm works directly with JDBC `DataSource`. There is no persistence context, no session, no lazy proxy objects.

### Framework Detection

Detect the framework from the build file and existing dependencies before suggesting dependencies, patterns, or configuration:

- **Spring Boot**: build file contains `storm-kotlin-spring-boot-starter`, `storm-spring-boot-starter`, `spring-boot-starter`, or `@SpringBootApplication` in the codebase.
- **Ktor**: build file contains `storm-ktor`, `ktor-server-core`, or `io.ktor` dependencies.
- **Standalone**: neither Spring Boot nor Ktor detected. The project uses Storm directly with `ORMTemplate.of(dataSource)`.

The setup and repository skills named above carry the per-framework entry points, transaction placement, and configuration.

### References, Not Ids

This is the default. Where the developer says otherwise, or the code they own already passes ids by design, follow that.

- **Refer to a row with `Ref<T>`, never with its raw id.** Wherever code passes, returns, stores or maps a reference to a row (parameters, return values, map keys, set members, lists of rows to act on), use `Ref<City>`, not an `Int`, `Long`, `UUID` or `String` id.
  - A `Ref` is type-safe: a `Ref<City>` cannot be passed where a `Ref<Owner>` is expected, while a bare `Long` fits anywhere.
  - It carries the type and the primary key, loads nothing until `fetch()`, and compares by type and key, so it is a correct map key and set member.
- **Create a `Ref` from what you have, once, at the boundary.** Pass the `Ref` inward from there.
  - From an entity: `city.ref()` in Kotlin (`import st.orm.template.ref`), `Ref.of(city)` in Java.
  - From an id where it enters the program (a path variable, a request field, a message): `refById<City>(id)` in Kotlin (`import st.orm.template.refById`), `Ref.of(City.class, id)` in Java.
- **Hand the `Ref` to Storm as is.** Repositories and queries take refs directly (`findByRef`, `getByRef`, `findAllByRef`, a foreign key field compared to a `Ref`), so never unwrap one into an id to query. Take a typed id with `entityId()` where an id must leave the program. How DTOs and other transfer types carry a reference is the developer's choice.

### One Entity per Table, One Projection for Its Lists

This is the default. Where the developer says otherwise, follow that.

- **Build the model in three steps.** First the entities, one per table. Then a projection of an entity, where a read needs another shape. Then a list in a projection, where a read needs the other side of a one-to-many or many-to-many relationship. Most tables stop at the first step.
- **One type per table.** A second entity, or a partial entity over some columns, for a table that already has one is discouraged, for reads and for writes. Add one only for a good reason, and state it. Writing a few columns is not one: the update builder does that through the table's own entity. One type per table keeps the model small: queries, repositories, `Ref`s and tests all work with the same type, and the table has one mapping to keep in step with its schema.
- **Read with the entity the table already has**, even where a screen or endpoint uses only a few of its columns. Every entity is checked against the design budget (10 joins and 96 columns beyond its own by default, configurable by the application, reported as design advice), so its read is already bounded.
- **Add at most one projection per entity for the lists that belong to it.** An entity describes a table and holds no lists; a projection of it describes what a read returns. Where reads need the children, as an order with its lines or an owner with the pets, declare `OwnerView` with `@ProjectionOf` next to the entity, and use it in every read that needs them. Build these projections from each other: `OwnerView` holds a `List<PetView>`, and a read of one pet uses the same `PetView`.
- **Name a projection after the entity and what it does with it**, never after a screen, an endpoint or a layer:

  | The projection reads | Name | Example |
  |---|---|---|
  | The entity as most readers want it, with the lists that belong to it | `<Entity>View` | `OwnerView` |
  | One thing more than other readers need | `<Entity>With<Addition>` | `CityWithOwners`, `PetWithOwner` |
  | Fewer columns, or a flat row with columns of related rows | `<Entity>Summary` | `OwnerSummary` |
  | A database view | The name of that view | `OwnerAddressView` for `owner_address_view` |
  | A query whose rows are no rows of an entity | What one row is | `DailyVisits` |

- **Choose the type of each relationship by what belongs to what, not by where the foreign key is.**
  - Children, which belong to this row: a list of their projection, `List<PetView>` in `OwnerView`, or of the entity where that holds its parent as a `Ref`. Only where almost every reader needs them and they stay few.
  - The parent, which this row belongs to: a `Ref` to the entity, `Ref<Owner>` in `PetView`. The entity itself only in a projection that no list holds. A list added later holds a summary with the `Ref`, and leaves that projection as it is.
  - A row that describes this one: the entity, `PetType` in `PetView`. `PetType` gets no list of its pets.
  - The other side of a many-to-many: a list of the entity, `List<Role>` in `UserView`.
- **Write a relationship through the entity that holds the foreign key, and only there.** Insert a `Pet` with its owner, insert a `UserRole` for a user and a role, and remove that row to end the link. A list in a projection only reads. A coupling entity has a constructor that takes the related entities and derives the key (/storm-entity-kotlin, /storm-entity-java).
- **One repository per entity.** Its methods return the entity or a projection of it: `select(OwnerView::class)` in `OwnerRepository`. Choose the repository by what the query starts from, and the type by what it returns: `select(OwnerView::class)` in `PetRepository` returns the owner of each pet, once per pet. A projection gets a repository of its own only when no entity maps its rows, as for a database view or a `@ProjectionQuery`.
- **Create any other projection only when performance counts or customization is required.** It takes its mapping from the entity, but it is one more type for the table, so it needs a reason. First look whether an existing class serves: a query can filter and sort by columns a projection leaves out, a list can be sorted or filtered where it is used, and `fetch` on a query for the entity resolves a `Ref`.
  - Customization: a read that needs a shape neither the entity nor `OwnerView` gives, such as a foreign key inlined that the entity holds as a `Ref`, or a flat row with columns of several tables.
  - Performance: evidence the entity's width is the cost. That is `wide-entity-read` advice under a slow statement, a performance log summary showing a read that maps many columns for a call that uses few, a hot path or a large result set the user names, or the user asking. Consider a `Ref` on the branch the read does not need first, which narrows every read of the entity at once.
- **Write a subset of columns through the same entity.** Neither case needs a partial entity.
  - Rows the transaction did not read take the update builder, which sets the named columns on the rows its conditions select: `pets.update { set(Pet_.owner, newOwner); where(Pet_.owner eq previousOwner) }` in Kotlin, `pets.update().set(Pet_.owner, newOwner).where(Pet_.owner, EQUALS, previousOwner)` in Java.
  - An entity the transaction read takes `update(entity)`, which writes only the columns that changed.
- **Other projections keep their purpose.** A projection over a database view or a `@ProjectionQuery`, and a plain data class or record for an aggregation or computed result, are not tables, so this rule does not apply to them.
- **Kinds of one thing with different fields are a sealed hierarchy**, one type per kind under a sealed interface, not one entity with nullable columns per kind; kinds that share every field are an enum column. A reference that can point at rows of unrelated tables, such as a comment on a post or a photo, is a polymorphic foreign key. A subtype of a single-table hierarchy is the entity of its kind, with its own repository. See the entity skill's **Polymorphism**.

### Related Writes

- **Writes that depend on each other run in one transaction.** A write to an entity whose foreign key references an entity the same unit of work just wrote (an owner and then its pet) goes in a `transaction { }` / `transaction(tx -> ...)` with that earlier write. Outside one, each commits on its own and a failure leaves the earlier row behind. The performance log reports the pattern as `writes-without-transaction` advice.

### Writing by Condition

- **`remove` and `update(entity)` take what you hold; `delete()` and `update()` builders take a condition.** `remove(entity)`, `removeById`, `removeByRef` and `update(entity)` act on entities, ids or refs the code already has. `delete()` and the `update()` builder find their rows by a condition and return a `QueryBuilder`, ending in `executeUpdate()`. There is no `delete(entity)`.
- **The builders require a condition.** An UPDATE or DELETE without a WHERE clause, semi-join or anti-join is refused unless `unsafe()` is called.
- **The update builder sets columns through the metamodel**: a value typed by the field, `null` for a nullable field (Java `setNull`), an entity or `Ref` for a foreign key, or a template computing one column (`set(Owner_.lastName) { "UPPER(${Owner_.lastName})" }`).
  - It refuses the primary key, `@Persist(updatable = false)` fields, the `@Version` field, paths into related tables and a field set twice.
  - Both the update and delete builders refuse a Joined Table entity, whose rows span two tables.
- **A lost update has two remedies, by its shape.** Neither goes on an entity no one edits concurrently.
  - A change computed from a column's current value (a counter, a stock level, a balance) is an `update()` builder with the computation in `set`, never a read, a change in code and `update(entity)` (see the repository skill).
  - An entity users edit through a form or a full-object update gets `@Version`, with the version sent to the client and back (see the entity skill).
- **The update builder increments `@Version`, fires no entity callbacks and evicts its type from the transaction's entity cache.**
  - An entity read before it ran still holds its old values. Re-read the entities it touched before writing them back: a full-row write of a stale copy puts the old values back over the columns it set (a versioned entity fails its optimistic lock check instead).
  - A column an audit callback stamps on update is `set` in the builder, since callbacks see only operations that carry an entity.

### Validation

Every rule has one authority and is checked there, once.

- **A product rule goes on the request type** (required, format, a limit stricter than the column), with the framework's input validator. Not on the entity.
- **An invariant goes in the record's constructor** (`init { require(...) }` in Kotlin, a compact constructor in Java). It runs on reads too, so it must hold for existing rows. A rule for writes alone goes in an `EntityCallback`.
- **Never restate a column limit in an annotation.** `validate(entity)` returns every value that does not fit its column and `validateOrThrow(entity)` throws them. Both use the schema loaded at startup. Call them where every problem should be shown at once; a write does not call them.
- **Never run an exists-query before an insert.** It races. Declare the constraint and insert.
- **Handle the answer as `IntegrityViolationException`**, matching the sealed `IntegrityViolation` record and the metamodel field: `e.violations(Owner_.telephone).any { it is Unique }`, never a vendor error code or message. Under the Spring starters it is the cause of a `DataIntegrityViolationException`.
- **A conflict with other rows (`Unique`, `ForeignKey`, `Referenced`) is a 409; a value that breaks its own rule is a 400; a null the database refused is a 500.** Spring MVC applies these without code; a handler is only for field errors in the body. Ktor: `install(StatusPages) { stormIntegrityViolations() }`.

### Query and Template Rules

- **Prefer the QueryBuilder and metamodel-based methods** for joins, where clauses, ordering, and pagination. Fall back to SQL templates only when the QueryBuilder cannot express the query.
- **Order, rank and group in the query, not in Java or Kotlin.** A repository method returns rows in the order and the shape its caller needs, and the statement does that work: `orderBy`/`orderByDescending` for an order, `orderFirst` for rows a condition puts first (an exact match before a partial one, see the query skill's **Search**), `groupBy` with a plain result record for a count or another aggregate, and a projection with `@ProjectionOf` and a `List` (the projection skill) for a parent with its children. A `sorted`/`sortedBy` after the read, a comparator ranking the list, or a `groupingBy`/`groupBy`/`associateBy` that counts or collects rows is work the query should have done. The one exception is a list that a projection holds: it is complete and in the order of its primary key, so the code that uses it puts it in another order.
  - The database orders with its indexes and returns only what `limit`, `page` or `scroll` asks for. A sort in code reads every row first, a `limit` before a sort in code returns the wrong rows, and keyset `scroll` and `Pageable` follow the query's order only.
  - Leave it in code only for a good reason, and state it: an order or grouping no column, `SqlFunction` or template can express, a result already in memory for another reason, or a shape one statement cannot give without a worse plan.
- **WHERE clauses stay with plain `where(...)`.** In Kotlin, compound AND/OR conditions stay there via infix `and`/`or`.
  - A join widens the query: from the join onward, `where`/`orderBy`/`groupBy`/`having` accept paths from any entity in the query, so joined-entity fields need no special form. Put joins before the clauses that reference them.
  - Use the builder form (Kotlin `whereBuilder { }`, Java `where(it -> ...)`) only for what a plain predicate cannot express: AND/OR grouping in Java, or EXISTS/NOT EXISTS and id/ref/record matching inside compound logic.
- **Filter by a to-many relation with `semiJoin` or `antiJoin`, never with a join and `distinct`.** See the query skill's **Filtering by Related Rows**.
  - Rows *with* a matching related row (owners of a cat, a search over a row and its related rows) take `semiJoin`. Rows *without* one take `antiJoin`, with its condition on the join. A to-one relation takes a path.
  - A regular join is for when the related rows' columns belong in the result, the ordering or the grouping.
  - This holds whichever table the join is on: `on` names any table of the query, one the root reaches through a path included. A select of the root with `distinct` and an inner join that only filters is this pattern, also where a comment calls the `distinct` required.
  - Two to-many hops chain two semi-joins, never two joins and `distinct`: `on` names a semi-joined table, or the table a semi-joined link row points at.
- **Write template expressions as lambdas** (`{ "..." }`) in Kotlin, or `sql("...")` in Java. When a template is needed as a value, write `sql { "..." }` in Kotlin; a template used inside another template becomes part of it.
- **Reference columns through the metamodel** (`User_.email`), including inside templates, rather than hardcoding column names.
- **Prefer the reified form unless it needs `_`.** Never write `_` placeholders.
  - In Kotlin, write a type argument (`.innerJoin<X>().on<Y>()`, `subquery<X>()`, `selectFrom<X>()`, `resultList<T>()`, `orm.repository<UserRepository>()`) unless the call would need `_` for the remaining type arguments; then use the class literal.
  - A join and its `on` use the same form: `.innerJoin<X>().on<Y>()`, and a join named by class, such as an aliased `join(JoinType.inner(), Order::class, "recent")`, takes `.on(User::class)`.
  - Look repositories up by class (`orm.entity(User::class)`, which infers the ID type) and select a different result type by class (`users.select(City::class)`, `users.select(CityCount::class) { template }`).
- **A result flow or stream is consume-only while it has rows left.** Details in /storm-query-kotlin and /storm-query-java under "Flows and the Connection" / "Streams and the Connection".
  - `resultFlow` / `getResultStream()` is one open statement. Inside a transaction, a query, a `Ref.fetch()` or a write from the loop throws, on every database. So does a batched write fed by that flow or stream once a batch runs while rows remain.
  - A loop that needs the database iterates with `windows(size)`: keyset windows over the primary key, one closed statement per window, the connection free in between, one batched write per window. Row by row, use `windows(size).rows()` in Kotlin and `windows(size).flatMap(Slice::stream)` in Java.
  - A Kotlin `resultFlow` is cold: building it runs nothing, so flows may be built ahead and collected in turn, and each collection runs the query again.
