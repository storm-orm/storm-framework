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
package st.orm.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.Operator.EQUALS;

import java.sql.SQLException;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.Ref;
import st.orm.core.template.ORMTemplate;

/**
 * Queries that hold a table more than once whose alias, the initials of its type, is a keyword: {@code on}. The alias is
 * quoted, and each occurrence of the table still has one of its own.
 */
public class KeywordAliasIntegrationTest {

    public record OrderNote(@PK(generation = NONE) Integer id, String name, @Nullable @FK Ref<OrderNote> parent)
            implements Entity<Integer> {}

    public record Transfer(@PK(generation = NONE) Integer id, @FK("from_id") OrderNote source, @FK("to_id") OrderNote target)
            implements Entity<Integer> {}

    private ORMTemplate orm;

    @BeforeEach
    void setUp() throws SQLException {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:keyword_alias;DB_CLOSE_DELAY=-1");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("""
                    DROP ALL OBJECTS;
                    CREATE TABLE order_note (id INTEGER PRIMARY KEY, name VARCHAR(10) NOT NULL, parent_id INTEGER);
                    CREATE TABLE transfer (id INTEGER PRIMARY KEY, from_id INTEGER NOT NULL, to_id INTEGER NOT NULL);
                    INSERT INTO order_note VALUES (1, 'a', NULL), (2, 'b', 1), (3, 'c', NULL);
                    INSERT INTO transfer VALUES (1, 1, 2);
                    """);
        }
        orm = ORMTemplate.of(dataSource);
    }

    @Test
    void foreignKeysToTheSameTableHaveAnAliasEach() {
        var transfer = orm.entity(Transfer.class).getById(1);
        assertEquals("a", transfer.source().name());
        assertEquals("b", transfer.target().name());
        Metamodel<Transfer, String> target = Metamodel.of(Transfer.class, "target.name");
        assertEquals(1, orm.entity(Transfer.class).select().where(target, EQUALS, "b").getResultCount());
        assertEquals(0, orm.entity(Transfer.class).select().where(target, EQUALS, "a").getResultCount());
    }

    @Test
    void subqueryOnTheSameTableRefersToTheOuterRow() {
        Metamodel<OrderNote, Integer> id = Metamodel.of(OrderNote.class, "id");
        Metamodel<OrderNote, Integer> parent = Metamodel.of(OrderNote.class, "parent.id");
        var parents = orm.entity(OrderNote.class).select()
                .where(it -> it.exists(it.subquery(OrderNote.class).where(child -> child.where(parent, EQUALS, Metamodel.outer(id)))))
                .getResultList();
        assertEquals(List.of(1), parents.stream().map(OrderNote::id).toList());
    }
}
