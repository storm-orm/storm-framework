package st.orm.core.template.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static st.orm.EnumType.NAME;
import static st.orm.EnumType.ORDINAL;
import static st.orm.UuidType.BINARY;
import static st.orm.UuidType.TEXT;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import st.orm.Data;
import st.orm.DbEnum;
import st.orm.DbTable;
import st.orm.DbUuid;
import st.orm.Entity;
import st.orm.FK;
import st.orm.GenerationStrategy;
import st.orm.PK;
import st.orm.Persist;
import st.orm.Projection;
import st.orm.ProjectionQuery;
import st.orm.QueryColumn;
import st.orm.Ref;
import st.orm.StormConfig;
import st.orm.core.spi.DefaultSqlDialect;
import st.orm.core.template.impl.SchemaValidationError.ErrorKind;

/**
 * Tests what schema validation reports for the type of a column, and what it suggests.
 */
class SchemaValidatorColumnTypeTest {

    enum Level { LOW, HIGH }

    private final SimpleDriverDataSource dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
            "jdbc:h2:mem:%s;DB_CLOSE_DELAY=-1".formatted(UUID.randomUUID()));

    /** The default dialect, for a database that checks the types of parameters. */
    private static final class CheckingDialect extends DefaultSqlDialect {

        CheckingDialect() {
            super(StormConfig.defaults());
        }

        @Override
        public boolean checksParameterTypes() {
            return true;
        }
    }

    /** The default dialect, for a database that stores a value of any length. */
    private static final class UnsizedDialect extends DefaultSqlDialect {

        UnsizedDialect() {
            super(StormConfig.defaults());
        }

        @Override
        public boolean enforcesColumnSizes() {
            return false;
        }
    }

    /** The default dialect, for a database whose driver reports the type {@code YEAR} as a date. */
    private static final class YearDialect extends DefaultSqlDialect {

        private final boolean typesColumns;

        YearDialect(boolean typesColumns) {
            super(StormConfig.defaults());
            this.typesColumns = typesColumns;
        }

        @Override
        public String jdbcTypeName(String typeName) {
            return typeName.equals("DATE") ? "SMALLINT" : typeName;
        }

        @Override
        public boolean reportsExpressionTypes() {
            return typesColumns;
        }
    }

    /** The default dialect, which names the type {@code DATE} by a name that JDBC does not have. */
    private static final class NamingDialect extends DefaultSqlDialect {

        NamingDialect() {
            super(StormConfig.defaults());
        }

        @Override
        public String jdbcTypeName(String typeName) {
            return typeName.equals("DATE") ? "DAY" : typeName;
        }
    }

    @DbTable("visit")
    record VisitYear(@PK Integer id, Integer level) implements Entity<Integer> {}

    @DbTable("visit")
    record VisitDay(@PK Integer id, LocalDate level) implements Entity<Integer> {}

    @DbTable("visit")
    record VisitByName(@PK Integer id, @DbEnum(NAME) Level level) implements Entity<Integer> {}

    @DbTable("visit")
    record VisitByOrdinal(@PK Integer id, @DbEnum(ORDINAL) Level level) implements Entity<Integer> {}

    @DbTable("visit")
    record VisitSummary(@PK Integer id, Level level) implements Projection<Integer> {}

    @DbTable("visit")
    record VisitCode(@PK Integer id, UUID level) implements Entity<Integer> {}

    @ProjectionQuery("SELECT id, level FROM visit")
    record VisitQuery(@PK Integer id, Level level) implements Projection<Integer> {}

    @DbTable("priority")
    record Priority(@PK(generation = GenerationStrategy.NONE, constraint = false) Level id) implements Entity<Level> {}

    @DbTable("visit")
    record PriorityVisit(@PK Integer id, @FK(constraint = false) Priority level) implements Entity<Integer> {}

    @DbTable("visit")
    record VisitReadOnly(@PK Integer id, @Persist(insertable = false, updatable = false) Level level) implements Entity<Integer> {}

    @DbTable("visit")
    @QueryColumn(field = "level", type = String.class)
    record VisitSearch(@PK Integer id) implements Projection<Integer> {}

    @DbTable("visit")
    @QueryColumn(field = "level", type = Level.class)
    record VisitLevelSearch(@PK Integer id) implements Projection<Integer> {}

    @DbTable("visit")
    record VisitUpdate(@PK Integer id, @Persist(insertable = false) Level level) implements Entity<Integer> {}

    @DbTable("visit")
    record VisitCodeText(@PK Integer id, @DbUuid(TEXT) UUID level) implements Entity<Integer> {}

    @DbTable("visit")
    record VisitCodeBytes(@PK Integer id, @DbUuid(BINARY) UUID level) implements Entity<Integer> {}

    @DbTable("priority_code")
    record PriorityCode(@PK(generation = GenerationStrategy.NONE, constraint = false) UUID id) implements Entity<UUID> {}

    @DbTable("visit")
    record PriorityCodeVisit(@PK Integer id, @FK(value = "level", constraint = false) Ref<PriorityCode> level) implements Entity<Integer> {}

    /** The part of a statement that the database refuses. */
    private String refused = "";

    @Test
    void anEnumByNameOnANumberIsReportedWithWhatFits() throws SQLException {
        createVisit("INTEGER");
        var expected = List.of("TYPE_INCOMPATIBLE Column 'level' in table 'visit': Java type 'Level' (stored by its name) is not compatible with SQL type 'INTEGER' (4). Declare @DbEnum(ORDINAL) on the field to use its ordinal.");
        assertEquals(expected, validate(VisitByName.class));
        assertEquals(List.of(), validate(VisitByOrdinal.class));
        assertEquals(List.of("TYPE_INCOMPATIBLE Column 'level' in the result of the query: Java type 'Level' (stored by its name) is not compatible with SQL type 'INTEGER' (4). Declare @DbEnum(ORDINAL) on the field to use its ordinal."),
                validate(VisitQuery.class));
    }

    @Test
    void anEnumByOrdinalOnATextIsReportedWithWhatFits() throws SQLException {
        createVisit("VARCHAR(10)");
        assertEquals(List.of("TYPE_INCOMPATIBLE Column 'level' in table 'visit': Java type 'Level' (stored by its ordinal) is not compatible with SQL type 'CHARACTER VARYING' (12). Declare @DbEnum(NAME) on the field to use its name."),
                validate(VisitByOrdinal.class));
        assertEquals(List.of(), validate(VisitByName.class));
    }

    @Test
    void anEnumThatFitsInNoFormHasNoSuggestion() throws SQLException {
        createVisit("DATE");
        assertEquals(List.of("TYPE_INCOMPATIBLE Column 'level' in table 'visit': Java type 'Level' (stored by its name) is not compatible with SQL type 'DATE' (91)."),
                validate(VisitByName.class));
    }

    @Test
    void aForeignKeyToAnEnumIsChangedAtTheKey() throws SQLException {
        createVisit("INTEGER");
        execute("CREATE TABLE priority (id INTEGER NOT NULL)");
        assertEquals(List.of("TYPE_INCOMPATIBLE Column 'level_id' in table 'visit': Java type 'Level' (stored by its name) is not compatible with SQL type 'INTEGER' (4). Declare @DbEnum(ORDINAL) on the key it refers to, to use its ordinal."),
                validate(PriorityVisit.class));
    }

    @Test
    void theTypeThatTheDialectNamesReplacesTheOneOfTheDriver() throws SQLException {
        createVisit("DATE");
        assertEquals(List.of(), validate(VisitYear.class, new YearDialect(true)));
        assertEquals(List.of("TYPE_INCOMPATIBLE Column 'level' in table 'visit': Java type 'LocalDate' is not compatible with SQL type 'DATE' (91)."),
                validate(VisitDay.class, new YearDialect(true)));
        // A database that types the values holds both.
        assertEquals(List.of(), validate(VisitYear.class, new YearDialect(false)));
        assertEquals(List.of(), validate(VisitDay.class, new YearDialect(false)));
    }

    @Test
    void aNameThatJdbcDoesNotHaveLeavesTheTypeOfTheDriver() throws SQLException {
        createVisit("DATE");
        assertEquals(List.of(), validate(VisitDay.class, new NamingDialect()));
        assertEquals(List.of("TYPE_INCOMPATIBLE Column 'level' in table 'visit': Java type 'Integer' is not compatible with SQL type 'DATE' (91)."),
                validate(VisitYear.class, new NamingDialect()));
    }

    @Test
    void aTextThatIsTooShortForAUuidIsReported() throws SQLException {
        createVisit("VARCHAR(32)");
        assertEquals(List.of("TYPE_INCOMPATIBLE Column 'level' in table 'visit': SQL type 'CHARACTER VARYING' holds 32 characters, and a UUID takes 36."),
                validate(VisitCode.class));
        assertEquals(List.of(), validate(VisitCode.class, new UnsizedDialect()));
        createVisit("VARCHAR(36)");
        assertEquals(List.of(), validate(VisitCode.class));
    }

    @Test
    void aTextThatIsTooShortForAnEnumIsReported() throws SQLException {
        createVisit("VARCHAR(3)");
        assertEquals(List.of("TYPE_NARROWING Column 'level' in table 'visit': SQL type 'CHARACTER VARYING' holds 3 characters, which is too short for HIGH of enum 'Level'."),
                validate(VisitByName.class));
        // A name that does not fit is never in the column.
        assertEquals(List.of(), validate(VisitSummary.class));
        createVisit("VARCHAR(2)");
        assertEquals(List.of("TYPE_INCOMPATIBLE Column 'level' in table 'visit': SQL type 'CHARACTER VARYING' holds 2 characters, which is too short for LOW, HIGH of enum 'Level'."),
                validate(VisitByName.class));
    }

    @Test
    void aColumnThatIsNotComparedWithItsValuesIsReported() throws SQLException {
        createVisit("VARCHAR(10)");
        var dialect = new CheckingDialect();
        assertEquals(List.of(), validate(VisitByName.class, dialect));

        var message = "Column 'level' in table 'visit': the database does not compare SQL type 'CHARACTER VARYING' (12) with a value of Java type ";
        refused = "level = ?";
        assertEquals(List.of("TYPE_INCOMPATIBLE " + message + "'Level' (stored by its name)."), validate(VisitByName.class, dialect));
        assertEquals(List.of("TYPE_INCOMPATIBLE " + message + "'String'."), validate(VisitSearch.class, dialect));
        assertEquals(List.of("TYPE_INCOMPATIBLE " + message + "'Level' (stored by its name)."), validate(VisitLevelSearch.class, dialect));
        assertEquals(List.of("TYPE_INCOMPATIBLE " + message + "'Level' (stored by its name)."), validate(VisitUpdate.class, dialect));
        // A column that is only read works as long as no query compares it.
        assertEquals(List.of("TYPE_NARROWING " + message + "'Level' (stored by its name)."), validate(VisitSummary.class, dialect));
        assertEquals(List.of("TYPE_NARROWING " + message + "'Level' (stored by its name)."), validate(VisitReadOnly.class, dialect));
        // A database that converts a value is not asked.
        assertEquals(List.of(), validate(VisitByName.class));
    }

    @Test
    void aUuidInAnotherFormIsReportedWithTheOneThatFits() throws SQLException {
        var column = "TYPE_INCOMPATIBLE Column 'level' in table 'visit': Java type 'UUID'";
        createVisit("VARBINARY(16)");
        assertEquals(List.of(), validate(VisitCodeBytes.class));
        assertEquals(List.of(column + " is not compatible with SQL type 'BINARY VARYING' (-3). Declare @DbUuid(BINARY) on the field to use this column."),
                validate(VisitCode.class));
        assertEquals(List.of(column + " is not compatible with SQL type 'BINARY VARYING' (-3). Declare @DbUuid(BINARY) on the key it refers to, to use this column."),
                validate(PriorityCodeVisit.class));
        createVisit("VARCHAR(36)");
        assertEquals(List.of(), validate(VisitCode.class));
        assertEquals(List.of(), validate(VisitCodeText.class));
        assertEquals(List.of(column + " (stored as 16 bytes) is not compatible with SQL type 'CHARACTER VARYING' (12). Declare @DbUuid(TEXT) on the field to use this column."),
                validate(VisitCodeBytes.class));
        createVisit("UUID");
        assertEquals(List.of(), validate(VisitCode.class));
        assertEquals(List.of(column + " (stored as text) is not compatible with SQL type 'UUID' (-2). Declare @DbUuid(NATIVE) on the field to use this column."),
                validate(VisitCodeText.class));
        createVisit("INTEGER");
        assertEquals(List.of(column + " is not compatible with SQL type 'INTEGER' (4)."), validate(VisitCode.class));
    }

    @Test
    void aColumnOfAnotherLengthThanAUuidIsReported() throws SQLException {
        var column = "TYPE_INCOMPATIBLE Column 'level' in table 'visit': SQL type ";
        createVisit("VARCHAR(20)");
        assertEquals(List.of(column + "'CHARACTER VARYING' holds 20 characters, and a UUID takes 36."), validate(VisitCodeText.class));
        createVisit("VARBINARY(8)");
        assertEquals(List.of(column + "'BINARY VARYING' holds 8 bytes, and a UUID takes 16."), validate(VisitCodeBytes.class));
        assertEquals(List.of(), validate(VisitCodeBytes.class, new UnsizedDialect()));
        createVisit("VARBINARY(20)");
        assertEquals(List.of(), validate(VisitCodeBytes.class));
        createVisit("BINARY(8)");
        assertEquals(List.of(column + "'BINARY' holds 8 bytes, and a UUID takes 16."), validate(VisitCodeBytes.class));
        createVisit("BINARY(20)");
        assertEquals(List.of(column + "'BINARY' holds 20 bytes, and a UUID takes 16."), validate(VisitCodeBytes.class));
        createVisit("BINARY(16)");
        assertEquals(List.of(), validate(VisitCodeBytes.class));
    }

    @Test
    void aUuidThatIsNotComparedWithATextIsReportedWithTheFormThatFits() throws SQLException {
        createVisit("VARCHAR(36)");
        refused = "level = ?";
        assertEquals(List.of("TYPE_INCOMPATIBLE Column 'level' in table 'visit': the database does not compare SQL type 'CHARACTER VARYING' (12) with a value of Java type 'UUID'. Declare @DbUuid(TEXT) on the field to use this column."),
                validate(VisitCode.class, new CheckingDialect()));
    }

    private List<String> validate(Class<? extends Data> type) {
        return validate(type, new DefaultSqlDialect(StormConfig.defaults()));
    }

    private List<String> validate(Class<? extends Data> type, DefaultSqlDialect dialect) {
        var refusing = new DelegatingDataSource(dataSource) {
            @Override
            public Connection getConnection() throws SQLException {
                return refusing(super.getConnection());
            }
        };
        return SchemaValidator.of(refusing, ModelBuilder.newInstance(), dialect).validate(List.of(type)).stream()
                .filter(error -> error.kind() != ErrorKind.NULLABILITY_MISMATCH)
                .map(error -> error.kind() + " " + error.message())
                .toList();
    }

    private Connection refusing(Connection connection) {
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class}, (proxy, method, arguments) -> {
                    if (method.getName().equals("prepareStatement") && !refused.isEmpty()
                            && arguments[0].toString().contains(refused)) {
                        throw new SQLException("No operator.", "42883");
                    }
                    try {
                        return method.invoke(connection, arguments);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    private void createVisit(String type) throws SQLException {
        execute("DROP TABLE IF EXISTS visit");
        execute("CREATE TABLE visit (id INTEGER PRIMARY KEY, level %s, level_id INTEGER)".formatted(type));
    }

    private void execute(String sql) throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
