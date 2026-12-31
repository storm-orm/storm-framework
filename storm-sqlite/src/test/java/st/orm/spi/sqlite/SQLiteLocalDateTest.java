/*
 * Copyright 2024 - 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package st.orm.spi.sqlite;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.SQLException;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.PK;
import st.orm.core.template.ORMTemplate;

/**
 * Reads a {@link LocalDate} from a SQLite {@code DATE} column, which holds what was written to it: the milliseconds
 * the driver writes for a date, or the text of a date literal.
 */
class SQLiteLocalDateTest {

    @DbTable("calendar_day")
    public record CalendarDay(@PK Integer id, LocalDate date) implements Entity<Integer> {}

    private static final LocalDate DATE = LocalDate.of(2024, 2, 29);

    private ORMTemplate orm;

    @BeforeEach
    void setUp() throws SQLException {
        var dataSource = new DriverManagerDataSource("jdbc:sqlite:target/local_date.db");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS calendar_day");
            statement.execute("CREATE TABLE calendar_day (id INTEGER PRIMARY KEY AUTOINCREMENT, date DATE NOT NULL)");
        }
        orm = ORMTemplate.of(dataSource);
    }

    @Test
    void readsADateItWrote() {
        var days = orm.entity(CalendarDay.class);
        assertEquals(DATE, days.insertAndFetch(new CalendarDay(null, DATE)).date());
    }

    @Test
    void readsADateStoredAsText() {
        orm.query("INSERT INTO calendar_day (date) VALUES ('2024-02-29')").executeUpdate();
        assertEquals(DATE, orm.entity(CalendarDay.class).select().getSingleResult().date());
    }

    @Test
    void readsAComputedDate() {
        var days = orm.entity(CalendarDay.class);
        days.insert(new CalendarDay(null, DATE));
        assertEquals(DATE, orm.query("SELECT MIN(date) FROM calendar_day").getSingleResult(LocalDate.class));
    }

    @Test
    void readsAComputedDateStoredAsText() {
        orm.query("INSERT INTO calendar_day (date) VALUES ('2024-02-29')").executeUpdate();
        assertEquals(DATE, orm.query("SELECT MIN(date) FROM calendar_day").getSingleResult(LocalDate.class));
    }
}
