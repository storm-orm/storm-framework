package st.orm.spi.mssqlserver;

import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.testcontainers.containers.MSSQLServerContainer;
import st.orm.tck.AbstractSchemaValidatorConformanceTest;
import st.orm.tck.ContainerDataSource;
import st.orm.test.StormTest;

@StormTest(scripts = "/data.sql")
public class MSSQLServerSchemaValidatorConformanceTest extends AbstractSchemaValidatorConformanceTest {
    private static MSSQLServerContainer<?> container;

    public static synchronized DataSource dataSource() {
        if (container == null) {
            container = new MSSQLServerContainer<>("mcr.microsoft.com/mssql/server:2019-latest")
                .acceptLicense();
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
        return List.of("BIT", "TINYINT", "SMALLINT", "INT", "BIGINT", "REAL", "FLOAT", "DECIMAL(9,2)", "DECIMAL(9)",
                "MONEY", "SMALLMONEY", "CHAR(4)", "CHAR(36)", "NCHAR(36)", "VARCHAR(40)", "NVARCHAR(40)",
                "NVARCHAR(MAX)", "TEXT", "NTEXT", "XML", "UNIQUEIDENTIFIER", "DATE", "TIME", "DATETIME",
                "SMALLDATETIME", "DATETIME2", "DATETIMEOFFSET", "BINARY(16)", "VARBINARY(20)", "VARBINARY(MAX)",
                "IMAGE");
    }

    @Override
    protected List<String> jsonColumnTypes() {
        return List.of("NVARCHAR(MAX)");
    }

    @Override
    protected Map<String, Set<String>> uncheckedTypes() {
        // SQL Server does not compare these long types, and returns a unique identifier in capitals.
        var longText = Set.of("Text", "Named", "Code", "CodeText", "Document");
        return Map.of("IMAGE", Set.of("Bytes", "CodeBytes"), "TEXT", longText, "NTEXT", longText, "XML", longText,
                "UNIQUEIDENTIFIER", Set.of("Text", "Named", "Document"));
    }

    @Override
    protected String typeProbeDdl() {
        return "CREATE TABLE type_probe (id INTEGER NOT NULL PRIMARY KEY, birth_date DATE NOT NULL, created_at DATETIMEOFFSET NOT NULL, opened_at DATETIME2 NOT NULL, "
                + "active BIT NOT NULL, amount DECIMAL(10, 2) NOT NULL, ratio FLOAT NOT NULL, content VARBINARY(MAX) NOT NULL, code UNIQUEIDENTIFIER NOT NULL)";
    }

    @Override
    protected boolean selectsConditions() {
        return false;
    }

    @Override
    protected String generatedColumnProbeDdl() {
        return "CREATE TABLE generated_probe (id INTEGER NOT NULL PRIMARY KEY, name VARCHAR(50) NOT NULL, name_folded AS (LOWER(name)) PERSISTED NOT NULL)";
    }
}
