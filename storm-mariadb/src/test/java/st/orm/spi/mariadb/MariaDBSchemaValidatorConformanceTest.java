package st.orm.spi.mariadb;

import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.testcontainers.containers.MariaDBContainer;
import st.orm.tck.AbstractSchemaValidatorConformanceTest;
import st.orm.tck.ContainerDataSource;
import st.orm.test.StormTest;

@StormTest(scripts = "/data.sql")
public class MariaDBSchemaValidatorConformanceTest extends AbstractSchemaValidatorConformanceTest {
    private static MariaDBContainer<?> container;

    public static synchronized DataSource dataSource() {
        if (container == null) {
            container = new MariaDBContainer<>("mariadb:11.8");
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
                "DATETIME", "TIMESTAMP NULL", "BINARY(16)", "VARBINARY(20)", "BLOB", "LONGBLOB", "UUID");
    }

    @Override
    protected List<String> jsonColumnTypes() {
        return List.of("JSON", "LONGTEXT");
    }

    @Override
    protected Map<String, Set<String>> uncheckedTypes() {
        // The driver reports JSON as a long text. An enum type is a text to validation, whatever its constants are, and a
        // year is no small number.
        return Map.of("JSON", Set.of("Text", "Named", "Code", "CodeText"), "YEAR", Set.of("Tiny", "Numbered"),
                "ENUM('OPEN','CLOSED')", Set.of("Document"), "SET('OPEN','CLOSED')", Set.of("Document"));
    }

    @Override
    protected String typeProbeDdl() {
        return "CREATE TABLE type_probe (id INTEGER NOT NULL PRIMARY KEY, birth_date DATE NOT NULL, created_at TIMESTAMP(6) NOT NULL, opened_at DATETIME(6) NOT NULL, "
                + "active BOOLEAN NOT NULL, amount DECIMAL(10, 2) NOT NULL, ratio DOUBLE NOT NULL, content BLOB NOT NULL, code UUID NOT NULL)";
    }

    @Override
    protected boolean indexesForeignKeys() {
        return true;
    }

    @Override
    protected String generatedColumnProbeDdl() {
        return "CREATE TABLE generated_probe (id INTEGER NOT NULL PRIMARY KEY, name VARCHAR(50) NOT NULL, name_folded VARCHAR(50) AS (LOWER(name)) STORED)";
    }
}
