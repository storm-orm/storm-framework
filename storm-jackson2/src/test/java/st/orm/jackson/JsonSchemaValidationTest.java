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
package st.orm.jackson;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static st.orm.GenerationStrategy.NONE;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import st.orm.Data;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.Json;
import st.orm.PK;
import st.orm.Projection;
import st.orm.ProjectionQuery;
import st.orm.StormConfig;
import st.orm.core.spi.DefaultSqlDialect;
import st.orm.core.template.impl.ModelBuilder;
import st.orm.core.template.impl.SchemaValidationError.ErrorKind;
import st.orm.core.template.impl.SchemaValidator;
import st.orm.test.StormTest;

/**
 * Schema validation of a {@code @Json} field: its value is a text, and it fits a type of the database for JSON where
 * the dialect binds a JSON value for that type.
 */
@StormTest
public class JsonSchemaValidationTest {

    /** The default dialect, for a database that takes the JSON value for its {@code JSON} type. */
    private static final class JsonDialect extends DefaultSqlDialect {

        JsonDialect() {
            super(StormConfig.defaults());
        }

        @Override
        public boolean acceptsJson(String typeName) {
            return typeName.equals("JSON");
        }

        @Override
        public boolean checksParameterTypes() {
            return true;
        }
    }

    @DbTable("json_document")
    public record Document(@PK(generation = NONE) Integer id, @Json Map<String, String> content,
                           @Json Map<String, String> note) implements Entity<Integer> {}

    @DbTable("json_document")
    public record DocumentNumber(@PK(generation = NONE) Integer id, @Json Map<String, String> number)
            implements Entity<Integer> {}

    @ProjectionQuery("SELECT id, content, note FROM json_document")
    public record DocumentQuery(@PK Integer id, @Json Map<String, String> content, @Json Map<String, String> note)
            implements Projection<Integer> {}

    private DataSource dataSource;

    @BeforeEach
    void createTable(DataSource dataSource) throws SQLException {
        this.dataSource = dataSource;
        execute("CREATE TABLE json_document (id INTEGER NOT NULL PRIMARY KEY, content JSON NOT NULL, note VARCHAR(200) NOT NULL, number INTEGER NOT NULL)");
    }

    @AfterEach
    void dropTable() throws SQLException {
        execute("DROP TABLE json_document");
    }

    @Test
    public void aTypeForJsonIsRefusedWhereTheDialectDoesNotBindIt() {
        assertEquals(List.of("TYPE_INCOMPATIBLE Column 'content' in table 'json_document': Java type 'String' is not compatible with SQL type 'JSON' (1111)."),
                validate(Document.class, new DefaultSqlDialect(StormConfig.defaults())));
    }

    @Test
    public void aJsonFieldFitsATypeForJsonThatTheDialectBinds() {
        assertEquals(List.of(), validate(Document.class, new JsonDialect()));
    }

    @Test
    public void aJsonFieldDoesNotFitANumber() {
        assertEquals(List.of("TYPE_INCOMPATIBLE Column 'number' in table 'json_document': Java type 'String' is not compatible with SQL type 'INTEGER' (4)."),
                validate(DocumentNumber.class, new JsonDialect()));
    }

    @Test
    public void aJsonFieldIsReadFromTheResultOfAQuery() {
        assertEquals(List.of(), validate(DocumentQuery.class, new JsonDialect()));
    }

    private List<String> validate(Class<? extends Data> type, DefaultSqlDialect dialect) {
        return SchemaValidator.of(dataSource, ModelBuilder.newInstance(), dialect).validate(List.of(type)).stream()
                .filter(error -> error.kind() == ErrorKind.TYPE_INCOMPATIBLE || error.kind() == ErrorKind.TYPE_NARROWING)
                .map(error -> error.kind() + " " + error.message())
                .toList();
    }

    private void execute(String sql) throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
