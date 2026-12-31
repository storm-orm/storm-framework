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
package st.orm.spi.h2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.h2.jdbcx.JdbcConnectionPool;
import org.junit.jupiter.api.Test;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.GenerationStrategy;
import st.orm.PK;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.impl.SchemaValidationError;
import st.orm.core.template.impl.SchemaValidationError.ErrorKind;
import st.orm.core.template.impl.SchemaValidator;

/**
 * Verifies that schema validation refuses a point in time in a column with a time zone exactly where the database
 * returns another value than was written.
 */
class H2TimeZoneTest {

    private static final Moment MOMENT = new Moment(1, Instant.parse("2024-07-15T10:05:00Z"));

    @DbTable("moment")
    record Moment(@PK(generation = GenerationStrategy.NONE) Integer id, Instant at) implements Entity<Integer> {}

    @Test
    void aSessionAtUtcKeepsThePointInTime() throws SQLException {
        var dataSource = createDatabase("UTC");

        assertEquals(List.of(), findings(dataSource));
        assertEquals(MOMENT, ORMTemplate.of(dataSource).entity(Moment.class).insertAndFetch(MOMENT));
    }

    @Test
    void aSessionInAnotherTimeZoneShiftsThePointInTimeAndIsRefused() throws SQLException {
        // London is at UTC in winter, so the value of today does not tell.
        for (var timeZone : List.of("Europe/Amsterdam", "Europe/London")) {
            var dataSource = createDatabase(timeZone);

            assertEquals(List.of(ErrorKind.TYPE_INCOMPATIBLE), findings(dataSource), timeZone);
            assertNotEquals(MOMENT, ORMTemplate.of(dataSource).entity(Moment.class).insertAndFetch(MOMENT), timeZone);
        }
    }

    private static List<ErrorKind> findings(DataSource dataSource) {
        return SchemaValidator.of(dataSource).validate(List.of(Moment.class)).stream()
                .map(SchemaValidationError::kind)
                .toList();
    }

    private static DataSource createDatabase(String timeZone) throws SQLException {
        var dataSource = JdbcConnectionPool.create(
                "jdbc:h2:mem:%s;DB_CLOSE_DELAY=-1;TIME ZONE=%s".formatted(UUID.randomUUID(), timeZone), "sa", "");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE moment (id INTEGER PRIMARY KEY, at TIMESTAMP WITH TIME ZONE NOT NULL)");
        }
        return dataSource;
    }
}
