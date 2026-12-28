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
package st.orm.metamodel;

import static java.util.stream.Collectors.joining;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.annotation.Nonnull;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Records that refer to a type another processor generates in the same build. Their metamodels are written once that type
 * is there.
 */
class GeneratedTypeTest {

    @TempDir
    private Path tempDir;

    @Test
    void listOfAProjectionWhoseSourceIsGenerated() throws Exception {
        assertCompiles(Map.of("City", "import st.orm.*; public record City(@PK Integer id, String name) implements Entity<Integer> {}"), """
                record Owner(@PK Integer id, String name, @FK City city) implements Entity<Integer> {}
                @ProjectionOf(City.class) record CityView(Integer id, String name, List<Owner> owners) implements Projection<Integer> {}
                """);
    }

    @Test
    void referenceToAGeneratedEntity() throws Exception {
        assertCompiles(Map.of("City", "import st.orm.*; public record City(@PK Integer id, String name) implements Entity<Integer> {}"), """
                record Owner(@PK Integer id, String name, @FK Ref<City> city) implements Entity<Integer> {}
                """);
    }

    @Test
    void foreignKeyToAGeneratedEntityThatIsImported() throws Exception {
        assertCompiles(Map.of("places.City", "package places; import st.orm.*; public record City(@PK Integer id, String name) implements Entity<Integer> {}"), """
                import places.City;
                record Owner(@PK Integer id, String name, @FK City city) implements Entity<Integer> {}
                """);
    }

    /** The nested type waits with its enclosing type, whose metamodel holds its own. */
    @Test
    void nestedRecordWithAGeneratedType() throws Exception {
        assertCompiles(Map.of("Color", "public enum Color { RED }"), """
                interface Clinic {
                    record Owner(@PK Integer id, Color color) implements Entity<Integer> {}
                }
                class Usage {
                    static final Metamodel<Clinic.Owner, Color> COLOR = Clinic_.Owner_.color;
                }
                """);
    }

    /** A type that no processor generates is reported by the compiler, with the metamodels of the other types in place. */
    @Test
    void typeThatDoesNotExistIsReportedOnce() throws Exception {
        var errors = compile(Map.of(), """
                record Owner(@PK Integer id, Colour colour) implements Entity<Integer> {}
                record Pet(@PK Integer id, String name) implements Entity<Integer> {}
                class Usage {
                    static final Metamodel<Pet, String> NAME = Pet_.name;
                }
                """);
        assertTrue(errors.contains("class Colour"), errors);
        assertFalse(errors.contains("Pet_"), errors);
    }

    private void assertCompiles(Map<String, String> generated, String model) throws IOException, URISyntaxException {
        assertEquals("", compile(generated, model));
    }

    /** Returns the errors of a compilation with the processor and another one, which generates the given types. */
    private String compile(Map<String, String> generated, String model) throws IOException, URISyntaxException {
        Path sourcePath = Files.createDirectories(tempDir.resolve("sourcepath"));
        copyFoundationSources(sourcePath);
        Path generatedSources = Files.createDirectories(tempDir.resolve("generated"));
        Path classes = Files.createDirectories(tempDir.resolve("classes"));
        Path fixture = tempDir.resolve("Model.java");
        Files.writeString(fixture, "import java.util.List;\nimport st.orm.*;\n" + model);
        var compiler = ToolProvider.getSystemJavaCompiler();
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        try (var fileManager = compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {
            var options = List.of("-d", classes.toString(), "-s", generatedSources.toString(),
                    "-classpath", jarOf(Nonnull.class) + File.pathSeparator + jarOf(Nullable.class),
                    "-sourcepath", sourcePath.toString(), "-implicit:class");
            var task = compiler.getTask(null, fileManager, diagnostics, options, null,
                    fileManager.getJavaFileObjectsFromPaths(List.of(fixture)));
            task.setProcessors(List.of(new Generator(generated), new MetamodelProcessor(), new TypeIndexProcessor()));
            task.call();
            return diagnostics.getDiagnostics().stream()
                    .filter(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.ERROR)
                    .map(Object::toString).collect(joining("\n"));
        }
    }

    /** Another processor, which writes its types in the first round. */
    private static final class Generator extends AbstractProcessor {

        private final Map<String, String> sources;
        private boolean written;

        Generator(Map<String, String> sources) {
            this.sources = sources;
        }

        @Override
        public Set<String> getSupportedAnnotationTypes() {
            return Set.of("*");
        }

        @Override
        public SourceVersion getSupportedSourceVersion() {
            return SourceVersion.latest();
        }

        @Override
        public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnvironment) {
            if (!written) {
                written = true;
                sources.forEach((name, source) -> {
                    try (var writer = processingEnv.getFiler().createSourceFile(name).openWriter()) {
                        writer.write(source);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                });
            }
            return false;
        }
    }

    /**
     * Copies the storm-foundation package tree onto the fixture sourcepath, leaving the module declaration
     * behind so the fixture compilation stays on the classpath instead of turning modular.
     */
    private static void copyFoundationSources(Path sourcePath) throws IOException {
        Path foundation = foundationSources().resolve("st");
        try (Stream<Path> sources = Files.walk(foundation)) {
            for (Path source : sources.toList()) {
                Path target = sourcePath.resolve("st").resolve(foundation.relativize(source).toString());
                if (Files.isDirectory(source)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(source, target);
                }
            }
        }
    }

    private static Path foundationSources() {
        String configured = System.getProperty("storm.foundation.sources");
        Path path = configured != null
                ? Path.of(configured)
                : Path.of("..", "storm-foundation", "src", "main", "java");
        assertTrue(Files.isDirectory(path.resolve("st").resolve("orm")),
                "storm-foundation sources not found at " + path.toAbsolutePath());
        return path;
    }

    private static String jarOf(Class<?> type) throws URISyntaxException {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    }
}
