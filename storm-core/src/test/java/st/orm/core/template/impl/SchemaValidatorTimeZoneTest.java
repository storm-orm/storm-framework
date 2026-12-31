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
package st.orm.core.template.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import st.orm.Data;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.StormConfig;
import st.orm.core.spi.DefaultSqlDialect;
import st.orm.core.template.impl.SchemaValidationError.ErrorKind;

/**
 * Tests that a point in time in a column with a time zone is refused where the time zone of the session shifts it.
 */
class SchemaValidatorTimeZoneTest {

    private final SimpleDriverDataSource dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
            "jdbc:h2:mem:%s;DB_CLOSE_DELAY=-1".formatted(UUID.randomUUID()));

    @DbTable("visit")
    record Visit(@PK Integer id, Instant createdAt, Instant changedAt) implements Entity<Integer> {}

    @DbTable("visit")
    record VisitDay(@PK Integer id, LocalDate createdAt) implements Data {}

    /**
     * The default dialect, for a database that converts a timestamp parameter in the time zone of the session.
     */
    private static final class SessionTimeZoneDialect extends DefaultSqlDialect {

        private final String query;

        SessionTimeZoneDialect(String query) {
            super(StormConfig.defaults());
            this.query = query;
        }

        @Override
        public String sessionTimeZoneQuery() {
            return query;
        }
    }

    @BeforeEach
    void setUp() throws SQLException {
        execute("CREATE TABLE visit (id INTEGER PRIMARY KEY, created_at TIMESTAMP WITH TIME ZONE NOT NULL, changed_at TIMESTAMP NOT NULL)");
    }

    @Test
    void aColumnWithATimeZoneIsRefusedWhereTheSessionShiftsItsValues() {
        var errors = validate("SELECT 'Europe/Amsterdam'", Visit.class);

        assertEquals(1, errors.size(), "Only the column with a time zone shifts, got: " + errors);
        assertEquals(ErrorKind.TYPE_INCOMPATIBLE, errors.getFirst().kind());
        assertEquals("Column 'created_at' in table 'visit': a value is written in UTC, and SQL type 'TIMESTAMP WITH TIME ZONE' takes it to be in the time zone of the session, 'Europe/Amsterdam', which stores another point in time. Run the application at UTC, or use a column type without a time zone.",
                errors.getFirst().message());
    }

    @Test
    void theTimeZoneOfTheSessionIsReadOnce() throws SQLException {
        execute("ALTER TABLE visit ALTER COLUMN changed_at TIMESTAMP WITH TIME ZONE");
        execute("CREATE SEQUENCE time_zone_reads");

        assertEquals(2, validate("SELECT 'zone-' || NEXT VALUE FOR time_zone_reads", Visit.class).size());
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement();
             var resultSet = statement.executeQuery("SELECT NEXT VALUE FOR time_zone_reads")) {
            assertTrue(resultSet.next());
            assertEquals(2, resultSet.getInt(1));
        }
    }

    @Test
    void aColumnWithATimeZoneIsAcceptedAtUtc() {
        for (var timeZone : List.of("UTC", "Etc/UTC", "Z", "+00:00", "GMT")) {
            assertEquals(List.of(), validate("SELECT '%s'".formatted(timeZone), Visit.class), timeZone);
        }
    }

    @Test
    void aColumnWithATimeZoneIsAcceptedWhereTheSessionDoesNotMatter() {
        assertEquals(List.of(), validate(null, Visit.class));
    }

    @Test
    void aTypeThatDoesNotFitTheColumnIsReportedAsSuch() {
        var errors = validate("SELECT 'Europe/Amsterdam'", VisitDay.class);

        assertEquals(1, errors.size(), "Expected one finding, got: " + errors);
        assertTrue(errors.getFirst().message().contains("'LocalDate' is not compatible"), errors.getFirst().message());
    }

    @Test
    void aFailureToReadTheTimeZoneIsNotAFinding() {
        assertThrows(PersistenceException.class, () -> validate("SELECT no_such_column", Visit.class));
    }

    private List<SchemaValidationError> validate(String timeZoneQuery, Class<? extends Data> type) {
        return SchemaValidator.of(dataSource, ModelBuilder.newInstance(), new SessionTimeZoneDialect(timeZoneQuery))
                .validate(List.of(type));
    }

    private void execute(String sql) throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
