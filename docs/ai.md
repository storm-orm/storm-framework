# Agentic Coding

import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

Storm is built for agentic coding. A coding agent is only as right as what it can read, and in Storm every detail lives in the model: your data classes define the tables, keys and relations, and the queries follow from them. Underneath is a thin layer over JDBC, so nothing sits between the model and the database.

- **What you see is what runs.** No proxies, no persistence context, no flush, and deferred loading is an explicit call. An entity is a value, and every database call is a visible line of code.
- **All in one place.** One data class is the table, its keys and its relations. There is no second table definition beside it and no session state deciding at runtime what a field holds. The agent reads one file and has the full picture.
- **Queries come from the domain.** The entities already give one-line, type-safe queries across relations, with the whole entity graph loaded in one statement. There is less for the agent to write, and fewer joins and mappings to get wrong.

Good for your agent, good for you: the same properties that make Storm code easy to generate correctly make it easy to review. On top of that, Storm gives the agent its conventions (rules and skills), your schema (a local, read-only MCP server), and a way to check its own work (`validateSchema()` and `SqlCapture`).

:::info You stay in control
`ORMTemplate.validateSchema()` validates that entities match the database. `SqlCapture` validates that queries match the intent. `@StormTest` runs both checks in an isolated in-memory database before anything reaches production. The agent generates code, then Storm verifies it.
:::

---

## Quick Setup

Run the Storm CLI from the root of your project. Nothing to install first:

```bash
npx @storm-orm/cli init
```

Starting from an empty directory instead? `demo` creates a Kotlin project and installs a skill that guides your agent to build a small web application on Storm, using the public IMDB dataset:

```bash
npx @storm-orm/cli demo
```

If you will use the CLI again, for `storm update` (refresh rules and skills), `storm db` (manage database connections) or `storm mcp` (manage a project's MCP servers), install it globally:

```bash
npm install -g @storm-orm/cli
storm init
```

The interactive setup walks you through three steps:

### 1. Select AI tools

Choose which AI coding tools you use. Storm configures each one with rules, skills, and (optionally) a database-aware MCP server. You can select multiple tools if your team uses different editors. Storm currently supports Claude Code, Cursor, GitHub Copilot, Windsurf, and Codex. Each tool stores its configuration in a different location, but the content is the same: Storm's conventions, entity rules, query patterns, and verification guidelines. See [AI Tools Reference](ai-reference.md) for the full list of configuration locations.

### 2. Rules and skills

For each selected tool, Storm installs two types of AI context:

**Rules** are a project-level configuration file that is always loaded by the AI tool. When the file already exists (an existing `CLAUDE.md`, for example), its content is kept: Storm adds its rules as a marked block, and later runs replace only that block. They contain Storm's key patterns, naming conventions, and critical constraints (immutable QueryBuilder, no collection fields on entities, `Ref<T>` for circular references, etc.). The rules ensure the AI follows Storm's conventions in every interaction, without you having to repeat them.

**Skills** are per-topic guides that the AI loads on demand when working on a specific task. Each skill contains focused instructions, code examples, and common pitfalls for one area of Storm (entities, queries, repositories, migrations, JSON, serialization, and more). Skills are fetched from orm.st during setup and can be updated automatically on each run without requiring a CLI update. See [AI Tools Reference](ai-reference.md#skills) for the full list.

### 3. Database connection (optional)

If you have a local development database running, Storm can set up a schema-aware MCP server. This gives your AI tool access to your actual database structure (table definitions, column types, foreign keys) without exposing credentials or data. The server runs on your machine and is read-only: it cannot write, modify or delete anything.

The MCP server runs locally on your machine, exposes only schema metadata by default, and stores credentials in `~/.storm/` (outside your project, outside the LLM's reach). It supports PostgreSQL, MySQL, MariaDB, Oracle, SQL Server, SQLite, and H2. You can connect multiple databases to a single project, even across different database types.

Optionally, you can enable read-only data access per connection. This lets the AI query individual records to inform type decisions: for example, recognizing that a `VARCHAR` column contains enum-like values, or that a `TEXT` column stores JSON. Data access is disabled by default because it means actual data from your database flows through the AI's context. When enabled, the database connection is read-only (enforced at both the application and database driver level), and the AI cannot write, modify, or delete data. See [Database Connections & MCP: Security](database-and-mcp.md#security) for the full details.

With the database connected, three additional skills become available for schema inspection, entity validation against the live schema, and entity generation from database tables. See [AI Tools Reference](ai-reference.md#database-skills) for details.

To manage database connections later, use `storm db` for the global connection library and `storm mcp` for project-level configuration. See [Database Connections & MCP](database-and-mcp.md) for the full guide.

:::tip Looking for a database MCP server for Python, Go, Ruby, or any other language?
The Storm MCP server works standalone, with no Storm ORM required. Run `npx @storm-orm/cli mcp` to set up schema access and optional read-only data queries without installing Storm rules or skills. See [Using Without Storm ORM](database-and-mcp.md#using-without-storm-orm).
:::

---

## Manual Setup

If you prefer to configure your AI tool manually, Storm publishes two machine-readable documentation files following the [llms.txt standard](https://llmstxt.org/):

| File | URL | Best for |
|------|-----|----------|
| `llms.txt` | [orm.st/llms.txt](https://orm.st/llms.txt) | Quick reference with essential patterns and gotchas |
| `llms-full.txt` | [orm.st/llms-full.txt](https://orm.st/llms-full.txt) | Complete documentation for tools with large context windows |

<Tabs>
<TabItem value="claude-code" label="Claude Code" default>

Use `@url` to fetch Storm context in a conversation:

```
@url https://orm.st/llms-full.txt
```

</TabItem>
<TabItem value="cursor" label="Cursor">

Add Storm documentation as a doc source in Cursor settings:

1. Open **Settings > Features > Docs**
2. Click **Add new doc**
3. Enter `https://orm.st/llms-full.txt`

</TabItem>
<TabItem value="generic" label="Other Tools">

Most AI coding tools support adding context through URLs or pasted text. Point your tool at `https://orm.st/llms-full.txt` for complete documentation.

</TabItem>
</Tabs>

---

## Why Storm Works Well With Agents

Agents work better when framework behavior is explicit and visible in source code.

Traditional ORMs rely on mechanisms that are powerful but implicit: proxy objects that intercept field access, lazy loading that triggers queries at unpredictable moments, persistence contexts that track entity state across transaction boundaries, and cascading rules that propagate changes through the object graph. These features serve real purposes, but they make agentic coding harder. The AI has to account for behavior that does not appear in the code. Code that compiles and looks correct can still break at runtime because of invisible framework state.

Storm eliminates all of that. Entities are plain Kotlin data classes or Java records. There are no proxies, no managed state, no persistence context, and no transparent lazy loading: deferred loading is explicit, through `Ref<T>`. Queries are explicit, and what you see in the source code is exactly what happens at runtime. This makes Storm's behavior predictable for AI tools: the code is the complete picture.

The design choices that matter most:

- **Immutable entities.** No hidden state transitions for the AI to track or miss.
- **No proxies.** The entity class is the entity. No invisible bytecode transformations to account for.
- **No persistence context.** No session scope, flush ordering, or detachment rules that require deep framework knowledge.
- **Convention over configuration.** Fewer annotations and config files for the AI to keep consistent.
- **Compile-time metamodel.** Type errors caught at build time, not at runtime. The AI gets immediate feedback.
- **Secure schema access.** The MCP server gives AI tools structural database knowledge without exposing credentials. Data access is opt-in and read-only by construction: the server builds the queries itself, and builds nothing but a `SELECT`. On PostgreSQL, MySQL, MariaDB and SQLite the connection refuses a write as well.

Beyond the data model, Storm provides dedicated tooling for agentic workflows:

- **Skills** guide AI tools through specific tasks (entity creation, queries, repositories, migrations) with framework-aware conventions and rules.
- **A locally running MCP server** gives AI tools access to your live database schema: table definitions, column types, constraints, and foreign keys. Optionally, the AI can also query individual records (read-only) when sample data would improve type decisions. The AI can inspect your actual database structure to generate entities that match, or validate entities it just created.
- **Advice on its decisions.** Storm reports where code it can see is suboptimal: an entity graph past the design budget, a page counted where a slice would do, a `distinct` a semi-join makes unnecessary, rows taken in no stated order. Every line names what to use instead and links to a stable section of the [advice page](advice.md), so the AI can make the right call while writing the code and confirm it afterwards. See [Advice as Feedback](#advice-as-feedback).
- **Built-in verification** through `ORMTemplate.validateSchema()` and `SqlCapture` lets the AI validate its own work. After generating entities, the AI can validate them against the database. After writing queries, it can capture and inspect the actual SQL. Both checks run in an isolated in-memory database through `@StormTest`, so verification happens before anything touches production. For dialect-specific code, `@StormTest(database = POSTGRESQL)` runs the same test against the actual target database in a Testcontainers-managed container.

---

## Schema-First and Entity-First

Storm fully supports both directions of working: starting from the database schema and generating entities to match, or starting from the entity model and generating the migration scripts to create the schema. Both approaches share the same development cycle; they just enter it at a different point.

```
           Entity-first                          Schema-first
           starts here                           starts here
                 │                                     │
                 ▼                                     ▼
        ┌─────────────────┐                   ┌─────────────────┐
        │  Define/update  │◀─────────────────▶│ Generate/update │     ┐
        │     entities    │                   │    migration    │     ├─ You / AI  (generate)
        └────────┬────────┘                   └────────┬────────┘     ┘
                 │                                     │
                 └──────────────────┬──────────────────┘
                                    ▼
                     ┌─────────────────────────────┐                  ┐
                     │         Apply schema        │                  ├─ Flyway / H2  (apply)
                     └──────────────┬──────────────┘                  ┘
                                    ▼
                           ┌─────────────────┐                        ┐
                           │     Validate    │                        ├─ Storm  (verify)
                           └─────────────────┘                        ┘
```

The AI generates and updates code (entities, migrations, queries). Storm validates correctness (`ORMTemplate.validateSchema()`, `SqlCapture`). The cycle repeats whenever either side changes: a schema change triggers entity updates; an entity change triggers a new migration. Schema validation closes the loop by proving that entities and schema agree after every change.

### Schema-first

In a schema-first workflow, the database is the source of truth. The schema already exists (or is managed by a DBA), and entities need to match it.

When the MCP server is configured, the AI has access to the live database through `list_tables` and `describe_table`. This gives it full visibility into table definitions, column types, constraints, and foreign key relationships. When data access is enabled, the AI can also use `select_data` to sample individual records, which helps when the schema alone is ambiguous about intent (e.g., a `VARCHAR` that holds enum values, or a `TEXT` column that stores JSON).

The AI workflow:

1. **Inspect the schema.** The AI calls `list_tables` to discover tables, then `describe_table` for each relevant table.
2. **Sample data (if available).** When `select_data` is enabled and the schema leaves a type decision ambiguous, the AI queries a few rows to inform the choice.
3. **Generate entities.** Based on the schema metadata (and optional sample data) and Storm's entity conventions (naming, `@PK`, `@FK`, `@UK`, nullability, `Ref<T>` for circular or self-references), the AI generates Kotlin data classes or Java records.
4. **Validate.** The AI writes a temporary test that validates the generated entities against the database using `ORMTemplate.validateSchema()`.

When the database schema evolves, the same flow applies: the AI inspects the changed tables, updates the affected entities, and re-validates.

### Entity-first

In an entity-first workflow, the code is the source of truth. You design your domain model as entities, and the database schema is derived from them.

The AI workflow:

1. **Design entities.** The AI creates Kotlin data classes or Java records based on the domain model you describe.
2. **Generate migration.** The AI writes a Flyway or Liquibase migration script that creates the tables, columns, constraints, and indexes to match the entity definitions, following Storm's naming conventions.
3. **Validate.** The AI writes a temporary test that applies the migration to an H2 in-memory database and validates the entities against the resulting schema using `ORMTemplate.validateSchema()`. This confirms that the entity definitions and the migration script are consistent with each other, before anything touches the real database.

### Verification with Schema Validation

Both approaches converge on the same verification step. `ORMTemplate.validateSchema()` checks entities against the database at the JDBC level, catching mismatches that are difficult to spot by inspection: type incompatibilities, nullability disagreements, missing constraints, unmapped NOT NULL columns, and more. The AI can validate only the specific entities it created or modified:

<Tabs>
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@StormTest(scripts = ["schema.sql"])
class EntitySchemaTest {
    @Test
    fun validateNewEntities(orm: ORMTemplate) {
        val errors = orm.validateSchema(
            Order::class,
            OrderLine::class,
            Product::class
        )
        assertTrue(errors.isEmpty()) { "Schema validation errors: $errors" }
    }
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
@StormTest(scripts = {"schema.sql"})
class EntitySchemaTest {
    @Test
    void validateNewEntities(ORMTemplate orm) {
        orm.validateSchemaOrThrow(List.of(
            Order.class,
            OrderLine.class,
            Product.class
        ));
    }
}
```

</TabItem>
</Tabs>

In the schema-first case, `schema.sql` is the existing migration or DDL. In the entity-first case, it is the migration the AI just generated. Either way, schema validation confirms that entities and schema agree.

---

## Query Verification With SqlCapture

The same pattern applies to queries. A query that compiles and runs without errors is not necessarily correct: the WHERE clause might filter on the wrong column, a JOIN might be missing, or an ORDER BY might not match the user's intent. After the AI writes a query, it can write a test that captures the actual SQL Storm generates and verifies it matches the intended behavior.

`SqlCapture` records every SQL statement, its operation type, and its bind parameters:

<Tabs>
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@StormTest(scripts = ["schema.sql", "data.sql"])
class OrderQueryTest {
    @Test
    fun findShippedOrders(orm: ORMTemplate, capture: SqlCapture) {
        val orders = capture.execute {
            orm.entity(Order::class).select()
                .where(Order_.status eq "SHIPPED")
                .orderBy(Order_.createdAt)
                .resultList
        }
        // Verify the query structure matches the intent.
        val sql = capture.statements().first().statement()
        assertContains(sql, "WHERE")
        assertContains(sql, "ORDER BY")
    }
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
@StormTest(scripts = {"schema.sql", "data.sql"})
class OrderQueryTest {
    @Test
    void findShippedOrders(ORMTemplate orm, SqlCapture capture) {
        List<Order> orders = capture.execute(() ->
            orm.entity(Order.class).select()
                .where(Order_.status, EQUALS, "SHIPPED")
                .orderBy(Order_.createdAt)
                .getResultList());
        // Verify the query structure matches the intent.
        String sql = capture.statements().getFirst().statement();
        assertTrue(sql.contains("WHERE"));
        assertTrue(sql.contains("ORDER BY"));
    }
}
```

</TabItem>
</Tabs>

`SqlCapture` is injected automatically in `@StormTest` methods. The AI can verify:

- **SQL structure**: check that the expected WHERE, JOIN, GROUP BY, and ORDER BY clauses are present.
- **Query count**: `capture.count(SELECT)` confirms the expected number of statements were issued.
- **Operation types**: `capture.count(INSERT)`, `capture.count(UPDATE)`, etc. for mutation tests.
- **Bind parameters**: `capture.statements().first().parameters()` to inspect parameterized values.

If the test fails, the AI has the actual SQL in the failure output and can correct the query immediately.

---

## Temporary Self-Verification Tests

The verification tests the AI writes do not need to become part of your codebase. The AI can write a test, run it, and remove it again, all within a single conversation. This gives the AI a way to validate its own work without leaving behind test artifacts you did not ask for.

The workflow:

1. **Write.** The AI creates a test file in the project's test source directory (e.g., `src/test/kotlin/StormAIVerificationTest.kt`). For entity-first work, it may also write a temporary schema SQL file to `src/test/resources/`.
2. **Run.** The AI executes only that test using a targeted command:
   ```bash
   # Maven
   mvn test -pl your-module -Dtest=StormAIVerificationTest

   # Gradle
   ./gradlew :your-module:test --tests StormAIVerificationTest
   ```
3. **Fix (if needed).** If the test fails, the error messages tell the AI exactly what is wrong. It fixes the entities, queries, or migration and re-runs the test.
4. **Clean up.** Once the test passes, the AI deletes the temporary test file (and any temporary SQL scripts it created). The verified code stays; the scaffolding goes.

This works because `@StormTest` spins up an H2 in-memory database by default, executes the setup scripts, and tears everything down after the test. No external database, no persistent state, no side effects. When the code under test uses dialect-specific SQL, set `database = POSTGRESQL` (or `MYSQL`, `MARIADB`, `MSSQL_SERVER`, `ORACLE`) on the annotation to run the same test against the target database in a Testcontainers-managed container instead of H2.

You can also ask the AI to keep the test as a permanent regression test. The choice is yours, and the AI should ask.

---

## Advice as Feedback

Rules and skills tell the AI how Storm is meant to be used. Advice tells it how the code it just wrote actually behaves. Storm decides advice from what it can prove, the shape of a statement, the entity model, and what a unit of work did, and logs it under `st.orm.sql.advice` with what to use instead:

```
SQL advice (design Visit)
	graph: Visit(Pet(Owner(City), PetType, Clinic(Address(City), Organization(Address(City), Country))), Vet)  12 joins, 140 columns beyond its own
	advice: every read of Visit joins 12 tables and selects 140 columns beyond its own, past the design budget of 10 joins and 96 columns.
		fix: a Ref for Clinic.organization removes 4 joins and 52 columns.
		see: https://orm.st/docs/advice#entity-budget
```

That turns decisions an agent otherwise makes on guesswork into decisions it can check:

- **`Ref` or entity.** Whether a foreign key is an inline entity or a `Ref` is the decision agents get wrong most, in both directions. Storm checks the model against the [design budget](entity-design.md#the-budget) and names the field to cut; real use then shows the rest: a `Ref` that every unit of work fetches anyway should be an entity, and a slow, wide read says what a `Ref` would save.
- **Query shape.** A `page` that only needs a next-page flag, an offset deep enough to want `scroll`, a `distinct` over a join, a `limit` with no order: each comes back as a line naming the alternative.
- **Indexes.** A slow statement on a table no index serves for the columns it filters or sorts by names the index it lacks, from the indexes the database itself reports, so the agent adds an index the evidence asks for rather than one it guessed.
- **Repetition.** The performance log summary of a test or request names what repeated: references fetched one at a time, the same single-row read or write run again and again.

Correctness advice is on everywhere. Design and performance advice are on in development and under every `@StormTest`, where the agent works, and stay out of production. The skills tell the agent to run a test or start the application after a change, read the advice, and act on it: what the model alone proves straight away, what only real use shows once realistic runs show it. They also tell it not to redesign ahead of advice that has not appeared, and not to silence advice to quiet a log. Where the developer agrees the code is as intended, the agent suggests `@AcceptAdvice`, and the annotation then tells every later session that the decision is made.

---

## Verify, Then Trust

The AI does not just generate code and hope for the best. It generates code, then validates it through Storm's own verification, before anything is committed.

| Task | AI generates | Storm verifies |
|------|-------------|-------------------|
| **Entities (schema-first)** | Data classes/records from live schema | `validateSchema()` checks types, nullability, constraints, unmapped columns |
| **Entities (entity-first)** | Data classes/records + migration script | `validateSchema()` confirms entity and migration agree |
| **Queries** | QueryBuilder or SQL Template code | `SqlCapture` verifies the generated SQL matches the intended structure and parameters |
| **Repositories** | Custom query methods | `SqlCapture` confirms each method produces the expected SQL |
| **Design and query choices** | `Ref` or entity, `page` or `slice`, joins, ordering | The advice log names what the model and the statements prove suboptimal, and what to use instead |

Storm's immutable entities, explicit queries, and convention-based naming make AI-generated code straightforward to verify. The verify-then-trust pattern below closes the gap between "looks right" and "is right":

1. **The AI generates code** using Storm's skills, documentation, and (when configured) live schema metadata from the MCP server.
2. **The AI writes a focused test** that exercises exactly the code it just wrote, using `ORMTemplate.validateSchema()` for entities or `SqlCapture` for queries.
3. **The AI runs the test.** If it passes, the code is correct by construction, verified by the same validation logic that Storm uses internally. If it fails, the error messages tell the AI exactly what to fix.
4. **The test stays or goes.** Keep it as a regression test, or let the AI remove it once verified. Either way, the verification happened.

This is the combination that makes it work: an AI-friendly data model that produces stable code, a schema-aware MCP server that gives the AI structural knowledge, advice that tells it where its decisions fall short, and built-in test tooling that lets the AI verify its own work through the framework rather than around it.
