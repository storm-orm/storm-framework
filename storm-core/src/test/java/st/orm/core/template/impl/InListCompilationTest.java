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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.Operator.IN;
import static st.orm.Operator.NOT_IN;

import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import st.orm.Convert;
import st.orm.Converter;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Metamodel;
import st.orm.Operator.Membership;
import st.orm.PK;
import st.orm.Ref;
import st.orm.SqlFunction;
import st.orm.StormConfig;
import st.orm.core.spi.ArrayBindingSqlDialectProviderImpl;
import st.orm.core.spi.SqlDialectProvider;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.PreparedStatementTemplate;
import st.orm.core.template.SqlInterceptor;

/**
 * A statement with a list compiles once for every length where the list binds as one array. Where each value has a
 * placeholder, a longer list compiles for its own length, and is never taken for a list of another length.
 */
class InListCompilationTest {

    /** A number that the database is given as one type when it is small and as another when it is large. */
    public record Code(int number) {}

    public static class CodeConverter implements Converter<Object, Code> {
        @Override
        public Object toDatabase(Code value) {
            return value.number() <= 5 ? (Object) value.number() : (Object) (long) value.number();
        }

        @Override
        public Code fromDatabase(Object value) {
            return new Code(((Number) value).intValue());
        }
    }

    public record Region(@PK(generation = NONE) Integer id) implements Entity<Integer> {}

    public record Customer(@PK(generation = NONE) Integer id,
                           String name,
                           @Convert(converter = CodeConverter.class) Code code,
                           @FK Ref<Region> region) implements Entity<Integer> {}

    public record PairId(int a, int b) {}

    public record Pair(@PK(generation = NONE) PairId id) implements Entity<PairId> {}

    private static final Metamodel<Customer, Integer> ID = Metamodel.of(Customer.class, "id");
    private static final Metamodel<Customer, String> NAME = Metamodel.of(Customer.class, "name");
    private static final Metamodel<Customer, Code> CODE = Metamodel.of(Customer.class, "code");
    private static final Metamodel<Customer, Region> REGION = Metamodel.of(Customer.class, "region");

    private DataSource dataSource;

    @BeforeEach
    void database() throws SQLException {
        var h2 = new DriverManagerDataSource("jdbc:h2:mem:in_list_compilation_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        try (var connection = h2.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE region (id INTEGER PRIMARY KEY)");
            statement.execute("CREATE TABLE customer (id INTEGER PRIMARY KEY, name VARCHAR(50) NOT NULL, code INTEGER NOT NULL, region_id INTEGER NOT NULL)");
            statement.execute("CREATE TABLE pair (a INTEGER NOT NULL, b INTEGER NOT NULL, PRIMARY KEY (a, b))");
            for (int i = 1; i <= 10; i++) {
                statement.execute("INSERT INTO region (id) VALUES (%d)".formatted(i));
                statement.execute("INSERT INTO customer (id, name, code, region_id) VALUES (%1$d, 'n%1$d', %1$d, %1$d)"
                        .formatted(i));
                statement.execute("INSERT INTO pair (a, b) VALUES (%d, 1)".formatted(i));
            }
        }
        dataSource = h2;
    }

    /** Returns a template that binds a list as one array. */
    private ORMTemplate arrays(String mode) {
        return ORMTemplate.builder(dataSource)
                .config(StormConfig.of(Map.of(StormConfig.IN_LIST, mode)))
                .decorator(template -> ((PreparedStatementTemplate) template)
                        .withProviderFilter(provider -> !(provider instanceof SqlDialectProvider)
                                || provider instanceof ArrayBindingSqlDialectProviderImpl))
                .build();
    }

    private static List<Integer> ids(int length) {
        return IntStream.rangeClosed(1, length).boxed().toList();
    }

    private static List<Integer> select(ORMTemplate orm, Metamodel<Customer, ?> path, List<?> values) {
        return select(orm, path, IN, values);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static List<Integer> select(ORMTemplate orm, Metamodel<Customer, ?> path, Membership operator,
                                        List<?> values) {
        return orm.entity(Customer.class).select().where((Metamodel) path, operator, (List) values)
                .orderBy(ID).getResultList().stream().map(customer -> ((Customer) customer).id()).toList();
    }

    /** Returns how many statements the queries compile. */
    private static long compiled(Runnable queries) {
        long misses = TemplateMetrics.getInstance().getMisses();
        queries.run();
        return TemplateMetrics.getInstance().getMisses() - misses;
    }

    private static String statement(Supplier<?> query) {
        var statement = new AtomicReference<String>();
        SqlInterceptor.observe(sql -> statement.set(sql.statement()), query);
        return statement.get();
    }

    @Test
    void aListThatBindsAsAnArrayCompilesOnceForEveryLength() {
        var orm = arrays("auto");
        assertTrue(statement(() -> select(orm, ID, ids(3))).contains("c.id = ANY(?)"));
        assertEquals(0, compiled(() -> {
            for (int length = 3; length <= 10; length++) {
                assertEquals(ids(length), select(orm, ID, ids(length)));
            }
            assertEquals(List.of(1, 3), select(orm, ID, Arrays.asList(1, null, 3)));
        }));
        assertEquals(1, compiled(() -> {
            assertEquals(List.of(5, 6, 7, 8, 9, 10), select(orm, ID, NOT_IN, ids(4)));
            assertEquals(List.of(7, 8, 9, 10), select(orm, ID, NOT_IN, ids(6)));
        }));
    }

    @Test
    void refsCompileOnceForEveryLength() {
        var orm = arrays("auto");
        assertEquals(1, compiled(() -> {
            for (int length = 3; length <= 6; length++) {
                assertEquals(ids(length), select(orm, REGION, ids(length).stream().map(id -> Ref.of(Region.class, id)).toList()));
            }
        }));
    }

    @Test
    void refsBindAsTheKeysTheyHold() {
        var orm = arrays("auto");
        for (int length = 1; length <= 3; length++) {
            var refs = ids(length).stream().map(id -> Ref.of(Region.class, id)).toList();
            assertTrue(statement(() -> select(orm, REGION, refs)).contains("c.region_id = ANY(?)"));
            assertEquals(ids(length), select(orm, REGION, refs));
        }
    }

    @Test
    void aListWithAPlaceholderPerValueCompilesForItsOwnLength() {
        var orm = ORMTemplate.of(dataSource);
        select(orm, ID, ids(2));
        assertEquals(0, compiled(() -> assertEquals(ids(2), select(orm, ID, ids(2)))));
        assertEquals(4, compiled(() -> {
            for (int length : List.of(3, 5, 4, 3)) {
                assertEquals(ids(length), select(orm, ID, ids(length)));
            }
        }));
    }

    @Test
    void aListOfAnotherOperatorCompilesForItsLength() {
        Membership oneOf = (column, placeholders) -> "%s IN (%s)".formatted(column, String.join(", ", placeholders));
        var orm = arrays("auto");
        for (int length : List.of(3, 5, 4)) {
            assertEquals(ids(length), select(orm, ID, oneOf, ids(length)));
        }
    }

    @Test
    void theModesWithPlaceholdersCompileForTheLength() {
        for (var mode : List.of("padded", "exact")) {
            var orm = arrays(mode);
            assertTrue(statement(() -> select(orm, ID, ids(3))).contains("c.id IN (?, ?, ?"), mode);
            for (int length : List.of(3, 7, 4)) {
                assertEquals(ids(length), select(orm, ID, ids(length)), mode);
            }
        }
    }

    @Test
    void aListOfACompoundKeyCompilesForItsLength() {
        var orm = arrays("auto");
        for (int length : List.of(3, 5, 4)) {
            var keys = ids(length).stream().map(a -> new PairId(a, 1)).toList();
            assertEquals(length, orm.entity(Pair.class).findAllById(keys).size());
        }
    }

    @Test
    void aListInASubqueryCompilesForItsLength() {
        var orm = ORMTemplate.of(dataSource);
        for (int length : List.of(3, 5, 4)) {
            var customers = orm.entity(Customer.class).select()
                    .where(it -> it.exists(it.subquery(Region.class).where(Metamodel.of(Region.class, "id"), IN, ids(length))));
            assertEquals(10, customers.getResultList().size());
        }
    }

    @Test
    void aFunctionIsAppliedToEveryValue() {
        var orm = arrays("auto");
        var lowerName = SqlFunction.<String>of("lower").apply(NAME);
        for (int length : List.of(1, 2, 3, 5, 4)) {
            assertEquals(ids(length), orm.entity(Customer.class).select()
                    .where(lowerName, IN, ids(length).stream().map(id -> "N" + id).toList())
                    .orderBy(ID).getResultList().stream().map(Customer::id).toList());
        }
    }

    @Test
    void anEmptyListBindsNothingBesideAnotherCondition() {
        var orm = arrays("auto");
        for (int i = 0; i < 2; i++) {
            assertEquals(List.of(), orm.entity(Customer.class).select()
                    .where(it -> it.where(ID, IN, List.<Integer>of()).and(it.where(ID, IN, ids(3)))).getResultList());
        }
    }

    @Test
    void valuesOfAnotherTypeCompileOnTheirOwn() {
        var orm = arrays("auto");
        for (int length = 1; length <= 3; length++) {
            var ids = ids(length);
            assertEquals(ids, select(orm, ID, ids));
            // No type to bind an array of, and two types at once: each value has a placeholder.
            assertEquals(List.of(), select(orm, ID, Arrays.asList(new Integer[length])));
            assertEquals(ids, select(orm, ID, ids));
        }
        for (var mixed : List.of(List.of(1, 2L), List.of(1, 2L, 2))) {
            assertEquals(ids(mixed.size()), select(orm, ID, ids(mixed.size())));
            assertEquals(ids(2), select(orm, ID, mixed));
            assertEquals(ids(mixed.size()), select(orm, ID, ids(mixed.size())));
        }
        assertEquals(List.of(3, 4, 5, 6, 7, 8, 9, 10), select(orm, ID, NOT_IN, List.of(1, 2)));
        assertEquals(List.of(3, 4, 5, 6, 7, 8, 9, 10), select(orm, ID, NOT_IN, List.of(1, 2L)));
    }

    @Test
    void aConverterOfAWiderTypeBindsItsValuesOneByOne() {
        var orm = arrays("auto");
        assertTrue(statement(() -> select(orm, NAME, List.of("n1", "n2", "n3"))).contains("c.name = ANY(?)"));
        assertTrue(statement(() -> select(orm, CODE, List.of(new Code(1)))).contains("c.code IN (?)"));
        for (int length = 1; length <= 3; length++) {
            var ids = ids(length);
            assertEquals(ids, select(orm, CODE, ids.stream().map(Code::new).toList()));
            assertEquals(ids.stream().map(id -> id + 5).toList(),
                    select(orm, CODE, ids.stream().map(id -> new Code(id + 5)).toList()));
        }
    }
}
