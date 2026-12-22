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
package st.orm.spring;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ;
import static st.orm.TransactionIsolation.REPEATABLE_READ;
import static st.orm.TransactionPropagation.REQUIRES_NEW;
import static st.orm.template.Transactions.transaction;

import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import st.orm.ReadOnlyTransactionException;
import st.orm.TransactionOptions;
import st.orm.repository.EntityRepository;
import st.orm.spring.model.Pet;

/**
 * An update is refused in a read-only transaction whether or not the entity changed: in a transaction Storm opens
 * through Spring's transaction manager, in one Spring opened, and in a block that joins either.
 */
class SpringReadOnlyUpdateRefusalTest {

    private static final TransactionOptions READ_ONLY = TransactionOptions.defaults().withReadOnly(true);
    private static final TransactionOptions READ_WRITE = TransactionOptions.defaults();

    private DataSource dataSource;
    private DataSourceTransactionManager transactionManager;
    private EntityRepository<Pet, Integer> pets;

    @BeforeEach
    void setUp() {
        dataSource = DataSourceBuilder.create()
                .url("jdbc:h2:mem:readonlyupdaterefusaltest;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false")
                .username("sa")
                .password("")
                .driverClassName("org.h2.Driver")
                .build();
        new ResourceDatabasePopulator(new ClassPathResource("data.sql")).execute(dataSource);
        transactionManager = new DataSourceTransactionManager(dataSource);
        pets = SpringOrmTemplate.of(dataSource, () -> List.of(transactionManager)).entity(Pet.class);
    }

    private TransactionTemplate springTransaction(boolean readOnly) {
        var springTransaction = new TransactionTemplate(transactionManager);
        springTransaction.setReadOnly(readOnly);
        springTransaction.setIsolationLevel(ISOLATION_REPEATABLE_READ);
        return springTransaction;
    }

    private static void assertRefused(Executable update) {
        assertEquals("Cannot execute UPDATE in a read-only transaction; a write needs a transaction of its own, "
                        + "opened with REQUIRES_NEW, or a read-write enclosing transaction.",
                assertThrows(ReadOnlyTransactionException.class, update).getMessage());
    }

    private String nameInTheDatabase() {
        return new JdbcTemplate(dataSource).queryForObject("SELECT name FROM pet WHERE id = 1", String.class);
    }

    @Test
    void anUnchangedUpdateIsRefusedInAReadOnlyTransactionStormOpens() {
        transaction(READ_ONLY.withIsolation(REPEATABLE_READ), tx -> {
            var pet = pets.getById(1);
            assertRefused(() -> pets.update(pet));
            assertRefused(() -> pets.update(List.of(pet)));
            return null;
        });
    }

    @Test
    void anUnchangedUpdateIsRefusedInAReadOnlyTransactionSpringOpened() {
        springTransaction(true).executeWithoutResult(status -> {
            var pet = pets.getById(1);
            assertRefused(() -> pets.update(pet));
            assertRefused(() -> pets.upsert(pet));
        });
    }

    @Test
    void anUnchangedUpdateIsSkippedInAReadWriteTransactionSpringOpened() {
        springTransaction(false).executeWithoutResult(status -> {
            var pet = pets.getById(1);
            assertDoesNotThrow(() -> pets.update(pet));
        });
    }

    @Test
    void anUnchangedUpdateIsRefusedInABlockThatJoinsAReadOnlyTransactionSpringOpened() {
        var pet = pets.getById(1);
        // The block has run no statement, so the template refuses the statement against the frame it opens.
        springTransaction(true).executeWithoutResult(status ->
                transaction(READ_WRITE, tx -> {
                    assertRefused(() -> pets.update(pet));
                    return null;
                }));
    }

    @Test
    void anUnchangedUpdateIsRefusedInAReadOnlyBlockThatJoinsAReadWriteTransactionSpringOpened() {
        springTransaction(false).executeWithoutResult(status ->
                transaction(READ_ONLY, tx -> {
                    var pet = pets.getById(1);
                    assertRefused(() -> pets.update(pet));
                    return null;
                }));
    }

    @Test
    void anUpdateRunsInATransactionOfItsOwnInsideAReadOnlyTransactionSpringOpened() {
        var pet = pets.getById(1);
        springTransaction(true).executeWithoutResult(status ->
                transaction(READ_WRITE.withPropagation(REQUIRES_NEW), tx -> {
                    pets.update(pet);
                    return null;
                }));
        assertEquals(pet.name(), nameInTheDatabase());
    }
}
