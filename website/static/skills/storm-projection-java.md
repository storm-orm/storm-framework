---
name: storm-projection-java
description: Decide on, name and write Storm projections in Java, covering one-to-many and many-to-many lists, flat rows, fewer columns, database views and @ProjectionQuery. Use before creating or changing a projection, a DTO, or any class that holds rows a read returns.
---

Help the user read data in the shape a caller needs, with as few classes as possible.

An entity maps a table. It serves every write and most reads, and holds no lists. A projection describes what a read returns. It is read-only, and with `@ProjectionOf` it takes its table, columns, converters and keys from the entity.

**Work in this order: decide, name, choose the types, write, check.** Most mistakes are made in the first two steps: a class that was not needed, or one named after a screen.

Imports: `st.orm.Projection`, `st.orm.ProjectionOf`, `st.orm.Projected`, `st.orm.ProjectionQuery`, `st.orm.Data`, `st.orm.Ref`.

## Step 1: Decide Whether a Class Is Needed

**Search the code for `@ProjectionOf(Owner.class)` first.** Then take the first line that fits:

| The caller needs | Use |
|---|---|
| A row and the rows it refers to, all of it or a few columns | The entity `Owner`. Columns that stay unused are no reason for a class |
| A condition or an order on a column the class leaves out | The class as it is: the query takes every path of `Owner_` |
| Only the children of one parent, or children by a condition, sorted or paged | A query for the child entity: `pets.findAllBy(Pet_.owner, owner)` |
| A `Ref` resolved, in code that works with the entity | `select().fetch(Pet_.owner)` on the query |
| One or more parents together with their children, or with the other side of a many-to-many | `OwnerView`, the one projection with the lists of `Owner`. Create it when it does not exist |
| A list that few readers need, or that can be long | A variation: `CityWithOwners` |
| A foreign key inline that the entity holds as a `Ref`, in a result that is returned or serialized | A variation: `PetWithOwner` |
| One flat row with columns of several tables, for an export or a response that has to be flat | A summary with paths: `PetSummary` |
| Fewer columns, with evidence that the width costs time | A summary: `OwnerSummary` |
| Every parent with a count or a sum of its children, zero included | `OwnerWithPetCount(Owner owner, int petCount)`: a plain record, filled by a query with a left join and `groupBy` (/storm-query-java, **Aggregation**). With `@ProjectionQuery` once several queries read it |
| Any other count, sum or computed result of one query | A plain record with a select template, no projection (/storm-query-java, **Aggregation**) |
| The rows of a database view | A projection of that view |
| SQL that several queries read | A projection with `@ProjectionQuery` |

- **Never add a class per screen, endpoint or query.** When `OwnerView` misses a column or a short list that almost every reader wants, add it there. When one read wants it, add a variation and leave `OwnerView` as it is.
- **Never copy a projection into a DTO with the same fields.** Return the projection from the controller. A `Ref` in it needs Storm's JSON module (/storm-serialization-java). Add a class of its own only for a response that others depend on and that has to keep its shape while the model changes.
- **Evidence that the width costs time** is `wide-entity-read` advice, a performance log summary of a read that maps many columns for a call that uses few, a hot path or a large result the user names, or the user asking. Consider a `Ref` on the branch the reads do not need first: it narrows every read of the entity.

## Step 2: Name It

**Start with the name of the entity, and say what the class does with it:**

| The projection reads | Name | Example |
|---|---|---|
| The entity as most readers want it, with the lists that belong to it. At most one per entity | `<Entity>View` | `OwnerView` with `pets` |
| One thing more than other readers need | `<Entity>With<Addition>` | `CityWithOwners`, `PetWithOwner`, `OwnerWithPetCount` |
| Fewer columns, or a flat row with columns of related rows | `<Entity>Summary` | `OwnerSummary`, `PetSummary` |
| A database view | The name of that view | `OwnerAddressView` for `owner_address_view` |
| A query whose rows are no rows of an entity | What one row is | `DailyVisits` |

| Not | But | Because |
|---|---|---|
| `OwnerWithPets` | `OwnerView` | The pets belong to an owner, so they are in the one projection that has the lists |
| `OwnerDto`, `OwnerProjection`, `OwnerInfo` | `OwnerView` or `OwnerSummary` | The suffix does not say what it reads |
| `OwnerListItem`, `OwnerDetailPage`, `GetOwnersResponse` | `OwnerSummary` or `OwnerView` | Named after a screen, it gets a twin for the next screen |
| `PetForOwner` | `PetView` | The element of a list is also the projection for a read of one pet |

- **Name a list after its rows, in the plural**: `pets`, `roles`. Two lists of one type are named after their role: `visits` and `assisted`.
- **Name the shape in the repository method**, before `By`: `findAllByCity` returns `Owner`, `findAllViewByCity` returns `OwnerView`, `findAllSummaryByCity` returns `OwnerSummary`.
- **Declare it next to the entity** when more than one query can use it, and next to the query when it is made for that query alone.

## Step 3: Choose the Type of Each Relationship

**Ask what the other row is to this one.** A foreign key alone does not tell: a pet belongs to its owner, while a city is a property of an owner.

| The other row | Type | Example |
|---|---|---|
| Belongs to this one: a child | A list of its projection | `List<PetView> pets` in `OwnerView` |
| Is the one this row belongs to: the parent | A `Ref` to the entity | `Ref<Owner> owner` in `PetView` |
| Describes this one | The entity | `PetType type` in `PetView` |
| Is the other side of a many-to-many | A list of the entity | `List<Role> roles` in `UserView` |
| Only refers to this one, and can be many | Nothing | The owners of a city: query them, or add `CityWithOwners` |

- **Always give a child projection the `Ref` to its parent.** The list reads that key in any case, and a read of one pet then knows its owner.
- **Never hold the parent as an entity or a projection in a child.** `Owner owner` joins the owner and repeats it for every pet. `OwnerView owner` is a compile error.
- **Hold the parent as the entity only in a projection that no list holds**, and whose readers need more than the key: `Customer customer` in an `OrderView` that always shows the customer's name. When `Customer` gets a list of orders later, leave `OrderView` and its readers as they are, and let the list hold a summary with the `Ref`: `List<OrderSummary> orders` in `CustomerView`.
- **Do not use the child entity as the element**, because `Pet` holds its `Owner`. The exceptions: the code changes the children and writes them back, or `Pet` holds its owner as a `Ref`.
- **A projection never lists itself**, because such a read has no end. For a table that refers to itself, list a summary or the entity: `List<EmployeeSummary> reports` in `EmployeeView`.
- **Never use a sealed entity or one of its subtypes as the element.** Query them.
- **Do not add a projection for a many-to-many element.** A `Role` does not refer to the user, so nothing repeats. An element with a list of its own is the exception, because an entity has no lists.
- **Keep the entity for a row that describes this one**, also when another projection lists the rows from the other side. Use a projection of it only when that entity is wide or brings many joins.

## One-to-Many

```java
@ProjectionOf(Owner.class)
record OwnerView(Integer id,
                 String firstName,
                 String lastName,
                 List<PetView> pets
) implements Projection<Integer> {}

@ProjectionOf(Pet.class)
record PetView(Integer id,
               String name,
               PetType type,
               Ref<Owner> owner
) implements Projection<Integer> {}

interface OwnerRepository extends EntityRepository<Owner, Integer> {
    default List<OwnerView> findAllViewByCity(Ref<City> city) {
        return select(OwnerView.class)
                .whereRef(Owner_.address.city, EQUALS, city)
                .orderBy(Owner_.lastName)
                .getResultList();
    }
}
```

- **The foreign key of the child entity connects the list**, so the projections name no column and no join. An owner without pets has an empty list, and a page counts owners.
- **Build projections from each other.** Give `PetView` a `List<VisitView> visits`, and the owners have the visits of their pets as well.
- **A list is complete**, holds an element once and is ordered by its primary key. Sort or filter it where it is used, with a stream.
- **For a few of many children, query them.** For a few per parent over many parents, make a projection with `@ProjectionQuery` (`ROW_NUMBER()`, or a fixed `WHERE`) the element of the list, with its own `@PK` and `@FK Ref<Pet> pet`.
- **Each list takes one statement for up to 1,000 parents.** `@Projected(joined = true)` on one list per projection reads it in the statement of the parents. Use it only for one row or a page with short lists.

## Many-to-Many

**The table between the two is an entity, and its primary key is its two foreign keys.** See the join entity in /storm-entity-java. The list then needs no annotation:

```java
@ProjectionOf(User.class)
record UserView(Integer id,
                String name,
                List<Role> roles  // read through UserRole
) implements Projection<Integer> {}
```

To read the columns of the join entity itself, list that entity: `List<GrantedRole> grants`, with `@ProjectionOf(UserRole.class) record GrantedRole(Role role, Instant grantedAt) implements Data {}`.

## A List Only Reads

**Create, change or remove a link by writing the entity that holds the foreign key.** Never add to a list to write.

```java
pets.insert(Pet_.builder().name("Rex").type(dog).owner(owner).build());  // the owner has one more pet
userRoles.insert(new UserRole(user, role));                              // the user has the role
userRoles.remove(new UserRole(user, role));                              // the link ends, the user and the role stay
```

With only the ids at hand, remove the link by its key: `userRoles.removeById(new UserRolePk(userId, roleId))`. To create it, read the two entities in the same transaction: `userRoles.insert(new UserRole(users.getById(userId), roles.getById(roleId)))`.

## Naming the Connection of a List

**Use `@Projected` on a list only where Storm has no single answer:**

| The connection | Annotation |
|---|---|
| The child has two foreign keys to the parent, as in `Visit(vet, assistant)`. Every list of visits names its key | `@Projected("vet") List<VisitView> visits` and `@Projected("assistant") List<VisitView> assisted` |
| The rows are two foreign keys away: a visit has a pet, a pet has an owner | `@Projected("pet.owner") List<VisitView> visits` in a projection of `Owner` |
| The entity between the two has a key of its own, or there are two such entities | `@Projected(through = Review.class) List<Product> reviewed` |
| The entity between the two refers to one table twice, as in `Follow(follower, followed)` | `@Projected(value = "followed", through = Follow.class) List<User> followers` |

The path is the foreign key to follow. It starts at the elements, or at the `through` entity, and ends at the key to the projection. An element is in the list once, however many rows lead to it. To get one element for every connecting row, list the connecting rows themselves.

## Columns of Related Rows

**Name the path for a column of another table or with another name.** Leave the annotation out where the name is the same:

```java
@ProjectionOf(Pet.class)
record PetSummary(Integer id,
                  String name,
                  @Projected("owner.lastName") String ownerLastName,
                  @Projected("owner.address.city.name") String cityName
) implements Projection<Integer> {}
```

The path is the one of the metamodel, `Pet_.owner.lastName`, also through a `Ref`. The component is `@Nullable` where a foreign key on the path is. Where the caller treats the owner as one thing, hold it as one: `OwnerSummary owner` in `PetWithOwner`. Only a projection with `@ProjectionOf` can hold a projection with such paths as its foreign key. Elsewhere, refer to it with a `Ref`.

## Rules of `@ProjectionOf`

- **A projection of a table that has an entity always names the entity with `@ProjectionOf`.** Never map the table a second time with `@DbTable`.
- **Leave out `@PK`, `@FK`, `@UK`, `@DbColumn`, `@Json` and `@Convert`.** The entity has them. Write `@Convert` or `@Json` only to read a column through another conversion.
- **Every component except a list has the name of a component of the entity, or a path.** A wrong name or type is a compile error. Add a column the entity does not map to the entity.
- **A foreign key keeps its nullability.** Requiring an owner that the entity has as nullable is an error.
- **A list is a `List`**, never a `Set`, `Map` or array, and only in a type with `@ProjectionOf`. The projection that holds it has the primary key.
- **Implement `Projection<ID>`.** A type that is only an element of a list or the result of one query can implement `Data` and leave out the key.
- **The source is never a type with `@ProjectionOf` itself.** It is an entity, or a projection that maps a view or a query.

## Query It

- **Select it in the repository of the entity**: `select(OwnerView.class)` in `OwnerRepository`. No repository of its own: that is for a projection without an entity.
- **Conditions and order take the paths of the entity**, also for columns the projection leaves out: `select(OwnerView.class).where(Owner_.address.city, EQUALS, city).orderBy(Owner_.lastName)`. Never add a component that only a condition needs.
- **Filter parents by their children with a semi-join**: `select(OwnerView.class).semiJoin(Pet.class).on(Owner.class).where(Pet_.name, EQUALS, "Leo")`. A list has no path. The semi-join selects parents and does not shorten the list, which still holds all pets of each owner found.
- **`fetch` resolves a `Ref` only for the type the query starts from.** `select(PetView.class).fetch(Pet_.owner)` is refused. Start from the projection: `orm.projection(PetView.class).select().fetch(PetView_.owner)`. When every reader of the class needs the owner, hold it inline instead (Step 3).
- **`getResultStream()` is refused with a list.** Use `getResultList()`, `page`, `slice`, `scroll` or `windows(size)`.
- **A projection with a list is read by itself or as the element of a list**, never as a field of a result class. In `OwnerWithPetCount`, hold `Owner` and not `OwnerView`.
- **The statements of one read see one snapshot only at `REPEATABLE_READ`.** At `READ_COMMITTED` a list can hold a row that was added after its parents were read. Read in a transaction at `REPEATABLE_READ` where that matters.

## Projections Without an Entity

**A database view or a query of your own has no entity, so the projection declares its keys itself** and has a `ProjectionRepository`:

```java
// Maps the view owner_address_view
record OwnerAddressView(@PK Integer id, String fullName, String city) implements Projection<Integer> {}

@ProjectionQuery("SELECT visit_date, COUNT(*) AS visit_count FROM visit GROUP BY visit_date")
record DailyVisits(LocalDate visitDate, int visitCount) implements Projection<Void> {}

// Every owner. COUNT(p.id) is 0 for an owner without pets, COUNT(*) is 1
@ProjectionQuery("""
    SELECT o.id AS owner_id, COUNT(p.id) AS pet_count
    FROM owner o
    LEFT JOIN pet p ON p.owner_id = o.id
    GROUP BY o.id
    """)
record OwnerWithPetCount(@PK @FK Owner owner, int petCount) implements Projection<Integer> {}
```

## Check Before You Finish

1. Would an existing class have served? If so, remove the new one.
2. Does each name match the table in Step 2, and is there at most one `<Entity>View` per entity?
3. Does each child hold its parent as a `Ref`, and is there no entity in a list that repeats its parent?
4. Does any code read children in a loop, or group them with `groupingBy` after the read? Use the list.
5. Does any code build a DTO with the same fields? Return the projection.

**Then write a `@StormTest`**: `orm.validateSchema(List.of(OwnerView.class, PetView.class))` returns no errors, and with `SqlCapture` the read takes one statement plus one per list, for up to 1,000 parents. A page can take one more, for its count:

```java
List<OwnerView> owners = capture.execute(() -> orm.repository(OwnerRepository.class).findAllViewByCity(Ref.of(city)));
assertEquals(2, capture.count(Operation.SELECT));  // the owners, and their pets
```

Tell the user which classes you added, why an existing one did not serve, and the SQL they run.
