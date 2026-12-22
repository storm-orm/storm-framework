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
import java.lang.ref.ReferenceQueue
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap

/**
 * The instances read from JSON that are still in use, so that a later read of an equal value returns the same
 * instance. An instance is held weakly: the pool keeps nothing alive, and an entry goes when its instance does.
 *
 * Only instances without state of their own belong here: detached refs, loaded refs and records. A ref made by a
 * ref factory remembers what it fetched and stays out.
 *
 * @since 1.17
 */
internal object InstancePool {
    private val entries = ConcurrentHashMap<Any, Entry>()
    private val released = ReferenceQueue<Any>()

    /**
     * Returns the instance in use for the given key, or null when there is none.
     */
    fun <V : Any> get(key: Any): V? {
        drain()
        @Suppress("UNCHECKED_CAST")
        return entries[key]?.get() as V?
    }

    /**
     * Returns the instance in use for the given key, which is the given value unless another read was first.
     */
    fun <V : Any> put(key: Any, value: V): V {
        drain()
        val entry = Entry(key, value, released)
        while (true) {
            val existing = entries.putIfAbsent(key, entry) ?: return value
            @Suppress("UNCHECKED_CAST")
            (existing.get() as V?)?.let { return it }
            entries.remove(key, existing)
        }
    }

    private fun drain() {
        while (true) {
            val entry = released.poll() as Entry? ?: return
            entries.remove(entry.key, entry)
        }
    }

    private class Entry(val key: Any, value: Any, queue: ReferenceQueue<Any>) : WeakReference<Any>(value, queue)
}

/** The key of an unloaded ref: every detached ref of one type and id is the same value. */
internal data class UnloadedKey(val type: Class<*>, val id: Any)

/**
 * The key of a loaded ref or a record: the type and the JSON it was read from, for the [Json] that read it, whose
 * settings and serializers decide what that JSON becomes. The JSON is kept as text, which is the compact form.
 */
internal data class SourceKey(val json: Json, val type: Class<*>, val loadedRef: Boolean, val source: String)
