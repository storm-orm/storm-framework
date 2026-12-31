package st.orm.core.template.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.EnumType.ORDINAL;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import st.orm.Data;
import st.orm.DbEnum;
import st.orm.DbTable;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.QueryColumn;
import st.orm.StormConfig;
import st.orm.core.spi.DefaultSqlDialect;
import st.orm.core.template.Column;

/**
 * Tests which columns {@link ParameterCheck} finds in the answers of a database that checks the types of parameters.
 */
class ParameterCheckTest {

    enum Status { OPEN, CLOSED }

    enum Unknown { }

    /** A type without a value to compare a column with. */
    interface Picture { }

    @DbTable("orders")
    @QueryColumn(field = "nameFolded", type = String.class, function = "lower")
    record Order(@PK Integer id, String name, LocalDate placedOn, Status status,
                 @DbEnum(ORDINAL) Status level, Unknown unknown, Picture picture) implements Data {}

    private Connection database;

    /** The SQL state with which the database refuses a statement, by a part of the statement. */
    private final Map<String, String> refusals = new HashMap<>();
    private final List<String> statements = new ArrayList<>();

    @BeforeEach
    void setUp() throws SQLException {
        database = DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID());
        try (var statement = database.createStatement()) {
            statement.execute("CREATE TABLE orders (id INTEGER PRIMARY KEY, name VARCHAR(50), placed_on DATE, status VARCHAR(50), level INTEGER, name_folded VARCHAR(50))");
        }
    }

    @AfterEach
    void tearDown() throws SQLException {
        database.close();
    }

    @Test
    void columnsThatAllFitTakeOneStatement() {
        assertEquals(List.of(), findRefused("id", "name", "placed_on", "status", "level", "name_folded"));
        assertEquals(List.of("SELECT 1 FROM orders WHERE 1 = 0 AND (id = ? OR name = ? OR placed_on = ? OR status = ? "
                + "OR level = ? OR name_folded = lower(?))"), statements);
    }

    @Test
    void aColumnWithoutAnOperatorForItsValuesIsFound() {
        refusals.put("name = ?", "42883");
        refusals.put("level = ?", "42883");
        assertEquals(List.of("name", "level"), findRefused("id", "name", "level"));
    }

    @Test
    void aColumnThatTakesNoValueOfTheTypeIsFound() {
        refusals.put("placed_on = ?", "22P02");
        assertEquals(List.of("placed_on"), findRefused("id", "placed_on"));
    }

    @Test
    void aTextThatIsRefusedForWhatItSaysIsNotAFinding() {
        refusals.put("name = ?", "22P02");
        refusals.put("status = ?", "22P02");
        assertEquals(List.of(), findRefused("id", "name", "status"));
    }

    @Test
    void aColumnThatCannotBeReadIsNotAFinding() {
        refusals.put("name", "42501");
        assertEquals(List.of(), findRefused("id", "name"));
    }

    @Test
    void aRefusalThatSaysNothingAboutTheTypesIsNotAFinding() {
        refusals.put("name = ?", null);
        refusals.put("placed_on = ?", "0A000");
        assertEquals(List.of(), findRefused("id", "name", "placed_on"));
    }

    @Test
    void aTypeWithoutAValueIsNotChecked() {
        assertEquals(List.of(), findRefused("unknown", "picture"));
        assertEquals(List.of(), statements);
    }

    @Test
    void aFailureThatIsNotAboutTheStatementIsThrown() {
        refusals.put("name = ?", "08006");
        assertEquals("08006", ((SQLException) assertThrows(PersistenceException.class, () -> findRefused("name")).getCause()).getSQLState());

        var failure = new SQLException("Closed.");
        var closed = proxy(Map.of("getAutoCommit", new SQLException[]{failure}));
        assertSame(failure, assertThrows(PersistenceException.class,
                () -> new ParameterCheck(closed, dialect()).findRefused("orders", columns("id"))).getCause());
    }

    @Test
    void theTransactionEndsAfterTheCheck() throws SQLException {
        refusals.put("name = ?", "42883");
        findRefused("name");
        assertTrue(database.getAutoCommit());
    }

    private List<String> findRefused(String... names) {
        return new ParameterCheck(proxy(Map.of()), dialect()).findRefused("orders", columns(names)).stream()
                .map(Column::name)
                .toList();
    }

    private static List<Column> columns(String... names) {
        try {
            var model = ModelBuilder.newInstance().build(Order.class, false);
            var columns = new ArrayList<>(model.declaredColumns());
            columns.addAll(model.queryColumns());
            return List.of(names).stream()
                    .map(name -> columns.stream().filter(column -> column.name().equals(name)).findFirst().orElseThrow())
                    .toList();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static DefaultSqlDialect dialect() {
        return new DefaultSqlDialect(StormConfig.defaults());
    }

    /** Returns the connection to the database, which refuses the statements of the test. */
    private Connection proxy(Map<String, SQLException[]> failures) {
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class},
                (proxy, method, arguments) -> {
                    if (failures.containsKey(method.getName())) {
                        throw failures.get(method.getName())[0];
                    }
                    if (method.getName().equals("prepareStatement")) {
                        statements.add(arguments[0].toString());
                        for (var refusal : refusals.entrySet()) {
                            if (arguments[0].toString().contains(refusal.getKey())) {
                                throw new SQLException("Refused.", refusal.getValue());
                            }
                        }
                    }
                    try {
                        return method.invoke(database, arguments);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }
}
