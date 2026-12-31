---
name: storm-validate
description: Compare Storm entities against the live database schema and report mismatches. Use to verify entities after a schema or entity change.
---

Compare Storm entities against the live database schema.

1. Find all entity classes (Kotlin data classes or Java records implementing Entity)
2. Call `list_tables` to get all tables
3. Call `describe_table` for each entity's table
4. Report mismatches:
   - Tables without entities (reverse direction: DB tables that have no corresponding entity class)
   - Entities without tables
   - Column type mismatches (incompatible types are errors; narrowing like Integer mapped to DOUBLE PRECISION is a warning)
   - An enum is stored by its name, which needs a text column that is long enough for every constant. A number column needs `@DbEnum(ORDINAL)`. A foreign key follows the key it refers to
   - A `UUID` needs the database's `UUID` type or a text column of at least 36 characters. A column of 16 bytes needs `@DbUuid(BINARY)`, and a text column of a database with a `UUID` type needs `@DbUuid(TEXT)`. The finding names the one that fits
   - Some databases have no comparison for certain pairs of types, such as a number column and a `Boolean`. `validateSchema()` asks the database, so prefer its findings over a judgement from the type names
   - Missing columns (entity field has no matching DB column)
   - Extra columns that are NOT NULL without a default value and not generated, since these cause INSERT failures. A column declared with `@QueryColumn` on an entity counts, since every insert leaves it out: it must be generated, an identity column, have a default or be nullable
   - FK/`@FK` mismatches (FK referencing the wrong table is an error; a missing FK constraint is a warning)
   - Nullability differences (entity non-null but DB nullable is a warning)
   - Missing unique constraints for @UK fields (use the `uniqueConstraints` array from `describe_table`)
   - Do NOT validate or report on FK cascade rules (onDelete/onUpdate): Storm does not model cascade behavior
   - Primary key issues: a mismatch between entity and DB PK columns is an error; a missing PK constraint is a warning
   - Missing sequences for @PK(generation = SEQUENCE) fields

Respect suppression annotations:
- Skip types annotated with `@DbIgnore`
- Skip fields annotated with `@DbIgnore`
- If a type carries both `Data` and `@DbIgnore` and is only used as a query result shape (an aggregation DTO), suggest rewriting it as a plain data class/record without the `Data` marker. That removes it from validation scope instead of suppressing it
- `@PK(constraint = false)` suppresses the missing PK constraint warning
- `@UK(constraint = false)` suppresses the missing unique constraint warning
- Composite (multi-column) DB unique constraints that the entity does not model produce no warning: modeling them requires structural changes that should be a deliberate choice
- `@FK(constraint = false)` suppresses the missing FK constraint warning
- Polymorphic FKs (sealed interface targets) cannot have standard DB FK constraints; skip FK validation for these

**For a `@ProjectionQuery`, check the query instead of a table.** Its SQL must be valid, and must return a column for every field, of a type that can be read into it. Do not report nullability or constraints for it. `validateSchema()` has the database check this without returning rows.
- Give a column that is always null a type: `CAST(NULL AS DATE) AS last_visit`, not `NULL AS last_visit`
- Cast a computed column to the type of its field where the database returns a text, such as a formatted date
- SQL that only the production database accepts fails on H2: run the test on that database (`@StormTest(database = ...)`)
- Some databases compute an aggregate without `GROUP BY` during the check. If that makes startup slow, put `@DbIgnore` on the projection and cover its query with a test

**Do not flag extra DB columns for projections, only for entities.** Projections intentionally map a subset of columns.

**After LLM-assisted entity changes, write a targeted test that verifies only the affected entities:**
```kotlin
@StormTest(scripts = ["/schema.sql"])
class EntitySchemaTest {
    @Test
    fun validateNewEntities(orm: ORMTemplate) {
        // Validate only the specific entities that were created or modified.
        // Kotlin: vararg KClass form. (Java: orm.validateSchema(List.of(User.class, ...)))
        val errors = orm.validateSchema(User::class, City::class, Address::class)
        assertTrue(errors.isEmpty()) { "Schema validation errors: $errors" }
    }
}
```
The test can be temporary. Run it to verify, then remove it or keep it as a regression test. If validation fails, use the error messages to fix the entities and re-run.
