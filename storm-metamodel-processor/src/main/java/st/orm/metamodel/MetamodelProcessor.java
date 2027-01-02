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

import static java.util.Optional.empty;
import static java.util.Optional.ofNullable;
import static java.util.stream.Collectors.toSet;
import static javax.lang.model.element.ElementKind.CLASS;
import static javax.lang.model.element.ElementKind.CONSTRUCTOR;
import static javax.lang.model.element.ElementKind.FIELD;
import static javax.lang.model.element.ElementKind.METHOD;
import static javax.lang.model.element.ElementKind.RECORD;
import static javax.tools.Diagnostic.Kind.ERROR;
import static javax.tools.Diagnostic.Kind.WARNING;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.annotation.processing.SupportedSourceVersion;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.PrimitiveType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.FileObject;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;
import org.jspecify.annotations.Nullable;
import st.orm.metamodel.ProjectionSources.Origin;

/**
 * @since 1.2
 */
@SupportedSourceVersion(SourceVersion.RELEASE_21)
@SupportedAnnotationTypes("*")
public final class MetamodelProcessor extends AbstractProcessor {

    /**
     * The {@code @SuppressWarnings} key that silences the warning for a nullable unique key, on the field or an
     * enclosing declaration.
     */
    static final String NULLABLE_UNIQUE_KEY = "storm.nullable-unique-key";

    private static final String METAMODEL_TYPE = "st.orm.MetamodelType";
    private static final String GENERATE_METAMODEL = "st.orm.GenerateMetamodel";
    private static final String DATA = "st.orm.Data";
    private static final String ENTITY = "st.orm.Entity";
    private static final String PROJECTION = "st.orm.Projection";
    private static final String CONVERT = "st.orm.Convert";
    private static final String CONVERTER = "st.orm.Converter";
    private static final String DEFAULT_CONVERTER = "st.orm.DefaultConverter";
    private static final String CONVERTER_INDEX = "META-INF/storm/st.orm.Converter.idx";
    private static final String FOREIGN_KEY = "st.orm.FK";
    private static final String PRIMARY_KEY = "st.orm.PK";
    private static final String VERSION = "st.orm.Version";
    private static final String REF = "st.orm.Ref";
    private static final String METAMODEL = "st.orm.Metamodel";

    /** What the name of a metamodel class, and of a reference metamodel class, adds to the name of its type. */
    private static final String METAMODEL_SUFFIX = "$Metamodel";
    private static final String REFERENCE_SUFFIX = "$RefMetamodel";

    private static final String ABSTRACT_METAMODEL = "st.orm.AbstractMetamodel";
    private static final String ABSTRACT_KEY_METAMODEL = "st.orm.AbstractKeyMetamodel";
    private static final String GENERATED = "javax.annotation.processing.Generated";
    private static final String UNIQUE_KEY = "st.orm.UK";
    private static final String QUERY_COLUMN = "st.orm.QueryColumn";
    private static final String QUERY_COLUMNS = "st.orm.QueryColumns";

    /**
     * Tracks which record types we already generated a metamodel class for.
     */
    private final Set<String> generatedMetamodelClasses;

    /**
     * Tracks which record types we already generated a metamodel interface for.
     */
    private final Set<String> generatedMetamodelInterfaces;

    /** The declarations of the {@code _} interfaces not written yet, by the qualified name of their type. */
    private final Map<String, String> pendingMetamodelInterfaces = new LinkedHashMap<>();

    /** The top-level types whose {@code _} file holds a pending declaration, by qualified name. */
    private final Map<String, TypeElement> pendingTopLevelTypes = new LinkedHashMap<>();

    /** The names of the {@code _} files, by the qualified name of their top-level type. */
    private final Map<String, SourceNames> metamodelFileNames = new HashMap<>();

    /** The names of the fields the metamodel of a type has, by the qualified name of the type. */
    private final Map<String, Set<String>> fieldNames = new HashMap<>();

    /** The names of default imports a package declares a type for itself, by package. */
    private final Map<String, Set<String>> declaredNames = new HashMap<>();

    /**
     * Tracks which record types we already expanded (walked referenced record fields) for.
     * Prevents infinite recursion on cyclic graphs (StackOverflowError).
     */
    private final Set<String> expandedReferencedRecords;

    /**
     * Tracks which record types we already checked for non-Ref record cycles.
     */
    private final Set<String> checkedForRecordCycles;

    /**
     * Qualified names of the record types on the current cycle-check walk, in walk order, so a detected cycle is
     * reported by naming its members.
     */
    private final Set<String> recordCyclePath;

    /**
     * Tracks which record types we already generated a reference metamodel class ({@code <Type>$RefMetamodel}) for.
     */
    private final Set<String> generatedReferenceMetamodels;

    /**
     * Tracks which record types we already generated a navigation-only metamodel class
     * ({@code <Type>$NavigableMetamodel}) for. Prevents infinite recursion on cyclic reference graphs.
     */
    private final Set<String> generatedNavigableMetamodels;

    /**
     * Qualified names of the types currently being expanded into navigation-only metamodels. A navigation child whose
     * target type is already on this path forms a cycle (for example a self-referencing {@code Ref}); it is emitted as
     * a navigation leaf so eager construction of the generated metamodels terminates.
     */
    private final Set<String> navPath;

    /**
     * Fully qualified names of the generated instantiators, registered as services when processing is over.
     */
    private final Set<String> generatedInstantiators;

    /**
     * The valid query columns per record type, keyed by qualified name. Reading a type's query columns reports its
     * invalid declarations, so the cache makes each diagnostic print once.
     */
    private final Map<String, List<QueryColumnDeclaration>> queryColumns;

    /**
     * A column a record declares through {@code @QueryColumn}: it gets a metamodel field but has no record component.
     *
     * @param field the metamodel field name.
     * @param type the column's value type, as the annotation names it.
     * @param nullable whether the column allows null.
     */
    private record QueryColumnDeclaration(String field, TypeMirror type, boolean nullable) {}

    /**
     * The qualified names of the types a default converter maps: the converters annotated in this compilation and the
     * ones a dependency lists in its converter index. A component of such a type is a column, not an inline record.
     */
    private final Set<String> defaultConvertedTypes = new HashSet<>();
    private boolean converterIndexRead;

    private Elements elementUtils;
    private Types typeUtils;
    private boolean jspecifyAvailable;

    /** The rules of the projections that name their source. */
    private ProjectionSources projectionSources;

    /** The records checked against those rules, so an error prints once. */
    private final Set<String> checkedProjections = new HashSet<>();

    /** The top-level types of this compilation, by qualified name. */
    private final Set<String> compiledTypes = new HashSet<>();

    /** The top-level types that refer to a type another processor is yet to generate, by qualified name. */
    private final Set<String> deferredTypes = new LinkedHashSet<>();

    public MetamodelProcessor() {
        this.generatedMetamodelClasses = new HashSet<>();
        this.generatedMetamodelInterfaces = new HashSet<>();
        this.expandedReferencedRecords = new HashSet<>();
        this.checkedForRecordCycles = new HashSet<>();
        this.recordCyclePath = new LinkedHashSet<>();
        this.generatedReferenceMetamodels = new HashSet<>();
        this.generatedNavigableMetamodels = new HashSet<>();
        this.navPath = new HashSet<>();
        this.generatedInstantiators = new LinkedHashSet<>();
        this.queryColumns = new HashMap<>();
    }

    @Override
    public synchronized void init(ProcessingEnvironment processingEnv) {
        super.init(processingEnv);
        this.elementUtils = processingEnv.getElementUtils();
        this.typeUtils = processingEnv.getTypeUtils();
        this.jspecifyAvailable = elementUtils.getTypeElement("org.jspecify.annotations.Nullable") != null;
        this.projectionSources = new ProjectionSources(processingEnv.getMessager(), typeUtils, this::findKeyType,
                this::isCompiled);
    }

    /**
     * Renders a boxed type name as a nullable return type. When JSpecify is on the compilation class path the
     * last simple name carries a fully qualified type-use {@code @Nullable} (a type-use annotation may not
     * precede a package qualifier); otherwise the name is returned untouched, so generated code never
     * references a library the class path does not have.
     */
    private String nullableReturnType(String typeName) {
        if (!jspecifyAvailable) {
            return typeName;
        }
        String annotation = "@org.jspecify.annotations.Nullable ";
        int generic = typeName.indexOf('<');
        String raw = generic < 0 ? typeName : typeName.substring(0, generic);
        int bracket = raw.indexOf("[]");
        if (bracket >= 0) {
            return typeName.substring(0, bracket) + " " + annotation + typeName.substring(bracket);
        }
        int dot = raw.lastIndexOf('.');
        if (dot < 0) {
            return annotation + typeName;
        }
        return typeName.substring(0, dot + 1) + annotation + typeName.substring(dot + 1);
    }

    /**
     * Returns whether a type's generated class with the given suffix is on the class path already, from the module
     * that declares the type: that module's build generated it, and generating it again here would declare the same
     * class twice. A type this compilation generates the class for is not generated elsewhere.
     */
    private boolean isGeneratedElsewhere(TypeElement type, String suffix) {
        String qualifiedName = type.getQualifiedName().toString();
        if (generatedMetamodelClasses.contains(qualifiedName) || generatedReferenceMetamodels.contains(qualifiedName)) {
            return false;
        }
        String packageName = packageName(type);
        String name = generatedName(type, packageName) + suffix;
        return elementUtils.getTypeElement(SourceNames.qualify(packageName, name)) != null;
    }

    /** Returns whether a type is part of this compilation, rather than read from a class file. */
    private boolean isCompiled(TypeElement type) {
        return compiledTypes.contains(topLevelType(type).getQualifiedName().toString());
    }

    /** Returns whether the type, or a type it is nested in, is private. Generated code cannot access such a type. */
    private static boolean isInaccessible(Element element) {
        return privateType(element) != null;
    }

    /** Returns whether the type names a type that generated code cannot access, itself or as one of its arguments. */
    private static boolean isInaccessible(TypeMirror type) {
        return privateType(type) != null;
    }

    /** Returns the type if it is private, or else the first type it is nested in that is, or {@code null}. */
    @Nullable
    private static Element privateType(Element element) {
        for (Element enclosing = element; enclosing instanceof TypeElement;
                enclosing = enclosing.getEnclosingElement()) {
            if (enclosing.getModifiers().contains(Modifier.PRIVATE)) return enclosing;
        }
        return null;
    }

    @Nullable
    private static Element privateType(TypeMirror type) {
        return typesIn(type)
                .filter(DeclaredType.class::isInstance)
                .map(part -> privateType(((DeclaredType) part).asElement()))
                .filter(Objects::nonNull)
                .findFirst().orElse(null);
    }

    /**
     * Rejects a component whose type names a private type. The path, the builder and the instantiator would have to name
     * that type too, so the component is left out of the first, and its record has no other two.
     */
    private void checkAccessible(Element component, TypeMirror type) {
        Element privateType = privateType(type);
        if (privateType == null) return;
        processingEnv.getMessager().printMessage(ERROR,
                "%1$s.%2$s uses the private type %3$s, which the generated code cannot access. Make %3$s package-private."
                        .formatted(component.getEnclosingElement().getSimpleName(), component.getSimpleName(),
                                privateType.getSimpleName()),
                component);
    }

    private static boolean hasInaccessibleComponent(TypeElement recordElement) {
        return recordElement.getRecordComponents().stream().anyMatch(component -> isInaccessible(component.asType()));
    }

    /** Returns the names of a generated class that holds a field for each component of a type. */
    private SourceNames sourceNames(TypeElement type) {
        return sourceNames(type, fieldNames(type));
    }

    private SourceNames sourceNames(TypeElement type, Set<String> fieldNames) {
        String packageName = packageName(type);
        Set<String> declaredNames = this.declaredNames.computeIfAbsent(packageName, ignore -> SourceNames.DEFAULT_TYPES.stream()
                .filter(name -> elementUtils.getTypeElement(SourceNames.qualify(packageName, name)) != null)
                .collect(toSet()));
        return new SourceNames(elementUtils, packageName, fieldNames, declaredNames);
    }

    /** Returns the names of the file that declares the {@code _} interfaces of a top-level type and its nested types. */
    private SourceNames metamodelFileNames(TypeElement topLevel) {
        return metamodelFileNames.computeIfAbsent(topLevel.getQualifiedName().toString(), ignore -> {
            Set<String> fieldNames = withNestedTypes(topLevel).filter(type -> !isInaccessible(type))
                    .flatMap(type -> fieldNames(type).stream()).collect(toSet());
            return sourceNames(topLevel, fieldNames);
        });
    }

    private static Stream<TypeElement> withNestedTypes(TypeElement type) {
        return Stream.concat(Stream.of(type),
                ElementFilter.typesIn(type.getEnclosedElements()).stream().flatMap(MetamodelProcessor::withNestedTypes));
    }

    /** Returns the names of the fields a type's metamodel has: its components, or its getters, and its query columns. */
    private Set<String> fieldNames(TypeElement type) {
        return fieldNames.computeIfAbsent(type.getQualifiedName().toString(), ignore -> {
            ElementKind kind = type.getKind().isInterface() ? METHOD : FIELD;
            Stream<String> components = type.getEnclosedElements().stream()
                    .filter(element -> element.getKind() == kind)
                    .map(element -> element.getSimpleName().toString());
            return Stream.concat(components, queryColumns(type).stream().map(QueryColumnDeclaration::field)).collect(toSet());
        });
    }

    private String packageName(Element element) {
        return elementUtils.getPackageOf(element).getQualifiedName().toString();
    }

    /**
     * Returns the base of the names generated for a type, qualified when the type is declared in another package: its
     * binary name ({@code Outer$Inner}). A {@code Ref<X>} yields the base of {@code X}.
     */
    private String generatedTypeName(TypeMirror type, SourceNames names) {
        TypeElement element = asTypeElement(targetType(type));
        if (element == null) return getTypeName(type, names);
        String packageName = packageName(element);
        String name = generatedName(element, packageName);
        return packageName.equals(names.packageName()) ? name : SourceNames.qualify(packageName, name);
    }

    /**
     * Returns the base of the names generated for a type in its own package: {@code Owner} or {@code Outer$Inner}.
     *
     * <p>This is the binary name of the type, which no other type of the package has. A generated class adds a {@code $}
     * and its role, so only a member type of the type itself can have the same name.</p>
     */
    private static String generatedName(TypeElement element, String packageName) {
        return recordReference(element, packageName).replace('.', '$');
    }

    /**
     * Returns whether the field embeds a record: an inline record or a foreign key, so not a {@code Ref} and not a
     * converted field. A converted record is stored as its own column, as the runtime metamodel resolves it.
     */
    private boolean isEmbeddedRecord(Element recordElement, String fieldName, TypeMirror fieldType) {
        return isRecordWithPaths(fieldType) && !isConvertedField(recordElement, fieldName);
    }

    private boolean isEmbeddedRecordGetter(TypeElement sealedInterface, String fieldName, TypeMirror fieldType) {
        return isRecordWithPaths(fieldType) && !isConvertedOnSubclass(sealedInterface, fieldName);
    }

    /**
     * Returns whether the type is a record that paths can lead into. A record has one metamodel for all its uses, and
     * there a component whose type depends on a type parameter has no type. A component of such a record is a value.
     */
    private static boolean isRecordWithPaths(TypeMirror type) {
        return isRecord(type) && asTypeElement(type).getEnclosedElements().stream()
                .filter(element -> element.getKind() == FIELD)
                .noneMatch(component -> dependsOnTypeParameter(component.asType()));
    }

    /**
     * Returns whether a component that paths cannot lead into is an inline record all the same: its path stands for the
     * columns of the record.
     */
    private boolean isInlineValue(Element recordElement, String fieldName, TypeMirror fieldType) {
        return isRecord(fieldType) && !isRecordWithPaths(fieldType)
                && !isConvertedField(recordElement, fieldName) && !isDataType(recordElement, fieldName);
    }

    private boolean isInlineValueOnSubclass(TypeElement sealedInterface, String fieldName) {
        TypeElement firstRecord = getFirstPermittedRecord(sealedInterface);
        return firstRecord != null && isInlineValue(firstRecord, fieldName, getTypeElement(firstRecord, fieldName));
    }

    private static boolean dependsOnTypeParameter(TypeMirror type) {
        return typesIn(type).anyMatch(part -> part.getKind() == TypeKind.TYPEVAR);
    }

    /** Returns the type with the types it is made of: its type arguments, their bounds, and the elements of an array. */
    private static Stream<TypeMirror> typesIn(TypeMirror type) {
        Stream<? extends TypeMirror> parts = switch (type.getKind()) {
            case ARRAY -> Stream.of(((ArrayType) type).getComponentType());
            case DECLARED -> ((DeclaredType) type).getTypeArguments().stream();
            case WILDCARD -> Stream.of(((WildcardType) type).getExtendsBound(), ((WildcardType) type).getSuperBound())
                    .filter(Objects::nonNull);
            default -> Stream.empty();
        };
        return Stream.concat(Stream.of(type), parts.flatMap(MetamodelProcessor::typesIn));
    }

    /**
     * Returns whether the field maps through a converter: {@code @Convert} on its record component or its canonical
     * constructor parameter, with conversion not disabled, or a type a default converter maps.
     */
    private boolean isConvertedField(Element recordElement, String fieldName) {
        Origin mapping = mapping(recordElement, fieldName);
        AnnotationMirror convert = findComponentAnnotation(mapping.type(), mapping.name(), CONVERT);
        return convert != null
                ? isConversionEnabled(convert)
                : isDefaultConverted(getDeclaredTypeElement(recordElement, fieldName));
    }

    /** Returns the annotation of a component, on the component itself or on the parameter of the constructor. */
    @Nullable
    private AnnotationMirror findComponentAnnotation(Element recordElement, String fieldName, String annotationFqn) {
        Stream<? extends Element> components = recordElement.getKind() == RECORD && recordElement instanceof TypeElement type
                ? type.getRecordComponents().stream().filter(component -> component.getSimpleName().contentEquals(fieldName))
                : Stream.empty();
        return Stream.concat(components, findParameters(recordElement, fieldName).stream())
                .map(element -> findAnnotation(element, annotationFqn))
                .filter(Objects::nonNull)
                .findFirst().orElse(null);
    }

    /**
     * Returns the component that says how the value of a component is read, which is one of the source for a projection
     * that leaves it to the entity.
     */
    private static Origin mapping(Element recordElement, String fieldName) {
        return ProjectionSources.mapping((TypeElement) recordElement, fieldName);
    }

    /**
     * Returns the constructor parameters of the given name.
     *
     * <p>The canonical constructor defines the component types. A convenience constructor may reuse a component name for a
     * parameter of another type, such as a record holding a {@code Ref<City>} taking the {@code City} it refers to, so
     * the other constructors count only for a type without a canonical one.</p>
     */
    private List<VariableElement> findParameters(Element recordElement, String fieldName) {
        var canonicalConstructor = findCanonicalConstructor(recordElement);
        var constructors = canonicalConstructor != null
                ? List.<Element>of(canonicalConstructor)
                : recordElement.getEnclosedElements()
                        .stream()
                        .filter(enclosed -> enclosed.getKind() == CONSTRUCTOR)
                        .toList();
        return constructors.stream()
                .flatMap(constructor -> ((ExecutableElement) constructor).getParameters().stream())
                .<VariableElement>map(parameter -> parameter)
                .filter(parameter -> parameter.getSimpleName().contentEquals(fieldName))
                .toList();
    }

    private boolean isConvertedOnSubclass(TypeElement sealedInterface, String fieldName) {
        TypeElement firstRecord = getFirstPermittedRecord(sealedInterface);
        return firstRecord != null && isConvertedField(firstRecord, fieldName);
    }

    private boolean isConversionEnabled(AnnotationMirror convert) {
        return !Boolean.TRUE.equals(annotationAttribute(convert, "disableConversion"));
    }

    @Nullable
    private static AnnotationMirror findAnnotation(Element element, String annotationFqn) {
        for (AnnotationMirror annotationMirror : element.getAnnotationMirrors()) {
            if (annotationFqn.equals(annotationMirror.getAnnotationType().toString())) {
                return annotationMirror;
            }
        }
        return null;
    }

    private static boolean isRecord(TypeMirror typeMirror) {
        if (typeMirror instanceof DeclaredType declaredType) {
            Element element = declaredType.asElement();
            return isRecord(element);
        }
        return false;
    }

    private static boolean isRecord(Element element) {
        if (element.getKind() == RECORD) {
            return true;
        }
        if (element.getKind() == CLASS) {
            boolean isKotlinClass = element.getAnnotationMirrors().stream()
                    .anyMatch(annotation -> annotation.getAnnotationType().toString().equals("kotlin.Metadata"));
            boolean isJvmRecord = element.getAnnotationMirrors().stream()
                    .anyMatch(annotation -> annotation.getAnnotationType().toString().equals("kotlin.jvm.JvmRecord"));
            return isKotlinClass && isJvmRecord;
        }
        return false;
    }

    /**
     * Returns the type of a component that maps columns, or empty for any other element. A list of a projection holds
     * rows of another table, so the metamodel has no path for it. Nor has it one for a component that is rejected (see
     * {@link #checkAccessible(Element, TypeMirror)}).
     */
    private Optional<TypeMirror> getRecordComponentType(Element element) {
        // Using FIELD here instead of RECORD_COMPONENT to support both Java and Kotlin classes.
        if (element.getKind() != FIELD
                || isInaccessible(element.asType())
                || projectionSources.isList((TypeElement) element.getEnclosingElement(), element.getSimpleName().toString())) {
            return empty();
        }
        return ofNullable(element.asType());
    }

    private static boolean isRefType(TypeMirror typeMirror) {
        // Erase type-use annotations first: they render inside the qualified name (st.orm.@Nullable Ref<...>).
        String s = typeMirror.toString().replaceAll("@\\S+\\s+", "");
        return s.startsWith("st.orm.Ref<") && s.endsWith(">");
    }

    /**
     * Returns the {@code E} type of a component: its boxed type, or the type a {@code Ref} refers to. The type arguments
     * are wildcards, as a class has none.
     */
    private String getTypeName(TypeMirror type, SourceNames names) {
        return names.wildcardType(boxed(targetType(type)));
    }

    /** Returns the {@code V} type of a component: its boxed type, which is what a record holds. */
    private String getValueTypeName(TypeMirror type, SourceNames names) {
        return names.type(boxed(type));
    }

    /** Returns the class literal of the {@code E} type of a component. */
    private String classLiteral(TypeMirror type, SourceNames names) {
        String typeName = getTypeName(type, names);
        String erasedName = getTypeName(typeUtils.erasure(targetType(type)), names);
        return typeName.equals(erasedName)
                ? typeName + ".class"
                : "(Class<" + typeName + ">) (Class<?>) " + erasedName + ".class";
    }

    private TypeMirror boxed(TypeMirror type) {
        return type instanceof PrimitiveType primitive ? typeUtils.boxedClass(primitive).asType() : type;
    }

    @Nullable
    private static TypeElement asTypeElement(@Nullable TypeMirror typeMirror) {
        if (typeMirror instanceof DeclaredType declaredType) {
            Element element = declaredType.asElement();
            return (element instanceof TypeElement) ? (TypeElement) element : null;
        }
        return null;
    }

    private static boolean implementsInterface(@Nullable TypeMirror typeMirror,
                                               String interfaceName,
                                               Types types) {
        if (typeMirror == null) return false;

        Element element = types.asElement(typeMirror);
        if (element instanceof TypeElement typeElement) {
            if (typeElement.getQualifiedName().toString().equals(interfaceName)) {
                return true;
            }
            for (TypeMirror inf : typeElement.getInterfaces()) {
                if (implementsInterface(inf, interfaceName, types)) {
                    return true;
                }
            }
            return implementsInterface(typeElement.getSuperclass(), interfaceName, types);
        }
        return false;
    }

    private boolean implementsData(Element recordElement) {
        return implementsInterface(recordElement.asType(), DATA, typeUtils);
    }

    private static boolean hasGenerateMetamodel(Element element) {
        return element.getAnnotationMirrors().stream()
                .anyMatch(annotationMirror -> GENERATE_METAMODEL.equals(annotationMirror.getAnnotationType().toString()));
    }

    /**
     * Returns the valid query columns the record declares, in declaration order. Query columns apply to records that
     * implement {@code Data} or carry {@code @GenerateMetamodel}; on any other record the annotation is ignored. The
     * first read of a type reports its invalid declarations (an empty field, a field that is not a Java identifier, a
     * field that repeats a record component or another query column) and leaves them out.
     */
    private List<QueryColumnDeclaration> queryColumns(Element recordElement) {
        if (!(recordElement instanceof TypeElement typeElement) || !isRecord(recordElement)) {
            return List.of();
        }
        String qualifiedName = typeElement.getQualifiedName().toString();
        List<QueryColumnDeclaration> cached = queryColumns.get(qualifiedName);
        if (cached == null) {
            cached = readQueryColumns(typeElement);
            queryColumns.put(qualifiedName, cached);
        }
        return cached;
    }

    private List<QueryColumnDeclaration> readQueryColumns(TypeElement recordElement) {
        if (!implementsData(recordElement) && !hasGenerateMetamodel(recordElement)) {
            return List.of();
        }
        List<AnnotationMirror> declarations = queryColumnMirrors(recordElement);
        if (declarations.isEmpty()) {
            return List.of();
        }
        String recordName = recordElement.getSimpleName().toString();
        Set<String> componentNames = new HashSet<>();
        for (Element enclosed : recordElement.getEnclosedElements()) {
            if (getRecordComponentType(enclosed).isEmpty()) continue;
            String fieldName = enclosed.getSimpleName().toString();
            if (getTypeElement(recordElement, fieldName) != null) {
                componentNames.add(fieldName);
            }
        }
        Set<String> declaredFields = new HashSet<>();
        List<QueryColumnDeclaration> result = new ArrayList<>();
        for (AnnotationMirror declaration : declarations) {
            Object field = annotationAttribute(declaration, "field");
            Object type = annotationAttribute(declaration, "type");
            Object nullable = annotationAttribute(declaration, "nullable");
            String fieldName = field instanceof String name ? name : "";
            if (fieldName.isEmpty()) {
                processingEnv.getMessager().printMessage(ERROR,
                        "Query column on " + recordName + " declares an empty field. "
                        + "Name the metamodel field the query column gets.",
                        recordElement, declaration);
                continue;
            }
            if (!SourceVersion.isIdentifier(fieldName) || SourceVersion.isKeyword(fieldName)) {
                processingEnv.getMessager().printMessage(ERROR,
                        "Query column field '" + fieldName + "' on " + recordName + " is not a valid Java identifier.",
                        recordElement, declaration);
                continue;
            }
            if (componentNames.contains(fieldName)) {
                processingEnv.getMessager().printMessage(ERROR,
                        "Query column field '" + fieldName + "' on " + recordName + " has the name of a record "
                        + "component. A query column declares a column the record does not carry; the component "
                        + "already has a metamodel field.",
                        recordElement, declaration);
                continue;
            }
            if (!declaredFields.add(fieldName)) {
                processingEnv.getMessager().printMessage(ERROR,
                        "Query column field '" + fieldName + "' is declared more than once on " + recordName + ".",
                        recordElement, declaration);
                continue;
            }
            if (!(type instanceof TypeMirror typeMirror) || typeMirror.getKind() == TypeKind.ERROR) {
                // The compiler reports an unresolvable class literal itself.
                continue;
            }
            if (typeMirror.getKind() == TypeKind.VOID) {
                processingEnv.getMessager().printMessage(ERROR,
                        "Query column field '" + fieldName + "' on " + recordName + " declares type void.",
                        recordElement, declaration);
                continue;
            }
            result.add(new QueryColumnDeclaration(fieldName, typeMirror, Boolean.TRUE.equals(nullable)));
        }
        return List.copyOf(result);
    }

    /**
     * Returns the {@code @QueryColumn} mirrors on the element in declaration order: a direct annotation, or the
     * {@code @QueryColumns} container javac synthesizes for a repeated one (or that the source names explicitly).
     */
    static List<AnnotationMirror> queryColumnMirrors(Element element) {
        List<AnnotationMirror> mirrors = new ArrayList<>();
        for (AnnotationMirror annotationMirror : element.getAnnotationMirrors()) {
            String annotationName = annotationMirror.getAnnotationType().toString();
            if (QUERY_COLUMN.equals(annotationName)) {
                mirrors.add(annotationMirror);
            } else if (QUERY_COLUMNS.equals(annotationName)) {
                for (var entry : annotationMirror.getElementValues().entrySet()) {
                    if (!"value".equals(entry.getKey().getSimpleName().toString())) continue;
                    if (entry.getValue().getValue() instanceof List<?> values) {
                        for (Object value : values) {
                            if (value instanceof AnnotationValue annotationValue
                                    && annotationValue.getValue() instanceof AnnotationMirror nested) {
                                mirrors.add(nested);
                            }
                        }
                    }
                }
            }
        }
        return mirrors;
    }

    @Nullable
    private Object annotationAttribute(AnnotationMirror annotationMirror, String name) {
        for (var entry : elementUtils.getElementValuesWithDefaults(annotationMirror).entrySet()) {
            if (name.equals(entry.getKey().getSimpleName().toString())) {
                return entry.getValue().getValue();
            }
        }
        return null;
    }

    /**
     * Renders the {@code E} type of a query column's metamodel: the boxed type, as a record component's type renders.
     */
    private String queryColumnTypeName(QueryColumnDeclaration queryColumn, SourceNames names) {
        return getTypeName(queryColumn.type(), names);
    }

    /**
     * Renders the {@code V} type of a query column's metamodel: the {@code E} type, marked nullable when the column
     * allows null.
     */
    /**
     * The value type of a query column field, which is its type: a component's value type carries no nullability
     * annotation either.
     */
    private String queryColumnValueTypeName(QueryColumnDeclaration queryColumn, SourceNames names) {
        return queryColumnTypeName(queryColumn, names);
    }

    private static String queryColumnDoc(String typeName, String fieldName) {
        return "the {@code " + fieldName + "} query column of {@link " + typeName + "}";
    }

    private void appendQueryColumnInterfaceFields(StringBuilder builder, Element recordElement, SourceNames names,
                                                  String typeName, String modelRef) {
        for (QueryColumnDeclaration queryColumn : queryColumns(recordElement)) {
            String fieldName = queryColumn.field();
            builder.append("    /** Represents ").append(queryColumnDoc(typeName, fieldName)).append(". */\n");
            builder.append("    ").append(leafClassName(false)).append("<").append(typeName).append(", ")
                    .append(queryColumnTypeName(queryColumn, names)).append(", ")
                    .append(queryColumnValueTypeName(queryColumn, names)).append("> ")
                    .append(fieldName).append(" = ").append(modelRef).append(".").append(fieldName).append(";\n");
        }
    }

    private void appendQueryColumnClassFields(StringBuilder builder, Element recordElement, SourceNames names,
                                              String typeName) {
        for (QueryColumnDeclaration queryColumn : queryColumns(recordElement)) {
            String fieldName = queryColumn.field();
            builder.append("    /** Represents ").append(queryColumnDoc(typeName, fieldName)).append(". */\n");
            builder.append("    public final ").append(leafClassName(false)).append("<T, ").append(queryColumnTypeName(queryColumn, names))
                    .append(", ").append(queryColumnValueTypeName(queryColumn, names)).append("> ")
                    .append(fieldName).append(";\n");
        }
    }

    /**
     * Appends the initializers of the query column fields. A record holds no value for a query column, so the value
     * methods throw.
     */
    private void appendQueryColumnInitializers(StringBuilder builder, Element recordElement, SourceNames names) {
        for (QueryColumnDeclaration queryColumn : queryColumns(recordElement)) {
            String fieldName = queryColumn.field();
            String typeName = queryColumnTypeName(queryColumn, names);
            String valueTypeName = queryColumnValueTypeName(queryColumn, names);
            String failure = "throw new UnsupportedOperationException(\""
                    + recordReference((TypeElement) recordElement, names.packageName()) + "." + fieldName
                    + " is a query column; a record holds no value for it.\");";
            builder.append("        this.").append(fieldName).append(" = new ").append(leafClassName(false)).append("<T, ")
                    .append(typeName).append(", ").append(valueTypeName).append(">(")
                    .append(classLiteral(queryColumn.type(), names)).append(", subPath, fieldBase + \"").append(fieldName)
                    .append("\", false, this) {\n")
                    .append("            @Override public ").append(nullableReturnType(typeName))
                    .append(" getValue(T record) { ").append(failure).append(" }\n")
                    .append("            @Override public boolean isIdentical(T a, T b) { ").append(failure).append(" }\n")
                    .append("            @Override public boolean isSame(T a, T b) { ").append(failure).append(" }\n")
                    .append("        };\n");
        }
    }

    private void appendQueryColumnNavFields(StringBuilder builder, Element recordElement, SourceNames names,
                                            String typeName) {
        for (QueryColumnDeclaration queryColumn : queryColumns(recordElement)) {
            String fieldName = queryColumn.field();
            builder.append("    /** Represents navigation to ").append(queryColumnDoc(typeName, fieldName))
                    .append(". */\n");
            builder.append("    public final st.orm.AbstractNavigableMetamodel<T, ")
                    .append(queryColumnTypeName(queryColumn, names)).append("> ").append(fieldName).append(";\n");
        }
    }

    private void appendQueryColumnNavInitializers(StringBuilder builder, Element recordElement, SourceNames names) {
        for (QueryColumnDeclaration queryColumn : queryColumns(recordElement)) {
            String fieldName = queryColumn.field();
            String typeName = queryColumnTypeName(queryColumn, names);
            builder.append("        this.").append(fieldName).append(" = new st.orm.AbstractNavigableMetamodel<T, ")
                    .append(typeName).append(">(").append(classLiteral(queryColumn.type(), names)).append(", subPath, fieldBase + \"")
                    .append(fieldName).append("\", false, this) {};\n");
        }
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations,
                           RoundEnvironment roundEnv) {
        collectDefaultConverters(roundEnv);
        for (Element element : roundEnv.getRootElements()) {
            if (element instanceof TypeElement type) {
                compiledTypes.add(type.getQualifiedName().toString());
            }
        }
        // An element belongs to one round, so a deferred type is looked up again.
        List<Element> elements = new ArrayList<>(deferredTypes.stream().map(elementUtils::getTypeElement)
                .filter(Objects::nonNull).toList());
        deferredTypes.clear();
        elements.addAll(roundEnv.getRootElements());
        for (Element element : elements) {
            // The last round takes a type as it is, and the compiler reports what is missing.
            if (!roundEnv.processingOver() && element instanceof TypeElement type
                    && projectionSources.refersToMissingType(type)) {
                deferredTypes.add(type.getQualifiedName().toString());
                continue;
            }
            try {
                processType(element);
            } catch (Exception e) {
                processingEnv.getMessager().printMessage(ERROR,
                        "Failed to process metamodel for " + element + ": " + e + "\n" + stackTraceOf(e),
                        element);
                throw (e instanceof RuntimeException runtimeException)
                        ? runtimeException
                        : new IllegalStateException(e);
            }
        }
        writePendingMetamodelInterfaces();
        if (roundEnv.processingOver()) {
            writeInstantiatorServices();
        }
        return false;
    }

    /**
     * Generates the metamodel of a type and of the types nested in it, at any depth: a record that implements
     * {@code Data} or carries {@code @GenerateMetamodel}, and a sealed {@code Data} interface. A private type, or one
     * nested in a private type, is skipped: generated code in its package cannot reach it. So is a generic record,
     * whose components a metamodel cannot type. A {@code @ProjectionOf} is checked on every type that is not skipped as
     * private, since it can be on one that gets no metamodel.
     */
    private void processType(Element element) {
        if (isInaccessible(element)) return;
        if (element instanceof TypeElement type) {
            projectionSources.checkUse(type);
        }
        if (isRecord(element) && ((TypeElement) element).getTypeParameters().isEmpty()) {
            if (hasGenerateMetamodel(element) || implementsData(element)) {
                generateMetamodelArtifacts(element);
            }
        } else if (element.getKind() == ElementKind.INTERFACE
                && element instanceof TypeElement typeElement
                && typeElement.getModifiers().contains(Modifier.SEALED)
                && implementsData(element)) {
            List<ExecutableElement> declaredGetters = getDeclaredAbstractGetters(typeElement);
            declaredGetters.forEach(getter -> checkAccessible(getter, getter.getReturnType()));
            List<ExecutableElement> getters = declaredGetters.stream()
                    .filter(getter -> !isInaccessible(getter.getReturnType())).toList();
            if (!getters.isEmpty()) {
                generateSealedMetamodelArtifacts(typeElement, getters);
            }
        }
        for (Element enclosed : element.getEnclosedElements()) {
            if (enclosed instanceof TypeElement) {
                processType(enclosed);
            }
        }
    }

    /**
     * Records the entity types of the default converters this round declares, and once per compilation of the ones
     * the converter index on the class path lists, so a component of such a type renders as a column.
     */
    private void collectDefaultConverters(RoundEnvironment roundEnv) {
        if (!converterIndexRead) {
            converterIndexRead = true;
            readConverterIndex();
        }
        TypeElement defaultConverter = elementUtils.getTypeElement(DEFAULT_CONVERTER);
        if (defaultConverter == null) {
            return;
        }
        for (Element converter : roundEnv.getElementsAnnotatedWith(defaultConverter)) {
            registerDefaultConverter(converter);
        }
    }

    private void readConverterIndex() {
        try {
            FileObject index = processingEnv.getFiler().getResource(StandardLocation.CLASS_PATH, "", CONVERTER_INDEX);
            try (BufferedReader reader = new BufferedReader(index.openReader(true))) {
                for (String line; (line = reader.readLine()) != null; ) {
                    String name = line.strip();
                    if (name.isEmpty() || name.startsWith("#")) {
                        continue;
                    }
                    TypeElement converter = elementUtils.getTypeElement(name);
                    if (converter != null && findAnnotation(converter, DEFAULT_CONVERTER) != null) {
                        registerDefaultConverter(converter);
                    }
                }
            }
        } catch (IOException | IllegalArgumentException | IllegalStateException e) {
            // The class path carries no converter index.
        }
    }

    private void registerDefaultConverter(Element converter) {
        TypeMirror entityType = converterEntityType(converter.asType());
        if (entityType instanceof DeclaredType declaredType
                && declaredType.asElement() instanceof TypeElement typeElement) {
            defaultConvertedTypes.add(typeElement.getQualifiedName().toString());
        }
    }

    /** Returns the {@code E} of the {@code Converter<D, E>} supertype of a converter type, or {@code null}. */
    @Nullable
    private TypeMirror converterEntityType(TypeMirror type) {
        for (TypeMirror supertype : typeUtils.directSupertypes(type)) {
            if (!(supertype instanceof DeclaredType declaredType)
                    || !(declaredType.asElement() instanceof TypeElement typeElement)) {
                continue;
            }
            if (typeElement.getQualifiedName().contentEquals(CONVERTER) && declaredType.getTypeArguments().size() == 2) {
                return declaredType.getTypeArguments().get(1);
            }
            TypeMirror entityType = converterEntityType(supertype);
            if (entityType != null) {
                return entityType;
            }
        }
        return null;
    }

    private boolean isDefaultConverted(@Nullable TypeMirror type) {
        return type instanceof DeclaredType declaredType
                && declaredType.asElement() instanceof TypeElement typeElement
                && defaultConvertedTypes.contains(typeElement.getQualifiedName().toString());
    }

    private static String stackTraceOf(Throwable throwable) {
        StringWriter stringWriter = new StringWriter();
        throwable.printStackTrace(new PrintWriter(stringWriter));
        return stringWriter.toString();
    }

    /**
     * Registers the generated instantiators in {@code META-INF/services/st.orm.mapping.Instantiator}, allowing the
     * runtime to discover them through the {@code ServiceLoader} and construct records without reflection.
     */
    private void writeInstantiatorServices() {
        if (generatedInstantiators.isEmpty()) {
            return;
        }
        try {
            FileObject fileObject = processingEnv.getFiler()
                    .createResource(StandardLocation.CLASS_OUTPUT, "", "META-INF/services/st.orm.mapping.Instantiator");
            try (Writer writer = fileObject.openWriter()) {
                for (String instantiator : generatedInstantiators) {
                    writer.write(instantiator);
                    writer.write("\n");
                }
            }
        } catch (Exception e) {
            processingEnv.getMessager().printMessage(ERROR,
                    "Failed to write instantiator services file: " + e + "\n" + stackTraceOf(e));
        }
    }

    /**
     * Walk record-typed fields on this record and ensure metamodels exist for referenced record types.
     *
     * This fixes the “only recursing from the _ interface” problem, where deeper nested records (like
     * CampaignDetails -> AcquisitionDetails) would not be generated if the intermediate record does not
     * implement Data (so no "_" interface is generated for it).
     */
    private void generateReferencedRecordMetamodels(Element recordElement) {
        String packageName = packageName(recordElement);

        for (Element enclosed : recordElement.getEnclosedElements()) {
            TypeMirror recordComponentType = getRecordComponentType(enclosed).orElse(null);
            if (recordComponentType == null) continue;

            String fieldName = enclosed.getSimpleName().toString();
            TypeMirror fieldType = getTypeElement(recordElement, fieldName);
            if (fieldType == null) continue;

            // Follow direct record references (not nested record definitions).
            if (isEmbeddedRecord(recordElement, fieldName, fieldType)) {

                TypeElement nestedTypeEl = asTypeElement(fieldType);
                if (nestedTypeEl != null) {
                    generateMetamodelArtifacts(nestedTypeEl);
                }
            } else if (isRefType(fieldType)) {
                // A Ref<X> field needs a reference metamodel for X and navigation-only metamodels beyond it.
                TypeElement refTargetEl = asTypeElement(unwrapRefType(fieldType));
                if (refTargetEl != null) {
                    generateReferenceArtifacts(refTargetEl);
                }
            }
        }
    }

    /**
     * Rejects cycles in the graph of non-Ref record fields. The generated metamodels construct their record-typed
     * children eagerly, so a cycle that does not cross a {@code Ref} boundary fails at class initialization. The
     * engine states the same rule at template level for self-references: a foreign key cycle must be marked as
     * {@code Ref} to be loadable.
     */
    private void checkRecordCycles(TypeElement recordElement) {
        String qualifiedName = recordElement.getQualifiedName().toString();
        if (!checkedForRecordCycles.add(qualifiedName)) return;
        recordCyclePath.add(qualifiedName);
        try {
            for (Element enclosed : recordElement.getEnclosedElements()) {
                if (getRecordComponentType(enclosed).isEmpty()) continue;
                String fieldName = enclosed.getSimpleName().toString();
                TypeMirror fieldType = getTypeElement(recordElement, fieldName);
                if (fieldType == null) continue;
                if (!isEmbeddedRecord(recordElement, fieldName, fieldType)) continue;
                TypeElement child = asTypeElement(fieldType);
                if (child == null) continue;
                String childQualifiedName = child.getQualifiedName().toString();
                if (recordCyclePath.contains(childQualifiedName)) {
                    String cycle = renderCycle(childQualifiedName);
                    if (implementsData(child)) {
                        processingEnv.getMessager().printMessage(ERROR,
                                "Cycle of non-Ref foreign keys: " + cycle + ". "
                                + "A foreign key cycle must cross a Ref boundary to be loadable. "
                                + "Mark one of the foreign keys as Ref (for example Ref<" + child.getSimpleName()
                                + ">) to break the cycle.",
                                enclosed);
                    } else {
                        processingEnv.getMessager().printMessage(ERROR,
                                "Cycle of inline records: " + cycle + ". "
                                + "An inline record embeds its fields in the enclosing table, so a cycle cannot "
                                + "be modeled.",
                                enclosed);
                    }
                } else {
                    checkRecordCycles(child);
                }
            }
        } finally {
            recordCyclePath.remove(qualifiedName);
        }
    }

    /**
     * Renders the members of the detected cycle: the tail of the current walk from the type the cycle re-enters,
     * closed by naming that type again.
     */
    private String renderCycle(String cycleStart) {
        StringBuilder cycle = new StringBuilder();
        boolean inCycle = false;
        for (String qualifiedName : recordCyclePath) {
            inCycle = inCycle || qualifiedName.equals(cycleStart);
            if (inCycle) {
                cycle.append(simpleNameOf(qualifiedName)).append(" -> ");
            }
        }
        return cycle.append(simpleNameOf(cycleStart)).toString();
    }

    private static String simpleNameOf(String qualifiedName) {
        return qualifiedName.substring(qualifiedName.lastIndexOf('.') + 1);
    }

    /**
     * Generates the metamodel class for all records.
     * Generates the metamodel interface only if the record implements Data (directly or indirectly).
     */
    private void generateMetamodelArtifacts(Element recordElement) {
        TypeElement typeElement = asTypeElement(recordElement.asType());
        if (typeElement == null || isGeneratedElsewhere(typeElement, METAMODEL_SUFFIX)) return;
        checkRecordCycles(typeElement);
        if (checkedProjections.add(typeElement.getQualifiedName().toString())) {
            projectionSources.check(typeElement);
        }

        String qn = typeElement.getQualifiedName().toString();
        boolean isData = implementsData(recordElement);

        // Always generate both chain variants once; a nullable field selects the nullable variant of its child.
        if (generatedMetamodelClasses.add(qn)) {
            typeElement.getRecordComponents().forEach(component -> checkAccessible(component, component.asType()));
            generateMetamodelClass(recordElement, false);
            generateMetamodelClass(recordElement, true);
            generateInstantiator(recordElement);
        }

        // Data records get the full metamodel interface, which carries the builder; other records only the builder.
        if (generatedMetamodelInterfaces.add(qn)) {
            if (isData) {
                generateMetamodelInterface(recordElement);
            } else {
                generateBuilderInterface(typeElement);
            }
        }

        // Recurse into referenced record types only once per record type to avoid cycles.
        if (expandedReferencedRecords.add(qn)) {
            generateReferencedRecordMetamodels(recordElement);
        }
    }

    private Optional<TypeMirror> getMetamodelType(Element element) {
        for (AnnotationMirror annotationMirror : element.getAnnotationMirrors()) {
            if (isMetamodelTypeAnnotation(annotationMirror)) {
                TypeMirror annotationValue = getAnnotationValue(annotationMirror);
                if (annotationValue != null) {
                    return Optional.of(elementUtils.getTypeElement(annotationValue.toString()).asType());
                }
            } else {
                Element annotationElement = annotationMirror.getAnnotationType().asElement();
                if (annotationElement instanceof TypeElement typeElement) {
                    for (AnnotationMirror metaAnnotation : typeElement.getAnnotationMirrors()) {
                        if (isMetamodelTypeAnnotation(metaAnnotation)) {
                            TypeMirror annotationValue = getAnnotationValue(metaAnnotation);
                            if (annotationValue != null) {
                                return Optional.of(elementUtils.getTypeElement(annotationValue.toString()).asType());
                            }
                        }
                    }
                }
            }
        }
        return Optional.empty();
    }

    private static boolean isMetamodelTypeAnnotation(AnnotationMirror annotationMirror) {
        return METAMODEL_TYPE.equals(annotationMirror.getAnnotationType().toString());
    }

    @Nullable
    private static TypeMirror getAnnotationValue(AnnotationMirror annotationMirror) {
        for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry
                : annotationMirror.getElementValues().entrySet()) {
            if ("value".equals(entry.getKey().getSimpleName().toString())) {
                return (TypeMirror) entry.getValue().getValue();
            }
        }
        return null;
    }

    /**
     * Returns the type the field is addressed as in the metamodel: the type {@link st.orm.MetamodelType} names when
     * the field carries it, the declared type otherwise.
     *
     * <p>A converted field, a {@code @Json} column in particular, is stored as one type and held as another. The
     * addressed type is what a predicate compares against, so it is the type the metamodel's {@code E} parameter
     * carries. The value the record holds keeps its declared type; see
     * {@link #getDeclaredTypeElement(Element, String)}.</p>
     */
    @Nullable
    private TypeMirror getTypeElement(Element recordElement, String fieldName) {
        return getTypeElement(recordElement, fieldName, true);
    }

    /**
     * Returns the field's declared type, ignoring any {@link st.orm.MetamodelType} override.
     *
     * <p>This is the type the record accessor returns, so it is the type the metamodel's {@code V} parameter carries
     * and the type {@code getValue} is generated against.</p>
     */
    @Nullable
    private TypeMirror getDeclaredTypeElement(Element recordElement, String fieldName) {
        return getTypeElement(recordElement, fieldName, false);
    }

    @Nullable
    private TypeMirror getTypeElement(Element recordElement, String fieldName,
                                      boolean applyMetamodelType) {
        var parameters = findParameters(recordElement, fieldName);
        if (parameters.isEmpty()) {
            return null;
        }
        TypeMirror type = parameters.getFirst().asType();
        return applyMetamodelType ? findMetamodelType(recordElement, fieldName).orElse(type) : type;
    }

    /** Returns the type {@link st.orm.MetamodelType} names for the field, or empty when the field does not carry it. */
    private Optional<TypeMirror> findMetamodelType(Element recordElement, String fieldName) {
        Origin mapping = mapping(recordElement, fieldName);
        return findParameters(mapping.type(), mapping.name()).stream()
                .flatMap(parameter -> getMetamodelType(parameter).stream())
                .findFirst();
    }

    /**
     * Returns the type a getter of a sealed interface is addressed as in the metamodel, which the first record of the
     * interface tells; see {@link #getTypeElement(Element, String)}.
     */
    private TypeMirror addressedType(TypeElement sealedInterface, ExecutableElement getter) {
        return Optional.ofNullable(getFirstPermittedRecord(sealedInterface))
                .flatMap(firstRecord -> findMetamodelType(firstRecord, getter.getSimpleName().toString()))
                .orElse(getter.getReturnType());
    }

    private boolean isDataType(Element recordElement, String fieldName) {
        if (recordElement.getKind() == RECORD) {
            var canonicalConstructor = findCanonicalConstructor(recordElement);
            if (canonicalConstructor != null) {
                for (var param : canonicalConstructor.getParameters()) {
                    if (param.getSimpleName().toString().equals(fieldName)) {
                        return isDataType(param);
                    }
                }
                return false;
            }
        }
        var constructors = recordElement.getEnclosedElements()
                .stream()
                .filter(enclosed -> enclosed.getKind() == CONSTRUCTOR)
                .toList();
        for (var constructor : constructors) {
            var parameters = ((ExecutableElement) constructor).getParameters();
            for (var parameter : parameters) {
                if (parameter.getSimpleName().toString().equals(fieldName)) {
                    return isDataType(parameter);
                }
            }
        }
        return false;
    }

    private boolean isDataType(VariableElement parameter) {
        // Only declared types can be "extends/implements Data"
        var mirror = parameter.asType();
        if (!(mirror instanceof DeclaredType declared)) {
            return false;
        }

        var dataElement = processingEnv.getElementUtils().getTypeElement(DATA);
        if (dataElement == null) {
            // Data type not on the classpath
            return false;
        }

        var dataType = dataElement.asType();
        return processingEnv.getTypeUtils().isAssignable(declared, dataType);
    }

    @Nullable
    private ExecutableElement findCanonicalConstructor(Element recordElement) {
        if (recordElement.getKind() != RECORD) {
            return null;
        }
        List<? extends RecordComponentElement> recordComponents =
                ((TypeElement) recordElement).getRecordComponents();
        var constructors = recordElement.getEnclosedElements()
                .stream()
                .filter(enclosed -> enclosed.getKind() == CONSTRUCTOR)
                .map(e -> (ExecutableElement) e)
                .toList();

        for (var constructor : constructors) {
            var parameters = constructor.getParameters();
            if (parameters.size() != recordComponents.size()) {
                continue;
            }
            boolean matches = true;
            for (int i = 0; i < parameters.size(); i++) {
                var paramType = parameters.get(i).asType().toString();
                var recordType = recordComponents.get(i).asType().toString();
                if (!paramType.equals(recordType)) {
                    matches = false;
                    break;
                }
            }
            if (matches) {
                return constructor;
            }
        }
        return null;
    }

    private static boolean hasAnnotationOrMeta(Element element, String annotationFqn) {
        for (AnnotationMirror am : element.getAnnotationMirrors()) {
            // Direct
            if (annotationFqn.equals(am.getAnnotationType().toString())) {
                return true;
            }
            // Meta-annotation
            Element annEl = am.getAnnotationType().asElement();
            if (annEl instanceof TypeElement te) {
                for (AnnotationMirror meta : te.getAnnotationMirrors()) {
                    if (annotationFqn.equals(meta.getAnnotationType().toString())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Returns {@code true} if the component with the given name on the record element has the given annotation, directly
     * or as a meta-annotation, as {@code @PK} has {@code @UK}.
     */
    private static boolean declaresKey(Element recordElement, String fieldName, String annotationFqn) {
        // Check record components (Java records).
        if (recordElement.getKind() == RECORD && recordElement instanceof TypeElement te) {
            for (RecordComponentElement rc : te.getRecordComponents()) {
                if (rc.getSimpleName().toString().equals(fieldName)) {
                    return hasAnnotationOrMeta(rc, annotationFqn);
                }
            }
        }
        // Check constructor parameters (works for both Java and Kotlin).
        for (Element enclosed : recordElement.getEnclosedElements()) {
            if (enclosed.getKind() != CONSTRUCTOR) continue;
            for (VariableElement param : ((ExecutableElement) enclosed).getParameters()) {
                if (param.getSimpleName().toString().equals(fieldName)) {
                    return hasAnnotationOrMeta(param, annotationFqn);
                }
            }
        }
        return false;
    }

    private static boolean declaresKey(Origin component, String annotationFqn) {
        return declaresKey(component.type(), component.name(), annotationFqn);
    }

    /**
     * Returns the component that declares the key: the one of the source for a projection that does not repeat the
     * annotation, and the component itself otherwise.
     */
    private static Origin key(Element recordElement, String fieldName, String annotationFqn) {
        return declaresKey(recordElement, fieldName, annotationFqn)
                ? new Origin(recordElement, fieldName)
                : ProjectionSources.key((TypeElement) recordElement, fieldName);
    }

    /** Returns {@code true} if the field is a unique key, which a primary key is as well. */
    private static boolean isUniqueField(Element recordElement, String fieldName) {
        return declaresKey(key(recordElement, fieldName, UNIQUE_KEY), UNIQUE_KEY);
    }

    /** Nullable markers, matching the runtime contract (JetBrains covers Kotlin kapt stubs). */
    private static final Set<String> NULLABLE_ANNOTATIONS = Set.of(
            "org.jspecify.annotations.Nullable",
            "jakarta.annotation.Nullable",
            "javax.annotation.Nullable",
            "org.jetbrains.annotations.Nullable");

    /** Non-null markers, matching the runtime contract (JetBrains covers Kotlin kapt stubs). */
    private static final Set<String> NONNULL_ANNOTATIONS = Set.of(
            "org.jspecify.annotations.NonNull",
            "jakarta.annotation.Nonnull",
            "javax.annotation.Nonnull",
            "org.jetbrains.annotations.NotNull");

    private static final String NULL_MARKED = "org.jspecify.annotations.NullMarked";
    private static final String NULL_UNMARKED = "org.jspecify.annotations.NullUnmarked";

    /**
     * Returns whether the element carries any of the given annotations, checking both the declaration and the
     * type use (JSpecify annotations annotate the type rather than the declaration).
     */
    private static boolean hasAnyAnnotation(Element element, Set<String> names) {
        for (AnnotationMirror am : element.getAnnotationMirrors()) {
            if (names.contains(am.getAnnotationType().toString())) {
                return true;
            }
        }
        for (AnnotationMirror am : element.asType().getAnnotationMirrors()) {
            if (names.contains(am.getAnnotationType().toString())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Resolves the nearest {@code @NullUnmarked} / {@code @NullMarked} marker by walking the enclosing elements
     * (class, enclosing classes, package, module). Without a marker the scope is null-marked: this mirrors the
     * runtime contract, where models are null-marked by default.
     */
    static boolean isNullUnmarkedScope(Element element) {
        for (Element enclosing = element; enclosing != null; enclosing = enclosing.getEnclosingElement()) {
            for (AnnotationMirror am : enclosing.getAnnotationMirrors()) {
                String name = am.getAnnotationType().toString();
                if (NULL_UNMARKED.equals(name)) {
                    return true;
                }
                if (NULL_MARKED.equals(name)) {
                    return false;
                }
            }
        }
        return false;
    }

    private static boolean isPrimaryKeyField(Element recordElement, String fieldName) {
        return declaresKey(key(recordElement, fieldName, PRIMARY_KEY), PRIMARY_KEY);
    }

    /**
     * Returns whether the field is a foreign key with a unique constraint, declared on an entity or projection: its
     * metamodel is the {@code Unique} variant, which is a key.
     */
    private boolean isUniqueForeignKey(Element recordElement, String fieldName, boolean inline) {
        return !inline && implementsData(recordElement) && isEffectivelyUniqueField(recordElement, fieldName);
    }

    /**
     * Returns whether a getter of a sealed entity or projection is a foreign key with a unique constraint on its
     * subtypes: its metamodel is the {@code Unique} variant, which is a key.
     */
    private boolean isUniqueForeignKeyOnSubclass(TypeElement sealedInterface, String fieldName, TypeMirror fieldType) {
        return implementsInterface(fieldType, DATA, typeUtils)
                && implementsInterface(sealedInterface.asType(), DATA, typeUtils)
                && isEffectivelyUniqueFieldOnSubclass(sealedInterface, fieldName);
    }

    private boolean isNullableUniqueField(Element recordElement, String fieldName) {
        // PK fields are always non-null.
        if (isPrimaryKeyField(recordElement, fieldName)) return false;
        return isNullableField(recordElement, fieldName);
    }

    /**
     * Returns the derived nullability of a field, matching the runtime contract: primitives are never null,
     * explicit annotations win (nullable before non-null), and unannotated fields are non-null unless a
     * {@code @NullUnmarked} scope applies.
     */
    private boolean isNullableField(Element recordElement, String fieldName) {
        // Primitive types are never null.
        TypeMirror fieldType = getTypeElement(recordElement, fieldName);
        if (fieldType != null && isPrimitiveReturn(fieldType)) return false;

        // Check record components first.
        if (recordElement.getKind() == RECORD && recordElement instanceof TypeElement te) {
            for (RecordComponentElement rc : te.getRecordComponents()) {
                if (rc.getSimpleName().toString().equals(fieldName)) {
                    if (hasAnyAnnotation(rc, NULLABLE_ANNOTATIONS)) return true;
                    if (hasAnyAnnotation(rc, NONNULL_ANNOTATIONS)) return false;
                }
            }
        }
        // Check constructor parameters (works for both Java and Kotlin).
        for (Element enclosed : recordElement.getEnclosedElements()) {
            if (enclosed.getKind() != CONSTRUCTOR) continue;
            for (VariableElement param : ((ExecutableElement) enclosed).getParameters()) {
                if (param.getSimpleName().toString().equals(fieldName)) {
                    if (hasAnyAnnotation(param, NULLABLE_ANNOTATIONS)) return true;
                    if (hasAnyAnnotation(param, NONNULL_ANNOTATIONS)) return false;
                }
            }
        }
        // Models are null-marked by default; only a @NullUnmarked scope makes unannotated fields nullable.
        return isNullUnmarkedScope(recordElement);
    }

    /**
     * Returns {@code true} if the given record element has at least one leaf field that is nullable.
     * Recursively walks inline sub-records. Used to determine if a compound key has nullable constituents.
     */
    private boolean hasNullableLeaf(@Nullable TypeElement recordElement) {
        if (recordElement == null) return false;
        for (Element enclosed : recordElement.getEnclosedElements()) {
            TypeMirror recordComponentType = getRecordComponentType(enclosed).orElse(null);
            if (recordComponentType == null) continue;

            String fieldName = enclosed.getSimpleName().toString();
            TypeMirror fieldType = getTypeElement(recordElement, fieldName);
            if (fieldType == null) continue;

            if (isEmbeddedRecord(recordElement, fieldName, fieldType)) {
                if (!isDataType(recordElement, fieldName)) {
                    // Inline sub-record: recurse into it.
                    if (hasNullableLeaf(asTypeElement(fieldType))) return true;
                }
                // FK (Data) fields: not part of compound key leaves; skip.
            } else {
                // Scalar leaf: nullable if explicitly @Nullable, or unannotated in a @NullUnmarked scope.
                if (isNullableUniqueField(recordElement, fieldName)) return true;
            }
        }
        return false;
    }

    private static boolean extractNullsDistinct(Element element) {
        for (AnnotationMirror am : element.getAnnotationMirrors()) {
            String annotationName = am.getAnnotationType().toString();
            if (UNIQUE_KEY.equals(annotationName)) {
                // Direct @UK annotation.
                for (var entry : am.getElementValues().entrySet()) {
                    if ("nullsDistinct".equals(entry.getKey().getSimpleName().toString())) {
                        return (Boolean) entry.getValue().getValue();
                    }
                }
                return true; // default value
            }
            // Check meta-annotation (e.g. @PK which has @UK).
            Element annEl = am.getAnnotationType().asElement();
            if (annEl instanceof TypeElement te) {
                for (AnnotationMirror meta : te.getAnnotationMirrors()) {
                    if (UNIQUE_KEY.equals(meta.getAnnotationType().toString())) {
                        // Meta-annotated @UK does not carry the user's nullsDistinct attribute.
                        return true;
                    }
                }
            }
        }
        return true; // default
    }

    private static boolean getNullsDistinct(Element declaringElement, String declaredName) {
        Origin key = key(declaringElement, declaredName, UNIQUE_KEY);
        Element recordElement = key.type();
        String fieldName = key.name();
        // Check record components.
        if (recordElement.getKind() == RECORD && recordElement instanceof TypeElement te) {
            for (RecordComponentElement rc : te.getRecordComponents()) {
                if (rc.getSimpleName().toString().equals(fieldName)) {
                    return extractNullsDistinct(rc);
                }
            }
        }
        // Check constructor parameters.
        for (Element enclosed : recordElement.getEnclosedElements()) {
            if (enclosed.getKind() != CONSTRUCTOR) continue;
            for (VariableElement param : ((ExecutableElement) enclosed).getParameters()) {
                if (param.getSimpleName().toString().equals(fieldName)) {
                    return extractNullsDistinct(param);
                }
            }
        }
        return true; // default
    }

    /**
     * Returns the name of the primary key field, which a projection has as well when it leaves the annotation to its
     * source.
     */
    private Optional<String> findPrimaryKeyFieldName(Element recordElement) {
        return findDeclaredPrimaryKeyFieldName(recordElement)
                .or(() -> ProjectionSources.primaryKeyName((TypeElement) recordElement));
    }

    private Optional<String> findDeclaredPrimaryKeyFieldName(Element recordElement) {
        // Java record components.
        if (recordElement.getKind() == RECORD && recordElement instanceof TypeElement te) {
            for (RecordComponentElement rc : te.getRecordComponents()) {
                if (hasAnnotationOrMeta(rc, PRIMARY_KEY)) {
                    return Optional.of(rc.getSimpleName().toString());
                }
            }
        }
        // Constructor parameters (works well for Kotlin stubs too).
        for (Element enclosed : recordElement.getEnclosedElements()) {
            if (enclosed.getKind() != CONSTRUCTOR) continue;
            ExecutableElement ctor = (ExecutableElement) enclosed;
            for (VariableElement p : ctor.getParameters()) {
                if (hasAnnotationOrMeta(p, PRIMARY_KEY)) {
                    return Optional.of(p.getSimpleName().toString());
                }
            }
        }
        // Fields (fallback).
        for (Element enclosed : recordElement.getEnclosedElements()) {
            if (enclosed.getKind() == FIELD && hasAnnotationOrMeta(enclosed, PRIMARY_KEY)) {
                return Optional.of(enclosed.getSimpleName().toString());
            }
        }
        return Optional.empty();
    }

    private static String capitalize(String s) {
        if (s.isEmpty()) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static boolean isBooleanType(TypeMirror t) {
        String n = t.toString();
        return "boolean".equals(n) || "java.lang.Boolean".equals(n);
    }

    /**
     * Returns Java source accessor expression for a property on an instance expression.
     * - Java record: expr.field().
     * - Kotlin/JavaBean: expr.getField() / expr.isField() for boolean.
     */
    private static String accessorExpr(Element ownerType,
                                       String instanceExpr,
                                       String fieldName,
                                       TypeMirror fieldType) {
        if (ownerType.getKind() == RECORD) {
            return instanceExpr + "." + fieldName + "()";
        }
        String suffix = capitalize(fieldName);
        if (isBooleanType(fieldType)) {
            return instanceExpr + ".is" + suffix + "()";
        }
        return instanceExpr + ".get" + suffix + "()";
    }

    private static boolean isPrimitiveReturn(TypeMirror t) {
        return switch (t.toString()) {
            case "boolean", "byte", "short", "int", "long", "char", "float", "double" -> true;
            default -> false;
        };
    }

    private static boolean isFloat(TypeMirror t) {
        return "float".equals(t.toString());
    }

    private static boolean isDouble(TypeMirror t) {
        return "double".equals(t.toString());
    }

    private static String sameComparisonExpr(String left, String right, TypeMirror t, SourceNames names) {
        if (isPrimitiveReturn(t)) {
            return identicalComparisonExpr(left, right, t, names);
        }
        // Java arrays don't override equals — Objects.equals would do reference comparison.
        // Arrays.equals handles both null operands and shallow content equality for primitive
        // and Object arrays.
        String comparator = t.getKind() == TypeKind.ARRAY ? "java.util.Arrays" : "java.util.Objects";
        return names.expression(comparator) + ".equals(" + left + ", " + right + ")";
    }

    private static String identicalComparisonExpr(String left, String right, TypeMirror t, SourceNames names) {
        if (isFloat(t)) {
            String bits = names.expression("java.lang.Float") + ".floatToIntBits(";
            return bits + left + ") == " + bits + right + ")";
        }
        if (isDouble(t)) {
            String bits = names.expression("java.lang.Double") + ".doubleToLongBits(";
            return bits + left + ") == " + bits + right + ")";
        }
        return left + " == " + right;
    }

    private String buildInterfaceFields(Element recordElement, SourceNames names) {
        StringBuilder builder = new StringBuilder();
        TypeElement typeElement = (TypeElement) recordElement;
        String typeName = names.type(typeElement);
        String modelRef = instanceReference(typeElement, names);
        for (Element enclosed : recordElement.getEnclosedElements()) {
            TypeMirror recordComponentType = getRecordComponentType(enclosed).orElse(null);
            if (recordComponentType == null) continue;

            String fieldName = enclosed.getSimpleName().toString();
            TypeMirror fieldType = getTypeElement(recordElement, fieldName);
            if (fieldType == null) continue;

            String fieldTypeName = getTypeName(fieldType, names);

            if (isEmbeddedRecord(recordElement, fieldName, fieldType)) {
                // Always generate the nested metamodel class; only generate its interface if it is Data.
                TypeElement nestedTypeEl = asTypeElement(fieldType);
                if (nestedTypeEl != null) {
                    generateMetamodelArtifacts(nestedTypeEl);
                }
                boolean inline = !isDataType(recordElement, fieldName);
                String childMetamodel = metamodelReference(fieldType, isNullableField(recordElement, fieldName), names)
                        + (isUniqueForeignKey(recordElement, fieldName, inline) ? ".Unique" : "");
                builder.append("    /** Represents the ")
                        .append(inline ? "inline " : "")
                        .append("{@link ").append(typeName).append("#").append(fieldName).append("} ")
                        .append(inline ? "record." : "foreign key.")
                        .append(" */\n");
                builder.append("    ").append(childMetamodel).append("<").append(typeName).append("> ")
                        .append(fieldName).append(" = ").append(modelRef).append(".")
                        .append(fieldName).append(";\n");
            } else if (isRefType(fieldType)) {
                builder.append("    /** Represents the {@link ").append(typeName).append("#").append(fieldName)
                        .append("} reference. */\n");
                builder.append("    ").append(refClassName(generatedTypeName(fieldType, names)))
                        .append("<").append(typeName).append("> ")
                        .append(fieldName).append(" = ").append(modelRef).append(".")
                        .append(fieldName).append(";\n");
            } else {
                String valueTypeName = getValueTypeName(getDeclaredTypeElement(recordElement, fieldName), names);
                boolean unique = isEffectivelyUniqueField(recordElement, fieldName);
                String baseClass = leafClassName(unique);

                builder.append("    /** Represents the {@link ").append(typeName).append("#").append(fieldName)
                        .append("} field. */\n");
                builder.append("    ").append(baseClass).append("<").append(typeName).append(", ").append(fieldTypeName)
                        .append(", ").append(valueTypeName).append("> ")
                        .append(fieldName).append(" = ").append(modelRef).append(".")
                        .append(fieldName).append(";\n");
            }
        }
        appendQueryColumnInterfaceFields(builder, recordElement, names, typeName, modelRef);
        if (!builder.isEmpty()) {
            builder.setLength(builder.length() - 1);
        }
        return builder.toString();
    }

    /** Returns the expression for the metamodel of a type as a root table. */
    private static String instanceReference(TypeElement type, SourceNames names) {
        String metaClassName = metamodelClassName(generatedName(type, names.packageName()), false);
        return names.localExpression(metaClassName) + ".<" + names.type(type) + ">instance()";
    }

    /**
     * Generates an {@code Instantiator} implementation that invokes the record's canonical constructor directly,
     * allowing the runtime to construct instances without reflection (no reflection configuration for native
     * images, no {@code opens} clauses for modular applications).
     *
     * <p>Only top-level, non-generic Java records are supported; other types fall back to reflective
     * construction at runtime.</p>
     */
    private void generateInstantiator(Element recordElement) {
        if (recordElement.getKind() != RECORD) {
            return; // Kotlin classes are handled by the KSP processor.
        }
        TypeElement typeElement = asTypeElement(recordElement.asType());
        if (typeElement == null
                || isInaccessible(typeElement)
                || hasInaccessibleComponent(typeElement)
                || !typeElement.getTypeParameters().isEmpty()) {
            return;
        }
        ExecutableElement constructor = findCanonicalConstructor(recordElement);
        if (constructor == null) {
            return;
        }
        String packageName = packageName(typeElement);
        String instantiatorName = generatedName(typeElement, packageName) + "$Instantiator";
        var names = sourceNames(typeElement, Set.of());
        String typeName = names.type(typeElement);
        var parameters = constructor.getParameters();
        StringBuilder arguments = new StringBuilder();
        StringBuilder components = new StringBuilder();
        for (int i = 0; i < parameters.size(); i++) {
            String castType = getValueTypeName(parameters.get(i).asType(), names);
            arguments.append(arguments.isEmpty() ? "" : ",\n")
                    .append("                (").append(castType).append(") args[").append(i).append("]");
            components.append(components.isEmpty() ? "" : ",\n")
                    .append("                instance.").append(parameters.get(i).getSimpleName()).append("()");
        }
        writeSourceFile(packageName, instantiatorName, typeElement, String.format("""
                    %s/**
                     * Instantiator for %s; constructs and deconstructs instances without reflection.
                     */
                    @Generated("%s")
                    public final class %s implements st.orm.mapping.Instantiator<%s> {

                        @Override
                        public Class<%s> type() {
                            return %s.class;
                        }

                        @Override
                        @SuppressWarnings("unchecked")
                        public %s instantiate(Object[] args) {
                            return new %s(
                    %s
                            );
                        }

                        @Override
                        public Object[] deconstruct(%s instance) {
                            return new Object[] {
                    %s
                            };
                        }
                    }""",
                        names.header(GENERATED),
                        typeName,
                        getClass().getName(),
                        instantiatorName,
                        typeName,
                        typeName,
                        typeName,
                        typeName,
                        typeName,
                        arguments,
                        typeName,
                        components
                ));
        generatedInstantiators.add(SourceNames.qualify(packageName, instantiatorName));
    }

    private void generateMetamodelInterface(Element recordElement) {
        TypeElement typeElement = asTypeElement(recordElement.asType());
        if (typeElement == null) return;

        SourceNames names = metamodelFileNames(topLevelType(typeElement));
        writeMetamodelInterface(names.type(typeElement),
                buildInterfaceFields(recordElement, names) + buildBuilder(typeElement, names), typeElement);
    }

    /**
     * Writes an interface that carries only the builder of a record that is not {@code Data}, such as
     * {@code Address_} for an inline record.
     */
    private void generateBuilderInterface(TypeElement recordElement) {
        SourceNames names = metamodelFileNames(topLevelType(recordElement));
        String builder = buildBuilder(recordElement, names);
        if (builder.isEmpty()) return;
        addMetamodelInterface(recordElement, String.format("""
            /**
             * Builder for {@link %s}.
             */
            @Generated("%s")
            public interface %s_ {
            %s
            }""",
                names.type(recordElement),
                getClass().getName(),
                recordElement.getSimpleName(),
                builder
        ));
    }

    /** The record's name relative to its package: {@code Owner}, or {@code Outer.Inner} for a nested record. */
    static String recordReference(TypeElement recordElement, String packageName) {
        String qualifiedName = recordElement.getQualifiedName().toString();
        return packageName.isEmpty() ? qualifiedName : qualifiedName.substring(packageName.length() + 1);
    }

    /**
     * Renders the builder members of a record's metamodel interface: {@code builder()}, {@code builder(source)} and
     * the {@code Builder} class. Empty for a Kotlin class, which has named arguments and {@code copy()} instead.
     *
     * <p>{@code build()} refuses a builder that misses a component the record requires. A component may be left
     * out when it is a generated primary key, a {@code @Version} field, nullable, or primitive.</p>
     */
    private String buildBuilder(TypeElement recordElement, SourceNames names) {
        if (recordElement.getKind() != RECORD || hasInaccessibleComponent(recordElement)) return "";
        String recordName = recordReference(recordElement, names.packageName());
        String recordType = names.type(recordElement);
        StringBuilder fields = new StringBuilder();
        StringBuilder copies = new StringBuilder();
        StringBuilder setters = new StringBuilder();
        StringBuilder checks = new StringBuilder();
        List<String> arguments = new ArrayList<>();
        for (RecordComponentElement component : recordElement.getRecordComponents()) {
            String name = component.getSimpleName().toString();
            TypeMirror type = component.asType();
            String typeName = names.type(type);
            boolean primitive = type.getKind().isPrimitive();
            boolean optional = primitive
                    || isNullableField(recordElement, name)
                    || isGeneratedPrimaryKey(recordElement, component)
                    || hasAnnotationOrMeta(component, VERSION);
            String fieldType = primitive ? typeName : nullableReturnType(typeName);
            String parameterType = primitive || !isNullableField(recordElement, name) ? typeName : fieldType;
            fields.append("        private ").append(fieldType).append(' ').append(name).append(";\n");
            copies.append("            this.").append(name).append(" = source.").append(name).append("();\n");
            String flag = names.member(name + "Set");
            String assign = "            this." + name + " = %s;\n"
                    + (optional ? "" : "            this." + flag + " = true;\n")
                    + "            return this;\n        }\n";
            String link = "{@link " + recordType + "#" + name + "}";
            setters.append("\n        /** Sets ").append(link).append(". */\n")
                    .append("        public Builder ").append(name).append('(').append(parameterType).append(' ')
                    .append(name).append(") {\n")
                    .append(assign.formatted(name));
            appendReferenceSetters(setters, component, isNullableField(recordElement, name), names, link, assign);
            if (!optional) {
                fields.append("        private boolean ").append(flag).append(";\n");
                copies.append("            this.").append(flag).append(" = true;\n");
                checks.append("            if (!this.").append(flag).append(") missing.add(\"").append(name)
                        .append("\");\n");
            }
            arguments.add("this." + name);
        }
        String build = checks.isEmpty()
                ? "            return new " + recordType + "(" + String.join(", ", arguments) + ");\n"
                : "            java.util.StringJoiner missing = new java.util.StringJoiner(\", \");\n"
                        + checks
                        + "            if (missing.length() > 0) {\n"
                        + "                throw new java.lang.IllegalStateException(\"Cannot build " + recordName
                        + ": no value for \" + missing + \".\");\n"
                        + "            }\n"
                        + "            return new " + recordType + "(" + String.join(", ", arguments) + ");\n";
        return """

                /**
                 * Starts a new {@link %1$s}: set its components by name, then call {@link Builder#build()}.
                 */
                static Builder builder() {
                    return new Builder();
                }

                /**
                 * Starts from the components of an existing {@link %1$s}, to build a copy with some of them changed.
                 */
                static Builder builder(%1$s source) {
                    return new Builder(source);
                }

                /**
                 * Builds a {@link %1$s} by component name. {@link #build()} refuses a builder that misses a component the
                 * record requires; a generated primary key, a version, a nullable and a primitive component may be left out.
                 */
                final class Builder {
            %2$s
                    private Builder() {
                    }

                    private Builder(%1$s source) {
            %3$s        }
            %4$s
                    /** Builds the record. */
                    public %1$s build() {
            %5$s        }
                }
            """.formatted(recordType, fields, copies, setters, build);
    }

    /**
     * Appends the setters that take the target of a {@code Ref} component in place of the {@code Ref}: the entity, and
     * its primary key. A nullable component takes {@code null} for either, which clears it.
     */
    private void appendReferenceSetters(StringBuilder setters, RecordComponentElement component, boolean nullable,
                                        SourceNames names, String link, String assign) {
        if (!isRefType(component.asType())) return;
        String name = component.getSimpleName().toString();
        TypeMirror targetType = unwrapRefType(component.asType());
        String target = names.type(targetType);
        if (implementsInterface(targetType, ENTITY, typeUtils)) {
            String reference = names.expression(REF) + ".of(" + name + ")";
            setters.append("\n        /** Sets ").append(link).append(" to a reference to this entity. */\n")
                    .append("        public Builder ").append(name).append('(')
                    .append(nullable ? nullableReturnType(target) : target).append(' ').append(name).append(") {\n")
                    .append(assign.formatted(nullable ? name + " == null ? null : " + reference : reference));
        }
        TypeMirror key = referenceKeyType(targetType, names.packageName());
        if (key != null) {
            String keyType = names.type(key);
            String reference = names.expression(REF) + ".of(" + target + ".class, " + name + "Id)";
            setters.append("\n        /** Sets ").append(link)
                    .append(" to a reference to the record with this primary key. */\n")
                    .append("        public Builder ").append(name).append('(')
                    .append(nullable ? nullableReturnType(keyType) : unboxedTypeName(key, keyType)).append(' ')
                    .append(name).append("Id) {\n")
                    .append(assign.formatted(nullable ? name + "Id == null ? null : " + reference : reference));
        }
    }

    /**
     * Returns the type of the primary key of a {@code Ref} target, or {@code null} when the target declares none that a
     * caller in the package can name.
     */
    private @Nullable TypeMirror referenceKeyType(TypeMirror targetType, String packageName) {
        TypeMirror key = findKeyType(targetType);
        // A Ref as key has the erasure of the setter that takes the reference itself.
        if (!(key instanceof DeclaredType) || isRefType(key) || !isAccessibleFrom(key, packageName)) return null;
        return key.toString().endsWith("java.lang.Void") ? null : key;
    }

    /** Returns the primitive of a boxed type, so that an {@code int} is accepted for a {@code long}, or the type itself. */
    private String unboxedTypeName(TypeMirror type, String typeName) {
        try {
            return typeUtils.unboxedType(type).toString();
        } catch (IllegalArgumentException e) {
            return typeName; // Not a boxed primitive.
        }
    }

    /** Returns the {@code ID} of the {@code Entity<ID>} or {@code Projection<ID>} a type is, or {@code null}. */
    private @Nullable TypeMirror findKeyType(TypeMirror type) {
        if (!(type instanceof DeclaredType declaredType)) return null;
        String name = ((TypeElement) declaredType.asElement()).getQualifiedName().toString();
        if (name.equals(ENTITY) || name.equals(PROJECTION)) {
            return declaredType.getTypeArguments().isEmpty() ? null : declaredType.getTypeArguments().get(0);
        }
        for (TypeMirror supertype : typeUtils.directSupertypes(type)) {
            TypeMirror key = findKeyType(supertype);
            if (key != null) return key;
        }
        return null;
    }

    /** Whether code in the package can name the type: it and the types around it are public, or in the package. */
    private boolean isAccessibleFrom(TypeMirror type, String packageName) {
        for (Element element = asTypeElement(type); element instanceof TypeElement; element = element.getEnclosingElement()) {
            if (!element.getModifiers().contains(Modifier.PUBLIC)
                    && !elementUtils.getPackageOf(element).getQualifiedName().contentEquals(packageName)) {
                return false;
            }
        }
        return true;
    }

    /** Whether the component is a primary key the database generates: {@code @PK} without {@code generation = NONE}. */
    private boolean isGeneratedPrimaryKey(TypeElement recordElement, RecordComponentElement component) {
        if (isRecord(component.asType())) return false; // A compound key is never generated.
        String name = component.getSimpleName().toString();
        Origin key = key(recordElement, name, PRIMARY_KEY);
        AnnotationMirror primaryKey = findComponentAnnotation(key.type(), key.name(), PRIMARY_KEY);
        return primaryKey != null && !"NONE".equals(String.valueOf(annotationAttribute(primaryKey, "generation")));
    }

    /**
     * Writes a metamodel interface: the per-field constants the callers assemble, wrapped in the shared
     * interface shell.
     */
    private void writeMetamodelInterface(String typeName, String fields, TypeElement type) {
        addMetamodelInterface(type, String.format("""
            /**
             * Metamodel for %s.
             */
            @Generated("%s")
            public interface %s_ extends Metamodel<%s, %s> {
            %s
            }""",
                typeName,
                getClass().getName(),
                type.getSimpleName(),
                typeName,
                typeName,
                fields
        ));
    }

    /**
     * Holds the declaration of a type's {@code _} interface until its file is written. The {@code _} interface of a
     * nested type is declared in the one of its enclosing type, {@code Clinic_.Pet_} for {@code Clinic.Pet}, so a
     * top-level type and the types nested in it share one file.
     */
    private void addMetamodelInterface(TypeElement type, String declaration) {
        pendingMetamodelInterfaces.put(type.getQualifiedName().toString(), declaration);
        TypeElement topLevel = topLevelType(type);
        pendingTopLevelTypes.putIfAbsent(topLevel.getQualifiedName().toString(), topLevel);
    }

    private static TypeElement topLevelType(TypeElement type) {
        return type.getEnclosingElement() instanceof TypeElement enclosing ? topLevelType(enclosing) : type;
    }

    /** Writes the {@code _} file of each top-level type that holds a pending declaration. */
    private void writePendingMetamodelInterfaces() {
        for (TypeElement topLevel : pendingTopLevelTypes.values()) {
            SourceNames names = metamodelFileNames(topLevel);
            writeSourceFile(names.packageName(), topLevel.getSimpleName() + "_", topLevel,
                    names.header(METAMODEL, ABSTRACT_METAMODEL, ABSTRACT_KEY_METAMODEL, GENERATED)
                            + renderMetamodelInterface(topLevel, names));
        }
        pendingTopLevelTypes.clear();
        pendingMetamodelInterfaces.clear();
    }

    /**
     * Renders a type's {@code _} interface with the ones of its nested types inside it. A type without one of its
     * own, such as a plain class that only encloses entities, gets an interface that holds the nested ones.
     */
    private String renderMetamodelInterface(TypeElement type, SourceNames names) {
        String qualifiedName = type.getQualifiedName().toString();
        String declaration = pendingMetamodelInterfaces.get(qualifiedName);
        if (declaration == null) {
            declaration = String.format("""
                /**
                 * Metamodels of the types nested in {@link %s}.
                 */
                @Generated("%s")
                public interface %s_ {
                }""",
                    names.type(type),
                    getClass().getName(),
                    type.getSimpleName());
        }
        StringBuilder nested = new StringBuilder();
        for (Element enclosed : type.getEnclosedElements()) {
            if (enclosed instanceof TypeElement nestedType && holdsMetamodelInterface(nestedType)) {
                nested.append('\n').append(renderMetamodelInterface(nestedType, names).indent(4));
            }
        }
        if (nested.isEmpty()) {
            return declaration;
        }
        int close = declaration.lastIndexOf('}');
        return declaration.substring(0, close) + nested + declaration.substring(close);
    }

    /** Whether the type, or a type nested in it, has a pending {@code _} declaration. */
    private boolean holdsMetamodelInterface(TypeElement type) {
        String qualifiedName = type.getQualifiedName().toString();
        return pendingMetamodelInterfaces.keySet().stream()
                .anyMatch(name -> name.equals(qualifiedName) || name.startsWith(qualifiedName + "."));
    }

    private String buildClassFields(Element recordElement,
                                    SourceNames names,
                                    String typeName,
                                    boolean nullableChain) {
        StringBuilder builder = new StringBuilder();
        for (Element enclosed : recordElement.getEnclosedElements()) {
            TypeMirror recordComponent = getRecordComponentType(enclosed).orElse(null);
            if (recordComponent == null) continue;

            String fieldName = enclosed.getSimpleName().toString();
            TypeMirror fieldType = getTypeElement(recordElement, fieldName);
            if (fieldType == null) continue;

            String fieldTypeName = getTypeName(fieldType, names);

            if (isEmbeddedRecord(recordElement, fieldName, fieldType)) {

                boolean inline = !isDataType(recordElement, fieldName);
                boolean childNullableChain = nullableChain || isNullableField(recordElement, fieldName);
                builder.append("    /** Represents the ").append(inline ? "inline " : "")
                        .append("{@link ").append(typeName).append("#").append(fieldName).append("} ")
                        .append(inline ? "record." : "foreign key.").append(" */\n");
                builder.append("    public final ").append(metamodelReference(fieldType, childNullableChain, names))
                        .append(isUniqueForeignKey(recordElement, fieldName, inline) ? ".Unique" : "")
                        .append("<T> ").append(fieldName)
                        .append(";\n");
            } else if (isRefType(fieldType)) {
                // A Ref<X> foreign key: a reference metamodel that selects the foreign key column but also navigates
                // beyond the reference (its children are navigation-only, so value extraction there does not compile).
                builder.append("    /** Represents the {@link ").append(typeName).append("#").append(fieldName)
                        .append("} reference. */\n");
                builder.append("    public final ").append(refClassName(generatedTypeName(fieldType, names)))
                        .append("<T> ").append(fieldName)
                        .append(";\n");
            } else {
                String valueTypeName = getValueTypeName(getDeclaredTypeElement(recordElement, fieldName), names);
                boolean unique = isEffectivelyUniqueField(recordElement, fieldName);
                boolean isData = implementsData(recordElement);
                String baseClass = leafClassName(!isData || unique);

                builder.append("    /** Represents the {@link ").append(typeName).append("#").append(fieldName)
                        .append("} field. */\n");
                builder.append("    public final ").append(baseClass).append("<T, ").append(fieldTypeName).append(", ")
                        .append(valueTypeName).append("> ").append(fieldName)
                        .append(";\n");
            }
        }
        appendQueryColumnClassFields(builder, recordElement, names, typeName);
        return builder.toString();
    }

    private String initClassFields(Element recordElement,
                                   SourceNames names,
                                   String typeName,
                                   String metaClassName,
                                   boolean nullableChain) {
        StringBuilder builder = new StringBuilder();
        String recordName = recordReference((TypeElement) recordElement, names.packageName());

        for (Element enclosed : recordElement.getEnclosedElements()) {
            TypeMirror recordComponent = getRecordComponentType(enclosed).orElse(null);
            if (recordComponent == null) continue;

            String fieldName = enclosed.getSimpleName().toString();
            TypeMirror fieldType = getTypeElement(recordElement, fieldName);
            if (fieldType == null) continue;

            String fieldTypeName = getTypeName(fieldType, names);
            if (isEmbeddedRecord(recordElement, fieldName, fieldType)) {

                boolean inline = !isDataType(recordElement, fieldName);
                boolean childNullableChain = nullableChain || isNullableField(recordElement, fieldName);
                String childMetamodel = metamodelReference(fieldType, childNullableChain, names);
                // Validate: @PK, @FK, and @UK are not supported on inline record fields. Both chain variants walk
                // the same fields; only the base pass reports, so a diagnostic prints once.
                if (!nullableChain && !implementsData(recordElement)) {
                    reportInlineKeyAnnotations(enclosed);
                }
                String inlineFlag = inline ? "true" : "false";
                // Null-safe nested getter: parent record (root getter) can be null.
                String nestedGetter =
                        "t -> {\n" +
                                "            " + typeName + " p = " + metaClassName + ".this.getValue(t);\n" +
                                "            return (p == null) ? null : " + accessorExpr(recordElement, "p", fieldName, fieldType) + ";\n" +
                                "        }";
                if (inline && isEffectivelyUniqueField(recordElement, fieldName)) {
                    boolean nullsDistinct = getNullsDistinct(recordElement, fieldName);
                    if (!nullableChain && nullsDistinct && hasNullableLeaf(asTypeElement(fieldType))
                            && reportsNullableKey(recordElement, enclosed)) {
                        processingEnv.getMessager().printMessage(
                                WARNING,
                                "Unique key field '" + fieldName + "' on " + recordName + " has nullable constituent fields. "
                                + "Scrolling (scroll/scrollAfter/scrollBefore) will be rejected at runtime. "
                                + "Consider making the constituent fields non-nullable, using primitive types, or setting "
                                + "@UK(nullsDistinct = false) if the database constraint prevents duplicate NULLs. "
                                + "Suppress with @SuppressWarnings(\"" + NULLABLE_UNIQUE_KEY + "\") where the design is "
                                + "intended.",
                                enclosed);
                    }
                    builder.append("        this.").append(fieldName).append(" = new ").append(childMetamodel)
                            .append("<>(")
                            .append("subPath, fieldBase + \"").append(fieldName).append("\", ")
                            .append(inlineFlag).append(", this, ")
                            .append(nestedGetter).append(", ").append(nullsDistinct)
                            .append(");\n");
                } else if (isUniqueForeignKey(recordElement, fieldName, inline)) {
                    boolean nullable = isNullableUniqueField(recordElement, fieldName)
                            && getNullsDistinct(recordElement, fieldName);
                    if (!nullableChain && nullable && reportsNullableKey(recordElement, enclosed)) {
                        processingEnv.getMessager().printMessage(
                                WARNING,
                                "Unique key field '" + fieldName + "' on " + recordName + " is nullable. "
                                + "Scrolling (scroll/scrollAfter/scrollBefore) will be rejected at runtime. "
                                + "Consider removing the @Nullable annotation or setting @UK(nullsDistinct = false) "
                                + "if the database constraint prevents duplicate NULLs. "
                                + "Suppress with @SuppressWarnings(\"" + NULLABLE_UNIQUE_KEY + "\") where the design is "
                                + "intended.",
                                enclosed);
                    }
                    builder.append("        this.").append(fieldName).append(" = new ").append(childMetamodel)
                            .append(".Unique<>(")
                            .append("subPath, fieldBase + \"").append(fieldName).append("\", ")
                            .append(inlineFlag).append(", this, ")
                            .append(nestedGetter).append(", ").append(nullable)
                            .append(");\n");
                } else {
                    builder.append("        this.").append(fieldName).append(" = new ").append(childMetamodel)
                            .append("<>(")
                            .append("subPath, fieldBase + \"").append(fieldName).append("\", ")
                            .append(inlineFlag).append(", this, ")
                            .append(nestedGetter)
                            .append(");\n");
                }
            } else if (isRefType(fieldType)) {
                // A reference: the reference metamodel selects the foreign key column (its getValue returns the Ref)
                // and exposes navigation-only children beyond the reference. The getter yields the Ref value directly.
                String refGetter =
                        "t -> {\n" +
                                "            " + typeName + " p = " + metaClassName + ".this.getValue(t);\n" +
                                "            return (p == null) ? null : " + accessorExpr(recordElement, "p", fieldName, fieldType) + ";\n" +
                                "        }";
                builder.append("        this.").append(fieldName).append(" = new ")
                        .append(refClassName(generatedTypeName(fieldType, names)))
                        .append("<>(")
                        .append("subPath, fieldBase + \"").append(fieldName).append("\", false, this, ")
                        .append(refGetter)
                        .append(");\n");
            } else {
                TypeMirror valueType = getDeclaredTypeElement(recordElement, fieldName);
                String valueTypeName = getValueTypeName(valueType, names);
                boolean unique = isEffectivelyUniqueField(recordElement, fieldName);
                boolean isData = implementsData(recordElement);
                // Validate: @PK, @FK, and @UK are not supported on inline record fields. Both chain variants walk
                // the same fields; only the base pass reports, so a diagnostic prints once.
                if (!nullableChain && !isData) {
                    reportInlineKeyAnnotations(enclosed);
                }
                String baseClass = leafClassName(!isData || unique);
                boolean effectivelyNullable = false;
                if (!isData) {
                    // Leaf of a compound key: report raw field nullability for runtime derivation.
                    effectivelyNullable = isNullableUniqueField(recordElement, fieldName);
                } else if (unique) {
                    boolean nullable = isNullableUniqueField(recordElement, fieldName);
                    boolean nullsDistinct = getNullsDistinct(recordElement, fieldName);
                    effectivelyNullable = nullable && nullsDistinct;
                    if (!nullableChain && effectivelyNullable && reportsNullableKey(recordElement, enclosed)) {
                        processingEnv.getMessager().printMessage(
                                WARNING,
                                "Unique key field '" + fieldName + "' on " + recordName + " is nullable. "
                                + "Scrolling (scroll/scrollAfter/scrollBefore) will be rejected at runtime. "
                                + "Consider removing the @Nullable annotation, using a primitive type, or setting @UK(nullsDistinct = false) "
                                + "if the database constraint prevents duplicate NULLs. "
                                + "Suppress with @SuppressWarnings(\"" + NULLABLE_UNIQUE_KEY + "\") where the design is "
                                + "intended.",
                                enclosed);
                    }
                }
                String ownerA = metaClassName + ".this.getValue(a)";
                String ownerB = metaClassName + ".this.getValue(b)";
                String leftValue = accessorExpr(recordElement, "ra", fieldName, valueType);
                String rightValue = accessorExpr(recordElement, "rb", fieldName, valueType);
                String sameExpr = sameComparisonExpr(leftValue, rightValue, valueType, names);
                String identicalExpr = identicalComparisonExpr(leftValue, rightValue, valueType, names);
                String accOnOwner = accessorExpr(recordElement, "r", fieldName, valueType);
                boolean inline = isInlineValue(recordElement, fieldName, fieldType);
                String constructorArgs;
                if (!isData || unique) {
                    constructorArgs = classLiteral(fieldType, names) + ", subPath, fieldBase + \"" + fieldName + "\", " + inline + ", this, true, " + effectivelyNullable;
                } else {
                    constructorArgs = classLiteral(fieldType, names) + ", subPath, fieldBase + \"" + fieldName + "\", " + inline + ", this";
                }
                builder.append("        this.").append(fieldName).append(" = new ").append(baseClass).append("<T, ")
                        .append(fieldTypeName).append(", ").append(valueTypeName).append(">(")
                        .append(constructorArgs).append(") {\n")
                        .append("            @Override public ").append(nullableReturnType(valueTypeName)).append(" getValue(T record) {\n")
                        .append("                ").append(typeName).append(" r = ").append(metaClassName).append(".this.getValue(record);\n")
                        .append("                if (r == null) return null;\n")
                        .append("                return ").append(accOnOwner).append(";\n")
                        .append("            }\n\n")
                        .append("            @Override public boolean isIdentical(T a, T b) {\n")
                        .append("                ").append(typeName).append(" ra = ").append(ownerA).append(";\n")
                        .append("                ").append(typeName).append(" rb = ").append(ownerB).append(";\n")
                        .append("                if (ra == null || rb == null) return ra == rb;\n")
                        .append("                return ").append(identicalExpr).append(";\n")
                        .append("            }\n\n")
                        .append("            @Override public boolean isSame(T a, T b) {\n")
                        .append("                ").append(typeName).append(" ra = ").append(ownerA).append(";\n")
                        .append("                ").append(typeName).append(" rb = ").append(ownerB).append(";\n")
                        .append("                if (ra == null || rb == null) return ra == rb;\n")
                        .append("                return ").append(sameExpr).append(";\n")
                        .append("            }\n")
                        .append("        };\n");
            }
        }
        appendQueryColumnInitializers(builder, recordElement, names);
        if (!builder.isEmpty()) {
            builder.setLength(builder.length() - 1);
        }
        return builder.toString();
    }

    private String buildFlattenMethod(Element recordElement, boolean isData, SourceNames names) {
        if (isData) {
            // A Data node names its own column(s): at the root it names the table, as a foreign key field it names
            // the foreign key column(s) on the referencing table. Column resolution expands it, so flatten does not
            // recurse into the referenced table.
            return "    @Override\n"
                    + "    public java.util.List<Metamodel<T, ?>> flatten() {\n"
                    + "        return " + names.expression("java.util.List") + ".<Metamodel<T, ?>>of(this);\n"
                    + "    }\n\n";
        }
        boolean hasInlineSubRecords = false;
        // Collect field entries: each is either "inline" (needs .flatten()) or "column" (add directly).
        List<String> fieldNames = new java.util.ArrayList<>();
        List<Boolean> fieldIsInline = new java.util.ArrayList<>();

        for (Element enclosed : recordElement.getEnclosedElements()) {
            TypeMirror recordComponent = getRecordComponentType(enclosed).orElse(null);
            if (recordComponent == null) continue;

            String fieldName = enclosed.getSimpleName().toString();
            TypeMirror fieldType = getTypeElement(recordElement, fieldName);
            if (fieldType == null) continue;

            if (isEmbeddedRecord(recordElement, fieldName, fieldType)) {
                boolean inline = !isDataType(recordElement, fieldName);
                fieldNames.add(fieldName);
                fieldIsInline.add(inline);
                if (inline) hasInlineSubRecords = true;
            } else {
                fieldNames.add(fieldName);
                fieldIsInline.add(false);
            }
        }

        StringBuilder builder = new StringBuilder();
        builder.append("    @Override\n");
        builder.append("    public java.util.List<Metamodel<T, ?>> flatten() {\n");

        if (!hasInlineSubRecords) {
            // Simple case: all fields are direct columns.
            builder.append("        return ").append(names.expression("java.util.List")).append(".of(");
            for (int i = 0; i < fieldNames.size(); i++) {
                if (i > 0) builder.append(", ");
                builder.append("this.").append(fieldNames.get(i));
            }
            builder.append(");\n");
        } else {
            // Complex case: some fields are nested inline records.
            builder.append("        java.util.List<Metamodel<T, ?>> result = new java.util.ArrayList<>();\n");
            for (int i = 0; i < fieldNames.size(); i++) {
                if (fieldIsInline.get(i)) {
                    builder.append("        result.addAll(this.").append(fieldNames.get(i)).append(".flatten());\n");
                } else {
                    builder.append("        result.add(this.").append(fieldNames.get(i)).append(");\n");
                }
            }
            builder.append("        return ").append(names.expression("java.util.Collections")).append(".unmodifiableList(result);\n");
        }

        builder.append("    }\n\n");
        return builder.toString();
    }

    // ---- Reference and navigation-only metamodel generation ----

    private static String refClassName(String recordName) {
        return recordName + REFERENCE_SUFFIX;
    }

    /**
     * Returns the metamodel class name for a record name. The nullable-chain variant matches the KSP output, so a
     * field reads as the same static type from Java and Kotlin. A qualified record name keeps its qualifier; the
     * variant lives in the record's package.
     */
    private static String metamodelClassName(String recordName, boolean nullableChain) {
        return recordName + (nullableChain ? "$NullableMetamodel" : METAMODEL_SUFFIX);
    }

    /** Returns the name to refer to the metamodel class of a component's type by. */
    private String metamodelReference(TypeMirror type, boolean nullableChain, SourceNames names) {
        return names.local(metamodelClassName(generatedTypeName(type, names), nullableChain));
    }

    /** Returns the class the metamodel of a value extends. */
    private static String leafClassName(boolean key) {
        return key ? "AbstractKeyMetamodel" : "AbstractMetamodel";
    }

    private static String navClassName(String recordName) {
        return recordName + "$NavigableMetamodel";
    }

    /** Returns the type a {@code Ref} refers to, or the type itself for any other type. */
    private static TypeMirror targetType(TypeMirror type) {
        return isRefType(type) ? unwrapRefType(type) : type;
    }

    private static TypeMirror unwrapRefType(TypeMirror fieldType) {
        if (fieldType instanceof DeclaredType declaredType && !declaredType.getTypeArguments().isEmpty()) {
            return declaredType.getTypeArguments().get(0);
        }
        return fieldType;
    }

    /**
     * Generates the reference metamodel for a {@code Ref<X>} foreign key target and the navigation-only metamodels for
     * the whole graph reachable beyond it.
     */
    private void generateReferenceArtifacts(Element refTarget) {
        TypeElement typeElement = asTypeElement(refTarget.asType());
        if (typeElement == null || isGeneratedElsewhere(typeElement, REFERENCE_SUFFIX)) return;
        if (generatedReferenceMetamodels.add(typeElement.getQualifiedName().toString())) {
            generateReferenceMetamodelClass(refTarget);
        }
        generateNavigableArtifacts(refTarget);
    }

    /**
     * Generates the navigation-only metamodel for a type and, transitively, for every record and reference it reaches,
     * so a path can navigate arbitrarily far beyond a reference.
     */
    private void generateNavigableArtifacts(Element element) {
        TypeElement typeElement = asTypeElement(element.asType());
        if (typeElement == null) return;
        String qualifiedName = typeElement.getQualifiedName().toString();
        if (generatedNavigableMetamodels.contains(qualifiedName)) return;
        String packageName = packageName(typeElement);
        String navigable = navClassName(generatedName(typeElement, packageName));
        if (elementUtils.getTypeElement(SourceNames.qualify(packageName, navigable)) != null) return;
        generatedNavigableMetamodels.add(qualifiedName);
        navPath.add(qualifiedName);
        try {
            generateNavigableMetamodelClass(element);
            for (NavigableMember member : navigableMembers(element)) {
                if (member.embedded() || isRefType(member.type())) {
                    TypeElement childElement = asTypeElement(targetType(member.type()));
                    if (childElement != null) generateNavigableArtifacts(childElement);
                }
            }
        } finally {
            navPath.remove(qualifiedName);
        }
    }

    /**
     * Returns whether navigating into {@code fieldType} would re-enter a type already being expanded, which would make
     * eager construction of the generated metamodels recurse forever. Such a child is emitted as a navigation leaf.
     */
    private boolean isCyclicNavChild(TypeMirror fieldType) {
        TypeElement targetElement = asTypeElement(targetType(fieldType));
        return targetElement != null && navPath.contains(targetElement.getQualifiedName().toString());
    }

    /**
     * A component that a path beyond a reference can name: a component of a record, or a getter that a sealed entity
     * declares, which its subtypes have in the table of the hierarchy.
     *
     * @param name        the name of the component.
     * @param link        the component as a Javadoc link names it.
     * @param type        the type the component is addressed as.
     * @param embedded    whether the component is an inline record or a foreign key.
     * @param data        whether the type of the component is a table, so an embedded one is a foreign key.
     * @param inlineValue whether the component is an inline record that is read as one value.
     */
    private record NavigableMember(String name, String link, TypeMirror type, boolean embedded, boolean data,
                                   boolean inlineValue) {}

    /** Returns the components of a type that a path beyond a reference to it can name. */
    private List<NavigableMember> navigableMembers(Element element) {
        List<NavigableMember> members = new ArrayList<>();
        if (isSealedEntity(element)) {
            TypeElement sealedEntity = (TypeElement) element;
            for (ExecutableElement getter : getDeclaredAbstractGetters(sealedEntity)) {
                if (isInaccessible(getter.getReturnType())) continue;
                String name = getter.getSimpleName().toString();
                TypeMirror type = addressedType(sealedEntity, getter);
                members.add(new NavigableMember(name, name + "()", type, isEmbeddedRecordGetter(sealedEntity, name, type),
                        implementsInterface(type, DATA, typeUtils), isInlineValueOnSubclass(sealedEntity, name)));
            }
            return members;
        }
        for (Element enclosed : element.getEnclosedElements()) {
            if (getRecordComponentType(enclosed).isEmpty()) continue;
            String name = enclosed.getSimpleName().toString();
            TypeMirror type = getTypeElement(element, name);
            if (type == null) continue;
            members.add(new NavigableMember(name, name, type, isEmbeddedRecord(element, name, type),
                    isDataType(element, name), isInlineValue(element, name, type)));
        }
        return members;
    }

    /** Returns whether the type is a sealed interface that is an entity: a hierarchy with a table of its own. */
    private boolean isSealedEntity(Element element) {
        return element.getKind() == ElementKind.INTERFACE
                && element.getModifiers().contains(Modifier.SEALED)
                && implementsInterface(element.asType(), ENTITY, typeUtils);
    }

    private String buildNavClassFields(Element recordElement, SourceNames names, String typeName) {
        StringBuilder builder = new StringBuilder();
        for (NavigableMember member : navigableMembers(recordElement)) {
            String fieldName = member.name();
            TypeMirror fieldType = member.type();
            String fieldTypeName = getTypeName(fieldType, names);
            builder.append("    /** Represents navigation to {@link ").append(typeName).append("#").append(member.link()).append("}. */\n");
            boolean record = member.embedded();
            boolean ref = isRefType(fieldType);
            if ((record || ref) && !isCyclicNavChild(fieldType)) {
                builder.append("    public final ").append(navClassName(generatedTypeName(fieldType, names))).append("<T> ").append(fieldName).append(";\n");
            } else {
                // Scalar column, or a cyclic navigation edge broken to a leaf.
                builder.append("    public final st.orm.AbstractNavigableMetamodel<T, ").append(fieldTypeName).append("> ").append(fieldName).append(";\n");
            }
        }
        appendQueryColumnNavFields(builder, recordElement, names, typeName);
        return builder.toString();
    }

    private String initNavClassFields(Element recordElement, SourceNames names) {
        StringBuilder builder = new StringBuilder();
        for (NavigableMember member : navigableMembers(recordElement)) {
            String fieldName = member.name();
            TypeMirror fieldType = member.type();
            String fieldTypeName = getTypeName(fieldType, names);
            boolean record = member.embedded();
            boolean ref = isRefType(fieldType);
            if ((record || ref) && !isCyclicNavChild(fieldType)) {
                boolean inline = record && !member.data();
                builder.append("        this.").append(fieldName).append(" = new ").append(navClassName(generatedTypeName(fieldType, names)))
                        .append("<>(subPath, fieldBase + \"").append(fieldName).append("\", ").append(inline ? "true" : "false").append(", this);\n");
            } else {
                // Scalar column, or a cyclic navigation edge broken to a leaf so eager construction terminates.
                builder.append("        this.").append(fieldName).append(" = new st.orm.AbstractNavigableMetamodel<T, ")
                        .append(fieldTypeName).append(">(").append(classLiteral(fieldType, names)).append(", subPath, fieldBase + \"")
                        .append(fieldName).append("\", ").append(member.inlineValue()).append(", this) {};\n");
            }
        }
        appendQueryColumnNavInitializers(builder, recordElement, names);
        if (!builder.isEmpty()) builder.setLength(builder.length() - 1);
        return builder.toString();
    }

    private void generateNavigableMetamodelClass(Element recordElement) {
        TypeElement typeElement = (TypeElement) recordElement;
        String packageName = packageName(typeElement);
        String metaClassName = navClassName(generatedName(typeElement, packageName));
        SourceNames names = sourceNames(typeElement);
        String typeName = names.type(typeElement);
        String navFields = buildNavClassFields(recordElement, names, typeName);
        String initFields = initNavClassFields(recordElement, names);
        String content =
                names.header("st.orm.Navigable", "st.orm.AbstractNavigableMetamodel", GENERATED) +
                        "/**\n * Navigation-only metamodel for " + typeName + ", used to navigate beyond a reference boundary.\n *\n" +
                        " * @param <T> the record type of the root table of the entity graph.\n */\n" +
                        "@Generated(\"" + getClass().getName() + "\")\n" +
                        "public final class " + metaClassName + "<T extends st.orm.Data> extends AbstractNavigableMetamodel<T, " + typeName + "> {\n\n" +
                        navFields + "\n" +
                        "    public " + metaClassName + "(String field, Navigable<T, ?> parent) {\n" +
                        "        this(\"\", field, false, parent);\n" +
                        "    }\n\n" +
                        "    public " + metaClassName + "(String path, String field, boolean inline, Navigable<T, ?> parent) {\n" +
                        "        super(" + typeName + ".class, path, field, inline, parent);\n" +
                        "        String subPath = inline ? path : field.isEmpty() ? path : path.isEmpty() ? field : path + \".\" + field;\n" +
                        "        String fieldBase = inline ? (field.isEmpty() ? \"\" : field + \".\") : \"\";\n\n" +
                        initFields + "\n" +
                        "    }\n" +
                        "}\n";
        writeSourceFile(packageName, metaClassName, typeElement, content);
    }

    private void generateReferenceMetamodelClass(Element recordElement) {
        TypeElement typeElement = (TypeElement) recordElement;
        String packageName = packageName(typeElement);
        String metaClassName = refClassName(generatedName(typeElement, packageName));
        SourceNames names = sourceNames(typeElement);
        String typeName = names.type(typeElement);
        String getter = names.member("getter");
        String navFields = buildNavClassFields(recordElement, names, typeName);
        String initFields = initNavClassFields(recordElement, names);
        String refType = "st.orm.Ref<" + typeName + ">";
        String content =
                names.header(METAMODEL, ABSTRACT_METAMODEL, GENERATED) +
                        "/**\n * Reference metamodel for " + typeName + ": selects the foreign key column and navigates beyond the reference.\n *\n" +
                        " * @param <T> the record type of the root table of the entity graph.\n */\n" +
                        "@Generated(\"" + getClass().getName() + "\")\n" +
                        "public final class " + metaClassName + "<T extends st.orm.Data> extends AbstractMetamodel<T, " + typeName + ", " + refType + "> {\n\n" +
                        navFields + "\n" +
                        "    private final java.util.function.Function<T, " + refType + "> " + getter + ";\n\n" +
                        "    /**\n     * Returns the reference the record holds, or {@code null} when the foreign key is null.\n     */\n" +
                        "    @Override\n    public " + nullableReturnType(refType) + " getValue(T record) {\n        return " + getter + ".apply(record);\n    }\n\n" +
                        "    @Override\n    public boolean isIdentical(T a, T b) {\n        return " + getter + ".apply(a) == " + getter + ".apply(b);\n    }\n\n" +
                        "    @Override\n    public boolean isSame(T a, T b) {\n        return " + names.expression("java.util.Objects") + ".equals(" + getter + ".apply(a), " + getter + ".apply(b));\n    }\n\n" +
                        "    public " + metaClassName + "(String path, String field, boolean inline, Metamodel<T, ?> parent, java.util.function.Function<T, " + refType + "> getter) {\n" +
                        "        super(" + typeName + ".class, path, field, inline, parent);\n" +
                        "        this." + getter + " = getter;\n" +
                        "        String subPath = inline ? path : field.isEmpty() ? path : path.isEmpty() ? field : path + \".\" + field;\n" +
                        "        String fieldBase = inline ? (field.isEmpty() ? \"\" : field + \".\") : \"\";\n\n" +
                        initFields + "\n" +
                        "    }\n" +
                        "}\n";
        writeSourceFile(packageName, metaClassName, typeElement, content);
    }

    private void writeSourceFile(String packageName, String className, TypeElement originating, String content) {
        if (isNameTaken(packageName, className, originating)) return;
        try {
            JavaFileObject fileObject = processingEnv.getFiler()
                    .createSourceFile(SourceNames.qualify(packageName, className), originating);
            try (Writer writer = fileObject.openWriter()) {
                writer.write(content);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to write " + className, e);
        }
    }

    /**
     * Returns whether a type of the model has the name of a class that is generated for another type, which is an error:
     * a member type of that type, as in {@code Pet.RefMetamodel}, or a type of this compilation that is named
     * {@code Pet_}.
     */
    private boolean isNameTaken(String packageName, String className, TypeElement type) {
        String qualifiedName = SourceNames.qualify(packageName, className);
        TypeElement declaredType = elementUtils.getTypeElement(qualifiedName);
        Stream<TypeElement> candidates = Stream.concat(
                Stream.ofNullable(declaredType).filter(this::isCompiled),
                ElementFilter.typesIn(type.getEnclosedElements()).stream()
                        .filter(member -> elementUtils.getBinaryName(member).contentEquals(qualifiedName)));
        TypeElement taken = candidates.findFirst().orElse(null);
        if (taken == null) return false;
        processingEnv.getMessager().printMessage(ERROR,
                "%1$s has the name of a class that is generated for %2$s: %3$s. Rename %1$s."
                        .formatted(recordReference(taken, packageName), recordReference(type, packageName), qualifiedName),
                isCompiled(taken) ? taken : type);
        return true;
    }

    /**
     * Renders the body of the root metamodel's isSame: reads both roots through the getter, treats a null
     * root as equal only to another null, and applies the given comparison to the non-null pair.
     */
    private static String rootIsSameBody(String typeName, String comparison, SourceNames names) {
        String getter = names.member("getter");
        return typeName + " ra = " + getter + ".apply(a);\n" +
                "        " + typeName + " rb = " + getter + ".apply(b);\n" +
                "        if (ra == null || rb == null) return ra == rb;\n" +
                "        return " + comparison + ";";
    }

    /**
     * Reports the key annotations that are not supported on inline record fields: @PK, @FK and @UK apply to
     * top-level entity fields only.
     */
    private void reportInlineKeyAnnotations(Element enclosed) {
        if (hasAnnotationOrMeta(enclosed, PRIMARY_KEY)) {
            processingEnv.getMessager().printMessage(ERROR,
                    "@PK is not supported on inline record fields. "
                    + "Primary keys are only supported on top-level entity fields.",
                    enclosed);
        }
        if (hasAnnotationOrMeta(enclosed, FOREIGN_KEY)) {
            processingEnv.getMessager().printMessage(ERROR,
                    "@FK is not supported on inline record fields. "
                    + "Foreign keys are only supported on top-level entity fields.",
                    enclosed);
        }
        if (hasAnnotationOrMeta(enclosed, UNIQUE_KEY)) {
            processingEnv.getMessager().printMessage(ERROR,
                    "@UK is not supported on inline record fields. "
                    + "Unique keys are only supported on top-level entity fields.",
                    enclosed);
        }
    }

    private void generateMetamodelClass(Element recordElement, boolean nullableChain) {
        TypeElement typeElement = (TypeElement) recordElement;
        String packageName = packageName(typeElement);
        String metaClassName = metamodelClassName(generatedName(typeElement, packageName), nullableChain);
        SourceNames names = sourceNames(typeElement);
        String typeName = names.type(typeElement);
        boolean isData = implementsData(recordElement);

        // Root isSame: compare by PK if present, else compare by value, but guard for null root record.
        Optional<String> pkNameOpt = findPrimaryKeyFieldName(recordElement);
        String rootIsSameBody = null;
        if (pkNameOpt.isPresent()) {
            String pkName = pkNameOpt.get();
            TypeMirror pkType = getTypeElement(recordElement, pkName);
            if (pkType == null) {
                if (!nullableChain) {
                    processingEnv.getMessager().printMessage(ERROR,
                            "Found @PK on '" + pkName + "' but could not resolve its type on "
                                    + recordReference(typeElement, packageName));
                }
            } else {
                String left = accessorExpr(recordElement, "ra", pkName, pkType);
                String right = accessorExpr(recordElement, "rb", pkName, pkType);
                rootIsSameBody = rootIsSameBody(typeName, sameComparisonExpr(left, right, pkType, names), names);
            }
        }
        if (rootIsSameBody == null) {
            rootIsSameBody = rootIsSameBody(typeName, names.expression("java.util.Objects") + ".equals(ra, rb)", names);
        }

        String classFields = buildClassFields(recordElement, names, typeName, nullableChain);
        String initFields = initClassFields(recordElement, names, typeName, metaClassName, nullableChain);
        String flattenMethod = buildFlattenMethod(recordElement, isData, names);

        String isNullableOverride = "";
        if (!isData) {
            isNullableOverride =
                    "    @Override\n" +
                    "    @SuppressWarnings(\"rawtypes\")\n" +
                    "    public boolean isNullable() {\n" +
                    "        if (!super.isNullable()) return false;\n" +
                    "        for (var leaf : flatten()) {\n" +
                    "            if (leaf instanceof Metamodel.Key key && key.isNullable()) return true;\n" +
                    "        }\n" +
                    "        return false;\n" +
                    "    }\n\n";
        }

        writeSourceFile(packageName, metaClassName, typeElement,
                renderMetamodelClassSource(names, typeName, metaClassName, isData, nullableChain,
                        rootIsSameBody, classFields, initFields, flattenMethod, isNullableOverride));
    }

    /**
     * Renders a metamodel class: the shared shell around the pieces the record and sealed-interface
     * generators derive differently (fields, initializers, the root isSame body, the flatten method and the
     * optional isNullable override).
     */
    private String renderMetamodelClassSource(SourceNames names,
                                              String typeName,
                                              String metaClassName,
                                              boolean isData,
                                              boolean nullableChain,
                                              String rootIsSameBody,
                                              String classFields,
                                              String initFields,
                                              String flattenMethod,
                                              String isNullableOverride) {
        String getter = names.member("getter");
        String header =
                names.header(METAMODEL, ABSTRACT_METAMODEL, ABSTRACT_KEY_METAMODEL, GENERATED) +
                        "/**\n" +
                        (nullableChain
                                ? " * Nullable-chain metamodel implementation for " + typeName
                                        + ": a parent in the graph can be null, so every value read through it can be.\n"
                                : " * Metamodel implementation for " + typeName + ".\n") +
                        " *\n" +
                        " * @param <T> the record type of the root table of the entity graph.\n" +
                        " */\n" +
                        "@Generated(\"" + getClass().getName() + "\")\n" +
                        "public " + (isData ? "" : "final ") + "class " + metaClassName + "<T extends st.orm.Data> extends " + leafClassName(!isData) + "<T, " + typeName + ", " + typeName + "> {\n\n";
        String body =
                classFields + "\n" +
                        "    private final java.util.function.Function<T, " + typeName + "> " + getter + ";\n\n" +
                        "    @Override\n" +
                        "    public " + nullableReturnType(typeName) + " getValue(T record) {\n" +
                        "        return " + getter + ".apply(record);\n" +
                        "    }\n\n" +
                        "    @Override\n" +
                        "    public boolean isIdentical(T a, T b) {\n" +
                        "        " + typeName + " ra = " + getter + ".apply(a);\n" +
                        "        " + typeName + " rb = " + getter + ".apply(b);\n" +
                        "        return ra == rb;\n" +
                        "    }\n\n" +
                        "    @Override\n" +
                        "    public boolean isSame(T a, T b) {\n" +
                        "        " + rootIsSameBody + "\n" +
                        "    }\n\n" +
                        flattenMethod +
                        isNullableOverride;
        String constructors;
        if (isData) {
            constructors =
                    "    public " + metaClassName + "() {\n" +
                            "        this(\"\", \"\", false, (Metamodel<T, ?>) " + names.expression(METAMODEL) + ".root(" + typeName + ".class), " +
                            "t -> (" + typeName + ") t);\n" +
                            "    }\n\n" +
                            "    public " + metaClassName + "(String field, Metamodel<T, ?> parent) {\n" +
                            "        this(\"\", field, false, parent, t -> (" + typeName + ") t);\n" +
                            "    }\n\n" +
                            "    public " + metaClassName + "(String path, String field, Metamodel<T, ?> parent) {\n" +
                            "        this(path, field, false, parent, t -> (" + typeName + ") t);\n" +
                            "    }\n\n" +
                            "    public " + metaClassName + "(String path, String field, Metamodel<T, ?> parent, " +
                            "java.util.function.Function<T, " + typeName + "> getter) {\n" +
                            "        this(path, field, false, parent, getter);\n" +
                            "    }\n\n" +
                            "    public " + metaClassName + "(String path, String field, boolean inline, Metamodel<T, ?> parent) {\n" +
                            "        this(path, field, inline, parent, t -> (" + typeName + ") t);\n" +
                            "    }\n\n";
        } else {
            constructors =
                    "    public " + metaClassName + "(String path, String field, Metamodel<T, ?> parent, " +
                            "java.util.function.Function<T, " + typeName + "> getter) {\n" +
                            "        this(path, field, false, parent, getter);\n" +
                            "    }\n\n";
        }
        String fullCtor;
        if (isData) {
            fullCtor =
                    "    public " + metaClassName + "(String path, String field, boolean inline, Metamodel<T, ?> parent, " +
                            "java.util.function.Function<T, " + typeName + "> getter) {\n" +
                            "        super(" + typeName + ".class, path, field, inline, parent);\n" +
                            "        this." + getter + " = getter;\n\n" +
                            "        String subPath = inline ? path : field.isEmpty() ? path : path.isEmpty() ? field : " +
                            "path + \".\" + field;\n" +
                            "        String fieldBase = inline ? (field.isEmpty() ? \"\" : field + \".\") : \"\";\n\n" +
                            initFields + "\n" +
                            "    }\n";
        } else {
            fullCtor =
                    "    public " + metaClassName + "(String path, String field, boolean inline, Metamodel<T, ?> parent, " +
                            "java.util.function.Function<T, " + typeName + "> getter, boolean nullable) {\n" +
                            "        super(" + typeName + ".class, path, field, inline, parent, !inline && !field.isEmpty(), nullable);\n" +
                            "        this." + getter + " = getter;\n\n" +
                            "        String subPath = inline ? path : field.isEmpty() ? path : path.isEmpty() ? field : " +
                            "path + \".\" + field;\n" +
                            "        String fieldBase = inline ? (field.isEmpty() ? \"\" : field + \".\") : \"\";\n\n" +
                            initFields + "\n" +
                            "    }\n\n" +
                            "    public " + metaClassName + "(String path, String field, boolean inline, Metamodel<T, ?> parent, " +
                            "java.util.function.Function<T, " + typeName + "> getter) {\n" +
                            "        this(path, field, inline, parent, getter, false);\n" +
                            "    }\n";
        }
        String staticInstance = "";
        if (isData && !nullableChain) {
            String instance = names.member("INSTANCE");
            staticInstance =
                    "\n    @SuppressWarnings(\"rawtypes\")\n" +
                    "    private static final " + metaClassName + " " + instance + " = new " + metaClassName + "();\n\n" +
                    "    @SuppressWarnings(\"unchecked\")\n" +
                    "    public static <T extends st.orm.Data> " + metaClassName + "<T> instance() {\n" +
                    "        return " + instance + ";\n" +
                    "    }\n";
        }
        String uniqueClass = "";
        if (isData) {
            // A unique foreign key to this type navigates like any foreign key and is a key as well, so it can be
            // passed where a key is expected, such as findBy and scroll. A foreign key that is not unique keeps the
            // class above, which is not a key.
            String nullable = names.member("nullable");
            uniqueClass =
                    "\n    /**\n" +
                    "     * A unique foreign key to {@link " + typeName + "}: navigates like a foreign key and is a key.\n" +
                    "     *\n" +
                    "     * @param <T> the record type of the root table of the entity graph.\n" +
                    "     */\n" +
                    "    public static final class Unique<T extends st.orm.Data> extends " + metaClassName + "<T>\n" +
                    "            implements Metamodel.Key<T, " + typeName + "> {\n\n" +
                    "        private final boolean " + nullable + ";\n\n" +
                    "        public Unique(String path, String field, boolean inline, Metamodel<T, ?> parent, " +
                    "java.util.function.Function<T, " + typeName + "> getter, boolean nullable) {\n" +
                    "            super(path, field, inline, parent, getter);\n" +
                    "            this." + nullable + " = nullable;\n" +
                    "        }\n\n" +
                    "        @Override\n" +
                    "        public boolean isNullable() {\n" +
                    "            return " + nullable + ";\n" +
                    "        }\n" +
                    "    }\n";
        }
        return header + body + constructors + fullCtor + staticInstance + uniqueClass + "}\n";
    }

    // ---- Sealed interface support ----

    private static List<ExecutableElement> getDeclaredAbstractGetters(TypeElement sealedInterface) {
        return sealedInterface.getEnclosedElements().stream()
                .filter(e -> e.getKind() == ElementKind.METHOD)
                .map(e -> (ExecutableElement) e)
                .filter(m -> m.getModifiers().contains(Modifier.ABSTRACT))
                .filter(m -> m.getParameters().isEmpty())
                .filter(m -> m.getReturnType().getKind() != TypeKind.VOID)
                .toList();
    }

    @Nullable
    private TypeElement getFirstPermittedRecord(TypeElement sealedInterface) {
        for (TypeMirror permitted : sealedInterface.getPermittedSubclasses()) {
            TypeElement sub = asTypeElement(permitted);
            if (sub != null && isRecord(sub)) {
                return sub;
            }
        }
        return null;
    }

    private boolean isPrimaryKeyOnSubclass(TypeElement sealedInterface, String fieldName) {
        TypeElement firstRecord = getFirstPermittedRecord(sealedInterface);
        return firstRecord != null && isPrimaryKeyField(firstRecord, fieldName);
    }

    /**
     * Returns {@code true} if the field should be treated as a unique key for metamodel generation purposes.
     */
    private static boolean isEffectivelyUniqueField(Element recordElement, String fieldName) {
        return isUniqueField(recordElement, fieldName);
    }

    private boolean isEffectivelyUniqueFieldOnSubclass(TypeElement sealedInterface, String fieldName) {
        TypeElement firstRecord = getFirstPermittedRecord(sealedInterface);
        return firstRecord != null && isEffectivelyUniqueField(firstRecord, fieldName);
    }

    private boolean getNullsDistinctOnSubclass(TypeElement sealedInterface, String fieldName) {
        TypeElement firstRecord = getFirstPermittedRecord(sealedInterface);
        return firstRecord != null ? getNullsDistinct(firstRecord, fieldName) : true;
    }

    private boolean isNullableOnSubclass(TypeElement sealedInterface, String fieldName) {
        TypeElement firstRecord = getFirstPermittedRecord(sealedInterface);
        return firstRecord != null && isNullableUniqueField(firstRecord, fieldName);
    }

    /**
     * Returns whether the getter carries any of the given annotations, checking both the method and the return
     * type use (JSpecify annotations annotate the type rather than the declaration).
     */
    private static boolean hasAnyReturnAnnotation(ExecutableElement getter, Set<String> names) {
        for (AnnotationMirror am : getter.getAnnotationMirrors()) {
            if (names.contains(am.getAnnotationType().toString())) {
                return true;
            }
        }
        for (AnnotationMirror am : getter.getReturnType().getAnnotationMirrors()) {
            if (names.contains(am.getAnnotationType().toString())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns the derived nullability of a sealed interface getter, matching the runtime contract: primitives are
     * never null, explicit annotations win (nullable before non-null), and unannotated getters are non-null unless
     * a {@code @NullUnmarked} scope applies.
     */
    private static boolean isNullableGetter(ExecutableElement getter) {
        if (isPrimitiveReturn(getter.getReturnType())) return false;
        if (hasAnyReturnAnnotation(getter, NULLABLE_ANNOTATIONS)) return true;
        if (hasAnyReturnAnnotation(getter, NONNULL_ANNOTATIONS)) return false;
        return isNullUnmarkedScope(getter);
    }

    private void generateSealedMetamodelArtifacts(TypeElement sealedInterface,
                                                   List<ExecutableElement> declaredGetters) {
        String qn = sealedInterface.getQualifiedName().toString();
        boolean isData = implementsData(sealedInterface);

        if (generatedMetamodelClasses.add(qn)) {
            generateSealedMetamodelClass(sealedInterface, declaredGetters, false);
            generateSealedMetamodelClass(sealedInterface, declaredGetters, true);
        }

        if (isData && generatedMetamodelInterfaces.add(qn)) {
            generateSealedMetamodelInterface(sealedInterface, declaredGetters);
        }
    }

    private void generateSealedMetamodelInterface(TypeElement sealedInterface,
                                                   List<ExecutableElement> declaredGetters) {
        SourceNames names = metamodelFileNames(topLevelType(sealedInterface));
        String typeName = names.type(sealedInterface);

        StringBuilder fields = new StringBuilder();
        String modelRef = instanceReference(sealedInterface, names);
        for (ExecutableElement getter : declaredGetters) {
            String fieldName = getter.getSimpleName().toString();
            TypeMirror fieldType = addressedType(sealedInterface, getter);
            String fieldTypeName = getTypeName(fieldType, names);

            if (isEmbeddedRecordGetter(sealedInterface, fieldName, fieldType)) {
                TypeElement nestedTypeEl = asTypeElement(fieldType);
                if (nestedTypeEl != null) {
                    generateMetamodelArtifacts(nestedTypeEl);
                }
                fields.append("    /** Represents the {@link ").append(typeName).append("#").append(fieldName)
                        .append("()} record. */\n");
                fields.append("    ").append(metamodelReference(fieldType, isNullableGetter(getter), names))
                        .append(isUniqueForeignKeyOnSubclass(sealedInterface, fieldName, fieldType) ? ".Unique" : "")
                        .append("<").append(typeName).append("> ")
                        .append(fieldName).append(" = ").append(modelRef).append(".")
                        .append(fieldName).append(";\n");
            } else {
                String valueTypeName = getValueTypeName(getter.getReturnType(), names);
                boolean unique = isEffectivelyUniqueFieldOnSubclass(sealedInterface, fieldName);
                String baseClass = leafClassName(unique);
                fields.append("    /** Represents the {@link ").append(typeName).append("#").append(fieldName)
                        .append("()} field. */\n");
                fields.append("    ").append(baseClass).append("<").append(typeName).append(", ").append(fieldTypeName)
                        .append(", ").append(valueTypeName).append("> ")
                        .append(fieldName).append(" = ").append(modelRef).append(".")
                        .append(fieldName).append(";\n");
            }
        }
        if (!fields.isEmpty()) {
            fields.setLength(fields.length() - 1);
        }

        writeMetamodelInterface(typeName, fields.toString(), sealedInterface);
    }

    private void generateSealedMetamodelClass(TypeElement sealedInterface,
                                               List<ExecutableElement> declaredGetters,
                                               boolean nullableChain) {
        String packageName = packageName(sealedInterface);
        String metaClassName = metamodelClassName(generatedName(sealedInterface, packageName), nullableChain);
        SourceNames names = sourceNames(sealedInterface);
        String typeName = names.type(sealedInterface);

        // Find PK via subclass.
        String pkName = null;
        TypeMirror pkType = null;
        for (ExecutableElement getter : declaredGetters) {
            String fieldName = getter.getSimpleName().toString();
            if (isPrimaryKeyOnSubclass(sealedInterface, fieldName)) {
                pkName = fieldName;
                pkType = getter.getReturnType();
                break;
            }
        }

        String rootIsSameBody;
        if (pkName != null && pkType != null) {
            String left = "ra." + pkName + "()";
            String right = "rb." + pkName + "()";
            rootIsSameBody = rootIsSameBody(typeName, sameComparisonExpr(left, right, pkType, names), names);
        } else {
            rootIsSameBody = rootIsSameBody(typeName, names.expression("java.util.Objects") + ".equals(ra, rb)", names);
        }

        // Build class fields.
        StringBuilder classFields = new StringBuilder();
        for (ExecutableElement getter : declaredGetters) {
            String fieldName = getter.getSimpleName().toString();
            TypeMirror fieldType = addressedType(sealedInterface, getter);
            String fieldTypeName = getTypeName(fieldType, names);

            if (isEmbeddedRecordGetter(sealedInterface, fieldName, fieldType)) {
                boolean inline = !implementsInterface(fieldType, DATA, typeUtils);
                boolean childNullableChain = nullableChain || isNullableGetter(getter);
                classFields.append("    /** Represents the ").append(inline ? "inline " : "")
                        .append("{@link ").append(typeName).append("#").append(fieldName).append("()} ")
                        .append(inline ? "record." : "foreign key.").append(" */\n");
                classFields.append("    public final ").append(metamodelReference(fieldType, childNullableChain, names))
                        .append(isUniqueForeignKeyOnSubclass(sealedInterface, fieldName, fieldType) ? ".Unique" : "")
                        .append("<T> ").append(fieldName)
                        .append(";\n");
            } else {
                String valueTypeName = getValueTypeName(getter.getReturnType(), names);
                boolean unique = isEffectivelyUniqueFieldOnSubclass(sealedInterface, fieldName);
                String baseClass = leafClassName(unique);
                classFields.append("    /** Represents the {@link ").append(typeName).append("#").append(fieldName)
                        .append("()} field. */\n");
                classFields.append("    public final ").append(baseClass).append("<T, ").append(fieldTypeName).append(", ")
                        .append(valueTypeName).append("> ").append(fieldName).append(";\n");
            }
        }

        // Build field initializations.
        StringBuilder initFields = new StringBuilder();
        for (ExecutableElement getter : declaredGetters) {
            String fieldName = getter.getSimpleName().toString();
            TypeMirror fieldType = addressedType(sealedInterface, getter);
            String fieldTypeName = getTypeName(fieldType, names);

            if (isEmbeddedRecordGetter(sealedInterface, fieldName, fieldType)) {
                boolean inline = !implementsInterface(fieldType, DATA, typeUtils);
                boolean childNullableChain = nullableChain || isNullableGetter(getter);
                String childMetamodel = metamodelReference(fieldType, childNullableChain, names);
                String inlineFlag = inline ? "true" : "false";
                String nestedGetter =
                        "t -> {\n" +
                                "            " + typeName + " p = " + metaClassName + ".this.getValue(t);\n" +
                                "            return (p == null) ? null : p." + fieldName + "();\n" +
                                "        }";
                if (inline && isEffectivelyUniqueFieldOnSubclass(sealedInterface, fieldName)) {
                    boolean nullsDistinct = getNullsDistinctOnSubclass(sealedInterface, fieldName);
                    initFields.append("        this.").append(fieldName).append(" = new ").append(childMetamodel)
                            .append("<>(")
                            .append("subPath, fieldBase + \"").append(fieldName).append("\", ")
                            .append(inlineFlag).append(", this, ")
                            .append(nestedGetter).append(", ").append(nullsDistinct)
                            .append(");\n");
                } else if (isUniqueForeignKeyOnSubclass(sealedInterface, fieldName, fieldType)) {
                    boolean nullable = isNullableOnSubclass(sealedInterface, fieldName)
                            && getNullsDistinctOnSubclass(sealedInterface, fieldName);
                    initFields.append("        this.").append(fieldName).append(" = new ").append(childMetamodel)
                            .append(".Unique<>(")
                            .append("subPath, fieldBase + \"").append(fieldName).append("\", ")
                            .append(inlineFlag).append(", this, ")
                            .append(nestedGetter).append(", ").append(nullable)
                            .append(");\n");
                } else {
                    initFields.append("        this.").append(fieldName).append(" = new ").append(childMetamodel)
                            .append("<>(")
                            .append("subPath, fieldBase + \"").append(fieldName).append("\", ")
                            .append(inlineFlag).append(", this, ")
                            .append(nestedGetter)
                            .append(");\n");
                }
            } else {
                TypeMirror valueType = getter.getReturnType();
                String valueTypeName = getValueTypeName(valueType, names);
                boolean unique = isEffectivelyUniqueFieldOnSubclass(sealedInterface, fieldName);
                String baseClass = leafClassName(unique);
                String accessExpr = "r." + fieldName + "()";
                String leftValue = "ra." + fieldName + "()";
                String rightValue = "rb." + fieldName + "()";
                String sameExpr = sameComparisonExpr(leftValue, rightValue, valueType, names);
                String identicalExpr = identicalComparisonExpr(leftValue, rightValue, valueType, names);
                boolean inline = isInlineValueOnSubclass(sealedInterface, fieldName);
                String constructorArgs;
                if (unique) {
                    boolean nullable = isNullableOnSubclass(sealedInterface, fieldName);
                    boolean nullsDistinct = getNullsDistinctOnSubclass(sealedInterface, fieldName);
                    boolean effectivelyNullable = nullable && nullsDistinct;
                    constructorArgs = classLiteral(fieldType, names) + ", subPath, fieldBase + \"" + fieldName + "\", " + inline + ", this, true, " + effectivelyNullable;
                } else {
                    constructorArgs = classLiteral(fieldType, names) + ", subPath, fieldBase + \"" + fieldName + "\", " + inline + ", this";
                }
                initFields.append("        this.").append(fieldName).append(" = new ").append(baseClass).append("<T, ")
                        .append(fieldTypeName).append(", ").append(valueTypeName).append(">(")
                        .append(constructorArgs).append(") {\n")
                        .append("            @Override public ").append(nullableReturnType(valueTypeName)).append(" getValue(T record) {\n")
                        .append("                ").append(typeName).append(" r = ").append(metaClassName).append(".this.getValue(record);\n")
                        .append("                if (r == null) return null;\n")
                        .append("                return ").append(accessExpr).append(";\n")
                        .append("            }\n\n")
                        .append("            @Override public boolean isIdentical(T a, T b) {\n")
                        .append("                ").append(typeName).append(" ra = ").append(metaClassName).append(".this.getValue(a);\n")
                        .append("                ").append(typeName).append(" rb = ").append(metaClassName).append(".this.getValue(b);\n")
                        .append("                if (ra == null || rb == null) return ra == rb;\n")
                        .append("                return ").append(identicalExpr).append(";\n")
                        .append("            }\n\n")
                        .append("            @Override public boolean isSame(T a, T b) {\n")
                        .append("                ").append(typeName).append(" ra = ").append(metaClassName).append(".this.getValue(a);\n")
                        .append("                ").append(typeName).append(" rb = ").append(metaClassName).append(".this.getValue(b);\n")
                        .append("                if (ra == null || rb == null) return ra == rb;\n")
                        .append("                return ").append(sameExpr).append(";\n")
                        .append("            }\n")
                        .append("        };\n");
            }
        }
        if (!initFields.isEmpty()) {
            initFields.setLength(initFields.length() - 1);
        }

        // Assemble the class.
        writeSourceFile(packageName, metaClassName, sealedInterface,
                renderMetamodelClassSource(names, typeName, metaClassName, true, nullableChain, rootIsSameBody,
                        classFields.toString(), initFields.toString(), buildFlattenMethod(sealedInterface, true, names), ""));
    }

    /**
     * Returns whether a nullable unique key is reported on a component. A projection that leaves the key to its source
     * leaves the warning about it there as well.
     */
    private static boolean reportsNullableKey(Element recordElement, Element component) {
        return declaresKey(recordElement, component.getSimpleName().toString(), UNIQUE_KEY)
                && !isSuppressed(component, NULLABLE_UNIQUE_KEY);
    }

    /**
     * Returns whether {@code @SuppressWarnings} carries the given key on the element or an enclosing declaration. A
     * record component's annotation is read from its accessor, where javac places it.
     */
    private static boolean isSuppressed(Element element, String key) {
        for (Element current = element; current != null; current = current.getEnclosingElement()) {
            if (suppresses(current, key)) {
                return true;
            }
            if (current instanceof RecordComponentElement component && component.getAccessor() != null
                    && suppresses(component.getAccessor(), key)) {
                return true;
            }
        }
        return false;
    }

    private static boolean suppresses(Element element, String key) {
        SuppressWarnings suppressWarnings = element.getAnnotation(SuppressWarnings.class);
        return suppressWarnings != null && List.of(suppressWarnings.value()).contains(key);
    }
}
