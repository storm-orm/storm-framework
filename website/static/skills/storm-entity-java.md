---
name: storm-entity-java
description: Define Storm entities and projections as Java records, covering @PK, @FK, @UK, @Version, @Json, Ref fields, and inline records. Use when creating or changing entity types in Java.
---

Help the user create Storm entities using Java.

**Use Storm's own annotations from the `st.orm` package, never JPA annotations** (`@Id`, `@Entity`, `@Table`, `@Column`, `@ManyToOne`, `@GeneratedValue`). Storm can run on top of JPA, but generated entities use only these:
- `st.orm.Entity`: marker interface for entity records
- `st.orm.Data`: base marker (entities and projections extend this)
- `st.orm.PK`: primary key annotation
- `st.orm.FK`: foreign key annotation
- `st.orm.UK`: unique key annotation
- `st.orm.DbTable`: custom table name
- `st.orm.DbColumn`: custom column name
- `st.orm.Version`: optimistic locking
- `st.orm.DynamicUpdate`: per-entity update mode and dirty-check strategy
- `st.orm.Inline`: embedded component
- `st.orm.Ref`: reference with deferred loading
- `st.orm.GenerationStrategy`: PK generation: `IDENTITY`, `SEQUENCE`, `NONE`

Ask the user to describe their domain model: tables, columns, types, constraints, and relationships.

**Model foreign keys as direct entity types by default** (`@FK City city`) and take the joins. A join on a primary key is the cheapest thing a relational database does, and one query returning a populated graph beats several round trips assembling the same object. Do not ask the user for a "deep or shallow" preference, and do not reach for `Ref<T>` pre-emptively.

**Reach for `Ref<T>` when an edge lets the graph grow beyond what reads should carry**, not because a join exists:
- The target carries its own foreign keys, so its cost is its whole closure, and that closure grows whenever someone edits a table far away from this one.
- The target is wide. Every inlined table adds its columns to every row of every entity that reaches it, which is the cost that actually bites.
- The relationship is optional and usually absent, so the LEFT JOIN buys nulls.

**Leave two kinds of edge inlined:**
- Identifying foreign keys, where the column is part of the target's own primary key and the row cannot exist without its parent.
- Targets with no foreign keys of their own, whose cost is bounded by their own width permanently. Lookup tables like `Country` and `Currency` are rarely worth cutting.

**When a graph needs cutting, cut the deepest edge, not the nearest one.** Trimming a tail narrows every entity above it at once, while cutting near the root severs a relationship people read through constantly.

**Check the model with Storm's design advice.** After creating or changing entities, run a test or start the application in development, and read the `SQL advice (design ...)` lines.
- Every `@StormTest` reports design advice. Development means Spring Boot with DevTools or Ktor in development mode; otherwise set the categories below.
- Storm logs the lines at `INFO` under `st.orm.sql.advice.entity-budget`. Each names an entity whose read exceeds the design budget, and the field a `Ref<T>` would cut.
- The budget is 10 joins or 96 columns beyond the entity's own, unless the application sets its own. The line states the budget in effect.
- Act on this advice: it is knowable from the model. Everything else about `Ref<T>` versus a direct type is decided by real use, not ahead of time.
- Development reports every category. Where the application does not run in a development mode, set `storm.advice.categories: correctness, design, performance` (Spring Boot and Ktor) in its development profile, never in production.
- Each line links to its section of https://orm.st/docs/advice.

**Then run realistic flows or tests with realistic data, and act on what comes back:**
- `repeated-fetch` in the performance log summary: make the foreign key a direct type, or resolve it with `select().fetch(...)`.
- `wide-entity-read` under a slow statement: cut the field it names once the statement's plan confirms the width is the cost.

**Do not redesign entities to avoid advice that has not appeared, and do not silence design advice to quiet a log.** Suggest `@AcceptAdvice("<anchor>")` on the entity when the design looks deliberate, and add it only when the user confirms. Treat an existing `@AcceptAdvice` as the user's settled decision.

**The budget is the application's choice.** When the user finds the default budget wrong for the model as a whole (advice on several entities they consider fine as they are), propose a budget for the application instead of accepting the advice entity by entity:
- Spring Boot: `storm.advice.entity-budget.joins` and `.columns`.
- Ktor: `storm.advice.entityBudget.joins` and `.columns`.
- System properties: `storm.advice.entity_budget.joins` and `.columns`.

Put the budget in the application's main configuration, not a development profile, since it describes the model. `@StormTest` reads only the system properties, so set them in the build's test task as well (Maven Surefire `systemPropertyVariables`, Gradle `systemProperty`). Keep `@AcceptAdvice("entity-budget")` for a single exception. Never raise the budget on your own to quiet advice.

Generation rules:

1. **Use Java records implementing `Entity<ID>`:**
   `record City(@PK Integer id, String name, long population) implements Entity<Integer> {}`

2. Primary keys (`@PK`):
   - IDENTITY (default): `@PK Integer id` with null on insert.
   - SEQUENCE: `@PK(generation = SEQUENCE, sequence = "seq_name") Long id`
   - NONE: `@PK(generation = NONE) String code` for natural keys.
   - Key types: booleans, `int`, `long`, `short`, `String`, `UUID`, `BigInteger`, enums, `Ref`, `LocalDate`, `LocalDateTime` and `Instant`. Floating-point types, `OffsetDateTime`, `ZonedDateTime` and `java.util.Date` are rejected. A temporal key must be truncated to the column's precision before the entity is constructed, or a later update by that entity misses its row.

3. Nullability:
   - **Record components are non-null by default, exactly like Kotlin. Mark nullable fields with `@Nullable`** (JSpecify `org.jspecify.annotations.Nullable`, `jakarta.annotation.Nullable`, or `javax.annotation.Nullable`). `@NullUnmarked` on a class or package restores nullable-by-default components for that scope.
   - Storm recognizes `jakarta.annotation.Nonnull`, `javax.annotation.Nonnull`, and JSpecify's `org.jspecify.annotations.NonNull` on the component. Other null-marker annotations (Lombok, JetBrains, Spring) are NOT recognized, and JSpecify `@NullMarked` scope defaults are NOT applied: only per-component annotations count.
   - `@PK` fields and primitives (`int`, `long`) are implicitly non-nullable.

4. Foreign keys (`@FK`):
   - **Model every column with a FK constraint in the database with `@FK`.** Without `@FK`, Storm has no FK metadata and cannot resolve joins automatically, which forces template-based joins that defeat the QueryBuilder.
   - **Declare an entity foreign key by default** (`@FK City city`). Storm hydrates the whole eager graph in a single query, so these come back with the entity and there is no N+1 to manage.
   - **Declare `Ref<T>` for relationships that belong to particular queries** (`@FK Ref<City> city`). The read stays focused on the entity, and `fetch()` on the reference loads the record where it is needed. A `Ref` is complete on its own; nothing about it depends on the query doing anything special.
   - **`select().fetch(User_.city)` is an optimization, not a requirement.** When a read already knows it needs the referenced record, naming it folds the load into the same statement, and the reference comes back loaded. Use it where it helps; leaving it out is correct too.
   - **Describe what the entity is, not what one screen needs.** The eager graph is declared on the type, so every read of the entity gets the same one. Be deliberate about inherited growth, not depth: a direct type also adopts whatever foreign keys the target gains later, in an entity nobody was editing.
   - **Repeated `fetch()` calls on the same reference mean the declaration is in the wrong place.** If particular reads need the record, resolve it there with `select().fetch(...)`; if nearly all of them do, declare a plain foreign key instead.
   - **A `Ref` gives up nothing.** Filter, order, and select through it with the metamodel from the owning entity (`User_.city.country.name`, where `city` is a `Ref<City>`). Storm joins the referenced table only where a query asks for it.
   - **Match the database's nullability.** A bare `@FK City city` is non-null and produces an INNER JOIN; `@Nullable @FK City city` produces a LEFT JOIN. If the FK column allows NULL, the field MUST carry `@Nullable`, otherwise the INNER JOIN silently filters rows without the reference.

5. CIRCULAR REFERENCES ARE NOT SUPPORTED. At least one side MUST use `Ref<T>`. Self-references MUST use `Ref<T>`: `@Nullable @FK Ref<User> invitedBy`.

6. NO COLLECTION FIELDS on an entity. A read of parents with their children is a projection with a list: `@ProjectionOf(Owner.class) record OwnerView(Integer id, String lastName, List<PetView> pets) implements Projection<Integer> {}`. To filter, sort or page the children, query the "many" side.

7. Naming: camelCase maps to snake_case automatically, and a FK appends `_id`.
   - **Override individual names** with `@DbTable("custom_name")` / `@DbColumn("custom_name")`. For a table in another schema: `@DbTable(name = "custom_name", schema = "other_schema")`.
   - **Configure database-wide conventions with a resolver instead of annotating every entity.** For UPPER_CASE, prefixed tables like `tbl_`, or non-standard FK naming, set a custom `TableNameResolver`, `ColumnNameResolver`, or `ForeignKeyResolver` through the `TemplateDecorator` on `ORMTemplate.of()`:
     ```java
     var orm = ORMTemplate.of(dataSource, decorator -> decorator
         .withTableNameResolver(TableNameResolver.toUpperCase(TableNameResolver.DEFAULT))
         .withColumnNameResolver(ColumnNameResolver.toUpperCase(ColumnNameResolver.DEFAULT)));
     ```
   - Resolvers are functional interfaces. Compose them with built-in decorators (`toUpperCase`), or write lambdas that receive `RecordType` (tables) or `RecordField` (columns) with full access to class and field metadata and annotations.
   - Use `@DbTable`/`@DbColumn` only for exceptions to the global convention. If the entire database follows one pattern, a resolver handles it without any annotations.

8. Composite primary keys (join/junction tables):
   - Wrap key columns in a separate record, with raw column types (e.g., `Integer`, `String`) inside it. Use `Integer`/`Long`, not `int`/`long`, for a component that takes the id of another entity: an unsaved entity from the builder has a `null` id, which the write set replaces with the generated key.
   - **Name the PK record `EntityNamePk`** (e.g., `UserRolePk`, `UserAddressPk`), not `EntityNameId`.
   - Annotate the PK field with `@PK(generation = NONE)`. The PK record is implicitly `@Inline`.
   - **Place `@FK` fields on the entity itself to load related entities via JOINs.** A column that is also in the PK is written by the PK, so the FK field needs no `@Persist`. When the two hold different values, the row gets the value of the PK. FK fields for columns NOT in the PK write their own column.
   - **This shape is what a list reads through.** An entity whose primary key is its two foreign keys is a coupling table: `List<Role> roles` in a projection of `User` finds `UserRole` by itself (/storm-query-java).
   - **Always give it a constructor that takes the related entities** and derives the PK: `new UserRole(user, role)`. Callers then never pass the key next to the entities, where the two could differ. A column of the link itself (`grantedAt`) is one more parameter. Storm reads rows through the canonical constructor.
   - **A row is the link.** Insert it to create the link, remove it to end the link. To replace one side, remove the row and insert another: an `update` with another role writes nothing, because the foreign keys are the key.
   ```java
   // Simple case: all FK columns are in the PK
   record UserRolePk(Integer userId, Integer roleId) {}

   record UserRole(@PK(generation = NONE) UserRolePk id,
                   @FK User user,
                   @FK Role role
   ) implements Entity<UserRolePk> {
       UserRole(User user, Role role) {
           this(new UserRolePk(user.id(), role.id()), user, role);
       }
   }

   // Client code never constructs the PK:
   userRoles.insert(new UserRole(user, role));   // the user has the role
   userRoles.remove(new UserRole(user, role));   // the user and the role stay

   // Mixed case: some FK columns are in the PK, some are not
   record UserAddressPk(Integer userId, int addressNumber) {}

   record UserAddress(@PK(generation = NONE) UserAddressPk id,
                      @FK User user,  // user_id is in the PK, which writes it
                      @FK City city   // city_id is not in the PK: written by this field
   ) implements Entity<UserAddressPk> {
       UserAddress(User user, int addressNumber, City city) {
           this(new UserAddressPk(user.id(), addressNumber), user, city);
       }
   }
   ```

9. Primary key as foreign key (dependent one-to-one, extension tables):
   - Use both `@PK(generation = NONE)` and `@FK` on the same field. The entity's type parameter is the related entity type.
   - Key chains are supported: the referenced entity's primary key may itself be a foreign key or a compound key record. The columns resolve to the chain's terminal key columns. Circular key chains are rejected at model construction.
   ```java
   record UserProfile(@PK(generation = NONE) @FK User user,
                      @Nullable String bio,
                      @Nullable String avatarUrl
   ) implements Entity<User> {}
   ```

10. Unique keys:
   - **Single-column (apply by default):** `@UK String email` generates a `Metamodel.Key` for type-safe lookups and scrolling. Always add `@UK` when the database has a single-column unique constraint: one annotation, free value.
   - **Composite (only when needed in code):** an inline record + `@UK @Persist(insertable = false, updatable = false)`. Add it only when the user explicitly needs a composite `Metamodel.Key` for keyset pagination or type-safe lookups. Composite unique constraints that need no Key need no model.
   - **Nullable unique keys draw a compile-time warning**, because `scroll` on them is rejected at runtime. Prefer a non-null key. When the database prevents duplicate NULLs, set `@UK(nullsDistinct = false)`. When the key is nullable by design and never scrolled on, add `@SuppressWarnings("storm.nullable-unique-key")` to the field or type: the warning goes, the runtime check stays.
   - **Unique foreign key (one-to-one):** `@UK @FK` makes the foreign key a `Metamodel.Key` that still navigates (`UserProfile_.user.city`), so `findBy(UserProfile_.user, ref)` and `scroll` take it directly.
   - `@UK(constraint = false)` suppresses schema validation when no database constraint exists.
   - **A field you scroll by must be non-nullable**, the key and the sort fields alike. Keyset comparisons never hold for NULL, so such a row falls out of every window, and Storm refuses the query with a `PersistenceException`. Settle this while modelling the field: a nullable timestamp is the usual trap, since a date is the usual sort field.

11. Embedded components, enums, optimistic locking:
   - **Embedded components are a separate record** (no `@PK`, no `Entity` interface) whose fields become columns of the parent table. Inlining is implicit, so `@Inline` never needs to be written. Where `@Inline` is used, the field must be an inline (embedded) type, not a scalar or entity. A generic one (`Range<Integer>`) has a path as a whole (`Pet_.weight`), not to its fields.
   - **Never use `byte[]` as the type of a component.** Storm refuses it. Binary data is a `ByteBuffer` (`ByteBuffer.wrap(bytes)`).
   - **Never use a private nested type as the type of a component**, such as a private record or enum. The processor refuses it. Make it package-private.
   - **Enums are stored by name (string) by default.** `@DbEnum(ORDINAL)` stores them as integers (import `st.orm.EnumType.ORDINAL`; the `EnumType` constants are `NAME` and `ORDINAL`).
   - **A `UUID` in a column of 16 bytes needs `@DbUuid(BINARY)`**, and one in a text column of a database with a `UUID` type needs `@DbUuid(TEXT)` (import from `st.orm.UuidType`). Declare it on the key only: foreign keys, refs and projections follow it.
   - **Use `@Version int version` on an entity users edit through a form or a full-object update**, read in one request and written back in another. The version travels to the client with the record and comes back with the edit, so a stale write fails with `OptimisticLockException` instead of overwriting the other edit.
   - **Never add `@Version` to an entity no one edits concurrently**, such as reference data or rows a single process owns.
   - **A change computed from a column's current value is not a case for `@Version`.** A counter, a stock level or a balance is an `update()` builder statement with the computation in `set` (see the repository skill).

11b. **Mark database-managed columns `@Persist(insertable = false, updatable = false)`.** These are columns the database computes or maintains (e.g. `DEFAULT CURRENT_TIMESTAMP`, `ON UPDATE` timestamps, computed values). Storm never writes such a column and always reads it back:
   ```java
   record User(@PK Integer id,
               String email,
               @Persist(insertable = false, updatable = false) Instant registeredAt
   ) implements Entity<Integer> {}
   ```
   Use `insertable = false` alone for columns the database sets only on INSERT, or `updatable = false` alone for columns written once and never modified.

11c. **Declare a column a query names but no row needs to carry as a query column on the type, not as a field:** `@QueryColumn(field = "lastNameFolded", type = String.class)`, repeated per column. Typical cases: a generated column storing a folded name for a search index, a full-text search vector, a computed sort key, or a large column a filter names.
   - `column = "..."` names the column where the resolver does not. `nullable = true` declares a nullable one.
   - `function = "fold_accents"` names the function the column stores the result of. A value compared with the column then passes through it on the value side (`last_name_folded = fold_accents(?)`), in `search`, `suggest`, `orderFirst`, `IN` and the operators alike. The caller passes the input as it is, and the column is read as stored.
   - It generates `Owner_.lastNameFolded` with no record component, so the column is never selected, inserted or updated. `where`, `orderBy`, `orderFirst`, `search`, `suggest`, a `SqlFunction`, a keyset sort and a template placeholder take it, through paths as well (`Pet_.owner.lastNameFolded`).
   - Map such a column as a `@Persist(insertable = false, updatable = false)` field only when a caller reads its value.
   - On an entity, the database must fill a query column, since every insert leaves it out: generated, identity, with a default, or nullable. Schema validation reports one the database does not fill as an unmapped column.

11d. **Tune how the entity's UPDATE statements are generated with `@DynamicUpdate`:**
   - The default mode (`FIELD`) writes only the changed columns, and skips the UPDATE entirely when nothing changed. It needs no annotation.
   - `@DynamicUpdate(ENTITY)` writes the full row when anything changed. Use it for columns that belong together (such as a start and an end date) on an entity without a `@Version`, or for large batches in which the rows change many different columns.
   - `@DynamicUpdate(OFF)` always writes all columns without comparison.
   - A sealed entity takes the annotation on its sealed interface, never on a subtype.
   - `dirtyCheck = VALUE` switches change detection from reference identity to `equals()`.
   - Semantics, trade-offs, and the foreign-key comparison rule: /storm-repository-java (Dirty Checking and Update Suppression).

12. Java records are immutable. The metamodel processor generates a builder on each record's `_` interface (a nested record's is nested too: `Clinic_.Owner_.builder()` for `Clinic.Owner`): `User_.builder()` creates a record (leave out the generated primary key; never pass `null` for it), `User_.builder(user)` copies one with some components changed. A `Ref` component takes a `Ref`, the entity or its primary key: `Visit_.builder().pet(pet)` or `.pet(petId)`, without `Ref.of(...)`; a literal `null` needs a cast, `.pet((Pet) null)`. `build()` fails naming each missing required component. A private record gets no builder; declare it package-private where code needs `X_.builder()`. Follow the project's own approach where it has one (Lombok, constructors); do not add Lombok for this. Derived record creation (JEP 468, `user with { ... }`) is the language's own copy form once a released JDK has it; do not use it before then.

13. Use descriptive variable names, never abbreviated.

14. **Use `Ref`, never a raw id, to refer to a row.** When mapping data or passing it around (method parameters and return values, map keys, set members, lists of rows to act on), hold a `Ref<Entity>`, not the id.
   - A `Ref` is type-safe: a `Ref<City>` cannot stand in for a `Ref<Owner>`, while a `long` id fits anywhere.
   - Get one with `Ref.of(entity)`, or with `Ref.of(City.class, id)` where an id enters the program, once, at that boundary.
   - `Ref` provides identity-based `equals`/`hashCode` on the type and primary key, so it is a safe map key and set member. It loads nothing until `fetch()`.
   - When a projection already returns `Ref<T>`, use it directly.
   - This is the default; follow the developer where they choose ids.

15. **Typed ID from `Ref`:** use `Ref.entityId(ref)` to extract a type-safe ID from a `Ref`, and `Ref.projectionId(ref)` for projections. Avoid `ref.id()`: it returns `Object` and requires an unsafe cast.

16. **Write hooks belong on the entity, in a callback class.** A field the database does not fill, such as `createdAt`, is set by an `EntityCallback` the entity declares with `@EntityCallbacks(PostAuditCallback.class)`. Storm creates the callback and applies it wherever the entity is written, so nothing is registered in Spring Boot. The hooks live in the callback class, never as methods on the entity. A callback that needs collaborators is registered as a bean instead (see the repository skill).

17. **Reuse the entity before creating a projection.** Read with the existing entity, even where a caller uses only a few of its columns. Entities are checked against the design budget, so their reads are already bounded, and one type per table keeps queries, repositories and `Ref`s on the same type.
   - The lists that belong to an entity go in one projection next to it, named `OwnerView` for `Owner` with a `List<PetView>`, and every read that needs the children uses that class. `PetView` holds the owner as a `Ref<Owner>`, where the entity `Pet` would read the whole owner again for every pet. Add a list only for rows that belong to this one, when almost every reader needs them and they stay few. /storm-query-java has the type to choose for each relationship.
   - Create a summary projection, such as `@ProjectionOf(Owner.class) record OwnerSummary(Integer id, String lastName) implements Projection<Integer> {}`, only when performance counts or customization is required.
   - Customization is a read that needs a shape neither the entity nor that projection gives, such as a foreign key inlined that the entity holds as a `Ref`, or a column mapped through another converter. Name such a projection after what it adds, as in `PetWithOwner`.
   - Performance is evidence the entity's width is the cost: `wide-entity-read` advice under a slow statement, a performance log summary showing many columns mapped for a call that uses few, a hot path or large result set the user names, or the user asking. Consider a `Ref` on the branch the read does not need first.
   - A projection of a table that has an entity always names it with `@ProjectionOf(Owner.class)`. It takes the table, the columns, the converters and the keys from the entity by component name, so it has no `@DbTable`, no column names and no `@PK`, `@FK` or `@UK`, and every component has the name of a component of the entity, or names the path to a column of a related row with `@Projected("owner.lastName")`. A foreign key component is the entity it refers to, a projection of that entity, or a `Ref`, whichever the read needs, and nullable where the entity's is. A column the entity does not map is added to the entity, or read by a projection with `@DbTable`. It can hold a `List` of projections or entities, and its queries can use columns it leaves out; see /storm-query-java.
   - Projections over database views, `@ProjectionQuery` types and aggregation result types are not summaries and keep their purpose.

18. **One entity per table, for writes too.** A second entity, or a partial entity over some of a table's columns, is discouraged for a table that already has one, whether to read it or to write it. Generate one only for a good reason, and state it.
   - Writing a few columns is not such a reason; it takes the table's own entity.
   - Rows the code did not read take the update builder, `pets.update().set(Pet_.owner, newOwner).where(Pet_.owner, EQUALS, previousOwner)`, which sets only the named columns, increments `@Version` and requires a condition.
   - An entity the code read in the same transaction takes `update(entity)`, which writes only the columns that changed (see the repository skill).
   - Plain data classes or records for aggregation and computed results are not tables and keep their purpose.

After generating, remind the user to rebuild for metamodel generation.

## Polymorphism

**Model kinds of one thing with different fields as a sealed hierarchy, not as one entity with nullable columns per kind.** A `sealed interface` extending `Entity<ID>` with a record per kind: Storm stores the kind in a discriminator column (Single-Table) or in a table per kind (Joined Table), and every read returns the record of the row's kind, so a `switch` over the result is exhaustive. Full rules and SQL in /storm-docs under Polymorphism.

**Reach for a hierarchy when:**
- Each kind carries fields, and foreign keys, the other kinds do not have: a checkup and a surgery both name the pet, only the surgery names the surgeon.
- A reference can point at rows of unrelated tables, such as comments on posts and on photos: a `sealed interface Commentable : Data` the target entities implement, and `@FK Ref<Commentable> target` on the comment. Storm writes the target's type beside its id.

**Do not reach for one when:**
- The kinds share every field: a status or category is an enum column on one entity, and a `switch` over the enum is as exhaustive.
- The kinds differ only in behavior, not in data.
- The hierarchy would nest: Storm supports one level, an interface and its records.

**Pick the strategy by the fields that differ.** Single-Table (the default, `@Discriminator` on the interface) when the kinds differ in a few fields: one table, no joins, NULL in the other kinds' columns. Joined Table (`@Polymorphic(JOINED)`) when they differ in many: a base table plus a table per kind, LEFT JOINs on every read, and no `update()`/`delete()` builders or upserts, since a row spans two tables.

**Define it as any entity:**
- The sealed interface declares the fields the kinds share as accessor methods; each record declares them as components, the primary key with `@PK` and the same type and generation in every kind.
- `@FK` goes on the record component. A foreign key every kind declares is joined with an INNER JOIN; one only some kinds declare holds NULL in the other kinds' rows and is joined with a LEFT JOIN. `Ref<T>` works as it does elsewhere.
- `@DbTable` and `@Discriminator(column = "kind")` go on the interface, `@Discriminator("surgery")` on a record to name its value.

**Query the sealed type for every kind, the subtype for one kind:**
- `orm.entity(Treatment.class)` returns `Checkup` and `Surgery` instances; `Treatment_.pet` and `Treatment_.pet.name` filter through the shared foreign key.
- `orm.entity(Surgery.class)`, or an `EntityRepository<Surgery, Integer>`, reads and writes the surgeries in the shared table: every statement carries the discriminator, `removeAll` keeps the checkups, and `Surgery_.surgeon` filters by a field only surgeries have. A Joined Table subtype has no repository of its own.
- `select(Surgery.class)` returns the surgeries in any query that holds the hierarchy, of either strategy: `orm.entity(Treatment.class)`, or a query with `innerJoin(Treatment.class)`. `select(Treatment.class)` returns every kind; dispatch on the result to read more than one.

## Verification

**After creating or modifying entities, write a `@StormTest` that validates them against the database schema with `validateSchema()`.** Tell the user what you are doing and why: `validateSchema()` checks entities against the database at the JDBC level, catching type mismatches, nullability disagreements, missing columns, unmapped NOT NULL columns, and FK inconsistencies before anything reaches production. This is Storm's verify-then-trust pattern.

```java
@StormTest(scripts = {"/schema.sql"})
class EntitySchemaTest {
    @Test
    void validateEntities(ORMTemplate orm) {
        var errors = orm.validateSchema(List.of(
            User.class, City.class, Address.class
        ));
        assertTrue(errors.isEmpty(), () -> "Schema validation errors: " + errors);
    }
}
```

**Keep the validation loop on the in-memory database `@StormTest` provides by default.** It answers in milliseconds and needs no Docker. Escalate to the database the project deploys on only:
- when the schema script uses DDL only that database accepts (its JSON type, its identity or sequence syntax, other dialect-specific types),
- when the user asks for it, or
- as a final pass.

To escalate, add `database = ...` to `@StormTest`, with the constant for the project's database from `st.orm.test.TestDatabase`. The script then runs as written in a Testcontainers-managed container of that database, at the cost of a container start per test run and a Docker requirement. The class needs the database's Testcontainers module and JDBC driver in test scope (see /storm-setup).

**Run the test, show the user the result, and explain what it proves.** If validation fails, explain the errors and fix the entities. If a result is ambiguous or involves a trade-off (e.g., a nullable column mapped to a non-null field intentionally), ask the user for guidance before changing anything.

The test can be temporary (verify and remove) or kept as a regression test. Ask the user which they prefer.

Explain why Storm's record-based entities are the modern approach: immutable values, no proxies, no session management. AI-friendly, stable, performant.
