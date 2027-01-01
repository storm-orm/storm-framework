import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

# JSON Support

Storm provides first-class support for JSON columns, allowing you to store and query JSON data directly in your entities. Annotate a field with `@Json` and Storm handles serialization/deserialization automatically.

## Installation

Storm supports two JSON serialization libraries. Choose the one that fits your project:

### Jackson (Kotlin & Java)

Works with both Kotlin and Java projects. Two variants are available, matching the two major Jackson versions. Both modules require Jackson to be present on the classpath; they do not bring Jackson as a transitive dependency. If you are using Spring Boot, Jackson is already included and the version is managed for you: Spring Boot 3.x ships with Jackson 2, while Spring Boot 4+ ships with Jackson 3. Choose the Storm module that matches your Jackson version. If you are not using Spring Boot, add Jackson to your project directly alongside the corresponding Storm module.

**Jackson 2** (requires Jackson 2.17+):

```groovy
// Gradle (Groovy DSL)
implementation 'st.orm:storm-jackson2:@@STORM_VERSION@@'
```

```xml
<!-- Maven -->
<dependency>
    <groupId>st.orm</groupId>
    <artifactId>storm-jackson2</artifactId>
    <version>@@STORM_VERSION@@</version>
</dependency>
```

**Jackson 3** (requires Jackson 3.0+):

```groovy
// Gradle (Groovy DSL)
implementation 'st.orm:storm-jackson3:@@STORM_VERSION@@'
```

```xml
<!-- Maven -->
<dependency>
    <groupId>st.orm</groupId>
    <artifactId>storm-jackson3</artifactId>
    <version>@@STORM_VERSION@@</version>
</dependency>
```

The two modules are mutually exclusive on the classpath, one of the four paired-module choices listed in [One Per Classpath](installation.md#one-per-classpath). Both provide the same public API (`st.orm.jackson` package), so switching between them requires only changing the dependency.

### Kotlinx Serialization (Kotlin)

A Kotlin-native option with compile-time safety. Requires the `kotlinx-serialization` Gradle plugin.

```kotlin
plugins {
    kotlin("plugin.serialization") version "2.0.0"
}

dependencies {
    implementation("st.orm:storm-kotlinx-serialization:@@STORM_VERSION@@")
}
```

Storm auto-detects the serialization library at runtime. Just add the dependency and it works.

Storm compiles against kotlinx-serialization 1.7.3 and uses only its stable core API, so any 1.7.3 or newer release works: your project's dependency resolution picks the version, and Storm floats along with it.

### Which Module Converts a Field

An application may carry both `storm-kotlinx-serialization` and a Jackson module, kotlinx for its Kotlin types and Jackson for a client library. The module that converts a `@Json` field then follows from the field, never from classpath order:

- A converter the field selects itself, with `@Convert`, wins over any JSON module.
- kotlinx.serialization converts a field whose type it has a serializer for: a `@Serializable` type, a type registered in a serializers module, or a collection or `Ref` of one.
- Jackson converts the remaining `@Json` fields, such as a Java record, a Kotlin class without `@Serializable`, a `SortedSet`, or another interface that is not sealed.

A `@Json` field no module claims is refused when the entity is first used, naming the modules; with kotlinx.serialization alone this is a field of a type without a serializer. Two converter providers that claim one field without an order between them are refused with both named.

---

## JSON Columns

Use `@Json` to map a field to a JSON column.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class User(
    @PK val id: Int = 0,
    val email: String,
    @Json val preferences: Map<String, String>
) : Entity<Int>
```

The `preferences` field is automatically serialized to JSON when writing and deserialized when reading.

</TabItem>
<TabItem value="java" label="Java">

```java
record User(@PK Integer id,
            String email,
            @Json Map<String, String> preferences
) implements Entity<Integer> {}
```

The `preferences` field is automatically serialized to JSON when writing and deserialized when reading.

</TabItem>
</Tabs>

### Changing a Collection

A collection in a record is a value: it is replaced, not changed. A `@Json` field declared as `List`, `Set`, `Map` or `Collection` is read as an unmodifiable collection, with the order and the null elements of the JSON. A change in place throws an `UnsupportedOperationException`. To change the collection, update the entity with a new one.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class User(
    @PK val id: Int = 0,
    val email: String,
    @Json val tags: List<String>
) : Entity<Int>

users.update(user.copy(tags = user.tags + "vip"))
```

Declare the read-only type. The metamodel processor reports a `MutableList`, `MutableSet`, `MutableMap` or `MutableCollection` in an entity, a projection or an `@Inline` record as a compile error.

</TabItem>
<TabItem value="java" label="Java">

```java
record User(@PK Integer id,
            String email,
            @Json List<String> tags
) implements Entity<Integer> {}

var tags = new ArrayList<>(user.tags());
tags.add("vip");
users.update(User_.builder(user).tags(tags).build());
```

A Java `List` does not say whether it can change. A record that should also refuse changes to the lists the application passes in copies them in its compact constructor: `tags = List.copyOf(tags)`.

</TabItem>
</Tabs>

A collection inside the JSON, such as the inner lists of a `List<List<String>>` or a list in a stored object, is left as the JSON library reads it, and so is a field declared as a class such as `ArrayList`.

### JSON Columns in the Metamodel

A JSON column is stored as text while the record holds a map, a list, or a structured object. The metamodel keeps both: it addresses the column by its stored type, so a condition takes the JSON as a text, while value extraction returns what the record holds.

```java
// Generated for @Json Map<String, String> preferences:
AbstractMetamodel<User, String, Map<String, String>> preferences

orm.entity(User.class).select()
    .where(User_.preferences, EQUALS, "{\"theme\":\"dark\"}")   // takes the JSON as a text
    .getResultList();

Map<String, String> value = User_.preferences.getValue(user);   // returns the record's value
```

The column is a single column, not the fields of the object it holds, so a path does not navigate into it: use `User_.preferences`, not `User_.preferences.theme`.

`EQUALS`, `NOT_EQUALS`, `IN` and `NOT_IN` compare the whole value:

- **PostgreSQL, MySQL and Oracle** compare the two sides as JSON, for every column type that can hold a `@Json` field. Spaces and the order of the properties do not count.
- **The other databases** compare the texts, so the JSON has to be written as Storm stores it.

An operator that takes a part of a text, such as `CONTAINS`, or that ignores case, such as `EQUALS_IGNORE_CASE`, compares the text that is stored, so use it on a text column.

On PostgreSQL an index on a `JSONB` column serves such a condition. On the other databases it usually reads every row that the other conditions leave. Store a property that you often search by in a column of its own.

## Complex Types

JSON columns are not limited to maps and primitive collections. You can store structured domain objects directly, preserving their full type hierarchy during serialization and deserialization. This is useful when the nested object has a well-defined shape but does not need its own database table.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

When using kotlinx.serialization, annotate the nested type with `@Serializable`. Jackson discovers types automatically through reflection, so no additional annotation is needed.

```kotlin
@Serializable  // For kotlinx.serialization
data class Address(
    val street: String,
    val city: String,
    val postalCode: String
)

data class User(
    @PK val id: Int = 0,
    val email: String,
    @Json val address: Address
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

Structured domain objects work the same way in Java. Jackson handles serialization automatically for Java records without additional annotations.

```java
record Address(String street,
               String city,
               String postalCode) {}

record User(@PK Integer id,
            String email,
            @Json Address address
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

A sealed type can be the type of the component, or of a field anywhere inside it. The JSON has to name the subtype: Jackson does that with `@JsonTypeInfo(use = JsonTypeInfo.Id.NAME)` on the sealed type, and kotlinx.serialization with `@Serializable`. You do not have to list the subtypes.

## JSON Aggregation

To read parents with their children, use a [projection with a list](one-to-many.md), also for a [many-to-many relationship](many-to-many.md). It needs no SQL and no JSON library, reads every value with the type it has in the database, and includes the parents without children.

JSON aggregation is for a collection of plain or computed values, which a query collects into one column. An SQL aggregation function like `JSON_ARRAYAGG` builds a JSON array per group, and Storm deserializes that array into a typed collection on the result object.

The example below reads every city with the names of all pets that live there. The query joins both tables and collects the names per city. A city where no pet lives has no row, because the joins are inner joins:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class PetNamesByCity(
    val city: City,
    @Json val petNames: List<String>
)

interface CityRepository : EntityRepository<City, Int> {

    fun findPetNames(): List<PetNamesByCity> =
        select(PetNamesByCity::class) { "${City::class}, JSON_ARRAYAGG(${Pet_.name})" }
            .innerJoin<Owner>().on<City>()
            .innerJoin<Pet>().on<Owner>()
            .groupBy(City_.id)
            .resultList
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
record PetNamesByCity(City city, @Json List<String> petNames) {}

interface CityRepository extends EntityRepository<City, Integer> {

    default List<PetNamesByCity> findPetNames() {
        return select(PetNamesByCity.class, sql("${City.class}, JSON_ARRAYAGG(${Pet_.name})"))
            .innerJoin(Owner.class).on(City.class)
            .innerJoin(Pet.class).on(Owner.class)
            .groupBy(City_.id)
            .getResultList();
    }
}
```

</TabItem>
</Tabs>

When you need more of a pet than its name, read the pets as rows. A projection of `City` can hold them, although they are two relationships away: `@Projected("owner.address.city") val pets: List<PetSummary>`. See [Second-Level Relationships](one-to-many.md#second-level-relationships).

A list of objects is built with `JSON_OBJECT` inside `JSON_ARRAYAGG`, one key per property. `JSON_OBJECTAGG` builds a single object of key/value pairs, which fits a `Map` field, not a list.

The database builds the JSON and the application parses it, so this suits a collection of moderate size: typically fewer than 100 items per row, and a payload under about 1 MB. Where a collection can grow without bound, or has to be paged, read the rows with a query of their own and [group them](queries.md#grouped-results).

## Deserialization Options

`@Json` takes two attributes that make deserialization stricter. Both default to `false`.

| Attribute | Effect |
|-----------|--------|
| `failOnUnknown` | Fail when the JSON holds a property the target type does not declare. With the default, unknown properties are ignored. |
| `failOnMissing` | With Jackson, fail when a property the constructor requires is missing from the JSON. With kotlinx.serialization, fail on a null or unknown value for a property that has a default, rather than falling back to the default. |

```kotlin
data class User(
    @PK val id: Int = 0,
    val email: String,
    @Json(failOnUnknown = true) val address: Address
) : Entity<Int>
```

---

## Database Support

JSON storage works differently across databases:

| Database | JSON Type | Notes |
|----------|-----------|-------|
| PostgreSQL | `JSONB` | Binary format, indexable |
| MySQL | `JSON` | Native JSON type |
| MariaDB | `JSON` | Alias for LONGTEXT with validation |
| Oracle | `JSON` | Native JSON (21c+) |
| MS SQL Server | `NVARCHAR(MAX)` | Stored as text |
| H2 | `CLOB` | Stored as text |

A text column works on every database, and [schema validation](validation.md#column-types) accepts a `@Json` field on it and on the types above. The `JSON` type of H2 is refused: it stores the text as one JSON string, which cannot be read back into the field.

## Use Cases

JSON columns are most valuable when relational normalization would add complexity without proportional benefit. The following patterns illustrate the two main scenarios where JSON storage is the right choice.

### Flexible Schema

When different rows need different sets of attributes, a JSON column avoids the overhead of schema migrations and sparse nullable columns. This is common in product catalogs, configuration storage, and user-defined fields.

```kotlin
data class Product(
    @PK val id: Int = 0,
    val name: String,
    @Json val attributes: Map<String, Any>  // Size, color, weight, etc.
) : Entity<Int>
```

### Denormalized Data

Storing a snapshot of related data directly in the parent row avoids joins at read time and preserves the exact state at the moment of creation. This is useful for data that should not change retroactively, such as a shipping address on an order or the line items at the time of purchase.

```kotlin
data class Order(
    @PK val id: Int = 0,
    val orderDate: LocalDate,
    @Json val shippingAddress: Address,  // Snapshot at order time
    @Json val items: List<OrderItem>     // Denormalized for fast access
) : Entity<Int>
```

## Tips

1. **Use for truly dynamic data.** Don't use JSON to avoid proper schema design.
2. **Consider query patterns.** JSON columns are harder to filter and index than normalized columns.
3. **Size limits.** Be aware of column size limits for large JSON documents.
4. **Read child rows as a projection.** Rows that have a table of their own need no JSON, see [One-to-Many](one-to-many.md).

---

## See Also

- [One-to-Many](one-to-many.md) - parents with their children, without JSON
- [Dialects](dialects.md) - database-specific JSON support
- [Entities](entities.md) - `@Json` annotation
- [Entity Serialization](serialization.md) - serializing entities with `Ref` fields to JSON (for REST APIs, not database columns)
