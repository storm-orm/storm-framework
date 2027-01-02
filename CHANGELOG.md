# Changelog

All notable changes to Storm are documented here. The format is based on
[Keep a Changelog](https://keepachangelog.com/), and Storm follows
[Semantic Versioning](https://semver.org/).

Releases are tag-driven and published to
[Maven Central](https://central.sonatype.com/namespace/st.orm) (`st.orm`) and,
for the CLI, to [npm](https://www.npmjs.com/package/@storm-orm/cli)
(`@storm-orm/cli`). Full release notes for every version are on the
[GitHub Releases](https://github.com/storm-orm/storm-framework/releases) page.

## [Unreleased]

A projection can hold lists. `@ProjectionOf(Owner::class)` makes a type a projection of an entity, and a `List` in it holds the rows that refer to it, such as the pets of an owner, over as many levels as it declares. A query selects such a projection wherever it holds the entity. Counts and pages agree with the rows for joined types and sealed hierarchies, a compound key can hold references, and a query takes less time and memory to build.

### Added

- `@ProjectionOf(Owner::class)` names the type a projection takes its rows, columns, conversions and keys from (#1064): an entity, or another type that maps a table or a `@ProjectionQuery`. `@PK`, `@FK` and `@UK` are optional in it, and a component that the source does not have is an error.
- A projection with `@ProjectionOf` can hold lists (#1064): `val pets: List<PetView>`, or a list of the entity `Pet`. An owner without pets has an empty list, a page counts owners, and each list is read by one statement for all owners.
- A list finds its rows by a foreign key of its elements or through a coupling table, so `val roles: List<Role>` in a projection of `User` needs no annotation (#1064). `@Projected(through = Review::class)` names another type that connects the two. An element is in the list once, however many rows lead to it.
- `@Projected("owner.lastName")` maps a component of a projection by path (#1116): to a column of another name, or of a table that the foreign keys of the entity lead to, also through a `Ref`. The path is the one of the metamodel, `Pet_.owner.lastName`, and is checked at compile time and at startup.
- The metamodel has the paths beyond a reference to a sealed entity (#1192): with `@FK val pet: Ref<Pet>` in `Visit`, `Visit_.pet.name` and `Visit_.pet.owner.lastName` are generated, for what the sealed interface declares. In Java these paths were missing. In Kotlin they were generated and failed in a query, and the ones beyond a polymorphic foreign key, which no query can read, are no longer generated.
- The path on a list names the foreign key it follows (#1116): `@Projected("assistant") val assisted: List<VisitView>` where an entity has two, and `@Projected("pet.owner") val visits: List<VisitView>` for the visits of all pets of an owner.
- `@Projected(joined = true)` reads a list in the statement of its parents, which saves a round trip for one row or a page of them (#1064). The slow statement log reports the advice `joined-list` where such a statement can read many rows.
- A query selects a projection wherever it holds its source (#1064): `owners.select(OwnerView::class)` with the paths of `Owner`, and `pets.select(OwnerView::class)` for the owners of the pets.
- A query that joins a sealed hierarchy selects it, or one subtype of it, with the fields of the subtype in conditions and ordering (#1073).
- `Model.source` names the type whose rows a type reads, and `Model.id(record)` reads the id of a record. An `Owner` and an `OwnerView` of the same row have the same source and id.
- A compound key can hold references, as in `UserRolePk(@FK val user: Ref<User>, @FK val role: Ref<Role>)`. They are read as ids: to `fetch` the row with the query, declare the foreign key on the entity as well.
- A column that the primary key has as well is written by the key alone, so the foreign keys of a coupling table need no `@Persist(insertable = false, updatable = false)` (#1080). A foreign key that shares only some of its columns with the key writes the others itself.
- Schema validation checks the SQL of a `@ProjectionQuery` (#1137), so the whole model is checked before the first query runs. The database has to accept the query, and the query has to return a column for each field, of a type that can be read into it. A mismatch stops the startup with the default `schema-mode: fail`, and `@DbIgnore` on the projection leaves it out. Two things to know when you upgrade: SQL that only the production database accepts fails in a test on H2, so run that test on the production database (`@DataStormTest(database = TestDatabase.POSTGRESQL)`) or with `storm.validation.schema-mode=warn`. And on SQL Server, a column written as a plain `NULL` needs a type, as in `CAST(NULL AS DATE)`.
- `@DbUuid` states how a `UUID` is stored (#1142): `NATIVE`, the default and what Storm did before, `TEXT` for 36 characters, or `BINARY` for 16 bytes. It works on a primary key as well, and foreign keys, refs, conditions and projections use the form of the key they refer to. Schema validation names the form that fits a column.

### Changed

- **Breaking:** an update writes only the columns that changed since the transaction read the row (#1103): `UpdateMode.FIELD` is the default, instead of `ENTITY`, which writes the whole row. Two transactions that change different columns of a row now both keep their change. Columns that belong together, such as a start and an end date, need a `@Version`, or `@DynamicUpdate(ENTITY)` to be written together. `storm.update.default_mode=ENTITY` restores the whole row for every entity.
- `storm.update.max_shapes` counts per batch (#1103): the most common combinations of changed columns get a statement of their own, and the other rows are written in full. The order of the rows has no influence. An update of one entity always writes the changed columns. A batch whose rows change different columns writes them per statement, so sorting the list no longer prevents a deadlock between two such batches: use `retries` on the transaction.
- **Breaking:** a `@Json` component declared as `List`, `Set`, `Map` or `Collection` holds an unmodifiable collection after a read (#1069). A change in place was lost without an error when the row was updated in the transaction that read it. Replace the collection instead: `users.update(user.copy(tags = user.tags + "vip"))`.
- **Breaking:** the Kotlin metamodel processor reports a `MutableList`, `MutableSet`, `MutableMap` or `MutableCollection` component as a compile error (#1069).
- **Breaking:** a component of type `byte[]` (`ByteArray` in Kotlin) is refused at startup (#1145). Binary data is a `ByteBuffer`, which `ByteBuffer.wrap(bytes)` returns for an array. A change in place of an array was not written and gave no error, two reads of a row were not equal, and a `BLOB` column could not be read. A component with `@Json` or a converter is not refused.
- **Breaking:** `selectFrom(A, B)` without a template selects the columns of `B`, as `select(B)` does. It filled `B` with the columns of `A` by position.
- **Breaking:** `select(type)` and `selectFrom(from, type)` without a template take a `Data` type only. Another class needs a template that names its columns.
- **Breaking:** in Kotlin, `Owner_.address` of a `@Json` component with a data class is compared as the stored text (#1100), as in Java and as a `@Json` list is. The paths into it, such as `Owner_.address.city`, are gone. They compiled, but a query with one failed, since the table has no such column.
- **Breaking:** `Column.persistedType()` of `storm-core` is named `valueType()` (#1142), as it is the type of the value in Java. The new `Column.parameterType()` is the type in which that value is sent to the database. Only code that uses the model of `storm-core` itself, such as a dialect of your own, has to change.
- A list, map or array of entities or projections is refused on an entity, on an inline record, and on a projection without `@ProjectionOf`, unless `@Json` maps it. Such a component could never be read.
- A foreign key to a type without a primary key is a compile error that names the type to annotate.
- A SQL template that selects a subtype from its Single-Table hierarchy names the table by its type and has its condition as a `where` element, which adds the discriminator. A template without that element is refused.
- An update no longer changes the key of a row through a foreign key on a column of that key, and `set` on such a foreign key is refused (#1080). Remove the row and insert another to change the key.
- A result that does not fit its type says what differs: `PetRow takes 2 columns, but the result has 3.` A value that cannot be read names its column and component.
- Building a query takes 15 to 25% less time and about a quarter less memory. Threads that build queries at the same time no longer wait for each other, and an `IN` list that binds as one array is compiled once.
- Building a `distinct` query with a join takes less time: the advice about it is worked out when the statement is compiled, and no longer on every call.
- A query with a subquery takes less time to build (#1111): the joins and aliases of the subquery are worked out once, when the statement is compiled, and no longer on every call.
- Reading references takes less time (#1106): rows that refer to the same row share a `Ref` that is created once. A query with `fetch` checks its paths the first time only.
- Mapping rows takes about a quarter less time for a result whose rows hold other records or a `Ref` (#1113).
- A `@Json` `Set` read with Jackson keeps the order of its JSON array (#1069).
- **Breaking:** the classes that the metamodel processors generate next to `Pet_` have a `$` in their name (#1163): `Pet$Metamodel`, `Pet$NullableMetamodel`, `Pet$RefMetamodel`, `Pet$NavigableMetamodel` and `Pet$Instantiator`, and `Clinic$Pet$Metamodel` for a nested type. `Pet_` keeps its name. Only code that names such a class has to change, as in `PetMetamodel<Visit>`. Kotlin writes the name in backticks.
- The generated Kotlin class for a reference, such as `Owner$RefMetamodel`, has a second type parameter for its value (#1077). Only code that writes that type by hand has to add it.
- **Breaking:** `SqlDialect.isUpsert(String)` is removed (#1178), and a dialect of your own no longer overrides it. An upsert of a repository is known as one without it. `upsert()` of a captured statement is false for an upsert that you write in SQL.
- **Breaking:** `forShare()` raises a `PersistenceException` on Oracle, H2 and SQLite, and `forUpdate()` on SQLite (#1183). These databases have no such lock on a row, and the query ran without one and without a word. A dialect of your own returns an empty string from `forShareLockHint` or `forUpdateLockHint` for a lock that its database does not have.
- **Breaking:** `forShare()` takes `FOR SHARE` on PostgreSQL instead of `FOR KEY SHARE` (#1183), so nobody can change the row while it is locked, as on the other databases. To keep the weaker lock, use `forLock { "FOR KEY SHARE" }`.

### Fixed

- Two statements could share one compiled statement and return the wrong rows. This happened when they differed only in the table a path starts from, in the type of a record or `Ref` in a template condition, or in the number of values of a list in a template.
- A table whose alias is a keyword, such as `on` for `OrderNote`, had that alias twice in one query, so a correlated subquery on the same table compared a row with itself.
- The condition of a join names the rows the join adds, also where the query's own table refers to the joined entity (#1116). On a query of visits, `innerJoin<Pet>().on(Pet_.birthDate eq Visit_.visitDate)` compared the pet of the visit and joined every pet, and the same condition as a template was refused as ambiguous.
- A path of a type the query does not hold, or holds twice, is refused. It could name a column of the query's own table, also in an `update()` or a `delete()`.
- A count, a page total, `exists()` and an `EXISTS` subquery agree with the rows of a query that selects a type it joins by a nullable foreign key. They included the rows without that type.
- A subtype selected from its Single-Table hierarchy, by a foreign key or by a cross join returns the rows of that subtype only.
- A `RIGHT JOIN` of the selected type became an inner join, and so did a second `LEFT JOIN` of the same table.
- `getResultCount()`, `page()` and `exists()` failed on a template whose columns share a name or, on SQL Server, have none (#1076), and on a distinct query ordered by another column than its key. The count names the columns of the derived table. A dialect of your own returns `false` from `SqlDialect.supportsDerivedColumnNames` if its database cannot do that.
- `exists()` on distinct rows returned false where an offset left a row, and the total of a page kept the limit of the query that the page replaces.
- An `EXISTS` subquery kept the order and the `DISTINCT` of its query, which a database can reject.
- A query that groups by a foreign key and selects the entity it refers to, such as the number of pets per owner, failed on PostgreSQL when it was ordered or scrolled by that foreign key (#1155). The order and the cursor now name the key of the owner, as the grouping does. So does a `having` condition on that foreign key, and a template or a subquery in `having` or `orderBy` that names it. It makes no difference by which path the grouping or the foreign key is written: `groupBy(Owner_.id)` with `orderBy(Pet_.owner)` names the key of the owner as well. In a scroll, the rank of the rows that `orderFirst` puts first names it too. A select list with more than one entity, such as the owner and the type of a pet, is grouped and ordered by the key of each. A distinct query of the owners is ordered by their key as well, also where the pet holds its owner as a `Ref`, where the ordering is written by a path from the table of an inner join, and where the query reads a projection of the owner and is ordered by the foreign key of the pets in an inner join (#1159). H2 and PostgreSQL refused that query before.
- On SQL Server and Oracle, a query that groups by a foreign key without selecting the entity it refers to, such as `groupBy(Pet_.owner)` with a `Ref<Owner>` and a count, returned one group per pet (#1175). It grouped by every column of the pet. It groups by the foreign key now, as on the other databases.
- The order of the paths in `groupBy`, and the table they start from, no longer decide which keys Storm adds to the grouping (#1162). In a query of pets that selects the owner, `groupBy(PetType_.id, Owner_.id)` missed the key of the city of the owner, where the other order had it, and PostgreSQL refused it. Joins are followed as well: with visits joined on `Pet`, `groupBy(Visit_.id)` can select the pet and its owner, which failed before. `groupBy(Metamodel.root(Pet.class))` groups as `groupBy(Pet_.id)` does, and a sealed entity with a foreign key in one of its subtypes can be grouped.
- A projection that maps the table of an entity is grouped as the entity is (#1162). With `OwnerSummary` joined on `Pet`, `groupBy(Pet_.id)` missed the key of the owner, and PostgreSQL refused it.
- A query of a projection that maps the table of an entity reads the paths of a joined table from the entity, also where the join names its key. With `on(Pet_.owner eq OwnerSummary_.id)`, `Pet_.owner.lastName` failed when `OwnerSummary` has no last name. In an inner join such a path reads the row that the join matched: the table is not joined a second time, and only a table that the projection does not reach by the same foreign key column is joined from there. The same holds where the query reads another entity of that table, so a distinct or grouped query can be ordered by a path through the joined table.
- With an outer join, a path that leads from the joined table back to the query's own table read the row of the query, also where the join has no match. In a query of pets with their visits in a left join, `Visit_.pet.name` was the name of the pet for a pet without a visit, so a condition that it is null found no pets. It has no value there now, and the query joins the table once more for such a path. The foreign key itself, `Visit_.pet` or `Visit_.pet.id`, takes no join. A right join with a condition next to its key returned visits without their pet, or failed on a field that is never null. Each visit has its pet now.
- A path beyond a `Ref` to a sealed entity joins the table of that entity (#1188). `Metamodel.of(Adoption.class, "animal.name")` failed with "Record type expected", in a query of adoptions and in a query of animals with their adoptions in a left join. A foreign key that the sealed entity declares is followed from there.
- The condition of a join can name a path that leads from the joined table back to the query's own table, whatever else the query names. In a query of pets, `leftJoin(Visit).on(Pet, Visit_.pet.name eq "Leo")` reads the pet of the query, and `Visit_.pet.owner.lastName` its owner. This was refused unless another part of the query named the path or selected the visit. Where the query's own type does not reach the table, the condition is refused. It could render SQL that names a table before its join.
- The condition of a join can also name a path that leads beyond a table joined before it, such as `Visit_.pet.type` after the join of the visits, and a path of the query's own table beyond a `Ref`. Both failed, as the tables of the path were joined later or not at all.
- A path that leads back to a joined table reads the row of that table in an inner join, as it does for the query's own table (#1189). In a query of owners with their pets and the visits of those pets, `Visit_.pet` is the joined pet and `Visit_.pet.owner` the owner of the query. `groupBy(Visit_.pet.owner)` was refused when the query selects the owner, and every other path through `Visit_.pet` joined the pet a second time. The condition of the join of the visits can name such a path as well, `Visit_.pet.name eq "Leo"`. Where it cannot, the message names the table that the join is on.
- A right join kept too few rows, or read a value as null, next to an inner join before it (#1189). With pets in an inner join and visits in a right join, a query that named `Pet_.type.name` left out the visits without a joined pet. With a second join of the pets in a right join, `owner.lastName` had no value for a pet whose owner the first join left out.
- A `distinct` query that selects the record of a left join returned duplicate rows (#1189). In a query of pets with their visits in a left join that selects the owner and the visit, an owner with two pets without a visit was returned twice: the columns of the absent visit held the two pets. They have no value there now. The same query can be grouped by the keys of the owner and the visit.
- Upgrade note: the condition of a join is refused where it names a column of a subtype that has its own table, in a join of a Joined Table hierarchy. That table is joined after the condition, which a database refuses. H2 accepted it in an inner join. Name the column in `where`.
- The advice `distinct-over-join` is given for a join that names its key and for a query of a projection as well, and no longer for a join that adds at most one row, such as one on the primary key of both tables.
- A join matches a projection or another entity that maps the same table also where only one of the two has `escape = true` on its `@DbTable`, as a semi-join does.
- Upgrade note: a query is refused where its grouping leaves more than one row of a selected entity per group, and the message names the path to add (#1162). `groupBy(Pet_.type, City_.id)` that selects the owner was grouped by the owner without a word, which returned more rows than one per type and city. Add `Pet_.owner` for the rows it returned. A right join with a condition next to its key is refused in the same way as such a left join. So is a grouping by a path through a left join, such as `groupBy(Visit_.pet.owner)` in a query of owners and their pets with the visits in a left join, as it has no value for a pet without a visit. Add `Pet_.owner` there. For a join on a condition of your own Storm adds no keys from across that join either, and the database decides.
- `forUpdate()` and `forShare()` placed the lock hint of SQL Server after the joins instead of after the table.
- A join on a subquery bound the values of its `ON` clause before the values of the subquery (#1108). With values in both, the query returned the wrong rows.
- A join by a foreign key that only a subtype of a Joined Table hierarchy declares read the key from the base table, which the database rejected.
- Subtypes of a Joined Table hierarchy that declare a field of the same name, while another subtype does not, read it from the table of the first one (#1084). A read failed or returned the wrong value, and a condition on `Dog_.weight` compared cats. Each subtype now uses its own table, for foreign keys as well.
- A subtype of a Joined Table hierarchy whose own fields are all null could not be read (#1084).
- A foreign key of more than one column can be tested for null, and a component of its key can be used in a condition.
- An entity whose key component is not named `id` could not be inserted with a null key: it failed with "No PK found" (#1083). `id()` returns null for it.
- A nullable foreign key to an entity without a key value was stored as null for a `Ref` (#1083). It is refused, as a foreign key to an unsaved entity with a default key is.
- An entity with a `Ref` to a row whose key is a foreign key could not be written back, and `fetch` failed on such a `Ref`.
- An update failed for an entity without a column outside its key, and for a joined sealed entity whose base table holds only the key (#1080). The first now sends no statement, and the second writes the table of the subtype.
- A batch in `FIELD` mode with more combinations of changed columns than `storm.update.max_shapes` wrote unchanged rows in full, and failed on the new rows of an upsert (#1103).
- A column that `beforeUpdate` sets was not written by an upsert of a collection in `FIELD` mode (#1103). The callback now runs before the check for changes, as it does for an update, and so also for a row that did not change.
- A batch update of a versioned Joined Table hierarchy failed in `FIELD` mode when only the columns of the subtype changed (#1103).
- A converter on a component of a compound key is refused at startup, as one on a primary key of one column is (#1085). The first insert failed with a `ClassCastException`.
- A query that names a type failed with "Record type expected" when an entity it reads has a `Ref` to a sealed type.
- The default methods of a repository interface in a named module failed with an `IllegalAccessException` on Java 21 to 23.
- A repository interface can extend another repository, and a base interface with the entity as another type argument than the first, as in `BaseRepository<Int, Owner>` (#1088).
- A text in a `@Json` component of a wider type, such as `Any`, was stored without quotes and could not be read again.
- Jackson 2 could not read back a sealed type inside a `@Json` record (#1086). It now finds the subtypes at any depth, as Jackson 3 does.
- Jackson 3 refused a missing primitive also without `failOnMissing`, and read a map with enum keys in the order of the enum.
- With kotlinx.serialization and Jackson on the class path, a `@Json` component of a type such as `List<*>` or `SortedSet<Int>` failed (#1087). Jackson converts it now. Without Jackson it is refused when the entity is first used, and no longer on the first write.
- A stopped application left its classes in memory when Storm stayed loaded (#1090), as in a server with Storm in a shared folder or with a tool that reloads classes. The JVM now takes them back when it needs the memory. The compiled statements, the mappers of `@Json` components and the reflection of `storm-kotlin` held them.
- Applications that share one Storm each have their own default converters, Jackson modules and serializable types (#1090). They all got those of the application that came first.
- The Kotlin metamodel gives a `Ref` field its declared nullability (#1077), and compiles for a component declared through a type alias. Both processors take a foreign key to a type that another processor generates in the same build.
- `model.values(record)[column]` returned null in Kotlin.
- A converter that returns null did not compile with Kotlin 2.1 or higher (#1156). `Converter.toDatabase` and `Converter.fromDatabase` declare a nullable result, as their documentation says. A converter that declares a result that is never null compiles as before. Only code that calls these methods itself has to handle null.
- The generated metamodel compiles for more models (#1079): a component or an entity can have a name that the generated code uses itself, such as `getter` or `Key`, a Kotlin class can be `internal`, a component can have a generic type such as `Range<Int>`, and a Java `Data` record can have a list that the caller fills.
- Two types of which one has the name of the other with a word added compile together (#1163), such as `Pet` and `PetRef`, `Pet` and `PetNullable`, or `Outer.Inner` and `Outer_Inner`. The processors generated two classes of the same name for them, and with the types in two modules the wrong one was used. Where a name is still taken, by a type `Pet_` or by a type such as `RefMetamodel` inside `Pet`, the processor names both types and the generated class.
- A component with a Kotlin value class as its type is refused, by the compiler and at startup (#1079). Declare it with the type that the value class wraps. A value class inside a `@Json` value is supported. A record that a query returns is refused with the same message (#1100), where it failed with an `IndexOutOfBoundsException`.
- A Java record component with a private type is refused with a message that names the type (#1100). The generated code did not compile.
- A Kotlin component can be declared with a type of Java that Kotlin has a type for, such as `java.lang.Integer` (#1100).
- A path to a `@Json` component has the type of the stored text beyond a `Ref` in Kotlin, and on a sealed interface in both languages (#1100).
- The metamodel compares a `@Json` array by its elements in Java (#1100).
- Without `storm-core` on the class path, the first use of a metamodel, a cursor or a position names the missing module (#1100).
- `@AcceptAdvice` on a repository interface had no effect on its built-in methods on Java 24 and up (#1089).
- On Java 24 and up, a Spring application did not start with `@Transactional` on a repository interface where Spring proxies classes, which is the default of Spring Boot (#1089). The class Storm writes for the interface is now named with `$Storm` instead of `$$Storm`, which Spring reserves for its own classes.
- The class Storm writes for a repository on Java 24 and up declares the exceptions of the interface (#1089). The docs say when a Kotlin method needs `@Throws` for its caller to catch a checked exception.
- Schema validation refused correct mappings (#1137), and with the default `schema-mode: fail` the application did not start. On SQLite these were a `DATE`, a `TIMESTAMP`, a `DATETIME` and a `BLOB` column, and a computed column of a view. On Oracle they were a `LocalDate` on a `DATE`, a `Boolean` on a `NUMBER`, a `TIMESTAMP WITH TIME ZONE` and a `BINARY_DOUBLE`, on SQL Server a `DATETIMEOFFSET`, on PostgreSQL a domain and a `CITEXT`, on MySQL a `YEAR`, and on H2 an `ENUM`. On every database it was an enum on a large text or a large number. A `Long` on a `SMALLINT` no longer gives a warning.
- Schema validation accepted a `UUID` on a binary column, which Storm cannot read (#1137). It is refused now, unless the field declares `@DbUuid(BINARY)`.
- Schema validation accepted fields that Storm cannot write, read or find in their column. They are refused now, so with the default `schema-mode: fail` an application with such a field no longer starts. The finding names the column and, for an enum, the `@DbEnum` that fits:
  - an enum by name on a number column, and an enum by ordinal on a text column
  - an enum or a `UUID` on a text column that is too short for it, or on a `JSON` column. If only some constants of the enum are too long, it is a warning
  - a `UUID` on a type of the database that is not for a `UUID`, and a `LocalDate` on a MySQL `YEAR`
  - on PostgreSQL, a field that the database does not compare with its column, such as a `Boolean` on an `integer`, a `UUID` on a `varchar` without `@DbUuid(TEXT)`, or an enum on an enum type of the database. If the column is only read, it is a warning. An enum type works with `stringtype=unspecified` in the JDBC URL
- Schema validation accepts a `UUID` on a `TEXT` column of MySQL and MariaDB.
- Schema validation refused a `@Json` field on a `json` or `jsonb` column of PostgreSQL, although it is written and read, and with the default `schema-mode: fail` the application did not start. A dialect of your own names the types that take its JSON value with `SqlDialect.acceptsJson`.
- Schema validation refused a foreign key to a projection of a view or of a `@ProjectionQuery` whose column has a constraint (#1153), although it is read, and with the default `schema-mode: fail` the application did not start. The constraint has to refer to the table that the primary key of the projection refers to, as with `@PK @FK val basket: Basket`. Where that key is a plain column, every constraint is accepted.
- On a `json` or `jsonb` column of PostgreSQL, a condition or a `set` with the text of the JSON failed, as in `where(User_.preferences, EQUALS, "{\"theme\":\"dark\"}")`. PostgreSQL has no comparison for `json`, so a condition compares both sides as `jsonb`.
- A condition on a `@Json` field found no row on a `JSON` column of MySQL and Oracle, and gave no error, and it was refused on a `CLOB` column of Oracle (#1148). PostgreSQL, MySQL and Oracle now compare both sides as JSON, so spaces and the order of the properties do not count. On a text column, such a condition no longer uses an index of that column. A dialect of your own names its comparison with `SqlDialect.jsonEquals`.
- An upsert of a text, a `@Json` value or a binary value of more than 32 KB failed on Oracle.
- A text operator such as `CONTAINS` was refused on a `@Json String` field.
- A `BigInteger` field could be written but not read.
- A foreign key to a key with `@DbEnum(ORDINAL)` was written and compared as the name of the enum, which a number column does not hold. A `Ref` that was read for a key that is an enum had the text or the number as its id, instead of the constant.
- A foreign key that declares another number of column names than its key has columns was accepted, and failed later in a join or a write. It is refused now, with the field and both numbers in the message.
- The message for an entity or a projection inside another one without `@FK` also named `@Inline`, which is refused in the same way (#1157). It names `@FK` alone.
- A foreign key to a sealed type whose subtypes have a compound key kept only one column of that key, so it could refer to the wrong row. Such a type is refused at startup now, as the foreign key stores the type of the row and one key column.
- An enum could not be read from a `CHAR` column that is longer than its name, and an enum by ordinal not from a column with decimals.
- A null in a binary column could not be written on SQL Server.
- The SQL log wrote the Java name of a `ByteBuffer` as its value. It writes the bytes as a literal of the database.
- A condition on a `LocalTime` failed on SQL Server, unless the driver was set to `sendTimeAsDatetime=false`.
- `@DbIgnore` on a field of an inline record had no effect on schema validation (#1137).
- On SQLite, a date that a query computes, such as `MIN(visit_date)`, could not be read as a `LocalDate` where the column stores it as text (#1137).
- The MCP server of the CLI opened only one of its connections to MySQL or MariaDB read-only (#1158). Every connection is read-only now, before its first statement. The server itself only writes `SELECT` statements. Run `npx @storm-orm/cli` again to update an installed server.
- A warning of schema validation, such as a missing foreign key constraint, stopped a Spring Boot application from starting. It is logged now, as in Ktor, and stops the application only with `storm.validation.strict`.
- H2 and Oracle stored another point in time than an `Instant` holds in a `TIMESTAMP WITH TIME ZONE` column, unless the JVM ran at UTC: they take the UTC time that Storm writes to be in the time zone of the session. Schema validation refuses such a column now. Use a `TIMESTAMP` column, or run the JVM with `-Duser.timezone=UTC`.
- A `MERGE` that you write reaches the database in a read-only transaction, whatever it does (#1178), as the documentation says. Storm refused one if it found the words of an upsert in the SQL, also inside a value.
- A subquery sends its text as you write it (#1179). Its lines were indented by two spaces, also inside a quoted text with a line break, so a condition on that text found no rows.
- `testStormApplication` runs a SQL script with a semicolon in a quoted text, a comment or a dollar-quoted string (#1180), as `@StormTest` does.
- `forShare()` failed with a syntax error on MariaDB (#1183). It takes `LOCK IN SHARE MODE` now.
- `forLock` with a value in its template, such as `forLock { "FOR UPDATE OF ${alias(User::class)}" }`, ran the query without the lock (#1183). A blank lock is refused.
- An `IntegrityViolationException` for a row that is still referenced could name the wrong table (#1184). This happened on PostgreSQL, where two tables can have a foreign key of the same name. It names the table that the database reports.
- Removing a row that another row of the same table refers to was reported on PostgreSQL as a reference to a missing row (#1184). It is reported as a row that is still referenced.
- On PostgreSQL, an `IntegrityViolationException` of an update or an upsert could mix up a partition and a table that refers to the row (#1197). A missing parent of a row in an attached partition, whose foreign key has a name of its own, was reported as a row that is still referenced. A table whose foreign key has the name and the column of the one of the row was taken for a partition. Storm reads the partitions with the schema now, and the field is named for an attached partition as well.
- On PostgreSQL, schema validation could check a foreign key against the table that another one of the same name refers to (#1197). Each foreign key is read with its own table.
- On PostgreSQL, an `IntegrityViolationException` of a batch named no constraint and no field (#1187). It names them now, as for a single row.
- The advice `missing-index` and `unindexed-search` names an index only if its key is certain to fit in the limit of the database (#1185). It stated an estimated size, and could say that a column must be shortened where that was not needed.

## [1.17.0] - 2026-12-27

The Java API is now fully supported: it is feature complete, uses no preview features and runs on JDK 21 or later. SQL templates are written as `sql(...)`, checked at compile time and safe from SQL injection, and the metamodel generates a builder for every record. In both languages an operator declares the values it takes, the compiler checks the SQL text of a template, and nested types get a metamodel. Reads take less memory, most of all in a read-only transaction and for JSON.

### Added

- Java SQL templates are written as `sql("... WHERE ${User_.email} = ${email}")` (#972). `storm-java-compiler-plugin`, on the annotation processor path, type-checks each `${expression}` and turns a value into a bind variable. The Gradle plugin adds it. `Templates.template(text, values...)` is the form for a build that cannot run it.
- Java predicates are values (#982): `where(User_.city, EQUALS, city).and(where(User_.role, EQUALS, adminRole))`, from `Predicates.where`. The query builder and the repository methods take them.
- The Java metamodel generates a builder for every record (#997): `Owner_.builder()` creates one, `Owner_.builder(owner)` copies one with changes. A `Ref` component takes a `Ref`, an entity or its primary key (#1054).
- The Java query builder builds its own subqueries (#978): `whereExists(it -> it.subquery(Visit.class)...)`, and likewise for `whereNotExists`, `havingExists` and `havingNotExists`.
- The fetching writes of the Java `EntityRepository`, such as `insertAndFetch(Stream)`, take a stream without a batch size (#978).
- The compiler plugins check the SQL text of a template, in Kotlin and in Java (#1065): a bound value inside quotes, and an unclosed quote, parenthesis or block comment in a complete query, are compile errors.
- A template can be a value of another template (#972), as in `sql { "SELECT COUNT(*) FROM ($ids) t" }`.
- A type nested in another type gets a metamodel (#998), such as `Pet_.Cat_`, and is validated at startup and registered for native images.
- Equal refs read from JSON share one instance (#1020). `storm-kotlinx-serialization` also shares them from one read to the next, up to the number in the system property `storm.json.instance_pool.size` (65,536 by default, `0` turns it off) (#1040, #1042).
- SPI: `SqlDialect.readsDateAsLocalDate()`, `SqlDialect.toStringLiteral(String)`, `SqlDialect.writtenTableAlias(String)` and `TransactionContext.isTransactionReadOnly()`.

### Changed

- **Breaking:** the Java API is published as `storm-java`, for JDK 21 or later without `--enable-preview`, and takes Storm's `Template` instead of `StringTemplate` (#972). `storm-java21` relocates to it.
- An operator declares the number of values it takes (#1059): `Operator.Check` none, `Comparison` one value or column, `Range` two and `Membership` a list. In Java, a condition on a path always names its operator, as in `where(Pet_.owner, EQUALS, owner)`, and `IN` takes a list. In Kotlin, `where` and `having` take a predicate instead of a path, as in `where(Pet_.owner eq owner)`. A custom operator implements the kind that fits it, and Kotlin's `compare` and `compareRef` create a predicate from one.
- **Breaking:** Kotlin's `TemplateString` is named `Template` and is created with `sql { }` (#972). `raw`, `wrap` and `combine` are removed.
- **Breaking:** `storm.validation.interpolation_mode` defaults to `fail` (#979): a Kotlin template that the compiler plugin did not process throws. Set `none` if you wrap interpolations with `t()` by hand.
- **Breaking:** `findByRef(key, ref)` and `getByRef(key, ref)` are removed; `findBy` and `getBy` take the ref (#978).
- A read-only transaction refuses an `update` or `upsert` of an unchanged entity too, with `ReadOnlyTransactionException` (#1018, #1025).
- A read-only transaction at `READ_COMMITTED` or lower keeps no rows for the dirty check (#1018), so streaming a table no longer fills the heap. `ref.fetch()` of a row it read before runs a query.
- A Joined Table entity is dirty-checked per table (#952): only the tables that changed are written. A versioned update that matches no base row throws `OptimisticLockException` instead of `UnexpectedRowCountException`.
- Reads allocate less: about 14% for rows with a nested entity, about 55 bytes per `Ref`, and one instance per repeated short text value in a result of more than 256 rows (#1019).
- A `DATE` column is read directly as a `LocalDate` on every database except Oracle, without the JVM's time zone. This also reads SQLite dates stored as text, and H2 dates before October 1582 as stored.
- Every package of Java sources is null-marked (#977). `Column.sequence()` in the Java API returns `null` for a column without a sequence.
- `storm-ktor-test` depends on `httpclient5` 5.7, for a critical advisory in 5.5.2 (CVE-2026-71290).

### Fixed

- An `update()` or `delete()` with a condition could write a row twice when transactions ran it at the same time, on PostgreSQL and H2 (#1074): two workers could both claim one job. A condition on the table's own columns is now tested on the row itself.
- A foreign key annotated `@UK` is a `Metamodel.Key`, so `findBy`, `getBy` and `scroll` take it directly (#978).
- A `REQUIRES_NEW` or `NOT_SUPPORTED` block could read the entity cache of the transaction around it (#1037), and under Spring a block inside a `NOT_SUPPORTED` block could join that transaction.
- Valid SQL was refused or misread when a comment, a quoted identifier or a literal held an apostrophe or a comment marker, as in `-- the user's own row` or `mark = '--'`. The same goes for PostgreSQL's `#>` and `ESCAPE '\'`. The statement log showed the values after such an apostrophe as `?`.
- `withInlineParameters(true)` doubled the backslashes of a text value on databases that read them as they are.
- A template with a literal of thousands of characters failed with a `StackOverflowError`.
- A `@ProjectionQuery` projection failed with "No primary table specified" when counted or paged with a condition, or checked with `existsById`.
- On PostgreSQL, an `IN` list of one or two values could fail with "Expected 1 positional parameters, but found 2 instead", depending on the list the condition had before.
- The type index listed classes that implement a repository interface, so the native image build of a Spring application warned about each.

## [1.16.1] - 2026-12-17

A patch release around sealed entities and statement advice. A transaction at `REPEATABLE_READ` or higher reads a sealed entity as it was last written, a Single-Table entity is dirty-checked, a foreign key to a subtype refuses a row of another subtype, and a query caches entities as its template is configured. `@AcceptAdvice` is decided at the call site the log line names, the advice log reports a statement that runs outside the Spring transaction around it, and Kotlin 2.5 has a compiler plugin variant.

### Added

- Added Kotlin 2.5 support (#935): the `storm-compiler-plugin-2.5` variant, managed by the BOM, and the Kotlin 2.5 line in the Gradle plugin, which selects the variant and applies its bundled KSP.
- Added `unjoined-transaction` correctness advice (#938): a statement of a template without Spring's transaction integration, run inside a Spring transaction on the same data source, takes a connection of its own and commits on its own. SPI: `ExternalTransactionProvider.holdsConnection(DataSource)`.

### Changed

- The `repeated-select` and `repeated-write` advice of a performance log summary fits what each transaction ran (#949). A statement run at least twice per transaction says how many ran in each, `in 200 transactions, 16 in each`, and names a fix per transaction: one query or one batch. A statement run fewer than twice per transaction, in transactions that write, is the loop over units of work: it names no fix and is reported only where each execution takes 10 ms or more.
- The `idle-transaction` advice names the last statement of a transaction and the statement before its longest gap at their line of code, where that call site was already captured (#948).
- `storm-micrometer` depends on `micrometer-observation` 1.18.0, up from 1.17.2; Spring Boot applications keep the version Boot manages.

### Fixed

- Fixed a transaction at `REPEATABLE_READ` or higher reading a Single-Table or Joined Table entity as it was before an update (#951). A sealed entity was cached under its subtype and looked up under its sealed type; its subtypes now share one cache, kept for the sealed type.
- Fixed a Single-Table entity never being dirty-checked, so its update always wrote the full row (#951). An unchanged entity is no longer written and `@DynamicUpdate(FIELD)` writes the changed columns; Joined Table keeps writing both tables.
- Upgrade note: `@DynamicUpdate` for a sealed entity goes on the sealed interface and is refused on a subtype; it was read from the first permitted subtype. Code that asks a `TransactionContext` for an entity cache resolves a subtype with `RowIdentity.entityType` first.
- Fixed a query reading the entity cache retention and the default update mode from the defaults instead of from its template (#954), so `storm.entity-cache.retention` applied only to a cache a repository created first. Templates that share a transaction share its caches, each kept for the longest retention any of them asks for.
- Fixed a foreign key to a Single-Table subtype reading a row of another subtype as the subtype it declares, or failing on a `NULL` column with a message that suggested making the field nullable (#955). The select list carries the discriminator, and such a row fails with an error naming the field, the primary key and the subtype found.
- Fixed an inline foreign key to a Joined Table subtype, or a `fetch` of a reference to one, failing with a SQL error on every row (#955). It is refused when the entity is first used, with a message that points to a foreign key to the sealed type.
- Fixed a suspending `transaction { }` ignoring `@AcceptAdvice("idle-transaction")` on the method that runs it (#930).
- Fixed `@AcceptAdvice` depending on which caller ran first and, in suspending code, on what suspended before (#931). Advice is accepted on the entity, or at the call site its log line names: the method at that line or its class, and the repository method or interface after `->`.
- Upgrade note: `@AcceptAdvice` on a method further up the call path than the one the log line names no longer accepts; move it to that method, its class or the entity. `writes-without-transaction` is accepted on the entity only.

## [1.16.0] - 2026-12-01

A significant release, built around ease of use and performance. Search gains `suggest` and a match form per column that finds the same rows on every database and leaves the column bare where an ordinary index serves it. Semi-joins and anti-joins filter through related tables without adding rows, a join takes a condition or a predicate, a predicate compares two columns, and `update()` updates rows by condition. A refused constraint throws a typed `IntegrityViolationException`, an entity can be validated before the write, a transactional block reruns on a transient failure, and statement advice names what a statement, a transaction or a unit of work should change. Storm spends less time per statement and repositories on Java 24 run without reflection. Several changes alter behaviour code may rely on; the upgrade notes say how to adapt.

### Queries

- Added the `update()` builder, the UPDATE counterpart of `delete()` (#712). `set` names columns through the metamodel and increments `@Version`; it fires no entity callbacks, cannot set the primary key, the version or non-updatable fields, and needs a condition or `unsafe()`.
- `delete()` and `update()` take explicit joins on every database and refuse a joined inheritance hierarchy (#712). `SqlDialect.writeJoinSyntax()` replaces `supportsDeleteAlias()`.
- Added `semiJoin` and `antiJoin`, which filter rows by a related table without adding its rows, so no `distinct` is needed (#690). They filter `select()`, `delete()` and `update()`, nest through two to-many relations (#717), and may join the query's own table (#767), a table the query also joins (#903), or a table related through a foreign key both hold to a third table (#822).
- A path resolves through the query's own tables first, the root, its joins and the tables its foreign keys reach, and names a semi-joined table only where the query reaches it no other way (#909). A semi-join or anti-join on a table the query reaches itself states its condition on the join.
- An `or` or a `search` across several semi-joined tables renders as one `IN` over a `UNION`, or as an `EXISTS` per table where `SqlDialect.flattensInOverUnion()` says so (#786, #846).
- A typed join takes a condition, `on(Owner::class, ...)` in Kotlin, `on(Owner.class, it -> ...)` in Java; a left join keeps the rows without a match (#690). Where the table alone is ambiguous, a join, semi-join or anti-join takes a predicate stating the relation: `on(Transfer_.to.id eq Owner_.id)` (#824, #853).
- A predicate compares a column with another column, `Invoice_.vet eq Visit_.vet` in Kotlin, `where(Invoice_.vet, EQUALS, Visit_.vet)` in Java, in `where`, `having` and join conditions; a `SqlFunction` applies to either side (#847). Inside a semi-join or anti-join it may name an enclosing table, which correlates the subquery.
- Added `outer(...)`, which names a column of the enclosing query in a subquery: `subquery<Visit>().where(Visit_.pet.id eq outer(Pet_.id))`, `Metamodel.outer(Pet_.id)` in Java (#903). A path without it names the subquery's own tables.
- The root metamodel compares the row by its primary key: `Pet_ notInList pets` in Kotlin, `where(Metamodel.root(Pet.class), NOT_IN, pets)` in Java (#905). It takes entities or refs, compares with `outer(Pet_)`, and orders and groups by the key; a table without a primary key is refused.
- A path from an explicitly joined table joins what it reaches on demand (#843). Joins derived from a left join are left joins; a path from a table joined twice is refused, naming the joins.
- `whereExists`, `whereNotExists`, `havingExists` and `havingNotExists` select a constant, so an index on the joining key can answer them (#845).
- Added `exists()` to the query builder, which stops at the first matching row; the repository `exists` methods use it instead of `COUNT(*)` (#813).
- Added `orderFirst`, which sorts the rows matching a predicate first; a keyset `scroll` follows it (#693). `Scrollable.sortBy` and `sortByDescending` take a field of any table in the query.
- Added `SqlFunction`, a one-argument SQL function applied to a column or to both sides of a comparison, so a query matches the expression an index is built on (#694).
- Added `@QueryColumn` for a column a query names but the entity does not carry, such as a generated search column; `function` names the function that computed it (#743, #745). Schema validation accepts an unmapped generated column.
- An `IN` list binds as one array parameter where the database supports it, `id = ANY(?)` (#727). `storm.in_list` selects `auto` (default), `padded` or `exact`: `storm.in-list` in Spring Boot, `inList` in Ktor.
- `LocalDate`, `LocalDateTime` and `Instant` are accepted as primary key types (#750).
- Subtypes of a sealed entity declare foreign keys, and a Single-Table subtype is an entity of its own with its discriminator on every statement (#754). A Joined Table subtype is refused as a repository or a FROM table.

### Search

- Added `suggest`, the `search` for input typed as you go: every word matches at a word start, the same rows on every database, and an empty input matches no rows (#693).
- `search` and `suggest` take a match form per column, `anywhere`, `wordStart`, `prefix`, `prefixIgnoreCase`, `exact` or `exactIgnoreCase`, through `Match` in Java and top-level functions in Kotlin (#856). `prefix` and `exact` leave the column bare so an ordinary index serves them.
- A match has a `minLength`, three for `anywhere` and `wordStart`, two for the others. Until a word reaches it the column matches the whole input as its fallback; after that, shorter words filter only the rows longer words found. `withFallback(...)` and `withoutFallback()` change the fallback.
- `search` and `suggest` take words to ignore, `search(input, setOf("van", "de"), Owner_.lastName)`; an input of ignored words alone matches as an empty input (#741).
- A quote opens a phrase that runs to the next quote or the end of the input, so `"van der b` matches while typed; a quoted word is never ignored (#856).
- `search` and `suggest` filter in `where` and in a semi-join or anti-join condition, and rank in `orderFirst` (#919). `having` and the condition of a join that adds rows refuse them.
- Upgrade note: a `search` input of words under three characters, such as `va`, matches the start of the value and one character matches no rows; 1.15 matched them anywhere, which `anywhere(column, 0)` restores. An unclosed quote now opens a phrase, and `search` in `having` fails with a message naming `where`.

### Integrity and validation

- A write the database refuses for a constraint throws `IntegrityViolationException`, with a sealed `IntegrityViolation` per rule: `Unique`, `ForeignKey`, `Referenced`, `NotNull`, `Check`, `Length` or `NumericRange` (#879). Each carries the constraint, the table and the fields as metamodel keys, resolved through the schema loaded at startup; `SqlDialect.sqlFailureClassifier()` reads the database's errors.
- A null in a non-nullable field throws `IntegrityViolationException` instead of `SqlTemplateException`. The Spring mapper translates `Unique` to `DuplicateKeyException` and the other kinds to `DataIntegrityViolationException`.
- Added `validate(entity)` and `validateOrThrow(entity)` on entity repositories, which check nulls, string lengths and decimal digits against the columns without writing (#880). They need the schema loaded at startup.
- An integrity violation answers a web client with 400 for a value that breaks its own rule, 409 for a conflict with other rows and 500 for a refused null (#881): through `ErrorResponse` in Spring MVC, and `stormIntegrityViolations()` in Ktor `StatusPages` with a JSON body of the field errors.
- A row whose values its record's constructor rejects fails to load with a message naming its primary key (#883).
- Added `ORMTemplate.loadSchema()` and `storm.validation.schema_mode=load`, which load the schema without validating it. Validation accepts a unique index for a `@UK` field.
- Schema validation finds every relation an entity can map to, such as a partitioned table, a materialized view or a foreign table, where it reported `TABLE_NOT_FOUND` (#801).
- A dialect supplies its catalog queries through `SqlDialect.keyDiscoveryQuery()`, `foreignKeyDiscoveryQuery()`, `sequenceDiscoveryQuery()` and `indexDiscoveryQuery()`; `ConstraintDiscoveryStrategy.ALL_CONSTRAINTS` and `SequenceDiscoveryStrategy.ALL_SEQUENCES` are removed.

### Transactions and exceptions

- Added `TransientPersistenceException` for a deadlock or serialization failure, as the dialect's `SqlFailureClassifier` reads it (#863); lock wait timeouts and lost connections are not transient. `OptimisticLockException` extends it, and Spring translates it to `TransientDataAccessException`.
- Added `retries` to the transactional block, `transaction(retries = 2) { }` in Kotlin, `transaction(2, tx -> ...)` in Java (#864). The block reruns on a transient failure, one the commit reports included (#873), each attempt in a transaction of its own after a short jittered pause. A joining block, Spring-managed included, refuses a positive count.
- Cancelling the coroutine of a suspend `transaction { }` stops the statement it is blocked on and refuses further statements; the block completes with the `CancellationException` (#834). `Transaction.cancel()` does so from any thread, and an interrupted blocking block is refused its next statement (#835).
- A statement that fails after its transaction's deadline completes the block with `TransactionTimedOutException` on every driver (#858).
- A suspending `transaction { }` completes on the dispatcher that ran its block, so a saturated caller dispatcher no longer holds connections idle (#770).
- Optimistic lock conflicts, single-result failures, writes that affect no row and commit failures pass through the template's `ExceptionMapper` (#240); an unexpected row count throws `UnexpectedRowCountException` with both counts (#840). The transaction API's own exceptions stay Storm types.
- The Spring mapper translates these to `OptimisticLockingFailureException`, `EmptyResultDataAccessException`, `IncorrectResultSizeDataAccessException` and `IncorrectUpdateSemanticsDataAccessException`, and any other failure to `StormSystemException`, an `UncategorizedDataAccessException`.
- Upgrade note: with the starter's exception translation on, catch the Spring types above or `DataAccessException`, or read the Storm exception from the cause.
- Renamed `TransactionContext.takeFreshTransaction()` to `beginsTransaction()`; only custom transaction contexts are affected.
- `@StormTest` with rollback refuses a transaction that begins while another thread's or coroutine's transaction is open on the shared connection (#803).

### Writes

- Added bulk `removeById` for `Iterable` and `Stream` in Java and `Iterable` and `Flow` in Kotlin, with an optional batch size (#862). Like `removeByRef` it is idempotent, one `DELETE ... WHERE id IN (...)` per batch; batch `remove(entities)` stays strict.
- Java's fetching writes take a batch size: `insertAndFetchIds(Stream, batchSize)`, `insertAndFetch`, `updateAndFetch`, `upsertAndFetchIds` and `upsertAndFetch` (#867). A batch size below 1 throws `IllegalArgumentException`.
- Every multi-row statement stays within the batch size and the dialect's bind parameter limit; SQL Server takes 2098 parameters and 1000 rows per insert (#874).
- Batch writes accept a driver's `Statement.SUCCESS_NO_INFO`; a versioned or joined batch update that gets it throws a `PersistenceException`, as its conflict check cannot be verified (#862).

### Statement advice and logging

- Added statement advice, logged under `st.orm.sql.advice` and under every slow statement line (#704, #772): `distinct` over a to-many join, a limit without an order, page counts, deep offsets, unindexed search, `IN` lists in many lengths, missing indexes and unindexed foreign keys (#725, #731), entities past the design budget (#710), repeated statements, idle transactions (#728) and related writes outside a transaction (#730).
- Correctness advice always logs; performance and design advice log in development or as named in `storm.advice.categories`. `@AcceptAdvice` accepts a piece by anchor on an entity, method, class or repository (#707).
- Upgrade note: performance and design advice log under Spring Boot DevTools, Ktor development mode and `@StormTest`. Accept an intended piece with `@AcceptAdvice`, or set `storm.advice.categories`.
- Settings: `storm.advice.entity_budget.joins` and `.columns` (10 and 96), `storm.advice.repeat_floor` (50 ms) and `storm.sql_log.slow.transaction` (1 s of idle connection time).
- A piece of advice states the problem, then one line per part, `fix:`, `or:`, facts such as `at:` and `cost:`, and `see:` with the docs link. Repeat advice names the call site and the repository call, `ReminderService.kt:52 -> VisitRepository.findByPet`.
- `QueryContext.upsert()`, `Sql.upsert()` and `CapturedSql.upsert()` report a statement in the database's upsert form; `QueryContext.transactionId()` and `SqlLog.Statement.transactionId()` identify the transaction it ran in.
- A statement stopped by its transaction's cancellation logs one `DEBUG` line instead of a failed slow statement (#858).
- Upgrade note: log line labels end in a colon, `shape:`, `parameters:`, `comment:`, `advice:` and `graph:`; a log parser matching the old labels needs updating.

### SPI

- New for dialects and integrations: `SqlDialect.keepsPlanPerStatementText()`, `flattensInOverUnion()`, `upsertTakesGeneratedKeyOnUpdate()`, `maxIndexKeyBytes()`, `isUpsert()`, `enforcesColumnSizes()`, `substringIndex()`, `wordStartMatch()`, `maxInListElements()`, `arrayElementType()` and `arrayMembership()`; `SqlLog.Statement.transactional()` and `upsert()`, `QueryContext.transactional()`, `Sql.advisories()`, `Model.queryColumns()`, `Column.function()` and `ORMConverter.toDatabaseValue`.
- `TemplateString` values are `List<@Nullable Object>`. `RecordType.constructor()`, `RecordType.getAnnotation`, `RecordField.getAnnotation` and `RecordField.method()` are nullable: a sealed entity has no constructor and a query column no accessor.
- Upgrade note: an `ORMConverter` implements `toDatabaseValue` and a `QueryBuilderProvider` implements `updateFrom`. Code that constructs `SqlLog.Statement` or `CapturedSql` passes `upsert`, `transactional` and `transactionId`. A Kotlin library compiled against 1.15 that calls `transaction { }` or `transactionBlocking { }` with default arguments is recompiled, since `retries` changed their signatures.

### Kotlin API

- The Kotlin API takes a type argument where the call needs no `_` placeholder and a class literal where it would, such as `orm.selectFrom<Pet>()` and `orm.entity(User::class)` (#719). Ktor gains `entity(...)` and `projection(...)`.
- Removed `orm.entity<User>()` and `orm.projection<OwnerView>()`, Ktor forms included, which lost the primary key type (#721).
- Upgrade note: replace `orm.entity<User>()` with `orm.entity(User::class)` and `orm.projection<OwnerView>()` with `orm.projection(OwnerView::class)`.
- `eq`, `neq`, `inRefs` and `notInRefs` compare a path beyond a `Ref` with a ref, as they compare a foreign key field: `Visit_.pet.owner eq ownerRef` (#917).

### Runtime and native images

- On Java 24 and up, `repository()` returns a class Storm writes for the interface instead of a JDK proxy, so its methods call the repository without reflection (#790); Java 21 to 23 keep the proxy. Building Storm needs a JDK 24 or later Maven toolchain besides JDK 21.
- Reads and writes spend less time in Storm, most of all multi-row inserts and reads of many rows. The statement Storm executes is the driver's own rather than a proxy.
- Native images register sealed hierarchies (#754), `@GenerateMetamodel` result records (#764) and the Kotlin collections a `@Json` value can hold; a Ktor native image starts with its plugin's repositories (#689). On GraalVM for JDK 24 and up, repository classes are written during the build (#790).
- `storm-micrometer` depends on `micrometer-observation` 1.17.2, up from 1.15.4; Spring Boot applications keep the version Boot manages.

### Fixed

- Fixed `column(field, OUTER)` in a correlated subquery resolving to the subquery's own alias, which made the correlation a tautology (#842).
- Fixed a `LocalDateTime`, `java.sql.Date` or `java.sql.Time` field being written shifted by the JVM time zone's offset from UTC (#902); it is stored and read as written in any zone. Upgrade note: rows written by a JVM not running in UTC hold the shifted value and need a one-time correction.
- Fixed a `LocalTime` field losing its fraction of a second, now kept to the millisecond, and a `java.sql.Timestamp` field being bound to the millisecond.
- Fixed a `null` value in a template condition failing with `NullPointerException` instead of binding as SQL `NULL`.
- Fixed a `where` condition on a converted field binding the value without its converter (#760).
- Fixed the converter of a `@Json` field depending on classpath order with kotlinx.serialization and Jackson both present: kotlinx.serialization converts the types it has a serializer for, Jackson the rest (#764).
- Fixed `@Json(failOnUnknown = true)` on Jackson 3 and `failOnMissing = true` on Jackson 2 and 3 accepting JSON they should refuse (#409).
- Fixed the metamodel processors rendering a `@Convert` record component as an inline record (#756).
- Fixed a keyset scroll whose key is reached through one of two foreign keys to the same table reporting the path as ambiguous (#748).
- Fixed a repository method no implementation serves failing with `IllegalArgumentException` instead of an `UnsupportedOperationException` naming the method (#868).
- Fixed the Kotlin batch write flows, fetching flows included, splitting a batch size above 1000 at the default size (#867).
- Fixed `upsertAndFetchIds` and `upsertAndFetch` on SQLite returning no ids for a batch with generated keys.
- Fixed the callbacks of a `REQUIRED` or `NESTED` block inside a `NOT_SUPPORTED` block firing by the outer block's outcome (#864).
- Fixed the Spring exception mapper hanging on a failure whose causes form a cycle (#864).
- Fixed a transaction on a lost connection leaving the connection unclosed when restoring its settings failed.
- Fixed `TransactionDispatchers.shutdown()`, after which a suspending transaction was refused on Java 24 and up.
- Fixed a lazily resolved template setting failing with `NullPointerException: supplier` when several threads read it first at once, and call sites naming a GraalVM frame or skipping an application package under `st.orm.` (#782).
- Fixed a Spring Boot native image failing at startup when the performance log wraps a `@Scheduled` or listener entry point.
- Fixed `SqlCapture` dropping a statement that binds a `NULL` value (#752); `CapturedSql.parameters` is `List<@Nullable Object>`.
- Fixed a `@StormTest` script splitting a dollar-quoted string, so a `DO` block or function body with semicolons runs as one statement (#887).
- Fixed a converter error naming the field's type instead of the record that declares the field.
- Fixed a sealed entity ignoring the template's `TableNameResolver`, and the `SchemaResolver` receiving a Single-Table subtype instead of its sealed entity (#915). Resolvers, and a `ForeignKeyResolver` for a key to a sealed entity, receive the sealed interface as a `RecordType` with its subtypes' fields and no constructor.
- Fixed a path beyond a `Ref` failing with `Column not found for metamodel` in a query on a sealed entity, and matching no rows when rooted at one of its subtypes (#916).

## [1.15.0] - 2026-10-15

A minor release that matches text in the query builder, literally and ignoring case, passes optimizer hints, resolves the schema a table lives in per template, and lets an entity declare its own callbacks. Transactions hold to what they state: a joined block keeps its isolation and read-only promises, a deadline stops the next statement, and two callers on one connection are refused rather than queued. Several of these change behaviour that code may rely on; the upgrade notes say how to adapt.

- Added `CONTAINS`, `STARTS_WITH` and `ENDS_WITH` and their negations to `Operator`, with the Kotlin infix functions `contains`, `startsWith` and `endsWith` and their `not` forms (#610). They match literal text: the dialect escapes the characters its database reads as wildcards, through `SqlDialect.escapeLike`, and renders `LIKE ? ESCAPE '!'`, so `50%` or `a_b` matches exactly that text on every database.
- Added `EQUALS_IGNORE_CASE`, `CONTAINS_IGNORE_CASE`, `STARTS_WITH_IGNORE_CASE` and `ENDS_WITH_IGNORE_CASE` and their negations, with the Kotlin functions `eqIgnoreCase`, `neqIgnoreCase`, `containsIgnoreCase`, `startsWithIgnoreCase` and `endsWithIgnoreCase` (#623). They lower the column and the value alike, `LOWER(name) = LOWER(?)`, the same statement on every database; accents follow the column's collation. A plain index does not serve a lowered column, so the plain operators remain the choice on a column whose collation already ignores case.
- Added `search`, which matches the words of a search box input against one or more text columns: `search(input, Owner_.lastName, Owner_.address.city.name)` (#670). Every word must occur in one of the columns, ignoring case and matched literally; a quoted phrase is one word, and an input without words matches every row.
- `orderBy`, `orderByDescending`, `groupBy` and `fetch` take a first path followed by any further ones, so a call without a path no longer compiles (#679).
- Upgrade note: a call that passes its paths as an array, `orderBy(*paths)` in Kotlin or `orderBy(paths)` in Java, names its first path on its own, or calls `fetch(List)` for references. Code compiled against an earlier version is recompiled.
- Added `hint(...)` on the query builders, which passes an optimizer hint in the database's own syntax (#609): a `/*+ ... */` comment on MySQL, MariaDB 12.0 and later and Oracle, an `OPTION (...)` clause on SQL Server. PostgreSQL, H2 and SQLite have no hint syntax and leave it out. Dialects render hints through `SqlDialect.optimizerHint` and `applyOptimizerHintAfterKeyword`.
- Added `SchemaResolver`, set through `withSchemaResolver`, which resolves the schema an entity declares with `@DbTable(schema = ...)` per template, so tenants with schemas of their own share one set of entities; `SchemaResolver.mapping(...)` renames declared schemas. It applies to queries, joins, writes, SQL templates and schema validation. The models Storm caches per type are keyed on the template's resolvers and fetch plan, so templates with different table, column, foreign key or schema resolvers no longer share a model, and at most 64 configurations per type are held.
- Added `@EntityCallbacks`, which names the `EntityCallback` types that apply to an entity. Storm creates each through its no-argument constructor and applies it wherever the entity is written, under Spring, Ktor or a standalone template. Declared callbacks fire before registered ones, in the order listed, and a registered instance of the same type replaces the declared one. A type parameter that does not cover the entity, or a class Storm cannot create, is refused when the repository is created; the GraalVM feature and Spring AOT hints register the constructor.
- Added `ORMTemplate.current()`, the template of the operation whose entity callback is running, so the callback's own database work goes to the same database, connection and transaction. It is refused outside a callback.
- Added a list form of every "after" entity callback: `afterInsert(List)`, `afterUpdate(List)`, `afterUpsert(List)` and `afterRemove(List)`. Storm calls the list form a batch at a time; by default it calls the single-entity form per entity, so existing callbacks see every entity as before, and a callback that writes overrides it to handle a batch in a fixed number of statements.
- Upgrade note: where several callbacks apply to one batch, each receives the whole batch before the next one does, rather than taking turns entity by entity.
- Added `rows()` on a Kotlin `Flow<Window<R>>`: `windows(size).rows()` reads the windows as one flow of rows, with the connection free at every row and memory bounded by the window size. It replaces a `resultFlow` loop that the stream guard refuses because it queries per row; the Java form is `windows(size).flatMap(Slice::stream)`.
- The metamodel processors' warning for a nullable unique key can be suppressed with `"storm.nullable-unique-key"` in `@SuppressWarnings` in Java or `@Suppress` in Kotlin (#660). `scroll` on a nullable key is still refused at runtime.
- Storm reports at `DEBUG` what it registers of its own accord: the callbacks per entity type under `st.orm.callback`, the default converters under `st.orm.converter` and the type index results under `st.orm.discovery`. Routine validation progress moves to `DEBUG`; a success that validated types, and validation turned off by configuration, stay at `INFO`.
- A statement that reaches a transaction's connection while another caller holds it is refused with `Concurrent access on ...` rather than queuing (#635). Ownership follows the thread, or under a suspending `transaction { }` the coroutine, where `launch` and `async` children count as callers of their own.
- Upgrade note: statements run concurrently inside one transaction, from `launch` or `async` children or from another thread, now fail. Await each unit before starting the next, or give parallel work transactions of its own. `JdbcConnectionProviderImpl.ConcurrencyDetector` is removed; a connection provider uses `TransactionContext.connectionGuard()`.
- A joined block that states a stricter isolation level than the transaction it joins, or any level inside a transaction at the database's default, is refused with `IllegalTransactionStateException`, a `PersistenceException` that `MANDATORY` without a transaction and `NEVER` inside one now raise as well. The entity cache follows the transaction that owns the connection. The same rules hold under Spring-managed transactions.
- Upgrade note: such a block used to run silently at the enclosing level, and a default set with `setGlobalTransactionOptions` or `withTransactionOptions` counts as stated. State the level on the outermost block, open the inner block with `REQUIRES_NEW`, or leave its level unstated.
- A `readOnly = true` block inside a read-write transaction refuses the writes issued inside it, from enclosed blocks included, with `ReadOnlyTransactionException`. A read-write block inside a read-only transaction still joins it and is refused on write.
- A transaction sets the connection's read-only mode only when it requests a mode the connection does not have, and restores it before the connection returns to the pool; a transaction that requests no mode, the default, makes no read-only call.
- Upgrade note: `readOnly = false`, spelled out, now requests read-write and lifts a read-only connection. Leave the argument out where no mode is meant; an argument-less `setGlobalTransactionOptions()` resets the global default to no mode.
- A statement issued after its block's deadline is refused with `TransactionTimedOutException` before it reaches the database, rather than running on to the end of the block. The time left is rounded up to whole seconds. Under Spring, a timeout of zero is a deadline that has passed rather than no timeout.
- Upgrade note: a timeout surfaces from the first statement after the deadline, so the rest of the block no longer runs. Under Spring-managed transactions, a block whose deadline passes before its first statement, or that states `timeoutSeconds = 0`, fails with `TransactionTimedOutException`.
- A Kotlin result flow is cold: `resultFlow`, `getResultFlow` and `getRefFlow` run their statement when collection starts and close it when collection ends, so several flows can be built inside one transaction and a flow never collected holds nothing.
- Upgrade note: a flow's query runs where it is collected. A failure surfaces from `collect`, a flow collected twice queries twice, and a flow collected outside its transaction reads outside it. `resultStream` and `getResultStream()` still run when called.
- Each dialect quotes the words its database reserves, read from the database's own list on PostgreSQL, MySQL, MariaDB, Oracle and H2, and from the documentation for SQL Server and SQLite, so names such as `desc`, `rank`, `key` or `returning` no longer fail unquoted. H2 and Oracle quote nothing else, and keyword detection no longer depends on the JVM's default locale. The Technology Compatibility Kit fails on a reserved word a dialect leaves unquoted.
- Upgrade note: on H2 and Oracle, a column created quoted in lower case to match the quoting Storm used to apply, such as `"timestamp"` or `"position"`, no longer matches. Recreate it without quotes, or set `escape = true` on its `@DbColumn`.
- A group of predicates keeps its parentheses when combined: `a.or(b).and(c)` renders `(A OR B) AND C`, where it rendered `A OR (B AND C)` (#671). `and` and `or` no longer change the predicate they are called on.
- Upgrade note: a condition that relied on SQL's precedence states its group, `a.or(b.and(c))` in Java, `a or (b and c)` in Kotlin, and code that ignored the predicate `and` or `or` returned uses it.
- `TRUE()` and `FALSE()` render `1 = 1` and `1 <> 1`, so they work on SQL Server and on Oracle before 23 (#675).
- A MariaDB upsert of entities with a generated key reads their ids from the statement's `RETURNING` result, so `upsertAndFetchIds` and `upsertAndFetch` return every id on MariaDB 11.5 and later, where the driver's bulk protocol dropped the ids of updated rows (#607).
- A reference named in a query's fetch plan comes back loaded even when the row already holds an unloaded reference to the same record.
- A Kotlin `crossJoin` followed by bound values no longer fails with `Not enough bind hints` (#592). A join type without an ON clause refuses a join condition.
- `getResultCount()` on a select with a limit or GROUP BY works on SQL Server.
- A scroll window reads its cursor values from the row without selecting a column twice, appending only the columns the select list lacks; `Sql.cursorColumns()` reports where each value sits. Refs and custom select types scroll by an inline record key, and a key component holding an entity or projection is refused.
- The Gradle plugin refuses a KSP that does not pair with the project's Kotlin version, naming the plugin line to declare. Kotlin 2.2 needs no KSP line; the refusal covers Kotlin 2.0 and 2.1.
- Schema validation works with the Oracle driver 23.26 and later, where it failed with `ORA-17027: Stream has already been closed`.
- Schema validation no longer reports the columns of a view as nullable; views skip the nullability check.
- The Java API declares the nullability it already had, so Kotlin compiles against it without warnings: `ORMConverter` takes and returns nullable values, `AbstractRepositoryBeanFactoryPostProcessor.getOrmTemplateBeanName()` is `@Nullable`, and `transaction`, `withTransactionOptions`, `SqlLog.record` and `recordThrowing` may return `null`. Java callers see no change.

## [1.14.1] - 2026-09-12

A patch release around two fixes. A result stream keeps its connection to itself on every database, and the keyset reads are adjusted so that windows, the shape that leaves the connection free, can take a stream's place wherever a loop needs the database. A read-only transaction is a promise Storm holds on its own side rather than leaving to the driver: the writes it recognises are refused before they reach the database, and the transaction opens read-only on the server where the driver keeps the flag to itself.

- A result stream holds its connection consume-only until it is read to its end or closed, on every database. Inside a transaction the stream and every other statement share the transaction's connection, and what the driver does with a second statement differs: MySQL Connector/J rejects it, MariaDB Connector/J and the SQL Server driver first read the rest of the open result into memory, which turns a bounded stream into a whole-table list without any signal. Storm now refuses the statement itself, with a `PersistenceException` naming the open stream, the refused statement and the windows form, so a loop that passes its tests on H2 behaves the same in production on any dialect. A `Ref.fetch()` from inside the loop is named as such, with the fetch plan as the fix.
- Added `windows(size)` and `windows(scrollable)` to the query builders and repositories: the query runs in keyset windows over the primary key, or the key of the `Scrollable`, each window one closed statement, returned as a `Flow<Window<R>>` in Kotlin and a `Stream<Window<R>>` in Java. Between windows the connection is free, so the loop may query, fetch references and write, inside one transaction or with a transaction per window; a batched write per window costs one statement rather than one per row. The stream carries no database resource and needs no closing, and each window's `next()` token or cursor string resumes the iteration after it. A compound primary key is read from the mapped record, and a start position before a row is refused, since windows always continue after each other.
- For windows to resume and to run in either direction, a `Scrollable` states its ordering and its position as two things: the sort fields, in any number and each in its own direction, the key that breaks ties, with `descending()` for a newest-first key, and optionally the row to continue after or before. `backward()` is gone; `previous()` navigates, and every window comes back in the request's sort order, the one reached through `previous()` included. `hasNext` and `hasPrevious` say whether rows exist after and before the window. The sort and key values are read from the row alongside the result, so refs, projections read as another type and custom select types navigate like entities, and `scrollRef` joins `pageRef` on the repositories. Sort fields must not allow NULL values, checked the way the key is.
- A cursor string carries the position only, an opaque `Position` that says on which side of the row the request continues, under a fingerprint of the ordering. The ordering and the size stay in the request, so `Scrollable.of(key, size).sortBy(field).from(cursor)` replaces `fromCursor`, a client may ask for another size on the next request, and the `st.orm.scrollable.maxSize` property goes away. A refused cursor, malformed, from an earlier format, issued for another ordering or codec registry, or carrying a value of the wrong type, throws `InvalidCursorException`, a `PersistenceException`, so a web layer maps one exception to its "start over" response; a cursor issued before 1.14.1 is refused the same way.
- The offset reads line up with the windows. `Page` navigates with `next()` and `previous()`, which replace `nextPageable()` and `previousPageable()`, and `previous()` is `null` on the first page, on `Page` and on `Pageable`. `scroll(int)` is `slice(pageable)`, a page without the count query: the same `Pageable` as `page`, one row beyond the page size to decide `hasNext`, `hasPrevious` from the page number, and the request's `next()` and `previous()` to navigate; `slice` and `sliceRef` join `page` and `pageRef` on the repositories. `Slice` stays the shape `Page` and `Window` share and iterates over its content, so a loop reads `for (user in window)`, and `Order` is a top-level type that `Pageable` and `Scrollable` share.
- An offset read without an ordering of its own, such as `page(0, 20)`, works on SQL Server, whose `OFFSET` and `FETCH` are only valid after an `ORDER BY`: the dialect adds a constant ordering there, and the read stays as it was on the other databases.
- The reads in parts join the Technology Compatibility Kit: every dialect runs the keyset predicate with mixed directions, the previous-window order and flags, refs and reference sort fields, cursor round trips, slices, and pages with and without their count query.
- Read-only transactions join the Technology Compatibility Kit: every dialect runs a read-only transaction, a `REQUIRES_NEW` and a `NOT_SUPPORTED` frame writing on a connection of their own inside it, a joined `REQUIRED` frame that cannot lift the enclosing mode, and the connection leaving the transaction read-write for its next borrower. The refusal of a write in a read-only transaction is asserted where the driver carries the flag to the server, PostgreSQL, MySQL and MariaDB; the H2, SQL Server and Oracle drivers keep the flag to themselves, and the SQLite driver fixes the mode at connect time, so no read-only transaction opens on a pooled connection there. Two call-sequence tests state what Storm asks of a connection for the mode, under its own JDBC transactions and under Spring-managed ones.
- A write inside a read-only transaction is refused before it reaches the database. An `INSERT`, `UPDATE` or `DELETE`, through a repository or as a template, executed while the transaction owning the connection is read-only throws `ReadOnlyTransactionException`, a `PersistenceException`, on every database alike, where the outcome used to depend on the driver: MariaDB Connector/J carries the flag to the server only from 3.5.10, and the H2, SQL Server and Oracle drivers keep it to themselves, so the write executed and committed without a signal. The mode is that of the transaction owning the connection, so a joined `REQUIRED` block inside a read-only transaction is read-only whatever it declares, a `REQUIRES_NEW` or `NOT_SUPPORTED` block has its own, and a Spring-managed `@Transactional(readOnly = true)` is honoured the same way. A statement of undefined operation, such as a stored procedure call or a `MERGE`, still reaches the database, which refuses it where the driver carries the mode; the Technology Compatibility Kit asserts both layers apart. Read-only transactions keep committing, since rolling them back would swallow a leaked write instead of surfacing it.
- A read-only transaction is opened read-only on the server where the driver does not do it. `SqlDialect.readOnlyTransactionStatement()` names the statement, and Storm sends it as the first statement of every read-only transaction it opens, under its own JDBC transactions and under Spring-managed ones alike; the Oracle and MariaDB dialects return `SET TRANSACTION READ ONLY`, since the Oracle driver keeps the connection's flag to itself and MariaDB Connector/J carries it only from 3.5.10, while the PostgreSQL and MySQL dialects leave it to their drivers, which already carry the flag, rather than spend a round trip repeating it. Oracle joins the databases whose refusal the Technology Compatibility Kit asserts. Inside a Spring transaction Storm did not open, the transaction manager's `enforceReadOnly` setting covers the same ground.
- The Gradle plugin applies KSP itself, so `plugins { kotlin("jvm"); id("st.orm") }` is the entire Kotlin setup on Kotlin 2.3 and newer. The bundled KSP version is only preferred, so a KSP version the build declares wins the classpath, and an already applied KSP is left untouched; Kotlin 2.0–2.2 keep applying their paired KSP builds explicitly, guided by the same instructive failure as before. The Gradle property `storm.autoApplyKsp=false` opts out of the automatic application.
- Upgrade note: with `st.orm` on a root project's classpath, a subproject that declares `id("com.google.devtools.ksp") version "..."` now fails resolution with "the plugin is already on the classpath". Drop the version there: the subproject inherits the classpath's KSP, and Storm still defers to it. On Kotlin 2.0 and 2.1 the inherited KSP is the bundled one, which does not pair with those Kotlin lines; declare the paired version once in the root project's plugins block with `apply false`, which beats the bundled preference.
- A suspending `transaction { }` or `withTransactionOptions { }` whose coroutine context carries no scoped options inherits the defaults of the calling thread, set with `withTransactionOptionsBlocking`, before falling back to the global ones, as the blocking variant already did. A coroutine bridged from a servlet thread with `runBlocking` therefore follows what a filter declared for the request, such as `readOnly = true` for a GET, without the application carrying the declaration across itself. Scoped options in the coroutine context keep winning over the thread's, and explicit arguments over both; a bridge that switches dispatchers before its first transaction pins the thread's defaults with an argument-less `withTransactionOptions { }`.

## [1.14.0] - 2026-09-02

A quality release: a smaller, more coherent API, and SQL that is correct on every dialect Storm supports rather than on the permissive ones, held there by a Technology Compatibility Kit that every dialect runs.

- A join widens the query: from the join onward every clause accepts paths from any entity in the query, so referencing a joined table needs no separate method. `whereAny`, `whereAnyRef`, `whereAnyBuilder`, `havingAny`, `groupByAny`, `orderByAny`, `orderByDescendingAny`, `andAny` and `orAny` are removed, and `and` / `or` inherit the query root. A path on an entity the query does not carry fails when the query is built, naming the entity, the root, and the paths that pin the table where it appears more than once.
- Added `widen()` and `narrow(rootType)`, the two directions made explicit; renamed `typed(pkType)` to `typedId(pkType)`; `fetch(...)` comes right after `select()`, before any join, enforced at compile time. Kotlin's `select { }` and `delete { }` blocks are widened from the start and carry the chained builder's clause vocabulary.
- A grouping states an identity, and the generator emits the columns that express it. `groupBy(User_.city)` emits `GROUP BY c.id` on PostgreSQL, MySQL, SQLite and H2, and every column of the referenced key on SQL Server and Oracle, which do not resolve functional dependency from a key. The relationship, the key beyond it, the root's own key and a reference all state the same identity; any other path groups by its value. A grouping that determines nothing is refused when the query is built, on every dialect rather than only the ones that would notice.
- Every dialect runs the same Technology Compatibility Kit. The new build-time `storm-dialect-tck` module holds 146 conformance tests over entity repository, polymorphic, schema validation and multi-column expression behavior, and all seven dialects run all four of them; fourteen behaviors used to run on H2 alone, the most permissive dialect in the set, among them the key chains where a key is a reference the mapper has to flatten rather than a column. Where dialects legitimately differ they state a capability once and pin their own statement text, and a drift guard fails naming any statement a dialect can reach but has not pinned. A dialect that cannot do something demonstrates that it refuses cleanly rather than being silently exempt.
- The engine leaves the application's compile classpath. `storm-core` is `provided` on the library modules and `runtime` on the Spring Boot starters, so completion and imports offer exactly one `EntityRepository`, one `ORMTemplate`, one `QueryBuilder`: the facade's. Creating a template without the engine on the runtime classpath names the missing `st.orm:storm-core` dependency instead of surfacing as a `NoClassDefFoundError` at the first statement.
- The integration contract moves to `st.orm.spi` in storm-foundation: `ExceptionMapper`, `ExceptionContext`, `SqlOperation`, `QueryObserver`, `QueryContext`, `StatementOrigin`, `SqlCommenter` and the cursor codecs; `SqlTemplateException` joins `PersistenceException` in `st.orm`. Transaction bridging, `RefFactory` and the dialect surface stay engine SPI in `storm-core`. `QueryTemplate.dialect()` is removed from the Java API, the facade builders drop `connectionProvider` and `transactionTemplateProvider` in favor of `SpringOrmTemplate.builder(dataSource, beanFactory)` and `springOrmTemplateBuilder(dataSource, beanFactory)`, `QueryObserver.onTransaction` receives `st.orm.TransactionOptions`, and `@StormTest` injects `SchemaValidation` rather than the engine's validator.
- A placeholder swallowed by a string literal is refused. A value interpolated inside quotes renders as the literal text `'?'`, which is valid SQL, so the value binds to the position of the next placeholder and every parameter after it shifts; where the count balances, the statement runs against the wrong arguments and returns results that look ordinary. A statement that binds more positional parameters than it exposes placeholders is now refused when it is built, and the Kotlin compiler plugin reports it in the editor where it is written. `inlineParameters` remains the explicit opt-in for inlining.
- The SQL log is configured per log and named after the two loggers it writes to: `storm.sql-log.performance.*` for the performance log (`st.orm.sql.perf`), which says what a unit of work cost the database, and `storm.sql-log.slow.*` for the slow statement log (`st.orm.sql.slow`), which names the execution that cost too much. The old flat keys are removed rather than mapped. The Ktor DSL, the HOCON keys, the system properties and the Spring types follow: `StormPerformanceLogFilter` and `StormPerformanceLogEntryPointPostProcessor`.
- Added the slow statement log: each execution whose database time exceeds a threshold reports at `WARN`, carrying the statement, the rows, and how the execution compares to what its shape typically costs (`typically 6.0 ms, 306x`) and binds (`parameters 32 (typically 3)`). Values render at `TRACE` only and lines are rate-limited per shape. The threshold derives from the performance log when it has none of its own. Database time is measured to the statement's return everywhere, so the summary, `SqlCapture.duration` and the slow line agree.
- The SQL log is retunable while the application runs: `SlowStatementLog.threshold(Duration)` and `limit(int)` land on the next execution, and the performance log reads its settings per unit of work. Where the actuator is on the class path, the `storm` endpoint reads and sets both halves (`GET` / `POST /actuator/storm`).
- `@StormTest` runs each test inside a database transaction that is rolled back afterwards, so tests no longer observe each other's writes. Transaction blocks demarcate with savepoints inside it; `rollback = false` opts a class out.
- `@StormTest` and `@DataStormTest` run on the database the application deploys on: `database = POSTGRESQL` (or `MYSQL`, `MARIADB`, `MSSQL_SERVER`, `ORACLE`) starts a Testcontainers-managed container once per JVM and gives each test class a freshly created database inside it. The database's Testcontainers 2 module and JDBC driver stay out of `storm-test`'s dependencies, and a test that names a container database fails naming both when one is missing. `TestDatabase.POSTGRESQL.container()` exposes the shared container, and `createDatabase()` a database of your own.
- The public API is JSpecify null-marked, and the jakarta annotations are gone from Storm's signatures, so `jakarta.annotation-api` is no longer a dependency. JSpecify itself is optional: compilers and analysis tools read the annotations from bytecode. Kotlin callers get real `T` / `T?` types where the Java surface used to be platform types, and the generated nullable metamodel chain compiles on Kotlin 2.1+.
- `Projection<ID>`'s type argument is a checked contract instead of a phantom parameter: `ID` is the projection's row identity type, which for a foreign-key-typed primary key is the referenced table's key. Record validation rejects a declaration the record contradicts, and the rule that a foreign key must not be an auto-generated primary key applies to entities only.
- The implementation is sealed: `st.orm.core.template.impl` and `st.orm.core.repository.impl` are exported to Storm's own modules only, and storm-kotlin's `impl` packages are `internal` throughout, including the `Flow` operators that collided with their kotlinx.coroutines namesakes. All five Kotlin modules compile in explicit API mode; the coroutine-aware SQL log recording the Ktor plugin shares is the one exception, behind `@InternalStormApi`.
- Added `OrmTemplateFactory` to the Spring Boot starters: one bean that composes a fully integrated `ORMTemplate` wherever the application defines its own template beans. Failure translation follows `storm.exception-translation.enabled` per data source, observations resolve their conventions from each data source's JDBC URL and report the template's name as `storm.database`, and a customize block applies application-specific composition without touching the integration SPI.
- The Ktor plugin closes its composition gaps against the starters: `storm.observations.semanticConventions = otel` selects the OpenTelemetry conventions per database, and a `customize` slot applies application-specific composition after the integration is wired. Observer composition is shared with the starters through `QueryObservers` in storm-micrometer.
- Storm-initiated transaction blocks resolve the Spring manager that owns their data source, covering `JdbcTransactionManager`, a `JpaTransactionManager` backed by it, and a `JtaTransactionManager` where no resource-bound manager claims it. An option a manager refuses is reported against the option passed to the block, and a connection that arrives with auto-commit disabled fails naming the two possible causes and the fix.
- What a transaction block joins, and which blocks share a connection, follows from the block structure rather than from what happens to be bound at the time. A `REQUIRED` block inside a `NOT_SUPPORTED` or `NEVER` block opens a transaction of its own, `MANDATORY` and `NEVER` are checked against the block the enclosing code declares, and data source consistency is checked per physical transaction, so an audit write can go to a second database from inside a transaction on the first.
- Added `manualCommitConnections()`: a template declares that its `DataSource` hands out connections with auto-commit already disabled, and the non-transactional paths manage auto-commit accordingly.
- The `and` and `or` combinators root at their operands' least common root, so a cross-root conjunction is one clause rather than an escalation to `whereBuilder { }`. On a narrow builder the combination is unsatisfiable and is rejected at the call site, at compile time.
- The Java and Kotlin facades close their remaining parity gaps. Kotlin's path-based `where` and `whereRef` clauses accept `Navigable` paths, so navigation-only nodes reached through a `Ref` compile in both languages; Java's `where(path, record)` bounds the record by `Data`. Kotlin's `findRefBy` drops two unused type parameters, `findAllRefBy(field, values)` accepts any value type, and `Templates` gains the named `param(name, Calendar, TemporalType)` variant. `hasOrderBy()` is no longer public API, and the two-argument `selectFrom(fromType, selectType)` renders the select list from the FROM table, so `selectType` may be any record shape over those columns.
- The `select { }` and `delete { }` blocks add the remaining clause forms: `where(records)`, `where(path, records)`, `where(path, operator, values)`, `whereRef(path, refs)` and the descending order template. `whereRef` works inside `whereBuilder { }` too.
- Transaction observations go through an observation convention, `StormTransactionObservationConvention`, the way query observations always did, and the Ktor plugin forwards them. Query observations carry the shape identity as the low-cardinality `storm.shape` key value, cached per compiled template. The shape identity uses the full 64 bits it is declared with and renders as sixteen hex digits.
- Both metamodel processors reject a cycle of non-Ref foreign keys at compile time, naming the cycle and the fix, and converge on one contract: the Java processor generates the `<Type>NullableMetamodel` chain variant, and KSP sources components from the primary constructor, contributes abstract properties only for sealed interfaces, and escapes keyword-named properties. The Java processor registers with Gradle as an aggregating incremental processor, and the Gradle plugin wires it into every source set, so entities in test sources get a metamodel.
- The `@DataStormTest` slice imports every auto-configuration the starters register in production, verified by a parity test, and provides `JdbcTemplate`, `JdbcClient` and Testcontainers service connection support.
- `StormConfig.sqlShapingKeys()` exposes the configuration keys whose values affect the generated SQL, and the template cache key includes exactly these. `SqlLog` carries the diagnostics API only: summary rendering lives in `SqlLogRenderer` and call-site capture in `CallSiteCapture`, both internal, and the hydration shape is gone from summary rows.
- The deliberately paired artifacts, `storm-java21` / `storm-kotlin`, the two Spring Boot starters, `storm-jackson2` / `storm-jackson3` and the two metamodel processors, ship the same fully qualified names, one half per class path. Each half bans its twin through a maven-enforcer rule.
- Fixed `getResultCount()` counting the rows a select returned instead of executing a count query; page totals are inferred from it and `QueryBuilder.append` is removed.
- Fixed grouping by a reference resolving to its own column rather than to the referenced table's key.
- Fixed `@GenerateMetamodel` living where the processors could not find it, Java record entities missing from the type index, and a missing type index passing unreported.
- Fixed Storm-initiated transaction blocks failing to find a `JpaTransactionManager`: matching is JPA-first, ambiguity fails fast naming the candidates, and the auto-configuration orders after the JDBC and Hibernate managers.
- Fixed an explicitly set dialect being dropped back to discovery by `withConfig`, and discovery silently picking the first candidate; resolution is lazy and reports the candidates by name.
- Fixed static caches pinning classes, class loaders and data sources, which kept redeployed applications alive.
- Fixed compiler-folded constant interpolations reaching the SQL as text rather than as parameters, template keywords dispatching inside identifiers rather than on word boundaries, and unknown interpolation-safety modes passing silently; the compiler plugin marker is now required.
- Fixed `Metamodel.KeyDelegate.isNullable()` always returning false through the documented factory, so nullability now derives from the underlying field.
- Fixed the JSON converters sharing one mapper cache across field types, dropping the annotations Java propagates to a record component's backing field, accessor or constructor parameter, and writing `@Json` fields with the runtime rather than the declared type. Fixed the outer `RefFactory` not being restored after nested deserialization, and compound primary key `Ref` objects failing to deserialize.
- Fixed MariaDB sequences going undiscovered during schema validation, and `@StormTest` sharing one database across test classes.
- Fixed `SqlCapture` losing statements across Kotlin coroutine boundaries and skipping an action that returns no row; storm-kotlin-test gains a blocking `recording { }` scope and the Ktor test scope captures for real.
- Fixed Ktor named databases not inheriting plugin-level configuration, an unclaimed named lookup passing silently, the SQL log not binding to `application.conf`, and the plugin closing pools it did not create.
- Fixed unknown validation-mode values skipping schema validation with only a boot warning and silently escalating record validation; a typo now fails fast naming the accepted values.
- Fixed the slow log's per-shape rate limit skipping the executions it has no shape for, which is where a degraded database could flood it.
- Fixed error messages and API docs naming methods that exist on no surface, the PostgreSQL, MariaDB and MSSQL JDBC drivers leaking onto consumers' classpaths at compile scope, published POM metadata pointing at the wrong organization, and the CLI accepting unknown commands.


## [1.13.1] - 2026-08-07

- Fixed the Java API and the `Any` variants rejecting navigation-only paths (beyond a `Ref`): every clause parameter now accepts `Navigable`, and the new `Navigable.asMetamodel()` resolves a node to its column.
- Fixed template fragments degrading a beyond-`Ref` path to a bind parameter instead of resolving the column.
- Fixed schema validation resolving the SQL dialect by classpath order instead of from the database product.
- Fixed the Kotlin compiler plugin interpolating the wrong operands when a template lambda uses string concatenation.
- Fixed row mapping for reference-resolving statements (`fetch(...)`) read through a custom query executor: the public mapper overload accepts the resolved reference paths.
- Column resolution errors name the cause and the candidates: an ambiguous short-form reference lists the paths that pin it, and a reference to a table outside the query says so, naming the query root.

## [1.13.0] - 2026-08-01

Feature and performance release: write sets, `Ref` navigation and resolution in queries, compiled query plans, GraalVM native images, the Storm Gradle plugin, Java transaction parity, SQL logging, and Micrometer observability, with the read, write and transaction hot paths leaner throughout.

- `EntityCallback.beforeDelete` / `afterDelete` are renamed `beforeRemove` / `afterRemove`. A Java override without `@Override` compiles and stops being called, so search for the old names.
- "After" callbacks observe what the calling method reports: `*AndFetchId(s)` the entity carrying the assigned key, `*AndFetch` the row as read back, the void methods the entity as sent.
- Integration points are instance-scoped: `ORMTemplate.builder(...)` composes `connectionProvider`, `transactionTemplateProvider`, `exceptionMapper` and `queryObserver`, `transaction { }` binds to the first template used inside the block, and templates no longer enlist in Spring transactions based on classpath presence. `@EnableTransactionIntegration` and the Spring `ServiceLoader` providers are removed; use `springOrmTemplate(...)` or the starter.
- Models are null-marked by default, aligning Java with Kotlin and JSpecify. A bare `@FK` joins INNER, `@Nullable @FK` joins LEFT.
- Spring Boot: SQL failures translate to Spring's `DataAccessException` hierarchy. Update catch blocks and rollback rules, or set `storm.exception-translation.enabled=false`.
- Ktor is upgraded to 3.4.3, moving storm-ktor to the Kotlin 2.3 toolchain; the other modules stay on Kotlin 2.0. `storm-ktor-koin` is removed in favor of Ktor's built-in dependency injection.
- Added write sets (`orm.writeSet()`, Kotlin also `orm.writeSet { }`): one write action over a mixed-type entity collection, ordered by foreign key dependencies and batched per type. `insert` and `upsert` extend to the transitively reachable unsaved entities; `update` and `remove` write exactly what is passed.
- Added `getResultGroupedBy` / `getResultGroupedByRef`: the one-to-many read grouped during hydration in a single query, typed through the new `TypedMetamodel`.
- Added navigation through `Ref` foreign keys in queries (`User_.city.country.name`), joining the referenced table on demand; nodes beyond a reference are navigation-only (the new `Navigable`).
- Added `select().fetch(User_.city)`: the query resolves the named references in place of their foreign key columns, so `Ref.fetch()` returns without querying. `Ref.getOrThrow()` reads one without querying and fails where the plan does not cover it.
- Added compiled query plans (`QueryTemplate.plan(...)`, `QueryBuilder.plan()`): a template is processed once into a reusable `QueryPlan` and bound per execution. Repositories reuse cached plans for their fixed-shape operations.
- Added SQL logging: statements on the `st.orm.sql` logger (DEBUG, values at TRACE) and per-call summaries on `st.orm.sql.perf` through `sqlLog { }`, `SqlLog.open(...)`, `storm.sql-log.*` and the Ktor slots. Replaces the removed `@SqlLog` annotation.
- Added GraalVM native image support: reachability metadata, Spring AOT hints and AOT-participating repository scanning for Spring Boot, and a storm-core GraalVM feature for Ktor and plain JVM applications.
- Added the Storm Gradle plugin (`id("st.orm")`, Gradle 8.5+): imports the BOM, adds the language-path dependencies, wires the metamodel processor and matching compiler-plugin variant, and sets the preview flags; configuration-cache compatible.
- Added programmatic transactions for Java (`Transactions.transaction(...)`) with the semantics of Kotlin's `transaction { }`, a shared transaction vocabulary in storm-foundation, a Spring bridge that joins `@Transactional` transactions, and `Transaction.onCompletion(committed)`.
- Added `storm.query` and `storm.transaction` Micrometer Observations (new storm-micrometer module), auto-bound by the Spring Boot starters and the Ktor plugin, with opt-in OpenTelemetry semantic conventions and trace-context SQL comments.
- Added `@EnableStormRepositories`, the `@DataStormTest` test slice (new storm-spring-boot-test-autoconfigure module), and starter auto-configurations shared by both stacks.
- Added to the Ktor plugin: repositories and the template through Ktor's built-in dependency injection, multiple databases via `database("name") { }`, and the `transactional { }` route DSL.
- Performance: batch inserts emit a single multi-row `INSERT ... VALUES`, retrieving generated keys in one round trip on every capable dialect; single-row reads skip the stream pipeline, cached entities skip column decoding, eager reads skip the fetch-size hint, and the dirty-check, statement-build, expression-binding and result-mapping paths allocate less. Transactions restore connection isolation and read-only settings only when a block changed them, saving two round trips on PostgreSQL.
- Changed: records are constructed through generated instantiators instead of reflection, removing the last reflective call from row mapping.
- Changed: `groupBy` and `orderBy` resolve a path to the columns a predicate on it uses. A foreign key contributes its own column(s) without joining the referenced table, an inline record its component columns, and `Visit_.pet.id` names `visit.pet_id`.
- Changed: Spring repository scanning is single-sourced in storm-spring with the Kotlin bindings in `st.orm.spring.kotlin`; one starter per application.
- Fixed transaction callbacks inside an externally managed transaction firing when the block returned rather than when the transaction completed, so `onCommit` could report a commit that Spring then rolled back.
- Fixed multi-column key comparisons rendering as row-value tuples, which MariaDB does not index in an UPDATE or a DELETE: batches of keyed updates were quadratic in the table and prone to deadlock.
- Fixed entity callbacks being skipped on the dialect-specific key-returning insert paths (PostgreSQL, MariaDB, SQL Server), and `upsertAndFetchIds` failing on SQL Server with an auto-generated primary key.
- Fixed entity-typed primary keys: row identity in the entity cache, refs and write sets no longer depends on non-key columns round-tripping exactly, and `findAllById` / `whereId` resolve when the key entity's table appears twice in the join graph.
- Fixed the metamodel in both generators: a reference metamodel's value is nullable in Java, matching KSP; `@Json` columns are addressed by their stored type; field types resolve from the canonical constructor.
- Fixed the dynamic proxy interface order of monitored resources, keeping GraalVM proxy registrations valid; hardened schema metadata queries and `Ref` deserialization.

## [1.12.1] - 2026-07-12

- Fixed metamodel references to components of compound primary keys resolving to the underlying columns.
- Fixed repository lookups by a `Ref` primary key (`Entity<Ref<T>>`): the reference was bound instead of the key it carries.
- Website and documentation updates.

## [1.12.0] - 2026-07-06

Feature release centered on the reified Kotlin query API. Breaking changes are accepted with no deprecation shims (1.12 policy).

- `QueryBuilder`, `JoinBuilder`, and `TypedJoinBuilder` are now abstract classes (were interfaces) so they can host reified members; recompile against 1.12.
- Schema validation now defaults to `fail` in the Spring Boot starters and the Ktor plugin; set `storm.validation.schema_mode` / `schemaMode` to `warn` or `none` to relax.
- Added a reified Kotlin query API: reified joins (`innerJoin<Rating>().on<Movie>()`, `innerJoin<Owner, Pet>()`), selects (`select<R, _, _>`, `selectFrom<T, R>`), repository lookup (`entity<T, ID>()`), and `Query` result terminals (`resultList<T>()`, `resultFlow<T>()`, and friends).
- Added `findBy` / `getBy` / `findAllBy` repository shortcuts (and `Ref` variants) for Java 21.
- Added the `storm-ktor-koin` module: `Application.stormModule()` bridges the ORM template and auto-registered repositories into Koin.
- Ktor: repositories auto-register when the `Storm` plugin is installed (`stormRepositories { }` is now optional); added a `migration { }` hook that runs before schema validation.
- Foreign keys now follow key chains, resolving to the referenced key's columns for dependent one-to-one relationships; FK columns are schema-validated through the chain.
- Dependency-aware join ordering fixes forward alias references that PostgreSQL rejected when outer joins are present; JSpecify `@NonNull` is now recognized for record-component nullability.
- Typed joins onto projections resolve by table match; ambiguous foreign-key joins now fail fast with a descriptive error instead of a silent first match.
- Fixed `@Json` binding to PostgreSQL `jsonb`, H2 natural-key upserts, and `@StormTest` script splitting on semicolons inside comments and literals.
- Spring Boot 4 auto-configuration compatibility.

## [1.11.6] - 2026-07-01
- Kotlin 2.4 support: added the `storm-compiler-plugin-2.4` variant built against the Kotlin 2.4.0 compiler API.
- Fixed `@Convert` on an embedded (`@Inline`) component field failing on save.

## [1.11.5] - 2026-06-27
- Documentation and tooling release.
- Corrected the quick-start install command to `npx @storm-orm/cli` (the previously documented `@storm/cli` package does not exist on npm).

## [1.11.4] - 2026-06-27
- Improved handling of `NULL` for optional results in `Query` and `QueryBuilder` (Java and Kotlin) so optional single-result lookups behave consistently.
- Optimized object mapping for value types, reducing per-row mapping overhead.

## [1.11.3] - 2026-05-30
- Added `validateSchema(Predicate<...>)` / `validateSchemaOrThrow(...)` overloads on `ORMTemplate`.
- Added `validateAndReport(Predicate, strict)` / `validateReportAndThrow(...)` on `SchemaValidator` for filter-based validation.

## [1.11.2] - 2026-04-09
- Added the `storm db` command group for managing a global database connection library.
- Added multi-database MCP support (`storm mcp add/list/remove`).
- Added optional read-only data access via the `select_data` MCP tool.

## [1.11.1] - 2026-04-01
- Added `Slice<R>` as the common base for `Window` (cursor-based scrolling) and `Page` (offset pagination).
- Added `findAllRef()` on `EntityRepository` / `ProjectionRepository`.
- Added `select(predicate)` / `selectRef(predicate)` convenience methods.

## [1.11.0] - 2026-03-27
- Added the cursor-based scroll API (`Scrollable`, `Window`, `MappedWindow`).
- Added opaque cursor serialization (`CursorCodec`, `CursorFactory` SPI).
- Added the SQLite dialect module (`storm-sqlite`).

## [1.10.0] - 2026-03-14
- Added the Kotlin compiler plugin (`storm-compiler-plugin`) for the SQL Template DSL, replacing the `storm-kotlin-validator` lint rules with compile-time wrapping.
- Added multi-dollar string support in SQL templates.
- Added built-in offset-based pagination (`Page`, `Pageable`).

## [1.9.1] - 2026-03-07
- Fixed the repository scanner registering non-`Repository` interfaces in scanned packages.

## [1.9.0] - 2026-03-05
- Added the `storm-bom` module for centralized dependency version management.
- Added the `storm-test` module with the `@StormTest` JUnit 5 extension and `StatementCapture`.
- Added Spring Boot starter auto-configuration.

## [1.8.2] - 2026-02-13
- Added transaction-scoped, cache-first lookups; `Ref.fetch()` now checks the cache before querying.
- Raw update queries now invalidate the cache for the affected entity type.

## [1.8.1] - 2026-01-29
- Entity cache enabled in read-only transactions and disabled for `READ_UNCOMMITTED`.
- Primary-key-based cache lookups instead of full entity equality checks.

## [1.8.0] - 2026-01-28
- Added SQL template caching and template-generation metric logging.
- Separated SQL template compilation and binding stages.

## [1.7.2] - 2026-01-09
- Clean entity cache after nested transaction rollback.
- Cleaned up the extension-functions API.

## [1.7.1] - 2025-12-30
- Support for custom field types and kotlinx.serialization (Jackson or kotlinx).
- Serializability for entities and projections; entity-level dirty checks for updates.

## [1.6.2] - 2025-11-02
- Allow a primary key to be a `Ref`.

## [1.6.1] - 2025-10-04
- Fixed `WhereProcessor` for PK/FK combinations; improved join inclusion and JDBC time-type handling.

## [1.6.0] - 2025-09-13
- Added sequence-based ID generation strategy and entity-to-ref conversion.

## [1.5.0] - 2025-08-19
- Added Kotlin coroutine support, programmatic transactions, and `Flow` support.

## [1.4.0] - 2025-08-11
- Made Kotlin a first-class citizen; set the Kotlin baseline to 2.0.21.
- Clients now explicitly include the `storm-core` module.

## [1.3.8] - 2025-07-06
- Reflection performance improvements; scope-limited alias resolution.

## [1.3.7] - 2025-06-29
- Added parameter inlining for `SqlTemplate` and a `SqlTemplate` customizer.

## [1.3.6] - 2025-05-31
- Added Kotlin extension functions for convenient repository access.

## [1.3.5] - 2025-05-26
- Eliminated annotations from the metamodel; added a nullable reference method.

## [1.3.4] - 2025-05-18
- Full support for compound primary keys; improved nullability checks and ordering.

## [1.3.3] - 2025-05-05
- Refactored `SqlInterceptor` to use `ScopedValue`.

## [1.3.2] - 2025-05-03
- Aligned entity and projection repositories with existing persistence APIs; auto-register Jackson modules.

---

For releases prior to 1.3.2, see the
[GitHub Releases](https://github.com/storm-orm/storm-framework/releases) page.

[1.17.0]: https://github.com/storm-orm/storm-framework/releases/tag/v1.17.0
[1.16.1]: https://github.com/storm-orm/storm-framework/releases/tag/v1.16.1
[1.16.0]: https://github.com/storm-orm/storm-framework/releases/tag/v1.16.0
[1.15.0]: https://github.com/storm-orm/storm-framework/releases/tag/v1.15.0
[1.14.1]: https://github.com/storm-orm/storm-framework/releases/tag/v1.14.1
[1.14.0]: https://github.com/storm-orm/storm-framework/releases/tag/v1.14.0
[1.13.1]: https://github.com/storm-orm/storm-framework/releases/tag/v1.13.1
[1.13.0]: https://github.com/storm-orm/storm-framework/releases/tag/v1.13.0
[1.12.1]: https://github.com/storm-orm/storm-framework/releases/tag/v1.12.1
[1.12.0]: https://github.com/storm-orm/storm-framework/releases/tag/v1.12.0
[1.11.6]: https://github.com/storm-orm/storm-framework/releases/tag/v1.11.6
[1.11.5]: https://github.com/storm-orm/storm-framework/releases/tag/v1.11.5
[1.11.4]: https://github.com/storm-orm/storm-framework/releases/tag/v1.11.4
[1.11.3]: https://github.com/storm-orm/storm-framework/releases/tag/v1.11.3
[1.11.2]: https://github.com/storm-orm/storm-framework/releases/tag/v1.11.2
[1.11.1]: https://github.com/storm-orm/storm-framework/releases/tag/v1.11.1
[1.11.0]: https://github.com/storm-orm/storm-framework/releases/tag/v1.11.0
[1.10.0]: https://github.com/storm-orm/storm-framework/releases/tag/v1.10.0
[1.9.1]: https://github.com/storm-orm/storm-framework/releases/tag/v1.9.1
[1.9.0]: https://github.com/storm-orm/storm-framework/releases/tag/v1.9.0
[1.8.2]: https://github.com/storm-orm/storm-framework/releases/tag/v1.8.2
[1.8.1]: https://github.com/storm-orm/storm-framework/releases/tag/v1.8.1
[1.8.0]: https://github.com/storm-orm/storm-framework/releases/tag/v1.8.0
[1.7.2]: https://github.com/storm-orm/storm-framework/releases/tag/v1.7.2
[1.7.1]: https://github.com/storm-orm/storm-framework/releases/tag/v1.7.1
[1.6.2]: https://github.com/storm-orm/storm-framework/releases/tag/v1.6.2
[1.6.1]: https://github.com/storm-orm/storm-framework/releases/tag/v1.6.1
[1.6.0]: https://github.com/storm-orm/storm-framework/releases/tag/v1.6.0
[1.5.0]: https://github.com/storm-orm/storm-framework/releases/tag/v1.5.0
[1.4.0]: https://github.com/storm-orm/storm-framework/releases/tag/v1.4.0
[1.3.8]: https://github.com/storm-orm/storm-framework/releases/tag/v1.3.8
[1.3.7]: https://github.com/storm-orm/storm-framework/releases/tag/v1.3.7
[1.3.6]: https://github.com/storm-orm/storm-framework/releases/tag/v1.3.6
[1.3.5]: https://github.com/storm-orm/storm-framework/releases/tag/v1.3.5
[1.3.4]: https://github.com/storm-orm/storm-framework/releases/tag/v1.3.4
[1.3.3]: https://github.com/storm-orm/storm-framework/releases/tag/v1.3.3
[1.3.2]: https://github.com/storm-orm/storm-framework/releases/tag/v1.3.2
