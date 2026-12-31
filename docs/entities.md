# Entities

import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

Storm entities are simple data classes that map to database tables. By default, Storm applies sensible naming conventions to map entity fields to database columns automatically.

---

## Defining Entities

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

Use Kotlin data classes with the `Entity` interface:

```kotlin
data class City(
    @PK val id: Int = 0,
    val name: String,
    val population: Long
) : Entity<Int>

data class User(
    @PK val id: Int = 0,
    val email: String,
    val birthDate: LocalDate,
    val street: String,
    val postalCode: String?,
    @FK val city: City
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

Use Java records with the `Entity` interface:

```java
record City(@PK Integer id,
            String name,
            long population
) implements Entity<Integer> {}

record User(@PK Integer id,
            String email,
            LocalDate birthDate,
            String street,
            @Nullable String postalCode,
            @FK City city
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

---

## Entity Interface

Implementing the `Entity<ID>` interface is optional but required for using `EntityRepository` with built-in CRUD operations. The type parameter specifies the primary key type. Without this interface, you can still use Storm's SQL template features and query builder, but you lose the convenience methods like `findById`, `insert`, `update`, and `remove`. If you only need read access, consider using `Projection<ID>` instead. A [projection of an entity](projections.md#projection-of-an-entity) reads the same table in another shape, such as an owner with a list of their pets, and takes its mapping from the entity.

Storm also supports polymorphic entity hierarchies using sealed interfaces. A sealed interface extending `Entity` can define multiple record subtypes, enabling Single-Table or Joined Table inheritance with compile-time exhaustive pattern matching. See [Polymorphism](polymorphism.md) for details.

---

## Nullability

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

Kotlin's type system maps directly to Storm's null handling. A non-nullable field produces an `INNER JOIN` for foreign keys and a `NOT NULL` expectation for columns. A nullable field produces a `LEFT JOIN` for foreign keys and allows `NULL` values from the database. This means your entity definition fully describes the expected schema constraints.

Use nullable types (`?`) to indicate nullable fields:

```kotlin
data class User(
    @PK val id: Int = 0,
    val email: String,           // Non-nullable
    val birthDate: LocalDate,    // Non-nullable
    val postalCode: String?,     // Nullable
    @FK val city: City?          // Nullable (results in LEFT JOIN)
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

In Java, record components are non-null by default, exactly like Kotlin: `String` means a value is always present, and nullable is the marked case. Mark nullable fields with `@Nullable`. Storm recognizes JSpecify's `org.jspecify.annotations.Nullable` (as a type-use annotation), `jakarta.annotation.Nullable`, and `javax.annotation.Nullable`. This matches JSpecify's `@NullMarked` semantics: annotating your model package `@NullMarked` is welcome documentation for static checkers, and `@NullUnmarked` on a class or package opts back into lenient, nullable-by-default components for that scope. Storm's own API is `@NullMarked` the same way: every framework signature carries JSpecify nullness, so static checkers and the Kotlin compiler see precise types for every Storm call. As with Kotlin, nullability determines JOIN behavior: a non-nullable `@FK` field, including a bare unannotated one, produces an `INNER JOIN`, while a `@Nullable @FK` field produces a `LEFT JOIN`. If the FK column allows `NULL` in the database, annotate the field `@Nullable`, or rows without the reference are silently filtered by the inner join.

```java
record User(@PK Integer id,
            String email,                 // Non-nullable (default)
            LocalDate birthDate,          // Non-nullable (default)
            @Nullable String postalCode,  // Nullable
            @Nullable @FK City city       // Nullable (results in LEFT JOIN)
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

---

## Primary Key Generation

The `@PK` annotation supports a `generation` parameter that controls how primary key values are generated:

| Strategy | Description |
|----------|-------------|
| `IDENTITY` | Database generates the key using an identity/auto-increment column (default) |
| `SEQUENCE` | Database generates the key using a named sequence |
| `NONE` | No generation; the caller must provide the key value |

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

**IDENTITY (default):**

```kotlin
data class User(
    @PK val id: Int = 0,  // Database generates via auto-increment
    val name: String
) : Entity<Int>
```

When inserting, Storm omits the PK column and retrieves the generated value:

```kotlin
val user = User(name = "Alice")
val inserted = orm.insert(user)  // Returns User with generated id
```

**SEQUENCE:**

```kotlin
data class Order(
    @PK(generation = SEQUENCE, sequence = "order_seq") val id: Long = 0,
    val total: BigDecimal
) : Entity<Long>
```

Storm fetches the next value from the sequence before inserting.

**NONE:**

```kotlin
data class Country(
    @PK(generation = NONE) val code: String,  // Caller provides the value
    val name: String
) : Entity<String>
```

Use `NONE` when:
- The key is a natural key (like country codes or UUIDs)
- The key comes from an external source
- The primary key is also a foreign key (see [Primary Key as Foreign Key](relationships.md#primary-key-as-foreign-key))

</TabItem>
<TabItem value="java" label="Java">

**IDENTITY (default):**

```java
record User(@PK Integer id,  // Database generates via auto-increment
            String name
) implements Entity<Integer> {}
```

When inserting, Storm omits the PK column and retrieves the generated value:

```java
var user = User_.builder().name("Alice").build();
var inserted = orm.entity(User.class).insert(user);  // Returns User with generated id
```

**SEQUENCE:**

```java
record Order(@PK(generation = SEQUENCE, sequence = "order_seq") Long id,
             BigDecimal total
) implements Entity<Long> {}
```

Storm fetches the next value from the sequence before inserting.

**NONE:**

```java
record Country(@PK(generation = NONE) String code,  // Caller provides the value
               String name
) implements Entity<String> {}
```

Use `NONE` when:
- The key is a natural key (like country codes or UUIDs)
- The key comes from an external source
- The primary key is also a foreign key (see [Primary Key as Foreign Key](relationships.md#primary-key-as-foreign-key))

</TabItem>
</Tabs>

---

## Composite Primary Keys

For join tables or entities whose identity is defined by a combination of columns, wrap the key fields in a separate data class and annotate it with `@PK`. Storm treats all fields in the composite key class as part of the primary key.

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

</TabItem>
</Tabs>

**Give the entity a constructor that takes only the related entities**, as above. It derives the key, so the code that creates a row passes the user and the role once: `UserRole(user, role)`. Without it, every caller passes the key and the entities, and has to keep the two equal. Storm reads rows through the primary constructor in Kotlin and the canonical constructor in Java, so the second one is only for your own code.

The foreign keys share their columns with the key. The key writes these columns, and the foreign keys load the related entities. When a foreign key shares only some of its columns with the key, it writes the others itself. If the two hold different values, the row gets the value of the key. A row like this one, with no column outside its key, has nothing to update, so `update` sends no statement for it. See [Many-to-Many](relationships.md#many-to-many) for how to query such an entity, and [Creating and Removing Links](relationships.md#creating-links) for how to write it.

---

## Foreign Keys

The `@FK` annotation marks a field as a foreign key reference to another table-backed type (entity, projection, or data class with a `@PK`). Storm uses these annotations to automatically generate JOINs when querying and to derive column names (by default, appending `_id` to the field name).

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class User(
    @PK val id: Int = 0,
    val email: String,
    @FK val city: City        // Always loaded via INNER JOIN
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
record User(@PK Integer id,
            String email,
            @FK City city        // Always loaded via INNER JOIN
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

:::tip When to use `Ref<T>` vs the full entity type
Use the full entity type (e.g., `@FK val city: City`) when you always want the related entity loaded. Use `Ref<T>` (e.g., `@FK val city: Ref<City>`) when you only sometimes need the related entity, when the relationship is optional, or to prevent circular dependencies. A read that needs the related entity anyway names it with `fetch(...)`, or declares a [projection](projections.md#projection-with-foreign-keys) that holds it inline. See [Refs](refs.md) for details.
:::

---

## Unique Keys

Use `@UK` on fields that have a unique constraint in the database. The `@PK` annotation implies `@UK`, so primary key fields are automatically unique. Annotating a field with `@UK` tells Storm that the column contains unique values, which enables several framework features:

1. **Type-safe lookups.** `findBy(Key, value)` and `getBy(Key, value)` return a single result without requiring a predicate. The metamodel processor generates `Metamodel.Key` instances for `@UK` fields. See [Metamodel](metamodel.md#unique-keys-uk-and-metamodelkey) for details.
2. **Scrolling.** `@UK` fields can serve as cursor columns for `scroll(Scrollable)`. Because the values are unique, the cursor position is always unambiguous. See [Scrolling](pagination-and-scrolling.md#scrolling).
3. **Schema validation.** When [schema validation](validation.md) is enabled, Storm checks that the database actually has a matching unique constraint for each `@UK` field and reports a warning if it is missing.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class User(
    @PK val id: Int = 0,
    @UK val email: String,
    val name: String
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
record User(@PK Integer id,
            @UK String email,
            String name
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

### Compound Unique Keys

For compound unique constraints that need a metamodel key (e.g., for keyset pagination or type-safe lookups), use an inline record annotated with `@UK`. When the compound key columns overlap with other fields on the entity, use `@Persist(insertable = false, updatable = false)` to prevent duplicate persistence:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class UserEmailUk(val userId: Int, val email: String)

data class SomeEntity(
    @PK val id: Int = 0,
    @FK val user: User,
    val email: String,
    @UK @Persist(insertable = false, updatable = false) val uniqueKey: UserEmailUk
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
record UserEmailUk(int userId, String email) {}

record SomeEntity(@PK Integer id,
                  @FK User user,
                  String email,
                  @UK @Persist(insertable = false, updatable = false) UserEmailUk uniqueKey
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

Compound unique constraints that do not require a metamodel key do not need to be modeled in the entity. Schema validation does not warn about unmodeled compound constraints.

Use `@UK(constraint = false)` when the unique constraint does not exist in the database: for example, when uniqueness is enforced at the application level.

When a column is not annotated with `@UK` but becomes unique in a specific query context (for example, a GROUP BY column produces unique values in the result set), wrap the metamodel with `.key()` (Kotlin) or `Metamodel.key()` (Java) to indicate it can serve as a scrolling cursor. See [Manual Key Wrapping](metamodel.md#manual-key-wrapping) for details.

---

## Embedded Components

Embedded components group related fields into a reusable data class without creating a separate database table. The component's fields are stored as columns in the parent entity's table. This is useful for value objects like addresses, coordinates, or monetary amounts that appear in multiple entities.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

Use data classes for embedded components:

```kotlin
data class Address(
    val street: String? = null,
    @FK val city: City? = null
)

data class Owner(
    @PK val id: Int = 0,
    val firstName: String,
    val lastName: String,
    val address: Address,
    val telephone: String?
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

Use records for embedded components:

```java
record Address(@Nullable String street,
               @Nullable @FK City city) {}

record Owner(@PK Integer id,
             String firstName,
             String lastName,
             Address address,
             @Nullable String telephone
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

An embedded component may be generic, such as a `Range` with a `low` and a `high` of the same type. Its fields are columns like those of any other embedded component. The metamodel addresses the component as a whole: `Pet_.weight` is a path, `Pet_.weight.low` is not. See [Generic Components](metamodel.md#generic-components).

A Kotlin value class (`@JvmInline value class`) cannot be the type of a field. Declare the field with the type that the value class wraps. A value class inside a `@Json` value, such as the elements of a `List<Tag>`, is supported.

Binary data is a `ByteBuffer`. A field of type `byte[]` (`ByteArray` in Kotlin) is refused: an array can be changed in place, and an [update](dirty-checking.md) takes a field that is the same instance to be unchanged, so the change would not be written. Create the value with `ByteBuffer.wrap(bytes)`. The buffer that Storm reads is read-only. Read it through `duplicate()` or with an absolute `get`, because a relative `get` moves the position of the buffer, and Storm writes and compares the bytes from that position on.

In Java, a private nested record or enum cannot be the type of a component. The generated code names that type, so the processor refuses it. Make the type package-private.

### `@Persist` Propagation on Embedded Components

When `@Persist` is placed on an embedded component field, it propagates to all child fields within that component. This is useful when the embedded component's columns overlap with other fields on the entity and should not be persisted separately. Child fields can override the inherited `@Persist` with their own annotation.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class OwnerCityKey(val ownerId: Int, val cityId: Int)

data class Pet(
    @PK val id: Int = 0,
    val name: String,
    @FK val owner: Owner,
    @FK val city: City,
    @Persist(insertable = false, updatable = false) val ownerCityKey: OwnerCityKey
) : Entity<Int>
```

In this example, the `owner` and `city` foreign keys define the actual persisted columns. The `ownerCityKey` inline record maps to the same underlying columns but is excluded from INSERT and UPDATE statements because its child fields inherit `@Persist(insertable = false, updatable = false)` from the parent field.

</TabItem>
<TabItem value="java" label="Java">

```java
record OwnerCityKey(int ownerId, int cityId) {}

record Pet(@PK Integer id,
           String name,
           @FK Owner owner,
           @FK City city,
           @Persist(insertable = false, updatable = false) OwnerCityKey ownerCityKey
) implements Entity<Integer> {}
```

In this example, the `owner` and `city` foreign keys define the actual persisted columns. The `ownerCityKey` inline record maps to the same underlying columns but is excluded from INSERT and UPDATE statements because its child fields inherit `@Persist(insertable = false, updatable = false)` from the parent field.

</TabItem>
</Tabs>

---

## Enumerations

Storm persists enum values as their `name()` string by default, which is readable and resilient to reordering. If storage efficiency is a priority or your schema uses integer columns for enums, you can switch to ordinal storage with `@DbEnum(ORDINAL)`. Be aware that ordinal storage is sensitive to the order of enum constants: adding or reordering values will break existing data.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

Enums are stored by their name by default:

```kotlin
enum class RoleType {
    USER,
    ADMIN
}

data class Role(
    @PK val id: Int = 0,
    val name: String,
    val type: RoleType  // Stored as "USER" or "ADMIN"
) : Entity<Int>
```

To store by ordinal:

```kotlin
data class Role(
    @PK val id: Int = 0,
    val name: String,
    @DbEnum(ORDINAL) val type: RoleType  // Stored as 0 or 1
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

Enums are stored by their name by default:

```java
enum RoleType {
    USER,
    ADMIN
}

record Role(@PK Integer id,
            String name,
            RoleType type  // Stored as "USER" or "ADMIN"
) implements Entity<Integer> {}
```

To store by ordinal:

```java
record Role(@PK Integer id,
            String name,
            @DbEnum(ORDINAL) RoleType type  // Stored as 0 or 1
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

---

## UUIDs {#uuids}

A `UUID` is stored in the type the database has for it, or as text on a database without one. If your column has another type, declare it with `@DbUuid`. The field stays a `UUID` in your code.

| Annotation | Stored as | Column |
|------------|-----------|--------|
| none, or `@DbUuid(NATIVE)` | The `UUID` type of the database, or text where it has none | `UUID`, `UNIQUEIDENTIFIER`, or `CHAR(36)` on MySQL, Oracle and SQLite |
| `@DbUuid(TEXT)` | Text of 36 characters | `CHAR(36)`, `VARCHAR(36)` |
| `@DbUuid(BINARY)` | 16 bytes, the most significant byte first | `BINARY(16)`, `RAW(16)`, `BYTEA`, `BLOB` |

On a key, 16 bytes save space in every foreign key and index that repeats it:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class User(
    @PK(generation = NONE) @DbUuid(BINARY) val id: UUID = UUID.randomUUID(),
    val name: String
) : Entity<UUID>

data class Order(
    @PK val id: Int = 0,
    @FK val user: User  // user_id holds 16 bytes as well
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
record User(@PK(generation = NONE) @DbUuid(BINARY) UUID id,
            String name
) implements Entity<UUID> {}

record Order(@PK Integer id,
             @FK User user  // user_id holds 16 bytes as well
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

Declare it once, on the key. A foreign key, a `Ref`, a condition and a [projection](projections.md) use the form of the key they refer to, and Storm refuses another one at startup. A compound key can declare it on each of its components.

If the column does not fit, [schema validation](validation.md#column-types) reports it at startup and names the form that does. On MySQL, `BINARY` is what `UUID_TO_BIN(id)` writes. For its variant with swapped bytes, use a [converter](converters.md), which works for a field that is not a key.

A `UUID` that you put in the text of a [SQL template](sql-templates.md) has no field that tells its form, so it is bound in the default one. Use a condition on the field instead, such as `User_.id eq id`.

---

## Converters

When an entity field uses a type that is not directly supported by the JDBC driver, use `@Convert` to specify a converter that transforms between your domain type and a JDBC-compatible column type. Storm also supports auto-apply converters via `@DefaultConverter`, which automatically apply to all matching field types without requiring explicit annotations.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class Money(val amount: BigDecimal)

data class Product(
    @PK val id: Int = 0,
    val name: String,
    @Convert(converter = MoneyConverter::class) val price: Money
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
record Money(BigDecimal amount) {}

record Product(@PK Integer id,
               String name,
               @Convert(converter = MoneyConverter.class) Money price
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

See [Converters](converters.md) for the full `Converter<D, E>` interface, auto-apply with `@DefaultConverter`, resolution order, and practical examples.

---

## Versioning (Optimistic Locking)

Optimistic locking prevents lost updates when multiple users or threads modify the same record concurrently. Storm checks the version value during updates: if another transaction has already changed the row, the update fails with an exception rather than silently overwriting the other change. You can use either an integer counter or a timestamp.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

Use `@Version` for optimistic locking:

```kotlin
data class Owner(
    @PK val id: Int = 0,
    val firstName: String,
    val lastName: String,
    @Version val version: Int
) : Entity<Int>
```

Timestamps are also supported:

```kotlin
data class Visit(
    @PK val id: Int = 0,
    val visitDate: LocalDate,
    val description: String? = null,
    @FK val pet: Pet,
    @Version val timestamp: Instant?
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

Use `@Version` for optimistic locking:

```java
record Owner(@PK Integer id,
             String firstName,
             String lastName,
             @Version int version
) implements Entity<Integer> {}
```

Timestamps are also supported:

```java
record Visit(@PK Integer id,
             LocalDate visitDate,
             @Nullable String description,
             @FK Pet pet,
             @Nullable @Version Instant timestamp
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

### Choosing the Remedy for a Lost Update {#lost-updates}

A lost update needs no bug in any single statement: two writers read the same row, and the one that writes last overwrites the other's change without notice. A whole-entity update overwrites the columns the writer never touched as well. Two shapes cause nearly all of them, and each has its own remedy.

**A change computed from the old value**, such as a stock level, a balance or a counter, read and written back in one transaction. Compute the change in the database instead, in one statement that reads nothing first: the [`update()` builder](queries.md#updating-rows-by-condition) with the computation in `set`. It cannot lose a concurrent change and never needs a retry. `@Version` would turn every conflict on a hot row into an exception to retry.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Not: read the product, subtract one in code, update(product).
products.update {
    set(Product_.stock) { "${Product_.stock} - 1" }
    where(Product_.id eq productId)
}.executeUpdate()
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Not: read the product, subtract one in code, update(product).
products.update()
    .set(Product_.stock, sql("${Product_.stock} - 1"))
    .where(Product_.id, EQUALS, productId)
    .executeUpdate();
```

</TabItem>
</Tabs>

**An edited record**, read in one request and written back in another, such as an edit form or an endpoint that takes the full object. No transaction spans the two, so no isolation level and no lock helps. `@Version` does: the version travels to the client with the record and comes back with the edit, so the later of two writes fails with an `OptimisticLockException` instead of overwriting the earlier one. See [Error Handling](error-handling.md) for how to respond to it.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// GET: the version leaves with the record.
val owner = owners.getById(ownerId)

// PUT: the version comes back with the edit, and a stale one fails.
owners.update(owner.copy(lastName = form.lastName, version = form.version))
```

</TabItem>
<TabItem value="java" label="Java">

```java
// GET: the version leaves with the record.
Owner owner = owners.getById(ownerId);

// PUT: the version comes back with the edit, and a stale one fails.
owners.update(Owner_.builder(owner).lastName(form.lastName()).version(form.version()).build());
```

</TabItem>
</Tabs>

An update writes only [the columns that changed](dirty-checking.md), so two transactions that change different columns of a row both keep their change. That narrows what a stale write overwrites, but does not prevent it: a column that both changed holds the last value, and columns that belong together, such as the start and the end of a period, can end up with one value of each writer. An entity no one edits concurrently, such as reference data or rows a single process owns, needs no `@Version`.

---

## Non-Updatable Fields

Some fields should be set once at creation and never changed by the application, such as creation timestamps, entity types, or references that define an object's identity. Marking a field with `@Persist(updatable = false)` tells Storm to include it in INSERT statements but exclude it from UPDATE statements.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

Use `@Persist(updatable = false)` for fields that should only be set on insert:

```kotlin
data class Pet(
    @PK val id: Int = 0,
    val name: String,
    @Persist(updatable = false) val birthDate: LocalDate,
    @FK @Persist(updatable = false) val type: PetType,
    @FK val owner: Owner? = null
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

Use `@Persist(updatable = false)` for fields that should only be set on insert:

```java
record Pet(@PK Integer id,
           String name,
           @Persist(updatable = false) LocalDate birthDate,
           @FK @Persist(updatable = false) PetType type,
           @Nullable @FK Owner owner
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

---

## Query Columns

A query can only name a column that a field maps, and every field is selected, inserted and updated. Some columns exist only to be queried: a generated column that stores a derived form of another column, which a search matches and an index is built on, but which no caller reads and the database computes. Mapped as a field it sits in every SELECT, needs `@Persist(insertable = false, updatable = false)`, and makes every caller that constructs the entity supply a value the database overwrites. The same holds for a `tsvector` column for full-text search, a normalized or hashed copy of a column, a computed sort key, and a large column a query filters on but should not load.

A query column is a column a query names but the entity does not carry. `@QueryColumn` on the entity or projection declares it with the name of its metamodel field and the type of its values. The processors generate the field as they generate one for a record component, and the column follows from the field name through the column name resolver; a `column` attribute names it where the resolver does not.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@QueryColumn(field = "lastNameFolded", type = String::class, function = "fold_accents")
data class Owner(
    @PK val id: Int = 0,
    val lastName: String,
    val year: Int
) : Entity<Int>
```

The annotation repeats for each query column. `Owner_.lastNameFolded` is a `Metamodel<Owner, String>` and goes wherever a column does:

```kotlin
orm.entity(Owner::class)
    .select()
    .where(search(input, Owner_.lastNameFolded))
    .orderBy(Owner_.lastNameFolded)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
@QueryColumn(field = "lastNameFolded", type = String.class, function = "fold_accents")
record Owner(@PK Integer id, String firstName, String lastName) implements Entity<Integer> {}
```

The annotation repeats for each query column. `Owner_.lastNameFolded` is a `Metamodel<Owner, String>` and goes wherever a column does:

```java
orm.entity(Owner.class)
    .select()
    .where(it -> it.search(input, Owner_.lastNameFolded))
    .orderBy(Owner_.lastNameFolded)
    .getResultList();
```

</TabItem>
</Tabs>

The migration creates the column, here generated from the last name by the accent-folding function of [Storing the Folded Text](search.md#storing-the-folded-text), and the index on it:

```sql
ALTER TABLE owner ADD COLUMN last_name_folded VARCHAR GENERATED ALWAYS AS (fold_accents(last_name)) STORED NOT NULL;
CREATE INDEX idx_owner_last_name_folded ON owner USING gin (LOWER(last_name_folded) gin_trgm_ops);
```

- A query column is never selected, inserted or updated. A record holds no value for it: `Metamodel.getValue` throws, and `update().set` refuses it.
- A column is carried by a field or named by a query column, not both. A query column whose column a field maps is refused when the model is built, as is one named after a record component.
- It is reached through paths like any other field: a query column declared on `Owner` is `Pet_.owner.lastNameFolded` from a query on pets. Projections of the same table declare their own.
- A query column that stores a function's result names it: `function = "fold_accents"`. A value the column is compared with passes through the function, on the value side only, `last_name_folded = fold_accents(?)`, so the column is read as stored and the database computes the value in the same statement. It applies to the comparison operators, `IN`, `BETWEEN`, the text operators, `search`, `suggest` and `orderFirst`; a pattern passes through it too, so the function must leave the wildcards and the escape character as they are. A function behind a generated column or an index must be deterministic, giving the same result for the same input. A keyset position holds the stored value and is compared as it is.
- `where`, `orderBy`, `orderFirst`, `search` and `suggest`, a `SqlFunction`, a keyset sort and a template placeholder take it. A keyset sort refuses a nullable query column, as it refuses a nullable field; `nullable = true` declares one.
- Schema validation checks that the column exists with a compatible type. On an entity every insert leaves it out, so the database must fill it: a `NOT NULL` query column that is not generated, not an identity column and has no default is reported as an [unmapped column](validation.md) is.

Where a caller reads the value, map the column as a field with `@Persist(insertable = false, updatable = false)` instead: a query column is for a column no row needs to carry.

---

## Modifying Entities

Since Storm entities are immutable, updating a field means creating a new instance with the changed value. Kotlin data classes have a built-in `copy()` method for this. For a Java record, the metamodel processor generates a builder on the record's metamodel, with nothing to annotate:

```java
record User(@PK Integer id,
            String email,
            String name,
            @FK City city
) implements Entity<Integer> {}

// A copy with one component changed
var updated = User_.builder(user).email("new@example.com").build();

// A new record: the generated primary key is left out
var created = User_.builder().email("alice@example.com").name("Alice").city(city).build();
```

The builder has a setter per record component. `User_.builder()` starts empty; `User_.builder(user)` starts from an existing record. `build()` refuses a builder that misses a component the record requires, and names each missing one. A component may be left out when it is a generated primary key, a `@Version` field, `@Nullable`, or primitive.

A `Ref` component is set with a `Ref`, with the entity it refers to, or with the primary key of that entity, so neither an entity nor an id from a request needs `Ref.of(...)`:

```java
record Visit(@PK Integer id, @FK Ref<Pet> pet, LocalDate visitDate) implements Entity<Integer> {}

var visit = Visit_.builder().pet(pet).visitDate(today).build();
var other = Visit_.builder().pet(petId).visitDate(today).build();
```

The key has the type the target declares, `Integer` for a `Pet` that is an `Entity<Integer>`, so an id of another type does not compile. A `@Nullable` reference is cleared with a `null` of any of the three types; a literal `null` names the one it means, as in `.pet((Pet) null)`.

The builder is generated on the `_` interface of every record the processor handles: an entity's `User_` holds it next to the metamodel paths, and an inline record such as `Address` gets an `Address_` with only the builder. A record nested in another type has its `_` nested the same way, as `Clinic_.Owner_.builder()` for `Clinic.Owner`.

A collection in a record is a value as well: it is replaced, not changed. Inside a transaction, an update compares the entity with the record that was read. That record holds the same collection, so a change made in place would not be seen or written. A [`@Json` collection](json.md#changing-a-collection) is therefore read as an unmodifiable collection, and the Kotlin metamodel processor reports a `MutableList`, `MutableSet`, `MutableMap` or `MutableCollection` in an entity, a projection or an `@Inline` record as a compile error.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
users.update(user.copy(tags = user.tags + "vip"))
```

</TabItem>
<TabItem value="java" label="Java">

```java
var tags = new ArrayList<>(user.tags());
tags.add("vip");
users.update(User_.builder(user).tags(tags).build());
```

</TabItem>
</Tabs>

:::note Your choice
Storm reads and writes records however they are created, so the generated builder is an option, not a requirement: the canonical constructor, Lombok's builder or your own approach work just as well. Java has also proposed derived record creation ([JEP 468](https://openjdk.org/jeps/468)), `user with { email = "new@example.com"; }`, which copies a record in the language itself; once it is available in a released JDK, the examples that copy a record move to it. See the [FAQ](faq.md#how-do-i-modify-a-java-record-entity).
:::

---

## Naming Conventions

Storm uses pluggable name resolvers to convert Kotlin/Java names to database identifiers. By default, camelCase names are converted to snake_case, and foreign key fields append `_id`.

### Default Conversion: CamelCase to Snake_Case

The default resolver converts camelCase to snake_case:

1. Convert the first character to lowercase
2. Insert an underscore before each uppercase letter and convert it to lowercase

| Field/Class | Resolved Name |
|-------------|---------------|
| `id` | `id` |
| `email` | `email` |
| `birthDate` | `birth_date` |
| `postalCode` | `postal_code` |
| `firstName` | `first_name` |
| `UserRole` | `user_role` |

For foreign keys, `_id` is appended after the conversion:

| FK Field | Resolved Column |
|----------|-----------------|
| `city` | `city_id` |
| `petType` | `pet_type_id` |
| `homeAddress` | `home_address_id` |

For details on customizing name resolution (uppercase conversion, custom resolvers, composable wrappers), see [Naming Conventions](configuration.md#naming-conventions).

### Per-Entity and Per-Field Overrides

Annotation overrides (`@DbTable`, `@DbColumn`, and the string parameters on `@PK` and `@FK`) always take precedence over configured resolvers. See [Custom Table and Column Names](#custom-table-and-column-names) for details and examples.

### Identifier Escaping

Storm automatically escapes a name that the database reserves or that holds special characters, and leaves every other name unescaped. On H2 and Oracle an escaped name is case-sensitive, so this keeps a column created without quotes matching. To escape a name Storm leaves alone, such as one created in quotes to keep its case, use the `escape` parameter:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@DbTable("PetType", escape = true)  // created as "PetType"
data class PetType(
    @PK val id: Int = 0,
    @DbColumn("typeName", escape = true) val name: String  // created as "typeName"
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
@DbTable(value = "PetType", escape = true)  // created as "PetType"
record PetType(@PK Integer id,
               @DbColumn(value = "typeName", escape = true) String name  // created as "typeName"
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

---

## Custom Table and Column Names

When the database schema does not follow Storm's default camelCase-to-snake_case convention, use annotations to specify the exact names. `@DbTable` overrides the table name, `@DbColumn` overrides a column name, and the string parameter on `@PK` or `@FK` overrides their respective column names. These annotations take precedence over any configured name resolver.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@DbTable("app_users")
data class User(
    @PK("user_id") val id: Int = 0,
    @DbColumn("email_address") val email: String,
    @FK("home_city_id") val city: City
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
@DbTable("app_users")
record User(@PK("user_id") Integer id,
            @DbColumn("email_address") String email,
            @FK("home_city_id") City city
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

---

## Column Mapping

Storm automatically maps fields to columns using these conventions:

| Entity Field | Database Column |
|--------------|-----------------|
| `id` | `id` |
| `email` | `email` |
| `birthDate` | `birth_date` |
| `postalCode` | `postal_code` |
| `city` (FK) | `city_id` |

CamelCase field names are converted to snake_case column names. Foreign keys automatically append `_id` and reference the primary key of the related entity.

---

## Join Behavior

Nullability affects how relationships are loaded:

- **Non-nullable FK:** INNER JOIN (referenced entity must exist)
- **Nullable FK:** LEFT JOIN (referenced entity may be null)

Foreign keys are joined transitively, so an entity's reads carry the columns of everything its graph reaches. Declaring a foreign key as [`Ref`](refs.md) stores the key and leaves the join to the queries that ask for it. See [Entity Design](entity-design.md) for when that is worth doing.

---

## Reading Another Shape

An entity describes its table once, for reading and for writing. A read that needs another shape declares a [projection](projections.md) of the entity. It names the fields to read, also those of related rows by their path, and takes the table, the column names, the converters and the keys from the entity:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionOf(User::class)
data class UserLine(
    val id: Int,
    val email: String,
    @Projected("city.name") val cityName: String
) : Projection<Int>

val users = orm.projection(UserLine::class).findAll()
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionOf(User.class)
record UserLine(Integer id,
                String email,
                @Projected("city.name") String cityName
) implements Projection<Integer> {}

var users = orm.projection(UserLine.class).findAll();
```

</TabItem>
</Tabs>

- **Checked against the entity.** The [metamodel processor](metamodel.md#installation) reports a wrong name, type or path as a compile error. In a build without it, Storm reports the mistake when the projection is first used.
- **One-to-many and many-to-many relationships.** A projection holds the many side as a `List`, such as the [pets of an owner](projections.md#projection-with-lists) or the [roles of a user](projections.md#many-to-many-lists). An entity holds only the relationships its own foreign keys declare.
- **Read-only.** Writes go through the entity.

Start with the entity, and add a projection where a read needs one.

---

## Suppressing Schema Validation

To suppress constraint-specific warnings (missing primary key, foreign key, or unique constraint), use the `constraint` attribute on `@PK`, `@FK`, or `@UK`. This is more targeted than `@DbIgnore` because it only suppresses the constraint check while preserving all other validation (column existence, type compatibility, nullability). See [Constraint Validation](validation.md#constraint-validation) for details and examples.

Use `@DbIgnore` to suppress [schema validation](configuration.md#schema-validation) for an entity or a specific field entirely. This is useful for legacy tables, columns handled by [custom converters](converters.md), or known type mismatches that are safe at runtime.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Suppress all schema validation for a legacy entity.
@DbIgnore
data class LegacyUser(
    @PK val id: Int = 0,
    val name: String
) : Entity<Int>

// Suppress schema validation for a specific field.
data class User(
    @PK val id: Int = 0,
    val name: String,
    @DbIgnore("DB uses FLOAT, but column only stores whole numbers")
    val age: Int
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Suppress all schema validation for a legacy entity.
@DbIgnore
record LegacyUser(@PK Integer id,
                  String name
) implements Entity<Integer> {}

// Suppress schema validation for a specific field.
record User(@PK Integer id,
            String name,
            @DbIgnore("DB uses FLOAT, but column only stores whole numbers")
            Integer age
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

The optional `value` parameter documents why the mismatch is acceptable. When placed on an embedded component field, `@DbIgnore` suppresses validation for all columns within that component.
