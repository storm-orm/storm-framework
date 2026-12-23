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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import st.orm.Data
import st.orm.Ref
import st.orm.StormConfig
import st.orm.StormConfig.JSON_INSTANCE_POOL_SIZE
import st.orm.core.spi.StormConfigHelper.getInt
import java.lang.ref.SoftReference
import java.util.concurrent.atomic.AtomicReferenceArray

/**
 * The instances most recently read from JSON, so that a read of an equal value returns the instance an earlier
 * value holds. Each table is indexed by hash: the hash of a value names a group of [GROUP] adjacent slots, which
 * hold the instances that joined that group last. A value that is not in its group joins it, and when the group is
 * full the instance that joined first leaves. Repeated values therefore usually share one instance.
 *
 * The tables are of a fixed size, so what they hold does not grow with what is read, and they are held softly, so
 * they go when memory runs short. The size of the table of detached refs comes from configuration, and a size of
 * zero means that nothing is held: the pool is then not asked at all.
 *
 * Only instances without state of their own belong here: detached refs, loaded refs and records. A ref made by a
 * ref factory remembers what it fetched and stays out.
 *
 * @since 1.17
 */
internal object InstancePool {
    /** The slots that one hash names. */
    const val GROUP: Int = 4

    /** The slots of the table of detached refs unless configured. A slot is one reference, so the table can be large. */
    const val REF_SLOTS: Int = 1 shl 16

    /** The most slots the table of detached refs can be configured to have. */
    const val MAX_REF_SLOTS: Int = 1 shl 24

    /** The slots of a table keyed by JSON. A slot of these tables also holds the JSON its instance was read from. */
    const val SOURCE_SLOTS: Int = 1 shl 12

    /** The longest JSON, in the form of [sourceText], that is shared; it bounds what one slot holds. */
    const val MAX_SOURCE_LENGTH: Int = 1024

    /** The table of detached refs, or null for a pool that holds nothing. */
    @Volatile
    private var unloadedRefs: Table<Ref<*>>? = null
    private val loadedRefs = Table<Entry>(SOURCE_SLOTS)
    private val records = Table<Entry>(SOURCE_SLOTS)

    init {
        configure()
    }

    /**
     * Applies the size from configuration ([StormConfig.defaults], which reads system properties): the slots of
     * the table of detached refs, rounded up to a power of two between [GROUP] and [MAX_REF_SLOTS], or zero for a
     * pool that holds nothing. The table starts empty.
     */
    fun configure() {
        val size = getInt(StormConfig.defaults(), JSON_INSTANCE_POOL_SIZE, REF_SLOTS)
        unloadedRefs = if (size <= 0) null else Table(roundedUp(size.coerceIn(GROUP, MAX_REF_SLOTS)))
    }

    private fun roundedUp(size: Int): Int = Integer.highestOneBit(size - 1) shl 1

    /** Returns the slots of the table of detached refs; zero for a pool that holds nothing. */
    fun refSlots(): Int = unloadedRefs?.size ?: 0

    /**
     * Returns the detached ref for the given type and id: the one its group holds, or else a new one, which
     * joins the group.
     */
    fun <T : Data> unloadedRef(type: Class<T>, id: Any): Ref<T> {
        val unloadedRefs = unloadedRefs ?: return Ref.of(type, id)
        val slots = unloadedRefs.slots()
        val first = group(unloadedRefHash(type, id), slots.length())
        for (position in 0 until GROUP) {
            val existing = slots.get(first + position) ?: break
            if (existing.type() === type && existing.id() == id) {
                @Suppress("UNCHECKED_CAST")
                return existing as Ref<T>
            }
        }
        val ref = Ref.of(type, id)
        unloadedRefs.join(slots, first, ref)
        return ref
    }

    /** Returns the hash that places the detached ref for the given type and id in its table. */
    fun unloadedRefHash(type: Class<*>, id: Any): Int = spread(31 * type.name.hashCode() + id.hashCode())

    /**
     * Returns the loaded ref read from the given JSON: the one its group holds that was read from equal JSON, or
     * else the created one, which joins the group. The sampling is told whether the ref was shared.
     */
    fun <V : Any> loadedRef(json: Json, type: Class<*>, source: JsonElement, sampling: Sampling, create: () -> V): V = share(loadedRefs, json, type, source, sampling, create)

    /**
     * Returns the record read from the given JSON: the one its group holds that was read from equal JSON, or
     * else the created one, which joins the group. The sampling, if any, is told whether the record was shared.
     */
    fun <V : Any> record(json: Json, type: Class<*>, source: JsonElement, sampling: Sampling?, create: () -> V): V = share(records, json, type, source, sampling, create)

    private fun <V : Any> share(
        table: Table<Entry>,
        json: Json,
        type: Class<*>,
        source: JsonElement,
        sampling: Sampling?,
        create: () -> V,
    ): V {
        val text = sourceText(source)
        if (text == null) {
            sampling?.count(false)
            return create()
        }
        val slots = table.slots()
        val first = group(sourceHash(type, text), slots.length())
        for (position in 0 until GROUP) {
            val existing = slots.get(first + position) ?: break
            if (existing.json === json && existing.type === type && existing.text == text) {
                sampling?.count(true)
                @Suppress("UNCHECKED_CAST")
                return existing.value as V
            }
        }
        sampling?.count(false)
        val value = create()
        table.join(slots, first, Entry(json, type, text, value))
        return value
    }

    /** Returns the hash that places the loaded ref or record of the given type, read from the given text. */
    fun sourceHash(type: Class<*>, text: String): Int = spread(31 * type.name.hashCode() + text.hashCode())

    /**
     * Returns the first slot of the group that the given hash names in a table of the given number of slots.
     * The slots of a group are adjacent, so consecutive hashes fill a table without sharing a slot.
     */
    fun group(hash: Int, slots: Int): Int = hash and (slots - 1) and -GROUP

    private fun spread(hash: Int): Int = hash xor (hash ushr 16)

    /**
     * Returns a text that two JSON values share exactly when they are equal with their fields in the same order,
     * or null when it would be longer than [MAX_SOURCE_LENGTH]. Every string is written with its length, so no
     * escaping is needed to keep two values apart.
     */
    fun sourceText(source: JsonElement): String? {
        val text = StringBuilder()
        return if (append(text, source)) text.toString() else null
    }

    private fun append(text: StringBuilder, source: JsonElement): Boolean {
        when (source) {
            is JsonNull -> text.append('n')
            is JsonPrimitive -> {
                text.append(if (source.isString) 's' else 'l')
                append(text, source.content)
            }
            is JsonArray -> {
                text.append('[')
                for (element in source) {
                    if (!append(text, element)) return false
                }
                text.append(']')
            }
            is JsonObject -> {
                text.append('{')
                for ((name, element) in source) {
                    append(text, name)
                    if (!append(text, element)) return false
                }
                text.append('}')
            }
        }
        return text.length <= MAX_SOURCE_LENGTH
    }

    private fun append(text: StringBuilder, content: String) {
        text.append(content.length).append(':')
        // A content that is too long by itself is not copied; its length alone takes the text over the limit.
        if (content.length <= MAX_SOURCE_LENGTH) text.append(content) else text.setLength(MAX_SOURCE_LENGTH + 1)
    }

    /** Lets go of every instance, as the memory manager does when memory runs short. */
    fun release() {
        unloadedRefs?.release()
        loadedRefs.release()
        records.release()
    }

    /**
     * The slots of one table, held softly as a whole: the memory manager takes a table back when memory runs
     * short or the table has not been used for a while, and the next read starts an empty one. The instances,
     * and the classes they belong to, are therefore not held for the life of the application.
     *
     * A group holds its instances in the order in which they joined, the last one in front and the empty slots
     * at the back. A lookup that finds its instance writes nothing. A slot holds one complete instance, and two
     * threads that join one group at the same time can drop an instance or leave it in two slots, which costs a
     * share and nothing else.
     */
    private class Table<E : Any>(val size: Int) {
        @Volatile
        private var slots = SoftReference<AtomicReferenceArray<E>>(null)

        // Two threads that both find the table gone each start one, and one of the two stays.
        fun slots(): AtomicReferenceArray<E> = slots.get() ?: AtomicReferenceArray<E>(size).also { slots = SoftReference(it) }

        /** Puts the instance in front of the group that starts at the given slot; the last one of a full group leaves. */
        fun join(slots: AtomicReferenceArray<E>, first: Int, instance: E) {
            for (position in GROUP - 1 downTo 1) {
                slots.lazySet(first + position, slots.get(first + position - 1))
            }
            slots.lazySet(first, instance)
        }

        fun release() {
            slots.clear()
        }
    }

    /**
     * What a slot holds: an instance, and the [Json], type and JSON it was read from. The settings and serializers
     * of a [Json] decide what JSON becomes, so the instances of two of them stay apart.
     */
    private class Entry(val json: Json, val type: Class<*>, val text: String, val value: Any)
}

/**
 * Decides whether the records, or the loaded refs, of one type are still worth sharing. Sharing one means writing
 * its JSON out as a text, and for a record reading it as a tree first, which costs more than reading it directly.
 * A type whose values do not repeat is therefore read directly for a while and then sampled again: its values may
 * repeat in what is read next.
 *
 * The counters are not synchronized. A lost update moves a decision by a few values and nothing else.
 */
internal class Sampling {
    private var seen = 0
    private var shared = 0
    private var paused = 0

    /** Returns whether the next value is to be shared; a value read during a pause counts towards its end. */
    fun sharing(): Boolean {
        if (paused == 0) {
            return true
        }
        paused--
        return false
    }

    /** Counts a value that went through the pool. */
    fun count(wasShared: Boolean) {
        seen++
        if (wasShared) shared++
        if ((seen == EARLY && shared == 0) || (seen == WINDOW && shared * WORTHWHILE < seen)) {
            paused = PAUSE
        } else if (seen < WINDOW) {
            return
        }
        seen = 0
        shared = 0
    }

    companion object {
        /** A type that shares nothing in this many values is paused. */
        const val EARLY: Int = 128

        /** A type that shares fewer than one in [WORTHWHILE] of this many values is paused. */
        const val WINDOW: Int = 1024
        const val WORTHWHILE: Int = 10

        /** The number of values read directly before the type is sampled again. */
        const val PAUSE: Int = 8192
    }
}
