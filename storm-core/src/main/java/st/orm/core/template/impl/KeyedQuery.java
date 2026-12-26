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

import java.util.List;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.Ref;

/**
 * A query that reads the values of a cursor's fields from each row alongside the mapped result. The statement
 * reports where each value is found; a column the select list lacks follows the select list, so the leading
 * columns are mapped to the result type the way every other query maps its rows. A scroll window reads its sort
 * and key values this way.
 */
interface KeyedQuery {

    /**
     * A result row with the values of the cursor's fields, read from the row itself rather than from the mapped
     * result, so they are available whatever type the row was mapped to.
     *
     * @param value the mapped result.
     * @param cursor the cursor values, in the order the fields were requested.
     * @param <R> the result type.
     */
    record Row<R>(R value, Object[] cursor) {}

    /**
     * The first rows of a result.
     *
     * @param content the rows.
     * @param more whether the result holds rows after them.
     * @param <R> the result type.
     * @since 1.18
     */
    record Rows<R>(List<Row<R>> content, boolean more) {}

    /**
     * Executes the query and maps its first rows to the given type, reading the cursor values alongside them.
     *
     * @param type the result type mapped from the leading columns.
     * @param lists the lists the statement joins to a projection, or {@code null} for a statement that joins none.
     * @param cursorTypes the types the cursor values decode to, one per cursor field.
     * @param size the maximum number of rows to return. A result with more rows is read to say so; the lists of a
     *             projection are read for the rows that are returned.
     * @return the rows with their cursor values.
     */
    <T> Rows<T> getKeyedRows(Class<T> type, @Nullable JoinedLists lists, Class<?>[] cursorTypes, int size);

    /**
     * Executes the query and reads its first rows as records of the given type without constructing them, reading the
     * cursor values alongside them.
     *
     * @param type the record type mapped from the leading columns.
     * @param lists the lists the statement joins to the records, or {@code null} for a statement that joins none.
     * @param cursorTypes the types the cursor values decode to, one per cursor field.
     * @param size the maximum number of rows to return.
     * @return the rows with their cursor values.
     * @since 1.18
     */
    <T> Rows<PendingRecord<T>> getPendingRows(Class<T> type, @Nullable JoinedLists lists, Class<?>[] cursorTypes,
                                              int size);

    /**
     * Executes the query and maps its first rows to refs of the given type, reading the cursor values alongside them.
     *
     * @param type the referenced type.
     * @param pkType the primary key type mapped from the leading columns.
     * @param cursorTypes the types the cursor values decode to, one per cursor field.
     * @param size the maximum number of rows to return.
     * @return the rows with their cursor values.
     */
    <T extends Data> Rows<Ref<T>> getKeyedRefRows(Class<T> type, Class<?> pkType, Class<?>[] cursorTypes, int size);
}
