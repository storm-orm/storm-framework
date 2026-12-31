package st.orm.spi.sqlite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import st.orm.DbTable;
import st.orm.PK;
import st.orm.Projection;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.impl.SchemaValidator;
import st.orm.tck.AbstractSchemaValidatorConformanceTest;
import st.orm.test.StormTest;

@StormTest(url = "jdbc:sqlite:target/conformance.db", scripts = "/data.sql")
public class SQLiteSchemaValidatorConformanceTest extends AbstractSchemaValidatorConformanceTest {

    @Override
    protected List<String> columnTypes() {
        return List.of("BOOLEAN", "TINYINT", "SMALLINT", "INTEGER", "BIGINT", "REAL", "DOUBLE", "FLOAT", "NUMERIC",
                "DECIMAL(9,2)", "CHAR(4)", "CHAR(36)", "VARCHAR(40)", "TEXT", "CLOB", "DATE", "TIME", "DATETIME",
                "TIMESTAMP", "BLOB");
    }

    @Override
    protected List<String> jsonColumnTypes() {
        return List.of("JSON", "TEXT");
    }

    @Override
    protected String typeProbeDdl() {
        return "CREATE TABLE type_probe (id INTEGER NOT NULL PRIMARY KEY, birth_date DATE NOT NULL, created_at TIMESTAMP NOT NULL, opened_at DATETIME NOT NULL, "
                + "active BOOLEAN NOT NULL, amount DECIMAL(10, 2) NOT NULL, ratio DOUBLE NOT NULL, content BLOB NOT NULL, code VARCHAR(36) NOT NULL)";
    }

    @Override
    protected boolean supportsSequences() {
        return false;
    }

    @Override
    protected String expressionIndexDdl() {
        return "CREATE UNIQUE INDEX index_probe_lower ON index_probe (lower(a))";
    }

    @Override
    protected String generatedColumnProbeDdl() {
        return "CREATE TABLE generated_probe (id INTEGER NOT NULL PRIMARY KEY, name TEXT NOT NULL, name_folded TEXT GENERATED ALWAYS AS (LOWER(name)) STORED NOT NULL)";
    }

    /** A view with a column that it computes, which has no type. */
    @DbTable("pet_view")
    public record PetView(@PK Integer id, String label, @Nullable LocalDate lastBirthDate) implements Projection<Integer> {}

    @Test
    public void testAComputedColumnOfAViewPasses() throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE VIEW pet_view AS SELECT id, UPPER(name) AS label, MAX(birth_date) AS last_birth_date FROM pet GROUP BY id, name");
            try {
                assertEquals(List.of(), SchemaValidator.of(dataSource).validate(List.of(PetView.class)));
                assertFalse(ORMTemplate.of(dataSource).projection(PetView.class).select().getResultList().isEmpty());
            } finally {
                statement.execute("DROP VIEW pet_view");
            }
        }
    }
}
