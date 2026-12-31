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
package st.orm.spi.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IN;
import static st.orm.core.template.TemplateString.raw;

import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.Json;
import st.orm.PK;
import st.orm.core.template.PreparedStatementTemplate;
import st.orm.tck.ContainerDataSource;
import st.orm.test.StormTest;

/**
 * Verifies that {@code @Json} fields bind correctly against PostgreSQL's native {@code jsonb} columns.
 *
 * <p>PostgreSQL rejects string-typed parameters for {@code json}/{@code jsonb} columns, so the JSON converter
 * output is bound as an untyped parameter via the dialect — these tests exercise the insert, update and upsert
 * (INSERT ... ON CONFLICT) paths against real {@code jsonb} columns.</p>
 */
@Testcontainers
@StormTest(scripts = "/data.sql")
public class PostgreSQLJsonTest {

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

    private DataSource dataSource;

    @BeforeEach
    void bindDataSource(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    // Note: @Json fields use Map types here — Jackson reflects on java.base types without requiring this
    // module to be opened to jackson-databind. Structured @Json records are covered by the jackson2/jackson3
    // module tests.
    @DbTable("user_profile")
    public record UserProfile(
            @PK Integer id,
            String name,
            @Json Map<String, String> attributes,
            @Nullable @Json Map<String, String> address
    ) implements Entity<Integer> {}

    @DbTable("document")
    public record Document(
            @PK(generation = NONE) String key,
            @Json Map<String, String> payload
    ) implements Entity<String> {}

    @Test
    public void testInsertAndReadJsonbColumns() {
        var repo = PreparedStatementTemplate.ORM(dataSource).entity(UserProfile.class);
        var inserted = repo.insertAndFetch(PostgreSQLJsonTest_.UserProfile_.builder()
                .name("Alice")
                .attributes(Map.of("theme", "dark", "language", "en"))
                .address(Map.of("address", "271 University Ave", "city", "Palo Alto"))
                .build());
        assertEquals(Map.of("theme", "dark", "language", "en"), inserted.attributes());
        assertEquals("Palo Alto", inserted.address().get("city"));
    }

    @Test
    public void testInsertNullJsonbColumn() {
        var repo = PreparedStatementTemplate.ORM(dataSource).entity(UserProfile.class);
        var inserted = repo.insertAndFetch(PostgreSQLJsonTest_.UserProfile_.builder()
                .name("Bob")
                .attributes(Map.of())
                .address(null)
                .build());
        assertNull(inserted.address());
        assertEquals(Map.of(), inserted.attributes());
    }

    @Test
    public void testUpdateJsonbColumn() {
        var repo = PreparedStatementTemplate.ORM(dataSource).entity(UserProfile.class);
        var inserted = repo.insertAndFetch(PostgreSQLJsonTest_.UserProfile_.builder()
                .name("Carol")
                .attributes(Map.of("theme", "light"))
                .build());
        repo.update(PostgreSQLJsonTest_.UserProfile_.builder(inserted).attributes(Map.of("theme", "dark")).build());
        assertEquals(Map.of("theme", "dark"), repo.getById(inserted.id()).attributes());
    }

    @Test
    public void testUpsertJsonbColumn() {
        // Natural key: exercises PostgreSQL's INSERT ... ON CONFLICT upsert with a jsonb parameter.
        var repo = PreparedStatementTemplate.ORM(dataSource).entity(Document.class);
        repo.upsert(PostgreSQLJsonTest_.Document_.builder().key("settings").payload(Map.of("volume", "20")).build());
        assertEquals(Map.of("volume", "20"), repo.getById("settings").payload());
        repo.upsert(PostgreSQLJsonTest_.Document_.builder().key("settings").payload(Map.of("volume", "80")).build());
        assertEquals(Map.of("volume", "80"), repo.getById("settings").payload());
    }

    @Test
    public void testUpsertBatchJsonbColumn() {
        var repo = PreparedStatementTemplate.ORM(dataSource).entity(Document.class);
        var documents = java.util.List.of(
                PostgreSQLJsonTest_.Document_.builder().key("doc-1").payload(Map.of("state", "draft")).build(),
                PostgreSQLJsonTest_.Document_.builder().key("doc-2").payload(Map.of("state", "draft")).build());
        repo.upsert(documents);
        repo.upsert(documents.stream().map(d -> PostgreSQLJsonTest_.Document_.builder(d).payload(Map.of("state", "final")).build()).toList());
        assertEquals(Map.of("state", "final"), repo.getById("doc-1").payload());
        assertEquals(Map.of("state", "final"), repo.getById("doc-2").payload());
    }

    @Test
    public void testAJsonbColumnIsComparedWithTheTextOfTheJson() {
        // The metamodel has the type of the column, which is a text, next to the type of the field.
        var documents = PreparedStatementTemplate.ORM(dataSource).entity(Document.class);
        var document = new Document("theme", Map.of("theme", "dark"));
        documents.insert(document);
        documents.insert(new Document("other", Map.of("theme", "light")));
        String text = "{\"theme\":\"dark\"}";
        assertEquals(List.of(document), documents.select()
                .where(PostgreSQLJsonTest_.Document_.payload, EQUALS, text)
                .getResultList());
        assertEquals(List.of(document), documents.select()
                .where(PostgreSQLJsonTest_.Document_.payload, IN, List.of(text, "{}", "{\"theme\":\"blue\"}"))
                .getResultList());
    }

    @Test
    public void testAJsonbColumnIsSetToTheTextOfTheJson() {
        var documents = PreparedStatementTemplate.ORM(dataSource).entity(Document.class);
        documents.insert(new Document("theme", Map.of("theme", "dark")));
        assertEquals(1, documents.update()
                .set(PostgreSQLJsonTest_.Document_.payload, "{\"theme\":\"light\"}")
                .where(PostgreSQLJsonTest_.Document_.key, EQUALS, "theme")
                .executeUpdate());
        assertEquals(Map.of("theme", "light"), documents.getById("theme").payload());
    }

    @Test
    public void testJsonOperatorKeepsTheParametersAfterIt() {
        var orm = PreparedStatementTemplate.ORM(dataSource);
        orm.entity(Document.class).insert(new Document("operators", Map.of("name", "it's")));
        for (String text : List.of("E'it\\'s'", "$$it's$$", "'it''s'")) {
            assertEquals("operators", orm.query(raw("SELECT key FROM document WHERE payload #>> '{name}' = " + text
                            + " AND key = \0 AND key <> 'a'", "operators"))
                    .getSingleResult(String.class), text);
        }
    }
}
