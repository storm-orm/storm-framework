/*
 * Copyright 2024 - 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package st.orm.repository;

import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IN;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import st.orm.Data;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Inline;
import st.orm.IntegrityViolation;
import st.orm.IntegrityViolationException;
import st.orm.Metamodel;
import st.orm.NoResultException;
import st.orm.NonUniqueResultException;
import st.orm.PK;
import st.orm.Page;
import st.orm.Pageable;
import st.orm.PersistenceException;
import st.orm.Ref;
import st.orm.Scrollable;
import st.orm.Slice;
import st.orm.UnexpectedRowCountException;
import st.orm.Window;
import st.orm.template.Model;
import st.orm.template.PredicateBuilder;
import st.orm.template.Predicates;
import st.orm.template.QueryBuilder;
import st.orm.template.Template;

/**
 * Provides a generic interface with CRUD operations for entities.
 *
 * <h1>Using Entity Repositories</h1>
 *
 * <p>Entity repositories provide a high-level abstraction for managing entities in the database. They offer a set of
 * methods for creating, reading, updating, and deleting entities, as well as querying and filtering entities based on
 * specific criteria. The {@code EntityRepository} interface is designed to work with entity records that implement the
 * {@link Entity} interface, providing a consistent and type-safe way to interact with the database.</p>
 *
 * <h2>Entity Definition</h2>
 * <p>Define the entity records to use them to in combination with repositories. The {@link Entity} interface is a
 * marker interface that indicates that the record is an entity and has a primary key of type {@code ID}. The {@link PK}
 * annotation is used to mark the primary key field of the entity record. The {@link FK} annotation is used to mark
 * the foreign key field of the entity record. The {@link Inline} annotation (optional) is used to mark the record
 * component that is inlined in the entity record.</p>
 *
 * <p>Example:</p>
 * <pre>{@code
 * record City(@PK int id,
 *             String name,
 *             long population
 * ) implements Entity<Integer> {};
 *
 * record Address(String street, String postalCode, @FK City city)
 *
 * record User(@PK int id,
 *             String email,
 *             LocalDate birthDate,
 *             @Inline Address address
 * ) implements Entity<Integer> {};
 * }</pre>
 *
 * <h2>Repository Lookup</h2>
 * <p>An entity repository can be obtained by invoking {@code entity} on an {@code ORMTemplate} with the desired entity
 * class. The orm template can be requested as demonstrated below. Orm templates are supported for
 * Data Sources and JDBC Connections.</p>
 * <pre>{@code
 * ORMTemplate orm = ORMTemplate.of(dataSource);
 * EntityRepository<User> users = orm.entity(User.class);
 * }</pre>
 * <p>Alternatively, a specialized repository can be requested by calling the {@code repository} method with the repository
 * class. Specialized repositories allow specialized repository methods to be defined in the repository interface. The
 * specialized repository can be used to implement specialized queries or operations that are specific to the entity type.
 * The specialized logic can utilize the {@link QueryBuilder} interface to build SELECT and DELETE statements.</p>
 * <pre>{@code
 * interface UserRepository extends EntityRepository<User> {
 *
 *     // Specialized repository methods go here:
 *
 *     default Optional<User> findByEmail(String email) {
 *         return select()
 *                 .where(User_.email, EQUALS, email)
 *                 .getOptionalResult();
 *     }
 * }
 *
 * UserRepository userRepository = orm.repository(UserRepository.class)
 * }</pre>
 *
 * <h2>Repository Injection</h2>
 * <p>A specialized repository can also be injected using Spring's dependency injection mechanism when the
 * {@code storm-spring} package is included in the project. Check the storm-spring package to lean how to make
 * repositories available to the application for dependency injection.</p>
 *
 * <h2>CRUD Operations</h2>
 * <p>Entity repositories provide a set of methods for creating, reading, updating, and deleting entities in the
 * database. The following sections provide examples of how to use these methods to interact with the database.</p>
 *
 * <h3>Create</h3>
 *
 * <p>Insert a user into the database. The template engine also supports insertion of multiple entries in batch mode by
 * passing a list of entities. Alternatively, insertion can also be executed using a stream of entities.</p>
 * <pre>{@code
 * User user = ...;
 * userRepository.insert(user);
 * }</pre>
 *
 * <h3>Read</h3>
 *
 * <p>Select all users from the database that are linked to cities with the name "Sunnyvale". The static metamodel is
 * used to specify the City entity in the QueryBuilder's entity graph.</p>
 * <pre>{@code
 * List<City> cities = cityRepository.findByName("Sunnyvale")
 * List<User> users = userRepository
 *         .select()
 *         .where(User_.address.city, IN, cities) // Type-safe metamodel.
 *         .getResultList();
 * }</pre>
 * <p>Alternatively, {@code getResultStream()} can be invoked to load the users lazily.</p>
 *
 * <p>The QueryBuilder also allows the previous queries to be combined into a single select query, using the
 * User's static metamodel to specify the city name field in the QueryBuilder's entity graph.</p>
 * <pre>{@code
 * List<User> users = userRepository
 *         .select()
 *         .where(User_.address.city.name, EQUALS, "Sunnyvale") // Type-safe metamodel.
 *         .getResultList();
 * }</pre>
 *
 * <h4>Update</h4>
 *
 * <p>Update a user in the database. The repository also supports updates for multiple entries in batch model by passing
 * a list of entities. Alternatively, updates can also be executed using a stream of entities.</p>
 * <pre>{@code
 * User user = ...;
 * userRepository.update(user);
 * }</pre>
 *
 * <h3>Delete</h3>
 *
 * <p>Remove user from the database. The repository also supports removals for multiple entries in batch mode by passing a
 * list entities or primary keys. Alternatively, removal can be executed using a stream of entities.
 * <pre>{@code
 * User user = ...;
 * userRepository.remove(user);
 * }</pre>
 *
 * <p>Also here, the QueryBuilder can be used to create specialized statement, for instance, to delete all users where
 * the email field IS NULL.</p>
 * <pre>{@code
 * repository
 *         .delete()
 *         .where(User_.email, IS_NULL) // Type-safe metamodel.
 *         .executeUpdate();
 * }</pre>
 *
 * @see QueryBuilder
 * @param <E> the type of entity managed by this repository.
 * @param <ID> the type of the primary key of the entity.
 */
public interface EntityRepository<E extends Entity<ID>, ID> extends Repository {

    /**
     * Returns the entity model associated with this repository.
     *
     * @return the entity model.
     */
    Model<E, ID> model();

    /**
     * Creates a new ref entity instance with the specified primary key.
     *
     * <p>This method creates a lightweight reference that encapsulates only the primary key of an entity,
     * without loading the full entity data into memory. The complete record can be fetched on demand by invoking
     * {@link Ref#fetch()}, which will trigger a separate database call.</p>
     *
     * @param id the primary key of the entity.
     * @return a ref entity instance containing only the primary key.
     * @since 1.3
     */
    Ref<E> ref(ID id);

    /**
     * Creates a new ref entity instance for the specified entity.
     *
     * <p>This method wraps a fully loaded entity in a reference. The returned ref is attached and keeps the entity
     * loaded: calling {@link Ref#fetch()} returns the entity without a database call. Use {@link #unload} instead
     * when the record data should be dropped and re-fetched on demand.</p>
     *
     * @param entity the entity to wrap in a ref.
     * @return an attached, loaded ref wrapping the provided entity.
     * @since 1.3
     */
    Ref<E> ref(E entity);

    /**
     * Unloads the given entity from memory by converting it into a lightweight ref containing only its primary key.
     *
     * <p>This method discards the full entity data and returns an attached ref that encapsulates just the primary key.
     * The actual record is not retained in memory, but can be retrieved on demand by calling {@link Ref#fetch()},
     * which will trigger a new database call. This approach is particularly useful when you need to minimize memory
     * usage while keeping the option to re-fetch the complete record later.</p>
     *
     * <p>Unlike {@link Ref#unload()}, which returns a detached ref, this method returns an attached ref that can
     * re-fetch the entity from the database.</p>
     *
     * @param entity the entity to unload into a lightweight ref.
     * @return an attached ref containing only the primary key of the entity, allowing the full record to be fetched
     * again when needed.
     * @since 1.3
     */
    Ref<E> unload(E entity);

    // Query builder methods.

    /**
     * Creates a new query builder for selecting entities of the type managed by this repository.
     *
     * @return a new query builder for the entity type.
     */
    QueryBuilder<E, E, ID> select();

    /**
     * Creates a new query builder for the entity type managed by this repository.
     *
     * @return a new query builder for the entity type.
     */
    QueryBuilder<E, Long, ID> selectCount();

    /**
     * Creates a new query builder for the specified {@code selectType}.
     *
     * <p>The query selects the columns of {@code selectType}, which is the type of this repository or a type the query
     * joins, by a foreign key or by an explicit join. A projection of either, declared with {@code @ProjectionOf}, is
     * selected in its place. A result of any other shape names its columns in a template.</p>
     *
     * @param selectType the type to select.
     * @return a new query builder for the specified {@code selectType}.
     * @param <R> the result type of the query.
     */
    <R extends Data> QueryBuilder<E, R, ID> select(Class<R> selectType);

    /**
     * Creates a new query builder for selecting refs to entities of the type managed by this repository.
     *
     * <p>This method is typically used when you only need the primary keys of the entities initially, and you want to
     * defer fetching the full data until it is actually required. The query builder will return ref instances that
     * encapsulate the primary key. To retrieve the full entity, call {@link Ref#fetch()}, which will perform an
     * additional database query on demand.</p>
     *
     * @return a new query builder for selecting refs to entities.
     * @since 1.3
     */
    QueryBuilder<E, Ref<E>, ID> selectRef();

    /**
     * Creates a new query builder for the specialized {@code selectType} and specialized {@code template} for the select clause.
     *
     * @param selectType the result type of the query.
     * @param template the specialized template for the select clause.
     * @return a new query builder for the specialized {@code selectType}.
     * @param <R> the result type of the query.
     */
    <R> QueryBuilder<E, R, ID> select(Class<R> selectType, Template template);

    /**
     * Creates a new query builder for selecting refs to entities of the type managed by this repository.
     *
     * <p>This method is typically used when you only need the primary keys of the entities initially, and you want to
     * defer fetching the full data until it is actually required. The query builder will return ref instances that
     * encapsulate the primary key. To retrieve the full entity, call {@link Ref#fetch()}, which will perform an
     * additional database query on demand.</p>
     *
     * @param refType the type that is selected as ref.
     * @return a new query builder for selecting refs to entities.
     * @since 1.3
     */
    <R extends Data> QueryBuilder<E, Ref<R>, ID> selectRef(Class<R> refType);

    /**
     * Creates a new query builder for delete entities of the type managed by this repository.
     *
     * @return a new query builder for the entity type.
     */
    QueryBuilder<E, ?, ID> delete();

    /**
     * Creates a new query builder for updating entities of the type managed by this repository.
     *
     * <p>The builder sets the columns named through {@code set} on the rows its conditions select, in one statement,
     * without reading them:</p>
     *
     * <pre>{@code
     * pets.update()
     *     .set(Pet_.owner, newOwner)
     *     .where(Pet_.owner, EQUALS, previousOwner)
     *     .executeUpdate();
     * }</pre>
     *
     * <p>It requires a WHERE clause unless {@link QueryBuilder#unsafe()} is called, and it increments the version
     * column of a versioned entity, so an entity read before the statement fails its optimistic lock check when it is
     * updated afterwards. Entity callbacks do not fire, since the statement carries no entity, and the entities of
     * this type observed in the current transaction are forgotten once it runs, so a later update of one writes all
     * of its columns rather than relying on dirty checking.</p>
     *
     * @return a new query builder for the entity type.
     * @since 1.16
     */
    QueryBuilder<E, ?, ID> update();

    // Base methods.

    /**
     * Returns the number of entities in the database of the entity type supported by this repository.
     *
     * @return the total number of entities in the database as a long value.
     * @throws PersistenceException if the count operation fails due to underlying database issues, such as
     * connectivity.
     */
    long count();

    /**
     * Checks if any entity of the type managed by this repository exists in the database.
     *
     * @return true if at least one entity exists, false otherwise.
     * @throws PersistenceException if there is an underlying database issue during the operation.
     */
    boolean exists();

    /**
     * Checks if an entity with the specified primary key exists in the database.
     *
     * <p>The statement stops at the first matching row.</p>
     *
     * @param id the primary key of the entity to check for existence.
     * @return true if an entity with the specified primary key exists, false otherwise.
     * @throws PersistenceException if there is an underlying database issue during the operation.
     */
    boolean existsById(ID id);

    /**
     * Checks if an entity with the specified primary key exists in the database.
     *
     * <p>The statement stops at the first matching row.</p>
     *
     * @param ref the primary key of the entity to check for existence, expressed as a ref.
     * @return true if an entity with the specified primary key exists, false otherwise.
     * @throws PersistenceException if there is an underlying database issue during the operation.
     */
    boolean existsByRef(Ref<E> ref);

    /**
     * Checks an entity against its columns without writing it, and returns every violation found: a null in a field
     * whose column refuses it, a string longer than its character column, and a decimal with more digits before the
     * decimal point than its column holds. An empty list means every value fits its column.
     *
     * <p>The column limits come from the database schema loaded at startup, through schema validation or
     * {@code loadSchema()}; no annotation restates them, and neither this method nor a write reads the schema. The
     * checks are never stricter than the database: a string's length counts code points, and a database that stores
     * any value whatever the declared size is not checked against it and needs no schema.</p>
     *
     * <p>The violations are the same type the database's own refusal of a write reports through
     * {@link IntegrityViolationException}, so one handler serves both. Rules that depend on other rows, such as a
     * unique key or a foreign key's target, are the database's to check; they are not checked here.</p>
     *
     * @param entity the entity to check.
     * @return the violations, empty when every value fits its column.
     * @throws PersistenceException if the database schema is not loaded, or the entity's values cannot be read.
     * @since 1.16
     */
    List<IntegrityViolation> validate(E entity);

    /**
     * Checks an entity against its columns as {@link #validate(Entity)} does, and throws when a value does not fit,
     * with every violation found. The exception passes through the template's exception mapper as a violation the
     * database reported does, so a handler that catches the one catches the other.
     *
     * @param entity the entity to check.
     * @throws IntegrityViolationException if a value does not fit its column; carries every violation found.
     * @throws PersistenceException if the database schema is not loaded, or the entity's values cannot be read.
     * @since 1.16
     */
    void validateOrThrow(E entity);

    /**
     * Inserts an entity into the database.
     *
     * <p>This method adds a new entity to the database. It ensures that the entity is persisted according to the defined
     * database constraints and entity model. It's critical for the entity to be fully initialized as per the entity
     * model requirements.</p>
     *
     * @param entity the entity to insert. The entity must satisfy all model constraints.
     * @throws IntegrityViolationException if the database refuses the entity for a constraint, or a field whose
     *                                     column refuses a null holds one.
     * @throws PersistenceException if the insert operation fails. This can happen due to a variety of reasons,
     *                              including database constraints violations, connectivity issues, or if the entity parameter is null.
     */
    void insert(E entity);

    /**
     * Inserts an entity into the database.
     *
     * <p>This method adds a new entity to the database. It ensures that the entity is persisted according to the defined
     * database constraints and entity model. It's critical for the entity to be fully initialized as per the entity
     * model requirements.</p>
     *
     * @param entity the entity to insert. The entity must satisfy all model constraints.
     * @param ignoreAutoGenerate true to ignore the auto-generate flag on the primary key and explicitly insert the
     *                           provided primary key value. Use this flag only when intentionally providing the primary
     *                           key value (e.g., migrations, data exports).
     * @throws PersistenceException if the insert operation fails. This can happen due to a variety of reasons,
     *                              including database constraints violations, connectivity issues, or if the entity parameter is null.
     */
    void insert(E entity, boolean ignoreAutoGenerate);

    /**
     * Inserts an entity into the database and returns its primary key.
     *
     * <p>This method adds a new entity to the database and upon successful insertion, returns the primary key assigned to
     * the entity when the primary key is generated by the database (e.g., auto-incremented). Otherwise, if the primary
     * key is not generated by the database, the method returns an empty optional.</p>
     *
     * @param entity the entity to insert. The entity must satisfy all model constraints.
     * @return the generated primary key of the successfully inserted entity.
     * @throws PersistenceException if the insert operation fails for reasons such as database constraints violations,
     *                              connectivity issues, or if the entity parameter is null.
     */
    ID insertAndFetchId(E entity);

    /**
     * Inserts a single entity into the database and returns the inserted entity with its current state.
     *
     * <p>This method inserts the provided entity into the database. Upon successful insertion, it returns
     * the entity as it exists in the database after the operation. This ensures that the returned entity
     * includes any modifications applied during the insertion process, such as generated primary keys,
     * default values, or other automatic changes triggered by the database.</p>
     *
     * @param entity the entity to be inserted. The entity must be non-null and contain valid data for insertion
     *               into the database.
     * @return the inserted entity, reflecting its state in the database after insertion. This includes any
     *         database-applied changes such as primary key assignments or default values.
     * @throws PersistenceException if the insertion operation fails due to database issues, such as connectivity
     *                              problems, constraints violations, or invalid entity data.
     */
    E insertAndFetch(E entity);

    /**
     * Updates a single entity in the database.
     *
     * <p>This method updates the provided entity in the database, modifying its existing record to reflect the
     * current state of the entity. It is intended for cases where only one entity needs to be updated.</p>
     *
     * @param entity the entity to be updated. The entity must be non-null and contain valid data for updating
     *               its corresponding record in the database.
     * @throws PersistenceException if the update operation fails due to database issues, such as connectivity
     *                              problems, constraints violations, or invalid entity data.
     */
    void update(E entity);

    /**
     * Updates a single entity in the database and returns the updated entity with its current state.
     *
     * <p>This method updates the provided entity in the database and, upon successful completion,
     * returns the entity as it exists in the database after the update operation. This ensures that the returned
     * entity reflects any modifications applied during the update process, such as updated timestamps,
     * versioning, or other automatic changes triggered by the database.</p>
     *
     * @param entity the entity to be updated. The entity must be non-null and contain valid data for updating
     *               its corresponding record in the database.
     * @return the updated entity, reflecting its state in the database after the update. This includes any
     *         database-applied changes such as modified timestamps or version numbers.
     * @throws PersistenceException if the update operation fails due to database issues, such as connectivity
     *                              problems, constraints violations, or invalid entity data.
     */
    E updateAndFetch(E entity);

    /**
     * Inserts or updates a single entity in the database.
     *
     * <p>This method performs an "upsert" operation on the provided entity. If the entity does not already exist
     * in the database, it will be inserted. If it does exist, it will be updated to reflect the current state of
     * the entity. This approach ensures that the entity is either created or brought up-to-date, depending on
     * its existence in the database.</p>
     *
     * @param entity the entity to be inserted or updated. The entity must be non-null and contain valid data
     *               for insertion or update in the database.
     * @throws PersistenceException if the upsert operation fails due to database issues, such as connectivity
     *                              problems, constraints violations, or invalid entity data.
     */
    void upsert(E entity);

    /**
     * Inserts or updates a single entity in the database and returns its ID.
     *
     * <p>This method performs an "upsert" operation on the provided entity. If the entity does not already exist
     * in the database, it will be inserted; if it exists, it will be updated. Upon successful completion,
     * the method returns the ID of the entity as stored in the database. This approach ensures that the entity
     * is either created or brought up-to-date, depending on its existence in the database.</p>
     *
     * @param entity the entity to be inserted or updated. The entity must be non-null and contain valid data
     *               for insertion or update in the database.
     * @return the ID of the upserted entity, reflecting its identifier in the database.
     * @throws PersistenceException if the upsert operation fails due to database issues, such as connectivity
     *                              problems, constraints violations, or invalid entity data.
     */
    ID upsertAndFetchId(E entity);

    /**
     * Inserts or updates a single entity in the database and returns the entity with its current state.
     *
     * <p>This method performs an "upsert" operation on the provided entity. If the entity does not already exist
     * in the database, it will be inserted; if it exists, it will be updated. Upon successful completion,
     * the method returns the entity as it exists in the database after the upsert operation. This ensures that
     * the returned entity reflects any modifications applied during the upsert process, such as generated primary keys,
     * updated timestamps, or default values set by the database.</p>
     *
     * @param entity the entity to be inserted or updated. The entity must be non-null and contain valid data
     *               for insertion or update in the database.
     * @return the upserted entity, reflecting its current state in the database. This includes any
     *         database-applied changes, such as primary key assignments, default values, or timestamp updates.
     * @throws PersistenceException if the upsert operation fails due to database issues, such as connectivity
     *                              problems, constraints violations, or invalid entity data.
     */
    E upsertAndFetch(E entity);

    /**
     * Removes an entity from the database.
     *
     * <p>This method removes an existing entity from the database. The entity must exist in the database; if it does
     * not, a {@link PersistenceException} is thrown. Unlike {@link #removeById} and {@link #removeByRef}, this method
     * is strict rather than idempotent, because possessing the full entity implies the caller expects it to exist.</p>
     *
     * @param entity the entity to remove. The entity must exist in the database and should be correctly identified by
     *               its primary key.
     * @throws PersistenceException if the removal operation fails. Reasons for failure might include the entity not
     *                              being found in the database, violations of database constraints, connectivity
     *                              issues, or if the entity parameter is null.
     */
    void remove(E entity);

    /**
     * Removes an entity from the database based on its primary key.
     *
     * <p>This method ensures the entity with the given primary key is removed from the database. If the entity does
     * not exist, the operation completes successfully without error (idempotent behavior).</p>
     *
     * @param id the primary key of the entity to remove.
     * @throws PersistenceException if the removal operation fails due to violations of database constraints,
     *                              connectivity issues, or if the id parameter is null.
     */
    void removeById(ID id);

    /**
     * Removes an entity from the database by its reference.
     *
     * <p>This method ensures the entity identified by the given reference is removed from the database. If the entity
     * does not exist, the operation completes successfully without error (idempotent behavior).</p>
     *
     * @param ref the reference to the entity to remove.
     * @throws PersistenceException if the removal operation fails due to violations of database constraints,
     *                              connectivity issues, or if the ref parameter is null.
     */
    void removeByRef(Ref<E> ref);

    /**
     * Removes all entities from the database.
     *
     * <p>This method performs a bulk removal operation, removing all instances of the entities managed by this
     * repository from the database.</p>
     *
     * @throws PersistenceException if the bulk removal operation fails. Failure can occur for several reasons,
     *                              including but not limited to database access issues, transaction failures, or
     *                              underlying database constraints that prevent the removal of certain records.
     */
    void removeAll();

    // Singular findBy methods.

    /**
     * Retrieves an entity based on its primary key.
     *
     * <p>This method performs a lookup in the database, returning the corresponding entity if it exists.</p>
     *
     * @param id the primary key of the entity to retrieve.
     * @return the entity associated with the provided primary key. The returned entity encapsulates all relevant data
     * as mapped by the entity model.
     * @throws PersistenceException if the retrieval operation fails due to underlying database issues, such as
     *                              connectivity problems or query execution errors.
     */
    Optional<E> findById(ID id);

    /**
     * Retrieves an entity based on its primary key, expressed by a ref.
     *
     * <p>This method performs a lookup in the database, returning the corresponding entity if it exists.</p>
     *
     * @param ref the ref to match.
     * @return the entity associated with the provided primary key. The returned entity encapsulates all relevant data
     * as mapped by the entity model.
     * @throws PersistenceException if the retrieval operation fails due to underlying database issues, such as
     *                              connectivity problems or query execution errors.
     */
    Optional<E> findByRef(Ref<E> ref);

    /**
     * Retrieves an entity based on its primary key.
     *
     * <p>This method performs a lookup in the database, returning the corresponding entity if it exists.</p>
     *
     * @param id the primary key of the entity to retrieve.
     * @return the entity associated with the provided primary key. The returned entity encapsulates all relevant data
     * as mapped by the entity model.
     * @throws NoResultException if no entity is found matching the given primary key, indicating that there's no
     *                           corresponding data in the database.
     * @throws PersistenceException if the retrieval operation fails due to underlying database issues, such as
     *                              connectivity problems or query execution errors.
     */
    E getById(ID id);

    /**
     * Retrieves an entity based on its primary key, expressed by a ref.
     *
     * <p>This method performs a lookup in the database, returning the corresponding entity if it exists.</p>
     *
     * @param ref the ref to match.
     * @return the entity associated with the provided primary key. The returned entity encapsulates all relevant data
     * as mapped by the entity model.
     * @throws NoResultException if no entity is found matching the given primary key, indicating that there's no
     *                           corresponding data in the database.
     * @throws PersistenceException if the retrieval operation fails due to underlying database issues, such as
     *                              connectivity problems or query execution errors.
     */
    E getByRef(Ref<E> ref);

    // Singular findBy / getBy methods for unique keys.

    /**
     * Retrieves an entity by the value of a unique key field.
     *
     * @param key the metamodel key identifying a unique column.
     * @param value the value to match.
     * @return the entity matching the given key value, or empty if none exists.
     * @param <V> the type of the key field.
     * @throws PersistenceException if the retrieval operation fails due to underlying database issues.
     * @since 1.9
     */
    <V> Optional<E> findBy(Metamodel.Key<E, V> key, V value);

    /**
     * Retrieves an entity by the value of a unique key field.
     *
     * @param key the metamodel key identifying a unique column.
     * @param value the value to match.
     * @return the entity matching the given key value.
     * @param <V> the type of the key field.
     * @throws NoResultException if no entity is found matching the given key value.
     * @throws PersistenceException if the retrieval operation fails due to underlying database issues.
     * @since 1.9
     */
    <V> E getBy(Metamodel.Key<E, V> key, V value);

    // Field-based finder methods.

    /**
     * Retrieves an entity based on a single field and its value.
     *
     * @param field metamodel reference of the entity field.
     * @param value the value to match against.
     * @return the entity matching the given field value, or empty if none exists.
     * @param <V> the type of the field.
     * @throws PersistenceException if the retrieval operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V> Optional<E> findBy(Metamodel<E, V> field, V value) {
        return select().where(field, EQUALS, value).getOptionalResult();
    }

    /**
     * Retrieves an entity based on a single field and its referenced value.
     *
     * @param field metamodel reference of the entity field.
     * @param value the referenced value to match against.
     * @return the entity matching the given ref value, or empty if none exists.
     * @param <V> the type of the referenced entity.
     * @throws PersistenceException if the retrieval operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V extends Data> Optional<E> findBy(Metamodel<E, V> field, Ref<V> value) {
        return select().whereRef(field, EQUALS, value).getOptionalResult();
    }

    /**
     * Retrieves entities matching a single field and a single value.
     *
     * @param field metamodel reference of the entity field.
     * @param value the value to match against.
     * @return a list of matching entities, or an empty list if none found.
     * @param <V> the type of the field.
     * @throws PersistenceException if the retrieval operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V> List<E> findAllBy(Metamodel<E, V> field, V value) {
        return select().where(field, EQUALS, value).getResultList();
    }

    /**
     * Retrieves entities matching a single field and a single referenced value.
     *
     * @param field metamodel reference of the entity field.
     * @param value the referenced value to match against.
     * @return a list of matching entities, or an empty list if none found.
     * @param <V> the type of the referenced entity.
     * @throws PersistenceException if the retrieval operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V extends Data> List<E> findAllBy(Metamodel<E, V> field, Ref<V> value) {
        return select().whereRef(field, EQUALS, value).getResultList();
    }

    /**
     * Retrieves entities matching a single field against multiple values.
     *
     * @param field metamodel reference of the entity field.
     * @param values the values to match against.
     * @return a list of matching entities, or an empty list if none found.
     * @param <V> the type of the field.
     * @throws PersistenceException if the retrieval operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V> List<E> findAllBy(Metamodel<E, V> field, Iterable<? extends V> values) {
        return select().where(field, IN, values).getResultList();
    }

    /**
     * Retrieves entities matching a single field against multiple referenced values.
     *
     * @param field metamodel reference of the entity field.
     * @param values the referenced values to match against.
     * @return a list of matching entities, or an empty list if none found.
     * @param <V> the type of the referenced entity.
     * @throws PersistenceException if the retrieval operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V extends Data> List<E> findAllByRef(Metamodel<E, V> field, Iterable<? extends Ref<V>> values) {
        return select().whereRef(field, IN, values).getResultList();
    }

    /**
     * Retrieves exactly one entity based on a single field and its value.
     *
     * @param field metamodel reference of the entity field.
     * @param value the value to match against.
     * @return the matching entity.
     * @param <V> the type of the field.
     * @throws NoResultException if there is no result.
     * @throws NonUniqueResultException if more than one result.
     * @throws PersistenceException if the retrieval operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V> E getBy(Metamodel<E, V> field, V value) {
        return select().where(field, EQUALS, value).getSingleResult();
    }

    /**
     * Retrieves exactly one entity based on a single field and its referenced value.
     *
     * @param field metamodel reference of the entity field.
     * @param value the referenced value to match against.
     * @return the matching entity.
     * @param <V> the type of the referenced entity.
     * @throws NoResultException if there is no result.
     * @throws NonUniqueResultException if more than one result.
     * @throws PersistenceException if the retrieval operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V extends Data> E getBy(Metamodel<E, V> field, Ref<V> value) {
        return select().whereRef(field, EQUALS, value).getSingleResult();
    }

    /**
     * Retrieves a ref to an entity based on a single field and its value.
     *
     * @param field metamodel reference of the entity field.
     * @param value the value to match against.
     * @return a ref to the matching entity, or empty if none exists.
     * @param <V> the type of the field.
     * @throws PersistenceException if the retrieval operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V> Optional<Ref<E>> findRefBy(Metamodel<E, V> field, V value) {
        return selectRef().where(field, EQUALS, value).getOptionalResult();
    }

    /**
     * Retrieves a ref to an entity based on a single field and its referenced value.
     *
     * @param field metamodel reference of the entity field.
     * @param value the referenced value to match against.
     * @return a ref to the matching entity, or empty if none exists.
     * @param <V> the type of the referenced entity.
     * @throws PersistenceException if the retrieval operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V extends Data> Optional<Ref<E>> findRefBy(Metamodel<E, V> field, Ref<V> value) {
        return selectRef().whereRef(field, EQUALS, value).getOptionalResult();
    }

    /**
     * Retrieves refs to entities matching a single field and a single value.
     *
     * @param field metamodel reference of the entity field.
     * @param value the value to match against.
     * @return a list of refs to matching entities, or an empty list if none found.
     * @param <V> the type of the field.
     * @throws PersistenceException if the retrieval operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V> List<Ref<E>> findAllRefBy(Metamodel<E, V> field, V value) {
        return selectRef().where(field, EQUALS, value).getResultList();
    }

    /**
     * Retrieves refs to entities matching a single field and a single referenced value.
     *
     * @param field metamodel reference of the entity field.
     * @param value the referenced value to match against.
     * @return a list of refs to matching entities, or an empty list if none found.
     * @param <V> the type of the referenced entity.
     * @throws PersistenceException if the retrieval operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V extends Data> List<Ref<E>> findAllRefBy(Metamodel<E, V> field, Ref<V> value) {
        return selectRef().whereRef(field, EQUALS, value).getResultList();
    }

    /**
     * Retrieves refs to entities matching a single field against multiple values.
     *
     * @param field metamodel reference of the entity field.
     * @param values the values to match against.
     * @return a list of refs to matching entities, or an empty list if none found.
     * @param <V> the type of the field.
     * @throws PersistenceException if the retrieval operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V> List<Ref<E>> findAllRefBy(Metamodel<E, V> field, Iterable<? extends V> values) {
        return selectRef().where(field, IN, values).getResultList();
    }

    /**
     * Retrieves refs to entities matching a single field against multiple referenced values.
     *
     * @param field metamodel reference of the entity field.
     * @param values the referenced values to match against.
     * @return a list of refs to matching entities, or an empty list if none found.
     * @param <V> the type of the referenced entity.
     * @throws PersistenceException if the retrieval operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V extends Data> List<Ref<E>> findAllRefByRef(Metamodel<E, V> field, Iterable<? extends Ref<V>> values) {
        return selectRef().whereRef(field, IN, values).getResultList();
    }

    /**
     * Retrieves a ref to exactly one entity based on a single field and its value.
     *
     * @param field metamodel reference of the entity field.
     * @param value the value to match against.
     * @return a ref to the matching entity.
     * @param <V> the type of the field.
     * @throws NoResultException if there is no result.
     * @throws NonUniqueResultException if more than one result.
     * @throws PersistenceException if the retrieval operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V> Ref<E> getRefBy(Metamodel<E, V> field, V value) {
        return selectRef().where(field, EQUALS, value).getSingleResult();
    }

    /**
     * Retrieves a ref to exactly one entity based on a single field and its referenced value.
     *
     * @param field metamodel reference of the entity field.
     * @param value the referenced value to match against.
     * @return a ref to the matching entity.
     * @param <V> the type of the referenced entity.
     * @throws NoResultException if there is no result.
     * @throws NonUniqueResultException if more than one result.
     * @throws PersistenceException if the retrieval operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V extends Data> Ref<E> getRefBy(Metamodel<E, V> field, Ref<V> value) {
        return selectRef().whereRef(field, EQUALS, value).getSingleResult();
    }

    /**
     * Counts entities matching the specified field and value.
     *
     * @param field metamodel reference of the entity field.
     * @param value the value to match against.
     * @return the count of matching entities.
     * @param <V> the type of the field.
     * @throws PersistenceException if the count operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V> long countBy(Metamodel<E, V> field, V value) {
        return selectCount().where(field, EQUALS, value).getSingleResult();
    }

    /**
     * Counts entities matching the specified field and referenced value.
     *
     * @param field metamodel reference of the entity field.
     * @param value the referenced value to match against.
     * @return the count of matching entities.
     * @param <V> the type of the referenced entity.
     * @throws PersistenceException if the count operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V extends Data> long countBy(Metamodel<E, V> field, Ref<V> value) {
        return selectCount().whereRef(field, EQUALS, value).getSingleResult();
    }

    /**
     * Checks if any entity matching the specified field and value exists.
     *
     * @param field metamodel reference of the entity field.
     * @param value the value to match against.
     * @return true if any matching entities exist, false otherwise.
     * @param <V> the type of the field.
     * @throws PersistenceException if the operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V> boolean existsBy(Metamodel<E, V> field, V value) {
        return select().where(field, EQUALS, value).exists();
    }

    /**
     * Checks if any entity matching the specified field and referenced value exists.
     *
     * @param field metamodel reference of the entity field.
     * @param value the referenced value to match against.
     * @return true if any matching entities exist, false otherwise.
     * @param <V> the type of the referenced entity.
     * @throws PersistenceException if the operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V extends Data> boolean existsBy(Metamodel<E, V> field, Ref<V> value) {
        return select().whereRef(field, EQUALS, value).exists();
    }

    /**
     * Removes entities matching the specified field and value.
     *
     * @param field metamodel reference of the entity field.
     * @param value the value to match against.
     * @return the number of entities removed.
     * @param <V> the type of the field.
     * @throws PersistenceException if the removal operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V> int removeAllBy(Metamodel<E, V> field, V value) {
        return delete().where(field, EQUALS, value).executeUpdate();
    }

    /**
     * Removes entities matching the specified field and referenced value.
     *
     * @param field metamodel reference of the entity field.
     * @param value the referenced value to match against.
     * @return the number of entities removed.
     * @param <V> the type of the referenced entity.
     * @throws PersistenceException if the removal operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V extends Data> int removeAllBy(Metamodel<E, V> field, Ref<V> value) {
        return delete().whereRef(field, EQUALS, value).executeUpdate();
    }

    /**
     * Removes entities matching the specified field against multiple values.
     *
     * @param field metamodel reference of the entity field.
     * @param values the values to match against.
     * @return the number of entities removed.
     * @param <V> the type of the field.
     * @throws PersistenceException if the removal operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V> int removeAllBy(Metamodel<E, V> field, Iterable<? extends V> values) {
        return delete().where(field, IN, values).executeUpdate();
    }

    /**
     * Removes entities matching the specified field against multiple referenced values.
     *
     * @param field metamodel reference of the entity field.
     * @param values the referenced values to match against.
     * @return the number of entities removed.
     * @param <V> the type of the referenced entity.
     * @throws PersistenceException if the removal operation fails due to underlying database issues.
     * @since 1.12
     */
    default <V extends Data> int removeAllByRef(Metamodel<E, V> field, Iterable<? extends Ref<V>> values) {
        return delete().whereRef(field, IN, values).executeUpdate();
    }

    // Page methods.

    /**
     * Returns a page of entities using offset-based pagination.
     *
     * <p>This method executes a query with OFFSET and LIMIT to fetch the content for the requested page and, when
     * the total cannot be derived from the fetched page, a {@code SELECT COUNT(*)} to determine the total number of
     * entities.</p>
     *
     * <p>Page numbers are zero-based: pass {@code 0} for the first page.</p>
     *
     * @param pageNumber the zero-based page index.
     * @param pageSize the maximum number of entities per page.
     * @return a page containing the results and pagination metadata.
     * @since 1.10
     */
    Page<E> page(int pageNumber, int pageSize);

    /**
     * Returns a page of entities using offset-based pagination.
     *
     * <p>This method executes a query with OFFSET and LIMIT to fetch the content for the requested page and, when
     * the total cannot be derived from the fetched page, a {@code SELECT COUNT(*)} to determine the total number of
     * entities.</p>
     *
     * <p>Use {@link Pageable#ofSize(int)} for the first page, then navigate with
     * {@link Page#next()} or {@link Page#previous()}.</p>
     *
     * @param pageable the pagination request specifying page number and page size.
     * @return a page containing the results and pagination metadata.
     * @since 1.10
     */
    Page<E> page(Pageable pageable);

    /**
     * Returns a page of entity refs using offset-based pagination.
     *
     * <p>Page numbers are zero-based: pass {@code 0} for the first page.</p>
     *
     * @param pageNumber the zero-based page index.
     * @param pageSize the maximum number of refs per page.
     * @return a page containing the ref results and pagination metadata.
     * @since 1.10
     */
    Page<Ref<E>> pageRef(int pageNumber, int pageSize);

    /**
     * Returns a page of entity refs using offset-based pagination.
     *
     * <p>This method executes a query with OFFSET and LIMIT to fetch the refs for the requested page and, when
     * the total cannot be derived from the fetched page, a {@code SELECT COUNT(*)} to determine the total number of
     * entities.</p>
     *
     * @param pageable the pagination request specifying page number and page size.
     * @return a page containing the ref results and pagination metadata.
     * @since 1.10
     */
    Page<Ref<E>> pageRef(Pageable pageable);

    /**
     * Returns a slice of entities using offset-based pagination without a count.
     *
     * <p>This method executes a query with OFFSET and LIMIT for the requested page and one row beyond it, which
     * decides {@link Slice#hasNext()}; no count query runs.</p>
     *
     * <p>Page numbers are zero-based: pass {@code 0} for the first slice.</p>
     *
     * @param pageNumber the zero-based page index.
     * @param pageSize the maximum number of entities per slice.
     * @return a slice containing the results.
     * @since 1.14
     */
    Slice<E> slice(int pageNumber, int pageSize);

    /**
     * Returns a slice of entities using offset-based pagination without a count.
     *
     * <p>This method executes a query with OFFSET and LIMIT for the requested page and one row beyond it, which
     * decides {@link Slice#hasNext()}; no count query runs.</p>
     *
     * <p>Use {@link Pageable#ofSize(int)} for the first slice, then navigate with {@link Pageable#next()} or
     * {@link Pageable#previous()}.</p>
     *
     * @param pageable the request specifying page number, page size and sort orders.
     * @return a slice containing the results.
     * @since 1.14
     */
    Slice<E> slice(Pageable pageable);

    /**
     * Returns a slice of entity refs using offset-based pagination without a count.
     *
     * <p>Page numbers are zero-based: pass {@code 0} for the first slice.</p>
     *
     * @param pageNumber the zero-based page index.
     * @param pageSize the maximum number of refs per slice.
     * @return a slice containing the ref results.
     * @since 1.14
     */
    Slice<Ref<E>> sliceRef(int pageNumber, int pageSize);

    /**
     * Returns a slice of entity refs using offset-based pagination without a count.
     *
     * <p>This method executes a query with OFFSET and LIMIT for the requested page and one row beyond it, which
     * decides {@link Slice#hasNext()}; no count query runs.</p>
     *
     * @param pageable the request specifying page number, page size and sort orders.
     * @return a slice containing the ref results.
     * @since 1.14
     */
    Slice<Ref<E>> sliceRef(Pageable pageable);

    /**
     * Executes a scroll request from a {@link Scrollable} token, typically obtained from
     * {@link Window#next()} or {@link Window#previous()}.
     *
     * @param scrollable the scroll request containing cursor state, key, sort, size, and direction.
     * @return a window containing the results and navigation tokens.
     * @since 1.11
     */
    default Window<E> scroll(Scrollable<E> scrollable) {
        return select().scroll(scrollable);
    }

    /**
     * Scrolls through entities as refs using the given scroll request. The window carries navigation tokens like
     * one of full entities, since the cursor values are read from the row.
     *
     * @param scrollable the scroll request: ordering, size and position.
     * @return a window containing the refs and navigation tokens.
     * @since 1.14
     */
    default Window<Ref<E>> scrollRef(Scrollable<E> scrollable) {
        return selectRef().scroll(scrollable);
    }

    /**
     * Iterates the entities in windows of {@code size} rows ordered by the primary key, each window one closed
     * statement.
     *
     * <p>This is a convenience method that delegates to {@code select().windows(size)}. Between windows the
     * connection is free, so the loop over a window may query, fetch references and write; a stream from
     * {@code getResultStream()} holds the connection consume-only instead. See
     * {@link st.orm.template.QueryBuilder#windows(int)} for the key rules.</p>
     *
     * @param size the maximum number of rows per window (must be positive).
     * @return a stream of windows; each window's {@link Window#next()} resumes the iteration after that window.
     * @throws PersistenceException if the entity has no single-column primary key.
     * @since 1.14
     */
    default Stream<Window<E>> windows(int size) {
        return select().windows(size);
    }

    /**
     * Iterates the entities in windows described by the given scroll request, each window one closed statement.
     *
     * <p>This is a convenience method that delegates to {@code select().windows(scrollable)}. The request chooses
     * the key, the sort field, the direction and the starting position, so a {@link Window#next()} token from an
     * earlier window resumes the iteration after it.</p>
     *
     * @param scrollable the scroll request describing key, sort, size, direction and starting position.
     * @return a stream of windows; each window's {@link Window#next()} resumes the iteration after that window.
     * @throws PersistenceException if the query fails due to underlying database issues.
     * @since 1.14
     */
    default Stream<Window<E>> windows(Scrollable<E> scrollable) {
        return select().windows(scrollable);
    }

    // List based methods.

    /**
     * Returns a list of all entities of the type supported by this repository. Each element in the list represents
     * an entity in the database, encapsulating all relevant data as mapped by the entity model.
     *
     * <p><strong>Note:</strong> Loading all entities into memory at once can be very memory-intensive if your
     * table is large.</p>
     *
     * @return a stream of all entities of the type supported by this repository.
     * @throws PersistenceException if the selection operation fails due to underlying database issues, such as
     *                              connectivity.
     */
    List<E> findAll();

    /**
     * Returns a list of refs to all entities of the type supported by this repository. Each element in the list
     * represents a lightweight reference to an entity in the database, containing only the primary key.
     *
     * <p>This method is useful when you need to retrieve all entity identifiers without loading the full entity data.
     * The complete entity can be fetched on demand by calling {@link Ref#fetch()} on any of the returned refs.</p>
     *
     * <p><strong>Note:</strong> While this method is more memory-efficient than {@link #findAll()} since it only
     * loads primary keys, loading all refs into memory at once can still be memory-intensive for very large tables.</p>
     *
     * @return a list of refs to all entities of the type supported by this repository.
     * @throws PersistenceException if the selection operation fails due to underlying database issues, such as
     *                              connectivity.
     * @since 1.3
     */
    List<Ref<E>> findAllRef();

    /**
     * Retrieves a list of entities based on their primary keys.
     *
     * <p>This method retrieves entities matching the provided IDs in batches, consolidating them into a single list.
     * The batch-based retrieval minimizes database overhead, allowing efficient handling of larger collections of IDs.
     *
     * <p><strong>Note:</strong> The order of entities in the returned list is not guaranteed to match the order of IDs
     * in the input collection, as the database may not preserve insertion order during retrieval.</p>
     *
     * @param ids the primary keys of the entities to retrieve, represented as an iterable collection.
     * @return a list of entities corresponding to the provided primary keys. Entities are returned without any
     *         guarantee of order alignment with the input list. If an ID does not correspond to any entity in the
     *         database, no corresponding entity will be included in the returned list.
     * @throws PersistenceException if the selection operation fails due to database issues, such as connectivity
     *         problems or invalid input parameters.
     */
    List<E> findAllById(Iterable<ID> ids);

    /**
     * Retrieves a list of entities based on their primary keys.
     *
     * <p>This method retrieves entities matching the provided IDs in batches, consolidating them into a single list.
     * The batch-based retrieval minimizes database overhead, allowing efficient handling of larger collections of IDs.
     * </p>
     *
     * <p><strong>Note:</strong> The order of entities in the returned list is not guaranteed to match the order of IDs
     * in the input collection, as the database may not preserve insertion order during retrieval.</p>
     *
     * @param refs the primary keys of the entities to retrieve, represented as an iterable collection.
     * @return a list of entities corresponding to the provided primary keys. Entities are returned without any
     *         guarantee of order alignment with the input list. If an ID does not correspond to any entity in the
     *         database, no corresponding entity will be included in the returned list.
     * @throws PersistenceException if the selection operation fails due to database issues, such as connectivity
     *         problems or invalid input parameters.
     */
    List<E> findAllByRef(Iterable<Ref<E>> refs);

    /**
     * Inserts a collection of entities into the database in batches.
     *
     * <p>This method processes the provided entities in batches, optimizing insertion for larger collections by
     * reducing database overhead. Batch processing helps ensure that even large numbers of entities can be
     * inserted efficiently and minimizes potential memory and performance issues.</p>
     *
     * @param entities an iterable collection of entities to be inserted. Each entity in the collection must
     *                 be non-null and contain valid data for insertion.
     * @throws PersistenceException if the insertion operation fails due to database issues, such as connectivity
     *                              problems, constraints violations, or invalid entity data.
     */
    void insert(Iterable<E> entities);

    /**
     * Inserts a collection of entities into the database in batches.
     *
     * <p>This method processes the provided entities in batches, optimizing insertion for larger collections by
     * reducing database overhead. Batch processing helps ensure that even large numbers of entities can be
     * inserted efficiently and minimizes potential memory and performance issues.</p>
     *
     * @param entities an iterable collection of entities to be inserted. Each entity in the collection must
     *                 be non-null and contain valid data for insertion.
     * @param ignoreAutoGenerate true to ignore the auto-generate flag on the primary key and explicitly insert the
     *                           provided primary key value. Use this flag only when intentionally providing the primary
     *                           key value (e.g., migrations, data exports).
     * @throws PersistenceException if the insertion operation fails due to database issues, such as connectivity
     *                              problems, constraints violations, or invalid entity data.
     */
    void insert(Iterable<E> entities, boolean ignoreAutoGenerate);

    /**
     * Inserts a collection of entities into the database in batches.
     *
     * <p>This method processes the provided entities in batches, optimizing insertion for larger collections by
     * reducing database overhead. Batch processing helps ensure that even large numbers of entities can be
     * inserted efficiently and minimizes potential memory and performance issues.</p>
     *
     * <p>Upon successful insertion, it returns the primary keys assigned to the entities when the primary keys are
     * generated by the database (e.g., auto-incremented). Otherwise, if the primary keys are not generated by the
     * database, the method returns an empty list.</p>
     *
     * @param entities an iterable collection of entities to be inserted. Each entity in the collection must
     *                 be non-null and contain valid data for insertion.
     * @return the primary keys assigned to the entities when the primary keys are generated by the database,
     * @throws PersistenceException if the insertion operation fails due to database issues, such as connectivity
     *                              problems, constraints violations, or invalid entity data.
     */
    List<ID> insertAndFetchIds(Iterable<E> entities);

    /**
     * Inserts a collection of entities into the database in batches.
     *
     * <p>This method processes the provided entities in batches, optimizing insertion for larger collections by
     * reducing database overhead. Batch processing helps ensure that even large numbers of entities can be
     * inserted efficiently and minimizes potential memory and performance issues.</p>
     *
     * <p>Upon successful insertion, it returns the entities that were inserted. The returned entities reflect the
     * state of the entities as they exist in the database after the insertion operation. This ensures that the
     * returned entities include any changes that might have been applied during the insertion process, such as
     * primary key, default values or triggers.</p>
     *
     * @param entities an iterable collection of entities to be inserted. Each entity in the collection must
     *                 be non-null and contain valid data for insertion.
     * @return the entities that were inserted into the database.
     * @throws PersistenceException if the insertion operation fails due to database issues, such as connectivity
     *                              problems, constraints violations, or invalid entity data.
     */
    List<E> insertAndFetch(Iterable<E> entities);

    /**
     * Updates a collection of entities in the database in batches.
     *
     * <p>This method processes the provided entities in batches to optimize updating of larger collections,
     * reducing database overhead and improving performance. Batch processing allows efficient handling of
     * bulk updates, minimizing memory and processing costs.</p>
     *
     * @param entities an iterable collection of entities to be updated. Each entity in the collection must
     *                 be non-null and contain valid, up-to-date data for modification in the database.
     * @throws PersistenceException if the update operation fails due to database issues, such as connectivity
     *                              problems, constraints violations, or invalid entity data.
     */
    void update(Iterable<E> entities);

    /**
     * Updates a collection of entities in the database in batches and returns a list of the updated entities.
     *
     * <p>This method processes the provided entities in batches, optimizing performance for larger collections by
     * reducing database overhead. Upon successful update, it returns the entities as they exist in the database
     * after the update operation. This ensures that the returned entities reflect any modifications applied during
     * the update process, such as updated timestamps, versioning, or other automatic changes made by the database.</p>
     *
     * @param entities an iterable collection of entities to be updated. Each entity in the collection must be non-null
     *                 and contain valid data for modification in the database.
     * @return a list of entities reflecting their state in the database after the update. The order of entities in
     *         the returned list is not guaranteed to match the order of the input collection.
     * @throws PersistenceException if the update operation fails due to database issues, such as connectivity problems,
     *                              constraints violations, or invalid entity data.
     */
    List<E> updateAndFetch(Iterable<E> entities);

    /**
     * Inserts or updates a collection of entities in the database in batches.
     *
     * <p>This method processes the provided entities in batches, optimizing performance for larger collections by
     * reducing database overhead. For each entity, the method performs an "upsert" operation, meaning it will insert
     * the entity if it does not already exist in the database, or update it if it does. This approach ensures that
     * the entities are either created or brought up-to-date, depending on their existence in the database.</p>
     *
     * @param entities an iterable collection of entities to be inserted or updated. Each entity in the collection must
     *                 be non-null and contain valid data for insertion or update in the database.
     * @throws PersistenceException if the upsert operation fails due to database issues, such as connectivity problems,
     *                              constraints violations, or invalid entity data.
     */
    void upsert(Iterable<E> entities);

    /**
     * Inserts or updates a collection of entities in the database in batches and returns a list of their IDs.
     *
     * <p>This method processes the provided entities in batches to optimize performance for larger collections,
     * reducing database overhead. For each entity, the method performs an "upsert" operation, inserting the entity
     * if it does not already exist in the database, or updating it if it does. Upon successful completion,
     * the method returns a list of the IDs of the upserted entities, reflecting their identifiers as stored
     * in the database.</p>
     *
     * @param entities an iterable collection of entities to be inserted or updated. Each entity in the collection
     *                 must be non-null and contain valid data for insertion or update in the database.
     * @return a list of IDs corresponding to the upserted entities. The order of IDs in the returned list
     *         is not guaranteed to match the order of the input collection.
     * @throws PersistenceException if the upsert operation fails due to database issues, such as connectivity problems,
     *                              constraints violations, or invalid entity data.
     */
    List<ID> upsertAndFetchIds(Iterable<E> entities);

    /**
     * Inserts or updates a collection of entities in the database in batches and returns a list of the upserted
     * entities.
     *
     * <p>This method processes the provided entities in batches, optimizing performance for larger collections
     * by reducing database overhead. For each entity, it performs an "upsert" operation, inserting the entity if it
     * does not already exist in the database, or updating it if it does. Upon successful completion, it returns
     * the entities as they exist in the database after the operation. This ensures that the returned entities reflect
     * any changes applied during the upsert process, such as generated primary keys, updated timestamps, or default
     * values set by the database.</p>
     *
     * @param entities an iterable collection of entities to be inserted or updated. Each entity in the collection
     *                 must be non-null and contain valid data for insertion or update in the database.
     * @return a list of upserted entities reflecting their current state in the database. The order of entities
     *         in the returned list is not guaranteed to match the order of the input collection.
     * @throws PersistenceException if the upsert operation fails due to database issues, such as connectivity problems,
     *                              constraints violations, or invalid entity data.
     */
    List<E> upsertAndFetch(Iterable<E> entities);

    /**
     * Removes a collection of entities from the database in batches.
     *
     * <p>Like {@link #remove(Entity)}, this method is strict: every entity must exist in the database, because
     * possessing the entity implies the caller expects it to exist. An entity whose removal affects a row count other
     * than one fails the batch with an {@link UnexpectedRowCountException}. To remove entities that may already be
     * gone, use {@link #removeById(Iterable)} or {@link #removeByRef(Iterable)}, which are idempotent.</p>
     *
     * @param entities the entities to remove. Each entity must exist in the database.
     * @throws UnexpectedRowCountException if the removal of an entity affects a row count other than one, such as
     *                                     for an entity that does not exist.
     * @throws PersistenceException if the removal fails due to database issues, such as connectivity problems or
     *                              constraint violations.
     */
    void remove(Iterable<E> entities);

    /**
     * Removes the entities identified by the refs from the database in batches.
     *
     * <p>Like {@link #removeByRef(Ref)}, this method is idempotent: a ref without a row is not an error, so it suits
     * removals that may race with a concurrent delete or may run more than once. Each batch is removed with a single
     * statement per table.</p>
     *
     * @param refs the refs of the entities to remove.
     * @throws PersistenceException if the removal fails due to database issues, such as connectivity problems or
     *                              constraint violations.
     */
    void removeByRef(Iterable<Ref<E>> refs);

    /**
     * Removes the entities identified by the ids from the database in batches.
     *
     * <p>Like {@link #removeById(Object)}, this method is idempotent: an id without a row is not an error, so it suits
     * removals that may race with a concurrent delete or may run more than once. Each batch is removed with a single
     * statement per table.</p>
     *
     * @param ids the ids of the entities to remove.
     * @throws PersistenceException if the removal fails due to database issues, such as connectivity problems or
     *                              constraint violations.
     * @since 1.16
     */
    void removeById(Iterable<ID> ids);

    // Stream based methods.
    //

    /**
     * Counts the number of entities identified by the provided stream of IDs using the default batch size.
     *
     * <p>This method calculates the total number of entities that match the provided primary keys. The counting
     * is performed in batches, which helps optimize performance and manage database load when dealing with
     * large sets of IDs.</p>
     *
     * @param ids a stream of IDs for which to count matching entities.
     * @return the total count of entities matching the provided IDs.
     * @throws PersistenceException if there is an error during the counting operation, such as connectivity issues.
     */
    long countById(Stream<ID> ids);

    /**
     * Counts the number of entities identified by the provided stream of IDs, with the counting process divided into
     * batches of the specified size.
     *
     * <p>This method performs the counting operation in batches, specified by the {@code batchSize} parameter. This
     * batching approach is particularly useful for efficiently handling large volumes of IDs, reducing the overhead on
     * the database and improving performance.</p>
     *
     * @param ids a stream of IDs for which to count matching entities.
     * @param chunkSize the size of the batches to use for the counting operation. A larger batch size can improve
     *                  performance but may also increase the load on the database.
     * @return the total count of entities matching the provided IDs.
     * @throws PersistenceException if there is an error during the counting operation, such as connectivity issues.
     */
    long countById(Stream<ID> ids, int chunkSize);

    /**
     * Counts the number of entities identified by the provided stream of refs using the default batch size.
     *
     * <p>This method calculates the total number of entities that match the provided primary keys. The counting
     * is performed in batches, which helps optimize performance and manage database load when dealing with
     * large sets of IDs.</p>
     *
     * @param refs a stream of IDs for which to count matching entities.
     * @return the total count of entities matching the provided IDs.
     * @throws PersistenceException if there is an error during the counting operation, such as connectivity issues.
     */
    long countByRef(Stream<Ref<E>> refs);

    /**
     * Counts the number of entities identified by the provided stream of refs, with the counting process divided into
     * batches of the specified size.
     *
     * <p>This method performs the counting operation in batches, specified by the {@code batchSize} parameter. This
     * batching approach is particularly useful for efficiently handling large volumes of IDs, reducing the overhead on
     * the database and improving performance.</p>
     *
     * @param refs a stream of IDs for which to count matching entities.
     * @param chunkSize the size of the batches to use for the counting operation. A larger batch size can improve
     *                  performance but may also increase the load on the database.
     * @return the total count of entities matching the provided IDs.
     * @throws PersistenceException if there is an error during the counting operation, such as connectivity issues.
     */
    long countByRef(Stream<Ref<E>> refs, int chunkSize);

    /**
     * Inserts entities in a batch mode to optimize performance and reduce database load.
     *
     * <p>For large volumes of entities, this method processes the inserts in multiple batches to ensure efficient
     * handling and minimize the impact on database resources. This structured approach facilitates the management of
     * large-scale insert operations.</p>
     *
     * @param entities the entities to insert. Must not be null.
     * @throws PersistenceException if the insert fails due to database constraints, connectivity issues, or if the
     *                              entities parameter is null.
     */
    void insert(Stream<E> entities);

    /**
     * Inserts entities in a batch mode to optimize performance and reduce database load.
     *
     * <p>For large volumes of entities, this method processes the inserts in multiple batches to ensure efficient
     * handling and minimize the impact on database resources. This structured approach facilitates the management of
     * large-scale insert operations.</p>
     *
     * @param entities the entities to insert. Must not be null.
     * @param ignoreAutoGenerate true to ignore the auto-generate flag on the primary key and explicitly insert the
     *                           provided primary key value. Use this flag only when intentionally providing the primary
     *                           key value (e.g., migrations, data exports).
     * @throws PersistenceException if the insert fails due to database constraints, connectivity issues, or if the
     *                              entities parameter is null.
     */
    void insert(Stream<E> entities, boolean ignoreAutoGenerate);

    /**
     * Inserts a stream of entities into the database, with the insertion process divided into batches of the specified
     * size.
     *
     * <p>This method inserts entities provided in a stream and uses the specified batch size for the insertion
     * operation.  Batching the inserts can greatly enhance performance by minimizing the number of database
     * interactions, especially useful when dealing with large volumes of data.</p>
     *
     * @param entities a stream of entities to insert. Each entity must not be null and must conform to the model
     *                 constraints.
     * @param batchSize the size of the batches to use for the insertion operation. A larger batch size can improve
     *                  performance but may also increase the load on the database.
     * @throws PersistenceException if there is an error during the insertion operation, such as a violation of database
     *                              constraints, connectivity issues, or if any entity in the stream is null.
     */
    void insert(Stream<E> entities, int batchSize);

    /**
     * Inserts a stream of entities into the database, with the insertion process divided into batches of the specified
     * size.
     *
     * <p>This method inserts entities provided in a stream and uses the specified batch size for the insertion
     * operation.  Batching the inserts can greatly enhance performance by minimizing the number of database
     * interactions, especially useful when dealing with large volumes of data.</p>
     *
     * @param entities a stream of entities to insert. Each entity must not be null and must conform to the model
     *                 constraints.
     * @param batchSize the size of the batches to use for the insertion operation. A larger batch size can improve
     *                  performance but may also increase the load on the database.
     * @param ignoreAutoGenerate true to ignore the auto-generate flag on the primary key and explicitly insert the
     *                           provided primary key value. Use this flag only when intentionally providing the primary
     *                           key value (e.g., migrations, data exports).
     * @throws PersistenceException if there is an error during the insertion operation, such as a violation of database
     *                              constraints, connectivity issues, or if any entity in the stream is null.
     */
    void insert(Stream<E> entities, int batchSize, boolean ignoreAutoGenerate);

    /**
     * Inserts a stream of entities into the database in batches of the default size and returns the primary keys of
     * the inserted entities.
     *
     * <p>The stream is consumed batch by batch: each batch is inserted as it is read from the stream. The keys come
     * back in the order of the entities.</p>
     *
     * @param entities the entities to insert. Each entity must not be null and must conform to the model constraints.
     * @return the primary keys of the inserted entities, in the order of the entities.
     * @throws PersistenceException if the insert fails due to database issues, such as connectivity problems,
     *                              constraint violations, or invalid entity data.
     * @since 1.17
     */
    List<ID> insertAndFetchIds(Stream<E> entities);

    /**
     * Inserts a stream of entities into the database in batches of the given size and returns the primary keys of
     * the inserted entities.
     *
     * <p>The stream is consumed batch by batch: each batch is inserted as it is read from the stream. The keys come
     * back in the order of the entities.</p>
     *
     * @param entities the entities to insert. Each entity must not be null and must conform to the model constraints.
     * @param batchSize the number of entities to insert per batch.
     * @return the primary keys of the inserted entities, in the order of the entities.
     * @throws PersistenceException if the insert fails due to database issues, such as connectivity problems,
     *                              constraint violations, or invalid entity data.
     * @since 1.16
     */
    List<ID> insertAndFetchIds(Stream<E> entities, int batchSize);

    /**
     * Inserts a stream of entities into the database in batches of the default size and returns the inserted entities
     * as they exist in the database.
     *
     * <p>The stream is consumed batch by batch: each batch is inserted as it is read from the stream. The entities are
     * fetched once the last batch is inserted, so the returned entities include the state the database applied
     * during the insert, such as primary keys, default values or triggers.</p>
     *
     * @param entities the entities to insert. Each entity must not be null and must conform to the model constraints.
     * @return the inserted entities as they exist in the database.
     * @throws PersistenceException if the insert fails due to database issues, such as connectivity problems,
     *                              constraint violations, or invalid entity data.
     * @since 1.17
     */
    List<E> insertAndFetch(Stream<E> entities);

    /**
     * Inserts a stream of entities into the database in batches of the given size and returns the inserted entities
     * as they exist in the database.
     *
     * <p>The stream is consumed batch by batch: each batch is inserted as it is read from the stream. The entities are
     * fetched once the last batch is inserted, so the returned entities include the state the database applied
     * during the insert, such as primary keys, default values or triggers.</p>
     *
     * @param entities the entities to insert. Each entity must not be null and must conform to the model constraints.
     * @param batchSize the number of entities to insert per batch.
     * @return the inserted entities as they exist in the database.
     * @throws PersistenceException if the insert fails due to database issues, such as connectivity problems,
     *                              constraint violations, or invalid entity data.
     * @since 1.16
     */
    List<E> insertAndFetch(Stream<E> entities, int batchSize);

    /**
     * Updates a stream of entities in the database using the default batch size.
     *
     * <p>This method updates entities provided in a stream, optimizing the update process by batching them
     * with a default size. This helps to reduce the number of database operations and can significantly improve
     * performance when updating large numbers of entities.</p>
     *
     * @param entities a stream of entities to update. Each entity must not be null, must already exist in the database,
     *                 and must conform to the model constraints.
     * @throws PersistenceException if there is an error during the update operation, such as a violation of database
     *                              constraints, connectivity issues, or if any entity in the stream is null.
     */
    void update(Stream<E> entities);

    /**
     * Updates a stream of entities in the database, with the update process divided into batches of the specified size.
     *
     * <p>This method updates entities provided in a stream and uses the specified batch size for the update operation.
     * Batching the updates can greatly enhance performance by minimizing the number of database interactions,
     * especially useful when dealing with large volumes of data.</p>
     *
     * @param entities a stream of entities to update. Each entity must not be null, must already exist in the database,
     *                 and must conform to the model constraints.
     * @param batchSize the size of the batches to use for the update operation. A larger batch size can improve
     *                  performance but may also increase the load on the database.
     * @throws PersistenceException if there is an error during the update operation, such as a violation of database
     *                              constraints, connectivity issues, or if any entity in the stream is null.
     */
    void update(Stream<E> entities, int batchSize);

    /**
     * Updates a stream of entities in the database in batches of the default size and returns the updated entities as
     * they exist in the database.
     *
     * <p>The stream is consumed batch by batch: each batch is updated as it is read from the stream. The entities are
     * fetched once the last batch is updated, so the returned entities reflect the state the database applied during
     * the update, such as versions or timestamps. The order of the returned entities is not guaranteed to match the
     * order of the stream.</p>
     *
     * @param entities the entities to update. Each entity must not be null, must already exist in the database, and
     *                 must conform to the model constraints.
     * @return the updated entities as they exist in the database.
     * @throws PersistenceException if the update fails due to database issues, such as connectivity problems,
     *                              constraint violations, or invalid entity data.
     * @since 1.17
     */
    List<E> updateAndFetch(Stream<E> entities);

    /**
     * Updates a stream of entities in the database in batches of the given size and returns the updated entities as
     * they exist in the database.
     *
     * <p>The stream is consumed batch by batch: each batch is updated as it is read from the stream. The entities are
     * fetched once the last batch is updated, so the returned entities reflect the state the database applied during
     * the update, such as versions or timestamps. The order of the returned entities is not guaranteed to match the
     * order of the stream.</p>
     *
     * @param entities the entities to update. Each entity must not be null, must already exist in the database, and
     *                 must conform to the model constraints.
     * @param batchSize the number of entities to update per batch.
     * @return the updated entities as they exist in the database.
     * @throws PersistenceException if the update fails due to database issues, such as connectivity problems,
     *                              constraint violations, or invalid entity data.
     * @since 1.16
     */
    List<E> updateAndFetch(Stream<E> entities, int batchSize);

    /**
     * Inserts or updates a stream of entities in the database in batches.
     *
     * <p>This method processes the provided stream of entities in batches, performing an "upsert" operation on each.
     * For each entity, it will be inserted into the database if it does not already exist; if it does exist, it will
     * be updated to reflect the current state of the entity. Batch processing optimizes the performance of the
     * upsert operation for larger data sets by reducing database overhead.</p>
     *
     * @param entities a stream of entities to be inserted or updated. Each entity in the stream must be non-null
     *                 and contain valid data for insertion or update in the database.
     * @throws PersistenceException if the upsert operation fails due to database issues, such as connectivity
     *                              problems, constraints violations, or invalid entity data.
     */
    void upsert(Stream<E> entities);

    /**
     * Inserts or updates a stream of entities in the database in configurable batch sizes.
     *
     * <p>This method processes the provided stream of entities in batches, performing an "upsert" operation on each.
     * For each entity, it will be inserted if it does not already exist in the database, or updated if it does.
     * The batch size can be configured to control the number of entities processed in each database operation,
     * allowing for optimized performance and memory management based on system requirements.</p>
     *
     * @param entities a stream of entities to be inserted or updated. Each entity in the stream must be non-null
     *                 and contain valid data for insertion or update in the database.
     * @param batchSize the number of entities to process in each batch. A larger batch size may improve performance
     *                  but increase memory usage, while a smaller batch size may reduce memory usage but increase
     *                  the number of database operations.
     * @throws PersistenceException if the upsert operation fails due to database issues, such as connectivity
     *                              problems, constraints violations, or invalid entity data.
     */
    void upsert(Stream<E> entities, int batchSize);

    /**
     * Inserts or updates a stream of entities in the database in batches of the default size and returns the primary
     * keys of the upserted entities.
     *
     * <p>The stream is consumed batch by batch: each batch is upserted as it is read from the stream. The order of the
     * returned keys is not guaranteed to match the order of the stream.</p>
     *
     * @param entities the entities to insert or update. Each entity must not be null and must contain valid data for
     *                 insertion or update.
     * @return the primary keys of the upserted entities.
     * @throws PersistenceException if the upsert fails due to database issues, such as connectivity problems,
     *                              constraint violations, or invalid entity data.
     * @since 1.17
     */
    List<ID> upsertAndFetchIds(Stream<E> entities);

    /**
     * Inserts or updates a stream of entities in the database in batches of the given size and returns the primary
     * keys of the upserted entities.
     *
     * <p>The stream is consumed batch by batch: each batch is upserted as it is read from the stream. The order of the
     * returned keys is not guaranteed to match the order of the stream.</p>
     *
     * @param entities the entities to insert or update. Each entity must not be null and must contain valid data for
     *                 insertion or update.
     * @param batchSize the number of entities to upsert per batch.
     * @return the primary keys of the upserted entities.
     * @throws PersistenceException if the upsert fails due to database issues, such as connectivity problems,
     *                              constraint violations, or invalid entity data.
     * @since 1.16
     */
    List<ID> upsertAndFetchIds(Stream<E> entities, int batchSize);

    /**
     * Inserts or updates a stream of entities in the database in batches of the default size and returns the upserted
     * entities as they exist in the database.
     *
     * <p>The stream is consumed batch by batch: each batch is upserted as it is read from the stream. The entities are
     * fetched once the last batch is upserted, so the returned entities reflect the state the database applied during
     * the upsert, such as generated primary keys, versions or default values. The order of the returned entities is
     * not guaranteed to match the order of the stream.</p>
     *
     * @param entities the entities to insert or update. Each entity must not be null and must contain valid data for
     *                 insertion or update.
     * @return the upserted entities as they exist in the database.
     * @throws PersistenceException if the upsert fails due to database issues, such as connectivity problems,
     *                              constraint violations, or invalid entity data.
     * @since 1.17
     */
    List<E> upsertAndFetch(Stream<E> entities);

    /**
     * Inserts or updates a stream of entities in the database in batches of the given size and returns the upserted
     * entities as they exist in the database.
     *
     * <p>The stream is consumed batch by batch: each batch is upserted as it is read from the stream. The entities are
     * fetched once the last batch is upserted, so the returned entities reflect the state the database applied during
     * the upsert, such as generated primary keys, versions or default values. The order of the returned entities is
     * not guaranteed to match the order of the stream.</p>
     *
     * @param entities the entities to insert or update. Each entity must not be null and must contain valid data for
     *                 insertion or update.
     * @param batchSize the number of entities to upsert per batch.
     * @return the upserted entities as they exist in the database.
     * @throws PersistenceException if the upsert fails due to database issues, such as connectivity problems,
     *                              constraint violations, or invalid entity data.
     * @since 1.16
     */
    List<E> upsertAndFetch(Stream<E> entities, int batchSize);

    /**
     * Removes a stream of entities from the database in batches.
     *
     * <p>Like {@link #remove(Entity)}, this method is strict: every entity must exist in the database, because
     * possessing the entity implies the caller expects it to exist. An entity whose removal affects a row count other
     * than one fails the batch with an {@link UnexpectedRowCountException}. To remove entities that may already be
     * gone, use {@link #removeById(Stream)} or {@link #removeByRef(Stream)}, which are idempotent.</p>
     *
     * @param entities the entities to remove. Each entity must exist in the database.
     * @throws UnexpectedRowCountException if the removal of an entity affects a row count other than one, such as
     *                                     for an entity that does not exist.
     * @throws PersistenceException if the removal fails due to database issues, such as connectivity problems or
     *                              constraint violations.
     */
    void remove(Stream<E> entities);

    /**
     * Removes a stream of entities from the database in batches of the given size.
     *
     * <p>Like {@link #remove(Entity)}, this method is strict: every entity must exist in the database, because
     * possessing the entity implies the caller expects it to exist. An entity whose removal affects a row count other
     * than one fails the batch with an {@link UnexpectedRowCountException}. To remove entities that may already be
     * gone, use {@link #removeById(Stream, int)} or {@link #removeByRef(Stream, int)}, which are idempotent.</p>
     *
     * @param entities the entities to remove. Each entity must exist in the database.
     * @param batchSize the number of entities to remove per batch.
     * @throws UnexpectedRowCountException if the removal of an entity affects a row count other than one, such as
     *                                     for an entity that does not exist.
     * @throws PersistenceException if the removal fails due to database issues, such as connectivity problems or
     *                              constraint violations.
     */
    void remove(Stream<E> entities, int batchSize);

    /**
     * Removes the entities identified by a stream of refs from the database in batches.
     *
     * <p>Like {@link #removeByRef(Ref)}, this method is idempotent: a ref without a row is not an error, so it suits
     * removals that may race with a concurrent delete or may run more than once. Each batch is removed with a single
     * statement per table.</p>
     *
     * @param refs the refs of the entities to remove.
     * @throws PersistenceException if the removal fails due to database issues, such as connectivity problems or
     *                              constraint violations.
     */
    void removeByRef(Stream<Ref<E>> refs);

    /**
     * Removes the entities identified by a stream of refs from the database in batches of the given size.
     *
     * <p>Like {@link #removeByRef(Ref)}, this method is idempotent: a ref without a row is not an error, so it suits
     * removals that may race with a concurrent delete or may run more than once. Each batch is removed with a single
     * statement per table.</p>
     *
     * @param refs the refs of the entities to remove.
     * @param batchSize the number of refs to remove per batch.
     * @throws PersistenceException if the removal fails due to database issues, such as connectivity problems or
     *                              constraint violations.
     */
    void removeByRef(Stream<Ref<E>> refs, int batchSize);

    /**
     * Removes the entities identified by a stream of ids from the database in batches.
     *
     * <p>Like {@link #removeById(Object)}, this method is idempotent: an id without a row is not an error, so it suits
     * removals that may race with a concurrent delete or may run more than once. Each batch is removed with a single
     * statement per table.</p>
     *
     * @param ids the ids of the entities to remove.
     * @throws PersistenceException if the removal fails due to database issues, such as connectivity problems or
     *                              constraint violations.
     * @since 1.16
     */
    void removeById(Stream<ID> ids);

    /**
     * Removes the entities identified by a stream of ids from the database in batches of the given size.
     *
     * <p>Like {@link #removeById(Object)}, this method is idempotent: an id without a row is not an error, so it suits
     * removals that may race with a concurrent delete or may run more than once. Each batch is removed with a single
     * statement per table.</p>
     *
     * @param ids the ids of the entities to remove.
     * @param batchSize the number of ids to remove per batch.
     * @throws PersistenceException if the removal fails due to database issues, such as connectivity problems or
     *                              constraint violations.
     * @since 1.16
     */
    void removeById(Stream<ID> ids, int batchSize);

    // Predicates built as values.

    /**
     * Returns a query builder that selects the entities matching the predicate.
     *
     * @param predicate the predicate, built with {@link Predicates}.
     * @return the query builder.
     * @since 1.17
     */
    default QueryBuilder<E, E, ID> select(PredicateBuilder<E, ?, ?> predicate) {
        return select().where(predicate);
    }

    /**
     * Returns a query builder that selects refs to the entities matching the predicate.
     *
     * @param predicate the predicate, built with {@link Predicates}.
     * @return the query builder.
     * @since 1.17
     */
    default QueryBuilder<E, Ref<E>, ID> selectRef(PredicateBuilder<E, ?, ?> predicate) {
        return selectRef().where(predicate);
    }

    /**
     * Returns the entities matching the predicate.
     *
     * @param predicate the predicate, built with {@link Predicates}.
     * @return the matching entities.
     * @throws PersistenceException if the query fails.
     * @since 1.17
     */
    default List<E> findAll(PredicateBuilder<E, ?, ?> predicate) {
        return select().where(predicate).getResultList();
    }

    /**
     * Returns refs to the entities matching the predicate.
     *
     * @param predicate the predicate, built with {@link Predicates}.
     * @return refs to the matching entities.
     * @throws PersistenceException if the query fails.
     * @since 1.17
     */
    default List<Ref<E>> findAllRef(PredicateBuilder<E, ?, ?> predicate) {
        return selectRef().where(predicate).getResultList();
    }

    /**
     * Returns the entity matching the predicate, if there is one.
     *
     * @param predicate the predicate, built with {@link Predicates}.
     * @return the matching entity, or empty if none matches.
     * @throws NonUniqueResultException if more than one entity matches.
     * @throws PersistenceException if the query fails.
     * @since 1.17
     */
    default Optional<E> find(PredicateBuilder<E, ?, ?> predicate) {
        return select().where(predicate).getOptionalResult();
    }

    /**
     * Returns a ref to the entity matching the predicate, if there is one.
     *
     * @param predicate the predicate, built with {@link Predicates}.
     * @return a ref to the matching entity, or empty if none matches.
     * @throws NonUniqueResultException if more than one entity matches.
     * @throws PersistenceException if the query fails.
     * @since 1.17
     */
    default Optional<Ref<E>> findRef(PredicateBuilder<E, ?, ?> predicate) {
        return selectRef().where(predicate).getOptionalResult();
    }

    /**
     * Returns the entity matching the predicate.
     *
     * @param predicate the predicate, built with {@link Predicates}.
     * @return the matching entity.
     * @throws NoResultException if no entity matches.
     * @throws NonUniqueResultException if more than one entity matches.
     * @throws PersistenceException if the query fails.
     * @since 1.17
     */
    default E get(PredicateBuilder<E, ?, ?> predicate) {
        return select().where(predicate).getSingleResult();
    }

    /**
     * Returns a ref to the entity matching the predicate.
     *
     * @param predicate the predicate, built with {@link Predicates}.
     * @return a ref to the matching entity.
     * @throws NoResultException if no entity matches.
     * @throws NonUniqueResultException if more than one entity matches.
     * @throws PersistenceException if the query fails.
     * @since 1.17
     */
    default Ref<E> getRef(PredicateBuilder<E, ?, ?> predicate) {
        return selectRef().where(predicate).getSingleResult();
    }

    /**
     * Counts the entities matching the predicate.
     *
     * @param predicate the predicate, built with {@link Predicates}.
     * @return the number of matching entities.
     * @throws PersistenceException if the query fails.
     * @since 1.17
     */
    default long count(PredicateBuilder<E, ?, ?> predicate) {
        return selectCount().where(predicate).getSingleResult();
    }

    /**
     * Returns whether any entity matches the predicate.
     *
     * @param predicate the predicate, built with {@link Predicates}.
     * @return true if at least one entity matches.
     * @throws PersistenceException if the query fails.
     * @since 1.17
     */
    default boolean exists(PredicateBuilder<E, ?, ?> predicate) {
        return select().where(predicate).exists();
    }

    /**
     * Returns a query builder that deletes the entities matching the predicate.
     *
     * @param predicate the predicate, built with {@link Predicates}.
     * @return the query builder.
     * @since 1.17
     */
    default QueryBuilder<E, ?, ID> delete(PredicateBuilder<E, ?, ?> predicate) {
        return delete().where(predicate);
    }

    /**
     * Deletes the entities matching the predicate.
     *
     * @param predicate the predicate, built with {@link Predicates}.
     * @return the number of entities deleted.
     * @throws PersistenceException if the delete fails.
     * @since 1.17
     */
    default int removeAll(PredicateBuilder<E, ?, ?> predicate) {
        return delete().where(predicate).executeUpdate();
    }
}
