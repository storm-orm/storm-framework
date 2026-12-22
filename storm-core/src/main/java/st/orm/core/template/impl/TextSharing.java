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

import org.jspecify.annotations.Nullable;

/**
 * The values of one text column of one query: a value that repeats among the rows is one instance.
 *
 * <p>A driver decodes a new {@code String} for every row, also where a column holds a handful of distinct values,
 * such as a status, a country code or a category name. The values are kept in a table of a fixed size that is
 * indexed by their hash: a value equal to the one in its slot is replaced by it, any other value takes the slot.
 * Two values that share a slot evict each other, so sharing is best effort, and it costs one hash and one
 * comparison for a value, whatever the number of distinct values.</p>
 *
 * <p>A value longer than {@link #MAX_LENGTH} is passed through without being hashed. Sharing ends, and every later
 * value is passed through, when it does not pay: after the first {@link #PROBE} values of a window of
 * {@link #WINDOW} when none of them was shared, and after a whole window when fewer than one value in ten was. The
 * first ends a column of unique values or of long values early, the second a column that repeats too little. A
 * value that already is the instance in its slot does not count as shared, so a driver that shares the values
 * itself ends the sharing as well.</p>
 *
 * <p>An instance belongs to one result set, which is read by one thread at a time.</p>
 */
final class TextSharing {

    /**
     * The row from which a result shares its text. A result that ends before it creates no table: one table takes
     * the room of some 70 short values, which a result of a few rows does not win back.
     */
    static final int FROM_ROW = 256;

    /** The length up to which a value is shared. */
    static final int MAX_LENGTH = 64;

    /** The number of values after which sharing ends when none of them was shared. */
    static final int PROBE = 128;

    /** The number of values after which sharing ends when fewer than one in ten of them was shared. */
    static final int WINDOW = 1024;

    private static final int SLOTS = 1024;
    private static final int MIN_SHARED = WINDOW / 10;

    /** The value last seen for each hash, or {@code null} once sharing has ended. */
    private String @Nullable [] table = new String[SLOTS];
    private int values;
    private int shared;

    /**
     * Returns the value, or the equal value that an earlier row holds.
     *
     * @param value the value read from the column, or {@code null} for SQL NULL.
     * @return the value to hold, {@code null} for {@code null}.
     */
    @Nullable String share(@Nullable String value) {
        String[] table = this.table;
        if (table == null || value == null) {
            return value;
        }
        String result = value;
        if (value.length() <= MAX_LENGTH) {
            int slot = value.hashCode() & (SLOTS - 1);
            String seen = table[slot];
            if (value.equals(seen)) {
                result = seen;
            } else {
                table[slot] = value;
            }
        }
        if (result != value) {
            shared++;
        }
        if (++values == WINDOW) {
            if (shared < MIN_SHARED) {
                this.table = null;
            }
            values = 0;
            shared = 0;
        } else if (values == PROBE && shared == 0) {
            this.table = null;
        }
        return result;
    }
}
