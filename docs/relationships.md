# Relationships

import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

A relationship has two directions, and Storm reads both. The database owns your data model, and your entities capture it as immutable classes:

- **The row you refer to.** A `User` declares its `City` with `@FK`. Every read of a user joins the city and returns it with the user, fully populated.
- **The rows that refer to you.** The pets of an owner are a `List` in a projection of `Owner`. Storm finds them by the foreign key that `Pet` declares, for all owners of the result at once. See [One-to-Many](#one-to-many).

Both are ways to read. A relationship is always **written through one entity: the one that holds the foreign key**. A pet is linked to an owner by writing the `Pet`, and a role to a user by writing a `UserRole`. See [Creating and Removing Links](#creating-links).

This design enables:

- **Loading you can count.** An entity and everything behind its foreign keys is one statement, and a list is one more. Nothing loads behind your back. See [Statements per Call](#statements-per-call).
- **Type-safe path expressions.** Filter on joined fields with full IDE support, including auto-completion across relationships: `User_.city.name eq "Sunnyvale"`
- **Concise syntax.** No manual joins, no fetch configuration, no lazy loading surprises.
- **Predictable behavior.** What you define is what you get. The entity structure *is* the query structure.

```kotlin
// Define the relationships once
data class Country(
    @PK val code: String,
    val name: String
) : Entity<String>

data class City(
    @PK val id: Int = 0,
    val name: String,
    @FK val country: Country
) : Entity<Int>

data class User(
    @PK val id: Int = 0,
    val name: String,
    @FK val city: City      // Auto-joins City, Country, and all nested relationships
) : Entity<Int>

// Query with type-safe access to nested fields throughout the entire entity graph
val users = orm.findAll(User_.city.country.code eq "US")

// Result: fully populated User with City and Country included
users.forEach { println("${it.name} lives in ${it.city.name}, ${it.city.country.name}") }
```

All relationship types are supported through the `@FK` annotation.

---

## One-to-One / Many-to-One

The most common relationship type. A foreign key field on one entity points to the primary key of another. Storm automatically generates a JOIN when querying and populates the referenced entity in the result.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

Use `@FK` to reference another entity:

```kotlin
data class City(
    @PK val id: Int = 0,
    val name: String,
    val population: Long
) : Entity<Int>

data class User(
    @PK val id: Int = 0,
    val email: String,
    @FK val city: City  // Many users belong to one city
) : Entity<Int>
```

When you query a `User`, the related `City` is automatically loaded:

```kotlin
val user = orm.get(User_.id eq userId)
println(user.city.name)  // City is already loaded
```

</TabItem>
<TabItem value="java" label="Java">

Use `@FK` to reference another entity:

```java
record City(@PK Integer id,
            String name,
            long population
) implements Entity<Integer> {}

record User(@PK Integer id,
            String email,
            @FK City city  // Many users belong to one city
) implements Entity<Integer> {}
```

When you query a `User`, the related `City` is automatically loaded:

```java
Optional<User> user = orm.entity(User.class)
    .select()
    .where(User_.id, EQUALS, userId)
    .getOptionalResult();

user.ifPresent(u -> System.out.println(u.city().name()));  // City is already loaded
```

</TabItem>
</Tabs>

---

## Nullable Relationships

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

When a foreign key can be null (the referenced entity is optional), Storm uses a LEFT JOIN instead of an INNER JOIN. This ensures that parent rows are still returned even when the referenced entity does not exist.

```kotlin
data class User(
    @PK val id: Int = 0,
    val email: String,
    @FK val city: City?  // Nullable = LEFT JOIN
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

In Java, use `@Nullable` on foreign key fields to indicate that the referenced entity is optional. Storm switches from INNER JOIN to LEFT JOIN for nullable foreign keys.

```java
record User(@PK Integer id,
            String email,
            @Nullable @FK City city  // Nullable = LEFT JOIN
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

---

## One-to-Many

An entity holds no collection on the "one" side of a relationship, which keeps entities stateless and avoids the lazy-loading pitfalls found in traditional ORMs. The read decides instead:

| You want | Read |
|---|---|
| The children of one parent | The "many" side, filtered by the parent |
| Parents with their children | A [projection with a list](projections.md#projection-with-lists) |
| The children you query, grouped by their parent | The "many" side, grouped by the path to the parent |

### The Children of a Parent

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Find all users in a city
val usersInCity: List<User> = orm.findAll(User_.city eq city)
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Find all users in a city
List<User> usersInCity = orm.entity(User.class)
    .select()
    .where(User_.city, EQUALS, city)
    .getResultList();
```

</TabItem>
</Tabs>

This is a query like any other, so it takes conditions, an order and a limit.

### Parents with Their Children

A [projection of an entity](projections.md#projection-of-an-entity) describes what a read returns, and can hold a `List` of the children. A `Pet` declares `@FK val owner: Owner`, and that foreign key connects the list:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionOf(Owner::class)
data class OwnerView(
    val id: Int,
    val name: String,
    val pets: List<PetView>
) : Projection<Int>

@ProjectionOf(Pet::class)
data class PetView(
    val id: Int,
    val name: String,
    val owner: Ref<Owner>
) : Projection<Int>

val owners: List<OwnerView> = orm.projection(OwnerView::class).findAll()
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionOf(Owner.class)
record OwnerView(Integer id,
                 String name,
                 List<PetView> pets
) implements Projection<Integer> {}

@ProjectionOf(Pet.class)
record PetView(Integer id,
               String name,
               Ref<Owner> owner
) implements Projection<Integer> {}

List<OwnerView> owners = orm.projection(OwnerView.class).findAll();
```

</TabItem>
</Tabs>

An owner without pets is part of the result, with an empty list. The pets of all owners are read by one statement, so there is no N+1.

**The parent holds its children as a list, and a child holds its parent as a `Ref`.** The `Ref` is the key of the owner, which the list reads in any case. A page about one pet reads the same `PetView` and knows its owner. With the whole `Owner` there, every pet would read and repeat it.

**A list is for rows that belong to the parent.** The pets of an owner are few, and a reader of an owner wants to see them. The users of a city are many, and a user does not belong to a city: the city is a property of the user. Query them [by their city](#the-children-of-a-parent), or add a variation such as `CityWithUsers` for the one read that shows them. [Designing Projections with Lists](projections.md#projections-or-entities-in-a-list) has the choice for each relationship.

A list can also hold rows that are two or more relationships away, such as the visits of the pets of an owner. See [Second-Level Relationships](projections.md#second-level-relationships) for the path, and [One-to-Many and Many-to-Many](projections.md#projection-with-lists) for pages of parents, more than one level, and sorting or limiting a list.

### Children Grouped by Their Parent

A query for the children can return them grouped. It keeps the entities, and the condition of the query decides which children are part of a group:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// The users of a domain, by city
val usersByCity: Map<City, List<User>> = orm.entity(User::class)
    .select()
    .where(User_.email like "%@example.com")
    .resultGroupedBy(User_.city)
```

</TabItem>
<TabItem value="java" label="Java">

```java
// The users of a domain, by city
Map<City, List<User>> usersByCity = orm.entity(User.class)
    .select()
    .where(User_.email, LIKE, "%@example.com")
    .getResultGroupedBy(User_.city);
```

</TabItem>
</Tabs>

The grouping starts from the children, so a city without a matching user is not part of the map. The select is the same as without the grouping, and the cities are read by the join it already has. See [Grouped Results](queries.md#grouped-results) for the order of the map and for grouping by a `Ref`.

---

## Many-to-Many

Use a join entity with composite primary key. Each of its rows is one link between a user and a role:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class UserRolePk(
    val userId: Int,
    val roleId: Int
)

data class UserRole(
    @PK val userRolePk: UserRolePk,
    @FK val user: User,
    @FK val role: Role
) : Entity<UserRolePk> {
    constructor(user: User, role: Role) : this(UserRolePk(user.id, role.id), user, role)
}
```

The columns of the foreign keys are part of the primary key. The primary key writes them, and the foreign keys load the related entities. The second constructor takes the two entities and derives the key from them. Use it wherever you [create a link](#linking-through-a-join-entity).

Query through the join entity:

```kotlin
// Find all roles for a user
val userRoles: List<UserRole> = orm.findAll(UserRole_.user eq user)
val roles: List<Role> = userRoles.map { it.role }

// Find all users with a specific role
val userRoles: List<UserRole> = orm.findAll(UserRole_.role eq role)
val users: List<User> = userRoles.map { it.user }

// Find roles for many users at once, grouped per user
val rolesByUser: Map<User, List<Role>> = orm.entity(UserRole::class)
    .select()
    .where(UserRole_.user inList users)
    .resultGroupedBy(UserRole_.user)
    .mapValues { (_, userRoles) -> userRoles.map { it.role } }
```

For more control, use explicit join queries:

```kotlin
val roles: List<Role> = orm.entity(Role::class)
    .select()
    .innerJoin<UserRole>().on<Role>()
    .where(UserRole_.user eq user)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
record UserRolePk(Integer userId, Integer roleId) {}

record UserRole(@PK UserRolePk userRolePk,
                @FK User user,
                @FK Role role
) implements Entity<UserRolePk> {

    public UserRole(User user, Role role) {
        this(new UserRolePk(user.id(), role.id()), user, role);
    }
}
```

The columns of the foreign keys are part of the primary key. The primary key writes them, and the foreign keys load the related entities. The second constructor takes the two entities and derives the key from them. Use it wherever you [create a link](#linking-through-a-join-entity).

Query through the join entity:

```java
// Find all roles for a user
List<UserRole> userRoles = orm.entity(UserRole.class)
    .select()
    .where(UserRole_.user, EQUALS, user)
    .getResultList();

List<Role> roles = userRoles.stream()
    .map(UserRole::role)
    .toList();

// Find roles for many users at once, grouped per user
Map<User, List<UserRole>> rolesByUser = orm.entity(UserRole.class)
    .select()
    .where(UserRole_.user, IN, users)
    .getResultGroupedBy(UserRole_.user);
```

For more control, use explicit join queries:

```java
List<Role> roles = orm.entity(Role.class)
    .select()
    .innerJoin(UserRole.class).on(Role.class)
    .where(UserRole_.user, EQUALS, user)
    .getResultList();
```

</TabItem>
</Tabs>

To read users together with their roles, use a [projection with a list](projections.md#many-to-many-lists). Storm finds the join entity itself, because its primary key is its two foreign keys, and the list holds the roles. A `Role` does not refer to a user, so the list can hold the entity itself. A user without roles is part of the result:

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

The columns of the join entity itself, such as the time a role was granted, are read with a [list of the join entity](projections.md#many-to-many-lists). A join entity with a key of its own, or one between rows of the same table, is named with `@Projected(through = ...)`.

---

## Creating and Removing Links {#creating-links}

In the database, a link between two rows is a foreign key, and one table holds it. Storm follows that: the entity with the `@FK` holds the link, and writing that entity is the only way to create, change or remove it.

| | One-to-many: the pets of an owner | Many-to-many: the roles of a user |
|---|---|---|
| **The link is held by** | `Pet`, in its `owner` | `UserRole`, one row per link |
| **Create** | Insert the pet with its owner | Insert a `UserRole` with the user and the role |
| **Change** | Update the pet with another owner | Remove the `UserRole` and insert another |
| **Remove** | Remove the pet, or update it with `null` where the owner is nullable | Remove the `UserRole` |

**A list never writes.** `OwnerView.pets` and `UserView.roles` show the links that exist. A projection is read-only, and its repository has no `insert` or `update`. There is one place to write a link, so there are no two sides to keep in step, and no rule about which side wins.

### Linking a Child to Its Parent

The child names its parent:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Create the link: insert the pet with its owner
val pet = orm insert Pet(name = "Rex", owner = owner)

// Change the link: update the pet with another owner
orm update pet.copy(owner = newOwner)
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Create the link: insert the pet with its owner
var pet = orm.entity(Pet.class)
    .insertAndFetch(Pet_.builder().name("Rex").owner(owner).build());

// Change the link: update the pet with another owner
orm.entity(Pet.class).update(Pet_.builder(pet).owner(newOwner).build());
```

</TabItem>
</Tabs>

### Linking Through a Join Entity

A row of the join entity names both sides. Its constructor takes the two entities, so the code never writes the key itself:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Create the link: the user has the role
orm insert UserRole(user, role)

// Remove the link: the user and the role stay
orm remove UserRole(user, role)

// Remove every role of a user
orm.removeAllBy(UserRole_.user, user)
```

</TabItem>
<TabItem value="java" label="Java">

```java
var userRoles = orm.entity(UserRole.class);

// Create the link: the user has the role
userRoles.insert(new UserRole(user, role));

// Remove the link: the user and the role stay
userRoles.remove(new UserRole(user, role));

// Remove every role of a user
userRoles.removeAllBy(UserRole_.user, user);
```

</TabItem>
</Tabs>

- **The constructor keeps the key and the foreign keys equal.** The key and the foreign keys share their columns. Passing them separately states each value twice, and where they differ, the row gets the value of the key. Storm reads rows through the primary constructor in Kotlin and the canonical constructor in Java, so the second one is only for your own code.
- **To replace a role, remove one row and insert another**, in one [transaction](transactions.md). The two foreign keys are the key of the row, so an `update` of a `UserRole` with another role writes nothing.
- **A link exists once.** Inserting the same pair again is refused by the primary key with an `IntegrityViolationException`.
- **A column of the link itself is one more parameter.** A `UserRole` with a `grantedAt` takes the user, the role and the time.

When the user is new as well, a [write set](write-sets.md#junction-tables) inserts the user and the links in one call:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val alice = User(name = "Alice")   // not in the database yet

// Inserts the user first, then the two links with the generated key
orm.writeSet().insert(UserRole(alice, admin), UserRole(alice, editor))
```

</TabItem>
<TabItem value="java" label="Java">

```java
var alice = User_.builder().name("Alice").build();   // not in the database yet

// Inserts the user first, then the two links with the generated key
orm.writeSet().insert(new UserRole(alice, admin), new UserRole(alice, editor));
```

</TabItem>
</Tabs>

---

## Composite Foreign Keys

When referencing an entity with a composite primary key, Storm automatically generates multi-column join conditions:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Entity with composite PK
data class UserRolePk(
    val userId: Int,
    val roleId: Int
)

data class UserRole(
    @PK val pk: UserRolePk,
    @FK val user: User,
    @FK val role: Role,
    val grantedAt: Instant
) : Entity<UserRolePk>

// Entity referencing the composite PK entity
data class AuditLog(
    @PK val id: Int = 0,
    val action: String,
    @FK val userRole: UserRole?  // References entity with composite PK
) : Entity<Int>
```

Storm generates a multi-column join condition:

```sql
LEFT JOIN user_role ur
  ON al.user_id = ur.user_id
  AND al.role_id = ur.role_id
```

**Custom column names:** Use `@DbColumn` annotations to specify custom FK column names:

```kotlin
data class AuditLog(
    @PK val id: Int = 0,
    val action: String,
    @FK @DbColumn("audit_user_id") @DbColumn("audit_role_id") val userRole: UserRole?
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Entity with composite PK
record UserRolePk(Integer userId, Integer roleId) {}

record UserRole(@PK UserRolePk pk,
                @FK User user,
                @FK Role role,
                Instant grantedAt
) implements Entity<UserRolePk> {}

// Entity referencing the composite PK entity
record AuditLog(@PK Integer id,
                String action,
                @Nullable @FK UserRole userRole  // References entity with composite PK
) implements Entity<Integer> {}
```

Storm generates a multi-column join condition:

```sql
LEFT JOIN user_role ur
  ON al.user_id = ur.user_id
  AND al.role_id = ur.role_id
```

**Custom column names:** Use `@DbColumn` annotations to specify custom FK column names:

```java
record AuditLog(@PK Integer id,
                String action,
                @Nullable @FK @DbColumn("audit_user_id") @DbColumn("audit_role_id")
                UserRole userRole
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

---

## Self-Referential Relationships

When an entity references itself (e.g., employees with managers, categories with parents), eager loading would recurse infinitely. Use `Ref<T>` to break the cycle. `Ref` stores only the foreign key value without loading the referenced entity, so Storm stops the JOIN chain at that point.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class Employee(
    @PK val id: Int = 0,
    val name: String,
    @FK val manager: Ref<Employee>?  // Self-reference with Ref
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
record Employee(@PK Integer id,
                String name,
                @Nullable @FK Ref<Employee> manager  // Self-reference with Ref
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

---

## Primary Key as Foreign Key

Sometimes a table's primary key is also a foreign key to another entity. This is common for:

- **Dependent one-to-one relationships** where a child entity cannot exist without its parent
- **Extension tables** that add optional data to an existing entity
- **Specialized subtypes** in a table-per-subtype inheritance strategy (see [Polymorphism](polymorphism.md))

Use both `@PK` and `@FK` annotations on the same field, with `generation = NONE` since the key value comes from the related entity rather than being auto-generated:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class UserProfile(
    @PK(generation = NONE) @FK val user: User,  // PK is also FK to User
    val bio: String?,
    val avatarUrl: String?,
    val theme: Theme?
) : Entity<User>
```

The `generation = NONE` tells Storm that the primary key is not auto-generated; the value must be provided when inserting. This is necessary because the key comes from the related `User` entity.

**Column name resolution:** When both `@PK` and `@FK` are present, Storm resolves the column name in this order:

1. Explicit name in `@PK` (e.g., `@PK("user_profile_id")`)
2. Explicit name in `@DbColumn`
3. Foreign key naming convention (default)

For a field named `user`, the FK convention produces `user_id`. To override this, specify the name explicitly:

```kotlin
@PK("user_profile_id", generation = NONE) @FK val user: User  // Uses "user_profile_id"
```

The entity's type parameter is the related entity type (`User`), not a primitive key type. This reflects that the `UserProfile` is uniquely identified by its associated `User`.

When inserting, provide the related entity:

```kotlin
val profile = UserProfile(
    user = existingUser,
    bio = "Software developer",
    avatarUrl = null,
    theme = Theme.DARK
)
orm.insert(profile)
```

Storm extracts the primary key from the `User` entity and uses it as the value for the `user_id` column.

</TabItem>
<TabItem value="java" label="Java">

```java
record UserProfile(@PK(generation = NONE) @FK User user,  // PK is also FK to User
                   @Nullable String bio,
                   @Nullable String avatarUrl,
                   @Nullable Theme theme
) implements Entity<User> {}
```

The `generation = NONE` tells Storm that the primary key is not auto-generated; the value must be provided when inserting. This is necessary because the key comes from the related `User` entity.

**Column name resolution:** When both `@PK` and `@FK` are present, Storm resolves the column name in this order:

1. Explicit name in `@PK` (e.g., `@PK("user_profile_id")`)
2. Explicit name in `@DbColumn`
3. Foreign key naming convention (default)

For a field named `user`, the FK convention produces `user_id`. To override this, specify the name explicitly:

```java
@PK(value = "user_profile_id", generation = NONE) @FK User user  // Uses "user_profile_id"
```

The entity's type parameter is the related entity type (`User`), not a primitive key type. This reflects that the `UserProfile` is uniquely identified by its associated `User`.

When inserting, provide the related entity:

```java
var profile = new UserProfile(existingUser, "Software developer", null, Theme.DARK);
orm.entity(UserProfile.class).insert(profile);
```

Storm extracts the primary key from the `User` entity and uses it as the value for the `user_id` column.

</TabItem>
</Tabs>

### Key Chains

The referenced entity's primary key may itself be a foreign key, or a compound key record. Storm follows this *key chain* to its terminal columns. A dependent one-to-one on an entity that is itself a dependent one-to-one works the same way as the single-level case:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class ProfileAudit(
    @PK(generation = NONE) @FK val profile: UserProfile,  // UserProfile's own PK is the FK to User
    val remark: String
) : Entity<UserProfile>
```

</TabItem>
<TabItem value="java" label="Java">

```java
record ProfileAudit(@PK(generation = NONE) @FK UserProfile profile,  // UserProfile's own PK is the FK to User
                    String remark
) implements Entity<UserProfile> {}
```

</TabItem>
</Tabs>

The foreign key spans the same columns as the terminal key of the chain: a single-column chain resolves to one column named by the FK convention (`profile_id` here), and a compound key contributes the referenced key's column names. Circular key chains are rejected at model construction with a clear error.

---

## Relationship Loading Behavior

Storm loads the complete reachable entity graph in a single query using JOINs, unless a relationship is explicitly broken with `Ref`:

```kotlin
data class Order(
    @PK val id: Int = 0,
    @FK val customer: Customer,
    @FK val shippingAddress: Address
) : Entity<Int>

data class Customer(
    @PK val id: Int = 0,
    val name: String,
    @FK val defaultAddress: Address
) : Entity<Int>
```

When you query `Order`:
1. `Order` is loaded
2. `Customer` is loaded (via JOIN)
3. `Address` for shipping is loaded (via JOIN)
4. `Address` for customer default is loaded (via JOIN)

All in **one SQL query**. No lazy loading surprises, and no query per relationship to avoid.

### How It Works

Storm generates a single SELECT with all necessary JOINs:

```
┌─────────────────────────────────────────────────────────────────────┐
│  SELECT o.id, o.customer_id, o.shipping_address_id,                 │
│         c.id, c.name, c.default_address_id,                         │
│         a1.id, a1.street, a1.city,                                  │
│         a2.id, a2.street, a2.city                                   │
│  FROM order o                                                       │
│  INNER JOIN customer c ON o.customer_id = c.id                      │
│  INNER JOIN address a1 ON o.shipping_address_id = a1.id             │
│  INNER JOIN address a2 ON c.default_address_id = a2.id              │
│  WHERE o.id = ?                                                     │
└─────────────────────────────────────────────────────────────────────┘
                              │
                              ▼
┌─────────────────────────────────────────────────────────────────────┐
│  Result: Single row with all columns from all joined tables         │
│                                                                     │
│  Storm automatically:                                               │
│  1. Parses columns back into their respective entity types          │
│  2. Constructs the complete object graph                            │
│  3. Returns a fully populated Order with nested entities            │
└─────────────────────────────────────────────────────────────────────┘
```

Storm always uses explicit column names (never `SELECT *`), ensuring predictable results even when table schemas change.

### Entity Graph to JOIN Mapping

Storm traverses the entity graph and generates JOINs based on FK nullability:

```
Entity Graph                              Generated JOINs
─────────────                             ───────────────

┌─────────┐                               FROM order o
│  Order  │
└────┬────┘
     │
     ├──── @FK customer ──────────────►   INNER JOIN customer c
     │         (non-null)                     ON o.customer_id = c.id
     │              │
     │              └─ @FK defaultAddress ►       INNER JOIN address a2
     │                     (non-null)                 ON c.default_address_id = a2.id
     │
     └──── @FK shippingAddress? ──────►   LEFT JOIN address a1
               (nullable)                     ON o.shipping_address_id = a1.id
```

**Join type is determined by nullability:**
- Non-nullable FK -> INNER JOIN (referenced entity must exist)
- Nullable FK -> LEFT JOIN (referenced entity may be null)

**Nested FKs are joined transitively.** Storm follows the entire entity graph, joining each FK it encounters.

### Why Eager Loading?

Traditional ORMs use lazy loading, which causes:

| Problem | Description |
|---------|-------------|
| **N+1 queries** | Accessing a collection triggers N additional queries |
| **LazyInitializationException** | Accessing data outside transaction scope fails |
| **Unpredictable performance** | Same code has different DB load depending on access patterns |
| **Hidden complexity** | Proxied entities mask when database access occurs |

Storm's approach:

| Benefit | Description |
|---------|-------------|
| **Predictable queries** | The types you read decide [how many statements a call takes](#statements-per-call), not the number of rows |
| **No session required** | Entities work anywhere, no transaction scope needed |
| **Transparent behavior** | What you query is what you get |
| **Simple debugging** | Easy to trace and optimize SQL |

### Managing Graph Depth

Circular relationships force a `Ref`, and a graph that has grown genuinely wide can use one to break the loading chain:

```kotlin
data class Category(
    @PK val id: Int = 0,
    val name: String,
    @FK val parent: Ref<Category>?  // Stops here, loads only the ID
) : Entity<Int>
```

A `Ref` removes the join from every read but keeps the relationship queryable: you can still filter, order, and select through it with the metamodel (`Product_.category.name`, where `category` is a `Ref<Category>`), and Storm adds the join only for the query that navigates beyond the foreign key. This makes `Ref` the primary tool for keeping wide or deep graphs' reads narrow without giving up type-safe traversal.

The self-reference above is navigable too: `Category_.parent.name` joins the category table to itself, so it filters on the parent's name. The typed metamodel navigates a cycle two hops deep; deeper cyclic paths are named as strings. See [Refs](refs.md), [Querying Through Refs](refs.md#querying-through-refs) and [Cyclic References](metamodel.md#cyclic-references) for details.

Deciding which edges to cut, and which to leave inlined, is a design question in its own right. See [Entity Design](entity-design.md).

## Statements per Call

Every database call is a line of code you can see. The types you read decide how many statements it takes, not the number of rows.

| Call | Statements |
|---|---|
| A read of entities or projections, with everything behind their foreign keys | One |
| A read of a [projection with lists](projections.md#how-lists-are-read) | One for the parents, and one per list for all parents together. A [joined list](projections.md#joined-lists) is part of the statement of its parents |
| [`page`](pagination-and-scrolling.md) | One for the rows, and one for the total when the page is full |
| [`fetch()`](refs.md) on a `Ref` | One, or none where the [entity cache](entity-cache.md) of the transaction has the row |
| An insert, update or remove of a collection | One, [sent in batches](batch-streaming.md#batch-size). An update has [one per set of changed columns](dirty-checking.md#changes-in-a-batch), and at most six |
| An [upsert](upserts.md) of a collection | One. Where the database generates the key, one for the rows without a key and one for the rows with a key |
| A write that returns the rows, such as `insertAndFetch` | One more, to read them |
| A [write set](write-sets.md) | One per type, for each level of foreign keys between the rows |

Large amounts of data are read in portions. A list takes one more statement for each further 1,000 parents, and [`windows(size)`](batch-streaming.md#windows) takes one per window.

A test can hold you to these numbers: [`SqlCapture`](testing.md#verifying-query-counts) counts the statements that a block of code runs.

## Tips

1. **Model foreign keys as direct types by default.** A join on a primary key is cheap, and one query beats several. Reach for `Ref` when an edge lets the graph grow, not because a join exists. See [Entity Design](entity-design.md).
2. **Let the read decide for one-to-many.** Query the child entity for the children of one parent, and read a [projection with a list](projections.md#projection-with-lists) for parents with their children. In that projection the parent holds a list, and the child holds its parent as a `Ref`.
3. **Use join entities for many-to-many.** Explicit join tables give you control over the relationship.
4. **Match nullability to your schema.** Use nullable FKs only when the database column allows NULL.
5. **Use Ref for circular references.** Prevents infinite recursion in self-referential entities.
