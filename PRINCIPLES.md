# Storm Principles

These are the ground rules of Storm. They apply to every change, whether a person writes it, an AI tool, or both. Read them before you design a change. [CONTRIBUTING.md](CONTRIBUTING.md) covers the practical side: the setup, the tests and the pull request.

If your change seems to need an exception, open an issue first, so we can discuss it before you write the code.

1. [Predictable before smart](#1-predictable-before-smart)
2. [Elements decide, not the text](#2-elements-decide-not-the-text)
3. [Storm does not parse SQL](#3-storm-does-not-parse-sql)
4. [Portable across databases](#4-portable-across-databases)
5. [The code declares, the schema does not steer](#5-the-code-declares-the-schema-does-not-steer)
6. [Advice is correct, not complete](#6-advice-is-correct-not-complete)
7. [Clean code and a small API](#7-clean-code-and-a-small-api)
8. [The contributor is the author](#8-the-contributor-is-the-author)

## 1. Predictable before smart

A developer can tell from the code what Storm does. That matters more than saving a line or catching one more mistake.

- **One plain rule is better than several clever cases.** If you need "except when" to explain a rule, look for a simpler one.
- **Storm does not guess.** When code can mean two things, Storm refuses it and names the choices. For example, when two foreign keys connect two tables, the join has to name one. Storm does not take the first.
- **The same code with the same data gives the same result.** It never depends on what ran before, or on which thread came first. A cache saves work, but never changes the outcome.
- **The database has the last word.** Storm refuses a query when it is ambiguous, or when the model shows that it cannot be right. It does not try to prevent every mistake. What Storm does not know goes to the database as it is written.

## 2. Elements decide, not the text

A SQL template consists of text and values. Storm turns each value into an element: a table, a column, a select list, a condition or a parameter.

```kotlin
orm.query { """
    SELECT ${Owner::class}
    FROM ${Owner::class}
    WHERE ${Owner_.lastName} = $lastName
""" }
```

Here Storm knows four things: the query selects an `Owner`, reads from its table, names the column of `lastName`, and binds one parameter. It knows them from the elements. The text between them belongs to the developer, and Storm sends it as it is written.

- **All logic uses elements and the model.** This includes joins, aliases, grouping, ordering, counting and paging. The query builder creates elements too, so the same rule holds there.
- **If the elements do not tell, leave the SQL alone.** For example, to count a query with text in its select list, Storm puts the whole query in a subquery and counts its rows. It does not look for `DISTINCT` or `COUNT(` in the text.
- **Code that knows something says so.** A repository that writes an upsert states that on the statement. No other code searches the SQL to find out.

## 3. Storm does not parse SQL

A list of keywords or functions is never complete, and each database has its own. A check on the text works for the cases we thought of, and breaks a correct query that we did not think of.

Storm reads the text of a statement for these purposes only:

| What Storm reads | Why |
|---|---|
| The first word of the statement, after comments and a `WITH` clause | To know whether it is a `SELECT`, `INSERT`, `UPDATE` or `DELETE`. Anything else is an unknown statement. |
| The word or the dot next to a value, as in `WHERE ${...}`, `FROM ${...}` and `${Owner::class}.name` | To know which element the value is |
| Whether an `UPDATE` or `DELETE` has a `WHERE` clause | To stop a statement that would change every row by accident |
| Whether the statement has a placeholder for each value | To stop a value inside quotes, which the database would read as text |

The template engine cannot do without these checks, and **this list is closed**. Do not add a keyword, a function or a type of statement to it.

Reading the text is also fine where it cannot change the SQL or its result: for a log, for advice, or in the compiler plugins, which report a quote or a parenthesis that is left open.

What follows from this rule:

- **An unknown statement goes to the database.** A `MERGE` or a procedure call that a developer writes is not recognized, also not in a read-only transaction. There, Storm refuses the writes that it knows, and the database decides on the rest.
- **The SQL that Storm writes has no `WITH` clause.** A developer who needs one writes the query [as plain SQL](docs/sql-templates.md#queries-with-with).

## 4. Portable across databases

The same entities, repositories and queries work on every database that Storm supports, and mean the same on each.

- **Generic code knows no database.** It writes standard SQL. What differs is a method of `SqlDialect`, and the module of the database implements it. SQL that several dialects share can live in a base class in `storm-core`, if only dialect modules use it.
- **Only a dialect module mentions a database.** In the main code of every other module, no name, comment or Javadoc does. Describe the SQL or the behavior instead: "a database that limits the length of an `IN` list", not the name of that database. Only code that cannot do without the name is an exception: the module declarations, the test modules, the CLI, the compiler plugins, and the names that OpenTelemetry prescribes. Tests and the user documentation can name a database too.
- **A feature works everywhere, or raises an exception.** If a database cannot do something, use another form with the same result. If there is none, raise an exception that says so. For example, a query that asks for a lock never runs without one. Only what changes nothing but the speed can be left out, such as an optimizer hint.
- **A feature of one database is no reason for new API.** A developer can write it in a SQL template. That text is as portable as the developer makes it.

### The conformance tests

`storm-dialect-tck` is the conformance test kit of Storm. Each of its test classes describes a behavior that is the same on every database, and every dialect module runs all of them on its own database. So "it works on every database" is not a promise, but a test.

- **Behavior that has to be the same everywhere gets its test there.** H2 accepts queries that other databases refuse, so a test on H2 alone proves little.
- **The test runs the SQL and checks the result.** Comparing the text of the SQL does not show that the database accepts it.
- **A dialect states where its database differs.** It overrides a method of the test class that says so, and the test follows it, for example by checking that Storm raises an exception. Use this for what the database cannot do, never to hide a test that fails.
- **If a test fails on one database, fix the dialect or the generic code.** Do not make the test weaker for all databases.
- **A bug on one database gets a test for all of them**, if the others could have it too.
- **A new dialect is complete when it runs every conformance test.**

## 5. The code declares, the schema does not steer

If a value can be stored in more than one way, the entity says which one, as with `@DbEnum`, `@DbUuid` and `@Json`. Storm does not look at the column to decide. Otherwise the same code would do different things on two databases.

Storm does read the schema to validate the model, to give advice, and to explain an error of the database. When the entity and the column do not match, validation says so and names the solution.

## 6. Advice is correct, not complete

Storm gives advice in the log, such as a missing index or a query that repeats. Advice never changes a statement or its result.

- **Everything that advice states is correct.** This holds for each fact, each number and each solution it names. State what Storm has seen, not an estimate. Name a solution only when it is certain that it fits. For example, Storm names no index if its key might be too long for the database.
- **Advice does not cover every case.** It is fine to miss one. If Storm is not sure, it says nothing. So no advice does not mean that there is nothing to improve.

A missing line costs nothing, but a wrong one costs the trust in all the others.

## 7. Clean code and a small API

- **Clean code comes first, and speed comes second.** Measure before you claim that something is faster.
- **Look at what is there before you add a method.** Often an existing one can do it, or can after a small change. One good way to do something is better than three.
- **Fix an inconsistency.** Do not document it as an exception.

## 8. The contributor is the author

AI tools are welcome, and Storm does not prefer one. Whatever tool you use, the work is yours: you understand it, you have tested it, and you are responsible for it.

- **Commits and pull requests name no AI.** An AI tool is not an author or a co-author, and there is no "Generated with" line.
- **The repository favors no AI tool.** The rules for contributors are in files that people and tools read alike, such as this one. Do not add an instruction file for one tool.

## Before you open a pull request

Ask yourself these questions:

1. Can a developer tell from the code what Storm will do?
2. Does a decision depend on the text of the SQL? Only the purposes in [the list above](#3-storm-does-not-parse-sql) are allowed.
3. Does it work on every database, and does a [conformance test](#the-conformance-tests) show that?
4. Can the same code with the same data give two different results?
5. Does Storm refuse something that the database can decide itself?
6. Can a developer already do this with the API that exists?
