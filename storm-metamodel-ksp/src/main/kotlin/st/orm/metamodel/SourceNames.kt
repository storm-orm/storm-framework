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

/**
 * The names one generated source file uses for types and for its own members.
 *
 * The types and components of a model can have any name, also one the generated code uses itself. A type of the model can
 * be named like a type the file imports, like a type Kotlin imports by default, or like a type that is nested in the
 * metamodel types its classes extend. The file holds a property for each component, and in an expression a property hides
 * a type or a package of the same name. This class returns the simple name where that name means the same in every place
 * of the file, and another one where it does not.
 *
 * @property packageName the package of the file, empty for the root package.
 * @property className the name of the class the file declares.
 * @property propertyNames the names of the components and query columns the file holds a property for.
 * @property declaredNames the names among [DEFAULT_TYPES] that the package of the file declares a type for itself.
 */
internal class SourceNames(
    private val packageName: String,
    private val className: String,
    private val propertyNames: Set<String>,
    private val declaredNames: Set<String>,
) {

    /** The import aliases, by the qualified name of the type each stands for. */
    private val aliases = linkedMapOf<String, String>()

    /**
     * Returns the package declaration and the imports of the file: the given types, and the ones a clash requires. The
     * aliases are known once the rest of the file is rendered.
     */
    fun header(vararg importedTypes: String): String {
        val declaredTypes = DEFAULT_TYPES.filterKeys { it in declaredNames }.values
        // An alias takes away the simple name a type has without an import.
        val aliasedTypes = aliases.keys.filter { type(it) == simpleName(it) }
        val types = (importedTypes.filterNot(::isDeclared) + declaredTypes + aliasedTypes).distinct()
        val imports = types.map { "import $it\n" } + aliases.map { (type, alias) -> "import $type as $alias\n" }
        return (if (packageName.isEmpty()) "" else "package $packageName\n\n") + imports.joinToString("")
    }

    /** Returns the name of a type the file imports, which is its full name where the file declares a type of that name. */
    fun imported(qualifiedName: String): String = if (isDeclared(qualifiedName)) qualifiedName else simpleName(qualifiedName)

    /**
     * Returns the name of a type where a type is expected, without type arguments. A type of Java that Kotlin has a type
     * for is named as that type.
     */
    fun type(qualifiedName: String): String = declaredType(kotlinName(qualifiedName))

    /** Returns the name of a type where the type is expected that the model declares, without type arguments. */
    fun declaredType(qualifiedName: String): String {
        val simpleName = simpleName(qualifiedName)
        return when (qualifiedName) {
            DEFAULT_TYPES[simpleName] -> simpleName
            qualify(simpleName) -> local(simpleName)
            else -> qualifiedName
        }
    }

    /** Returns the name of a type of the package, given relative to the package, where a type is expected. */
    fun local(name: String): String {
        val outermostName = name.substringBefore('.')
        return if (outermostName in DEFAULT_TYPES || outermostName in TAKEN_NAMES) qualify(name) else name
    }

    /** Returns the name of a type in an expression: to construct it, or to read its class or its companion. */
    fun expression(qualifiedName: String): String = expression(qualifiedName, type(qualifiedName))

    /** Returns the name of a type the file imports in an expression. */
    fun importedExpression(qualifiedName: String): String = expression(qualifiedName, imported(qualifiedName))

    private fun expression(qualifiedName: String, name: String): String = if (name.substringBefore('.') in propertyNames) {
        aliases.getOrPut(kotlinName(qualifiedName)) {
            unused(simpleName(name) + "Type", propertyNames + aliases.values)
        }
    } else {
        name
    }

    /**
     * Returns the expression for the runtime class of a type, given its name where a type is expected. The one of a
     * primitive type is its wrapper, as a metamodel holds values that can be null.
     */
    fun classLiteral(qualifiedName: String, name: String = type(qualifiedName)): String {
        val primitive = kotlinName(qualifiedName) in MetamodelProcessor.KOTLIN_PRIMITIVE_QNS
        return "${expression(qualifiedName, name)}::class.${if (primitive) "javaObjectType" else "java"}"
    }

    /** Returns a name for a member the generated class declares for itself: the given one, or a variant no component has. */
    fun member(name: String): String = unused(name, propertyNames)

    /** Returns the name to declare a companion object by, after a space, and empty where it needs none. */
    fun companion(): String = member("Companion").let { if (it == "Companion") "" else " $it" }

    private fun kotlinName(qualifiedName: String): String = KOTLIN_TYPES[qualifiedName] ?: qualifiedName

    private fun qualify(name: String): String = qualify(packageName, name)

    private fun isDeclared(qualifiedName: String): Boolean = simpleName(qualifiedName) == className

    companion object {

        /** The types of the default imports the generated code writes by their simple name. */
        val DEFAULT_TYPES: Map<String, String> = listOf(
            "java.lang.Class",
            "java.lang.UnsupportedOperationException",
            "kotlin.Any",
            "kotlin.Array",
            "kotlin.Boolean",
            "kotlin.Byte",
            "kotlin.Char",
            "kotlin.Double",
            "kotlin.Float",
            "kotlin.Int",
            "kotlin.Long",
            "kotlin.Short",
            "kotlin.String",
            "kotlin.Suppress",
            "kotlin.jvm.JvmStatic",
        ).associateBy(::simpleName)

        /** The Kotlin types the types of Java stand for. */
        private val KOTLIN_TYPES: Map<String, String> = mapOf(
            "java.lang.Boolean" to "kotlin.Boolean",
            "java.lang.Byte" to "kotlin.Byte",
            "java.lang.Character" to "kotlin.Char",
            "java.lang.Double" to "kotlin.Double",
            "java.lang.Float" to "kotlin.Float",
            "java.lang.Integer" to "kotlin.Int",
            "java.lang.Long" to "kotlin.Long",
            "java.lang.Object" to "kotlin.Any",
            "java.lang.Short" to "kotlin.Short",
            "java.lang.String" to "kotlin.String",
        )

        /**
         * The other simple names that have a meaning of their own in a generated file: a type of the model is written in
         * full.
         */
        private val TAKEN_NAMES = setOf(
            "T", "V", "Companion", "Unique", "Key", "KeyDelegate", "Outer", "Metamodel", "AbstractMetamodel",
            "AbstractKeyMetamodel", "Navigable", "AbstractNavigableMetamodel", "Generated",
        )

        /** Returns the qualified name of a type, given its name relative to its package. */
        fun qualify(packageName: String, name: String): String = if (packageName.isEmpty()) name else "$packageName.$name"

        /** Returns the given name, or a variant that is not in use. */
        fun unused(name: String, usedNames: Set<String>): String = generateSequence(name) { "${it}_" }.first { it !in usedNames }

        private fun simpleName(qualifiedName: String): String = qualifiedName.substringAfterLast('.')
    }
}
