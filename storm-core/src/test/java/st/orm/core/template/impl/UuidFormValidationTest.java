package st.orm.core.template.impl;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.UuidType.BINARY;
import static st.orm.UuidType.NATIVE;
import static st.orm.UuidType.TEXT;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import st.orm.Convert;
import st.orm.Converter;
import st.orm.Data;
import st.orm.DbTable;
import st.orm.DbUuid;
import st.orm.Discriminator;
import st.orm.Entity;
import st.orm.FK;
import st.orm.PK;
import st.orm.Projected;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.Ref;
import st.orm.SqlTemplateException;

/**
 * Tests where {@link DbUuid} applies, and that a column has one form wherever it is declared.
 */
public class UuidFormValidationTest {

    public static final class UuidConverter implements Converter<String, UUID> {
        @Override
        public String toDatabase(UUID value) {
            return value == null ? null : value.toString();
        }

        @Override
        public UUID fromDatabase(String value) {
            return value == null ? null : UUID.fromString(value);
        }
    }

    private record City(@PK(generation = NONE) @DbUuid(BINARY) UUID id, @DbUuid(TEXT) UUID code, UUID token,
                        @Convert(converter = UuidConverter.class) UUID converted) implements Entity<UUID> {}

    private record OnText(@PK Integer id, @DbUuid(TEXT) String code) implements Entity<Integer> {}

    private record OnForeignKey(@PK Integer id, @FK @DbUuid(BINARY) Ref<City> city) implements Entity<Integer> {}

    private record OnConverted(@PK Integer id, @DbUuid(TEXT) @Convert(converter = UuidConverter.class) UUID code)
            implements Entity<Integer> {}

    private record WithoutConversion(@PK Integer id, @DbUuid(TEXT) @Convert(disableConversion = true) UUID code)
            implements Entity<Integer> {}

    private record KeyOnText(@DbUuid(TEXT) UUID userId, @DbUuid(TEXT) String cityId) {}

    private record OnComponentOfKey(@PK(generation = NONE) KeyOnText id) implements Entity<KeyOnText> {}

    @ProjectionOf(City.class)
    private record CityView(@PK UUID id, UUID code, UUID token) implements Projection<UUID> {}

    @ProjectionOf(City.class)
    private record SameForm(@PK @DbUuid(BINARY) UUID id, @DbUuid(TEXT) UUID code, @DbUuid(NATIVE) UUID token,
                            @DbUuid(TEXT) UUID converted) implements Projection<UUID> {}

    @ProjectionOf(City.class)
    private record OtherKey(@PK @DbUuid(TEXT) UUID id) implements Projection<UUID> {}

    @ProjectionOf(City.class)
    private record OtherDefault(@PK UUID id, @DbUuid UUID code) implements Projection<UUID> {}

    private record User(@PK Integer id, @FK City city, String name) implements Entity<Integer> {}

    @ProjectionOf(User.class)
    private record OtherPath(@PK Integer id, @Projected("city.code") @DbUuid(BINARY) UUID code) implements Projection<Integer> {}

    @ProjectionOf(User.class)
    private record OtherType(@PK Integer id, @DbUuid(TEXT) UUID name) implements Projection<Integer> {}

    private sealed interface Target extends Data permits Post, Photo {}

    private record Post(@PK(generation = NONE) @DbUuid(BINARY) UUID id) implements Target, Entity<UUID> {}

    private record Photo(@PK(generation = NONE) UUID id) implements Target, Entity<UUID> {}

    private record Remark(@PK Integer id, @FK Ref<Target> target) implements Entity<Integer> {}

    @Discriminator
    @DbTable("animal")
    private sealed interface Animal extends Entity<UUID> permits Cat, Dog {}

    @Discriminator("cat")
    private record Cat(@PK(generation = NONE) @DbUuid(BINARY) UUID id) implements Animal {}

    @Discriminator("dog")
    private record Dog(@PK(generation = NONE) @DbUuid(TEXT) UUID id) implements Animal {}

    private static void assertRefused(Class<? extends Data> type, String expected) {
        var exception = assertThrows(SqlTemplateException.class, () -> RecordValidation.validateDataType(type, false));
        assertEquals(expected, exception.getMessage());
    }

    @Test
    void aFormOfItsOwnIsAccepted() {
        assertDoesNotThrow(() -> RecordValidation.validateDataType(City.class, true));
        assertDoesNotThrow(() -> RecordValidation.validateDataType(WithoutConversion.class, true));
        assertDoesNotThrow(() -> RecordValidation.validateDataType(User.class, true));
    }

    @Test
    void aFormThatDoesNotApplyIsRefused() {
        assertRefused(OnText.class, "OnText.code is marked as @DbUuid, but has type String. Remove @DbUuid.");
        assertRefused(OnForeignKey.class, "OnForeignKey.city is a foreign key, which takes the form of its UUID from the key it refers to. Remove @DbUuid.");
        assertRefused(OnConverted.class, "OnConverted.code has a converter, which decides how its value is stored. Remove @DbUuid, or declare @Convert(disableConversion = true) when it is a default converter.");
        assertRefused(OnComponentOfKey.class, "OnComponentOfKey.id.cityId is marked as @DbUuid, but has type String. Remove @DbUuid.");
    }

    @Test
    void aProjectionHasTheFormOfItsSource() {
        assertDoesNotThrow(() -> RecordValidation.validateDataType(CityView.class, true));
        assertDoesNotThrow(() -> RecordValidation.validateDataType(SameForm.class, true));
        assertDoesNotThrow(() -> RecordValidation.validateDataType(OtherType.class, true));
        assertRefused(OtherKey.class, "OtherKey.id stores its UUID in another form than City.id. Remove @DbUuid.");
        assertRefused(OtherDefault.class, "OtherDefault.code stores its UUID in another form than City.code. Remove @DbUuid.");
        assertRefused(OtherPath.class, "OtherPath.code stores its UUID in another form than User.city.code. Remove @DbUuid.");
    }

    @Test
    void theTypesOfAHierarchyShareTheForm() {
        assertRefused(Remark.class, "All permitted subclasses of polymorphic data type Target must store the @PK in the same form. Declare the same @DbUuid on each.");
        assertRefused(Cat.class, "Field 'id' stores its UUID in different forms in subtypes Cat and Dog of sealed type Animal. Declare the same @DbUuid on both.");
    }
}
