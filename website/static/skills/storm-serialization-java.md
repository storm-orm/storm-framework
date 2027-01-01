---
name: storm-serialization-java
description: Serialize Storm entities to JSON for REST APIs with Jackson, including Ref fields. Use for API responses and caching, not for JSON database columns.
---

Help the user serialize Storm entities to JSON for REST APIs using Java.
This is about serializing entities for API responses (Jackson), not about JSON database columns (use /storm-json-java for that).

Ask: whether the types to serialize have `Ref<T>` fields. A projection with a list nearly always has them: its children hold their parent as a `Ref`.

**Detect the project's framework from its build file** (pom.xml or build.gradle.kts): `storm-spring-boot-starter` or `spring-boot-starter` means Spring Boot, neither means standalone. Adapt setup examples to the detected framework.

## When You Need the Storm Module

**Entities and projections without `Ref` fields serialize with plain Jackson.** No Storm module is needed.

**Entities and projections with `Ref<T>` fields require the Storm serialization module.** That includes an `OwnerView` whose pets hold their owner as a `Ref`. A `Ref` can be unloaded (only the FK ID) or loaded (full entity/projection), and Jackson cannot handle this distinction without help.

## Setup

Register `StormModule` on the `ObjectMapper`:
```java
ObjectMapper mapper = new ObjectMapper();
mapper.registerModule(new StormModule());
```

Spring Boot auto-detects Module beans:
```java
@Configuration
public class JacksonConfig {
    @Bean
    public StormModule stormModule() {
        return new StormModule();
    }
}
```

`StormModule` is in `st.orm.jackson`, available in both `storm-jackson2` (Jackson 2.17+, Spring Boot 3.x) and `storm-jackson3` (Jackson 3.0+, Spring Boot 4+). Choose the module that matches your Jackson version.

## Ref Serialization Format

| Ref state | JSON output | Example |
|-----------|-------------|---------|
| Unloaded | Raw primary key | `1` |
| Loaded entity | `{"@entity": {...}}` | `{"@entity": {"id": 1, "name": "Betty"}}` |
| Loaded projection | `{"@id": ..., "@projection": {...}}` | `{"@id": 1, "@projection": {"id": 1, "name": "Betty"}}` |
| Null | `null` | `null` |

The format is fully round-trippable.

## Rules

- **Refs deserialized from JSON are detached by default.** They carry the ID but have no database connection, so calling `fetch()` on one throws `PersistenceException`. Pass the ref itself to `findByRef`, `getByRef` or `findAllByRef`, which read it by its id; never unwrap it into an id to query. Supplying a `RefFactory` to `StormModule` yields attached, fetchable refs instead.
- Equal refs among the values of one read (`readValue`, or one `MappingIterator`) are one instance, as among the rows of a query. Nothing to configure. An entity held directly by another is not shared; hold it by a `Ref` when many rows point at few.
- **Return a projection with a list as it is**: the list is a JSON array, and the `Ref` to the parent is its key: `{"id":3,"pets":[{"id":4,"name":"Jewel","owner":3}]}`. The lists are complete when the query returns, so serializing reads nothing from the database.
- Both Jackson modules (`storm-jackson2`, `storm-jackson3`) provide the same `StormModule` API.
- Jackson supports `java.time` natively via the `jackson-datatype-jsr310` module (included by Spring Boot).
- kotlinx.serialization is Kotlin-only; Java projects use Jackson. For Kotlin projects, see /storm-serialization-kotlin, which prefers kotlinx.serialization.
- **Caching with Spring's cache annotations: back the cache with serialized values, not object references.** For example, Redis with a Jackson-based serializer and `StormModule` registered. Storm's immutable records round-trip losslessly, which is what makes them safe to cache.
