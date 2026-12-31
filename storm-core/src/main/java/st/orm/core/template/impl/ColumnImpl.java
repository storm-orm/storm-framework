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
import st.orm.Data;
import st.orm.GenerationStrategy;
import st.orm.Metamodel;
import st.orm.core.spi.Name;
import st.orm.core.template.Column;
import st.orm.core.template.SqlDialect;

/**
 * Represents a column in a database table.
 *
 * @param columnName the name of the column.
 * @param index the 1-based index of the column.
 * @param type the type of the field, which is the type it refers to for a foreign key.
 * @param valueType the type of the value in Java, which is the type of the key it refers to for a foreign key.
 * @param parameterType the type in which the value is sent to the database, such as the name of an enum.
 * @param primaryKey whether the column is a primary key.
 * @param generation the generation strategy.
 * @param sequence the sequence name.
 * @param foreignKey whether the column is a foreign key.
 * @param foreignKeyGeneration the generation strategy for the primary key of the referenced entity.
 * @param keyIndex the 1-based index of the key.
 * @param nullable whether the column is nullable.
 * @param insertable whether the column is insertable.
 * @param updatable whether the column is updatable.
 * @param version whether the column is a version column.
 * @param ref whether the column is a lazily fetched record.
 * @param function the SQL function whose result a query column stores, which a value compared with the column
 *                 passes through; null for a column compared with a value as it is.
 * @param metamodel the metamodel for the column.
 * @param secondaryMetamodel the secondary metamodel for the column: the referenced primary key metamodel for
 *                           foreign keys, or the component's own metamodel for compound key components.
 */
public record ColumnImpl(
        Name columnName,
        int index,
        Class<?> type,
        Class<?> valueType,
        Class<?> parameterType,
        boolean primaryKey,
        GenerationStrategy generation,
        String sequence,
        boolean foreignKey,
        GenerationStrategy foreignKeyGeneration,
        int keyIndex,
        boolean nullable,
        boolean insertable,
        boolean updatable,
        boolean version,
        boolean ref,
        @Nullable String function,
        Metamodel<Data, ?> metamodel,
        Metamodel<Data, ?> secondaryMetamodel
) implements Column {

    /** Returns this column, written by an insert and an update as given. */
    ColumnImpl written(boolean insertable, boolean updatable) {
        return new ColumnImpl(columnName, index, type, valueType, parameterType, primaryKey, generation, sequence, foreignKey,
                foreignKeyGeneration, keyIndex, nullable, insertable, updatable, version, ref, function, metamodel,
                secondaryMetamodel);
    }

    /**
     * Gets the name of the column.
     *
     * @return the column name.
     */
    @Override
    public String name() {
        return columnName.name();
    }

    /**
     * Returns the hash of the position and the name, which tell the columns of a type apart. Every update puts the
     * columns it writes in a map, so this leaves out the components that add nothing to that.
     */
    @Override
    public int hashCode() {
        return 31 * index + columnName.name().hashCode();
    }

    /**
     * Gets the qualified name of the column, including escape characters where necessary.
     *
     * @param dialect the SQL dialect.
     * @return the qualified column name.
     */
    @Override
    public String qualifiedName(SqlDialect dialect) {
        return columnName.qualified(dialect);
    }
}
