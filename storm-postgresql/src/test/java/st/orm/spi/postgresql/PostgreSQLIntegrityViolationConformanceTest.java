package st.orm.spi.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.SQLException;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import st.orm.IntegrityViolation;
import st.orm.IntegrityViolationException;
import st.orm.tck.AbstractIntegrityViolationConformanceTest;
import st.orm.tck.ContainerDataSource;
import st.orm.test.StormTest;

/**
 * Runs the integrity violation conformance suite against PostgreSQL. The suite commits, so it runs without the
 * per-test rollback.
 */
@StormTest(rollback = false)
public class PostgreSQLIntegrityViolationConformanceTest extends AbstractIntegrityViolationConformanceTest {
    private static PostgreSQLContainer<?> container;

    public static synchronized DataSource dataSource() {
        if (container == null) {
            container = new PostgreSQLContainer<>("postgres:17");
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

    /**
     * PostgreSQL reports a value too long for its column without the column.
     */
    @Override
    protected boolean namesColumnOfLengthViolation() {
        return false;
    }

    /**
     * PostgreSQL checks a deferred foreign key at commit.
     */
    @Override
    protected String deferredForeignKeyDdl() {
        return "CREATE TABLE " + DEFERRED_TABLE + " (id INTEGER NOT NULL, parent_id INTEGER NOT NULL, "
                + "CONSTRAINT iv_deferred_pk PRIMARY KEY (id), "
                + "CONSTRAINT iv_deferred_parent_fk FOREIGN KEY (parent_id) REFERENCES " + PARENT_TABLE + " (id) "
                + "DEFERRABLE INITIALLY DEFERRED)";
    }

    /**
     * PostgreSQL keeps the name of a constraint unique per table, so several tables can refer to a row by a foreign key
     * of the same name. The error names the one that does.
     */
    @Test
    public void theReferencingTableIsTheOneTheDatabaseNames() throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE iv_address (id INTEGER PRIMARY KEY, parent_id INTEGER, "
                    + "CONSTRAINT iv_child_parent_fk FOREIGN KEY (parent_id) REFERENCES " + PARENT_TABLE + " (id))");
        }
        try {
            orm.loadSchema(type -> false);
            orm.entity(Parent.class).insert(new Parent(1, "A", null));
            orm.entity(Child.class).insert(new Child(1, orm.ref(Parent.class, 1)));
            var thrown = assertThrows(IntegrityViolationException.class, () -> orm.entity(Parent.class).removeById(1));
            var violation = assertInstanceOf(IntegrityViolation.Referenced.class, thrown.violations().getFirst());
            assertEquals(CHILD_TABLE, violation.table());
        } finally {
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                statement.execute("DROP TABLE iv_address");
            }
        }
    }
}
