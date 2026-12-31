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
package st.orm.spring.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import st.orm.core.template.impl.SchemaValidationException;

/**
 * Verifies which findings of schema validation stop an application from starting. The types on the test class path are
 * validated against a database that matches them, except for what a test changes.
 */
@ExtendWith(OutputCaptureExtension.class)
class StormValidationAutoConfigurationTest {

    private final DataSource dataSource = createDatabase();

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(StormValidationAutoConfiguration.class))
            .withBean(DataSource.class, () -> dataSource);

    @Test
    void anApplicationStartsWithAWarning(CapturedOutput output) {
        execute("ALTER TABLE pet DROP CONSTRAINT pet_owner_fk");
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(output).contains("FOREIGN_KEY_MISSING");
        });
    }

    @Test
    void aWarningIsAnErrorInStrictMode() {
        execute("ALTER TABLE pet DROP CONSTRAINT pet_owner_fk");
        contextRunner.withPropertyValues("storm.validation.strict=true").run(context ->
                assertThat(context).getFailure()
                        .isInstanceOf(SchemaValidationException.class)
                        .hasMessageContaining("FOREIGN_KEY_MISSING"));
    }

    @Test
    void anApplicationDoesNotStartWithAnErrorAndTheMessageNamesOnlyTheErrors(CapturedOutput output) {
        execute("ALTER TABLE pet DROP CONSTRAINT pet_owner_fk");
        execute("ALTER TABLE visit DROP COLUMN description");
        contextRunner.run(context -> {
            assertThat(context).getFailure()
                    .isInstanceOf(SchemaValidationException.class)
                    .hasMessageContaining("1 error(s)")
                    .hasMessageContaining("COLUMN_NOT_FOUND")
                    .hasMessageNotContaining("FOREIGN_KEY_MISSING");
            assertThat(output).contains("FOREIGN_KEY_MISSING");
        });
    }

    private static DataSource createDatabase() {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:%s;DB_CLOSE_DELAY=-1".formatted(UUID.randomUUID()));
        execute(dataSource, """
                CREATE TABLE city (id INTEGER AUTO_INCREMENT PRIMARY KEY, name VARCHAR(255) NOT NULL);
                CREATE TABLE owner (id INTEGER AUTO_INCREMENT PRIMARY KEY, first_name VARCHAR(255) NOT NULL,
                    last_name VARCHAR(255) NOT NULL, address VARCHAR(255) NOT NULL, city_id INTEGER NOT NULL,
                    telephone VARCHAR(255), version INTEGER DEFAULT 0 NOT NULL,
                    CONSTRAINT owner_city_fk FOREIGN KEY (city_id) REFERENCES city (id));
                CREATE TABLE pet_type (id INTEGER PRIMARY KEY, name VARCHAR(255) NOT NULL);
                CREATE TABLE pet (id INTEGER AUTO_INCREMENT PRIMARY KEY, name VARCHAR(255) NOT NULL,
                    birth_date DATE NOT NULL, owner_id INTEGER, type_id INTEGER NOT NULL,
                    CONSTRAINT pet_owner_fk FOREIGN KEY (owner_id) REFERENCES owner (id),
                    CONSTRAINT pet_pet_type_fk FOREIGN KEY (type_id) REFERENCES pet_type (id));
                CREATE TABLE visit (id INTEGER AUTO_INCREMENT PRIMARY KEY, visit_date DATE NOT NULL,
                    description VARCHAR(255), pet_id INTEGER NOT NULL, "timestamp" TIMESTAMP NOT NULL,
                    CONSTRAINT visit_pet_fk FOREIGN KEY (pet_id) REFERENCES pet (id));
                CREATE TABLE animal (id INTEGER AUTO_INCREMENT PRIMARY KEY, dtype VARCHAR(255) NOT NULL,
                    name VARCHAR(255) NOT NULL, indoor BOOLEAN, weight INTEGER);
                CREATE TABLE joined_animal (id INTEGER AUTO_INCREMENT PRIMARY KEY, dtype VARCHAR(255) NOT NULL,
                    name VARCHAR(255) NOT NULL);
                CREATE TABLE joined_cat (id INTEGER PRIMARY KEY REFERENCES joined_animal (id), indoor BOOLEAN NOT NULL);
                CREATE TABLE joined_dog (id INTEGER PRIMARY KEY REFERENCES joined_animal (id), weight INTEGER NOT NULL);
                """);
        return dataSource;
    }

    private void execute(String sql) {
        execute(dataSource, sql);
    }

    private static void execute(DataSource dataSource, String sql) {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
