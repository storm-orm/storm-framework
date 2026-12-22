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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ;
import static org.springframework.transaction.TransactionDefinition.PROPAGATION_NOT_SUPPORTED;
import static org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRED;
import static org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW;

import java.util.List;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import st.orm.core.spi.TransactionContext;
import st.orm.core.template.impl.TransactionScope;
import st.orm.repository.EntityRepository;
import st.orm.spring.model.Pet;
import st.orm.template.impl.BuilderImpl;

/**
 * The transaction context Storm keeps for a transaction Spring opened belongs to that transaction. A transaction
 * that suspends it, as {@code REQUIRES_NEW} does, has a context of its own, with its own entity caches, and the
 * suspended transaction has its context back when it resumes.
 */
class SpringSuspendedTransactionTest {

    private DataSource dataSource;
    private DataSourceTransactionManager transactionManager;
    private SpringTransactionTemplateProvider transactionTemplateProvider;
    private EntityRepository<Pet, Integer> pets;

    @BeforeEach
    void setUp() {
        dataSource = DataSourceBuilder.create()
                .url("jdbc:h2:mem:suspendedtransactiontest;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false")
                .username("sa")
                .password("")
                .driverClassName("org.h2.Driver")
                .build();
        new ResourceDatabasePopulator(new ClassPathResource("data.sql")).execute(dataSource);
        transactionManager = new DataSourceTransactionManager(dataSource);
        transactionTemplateProvider = new SpringTransactionTemplateProvider(() -> List.of(transactionManager));
        pets = new BuilderImpl(st.orm.core.template.ORMTemplate.builder(dataSource)
                .connectionProvider(new SpringConnectionProvider())
                .transactionTemplateProvider(transactionTemplateProvider))
                .build()
                .entity(Pet.class);
    }

    private @Nullable TransactionContext context() {
        return TransactionScope.peekContext(transactionTemplateProvider);
    }

    private TransactionTemplate springTransaction(int propagation) {
        var springTransaction = new TransactionTemplate(transactionManager);
        springTransaction.setPropagationBehavior(propagation);
        springTransaction.setIsolationLevel(ISOLATION_REPEATABLE_READ);
        return springTransaction;
    }

    @Test
    void aTransactionThatSuspendsAnotherHasAContextOfItsOwn() {
        springTransaction(PROPAGATION_REQUIRED).executeWithoutResult(status -> {
            var suspended = context();
            assertNotNull(suspended);
            springTransaction(PROPAGATION_REQUIRES_NEW).executeWithoutResult(inner -> {
                assertNotNull(context());
                assertNotSame(suspended, context());
            });
            assertSame(suspended, context());
        });
        assertNull(context());
    }

    @Test
    void aBlockThatSuspendsTheTransactionRunsWithoutItsContext() {
        springTransaction(PROPAGATION_REQUIRED).executeWithoutResult(status -> {
            var suspended = context();
            var notSupported = new TransactionTemplate(transactionManager);
            notSupported.setPropagationBehavior(PROPAGATION_NOT_SUPPORTED);
            notSupported.executeWithoutResult(inner -> assertNull(context()));
            assertSame(suspended, context());
        });
    }

    @Test
    void aTransactionThatSuspendsAnotherReadsItsOwnSnapshot() {
        springTransaction(PROPAGATION_REQUIRED).executeWithoutResult(status -> {
            var pet = pets.getById(1);
            // A change committed by another transaction, which the suspended transaction's snapshot does not hold.
            springTransaction(PROPAGATION_REQUIRES_NEW).executeWithoutResult(inner ->
                    new JdbcTemplate(dataSource).update("UPDATE pet SET name = 'Renamed' WHERE id = 1"));
            springTransaction(PROPAGATION_REQUIRES_NEW).executeWithoutResult(inner -> {
                var read = pets.getById(1);
                assertNotSame(pet, read);
                assertEquals("Renamed", read.name());
                assertSame(read, pets.getById(1));
            });
            // The resumed transaction returns the instance it holds.
            assertSame(pet, pets.getById(1));
        });
    }

    @Test
    void aContextBoundWhileAnotherTransactionIsSuspendedEndsWithItsTransaction() {
        springTransaction(PROPAGATION_REQUIRED).executeWithoutResult(status -> {
            var inner = new TransactionContext[1];
            springTransaction(PROPAGATION_REQUIRES_NEW).executeWithoutResult(innerStatus -> inner[0] = context());
            assertNotNull(inner[0]);
            assertNotSame(inner[0], context());
        });
    }
}
