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

import kotlinx.serialization.Serializable
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import st.orm.DbTable
import st.orm.Entity
import st.orm.Inline
import st.orm.Json
import st.orm.PK
import st.orm.Projection
import st.orm.ProjectionOf
import st.orm.core.spi.Providers
import st.orm.serialization.spi.JsonORMConverterImpl
import st.orm.template.ORMTemplate
import st.orm.template.transactionBlocking
import st.orm.test.StormTest
import javax.sql.DataSource
import kotlin.reflect.KClass

/**
 * A collection in a record is a value: a `@Json` component declared as `List`, `Set`, `Map` or `Collection` is read as
 * an unmodifiable collection, and is changed by replacing it. The same tests run against each JSON module.
 */
@StormTest(scripts = ["/data.sql", "/json-collections.sql"])
internal open class JsonCollectionsTest {

    private lateinit var dataSource: DataSource

    @BeforeEach
    fun bindDataSource(dataSource: DataSource) {
        this.dataSource = dataSource
    }

    @DbTable("account")
    data class Account(
        @PK val id: Int = 0,
        val name: String,
        @Json val tags: List<String?>,
        @Json val labels: Set<String>,
        @Json val settings: Map<String, String?>,
        @Json val aliases: Collection<String>,
        @Json val notes: List<String>?,
    ) : Entity<Int>

    @DbTable("account")
    data class AccountTags(@PK val id: Int, @Json val tags: List<String?>) : Projection<Int>

    @ProjectionOf(Account::class)
    data class AccountView(@PK val id: Int, val tags: List<String?>, val settings: Map<String, String?>) : Projection<Int>

    data class Preferences(@Json val labels: Set<String>, @Json val settings: Map<String, String?>)

    @DbTable("account")
    data class AccountWithPreferences(@PK val id: Int = 0, val name: String, @Inline val preferences: Preferences) : Entity<Int>

    data class Selected(@Json val tags: List<String>, @Json val settings: Map<String, Int>)

    data class Classes(
        @Json val list: ArrayList<String>,
        @Json val hashMap: HashMap<String, String>,
        @Json val linkedHashMap: LinkedHashMap<String, String>,
    )

    @Serializable
    data class Profile(val name: String, val nicknames: List<String>)

    data class Nested(
        @Json val matrix: List<List<String>>,
        @Json val index: Map<String, List<String>>,
        @Json val profile: Profile,
    )

    private val orm get() = ORMTemplate.of(dataSource)

    private fun storedTags(id: Int): String = orm.query("SELECT tags FROM account WHERE id = $id").getSingleResult(String::class)

    private fun assertUnmodifiable(collection: Collection<*>) {
        @Suppress("UNCHECKED_CAST")
        assertThrows<UnsupportedOperationException> { (collection as MutableCollection<Any?>).add("added") }
        assertThrows<UnsupportedOperationException> { (collection as MutableCollection<*>).clear() }
    }

    private fun assertUnmodifiable(map: Map<*, *>) {
        @Suppress("UNCHECKED_CAST")
        assertThrows<UnsupportedOperationException> { (map as MutableMap<Any?, Any?>)["added"] = "value" }
        assertThrows<UnsupportedOperationException> { (map as MutableMap<*, *>).clear() }
    }

    @Test
    fun `kotlinx serialization converts the collections of these tests`() {
        val types: List<KClass<*>> = listOf(Account::class, AccountTags::class, Preferences::class, Selected::class, Classes::class, Nested::class)
        types.flatMap { Providers.getORMReflection().getRecordType(it.java).fields() }
            .filter { it.getAnnotation(Json::class.java) != null }
            .forEach { assertInstanceOf(JsonORMConverterImpl::class.java, Providers.getORMConverter(it).orElseThrow(), "${it.declaringType().simpleName}.${it.name()}") }
    }

    @Test
    fun `a change in place of a collection that was read throws`() {
        val account = orm.entity(Account::class).getById(1)
        assertThrows<UnsupportedOperationException> { (account.tags as MutableList<String?>).add("vip") }
        assertUnmodifiable(account.tags)
        assertUnmodifiable(account.labels)
        assertUnmodifiable(account.settings)
        assertUnmodifiable(account.aliases)
    }

    @Test
    fun `a change in place of a collection that was read in a transaction throws where it is made`() {
        val accounts = orm.entity(Account::class)
        transactionBlocking {
            val account = accounts.getById(1)
            assertThrows<UnsupportedOperationException> { (account.tags as MutableList<String?>).add("vip") }
            accounts.update(account)
        }
        assertEquals("""["b",null,"a"]""", storedTags(1))
    }

    @Test
    fun `a collection that is replaced in a transaction is written`() {
        val accounts = orm.entity(Account::class)
        transactionBlocking {
            val account = accounts.getById(1)
            accounts.update(account.copy(tags = account.tags + "vip"))
        }
        assertEquals("""["b",null,"a","vip"]""", storedTags(1))
        assertEquals(listOf("b", null, "a", "vip"), accounts.getById(1).tags)
    }

    @Test
    fun `a collection keeps the order and the null elements of the JSON`() {
        val account = orm.entity(Account::class).getById(1)
        assertEquals(listOf("b", null, "a"), account.tags)
        assertEquals(listOf("y", "x"), account.labels.toList())
        assertEquals(listOf("theme" to "dark", "locale" to null), account.settings.toList())
        assertEquals(listOf("al", "ally"), account.aliases.toList())
    }

    @Test
    fun `a collection is equal to a collection with the same elements`() {
        val account = orm.entity(Account::class).getById(1)
        val copy = Account(
            id = 1,
            name = "Alice",
            tags = listOf("b", null, "a"),
            labels = setOf("x", "y"),
            settings = mapOf("locale" to null, "theme" to "dark"),
            aliases = listOf("al", "ally"),
            notes = null,
        )
        assertEquals(copy, account)
        assertEquals(account, copy)
        assertEquals(copy.hashCode(), account.hashCode())
    }

    @Test
    fun `an entity is written with the collections it was read with`() {
        val accounts = orm.entity(Account::class)
        val account = accounts.getById(1)
        accounts.update(account.copy(name = "Alicia"))
        assertEquals(account.copy(name = "Alicia"), accounts.getById(1))
        assertEquals("""["b",null,"a"]""", storedTags(1))
    }

    @Test
    fun `an empty collection is read unmodifiable`() {
        val account = orm.entity(Account::class).getById(2)
        assertEquals(emptyList<String?>(), account.tags)
        assertUnmodifiable(account.tags)
        assertUnmodifiable(account.labels)
        assertUnmodifiable(account.settings)
        assertUnmodifiable(account.aliases)
    }

    @Test
    fun `a nullable collection is null for a null column and unmodifiable otherwise`() {
        val accounts = orm.entity(Account::class)
        assertNull(accounts.getById(1).notes)
        val notes = accounts.getById(2).notes!!
        assertEquals(listOf("first"), notes)
        assertUnmodifiable(notes)
    }

    @Test
    fun `a collection of a projection is read unmodifiable`() {
        val tags = orm.projection(AccountTags::class).getById(1).tags
        assertEquals(listOf("b", null, "a"), tags)
        assertUnmodifiable(tags)
    }

    @Test
    fun `a collection that a projection takes from its entity is read unmodifiable`() {
        val view = orm.entity(Account::class).select(AccountView::class).where(1).singleResult
        assertEquals(listOf("b", null, "a"), view.tags)
        assertUnmodifiable(view.tags)
        assertUnmodifiable(view.settings)
    }

    @Test
    fun `a collection of an inline record is read unmodifiable`() {
        val preferences = orm.entity(AccountWithPreferences::class).getById(1).preferences
        assertEquals(setOf("x", "y"), preferences.labels)
        assertUnmodifiable(preferences.labels)
        assertUnmodifiable(preferences.settings)
    }

    @Test
    fun `a collection of a result type that a query selects is read unmodifiable`() {
        val selected = orm.query("""SELECT '["a","b"]', '{"a":1}'""").getSingleResult(Selected::class)
        assertEquals(Selected(listOf("a", "b"), mapOf("a" to 1)), selected)
        assertUnmodifiable(selected.tags)
        assertUnmodifiable(selected.settings)
    }

    @Test
    fun `a component declared as a class holds an instance of that class that can be changed`() {
        val classes = orm.query("""SELECT '["a"]', '{"a":"1"}', '{"b":"2"}'""").getSingleResult(Classes::class)
        assertEquals(ArrayList::class.java, classes.list.javaClass)
        assertEquals(HashMap::class.java, classes.hashMap.javaClass)
        assertEquals(LinkedHashMap::class.java, classes.linkedHashMap.javaClass)
        classes.list.add("b")
        classes.hashMap["c"] = "3"
        classes.linkedHashMap["c"] = "3"
        assertEquals(Classes(arrayListOf("a", "b"), hashMapOf("a" to "1", "c" to "3"), linkedMapOf("b" to "2", "c" to "3")), classes)
    }

    @Test
    fun `the collections inside the JSON are left as the library read them`() {
        val nested = orm.query("""SELECT '[["a"],["b"]]', '{"a":["b"]}', '{"name":"Alice","nicknames":["al"]}'""").getSingleResult(Nested::class)
        assertUnmodifiable(nested.matrix)
        assertUnmodifiable(nested.index)
        (nested.matrix[0] as MutableList<String>).add("c")
        (nested.index.getValue("a") as MutableList<String>).add("c")
        (nested.profile.nicknames as MutableList<String>).add("ally")
        assertEquals(Nested(listOf(listOf("a", "c"), listOf("b")), mapOf("a" to listOf("b", "c")), Profile("Alice", listOf("al", "ally"))), nested)
    }
}
