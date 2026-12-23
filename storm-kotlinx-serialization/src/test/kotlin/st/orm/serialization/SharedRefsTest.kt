package st.orm.serialization

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.kotest.matchers.types.shouldNotBeSameInstanceAs
import kotlinx.serialization.Contextual
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import org.junit.jupiter.api.Test
import st.orm.Data
import st.orm.Entity
import st.orm.PK
import st.orm.Projection
import st.orm.Ref
import st.orm.StormConfig.JSON_INSTANCE_POOL
import st.orm.core.spi.RefFactory
import st.orm.serialization.model.VetSpecialty
import st.orm.serialization.model.VetSpecialtyPK
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors

/**
 * The refs read through the Storm module: equal detached refs share one instance, among the values of one read and
 * among reads, loaded refs are shared by the JSON they are read from, and the refs made by a ref factory are
 * shared within one `@Json` column value only.
 */
internal class SharedRefsTest {

    @Serializable
    data class Owner(
        @PK val id: Int = 0,
        val name: String,
    ) : Entity<Int>

    @Serializable
    data class OwnerSummary(
        @PK val id: Int = 0,
        val name: String,
    ) : Projection<Int>

    @Serializable
    data class Pet(
        @PK val id: Int = 0,
        @Contextual val owner: Ref<Owner>,
    ) : Entity<Int>

    @Serializable
    data class Summaries(val refs: List<@Contextual Ref<OwnerSummary>>)

    @Serializable
    data class VetSpecialties(val refs: List<@Contextual Ref<VetSpecialty>>)

    @Serializable
    sealed interface Event

    @Serializable
    @SerialName("adopted")
    data class Adopted(@Contextual val from: Ref<Owner>, @Contextual val to: Ref<Owner>) : Event

    private class CountingRefFactory : RefFactory {
        var created = 0

        override fun <T : Data, ID : Any> create(type: Class<T>, pk: ID): Ref<T> {
            created++
            return Ref.of(type, pk)
        }

        @Suppress("UNCHECKED_CAST")
        override fun <T : Data, ID : Any> create(record: T, pk: ID): Ref<T> = Ref.of(record.javaClass as Class<T>, pk)
    }

    private val json = Json { serializersModule = StormSerializers }

    private val pets = ListSerializer(Pet.serializer())

    private val betty = """{"@entity":{"id":7,"name":"Betty"}}"""

    @Test
    fun `equal unloaded refs are one instance`() {
        val result = json.decodeFromString(pets, """[{"id":1,"owner":7},{"id":2,"owner":8},{"id":3,"owner":7}]""")
        result[0].owner shouldBeSameInstanceAs result[2].owner
        result[0].owner shouldNotBeSameInstanceAs result[1].owner
        result[2].owner.id() shouldBe 7
    }

    @Test
    fun `equal unloaded refs with a compound key are one instance`() {
        val result = json.decodeFromString(
            VetSpecialties.serializer(),
            """{"refs":[{"vetId":1,"specialtyId":2},{"vetId":1,"specialtyId":3},{"vetId":1,"specialtyId":2}]}""",
        )
        result.refs[0] shouldBeSameInstanceAs result.refs[2]
        result.refs[0] shouldNotBeSameInstanceAs result.refs[1]
        result.refs[2].id() shouldBe VetSpecialtyPK(1, 2)
    }

    @Test
    fun `loaded refs read from equal JSON are one instance`() {
        val result = json.decodeFromString(pets, """[{"id":1,"owner":$betty},{"id":2,"owner":$betty}]""")
        result[0].owner shouldBeSameInstanceAs result[1].owner
        result[1].owner.getOrNull() shouldBe Owner(7, "Betty")
        val summaries = json.decodeFromString(
            Summaries.serializer(),
            """{"refs":[{"@id":7,"@projection":{"id":7,"name":"Betty"}},{"@id":7,"@projection":{"id":7,"name":"Betty"}}]}""",
        )
        summaries.refs[0] shouldBeSameInstanceAs summaries.refs[1]
        summaries.refs[1].getOrNull() shouldBe OwnerSummary(7, "Betty")
    }

    @Test
    fun `loaded refs with the same id and other content keep their own record`() {
        val result = json.decodeFromString(
            pets,
            """[{"id":1,"owner":$betty},{"id":2,"owner":{"@entity":{"id":7,"name":"Elizabeth"}}}]""",
        )
        result[0].owner.getOrNull() shouldBe Owner(7, "Betty")
        result[1].owner.getOrNull() shouldBe Owner(7, "Elizabeth")
    }

    @Test
    fun `an unloaded ref stays unloaded next to its loaded form`() {
        val text = """[{"id":1,"owner":7},{"id":2,"owner":$betty},{"id":3,"owner":7}]"""
        val result = json.decodeFromString(pets, text)
        result[0].owner.isLoaded shouldBe false
        result[1].owner.isLoaded shouldBe true
        result[0].owner shouldBeSameInstanceAs result[2].owner
        json.encodeToString(pets, result) shouldBe text
    }

    @Test
    fun `equal refs of two reads are one instance`() {
        val text = """[{"id":1,"owner":7},{"id":2,"owner":$betty}]"""
        val first = json.decodeFromString(pets, text)
        val second = json.decodeFromString(pets, text)
        second[0].owner shouldBeSameInstanceAs first[0].owner
        second[1].owner shouldBeSameInstanceAs first[1].owner
    }

    @Test
    fun `another Json reads its own loaded refs`() {
        val lenient = Json {
            serializersModule = StormSerializers
            ignoreUnknownKeys = true
        }
        val text = """[{"id":1,"owner":7},{"id":2,"owner":$betty}]"""
        val first = json.decodeFromString(pets, text)
        val second = lenient.decodeFromString(pets, text)
        second[0].owner shouldBeSameInstanceAs first[0].owner
        second[1].owner shouldNotBeSameInstanceAs first[1].owner
        second[1].owner.getOrNull() shouldBe first[1].owner.getOrNull()
    }

    @Test
    fun `a failed read leaves the refs of other reads as they are`() {
        val before = json.decodeFromString(pets, """[{"id":1,"owner":7}]""")
        shouldThrow<SerializationException> {
            json.decodeFromString(pets, """[{"id":1,"owner":7},{"id":2,"owner":true}]""")
        }
        shouldThrow<SerializationException> {
            json.decodeFromString(pets, """[{"id":1,"owner":{"@entity":{"id":7}}}]""")
        }
        val after = json.decodeFromString(pets, """[{"id":1,"owner":7}]""")
        after[0].owner shouldBeSameInstanceAs before[0].owner
    }

    @Test
    fun `refs made by a ref factory are an instance of their own`() {
        val factory = CountingRefFactory()
        val attached = Json { serializersModule = StormSerializersModule { factory } }
        val result = attached.decodeFromString(
            pets,
            """[{"id":1,"owner":7},{"id":2,"owner":7},{"id":3,"owner":$betty},{"id":4,"owner":$betty}]""",
        )
        factory.created shouldBe 2
        result[0].owner shouldNotBeSameInstanceAs result[1].owner
        result[2].owner shouldNotBeSameInstanceAs result[3].owner
        result[2].owner.getOrNull() shouldBe Owner(7, "Betty")
    }

    @Test
    fun `refs made by a ref factory are shared within one column value`() {
        val factory = CountingRefFactory()
        val attached = Json { serializersModule = StormSerializersModule { factory } }
        val text = """[{"id":1,"owner":7},{"id":2,"owner":7},{"id":3,"owner":$betty},{"id":4,"owner":$betty}]"""
        val (first, second) = sharingInstances {
            attached.decodeFromString(pets, text) to attached.decodeFromString(pets, text)
        }
        first[0].owner shouldBeSameInstanceAs first[1].owner
        first[2].owner shouldBeSameInstanceAs first[3].owner
        second[0].owner shouldBeSameInstanceAs first[0].owner
        val other = sharingInstances { attached.decodeFromString(pets, text) }
        other[0].owner shouldNotBeSameInstanceAs first[0].owner
        other[2].owner shouldNotBeSameInstanceAs first[2].owner
    }

    @Test
    fun `a column value read inside another keeps its own refs, and a failed one leaves the outer its own`() {
        val factory = CountingRefFactory()
        val attached = Json { serializersModule = StormSerializersModule { factory } }
        sharingInstances {
            val before = attached.decodeFromString(Pet.serializer(), """{"id":1,"owner":7}""")
            val inner = sharingInstances { attached.decodeFromString(Pet.serializer(), """{"id":2,"owner":7}""") }
            shouldThrow<IllegalStateException> { sharingInstances { error("failed") } }
            val after = attached.decodeFromString(Pet.serializer(), """{"id":3,"owner":7}""")
            inner.owner shouldNotBeSameInstanceAs before.owner
            after.owner shouldBeSameInstanceAs before.owner
        }
        val result = attached.decodeFromString(pets, """[{"id":1,"owner":7},{"id":2,"owner":7}]""")
        result[0].owner shouldNotBeSameInstanceAs result[1].owner
    }

    @Test
    fun `a serializer made by hand shares within one column value only`() {
        val serializer = ListSerializer(RefSerializer(Owner::class.java, { Owner.serializer() }))
        val text = """[7,7,$betty,$betty]"""
        val result = json.decodeFromString(serializer, text)
        result[0] shouldNotBeSameInstanceAs result[1]
        result[2] shouldNotBeSameInstanceAs result[3]
        result[2]!!.getOrNull() shouldNotBeSameInstanceAs result[3]!!.getOrNull()
        result[0] shouldBe result[1]
        val column = sharingInstances { json.decodeFromString(serializer, text) }
        column[0] shouldBeSameInstanceAs column[1]
        column[2] shouldBeSameInstanceAs column[3]
    }

    @Test
    fun `instances that were let go are read again, and shared from there`() {
        val text = """[{"id":1,"owner":7},{"id":2,"owner":$betty}]"""
        val before = json.decodeFromString(pets, text)
        InstancePool.release()
        val first = json.decodeFromString(pets, text)
        val second = json.decodeFromString(pets, text)
        first[0].owner shouldNotBeSameInstanceAs before[0].owner
        first[1].owner shouldNotBeSameInstanceAs before[1].owner
        first shouldBe before
        second[0].owner shouldBeSameInstanceAs first[0].owner
        second[1].owner shouldBeSameInstanceAs first[1].owner
    }

    @Test
    fun `a polymorphic value and a tree share their refs as text does`() {
        val event = json.decodeFromString(Event.serializer(), """{"type":"adopted","from":7,"to":7}""") as Adopted
        event.from shouldBeSameInstanceAs event.to
        val tree = json.encodeToJsonElement(pets, listOf(Pet(1, Ref.of(Owner::class.java, 7)), Pet(2, Ref.of(Owner::class.java, 7))))
        val result = json.decodeFromJsonElement(pets, tree)
        result[0].owner shouldBeSameInstanceAs result[1].owner
        result[0].owner shouldBeSameInstanceAs event.from
    }

    @Test
    fun `reads on several threads read equal values, and a later read shares`() {
        val threads = 8
        val barrier = CyclicBarrier(threads)
        val executor = Executors.newFixedThreadPool(threads)
        try {
            val text = """[{"id":1,"owner":4711},{"id":2,"owner":{"@entity":{"id":4711,"name":"Concurrent"}}}]"""
            val results = (1..threads)
                .map {
                    executor.submit(
                        Callable {
                            barrier.await()
                            json.decodeFromString(pets, text)
                        },
                    )
                }
                .map { it.get() }
            results.forEach { it shouldBe results[0] }
            val first = json.decodeFromString(pets, text)
            val second = json.decodeFromString(pets, text)
            second[0].owner shouldBeSameInstanceAs first[0].owner
            second[1].owner shouldBeSameInstanceAs first[1].owner
        } finally {
            executor.shutdownNow()
        }
    }

    private fun refGroup(type: Class<*>, id: Int) = InstancePool.group(InstancePool.unloadedRefHash(type, id), InstancePool.REF_SLOTS)

    /** Returns the given owner id, followed by as many other ids whose refs fall in its group. */
    private fun ownersOfOneGroup(id: Int, others: Int): List<Int> {
        val group = refGroup(Owner::class.java, id)
        return listOf(id) + generateSequence(id + 1) { it + 1 }.filter { refGroup(Owner::class.java, it) == group }.take(others)
    }

    private fun owners(vararg ids: Int) = json.decodeFromString(pets, ids.joinToString(",", "[", "]") { """{"id":1,"owner":$it}""" }).map { it.owner }

    @Test
    fun `refs that share a group each keep their instance, and the one that joined first makes room`() {
        InstancePool.release()
        val ids = ownersOfOneGroup(7, InstancePool.GROUP + 1)
        val first = owners(ids[0], ids[1], ids[2], ids[3])
        val second = owners(ids[0], ids[1], ids[2], ids[3])
        second.indices.forEach { second[it] shouldBeSameInstanceAs first[it] }
        // The first owner leaves for a fifth ref, and the second for a sixth.
        owners(ids[4], ids[5])
        owners(ids[3])[0] shouldBeSameInstanceAs first[3]
        owners(ids[2])[0] shouldBeSameInstanceAs first[2]
        val again = owners(ids[0])[0]
        again shouldNotBeSameInstanceAs first[0]
        again shouldBe first[0]
    }

    @Test
    fun `a ref of another type with the same hash is not taken for it, and both stay shared`() {
        InstancePool.release()
        // The hash comes from 31 times the hash of the type name plus the hash of the id.
        val other = 7 + 31 * (Owner::class.java.name.hashCode() - OwnerSummary::class.java.name.hashCode())
        InstancePool.unloadedRefHash(OwnerSummary::class.java, other) shouldBe InstancePool.unloadedRefHash(Owner::class.java, 7)
        val owner = owners(7)[0]
        val summary = json.decodeFromString(Summaries.serializer(), """{"refs":[$other]}""").refs[0]
        summary.type() shouldBe OwnerSummary::class.java
        summary.id() shouldBe other
        owners(7)[0] shouldBeSameInstanceAs owner
        json.decodeFromString(Summaries.serializer(), """{"refs":[$other]}""").refs[0] shouldBeSameInstanceAs summary
    }

    @Test
    fun `a module made with the instance pool turned off reads its own refs, and shares within one column value`() {
        System.setProperty(JSON_INSTANCE_POOL, "false")
        val unpooled = try {
            Json { serializersModule = StormSerializersModule() }
        } finally {
            System.clearProperty(JSON_INSTANCE_POOL)
        }
        val text = """[{"id":1,"owner":7},{"id":2,"owner":7},{"id":3,"owner":$betty},{"id":4,"owner":$betty}]"""
        val result = unpooled.decodeFromString(pets, text)
        result[0].owner shouldNotBeSameInstanceAs result[1].owner
        result[0].owner shouldBe result[1].owner
        result[2].owner shouldNotBeSameInstanceAs result[3].owner
        result[2].owner.getOrNull() shouldNotBeSameInstanceAs result[3].owner.getOrNull()
        result[2].owner.getOrNull() shouldBe Owner(7, "Betty")
        val column = sharingInstances { unpooled.decodeFromString(pets, text) }
        column[0].owner shouldBeSameInstanceAs column[1].owner
        column[2].owner shouldBeSameInstanceAs column[3].owner
        // A module made after the property is gone shares between reads as before.
        owners(7)[0] shouldBeSameInstanceAs owners(7)[0]
    }

    private fun sourceGroup(type: Class<*>, source: String) = InstancePool.group(
        InstancePool.sourceHash(type, InstancePool.sourceText(Json.parseToJsonElement(source))!!),
        InstancePool.SOURCE_SLOTS,
    )

    private fun loadedOwner(name: String) = """{"@entity":{"id":7,"name":"$name"}}"""

    private fun loadedOwners(vararg names: String) = json.decodeFromString(pets, names.joinToString(",", "[", "]") { """{"id":1,"owner":${loadedOwner(it)}}""" }).map { it.owner }

    @Test
    fun `loaded refs whose JSON shares a group stay shared, and the one that joined first makes room`() {
        InstancePool.release()
        val group = sourceGroup(Owner::class.java, betty)
        val names = generateSequence(0) { it + 1 }.map { "Betty $it" }
            .filter { sourceGroup(Owner::class.java, loadedOwner(it)) == group }
            .take(InstancePool.GROUP)
            .toList()
        val first = loadedOwners("Betty", names[0], names[1], names[2])
        val second = loadedOwners("Betty", names[0], names[1], names[2])
        second.indices.forEach { second[it] shouldBeSameInstanceAs first[it] }
        second[1].getOrNull() shouldBe Owner(7, names[0])
        loadedOwners(names[3])
        loadedOwners(names[2])[0] shouldBeSameInstanceAs first[3]
        val again = loadedOwners("Betty")[0]
        again shouldNotBeSameInstanceAs first[0]
        again.getOrNull() shouldBe Owner(7, "Betty")
    }

    @Test
    fun `a loaded ref of another type in the same group is not taken for it, and both stay shared`() {
        InstancePool.release()
        val group = sourceGroup(Owner::class.java, betty)

        fun projection(id: Int) = """{"@id":$id,"@projection":{"id":$id,"name":"Betty"}}"""
        val id = generateSequence(0) { it + 1 }.first { sourceGroup(OwnerSummary::class.java, projection(it)) == group }
        val owner = loadedOwners("Betty")[0]
        val summary = json.decodeFromString(Summaries.serializer(), """{"refs":[${projection(id)}]}""").refs[0]
        summary.getOrNull() shouldBe OwnerSummary(id, "Betty")
        loadedOwners("Betty")[0] shouldBeSameInstanceAs owner
        json.decodeFromString(Summaries.serializer(), """{"refs":[${projection(id)}]}""").refs[0] shouldBeSameInstanceAs summary
    }

    /** A module of its own, so that what it learned about a type starts here. */
    private val fresh = Json { serializersModule = StormSerializersModule() }

    private fun loaded(ids: Iterable<Int>) = fresh.decodeFromString(
        pets,
        ids.joinToString(",", "[", "]") { """{"id":1,"owner":{"@entity":{"id":$it,"name":"Owner $it"}}}""" },
    )

    @Test
    fun `loaded refs of a type that does not repeat are read directly for a while, and then shared again`() {
        loaded(1..Sampling.EARLY)
        val paused = loaded(List(Sampling.PAUSE) { 0 })
        paused[0].owner shouldNotBeSameInstanceAs paused[1].owner
        paused[0].owner.getOrNull() shouldNotBeSameInstanceAs paused[1].owner.getOrNull()
        paused[0].owner shouldBe paused[1].owner
        val resumed = loaded(List(4) { 0 })
        resumed[1].owner shouldBeSameInstanceAs resumed[0].owner
    }

    @Test
    fun `a loaded ref with JSON over the limit is read as its own instance`() {
        val name = "x".repeat(InstancePool.MAX_SOURCE_LENGTH + 1)
        val long = """{"@entity":{"id":7,"name":"$name"}}"""
        val result = json.decodeFromString(pets, """[{"id":1,"owner":$long},{"id":2,"owner":$long}]""")
        result[0].owner shouldNotBeSameInstanceAs result[1].owner
        result[0].owner.getOrNull() shouldBe Owner(7, name)
        val nested = "[".repeat(600) + "]".repeat(600)
        InstancePool.sourceText(Json.parseToJsonElement(nested)) shouldBe null
        InstancePool.sourceText(Json.parseToJsonElement("""{"a":[$nested]}""")) shouldBe null
    }

    @Test
    fun `the text of a JSON value keeps unequal values apart`() {
        fun text(source: String) = InstancePool.sourceText(Json.parseToJsonElement(source))
        text("""{"a":"1","b":[null,true,1.0]}""") shouldBe text("""{ "a" : "1", "b" : [null, true, 1.0] }""")
        text("""{"a":"1"}""") shouldNotBe text("""{"a":1}""")
        text("""["ab","c"]""") shouldNotBe text("""["a","bc"]""")
        text("""{"a":{"b":1}}""") shouldNotBe text("""{"a":[{"b":1}]}""")
        text("""[1,[2]]""") shouldNotBe text("""[[1],2]""")
        text("""["a\"b"]""") shouldNotBe text("""["a","b"]""")
    }
}
