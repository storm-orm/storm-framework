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
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSPropertyDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.Modifier

/**
 * Checks the projections that name their source with `@ProjectionOf`, tells their lists apart from their columns, and
 * checks the collections of every entity and projection.
 *
 * An error is one the runtime model reports as well, at the property that is wrong. Not every error of the runtime model is
 * reported here: the converters of other modules are not known, and one of them can map a record to a column unless `@FK`
 * or `@Inline` makes it part of the row. The components of a Java record are not known either. What does not follow from
 * the declarations alone is left to the runtime model. Only a mutable collection is reported here alone: at run time it
 * is the class its read-only type is, and a record replaces a collection instead of changing it.
 *
 * @param logger reports the errors.
 * @param properties returns the properties a data class maps, its lists included, and none for a class of another kind.
 */
internal class ProjectionSources(
    private val logger: KSPLogger,
    private val properties: (KSClassDeclaration) -> Sequence<KSPropertyDeclaration>,
) {

    /** A property a read follows to another type, and whether it is a list. */
    private data class Step(val type: String, val path: String, val property: KSPropertyDeclaration, val list: Boolean)

    /** A column an annotation names. */
    private data class ColumnName(val name: String, val escape: Boolean)

    /**
     * A foreign key, by its path from the source.
     *
     * @param certain whether the runtime model has it as well. It is not certain inside a record that a converter can map to
     * a column, or when the type it refers to is not known.
     */
    private data class ForeignKey(val path: String, val certain: Boolean)

    /** Returns whether a property holds rows of another table, and so is no column of its own. */
    fun isList(property: KSPropertyDeclaration): Boolean = elementType(property) != null

    /**
     * Returns the property that says how the value of a property is read: the one of the source for a property of a
     * projection that does not say so itself, and the property itself otherwise.
     */
    fun mappingProperty(property: KSPropertyDeclaration): KSPropertyDeclaration {
        val source = (if (property.declaresValueMapping()) null else sourceProperty(property)) ?: return property
        // A path can lead to a property of a projection that the source refers to, which has a source as well.
        val origin = if (source.declaresValueMapping() || source.sourcePath() != null) null else sourceProperty(source)
        return origin ?: source
    }

    /**
     * Returns the property of the source that a property of a projection is a primary or unique key by, and `null` for any
     * other property. A property of another row is no key, and neither is a list of rows.
     */
    fun keyProperty(property: KSPropertyDeclaration): KSPropertyDeclaration? = if (property.isOwn()) foreignKeyProperty(property) else null

    /** Returns the property of the source that a property of a projection is a foreign key by, in any row. */
    private fun foreignKeyProperty(property: KSPropertyDeclaration): KSPropertyDeclaration? {
        val source = sourceProperty(property) ?: return null
        val isPlainList = property.isPlainList() && !source.isColumn()
        return source.takeUnless { isPlainList }
    }

    /**
     * Returns the property of the source that a property of a projection reads: the one at its path, and the one of the
     * same name otherwise. Returns `null` for a property without one, and for a list, whose path starts at its elements.
     */
    private fun sourceProperty(property: KSPropertyDeclaration): KSPropertyDeclaration? {
        val source = property.declaringClass()?.let(::source) ?: return null
        val path = property.sourcePath() ?: return property(source, property.name())
        if (property.isPlainList() && heldRowType(property) != null) return null
        var type: KSClassDeclaration? = source
        var found: KSPropertyDeclaration? = null
        path.split(".").forEach { name ->
            val next = property(type ?: return null, name) ?: return null
            found = next
            type = target(next)
        }
        return found
    }

    /**
     * Reports a class that names a source and is no projection. An entity maps a table by itself, and a class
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

    /**
     * Reports what is wrong with a class that names its source, or that refers to a type it cannot refer to. A class
     * that is not `Data` is filled by its caller, as the caller sees fit.
     */
    fun check(type: KSClassDeclaration) {
        if (!isReadable(type) || !type.implements(DATA)) return
        if (type.isEntityOrProjection()) checkCollections(type, mutableSetOf())
        checkAnnotations(type, mutableSetOf())
        properties(type).forEach { property ->
            val target = declaration(property.type.resolve())
            if (target != null && property.isPartOfRow() && hasLists(target)) {
                val name = target.name()
                logger.error(
                    "${property.path()} refers to $name, which has a list. A projection with lists is read by itself or as the element of a list. " +
                        "Refer to it as Ref<$name>, or to a type without lists.",
                    property,
                )
            }
            if (target != null && property.isPartOfRow() && !type.has(PROJECTION_OF) && type.isEntityOrProjection() && mapsPaths(target, mutableSetOf())) {
                val name = target.name()
                val sourceName = sourceOf(target).name()
                logger.error(
                    "${property.path()} refers to $name, which maps a component by path from $sourceName. Such a projection is part of a " +
                        "projection with @ProjectionOf, and of no other type. Refer to it as Ref<$name>, or to $sourceName.",
                    property,
                )
            }
            val referred = if (property.has(FK)) target(property) else null
            if (referred != null && lacksPrimaryKey(referred)) {
                val name = referred.name()
                logger.error(
                    "${property.path()} is a foreign key to $name, which has no primary key. Declare the key of $name with @PK.",
                    property,
                )
            }
        }
        val source = source(type)?.takeIf { type.canNameSource() } ?: return
        val name = type.name()
        val sourceName = source.name()
        TABLE_ANNOTATIONS.filter { type.has(it) }.forEach {
            logger.error("$name reads the rows of $sourceName, so @ProjectionOf cannot be combined with @${it.substringAfterLast('.')}.", type)
        }
        if (isPartOfHierarchy(source)) {
            logger.error(
                "$name cannot be a projection of $sourceName. @ProjectionOf names a record or data class that maps a table or a query " +
                    "by itself, and not a sealed entity or one of its subtypes.",
                type,
            )
            return
        }
        source(source)?.name()?.let { original ->
            logger.error(
                "$name cannot be a projection of $sourceName, which is a projection of $original itself. Use @ProjectionOf($original).",
                type,
            )
            return
        }
        if (!isReadable(source)) return
        properties(type).forEach { property ->
            val element = elementType(property)
            if (element != null) {
                checkList(type, property, element, source)
            } else if (rowType(property) == null) {
                checkProperty(property, source)
            }
        }
        val joined = properties(type).filter { it.isJoined() }.toList()
        if (joined.size > 1) {
            logger.error(
                "${joined.joinToString(" and ") { it.path() }} are joined to the same rows of $name, and would multiply each other's rows. " +
                    "Keep joined on one of them.",
                joined.last(),
            )
        }
        checkIdType(type, source)
        checkQueryColumns(type, source)
        checkCycle(type, listOf())
    }

    /**
     * Reports a query column of a projection that maps a property by path which the source does not declare. Such a
     * projection is read from the rows of its source, so a column that a query names is one of the source.
     */
    private fun checkQueryColumns(type: KSClassDeclaration, source: KSClassDeclaration) {
        if (!mapsPaths(type, mutableSetOf())) return
        val declared = queryColumnFields(source)
        for (field in queryColumnFields(type) - declared) {
            logger.error(
                "${type.name()} maps a component by path, so its query column '$field' is one of ${source.name()}. Declare it on ${source.name()}.",
                type,
            )
        }
    }

    /** Returns the fields of the query columns a class declares. */
    private fun queryColumnFields(type: KSClassDeclaration): Set<String> = MetamodelProcessor.queryColumnAnnotations(type)
        .mapNotNull { MetamodelProcessor.annotationArgument(it, "field") as? String }
        .toSet()

    /**
     * Reports `@Projected` on a property it does not apply to, among those of a class and of its `@Inline` records.
     *
     * @param type the class to check.
     * @param checked the classes checked so far, since a cycle of inline records is reported by a check of its own.
     */
    private fun checkAnnotations(type: KSClassDeclaration, checked: MutableSet<String>) {
        if (!checked.add(type.qualified())) return
        properties(type).forEach { property ->
            val path = property.path()
            val readsList = property.isJoined() || property.through() != null
            if (property.has(PROJECTED) && !type.has(PROJECTION_OF)) {
                logger.error(
                    "$path is not a component of a projection with @ProjectionOf, so @Projected does not apply to it. Remove @Projected.",
                    property,
                )
            } else if (readsList && !isList(property)) {
                logger.error("$path is not a list of rows, so through and joined do not apply to it. Remove them from @Projected.", property)
            } else if (property.has(PROJECTED) && !readsList && property.sourcePath() == null) {
                logger.error(
                    "$path has a @Projected that names no path and no type to go through, and joins nothing. Remove @Projected.",
                    property,
                )
            }
            declaration(property.type.resolve())?.takeIf { property.has(INLINE) }?.let { checkAnnotations(it, checked) }
        }
    }

    /** Returns whether a class is known to map a property by path, itself or in a record that is part of its row. */
    private fun mapsPaths(type: KSClassDeclaration, visited: MutableSet<String>): Boolean = visited.add(type.qualified()) &&
        hasKnownMappings(type) &&
        properties(type).filterNot(::isList).any { property ->
            property.sourcePath() != null ||
                property.isPartOfRow() &&
                declaration(property.type.resolve())?.let { mapsPaths(it, visited) } == true
        }

    /**
     * Returns the properties a path that `@Projected` names passes, the one it leads to included. Reports a path that leads
     * nowhere, and returns an empty list for it, as for a path through a class whose properties are not known.
     *
     * @param property the property that has the annotation.
     * @param start the class the path starts at.
     * @param path the path.
     */
    private fun follow(property: KSPropertyDeclaration, start: KSClassDeclaration, path: String): List<KSPropertyDeclaration> {
        val steps = mutableListOf<KSPropertyDeclaration>()
        fun refuse(reason: String): List<KSPropertyDeclaration> {
            logger.error("${property.path()} follows the path '$path' from ${start.name()}, but $reason", property)
            return listOf()
        }
        var type: KSClassDeclaration? = start
        path.split(".").forEach { name ->
            val current = type
            val previous = steps.lastOrNull()
            if (current != null && Modifier.SEALED in current.modifiers) {
                return refuse("${current.name()} is a sealed type, whose components differ per row. End the path at the foreign key to it.")
            }
            if (current == null || previous != null && (!current.isRecord() || !previous.has(FK) && previous.isColumn())) {
                return refuse("'${steps.last().name()}' is one column, which has no components.")
            }
            if (!isReadable(current)) return listOf()
            val next = property(current, name) ?: return refuse("${current.name()} has no component '$name'.")
            if (isList(next)) return refuse("'$name' is a list of ${current.name()}, which holds rows of another table.")
            if (next.sourcePath() != null) {
                return refuse("${current.name()} maps '$name' by path itself. Refer to ${sourceOf(current).name()} in place of ${current.name()}.")
            }
            steps += next
            type = target(next)
        }
        return steps
    }

    private fun checkProperty(property: KSPropertyDeclaration, source: KSClassDeclaration) {
        val namedPath = property.sourcePath()
        val steps = namedPath?.let { follow(property, source, it) }.orEmpty()
        if (namedPath != null && steps.isEmpty()) return // The path is reported, or leads through a class that is not known.
        val sourceProperty = if (namedPath == null) property(source, property.name()) else steps.last()
        val sourcePath = "${source.name()}.${namedPath ?: property.name()}"
        val path = property.path()
        if (namedPath != null && property.has(PK) && (!property.isOwn() || sourceProperty?.has(PK) != true)) {
            logger.error("$path is marked as @PK, but $sourcePath is not the primary key of ${source.name()}. Remove @PK.", property)
        } else if (property.has(PK) && sourceProperty?.has(PK) != true) {
            val key = primaryKey(source)?.name()
            logger.error(
                if (key != null) {
                    "$path is not the primary key of ${source.name()}. Name the component '$key', as ${source.name()} does."
                } else {
                    "$path is marked as @PK, but ${source.name()} has no primary key. Remove @PK."
                },
                property,
            )
        } else if (property.has(FK) && sourceProperty?.has(FK) != true) {
            logger.error(
                if (namedPath == null) {
                    "$path takes its column from the foreign key of the same name, and ${source.name()} declares no foreign key '${property.name()}'."
                } else {
                    "$path is marked as @FK, but $sourcePath is no foreign key. Remove @FK."
                },
                property,
            )
        } else if (sourceProperty == null) {
            logger.error(
                "$path is not a component of ${source.name()}. Use the name of a component of ${source.name()}, " +
                    "name the path it reads with @Projected, or map the column on ${source.name()}.",
                property,
            )
        } else if (property.has(UK) && leadsToOtherRow(steps)) {
            logger.error(
                "$path is marked as @UK, but $sourcePath is a column of another row and no key of ${source.name()}. Remove @UK.",
                property,
            )
        } else if (!checkNullability(property, steps)) {
            return
        } else if (columnNames(property).let { it.isNotEmpty() && it != columnNames(sourceProperty) }) {
            logger.error("$path takes its column from $sourcePath. Remove the column name.", property)
        } else if (storesUuidDifferently(property, sourceProperty)) {
            logger.error("$path stores its UUID in another form than $sourcePath. Remove @DbUuid.", property)
        } else if (sourceProperty.has(FK)) {
            checkForeignKey(property, sourceProperty, sourcePath)
        } else if (isOtherType(property.type.resolve(), sourceProperty.type.resolve())) {
            checkOtherType(property, sourceProperty, sourcePath)
        }
    }

    /**
     * Returns whether a path leads to a column of another row: it passes a foreign key, and does not end at the key which
     * that foreign key holds.
     */
    private fun leadsToOtherRow(steps: List<KSPropertyDeclaration>): Boolean {
        val foreignKeys = steps.dropLast(1).count { it.has(FK) }
        val heldKey = steps.size > 1 && steps.last().has(PK) && steps[steps.size - 2].has(FK)
        return foreignKeys > if (heldKey) 1 else 0
    }

    /**
     * Reports a property that is not nullable where a step of its path before the last one is: a row without the foreign
     * key on the way has no value for it. Returns whether nothing was reported.
     */
    private fun checkNullability(property: KSPropertyDeclaration, steps: List<KSPropertyDeclaration>): Boolean {
        val nullable = steps.dropLast(1).firstOrNull { actual(it.type.resolve()).isMarkedNullable }
        if (nullable == null || actual(property.type.resolve()).isMarkedNullable) return true
        logger.error("${property.path()} is not nullable, but ${nullable.path()} on its path is. Declare it nullable.", property)
        return false
    }

    private fun checkForeignKey(property: KSPropertyDeclaration, sourceProperty: KSPropertyDeclaration, sourcePath: String) {
        val target = target(property)
        val entity = target(sourceProperty)?.let(::sourceOf)
        if (target != null && entity != null && !target.implements(DATA)) {
            val name = entity.name()
            logger.error(
                "${property.path()} has type ${target.name()}, but $sourcePath is a foreign key to $name. " +
                    "Use $name, Ref<$name>, or a projection with @ProjectionOf($name).",
                property,
            )
        } else if (target != null && entity != null && sourceOf(target).qualified() != entity.qualified()) {
            logger.error(
                "${property.path()} refers to ${target.name()}, but the foreign key $sourcePath refers to ${entity.name()}. " +
                    "Use ${entity.name()}, or a projection with @ProjectionOf(${entity.name()}).",
                property,
            )
        } else if (actual(sourceProperty.type.resolve()).isMarkedNullable && !actual(property.type.resolve()).isMarkedNullable) {
            logger.error("${property.path()} is not nullable, but the foreign key $sourcePath is. Declare it nullable.", property)
        }
    }

    /** Checks a property whose type is not the one of the source, which a primary key and an inline record keep. */
    private fun checkOtherType(property: KSPropertyDeclaration, sourceProperty: KSPropertyDeclaration, sourcePath: String) {
        val path = property.path()
        val type = declaration(property.type.resolve())?.name()
        val sourceType = declaration(sourceProperty.type.resolve()) ?: return
        if (property.has(PK)) {
            logger.error("$path has type $type, but the primary key $sourcePath has type ${sourceType.name()}.", property)
        } else if (sourceType.isRecord() && !sourceProperty.isColumn() && !property.declaresValueMapping()) {
            logger.error(
                "$path has type $type, but $sourcePath has type ${sourceType.name()}. " +
                    "An inline record takes its columns from its own components, so both must have the same type.",
                property,
            )
        }
    }

    /** Checks the id type of a projection against the primary key of its source, which identifies its rows. */
    private fun checkIdType(type: KSClassDeclaration, source: KSClassDeclaration) {
        val declared = type.getAllSuperTypes().firstOrNull { it.declaration.qualifiedName?.asString() == PROJECTION }
            ?.arguments?.firstOrNull()?.type?.resolve() ?: return
        val identity = rowIdentityType(source, setOf()) ?: return
        val name = declaration(declared)?.takeUnless { it.qualified() in NO_ID }?.name() ?: return
        if (isOtherType(declared, identity)) {
            logger.error(
                "Projection ${type.name()} declares id type $name, but the primary key ${primaryKey(source)?.path()} " +
                    "identifies rows by ${declaration(identity)?.name()}.",
                type,
            )
        }
    }

    /**
     * Returns the type that identifies the rows of a class: the one of its primary key, or of the key that a primary key
     * refers to when it is a foreign key or a reference. Returns `null` when the key is not known.
     */
    private fun rowIdentityType(type: KSClassDeclaration, visited: Set<String>): KSType? {
        val key = (if (isReadable(type) && type.qualified() !in visited) primaryKey(type) else null) ?: return null
        val refersToRow = key.has(FK) || declaration(key.type.resolve())?.qualified() == REF
        return if (refersToRow) target(key)?.let { rowIdentityType(it, visited + type.qualified()) } else key.type.resolve()
    }

    /**
     * Reports the collections among the components of a class, its `@Inline` records included, that are not what they are
     * declared as. One that holds rows of an entity or projection without being a list of a projection is not a column
     * and cannot be read. One that is declared as a mutable collection is replaced like any other and never changed, so
     * a change made in it is not written. Each property is reported once, with the type to declare.
     *
     * @param type the class to check.
     * @param checked the classes checked so far, since a cycle of inline records is reported by a check of its own.
     */
    private fun checkCollections(type: KSClassDeclaration, checked: MutableSet<String>) {
        if (!checked.add(type.qualified()) || !isReadable(type)) return
        val knownMappings = hasKnownMappings(type)
        properties(type).forEach { property ->
            val rows = if (knownMappings) rowType(property)?.name() else null
            val target = declaration(property.type.resolve())
            val readOnly = target?.let { READ_ONLY_COLLECTIONS[it.qualified()] }
            if (rows != null) {
                if (!isList(property)) {
                    val remedy = if (source(type) != null) {
                        "which are read as a List. Declare it as List<$rows>."
                    } else {
                        "which only a projection with @ProjectionOf can have. Declare a List on such a projection, or map it to a column with @Json."
                    }
                    logger.error("${property.path()} holds rows of $rows, $remedy", property)
                }
            } else if (readOnly != null) {
                val declared = actual(property.type.resolve()).toString()
                logger.error(
                    "${property.path()} is a Mutable$readOnly, but a collection in a record is a value: it is replaced, not changed. " +
                        "Declare it as ${declared.replaceFirst("Mutable$readOnly", readOnly)}.",
                    property,
                )
            } else if (target != null && knownMappings && property.has(INLINE)) {
                checkCollections(target, checked)
            }
        }
    }

    private fun checkList(type: KSClassDeclaration, list: KSPropertyDeclaration, element: KSClassDeclaration, source: KSClassDeclaration) {
        val path = list.path()
        val name = element.name()
        if (isPartOfHierarchy(element)) {
            logger.error(
                "$path is a list of $name. The element of a list is an entity or a projection that is a record or data class, " +
                    "and not a sealed entity or one of its subtypes.",
                list,
            )
            return
        }
        val elementSource = (if (element.has(PROJECTION_OF)) source(element) else element) ?: return
        COLUMN_ANNOTATIONS.filter { list.has(it) }.forEach {
            logger.error(
                "$path is a list of $name, which holds rows of ${elementSource.name()} and has no column. " +
                    "Remove @${it.substringAfterLast('.')}.",
                list,
            )
        }
        if (primaryKey(type) == null) {
            logger.error(
                "${type.name()} declares the list $path, so it must map its primary key: the elements of the list are read by it.",
                list,
            )
        }
        if (!isReadable(elementSource)) return
        if (primaryKey(elementSource) == null) {
            logger.error("$path cannot be read: ${elementSource.name()} has no primary key, which orders the elements of a list.", list)
        }
        checkConnection(list, elementSource, source)
    }

    /**
     * Reports a list that nothing connects to its projection, or that more than one foreign key does. The foreign key is one
     * of the type the list goes through, or else of the source of the elements, or the one that its path leads to from
     * there. A list that neither connects is left to the validation, since a coupling table of another module can connect
     * the two.
     */
    private fun checkConnection(list: KSPropertyDeclaration, elementSource: KSClassDeclaration, source: KSClassDeclaration) {
        val path = list.path()
        val through = list.through()
        val holder = (if (through == null) elementSource else checkThroughType(list, declaration(through))) ?: return
        if (!isReadable(holder)) return
        val name = holder.name()
        val holdsElements = holder.qualified() == elementSource.qualified()
        list.sourcePath()?.let { parentPath ->
            if (checkPathToParent(list, holder, parentPath, source) && !holdsElements) checkElementKey(list, holder, parentPath, elementSource)
            return
        }
        val foreignKeys = foreignKeys(holder, { sourceOf(it).qualified() == source.qualified() }).toList()
        val certain = foreignKeys.filter { it.certain }
        if (foreignKeys.isEmpty()) {
            if (through != null) {
                logger.error(
                    "$path cannot be read: $name declares no foreign key to ${source.name()}. " +
                        "Name the path from $name to the foreign key with @Projected(\"...\").",
                    list,
                )
            }
            return
        }
        if (certain.size > 1) {
            logger.error(
                "$path is ambiguous: $name refers to ${source.name()} by more than one foreign key: " +
                    "${certain.joinToString(", ") { "$name.${it.path}" }}. " +
                    "Name the one to follow: @Projected(\"${certain.first().path}\"${if (holdsElements) "" else ", through = $name"}).",
                list,
            )
            return
        }
        // With more than one key of which some are not certain, the one the list follows is not known.
        if (!holdsElements) checkElementKey(list, holder, foreignKeys.singleOrNull()?.path, elementSource)
    }

    /**
     * Reports a path of a list that does not end at a foreign key to the source of the projection. Returns whether the path
     * is known to lead there.
     */
    private fun checkPathToParent(list: KSPropertyDeclaration, holder: KSClassDeclaration, path: String, source: KSClassDeclaration): Boolean {
        val foreignKey = follow(list, holder, path).lastOrNull() ?: return false
        val follows = "${list.path()} follows the path '$path' from ${holder.name()}, which"
        val remedy = "The path of a list ends at a foreign key to ${source.name()}."
        if (!foreignKey.has(FK)) {
            logger.error("$follows is no foreign key. $remedy", list)
            return false
        }
        val referred = target(foreignKey) ?: return false
        val leadsToParent = sourceOf(referred).qualified() == source.qualified()
        if (!leadsToParent) logger.error("$follows refers to ${referred.name()}. $remedy", list)
        return leadsToParent
    }

    /**
     * Returns the type a list goes through, or `null` for one that is not known, and for one that a list cannot go
     * through, which is reported.
     */
    private fun checkThroughType(list: KSPropertyDeclaration, type: KSClassDeclaration?): KSClassDeclaration? {
        if (type == null || !isPartOfHierarchy(type) && !type.has(PROJECTION_OF)) return type
        logger.error(
            "${list.path()} cannot go through ${type.name()}. The type to go through is a record or data class that maps a table or a " +
                "query by itself, and not a sealed entity, one of its subtypes or a type with @ProjectionOf.",
            list,
        )
        return null
    }

    /**
     * Reports a holder that cannot lead to the elements of a list that holds other rows than its own: a query, a type
     * without a primary key, and a type with no foreign key to the source of the elements or with more than one. The
     * key the list follows is `null` when it is not known.
     */
    private fun checkElementKey(list: KSPropertyDeclaration, holder: KSClassDeclaration, parentKey: String?, elementSource: KSClassDeclaration) {
        val path = list.path()
        val name = holder.name()
        if (holder.has(PROJECTION_QUERY)) {
            logger.error("$path cannot go through $name, which reads a query. Declare a list of $name instead, or of a projection of it.", list)
            return
        }
        if (lacksPrimaryKey(holder)) {
            logger.error("$path cannot go through $name, which has no primary key. Declare the key of $name with @PK.", list)
        }
        if (parentKey == null) return
        val foreignKeys = foreignKeys(holder, { sourceOf(it).qualified() == elementSource.qualified() })
            .filter { it.path != parentKey }
            .toList()
        val certain = foreignKeys.filter { it.certain }
        if (foreignKeys.isEmpty()) {
            logger.error(
                "$path cannot be read: $name declares no foreign key to ${elementSource.name()}. " +
                    "The list holds rows of the type it goes through, or the rows they refer to.",
                list,
            )
        } else if (certain.size > 1) {
            logger.error(
                "$path is ambiguous: $name refers to ${elementSource.name()} by more than one foreign key: " +
                    "${certain.joinToString(", ") { "$name.${it.path}" }}. " +
                    "Declare a list of $name instead, or of a projection of it, which holds the keys it shows.",
                list,
            )
        }
    }

    /**
     * Returns the foreign keys of a type whose target is accepted, and the ones whose target is not known.
     *
     * @param type the type, or a record that is part of it.
     * @param accepted accepts the class that a foreign key refers to.
     * @param prefix the path of the record, empty for the type itself.
     * @param certain whether the record is part of the row for certain.
     * @param path the classes from the first one to the record, since a cycle of records is reported by a check of its own.
     */
    private fun foreignKeys(
        type: KSClassDeclaration,
        accepted: (KSClassDeclaration) -> Boolean,
        prefix: String = "",
        certain: Boolean = true,
        path: Set<String> = setOf(),
    ): Sequence<ForeignKey> = if (type.qualified() in path) {
        emptySequence()
    } else {
        properties(type).flatMap { property ->
            val target = target(property)
            val name = prefix + property.name()
            when {
                property.has(FK) ->
                    if (target == null || accepted(target)) {
                        sequenceOf(ForeignKey(name, certain && target != null))
                    } else {
                        emptySequence()
                    }
                target == null || !target.isRecord() || property.isColumn() -> emptySequence()
                isReadable(target) -> foreignKeys(target, accepted, "$name.", certain && property.has(INLINE), path + type.qualified())
                else -> sequenceOf(ForeignKey(name, false))
            }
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
        return hasKnownMappings(type) &&
            properties(type).any { property ->
                val element = elementType(property)
                val next = element ?: declaration(property.type.resolve())?.takeIf { property.isPartOfRow() }
                next != null && checkCycle(next, path + Step(type.qualified(), property.path(), property, element != null))
            }
    }

    private fun hasLists(type: KSClassDeclaration): Boolean = hasKnownMappings(type) && properties(type).any { isList(it) }

    /** Returns the entity or projection a list of a projection holds, or `null` for a property that is not such a list. */
    private fun elementType(property: KSPropertyDeclaration): KSClassDeclaration? {
        val source = property.declaringClass()?.let(::source)
        return if (source != null && declaration(property.type.resolve())?.qualified() in LISTS) rowType(property) else null
    }

    /**
     * Returns the entity or projection that a property holds rows of, in a collection, a map or an array and whatever
     * the class that declares it, or `null` for any other property and for one that is mapped to a column.
     */
    private fun rowType(property: KSPropertyDeclaration): KSClassDeclaration? = heldRowType(property)?.takeUnless { mappingProperty(property).isColumn() }

    /** Returns the first entity or projection that the type of a property holds, whatever maps the property. */
    private fun heldRowType(property: KSPropertyDeclaration): KSClassDeclaration? {
        val type = actual(property.type.resolve())
        if (declaration(type)?.let { container -> CONTAINERS.any { container.implements(it) } } != true) return null
        return type.arguments.mapNotNull { argument -> argument.type?.resolve()?.let(::declaration) }
            .firstOrNull { it.isEntityOrProjection() }
    }

    /**
     * Returns whether a class is a data class whose properties are known. Those of a Java record are not, and a type that
     * another processor generates is not there yet.
     */
    private fun isReadable(type: KSClassDeclaration): Boolean = type.isRecord() &&
        properties(type).toList().let { properties -> properties.isNotEmpty() && properties.all { isResolved(it.type.resolve()) } }

    /** Returns whether it is known which properties of a class are columns, which a projection leaves to its source. */
    private fun hasKnownMappings(type: KSClassDeclaration): Boolean = isReadable(type) &&
        (source(type)?.let(::isReadable) ?: !type.has(PROJECTION_OF))

    /**
     * Returns whether a class, or one that its properties lead to, refers to a type that does not exist, as one that
     * another processor generates in this round.
     */
    fun refersToMissingType(type: KSClassDeclaration): Boolean = refersToMissingType(type, mutableSetOf())

    private fun refersToMissingType(type: KSClassDeclaration, visited: MutableSet<String>): Boolean {
        if (type.containingFile == null || !type.isRecord() || !visited.add(type.qualified())) return false
        val properties = properties(type).toList()
        return properties.any { !isResolved(it.type.resolve()) } ||
            properties.mapNotNull(::target).any { refersToMissingType(it, visited) }
    }

    private fun isResolved(type: KSType): Boolean = !type.isError && type.arguments.all { argument -> argument.type?.resolve()?.let(::isResolved) != false }

    private fun property(type: KSClassDeclaration, name: String): KSPropertyDeclaration? = properties(type).firstOrNull { it.name() == name }

    private fun primaryKey(type: KSClassDeclaration): KSPropertyDeclaration? = properties(type).firstOrNull { it.has(PK) }

    /**
     * Returns whether a class has rows that no foreign key can refer to. A sealed type has the primary key of its
     * subtypes, and that key is checked with the hierarchy.
     */
    private fun lacksPrimaryKey(type: KSClassDeclaration): Boolean = type.implements(DATA) &&
        isReadable(type) &&
        !isPartOfHierarchy(type) &&
        primaryKey(type) == null

    /** Returns whether two types are different classes at run time, and `false` where that is not certain. */
    private fun isOtherType(type: KSType, other: KSType): Boolean {
        val name = runtimeName(type)
        val otherName = runtimeName(other)
        return name != null && otherName != null && name != otherName
    }

    /**
     * Returns the name of the class a type has at run time, or `null` where that depends on more than the declaration: a value
     * class can be the type it wraps, and a Java class can be the one a Kotlin class stands for.
     */
    private fun runtimeName(type: KSType): String? = declaration(type)
        ?.takeUnless { Modifier.VALUE in it.modifiers || Modifier.INLINE in it.modifiers }
        ?.qualified()?.replace("kotlin.collections.Mutable", "kotlin.collections.")
        ?.takeUnless { it.startsWith("java.lang.") || it in JAVA_COLLECTIONS }

    /** Returns the columns the key and column annotations of a property name. */
    private fun columnNames(property: KSPropertyDeclaration): List<ColumnName> = property.annotated().flatMap { it.annotations }.flatMap(::columnNames).distinct().toList()

    private fun columnNames(annotation: KSAnnotation): Sequence<ColumnName> {
        val value = annotation.argument("value")
        return when (declaration(annotation.annotationType.resolve())?.qualified()) {
            DB_COLUMNS -> (value as? List<*>).orEmpty().asSequence().filterIsInstance<KSAnnotation>().flatMap(::columnNames)
            PK, FK, DB_COLUMN -> sequenceOf(value, annotation.argument("name")).filterIsInstance<String>().filter { it.isNotEmpty() }
                .map { ColumnName(it, annotation.argument("escape") == true) }
            else -> emptySequence()
        }
    }

    private fun source(type: KSClassDeclaration): KSClassDeclaration? = (type.annotation(PROJECTION_OF)?.argument("value") as? KSType)?.let(::declaration)

    private fun sourceOf(type: KSClassDeclaration): KSClassDeclaration = source(type) ?: type

    /** Returns the type a property refers to, which is the type argument of a reference. */
    private fun target(property: KSPropertyDeclaration): KSClassDeclaration? {
        val type = actual(property.type.resolve())
        return if (type.declaration.qualifiedName?.asString() == REF) {
            type.arguments.firstOrNull()?.type?.resolve()?.let(::declaration)
        } else {
            declaration(type)
        }
    }

    private fun isPartOfHierarchy(type: KSClassDeclaration): Boolean = Modifier.SEALED in type.modifiers ||
        type.superTypes.mapNotNull { declaration(it.resolve()) }.any { Modifier.SEALED in it.modifiers && it.implements(ENTITY) }

    /** Returns the class of a type, or `null` when it is not known or not a class. */
    private fun declaration(type: KSType): KSClassDeclaration? = actual(type).takeUnless { it.isError }?.declaration as? KSClassDeclaration

    /** Returns whether a class is a data class or a Java record. */
    private fun KSClassDeclaration.isRecord(): Boolean = Modifier.DATA in modifiers || implements("java.lang.Record")

    private fun KSClassDeclaration.name(): String = simpleName.asString()

    private fun KSClassDeclaration.qualified(): String = qualifiedName?.asString() ?: name()

    private fun KSClassDeclaration.canNameSource(): Boolean = implements(DATA) && !implements(ENTITY)

    /**
     * Returns whether a class is an entity or a projection. A class that names its source is a projection,
     * whether it implements `Projection` or `Data` alone.
     */
    private fun KSClassDeclaration.isEntityOrProjection(): Boolean = implements(ENTITY) || implements(PROJECTION) || has(PROJECTION_OF)

    private fun KSClassDeclaration.implements(name: String): Boolean = qualified() == name || getAllSuperTypes().any { it.declaration.qualifiedName?.asString() == name }

    private fun KSPropertyDeclaration.name(): String = simpleName.asString()

    private fun KSPropertyDeclaration.path(): String = "${declaringClass()?.name()}.${name()}"

    private fun KSPropertyDeclaration.declaringClass(): KSClassDeclaration? = parentDeclaration as? KSClassDeclaration

    /** Returns what carries the annotations of a property: the property itself and its constructor parameter. */
    private fun KSPropertyDeclaration.annotated(): Sequence<KSAnnotated> = sequenceOf(this) +
        declaringClass()?.primaryConstructor?.parameters.orEmpty().filter { it.name?.asString() == name() }

    /**
     * Returns whether a property has an annotation. One of a projection is a key when the one of its source is, whether or
     * not the projection repeats the annotation.
     */
    private fun KSPropertyDeclaration.has(annotation: String): Boolean = declares(annotation) ||
        annotation in KEYS &&
        keyProperty(this)?.declares(annotation) == true ||
        annotation == FK &&
        foreignKeyProperty(this)?.let { it.declares(FK) || foreignKeyProperty(it)?.declares(FK) == true } == true

    /** Returns whether a property is a list that is read in the statement of its projection. */
    private fun KSPropertyDeclaration.isJoined(): Boolean = projected("joined") == true

    /** Returns the type that a list goes through, or `null` for a list that names none. */
    private fun KSPropertyDeclaration.through(): KSType? = (projected("through") as? KSType)?.takeUnless { declaration(it)?.qualified() == DATA }

    /**
     * Returns the path that `@Projected` names for a property of a projection, or `null` for a property that names none, and
     * for one whose class names no source.
     */
    private fun KSPropertyDeclaration.sourcePath(): String? = (projected("value") as? String)
        ?.takeIf { it.isNotEmpty() && declaringClass()?.has(PROJECTION_OF) == true }

    /** Returns whether a property reads one of the source itself, rather than one that a path can lead to. */
    private fun KSPropertyDeclaration.isOwn(): Boolean = sourcePath()?.contains('.') != true

    /** Returns whether a property is a list that no annotation maps to a column. */
    private fun KSPropertyDeclaration.isPlainList(): Boolean = declaration(type.resolve())?.qualified() in LISTS && !isColumn()

    /** Returns the value `@Projected` has for an attribute, or `null` for a property without the annotation. */
    private fun KSPropertyDeclaration.projected(attribute: String): Any? = annotated().firstNotNullOfOrNull { it.annotation(PROJECTED) }?.argument(attribute)

    private fun KSPropertyDeclaration.declares(annotation: String): Boolean = annotated().any { it.annotation(annotation) != null }

    /** Returns whether an annotation maps a property to a column, by a JSON module or a converter. */
    private fun KSPropertyDeclaration.isColumn(): Boolean = has(JSON) ||
        annotated().any { it.annotation(CONVERT)?.argument("disableConversion") == false }

    /** Returns the form in which a UUID is stored, as `@DbUuid` declares: the name of the constant. */
    private fun KSPropertyDeclaration.uuidForm(): String {
        val form = annotated().firstNotNullOfOrNull { it.annotation(DB_UUID) }?.argument("value")
        // The value is the type of the constant in KSP 1, and its declaration in KSP 2.
        val constant = (form as? KSType)?.declaration ?: form as? KSDeclaration
        return constant?.simpleName?.asString() ?: "NATIVE"
    }

    /** Returns whether a property declares another form for the UUID of its source than that one has. */
    private fun storesUuidDifferently(property: KSPropertyDeclaration, source: KSPropertyDeclaration): Boolean = property.declares(DB_UUID) &&
        !source.isColumn() &&
        declaration(source.type.resolve())?.qualified() == "java.util.UUID" &&
        property.uuidForm() != source.uuidForm()

    /** Returns whether a property declares how its value is read, rather than taking that from its source. */
    private fun KSPropertyDeclaration.declaresValueMapping(): Boolean = VALUE_MAPPINGS.any { has(it) }

    /** Returns whether the record a property holds is read as part of the row, which no converter can change. */
    private fun KSPropertyDeclaration.isPartOfRow(): Boolean = has(FK) || has(INLINE)

    private fun KSClassDeclaration.has(annotation: String): Boolean = annotation(annotation) != null

    private fun KSAnnotated.annotation(name: String): KSAnnotation? = annotations.firstOrNull { declaration(it.annotationType.resolve())?.qualified() == name }

    /** Returns the value of an attribute, which is its default when the annotation leaves it out. */
    private fun KSAnnotation.argument(name: String): Any? = (arguments + defaultArguments).firstOrNull { it.name?.asString() == name }?.value

    private companion object {
        const val PROJECTION_OF = "st.orm.ProjectionOf"
        const val DATA = "st.orm.Data"
        const val ENTITY = "st.orm.Entity"
        const val PROJECTION = "st.orm.Projection"
        const val REF = "st.orm.Ref"
        const val PK = "st.orm.PK"
        const val FK = "st.orm.FK"
        const val UK = "st.orm.UK"
        const val INLINE = "st.orm.Inline"
        const val DB_COLUMN = "st.orm.DbColumn"
        const val DB_COLUMNS = "st.orm.DbColumns"
        const val DB_ENUM = "st.orm.DbEnum"
        const val DB_UUID = "st.orm.DbUuid"
        const val JSON = "st.orm.Json"
        const val CONVERT = "st.orm.Convert"
        const val PROJECTED = "st.orm.Projected"

        /** The type of a list, which is read-only. */
        val LISTS = setOf("kotlin.collections.List", "java.util.List")
        val CONTAINERS = setOf("kotlin.collections.Iterable", "java.lang.Iterable", "kotlin.collections.Map", "java.util.Map", "kotlin.Array")

        /** The mutable collection types, and the read-only type to declare in place of each. */
        val READ_ONLY_COLLECTIONS = listOf("List", "Set", "Map", "Collection").associateBy { "kotlin.collections.Mutable$it" }

        /** The Java collections that a Kotlin collection is at run time. */
        val JAVA_COLLECTIONS = setOf("Iterator", "ListIterator", "Collection", "List", "Set", "Map").map { "java.util.$it" }

        /** The id types of a projection without an id. */
        val NO_ID = setOf("java.lang.Void", "kotlin.Nothing")
        val VALUE_MAPPINGS = listOf(CONVERT, JSON, DB_ENUM, DB_UUID)
        val KEYS = setOf(PK, FK, UK)
        const val PROJECTION_QUERY = "st.orm.ProjectionQuery"
        val TABLE_ANNOTATIONS = listOf("st.orm.DbTable", PROJECTION_QUERY)
        val COLUMN_ANNOTATIONS = listOf(PK, FK, INLINE, DB_COLUMN, DB_COLUMNS, DB_ENUM, DB_UUID, UK, "st.orm.Version", "st.orm.Persist")
    }
}
