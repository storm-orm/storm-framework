package st.orm.spi.sqlite;

import st.orm.tck.AbstractSchemaValidatorConformanceTest;
import st.orm.test.StormTest;

@StormTest(url = "jdbc:sqlite:target/conformance.db", scripts = "/data.sql")
public class SQLiteSchemaValidatorConformanceTest extends AbstractSchemaValidatorConformanceTest {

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
}
