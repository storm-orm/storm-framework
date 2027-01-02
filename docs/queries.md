# Queries

import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

All Storm queries are type-safe: the generated metamodel (`User_`, `City_`, etc.) catches errors at compile time rather than at runtime.

Key features:
- **Compile-time checked** -- field references are validated by the metamodel
- **No string-based queries** -- no risk of typos in column names
- **One statement for the entity graph** -- related entities load in JOINs, not N+1 queries. See [Statements per Call](relationships.md#statements-per-call)
- **Two styles** -- quick methods for simple cases, fluent builder for complex queries

---

## Choosing a Query Approach

Storm offers three ways to query data, each suited to different complexity levels:

| Approach | Best for | Type safety | Flexibility |
|----------|----------|-------------|-------------|
| **Repository `findBy` / `findAllBy`** | Lookups by primary key or any single field | Full compile-time | Low (single-field equality or `IN`) |
| **Query DSL** | Filtering, ordering, pagination with type-safe conditions | Full compile-time | Medium (AND/OR predicates, joins, ordering) |
| **SQL Templates** | Complex joins, subqueries, CTEs, window functions, database-specific SQL | Column references checked at compile time, SQL structure at runtime | High (full SQL control) |

Start with the simplest approach that meets your needs. Use `findById`, `findBy`, or `findAllBy` for straightforward lookups. Move to the query builder when you need compound filters or pagination. Use SQL templates when you need SQL features the DSL does not cover.

---

## Quick Queries

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

Storm for Kotlin offers two complementary query styles; use whichever fits best.

For simple queries, use methods directly on the ORM template:

```kotlin
// Find single entity with predicate
val user: User? = orm.find(User_.email eq email)

// Find all matching
val users: List<User> = orm.findAll(User_.city eq city)

// Find by field value
val user: User? = orm.findBy(User_.email, email)

// Check existence
val exists: Boolean = orm.existsBy(User_.email, email)
```

</TabItem>
<TabItem value="java" label="Java">

The Java repository exposes the same `EntityRepository` interface as Kotlin. Obtain it with `orm.entity(Class)`. Field-based finders (`findBy`, `findAllBy`, `getBy`) cover single-column lookups; the fluent query builder handles anything more complex. Return types use `Optional` for single results and `List` for collections.

```java
var users = orm.entity(User.class);

// Find by ID
Optional<User> user = users.findById(userId);

// Find one by a field value
Optional<User> byEmail = users.findBy(User_.email, email);

// Find all matching a field value
List<User> usersInCity = users.findAllBy(User_.city, city);

// Find all whose field matches any of several values (WHERE ... IN)
List<User> selected = users.findAllBy(User_.city, cities);

// Count
long count = users.count();
```

</TabItem>
</Tabs>

---

## Repository Queries

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

For more complex operations, use the repository:

```kotlin
val users = orm.entity(User::class)

// Find by ID
val user: User? = users.findById(userId)

// Find with predicate
val user: User? = users.find(User_.email eq email)

// Find all matching
val usersInCity: List<User> = users.findAll(User_.city eq city)

// Count
val count: Long = users.count()

// Exists
val exists: Boolean = users.existsById(userId)
```

</TabItem>
<TabItem value="java" label="Java">

For more complex operations, use the repository:

```java
var users = orm.entity(User.class);

// Find by ID
Optional<User> user = users.findById(userId);

// Find one by a field value
Optional<User> byEmail = users.findBy(User_.email, email);

// Require exactly one (throws if none, or if more than one)
User owner = users.getBy(User_.email, email);

// Find all matching a field value
List<User> usersInCity = users.findAllBy(User_.city, city);

// Count and exists
long count = users.count();
boolean exists = users.existsById(userId);
```

</TabItem>
</Tabs>

---

## Filtering with Predicates

Predicate paths traverse the entity graph (`User_.city.country.name`), and they may also navigate *through* a `Ref` foreign key. Storm adds the join for the referenced table on demand, only for a query that references a column beyond the foreign key. This holds for every clause that names a column: `where`, `orderBy`, `groupBy`, `having`, and custom selected columns. See [Querying Through Refs](refs.md#querying-through-refs).

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

Combine conditions with `and` and `or`:

```kotlin
// AND condition
val users = orm.findAll(
    (User_.city eq city) and (User_.birthDate less LocalDate.of(2000, 1, 1))
)

// OR condition
val users = orm.findAll(
    (User_.role eq adminRole) or (User_.role eq superUserRole)
)

// Complex conditions
val users = orm.entity(User::class)
    .select()
    .where(
        (User_.city eq city) and (
            (User_.role eq adminRole) or (User_.birthDate greaterEq LocalDate.of(1990, 1, 1))
        )
    )
    .resultList
```

### Operators

| Operator | Description |
|----------|-------------|
| `eq` | Equals |
| `neq` | Not equals |
| `less` | Less than |
| `lessEq` | Less than or equals |
| `greater` | Greater than |
| `greaterEq` | Greater than or equals |
| `like` | LIKE pattern match |
| `notLike` | NOT LIKE |
| `contains` / `notContains` | Contains the text, matched literally |
| `startsWith` / `notStartsWith` | Starts with the text, matched literally |
| `endsWith` / `notEndsWith` | Ends with the text, matched literally |
| `eqIgnoreCase` / `neqIgnoreCase` | Equals the text, ignoring case |
| `containsIgnoreCase` / `notContainsIgnoreCase` | Contains the text, matched literally and ignoring case |
| `startsWithIgnoreCase` / `notStartsWithIgnoreCase` | Starts with the text, matched literally and ignoring case |
| `endsWithIgnoreCase` / `notEndsWithIgnoreCase` | Ends with the text, matched literally and ignoring case |
| `isNull` | IS NULL |
| `isNotNull` | IS NOT NULL |
| `isTrue` / `isFalse` | The boolean is true, or false |
| `between` | BETWEEN a lower and an upper bound |
| `inList` | IN (list) |
| `notInList` | NOT IN (list) |

`contains`, `startsWith` and `endsWith` take text rather than a pattern. Storm escapes the characters the database reads as wildcards and adds the wildcards itself, so text a user typed, such as `50%` or `a_b`, matches exactly that text on every database. Use `like` when you write the pattern yourself.

`eq`, `contains`, `startsWith` and `endsWith` compare text as the column's collation does, which ignores case on some databases and not on others. Their `IgnoreCase` forms ignore case on every database: the database lowers the column and the value alike, `LOWER(name) LIKE LOWER(?) ESCAPE '!'`, so one rule decides what a letter's lower case is. They ignore case, and accents follow the column's collation: MySQL and MariaDB ignore them under their default collations, the other databases compare them as they are, and SQLite lowers ASCII letters only unless it is built with ICU. A plain index does not serve a lowered column, so index the lowered expression where the comparison must be served by one, and keep the plain operators on a column whose collation ignores case already.

```kotlin
val users = orm.findAll(User_.email like "%@example.com")
val users = orm.findAll(User_.email contains searchText)
val users = orm.findAll(User_.name containsIgnoreCase searchText)
val user = orm.find(User_.email eqIgnoreCase email)
val users = orm.findAll(User_.deletedAt.isNull())
val users = orm.findAll(User_.role inList listOf(adminRole, userRole))
```

A custom operator implements the kind of `Operator` that fits the number of values it takes and is passed to `compare`, as in `User_.name.compare(SOUNDS_LIKE, name)`.

</TabItem>
<TabItem value="java" label="Java">

Combine conditions using the lambda-based `where` builder. The `it` parameter provides access to the condition factory, which you chain with `.and()` or `.or()` calls to compose compound predicates. A chain reads left to right: `a.or(b).and(c)` is `(a OR b) AND c`. To group differently, nest the call: `a.or(b.and(c))`.

```java
// AND condition
List<User> users = orm.entity(User.class)
    .select()
    .where(it -> it.where(User_.city, EQUALS, city)
            .and(it.where(User_.birthDate, LESS_THAN, LocalDate.of(2000, 1, 1))))
    .getResultList();

// OR condition
List<User> users = orm.entity(User.class)
    .select()
    .where(it -> it.where(User_.role, EQUALS, adminRole)
            .or(it.where(User_.role, EQUALS, superUserRole)))
    .getResultList();
```

### Predicates as Values

`Predicates.where(...)` builds the same conditions outside a query, as a value. A predicate is stored, reused and combined with `.and()` and `.or()`, and passed to `where`, `having` and `orderFirst` on a query builder and to the repository methods.

```java
import static st.orm.template.Predicates.where;

var adults = where(User_.city, EQUALS, city)
        .and(where(User_.role, EQUALS, adminRole)
                .or(where(User_.birthDate, LESS_THAN_OR_EQUAL, LocalDate.of(1990, 1, 1))));

List<User> found = users.findAll(adults);
long count = users.count(adults);
boolean any = users.exists(adults);

// On a query builder, next to other clauses.
List<User> page = users.select()
    .where(adults)
    .orderBy(User_.name)
    .limit(20)
    .getResultList();
```

The repository methods that take a predicate are `find`, `findRef`, `get`, `getRef`, `findAll`, `findAllRef`, `count`, `exists`, `select` and `selectRef`, and on an entity repository `delete` and `removeAll`. `find` returns an `Optional`, and `get` throws when no row matches.

`having` takes a predicate too, which gives a `HAVING` clause with `OR`:

```java
List<Long> counts = users.selectCount()
    .groupBy(User_.city)
    .having(where(User_.city, EQUALS, amsterdam).or(where(User_.city, EQUALS, rotterdam)))
    .getResultList();
```

### Filtering (SQL Templates)

SQL Templates let you write SQL directly while retaining type safety. Entity references and metamodel fields are interpolated into the template, and parameter values are bound safely. This approach is well suited for queries that use database-specific syntax, CTEs, or window functions that the DSL does not cover.

```java
List<User> users = orm.query(sql("""
        SELECT ${User.class}
        FROM ${User.class}
        WHERE ${city}
          AND ${User_.birthDate} < ${LocalDate.of(2000, 1, 1)}"""))
    .getResultList(User.class);
```

### Operators

| Operator | Description |
|----------|-------------|
| `EQUALS` | Equals |
| `NOT_EQUALS` | Not equals |
| `LESS_THAN` | Less than |
| `LESS_THAN_OR_EQUAL` | Less than or equals |
| `GREATER_THAN` | Greater than |
| `GREATER_THAN_OR_EQUAL` | Greater than or equals |
| `LIKE` | LIKE pattern match |
| `NOT_LIKE` | NOT LIKE |
| `CONTAINS` / `NOT_CONTAINS` | Contains the text, matched literally |
| `STARTS_WITH` / `NOT_STARTS_WITH` | Starts with the text, matched literally |
| `ENDS_WITH` / `NOT_ENDS_WITH` | Ends with the text, matched literally |
| `EQUALS_IGNORE_CASE` / `NOT_EQUALS_IGNORE_CASE` | Equals the text, ignoring case |
| `CONTAINS_IGNORE_CASE` / `NOT_CONTAINS_IGNORE_CASE` | Contains the text, matched literally and ignoring case |
| `STARTS_WITH_IGNORE_CASE` / `NOT_STARTS_WITH_IGNORE_CASE` | Starts with the text, matched literally and ignoring case |
| `ENDS_WITH_IGNORE_CASE` / `NOT_ENDS_WITH_IGNORE_CASE` | Ends with the text, matched literally and ignoring case |
| `IS_NULL` | IS NULL |
| `IS_NOT_NULL` | IS NOT NULL |
| `IS_TRUE` / `IS_FALSE` | The boolean is true, or false |
| `BETWEEN` | BETWEEN a lower and an upper bound |
| `IN` | IN (list) |
| `NOT_IN` | NOT IN (list) |

An operator takes a fixed number of values, and the compiler checks it. `IS_NULL`, `IS_NOT_NULL`, `IS_TRUE` and `IS_FALSE` take none, `BETWEEN` takes a lower and an upper bound, `IN` and `NOT_IN` take a list, and every other operator takes one value. A value is of the type of the path, so a path to an entity takes the entity; a `Ref` goes to `whereRef`, with the same operators.

```java
.where(User_.deletedAt, IS_NULL)
.where(User_.email, EQUALS, email)
.where(User_.birthDate, BETWEEN, from, to)
.where(User_.role, IN, List.of(adminRole, userRole))
.whereRef(User_.city, EQUALS, cityRef)
```

A custom operator implements the kind of `Operator` that fits the number of values it takes: `Operator.Check`, `Operator.Comparison`, `Operator.Range` or `Operator.Membership`.

`CONTAINS`, `STARTS_WITH` and `ENDS_WITH` take text rather than a pattern. Storm escapes the characters the database reads as wildcards and adds the wildcards itself, so text a user typed, such as `50%` or `a_b`, matches exactly that text on every database. Use `LIKE` when you write the pattern yourself.

`EQUALS`, `CONTAINS`, `STARTS_WITH` and `ENDS_WITH` compare text as the column's collation does, which ignores case on some databases and not on others. Their `IGNORE_CASE` forms ignore case on every database: the database lowers the column and the value alike, `LOWER(name) LIKE LOWER(?) ESCAPE '!'`, so one rule decides what a letter's lower case is. They ignore case, and accents follow the column's collation: MySQL and MariaDB ignore them under their default collations, the other databases compare them as they are, and SQLite lowers ASCII letters only unless it is built with ICU. A plain index does not serve a lowered column, so index the lowered expression where the comparison must be served by one, and keep the plain operators on a column whose collation ignores case already.

```java
List<User> users = orm.entity(User.class)
    .select()
    .where(User_.email, LIKE, "%@example.com")
    .getResultList();

List<User> matches = orm.entity(User.class)
    .select()
    .where(User_.email, CONTAINS, searchText)
    .getResultList();

List<User> found = orm.entity(User.class)
    .select()
    .where(User_.name, CONTAINS_IGNORE_CASE, searchText)
    .getResultList();
```

</TabItem>
</Tabs>

### Comparing Two Columns

A predicate compares a column with a value. It compares a column with another column of the query the same way: the other side is a path instead of a value, and both resolve as any path does, to a table of the query or to a path joined on demand. A path on a table outside the query is refused when the query is built. A foreign key compares with a foreign key to the same table, by its key columns, so a compound key compares column by column. The visits where the treating vet is the pet's regular vet:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val visits = orm.entity(Visit::class)
    .select()
    .where(Visit_.vet eq Visit_.pet.regularVet)
    .resultList
```

`neq`, `less`, `lessEq`, `greater` and `greaterEq` take a path the same way.

</TabItem>
<TabItem value="java" label="Java">

```java
List<Visit> visits = orm.entity(Visit.class)
    .select()
    .where(Visit_.vet, EQUALS, Visit_.pet.regularVet)
    .getResultList();
```

</TabItem>
</Tabs>

```sql
SELECT ...
FROM visit v
INNER JOIN pet p ON v.pet_id = p.id
WHERE v.vet_id = p.regular_vet_id
```

The key of a table reached through a foreign key is the foreign key column itself: `Pet_.owner.id` is `p.owner_id`, wherever the pet is in the query, so comparing it joins nothing.

The same comparison goes in `having` and in a join condition, on a semi-join or anti-join as well, where the condition is placed in the join's subquery and a column of the query's own table names the row the subquery is correlated on. A predicate also states the relation of a join as a whole, in place of the table to join on: an invoice per pet and vet, read next to the visits, is the one sharing both keys with the visit. See [Join Conditions](#join-conditions).

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val visits = orm.entity(Visit::class)
    .select()
    .leftJoin<Invoice>().on((Invoice_.pet eq Visit_.pet) and (Invoice_.vet eq Visit_.vet))
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<Visit> visits = orm.entity(Visit.class)
    .select()
    .leftJoin(Invoice.class).on(it -> it.where(Invoice_.pet, EQUALS, Visit_.pet).and(it.where(Invoice_.vet, EQUALS, Visit_.vet)))
    .getResultList();
```

</TabItem>
</Tabs>

```sql
SELECT ...
FROM visit v
LEFT JOIN invoice i ON i.pet_id = v.pet_id AND (i.vet_id = v.vet_id)
```

### Comparing the Row Itself

A foreign key path compares by key and takes the entity: `Pet_.owner inList owners` needs no ids. The root metamodel names the row itself and compares it the same way, by its primary key. In Kotlin the generated `Pet_` is the root metamodel; in Java it is `Metamodel.root(Pet.class)`. The pets of the given owners, leaving out the pets the caller already shows:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val pets = orm.entity(Pet::class)
    .select()
    .where((Pet_.owner inList owners) and (Pet_ notInList shown))
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<Pet> pets = orm.entity(Pet.class)
    .select()
    .where(it -> it.where(Pet_.owner, IN, owners).and(it.where(Metamodel.root(Pet.class), NOT_IN, shown)))
    .getResultList();
```

</TabItem>
</Tabs>

```sql
SELECT ...
FROM pet p
WHERE p.owner_id IN (?, ?) AND p.id NOT IN (?, ?)
```

`eq`, `neq`, `inList` and `notInList` take entities, `inRefs` and `notInRefs` take refs; in Java, `EQUALS`, `NOT_EQUALS`, `IN` and `NOT_IN` take entities in `where` and refs in `whereRef`. The row compares with a path to the same table as a foreign key does: `Pet_ neq outer(Pet_)` in a subquery names a pet other than the enclosing one, and `Visit_.pet eq Pet_` in a join predicate is a key match. `orderBy(Pet_)` and `groupBy(Pet_)` order and group by the primary key. A compound primary key compares column by column. `where(records)` matches the same rows as `Pet_ inList records`. A table without a primary key has nothing to compare the row by, and a comparison on its root is refused with an error naming the table.

### IN Lists {#in-lists}

An `IN` list, from `inList` and `IN`, `findAllById` or `whereId`, binds as one array parameter on PostgreSQL, `id = ANY(?)`: one statement for every length of the list, so the database parses, plans and caches one statement for a lookup that takes a varying number of keys rather than one per length, and a long list binds one parameter rather than one per value, which is also faster. Measured on a lookup of 1 to 200 ids in turn, the array form ran 13% faster than a placeholder per value. Elsewhere the list renders a placeholder per value. A list compared through a [SQL function](search.md#ignoring-accents) renders placeholders on every database, since the function is applied to each value.

`storm.in_list` selects the shape, as a system property or in the `StormConfig` a template is built with: `auto`, the default; `padded`, a placeholder per value on every dialect, padded to the next power of two by repeating the last value, so lengths 1 to 1,000 render as 11 statements instead of 1,000, for a database whose plan cache fills with the lengths, such as Oracle's shared pool or SQL Server's plan cache; `exact`, one placeholder per value everywhere, for a query whose plan turns out worse under the array. Padding changes no result, since membership of a set is not changed by a repeated member, for `IN`, `NOT IN` and a list holding `NULL` alike. It binds the repeated values, which cost more than they saved on PostgreSQL, where the array form is the better shape, so `padded` and `exact` both forgo the array: they are for a database without one, or a query that does worse under it. A padded list never exceeds what the database allows in a list or a statement; where the next power of two would, the list keeps its length. A template that inlines its parameters renders every value as a literal and is not shaped. A statement whose list has rendered with eight different lengths as placeholders carries [advice](advice.md#in-list-shapes), in the advice log in development and on its slow line in production, where the line also says in how many lengths the shape has run; a database that keeps no plan per statement text, as MySQL and MariaDB with their drivers' client-side prepared statements, gets none, since every length costs it the same there.

A list that renders a placeholder per value counts against the bind parameters a statement may carry, and SQL Server accepts at most 2,098 per statement. The repository methods that take a list of keys, such as `findAllById`, `countById`, `removeById` and `removeByRef`, split the keys into statements of 1000 keys by default, within the limit. For a compound key that is 100 on a database that does not compare several columns in one `IN` list, which are SQL Server and SQLite. A chunk size you choose, or an `IN` list in a query you build yourself, that binds more than 2,098 values fails with the server's parameter limit error; for a larger set, filter through a join or a subquery instead of a list of values.

### Composing Multiple Filters

Multiple `where()` calls on the same query builder are combined with AND. This lets you build up filters incrementally, which is useful when conditions are added conditionally in application code.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val results = orm.entity(User::class)
    .select()
    .where(User_.email like "%@example.com")
    .where(User_.city eq city)           // AND-combined with previous where
    .resultList
```

Builder-style `where()` calls (with `and`/`or` predicates) compose with other `where()` calls in the same way:

```kotlin
val results = orm.entity(User::class)
    .select()
    .where(User_.email like "%@example.com")
    .where(                              // AND-combined with the email filter above
        (User_.role eq adminRole) or (User_.role eq superUserRole)
    )
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<User> results = orm.entity(User.class)
    .select()
    .where(User_.email, LIKE, "%@example.com")
    .where(User_.city, EQUALS, city)     // AND-combined with previous where
    .getResultList();
```

Builder-style `where()` calls (with `and`/`or` predicates) compose with other `where()` calls in the same way:

```java
List<User> results = orm.entity(User.class)
    .select()
    .where(User_.email, LIKE, "%@example.com")
    .where(it -> it.where(User_.role, EQUALS, adminRole)  // AND-combined with the email filter
            .or(it.where(User_.role, EQUALS, superUserRole)))
    .getResultList();
```

</TabItem>
</Tabs>

### SQL Functions

Some comparisons need the column normalized first: an email imported with stray spaces, a search that should ignore accents, a code stored in mixed formats. Doing that in the application means a second, normalized copy of the column, or normalizing the input in code and hoping it matches what the database stored. A `SqlFunction` has the database do it instead: it applies a database function of one argument to a column, wherever a query takes the column: every operator, `search`, `suggest`, `orderFirst`, `orderBy`, `groupBy` and a template placeholder. A comparison applies the function to both sides, the column and the value, so the database computes both and the application computes neither.

The call renders exactly as written, so an expression index built on the same call serves the query: the column keeps one copy of its data, and the index holds the normalized form.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Emails imported with stray spaces still match, through an index on trim(email).
val trim = SqlFunction.of<String>("trim")

val user = orm.entity(User::class)
    .select()
    .where(trim(User_.email) eq email)    // trim(u.email) = trim(?)
    .singleResult
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Emails imported with stray spaces still match, through an index on trim(email).
SqlFunction<String> trim = SqlFunction.of("trim");

User user = orm.entity(User.class)
    .select()
    .where(trim.apply(User_.email), EQUALS, email)    // trim(u.email) = trim(?)
    .getSingleResult();
```

</TabItem>
</Tabs>

- The name is a SQL identifier, optionally qualified by a schema; anything else is refused when the function is declared.
- The column is a single column: a path through a relation joins its table as for the column itself, and a path spanning several columns is refused.
- For the text operators the value the function receives is the pattern, escaped and with its wildcards, so the function must leave `%`, `_`, SQL Server's `[` and the escape character `!` alone.
- A call is computed by the database, so a record holds no value for it. A keyset `Scrollable` refuses it as key or sort field; `orderBy` and `Pageable` sort by it.
- Calls nest: `lower(foldAccents(Owner_.lastName))` (Java: `lower.apply(foldAccents.apply(Owner_.lastName))`) renders `lower(fold_accents(o.last_name))`.

The most common function is one that removes accents, so a search ignores them; see [Ignoring Accents](search.md#ignoring-accents).

### Searching Text

For a search box, pass what the user typed to `search` with the columns to look in. Every word of the input must match one of the columns, ignoring case and matching the input literally, so `berg madison` finds an owner named Van den Berg in Madison through the last name and the city. A type-ahead box that queries as the user types uses `suggest`, which stays served by the index however little has been typed:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val owners = orm.entity(Owner::class)
    .select()
    .where(search(input, Owner_.lastName, Owner_.address.city.name))
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<Owner> owners = orm.entity(Owner.class)
    .select()
    .where(it -> it.search(input, Owner_.lastName, Owner_.address.city.name))
    .getResultList();
```

</TabItem>
</Tabs>

See [Search](search.md) for how the input is split into words, suggestions, searching related rows, ranking the matches, and the indexes that serve a search.

---

## Ordering

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

Use `orderBy` to control result ordering. Pass multiple fields as arguments to sort by more than one column. Use `orderByDescending` for descending order on a single field.

```kotlin
val users = orm.entity(User::class)
    .select()
    .orderBy(User_.name)
    .resultList

// Descending
val users = orm.entity(User::class)
    .select()
    .orderByDescending(User_.createdAt)
    .resultList

// Multiple fields (all ascending)
val users = orm.entity(User::class)
    .select()
    .orderBy(User_.lastName, User_.firstName)
    .resultList
```

Multiple `orderBy` and `orderByDescending` calls can be chained to build multi-column sort clauses with mixed directions. Each call appends to the existing ORDER BY clause rather than replacing it, so you can mix ascending and descending columns freely.

```kotlin
// Mixed sort directions: last name ascending, first name descending
val users = orm.entity(User::class)
    .select()
    .orderBy(User_.lastName)
    .orderByDescending(User_.firstName)
    .resultList
```

When a path passed to `orderBy` or `orderByDescending` resolves to multiple columns, it expands to those columns in order, resolved exactly as a predicate on that path would be. An inline record (embedded component) expands into its component columns: if `User_.fullName` is an inline record with `lastName` and `firstName` fields, `orderBy(User_.fullName)` produces `ORDER BY last_name, first_name`. A foreign key expands to its foreign key column(s) on the referencing table, without joining the referenced table, so `orderBy(Visit_.pet)` orders by `visit.pet_id` and a foreign key to a table with a compound primary key contributes every foreign key column once. With `orderByDescending`, `DESC` follows every expanded column.

For full control over the ORDER BY clause (for example, to use SQL expressions or database-specific syntax), use the template overload. Metamodel fields are resolved to their column names automatically.

```kotlin
// Mixed sort directions (template)
val users = orm.entity(User::class)
    .select()
    .orderBy { "${User_.lastName}, ${User_.firstName} DESC" }
    .resultList
```

`orderFirst` sorts by a condition: the rows matching the predicate come before the rows that do not, and the keys after it order each part. It appends a key like `orderBy`, and takes any predicate a WHERE clause takes.

```kotlin
// Admins first, then by name
val users = orm.entity(User::class)
    .select()
    .orderFirst(User_.role eq adminRole)
    .orderBy(User_.name)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

Use `orderBy` to sort results by one or more columns. Pass multiple fields as arguments for multi-column sorting. Use `orderByDescending` for descending order on a single field.

```java
// Ascending (default)
List<User> users = orm.entity(User.class)
    .select()
    .orderBy(User_.name)
    .getResultList();

// Descending
List<User> users = orm.entity(User.class)
    .select()
    .orderByDescending(User_.createdAt)
    .getResultList();

// Multiple fields (all ascending)
List<User> users = orm.entity(User.class)
    .select()
    .orderBy(User_.lastName, User_.firstName)
    .getResultList();
```

Chain `orderBy` and `orderByDescending` calls to mix ascending and descending columns. Each call appends to the ORDER BY clause.

```java
// Mixed sort directions: last name ascending, first name descending
List<User> users = orm.entity(User.class)
    .select()
    .orderBy(User_.lastName)
    .orderByDescending(User_.firstName)
    .getResultList();
```

When a path passed to `orderBy` or `orderByDescending` resolves to multiple columns (an inline record, or a foreign key to a table with a compound primary key), it expands to those columns in order, resolved exactly as a predicate on that path would be: component columns for an inline record, the foreign key column(s) on the referencing table for a foreign key.

For full control over the ORDER BY clause, use the template overload:

```java
// Mixed sort directions (template)
List<User> users = orm.entity(User.class)
    .select()
    .orderBy(sql("${User_.lastName}, ${User_.firstName} DESC"))
    .getResultList();
```

`orderFirst` sorts by a condition: the rows matching the predicate come before the rows that do not, and the keys after it order each part. It appends a key like `orderBy`, and takes the predicate as `where` does.

```java
// Admins first, then by name
List<User> users = orm.entity(User.class)
    .select()
    .orderFirst(it -> it.where(User_.role, EQUALS, adminRole))
    .orderBy(User_.name)
    .getResultList();
```

</TabItem>
</Tabs>

`orderFirst` renders `CASE WHEN <predicate> THEN 0 ELSE 1 END`, the same on every database. A keyset `scroll` follows it, its keys leading the `Scrollable`'s (see [Ranking Before the Sort Fields](pagination-and-scrolling.md#ranking-before-the-sort-fields)); a `distinct` query cannot be ranked. The predicate may be a `search` or `suggest`, which puts the rows found through the columns it names first. A predicate that holds for every row or for none, such as a list without values or a search without a word to match, tells no row from another and adds no key. See [Ranking the Matches](search.md#ranking-the-matches) for ranking search results.

### Ordering by Related Rows

A sort key may be a value of the rows related to each row, such as the latest visit of an owner's pets. A subquery computes it per row: it selects the value in a template, relates its rows to the query's row with [`outer`](#correlated-subqueries), and goes into the sort key in parentheses. The owners with a pet, those whose pets were seen most recently first:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val lastVisit = orm.subquery<Visit> { "MAX(${Visit_.visitDate})" }
    .where(Visit_.pet.owner.id eq outer(Owner_.id))

val owners = orm.entity(Owner::class)
    .select()
    .semiJoin<Pet>().on<Owner>()
    .orderByDescending { "($lastVisit)" }
    .orderBy(Owner_.lastName, Owner_.id)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
var lastVisit = orm.subquery(Visit.class, sql("MAX(${Visit_.visitDate})"))
    .where(it -> it.where(Visit_.pet.owner.id, EQUALS, outer(Owner_.id)));

List<Owner> owners = orm.entity(Owner.class)
    .select()
    .semiJoin(Pet.class).on(Owner.class)
    .orderByDescending(sql("(${lastVisit})"))
    .orderBy(Owner_.lastName, Owner_.id)
    .getResultList();
```

</TabItem>
</Tabs>

```sql
SELECT ...
FROM owner o
WHERE EXISTS (SELECT 1 FROM pet p WHERE p.owner_id = o.id)
ORDER BY (SELECT MAX(v.visit_date) FROM visit v INNER JOIN pet p ON v.pet_id = p.id WHERE p.owner_id = o.id) DESC,
         o.last_name, o.id
```

- The subquery only orders the rows. The semi-join, and every condition of the query, keeps deciding which rows come back, which a join grouped by the owner does not: a condition on the joined table then holds per joined row.
- The same subquery carries the value into a result type through the select template, so a list can show the date it is ordered by: `select(OwnerLastVisit::class) { "${Owner::class}, ($lastVisit)" }` in Kotlin, `select(OwnerLastVisit.class, sql("${Owner.class}, (${lastVisit})"))` in Java.
- A row without related rows sorts by NULL, and databases place NULL at different ends of an ordering. Where such rows are part of the result, give them a value with `COALESCE` around the aggregate, so they sort alike on every database.
- The database runs the subquery for every row the query finds, so it wants an index on the key it is correlated on, here `visit.pet_id`.
- A keyset `scroll` orders by columns a row holds, so it does not take a computed key; read such a list with `limit`.

## Aggregation

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

To perform GROUP BY queries with aggregate functions like COUNT, SUM, or AVG, define a result data class with the desired columns and pass a custom SELECT expression. Interpolating an entity or projection type generates the column list automatically, so you do not have to enumerate columns manually.

```kotlin
data class CityCount(val city: City, val count: Long)

val counts: List<CityCount> = orm.entity(User::class)
    .select(CityCount::class) { "${City::class}, COUNT(*)" }
    .groupBy(User_.city)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

Define a result record with the desired columns and pass a custom SELECT expression. The DSL approach uses `select(Class, template)` with `groupBy` to build the query.

```java
record CityCount(City city, long count) {}

List<CityCount> counts = orm.entity(User.class)
    .select(CityCount.class, sql("${City.class}, COUNT(*)"))
    .groupBy(User_.city)
    .getResultList();
```

</TabItem>
</Tabs>

These queries start from the users, so a city without users has no row. To count for every city, zero included, start from the cities and join the users with a left join; see [Counting the Children](one-to-many.md#counting-the-children).

An aggregate has no metamodel path, so a template orders by it. The ten cities with the most users:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val largest: List<CityCount> = orm.entity(User::class)
    .select(CityCount::class) { "${City::class}, COUNT(*)" }
    .groupBy(User_.city)
    .orderByDescending { "COUNT(*)" }
    .orderBy(User_.city)
    .limit(10)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<CityCount> largest = orm.entity(User.class)
    .select(CityCount.class, sql("${City.class}, COUNT(*)"))
    .groupBy(User_.city)
    .orderByDescending(sql("COUNT(*)"))
    .orderBy(User_.city)
    .limit(10)
    .getResultList();
```

</TabItem>
</Tabs>

The second `orderBy` decides between cities with the same number of users, so the result is the same on every call.

The result count of a grouped query, and the total of its `page`, is the number of groups.

### Grouping by an entity

A grouping states what one row stands for. `groupBy` accepts the entity you want one row of, and Storm emits whichever columns express that on the database in hand:

```kotlin
.groupBy(User_.city)      // one row per city
.groupBy(User_.city.id)   // the same relationship, so the same grouping
.groupBy(User_.id)        // one row per user
.groupBy(User_.birthDate) // one row per distinct birth date: a value, not an identity
```

The first three name an identity. The relationship, the key beyond it, and the query root's own key all say the same thing, and a reference says it too. The last names a value, and groups by that value literally.

**Group by each entity that the query selects.** Storm adds the other keys that the database asks for, such as the key of the city that an owner holds.

To select a single column of an entity instead of the whole entity, name the column in the grouping as well. `groupBy(Pet_.owner, Pet_.owner.lastName)` gives a row per owner with the last name. Keep the owner in the grouping, as two owners can have the same last name.

What matters is how many rows of the selected entity one group has. Take a query for pets that selects the `Owner`:

| `groupBy` | Owners per group | Result |
|---|---|---|
| `Pet_.owner` | One | The query runs |
| `Pet_.id` | One: a pet has one owner | The query runs |
| `Visit_.id`, with an inner join of the visits | One: a visit has one pet | The query runs |
| `Pet_.type` | Many | Storm refuses the query, and names the path to add: `Pet_.owner` |

The order of the paths does not matter, and Storm never adds a key that gives you more rows than you asked for. Storm follows foreign keys to tell how the rows relate. For a join on anything else, such as a template or a comparison of two dates, it adds no key across that join, and the database decides.

The databases differ in the columns that a grouping has to name. PostgreSQL, MySQL, MariaDB, SQLite and H2 take the key of the entity, and SQL Server and Oracle want every selected column of it. Storm writes what the database asks for, so the query stays the same.

**A foreign key can be empty.** For users without a city, the select list decides:

- `${City::class}` in Kotlin, `${City.class}` in Java, leaves them out. Every group has a city.
- `${User_.city}` gives them a group of their own, without a city. Declare that component as nullable: `Ref<City>?` in Kotlin, `@Nullable Ref<City>` in Java.

A query that selects two entities is grouped by both. The order, a condition on the groups and the cursor of a scroll can name the same paths:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class OwnerTypeCount(val owner: Owner, val type: PetType, val petCount: Long)

val counts = orm.entity(Pet::class)
    .select(OwnerTypeCount::class) { "${Owner::class}, ${PetType::class}, COUNT(*)" }
    .groupBy(Pet_.owner, Pet_.type)
    .orderBy(Pet_.owner, Pet_.type)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
record OwnerTypeCount(Owner owner, PetType type, long petCount) {}

List<OwnerTypeCount> counts = orm.entity(Pet.class)
    .select(OwnerTypeCount.class, sql("${Owner.class}, ${PetType.class}, COUNT(*)"))
    .groupBy(Pet_.owner, Pet_.type)
    .orderBy(Pet_.owner, Pet_.type)
    .getResultList();
```

</TabItem>
</Tabs>

### Grouping by an expression

Where the group is a computed value, such as a year, `groupBy` takes a template. Use the same expression in the select list:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class BirthYearCount(val year: Int, val count: Long)

val counts: List<BirthYearCount> = orm.entity(User::class)
    .select(BirthYearCount::class) { "EXTRACT(YEAR FROM ${User_.birthDate}), COUNT(*)" }
    .groupBy { "EXTRACT(YEAR FROM ${User_.birthDate})" }
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
record BirthYearCount(int year, long count) {}

List<BirthYearCount> counts = orm.entity(User.class)
    .select(BirthYearCount.class, sql("EXTRACT(YEAR FROM ${User_.birthDate}), COUNT(*)"))
    .groupBy(sql("EXTRACT(YEAR FROM ${User_.birthDate})"))
    .getResultList();
```

</TabItem>
</Tabs>

The expression is SQL of your database: SQL Server writes `YEAR(...)`, for example. Write constants in it as SQL text. A value that you interpolate becomes a parameter, and the database can take the two expressions for different ones.

### Grouping in a template

In a full [SQL template](sql-templates.md) you write the grouping yourself, and nothing is added to it. Name the key of every table whose columns the select list has. Here a city holds its country, so the select list has the columns of both:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val counts: List<CityCount> = orm.query { """
    SELECT ${City::class}, COUNT(*)
    FROM ${User::class}
    GROUP BY ${City_.id}, ${Country_.id}
""" }.resultList<CityCount>()
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<CityCount> counts = orm.query(sql("""
        SELECT ${City.class}, COUNT(*)
        FROM ${User.class}
        GROUP BY ${City_.id}, ${Country_.id}"""))
    .getResultList(CityCount.class);
```

</TabItem>
</Tabs>

SQL Server and Oracle want every selected column here instead of the keys. The `groupBy` of the query builder takes care of both, so prefer it where the query allows it.

### Filtering Groups

`having()` filters the groups that `groupBy()` produces, the way `where()` filters rows. A condition on a grouped
column takes a predicate; a condition on an aggregate takes a template, because no metamodel path names a
computed value.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Grouped column: a predicate
val counts: List<Long> = orm.entity(User::class)
    .selectCount()
    .groupBy(User_.city)
    .having((User_.city eq amsterdam) or (User_.city eq rotterdam))
    .resultList

// Aggregate: a template
val busy = orm.entity(User::class)
    .select(CityCount::class) { "${City::class}, COUNT(*)" }
    .groupBy(User_.city)
    .having { "COUNT(*) > $minimum" }
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Grouped column
List<Long> counts = orm.entity(User.class)
    .selectCount()
    .groupBy(User_.city)
    .having(User_.city, EQUALS, amsterdam)
    .getResultList();

// Aggregate: a template
List<CityCount> busy = orm.entity(User.class)
    .select(CityCount.class, sql("${City.class}, COUNT(*)"))
    .groupBy(User_.city)
    .having(sql("COUNT(*) > ${minimum}"))
    .getResultList();
```

</TabItem>
</Tabs>

Consecutive `having()` calls are AND-combined, each clause parenthesized, the same way consecutive `where()` calls
are. A disjunction is one predicate: compose it with infix `or` in Kotlin, and with `Predicates.where(...)` and
`.or()` in Java.

A joined entity's column goes through the same `having()` call: a join widens the query, so every clause accepts
paths from any entity in it. The predicate form takes the predicate directly rather than a builder: a HAVING
clause filters groups, so the id, ref and record matching that `where()`'s builder offers does not carry over.

## Data Retrieval Strategies

When working with large result sets, Storm reads them in parts: a slice, a page, a window, or a stream of windows. `offset()` and `limit()` on the query builder remain the manual baseline they build on.

| Read | Method | Result type | Count query | Typical use |
|------|--------|-------------|-------------|-------------|
| **Slice** | `slice(pageable)` | `Slice<R>` | no | "load more" without a total, queries without a unique key |
| **Page** | `page(pageable)` | `Page<R>` | yes | numbered pages, reports |
| **Scroll** | `scroll(scrollable)` | `Window<R>` | no | infinite scroll, REST cursors |
| **Windows** | `windows(size)` | `Stream<Window<R>>` or `Flow<Window<R>>` | no | batch jobs that write while they read |

**Slice** and **Page** navigate by offset, which the database pays for by scanning the skipped rows, so both degrade on large tables; a page adds a total count, a slice does not. **Scroll** and **Windows** navigate by keyset for constant cost at any depth, but move forward or backward from the current window only, and need a unique key.

For detailed usage, sorting, composite scrolling, `Window` type parameters, GROUP BY with scrolling, and REST cursor support, see [Pagination and Scrolling](pagination-and-scrolling.md).

### Quick examples


<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Offset and limit
val results = orm.entity(User::class).select()
    .orderBy(User_.createdAt)
    .offset(20).limit(10)
    .resultList

// Slice: a page without the count query
val slice: Slice<User> = orm.entity(User::class).select()
    .where(User_.email like "%@example.com")
    .slice(Pageable.ofSize(10))

// Pagination
val page: Page<User> = orm.entity(User::class).select()
    .where(User_.email like "%@example.com")
    .page(Pageable.ofSize(10))

// Scrolling
val window: Window<User> = users.scroll(Scrollable.of(User_.id, 20))
// next() is null when the window is empty.
// hasNext is informational; the developer decides whether to follow the cursor.
val next = window.next<User>()?.let { users.scroll(it) }
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Offset and limit
var results = orm.entity(User.class).select()
    .orderBy(User_.createdAt)
    .offset(20).limit(10)
    .getResultList();

// Slice: a page without the count query
Slice<User> slice = orm.entity(User.class).select()
    .where(User_.email, LIKE, "%@example.com")
    .slice(Pageable.ofSize(10));

// Pagination
Page<User> page = orm.entity(User.class).select()
    .where(User_.email, LIKE, "%@example.com")
    .page(Pageable.ofSize(10));

// Scrolling
Window<User> window = users.scroll(Scrollable.of(User_.id, 20));
// next() is non-null when the window has content.
// hasNext() is informational; the developer decides whether to follow the cursor.
var next = users.scroll(window.next());
```

</TabItem>
</Tabs>

## Selecting Another Type

A query returns the type it selects from, unless you name another result. There are two forms, and a repository and `orm.selectFrom(...)` have both:

- **A type of the query.** `select(City::class)` returns an entity or projection that the query joins, by a foreign key or by an explicit join, and Storm selects its columns. A [projection](projections.md#in-the-repository-of-the-entity) of the type the query selects from, or of one it joins, takes the place of that type: `users.select(UserView::class)`. A type that is not part of the query is refused before the statement is sent. The query returns one row per row it reads, so a city shows up once for each of its users; see [Distinct Results](#distinct-results).
- **Any other class.** `select(CityCount::class) { ... }` names the columns in a template, which fill the components of the class by position, as in [Aggregation](#aggregation). Two columns of the same type in the wrong order are not noticed, so prefer the first form where it fits.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val cities: List<City> = users.select(City::class).distinct().resultList
val sameCities: List<City> = orm.selectFrom<User, City>().distinct().resultList

val counts: List<CityCount> = users.select(CityCount::class) { "${City::class}, COUNT(*)" }
    .groupBy(User_.city)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<City> cities = users.select(City.class).distinct().getResultList();
List<City> sameCities = orm.selectFrom(User.class, City.class).distinct().getResultList();

List<CityCount> counts = users.select(CityCount.class, sql("${City.class}, COUNT(*)"))
    .groupBy(User_.city)
    .getResultList();
```

</TabItem>
</Tabs>

## Distinct Results

Add `.distinct()` to eliminate duplicate rows from the result set. This is useful when selecting a related entity type from a query that could produce duplicates due to one-to-many relationships. Use it instead of writing `DISTINCT` in the select template: with `.distinct()`, an `orderBy` on the foreign key names the key of the selected entity, as some databases require.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val cities = orm.entity(User::class)
    .select(City::class)
    .distinct()
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<City> cities = orm.entity(User.class)
    .select(City.class)
    .distinct()
    .getResultList();
```

</TabItem>
</Tabs>

---

## Grouped Results

Group results by a related record, typically the parent entity of a foreign key. The metamodel path names the
group key; the result is a map from parent to its children. The query reads the children, so a parent without
children is not part of the map. To read parents with their children, including the ones that have none, use a
[projection with a list](one-to-many.md):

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

The SQL is not affected by the grouping: the same select is executed and the results are grouped during
hydration, so the whole graph loads in a single query. Hydration does not pay for the duplication in the join
result: repeated group records are materialized once and grouped by instance identity, not by comparing record
fields. The returned map and its lists are unmodifiable and insertion-ordered: groups appear in the order their
first result is encountered and results in row order within each group, which without an `orderBy()` is the order
the database returns them in. The grouping does not depend on that order, since a group collects its results
wherever they fall in the result set, so order by what you want ordered rather than by the group key:
`orderBy(User_.city.name, User_.email)` gives the cities alphabetically with their users by email. Because
duplicate entities within a result set share the same instance, each result's reference to its group key is the
map key itself.

The where clause keeps its normal meaning: it filters the results, and a group appears only when at least one of
its results matches. The path must resolve to a non-null record for every result; narrow queries over nullable
foreign keys with a `where()` clause first. See [One-to-Many](one-to-many.md) for the
one-to-many loading pattern.

`resultGroupedBy` reads the group key from each hydrated record, so its path must be a value node from the
eagerly-loaded graph. A path *beyond* a `Ref` is navigation-only and cannot be a group key: it does not compile.
Group by the reference itself with `resultGroupedByRef`, which takes the foreign key without hydrating the target.
See [Navigating Through Refs](metamodel.md#navigating-through-refs).

The ref-based variant `resultGroupedByRef` (Java: `getResultGroupedByRef`) returns `Map<Ref<V>, List<T>>`
instead. Refs are compared by primary key, keeping map lookups constant-cost regardless of the size of the group
record. For eagerly fetched entity paths the keys are loaded refs: `getOrNull()` returns the record the query
already materialized, combining primary-key lookups with direct access to the data. The path may also reference
a `Ref` field, in which case the group is taken directly from the foreign key without fetching the referenced
record; such refs remain unloaded unless the query resolved the reference with
[`fetch(...)`](refs.md#resolving-a-ref-as-part-of-the-query), and `findAllByRef(map.keys)` fetches them in a single
query when needed:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Group visits by pet without fetching the pets
val visitsByPet: Map<Ref<Pet>, List<Visit>> = orm.entity(Visit::class)
    .select()
    .resultGroupedByRef(Visit_.pet)
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Group visits by pet without fetching the pets
Map<Ref<Pet>, List<Visit>> visitsByPet = orm.entity(Visit.class)
    .select()
    .getResultGroupedByRef(Visit_.pet);
```

</TabItem>
</Tabs>

---

## Streaming

A [projection with lists](one-to-many.md#what-a-list-does-not-do) cannot be streamed, because its lists are read once the parents are known. Read it with `windows(size)`, where each window is complete.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

For large result sets, use `select().resultFlow`, which returns a Kotlin `Flow<T>`. Rows are fetched lazily from the database as you collect, so memory usage stays constant regardless of result set size. Flow also handles resource cleanup automatically when collection completes or is cancelled.

While rows remain to be emitted, the flow is one open statement and its connection is consume-only: a query, a `Ref.fetch()` or a write from inside the collector is refused inside a transaction, on every database. A loop that needs the database iterates in windows with `select().windows(size)`, one closed statement per window; see [Batch Processing & Streaming](batch-streaming.md#streaming).

```kotlin
val users: Flow<User> = orm.entity(User::class).select().resultFlow

// Process each
users.collect { user -> process(user) }

// Transform and collect
val emails: List<String> = users.map { it.email }.toList()

// Count
val count: Int = users.count()
```

</TabItem>
<TabItem value="java" label="Java">

Java streams hold an open database cursor and JDBC resources. Unlike Kotlin's `Flow` (which handles cleanup automatically), Java `Stream` results must be explicitly closed. Always wrap them in a try-with-resources block to prevent connection leaks.

```java
try (Stream<User> users = orm.entity(User.class).select().getResultStream()) {
    List<String> emails = users.map(User::email).toList();
}
```

While rows remain unread, the stream is one statement and its connection is consume-only: a query, a `Ref.fetch()` or a write from inside the loop is refused inside a transaction, on every database. A loop that needs the database iterates in windows with `select().windows(size)`, one closed statement per window and nothing to close; see [Batch Processing & Streaming](batch-streaming.md#streaming).

</TabItem>
</Tabs>

---

## Joins

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

Storm automatically joins entities referenced by `@FK` fields. When you need to join entities that are not directly referenced in the result type (for example, filtering through a many-to-many join table), use explicit `innerJoin` or `leftJoin` calls. The `on` clause specifies which existing entity in the query the joined table relates to.

A join widens the query: from the join onward, every clause accepts paths from any entity in the query, so the joined table's fields go through the same `where`, `orderBy`, `groupBy` and `having` calls as the root's.

```kotlin
val roles = orm.entity(Role::class)
    .select()
    .innerJoin<UserRole>().on<Role>()
    .where(UserRole_.user eq user)
    .resultList
```

The widening trades the compile-time root check for query-time resolution: a path on an entity that is not part of the query fails when the query is built, with an error naming the entity and the root. Root-relative operations are affected by the wider type: `fetch(...)` comes before any join, and a grouped terminal such as `resultGroupedBy` needs the root back, as does `scroll(...)`: `narrow<Role>()` restores it, verified against the query's FROM table. The counterpart `widen()` widens without a join. The clauses then take paths that start at another type: short-form references to the entities already in the query's graph, and on a projection of an entity the [columns the projection leaves out](projections.md#columns-the-projection-leaves-out).

The infix `and`/`or` combinators follow the same discipline: a combination roots at its operands' least common root, and written directly in a `where(...)` call the builder's root drives the inference. On the widened query above, `.where((UserRole_.user eq user) and (Role_.name eq name))` composes predicates across the joined entities in one clause, while the same expression on a narrow, join-less builder is rejected at the call site.

</TabItem>
<TabItem value="java" label="Java">

Storm automatically joins entities referenced by `@FK` fields. For entities not directly referenced in the result type, such as join tables in many-to-many relationships, use explicit `innerJoin` or `leftJoin` calls. The `on` clause specifies which existing entity in the query the joined table relates to.

A join widens the query: from the join onward, every clause accepts paths from any entity in the query, so the joined table's fields go through the same `where`, `orderBy`, `groupBy` and `having` calls as the root's.

```java
List<Role> roles = orm.entity(Role.class)
    .select()
    .innerJoin(UserRole.class).on(Role.class)
    .where(UserRole_.user, EQUALS, user)
    .getResultList();
```

The widening trades the compile-time root check for query-time resolution: a path on an entity that is not part of the query fails when the query is built, with an error naming the entity and the root. Root-relative operations are affected by the wider type: `fetch(...)` comes before any join, and a grouped terminal such as `getResultGroupedBy` needs the root back: `narrow(Role.class)` restores it, verified against the query's FROM table. The counterpart `widen()` widens without a join. The clauses then take paths that start at another type: short-form references to the entities already in the query's graph, and on a projection of an entity the [columns the projection leaves out](projections.md#columns-the-projection-leaves-out).

### Joins (SQL Templates)

SQL Templates let you write JOIN clauses directly, which is useful when the join condition is not a simple foreign key match or when you need to join on computed expressions.

```java
List<Role> roles = orm.query(sql("""
        SELECT ${Role.class}
        FROM ${Role.class}
        INNER JOIN ${UserRole.class} ON ${UserRole_.role} = ${Role_.id}
        WHERE ${UserRole_.user} = ${user.id()}"""))
    .getResultList(Role.class);
```

</TabItem>
</Tabs>

### Join Conditions

`on` derives the join condition from the foreign key. A condition of your own goes in a block after the table it joins on, and the join adds it to the derived one. On a left join, it decides which related rows join, so an owner without a matching pet is still returned, where the same condition in `where` would drop the owner:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val owners = orm.entity(Owner::class)
    .select()
    .leftJoin<Pet>().on(Owner::class, Pet_.name eq "Leo")
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<Owner> owners = orm.entity(Owner.class)
    .select()
    .leftJoin(Pet.class).on(Owner.class, it -> it.where(Pet_.name, EQUALS, "Leo"))
    .getResultList();
```

</TabItem>
</Tabs>

```sql
SELECT ...
FROM owner o
LEFT JOIN pet p ON p.owner_id = o.id AND (p.name = ?)
```

The condition after the table is a filter on the joined rows. A term that equates a key states a relation, and a relation is stated as a whole, as a predicate in place of the table. With a `Transfer(pet: Pet, from: Owner, to: Owner)`, the transfers to an owner of the pet the query joined are `innerJoin<Transfer>().on((Transfer_.to.id eq Owner_.id) and (Transfer_.pet.id eq Pet_.id))`, not the table with the second key as its condition, and a filter on top goes in the same predicate, `and (Transfer_.date greaterEq since)`. In Java, `on(it -> it.where(Transfer_.to.id, EQUALS, Owner_.id).and(it.where(Transfer_.pet.id, EQUALS, Pet_.id)))`.

When a table holds more than one foreign key to the table it is joined on, `on` cannot tell which one the join follows and refuses the join, naming the keys. `on` then takes a predicate stating the relation instead of the table. With a `Transfer(pet: Pet, from: Owner, to: Owner)` that records a pet changing owners, the owners who received a pet:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val owners = orm.entity(Owner::class)
    .select()
    .innerJoin<Transfer>().on(Transfer_.to.id eq Owner_.id)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<Owner> owners = orm.entity(Owner.class)
    .select()
    .innerJoin(Transfer.class).on(it -> it.where(Transfer_.to.id, EQUALS, Owner_.id))
    .getResultList();
```

</TabItem>
</Tabs>

```sql
SELECT ...
FROM owner o
INNER JOIN transfer t ON t.to_id = o.id
```

The predicate states the relation as a whole, and the keys are read off it when the query is built. A term equating a key of the joined table with a key of another table is the key the join resolves by: a foreign key with the primary key it references, written through the key beyond the foreign key, which is the foreign key column itself, so `Transfer_.to.id eq Owner_.id` renders as `t.to_id = o.id`; or two foreign keys referencing one table, where neither table references the other: `innerJoin<Transfer>().on(Transfer_.pet eq Visit_.pet)` joins the transfers of the pet a visit was for. The same term names the key from the other side, `innerJoin<Owner>().on(Transfer_.to.id eq Owner_.id)` from a query on transfers. The remaining terms are the join's condition, as the condition after the table is, `on((Transfer_.to.id eq Owner_.id) and (Transfer_.date greater since))`, and a relation of two pairs of keys states both, `on((Invoice_.pet eq Visit_.pet) and (Invoice_.vet eq Visit_.vet))`. An inner or left join takes any predicate: one equating no keys is the `ON` clause it reads as. In Java the predicate is a `where` condition, `on(it -> it.where(Transfer_.to.id, EQUALS, Owner_.id))`, and the block DSL takes the predicate in place of the table: `innerJoin<Transfer>(Transfer_.to.id eq Owner_.id)`.

The condition of a join says which rows the join adds, so a path of the joined entity names those rows, also where the query's own table refers to that entity. A query of visits joins the pet of each visit, and `innerJoin<Pet>().on(Pet_.birthDate eq Visit_.visitDate)` adds the pets born on the day of the visit: it renders `INNER JOIN pet p ON p.birth_date = v.visit_date`, in which `Pet_.birthDate` is the joined pet and `Visit_.pet.birthDate` would be the pet of the visit. Outside the condition, `Pet_` names the pet of the visit. A column of a table beyond the joined one, such as `Pet_.owner.lastName`, would need a join of its own, and is refused. A path back to the query's own table needs none: a query of pets that joins the visits `on(Pet::class, Visit_.pet.name eq "Leo")` reads the name of its own pet.

A semi-join or anti-join takes a predicate equating a key of the joined table with a key of the table it is joined on, and follows one key, so a table that holds two keys to the query's table is filtered by both with a join per key. The owners no transfer names, as sender or as receiver, are the rows neither key refers to:

```kotlin
orm.selectFrom<Owner>()
    .antiJoin<Transfer>().on(Transfer_.from.id eq Owner_.id)
    .antiJoin<Transfer>().on(Transfer_.to.id eq Owner_.id)
```

Two semi-joins keep the rows both keys refer to, the owners who sent a pet and received one. The rows either key refers to are a correlated subquery, whose condition names the query's own table through `outer`, since `Owner_.id` inside the subquery names the transfer's own owners: `whereExists { subquery<Transfer>().where((Transfer_.from.id eq outer(Owner_.id)) or (Transfer_.to.id eq outer(Owner_.id))) }`. See [Correlated Subqueries](#correlated-subqueries).

### Filtering by Related Rows

A join to the many side of a relation returns a row per related row: joined to their pets to find the owners of a cat, an owner of two cats comes back twice, and returning each owner once takes `distinct`. `semiJoin` filters by the related table without joining its rows. The query keeps the rows that have a related row matching the conditions that name the table, and returns each of them once:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val owners = orm.entity(Owner::class)
    .select()
    .semiJoin<Pet>().on<Owner>()
    .where(Pet_.type.name eq "cat")
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<Owner> owners = orm.entity(Owner.class)
    .select()
    .semiJoin(Pet.class).on(Owner.class)
    .where(Pet_.type.name, EQUALS, "cat")
    .getResultList();
```

</TabItem>
</Tabs>

```sql
SELECT ...
FROM owner o
WHERE EXISTS (
  SELECT 1
  FROM pet p
  INNER JOIN pet_type pt ON p.type_id = pt.id
  WHERE p.owner_id = o.id AND pt.name = ?
)
```

`on` resolves the foreign key between the two tables as it does for the other joins. A to-one relation of the semi-joined table is a path, as it is from the root, and is joined inside the subquery. The conditions on the semi-joined table are answered by its related rows:

- Conditions joined by `and` hold for the same related row. `(Pet_.type.name eq "cat") and (Pet_.birthDate greater date)` finds the owners of a cat born after the date, not the owners of a cat and of some other pet born after it.
- A part of the condition that names only the query's own tables holds without a related row, so `(Owner_.lastName eq "Davis") or (Pet_.name eq "Leo")` also finds a Davis without pets.
- An `or` across two semi-joined tables holds where either side holds, each answered by a related row of its own table: with `semiJoin<Visit>().on<Pet>()` and `semiJoin<PetExtension>().on<Pet>()`, `(Visit_.description eq "neutered") or (PetExtension_.notes eq "Indoor cat")` finds the pets with either, as one `IN` over a `UNION` with a branch per table. Where the database runs an `IN` over a `UNION` once per outer row rather than once (`SqlDialect.flattensInOverUnion()`), the `or` renders as an `EXISTS` per table instead, each correlated through its foreign key. A term comparing columns of two semi-joined tables is refused, since no row of either answers it.
- `search` matches each word on its own, so its words may match different related rows, of one semi-joined table or of several; see [Searching Related Rows](search.md#searching-related-rows).

The condition may also be stated on the join, as `semiJoin<Pet>().on(Owner::class, Pet_.type.name eq "cat")` in Kotlin and `semiJoin(Pet.class).on(Owner.class, it -> it.where(Pet_.type.name, EQUALS, "cat"))` in Java, which finds the same owners. Both forms are supported, and which one to write is a matter of what reads best:

- With one semi-join, the condition in `where` reads well, as in the example above.
- With several semi-joins or anti-joins, a condition on its join sits with the relation it filters.
- A condition over the row and its related rows goes in `where`, since no single join states it: the `or` with `Owner_.lastName` above, or a `search` or `suggest` across `Owner_.lastName` and `Pet_.name`.
- Some conditions go on the join only, because a path in `where` cannot name the table: an [anti-join](#excluding-by-related-rows), two semi-joins or anti-joins on one table, and a table the query reaches itself.

The semi-joined table filters the query but adds no columns to it: ordering, grouping or selecting by its columns is refused when the query is built. Without a condition that names its table, a semi-join keeps the rows that have any related row: `semiJoin<Pet>().on<Owner>()` finds the owners with a pet, the complement of `antiJoin<Pet>().on<Owner>()`. A condition stated on the join keeps that symmetry, so a semi-join and an anti-join with the same condition on the join split the rows between them. It also states which related rows count at all: every condition that names the table, each word of a search included, is answered by a related row that matches it.

### Excluding by Related Rows

`antiJoin` keeps the rows without a matching related row. Its condition goes on the join, where the negation is visible; without one, the query keeps the rows without any related row:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Pets that never had a rabies shot.
val pets = orm.entity(Pet::class)
    .select()
    .antiJoin<Visit>().on(Pet::class, Visit_.description eq "rabies shot")
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Pets that never had a rabies shot.
List<Pet> pets = orm.entity(Pet.class)
    .select()
    .antiJoin(Visit.class).on(Pet.class, it -> it.where(Visit_.description, EQUALS, "rabies shot"))
    .getResultList();
```

</TabItem>
</Tabs>

```sql
SELECT ...
FROM pet p
WHERE NOT EXISTS (SELECT 1 FROM visit v WHERE v.pet_id = p.id AND v.description = ?)
```

`NOT EXISTS`, unlike `NOT IN`, keeps its meaning when a related row's foreign key is null. A condition in `where` that names the anti-joined table is refused when the query is built, pointing at the join's condition.

Two semi-joins or anti-joins on one table are two subqueries, each with its own condition on the join. `antiJoin<Visit>().on(Pet::class, Visit_.description eq "rabies shot")` followed by `semiJoin<Visit>().on<Pet>()` finds the pets that had a visit but never a rabies shot, and two semi-joins with different conditions find the rows with a related row matching each, where one semi-join with both conditions asks for a single related row matching both. A condition in `where` that names the table could not tell the joins apart and is refused; each condition goes on its join.

A path that names a table resolves without the semi-joins and anti-joins first. A table the query reaches itself, as its own table, a table it joins or a table its own foreign keys join, names the query's rows wherever a path is written: in `where`, `orderBy`, `groupBy`, the select and the `on` of a later join. A path names a semi-joined table only where the query reaches the table no other way, and then names the one semi-join on it. A semi-join or anti-join therefore never changes what a path to a table of the query means, and a table may be joined and filtered by. The owners with their pets, leaving out the owners who keep a snake:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val owners = orm.entity(Owner::class)
    .select()
    .innerJoin<Pet>().on<Owner>()
    .antiJoin<Pet>().on(Owner::class, Pet_.type.name eq "snake")
    .orderBy(Pet_.name)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<Owner> owners = orm.entity(Owner.class)
    .select()
    .innerJoin(Pet.class).on(Owner.class)
    .antiJoin(Pet.class).on(Owner.class, it -> it.where(Pet_.type.name, EQUALS, "snake"))
    .orderBy(Pet_.name)
    .getResultList();
```

</TabItem>
</Tabs>

```sql
SELECT ...
FROM owner o
INNER JOIN pet p ON p.owner_id = o.id
WHERE NOT EXISTS (
    SELECT 1 FROM pet p1 INNER JOIN pet_type pt ON p1.type_id = pt.id
    WHERE p1.owner_id = o.id AND pt.name = ?)
ORDER BY p.name
```

The condition on the anti-join names the pets its subquery looks for, and `orderBy(Pet_.name)` the joined pets. A semi-join or anti-join on a table the query reaches itself states its condition on the join, since a path elsewhere names the query's rows; without a condition, such a semi-join keeps the rows with any related row. The same holds for a table the query's own foreign keys join: on a query of pets, `semiJoin<Owner>().on(Pet::class, Owner_.lastName eq "Davis")` filters by its own condition, and `where(Owner_.firstName eq "Betty")` beside it names the owner the pet's foreign key joins. Inside the condition, [`outer`](#correlated-subqueries) names the joined row: `antiJoin<Pet>().on(Owner::class, Pet_.id neq outer(Pet_.id))` keeps the pets whose owner has no other pet.

### Correlated Subqueries

`whereExists` and `whereNotExists` take a subquery for a condition a foreign key does not express. The subquery is correlated in its condition: `outer` names a column of the enclosing query, and a comparison relates a column of the subquery to it. The owners with a pet that had at least a given number of visits:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val owners = orm.entity(Owner::class)
    .select()
    .whereExists {
        subquery<Visit>()
            .where(Visit_.pet.owner.id eq outer(Owner_.id))
            .groupBy(Visit_.pet)
            .having { "COUNT(*) >= $minimum" }
    }
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<Owner> owners = orm.entity(Owner.class)
    .select()
    .whereExists(orm.subquery(Visit.class)
        .where(it -> it.where(Visit_.pet.owner.id, EQUALS, outer(Owner_.id)))
        .groupBy(Visit_.pet)
        .having(sql("COUNT(*) >= ${minimum}")))
    .getResultList();
```

</TabItem>
</Tabs>

```sql
SELECT ...
FROM owner o
WHERE EXISTS (
    SELECT 1 FROM visit v INNER JOIN pet p ON v.pet_id = p.id
    WHERE p.owner_id = o.id
    GROUP BY v.pet_id
    HAVING COUNT(*) >= ?)
```

A path without `outer` names the subquery's own tables, the tables it joins included: `Visit_.pet.owner.id eq Owner_.id` compares the owner of the visit's pet with itself and correlates nothing. `outer` names the nearest enclosing query that holds the table, also where the subquery reads the same table as the enclosing query, `Pet_.owner.id eq outer(Pet_.owner.id)` for the other pets of a pet's owner. In Java, `outer` is `Metamodel.outer`. It is the other side of a comparison only, with or without a [`SqlFunction`](#sql-functions) applied to it, in either order: `upper.apply(outer(Owner_.firstName))` or `outer(upper.apply(Owner_.firstName))`. Everything else that takes a path of the query refuses it when the query is built: a comparison with a value, `orderBy`, `groupBy`, `search`, `fetch`, `set`, a scroll. In a template, `outer(Owner_.id)` renders the outer column; see [ResolveScope](sql-templates.md#resolvescope).

### Filtering Through Two Relations

`on` also names a semi-joined table, to filter through two to-many relations. The owners with a pet that had a visit this year:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val owners = orm.entity(Owner::class)
    .select()
    .semiJoin<Pet>().on<Owner>()
    .semiJoin<Visit>().on<Pet>()
    .where(Visit_.visitDate greaterEq LocalDate.of(2026, 1, 1))
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<Owner> owners = orm.entity(Owner.class)
    .select()
    .semiJoin(Pet.class).on(Owner.class)
    .semiJoin(Visit.class).on(Pet.class)
    .where(Visit_.visitDate, GREATER_THAN_OR_EQUAL, LocalDate.of(2026, 1, 1))
    .getResultList();
```

</TabItem>
</Tabs>

```sql
SELECT ...
FROM owner o
WHERE EXISTS (
    SELECT 1 FROM pet p
    WHERE p.owner_id = o.id
      AND EXISTS (SELECT 1 FROM visit v WHERE v.pet_id = p.id AND v.visit_date >= ?))
```

The visit's subquery nests in the pet's, and the rules of a semi-join hold at each level: a condition naming `Visit` goes into the visit's subquery, and conditions joined by `and` on `Pet` and `Visit` hold for the same pet. Each owner still comes back once. An anti-join on a semi-joined table nests as a `NOT EXISTS`: `semiJoin<Pet>().on<Owner>()` followed by `antiJoin<Visit>().on<Pet>()` finds the owners with a pet that never had a visit. A semi-join on an anti-joined table decides which related rows exclude a row, so like the anti-join it takes its condition on the join.

`on` also names a table that a semi-joined table references through a foreign key, such as the table a link row points at. With a link table `PetSitting(sitter: Owner, pet: Pet)`, `semiJoin<PetSitting>().on<Owner>()` followed by `semiJoin<Visit>().on<Pet>()` finds the owners who sat a pet that had a visit. The visit relates to the link row through the link's foreign key, without reading the pet table:

```sql
WHERE EXISTS (
    SELECT 1 FROM pet_sitting ps
    WHERE ps.sitter_id = o.id
      AND EXISTS (SELECT 1 FROM visit v WHERE v.pet_id = ps.pet_id))
```

The second semi-join is for a to-many relation beyond the link, the pet's visits. A condition on the row the link points at, the pet itself, takes no second semi-join. It is a path through the link's foreign key, as a to-one relation is from the root: `semiJoin<PetSitting>().on<Owner>()` with `where(PetSitting_.pet.name eq "Leo")` finds the owners who sat a pet named Leo, and the pet is joined inside the link's subquery:

```sql
WHERE EXISTS (
    SELECT 1 FROM pet_sitting ps
    INNER JOIN pet p ON ps.pet_id = p.id
    WHERE ps.sitter_id = o.id AND p.name = ?)
```

A table the query reaches itself, as its own table, a joined table or a table its foreign keys join, stays the query's.

`on` also names a table that neither references nor is referenced by the semi-joined table, when both hold a foreign key to the same table. With `PetNickname(pet: Pet, nickname: String)` and `Vaccination(pet: Pet, vaccine: String)`, the pets found by their own name, or by a nickname when the pet is vaccinated:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val pets = orm.entity(Pet::class)
    .select()
    .semiJoin<PetNickname>().on<Pet>()
    .semiJoin<Vaccination>().on<PetNickname>()
    .where((Pet_.name like "$input%") or (PetNickname_.nickname like "$input%"))
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<Pet> pets = orm.entity(Pet.class)
    .select()
    .semiJoin(PetNickname.class).on(Pet.class)
    .semiJoin(Vaccination.class).on(PetNickname.class)
    .where(it -> it.where(Pet_.name, LIKE, input + "%").or(it.where(PetNickname_.nickname, LIKE, input + "%")))
    .getResultList();
```

</TabItem>
</Tabs>

```sql
SELECT ...
FROM pet p
WHERE p.id IN (
    SELECT p.id FROM pet p WHERE p.name LIKE ?
    UNION
    SELECT n.pet_id FROM pet_nickname n
    WHERE n.nickname LIKE ?
      AND EXISTS (SELECT 1 FROM vaccination v WHERE v.pet_id = n.pet_id))
```

The vaccination relates to the nickname through the pet both reference, `v.pet_id = n.pet_id`, without reading the pet table, and its subquery sits inside the nickname's: a pet found by its own name needs no vaccination. `semiJoin<Vaccination>().on<Pet>()` would relate the vaccination to the query's pet instead and require one on every branch. When the two tables reference the same table through more than one pair of foreign keys, the key to relate them on is ambiguous and the join is refused; `on` then takes the predicate equating the pair, `semiJoin<Vaccination>().on(Vaccination_.pet eq PetNickname_.pet)`, as it takes a key equated with the key it references where a table holds more than one key to the table it is joined on, `semiJoin<Transfer>().on(Transfer_.to.id eq Owner_.id)`. A semi-join of the query's own table equates a key of the table with itself, the joined row's with the query row's, where the table form is ambiguous: `semiJoin<Transfer>().on(Transfer_.to eq Transfer_.to)` finds the transfers to the same owner as the query's transfer. See [Join Conditions](#join-conditions).

The same rule relates a semi-joined table to the query's own table. With `Tenant(owner: Owner)` and `Pet(owner: Owner)`, `semiJoin<Pet>().on<Tenant>()` finds the tenants whose owner has a matching pet, `p.owner_id = t.owner_id`, and an `or` across `Tenant_.name` and `Pet_.name` branches as a `UNION` like any other: the pets found by name give owner keys, through which the tenants are read.

### Filtering by Other Rows of the Same Table

A semi-join on the query's own table finds the rows that reference the same row of another table as the query's row, and `on` names that table. The visits since a date of the pets that had a rabies shot:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val visits = orm.entity(Visit::class)
    .select()
    .semiJoin<Visit>().on(Pet::class, Visit_.description eq "rabies shot")
    .where(Visit_.visitDate greaterEq LocalDate.of(2026, 1, 1))
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<Visit> visits = orm.entity(Visit.class)
    .select()
    .semiJoin(Visit.class).on(Pet.class, it -> it.where(Visit_.description, EQUALS, "rabies shot"))
    .where(Visit_.visitDate, GREATER_THAN_OR_EQUAL, LocalDate.of(2026, 1, 1))
    .getResultList();
```

</TabItem>
</Tabs>

```sql
SELECT ...
FROM visit v
WHERE v.visit_date >= ?
  AND EXISTS (SELECT 1 FROM visit v1 WHERE v1.pet_id = v.pet_id AND v1.description = ?)
```

The condition on the join names the other visit, and a condition in `where` names the query's own. The two relate through the foreign key both hold to the table `on` names, so `on` takes a table the query's table references; `on<Visit>` is refused, as is a table that references the query's table instead. `antiJoin` finds the rows whose referenced row has no other such row: the visits of the pets that never had a rabies shot. The query orders, groups and selects by its own table as before.

Semi-joins and anti-joins filter a [`delete()`](#deleting-rows-by-condition) and an [`update()`](#updating-rows-by-condition) as well, nested ones included.

---

## Deleting Rows by Condition

`delete()` builds a DELETE that removes the rows its conditions select, in one statement and without reading the rows. Its conditions, joins, semi-joins and anti-joins are the ones a select takes. `remove(entity)` removes entities you read; the builder removes rows by what they hold.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Block DSL, like select { }.
visits.delete {
    where(Visit_.visitDate less cutoff)
}.executeUpdate()

// Chained.
visits.delete()
    .where(Visit_.visitDate less cutoff)
    .executeUpdate()

// Through a related table: the owners without pets.
owners.delete()
    .antiJoin<Pet>().on<Owner>()
    .executeUpdate()
```

</TabItem>
<TabItem value="java" label="Java">

```java
visits.delete()
    .where(Visit_.visitDate, LESS_THAN, cutoff)
    .executeUpdate();

// Through a related table: the owners without pets.
owners.delete()
    .antiJoin(Pet.class).on(Owner.class)
    .executeUpdate();
```

</TabItem>
</Tabs>

`executeUpdate()` returns the number of rows deleted. `orm.deleteFrom(Visit::class)` (Java: `orm.deleteFrom(Visit.class)`) and, in Kotlin, `orm.delete<Visit>()` create the same builder. `removeBy`, `removeAllBy` and `removeAll(predicate)` are shorthands for it.

How it behaves:

- **A condition is required.** A DELETE without a WHERE clause, semi-join or anti-join is refused unless `unsafe()` is called; see [Why does my DELETE without a WHERE clause throw an exception?](faq.md#why-does-my-delete-without-a-where-clause-throw-an-exception).
- **Entity callbacks do not fire.** The statement carries no entity to pass to `beforeRemove` or `afterRemove`; see [Remove Callbacks](entity-lifecycle.md#remove-callbacks).
- **The transaction forgets the entities of the type.** Once the statement runs, the entities of the deleted type observed in the current transaction are evicted from its [entity cache](entity-cache.md#after-mutations), so a later read does not return a row the statement removed.
- **DISTINCT, LIMIT, OFFSET and locking are refused**, as is reading results, scrolling, or using the builder as a subquery.
- **A Joined Table entity is refused**, its sealed type and each subtype: its rows span the base table and an extension table, and a DELETE removes the rows of one. `remove` and `removeById` delete from every table; see [Joined Table Inheritance](polymorphism.md#joined-table-inheritance).

A condition on the table's own columns is tested on the row the statement writes: `DELETE FROM visit v WHERE v.visit_date < ?`. A condition through a path, an explicit join, a semi-join or an anti-join reaches the rows through other tables. A condition written as text goes with them in such a statement, as its text can name a column of another table. On MySQL, MariaDB and SQL Server the statement joins those tables itself, as MySQL refuses a subquery that reads the table being changed; on PostgreSQL, Oracle, H2 and SQLite it matches the rows by primary key in a subquery. The builder reads the same on every database.

---

## Updating Rows by Condition

`update()` builds an UPDATE that sets columns on the rows its conditions select, in one statement and without reading the rows. It is the counterpart of [`delete()`](#deleting-rows-by-condition): the conditions, joins, semi-joins and anti-joins are the ones a select takes, and `set` names the columns to write through the metamodel, so the table's own entity serves the write and no second type is needed for it.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Block DSL, like select { } and delete { }.
pets.update {
    set(Pet_.owner, newOwner)
    where(Pet_.owner eq previousOwner)
}.executeUpdate()

// Chained.
visits.update()
    .set(Visit_.description, "Rescheduled")
    .where(Visit_.visitDate eq closedDay)
    .executeUpdate()

// A value computed from the row.
owners.update {
    set(Owner_.lastName) { "UPPER(${Owner_.lastName})" }
    where(Owner_.address.city eq city)
}.executeUpdate()
```

</TabItem>
<TabItem value="java" label="Java">

```java
pets.update()
    .set(Pet_.owner, newOwner)
    .where(Pet_.owner, EQUALS, previousOwner)
    .executeUpdate();

visits.update()
    .set(Visit_.description, "Rescheduled")
    .where(Visit_.visitDate, EQUALS, closedDay)
    .executeUpdate();

// A value computed from the row.
owners.update()
    .set(Owner_.lastName, sql("UPPER(${Owner_.lastName})"))
    .where(Owner_.address.city, EQUALS, city)
    .executeUpdate();
```

</TabItem>
</Tabs>

`executeUpdate()` returns the number of rows updated. `orm.updateFrom(Owner::class)` (Java: `orm.updateFrom(Owner.class)`) and, in Kotlin, `orm.update<Owner>()` create the same builder.

What `set` takes:

- **A value** typed by the field. A nullable field takes `null` (Java: `setNull(field)`); a field that is not nullable refuses it.
- **A foreign key** takes the referenced entity or a `Ref` to it, and writes its key.
- **An inline record** takes a record of its type and writes each of its columns; a field inside it, such as `Owner_.address.city`, writes its own.
- **An expression**, a template computing the value of a single column from the row. A change computed from the column's current value, such as a stock level, a balance or a counter, belongs here: one statement that reads nothing first cannot lose a concurrent writer's change, where a read, a change in code and `update(entity)` can. See [Choosing the Remedy for a Lost Update](entities.md#lost-updates).

`set` refuses, with a message naming the field: the primary key, each part of a compound key and a foreign key on such a part, a field declared `@Persist(updatable = false)`, the `@Version` field, a path into a related table such as `Owner_.address.city.name`, and a field set twice. An UPDATE without any `set` is refused when it runs.

How it behaves:

- **A condition is required.** As for `delete()`, an UPDATE without a WHERE clause, semi-join or anti-join is refused unless `unsafe()` is called.
- **The version moves.** On an entity with a `@Version` field the statement increments it, or sets it to the current timestamp for a timestamp version, as `update(entity)` does. An entity read before the statement then fails its optimistic lock check when it is updated afterwards, rather than writing its stale values over the new ones.
- **Entity callbacks do not fire.** The statement carries no entity to pass to `beforeUpdate` or `afterUpdate`, as `delete()` carries none for the remove callbacks; see [Entity Lifecycle](entity-lifecycle.md). Bookkeeping a callback does on update, such as an updated-at timestamp, is set in the builder.
- **The transaction forgets the entities of the type.** Once the statement runs, the entities of the updated type observed in the current transaction are evicted from its [entity cache](entity-cache.md#after-mutations), so a later read returns the new values. An entity read before the statement still holds its old values: re-read the entities the statement touched before writing them back. An `update(entity)` of a copy read before the statement writes its full row, since [dirty checking](dirty-checking.md) has no observed state to compare against, and so puts its stale values back over the columns the statement set; a versioned entity fails its optimistic lock check instead.
- **DISTINCT, LIMIT, OFFSET and locking are refused**, as is reading results, scrolling, or using the builder as a subquery.
- **A Joined Table entity is refused**, its sealed type and each subtype, as for `delete()`: an UPDATE writes the columns of one table. `update(entity)` writes each table of the hierarchy.

Rows reached through other tables take the same form as for [`delete()`](#deleting-rows-by-condition): the statement joins the tables itself on MySQL, MariaDB and SQL Server, and matches the rows by primary key in a subquery elsewhere.

### Claiming a Row

An UPDATE whose condition names the value it changes writes a row once, also when several transactions run it at the same time. The first transaction locks the row. The others wait for it, find that the row no longer meets the condition, and update nothing. The number of rows tells which transaction got the row:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val claimed = orders.update()
    .set(Order_.status, "processing")
    .where((Order_.id eq orderId) and (Order_.status eq "new"))
    .executeUpdate() == 1
```

</TabItem>
<TabItem value="java" label="Java">

```java
boolean claimed = orders.update()
    .set(Order_.status, "processing")
    .where(Order_.id, EQUALS, orderId)
    .where(Order_.status, EQUALS, "new")
    .executeUpdate() == 1;
```

</TabItem>
</Tabs>

At `REPEATABLE_READ` or higher, some databases refuse the waiting transaction with a serialization failure instead; see [Deadlocks and Serialization Failures](error-handling.md#deadlocks-and-serialization-failures).

State the column that decides who gets the row in a condition of its own, or join it with `and`, and name it through the metamodel. Where `or` combines it with a column of another table, the databases that match the rows in a subquery test it on the rows as they were when the statement started. The same holds for a column that a SQL template names by hand in a statement that also reaches another table, since the name may be a column of that table.

---

## Result Classes

Query result classes can be:
- **Plain records** -- Storm maps columns to fields (you write all SQL)
- **`Data` implementations** -- enable SQL template helpers like `${Class::class}`
- **`Projection`** -- a read-only type with a repository, such as a [projection of an entity](projections.md#projection-of-an-entity) with fewer columns or with lists of children
- **`Entity`** -- a type with a repository that also writes

Choose the simplest option that meets your needs. [Which Type to Use](projections.md#which-type-to-use) lists the cases, and [SQL Templates](sql-templates.md) covers plain records and `Data`.

---

## Compound Fields in Queries

When an inline record (embedded component) is used in a query clause, Storm automatically expands it into its constituent columns. This applies to WHERE, ORDER BY, and GROUP BY clauses. A foreign key expands the same way in WHERE and ORDER BY, into its foreign key column(s) on the referencing table; in GROUP BY it states an identity, described under [Grouping by an entity](#grouping-by-an-entity).

### WHERE Clauses

Inline records expand differently depending on the operator:

**Equality** (`eq` / `neq`, Java `EQUALS` / `NOT_EQUALS`) generates per-column AND conditions:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val owner = orm.entity(Owner::class)
    .select()
    .where(Owner_.address eq address)
    .singleResult
```

</TabItem>
<TabItem value="java" label="Java">

```java
Owner owner = orm.entity(Owner.class)
    .select()
    .where(Owner_.address, EQUALS, address)
    .getSingleResult();
```

</TabItem>
</Tabs>

```sql
WHERE o.address = ? AND o.city_id = ?
```

For inequality (`neq`, Java `NOT_EQUALS`), the condition is wrapped in NOT:

```sql
WHERE NOT (o.address = ? AND o.city_id = ?)
```

**Comparison operators** (`greater`, `greaterEq`, `less`, `lessEq`; Java `GREATER_THAN`, `GREATER_THAN_OR_EQUAL`, `LESS_THAN`, `LESS_THAN_OR_EQUAL`) generate lexicographic comparisons using nested OR/AND. This preserves the natural multi-column ordering:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val owners = orm.entity(Owner::class)
    .select()
    .where(Owner_.address greater address)
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<Owner> owners = orm.entity(Owner.class)
    .select()
    .where(Owner_.address, GREATER_THAN, address)
    .getResultList();
```

</TabItem>
</Tabs>

```sql
WHERE (o.address > ? OR (o.address = ? AND o.city_id > ?))
```

For the inclusive variants (`greaterEq` / `lessEq`, Java `GREATER_THAN_OR_EQUAL` / `LESS_THAN_OR_EQUAL`), only the last column uses the inclusive operator:

```sql
WHERE (o.address > ? OR (o.address = ? AND o.city_id >= ?))
```

PostgreSQL, Oracle and H2 compare the columns as a tuple instead:

```sql
WHERE (o.address, o.city_id) > (?, ?)
```

**Unsupported operators.** `like`, `notLike`, `inList`, and `notInList` (Java `LIKE`, `NOT_LIKE`, `IN`, `NOT_IN`) do not have a meaningful multi-column interpretation and throw a `PersistenceException` when used with inline records. The operators that take text, `contains`, `startsWith`, `endsWith` and the ones that ignore case, their negations included, compare a single column and are refused the same way, with a message naming the path. To filter on a sub-field, reference it directly:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val owners = orm.entity(Owner::class)
    .select()
    .where(Owner_.address.address like "%Main%")
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<Owner> owners = orm.entity(Owner.class)
    .select()
    .where(Owner_.address.address, LIKE, "%Main%")
    .getResultList();
```

</TabItem>
</Tabs>

### ORDER BY

Passing an inline record to `orderBy` or `orderByDescending` expands it into its leaf columns. For example, if `Owner_.address` is an inline record with `address` and `city` fields:

```kotlin
val owners = orm.entity(Owner::class)
    .select()
    .orderBy(Owner_.address)
    .resultList
```

```sql
ORDER BY o.address, o.city_id
```

Using `orderByDescending` applies DESC to each expanded column:

```sql
ORDER BY o.address DESC, o.city_id DESC
```

### GROUP BY

Inline records expand in GROUP BY the same way, and a foreign key groups by its foreign key column(s) on the referencing table: `groupBy(Order_.city)` produces `GROUP BY o.city_id`, without joining the referenced table. When the query selects the city, it groups by the key of the city. A query that groups by one path has one row for each of its values, so that path can be the key of a scroll. Wrap the metamodel with `.key()` to say so:

```kotlin
data class CityOrderCount(val city: Ref<City>, val count: Long)

val orders = orm.entity(Order::class)
val window = orders.select(CityOrderCount::class) { "${Order_.city}, COUNT(*)" }
    .groupBy(Order_.city)
    .scroll(Scrollable.of(Order_.city.key(), 20))
```

See [Scrolling a Grouped Query](pagination-and-scrolling.md#scrolling-a-grouped-query) for details, and for a query that groups by more than one path.

---

## Locking Rows {#row-locks}

Lock the rows that a query reads when the transaction decides something from them and nobody may change them in between. The lock is held until the transaction ends, so use it inside a [transaction](transactions.md).

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
transaction {
    val user = orm.entity(User::class)
        .select()
        .where(User_.id eq userId)
        .forUpdate()
        .singleResult
    // Nobody else can change or lock this user until the transaction ends.
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Within a transaction.
User user = orm.entity(User.class)
    .select()
    .where(User_.id, EQUALS, userId)
    .forUpdate()
    .getSingleResult();
// Nobody else can change or lock this user until the transaction ends.
```

</TabItem>
</Tabs>

- **`forUpdate()`** locks the rows for writing. Use it when you are going to change them.
- **`forShare()`** locks the rows for reading. Others can read and share-lock them as well, but nobody can change them.
- **`forLock`** takes the lock as the database writes it, such as `FOR UPDATE SKIP LOCKED`. Use it for what the other two cannot say.

Not every database has both locks. A query never runs without the lock it asks for: where the database has no such lock, `forShare()` or `forUpdate()` raises a `PersistenceException`.

| Database | `forUpdate()` | `forShare()` |
|----------|---------------|--------------|
| PostgreSQL, MySQL | `FOR UPDATE` | `FOR SHARE` |
| MariaDB | `FOR UPDATE` | `LOCK IN SHARE MODE` |
| SQL Server | `WITH (UPDLOCK)` | `WITH (HOLDLOCK)` |
| Oracle, H2 | `FOR UPDATE` | Not supported |
| SQLite | Not supported | Not supported |

To detect a change instead of preventing it, use [`@Version`](entities.md#versioning-optimistic-locking).

---

## Optimizer Hints

Add `.hint(...)` to pass an optimizer hint to the database, for the rare query that needs one to keep its plan, for example across an upgrade that changes how the optimizer treats a derived table. The hint is the database's own text and Storm passes it through as is; the dialect decides where it goes.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val users = orm.entity(User::class)
    .select()
    .where(User_.email contains searchText)
    .hint("MAX_EXECUTION_TIME(1000)")
    .resultList
```

</TabItem>
<TabItem value="java" label="Java">

```java
List<User> users = orm.entity(User.class)
    .select()
    .where(User_.email, CONTAINS, searchText)
    .hint("MAX_EXECUTION_TIME(1000)")
    .getResultList();
```

</TabItem>
</Tabs>

| Database | Where the hint goes |
|----------|---------------------|
| MySQL, MariaDB 12+, Oracle | A `/*+ ... */` comment right after `SELECT`, `UPDATE` or `DELETE` |
| SQL Server | An `OPTION (...)` clause at the end of the statement |
| PostgreSQL, H2, SQLite | Left out: these databases have no hint syntax |

Several calls add several hints to the same comment or clause. A hint never changes what a query returns, so a database without hint syntax runs the query without it, and code tested on H2 runs unchanged in production. SQL Server takes its query hints once per statement, so there a hint belongs on the outer query rather than a subquery. A hint containing `*/` or `;` is refused, since it would end the comment that carries it or the statement.

---

## Common Patterns

### Checking Existence

Use `existsBy`, `exists(...)` on a repository, or `exists()` on the query builder to check whether a matching row exists. The statement stops at the first matching row: it selects a constant, limited to one row, so the database reads no row beyond the first and may answer from an index alone. A count would visit every matching row. A query whose shape decides whether a row comes back (`GROUP BY`, `HAVING`, a limit or an offset, or SQL of your own in the select clause, such as an aggregate) is tested as a derived table.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val taken: Boolean = orm.existsBy(User_.email, email)

val vaccinated: Boolean = orm.entity(Pet::class)
    .select()
    .where(Pet_.owner eq owner)
    .semiJoin<Visit>().on(Pet::class, Visit_.description eq "rabies shot")
    .exists()
```

</TabItem>
<TabItem value="java" label="Java">

```java
boolean taken = orm.entity(User.class).existsBy(User_.email, email);

boolean vaccinated = orm.entity(Pet.class)
    .select()
    .where(Pet_.owner, EQUALS, owner)
    .semiJoin(Visit.class).on(Pet.class, it -> it.where(Visit_.description, EQUALS, "rabies shot"))
    .exists();
```

</TabItem>
</Tabs>

Use `exists()` rather than comparing `resultCount` with zero.

### Count with Filter

Combine `where` with `resultCount` (Kotlin) or `getResultCount()` (Java) to count rows matching a condition without loading the entities themselves. Storm translates this to a `SELECT COUNT(*)` query.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val count: Long = orm.entity(User::class)
    .select()
    .where(User_.city eq city)
    .resultCount
```

</TabItem>
<TabItem value="java" label="Java">

```java
long count = orm.entity(User.class)
    .select()
    .where(User_.city, EQUALS, city)
    .getResultCount();
```

</TabItem>
</Tabs>

### Finding a Single Result

When you expect at most one matching row, use `find` (Kotlin, returns `null` if not found) or `getOptionalResult` (Java, returns `Optional`). These methods throw if more than one row matches.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val user: User? = orm.find(User_.email eq email)
```

</TabItem>
<TabItem value="java" label="Java">

```java
Optional<User> user = orm.entity(User.class)
    .select()
    .where(User_.email, EQUALS, email)
    .getOptionalResult();
```

</TabItem>
</Tabs>

---

## Tips

1. **Use the metamodel** -- `User_.email` catches typos at compile time; see [Metamodel](metamodel.md)
2. **Kotlin: choose your style** -- quick queries (`orm.find`, `orm.findAll`) for simple cases, query builder for complex operations
3. **Java: DSL or Templates** -- DSL for type-safe conditions, SQL Templates for complex SQL like CTEs, window functions, or database-specific features
4. **Entity graphs load in one query** -- related entities marked with `@FK` are JOINed automatically, so the declared graph costs one statement and nothing loads behind your back
5. **Close Java streams** -- always use try-with-resources with `Stream` results
6. **Combine conditions freely** -- use `and` / `or` in Kotlin, `it.where().and()` / `.or()` in Java to build complex predicates
7. **Always use the returned builder** -- `QueryBuilder` is immutable; methods like `where()`, `orderBy()`, and `limit()` return a new instance. Ignoring the return value silently loses the change. Chain calls or reassign the variable.
