# Relationships

import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

A relationship is a foreign key, and the entity whose table has the column declares it with `@FK`. It has two directions, and Storm reads both:

- **The row you refer to.** A `User` declares its `City` with `@FK`. Every read of a user joins the city and returns it with the user, fully populated.
- **The rows that refer to you.** The pets of an owner are a `List` in a projection of `Owner`. Storm finds them by the foreign key that `Pet` declares, for all owners of the result at once.

| Relationship | Example | Declared as |
|---|---|---|
| [Many-to-one](#one-to-one--many-to-one) | A user lives in a city | `city: City` with `@FK`, in the entity `User` |
| [One-to-one](#primary-key-as-foreign-key) | A user has a profile | `user: User` with `@PK` and `@FK`, in the entity `UserProfile` |
| [One-to-many](one-to-many.md) | An owner has pets | `pets: List<PetView>` in a projection of `Owner` |
| [Many-to-many](many-to-many.md) | Users have roles | The entity `UserRole`, and `roles: List<Role>` in a projection of `User` |
| [To the same table](#self-referential-relationships) | An employee has a manager | `manager: Ref<Employee>` with `@FK`, in the entity `Employee` |

[One-to-many](one-to-many.md) and [many-to-many](many-to-many.md) each have a page of their own. This page is about the foreign keys of an entity, how Storm loads them, and how many statements a call takes.

Both directions are ways to read. A relationship is always **written through one entity: the one that holds the foreign key**. See [Creating and Removing Links](#creating-links).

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

The pets of an owner are the other direction of the foreign key in `Pet`. A projection of `Owner` holds them as a `List`, and a query for pets finds those of one owner. An entity holds no collection, which keeps it stateless and avoids the lazy-loading pitfalls found in traditional ORMs. See [One-to-Many](one-to-many.md).

---

## Many-to-Many

Users and roles are connected by an entity of their own, `UserRole`, with a foreign key to each. Each of its rows is one link. A projection of `User` holds the roles as a `List`, and Storm finds the entity between the two itself. See [Many-to-Many](many-to-many.md).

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

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
orm insert Pet(name = "Rex", type = dog, owner = owner)  // The owner has one more pet
orm insert UserRole(user, role)                          // The user has the role
```

</TabItem>
<TabItem value="java" label="Java">

```java
// The owner has one more pet
orm.entity(Pet.class).insert(Pet_.builder().name("Rex").type(dog).owner(owner).build());

// The user has the role
orm.entity(UserRole.class).insert(new UserRole(user, role));
```

</TabItem>
</Tabs>

See [Creating and Removing the Link](one-to-many.md#creating-and-removing-the-link) for a child and its parent, and [Creating and Removing a Link](many-to-many.md#creating-and-removing-a-link) for the join entity and its constructor.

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

### The Rows That Refer to a Row

To read employees with the employees who report to them, declare a projection with a list. The element is a summary, which holds the manager as a `Ref`:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionOf(Employee::class)
data class EmployeeView(
    val id: Int,
    val name: String,
    val reports: List<EmployeeSummary>
) : Projection<Int>

@ProjectionOf(Employee::class)
data class EmployeeSummary(
    val id: Int,
    val name: String,
    val manager: Ref<Employee>?
) : Projection<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionOf(Employee.class)
record EmployeeView(Integer id,
                    String name,
                    List<EmployeeSummary> reports
) implements Projection<Integer> {}

@ProjectionOf(Employee.class)
record EmployeeSummary(Integer id,
                       String name,
                       @Nullable Ref<Employee> manager
) implements Projection<Integer> {}
```

</TabItem>
</Tabs>

The list goes one level down. A projection cannot list itself, because such a read has no end, and the compiler reports it. To read a whole tree, use a recursive query in a [SQL template](sql-templates.md), or read all rows of the tree with one query and connect them by `manager`.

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
| A read of a [projection with lists](one-to-many.md#how-lists-are-read) | One for the parents, and one per list for all parents together. A [joined list](one-to-many.md#joined-lists) is part of the statement of its parents |
| [`slice`](pagination-and-scrolling.md#slices) or [`scroll`](pagination-and-scrolling.md#scrolling) | One. It reads one extra row to know whether there is more, and counts no total |
| [`page`](pagination-and-scrolling.md#pagination) | One for the rows, and one for the total when the page is full |
| [`windows(size)`](batch-streaming.md#windows) | One per window |
| [`fetch()`](refs.md) on a `Ref` | One, or none where the [entity cache](entity-cache.md) of the transaction has the row |
| An insert, update or remove of a collection | One, [sent in batches](batch-streaming.md#batch-size). An update has [one per set of changed columns](dirty-checking.md#changes-in-a-batch), and at most six |
| An [upsert](upserts.md) of a collection | One. Where the database generates the key, one for the rows without a key and one for the rows with a key |
| A write that returns the rows, such as `insertAndFetch` | One more, to read them |
| A [write set](write-sets.md) | One per type, for each level of foreign keys between the rows |

A projection with lists adds the statements of its lists to each page, slice or window. A list is read for 1,000 parents at a time, so a larger read takes one more statement per list for each further 1,000 parents.

A test can hold you to these numbers: [`SqlCapture`](testing.md#verifying-query-counts) counts the statements that a block of code runs.

## Tips

1. **Model foreign keys as direct types by default.** A join on a primary key is cheap, and one query beats several. Reach for `Ref` when an edge lets the graph grow, not because a join exists. See [Entity Design](entity-design.md).
2. **Let the read decide for one-to-many.** Query the child entity for the children of one parent, and read a [projection with a list](one-to-many.md) for parents with their children. In that projection the parent holds a list, and the child holds its parent as a `Ref`.
3. **Use join entities for many-to-many.** An entity of its own gives you control over the relationship. See [Many-to-Many](many-to-many.md).
4. **Match nullability to your schema.** Use nullable FKs only when the database column allows NULL.
5. **Use Ref for circular references.** Prevents infinite recursion in self-referential entities.
