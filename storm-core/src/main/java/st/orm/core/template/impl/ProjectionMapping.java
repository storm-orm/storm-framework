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
import static java.util.stream.Collectors.joining;
import static st.orm.core.spi.Providers.getORMConverter;
import static st.orm.core.template.impl.RecordReflection.findPkField;
import static st.orm.core.template.impl.RecordReflection.getRecordFields;
import static st.orm.core.template.impl.RecordReflection.getReferredType;
import static st.orm.core.template.impl.RecordReflection.isRecord;
import static st.orm.core.template.impl.RecordReflection.storesUuidDifferently;
import static st.orm.core.template.impl.RecordValidation.boxed;
import static st.orm.core.template.impl.RecordValidation.rowIdentityType;

import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import st.orm.Data;
import st.orm.DbColumn;
import st.orm.DbColumns;
import st.orm.DbEnum;
import st.orm.DbTable;
import st.orm.DbUuid;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Inline;
import st.orm.PK;
import st.orm.Persist;
import st.orm.Projected;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.ProjectionQuery;
import st.orm.Ref;
import st.orm.SqlTemplateException;
import st.orm.UK;
import st.orm.Version;
import st.orm.core.spi.ProjectionSource;
import st.orm.mapping.RecordField;
import st.orm.mapping.RecordType;

/**
 * Validates a projection that names its source with {@link ProjectionOf}: what its components take from the source, and
 * the lists it declares.
 *
 * <p>Every check reads the model alone, so a projection that cannot be read is refused before a statement runs, with
 * the path of the component and what to declare instead.</p>
 *
 * @since 1.18
 */
final class ProjectionMapping {

    /** The annotations that map a component to a column, which a list does not have. */
    private static final List<Class<? extends Annotation>> COLUMN_ANNOTATIONS = List.of(PK.class, FK.class, UK.class,
            DbColumn.class, DbColumns.class, DbEnum.class, DbUuid.class, Version.class, Persist.class, Inline.class);

    private ProjectionMapping() {
    }

    /**
     * Validates that a type that names a source is a projection. An entity maps a table by itself, and a type
     * that is not {@link Data} is not read from a table.
     *
     * @param type any type.
     * @return an empty string if the type is a projection or names no source, otherwise an error message.
     */
    static String validateUse(Class<?> type) {
        return ProjectionSource.find(type).isEmpty()
                || Data.class.isAssignableFrom(type) && !Entity.class.isAssignableFrom(type)
                ? ""
                : "@ProjectionOf must only be used on types that implement Projection or Data, and not on an entity: %s."
                        .formatted(type.getSimpleName());
    }

    /**
     * Validates a projection against its source.
     *
     * @param type the projection.
     * @param recordType the record type of the projection.
     * @return an empty string if the projection is valid, otherwise an error message. A type that names no source
     *         is valid as long as it declares no list.
     * @throws SqlTemplateException if a foreign key of the source cannot be resolved.
     */
    static String validate(Class<? extends Data> type, RecordType recordType) throws SqlTemplateException {
        String useMessage = validateUse(type);
        if (!useMessage.isEmpty()) {
            return useMessage;
        }
        var misplaced = ProjectionSource.isEntityOrProjection(type)
                ? findMisplacedRows(type).orElse(null)
                : null;    // Any other type is filled by its caller, with rows as the caller sees fit.
        if (misplaced != null) {
            String rows = requireNonNull(ProjectionLists.rowType(misplaced)).getSimpleName();
            return ProjectionSource.find(misplaced.declaringType()).isPresent()
                    ? "%s holds rows of %s, which are read as a List. Declare it as List<%2$s>."
                            .formatted(path(misplaced), rows)
                    : "%s holds rows of %s, which only a projection with @ProjectionOf can have. Declare a List on such a projection, or map it to a column with @Json."
                            .formatted(path(misplaced), rows);
        }
        String annotationMessage = validateAnnotations(type);
        if (!annotationMessage.isEmpty()) {
            return annotationMessage;
        }
        var source = ProjectionSource.find(type).orElse(null);
        if (source == null) {
            var held = ProjectionSource.isEntityOrProjection(type) ? ProjectionPaths.findHeldProjection(type) : null;
            return held == null
                    ? ""
                    : "%1$s refers to %2$s, which maps a component by path from %3$s. Such a projection is part of a projection with @ProjectionOf, and of no other type. Refer to it as Ref<%2$s>, or to %3$s."
                            .formatted(path(held), held.type().getSimpleName(),
                                    ProjectionSource.sourceOf(held.type()).getSimpleName());
        }
        String name = type.getSimpleName();
        String sourceName = source.getSimpleName();
        for (var annotation : List.of(DbTable.class, ProjectionQuery.class)) {
            if (recordType.isAnnotationPresent(annotation)) {
                return "%s reads the rows of %s, so @ProjectionOf cannot be combined with @%s."
                        .formatted(name, sourceName, annotation.getSimpleName());
            }
        }
        if (!ProjectionLists.isReadByItself(source)) {
            return "%s cannot be a projection of %s. @ProjectionOf names a record or data class that maps a table or a query by itself, and not a sealed entity or one of its subtypes."
                    .formatted(name, sourceName);
        }
        var original = ProjectionSource.find(source);
        if (original.isPresent()) {
            return "%s cannot be a projection of %s, which is a projection of %s itself. Use @ProjectionOf(%3$s)."
                    .formatted(name, sourceName, original.get().getSimpleName());
        }
        String queryMessage = RecordValidation.validateProjectionQuery(source);
        if (!queryMessage.isEmpty()) {
            return queryMessage;
        }
        for (var field : recordType.fields()) {
            String message = ProjectionLists.isList(field)
                    ? validateList(field, recordType)
                    : validateComponent(field, source);
            if (!message.isEmpty()) {
                return message;
            }
        }
        var joined = recordType.fields().stream().filter(ProjectionLists::isJoined)
                .map(ProjectionMapping::path).toList();
        if (joined.size() > 1) {
            return "%s are joined to the same rows of %s, and would multiply each other's rows. Keep joined on one of them."
                    .formatted(String.join(" and ", joined), name);
        }
        for (var queryColumn : RecordReflection.getQueryColumns(type)) {
            if (ProjectionPaths.mapsPaths(type) && RecordReflection.findQueryColumn(source, queryColumn.field()).isEmpty()) {
                return "%1$s maps a component by path, so its query column '%2$s' is one of %3$s. Declare it on %3$s."
                        .formatted(name, queryColumn.field(), sourceName);
            }
        }
        String idMessage = validateIdType(type, source);
        if (!idMessage.isEmpty()) {
            return idMessage;
        }
        return findCycle(type, new ArrayList<>())
                .map(cycle -> "%s reads itself without end: %s. Leave one of them out, or declare a foreign key as Ref."
                        .formatted(name, cycle))
                .orElse("");
    }

    /**
     * Validates that {@link Projected} is on components it applies to: a component of a projection that names its source,
     * and a list of one for the attributes that say how a list is read.
     */
    private static String validateAnnotations(Class<?> type) {
        for (var field : getRecordFields(type)) {
            var projected = field.getAnnotation(Projected.class);
            if (projected != null) {
                boolean readsList = projected.joined() || ProjectionLists.throughType(field) != null;
                if (ProjectionSource.find(type).isEmpty()) {
                    return "%s is not a component of a projection with @ProjectionOf, so @Projected does not apply to it. Remove @Projected."
                            .formatted(path(field));
                }
                if (readsList && !ProjectionLists.isList(field)) {
                    return "%s is not a list of rows, so through and joined do not apply to it. Remove them from @Projected."
                            .formatted(path(field));
                }
                if (!readsList && projected.value().isEmpty()) {
                    return "%s has a @Projected that names no path and no type to go through, and joins nothing. Remove @Projected."
                            .formatted(path(field));
                }
            }
            if (isInline(field)) {
                String message = validateAnnotations(field.type());
                if (!message.isEmpty()) {
                    return message;
                }
            }
        }
        return "";
    }

    /** Returns whether a field holds a record whose components are columns of the same table. */
    private static boolean isInline(RecordField field) {
        return isRecord(field.type()) && !field.isAnnotationPresent(FK.class) && getORMConverter(field).isEmpty();
    }

    /**
     * Returns the first component among the columns of a type, its inline records included, that holds rows of an
     * entity or projection without being a list of a projection. Such a component is not a column and cannot be read.
     */
    private static Optional<RecordField> findMisplacedRows(Class<?> type) {
        for (var field : getRecordFields(type)) {
            if (ProjectionLists.rowType(field) != null) {
                if (!ProjectionLists.isList(field)) {
                    return Optional.of(field);
                }
            } else if (isInline(field)) {
                var misplaced = findMisplacedRows(field.type());
                if (misplaced.isPresent()) {
                    return misplaced;
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Validates the id type of a projection against the primary key of the source, which identifies its rows whether the projection maps the key or leaves it out.
     */
    private static String validateIdType(Class<? extends Data> type, Class<?> source) {
        var declared = RecordReflection.findTypeArgument(type, Projection.class).orElse(null);
        var key = findPkField(source).orElse(null);
        if (declared == null || declared == Void.class || key == null) {
            return "";
        }
        var identity = rowIdentityType(key, new HashSet<>());
        return identity == null || declared == boxed(identity)
                ? ""
                : "Projection %s declares id type %s, but the primary key %s.%s identifies rows by %s.".formatted(
                        type.getSimpleName(), declared.getSimpleName(), source.getSimpleName(), key.name(),
                        identity.getSimpleName());
    }

    private static String validateComponent(RecordField field, Class<?> source) throws SqlTemplateException {
        String path = path(field);
        String declaredPath = ProjectionSource.findPath(field);
        if (declaredPath != null) {
            String pathMessage = ProjectionPaths.validatePath(path, source, declaredPath);
            if (!pathMessage.isEmpty()) {
                return pathMessage;
            }
        }
        var sourceField = ProjectionSource.findField(field);
        String sourcePath = "%s.%s".formatted(source.getSimpleName(), declaredPath == null ? field.name() : declaredPath);
        if (field.isAnnotationPresent(PK.class) && declaredPath != null
                && (declaredPath.contains(".") || sourceField == null || !sourceField.isAnnotationPresent(PK.class))) {
            return "%s is marked as @PK, but %s is not the primary key of %s. Remove @PK."
                    .formatted(path, sourcePath, source.getSimpleName());
        }
        if (field.isAnnotationPresent(PK.class)
                && (sourceField == null || !sourceField.isAnnotationPresent(PK.class))) {
            return findPkField(source)
                    .map(key -> "%s is not the primary key of %s. Name the component '%s', as %2$s does.".formatted(path,
                            source.getSimpleName(), key.name()))
                    .orElseGet(() -> "%s is marked as @PK, but %s has no primary key. Remove @PK.".formatted(path,
                            source.getSimpleName()));
        }
        if (field.isAnnotationPresent(FK.class)
                && (sourceField == null || !sourceField.isAnnotationPresent(FK.class))) {
            return declaredPath == null
                    ? "%s takes its column from the foreign key of the same name, and %s declares no foreign key '%s'."
                            .formatted(path, source.getSimpleName(), field.name())
                    : "%s is marked as @FK, but %s is no foreign key. Remove @FK.".formatted(path, sourcePath);
        }
        if (sourceField == null) {
            return "%s is not a component of %s. Use the name of a component of %2$s, name the path it reads with @Projected, or map the column on %2$s."
                    .formatted(path, source.getSimpleName());
        }
        if (field.isAnnotationPresent(UK.class) && ProjectionPaths.readsOtherTable(field)) {
            return "%s is marked as @UK, but %s is a column of another row and no key of %s. Remove @UK."
                    .formatted(path, sourcePath, source.getSimpleName());
        }
        if (declaredPath != null && !field.nullable()) {
            // A row without the foreign key on the way has no value for the component.
            var steps = ProjectionSource.follow(source, declaredPath);
            for (var step : steps.subList(0, steps.size() - 1)) {
                if (step.nullable()) {
                    return "%s is not nullable, but %s on its path is. Declare it nullable.".formatted(path, path(step));
                }
            }
        }
        if (namesOtherColumn(field, sourceField)) {
            return "%s takes its column from %s. Remove the column name.".formatted(path, sourcePath);
        }
        if (field.isAnnotationPresent(DbUuid.class) && getORMConverter(sourceField).isEmpty()
                && storesUuidDifferently(field, sourceField)) {
            return "%s stores its UUID in another form than %s. Remove @DbUuid.".formatted(path, sourcePath);
        }
        if (sourceField.isAnnotationPresent(FK.class)) {
            return validateForeignKey(field, sourceField, path, sourcePath);
        }
        if (field.isAnnotationPresent(PK.class) && boxed(field.type()) != boxed(sourceField.type())) {
            return "%s has type %s, but the primary key %s has type %s.".formatted(path,
                    field.type().getSimpleName(), sourcePath, sourceField.type().getSimpleName());
        }
        boolean sameType = boxed(field.type()) == boxed(sourceField.type());
        boolean inline = getORMConverter(sourceField).isEmpty()
                && (isRecord(sourceField.type()) || getORMConverter(field).isEmpty() && isRecord(field.type()));
        if (!sameType && inline) {
            return "%s has type %s, but %s has type %s. An inline record takes its columns from its own components, so both must have the same type."
                    .formatted(path, field.type().getSimpleName(), sourcePath, sourceField.type().getSimpleName());
        }
        if (!sameType && getORMConverter(sourceField).isPresent() && !ProjectionSource.declaresValueMapping(field)) {
            return "%s has type %s, but %s converts its column to %s. Use that type, or select a converter with @Convert."
                    .formatted(path, field.type().getSimpleName(), sourcePath, sourceField.type().getSimpleName());
        }
        if (!sameType && !ProjectionSource.declaresValueMapping(field) && getORMConverter(field).isEmpty()) {
            return "%s has type %s, but %s has type %s. Use that type, or select a converter with @Convert."
                    .formatted(path, field.type().getSimpleName(), sourcePath, sourceField.type().getSimpleName());
        }
        return "";
    }

    private static String validateForeignKey(RecordField field, RecordField sourceField, String path, String sourcePath)
            throws SqlTemplateException {
        var source = ProjectionSource.sourceOf(getReferredType(sourceField));
        if (!Data.class.isAssignableFrom(field.type()) && !Ref.class.isAssignableFrom(field.type())) {
            return "%s has type %s, but %s is a foreign key to %s. Use %4$s, Ref<%4$s>, or a projection with @ProjectionOf(%4$s)."
                    .formatted(path, field.type().getSimpleName(), sourcePath, source.getSimpleName());
        }
        var target = getReferredType(field);
        if (ProjectionSource.sourceOf(target) != source) {
            return "%s refers to %s, but the foreign key %s refers to %s. Use %4$s, or a projection with @ProjectionOf(%4$s)."
                    .formatted(path, target.getSimpleName(), sourcePath, source.getSimpleName());
        }
        if (sourceField.nullable() && !field.nullable()) {
            // The inner join of a foreign key that is not nullable leaves out the rows that have none.
            return "%s is not nullable, but the foreign key %s is. Declare it nullable.".formatted(path, sourcePath);
        }
        return "";
    }

    private static String validateList(RecordField field, RecordType recordType) throws SqlTemplateException {
        String path = path(field);
        var elementType = requireNonNull(ProjectionLists.elementType(field));
        String elementName = elementType.getSimpleName();
        if (!ProjectionLists.isReadByItself(elementType)) {
            return "%s is a list of %s. The element of a list is an entity or a projection that is a record or data class, and not a sealed entity or one of its subtypes."
                    .formatted(path, elementName);
        }
        var elementSource = ProjectionSource.sourceOf(elementType);
        String useMessage = validateUse(elementType);
        if (!useMessage.isEmpty()) {
            return useMessage;
        }
        for (var annotation : COLUMN_ANNOTATIONS) {
            if (field.isAnnotationPresent(annotation)) {
                return "%s is a list of %s, which holds rows of %s and has no column. Remove @%s."
                        .formatted(path, elementName, elementSource.getSimpleName(), annotation.getSimpleName());
            }
        }
        if (recordType.fields().stream().noneMatch(candidate -> candidate.isAnnotationPresent(PK.class))) {
            return "%s declares the list %s, so it must map its primary key: the elements of the list are read by it."
                    .formatted(field.declaringType().getSimpleName(), path);
        }
        if (findPkField(elementSource).isEmpty()) {
            return "%s cannot be read: %s has no primary key, which orders the elements of a list."
                    .formatted(path, elementSource.getSimpleName());
        }
        try {
            ProjectionLists.connect(field);
        } catch (SqlTemplateException e) {
            return requireNonNull(e.getMessage());
        }
        return "";
    }

    /**
     * Returns the cycle of projections the read of a type would follow without end, through its lists and through
     * the foreign keys it joins.
     *
     * @param type the projection.
     * @param path the components followed so far, each as the type that declares it and its path.
     */
    private static Optional<String> findCycle(Class<?> type, List<Step> path) {
        for (int i = 0; i < path.size(); i++) {
            if (path.get(i).declaringType() == type) {
                return path.subList(i, path.size()).stream().anyMatch(Step::list)
                        ? Optional.of(path.subList(i, path.size()).stream().map(Step::path).collect(joining(" -> "))
                                + " -> " + type.getSimpleName())
                        : Optional.empty();    // A cycle of foreign keys alone has a rule of its own.
            }
        }
        for (var field : getRecordFields(type)) {
            var elementType = ProjectionLists.elementType(field);
            var next = elementType != null
                    ? elementType
                    : isRecord(field.type()) && getORMConverter(field).isEmpty() ? field.type() : null;
            if (next == null || !isRecord(next)) {
                continue;
            }
            path.add(new Step(type, path(field), elementType != null));
            var cycle = findCycle(next, path);
            path.removeLast();
            if (cycle.isPresent()) {
                return cycle;
            }
        }
        return Optional.empty();
    }

    /** A component a read follows to another type: a list, or a record that is part of the row. */
    private record Step(Class<?> declaringType, String path, boolean list) {}

    private static String path(RecordField field) {
        return "%s.%s".formatted(field.declaringType().getSimpleName(), field.name());
    }

    private static boolean namesOtherColumn(RecordField field, RecordField sourceField) throws SqlTemplateException {
        var names = RecordReflection.getDeclaredColumnNames(ProjectionSource.declaredField(field));
        return !names.isEmpty() && !names.equals(RecordReflection.getDeclaredColumnNames(sourceField));
    }
}
