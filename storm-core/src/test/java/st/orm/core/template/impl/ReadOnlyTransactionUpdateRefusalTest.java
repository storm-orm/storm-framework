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
package st.orm.core.template.impl;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.Polymorphic.Strategy.JOINED;
import static st.orm.TransactionIsolation.REPEATABLE_READ;
import static st.orm.TransactionPropagation.REQUIRED;
import static st.orm.TransactionPropagation.REQUIRES_NEW;

import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.boot.jdbc.DataSourceBuilder;
import st.orm.DbTable;
import st.orm.Discriminator;
import st.orm.Entity;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.Polymorphic;
import st.orm.ReadOnlyTransactionException;
import st.orm.TransactionOptions;
import st.orm.core.repository.EntityRepository;
import st.orm.core.spi.JdbcConnectionProviderImpl;
import st.orm.core.spi.JdbcTransactionTemplateProviderImpl;
import st.orm.core.spi.TransactionRunner;
import st.orm.core.template.ORMTemplate;

/**
 * An update is refused in a read-only transaction whether or not the entity changed. The dirty check issues no
 * statement for an entity that did not change, so the repository refuses the update before that check, in every
 * form that runs it: {@code update} and {@code upsert}, of one entity and of a batch. The transactions are Storm's
 * own JDBC transactions.
 */
class ReadOnlyTransactionUpdateRefusalTest {

    private static final TransactionOptions READ_ONLY = new TransactionOptions(REQUIRED, null, null, true);
    private static final TransactionOptions READ_WRITE = new TransactionOptions(REQUIRED, null, null, false);
    private static final TransactionOptions READ_WRITE_NEW = new TransactionOptions(REQUIRES_NEW, null, null, false);
    private static final String REFUSAL = "Cannot execute UPDATE in a read-only transaction; a write needs a "
            + "transaction of its own, opened with REQUIRES_NEW, or a read-write enclosing transaction.";

    @DbTable("refusal_pet")
    public record Pet(@PK Integer id, String name) implements Entity<Integer> {
    }

    public record PetTagPk(int petId, int tagId) {
    }

    @DbTable("refusal_pet_tag")
    public record PetTag(@PK PetTagPk id) implements Entity<PetTagPk> {
    }

    @Discriminator
    @Polymorphic(JOINED)
    @DbTable("refusal_animal")
    public sealed interface Animal extends Entity<Integer> permits Cat, Dog {
    }

    @DbTable("refusal_cat")
    public record Cat(@PK Integer id, String name, boolean indoor) implements Animal {
    }

    @DbTable("refusal_dog")
    public record Dog(@PK Integer id, String name, int weight) implements Animal {
    }

    private RecordingDataSource recording;
    private ORMTemplate orm;
    private EntityRepository<Pet, Integer> pets;
    private EntityRepository<Animal, Integer> animals;

    @BeforeEach
    void prepare() throws SQLException {
        var h2 = DataSourceBuilder.create()
                .url("jdbc:h2:mem:readOnlyTransactionUpdateRefusal;DB_CLOSE_DELAY=-1")
                .username("sa")
                .password("")
                .driverClassName("org.h2.Driver")
                .build();
        try (var connection = h2.getConnection(); var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS refusal_pet");
            statement.execute("CREATE TABLE refusal_pet (id INTEGER AUTO_INCREMENT PRIMARY KEY, name VARCHAR(255))");
            statement.execute("INSERT INTO refusal_pet (name) VALUES ('Leo')");
            statement.execute("DROP TABLE IF EXISTS refusal_cat");
            statement.execute("DROP TABLE IF EXISTS refusal_dog");
            statement.execute("DROP TABLE IF EXISTS refusal_animal");
            statement.execute("CREATE TABLE refusal_animal (id INTEGER AUTO_INCREMENT PRIMARY KEY, "
                    + "dtype VARCHAR(50) NOT NULL, name VARCHAR(255))");
            statement.execute("CREATE TABLE refusal_cat (id INTEGER PRIMARY KEY, indoor BOOLEAN NOT NULL)");
            statement.execute("CREATE TABLE refusal_dog (id INTEGER PRIMARY KEY, weight INTEGER NOT NULL)");
            statement.execute("INSERT INTO refusal_animal (dtype, name) VALUES ('Cat', 'Whiskers')");
            statement.execute("INSERT INTO refusal_cat (id, indoor) VALUES (1, TRUE)");
        }
        recording = new RecordingDataSource(h2);
        orm = template();
        pets = orm.entity(Pet.class);
        animals = orm.entity(Animal.class);
    }

    private ORMTemplate template() {
        // Storm's own providers, whatever the module's test classpath registers for its other tests.
        return ORMTemplate.builder(recording)
                .connectionProvider(new JdbcConnectionProviderImpl())
                .transactionTemplateProvider(new JdbcTransactionTemplateProviderImpl())
                .build();
    }

    private static void transaction(TransactionOptions options, Runnable block) {
        TransactionRunner.<Void, RuntimeException>execute(options, transaction -> {
            block.run();
            return null;
        });
    }

    private static void assertRefused(Executable update) {
        assertEquals(REFUSAL, assertThrows(ReadOnlyTransactionException.class, update).getMessage());
    }

    private void assertEveryFormIsRefused(Pet pet) {
        assertRefused(() -> pets.update(pet));
        assertRefused(() -> pets.update(List.of(pet)));
        assertRefused(() -> pets.upsert(pet));
        assertRefused(() -> pets.upsert(List.of(pet)));
    }

    @Test
    void anUnchangedUpdateIsRefusedInAReadOnlyTransactionThatKeepsItsRows() {
        transaction(READ_ONLY.withIsolation(REPEATABLE_READ), () -> {
            var pet = pets.getById(1);
            assertEveryFormIsRefused(pet);
            assertEveryFormIsRefused(new Pet(1, "Rex"));
        });
        assertEquals(new Pet(1, "Leo"), pets.getById(1));
    }

    @Test
    void anUnchangedUpdateIsRefusedInAReadOnlyBlockThatJoinsAReadWriteTransaction() {
        transaction(READ_WRITE, () -> {
            var pet = pets.getById(1);
            transaction(READ_ONLY, () -> {
                // A statement opens the block's frame, so the repository refuses the updates that follow itself.
                pets.count();
                assertEveryFormIsRefused(pet);
            });
            // The transaction accepts the update after the block, and issues no statement for an unchanged entity.
            recording.reset();
            pets.update(pet);
            assertEquals(List.of(), recording.calls);
            pets.update(new Pet(1, "Rex"));
        });
        assertEquals(new Pet(1, "Rex"), pets.getById(1));
    }

    @Test
    void anUpdateWithoutAColumnToWriteIsAcceptedWhateverTheTransactionHasRun() {
        var petTags = orm.entity(PetTag.class);
        var petTag = new PetTag(new PetTagPk(1, 2));
        recording.reset();
        transaction(READ_ONLY, () -> petTags.update(petTag));
        assertEquals(List.of(), recording.calls);
        transaction(READ_ONLY, () -> {
            pets.count();
            petTags.update(petTag);
            petTags.update(List.of(petTag));
        });
    }

    @Test
    void anUnchangedUpdateIsRefusedInABlockThatHasRunNoStatementYet() {
        var pet = pets.getById(1);
        var cat = animals.getById(1);
        // The block's frame opens with the statement, which the template refuses.
        transaction(READ_ONLY, () -> assertRefused(() -> pets.update(pet)));
        transaction(READ_ONLY, () -> assertRefused(() -> animals.update(cat)));
        transaction(READ_ONLY, () -> {
            pets.getById(1);
            transaction(READ_WRITE, () -> assertRefused(() -> pets.update(pet)));
        });
        transaction(READ_WRITE, () -> {
            pets.getById(1);
            transaction(READ_ONLY, () -> assertRefused(() -> pets.update(pet)));
        });
        assertEquals(new Pet(1, "Leo"), pets.getById(1));
    }

    @Test
    void anUpdateRunsInATransactionOfItsOwnInsideAReadOnlyOne() {
        transaction(READ_ONLY.withIsolation(REPEATABLE_READ), () -> {
            var pet = pets.getById(1);
            // The block opens a read-write transaction with its first statement, the update, which is issued
            // whatever the dirty check would find.
            transaction(READ_WRITE_NEW, () -> {
                recording.reset();
                pets.update(pet);
                assertEquals(1, recording.calls.size());
                assertTrue(recording.calls.getFirst().contains("UPDATE refusal_pet"), recording.calls.getFirst());
                pets.update(new Pet(1, "Rex"));
            });
        });
        assertEquals(new Pet(1, "Rex"), pets.getById(1));
    }

    @Test
    void anUnchangedUpdateIsSkippedInABlockThatJoinsAReadWriteTransaction() {
        transaction(READ_WRITE, () -> {
            var pet = pets.getById(1);
            transaction(READ_WRITE, () -> {
                recording.reset();
                pets.update(pet);
                assertEquals(List.of(), recording.calls);
            });
        });
    }

    @Test
    void anUpdateThroughATemplateOfAnotherProviderIsRefusedAsBefore() {
        var other = template().entity(Pet.class);
        // The block belongs to the provider of the template that ran its first statement.
        transaction(READ_ONLY, () -> {
            pets.getById(1);
            assertThrows(PersistenceException.class, () -> other.update(new Pet(1, "Rex")));
        });
        transaction(READ_ONLY, () -> {
            pets.getById(1);
            transaction(READ_WRITE, () -> assertThrows(PersistenceException.class,
                    () -> other.update(new Pet(1, "Rex"))));
        });
        assertEquals(new Pet(1, "Leo"), pets.getById(1));
    }

    @Test
    void anUnchangedUpdateOfAJoinedTableEntityIsRefused() {
        transaction(READ_ONLY.withIsolation(REPEATABLE_READ), () -> {
            var cat = animals.getById(1);
            assertRefused(() -> animals.update(cat));
            assertRefused(() -> animals.update(List.of(cat)));
        });
        assertEquals(new Cat(1, "Whiskers", true), animals.getById(1));
    }

    @Test
    void aBatchWithoutEntitiesIsNotRefused() {
        transaction(READ_ONLY, () -> {
            assertDoesNotThrow(() -> pets.update(List.of()));
            assertDoesNotThrow(() -> pets.upsert(List.of()));
            assertDoesNotThrow(() -> animals.update(List.of()));
        });
    }

    @Test
    void anUpdateIsIssuedAsTheFirstStatementOfAReadWriteBlock() {
        transaction(READ_WRITE, () -> pets.update(new Pet(1, "Rex")));
        assertEquals(new Pet(1, "Rex"), pets.getById(1));
    }

    @Test
    void anUpdateOutsideATransactionIsIssued() {
        pets.update(new Pet(1, "Rex"));
        assertEquals(new Pet(1, "Rex"), pets.getById(1));
    }
}
