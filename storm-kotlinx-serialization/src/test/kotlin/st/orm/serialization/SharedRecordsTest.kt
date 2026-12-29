package st.orm.serialization

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.kotest.matchers.types.shouldNotBeSameInstanceAs
import kotlinx.serialization.Contextual
import kotlinx.serialization.ContextualSerializer
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.AbstractDecoder
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.modules.SerializersModule
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import st.orm.Data
import st.orm.Entity
import st.orm.PK
import st.orm.Ref
import st.orm.core.spi.Providers
import st.orm.core.spi.RefFactory
import st.orm.serialization.spi.JsonORMConverterProviderImpl
import java.net.URL
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.Enumeration
import java.util.IdentityHashMap

/**
 * The records read through the Storm module: an entity held directly by a `@Contextual` field is shared by the
 * JSON it is read from, with the record of a loaded ref too, for as long as its type repeats, and is read and
 * written as its own serializer does everywhere else.
 */
internal class SharedRecordsTest {

    @Serializable
    data class Country(
        @PK val id: Int = 0,
        val name: String,
    ) : Entity<Int>

    @Serializable
    data class City(
        @PK val id: Int = 0,
        val name: String,
        @Contextual val country: Country?,
    ) : Entity<Int>

    @Serializable
    sealed interface Animal : Entity<Int>

    @Serializable
    @SerialName("cat")
    data class Cat(@PK val id: Int = 0, val name: String) : Animal

    @Serializable
    data class Owner(
        @PK val id: Int = 0,
        @Contextual val city: City,
        @Contextual val pet: Animal? = null,
        val visited: List<@Contextual City> = emptyList(),
        @Contextual val born: Ref<City>? = null,
    ) : Entity<Int>

    /** Holds its city by a field that is not contextual. */
    @Serializable
    data class Plain(
        @PK val id: Int = 0,
        val city: City,
    ) : Entity<Int>

    /** A type with type arguments, which the module leaves to its own serializer. */
    @Serializable
    data class Page<T>(
        @PK val id: Int = 0,
        val content: List<T>,
    ) : Entity<Int>

    /** A data type that kotlinx.serialization does not read, which the module leaves alone. */
    data class Unserializable(
        @PK val id: Int = 0,
    ) : Entity<Int>

    private val json = Json {
        serializersModule = stormSerializersModule(
            null,
            listOf(Country::class.java, City::class.java, Animal::class.java, Owner::class.java, Page::class.java),
        )
    }

    private val owners = ListSerializer(Owner.serializer())

    private val factory = object : RefFactory {
        override fun <T : Data, ID : Any> create(type: Class<T>, pk: ID): Ref<T> = Ref.of(type, pk)

        @Suppress("UNCHECKED_CAST")
        override fun <T : Data, ID : Any> create(record: T, pk: ID): Ref<T> = Ref.of(record.javaClass as Class<T>, pk)
    }

    private val amsterdam = """{"id":7,"name":"Amsterdam","country":{"id":1,"name":"NL"}}"""

    @Test
    fun `equal records are one instance at every level`() {
        val text = """[{"id":1,"city":$amsterdam},""" +
            """{"id":2,"city":{"id":8,"name":"Utrecht","country":{"id":1,"name":"NL"}}},""" +
            """{"id":3,"city":$amsterdam}]"""
        val result = json.decodeFromString(owners, text)
        result[0].city shouldBeSameInstanceAs result[2].city
        result[0].city shouldNotBeSameInstanceAs result[1].city
        result[0].city.country shouldBeSameInstanceAs result[1].city.country
        result[2].city shouldBe City(7, "Amsterdam", Country(1, "NL"))
        json.encodeToString(owners, result) shouldBe text
    }

    @Test
    fun `many rows of few records hold one instance of each`() {
        val written = (1..10_000).map { Owner(it, City(it % 40, "City ${it % 40}", Country(it % 40 % 3, "Country ${it % 40 % 3}"))) }
        val text = json.encodeToString(owners, written)
        val result = json.decodeFromString(owners, text)
        result shouldBe written
        val cities = IdentityHashMap<City, Unit>().apply { result.forEach { put(it.city, Unit) } }
        val countries = IdentityHashMap<Country, Unit>().apply { result.forEach { put(it.city.country, Unit) } }
        cities.keys shouldHaveSize 40
        countries.keys shouldHaveSize 3
        json.encodeToString(owners, result) shouldBe text
    }

    @Test
    fun `records with the same key and other content stay two`() {
        val text = """[{"id":1,"city":{"id":7,"name":"Amsterdam","country":null}},""" +
            """{"id":2,"city":{"id":7,"name":"Mokum","country":null}}]"""
        val result = json.decodeFromString(owners, text)
        result[0].city.name shouldBe "Amsterdam"
        result[1].city.name shouldBe "Mokum"
    }

    @Test
    fun `a record that holds an unloaded ref is not the one that holds its loaded form`() {
        val text = """[{"id":1,"city":$amsterdam,"born":7},{"id":1,"city":$amsterdam,"born":{"@entity":$amsterdam}}]"""
        val result = json.decodeFromString(owners, text)
        result[0] shouldBe result[1]
        result[0].born!!.isLoaded shouldBe false
        result[1].born!!.isLoaded shouldBe true
    }

    @Test
    fun `the record of a loaded ref is the instance a field holds directly`() {
        val text = """[{"id":1,"city":$amsterdam,"born":{"@entity":$amsterdam}},{"id":2,"city":$amsterdam,"born":7}]"""
        val result = json.decodeFromString(owners, text)
        result[0].born!!.getOrNull() shouldBeSameInstanceAs result[0].city
        result[1].city shouldBeSameInstanceAs result[0].city
        json.encodeToString(owners, result) shouldBe text
    }

    @Test
    fun `a sealed entity, a nullable field and the elements of a list are shared`() {
        val text = """[{"id":1,"city":$amsterdam,"pet":{"type":"cat","id":3,"name":"Tom"},"visited":[$amsterdam,$amsterdam]},""" +
            """{"id":2,"city":$amsterdam,"pet":{"type":"cat","id":3,"name":"Tom"}},{"id":3,"city":$amsterdam,"pet":null}]"""
        val result = json.decodeFromString(owners, text)
        result[0].pet shouldBe Cat(3, "Tom")
        result[0].pet shouldBeSameInstanceAs result[1].pet
        result[2].pet shouldBe null
        result[0].visited[0] shouldBeSameInstanceAs result[0].city
        result[0].visited[1] shouldBeSameInstanceAs result[0].city
    }

    @Test
    fun `a field that is not contextual holds a record of its own`() {
        val text = """[{"id":1,"city":$amsterdam},{"id":2,"city":$amsterdam}]"""
        val plain = json.decodeFromString(ListSerializer(Plain.serializer()), text)
        plain[0].city shouldNotBeSameInstanceAs plain[1].city
        plain[0].city shouldBe plain[1].city
    }

    @Test
    fun `a Json without the Storm module reads and writes a contextual entity field`() {
        val text = """[{"id":1,"city":$amsterdam,"pet":{"type":"cat","id":3,"name":"Tom"}}]"""
        val result = Json.decodeFromString(owners, text)
        result[0].city shouldBe City(7, "Amsterdam", Country(1, "NL"))
        Json.encodeToString(owners, result) shouldBe text
        json.encodeToString(owners, result) shouldBe text
    }

    @Test
    fun `a type with type arguments keeps its own serializer`() {
        val pages = Page.serializer(City.serializer())
        val result = json.decodeFromString(pages, """{"id":1,"content":[$amsterdam]}""")
        result.content[0].name shouldBe "Amsterdam"
    }

    @Test
    fun `equal records of two reads are one instance`() {
        val text = """[{"id":1,"city":$amsterdam}]"""
        val first = json.decodeFromString(owners, text)
        val second = json.decodeFromString(owners, text)
        second[0].city shouldBeSameInstanceAs first[0].city
        second[0].city.country shouldBeSameInstanceAs first[0].city.country
    }

    @Test
    fun `records read with a ref factory are an instance of their own, and shared within one column value`() {
        val attached = Json {
            serializersModule = stormSerializersModule(
                { factory },
                listOf(Country::class.java, City::class.java, Animal::class.java, Owner::class.java),
            )
        }
        val text = """[{"id":1,"city":$amsterdam,"born":{"@entity":$amsterdam}},{"id":2,"city":$amsterdam,"born":7}]"""
        val result = attached.decodeFromString(owners, text)
        result[0].city shouldNotBeSameInstanceAs result[1].city
        result[0].born!!.getOrNull() shouldNotBeSameInstanceAs result[0].city
        result[0].city shouldBe result[1].city
        val column = sharingInstances { attached.decodeFromString(owners, text) }
        column[0].city shouldBeSameInstanceAs column[1].city
        column[0].born!!.getOrNull() shouldBeSameInstanceAs column[0].city
        column[0].city shouldNotBeSameInstanceAs result[0].city
    }

    @Test
    fun `a module made for a pool of size zero reads its own records, and shares within one column value`() {
        val unpooled = withInstancePoolSize(0) {
            Json {
                serializersModule = stormSerializersModule(
                    null,
                    listOf(Country::class.java, City::class.java, Animal::class.java, Owner::class.java),
                )
            }
        }
        val text = """[{"id":1,"city":$amsterdam,"born":{"@entity":$amsterdam}},{"id":2,"city":$amsterdam,"born":7}]"""
        val result = unpooled.decodeFromString(owners, text)
        result[0].city shouldNotBeSameInstanceAs result[1].city
        result[0].city.country shouldNotBeSameInstanceAs result[1].city.country
        result[0].born!!.getOrNull() shouldNotBeSameInstanceAs result[0].city
        result[0].city shouldBe result[1].city
        unpooled.encodeToString(owners, result) shouldBe text
        val column = sharingInstances { unpooled.decodeFromString(owners, text) }
        column[0].city shouldBeSameInstanceAs column[1].city
        column[0].born!!.getOrNull() shouldBeSameInstanceAs column[0].city
    }

    @OptIn(ExperimentalSerializationApi::class)
    private fun countries(ids: Iterable<Int>) = json.decodeFromString(
        ListSerializer(ContextualSerializer(Country::class)),
        ids.joinToString(",", "[", "]") { """{"id":$it,"name":"Country $it"}""" },
    )

    @Test
    fun `a type whose records do not repeat is read directly for a while, and then shared again`() {
        countries(1..Sampling.EARLY)
        // The pause has begun: equal records are read as they come.
        val paused = countries(List(Sampling.PAUSE) { 0 })
        paused[0] shouldNotBeSameInstanceAs paused[1]
        paused[0] shouldBe paused[1]
        val resumed = countries(List(4) { 0 })
        resumed[1] shouldBeSameInstanceAs resumed[0]
    }

    @Test
    fun `a type that shares fewer than one in ten of its records is paused as well`() {
        // One repeat early keeps the type past the first check; the window as a whole shares too little.
        countries(listOf(1, 1) + (2 until Sampling.WINDOW))
        val paused = countries(listOf(1, 1))
        paused[0] shouldNotBeSameInstanceAs paused[1]
    }

    @Test
    fun `a type that keeps repeating keeps being shared`() {
        val result = countries(List(3 * Sampling.WINDOW) { it % 5 })
        result[3 * Sampling.WINDOW - 1] shouldBeSameInstanceAs result[3 * Sampling.WINDOW - 6]
        result[3 * Sampling.WINDOW - 1] shouldBeSameInstanceAs result[(3 * Sampling.WINDOW - 1) % 5]
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Test
    fun `records whose JSON shares a group stay shared, and the one that joined first makes room`() {
        InstancePool.release()
        fun city(name: String) = """{"id":7,"name":"$name","country":null}"""

        fun group(name: String) = InstancePool.group(
            InstancePool.sourceHash(City::class.java, InstancePool.sourceText(Json.parseToJsonElement(city(name)))!!),
            InstancePool.SOURCE_SLOTS,
        )

        fun cities(vararg names: String) = json.decodeFromString(owners, names.joinToString(",", "[", "]") { """{"id":1,"city":${city(it)}}""" }).map { it.city }
        val names = listOf("City") + generateSequence(0) { it + 1 }.map { "City $it" }.filter { group(it) == group("City") }.take(InstancePool.GROUP)
        val first = cities(names[0], names[1], names[2], names[3])
        val second = cities(names[0], names[1], names[2], names[3])
        second.indices.forEach { second[it] shouldBeSameInstanceAs first[it] }
        cities(names[4])
        cities(names[3])[0] shouldBeSameInstanceAs first[3]
        val again = cities(names[0])[0]
        again shouldNotBeSameInstanceAs first[0]
        again shouldBe first[0]
    }

    @Test
    fun `a record with JSON over the limit is read as its own instance`() {
        val name = "x".repeat(InstancePool.MAX_SOURCE_LENGTH)
        val result = json.decodeFromString(
            ListSerializer(ContextualSerializer(Country::class)),
            """[{"id":1,"name":"$name"},{"id":1,"name":"$name"}]""",
        )
        result[0] shouldNotBeSameInstanceAs result[1]
        result[0] shouldBe Country(1, name)
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Test
    fun `the module takes the entity types from the type index`(@TempDir directory: Path) {
        val index = directory.resolve("META-INF/storm/st.orm.Data.idx")
        Files.createDirectories(index.parent)
        Files.writeString(index, listOf(Country::class.java, City::class.java, Owner::class.java, Page::class.java, Unserializable::class.java).joinToString("\n") { it.name })
        val thread = Thread.currentThread()
        val outer = thread.contextClassLoader
        val indexed = try {
            thread.contextClassLoader = URLClassLoader(arrayOf(directory.toUri().toURL()), outer)
            Json { serializersModule = StormSerializersModule() }
        } finally {
            thread.contextClassLoader = outer
        }
        val text = """[{"id":1,"city":$amsterdam},{"id":2,"city":$amsterdam}]"""
        val result = indexed.decodeFromString(owners, text)
        result[0].city shouldBeSameInstanceAs result[1].city
        result[0].city.country shouldBeSameInstanceAs result[1].city.country
        indexed.encodeToString(owners, result) shouldBe text
        indexed.serializersModule.getContextual(Unserializable::class) shouldBe null
        indexed.serializersModule.getContextual(Page::class) shouldBe null
        indexed.serializersModule.getContextual(Country::class)!!.descriptor shouldBe Country.serializer().descriptor
        // Without an index the same field is read with the serializer of its type.
        val unindexed = Json { serializersModule = StormSerializersModule() }.decodeFromString(owners, text)
        unindexed[0].city shouldNotBeSameInstanceAs unindexed[1].city
    }

    data class Street(
        @PK val id: Int = 0,
        @st.orm.Json val owners: List<Owner>,
    ) : Entity<Int>

    /** Applications can share one Storm, as in a server or with a development tool that reloads classes. */
    @Test
    fun `every application reads a json component with its own entity types`(@TempDir with: Path, @TempDir without: Path) {
        val index = with.resolve("META-INF/storm/st.orm.Data.idx")
        Files.createDirectories(index.parent)
        Files.writeString(index, listOf(Country::class.java, City::class.java, Owner::class.java).joinToString("\n") { it.name })
        for ((application, shared) in listOf(without to false, with to true, without to false)) {
            val (first, second) = readOwners(application)
            first shouldBe second.copy(id = first.id)
            (first.city === second.city) shouldBe shared
        }
    }

    /** Reads two owners of one city as an application with the given resources does. */
    private fun readOwners(resources: Path): List<Owner> {
        val thread = Thread.currentThread()
        val outer = thread.contextClassLoader
        return try {
            thread.contextClassLoader = object : URLClassLoader(arrayOf(resources.toUri().toURL()), outer) {
                override fun getResources(name: String): Enumeration<URL> = findResources(name)
            }
            val field = Providers.getORMReflection().getRecordType(Street::class.java).fields().first { it.name() == "owners" }
            val converter = JsonORMConverterProviderImpl().getConverter(field).orElseThrow()
            @Suppress("UNCHECKED_CAST")
            converter.fromDatabase(arrayOf("""[{"id":1,"city":$amsterdam},{"id":2,"city":$amsterdam}]"""), factory) as List<Owner>
        } finally {
            thread.contextClassLoader = outer
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Test
    fun `another format reads a contextual record with its own serializer`() {
        val decoder = object : AbstractDecoder() {
            private val values = listOf(1, "NL").iterator()
            private var index = 0
            override val serializersModule: SerializersModule = json.serializersModule

            override fun decodeElementIndex(descriptor: SerialDescriptor): Int = if (index < descriptor.elementsCount) index++ else CompositeDecoder.DECODE_DONE

            override fun decodeValue(): Any = values.next()
        }
        decoder.decodeSerializableValue(ContextualSerializer(Country::class)) shouldBe Country(1, "NL")
    }
}
