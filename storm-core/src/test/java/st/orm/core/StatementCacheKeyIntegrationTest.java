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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IN;
import static st.orm.core.template.SqlInterceptor.observe;
import static st.orm.core.template.TemplateString.raw;
import static st.orm.core.template.Templates.param;
import static st.orm.core.template.Templates.where;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import st.orm.Data;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.Ref;
import st.orm.StormConfig;
import st.orm.core.spi.DefaultSqlDialect;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.QueryBuilder;
import st.orm.core.template.Sql;
import st.orm.core.template.SqlTemplate;
import st.orm.core.template.TemplateString;
import st.orm.mapping.TableNameResolver;

/**
 * A statement that the cache keeps serves the queries that compile to the same text only. Each test runs a set of queries
 * in every order of two on a template with a cache of its own, and compares the statement, its parameters and its result
 * with those of a template without a cache.
 */
public class StatementCacheKeyIntegrationTest {

    @DbTable("ck_city")
    public record City(@PK(generation = NONE) Integer id, String name) implements Entity<Integer> {}
    @DbTable("ck_host")
    public record Host(@PK(generation = NONE) Integer id, String name, @FK City city) implements Entity<Integer> {}
    @DbTable("ck_lodger")
    public record Lodger(@PK(generation = NONE) Integer id, String name, @FK Host host, @FK City city) implements Entity<Integer> {}

    private record Outcome(List<String> statements, List<Object> parameters, @Nullable Object result) {}

    private DriverManagerDataSource dataSource;

    @BeforeEach
    void setUp() throws SQLException {
        dataSource = new DriverManagerDataSource("jdbc:h2:mem:statement_cache_key;DB_CLOSE_DELAY=-1");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("""
                    DROP ALL OBJECTS;
                    CREATE TABLE ck_city (id INT PRIMARY KEY, name VARCHAR(50) NOT NULL);
                    CREATE TABLE ck_host (id INT PRIMARY KEY, name VARCHAR(50) NOT NULL, city_id INT NOT NULL);
                    CREATE TABLE ck_lodger (id INT PRIMARY KEY, name VARCHAR(50) NOT NULL, host_id INT NOT NULL, city_id INT NOT NULL);
                    INSERT INTO ck_city VALUES (1, 'Ams'), (2, 'Bru'), (3, 'Cph');
                    INSERT INTO ck_host VALUES (1, 'Ann', 1), (2, 'Bob', 2), (3, 'Eve', 2);
                    INSERT INTO ck_lodger VALUES (1, 'x', 1, 2), (2, 'y', 2, 1), (3, 'z', 3, 3);
                    """);
        }
    }

    private ORMTemplate cached() {
        // A resolver of its own gives the template a cache of its own.
        return ORMTemplate.of(dataSource, StormConfig.of(Map.of()), it -> it.withTableNameResolver(type -> TableNameResolver.DEFAULT.resolveTableName(type)));
    }

    private static Outcome run(ORMTemplate orm, Function<ORMTemplate, ?> query) {
        var statements = new ArrayList<String>();
        var parameters = new ArrayList<Object>();
        var result = new Object[1];
        observe((Sql sql) -> {
            statements.add(sql.statement());
            sql.parameters().forEach(parameter -> parameters.add(parameter.dbValue()));
        }, (Supplier<?>) () -> {
            try {
                result[0] = query.apply(orm);
            } catch (RuntimeException e) {
                result[0] = e.getMessage();
            }
            return null;
        });
        return new Outcome(statements, parameters, result[0]);
    }

    @SafeVarargs
    private List<Outcome> check(Function<ORMTemplate, ?>... queries) {
        var uncached = ORMTemplate.of(dataSource, StormConfig.of(Map.of(StormConfig.TEMPLATE_CACHE_SIZE, "0")));
        var expected = Arrays.stream(queries).map(query -> run(uncached, query)).toList();
        for (var first : queries) {
            for (int i = 0; i < queries.length; i++) {
                var orm = cached();
                run(orm, first);
                assertEquals(expected.get(i), run(orm, queries[i]), "Query %d after query %d.".formatted(i, Arrays.asList(queries).indexOf(first)));
            }
        }
        return expected;
    }

    private static QueryBuilder<Data, Host, Integer> hosts(ORMTemplate orm) {
        return orm.entity(Host.class).select().innerJoin(Lodger.class).on(Host.class).orderBy(Metamodel.of(Host.class, "id"));
    }

    /** Both tables have a city, which the path names from the table it starts at. */
    @Test
    void theSamePathFromTwoTables() {
        Metamodel<Host, String> host = Metamodel.of(Host.class, "city.name");
        Metamodel<Lodger, String> lodger = Metamodel.of(Lodger.class, "city.name");
        assertNotEquals(host, lodger);
        var outcomes = check(
                orm -> hosts(orm).where(host, EQUALS, "Bru").getResultList().stream().map(Host::name).toList(),
                orm -> hosts(orm).where(lodger, EQUALS, "Bru").getResultList().stream().map(Host::name).toList());
        assertEquals(List.of(List.of("Bob", "Eve"), List.of("Ann")), outcomes.stream().map(Outcome::result).toList());
        check(orm -> orm.selectFrom(Host.class, String.class, raw("\0", host)).innerJoin(Lodger.class).on(Host.class).orderBy(host).getResultList(),
                orm -> orm.selectFrom(Host.class, String.class, raw("\0", lodger)).innerJoin(Lodger.class).on(Host.class).orderBy(lodger).getResultList());
    }

    /** A condition on a record or a ref compares the key of its type, and a plain value stands for itself. */
    @Test
    void theTypeOfAValueInATemplateCondition() {
        var outcomes = check(
                orm -> orm.selectFrom(Host.class).where(raw("\0", Ref.of(City.class, 2))).getResultList(),
                orm -> orm.selectFrom(Host.class).where(raw("\0", Ref.of(Host.class, 2))).getResultList(),
                orm -> orm.selectFrom(Host.class).where(raw("\0", new City(2, "Bru"))).getResultList(),
                orm -> orm.selectFrom(Host.class).where(raw("\0", true)).getResultList(),
                orm -> orm.selectFrom(Host.class).where(raw("\0 = \0", Metamodel.of(Host.class, "name"), "Ann")).getResultList(),
                orm -> orm.selectFrom(Host.class).where(raw("\0 = \0", Metamodel.of(Host.class, "name"), null)).getResultList());
        assertEquals(List.of(2, 1, 2, 3, 1, 0), outcomes.stream().map(outcome -> ((List<?>) outcome.result()).size()).toList());
    }

    private static Function<ORMTemplate, ?> cities(Object ids) {
        return orm -> orm.query(raw("SELECT \0 FROM \0 WHERE id IN (\0)", City.class, City.class, ids)).getResultList(City.class);
    }

    private static Function<ORMTemplate, ?> citiesWhere(TemplateString condition) {
        return orm -> orm.selectFrom(City.class).where(condition).getResultList();
    }

    @Test
    void theNumberOfValuesOfAList() {
        var id = Metamodel.of(City.class, "id");
        check(cities(1), cities(List.of(1)), cities(List.of(1, 2)), cities(List.of(1, 2, 3)), cities(new Object[] {1, 2, 3}),
                cities((Iterable<Integer>) () -> List.of(1, 2).iterator()), cities(param("1-2", value -> List.of(1, 2))));
        check(citiesWhere(raw("\0 IN (\0)", id, List.of(1))), citiesWhere(raw("\0 IN (\0)", id, List.of(1, 2))),
                citiesWhere(raw("\0 IN (\0)", id, List.of(1, 2, 3))), citiesWhere(raw("\0 IN (\0)", id, 3)));
    }

    @Test
    void theNumberOfRecordsOfAnInsert() {
        Function<ORMTemplate, ?> delete = orm -> orm.query(raw("DELETE FROM ck_city WHERE id > 3")).executeUpdate();
        check(orm -> orm.query(raw("INSERT INTO \0 VALUES \0", City.class, List.of())).executeUpdate(),
                orm -> {
                    delete.apply(orm);
                    return orm.query(raw("INSERT INTO \0 VALUES \0", City.class, List.of(new City(4, "Dub")))).executeUpdate();
                },
                orm -> {
                    delete.apply(orm);
                    return orm.query(raw("INSERT INTO \0 VALUES \0", City.class, List.of(new City(4, "Dub"), new City(5, "Edi")))).executeUpdate();
                });
    }

    public enum Shade { LIGHT { }, DARK { } }

    public record Swatch(@PK Integer id, Shade shade) implements Entity<Integer> {}

    /** A constant with a body is of a class of its own, and still a value of its enum. */
    @Test
    void theConstantsOfAListThatBindsAsAnArray() throws Exception {
        var dialect = new DefaultSqlDialect(StormConfig.of(Map.of())) {
            @Override
            public String name() {
                return "ArrayDialect";
            }

            @Override
            public String arrayElementType(Class<?> type) {
                return "text";
            }
        };
        var template = SqlTemplate.PS.withDialect(dialect);
        Metamodel<Swatch, Shade> shade = Metamodel.of(Swatch.class, "shade");
        for (var shades : List.of(Arrays.asList((Shade) null, null), List.of(Shade.LIGHT, Shade.DARK), List.of(Shade.LIGHT))) {
            var sql = template.process(raw("SELECT \0 FROM \0 WHERE \0", Swatch.class, Swatch.class, where(shade, IN, shades)));
            assertEquals(sql.statement().chars().filter(character -> character == '?').count(), sql.parameters().size());
        }
    }
}
