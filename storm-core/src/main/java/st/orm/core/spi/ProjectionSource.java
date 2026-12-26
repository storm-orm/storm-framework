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
package st.orm.core.spi;

import java.util.Optional;
import org.jspecify.annotations.Nullable;
import st.orm.Entity;
import st.orm.ProjectionOf;
import st.orm.mapping.RecordField;

/**
 * Resolves the source entity a projection names with {@link ProjectionOf}, and the fields it maps its columns by.
 *
 * @since 1.18
 */
public final class ProjectionSource {

    /** The source entity per projection type; empty for a type that names none. */
    private static final ClassValue<Optional<Class<? extends Entity<?>>>> SOURCE = new ClassValue<>() {
        @Override
        protected Optional<Class<? extends Entity<?>>> computeValue(Class<?> type) {
            return Optional.ofNullable(type.getAnnotation(ProjectionOf.class)).map(ProjectionOf::value);
        }
    };

    private ProjectionSource() {
    }

    /**
     * Returns the source entity of a projection.
     *
     * @param type the type to inspect.
     * @return the source entity, or empty when the type names none.
     */
    public static Optional<Class<? extends Entity<?>>> find(Class<?> type) {
        return SOURCE.get(type);
    }

    /**
     * Returns the entity whose rows a type reads: the source entity of a projection that names one, and the type
     * itself otherwise.
     *
     * @param type the type to inspect.
     * @return the source entity, or the type itself.
     */
    public static Class<?> entityOf(Class<?> type) {
        var source = find(type);
        return source.isPresent() ? source.get() : type;
    }

    /**
     * Returns the component of the source entity that has the name of the given field.
     *
     * @param field a field of any record type.
     * @return the component of the source entity, or {@code null} when the declaring type names no source entity or
     *         the entity has no component of that name.
     */
    public static @Nullable RecordField findField(RecordField field) {
        var source = find(field.declaringType()).orElse(null);
        return source == null
                ? null
                : Providers.getORMReflection().findRecordType(source).stream()
                        .flatMap(type -> type.fields().stream())
                        .filter(candidate -> candidate.name().equals(field.name()))
                        .findFirst()
                        .orElse(null);
    }

    /**
     * Returns the field a column is named by: the component of the source entity where there is one, and the field
     * itself otherwise. The entity's own field goes to the name resolvers, so a projection and its source entity
     * always name the same column.
     *
     * @param field a field of any record type.
     * @return the field to resolve the column name of.
     */
    public static RecordField columnField(RecordField field) {
        var source = findField(field);
        return source != null ? source : field;
    }

    /**
     * Returns whether a field states itself how its value is read, through a converter, a JSON or an enum mapping. A
     * component of a projection that states none takes the value mapping of its source entity.
     *
     * @param field a field of any record type.
     * @return {@code true} if the type that declares the field also declares its value mapping.
     */
    public static boolean declaresValueMapping(RecordField field) {
        return ((ProjectionReflection) Providers.getORMReflection()).declaresValueMapping(field);
    }
}
