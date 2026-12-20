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
package st.orm.core.template.impl;

import java.lang.reflect.Modifier;
import java.util.List;
import st.orm.Data;
import st.orm.core.spi.TypeDiscovery;

/**
 * The indexed Data types that work on the whole model covers: validation at startup, the design check, and loading or
 * validating the schema of every entity. A private type, or one nested in a private type, is left out: it is a detail
 * of the type that declares it, and it is validated where it is first used. A native image registers every indexed
 * type, private ones included.
 *
 * @since 1.17
 */
final class ExposedDataTypes {

    private ExposedDataTypes() {
    }

    /**
     * Returns the indexed Data types other than private ones.
     *
     * @return the exposed Data types.
     */
    static List<Class<? extends Data>> get() {
        return TypeDiscovery.getDataTypes().stream()
                .filter(ExposedDataTypes::isExposed)
                .toList();
    }

    /**
     * Returns whether neither the type nor a type it is nested in is private.
     *
     * @param type the type.
     * @return whether the type is exposed.
     */
    static boolean isExposed(Class<?> type) {
        for (Class<?> current = type; current != null; current = current.getEnclosingClass()) {
            if (Modifier.isPrivate(current.getModifiers())) {
                return false;
            }
        }
        return true;
    }
}
