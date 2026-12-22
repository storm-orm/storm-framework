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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.TransactionIsolation.REPEATABLE_READ;
import static st.orm.TransactionPropagation.NOT_SUPPORTED;
import static st.orm.TransactionPropagation.REQUIRED;
import static st.orm.TransactionPropagation.REQUIRES_NEW;
import static st.orm.UpdateMode.FIELD;

import java.sql.SQLException;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.jdbc.DataSourceBuilder;
import st.orm.DbTable;
import st.orm.DynamicUpdate;
import st.orm.Entity;
import st.orm.PK;
import st.orm.TransactionOptions;
import st.orm.core.repository.EntityRepository;
import st.orm.core.spi.JdbcConnectionProviderImpl;
import st.orm.core.spi.JdbcTransactionTemplateProviderImpl;
import st.orm.core.spi.TransactionRunner;
import st.orm.core.template.ORMTemplate;

/**
 * A transaction block opens its frame with its first statement. Until then a block that runs outside the
 * transaction around it, with {@code REQUIRES_NEW} or {@code NOT_SUPPORTED}, has no entity cache: a lookup reads
 * the database in the block's own transaction, whether or not the block ran a statement before it. A block that
 * joins is served from the cache of the transaction it joins. The transactions are Storm's own JDBC transactions.
 */
class UnopenedBlockEntityCacheTest {

    private static final TransactionOptions REPEATABLE = new TransactionOptions(REQUIRED, REPEATABLE_READ, null, false);
    private static final TransactionOptions NEW_REPEATABLE =
            new TransactionOptions(REQUIRES_NEW, REPEATABLE_READ, null, false);
    private static final TransactionOptions JOINED = new TransactionOptions(REQUIRED, null, null, false);
    private static final TransactionOptions OUTSIDE = new TransactionOptions(NOT_SUPPORTED, null, null, false);

    @DynamicUpdate(FIELD)
    @DbTable("unopened_pet")
    public record Pet(@PK Integer id, String name, String owner) implements Entity<Integer> {
    }

    private DataSource h2;
    private RecordingDataSource recording;
    private EntityRepository<Pet, Integer> pets;

    @BeforeEach
    void prepare() throws SQLException {
        h2 = DataSourceBuilder.create()
                .url("jdbc:h2:mem:unopenedBlockEntityCache;DB_CLOSE_DELAY=-1")
                .username("sa")
                .password("")
                .driverClassName("org.h2.Driver")
                .build();
        execute("DROP TABLE IF EXISTS unopened_pet");
        execute("CREATE TABLE unopened_pet (id INTEGER PRIMARY KEY, name VARCHAR(255), owner VARCHAR(255))");
        execute("INSERT INTO unopened_pet (id, name, owner) VALUES (1, 'Leo', 'Betty')");
        recording = new RecordingDataSource(h2);
        // Storm's own providers, whatever the module's test classpath registers for its other tests.
        pets = ORMTemplate.builder(recording)
                .connectionProvider(new JdbcConnectionProviderImpl())
                .transactionTemplateProvider(new JdbcTransactionTemplateProviderImpl())
                .build()
                .entity(Pet.class);
    }

    /** Runs a statement on a connection of its own, as another transaction that commits. */
    private void execute(String sql) {
        try (var connection = h2.getConnection(); var statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private void rename() {
        execute("UPDATE unopened_pet SET name = 'Renamed' WHERE id = 1");
    }

    private static void transaction(TransactionOptions options, Runnable block) {
        TransactionRunner.<Void, RuntimeException>execute(options, transaction -> {
            block.run();
            return null;
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aNewTransactionReadsItsOwnSnapshot(boolean statementInTheBlockFirst) {
        transaction(REPEATABLE, () -> {
            var pet = pets.getById(1);
            rename();
            transaction(NEW_REPEATABLE, () -> {
                if (statementInTheBlockFirst) {
                    pets.count();
                }
                var read = pets.getById(1);
                assertNotSame(pet, read);
                assertEquals("Renamed", read.name());
            });
            // The outer transaction still returns the instance it holds.
            assertSame(pet, pets.getById(1));
        });
    }

    @Test
    void aReferenceIsFetchedInTheNewTransaction() {
        transaction(REPEATABLE, () -> {
            var pet = pets.getById(1);
            rename();
            transaction(NEW_REPEATABLE, () -> {
                var fetched = pets.ref(1).fetch();
                assertNotSame(pet, fetched);
                assertEquals("Renamed", fetched.name());
            });
        });
    }

    @Test
    void aBlockOutsideTheTransactionReadsTheDatabase() {
        transaction(REPEATABLE, () -> {
            var pet = pets.getById(1);
            rename();
            transaction(OUTSIDE, () -> assertEquals("Renamed", pets.getById(1).name()));
            assertSame(pet, pets.getById(1));
        });
    }

    @Test
    void aBlockInsideANewTransactionReadsThatTransaction() {
        transaction(REPEATABLE, () -> {
            pets.getById(1);
            rename();
            // Neither block has run a statement: the inner one joins the new transaction, not the outer one.
            transaction(NEW_REPEATABLE, () -> transaction(JOINED, () ->
                    assertEquals("Renamed", pets.getById(1).name())));
        });
    }

    @Test
    void aBlockThatJoinsIsServedFromTheCacheItShares() {
        transaction(REPEATABLE, () -> {
            var pet = pets.getById(1);
            transaction(JOINED, () -> {
                recording.reset();
                assertSame(pet, pets.getById(1));
                assertEquals(List.of(), recording.calls);
            });
        });
    }

    @Test
    void theFirstUpdateOfANewTransactionWritesTheFullRow() {
        transaction(JOINED, () -> {
            var pet = pets.getById(1);
            transaction(new TransactionOptions(REQUIRES_NEW, null, null, false), () -> {
                recording.reset();
                // The row the outer transaction read is no baseline in the new one.
                pets.update(new Pet(1, "Rex", pet.owner()));
                assertEquals(1, recording.calls.size());
                assertTrue(recording.calls.getFirst().contains("owner"), recording.calls.getFirst());
            });
        });
        assertEquals(new Pet(1, "Rex", "Betty"), pets.getById(1));
    }
}
