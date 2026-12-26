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
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSPropertyDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.Modifier

/**
 * Checks the projections that name their source entity with `@ProjectionOf`, and tells their lists apart from their
 * columns.
 *
 * The checks are the ones the runtime model applies, reported at the property that is wrong. What depends on a
 * converter that is only known at run time is left to the runtime model.
 *
 * @param logger reports the errors.
 * @param properties returns the properties a data class maps, its lists included.
 * @param isConverted tells whether a converter maps a property.
 */
internal class ProjectionSources(
    private val logger: KSPLogger,
    private val properties: (KSClassDeclaration) -> Sequence<KSPropertyDeclaration>,
    private val isConverted: (KSPropertyDeclaration) -> Boolean,
) {

    /** A property a read follows to another type, and whether it is a list. */
    private data class Step(val type: String, val path: String, val property: KSPropertyDeclaration, val list: Boolean)

    /** Returns whether a property holds rows of another table, and so is no column of its own. */
    fun isList(property: KSPropertyDeclaration): Boolean = elementType(property) != null

    /**
     * Reports a class that names a source entity and is no projection. An entity maps a table by itself, and a class
     * that is not `Data` is not read from a table.
     */
    fun checkUse(type: KSClassDeclaration) {
        if (source(type) != null && !type.canNameSource()) {
            logger.error(
                "@ProjectionOf must only be used on types that implement Projection or Data, and not on an entity: ${type.name()}.",
                type,
            )
        }
    }

    /** Reports what is wrong with a class that names its source entity, or that refers to a projection with lists. */
    fun check(type: KSClassDeclaration) {
        // Any other type is filled by its caller, with rows as the caller sees fit.
        if (type.isEntityOrProjection()) checkMisplacedRows(type, mutableSetOf())
        properties(type).forEach { property ->
            if (property.has(JOINED) && !isList(property)) {
                logger.error(
                    "${property.path()} is not a list of a projection with @ProjectionOf, so @Joined does not apply to it. Remove @Joined.",
                    property,
                )
            }
            val target = declaration(property.type.resolve())
            if (target != null && hasLists(target) && !isConverted(property)) {
                val name = target.name()
                logger.error(
                    "${property.path()} refers to $name, which has a list. A projection with lists is read by itself or as the element of a list. " +
                        "Refer to it as Ref<$name>, or to a type without lists.",
                    property,
                )
            }
        }
        val source = source(type)?.takeIf { type.canNameSource() } ?: return
        val name = type.name()
        val sourceName = source.name()
        TABLE_ANNOTATIONS.filter { type.has(it) }.forEach {
            logger.error("$name takes its table from $sourceName, so @ProjectionOf cannot be combined with @${it.substringAfterLast('.')}.", type)
        }
        if (isPartOfHierarchy(source)) {
            logger.error(
                "$name cannot be a projection of $sourceName, which is a sealed entity or one of its subtypes. " +
                    "@ProjectionOf names an entity that maps a table by itself.",
                type,
            )
            return
        }
        val sourceProperties = properties(source).associateBy { it.name() }
        properties(type).forEach { property ->
            val element = elementType(property)
            if (element != null) {
                checkList(type, property, element, source)
            } else {
                checkProperty(property, source, sourceProperties)
            }
        }
        val joined = properties(type).filter { it.has(JOINED) }.toList()
        if (joined.size > 1) {
            logger.error(
                "${joined.joinToString(" and ") { it.path() }} are joined to the same rows of $name, and would multiply each other's rows. " +
                    "Keep @Joined on one of them.",
                joined.last(),
            )
        }
        checkCycle(type, listOf())
    }

    private fun checkProperty(
        property: KSPropertyDeclaration,
        source: KSClassDeclaration,
        sourceProperties: Map<String, KSPropertyDeclaration>,
    ) {
        val sourceProperty = sourceProperties[property.name()]
        val path = property.path()
        if (property.has(PK) && sourceProperty?.has(PK) != true) {
            val key = sourceProperties.values.firstOrNull { it.has(PK) }?.name() ?: "id"
            logger.error("$path is not the primary key of ${source.name()}. Name the component '$key', as the entity does.", property)
        } else if (property.has(FK) && sourceProperty?.has(FK) != true) {
            logger.error(
                "$path takes its column from the foreign key of the same name, and ${source.name()} declares no foreign key '${property.name()}'.",
                property,
            )
        } else if (sourceProperty?.has(FK) == true) {
            val target = target(property)
            val entity = target(sourceProperty)?.let(::entityOf)
            if (!property.has(FK)) {
                logger.error("${sourceProperty.path()} is a foreign key, so $path must be marked as @FK.", property)
            } else if (target != null && entity != null && entityOf(target).qualified() != entity.qualified()) {
                logger.error(
                    "$path refers to ${target.name()}, but the foreign key ${sourceProperty.path()} refers to ${entity.name()}. " +
                        "Use ${entity.name()}, or a projection with @ProjectionOf(${entity.name()}).",
                    property,
                )
            }
        }
    }

    /**
     * Reports the properties among the columns of a class, its inline records included, that hold rows of an entity or
     * projection without being a list of a projection. Such a property is not a column and cannot be read.
     *
     * @param type the class to check.
     * @param checked the classes checked so far, since a cycle of inline records is reported by a check of its own.
     */
    private fun checkMisplacedRows(type: KSClassDeclaration, checked: MutableSet<String>) {
        if (!checked.add(type.qualified())) return
        properties(type).forEach { property ->
            val rows = rowType(property)?.name()
            val target = declaration(property.type.resolve())
            if (rows != null) {
                if (!isList(property)) {
                    val remedy = if (source(type) != null) {
                        "which are read as a List. Declare it as List<$rows>, "
                    } else {
                        "which only a projection with @ProjectionOf can have. Declare a List on such a projection, "
                    }
                    logger.error("${property.path()} holds rows of $rows, ${remedy}or map it to a column with @Json or @Convert.", property)
                }
            } else if (target != null && target.isDataClass() && !property.has(FK) && !isConverted(property)) {
                checkMisplacedRows(target, checked)
            }
        }
    }

    private fun checkList(type: KSClassDeclaration, list: KSPropertyDeclaration, element: KSClassDeclaration, source: KSClassDeclaration) {
        val path = list.path()
        val name = element.name()
        if (element.implements(ENTITY)) {
            logger.error(
                "$path is a list of the entity $name, and a list holds projections. Declare a projection with @ProjectionOf($name) " +
                    "that has the components to read, and use it as the element of the list.",
                list,
            )
            return
        }
        val elementSource = source(element)
        if (elementSource == null) {
            logger.error(
                "$path is a list of $name, which names no source entity. The element of a list is a record or data class with " +
                    "@ProjectionOf, whose source entity declares the foreign key to ${source.name()}.",
                list,
            )
            return
        }
        COLUMN_ANNOTATIONS.filter { list.has(it) }.forEach {
            logger.error(
                "$path is a list of $name, which is read from the table of ${elementSource.name()} and has no column. " +
                    "Remove @${it.substringAfterLast('.')}, or map the list to a column with a converter.",
                list,
            )
        }
        if (properties(type).none { it.has(PK) }) {
            logger.error(
                "${type.name()} declares the list $path, so it must map its primary key: the elements of the list are read by it.",
                list,
            )
        }
        val foreignKeys = foreignKeys(elementSource, source, "").toList()
        if (foreignKeys.isEmpty()) {
            logger.error("$path cannot be read: ${elementSource.name()} declares no foreign key to ${source.name()}.", list)
        } else if (foreignKeys.size > 1) {
            logger.error(
                "$path is ambiguous: ${elementSource.name()} refers to ${source.name()} by more than one foreign key: " +
                    "${foreignKeys.joinToString(", ") { "${elementSource.name()}.$it" }}.",
                list,
            )
        }
    }

    /** Returns the paths of the foreign keys of an entity that refer to another entity or to a projection of it. */
    private fun foreignKeys(type: KSClassDeclaration, entity: KSClassDeclaration, prefix: String): Sequence<String> = properties(type).flatMap { property ->
        val target = target(property)
        when {
            target == null -> emptySequence()
            property.has(FK) ->
                if (entityOf(target).qualified() == entity.qualified()) sequenceOf(prefix + property.name()) else emptySequence()
            target.isDataClass() && !isConverted(property) -> foreignKeys(target, entity, "$prefix${property.name()}.")
            else -> emptySequence()
        }
    }

    /**
     * Reports the projection that a read of the first type of the path reaches again through its lists. A cycle of
     * foreign keys alone is reported as one, and a cycle that does not lead back to the first type is reported at the
     * projection it does lead back to.
     */
    private fun checkCycle(type: KSClassDeclaration, path: List<Step>): Boolean {
        val start = path.indexOfFirst { it.type == type.qualified() }
        if (start >= 0) {
            if (start > 0 || path.none { it.list }) return false
            logger.error(
                "${type.name()} reads itself without end: ${path.joinToString(" -> ") { it.path }} -> ${type.name()}. " +
                    "Leave one of them out, or declare a foreign key as Ref.",
                path.first().property,
            )
            return true
        }
        return properties(type).any { property ->
            val element = elementType(property)
            val next = element ?: declaration(property.type.resolve())?.takeUnless { isConverted(property) }
            next != null &&
                next.isDataClass() &&
                checkCycle(next, path + Step(type.qualified(), property.path(), property, element != null))
        }
    }

    private fun hasLists(type: KSClassDeclaration): Boolean = source(type) != null && type.isDataClass() && properties(type).any { isList(it) }

    /** Returns the entity or projection a list of a projection holds, or `null` for a property that is not such a list. */
    private fun elementType(property: KSPropertyDeclaration): KSClassDeclaration? {
        val source = (property.parentDeclaration as? KSClassDeclaration)?.let(::source)
        return if (source != null && property.type.resolve().declaration.qualifiedName?.asString() in LISTS) rowType(property) else null
    }

    /**
     * Returns the entity or projection that a property holds rows of, in a collection, a map or an array and whatever
     * the class that declares it, or `null` for any other property and for one that is mapped to a column.
     */
    private fun rowType(property: KSPropertyDeclaration): KSClassDeclaration? {
        val type = property.type.resolve()
        if (declaration(type)?.let { container -> CONTAINERS.any { container.implements(it) } } != true) return null
        val held = type.arguments.mapNotNull { argument -> argument.type?.resolve()?.let(::declaration) }
            .firstOrNull { it.isEntityOrProjection() }
        val source = (property.parentDeclaration as? KSClassDeclaration)?.let(::source)
        val sourceProperty = source?.let(properties)?.firstOrNull { it.name() == property.name() }
        return held?.takeUnless { listOfNotNull(property, sourceProperty).any(::isColumn) }
    }

    /** Returns whether a converter or a JSON module maps a property to a column. */
    private fun isColumn(property: KSPropertyDeclaration): Boolean = property.has(JSON) || isConverted(property)

    private fun source(type: KSClassDeclaration): KSClassDeclaration? = type.annotation(PROJECTION_OF)
        ?.arguments?.firstOrNull { it.name?.asString() == "value" }
        ?.let { (it.value as? KSType)?.let(::declaration) }

    private fun entityOf(type: KSClassDeclaration): KSClassDeclaration = source(type) ?: type

    /** Returns the type a property refers to, which is the type argument of a reference. */
    private fun target(property: KSPropertyDeclaration): KSClassDeclaration? {
        val type = property.type.resolve()
        return if (type.declaration.qualifiedName?.asString() == REF) {
            type.arguments.firstOrNull()?.type?.resolve()?.let(::declaration)
        } else {
            declaration(type)
        }
    }

    private fun isPartOfHierarchy(entity: KSClassDeclaration): Boolean = !entity.isDataClass() ||
        entity.superTypes.mapNotNull { declaration(it.resolve()) }.any { Modifier.SEALED in it.modifiers && it.implements(ENTITY) }

    private fun declaration(type: KSType): KSClassDeclaration? = type.declaration as? KSClassDeclaration

    private fun KSClassDeclaration.isDataClass(): Boolean = Modifier.DATA in modifiers

    private fun KSClassDeclaration.name(): String = simpleName.asString()

    private fun KSClassDeclaration.qualified(): String = qualifiedName?.asString() ?: name()

    private fun KSClassDeclaration.canNameSource(): Boolean = implements(DATA) && !implements(ENTITY)

    /**
     * Returns whether a class is an entity or a projection. A class that names its source entity is a projection,
     * whether it implements `Projection` or `Data` alone.
     */
    private fun KSClassDeclaration.isEntityOrProjection(): Boolean = implements(ENTITY) || implements(PROJECTION) || source(this) != null

    private fun KSClassDeclaration.implements(name: String): Boolean = qualified() == name || getAllSuperTypes().any { it.declaration.qualifiedName?.asString() == name }

    private fun KSPropertyDeclaration.name(): String = simpleName.asString()

    private fun KSPropertyDeclaration.path(): String = "${(parentDeclaration as? KSClassDeclaration)?.name()}.${name()}"

    /** Returns whether a property carries an annotation, on itself or on its constructor parameter. */
    private fun KSPropertyDeclaration.has(annotation: String): Boolean = annotation(annotation) != null ||
        (parentDeclaration as? KSClassDeclaration)?.primaryConstructor?.parameters
            ?.firstOrNull { it.name?.asString() == name() }?.annotation(annotation) != null

    private fun KSClassDeclaration.has(annotation: String): Boolean = annotation(annotation) != null

    private fun KSAnnotated.annotation(name: String): KSAnnotation? = annotations.firstOrNull { it.annotationType.resolve().declaration.qualifiedName?.asString() == name }

    private companion object {
        const val PROJECTION_OF = "st.orm.ProjectionOf"
        const val DATA = "st.orm.Data"
        const val ENTITY = "st.orm.Entity"
        const val PROJECTION = "st.orm.Projection"
        const val REF = "st.orm.Ref"
        const val PK = "st.orm.PK"
        const val FK = "st.orm.FK"
        const val JSON = "st.orm.Json"
        const val JOINED = "st.orm.Joined"

        /** The type of a list, which is read-only. */
        val LISTS = setOf("kotlin.collections.List", "java.util.List")
        val CONTAINERS = setOf("kotlin.collections.Iterable", "java.lang.Iterable", "kotlin.collections.Map", "java.util.Map", "kotlin.Array")
        val TABLE_ANNOTATIONS = listOf("st.orm.DbTable", "st.orm.ProjectionQuery")
        val COLUMN_ANNOTATIONS = listOf(
            PK, FK, "st.orm.UK", "st.orm.DbColumn", "st.orm.DbColumns", "st.orm.DbEnum", "st.orm.Version", "st.orm.Persist", "st.orm.Inline",
        )
    }
}
