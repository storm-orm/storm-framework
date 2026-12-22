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

import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ;
import static org.springframework.transaction.TransactionDefinition.PROPAGATION_NOT_SUPPORTED;
import static st.orm.TransactionIsolation.READ_COMMITTED;
import static st.orm.TransactionPropagation.NESTED;
import static st.orm.TransactionPropagation.NEVER;
import static st.orm.TransactionPropagation.NOT_SUPPORTED;
import static st.orm.template.Transactions.transaction;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.InvalidTimeoutException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import st.orm.IllegalTransactionStateException;
import st.orm.TransactionOptions;
import st.orm.TransactionTimedOutException;
import st.orm.core.template.impl.TransactionScope;
import st.orm.repository.EntityRepository;
import st.orm.spring.impl.SpringTransactionContext;
import st.orm.spring.model.Pet;
import st.orm.spring.model.Visit;
import st.orm.template.impl.BuilderImpl;

/**
 * A block inside a {@code NOT_SUPPORTED} block runs outside the transaction around that block, whether or not the
 * {@code NOT_SUPPORTED} block ran a statement of its own first: a block that asks for a transaction opens one of
 * its own, and a {@code NEVER} block runs without one.
 */
class SpringBlockInsideNotSupportedTest {

    private static final TransactionOptions REQUIRED = TransactionOptions.defaults();
    private static final TransactionOptions OUTSIDE = TransactionOptions.defaults().withPropagation(NOT_SUPPORTED);

    private DataSource dataSource;
    private DataSourceTransactionManager transactionManager;
    private SpringTransactionTemplateProvider transactionTemplateProvider;
    private EntityRepository<Pet, Integer> pets;
    private EntityRepository<Visit, Integer> visits;
    private Pet pet;

    @BeforeEach
    void setUp() {
        dataSource = DataSourceBuilder.create()
                .url("jdbc:h2:mem:blockinsidenotsupportedtest;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false")
                .username("sa")
                .password("")
                .driverClassName("org.h2.Driver")
                .build();
        new ResourceDatabasePopulator(new ClassPathResource("data.sql")).execute(dataSource);
        transactionManager = new DataSourceTransactionManager(dataSource);
        transactionTemplateProvider = new SpringTransactionTemplateProvider(() -> List.of(transactionManager));
        var orm = new BuilderImpl(st.orm.core.template.ORMTemplate.builder(dataSource)
                .connectionProvider(new SpringConnectionProvider())
                .transactionTemplateProvider(transactionTemplateProvider))
                .build();
        pets = orm.entity(Pet.class);
        visits = orm.entity(Visit.class);
        pet = pets.getById(1);
    }

    private void insertVisit(String description) {
        visits.insert(new Visit(null, LocalDate.now(), description, pet, Instant.now()));
    }

    private SpringTransactionContext context() {
        return (SpringTransactionContext) requireNonNull(TransactionScope.peekContext(transactionTemplateProvider));
    }

    private TransactionTemplate springTransaction(boolean readOnly) {
        var springTransaction = new TransactionTemplate(transactionManager);
        springTransaction.setReadOnly(readOnly);
        return springTransaction;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aBlockInsideOpensATransactionOfItsOwn(boolean statementInTheNotSupportedBlockFirst) {
        long before = visits.count();
        transaction(REQUIRED, outer -> {
            insertVisit("outer, discarded");
            transaction(OUTSIDE, outside -> {
                if (statementInTheNotSupportedBlockFirst) {
                    pets.getById(1);
                }
                return transaction(REQUIRED, inner -> {
                    insertVisit("inner, committed");
                    assertFalse(context().joinedExistingTransaction());
                    return null;
                });
            });
            // The outer transaction is back, and still holds its own write.
            assertEquals(before + 2, visits.count());
            outer.setRollbackOnly();
            return null;
        });
        assertEquals(before + 1, visits.count());
    }

    @Test
    void aNestedBlockInsideOpensATransactionOfItsOwn() {
        long before = visits.count();
        transaction(REQUIRED, outer -> {
            insertVisit("outer, discarded");
            transaction(OUTSIDE, outside -> transaction(REQUIRED.withPropagation(NESTED), inner -> {
                insertVisit("inner, committed");
                return null;
            }));
            outer.setRollbackOnly();
            return null;
        });
        assertEquals(before + 1, visits.count());
    }

    @Test
    void aNeverBlockInsideRunsOutsideTheTransaction() {
        long before = visits.count();
        transaction(REQUIRED, outer -> {
            insertVisit("outer, discarded");
            transaction(OUTSIDE, outside -> transaction(REQUIRED.withPropagation(NEVER), inner -> {
                insertVisit("inner, committed by its statement");
                return null;
            }));
            outer.setRollbackOnly();
            return null;
        });
        assertEquals(before + 1, visits.count());
    }

    @Test
    void aBlockInsideThatRollsBackLeavesTheOuterTransactionToCommit() {
        long before = visits.count();
        transaction(REQUIRED, outer -> {
            insertVisit("outer, committed");
            transaction(OUTSIDE, outside -> transaction(REQUIRED, inner -> {
                insertVisit("inner, discarded");
                inner.setRollbackOnly();
                return null;
            }));
            return null;
        });
        assertEquals(before + 1, visits.count());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aBlockInsideWritesInsideAReadOnlyTransactionSpringOpened(boolean statementInTheNotSupportedBlockFirst) {
        long before = visits.count();
        springTransaction(true).executeWithoutResult(status ->
                transaction(OUTSIDE, outside -> {
                    if (statementInTheNotSupportedBlockFirst) {
                        pets.getById(1);
                    }
                    return transaction(REQUIRED, inner -> {
                        insertVisit("inner, committed");
                        assertFalse(context().isReadOnly());
                        return null;
                    });
                }));
        assertEquals(before + 1, visits.count());
    }

    @Test
    void aBlockInsideRunsAtTheLevelItStatesAndNotAtTheLevelOfTheTransactionSpringOpened() {
        var springTransaction = springTransaction(false);
        springTransaction.setIsolationLevel(ISOLATION_REPEATABLE_READ);
        springTransaction.executeWithoutResult(status ->
                transaction(OUTSIDE, outside -> transaction(REQUIRED, inner -> {
                    pets.getById(1);
                    assertFalse(context().isRepeatableRead());
                    return null;
                })));
        // The block's transaction runs at the database's default, so a block that joins it may not state a level,
        // as it may inside the transaction Spring opened.
        var thrown = assertThrows(IllegalTransactionStateException.class, () ->
                springTransaction.executeWithoutResult(status ->
                        transaction(OUTSIDE, outside -> transaction(REQUIRED, inner ->
                                transaction(REQUIRED.withIsolation(READ_COMMITTED), joined -> pets.getById(1))))));
        assertTrue(thrown.getMessage().startsWith("A REQUIRED block states READ_COMMITTED isolation but joins a "
                + "transaction running at the database's default isolation level"), thrown.getMessage());
    }

    @Test
    void theOutermostBlockRunsAtTheLevelOfTheTransactionSpringOpened() {
        var springTransaction = springTransaction(false);
        springTransaction.setIsolationLevel(ISOLATION_REPEATABLE_READ);
        springTransaction.executeWithoutResult(status -> transaction(REQUIRED, block -> {
            pets.getById(1);
            assertTrue(context().isRepeatableRead());
            return null;
        }));
    }

    @Test
    void aBlockInsideThatCannotStartLeavesTheOuterTransactionOnTheThread() {
        springTransaction(false).executeWithoutResult(status -> {
            var context = new SpringTransactionContext(() -> List.of(transactionManager));
            context.begin(new DefaultTransactionDefinition(PROPAGATION_NOT_SUPPORTED));
            // Spring refuses a timeout below its default when it starts the transaction.
            context.begin(new TransactionDefinition() {
                @Override
                public int getTimeout() {
                    return -2;
                }
            });
            assertThrows(InvalidTimeoutException.class, () -> context.useDataSource(dataSource));
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            // The frame's deadline, set from the same timeout, has passed.
            assertThrows(TransactionTimedOutException.class, () -> context.complete(true));
            context.complete(false);
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
        });
    }
}
