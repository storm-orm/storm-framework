package st.orm.spi.oracle;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.GenerationStrategy.NONE;

import java.sql.SQLException;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.oracle.OracleContainer;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.PK;
import st.orm.core.template.ORMTemplate;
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
    protected String typeProbeDdl() {
        return "CREATE TABLE type_probe (id NUMBER(10) NOT NULL PRIMARY KEY, birth_date DATE NOT NULL, created_at TIMESTAMP WITH TIME ZONE NOT NULL, opened_at TIMESTAMP NOT NULL, "
                + "active NUMBER(1) NOT NULL, amount NUMBER(10, 2) NOT NULL, ratio BINARY_DOUBLE NOT NULL, content BLOB NOT NULL, code RAW(16) NOT NULL)";
    }

    @Override
    protected String expressionIndexDdl() {
        return "CREATE UNIQUE INDEX index_probe_lower ON index_probe (LOWER(a))";
    }

    @Override
    protected String generatedColumnProbeDdl() {
        return "CREATE TABLE generated_probe (id NUMBER(10) NOT NULL PRIMARY KEY, name VARCHAR2(50) NOT NULL, name_folded VARCHAR2(50) GENERATED ALWAYS AS (LOWER(name)) VIRTUAL NOT NULL)";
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
}
