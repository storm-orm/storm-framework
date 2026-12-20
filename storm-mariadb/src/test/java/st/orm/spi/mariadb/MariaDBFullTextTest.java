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
package st.orm.spi.mariadb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
import org.testcontainers.containers.MariaDBContainer;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.PreparedStatementTemplate;
import st.orm.core.template.TemplateString;
import st.orm.tck.ContainerDataSource;
import st.orm.test.StormTest;

/**
 * The database's own full-text search, as the search documentation shows it for MariaDB: a {@code MATCH ... AGAINST}
 * predicate in natural language mode in a where clause, served by a {@code FULLTEXT} index on the same columns.
 */
@StormTest(rollback = false)
public class MariaDBFullTextTest {

    private static MariaDBContainer<?> container;

    public static synchronized DataSource dataSource() {
        if (container == null) {
            container = new MariaDBContainer<>("mariadb:11.8");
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
        execute("CREATE TABLE ft_owner (id INT PRIMARY KEY, last_name VARCHAR(80) NOT NULL, bio TEXT NOT NULL, "
                + "FULLTEXT INDEX ft_owner_bio (bio))");
        orm = PreparedStatementTemplate.ORM(dataSource);
        orm.entity(Owner.class).insert(List.of(
                new Owner(1, "Davis", "Betty enjoys running marathons and breeding terriers."),
                new Owner(2, "Franklin", "George ran a kennel for years; he runs it no more."),
                new Owner(3, "Rodriquez", "Eduardo paints landscapes. Never owned a dog that runs."),
                new Owner(4, "McTavish", "Harold studies cats, and the history of Madison."),
                new Owner(5, "Short", "An ox by the sea.")));
    }

    @AfterEach
    void dropTable() throws SQLException {
        execute("DROP TABLE IF EXISTS ft_owner");
    }

    /** The predicate the documentation shows: natural language mode, which reads the input as plain words. */
    private static TemplateString fullText(String input) {
        return raw("MATCH(\0) AGAINST(\0 IN NATURAL LANGUAGE MODE)", BIO, input);
    }

    private List<String> lastNames(String input) {
        return orm.entity(Owner.class).select()
                .where(fullText(input))
                .orderBy(ID)
                .getResultList().stream().map(Owner::lastName).toList();
    }

    @Test
    public void aWordMatchesAsWrittenWithoutStemming() {
        assertEquals(List.of("Franklin", "Rodriquez"), lastNames("runs"));
        assertEquals(List.of(), lastNames("run"));
    }

    @Test
    public void anyWordOfTheInputMatches() {
        assertEquals(List.of("Davis", "Franklin"), lastNames("kennel marathons"));
    }

    @Test
    public void wordsBelowTheMinimumLengthAndStopWordsMatchNothing() {
        assertEquals(List.of(), lastNames("ox"));
        assertEquals(List.of(), lastNames("the"));
    }

    @Test
    public void theInputIsReadAsTypedWithoutSyntaxErrors() {
        assertEquals(List.of("Franklin", "Rodriquez"), lastNames("+runs (( -dog \"no"));
    }

    @Test
    public void theMatchComposesWithOtherConditionsAndPaging() {
        var owners = orm.entity(Owner.class).select()
                .where(it -> it.where(fullText("runs")).and(it.where(LAST_NAME, NOT_EQUALS, "Franklin")))
                .orderBy(ID)
                .limit(1)
                .getResultList();
        assertEquals(List.of("Rodriquez"), owners.stream().map(Owner::lastName).toList());
    }

    @Test
    public void theStatementFailsWithoutTheIndex() throws SQLException {
        execute("ALTER TABLE ft_owner DROP INDEX ft_owner_bio");
        assertThrows(PersistenceException.class, () -> lastNames("kennel"));
    }

    @Test
    public void aTransactionDoesNotFindTheRowsItWroteBeforeItCommits() throws SQLException {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("INSERT INTO ft_owner VALUES (6, 'Coleman', 'Jean keeps a kennel too.')");
            try (ResultSet resultSet = statement.executeQuery(
                    "SELECT COUNT(*) FROM ft_owner WHERE MATCH(bio) AGAINST('kennel' IN NATURAL LANGUAGE MODE)")) {
                resultSet.next();
                assertEquals(1, resultSet.getInt(1));
            }
            connection.commit();
            try (ResultSet resultSet = statement.executeQuery(
                    "SELECT COUNT(*) FROM ft_owner WHERE MATCH(bio) AGAINST('kennel' IN NATURAL LANGUAGE MODE)")) {
                resultSet.next();
                assertEquals(2, resultSet.getInt(1));
            }
        }
    }

    private void execute(String sql) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
