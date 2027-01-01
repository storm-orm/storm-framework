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

import java.util.Map;
import st.orm.Metamodel;

/**
 * The keys a statement names in place of the foreign key columns that hold the same values.
 *
 * <p>A statement whose rows are grouped or distinct can only order, and test a condition, by columns that its
 * {@code GROUP BY} or its select list names. Where that is the key of a referenced table, a path to the foreign key has
 * to name that key too.</p>
 *
 * @param keys the key to name, by the path of the foreign key.
 * @since 1.18
 */
record GroupedKeys(Map<Path, Metamodel<?, ?>> keys) {

    /** Names every foreign key by its own column. */
    static final GroupedKeys NONE = new GroupedKeys(Map.of());

    /** Identifies a path within a statement: the table it starts from, and the fields it names from there. */
    record Path(Class<?> root, String path) {
        static Path of(Metamodel<?, ?> metamodel) {
            return new Path(metamodel.root(), metamodel.fieldPath());
        }
    }

    GroupedKeys {
        keys = Map.copyOf(keys);
    }

    /**
     * Returns the key to name for the given path, or the path itself where the statement names its own column.
     *
     * @param metamodel a path in its canonical form.
     */
    Metamodel<?, ?> resolve(Metamodel<?, ?> metamodel) {
        return keys.isEmpty() ? metamodel : keys.getOrDefault(Path.of(metamodel), metamodel);
    }
}
