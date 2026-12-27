# String Templates

import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

String templates are the mechanism that makes Storm's SQL template engine injection-safe by design. Rather than concatenating SQL strings (which invites SQL injection), Storm separates SQL fragments from parameter values at compile time. This page explains how string templates work in both Kotlin and Java and how to set them up.

---

## Overview

Storm's SQL template engine accepts a template consisting of **fragments** (the literal SQL parts) and **values** (the interpolated expressions). The engine never concatenates values into SQL text. Instead, values are processed by the template engine: types expand into column lists, metamodel fields resolve to column names, and plain values become parameterized placeholders (`?`). This design makes SQL injection structurally impossible.

Kotlin has string interpolation built in and Java does not. Storm gives both languages the same template model through a compiler plugin per language.

This is the model of Java's own string templates: a template is a value that keeps its text and its values apart, and the library that receives it decides what to do with each value. Storm is designed to take the language feature as it is once Java delivers it. See [Built for Java String Templates](#built-for-java-string-templates).

| | Kotlin | Java |
|---|---|---|
| **Syntax** | `$variable` or `${expression}` in a template lambda | `${expression}` or `+` inside `sql(...)` |
| **Mechanism** | Compiler plugin (wraps interpolations) | Compiler plugin (rewrites `sql(...)` calls) |
| **Plugin artifact** | `storm-compiler-plugin-<kotlin version>` | `storm-java-compiler-plugin` |
| **Module** | `storm-kotlin` | `storm-java` |
| **Requires** | Kotlin 2.0+ | Java 21+ |

---

## Kotlin

### How It Works

Kotlin's string interpolation (`${}`) is a stable language feature. Storm provides a compiler plugin that transforms interpolated expressions inside template lambdas at compile time.

When you write:

```kotlin
orm.query { "SELECT ${User::class} FROM ${User::class} WHERE id = $id" }
```

The compiler plugin detects that the lambda has a `TemplateContext` receiver and automatically wraps each interpolated expression in a `t()` call:

```kotlin
orm.query { "SELECT ${t(User::class)} FROM ${t(User::class)} WHERE id = ${t(id)}" }
```

The `t()` function is the single entry point for all template elements. It handles types (expanding to column lists), metamodel fields (resolving to column names with aliases), and plain values (becoming parameterized placeholders). The compiler plugin inserts these calls so you don't have to.

This transformation happens at compile time and produces identical bytecode to writing `t()` manually. The resulting template is then processed by Storm's SQL template engine, which splits the string on the `t()` boundaries to obtain fragments and values.

### Setup

Add the Storm compiler plugin to your Kotlin compiler configuration. The plugin is published as a separate artifact per Kotlin major.minor version, so that each artifact is compiled against the matching Kotlin compiler API. Choose the artifact that matches the Kotlin version in your project:

| Kotlin version | Artifact ID |
|---|---|
| 2.0.x | `storm-compiler-plugin-2.0` |
| 2.1.x | `storm-compiler-plugin-2.1` |
| 2.2.x | `storm-compiler-plugin-2.2` |
| 2.3.x | `storm-compiler-plugin-2.3` |
| 2.4.x | `storm-compiler-plugin-2.4` |
| 2.5.x | `storm-compiler-plugin-2.5` |

The artifact version matches the Storm version (e.g., `@@STORM_VERSION@@`).

The [Storm Gradle plugin](installation.md#gradle-plugin-recommended) selects and applies the matching variant automatically, so if you apply it you can skip this step. The setup below is for Maven and for Gradle users who configure it explicitly.

<Tabs groupId="build">
<TabItem value="gradle" label="Gradle (Kotlin DSL)" default>

```kotlin
dependencies {
    kotlinCompilerPluginClasspath("st.orm:storm-compiler-plugin-2.0")
}
```

</TabItem>
<TabItem value="maven" label="Maven">

Add the plugin jar as a dependency of `kotlin-maven-plugin`:

```xml
<plugin>
    <groupId>org.jetbrains.kotlin</groupId>
    <artifactId>kotlin-maven-plugin</artifactId>
    <version>${kotlin.version}</version>
    <dependencies>
        <dependency>
            <groupId>st.orm</groupId>
            <artifactId>storm-compiler-plugin-2.0</artifactId>
            <version>${storm.version}</version>
        </dependency>
    </dependencies>
</plugin>
```

</TabItem>
</Tabs>

The plugin activates automatically via service loader once it is on the Kotlin compiler classpath. No additional configuration flags are needed.

### Without the Compiler Plugin

The compiler plugin is optional. Without it, you can still use Storm's template engine by wrapping interpolations in `t()` manually:

```kotlin
orm.query { "SELECT ${t(User::class)} FROM ${t(User::class)} WHERE id = ${t(id)}" }
```

This produces identical behavior. The `t()` function is always available inside template lambdas. The compiler plugin simply automates the wrapping. Storm cannot verify manual wrapping at runtime, so a build without the plugin sets the interpolation safety check described below to `none`.

### Constant Interpolations

Every interpolation yields a bind value, including compile-time constants:

```kotlin
const val DOMAIN = "%@gmail.com"

orm.query { "SELECT ${User::class} FROM ${User::class} WHERE email LIKE ${"%@gmail.com"}" }
orm.query { "SELECT ${User::class} FROM ${User::class} WHERE email LIKE $DOMAIN" }
```

Both templates bind `%@gmail.com` exactly like a runtime value would. The Kotlin compiler folds constant expressions into the template text before the plugin runs; the plugin recovers them from the source and verifies the result against the folded value, so constants keep value semantics. In the rare case that a folded constant cannot be recovered, the plugin reports a compile error naming the expression; wrapping the interpolation in an explicit `t()` call resolves it.

To contribute constant SQL text rather than a bind value, put the text in the template itself or concatenate literals with `+`.

### Interpolation Safety

When a `TemplateBuilder` lambda runs without the compiler plugin, Storm cannot verify that every string interpolation is wrapped in a `t()` or `interpolate()` call: a single unwrapped interpolation concatenates its value directly into the SQL. Explicit `t()` calls do not satisfy the check, because they say nothing about the other interpolations in the same template. The `storm.validation.interpolation_mode` system property controls how Storm handles templates it cannot verify:

| Value | Behavior |
|-------|----------|
| `fail` | Throws an `IllegalStateException` (default). |
| `warn` | Logs a warning, once per JVM, and builds the template. |
| `none` | Disables the check entirely. |

Any other value fails with an `IllegalStateException` naming the valid values.

By default the first template built without the plugin throws, with this message:

```
java.lang.IllegalStateException: TemplateBuilder lambda executed without the Storm compiler plugin.
Storm cannot verify that every string interpolation is wrapped in a t() or interpolate() call; an
unwrapped interpolation concatenates its value directly into the SQL, risking SQL injection. Add
storm-compiler-plugin-<Kotlin major.minor> to the Kotlin compiler (the Storm Gradle plugin adds it),
or, when every interpolation is wrapped by hand, set -Dstorm.validation.interpolation_mode=none.
See https://orm.st/string-templates for setup instructions.
```

A build that is missing the compiler plugin fails on its first template, in development or in a test, instead of running templates whose values may be concatenated into the SQL.

**Configuring the mode:**

```bash
# Every interpolation is wrapped with t() by hand
java -Dstorm.validation.interpolation_mode=none -jar myapp.jar

# Log the missing plugin once and run the templates
java -Dstorm.validation.interpolation_mode=warn -jar myapp.jar
```

See [Configuration](configuration.md#interpolation-safety) for details and recommended production settings.

### Template Functions

Inside a template lambda, the `TemplateContext` receiver provides several functions for controlling how expressions are interpreted. With the compiler plugin, these functions are passed through `t()` automatically:

```kotlin
// Type reference (expands to column list in SELECT, table with joins in FROM)
orm.query { "SELECT ${User::class} FROM ${User::class}" }

// Metamodel column reference (resolves to column name with alias)
orm.query { "SELECT ${User::class} FROM ${User::class} WHERE ${User_.email} = $email" }

// Explicit column reference
orm.query { "SELECT ${User::class} FROM ${User::class} ORDER BY ${column(User_.email)}" }

// Table reference without auto-join
orm.query { "FROM ${from(User::class, autoJoin = false)} JOIN ${table(City::class)} ON ..." }

// Raw SQL (use with caution, bypasses parameterization)
orm.query { "SELECT ${User::class} FROM ${User::class} WHERE ${unsafe("name = 'Alice'")}" }
```

### Templates as Values

Most of the API takes the template lambda itself. `sql { }` gives the template as a value, a `Template`, that can be stored, passed on and reused:

```kotlin
import st.orm.template.Templates.sql

val active: Template = sql { "${User_.active} = ${true}" }

users.select().where(active).resultList
```

A template used inside another template becomes part of it. The text is joined and the bind values keep their order, so statements are composed from parts without string concatenation:

```kotlin
val adults = sql { "${User_.birthDate} <= $cutoff" }

orm.query { "SELECT ${User::class} FROM ${User::class} WHERE $active AND $adults" }

// Wrapping a query in an outer statement.
val ids = sql { "SELECT ${User_.id} FROM ${User::class} WHERE $active" }
orm.query { "SELECT COUNT(*) FROM ($ids) t" }
```

### Fallback: Manual t() Wrapping

If the compiler plugin is not available, you can wrap interpolations in `t()` manually. The compiler plugin detects existing `t()` and `interpolate()` calls and leaves them unchanged, so mixing both styles in the same project is safe:

```kotlin
orm.query { "SELECT ${t(User::class)} FROM ${t(User::class)} WHERE id = ${t(id)}" }
```

Manual `t()` calls cannot be verified at runtime, so templates built without the compiler plugin are refused by the [interpolation safety check](#interpolation-safety) by default. If you wrap every interpolation manually, or use pure literal templates without any interpolations, disable the check with the JVM system property:

```bash
-Dstorm.validation.interpolation_mode=none
```

---

## Java

### How It Works

Java has no string interpolation, so Storm provides one entry point for templates: `Templates.sql(...)`. A string literal in its argument is SQL text, and a `${expression}` hole in that text is a value.

```java
import static st.orm.template.Templates.sql;

List<User> users = orm.query(sql("""
        SELECT ${User.class}
        FROM ${User.class}
        WHERE ${User_.email} = ${email}"""))
    .getResultList(User.class);
```

Storm's Java compiler plugin rewrites every `sql(...)` call when the file is compiled. It splits the literal at its holes, so the SQL text and the values reach Storm apart and a value is never part of the text.

The rewrite happens before the compiler resolves names, so the expression in a hole is compiled like any other Java expression. It can be a variable, a method call or a metamodel path, and a typo in it is a normal compile error that points into the string:

```
UserRepository.java:42: error: cannot find symbol
        WHERE ${User_.email} = ${emial}"""))
                                 ^
  symbol:   variable emial
```

### Built for Java String Templates

Java previewed string templates in JDK 21 and 22 ([JEP 430](https://openjdk.org/jeps/430), [JEP 459](https://openjdk.org/jeps/459)) and withdrew the feature to redesign it. Storm's template engine was written for that feature and follows its design philosophy point by point. `sql(...)` is how a template is written until the language has a syntax for it.

| String templates | Storm |
|---|---|
| A template is not a string. It is a value that holds the literal text as fragments and the results of the embedded expressions as values. | A `Template` holds exactly that, with one more fragment than values. Both stay inside Storm; application code passes the template on and does not take it apart. |
| Nothing is interpolated implicitly. The library that receives the template combines the two, and it can validate and transform every value on the way. | The template engine receives fragments and values apart. A type expands to its columns, a metamodel field resolves to its column, and every other value becomes a bind variable. |
| The result does not have to be a string. | A template becomes a prepared statement with bind variables, never a concatenated SQL string. |
| An embedded expression is an ordinary Java expression that the compiler resolves and type-checks. Expressions are evaluated once, from left to right. | A hole and an operand of `+` are compiled as ordinary Java expressions and are evaluated once, in the order they are written. |
| Safety follows from the structure of the template and not from the care of the developer. | There is no way to write a value into the SQL text of `sql(...)`. Text that should bypass this is marked with `unsafe(...)`. |

**Why `${` and not `\{`.** The Java language designers chose `\{expression}` for string templates, and Storm fully supports that choice. `\{` is not valid in a string today, so it can never change the meaning of an existing string, and it shows at a glance that the text is a template. `${`, on the other hand, is ordinary text that existing strings already contain. Storm's `${` is not a preference over `\{`. It follows from having to compile on the Java versions that exist: without string templates, the compiler rejects `\{` as an illegal escape sequence before a compiler plugin gets to see the file, so `${` is the form that works on every supported Java version. The cost of that is visible in `sql(...)` itself, which needs `\\${` to write a literal `${`.

String templates are the feature Storm's Java API is ultimately meant for. `sql(...)` is the closest form that today's Java allows, not a replacement for it.

Because the model is the same, the language feature needs no new concepts in Storm. When Java delivers string templates, Storm accepts the language's template value wherever it accepts a `Template` today, and passes its fragments and values to the same engine. Template elements such as `from(...)`, `table(...)` and `unsafe(...)`, the SQL that is generated and the values that are bound stay as they are. A template then moves from `sql(...)` to the language syntax by rewriting how it is written, and nothing else:

```java
// Today.
orm.query(sql("SELECT ${User.class} FROM ${User.class} WHERE ${User_.email} = ${email}"));

// With the syntax of the JDK 21 preview. The final syntax can differ; the fragments and values do not.
orm.query(RAW."SELECT \{User.class} FROM \{User.class} WHERE \{User_.email} = \{email}");
```

`sql(...)` and the compiler plugin keep working next to the language feature, so a code base can move one template at a time.

### Holes and Concatenation

A template can also be built with `+`. Every operand that is not a string literal is a value, exactly like a hole:

```java
// A hole takes any Java expression.
orm.query(sql("""
        SELECT ${User.class}
        FROM ${User.class}
        WHERE ${User_.birthDate} < ${LocalDate.now().minusYears(18)}"""));

// Operands of + that are not string literals are values.
users.select()
    .where(sql(User_.email + " = " + email))
    .getResultList();

// Both forms mix in one template.
users.select()
    .where(sql(User_.city.name + " = ${city} AND " + User_.active + " = ${true}"))
    .getResultList();
```

The rules inside `sql(...)`:

| Written | Meaning |
|---|---|
| A string literal | SQL text. It may contain `${expression}` holes. |
| `${expression}` in a literal | A value. |
| Any other operand of `+` | A value. |
| A parenthesized operand | One value: `"... LIKE " + ("%" + name + "%")` binds a single string. |
| `\\${` in a literal | The two characters `${`, as text. |

Three consequences are worth knowing:

- **A string literal is always SQL text.** In `sql("name = " + "Alice")` the name ends up in the SQL. A literal that is meant as a value goes in a hole, `sql("name = ${\"Alice\"}")`, or in parentheses, `sql("name = " + ("Alice"))`.
- **`+` always joins parts of the template.** The plugin rewrites the call before types are known, so `sql("LIMIT " + limit + 1)` binds `limit` and `1` as two values. Arithmetic on a value is parenthesized: `sql("LIMIT " + (limit + 1))`.
- **A template needs at least one string literal.** `sql(text)` with only a variable is a compile error, because the variable would be bound as a value instead of being read as SQL.

A `sql(...)` call returns a `Template`, which can be stored, passed on and reused. A template used inside another template becomes part of it. The text is joined and the bind values keep their order, so statements are composed from parts without string concatenation:

```java
Template active = sql(User_.active + " = ${true}");
Template adults = sql(User_.birthDate + " <= " + cutoff);

orm.query(sql("SELECT ${User.class} FROM ${User.class} WHERE ${active} AND " + adults));

// Wrapping a query in an outer statement.
Template ids = sql("SELECT ${User_.id} FROM ${User.class} WHERE ${active}");
orm.query(sql("SELECT COUNT(*) FROM (${ids}) t"));
```

As a derived table with an alias, a template goes through `from(...)`:

```java
orm.query(sql("""
        SELECT x.name
        FROM ${from(sql("SELECT ${User_.name} FROM ${User.class} WHERE ${User_.active} = ${true}"), "x")}"""));
```

### Choosing Between Holes and `+`

Both forms produce the same template. They differ in what the IDE sees:

- A hole keeps a text block intact, which reads best for a statement of several lines.
- An operand of `+` is ordinary Java. The IDE completes it, counts it as a usage and keeps its import.

An IDE reads a string literal as text, and so does a code formatter. Neither completes or follows a name inside a hole, and a class or static member that is referenced only from holes is not seen as used. Import cleanup, in the IDE or as a formatter step that removes unused imports, then removes its import, and the compiler reports the missing name at the hole. Writing such a value as an operand of `+` avoids that.

### Java Setup

The [Storm Gradle plugin](installation.md#gradle-plugin-recommended) sets all of this up, so if you apply it you can skip this step. The setup below is for Maven and for Gradle users who configure it explicitly.

The plugin goes on the annotation processor path, where the compiler starts it without further options. It rewrites calls through the compiler's syntax tree, which the JVM that runs the compiler has to export with five `--add-exports` options.

<Tabs groupId="build">
<TabItem value="gradle" label="Gradle (Kotlin DSL)" default>

```kotlin
dependencies {
    annotationProcessor("st.orm:storm-java-compiler-plugin")
}

tasks.withType<JavaCompile>().configureEach {
    options.isFork = true
    options.forkOptions.jvmArgs = (options.forkOptions.jvmArgs ?: emptyList()) +
        listOf("api", "code", "parser", "tree", "util")
            .map { "--add-exports=jdk.compiler/com.sun.tools.javac.$it=ALL-UNNAMED" }
}
```

</TabItem>
<TabItem value="maven" label="Maven">

Add the plugin to the compiler's processor path, next to the metamodel processor, run the compiler in its own JVM and pass the exports to it:

```xml
<plugin>
    <groupId>org.apache.maven.plugins</groupId>
    <artifactId>maven-compiler-plugin</artifactId>
    <configuration>
        <annotationProcessorPaths>
            <path>
                <groupId>st.orm</groupId>
                <artifactId>storm-metamodel-processor</artifactId>
            </path>
            <path>
                <groupId>st.orm</groupId>
                <artifactId>storm-java-compiler-plugin</artifactId>
            </path>
        </annotationProcessorPaths>
        <fork>true</fork>
        <compilerArgs>
            <arg>-J--add-exports=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED</arg>
            <arg>-J--add-exports=jdk.compiler/com.sun.tools.javac.code=ALL-UNNAMED</arg>
            <arg>-J--add-exports=jdk.compiler/com.sun.tools.javac.parser=ALL-UNNAMED</arg>
            <arg>-J--add-exports=jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED</arg>
            <arg>-J--add-exports=jdk.compiler/com.sun.tools.javac.util=ALL-UNNAMED</arg>
        </compilerArgs>
    </configuration>
</plugin>
```

With the [BOM](installation.md#add-the-bom) imported, the two paths need no version (`maven-compiler-plugin` 3.12 or later). A build that keeps the compiler inside the Maven JVM puts the same five options, without the `-J` prefix, in `.mvn/jvm.config` instead.

</TabItem>
</Tabs>

The exports are needed only by the JVM that compiles. The application itself runs without them.

An IDE that compiles with its own compiler process needs the same options on that process. When they are missing, the build fails at the first `sql(...)` call with an error that lists them. A file that does not call `sql(...)` compiles without the exports.

The plugin runs next to other annotation processors on the same processor path, such as the metamodel processor and [Lombok](https://projectlombok.org/). A method that another processor generates can be called inside a hole like any other method.

### Without the Plugin

A build that cannot run the plugin, such as one that compiles with another compiler than `javac`, passes the SQL text and the values separately to `Templates.template(...)`. A NUL character, written `\0`, marks the place of each value, in order:

```java
orm.query(template("""
        SELECT \0
        FROM \0
        WHERE \0 = \0""", User.class, User.class, User_.email, email));
```

Every value is handled exactly as a hole is: types expand, metamodel columns resolve, and plain values are bound. The number of values must match the number of `\0` marks, or the call throws. The text is taken as it is, so do not build it from values.

A `sql(...)` call that the plugin did not rewrite cannot tell SQL text from a concatenated value. It throws when it is reached, instead of running SQL built from concatenated values:

```
java.lang.IllegalStateException: Templates.sql(...) was compiled without the Storm compiler plugin,
so its SQL text cannot be told apart from concatenated values. Add storm-java-compiler-plugin to the
annotation processor path, or write the template as Templates.template("... \0 ...", values)
with a \0 for each value. See https://orm.st/string-templates for setup instructions.
```

### Template Elements

Java uses the same template elements as Kotlin:

```java
// Type reference (expands to column list in SELECT, table with joins in FROM)
orm.query(sql("SELECT ${User.class} FROM ${User.class}"));

// Metamodel column reference (resolves to column name with alias)
orm.query(sql("SELECT ${User.class} FROM ${User.class} WHERE ${User_.email} = ${email}"));

// Explicit column and table references
orm.query(sql("FROM ${from(User.class, false)} JOIN ${table(City.class)} ON ..."));

// Raw SQL (use with caution, bypasses parameterization)
orm.query(sql("SELECT ${User.class} FROM ${User.class} WHERE " + unsafe("name = 'Alice'")));
```

---

## What the Compiler Checks

Both compiler plugins read the SQL text of a template and report a mistake where it is written, with the same message in Kotlin and in Java.

In every template, a bound value inside a SQL string literal is an error. A bound value becomes a `?`, and between quotes that is ordinary text, so the value would never reach the statement. The value goes in without quotes, and a pattern is built in the expression:

```kotlin
orm.query { "SELECT ${User::class} FROM ${User::class} WHERE ${User_.name} LIKE '%$name%'" }    // Error.
orm.query { "SELECT ${User::class} FROM ${User::class} WHERE ${User_.name} LIKE ${"%$name%"}" }
```

A template passed directly to `query` is a complete statement, so the plugins also report what it leaves open: a parenthesis without its match, a quote that is not closed and a block comment that is not closed.

```
UserRepository.java:43: error: This parenthesis is not closed in the SQL statement.
        WHERE (${User_.email} = ${email}
              ^
```

The compiler does not know which database a template is written for, so it reports only what is wrong on all of them. It leaves out what it cannot be sure of:

- A part of a statement, such as the template of `where`, may open a parenthesis that another part closes. Only a value inside quotes is reported there.
- A template used as a value, a template element such as `unsafe(...)` and a query builder can add SQL text of their own, and a value typed as `Any` or `Object` can be any of them. Such a value is not reported inside quotes, and a statement with one is not checked for what it leaves open. Any other value, such as a date or a byte array, adds no text and does not stand in the way of the check.
- A table or a column, such as `${User::class}` or `${User_.name}`, is not bound: it writes its name. It is not reported inside quotes.

Whether the tables, columns and types exist is checked against the database: `validateSchema()` compares the entities with the schema, and a test that runs the query checks the statement itself. See [Validation](validation.md) and [Testing](testing.md).

## Comparison

Both approaches achieve the same goal: structurally safe SQL templates with compile-time separation of fragments and values. The difference is in how they get there.

| Aspect | Kotlin | Java |
|--------|--------|------|
| **Template** | Lambda: `{ "..." }` | Call: `sql("...")` |
| **Values** | `${expression}` | `${expression}`, or operands of `+` |
| **Compiler plugin** | Wraps each interpolation in `t()` | Rewrites the call into fragments and values |
| **Without the plugin** | Configurable check: warn, fail or none | The call throws |
| **Multiline** | Triple-quoted strings (`"""..."""`) | Text blocks (`"""..."""`) |
| **Template functions** | `column()`, `table()`, `from()`, `unsafe()` | Same functions available |

Both languages support all Storm template features: type expansion, metamodel column references, auto-join generation, subqueries, and raw SQL injection via `unsafe()`.
