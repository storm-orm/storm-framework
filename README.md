# ST/ORM

[![Maven Central](https://img.shields.io/maven-central/v/st.orm/storm-core.svg)](https://central.sonatype.com/namespace/st.orm)
[![CI](https://github.com/storm-orm/storm-framework/actions/workflows/ci.yml/badge.svg)](https://github.com/storm-orm/storm-framework/actions/workflows/ci.yml)
[![codecov](https://codecov.io/gh/storm-orm/storm-framework/graph/badge.svg)](https://codecov.io/gh/storm-orm/storm-framework)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](https://opensource.org/licenses/Apache-2.0)
[![Docs](https://img.shields.io/badge/docs-orm.st-blue)](https://orm.st)
[![Kotlin 2.0+](https://img.shields.io/badge/Kotlin-2.0%2B-purple)](https://kotlinlang.org/)
[![Java 21+](https://img.shields.io/badge/Java-21%2B-blue)](https://openjdk.org/projects/jdk/21/)

**Storm is the type-safe, SQL-first ORM for Kotlin 2.0+ and Java 21+, built for agentic coding and performance.** Immutable data-class entities, one-line queries checked at compile time, and none of the machinery you fight in traditional ORMs: no proxies, no N+1, no persistence context.

```kotlin
// An entity is a data class. This is the whole mapping.
data class User(
    @PK val id: Int = 0,
    val email: String,
    @FK val city: City,
) : Entity<Int>

// Query nested properties in one line, checked at compile time.
val users = orm.findAll(User_.city.name eq "Sunnyvale")

// Repositories inherit CRUD. Add only the queries that are yours.
interface UserRepository : EntityRepository<User, Int> {
    fun findByCity(name: String) = findAll(User_.city.name eq name)
}
```

<details>
<summary>The same in Java</summary>

```java
// An entity is a record. This is the whole mapping.
record User(
    @PK Integer id,
    String email,
    @FK City city
) implements Entity<Integer> {}

// Query nested properties in one line, checked at compile time.
var users = orm.entity(User.class).findAll(where(User_.city.name, EQUALS, "Sunnyvale"));

// Repositories inherit CRUD. Add only the queries that are yours.
interface UserRepository extends EntityRepository<User, Integer> {
    default List<User> findByCity(String name) {
        return findAll(where(User_.city.name, EQUALS, name));
    }
}
```

</details>

The `city` graph loads in a single query, and `User_` is generated at compile time so a typo is a compile error. What you write is what runs, which is also what makes Storm work so well with coding agents: the entity is the whole model, so the agent has the exact details it needs. Set your agent up with `npx @storm-orm/cli init` ([Agentic Coding](#agentic-coding)).

## Why Storm

Storm draws on decades of ORM experience but starts from a different premise: capture exactly what you want to do in the fewest lines, stay close to SQL, and keep the runtime transparent. Records mirror your schema, queries mirror SQL, and nothing happens that you did not write.

| Traditional ORM pain | Storm |
|----------------------|-------|
| N+1 queries from lazy loading | An entity graph is one statement, and the types you read decide how many a call takes |
| Lazy collections, fetch joins and DTO mapping | A projection maps a read to the entity, with columns by path and with one-to-many and many-to-many relationships, and is checked against the entity at compile time |
| Hidden magic: proxies, implicit flush, cascades | Stateless records, explicit and predictable |
| Entity state confusion: managed, detached, transient | Immutable records, no state to manage |
| Entities tied to a session or context | Stateless records, cached and shared across layers |
| Dirty checking via bytecode manipulation | Dirty checking is free, thanks to immutability |
| Complex mapping configuration | Convention over configuration |
| Runtime query errors | Compile-time, type-safe DSL |
| SQL hidden behind abstraction layers | SQL-first: you stay close to the database |

Storm is built for developers who want the object model and the database model to work in harmony. Custom mappings are there when you need them, but the elegance comes from alignment, not abstraction.

## A Closer Look

Queries compose from the metamodel, and SQL templates are there when you want to write the SQL yourself. Kotlin adds a block DSL with infix operators, coroutines and `Flow` streaming; Java gets the same queries through a fluent builder and `Stream`.

```kotlin
// Block DSL: where, orderBy, joins, pagination.
val users = userRepository.select {
    where(User_.city.name eq "Sunnyvale")
    orderBy(User_.name)
}.resultList

// Stream results as a Flow.
val stream: Flow<User> = orm.entity(User::class).select().resultFlow

// Programmatic transactions, coroutine-friendly.
transaction {
    val city = orm insert City(name = "Sunnyvale", population = 161_884)
    orm insert User(email = "bob@example.com", name = "Bob", city = city)
}
```

<details>
<summary>The same in Java</summary>

```java
// Fluent builder: where, orderBy, joins, pagination.
var users = userRepository.select()
    .where(User_.city.name, EQUALS, "Sunnyvale")
    .orderBy(User_.name)
    .getResultList();

// Stream results; the stream holds the connection until it is closed.
try (Stream<User> stream = userRepository.select().getResultStream()) {
    stream.forEach(System.out::println);
}

// Programmatic transactions.
var bob = transaction(tx -> {
    var city = cities.insertAndFetch(City_.builder().name("Sunnyvale").population(161_884).build());
    return userRepository.insertAndFetch(User_.builder().email("bob@example.com").name("Bob").city(city).build());
});
```

</details>

> **String Templates:** Kotlin and Java each use a Storm compiler plugin that separates SQL text from values at compile time. See [String Templates](docs/string-templates.md) for setup in both languages.

## Quick Start

New to Storm? The fastest path is the **5-minute [Quickstart](https://orm.st/quickstart)**: install, define an entity, run a type-safe query.

### Gradle (recommended)

The Storm Gradle plugin is the whole setup in one block: it imports the BOM, adds the core dependencies, wires the metamodel processor, and adds the Storm compiler plugin for your language. Requires Gradle 8.5+.

```kotlin
plugins {
    kotlin("jvm") version "2.5.0"
    id("st.orm") version "1.17.0"
}
```

On Kotlin 2.2 and newer the plugin applies KSP itself; on Kotlin 2.0 and 2.1, add `id("com.google.devtools.ksp")` with the version paired to your Kotlin line.

For Java, drop the Kotlin plugin:

```kotlin
plugins {
    java
    id("st.orm") version "1.17.0"
}
```

Add a database dialect and any integrations as ordinary dependencies; versions come from the BOM the plugin imports, so you never specify them per module:

```kotlin
dependencies {
    runtimeOnly("st.orm:storm-postgresql")
    implementation("st.orm:storm-kotlin-spring-boot-starter")   // Java: storm-spring-boot-starter
}
```

### Which modules do I need?

Storm is modular; you add only what your stack uses. Versions come from the BOM, so you never specify them per module.

| Your stack              | Add |
|-------------------------|-----|
| **Kotlin** (any)        | `storm-kotlin` + `storm-core` (runtime) + `storm-metamodel-ksp` (ksp) + `storm-compiler-plugin-2.x` |
| **Kotlin + Spring Boot** | `storm-kotlin-spring-boot-starter` |
| **Kotlin + Ktor**       | `storm-kotlin` + `storm-ktor` |
| **Java 21+**            | `storm-java` + `storm-core` (runtime) + `storm-metamodel-processor` + `storm-java-compiler-plugin` |
| **Java + Spring Boot**  | `storm-spring-boot-starter` |
| **+ your database**     | one dialect (runtime): `storm-postgresql`, `storm-mysql`, `storm-mariadb`, `storm-oracle`, `storm-mssqlserver`, `storm-sqlite`, `storm-h2` |
| **+ JSON columns**      | `storm-jackson2`, `storm-jackson3`, or `storm-kotlinx-serialization` |
| **+ metrics & tracing** | `storm-micrometer` (included in the Spring Boot starters) |
| **+ Spring Boot test slice** | `storm-spring-boot-test-autoconfigure` (test scope, `@DataStormTest`) |

See [Installation](https://orm.st/docs/installation) for the full module overview.

### Without the plugin (Maven, or manual Gradle)

Without the Gradle plugin, import the BOM once and add the modules yourself. On Gradle the compiler-plugin variant matches your Kotlin major.minor version (`storm-compiler-plugin-2.0` for Kotlin 2.0.x, `-2.1` for 2.1.x, and so on).

**Maven:**

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>st.orm</groupId>
            <artifactId>storm-bom</artifactId>
            <version>1.17.0</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>
```

**Gradle (Kotlin DSL), Kotlin:**

```kotlin
dependencies {
    implementation(platform("st.orm:storm-bom:1.17.0"))
    implementation("st.orm:storm-kotlin")
    runtimeOnly("st.orm:storm-core")
    ksp("st.orm:storm-metamodel-ksp")
    kotlinCompilerPluginClasspath("st.orm:storm-compiler-plugin-2.0")
}
```

**Gradle (Kotlin DSL), Java:**

```kotlin
dependencies {
    implementation(platform("st.orm:storm-bom:1.17.0"))
    implementation("st.orm:storm-java")
    runtimeOnly("st.orm:storm-core")
    annotationProcessor("st.orm:storm-metamodel-processor")
    annotationProcessor("st.orm:storm-java-compiler-plugin")
}

// The Storm Gradle plugin adds these compiler options for you.
tasks.withType<JavaCompile>().configureEach {
    options.isFork = true
    options.forkOptions.jvmArgs = (options.forkOptions.jvmArgs ?: emptyList()) +
        listOf("api", "code", "parser", "tree", "util")
            .map { "--add-exports=jdk.compiler/com.sun.tools.javac.$it=ALL-UNNAMED" }
}
```

Both paths add the metamodel processor, which generates the `User_` and `City_` classes queries are written against, and the Java path adds the compiler plugin that rewrites `sql(...)` templates, with the [compiler options](docs/string-templates.md#java-setup) it needs. The Gradle plugin does all of that for you. A Java build with Maven puts both on the processor path of `maven-compiler-plugin`: [Installation](docs/installation.md#add-the-core-dependencies) has the full `pom.xml`.

With the BOM imported, add Storm modules without specifying versions.

## Agentic Coding

A coding agent is only as right as what it can read. In Storm the data class is the table, its keys and its relations, every database call is a visible line of code, and the domain model already gives one-line, type-safe queries across relations. There are no proxies and no persistence context, and deferred loading is an explicit call, so the code the agent reads is exactly what runs.

One command sets your agent up:

```bash
npx @storm-orm/cli init    # in your project: rules, skills and schema access
npx @storm-orm/cli demo    # in an empty directory: your agent builds a demo app on Storm
```

It installs Storm's rules and skills for Claude Code, Cursor, GitHub Copilot, Windsurf and Codex. An existing `CLAUDE.md` or rules file keeps its content; Storm adds its own marked block. Optionally it sets up an MCP server that runs on your machine and is read-only: the agent sees your schema, never your credentials, and sees data only if you allow it. The agent then checks its own work with `validateSchema()` and `SqlCapture`.

See [Agentic Coding](docs/ai.md) for the full workflow.

## Examples

Complete, runnable **Storm Movies** applications in Kotlin and Java, each importing the public IMDB dataset and rendered inline at [orm.st/examples](https://orm.st/examples):

| Example | Stack | Repository |
|---------|-------|------------|
| [Kotlin + Ktor](https://orm.st/examples/kotlin-ktor) | Kotlin, Ktor 3, Ktor DI, PostgreSQL | [storm-example-kotlin-ktor](https://github.com/storm-orm/storm-example-kotlin-ktor) |
| [Kotlin + Spring Boot](https://orm.st/examples/kotlin-spring-boot) | Kotlin, Spring Boot 4, PostgreSQL | [storm-example-kotlin-spring-boot-4](https://github.com/storm-orm/storm-example-kotlin-spring-boot-4) |
| [Java + Spring Boot](https://orm.st/examples/java-spring-boot) | Java 21, Spring Boot 4, PostgreSQL | [storm-example-java-spring-boot-4](https://github.com/storm-orm/storm-example-java-spring-boot-4) |
| [Kotlin + Ktor · GraalVM](https://orm.st/examples/kotlin-ktor-graalvm) | Kotlin, Ktor 3, GraalVM native image, PostgreSQL | [storm-example-kotlin-ktor-graalvm](https://github.com/storm-orm/storm-example-kotlin-ktor-graalvm) |
| [Kotlin + Spring Boot · GraalVM](https://orm.st/examples/kotlin-spring-boot-graalvm) | Kotlin, Spring Boot 4, GraalVM native image, PostgreSQL | [storm-example-kotlin-spring-boot-4-graalvm](https://github.com/storm-orm/storm-example-kotlin-spring-boot-4-graalvm) |
| [Java + Spring Boot · GraalVM](https://orm.st/examples/java-spring-boot-graalvm) | Java 21, Spring Boot 4, GraalVM native image, PostgreSQL | [storm-example-java-spring-boot-4-graalvm](https://github.com/storm-orm/storm-example-java-spring-boot-4-graalvm) |

These are applications to read and run. To start a project of your own, begin from a starter template instead: one vertical slice of a working application, around three hundred lines, running on H2 the moment it is cloned.

| Template | Stack | Repository |
|----------|-------|------------|
| [Kotlin + Ktor](https://orm.st/templates/kotlin-ktor) | Kotlin, Ktor 3, H2 or PostgreSQL | [storm-template-kotlin-ktor](https://github.com/storm-orm/storm-template-kotlin-ktor/generate) |
| [Kotlin + Spring Boot](https://orm.st/templates/kotlin-spring-boot) | Kotlin, Spring Boot 4, H2 or PostgreSQL | [storm-template-kotlin-spring-boot](https://github.com/storm-orm/storm-template-kotlin-spring-boot/generate) |
| [Java + Spring Boot](https://orm.st/templates/java-spring-boot) | Java 21, Spring Boot 4, H2 or PostgreSQL | [storm-template-java-spring-boot](https://github.com/storm-orm/storm-template-java-spring-boot/generate) |
| [Java + Spring Boot · Maven](https://orm.st/templates/java-spring-boot-maven) | Java 21, Spring Boot 4, Maven, H2 or PostgreSQL | [storm-template-java-spring-boot-maven](https://github.com/storm-orm/storm-template-java-spring-boot-maven/generate) |

## Documentation

Full documentation is available at [orm.st](https://orm.st).

### Core Concepts

Everything you need to build applications with Storm. Start with Getting Started and work through the topics as needed.

| Topic | Description |
|-------|-------------|
| [Getting Started](docs/getting-started.md) | Installation and first steps (7 min) |
| [Entities](docs/entities.md) | Defining entities, annotations, naming (12 min) |
| [Projections](docs/projections.md) | Map a read to an entity: fewer columns, columns by path, lists of related rows (12 min) |
| [Relationships](docs/relationships.md) | Every kind of foreign key, and how Storm loads them (9 min) |
| [One-to-Many](docs/one-to-many.md) | Parents with lists of their children, and how to design them (6 min) |
| [Many-to-Many](docs/many-to-many.md) | The join entity, its links, and lists that read through it (5 min) |
| [Refs](docs/refs.md) | Deferred loading and optimized references (7 min) |
| [Entity Design](docs/entity-design.md) | Choosing between inlined foreign keys and Refs (9 min) |
| [Repositories](docs/repositories.md) | Repository pattern and custom methods (5 min) |
| [Queries](docs/queries.md) | Select, filter, aggregate, order (8 min) |
| [Metamodel](docs/metamodel.md) | Compile-time type safety (10 min) |
| [Batch & Streaming](docs/batch-streaming.md) | Bulk operations and Flow/Stream (5 min) |
| [Upserts](docs/upserts.md) | Insert-or-update operations (6 min) |
| [Write Sets](docs/write-sets.md) | Dependency-ordered writes of mixed-type entity graphs (7 min) |
| [Polymorphism](docs/polymorphism.md) | Sealed type inheritance strategies (20 min) |
| [Entity Lifecycle](docs/entity-lifecycle.md) | Callbacks for auditing, validation, and logging (8 min) |
| [JSON Support](docs/json.md) | JSON columns and aggregation (6 min) |
| [Transactions](docs/transactions.md) | Transaction management and propagation (22 min) |
| [Spring Integration](docs/spring-integration.md) | Spring Boot Starter and auto-configuration (8 min) |
| [Database Dialects](docs/dialects.md) | Database-specific support (5 min) |
| [Testing](docs/testing.md) | JUnit 5 integration and statement capture (5 min) |
| [Validation](docs/validation.md) | Record and schema validation (5 min) |

### Advanced Topics

Deep dives into Storm's internals. You don't need these to be productive, but they help you understand what happens under the hood and optimize performance.

| Topic | Description |
|-------|-------------|
| [String Templates](docs/string-templates.md) | Compiler plugins for Kotlin and Java templates (5 min) |
| [SQL Templates](docs/sql-templates.md) | Template parameters and query generation (10 min) |
| [Hydration](docs/hydration.md) | Result mapping to records (16 min) |
| [Dirty Checking](docs/dirty-checking.md) | Update modes and change detection (19 min) |
| [Entity Cache](docs/entity-cache.md) | Transaction-scoped caching and identity (10 min) |
| [Configuration](docs/configuration.md) | System properties reference (7 min) |
| [SQL Logging](docs/sql-logging.md) | Statement logging and per-call SQL summaries (6 min) |
| [Metrics](docs/metrics.md) | JMX runtime metrics for monitoring (5 min) |

### Resources

Guides for evaluating Storm and transitioning from other frameworks.

| Topic | Description |
|-------|-------------|
| [Comparison](docs/comparison.md) | Storm vs other frameworks |
| [FAQ](docs/faq.md) | Frequently asked questions |
| [Migration from JPA](docs/migration-from-jpa.md) | Transitioning from JPA/Hibernate |

## Database Support

Storm works with any JDBC-compatible database. Dialect packages provide optimized support for:

[![Oracle](https://img.shields.io/badge/Oracle-F80000?style=for-the-badge&logo=oracle&logoColor=white)](https://www.oracle.com/database/)
[![SQL Server](https://img.shields.io/badge/SQL%20Server-CC2927?style=for-the-badge&logo=microsoftsqlserver&logoColor=white)](https://www.microsoft.com/sql-server)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-336791?style=for-the-badge&logo=postgresql&logoColor=white)](https://www.postgresql.org/)
[![MySQL](https://img.shields.io/badge/MySQL-4479A1?style=for-the-badge&logo=mysql&logoColor=white)](https://www.mysql.com/)
[![MariaDB](https://img.shields.io/badge/MariaDB-003545?style=for-the-badge&logo=mariadb&logoColor=white)](https://mariadb.org/)
[![SQLite](https://img.shields.io/badge/SQLite-003B57?style=for-the-badge&logo=sqlite&logoColor=white)](https://www.sqlite.org/)
[![H2](https://img.shields.io/badge/H2-0000bb?style=for-the-badge&logoColor=white)](https://h2database.com/)

## Requirements

[![Kotlin](https://img.shields.io/badge/Kotlin-2.0%2B-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Java](https://img.shields.io/badge/Java-21%2B-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)](https://openjdk.org/)

Storm targets Kotlin 2.0+ and Java 21+, and runs on JDK 21 or later. See [String Templates](https://orm.st/docs/string-templates) for how SQL templates work in both languages.

## Contributing

We welcome contributions! See [CONTRIBUTING.md](CONTRIBUTING.md) for guidelines, and [PRINCIPLES.md](PRINCIPLES.md) for the ground rules that every change follows.

## Community

Have a question, an idea, or something you built with Storm? Join the conversation in [GitHub Discussions](https://github.com/storm-orm/storm-framework/discussions):

- [Ask a question](https://github.com/storm-orm/storm-framework/discussions/categories/q-a) if you are getting started or stuck.
- [Share an idea](https://github.com/storm-orm/storm-framework/discussions/categories/ideas) for a future release.
- [Show what you built](https://github.com/storm-orm/storm-framework/discussions/categories/show-and-tell).

To get in touch with the engineers behind Storm, for example while evaluating it for your team or project, write to [hello@orm.st](mailto:hello@orm.st). Already using Storm? Tell us what you built, and we will gladly list your company or project on [orm.st](https://orm.st).

If Storm is useful to you, a [star](https://github.com/storm-orm/storm-framework) helps other developers find it.

## License

Storm is released under the [Apache 2.0 License](LICENSE.txt).
