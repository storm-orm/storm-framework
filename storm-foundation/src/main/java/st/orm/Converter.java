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

import org.jspecify.annotations.Nullable;

/**
 * Converts between an entity value type and a database column type.
 *
 * <p>A converter maps a component value of type {@code E} to a JDBC-compatible value of type {@code D}, and back again.
 * Converters are used when a record component is not directly supported by the SQL driver or when a custom mapping is
 * desired.</p>
 *
 * <p>Conversion is applied in one of the following ways:</p>
 *
 * <ul>
 *     <li><strong>Explicit conversion</strong>
 *         A converter can be selected directly through {@link st.orm.Convert @Convert}.</li>
 *     <li><strong>Auto-apply</strong>
 *         A converter can be automatically applied by marking the class with {@link DefaultConverter}. Default
 *         converters are used only when no explicit converter is present.</li>
 *     <li><strong>No conversion</strong>
 *         If a component has neither an explicit converter nor an applicable auto-apply converter, Storm uses the
 *         built-in mapping.</li>
 * </ul>
 *
 * <p>Implementations must provide a public no-argument constructor so Storm can instantiate them during classpath
 * scanning.</p>
 *
 * @param <D> the database-visible type (JDBC-compatible).
 * @param <E> the entity value type.
 * @since 1.7
 */
public interface Converter<D, E> {

    /**
     * Converts an entity value to a database column value.
     *
     * @param value the entity value, possibly {@code null}.
     * @return the database-compatible value, possibly {@code null}.
     */
    @Nullable D toDatabase(@Nullable E value);

    /**
     * Converts a database column value to an entity value.
     *
     * <p>The value becomes part of a record, so it must not change after it is returned: a record replaces a value
     * and never changes it. A change made inside the value of an entity is not seen when the entity is updated in
     * the transaction that read it, so it is not written. The value is used as it is returned, without a copy.</p>
     *
     * @param dbValue the column value read from the database, possibly {@code null}.
     * @return the converted entity value, possibly {@code null}; it must not change after it is returned.
     */
    @Nullable E fromDatabase(@Nullable D dbValue);
}
