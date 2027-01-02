package st.orm.spi.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.GenerationStrategy.NONE;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import st.orm.Data;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.Json;
import st.orm.Metamodel;
import st.orm.Operator;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.Projection;
import st.orm.ProjectionQuery;
import st.orm.StormConfig;
import st.orm.core.spi.Providers;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.impl.DatabaseSchema;
import st.orm.core.template.impl.SchemaValidationError;
import st.orm.core.template.impl.SchemaValidationError.ErrorKind;
import st.orm.core.template.impl.SchemaValidator;
import st.orm.tck.AbstractSchemaValidatorConformanceTest;
import st.orm.tck.ContainerDataSource;
import st.orm.test.StormTest;

@StormTest(scripts = "/data.sql")
public class PostgreSQLSchemaValidatorConformanceTest extends AbstractSchemaValidatorConformanceTest {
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

    @Override
    protected List<String> columnTypes() {
        return List.of("boolean", "smallint", "integer", "bigint", "real", "float8", "numeric(9,2)", "numeric(9)",
                "money", "char(4)", "char(36)", "varchar(40)", "text", "citext", "person_name", "price",
                "order_status", "json", "jsonb", "xml", "uuid", "date", "time", "timetz", "timestamp",
                "timestamptz", "interval", "bytea", "bit(1)", "inet");
    }

    @Override
    protected boolean comparesJson() {
        return true;
    }

    @Override
    protected List<String> jsonColumnTypes() {
        return List.of("jsonb", "json", "text");
    }

    @Override
    protected List<String> columnTypeDdl() {
        return List.of("CREATE EXTENSION IF NOT EXISTS citext",
                "CREATE DOMAIN person_name AS text",
                "CREATE DOMAIN price AS numeric(9,2)",
                "CREATE TYPE order_status AS ENUM ('OPEN', 'CLOSED')");
    }

    @Override
    protected String typeProbeDdl() {
        return "CREATE TABLE type_probe (id INTEGER NOT NULL PRIMARY KEY, birth_date DATE NOT NULL, created_at TIMESTAMPTZ NOT NULL, opened_at TIMESTAMP NOT NULL, "
                + "active BOOLEAN NOT NULL, amount NUMERIC(10, 2) NOT NULL, ratio DOUBLE PRECISION NOT NULL, content BYTEA NOT NULL, code UUID NOT NULL)";
    }

    @Override
    protected String expressionIndexDdl() {
        return "CREATE UNIQUE INDEX index_probe_lower ON index_probe ((lower(a)))";
    }

    @Test
    public void testAPartialIndexIsMarked() throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE index_partial (id INTEGER NOT NULL PRIMARY KEY, a VARCHAR(50), c INTEGER)");
            try {
                statement.execute("CREATE INDEX index_partial_a ON index_partial (a) WHERE c > 0");
                var schema = readSchema(connection);
                var partial = schema.getIndexes("index_partial").stream()
                        .filter(index -> index.indexName().equals("index_partial_a"))
                        .toList();
                assertEquals(1, partial.size(), () -> schema.getIndexes("index_partial").toString());
                assertTrue(partial.getFirst().partial());
            } finally {
                statement.execute("DROP TABLE index_partial");
            }
        }
    }

    /** The database accepts the query, but not a read of the {@code id} that it returns twice. */
    @ProjectionQuery("SELECT o.id, p.id, p.name FROM owner o JOIN pet p ON p.owner_id = o.id")
    public record OwnerPet(@PK Integer id, @Nullable String name) implements Projection<Integer> {}

    @Test
    public void testAColumnTheProjectionQueryReturnsTwiceIsReported() {
        var errors = SchemaValidator.of(dataSource).validate(List.of(OwnerPet.class));
        assertEquals(1, errors.size(), errors::toString);
        assertEquals(ErrorKind.COLUMN_NOT_FOUND, errors.getFirst().kind());
        assertTrue(errors.getFirst().message().startsWith("Column 'id' cannot be selected from the query: "), errors::toString);
        assertTrue(errors.getFirst().message().contains("ambiguous"), errors::toString);
        var query = ORMTemplate.of(dataSource).projection(OwnerPet.class).select();
        assertThrows(PersistenceException.class, query::getResultList);
    }

    /** A query that returns two columns with one name, which no field maps. */
    @ProjectionQuery("SELECT p.id, p.name, o.city AS spare, o.city AS spare FROM owner o JOIN pet p ON p.owner_id = o.id")
    public record PetWithSpares(@PK Integer id, String name) implements Projection<Integer> {}

    @Test
    public void testAColumnThatNoFieldMapsMayBeReturnedTwice() {
        assertEquals(List.of(), SchemaValidator.of(dataSource).validate(List.of(PetWithSpares.class)));
        assertFalse(ORMTemplate.of(dataSource).projection(PetWithSpares.class).select().getResultList().isEmpty());
    }

    /** A query without a column {@code count}: the database takes the name for a function of the row. */
    @ProjectionQuery("SELECT id, first_name FROM owner")
    public record OwnerCount(@PK Integer id, long count) implements Projection<Integer> {}

    @Test
    public void testAColumnThatIsTakenForAFunctionIsReported() {
        var errors = SchemaValidator.of(dataSource).validate(List.of(OwnerCount.class));
        assertEquals(List.of(ErrorKind.QUERY_INVALID), errors.stream().map(SchemaValidationError::kind).toList(), errors::toString);
        var query = ORMTemplate.of(dataSource).projection(OwnerCount.class).select();
        assertThrows(PersistenceException.class, query::getResultList);
    }

    /** The month is a timestamp, as {@code DATE_TRUNC} returns one for a date as well. */
    @ProjectionQuery("""
            SELECT MIN(id) AS id, DATE_TRUNC('month', birth_date) AS month_start, COUNT(*) AS pet_count
            FROM pet
            GROUP BY DATE_TRUNC('month', birth_date)
            """)
    public record PetMonth(@PK Integer id, @Nullable LocalDate monthStart, long petCount) implements Projection<Integer> {}

    @Test
    public void testAMonthIsReadAsADate() {
        assertEquals(List.of(), SchemaValidator.of(dataSource).validate(List.of(PetMonth.class)));
        var months = ORMTemplate.of(dataSource).projection(PetMonth.class).select().getResultList();
        assertFalse(months.isEmpty());
        assertTrue(months.stream().map(PetMonth::monthStart).filter(Objects::nonNull)
                .allMatch(month -> month.getDayOfMonth() == 1), months::toString);
    }

    /** A table with a text that ignores case, and with a domain. */
    @DbTable("contact")
    public record Contact(@PK(generation = NONE) Integer id, String email, String phone) implements Entity<Integer> {}

    /** The same table, with a field that cannot hold a text. */
    @DbTable("contact")
    public record ContactMismatch(@PK(generation = NONE) Integer id, Integer email) implements Data {}

    @Test
    public void testATextThatIgnoresCaseAndADomainPass() throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE EXTENSION citext");
            statement.execute("CREATE DOMAIN phone_number AS VARCHAR(20) CHECK (VALUE ~ '^[0-9]+$')");
            statement.execute("CREATE TABLE contact (id INTEGER NOT NULL PRIMARY KEY, email CITEXT NOT NULL, phone phone_number NOT NULL)");
            try {
                assertEquals(List.of(), SchemaValidator.of(dataSource).validate(List.of(Contact.class)));
                assertTrue(SchemaValidator.of(dataSource).validate(List.of(ContactMismatch.class)).stream()
                        .anyMatch(error -> error.kind() == ErrorKind.TYPE_INCOMPATIBLE));
                var contacts = ORMTemplate.of(dataSource).entity(Contact.class);
                contacts.insert(new Contact(1, "Betty@example.com", "6085551749"));
                assertEquals("Betty@example.com", contacts.getById(1).email());
                assertEquals("6085551749", contacts.getById(1).phone());
            } finally {
                statement.execute("DROP TABLE contact");
                statement.execute("DROP DOMAIN phone_number");
                statement.execute("DROP EXTENSION citext");
            }
        }
    }

    @DbTable("json_probe")
    public record JsonProbe(@PK(generation = NONE) Integer id, @Json Map<String, String> document,
                            @Json Map<String, String> source, @Json Map<String, String> note) implements Entity<Integer> {}

    /** The same table, with a text for the columns that hold JSON. */
    @DbTable("json_probe")
    public record JsonProbeText(@PK(generation = NONE) Integer id, String document, String source, String note)
            implements Entity<Integer> {}

    @Test
    public void testAJsonFieldFitsAJsonColumn() throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE json_probe (id INTEGER NOT NULL PRIMARY KEY, document JSONB NOT NULL, source JSON NOT NULL, note TEXT NOT NULL)");
            try {
                assertEquals(List.of(), SchemaValidator.of(dataSource).validate(List.of(JsonProbe.class)));
                var probes = ORMTemplate.of(dataSource).entity(JsonProbe.class);
                var probe = new JsonProbe(1, Map.of("city", "Madison"), Map.of("city", "Monona"), Map.of("city", "Waunakee"));
                probes.insert(probe);
                assertEquals(probe, probes.getById(1));
                assertEquals(List.of(probe), probes.select()
                        .where(Metamodel.<JsonProbe, Map<String, String>>of(JsonProbe.class, "document"), Operator.EQUALS, probe.document())
                        .getResultList());
                // The database takes no text for a JSON type.
                assertEquals(List.of("document", "source"), SchemaValidator.of(dataSource).validate(List.of(JsonProbeText.class)).stream()
                        .filter(error -> error.kind() == ErrorKind.TYPE_INCOMPATIBLE)
                        .map(error -> error.message().substring("Column '".length(), error.message().indexOf("' in")))
                        .toList());
            } finally {
                statement.execute("DROP TABLE json_probe");
            }
        }
    }

    // Private, so validation at startup leaves it to this test.
    @DbTable("partitioned_visit")
    private record PartitionedVisit(@PK Integer id, Vet vet, @Nullable String description) implements Entity<Integer> {}

    @Test
    public void testAPartitionedTableIsValidatedAsATable() throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE partitioned_visit (id INTEGER NOT NULL PRIMARY KEY, "
                    + "vet_id INTEGER NOT NULL REFERENCES vet (id), description VARCHAR(255)) PARTITION BY HASH (id)");
            statement.execute("CREATE TABLE partitioned_visit_0 PARTITION OF partitioned_visit "
                    + "FOR VALUES WITH (MODULUS 2, REMAINDER 0)");
            statement.execute("CREATE TABLE partitioned_visit_1 PARTITION OF partitioned_visit "
                    + "FOR VALUES WITH (MODULUS 2, REMAINDER 1)");
            try {
                var errors = SchemaValidator.of(dataSource).validate(List.of(PartitionedVisit.class));
                assertTrue(errors.isEmpty(), () -> "Expected no errors but got: " + errors);
                var schema = readSchema(connection);
                assertEquals(1, schema.getPrimaryKeys("partitioned_visit").size());
                assertEquals(1, schema.getForeignKeys("partitioned_visit").size());
                assertFalse(schema.getIndexes("partitioned_visit").isEmpty());
                // The partitions are tables of their own as well.
                assertTrue(schema.tableExists("partitioned_visit_0"));
            } finally {
                statement.execute("DROP TABLE partitioned_visit");
            }
        }
    }

    /**
     * The database keeps the name of a foreign key unique per table, and has a foreign key to a partitioned table once
     * more for each of its partitions. Each one is read once, with the table that it refers to.
     */
    @Test
    public void testAForeignKeyIsReadOnceWithTheTableItRefersTo() throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA fk_archive");
            statement.execute("CREATE TABLE fk_region (code INTEGER PRIMARY KEY, parent_code INTEGER, year INTEGER NOT NULL, "
                    + "CONSTRAINT parent_code_fk FOREIGN KEY (parent_code) REFERENCES vet (id))");
            statement.execute("CREATE TABLE fk_city (code INTEGER, parent_code INTEGER, year INTEGER, PRIMARY KEY (code, year), "
                    + "CONSTRAINT parent_code_fk FOREIGN KEY (parent_code) REFERENCES fk_region (code)) PARTITION BY LIST (year)");
            statement.execute("CREATE TABLE fk_city_2027 PARTITION OF fk_city FOR VALUES IN (2027) PARTITION BY LIST (code)");
            statement.execute("CREATE TABLE fk_archive.fk_city_2027_1 PARTITION OF fk_city_2027 FOR VALUES IN (1)");
            statement.execute("CREATE TABLE fk_street (id INTEGER PRIMARY KEY, city_code INTEGER, city_year INTEGER, "
                    + "CONSTRAINT city_fk FOREIGN KEY (city_code, city_year) REFERENCES fk_city (code, year))");
            try {
                var schema = readSchema(connection);
                assertEquals(List.of("parent_code_fk parent_code vet.id"), foreignKeys(schema, "fk_region"));
                assertEquals(List.of("parent_code_fk parent_code fk_region.code"), foreignKeys(schema, "fk_city"));
                assertEquals(List.of("parent_code_fk parent_code fk_region.code"), foreignKeys(schema, "fk_city_2027"));
                assertEquals(List.of("city_fk city_code fk_city.code", "city_fk city_year fk_city.year"), foreignKeys(schema, "fk_street"));
                assertTrue(schema.isPartitionOf("fk_city_2027", "fk_city"));
                assertTrue(schema.isPartitionOf("FK_CITY_2027_1", "FK_CITY"));
                assertTrue(schema.isPartitionOf("fk_city_2027_1", "fk_city_2027"));
                assertFalse(schema.isPartitionOf("fk_city", "fk_city_2027"));
                assertFalse(schema.isPartitionOf("fk_city", "fk_region"));
            } finally {
                statement.execute("DROP TABLE fk_street, fk_city, fk_region");
                statement.execute("DROP SCHEMA fk_archive");
            }
        }
    }

    private static List<String> foreignKeys(DatabaseSchema schema, String table) {
        return schema.getForeignKeys(table).stream()
                .map(key -> "%s %s %s.%s".formatted(key.constraintName(), key.fkColumnName(), key.pkTableName(), key.pkColumnName()))
                .toList();
    }

    @DbTable("vet_name")
    public record VetName(@PK(constraint = false) Integer id, String firstName) implements Entity<Integer> {}

    @Test
    public void testAMaterializedViewIsValidatedAsAViewAndItsIndexIsRead() throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE MATERIALIZED VIEW vet_name AS SELECT id, first_name FROM vet");
            try {
                statement.execute("CREATE INDEX vet_name_first_name ON vet_name (first_name)");
                // A materialized view declares no column NOT NULL, so a non-null field passes as on a view.
                var errors = SchemaValidator.of(dataSource).validate(List.of(VetName.class));
                assertTrue(errors.isEmpty(), () -> "Expected no errors but got: " + errors);
                var schema = readSchema(connection);
                assertTrue(schema.isView("vet_name"));
                assertTrue(schema.getIndexes("vet_name").stream()
                        .anyMatch(index -> index.indexName().equals("vet_name_first_name")));
            } finally {
                statement.execute("DROP MATERIALIZED VIEW vet_name");
            }
        }
    }

    @Test
    public void testAForeignTableIsRead() throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE EXTENSION IF NOT EXISTS file_fdw");
            statement.execute("CREATE SERVER vet_files FOREIGN DATA WRAPPER file_fdw");
            statement.execute("CREATE FOREIGN TABLE vet_import (id INTEGER, first_name VARCHAR(255)) "
                    + "SERVER vet_files OPTIONS (filename '/dev/null', format 'csv')");
            try {
                var schema = readSchema(connection);
                assertTrue(schema.tableExists("vet_import"));
                assertTrue(schema.getColumn("vet_import", "first_name").isPresent());
                // Not a plain table and no index found on it: no index can be created on it, so the index catalog
                // leaves it out and no index is advised for it.
                assertFalse(schema.isBaseTable("vet_import"));
                assertTrue(schema.getIndexes("vet_import").isEmpty());
            } finally {
                statement.execute("DROP FOREIGN TABLE vet_import");
                statement.execute("DROP SERVER vet_files");
            }
        }
    }

    public enum OrderState { OPEN, CLOSED }

    @DbTable("order_probe")
    public record OrderProbe(@PK(generation = NONE) Integer id, OrderState state, boolean paid) implements Entity<Integer> {}

    @DbTable("order_probe")
    public record OrderStateView(@PK Integer id, OrderState state) implements Projection<Integer> {}

    /**
     * An enum of the database is not compared with a text, unless the driver leaves the type of a text to the database.
     */
    @Test
    public void testAnEnumOfTheDatabaseTakesATextWithoutAType() throws SQLException {
        var untyped = ContainerDataSource.of(container.getJdbcUrl() + "&stringtype=unspecified",
                container.getUsername(), container.getPassword());
        var typed = ContainerDataSource.of(container.getJdbcUrl(), container.getUsername(), container.getPassword());
        try (var connection = typed.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TYPE order_state AS ENUM ('OPEN', 'CLOSED')");
            statement.execute("CREATE TABLE order_probe (id INTEGER PRIMARY KEY, state order_state NOT NULL, paid SMALLINT NOT NULL)");
            try {
                assertEquals(List.of(
                                "TYPE_INCOMPATIBLE Column 'state' in table 'order_probe': the database does not compare SQL type 'order_state' (12) with a value of Java type 'OrderState' (stored by its name).",
                                "TYPE_INCOMPATIBLE Column 'paid' in table 'order_probe': the database does not compare SQL type 'int2' (5) with a value of Java type 'boolean'."),
                        describe(typed, OrderProbe.class));
                // The column can be read, and no insert or update writes it.
                assertEquals(List.of("TYPE_NARROWING Column 'state' in table 'order_probe': the database does not compare SQL type 'order_state' (12) with a value of Java type 'OrderState' (stored by its name)."),
                        describe(typed, OrderStateView.class));

                statement.execute("ALTER TABLE order_probe ALTER COLUMN paid TYPE BOOLEAN USING paid <> 0");
                assertEquals(List.of(), describe(untyped, OrderProbe.class));
                var orders = ORMTemplate.of(untyped).entity(OrderProbe.class);
                orders.insert(new OrderProbe(1, OrderState.CLOSED, true));
                assertEquals(OrderState.CLOSED, orders.getById(1).state());
                assertEquals(1, orders.select()
                        .where(Metamodel.<OrderProbe, OrderState>of(OrderProbe.class, "state"), Operator.EQUALS, OrderState.CLOSED)
                        .getResultList().size());
            } finally {
                statement.execute("DROP TABLE order_probe");
                statement.execute("DROP TYPE order_state");
            }
        }
    }

    private static List<String> describe(DataSource dataSource, Class<? extends Data> type) {
        return SchemaValidator.of(dataSource).validate(List.of(type)).stream()
                .map(error -> error.kind() + " " + error.message())
                .toList();
    }

    private static DatabaseSchema readSchema(Connection connection) throws SQLException {
        var dialect = Providers.getSqlDialect(connection, StormConfig.defaults());
        return DatabaseSchema.read(connection, connection.getCatalog(), connection.getSchema(),
                DatabaseSchema.Discovery.of(dialect));
    }

    @Override
    protected String generatedColumnProbeDdl() {
        return "CREATE TABLE generated_probe (id INTEGER NOT NULL PRIMARY KEY, name VARCHAR(50) NOT NULL, name_folded VARCHAR(50) GENERATED ALWAYS AS (LOWER(name)) STORED NOT NULL)";
    }
}
