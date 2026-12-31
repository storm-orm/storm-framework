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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.Operator.CONTAINS;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.EQUALS_IGNORE_CASE;
import static st.orm.Operator.IN;
import static st.orm.Operator.LIKE;
import static st.orm.Operator.NOT_EQUALS_IGNORE_CASE;
import static st.orm.Operator.STARTS_WITH;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.Json;
import st.orm.Metamodel;
import st.orm.Operator;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.SqlInterceptor;
import st.orm.core.template.SqlTemplate.PositionalParameter;
import st.orm.test.StormTest;

/**
 * Conditions on a {@code @Json} field: the column holds the text of the JSON, so a condition takes that text, or a part
 * of it with a text operator.
 */
@StormTest(scripts = "/json-predicates.sql")
public class JsonPredicateTest {

    @DbTable("user_setting")
    public record UserSetting(@PK(generation = NONE) Integer id, @Json Map<String, String> preferences,
                              @Json String theme) implements Entity<Integer> {}

    private static final UserSetting DARK = new UserSetting(1, Map.of("theme", "dark"), "dark blue");
    private static final UserSetting LIGHT = new UserSetting(2, Map.of("theme", "light"), "light grey");

    private ORMTemplate orm;

    @BeforeEach
    void insertSettings(DataSource dataSource) {
        orm = ORMTemplate.of(dataSource);
        orm.entity(UserSetting.class).insert(List.of(DARK, LIGHT));
    }

    @Test
    public void aFieldIsComparedWithItsValueOrTheTextOfTheJson() {
        assertEquals(List.of(1), find("preferences", EQUALS, Map.of("theme", "dark")));
        assertEquals(List.of(1), find("preferences", EQUALS, "{\"theme\":\"dark\"}"));
        assertEquals(List.of(2), findIn("{\"theme\":\"light\"}", "{}", "[]"));
        assertEquals(List.of(1), find("theme", EQUALS, "dark blue"));
    }

    @Test
    public void aTextOperatorComparesTheTextAsItIsGiven() {
        assertEquals(List.of(1), find("preferences", CONTAINS, "dark"));
        assertEquals(List.of(1, 2), find("preferences", STARTS_WITH, "{\"theme\""));
        assertEquals(List.of(2), find("preferences", LIKE, "%light%"));
        assertEquals(List.of(1), find("theme", CONTAINS, "dark"));
    }

    @Test
    public void anOperatorThatIgnoresCaseComparesTheTextThatEqualsCompares() {
        assertEquals(List.of(2), find("preferences", EQUALS_IGNORE_CASE, "{\"THEME\":\"Light\"}"));
        assertEquals(List.of(2), find("preferences", EQUALS_IGNORE_CASE, Map.of("theme", "LIGHT")));
        assertEquals(List.of(1), find("theme", EQUALS_IGNORE_CASE, "Dark Blue"));
        assertEquals(List.of(2), find("theme", NOT_EQUALS_IGNORE_CASE, "Dark Blue"));
    }

    @Test
    public void aTextOperatorComparesTheSameTextInsideTheStatement() {
        var ids = new ArrayList<Integer>();
        SqlInterceptor.observe(template -> template.withInlineParameters(true),
                sql -> assertEquals(List.of(), sql.parameters().stream()
                        .filter(PositionalParameter.class::isInstance)
                        .toList(), sql.statement()),
                () -> ids.addAll(find("theme", CONTAINS, "dark")));
        assertEquals(List.of(1), ids);
    }

    @Test
    public void aTextOperatorRefusesTheValueOfTheField() {
        var exception = assertThrows(PersistenceException.class,
                () -> find("preferences", CONTAINS, Map.of("theme", "dark")));
        assertTrue(exception.getMessage().contains("CONTAINS compares preferences against text, but was given Map"),
                exception.getMessage());
    }

    private List<Integer> find(String field, Operator.Comparison operator, Object value) {
        return orm.entity(UserSetting.class).select()
                .where(Metamodel.<UserSetting, Object>of(UserSetting.class, field), operator, value)
                .getResultList().stream()
                .map(UserSetting::id)
                .toList();
    }

    private List<Integer> findIn(String... values) {
        return orm.entity(UserSetting.class).select()
                .where(Metamodel.<UserSetting, String>of(UserSetting.class, "preferences"), IN, List.of(values))
                .getResultList().stream()
                .map(UserSetting::id)
                .toList();
    }
}
