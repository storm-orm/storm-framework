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
package st.orm.gradle;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import org.gradle.testkit.runner.GradleRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class JavaPathFunctionalTest {

    @TempDir
    Path projectDir;

    private String runDump(String buildScript) throws Exception {
        FunctionalTestSupport.writeProject(projectDir, buildScript);
        var result = GradleRunner.create()
                .withProjectDir(projectDir.toFile())
                .withPluginClasspath()
                .withArguments("stormDump", "-q")
                .build();
        return result.getOutput();
    }

    @Test
    public void wiresTheJavaPath() throws Exception {
        var output = runDump("""
                plugins {
                    java
                    id("st.orm")
                }
                """);
        assertTrue(output.contains("DEP implementation st.orm:storm-bom:"));
        assertTrue(output.contains("DEP implementation st.orm:storm-java:"));
        assertTrue(output.contains("DEP runtimeOnly st.orm:storm-core:"));
        assertTrue(output.contains("DEP annotationProcessor st.orm:storm-metamodel-processor:"));
        assertTrue(output.contains("DEP annotationProcessor st.orm:storm-java-compiler-plugin:"));
        assertTrue(output.contains("FORK compileJava true [--add-exports=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED, "
                        + "--add-exports=jdk.compiler/com.sun.tools.javac.code=ALL-UNNAMED, "
                        + "--add-exports=jdk.compiler/com.sun.tools.javac.parser=ALL-UNNAMED, "
                        + "--add-exports=jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED, "
                        + "--add-exports=jdk.compiler/com.sun.tools.javac.util=ALL-UNNAMED]"),
                "The Java compiler plugin needs a compiler JVM with its exports:\n" + output);
        assertFalse(output.contains("storm-kotlin:"), "The Java path must not add storm-kotlin.");
    }

    @Test
    public void wiresTheProcessorIntoEverySourceSet() throws Exception {
        var output = runDump("""
                plugins {
                    java
                    id("st.orm")
                }
                sourceSets.create("integration")
                """);
        assertTrue(output.contains("DEP annotationProcessor st.orm:storm-metamodel-processor:"));
        assertTrue(output.contains("DEP testAnnotationProcessor st.orm:storm-metamodel-processor:"),
                "Entities declared in test sources need the processor too:\n" + output);
        assertTrue(output.contains("DEP integrationAnnotationProcessor st.orm:storm-metamodel-processor:"),
                "Custom source sets need the processor too:\n" + output);
        assertTrue(output.contains("DEP testAnnotationProcessor st.orm:storm-java-compiler-plugin:"),
                "Templates written in test sources need the compiler plugin too:\n" + output);
        assertTrue(output.contains("DEP integrationAnnotationProcessor st.orm:storm-java-compiler-plugin:"),
                "Custom source sets need the compiler plugin too:\n" + output);
        assertTrue(output.contains("FORK compileTestJava true [--add-exports"), output);
        assertTrue(output.contains("FORK compileIntegrationJava true [--add-exports"), output);
    }

    @Test
    public void compilerPluginCanBeDisabled() throws Exception {
        var output = runDump("""
                plugins {
                    java
                    id("st.orm")
                }
                storm {
                    compilerPlugin.set(false)
                }
                """);
        assertFalse(output.contains("storm-java-compiler-plugin"));
        assertTrue(output.contains("FORK compileJava false []"),
                "Opting out must leave the compiler options alone:\n" + output);
        assertTrue(output.contains("DEP implementation st.orm:storm-java:"));
        assertTrue(output.contains("DEP annotationProcessor st.orm:storm-metamodel-processor:"));
    }

    @Test
    public void laterToolchainPasses() throws Exception {
        var output = runDump("""
                plugins {
                    java
                    id("st.orm")
                }
                java {
                    toolchain {
                        languageVersion = JavaLanguageVersion.of(25)
                    }
                }
                """);
        assertTrue(output.contains("DEP implementation st.orm:storm-java:"));
    }

    @Test
    public void metamodelCanBeDisabled() throws Exception {
        var output = runDump("""
                plugins {
                    java
                    id("st.orm")
                }
                storm {
                    metamodel.set(false)
                }
                """);
        assertFalse(output.contains("storm-metamodel-processor"));
    }
}
