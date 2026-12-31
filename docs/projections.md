# Projections

import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

An [entity](entities.md) maps a table. A projection is **read-only**, and maps what you only read. Like an entity, it is a plain Kotlin data class or Java record.

A projection can map a [database view](#projection-of-a-database-view), the same way an entity maps a table. Often you do not need a view in the database: with `@ProjectionOf`, a projection reads an entity in another shape, with fewer columns, with columns of related rows, or with lists of related rows. A projection can also read a [query of your own](#projection-with-custom-sql).

This page starts with the view, the simplest of the three. After that it is about [projections of an entity](#projection-of-an-entity), the form most applications need, and about reading [one-to-many and many-to-many](#projection-with-lists) relationships with them.

Most reads take the entity as it is. Add a projection where a read needs another shape. [Which Type to Use](#which-type-to-use) compares the options.

## Projection of a Database View

This view has the owners with the name of their city:

```sql
CREATE VIEW owner_address_view AS
SELECT o.id, o.first_name || ' ' || o.last_name AS full_name, o.address, c.name AS city
FROM owner o
JOIN city c ON c.id = o.city_id
```

The projection is a data class (Kotlin) or record (Java) that implements `Projection<ID>`, where `ID` is the type of the primary key. It has a component for each column to read:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class OwnerAddressView(
    @PK val id: Int,
    val fullName: String,
    val address: String,
    val city: String
) : Projection<Int>

val ownersInMadison: List<OwnerAddressView> = orm.projection(OwnerAddressView::class)
    .findAll(OwnerAddressView_.city eq "Madison")
```

</TabItem>
<TabItem value="java" label="Java">

```java
record OwnerAddressView(@PK Integer id,
                        String fullName,
                        String address,
                        String city
) implements Projection<Integer> {}

List<OwnerAddressView> ownersInMadison = orm.projection(OwnerAddressView.class)
    .findAll(where(OwnerAddressView_.city, EQUALS, "Madison"));
```

</TabItem>
</Tabs>

```sql
SELECT oav.id, oav.full_name, oav.address, oav.city
FROM owner_address_view oav
WHERE oav.city = ?
```

The [repository of a projection](#querying-projections) has the read operations of an entity's repository, and no insert, update or remove. A view whose rows have no key is a [`Projection<Void>`](#projection-without-primary-key).

Storm derives the names from the class, using camelCase to snake_case conversion. Name the class as the view is named: `OwnerAddressView` for `owner_address_view`, and `OwnerDirectory` for a view `owner_directory`.

### Mapping to Custom Tables

Use `@DbTable` for a view or a table with another name, and `@DbColumn` for a column with another name than its component:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@DbTable("v_owner")
data class OwnerContact(
    @PK val id: Int,
    @DbColumn("full_name") val name: String
) : Projection<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
@DbTable("v_owner")
record OwnerContact(@PK Integer id,
                    @DbColumn("full_name") String name
) implements Projection<Integer> {}
```

</TabItem>
</Tabs>

This is the mapping for a database view, and for a table without an entity. Where the table has an entity, [`@ProjectionOf`](#projection-of-an-entity) takes both names from it.

## Projection of an Entity

A view has to be created in the database, and kept in step with its tables. With `@ProjectionOf`, a projection reads an entity in another shape, and nothing is created in the database. It names the entity and the fields to read, and takes the rest from the entity: the table, the column names, the keys and the relations. It can also hold lists of related rows, where a view returns flat rows.

That mapping is checked against the entity. A field that the entity does not have, another type or a path that leads nowhere is a compile error. This is the work of the [metamodel processor](metamodel.md#installation), KSP for Kotlin and an annotation processor for Java, which also generates `Owner_`. In a build without it, Storm reports the mistake at runtime, when the projection is first used.

These entities map the tables. A `Pet` refers to its `Owner`:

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

### Choosing the Fields

The components of a projection choose what to read, by the names they have on the entity, or by a [path](#columns-of-other-tables) to a related row:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionOf(Owner::class)
data class OwnerSummary(
    val id: Int,
    val firstName: String,
    val lastName: String,
    val telephone: String?
) : Projection<Int>

val owners: List<OwnerSummary> = orm.projection(OwnerSummary::class).findAll()
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionOf(Owner.class)
record OwnerSummary(Integer id,
                    String firstName,
                    String lastName,
                    @Nullable String telephone
) implements Projection<Integer> {}

List<OwnerSummary> owners = orm.projection(OwnerSummary.class).findAll();
```

</TabItem>
</Tabs>

Storm reads the named columns alone:

```sql
SELECT os.id, os.first_name, os.last_name, os.telephone
FROM owner os
```

- **One mapping.** The table, the column names, the converters and the keys come from the entity. Rename a column or add a converter there, and every projection of the entity follows.
- **No annotations to repeat.** A component is a primary key, a foreign key or a unique key where the entity says so, which makes `@PK`, `@FK` and `@UK` optional in the projection.
- **Checked against the entity.** A misspelled name or path, another type or a foreign key the entity does not have is an error. The metamodel processor reports most mistakes as a compile error, and the validation at startup finds the rest. See [Rules](#rules).
- **The queries of the entity.** A projection joins through the foreign keys of its entity, and a query can filter and sort by [columns the projection leaves out](#columns-the-projection-leaves-out).

### Projection with Foreign Keys

The component with the name of a foreign key of the entity is that foreign key. Its type decides how much of the relationship this read brings along:

| Type of `owner` | Reads |
|---|---|
| `Owner` | The whole owner, with the relationships `Owner` declares |
| `OwnerSummary` | The columns of that projection, which holds no lists |
| `Ref<Owner>` | The key alone, without a join |

The choice is independent of the entity. An entity that holds a foreign key as a [`Ref`](refs.md) stays narrow for every other read, while a projection of it reads that relationship inline where it is needed.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionOf(Pet::class)
data class PetWithOwner(
    val id: Int,
    val name: String,
    val owner: OwnerSummary  // The owner, read as another projection
) : Projection<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionOf(Pet.class)
record PetWithOwner(Integer id,
                    String name,
                    OwnerSummary owner  // The owner, read as another projection
) implements Projection<Integer> {}
```

</TabItem>
</Tabs>

Storm joins the owner into the same statement and reads the columns of `OwnerSummary`:

```sql
SELECT pwo.id, pwo.name, pwo.owner_id, os.first_name, os.last_name, os.telephone
FROM pet pwo
INNER JOIN owner os ON pwo.owner_id = os.id
```

Where the entity allows a pet without an owner, the projection does as well: `val owner: OwnerSummary?` in Kotlin, `@Nullable OwnerSummary owner` in Java. Requiring the owner there is an error, because it would silently leave out the pets that have none. To read only the pets with an owner, state it as a condition:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val pets = orm.projection(PetWithOwner::class).findAll(PetWithOwner_.owner.isNotNull())
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<PetWithOwner> pets = orm.projection(PetWithOwner.class).findAll(where(PetWithOwner_.owner, IS_NOT_NULL));
```

</TabItem>
</Tabs>

### Columns of Other Tables

A component reads the column of its own name, which takes no annotation. Where the name differs, or the column is in a table the entity refers to, `@Projected` names the path to it. The path is the one a query takes on the [metamodel](metamodel.md) of the entity, `Pet_.owner.lastName`:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionOf(Pet::class)
data class PetSummary(
    val id: Int,
    @Projected("name") val petName: String,
    @Projected("owner.lastName") val ownerLastName: String,
    @Projected("owner.address.city.name") val cityName: String
) : Projection<Int>

val pets: List<PetSummary> = orm.projection(PetSummary::class).findAll(PetSummary_.cityName eq "Madison")
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionOf(Pet.class)
record PetSummary(Integer id,
                  @Projected("name") String petName,
                  @Projected("owner.lastName") String ownerLastName,
                  @Projected("owner.address.city.name") String cityName
) implements Projection<Integer> {}

List<PetSummary> pets = orm.projection(PetSummary.class).findAll(where(PetSummary_.cityName, EQUALS, "Madison"));
```

</TabItem>
</Tabs>

Storm joins the tables on the way, and reads the named columns alone. The condition takes the field of the projection, which stands for the column it reads:

```sql
SELECT p.id, p.name, o.last_name, c.name
FROM pet p
INNER JOIN owner o ON p.owner_id = o.id
INNER JOIN city c ON o.city_id = c.id
WHERE c.name = ?
```

- **Where a path leads.** It follows the foreign keys of the entity to one row, also where the entity holds them as a [`Ref`](refs.md), and passes inline records such as `address`. It ends at a column, an inline record or a foreign key: `@Projected("owner.address.city") val city: City` reads the city as a record.
- **Nullable.** Where a foreign key on the path is nullable, the component is as well: a pet without an owner has no last name to read.
- **Checked.** A path that leads nowhere, or to another type, is a compile error where the declarations show it, and an error at startup in every case. Rename `lastName` on `Owner`, and every path that names it is reported.
- **Queries on the projection.** Every field can filter and sort, also one that reads another table: `PetSummary_.ownerLastName`.

This suits a flat row, such as a line of a table on a screen or of an export. Where the code that uses the row treats the owner as one thing, hold the owner as [a projection of its own](#projection-with-foreign-keys).

### Without a Key

`Projection<ID>` names the type of the key, for a row that a [`Ref`](#working-with-refs) refers to or a [`ProjectionRepository`](#projectionrepository) finds. A projection that needs neither can implement [`Data`](sql-templates.md#data-interface) instead, and leaves the primary key out if nothing uses it. That suits the element of a list, or a few columns for one query:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionOf(Owner::class)
data class OwnerName(val firstName: String, val lastName: String) : Data

val names: List<OwnerName> = orm.entity(Owner::class).select(OwnerName::class).resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionOf(Owner.class)
record OwnerName(String firstName, String lastName) implements Data {}

List<OwnerName> names = orm.entity(Owner.class).select(OwnerName.class).getResultList();
```

</TabItem>
</Tabs>

Everything else on this page applies to both.

## One-to-Many and Many-to-Many {#projection-with-lists}

An entity holds the rows it refers to: a `Pet` has its `Owner`. The other direction, the pets of an owner, is a `List` in a projection. The same goes for a many-to-many relationship, such as the [roles of a user](#many-to-many-lists).

A list shows the links that exist, and never writes one. To add a pet to an owner, insert a `Pet` with that owner. To give a user a role, insert a `UserRole` with the user and the role. See [Creating and Removing Links](relationships.md#creating-links).

### Owners with Their Pets

A screen shows the owners with the names of their pets. Declare that result as two projections, and read all of them:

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

### Designing Projections with Lists {#projections-or-entities-in-a-list}

A projection holds what its own readers need. For each relationship, look at what the other row is to this one, and choose the type:

| The other row | Hold it as | Example |
|---|---|---|
| Belongs to this one: a child that almost every reader needs | A list of its projection | `pets: List<PetView>` in `OwnerView` |
| Is the one this row belongs to: the parent | A `Ref` to the entity | `owner: Ref<Owner>` in `PetView` |
| Describes this one, and the reader wants to see it | The entity | `type: PetType` in `PetView` |
| Is the other side of a [many-to-many](#many-to-many-lists) relationship | A list of the entity | `roles: List<Role>` in `UserView` |
| Only refers to this one, and there can be many | Leave it out, and query it | The owners of a `City` |

**Ask what belongs to what.** A foreign key alone does not tell. A `Pet` has a foreign key to its `Owner`, and an `Owner` has one to a `City`. A pet belongs to its owner, so an owner is shown with the pets. An owner does not belong to a city. The city is a property of the owner, as the last name is, so a projection of `Owner` holds the `City` itself.

**The parent is a `Ref`.** This is what makes `PetView` useful outside the list. A page about one pet reads the same `PetView`, and knows its owner:

- **It costs nothing.** The list reads the key of the owner in any case, because that key connects a pet to its owner.
- **It leads to the owner.** `fetch()` loads the owner, and the `Ref` is a value for a query, such as one for the other pets of that owner. See [Working with Refs](#working-with-refs).
- **The entity costs more there.** With `owner: Owner`, Storm joins the owner in the statement for the pets, and a JSON response repeats that owner for every pet.
- **`OwnerView` is not possible there.** An `OwnerView` holds pets, which would hold their `OwnerView`, and so on without end. The compiler reports it.

**A list does not change the types it holds.** One screen shows a city with its owners. Add a variation for that screen, `CityWithOwners` with `owners: List<OwnerView>`, and leave `OwnerView` as it is. Where the repeated city of each owner is a problem in a JSON response, let the list hold a summary without the city, such as [`OwnerSummary`](#choosing-the-fields).

**When a list of children holds the entity.** `List<Pet>` fits in two cases: the code changes the children and passes them to `update()`, or `Pet` itself holds its owner as a [`Ref`](refs.md). An entity holds no lists, so a child with a list of its own is always a projection.

[One Projection per Entity](#one-projection-per-entity) says how to keep the number of classes small.

### More than One Level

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

A page of twenty owners brings the pets of each owner and the visits of each pet, in [three statements](#how-lists-are-read). It holds twenty owners however many pets they have.

### Sorting and Filtering a List

A list is always complete, and holds every child once, in the order of their primary key. A condition on the query selects parents and never shortens a list: an owner found by the name of one pet has all pets in the list. To [find parents by their children](#columns-the-projection-leaves-out), use a semi-join.

Because the list is complete, the code that uses it can put it in another order or take a part of it: `pet.visits.sortedByDescending { it.visitDate }` in Kotlin, a stream in Java.

### Reading Only Some of the Children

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

### Counting the Children

A count per parent needs no list. A query with a `LEFT JOIN` counts them, and an owner without pets has zero:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionQuery("""
    SELECT o.id, o.first_name, o.last_name, COUNT(p.id) AS pet_count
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

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionQuery("""
    SELECT o.id, o.first_name, o.last_name, COUNT(p.id) AS pet_count
    FROM owner o
    LEFT JOIN pet p ON p.owner_id = o.id
    GROUP BY o.id, o.first_name, o.last_name
    """)
record OwnerWithPetCount(@PK Integer id,
                         String firstName,
                         String lastName,
                         int petCount
) implements Projection<Integer> {}
```

</TabItem>
</Tabs>

### Many-to-Many Lists

In a many-to-many relationship a table of its own connects the two sides. A role does not refer to a user: the rows of `user_role` refer to both. Storm finds such a coupling table itself, so the list needs nothing but its type. With the `UserRole` entity of [Many-to-Many](relationships.md#many-to-many):

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionOf(User::class)
data class UserView(
    val id: Int,
    val name: String,
    val roles: List<Role>
) : Projection<Int>

val users: List<UserView> = orm.projection(UserView::class).findAll()
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionOf(User.class)
record UserView(Integer id,
                String name,
                List<Role> roles
) implements Projection<Integer> {}

List<UserView> users = orm.projection(UserView.class).findAll();
```

</TabItem>
</Tabs>

Storm reads the users, and then the roles of all of them through the coupling table:

```sql
SELECT r.id, r.name, ur.user_id
FROM role r
INNER JOIN user_role ur ON ur.role_id = r.id
WHERE ur.user_id IN (?, ?, ?)
ORDER BY r.id
```

A **coupling table** is an entity whose primary key is its two foreign keys, as `UserRole` has with `UserRolePk(userId, roleId)`. Such a table holds a pair once, so a role is in the list once. Storm knows the entities of the application from the type index that the metamodel processor writes; a project that runs without the processor names the entity with `@Projected(through = ...)`. Everything else is as in any list: a user without roles has an empty list, the elements are entities or projections with lists of their own, and the list can be [joined](#joined-lists).

**Naming the entity.** Where no coupling table connects the two, or more than one does, `@Projected` names the entity whose rows connect them, with `through`. A review has a key of its own, so Storm does not take it for a coupling table:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class Review(
    @PK val id: Int = 0,
    @FK val user: User,
    @FK val product: Product,
    val stars: Int
) : Entity<Int>

@ProjectionOf(User::class)
data class UserView(
    val id: Int,
    val name: String,
    val roles: List<Role>,
    @Projected(through = Review::class) val reviewed: List<Product>
) : Projection<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
record Review(@PK Integer id,
              @FK User user,
              @FK Product product,
              int stars
) implements Entity<Integer> {}

@ProjectionOf(User.class)
record UserView(Integer id,
                String name,
                List<Role> roles,
                @Projected(through = Review.class) List<Product> reviewed
) implements Projection<Integer> {}
```

</TabItem>
</Tabs>

A product is in the list once, however many reviews the user wrote of it.

**The columns of the connecting entity.** To read what the connecting rows hold themselves, such as the stars of a review or the time a role was granted, list those rows. They refer to the user, so they are a list as any other, and each holds the other side:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionOf(UserRole::class)
data class GrantedRole(val role: Role, val grantedAt: Instant) : Data

@ProjectionOf(User::class)
data class UserWithGrants(
    val id: Int,
    val name: String,
    val grants: List<GrantedRole>
) : Projection<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionOf(UserRole.class)
record GrantedRole(Role role, Instant grantedAt) implements Data {}

@ProjectionOf(User.class)
record UserWithGrants(Integer id,
                      String name,
                      List<GrantedRole> grants
) implements Projection<Integer> {}
```

</TabItem>
</Tabs>

**Rows of the same table.** Users that follow users are connected by an entity with two foreign keys to `User`. The path names the one the list follows, and the list holds the users the other key refers to:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class Follow(
    @PK val id: Int = 0,
    @FK val follower: User,
    @FK val followed: User
) : Entity<Int>

@ProjectionOf(User::class)
data class UserView(
    val id: Int,
    val name: String,
    @Projected("followed", through = Follow::class) val followers: List<User>,
    @Projected("follower", through = Follow::class) val following: List<User>
) : Projection<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
record Follow(@PK Integer id,
              @FK User follower,
              @FK User followed
) implements Entity<Integer> {}

@ProjectionOf(User.class)
record UserView(Integer id,
                String name,
                @Projected(value = "followed", through = Follow.class) List<User> followers,
                @Projected(value = "follower", through = Follow.class) List<User> following
) implements Projection<Integer> {}
```

</TabItem>
</Tabs>

### Two Foreign Keys to the Parent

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

### Second-Level Relationships

A list can also hold rows that are further away, such as the visits of an owner. Its path then passes more than one foreign key: a visit refers to a pet, and the pet to an owner:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionOf(Owner::class)
data class OwnerWithVisits(
    val id: Int,
    val lastName: String,
    @Projected("pet.owner") val visits: List<VisitLine>
) : Projection<Int>

@ProjectionOf(Visit::class)
data class VisitLine(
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
                       @Projected("pet.owner") List<VisitLine> visits
) implements Projection<Integer> {}

@ProjectionOf(Visit.class)
record VisitLine(Integer id,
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

**With `through`, a row is in the list once as well.** The types of an owner's pets are reached from the owner through `Pet`, and two pets can have the same type. An owner with two dogs has the type `dog` once:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionOf(Owner::class)
data class OwnerWithTypes(
    val id: Int,
    val lastName: String,
    @Projected(through = Pet::class) val types: List<PetType>
) : Projection<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionOf(Owner.class)
record OwnerWithTypes(Integer id,
                      String lastName,
                      @Projected(through = Pet.class) List<PetType> types
) implements Projection<Integer> {}
```

</TabItem>
</Tabs>

Storm tells the rows apart by their primary key, so two types with the same name are two elements, also when the element leaves out the key. To get one element for every pet, list the pets, each with its type.

A path and `through` can be combined, and the path then starts at the type that `through` names: `@Projected("owner.address.city", through = Pet::class)` gives a city the types of all pets that live there.

**Beyond a many-to-many relationship, nest the lists.** A role does not refer to its users, so no path leads from a permission to a user. Read the roles with their permissions, and combine them in code. Two roles can give the same permission. Each list holds it once, and `distinct()` does the same for the combination:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionOf(User::class)
data class UserWithPermissions(
    val id: Int,
    val name: String,
    val roles: List<RoleWithPermissions>
) : Projection<Int>

@ProjectionOf(Role::class)
data class RoleWithPermissions(
    val id: Int,
    val name: String,
    val permissions: List<Permission>
) : Projection<Int>

val permissions = user.roles.flatMap { it.permissions }.distinct()
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionOf(User.class)
record UserWithPermissions(Integer id,
                           String name,
                           List<RoleWithPermissions> roles
) implements Projection<Integer> {}

@ProjectionOf(Role.class)
record RoleWithPermissions(Integer id,
                           String name,
                           List<Permission> permissions
) implements Projection<Integer> {}

List<Permission> permissions = user.roles().stream()
        .flatMap(role -> role.permissions().stream())
        .distinct()
        .toList();
```

</TabItem>
</Tabs>

### How Lists Are Read

**Statements.** The parents are read by one statement, and each list by one more, for all parents at once. The owners with pets and visits take three statements, however many rows there are. The number follows from the shape of the projection, apart from one more statement per list for each further 1,000 parents.

**Snapshot.** Several statements at `READ COMMITTED` each see the data as it is when they run, so a pet that is added in between can show up under an owner that was read before it. Read in a `REPEATABLE_READ` transaction where all lists have to come from one snapshot.

**Which rows.** A list holds the rows that refer to the projection, and Storm looks for the connection in this order:

1. The entity that `through` names.
2. The elements themselves, where their entity has an `@FK` to the entity of the projection, as the entity or as a `Ref`. The element may leave that key out.
3. The one [coupling table](#many-to-many-lists) between the two.

Where the entity has [more than one foreign key](#two-foreign-keys-to-the-parent) to the entity of the projection, or [reaches it over other tables](#second-level-relationships), the path of `@Projected` names the one to follow.

#### Joined Lists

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

### What a List Does Not Do

| Not possible | Use instead |
|---|---|
| Streaming a projection with lists: `resultFlow` and `getResultStream()` throw | `windows(size)`, where each window is complete, a page, or a projection without the list |
| A projection with lists as the type of an `@FK` | A projection without the list, or a `Ref` |
| A `Set`, a `Map`, an array or a `MutableList` | A `List`, which the code that uses it turns into another shape |
| Going `through` an entity with two foreign keys to the elements | A list of that entity, or of a projection of it |
| Going `through` the rows of a `@ProjectionQuery` to other rows | A list of the rows of the query, each with the other side |
| Writing through a list, such as adding a role to `UserView.roles` | [Write the entity that holds the link](relationships.md#creating-links): insert or remove a `UserRole` |
| A list on an entity, on an inline record, or on a projection without `@ProjectionOf` | A projection of the entity. An entity is one row of its table, for reading and for writing |

A list that `@Json` maps is a [JSON column](json.md), not a list of related rows.

## Which Type to Use

Start with the entity where its own shape fits the read. Storm checks it against the [design budget](entity-design.md#the-budget), which limits the joins and the columns of a read, and one type per table keeps the model small. Add another type where a read needs something the entity does not give:

| You need | Use |
|---|---|
| To write rows, or to read them as the table has them | The `Entity` |
| Parents with lists of their children | A projection of the parent [with a `List`](#projection-with-lists), [one per entity](#one-projection-per-entity) |
| The other side of a many-to-many relationship, such as the roles of a user | A `List` of that side in the projection, which Storm reads [through the coupling table](#many-to-many-lists) |
| Rows two relationships away, such as the visits of an owner | A `List` with [the path to the owner](#second-level-relationships) |
| A relationship inline that the entity holds as a `Ref` | A [projection of the entity](#projection-with-foreign-keys) for a result you return or serialize, [`fetch(...)`](refs.md#resolving-a-ref-as-part-of-the-query) on the query for code that works with the entity |
| Columns of several tables in one flat row, such as a pet with the name of its owner | A projection of the entity, with [the path of each column](#columns-of-other-tables) |
| Fewer columns, because the width of the entity shows in the [slow statement log](sql-logging.md#the-slow-statement-log) or the [performance log](sql-logging.md#the-performance-log) | A [projection of the entity](#projection-of-an-entity) |
| The rows of a database view | A [projection of that view](#projection-of-a-database-view) |
| SQL of your own that several places read | A projection with [`@ProjectionQuery`](#projection-with-custom-sql) |
| A response that keeps its shape while your model changes | A plain class, [filled from the projection](#returning-a-projection-from-a-controller) |
| A count, a sum or another result of one query | A plain data class or record, with [a select clause](queries.md#aggregation) or a [SQL template](sql-templates.md) |
| A SQL template in which Storm writes the columns and joins of your type | A type that implements [`Data`](sql-templates.md#data-interface) |
| The children you query, grouped by their parent | [`resultGroupedBy`](queries.md#grouped-results) on the query for the children |
| Values collected across several tables into one column | [JSON aggregation](json.md#json-aggregation) |

A projection is not for writes. To change a few columns, use the entity of the table: the [`update()` builder](queries.md#updating-rows-by-condition) sets only the columns it names, and an [update of an entity](dirty-checking.md) writes only the columns that changed. To link two rows, or to remove a link, write the [entity that holds the foreign key](relationships.md#creating-links).

### One Projection per Entity

A few classes that you use everywhere can represent the whole data model. Most tables need their entity and nothing else. Where reads need the children as well, add one projection for them, and name it after the entity.

| Class | Represents | How many |
|---|---|---|
| `Owner` | The entity: a row, with the rows it refers to. It serves every write and most reads | One per table |
| `OwnerView` | The owner as most readers want it: its columns, and the lists that belong to it, such as the pets | At most one per entity |
| `CityWithOwners`, `PetWithOwner`, `OwnerSummary` | A variation, named after what it adds, or a summary with fewer columns | Only for a read that shows the need |

**Build projections from each other.** An `OwnerView` holds a list of `PetView`, and a page about one pet reads the same `PetView`, which holds its owner as a `Ref`. Give `PetView` a list of visits, and the owners have the visits of their pets too. [Designing Projections with Lists](#projections-or-entities-in-a-list) says which type fits each relationship, and where the entity saves a class.

**Put a list in `OwnerView` when almost every reader needs it and it stays short**, as the pets of an owner and the lines of an order do. A list is read wherever its projection is read. The owners of a city are many, and few reads of a city need them, so they belong in a variation, `CityWithOwners`, or in a query for the owners.

**Look at the classes you have before you add one.** Many needs take no class of their own:

| Need | Without another class |
|---|---|
| A condition or an order on a column the projection does not hold | The query can [use the column](#columns-the-projection-leaves-out) |
| A list in another order, or a part of it | [Sort or filter the list](#sorting-and-filtering-a-list) where you use it |
| A relationship that one call needs and the entity holds as a `Ref` | [`fetch(...)`](refs.md#resolving-a-ref-as-part-of-the-query) on the query |
| Fewer columns than the class reads | Read the class as it is, and add a summary once a log shows that the width costs time |

**Declare the projection next to its entity**, where every query finds it. A class that is made for one query, such as an owner with the number of pets, belongs next to that query.

## Projection with Custom SQL

`@ProjectionQuery` defines a projection by a query, such as one with joins, aggregates or subqueries that you want to reuse:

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

The SQL is your own, and [schema validation](validation.md#schema-validation) checks it against the database at startup. The database has to accept the query, and the query has to return a column for each field, of a type that fits the field. Write a column that is always null [with a cast](validation.md#a-column-that-is-always-null), as in `CAST(NULL AS DATE) AS last_visit`. Whether the query returns the rows you mean is for a test to show.

A projection of a view or a query declares its foreign keys with `@FK` as well, and refers to entities and projections alike.

### Projection Without Primary Key

Rows without a natural key, such as the groups of an aggregation, use `Projection<Void>`:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionQuery("""
    SELECT visit_date, COUNT(*) AS visit_count, COUNT(DISTINCT pet_id) AS unique_pets
    FROM visit
    GROUP BY visit_date
""")
data class DailyVisits(
    val visitDate: LocalDate,
    val visitCount: Int,
    val uniquePets: Int
) : Projection<Void>
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionQuery("""
    SELECT visit_date, COUNT(*) AS visit_count, COUNT(DISTINCT pet_id) AS unique_pets
    FROM visit
    GROUP BY visit_date
    """)
record DailyVisits(
    LocalDate visitDate,
    int visitCount,
    int uniquePets
) implements Projection<Void> {}
```

</TabItem>
</Tabs>

The id-based operations of the repository, such as `findById`, do not apply to it.

### Other Sources

`@ProjectionOf` can name more than an entity. The type it names is the source of the projection, and it is any type that maps a table or a query by itself:

| Source | Reads |
|---|---|
| An `Entity` | its table |
| A `Projection` or a `Data` class | its table or database view |
| A `Projection` with `@ProjectionQuery` | the rows of the query |

Everything a projection of an entity can do, a projection of another source can do as well. The [recent visits of a pet](#reading-only-some-of-the-children) are a list from a query.

For a query with a window function or a `LIMIT`, the database may compute all of its rows before it applies a condition, also when it reads a list.

## Querying Projections

### From the Projection or from the Entity

A query can start from the projection or from its entity, and returns the same records. It takes the paths of the type it starts from:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// From the projection, with its own fields
val owners = orm.projection(OwnerView::class).findAll()
val davises = orm.projection(OwnerView::class).findAll(OwnerView_.lastName eq "Davis")

// From the entity, with every field of the entity: OwnerView does not hold the city
val ownersInMadison = orm.entity(Owner::class).select(OwnerView::class)
    .where(Owner_.address.city eq madison)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
// From the projection, with its own fields
List<OwnerView> owners = orm.projection(OwnerView.class).findAll();
List<OwnerView> davises = orm.projection(OwnerView.class).findAll(where(OwnerView_.lastName, EQUALS, "Davis"));

// From the entity, with every field of the entity: OwnerView does not hold the city
List<OwnerView> ownersInMadison = orm.entity(Owner.class).select(OwnerView.class)
    .where(Owner_.address.city, EQUALS, madison)
    .getResultList();
```

</TabItem>
</Tabs>

**Start from the projection where its own fields are enough.** It is the shortest form. Start from the entity in three cases:

- The query filters or sorts by a column the projection leaves out.
- The query is a method in the [repository of the entity](#in-the-repository-of-the-entity).
- The projection implements [`Data`](#without-a-key) and not `Projection<ID>`, so it has no repository.

### In the Repository of the Entity

An entity and its projections are shapes of the same rows, so one repository serves them all. Select the projection in the repository of the entity, and give each query a method there:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
interface OwnerRepository : EntityRepository<Owner, Int> {

    fun findAllByCity(city: City): List<Owner> =
        findAll(Owner_.address.city eq city)

    fun findViewById(id: Int): OwnerView? =
        select(OwnerView::class).where(id).optionalResult

    fun findAllViewByCity(city: City): List<OwnerView> =
        select(OwnerView::class)
            .where(Owner_.address.city eq city)
            .orderBy(Owner_.lastName)
            .resultList
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
interface OwnerRepository extends EntityRepository<Owner, Integer> {

    default List<Owner> findAllByCity(City city) {
        return findAll(where(Owner_.address.city, EQUALS, city));
    }

    default Optional<OwnerView> findViewById(int id) {
        return select(OwnerView.class).where(id).getOptionalResult();
    }

    default List<OwnerView> findAllViewByCity(City city) {
        return select(OwnerView.class)
            .where(Owner_.address.city, EQUALS, city)
            .orderBy(Owner_.lastName)
            .getResultList();
    }
}
```

</TabItem>
</Tabs>

A service then takes one repository for its owners, and a read moves from `Owner` to `OwnerView` without moving to another class. The method name says which shape it returns, at the place where [`Ref`](repositories.md#reading-method-names) goes: `findAllByCity` returns `Owner`, `findAllViewByCity` returns `OwnerView`.

The conditions and the order take the paths of the entity, `Owner_`, whichever shape the query returns. They reach the tables the projection leaves out as well, such as `Owner_.address.city.name`.

**Choose the repository by what the query starts from, and the type by what it returns.** A query selects a projection wherever it holds the entity of that projection, so a query on `Pet` selects `OwnerView` as it selects `Owner`:

| Query | Returns |
|---|---|
| `owners.select(OwnerView::class)` | One row per owner |
| `pets.select(OwnerView::class)` | The owner of each pet, so an owner with two pets twice and an owner without pets not at all |
| `owners.select(PetView::class)` | An error, before a statement is sent: an owner does not refer to its pets |

A list of owners therefore belongs in the repository of the owners, also when [a pet decides which owners](queries.md#filtering-by-related-rows) are part of it. Code without a repository selects the same way with `orm.selectFrom(...)`; see [Selecting Another Type](queries.md#selecting-another-type).

### ProjectionRepository

A projection that has no entity has a repository of its own: one of a [database view](#projection-of-a-database-view) or of a [query](#projection-with-custom-sql). `ProjectionRepository` is the read-only counterpart of `EntityRepository`, and Spring and Ktor find and inject these interfaces as they do for an entity:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
interface BasketSummaryRepository : ProjectionRepository<BasketSummary, Int> {

    fun findAllAbove(price: BigDecimal): List<BasketSummary> =
        findAll(BasketSummary_.totalPrice greater price)
}

val basketSummaries = orm.repository<BasketSummaryRepository>()
```

</TabItem>
<TabItem value="java" label="Java">

```java
interface BasketSummaryRepository extends ProjectionRepository<BasketSummary, Integer> {

    default List<BasketSummary> findAllAbove(BigDecimal price) {
        return findAll(where(BasketSummary_.totalPrice, GREATER_THAN, price));
    }
}

BasketSummaryRepository basketSummaries = orm.repository(BasketSummaryRepository.class);
```

</TabItem>
</Tabs>

Every projection of an entity has the built-in one, which `orm.projection(...)` returns. The examples below use it:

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

// Fetch all, or those with the given keys
val allOwners = ownerViews.findAll()
val someOwners = ownerViews.findAllById(listOf(1, 2, 3))

// Read all in windows of 500, each complete (collect from a coroutine)
ownerViews.windows(500).collect { window ->
    window.content().forEach { println(it.firstName) }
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

// Fetch all, or those with the given keys
List<OwnerView> allOwners = ownerViews.findAll();
List<OwnerView> someOwners = ownerViews.findAllById(List.of(1, 2, 3));

// Read all in windows of 500, each complete
ownerViews.windows(500).forEach(window ->
    window.content().forEach(o -> System.out.println(o.firstName())));
```

</TabItem>
</Tabs>

### Query Builder

Use the `select()` method for type-safe queries with the generated metamodel:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Filter and sort
val owners = ownerViews.select()
    .where(OwnerView_.lastName eq "Davis")
    .orderBy(OwnerView_.firstName)
    .resultList

// Filter through a foreign key
val pets = orm.projection(PetWithOwner::class).select()
    .where(PetWithOwner_.owner.lastName eq "Davis")
    .resultList

// Count with a filter
val count = ownerViews.selectCount()
    .where(OwnerView_.lastName eq "Davis")
    .singleResult
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Filter and sort
List<OwnerView> owners = ownerViews.select()
    .where(OwnerView_.lastName, EQUALS, "Davis")
    .orderBy(OwnerView_.firstName)
    .getResultList();

// Filter through a foreign key
List<PetWithOwner> pets = orm.projection(PetWithOwner.class).select()
    .where(PetWithOwner_.owner.lastName, EQUALS, "Davis")
    .getResultList();

// Count with a filter
long count = ownerViews.selectCount()
    .where(OwnerView_.lastName, EQUALS, "Davis")
    .getSingleResult();
```

</TabItem>
</Tabs>

### Columns the Projection Leaves Out

A projection decides what a row holds, not what a query can ask. A query that starts from the entity takes every path of the entity, also one that leads to another table:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// OwnerView does not hold the city of an owner
val owners = orm.entity(Owner::class).select(OwnerView::class)
    .where(Owner_.address.city.name eq "Madison")
    .orderBy(Owner_.lastName)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
// OwnerView does not hold the city of an owner
List<OwnerView> owners = orm.entity(Owner.class).select(OwnerView.class)
    .where(Owner_.address.city.name, EQUALS, "Madison")
    .orderBy(Owner_.lastName)
    .getResultList();
```

</TabItem>
</Tabs>

```sql
SELECT o.id, o.first_name, o.last_name
FROM owner o
INNER JOIN city c ON o.city_id = c.id
WHERE c.name = ?
ORDER BY o.last_name
```

A query that starts from the projection can use the paths of the entity as well, for the columns of the entity's own table:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val owners = ownerViews.select {
    where(Owner_.telephone eq "6085551023")
}.resultList
```

The block takes the paths of the entity as they are. A chained query takes them after `widen()`: `ownerViews.select().widen().where(Owner_.telephone eq "6085551023")`.

</TabItem>
<TabItem value="java" label="Java">

```java
List<OwnerView> owners = ownerViews.select()
    .widen()
    .where(Owner_.telephone, EQUALS, "6085551023")
    .getResultList();
```

`widen()` lets the query take paths that start at another type than the one it reads, here the entity.

</TabItem>
</Tabs>

A path to another table works there only if the projection reads that table too. `OwnerView` does not read the city, so `Owner_.address.city.name` is an error before a statement is sent. Start from the entity for such a condition.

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

### ProjectionRepository Methods

| Method | Description |
|--------|-------------|
| `count()` | Count all projections |
| `findById(id)` | Find by primary key; returns null (Kotlin) or an empty `Optional` (Java) if not found |
| `getById(id)` | Get by primary key, throws if not found |
| `existsById(id)` | Check if projection exists |
| `findAll()` | Fetch all as a list |
| `findAllById(ids)` | Fetch multiple by IDs |
| `page(...)`, `slice(...)`, `scroll(...)` | Read a part of the rows; see [Pagination and Scrolling](pagination-and-scrolling.md) |
| `windows(size)` | Read all rows in windows, each complete; see [Windows](batch-streaming.md#windows) |
| `select()` | Query builder for filtering |
| `select().whereId(ids)` | Query builder for the rows with these IDs |
| `select().resultFlow` | Lazy Flow of all projections (Kotlin), without [lists](#what-a-list-does-not-do) |
| `select().getResultStream()` | Lazy Stream of all projections (Java), without [lists](#what-a-list-does-not-do) |
| `selectCount()` | Query builder for counting |

There are no `insert`, `update`, `remove` or `upsert` methods, so a write does not compile.

## Working with Refs

A projection that only needs the key of a related row holds it as `Ref<T>`, which costs no join. That is the form for the [parent of a row](#projections-or-entities-in-a-list): `PetView` is the element of the list in `OwnerView`, and read by itself it still knows its owner. The key is there without a query, and the owner is one call away:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionOf(Pet::class)
data class PetView(
    val id: Int,
    val name: String,
    val owner: Ref<Owner>
) : Projection<Int>

val pet = orm.projection(PetView::class).getById(1)

// The key, without loading the owner
val ownerId = pet.owner.entityId()  // import st.orm.template.entityId

// The owner, by a query of its own
val owner = pet.owner.fetch()

// The owner with all pets
val ownerWithPets = orm.projection(OwnerView::class).getById(ownerId)
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionOf(Pet.class)
record PetView(Integer id,
               String name,
               Ref<Owner> owner
) implements Projection<Integer> {}

PetView pet = orm.projection(PetView.class).getById(1);

// The key, without loading the owner
Integer ownerId = Ref.entityId(pet.owner());

// The owner, by a query of its own
Owner owner = pet.owner().fetch();

// The owner with all pets
OwnerView ownerWithPets = orm.projection(OwnerView.class).getById(ownerId);
```

</TabItem>
</Tabs>

Refer to the entity, which is the type the rest of the code uses for a reference to an owner. A `Ref` can also name a projection: `Ref<OwnerView>` fetches the owner with the pets.

See [Refs](refs.md) for the full lifecycle, including detached refs and fetch semantics.

## Identifying the Row of a Record

An `Owner` and an `OwnerView` with the same id are the same row, read in two shapes. Code that works with any type, such as an audit log or a link to a page, asks the model which row a record holds: `source` is the type whose rows are read, and `id` is the value that `findById` takes.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
fun rowName(orm: ORMTemplate, record: Data): String {
    val model = orm.model(record.javaClass.kotlin)
    return "${model.source.simpleName}/${model.id(record)}"
}

rowName(orm, owner)      // Owner/1
rowName(orm, ownerView)  // Owner/1
```

</TabItem>
<TabItem value="java" label="Java">

```java
@SuppressWarnings("unchecked")
static <T extends Data> String rowName(ORMTemplate orm, T record) {
    var model = orm.model((Class<T>) record.getClass());
    return model.source().getSimpleName() + "/" + model.id(record);
}

rowName(orm, owner);      // Owner/1
rowName(orm, ownerView);  // Owner/1
```

</TabItem>
</Tabs>

An entity is its own source, and so is a projection without `@ProjectionOf`. The id is `null` for a projection that leaves out its primary key, because the record does not hold it. The `primaryKeyType` of such a model is `Void`, so code can tell by the type alone.

The id of an entity is the value it declares as its key. Where that key is a foreign key, it is the row or the `Ref` it refers to: a `UserProfile` with `@PK @FK val user: User` has a `User` as its id, while a projection of it has the `Int` of that user.

## Returning a Projection from a Controller

A controller can return a projection as it is. It is a plain data class or record, its lists are read when the query returns, and nothing is loaded while the JSON is written. Who reads the response decides whether you return the projection or map it:

| Who reads the response | Return |
|---|---|
| Your own frontend, released together with the server | The projection. A second class with the same fields only adds code that copies them |
| Other teams, customers, or older versions of an app | A class of its own. It keeps its shape while your entities and projections change |

One function fills that class from the projection:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class OwnerResponse(
    val id: Int,
    val name: String,
    val pets: List<String>
)

fun OwnerView.toResponse() = OwnerResponse(
    id = id,
    name = "$firstName $lastName",
    pets = pets.map { it.name }
)
```

</TabItem>
<TabItem value="java" label="Java">

```java
record OwnerResponse(Integer id,
                     String name,
                     List<String> pets
) {
    static OwnerResponse of(OwnerView owner) {
        return new OwnerResponse(
                owner.id(),
                owner.firstName() + " " + owner.lastName(),
                owner.pets().stream().map(PetView::name).toList());
    }
}
```

</TabItem>
</Tabs>

The function can join two fields, compute one or leave a level out, and the compiler checks it. A projection reads columns as they are, under [the names you give them](#columns-of-other-tables).

**Let a response hold projections instead of entities.** A field that you add to an entity shows up in every response that holds the entity, also where the entity is an element of a list or a field such as `val city: City`. A projection shows the fields it declares and no others.

**A `Ref` needs Storm's JSON module.** It writes the key: `"owner": 1`. Register the module as described in [Serialization](serialization.md). A projection without a `Ref` needs no module.

## Rules

[Record validation](validation.md#record-validation) checks these rules at startup. The metamodel processor reports a violation earlier, as a compile error, where the declarations alone are enough to tell. A build without the processor has neither: the validation at startup reads the types from an index that the processor writes, so Storm checks a projection when it is first used.

### Components

For a projection with `@ProjectionOf`:

- Every component, a list apart, reads a component of the source: the one of its own name, or the one at the path that `@Projected` names. To read a column that no entity maps, name the table with [`@DbTable`](#mapping-to-custom-tables) instead.
- A path follows foreign keys to one row. It does not pass a list, nor a foreign key to a sealed entity, whose components differ per row. A component is nullable where a foreign key on its path is.
- `@PK`, `@FK` and `@UK` are optional. A component is the key that the source component is, and an annotation that says the same changes nothing. This holds for every source: an entity, a projection that maps a view or a query, or a `Data` type. A Kotlin projection of a Java record is the exception: KSP does not see the annotations of the record, so the projection repeats them for its [metamodel](metamodel.md) to have the keys.
- A component that a path reads from another row is no key of the projection, except that a foreign key stays one. `@PK` or `@UK` on such a component is an error.
- The primary key keeps the type it has on the source. A projection may leave it out, unless it has a list or a foreign key refers to it.
- A foreign key keeps its target. Its type is the entity that key refers to, a projection of it, or a `Ref`. It is nullable where the foreign key of the source is.
- An inline record has the type it has on the source.
- A component may select a conversion of its own with `@Convert` or `@Json`.
- `@Projected` states a path, a type to go through or `joined`, and the last two apply to lists only. Without `@ProjectionOf` on the type it is an error.
- A projection that maps a component by path can be the foreign key of another projection with `@ProjectionOf`. An entity, or a projection that maps a table by itself, refers to it as a `Ref`.
- A projection that maps a component by path is read from the rows of its source, which a query holds once. A query whose own table is the source, or refers to it by a foreign key it joins, selects the projection from those rows, and a join of the projection is refused there. Join the entity to add other rows of it.

A projection without `@ProjectionOf` maps a view, a table or a query by itself. It has no source to take its keys from, so it declares its own `@PK` and `@FK`.

### Sources

- A projection reads the rows of its source, so `@ProjectionOf` cannot be combined with `@DbTable` or `@ProjectionQuery`, and the source is not a type with `@ProjectionOf` itself.
- The source is a record or data class, not a sealed entity or one of its subtypes, and so is the element of a list.
- The elements of a list have a primary key, or their source has, which orders them. The source of the projection that holds the list has one as well. Any other source may do without.
- The path of a list ends at a foreign key to the source of the projection. It starts at the source of the elements, or at the type that `through` names.
- `through` names a type that maps a table or a query by itself and leads to the source of the projection. A list that holds other rows than those of the named type needs the primary key of that type, and one more foreign key from it to the source of the elements. The named type then maps a table and not a query.
- A coupling table is an entity whose primary key is made of its two foreign keys, by the column names it declares or by the default names. Two entities that map the same table by the same columns are one coupling table.

### The ID Type Parameter

`Projection<ID>` declares the projection's row identity type: the type the id-based operations work with, such as `findById`, `ref(id)`, and `findAllById`. When the primary key component is a foreign key, the row identity is the referenced table's key rather than the component value. A projection with `@PK @FK val basket: Basket` is identified by the basket's `Int` key, so it declares `Projection<Int>`.

Unlike entities, projections expose no `id()` accessor: a projection's row identity is not always derivable from its components. It may differ in type from the primary key component, as above, or it may not be among the mapped columns at all. Operations that need the id of a projection instance take it explicitly, as in `Ref.of(projection, id)`. For a projection that maps its primary key, [the model](#identifying-the-row-of-a-record) reads the id from the record.

Storm validates the declared type argument against the mapped primary key: a projection that maps the primary key must not declare `Void`, and the declared type must match the key's row identity type. A projection without a primary key component may still declare a row identity type. This supports typed detached refs, while the id-based repository operations require the mapped key.
