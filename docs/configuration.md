import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

# Configuration

Storm can be configured through `StormConfig`, system properties, Spring Boot's `application.yml`, or Ktor's `application.conf`. These properties control runtime behavior for features like dirty checking and entity caching. All properties have sensible defaults, so **configuration is optional**. Storm works out of the box without any configuration.

---

## Properties

| Property | Default | Description |
|----------|---------|-------------|
| `storm.update.default_mode` | `FIELD` | Update mode for entities without `@DynamicUpdate`: `FIELD` writes the changed columns, `ENTITY` the whole row when something changed, `OFF` always the whole row |
| `storm.update.dirty_check` | `INSTANCE` | Default dirty check strategy (`INSTANCE` or `VALUE`) |
| `storm.update.max_shapes` | `5` | Combinations of changed columns that get a statement of their own in a batch |
| `storm.entity_cache.retention` | `default` | Cache retention mode: `default` or `light` |
| `storm.template_cache.size` | `2048` | Maximum number of compiled templates to cache |
| `storm.in_list` | `auto` | How an `IN` list renders: `auto` binds the list as one array parameter where the dialect does (PostgreSQL), one statement for every length, and renders a placeholder per value elsewhere; `padded` renders a placeholder per value everywhere, padded to the next power of two, for a database whose plan cache fills with the lengths; `exact` renders a placeholder per value everywhere (see [IN Lists](queries.md#in-lists)) |
| `storm.ansi_escaping` | `false` | For a database without a dialect module: escape identifiers with the double quotes of the SQL standard. By default they are not escaped there. A dialect module escapes in the way of its database, whatever this setting |
| `storm.validation.record_mode` | `fail` | Record validation mode: `fail`, `warn`, or `none` |
| `storm.validation.schema_mode` | `fail` | Schema validation mode: `none`, `load`, `warn`, or `fail` (Spring Boot and Ktor) |
| `storm.validation.strict` | `false` | Treat schema validation warnings as errors |
| `storm.validation.interpolation_mode` | `fail` | Interpolation safety mode: `fail`, `warn`, or `none`; a system property only, since the check runs when a Kotlin template is built, before any template configuration applies (see [Interpolation Safety](#interpolation-safety)) |
| `storm.sql_log.performance.line_width` | `200` | Display width performance log summary rows aim for; at least 80 |
| `storm.sql_log.call_site_skip` | — | Comma-separated package prefixes or source file names skipped in SQL log call-site attribution |
| `storm.sql_log.slow.threshold` | — | Database time above which a single statement execution is reported under `st.orm.sql.slow`, such as `200ms`. In the Spring and Ktor integrations, unset alongside an enabled performance log it takes that log's duration threshold (see [The Slow Statement Log](sql-logging.md#the-slow-statement-log)) |
| `storm.sql_log.slow.limit` | `5` | Slow statement lines reported per shape per minute before the rest are suppressed and counted; `0` for no limit |
| `storm.sql_log.slow.transaction` | `1s` | Time a transaction may hold its connection beyond what its statements spent on it; a transaction idle for longer is reported under `st.orm.sql.slow` with the call site that began it; `0` stops watching transactions (see [A Transaction That Holds Its Connection](sql-logging.md#a-transaction-that-holds-its-connection)) |
| `storm.advice.categories` | `correctness` (all three in development) | Categories of advice the advice log reports, comma-separated: `correctness`, `performance`, `design` |
| `storm.advice.entity_budget.joins` | `10` | The most tables the [design budget](entity-design.md#the-budget) lets an entity's read join; at least 1 |
| `storm.advice.entity_budget.columns` | `96` | The most columns the [design budget](entity-design.md#the-budget) lets an entity's read select beyond its own; at least 1 |
| `storm.advice.repeat_floor` | `50ms` | Time a repeated statement must have taken on the clock before it carries [advice](advice.md#repeated-select); `0` advises on every repeat past ten executions |
| `storm.json.instance_pool.size` | `65536` | The number of unloaded refs `storm-kotlinx-serialization` remembers of the JSON your code decodes itself, such as a value from a cache, so that a later read of an equal ref shares its instance; rounded up to a power of two, at most `16777216`. `0` remembers nothing, of loaded refs and records too, so every such read holds its own instances. A query and the `@Json` columns it reads are not affected. A system property only, since a `Json` is built without a template configuration; it is read once, when the first serializers module is made (see [Sharing Equal Instances](serialization.md#sharing-equal-instances)) |

### Setting Properties

**Via JVM arguments:**

```bash
java -Dstorm.update.default_mode=ENTITY \
     -Dstorm.update.dirty_check=VALUE \
     -Dstorm.update.max_shapes=10 \
     -Dstorm.entity_cache.retention=light \
     -Dstorm.template_cache.size=4096 \
     -jar myapp.jar
```

**Programmatically via `StormConfig`:**

`StormConfig` holds an immutable set of `String` key-value properties. Pass a `StormConfig` to `ORMTemplate.of()` to apply the configuration. Any property not explicitly set falls back to the system property, then to the built-in default.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val config = StormConfig.of(mapOf(
    UPDATE_DEFAULT_MODE to "ENTITY",
    ENTITY_CACHE_RETENTION to "light",
    TEMPLATE_CACHE_SIZE to "4096"
))

val orm = ORMTemplate.of(dataSource, config)

// Or using the extension function
val orm = dataSource.orm(config)
```

</TabItem>
<TabItem value="java" label="Java">

```java
var config = StormConfig.of(Map.of(
    UPDATE_DEFAULT_MODE, "ENTITY",
    ENTITY_CACHE_RETENTION, "light",
    TEMPLATE_CACHE_SIZE, "4096"
));

var orm = ORMTemplate.of(dataSource, config);
```

</TabItem>
</Tabs>

When `StormConfig` is omitted, `ORMTemplate.of(dataSource)` reads system properties and built-in defaults automatically.

**In Spring Boot's `application.yml`** (requires `storm-spring-boot-starter` or `storm-kotlin-spring-boot-starter`):

```yaml
storm:
  ansi-escaping: false
  update:
    default-mode: FIELD
    dirty-check: INSTANCE
    max-shapes: 5
  entity-cache:
    retention: default
  template-cache:
    size: 2048
  in-list: auto
  validation:
    record-mode: fail
    schema-mode: fail
    strict: false
  exception-translation:
    enabled: true
  observations:
    semantic-conventions: storm
  tracing:
    sql-comments: false
```

The Spring Boot Starter binds these properties and builds a `StormConfig` that is passed to the `ORMTemplate` factory. Values not set in YAML fall back to system properties and then to built-in defaults. See [Spring Integration](spring-integration.md#configuration-via-applicationyml) for details.

**In Ktor's `application.conf`** (requires `storm-ktor`):

```hocon
storm {
    ansiEscaping = false
    update {
        defaultMode = "FIELD"
        dirtyCheck = "INSTANCE"
        maxShapes = 5
    }
    entityCache {
        retention = "default"
    }
    templateCache {
        size = 2048
    }
    inList = "auto"
    validation {
        recordMode = "fail"
        schemaMode = "fail"
        strict = false
    }
    observations {
        semanticConventions = "storm"    # "storm" or "otel"
    }
}
```

The Storm Ktor plugin reads these properties and builds a `StormConfig` that is passed to the `ORMTemplate` factory. A named database reads the same keys under `storm.databases.<name>`, inheriting every key it does not set from the keys above. HOCON supports environment variable substitution with `${?VAR_NAME}` syntax. See [Ktor Integration](ktor-integration.md#configuration) for details.

---

## ORMTemplate Factory Overloads

The `ORMTemplate.of()` factory method is the main entry point for creating an ORM template outside of Spring. It accepts optional parameters for configuration and template decoration, so you can combine `StormConfig` (for runtime properties) with a `TemplateDecorator` (for name resolution customization) at creation time.

The simplest form takes only a `DataSource` and uses all defaults. From there, you can add a `StormConfig` for property overrides, a decorator for custom naming conventions, or both. The decorator parameter is a `UnaryOperator<TemplateDecorator>` that receives the default decorator and returns a modified version.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Minimal: defaults only
val orm = dataSource.orm

// With configuration
val orm = dataSource.orm(config)

// With decorator (custom name resolution)
val orm = dataSource.orm { decorator ->
    decorator.withTableNameResolver(TableNameResolver.toUpperCase(TableNameResolver.DEFAULT))
}

// With both configuration and decorator
val orm = dataSource.orm(config) { decorator ->
    decorator.withColumnNameResolver(ColumnNameResolver.toUpperCase(ColumnNameResolver.DEFAULT))
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Minimal: defaults only
var orm = ORMTemplate.of(dataSource);

// With configuration
var orm = ORMTemplate.of(dataSource, config);

// With decorator (custom name resolution)
var orm = ORMTemplate.of(dataSource, decorator -> decorator
    .withTableNameResolver(TableNameResolver.toUpperCase(TableNameResolver.DEFAULT)));

// With both configuration and decorator
var orm = ORMTemplate.of(dataSource, config, decorator -> decorator
    .withColumnNameResolver(ColumnNameResolver.toUpperCase(ColumnNameResolver.DEFAULT)));
```

</TabItem>
</Tabs>

When using Spring Boot, the starter creates the `ORMTemplate` for you and applies configuration from `application.yml`. To customize name resolution, define the `ORMTemplate` bean yourself with the starter's `OrmTemplateFactory`. See [Spring Integration: Template Decorator](spring-integration.md#template-decorator) for details.

---

## Naming Conventions

Storm uses pluggable name resolvers to convert Kotlin/Java names to database identifiers. By default, camelCase names are converted to snake_case. You can replace or wrap these resolvers to match any naming convention your database requires, whether that means uppercase identifiers, table prefixes, or entirely custom logic.

This section covers global name resolution configuration. For per-entity annotation overrides (`@DbTable`, `@DbColumn`), see [Entities: Custom Table and Column Names](entities.md#custom-table-and-column-names).

### Name Resolvers

Storm splits name resolution into three independent concerns. Each resolver is a functional interface with a single method, so you can configure them with lambdas or with full class implementations.

| Resolver | Method Signature | Purpose |
|----------|-----------------|---------|
| `TableNameResolver` | `resolveTableName(RecordType)` | Maps an entity or projection class to a table name |
| `ColumnNameResolver` | `resolveColumnName(RecordField)` | Maps a record field to a column name |
| `ForeignKeyResolver` | `resolveColumnName(RecordField, RecordType)` | Maps a foreign key field to its column name, given the target entity type |

The separation means you can, for example, use uppercase table names while keeping lowercase column names, or apply a custom foreign key naming pattern without affecting regular columns.

A sealed entity is named as its sealed interface: the `RecordType` carries the interface as its `type()`, the annotations of the interface, the fields of its subtypes and no constructor. A Single-Table subtype lives in that table, so it takes the same name and schema. A `ForeignKeyResolver` receives the same `RecordType` for a foreign key to a sealed entity.

### Default Conversion: CamelCase to Snake_Case

Out of the box, Storm converts camelCase identifiers to snake_case by inserting underscores before uppercase letters and lowercasing the result. This matches the most common convention in relational databases.

| Field/Class | Resolved Name |
|-------------|---------------|
| `id` | `id` |
| `email` | `email` |
| `birthDate` | `birth_date` |
| `postalCode` | `postal_code` |
| `firstName` | `first_name` |
| `UserRole` | `user_role` |

For foreign keys, `_id` is appended after the conversion. This convention makes it clear which columns are foreign keys when reading the schema directly.

| FK Field | Resolved Column |
|----------|-----------------|
| `city` | `city_id` |
| `petType` | `pet_type_id` |
| `homeAddress` | `home_address_id` |

### Configuring Name Resolvers

To replace the default resolvers, pass a `TemplateDecorator` when creating the ORM template. The decorator exposes `withTableNameResolver()`, `withColumnNameResolver()`, and `withForeignKeyResolver()` methods. You only need to set the resolvers you want to change; any resolver you leave unset keeps its default behavior.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val orm = dataSource.orm { decorator ->
    decorator
        .withTableNameResolver(TableNameResolver.camelCaseToSnakeCase())
        .withColumnNameResolver(ColumnNameResolver.camelCaseToSnakeCase())
        .withForeignKeyResolver(ForeignKeyResolver.camelCaseToSnakeCase())
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
var orm = ORMTemplate.of(dataSource, decorator -> decorator
    .withTableNameResolver(TableNameResolver.camelCaseToSnakeCase())
    .withColumnNameResolver(ColumnNameResolver.camelCaseToSnakeCase())
    .withForeignKeyResolver(ForeignKeyResolver.camelCaseToSnakeCase()));
```

</TabItem>
</Tabs>

The example above is equivalent to the defaults and is shown for illustration. In practice, you would only call these methods when you want to override the default behavior.

### Uppercase Conversion

Some databases (notably Oracle) use uppercase identifiers by default. Rather than writing a new resolver from scratch, Storm provides `toUpperCase()` wrappers that decorate any existing resolver and uppercase its output.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
val orm = dataSource.orm { decorator ->
    decorator
        .withTableNameResolver(TableNameResolver.toUpperCase(TableNameResolver.camelCaseToSnakeCase()))
        .withColumnNameResolver(ColumnNameResolver.toUpperCase(ColumnNameResolver.camelCaseToSnakeCase()))
        .withForeignKeyResolver(ForeignKeyResolver.toUpperCase(ForeignKeyResolver.camelCaseToSnakeCase()))
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
var orm = ORMTemplate.of(dataSource, decorator -> decorator
    .withTableNameResolver(TableNameResolver.toUpperCase(TableNameResolver.camelCaseToSnakeCase()))
    .withColumnNameResolver(ColumnNameResolver.toUpperCase(ColumnNameResolver.camelCaseToSnakeCase()))
    .withForeignKeyResolver(ForeignKeyResolver.toUpperCase(ForeignKeyResolver.camelCaseToSnakeCase())));
```

</TabItem>
</Tabs>

This produces:

| Field/Class | Resolved Name |
|-------------|---------------|
| `birthDate` | `BIRTH_DATE` |
| `User` | `USER` |
| `city` (FK) | `CITY_ID` |

### Composing Resolvers

The `toUpperCase()` wrapper demonstrates a general pattern: because each resolver is a functional interface, you can compose wrappers that add behavior to any existing resolver. This is more flexible than subclassing because wrappers are independent of each other and can be combined in any order.

For example, a wrapper that adds a table name prefix. This is useful when multiple applications share a database and each uses a common prefix to avoid table name collisions.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
fun withPrefix(prefix: String, resolver: TableNameResolver) = TableNameResolver { type ->
    "$prefix${resolver.resolveTableName(type)}"
}

val orm = dataSource.orm { decorator ->
    decorator.withTableNameResolver(withPrefix("app_", TableNameResolver.camelCaseToSnakeCase()))
}
// User -> app_user, OrderItem -> app_order_item
```

</TabItem>
<TabItem value="java" label="Java">

```java
static TableNameResolver withPrefix(String prefix, TableNameResolver resolver) {
    return type -> prefix + resolver.resolveTableName(type);
}

var orm = ORMTemplate.of(dataSource, decorator -> decorator
    .withTableNameResolver(withPrefix("app_", TableNameResolver.camelCaseToSnakeCase())));
// User -> app_user, OrderItem -> app_order_item
```

</TabItem>
</Tabs>

Note that each resolver should return a plain identifier (the table name, column name, or foreign key column name). Do not include schema qualifiers or other SQL syntax in the resolved name.

### RecordType and RecordField Reference

Custom resolvers receive `RecordType` and `RecordField` objects that provide metadata about the entity or field being resolved. These objects give you access to the class, its annotations, and individual field details, so your resolvers can make decisions based on package names, annotation presence, field types, or any other metadata.

**`RecordType`** is passed to `TableNameResolver` and `ForeignKeyResolver`. It represents the entity or projection class being mapped.

| Method | Return Type | Description |
|--------|-------------|-------------|
| `type()` | `Class<?>` | The record class |
| `annotations()` | `List<Annotation>` | All annotations on the record class |
| `fields()` | `List<RecordField>` | Metadata for all record fields, in declaration order |
| `isAnnotationPresent(Class)` | `boolean` | Whether an annotation type is present |
| `getAnnotation(Class)` | `Annotation` | Retrieve a single annotation by type |

**`RecordField`** is passed to `ColumnNameResolver` and `ForeignKeyResolver`. It represents a single field (record component) being mapped to a column.

| Method | Return Type | Description |
|--------|-------------|-------------|
| `name()` | `String` | The field name (e.g., `"birthDate"`) |
| `type()` | `Class<?>` | The raw field type |
| `declaringType()` | `Class<?>` | The class that declares this field |
| `annotations()` | `List<Annotation>` | All annotations on the field |
| `isAnnotationPresent(Class)` | `boolean` | Whether an annotation type is present |
| `nullable()` | `boolean` | Whether the field can be null |

### Custom Resolvers

When the built-in resolvers and wrappers are not enough, you can implement fully custom naming strategies. There are two approaches: lambda expressions for simple, inline logic, and interface implementations for strategies that are complex or shared across projects.

#### Lambda-Based Configuration

Lambdas are convenient for quick, self-contained overrides. Since each resolver is a functional interface, a single lambda replaces the entire resolution strategy for that concern.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// Identity resolver: use the field name as-is, without any conversion
val orm = dataSource.orm { decorator ->
    decorator.withColumnNameResolver { field -> field.name() }
}

// Custom prefix for foreign key columns
val orm = dataSource.orm { decorator ->
    decorator.withForeignKeyResolver { field, type ->
        "fk_${ForeignKeyResolver.camelCaseToSnakeCase().resolveColumnName(field, type)}"
    }
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
// Identity resolver: use the field name as-is, without any conversion
var orm = ORMTemplate.of(dataSource, decorator -> decorator
    .withColumnNameResolver(field -> field.name()));

// Custom prefix for foreign key columns
var orm = ORMTemplate.of(dataSource, decorator -> decorator
    .withForeignKeyResolver((field, type) ->
        "fk_" + ForeignKeyResolver.camelCaseToSnakeCase().resolveColumnName(field, type)));
```

</TabItem>
</Tabs>

#### Interface-Based Implementation

For more complex or reusable naming strategies, implement the resolver interfaces as standalone classes. This approach is preferable when the resolver contains non-trivial logic, needs to be tested independently, or is shared across multiple ORM template instances.

The examples below show three resolvers working together: a table name resolver that adds a prefix based on the entity's package, a column name resolver that marks encrypted columns, and a foreign key resolver that uses the target table name instead of the field name.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
class PrefixedTableNameResolver : TableNameResolver {
    override fun resolveTableName(type: RecordType): String {
        val pkg = type.type().packageName
        val prefix = if (pkg.contains(".admin")) "admin_" else ""
        val tableName = TableNameResolver.camelCaseToSnakeCase().resolveTableName(type)
        return "$prefix$tableName"
    }
}

class EncryptedColumnNameResolver : ColumnNameResolver {
    override fun resolveColumnName(field: RecordField): String {
        val columnName = ColumnNameResolver.camelCaseToSnakeCase().resolveColumnName(field)
        return if (field.isAnnotationPresent(Encrypted::class.java)) "enc_$columnName" else columnName
    }
}

class TargetTableForeignKeyResolver : ForeignKeyResolver {
    override fun resolveColumnName(field: RecordField, type: RecordType): String {
        val targetTable = TableNameResolver.camelCaseToSnakeCase().resolveTableName(type)
        return "${targetTable}_fk"
    }
}
```

Register custom implementations:

```kotlin
val orm = dataSource.orm { decorator ->
    decorator
        .withTableNameResolver(PrefixedTableNameResolver())
        .withColumnNameResolver(EncryptedColumnNameResolver())
        .withForeignKeyResolver(TargetTableForeignKeyResolver())
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
public class PrefixedTableNameResolver implements TableNameResolver {
    @Override
    public String resolveTableName(RecordType type) {
        String pkg = type.type().getPackageName();
        String prefix = pkg.contains(".admin") ? "admin_" : "";
        String tableName = TableNameResolver.camelCaseToSnakeCase()
            .resolveTableName(type);
        return prefix + tableName;
    }
}

public class EncryptedColumnNameResolver implements ColumnNameResolver {
    @Override
    public String resolveColumnName(RecordField field) {
        String columnName = ColumnNameResolver.camelCaseToSnakeCase()
            .resolveColumnName(field);
        if (field.isAnnotationPresent(Encrypted.class)) {
            return "enc_" + columnName;
        }
        return columnName;
    }
}

public class TargetTableForeignKeyResolver implements ForeignKeyResolver {
    @Override
    public String resolveColumnName(RecordField field, RecordType type) {
        String targetTable = TableNameResolver.camelCaseToSnakeCase()
            .resolveTableName(type);
        return targetTable + "_fk";
    }
}
```

Register custom implementations:

```java
var orm = ORMTemplate.of(dataSource, decorator -> decorator
    .withTableNameResolver(new PrefixedTableNameResolver())
    .withColumnNameResolver(new EncryptedColumnNameResolver())
    .withForeignKeyResolver(new TargetTableForeignKeyResolver()));
```

</TabItem>
</Tabs>

### Per-Entity and Per-Field Overrides

Annotations on individual entities and fields always take precedence over configured resolvers. This means you can set a global naming convention through resolvers and still override specific tables or columns where the convention does not apply (for example, a legacy table with a non-standard name).

Use `@DbTable` to override a table name, `@DbColumn` to override a column name, and the string parameter on `@PK` or `@FK` to override their respective column names. See [Entities: Custom Table and Column Names](entities.md#custom-table-and-column-names) for details and examples.

### Schemas Per Template

The schema an entity declares with `@DbTable(schema = ...)` is fixed at compile time, while the schema its table lives in can depend on the database a template connects to: several tenants on one database server, for instance, each with the same tables under a schema named after the tenant. A `SchemaResolver` maps the declared schema to the schema a template's statements address. It receives the entity or projection type and the declared schema, an empty string when the type declares none, and returns the schema to address, or an empty string to address the table without a schema. `SchemaResolver.mapping(...)` covers the common case of renaming declared schemas and leaves every schema it does not name as declared.

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@DbTable(schema = "archive")
data class Invoice(@PK val id: Int = 0, val amount: BigDecimal) : Entity<Int>

// Each tenant's template addresses the archive under the tenant's own schema.
val europe = europeDataSource.orm { decorator ->
    decorator.withSchemaResolver(SchemaResolver.mapping(mapOf("archive" to "europe_archive")))
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
@DbTable(schema = "archive")
record Invoice(@PK Integer id, BigDecimal amount) implements Entity<Integer> {}

// Each tenant's template addresses the archive under the tenant's own schema.
var europe = ORMTemplate.of(europeDataSource, decorator -> decorator
    .withSchemaResolver(SchemaResolver.mapping(Map.of("archive", "europe_archive"))));
```

</TabItem>
</Tabs>

The resolved schema applies wherever the template names the table: queries, joins, writes, SQL templates and schema validation. Templates with different resolvers keep models of their own, so each addresses its own schema even within one application.

### Identifier Escaping

When a table or column name is a word the database reserves, such as `order`, the database rejects the query unless the name is escaped. Storm escapes these names automatically: each dialect knows the words its database reserves, and Storm also escapes a name that holds characters an unquoted name cannot. Every other name stays unescaped. This matters on H2 and Oracle, which store an unquoted name in upper case: there an escaped name is case-sensitive, so `"position"` would not match a `position` column created without quotes.

To escape a name Storm leaves alone, typically one the table was created with in quotes to keep its case, set the `escape` parameter on `@DbTable` or `@DbColumn`. Storm uses the escaping syntax of the active dialect: double quotes for most databases, backticks for MySQL and MariaDB, and square brackets for SQL Server.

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

## Dirty Checking Properties

These properties control how Storm detects changes to entities during update operations. Dirty checking determines whether an UPDATE statement is sent to the database and, if so, which columns it includes. By default an update writes the columns that changed since the transaction read the row. See [Dirty Checking](dirty-checking.md) for what each mode does and when to select another one.

### storm.update.default_mode

Controls the update mode of entities without a `@DynamicUpdate` annotation. The annotation takes precedence over this setting.

| Value | Behavior |
|-------|----------|
| `FIELD` (default) | Writes the changed columns. No UPDATE when nothing changed. |
| `ENTITY` | Writes the whole row when something changed. No UPDATE when nothing changed. |
| `OFF` | No dirty checking. Always writes the whole row. |

A row that the transaction did not read is written in full in every mode.

### storm.update.dirty_check

Controls how Storm compares field values to detect changes. `INSTANCE` takes a field as changed when it holds another object. `copy()` and the generated builder keep the objects of the other fields, so this is right for most applications. Use `VALUE` when your code rebuilds fields with equal values, such as a form that is mapped back onto an entity. Storm then does not write those columns. Neither strategy sees a value that is [changed in place](dirty-checking.md#values-changed-in-place).

| Value | Behavior |
|-------|----------|
| `INSTANCE` | Compare by reference identity. Fast, and right where unchanged fields keep their object. |
| `VALUE` | Compare using `equals()`. Does not write a field that was rebuilt with an equal value. |

### storm.update.max_shapes

In `FIELD` mode, the rows of a batch that change the same columns share a statement. This property sets how many combinations of changed columns get a statement of their own in one batch update or upsert. When a batch has more, the most common combinations keep their statement, and the other rows are written in full by one more statement.

A higher number writes fewer columns, a lower number sends fewer statements. An update of a single entity is not affected: it always writes the changed columns. See [Changes in a Batch](dirty-checking.md#changes-in-a-batch).

---

## Entity Cache Properties

Storm maintains a transaction-scoped entity cache that ensures the same database row maps to the same object instance within a single transaction. This property controls the cache's memory behavior. See [Entity Cache](entity-cache.md) for details on how the cache interacts with identity guarantees and garbage collection.

### storm.entity_cache.retention

Controls how long entities are retained in the cache during a transaction. The choice is a trade-off between memory consumption and dirty-checking reliability. With `default`, entities are retained for the duration of the transaction, which provides reliable dirty checking while still allowing the JVM to reclaim entries under memory pressure. With `light`, the JVM can reclaim cached entities as soon as your code no longer holds a reference, which reduces memory usage but may cause dirty-check cache misses.

| Value | Behavior |
|-------|----------|
| `default` | Entities retained for the transaction duration. Reliable dirty checking. The JVM may still reclaim entries under memory pressure. |
| `light` | Entities can be garbage collected when no longer referenced by your code. Memory-efficient but may cause full-row updates due to cache misses. |

---

## Template Cache Properties

Storm compiles SQL templates into reusable prepared statement shapes. This compilation step resolves aliases, derives joins, and expands column lists. Caching the compiled result avoids repeating this work for the same query pattern with different parameter values. See [SQL Templates](sql-templates.md#compilation-caching) for details on how compilation and caching work.

### storm.template_cache.size

Sets the maximum number of compiled templates to keep in the cache. When the cache is full, the templates that were not used recently are evicted first.

The default of 2048 is sufficient for most applications. A typical application uses a few hundred distinct query patterns. Increase this value if you have many distinct query patterns (for example, from dynamically constructed queries) and observe cache eviction in your metrics. Each cached entry is small (the compiled SQL structure and metadata), so increasing the limit has minimal memory impact.

---

## Validation Properties

Storm provides two independent validation subsystems, each controlled by a mode property. Record validation checks that your entity and projection definitions are structurally correct (valid primary key types, proper annotation usage, no circular dependencies). Schema validation compares your definitions against the actual database schema to catch mismatches before they surface as runtime errors.

### storm.validation.record_mode

Controls whether record (structural) validation runs when Storm first encounters an entity or projection type.

| Value | Behavior |
|-------|----------|
| `fail` | Validation errors cause startup to fail with a `PersistenceException` (default). |
| `warn` | Errors are logged as warnings; startup continues. |
| `none` | Record validation is skipped entirely. |

### storm.validation.schema_mode {#schema-validation}

Controls whether schema validation runs at startup (Spring Boot and Ktor; for programmatic use, see [Schema Validation](validation.md#programmatic-api)).

| Value | Behavior |
|-------|----------|
| `none` | Schema validation is skipped, and the schema is not loaded. |
| `load` | The schema is loaded without being validated, which Storm uses for advice and optimization. See [Loading the schema](advice.md#loading-the-schema). |
| `warn` | Mismatches are logged at WARN level; startup continues. |
| `fail` | Errors cause startup to fail with a `PersistenceException` (default). Warnings are logged, unless `strict` is on. |

`warn` and `fail` load the schema as they validate it, so `load` is for an application that wants the schema known without validating it.

Validation runs after all singleton beans are initialized, so migrations executed by beans such as Flyway or Liquibase complete first. The Ktor plugin behaves the same way; run migrations in its `migration { }` hook.

### storm.validation.strict

When `true`, schema validation warnings (type narrowing, nullability mismatches, missing unique/foreign key constraints) are promoted to errors. This is useful in CI environments where any schema drift should be caught.

See [Schema Validation](validation.md) for a complete list of what each validation level checks.

---

## Interpolation Safety

Storm's Kotlin API uses the Storm compiler plugin to automatically wrap string interpolations inside SQL template lambdas, ensuring all values are parameterized and SQL injection safe. When a `TemplateBuilder` lambda runs without the compiler plugin, Storm cannot verify that every string interpolation is wrapped in a `t()` or `interpolate()` call: a single unwrapped interpolation concatenates its value directly into the SQL (SQL injection risk). Explicit `t()` calls do not satisfy the check, because they say nothing about the other interpolations in the same template. The `storm.validation.interpolation_mode` property controls how Storm handles templates it cannot verify.

### storm.validation.interpolation_mode

| Value | Behavior |
|-------|----------|
| `fail` | Throws an `IllegalStateException`, preventing execution of potentially unsafe templates (default). |
| `warn` | Logs a warning at `WARNING` level, once per JVM, and builds the template. |
| `none` | Disables the check entirely. Use when every interpolation is wrapped manually or templates are pure literals. |

Any other value fails with an `IllegalStateException` naming the valid values.

See [String Templates](string-templates.md) for setup instructions for the compiler plugin.

:::tip Monitoring
Storm exposes runtime metrics for template compilation, dirty checking, and entity cache behavior through JMX MBeans; see [Metrics](metrics.md). For query and transaction metrics and tracing through your observability stack, add the `storm-micrometer` module (included in the Spring Boot starters).
:::

---

## Per-Entity Configuration

System properties set global defaults. An annotation on an entity changes the behavior for that entity only.

### @DynamicUpdate

Selects the update mode of one entity. In this example the arrival and the departure of a reservation belong together, so an update writes the whole row:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@DynamicUpdate(ENTITY)
data class Reservation(
    @PK val id: Int = 0,
    val room: String,
    val arrival: LocalDate,
    val departure: LocalDate
) : Entity<Int>
```

</TabItem>
<TabItem value="java" label="Java">

```java
@DynamicUpdate(ENTITY)
record Reservation(
    @PK Integer id,
    String room,
    LocalDate arrival,
    LocalDate departure
) implements Entity<Integer> {}
```

</TabItem>
</Tabs>

### Dirty Check Strategy Per Entity

You can also override the dirty check strategy on a per-entity basis. This is useful when the code that updates one entity often rebuilds its fields with equal values, while the rest of your application uses the default instance-based comparison.

```kotlin
@DynamicUpdate(FIELD, dirtyCheck = VALUE)
data class User(
    @PK val id: Int = 0,
    val email: String
) : Entity<Int>
```

---

## Configuration Precedence

Entity-level annotations take the highest precedence, followed by explicit `StormConfig` values, then system properties, and finally built-in defaults:

```
1. @DynamicUpdate annotation on entity class
   ↓ (if not present)
2. StormConfig (explicit value passed to factory)
   ↓ (if not set)
3. System property (-Dstorm.*)
   ↓ (if not set)
4. Built-in default
```

When using the Spring Boot Starter, `StormConfig` is built from `application.yml` properties. Properties not set in YAML fall through to system properties and then to built-in defaults.

---

## Recommended Configurations

The following profiles cover common scenarios. Start with the defaults and adjust only when profiling reveals a specific bottleneck.

### Default (Most Applications)

The built-in defaults work well for most applications. No configuration needed:
- `FIELD` mode writes the columns that changed, and skips the UPDATE when nothing changed
- `INSTANCE` comparison is fast and correct with immutable records/data classes
- `default` cache retention provides reliable dirty checking

### Large Batches with Mixed Changes

For an application that updates many rows at once, where the rows change different columns, one statement for all rows can be faster than a statement for each combination of changed columns:

```bash
java -Dstorm.update.default_mode=ENTITY \
     -jar myapp.jar
```

The setting applies to every entity. To change it for one entity, use `@DynamicUpdate(ENTITY)`.

### Memory-Constrained Bulk Operations

For transactions that load a very large number of entities (bulk migrations, large reports), light cache retention allows the JVM to reclaim cached entities sooner. The trade-off is that dirty checking may encounter cache misses, resulting in full-row updates.

```bash
java -Dstorm.entity_cache.retention=light \
     -jar myapp.jar
```

This reduces memory usage at the cost of less efficient dirty checking.

### Production Hardening

For production environments, enable strict validation and interpolation safety checks. These settings catch configuration issues and potential security problems that should not reach production:

```bash
java -Dstorm.validation.schema_mode=fail -jar myapp.jar
```

- `storm.validation.schema_mode=fail` catches entity-to-schema mismatches at startup rather than at runtime.
- `storm.validation.interpolation_mode` defaults to `fail`, which prevents execution of templates that were not processed by the compiler plugin, protecting against accidental SQL injection. Keep it there; `none` belongs to a build that wraps every interpolation by hand.

In the Spring Boot starter and Ktor plugin, `schema_mode` already defaults to `fail`, so entity-to-schema mismatches abort startup out of the box; relax it to `warn` or `none` while a schema is still evolving.
