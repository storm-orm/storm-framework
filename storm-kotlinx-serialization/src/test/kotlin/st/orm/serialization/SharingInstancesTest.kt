package st.orm.serialization

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.kotest.matchers.types.shouldNotBeSameInstanceAs
import kotlinx.serialization.Contextual
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import org.junit.jupiter.api.Test
import st.orm.Data
import st.orm.Entity
import st.orm.PK
import st.orm.Projection
import st.orm.Ref
import st.orm.core.spi.RefFactory
import st.orm.serialization.model.VetSpecialty
import st.orm.serialization.model.VetSpecialtyPK

/**
 * The refs of the values read inside [sharingInstances], as a strategy or as a block: equal unloaded refs are one instance, loaded refs are shared by
 * the JSON they are read from, and neither a read without the wrapper nor another read shares anything.
 */
internal class SharingInstancesTest {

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

    /** Reads its refs as a value of their own, the way a serializer that decodes a part by itself does. */
    @Serializable(with = InnerSerializer::class)
    data class Inner(val pets: List<Pet>)

    object InnerSerializer : KSerializer<Inner> {
        private val pets = ListSerializer(Pet.serializer())
        override val descriptor: SerialDescriptor = pets.descriptor

        override fun serialize(encoder: Encoder, value: Inner) = encoder.encodeSerializableValue(pets, value.pets)

        override fun deserialize(decoder: Decoder): Inner {
            val jsonDecoder = decoder as JsonDecoder
            return Inner(jsonDecoder.json.decodeFromJsonElement(pets.sharingInstances(), jsonDecoder.decodeJsonElement()))
        }
    }

    @Serializable
    data class Outer(val before: Pet, val inner: Inner, val after: Pet)

    private val json = Json { serializersModule = StormSerializers }

    private val pets = ListSerializer(Pet.serializer())

    @Test
    fun `equal unloaded refs of one read are one instance`() {
        val result = json.decodeFromString(
            pets.sharingInstances(),
            """[{"id":1,"owner":7},{"id":2,"owner":8},{"id":3,"owner":7}]""",
        )
        result[0].owner shouldBeSameInstanceAs result[2].owner
        result[0].owner shouldNotBeSameInstanceAs result[1].owner
        result[2].owner.id() shouldBe 7
    }

    @Test
    fun `equal unloaded refs with a compound key are one instance`() {
        val result = json.decodeFromString(
            VetSpecialties.serializer().sharingInstances(),
            """{"refs":[{"vetId":1,"specialtyId":2},{"vetId":1,"specialtyId":3},{"vetId":1,"specialtyId":2}]}""",
        )
        result.refs[0] shouldBeSameInstanceAs result.refs[2]
        result.refs[0] shouldNotBeSameInstanceAs result.refs[1]
        result.refs[2].id() shouldBe VetSpecialtyPK(1, 2)
    }

    @Test
    fun `loaded refs read from equal JSON are one instance`() {
        val result = json.decodeFromString(
            pets.sharingInstances(),
            """[{"id":1,"owner":{"@entity":{"id":7,"name":"Betty"}}},{"id":2,"owner":{"@entity":{"id":7,"name":"Betty"}}}]""",
        )
        result[0].owner shouldBeSameInstanceAs result[1].owner
        result[1].owner.getOrNull() shouldBe Owner(7, "Betty")
        val summaries = json.decodeFromString(
            Summaries.serializer().sharingInstances(),
            """{"refs":[{"@id":7,"@projection":{"id":7,"name":"Betty"}},{"@id":7,"@projection":{"id":7,"name":"Betty"}}]}""",
        )
        summaries.refs[0] shouldBeSameInstanceAs summaries.refs[1]
        summaries.refs[1].getOrNull() shouldBe OwnerSummary(7, "Betty")
    }

    @Test
    fun `loaded refs with the same id and other content keep their own record`() {
        val result = json.decodeFromString(
            pets.sharingInstances(),
            """[{"id":1,"owner":{"@entity":{"id":7,"name":"Betty"}}},{"id":2,"owner":{"@entity":{"id":7,"name":"Elizabeth"}}}]""",
        )
        result[0].owner.getOrNull() shouldBe Owner(7, "Betty")
        result[1].owner.getOrNull() shouldBe Owner(7, "Elizabeth")
    }

    @Test
    fun `an unloaded ref stays unloaded next to its loaded form`() {
        val text = """[{"id":1,"owner":7},{"id":2,"owner":{"@entity":{"id":7,"name":"Betty"}}},{"id":3,"owner":7}]"""
        val result = json.decodeFromString(pets.sharingInstances(), text)
        result[0].owner.isLoaded shouldBe false
        result[1].owner.isLoaded shouldBe true
        result[0].owner shouldBeSameInstanceAs result[2].owner
        json.encodeToString(pets, result) shouldBe text
    }

    @Test
    fun `a read without the wrapper shares nothing`() {
        val result = json.decodeFromString(pets, """[{"id":1,"owner":7},{"id":2,"owner":7}]""")
        result[0].owner shouldNotBeSameInstanceAs result[1].owner
    }

    @Test
    fun `two reads share nothing`() {
        val strategy = pets.sharingInstances()
        val first = json.decodeFromString(strategy, """[{"id":1,"owner":7}]""")
        val second = json.decodeFromString(strategy, """[{"id":1,"owner":7}]""")
        first[0].owner shouldNotBeSameInstanceAs second[0].owner
    }

    @Test
    fun `a read inside a read shares its own refs and leaves the outer read its own`() {
        val result = json.decodeFromString(
            Outer.serializer().sharingInstances(),
            """{"before":{"id":1,"owner":7},"inner":[{"id":2,"owner":7},{"id":3,"owner":7}],"after":{"id":4,"owner":7}}""",
        )
        result.inner.pets[0].owner shouldBeSameInstanceAs result.inner.pets[1].owner
        result.inner.pets[0].owner shouldNotBeSameInstanceAs result.before.owner
        result.before.owner shouldBeSameInstanceAs result.after.owner
    }

    @Test
    fun `the reads of one block share their refs, whatever strategy they use`() {
        val (first, second) = sharingInstances {
            json.decodeFromString(pets, """[{"id":1,"owner":7}]""") to
                json.decodeFromString(Pet.serializer(), """{"id":2,"owner":7}""")
        }
        first[0].owner shouldBeSameInstanceAs second.owner
        val later = sharingInstances { json.decodeFromString(Pet.serializer(), """{"id":2,"owner":7}""") }
        later.owner shouldNotBeSameInstanceAs second.owner
    }

    @Test
    fun `a block inside a block shares its own refs, and a failed block leaves nothing shared`() {
        sharingInstances {
            val before = json.decodeFromString(Pet.serializer(), """{"id":1,"owner":7}""")
            val inner = sharingInstances { json.decodeFromString(Pet.serializer(), """{"id":2,"owner":7}""") }
            shouldThrow<IllegalStateException> { sharingInstances { error("failed") } }
            val after = json.decodeFromString(Pet.serializer(), """{"id":3,"owner":7}""")
            inner.owner shouldNotBeSameInstanceAs before.owner
            after.owner shouldBeSameInstanceAs before.owner
        }
        val result = json.decodeFromString(pets, """[{"id":1,"owner":7},{"id":2,"owner":7}]""")
        result[0].owner shouldNotBeSameInstanceAs result[1].owner
    }

    @Test
    fun `a failed read leaves nothing shared`() {
        shouldThrow<SerializationException> {
            json.decodeFromString(pets.sharingInstances(), """[{"id":1,"owner":7},{"id":2,"owner":true}]""")
        }
        val result = json.decodeFromString(pets, """[{"id":1,"owner":7},{"id":2,"owner":7}]""")
        result[0].owner shouldNotBeSameInstanceAs result[1].owner
    }

    @Test
    fun `refs created by a ref factory are shared the same way`() {
        var created = 0
        val factory = object : RefFactory {
            override fun <T : Data, ID : Any> create(type: Class<T>, pk: ID): Ref<T> {
                created++
                return Ref.of(type, pk)
            }

            @Suppress("UNCHECKED_CAST")
            override fun <T : Data, ID : Any> create(record: T, pk: ID): Ref<T> = Ref.of(record.javaClass as Class<T>, pk)
        }
        val attached = Json { serializersModule = StormSerializersModule { factory } }
        val result = attached.decodeFromString(
            pets.sharingInstances(),
            """[{"id":1,"owner":7},{"id":2,"owner":8},{"id":3,"owner":7}]""",
        )
        created shouldBe 3
        result[0].owner shouldBeSameInstanceAs result[2].owner
        result[0].owner shouldNotBeSameInstanceAs result[1].owner
    }

    @Test
    fun `the wrapper reads a polymorphic value by its discriminator and a tree as it reads text`() {
        val strategy = Event.serializer().sharingInstances()
        strategy.sharingInstances() shouldBeSameInstanceAs strategy
        strategy.descriptor shouldBe Event.serializer().descriptor
        val event = json.decodeFromString(strategy, """{"type":"adopted","from":7,"to":7}""") as Adopted
        event.from shouldBeSameInstanceAs event.to
        val tree = json.encodeToJsonElement(pets, listOf(Pet(1, Ref.of(Owner::class.java, 7)), Pet(2, Ref.of(Owner::class.java, 7))))
        val result = json.decodeFromJsonElement(pets.sharingInstances(), tree)
        result[0].owner shouldBeSameInstanceAs result[1].owner
    }
}
