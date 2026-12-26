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

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import st.orm.Convert;
import st.orm.Data;
import st.orm.DbColumn;
import st.orm.DbColumns;
import st.orm.DbEnum;
import st.orm.FK;
import st.orm.Inline;
import st.orm.Joined;
import st.orm.Json;
import st.orm.PK;
import st.orm.Persist;
import st.orm.ProjectionOf;
import st.orm.UK;
import st.orm.Version;
import st.orm.mapping.RecordField;
import st.orm.mapping.RecordType;

/**
 * Describes a projection that names its source entity with {@link ProjectionOf} by the value mapping of that entity,
 * and every other type as the language's own reflection describes it.
 *
 * <p>A component has the annotations it declares, and those of the entity component of the same name that say how its
 * value is read. Every part of Storm that reads a value mapping reads it from the record field, so a converter, a JSON
 * module or an enum mapping applies to the projection as it applies to the entity.</p>
 *
 * @since 1.18
 */
final class ProjectionReflection implements ORMReflection {

    /** The annotations that select a value mapping. A component that declares one has a value mapping of its own. */
    private static final Set<Class<? extends Annotation>> VALUE_MAPPINGS =
            Set.of(Convert.class, Json.class, DbEnum.class);

    /**
     * The annotations that state the place of a component in its own type: its role as a key, its column, which is
     * named through {@link ProjectionSource#columnField(RecordField)}, and what writes do with it.
     */
    private static final Set<Class<? extends Annotation>> STRUCTURE = Set.of(
            PK.class, FK.class, UK.class, DbColumn.class, DbColumns.class, Inline.class, Joined.class, Persist.class,
            Version.class);

    private final ORMReflection delegate;

    private final ClassValue<Optional<RecordType>> types = new ClassValue<>() {
        @Override
        protected Optional<RecordType> computeValue(Class<?> type) {
            return delegate.findRecordType(type).map(ProjectionReflection.this::withSourceMapping);
        }
    };

    ProjectionReflection(ORMReflection delegate) {
        this.delegate = delegate;
    }

    @Override
    public Optional<RecordType> findRecordType(Class<?> type) {
        return types.get(type);
    }

    private RecordType withSourceMapping(RecordType type) {
        var source = ProjectionSource.find(type.type()).flatMap(delegate::findRecordType).orElse(null);
        if (source == null) {
            return type;
        }
        var fields = type.fields().stream()
                .map(field -> source.fields().stream()
                        .filter(candidate -> candidate.name().equals(field.name()))
                        .findFirst()
                        .map(candidate -> withValueMapping(field, candidate))
                        .orElse(field))
                .toList();
        return new RecordType(type.type(), type.constructor(), type.annotations(), fields);
    }

    private static RecordField withValueMapping(RecordField field, RecordField source) {
        if (selectsValueMapping(field)) {
            return field;
        }
        var annotations = new ArrayList<>(field.annotations());
        for (var annotation : source.annotations()) {
            if (!STRUCTURE.contains(annotation.annotationType())
                    && !field.isAnnotationPresent(annotation.annotationType())) {
                annotations.add(annotation);
            }
        }
        return new RecordField(field.declaringType(), field.name(), field.type(), field.genericType(),
                field.nullable(), field.mutable(), field.method(), annotations);
    }

    private static boolean selectsValueMapping(RecordField field) {
        return VALUE_MAPPINGS.stream().anyMatch(field::isAnnotationPresent);
    }

    /**
     * Returns whether the declaring type of a field states its value mapping, before that of a source entity applies.
     */
    boolean declaresValueMapping(RecordField field) {
        return delegate.getRecordType(field.declaringType()).fields().stream()
                .filter(declared -> declared.name().equals(field.name()))
                .anyMatch(ProjectionReflection::selectsValueMapping);
    }

    @Override
    public Object getId(Data data) {
        return delegate.getId(data);
    }

    @Override
    public Object getRecordValue(Object record, int index) {
        return delegate.getRecordValue(record, index);
    }

    @Override
    public boolean isSupportedType(Object o) {
        return delegate.isSupportedType(o);
    }

    @Override
    public Class<?> getType(Object o) {
        return delegate.getType(o);
    }

    @Override
    public Class<? extends Data> getDataType(Object o) {
        return delegate.getDataType(o);
    }

    @Override
    public boolean isDefaultValue(@Nullable Object o) {
        return delegate.isDefaultValue(o);
    }

    @Override
    public <T> List<Class<? extends T>> getPermittedSubclasses(Class<T> sealedClass) {
        return delegate.getPermittedSubclasses(sealedClass);
    }

    @Override
    public boolean isDefaultMethod(Method method) {
        return delegate.isDefaultMethod(method);
    }

    @Override
    public Object invoke(RecordField field, Object record) {
        return delegate.invoke(field, record);
    }

    @Override
    public Object execute(Object proxy, Method method, Object... args) throws Throwable {
        return delegate.execute(proxy, method, args);
    }
}
