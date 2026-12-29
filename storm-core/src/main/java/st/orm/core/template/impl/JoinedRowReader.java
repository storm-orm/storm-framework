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

import static java.util.Objects.requireNonNull;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;
import st.orm.SqlTemplateException;

/**
 * Reads a result in which a record can have more than one row into records, as the one of a {@link JoinedLists}
 * statement is, which reads each record with the elements of the list it joins.
 *
 * <p>The rows of one record follow each other, so a record is read from its first row, and the columns it repeats on
 * the rows after it are not decoded.</p>
 *
 * @param <T> the type of the records.
 * @since 1.18
 */
final class JoinedRowReader<T> {

    /** Reads the value of the column at a position from the current row. */
    @FunctionalInterface
    interface ValueReader {
        Object read(ResultSet resultSet) throws SQLException;
    }

    /** Resolves the reader of the column at a position for the type its value takes. */
    @FunctionalInterface
    interface ValueReaders {
        ValueReader of(Class<?> type, int position) throws SQLException;
    }

    /** Creates the mapper that reads the columns of a level. */
    @FunctionalInterface
    interface Mappers {
        <V> ObjectMapper<PendingRecord<V>> of(Class<V> type, int columnCount) throws SqlTemplateException;
    }

    /** Reads the values that go with a record from its first row. */
    @FunctionalInterface
    interface CursorValues {

        /**
         * @param key the key of the record, which is read already.
         */
        Object[] read(Object[] key) throws SQLException;
    }

    /** A level of the result, with the record its current rows belong to. */
    private static final class Level {
        private final ObjectMapper<? extends PendingRecord<?>> mapper;
        private final ValueReader[] columns;
        private final ValueReader[] keys;
        private final boolean innermost;

        /** Whether a record can have more than one row, which its key then tells. */
        private final boolean spansRows;

        /** The key of the record this level holds. */
        private final Object[] key;

        /** The key of the current row. */
        private final Object[] rowKey;
        private @Nullable PendingRecord<?> record;

        Level(JoinedLists.Level level, boolean innermost, ValueReaders readers, Mappers mappers) throws SQLException {
            this.mapper = mappers.of(level.type(), level.columnCount());
            this.columns = new ValueReader[level.columnCount()];
            for (int i = 0; i < columns.length; i++) {
                columns[i] = readers.of(mapper.getParameterTypes()[i], level.offset() + i + 1);
            }
            this.innermost = innermost;
            this.spansRows = !innermost || level.repeats();
            // The key of a record with a row of its own only tells whether there is one.
            this.keys = new ValueReader[spansRows ? level.keyTypes().size() : 1];
            this.key = new Object[keys.length];
            this.rowKey = new Object[keys.length];
            for (int i = 0; i < keys.length; i++) {
                int part = i;
                var type = level.keyTypes().get(i);
                int column = level.keyPositions().get(i) - level.offset() - 1;
                keys[i] = readers.of(type, level.keyPositions().get(i));
                // A record that maps its key as it is takes the value that is read already.
                if (column < columns.length && mapper.getParameterTypes()[column] == type) {
                    columns[column] = resultSet -> rowKey[part];
                }
            }
        }

        /**
         * Reads the key of the current row, and returns whether the row has a record at this level: the outer join
         * leaves the key without a value when it found none.
         */
        boolean readKey(ResultSet resultSet) throws SQLException {
            for (int i = 0; i < keys.length; i++) {
                rowKey[i] = keys[i].read(resultSet);
            }
            return rowKey[0] != null;
        }

        /**
         * Returns whether the row whose key was read belongs to the record this level holds.
         */
        boolean holdsRow() {
            return spansRows && record != null && Arrays.equals(rowKey, key);
        }

        /** Reads the record of the row whose key was read, which the level holds from here. */
        PendingRecord<?> open(ResultSet resultSet) throws SQLException {
            var args = new Object[columns.length];
            var skipper = mapper.columnSkipper();
            if (skipper != null) {
                skipper.readRow(args, index -> columns[index].read(resultSet));
            } else {
                for (int i = 0; i < args.length; i++) {
                    args[i] = columns[i].read(resultSet);
                }
            }
            PendingRecord<?> opened = mapper.newInstance(args);
            if (!innermost) {
                opened = opened.withElements();
            }
            if (spansRows) {
                System.arraycopy(rowKey, 0, key, 0, key.length);
            }
            record = opened;
            return opened;
        }

        /** Lets go of the record, so the next row starts one: an element can be in the lists of two parents. */
        void close() {
            record = null;
        }

        /** Adds an element to the list of the record this level holds. */
        void add(PendingRecord<?> element) {
            requireNonNull(requireNonNull(record).elements()).add(element);
        }
    }

    private final List<Level> levels = new ArrayList<>();
    private final CursorValues cursorValues;
    private final List<KeyedQuery.Row<PendingRecord<T>>> rows = new ArrayList<>();
    private int rowCount;

    /**
     * @param levels the levels of the result, from the rows of the query to the innermost elements.
     * @param readers resolves the reader of a column.
     * @param mappers creates the mapper of a level.
     * @param cursorValues reads the values that go with a record.
     */
    JoinedRowReader(List<JoinedLists.Level> levels, ValueReaders readers, Mappers mappers, CursorValues cursorValues)
            throws SQLException {
        for (var level : levels) {
            this.levels.add(new Level(level, level == levels.getLast(), readers, mappers));
        }
        this.cursorValues = cursorValues;
    }

    /**
     * Reads the records.
     *
     * @param resultSet the result, before its first row.
     * @param size the maximum number of records to read.
     * @return the records, and whether the result holds more.
     */
    KeyedQuery.Rows<PendingRecord<T>> read(ResultSet resultSet, int size) throws SQLException {
        while (resultSet.next()) {
            rowCount++;
            if (!readRow(resultSet, size)) {
                return new KeyedQuery.Rows<>(rows, true);
            }
        }
        return new KeyedQuery.Rows<>(rows, false);
    }

    /**
     * Returns the number of rows read from the result, of which a record takes one per innermost element.
     */
    int rowCount() {
        return rowCount;
    }

    /**
     * Reads the records the current row is the first of, from the row of the query inwards.
     *
     * @return whether the row was read, which it is not when it starts a record after the maximum number of them.
     */
    @SuppressWarnings("unchecked")
    private boolean readRow(ResultSet resultSet, int size) throws SQLException {
        for (int i = 0; i < levels.size(); i++) {
            var level = levels.get(i);
            if (!level.readKey(resultSet)) {
                return true;    // Without an element there is none further inwards.
            }
            if (level.holdsRow()) {
                continue;
            }
            if (i == 0 && rows.size() == size) {
                return false;
            }
            var record = level.open(resultSet);
            for (int inner = i + 1; inner < levels.size(); inner++) {
                levels.get(inner).close();
            }
            if (i == 0) {
                rows.add(new KeyedQuery.Row<>((PendingRecord<T>) record, cursorValues.read(level.key)));
            } else {
                levels.get(i - 1).add(record);
            }
        }
        return true;
    }
}
