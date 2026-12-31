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

import static java.util.Optional.empty;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toUnmodifiableMap;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import st.orm.PersistenceException;
import st.orm.SqlTemplateException;

/**
 * Factory for creating instances of a specific type.
 */
final class EnumMapper {

    private EnumMapper() {
    }

    /**
     * Returns a factory for creating instances of the specified type.
     *
     * @param columnCount the number of columns to use as constructor arguments.
     * @param type the type of the instance to create.
     * @return a factory for creating instances of the specified type.
     * @param <T> the type of the instance to create.
     */
    static <T> Optional<ObjectMapper<T>> getFactory(int columnCount, Class<T> type) {
        if (!type.isEnum()) {
            throw new PersistenceException("Type must be an enum: %s.".formatted(type.getName()));
        }
        if (columnCount == 1) {
            T[] constants = type.getEnumConstants();
            Map<String, T> constantsByName = Stream.of(constants)
                    .collect(toUnmodifiableMap(constant -> ((Enum<?>) constant).name(), identity()));
            return Optional.of(new ObjectMapper<>() {
                @Override
                public Class<?>[] getParameterTypes() {
                    return new Class<?>[] { type };
                }

                @Override
                public T newInstance(Object[] args) throws SqlTemplateException {
                    Object arg = args[0];
                    if (arg == null) {
                        return null;
                    }
                    if (arg instanceof String s) {
                        return getEnumFromName(type, constantsByName, s);
                    }
                    if (arg instanceof Integer n) {
                        return getEnumFromOrdinal(type, constants, n);
                    }
                    throw new SqlTemplateException("Invalid value '%s' for enum %s. Valid values are: %s.".formatted(arg, type.getName(), Arrays.toString(type.getEnumConstants())));
                }
            });
        }
        return empty();
    }

    private static <T> T getEnumFromName(Class<T> enumType, Map<String, T> constantsByName, String name)
            throws SqlTemplateException {
        T constant = constantsByName.get(name);
        if (constant == null) {
            // A column of a fixed length pads the name with blanks.
            constant = constantsByName.get(name.stripTrailing());
        }
        if (constant == null) {
            throw new SqlTemplateException("No enum constant in %s matches the value '%s'. Valid constants are: %s.".formatted(enumType.getName(), name, Arrays.toString(enumType.getEnumConstants())));
        }
        return constant;
    }

    private static <T> T getEnumFromOrdinal(Class<T> enumType, T[] constants, int ordinal)
            throws SqlTemplateException {
        if (ordinal >= 0 && ordinal < constants.length) {
            return constants[ordinal];
        }
        throw new SqlTemplateException("Invalid ordinal %d for enum %s. Valid ordinals are 0 to %d.".formatted(ordinal, enumType.getName(), constants.length - 1));
    }
}
