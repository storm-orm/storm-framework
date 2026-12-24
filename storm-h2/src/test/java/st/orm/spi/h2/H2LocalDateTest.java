package st.orm.spi.h2;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import st.orm.core.template.ORMTemplate;
import st.orm.test.StormTest;

/**
 * Reads a {@link LocalDate} from an H2 {@code DATE} column as the calendar date it holds.
 */
@StormTest(scripts = "/data.sql")
public class H2LocalDateTest {

    private ORMTemplate orm;

    @BeforeEach
    void bindDataSource(DataSource dataSource) {
        this.orm = ORMTemplate.of(dataSource);
    }

    private record Day(LocalDate value) {}

    @Test
    public void readsADateOfTheCommonEra() {
        assertEquals(LocalDate.of(2024, 2, 29), read("DATE '2024-02-29'"));
    }

    @Test
    public void readsADateBeforeTheGregorianCalendarAsStored() {
        // The calendar behind java.sql.Date is Julian before October 1582 and reads this day as February 20.
        assertEquals(LocalDate.of(1500, 3, 1), read("DATE '1500-03-01'"));
    }

    private LocalDate read(String expression) {
        return orm.query("SELECT " + expression).getSingleResult(Day.class).value();
    }
}
