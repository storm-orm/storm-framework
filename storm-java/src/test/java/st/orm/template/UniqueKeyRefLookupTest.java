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
package st.orm.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Metamodel;
import st.orm.NoResultException;
import st.orm.PK;
import st.orm.Ref;
import st.orm.UK;
import st.orm.repository.EntityRepository;

/**
 * A unique foreign key is a key in the metamodel, and it is looked up by a ref through {@code findBy} and {@code getBy},
 * the same methods that look up any field by a ref.
 */
class UniqueKeyRefLookupTest {

    @DbTable("lookup_country")
    public record Country(@PK Integer id, String name) implements Entity<Integer> {}

    @DbTable("lookup_capital")
    public record Capital(@PK Integer id, @UK @FK Country country, String name) implements Entity<Integer> {}

    private static final Metamodel.Key<Capital, Country> COUNTRY = UniqueKeyRefLookupTest_.Capital_.country;

    private EntityRepository<Capital, Integer> capitals;

    @BeforeEach
    void setUp() throws SQLException {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:unique_key_ref_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE lookup_country (id INTEGER AUTO_INCREMENT PRIMARY KEY, name VARCHAR(50) NOT NULL)");
            statement.execute("CREATE TABLE lookup_capital (id INTEGER AUTO_INCREMENT PRIMARY KEY, "
                    + "country_id INTEGER NOT NULL UNIQUE REFERENCES lookup_country (id), name VARCHAR(50) NOT NULL)");
            statement.execute("INSERT INTO lookup_country (name) VALUES ('Netherlands'), ('Belgium')");
            statement.execute("INSERT INTO lookup_capital (country_id, name) VALUES (1, 'Amsterdam')");
        }
        capitals = ORMTemplate.of(dataSource).entity(Capital.class);
    }

    @Test
    void aUniqueForeignKeyNavigatesLikeAForeignKey() {
        assertEquals("country.name", UniqueKeyRefLookupTest_.Capital_.country.name.fieldPath());
    }

    @Test
    void findByTakesARefOnAUniqueKey() {
        assertEquals("Amsterdam", capitals.findBy(COUNTRY, Ref.of(Country.class, 1)).orElseThrow().name());
        assertTrue(capitals.findBy(COUNTRY, Ref.of(Country.class, 2)).isEmpty());
    }

    @Test
    void getByTakesARefOnAUniqueKey() {
        assertEquals("Amsterdam", capitals.getBy(COUNTRY, Ref.of(Country.class, 1)).name());
        assertThrows(NoResultException.class, () -> capitals.getBy(COUNTRY, Ref.of(Country.class, 2)));
    }
}
