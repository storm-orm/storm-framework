# Projections

import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

## What Are Projections?

Projections are **read-only** data structures for the query side of your application. Like entities, they are plain Kotlin data classes or Java records with no proxies and no bytecode manipulation, so you get purpose-built read models without writing a DTO mapping layer by hand. Unlike entities, projections support only read operations: no insert, update, or remove.

A projection reads its rows from one of three places:

| Rows of | Declared with | Use it for |
|---|---|---|
| An entity | [`@ProjectionOf`](#projection-of-an-entity) | An entity's data in the shape a read needs: fewer columns, other relationships, a list of its children |
| A database view, or a table without an entity | [The class name, or `@DbTable`](#projection-of-a-database-view) | Views and materialized views that the database maintains |
| A query | [`@ProjectionQuery`](#projection-with-custom-sql) | Joins, aggregates and subqueries that you reuse |

```
┌─────────────────────────────────────────────────────────────────────┐
│                  Entity vs Projection                               │
├─────────────────────────────────────────────────────────────────────┤
│                                                                     │
│  Entity<ID>                          Projection<ID>                 │
│  ───────────                         ──────────────                 │
│  - Full CRUD operations              - Read-only operations         │
│  - Represents a database table       - Represents a view of data    │
│  - Primary key required              - Primary key optional         │
│  - Dirty checking supported          - No dirty checking needed     │
│                                                                     │
└─────────────────────────────────────────────────────────────────────┘
```

## When to Use Projections

**An entity's data in another shape:** Read a parent together with its children, read a foreign key inline that the entity holds as a `Ref`, or read a few columns of a wide entity for a list of many rows. The projection names the entity with `@ProjectionOf` and repeats nothing of its mapping.

Start with the entity itself where its own shape fits the read. Storm checks it against the [design budget](entity-design.md#the-budget), so its read is already bounded, and one type per table keeps the model small. Add a projection where a read needs a shape the entity cannot give, or where the [slow statement log](sql-logging.md#the-slow-statement-log) or the [performance log](sql-logging.md#the-performance-log) shows that the width of the entity matters.

**Database views:** Represent database views or materialized views as first-class types in your application.

**Complex reusable queries:** Use `@ProjectionQuery` to define projections backed by complex SQL involving joins, aggregations, or subqueries that you want to reuse across your application.

**Not for writes:** A projection is read-only, and a second entity mapping a table that already has one is a second mapping to keep in step with it. To write a few columns, use the table's own entity: rows you did not read take the [`update()` builder](queries.md#updating-rows-by-condition), which sets only the columns it names, and an entity you read in the same transaction takes `update(entity)`, with [`@DynamicUpdate(FIELD)`](dirty-checking.md) on the entity writing only the columns that changed.

For simple ad-hoc queries or one-off aggregations, prefer using a plain data class. Projections are best suited for reusable, view-like structures. See [SQL Templates](sql-templates.md) for details.

---

## Defining a Projection

A projection is a data class (Kotlin) or record (Java) that implements `Projection<ID>`, where `ID` is the type of the primary key.

### Projection of an Entity

`@ProjectionOf` names the entity a projection is a view of. The components choose what to read of it, by the names they have on the entity:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionOf(Owner::class)
data class OwnerView(
    @PK val id: Int,
    val firstName: String,
    val lastName: String,
    val telephone: String?
) : Projection<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionOf(Owner.class)
record OwnerView(@PK Integer id,
                 String firstName,
                 String lastName,
                 @Nullable String telephone
) implements Projection<Integer> {}
```

</TabItem>
</Tabs>

That is the whole declaration, and it gives you more than a subset of the columns:

- **One mapping.** The table, the column names, the converters and the type of the key come from the entity. Rename a column or add a converter there, and every projection of the entity follows.
- **Checked against the entity.** A component that does not fit the entity is an error: a misspelled name, another type, a foreign key the entity does not have. The compiler reports most mistakes, and the validation at startup finds the rest.
- **Relationships per read.** Each projection reads a foreign key as the entity it refers to, as [another projection](#projection-with-foreign-keys), or as a `Ref`, whatever the entity itself declares.
- **Lists of children.** A projection can hold the rows that refer to it, such as the pets of an owner, [over any number of levels](#projection-with-lists).
- **The queries of the entity.** A projection joins through the foreign keys of its entity, and a query can filter and sort by [columns the projection leaves out](#columns-the-projection-leaves-out).

#### Rules

- Every component, a [list](#projection-with-lists) apart, has the name of a component of the entity. A name the entity does not have is an error, so a misspelled component is found when the code is compiled. A projection that reads a column no entity maps names the table with [`@DbTable`](#mapping-to-custom-tables) instead.
- The primary key keeps the type it has on the entity. A projection may leave it out.
- An `@FK` component has the name of a foreign key of the entity. Its type is the entity that key refers to, a projection of it, or a `Ref`. It is nullable where the foreign key of the entity is.
- An inline record has the type it has on the entity.
- A component may select a conversion of its own with `@Convert` or `@Json`. It still reads the column of the entity.

[Record validation](validation.md#record-validation) checks every one of these rules, at startup. The metamodel processor reports a component that does not fit the entity earlier, as a compile error, where the declarations alone are enough to tell. It leaves the rest to the validation, such as a record that a converter of another module may map to a column.

#### Without a Repository

A projection of an entity that you only select needs no repository. It implements [`Data`](sql-templates.md#data-interface) instead of `Projection<ID>`, and leaves the primary key out if nothing uses it:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionOf(Owner::class)
data class OwnerFullName(val firstName: String, val lastName: String) : Data

val names: List<OwnerFullName> = orm.selectFrom(OwnerFullName::class).resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionOf(Owner.class)
record OwnerFullName(String firstName, String lastName) implements Data {}

List<OwnerFullName> names = orm.selectFrom(OwnerFullName.class).getResultList();
```

</TabItem>
</Tabs>

### Projection with Foreign Keys

A projection declares a foreign key with `@FK`, as an entity does. For a projection of an entity, the type of the component decides how much of the relationship this read brings along:

| Type of `owner` | Reads |
|---|---|
| `Owner` | The whole owner, with the relationships `Owner` declares |
| `OwnerView` | The columns of that projection |
| `Ref<Owner>` | The key alone, without a join |

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionOf(Pet::class)
data class PetView(
    @PK val id: Int,
    val name: String,
    @FK val owner: OwnerView  // The owner, read as another projection
) : Projection<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionOf(Pet.class)
record PetView(@PK Integer id,
               String name,
               @FK OwnerView owner  // The owner, read as another projection
) implements Projection<Integer> {}
```

</TabItem>
</Tabs>

Storm joins the owner into the same statement and reads the columns of `OwnerView`:

```sql
SELECT pv.id, pv.name, pv.owner_id, ov.first_name, ov.last_name, ov.telephone
FROM pet pv
INNER JOIN owner ov ON pv.owner_id = ov.id
```

The choice is independent of the entity. An entity that holds a foreign key as a `Ref` stays narrow for every other read, while a projection of it reads that relationship inline where it is needed.

Where the entity allows a pet without an owner, the projection does as well: `@FK val owner: OwnerView?` in Kotlin, `@Nullable @FK OwnerView owner` in Java. A foreign key that is not nullable is an `INNER JOIN`, which would leave out the pets without an owner, so a projection that requires what the entity does not is an error. To read only the pets with an owner, state it as a condition:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val pets = orm.projection(PetView::class).select()
    .where(PetView_.owner.isNotNull())
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<PetView> pets = orm.projection(PetView.class).select()
    .where(PetView_.owner, IS_NOT_NULL)
    .getResultList();
```

</TabItem>
</Tabs>

A projection of a view or a query declares its foreign keys in the same way, and refers to entities and projections alike.

### Projection with Lists

A `List` of projections holds the rows that refer to the projection. The projections declare the complete shape of the read, and the entities stay as they are: the foreign key between them is the one the child entity declares. What applies to an entity here applies to every [source](#other-sources) of a projection.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionOf(Owner::class)
data class OwnerView(
    @PK val id: Int,
    val firstName: String,
    val pets: List<PetView>
) : Projection<Int>

@ProjectionOf(Pet::class)
data class PetView(
    @PK val id: Int,
    val name: String,
    @FK val type: PetType,
    val visits: List<VisitDate>
) : Projection<Int>

@ProjectionOf(Visit::class)
data class VisitDate(val visitDate: LocalDate) : Data

val owners: Page<OwnerView> = orm.projection(OwnerView::class)
    .page(Pageable.ofSize(20).sortBy(OwnerView_.firstName))
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionOf(Owner.class)
record OwnerView(@PK Integer id,
                 String firstName,
                 List<PetView> pets
) implements Projection<Integer> {}

@ProjectionOf(Pet.class)
record PetView(@PK Integer id,
               String name,
               @FK PetType type,
               List<VisitDate> visits
) implements Projection<Integer> {}

@ProjectionOf(Visit.class)
record VisitDate(LocalDate visitDate) implements Data {}

Page<OwnerView> owners = orm.projection(OwnerView.class)
    .page(Pageable.ofSize(20).sortBy(OwnerView_.firstName));
```

</TabItem>
</Tabs>

An owner without pets is part of the result, with an empty list. A page holds twenty owners however many pets they have. The lists are unmodifiable, and nothing is read later: the result is complete when the call returns.

**Conditions.** A condition selects owners, and never shortens a list: an owner found by the name of one pet has all pets in the list. See [Columns the Projection Leaves Out](#columns-the-projection-leaves-out) for a query that filters by related rows.

**Order.** The owners keep the order of the query. The elements of a list are ordered by the primary key of their entity, also when the projection leaves that key out.

**Statements.** The owners are read by one statement, and each list by one more, for all rows at once: three statements here, however many owners, pets and visits there are. The number follows from the shape of the projection, apart from one more statement per list for each further 1,000 parents. A list can be read [in the statement of its parents](#joined-lists) instead.

**Snapshot.** Several statements at `READ COMMITTED` each see the data as it is when they run, so a pet that is added in between can show up under an owner that was read before it. Read in a `REPEATABLE_READ` transaction where all lists have to come from one snapshot.

**Which foreign key.** The child entity has exactly one `@FK` to the parent entity, as the entity or as a `Ref`. With none, or with more than one, the list is refused with a message that names the candidates.

**What a list holds.** The elements are projections with `@ProjectionOf`, which implement `Projection<ID>` or `Data`. An element needs its primary key only if it has a list itself, so `VisitDate` has none. A list of entities is refused: an entity brings every table it refers to, for every row of the list. A list that `@Json` maps is a column, as everywhere else.

**Which type.** The component is a `List`, as every result with more than one row is in Storm: its elements have an order, and two equal elements are two rows. A `Set`, a `Map`, an array or another collection of entities or projections is refused. Derive another shape from the list where you need it, for example with a computed property or a method of the class.

**What can have a list.** Only a projection with `@ProjectionOf` can. An entity is one row of its table, for reading and for writing, so a collection of entities or projections is refused on an entity, on an inline record, and on a projection that names no entity. A class that your own code fills holds any list you like.

`getResultStream()` and `resultFlow` are refused for a projection with lists, since a row is complete only when its lists are. Use a list, a page, or `windows(size)`, where each window is complete. Counts, existence checks and ref reads never read the lists.

#### Joined Lists

`@Joined` reads a list in the statement that reads the rows holding it, which saves the round trip to the database. The result is the same:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionOf(Owner::class)
data class OwnerView(
    @PK val id: Int,
    val firstName: String,
    @Joined val pets: List<PetView>
) : Projection<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionOf(Owner.class)
record OwnerView(@PK Integer id,
                 String firstName,
                 @Joined List<PetView> pets
) implements Projection<Integer> {}
```

</TabItem>
</Tabs>

**When to use it.** It suits a projection that is read a few rows at a time, such as one owner or a page of twenty, with short lists. The further away the database is, the more the saved round trip matters.

**When not to.** Every pet repeats the columns of its owner, so wide parents with long lists send the same data many times. To join the lists of hundreds of owners, the database can also decide to read the whole table of pets instead of using its index. Reads of many rows are faster without `@Joined`. Storm follows the annotation either way, and [advises](advice.md#joined-list) you when a statement with a joined list turns out to be slow.

**Which lists.** Each list decides for itself. With `@Joined` on `pets` alone, the visits are read by a second statement; with `@Joined` on `visits` as well, one statement reads everything. One list of a projection can be `@Joined`, because two would multiply each other's rows. The compiler reports a second one.

**Queries that cannot join.** A query whose rows cannot be joined to a list reads the list by a statement of its own, with the same result. That is a query that uses `distinct()` or `groupBy()`, joins a table explicitly, locks its rows, carries a hint, fetches a `Ref`, orders its rows by an expression instead of a column, or is written as a SQL template.

A projection with lists is read by itself or as the element of a list. Other types refer to it as `Ref`.

### Other Sources

The source of a projection does not have to be an entity. `@ProjectionOf` names any type that maps a table or a query by itself, and the same rules apply:

| Source | Reads |
|---|---|
| An `Entity` | its table |
| A `Projection` or a `Data` class | its table or database view |
| A `Projection` with `@ProjectionQuery` | the rows of the query |

A query that counts or sums can be the source of a list this way. Here every owner has the number of pets by type:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class PetCountPk(val ownerId: Int, val typeId: Int)

@ProjectionQuery("""
    SELECT owner_id, type_id, COUNT(*) AS pets
    FROM pet
    GROUP BY owner_id, type_id
""")
data class PetCount(
    @PK val id: PetCountPk,
    @FK val owner: Ref<Owner>,
    @FK val type: PetType,
    val pets: Int
) : Projection<PetCountPk>

@ProjectionOf(PetCount::class)
data class PetCountView(@FK val type: PetType, val pets: Int) : Data

@ProjectionOf(Owner::class)
data class OwnerPetCounts(
    @PK val id: Int,
    val firstName: String,
    val petCounts: List<PetCountView>
) : Projection<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
record PetCountPk(int ownerId, int typeId) {}

@ProjectionQuery("""
    SELECT owner_id, type_id, COUNT(*) AS pets
    FROM pet
    GROUP BY owner_id, type_id
    """)
record PetCount(@PK PetCountPk id,
                @FK Ref<Owner> owner,
                @FK PetType type,
                int pets
) implements Projection<PetCountPk> {}

@ProjectionOf(PetCount.class)
record PetCountView(@FK PetType type, int pets) implements Data {}

@ProjectionOf(Owner.class)
record OwnerPetCounts(@PK Integer id,
                      String firstName,
                      List<PetCountView> petCounts
) implements Projection<Integer> {}
```

</TabItem>
</Tabs>

- The source of the elements of a list has a primary key, which orders them, and so has the source of the projection that holds the list. Any other source may do without.
- A projection reads the rows of its source, so `@ProjectionOf` cannot be combined with `@DbTable` or `@ProjectionQuery`, and the source is not a type with `@ProjectionOf` itself.
- The source is a record or data class, not a sealed entity or one of its subtypes.
- A condition applies to the rows of the query, as for every projection with `@ProjectionQuery`. For a query with a window function or a `LIMIT`, the database may compute all of its rows before it applies the condition, also when it reads a list.

### Projection of a Database View

Without `@ProjectionOf`, a projection maps a view or a table by itself. Storm derives the name from the class name using camelCase to snake_case conversion, so this projection reads the `owner_address_view` view:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class OwnerAddressView(
    @PK val id: Int,
    val fullName: String,
    val address: String,
    val city: String
) : Projection<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
record OwnerAddressView(@PK Integer id,
                        String fullName,
                        String address,
                        String city
) implements Projection<Integer> {}
```

</TabItem>
</Tabs>

Use [`@DbTable`](#mapping-to-custom-tables) for a view with another name.

### Projection with Custom SQL

Use `@ProjectionQuery` to define a projection backed by custom SQL:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionQuery("""
    SELECT b.id, COUNT(*) AS item_count, SUM(i.price) AS total_price
    FROM basket b
    JOIN basket_item bi ON bi.basket_id = b.id
    JOIN item i ON bi.item_id = i.id
    GROUP BY b.id
""")
data class BasketSummary(
    @PK val id: Int,
    val itemCount: Int,
    val totalPrice: BigDecimal
) : Projection<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionQuery("""
    SELECT b.id, COUNT(*) AS item_count, SUM(i.price) AS total_price
    FROM basket b
    JOIN basket_item bi ON bi.basket_id = b.id
    JOIN item i ON bi.item_id = i.id
    GROUP BY b.id
    """)
record BasketSummary(
    @PK Integer id,
    int itemCount,
    BigDecimal totalPrice
) implements Projection<Integer> {}
```

</TabItem>
</Tabs>

Storm reads the query as a derived table, so conditions, sorting and pagination apply to its rows and to the columns it computes.

### Projection Without Primary Key

When a projection doesn't need a primary key (e.g., aggregation results), use `Projection<Void>`:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class VisitSummary(
    val visitDate: LocalDate,
    val description: String?,
    val petName: String
) : Projection<Void>
```

</TabItem>
<TabItem value="java" label="Java">

```java
record VisitSummary(
    LocalDate visitDate,
    @Nullable String description,
    String petName
) implements Projection<Void> {}
```

</TabItem>
</Tabs>

This projection reads the `visit_summary` view. The id-based operations of the repository, such as `findById`, do not apply to it.

### The ID Type Parameter

`Projection<ID>` declares the projection's row identity type: the type the id-based operations work with, such as `findById`, `ref(id)`, and `findAllById`. When the primary key component is a foreign key, the row identity is the referenced table's key rather than the component value. A projection with `@PK @FK val basket: Basket` is identified by the basket's `Int` key, so it declares `Projection<Int>`.

Unlike entities, projections expose no `id()` accessor: a projection's row identity is not always derivable from its components. It may differ in type from the primary key component, as above, or it may not be among the mapped columns at all. Operations that need the id of a projection instance take it explicitly, as in `Ref.of(projection, id)`.

Storm validates the declared type argument against the mapped primary key: a projection that maps a `@PK` component must not declare `Void`, and the declared type must match the key's row identity type. A projection without a `@PK` component may still declare a row identity type. This supports typed detached refs, while the id-based repository operations require the mapped key.

---

## Querying Projections

### Getting a ProjectionRepository

Obtain a `ProjectionRepository` from the ORM template. This is the read-only counterpart to `EntityRepository`. It provides find, select, count, and existence-check operations, but no insert, update, or remove.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val ownerViews = orm.projection(OwnerView::class)
```

</TabItem>
<TabItem value="java" label="Java">

```java
ProjectionRepository<OwnerView, Integer> ownerViews = orm.projection(OwnerView.class);
```

</TabItem>
</Tabs>

### Basic Operations

The `ProjectionRepository` supports the same query patterns as `EntityRepository`, minus write operations. Results are plain data objects with no proxy behavior or session attachment.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Count all
val count = ownerViews.count()

// Find by primary key (returns null if not found)
val foundOwner = ownerViews.findById(1)

// Get by primary key (throws if not found)
val owner = ownerViews.getById(1)

// Check existence
val exists = ownerViews.existsById(1)

// Fetch all as a list
val allOwners = ownerViews.findAll()

// Fetch all as a lazy Flow (collect from a coroutine)
ownerViews.select().resultFlow.collect { owner ->
    println(owner.firstName)
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Count all
long count = ownerViews.count();

// Find by primary key (empty Optional if not found)
Optional<OwnerView> foundOwner = ownerViews.findById(1);

// Get by primary key (throws if not found)
OwnerView owner = ownerViews.getById(1);

// Check existence
boolean exists = ownerViews.existsById(1);

// Fetch all as a list
List<OwnerView> allOwners = ownerViews.findAll();

// Fetch all as a stream (must close)
try (Stream<OwnerView> owners = ownerViews.select().getResultStream()) {
    owners.forEach(o -> System.out.println(o.firstName()));
}
```

</TabItem>
</Tabs>

### Query Builder

Use the `select()` method for type-safe queries with the generated metamodel:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Filter by field value
val owners = ownerViews.select()
    .where(OwnerView_.lastName eq "Smith")
    .resultList

// Filter with comparison operators
val recentVisits = orm.projection(VisitView::class).select()
    .where(VisitView_.visitDate greater LocalDate.of(2024, 1, 1))
    .resultList

// Filter by nested foreign key
val ownerPets = orm.projection(PetView::class).select()
    .where(PetView_.owner.id eq 1)
    .resultList

// Count with filter
val count = ownerViews.selectCount()
    .where(OwnerView_.lastName eq "Smith")
    .singleResult
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Filter by field value
List<OwnerView> owners = ownerViews.select()
    .where(OwnerView_.lastName, EQUALS, "Smith")
    .getResultList();

// Filter with comparison operators
List<VisitView> recentVisits = orm.projection(VisitView.class).select()
    .where(VisitView_.visitDate, GREATER_THAN, LocalDate.of(2024, 1, 1))
    .getResultList();

// Filter by nested foreign key
List<PetView> ownerPets = orm.projection(PetView.class).select()
    .where(PetView_.owner.id, EQUALS, 1)
    .getResultList();
```

</TabItem>
</Tabs>

### Columns the Projection Leaves Out

A projection decides what a row holds, not what a query can ask. After `widen()`, a query on a projection of an entity accepts every column of that entity:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// OwnerView does not read the city of an owner
val owners = ownerViews.select()
    .widen()
    .where(Owner_.city eq "Madison")
    .orderBy(Owner_.lastName)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
// OwnerView does not read the city of an owner
List<OwnerView> owners = ownerViews.select()
    .widen()
    .where(Owner_.city, EQUALS, "Madison")
    .orderBy(Owner_.lastName)
    .getResultList();
```

</TabItem>
</Tabs>

```sql
SELECT ov.id, ov.first_name, ov.last_name, ov.telephone
FROM owner ov
WHERE ov.city = ?
ORDER BY ov.last_name
```

Joins use the foreign keys of the entity as well, so related rows filter a projection as they filter the entity. `Pet` refers to `Owner`, and that relates it to `OwnerView`:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Owners with a pet named Leo
val owners = ownerViews.select()
    .semiJoin<Pet>().on<OwnerView>()
    .where(Pet_.name eq "Leo")
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Owners with a pet named Leo
List<OwnerView> owners = ownerViews.select()
    .semiJoin(Pet.class).on(OwnerView.class)
    .where(Pet_.name, EQUALS, "Leo")
    .getResultList();
```

</TabItem>
</Tabs>

The projection needs its primary key for this, since that is what the foreign key refers to. See [Filtering by Related Rows](queries.md#filtering-by-related-rows).

### Batch Operations

Efficiently fetch multiple projections by ID:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Fetch multiple by IDs
val ids = listOf(1, 2, 3)
val owners = ownerViews.findAllById(ids)

// Flow-based fetching (lazy evaluation, collect from a coroutine)
ownerViews.select()
    .where(OwnerView_.id inList ids)
    .resultFlow
    .collect { owner ->
        // Process each owner
    }
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Fetch multiple by IDs
List<Integer> ids = List.of(1, 2, 3);
List<OwnerView> owners = ownerViews.findAllById(ids);

// A stream of the rows instead of a list (must close)
try (Stream<OwnerView> stream = ownerViews.select().whereId(ids).getResultStream()) {
    stream.forEach(owner -> {
        // Process each owner
    });
}
```

</TabItem>
</Tabs>

---

## Choosing Between Entities and Projections

```
┌─────────────────────────────────────────────────────────────────────┐
│                    When to Use What                                  │
├─────────────────────────────────────────────────────────────────────┤
│                                                                     │
│  Use Entity when you need to:                                       │
│  • Create, update, or delete records                                │
│  • Work with the full row including all columns                     │
│  • Use dirty checking and optimistic locking                        │
│  • Maintain referential integrity through the ORM                   │
│                                                                     │
│  Use Projection when you need to:                                   │
│  • Read an entity in another shape via @ProjectionOf                │
│  • Read parents together with lists of their children               │
│  • Map database views or materialized views                         │
│  • Define reusable complex queries via @ProjectionQuery             │
│                                                                     │
└─────────────────────────────────────────────────────────────────────┘
```

### Example: One Entity, Different Views

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Full entity for writes
data class Owner(
    @PK val id: Int = 0,
    val firstName: String,
    val lastName: String,
    val address: String,
    val city: String,
    val telephone: String?,
    @Version val version: Int = 0
) : Entity<Int>

// A few columns, for a list of many owners
@ProjectionOf(Owner::class)
data class OwnerListItem(
    @PK val id: Int,
    val firstName: String,
    val lastName: String
) : Projection<Int>

// The owner with the pets, for the page of one owner
@ProjectionOf(Owner::class)
data class OwnerDetail(
    @PK val id: Int,
    val firstName: String,
    val lastName: String,
    val address: String,
    val city: String,
    val telephone: String?,
    val pets: List<PetName>
) : Projection<Int>

@ProjectionOf(Pet::class)
data class PetName(val name: String) : Data
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Full entity for writes
record Owner(@PK Integer id,
             String firstName,
             String lastName,
             String address,
             String city,
             @Nullable String telephone,
             @Version int version
) implements Entity<Integer> {}

// A few columns, for a list of many owners
@ProjectionOf(Owner.class)
record OwnerListItem(@PK Integer id,
                     String firstName,
                     String lastName
) implements Projection<Integer> {}

// The owner with the pets, for the page of one owner
@ProjectionOf(Owner.class)
record OwnerDetail(@PK Integer id,
                   String firstName,
                   String lastName,
                   String address,
                   String city,
                   @Nullable String telephone,
                   List<PetName> pets
) implements Projection<Integer> {}

@ProjectionOf(Pet.class)
record PetName(String name) implements Data {}
```

</TabItem>
</Tabs>

Use `Owner` when creating or updating owners, `OwnerListItem` for a list that shows the name only, and `OwnerDetail` for a page that shows the pets as well. The mapping of the `owner` table is in one place, on `Owner`.

---

## Working with Refs

When a projection references another entity or projection but you do not need the full related object in every query, use `Ref<T>` to store only the foreign key value. This avoids the cost of an additional JOIN when you only need the key. You can resolve the reference later by fetching the full object on demand.

```kotlin
@ProjectionOf(Pet::class)
data class PetListItem(
    @PK val id: Int,
    val name: String,
    @FK val owner: Ref<OwnerView>  // Lightweight reference
) : Projection<Int>
```

The `Ref` contains only the foreign key value. You can resolve it later if needed:

```kotlin
val pet = orm.projection(PetListItem::class).getById(1)

// Access the foreign key without loading the owner
val ownerId = pet.owner.projectionId()  // import st.orm.template.projectionId

// Load the full owner when needed
val owner = pet.owner.fetch()
```

See [Refs](refs.md) for the full lifecycle, including detached refs and fetch semantics.

---

## Mapping to Custom Tables

A projection without `@ProjectionOf` derives the name of its view or table from the class name, so `OwnerSummary` maps to `owner_summary`. Override this with `@DbTable`, and use `@DbColumn` for a column with another name than its component:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@DbTable("v_owner")
data class OwnerSummary(
    @PK val id: Int,
    @DbColumn("full_name") val name: String
) : Projection<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
@DbTable("v_owner")
record OwnerSummary(@PK Integer id,
                    @DbColumn("full_name") String name
) implements Projection<Integer> {}
```

</TabItem>
</Tabs>

This is the mapping for a database view, and for a table without an entity. Where the table has an entity, [`@ProjectionOf`](#projection-of-an-entity) takes both names from it.

---

## ProjectionRepository Methods

| Method | Description |
|--------|-------------|
| `count()` | Count all projections |
| `findById(id)` | Find by primary key; returns null (Kotlin) or an empty `Optional` (Java) if not found |
| `getById(id)` | Get by primary key, throws if not found |
| `existsById(id)` | Check if projection exists |
| `findAll()` | Fetch all as a list |
| `findAllById(ids)` | Fetch multiple by IDs |
| `select().resultFlow` | Lazy Flow of all projections (Kotlin), without [lists](#projection-with-lists) |
| `select().getResultStream()` | Lazy Stream of all projections (Java), without [lists](#projection-with-lists) |
| `select().whereId(ids)` | Query builder for the rows with these IDs |
| `select()` | Query builder for filtering |
| `selectCount()` | Query builder for counting |

Note: Unlike `EntityRepository`, there are no `insert`, `update`, `remove`, or `upsert` methods. Projections are read-only.

---

## Best Practices

### 1. Keep Projections Focused

Design projections for specific use cases rather than trying to reuse one projection everywhere:

```kotlin
// Good: Purpose-built projections
@ProjectionQuery("""
    SELECT id, first_name || ' ' || last_name AS display_name
    FROM owner
""")
data class OwnerDropdownItem(
    @PK val id: Int,
    val displayName: String
) : Projection<Int>

@ProjectionOf(Owner::class)
data class OwnerSearchResult(
    @PK val id: Int,
    val firstName: String,
    val lastName: String,
    val city: String
) : Projection<Int>

// Avoid: One projection trying to serve all purposes
@ProjectionOf(Owner::class)
data class OwnerProjection(
    @PK val id: Int,
    val firstName: String,
    val lastName: String,
    val address: String,
    val city: String,
    val telephone: String?,
    val pets: List<PetView>    // Read by every caller, also where no pets are shown
) : Projection<Int>
```

### 2. Use @ProjectionQuery for Complex Queries

When your projection involves joins, aggregations, or subqueries, define the SQL explicitly:

```kotlin
@ProjectionQuery("""
    SELECT
        o.id,
        o.first_name,
        o.last_name,
        COUNT(p.id) AS pet_count
    FROM owner o
    LEFT JOIN pet p ON p.owner_id = o.id
    GROUP BY o.id, o.first_name, o.last_name
""")
data class OwnerWithPetCount(
    @PK val id: Int,
    val firstName: String,
    val lastName: String,
    val petCount: Int
) : Projection<Int>
```

### 3. Prefer Projections for Read-Heavy Paths

In read-heavy scenarios (dashboards, lists, search results), projections reduce database load:

```kotlin
// Instead of loading full entities
val owners = orm.entity(Owner::class).findAll()  // Loads all columns

// Load only what you need
val owners = orm.projection(OwnerListItem::class).findAll()  // Loads 3 columns
```

### 4. Use Void for Keyless Results

Aggregations and analytics often don't have a natural primary key:

```kotlin
@ProjectionQuery("""
    SELECT
        CAST(DATE_TRUNC('month', visit_date) AS DATE) AS month,
        COUNT(*) AS visit_count,
        COUNT(DISTINCT pet_id) AS unique_pets
    FROM visit
    GROUP BY DATE_TRUNC('month', visit_date)
""")
data class MonthlyVisitStats(
    val month: LocalDate,
    val visitCount: Int,
    val uniquePets: Int
) : Projection<Void>  // No primary key
```

### 5. Combine with Entity Graphs

For complex object graphs, you can mix projections with entity relationships:

```kotlin
@ProjectionOf(Pet::class)
data class PetWithOwnerSummary(
    @PK val id: Int,
    val name: String,
    val birthDate: LocalDate,
    @FK val owner: OwnerListItem  // Projection, not full entity
) : Projection<Int>
```

This fetches pet details with a lightweight owner summary in a single query.
