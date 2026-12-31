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

import static java.sql.Types.ARRAY;
import static java.sql.Types.BIGINT;
import static java.sql.Types.BINARY;
import static java.sql.Types.BIT;
import static java.sql.Types.BLOB;
import static java.sql.Types.BOOLEAN;
import static java.sql.Types.CHAR;
import static java.sql.Types.CLOB;
import static java.sql.Types.DATALINK;
import static java.sql.Types.DATE;
import static java.sql.Types.DECIMAL;
import static java.sql.Types.DOUBLE;
import static java.sql.Types.FLOAT;
import static java.sql.Types.INTEGER;
import static java.sql.Types.LONGNVARCHAR;
import static java.sql.Types.LONGVARBINARY;
import static java.sql.Types.LONGVARCHAR;
import static java.sql.Types.NCHAR;
import static java.sql.Types.NCLOB;
import static java.sql.Types.NUMERIC;
import static java.sql.Types.NVARCHAR;
import static java.sql.Types.OTHER;
import static java.sql.Types.REAL;
import static java.sql.Types.REF;
import static java.sql.Types.REF_CURSOR;
import static java.sql.Types.ROWID;
import static java.sql.Types.SMALLINT;
import static java.sql.Types.SQLXML;
import static java.sql.Types.STRUCT;
import static java.sql.Types.TIME;
import static java.sql.Types.TIMESTAMP;
import static java.sql.Types.TIMESTAMP_WITH_TIMEZONE;
import static java.sql.Types.TIME_WITH_TIMEZONE;
import static java.sql.Types.TINYINT;
import static java.sql.Types.VARBINARY;
import static java.sql.Types.VARCHAR;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.sql.JDBCType;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Default implementation of {@link TypeCompatibility} that covers common Java-to-SQL type mappings.
 *
 * <p>Unknown Java types, and SQL types that neither a code nor a name of JDBC tells, are treated as compatible to
 * avoid false positives for types that are handled by custom converters or database-specific extensions.</p>
 *
 * <p>Numeric cross-category conversions (e.g., Java {@code Integer} mapped to SQL {@code FLOAT}) are reported as
 * {@link Compatibility#NARROWING} rather than {@link Compatibility#INCOMPATIBLE}, since JDBC handles the conversion
 * transparently but there may be precision or range differences.</p>
 *
 * @since 1.9
 */
final class DefaultTypeCompatibility implements TypeCompatibility {

    /** All numeric SQL type codes. */
    private static final Set<Integer> NUMERIC_SQL_TYPES = Set.of(
            TINYINT, SMALLINT, INTEGER, BIGINT, FLOAT, DOUBLE, REAL, DECIMAL, NUMERIC);

    /** Java types that are numeric. */
    private static final Set<Class<?>> NUMERIC_JAVA_TYPES = Set.of(
            byte.class, Byte.class,
            short.class, Short.class,
            int.class, Integer.class,
            long.class, Long.class,
            float.class, Float.class,
            double.class, Double.class,
            BigDecimal.class, BigInteger.class);

    /** The SQL types that hold a text. */
    private static final Set<Integer> TEXT_SQL_TYPES = Set.of(
            CHAR, VARCHAR, LONGVARCHAR, NCHAR, NVARCHAR, LONGNVARCHAR, CLOB, NCLOB);

    /** The SQL types that hold a date. */
    private static final Set<Integer> DATE_SQL_TYPES = Set.of(DATE, TIMESTAMP, TIMESTAMP_WITH_TIMEZONE);

    /** Java types that hold a date. */
    private static final Set<Class<?>> DATE_JAVA_TYPES = Set.of(
            LocalDate.class, LocalDateTime.class, Instant.class, OffsetDateTime.class, ZonedDateTime.class);

    /**
     * The type codes that say what a column holds. The others are the codes of a database's own, and the codes for a
     * type whose name alone tells, such as a domain. The set is fixed, so that a type is judged the same on every JDK.
     */
    private static final Set<Integer> KNOWN_SQL_TYPES = Set.of(
            BIT, BOOLEAN, TINYINT, SMALLINT, INTEGER, BIGINT, FLOAT, REAL, DOUBLE, DECIMAL, NUMERIC,
            CHAR, VARCHAR, LONGVARCHAR, NCHAR, NVARCHAR, LONGNVARCHAR, CLOB, NCLOB,
            DATE, TIME, TIME_WITH_TIMEZONE, TIMESTAMP, TIMESTAMP_WITH_TIMEZONE,
            BINARY, VARBINARY, LONGVARBINARY, BLOB,
            ARRAY, STRUCT, REF, REF_CURSOR, ROWID, DATALINK, SQLXML, OTHER);

    /** The type of the database's own for a UUID, for which JDBC has no code. A driver reports it by its name alone. */
    private static final int NATIVE_UUID = Integer.MIN_VALUE;

    /** The known type codes by the name that JDBC gives them, and the type for a UUID. */
    private static final Map<String, Integer> SQL_TYPES_BY_NAME = Stream.concat(
                    KNOWN_SQL_TYPES.stream().map(type -> Map.entry(JDBCType.valueOf(type).getName(), type)),
                    Stream.of(Map.entry("UUID", NATIVE_UUID)))
            .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));

    static final DefaultTypeCompatibility INSTANCE = new DefaultTypeCompatibility();

    private final Map<Class<?>, Set<Integer>> compatibilityMap;

    DefaultTypeCompatibility() {
        Map<Class<?>, Set<Integer>> map = new HashMap<>();

        // Boolean types. A database without a boolean column type keeps a flag in a number.
        Set<Integer> booleanTypes = Set.of(BIT, BOOLEAN, TINYINT, SMALLINT, INTEGER, BIGINT, DECIMAL, NUMERIC);
        map.put(boolean.class, booleanTypes);
        map.put(Boolean.class, booleanTypes);

        // Byte types.
        Set<Integer> byteTypes = Set.of(TINYINT, SMALLINT, INTEGER, DECIMAL, NUMERIC);
        map.put(byte.class, byteTypes);
        map.put(Byte.class, byteTypes);

        // Short types.
        Set<Integer> shortTypes = Set.of(TINYINT, SMALLINT, INTEGER, DECIMAL, NUMERIC);
        map.put(short.class, shortTypes);
        map.put(Short.class, shortTypes);

        // Integer types.
        Set<Integer> intTypes = Set.of(TINYINT, SMALLINT, INTEGER, BIGINT, DECIMAL, NUMERIC);
        map.put(int.class, intTypes);
        map.put(Integer.class, intTypes);

        // Long types.
        Set<Integer> longTypes = Set.of(TINYINT, SMALLINT, INTEGER, BIGINT, DECIMAL, NUMERIC);
        map.put(long.class, longTypes);
        map.put(Long.class, longTypes);

        // Float types, with the whole numbers that a float holds exactly.
        Set<Integer> floatTypes = Set.of(TINYINT, SMALLINT, REAL, FLOAT, DOUBLE, DECIMAL, NUMERIC);
        map.put(float.class, floatTypes);
        map.put(Float.class, floatTypes);

        // Double types, with the whole numbers that a double holds exactly.
        Set<Integer> doubleTypes = Set.of(TINYINT, SMALLINT, INTEGER, FLOAT, DOUBLE, DECIMAL, NUMERIC, REAL);
        map.put(double.class, doubleTypes);
        map.put(Double.class, doubleTypes);

        // String types.
        map.put(String.class, TEXT_SQL_TYPES);

        // Date/time types.
        map.put(LocalDate.class, Set.of(DATE));
        map.put(LocalTime.class, Set.of(TIME));
        map.put(LocalDateTime.class, Set.of(TIMESTAMP, TIMESTAMP_WITH_TIMEZONE));
        map.put(Instant.class, Set.of(TIMESTAMP, TIMESTAMP_WITH_TIMEZONE));
        map.put(OffsetDateTime.class, Set.of(TIMESTAMP, TIMESTAMP_WITH_TIMEZONE));
        map.put(ZonedDateTime.class, Set.of(TIMESTAMP, TIMESTAMP_WITH_TIMEZONE));

        // UUID type: stored as a text, or in the type the database has for it.
        map.put(UUID.class, Set.of(CHAR, VARCHAR, LONGVARCHAR, NCHAR, NVARCHAR, LONGNVARCHAR, NATIVE_UUID));

        // BigDecimal/BigInteger types.
        map.put(BigDecimal.class, Set.of(DECIMAL, NUMERIC, FLOAT, DOUBLE, REAL, INTEGER, BIGINT, TINYINT, SMALLINT));
        map.put(BigInteger.class, Set.of(DECIMAL, NUMERIC, BIGINT, INTEGER, SMALLINT, TINYINT));

        // Binary types (ByteBuffer is always hydrated as read-only).
        map.put(ByteBuffer.class, Set.of(BINARY, VARBINARY, LONGVARBINARY, BLOB));

        this.compatibilityMap = Map.copyOf(map);
    }

    /**
     * Checks the type the driver reports, and the type its name stands for where the two differ. A driver reports a
     * {@code DATE} that holds a time as well as {@code TIMESTAMP}, and the driver of a database that types values
     * rather than columns reports a {@code DATE} as {@code VARCHAR}. The name is what the column was declared with.
     */
    @Override
    public Compatibility check(Class<?> javaType, int sqlType, String sqlTypeName) {
        if (sqlTypeName.equalsIgnoreCase("JSON") && (javaType.isEnum() || javaType == UUID.class)) {
            // A driver can report JSON as a text, but a bare name is not a JSON document.
            return Compatibility.INCOMPATIBLE;
        }
        return check(javaType, sqlType, sqlTypeName, this::checkColumn);
    }

    @Override
    public Compatibility checkResult(Class<?> javaType, int sqlType, String sqlTypeName) {
        return check(javaType, sqlType, sqlTypeName, this::checkResult);
    }

    private static Compatibility check(Class<?> javaType, int sqlType, String sqlTypeName,
                                       BiFunction<Class<?>, Integer, Compatibility> check) {
        Integer namedType = SQL_TYPES_BY_NAME.get(sqlTypeName.toUpperCase(Locale.ROOT));
        if (sqlTypeName.isEmpty() || (!KNOWN_SQL_TYPES.contains(sqlType) && namedType == null)) {
            // Nothing says what the column holds. Skip validation to avoid false positives.
            return Compatibility.COMPATIBLE;
        }
        if (!KNOWN_SQL_TYPES.contains(sqlType)) {
            return check.apply(javaType, namedType);
        }
        Compatibility compatibility = check.apply(javaType, sqlType);
        return compatibility == Compatibility.INCOMPATIBLE && namedType != null
                ? check.apply(javaType, namedType)
                : compatibility;
    }

    /**
     * Checks a column that is written as well as read.
     */
    private Compatibility checkColumn(Class<?> javaType, int sqlType) {
        Set<Integer> compatibleTypes = javaType.isEnum() ? TEXT_SQL_TYPES : compatibilityMap.get(javaType);
        if (compatibleTypes == null) {
            // Unknown type: skip validation to avoid false positives (may use a converter).
            return Compatibility.COMPATIBLE;
        }
        if (compatibleTypes.contains(sqlType)) {
            return Compatibility.COMPATIBLE;
        }
        // Numeric cross-category: JDBC handles the conversion, but precision or range may differ.
        if (NUMERIC_JAVA_TYPES.contains(javaType) && NUMERIC_SQL_TYPES.contains(sqlType)) {
            return Compatibility.NARROWING;
        }
        return Compatibility.INCOMPATIBLE;
    }

    /**
     * Checks a column that is only read. What a column can be mapped to can be read from it.
     */
    private Compatibility checkResult(Class<?> javaType, int sqlType) {
        Compatibility compatibility = checkColumn(javaType, sqlType);
        if (compatibility != Compatibility.INCOMPATIBLE) {
            return compatibility;
        }
        // Every value has a text, and a type of the database's own does not tell what it can be read as.
        if (javaType == String.class || sqlType == OTHER) {
            return Compatibility.COMPATIBLE;
        }
        // A date is the day of a timestamp, and a timestamp is the start of a day.
        if (DATE_SQL_TYPES.contains(sqlType)
                && (DATE_JAVA_TYPES.contains(javaType) || javaType == LocalTime.class && sqlType != DATE)) {
            return Compatibility.COMPATIBLE;
        }
        if (TEXT_SQL_TYPES.contains(sqlType)) {
            return javaType == ByteBuffer.class ? Compatibility.COMPATIBLE : Compatibility.CONVERTED;
        }
        // Drivers differ in whether they read a flag as a number, and a fraction as a flag.
        boolean flagAsNumber = NUMERIC_JAVA_TYPES.contains(javaType) && Set.of(BIT, BOOLEAN).contains(sqlType);
        boolean numberAsFlag = Set.of(boolean.class, Boolean.class).contains(javaType)
                && NUMERIC_SQL_TYPES.contains(sqlType);
        return flagAsNumber || numberAsFlag ? Compatibility.CONVERTED : Compatibility.INCOMPATIBLE;
    }
}
