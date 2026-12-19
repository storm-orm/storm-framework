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

import org.gradle.api.provider.Property;

/**
 * Configuration of the Storm Gradle plugin:
 *
 * <pre>{@code
 * storm {
 *     metamodel.set(true)               // generate the compile-time metamodel (default true)
 *     compilerPlugin.set(true)          // apply the Storm compiler plugin (default true)
 *     compilerPluginVariant.set("2.4")  // Kotlin only: override the auto-detected Kotlin variant
 * }
 * }</pre>
 */
public abstract class StormExtension {

    /**
     * Creates the extension. Gradle instantiates this type through its object factory.
     */
    public StormExtension() {
    }

    /**
     * Whether to wire the metamodel processor: {@code storm-metamodel-ksp} on every source set's KSP
     * configuration ({@code ksp}, {@code kspTest}, ...) for Kotlin projects,
     * {@code storm-metamodel-processor} on every source set's processor configuration
     * ({@code annotationProcessor}, {@code testAnnotationProcessor}, ...) for Java projects, so entities
     * declared in test and custom source sets get a metamodel too. Default {@code true}.
     *
     * @return whether the metamodel processor is wired.
     */
    public abstract Property<Boolean> getMetamodel();

    /**
     * Whether to add the Storm compiler plugin, which keeps the values of a SQL template out of its SQL text.
     * Kotlin projects get the compiler-plugin variant for their Kotlin version. Java projects get
     * {@code storm-java-compiler-plugin} on every source set's processor configuration, and their Java
     * compilation runs in a JVM of its own with the {@code --add-exports} options the plugin needs. Default
     * {@code true}.
     *
     * @return whether the compiler plugin is added.
     */
    public abstract Property<Boolean> getCompilerPlugin();

    /**
     * Overrides the auto-detected compiler-plugin variant (the Kotlin major.minor suffix, such as
     * {@code "2.4"}). Set this when the project uses a Kotlin version newer than the plugin knows about.
     *
     * @return the compiler-plugin variant to use instead of the auto-detected one.
     */
    public abstract Property<String> getCompilerPluginVariant();
}
