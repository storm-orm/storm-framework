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
package st.orm.serialization

import kotlinx.serialization.*
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.buildSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.modules.SerializersModule
import st.orm.*
import st.orm.StormConfig.JSON_INSTANCE_POOL
import st.orm.core.spi.RefFactory
import st.orm.core.spi.StormConfigHelper.getBoolean
import st.orm.core.spi.TypeDiscovery
import st.orm.core.template.impl.InstanceSharing
import st.orm.core.template.impl.RefJsonSupport
import st.orm.core.template.impl.RefJsonSupport.ENTITY_FIELD
import st.orm.core.template.impl.RefJsonSupport.ID_FIELD
import st.orm.core.template.impl.RefJsonSupport.PROJECTION_FIELD
import java.util.concurrent.ConcurrentHashMap
import java.util.function.Supplier
import kotlin.reflect.KClass
import kotlin.reflect.full.starProjectedType

/**
 * The default serializers module for Storm ORM types.
 *
 * Includes contextual serialization support for [Ref] types using detached refs.
 * For attached refs (database-connected), use [StormSerializersModule] with a [RefFactory].
 *
 * Usage:
 * ```
 * val json = Json {
 *     serializersModule = StormSerializers
 * }
 * ```
 */
public val StormSerializers: SerializersModule = StormSerializersModule()

/**
 * Creates a [SerializersModule] for Storm ORM types with optional [RefFactory] support.
 *
 * This module registers contextual serializers for [Ref] types. Because kotlinx.serialization only
 * consults the [SerializersModule] for fields annotated with
 * [@Contextual][kotlinx.serialization.Contextual], [Ref] fields must carry that annotation:
 * ```
 * @Serializable
 * data class Order(
 *     @PK val id: Int = 0,
 *     @Contextual val customer: Ref<Customer>,
 * ) : Entity<Int>
 * ```
 *
 * Usage:
 * ```
 * val json = Json {
 *     serializersModule = StormSerializersModule()
 * }
 * ```
 *
 * Usage with RefFactory:
 * ```
 * val json = Json {
 *     serializersModule = StormSerializersModule {
 *         // Resolve from ThreadLocal, scope, or DI container
 *         MyRefFactoryHolder.current()
 *     }
 * }
 * ```
 *
 * The module also registers a contextual serializer for every `@Serializable` entity, projection and other
 * [Data] type of the application, taken from the type index the Storm metamodel processor writes. It reads and
 * writes the type as its own serializer does. A field that holds such a type directly can carry
 * [@Contextual][kotlinx.serialization.Contextual] too, so that equal records are one instance:
 * ```
 * @Serializable
 * data class Owner(
 *     @PK val id: Int = 0,
 *     @FK @Contextual val city: City,
 * ) : Entity<Int>
 * ```
 *
 * Values read through this module share their equal instances, as the rows of a query do: the detached [Ref]s
 * of one type and id are usually one instance, and so are the loaded refs and the `@Contextual` records read from
 * equal JSON by the same [Json], which are then decoded once. The module remembers a fixed number of the instances
 * it read most recently, so sharing costs the same however much is read, and reaches from one read into the
 * next. An unloaded ref stays unloaded next to its loaded form. With a [RefFactory] every read has its own
 * instances, because an attached ref remembers what it fetched.
 *
 * A module made while the system property `storm.json.instance_pool` is `false` remembers nothing: every value it
 * reads holds its own instances, except within one `@Json` column value.
 *
 * @param refFactoryProvider optional provider for [RefFactory] to create attached refs.
 *   When null, refs are created as detached via [Ref.of].
 *   The provider is invoked on each deserialization, allowing for ThreadLocal or
 *   scoped value resolution.
 */
public fun StormSerializersModule(
    refFactoryProvider: (() -> RefFactory?)? = null,
): SerializersModule = stormSerializersModule(refFactoryProvider, TypeDiscovery.getDataTypes())

/**
 * Creates the module for the given data types; the types of an application come from its type index.
 */
internal fun stormSerializersModule(
    refFactoryProvider: (() -> RefFactory?)?,
    dataTypes: Collection<Class<out Data>>,
): SerializersModule = SerializersModule {
    // Read once, here: a module shares in one way for as long as it is used.
    val pooled = getBoolean(StormConfig.defaults(), JSON_INSTANCE_POOL, true)
    for (dataType in dataTypes) {
        // A generic type has no serializer of its own to wrap: its serializer depends on its type arguments.
        if (dataType.isAnnotationPresent(Serializable::class.java) && dataType.typeParameters.isEmpty()) {
            @Suppress("UNCHECKED_CAST")
            contextual(
                dataType.kotlin as KClass<Data>,
                SharedDataSerializer(dataType as Class<Data>, refFactoryProvider, if (pooled) Sampling() else null),
            )
        }
    }
    // A ref serializer is made for every field that is read, so what it learned about its type is kept here.
    val samplings = ConcurrentHashMap<Class<*>, Sampling>()
    contextual(Ref::class) { typeArgs ->
        val targetSerializerAny = typeArgs.firstOrNull()
            ?: throw SerializationException(
                "Cannot determine Ref<T> target type: missing type argument. Ensure Ref has a concrete type.",
            )
        val targetClass = resolveTargetClass(targetSerializerAny)
        @Suppress("UNCHECKED_CAST")
        RefSerializer(
            targetClass = targetClass,
            targetSerializerProvider = { targetSerializerAny as KSerializer<Data> },
            refFactoryProvider = refFactoryProvider,
            sampling = if (pooled) samplings.computeIfAbsent(targetClass) { Sampling() } else null,
        ) as KSerializer<*>
    }
}

/** The refs and records of the `@Json` column value being read on this thread. */
private val SHARING = ThreadLocal<InstanceSharing?>()

/**
 * Runs the given block as the read of one `@Json` column value, whose equal refs and records are one instance,
 * also the refs made by a ref factory. A block inside it shares its own instances only and leaves the outer one
 * its own.
 */
internal fun <R> sharingInstances(block: () -> R): R {
    val outer = SHARING.get()
    SHARING.set(InstanceSharing())
    try {
        return block()
    } finally {
        if (outer == null) SHARING.remove() else SHARING.set(outer)
    }
}

/**
 * Reads and writes a data type as its own serializer does, and returns the record an earlier value holds for equal
 * JSON, which is then not decoded again. Without a sampling, only the values of one `@Json` column value share.
 */
private class SharedDataSerializer<T : Data>(
    private val type: Class<T>,
    private val refFactoryProvider: (() -> RefFactory?)?,
    private val sampling: Sampling?,
) : KSerializer<T> {
    // Lazy: the module is built before the first value is read, and resolving a serializer initializes its class.
    @OptIn(InternalSerializationApi::class)
    private val delegate: KSerializer<T> by lazy { type.kotlin.serializer() }

    override val descriptor: SerialDescriptor get() = delegate.descriptor

    override fun serialize(encoder: Encoder, value: T) {
        encoder.encodeSerializableValue(delegate, value)
    }

    override fun deserialize(decoder: Decoder): T {
        val scope = SHARING.get()
        // With a ref factory the record holds attached refs, which only the column value being read may share.
        val pooling = if (scope == null && refFactoryProvider?.invoke() == null) sampling else null
        if (decoder !is JsonDecoder || (scope == null && pooling?.sharing() != true)) {
            // Through the decoder rather than the delegate, which reads a polymorphic value by its discriminator.
            return decoder.decodeSerializableValue(delegate)
        }
        val source = decoder.decodeJsonElement()
        if (scope != null) {
            @Suppress("UNCHECKED_CAST")
            return scope.record(type, source) as T?
                ?: scope.record(type, source, decoder.json.decodeFromJsonElement(delegate, source))!!
        }
        return InstancePool.record(decoder.json, type, source, pooling) {
            decoder.json.decodeFromJsonElement(delegate, source)
        }
    }
}

/**
 * Serializer for Storm ORM [Ref] types.
 *
 * Serialization formats:
 * - **Loaded Entity**: `{"@entity": {...}}`
 * - **Loaded Projection**: `{"@id": ..., "@projection": {...}}`
 * - **Unloaded**: Raw id value (e.g., `42`, `"abc"`, or object for compound PK)
 *
 * Notes:
 * - Supports nullable Ref values *and* nullable values inside collections, e.g. `List<Ref<Foo>?>` and
 *   `List<Ref<Foo>>` containing `null` elements (JSON `null`).
 * - Requires JSON format (kotlinx.serialization Json).
 * - Equal detached and loaded refs usually share one instance; see [StormSerializersModule].
 */
public class RefSerializer<T : Data> internal constructor(
    private val targetClass: Class<out Data>,
    targetSerializerProvider: () -> KSerializer<T>,
    private val refFactoryProvider: (() -> RefFactory?)?,
    private val sampling: Sampling?,
) : KSerializer<Ref<T>?> {
    /**
     * Creates a serializer that stands on its own. Its refs are shared within one `@Json` column value only: the
     * instances that reads share with each other come from the serializer of [StormSerializersModule], whose ref
     * factory is also the one of the refs inside the records it reads.
     */
    public constructor(
        targetClass: Class<out Data>,
        targetSerializerProvider: () -> KSerializer<T>,
        refFactoryProvider: (() -> RefFactory?)? = null,
    ) : this(targetClass, targetSerializerProvider, refFactoryProvider, null)

    // Lazy - Only resolved when serializing/deserializing loaded entities.
    private val targetSerializer: KSerializer<T> by lazy(targetSerializerProvider)

    @OptIn(ExperimentalSerializationApi::class, InternalSerializationApi::class)
    override val descriptor: SerialDescriptor =
        buildSerialDescriptor("st.orm.Ref", SerialKind.CONTEXTUAL)

    override fun serialize(encoder: Encoder, value: Ref<T>?) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: throw SerializationException("RefSerializer requires JSON format")
        val element = serializeToJsonElement(jsonEncoder.json, value)
        jsonEncoder.encodeJsonElement(element)
    }

    override fun deserialize(decoder: Decoder): Ref<T>? {
        val jsonDecoder = decoder as? JsonDecoder
            ?: throw SerializationException("RefSerializer requires JSON format")
        val element = jsonDecoder.decodeJsonElement()
        return deserializeFromJsonElement(jsonDecoder.json, element)
    }

    private fun serializeToJsonElement(json: Json, ref: Ref<*>?): JsonElement {
        val loaded = ref?.getOrNull()
        return if (loaded != null) {
            buildJsonObject {
                if (loaded is Entity<*>) {
                    @Suppress("UNCHECKED_CAST")
                    put(ENTITY_FIELD, json.encodeToJsonElement(targetSerializer, loaded as T))
                } else {
                    put(ID_FIELD, encodeId(json, ref.type(), ref.id()))
                    @Suppress("UNCHECKED_CAST")
                    put(PROJECTION_FIELD, json.encodeToJsonElement(targetSerializer, loaded as T))
                }
            }
        } else {
            // If the Ref itself is null, or the id is null, serialize JSON null.
            encodeId(json, ref?.type(), ref?.id())
        }
    }

    private fun deserializeFromJsonElement(json: Json, element: JsonElement): Ref<T>? = when (element) {
        is JsonNull -> null
        is JsonObject -> deserializeObject(json, element)
        else -> {
            val id = decodeId(json, element, targetClass)
            @Suppress("UNCHECKED_CAST")
            createRef(targetClass as Class<Data>, id) as Ref<T>?
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun deserializeObject(json: Json, obj: JsonObject): Ref<T>? = try {
        when {
            obj.containsKey(ENTITY_FIELD) -> shareLoaded(json, obj) { unshared ->
                val entity = decodeRecord(json, obj.getValue(ENTITY_FIELD), unshared)
                RefJsonSupport.loadedRef(entity) as Ref<T>
            }
            obj.containsKey(PROJECTION_FIELD) -> shareLoaded(json, obj) { unshared ->
                val idElement = obj[ID_FIELD]
                    ?: throw SerializationException("$PROJECTION_FIELD requires $ID_FIELD field")
                // For @projection, @id must be present and non-null.
                if (idElement is JsonNull) {
                    throw SerializationException("$PROJECTION_FIELD requires non-null $ID_FIELD")
                }
                val id = decodeId(json, idElement, targetClass)
                val data = decodeRecord(json, obj.getValue(PROJECTION_FIELD), unshared)
                RefJsonSupport.loadedRef(targetClass, data, id) as Ref<T>
            }
            else -> {
                val pkType = RefJsonSupport.pkType(targetClass)
                if (pkType == null || !RefJsonSupport.isCompoundKey(pkType)) {
                    throw SerializationException(
                        "Ref object must contain $ENTITY_FIELD or $PROJECTION_FIELD",
                    )
                }
                // A plain object is the inline record of a compound PK; unloaded refs serialize compound PKs this way.
                createRef(targetClass as Class<Data>, decodeId(json, obj, targetClass)) as Ref<T>?
            }
        }
    } catch (e: IllegalArgumentException) {
        throw SerializationException(e.message, e)
    }

    /**
     * Returns the unloaded ref for the given id: the ref of the column value being read, or else the detached ref
     * an earlier value holds for the type and id. A ref made by a ref factory outside a column value is its own
     * instance.
     */
    private fun <D : Data> createRef(targetClass: Class<D>, id: Any): Ref<D>? {
        val scope = SHARING.get()
        val refFactory = refFactoryProvider?.invoke()
        if (scope == null && refFactory == null && sampling != null) {
            return InstancePool.unloadedRef(targetClass, id)
        }
        val ref = RefJsonSupport.refOf(targetClass, id, refFactory?.let { factory -> Supplier { factory } })
        return if (scope == null) ref else scope.unloaded(ref)
    }

    /**
     * Returns the loaded ref read from the given JSON: the one already read from equal JSON, or else the created
     * one. With a ref factory outside a column value the ref is its own instance, as the refs in its record are.
     */
    private fun shareLoaded(json: Json, source: JsonObject, create: (unshared: Boolean) -> Ref<T>): Ref<T> {
        val scope = SHARING.get()
        val attached = refFactoryProvider?.invoke() != null
        if (scope != null) {
            @Suppress("UNCHECKED_CAST")
            return scope.loaded(targetClass, source) as Ref<T>? ?: scope.loaded(targetClass, source, create(attached))!!
        }
        if (attached || sampling == null || !sampling.sharing()) {
            return create(true)
        }
        return InstancePool.loadedRef(json, targetClass, source, sampling) { create(false) }
    }

    /**
     * Decodes the record of a loaded ref, which is the instance a field that holds equal JSON directly has. A
     * record that is not to be shared is decoded as it is.
     */
    private fun decodeRecord(json: Json, source: JsonElement, unshared: Boolean): T {
        val scope = SHARING.get()
        if (scope != null) {
            @Suppress("UNCHECKED_CAST")
            return scope.record(targetClass, source) as T?
                ?: scope.record(targetClass, source, json.decodeFromJsonElement(targetSerializer, source))!!
        }
        if (unshared) {
            return json.decodeFromJsonElement(targetSerializer, source)
        }
        return InstancePool.record(json, targetClass, source, null) { json.decodeFromJsonElement(targetSerializer, source) }
    }

    private fun encodeId(json: Json, targetClass: Class<*>?, id: Any?): JsonElement {
        if (id == null || targetClass == null) return JsonNull
        val pkType = RefJsonSupport.pkType(targetClass)
        if (pkType != null) {
            val serializer = json.serializerOrNull(pkType)
            if (serializer != null) {
                @Suppress("UNCHECKED_CAST")
                return json.encodeToJsonElement(serializer as KSerializer<Any>, id)
            }
        }
        // Fallback for common primitive ids when PK type / serializer can't be resolved.
        return when (id) {
            is String -> JsonPrimitive(id)
            is Int -> JsonPrimitive(id)
            is Long -> JsonPrimitive(id)
            is Double -> JsonPrimitive(id)
            is Float -> JsonPrimitive(id)
            is Boolean -> JsonPrimitive(id)
            else -> throw SerializationException(
                "Cannot encode Ref id '$id': no serializer found for PK type '$pkType' and no primitive fallback applies",
            )
        }
    }

    /** Decodes the id from the given element, which is not JSON null. */
    private fun decodeId(json: Json, element: JsonElement, targetClass: Class<*>): Any {
        val pkType = RefJsonSupport.pkType(targetClass)
        if (pkType != null) {
            val serializer = json.serializerOrNull(pkType)
                ?: throw SerializationException(
                    "Cannot decode Ref id: no serializer found for PK type '$pkType'.",
                )
            @Suppress("UNCHECKED_CAST")
            return json.decodeFromJsonElement(serializer as KSerializer<Any>, element)
        }
        // Fallback for unknown PK type.
        return when (element) {
            is JsonPrimitive -> {
                when {
                    element.isString -> element.content
                    element.booleanOrNull != null -> element.boolean
                    element.intOrNull != null -> element.int
                    element.longOrNull != null -> element.long
                    element.doubleOrNull != null -> element.double
                    else -> throw SerializationException("Cannot decode Ref id from primitive: ${element.jsonPrimitive}")
                }
            }
            else -> throw SerializationException("Cannot decode Ref id from element: $element")
        }
    }
}

/**
 * Extension to get a serializer or null for a given class (kotlinx Json).
 */
private fun Json.serializerOrNull(kclass: KClass<*>): KSerializer<*>? = try {
    serializersModule.serializer(kclass.starProjectedType)
} catch (_: Exception) {
    null
}

/**
 * Extension to get a serializer or null for a given class (kotlinx Json).
 */
private fun Json.serializerOrNull(clazz: Class<*>): KSerializer<*>? = serializerOrNull(clazz.kotlin)

/**
 * Resolve the target class that a serializer was generated for.
 *
 * This is inherently a bit brittle in kotlinx.serialization; if Storm has a better source of truth
 * (e.g. ORMReflection mapping from serialName to class), prefer that and replace this method.
 */
private fun resolveTargetClass(serializer: KSerializer<*>): Class<out Data> {
    val serializerClass = serializer::class.java
    val serializerClassName = serializerClass.name
    // Strategy 1: For generated serializer class naming.
    when {
        serializerClassName.endsWith("\$\$\$serializer") -> {
            val targetClassName = serializerClassName.removeSuffix("\$\$\$serializer")
            loadDataClassOrNull(targetClassName, serializerClass.classLoader)?.let { return it }
        }
        serializerClassName.endsWith("\$\$serializer") -> {
            val targetClassName = serializerClassName.removeSuffix("\$\$serializer")
            loadDataClassOrNull(targetClassName, serializerClass.classLoader)?.let { return it }
        }
    }
    // Strategy 2: Use serialName from descriptor.
    @Suppress("OPT_IN_USAGE")
    val serialName = serializer.descriptor.serialName
    try {
        @Suppress("UNCHECKED_CAST")
        return resolveClassFromSerialName(serialName, serializerClass.classLoader)
    } catch (_: ClassNotFoundException) {
        // Continue.
    }
    throw SerializationException(
        "Cannot determine target class from serializer: ${serializerClass.name}, serialName: $serialName.",
    )
}

private fun resolveClassFromSerialName(name: String, classLoader: ClassLoader): Class<out Data> {
    // Try direct name first.
    loadDataClassOrNull(name, classLoader)?.let { return it }
    // Try converting dots to $ for nested classes, from right to left.
    val parts = name.split('.')
    for (i in parts.size - 2 downTo 1) {
        if (parts[i].firstOrNull()?.isUpperCase() == true) {
            val nestedName = parts.take(i).joinToString(".") + "." + parts.drop(i).joinToString("$")
            loadDataClassOrNull(nestedName, classLoader)?.let { return it }
        }
    }
    throw ClassNotFoundException("Could not resolve class from serialName: $name")
}

/**
 * Loads a [Data] class by name, or returns null when the name does not resolve to a loadable [Data] type.
 *
 * The class is loaded without initialization and validated to be a [Data] subtype before it is returned, so
 * a name that resolves to an unrelated class never triggers that class's static initializers. The serial
 * name a serializer reports is normally the declared entity or projection type, so this is defense in depth
 * against a serializer configured to report an arbitrary name.
 */
private fun loadDataClassOrNull(name: String, classLoader: ClassLoader): Class<out Data>? {
    val cls = try {
        Class.forName(name, false, classLoader)
    } catch (_: ClassNotFoundException) {
        return null
    } catch (_: LinkageError) {
        return null
    }
    if (!Data::class.java.isAssignableFrom(cls)) {
        throw SerializationException(
            "Refusing to deserialize Ref target that is not a Storm Data type: $name.",
        )
    }
    @Suppress("UNCHECKED_CAST")
    return cls as Class<out Data>
}
