package st.orm.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Every package of Java sources that a Storm module ships is null-marked, so a module that adds a package without a
 * {@code @NullMarked} {@code package-info.java} fails here rather than shipping signatures of unspecified nullness.
 */
class NullMarkedPackagesTest {

    @Test
    void everyJavaPackageStormShipsIsNullMarked() throws IOException {
        List<String> unmarked = new ArrayList<>();
        int packages = 0;
        try (Stream<Path> modules = Files.list(Path.of(".."))) {
            for (var module : modules.filter(Files::isDirectory).toList()) {
                var main = module.resolve("src/main/java");
                if (!Files.isDirectory(main)) {
                    continue;
                }
                try (Stream<Path> directories = Files.walk(main)) {
                    for (var directory : directories.filter(Files::isDirectory).toList()) {
                        if (!hasSources(directory)) {
                            continue;
                        }
                        packages++;
                        var packageInfo = directory.resolve("package-info.java");
                        if (!Files.isRegularFile(packageInfo) || !Files.readString(packageInfo).contains("@NullMarked")) {
                            unmarked.add(Path.of("..").relativize(directory).toString().replace('\\', '/'));
                        }
                    }
                }
            }
        }
        assertTrue(packages > 0, "no Storm sources found from " + Path.of("..").toAbsolutePath());
        assertEquals(List.of(), unmarked);
    }

    /** Whether the directory holds Java sources of a package; a module descriptor alone is not a package. */
    private static boolean hasSources(Path directory) throws IOException {
        try (Stream<Path> files = Files.list(directory)) {
            return files.map(file -> file.getFileName().toString())
                    .anyMatch(name -> name.endsWith(".java")
                            && !name.equals("package-info.java")
                            && !name.equals("module-info.java"));
        }
    }
}
