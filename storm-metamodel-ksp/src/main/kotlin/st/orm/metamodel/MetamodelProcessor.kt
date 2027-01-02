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
package st.orm.metamodel

import com.google.devtools.ksp.getAllSuperTypes
import com.google.devtools.ksp.getClassDeclarationByName
import com.google.devtools.ksp.getDeclaredProperties
import com.google.devtools.ksp.isAbstract
import com.google.devtools.ksp.processing.*
import com.google.devtools.ksp.symbol.*
import com.google.devtools.ksp.validate
import java.io.OutputStreamWriter

/**
 * KSP processor for generating metamodel classes and interfaces for Kotlin data classes.
 *
 * Nullable chain semantics (generated *NullableMetamodel* variants):
 * - We always generate:
 *     - ${ClassName}$Metamodel<T>          : normal (non-null root record)
 *     - ${ClassName}$NullableMetamodel<T>  : nullable chain, where all leaf getValue() values are nullable.
 * - If a parent record in the graph can be null, all metamodels “down the line” must return nullable values from getValue().
 * - In a ${Parent}$NullableMetamodel, nested record metamodel fields must be ${Child}$NullableMetamodel (including FKs).
 *
 * Root record nullability:
 * - ${ClassName}$Metamodel: getter returns non-null ${ClassName} and AbstractMetamodel V is non-null ${ClassName}.
 * - ${ClassName}$NullableMetamodel: getter returns ${ClassName}? and AbstractMetamodel V is ${ClassName}?.
 *
 * @since 1.7
 */
class MetamodelProcessor(
    private val codeGenerator: CodeGenerator,
    private val logger: KSPLogger,
) : SymbolProcessor {

    /**
     * Track classes we’ve already generated metamodel classes for.
     */
    private val processedClasses = mutableSetOf<String>()

    /**
     * Track classes we’ve already generated metamodel interfaces for.
     */
    private val processedInterfaces = mutableSetOf<String>()

    /**
     * Track classes we’ve already expanded (walked referenced data-class properties) for.
     * Prevents infinite recursion on cyclic graphs.
     */
    private val expandedReferencedTypes = mutableSetOf<String>()

    /**
     * Track types we’ve already checked for non-Ref record cycles.
     */
    private val checkedForRecordCycles = mutableSetOf<String>()

    private val checkedForValueClasses = mutableSetOf<String>()

    /**
     * Qualified names of the types on the current cycle-check walk, in walk order, so a detected cycle is reported
     * by naming its members.
     */
    private val recordCyclePath = LinkedHashSet<String>()

    /**
     * Track types we’ve already generated a reference metamodel (`<Type>$RefMetamodel`) for.
     */
    private val generatedReferenceMetamodels = mutableSetOf<String>()

    /**
     * Track types we’ve already generated a navigation-only metamodel (`<Type>$NavigableMetamodel`) for.
     * Prevents infinite recursion on cyclic reference graphs.
     */
    private val generatedNavigableMetamodels = mutableSetOf<String>()

    /**
     * Qualified names of the types currently being expanded into navigation-only metamodels. A navigation child whose
     * target type is already on this path forms a cycle (for example a self-referencing `Ref`); it is emitted as a
     * navigation leaf so eager construction of the generated metamodels terminates.
     */
    private val navPath = mutableSetOf<String>()

    /**
     * Fully qualified names of the generated instantiators with their originating files, registered as services
     * when processing finishes.
     */
    private val generatedInstantiators = mutableListOf<Pair<String, KSFile?>>()

    /**
     * The `_` metamodel declarations, keyed by the qualified name of their type. Each is rendered from its modifiers and
     * keyword, which depend on the nested types, and without its closing brace so the `_` declarations of nested types
     * can be placed inside it.
     */
    private val metamodelInterfaces = mutableMapOf<String, (String) -> String>()

    /**
     * The top-level declarations whose `_` file is yet to be written, keyed by qualified name. The `_` of a nested type
     * is declared inside the `_` of its enclosing type, so one file holds the `_` declarations of a top-level
     * declaration and of the types nested in it, and is written once all of them are rendered.
     */
    private val pendingMetamodelFiles = linkedMapOf<String, KSClassDeclaration>()

    /** The qualified names of the top-level declarations whose `_` file is written. */
    private val writtenMetamodelFiles = mutableSetOf<String>()

    /** The names of the `_` files, keyed by the qualified name of their top-level declaration. */
    private val metamodelFileNames = mutableMapOf<String, SourceNames>()

    /** The names of default imports a package declares a type for itself, by package. */
    private val declaredNames = mutableMapOf<String, Set<String>>()

    /** The names of the properties the metamodel of a class has, keyed by the qualified name of the class. */
    private val propertyNames = mutableMapOf<String, Set<String>>()

    /**
     * The valid query columns per data class, keyed by qualified name. Reading a type's query columns reports its
     * invalid declarations, so the cache makes each diagnostic print once.
     */
    private val queryColumns = mutableMapOf<String, List<QueryColumnDeclaration>>()

    /**
     * A column a data class declares through `@QueryColumn`: it gets a metamodel field but has no component.
     *
     * @property field the metamodel field name.
     * @property type the column's value type, as the annotation names it.
     * @property nullable whether the column allows null.
     */
    private data class QueryColumnDeclaration(val field: String, val type: KSType, val nullable: Boolean)

    companion object {
        /**
         * The `@Suppress` key that silences the warning for a nullable unique key, on the property or an enclosing
         * declaration.
         */
        const val NULLABLE_UNIQUE_KEY = "storm.nullable-unique-key"

        /**
         * Returns whether `@Suppress` (or `@SuppressWarnings`) carries the given key on the declaration or an
         * enclosing one.
         */
        internal fun isSuppressed(declaration: KSDeclaration, key: String): Boolean {
            // An annotation on a constructor property lands on the constructor parameter by default.
            if (declaration is KSPropertyDeclaration) {
                val parameter = (declaration.parentDeclaration as? KSClassDeclaration)?.primaryConstructor
                    ?.parameters?.firstOrNull { it.name?.asString() == declaration.simpleName.asString() }
                if (parameter != null && suppresses(parameter.annotations, key)) {
                    return true
                }
            }
            var current: KSDeclaration? = declaration
            while (current != null) {
                if (suppresses(current.annotations, key)) {
                    return true
                }
                current = current.parentDeclaration
            }
            return false
        }

        private fun suppresses(annotations: Sequence<KSAnnotation>, key: String): Boolean = annotations.any { annotation ->
            annotation.shortName.asString() in SUPPRESS_ANNOTATIONS &&
                annotation.arguments.any { argument -> key in suppressionNames(argument.value) }
        }

        private val SUPPRESS_ANNOTATIONS = setOf("Suppress", "SuppressWarnings")

        private fun suppressionNames(value: Any?): List<String> = when (value) {
            is String -> listOf(value)
            is List<*> -> value.filterIsInstance<String>()
            is Array<*> -> value.filterIsInstance<String>()
            else -> emptyList()
        }

        private const val METAMODEL_TYPE = "st.orm.MetamodelType"
        private const val GENERATE_METAMODEL = "st.orm.GenerateMetamodel"
        private const val DATA = "st.orm.Data"
        private const val ENTITY = "st.orm.Entity"
        private const val CONVERT = "st.orm.Convert"
        private const val CONVERTER = "st.orm.Converter"
        private const val DEFAULT_CONVERTER = "st.orm.DefaultConverter"
        private const val REF = "st.orm.Ref"
        private const val METAMODEL = "st.orm.Metamodel"
        private const val ABSTRACT_METAMODEL = "st.orm.AbstractMetamodel"
        private const val ABSTRACT_KEY_METAMODEL = "st.orm.AbstractKeyMetamodel"
        private const val GENERATED = "javax.annotation.processing.Generated"
        private const val FOREIGN_KEY = "st.orm.FK"
        private const val PRIMARY_KEY = "st.orm.PK"
        private const val UNIQUE_KEY = "st.orm.UK"
        private const val QUERY_COLUMN = "st.orm.QueryColumn"
        private const val QUERY_COLUMNS = "st.orm.QueryColumns"

        /**
         * Returns the `@QueryColumn` annotations on the declaration in declaration order: direct annotations (a repeated
         * annotation may be presented as several) and the ones a `@QueryColumns` container holds.
         */
        internal fun queryColumnAnnotations(classDeclaration: KSClassDeclaration): List<KSAnnotation> = classDeclaration.annotations.flatMap { annotation ->
            when (annotation.annotationType.resolve().declaration.qualifiedName?.asString()) {
                QUERY_COLUMN -> sequenceOf(annotation)
                QUERY_COLUMNS -> when (val value = annotationArgument(annotation, "value")) {
                    is List<*> -> value.asSequence().filterIsInstance<KSAnnotation>()
                    is Array<*> -> value.asSequence().filterIsInstance<KSAnnotation>()
                    else -> emptySequence()
                }
                else -> emptySequence()
            }
        }.toList()

        internal fun annotationArgument(annotation: KSAnnotation, name: String): Any? = annotation.arguments.firstOrNull { it.name?.asString() == name }?.value
            ?: annotation.defaultArguments.firstOrNull { it.name?.asString() == name }?.value

        private const val K_BOOLEAN = "kotlin.Boolean"
        private const val K_BYTE = "kotlin.Byte"
        private const val K_SHORT = "kotlin.Short"
        private const val K_INT = "kotlin.Int"
        private const val K_LONG = "kotlin.Long"
        private const val K_CHAR = "kotlin.Char"
        private const val K_FLOAT = "kotlin.Float"
        private const val K_DOUBLE = "kotlin.Double"

        /**
         * Kotlin warns on identity checks (===) for Java "value-based" types (for example java.time.Instant).
         * These types are not meant to have stable identity semantics, so we emit == instead.
         *
         * This list is intentionally small and can be extended when new warnings show up.
         */
        private val VALUE_BASED_QNS: Set<String> = setOf(
            "java.time.Instant",
            "java.time.LocalDate",
            "java.time.LocalTime",
            "java.time.LocalDateTime",
            "java.time.OffsetDateTime",
            "java.time.ZonedDateTime",
            "java.time.Duration",
            "java.time.Period",
            "java.util.Optional",
            "java.util.OptionalInt",
            "java.util.OptionalLong",
            "java.util.OptionalDouble",
        )

        private const val JDK_VALUE_BASED_ANNOTATION = "jdk.internal.ValueBased"

        internal val KOTLIN_PRIMITIVE_QNS: Set<String> = setOf(
            K_BOOLEAN,
            K_BYTE,
            K_SHORT,
            K_INT,
            K_LONG,
            K_CHAR,
            K_FLOAT,
            K_DOUBLE,
        )

        /**
         * Kotlin array types. `==` on these compares references; the compiler warns and the
         * semantically-correct comparison is `contentEquals`, whose stdlib extension on the
         * nullable receiver handles the both-null case transparently.
         */
        private val KOTLIN_ARRAY_QNS: Set<String> = setOf(
            "kotlin.Array",
            "kotlin.BooleanArray",
            "kotlin.ByteArray",
            "kotlin.CharArray",
            "kotlin.ShortArray",
            "kotlin.IntArray",
            "kotlin.LongArray",
            "kotlin.FloatArray",
            "kotlin.DoubleArray",
            "kotlin.UByteArray",
            "kotlin.UShortArray",
            "kotlin.UIntArray",
            "kotlin.ULongArray",
        )

        /**
         * Kotlin hard keywords. A property so named is declared with backticks and must be emitted with backticks
         * wherever it appears as an identifier; path and field string literals keep the raw name.
         */
        private val KOTLIN_HARD_KEYWORDS: Set<String> = setOf(
            "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in",
            "interface", "is", "null", "object", "package", "return", "super", "this", "throw",
            "true", "try", "typealias", "typeof", "val", "var", "when", "while",
        )

        /**
         * Renders a property name as a Kotlin identifier, backticked when the raw name would not parse as one.
         */
        private fun escaped(name: String): String {
            val identifier = name.isNotEmpty() &&
                name.first().isJavaIdentifierStart() &&
                name.all { it.isJavaIdentifierPart() } &&
                '$' !in name
            return if (name in KOTLIN_HARD_KEYWORDS || !identifier) "`$name`" else name
        }

        /** Renders a property name as the content of a string literal. */
        private fun literal(name: String): String = name.replace("\"", "\\\"").replace("$", "\\$")
    }

    /**
     * The qualified names of the types a default converter in this compilation maps. A property of such a type is a
     * column, not an inline record.
     */
    private val defaultConvertedTypes = mutableSetOf<String>()

    /** The rules of the projections that name their source. */
    private val projectionSources = ProjectionSources(logger, ::getDeclaredProperties)

    /** The classes checked against those rules, so an error prints once. */
    private val checkedProjections = mutableSetOf<String>()

    override fun process(resolver: Resolver): List<KSAnnotated> {
        collectDefaultConverters(resolver)
        val deferred = mutableListOf<KSAnnotated>()
        allClassDeclarations(resolver).filterNot { isInaccessible(it) }.forEach(projectionSources::checkUse)
        val symbols = resolver.getSymbolsWithAnnotation(GENERATE_METAMODEL)
            .plus(allClassDeclarations(resolver).filter { it.implementsInterface(DATA) })
            .filterIsInstance<KSClassDeclaration>()
            .filter { it.isDataClass() && it.typeParameters.isEmpty() && !isInaccessible(it) }

        symbols.forEach { clazz ->
            if (!clazz.validate() || projectionSources.refersToMissingType(clazz)) {
                deferred.add(clazz)
            } else {
                try {
                    checkValueClasses(clazz)
                    generateMetamodelArtifacts(clazz, resolver)
                } catch (e: Exception) {
                    logger.error(
                        "Failed to process metamodel for ${clazz.qualifiedName?.asString()}: ${e.message}\n" +
                            e.stackTraceToString(),
                        clazz,
                    )
                    throw e
                }
            }
        }

        // Also process sealed interfaces that implement Data and have declared properties.
        allClassDeclarations(resolver)
            .filter { it.classKind == ClassKind.INTERFACE }
            .filter { !isInaccessible(it) }
            .filter { it.modifiers.contains(Modifier.SEALED) }
            .filter { it.typeParameters.isEmpty() }
            .filter { it.implementsInterface(DATA) }
            .filter { it.getDeclaredProperties().any() }
            .forEach { sealedInterface ->
                if (!sealedInterface.validate()) {
                    deferred.add(sealedInterface)
                } else {
                    try {
                        checkValueClasses(sealedInterface)
                        generateMetamodelArtifacts(sealedInterface, resolver)
                    } catch (e: Exception) {
                        logger.error(
                            "Failed to process metamodel for ${sealedInterface.qualifiedName?.asString()}: ${e.message}\n" +
                                e.stackTraceToString(),
                            sealedInterface,
                        )
                        throw e
                    }
                }
            }

        // A declaration deferred to a later round still adds to its top-level declaration's `_` file.
        val deferredTopLevels = deferred.filterIsInstance<KSClassDeclaration>()
            .mapNotNull { topLevelDeclaration(it).qualifiedName?.asString() }
            .toSet()
        writeMetamodelFiles(pendingMetamodelFiles.keys.filter { it !in deferredTopLevels })
        return deferred
    }

    /** Returns the classes the compilation declares, the ones nested in another class included, at any depth. */
    private fun allClassDeclarations(resolver: Resolver): Sequence<KSClassDeclaration> = resolver.getAllFiles()
        .flatMap { it.declarations }
        .filterIsInstance<KSClassDeclaration>()
        .flatMap { withNestedClasses(it) }

    private fun withNestedClasses(classDeclaration: KSClassDeclaration): Sequence<KSClassDeclaration> = sequenceOf(classDeclaration) +
        classDeclaration.declarations.filterIsInstance<KSClassDeclaration>().flatMap { withNestedClasses(it) }

    /**
     * Returns whether generated code in the declaration's package cannot reach it: the class, or a class it is nested
     * in, is private or protected, or it is local to a function. Such a class gets no metamodel.
     */
    private fun isInaccessible(declaration: KSDeclaration): Boolean {
        var current: KSDeclaration? = declaration
        while (current is KSClassDeclaration) {
            if (Modifier.PRIVATE in current.modifiers || Modifier.PROTECTED in current.modifiers) return true
            current = current.parentDeclaration
        }
        return current != null
    }

    /**
     * Returns the name of the class relative to its package, as generated code in that package refers to it:
     * `Owner`, or `Clinic.Pet` for a class nested in another.
     */
    private fun nestedName(classDeclaration: KSClassDeclaration): String {
        val qualifiedName = classDeclaration.qualifiedName?.asString() ?: return classDeclaration.simpleName.asString()
        val packageName = classDeclaration.packageName.asString()
        return if (packageName.isEmpty()) qualifiedName else qualifiedName.removePrefix("$packageName.")
    }

    /**
     * Returns the name of a class that is generated for the given one: its binary name and the role of the generated
     * class, as in `Pet$Metamodel` or `Clinic$Pet$Metamodel`. The runtime looks the metamodel up by that name. No other
     * class of the package has the binary name, so only a class nested in the given one can have the same name.
     */
    private fun generatedName(classDeclaration: KSClassDeclaration, role: String): String = nestedName(classDeclaration).replace('.', '$') + "\$$role"

    /** Returns the qualified name of a class that is generated for the given one, as Kotlin code writes it. */
    private fun generatedQualifiedName(classDeclaration: KSClassDeclaration, role: String): String = SourceNames.qualify(classDeclaration.packageName.asString(), escaped(generatedName(classDeclaration, role)))

    /**
     * Creates the file of the class of the given role that is generated for the given one. A nested class that has the
     * name already is an error, as in `Pet.RefMetamodel`.
     */
    private fun createClassFile(classDeclaration: KSClassDeclaration, role: String): OutputStreamWriter {
        val name = generatedName(classDeclaration, role)
        classDeclaration.declarations.filterIsInstance<KSClassDeclaration>()
            .filter { it.simpleName.asString() == role }
            .forEach { reportTakenName(it, classDeclaration, name) }
        return createFile(classDeclaration, name)
    }

    private fun createFile(classDeclaration: KSClassDeclaration, name: String): OutputStreamWriter = OutputStreamWriter(
        codeGenerator.createNewFile(dependenciesOf(classDeclaration), classDeclaration.packageName.asString(), name),
    )

    /** Reports a class of the model that has the name of a class that is generated for another one. */
    private fun reportTakenName(taken: KSClassDeclaration, classDeclaration: KSClassDeclaration, generatedName: String) {
        val takenName = nestedName(taken)
        logger.error(
            "$takenName has the name of a class that is generated for ${nestedName(classDeclaration)}: " +
                "${SourceNames.qualify(classDeclaration.packageName.asString(), generatedName)}. Rename $takenName.",
            taken,
        )
    }

    /** Returns the names of a generated file that declares a class with a property for each component of a class. */
    private fun sourceNames(classDeclaration: KSClassDeclaration, resolver: Resolver): SourceNames = sourceNames(classDeclaration, propertyNames(classDeclaration), resolver)

    private fun sourceNames(
        classDeclaration: KSClassDeclaration,
        propertyNames: Set<String>,
        resolver: Resolver,
    ): SourceNames {
        val packageName = classDeclaration.packageName.asString()
        val declaredNames = this.declaredNames.getOrPut(packageName) {
            SourceNames.DEFAULT_TYPES.keys.filter { resolver.getClassDeclarationByName(SourceNames.qualify(packageName, it)) != null }.toSet()
        }
        return SourceNames(packageName, propertyNames, declaredNames)
    }

    /** Returns the names of the file that declares the `_` interfaces of a top-level class and its nested classes. */
    private fun metamodelFileNames(topLevel: KSClassDeclaration, resolver: Resolver): SourceNames = metamodelFileNames.getOrPut(qualifiedNameOf(topLevel)) {
        val propertyNames = withNestedClasses(topLevel).filterNot(::isInaccessible).flatMap(::propertyNames).toSet()
        sourceNames(topLevel, propertyNames, resolver)
    }

    /** Returns the names of the properties the metamodel of a class has: its components and its query columns. */
    private fun propertyNames(classDeclaration: KSClassDeclaration): Set<String> = propertyNames.getOrPut(qualifiedNameOf(classDeclaration)) {
        getDeclaredProperties(classDeclaration).map { it.simpleName.asString() }
            .plus(queryColumns(classDeclaration).map { it.field })
            .toSet()
    }

    /** Returns the visibility modifier of the generated declarations of a class, which name the class. */
    private fun visibility(classDeclaration: KSClassDeclaration): String {
        val declarations = generateSequence<KSDeclaration>(classDeclaration) { it.parentDeclaration }
        return if (declarations.any { Modifier.INTERNAL in it.modifiers }) "internal " else ""
    }

    private fun KSClassDeclaration.isDataClass(): Boolean = modifiers.contains(Modifier.DATA)

    /** Returns whether the class is a value class, which Kotlin replaces by the single value it wraps. */
    private fun KSClassDeclaration.isValueClass(): Boolean = Modifier.VALUE in modifiers || Modifier.INLINE in modifiers

    private fun KSClassDeclaration.hasAnnotation(annotationQn: String): Boolean = annotations.any { it.annotationType.resolve().declaration.qualifiedName?.asString() == annotationQn }

    private fun isSealedInterface(classDeclaration: KSClassDeclaration): Boolean = classDeclaration.classKind == ClassKind.INTERFACE && classDeclaration.modifiers.contains(Modifier.SEALED)

    /**
     * Returns the valid query columns the data class declares, in declaration order. Query columns apply to data
     * classes that implement `Data` or carry `@GenerateMetamodel`; on any other type, a sealed interface included, the
     * annotation is ignored. The first read of a type reports its invalid declarations (an empty field, a field that
     * repeats a component or another query column) and leaves them out.
     */
    private fun queryColumns(classDeclaration: KSClassDeclaration): List<QueryColumnDeclaration> {
        if (isSealedInterface(classDeclaration) || !classDeclaration.isDataClass()) return emptyList()
        val qualifiedName = classDeclaration.qualifiedName?.asString() ?: return emptyList()
        return queryColumns.getOrPut(qualifiedName) { readQueryColumns(classDeclaration) }
    }

    private fun readQueryColumns(classDeclaration: KSClassDeclaration): List<QueryColumnDeclaration> {
        if (!classDeclaration.implementsInterface(DATA) && !classDeclaration.hasAnnotation(GENERATE_METAMODEL)) {
            return emptyList()
        }
        val declarations = queryColumnAnnotations(classDeclaration)
        if (declarations.isEmpty()) return emptyList()
        val className = nestedName(classDeclaration)
        val componentNames = getModelProperties(classDeclaration).map { it.simpleName.asString() }.toSet()
        val declaredFields = mutableSetOf<String>()
        val result = mutableListOf<QueryColumnDeclaration>()
        for (declaration in declarations) {
            val fieldName = annotationArgument(declaration, "field") as? String ?: ""
            if (fieldName.isEmpty()) {
                logger.error(
                    "Query column on $className declares an empty field. " +
                        "Name the metamodel field the query column gets.",
                    classDeclaration,
                )
                continue
            }
            if (fieldName in componentNames) {
                logger.error(
                    "Query column field '$fieldName' on $className has the name of a component. " +
                        "A query column declares a column the data class does not carry; the component already has " +
                        "a metamodel field.",
                    classDeclaration,
                )
                continue
            }
            if (!declaredFields.add(fieldName)) {
                logger.error("Query column field '$fieldName' is declared more than once on $className.", classDeclaration)
                continue
            }
            // The compiler reports an unresolvable class literal itself.
            val type = annotationArgument(declaration, "type") as? KSType ?: continue
            if (type.isError) continue
            val nullable = annotationArgument(declaration, "nullable") as? Boolean ?: false
            result.add(QueryColumnDeclaration(fieldName, type, nullable))
        }
        return result.toList()
    }

    /**
     * Renders the `E` type of a query column's metamodel as a component's addressed type renders, with star
     * projections for a generic type.
     */
    private fun queryColumnTypeName(queryColumn: QueryColumnDeclaration, names: SourceNames): String {
        val baseName = kotlinTypeNameOf(queryColumn.type, names)
        val typeParameterCount = (queryColumn.type.declaration as? KSClassDeclaration)?.typeParameters?.size ?: 0
        return if (typeParameterCount == 0) baseName else baseName + List(typeParameterCount) { "*" }.joinToString(", ", "<", ">")
    }

    /**
     * Renders the `V` type of a query column's metamodel: the `E` type, nullable when the column allows null or the
     * metamodel is a nullable-chain variant.
     */
    private fun queryColumnValueTypeName(
        queryColumn: QueryColumnDeclaration,
        names: SourceNames,
        forceNullableChain: Boolean,
    ): String {
        val typeName = queryColumnTypeName(queryColumn, names)
        return if (queryColumn.nullable || forceNullableChain) ensureNullable(typeName) else typeName
    }

    /**
     * Returns the properties to include in the metamodel for the given class declaration.
     * For sealed interfaces, only abstract declared properties are included: a defaulted property has no column.
     * For data classes, the primary constructor defines the components: a body-declared or inherited property has
     * no column, so it carries no metamodel field. Neither does a list of a projection, which holds rows of another table.
     */
    private fun getModelProperties(classDeclaration: KSClassDeclaration): Sequence<KSPropertyDeclaration> = getDeclaredProperties(classDeclaration).filterNot(projectionSources::isList)

    /**
     * Returns the properties that a path beyond a reference to the class can name. A sealed entity has a table of its
     * own, which holds what the sealed interface declares. Any other sealed interface is the target of a polymorphic
     * foreign key, which refers to one of several tables, so no path leads beyond it.
     */
    private fun getNavigableProperties(classDeclaration: KSClassDeclaration): Sequence<KSPropertyDeclaration> = if (isSealedInterface(classDeclaration) && !classDeclaration.implementsInterface(ENTITY)) {
        emptySequence()
    } else {
        getModelProperties(classDeclaration)
    }

    /** Returns the properties a class declares as its components: columns, and the lists of a projection. */
    private fun getDeclaredProperties(classDeclaration: KSClassDeclaration): Sequence<KSPropertyDeclaration> = if (isSealedInterface(classDeclaration)) {
        classDeclaration.getDeclaredProperties().filter { it.isAbstract() }
    } else {
        val properties = classDeclaration.getAllProperties().associateBy { it.simpleName.asString() }
        classDeclaration.primaryConstructor?.parameters.orEmpty().asSequence()
            .mapNotNull { parameter -> parameter.name?.asString()?.let { properties[it] } }
    }

    private fun KSClassDeclaration.implementsInterface(interfaceName: String): Boolean = try {
        getAllSuperTypes().any { superType ->
            superType.declaration.qualifiedName?.asString() == interfaceName
        }
    } catch (e: Exception) {
        logger.warn("Error checking interface implementation for ${qualifiedName?.asString()}: ${e.message}")
        false
    }

    /** Returns whether the type is a data class that generated code cannot reach; see [isInaccessible]. */
    private fun KSTypeReference.isInaccessibleDataClass(): Boolean {
        return try {
            val decl = actual().declaration as? KSClassDeclaration ?: return false
            decl.modifiers.contains(Modifier.DATA) && isInaccessible(decl)
        } catch (e: Exception) {
            logger.warn("Error checking data class accessibility: ${e.message}")
            false
        }
    }

    /**
     * Returns whether the property embeds a data class: an inline record or a foreign key, so not a value in a column of
     * its own (see [isColumnValue]). A data class with type parameters has one metamodel for all its uses, and there its
     * components have no type, so a component of such a type is a value without paths into it.
     */
    private fun isEmbeddedDataClass(prop: KSPropertyDeclaration): Boolean = prop.type.isDataClassWithPaths() && !isColumnValue(prop)

    /**
     * Returns whether the property is stored as a column of its own, whatever its type: a converted value, or one that is
     * addressed as another type, such as a `@Json` column.
     */
    private fun isColumnValue(prop: KSPropertyDeclaration): Boolean = isConverted(prop) || metamodelTypeOverride(prop) != null

    /**
     * Returns whether a property that paths cannot lead into is an inline record all the same, of a data class with type
     * parameters: its path stands for the columns of the record.
     */
    private fun isInlineValue(prop: KSPropertyDeclaration): Boolean {
        val type = prop.type.actual().declaration as KSClassDeclaration
        return type.isDataClass() && !prop.type.isDataClassWithPaths() && !isDataType(prop) && !isColumnValue(prop)
    }

    /** Returns the property of the first subclass of a sealed interface that implements the given one. */
    private fun findSubclassProperty(sealedInterface: KSClassDeclaration, prop: KSPropertyDeclaration): KSPropertyDeclaration? = sealedInterface.getSealedSubclasses().firstOrNull()?.getAllProperties()
        ?.firstOrNull { it.simpleName.asString() == prop.simpleName.asString() }

    /**
     * Returns whether the property maps through a converter: `@Convert` on the property or its primary constructor
     * parameter, with conversion not disabled, or a type a default converter maps. A sealed interface property takes
     * the answer of its first subclass.
     */
    private fun isConverted(prop: KSPropertyDeclaration): Boolean {
        val mapping = projectionSources.mappingProperty(prop)
        findAnnotation(mapping, CONVERT)?.let { return isConversionEnabled(it) }
        findParameter(mapping)?.let { findAnnotation(it, CONVERT) }?.let { return isConversionEnabled(it) }
        val parent = prop.parentDeclaration as? KSClassDeclaration ?: return false
        if (prop.type.actual().declaration.qualifiedName?.asString() in defaultConvertedTypes) return true
        if (isSealedInterface(parent)) return findSubclassProperty(parent, prop)?.let { isConverted(it) } ?: false
        return false
    }

    /** Records the entity type, the `E` of `Converter<D, E>`, of every default converter this compilation declares. */
    private fun collectDefaultConverters(resolver: Resolver) {
        resolver.getSymbolsWithAnnotation(DEFAULT_CONVERTER).filterIsInstance<KSClassDeclaration>().forEach { converter ->
            converter.getAllSuperTypes()
                .firstOrNull { it.declaration.qualifiedName?.asString() == CONVERTER }
                ?.arguments?.getOrNull(1)?.type?.resolve()?.declaration?.qualifiedName?.asString()
                ?.let { defaultConvertedTypes.add(it) }
        }
    }

    private fun findAnnotation(annotated: KSAnnotated, annotationQn: String): KSAnnotation? = annotated.annotations.firstOrNull { it.annotationType.resolve().declaration.qualifiedName?.asString() == annotationQn }

    private fun isConversionEnabled(convert: KSAnnotation): Boolean = convert.arguments.none { it.name?.asString() == "disableConversion" && it.value == true }

    /** Returns whether the type is a data class that paths can lead into, which one with type parameters is not. */
    private fun KSTypeReference.isDataClassWithPaths(): Boolean {
        return try {
            val decl = actual().declaration as? KSClassDeclaration ?: return false
            decl.isDataClass() && decl.typeParameters.isEmpty()
        } catch (e: Exception) {
            logger.warn("Error checking data class: ${e.message}")
            false
        }
    }

    /** Resolves the type of a component to the type it stands for, which is the one behind an alias. */
    private fun KSTypeReference.actual(): KSType = actual(resolve())

    /**
     * Unwrap Ref<X> -> X for the metamodel generic E.
     */
    private fun unwrapRef(typeReference: KSTypeReference): KSTypeReference {
        val resolved = typeReference.actual()
        val qn = resolved.declaration.qualifiedName?.asString() ?: return typeReference
        if (qn != REF) return typeReference
        val arg = resolved.arguments.firstOrNull()?.type
        return arg ?: typeReference
    }

    /** Returns whether the property type is a `Ref<X>` foreign key reference. */
    private fun isRefType(typeReference: KSTypeReference): Boolean = typeReference.actual().declaration.qualifiedName?.asString() == REF

    /**
     * Returns the qualified name of the class of the given role that is generated for the property's type (see
     * [generatedQualifiedName]). A `Ref<X>` yields the one of `X`.
     */
    private fun generatedTypeName(typeReference: KSTypeReference, role: String): String = generatedQualifiedName(unwrapRef(typeReference).actual().declaration as KSClassDeclaration, role)

    /** Returns the name of the metamodel class of a component's type, and of the variant a parent that can be null has. */
    private fun metamodelTypeName(typeReference: KSTypeReference, nullableChain: Boolean): String = generatedTypeName(typeReference, metamodelRole(nullableChain))

    private fun metamodelRole(nullableChain: Boolean): String = if (nullableChain) "NullableMetamodel" else "Metamodel"

    /** Returns the suffix for the key variant of a metamodel class, which is nested in it. */
    private fun uniqueSuffix(typeReference: KSTypeReference): String = "." + SourceNames.unused("Unique", propertyNames(typeReference.actual().declaration as KSClassDeclaration))

    /**
     * Returns the type the property is addressed as in the metamodel, or null when it is addressed as it is declared.
     *
     * A field can be stored as one type and held as another: a `@Json` column is text in the database while the record
     * holds a list or a record. `@MetamodelType`, carried directly or through an annotation such as `@Json`, names the
     * stored type. A predicate compares against that type, so it is the type the metamodel's `E` parameter carries;
     * the value the record holds keeps its declared type in `V`. A sealed interface property takes the answer of its
     * first subclass.
     */
    private fun metamodelTypeOverride(prop: KSPropertyDeclaration): KSType? {
        fun read(annotated: KSAnnotated): KSType? {
            for (ann in annotated.annotations) {
                val decl = ann.annotationType.resolve().declaration as? KSClassDeclaration ?: continue
                if (decl.qualifiedName?.asString() == METAMODEL_TYPE) {
                    return ann.arguments.firstOrNull { it.name?.asString() == "value" }?.value as? KSType
                }
                for (meta in decl.annotations) {
                    if (meta.annotationType.resolve().declaration.qualifiedName?.asString() == METAMODEL_TYPE) {
                        return meta.arguments.firstOrNull { it.name?.asString() == "value" }?.value as? KSType
                    }
                }
            }
            return null
        }
        val mapping = projectionSources.mappingProperty(prop)
        val parent = prop.parentDeclaration as KSClassDeclaration
        return read(mapping)
            ?: findParameter(mapping)?.let { read(it) }
            ?: if (isSealedInterface(parent)) findSubclassProperty(parent, prop)?.let { metamodelTypeOverride(it) } else null
    }

    /** Returns the name of the type the property is addressed as, which is the `E` of its metamodel. */
    private fun addressedTypeName(prop: KSPropertyDeclaration, names: SourceNames): String = metamodelTypeOverride(prop)?.let { kotlinTypeNameOf(it, names) } ?: getKotlinTypeName(prop.type, names)

    /** Returns the expression for the runtime class of the type the property is addressed as. */
    private fun addressedClass(prop: KSPropertyDeclaration, names: SourceNames): String = metamodelTypeOverride(prop)?.let { javaTypeNameOf(it, names) } ?: getJavaTypeName(prop.type, names)

    /** Returns the constructor parameter of a data class property, which carries its annotations. */
    private fun findParameter(prop: KSPropertyDeclaration): KSValueParameter? = (prop.parentDeclaration as? KSClassDeclaration)
        ?.primaryConstructor?.parameters?.firstOrNull { it.name?.asString() == prop.simpleName.asString() }

    /**
     * Renders the Kotlin name of an addressed type, which carries no type arguments of its own.
     */
    private fun kotlinTypeNameOf(type: KSType, names: SourceNames): String = names.type(qualifiedNameOf(type))

    /**
     * Renders the runtime class of an addressed type, for the metamodel constructor argument.
     */
    private fun javaTypeNameOf(type: KSType, names: SourceNames): String = names.classLiteral(qualifiedNameOf(type))

    private fun qualifiedNameOf(type: KSType): String = qualifiedNameOf(type.declaration)

    /** Returns the qualified name of a declaration, which only a declaration inside a function lacks. */
    private fun qualifiedNameOf(declaration: KSDeclaration): String = declaration.qualifiedName!!.asString()

    private fun getKotlinTypeName(typeReference: KSTypeReference, names: SourceNames): String {
        val type = unwrapRef(typeReference).actual()
        val typeArguments = if (type.arguments.isEmpty()) "" else type.arguments.joinToString(", ", "<", ">") { "*" }
        return kotlinTypeNameOf(type, names) + typeArguments
    }

    /**
     * Kotlin value type name for actual runtime value returned by getValue() for fields.
     *
     * Unlike getKotlinTypeName(..), this does NOT unwrap Ref<X> -> X.
     * It renders Ref as `st.orm.Ref` so generated code needs no import.
     */
    private fun getKotlinValueTypeName(typeReference: KSTypeReference, names: SourceNames): String {
        fun render(type: KSType): String {
            val typeArguments = if (type.arguments.isEmpty()) {
                ""
            } else {
                type.arguments.joinToString(", ", "<", ">") { argument ->
                    when (argument.variance) {
                        Variance.STAR -> "*"
                        Variance.INVARIANT -> render(argument.type!!.actual())
                        else -> "${argument.variance.label} ${render(argument.type!!.actual())}"
                    }
                }
            }
            return names.declaredType(qualifiedNameOf(type)) + typeArguments + if (type.isMarkedNullable) "?" else ""
        }
        return render(typeReference.actual())
    }

    private fun getJavaTypeName(typeReference: KSTypeReference, names: SourceNames): String = javaTypeNameOf(unwrapRef(typeReference).actual(), names)

    private fun isDataType(property: KSPropertyDeclaration): Boolean {
        return try {
            if (isDataType(property.type.actual())) return true
            val parentClass = property.parentDeclaration as? KSClassDeclaration
            if (parentClass != null && parentClass.modifiers.contains(Modifier.DATA)) {
                val ctor = parentClass.primaryConstructor
                val param = ctor?.parameters?.find { it.name?.asString() == property.simpleName.asString() }
                if (param != null) {
                    return isDataType(param.type.actual())
                }
            }
            false
        } catch (e: Exception) {
            logger.warn("Error checking data type for ${property.simpleName.asString()}: ${e.message}")
            false
        }
    }

    private fun isDataType(type: KSType): Boolean {
        val decl = type.declaration as? KSClassDeclaration ?: return false
        val qn = decl.qualifiedName?.asString() ?: return false

        if (qn == DATA) return true

        // Covers: class X : Data, interface Y : Data, etc.
        return decl.superTypes
            .mapNotNull { st -> runCatching { st.resolve() }.getOrNull() }
            .any { st ->
                val stDecl = st.declaration as? KSClassDeclaration
                stDecl?.qualifiedName?.asString() == DATA || isDataType(st)
            }
    }

    private fun hasAnnotationOrMeta(annotated: KSAnnotated, annotationQn: String): Boolean {
        for (ann in annotated.annotations) {
            val annDecl = ann.annotationType.resolve().declaration as? KSClassDeclaration ?: continue
            val annQn = annDecl.qualifiedName?.asString()
            if (annQn == annotationQn) return true

            if (annDecl.annotations.any { meta ->
                    meta.annotationType.resolve().declaration.qualifiedName?.asString() == annotationQn
                }
            ) {
                return true
            }
        }
        return false
    }

    private fun isPrimaryKey(prop: KSPropertyDeclaration): Boolean = isKey(prop, PRIMARY_KEY)

    /** Returns whether the property is a unique key, which a primary key is as well. */
    private fun isUniqueField(prop: KSPropertyDeclaration): Boolean = isKey(prop, UNIQUE_KEY)

    /**
     * Returns whether the property is a key of the given kind. A property of a projection is one when the property of its
     * source is, and a sealed interface property takes the answer of its first subclass.
     */
    private fun isKey(prop: KSPropertyDeclaration, annotationQn: String): Boolean = declaresKey(prop, annotationQn) ||
        projectionSources.keyProperty(prop)?.let { declaresKey(it, annotationQn) } == true ||
        subclassProperty(prop)?.let { isKey(it, annotationQn) } == true

    /** Returns whether the property or its constructor parameter has the annotation, directly or as a meta-annotation. */
    private fun declaresKey(prop: KSPropertyDeclaration, annotationQn: String): Boolean = hasAnnotationOrMeta(prop, annotationQn) ||
        findParameter(prop)?.let { hasAnnotationOrMeta(it, annotationQn) } == true

    /** Returns the property of the first subclass that implements a sealed interface property, and `null` for any other. */
    private fun subclassProperty(prop: KSPropertyDeclaration): KSPropertyDeclaration? = (prop.parentDeclaration as? KSClassDeclaration)
        ?.takeIf { isSealedInterface(it) }?.getSealedSubclasses()?.firstOrNull()?.getAllProperties()
        ?.firstOrNull { it.simpleName.asString() == prop.simpleName.asString() }

    private fun getNullsDistinct(prop: KSPropertyDeclaration): Boolean {
        val declaring = if (declaresKey(prop, UNIQUE_KEY)) prop else projectionSources.keyProperty(prop) ?: prop
        val unique = findAnnotation(declaring, UNIQUE_KEY) ?: findParameter(declaring)?.let { findAnnotation(it, UNIQUE_KEY) }
        return if (unique != null) {
            unique.arguments.firstOrNull { it.name?.asString() == "nullsDistinct" }?.value as? Boolean ?: true
        } else {
            subclassProperty(prop)?.let(::getNullsDistinct) ?: true
        }
    }

    /**
     * Returns whether a nullable unique key is reported on a property. A projection that leaves the key to its source
     * leaves the warning about it there as well.
     */
    private fun reportsNullableKey(prop: KSPropertyDeclaration): Boolean = !isSuppressed(prop, NULLABLE_UNIQUE_KEY) &&
        (declaresKey(prop, UNIQUE_KEY) || projectionSources.keyProperty(prop) == null)

    /**
     * Returns true if the field should be treated as a unique key for metamodel generation.
     */
    private fun isEffectivelyUniqueField(prop: KSPropertyDeclaration): Boolean = isUniqueField(prop)

    /**
     * Returns true if the property is a foreign key with a unique constraint, declared on an entity or projection: its
     * metamodel is the `Unique` variant, which is a key.
     */
    private fun isUniqueForeignKey(classDeclaration: KSClassDeclaration, prop: KSPropertyDeclaration): Boolean = classDeclaration.implementsInterface(DATA) && isDataType(prop) && isEffectivelyUniqueField(prop)

    private fun isEffectivelyNullable(prop: KSPropertyDeclaration): Boolean {
        // PK fields are always non-null.
        if (isPrimaryKey(prop)) return false
        // Primitive types are never null.
        if (primitiveKind(prop.type) != null) return false
        // Check if marked nullable in Kotlin.
        return prop.type.actual().isMarkedNullable
    }

    /**
     * Returns true if the given data class has at least one leaf field that is nullable.
     * Recursively walks inline sub-records. Used to determine if a compound key has nullable constituents.
     */
    private fun hasNullableLeaf(classDeclaration: KSClassDeclaration): Boolean {
        getModelProperties(classDeclaration).forEach { prop ->
            val typeRef = prop.type
            if (isEmbeddedDataClass(prop)) {
                if (typeRef.isInaccessibleDataClass()) return@forEach
                if (!isDataType(prop)) {
                    // Inline sub-record: recurse into it.
                    val decl = typeRef.actual().declaration as? KSClassDeclaration
                    if (decl != null && hasNullableLeaf(decl)) return true
                }
                // FK (Data) fields: not part of compound key leaves; skip.
            } else {
                // Scalar leaf: nullable if not primitive, not @PK, not marked nullable.
                if (isEffectivelyNullable(prop)) return true
            }
        }
        return false
    }

    private fun findPrimaryKeyProperty(clazz: KSClassDeclaration): KSPropertyDeclaration? = getModelProperties(clazz).firstOrNull { isPrimaryKey(it) }

    private enum class PrimitiveKind { BOOLEAN, BYTE, SHORT, INT, LONG, CHAR, FLOAT, DOUBLE }

    private fun primitiveKind(typeRef: KSTypeReference): PrimitiveKind? {
        val t = typeRef.actual()
        if (t.isMarkedNullable) return null

        val qn = t.declaration.qualifiedName?.asString() ?: return null
        return when (qn) {
            K_BOOLEAN -> PrimitiveKind.BOOLEAN
            K_BYTE -> PrimitiveKind.BYTE
            K_SHORT -> PrimitiveKind.SHORT
            K_INT -> PrimitiveKind.INT
            K_LONG -> PrimitiveKind.LONG
            K_CHAR -> PrimitiveKind.CHAR
            K_FLOAT -> PrimitiveKind.FLOAT
            K_DOUBLE -> PrimitiveKind.DOUBLE
            else -> null
        }
    }

    private fun isNullableKotlinPrimitive(typeRef: KSTypeReference): Boolean {
        val t = typeRef.actual()
        if (!t.isMarkedNullable) return false
        val qn = t.declaration.qualifiedName?.asString() ?: return false
        return qn in KOTLIN_PRIMITIVE_QNS
    }

    private fun isValueBasedType(typeRef: KSTypeReference): Boolean {
        val decl = typeRef.actual().declaration as? KSClassDeclaration ?: return false
        if (decl.isValueClass()) return true
        val qn = decl.qualifiedName?.asString() ?: return false
        if (qn in VALUE_BASED_QNS) return true

        return decl.annotations.any { ann ->
            ann.annotationType.resolve().declaration.qualifiedName?.asString() == JDK_VALUE_BASED_ANNOTATION
        }
    }

    private fun isKotlinArrayType(typeRef: KSTypeReference): Boolean {
        val qn = typeRef.actual().declaration.qualifiedName?.asString() ?: return false
        return qn in KOTLIN_ARRAY_QNS
    }

    private fun ensureNullable(typeName: String): String = if (typeName.endsWith("?")) typeName else "$typeName?"

    /**
     * Renders the comparison for a primitive-typed value: floats and doubles compare by bit pattern so NaN
     * equals NaN, the other primitives by value; the null-safe form reads through nullable receivers.
     */
    private fun primitiveEq(left: String, right: String, pk: PrimitiveKind, nullSafe: Boolean): String = when (pk) {
        PrimitiveKind.FLOAT,
        PrimitiveKind.DOUBLE,
        -> if (nullSafe) "($left)?.toBits() == ($right)?.toBits()" else "($left).toBits() == ($right).toBits()"
        PrimitiveKind.BOOLEAN,
        PrimitiveKind.BYTE,
        PrimitiveKind.SHORT,
        PrimitiveKind.INT,
        PrimitiveKind.LONG,
        PrimitiveKind.CHAR,
        -> "$left == $right"
    }

    private fun sameExpr(left: String, right: String, typeRef: KSTypeReference, forceNullableChain: Boolean): String {
        val pk = primitiveKind(typeRef)
        if (pk != null) {
            return primitiveEq(left, right, pk, nullSafe = forceNullableChain)
        }
        return if (isKotlinArrayType(typeRef)) "($left).contentEquals($right)" else "$left == $right"
    }

    private fun identicalExpr(left: String, right: String, typeRef: KSTypeReference, forceNullableChain: Boolean): String {
        val pk = primitiveKind(typeRef)
        if (pk != null) {
            return primitiveEq(left, right, pk, nullSafe = forceNullableChain)
        }
        if (isNullableKotlinPrimitive(typeRef)) return "$left == $right"
        return if (isValueBasedType(typeRef)) "$left == $right" else "$left === $right"
    }

    /**
     * Reports the key annotations that are not supported on inline record fields: @PK, @FK and @UK apply to
     * top-level entity fields only.
     */
    private fun reportInlineKeyAnnotations(prop: KSPropertyDeclaration) {
        if (hasAnnotationOrMeta(prop, PRIMARY_KEY)) {
            logger.error(
                "@PK is not supported on inline record fields. " +
                    "Primary keys are only supported on top-level entity fields.",
                prop,
            )
        }
        if (hasAnnotationOrMeta(prop, FOREIGN_KEY)) {
            logger.error(
                "@FK is not supported on inline record fields. " +
                    "Foreign keys are only supported on top-level entity fields.",
                prop,
            )
        }
        if (hasAnnotationOrMeta(prop, UNIQUE_KEY)) {
            logger.error(
                "@UK is not supported on inline record fields. " +
                    "Unique keys are only supported on top-level entity fields.",
                prop,
            )
        }
    }

    /**
     * Returns the incremental-processing dependencies of a generated file: its declaration's containing file,
     * or no sources for a declaration that has none (such as one from a library).
     */
    private fun dependenciesOf(classDeclaration: KSClassDeclaration): Dependencies {
        val containingFile = classDeclaration.containingFile
        return if (containingFile != null) Dependencies(true, containingFile) else Dependencies(false)
    }

    /** Returns the class the metamodel of a value extends. */
    private fun leafClassName(key: Boolean): String = if (key) "AbstractKeyMetamodel" else "AbstractMetamodel"

    private fun buildInterfaceFields(
        classDeclaration: KSClassDeclaration,
        className: String,
        names: SourceNames,
        resolver: Resolver,
    ): String {
        val builder = StringBuilder()
        val modelRef = "${names.expression(generatedQualifiedName(classDeclaration, "Metamodel"))}.instance<$className>()"
        getModelProperties(classDeclaration).forEach { prop ->
            val fieldName = prop.simpleName.asString()
            val fieldRef = escaped(fieldName)
            val typeRef = prop.type
            val propNullable = typeRef.actual().isMarkedNullable
            if (isEmbeddedDataClass(prop)) {
                if (typeRef.isInaccessibleDataClass()) return@forEach

                val referencedDecl = typeRef.actual().declaration as? KSClassDeclaration
                if (referencedDecl != null) generateMetamodelArtifacts(referencedDecl, resolver)

                val childMetaClass = names.type(metamodelTypeName(typeRef, propNullable))
                val unique = if (isUniqueForeignKey(classDeclaration, prop)) uniqueSuffix(typeRef) else ""
                builder.append("        /** Represents the $className.$fieldName record. */\n")
                builder.append(
                    "        val $fieldRef: $childMetaClass$unique<$className> = " +
                        "$modelRef.$fieldRef\n",
                )
            } else if (isRefType(typeRef)) {
                val refMetaClassName = names.type(generatedTypeName(typeRef, "RefMetamodel"))
                val valueKotlinTypeName = getKotlinValueTypeName(typeRef, names) // V (keep Ref)
                builder.append("        /** Represents the $className.$fieldName reference. */\n")
                builder.append(
                    "        val $fieldRef: $refMetaClassName<$className, $valueKotlinTypeName> = " +
                        "$modelRef.$fieldRef\n",
                )
            } else {
                val kotlinTypeName = addressedTypeName(prop, names) // E (unwrap Ref)
                val valueKotlinTypeName = getKotlinValueTypeName(typeRef, names) // V (keep Ref)
                val unique = isEffectivelyUniqueField(prop)
                val baseClass = leafClassName(unique)
                builder.append("        /** Represents the $className.$fieldName field. */\n")
                builder.append(
                    "        val $fieldRef: $baseClass<$className, $kotlinTypeName, $valueKotlinTypeName> = " +
                        "$modelRef.$fieldRef\n",
                )
            }
        }
        queryColumns(classDeclaration).forEach { queryColumn ->
            val fieldRef = escaped(queryColumn.field)
            val kotlinTypeName = queryColumnTypeName(queryColumn, names)
            val valueKotlinTypeName = queryColumnValueTypeName(queryColumn, names, forceNullableChain = false)
            builder.append("        /** Represents the ${queryColumn.field} query column of $className. */\n")
            builder.append(
                "        val $fieldRef: ${leafClassName(false)}<$className, $kotlinTypeName, $valueKotlinTypeName> = " +
                    "$modelRef.$fieldRef\n",
            )
        }

        if (builder.isNotEmpty()) builder.setLength(builder.length - 1)
        return builder.toString()
    }

    private fun buildClassFields(
        classDeclaration: KSClassDeclaration,
        names: SourceNames,
        forceNullableChain: Boolean,
    ): String {
        val builder = StringBuilder()
        getModelProperties(classDeclaration).forEach { prop ->
            val fieldRef = escaped(prop.simpleName.asString())
            val typeRef = prop.type
            val propNullable = typeRef.actual().isMarkedNullable
            if (isEmbeddedDataClass(prop)) {
                if (typeRef.isInaccessibleDataClass()) return@forEach
                val childType = names.type(metamodelTypeName(typeRef, forceNullableChain || propNullable))
                val unique = if (isUniqueForeignKey(classDeclaration, prop)) uniqueSuffix(typeRef) else ""
                builder.append("    val $fieldRef: $childType$unique<T>\n")
            } else if (isRefType(typeRef)) {
                val refMetaClassName = names.type(generatedTypeName(typeRef, "RefMetamodel"))
                val valueKotlinTypeName = getKotlinValueTypeName(typeRef, names) // V (keep Ref)
                val v = if (forceNullableChain) ensureNullable(valueKotlinTypeName) else valueKotlinTypeName
                builder.append("    val $fieldRef: $refMetaClassName<T, $v>\n")
            } else {
                val kotlinTypeName = addressedTypeName(prop, names) // E
                val valueKotlinTypeName = getKotlinValueTypeName(typeRef, names) // V
                val v = if (forceNullableChain) ensureNullable(valueKotlinTypeName) else valueKotlinTypeName
                val unique = isEffectivelyUniqueField(prop)
                val isData = classDeclaration.implementsInterface(DATA)
                val baseClass = leafClassName(!isData || unique)
                builder.append("    val $fieldRef: $baseClass<T, $kotlinTypeName, $v>\n")
            }
        }
        queryColumns(classDeclaration).forEach { queryColumn ->
            val kotlinTypeName = queryColumnTypeName(queryColumn, names)
            val valueKotlinTypeName = queryColumnValueTypeName(queryColumn, names, forceNullableChain)
            builder.append(
                "    val ${escaped(queryColumn.field)}: ${leafClassName(false)}" +
                    "<T, $kotlinTypeName, $valueKotlinTypeName>\n",
            )
        }
        return builder.toString()
    }

    private fun initClassFields(
        classDeclaration: KSClassDeclaration,
        names: SourceNames,
        metaClassName: String,
        forceNullableChain: Boolean,
    ): String {
        val builder = StringBuilder()

        getModelProperties(classDeclaration).forEach { prop ->
            val fieldName = prop.simpleName.asString()
            val fieldRef = escaped(fieldName)
            val typeRef = prop.type
            val propNullable = typeRef.actual().isMarkedNullable

            if (isEmbeddedDataClass(prop)) {
                if (typeRef.isInaccessibleDataClass()) return@forEach

                val isChildData = isDataType(prop)
                // Validate: @PK, @FK, and @UK are not supported on inline record fields. Both chain variants walk
                // the same properties; only the base pass reports, so a diagnostic prints once.
                if (!forceNullableChain && !classDeclaration.implementsInterface(DATA)) {
                    reportInlineKeyAnnotations(prop)
                }
                val inlineFlag = if (isChildData) "false" else "true"
                val childMetaClassName = names.expression(metamodelTypeName(typeRef, forceNullableChain || propNullable))

                val effectiveGetterExpr = if (forceNullableChain) {
                    "{ t: T -> this@$metaClassName.getValue(t)?.$fieldRef }"
                } else {
                    "{ t: T -> this@$metaClassName.getValue(t).$fieldRef }"
                }
                if (!isChildData && isEffectivelyUniqueField(prop)) {
                    val nullsDistinct = getNullsDistinct(prop)
                    val referencedDecl = typeRef.actual().declaration as? KSClassDeclaration
                    if (!forceNullableChain &&
                        nullsDistinct &&
                        referencedDecl != null &&
                        hasNullableLeaf(referencedDecl) &&
                        reportsNullableKey(prop)
                    ) {
                        logger.warn(
                            "Unique key field '$fieldName' has nullable constituent fields. " +
                                "Scrolling (scroll/scrollAfter/scrollBefore) will be rejected at runtime. " +
                                "Consider making constituent fields non-nullable, or setting @UK(nullsDistinct = false) " +
                                "if the database constraint prevents duplicate NULLs. " +
                                "Suppress with @Suppress(\"$NULLABLE_UNIQUE_KEY\") where the design is intended.",
                            prop,
                        )
                    }
                    builder.append(
                        "        this.$fieldRef = $childMetaClassName(" +
                            "subPath, fieldBase + \"${literal(fieldName)}\", $inlineFlag, this, " +
                            "$effectiveGetterExpr, $nullsDistinct)\n",
                    )
                } else if (!isChildData) {
                    // Inline (non-Data) record: getter must be inside parens (nullable param follows in constructor).
                    builder.append(
                        "        this.$fieldRef = $childMetaClassName(" +
                            "subPath, fieldBase + \"${literal(fieldName)}\", $inlineFlag, this, " +
                            "$effectiveGetterExpr)\n",
                    )
                } else if (isUniqueForeignKey(classDeclaration, prop)) {
                    // A unique foreign key: the key variant, which takes whether the key admits duplicate NULLs.
                    val nullable = propNullable && getNullsDistinct(prop)
                    if (!forceNullableChain && nullable && reportsNullableKey(prop)) {
                        logger.warn(
                            "Unique key field '$fieldName' is nullable. " +
                                "Scrolling (scroll/scrollAfter/scrollBefore) will be rejected at runtime. " +
                                "Consider making the field non-nullable, or setting @UK(nullsDistinct = false) " +
                                "if the database constraint prevents duplicate NULLs. " +
                                "Suppress with @Suppress(\"$NULLABLE_UNIQUE_KEY\") where the design is intended.",
                            prop,
                        )
                    }
                    builder.append(
                        "        this.$fieldRef = $childMetaClassName${uniqueSuffix(typeRef)}(" +
                            "subPath, fieldBase + \"${literal(fieldName)}\", $inlineFlag, this, " +
                            "$effectiveGetterExpr, $nullable)\n",
                    )
                } else {
                    // Data (FK) record: trailing lambda syntax still works.
                    builder.append(
                        "        this.$fieldRef = $childMetaClassName(" +
                            "subPath, fieldBase + \"${literal(fieldName)}\", $inlineFlag, this) $effectiveGetterExpr\n",
                    )
                }
            } else if (isRefType(typeRef)) {
                // A reference: the reference metamodel selects the foreign key column (its getValue returns the Ref)
                // and exposes navigation-only children beyond the reference. The getter yields the Ref value directly.
                val refMetaClassName = names.expression(generatedTypeName(typeRef, "RefMetamodel"))
                val refGetterExpr = if (forceNullableChain) {
                    "{ t: T -> this@$metaClassName.getValue(t)?.$fieldRef }"
                } else {
                    "{ t: T -> this@$metaClassName.getValue(t).$fieldRef }"
                }
                builder.append(
                    "        this.$fieldRef = $refMetaClassName(" +
                        "subPath, fieldBase + \"${literal(fieldName)}\", false, this, $refGetterExpr)\n",
                )
            } else {
                val javaTypeName = addressedClass(prop, names) // E (unwrap Ref)
                val kotlinTypeName = addressedTypeName(prop, names) // E (unwrap Ref)
                val valueKotlinTypeName = getKotlinValueTypeName(typeRef, names) // V (keep Ref)
                val v = if (forceNullableChain) ensureNullable(valueKotlinTypeName) else valueKotlinTypeName

                val readRecords =
                    "val ra = this@$metaClassName.getValue(a)\n" +
                        "                val rb = this@$metaClassName.getValue(b)\n"

                val leftValue = if (forceNullableChain) "ra?.$fieldRef" else "ra.$fieldRef"
                val rightValue = if (forceNullableChain) "rb?.$fieldRef" else "rb.$fieldRef"

                val isSameExpr = sameExpr(leftValue, rightValue, typeRef, forceNullableChain)
                val isIdenticalExpr = identicalExpr(leftValue, rightValue, typeRef, forceNullableChain)

                val getValueBody = if (forceNullableChain) {
                    "            override fun getValue(record: T): $v =\n" +
                        "                this@$metaClassName.getValue(record)?.$fieldRef\n"
                } else {
                    "            override fun getValue(record: T): $v =\n" +
                        "                this@$metaClassName.getValue(record).$fieldRef\n"
                }
                val unique = isEffectivelyUniqueField(prop)
                val isData = classDeclaration.implementsInterface(DATA)
                // Validate: @PK, @FK, and @UK are not supported on inline record fields. Both chain variants walk
                // the same properties; only the base pass reports, so a diagnostic prints once.
                if (!forceNullableChain && !isData) {
                    reportInlineKeyAnnotations(prop)
                }
                val effectivelyNullable = if (!isData) {
                    // Leaf of a compound key: report raw field nullability for runtime derivation.
                    isEffectivelyNullable(prop)
                } else if (unique) {
                    val nullable = isEffectivelyNullable(prop)
                    val nullsDistinct = getNullsDistinct(prop)
                    val result = nullable && nullsDistinct
                    if (!forceNullableChain && result && reportsNullableKey(prop)) {
                        logger.warn(
                            "Unique key field '$fieldName' is nullable. " +
                                "Scrolling (scroll/scrollAfter/scrollBefore) will be rejected at runtime. " +
                                "Consider making the field non-nullable, or setting @UK(nullsDistinct = false) " +
                                "if the database constraint prevents duplicate NULLs. " +
                                "Suppress with @Suppress(\"$NULLABLE_UNIQUE_KEY\") where the design is intended.",
                            prop,
                        )
                    }
                    result
                } else {
                    false
                }
                val baseClass = leafClassName(!isData || unique)
                val constructorArgs = if (!isData || unique) {
                    "$javaTypeName, subPath, fieldBase + \"${literal(fieldName)}\", ${isInlineValue(prop)}, this, true, $effectivelyNullable"
                } else {
                    "$javaTypeName, subPath, fieldBase + \"${literal(fieldName)}\", ${isInlineValue(prop)}, this"
                }
                builder.append(
                    "        this.$fieldRef = object : $baseClass<T, $kotlinTypeName, $v>(" +
                        "$constructorArgs" +
                        ") {\n" +
                        getValueBody +
                        "\n" +
                        "            override fun isIdentical(a: T, b: T): Boolean {\n" +
                        "                $readRecords" +
                        "                return $isIdenticalExpr\n" +
                        "            }\n\n" +
                        "            override fun isSame(a: T, b: T): Boolean {\n" +
                        "                $readRecords" +
                        "                return $isSameExpr\n" +
                        "            }\n" +
                        "        }\n",
                )
            }
        }
        // A data class instance holds no value for a query column, so the value methods throw.
        val className = nestedName(classDeclaration)
        queryColumns(classDeclaration).forEach { queryColumn ->
            val fieldName = queryColumn.field
            val kotlinTypeName = queryColumnTypeName(queryColumn, names)
            val valueKotlinTypeName = queryColumnValueTypeName(queryColumn, names, forceNullableChain)
            val javaTypeName = javaTypeNameOf(queryColumn.type, names)
            val failure = "throw UnsupportedOperationException(" +
                "\"$className.${literal(fieldName)} is a query column; a record holds no value for it.\")"
            builder.append(
                "        this.${escaped(fieldName)} = object : " +
                    "${leafClassName(false)}<T, $kotlinTypeName, $valueKotlinTypeName>(" +
                    "$javaTypeName, subPath, fieldBase + \"${literal(fieldName)}\", false, this) {\n" +
                    "            override fun getValue(record: T): $valueKotlinTypeName = $failure\n\n" +
                    "            override fun isIdentical(a: T, b: T): Boolean = $failure\n\n" +
                    "            override fun isSame(a: T, b: T): Boolean = $failure\n" +
                    "        }\n",
            )
        }

        if (builder.isNotEmpty()) builder.setLength(builder.length - 1)
        return builder.toString()
    }

    /**
     * Ensure we also generate metamodels for referenced data classes when reached via metamodel class generation,
     * not only when building the "_" interface.
     */
    private fun generateReferencedDataClassMetamodels(
        classDeclaration: KSClassDeclaration,
        resolver: Resolver,
    ) {
        getModelProperties(classDeclaration).forEach { prop ->
            val typeRef = prop.type

            if (isRefType(typeRef)) {
                // A Ref<X> field needs a reference metamodel for X and navigation-only metamodels beyond it.
                val refTarget = unwrapRef(typeRef).actual().declaration as? KSClassDeclaration ?: return@forEach
                generateReferenceArtifacts(refTarget, resolver)
                return@forEach
            }
            if (!isEmbeddedDataClass(prop)) return@forEach
            if (typeRef.isInaccessibleDataClass()) return@forEach

            val referencedDecl = typeRef.actual().declaration as? KSClassDeclaration ?: return@forEach
            generateMetamodelArtifacts(referencedDecl, resolver)
        }
    }

    // ---- Reference and navigation-only metamodel generation ----

    private fun generateReferenceArtifacts(refTarget: KSClassDeclaration, resolver: Resolver) {
        val qualifiedName = refTarget.qualifiedName?.asString() ?: return
        if (generatedReferenceMetamodels.add(qualifiedName)) {
            generateReferenceMetamodelClass(refTarget, resolver)
        }
        generateNavigableArtifacts(refTarget, resolver)
    }

    private fun generateNavigableArtifacts(classDeclaration: KSClassDeclaration, resolver: Resolver) {
        val qualifiedName = classDeclaration.qualifiedName?.asString() ?: return
        if (!generatedNavigableMetamodels.add(qualifiedName)) return
        navPath.add(qualifiedName)
        try {
            generateNavigableMetamodelClass(classDeclaration, resolver)
            getNavigableProperties(classDeclaration).forEach { prop ->
                val typeRef = prop.type
                if (isRefType(typeRef)) {
                    val child = unwrapRef(typeRef).actual().declaration as? KSClassDeclaration ?: return@forEach
                    generateNavigableArtifacts(child, resolver)
                } else if (isEmbeddedDataClass(prop) && !typeRef.isInaccessibleDataClass()) {
                    val child = typeRef.actual().declaration as? KSClassDeclaration ?: return@forEach
                    generateNavigableArtifacts(child, resolver)
                }
            }
        } finally {
            navPath.remove(qualifiedName)
        }
    }

    /**
     * Returns whether navigating into [typeRef] would re-enter a type already being expanded, which would make eager
     * construction of the generated metamodels recurse forever. Such a child is emitted as a navigation leaf.
     */
    private fun isCyclicNavChild(typeRef: KSTypeReference): Boolean {
        val target = if (isRefType(typeRef)) unwrapRef(typeRef) else typeRef
        val qualifiedName = target.actual().declaration.qualifiedName?.asString() ?: return false
        return navPath.contains(qualifiedName)
    }

    private fun buildNavClassFields(classDeclaration: KSClassDeclaration, names: SourceNames): String {
        val builder = StringBuilder()
        val className = nestedName(classDeclaration)
        getNavigableProperties(classDeclaration).forEach { prop ->
            val fieldName = prop.simpleName.asString()
            val fieldRef = escaped(fieldName)
            val typeRef = prop.type
            val record = isEmbeddedDataClass(prop) && !isRefType(typeRef)
            val ref = isRefType(typeRef)
            if (record && typeRef.isInaccessibleDataClass()) return@forEach
            builder.append("    /** Represents navigation to $className.$fieldName. */\n")
            if ((record || ref) && !isCyclicNavChild(typeRef)) {
                val navClassName = names.type(generatedTypeName(typeRef, "NavigableMetamodel"))
                builder.append("    val $fieldRef: $navClassName<T>\n")
            } else {
                // Scalar column, or a cyclic navigation edge broken to a leaf.
                val kotlinTypeName = addressedTypeName(prop, names)
                builder.append("    val $fieldRef: st.orm.AbstractNavigableMetamodel<T, $kotlinTypeName>\n")
            }
        }
        queryColumns(classDeclaration).forEach { queryColumn ->
            val kotlinTypeName = queryColumnTypeName(queryColumn, names)
            builder.append("    /** Represents navigation to the ${queryColumn.field} query column of $className. */\n")
            builder.append("    val ${escaped(queryColumn.field)}: st.orm.AbstractNavigableMetamodel<T, $kotlinTypeName>\n")
        }
        return builder.toString()
    }

    private fun initNavClassFields(classDeclaration: KSClassDeclaration, names: SourceNames): String {
        val builder = StringBuilder()
        getNavigableProperties(classDeclaration).forEach { prop ->
            val fieldName = prop.simpleName.asString()
            val fieldRef = escaped(fieldName)
            val typeRef = prop.type
            val record = isEmbeddedDataClass(prop) && !isRefType(typeRef)
            val ref = isRefType(typeRef)
            if (record && typeRef.isInaccessibleDataClass()) return@forEach
            if ((record || ref) && !isCyclicNavChild(typeRef)) {
                val navClassName = names.expression(generatedTypeName(typeRef, "NavigableMetamodel"))
                val inlineFlag = if (record && !isDataType(prop)) "true" else "false"
                builder.append(
                    "        this.$fieldRef = $navClassName(subPath, fieldBase + \"${literal(fieldName)}\", $inlineFlag, this)\n",
                )
            } else {
                // Scalar column, or a cyclic navigation edge broken to a leaf so eager construction terminates.
                val javaTypeName = addressedClass(prop, names)
                val kotlinTypeName = addressedTypeName(prop, names)
                builder.append(
                    "        this.$fieldRef = object : st.orm.AbstractNavigableMetamodel<T, $kotlinTypeName>(" +
                        "$javaTypeName, subPath, fieldBase + \"${literal(fieldName)}\", ${isInlineValue(prop)}, this) {}\n",
                )
            }
        }
        queryColumns(classDeclaration).forEach { queryColumn ->
            val fieldName = queryColumn.field
            val kotlinTypeName = queryColumnTypeName(queryColumn, names)
            val javaTypeName = javaTypeNameOf(queryColumn.type, names)
            builder.append(
                "        this.${escaped(fieldName)} = object : st.orm.AbstractNavigableMetamodel<T, $kotlinTypeName>(" +
                    "$javaTypeName, subPath, fieldBase + \"${literal(fieldName)}\", false, this) {}\n",
            )
        }
        if (builder.isNotEmpty()) builder.setLength(builder.length - 1)
        return builder.toString()
    }

    private fun generateNavigableMetamodelClass(classDeclaration: KSClassDeclaration, resolver: Resolver) {
        val metaClassName = escaped(generatedName(classDeclaration, "NavigableMetamodel"))
        val names = sourceNames(classDeclaration, resolver)
        val className = names.local(nestedName(classDeclaration))
        val classLiteral = names.classLiteral(qualifiedNameOf(classDeclaration), className)
        val navFields = buildNavClassFields(classDeclaration, names)
        val initFields = initNavClassFields(classDeclaration, names)
        createClassFile(classDeclaration, "NavigableMetamodel").use { writer ->
            writer.write(
                """
                |${names.header("st.orm.Navigable", "st.orm.AbstractNavigableMetamodel", GENERATED)}
                |/**
                | * Navigation-only metamodel for $className, used to navigate beyond a reference boundary.
                | */
                |@Generated("${this::class.java.name}")
                |${visibility(classDeclaration)}class $metaClassName<T : st.orm.Data>(
                |    path: String,
                |    field: String,
                |    inline: Boolean,
                |    parent: Navigable<T, *>,
                |) : AbstractNavigableMetamodel<T, $className>($classLiteral, path, field, inline, parent) {
                |
                |$navFields
                |    init {
                |        val subPath = if (inline) path else if (field.isEmpty()) path else if (path.isEmpty()) field else "${'$'}path.${'$'}field"
                |        val fieldBase = if (inline) if (field.isEmpty()) "" else "${'$'}field." else ""
                |
                |$initFields
                |    }
                |
                |    constructor(field: String, parent: Navigable<T, *>) : this("", field, false, parent)
                |}
                """.trimMargin(),
            )
        }
    }

    private fun generateReferenceMetamodelClass(classDeclaration: KSClassDeclaration, resolver: Resolver) {
        val metaClassName = escaped(generatedName(classDeclaration, "RefMetamodel"))
        val names = sourceNames(classDeclaration, resolver)
        val className = names.local(nestedName(classDeclaration))
        val classLiteral = names.classLiteral(qualifiedNameOf(classDeclaration), className)
        val getter = names.member("getter")
        val refType = "st.orm.Ref<$className>"
        val navFields = buildNavClassFields(classDeclaration, names)
        val initFields = initNavClassFields(classDeclaration, names)
        createClassFile(classDeclaration, "RefMetamodel").use { writer ->
            writer.write(
                """
                |${names.header(METAMODEL, ABSTRACT_METAMODEL, GENERATED)}
                |/**
                | * Reference metamodel for $className: selects the foreign key column and navigates beyond the reference.
                | * The value is nullable where the reference, or a record on the path to it, can be absent.
                | */
                |@Generated("${this::class.java.name}")
                |${visibility(classDeclaration)}class $metaClassName<T : st.orm.Data, V : $refType?>(
                |    path: String,
                |    field: String,
                |    inline: Boolean,
                |    parent: Metamodel<T, *>,
                |    private val $getter: (T) -> V,
                |) : AbstractMetamodel<T, $className, V>($classLiteral, path, field, inline, parent) {
                |
                |    override fun getValue(record: T): V = $getter(record)
                |
                |    override fun isIdentical(a: T, b: T): Boolean = $getter(a) === $getter(b)
                |
                |    override fun isSame(a: T, b: T): Boolean = $getter(a) == $getter(b)
                |
                |$navFields
                |    init {
                |        val subPath = if (inline) path else if (field.isEmpty()) path else if (path.isEmpty()) field else "${'$'}path.${'$'}field"
                |        val fieldBase = if (inline) if (field.isEmpty()) "" else "${'$'}field." else ""
                |
                |$initFields
                |    }
                |}
                """.trimMargin(),
            )
        }
    }

    /**
     * Rejects components that are declared with a value class, of the class itself and of the data classes it embeds. The
     * constructor and the properties of the class have the type the value class wraps, under other names. A value that is
     * stored as a single column, such as a `@Json` column, can hold a value class.
     */
    private fun checkValueClasses(classDeclaration: KSClassDeclaration) {
        if (!checkedForValueClasses.add(qualifiedNameOf(classDeclaration))) return
        getDeclaredProperties(classDeclaration).forEach { prop ->
            val type = prop.type.actual().declaration as KSClassDeclaration
            if (type.isValueClass()) {
                val typeName = type.simpleName.asString()
                logger.error(
                    "${nestedName(classDeclaration)}.${prop.simpleName.asString()} has the value class $typeName as its type, " +
                        "which a component cannot have. Declare it with the type that $typeName wraps.",
                    prop,
                )
            } else if (isEmbeddedDataClass(prop)) {
                checkValueClasses(type)
            }
        }
    }

    /**
     * Rejects cycles in the graph of non-Ref record properties. The generated metamodels construct their
     * record-typed children eagerly, so a cycle that does not cross a `Ref` boundary fails at class initialization.
     * The engine states the same rule at template level for self-references: a foreign key cycle must be marked as
     * `Ref` to be loadable.
     */
    private fun checkRecordCycles(classDeclaration: KSClassDeclaration) {
        val qualifiedName = classDeclaration.qualifiedName?.asString() ?: return
        if (!checkedForRecordCycles.add(qualifiedName)) return
        recordCyclePath.add(qualifiedName)
        try {
            getModelProperties(classDeclaration).forEach { prop ->
                val typeRef = prop.type
                if (!isEmbeddedDataClass(prop) || isRefType(typeRef) || typeRef.isInaccessibleDataClass()) return@forEach
                val child = typeRef.actual().declaration as? KSClassDeclaration ?: return@forEach
                val childQualifiedName = child.qualifiedName?.asString() ?: return@forEach
                if (childQualifiedName in recordCyclePath) {
                    val cycle = renderCycle(childQualifiedName)
                    if (child.implementsInterface(DATA)) {
                        logger.error(
                            "Cycle of non-Ref foreign keys: $cycle. " +
                                "A foreign key cycle must cross a Ref boundary to be loadable. " +
                                "Mark one of the foreign keys as Ref (for example Ref<${nestedName(child)}>) " +
                                "to break the cycle.",
                            prop,
                        )
                    } else {
                        logger.error(
                            "Cycle of inline records: $cycle. " +
                                "An inline record embeds its fields in the enclosing table, so a cycle cannot " +
                                "be modeled.",
                            prop,
                        )
                    }
                } else {
                    checkRecordCycles(child)
                }
            }
        } finally {
            recordCyclePath.remove(qualifiedName)
        }
    }

    /**
     * Renders the members of the detected cycle: the tail of the current walk from the type the cycle re-enters,
     * closed by naming that type again.
     */
    private fun renderCycle(cycleStart: String): String = (recordCyclePath.dropWhile { it != cycleStart } + cycleStart)
        .joinToString(" -> ") { it.substringAfterLast('.') }

    private fun generateMetamodelArtifacts(classDeclaration: KSClassDeclaration, resolver: Resolver) {
        val qualifiedName = classDeclaration.qualifiedName?.asString() ?: return
        checkRecordCycles(classDeclaration)
        if (checkedProjections.add(qualifiedName)) {
            projectionSources.check(classDeclaration)
        }

        // Always generate classes (both variants) once.
        if (processedClasses.add(qualifiedName)) {
            generateMetamodelClass(classDeclaration, forceNullableChain = false, resolver)
            generateMetamodelClass(classDeclaration, forceNullableChain = true, resolver)
            generateInstantiator(classDeclaration, resolver)
        }

        // Only generate interface if this type implements Data.
        if (classDeclaration.implementsInterface(DATA) && processedInterfaces.add(qualifiedName)) {
            generateMetamodelInterface(classDeclaration, resolver)
        }

        // Recurse into referenced data classes only once per type to avoid cycles.
        if (expandedReferencedTypes.add(qualifiedName)) {
            generateReferencedDataClassMetamodels(classDeclaration, resolver)
        }
    }

    /**
     * Generates an `Instantiator` implementation that invokes the data class's primary constructor directly,
     * allowing the runtime to construct instances without reflection (no reflection configuration for native
     * images, no `opens` clauses for modular applications).
     *
     * Only non-generic data classes that generated code can reach are supported (see [isInaccessible]); other types
     * fall back to reflective construction at runtime.
     */
    private fun generateInstantiator(classDeclaration: KSClassDeclaration, resolver: Resolver) {
        if (!classDeclaration.isDataClass() ||
            isInaccessible(classDeclaration) ||
            classDeclaration.typeParameters.isNotEmpty()
        ) {
            return
        }
        val primaryConstructor = classDeclaration.primaryConstructor ?: return
        val instantiatorName = generatedName(classDeclaration, "Instantiator")
        val names = sourceNames(classDeclaration, emptySet(), resolver)
        val className = names.local(nestedName(classDeclaration))
        // The type of a property holds the arguments of the type an alias stands for, the one of a parameter those of the alias.
        val propertyTypes = classDeclaration.getDeclaredProperties().associate { it.simpleName.asString() to it.type }
        val arguments = primaryConstructor.parameters.mapIndexed { index, parameter ->
            val type = propertyTypes[parameter.name?.asString()] ?: parameter.type
            "        args[$index] as ${getKotlinValueTypeName(type, names)}"
        }.joinToString(",\n")
        val componentNames = primaryConstructor.parameters.map { it.name?.asString() ?: return }
        val components = componentNames.joinToString(",\n") { "        instance.${escaped(it)}" }
        createClassFile(classDeclaration, "Instantiator").use { writer ->
            writer.write(
                """
                |${names.header(GENERATED)}
                |/**
                | * Instantiator for $className; constructs instances without reflection.
                | */
                |@Generated("st.orm.metamodel.MetamodelProcessor")
                |${visibility(classDeclaration)}class ${escaped(instantiatorName)} : st.orm.mapping.Instantiator<$className> {
                |
                |    override fun type(): Class<$className> = $className::class.java
                |
                |    @Suppress("UNCHECKED_CAST")
                |    override fun instantiate(args: Array<Any?>): $className = $className(
                |$arguments
                |    )
                |
                |    override fun deconstruct(instance: $className): Array<Any?> = arrayOf(
                |$components
                |    )
                |}
                """.trimMargin(),
            )
        }
        val qualifiedInstantiatorName = SourceNames.qualify(classDeclaration.packageName.asString(), instantiatorName)
        generatedInstantiators.add(qualifiedInstantiatorName to classDeclaration.containingFile)
    }

    /**
     * Registers the generated instantiators in `META-INF/services/st.orm.mapping.Instantiator`, allowing the
     * runtime to discover them through the `ServiceLoader` and construct records without reflection.
     */
    override fun finish() {
        writeMetamodelFiles(pendingMetamodelFiles.keys.toList())
        if (generatedInstantiators.isEmpty()) {
            return
        }
        val originatingFiles = generatedInstantiators.mapNotNull { it.second }.distinct()
        val file = codeGenerator.createNewFileByPath(
            dependencies = Dependencies(true, *originatingFiles.toTypedArray()),
            path = "META-INF/services/st.orm.mapping.Instantiator",
            extensionName = "",
        )
        OutputStreamWriter(file).use { writer ->
            generatedInstantiators.forEach { (name, _) -> writer.write("$name\n") }
        }
    }

    /**
     * Renders the `_` metamodel of the class and queues its top-level declaration's file. A top-level class's `_` is
     * named `X_`; the `_` of a nested class is named after the class alone and declared inside the `_` of its enclosing
     * class (`Clinic_.Pet_`).
     */
    private fun generateMetamodelInterface(classDeclaration: KSClassDeclaration, resolver: Resolver) {
        val qualifiedName = classDeclaration.qualifiedName?.asString() ?: return
        val names = metamodelFileNames(topLevelDeclaration(classDeclaration), resolver)
        val className = names.type(qualifiedName)
        val classLiteral = names.classLiteral(qualifiedName)
        val metaInterfaceName = "${classDeclaration.simpleName.asString()}_"
        val fields = buildInterfaceFields(classDeclaration, className, names, resolver)
        metamodelInterfaces[qualifiedName] = { keyword ->
            """
            |/**
            | * Metamodel for $className.
            | */
            |@Suppress("ClassName")
            |@Generated("${this::class.java.name}")
            |$keyword $metaInterfaceName : Metamodel<$className, $className> {
            |    /**
            |     * The root metamodel of $className, which names the row itself: a comparison on it compares the
            |     * primary key, as a comparison on a foreign key path compares the foreign key.
            |     */
            |    companion object${names.companion()} : AbstractMetamodel<$className, $className, $className>($classLiteral) {
            |        override fun getValue(record: $className): $className = record
            |
            |        override fun isIdentical(a: $className, b: $className): Boolean = a === b
            |
            |        override fun isSame(a: $className, b: $className): Boolean =
            |            ${names.importedExpression(METAMODEL)}.root($classLiteral).isSame(a, b)
            |
            |$fields
            |    }
            """.trimMargin()
        }
        val topLevel = topLevelDeclaration(classDeclaration)
        val topLevelName = topLevel.qualifiedName?.asString() ?: return
        if (topLevelName in writtenMetamodelFiles) {
            logger.error(
                "The metamodel file of ${topLevel.simpleName.asString()} is already written, so the metamodel of " +
                    "$qualifiedName cannot be added to it.",
                classDeclaration,
            )
            return
        }
        if (pendingMetamodelFiles.put(topLevelName, topLevel) == null) {
            val fileName = "${topLevel.simpleName.asString()}_"
            resolver.getClassDeclarationByName(SourceNames.qualify(topLevel.packageName.asString(), fileName))
                ?.takeIf { it.containingFile != null }
                ?.let { reportTakenName(it, topLevel, fileName) }
        }
    }

    /** Returns the top-level declaration the class is nested in, or the class itself when it is top-level. */
    private fun topLevelDeclaration(classDeclaration: KSClassDeclaration): KSClassDeclaration {
        var current = classDeclaration
        while (true) {
            current = current.parentDeclaration as? KSClassDeclaration ?: return current
        }
    }

    /** Writes the `_` file of each of the named pending top-level declarations. */
    private fun writeMetamodelFiles(topLevelNames: List<String>) {
        for (topLevelName in topLevelNames) {
            val topLevel = pendingMetamodelFiles.remove(topLevelName) ?: continue
            val declaration = renderMetamodelDeclaration(topLevel) ?: continue
            writtenMetamodelFiles.add(topLevelName)
            createFile(topLevel, "${topLevel.simpleName.asString()}_").use { writer ->
                writer.write(
                    metamodelFileNames.getValue(topLevelName)
                        .header(METAMODEL, ABSTRACT_METAMODEL, ABSTRACT_KEY_METAMODEL, GENERATED) + "\n" + declaration,
                )
            }
        }
    }

    /**
     * Renders the `_` declaration of the class with the `_` declarations of its nested classes inside it, or null
     * when neither the class nor a class nested in it has one. A class without a `_` of its own that holds nested
     * ones gets a container interface of the same name.
     */
    private fun renderMetamodelDeclaration(classDeclaration: KSClassDeclaration): String? {
        val own = classDeclaration.qualifiedName?.asString()?.let { metamodelInterfaces[it] }
        val nested = classDeclaration.declarations.filterIsInstance<KSClassDeclaration>()
            .mapNotNull { nestedClass -> renderMetamodelDeclaration(nestedClass)?.let { nestedClass to it } }
            .toMap()
        if (own == null && nested.isEmpty()) return null
        val keyword = metamodelKeyword(classDeclaration, nested.keys)
        val nestedBlock = nested.values.joinToString("\n\n") { declaration ->
            declaration.lines().joinToString("\n") { line -> if (line.isEmpty()) line else "    $line" }
        }
        if (own != null) {
            return if (nested.isEmpty()) "${own(keyword)}\n}" else "${own(keyword)}\n\n$nestedBlock\n}"
        }
        val className = if (classDeclaration.parentDeclaration != null) {
            classDeclaration.qualifiedName?.asString() ?: nestedName(classDeclaration)
        } else {
            nestedName(classDeclaration)
        }
        return """
            |/**
            | * Metamodels of the types nested in $className.
            | */
            |@Suppress("ClassName")
            |@Generated("${this::class.java.name}")
            |$keyword ${classDeclaration.simpleName.asString()}_ {
        """.trimMargin() + "\n$nestedBlock\n}"
    }

    /**
     * Returns the modifiers and the keyword of the `_` declaration of a class, given the nested classes that have theirs
     * inside it. An interface cannot hold an internal declaration, so a visible one that needs to is an abstract class.
     */
    private fun metamodelKeyword(classDeclaration: KSClassDeclaration, nested: Set<KSClassDeclaration>): String {
        val enclosing = classDeclaration.parentDeclaration as? KSClassDeclaration
        return when {
            enclosing != null && visibility(enclosing).isNotEmpty() -> "interface"
            Modifier.INTERNAL in classDeclaration.modifiers -> "internal interface"
            nested.any { Modifier.INTERNAL in it.modifiers } -> "abstract class"
            else -> "interface"
        }
    }

    private fun buildFlattenMethod(classDeclaration: KSClassDeclaration, metaClassName: String, isDataRoot: Boolean): String {
        if (isDataRoot) {
            // A Data node names its own column(s): at the root it names the table, as a foreign key field it names
            // the foreign key column(s) on the referencing table. Column resolution expands it, so flatten does not
            // recurse into the referenced table.
            return "    override fun flatten(): kotlin.collections.List<Metamodel<T, *>> {\n" +
                "        return listOf(this)\n" +
                "    }"
        }
        var hasInlineSubRecords = false
        val fieldNames = mutableListOf<String>()
        val fieldIsInline = mutableListOf<Boolean>()

        getModelProperties(classDeclaration).forEach { prop ->
            val fieldName = prop.simpleName.asString()
            val typeRef = prop.type

            if (isEmbeddedDataClass(prop)) {
                if (typeRef.isInaccessibleDataClass()) return@forEach
                val inline = !isDataType(prop)
                fieldNames.add(fieldName)
                fieldIsInline.add(inline)
                if (inline) hasInlineSubRecords = true
            } else {
                fieldNames.add(fieldName)
                fieldIsInline.add(false)
            }
        }

        val builder = StringBuilder()
        builder.append("    override fun flatten(): kotlin.collections.List<Metamodel<T, *>> {\n")

        if (!hasInlineSubRecords) {
            builder.append("        return listOf(")
            fieldNames.forEachIndexed { index, name ->
                if (index > 0) builder.append(", ")
                builder.append("this.${escaped(name)}")
            }
            builder.append(")\n")
        } else {
            builder.append("        return buildList {\n")
            fieldNames.forEachIndexed { index, name ->
                if (fieldIsInline[index]) {
                    builder.append("            addAll(this@$metaClassName.${escaped(name)}.flatten())\n")
                } else {
                    builder.append("            add(this@$metaClassName.${escaped(name)})\n")
                }
            }
            builder.append("        }\n")
        }

        builder.append("    }")
        return builder.toString()
    }

    private fun generateMetamodelClass(classDeclaration: KSClassDeclaration, forceNullableChain: Boolean, resolver: Resolver) {
        val isDataRoot = classDeclaration.implementsInterface(DATA)
        val role = metamodelRole(forceNullableChain)
        val metaClassName = escaped(generatedName(classDeclaration, role))
        val names = sourceNames(classDeclaration, resolver)
        val className = names.local(nestedName(classDeclaration))
        val classLiteral = names.classLiteral(qualifiedNameOf(classDeclaration), className)
        val getter = names.member("getter")
        val recordGetterType = if (forceNullableChain) "$className?" else className
        val recordValueType = recordGetterType
        val abstractVType = recordValueType
        val pkProp = findPrimaryKeyProperty(classDeclaration)
        val isSameMethod = if (pkProp != null) {
            val pkName = escaped(pkProp.simpleName.asString())
            if (forceNullableChain) {
                """
                |    override fun isSame(a: T, b: T): Boolean {
                |        val ra = $getter(a)
                |        val rb = $getter(b)
                |        if (ra == null || rb == null) return ra == rb
                |        return ra.$pkName == rb.$pkName
                |    }
                """.trimMargin().trim('\n')
            } else {
                """
                |    override fun isSame(a: T, b: T): Boolean {
                |        val ra = $getter(a)
                |        val rb = $getter(b)
                |        return ra.$pkName == rb.$pkName
                |    }
                """.trimMargin().trim('\n')
            }
        } else {
            """
            |    override fun isSame(a: T, b: T): Boolean {
            |        return $getter(a) == $getter(b)
            |    }
            """.trimMargin().trim('\n')
        }
        val isIdenticalMethod = """
            |    override fun isIdentical(a: T, b: T): Boolean {
            |        return $getter(a) === $getter(b)
            |    }
        """.trimMargin().trim('\n')

        val convenienceCtors = if (isDataRoot) {
            val rootGetterForNoArgCtor = "{ it as $className }"
            """
            |
            |    @Suppress("UNCHECKED_CAST")
            |    constructor() : this(
            |        "", "", false,
            |        ${names.importedExpression(METAMODEL)}.root($classLiteral) as Metamodel<T, *>,
            |        $rootGetterForNoArgCtor
            |    )
            |
            |    constructor(field: String, parent: Metamodel<T, *>, getter: (T) -> $recordGetterType)
            |        : this("", field, false, parent, getter)
            |
            |    constructor(path: String, field: String, parent: Metamodel<T, *>, getter: (T) -> $recordGetterType)
            |        : this(path, field, false, parent, getter)
            """.trimMargin()
        } else {
            """
            |
            |    constructor(path: String, field: String, parent: Metamodel<T, *>, getter: (T) -> $recordGetterType)
            |        : this(path, field, false, parent, getter)
            """.trimMargin()
        }
        val flattenMethod = buildFlattenMethod(classDeclaration, metaClassName, isDataRoot)
        val isNullableOverride = if (!isDataRoot) {
            """
            |    override fun isNullable(): Boolean {
            |        if (!super.isNullable()) return false
            |        return flatten().any { it is Metamodel.Key<*, *> && it.isNullable }
            |    }
            """.trimMargin().trim('\n')
        } else {
            ""
        }
        val baseAbstractClass = leafClassName(!isDataRoot)
        val nullableCtorParam = if (isDataRoot) "" else ",\n                |    nullable: Boolean = false"
        val superCtorArgs = if (isDataRoot) {
            "$classLiteral, path, field, inline, parent"
        } else {
            "$classLiteral, path, field, inline, parent, !inline && field.isNotEmpty(), nullable"
        }
        val classFields = buildClassFields(classDeclaration, names, forceNullableChain)
        val methods = listOf(
            "    override fun getValue(record: T): $recordValueType = $getter(record)",
            isIdenticalMethod,
            isSameMethod,
            flattenMethod,
            isNullableOverride,
        ).filter { it.isNotEmpty() }.joinToString("\n\n")
        val classBody = methods + "\n\n" + classFields
        // A unique foreign key to this type navigates like any foreign key and is a key as well, so it can be passed
        // where a key is expected, such as findBy and scroll. A foreign key that is not unique keeps this class, which
        // is not a key.
        val nullable = names.member("nullable")
        val uniqueClass = if (isDataRoot) {
            """
            |
            |    /** A unique foreign key to [$className]: navigates like a foreign key and is a key. */
            |    class ${names.member("Unique")}<T : st.orm.Data>(
            |        path: String,
            |        field: String,
            |        inline: Boolean,
            |        parent: Metamodel<T, *>,
            |        getter: (T) -> $recordGetterType,
            |        private val $nullable: Boolean,
            |    ) : $metaClassName<T>(path, field, inline, parent, getter),
            |        Metamodel.Key<T, $className> {
            |
            |        override fun isNullable(): Boolean = $nullable
            |    }
            """.trimMargin()
        } else {
            ""
        }

        val initFields = initClassFields(classDeclaration, names, metaClassName, forceNullableChain)
        createClassFile(classDeclaration, role).use { writer ->
            writer.write(
                """
                |${names.header(METAMODEL, ABSTRACT_METAMODEL, ABSTRACT_KEY_METAMODEL, GENERATED)}
                |@Generated("${this::class.java.name}")
                |${visibility(classDeclaration)}${if (isDataRoot) "open " else ""}class $metaClassName<T : st.orm.Data>(
                |    path: String,
                |    field: String,
                |    inline: Boolean,
                |    parent: Metamodel<T, *>,
                |    private val $getter: (T) -> $recordGetterType$nullableCtorParam
                |) : $baseAbstractClass<T, $className, $abstractVType>($superCtorArgs) {
                |
                |$classBody
                |    init {
                |        val subPath = if (inline) path else if (field.isEmpty()) path else if (path.isEmpty()) field else "${'$'}path.${'$'}field"
                |        val fieldBase = if (inline) if (field.isEmpty()) "" else "${'$'}field." else ""
                |
                |$initFields
                |    }
                |$convenienceCtors
                |$uniqueClass
                |${
                    if (isDataRoot && !forceNullableChain) {
                        """
                |    companion object${names.companion()} {
                |        private val INSTANCE: $metaClassName<*> = $metaClassName<st.orm.Data>()
                |
                |        @Suppress("UNCHECKED_CAST")
                |        @JvmStatic
                |        fun <T : st.orm.Data> instance(): $metaClassName<T> = INSTANCE as $metaClassName<T>
                |    }"""
                    } else {
                        ""
                    }
                }
                |}
                """.trimMargin(),
            )
        }
    }
}
