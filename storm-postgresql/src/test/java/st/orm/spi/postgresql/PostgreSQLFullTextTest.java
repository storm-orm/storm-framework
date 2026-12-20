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
package st.orm.spi.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.Operator.NOT_EQUALS;
import static st.orm.core.template.TemplateString.raw;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.PreparedStatementTemplate;
import st.orm.core.template.TemplateString;
import st.orm.tck.ContainerDataSource;
import st.orm.test.StormTest;

/**
 * The database's own full-text search, as the search documentation shows it for PostgreSQL: a
 * {@code to_tsvector}/{@code websearch_to_tsquery} predicate in a where clause, served by a GIN index built for the
 * same text search configuration.
 */
@StormTest(rollback = false)
public class PostgreSQLFullTextTest {

    private static PostgreSQLContainer<?> container;

    public static synchronized DataSource dataSource() {
        if (container == null) {
            container = new PostgreSQLContainer<>("postgres:17");
            container.start();
        }
        return ContainerDataSource.of(container.getJdbcUrl(), container.getUsername(), container.getPassword());
    }

    @AfterAll
    static synchronized void stopContainer() {
        if (container != null) {
            container.stop();
            container = null;
        }
    }

    // Private, so validation at startup leaves it out: only this test creates the table.
    @DbTable("ft_owner")
    private record Owner(@PK(generation = NONE) Integer id, String lastName, String bio) implements Entity<Integer> {}

    private static final Metamodel<Owner, Integer> ID = Metamodel.of(Owner.class, "id");
    private static final Metamodel<Owner, String> LAST_NAME = Metamodel.of(Owner.class, "lastName");
    private static final Metamodel<Owner, String> BIO = Metamodel.of(Owner.class, "bio");

    private DataSource dataSource;
    private ORMTemplate orm;

    @BeforeEach
    void prepare(DataSource dataSource) throws SQLException {
        this.dataSource = dataSource;
        dropTable();
        execute("CREATE TABLE ft_owner (id INT PRIMARY KEY, last_name VARCHAR(80) NOT NULL, bio TEXT NOT NULL)");
        execute("CREATE INDEX ft_owner_bio ON ft_owner USING GIN (to_tsvector('english', bio))");
        orm = PreparedStatementTemplate.ORM(dataSource);
        orm.entity(Owner.class).insert(List.of(
                new Owner(1, "Davis", "Betty enjoys running marathons and breeding terriers."),
                new Owner(2, "Franklin", "George ran a kennel for years; he runs it no more."),
                new Owner(3, "Rodriquez", "Eduardo paints landscapes. Never owned a dog that runs."),
                new Owner(4, "McTavish", "Harold studies cats, and the history of Madison.")));
    }

    @AfterEach
    void dropTable() throws SQLException {
        execute("DROP TABLE IF EXISTS ft_owner");
    }

    /** The predicate the documentation shows: the configuration named on both sides, as the index names it. */
    private static TemplateString fullText(String input) {
        return raw("to_tsvector('english', \0) @@ websearch_to_tsquery('english', \0)", BIO, input);
    }

    private List<String> lastNames(String input) {
        return orm.entity(Owner.class).select()
                .where(fullText(input))
                .orderBy(ID)
                .getResultList().stream().map(Owner::lastName).toList();
    }

    @Test
    public void aWordMatchesTheOtherFormsOfItsStem() {
        assertEquals(List.of("Davis", "Franklin", "Rodriquez"), lastNames("run"));
    }

    @Test
    public void everyWordOfTheInputMustMatch() {
        assertEquals(List.of("Rodriquez"), lastNames("dog runs"));
    }

    @Test
    public void theInputIsReadAsTypedWithoutSyntaxErrors() {
        assertEquals(List.of("Franklin"), lastNames("\"no more\" kennel"));
        assertEquals(List.of(), lastNames("run & ( | !! :* '; drop"));
    }

    @Test
    public void theMatchComposesWithOtherConditionsAndPaging() {
        var owners = orm.entity(Owner.class).select()
                .where(it -> it.where(fullText("run")).and(it.where(LAST_NAME, NOT_EQUALS, "Davis")))
                .orderBy(ID)
                .limit(1)
                .getResultList();
        assertEquals(List.of("Franklin"), owners.stream().map(Owner::lastName).toList());
    }

    @Test
    public void theIndexForTheSameConfigurationServesTheMatch() throws SQLException {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("SET enable_seqscan = off");
            String plan = plan(statement, "SELECT id FROM ft_owner "
                    + "WHERE to_tsvector('english', bio) @@ websearch_to_tsquery('english', 'kennel')");
            assertTrue(plan.contains("ft_owner_bio"), plan);
            // The default configuration is english here too, but a query that leaves it out does not match the index.
            String unnamed = plan(statement, "SELECT id FROM ft_owner "
                    + "WHERE to_tsvector(bio) @@ websearch_to_tsquery('kennel')");
            assertFalse(unnamed.contains("ft_owner_bio"), unnamed);
        }
    }

    @Test
    public void aTransactionFindsTheRowsItWroteBeforeItCommits() throws SQLException {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("INSERT INTO ft_owner VALUES (5, 'Coleman', 'Jean keeps a kennel too.')");
            try (ResultSet resultSet = statement.executeQuery("SELECT COUNT(*) FROM ft_owner "
                    + "WHERE to_tsvector('english', bio) @@ websearch_to_tsquery('english', 'kennel')")) {
                resultSet.next();
                assertEquals(2, resultSet.getInt(1));
            }
            connection.rollback();
        }
    }

    private static String plan(Statement statement, String sql) throws SQLException {
        var plan = new StringBuilder();
        try (ResultSet resultSet = statement.executeQuery("EXPLAIN " + sql)) {
            while (resultSet.next()) {
                plan.append(resultSet.getString(1)).append('\n');
            }
        }
        return plan.toString();
    }

    private void execute(String sql) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
