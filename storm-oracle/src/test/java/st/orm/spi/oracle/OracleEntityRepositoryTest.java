package st.orm.spi.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.GenerationStrategy.SEQUENCE;
import static st.orm.core.template.SqlInterceptor.observe;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.PK;
import st.orm.Persist;
import st.orm.Version;
import st.orm.core.template.PreparedStatementTemplate;
import st.orm.tck.ContainerDataSource;
import st.orm.test.StormTest;

@Testcontainers
@StormTest(scripts = "/data.sql")
public class OracleEntityRepositoryTest {

    @SuppressWarnings("resource")
    @Container
    public static GenericContainer<?> oracleContainer = new GenericContainer<>("gvenzl/oracle-free:23")
            .withExposedPorts(1521)
            .withEnv("ORACLE_PASSWORD", "oracle")
            .withEnv("APP_USER", "test")
            .withEnv("APP_USER_PASSWORD", "test")
            .waitingFor(Wait.forLogMessage(".*DATABASE IS READY TO USE!.*\\n", 1))
            .withStartupTimeout(Duration.ofMinutes(1));

    public static DataSource dataSource() {
        String jdbcUrl = String.format("jdbc:oracle:thin:@//%s:%d/FREEPDB1",
                oracleContainer.getHost(), oracleContainer.getMappedPort(1521));
        return ContainerDataSource.of(jdbcUrl, "test", "test");
    }

    private DataSource dataSource;

    @BeforeEach
    void bindDataSource(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public record Vet(
            @PK Integer id,
            String firstName,
            String lastName
    ) implements Entity<Integer> {}

    public record Address(
            String address,
            String city
    ) {}

    public record Owner(
            @PK Integer id,
            String firstName,
            String lastName,
            Address address,
            @Nullable String telephone,
            @Version int version
    ) implements Entity<Integer> {}

    public record PetType(
            @PK Integer id,
            String name,
            @Nullable String description
    ) implements Entity<Integer> {}

    public record Specialty(
            @PK(generation = NONE) Integer id,
            String name
    ) implements Entity<Integer> {}

    public record VetSpecialtyPK(
            int vetId,
            int specialtyId
    ) {}

    public record VetSpecialty(
            @PK(generation = NONE) VetSpecialtyPK id,  // Implicitly @Inlined
            @Persist(insertable = false, updatable = false) @FK Vet vet,
            @Persist(insertable = false, updatable = false) @FK Specialty specialty) implements Entity<VetSpecialtyPK> {
        public VetSpecialty(VetSpecialtyPK pk) {
            //noinspection DataFlowIssue
            this(pk, null, null);
        }
    }

    @DbTable("pet")
    public record Pet(
            @PK(generation = SEQUENCE, sequence = "pet_id_seq") Integer id,
            String name,
            LocalDate birthDate,
            @FK PetType type,
            @Nullable @FK Owner owner
    ) implements Entity<Integer> {}

    @DbTable("pet")
    public record PetSequenceEmpty(
            @PK(generation = SEQUENCE) Integer id,
            String name,
            LocalDate birthDate,
            @FK PetType type,
            @Nullable @FK Owner owner
    ) implements Entity<Integer> {}

    @BeforeEach
    void setUpBranchTables() throws SQLException {
        try (Connection connection = dataSource.getConnection();
             var statement = connection.createStatement()) {
            executeSafe(statement, "DROP TABLE version_long_entity");
            statement.execute("""
                    CREATE TABLE version_long_entity (
                        id NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                        name VARCHAR2(255),
                        version NUMBER(19) DEFAULT 0
                    )""");
            statement.execute("INSERT INTO version_long_entity (name) VALUES ('Alice')");
            statement.execute("INSERT INTO version_long_entity (name) VALUES ('Bob')");

            executeSafe(statement, "DROP TABLE version_instant_entity");
            statement.execute("""
                    CREATE TABLE version_instant_entity (
                        id NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                        name VARCHAR2(255),
                        version TIMESTAMP DEFAULT SYSTIMESTAMP
                    )""");
            statement.execute("INSERT INTO version_instant_entity (name) VALUES ('Alice')");
            statement.execute("INSERT INTO version_instant_entity (name) VALUES ('Bob')");

            executeSafe(statement, "DROP TABLE non_autogen_entity");
            statement.execute("""
                    CREATE TABLE non_autogen_entity (
                        id NUMBER PRIMARY KEY,
                        name VARCHAR2(255),
                        version NUMBER DEFAULT 0
                    )""");
            statement.execute("INSERT INTO non_autogen_entity (id, name) VALUES (1, 'First')");
            statement.execute("INSERT INTO non_autogen_entity (id, name) VALUES (2, 'Second')");

            executeSafe(statement, "DROP SEQUENCE seq_entity_id_seq");
            executeSafe(statement, "DROP TABLE seq_entity");
            statement.execute("CREATE SEQUENCE seq_entity_id_seq START WITH 1 INCREMENT BY 1");
            statement.execute("""
                    CREATE TABLE seq_entity (
                        id NUMBER PRIMARY KEY,
                        name VARCHAR2(255)
                    )""");
            statement.execute("INSERT INTO seq_entity (id, name) VALUES (seq_entity_id_seq.NEXTVAL, 'Alpha')");
        }
    }

    private void executeSafe(java.sql.Statement statement, String sql) {
        try {
            statement.execute(sql);
        } catch (SQLException ignore) {
        }
    }

    @DbTable("version_long_entity")
    public record VersionLongEntity(
            @PK Integer id,
            String name,
            @Version long version
    ) implements Entity<Integer> {}

    @DbTable("version_instant_entity")
    public record VersionInstantEntity(
            @PK Integer id,
            String name,
            @Version @Nullable Instant version
    ) implements Entity<Integer> {}

    @DbTable("non_autogen_entity")
    public record NonAutoGenEntity(
            @PK(generation = NONE) Integer id,
            String name,
            @Version int version
    ) implements Entity<Integer> {}

    @DbTable("seq_entity")
    public record SeqEntity(
            @PK(generation = SEQUENCE, sequence = "seq_entity_id_seq") Integer id,
            String name
    ) implements Entity<Integer> {}

    @Test
    public void testUpsertNonAutoGenMerge() {
        var repo = PreparedStatementTemplate.ORM(dataSource).entity(NonAutoGenEntity.class);

        var first = new AtomicBoolean(false);
        observe(sql -> {
            if (!first.getAndSet(true)) {
                assertTrue(sql.statement().contains("MERGE INTO"));
                assertTrue(sql.versionAware());
            }
        }, () -> {
            repo.upsert(OracleEntityRepositoryTest_.NonAutoGenEntity_.builder().id(1).name("First Updated").version(0).build());
            var updated = repo.getById(1);
            assertEquals("First Updated", updated.name());
            assertEquals(1, updated.version());
        });
    }

    @Test
    public void testUpsertNonAutoGenMergeInsert() {
        var repo = PreparedStatementTemplate.ORM(dataSource).entity(NonAutoGenEntity.class);

        var first = new AtomicBoolean(false);
        observe(sql -> {
            if (!first.getAndSet(true)) {
                assertTrue(sql.statement().contains("MERGE INTO"));
            }
        }, () -> {
            repo.upsert(OracleEntityRepositoryTest_.NonAutoGenEntity_.builder().id(3).name("Third").version(0).build());
            var created = repo.getById(3);
            assertEquals("Third", created.name());
        });
    }

    // UUID support

    @DbTable("api_key")
    public record ApiKey(
            @PK(generation = NONE) UUID id,
            String name,
            @Nullable UUID externalReference
    ) implements Entity<UUID> {}

    private static final UUID DEFAULT_KEY_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");
    private static final UUID SECONDARY_KEY_ID = UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8");
    private static final UUID DEFAULT_KEY_EXTERNAL_REF = UUID.fromString("a0eebc99-9c0b-4ef8-bb6d-6bb9bd380a11");

}
