package st.orm.core.template.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import st.orm.Element;
import st.orm.core.template.impl.Elements.Param;
import st.orm.core.template.impl.Elements.Unsafe;
import st.orm.core.template.impl.SqlTemplateImpl.Wrapped;

/**
 * Tests for {@link ElementRouter}.
 */
public class ElementRouterTest {

    @Test
    public void testFindsTheProcessorOfAnElement() {
        assertInstanceOf(UnsafeProcessor.class, ElementRouter.getElementProcessor(new Unsafe("1")));
        assertInstanceOf(ParamProcessor.class, ElementRouter.getElementProcessor(new Param(null, 1)));
    }

    /**
     * An element type without a processor would only fail once a statement holds it.
     */
    @Test
    public void testEveryElementTypeHasAProcessor() {
        var elementTypes = Stream.concat(Arrays.stream(Elements.class.getDeclaredClasses()), Stream.of(Join.class, Cacheable.class))
                .filter(Element.class::isAssignableFrom)
                .toList();
        assertEquals(List.of(), elementTypes.stream().filter(type -> !ElementRouter.PROCESSORS.containsKey(type)).toList());
    }

    @Test
    public void testAWrappedElementHasNoProcessor() {
        var wrapped = new Wrapped(List.of());
        var exception = assertThrows(IllegalStateException.class, () -> ElementRouter.getElementProcessor(wrapped));
        assertEquals("Unsupported element type: %s.".formatted(Wrapped.class.getName()), exception.getMessage());
    }
}
