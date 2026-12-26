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

import st.orm.core.template.SqlDialect;

/**
 * The number of keys a statement is given at once, where rows are read or written by a list of keys.
 *
 * @since 1.18
 */
public final class KeyChunks {

    private static final int SIZE = 1000;

    /** A condition that spells out every column of every key grows with both, so it takes fewer keys. */
    private static final int EXPANDED_SIZE = 100;

    private KeyChunks() {
    }

    /**
     * Returns the number of keys per statement.
     *
     * @param dialect the dialect the statement is rendered in.
     * @param compoundKey whether a key spans more than one column.
     * @return the number of keys.
     */
    public static int size(SqlDialect dialect, boolean compoundKey) {
        return compoundKey && !dialect.supportsMultiValueTuples() ? EXPANDED_SIZE : SIZE;
    }
}
