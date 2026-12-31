package st.orm.core.template.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.SQLSyntaxErrorException;
import java.sql.SQLTimeoutException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import st.orm.PersistenceException;

/**
 * Tests what {@link QueryDescriber} makes of the answers of a database, and of a database that does not answer.
 */
class QueryDescriberTest {

    private static final String QUERY = "SELECT id, name FROM city";

    /** An answer in place of the one the connection gives. */
    private interface Answer {
        Object get(Object[] arguments) throws SQLException;
    }

    private Connection database;

    /** The answers by the name of the method, and the statements that reached the connection. */
    private final Map<String, Answer> answers = new HashMap<>();
    private final List<String> statements = new ArrayList<>();

    @BeforeEach
    void setUp() throws SQLException {
        database = DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID());
        try (var statement = database.createStatement()) {
            statement.execute("CREATE TABLE city (id INTEGER PRIMARY KEY, name VARCHAR(50))");
        }
    }

    @AfterEach
    void tearDown() throws SQLException {
        database.close();
    }

    @Test
    void aColumnIsDescribedOnce() {
        var describer = new QueryDescriber(connection());

        var description = describer.describe(QUERY, List.of("id"));
        assertNull(description.refusal());
        assertEquals(Types.INTEGER, description.columns().get("id").dataType());
        assertEquals("INTEGER", description.columns().get("id").typeName());
        assertEquals(Types.VARCHAR, describer.describe(QUERY, List.of("id", "name")).columns().get("name").dataType());
        describer.describe(QUERY, List.of("name", "id"));

        assertEquals(List.of("SELECT q.id FROM (" + QUERY + ") q WHERE 1 = 0",
                "SELECT q.name FROM (" + QUERY + ") q WHERE 1 = 0"), statements);
    }

    @Test
    void aQueryThatIsRefusedIsAskedOnce() {
        var describer = new QueryDescriber(connection());

        var description = describer.describe("SELECT id FROM\n\t  no_table", List.of("id"));
        assertNotNull(description.refusal());
        assertEquals(description.refusal().strip().replaceAll("\\s+", " "), description.refusal());
        assertEquals(2, statements.size());

        assertSame(description, describer.describe("SELECT id FROM\n\t  no_table", List.of("name")));
        assertEquals(2, statements.size());
    }

    @Test
    void aColumnThatIsRefusedLeavesTheOthers() {
        var description = new QueryDescriber(connection()).describe(QUERY, List.of("id", "nmae"));

        assertNull(description.refusal());
        assertNull(description.columns().get("id").refusal());
        assertNotNull(description.columns().get("nmae").refusal());
    }

    @Test
    void columnsThatAreRefusedTogetherRefuseTheQuery() {
        answers.put("prepareStatement", arguments -> {
            if (arguments[0].toString().startsWith("SELECT q.id, q.name ")) {
                throw new SQLSyntaxErrorException("No group for id.", "42803");
            }
            return database.prepareStatement(arguments[0].toString());
        });

        assertEquals("No group for id.",
                new QueryDescriber(connection()).describe(QUERY, List.of("id", "name")).refusal());
    }

    @Test
    void aFailureWithoutAStateOrAMessageIsARefusal() {
        answers.put("prepareStatement", arguments -> {
            throw new SQLException();
        });

        assertEquals("null", new QueryDescriber(connection()).describe(QUERY, List.of("id")).refusal());
    }

    @Test
    void aTypeWithoutANameHasAnEmptyOne() {
        answers.put("prepareStatement", arguments -> proxy(PreparedStatement.class, database.prepareStatement(QUERY),
                Map.of("executeQuery", ignore -> proxy(ResultSet.class, null,
                        Map.of("getMetaData", none -> proxy(ResultSetMetaData.class, null,
                                Map.of("getColumnType", index -> Types.OTHER, "getColumnTypeName", index -> null)),
                                "close", none -> null)))));

        assertEquals("", new QueryDescriber(connection()).describe(QUERY, List.of("id")).columns().get("id").typeName());
    }

    @Test
    void aFailureThatIsNotAboutTheQueryIsNotAFinding() {
        for (var failure : List.of(new SQLTimeoutException("Timeout."), new SQLException("Deadlock.", "40P01"),
                new SQLException("Closed.", "08006"), new SQLException("Timeout.", "HYT00"))) {
            answers.put("prepareStatement", arguments -> {
                throw failure;
            });
            assertSame(failure, assertFails().getCause());
        }
    }

    @Test
    void aConnectionThatDoesNotAnswerIsNotAFinding() {
        answers.put("prepareStatement", arguments -> {
            throw new SQLException("No table.", "42P01");
        });
        answers.put("isValid", arguments -> false);
        assertFails();

        var failure = new SQLException("No answer.");
        answers.put("isValid", arguments -> {
            throw failure;
        });
        assertEquals(List.of(failure), List.of(assertFails().getCause().getSuppressed()));
    }

    @Test
    void aRefusalLeavesTheTransactionOpen() throws SQLException {
        database.setAutoCommit(false);
        try (var statement = database.createStatement()) {
            statement.execute("INSERT INTO city VALUES (1, 'Sunnyvale')");
        }

        assertNotNull(new QueryDescriber(connection()).describe("SELECT id FROM no_table", List.of("id")).refusal());

        try (var statement = database.createStatement(); var result = statement.executeQuery("SELECT COUNT(*) FROM city")) {
            result.next();
            assertEquals(1, result.getInt(1));
        }
    }

    @Test
    void aConnectionThatCommitsByItselfDoesSoAfterwards() throws SQLException {
        assertNotNull(new QueryDescriber(connection()).describe("SELECT id FROM no_table", List.of("id")).refusal());
        assertTrue(database.getAutoCommit());
    }

    @Test
    void theFailureOfAStatementIsNotReplacedByTheEndOfTheTransaction() {
        var failure = new SQLException("Closed.", "08006");
        answers.put("prepareStatement", arguments -> {
            database.close();
            throw failure;
        });
        assertSame(failure, assertFails().getCause());
    }

    @Test
    void aTransactionThatCannotBeginIsNotAFinding() {
        answers.put("setAutoCommit", arguments -> {
            throw new SQLException("Closed.");
        });
        assertFails();
    }

    @Test
    void aDatabaseWithoutSavepointsIsNotAskedForOne() throws SQLException {
        answers.put("getMetaData", arguments ->
                proxy(DatabaseMetaData.class, database.getMetaData(), Map.of("supportsSavepoints", none -> false)));
        answers.put("setSavepoint", arguments -> {
            throw new SQLFeatureNotSupportedException();
        });

        assertNotNull(new QueryDescriber(connection()).describe("SELECT id FROM no_table", List.of("id")).refusal());
        database.setAutoCommit(false);
        assertNotNull(new QueryDescriber(connection()).describe("SELECT id FROM no_table", List.of("id")).refusal());
    }

    @Test
    void aSavepointThatCannotBeSetIsNotAFinding() throws SQLException {
        database.setAutoCommit(false);
        answers.put("setSavepoint", arguments -> {
            throw new SQLException("Closed.");
        });

        assertFails();
    }

    private PersistenceException assertFails() {
        var describer = new QueryDescriber(connection());
        return assertThrows(PersistenceException.class, () -> describer.describe(QUERY, List.of("id")));
    }

    /** Returns the connection to the database, with the answers of the test, that keeps the statements it prepares. */
    private Connection connection() {
        var connection = proxy(Connection.class, database, answers);
        return proxy(Connection.class, connection, Map.of("prepareStatement", arguments -> {
            statements.add(arguments[0].toString());
            return connection.prepareStatement(arguments[0].toString());
        }));
    }

    private static <T> T proxy(Class<T> type, T target, Map<String, Answer> answers) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, arguments) -> {
            var answer = answers.get(method.getName());
            if (answer != null) {
                return answer.get(arguments);
            }
            try {
                return method.invoke(target, arguments);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }));
    }
}
