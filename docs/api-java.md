---
title: Java API Reference
---

# Java API Reference

Storm's Java API is organized into a set of focused modules. Each module has a specific role, from the core ORM engine to Spring Boot auto-configuration. This page provides an overview of the module structure and links to detailed documentation for each concept.

## Module Overview

### storm-java

The main Java API module. It provides the `ORMTemplate` entry point, repository interfaces, SQL templates written with `sql(...)`, and the type-safe query DSL. This is the primary dependency for Java applications.

```xml
<dependency>
    <groupId>st.orm</groupId>
    <artifactId>storm-java</artifactId>
    <version>@@STORM_VERSION@@</version>
</dependency>
```

**SQL templates:** A template is written inside `Templates.sql(...)`, with `${expression}` holes or `+` for its values. The Storm compiler plugin, `storm-java-compiler-plugin`, rewrites each call at compile time so that no value is concatenated into the SQL. The template model is that of Java's string templates, so Storm takes the language feature as it is once Java delivers it; see [Built for Java String Templates](string-templates.md#built-for-java-string-templates). See [String Templates](string-templates.md#java) for the rules and the setup.

### storm-spring

Spring Framework integration for Java. Provides `RepositoryBeanFactoryPostProcessor` for repository auto-discovery and injection, plus transaction integration. Add this module when you use Spring Framework without Spring Boot.

```xml
<dependency>
    <groupId>st.orm</groupId>
    <artifactId>storm-spring</artifactId>
    <version>@@STORM_VERSION@@</version>
</dependency>
```

See [Spring Integration](spring-integration.md) for configuration details.

### storm-spring-boot-starter

Spring Boot auto-configuration for Java. Automatically creates an `ORMTemplate` bean from the `DataSource`, discovers repositories, and binds `storm.*` properties from `application.yml`. This is the recommended dependency for Spring Boot applications.

```xml
<dependency>
    <groupId>st.orm</groupId>
    <artifactId>storm-spring-boot-starter</artifactId>
    <version>@@STORM_VERSION@@</version>
</dependency>
```

See [Spring Integration: Spring Boot Starter](spring-integration.md#spring-boot-starter) for what the starter provides and how to override its defaults.

## Key Classes

| Class | Description | Guide |
|-------|-------------|-------|
| `ORMTemplate` | The central entry point. Create with `ORMTemplate.of(dataSource)`. Provides access to entity/projection repositories and the SQL template query engine. | [Getting Started](getting-started.md) |
| `EntityRepository<E, ID>` | Type-safe repository interface for CRUD operations on entities. Extend this interface and add custom query methods with default method bodies. | [Repositories](repositories.md) |
| `ProjectionRepository<P, ID>` | Read-only repository for projections. Extend this interface to add your own queries, as with an entity repository. | [Projections](projections.md) |
| `Entity<ID>` | Marker interface for entity records. Implement this on your Java records to enable repository operations. | [Entities](entities.md) |
| `Projection<ID>` | Marker interface for projection records. | [Projections](projections.md) |
| `@ProjectionOf(Owner.class)` | Declares a projection of an entity: its mapping comes from the entity, and it can hold lists of related rows. | [Projection of an Entity](projections.md#projection-of-an-entity) |
| `@Projected("owner.lastName")` | Names the path a component of a projection reads, where that is not the component of the same name. On a list it names the foreign key to follow, the entity whose rows connect the list (`through`), and whether the list is read with its parents (`joined`). | [Columns of Other Tables](projections.md#columns-of-other-tables) |
| `StormConfig` | Immutable configuration holder. Pass to `ORMTemplate.of()` to override defaults. | [Configuration](configuration.md) |

## Metamodel Generation

The `storm-metamodel-processor` annotation processor generates type-safe metamodel classes (e.g., `User_`) at compile time. These classes provide static references to entity fields for use in the query DSL, enabling compile-time checked queries.

```xml
<plugin>
    <groupId>org.apache.maven.plugins</groupId>
    <artifactId>maven-compiler-plugin</artifactId>
    <configuration>
        <annotationProcessorPaths>
            <path>
                <groupId>st.orm</groupId>
                <artifactId>storm-metamodel-processor</artifactId>
                <version>@@STORM_VERSION@@</version>
            </path>
        </annotationProcessorPaths>
    </configuration>
</plugin>
```

See [Metamodel](metamodel.md) for setup and usage, and [Installation](installation.md#add-the-core-dependencies) for the full Maven and Gradle configuration.

## Differences from the Kotlin API

The Java and Kotlin APIs offer the same capabilities, and a page with Kotlin and Java tabs shows each language's form. Where the forms differ, the difference is deliberate:

| | Kotlin | Java |
|---|---|---|
| Predicate as a value | `User_.city eq city`, combined with `and` / `or` | `Predicates.where(User_.city, EQUALS, city)`, combined with `.and()` / `.or()` |
| Predicate inside a query | `whereBuilder { ... }` | `where(it -> it.where(...))` |
| Condition on a path | An infix function per operator: `User_.city eq city`, `User_.id inList ids` | The operator as an argument: `where(User_.city, EQUALS, city)`, `where(User_.id, IN, ids)` |
| Custom operator | `User_.name.compare(SOUNDS_LIKE, name)` | `where(User_.name, SOUNDS_LIKE, name)` |
| Assign `NULL` in an update | `set(field, null)` | `setNull(field)`; `set(field, null)` is ambiguous between the overloads |
| Lazy results | `Flow`, closed when it completes | `Stream`, closed by the caller with try-with-resources |
| Fetching writes from a stream | `insertAndFetch(Flow)` returns a `Flow` | `insertAndFetch(Stream)` returns a `List` |
| Transactions | `transaction { }`, with named arguments; also in coroutines | `transaction(tx -> { ... })`, with a `TransactionOptions` record |
| Global transaction defaults | `setGlobalTransactionOptions(isolation = ...)` | `setGlobalTransactionOptions(TransactionOptions.defaults().withIsolation(...))` |
| A template | a lambda, `{ "... $value" }`, or `sql { }` as a value | `sql("... ${value}")` |
| Without the compiler plugin | `t(value)` in the lambda; `storm.validation.interpolation_mode` decides | `template("... \0", value)`; `sql(...)` throws |
| Copying a record | `copy(...)` | The generated builder, `User_.builder(user)` |

A Java `Stream` is not a `Flow`: nothing collects it for the caller, so a write that ran only when its result stream is read could be lost. The stream forms of the fetching writes therefore write their input batch by batch and return a list. See [Batch Processing and Streaming](batch-streaming.md).

Some Kotlin features rest on the language and have no Java counterpart: suspend functions and coroutine-aware transactions, reified type parameters such as `orm.findAll<User>()`, the `select { }` block form, and the [Ktor integration](ktor-integration.md). The Java tab of a page shows the Java way to the same result.

## Javadoc

The aggregated Javadoc covers all Java modules in the Storm framework:

[Browse the Javadoc](pathname:///api/java/storm.foundation/st/orm/package-summary.html)
