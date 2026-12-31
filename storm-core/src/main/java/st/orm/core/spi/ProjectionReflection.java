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
import st.orm.DbUuid;
import st.orm.FK;
import st.orm.Inline;
import st.orm.Json;
import st.orm.PK;
import st.orm.Persist;
import st.orm.PersistenceException;
import st.orm.Projected;
import st.orm.ProjectionOf;
import st.orm.UK;
import st.orm.Version;
import st.orm.mapping.RecordField;
import st.orm.mapping.RecordType;

/**
 * Describes a projection that names its source with {@link ProjectionOf} by the keys and the value mapping of that
 * source, and every other type as the language's own reflection describes it.
 *
 * <p>A component has the annotations it declares, and those of the source component it reads that make it a key or say
 * how its value is read. A component that names one by a path of more than one name is a foreign key where that
 * one is, and no primary or unique key, as the path can lead to another row. Every part of Storm that reads a key or a
 * value mapping reads it from the record field, so a primary key, a foreign key, a converter, a JSON module, an enum
 * mapping or the form of a UUID applies to the projection as it applies to the source, whether or not the projection
 * repeats the annotation.</p>
 *
 * @since 1.18
 */
final class ProjectionReflection implements ORMReflection {

    /** The annotations that select a value mapping. A component that declares one has a value mapping of its own. */
    private static final Set<Class<? extends Annotation>> VALUE_MAPPINGS =
            Set.of(Convert.class, Json.class, DbEnum.class, DbUuid.class);

    /** The annotations that make a component a key, which it is in every projection of its source. */
    private static final Set<Class<? extends Annotation>> KEYS = Set.of(PK.class, FK.class, UK.class);

    /**
     * The annotations that state the place of a component in its own type: its column, which is named through
     * {@link ProjectionSource#columnField(RecordField)}, and what writes do with it.
     */
    private static final Set<Class<? extends Annotation>> STRUCTURE = Set.of(
            DbColumn.class, DbColumns.class, Inline.class, Persist.class, Projected.class, Version.class);

    private final ORMReflection delegate;

    private final ClassValue<Optional<RecordType>> types = new ClassValue<>() {
        @Override
        protected Optional<RecordType> computeValue(Class<?> type) {
            return delegate.findRecordType(type).map(ProjectionReflection.this::withSourceMapping);
        }
    };

    /** The primary key per type; empty for a type that has none. */
    private final ClassValue<Optional<RecordField>> primaryKeys = new ClassValue<>() {
        @Override
        protected Optional<RecordField> computeValue(Class<?> type) {
            return findRecordType(type).stream()
                    .flatMap(recordType -> recordType.fields().stream())
                    .filter(field -> field.isAnnotationPresent(PK.class))
                    .findFirst();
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
        if (ProjectionSource.find(type.type()).flatMap(delegate::findRecordType).isEmpty()) {
            return type;
        }
        var fields = type.fields().stream()
                .map(field -> {
                    var source = findSource(field);
                    return source == null ? field : withMapping(field, source);
                })
                .toList();
        return new RecordType(type.type(), type.constructor(), type.annotations(), fields);
    }

    /**
     * Returns the component of the source that a component of a projection reads. A path can lead to a component of
     * another projection, which has the mapping of its own source.
     */
    private @Nullable RecordField findSource(RecordField field) {
        var found = ProjectionSource.findField(delegate, field);
        if (found == null || ProjectionSource.findPath(found) != null) {
            return found;
        }
        var origin = ProjectionSource.findField(delegate, found);
        return origin == null ? found : withMapping(found, origin);
    }

    private static RecordField withMapping(RecordField field, RecordField source) {
        boolean ownValueMapping = selectsValueMapping(field);
        // A list that no annotation maps to a column holds rows of another table, and is no key of its own row.
        boolean rows = field.type() == List.class && !ownValueMapping && !selectsValueMapping(source);
        String path = ProjectionSource.findPath(field);
        boolean ownComponent = path == null || !path.contains(".");
        var annotations = new ArrayList<>(field.annotations());
        for (var annotation : source.annotations()) {
            var type = annotation.annotationType();
            boolean applies = KEYS.contains(type)
                    ? !rows && (ownComponent || type == FK.class)
                    : !ownValueMapping && !STRUCTURE.contains(type);
            if (applies && !field.isAnnotationPresent(type)) {
                annotations.add(annotation);
            }
        }
        // Every row has a value for its primary key.
        boolean nullable = field.nullable() && !(ownComponent && source.isAnnotationPresent(PK.class));
        return new RecordField(field.declaringType(), field.name(), field.type(), field.genericType(),
                nullable, field.mutable(), field.method(), annotations);
    }

    private static boolean selectsValueMapping(RecordField field) {
        return VALUE_MAPPINGS.stream().anyMatch(field::isAnnotationPresent);
    }

    /**
     * Returns a field with the annotations its own type declares, and without those of a source.
     */
    RecordField declaredField(RecordField field) {
        return delegate.getRecordType(field.declaringType()).fields().stream()
                .filter(declared -> declared.name().equals(field.name()))
                .findFirst()
                .orElse(field);
    }

    /**
     * Returns whether the declaring type of a field states its value mapping, before that of a source applies.
     */
    boolean declaresValueMapping(RecordField field) {
        return selectsValueMapping(declaredField(field));
    }

    @Override
    public @Nullable Object getId(Data data) {
        var primaryKey = primaryKeys.get(data.getClass())
                .orElseThrow(() -> new PersistenceException("No PK found for %s.".formatted(data.getClass().getName())));
        return delegate.invoke(primaryKey, data);
    }

    @Override
    public Object getRecordValue(Object record, int index) {
        return delegate.getRecordValue(record, index);
    }

    @Override
    public Optional<Class<?>> findValueClass(RecordField field) {
        return delegate.findValueClass(field);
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
