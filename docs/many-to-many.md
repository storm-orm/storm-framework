# Many-to-Many

import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

A user has many roles, and a role has many users. One foreign key cannot hold that, so a table of its own connects the two. Each row of that table is one link between a user and a role.

Storm maps the table as an [entity](entities.md) like any other, the **join entity**. You write it to give a user a role, and a [projection](projections.md#projection-of-an-entity) reads through it to show the users with their roles.

## The Join Entity

The primary key of `UserRole` is its two foreign keys:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class User(
    @PK val id: Int = 0,
    val name: String
) : Entity<Int>

data class Role(
    @PK val id: Int = 0,
    val name: String
) : Entity<Int>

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

</TabItem>
<TabItem value="java" label="Java">

```java
record User(@PK Integer id,
            String name
) implements Entity<Integer> {}

record Role(@PK Integer id,
            String name
) implements Entity<Integer> {}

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

</TabItem>
</Tabs>

- **The key and the foreign keys share their columns.** The primary key writes them, and the foreign keys load the user and the role.
- **The second constructor takes the two entities** and derives the key from them, so the code never passes the key itself. Storm reads rows through the primary constructor in Kotlin and the canonical constructor in Java, so the second one is only for your own code.
- **Storm recognizes the coupling table.** An entity whose primary key is its two foreign keys is a [coupling table](glossary.md). It holds a pair once, and a list reads through it without an annotation.

## Users with Their Roles

Declare the result as a projection of `User` with a list of roles:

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

The list needs nothing but its type, because Storm finds the coupling table itself. A `Role` does not refer to a user, so the list can hold the entity. Everything else is as in [any list](one-to-many.md#owners-with-their-pets): a user without roles is part of the result with an empty list, and the elements are entities or projections with lists of their own. The list can also be [joined](one-to-many.md#joined-lists).

Storm knows the entities of the application from the type index that the [metamodel processor](metamodel.md#installation) writes. A project that runs without the processor names the entity with `@Projected(through = ...)`.

## Creating and Removing a Link

A list shows the links that exist, and never writes one. A link is a row of the join entity, which names both sides:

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

- **The constructor keeps the key and the foreign keys equal.** Passing them separately states each value twice, and where they differ, the row gets the value of the key.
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

## Querying the Join Entity

The roles of one user, or the users with one role, are a query for the join entity:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// The roles of a user
val roles: List<Role> = orm.findAll(UserRole_.user eq user).map { it.role }

// The users with a role
val admins: List<User> = orm.findAll(UserRole_.role eq admin).map { it.user }

// The roles of many users at once, by user
val rolesByUser: Map<User, List<Role>> = orm.entity(UserRole::class)
    .select()
    .where(UserRole_.user inList users)
    .resultGroupedBy(UserRole_.user)
    .mapValues { (_, userRoles) -> userRoles.map { it.role } }
```

A query for the roles can also join the entity. It then takes conditions, an order and a limit on the role:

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
// The roles of a user
List<Role> roles = orm.entity(UserRole.class)
    .select()
    .where(UserRole_.user, EQUALS, user)
    .getResultList().stream()
    .map(UserRole::role)
    .toList();

// The users with a role
List<User> admins = orm.entity(UserRole.class)
    .select()
    .where(UserRole_.role, EQUALS, admin)
    .getResultList().stream()
    .map(UserRole::user)
    .toList();

// The roles of many users at once, by user
Map<User, List<UserRole>> rolesByUser = orm.entity(UserRole.class)
    .select()
    .where(UserRole_.user, IN, users)
    .getResultGroupedBy(UserRole_.user);
```

A query for the roles can also join the entity. It then takes conditions, an order and a limit on the role:

```java
List<Role> roles = orm.entity(Role.class)
    .select()
    .innerJoin(UserRole.class).on(Role.class)
    .where(UserRole_.user, EQUALS, user)
    .getResultList();
```

</TabItem>
</Tabs>

## The Columns of the Join Entity

To read what the connecting rows hold themselves, such as the time a role was granted, list those rows. They refer to the user, so they are a [list of children](one-to-many.md), and each holds the other side. With a `grantedAt` on `UserRole`:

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

## Another Entity Between the Two

Where no coupling table connects the two, or more than one does, `@Projected` names the entity whose rows connect them, with `through`. A review has a key of its own, so Storm does not take it for a coupling table:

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

**A row is in the list once.** A product is in the list once, however many reviews the user wrote of it.

Any entity that refers to both sides can connect them. A `Pet` refers to its owner and to its type, so it leads from an owner to the types of the pets. An owner with two dogs has the type `dog` once:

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

## Rows of the Same Table

Users that follow users are connected by an entity with two foreign keys to `User`. The path names the one the list follows, and the list holds the users the other key refers to:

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

## More than One Level

A role has many permissions, and a permission belongs to many roles. A role does not refer to its users, so no path leads from a permission to a user. Read the roles with their permissions, and combine them in code. Two roles can give the same permission. Each list holds it once, and `distinct()` does the same for the combination:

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

## What Applies to Every List

The list of a many-to-many relationship is read, sorted and limited as a list of children is. These sections of [One-to-Many](one-to-many.md) hold for both:

- [How Lists Are Read](one-to-many.md#how-lists-are-read): one statement per list, for all users at once.
- [Joined Lists](one-to-many.md#joined-lists): a list in the statement of its parents.
- [Sorting and Filtering a List](one-to-many.md#sorting-and-filtering-a-list): a list is complete, in the order of the primary key.
- [Designing Projections with Lists](one-to-many.md#designing-projections-with-lists): the type to choose for each relationship.
- [What a List Does Not Do](one-to-many.md#what-a-list-does-not-do): what is not possible, and what to use instead.
