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
import org.jspecify.annotations.Nullable;
import st.orm.Metamodel;
import st.orm.SqlTemplateException;

/**
 * The keys a statement names in place of the foreign key columns that hold the same values, and the place in the
 * statement from which it names them.
 *
 * <p>A statement whose rows are grouped or distinct can only order, and test a condition, by columns that its
 * {@code GROUP BY} or its select list names. Where that is the key of a referenced table, a path to the foreign key has
 * to name that key too.</p>
 *
 * <p>This holds for what the statement computes for a group, which is all that follows the {@code GROUP BY} list, and
 * for the ordering of distinct rows, which is all that follows {@code FROM} and {@code WHERE}. What comes before is
 * computed for a row, and names the column of the foreign key, which can have an index.</p>
 *
 * @param keys the key to name, by the path of the foreign key.
 * @param from the position of the first element of the statement that names the keys.
 * @param grouping the grouping of the statement, which tells the key for a path that is written in another way than
 *                 the grouping is, or {@code null} where the keys are all there is.
 * @since 1.18
 */
record GroupedKeys(Map<Path, Metamodel<?, ?>> keys, int from, @Nullable GroupingCompletion grouping) {

    /** Names every foreign key by its own column. */
    static final GroupedKeys NONE = new GroupedKeys(Map.of(), Integer.MAX_VALUE, null);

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
     * Returns the key to name for the given path where the statement names the keys, or the path itself where the
     * statement names its own column.
     *
     * @param metamodel a path in its canonical form.
     */
    Metamodel<?, ?> resolve(Metamodel<?, ?> metamodel) throws SqlTemplateException {
        var key = keys.isEmpty() ? null : keys.get(Path.of(metamodel));
        if (key != null) {
            return key;
        }
        return grouping == null ? metamodel : grouping.groupedKey(metamodel);
    }

    /**
     * Returns the key to name for the given path at a position in the statement, or the path itself where the
     * statement names its own column or the position comes before the keys are named.
     *
     * @param metamodel a path in its canonical form.
     * @param position the position of the element that names the path.
     */
    Metamodel<?, ?> resolve(Metamodel<?, ?> metamodel, int position) throws SqlTemplateException {
        return position < from ? metamodel : resolve(metamodel);
    }
}
