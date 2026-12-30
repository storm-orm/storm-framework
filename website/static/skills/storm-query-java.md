---
name: storm-query-java
description: Write Storm queries in Java with the QueryBuilder, covering joins, predicates, ordering, pagination, keyset scrolling, and Ref navigation. Use for any read query in Java.
---

Help the user write Storm queries using Java.

**Write queries with Storm's QueryBuilder and operator-based predicates, never JPQL, `CriteriaBuilder` or `EntityManager.createQuery()`.** Storm can run on top of JPA, but its queries go through its own API.

## Key Imports

```java
import st.orm.template.QueryBuilder;              // Query builder
import st.orm.Operator;                           // EQUALS, NOT_EQUALS, LIKE, IN, IS_NULL, etc.
import static st.orm.Operator.*;                  // Static import for operator constants
import st.orm.Metamodel;                          // Generated metamodel fields (User_, City_, etc.)
import static st.orm.Metamodel.outer;             // outer(City_.id): a column of the enclosing query in a subquery
import st.orm.Ref;                                // Reference with deferred loading
import st.orm.Page;                               // Offset-based pagination result
import st.orm.Pageable;                           // Pagination request
import st.orm.Scrollable;                         // Keyset scrolling cursor (single type param: Scrollable<T>)
import st.orm.Window;                             // Keyset scrolling result (Window<R>)
```

**Never import from `st.orm.core.*`.** Those are Storm's internal core-engine packages. The Java API lives in `st.orm.repository` and `st.orm.template`. `st.orm.Operator` is an interface with static constants, static-importable like an enum; the full list is under **Predicate Operators**.

Ask what data they need, filters, ordering, or pagination.

**DI preference: constructor-inject repositories in Spring Boot projects** (see /storm-repository-java). Use `orm.entity(T.class)` and `orm.repository(T.class)` lookups only in standalone (non-DI) contexts and tests. In DI environments, write queries on injected repository instances.

**Layering rule: follow the codebase's existing convention first.**
- If handlers already use repositories directly, or a service layer is consistently in place, match that style rather than introduce a competing one.
- Absent a clear stance (new code, greenfield), promote controller → service → repository. Controllers never inject repositories: all data access flows through services, which own the transaction boundaries (e.g. `@Transactional` on service methods) and return view-model types.
- Never mix styles. Layer-skipping controllers undermine the service layer's cross-cutting concerns (transactions, caching, authorization).

## API Design: Builder Methods vs Convenience Methods

Repository/entity methods fall into two categories.

**Builder methods** return `QueryBuilder` for composable, chainable queries. They never execute immediately:
- `select()`: build SELECT queries
- `selectRef()`: build SELECT queries returning Refs
- `selectCount()`: build COUNT queries
- `update()`: build UPDATE queries that `set` columns on the rows a condition selects
- `delete()`: build DELETE queries

The `select(predicate)` / `delete(predicate)` shorthands are Kotlin-only. In Java, chain `.where(...)` on the builder.

Terminal operations: `.getResultList()`, `.getSingleResult()`, `.getOptionalResult()`, `.getResultStream()`, `.windows(size)`, `.getResultCount()`, `.exists()`, `.getResultGroupedBy(path)`, `.getResultGroupedByRef(path)`, `.page()`, `.scroll()`, `.executeUpdate()`

**Load parents with their children (one-to-many) as a projection with `@ProjectionOf` and a `List`.** An entity describes a table; a projection of it describes what a read returns, is read-only and takes its mapping from the entity. Parents without children are part of the result, the parents can be paged, and a child can have a list of its own:
```java
@ProjectionOf(Owner.class)
record OwnerView(Integer id, String lastName, List<PetView> pets) implements Projection<Integer> {}

@ProjectionOf(Pet.class)
record PetView(Integer id, String name, Ref<Owner> owner) implements Projection<Integer> {}

// In the repository of Owner
default Page<OwnerView> pageView() {
    return select(OwnerView.class).page(Pageable.ofSize(20).sortBy(Owner_.lastName));
}
```
- Reuse the projection the parent already has. There is at most one `OwnerView` for `Owner`, declared next to the entity, and projections are built from each other. A long list, or one that few reads need, goes in a variation named after it, `CityWithOwners`. See **One Entity per Table, One Projection for Its Lists** in the Storm rules before adding a class.
- `@ProjectionOf` takes the table and the columns from the entity: every component except a list has the name of a component of the entity or names its path, and there is no `@DbTable` or column name. A name the entity does not have is a compile error. A component is a primary, foreign or unique key where the entity's is, so leave out `@PK`, `@FK` and `@UK`.
- A component with another name, or a column of a table the entity refers to, names its path: `@Nullable @Projected("owner.lastName") String ownerLastName`. The path is the one of the metamodel, `Pet_.owner.lastName`, also through a `Ref`, and the component is nullable where a foreign key on the path is. Use it for a flat row instead of a class with a select template, and leave the annotation out where the name is the same. Such a projection is the foreign key of another projection with `@ProjectionOf` only; elsewhere refer to it as a `Ref`.
- The source can also be a `Projection` or `Data` type that maps a table or view, or a `Projection` with `@ProjectionQuery`, such as one that counts per parent. It is never a type with `@ProjectionOf` itself.
- The list needs a mapped `@PK` on the projection that declares it. It holds the rows that refer to the projection: the child entity has an `@FK` to the parent entity, which the child projection holds as a `Ref`.
- Many-to-many needs no annotation: `List<Role> roles` in `UserView` reads through the join entity when that entity's primary key is its two foreign keys (`UserRole` in /storm-entity-java).
- `@Projected` names the connection where the rules above give no single answer. `through` is the entity whose rows connect the list: a join entity with a key of its own (`@Projected(through = Review.class) List<Product> reviewed`), or one of two join entities. The path is the foreign key to follow, from the elements or from the `through` entity: for `Visit(vet, assistant)`, `@Projected("assistant") List<VisitView> assisted`, for `Follow(follower, followed)`, `@Projected(value = "followed", through = Follow.class) List<User> followers`, and for rows two foreign keys away, `@Projected("pet.owner") List<VisitView> visits` in a projection of `Owner`. An element is in the list once, however many rows lead to it. To get one element for every connecting row, list the connecting rows themselves.
- To read the columns of a join entity itself, list it: `List<GrantedRole> grants` with `record GrantedRole(Role role, Instant grantedAt) implements Data {}` as a projection of `UserRole`.
- **A list only reads.** Create, change or remove a link by writing the entity that holds the foreign key: a `Pet` with its `owner`, `new UserRole(user, role)`. Never add to a list to write.
- Choose the type of each relationship by what the other row is to this one. A foreign key alone does not tell: a pet belongs to its owner, while a city is a property of an owner.
  - The children, which belong to this row: a list of their projection, `List<PetView> pets` in `OwnerView`. The entity `Pet` holds its `Owner`, which is then read and serialized again for every pet. Use the entity only when the children are changed and written back, or when it holds the parent as a `Ref`. An entity has no lists, so an element with a list of its own is always a projection.
  - The parent, which this row belongs to: a `Ref` to the entity, `Ref<Owner> owner` in `PetView`. The list reads that key in any case, and a read of one pet knows its owner. `Owner` there is joined and repeated for every pet, and `OwnerView` there is a compile error.
  - A row that describes this one, such as the `City` of an owner: the entity, also when another projection lists the owners. Use a projection only when the related entity is wide or brings many joins.
  - Many-to-many: a list of the entity, `List<Role> roles`. A `Role` does not refer to the user, so nothing repeats. Do not add a projection for it.
  - Rows that only refer to this one and can be many, such as the owners of a city: no list. Query them, or add a variation for the one read that shows them, `CityWithOwners` with `List<OwnerView> owners`. `OwnerView` stays as it is.
- The component is a `List`, not a `Set`, `Map` or array.
- A type with `@ProjectionOf` implements `Projection<ID>`. One that no foreign key or `Ref` refers to and no `ProjectionRepository` reads, such as the element of a list, can implement `Data` and leave out a primary key that nothing uses.
- A list is complete, holds an element once, and is ordered by the primary key of its elements. Sort or filter it where you use it, with a stream. For the first few of many children, or a condition that changes per call, query the children. For a few per parent over many parents, make a `Projection` with `@ProjectionQuery` (`ROW_NUMBER()`, or a fixed `WHERE`) the source of the elements.
- `getResultStream()` is refused; use `getResultList()`, `page`, `slice` or `windows`.
- A list has no metamodel path. Filter parents by their children with a semi-join: `select(OwnerView.class).semiJoin(Pet.class).on(Owner.class)` and conditions on `Pet_`.
- A query that needs only the fields of the projection can start from it: `orm.projection(OwnerView.class).findAll(where(OwnerView_.lastName, EQUALS, "Davis"))`. In the repository of the entity, select it: `select(OwnerView.class)`.
- A query can filter and sort by columns the projection leaves out: `owners.select(OwnerView.class).where(Owner_.telephone, IS_NOT_NULL)` in the repository of the entity takes every path of the entity. A query that starts from the projection takes `Owner_` paths after `widen()`, but only for columns of the entity's own table: `Owner_.address.city.name` fails there unless the projection reads the city. Do not add a component for a column that only a condition needs.
- Each list is read by one statement for all parents. `@Projected(joined = true) List<PetView> pets` reads it in the statement of its parents instead, which saves a round trip. Use it only for a projection read a few rows at a time (one row, a page) with short lists; a read of many parents is slower with it. One list per projection can carry it.

**Group the children you query with `getResultGroupedBy(path)`.** It groups the results by a related record, typically the parent entity of a foreign key, into an unmodifiable, insertion-ordered `Map<Parent, List<T>>`. Use it for children that a condition selects, or that are needed as entities. A parent without a matching child is not in the map.
- The same select runs (single query, no SQL change); the grouping happens during hydration.
- Repeated parents are materialized once and grouped by instance identity, so the join's duplication is not paid during hydration.
- The grouping does not depend on row order: a parent collects its children wherever they fall in the result set.
- Without an `orderBy()` the map and its lists follow the order the database returns. Order by what you want ordered, not by the parent path: `orderBy(User_.city.name, User_.email)` gives the cities alphabetically with their users by email.
- The path must resolve non-null for every result.
- `getResultGroupedByRef(path)` returns `Map<Ref<Parent>, List<T>>` with keys compared by primary key. For eager entity paths the keys are loaded refs (`getOrNull()` returns the already-materialized record). For `Ref` foreign-key fields it groups on the foreign key without fetching the parent; `findAllByRef(map.keySet())` fetches the parents in one query when needed.

```java
// The users of a domain, by city
Map<City, List<User>> usersByCity = orm.entity(User.class)
    .select()
    .where(User_.email, LIKE, "%@example.com")
    .getResultGroupedBy(User_.city);
```

**Convenience methods** execute immediately and return results directly:
- `findById()`, `findByRef()`, `findAll()`, `findAllRef()`, `findBy()`, `findAllBy()`, `getById()`, `getByRef()`, `getBy()`, `count()`, `exists()`, `remove()`, `removeById()`, `removeByRef()`, `removeAll()`, `removeAllBy()`, `page()`, `pageRef()`, `scroll()`

**`remove` acts on what you hold; `delete` builds a query.** `remove` operates on entities or ids you already have and executes immediately. `delete` builds a query that finds and deletes rows by criteria and returns `QueryBuilder`. Updates split the same way: `update(entity)` writes an entity you hold, and the `update()` builder sets columns on the rows a condition selects (see **Bulk DELETE/UPDATE**).

**Prefer the simplest approach that works.** Three query levels, from simplest to most powerful:

| Level | Approach | Best for |
|-------|----------|----------|
| 1 | Convenience methods (`findBy`, `findAllBy`, `removeAllBy`, `countBy`, `existsBy`) | Simple lookups and operations |
| 2 | Builder chained (`select().where(...)`, `update().set(...).where(...)`, `delete().where(...)`) | Most application queries needing ordering, pagination, or joins |
| 3 | SQL Templates (/storm-sql-java) | CTEs, window functions, database-specific features |

### When to use each, and when NOT to

| Need | Use (simplest) | Don't use (unnecessarily complex) |
|------|----------------|-----------------------------------|
| All rows as list | `findAll()` | `select().getResultList()` |
| Filter by single field | `findAllBy(field, value)` | `select().where(field, EQUALS, value).getResultList()` |
| Single by unique key | `findBy(key, value)` | `select().where(key, EQUALS, value).getOptionalResult()` |
| Count by field | `countBy(field, value)` | `selectCount().where(field, EQUALS, value).getSingleResult()` |
| Exists check | `existsBy(field, value)` | `countBy(field, value) > 0` |
| Delete by field | `removeAllBy(field, value)` | `delete().where(field, EQUALS, value).executeUpdate()` |
| Set columns on rows not read | `update().set(...).where(...).executeUpdate()` | a second, partial entity for the table, or an `orm.query(sql("UPDATE ..."))` template |
| Parents with their children (one-to-many) | a projection with `@ProjectionOf` and a `List` | a query per parent in a loop (N+1), manual grouping after `getResultList()`, or JSON aggregation |
| Children that a query selects, grouped by parent | `select().where(...).getResultGroupedBy(parentPath)` | manual grouping after `getResultList()` |
| Filtered + **ordering/pagination** | `select().where(...).orderBy(...).getResultList()` | convenience methods (can't add ordering) |
| Filtered + **joins** | `select().innerJoin(...).on(...).getResultList()` | convenience methods (can't add joins) |
| Filtered + **streaming** | `select().where(...).getResultStream()` (consume-only) or `.windows(size)` (loop may query/write) | convenience methods (return List, not Stream) |
| Aggregates, CTEs, window functions | SQL Template (/storm-sql-java) | QueryBuilder (can't express these) |

**Escalate only when the simpler level cannot express what you need.** If you need ordering, you need Level 2. If you need CTEs or window functions, you need Level 3.

**Level 1: convenience methods** (execute immediately, no terminal needed):
```java
var users = orm.entity(User.class);
Optional<User> user = users.findBy(User_.email, email);
List<User> list = users.findAllBy(User_.city, city);
long count = users.count();
```

**Level 2: builder** (returns `QueryBuilder`; chain ordering, pagination and a terminal):
```java
List<User> list = users.select()
    .where(User_.city, EQUALS, city)
    .orderBy(User_.name)
    .getResultList();
```

Compound filters:
```java
List<User> result = users.select()
    .where(it -> it.where(User_.city, EQUALS, city)
            .and(it.where(User_.birthDate, LESS_THAN, LocalDate.of(2000, 1, 1))))
    .orderBy(User_.name)
    .getResultList();
```

A predicate as a value, to store, reuse or pass to a repository method. `Predicates.where` takes the same arguments as `it.where` and needs no lambda:
```java
import static st.orm.template.Predicates.where;

var adults = where(User_.city, EQUALS, city)
        .and(where(User_.birthDate, LESS_THAN, LocalDate.of(2000, 1, 1)));

List<User> found = users.findAll(adults);
long count = users.count(adults);
List<User> page = users.select().where(adults).orderBy(User_.name).limit(20).getResultList();
```
`find`, `get`, `findAll`, `count`, `exists`, `select`, `delete` and `removeAll` take a predicate, and so do `where`, `having` and `orderFirst` on the query builder. `having(predicate)` is how a `HAVING` clause gets an `OR` without a template.

Builder quick reference:
- Nested paths: `User_.city.country.code` with the appropriate operator.
- Ordering: `.orderBy(User_.name)`, `.orderByDescending(User_.createdAt)`.
- Limit/Offset: `.limit(10)`, `.offset(20)`.
- Pagination: `.page(0, 20)` or `.page(Pageable.ofSize(20).sortBy(User_.name))`.
- Scrolling (keyset): `.scroll(Scrollable.of(User_.id, 20))`. Never combine it with `orderBy()`: the `Scrollable` manages ORDER BY (see **Keyset Scrolling**).
- Streaming: `.getResultStream()` is consume-only while rows remain; a loop that queries or writes per row uses `.windows(size)` (see **Streams and the Connection**).
- Explicit joins: `.innerJoin(Entity.class).on(OtherEntity.class)`, `.leftJoin(Entity.class).on(OtherEntity.class)`, `.rightJoin(Entity.class).on(OtherEntity.class)`.
- A condition on the join: `.leftJoin(Pet.class).on(Owner.class, it -> it.where(Pet_.name, EQUALS, "Leo"))` adds the condition to the resolved foreign key. On a left join it keeps the rows without a match, which the same condition in `where` would drop. The condition is a filter on the joined rows; a term equating a key states a relation, and a relation of two keys is one predicate in place of the table, `innerJoin(Transfer.class).on(it -> it.where(Transfer_.to.id, EQUALS, Owner_.id).and(it.where(Transfer_.pet.id, EQUALS, Pet_.id)))`, never the table with the second key as its condition. A filter on top goes in the same predicate. In the condition, a path of the joined entity names the joined rows, also where the query's own table refers to that entity.
- Compare a column with a column of the query by passing a path in place of the value: `.where(Visit_.vet, EQUALS, Visit_.pet.regularVet)`, in `where`, `having` and a join condition, on a semi-join or anti-join as well; a predicate also states the relation of a join in place of the table, `on(it -> it.where(Invoice_.pet, EQUALS, Visit_.pet).and(it.where(Invoice_.vet, EQUALS, Visit_.vet)))`. A key compares with a key to the same table, and the key beyond a foreign key is that key, `Pet_.owner.id` is `p.owner_id`; never write such a comparison as a template.
- Filtering by related rows: `.semiJoin(Pet.class).on(Owner.class)` keeps the rows with a related row matching the conditions that name it, each once; `.antiJoin(Visit.class).on(Pet.class, it -> it.where(Visit_.description, EQUALS, "rabies shot"))` keeps the rows without one.
- Result type: `.select(City.class)` returns a type the query joins, by a foreign key or an explicit join, or a projection with `@ProjectionOf` the root entity or a joined one. Any other class takes a template, `.select(Summary.class, sql("..."))`, whose columns fill the class by position. `orm.selectFrom(User.class, City.class)` follows the same rule.

**Auto-join types follow FK nullability.** A `@FK` record component is non-null by default, so its auto-join is an INNER JOIN. Mark the component `@Nullable` (JSpecify `org.jspecify.annotations.Nullable` or `jakarta.annotation.Nullable`) when the FK column allows NULL; that produces a LEFT JOIN. If generated SQL shows INNER JOIN where you expect LEFT JOIN, the entity's FK component is missing `@Nullable`.

**Cross-entity pitfall: put the query on the target entity's repository.** Selecting a different entity type from the wrong root repository can fail with "Cannot find alias for column" when both entities have columns with the same name (e.g., `id`).

**Always prefer entity/metamodel-based QueryBuilder methods over SQL template strings.** SQL templates are an escape hatch for what the QueryBuilder cannot express. Three rules:

1. **Code-first:** If it can be done with QueryBuilder methods (joins, where, orderBy, groupBy, having), do it in code. Never use a template string for a `WHERE` clause that could be a `.where(field, EQUALS, value)`, or an `ORDER BY` that could be `.orderBy(field)`.
2. **Metamodel in templates:** When you do need a template fragment (e.g., for `COUNT(*)` in a select clause), still use metamodel references inside it (`${User_.email}`, not `"email"`). This keeps column references type-safe and refactor-proof.
3. **Full SQL last resort:** Use a full `SELECT ... FROM ...` SQL template only for totally custom queries (CTEs, UNIONs, window functions) that the QueryBuilder cannot build at all. Even then, use bind variables (`${value}`) and metamodel references (`${Entity_.field}`).

Write templates as `sql("...")`. The Storm compiler plugin rewrites each `sql(...)` call at compile time.

**Template joins are a code smell: fix the entity.** A template ON clause (`.innerJoin(T.class).on(sql("..."))`) or a full `orm.query(sql("..."))` for a join that follows a database FK constraint means the entity model is missing an `@FK` annotation. Add `@FK` (with `Ref<T>` for PK fields, full entity for non-PK fields); the join becomes `.innerJoin(Entity.class).on(OtherEntity.class)`, pure code. A template join is justified only when the database has no FK constraint.

**Projections join like entities.** `.on(ProjectionType.class)` resolves the foreign key by matching the referenced entity's table against the projection's table. When several foreign keys reference that table the join is ambiguous: Storm fails with an error naming the candidate fields. State the key as a predicate: `.innerJoin(Transfer.class).on(it -> it.where(Transfer_.to.id, EQUALS, Owner_.id))`.

## Predicate Operators

Operators (static constants of `st.orm.Operator`): `EQUALS`, `NOT_EQUALS`, `LESS_THAN`, `LESS_THAN_OR_EQUAL`, `GREATER_THAN`, `GREATER_THAN_OR_EQUAL`, `LIKE`, `NOT_LIKE`, `CONTAINS`, `NOT_CONTAINS`, `STARTS_WITH`, `NOT_STARTS_WITH`, `ENDS_WITH`, `NOT_ENDS_WITH`, `EQUALS_IGNORE_CASE`, `NOT_EQUALS_IGNORE_CASE`, `CONTAINS_IGNORE_CASE`, `NOT_CONTAINS_IGNORE_CASE`, `STARTS_WITH_IGNORE_CASE`, `NOT_STARTS_WITH_IGNORE_CASE`, `ENDS_WITH_IGNORE_CASE`, `NOT_ENDS_WITH_IGNORE_CASE`, `IS_NULL`, `IS_NOT_NULL`, `IS_TRUE`, `IS_FALSE`, `IN`, `NOT_IN`, `BETWEEN`.

**An operator takes a fixed number of values, and the compiler checks it.** `IS_NULL` and `IS_NOT_NULL` take none, `BETWEEN` takes a lower and an upper bound, `IN` and `NOT_IN` take a list (`List.of(a, b)`, not loose arguments), and every other operator takes one value. A path comparison always names its operator: `.where(User_.city, EQUALS, city)`, `.where(User_.role, IN, roles)`, `.where(User_.deletedAt, IS_NULL)`.

**Compare a foreign key with the entity or a `Ref`, never its id.** `.where(User_.city, EQUALS, city)` compares by FK: pass the entity directly, without converting it to a `Ref`. A `Ref<T>` goes to `whereRef`, with the same operators. When you only have an ID (e.g., from a URL parameter), create a `Ref` instead of a dummy entity with empty fields:
```java
.whereRef(User_.city, EQUALS, Ref.of(City.class, cityId))   // ✅
// ❌ new City(cityId, "", null)
```

**Pass the whole list to `IN`.** Never chunk ids by hand, build one query per key, or write the list into a template to control the shape.
- On a database that binds a list as one array parameter (`id = ANY(?)`), `IN`, `findAllById` and `whereId` render one statement whatever the list's length. The database plans and caches one statement for a varying number of keys, faster than a placeholder per value.
- Elsewhere each value has a placeholder.
- Where a database's plan cache fills with the different lengths, `storm.in_list` set to `padded` renders a placeholder per value, padded to the next power of two. It changes no result, and it forgoes the array parameter where the database has one, which is faster.
- The `in-list-shapes` advice says when to set it. It is reported once a statement has run with eight different list lengths: in the advice log in development, on a slow line in production. A database that keeps no plan per statement text gets none, since every length costs it the same there.
- `storm.in_list=exact` keeps a placeholder per value everywhere.

**Search text goes through `CONTAINS`, `STARTS_WITH` or `ENDS_WITH`, never through `LIKE`.** Text a user typed can hold `%`, `_`, `[` or a backslash, which `LIKE` reads as wildcards or escapes, differently per database. The text operators escape it for the dialect and add the wildcards themselves, so `.where(User_.name, CONTAINS, query)` matches exactly what was typed.
- Never build a pattern such as `"%" + query + "%"`, and never write an escape helper.
- Keep `LIKE` for patterns the code writes itself.
- The text operators apply to a single `String` column. Case sensitivity follows the column's collation, as it does for `LIKE`.

**Text compared whatever its case goes through the `IGNORE_CASE` operators, never through a `LOWER(...)` template.** `EQUALS`, `CONTAINS`, `STARTS_WITH` and `ENDS_WITH` follow the column's collation. A database whose default collation ignores case answers them differently from one whose collation does not.

`EQUALS_IGNORE_CASE`, `CONTAINS_IGNORE_CASE`, `STARTS_WITH_IGNORE_CASE` and `ENDS_WITH_IGNORE_CASE`, with their `NOT_` forms, have the database lower both sides. The text ones still match their text literally: `.where(User_.name, CONTAINS_IGNORE_CASE, query)`.
- A search box and a lookup by email address or user name want these. A code, a token or an id compared exactly wants `EQUALS`.
- They ignore case only. Accents follow the column's collation: ignored on a database whose default collation ignores accents, compared as they are elsewhere.
- A plain index does not serve the lowered column. Where an index must serve the lookup, index the lowered expression, or keep the plain operator on a column whose collation already ignores case.

### Search

**A search box goes through `search`, never through hand-built `CONTAINS_IGNORE_CASE` chains.** `.where(it -> it.search(input, Owner_.lastName, Owner_.address.city.name))` takes the input as the box receives it. It returns a predicate, so it combines with `.and()` and `.or()`.
- Whitespace separates the words, and a quote at the start of a word opens a phrase that runs to the next quote or to the end of the input, so a phrase matches while it is being typed; a quote inside a word is an ordinary character.
- Every word must occur in at least one of the columns, ignoring case, literally.
- An empty input matches every row.
- Never split the input, reduce over the words or special-case the empty box in application code.
- A word that occurs in a large share of the rows, such as `van` in a list of last names, narrows nothing and drops the rows without it: name it in the set of words to ignore, which every `search` and `suggest` overload takes after the input. `it.search(input, Set.of("van", "de", "der"), Owner_.lastName)` matches `van berg` on `berg` alone. Ignored words compare ignoring case; a quoted word is never ignored; an input of ignored words alone matches as an empty one; the fallback and the ranking still see the whole input. Keep the set a constant next to the box, and never strip the words from the input in application code.
- To search the rows related to each row, such as an owner's pets, semi-join the related table and name its column: `.semiJoin(Pet.class).on(Owner.class).where(it -> it.search(input, Owner_.lastName, Pet_.name))`. Each word may then match a different related row, and every owner comes back once. Columns of several semi-joined tables may share one search, each answered by its own table's rows. A related column takes no fallback, `anywhere(Pet_.name).withoutFallback()`, where a short input would add weak matches through the related table: until a word reaches the column's `minLength`, three by default, the column leaves the statement with its semi-join.

**A search box that queries as the user types goes through `suggest`, not `search`.** An auto-complete, a typeahead or any box that fetches on every keystroke uses `.where(it -> it.suggest(input, Owner_.lastName, Owner_.address.city.name))`. It takes the same input, columns, match forms and words to ignore as `search` and reads the input the same way; it differs in two defaults only, the same on every database: it matches at a word start, and an empty input matches no rows.
- Every word matches at the start of a word: the start of the value, or the text after a space, a hyphen, an apostrophe, an opening parenthesis, a slash, a colon, a period or a comma. `marie` suggests "Anne-Marie"; `son` does not suggest "Davidson", which `search` finds.
- Each column states its `minLength`: three for `anywhere` and `wordStart`, two for `prefix`, `exact` and their `IgnoreCase` forms, which are narrow on their own. Until a word reaches it, the column matches the whole input as one word in its fallback, by default as the start of the value, ignoring case: `de va` suggests "De Vaal", `up` suggests "Upton" but not "Van Upton". Once a word reaches it, the column takes every word, a shorter one narrowing the rows the longer word found. An empty or one-character input matches no rows, so the box never fetches a whole table on the first keystroke. `search` follows the same rules, except that an empty input matches every row. Never pad, drop or filter short words or the empty input in application code: `suggest` does it.
- A related column takes no fallback, since its matches rank below the row's own and cost the most to read: `wordStart(Pet_.name).withoutFallback()`. Until a word reaches its length, the column and the semi-join declared for it leave the statement, so a row is still found through its own columns for every input. Columns reach their length apart, and a row matches through the words on one or the fallback on another. Input no column takes matches no rows.
- `search` and `suggest` filter in `where` or a `semiJoin`/`antiJoin` condition and rank in `orderFirst`; `having` and other join conditions refuse them.
- The search page the box leads to keeps `search`, which matches every word anywhere.
- A query the client may abort, as a box that fetches on every keystroke does, runs inside `transaction(tx -> ...)`, and the block hands `tx` to whoever decides the result is no longer wanted: `tx.cancel()`, from any thread, stops the statement on the database and releases the connection.

**State a match form per column where the default does not fit.** `search` matches anywhere and `suggest` at a word start; the overloads that take a `Match` per column state another form, with `import static st.orm.Match.*`: `it.suggest(input, wordStart(Owner_.lastName), wordStart(Owner_.firstName), exact(Owner_.telephone))`. A call is either all defaults or all stated.
- `anywhere(col)` matches inside a word, for a column where `son` should find "Davidson" in the box too; `wordStart(col)` at a word start; `prefix(col)` at the start of the value and `exact(col)` the whole value, on the bare column, for an ordinary index over a column that compares case-insensitively; `prefixIgnoreCase(col)` and `exactIgnoreCase(col)` the same on the lowered column, for any column, served by the index over `LOWER(col)`. Every form finds the same rows on every database.
- Each match states its fallback for an input below its `minLength`: `prefixIgnoreCase` for `anywhere` and `wordStart`, taking at least two characters; the narrow forms have none. To match short words in the form itself, lower its length, `wordStart(col, 2)`; `withFallback(prefix(lowerCol, 2))` states another match for a short input, such as a prefix of a stored lowered column an ordinary index serves. The fallback's `minLength` counts the whole input. `anywhere(col, 0)` takes every word in its form.
- `prefix` and `exact` leave the column bare and lower the word, `last_name LIKE ?`, so an ordinary index over the column serves them. The column must compare case-insensitively on its own: a case-insensitive collation, or a stored lowered column declared as a `@QueryColumn`. On a case-sensitive column they never match a value with an upper-case letter.
- A match composes with a `SqlFunction`: `wordStart(foldAccents.apply(Owner_.lastName))`.
- On a database without a substring index, a large table takes a word-suffix table, one row per word start of the value, matched with `prefix` through a semi-join: `.semiJoin(OwnerNameSuffix.class).on(Owner.class).where(it -> it.suggest(input, prefix(OwnerNameSuffix_.suffix)))`. The rows split on the separators `wordStart` recognizes.

**Rank search results with `orderFirst`, never with a `CASE` template.** `search` and `suggest` decide which rows match, not which come first. `orderFirst(predicate)` puts the rows matching the predicate first and appends a sort key as `orderBy` does, so the calls apply in order. This lists an exact name, then names starting with the input, then the rest alphabetically:
```java
.orderFirst(it -> it.where(Owner_.lastName, EQUALS_IGNORE_CASE, input))
.orderFirst(it -> it.where(Owner_.lastName, STARTS_WITH_IGNORE_CASE, input))
.orderBy(Owner_.lastName)
```
- The operators match the input literally and ignoring case, as in `where`. Combine columns with `.or(...)`.
- **Rank the rows found through a column with `orderFirst(it -> it.suggest(input, column))`, never with operators chained over word separators.** It ranks by the words, ignored words, lengths and fallbacks the filter uses: `.orderFirst(it -> it.suggest(input, Owner_.lastName))` after `.where(it -> it.suggest(input, Owner_.lastName, Pet_.name))` lists the owners found by their own name before those found by a pet. A match states another form to rank by, `wordStart(Owner_.lastName)` under an `anywhere` filter. `search` ranks the same way. An input without a word to match, such as an empty box, adds no key.
- Rank only by columns of the queried or joined tables. A semi-joined table adds no columns, so its columns are refused, inside a `suggest` as well. Order by a value of its rows with a correlated subquery (see **Subqueries**).
- A keyset `scroll` follows `orderFirst`: its keys lead the `Scrollable`'s sort fields and key, and the cursor carries the ranks. A `Scrollable` may sort by a field of a joined table, such as the votes of a joined rating.
- `orderFirst` cannot order a `distinct` query.
- No index serves the sort, which is fine after a search's few matches.

**A search needs an index built for it, created in the migration with the query.** `search` and the `IGNORE_CASE` text operators compare `LOWER(column) LIKE LOWER('%word%')`: a lowered expression with a leading wildcard, which no B-tree index serves. Without an index for it, each search reads and lowers every row of every table it names. That goes unnoticed on test data and takes seconds on a production-sized table.
- Where a searched table can grow beyond a few thousand rows, add the target database's substring index (a trigram or n-gram index) to the migration. Build it over exactly `LOWER(column)`, one per searched column, including the columns of a semi-joined table or of a table reached through a path.
- An index on the plain column does not match the lowered expression.
- A word shorter than the index's gram (usually three characters) cannot use it. Next to a longer word, such a word is tested only on the rows the longer word found; alone, the input matches in the fallback. With the schema loaded, the slow log (`st.orm.sql.slow`) adds `unindexed-search` advice to a slow statement for each searched column no index serves in its match form, naming an index that exists and cannot serve it, such as one on `last_name` where the match compares `LOWER(last_name)`.
- Where the database has no substring index, say so, and narrow the rows with a selective predicate instead.

**Confirm in the database's query plan that each table is read through its index.** Check the statement as the application sends it: with the word as a bind parameter, after the driver has prepared it, not with the word written into the SQL.
- A prepared statement may be planned once for every value. That plan cannot see the word, so a search ordered by an indexed column with a small limit, such as a list of suggestions, walks that column's index testing every row. Where that happens, configure the driver or database to plan each execution for its values.
- After creating the index on a table that holds data, refresh the table's statistics. Where a rare word is still estimated to match many rows, raise the statistics sample of the indexed expression.

**Never speed a search up by changing its predicate.** A case-sensitive operator reads every row as well and changes what matches. An `ILIKE` or a `LOWER(...)` template reads every row just the same.

**Whether accents count is the schema's decision, never the application's.** The search follows the column's collation, which ignores accents on some databases by default and compares them on others. Where a search must ignore accents on a database that compares them, the database removes them through a function an index is built on, and the query names that function with `SqlFunction`:
- The migration wraps the database's accent-removing function in `fold_accents(text)`, declared deterministic or immutable so the database accepts it in an index where the original function is not. It indexes `LOWER(fold_accents(column))`.
- The repository declares `SqlFunction<String> foldAccents = SqlFunction.of("fold_accents")` once.
- The query searches `it.search(input, foldAccents.apply(Owner_.lastName))` and ranks with `orderFirst(it -> it.where(foldAccents.apply(Owner_.lastName), EQUALS_IGNORE_CASE, input))`.

**The database folds both sides; the application folds neither.** A comparison applies the function to the column and to the input.
- Never remove accents from the input in application code or in a query of its own.
- Never add an entity field holding the folded text.
- Never wrap the column in an accent function inside a template, which the search operators cannot use.
- Name exactly the function the index is built on; another expression is not served by it.
- A `Scrollable` refuses a function call as key or sort field.

**Store the folded text in a generated column where the function's recheck dominates.** That shows on a column where a common word matches many thousands of rows, since the database rechecks the function on every candidate row.
- Store it as `last_name_folded VARCHAR GENERATED ALWAYS AS (fold_accents(last_name)) STORED NOT NULL` and index `LOWER(last_name_folded)`.
- Declare it as a query column on the entity that names the function: `@QueryColumn(field = "lastNameFolded", type = String.class, function = "fold_accents")`. No row carries it (see the entity skill), and a value compared with it passes through the function on the value side.
- `it.search(input, Owner_.lastNameFolded)` renders `LOWER(o.last_name_folded) LIKE LOWER(fold_accents(?))`: the column as stored, and the input folded by the database in the same statement.

### Naming a foreign key column

**Name a foreign key by the field itself, never by `.id`.** A foreign key field already resolves to the foreign key column, so `User_.city` and `User_.city.id` are the same column and neither joins the target table. `.id` reads as a navigation step into `City` and suggests a join that is not there. The rule holds everywhere a column is named: predicates, template select lists, `groupBy`, `orderBy`, and aggregate expressions.

```java
record CityUserCount(@FK Ref<City> city, long userCount) {}

// ✅ The foreign key field names the foreign key column
List<CityUserCount> counts = orm.entity(User.class)
    .select(CityUserCount.class, sql("${User_.city}, COUNT(*)"))
    .groupBy(User_.city)
    .getResultList();

// ❌ Redundant `.id`: identical SQL, and it reads like a join into City
List<CityUserCount> counts = orm.entity(User.class)
    .select(CityUserCount.class, sql("${User_.city.id}, COUNT(*)"))
    .groupBy(User_.city.id)
    .getResultList();

COUNT(DISTINCT ${User_.city})       // ✅ inside a template
COUNT(DISTINCT ${User_.city.id})    // ❌ same column, longer
```

**Filter on a foreign key with the refs themselves.** Use `whereRef(path, IN, refs)` rather than unwrapping refs into ids to compare against the same column.

```java
.whereRef(User_.city, IN, cityRefs)                                      // ✅ IN over refs
.where(User_.city.id, IN, cityRefs.stream().map(Ref::entityId).toList())  // ❌ unwraps refs to reach the column they already name
```

**Compare the row itself through `Metamodel.root(User.class)`.** The root metamodel compares the primary key, as `User_.city` compares the foreign key. `where(records)` covers `IN`; the root gives `NOT_IN`, `NOT_EQUALS` and comparisons with a path.

```java
.where(it -> it.where(User_.city, IN, cities).and(it.where(Metamodel.root(User.class), NOT_IN, shown)))  // ✅ by primary key
.where(User_.id, NOT_IN, shown.stream().map(User::id).toList())                                         // ❌ unwraps the rows
```

`orderBy(Metamodel.root(User.class))` and `groupBy(...)` use the primary key. A table without a primary key refuses a comparison on its root.

**A compound foreign key is several columns, and templates take only one.** A foreign key to an entity whose `@PK` is an inline record is a multi-column foreign key: Storm matches its columns to the target's primary key columns one for one. Code-first operators expand it. A template placeholder stands for a single column, so interpolating one throws `SqlTemplateException: Expected exactly one column for metamodel: …` before any SQL reaches the database.

```java
// ✅ Code-first expands the compound key
.where(Order_.line, EQUALS, orderLine)   // WHERE o.order_id = ? AND o.line_no = ?
.groupBy(Order_.line)                    // GROUP BY o.order_id, o.line_no: same columns, no join

// ❌ Template placeholders reject it: SqlTemplateException, not broken SQL
sql("COUNT(DISTINCT ${Order_.line})")
sql("${Order_.line}, COUNT(*)")
sql("sub.line_id = ${Order_.line}")
```

- The naming rule holds for single-column foreign keys, the overwhelmingly common case.
- A compound key cannot appear in a template expression at all. Name one of its leaves (`Order_.line.lineNo`, which joins the referenced table) or restructure the query to the code-first form.
- `Order_.line.id` and `Order_.line` resolve to the same foreign key column(s) on the referencing table, without a join, for `Ref` and entity foreign keys alike.
- The same single-column assumption is why keyset scrolling rejects a composite key (see **Keyset Scrolling**).

## Aggregation

```java
long userCount = orm.entity(User.class).selectCount()
    .where(User_.email, LIKE, "%@example.com")
    .getSingleResult();

List<CountryCityCount> cityCounts = orm.entity(City.class)
    .select(CountryCityCount.class, sql("${Country.class}, COUNT(*)"))
    .groupBy(City_.country)
    .getResultList();
```

**Computed aggregates (COUNT, AVG, SUM, etc.) go in a SELECT template only.** When the SELECT clause needs expressions that QueryBuilder can't produce, use `select(ResultType.class, sql("template"))` for the SELECT only. Keep joins, groupBy, having, orderBy, and limit in code.

**`Data` means "represents a table".** Only types that map to a database table implement `Data` (or its subinterfaces `Entity`/`Projection`). Ad-hoc query result types, such as aggregation DTOs and computed shapes, are plain records with no marker. Storm maps result columns to any suitable record, including nested entity and `Ref<T>` components.
- Implementing `Data` on a result type pulls it into Storm's type discovery, so schema validation (`validateSchema()` without arguments, or startup schema validation) fails with `TABLE_NOT_FOUND`, which then requires `@DbIgnore` to suppress.
- `implements Data` plus `@DbIgnore` on a result type is an anti-pattern: opting in and immediately opting out. A plain record expresses the intent directly.
- Define result types next to the code that produces them, typically in or beside the repository whose queries return them. The entity package is reserved for table-backed types.
- Document them as query result shapes (not backed by a table or view), so readers see why they carry no marker.
- For a GraalVM native image, annotate each result type with `@GenerateMetamodel` (`st.orm`). It is not a table marker, so schema validation still skips it: the metamodel processor gives the record an instantiator, and the native-image feature registers it. Without it the native image cannot construct the row, and the first query fails at runtime. On the JVM the annotation is optional: the row is constructed reflectively.

```java
/**
 * Query result shape: the pets of each species. Not backed by a database
 * table or view, so it is a plain record; @GenerateMetamodel lets a native
 * image construct it.
 */
@GenerateMetamodel
public record SpeciesCount(Species species, long pets) {}
```

**The `sql("template")` provides the SELECT list only, not a full SQL query.** A full `SELECT ... FROM ... WHERE ...` inside it is wrapped as a scalar subquery and fails. For full custom SQL, use `orm.query(sql("...")).getResultList(T.class)` (see /storm-sql-java).

```java
/**
 * Query result shape: user count per city. Not backed by a database table
 * or view, so it is a plain record, deliberately not a Data type.
 */
record CityUserCount(City city, long userCount) {}

List<CityUserCount> cityCounts = orm.entity(City.class)
    .select(CityUserCount.class, sql("${City.class}, COUNT(*)"))
    .leftJoin(User.class).on(City.class)
    .groupBy(City_.id)
    .getResultList();

// More complex example with WHERE, HAVING, and ORDER BY, all in code:
record CityUserStats(String cityName, double averageAge, long userCount) {}

int minUsers = 10;
List<CityUserStats> topCities = orm.entity(City.class)
    .select(CityUserStats.class, sql("${City_.name}, AVG(${User_.age}), COUNT(*)"))
    .leftJoin(User.class).on(City.class)
    .groupBy(City_.name)
    .having(sql("COUNT(*) >= ${minUsers}"))               // template form for aggregate expressions
    .orderByDescending(sql("AVG(${User_.age})"))
    .getResultList();

// Multi-field groupBy: always use the varargs metamodel form
record CityPostalCodeCount(@FK Ref<City> city, String postalCode, long userCount) {}

List<CityPostalCodeCount> counts = orm.entity(User.class)
    .select(CityPostalCodeCount.class, sql("${User_.city}, ${User_.postalCode}, COUNT(*)"))
    .groupBy(User_.city, User_.postalCode)    // ✅ varargs metamodel form
    .getResultList();

// ❌ Don't use template when metamodel fields work:
//    .groupBy(sql("${User_.city}, ${User_.postalCode}"))
// ✅ Use varargs metamodel form, code-first and type-safe:
//    .groupBy(User_.city, User_.postalCode)
```

**Use `Ref<T>` for a foreign key in an aggregation result type.** When the SELECT clause references a FK field (`${User_.city}`) rather than a full entity (`${City.class}`), the component is `Ref<City>`, not the raw ID type and not the full entity; it maps to the FK column value. Use the full entity type only when the SELECT includes all its columns via `${City.class}`.

**Always prefer code over templates.** Templates are for expressions QueryBuilder can't produce (e.g., `COUNT(*)`, `AVG()`).
- `groupBy`, `having`, and `orderBy` accept template forms for computed expressions (e.g., `.having(sql("COUNT(*) >= ${min}"))`, `.orderByDescending(sql("AVG(${User_.age})"))`).
- Otherwise **always use the varargs metamodel form for `groupBy`** and **the metamodel form for `orderBy`**.
- Never write the entire query as a raw SQL string.

## Row Locking

```java
User user = orm.entity(User.class).select()
    .where(User_.id, EQUALS, userId)
    .forUpdate()         // SELECT ... FOR UPDATE
    .getSingleResult();

// Or shared lock
    .forShare()          // SELECT ... FOR SHARE
```

## Optimizer Hints

**Add a hint with `.hint("...")` only when a query needs one to keep its plan.** The text is the database's own hint text, passed through as is, on `select()`, `update()` and `delete()`. Never rewrite a query as a SQL template to place a hint.

```java
List<User> users = orm.entity(User.class).select()
    .where(User_.email, CONTAINS, query)
    .hint("MAX_EXECUTION_TIME(1000)")   // on a database that reads hints from a comment: SELECT /*+ MAX_EXECUTION_TIME(1000) */ ...
    .getResultList();
```

The dialect places the hint:
- A database that reads hints from a comment after the keyword gets a `/*+ ... */` comment after `SELECT`/`UPDATE`/`DELETE`.
- A database that reads hints from an `OPTION (...)` clause at the end gets that clause. There a hinted builder cannot be a subquery; hint the outer query.
- A database that has no hint syntax runs the query unchanged, so tests on the in-memory database `@StormTest` provides by default pass.
- Several `.hint(...)` calls share one comment or clause.
- A hint containing `*/` or `;` is refused.

## Distinct and Count

**Use `distinct()` to remove duplicates from a select of another type, such as the cities of a set of users.** It is never the way to return each root row once after a join to a to-many table: that is a `semiJoin` (see **Filtering by Related Rows**).

```java
List<City> uniqueCities = orm.entity(User.class)
    .select(City.class)
    .distinct()
    .getResultList();

long exampleCount = orm.entity(User.class)
    .selectCount()
    .where(User_.email, LIKE, "%@example.com")
    .getSingleResult();
```

## Ref-Based Queries

```java
// Query by ref
User user = orm.entity(User.class).select()
    .where(userRef)
    .getSingleResult();

// Query by multiple refs
List<User> users = orm.entity(User.class).select()
    .whereRef(userRefs)
    .getResultList();

// Select refs instead of full entities (lightweight)
List<Ref<User>> refs = orm.entity(User.class).selectRef()
    .where(User_.city, EQUALS, city)
    .getResultList();
```

### Navigating Through a Ref

**A `Ref<T>` foreign key is navigable in queries.** Filter, order, and select through it with the metamodel. Storm joins the referenced table on demand, only for a query that references a column beyond the foreign key, so filtering or ordering on the referenced table needs no explicit join. Selecting the root leaves the field as an unloaded `Ref`.

```java
// User.city is Ref<City>; City has a country FK. The city and country tables are joined
// only because the query navigates beyond the city foreign key.
List<User> users = orm.entity(User.class).select()
    .where(User_.city.country.name, EQUALS, "United States")
    .orderBy(User_.city.name)
    .getResultList();

// Select a column from beyond the reference.
record CountryName(String name) {}
List<CountryName> names = orm.entity(User.class)
    .select(CountryName.class, sql("${User_.city.country.name}"))
    .where(User_.city.country.name, EQUALS, "United States")
    .getResultList();

// Select the referenced entity itself: the city table is joined on demand and hydrated
// with its own country foreign key.
List<City> cities = orm.entity(User.class).select(City.class).getResultList();

// Join another table onto the referenced one; the join brings the city table in.
List<User> sharingACity = orm.entity(User.class).select()
    .innerJoin(User.class).on(City.class)
    .getResultList();
```

- Nodes beyond a reference are navigation-only: usable in `where`, `orderBy`, `groupBy`, `having`, and selected columns, but not in value operations.
- Group by the reference itself with `getResultGroupedByRef`. `getResultGroupedBy` on a beyond-reference path does not compile against the strict signature.
- The referenced table can also be named by type: selecting it or joining onto it materializes the same join, and a query that does both joins it once. A table joined explicitly keeps that occurrence.
- Navigation may cross more than one reference across distinct tables.
- A reference carries the target's primary key, so `User_.city` and `User_.city.id` both name the foreign key column without a join (see **Naming a foreign key column**). Any other column of the target joins.
- A self-referential foreign key must be a `Ref`, and it is navigable: the table is joined to itself, each occurrence under its own alias.
- The typed metamodel navigates a cycle two hops deep, because generated metamodels build their children eagerly and cannot recurse. Name deeper cyclic paths as strings, which the engine resolves to any depth.

**Prefer a `Ref` for foreign keys you do not hydrate on most reads.** It keeps SELECTs narrow while staying queryable.

### Resolving a Ref as Part of the Query

**When a read knows it needs the referenced record, resolve it with `select().fetch(path...)`.** `fetch()` on the reference itself resolves on demand and is always correct. `select().fetch(...)` folds that load into the same statement: the referenced table's columns take the place of the foreign key column, so the reference comes back loaded and reading it costs no query. The field stays a `Ref`, so one record type serves queries that resolve it and queries that do not.

```java
List<User> users = orm.entity(User.class).select()
    .fetch(User_.city, User_.city.country)
    .getResultList();

City city = users.getFirst().city().getOrThrow();   // no query; throws if the plan did not cover it
```

**Read a resolved reference with `getOrThrow()`, not `fetch()`.** Both return the record, but `fetch()` silently queries when the plan did not cover the path. A `fetch(...)` lost in a refactor then degrades into one query per row without failing. `getOrThrow()` never queries and reports the gap where the assumption was made. Use `fetch()` on the ref only where resolving on demand is the intent.

**Assert `getOrThrow()` only where the query that produced the row is in view.** That is the same function, or a repository method whose doc names what it resolves. A method that takes an entity as a parameter cannot see the plan the entity was loaded under, and each caller settles that independently. Read its references with `fetch()`, or take the resolved record as a parameter instead of the entity.

```
isLoaded()      // is the record here?
getOrThrow()    // give it to me, never queries, throws if absent
getOrNull()     // give it to me or null, never queries
fetch()         // resolve now, query if needed
fetchOrNull()   // same, null instead of throwing
```

The fetch plan:
- It is prefix-closed: naming `User_.city.country` resolves `User_.city` too, so write only the deepest path.
- A reference the plan does not name stays a foreign key column.
- A reference is always a to-one foreign key, so resolving one widens the row without multiplying it.
- A cycle is bounded by the depth named: `fetch(Node_.parent.parent)` is exactly two levels.
- A nullable reference keeps its outer join, so a null foreign key yields a null reference.
- Paths that cross no reference, references to sealed types, and queries that do not select a record are rejected with a descriptive error.

A `Ref` describes a relationship that belongs to particular queries rather than to the entity itself, and this is where such a query asks for it. See the entity skill for which relationships to declare each way.

## Filtering by Related Rows: Path, semiJoin, antiJoin or Join

Pick the form by the direction of the relation and by whether the related rows belong in the result:

| The query needs | Use |
|-----------------|-----|
| A column of a row the root references (to-one: a pet's owner) | A path: `where(Pet_.owner.lastName, EQUALS, "Davis")`, no join |
| The rows **with** a related row matching a condition (to-many: owners of a cat) | `semiJoin(Pet.class).on(Owner.class)` with the condition in `where` |
| A search over the row and its related rows (owner name and pet names) | `semiJoin(Pet.class).on(Owner.class)` with `it.search(input, Owner_.lastName, Pet_.name)` |
| The rows **without** a related row matching a condition (pets that never had a rabies shot) | `antiJoin(Visit.class).on(Pet.class, it -> it.where(Visit_.description, EQUALS, "rabies shot"))` |
| The rows with a related row that references a row matching a condition (to-many, then to-one: owners who sat a pet named Leo) | `semiJoin(PetSitting.class).on(Owner.class)` with a path through the related row's foreign key in `where`: `where(PetSitting_.pet.name, EQUALS, "Leo")`, never a second semi-join |
| The rows with any related row (owners with a pet) | `semiJoin(Pet.class).on(Owner.class)` |
| The rows with a related row of a related row (owners with a pet that had a visit this year) | `semiJoin(Pet.class).on(Owner.class)` then `semiJoin(Visit.class).on(Pet.class)`, the condition in `where` |
| The rows without any related row (owners without pets) | `antiJoin(Pet.class).on(Owner.class)` |
| The related rows' columns in the result, or ordering and grouping by them, a row per related row | `innerJoin(Pet.class).on(Owner.class)` or `leftJoin` |
| Related columns joined while keeping the rows without a match | `leftJoin(Pet.class).on(Owner.class, it -> it.where(Pet_.name, EQUALS, "Leo"))` |

**Read the request for the cue.** "with", "that have", "who own", "any of their", "search by ... or their ..." over a to-many relation asks for `semiJoin`. "without", "never", "no", "missing", "not yet" asks for `antiJoin`. A semi-join or anti-join returns each root row once, so it needs no `distinct`, and scrolling, paging and `getResultCount()` count root rows.

- A `semiJoin` condition goes in `where` or on the join, and finds the same rows: `.semiJoin(Pet.class).on(Owner.class).where(Pet_.name, EQUALS, "Leo")` and `.semiJoin(Pet.class).on(Owner.class, it -> it.where(Pet_.name, EQUALS, "Leo"))`. With one semi-join, `where` reads well. With several semi-joins or anti-joins, state each condition on its join, so it sits with the relation it filters. The join is the only place where `where` cannot name the table: two semi-joins or anti-joins on one table, a table the query reaches itself, a semi-join on an anti-joined table.
- A condition over the row and its related rows goes in `where`, since no single join states it: an `.or()` of `Owner_.lastName` and `Pet_.name`, `it.search(input, Owner_.lastName, Pet_.name)`. A `search` or `suggest` over the related rows alone goes in `where` or on the join.
- In `where`, conditions joined by `.and()` hold for the same related row, and `search` matches each word on its own related row. A part naming only the query's own tables holds without a related row, so an `.or()` of `Owner_.lastName` and `Pet_.name` also finds a Davis without pets.
- `antiJoin` conditions go on the join, never in `where`: a `where` naming the anti-joined table is refused.
- A semi-joined or anti-joined table adds no columns, so ordering, grouping or selecting by it is refused. When the result, `orderBy` or `groupBy` needs its columns, the query wants a regular join instead.
- Both filter `delete()` and `update()` as they filter a select. `owners.delete().antiJoin(Pet.class).on(Owner.class)` removes the owners without pets. `owners.update().setNull(Owner_.telephone).semiJoin(Pet.class).on(Owner.class).where(Pet_.name, EQUALS, "Leo")` clears the telephone of the owners of a pet named Leo.
- `semiJoin` and `antiJoin` are complements: on the same table with the same condition on the join, the one keeps the rows the other drops. Without a condition, `semiJoin` keeps the rows with any related row and `antiJoin` the rows without one.
- Two semi-joins or anti-joins on one table are two subqueries, each with its own condition on the join: `antiJoin(Visit.class).on(Pet.class, it -> it.where(Visit_.description, EQUALS, "rabies shot")).semiJoin(Visit.class).on(Pet.class)` finds the pets with a visit but no rabies shot, and two `semiJoin`s with different conditions match a related row each. A `where` naming the table is then refused: each condition goes on its join.
- A semi-join or anti-join on the query's own table finds the rows referencing the same row as the query's row: `visits.select().semiJoin(Visit.class).on(Pet.class, it -> it.where(Visit_.description, EQUALS, "rabies shot")).where(Visit_.visitDate, GREATER_THAN_OR_EQUAL, date)` finds the visits since the date of the pets that had a rabies shot. The condition on the join names the other row, `where` the query's row. `on` names a table the query's table references; `on(Visit.class)` is refused.
- A path that names a table resolves without the semi-joins and anti-joins first: the query's own table, a table it joins and a table its own foreign keys join name the query's rows in `where`, `orderBy`, `groupBy`, the select and a later join's `on`. A path names a semi-joined table only where the query reaches the table no other way, and then the one semi-join on it. So a table may be joined and filtered by: `.innerJoin(Pet.class).on(Owner.class).antiJoin(Pet.class).on(Owner.class, it -> it.where(Pet_.type.name, EQUALS, "snake"))` gives the owners with their pets, leaving out the owners who keep a snake. A semi-join or anti-join on a table the query reaches itself states its condition on the join; without one, a `semiJoin` keeps the rows with any related row. Inside the condition, `outer(...)` names the joined row: `.antiJoin(Pet.class).on(Owner.class, it -> it.where(Pet_.id, NOT_EQUALS, outer(Pet_.id)))` keeps the pets whose owner has no other pet.
- Keep `whereExists` for a subquery a foreign key does not express.

**Through two to-many relations, chain the semi-joins.** `on` names a semi-joined table, so `.semiJoin(Pet.class).on(Owner.class).semiJoin(Visit.class).on(Pet.class).where(Visit_.visitDate, GREATER_THAN_OR_EQUAL, date)` finds the owners with a pet that had a visit since the date, each once.
- The visit's `EXISTS` nests in the pet's, and conditions joined by `and` on `Pet` and `Visit` hold for the same pet.
- Through a link table, `on` names the table the link row points at: `.semiJoin(PetSitting.class).on(Owner.class).semiJoin(Visit.class).on(Pet.class)` relates the visit to the link's `pet_id` without reading the pet table. The second semi-join is for a to-many relation beyond the link, the pet's visits. A condition on the row the link points at, the pet itself, is a path through the link's foreign key: `.semiJoin(PetSitting.class).on(Owner.class).where(PetSitting_.pet.name, EQUALS, "Leo")` joins the pet inside the link's subquery. A to-one relation is a path inside a semi-join as it is from the root.
- Two tables that both reference one table relate through that key when neither references the other: `.semiJoin(PetNickname.class).on(Pet.class).semiJoin(Vaccination.class).on(PetNickname.class)` matches `vaccination.pet_id = pet_nickname.pet_id` inside the nickname's subquery, so the vaccination counts for the nickname branch only and a pet found by its own name needs none. `on(Pet.class)` would correlate the vaccination to the query's pet and filter every branch.
- Where a table holds more than one key to the table joined on, or two tables share more than one pair of keys, `on` is refused as ambiguous and takes a predicate stating the relation instead of the table: `.semiJoin(Transfer.class).on(it -> it.where(Transfer_.to.id, EQUALS, Owner_.id))` for the owners who received a pet, written through the key beyond the foreign key, `.semiJoin(Transfer.class).on(it -> it.where(Transfer_.pet, EQUALS, Visit_.pet))` to match two keys referencing one table. The term equating a key with a key of another table is the key the join follows; the other terms are its condition, `on(it -> it.where(Transfer_.to.id, EQUALS, Owner_.id).and(it.where(Transfer_.date, GREATER_THAN, since)))`, and two pairs of keys state both. A semi-join or anti-join needs such a key term; `innerJoin` and `leftJoin` take any predicate. A filter join follows one key, so both keys take a join per key: `.antiJoin(Transfer.class).on(it -> it.where(Transfer_.from.id, EQUALS, Owner_.id)).antiJoin(Transfer.class).on(it -> it.where(Transfer_.to.id, EQUALS, Owner_.id))` keeps the owners no transfer names as sender or receiver. On the query's own table the key is equated with itself: `.semiJoin(Transfer.class).on(it -> it.where(Transfer_.to, EQUALS, Transfer_.to))` finds the transfers to the same owner as the query's transfer. The rows either key refers to take `whereExists` with a subquery naming the query's table through `column(Owner_.id, OUTER)`. A relation of two keys is one predicate, never the table with the second key as its condition.
- An `antiJoin` on a semi-joined table nests as `NOT EXISTS` (owners with a pet that never had a visit).
- A semi-join on an anti-joined table takes its condition on the join.

**Prefer a path over a join.** An explicit join is not how you filter on a related table. When the relationship is a foreign key, name the column through it and Storm joins the referenced table itself, for `Ref` foreign keys as much as for eager ones. A hand-written join names the same occurrence, so it gains nothing over the path alone:

```java
// Order holds `@FK Ref<User> user`; User holds `@FK City city`.

// ✅ The path carries the query; Storm joins the user and city tables on demand
orders.select()
    .where(Order_.user.city.name, EQUALS, "Madison")
    .getResultList();

// ❌ The same joins, spelled out, to reach a column the path already reaches
orders.select()
    .innerJoin(User.class).on(Order.class)
    .innerJoin(City.class).on(User.class)
    .where(City_.name, EQUALS, "Madison")
    .getResultList();
```

Reach for an explicit join when a path cannot express the query:
- a relationship the entity model does not carry as a foreign key;
- the to-many side of one (a path navigates to-one only);
- a self-join that needs its own alias;
- a join whose entity you want the query widened to rather than filtered by.

**Filter by the to-many side with `semiJoin` or `antiJoin`, never with a join and `distinct`.** A join to the many side returns a row per related row, which takes `distinct` to undo, and a `DISTINCT` query can only order by the columns it selects.

```java
// ✅ Owners of a cat, each once
owners.select()
    .semiJoin(Pet.class).on(Owner.class)
    .where(Pet_.type.name, EQUALS, "cat")
    .getResultList();

// ❌ A row per cat, folded back with distinct
owners.select()
    .distinct()
    .innerJoin(Pet.class).on(Owner.class)
    .where(Pet_.type.name, EQUALS, "cat")
    .getResultList();

// ✅ Pets without a rabies shot: the anti-join's condition goes on the join, never in where
pets.select()
    .antiJoin(Visit.class).on(Pet.class, it -> it.where(Visit_.description, EQUALS, "rabies shot"))
    .getResultList();
```

**Recognize the pattern wherever the join hangs.** A select of the query's own table with `distinct()` and an inner join whose columns the result, the ordering and the grouping never use is this pattern, whatever table the join is on.
- `on(T.class)` names any table of the query, including one the root reaches through a path. `semiJoin(Related.class).on(T.class)` replaces `.distinct().innerJoin(Related.class).on(T.class)` one for one, without the `distinct`.
- A chain of inner joins through two to-many relations with `distinct`, such as owner to pet to visit, or a link table and the table hanging off the row it points at, is the same pattern. Each join becomes a semi-join on the table before it: `.semiJoin(Pet.class).on(Owner.class).semiJoin(Visit.class).on(Pet.class)`. Only the to-many joins of the chain become semi-joins; a to-one join at its end becomes a path, `PetSitting_.pet.name`.
- A comment calling the `distinct` required because of the join marks the same pattern, not an exception.
- When a change touches such a query for another reason, replace it in the same change.

## Subqueries (EXISTS / NOT EXISTS)

**Use `whereExists(subquery)` / `whereNotExists(subquery)` for an EXISTS condition a foreign key does not express.** Inside the where-lambda, `WhereBuilder.exists(subquery)` / `notExists(subquery)` combine it with other conditions. Build the subquery with `orm.selectFrom(...)`. The subquery is not correlated by itself: `whereExists(orm.selectFrom(User.class))` holds for every city once any user exists. Correlate it in its condition by comparing a column of the subquery with `Metamodel.outer(...)`, which names a column of the enclosing query. A path without `outer` names the subquery's own tables, the ones it joins included, so `where(User_.city.id, EQUALS, City_.id)` compares the user's city with itself. In a template, `outer(City_.id)` renders the outer column, as `column(City_.id, OUTER)` does. `outer(...)` is the other side of a comparison only, optionally inside a `SqlFunction`: every other method that takes a path refuses it when the query is built. For "the rows with (or without) a related row", use `semiJoin` / `antiJoin` instead, which correlate through the foreign key (see **Filtering by Related Rows**). Each also takes a function that builds the subquery from the query's own factory, `.whereExists(it -> it.subquery(Visit.class).where(Visit_.pet.id, EQUALS, outer(Pet_.id)))`, and so do `havingExists` and `havingNotExists`.

```java
// WHERE EXISTS, correlated in the condition: the cities with a user
List<City> citiesWithUsers = orm.entity(City.class)
    .select()
    .whereExists(orm.selectFrom(User.class)
        .where(it -> it.where(User_.city.id, EQUALS, outer(City_.id))))
    .getResultList();

// WHERE NOT EXISTS, combined with another condition
List<City> citiesWithoutUsers = orm.entity(City.class)
    .select()
    .where(it -> it.notExists(orm.selectFrom(User.class)
            .where(user -> user.where(User_.city.id, EQUALS, outer(City_.id))))
        .and(it.where(City_.name, LIKE, "M%")))
    .getResultList();
```

**Order by a value of related rows with a correlated subquery in the sort key, never by turning a `semiJoin` into a join with `groupBy`.** The join would change which rows the query's conditions match. A subquery builder interpolated into a template renders as a correlated subquery; put it in parentheses. `orm.subquery(type, template)` selects the value.

```java
// The owners with a pet, those whose pets were seen most recently first
var lastVisit = orm.subquery(Visit.class, sql("MAX(${Visit_.visitDate})"))
    .where(it -> it.where(Visit_.pet.owner.id, EQUALS, outer(Owner_.id)));

List<Owner> owners = orm.entity(Owner.class)
    .select()
    .semiJoin(Pet.class).on(Owner.class)
    .orderByDescending(sql("(${lastVisit})"))
    .orderBy(Owner_.lastName, Owner_.id)
    .getResultList();
```

- The same `(${lastVisit})` in the select template carries the value into a result type: `select(OwnerLastVisit.class, sql("${Owner.class}, (${lastVisit})"))`.
- A row without related rows sorts by NULL, which databases place at different ends: wrap the aggregate in `COALESCE` where such rows are listed.
- A keyset `scroll` takes no computed key; page such a list with `limit`.

## Compound Predicates (where with WhereBuilder)

**Use the weakest form that compiles.** Two preferences govern every WHERE clause:

- **Typed overloads over the lambda.** `where(User_.email, LIKE, "%@example.com")` beats `where(it -> it.where(User_.email, LIKE, "%@example.com"))`. Before a join the chained `where(path, ...)` overloads take root-typed paths, and a nested path from the root (`User_.city.country.code`) is root-typed, so navigating through a foreign key never forces the lambda.
- **A join widens the query.** From the join onward the same overloads accept paths from any entity in the query, so joined-entity fields need no special form (see **Joined-Entity Predicates, Ordering, and Grouping**).

Reach for the `where(it -> ...)` lambda only for what the typed overloads cannot express: AND/OR grouping and EXISTS/NOT EXISTS.

```java
// ✅ Single condition: typed overload, no lambda
.where(User_.email, LIKE, "%@example.com")

// ❌ Lambda adds nothing for a single condition
.where(it -> it.where(User_.email, LIKE, "%@example.com"))

// ✅ Lambda earns its place for AND/OR grouping
List<User> users = orm.entity(User.class)
    .select()
    .where(it -> it.where(User_.email, LIKE, "%@example.com")
            .and(it.where(User_.email, IS_NOT_NULL))
            .or(it.where(User_.role, EQUALS, "admin")))
    .getResultList();
```

A chain reads left to right, each call grouping what came before it: the example above is `(email LIKE ... AND email IS NOT NULL) OR role = 'admin'`. Nest a call to group differently: `a.or(b.and(c))`.

**Consecutive `where()` calls AND together**, each clause parenthesized. An AND of a root predicate and a joined-entity predicate is two typed calls, no lambda needed:

```java
users.select()
    .innerJoin(UserRole.class).on(User.class)     // the join widens the query
    .where(User_.email, LIKE, "%@example.com")            // root field
    .where(UserRole_.role, EQUALS, role)          // joined entity: same overload
    .getResultList();
```

## Joined-Entity Predicates, Ordering, and Grouping

**A join widens the query.** From the join onward, every clause accepts paths from any entity in the query: the joined table's fields go through the same `where`, `orderBy`, `groupBy` and `having` calls as the root's. Put joins before the clauses that reference them. A path on an entity that is not part of the query fails when the query is built, with an error naming the entity and the root.

```java
users.select()
    .innerJoin(UserRole.class).on(User.class)
    .where(UserRole_.role, EQUALS, role)   // joined entity: same overloads as root fields
    .orderBy(User_.name)                   // root path
    .orderBy(UserRole_.assignedAt)         // joined entity
    .getResultList();
```

Two operations are defined relative to the root and are affected by the widening:
- `fetch(...)` comes before any join.
- `getResultGroupedBy` needs the root back after a join: `narrow(User.class)` restores it, verified against the query's FROM table.

The counterpart `widen()` widens without a join: the way to reference a graph entity in short form on a query that joins nothing. `typedId(Integer.class)` types the primary key.

## Keyset Scrolling

Pick the read by what the caller needs to know:

| Read | Method | Result | Count query | Needs |
|---|---|---|---|---|
| Page | `page(pageable)` | `Page<R>` | yes | an ordering |
| Slice | `slice(pageable)` | `Slice<R>` | no | an ordering; a page without the count query, the only read for a query without a unique key |
| Scroll | `scroll(scrollable)` | `Window<R>` | no | a unique key; constant cost at any depth |
| Windows | `windows(size)` | `Stream<Window<R>>` | no | a primary key; one closed statement per window, so the loop may write |

**The request owns ORDER BY: never add `orderBy()` to a `scroll(Scrollable)` query, or Storm throws `PersistenceException`.** Keyset scrolling navigates by position instead of offset, which keeps it efficient on large tables. A `Scrollable<T>` states the ordering and the size. The position to continue from comes from `window.next()` / `window.previous()` or from a client's cursor string.

```java
// WRONG: orderBy conflicts with the request's ordering
users.select()
    .where(User_.email, LIKE, "%@example.com")
    .orderBy(User_.name)        // ❌ the Scrollable orders
    .scroll(Scrollable.of(User_.id, 20));

// CORRECT: the request orders; sort fields go before the key, which stays the tiebreaker
users.select()
    .where(User_.email, LIKE, "%@example.com")
    .scroll(Scrollable.of(User_.id, 20).sortBy(User_.email));
```

**Ordering:**
- `Scrollable.of(key, size)` orders by the key ascending. `descending()` orders the key itself descending.
- `sortBy(field)` / `sortByDescending(field)` add sort fields before the key, in any number, each in its own direction.
- **Sort fields must be non-nullable**, checked the way the key is. A NULL never compares, so such a row would fall out of every window; Storm throws a `PersistenceException` rather than paginate over rows it would silently skip.
- A date or status column is the usual sort field and the usual place a nullable type slips in.
- A newest-first feed is `Scrollable.of(Post_.id, 20).sortByDescending(Post_.createdAt).descending()`.

**Every window is in sort order.** `window.previous()` returns the window before this one in the same order as `window.next()` returns the one after it; never reverse a window for display. `hasNext()` / `hasPrevious()` say whether rows existed after / before the window at query time. The tokens are non-null whenever the window has content, and following one is always allowed.

**First request vs subsequent requests:** the ordering and the size are code; the position is the client's cursor. The first request has no cursor. Subsequent requests put the same request at the client's cursor with `.from(cursor)`.
- The cursor is **opaque**: it carries the position only (the row's sort and key values, and whether to continue after or before it) under a fingerprint of the ordering. A cursor issued for another ordering is refused.
- Clients treat it as a black box and echo it back unchanged.
- Server-side code never needs the cursor: `window.next()` / `window.previous()` are ready-to-use `Scrollable<T>` requests.

```java
var request = Scrollable.of(User_.id, size).sortBy(User_.email);      // ordering and size: code
var window = users.scroll(cursor != null ? request.from(cursor) : request);
String nextCursor = window.nextCursor();                              // null when nothing follows
```

**Tokens for every result type:** the sort and key values are read from the row, so `selectRef().scroll(...)`, `users.scrollRef(...)`, projections read as another type and custom select types all navigate. A compound (inline record) key is read from the mapped record and needs the entity type as the result.

**Iterate windows:** `for (User user : window)` works: `Window` is a `Slice` and iterates over its content. `window.size()`, `window.isEmpty()` and `window.stream()` exist too.

**Slices:** `select().slice(Pageable.ofSize(20).sortBy(User_.email))` is `page` without the count query: `hasNext()` from one extra row, `hasPrevious()` from the page number, the next slice from `pageable.next()`. `slice(0, 20)` uses the query's own ordering. `Slice` is the interface `Page` and `Window` implement.

## Bulk DELETE/UPDATE

**`delete()` is a builder method that returns `QueryBuilder`.** Call `.executeUpdate()` to execute:

```java
// DELETE with WHERE (safe): builder returns QueryBuilder, terminal executes
orm.entity(User.class).delete().where(User_.postalCode, IS_NULL).executeUpdate();

// DELETE/UPDATE without WHERE throws by default. Use unsafe() to confirm intent:
orm.entity(User.class).delete().unsafe().executeUpdate();

// Convenience method: removeAll() executes immediately (calls unsafe() internally)
users.removeAll();
```

**`update()` writes a few columns of rows the code did not read.** `set` names a column through the metamodel, the conditions select the rows, and `.executeUpdate()` runs one statement without reading the rows. Use it rather than a second, partial entity for the table.

```java
// Transfer pets to a new owner
pets.update()
    .set(Pet_.owner, newOwner)
    .where(Pet_.owner, EQUALS, previousOwner)
    .executeUpdate();

visits.update()
    .set(Visit_.description, "Rescheduled")
    .where(Visit_.visitDate, EQUALS, closedDay)
    .executeUpdate();

visits.update()
    .setNull(Visit_.description)                       // nullable field; a bare null is ambiguous
    .where(Visit_.visitDate, EQUALS, closedDay)
    .executeUpdate();

// Foreign key: the entity or a Ref
pets.update()
    .set(Pet_.owner, newOwnerRef)
    .where(Pet_.owner, EQUALS, previousOwner)
    .executeUpdate();

// A value computed from the row: a template
owners.update()
    .set(Owner_.lastName, sql("UPPER(${Owner_.lastName})"))
    .where(Owner_.address.city, EQUALS, city)
    .executeUpdate();

// A condition through a related table works on every database
visits.update()
    .set(Visit_.description, "Rescheduled")
    .where(Visit_.pet.owner.address.city, EQUALS, city)
    .executeUpdate();
```

Rules for `update()`:
- **WHERE is required** (or a `semiJoin`/`antiJoin`), as for `delete()`. `unsafe()` confirms an update of every row.
- **`set` refuses** the primary key, `@Persist(updatable = false)` fields, the `@Version` field, a path into a related table (`Owner_.address.city.name`), and a field set twice. An inline record field writes each of its columns.
- **The `update()` and `delete()` builders refuse a Joined Table entity** (sealed type or subtype): its rows span two tables. Use `remove`/`removeById` and `update(entity)`.
- **`@Version` is incremented** by the statement (a timestamp version is set to the current time), so an entity read before it fails its optimistic lock check.
- **No entity callbacks fire**: `beforeUpdate`/`afterUpdate` need an entity and the statement carries none. `set` an audit column in the builder.
- **The type's entities are evicted from the transaction's entity cache** once it runs. An entity read before it still holds its old values, so re-read the entities it touched before writing them back. `update(entity)` of a stale copy writes its full row, putting the old values back over the columns the statement set; a versioned entity fails its optimistic lock check instead.
- **Claim a row with a condition on the column the statement changes**: `jobs.update().set(Job_.status, "running").where(Job_.id, EQUALS, jobId).where(Job_.status, EQUALS, "new").executeUpdate()` returns 1 for one of several concurrent transactions and 0 for the others. Join that condition with `and`, not with `or` to a column of another table.
- `distinct()`, `limit()`, `offset()`, locking, result reads and use as a subquery are refused.

## Streams and the Connection

**A `getResultStream()` is consume-only while it has unread rows.** It is one open statement, and while rows remain unread its connection is consume-only, on every database. Inside a transaction every statement shares the transaction's connection, so these all throw `PersistenceException` from the loop:

```java
transaction(tx -> {
    try (var stream = users.select().getResultStream()) {
        stream.forEach(user -> {
            users.update(...);        // ❌ write while the stream has rows left
            user.city().fetch();      // ❌ Ref.fetch() is a statement too
            cities.count();           // ❌ any query
        });
    }
    users.update(users.select().getResultStream());   // ❌ batched write fed by a stream of the same transaction
    return null;
});
```

**Never feed a `getResultStream()` of the current transaction into `insert`, `update`, `upsert`, `remove`, `removeByRef`, `insertAndFetch` or `countById`.** Feed them an in-memory stream, or iterate in windows.

The last line above is the trap that passes small tests. A batch that executes after the stream has been read to its end is allowed, and a batch that executes while rows remain is refused, so the outcome depends on batch size versus row count.

**Use `windows(size)` for a loop that needs the database.** It reads keyset windows over the primary key. Each window is fetched by one statement that has closed before the window is handed over, there is nothing to close, and one batched write per window costs one statement rather than one per row:

```java
transaction(tx -> {
    users.select().where(User_.city, EQUALS, city).windows(1000).forEach(window ->
        users.update(window.content().stream().map(user -> /* copy with changes */ user).toList()));
    return null;
});

// Resume after a restart from a stored cursor:
users.windows(Scrollable.of(User_.id, 1000).from(storedCursor)).forEach(window -> {
    process(window.content());
    store(window.nextCursor());
});
```

**`windows(size).flatMap(Slice::stream)` reads the windows as one `Stream<R>`** for a loop that handles one row at a time. Every row comes from a window whose statement has closed, so the connection is free at each row and memory stays bounded by the window size. It carries no database resource, so it needs no closing. Where the loop writes, the per-window form batches better.

Rules for `windows`:
- The key is the primary key (or the `Scrollable`'s key), which must be a non-null single column.
- No `orderBy()` on the query.
- The result type must be the entity: `selectRef()` and custom select types are refused.
- Each window is its own statement and sees the committed state at that moment.

What stays fine with `getResultStream()`:
- consuming it (`forEach`, `toList()`, `count()`, `map`, `filter`);
- stopping early (`findFirst()`, `limit(n)`, then closing it);
- once it has been read to its end, any statement.

A `Ref` the loop needs is loaded by naming it in the fetch plan (`select().fetch(...)`) instead of calling `fetch()` per row. Outside a transaction a stream holds a pooled connection of its own until it is closed.

## Result Retrieval

QueryBuilder terminals:
- `.getResultList()` → `List<R>`
- `.getSingleResult()` → `R` (throws `NoResultException` if empty, `NonUniqueResultException` if multiple)
- `.getOptionalResult()` → `Optional<R>`
- `.getResultCount()` → `long`
- `.exists()` → `boolean`: stops at the first matching row, so it is faster than any count. Prefer it, or `existsBy(...)` on a repository, for every existence check; never `getResultCount() > 0`, which visits every matching row.
- `.getResultStream()` → `Stream<R>` (lazy, **must** close with try-with-resources)
- `.page(pageNumber, pageSize)` → `Page<R>` (offset-based pagination)
- `.scroll(scrollable)` → `Window<R>` (keyset scrolling, see **Keyset Scrolling**). Use `next()` / `previous()` for programmatic navigation, or `nextCursor()` / `previousCursor()` for REST APIs.
- `.executeUpdate()` → `int` (for DELETE/UPDATE)

Critical rules:
- **QueryBuilder is IMMUTABLE.** Every method returns a new instance. Always use the return value.
- **Streaming:** ALWAYS close a `getResultStream()` with try-with-resources to avoid connection leaks. There are no `selectBy` methods that return Stream directly: use `select()` and then `.getResultStream()`.
- **Metamodel navigation depth**: Multiple levels of navigation are allowed on the root entity and on an explicitly joined entity alike: a path from a joined table joins the tables it reaches on demand, after the join, at any depth. A path from a table joined twice is refused: reach the table through a path from the root, or join it once. A path a semi-joined or anti-joined table reaches is joined inside its subquery, and a path on a table of the query itself names the query's row there. The key beyond a foreign key, `Pet_.owner.id`, is the key column of the table holding it and joins nothing.
- **Use `Ref` for map keys and set membership**: Prefer `Ref<Entity>` (via `.ref()`) for map keys, set membership, and identity-based lookups. `Ref` provides identity-based `equals`/`hashCode` on the primary key.
- **Typed ID from `Ref`:** Use `Ref.entityId(ref)` to extract a type-safe ID. For projections, use `Ref.projectionId(ref)`. Avoid `ref.id()`: it returns `Object` and requires an unsafe cast.
- **Row of any record:** In code that works with any type, ask `orm.model(type)`: `source()` is the type a projection names with `@ProjectionOf` and the type itself otherwise, and `id(record)` is its id, `null` when a projection leaves out its key. Do not read the annotations yourself.

## Verification

**After writing queries, write a test using `@StormTest` and `SqlCapture`** to verify that schema, generated SQL, and intent are aligned.

Tell the user what you are doing and why: `SqlCapture` records every SQL statement Storm generates. The goal is not to test Storm itself, but to verify that the query produces the result the user intended: correct tables joined, correct columns filtered, correct ordering, correct number of statements. This is Storm's verify-then-trust pattern.

```java
// Leading "/" resolves scripts from the classpath root (src/test/resources/).
// Without it, paths resolve relative to the test class's package.
@StormTest(scripts = {"/schema.sql", "/data.sql"})
class UserQueryTest {
    @Test
    void findExampleUsersInCity(ORMTemplate orm, SqlCapture capture) {
        City city = orm.entity(City.class).findById(1).orElseThrow();
        List<User> users = capture.execute(() ->
            orm.entity(User.class).select()
                .where(User_.city, EQUALS, city)
                .where(User_.email, LIKE, "%@example.com")
                .orderBy(User_.name)
                .getResultList());
        // Verify intent: single query, only example.com users in the given city, ordered by name.
        assertEquals(1, capture.count(Operation.SELECT));
        assertFalse(users.isEmpty());
        assertTrue(users.stream().allMatch(u -> u.city().equals(city) && u.email().endsWith("@example.com")));
    }
}
```

**Keep the verification loop on the in-memory database `@StormTest` provides by default.** It answers in milliseconds and needs no Docker, which keeps verify-and-fix iterations cheap. Escalate to the target database only:
- when the in-memory database cannot run the SQL involved (dialect-specific functions, JSON operators, upsert or sequence syntax the target database defines differently);
- when the user asks for it;
- as a final pass before finishing a larger piece of work.

Adding `database = ...` to `@StormTest`, with the constant for the project's database from `st.orm.test.TestDatabase`, runs the same test in a Testcontainers-managed container of that database. It costs a container start per test run and requires Docker. Nothing else in the test changes; the class needs the database's Testcontainers module and JDBC driver in test scope (see /storm-setup).

Run the test. Show the user the captured SQL and explain how it aligns with the intended behavior. If a query produces unexpected SQL or the right approach is unclear, ask the user for feedback before changing the query.

**`SqlCapture` answers whether a query is correct; the `st.orm.sql.perf` logger finds which query is expensive.** In a running application, raise that logger and read the per-call summary. It ranks statements by total time and shows which ones repeat, which resolve references on demand, and which hydrate more graph than they use. See the repository skill for how to act on each signal.

The test can be temporary: verify and remove, or keep as a regression test. Ask the user which they prefer.
