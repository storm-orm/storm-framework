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
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.stream.Stream;
import javax.annotation.processing.Messager;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.WildcardType;
import org.jspecify.annotations.Nullable;

/**
 * Checks the projections that name their source entity with {@code @ProjectionOf}, and tells their lists apart from
 * their columns.
 *
 * <p>The checks are the ones the runtime model applies, reported at the component that is wrong. What depends on a
 * converter that is only known at run time is left to the runtime model.</p>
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
    private static final String JSON = "st.orm.Json";
    private static final String JOINED = "st.orm.Joined";
    private static final Set<String> TABLE_ANNOTATIONS = Set.of("st.orm.DbTable", "st.orm.ProjectionQuery");
    private static final Set<String> COLUMN_ANNOTATIONS = Set.of(PK, FK, "st.orm.UK", "st.orm.DbColumn",
            "st.orm.DbColumns", "st.orm.DbEnum", "st.orm.Version", "st.orm.Persist", "st.orm.Inline");

    /** A component of a record, with the annotations it is declared with. */
    private record Component(TypeElement type, String name, TypeMirror fieldType, Element element,
                             List<AnnotationMirror> annotations) {

        boolean has(String annotation) {
            return annotations.stream().anyMatch(mirror -> isAnnotation(mirror, annotation));
        }

        @Override
        public String toString() {
            return "%s.%s".formatted(type.getSimpleName(), name);
        }
    }

    private final Messager messager;
    private final BiPredicate<Element, String> converted;

    /**
     * @param messager reports the errors.
     * @param converted tells whether a converter maps the component of a record, by its name.
     */
    ProjectionSources(Messager messager, BiPredicate<Element, String> converted) {
        this.messager = messager;
        this.converted = converted;
    }

    /**
     * Returns whether a component holds rows of another table, and so is no column of its own.
     *
     * @param type the record.
     * @param name the name of the component.
     * @param fieldType the type of the component.
     */
    boolean isList(TypeElement type, String name, TypeMirror fieldType) {
        return elementType(type, name, fieldType) != null;
    }

    /**
     * Reports a type that names a source entity and is no projection. An entity maps a table by itself, and a type that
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
     * Reports what is wrong with a record that names its source entity, or that refers to a projection with lists.
     *
     * @param type the record.
     */
    void check(TypeElement type) {
        if (isEntityOrProjection(type)) {    // Any other type is filled by its caller, with rows as the caller sees fit.
            checkMisplacedRows(type, new HashSet<>());
        }
        for (var component : components(type)) {
            if (component.has(JOINED) && !isList(type, component.name(), component.fieldType())) {
                error(component, "%s is not a list of a projection with @ProjectionOf, so @Joined does not apply to it. Remove @Joined."
                        .formatted(component));
            }
            var target = asTypeElement(component.fieldType());
            if (target != null && !converted.test(type, component.name()) && hasLists(target)) {
                error(component, "%1$s refers to %2$s, which has a list. A projection with lists is read by itself or as the element of a list. Refer to it as Ref<%2$s>, or to a type without lists."
                        .formatted(component, target.getSimpleName()));
            }
        }
        var source = source(type);
        if (source == null || !canNameSource(type)) {
            return;
        }
        for (var annotation : type.getAnnotationMirrors()) {
            if (TABLE_ANNOTATIONS.stream().anyMatch(name -> isAnnotation(annotation, name))) {
                error(type, "%s takes its table from %s, so @ProjectionOf cannot be combined with @%s.".formatted(
                        type.getSimpleName(), source.getSimpleName(), annotation.getAnnotationType().asElement().getSimpleName()));
            }
        }
        if (isPartOfHierarchy(source)) {
            error(type, "%s cannot be a projection of %s, which is a sealed entity or one of its subtypes. @ProjectionOf names an entity that maps a table by itself."
                    .formatted(type.getSimpleName(), source.getSimpleName()));
            return;
        }
        var sourceComponents = new LinkedHashMap<String, Component>();
        components(source).forEach(component -> sourceComponents.put(component.name(), component));
        for (var component : components(type)) {
            var element = elementType(type, component.name(), component.fieldType());
            if (element != null) {
                checkList(component, element, source);
            } else {
                checkComponent(component, source, sourceComponents);
            }
        }
        var joined = components(type).stream().filter(component -> component.has(JOINED)).toList();
        if (joined.size() > 1) {
            error(joined.getLast(), "%s are joined to the same rows of %s, and would multiply each other's rows. Keep @Joined on one of them."
                    .formatted(joined.stream().map(Component::toString).collect(joining(" and ")), type.getSimpleName()));
        }
        findCycle(type, new LinkedHashMap<>());
    }

    /**
     * Reports the components among the columns of a type, its inline records included, that hold rows of an entity or
     * projection without being a list of a projection. Such a component is not a column and cannot be read.
     *
     * @param type the type to check.
     * @param checked the types checked so far, since a cycle of inline records is reported by a check of its own.
     */
    private void checkMisplacedRows(TypeElement type, Set<TypeElement> checked) {
        if (!checked.add(type)) {
            return;
        }
        for (var component : components(type)) {
            var rowType = rowType(type, component.name(), component.fieldType());
            var target = asTypeElement(component.fieldType());
            if (rowType != null) {
                if (!isList(type, component.name(), component.fieldType())) {
                    error(component, (source(type) != null
                            ? "%s holds rows of %s, which are read as a List. Declare it as List<%2$s>, or map it to a column with @Json or @Convert."
                            : "%s holds rows of %s, which only a projection with @ProjectionOf can have. Declare a List on such a projection, or map it to a column with @Json or @Convert.")
                            .formatted(component, rowType.getSimpleName()));
                }
            } else if (target != null && isRecord(target) && !component.has(FK) && !converted.test(type, component.name())) {
                checkMisplacedRows(target, checked);
            }
        }
    }

    private void checkComponent(Component component, TypeElement source, Map<String, Component> sourceComponents) {
        var sourceComponent = sourceComponents.get(component.name());
        if (component.has(PK) && (sourceComponent == null || !sourceComponent.has(PK))) {
            error(component, "%s is not the primary key of %s. Name the component '%s', as the entity does.".formatted(
                    component, source.getSimpleName(), sourceComponents.values().stream()
                            .filter(candidate -> candidate.has(PK)).map(Component::name).findFirst().orElse("id")));
        } else if (component.has(FK) && (sourceComponent == null || !sourceComponent.has(FK))) {
            error(component, "%s takes its column from the foreign key of the same name, and %s declares no foreign key '%s'."
                    .formatted(component, source.getSimpleName(), component.name()));
        } else if (sourceComponent != null && sourceComponent.has(FK)) {
            var target = target(component);
            var sourceTarget = target(sourceComponent);
            if (!component.has(FK)) {
                error(component, "%s is a foreign key, so %s must be marked as @FK.".formatted(sourceComponent, component));
            } else if (target != null && sourceTarget != null && !entityOf(target).equals(entityOf(sourceTarget))) {
                error(component, "%s refers to %s, but the foreign key %s refers to %s. Use %4$s, or a projection with @ProjectionOf(%4$s)."
                        .formatted(component, target.getSimpleName(), sourceComponent, entityOf(sourceTarget).getSimpleName()));
            }
        }
    }

    private void checkList(Component list, TypeElement element, TypeElement source) {
        if (implementsInterface(element, ENTITY)) {
            error(list, "%s is a list of the entity %s, and a list holds projections. Declare a projection with @ProjectionOf(%2$s) that has the components to read, and use it as the element of the list."
                    .formatted(list, element.getSimpleName()));
            return;
        }
        var elementSource = source(element);
        if (elementSource == null) {
            error(list, "%s is a list of %s, which names no source entity. The element of a list is a record or data class with @ProjectionOf, whose source entity declares the foreign key to %s."
                    .formatted(list, element.getSimpleName(), source.getSimpleName()));
            return;
        }
        for (var annotation : COLUMN_ANNOTATIONS) {
            if (list.has(annotation)) {
                error(list, "%s is a list of %s, which is read from the table of %s and has no column. Remove @%s, or map the list to a column with a converter."
                        .formatted(list, element.getSimpleName(), elementSource.getSimpleName(),
                                annotation.substring(annotation.lastIndexOf('.') + 1)));
            }
        }
        if (components(list.type()).stream().noneMatch(component -> component.has(PK))) {
            error(list, "%s declares the list %s, so it must map its primary key: the elements of the list are read by it."
                    .formatted(list.type().getSimpleName(), list));
        }
        var foreignKeys = foreignKeys(elementSource, source, "").toList();
        if (foreignKeys.isEmpty()) {
            error(list, "%s cannot be read: %s declares no foreign key to %s.".formatted(list,
                    elementSource.getSimpleName(), source.getSimpleName()));
        } else if (foreignKeys.size() > 1) {
            error(list, "%s is ambiguous: %s refers to %s by more than one foreign key: %s.".formatted(list,
                    elementSource.getSimpleName(), source.getSimpleName(), foreignKeys.stream()
                            .map(path -> "%s.%s".formatted(elementSource.getSimpleName(), path)).collect(joining(", "))));
        }
    }

    /** Returns the paths of the foreign keys of an entity that refer to another entity or to a projection of it. */
    private Stream<String> foreignKeys(TypeElement type, TypeElement entity, String prefix) {
        return components(type).stream().flatMap(component -> {
            var target = target(component);
            if (target == null) {
                return Stream.empty();
            }
            if (component.has(FK)) {
                return entityOf(target).equals(entity) ? Stream.of(prefix + component.name()) : Stream.empty();
            }
            return isRecord(target) && !converted.test(type, component.name())
                    ? foreignKeys(target, entity, prefix + component.name() + ".")
                    : Stream.empty();
        });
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
                    && cycle.stream().anyMatch(step -> isList(step.type(), step.name(), step.fieldType()))) {
                error(cycle.getFirst(), "%s reads itself without end: %s -> %s. Leave one of them out, or declare a foreign key as Ref."
                        .formatted(type.getSimpleName(), cycle.stream().map(Component::toString).collect(joining(" -> ")),
                                type.getSimpleName()));
                return true;
            }
            return false;
        }
        for (var component : components(type)) {
            var element = elementType(type, component.name(), component.fieldType());
            var next = element != null ? element : asTypeElement(component.fieldType());
            if (next == null || !isRecord(next) || element == null && converted.test(type, component.name())) {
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
        return source(type) != null && isRecord(type) && components(type).stream()
                .anyMatch(component -> isList(type, component.name(), component.fieldType()));
    }

    private static boolean canNameSource(TypeElement type) {
        return implementsInterface(type, DATA) && !implementsInterface(type, ENTITY);
    }

    /**
     * Returns whether a type is an entity or a projection. A type that names its source entity is a projection, whether
     * it implements {@code Projection} or {@code Data} alone.
     */
    private boolean isEntityOrProjection(TypeElement type) {
        return implementsInterface(type, ENTITY) || implementsInterface(type, PROJECTION) || source(type) != null;
    }

    /**
     * Returns the entity or projection a list of a projection holds, or {@code null} for a component that is not such a
     * list.
     */
    private @Nullable TypeElement elementType(TypeElement type, String name, TypeMirror fieldType) {
        return source(type) != null && hasName(asTypeElement(fieldType), "java.util.List")
                ? rowType(type, name, fieldType)
                : null;
    }

    /**
     * Returns the entity or projection that a component holds rows of, in a collection, a map or an array and whatever
     * the type that declares it, or {@code null} for any other component and for one that is mapped to a column.
     */
    private @Nullable TypeElement rowType(TypeElement type, String name, TypeMirror fieldType) {
        var source = source(type);
        return heldTypes(fieldType)
                .map(held -> asTypeElement(held instanceof WildcardType wildcard && wildcard.getExtendsBound() != null
                        ? wildcard.getExtendsBound()
                        : held))
                .filter(held -> held != null && isEntityOrProjection(held))
                .findFirst()
                .filter(held -> !isColumn(type, name) && (source == null || !isColumn(source, name)))
                .orElse(null);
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

    /** Returns whether a converter or a JSON module maps the component of the given name to a column. */
    private boolean isColumn(TypeElement type, String name) {
        return components(type).stream().anyMatch(component -> component.name().equals(name)
                && (component.has(JSON) || converted.test(type, name)));
    }

    private @Nullable TypeElement source(TypeElement type) {
        for (var annotation : type.getAnnotationMirrors()) {
            if (isAnnotation(annotation, PROJECTION_OF)) {
                return annotation.getElementValues().values().stream()
                        .map(value -> value.getValue() instanceof TypeMirror mirror ? asTypeElement(mirror) : null)
                        .findFirst().orElse(null);
            }
        }
        return null;
    }

    private TypeElement entityOf(TypeElement type) {
        var source = source(type);
        return source != null ? source : type;
    }

    /** Returns the type a component refers to, which is the type argument of a reference. */
    private @Nullable TypeElement target(Component component) {
        return component.fieldType() instanceof DeclaredType declared && hasName(asTypeElement(declared), REF)
                && !declared.getTypeArguments().isEmpty()
                ? asTypeElement(declared.getTypeArguments().getFirst())
                : asTypeElement(component.fieldType());
    }

    private static List<Component> components(TypeElement type) {
        if (type.getKind() == ElementKind.RECORD) {
            return type.getRecordComponents().stream()
                    .map(component -> component(type, component))
                    .toList();
        }
        // A data class of another language is a class whose fields its constructor takes by the same name.
        var parameters = type.getEnclosedElements().stream()
                .filter(enclosed -> enclosed.getKind() == ElementKind.CONSTRUCTOR)
                .flatMap(constructor -> ((ExecutableElement) constructor).getParameters().stream())
                .toList();
        return type.getEnclosedElements().stream()
                .filter(enclosed -> enclosed.getKind() == ElementKind.FIELD && !enclosed.getModifiers().contains(Modifier.STATIC))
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
        return new Component(type, component.getSimpleName().toString(), component.asType(), component,
                List.copyOf(component.getAnnotationMirrors()));
    }

    private static boolean isPartOfHierarchy(TypeElement entity) {
        return !isRecord(entity) || entity.getInterfaces().stream()
                .map(ProjectionSources::asTypeElement)
                .anyMatch(parent -> parent != null && parent.getModifiers().contains(Modifier.SEALED)
                        && implementsInterface(parent, ENTITY));
    }

    private static boolean isRecord(TypeElement type) {
        return type.getKind() == ElementKind.RECORD || type.getKind() == ElementKind.CLASS
                && type.getAnnotationMirrors().stream().anyMatch(annotation -> isAnnotation(annotation, "kotlin.Metadata"));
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

    private static @Nullable TypeElement asTypeElement(TypeMirror type) {
        return type instanceof DeclaredType declared && declared.asElement() instanceof TypeElement element ? element : null;
    }

    private void error(Component component, String message) {
        error(component.element(), message);
    }

    private void error(Element element, String message) {
        messager.printMessage(ERROR, message, element);
    }
}
