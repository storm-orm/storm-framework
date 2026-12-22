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
import static org.junit.jupiter.api.Assertions.assertNull;
import static st.orm.core.template.TemplateString.raw;
import static st.orm.core.template.impl.TextSharing.FROM_ROW;
import static st.orm.core.template.impl.TextSharing.MAX_LENGTH;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.core.IntegrationConfig;
import st.orm.core.template.ORMTemplate;

/**
 * The text columns of a query's rows: from the row at which a result shares its text, a value that repeats in a
 * column is one instance. The connection hands out a new {@code String} for every value read, as a driver does that
 * decodes the rows it receives, so that an instance two rows share is one the query shared.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
class TextSharingIntegrationTest {

    private static final int ROWS = 1000;

    @Autowired
    private DataSource dataSource;

    record Row(Integer id, @Nullable String text) {}

    enum Parity { EVEN, ODD }

    record ParityRow(Integer id, Parity parity) {}

    @Test
    void aRepeatedValueIsOneInstanceFromTheRowTheResultSharesItsText() throws Exception {
        List<Row> rows = read("'City ' || MOD(X, 4)", ROWS, Row.class);
        assertEquals(ROWS, rows.size());
        for (Row row : rows) {
            assertEquals("City " + row.id() % 4, row.text());
        }
        assertEquals(FROM_ROW - 1, instances(rows.subList(0, FROM_ROW - 1)));
        assertEquals(4, instances(rows.subList(FROM_ROW - 1, ROWS)));
    }

    @Test
    void aResultThatEndsBeforeThatRowSharesNothing() throws Exception {
        List<Row> rows = read("'City ' || MOD(X, 4)", FROM_ROW - 1, Row.class);
        assertEquals(FROM_ROW - 1, instances(rows));
    }

    @Test
    void aColumnOfUniqueValuesIsReadAsItIs() throws Exception {
        List<Row> rows = read("'Owner ' || X", ROWS, Row.class);
        for (Row row : rows) {
            assertEquals("Owner " + row.id(), row.text());
        }
        assertEquals(ROWS, instances(rows));
    }

    @Test
    void aLongValueIsNotShared() throws Exception {
        String text = "x".repeat(MAX_LENGTH + 1);
        List<Row> rows = read("REPEAT('x', %d)".formatted(MAX_LENGTH + 1), ROWS, Row.class);
        for (Row row : rows) {
            assertEquals(text, row.text());
        }
        assertEquals(ROWS, instances(rows));
    }

    @Test
    void nullStaysNullAmongSharedValues() throws Exception {
        List<Row> rows = read("CASE WHEN MOD(X, 2) = 0 THEN 'even' END", ROWS, Row.class);
        for (Row row : rows) {
            if (row.id() % 2 == 0) {
                assertEquals("even", row.text());
            } else {
                assertNull(row.text());
            }
        }
        assertEquals(1, instances(rows.subList(FROM_ROW - 1, ROWS)));
    }

    @Test
    void multiByteTextIsReadAsStored() throws Exception {
        List<Row> rows = read("'Zoë from 東京 ' || MOD(X, 3)", ROWS, Row.class);
        for (Row row : rows) {
            assertEquals("Zoë from 東京 " + row.id() % 3, row.text());
        }
        assertEquals(3, instances(rows.subList(FROM_ROW - 1, ROWS)));
    }

    @Test
    void aResultOfOneTextColumnIsShared() throws Exception {
        List<String> values;
        try (var connection = dataSource.getConnection()) {
            values = ORMTemplate.of(decoding(connection))
                    .query(raw("SELECT 'City ' || MOD(X, 4) FROM SYSTEM_RANGE(1, %d) ORDER BY X".formatted(ROWS)))
                    .getResultList(String.class);
        }
        assertEquals(ROWS, values.size());
        Set<String> shared = Collections.newSetFromMap(new IdentityHashMap<>());
        shared.addAll(values.subList(FROM_ROW - 1, ROWS));
        assertEquals(4, shared.size());
    }

    @Test
    void anEnumColumnIsMappedToItsConstant() throws Exception {
        List<ParityRow> rows = read("CASE WHEN MOD(X, 2) = 0 THEN 'EVEN' ELSE 'ODD' END", ROWS, ParityRow.class);
        assertEquals(ROWS, rows.size());
        for (ParityRow row : rows) {
            assertEquals(row.id() % 2 == 0 ? Parity.EVEN : Parity.ODD, row.parity());
        }
    }

    /** Reads the given number of rows of an id and the given text expression, in the order of the id. */
    private <T> List<T> read(String text, int rows, Class<T> type) throws Exception {
        try (var connection = dataSource.getConnection()) {
            return ORMTemplate.of(decoding(connection))
                    .query(raw("SELECT X, %s FROM SYSTEM_RANGE(1, %d) ORDER BY X".formatted(text, rows)))
                    .getResultList(type);
        }
    }

    /** Returns the number of {@code String} instances the rows hold. */
    private static int instances(List<Row> rows) {
        Set<String> instances = Collections.newSetFromMap(new IdentityHashMap<>());
        rows.stream().map(Row::text).filter(Objects::nonNull).forEach(instances::add);
        return instances.size();
    }

    /** Wraps the connection so that every text value read from its result sets is an instance of its own. */
    private static Connection decoding(Connection connection) {
        return (Connection) proxy(connection, Connection.class);
    }

    private static Object proxy(Object target, Class<?> type) {
        InvocationHandler handler = (proxyInstance, method, arguments) -> {
            Object result;
            try {
                result = method.invoke(target, arguments);
            } catch (InvocationTargetException e) {
                throw e.getTargetException();
            }
            if (result instanceof String text && type == ResultSet.class) {
                return new String(text.toCharArray());
            }
            if (result instanceof ResultSet resultSet) {
                return proxy(resultSet, ResultSet.class);
            }
            if (result instanceof PreparedStatement statement) {
                return proxy(statement, PreparedStatement.class);
            }
            return result;
        };
        return Proxy.newProxyInstance(TextSharingIntegrationTest.class.getClassLoader(), new Class<?>[] {type},
                handler);
    }
}
