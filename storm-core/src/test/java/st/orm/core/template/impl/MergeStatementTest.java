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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.TransactionPropagation.REQUIRED;
import static st.orm.core.template.TemplateString.raw;

import java.sql.SQLException;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.jdbc.DataSourceBuilder;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.IntegrityViolationException;
import st.orm.PK;
import st.orm.ReadOnlyTransactionException;
import st.orm.TransactionOptions;
import st.orm.core.spi.JdbcConnectionProviderImpl;
import st.orm.core.spi.JdbcTransactionTemplateProviderImpl;
import st.orm.core.spi.TransactionRunner;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.Sql;
import st.orm.core.template.SqlInterceptor;
import st.orm.core.template.TemplateString;
import st.orm.spi.SqlOperation;

/**
 * Storm does not know what a {@code MERGE} of the caller does, so it treats each one alike, whatever its branches are
 * and whatever text its values hold. A statement is an upsert where the repository that writes it says so.
 */
class MergeStatementTest {

    private static final TransactionOptions READ_ONLY = new TransactionOptions(REQUIRED, null, null, true);

    @DbTable("merge_pet")
    public record Pet(@PK(generation = NONE) Integer id, String name) implements Entity<Integer> {
    }

    @DbTable("merge_owner")
    public record Owner(@PK(generation = NONE) Integer id) implements Entity<Integer> {
    }

    private ORMTemplate orm;

    @BeforeEach
    void prepare() throws SQLException {
        DataSource dataSource = DataSourceBuilder.create()
                .url("jdbc:h2:mem:mergeStatement;DB_CLOSE_DELAY=-1")
                .username("sa")
                .password("")
                .driverClassName("org.h2.Driver")
                .build();
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS merge_pet");
            statement.execute("CREATE TABLE merge_pet (id INTEGER PRIMARY KEY, name VARCHAR(255) NOT NULL)");
            statement.execute("INSERT INTO merge_pet (id, name) VALUES (1, 'Leo'), (2, 'Basil')");
            statement.execute("DROP TABLE IF EXISTS merge_owner");
            statement.execute("CREATE TABLE merge_owner (id INTEGER PRIMARY KEY)");
        }
        // Storm's own providers, whatever the module's test classpath registers for its other tests.
        orm = ORMTemplate.builder(dataSource)
                .connectionProvider(new JdbcConnectionProviderImpl())
                .transactionTemplateProvider(new JdbcTransactionTemplateProviderImpl())
                .build();
    }

    private Sql sqlOf(TemplateString template) {
        var sql = new AtomicReference<Sql>();
        SqlInterceptor.observe(sql::set, () -> orm.query(template).executeUpdate());
        return sql.get();
    }

    /** Runs the statement as a repository runs an upsert. */
    private int upsert(TemplateString template) {
        return SqlInterceptor.intercept(sql -> sql.upsert(true), () -> orm.query(template).executeUpdate());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "MERGE INTO merge_pet t USING (SELECT 9 AS id) s ON t.id = s.id WHEN NOT MATCHED THEN INSERT (id, name) VALUES (9, 'Rosy')",
            "MERGE INTO merge_pet t USING (SELECT 9 AS id) s ON t.id = s.id WHEN NOT MATCHED THEN INSERT (id, name) VALUES (9, 'WHEN MATCHED')",
            "MERGE INTO merge_pet t USING (SELECT 1 AS id) s ON t.id = s.id WHEN MATCHED THEN DELETE",
            "MERGE INTO merge_pet t USING (SELECT 1 AS id) s ON t.id = s.id WHEN MATCHED THEN UPDATE SET name = 'Max' WHEN NOT MATCHED THEN INSERT (id, name) VALUES (1, 'Max')",
            "MERGE INTO merge_pet (id, name) KEY (id) VALUES (1, 'Max')"
    })
    void everyMergeReachesTheDatabaseInAReadOnlyTransaction(String merge) {
        // H2 does not enforce the mode; on a database that does, the database refuses the statement.
        assertEquals(1, TransactionRunner.<Integer, RuntimeException>execute(READ_ONLY,
                transaction -> orm.query(merge).executeUpdate()));
    }

    @Test
    void anUpsertIsRefusedInAReadOnlyTransaction() {
        var refused = assertThrows(ReadOnlyTransactionException.class,
                () -> TransactionRunner.<Integer, RuntimeException>execute(READ_ONLY,
                        transaction -> upsert(raw("MERGE INTO \0 (id, name) KEY (id) VALUES (1, 'Max')", Pet.class))));
        assertTrue(refused.getMessage().startsWith("Cannot execute UPSERT in a read-only transaction"), refused.getMessage());
        assertEquals(new Pet(1, "Leo"), orm.entity(Pet.class).getById(1));
    }

    @Test
    void aMergeIsAnUpsertWhereTheRepositorySaysSo() {
        var written = sqlOf(raw("""
                MERGE INTO \0 t USING (SELECT 1 AS id) s ON t.id = s.id
                WHEN MATCHED THEN UPDATE SET name = 'Max'
                WHEN NOT MATCHED THEN INSERT (id, name) VALUES (1, 'Max')""", Pet.class));
        assertEquals(SqlOperation.UNDEFINED, written.operation());
        assertFalse(written.upsert());
        var upsert = written.upsert(true);
        assertEquals(SqlOperation.UNDEFINED, upsert.operation());
        assertTrue(upsert.upsert());
        assertEquals(written.statement(), upsert.statement());
    }

    @Test
    void aStatementOfUndefinedOperationIsOfTheFirstTableItNames() {
        assertEquals(Optional.of(Pet.class),
                sqlOf(raw("MERGE INTO \0 (id, name) KEY (id) VALUES (\0, \0)", Pet.class, 1, "Max")).dataType());
        assertEquals(Optional.empty(),
                sqlOf(raw("MERGE INTO merge_pet (id, name) KEY (id) VALUES (\0, \0)", 1, "Max")).dataType());
        // A subquery of another type follows the target.
        assertEquals(Optional.of(Pet.class), sqlOf(raw("""
                MERGE INTO \0 t USING (\0) s ON t.id = s.id
                WHEN MATCHED THEN DELETE""", Pet.class, orm.subquery(Owner.class, raw("\0.id", Owner.class)))).dataType());
        assertEquals(Optional.of(Pet.class), sqlOf(raw("TRUNCATE TABLE \0", Pet.class)).dataType());
    }

    @Test
    void aViolationOfAnUpsertNamesTheType() {
        var refused = assertThrows(IntegrityViolationException.class,
                () -> upsert(raw("MERGE INTO \0 (id, name) KEY (id) VALUES (\0, \0)", Pet.class, 1, null)));
        assertEquals(Pet.class, refused.violations().getFirst().type());
    }

    @Test
    void aQuotedTextInASubqueryKeepsItsLineBreaks() {
        var pets = orm.entity(Pet.class);
        pets.insert(new Pet(3, "a\nb"));
        var condition = raw("\0.name = 'a\nb'", Pet.class);
        assertEquals(1, pets.select().where(condition).getResultCount());
        var subquery = orm.subquery(Pet.class, raw("\0.id", Pet.class)).where(condition);
        assertEquals(1, pets.select().where(raw("\0.id IN (\0)", Pet.class, subquery)).getResultCount());
    }
}
