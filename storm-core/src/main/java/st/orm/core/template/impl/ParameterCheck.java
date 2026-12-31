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

import static java.util.Objects.requireNonNullElse;
import static java.util.stream.Collectors.joining;

import java.lang.invoke.MethodType;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import st.orm.PersistenceException;
import st.orm.core.spi.JsonString;
import st.orm.core.template.Column;
import st.orm.core.template.SqlDialect;
import st.orm.core.template.SqlTemplate.PositionalParameter;

/**
 * Asks the database which columns it does not compare with the values that Storm binds for them.
 *
 * <p>A database that checks the types of parameters has no operator for some pairs of types, such as a number and a
 * boolean. Which pairs these are depends on the types and operators that the database defines, and on the settings of the
 * driver, so the database is asked. A single statement answers for a table whose columns all fit.</p>
 *
 * @see SqlDialect#checksParameterTypes()
 * @since 1.18
 */
final class ParameterCheck {

    /** The start of the SQL states that refuse a statement for what it says. */
    private static final String STATEMENT_REFUSED = "42";

    /** The start of the SQL states that refuse a statement for a value it holds. */
    private static final String VALUE_REFUSED = "22";

    /** Stands for the state of a refusal that has none, which says nothing about the types. */
    private static final String UNKNOWN = "?";

    /** A value of each type that Storm binds. A column of another type is not checked. */
    private static final Map<Class<?>, Object> SAMPLES = Map.ofEntries(
            Map.entry(Boolean.class, true),
            Map.entry(Byte.class, (byte) 0),
            Map.entry(Short.class, (short) 0),
            Map.entry(Integer.class, 0),
            Map.entry(Long.class, 0L),
            Map.entry(Float.class, 0f),
            Map.entry(Double.class, 0d),
            Map.entry(BigDecimal.class, BigDecimal.ZERO),
            Map.entry(BigInteger.class, BigInteger.ZERO),
            Map.entry(String.class, ""),
            Map.entry(JsonString.class, new JsonString("{}")),
            Map.entry(UUID.class, new UUID(0, 0)),
            Map.entry(LocalDate.class, LocalDate.EPOCH),
            Map.entry(LocalTime.class, LocalTime.MIDNIGHT),
            Map.entry(LocalDateTime.class, LocalDate.EPOCH.atStartOfDay()),
            Map.entry(Instant.class, Instant.EPOCH),
            Map.entry(OffsetDateTime.class, Instant.EPOCH.atOffset(ZoneOffset.UTC)),
            Map.entry(ZonedDateTime.class, Instant.EPOCH.atZone(ZoneOffset.UTC)),
            Map.entry(ByteBuffer.class, ByteBuffer.allocate(0)));

    private final SchemaProbe probe;
    private final SqlDialect dialect;

    ParameterCheck(Connection connection, SqlDialect dialect) {
        this.probe = new SchemaProbe(connection, "Failed to check the types of the columns of a table.");
        this.dialect = dialect;
    }

    /**
     * Returns the columns that the database does not compare with a value of their type.
     *
     * @param table the name of the table as a statement names it.
     * @param columns the columns to check.
     * @return the columns that are refused, in the order given.
     * @throws PersistenceException if the database cannot answer, such as for a lost connection.
     */
    List<Column> findRefused(String table, List<Column> columns) {
        var checked = columns.stream().filter(column -> sample(column) != null).toList();
        if (checked.isEmpty()) {
            return List.of();
        }
        try (var ignore = probe.beginTransaction()) {
            if (compares(table, checked)) {
                return List.of();
            }
            return checked.stream()
                    .filter(column -> !compares(table, List.of(column)) && isReadable(table, column))
                    .toList();
        } catch (SQLException e) {
            throw new PersistenceException("Failed to check the types of the columns of a table.", e);
        }
    }

    /** Returns the value to compare a column with, or {@code null} for a column of a type that is not checked. */
    private static @Nullable Object sample(Column column) {
        if (column.valueType().isEnum() && column.parameterType() == String.class) {
            var constants = (Enum<?>[]) column.valueType().getEnumConstants();
            return constants.length == 0 ? null : constants[0].name();
        }
        return SAMPLES.get(MethodType.methodType(column.parameterType()).wrap().returnType());
    }

    /** Returns whether the database compares each of the columns with a value of its type. */
    private boolean compares(String table, List<Column> columns) {
        String conditions = columns.stream()
                .map(this::comparison)
                .collect(joining(" OR "));
        String state = findRefusal("SELECT 1 FROM %s WHERE 1 = 0 AND (%s)".formatted(table, conditions),
                IntStream.range(0, columns.size())
                        .mapToObj(index -> new PositionalParameter(index + 1, sample(columns.get(index))))
                        .toList());
        if (state.startsWith(VALUE_REFUSED)) {
            // The column takes no value of the type, except for a text, which it can refuse for what it says.
            return columns.stream().allMatch(column -> column.parameterType() == String.class);
        }
        return !state.startsWith(STATEMENT_REFUSED);
    }

    private String comparison(Column column) {
        String name = column.qualifiedName(dialect);
        if (ColumnComparison.storesJson(column)) {
            return dialect.jsonEquals(name, "?");
        }
        return "%s = %s".formatted(name, column.function() == null ? "?" : column.function() + "(?)");
    }

    /** Returns whether a column can be read at all. A column that cannot says nothing about its type. */
    private boolean isReadable(String table, Column column) {
        return findRefusal("SELECT %s FROM %s WHERE 1 = 0".formatted(column.qualifiedName(dialect), table), List.of())
                .isEmpty();
    }

    /** Returns the SQL state with which the database refuses a statement, and an empty text for one it accepts. */
    private String findRefusal(String sql, List<PositionalParameter> parameters) {
        try {
            return probe.select(sql,
                    statement -> PreparedStatementTemplateImpl.setParameters(statement, parameters, dialect),
                    resultSet -> "");
        } catch (SQLException e) {
            return requireNonNullElse(e.getSQLState(), UNKNOWN);
        }
    }
}
