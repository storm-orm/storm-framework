package st.orm.spi.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import st.orm.core.template.ORMTemplate;
import st.orm.tck.ContainerDataSource;
import st.orm.test.StormTest;

/**
 * Reads a {@link LocalDate} from the column types PostgreSQL can take one from. The driver converts a {@code date}
 * column itself and refuses to for a {@code timestamptz} column, whose date depends on a time zone.
 */
@Testcontainers
@StormTest(scripts = "/data.sql")
public class PostgreSQLLocalDateTest {

    @SuppressWarnings("resource")
    @Container
    public static PostgreSQLContainer<?> postgresContainer = new PostgreSQLContainer<>("postgres:17")
            .withDatabaseName("test")
            .withUsername("test")
            .withPassword("test")
            .waitingFor(Wait.forListeningPort());

    public static DataSource dataSource() {
        return ContainerDataSource.of(postgresContainer.getJdbcUrl(), postgresContainer.getUsername(),
                postgresContainer.getPassword());
    }

    private ORMTemplate orm;

    @BeforeEach
    void bindDataSource(DataSource dataSource) {
        this.orm = ORMTemplate.of(dataSource);
    }

    private record Day(LocalDate value) {}

    @Test
    public void readsTheDateOfADateColumn() {
        assertEquals(LocalDate.of(2024, 2, 29), read("DATE '2024-02-29'"));
    }

    @Test
    public void readsADateBeforeTheCommonEraWithItsYear() {
        assertEquals(LocalDate.of(-43, 3, 15), read("DATE '0044-03-15 BC'"));
    }

    @Test
    public void readsInfinityAsTheBoundsOfLocalDate() {
        assertEquals(LocalDate.MAX, read("DATE 'infinity'"));
        assertEquals(LocalDate.MIN, read("DATE '-infinity'"));
    }

    @Test
    public void readsTheDateOfATimestampColumn() {
        assertEquals(LocalDate.of(2024, 2, 29), read("TIMESTAMP '2024-02-29 23:30:00'"));
    }

    @Test
    public void readsTheDateOfATimestampWithTimeZoneInTheZoneOfTheJvm() {
        LocalDate expected = OffsetDateTime.parse("2024-02-29T23:30:00Z")
                .atZoneSameInstant(ZoneId.systemDefault())
                .toLocalDate();
        assertEquals(expected, read("TIMESTAMPTZ '2024-02-29 23:30:00+00'"));
    }

    private LocalDate read(String expression) {
        return orm.query("SELECT " + expression).getSingleResult(Day.class).value();
    }
}
