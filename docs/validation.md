import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

# Schema Validation

This page covers checking entity definitions against the database. To check the values an application writes, see [Validating Data](data-validation.md).

Storm validates your entity and projection definitions at two levels: structural validation ensures your records follow the ORM's rules (valid primary key types, correct use of annotations, no circular dependencies), while schema validation compares your definitions against the actual database to catch mismatches before they surface as runtime errors.

Both levels are configurable. Structural validation runs when the application creates its `ORMTemplate`. Schema validation runs at startup with the Spring Boot starters and the Ktor plugin, and elsewhere you [call it yourself](#programmatic-api). The [metamodel processor](metamodel.md#installation) comes before both: it reports a projection that does not fit its entity as a compile error.

---

## Record Validation

When Storm first encounters an entity or projection type, it inspects the record structure and validates that the definition is well-formed. This catches common modeling mistakes early, at startup rather than at query time.

Storm finds the types to check at startup in the type index the metamodel processor writes at compile time. Without the processor there is no index, and Storm checks each type where it is first used. A `private` type, or one nested in a private type, is local to the class that declares it: Storm maps it as usual, in a native image too, and checks it where that class first uses it rather than at startup. That makes `private` the natural choice for a result type that only one class needs, such as the row of a query a service runs: declared next to the query, it stays out of the application-wide model, without a metamodel of its own.

### What Gets Checked

**Primary key rules:**

- The `@PK` type must be one of: `boolean`, `int`, `long`, `short`, `String`, `UUID`, `BigInteger`, `LocalDate`, `LocalDateTime`, `Instant`, `Enum`, or `Ref`. Floating-point types (`float`, `double`, `BigDecimal`) are rejected because they cannot reliably serve as identity values. `OffsetDateTime` and `ZonedDateTime` are rejected because the database does not store the offset, so a key would not equal itself after a read. The legacy `java.util.Date` family is rejected because it is mutable.
- Compound keys (inline records annotated with `@PK`) follow the same type restrictions for each component.
- A temporal key must hold a value at the precision the column stores. `LocalDateTime.now()` carries nanoseconds that a microsecond column drops, after which an update or delete by that entity misses its row. Truncate before constructing the entity: `Instant.now().truncatedTo(ChronoUnit.MICROS)`.

**Foreign key rules:**

- Fields annotated with `@FK` must be a `Data` type (entity, projection, or data class with a `@PK`) or a `Ref` wrapping such a type. Scalars like `String` or `Integer` cannot be foreign keys.
- The type that a foreign key refers to declares a `@PK`.
- A foreign key cannot be `@Inline`.
- A primary key of an entity that is also a foreign key is not generated: declare it with `@PK(generation = NONE) @FK`.

**Inline component rules:**

- Fields annotated with `@Inline` must be record types. Scalars cannot be inlined.
- Inline records must not declare their own `@PK`, since they are embedded within a parent entity.

**[Projections of an entity](projections.md#projection-of-an-entity):**

- Every component of a type with `@ProjectionOf` reads a component of its source, by its own name or by the path that `@Projected` names, with the type it has there. A `List` of projections or entities is the exception: it holds the rows that refer to the projection.
- A foreign key refers to the type the source refers to, or to a projection of it, and is nullable where the one of the source is. A component is also nullable where a foreign key on its path is.
- A list is connected to the projection that holds it: by a foreign key of its elements, by one coupling table between the two, or by the type `@Projected(through = ...)` names. Where there is more than one foreign key to the projection, the path of `@Projected` names the one to follow.
- Only a projection with `@ProjectionOf` holds rows of another table, and only in a `List`. An entity with such a component is refused.
- A projection with a list maps its primary key, joins at most one list, and does not reach itself again through its lists. Its elements are records or data classes, and not the types of a sealed hierarchy.
- A projection with a list is read by itself or as the element of a list. A foreign key refers to it as a `Ref` and does not hold the record itself. It is not a part of another class.

The metamodel processor reports a violation of these rules as a compile error wherever the declarations alone show it.

**Version fields:**

- At most one field per entity can be annotated with `@Version`. Multiple version fields are rejected.

**Structural integrity:**

- Records must be immutable. Mutable fields (Kotlin `var`) are rejected.
- An entity that holds another entity or a projection marks it as `@FK`, and so does a projection that holds another projection. A projection with `@ProjectionOf` takes this from its source.
- The record graph is checked for cycles. If entity A has a foreign key to entity B, and B has one to A, one of them must be a `Ref`. Inline records that hold each other are refused.

**Types of components:**

- Binary data is a `ByteBuffer`. A `ByteArray` or `byte[]` is refused, unless the component has a converter.
- A Kotlin value class is refused. Declare the type that it wraps.
- A primary key, or a component of a compound key, has no converter. For a `UUID` that is stored as text or as bytes, use [`@DbUuid`](entities.md#uuids).
- `@DbUuid` belongs on a `UUID` that is not a foreign key and has no converter. A foreign key takes the form of the key it refers to.

### Configuration

Record validation runs by default and causes startup to fail on the first error. The `record-mode` property controls this behavior:

| Value | Behavior |
|-------|----------|
| `fail` | Validation errors cause startup to fail (default). |
| `warn` | Errors are logged as warnings; startup continues. |
| `none` | Record validation is skipped entirely. |

This can be set as a system property, via `StormConfig`, or in Spring Boot's `application.yml`:

```yaml
storm:
  validation:
    record-mode: fail   # or "warn" or "none" (default: fail)
```

---

## Schema Validation {#schema-validation}

Schema validation compares your entity and projection definitions against the actual database schema. It catches mismatches before they surface as runtime errors, similar to Hibernate's `ddl-auto=validate`. Storm never modifies the schema; it only reports mismatches.

### What Gets Checked

| Check | Error Kind | Severity |
|-------|-----------|----------|
| Table exists in the database | `TABLE_NOT_FOUND` | Error |
| Each mapped column exists in the table, or can be selected from the query of a [`@ProjectionQuery`](projections.md#projection-with-custom-sql) | `COLUMN_NOT_FOUND` | Error |
| The database accepts the query of a `@ProjectionQuery` | `QUERY_INVALID` | Error |
| A value of the field [can be written, read and found](#column-types) in the column | `TYPE_INCOMPATIBLE` | Error |
| A column with a time zone [keeps the point in time](hydration.md) that Storm writes to it | `TYPE_INCOMPATIBLE` | Error |
| Entity primary key columns match the database primary key | `PRIMARY_KEY_MISMATCH` | Error |
| `@FK` constraint references the correct target table | `FOREIGN_KEY_MISMATCH` | Error |
| Sequences referenced by `@PK(generation = SEQUENCE)` exist | `SEQUENCE_NOT_FOUND` | Error |
| | | |
| A number fits its column in precision and range, which `Integer` on a `DOUBLE PRECISION` does not | `TYPE_NARROWING` | Warning |
| A column of a `@ProjectionQuery` has the type of its field, rather than one the driver converts, such as a text that is read as a date | `TYPE_NARROWING` | Warning |
| A column of a projection, or one that no insert or update writes, can be compared with a value of its field | `TYPE_NARROWING` | Warning |
| A text column is long enough for every constant of an enum | `TYPE_NARROWING` | Warning |
| Non-nullable entity field mapped to a nullable database column | `NULLABILITY_MISMATCH` | Warning |
| Entity declares `@PK` but the database has no primary key constraint | `PRIMARY_KEY_MISSING` | Warning |
| `@UK` field has a matching unique constraint or unique index in the database | `UNIQUE_KEY_MISSING` | Warning |
| `@FK` field has a matching foreign key constraint in the database | `FOREIGN_KEY_MISSING` | Warning |
| A `NOT NULL` column without a default that no field maps, and that the database does not generate; a [query column](entities.md#query-columns) of an entity counts, since every insert leaves it out | `UNMAPPED_COLUMN` | Warning |

**Errors** indicate mismatches that make a read or a write fail, or store another value, such as missing tables or columns.

**Warnings** indicate situations where the mapping works at runtime but may involve subtle differences, such as the fraction that is lost when a Kotlin `Int` reads a `DOUBLE PRECISION` column, or fails for some values only, such as an enum constant that is longer than its column. Warnings are logged but do not cause validation to fail (unless strict mode is enabled).

**The SQL of a `@ProjectionQuery` is checked by the database.** Storm selects the columns of the projection from the query, as a read does, with a condition that no row meets. The database checks every table and column in it and returns no rows. The query has to be valid, and it has to return a column for each field, of a type that can be read into the field. More types fit here than for the column of a table, because the column is only read: a `LocalDate` can be read from a timestamp, and a `String` from every type. Two things are left out, because a database does not report them reliably for a query: [whether a column can be null](#a-column-that-can-be-null), and, on SQLite, the types. Whether the query returns the rows you mean is for a test to show. For a query that is refused or that slows down the startup, see [Resolving Findings](#resolving-findings).

**What is not checked.** A type or field with [`@DbIgnore`](#suppressing-validation-with-dbignore) is left out, and a private type is checked only when you pass it. The [SQL templates](sql-templates.md) in your code are not part of the model: the compiler checks [their quotes, parentheses and comments](string-templates.md#what-the-compiler-checks), and a test that runs the query checks the rest.

An entity can map to any relation the database reports, whatever type name its driver gives it: a table, a view, a materialized view, a partitioned table or a foreign table. System objects, sequences, indexes, types and temporary tables are not looked up. A view declares no column `NOT NULL`, so a non-nullable field on a view column is not reported as a nullability mismatch.

#### Column Types {#column-types}

A type fits a column if a value can be written to it, read back, and found with a condition. For most fields the two types tell. For these it depends on more:

- **An enum** is checked in the form in which it is stored: its name needs a text column, and its ordinal a number. If the column holds the other form, the finding says which [`@DbEnum`](entities.md#enumerations) to declare. A foreign key to a key that is an enum has the form of that key.
- **A `UUID`** is checked in the form that [`@DbUuid`](entities.md#uuids) declares. Without it, the column has the `UUID` type of the database, or holds a text of at least 36 characters. For 16 bytes, declare `@DbUuid(BINARY)`. If the column holds another form, the finding says which one to declare.
- **A `@Json` field** is stored as a text, so it needs a text column, or the [column type for JSON](json.md#database-support) of a database that takes that text for it, such as `JSONB` on PostgreSQL.
- **PostgreSQL** compares a column with a value only if it has an operator for both types. It has none for a number and a `Boolean`, for a `VARCHAR` and a `UUID` (declare `@DbUuid(TEXT)`), or for a type of `CREATE TYPE ... AS ENUM` and a text. The JDBC driver has settings that change this, so Storm asks the database: one statement per table, with a condition that no row meets.

A type of a database that says nothing about its values, such as one that JDBC does not define, is not reported. Neither is a type that the database can store but not compare, such as a `CLOB` on Oracle.

#### Constraint Validation

Schema validation checks that the database has the constraints your entity model declares. There are two categories of constraint findings:

**Mismatches (errors)** occur when a constraint exists in the database but contradicts the entity definition. For example, if `@FK val city: City` expects a foreign key referencing the `city` table, but the database has a foreign key on that column referencing the `account` table, that is a `FOREIGN_KEY_MISMATCH`. Similarly, if the entity declares `@PK` with columns `(id)` but the database primary key is `(user_id, role_id)`, that is a `PRIMARY_KEY_MISMATCH`. Mismatches are always hard errors because they indicate a bug in the entity definition.

A constraint refers to a table, never to a view or a query. For a foreign key to a [projection](projections.md) of a view or of a `@ProjectionQuery`, the primary key of that projection tells which table it is. With `@PK @FK val basket: Basket`, the constraint has to reference the table `basket`. With a plain `@PK val id: Int`, the key can come from any table, and every constraint is accepted.

**Missing constraints (warnings)** occur when the database has no constraint at all for a declared `@PK`, `@FK`, or `@UK` field. These are warnings rather than errors because the ORM functions correctly without database-level enforcement: queries return the same results, inserts and updates succeed, and scrolling works as expected.

However, database constraints serve as a safety net that the application layer cannot replace:

- **Primary key constraints** ensure row uniqueness at the database level. Without one, duplicate primary key values could be inserted by other applications or direct SQL.
- **Unique constraints** protect against application bugs and concurrent modifications that could insert duplicate values. Without a database-level unique constraint or unique index, a `@UK` field might contain duplicates that go undetected until a `findBy` call unexpectedly returns multiple results.
- **Foreign key constraints** protect referential integrity. Without a database-level foreign key constraint, orphaned rows can accumulate when referenced rows are deleted.

##### Suppressing Constraint Warnings

When the database intentionally omits a constraint (for performance, for views, or because integrity is enforced at the application level), use the `constraint` attribute to suppress the warning for that specific field:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// No FK constraint for performance reasons.
data class Order(
    @PK val id: Int = 0,
    @FK(constraint = false) val customer: Customer
) : Entity<Int>

// No unique index in the database.
data class User(
    @PK val id: Int = 0,
    @UK(constraint = false) val email: String
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
// No FK constraint for performance reasons.
record Order(@PK Integer id,
             @FK(constraint = false) Customer customer
) implements Entity<Integer> {}

// No unique index in the database.
record User(@PK Integer id,
            @UK(constraint = false) String email
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

Setting `constraint = false` only suppresses the "missing" warning. If the database *does* have a constraint that contradicts the entity definition (a mismatch), it is always reported as a hard error regardless of this flag.

In [strict mode](#strict-mode), missing constraint warnings are promoted to errors, causing validation to fail. The `constraint = false` flag takes precedence: fields marked with it are excluded from validation even in strict mode.

### Resolving Findings {#resolving-findings}

Each finding names the type and the error kind, and says what does not match:

```
OwnerSummary [TYPE_INCOMPATIBLE]: Column 'last_visit' in the result of the query: Java type 'LocalDate' is not compatible with SQL type 'int' (4).
```

Look up the error kind for the change to make. The last column is for a mismatch that is as you intend it.

| Error Kind | Fix | Or, if it is intended |
|------------|-----|-----------------------|
| `TABLE_NOT_FOUND` | Run the migration that creates the table, or name the table with `@DbTable`. | `@DbIgnore` on the type |
| `COLUMN_NOT_FOUND` | Name the column with `@DbColumn`, or with `@FK("...")` for a foreign key. In a `@ProjectionQuery`, give the column the name of the field with `AS`, and give no other column that name. | `@DbIgnore` on the field |
| `QUERY_INVALID` | Correct the SQL. The finding holds the message of the database. For SQL that only your production database accepts, run the test on [that database](testing.md#testing-against-the-database-you-deploy-on). | `@DbIgnore` on the projection |
| `TYPE_INCOMPATIBLE` | Give the field a type that fits the column, or apply a [converter](converters.md). For an enum or a `UUID`, declare the [`@DbEnum`](entities.md#enumerations) or [`@DbUuid`](entities.md#uuids) that the finding names. In a `@ProjectionQuery`, a `CAST` in the SQL works as well. | `@DbIgnore` on the field |
| `PRIMARY_KEY_MISMATCH` | Declare the columns of the database key in `@PK`. | `@DbIgnore` on the type |
| `FOREIGN_KEY_MISMATCH` | Refer to the entity of the table that the constraint names, or correct the constraint. | `@DbIgnore` on the field |
| `SEQUENCE_NOT_FOUND` | Create the sequence, or correct its name in `@PK`. | `@DbIgnore` on the field |
| `TYPE_NARROWING` | Give the field the type of the column, such as `Double` for a `DOUBLE PRECISION`, or make a text column longer. In a `@ProjectionQuery`, a `CAST` in the SQL works as well. | `@DbIgnore` on the field |
| `NULLABILITY_MISMATCH` | Make the field nullable, or the column `NOT NULL`. | `@DbIgnore` on the field |
| `PRIMARY_KEY_MISSING` | Add the constraint. | `@PK(constraint = false)` |
| `UNIQUE_KEY_MISSING` | Add the constraint, or a unique index. | `@UK(constraint = false)` |
| `FOREIGN_KEY_MISSING` | Add the constraint. | `@FK(constraint = false)` |
| `UNMAPPED_COLUMN` | Add a field for the column, or give the column a default. | `@DbIgnore` on the type |

`@DbIgnore` on a type leaves out every check of that type, so prefer it on a field where the table allows it. See [Suppressing Validation with @DbIgnore](#suppressing-validation-with-dbignore) and [Suppressing Constraint Warnings](#suppressing-constraint-warnings).

#### An Enum Type on PostgreSQL

Storm writes an enum as a text, and PostgreSQL does not accept a text for a type that is created with `CREATE TYPE ... AS ENUM`. Add `stringtype=unspecified` to the JDBC URL, and the driver leaves the type of a text to the database:

```
jdbc:postgresql://localhost:5432/shop?stringtype=unspecified
```

The setting counts for every text that the application sends. A `VARCHAR` column, with a check constraint for the values, works without it.

#### A Column That Is Always Null

A query can return a column that is always null, for example because the projection has a field that this query does not fill. Give such a column a type:

```sql
SELECT o.id, CAST(NULL AS DATE) AS last_visit   -- not: NULL AS last_visit
FROM owner o
```

Without the cast, SQL Server reports the column as a number, and a field such as a date or a `UUID` is refused with `TYPE_INCOMPATIBLE`, although the projection can be read. PostgreSQL and Oracle report the column as text, which gives the warning `TYPE_NARROWING`. To keep the SQL as it is, put `@DbIgnore` on the field.

#### A Column That Can Be Null

Schema validation does not check whether a column of a `@ProjectionQuery` can be null, so such a column shows when the projection is read: `Database returned NULL for non-nullable field`. Two kinds of columns are easy to miss:

- **An aggregate without `GROUP BY`** returns one row, also when the table is empty. `COUNT(*)` is then 0, but `SUM`, `MIN`, `MAX` and `AVG` are null.
- **A column of a `LEFT JOIN`** is null where no row matches, and so is an aggregate over it, such as `MIN(p.birth_date)` for an owner without pets.

Give the column a value in the SQL, as in `COALESCE(SUM(i.price), 0) AS total_price`, or make the field nullable.

#### A Query That Slows Down the Startup

Most databases compute nothing when they check a `@ProjectionQuery`. MySQL and Oracle compute an aggregate without `GROUP BY`, such as `SELECT COUNT(*) FROM visit`, and MySQL can also compute a subquery that returns at most one row, such as one with `LIMIT 1`. If such a query is heavy, put `@DbIgnore` on the projection and cover the query with a test instead. On a field, `@DbIgnore` leaves out the column, but the query is still sent.

### Programmatic API

Any `ORMTemplate` created from a `DataSource` supports schema validation:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val orm = dataSource.orm

// Inspect errors programmatically
val errors: List<String> = orm.validateSchema()

// Or validate and throw on failure
orm.validateSchemaOrThrow()
```

</TabItem>
<TabItem value="java" label="Java">

```java
var orm = ORMTemplate.of(dataSource);

// Inspect errors programmatically
List<String> errors = orm.validateSchema();

// Or validate and throw on failure
orm.validateSchemaOrThrow();
```

</TabItem>
</Tabs>

Both methods have overloads that accept specific types to validate:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
orm.validateSchema(User::class, Order::class)
```

</TabItem>
<TabItem value="java" label="Java">

```java
orm.validateSchema(List.of(User.class, Order.class));
```

</TabItem>
</Tabs>

The no-argument variants discover all entity and projection types on the classpath automatically, other than private ones, which are local to the class that declares them. Pass a private type to the overload to validate it.

On success, a confirmation message is logged at INFO level. On failure, each error is logged at ERROR level, and `validateSchemaOrThrow()` throws a `PersistenceException` with a summary of all errors. Warnings are always logged at WARN level regardless of the outcome.

Validation also loads the schema: Storm keeps what it read for the data source and uses it for advice and optimization, such as naming an index a slow statement lacks, to resolve an [integrity violation](error-handling.md#integrity-violations) to the entity's fields, and for [`validate`](error-handling.md#checking-an-entity-before-the-write). To load the schema without validating it, call `orm.loadSchema()`. Loading is optional, and each call reads the schema anew. See [Loading the schema](advice.md#loading-the-schema).

Templates created from a raw `Connection` or JPA `EntityManager` do not support schema validation, since they lack the `DataSource` needed to query database metadata.

### Strict Mode

By default, warnings (type narrowing and nullability mismatches) do not cause validation to fail. In strict mode, all findings are treated as errors:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val config = StormConfig.of(mapOf(VALIDATION_STRICT to "true"))
val orm = ORMTemplate.of(dataSource, config)
orm.validateSchemaOrThrow()  // Warnings now cause failure
```

</TabItem>
<TabItem value="java" label="Java">

```java
var config = StormConfig.of(Map.of(VALIDATION_STRICT, "true"));
var orm = ORMTemplate.of(dataSource, config);
orm.validateSchemaOrThrow();  // Warnings now cause failure
```

</TabItem>
</Tabs>

### Suppressing Validation with @DbIgnore

Use `@DbIgnore` to suppress schema validation for specific entities or fields. This is useful for legacy tables, columns handled by custom converters, or known mismatches that are safe to ignore.

**Suppress validation for an entire entity:**

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@DbIgnore
data class LegacyUser(
    @PK val id: Int = 0,
    val name: String
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
@DbIgnore
record LegacyUser(@PK Integer id,
                  String name
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

**Suppress validation for a specific field:**

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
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
record User(@PK Integer id,
            String name,
            @DbIgnore("DB uses FLOAT, but column only stores whole numbers")
            Integer age
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

The optional `value` parameter documents why the mismatch is acceptable. When `@DbIgnore` is placed on an inline component field, validation is suppressed for all columns within that component.

### Custom Schemas

Schema validation respects `@DbTable(schema = "...")`. Each entity is validated against the schema specified in its annotation, or the connection's default schema if none is specified.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@DbTable(schema = "reporting")
data class Report(
    @PK val id: Int = 0,
    val name: String
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
@DbTable(schema = "reporting")
record Report(@PK Integer id,
              String name
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

### Spring Boot Configuration

When using the Spring Boot Starter, both record and schema validation can be configured through `application.yml`:

```yaml
storm:
  validation:
    record-mode: fail   # or "warn" or "none" (default: fail)
    schema-mode: fail   # or "warn", "load" or "none" (default: fail)
    strict: false       # treat schema warnings as errors (default: false)
```

The `schema-mode` values:

| Value | Behavior |
|-------|----------|
| `fail` | Errors cause startup to fail with a `PersistenceException` (default). Warnings are logged, unless `strict` is on. |
| `warn` | Mismatches are logged and startup continues. Errors are logged at ERROR level, warnings at WARN level. |
| `load` | The schema is loaded without being validated, which Storm uses for advice and optimization. See [Loading the schema](advice.md#loading-the-schema). |
| `none` | Schema validation is skipped, and the schema is not loaded: `validate` refuses to run, and a constraint resolves to no field. |

Validation loads the schema as it reads it, so `fail` and `warn` also give Storm the knowledge `load` gives it.

### Configuration Properties

| Property | Default | Description |
|----------|---------|-------------|
| `storm.validation.record_mode` | `fail` | Record validation mode: `fail`, `warn`, or `none` |
| `storm.validation.schema_mode` | `fail` | Schema validation mode: `none`, `load`, `warn`, or `fail` (Spring Boot and Ktor) |
| `storm.validation.strict` | `false` | When `true`, schema validation warnings are treated as errors |

Mode values are matched case-insensitively after trimming, and a blank value means the default. Any other value is a configuration error: Storm fails fast with an error naming the property, the given value, and the valid values, so a typo cannot silently change validation behavior.
