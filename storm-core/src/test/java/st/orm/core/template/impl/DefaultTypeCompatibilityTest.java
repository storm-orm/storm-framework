package st.orm.core.template.impl;

import static java.sql.Types.BIGINT;
import static java.sql.Types.BINARY;
import static java.sql.Types.BIT;
import static java.sql.Types.BLOB;
import static java.sql.Types.BOOLEAN;
import static java.sql.Types.CHAR;
import static java.sql.Types.CLOB;
import static java.sql.Types.DATE;
import static java.sql.Types.DECIMAL;
import static java.sql.Types.DISTINCT;
import static java.sql.Types.DOUBLE;
import static java.sql.Types.FLOAT;
import static java.sql.Types.INTEGER;
import static java.sql.Types.LONGVARBINARY;
import static java.sql.Types.LONGVARCHAR;
import static java.sql.Types.NCHAR;
import static java.sql.Types.NCLOB;
import static java.sql.Types.NUMERIC;
import static java.sql.Types.NVARCHAR;
import static java.sql.Types.OTHER;
import static java.sql.Types.REAL;
import static java.sql.Types.SMALLINT;
import static java.sql.Types.TIME;
import static java.sql.Types.TIMESTAMP;
import static java.sql.Types.TIMESTAMP_WITH_TIMEZONE;
import static java.sql.Types.TINYINT;
import static java.sql.Types.VARBINARY;
import static java.sql.Types.VARCHAR;
import static org.junit.jupiter.api.Assertions.assertEquals;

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
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import st.orm.core.template.impl.TypeCompatibility.Compatibility;

/**
 * Tests for {@link DefaultTypeCompatibility} covering all type mapping categories:
 * enum types, numeric cross-category conversions, unknown types, and all registered
 * Java-to-SQL type mappings.
 */
class DefaultTypeCompatibilityTest {

    private final DefaultTypeCompatibility compatibility = DefaultTypeCompatibility.INSTANCE;

    // Enum type tests

    enum TestEnum { VALUE_A, VALUE_B }

    @Test
    void testEnumWithCharIsCompatible() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(TestEnum.class, CHAR, "CHAR"));
    }

    @Test
    void testEnumWithVarcharIsCompatible() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(TestEnum.class, VARCHAR, "VARCHAR"));
    }

    @Test
    void testEnumWithNcharIsCompatible() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(TestEnum.class, NCHAR, "NCHAR"));
    }

    @Test
    void testEnumWithNvarcharIsCompatible() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(TestEnum.class, NVARCHAR, "NVARCHAR"));
    }

    @Test
    void testAnEnumIsCheckedAsItsName() {
        // An enum that is stored by its ordinal is checked as an Integer.
        for (var sqlType : List.of(JDBCType.TINYINT, JDBCType.SMALLINT, JDBCType.INTEGER, JDBCType.BIGINT, JDBCType.DECIMAL)) {
            assertEquals(Compatibility.INCOMPATIBLE,
                    compatibility.check(TestEnum.class, sqlType.getVendorTypeNumber(), sqlType.getName()), sqlType::getName);
        }
    }

    @Test
    void testEnumWithBlobIsIncompatible() {
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.check(TestEnum.class, BLOB, "BLOB"));
    }

    @Test
    void testEnumWithTimestampIsIncompatible() {
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.check(TestEnum.class, TIMESTAMP, "TIMESTAMP"));
    }

    // Unknown Java type tests

    @Test
    void testUnknownJavaTypeIsCompatible() {
        // Unknown Java types should be treated as compatible to avoid false positives.
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(Object.class, VARCHAR, "VARCHAR"));
    }

    @Test
    void testCustomClassIsCompatible() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(DefaultTypeCompatibilityTest.class, INTEGER, "INTEGER"));
    }

    // Boolean type tests

    @Test
    void testPrimitiveBooleanWithBooleanType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(boolean.class, BOOLEAN, "BOOLEAN"));
    }

    @Test
    void testBoxedBooleanWithBitType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(Boolean.class, BIT, "BIT"));
    }

    @Test
    void testBooleanWithTinyintType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(boolean.class, TINYINT, "TINYINT"));
    }

    @Test
    void testBooleanWithANumberThatHoldsAFlag() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(boolean.class, NUMERIC, "NUMBER"));
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(Boolean.class, DECIMAL, "NUMBER"));
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(boolean.class, BIGINT, "BIGINT"));
    }

    @Test
    void testBooleanWithVarcharIsIncompatible() {
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.check(boolean.class, VARCHAR, "VARCHAR"));
    }

    // Integer type tests

    @Test
    void testIntWithIntegerType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(int.class, INTEGER, "INTEGER"));
    }

    @Test
    void testIntegerWithBigintType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(Integer.class, BIGINT, "BIGINT"));
    }

    @Test
    void testIntWithDecimalType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(int.class, DECIMAL, "DECIMAL"));
    }

    @Test
    void testIntWithFloatTypeIsNarrowing() {
        // Integer to FLOAT is a numeric cross-category conversion.
        assertEquals(Compatibility.NARROWING, compatibility.check(int.class, FLOAT, "FLOAT"));
    }

    @Test
    void testIntWithDoubleTypeIsNarrowing() {
        assertEquals(Compatibility.NARROWING, compatibility.check(int.class, DOUBLE, "DOUBLE"));
    }

    @Test
    void testIntWithVarcharIsIncompatible() {
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.check(int.class, VARCHAR, "VARCHAR"));
    }

    // Long type tests

    @Test
    void testLongWithBigintType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(long.class, BIGINT, "BIGINT"));
    }

    @Test
    void testLongWithIntegerType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(Long.class, INTEGER, "INTEGER"));
    }

    @Test
    void testLongWithFloatIsNarrowing() {
        assertEquals(Compatibility.NARROWING, compatibility.check(long.class, FLOAT, "FLOAT"));
    }

    // Float type tests

    @Test
    void testFloatWithRealType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(float.class, REAL, "REAL"));
    }

    @Test
    void testFloatWithDoubleType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(Float.class, DOUBLE, "DOUBLE"));
    }

    @Test
    void testFloatWithIntegerIsNarrowing() {
        assertEquals(Compatibility.NARROWING, compatibility.check(float.class, INTEGER, "INTEGER"));
    }

    // Double type tests

    @Test
    void testDoubleWithDoubleType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(double.class, DOUBLE, "DOUBLE"));
    }

    @Test
    void testDoubleWithRealType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(Double.class, REAL, "REAL"));
    }

    @Test
    void testDoubleWithBigintIsNarrowing() {
        assertEquals(Compatibility.NARROWING, compatibility.check(double.class, BIGINT, "BIGINT"));
    }

    // Byte type tests

    @Test
    void testByteWithTinyintType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(byte.class, TINYINT, "TINYINT"));
    }

    @Test
    void testByteWithFloatIsNarrowing() {
        assertEquals(Compatibility.NARROWING, compatibility.check(Byte.class, FLOAT, "FLOAT"));
    }

    // Short type tests

    @Test
    void testShortWithSmallintType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(short.class, SMALLINT, "SMALLINT"));
    }

    @Test
    void testShortWithDoubleIsNarrowing() {
        assertEquals(Compatibility.NARROWING, compatibility.check(Short.class, DOUBLE, "DOUBLE"));
    }

    // String type tests

    @Test
    void testStringWithVarcharType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(String.class, VARCHAR, "VARCHAR"));
    }

    @Test
    void testStringWithCharType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(String.class, CHAR, "CHAR"));
    }

    @Test
    void testStringWithClobType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(String.class, CLOB, "CLOB"));
    }

    @Test
    void testStringWithNclobType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(String.class, NCLOB, "NCLOB"));
    }

    @Test
    void testStringWithLongvarcharType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(String.class, LONGVARCHAR, "LONGVARCHAR"));
    }

    @Test
    void testStringWithIntegerIsIncompatible() {
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.check(String.class, INTEGER, "INTEGER"));
    }

    // Date/time type tests

    @Test
    void testLocalDateWithDateType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(LocalDate.class, DATE, "DATE"));
    }

    @Test
    void testAColumnIsCheckedByTheNameItIsDeclaredWithAsWell() {
        // A database whose DATE holds a time as well.
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(LocalDate.class, TIMESTAMP, "DATE"));
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(LocalDateTime.class, TIMESTAMP, "DATE"));
        // A driver that reports every type it does not know as text.
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(LocalDate.class, VARCHAR, "date"));
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(LocalDateTime.class, VARCHAR, "TIMESTAMP"));
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(ByteBuffer.class, VARCHAR, "BLOB"));
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.check(LocalDate.class, VARCHAR, "TIMESTAMP"));
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.check(LocalDate.class, VARCHAR, "TEXT"));
    }

    @Test
    void testATypeOfWhichOnlyTheNameTellsIsCheckedByItsName() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(double.class, 101, "DOUBLE"));
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.check(LocalDate.class, 101, "DOUBLE"));
    }

    @Test
    void testATypeThatNothingTellsIsNotRefused() {
        // A column of a view without a type.
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(LocalDate.class, VARCHAR, ""));
        // A domain, whose type the driver does not report.
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(String.class, DISTINCT, "email"));
    }

    @Test
    void testATypeJdbcDoesNotDefineIsNotRefused() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(Instant.class, -155, "datetimeoffset"));
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(double.class, 101, "BINARY_DOUBLE"));
    }

    @Test
    void testLocalDateWithTimestampIsIncompatible() {
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.check(LocalDate.class, TIMESTAMP, "TIMESTAMP"));
    }

    @Test
    void testLocalTimeWithTimeType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(LocalTime.class, TIME, "TIME"));
    }

    @Test
    void testLocalDateTimeWithTimestampType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(LocalDateTime.class, TIMESTAMP, "TIMESTAMP"));
    }

    @Test
    void testLocalDateTimeWithTimestampWithTimezoneType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(LocalDateTime.class, TIMESTAMP_WITH_TIMEZONE, "TIMESTAMP_WITH_TIMEZONE"));
    }

    @Test
    void testInstantWithTimestampType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(Instant.class, TIMESTAMP, "TIMESTAMP"));
    }

    @Test
    void testOffsetDateTimeWithTimestampType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(OffsetDateTime.class, TIMESTAMP, "TIMESTAMP"));
    }

    @Test
    void testZonedDateTimeWithTimestampType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(ZonedDateTime.class, TIMESTAMP, "TIMESTAMP"));
    }

    // UUID type tests

    @Test
    void testUuidWithVarcharType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(UUID.class, VARCHAR, "VARCHAR"));
    }

    @Test
    void testUuidWithBinaryIsIncompatible() {
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.check(UUID.class, BINARY, "BINARY"));
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.check(UUID.class, VARBINARY, "VARBINARY"));
        // A driver that reports a UUID as the bytes it is stored in, and returns it as a UUID.
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(UUID.class, BINARY, "UUID"));
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.check(Integer.class, BINARY, "UUID"));
    }

    @Test
    void testUuidWithOtherTypeNameUuid() {
        // Special case: UUID stored as native database type (OTHER with type name "uuid").
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(UUID.class, OTHER, "uuid"));
    }

    @Test
    void testUuidWithOtherTypeNameUuidCaseInsensitive() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(UUID.class, OTHER, "UUID"));
    }

    @Test
    void testUuidWithAnotherTypeOfTheDatabaseIsIncompatible() {
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.check(UUID.class, OTHER, "inet"));
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.check(UUID.class, OTHER, "json"));
    }

    @Test
    void testUuidWithALongTextIsCompatible() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(UUID.class, LONGVARCHAR, "TEXT"));
    }

    @Test
    void testAJsonColumnThatIsReportedAsATextTakesAText() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(String.class, LONGVARCHAR, "JSON"));
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.check(UUID.class, LONGVARCHAR, "JSON"));
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.check(TestEnum.class, LONGVARCHAR, "JSON"));
    }

    @Test
    void testUuidWithIntegerIsIncompatible() {
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.check(UUID.class, INTEGER, "INTEGER"));
    }

    // BigDecimal type tests

    @Test
    void testBigDecimalWithDecimalType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(BigDecimal.class, DECIMAL, "DECIMAL"));
    }

    @Test
    void testBigDecimalWithNumericType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(BigDecimal.class, NUMERIC, "NUMERIC"));
    }

    @Test
    void testBigDecimalWithIntegerType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(BigDecimal.class, INTEGER, "INTEGER"));
    }

    @Test
    void testBigDecimalWithVarcharIsIncompatible() {
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.check(BigDecimal.class, VARCHAR, "VARCHAR"));
    }

    // BigInteger type tests

    @Test
    void testBigIntegerWithBigintType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(BigInteger.class, BIGINT, "BIGINT"));
    }

    @Test
    void testBigIntegerWithVarcharIsIncompatible() {
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.check(BigInteger.class, VARCHAR, "VARCHAR"));
    }

    // ByteBuffer type tests

    @Test
    void testByteBufferWithBinaryType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(ByteBuffer.class, BINARY, "BINARY"));
    }

    @Test
    void testByteBufferWithVarbinaryType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(ByteBuffer.class, VARBINARY, "VARBINARY"));
    }

    @Test
    void testByteBufferWithLongvarbinaryType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(ByteBuffer.class, LONGVARBINARY, "LONGVARBINARY"));
    }

    @Test
    void testByteBufferWithBlobType() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(ByteBuffer.class, BLOB, "BLOB"));
    }

    @Test
    void testByteBufferWithVarcharIsIncompatible() {
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.check(ByteBuffer.class, VARCHAR, "VARCHAR"));
    }

    // Whole numbers in a type that holds them exactly

    @Test
    void testASmallerWholeNumberIsNotNarrowed() {
        for (Class<?> javaType : List.of(long.class, Long.class, BigInteger.class, float.class, double.class)) {
            assertEquals(Compatibility.COMPATIBLE, compatibility.check(javaType, SMALLINT, "SMALLINT"), javaType::getName);
            assertEquals(Compatibility.COMPATIBLE, compatibility.check(javaType, TINYINT, "TINYINT"), javaType::getName);
        }
        assertEquals(Compatibility.COMPATIBLE, compatibility.check(double.class, INTEGER, "INTEGER"));
        assertEquals(Compatibility.NARROWING, compatibility.check(float.class, INTEGER, "INTEGER"));
        assertEquals(Compatibility.NARROWING, compatibility.check(double.class, BIGINT, "BIGINT"));
    }

    @Test
    void testAnEnumFitsEveryText() {
        for (var sqlType : List.of(JDBCType.LONGVARCHAR, JDBCType.LONGNVARCHAR, JDBCType.CLOB, JDBCType.NCLOB)) {
            assertEquals(Compatibility.COMPATIBLE,
                    compatibility.check(TestEnum.class, sqlType.getVendorTypeNumber(), sqlType.getName()), sqlType::getName);
        }
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.check(TestEnum.class, DOUBLE, "DOUBLE"));
    }

    // The result of a query, which is only read

    @Test
    void testAResultFitsWhatAColumnFits() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.checkResult(LocalDate.class, DATE, "DATE"));
        assertEquals(Compatibility.COMPATIBLE, compatibility.checkResult(TestEnum.class, VARCHAR, "VARCHAR"));
        assertEquals(Compatibility.NARROWING, compatibility.checkResult(Integer.class, DOUBLE, "DOUBLE"));
    }

    @Test
    void testTheNameOfAnEnumIsReadFromATextOnly() {
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.checkResult(TestEnum.class, INTEGER, "INTEGER"));
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.checkResult(TestEnum.class, DATE, "DATE"));
        assertEquals(Compatibility.COMPATIBLE, compatibility.checkResult(TestEnum.class, OTHER, "status"));
    }

    @Test
    void testEveryResultIsReadAsAString() {
        for (var sqlType : List.of(JDBCType.INTEGER, JDBCType.DATE, JDBCType.BOOLEAN, JDBCType.ARRAY, JDBCType.OTHER)) {
            assertEquals(Compatibility.COMPATIBLE,
                    compatibility.checkResult(String.class, sqlType.getVendorTypeNumber(), sqlType.getName()), sqlType::getName);
        }
    }

    @Test
    void testADateAndATimestampAreReadAsEachOther() {
        for (Class<?> javaType : List.of(LocalDate.class, LocalDateTime.class, Instant.class, OffsetDateTime.class,
                ZonedDateTime.class)) {
            for (var sqlType : List.of(JDBCType.DATE, JDBCType.TIMESTAMP, JDBCType.TIMESTAMP_WITH_TIMEZONE)) {
                assertEquals(Compatibility.COMPATIBLE,
                        compatibility.checkResult(javaType, sqlType.getVendorTypeNumber(), sqlType.getName()),
                        () -> javaType.getSimpleName() + " from " + sqlType);
            }
        }
        assertEquals(Compatibility.COMPATIBLE, compatibility.checkResult(LocalTime.class, TIMESTAMP, "TIMESTAMP"));
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.checkResult(LocalTime.class, DATE, "DATE"));
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.checkResult(LocalDate.class, TIME, "TIME"));
    }

    @Test
    void testATextIsConvertedWhereItsValueAllowsIt() {
        for (Class<?> javaType : List.of(Integer.class, BigDecimal.class, boolean.class, LocalDate.class, Instant.class,
                LocalTime.class)) {
            assertEquals(Compatibility.CONVERTED, compatibility.checkResult(javaType, VARCHAR, "VARCHAR"), javaType::getName);
        }
        assertEquals(Compatibility.CONVERTED, compatibility.checkResult(UUID.class, CLOB, "CLOB"));
        assertEquals(Compatibility.COMPATIBLE, compatibility.checkResult(ByteBuffer.class, VARCHAR, "VARCHAR"));
    }

    @Test
    void testAFlagAndANumberAreConvertedWhereTheDriverDoes() {
        assertEquals(Compatibility.CONVERTED, compatibility.checkResult(Integer.class, BIT, "BIT"));
        assertEquals(Compatibility.CONVERTED, compatibility.checkResult(long.class, BOOLEAN, "BOOLEAN"));
        assertEquals(Compatibility.CONVERTED, compatibility.checkResult(boolean.class, DOUBLE, "DOUBLE"));
        assertEquals(Compatibility.CONVERTED, compatibility.checkResult(Boolean.class, REAL, "REAL"));
    }

    @Test
    void testAResultThatCanNeverBeReadIsIncompatible() {
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.checkResult(Integer.class, DATE, "DATE"));
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.checkResult(LocalDate.class, INTEGER, "INTEGER"));
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.checkResult(boolean.class, DATE, "DATE"));
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.checkResult(UUID.class, VARBINARY, "VARBINARY"));
        assertEquals(Compatibility.INCOMPATIBLE, compatibility.checkResult(TestEnum.class, DATE, "DATE"));
    }

    @Test
    void testATypeOfTheDatabaseItselfIsNotRefusedInAResult() {
        assertEquals(Compatibility.COMPATIBLE, compatibility.checkResult(LocalDate.class, OTHER, "variant"));
        assertEquals(Compatibility.COMPATIBLE, compatibility.checkResult(Integer.class, -156, "sql_variant"));
    }
}
