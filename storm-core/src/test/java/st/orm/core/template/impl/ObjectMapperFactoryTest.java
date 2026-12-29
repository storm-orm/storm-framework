package st.orm.core.template.impl;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Parameter;
import java.util.List;
import org.junit.jupiter.api.Test;
import st.orm.Data;
import st.orm.Entity;
import st.orm.FK;
import st.orm.PK;
import st.orm.Ref;
import st.orm.SqlTemplateException;
import st.orm.StormConfig;
import st.orm.core.spi.RefFactory;

/**
 * Tests for {@link ObjectMapperFactory}.
 */
public class ObjectMapperFactoryTest {

    private static final RefFactory NULL_REF_FACTORY = new RefFactory() {
        @Override
        public <T extends Data, ID> Ref<T> create(Class<T> type, ID pk) {
            return null;
        }
        @Override
        public <T extends Data, ID> Ref<T> create(T record, ID pk) {
            return null;
        }
    };

    // Simple class with a matching constructor.
    public static class SimpleType {
        private final String value;
        public SimpleType(String value) {
            this.value = value;
        }
        public String value() { return value; }
    }

    // Class with no single-arg constructor (only 2-arg).
    public static class TwoArgType {
        private final String first;
        private final String second;
        public TwoArgType(String first, String second) {
            this.first = first;
            this.second = second;
        }
    }

    // Class with a StringBuilder parameter.
    public static class StringBuilderType {
        private final StringBuilder builder;
        public StringBuilderType(StringBuilder builder) {
            this.builder = builder;
        }
        public StringBuilder builder() { return builder; }
    }

    @Test
    public void testGetObjectMapperForPrimitive() throws SqlTemplateException {
        var mapper = ObjectMapperFactory.getObjectMapper(1, int.class, NULL_REF_FACTORY, StormConfig.defaults());
        assertTrue(mapper.isPresent());
    }

    @Test
    public void testGetObjectMapperForPrimitiveParameterTypes() throws SqlTemplateException {
        var mapper = ObjectMapperFactory.getObjectMapper(1, int.class, NULL_REF_FACTORY, StormConfig.defaults());
        assertTrue(mapper.isPresent());
        assertNotNull(mapper.get().getParameterTypes());
    }

    @Test
    public void testGetObjectMapperForSimpleClass() throws SqlTemplateException {
        var mapper = ObjectMapperFactory.getObjectMapper(1, SimpleType.class, NULL_REF_FACTORY, StormConfig.defaults());
        assertTrue(mapper.isPresent());
        SimpleType instance = mapper.get().newInstance(new Object[]{"hello"});
        assertEquals("hello", instance.value());
    }

    @Test
    public void testGetObjectMapperForTwoArgClass() throws SqlTemplateException {
        var mapper = ObjectMapperFactory.getObjectMapper(2, TwoArgType.class, NULL_REF_FACTORY, StormConfig.defaults());
        assertTrue(mapper.isPresent());
    }

    @Test
    public void testGetObjectMapperNoMatchingConstructor() throws SqlTemplateException {
        var mapper = ObjectMapperFactory.getObjectMapper(5, SimpleType.class, NULL_REF_FACTORY, StormConfig.defaults());
        assertFalse(mapper.isPresent());
    }

    @Test
    public void testGetObjectMapperForStringBuilderType() throws SqlTemplateException {
        var mapper = ObjectMapperFactory.getObjectMapper(1, StringBuilderType.class, NULL_REF_FACTORY, StormConfig.defaults());
        assertTrue(mapper.isPresent());
        // The StringBuilder parameter type should be replaced with String in parameterTypes.
        assertArrayEquals(new Class<?>[]{String.class}, mapper.get().getParameterTypes());
        // When creating an instance, a String should be converted to StringBuilder.
        StringBuilderType instance = mapper.get().newInstance(new Object[]{"test"});
        assertEquals("test", instance.builder().toString());
    }

    @Test
    public void testGetObjectMapperForEnum() throws SqlTemplateException {
        var mapper = ObjectMapperFactory.getObjectMapper(1, TestEnum.class, NULL_REF_FACTORY, StormConfig.defaults());
        assertTrue(mapper.isPresent());
    }

    enum TestEnum { A, B, C }

    @Test
    public void testIsNonnullWithPKAnnotation() throws NoSuchMethodException {
        // Test parameter annotated with @PK.
        var constructor = AnnotatedRecord.class.getDeclaredConstructors()[0];
        Parameter[] parameters = constructor.getParameters();
        assertTrue(ObjectMapperFactory.isNonnull(parameters[0])); // @PK
    }

    record AnnotatedRecord(@st.orm.PK int id, String name) {}

    record Region(@PK Integer id, String name) implements Entity<Integer> {}

    record Place(@PK Integer id, String name, @FK Ref<Region> region) implements Entity<Integer> {}

    /** Creates detached references and counts them. */
    private static final class CountingRefFactory implements RefFactory {
        int created;

        @Override
        public <T extends Data, ID> Ref<T> create(Class<T> type, ID pk) {
            created++;
            return Ref.of(type, pk);
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T extends Data, ID> Ref<T> create(T record, ID pk) {
            created++;
            return (Ref<T>) Ref.of((Region) record);
        }
    }

    @Test
    public void testRowsThatFetchTheSameRowCreateOneReference() throws SqlTemplateException {
        var factory = new CountingRefFactory();
        var mapper = ObjectMapperFactory.getObjectMapper(4, Place.class, factory,
                FetchPlan.of(List.of("region")), StormConfig.defaults()).orElseThrow();
        var first = mapper.newInstance(new Object[]{1, "Amsterdam", 5, "Holland"});
        var second = mapper.newInstance(new Object[]{2, "Rotterdam", 5, "Holland"});
        assertTrue(first.region().isLoaded());
        assertSame(first.region(), second.region());
        assertEquals("Rotterdam", second.name());
        assertEquals(1, factory.created);
    }

    @Test
    public void testRowsThatReferToTheSameRowCreateOneReference() throws SqlTemplateException {
        var factory = new CountingRefFactory();
        var mapper = ObjectMapperFactory.getObjectMapper(3, Place.class, factory, StormConfig.defaults()).orElseThrow();
        var first = mapper.newInstance(new Object[]{1, "Amsterdam", 5});
        var second = mapper.newInstance(new Object[]{2, "Rotterdam", 5});
        assertFalse(first.region().isLoaded());
        assertSame(first.region(), second.region());
        assertEquals(1, factory.created);
    }
}
