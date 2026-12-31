package st.orm.spi.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.GenerationStrategy.NONE;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.testcontainers.oracle.OracleContainer;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.PK;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.impl.SchemaValidationError;
import st.orm.core.template.impl.SchemaValidationError.ErrorKind;
import st.orm.core.template.impl.SchemaValidator;
import st.orm.tck.AbstractSchemaValidatorConformanceTest;
import st.orm.tck.ContainerDataSource;
import st.orm.test.StormTest;

@StormTest(scripts = "/data.sql")
public class OracleSchemaValidatorConformanceTest extends AbstractSchemaValidatorConformanceTest {
    private static OracleContainer container;

    public static synchronized DataSource dataSource() {
        if (container == null) {
            container = new OracleContainer("gvenzl/oracle-free:23");
            container.start();
        }
        return ContainerDataSource.of(container.getJdbcUrl(), container.getUsername(), container.getPassword());
    }

    /**
     * Stops the database when the class is done: each Oracle test class starts its own, and one left running slows
     * every start after it toward the startup timeout.
     */
    @AfterAll
    static synchronized void stopContainer() {
        if (container != null) {
            container.stop();
            container = null;
        }
    }

    @Override
    protected List<String> columnTypes() {
        return List.of("NUMBER(1)", "NUMBER(3)", "NUMBER(9)", "NUMBER(19)", "NUMBER", "NUMBER(9,2)", "INTEGER",
                "FLOAT", "BINARY_FLOAT", "BINARY_DOUBLE", "BOOLEAN", "CHAR(4)", "CHAR(36)", "VARCHAR2(40)",
                "NVARCHAR2(40)", "CLOB", "NCLOB", "DATE", "TIMESTAMP", "TIMESTAMP WITH TIME ZONE",
                "TIMESTAMP WITH LOCAL TIME ZONE", "RAW(16)", "RAW(20)", "BLOB");
    }

    @Override
    protected boolean comparesJson() {
        return true;
    }

    @Override
    protected List<String> jsonColumnTypes() {
        return List.of("JSON", "CLOB");
    }

    @Override
    protected Map<String, Set<String>> uncheckedTypes() {
        // Oracle does not compare large objects, compares a CHAR with the blanks that fill it up, and has no JSON
        // condition for one.
        return Map.of("BLOB", Set.of("Bytes", "CodeBytes"), "CLOB", Set.of("Text", "Named"),
                "NCLOB", Set.of("Text", "Named"), "CHAR(4)", Set.of("Document"),
                "CHAR(36)", Set.of("Named", "Document"));
    }

    @Override
    protected Set<String> typesWithoutColumn() {
        return Set.of("Clock");
    }

    @Override
    protected String typeProbeDdl() {
        return "CREATE TABLE type_probe (id NUMBER(10) NOT NULL PRIMARY KEY, birth_date DATE NOT NULL, created_at TIMESTAMP NOT NULL, opened_at TIMESTAMP NOT NULL, "
                + "active NUMBER(1) NOT NULL, amount NUMBER(10, 2) NOT NULL, ratio BINARY_DOUBLE NOT NULL, content BLOB NOT NULL, code VARCHAR2(36) NOT NULL)";
    }

    @Override
    protected String expressionIndexDdl() {
        return "CREATE UNIQUE INDEX index_probe_lower ON index_probe (LOWER(a))";
    }

    @Override
    protected String generatedColumnProbeDdl() {
        return "CREATE TABLE generated_probe (id NUMBER(10) NOT NULL PRIMARY KEY, name VARCHAR2(50) NOT NULL, name_folded VARCHAR2(50) GENERATED ALWAYS AS (LOWER(name)) VIRTUAL NOT NULL)";
    }

    /** A table with the types that hold a point in time. */
    @DbTable("zone_probe")
    public record ZoneProbe(@PK(generation = NONE) Integer id, Instant createdAt, Instant changedAt) implements Entity<Integer> {}

    @Test
    public void testAPointInTimeWithATimeZoneNeedsASessionAtUtc() throws SQLException {
        var instant = Instant.parse("2024-05-17T10:15:30Z");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE zone_probe (id NUMBER(10) NOT NULL PRIMARY KEY, created_at TIMESTAMP WITH TIME ZONE NOT NULL, changed_at TIMESTAMP WITH LOCAL TIME ZONE NOT NULL)");
            try {
                var shifted = inTimeZone("Europe/Amsterdam");
                assertEquals(List.of(ErrorKind.TYPE_INCOMPATIBLE, ErrorKind.TYPE_INCOMPATIBLE),
                        SchemaValidator.of(shifted).validate(List.of(ZoneProbe.class)).stream()
                                .map(SchemaValidationError::kind).toList());
                ORMTemplate.of(shifted).entity(ZoneProbe.class).insert(new ZoneProbe(1, instant, instant));

                var utc = inTimeZone("UTC");
                assertEquals(List.of(), SchemaValidator.of(utc).validate(List.of(ZoneProbe.class)));
                var probes = ORMTemplate.of(utc).entity(ZoneProbe.class);
                probes.insert(new ZoneProbe(2, instant, instant));
                assertEquals(new ZoneProbe(2, instant, instant), probes.getById(2));
                assertNotEquals(instant, probes.getById(1).createdAt());
            } finally {
                statement.execute("DROP TABLE zone_probe");
            }
        }
    }

    /** The data source of the test, with sessions in the given time zone. */
    private DataSource inTimeZone(String timeZone) {
        return new DelegatingDataSource(dataSource) {
            @Override
            public Connection getConnection() throws SQLException {
                var connection = super.getConnection();
                try (var statement = connection.createStatement()) {
                    statement.execute("ALTER SESSION SET TIME_ZONE = '%s'".formatted(timeZone));
                }
                return connection;
            }
        };
    }

    /** A table that keeps a flag in a {@code NUMBER(1)}, as databases without a boolean column type do. */
    @DbTable("flag_probe")
    public record FlagProbe(@PK(generation = NONE) Integer id, boolean active) implements Entity<Integer> {}

    @Test
    public void testANumberHoldsABoolean() throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE flag_probe (id NUMBER(10) NOT NULL PRIMARY KEY, active NUMBER(1) NOT NULL)");
            try {
                var errors = SchemaValidator.of(dataSource).validate(List.of(FlagProbe.class));
                assertTrue(errors.isEmpty(), () -> "Expected no errors but got: " + errors);
                var flags = ORMTemplate.of(dataSource).entity(FlagProbe.class);
                flags.insert(new FlagProbe(1, true));
                assertTrue(flags.getById(1).active());
            } finally {
                statement.execute("DROP TABLE flag_probe");
            }
        }
    }

    /** A table with a floating-point type of the database's own. */
    @DbTable("float_probe")
    public record FloatProbe(@PK(generation = NONE) Integer id, float ratio) implements Entity<Integer> {}

    /** The same table, with a field that cannot hold a floating-point number. */
    @DbTable("float_probe")
    public record FloatProbeMismatch(@PK(generation = NONE) Integer id, LocalDate ratio) implements Entity<Integer> {}

    @Test
    public void testABinaryFloatIsCheckedAsAFloatingPointNumber() throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE float_probe (id NUMBER(10) NOT NULL PRIMARY KEY, ratio BINARY_FLOAT NOT NULL)");
            try {
                assertEquals(List.of(), SchemaValidator.of(dataSource).validate(List.of(FloatProbe.class)));
                assertEquals(List.of(ErrorKind.TYPE_INCOMPATIBLE),
                        SchemaValidator.of(dataSource).validate(List.of(FloatProbeMismatch.class)).stream()
                                .map(SchemaValidationError::kind).toList());
                var probes = ORMTemplate.of(dataSource).entity(FloatProbe.class);
                probes.insert(new FloatProbe(1, 0.5f));
                assertEquals(0.5f, probes.getById(1).ratio());
            } finally {
                statement.execute("DROP TABLE float_probe");
            }
        }
    }
}
