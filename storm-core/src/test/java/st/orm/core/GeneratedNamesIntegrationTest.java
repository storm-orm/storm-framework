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
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.GREATER_THAN;

import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import st.orm.Metamodel;
import st.orm.Ref;
import st.orm.core.model.names.Kennel;
import st.orm.core.model.names.Kennel_;
import st.orm.core.model.names.Key;
import st.orm.core.model.names.Key_;
import st.orm.core.model.names.Range;
import st.orm.core.template.ORMTemplate;

/** Paths of generated metamodels whose components and types are named like something in the generated code. */
public class GeneratedNamesIntegrationTest {

    private static final Key FRONT = new Key(1, "front");
    private static final Key BACK = new Key(2, "back");
    private static final Kennel SMALL = new Kennel(1, "north", null, new Range<>(1, 3), FRONT, null);
    private static final Kennel LARGE = new Kennel(2, "south", 7, new Range<>(4, 9), BACK, Ref.of(FRONT));

    private ORMTemplate orm;

    @BeforeEach
    void setUp() throws SQLException {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:generated_names;DB_CLOSE_DELAY=-1");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("DROP ALL OBJECTS");
            statement.execute("CREATE TABLE kennel_key (id INT PRIMARY KEY, label VARCHAR(20))");
            statement.execute("CREATE TABLE kennel (id INT PRIMARY KEY, getter VARCHAR(20), nullable INT, low INT, "
                    + "high INT, key_id INT, spare_id INT)");
            statement.execute("INSERT INTO kennel_key VALUES (1, 'front'), (2, 'back')");
            statement.execute("INSERT INTO kennel VALUES (1, 'north', NULL, 1, 3, 1, NULL), (2, 'south', 7, 4, 9, 2, 1)");
        }
        orm = ORMTemplate.of(dataSource);
    }

    @Test
    public void componentsNamedLikeMembersOfTheMetamodel() {
        var kennels = orm.entity(Kennel.class);
        assertEquals(List.of(LARGE), kennels.select().where(Kennel_.getter, EQUALS, "south").getResultList());
        assertEquals(List.of(LARGE), kennels.select().where(Kennel_.nullable, GREATER_THAN, 5).getResultList());
        assertEquals("north", Kennel_.getter.getValue(SMALL));
        assertEquals(7, Kennel_.nullable.getValue(LARGE));
    }

    @Test
    public void entityNamedLikeATypeOfTheMetamodel() {
        assertEquals(List.of(BACK), orm.entity(Key.class).select().where(Key_.label, EQUALS, "back").getResultList());
        var kennels = orm.entity(Kennel.class);
        assertEquals(List.of(LARGE), kennels.select().where(Kennel_.key.label, EQUALS, "back").getResultList());
        assertEquals(List.of(LARGE), kennels.select().whereRef(Kennel_.spare, EQUALS, Ref.of(FRONT)).getResultList());
        assertEquals("front", Kennel_.key.label.getValue(SMALL));
    }

    @Test
    public void componentOfAGenericRecord() {
        var kennels = orm.entity(Kennel.class);
        assertEquals(List.of(SMALL, LARGE), kennels.select().orderBy(Kennel_.size).getResultList());
        assertEquals(List.of(LARGE), kennels.select().where(Kennel_.size, EQUALS, new Range<>(4, 9)).getResultList());
        assertEquals(new Range<>(1, 3), Kennel_.size.getValue(SMALL));
        assertEquals(List.of(LARGE),
                kennels.select().where(Metamodel.of(Kennel.class, "size.low"), EQUALS, 4).getResultList());
    }

    @Test
    public void writeOfAGenericRecord() {
        var kennels = orm.entity(Kennel.class);
        var resized = new Kennel(1, "north", null, new Range<>(2, 5), FRONT, null);
        kennels.update(resized);
        assertEquals(resized, kennels.getById(1));
    }
}
