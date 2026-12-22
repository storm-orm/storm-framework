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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ;
import static st.orm.TransactionIsolation.REPEATABLE_READ;
import static st.orm.TransactionPropagation.REQUIRES_NEW;
import static st.orm.template.Transactions.transaction;

import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import st.orm.TransactionOptions;
import st.orm.core.spi.EntityCacheMetrics;
import st.orm.core.spi.TransactionContext;
import st.orm.core.template.impl.TransactionScope;
import st.orm.repository.EntityRepository;
import st.orm.spring.impl.SpringTransactionContext;
import st.orm.spring.model.Pet;
import st.orm.template.impl.BuilderImpl;

/**
 * A query keeps a row as the baseline of a later update, and a transaction that is read-only until it ends refuses
 * every update, so a query keeps no row in it: in a transaction Storm opens through Spring's transaction manager,
 * and in one Spring opened.
 */
class SpringReadOnlyEntityCacheTest {

    private static final TransactionOptions READ_ONLY = TransactionOptions.defaults().withReadOnly(true);
    private static final TransactionOptions READ_WRITE = TransactionOptions.defaults();

    private DataSourceTransactionManager transactionManager;
    private SpringTransactionTemplateProvider transactionTemplateProvider;
    private EntityRepository<Pet, Integer> pets;

    @BeforeEach
    void setUp() {
        DataSource dataSource = DataSourceBuilder.create()
                .url("jdbc:h2:mem:readonlycachetest;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false")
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

    private TransactionContext context() {
        return requireNonNull(TransactionScope.peekContext(transactionTemplateProvider));
    }

    private boolean keepsRows() {
        return context().findEntityCache(Pet.class) != null;
    }

    private TransactionTemplate springTransaction(boolean readOnly) {
        var springTransaction = new TransactionTemplate(transactionManager);
        springTransaction.setReadOnly(readOnly);
        return springTransaction;
    }

    @Test
    void aReadOnlyTransactionStormOpensKeepsNoRows() {
        transaction(READ_ONLY, tx -> {
            long interns = EntityCacheMetrics.getInstance().getInterns();
            pets.getById(1);
            assertTrue(context().isTransactionReadOnly());
            assertFalse(keepsRows());
            assertEquals(interns, EntityCacheMetrics.getInstance().getInterns());
            return null;
        });
    }

    @Test
    void aReadWriteTransactionStormOpensKeepsItsRows() {
        transaction(READ_WRITE, tx -> {
            pets.getById(1);
            assertFalse(context().isTransactionReadOnly());
            assertTrue(keepsRows());
            return null;
        });
    }

    @Test
    void aReadOnlyTransactionAtRepeatableReadKeepsItsRowsForIdentity() {
        transaction(READ_ONLY.withIsolation(REPEATABLE_READ), tx -> {
            assertSame(pets.getById(1), pets.getById(1));
            assertTrue(context().isTransactionReadOnly());
            assertTrue(keepsRows());
            return null;
        });
    }

    @Test
    void aBlockThatJoinsAReadOnlyTransactionKeepsNoRows() {
        transaction(READ_ONLY, outer -> transaction(READ_WRITE, inner -> {
            pets.getById(1);
            assertTrue(context().isTransactionReadOnly());
            assertFalse(keepsRows());
            return null;
        }));
    }

    @Test
    void aReadOnlyBlockThatJoinsAReadWriteTransactionKeepsItsRows() {
        transaction(READ_WRITE, outer -> transaction(READ_ONLY, inner -> {
            pets.getById(1);
            // The block's own writes are refused, and the transaction accepts a write after it.
            assertTrue(context().isReadOnly());
            assertFalse(context().isTransactionReadOnly());
            assertTrue(keepsRows());
            return null;
        }));
    }

    @Test
    void aTransactionOfItsOwnInsideAReadOnlyOneKeepsItsRows() {
        transaction(READ_ONLY, outer -> {
            pets.getById(1);
            transaction(READ_WRITE.withPropagation(REQUIRES_NEW), inner -> {
                pets.getById(1);
                assertFalse(context().isTransactionReadOnly());
                assertTrue(keepsRows());
                return null;
            });
            assertTrue(context().isTransactionReadOnly());
            assertFalse(keepsRows());
            return null;
        });
    }

    @Test
    void aReadOnlyTransactionSpringOpenedKeepsNoRows() {
        springTransaction(true).executeWithoutResult(status -> {
            pets.getById(1);
            assertTrue(context().isTransactionReadOnly());
            assertFalse(keepsRows());
        });
    }

    @Test
    void aReadWriteTransactionSpringOpenedKeepsItsRows() {
        springTransaction(false).executeWithoutResult(status -> {
            pets.getById(1);
            assertFalse(context().isTransactionReadOnly());
            assertTrue(keepsRows());
        });
    }

    @Test
    void aReadOnlyTransactionSpringOpenedAtRepeatableReadKeepsItsRowsForIdentity() {
        var springTransaction = springTransaction(true);
        springTransaction.setIsolationLevel(ISOLATION_REPEATABLE_READ);
        springTransaction.executeWithoutResult(status -> {
            assertSame(pets.getById(1), pets.getById(1));
            assertTrue(keepsRows());
        });
    }

    @Test
    void aBlockThatJoinsAReadOnlyTransactionSpringOpenedKeepsNoRows() {
        springTransaction(true).executeWithoutResult(status -> transaction(READ_WRITE, tx -> {
            pets.getById(1);
            assertTrue(context().isTransactionReadOnly());
            assertFalse(keepsRows());
            return null;
        }));
    }

    @Test
    void aReadOnlyBlockKeepsNoRowsAndTheTransactionSpringOpenedKeepsItsOwn() {
        springTransaction(false).executeWithoutResult(status -> {
            transaction(READ_ONLY, tx -> {
                pets.getById(1);
                // The block has entity caches of its own, which last as long as the block refuses every write.
                assertTrue(context().isTransactionReadOnly());
                assertFalse(keepsRows());
                return null;
            });
            pets.getById(1);
            assertFalse(context().isTransactionReadOnly());
            assertTrue(keepsRows());
        });
    }

    @Test
    void aContextWithoutAFrameHasTheModeOfTheTransactionSpringOpened() {
        var context = new SpringTransactionContext(() -> List.of(transactionManager));
        assertFalse(context.isTransactionReadOnly());
        springTransaction(true).executeWithoutResult(status -> assertTrue(context.isTransactionReadOnly()));
        springTransaction(false).executeWithoutResult(status -> assertFalse(context.isTransactionReadOnly()));
    }
}
