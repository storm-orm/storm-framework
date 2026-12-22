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

import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.TransactionIsolation.REPEATABLE_READ;
import static st.orm.TransactionPropagation.NOT_SUPPORTED;
import static st.orm.TransactionPropagation.REQUIRED;
import static st.orm.TransactionPropagation.REQUIRES_NEW;
import static st.orm.UpdateMode.FIELD;

import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.jdbc.DataSourceBuilder;
import st.orm.DbTable;
import st.orm.DynamicUpdate;
import st.orm.Entity;
import st.orm.PK;
import st.orm.ReadOnlyTransactionException;
import st.orm.TransactionOptions;
import st.orm.core.repository.EntityRepository;
import st.orm.core.spi.EntityCacheMetrics;
import st.orm.core.spi.JdbcConnectionProviderImpl;
import st.orm.core.spi.JdbcTransactionContext;
import st.orm.core.spi.JdbcTransactionTemplateProviderImpl;
import st.orm.core.spi.TransactionContext;
import st.orm.core.spi.TransactionRunner;
import st.orm.core.template.ORMTemplate;

/**
 * A query keeps a row as the baseline of a later update, and a transaction that is read-only until it ends refuses
 * every update, so a query keeps no row in it. The transactions are Storm's own JDBC transactions.
 */
class ReadOnlyTransactionEntityCacheTest {

    private static final TransactionOptions READ_ONLY = new TransactionOptions(REQUIRED, null, null, true);
    private static final TransactionOptions READ_WRITE = new TransactionOptions(REQUIRED, null, null, false);
    private static final TransactionOptions READ_ONLY_NEW = new TransactionOptions(REQUIRES_NEW, null, null, true);
    private static final TransactionOptions READ_WRITE_NEW = new TransactionOptions(REQUIRES_NEW, null, null, false);

    @DbTable("read_only_pet")
    public record Pet(@PK Integer id, String name, String owner) implements Entity<Integer> {
    }

    @DynamicUpdate(FIELD)
    @DbTable("read_only_pet")
    public record FieldPet(@PK Integer id, String name, String owner) implements Entity<Integer> {
    }

    private RecordingDataSource recording;
    private ORMTemplate orm;
    private EntityRepository<Pet, Integer> pets;
    private EntityRepository<FieldPet, Integer> fieldPets;

    @BeforeEach
    void prepare() throws SQLException {
        var h2 = DataSourceBuilder.create()
                .url("jdbc:h2:mem:readOnlyTransactionEntityCache;DB_CLOSE_DELAY=-1")
                .username("sa")
                .password("")
                .driverClassName("org.h2.Driver")
                .build();
        try (var connection = h2.getConnection(); var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS read_only_pet");
            statement.execute("CREATE TABLE read_only_pet (id INTEGER PRIMARY KEY, name VARCHAR(255), "
                    + "owner VARCHAR(255))");
            statement.execute("INSERT INTO read_only_pet (id, name, owner) VALUES (1, 'Leo', 'Betty')");
            statement.execute("INSERT INTO read_only_pet (id, name, owner) VALUES (2, 'Basil', 'Harold')");
        }
        recording = new RecordingDataSource(h2);
        // Storm's own providers, whatever the module's test classpath registers for its other tests.
        orm = ORMTemplate.builder(recording)
                .connectionProvider(new JdbcConnectionProviderImpl())
                .transactionTemplateProvider(new JdbcTransactionTemplateProviderImpl())
                .build();
        pets = orm.entity(Pet.class);
        fieldPets = orm.entity(FieldPet.class);
    }

    private static void transaction(TransactionOptions options, Runnable block) {
        TransactionRunner.<Void, RuntimeException>execute(options, transaction -> {
            block.run();
            return null;
        });
    }

    private TransactionContext context() {
        return requireNonNull(TransactionScope.peekContext(orm.transactionTemplateProvider()));
    }

    private boolean keepsRows(Class<? extends Entity<?>> type) {
        return context().findEntityCache(type) != null;
    }

    private static long interns() {
        return EntityCacheMetrics.getInstance().getInterns();
    }

    @Test
    void aReadOnlyTransactionKeepsNoRows() {
        transaction(READ_ONLY, () -> {
            long interns = interns();
            assertEquals(2, pets.select().getResultList().size());
            assertEquals("Leo", pets.getById(1).name());
            assertTrue(context().isTransactionReadOnly());
            assertFalse(keepsRows(Pet.class));
            assertEquals(interns, interns());
        });
    }

    @Test
    void aReadWriteTransactionKeepsItsRows() {
        transaction(READ_WRITE, () -> {
            long interns = interns();
            assertEquals(2, pets.select().getResultList().size());
            assertFalse(context().isTransactionReadOnly());
            assertTrue(keepsRows(Pet.class));
            assertEquals(interns + 2, interns());
        });
    }

    @Test
    void aReadOnlyTransactionAtRepeatableReadKeepsItsRowsForIdentity() {
        transaction(READ_ONLY.withIsolation(REPEATABLE_READ), () -> {
            assertSame(pets.getById(1), pets.getById(1));
            assertTrue(context().isTransactionReadOnly());
            assertTrue(keepsRows(Pet.class));
        });
    }

    @Test
    void aBlockThatJoinsAReadOnlyTransactionKeepsNoRows() {
        transaction(READ_ONLY, () -> transaction(READ_WRITE, () -> {
            pets.getById(1);
            assertTrue(context().isTransactionReadOnly());
            assertFalse(keepsRows(Pet.class));
        }));
    }

    @Test
    void aReadOnlyBlockThatJoinsAReadWriteTransactionKeepsItsRows() {
        transaction(READ_WRITE, () -> {
            var read = new FieldPet[1];
            transaction(READ_ONLY, () -> {
                read[0] = fieldPets.getById(1);
                // The block's own writes are refused, and the transaction accepts a write after it.
                assertTrue(context().isReadOnly());
                assertFalse(context().isTransactionReadOnly());
                assertTrue(keepsRows(FieldPet.class));
            });
            recording.reset();
            fieldPets.update(new FieldPet(1, "Rex", read[0].owner()));
            // The row read in the block is the baseline, so the update writes the changed column only.
            assertEquals(1, recording.calls.size());
            assertTrue(recording.calls.getFirst().contains("SET name = ?"), recording.calls.getFirst());
            assertFalse(recording.calls.getFirst().contains("owner"), recording.calls.getFirst());
        });
        assertEquals(new Pet(1, "Rex", "Betty"), pets.getById(1));
    }

    @Test
    void aTransactionOfItsOwnInsideAReadOnlyOneKeepsItsRows() {
        transaction(READ_ONLY, () -> {
            transaction(READ_WRITE_NEW, () -> {
                pets.getById(1);
                assertFalse(context().isTransactionReadOnly());
                assertTrue(keepsRows(Pet.class));
            });
            pets.getById(1);
            assertTrue(context().isTransactionReadOnly());
            assertFalse(keepsRows(Pet.class));
        });
    }

    @Test
    void aReadOnlyTransactionOfItsOwnInsideAReadWriteOneKeepsNoRows() {
        transaction(READ_WRITE, () -> {
            transaction(READ_ONLY_NEW, () -> {
                pets.getById(1);
                assertTrue(context().isTransactionReadOnly());
                assertFalse(keepsRows(Pet.class));
            });
            assertFalse(context().isTransactionReadOnly());
            assertFalse(keepsRows(Pet.class));
        });
    }

    @Test
    void aBlockOutsideATransactionIsNotAReadOnlyTransaction() {
        transaction(new TransactionOptions(NOT_SUPPORTED, null, null, true), () -> {
            pets.getById(1);
            assertFalse(context().isReadOnly());
            assertFalse(context().isTransactionReadOnly());
            assertTrue(keepsRows(Pet.class));
        });
    }

    @Test
    void aContextWithoutAFrameIsNotAReadOnlyTransaction() {
        assertFalse(new JdbcTransactionContext().isTransactionReadOnly());
    }

    @Test
    void anUpdateIsRefusedWhetherOrNotTheEntityChanged() {
        transaction(READ_ONLY, () -> {
            var pet = pets.getById(1);
            assertThrows(ReadOnlyTransactionException.class, () -> pets.update(pet));
            assertThrows(ReadOnlyTransactionException.class, () -> pets.update(new Pet(1, "Rex", pet.owner())));
        });
        assertEquals(new Pet(1, "Leo", "Betty"), pets.getById(1));
    }

    @Test
    void aReferenceQueriesInAReadOnlyTransaction() {
        transaction(READ_ONLY, () -> {
            var pet = pets.getById(1);
            recording.reset();
            var fetched = pets.ref(1).fetch();
            assertEquals(pet, fetched);
            assertNotSame(pet, fetched);
            assertEquals(1, recording.calls.size());
        });
    }

    @Test
    void aReferenceResolvesToTheRowAReadWriteTransactionKeeps() {
        transaction(READ_WRITE, () -> {
            var pet = pets.getById(1);
            recording.reset();
            assertSame(pet, pets.ref(1).fetch());
            assertEquals(List.of(), recording.calls);
        });
    }

    @Test
    void aCacheTheTransactionHoldsIsKeptCurrent() {
        transaction(READ_ONLY, () -> {
            pets.getById(1);
            assertNull(context().findEntityCache(Pet.class));
            // A refused update leaves the cache its dirty check asked for.
            assertThrows(ReadOnlyTransactionException.class, () -> pets.update(new Pet(1, "Rex", "Betty")));
            assertNotNull(context().findEntityCache(Pet.class));
            var pet = pets.getById(1);
            assertSame(pet, pets.ref(1).fetch());
        });
    }
}
