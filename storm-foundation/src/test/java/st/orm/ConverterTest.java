package st.orm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class ConverterTest {

    record Money(BigDecimal amount) {}

    /** Maps no value to no value, in both directions. */
    static class MoneyConverter implements Converter<BigDecimal, Money> {

        @Override
        public @Nullable BigDecimal toDatabase(@Nullable Money value) {
            return value == null ? null : value.amount();
        }

        @Override
        public @Nullable Money fromDatabase(@Nullable BigDecimal dbValue) {
            return dbValue == null ? null : new Money(dbValue);
        }
    }

    /** Stores no value as an empty text, so neither method returns null. */
    static class TextConverter implements Converter<String, Money> {

        @Override
        public String toDatabase(@Nullable Money value) {
            return value == null ? "" : value.amount().toPlainString();
        }

        @Override
        public Money fromDatabase(@Nullable String dbValue) {
            return new Money(dbValue == null || dbValue.isEmpty() ? BigDecimal.ZERO : new BigDecimal(dbValue));
        }
    }

    /**
     * Kotlin refuses an override that returns a nullable type where the Java method does not declare one.
     */
    @Test
    void bothMethodsDeclareANullableResult() throws NoSuchMethodException {
        for (var method : new String[] {"toDatabase", "fromDatabase"}) {
            assertTrue(Converter.class.getMethod(method, Object.class).getAnnotatedReturnType()
                    .isAnnotationPresent(Nullable.class), method);
        }
    }

    @Test
    void aConverterCanReturnNull() {
        Converter<BigDecimal, Money> converter = new MoneyConverter();
        assertNull(converter.toDatabase(null));
        assertNull(converter.fromDatabase(null));
        assertEquals(new Money(BigDecimal.TEN), converter.fromDatabase(BigDecimal.TEN));
    }

    @Test
    void aConverterCanDeclareThatItNeverReturnsNull() {
        var converter = new TextConverter();
        assertEquals("", converter.toDatabase(null));
        assertEquals(new Money(BigDecimal.ZERO), converter.fromDatabase(null));
    }
}
