package st.orm.spi.h2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static st.orm.GenerationStrategy.NONE;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.PK;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.impl.SchemaValidationError;
import st.orm.core.template.impl.SchemaValidationError.ErrorKind;
import st.orm.core.template.impl.SchemaValidator;
import st.orm.tck.AbstractSchemaValidatorConformanceTest;
import st.orm.test.StormTest;

@StormTest(scripts = "/data.sql")
public class H2SchemaValidatorConformanceTest extends AbstractSchemaValidatorConformanceTest {
    @Override
    protected List<String> columnTypes() {
        return List.of("BOOLEAN", "TINYINT", "SMALLINT", "INTEGER", "BIGINT", "REAL", "DOUBLE PRECISION",
                "DECFLOAT", "DECIMAL(9,2)", "DECIMAL(9)", "CHAR(4)", "CHAR(36)", "VARCHAR(40)",
                "VARCHAR_IGNORECASE(40)", "CLOB", "ENUM('OPEN','CLOSED')", "JSON", "UUID", "DATE", "TIME",
                "TIME WITH TIME ZONE", "TIMESTAMP", "TIMESTAMP WITH TIME ZONE", "BINARY(16)", "VARBINARY(20)",
                "BLOB");
    }

    @Override
    protected Map<String, Set<String>> uncheckedTypes() {
        // An enum type is a text to validation, whatever its constants are.
        return Map.of("ENUM('OPEN','CLOSED')", Set.of("Document"));
    }

    @Override
    protected List<String> jsonColumnTypes() {
        return List.of("CLOB", "VARCHAR(60000)");
    }

    @Override
    protected String typeProbeDdl() {
        return "CREATE TABLE type_probe (id INTEGER NOT NULL PRIMARY KEY, birth_date DATE NOT NULL, created_at TIMESTAMP NOT NULL, opened_at TIMESTAMP NOT NULL, "
                + "active BOOLEAN NOT NULL, amount DECIMAL(10, 2) NOT NULL, ratio DOUBLE PRECISION NOT NULL, content BLOB NOT NULL, code UUID NOT NULL)";
    }

    @Override
    protected boolean indexesForeignKeys() {
        return true;
    }

    @Override
    protected String generatedColumnProbeDdl() {
        return "CREATE TABLE generated_probe (id INTEGER NOT NULL PRIMARY KEY, name VARCHAR(50) NOT NULL, name_folded VARCHAR(50) GENERATED ALWAYS AS (LOWER(name)) NOT NULL)";
    }

    public enum Size { SMALL, LARGE }

    /** A table with an enum of the database's own. */
    @DbTable("enum_probe")
    public record EnumProbe(@PK(generation = NONE) Integer id, Size size) implements Entity<Integer> {}

    /** The same table, with a field that cannot hold a text. */
    @DbTable("enum_probe")
    public record EnumProbeMismatch(@PK(generation = NONE) Integer id, Integer size) implements Entity<Integer> {}

    @Test
    public void testAnEnumIsAText() throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE enum_probe (id INTEGER NOT NULL PRIMARY KEY, size ENUM('SMALL', 'LARGE') NOT NULL)");
            try {
                assertEquals(List.of(), SchemaValidator.of(dataSource).validate(List.of(EnumProbe.class)));
                assertEquals(List.of(ErrorKind.TYPE_INCOMPATIBLE),
                        SchemaValidator.of(dataSource).validate(List.of(EnumProbeMismatch.class)).stream()
                                .map(SchemaValidationError::kind).toList());
                var probes = ORMTemplate.of(dataSource).entity(EnumProbe.class);
                probes.insert(new EnumProbe(1, Size.LARGE));
                assertEquals(Size.LARGE, probes.getById(1).size());
            } finally {
                statement.execute("DROP TABLE enum_probe");
            }
        }
    }
}
