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

import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.SourceFile
import com.tschuchort.compiletesting.kspSourcesDir
import com.tschuchort.compiletesting.symbolProcessorProviders
import com.tschuchort.compiletesting.useKsp2
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.io.OutputStream

/**
 * Verifies that the processor reports no error for a projection the runtime reads. The processor sees less than the
 * runtime does, such as a converter of a module that is not on its class path, so what it cannot be sure of it leaves to
 * the validation at run time.
 */
@OptIn(ExperimentalCompilerApi::class)
class ProjectionSourcesTest {

    private fun compile(vararg sourceFiles: SourceFile, processed: Boolean = true, library: File? = null): KotlinCompilation {
        val (compilation, messages) = messages(*sourceFiles, processed = processed, library = library)
        assertFalse(Regex("""^e: .*""", RegexOption.MULTILINE).containsMatchIn(messages), messages)
        return compilation
    }

    private fun messages(vararg sourceFiles: SourceFile, processed: Boolean = true, library: File? = null): Pair<KotlinCompilation, String> {
        val compilation = KotlinCompilation().apply {
            sources = sourceFiles.toList()
            if (processed) {
                useKsp2()
                symbolProcessorProviders = mutableListOf(MetamodelProcessorProvider())
            }
            inheritClassPath = true
            classpaths = listOfNotNull(library)
            verbose = false
            messageOutputStream = OutputStream.nullOutputStream()
        }
        return compilation to compilation.compile().messages
    }

    private val kotlinEntities = SourceFile.kotlin(
        "Entities.kt",
        """
        package clinic

        import st.orm.*

        data class Address(val street: String, val city: String)
        data class Owner(@PK val id: Int, @DbColumn("full_name") val name: String, val address: Address) : Entity<Int>
        data class PetType(@PK val id: Int, val name: String) : Entity<Int>
        data class Pet(
            @PK val id: Int, val name: String, @FK val type: Ref<PetType>, @FK val owner: Owner?, @Json val tags: List<String>,
        ) : Entity<Int>
        """.trimIndent(),
    )

    private val javaEntities = arrayOf(
        SourceFile.java("Address.java", "package clinic; public record Address(String street, String city) {}"),
        SourceFile.java(
            "Owner.java",
            """
            package clinic;
            import st.orm.*;
            public record Owner(@PK Integer id, @DbColumn("full_name") String name, Address address) implements Entity<Integer> {}
            """.trimIndent(),
        ),
        SourceFile.java(
            "PetType.java",
            """
            package clinic;
            import st.orm.*;
            public record PetType(@PK Integer id, String name) implements Entity<Integer> {}
            """.trimIndent(),
        ),
        SourceFile.java(
            "Pet.java",
            """
            package clinic;
            import st.orm.*;
            public record Pet(@PK Integer id, String name, @FK Ref<PetType> type, @FK Owner owner,
                              @Json java.util.List<String> tags) implements Entity<Integer> {}
            """.trimIndent(),
        ),
    )

    private val projections = SourceFile.kotlin(
        "Projections.kt",
        """
        package views

        import clinic.*
        import st.orm.*

        @ProjectionOf(Pet::class)
        data class PetView(@PK val id: Int, val name: String, @FK val type: Ref<PetType>, val tags: List<String>) : Projection<Int>
        @ProjectionOf(Owner::class)
        data class OwnerView(@PK val id: Int, val name: String, val address: Address, val pets: List<PetView>) : Projection<Int>
        """.trimIndent(),
    )

    @Test
    fun `Kotlin entities of the same module`() {
        compile(kotlinEntities, projections)
    }

    @Test
    fun `Kotlin entities of another module`() {
        compile(projections, library = compile(kotlinEntities, processed = false).classesDir)
    }

    @Test
    fun `Java entities of the same module`() {
        compile(*javaEntities, projections)
    }

    @Test
    fun `Java entities of another module`() {
        compile(projections, library = compile(*javaEntities, processed = false).classesDir)
    }

    @Test
    fun `a Java record as part of a Kotlin entity`() {
        compile(
            kotlinEntities,
            SourceFile.java("Origin.java", "package clinic; import st.orm.*; public record Origin(@FK Ref<Owner> breeder) {}"),
            SourceFile.kotlin(
                "Puppies.kt",
                """
                package clinic

                import st.orm.*

                data class Puppy(@PK val id: Int, val name: String, val origin: Origin) : Entity<Int>
                @ProjectionOf(Puppy::class) data class PuppyView(@PK val id: Int, val name: String) : Projection<Int>
                @ProjectionOf(Owner::class) data class BreederView(@PK val id: Int, val puppies: List<PuppyView>) : Projection<Int>
                """.trimIndent(),
            ),
        )
    }

    /** KSP does not show the annotations of a Java record, so the validation at startup checks a path through one. */
    @Test
    fun `a path through a Java record`() {
        compile(
            kotlinEntities,
            SourceFile.java("Origin.java", "package clinic; import st.orm.*; public record Origin(String country, @FK Ref<Owner> breeder) {}"),
            SourceFile.kotlin(
                "Puppies.kt",
                """
                package clinic

                import st.orm.*

                data class Puppy(@PK val id: Int, val name: String, val origin: Origin) : Entity<Int>
                @ProjectionOf(Puppy::class)
                data class PuppyView(@PK val id: Int, @Projected("origin.country") val country: String) : Projection<Int>
                @ProjectionOf(Owner::class)
                data class BreederView(@PK val id: Int, @Projected("origin.breeder") val puppies: List<PuppyView>) : Projection<Int>
                """.trimIndent(),
            ),
        )
    }

    @Test
    fun `a source that is a table or a query without an entity`() {
        compile(
            kotlinEntities,
            SourceFile.kotlin(
                "Rows.kt",
                """
                package clinic

                import st.orm.*

                @DbTable("pet") data class PetRow(@PK val id: Int, val name: String, @FK val owner: Ref<Owner>) : Data
                @ProjectionQuery("SELECT id, name, owner_id FROM pet")
                data class PetQuery(@PK val id: Int, val name: String, @FK val owner: Ref<Owner>) : Projection<Int>
                data class Reading(val temperature: Double, val humidity: Int) : Data
                @ProjectionOf(PetRow::class) data class RowName(val name: String) : Data
                @ProjectionOf(PetQuery::class) data class QueryName(val name: String) : Data
                @ProjectionOf(Reading::class) data class Temperature(val temperature: Double) : Data
                @ProjectionOf(Owner::class) data class OwnerView(@PK val id: Int, val rows: List<RowName>, val queried: List<QueryName>) : Data
                """.trimIndent(),
            ),
        )
    }

    @Test
    fun `type aliases`() {
        compile(
            SourceFile.kotlin(
                "Aliases.kt",
                """
                package clinic

                import st.orm.*

                typealias OwnerId = Int
                typealias Street = Address
                typealias Key = PK
                typealias Pets = List<PetView>
                typealias OwnerProjection = Projection<Int>
                data class Address(val street: String)
                data class Owner(@PK val id: Int, val address: Address) : Entity<Int>
                data class Pet(@PK val id: Int, val name: String, @FK val owner: Ref<Owner>) : Entity<Int>
                @ProjectionOf(Pet::class) data class PetView(@PK val id: Int, val name: String, @FK val owner: Ref<Owner>) : Projection<Int>
                @ProjectionOf(Owner::class) data class OwnerView(@PK val id: OwnerId, val address: Street, val pets: List<PetView>) : Projection<OwnerId>
                @ProjectionOf(Owner::class) data class OwnerData(@Key val id: Int, val pets: List<PetView>) : Data
                @ProjectionOf(Owner::class) data class OwnerName(@PK val id: Int, val pets: Pets) : OwnerProjection
                """.trimIndent(),
            ),
        )
    }

    @Test
    fun `converters the compiler does not see`() {
        val library = compile(
            SourceFile.kotlin(
                "Library.kt",
                """
                package shared

                import st.orm.*

                interface Coded
                data class Owner(@PK val id: Int, val name: String) : Entity<Int>
                data class Pet(@PK val id: Int, @FK val owner: Ref<Owner>) : Entity<Int>
                data class Litter(val pets: List<Pet>)
                data class Origin(@FK val breeder: Ref<Owner>)
                data class Email(val value: String)

                @DefaultConverter class LitterConverter : Converter<String, Litter> {
                    override fun toDatabase(value: Litter?): String? = null
                    override fun fromDatabase(dbValue: String?): Litter? = null
                }
                @DefaultConverter class OriginConverter : Converter<String, Origin> {
                    override fun toDatabase(value: Origin?): String? = null
                    override fun fromDatabase(dbValue: String?): Origin? = null
                }
                @DefaultConverter class EmailConverter : Converter<String, Email> {
                    override fun toDatabase(value: Email?): String? = null
                    override fun fromDatabase(dbValue: String?): Email? = null
                }
                """.trimIndent(),
            ),
            processed = false,
        ).classesDir
        compile(
            SourceFile.kotlin(
                "Application.kt",
                """
                package application

                import shared.*
                import st.orm.*

                data class Kennel(@PK val id: Int, val litter: Litter) : Entity<Int>
                data class Puppy(@PK val id: Int, val name: String, val mail: String, @FK val owner: Ref<Owner>, val origin: Origin) : Entity<Int>
                @ProjectionOf(Puppy::class) data class PuppyView(val name: String, val mail: Email) : Data
                @ProjectionOf(Owner::class) data class OwnerView(@PK val id: Int, val puppies: List<PuppyView>) : Data
                """.trimIndent(),
            ),
            library = library,
        )
    }

    @Test
    fun `foreign keys that are as nullable as on the entity or more`() {
        val views = SourceFile.kotlin(
            "Views.kt",
            """
            package views

            import clinic.*
            import st.orm.*

            @ProjectionOf(Pet::class) data class Same(@PK val id: Int, @FK val type: Ref<PetType>, @FK val owner: Owner?) : Projection<Int>
            @ProjectionOf(Pet::class) data class More(@PK val id: Int, @FK val type: Ref<PetType>?, @FK val owner: Ref<Owner>?) : Projection<Int>
            """.trimIndent(),
        )
        compile(kotlinEntities, views)
        compile(views, library = compile(kotlinEntities, processed = false).classesDir)
    }

    @Test
    fun `components that fit their entity`() {
        val entities = SourceFile.kotlin(
            "Named.kt",
            """
            package clinic

            import st.orm.*

            enum class Size { SMALL, LARGE }
            data class CatId(val number: Int, val breed: String)
            data class Address(val street: String, val city: String)
            data class Summary(val street: String)
            data class City(@PK val id: Int, val name: String) : Entity<Int>
            data class Named(
                @PK("named_id") val id: Int, @DbColumn("full_name") val name: String, @FK("home") val city: Ref<City>,
                @DbColumns(DbColumn("a"), DbColumn("b")) val pair: CatId, @DbEnum(EnumType.ORDINAL) val size: Size,
                @Json val address: Address, @Convert(disableConversion = true) val other: Address,
                @Json val tags: List<String>, val since: java.time.LocalDate,
            ) : Entity<Int>
            data class Passport(@PK(generation = GenerationStrategy.NONE) @FK val owner: Ref<Named>) : Entity<Int>
            """.trimIndent(),
        )
        val projections = SourceFile.kotlin(
            "Views.kt",
            """
            package views

            import clinic.*
            import st.orm.*

            @ProjectionOf(Named::class) data class Same(
                @PK(name = "named_id") val id: Int, @DbColumn(name = "full_name") val name: String, @FK("home") val city: City,
                @DbColumns(DbColumn("a"), DbColumn("b")) val pair: CatId, val size: Size, @Json val address: Summary,
                val other: Address, val tags: List<String>, val since: java.time.LocalDate?,
            ) : Projection<Int>
            @ProjectionOf(Named::class) data class WithoutId(val name: String) : Projection<Void>
            @ProjectionOf(Passport::class) data class PassportView(
                @PK(generation = GenerationStrategy.NONE) @FK val owner: Ref<Named>,
            ) : Projection<Int>
            """.trimIndent(),
        )
        compile(entities, projections)
        compile(projections, library = compile(entities, processed = false).classesDir)
    }

    @Test
    fun `a component is typed by the value mapping of the entity`() {
        val compilation = compile(
            SourceFile.kotlin(
                "Invoice.kt",
                """
                package clinic

                import st.orm.*

                data class Money(val cents: Int)
                class MoneyConverter : Converter<Int, Money> {
                    override fun toDatabase(value: Money?): Int? = null
                    override fun fromDatabase(dbValue: Int?): Money? = null
                }
                data class Invoice(
                    @PK val id: Int, @Json val lines: List<String>, @Convert(converter = MoneyConverter::class) val total: Money,
                ) : Entity<Int>
                @ProjectionOf(Invoice::class) data class InvoiceView(@PK val id: Int, val lines: List<String>, val total: Money) : Projection<Int>
                """.trimIndent(),
            ),
        )
        val metamodels = listOf("Invoice\$Metamodel.kt", "InvoiceView\$Metamodel.kt")
            .map { name -> compilation.kspSourcesDir.walkTopDown().first { it.name == name }.readLines() }
        val (entity, projection) = metamodels.map { lines -> lines.filter { "val lines: " in it || "val total: " in it } }
        assertEquals(2, entity.size, entity.toString())
        assertEquals(entity, projection)
    }

    @Test
    fun `an entity that does not exist is reported by the compiler`() {
        val (_, messages) = messages(
            kotlinEntities,
            SourceFile.kotlin(
                "Missing.kt",
                """
                package views

                import clinic.*
                import st.orm.*

                @ProjectionOf(Pet::class) data class PetName(@PK val id: Int, val name: String) : Projection<Int>
                @ProjectionOf(Missing::class) data class MissingView(@PK val id: Int, val pets: List<PetName>) : Projection<Int>
                @ProjectionOf(Owner::class) data class OwnerView(@PK val id: Int, val all: List<MissingView>) : Projection<Int>
                data class Lost(@PK val id: Int, @FK val missing: Missing) : Entity<Int>
                @ProjectionOf(Lost::class) data class LostView(@PK val id: Int) : Projection<Int>
                @ProjectionOf(Owner::class) data class Losing(@PK val id: Int, val pets: List<LostView>) : Projection<Int>
                """.trimIndent(),
            ),
        )
        assertTrue("Missing" in messages, messages)
        listOf("holds rows of", "is a list of", "cannot be read").forEach { assertFalse(it in messages, messages) }
    }

    @Test
    fun `collections that are read-only, or that are not a component of an entity, a projection or an inline record`() {
        val entities = SourceFile.kotlin(
            "Accounts.kt",
            """
            package accounts

            import st.orm.*

            typealias Items<T> = List<T>
            data class Preferences(@Json val labels: Set<String>, @Json val settings: Map<String, String?>)
            data class Profile(val nicknames: MutableList<String>)
            data class History(val entries: MutableList<String>)
            class HistoryConverter : Converter<String, History> {
                override fun toDatabase(value: History?): String? = null
                override fun fromDatabase(dbValue: String?): History? = null
            }
            data class Audit(val entries: MutableList<String>)
            @DefaultConverter class AuditConverter : Converter<String, Audit> {
                override fun toDatabase(value: Audit?): String? = null
                override fun fromDatabase(dbValue: String?): Audit? = null
            }
            data class Account(
                @PK val id: Int,
                @Json val tags: List<String>,
                @Json val labels: Set<String>?,
                @Json val settings: Map<String, String?>,
                @Json val aliases: Collection<String>,
                @Json val names: Items<String>,
                @Json val matrix: List<MutableList<String>>,
                @Json val index: Map<String, MutableSet<String>>,
                @Json val arrayList: ArrayList<String>,
                @Json val hashMap: HashMap<String, String>,
                @Json val linkedHashMap: LinkedHashMap<String, String>,
                @Json val profile: Profile,
                @Convert(converter = HistoryConverter::class) val history: History,
                @Inline val preferences: Preferences,
                @Inline val limits: Limits,
            ) : Entity<Int> {
                val changes: MutableList<String> = mutableListOf()
            }
            data class AccountSummary(@PK val id: Int, @Json val tags: List<String>, @Json val names: Items<String>) : Projection<Int>
            """.trimIndent(),
        )
        val others = SourceFile.kotlin(
            "Others.kt",
            """
            package others

            import accounts.*
            import st.orm.*

            typealias Changes = MutableList<String>
            @ProjectionOf(Account::class)
            data class AccountView(
                @PK val id: Int, val tags: List<String>, val settings: Map<String, String?>, val names: Items<String>,
                val preferences: Preferences,
            ) : Projection<Int>
            data class Archive(@PK val id: Int, val audit: Audit) : Entity<Int>
            data class Draft(val tags: MutableList<String>, val index: MutableMap<String, MutableSet<String>>, val changes: Changes)
            data class Batch(val accounts: MutableCollection<Account>)
            data class Row(@Json val tags: MutableList<String>) : Data
            @GenerateMetamodel data class Report(@Json val tags: MutableList<String>, val accounts: MutableList<Account>)
            class Registry { val accounts: MutableList<Account> = mutableListOf() }
            """.trimIndent(),
        )
        val limits = SourceFile.java("Limits.java", "package accounts; public record Limits(int daily, int monthly) {}")
        compile(entities, limits, others)
        compile(others, library = compile(entities, limits, processed = false).classesDir)
    }

    @Test
    fun `a class the caller fills`() {
        compile(
            kotlinEntities,
            projections,
            SourceFile.kotlin(
                "Filled.kt",
                """
                package filled

                import st.orm.*
                import views.*

                @GenerateMetamodel data class OwnerWithScore(@FK val owner: OwnerView, @Projected(through = OwnerView::class, joined = true) val score: Int)
                """.trimIndent(),
            ),
        )
    }
}
