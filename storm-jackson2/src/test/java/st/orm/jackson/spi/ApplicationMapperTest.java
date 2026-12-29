package st.orm.jackson.spi;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import st.orm.Data;
import st.orm.Json;
import st.orm.PK;
import st.orm.core.spi.Providers;

/** Applications can share one Storm, as in a server or with a development tool that reloads classes. */
class ApplicationMapperTest {

    record Color(String name) {
        @Override
        public String toString() {
            return name;
        }
    }

    record Paint(@PK int id, @Json Color color) implements Data {}

    /** A module that an application has on its class path. */
    public static final class ColorModule extends SimpleModule {
        public ColorModule() {
            addSerializer(Color.class, ToStringSerializer.instance);
        }
    }

    @Test
    void everyApplicationHasItsOwnJacksonModules(@TempDir Path with, @TempDir Path without) throws Exception {
        Path service = with.resolve("META-INF/services/com.fasterxml.jackson.databind.Module");
        Files.createDirectories(service.getParent());
        Files.writeString(service, ColorModule.class.getName());
        assertEquals("{\"name\":\"red\"}", write(without));
        assertEquals("\"red\"", write(with));
        assertEquals("{\"name\":\"red\"}", write(without));
    }

    /** Writes a color as an application with the given resources does. */
    private static String write(Path resources) throws Exception {
        var thread = Thread.currentThread();
        var outer = thread.getContextClassLoader();
        try (var application = new URLClassLoader(new URL[] {resources.toUri().toURL()}, outer) {
            @Override
            public Enumeration<URL> getResources(String name) throws IOException {
                return findResources(name);
            }
        }) {
            thread.setContextClassLoader(application);
            var field = Providers.getORMReflection().getRecordType(Paint.class).fields().get(1);
            var converter = new JsonORMConverterProviderImpl().getConverter(field).orElseThrow();
            return String.valueOf(converter.toDatabase(new Paint(1, new Color("red"))).getFirst());
        } finally {
            thread.setContextClassLoader(outer);
        }
    }
}
