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
import java.lang.ref.SoftReference
import java.util.concurrent.atomic.AtomicReferenceArray

/**
 * The instances most recently read from JSON, so that a read of an equal value returns the instance an earlier
 * value holds. Each table is indexed by hash: the hash of a value names a group of [GROUP] adjacent slots, which
 * hold the instances that joined that group last. A value that is not in its group joins it, and when the group is
 * full the instance that joined first leaves. Repeated values therefore usually share one instance.
 *
 * The table of detached refs grows when refs that repeat do not fit, up to [MAX_REF_SLOTS] slots; the tables keyed
 * by JSON keep their size. All of them are held softly, so they go when memory runs short.
 *
 * Only instances without state of their own belong here: detached refs, loaded refs and records. A ref made by a
 * ref factory remembers what it fetched and stays out.
 *
 * @since 1.17
 */
internal object InstancePool {
    /** The slots that one hash names. */
    const val GROUP: Int = 4

    /** The slots the table of detached refs starts with. A slot is one reference, so the table can be large. */
    const val REF_SLOTS: Int = 1 shl 16

    /** The slots the table of detached refs grows to at most. */
    const val MAX_REF_SLOTS: Int = 1 shl 20

    /** The slots of a table keyed by JSON. A slot of these tables also holds the JSON its instance was read from. */
    const val SOURCE_SLOTS: Int = 1 shl 12

    /** The longest JSON, in the form of [sourceText], that is shared; it bounds what one slot holds. */
    const val MAX_SOURCE_LENGTH: Int = 1024

    /** The number of refs not found in their group after which the table of detached refs decides whether to grow. */
    const val WINDOW: Int = 4096

    /** The table grows when at least one in this many of those refs had left its group last. */
    private const val RETURNING = 32

    /** The number of groups that are looked at to tell how full the table is. */
    private const val SAMPLED_GROUPS = 256

    /** A table that grows becomes this many times its size. */
    private const val GROWTH = 4

    private val unloadedRefs = RefTable()
    private val loadedRefs = Table<Entry>(SOURCE_SLOTS)
    private val records = Table<Entry>(SOURCE_SLOTS)

    /**
     * Returns the detached ref for the given type and id: the one its group holds, or else a new one, which
     * joins the group.
     */
    fun <T : Data> unloadedRef(type: Class<T>, id: Any): Ref<T> = unloadedRefs.ref(type, id)

    /** Returns the hash that places the detached ref for the given type and id in its table. */
    fun unloadedRefHash(type: Class<*>, id: Any): Int = spread(31 * type.name.hashCode() + id.hashCode())

    /** Returns the number of slots the groups of the table of detached refs have now. */
    fun unloadedRefSlots(): Int = unloadedRefs.size(unloadedRefs.slots())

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
        unloadedRefs.release()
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
    private open class Table<E : Any>(private val length: Int) {
        @Volatile
        protected var slots = SoftReference<AtomicReferenceArray<E>>(null)

        // Two threads that both find the table gone each start one, and one of the two stays.
        fun slots(): AtomicReferenceArray<E> = slots.get() ?: AtomicReferenceArray<E>(length).also { slots = SoftReference(it) }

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
     * The table of detached refs, which grows when refs that repeat do not fit. After its groups it has one more
     * slot per group, for the ref that left that group last. A ref found there is back right after it left: it
     * joins its group again as the instance it was, and it shows that the group holds too few refs.
     *
     * Per [WINDOW] refs that were not found in their group, the table counts the ones found in that slot. It
     * grows when they are at least one in [RETURNING] and at least half of its slots are taken:
     *
     * - Refs that never repeat are found in neither place. A few refs that repeat often among many that never do
     *   are found in their group, or now and then in that slot, which is far fewer than one in [RETURNING].
     * - Refs that fit are found in their group, and a table with room in which a few groups are crowded is not
     *   helped by more room.
     *
     * The counters are not synchronized: a lost update moves a decision by a few refs and nothing else, and of
     * the tables that two threads grow at the same time one stays.
     */
    private class RefTable : Table<Ref<*>>(REF_SLOTS + REF_SLOTS / GROUP) {
        private var missed = 0
        private var returned = 0

        /** Returns the number of slots that the groups of the given table have. */
        fun size(slots: AtomicReferenceArray<Ref<*>>): Int = slots.length() / (GROUP + 1) * GROUP

        fun <T : Data> ref(type: Class<T>, id: Any): Ref<T> {
            val slots = slots()
            val size = size(slots)
            val first = group(unloadedRefHash(type, id), size)
            for (position in 0 until GROUP) {
                val existing = slots.get(first + position) ?: break
                if (existing.type() === type && existing.id() == id) {
                    @Suppress("UNCHECKED_CAST")
                    return existing as Ref<T>
                }
            }
            val leftSlot = size + first / GROUP
            val left = slots.get(leftSlot)
            val ref = if (left != null && left.type() === type && left.id() == id) left.also { returned++ } else Ref.of(type, id)
            // The last ref of a full group leaves it, and takes the slot of the one that left before.
            slots.get(first + GROUP - 1)?.let { slots.lazySet(leftSlot, it) }
            join(slots, first, ref)
            if (++missed >= WINDOW) {
                val grows = returned * RETURNING >= missed && size < MAX_REF_SLOTS && halfFull(slots, size)
                missed = 0
                returned = 0
                if (grows) grow(slots, size)
            }
            @Suppress("UNCHECKED_CAST")
            return ref as Ref<T>
        }

        /** Returns whether at least half of the slots are taken, going by [SAMPLED_GROUPS] groups across the table. */
        private fun halfFull(slots: AtomicReferenceArray<Ref<*>>, size: Int): Boolean {
            val distance = size / SAMPLED_GROUPS
            var taken = 0
            for (sample in 0 until SAMPLED_GROUPS) {
                for (position in 0 until GROUP) {
                    if (slots.get(sample * distance + position) != null) taken++
                }
            }
            return taken * 2 >= SAMPLED_GROUPS * GROUP
        }

        /** Replaces the given table by a larger one that holds its refs, each group in its order. */
        private fun grow(current: AtomicReferenceArray<Ref<*>>, size: Int) {
            val largerSize = size * GROWTH
            val larger = AtomicReferenceArray<Ref<*>>(largerSize + largerSize / GROUP)
            // From the back: the refs that left come first and end up behind, and the front of a group comes last.
            for (index in current.length() - 1 downTo 0) {
                val ref = current.get(index) ?: continue
                join(larger, group(unloadedRefHash(ref.type(), ref.id()), largerSize), ref)
            }
            slots = SoftReference(larger)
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
