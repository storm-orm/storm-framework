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

import static java.util.Locale.ROOT;
import static java.util.stream.Collectors.joining;

import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.Elements;

/**
 * The names one generated source file uses for types and for its own private members.
 *
 * <p>The types and components of a model can have any name, also one the generated code uses itself. A type of the model
 * can be named like a type the file imports, or like a type that is nested in the metamodel types its classes extend.
 * The file holds a field for each component, and a field hides a type or a package of the same name where a static method
 * is called. This class returns the simple name where that name means the same in every place of the file, and
 * another one where it does not.</p>
 */
final class SourceNames {

    /** The types whose static methods the generated code calls. */
    private static final List<String> CALLED_TYPES = List.of("java.lang.Double", "java.lang.Float", "java.util.Arrays",
            "java.util.Collections", "java.util.List", "java.util.Objects", "st.orm.Metamodel", "st.orm.Ref");

    /** The simple names of the default imports, the types of {@code java.lang}, the generated code uses. */
    static final Set<String> DEFAULT_TYPES = Set.of("Class", "Object", "Override", "String", "SuppressWarnings",
            "UnsupportedOperationException");

    /** The other simple names that have a meaning of their own in a generated file: a type of the model is written in full. */
    private static final Set<String> TAKEN_NAMES = Set.of("T", "Builder", "Unique", "Key", "KeyDelegate", "Outer",
            "AbstractKeyMetamodel", "AbstractMetamodel", "AbstractNavigableMetamodel", "Generated", "Navigable");

    private final Elements elements;
    private final String packageName;
    private final String className;
    private final Set<String> fieldNames;
    private final Set<String> declaredNames;

    /**
     * Creates the names of a source file.
     *
     * @param elements the types that are known.
     * @param packageName the package of the file, empty for the unnamed package.
     * @param className the simple name of the class the file declares.
     * @param fieldNames the names of the components and query columns the file holds a field for.
     * @param declaredNames the names among {@link #DEFAULT_TYPES} that the package of the file declares a type for itself.
     */
    SourceNames(Elements elements, String packageName, String className, Set<String> fieldNames,
                Set<String> declaredNames) {
        this.elements = elements;
        this.packageName = packageName;
        this.className = className;
        this.fieldNames = fieldNames;
        this.declaredNames = declaredNames;
    }

    String packageName() {
        return packageName;
    }

    /** Returns the package declaration and the imports of the file: the given types, and the ones a clash requires. */
    String header(String... importedTypes) {
        Stream<String> calledTypes = CALLED_TYPES.stream().filter(this::isPackageHidden);
        Stream<String> declaredTypes = declaredNames.stream().map(name -> "java.lang." + name).sorted();
        String imports = Stream.of(Stream.of(importedTypes), calledTypes, declaredTypes)
                .flatMap(Function.identity())
                .distinct()
                .filter(type -> !isDeclared(type))
                .map(type -> "import " + type + ";\n")
                .collect(joining());
        return (packageName.isEmpty() ? "" : "package " + packageName + ";\n\n") + imports + "\n";
    }

    /** Returns the name of a type the file imports, which is its full name where the file declares a type of that name. */
    String imported(String qualifiedName) {
        return isDeclared(qualifiedName) ? qualifiedName : simpleName(qualifiedName);
    }

    /** Returns the name of a library type in an expression: to call its static methods. */
    String expression(String qualifiedName) {
        return isPackageHidden(qualifiedName) ? simpleName(qualifiedName) : qualifiedName;
    }

    /** Returns the name of a generated type of the file's package in an expression. */
    String localExpression(String name) {
        return fieldNames.contains(name) ? qualify(name) : local(name);
    }

    /** Returns the name of a type of the file's package, given relative to it: {@code Owner} or {@code Clinic.Owner}. */
    String local(String name) {
        int dot = name.indexOf('.');
        String outermost = dot < 0 ? name : name.substring(0, dot);
        boolean taken = TAKEN_NAMES.contains(outermost)
                || DEFAULT_TYPES.contains(outermost)
                || CALLED_TYPES.stream().anyMatch(type -> simpleName(type).equals(outermost));
        return taken ? qualify(name) : name;
    }

    /** Returns the name of a type, without type arguments. */
    String type(TypeElement type) {
        String typePackage = elements.getPackageOf(type).getQualifiedName().toString();
        return typePackage.equals(packageName)
                ? local(MetamodelProcessor.recordReference(type, packageName))
                : type.getQualifiedName().toString();
    }

    /** Returns the name of a type with its type arguments, and without its annotations. */
    String type(TypeMirror type) {
        return render(type, this::type);
    }

    /** Returns the name of a type with a wildcard for each of its type arguments. */
    String wildcardType(TypeMirror type) {
        return render(type, argument -> "?");
    }

    /** Returns a name for a private member of a generated class: the given one, or a variant no component has. */
    String member(String name) {
        String member = name;
        while (fieldNames.contains(member)) {
            member += "_";
        }
        return member;
    }

    private String render(TypeMirror type, Function<TypeMirror, String> typeArgument) {
        return switch (type.getKind()) {
            case ARRAY -> render(((ArrayType) type).getComponentType(), typeArgument) + "[]";
            case DECLARED -> {
                var declaredType = (DeclaredType) type;
                String arguments = declaredType.getTypeArguments().stream().map(typeArgument).collect(joining(", "));
                yield type((TypeElement) declaredType.asElement()) + (arguments.isEmpty() ? "" : "<" + arguments + ">");
            }
            case WILDCARD -> {
                var wildcard = (WildcardType) type;
                yield wildcard.getExtendsBound() != null ? "? extends " + type(wildcard.getExtendsBound())
                        : wildcard.getSuperBound() != null ? "? super " + type(wildcard.getSuperBound())
                        : "?";
            }
            case BOOLEAN, BYTE, SHORT, INT, LONG, CHAR, FLOAT, DOUBLE -> type.getKind().name().toLowerCase(ROOT);
            default -> type.toString();
        };
    }

    /** Returns the qualified name of a type, given its name relative to its package. */
    static String qualify(String packageName, String name) {
        return packageName.isEmpty() ? name : packageName + "." + name;
    }

    private String qualify(String name) {
        return qualify(packageName, name);
    }

    private boolean isDeclared(String qualifiedName) {
        return simpleName(qualifiedName).equals(className);
    }

    private boolean isPackageHidden(String qualifiedName) {
        return fieldNames.contains(qualifiedName.substring(0, qualifiedName.indexOf('.')));
    }

    private static String simpleName(String qualifiedName) {
        return qualifiedName.substring(qualifiedName.lastIndexOf('.') + 1);
    }
}
