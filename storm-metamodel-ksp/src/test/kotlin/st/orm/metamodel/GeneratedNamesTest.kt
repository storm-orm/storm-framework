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

import com.tschuchort.compiletesting.JvmCompilationResult
import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.SourceFile
import com.tschuchort.compiletesting.kspSourcesDir
import com.tschuchort.compiletesting.symbolProcessorProviders
import com.tschuchort.compiletesting.useKsp2
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.io.OutputStream

/**
 * Data classes whose components or types are named like something in the generated code, and components of a generic, an
 * internal or a value class.
 */
@OptIn(ExperimentalCompilerApi::class)
class GeneratedNamesTest {

    @Test
    fun `component names`() = assertCompiles(
        listOf(
            "getter", "nullable", "INSTANCE", "\$name", "na\$me", "a\"b", "java", "kotlin", "st", "component", "Metamodel",
            "String", "Float", "Double", "List", "Unique", "Companion", "Pet", "Pet\$Metamodel", "Owner\$Metamodel", "NameType",
            "isNullable", "class name",
        ).associateWith { name ->
            """
            import st.orm.*
            data class Owner(@PK val id: Int = 0, val lastName: kotlin.String) : Entity<Int>
            data class Address(val street: kotlin.String, val NAME: kotlin.Float)
            @QueryColumn(field = "TEXT", type = Int::class)
            data class City(@PK val id: Int = 0, val size: kotlin.Float) : Entity<Int>
            data class Pet(
                @PK val id: Int = 0, val NAME: kotlin.String, val NAME_: kotlin.String, val weight: kotlin.Double, val size: kotlin.Float?,
                val photo: ByteArray, @Json val tags: kotlin.collections.List<kotlin.String>, val birthDate: java.time.LocalDate,
                val address: Address, @FK val owner: Ref<Owner>?, @FK val city: City?, @FK val sitter: Owner,
            ) : Entity<Int>
            data class Kennel(@PK val id: Int = 0, @FK val NAME: Owner) : Entity<Int>
            data class Stay(@PK val id: Int = 0, @FK val NAME: Ref<Owner>) : Entity<Int>
            data class Visit(@PK val id: Int = 0, @FK val pet: Pet, @FK @UK val other: Pet?, @FK val reference: Ref<Pet>) : Entity<Int>
            val paths = listOf(
                Pet_.NAME, Pet_.address.NAME, Pet_.owner.lastName, Pet_.city.NAME, Kennel_.NAME.lastName, Stay_.NAME.lastName,
                Visit_.pet.NAME, Visit_.other.NAME, Visit_.other.address.NAME, Visit_.reference.NAME, Pet_,
            )
            """.replace("NAME_", "`${name}_`").replace("NAME", "`$name`").replace("TEXT", name.replace("$", "\\$").replace("\"", "\\\""))
        },
    )

    @Test
    fun `type names`() = assertCompiles(
        listOf(
            "Key", "Outer", "KeyDelegate", "Unique", "Companion", "T", "V", "Metamodel", "AbstractMetamodel", "Abstract",
            "AbstractKey", "Navigable", "AbstractNavigable", "Generated", "Any", "Array", "Boolean", "Byte", "Char", "Class", "Double",
            "Float", "Int", "Long", "Short", "String", "Suppress", "JvmStatic", "List", "Map", "Set", "Ref", "Data",
            "UnsupportedOperationException",
        ).associateWith { name ->
            """
            import st.orm.Entity
            import st.orm.FK
            import st.orm.PK
            import st.orm.QueryColumn
            import st.orm.UK
            @QueryColumn(field = "visits", type = kotlin.Int::class)
            data class NAME(@PK val id: kotlin.Int = 0, val name: kotlin.String, @FK val parent: st.orm.Ref<NAME>?) : Entity<kotlin.Int>
            data class Pet(
                @PK val id: kotlin.Int = 0, @FK val one: NAME, @FK val two: st.orm.Ref<NAME>, @FK @UK val three: NAME?,
                val name: kotlin.String, val size: kotlin.Float,
            ) : Entity<kotlin.Int>
            data class Visit(@PK val id: kotlin.Int = 0, @FK val pet: Pet?, @FK val reference: st.orm.Ref<Pet>?) : Entity<kotlin.Int>
            val paths = listOf(
                NAME_.name, NAME_.parent.name, Pet_.one.name, Pet_.two.name, Pet_.three.name, Visit_.pet.one.name,
                Visit_.reference.two.name, NAME_,
            )
            """.replace("NAME", name)
        },
    )

    @Test
    fun `names of an inline record that encloses an entity`() = assertCompiles(
        listOf(
            "Key", "Outer", "KeyDelegate", "Unique", "Companion", "T", "Metamodel", "AbstractMetamodel", "Abstract",
            "AbstractKey", "Navigable", "Generated", "Any", "Array", "Boolean", "Class", "Int", "String", "Suppress", "JvmStatic", "List",
        ).associateWith { name ->
            """
            import st.orm.Entity
            import st.orm.FK
            import st.orm.PK
            data class NAME(val low: kotlin.Int, val high: kotlin.Int) {
                data class Pet(@PK val id: kotlin.Int = 0, val name: kotlin.String, val size: NAME) : Entity<kotlin.Int>
            }
            data class Visit(
                @PK val id: NAME, val name: kotlin.String, val size: NAME?, @FK val pet: NAME.Pet?, @FK val reference: st.orm.Ref<NAME.Pet>,
            ) : Entity<NAME>
            val paths = listOf(
                NAME_.Pet_.name, NAME_.Pet_.size.low, Visit_.id.high, Visit_.size.low, Visit_.pet.size.low, Visit_.reference.name,
            )
            """.replace("NAME", name)
        },
    )

    /** A component can be named like the first part of a package name as well. */
    @Test
    fun `component named like the package of a type`() {
        val result = compile(
            source("places", "import st.orm.*\ndata class City(@PK val id: Int = 0, val name: String) : Entity<Int>\nenum class Region { NORTH }"),
            source(
                "clinic",
                """
                import st.orm.*
                import places.*
                data class Pet(
                    @PK val id: Int = 0, val places: Region, @FK val city: City, @FK val former: Ref<City>, val clinic: String,
                    val kotlin: ByteArray, val java: java.util.UUID,
                ) : Entity<Int>
                data class Visit(@PK val id: Int = 0, @FK val pet: Ref<Pet>) : Entity<Int>
                val region: TypedMetamodel<Pet, Region, Region> = Pet_.places
                val paths = listOf(Pet_.city.name, Pet_.former.name, Pet_.clinic, Visit_.pet.places, Visit_.pet.city.name)
                """,
            ),
        )
        assertEquals("", errors(result))
    }

    /** The query column has the Kotlin type, also when a component is named like it. */
    @Test
    fun `query columns of a Java type`() = assertCompiles(
        """
        import st.orm.*
        @QueryColumn(field = "visits", type = java.lang.Integer::class)
        @QueryColumn(field = "text", type = java.lang.String::class)
        data class Owner(@PK val id: Int = 0, val Int: Double) : Entity<Int>
        val visits: TypedMetamodel<Owner, Int, Int> = Owner_.visits
        val text: TypedMetamodel<Owner, String, String> = Owner_.text
        """,
    )

    /** The name of a type in the root package is all there is to refer to it by. */
    @Test
    fun `types in the root package`() {
        val model = """
            import st.orm.*
            data class Range<T>(val low: T, val high: T)
            data class Address(val street: String)
            data class Owner(@PK val id: Int = 0, val Address: Address, val Metamodel: String) : Entity<Int>
            data class Pet(@PK val id: Int = 0, val days: Range<Int>, @FK val Owner: Owner, @FK val sitter: Ref<Owner>) : Entity<Int> {
                data class Tag(@PK val id: Int = 0, @FK val pet: Pet) : Entity<Int>
            }
            val paths = listOf(Pet_.days, Pet_.Owner.Address.street, Pet_.sitter.Metamodel, Pet_.Tag_.pet.Owner)
        """
        assertEquals("", errors(compile(SourceFile.kotlin("Model.kt", model.trimIndent()))))
    }

    /** A model without a clash gets generated code without a trace of one. */
    @Test
    fun `names without a clash`() {
        val result = compile(
            source(
                "clinic",
                """
                import st.orm.*
                data class Pet(@PK val id: Int = 0, val name: String, val birthDate: java.time.LocalDate) : Entity<Int>
                """,
            ),
        )
        assertEquals("", errors(result))
        val sources = compilation.kspSourcesDir.walkTopDown().filter { it.extension == "kt" }.joinToString("\n") { it.readText() }
        assertTrue(sources.contains("private val getter: (T) -> Pet"), sources)
        assertTrue(sources.contains("Pet::class.java, path, field, inline, parent"), sources)
        assertTrue(sources.contains(" Metamodel.root(Pet::class.java)"), sources)
        assertEquals(emptyList<String>(), sources.lines().filter { it.startsWith("import ") && " as " in it })
    }

    @Test
    fun `components of a generic data class`() {
        assertCompiles(
            """
        import st.orm.*
        data class Range<T : Comparable<T>>(val low: T, val high: T)
        data class Amount<C>(val value: java.math.BigDecimal)
        data class Owner<N>(@PK val id: Int = 0, val name: N) : Entity<Int>
        data class Stay(val days: Range<Int>, val place: String)
        data class Visit(
            @PK val id: Int = 0, val days: Range<Int>, val stay: Stay, @UK val codes: Range<String>, @FK val owner: Owner<String>,
            @Json val period: Range<Int>, @Json val pair: Pair<Int, Int>, val cost: Amount<String>?, val any: Amount<*>,
            val numbers: Amount<out Number>, val marks: Amount<in Int>,
        ) : Entity<Int>
        @Discriminator sealed interface Room : Entity<Int> { val size: Range<Int>; val price: Range<Int>; val span: Range<Int> }
        data class Suite(@PK val id: Int = 0, override val size: Range<Int>, @Json override val price: Range<Int>, @Convert(converter = RangeConverter::class) override val span: Range<Int>) : Room
        class RangeConverter : Converter<String, Range<Int>> {
            override fun toDatabase(value: Range<Int>?): String = checkNotNull(value).toString()
            override fun fromDatabase(dbValue: String?): Range<Int> = Range(0, checkNotNull(dbValue).toInt())
        }
        sealed interface Shelter : Data { val size: Range<Int>; val stay: Stay }
        sealed interface Animal<N> : Entity<Int> { val name: N }
        data class Cat(@PK val id: Int = 0, override val name: String) : Animal<String>
        data class Bill(@PK val id: Int = 0, @FK val visit: Visit?, @FK val reference: Ref<Visit>) : Entity<Int>
        val days: TypedMetamodel<Visit, Range<*>, Range<Int>> = Visit_.days
        val period: TypedMetamodel<Visit, String, Range<Int>> = Visit_.period
        val pair: TypedMetamodel<Visit, String, Pair<Int, Int>> = Visit_.pair
        val cost: TypedMetamodel<Visit, Amount<*>, Amount<String>?> = Visit_.cost
        val any: TypedMetamodel<Visit, Amount<*>, Amount<*>> = Visit_.any
        val numbers: TypedMetamodel<Visit, Amount<*>, Amount<out Number>> = Visit_.numbers
        val marks: TypedMetamodel<Visit, Amount<*>, Amount<in Int>> = Visit_.marks
        val paths = listOf(
            Visit_.stay.days, Visit_.stay.place, Visit_.codes, Visit_.owner, Bill_.visit.days, Bill_.visit.stay.days,
            Bill_.reference.stay.days, Bill_.reference.pair, Cat_.name,
        )
        """,
        )
        assertEquals(listOf("days", "stay", "codes", "cost", "any", "numbers", "marks"), inlinePaths("Visit\$Metamodel"))
        assertEquals(listOf("days", "stay", "codes", "cost", "any", "numbers", "marks"), inlinePaths("Visit\$NavigableMetamodel"))
        assertEquals(listOf("days"), inlinePaths("Stay\$Metamodel"))
        assertEquals(listOf("size"), inlinePaths("Room\$Metamodel"))
        assertEquals(listOf("size"), inlinePaths("Suite\$Metamodel"))
        assertEquals(listOf("size", "stay"), inlinePaths("Shelter\$Metamodel"))
    }

    /** A private class has no metamodel, so an invalid one is left to the validation at startup. */
    @Test
    fun `private class next to an entity`() = assertCompiles(
        """
        import st.orm.*
        class Clinic {
            data class Owner(@PK val id: Int = 0, val name: String) : Entity<Int>

            @QueryColumn(field = "name", type = String::class)
            private data class Pet(@PK val id: Int = 0, val name: String) : Entity<Int>
        }
        val paths = listOf(Clinic_.Owner_.name)
        """,
    )

    /** Generated code is as visible as the class it belongs to, since it names that class. */
    @Test
    fun `internal classes`() = assertCompiles(
        """
        import st.orm.*
        internal data class Address(val street: String)
        internal data class Owner(@PK val id: Int = 0, val address: Address, @FK val sponsor: Ref<Owner>?) : Entity<Int>
        internal class Clinic {
            data class Room(@PK val id: Int = 0, val name: String) : Entity<Int>
        }
        class Shelter {
            internal data class Cage(@PK val id: Int = 0, val size: Int) : Entity<Int>
            data class Kennel(@PK val id: Int = 0, val size: Int) : Entity<Int> {
                internal data class Bowl(@PK val id: Int = 0, val color: String) : Entity<Int>
            }
        }
        internal sealed interface Animal : Entity<Int> { val name: String }
        internal data class Cat(@PK val id: Int = 0, override val name: String) : Animal
        data class Pet(@PK val id: Int = 0, val name: String) : Entity<Int>
        internal val paths = listOf(
            Owner_.address.street, Owner_.sponsor.address.street, Clinic_.Room_.name, Shelter_.Cage_.size, Animal_.name, Cat_.name,
            Shelter_.Kennel_.Bowl_.color,
        )
        val visiblePaths = listOf(Pet_.name, Shelter_.Kennel_.size)
        """,
    )

    @Test
    fun `components of a value class`() {
        val result = compile(
            source(
                "clinic",
                """
                import st.orm.*
                @JvmInline value class Email(val value: String)
                typealias Contact = Email
                class EmailConverter : Converter<String, Email> {
                    override fun toDatabase(value: Email?): String? = value?.value
                    override fun fromDatabase(dbValue: String?): Email? = dbValue?.let(::Email)
                }
                data class Address(val contact: Contact)
                data class Owner(@PK val id: Email, val address: Address, @Json val email: Email?) : Entity<Email>
                data class Pet(
                    @PK val id: Int = 0, @Convert(converter = EmailConverter::class) val email: Email, val age: UInt,
                    val stay: kotlin.time.Duration, @Json val emails: List<Email>,
                ) : Entity<Int>
                """,
            ),
        )
        assertEquals(
            listOf(
                "Address.contact has the value class Email as its type, which a component cannot have. Declare it with the type that Email wraps.",
                "Owner.email has the value class Email as its type, which a component cannot have. Declare it with the type that Email wraps.",
                "Owner.id has the value class Email as its type, which a component cannot have. Declare it with the type that Email wraps.",
                "Pet.age has the value class UInt as its type, which a component cannot have. Declare it with the type that UInt wraps.",
                "Pet.email has the value class Email as its type, which a component cannot have. Declare it with the type that Email wraps.",
                "Pet.stay has the value class Duration as its type, which a component cannot have. Declare it with the type that Duration wraps.",
            ),
            errors(result).lines().filter { "value class" in it }.map { it.substringAfter(".kt:").substringAfter(": ") }.sorted(),
        )
    }

    /** Kotlin has types of its own for these, and a component keeps the type it is declared with. */
    @Test
    fun `components of a type of Java that Kotlin has a type for`() = assertCompiles(
        """
        import st.orm.*
        import java.lang.Integer as JavaInteger
        data class Place(val street: java.lang.String, val number: java.lang.Integer?)
        data class Pet(
            @PK val id: Int = 0, val name: java.lang.String, val weight: JavaInteger, val age: java.lang.Long?, val place: Place,
            @Json val sizes: List<java.lang.Integer>, val extra: java.lang.Object,
        ) : Entity<Int>
        val name: AbstractMetamodel<Pet, String, java.lang.String> = Pet_.name
        val weight: AbstractMetamodel<Pet, Int, java.lang.Integer> = Pet_.weight
        val street: AbstractMetamodel<Pet, String, java.lang.String> = Pet_.place.street
        """,
    )

    /** A `@Json` column holds text, so there is no path into its value. */
    @Test
    fun `components that are stored as text`() {
        assertCompiles(
            """
            import st.orm.*
            data class Place(val street: String)
            data class Owner(@PK val id: Int = 0, @Json val place: Place) : Entity<Int>
            data class Pet(
                @PK val id: Int = 0, @Json val place: Place?, @Json val tags: List<String>, @FK val owner: Owner,
            ) : Entity<Int>
            data class Visit(@PK val id: Int = 0, @FK val pet: Ref<Pet>) : Entity<Int>
            @MetamodelType(String::class) annotation class AsText
            data class Clinic(@PK val id: Int = 0, @property:AsText val place: Place) : Entity<Int>
            val clinicPlace: AbstractMetamodel<Clinic, String, Place> = Clinic_.place
            sealed interface Animal : Entity<Int> { val place: Place }
            data class Cat(@PK val id: Int = 0, @Json override val place: Place) : Animal
            val place: AbstractMetamodel<Pet, String, Place?> = Pet_.place
            val ownerPlace: AbstractMetamodel<Pet, String, Place> = Pet_.owner.place
            val tags: AbstractMetamodel<Pet, String, List<String>> = Pet_.tags
            val placeBeyondReference: Navigable<Visit, String> = Visit_.pet.place
            val tagsBeyondReference: Navigable<Visit, String> = Visit_.pet.tags
            val ownerPlaceBeyondReference: Navigable<Visit, String> = Visit_.pet.owner.place
            val animalPlace: AbstractMetamodel<Animal, String, Place> = Animal_.place
            """,
        )
        val generated = compilation.kspSourcesDir.walkTopDown().map { it.name }.toList()
        assertEquals(listOf<String>(), generated.filter { it.startsWith("Place") })
    }

    /** A value class inside a value that is stored as JSON is up to the JSON library. */
    @Test
    fun `values that hold a value class`() = assertCompiles(
        """
        import st.orm.*
        @JvmInline value class Tag(val value: String)
        data class Badge(val tag: Tag, val former: Tag?)
        data class Pet(
            @PK val id: Int = 0, @Json val tags: List<Tag>, @Json val marks: Map<String, Tag>?, @Json val badge: Badge,
        ) : Entity<Int>
        val tags: TypedMetamodel<Pet, String, List<Tag>> = Pet_.tags
        """,
    )

    /** A class can have the name of another class with a word added, also one that says what a generated class is for. */
    @Test
    fun `classes named like another class`() = assertCompiles(
        listOf(
            "PetRef", "PetNullable", "NavigablePet", "PetNavigable", "PetMetamodel", "PetRefMetamodel", "PetInstantiator",
            "House_Pet", "House_PetRef",
        ).associateWith { name ->
            """
            import st.orm.*
            data class Owner(@PK val id: Int = 0, val lastName: String) : Entity<Int>
            data class Pet(@PK val id: Int = 0, val name: String, @FK val owner: Owner) : Entity<Int>
            data class $name(@PK val id: Int = 0, val label: String, @FK val owner: Owner) : Entity<Int>
            class House {
                data class Pet(@PK val id: Int = 0, val nickname: String, @FK val owner: Owner) : Entity<Int>
            }
            data class Visit(
                @PK val id: Int = 0, @FK val pet: Pet, @FK val former: Pet?, @FK val reference: Ref<Pet>,
                @FK val other: $name, @FK val formerOther: $name?, @FK val otherReference: Ref<$name>,
                @FK val housed: House.Pet, @FK val formerHoused: House.Pet?, @FK val housedReference: Ref<House.Pet>,
            ) : Entity<Int>
            data class Invoice(@PK val id: Int = 0, @FK val visit: Ref<Visit>) : Entity<Int>
            val paths = listOf(
                Visit_.pet.name, Visit_.former.name, Visit_.reference.name, Visit_.reference.owner.lastName,
                Visit_.other.label, Visit_.formerOther.label, Visit_.otherReference.label,
                Visit_.housed.nickname, Visit_.formerHoused.nickname, Visit_.housedReference.nickname,
                Invoice_.visit.pet.name, Invoice_.visit.other.label, Invoice_.visit.housed.nickname,
            )
            """
        },
    )

    @Test
    fun `nested classes named like a generated class`() {
        val names = listOf("Metamodel", "NullableMetamodel", "RefMetamodel", "NavigableMetamodel", "Instantiator")
        val messages = errors(
            compile(
                source(
                    "clinic",
                    "import st.orm.*\n" + names.joinToString("\n") { name ->
                        """
                        data class Pet$name(@PK val id: Int = 0, val name: String) : Entity<Int> { interface $name }
                        data class Visit$name(@PK val id: Int = 0, @FK val pet: Ref<Pet$name>) : Entity<Int>
                        data class Invoice$name(@PK val id: Int = 0, @FK val visit: Visit$name, @FK val reference: Ref<Visit$name>) : Entity<Int>
                        """
                    },
                ),
            ),
        )
        for (name in names) {
            val nested = "Pet$name.$name"
            val message = "$nested has the name of a class that is generated for Pet$name: clinic.Pet$name\$$name. Rename $nested."
            assertTrue(message in messages, messages)
        }
        assertEquals(names.size, messages.lines().count { "has the name of a class" in it }, messages)
    }

    @Test
    fun `a class named like a metamodel`() {
        val model = """
            import st.orm.*
            data class Pet(@PK val id: Int = 0, val name: String) : Entity<Int>
            data class Pet_(@PK val id: Int = 0, val name: String) : Entity<Int>
            """
        val messages = errors(compile(source("clinic", model)))
        assertTrue("Pet_ has the name of a class that is generated for Pet: clinic.Pet_. Rename Pet_." in messages, messages)
        assertEquals(1, messages.lines().count { "has the name of a class" in it }, messages)
    }

    /** The reference metamodel of a class is generated where it is first needed, which can be another module. */
    @Test
    fun `reference to a class of another module`() {
        assertCompiles(
            """
            import st.orm.*
            data class Pet(@PK val id: Int = 0, val name: String) : Entity<Int>
            data class PetRef(@PK val id: Int = 0, val label: String) : Entity<Int>
            class House { data class Room(@PK val id: Int = 0, val floor: String, @FK val pet: Pet) : Entity<Int> }
            data class Kennel(@PK val id: Int = 0, val name: String) : Entity<Int> { interface RefMetamodel }
            """,
        )
        val library = compilation.classesDir
        val visit = """
            import st.orm.*
            data class Visit(
                @PK val id: Int = 0, @FK val pet: Ref<Pet>, @FK val other: Ref<PetRef>, @FK val room: House.Room,
            ) : Entity<Int>
            val paths = listOf(Visit_.pet.name, Visit_.other.label, Visit_.room.pet.name, House_.Room_.pet.name)
            val rooms: `House${'$'}Room${'$'}Metamodel`<House.Room> = `House${'$'}Room${'$'}Metamodel`.instance()
            """
        assertEquals("", errors(compile(source("clinic", visit), library = library)))
        val stay = """
            import st.orm.*
            data class Stay(@PK val id: Int = 0, @FK val kennel: Ref<Kennel>) : Entity<Int>
            """
        val messages = errors(compile(source("clinic", stay), library = library))
        val message = "Kennel.RefMetamodel has the name of a class that is generated for Kennel: " +
            "clinic.Kennel\$RefMetamodel. Rename Kennel.RefMetamodel."
        assertTrue(message in messages, messages)
    }

    private val sealedModel = """
        import st.orm.*
        data class Owner(@PK val id: Int = 0, val lastName: String) : Entity<Int>
        data class Address(val street: String)
        @Discriminator sealed interface Animal : Entity<Int> {
            val name: String
            val owner: Owner
            val keeper: Ref<Owner>
            val address: Address
        }
        data class Cat(@PK val id: Int = 0, override val name: String, @FK override val owner: Owner, @FK override val keeper: Ref<Owner>, override val address: Address, val indoor: Boolean) : Animal
        data class Dog(@PK val id: Int = 0, override val name: String, @FK override val owner: Owner, @FK override val keeper: Ref<Owner>, override val address: Address, val weight: Int) : Animal
        sealed interface Commentable : Data { val title: String }
        data class Post(@PK val id: Int = 0, override val title: String) : Commentable, Entity<Int>
        data class Adoption(@PK val id: Int = 0, @FK val animal: Ref<Animal>, @FK val target: Ref<Commentable>) : Entity<Int>
        data class Visit(@PK val id: Int = 0, @FK val adoption: Ref<Adoption>) : Entity<Int>
        val paths = listOf<Any>(PATHS)
    """

    /** A sealed entity has a table of its own, which holds what the sealed interface declares. */
    @Test
    fun `fields beyond a reference to a sealed entity`() = assertCompiles(
        sealedModel.replace(
            "PATHS",
            "Adoption_.animal, Adoption_.animal.name, Adoption_.animal.owner.lastName, Adoption_.animal.keeper.lastName, " +
                "Adoption_.animal.address.street, Visit_.adoption.animal.name, Visit_.adoption.animal.owner.lastName",
        ),
    )

    /** A field of a subtype can be in a table of its own, and a polymorphic foreign key refers to one of several tables. */
    @Test
    fun `no field beyond a reference for a subtype or a polymorphic foreign key`() {
        for (path in listOf("Adoption_.animal.indoor", "Adoption_.animal.weight", "Adoption_.target.title")) {
            val errors = errors(compile(source("clinic", sealedModel.replace("PATHS", path))))
            assertTrue("Unresolved reference" in errors) { "$path: $errors" }
        }
    }

    private lateinit var compilation: KotlinCompilation

    private fun assertCompiles(model: String) = assertEquals("", errors(compile(source("clinic", model))))

    /** Compiles each of the models in a package of its own, and reports the errors by the name of the model. */
    private fun assertCompiles(models: Map<String, String>) {
        val names = models.keys.toList()
        val messages = errors(compile(*models.values.mapIndexed { index, model -> source("model$index", model) }.toTypedArray()))
        assertEquals("", names.indices.reversed().fold(messages) { text, index -> text.replace("model$index", "[${names[index]}]") })
    }

    private fun source(packageName: String, model: String) = SourceFile.kotlin("$packageName.kt", "package $packageName\n\n" + model.trimIndent())

    private fun compile(vararg sourceFiles: SourceFile, library: File? = null): JvmCompilationResult {
        compilation = KotlinCompilation().apply {
            sources = sourceFiles.toList()
            useKsp2()
            symbolProcessorProviders = mutableListOf(MetamodelProcessorProvider(), TypeIndexProcessorProvider())
            inheritClassPath = true
            classpaths = listOfNotNull(library)
            verbose = false
            messageOutputStream = OutputStream.nullOutputStream()
        }
        return compilation.compile()
    }

    /** Returns the paths of a generated class that stand for the columns of an inline data class. */
    private fun inlinePaths(type: String): List<String> {
        val source = compilation.kspSourcesDir.walkTopDown().single { it.name == "$type.kt" }.readText()
        return Regex("fieldBase \\+ \"(\\w+)\", true").findAll(source).map { it.groupValues[1] }.toList()
    }

    private fun errors(result: JvmCompilationResult): String = result.messages.lines().filter { it.startsWith("e: ") }.joinToString("\n")
}
