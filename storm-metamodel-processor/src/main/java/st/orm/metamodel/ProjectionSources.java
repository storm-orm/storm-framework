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
package st.orm.metamodel;

import static java.util.stream.Collectors.joining;
import static javax.tools.Diagnostic.Kind.ERROR;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import javax.annotation.processing.Messager;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.PrimitiveType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.Types;
import org.jspecify.annotations.Nullable;

/**
 * Checks the projections that name their source with {@code @ProjectionOf}, and tells their lists apart from
 * their columns.
 *
 * <p>An error is one the runtime model reports as well, at the component that is wrong. Not every error of the runtime
 * model is reported here: the converters of other modules are not known, and one of them can map a record to a column
 * unless {@code @FK} or {@code @Inline} makes it part of the row. What does not follow from the declarations alone is
 * left to the runtime model.</p>
 *
 * @since 1.18
 */
final class ProjectionSources {

    private static final String PROJECTION_OF = "st.orm.ProjectionOf";
    private static final String DATA = "st.orm.Data";
    private static final String ENTITY = "st.orm.Entity";
    private static final String PROJECTION = "st.orm.Projection";
    private static final String REF = "st.orm.Ref";
    private static final String PK = "st.orm.PK";
    private static final String FK = "st.orm.FK";
    private static final String UK = "st.orm.UK";
    private static final String INLINE = "st.orm.Inline";
    private static final String DB_COLUMN = "st.orm.DbColumn";
    private static final String DB_COLUMNS = "st.orm.DbColumns";
    private static final String DB_ENUM = "st.orm.DbEnum";
    private static final String DB_UUID = "st.orm.DbUuid";
    private static final String JSON = "st.orm.Json";
    private static final String CONVERT = "st.orm.Convert";
    private static final String PROJECTED = "st.orm.Projected";
    private static final Set<String> KEYS = Set.of(PK, FK, UK);
    private static final String PROJECTION_QUERY = "st.orm.ProjectionQuery";
    private static final Set<String> TABLE_ANNOTATIONS = Set.of("st.orm.DbTable", PROJECTION_QUERY);
    private static final Set<String> COLUMN_ANNOTATIONS = Set.of(PK, FK, INLINE, DB_COLUMN, DB_COLUMNS, DB_ENUM,
            DB_UUID, "st.orm.UK", "st.orm.Version", "st.orm.Persist");
    private static final Set<String> VALUE_MAPPINGS = Set.of(CONVERT, JSON, DB_ENUM, DB_UUID);

    /** The annotations that say whether a component of a Java record is nullable. */
    private static final Set<String> NULLABLE = Set.of("org.jspecify.annotations.Nullable",
            "jakarta.annotation.Nullable", "javax.annotation.Nullable");
    private static final Set<String> NON_NULL = Set.of("org.jspecify.annotations.NonNull",
            "jakarta.annotation.Nonnull", "javax.annotation.Nonnull");

    /** The annotations the Kotlin compiler adds for the type of a component, which decides there. */
    private static final Set<String> KOTLIN_NULLABLE = Set.of("org.jetbrains.annotations.Nullable");
    private static final Set<String> KOTLIN_NON_NULL = Set.of("org.jetbrains.annotations.NotNull");

    /**
     * A component of a record, with the annotations that it and its type are declared with, and with the key annotations
     * of its source when it belongs to a projection.
     */
    private record Component(TypeElement type, String name, TypeMirror fieldType, Element element,
                             List<AnnotationMirror> annotations) {

        boolean has(String annotation) {
            return annotations.stream().anyMatch(mirror -> isAnnotation(mirror, annotation));
        }

        boolean hasAny(Set<String> names) {
            return names.stream().anyMatch(this::has);
        }

        /** Returns whether an annotation maps the component to a column, by a JSON module or a converter. */
        boolean isColumn() {
            return has(JSON) || annotations.stream().anyMatch(mirror -> isAnnotation(mirror, CONVERT)
                    && !Boolean.TRUE.equals(attribute(mirror, "disableConversion")));
        }

        /** Returns the form in which a UUID is stored, as {@code @DbUuid} declares. */
        String uuidForm() {
            return annotations.stream()
                    .filter(annotation -> isAnnotation(annotation, DB_UUID))
                    .map(annotation -> attribute(annotation, "value"))
                    .filter(Objects::nonNull)
                    .map(Object::toString)
                    .findFirst().orElse("NATIVE");
        }

        /** Returns whether the component declares how its value is read, rather than taking that from its source. */
        boolean declaresValueMapping() {
            return hasAny(VALUE_MAPPINGS);
        }

        /** Returns whether the record a component holds is read as part of the row, which no converter can change. */
        boolean isPartOfRow() {
            return has(FK) || has(INLINE);
        }

        /** Returns whether the component is a list that is read in the statement of its projection. */
        boolean isJoined() {
            return Boolean.TRUE.equals(projected("joined"));
        }

        /** Returns the type that a list goes through, or {@code null} for a list that names none. */
        @Nullable Object through() {
            var through = projected("through");
            return through instanceof TypeMirror type && hasName(asTypeElement(type), DATA) ? null : through;
        }

        /** Returns the value {@code @Projected} is given for an attribute, or {@code null} when it leaves it out. */
        private @Nullable Object projected(String attribute) {
            return annotations.stream()
                    .filter(annotation -> isAnnotation(annotation, PROJECTED))
                    .map(annotation -> attribute(annotation, attribute))
                    .filter(Objects::nonNull)
                    .findFirst().orElse(null);
        }

        /** Returns whether the component is a list that no annotation maps to a column. */
        private boolean isPlainList() {
            return hasName(asTypeElement(fieldType), "java.util.List") && !isColumn();
        }

        /**
         * Returns the path that {@code @Projected} names for the component of a projection, or {@code null} for a
         * component that names none, and for one whose type names no source.
         */
        @Nullable String path() {
            return namesSource(type) && projected("value") instanceof String path && !path.isEmpty() ? path : null;
        }

        /** Returns whether the component reads one of the source itself, rather than one that a path can lead to. */
        boolean isOwn() {
            String path = path();
            return path == null || !path.contains(".");
        }

        /**
         * Returns this component of a projection as the key that its source component is. A list of rows is no key of
         * its own row, and a component of another row is no key but a foreign key.
         */
        Component withKeysOf(Component source) {
            if (isPlainList() && !source.isColumn()) {
                return this;
            }
            var applicable = isOwn() ? KEYS : Set.of(FK);
            var keys = source.annotations().stream()
                    .filter(annotation -> applicable.stream().anyMatch(key -> isAnnotation(annotation, key) && !has(key)));
            return new Component(type, name, fieldType, element, Stream.concat(annotations.stream(), keys).toList());
        }

        /** Returns the columns the annotations of the component name. */
        List<ColumnName> columnNames() {
            return annotations.stream().flatMap(ProjectionSources::columnNames).distinct().toList();
        }

        @Override
        public String toString() {
            return "%s.%s".formatted(type.getSimpleName(), name);
        }
    }

    /** A component, by the type that declares it and its name there. */
    record Origin(Element type, String name) {}

    /** A column an annotation names. */
    private record ColumnName(String name, boolean escape) {}

    /**
     * A foreign key, by its path from the source.
     *
     * @param certain whether the runtime model has it as well. It is not certain inside a record that a converter can map
     *                to a column, or when the type it refers to is not known.
     */
    private record ForeignKey(String path, boolean certain) {}

    private final Messager messager;
    private final Types types;
    private final UnaryOperator<@Nullable TypeMirror> idType;
    private final Predicate<TypeElement> isCompiled;

    /**
     * @param messager reports the errors.
     * @param types compares the types of components.
     * @param idType returns the id type an entity or a projection declares, or {@code null} for any other type.
     * @param isCompiled returns whether a type is part of this compilation, rather than read from a class file.
     */
    ProjectionSources(Messager messager, Types types, UnaryOperator<@Nullable TypeMirror> idType,
                      Predicate<TypeElement> isCompiled) {
        this.messager = messager;
        this.types = types;
        this.idType = idType;
        this.isCompiled = isCompiled;
    }

    /**
     * Returns whether a component holds rows of another table, and so is no column of its own.
     *
     * @param type the record.
     * @param name the name of the component.
     */
    boolean isList(TypeElement type, String name) {
        return component(type, name).filter(this::isList).isPresent();
    }

    private boolean isList(Component component) {
        return elementType(component) != null;
    }

    /**
     * Returns the component that says how the value of a component is read: the one of the source for a component of a
     * projection that does not say so itself, and the component itself otherwise.
     *
     * @param type the record.
     * @param name the name of the component.
     */
    static Origin mapping(TypeElement type, String name) {
        return component(type, name)
                .map(ProjectionSources::mapping)
                .map(component -> new Origin(component.type(), component.name()))
                .orElseGet(() -> new Origin(type, name));
    }

    /** Returns the name of the component of a projection that is the primary key, which its source can declare. */
    static Optional<String> primaryKeyName(TypeElement type) {
        return primaryKey(type).map(Component::name);
    }

    private static Component mapping(Component component) {
        var source = component.declaresValueMapping() ? null : sourceComponent(component);
        if (source == null) {
            return component;
        }
        // A path can lead to a component of a projection that the source refers to, which has a source as well.
        var origin = source.declaresValueMapping() || source.path() != null ? null : sourceComponent(source);
        return origin == null ? source : origin;
    }

    /**
     * Returns the component of the source that a component of a projection is a primary or unique key by, and the
     * component itself for any other one.
     *
     * @param type the record.
     * @param name the name of the component.
     */
    static Origin key(TypeElement type, String name) {
        return component(type, name)
                .filter(Component::isOwn)
                .map(ProjectionSources::sourceComponent)
                .map(component -> new Origin(component.type(), component.name()))
                .orElseGet(() -> new Origin(type, name));
    }

    /**
     * Reports a type that names a source and is no projection. An entity maps a table by itself, and a type that
     * is not {@code Data} is not read from a table.
     *
     * @param type any type.
     */
    void checkUse(TypeElement type) {
        if (source(type) != null && !canNameSource(type)) {
            error(type, "@ProjectionOf must only be used on types that implement Projection or Data, and not on an entity: %s."
                    .formatted(type.getSimpleName()));
        }
    }

    /**
     * Reports what is wrong with a record that names its source, or that refers to a type it cannot refer to. A
     * record that is not {@code Data} is filled by its caller, as the caller sees fit.
     *
     * @param type the record.
     */
    void check(TypeElement type) {
        if (!isReadable(type) || !implementsInterface(type, DATA)) {
            return;
        }
        if (isEntityOrProjection(type)) {
            checkMisplacedRows(type, new HashSet<>());
        }
        checkAnnotations(type, new HashSet<>());
        for (var component : components(type)) {
            var target = asTypeElement(component.fieldType());
            if (target != null && component.isPartOfRow() && hasLists(target)) {
                error(component, "%1$s refers to %2$s, which has a list. A projection with lists is read by itself or as the element of a list. Refer to it as Ref<%2$s>, or to a type without lists."
                        .formatted(component, target.getSimpleName()));
            }
            if (target != null && component.isPartOfRow() && !namesSource(type) && isEntityOrProjection(type)
                    && mapsPaths(target, new HashSet<>())) {
                error(component, "%1$s refers to %2$s, which maps a component by path from %3$s. Such a projection is part of a projection with @ProjectionOf, and of no other type. Refer to it as Ref<%2$s>, or to %3$s."
                        .formatted(component, target.getSimpleName(), sourceOf(target).getSimpleName()));
            }
            var referred = component.has(FK) ? target(component) : null;
            if (referred != null && lacksPrimaryKey(referred)) {
                error(component, "%1$s is a foreign key to %2$s, which has no primary key. Declare the key of %2$s with @PK."
                        .formatted(component, referred.getSimpleName()));
            }
        }
        var source = source(type);
        if (source == null || !canNameSource(type)) {
            return;
        }
        for (var annotation : type.getAnnotationMirrors()) {
            if (TABLE_ANNOTATIONS.stream().anyMatch(name -> isAnnotation(annotation, name))) {
                error(type, "%s reads the rows of %s, so @ProjectionOf cannot be combined with @%s.".formatted(
                        type.getSimpleName(), source.getSimpleName(), annotation.getAnnotationType().asElement().getSimpleName()));
            }
        }
        if (isPartOfHierarchy(source)) {
            error(type, "%s cannot be a projection of %s. @ProjectionOf names a record or data class that maps a table or a query by itself, and not a sealed entity or one of its subtypes."
                    .formatted(type.getSimpleName(), source.getSimpleName()));
            return;
        }
        var original = source(source);
        if (original != null) {
            error(type, "%s cannot be a projection of %s, which is a projection of %s itself. Use @ProjectionOf(%3$s)."
                    .formatted(type.getSimpleName(), source.getSimpleName(), original.getSimpleName()));
            return;
        }
        if (!isReadable(source)) {
            return;
        }
        for (var component : components(type)) {
            var element = elementType(component);
            if (element != null) {
                checkList(component, element, source);
            } else if (rowType(component) == null) {
                checkComponent(component, source);
            }
        }
        var joined = components(type).stream().filter(Component::isJoined).toList();
        if (joined.size() > 1) {
            error(joined.getLast(), "%s are joined to the same rows of %s, and would multiply each other's rows. Keep joined on one of them."
                    .formatted(joined.stream().map(Component::toString).collect(joining(" and ")), type.getSimpleName()));
        }
        checkIdType(type, source);
        checkQueryColumns(type, source);
        findCycle(type, new LinkedHashMap<>());
    }

    /**
     * Reports a query column of a projection that maps a component by path which the source does not declare. Such a
     * projection is read from the rows of its source, so a column that a query names is one of the source.
     */
    private void checkQueryColumns(TypeElement type, TypeElement source) {
        if (!mapsPaths(type, new HashSet<>())) {
            return;
        }
        var declared = queryColumnFields(source);
        for (String field : queryColumnFields(type)) {
            if (!declared.contains(field)) {
                error(type, "%1$s maps a component by path, so its query column '%2$s' is one of %3$s. Declare it on %3$s."
                        .formatted(type.getSimpleName(), field, source.getSimpleName()));
            }
        }
    }

    /** Returns the fields of the query columns a type declares. */
    private static List<String> queryColumnFields(TypeElement type) {
        return MetamodelProcessor.queryColumnMirrors(type).stream()
                .flatMap(declaration -> declaration.getElementValues().entrySet().stream())
                .filter(attribute -> attribute.getKey().getSimpleName().contentEquals("field"))
                .map(attribute -> String.valueOf(attribute.getValue().getValue()))
                .toList();
    }

    /**
     * Reports {@code @Projected} on a component it does not apply to, among those of a type and of its {@code @Inline}
     * records.
     *
     * @param type the type to check.
     * @param checked the types checked so far, since a cycle of inline records is reported by a check of its own.
     */
    private void checkAnnotations(TypeElement type, Set<TypeElement> checked) {
        if (!checked.add(type)) {
            return;
        }
        for (var component : components(type)) {
            boolean readsList = component.isJoined() || component.through() != null;
            if (component.has(PROJECTED) && !namesSource(type)) {
                error(component, "%s is not a component of a projection with @ProjectionOf, so @Projected does not apply to it. Remove @Projected."
                        .formatted(component));
            } else if (readsList && !isList(component)) {
                error(component, "%s is not a list of rows, so through and joined do not apply to it. Remove them from @Projected."
                        .formatted(component));
            } else if (component.has(PROJECTED) && !readsList && component.path() == null) {
                error(component, "%s has a @Projected that names no path and no type to go through, and joins nothing. Remove @Projected."
                        .formatted(component));
            }
            var target = asTypeElement(component.fieldType());
            if (target != null && component.has(INLINE)) {
                checkAnnotations(target, checked);
            }
        }
    }

    /** Returns whether a type is known to map a component by path, itself or in a record that is part of its row. */
    private boolean mapsPaths(TypeElement type, Set<TypeElement> visited) {
        return visited.add(type) && hasKnownMappings(type) && components(type).stream()
                .filter(component -> !isList(component))
                .anyMatch(component -> {
                    var target = asTypeElement(component.fieldType());
                    return component.path() != null
                            || target != null && component.isPartOfRow() && mapsPaths(target, visited);
                });
    }

    /**
     * Returns the components a path that {@code @Projected} names passes, the one it leads to included. Reports a path that
     * leads nowhere, and returns an empty list for it, as for a path through a type whose components are not known.
     *
     * @param component the component that has the annotation.
     * @param start the type the path starts at.
     * @param path the path.
     */
    private List<Component> follow(Component component, TypeElement start, String path) {
        String follows = "%s follows the path '%s' from %s, but ".formatted(component, path, start.getSimpleName());
        var steps = new ArrayList<Component>();
        TypeElement current = start;
        for (String name : path.split("\\.", -1)) {
            var previous = steps.isEmpty() ? null : steps.getLast();
            if (current != null && current.getModifiers().contains(Modifier.SEALED)) {
                error(component, follows + "%s is a sealed type, whose components differ per row. End the path at the foreign key to it."
                        .formatted(current.getSimpleName()));
                return List.of();
            }
            if (previous != null && (current == null || !isRecord(current) || !previous.has(FK) && previous.isColumn())) {
                error(component, follows + "'%s' is one column, which has no components.".formatted(previous.name()));
                return List.of();
            }
            if (!isReadable(current)) {
                return List.of();
            }
            var next = component(current, name).orElse(null);
            if (next == null) {
                error(component, follows + "%s has no component '%s'.".formatted(current.getSimpleName(), name));
                return List.of();
            }
            if (isList(next)) {
                error(component, follows + "'%s' is a list of %s, which holds rows of another table."
                        .formatted(name, current.getSimpleName()));
                return List.of();
            }
            if (next.path() != null) {
                error(component, follows + "%s maps '%s' by path itself. Refer to %s in place of %1$s."
                        .formatted(current.getSimpleName(), name, sourceOf(current).getSimpleName()));
                return List.of();
            }
            steps.add(next);
            current = target(next);
        }
        return steps;
    }

    /**
     * Reports the components among the columns of a type, its {@code @Inline} records included, that hold rows of an
     * entity or projection without being a list of a projection. Such a component is not a column and cannot be read.
     *
     * @param type the type to check.
     * @param checked the types checked so far, since a cycle of inline records is reported by a check of its own.
     */
    private void checkMisplacedRows(TypeElement type, Set<TypeElement> checked) {
        if (!checked.add(type) || !hasKnownMappings(type)) {
            return;
        }
        for (var component : components(type)) {
            var rowType = rowType(component);
            var target = asTypeElement(component.fieldType());
            if (rowType != null) {
                if (!isList(component)) {
                    error(component, (source(type) != null
                            ? "%s holds rows of %s, which are read as a List. Declare it as List<%2$s>."
                            : "%s holds rows of %s, which only a projection with @ProjectionOf can have. Declare a List on such a projection, or map it to a column with @Json.")
                            .formatted(component, rowType.getSimpleName()));
                }
            } else if (target != null && component.has(INLINE)) {
                checkMisplacedRows(target, checked);
            }
        }
    }

    private void checkComponent(Component component, TypeElement source) {
        String path = component.path();
        var steps = path == null ? List.<Component>of() : follow(component, source, path);
        if (path != null && steps.isEmpty()) {
            return;     // The path is reported, or leads through a type that is not known.
        }
        var sourceComponent = path == null ? component(source, component.name()).orElse(null) : steps.getLast();
        String sourcePath = "%s.%s".formatted(source.getSimpleName(), path == null ? component.name() : path);
        if (path != null && component.has(PK) && (!component.isOwn() || !sourceComponent.has(PK))) {
            error(component, "%s is marked as @PK, but %s is not the primary key of %s. Remove @PK.".formatted(component,
                    sourcePath, source.getSimpleName()));
        } else if (component.has(PK) && (sourceComponent == null || !sourceComponent.has(PK))) {
            error(component, primaryKey(source)
                    .map(key -> "%s is not the primary key of %s. Name the component '%s', as %2$s does.".formatted(
                            component, source.getSimpleName(), key.name()))
                    .orElseGet(() -> "%s is marked as @PK, but %s has no primary key. Remove @PK.".formatted(
                            component, source.getSimpleName())));
        } else if (component.has(FK) && (sourceComponent == null || !sourceComponent.has(FK))) {
            error(component, path == null
                    ? "%s takes its column from the foreign key of the same name, and %s declares no foreign key '%s'."
                            .formatted(component, source.getSimpleName(), component.name())
                    : "%s is marked as @FK, but %s is no foreign key. Remove @FK.".formatted(component, sourcePath));
        } else if (sourceComponent == null) {
            error(component, "%s is not a component of %s. Use the name of a component of %2$s, name the path it reads with @Projected, or map the column on %2$s."
                    .formatted(component, source.getSimpleName()));
        } else if (component.has(UK) && leadsToOtherRow(steps)) {
            error(component, "%s is marked as @UK, but %s is a column of another row and no key of %s. Remove @UK."
                    .formatted(component, sourcePath, source.getSimpleName()));
        } else if (!checkNullability(component, steps)) {
            return;
        } else if (!component.columnNames().isEmpty() && !component.columnNames().equals(sourceComponent.columnNames())) {
            error(component, "%s takes its column from %s. Remove the column name.".formatted(component, sourcePath));
        } else if (storesUuidDifferently(component, sourceComponent)) {
            error(component, "%s stores its UUID in another form than %s. Remove @DbUuid.".formatted(component, sourcePath));
        } else if (sourceComponent.has(FK)) {
            checkForeignKey(component, sourceComponent, sourcePath);
        } else if (!isSameType(component.fieldType(), sourceComponent.fieldType())) {
            checkOtherType(component, sourceComponent, sourcePath);
        }
    }

    /**
     * Returns whether a path leads to a column of another row: it passes a foreign key, and does not end at the key which
     * that foreign key holds.
     */
    private static boolean leadsToOtherRow(List<Component> steps) {
        int last = steps.size() - 1;
        long foreignKeys = steps.stream().limit(Math.max(last, 0)).filter(step -> step.has(FK)).count();
        boolean heldKey = last > 0 && steps.get(last).has(PK) && steps.get(last - 1).has(FK);
        return foreignKeys > (heldKey ? 1 : 0);
    }

    /**
     * Reports a component that is not nullable where a step of its path before the last one is: a row without the foreign
     * key on the way has no value for it. Returns whether nothing was reported.
     */
    private boolean checkNullability(Component component, List<Component> steps) {
        if (steps.isEmpty() || isNullable(component).orElse(true)) {
            return true;
        }
        var nullable = steps.subList(0, steps.size() - 1).stream().filter(step -> isNullable(step).orElse(false))
                .findFirst();
        nullable.ifPresent(step -> error(component, "%s is not nullable, but %s on its path is. Declare it nullable."
                .formatted(component, step)));
        return nullable.isEmpty();
    }

    private void checkForeignKey(Component component, Component sourceComponent, String sourcePath) {
        var target = target(component);
        var sourceTarget = target(sourceComponent);
        if (sourceTarget != null && (component.fieldType().getKind().isPrimitive()
                || target != null && !implementsInterface(target, DATA))) {
            error(component, "%s has type %s, but %s is a foreign key to %s. Use %4$s, Ref<%4$s>, or a projection with @ProjectionOf(%4$s)."
                    .formatted(component, simpleName(component.fieldType()), sourcePath, sourceOf(sourceTarget).getSimpleName()));
        } else if (target != null && sourceTarget != null && !sourceOf(target).equals(sourceOf(sourceTarget))) {
            error(component, "%s refers to %s, but the foreign key %s refers to %s. Use %4$s, or a projection with @ProjectionOf(%4$s)."
                    .formatted(component, target.getSimpleName(), sourcePath, sourceOf(sourceTarget).getSimpleName()));
        } else if (isNullable(sourceComponent).orElse(false) && !isNullable(component).orElse(true)) {
            error(component, "%s is not nullable, but the foreign key %s is. Declare it nullable.".formatted(component,
                    sourcePath));
        }
    }

    /**
     * Returns whether a component is nullable to the runtime model, or empty when that is not certain. A component of a
     * Java record without an annotation is nullable in a {@code @NullUnmarked} scope alone. In a class file it can have an
     * annotation on its type, which the compiler does not show.
     */
    private Optional<Boolean> isNullable(Component component) {
        boolean kotlin = isKotlin(component.type());
        if (component.hasAny(kotlin ? KOTLIN_NULLABLE : NULLABLE)) {
            return Optional.of(!component.has(PK));
        }
        if (component.hasAny(kotlin ? KOTLIN_NON_NULL : NON_NULL)) {
            return Optional.of(false);
        }
        return kotlin || !isCompiled.test(component.type())
                ? Optional.empty()
                : Optional.of(!component.has(PK) && MetamodelProcessor.isNullUnmarkedScope(component.type()));
    }

    /** Checks a component whose type is not the one of the source, which a primary key and an inline record keep. */
    private void checkOtherType(Component component, Component sourceComponent, String sourcePath) {
        var sourceTarget = asTypeElement(sourceComponent.fieldType());
        if (component.has(PK)) {
            error(component, "%s has type %s, but the primary key %s has type %s.".formatted(component,
                    simpleName(component.fieldType()), sourcePath, simpleName(sourceComponent.fieldType())));
        } else if (sourceTarget != null && isRecord(sourceTarget)
                && !sourceComponent.isColumn() && !component.declaresValueMapping()) {
            error(component, "%s has type %s, but %s has type %s. An inline record takes its columns from its own components, so both must have the same type."
                    .formatted(component, simpleName(component.fieldType()), sourcePath, sourceTarget.getSimpleName()));
        }
    }

    /** Checks the id type of a projection against the primary key of its source, which identifies its rows. */
    private void checkIdType(TypeElement type, TypeElement source) {
        var key = primaryKey(source).orElse(null);
        var declared = asTypeElement(idType.apply(type.asType()));
        var identity = rowIdentityType(source, new HashSet<>());
        if (key != null && declared != null && identity != null && !hasName(declared, "java.lang.Void")
                && !isSameType(declared.asType(), identity)) {
            error(type, "Projection %s declares id type %s, but the primary key %s identifies rows by %s.".formatted(
                    type.getSimpleName(), declared.getSimpleName(), key, simpleName(identity)));
        }
    }

    /**
     * Returns the type that identifies the rows of a type: the one of its primary key, or of the key that a primary key
     * refers to when it is a foreign key or a reference. Returns {@code null} when the key is not known.
     */
    private @Nullable TypeMirror rowIdentityType(TypeElement type, Set<TypeElement> visited) {
        var key = isReadable(type) && visited.add(type) ? primaryKey(type).orElse(null) : null;
        if (key == null) {
            return null;
        }
        if (!key.has(FK) && !hasName(asTypeElement(key.fieldType()), REF)) {
            return key.fieldType();
        }
        var target = target(key);
        return target == null ? null : rowIdentityType(target, visited);
    }

    private void checkList(Component list, TypeElement element, TypeElement source) {
        if (isPartOfHierarchy(element)) {
            error(list, "%s is a list of %s. The element of a list is an entity or a projection that is a record or data class, and not a sealed entity or one of its subtypes."
                    .formatted(list, element.getSimpleName()));
            return;
        }
        var elementSource = namesSource(element) ? source(element) : element;
        if (elementSource == null) {
            return;
        }
        for (var annotation : COLUMN_ANNOTATIONS) {
            if (list.has(annotation)) {
                error(list, "%s is a list of %s, which holds rows of %s and has no column. Remove @%s."
                        .formatted(list, element.getSimpleName(), elementSource.getSimpleName(),
                                annotation.substring(annotation.lastIndexOf('.') + 1)));
            }
        }
        if (primaryKey(list.type()).isEmpty()) {
            error(list, "%s declares the list %s, so it must map its primary key: the elements of the list are read by it."
                    .formatted(list.type().getSimpleName(), list));
        }
        if (!isReadable(elementSource)) {
            return;
        }
        if (primaryKey(elementSource).isEmpty()) {
            error(list, "%s cannot be read: %s has no primary key, which orders the elements of a list.".formatted(list,
                    elementSource.getSimpleName()));
        }
        checkConnection(list, elementSource, source);
    }

    /**
     * Reports a list that nothing connects to its projection, or that more than one foreign key does. The foreign key is
     * one of the type the list goes through, or else of the source of the elements, or the one that its path leads to
     * from there. A list that neither connects is left to the validation, since a coupling table of another module can
     * connect the two.
     *
     * @param list the list.
     * @param elementSource the source of the elements.
     * @param source the source of the projection that declares the list.
     */
    private void checkConnection(Component list, TypeElement elementSource, TypeElement source) {
        var through = list.through();
        var holder = through == null
                ? elementSource
                : checkThroughType(list, through instanceof TypeMirror type ? asTypeElement(type) : null);
        if (holder == null || !isReadable(holder)) {
            return;
        }
        String path = list.path();
        if (path != null) {
            if (checkPathToParent(list, holder, path, source) && !holder.equals(elementSource)) {
                checkElementKey(list, holder, path, elementSource);
            }
            return;
        }
        var foreignKeys = foreignKeys(holder, target -> sourceOf(target).equals(source));
        var certain = foreignKeys.stream().filter(ForeignKey::certain).toList();
        if (foreignKeys.isEmpty()) {
            if (through != null) {
                error(list, "%1$s cannot be read: %2$s declares no foreign key to %3$s. Name the path from %2$s to the foreign key with @Projected(\"...\")."
                        .formatted(list, holder.getSimpleName(), source.getSimpleName()));
            }
            return;
        }
        if (certain.size() > 1) {
            error(list, "%1$s is ambiguous: %2$s refers to %3$s by more than one foreign key: %4$s. Name the one to follow: @Projected(\"%5$s\"%6$s)."
                    .formatted(list, holder.getSimpleName(), source.getSimpleName(), names(holder, certain),
                            certain.getFirst().path(),
                            holder.equals(elementSource) ? "" : ", through = " + holder.getSimpleName()));
            return;
        }
        if (!holder.equals(elementSource)) {
            // With more than one key of which some are not certain, the one the list follows is not known.
            String parentKey = foreignKeys.size() == 1 ? foreignKeys.getFirst().path() : null;
            checkElementKey(list, holder, parentKey, elementSource);
        }
    }

    /**
     * Reports a path of a list that does not end at a foreign key to the source of the projection. Returns whether the
     * path is known to lead there.
     */
    private boolean checkPathToParent(Component list, TypeElement holder, String path, TypeElement source) {
        var steps = follow(list, holder, path);
        if (steps.isEmpty()) {
            return false;
        }
        var foreignKey = steps.getLast();
        if (!foreignKey.has(FK)) {
            error(list, "%1$s follows the path '%2$s' from %3$s, which is no foreign key. The path of a list ends at a foreign key to %4$s."
                    .formatted(list, path, holder.getSimpleName(), source.getSimpleName()));
            return false;
        }
        var referred = target(foreignKey);
        if (referred != null && !sourceOf(referred).equals(source)) {
            error(list, "%1$s follows the path '%2$s' from %3$s, which refers to %4$s. The path of a list ends at a foreign key to %5$s."
                    .formatted(list, path, holder.getSimpleName(), referred.getSimpleName(), source.getSimpleName()));
        }
        return referred != null && sourceOf(referred).equals(source);
    }

    /**
     * Returns the type a list goes through, or {@code null} for one that is not known, and for one that a list
     * cannot go through, which is reported.
     */
    private @Nullable TypeElement checkThroughType(Component list, @Nullable TypeElement type) {
        if (type != null && (isPartOfHierarchy(type) || namesSource(type))) {
            error(list, "%s cannot go through %s. The type to go through is a record or data class that maps a table or a query by itself, and not a sealed entity, one of its subtypes or a type with @ProjectionOf."
                    .formatted(list, type.getSimpleName()));
            return null;
        }
        return type;
    }

    /**
     * Reports a holder that cannot lead to the elements of a list that holds other rows than its own: a query, a type
     * without a primary key, and a type with no foreign key to the source of the elements or with more than one.
     *
     * @param list the list.
     * @param holder the type a list goes through.
     * @param parentKey the foreign key of the holder that the list follows, or {@code null} when it is not known.
     * @param elementSource the source of the elements.
     */
    private void checkElementKey(Component list, TypeElement holder, @Nullable String parentKey,
                                 TypeElement elementSource) {
        if (holder.getAnnotationMirrors().stream().anyMatch(annotation -> isAnnotation(annotation, PROJECTION_QUERY))) {
            error(list, "%1$s cannot go through %2$s, which reads a query. Declare a list of %2$s instead, or of a projection of it."
                    .formatted(list, holder.getSimpleName()));
            return;
        }
        if (lacksPrimaryKey(holder)) {
            error(list, "%1$s cannot go through %2$s, which has no primary key. Declare the key of %2$s with @PK."
                    .formatted(list, holder.getSimpleName()));
        }
        if (parentKey == null) {
            return;
        }
        var foreignKeys = foreignKeys(holder, target -> sourceOf(target).equals(elementSource)).stream()
                .filter(key -> !key.path().equals(parentKey))
                .toList();
        var certain = foreignKeys.stream().filter(ForeignKey::certain).toList();
        if (foreignKeys.isEmpty()) {
            error(list, "%1$s cannot be read: %2$s declares no foreign key to %3$s. The list holds rows of the type it goes through, or the rows they refer to."
                    .formatted(list, holder.getSimpleName(), elementSource.getSimpleName()));
        } else if (certain.size() > 1) {
            error(list, "%1$s is ambiguous: %2$s refers to %3$s by more than one foreign key: %4$s. Declare a list of %2$s instead, or of a projection of it, which holds the keys it shows."
                    .formatted(list, holder.getSimpleName(), elementSource.getSimpleName(), names(holder, certain)));
        }
    }

    private static String names(TypeElement holder, List<ForeignKey> foreignKeys) {
        return foreignKeys.stream().map(key -> "%s.%s".formatted(holder.getSimpleName(), key.path()))
                .collect(joining(", "));
    }

    /** Returns the foreign keys of a type whose target is accepted, and the ones whose target is not known. */
    private List<ForeignKey> foreignKeys(TypeElement type, Predicate<TypeElement> accepted) {
        var foreignKeys = new ArrayList<ForeignKey>();
        collectForeignKeys(type, accepted, "", true, new HashSet<>(), foreignKeys);
        return foreignKeys;
    }

    /**
     * Collects the foreign keys of a type whose target is accepted.
     *
     * @param type the type, or a record that is part of it.
     * @param accepted accepts the type that a foreign key refers to.
     * @param prefix the path of the record, empty for the type itself.
     * @param certain whether the record is part of the row for certain.
     * @param path the types from the first one to the record, since a cycle of records is reported by a check of its own.
     * @param foreignKeys the foreign keys found so far.
     */
    private void collectForeignKeys(TypeElement type, Predicate<TypeElement> accepted, String prefix, boolean certain,
                                    Set<TypeElement> path, List<ForeignKey> foreignKeys) {
        if (!path.add(type)) {
            return;
        }
        for (var component : components(type)) {
            var target = target(component);
            var name = prefix + component.name();
            if (component.has(FK)) {
                if (target == null || accepted.test(target)) {
                    foreignKeys.add(new ForeignKey(name, certain && target != null));
                }
            } else if (target != null && isRecord(target) && !component.isColumn()) {
                if (isReadable(target)) {
                    collectForeignKeys(target, accepted, name + ".", certain && component.has(INLINE), path, foreignKeys);
                } else {
                    foreignKeys.add(new ForeignKey(name, false));
                }
            }
        }
        path.remove(type);
    }

    /**
     * Reports the projection that a read of the given type reaches again through its lists.
     *
     * @param type the type to follow.
     * @param path the components followed so far, by the type that declares them.
     */
    private boolean findCycle(TypeElement type, Map<TypeElement, Component> path) {
        if (path.containsKey(type)) {
            var cycle = path.values().stream().dropWhile(component -> !component.type().equals(type)).toList();
            // A cycle of foreign keys alone is reported as one, and one that does not lead back to the checked
            // projection is reported at the projection it does lead back to.
            if (path.keySet().iterator().next().equals(type)
                    && cycle.stream().anyMatch(this::isList)) {
                error(cycle.getFirst(), "%s reads itself without end: %s -> %s. Leave one of them out, or declare a foreign key as Ref."
                        .formatted(type.getSimpleName(), cycle.stream().map(Component::toString).collect(joining(" -> ")),
                                type.getSimpleName()));
                return true;
            }
            return false;
        }
        if (!hasKnownMappings(type)) {
            return false;
        }
        for (var component : components(type)) {
            var element = elementType(component);
            var next = element == null && component.isPartOfRow() ? asTypeElement(component.fieldType()) : element;
            if (next == null) {
                continue;
            }
            path.put(type, component);
            boolean found = findCycle(next, path);
            path.remove(type);
            if (found) {
                return true;
            }
        }
        return false;
    }

    private boolean hasLists(TypeElement type) {
        return hasKnownMappings(type) && components(type).stream().anyMatch(this::isList);
    }

    private static boolean canNameSource(TypeElement type) {
        return implementsInterface(type, DATA) && !implementsInterface(type, ENTITY);
    }

    /**
     * Returns whether a type is an entity or a projection. A type that names its source is a projection, whether
     * it implements {@code Projection} or {@code Data} alone.
     */
    private static boolean isEntityOrProjection(TypeElement type) {
        return implementsInterface(type, ENTITY) || implementsInterface(type, PROJECTION) || namesSource(type);
    }

    /**
     * Returns the entity or projection a list of a projection holds, or {@code null} for a component that is not such a
     * list.
     */
    private @Nullable TypeElement elementType(Component component) {
        return source(component.type()) != null && hasName(asTypeElement(component.fieldType()), "java.util.List")
                ? rowType(component)
                : null;
    }

    /**
     * Returns the entity or projection that a component holds rows of, in a collection, a map or an array and whatever
     * the type that declares it, or {@code null} for any other component and for one that is mapped to a column.
     */
    private static @Nullable TypeElement rowType(Component component) {
        return heldRowType(component)
                .filter(held -> !mapping(component).isColumn())
                .orElse(null);
    }

    /** Returns the first entity or projection that the type of a component holds, whatever maps the component. */
    private static Optional<TypeElement> heldRowType(Component component) {
        return heldTypes(component.fieldType())
                .map(held -> asTypeElement(held instanceof WildcardType wildcard && wildcard.getExtendsBound() != null
                        ? wildcard.getExtendsBound()
                        : held))
                .filter(held -> held != null && isEntityOrProjection(held))
                .findFirst();
    }

    /** Returns the types a collection, a map or an array holds, and none for any other type. */
    private static Stream<? extends TypeMirror> heldTypes(TypeMirror type) {
        if (type instanceof ArrayType array) {
            return Stream.of(array.getComponentType());
        }
        var element = asTypeElement(type);
        return element != null && (implementsInterface(element, "java.lang.Iterable") || implementsInterface(element, "java.util.Map"))
                ? ((DeclaredType) type).getTypeArguments().stream()
                : Stream.empty();
    }

    private static Optional<Component> component(TypeElement type, String name) {
        return components(type).stream().filter(component -> component.name().equals(name)).findFirst();
    }

    private static Optional<Component> primaryKey(TypeElement type) {
        return components(type).stream().filter(component -> component.has(PK)).findFirst();
    }

    /**
     * Returns whether a type has rows that no foreign key can refer to. A sealed type has the primary key of its
     * subtypes, and that key is checked with the hierarchy.
     */
    private static boolean lacksPrimaryKey(TypeElement type) {
        return implementsInterface(type, DATA) && isReadable(type) && !isPartOfHierarchy(type) && primaryKey(type).isEmpty();
    }

    /**
     * Returns whether a type is a record or a data class whose components are known. The compiled class of another
     * language can lack the names of its constructor parameters, and a type that another processor generates is not there
     * yet.
     */
    private static boolean isReadable(TypeElement type) {
        var components = components(type);
        return isRecord(type) && !components.isEmpty()
                && components.stream().allMatch(component -> isResolved(component.fieldType()));
    }

    /**
     * Returns whether it is known which components of a record are columns, which a projection leaves to its source.
     */
    private boolean hasKnownMappings(TypeElement type) {
        var source = source(type);
        return isReadable(type) && (source != null ? isReadable(source) : !namesSource(type));
    }

    /**
     * Returns whether a type of this compilation, a type nested in it or one that their components lead to refers to a
     * type that does not exist, as one that another processor generates in this round.
     */
    boolean refersToMissingType(TypeElement type) {
        return refersToMissingType(type, new HashSet<>());
    }

    private boolean refersToMissingType(TypeElement type, Set<TypeElement> visited) {
        if (!isCompiled.test(type) || !visited.add(type)) {
            return false;
        }
        if (namesSource(type) && source(type) == null) {
            return true;
        }
        var components = isRecord(type) ? components(type) : List.<Component>of();
        if (!components.stream().allMatch(component -> isResolved(component.fieldType()))) {
            return true;
        }
        var nested = type.getEnclosedElements().stream()
                .filter(TypeElement.class::isInstance)
                .map(TypeElement.class::cast);
        var referred = components.stream()
                .map(component -> target(component))
                .filter(Objects::nonNull);
        return Stream.of(nested, referred, Stream.ofNullable(source(type)))
                .flatMap(candidates -> candidates)
                .anyMatch(candidate -> refersToMissingType(candidate, visited));
    }

    private static boolean isResolved(TypeMirror type) {
        return type.getKind() != TypeKind.ERROR && (!(type instanceof DeclaredType declared)
                || declared.getTypeArguments().stream().allMatch(ProjectionSources::isResolved));
    }

    /** Returns whether two types are the same class at run time, where a primitive is its boxed type. */
    private boolean isSameType(TypeMirror type, TypeMirror other) {
        return types.isSameType(types.erasure(boxed(type)), types.erasure(boxed(other)));
    }

    private TypeMirror boxed(TypeMirror type) {
        return type instanceof PrimitiveType primitive ? types.boxedClass(primitive).asType() : type;
    }

    private String simpleName(TypeMirror type) {
        var element = asTypeElement(type);
        return element != null ? element.getSimpleName().toString() : types.erasure(type).toString();
    }

    private static boolean namesSource(TypeElement type) {
        return type.getAnnotationMirrors().stream().anyMatch(annotation -> isAnnotation(annotation, PROJECTION_OF));
    }

    /** Returns the source a type names, or {@code null} when it names none and when the source does not exist. */
    static @Nullable TypeElement source(Element type) {
        return type.getAnnotationMirrors().stream()
                .filter(annotation -> isAnnotation(annotation, PROJECTION_OF))
                .map(annotation -> attribute(annotation, "value") instanceof TypeMirror source ? asTypeElement(source) : null)
                .filter(Objects::nonNull)
                .findFirst().orElse(null);
    }

    private static TypeElement sourceOf(TypeElement type) {
        var source = source(type);
        return source != null ? source : type;
    }

    /** Returns the type a component refers to, which is the type argument of a reference. */
    private static @Nullable TypeElement target(Component component) {
        return component.fieldType() instanceof DeclaredType declared && hasName(asTypeElement(declared), REF)
                && !declared.getTypeArguments().isEmpty()
                ? asTypeElement(declared.getTypeArguments().getFirst())
                : asTypeElement(component.fieldType());
    }

    /**
     * Returns the components of a record. A component of a projection is a key when the one of its source is, whether or
     * not the projection repeats the annotation.
     */
    private static List<Component> components(TypeElement type) {
        var components = declaredComponents(type);
        return source(type) == null ? components : components.stream()
                .map(component -> {
                    var source = sourceComponent(component);
                    return source == null ? component : component.withKeysOf(source);
                })
                .toList();
    }

    /**
     * Returns the component of the source that a component of a projection reads: the one at its path, and the one of the
     * same name otherwise. Returns {@code null} for a component without one, and for a list, whose path starts at its
     * elements.
     */
    private static @Nullable Component sourceComponent(Component component) {
        var source = source(component.type());
        String path = component.path();
        if (source == null || path != null && component.isPlainList() && heldRowType(component).isPresent()) {
            return null;
        }
        return path == null ? declaredComponent(source, component.name()) : findComponent(source, path);
    }

    /** Returns the component a path leads to, or {@code null} for a path that leads to none that is known. */
    private static @Nullable Component findComponent(TypeElement type, String path) {
        TypeElement current = type;
        Component found = null;
        for (String name : path.split("\\.", -1)) {
            found = current == null ? null : declaredComponent(current, name);
            if (found == null) {
                return null;
            }
            current = target(found);
        }
        // A component of another projection is the key that the one of its source is.
        var origin = found.path() == null ? sourceComponent(found) : null;
        return origin == null ? found : found.withKeysOf(origin);
    }

    private static @Nullable Component declaredComponent(TypeElement type, String name) {
        return declaredComponents(type).stream().filter(component -> component.name().equals(name)).findFirst()
                .orElse(null);
    }

    private static List<Component> declaredComponents(TypeElement type) {
        if (type.getKind() == ElementKind.RECORD) {
            return type.getRecordComponents().stream()
                    .map(component -> component(type, component))
                    .toList();
        }
        // A component of a data class of another language is a field that its constructor takes by the same name.
        var parameters = type.getEnclosedElements().stream()
                .filter(enclosed -> enclosed.getKind() == ElementKind.CONSTRUCTOR)
                .flatMap(constructor -> ((ExecutableElement) constructor).getParameters().stream())
                .toList();
        return type.getEnclosedElements().stream()
                .filter(enclosed -> enclosed.getKind() == ElementKind.FIELD && parameters.stream()
                        .anyMatch(parameter -> parameter.getSimpleName().equals(enclosed.getSimpleName())))
                .map(field -> {
                    var annotations = new ArrayList<AnnotationMirror>(field.getAnnotationMirrors());
                    parameters.stream()
                            .filter(parameter -> parameter.getSimpleName().equals(field.getSimpleName()))
                            .forEach(parameter -> annotations.addAll(parameter.getAnnotationMirrors()));
                    return new Component(type, field.getSimpleName().toString(), field.asType(), field, annotations);
                })
                .toList();
    }

    private static Component component(TypeElement type, RecordComponentElement component) {
        var annotations = Stream.concat(component.getAnnotationMirrors().stream(),
                component.asType().getAnnotationMirrors().stream()).<AnnotationMirror>map(annotation -> annotation).toList();
        return new Component(type, component.getSimpleName().toString(), component.asType(), component, annotations);
    }

    private static boolean isPartOfHierarchy(TypeElement type) {
        return type.getModifiers().contains(Modifier.SEALED) || type.getInterfaces().stream()
                .map(ProjectionSources::asTypeElement)
                .anyMatch(parent -> parent != null && parent.getModifiers().contains(Modifier.SEALED)
                        && implementsInterface(parent, ENTITY));
    }

    /** Returns whether a type is a record or a data class, which has a function for each of its components. */
    private static boolean isRecord(TypeElement type) {
        return type.getKind() == ElementKind.RECORD || type.getKind() == ElementKind.CLASS && isKotlin(type)
                && type.getEnclosedElements().stream().anyMatch(enclosed -> enclosed.getKind() == ElementKind.METHOD
                        && enclosed.getSimpleName().toString().startsWith("component1"));
    }

    private static boolean isKotlin(TypeElement type) {
        return type.getAnnotationMirrors().stream().anyMatch(annotation -> isAnnotation(annotation, "kotlin.Metadata"));
    }

    private static boolean implementsInterface(TypeElement type, String name) {
        return hasName(type, name) || Stream.concat(type.getInterfaces().stream(), Stream.of(type.getSuperclass()))
                .map(ProjectionSources::asTypeElement)
                .anyMatch(parent -> parent != null && implementsInterface(parent, name));
    }

    private static boolean hasName(@Nullable TypeElement type, String name) {
        return type != null && type.getQualifiedName().contentEquals(name);
    }

    private static boolean isAnnotation(AnnotationMirror annotation, String name) {
        return hasName((TypeElement) annotation.getAnnotationType().asElement(), name);
    }

    /** Returns whether a component declares another form for the UUID of its source than that one has. */
    private static boolean storesUuidDifferently(Component component, Component source) {
        return component.has(DB_UUID) && !source.isColumn() && hasName(asTypeElement(source.fieldType()), "java.util.UUID")
                && !component.uuidForm().equals(source.uuidForm());
    }

    /** Returns the value an annotation is given for an attribute, or {@code null} when it leaves out the attribute. */
    private static @Nullable Object attribute(AnnotationMirror annotation, String name) {
        return annotation.getElementValues().entrySet().stream()
                .filter(entry -> entry.getKey().getSimpleName().contentEquals(name))
                .<Object>map(entry -> entry.getValue().getValue())
                .findFirst().orElse(null);
    }

    /** Returns the columns a key or column annotation names, and none for any other annotation. */
    private static Stream<ColumnName> columnNames(AnnotationMirror annotation) {
        if (isAnnotation(annotation, DB_COLUMNS)) {
            return attribute(annotation, "value") instanceof List<?> columns
                    ? columns.stream()
                            .flatMap(column -> ((AnnotationValue) column).getValue() instanceof AnnotationMirror mirror
                                    ? columnNames(mirror)
                                    : Stream.empty())
                    : Stream.empty();
        }
        return Stream.of(PK, FK, DB_COLUMN).anyMatch(name -> isAnnotation(annotation, name))
                ? Stream.of("value", "name").map(name -> attribute(annotation, name))
                        .filter(name -> name instanceof String text && !text.isEmpty())
                        .map(name -> new ColumnName((String) name, Boolean.TRUE.equals(attribute(annotation, "escape"))))
                : Stream.empty();
    }

    private static @Nullable TypeElement asTypeElement(@Nullable TypeMirror type) {
        return type instanceof DeclaredType declared && type.getKind() != TypeKind.ERROR
                && declared.asElement() instanceof TypeElement element ? element : null;
    }

    private void error(Component component, String message) {
        error(component.element(), message);
    }

    private void error(Element element, String message) {
        messager.printMessage(ERROR, message, element);
    }
}
