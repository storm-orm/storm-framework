# GraalVM Native Images

Storm applications compile to GraalVM native images out of the box. The framework ships its own
reachability metadata and registers your entities and repositories automatically, so a Storm data
layer needs no reflection configuration, no tracing agent runs, and no hand-written hints.

A native image of the [example movie browser](https://github.com/storm-orm/storm-example-kotlin-spring-boot-4-graalvm)
starts in about a quarter of a second, including the Flyway migration check, the Hikari pool, and
Storm validating every entity against the live database schema.

## Why Storm fits a native image

GraalVM's closed-world analysis is hostile to classic ORMs: runtime bytecode generation,
lazy-loading entity proxies, and reflective entity construction all need extensive metadata, or
simply do not work. Storm avoids those mechanisms by design:

- **Entities are immutable data classes and records.** There are no runtime-generated entity
  proxies and no persistence context weaving.
- **Rows are constructed without reflection.** The metamodel processor generates an instantiator
  per entity at compile time. In a native image these are ordinary compiled classes.
- **Queries are built against the compile-time metamodel**, so query construction needs no runtime
  introspection either.

What little reflection remains, such as the one-time model introspection at startup, is covered by
metadata Storm provides itself. That includes the permitted subclasses of a sealed entity and of a
polymorphic foreign key's target, which Storm reads to tell the hierarchy's kinds apart.

## How registration works

Storm's metamodel processor already writes a type index to `META-INF/storm/` at compile time. The
native-image support builds on that same index, so it covers exactly the entities, projections,
converters, and repositories of your application without configuration:

- **Spring Boot**: storm-spring contributes Spring AOT hints (registered through `aot.factories`)
  during `processAot`. Repository scanning registers AOT-compatible bean definitions, so scanned
  repositories work in a native image unchanged.
- **Ktor and plain JVM applications**: storm-core ships a GraalVM feature that activates through
  the jar's `native-image.properties` whenever storm-core is on the image classpath. During the
  image build it reports what it registered:

```text
Storm: registered 11 data types, 2 query result types, 0 entity callbacks, 0 converters, and 11 repositories (11 as generated classes) from the type index.
```

Both paths register the same set of types: every Data type with its constructors, accessors, and
generated metamodel companions, compound primary keys and inline components reached through
constructor signatures, the types of `@Json` columns with their kotlinx.serialization companions
and serializers, entity callbacks, and every repository interface.

On GraalVM for JDK 24 and up, the feature writes the class Storm uses for each repository interface during the build, as `repository()` does on the JVM (see [Custom Repositories](repositories.md#custom-repositories)). Each method calls the built-in repository or the interface's own method body directly, so the image keeps only the methods the application calls and registers only each class's constructor for reflection, where a proxy keeps and registers every method of the interface and of `EntityRepository`. On an older GraalVM, each repository is a JDK proxy, registered with its methods, and the build output reports no generated classes.

### Build memory and optimization level

A proxy reaches a repository's methods through reflection, which the image's compiler cannot see through, so every method body is compiled on its own. The generated classes are plain calls, so the compiler may inline repository code into its callers, including the calls one method body makes to another. That makes the code faster, and the image smaller, since the proxies are gone. It can also make the build hold more at once while it compiles and lays out methods, most of all at `-O2` on Oracle GraalVM, whose inliner goes further than the Community Edition's.

On a builder whose memory the build comes close to filling, build with `-Os`: it optimizes for size, inlines far less, and builds a smaller image with less memory than `-O2`. Where the builder has memory to spare, `-O2` keeps the extra inlining and the speed that comes with it.

A record outside the entity graph that a query constructs, such as the result row of a custom
`select`, is registered when it carries `@GenerateMetamodel`, which also gives it an instantiator
so the row is built without reflection; see [the metamodel page](metamodel.md#generatemetamodel-annotation).
A result record without the annotation is constructed reflectively and needs an entry of its own.

Where Kotlin is on the classpath, both paths also register the standard library's collection
classes, such as the `EmptySet` behind `emptySet()`: a `@Json` value holding one reaches Jackson's
Kotlin module, which introspects the class through Kotlin reflection.

## Spring Boot

Add the GraalVM build plugin next to the Storm plugin and compile:

```kotlin
plugins {
    id("org.springframework.boot") version "4.1.0"
    id("org.graalvm.buildtools.native") version "0.11.1"
    id("st.orm") version "@@STORM_VERSION@@"
}
```

```bash
GRAALVM_HOME=/path/to/graalvm ./gradlew nativeCompile
./build/native/nativeCompile/your-app
```

Spring Boot 4 writes its AOT metadata in the consolidated `reachability-metadata.json` format,
which requires GraalVM for JDK 23 or newer.

The [Kotlin + Spring Boot 4 example](https://github.com/storm-orm/storm-example-kotlin-spring-boot-4-graalvm)
is the complete movie browser compiled this way: repository scanning, suspend transactions, the
full Thymeleaf UI, and the streaming dataset import all run natively, verified by the project's
Playwright test suite against the native binary. The
[Java + Spring Boot 4 example](https://github.com/storm-orm/storm-example-java-spring-boot-4-graalvm)
is the same application written in Java.

## Ktor

The same application code runs natively on Ktor; Storm's GraalVM feature takes the place of the
Spring AOT hints, and the Ktor plugin's repository auto-registration reads the same type index at
runtime. Two Ktor-specific notes, both unrelated to Storm:

- Use the CIO engine; it is Ktor's recommended engine for native images.
- Native images cannot scan the classpath, so hand Flyway its migration files through a
  `ResourceProvider` instead of relying on location scanning.

The [Kotlin + Ktor example](https://github.com/storm-orm/storm-example-kotlin-ktor-graalvm) shows
both, along with the small amount of application-level metadata a Ktor native image needs for the
web stack itself (the `EngineMain` module reference, template-facing types, and the ktor-network
socket classes).

## What remains application-level

Storm covers the data layer: entities, projections, the result records annotated
`@GenerateMetamodel`, and the types of `@Json` columns. Your application's own stack keeps its
usual native-image requirements: template engines evaluate expressions reflectively against your
view models, JSON serialization resolves serializers for your response types, and libraries without
shipped metadata may need an entry or two. Jackson, for example, resolves the element type of a
`List<T>` component through the array class `T[]`, which a native image holds only when it is
registered. The example projects keep all of this in one commented metadata directory, small enough
to read in a minute:

- [Spring Boot example metadata, Kotlin](https://github.com/storm-orm/storm-example-kotlin-spring-boot-4-graalvm/blob/main/src/main/kotlin/st/orm/demo/imdb/ApplicationRuntimeHints.kt)
- [Spring Boot example metadata, Java](https://github.com/storm-orm/storm-example-java-spring-boot-4-graalvm/blob/main/src/main/java/st/orm/demo/imdb/ApplicationRuntimeHints.java)
- [Ktor example metadata](https://github.com/storm-orm/storm-example-kotlin-ktor-graalvm/tree/main/src/main/resources/META-INF/native-image)

## What you get

Both examples compile to a self-contained native binary that starts in a fraction of a second,
with no JVM and no warmup, and both are verified by their Playwright interface suites running
against the native binaries. A batch import can even finish faster natively than on the JVM: a
one-shot job never runs long enough to earn back the JIT warmup it would need to catch up.
