# SQL Templates

import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

SQL templates are the foundation of Storm. The `EntityRepository` and `ProjectionRepository` APIs are built entirely on top of SQL templates. Everything those repositories do, such as generating SELECT columns, deriving joins from `@FK` relationships, and resolving table aliases, uses the same template engine available to you directly.

Most users will interact with Storm through repositories and only use templates when they need custom queries. This page covers the template features you're most likely to use: referencing tables and columns with automatic alias resolution, and understanding how joins are derived.

For details on how query results are mapped to records, see [Hydration](hydration.md).

---

## Template Syntax

Storm uses string interpolation to inject template elements into SQL. Rather than concatenating strings or using positional placeholders, you embed type references, metamodel fields, and parameter values directly in the SQL text. Storm resolves these at compilation time into proper column lists, table aliases, and parameterized placeholders.

The syntax differs between Kotlin and Java due to language-level string interpolation support.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

Kotlin uses `${}` interpolation inside a lambda. With the [Storm compiler plugin](string-templates.md), interpolated expressions are automatically wrapped in `t()` calls at compile time, so you can write natural Kotlin string interpolation:

```kotlin
orm.query { """
    SELECT ${User::class}
    FROM ${User::class}
    WHERE ${User_.email} = $email
""" }
```

The compiler plugin wraps each interpolated expression in `t()`, which is the single entry point for all template elements: types expand to column lists, metamodel references resolve to column names, and values become parameterized placeholders. Without the plugin, you can wrap expressions in `t()` manually. See [String Templates](string-templates.md) for setup instructions.

</TabItem>
<TabItem value="java" label="Java">

Java writes the same template inside `sql(...)`, where a `${}` hole is a value:

```java
orm.query(sql("""
    SELECT ${User.class}
    FROM ${User.class}
    WHERE ${User_.email} = ${email}"""))
```

> **Note:** Storm's Java compiler plugin rewrites each `sql(...)` call at compile time, and a call compiled without it throws. See [String Templates](string-templates.md#java) for the rules and the setup.

</TabItem>
</Tabs>

In both languages, the compiler plugin also checks the SQL text. A value inside quotes, such as `'${email}'`, is a compile error, and so is a parenthesis, quote or comment that a complete statement leaves open. See [What the Compiler Checks](string-templates.md#what-the-compiler-checks).

---

## Data Interface

The `Data` interface marks a record or data class as eligible for Storm's SQL generation. Without this marker, Storm treats the type as a plain container and expects you to write all SQL manually. With it, template expressions like `${MyType::class}` in a SELECT clause expand into the full column list, and the same expression in a FROM clause generates the table name with appropriate joins for `@FK` fields.

Use `Data` for query-specific result types that need no repository. `Entity` and `Projection` extend `Data` and have one: `Entity` to read and write, `Projection` to read only. See [Which Type to Use](projections.md#which-type-to-use).

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@ProjectionOf(Pet::class)
data class PetWithOwner(
    val name: String,
    val birthDate: LocalDate?,
    val owner: Owner
) : Data

// SQL template generates SELECT columns and joins
val pets = orm.query { """
    SELECT ${PetWithOwner::class}
    FROM ${PetWithOwner::class}
    WHERE ${Owner_.address.city} = $city
""" }.resultList<PetWithOwner>()
```

</TabItem>
<TabItem value="java" label="Java">

```java
@ProjectionOf(Pet.class)
record PetWithOwner(
    String name,
    @Nullable LocalDate birthDate,
    Owner owner
) implements Data {}

// SQL template generates SELECT columns and joins
List<PetWithOwner> pets = orm.query(sql("""
        SELECT ${PetWithOwner.class}
        FROM ${PetWithOwner.class}
        WHERE ${Owner_.address.city} = ${city}"""))
    .getResultList(PetWithOwner.class);
```

</TabItem>
</Tabs>

`@ProjectionOf` names the entity whose table the type reads, and the type takes the column names and the conversions of that entity. A component can also read a [column of another table](projections.md#columns-of-other-tables), by its path. See [Projection of an Entity](projections.md#projection-of-an-entity). For a table without an entity, leave the annotation out: the table name then derives from the class name using camelCase to snake_case conversion, so `PetWithOwner` would map to `pet_with_owner`, and `@DbTable` names another table.

**When to use:** Single-use queries where you want Storm's SQL generation, automatic joins via `@FK`, and type-safe column references.

---

## Entity and Projection

For reusable types with repository support (`findById`, `insert`, `update`, etc.), use `Entity` or `Projection`. These extend `Data` and provide full repository operations.

See [Entities](entities.md) and [Projections](projections.md) for details.

| Type | Result Type | Template Support | Repository Support |
|------|-------------|------------------|-------------------|
| Plain record | Yes | No | No |
| `Data` | Yes | Yes | No |
| `Entity`/`Projection` | Yes | Yes | Yes |

For plain records with manual SQL, see [Hydration](hydration.md).

---

## Auto-Join Generation

When you use a type in both SELECT and FROM expressions, Storm automatically generates joins for `@FK` relationships. This eliminates the need to write join clauses manually.

### How Auto-Joins Work

Given these entities:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class Country(
    @PK val id: Int,
    val name: String,
    val code: String
) : Entity<Int>

data class City(
    @PK val id: Int,
    val name: String,
    @FK val country: Country
) : Entity<Int>

data class Address(
    val street: String?,
    @FK val city: City
)

data class Owner(
    @PK val id: Int,
    val firstName: String,
    val lastName: String,
    val address: Address,
    val telephone: String?
) : Entity<Int>
```

This query:

```kotlin
orm.query { """
    SELECT ${Owner::class}
    FROM ${Owner::class}
""" }
```

</TabItem>
<TabItem value="java" label="Java">

```java
record Country(@PK Integer id,
               String name,
               String code
) implements Entity<Integer> {}

record City(@PK Integer id,
            String name,
            @FK Country country
) implements Entity<Integer> {}

record Address(@Nullable String street,
               @FK City city) {}

record Owner(@PK Integer id,
             String firstName,
             String lastName,
             Address address,
             @Nullable String telephone
) implements Entity<Integer> {}
```

This query:

```java
orm.query(sql("""
    SELECT ${Owner.class}
    FROM ${Owner.class}"""))
```

</TabItem>
</Tabs>

Generates:

```sql
SELECT o.id, o.first_name, o.last_name, o.street, o.city_id, c.name, c.country_id,
       co.name, co.code, o.telephone
FROM owner o
INNER JOIN city c ON o.city_id = c.id
INNER JOIN country co ON c.country_id = co.id
```

Storm traverses the record type graph, through the embedded `Address` and along the `@FK` annotations, to generate the necessary joins. The ON clauses are derived automatically from the foreign key relationships.

### Nullable FKs Become LEFT JOINs

When an `@FK` field is nullable, Storm generates a LEFT JOIN instead of an INNER JOIN. With the address's city optional:

```kotlin
data class Address(
    val street: String? = null,
    @FK val city: City? = null  // Nullable FK
)
```

Generates:

```sql
SELECT o.id, o.first_name, o.last_name, o.street, o.city_id, c.name, c.country_id,
       co.name, co.code, o.telephone
FROM owner o
LEFT JOIN city c ON o.city_id = c.id
LEFT JOIN country co ON c.country_id = co.id
```

Nullability propagates through the relationship chain. If `city` is nullable, all joins that depend on it (like `country` through `city`) also become LEFT JOINs.

### Join Ordering

Storm automatically orders joins so that LEFT JOINs appear after INNER JOINs. This prevents unintended filtering effects that can occur when outer joins precede inner joins. Selecting a `Visit`, whose pet has a required type and an optional owner:

```
FROM visit v
INNER JOIN pet p ON v.pet_id = p.id               -- INNER joins first
INNER JOIN pet_type pt ON p.type_id = pt.id
LEFT JOIN owner o ON p.owner_id = o.id            -- LEFT joins last
LEFT JOIN city c ON o.city_id = c.id
LEFT JOIN country co ON c.country_id = co.id
```

### Disabling Auto-Joins

Use `from(Class, autoJoin = false)` to disable automatic join generation:

```kotlin
orm.query { """
    SELECT ${Owner::class}
    FROM ${from(Owner::class, autoJoin = false)}
    JOIN ${table(City::class, "c")} ON ${Owner_.address.city} = ${City_.id}
    JOIN ${table(Country::class, "co")} ON ${City_.country} = ${Country_.id}
""" }
```

A selected type needs every table its columns come from, so the query joins the country of the city as well. Give each table an alias.

---

## Column References with Metamodel

Hardcoding column names as strings in SQL is error-prone: a renamed field silently breaks at runtime. Storm's compile-time metamodel eliminates this risk. For each entity or data class, the code generator (KSP for Kotlin, annotation processor for Java) generates a companion class (e.g., `User_`) with a static field for every column. These fields resolve to the correct column name and table alias at template compilation time, so a renamed field causes a compile error instead of a runtime failure.

### Basic Column Reference

For an entity `User`, Storm generates `User_` with fields for each column. Use these fields anywhere you would write a column name in SQL.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Reference a column in WHERE clause
orm.query { """
    SELECT ${User::class}
    FROM ${User::class}
    WHERE ${User_.email} = $email
""" }
```

</TabItem>
<TabItem value="java" label="Java">

```java
orm.query(sql("""
    SELECT ${User.class}
    FROM ${User.class}
    WHERE ${User_.email} = ${email}"""))
```

</TabItem>
</Tabs>

### Nested Column References

Metamodel fields support path navigation for `@FK` relationships. This lets you reference columns on joined tables without writing the join alias yourself. Storm resolves the path to the correct alias based on the auto-generated joins.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Reference a column through a relationship
orm.query { """
    SELECT ${User::class}
    FROM ${User::class}
    WHERE ${User_.city.country.code} = ${"US"}
""" }
```

</TabItem>
<TabItem value="java" label="Java">

```java
orm.query(sql("""
    SELECT ${User.class}
    FROM ${User.class}
    WHERE ${User_.city.country.code} = ${"US"}"""))
```

</TabItem>
</Tabs>

This generates:

```sql
WHERE co.code = ?
```

The alias (`co`) is resolved from the auto-generated joins.

### Column in Different Contexts

Use `column()` to explicitly reference a column with alias resolution:

```kotlin
orm.query { """
    SELECT ${User::class}
    FROM ${User::class}
    ORDER BY ${column(User_.email)}
""" }
```

---

## ResolveScope

When working with subqueries or nested template expressions, you may need to control how Storm resolves table aliases. The `ResolveScope` enum determines where Storm looks for aliases when resolving a column or table reference.

| Scope | Behavior |
|-------|----------|
| `CASCADE` | Enforce unambiguity by requiring the alias to be resolved uniquely. This is the default. |
| `INNER` | Resolve only within the current (innermost) scope. Fails if the alias is not defined locally. |
| `OUTER` | Resolve only from outer scope(s), ignoring locally defined aliases. |

The `alias()` and `column()` template functions accept an optional `ResolveScope` parameter. This is most useful in correlated subqueries where the same entity appears in both the outer and inner query. For example, selecting all pets that have at least one visit:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val pets = orm.entity(Pet::class)
    .select()
    .whereExists { subquery<Visit>()
        .where { "${column(Visit_.pet, INNER)} = ${column(Pet_.id, OUTER)}" }
    }
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
var pets = orm.entity(Pet.class).select()
        .where(wb -> wb.exists(
                wb.subquery(Visit.class)
                        .where(sql("${column(Visit_.pet, INNER)} = ${column(Pet_.id, OUTER)}"))))
        .getResultList();
```

</TabItem>
</Tabs>

The `column()` function with a metamodel reference resolves to the fully qualified column name (e.g., `v.pet_id` and `p.id`). `INNER` tells Storm to resolve `Visit_.pet` from the subquery, while `OUTER` resolves `Pet_.id` from the main query.

In a comparison built without a template, `outer(Pet_.id)` names the column of the main query: `subquery<Visit>().where(Visit_.pet.id eq outer(Pet_.id))`. See [Correlated Subqueries](queries.md#correlated-subqueries).

In most cases the default `CASCADE` scope is correct, because it ensures that each alias resolves to exactly one table. Use `INNER` or `OUTER` when writing correlated subqueries where you need to control whether a reference resolves to the inner query's tables or the outer query's tables.

---

## Common Template Elements

Most queries only need a few template elements. Here are the ones you'll use most often:

| Element | Description |
|---------|-------------|
| `${Class}` | Type reference for SELECT columns or FROM clause |
| `${Metamodel_}` (e.g., `${User_.email}`) | Column reference with automatic alias resolution |
| `${column(Metamodel)}` | Explicit column reference |
| `${table(Class)}` | Table reference without auto-join |
| `${from(Class, autoJoin)}` | FROM clause with auto-join control |
| `${unsafe(String)}` | Raw SQL (use with caution) |

For advanced use cases like batch operations, subqueries, or custom insert/update statements, Storm provides additional elements. See the `Templates` class for the full API.

---

## Examples

The following examples demonstrate common query patterns using SQL templates. Each combines multiple template features (type references, metamodel columns, parameter binding) into a complete query.

### Filtering with Metamodel

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val users = orm.query { """
    SELECT ${User::class}
    FROM ${User::class}
    WHERE ${User_.city.country.code} = ${"US"}
      AND ${User_.email} LIKE ${"%@example.com"}
""" }.resultList<User>()
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<User> users = orm.query(sql("""
        SELECT ${User.class}
        FROM ${User.class}
        WHERE ${User_.city.country.code} = ${"US"}
          AND ${User_.email} LIKE ${"%@example.com"}"""))
    .getResultList(User.class);
```

</TabItem>
</Tabs>

### Custom Joins

When auto-join does not produce the join type or condition you need, disable it with `from(Class, autoJoin = false)` and write explicit join clauses. This is common for LEFT JOINs with aggregation or joins on non-FK conditions.

```kotlin
orm.query { """
    SELECT ${User_.id}, COUNT(${Order_.id})
    FROM ${from(User::class, autoJoin = false)}
    LEFT JOIN ${table(Order::class)} ON ${Order_.userId} = ${User_.id}
    GROUP BY ${User_.id}
""" }
```

### Subquery

Subqueries use `column()` and `table()` to reference columns and tables without triggering auto-join generation. This keeps the subquery self-contained, with its own FROM clause and alias scope.

```kotlin
orm.query { """
    SELECT ${User::class}
    FROM ${User::class}
    WHERE ${User_.id} IN (
        SELECT ${column(Order_.userId)}
        FROM ${table(Order::class)}
        WHERE ${Order_.total} > ${1000}
    )
""" }
```

### Queries with WITH

Write a query with a `WITH` clause as plain SQL: use the names of the tables and columns, and interpolate only the values. The result goes into a class of its own, not into an entity. This query reads a manager and everyone below them:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class TeamMember(val id: Int, val name: String)

val team = orm.query { """
    WITH RECURSIVE team (id, name) AS (
        SELECT id, name FROM employee WHERE id = ${managerId}
        UNION ALL
        SELECT e.id, e.name FROM employee e JOIN team t ON e.manager_id = t.id
    )
    SELECT id, name FROM team
""" }.resultList<TeamMember>()
```

</TabItem>
<TabItem value="java" label="Java">

```java
record TeamMember(int id, String name) {}

List<TeamMember> team = orm.query(sql("""
        WITH RECURSIVE team (id, name) AS (
            SELECT id, name FROM employee WHERE id = ${managerId}
            UNION ALL
            SELECT e.id, e.name FROM employee e JOIN team t ON e.manager_id = t.id
        )
        SELECT id, name FROM team"""))
    .getResultList(TeamMember.class);
```

</TabItem>
</Tabs>

The values are still bound as parameters. Names written as text are not checked at compile time, so cover such a query with a test.

---

## Template Processing

Since all Storm operations are built on the SQL template engine, understanding how templates are processed helps explain Storm's performance characteristics. Whether you use repository methods like `findById()` or write custom queries, the same template engine powers every database interaction.

Storm processes templates in two distinct steps:

1. **Compilation.** The template is parsed and analyzed. Storm resolves table aliases, traverses record type graphs to determine `@FK` relationships, generates the appropriate joins, and produces a reusable SQL shape with parameter placeholders. This step involves type introspection, alias management, and SQL construction.

2. **Binding.** Parameter values are substituted into the compiled template. This step is lightweight: it simply fills in the placeholders with actual values and prepares the statement for execution.

The compilation step does the heavy lifting. It analyzes your record types, walks through nested relationships, determines which joins are needed and in what order, and assembles the final SQL structure. The binding step, by contrast, is a straightforward value substitution.

Because the template model closely mirrors SQL structure, compilation is already fast. Storm doesn't need to translate between paradigms or build complex query plans. The template essentially describes the SQL you want, and Storm fills in the details like column lists, aliases, and join conditions. This direct mapping keeps compilation overhead low even without caching.

### Compilation Caching

Storm caches compiled templates to eliminate even this small overhead on repeated queries. The cache key is based on the template structure, not the parameter values. When you execute the same query pattern with different parameter values, Storm retrieves the compiled template from the cache and only performs the binding step.

```kotlin
// First execution: full compilation + binding
users.find(User_.email eq "alice@example.com")

// Subsequent executions: cache hit, binding only
users.find(User_.email eq "bob@example.com")
users.find(User_.email eq "charlie@example.com")
```

This applies to all Storm operations. Repository methods like `findAll()`, `insert()`, and `update()` benefit from the same caching mechanism. Once a query pattern has been compiled, repeated use across your application reuses the cached compilation.

The performance improvement from caching is significant, typically 10-20x faster for cached queries compared to full compilation. For most applications, templates are compiled once during the initial requests and then served from cache for the lifetime of the application.

### Why This Matters

Traditional database latency from network round-trips and query execution is handled efficiently by modern runtimes through non-blocking IO and asynchronous operations. This means IO-bound work scales well without consuming threads or CPU cycles while waiting.

At high scale, CPU time becomes the limiting factor. A server handling thousands of requests per second needs to minimize per-request overhead. Compilation caching ensures that Storm contributes minimal CPU overhead after the initial warmup period, leaving cycles available for your application logic and allowing better utilization of your hardware.
