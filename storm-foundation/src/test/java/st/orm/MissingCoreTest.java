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
package st.orm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.net.URL;
import java.net.URLClassLoader;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** What the types of the foundation report when storm-core, which implements them, is not there. */
class MissingCoreTest {

    /** A class is initialized once, so the class loader is a new one. */
    @ParameterizedTest
    @CsvSource({
            "MetamodelHelper, Failed to initialize Metamodel.",
            "PositionHelper, Failed to initialize position building.",
            "CursorHelper, Failed to initialize cursor serialization."
    })
    void theFirstUseNamesTheMissingModule(String type, String failure) throws Exception {
        var foundation = Metamodel.class.getProtectionDomain().getCodeSource().getLocation();
        try (var loader = new URLClassLoader(new URL[] {foundation}, ClassLoader.getPlatformClassLoader())) {
            var error = assertThrows(LinkageError.class, () -> Class.forName("st.orm." + type, true, loader));
            assertEquals(failure + " Please ensure that storm-core is present in the classpath.", error.getMessage());
            assertInstanceOf(ClassNotFoundException.class, error.getCause());
        }
    }
}
