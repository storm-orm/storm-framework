package st.orm.spi.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static st.orm.GenerationStrategy.NONE;

import java.sql.SQLException;
import java.util.List;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.testcontainers.containers.PostgreSQLContainer;
import st.orm.DbColumn;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.IntegrityViolation;
import st.orm.IntegrityViolationException;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.Ref;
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

    /** A row in a partitioned table, which refers to a parent and to another row of its own table. */
    @DbTable("iv_order")
    public record Order(@PK(generation = NONE) OrderPk id, @FK Ref<Parent> parent,
                        @Nullable @DbColumn("previous_id") Integer previousId) implements Entity<OrderPk> {}

    public record OrderPk(Integer id, Integer year) {}

    /**
     * PostgreSQL reports the partition for a row of a partitioned table, and a foreign key to a partitioned table under
     * a name of its own for each partition.
     */
    @Test
    public void aRowOfAPartitionedTableIsReportedAsOneOfItsTable() throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE iv_order (id INTEGER NOT NULL, year INTEGER NOT NULL, parent_id INTEGER NOT NULL, "
                    + "previous_id INTEGER, CONSTRAINT iv_order_pk PRIMARY KEY (id, year), "
                    + "CONSTRAINT iv_order_previous_uk UNIQUE (previous_id, year), "
                    + "CONSTRAINT iv_order_parent_fk FOREIGN KEY (parent_id) REFERENCES " + PARENT_TABLE + " (id), "
                    + "CONSTRAINT iv_order_previous_fk FOREIGN KEY (previous_id, year) REFERENCES iv_order (id, year)) "
                    + "PARTITION BY LIST (year)");
            statement.execute("CREATE TABLE iv_order_2027 PARTITION OF iv_order FOR VALUES IN (2027)");
            // An attached partition keeps the names that its constraints had.
            statement.execute("CREATE TABLE iv_order_2028 (id INTEGER NOT NULL, year INTEGER NOT NULL, parent_id INTEGER NOT NULL, "
                    + "previous_id INTEGER, CONSTRAINT iv_order_2028_pk PRIMARY KEY (id, year), "
                    + "CONSTRAINT iv_order_2028_previous_uk UNIQUE (previous_id, year), "
                    + "CONSTRAINT iv_order_2028_parent_fk FOREIGN KEY (parent_id) REFERENCES " + PARENT_TABLE + " (id))");
            statement.execute("ALTER TABLE iv_order ATTACH PARTITION iv_order_2028 FOR VALUES IN (2028)");
            statement.execute("CREATE TABLE iv_order_line (id INTEGER PRIMARY KEY, previous_id INTEGER, year INTEGER, "
                    + "CONSTRAINT iv_order_line_fk FOREIGN KEY (previous_id, year) REFERENCES iv_order (previous_id, year))");
        }
        try {
            orm.loadSchema(type -> false);
            orm.entity(Parent.class).insert(new Parent(1, "A", null));
            var orders = orm.entity(Order.class);
            var parent = orm.ref(Parent.class, 1);
            var order = new OrderPk(1, 2027);
            orders.insert(new Order(order, parent, 1));
            var missingParent = new Order(order, orm.ref(Parent.class, 99), 1);
            for (Executable write : List.<Executable>of(() -> orders.update(missingParent),
                    () -> orders.update(List.of(missingParent)), () -> orders.upsert(missingParent),
                    () -> orders.insert(new Order(new OrderPk(2, 2027), missingParent.parent(), null)))) {
                var violation = violation(IntegrityViolation.ForeignKey.class, write);
                assertEquals("iv_order_parent_fk", violation.constraint());
                assertEquals("iv_order_2027", violation.table());
                assertEquals(List.of("parent"), violation.fields().stream().map(Metamodel::fieldPath).toList());
            }
            var attached = new OrderPk(1, 2028);
            orders.insert(new Order(attached, parent, 1));
            for (Executable write : List.<Executable>of(
                    () -> orders.update(new Order(attached, missingParent.parent(), 1)),
                    () -> orders.upsert(new Order(attached, missingParent.parent(), 1)),
                    () -> orders.insert(new Order(new OrderPk(2, 2028), missingParent.parent(), null)))) {
                var violation = violation(IntegrityViolation.ForeignKey.class, write);
                assertEquals("iv_order_2028_parent_fk", violation.constraint());
                assertEquals("iv_order_2028", violation.table());
                assertEquals(List.of("parent"), violation.fields().stream().map(Metamodel::fieldPath).toList());
            }
            var duplicate = violation(IntegrityViolation.Unique.class, () -> orders.insert(new Order(new OrderPk(2, 2028), parent, 1)));
            assertEquals("iv_order_2028", duplicate.table());
            assertEquals(List.of("previousId", "id"), duplicate.fields().stream().map(Metamodel::fieldPath).toList());
            // The foreign key to its own table: the row refers to a missing one.
            var missingPrevious = violation(IntegrityViolation.ForeignKey.class, () -> orders.update(new Order(order, parent, 99)));
            assertEquals("iv_order_previous_fk", missingPrevious.constraint());
            // A line refers to the row.
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                statement.execute("INSERT INTO iv_order_line VALUES (1, 1, 2027)");
            }
            var changed = new Order(order, parent, null);
            for (Executable write : List.<Executable>of(() -> orders.update(changed), () -> orders.upsert(changed))) {
                assertEquals("iv_order_line", violation(IntegrityViolation.Referenced.class, write).table());
            }
        } finally {
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                statement.execute("DROP TABLE iv_order_line, iv_order");
            }
        }
    }

    /** A row that refers to a parent by its code, and has a code that other rows refer to. */
    @DbTable("iv_region")
    public record Region(@PK(generation = NONE) Integer id, String code, @DbColumn("parent_code") String parentCode)
            implements Entity<Integer> {}

    /**
     * A table can refer to the row by a foreign key that has the name and the column of the one that the row holds.
     */
    @Test
    public void aTableWithTheSameForeignKeyRefersToTheRow() throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE iv_region (id INTEGER PRIMARY KEY, code VARCHAR(5) NOT NULL UNIQUE, parent_code VARCHAR(5) NOT NULL, "
                    + "CONSTRAINT iv_parent_code_fk FOREIGN KEY (parent_code) REFERENCES " + PARENT_TABLE + " (code))");
            statement.execute("CREATE TABLE iv_city (id INTEGER PRIMARY KEY, parent_code VARCHAR(5) NOT NULL, "
                    + "CONSTRAINT iv_parent_code_fk FOREIGN KEY (parent_code) REFERENCES iv_region (code))");
        }
        try {
            orm.loadSchema(type -> false);
            orm.entity(Parent.class).insert(new Parent(1, "A", null));
            var regions = orm.entity(Region.class);
            regions.insert(new Region(1, "R", "A"));
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                statement.execute("INSERT INTO iv_city VALUES (1, 'R')");
            }
            var changed = new Region(1, "S", "A");
            for (Executable write : List.<Executable>of(() -> regions.update(changed), () -> regions.upsert(changed),
                    () -> regions.removeById(1))) {
                assertEquals("iv_city", violation(IntegrityViolation.Referenced.class, write).table());
            }
            var missing = violation(IntegrityViolation.ForeignKey.class, () -> regions.update(new Region(1, "R", "B")));
            assertEquals("iv_region", missing.table());
            assertEquals(List.of("parentCode"), missing.fields().stream().map(Metamodel::fieldPath).toList());
        } finally {
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                statement.execute("DROP TABLE iv_city, iv_region");
            }
        }
    }

    private static <V extends IntegrityViolation> V violation(Class<V> kind, Executable write) {
        return assertInstanceOf(kind, assertThrows(IntegrityViolationException.class, write).violations().getFirst());
    }
}
