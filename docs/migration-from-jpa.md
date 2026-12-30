import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

# Migration from JPA

This guide helps you transition from JPA/Hibernate to Storm. The two frameworks can coexist in the same application, allowing you to migrate gradually, one entity or repository at a time.

## Key Differences

| JPA/Hibernate | Storm |
|---------------|-------|
| Mutable entities with proxies | Immutable records/data classes |
| Managed persistence context | Stateless operations |
| Lazy loading by default | The entity graph in one statement, and one more per list of a projection |
| `@Entity`, `@Id`, `@Column` | `@PK`, `@FK`, `@DbColumn` |
| JPQL / Criteria API | Type-safe DSL / SQL Templates |
| EntityManager | ORMTemplate |
| `@ManyToOne` | `@FK` annotation |
| `@OneToMany` | Query on the `@FK`, or a projection with a list |
| `@ManyToMany` | An entity for the join table, and a projection with a list of the other side |
| DTO and interface projections | A [projection of the entity](projections.md#projection-of-an-entity) with `@ProjectionOf`, and `@Projected("owner.lastName")` for a column of a related row |
| Cascade types on mappings | Write sets per call site |

## Entity Migration

The biggest conceptual shift from JPA to Storm is the move from mutable, proxy-backed classes to immutable records and data classes. In JPA, entities carry hidden state: change-tracking proxies, managed lifecycle, and lazy-loading hooks injected via bytecode. Storm eliminates all of this. An entity is a plain value object with annotations that describe its mapping. The database interaction happens in repositories and templates, not inside the entity itself.

This separation makes entities safe to pass across layers, serialize, and store in collections without worrying about detachment or session scope.

### Complete Before/After Walkthrough

The following example demonstrates migrating a complete JPA entity with relationships, a Spring Data repository, and JPQL queries to their Storm equivalents.

**JPA Entity:**

```java
@Entity
@Table(name = "pet")
public class Pet {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false)
    private String name;

    @Column(name = "birth_date", nullable = false)
    private LocalDate birthDate;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "type_id")
    private PetType type;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "owner_id")
    private Owner owner;

    // Getters and setters (15+ lines omitted)...
}
```

**Storm Entity:**

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
data class Pet(
    @PK val id: Int = 0,
    val name: String,
    val birthDate: LocalDate,
    @FK val type: PetType,
    @FK val owner: Owner?
) : Entity<Int>
```

Storm derives the table name (`pet`) from the class name and column names (`name`, `birth_date`, `type_id`, `owner_id`) from the field names, both using camelCase-to-snake_case conversion. The `@PK` annotation marks the primary key, and `@FK` marks the foreign key relationships. No `@Column`, `@Table`, `@GeneratedValue`, or `@JoinColumn` annotations are needed because the defaults match. The default value `id: Int = 0` tells Storm that the ID is auto-generated.

</TabItem>
<TabItem value="java" label="Java">

```java
record Pet(
    @PK Integer id,
    String name,
    LocalDate birthDate,
    @FK PetType type,
    @Nullable @FK Owner owner
) implements Entity<Integer> {}
```

Storm derives the table name (`pet`) from the class name and column names (`name`, `birth_date`, `type_id`, `owner_id`) from the field names, both using camelCase-to-snake_case conversion. The `@PK` annotation marks the primary key, and `@FK` marks the foreign key relationships. No `@Column`, `@Table`, `@GeneratedValue`, or `@JoinColumn` annotations are needed because the defaults match. Passing `null` for the ID tells Storm that the ID is auto-generated.

</TabItem>
</Tabs>

**JPA Repository (Spring Data):**

```java
@Repository
public interface PetRepository extends JpaRepository<Pet, Integer> {

    List<Pet> findByName(String name);

    List<Pet> findByOwnerOrderByNameAsc(Owner owner);

    @Query("SELECT p FROM Pet p WHERE p.birthDate > :since")
    List<Pet> findBornAfter(@Param("since") LocalDate since);
}
```

**Storm Repository:**

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
interface PetRepository : EntityRepository<Pet, Int> {

    fun findByName(name: String): List<Pet> =
        findAll(Pet_.name eq name)

    fun findByOwner(owner: Owner): List<Pet> =
        select()
            .where(Pet_.owner eq owner)
            .orderBy(Pet_.name)
            .resultList

    fun findBornAfter(since: LocalDate): List<Pet> =
        findAll(Pet_.birthDate greater since)
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
interface PetRepository extends EntityRepository<Pet, Integer> {

    default List<Pet> findByName(String name) {
        return select()
            .where(Pet_.name, EQUALS, name)
            .getResultList();
    }

    default List<Pet> findByOwner(Owner owner) {
        return select()
            .where(Pet_.owner, EQUALS, owner)
            .orderBy(Pet_.name)
            .getResultList();
    }

    default List<Pet> findBornAfter(LocalDate since) {
        return select()
            .where(Pet_.birthDate, GREATER_THAN, since)
            .getResultList();
    }
}
```

</TabItem>
</Tabs>

The key difference is that Storm repository methods have explicit method bodies with the query logic visible in the source code. There is no query derivation from method names. Every query is IDE-navigable and compiler-checked.

## Annotation Mapping

Storm uses fewer annotations than JPA because it derives most mapping information from the entity structure itself. Table names follow from the class name (converted to snake_case), and column names follow from field names. You only need annotations for primary keys, foreign keys, and cases where the default naming does not match your schema.

| JPA | Storm |
|-----|-------|
| `@Entity` | Implement `Entity<T>` interface |
| `@Table(name = "...")` | `@DbTable("...")` |
| `@Id` | `@PK` |
| `@Column(name = "...")` | `@DbColumn("...")` |
| `@ManyToOne` | `@FK` |
| `@JoinColumn` | Column name in `@FK("...")` |
| `@Version` | `@Version` |

## Repository Migration

JPA repositories (particularly Spring Data JPA) rely on method name conventions or `@Query` annotations to define queries. Storm repositories use explicit method bodies with a type-safe DSL. This means slightly more code per method, but every query is visible in the source, IDE-navigable, and compiler-checked. There are no hidden query derivation rules to memorize.

### JPA Repository

```java
@Repository
public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByEmail(String email);
    List<User> findByCity(City city);
}
```

### Storm Repository

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
interface UserRepository : EntityRepository<User, Long> {

    fun findByEmail(email: String): User? =
        find(User_.email eq email)

    fun findByCity(city: City): List<User> =
        findAll(User_.city eq city)
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
interface UserRepository extends EntityRepository<User, Long> {

    default Optional<User> findByEmail(String email) {
        return select()
            .where(User_.email, EQUALS, email)
            .getOptionalResult();
    }

    default List<User> findByCity(City city) {
        return select()
            .where(User_.city, EQUALS, city)
            .getResultList();
    }
}
```

</TabItem>
</Tabs>

## Query Migration

Storm offers two query approaches: the type-safe DSL (using the generated metamodel) and SQL Templates (for raw SQL with type interpolation). The DSL covers common CRUD patterns concisely, while SQL Templates let you write arbitrary SQL without losing type safety on parameters and result mapping. The examples below show how each JPA query style maps to Storm equivalents.

### JPQL

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```java
// JPA
@Query("SELECT u FROM User u WHERE u.email = :email")
Optional<User> findByEmail(@Param("email") String email);
```

```kotlin
// Storm
fun findByEmail(email: String): User? =
    find(User_.email eq email)
```

</TabItem>
<TabItem value="java" label="Java">

```java
// JPA
@Query("SELECT u FROM User u WHERE u.email = :email")
Optional<User> findByEmail(@Param("email") String email);

// Storm
default Optional<User> findByEmail(String email) {
    return select()
        .where(User_.email, EQUALS, email)
        .getOptionalResult();
}
```

</TabItem>
</Tabs>

### Criteria API

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```java
// JPA Criteria
CriteriaBuilder cb = em.getCriteriaBuilder();
CriteriaQuery<User> cq = cb.createQuery(User.class);
Root<User> root = cq.from(User.class);
cq.where(cb.equal(root.get("city"), city));
return em.createQuery(cq).getResultList();
```

```kotlin
// Storm
orm.findAll(User_.city eq city)
```

</TabItem>
<TabItem value="java" label="Java">

```java
// JPA Criteria
CriteriaBuilder cb = em.getCriteriaBuilder();
CriteriaQuery<User> cq = cb.createQuery(User.class);
Root<User> root = cq.from(User.class);
cq.where(cb.equal(root.get("city"), city));
return em.createQuery(cq).getResultList();

// Storm
orm.entity(User.class)
    .select()
    .where(User_.city, EQUALS, city)
    .getResultList();
```

</TabItem>
</Tabs>

### Native Queries

```java
// JPA
@Query(value = "SELECT * FROM users WHERE email LIKE %:pattern%", nativeQuery = true)
List<User> searchByEmail(@Param("pattern") String pattern);

// Storm (Java)
orm.query(sql("SELECT ${User.class} FROM ${User.class} WHERE email LIKE ${pattern}"))
    .getResultList(User.class);
```

## Relationship Changes

JPA models relationships bidirectionally with annotations like `@OneToMany` and `@ManyToOne`, relying on lazy-loading proxies to defer fetching. Storm takes a different approach: relationships are unidirectional, defined by `@FK` on the owning side, and loaded eagerly by default in the same query. When you need deferred loading (for example, to avoid loading a large sub-graph), wrap the field type in `Ref<T>` to make fetching explicit.

### Lazy Loading to Eager/Ref

JPA default: lazy loading with proxy

```java
// JPA - fetches city on access (N+1 risk)
user.getCity().getName();
```

Storm options:

1. **Eager loading** (default with `@FK`):
```kotlin
data class User(@PK val id: Long = 0, @FK val city: City) : Entity<Long>
// City loaded in same query as User
```

2. **Deferred loading** (with `Ref`):
```kotlin
data class User(@PK val id: Long = 0, @FK val city: Ref<City>) : Entity<Long>
// City loaded explicitly when needed
val cityName = user.city.fetch().name
```

### OneToMany Collections

JPA approach:
```java
@OneToMany(mappedBy = "owner")
private List<Pet> pets;
```

Storm approach (query the "many" side):
```kotlin
val pets = orm.findAll(Pet_.owner eq owner)
```

Where the code reads owners to show them with their pets, a [projection with a list](projections.md#projection-with-lists) takes the place of the collection. It is read-only and complete when the call returns, so there is no lazy loading and no `JOIN FETCH`. The list holds a `PetView`, which refers back to its owner by key. That `Ref` takes the place of the back reference of a bidirectional association:
```kotlin
@ProjectionOf(Owner::class)
data class OwnerView(val id: Int, val firstName: String, val pets: List<PetView>) : Projection<Int>

@ProjectionOf(Pet::class)
data class PetView(val id: Int, val name: String, val owner: Ref<Owner>) : Projection<Int>

val owners = orm.projection(OwnerView::class).findAll()
```

### ManyToMany Collections

JPA approach:
```java
@ManyToMany
@JoinTable(name = "user_role")
private List<Role> roles;
```

Storm maps the join table as an [entity of its own](relationships.md#many-to-many), which is what a write inserts and deletes. A read that shows users with their roles is a projection with a list of the roles, which Storm reads through the join entity. A `Role` does not refer to a user, so the list can hold the entity itself:
```kotlin
@ProjectionOf(User::class)
data class UserView(val id: Int, val name: String, val roles: List<Role>) : Projection<Int>

val users = orm.projection(UserView::class).findAll()
```

### Changing a Relationship

In JPA you change a relationship by changing a collection or a reference, and the owning side decides what is written. In Storm you write the entity that holds the foreign key. There is no second side to update:

| JPA | Storm |
|---|---|
| `owner.getPets().add(pet)` with `pet.setOwner(owner)` | `orm insert Pet(name = "Rex", owner = owner)` |
| `pet.setOwner(newOwner)` | `orm update pet.copy(owner = newOwner)` |
| `user.getRoles().add(role)` | `orm insert UserRole(user, role)` |
| `user.getRoles().remove(role)` | `orm remove UserRole(user, role)` |

`UserRole` is the entity of the join table, with a [constructor that takes the user and the role](entities.md#composite-primary-keys). See [Creating and Removing Links](relationships.md#creating-links).

Without child collections on entities there is also nothing to cascade over. Persisting a graph of related entities is a per-call decision made with [write sets](write-sets.md); [JPA Cascades vs Write Sets](jpa-cascades-vs-write-sets.md) walks through the translation and the reasoning behind it.

## Transaction Migration

Storm supports both Spring's `@Transactional` annotation and its own programmatic `transaction {}` block. If you are migrating a Spring application, your existing `@Transactional` annotations continue to work unchanged. Storm participates in the same Spring-managed transaction. The programmatic API is useful when you want explicit control over isolation levels, propagation, or when working outside of Spring entirely.

### JPA @Transactional

```java
@Transactional
public void createUser(String email) {
    userRepository.save(new User(email));
}
```

### Storm (works with Spring @Transactional)

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
@Transactional
fun createUser(email: String) {
    orm insert User(email = email)
}
```

### Storm Programmatic

```kotlin
transaction {
    orm insert User(email = email)
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
@Transactional
public void createUser(String email) {
    orm.entity(User.class).insert(User_.builder().email(email).build());
}
```

</TabItem>
</Tabs>

## Schema Management

Storm validates your schema but does not generate or migrate it. Storm never issues DDL statements (`CREATE TABLE`, `ALTER TABLE`, etc.) against your database. For schema migrations, use dedicated tools like [Flyway](https://flywaydb.org/) or [Liquibase](https://www.liquibase.org/) alongside Storm.

If you are coming from JPA with `ddl-auto=update` or `ddl-auto=create`, you will need to manage schema changes explicitly. This is a deliberate choice: automatic schema generation is convenient for prototyping but dangerous in production, where unreviewed DDL can cause data loss or downtime. Flyway and Liquibase give you version-controlled, reviewable, repeatable migrations.

### Flyway Example Layout

A typical project structure places Flyway migrations alongside your Storm entities:

```
src/
├── main/
│   ├── kotlin/com/example/
│   │   ├── entity/
│   │   │   ├── User.kt
│   │   │   └── Order.kt
│   │   └── repository/
│   │       ├── UserRepository.kt
│   │       └── OrderRepository.kt
│   └── resources/
│       ├── application.yml
│       └── db/migration/
│           ├── V1__create_user_table.sql
│           ├── V2__create_order_table.sql
│           └── V3__add_user_email_index.sql
```

Each `V*__.sql` file contains the DDL for that migration step. Flyway runs them in order and tracks which migrations have been applied. Spring Boot auto-configures Flyway when it is on the classpath, so no additional setup is needed beyond adding the dependency.

### Recommended Schema Validation Configuration

Storm's schema validation (see [Schema Validation](validation.md)) acts as a safety net that catches drift between your entity definitions and the actual database structure. Use different modes depending on the environment:

```yaml
# Development: warn on mismatches but allow startup
storm:
  validation:
    schema-mode: warn

# CI and production: block startup if entities don't match the schema
storm:
  validation:
    schema-mode: fail
```

The `warn` mode is useful during development when you are iterating on both entities and migrations simultaneously. The `fail` mode is recommended for CI pipelines and production, where a mismatch indicates either a missing migration or an entity definition that is out of sync. See [Validation](validation.md) for details on the checks performed and how to suppress known mismatches with `@DbIgnore`.

## Gradual Migration Strategy

A full rewrite is rarely practical. Storm and JPA can share the same DataSource, so you can migrate incrementally without a flag day. Start with leaf entities (those with no inbound foreign keys from other JPA entities) and work inward. Each migrated entity reduces your JPA surface area without breaking existing code.

1. **Add Storm dependencies** alongside JPA.
2. **Create Storm entities** for new tables.
3. **Migrate simple entities first** (no complex relationships).
4. **Replace lazy loading with Ref** where needed.
5. **Migrate repositories** one at a time.
6. **Update service layer** to use Storm repositories.
7. **Remove JPA entities and dependencies** when complete.

## Running Storm Alongside JPA

Storm and JPA can coexist in the same Spring Boot application. Both frameworks use JDBC under the hood, so they share the same `DataSource`, connection pool, and Spring-managed transactions. This means a single `@Transactional` method can call both a JPA repository and a Storm repository, and both operations will participate in the same database transaction.

This works because Spring's `PlatformTransactionManager` manages the underlying JDBC connection. Both JPA (via its `EntityManager`) and Storm (via its `ORMTemplate`) obtain connections from the same `DataSource`, and Spring ensures they share the transaction context.

### Configuration

No special configuration is needed beyond making sure Storm's `ORMTemplate` uses the same `DataSource` that JPA uses. Spring Boot's auto-configuration handles this automatically when you include the Storm Spring Boot Starter.

### Example: Mixed JPA and Storm Service

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
// JPA entity (legacy)
@Entity
@jakarta.persistence.Table(name = "legacy_customer")
class LegacyCustomer {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
    var name: String = ""
    var email: String = ""
}

// JPA repository (legacy)
interface LegacyCustomerRepository : JpaRepository<LegacyCustomer, Long>

// Storm entity (new)
data class CustomerProfile(
    @PK val id: Long = 0,
    val customerId: Long,
    val bio: String,
    val avatarUrl: String?
) : Entity<Long>

// Storm repository (new)
interface CustomerProfileRepository : EntityRepository<CustomerProfile, Long> {
    fun findByCustomerId(customerId: Long): CustomerProfile? =
        find(CustomerProfile_.customerId eq customerId)
}

// Service that uses both
@Service
class CustomerService(
    private val legacyCustomerRepository: LegacyCustomerRepository,
    private val customerProfileRepository: CustomerProfileRepository
) {
    @Transactional
    fun createCustomerWithProfile(name: String, email: String, bio: String): CustomerProfile {
        // JPA insert
        val customer = LegacyCustomer().apply {
            this.name = name
            this.email = email
        }
        legacyCustomerRepository.save(customer)

        // Storm insert in the same transaction
        val profile = CustomerProfile(
            customerId = customer.id!!,
            bio = bio,
            avatarUrl = null
        )
        customerProfileRepository.insert(profile)
        return profile
    }
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
// JPA entity (legacy)
@jakarta.persistence.Entity
@jakarta.persistence.Table(name = "legacy_customer")
public class LegacyCustomer {
    @jakarta.persistence.Id
    @jakarta.persistence.GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String name;
    private String email;
    // getters and setters omitted
}

// JPA repository (legacy)
public interface LegacyCustomerRepository extends JpaRepository<LegacyCustomer, Long> {}

// Storm entity (new)
public record CustomerProfile(
    @PK Long id,
    long customerId,
    String bio,
    @Nullable String avatarUrl
) implements Entity<Long> {}

// Storm repository (new)
public interface CustomerProfileRepository extends EntityRepository<CustomerProfile, Long> {
    default Optional<CustomerProfile> findByCustomerId(long customerId) {
        return select()
            .where(CustomerProfile_.customerId, EQUALS, customerId)
            .getOptionalResult();
    }
}

// Service that uses both
@Service
public class CustomerService {

    private final LegacyCustomerRepository legacyCustomerRepository;
    private final CustomerProfileRepository customerProfileRepository;

    public CustomerService(LegacyCustomerRepository legacyCustomerRepository,
                           CustomerProfileRepository customerProfileRepository) {
        this.legacyCustomerRepository = legacyCustomerRepository;
        this.customerProfileRepository = customerProfileRepository;
    }

    @Transactional
    public CustomerProfile createCustomerWithProfile(String name, String email, String bio) {
        // JPA insert
        var customer = new LegacyCustomer();
        customer.setName(name);
        customer.setEmail(email);
        legacyCustomerRepository.save(customer);

        // Storm insert in the same transaction
        var profile = CustomerProfile_.builder().customerId(customer.getId()).bio(bio).build();
        customerProfileRepository.insert(profile);
        return profile;
    }
}
```

</TabItem>
</Tabs>

Both the JPA `save()` and the Storm `insert()` execute within the same database transaction. If either operation fails, the entire transaction rolls back. This works because both frameworks delegate to Spring's transaction manager, which coordinates the underlying JDBC connection.

## Common Pitfalls

The most frequent issues arise from habits carried over from JPA. The following patterns cover the mistakes that developers encounter most often during migration.

### Missing Eager Fetch

In JPA, relationships are lazy-loaded by default, so you can define a foreign key column as a raw ID and still access the related entity through the proxy. Storm has no proxies. If you declare a field as a raw ID (e.g., `val cityId: Long`), Storm treats it as a plain column value with no relationship. To load the related entity, use `@FK` with the entity type.

```kotlin
// Wrong - city not available
data class User(@PK val id: Long = 0, val cityId: Long) : Entity<Long>

// Right - city loaded with user
data class User(@PK val id: Long = 0, @FK val city: City) : Entity<Long>
```

### Mutable Habits

JPA entities are mutable: you call setters, and the persistence context tracks changes automatically. Storm entities are immutable values. To modify an entity, create a new instance with the changed fields using Kotlin's `copy()` method or Java's record `with` pattern. The original instance remains unchanged, which makes reasoning about state straightforward.

```kotlin
// Wrong (JPA style)
user.setName("New Name")

// Right (Storm style)
val updated = user.copy(name = "New Name")
orm update updated
```

### Collection Expectations

Storm intentionally does not support collection fields on entities. This is a deliberate design choice. Collections on entities lead to lazy loading, N+1 queries, and unpredictable behavior. Query the relationship, or read it with a [projection with a list](projections.md#projection-with-lists):

```kotlin
// Wrong expectation
val orders = user.orders  // Not supported

// Right approach
val orders = orm.findAll(Order_.user eq user)
```

## Schema Validation

If you relied on Hibernate's `ddl-auto=validate` to catch entity/schema mismatches, Storm offers the same capability through its schema validation feature. Enable it in `application.yml`:

```yaml
storm:
  validation:
    schema-mode: fail
```

This validates all entity definitions against the database schema at startup and blocks if any mismatches are found. See [Configuration: Schema Validation](configuration.md#schema-validation) for details on the checks performed, warning vs. error severity, strict mode, and `@DbIgnore` for suppressing known mismatches.

## Bean Validation on Entities

Hibernate runs Bean Validation on entities at flush. Storm has no flush and validates nothing on its own, so each annotation moves to where its rule belongs. See [Validating Data](data-validation.md).

- **`@Valid` stays on the request type.** Required fields, formats and product limits are checked there, before an entity is built.
- **`@Size` and `@Digits` that restate a column go away.** `validate` and `validateOrThrow` read the limits from the schema.
- **An invariant moves to the record's constructor**, so an invalid entity cannot exist.

To keep annotations on entities during a migration, a short `EntityCallback` runs a `Validator` on every write:

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

```kotlin
class BeanValidationCallback(private val validator: Validator) : EntityCallback<Entity<*>> {
    override fun beforeInsert(entity: Entity<*>): Entity<*> = validated(entity)
    override fun beforeUpdate(entity: Entity<*>): Entity<*> = validated(entity)

    private fun validated(entity: Entity<*>): Entity<*> {
        val violations = validator.validate(entity)
        if (violations.isNotEmpty()) {
            throw ConstraintViolationException(violations)
        }
        return entity
    }
}
```

</TabItem>
<TabItem value="java" label="Java">

```java
public class BeanValidationCallback implements EntityCallback<Entity<?>> {
    private final Validator validator;

    public BeanValidationCallback(Validator validator) {
        this.validator = validator;
    }

    @Override
    public Entity<?> beforeInsert(Entity<?> entity) {
        return validated(entity);
    }

    @Override
    public Entity<?> beforeUpdate(Entity<?> entity) {
        return validated(entity);
    }

    private Entity<?> validated(Entity<?> entity) {
        var violations = validator.validate(entity);
        if (!violations.isEmpty()) {
            throw new ConstraintViolationException(violations);
        }
        return entity;
    }
}
```

</TabItem>
</Tabs>

## What You Gain

After migrating from JPA to Storm, you can expect:

- **No more N+1 queries.** The types you read decide [how many statements a call takes](relationships.md#statements-per-call), not the number of rows.
- **No more LazyInitializationException.** No proxies, no surprise database hits.
- **No more detached entity errors.** Entities are stateless and always safe to use.
- **Simpler entities.** Records and data classes with a few annotations replace complex JPA mappings.
- **Predictable SQL.** What you see is what gets executed, no hidden query generation.
- **Fewer lines of code.** Typically ~5 lines per entity vs. ~30 for JPA.
