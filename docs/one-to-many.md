# One-to-Many

import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

An owner has many pets. In the database that is one foreign key, in the table of the pets, and the [entity](entities.md#foreign-keys) `Pet` holds it:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class Owner(
    @PK val id: Int = 0,
    val firstName: String,
    val lastName: String,
    val address: Address,
    val telephone: String?
) : Entity<Int>

data class Pet(
    @PK val id: Int = 0,
    val name: String,
    @FK val type: PetType,
    @FK val owner: Owner
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
record Owner(@PK Integer id,
             String firstName,
             String lastName,
             Address address,
             @Nullable String telephone
) implements Entity<Integer> {}

record Pet(@PK Integer id,
           String name,
           @FK PetType type,
           @FK Owner owner
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

Every pet that you read brings its owner. This page is about the other direction, the pets of an owner. An entity is one row of its table, so `Owner` holds no list of pets. You choose how to read them:

| You want | Read |
|---|---|
| Owners with their pets | A [projection with a list](#owners-with-their-pets) |
| The pets of one owner | [The pets, by their owner](#the-children-of-one-parent) |
| The pets that a query selects, per owner | [The pets, grouped by their owner](#children-grouped-by-their-parent) |
| The number of pets of each owner | [A query that counts them](#counting-the-children) |

A many-to-many relationship, such as the roles of a user, is read with the same lists, and has [its own page](many-to-many.md).

## Owners with Their Pets

A screen shows the owners with the names of their pets. Declare that result as two [projections](projections.md#projection-of-an-entity), and read all of them:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionOf(Owner::class)
data class OwnerView(
    val id: Int,
    val firstName: String,
    val lastName: String,
    val pets: List<PetView>
) : Projection<Int>

@ProjectionOf(Pet::class)
data class PetView(
    val id: Int,
    val name: String,
    val owner: Ref<Owner>  // The key of the owner, without a join
) : Projection<Int>

val owners: List<OwnerView> = orm.projection(OwnerView::class).findAll()
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionOf(Owner.class)
record OwnerView(Integer id,
                 String firstName,
                 String lastName,
                 List<PetView> pets
) implements Projection<Integer> {}

@ProjectionOf(Pet.class)
record PetView(Integer id,
               String name,
               Ref<Owner> owner  // The key of the owner, without a join
) implements Projection<Integer> {}

List<OwnerView> owners = orm.projection(OwnerView.class).findAll();
```

</TabItem>
</Tabs>

The projections name no table, no column and no join. The foreign key that `Pet` declares connects the list to its owner.

Storm reads the owners, and then the pets of all of them:

```sql
SELECT ov.id, ov.first_name, ov.last_name
FROM owner ov

SELECT pv.id, pv.name, pv.owner_id
FROM pet pv
WHERE pv.owner_id IN (?, ?, ?)
ORDER BY pv.id
```

An owner without pets is part of the result, with an empty list. The lists are unmodifiable, and complete when the call returns, so an endpoint can return the result as it is. A `Ref` is written as its key:

```json
[
  {"id": 1, "firstName": "Betty", "lastName": "Davis", "pets": [{"id": 1, "name": "Leo", "owner": 1}]},
  {"id": 3, "firstName": "Eduardo", "lastName": "Rodriquez", "pets": [{"id": 3, "name": "Rosy", "owner": 3}, {"id": 4, "name": "Jewel", "owner": 3}]},
  {"id": 4, "firstName": "Harold", "lastName": "Davis", "pets": []}
]
```

## The Children of One Parent

The pets of one owner are a query for pets:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val pets: List<Pet> = orm.findAll(Pet_.owner eq owner)
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<Pet> pets = orm.entity(Pet.class)
    .select()
    .where(Pet_.owner, EQUALS, owner)
    .getResultList();
```

</TabItem>
</Tabs>

This is a query like any other, so it takes conditions, an order and a [limit](#reading-only-some-of-the-children). It returns entities, which you can change and pass to `update()`.

## Creating and Removing the Link

A list shows the links that exist, and never writes one. The pet holds the foreign key, so the link is written with the pet:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Create the link: insert the pet with its owner
val pet = orm insert Pet(name = "Rex", type = dog, owner = owner)

// Change the link: update the pet with another owner
orm update pet.copy(owner = newOwner)
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Create the link: insert the pet with its owner
var pet = orm.entity(Pet.class)
    .insertAndFetch(Pet_.builder().name("Rex").type(dog).owner(owner).build());

// Change the link: update the pet with another owner
orm.entity(Pet.class).update(Pet_.builder(pet).owner(newOwner).build());
```

</TabItem>
</Tabs>

To remove the link, remove the pet, or update it with `null` where the owner is nullable. When the owner is new as well, a [write set](write-sets.md#inserting-a-graph) inserts the owner and the pets in one call. [Creating and Removing Links](relationships.md#creating-links) has the rule for every relationship.

## Designing Projections with Lists

A projection holds what its own readers need. For each relationship, look at what the other row is to this one, and choose the type:

| The other row | Hold it as | Example |
|---|---|---|
| Belongs to this one: a child that almost every reader needs | A list of its projection | `pets: List<PetView>` in `OwnerView` |
| Is the one this row belongs to: the parent | A `Ref` to the entity | `owner: Ref<Owner>` in `PetView` |
| Describes this one, and the reader wants to see it | The entity | `type: PetType` in `PetView` |
| Is the other side of a [many-to-many](many-to-many.md#users-with-their-roles) relationship | A list of the entity | `roles: List<Role>` in `UserView` |
| Only refers to this one, and there can be many | Leave it out, and query it | The owners of a `City` |

**Ask what belongs to what.** A foreign key alone does not tell. A `Pet` has a foreign key to its `Owner`, and an `Owner` has one to a `City`. A pet belongs to its owner, so an owner is shown with the pets. An owner does not belong to a city. The city is a property of the owner, as the last name is, so a projection of `Owner` holds the `City` itself.

**The parent is a `Ref`.** This is what makes `PetView` useful outside the list. A page about one pet reads the same `PetView`, and knows its owner:

- **It costs nothing.** The list reads the key of the owner in any case, because that key connects a pet to its owner.
- **It leads to the owner.** `fetch()` loads the owner, and the `Ref` is a value for a query, such as one for the other pets of that owner. See [Working with Refs](projections.md#working-with-refs).
- **The entity costs more there.** With `owner: Owner`, Storm joins the owner in the statement for the pets, and a JSON response repeats that owner for every pet.
- **`OwnerView` is not possible there.** An `OwnerView` holds pets, which would hold their `OwnerView`, and so on without end. The compiler reports it.

A reader that needs more than the key of the owner takes a variation, [`PetWithOwner`](projections.md#projection-with-foreign-keys). A projection that no list holds can have the parent itself: an `OrderView` that always shows the name of the customer has `customer: Customer`. When the customers get a list of their orders, `OrderView` stays as it is. That list holds a summary with the `Ref`: `orders: List<OrderSummary>` in `CustomerView`.

**A list does not change the types it holds.** One screen shows a city with its owners. Add a variation for that screen, `CityWithOwners` with `owners: List<OwnerView>`, and leave `OwnerView` as it is. Where the repeated city of each owner is a problem in a JSON response, let the list hold a summary without the city, such as [`OwnerSummary`](projections.md#choosing-the-fields).

**When a list of children holds the entity.** `List<Pet>` fits in two cases: the code changes the children and passes them to `update()`, or `Pet` itself holds its owner as a [`Ref`](refs.md). An entity holds no lists, so a child with a list of its own is always a projection.

[One Projection per Entity](projections.md#one-projection-per-entity) says how to keep the number of classes small, and [Naming a Projection](projections.md#naming-a-projection) what to call them.

## More than One Level

A child can have a list of its own, over any number of levels. Here `PetView` has the visits of the pet. Each projection holds its children as a list, and its parent as a `Ref`:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionOf(Owner::class)
data class OwnerView(
    val id: Int,
    val firstName: String,
    val lastName: String,
    val pets: List<PetView>
) : Projection<Int>

@ProjectionOf(Pet::class)
data class PetView(
    val id: Int,
    val name: String,
    val type: PetType,
    val owner: Ref<Owner>,
    val visits: List<VisitView>
) : Projection<Int>

@ProjectionOf(Visit::class)
data class VisitView(
    val id: Int,
    val visitDate: LocalDate,
    val pet: Ref<Pet>
) : Projection<Int>

val owners: Page<OwnerView> = orm.projection(OwnerView::class)
    .page(Pageable.ofSize(20).sortBy(OwnerView_.lastName))
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionOf(Owner.class)
record OwnerView(Integer id,
                 String firstName,
                 String lastName,
                 List<PetView> pets
) implements Projection<Integer> {}

@ProjectionOf(Pet.class)
record PetView(Integer id,
               String name,
               PetType type,
               Ref<Owner> owner,
               List<VisitView> visits
) implements Projection<Integer> {}

@ProjectionOf(Visit.class)
record VisitView(Integer id,
                 LocalDate visitDate,
                 Ref<Pet> pet
) implements Projection<Integer> {}

Page<OwnerView> owners = orm.projection(OwnerView.class)
    .page(Pageable.ofSize(20).sortBy(OwnerView_.lastName));
```

</TabItem>
</Tabs>

A page of twenty owners brings the pets of each owner and the visits of each pet, in [three statements](#how-lists-are-read), and one more for the total when the page is full. It holds twenty owners however many pets they have.

## Second-Level Relationships

A list can also hold rows that are further away, such as the visits of an owner. Its path then passes more than one foreign key: a visit refers to a pet, and the pet to an owner:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionOf(Owner::class)
data class OwnerWithVisits(
    val id: Int,
    val lastName: String,
    @Projected("pet.owner") val visits: List<VisitSummary>
) : Projection<Int>

@ProjectionOf(Visit::class)
data class VisitSummary(
    val id: Int,
    val visitDate: LocalDate,
    @Projected("pet.name") val petName: String
) : Projection<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionOf(Owner.class)
record OwnerWithVisits(Integer id,
                       String lastName,
                       @Projected("pet.owner") List<VisitSummary> visits
) implements Projection<Integer> {}

@ProjectionOf(Visit.class)
record VisitSummary(Integer id,
                    LocalDate visitDate,
                    @Projected("pet.name") String petName
) implements Projection<Integer> {}
```

</TabItem>
</Tabs>

Storm reads the owners, and then the visits of all of them:

```sql
SELECT v.id, v.visit_date, p.name, p.owner_id
FROM visit v
INNER JOIN pet p ON v.pet_id = p.id
WHERE p.owner_id IN (?, ?, ?)
ORDER BY v.id
```

**With a path, a row is in the list once.** Each foreign key refers to one row, so a visit has one pet and that pet has one owner. The visit is in the list of that owner and in no other. This holds however many foreign keys the path passes. A visit of a pet without an owner is in no list.

Rows that are connected by another entity, such as the types of an owner's pets, are read [through that entity](many-to-many.md#another-entity-between-the-two).

## Two Foreign Keys to the Parent

A list follows the foreign key from the child to the parent. Where the child has two, `@Projected` names the one to follow. Here a visit has a vet, and sometimes an assistant, who is a vet as well:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class Visit(
    @PK val id: Int = 0,
    val visitDate: LocalDate,
    @FK val vet: Vet,
    @FK val assistant: Vet?
) : Entity<Int>

@ProjectionOf(Vet::class)
data class VetView(
    val id: Int,
    val lastName: String,
    @Projected("vet") val visits: List<VisitView>,
    @Projected("assistant") val assisted: List<VisitView>
) : Projection<Int>

@ProjectionOf(Visit::class)
data class VisitView(
    val id: Int,
    val visitDate: LocalDate,
    val vet: Ref<Vet>,
    val assistant: Ref<Vet>?
) : Projection<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
record Visit(@PK Integer id,
             LocalDate visitDate,
             @FK Vet vet,
             @Nullable @FK Vet assistant
) implements Entity<Integer> {}

@ProjectionOf(Vet.class)
record VetView(Integer id,
               String lastName,
               @Projected("vet") List<VisitView> visits,
               @Projected("assistant") List<VisitView> assisted
) implements Projection<Integer> {}

@ProjectionOf(Visit.class)
record VisitView(Integer id,
                 LocalDate visitDate,
                 Ref<Vet> vet,
                 @Nullable Ref<Vet> assistant
) implements Projection<Integer> {}
```

</TabItem>
</Tabs>

The path of a list starts at the rows that connect it, here the visits, and ends at the foreign key to the projection. A key in an inline record is named with that record: `address.city`. Without the path, a list of visits in a projection of `Vet` is refused, because nothing says which key it follows.

## Sorting and Filtering a List

A list is always complete, and holds every child once, in the order of their primary key. A condition on the query selects parents and never shortens a list: an owner found by the name of one pet has all pets in the list. To [find parents by their children](projections.md#columns-the-projection-leaves-out), use a semi-join.

Because the list is complete, the code that uses it can put it in another order or take a part of it: `pet.visits.sortedByDescending { it.visitDate }` in Kotlin, a stream in Java.

## Reading Only Some of the Children

Where the children are many and the read needs a few, let the database select them. For one parent, or with a condition that changes per call, query the children:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// The last five visits of a pet
val visits = orm.entity(Visit::class).select()
    .where(Visit_.pet eq pet)
    .orderByDescending(Visit_.visitDate)
    .limit(5)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
// The last five visits of a pet
List<Visit> visits = orm.entity(Visit.class).select()
    .where(Visit_.pet, EQUALS, pet)
    .orderByDescending(Visit_.visitDate)
    .limit(5)
    .getResultList();
```

</TabItem>
</Tabs>

For many parents at once, write the selection as a query. A projection of that query is the element of the list, and its foreign key connects it to the parent:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionQuery("""
    SELECT id, visit_date, pet_id
    FROM (
        SELECT id, visit_date, pet_id,
               ROW_NUMBER() OVER (PARTITION BY pet_id ORDER BY visit_date DESC, id DESC) AS recency
        FROM visit
    ) ranked
    WHERE recency <= 5
""")
data class RecentVisit(
    @PK val id: Int,
    val visitDate: LocalDate,
    @FK val pet: Ref<Pet>
) : Projection<Int>

@ProjectionOf(Pet::class)
data class PetWithRecentVisits(
    val id: Int,
    val name: String,
    val recentVisits: List<RecentVisit>
) : Projection<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionQuery("""
    SELECT id, visit_date, pet_id
    FROM (
        SELECT id, visit_date, pet_id,
               ROW_NUMBER() OVER (PARTITION BY pet_id ORDER BY visit_date DESC, id DESC) AS recency
        FROM visit
    ) ranked
    WHERE recency <= 5
    """)
record RecentVisit(@PK Integer id,
                   LocalDate visitDate,
                   @FK Ref<Pet> pet
) implements Projection<Integer> {}

@ProjectionOf(Pet.class)
record PetWithRecentVisits(Integer id,
                           String name,
                           List<RecentVisit> recentVisits
) implements Projection<Integer> {}
```

</TabItem>
</Tabs>

A fixed condition, such as only the active children, takes the same form with a `WHERE` and no ranking. The database may rank every visit before it picks the ones of the pets you read, so check the plan on a large table.

## Children Grouped by Their Parent

A query for the children can return them grouped. It keeps the entities, and the condition of the query decides which children are part of a group:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// The dogs, by owner
val dogsByOwner: Map<Owner, List<Pet>> = orm.entity(Pet::class)
    .select()
    .where(Pet_.type eq dog)
    .resultGroupedBy(Pet_.owner)
```

</TabItem>
<TabItem value="java" label="Java">

```java
// The dogs, by owner
Map<Owner, List<Pet>> dogsByOwner = orm.entity(Pet.class)
    .select()
    .where(Pet_.type, EQUALS, dog)
    .getResultGroupedBy(Pet_.owner);
```

</TabItem>
</Tabs>

The grouping starts from the children, so an owner without a dog is not part of the map. The select is the same as without the grouping, and the owners are read by the join it already has. See [Grouped Results](queries.md#grouped-results) for the order of the map and for grouping by a `Ref`.

## Counting the Children

A count per parent needs no list. A query for the parents counts the children with a left join, and a plain class holds one row of the result:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class OwnerWithPetCount(val owner: Owner, val petCount: Int)

val owners = orm.entity(Owner::class)
    .select(OwnerWithPetCount::class) { "${Owner::class}, COUNT(${Pet_.id})" }
    .leftJoin<Pet>().on<Owner>()
    .groupBy(Owner_.id)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
record OwnerWithPetCount(Owner owner, int petCount) {}

List<OwnerWithPetCount> owners = orm.entity(Owner.class)
    .select(OwnerWithPetCount.class, sql("${Owner.class}, COUNT(${Pet_.id})"))
    .leftJoin(Pet.class).on(Owner.class)
    .groupBy(Owner_.id)
    .getResultList();
```

</TabItem>
</Tabs>

The left join keeps the owners without pets. `COUNT` of the key of the pet gives them zero. `COUNT(*)` counts rows, and an owner without pets has one row, so it gives one.

When several queries read the count, give the class the SQL with [`@ProjectionQuery`](projections.md#projection-with-custom-sql). Each query then filters and sorts by the count as by any other column:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionQuery("""
    SELECT o.id AS owner_id, COUNT(p.id) AS pet_count
    FROM owner o
    LEFT JOIN pet p ON p.owner_id = o.id
    GROUP BY o.id
""")
data class OwnerWithPetCount(
    @PK @FK val owner: Owner,
    val petCount: Int
) : Projection<Int>

// The owners with three pets or more
val owners = orm.projection(OwnerWithPetCount::class)
    .findAll(OwnerWithPetCount_.petCount greaterEq 3)
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionQuery("""
    SELECT o.id AS owner_id, COUNT(p.id) AS pet_count
    FROM owner o
    LEFT JOIN pet p ON p.owner_id = o.id
    GROUP BY o.id
    """)
record OwnerWithPetCount(@PK @FK Owner owner,
                         int petCount
) implements Projection<Integer> {}

// The owners with three pets or more
List<OwnerWithPetCount> owners = orm.projection(OwnerWithPetCount.class)
    .select()
    .where(OwnerWithPetCount_.petCount, GREATER_THAN_OR_EQUAL, 3)
    .getResultList();
```

</TabItem>
</Tabs>

## How Lists Are Read

**Statements.** The parents are read by one statement, and each list by one more, for all parents at once. The owners with pets and visits take three statements, however many rows there are. The number follows from the shape of the projection, apart from one more statement per list for each further 1,000 parents. For parents with a compound key on SQL Server and SQLite, that is for each further 100.

**Snapshot.** Several statements at `READ COMMITTED` each see the data as it is when they run, so a pet that is added in between can show up under an owner that was read before it. Read in a `REPEATABLE_READ` transaction where all lists have to come from one snapshot.

**Which rows.** A list holds the rows that refer to the projection, and Storm looks for the connection in this order:

1. The entity that `through` names.
2. The elements themselves, where their entity has an `@FK` to the entity of the projection, as the entity or as a `Ref`. The element may leave that key out.
3. The one [coupling table](many-to-many.md#the-join-entity) between the two.

Where the entity has [more than one foreign key](#two-foreign-keys-to-the-parent) to the entity of the projection, or [reaches it over other tables](#second-level-relationships), the path of `@Projected` names the one to follow.

**How a row finds its parent.** Storm compares the foreign key of the row with the primary key of the parent. With a collation that ignores case, the database can match a foreign key `abc` to a primary key `ABC`. Storm then refuses the read with a message that names the foreign key and its value, because the list would miss the row. Write the two alike, or read the list as a [joined list](#joined-lists), which leaves the match to the database.

### Joined Lists

`@Projected(joined = true)` reads a list in the statement that reads its parents, which saves the round trip to the database. The result is the same:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionOf(Owner::class)
data class OwnerView(
    val id: Int,
    val firstName: String,
    val lastName: String,
    @Projected(joined = true) val pets: List<PetView>
) : Projection<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionOf(Owner.class)
record OwnerView(Integer id,
                 String firstName,
                 String lastName,
                 @Projected(joined = true) List<PetView> pets
) implements Projection<Integer> {}
```

</TabItem>
</Tabs>

**When to use it.** It suits a projection that is read a few rows at a time, such as one owner or a page of twenty, with short lists. The further away the database is, the more the saved round trip matters.

**When not to.** Every pet repeats the columns of its owner, so wide parents with long lists send the same data many times. To join the lists of hundreds of owners, the database can also decide to read the whole table of pets instead of using its index. Reads of many rows are faster without it. Storm follows the annotation either way, and [advises](advice.md#joined-list) you when a statement with a joined list turns out to be slow.

**Which lists.** Each list decides for itself, on every level. One list of a projection can be joined, because two would multiply each other's rows. The compiler reports a second one.

**Queries that cannot join.** Some queries read a joined list by a statement of its own, with the same result: a query that starts at another table, uses `distinct()` or `groupBy()`, joins a table explicitly, locks its rows, carries a hint, fetches a `Ref`, orders its rows by an expression instead of a column, or is written as a SQL template.

## What a List Does Not Do

| Not possible | Use instead |
|---|---|
| Streaming a projection with lists: `resultFlow` and `getResultStream()` throw | `windows(size)`, where each window is complete, a page, or a projection without the list |
| A projection with lists as the type of an `@FK` | A projection without the list, or a `Ref` |
| A projection with lists in a class of your own that holds the result of a query, such as `OwnerWithPetCount` | The entity, or a projection without the list |
| A projection that lists itself | A [summary or the entity](relationships.md#the-rows-that-refer-to-a-row) as the element |
| A sealed entity, or one of its subtypes, as the element | [A query for the children](#children-grouped-by-their-parent) |
| A `Set`, a `Map`, an array or a `MutableList` | A `List`, which the code that uses it turns into another shape |
| Going `through` an entity with two foreign keys to the elements | A list of that entity, or of a projection of it |
| Going `through` the rows of a `@ProjectionQuery` to other rows | A list of the rows of the query, each with the other side |
| Writing through a list, such as adding a role to `UserView.roles` | [Write the entity that holds the link](relationships.md#creating-links): insert or remove a `UserRole` |
| A list on an entity, on an inline record, or on a projection without `@ProjectionOf` | A projection of the entity. An entity is one row of its table, for reading and for writing |

A list that `@Json` maps is a [JSON column](json.md), not a list of related rows.
