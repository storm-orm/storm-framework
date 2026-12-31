package st.orm.spi.mysql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static st.orm.GenerationStrategy.NONE;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.PK;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.impl.SchemaValidator;
import st.orm.tck.AbstractSchemaValidatorConformanceTest;
import st.orm.tck.ContainerDataSource;
import st.orm.test.StormTest;

@StormTest(scripts = "/data.sql")
public class MySQLSchemaValidatorConformanceTest extends AbstractSchemaValidatorConformanceTest {
    private static MySQLContainer<?> container;

    public static synchronized DataSource dataSource() {
        if (container == null) {
            container = new MySQLContainer<>("mysql:9.2");
            container.start();
        }
        return ContainerDataSource.of(container.getJdbcUrl(), container.getUsername(), container.getPassword());
    }

    /**
     * Stops the database when the class is done: each test class starts its own, and one left running holds its
     * memory until the module's tests end.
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
        return List.of("BOOLEAN", "BIT(1)", "BIT(8)", "TINYINT", "TINYINT UNSIGNED", "SMALLINT",
                "SMALLINT UNSIGNED", "MEDIUMINT", "INT", "INT UNSIGNED", "BIGINT", "BIGINT UNSIGNED", "FLOAT",
                "DOUBLE", "DECIMAL(9,2)", "DECIMAL(9)", "YEAR", "CHAR(4)", "CHAR(36)", "VARCHAR(40)", "TINYTEXT",
                "TEXT", "LONGTEXT", "ENUM('OPEN','CLOSED')", "SET('OPEN','CLOSED')", "JSON", "DATE", "TIME",
                "DATETIME", "TIMESTAMP NULL", "BINARY(16)", "VARBINARY(20)", "BLOB", "LONGBLOB");
    }

    @Override
    protected boolean comparesJson() {
        return true;
    }

    @Override
    protected List<String> jsonColumnTypes() {
        return List.of("JSON", "LONGTEXT");
    }

    @Override
    protected Map<String, Set<String>> uncheckedTypes() {
        // A text is written to a JSON column where it is a JSON document, and is never equal to one. An enum type is a
        // text to validation, whatever its constants are, and a year is no small number.
        return Map.of("JSON", Set.of("Text"), "YEAR", Set.of("Tiny", "Numbered"),
                "ENUM('OPEN','CLOSED')", Set.of("Document"), "SET('OPEN','CLOSED')", Set.of("Document"));
    }

    @Override
    protected String typeProbeDdl() {
        return "CREATE TABLE type_probe (id INTEGER NOT NULL PRIMARY KEY, birth_date DATE NOT NULL, created_at TIMESTAMP(6) NOT NULL, opened_at DATETIME(6) NOT NULL, "
                + "active BOOLEAN NOT NULL, amount DECIMAL(10, 2) NOT NULL, ratio DOUBLE NOT NULL, content BLOB NOT NULL, code CHAR(36) NOT NULL)";
    }

    @Override
    protected boolean supportsSequences() {
        return false;
    }

    @Override
    protected String expressionIndexDdl() {
        return "CREATE UNIQUE INDEX index_probe_lower ON index_probe ((lower(a)))";
    }

    @Override
    protected boolean indexesForeignKeys() {
        return true;
    }

    @Override
    protected String generatedColumnProbeDdl() {
        return "CREATE TABLE generated_probe (id INTEGER NOT NULL PRIMARY KEY, name VARCHAR(50) NOT NULL, name_folded VARCHAR(50) AS (LOWER(name)) STORED NOT NULL)";
    }

    /** A table with a year, which the driver reports as a date. */
    @DbTable("year_probe")
    public record YearProbe(@PK(generation = NONE) Integer id, int built) implements Entity<Integer> {}

    @Test
    public void testAYearIsANumber() throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE year_probe (id INTEGER NOT NULL PRIMARY KEY, built YEAR NOT NULL)");
            try {
                assertEquals(List.of(), SchemaValidator.of(dataSource).validate(List.of(YearProbe.class)));
                var probes = ORMTemplate.of(dataSource).entity(YearProbe.class);
                probes.insert(new YearProbe(1, 1987));
                assertEquals(1987, probes.getById(1).built());
            } finally {
                statement.execute("DROP TABLE year_probe");
            }
        }
    }
}
