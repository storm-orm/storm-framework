package st.orm.serialization

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.kotest.matchers.types.shouldNotBeSameInstanceAs
import kotlinx.serialization.Contextual
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import st.orm.Entity
import st.orm.PK
import st.orm.Ref
import java.util.IdentityHashMap

/**
 * The records of the values read inside [sharingInstances]: an entity held directly by a `@Contextual` field is
 * shared by the JSON it is read from, with the record of a loaded ref too, and is read and written as before
 * everywhere else.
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

    private val json = Json {
        serializersModule = stormSerializersModule(
            null,
            listOf(Country::class.java, City::class.java, Animal::class.java, Owner::class.java, Page::class.java),
        )
    }

    private val owners = ListSerializer(Owner.serializer())

    private val amsterdam = """{"id":7,"name":"Amsterdam","country":{"id":1,"name":"NL"}}"""

    @Test
    fun `equal records of one read are one instance at every level`() {
        val text = """[{"id":1,"city":$amsterdam},""" +
            """{"id":2,"city":{"id":8,"name":"Utrecht","country":{"id":1,"name":"NL"}}},""" +
            """{"id":3,"city":$amsterdam}]"""
        val result = json.decodeFromString(owners.sharingInstances(), text)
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
        val result = json.decodeFromString(owners.sharingInstances(), text)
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
        val result = json.decodeFromString(owners.sharingInstances(), text)
        result[0].city.name shouldBe "Amsterdam"
        result[1].city.name shouldBe "Mokum"
    }

    @Test
    fun `a record that holds an unloaded ref is not the one that holds its loaded form`() {
        val text = """[{"id":1,"city":$amsterdam,"born":7},{"id":1,"city":$amsterdam,"born":{"@entity":$amsterdam}}]"""
        val result = json.decodeFromString(owners.sharingInstances(), text)
        result[0] shouldBe result[1]
        result[0].born!!.isLoaded shouldBe false
        result[1].born!!.isLoaded shouldBe true
    }

    @Test
    fun `the record of a loaded ref is the instance a field holds directly`() {
        val text = """[{"id":1,"city":$amsterdam,"born":{"@entity":$amsterdam}},{"id":2,"city":$amsterdam,"born":7}]"""
        val result = json.decodeFromString(owners.sharingInstances(), text)
        result[0].born!!.getOrNull() shouldBeSameInstanceAs result[0].city
        result[1].city shouldBeSameInstanceAs result[0].city
        json.encodeToString(owners, result) shouldBe text
    }

    @Test
    fun `a sealed entity, a nullable field and the elements of a list are shared`() {
        val text = """[{"id":1,"city":$amsterdam,"pet":{"type":"cat","id":3,"name":"Tom"},"visited":[$amsterdam,$amsterdam]},""" +
            """{"id":2,"city":$amsterdam,"pet":{"type":"cat","id":3,"name":"Tom"}},{"id":3,"city":$amsterdam,"pet":null}]"""
        val result = json.decodeFromString(owners.sharingInstances(), text)
        result[0].pet shouldBe Cat(3, "Tom")
        result[0].pet shouldBeSameInstanceAs result[1].pet
        result[2].pet shouldBe null
        result[0].visited[0] shouldBeSameInstanceAs result[0].city
        result[0].visited[1] shouldBeSameInstanceAs result[0].city
    }

    @Test
    fun `a read outside sharingInstances, and a field that is not contextual, read as before`() {
        val text = """[{"id":1,"city":$amsterdam},{"id":2,"city":$amsterdam}]"""
        val unscoped = json.decodeFromString(owners, text)
        unscoped[0].city shouldNotBeSameInstanceAs unscoped[1].city
        unscoped[0].city shouldBe unscoped[1].city
        val plain = json.decodeFromString(ListSerializer(Plain.serializer()).sharingInstances(), text)
        plain[0].city shouldNotBeSameInstanceAs plain[1].city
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
        val result = json.decodeFromString(pages.sharingInstances(), """{"id":1,"content":[$amsterdam]}""")
        result.content[0].name shouldBe "Amsterdam"
    }

    @Test
    fun `two reads share no records`() {
        val text = """[{"id":1,"city":$amsterdam}]"""
        val first = json.decodeFromString(owners.sharingInstances(), text)
        val second = json.decodeFromString(owners.sharingInstances(), text)
        first[0].city shouldNotBeSameInstanceAs second[0].city
    }
}
