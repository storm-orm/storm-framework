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
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static st.orm.TransactionIsolation.REPEATABLE_READ;
import static st.orm.TransactionPropagation.REQUIRES_NEW;
import static st.orm.template.Transactions.transaction;

import java.sql.SQLException;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import st.orm.TransactionOptions;
import st.orm.repository.EntityRepository;
import st.orm.spring.model.Pet;

/**
 * A {@code REQUIRES_NEW} block reads the database in its own transaction from its first lookup, whether or not it
 * ran a statement before it, with transactions Storm opens through Spring's transaction manager.
 */
class SpringUnopenedBlockEntityCacheTest {

    private static final TransactionOptions REPEATABLE = TransactionOptions.defaults().withIsolation(REPEATABLE_READ);

    private DataSource dataSource;
    private EntityRepository<Pet, Integer> pets;

    @BeforeEach
    void setUp() {
        dataSource = DataSourceBuilder.create()
                .url("jdbc:h2:mem:unopenedblocktest;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false")
                .username("sa")
                .password("")
                .driverClassName("org.h2.Driver")
                .build();
        new ResourceDatabasePopulator(new ClassPathResource("data.sql")).execute(dataSource);
        var transactionManager = new DataSourceTransactionManager(dataSource);
        pets = SpringOrmTemplate.of(dataSource, () -> List.of(transactionManager)).entity(Pet.class);
    }

    /** Renames the pet on a connection of its own, as another transaction that commits. */
    private void rename() {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("UPDATE pet SET name = 'Renamed' WHERE id = 1");
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aNewTransactionReadsItsOwnSnapshot(boolean statementInTheBlockFirst) {
        transaction(REPEATABLE, outer -> {
            var pet = pets.getById(1);
            rename();
            transaction(REPEATABLE.withPropagation(REQUIRES_NEW), inner -> {
                if (statementInTheBlockFirst) {
                    pets.count();
                }
                var read = pets.getById(1);
                assertNotSame(pet, read);
                assertEquals("Renamed", read.name());
                return null;
            });
            // The outer transaction still returns the instance it holds.
            assertSame(pet, pets.getById(1));
            return null;
        });
    }
}
