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

/**
 * Compiles fixture sources with the processor attached and asserts on the generated files. The fixtures compile
 * against the actual storm-foundation classes, so the `st.orm.GenerateMetamodel` annotation the processor matches
 * by name is the real one and the generated code compiles against the real metamodel base classes.
 */
@OptIn(ExperimentalCompilerApi::class)
class MetamodelProcessorTest {

    private fun compilation(source: String): KotlinCompilation = compilation(SourceFile.kotlin("CityStats.kt", source))

    private fun compilation(vararg sourceFiles: SourceFile): KotlinCompilation = KotlinCompilation().apply {
        sources = sourceFiles.toList()
        useKsp2()
        symbolProcessorProviders = mutableListOf(MetamodelProcessorProvider())
        inheritClassPath = true
        verbose = false
        // The messages are the fixtures' own diagnostics, which the tests read from the result.
        messageOutputStream = java.io.OutputStream.nullOutputStream()
    }

    private fun compile(source: String): KotlinCompilation {
        val compilation = compilation(source)
        val result = compilation.compile()
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        return compilation
    }

    private fun compileForMessages(source: String): String {
        val result = compilation(source).compile()
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        return result.messages
    }

    private fun compileExpectingError(source: String): String {
        val compilation = compilation(source)
        val result = compilation.compile()
        assertEquals(KotlinCompilation.ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        return result.messages
    }

    private fun KotlinCompilation.generatedFileNames(): Set<String> = kspSourcesDir.walkTopDown().filter { it.isFile }.map { it.name }.toSet()

    private fun KotlinCompilation.generatedSource(name: String): String = kspSourcesDir.walkTopDown().first { it.isFile && it.name == name }.readText()

    @Test
    fun `generates metamodel for annotated plain data class`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.GenerateMetamodel

            @GenerateMetamodel
            data class CityStats(val name: String, val inhabitants: Int)
            """.trimIndent(),
        )
        val generated = compilation.generatedFileNames()
        assertTrue("CityStats\$Metamodel.kt" in generated) {
            "expected a metamodel for the @GenerateMetamodel data class, generated: $generated"
        }
        assertTrue("CityStats\$NullableMetamodel.kt" in generated) {
            "expected a nullable-chain metamodel for the @GenerateMetamodel data class, generated: $generated"
        }
        assertTrue("CityStats\$Instantiator.kt" in generated) {
            "expected an instantiator for the @GenerateMetamodel data class, generated: $generated"
        }
        assertFalse("CityStats_.kt" in generated) {
            "the root metamodel interface is reserved for Data types, generated: $generated"
        }
        val services = compilation.workingDir.walkTopDown().filter { it.isFile }
        assertTrue(services.any { it.name == "st.orm.mapping.Instantiator" && "CityStats\$Instantiator" in it.readText() }) {
            "expected an instantiator service registration"
        }
    }

    @Test
    fun `sources components from the primary constructor only`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.GenerateMetamodel

            interface Labeled {
                val label: String get() = "label"
            }

            @GenerateMetamodel
            data class CityStats(val name: String, val inhabitants: Int) : Labeled {
                val density: Int get() = inhabitants / 2
            }
            """.trimIndent(),
        )
        val metamodel = compilation.generatedSource("CityStats\$Metamodel.kt")
        assertTrue("val name" in metamodel) { "expected the constructor component in the metamodel:\n$metamodel" }
        assertFalse("density" in metamodel) { "a body-declared property has no column and no metamodel field:\n$metamodel" }
        assertFalse("label" in metamodel) { "an inherited property has no column and no metamodel field:\n$metamodel" }
    }

    @Test
    fun `escapes keyword-named properties at every emission site`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.GenerateMetamodel

            @GenerateMetamodel
            data class CityStats(val name: String, val `object`: String, val `fun`: Int)
            """.trimIndent(),
        )
        val metamodel = compilation.generatedSource("CityStats\$Metamodel.kt")
        assertTrue("`object`" in metamodel) { "expected the keyword-named property backticked:\n$metamodel" }
        assertTrue("fieldBase + \"object\"" in metamodel) { "the field string literal keeps the raw name:\n$metamodel" }
    }

    @Test
    fun `selects child metamodel by property nullability`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.GenerateMetamodel

            @GenerateMetamodel
            data class Owner(val name: String, val address: Address, val previousAddress: Address?)

            data class Address(val street: String, val city: String)
            """.trimIndent(),
        )
        val metamodel = compilation.generatedSource("Owner\$Metamodel.kt")
        assertTrue("val address: `Address\$Metamodel`<T>" in metamodel) {
            "a non-null property selects the base child metamodel:\n$metamodel"
        }
        assertTrue("val previousAddress: `Address\$NullableMetamodel`<T>" in metamodel) {
            "a nullable property selects the nullable-chain child metamodel:\n$metamodel"
        }
        val nullableMetamodel = compilation.generatedSource("Owner\$NullableMetamodel.kt")
        assertTrue("val address: `Address\$NullableMetamodel`<T>" in nullableMetamodel) {
            "inside a nullable chain every child is the nullable-chain variant:\n$nullableMetamodel"
        }
    }

    @Test
    fun `sealed interfaces contribute abstract declared properties only`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.Data

            sealed interface Vehicle : Data {
                val code: String
                val label: String get() = "vehicle"
            }

            data class Car(override val code: String, val doors: Int) : Vehicle
            """.trimIndent(),
        )
        val metamodel = compilation.generatedSource("Vehicle\$Metamodel.kt")
        assertTrue("val code" in metamodel) { "expected the abstract property in the sealed metamodel:\n$metamodel" }
        assertFalse("label" in metamodel) { "a defaulted property has no column and no metamodel field:\n$metamodel" }
    }

    @Test
    fun `sealed interfaces declare their entity-typed properties as foreign keys`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.Discriminator
            import st.orm.Entity
            import st.orm.FK
            import st.orm.PK

            data class Pet(@PK val id: Int, val name: String) : Entity<Int>

            @Discriminator
            sealed interface Treatment : Entity<Int> {
                val id: Int
                val pet: Pet
            }

            data class Checkup(@PK override val id: Int, @FK override val pet: Pet, val notes: String) : Treatment
            """.trimIndent(),
        )
        val metamodelInterface = compilation.generatedSource("Treatment_.kt")
        assertTrue("val pet: `Pet\$Metamodel`<Treatment>" in metamodelInterface) {
            "expected the entity-typed property as a nested metamodel in the sealed metamodel:\n$metamodelInterface"
        }
    }

    @Test
    fun `type index lists repository interfaces but not the classes that implement them`() {
        val compilation = compilation(
            """
            package com.example

            import st.orm.repository.Repository

            interface OwnerRepository : Repository

            class OwnerRepositoryImpl : OwnerRepository
            """.trimIndent(),
        )
        compilation.sources += SourceFile.kotlin("Repository.kt", "package st.orm.repository\n\ninterface Repository\n")
        compilation.symbolProcessorProviders.add(TypeIndexProcessorProvider())
        val result = compilation.compile()
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val index = compilation.kspSourcesDir.walkTopDown()
            .first { it.isFile && it.name == "st.orm.repository.Repository.idx" }.readText()
        assertTrue("com.example.OwnerRepository\n" in index) { "expected the repository interface in the index:\n$index" }
        assertFalse("OwnerRepositoryImpl" in index) { "a class implementing a repository is no repository:\n$index" }
    }

    @Test
    fun `type index lists sealed Data interfaces with their subtypes`() {
        val compilation = compilation(
            """
            package com.example

            import st.orm.Discriminator
            import st.orm.Entity
            import st.orm.PK

            @Discriminator
            sealed interface Treatment : Entity<Int> {
                val id: Int
            }

            data class Checkup(@PK override val id: Int, val notes: String) : Treatment
            """.trimIndent(),
        )
        compilation.symbolProcessorProviders.add(TypeIndexProcessorProvider())
        val result = compilation.compile()
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val index = compilation.kspSourcesDir.walkTopDown().first { it.isFile && it.name == "st.orm.Data.idx" }.readText()
        assertTrue("com.example.Treatment" in index) { "expected the sealed entity in the index:\n$index" }
        assertTrue("com.example.Checkup" in index) { "expected the subtype in the index:\n$index" }
    }

    @Test
    fun `type index lists the classes annotated GenerateMetamodel outside the entity graph`() {
        val compilation = compilation(
            """
            package com.example

            import st.orm.Entity
            import st.orm.GenerateMetamodel
            import st.orm.PK

            @GenerateMetamodel
            data class OwnerPetCount(val ownerId: Int, val pets: Long)

            @GenerateMetamodel
            data class Owner(@PK val id: Int, val name: String) : Entity<Int>
            """.trimIndent(),
        )
        compilation.symbolProcessorProviders.add(TypeIndexProcessorProvider())
        val result = compilation.compile()
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val index = compilation.kspSourcesDir.walkTopDown().first { it.isFile && it.name == "st.orm.GenerateMetamodel.idx" }.readText()
        assertEquals("com.example.OwnerPetCount\n", index) {
            "expected the result class alone in the index: a Data type is listed in the Data index only"
        }
        val dataIndex = compilation.kspSourcesDir.walkTopDown().first { it.isFile && it.name == "st.orm.Data.idx" }.readText()
        assertTrue("com.example.Owner" in dataIndex) { "expected the entity in the Data index:\n$dataIndex" }
    }

    @Test
    fun `escapes keyword-named properties in the metamodel interface and primary key`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.Entity
            import st.orm.PK

            data class Registry(@PK val `object`: Int, val `fun`: String) : Entity<Int>
            """.trimIndent(),
        )
        val metamodelInterface = compilation.generatedSource("Registry_.kt")
        assertTrue("`object`" in metamodelInterface) {
            "expected the keyword-named property backticked in the interface:\n$metamodelInterface"
        }
        val metamodel = compilation.generatedSource("Registry\$Metamodel.kt")
        assertTrue("ra.`object` == rb.`object`" in metamodel) {
            "expected the primary key backticked in isSame:\n$metamodel"
        }
    }

    @Test
    fun `the metamodel companion is the root metamodel`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.Entity
            import st.orm.Metamodel
            import st.orm.PK

            data class Registry(@PK val id: Int, val name: String) : Entity<Int>

            val root: Metamodel<Registry, Registry> = Registry_
            val name = Registry_.name
            """.trimIndent(),
        )
        val metamodelInterface = compilation.generatedSource("Registry_.kt")
        assertTrue("companion object : AbstractMetamodel<Registry, Registry, Registry>(Registry::class.java)" in metamodelInterface) {
            "expected the companion to extend the root metamodel:\n$metamodelInterface"
        }
        assertTrue("Metamodel.root(Registry::class.java).isSame(a, b)" in metamodelInterface) {
            "expected the companion to compare rows as the root metamodel does:\n$metamodelInterface"
        }
    }

    @Test
    fun `properties named after metamodel members stay fields of the companion`() {
        compile(
            """
            package com.example

            import st.orm.AbstractMetamodel
            import st.orm.Entity
            import st.orm.PK

            data class Node(
                @PK val id: Int,
                val root: String,
                val path: String,
                val field: String,
                val table: String,
                val fieldType: String,
                val parent: String,
                val inline: Boolean,
            ) : Entity<Int>

            val fields: List<AbstractMetamodel<Node, *, *>> = listOf(
                Node_.root, Node_.path, Node_.field, Node_.table, Node_.fieldType, Node_.parent, Node_.inline,
            )
            val table: Class<Node> = Node_.root()
            """.trimIndent(),
        )
    }

    @Test
    fun `rejects non-Ref foreign key cycle between entities`() {
        val messages = compileExpectingError(
            """
            package com.example

            import st.orm.Entity
            import st.orm.FK
            import st.orm.PK

            data class Owner(@PK val id: Int, @FK val pet: Pet) : Entity<Int>

            data class Pet(@PK val id: Int, @FK val owner: Owner) : Entity<Int>
            """.trimIndent(),
        )
        assertTrue(
            "Cycle of non-Ref foreign keys: Owner -> Pet -> Owner" in messages ||
                "Cycle of non-Ref foreign keys: Pet -> Owner -> Pet" in messages,
        ) { messages }
        assertTrue("Mark one of the foreign keys as Ref" in messages) { messages }
    }

    @Test
    fun `rejects self-referencing non-Ref foreign key`() {
        val messages = compileExpectingError(
            """
            package com.example

            import st.orm.Entity
            import st.orm.FK
            import st.orm.PK

            data class Employee(@PK val id: Int, @FK val manager: Employee) : Entity<Int>
            """.trimIndent(),
        )
        assertTrue("Cycle of non-Ref foreign keys: Employee -> Employee" in messages) { messages }
    }

    @Test
    fun `accepts foreign key cycle through a Ref boundary`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.Entity
            import st.orm.FK
            import st.orm.PK
            import st.orm.Ref

            data class Owner(@PK val id: Int, @FK val pet: Pet) : Entity<Int>

            data class Pet(@PK val id: Int, @FK val owner: Ref<Owner>) : Entity<Int>
            """.trimIndent(),
        )
        val generated = compilation.generatedFileNames()
        assertTrue("Owner\$Metamodel.kt" in generated) {
            "a cycle through a Ref boundary is loadable and generates as usual, generated: $generated"
        }
        assertTrue("Pet\$Metamodel.kt" in generated) {
            "a cycle through a Ref boundary is loadable and generates as usual, generated: $generated"
        }
    }

    @Test
    fun `accepts deep foreign key chain closed by a Ref boundary`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.Entity
            import st.orm.FK
            import st.orm.PK
            import st.orm.Ref

            data class Country(@PK val id: Int, @FK val region: Region) : Entity<Int>

            data class Region(@PK val id: Int, @FK val city: City) : Entity<Int>

            data class City(@PK val id: Int, @FK val country: Ref<Country>) : Entity<Int>
            """.trimIndent(),
        )
        val generated = compilation.generatedFileNames()
        assertTrue("City\$Metamodel.kt" in generated) {
            "the chain closed by a Ref at depth three generates as usual, generated: $generated"
        }
        assertTrue("Country\$RefMetamodel.kt" in generated) {
            "the Ref boundary generates a reference metamodel, generated: $generated"
        }
        assertTrue("Region\$NavigableMetamodel.kt" in generated) {
            "navigation beyond the Ref boundary reaches the deeper graph, generated: $generated"
        }
    }

    @Test
    fun `a reference is as nullable as the path to it`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.Entity
            import st.orm.FK
            import st.orm.PK
            import st.orm.Ref
            import st.orm.TypedMetamodel

            data class Country(@PK val id: Int) : Entity<Int>

            data class City(@PK val id: Int, @FK val country: Ref<Country>, @FK val former: Ref<Country>?) : Entity<Int>

            data class User(@PK val id: Int, @FK val home: City, @FK val work: City?) : Entity<Int>

            val country: TypedMetamodel<City, Country, Ref<Country>> = `City${'$'}Metamodel`<City>().country
            val former: TypedMetamodel<City, Country, Ref<Country>?> = `City${'$'}Metamodel`<City>().former
            val home: TypedMetamodel<User, Country, Ref<Country>> = `User${'$'}Metamodel`<User>().home.country
            val work: TypedMetamodel<User, Country, Ref<Country>?> = `User${'$'}Metamodel`<User>().work.country

            fun countryOf(city: City): Ref<Country> = `City${'$'}Metamodel`<City>().country.getValue(city)
            """.trimIndent(),
        )
        val city = compilation.generatedSource("City\$Metamodel.kt")
        assertTrue("val country: `Country\$RefMetamodel`<T, st.orm.Ref<Country>>" in city, city)
        assertTrue("val former: `Country\$RefMetamodel`<T, st.orm.Ref<Country>?>" in city, city)
        val nullableCity = compilation.generatedSource("City\$NullableMetamodel.kt")
        assertTrue("val country: `Country\$RefMetamodel`<T, st.orm.Ref<Country>?>" in nullableCity, nullableCity)
    }

    @Test
    fun `repeated query columns generate throwing fields`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.Entity
            import st.orm.FK
            import st.orm.PK
            import st.orm.QueryColumn
            import st.orm.Ref

            @QueryColumn(field = "titleFolded", type = String::class)
            @QueryColumn(field = "releaseYear", type = Int::class)
            data class Movie(@PK val id: Int = 0, val title: String) : Entity<Int>

            data class Credit(@PK val id: Int = 0, @FK val movie: Ref<Movie>) : Entity<Int>
            """.trimIndent(),
        )
        val movieInterface = compilation.generatedSource("Movie_.kt")
        assertTrue(
            "        /** Represents the titleFolded query column of Movie. */\n" +
                "        val titleFolded: AbstractMetamodel<Movie, String, String> = `Movie\$Metamodel`.instance<Movie>().titleFolded"
                in movieInterface,
        ) { "expected the query column in the metamodel interface:\n$movieInterface" }
        assertTrue("val releaseYear: AbstractMetamodel<Movie, Int, Int>" in movieInterface) {
            "expected the second query column in the metamodel interface:\n$movieInterface"
        }
        assertTrue(movieInterface.indexOf("val title:") < movieInterface.indexOf("val titleFolded:")) {
            "query columns follow the components:\n$movieInterface"
        }
        assertTrue(movieInterface.indexOf("val titleFolded:") < movieInterface.indexOf("val releaseYear:")) {
            "query columns keep their declaration order:\n$movieInterface"
        }
        val movieMetamodel = compilation.generatedSource("Movie\$Metamodel.kt")
        assertTrue("    val titleFolded: AbstractMetamodel<T, String, String>\n" in movieMetamodel) {
            "expected the query column field in the metamodel class:\n$movieMetamodel"
        }
        val failure = "throw UnsupportedOperationException(\"Movie.titleFolded is a query column; a record holds no value for it.\")"
        assertTrue(
            "        this.titleFolded = object : AbstractMetamodel<T, String, String>(" +
                "String::class.java, subPath, fieldBase + \"titleFolded\", false, this) {\n" +
                "            override fun getValue(record: T): String = $failure\n\n" +
                "            override fun isIdentical(a: T, b: T): Boolean = $failure\n\n" +
                "            override fun isSame(a: T, b: T): Boolean = $failure\n" +
                "        }"
                in movieMetamodel,
        ) { "a record holds no value for a query column, so its value methods throw:\n$movieMetamodel" }
        assertTrue("object : AbstractMetamodel<T, Int, Int>(Int::class.javaObjectType, subPath, fieldBase + \"releaseYear\"" in movieMetamodel) {
            "a primitive query column type renders as its object type:\n$movieMetamodel"
        }
        val movieNullableMetamodel = compilation.generatedSource("Movie\$NullableMetamodel.kt")
        assertTrue("val titleFolded: AbstractMetamodel<T, String, String?>" in movieNullableMetamodel) {
            "the nullable-chain variant reads every value as nullable, as for a component:\n$movieNullableMetamodel"
        }
        val movieRefMetamodel = compilation.generatedSource("Movie\$RefMetamodel.kt")
        assertTrue(
            "this.titleFolded = object : st.orm.AbstractNavigableMetamodel<T, String>(" +
                "String::class.java, subPath, fieldBase + \"titleFolded\", false, this) {}"
                in movieRefMetamodel,
        ) { "a query column is reachable beyond a reference:\n$movieRefMetamodel" }
    }

    @Test
    fun `query columns in the container generate fields`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.Entity
            import st.orm.PK
            import st.orm.QueryColumn
            import st.orm.QueryColumns

            @QueryColumns(
                QueryColumn(field = "titleFolded", type = String::class),
                QueryColumn(field = "releaseYear", type = Int::class),
            )
            data class Movie(@PK val id: Int = 0, val title: String) : Entity<Int>
            """.trimIndent(),
        )
        val movieInterface = compilation.generatedSource("Movie_.kt")
        assertTrue("val titleFolded: AbstractMetamodel<Movie, String, String>" in movieInterface) {
            "expected the first contained query column in the interface:\n$movieInterface"
        }
        assertTrue("val releaseYear: AbstractMetamodel<Movie, Int, Int>" in movieInterface) {
            "expected the second contained query column in the interface:\n$movieInterface"
        }
        val movieMetamodel = compilation.generatedSource("Movie\$Metamodel.kt")
        assertTrue("UnsupportedOperationException(\"Movie.releaseYear is a query column; a record holds no value for it.\")" in movieMetamodel) {
            "expected throwing value methods for the contained query columns:\n$movieMetamodel"
        }
    }

    @Test
    fun `a nullable query column renders a nullable value type`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.Entity
            import st.orm.PK
            import st.orm.QueryColumn

            @QueryColumn(field = "titleFolded", type = String::class, nullable = true)
            data class Movie(@PK val id: Int = 0, val title: String) : Entity<Int>
            """.trimIndent(),
        )
        val movieInterface = compilation.generatedSource("Movie_.kt")
        assertTrue("val titleFolded: AbstractMetamodel<Movie, String, String?>" in movieInterface) {
            "a nullable query column carries a nullable value type:\n$movieInterface"
        }
        val movieMetamodel = compilation.generatedSource("Movie\$Metamodel.kt")
        assertTrue("override fun getValue(record: T): String? = throw" in movieMetamodel) {
            "a nullable query column carries a nullable value type:\n$movieMetamodel"
        }
    }

    @Test
    fun `a keyword-named query column is escaped`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.Entity
            import st.orm.PK
            import st.orm.QueryColumn

            @QueryColumn(field = "object", type = String::class)
            data class Movie(@PK val id: Int = 0, val title: String) : Entity<Int>
            """.trimIndent(),
        )
        val movieMetamodel = compilation.generatedSource("Movie\$Metamodel.kt")
        assertTrue("this.`object` = object : AbstractMetamodel<T, String, String>" in movieMetamodel) {
            "expected the keyword-named query column backticked:\n$movieMetamodel"
        }
        assertTrue("fieldBase + \"object\"" in movieMetamodel) { "the field string literal keeps the raw name:\n$movieMetamodel" }
    }

    @Test
    fun `a duplicate query column field fails compilation`() {
        val messages = compileExpectingError(
            """
            package com.example

            import st.orm.Entity
            import st.orm.PK
            import st.orm.QueryColumn

            @QueryColumn(field = "titleFolded", type = String::class)
            @QueryColumn(field = "titleFolded", type = String::class)
            data class Movie(@PK val id: Int = 0, val title: String) : Entity<Int>
            """.trimIndent(),
        )
        assertTrue("Query column field 'titleFolded' is declared more than once on Movie." in messages) { messages }
    }

    @Test
    fun `a query column field named like a component fails compilation`() {
        val messages = compileExpectingError(
            """
            package com.example

            import st.orm.Entity
            import st.orm.PK
            import st.orm.QueryColumn

            @QueryColumn(field = "title", type = String::class)
            data class Movie(@PK val id: Int = 0, val title: String) : Entity<Int>
            """.trimIndent(),
        )
        assertTrue("Query column field 'title' on Movie has the name of a component." in messages) { messages }
    }

    @Test
    fun `an empty query column field fails compilation`() {
        val messages = compileExpectingError(
            """
            package com.example

            import st.orm.Entity
            import st.orm.PK
            import st.orm.QueryColumn

            @QueryColumn(field = "", type = String::class)
            data class Movie(@PK val id: Int = 0, val title: String) : Entity<Int>
            """.trimIndent(),
        )
        assertTrue("Query column on Movie declares an empty field." in messages) { messages }
    }

    @Test
    fun `ignores plain data class without annotation`() {
        val compilation = compile(
            """
            package com.example

            data class CityStats(val name: String, val inhabitants: Int)
            """.trimIndent(),
        )
        val generated = compilation.generatedFileNames()
        assertTrue(generated.isEmpty()) {
            "a plain data class without @GenerateMetamodel should not get generated files, generated: $generated"
        }
    }

    @Test
    fun `a unique foreign key is a key`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.Entity
            import st.orm.FK
            import st.orm.PK
            import st.orm.UK

            data class Country(@PK val id: Int = 0, val name: String) : Entity<Int>

            data class Capital(
                @PK val id: Int = 0,
                @UK @FK val country: Country,
                @FK val region: Country,
                @Suppress("storm.nullable-unique-key") @UK @FK val former: Country?,
            ) : Entity<Int>
            """.trimIndent(),
        )
        val metamodelInterface = compilation.generatedSource("Capital_.kt")
        assertTrue("val country: `Country\$Metamodel`.Unique<Capital>" in metamodelInterface) {
            "a unique foreign key reads as the key variant:\n$metamodelInterface"
        }
        assertTrue("val region: `Country\$Metamodel`<Capital>" in metamodelInterface) {
            "a foreign key that is not unique is not a key:\n$metamodelInterface"
        }
        assertTrue("val former: `Country\$NullableMetamodel`.Unique<Capital>" in metamodelInterface) {
            "a nullable unique foreign key reads as the key variant of the nullable chain:\n$metamodelInterface"
        }
        val countryMetamodel = compilation.generatedSource("Country\$Metamodel.kt")
        assertTrue("class Unique<T : st.orm.Data>(" in countryMetamodel) {
            "the metamodel of an entity carries its key variant:\n$countryMetamodel"
        }
    }

    @Test
    fun `a nullable unique foreign key warns`() {
        val messages = compileForMessages(
            """
            package com.example

            import st.orm.Entity
            import st.orm.FK
            import st.orm.PK
            import st.orm.UK

            data class Country(@PK val id: Int = 0, val name: String) : Entity<Int>

            data class Capital(@PK val id: Int = 0, @UK @FK val country: Country?) : Entity<Int>
            """,
        )
        assertTrue("Unique key field 'country' is nullable" in messages) { messages }
    }

    @Test
    fun `a unique foreign key of a sealed entity is a key`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.Discriminator
            import st.orm.Entity
            import st.orm.FK
            import st.orm.PK
            import st.orm.UK

            data class Pet(@PK val id: Int, val name: String) : Entity<Int>

            @Discriminator
            sealed interface Treatment : Entity<Int> {
                val id: Int
                val pet: Pet
            }

            data class Checkup(@PK override val id: Int, @UK @FK override val pet: Pet, val notes: String) : Treatment
            """.trimIndent(),
        )
        val metamodelInterface = compilation.generatedSource("Treatment_.kt")
        assertTrue("val pet: `Pet\$Metamodel`.Unique<Treatment>" in metamodelInterface) {
            "a unique foreign key of the subtypes reads as the key variant:\n$metamodelInterface"
        }
    }

    @Test
    fun `a nullable unique key warns`() {
        val messages = compileForMessages(
            """
            package com.example

            import st.orm.Entity
            import st.orm.PK
            import st.orm.UK

            data class Account(@PK val id: Int = 0, @UK val email: String?) : Entity<Int>
            """,
        )
        assertTrue("Unique key field 'email' is nullable" in messages) { messages }
    }

    @Test
    fun `a nullable unique key does not warn where the property suppresses it`() {
        val messages = compileForMessages(
            """
            package com.example

            import st.orm.Entity
            import st.orm.PK
            import st.orm.UK

            data class Account(
                @PK val id: Int = 0,
                @Suppress("storm.nullable-unique-key") @UK val email: String?,
            ) : Entity<Int>
            """,
        )
        assertTrue("Unique key field" !in messages) { messages }
    }

    @Test
    fun `a nullable unique key does not warn where the class suppresses it`() {
        val messages = compileForMessages(
            """
            package com.example

            import st.orm.Entity
            import st.orm.PK
            import st.orm.UK

            @Suppress("storm.nullable-unique-key")
            data class Account(@PK val id: Int = 0, @UK val email: String?) : Entity<Int>
            """,
        )
        assertTrue("Unique key field" !in messages) { messages }
    }

    @Test
    fun `a converted data class property is a column`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.Convert
            import st.orm.Converter
            import st.orm.GenerateMetamodel

            @GenerateMetamodel
            data class Owner(val name: String, @Convert(converter = StreetConverter::class) val street: Street)

            data class Street(val value: String)

            class StreetConverter : Converter<String, Street> {
                override fun toDatabase(value: Street?): String? = value?.value
                override fun fromDatabase(dbValue: String?): Street? = dbValue?.let { Street(it) }
            }
            """.trimIndent(),
        )
        val metamodel = compilation.generatedSource("Owner\$Metamodel.kt")
        assertTrue("<T, Street, Street>" in metamodel) {
            "a converted property is a column of its declared type:\n$metamodel"
        }
        assertTrue("Street\$Metamodel.kt" !in compilation.generatedFileNames()) {
            "a converted data class gets no metamodel of its own: ${compilation.generatedFileNames()}"
        }
    }

    @Test
    fun `a converted property with conversion disabled stays an inline record`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.Convert
            import st.orm.GenerateMetamodel

            @GenerateMetamodel
            data class Owner(val name: String, @Convert(disableConversion = true) val address: Address)

            data class Address(val street: String, val city: String)
            """.trimIndent(),
        )
        val metamodel = compilation.generatedSource("Owner\$Metamodel.kt")
        assertTrue("`Address\$Metamodel`<T>" in metamodel) {
            "disabled conversion leaves the data class inline:\n$metamodel"
        }
    }

    @Test
    fun `a property of a default converted type is a column`() {
        val compilation = compile(
            """
            package com.example

            import java.math.BigDecimal
            import st.orm.Convert
            import st.orm.Converter
            import st.orm.DefaultConverter
            import st.orm.GenerateMetamodel

            @GenerateMetamodel
            data class Product(val name: String, val price: Money, @Convert(disableConversion = true) val listPrice: Money)

            data class Money(val amount: BigDecimal)

            @DefaultConverter
            class MoneyConverter : Converter<BigDecimal, Money> {
                override fun toDatabase(value: Money?): BigDecimal? = value?.amount
                override fun fromDatabase(dbValue: BigDecimal?): Money? = dbValue?.let { Money(it) }
            }
            """.trimIndent(),
        )
        val metamodel = compilation.generatedSource("Product\$Metamodel.kt")
        assertTrue(Regex("val price: Abstract\\w*Metamodel<T, Money, Money>").containsMatchIn(metamodel)) {
            "a property of a default-converted type is a column:\n$metamodel"
        }
        assertTrue("val listPrice: `Money\$Metamodel`<T>" in metamodel) {
            "disabled conversion keeps the data class inline:\n$metamodel"
        }
    }

    @Test
    fun `nested entities get metamodels named after their enclosing classes`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.Entity
            import st.orm.FK
            import st.orm.Metamodel
            import st.orm.Navigable
            import st.orm.PK
            import st.orm.Ref

            class Clinic {
                data class Owner(@PK val id: Int, val name: String) : Entity<Int>

                data class Vet(@PK val id: Int, val name: String) : Entity<Int>

                data class Pet(@PK val id: Int, val name: String, @FK val owner: Owner, @FK val vet: Ref<Vet>?) : Entity<Int>
            }

            val ownerName: Metamodel<Clinic.Pet, String> = Clinic_.Pet_.owner.name
            val vetName: Navigable<Clinic.Pet, String> = Clinic_.Pet_.vet.name
            """.trimIndent(),
        )
        val generated = compilation.generatedFileNames()
        for (name in listOf(
            "Clinic_.kt",
            "Clinic\$Pet\$Metamodel.kt",
            "Clinic\$Pet\$NullableMetamodel.kt",
            "Clinic\$Pet\$Instantiator.kt",
            "Clinic\$Owner\$Metamodel.kt",
            "Clinic\$Vet\$RefMetamodel.kt",
            "Clinic\$Vet\$NavigableMetamodel.kt",
        )) {
            assertTrue(name in generated) { "expected $name, generated: $generated" }
        }
        assertFalse("Clinic_Pet_.kt" in generated) { "the nested metamodel is declared in Clinic_, generated: $generated" }
        val metamodelInterface = compilation.generatedSource("Clinic_.kt")
        assertTrue("    interface Pet_ : Metamodel<com.example.Clinic.Pet, com.example.Clinic.Pet>" in metamodelInterface) {
            "the nested metamodel mirrors the nesting and names its type qualified:\n$metamodelInterface"
        }
        assertTrue("val owner: `Clinic\$Owner\$Metamodel`<com.example.Clinic.Pet>" in metamodelInterface) { metamodelInterface }
        assertTrue("val vet: `Clinic\$Vet\$RefMetamodel`<com.example.Clinic.Pet, st.orm.Ref<com.example.Clinic.Vet>" in metamodelInterface) { metamodelInterface }
        val instantiator = compilation.generatedSource("Clinic\$Pet\$Instantiator.kt")
        assertTrue("st.orm.mapping.Instantiator<Clinic.Pet>" in instantiator) { instantiator }
        val services = compilation.workingDir.walkTopDown().filter { it.isFile }
        assertTrue(services.any { it.name == "st.orm.mapping.Instantiator" && "com.example.Clinic\$Pet\$Instantiator" in it.readText() }) {
            "expected the nested instantiator registered as a service"
        }
    }

    @Test
    fun `nested entities in another package are referenced by their qualified generated names`() {
        val compilation = compilation(
            SourceFile.kotlin(
                "Clinic.kt",
                """
                package com.example.clinic

                import st.orm.Entity
                import st.orm.PK

                class Clinic {
                    data class Owner(@PK val id: Int, val name: String) : Entity<Int>
                }
                """.trimIndent(),
            ),
            SourceFile.kotlin(
                "Pet.kt",
                """
                package com.example

                import com.example.clinic.Clinic
                import st.orm.Entity
                import st.orm.FK
                import st.orm.PK

                data class Pet(@PK val id: Int, @FK val owner: Clinic.Owner) : Entity<Int>
                """.trimIndent(),
            ),
        )
        val result = compilation.compile()
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val metamodelInterface = compilation.generatedSource("Pet_.kt")
        assertTrue("val owner: com.example.clinic.`Clinic\$Owner\$Metamodel`<Pet>" in metamodelInterface) { metamodelInterface }
    }

    @Test
    fun `nested classes with the same simple name in different enclosing classes do not clash`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.Entity
            import st.orm.PK

            class Clinic {
                data class Pet(@PK val id: Int, val name: String) : Entity<Int>
            }

            class Shelter {
                data class Pet(@PK val id: Int, val name: String) : Entity<Int>
            }
            """.trimIndent(),
        )
        val generated = compilation.generatedFileNames()
        assertTrue("Clinic\$Pet\$Metamodel.kt" in generated) { "generated: $generated" }
        assertTrue("Shelter\$Pet\$Metamodel.kt" in generated) { "generated: $generated" }
        assertTrue("Clinic\$Pet\$Instantiator.kt" in generated) { "generated: $generated" }
        assertTrue("Shelter\$Pet\$Instantiator.kt" in generated) { "generated: $generated" }
    }

    @Test
    fun `classes generated code cannot reach get no metamodel`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.Entity
            import st.orm.PK

            class Clinic {
                private data class Hidden(@PK val id: Int) : Entity<Int>

                private class Private {
                    data class Inner(@PK val id: Int) : Entity<Int>
                }

                data class Visible(@PK val id: Int) : Entity<Int>
            }
            """.trimIndent(),
        )
        val generated = compilation.generatedFileNames()
        assertTrue("Clinic\$Visible\$Metamodel.kt" in generated) { "generated: $generated" }
        assertFalse(generated.any { "Hidden" in it }) { "a private class gets no metamodel, generated: $generated" }
        assertFalse(generated.any { "Inner" in it }) {
            "a class nested in a private class gets no metamodel, generated: $generated"
        }
        val container = compilation.generatedSource("Clinic_.kt")
        assertTrue("interface Visible_" in container) { container }
        assertFalse("Hidden_" in container || "Private_" in container || "Inner_" in container) { container }
    }

    @Test
    fun `sealed interface with nested data class subtypes`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.Discriminator
            import st.orm.Entity
            import st.orm.Metamodel
            import st.orm.PK

            @Discriminator
            sealed interface Pet : Entity<Int> {
                val id: Int
                val name: String

                data class Cat(@PK override val id: Int, override val name: String, val indoor: Boolean) : Pet

                data class Dog(@PK override val id: Int, override val name: String, val weight: Int) : Pet
            }

            val petName: Metamodel<Pet, String> = Pet_.name
            val indoor: Metamodel<Pet.Cat, Boolean> = Pet_.Cat_.indoor
            """.trimIndent(),
        )
        val generated = compilation.generatedFileNames()
        for (name in listOf("Pet_.kt", "Pet\$Metamodel.kt", "Pet\$Cat\$Metamodel.kt", "Pet\$Dog\$Instantiator.kt")) {
            assertTrue(name in generated) { "expected $name, generated: $generated" }
        }
        assertFalse("Pet_Cat_.kt" in generated) { "the subtype metamodels are declared in Pet_, generated: $generated" }
        val metamodelInterface = compilation.generatedSource("Pet_.kt")
        assertTrue("    interface Cat_ : Metamodel<com.example.Pet.Cat, com.example.Pet.Cat>" in metamodelInterface) {
            metamodelInterface
        }
        assertTrue("    interface Dog_ : Metamodel<com.example.Pet.Dog, com.example.Pet.Dog>" in metamodelInterface) {
            metamodelInterface
        }
    }

    @Test
    fun `a plain class holding nested entities gets a container metamodel`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.Entity
            import st.orm.Metamodel
            import st.orm.PK

            class Clinic {
                data class Owner(@PK val id: Int, val name: String) : Entity<Int>
            }

            val ownerName: Metamodel<Clinic.Owner, String> = Clinic_.Owner_.name
            """.trimIndent(),
        )
        val container = compilation.generatedSource("Clinic_.kt")
        assertTrue(" * Metamodels of the types nested in Clinic.\n" in container) { container }
        assertTrue("interface Clinic_ {\n    /**" in container) {
            "a class without a metamodel of its own gets a container without supertypes:\n$container"
        }
        assertFalse("companion object : AbstractMetamodel<Clinic," in container) { container }
    }

    @Test
    fun `metamodels nest as deep as their types`() {
        val compilation = compile(
            """
            package com.example

            import st.orm.Entity
            import st.orm.Metamodel
            import st.orm.PK

            class A {
                data class B(@PK val id: Int, val label: String) : Entity<Int> {
                    data class C(@PK val id: Int, val name: String, val b: B) : Entity<Int>
                }
            }

            val label: Metamodel<A.B, String> = A_.B_.label
            val name: Metamodel<A.B.C, String> = A_.B_.C_.name
            val parentLabel: Metamodel<A.B.C, String> = A_.B_.C_.b.label
            """.trimIndent(),
        )
        val generated = compilation.generatedFileNames()
        for (name in listOf("A_.kt", "A\$B\$Metamodel.kt", "A\$B\$C\$Metamodel.kt", "A\$B\$C\$Instantiator.kt")) {
            assertTrue(name in generated) { "expected $name, generated: $generated" }
        }
        val metamodelInterface = compilation.generatedSource("A_.kt")
        assertTrue("\n        interface C_ : Metamodel<com.example.A.B.C, com.example.A.B.C>" in metamodelInterface) {
            metamodelInterface
        }
        assertTrue("val b: `A\$B\$Metamodel`<com.example.A.B.C>" in metamodelInterface) { metamodelInterface }
    }

    @Test
    fun `type index lists nested classes by binary name`() {
        val compilation = compilation(
            """
            package com.example

            import st.orm.Entity
            import st.orm.PK

            class Clinic {
                data class Pet(@PK val id: Int, val name: String) : Entity<Int>

                private data class Hidden(@PK val id: Int) : Entity<Int>
            }

            private data class FileLocal(@PK val id: Int) : Entity<Int>
            """.trimIndent(),
        )
        compilation.symbolProcessorProviders.add(TypeIndexProcessorProvider())
        val result = compilation.compile()
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val index = compilation.kspSourcesDir.walkTopDown().first { it.isFile && it.name == "st.orm.Data.idx" }.readText()
        assertTrue("com.example.Clinic\$Pet" in index.lines()) { "expected the binary name of the nested entity:\n$index" }
        assertTrue("com.example.Clinic\$Hidden" in index.lines()) { "a private nested class is listed:\n$index" }
        assertTrue("com.example.FileLocal" in index.lines()) { "a private top-level class is listed:\n$index" }
    }

    // Projections that name their source.

    private val clinic = """
        package fixtures

        import st.orm.*

        data class City(@PK val id: Int, val name: String) : Entity<Int>
        data class Address(val street: String, @FK val city: City)
        data class Owner(@PK val id: Int, val name: String, val address: Address) : Entity<Int>
        data class PetType(@PK val id: Int, val name: String) : Entity<Int>
        data class Pet(
            @PK val id: Int, val name: String, @FK val type: Ref<PetType>, @FK val owner: Owner?, @Json val tags: List<String>,
        ) : Entity<Int>
        data class Transfer(@PK val id: Int, @FK val seller: Ref<Owner>, @FK val buyer: Ref<Owner>) : Entity<Int>

        @ProjectionOf(Pet::class)
        data class PetName(@PK val id: Int, val name: String) : Projection<Int>
        @ProjectionOf(Transfer::class)
        data class TransferView(@PK val id: Int) : Projection<Int>
    """.trimIndent()

    private fun assertClinicError(projections: String, vararg expected: String): String {
        val messages = compileExpectingError("$clinic\n$projections")
        expected.forEach { assertTrue(it in messages, "Expected '$it' in: $messages") }
        return messages
    }

    @Test
    fun `a list of a projection has no path`() {
        val compilation = compile(
            clinic + """

            @ProjectionOf(Pet::class)
            data class PetView(@PK val id: Int, @FK val type: PetType, val tags: List<String>) : Projection<Int>
            @ProjectionOf(Owner::class)
            data class OwnerView(@PK val id: Int, val name: String, val pets: List<PetView>) : Projection<Int>
            @ProjectionOf(City::class)
            data class CityView(@PK val id: Int, val owners: List<OwnerView>) : Projection<Int>
            @ProjectionOf(Pet::class) data class PetData(val name: String) : Data
            @ProjectionOf(Owner::class)
            data class OwnerData(@PK val id: Int, val name: String, val pets: List<PetData>) : Data
            """.trimIndent(),
        )
        assertTrue("val name" in compilation.generatedSource("OwnerView_.kt"))
        assertFalse("val pets" in compilation.generatedSource("OwnerView_.kt"))
        assertFalse("pets" in compilation.generatedSource("OwnerView\$Metamodel.kt"))
        assertTrue("val tags" in compilation.generatedSource("PetView_.kt"))
        assertFalse("val owners" in compilation.generatedSource("CityView_.kt"))
        assertTrue("val name" in compilation.generatedSource("OwnerData_.kt"))
        assertFalse("val pets" in compilation.generatedSource("OwnerData_.kt"))
    }

    /** An entity, and a projection that maps a table or a query by itself, bring the foreign key of the list themselves. */
    @Test
    fun `a list holds entities and projections without a source`() {
        val compilation = compile(
            clinic + """

            @ProjectionQuery("SELECT id, owner_id FROM pet WHERE id > 5")
            data class LatePet(@PK val id: Int, @FK val owner: Ref<Owner>) : Projection<Int>
            @ProjectionOf(Owner::class)
            data class OwnerWithPets(@PK val id: Int, val pets: List<Pet>, @Projected(through = LatePet::class, joined = true) val latePets: List<LatePet>) : Projection<Int>
            @ProjectionOf(City::class)
            data class CityWithOwners(@PK val id: Int, val owners: List<OwnerWithPets>, val all: List<Owner>) : Projection<Int>
            @ProjectionOf(Pet::class)
            data class PetView(@PK val id: Int, @FK val owner: Ref<OwnerView>?) : Projection<Int>
            @ProjectionOf(Owner::class)
            data class OwnerView(@PK val id: Int, val pets: List<PetView>) : Projection<Int>
            """.trimIndent(),
        )
        assertTrue("val id" in compilation.generatedSource("OwnerWithPets_.kt"))
        assertFalse("ets" in compilation.generatedSource("OwnerWithPets\$Metamodel.kt").replace("OwnerWithPets", ""))
        assertFalse("val owners" in compilation.generatedSource("CityWithOwners_.kt"))
    }

    /** A transfer refers to two owners. A list follows the key it names, and holds the transfers or the other owner. */
    private val paths = clinic + """

        data class Money(val cents: Int)
        class MoneyConverter : Converter<Int, Money> {
            override fun toDatabase(value: Money?): Int? = value?.cents
            override fun fromDatabase(dbValue: Int?): Money? = dbValue?.let { Money(it) }
        }
        data class Chip(@PK val id: Int, @UK val code: String, @FK val pet: Pet) : Entity<Int>
        data class Visit(
            @PK val id: Int, @FK val pet: Ref<Pet>, @FK val chip: Ref<Chip>, @Convert(converter = MoneyConverter::class) val fee: Money,
        ) : Entity<Int>
    """.trimIndent()

    /** A property of a projection has the type, the key and the converter of the one its path leads to. */
    @Test
    fun `a property reads the one its path leads to`() {
        val compilation = compile(
            paths + """

            @ProjectionOf(Pet::class)
            data class PetSummary(
                @Projected("id") val petId: Int,
                @Projected("name") val petName: String,
                @Projected("owner.name") val ownerName: String?,
                @Projected("owner.id") val ownerId: Int?,
                @Projected("owner.address.city.name") val cityName: String?,
                @Projected("owner.address.city") val city: City?,
                @Projected("owner") val keeper: Ref<Owner>?,
                @Projected("tags") val labels: List<String>,
            ) : Projection<Int>
            @ProjectionOf(Visit::class)
            data class VisitSummary(
                val id: Int,
                @Projected("pet.name") val petName: String,
                @Projected("pet.id") val petId: Int,
                @Projected("pet.tags") val labels: List<String>,
                @Projected("chip.code") val chipCode: String,
                @Projected("fee") val price: Money,
                @Projected("pet") val animal: PetSummary,
            ) : Projection<Int>
            @ProjectionOf(Chip::class)
            data class ChipLabel(@PK @Projected("id") val number: Int, @Projected("code") val label: String) : Projection<Int>
            @ProjectionOf(Pet::class)
            data class PetKeys(val id: Int, val owner: Ref<Owner>?) : Projection<Int>
            data class Stay(@PK val id: Int, @FK val pet: Ref<PetKeys>) : Entity<Int>
            @ProjectionOf(Stay::class)
            data class StayKeys(val id: Int, @Projected("pet.id") val petId: Int, @Projected("pet.owner") val keeper: Ref<Owner>?) : Projection<Int>
            @ProjectionOf(Owner::class)
            data class Sales(val id: Int, @Projected("seller", through = Data::class) val sales: List<Transfer>) : Projection<Int>
            @ProjectionOf(City::class)
            data class CityPets(val id: Int, @Projected("owner.address.city") val pets: List<PetName>) : Projection<Int>
            """.trimIndent(),
        )
        assertEquals(compilation.declaration("Pet", "id"), compilation.declaration("PetSummary", "petId"))
        assertEquals(compilation.declaration("Pet", "tags"), compilation.declaration("PetSummary", "labels"))
        assertEquals(compilation.declaration("Pet", "tags"), compilation.declaration("VisitSummary", "labels"))
        assertEquals(compilation.declaration("Visit", "fee"), compilation.declaration("VisitSummary", "price"))
        assertEquals(compilation.declaration("Chip", "code"), compilation.declaration("ChipLabel", "label"))
        // A key of another row identifies no row of the projection.
        assertEquals(compilation.declaration("Pet", "name"), compilation.declaration("VisitSummary", "petId").replace("Int", "String"))
        assertEquals(compilation.declaration("Pet", "name"), compilation.declaration("VisitSummary", "chipCode"))
        assertFalse("val pets" in compilation.generatedSource("CityPets_.kt"))
    }

    /** Returns the declared type of a property of a generated metamodel, without the class that declares the property. */
    private fun KotlinCompilation.declaration(type: String, property: String): String = generatedSource("${type}_.kt").lines()
        .first { "val $property:" in it }
        .substringAfter("val $property:").substringBefore('=')
        .replace("<$type,", "<")

    @Test
    fun `a path that does not fit the property is rejected`() {
        val messages = assertClinicError(
            """
            sealed interface Animal : Entity<Int>
            data class Cat(@PK val id: Int, val name: String) : Animal
            data class Adoption(@PK val id: Int, @FK val animal: Animal) : Entity<Int>
            @ProjectionOf(Owner::class)
            data class OwnerPets(val id: Int, @Projected("name") val title: String, val pets: List<PetName>) : Projection<Int>
            data class Stay(@PK val id: Int, @FK val owner: Ref<OwnerPets>, @FK val pet: Ref<Pet>) : Entity<Int>
            data class Tag(val value: String)
            class TagConverter : Converter<String, Tag> {
                override fun toDatabase(value: Tag?): String? = value?.value
                override fun fromDatabase(dbValue: String?): Tag? = dbValue?.let { Tag(it) }
            }
            data class Meter(@PK val id: Int, val amount: Int, @Convert(converter = TagConverter::class) val tag: Tag) : Entity<Int>
            @ProjectionOf(Meter::class)
            data class MeterView(
                @Projected("tag.value") val tag: String, @Projected("") val empty: String, @PK @Projected("amount") val key: Int,
            ) : Data
            @ProjectionOf(Pet::class)
            data class UniqueName(
                @UK @Projected("owner.name") val ownerName: String?, @UK @Projected("owner.id") val ownerId: Int?,
                @UK @Projected("name") val title: String,
            ) : Data
            data class SeatKey(val row: Int, val place: Int)
            data class Seat(@PK val id: SeatKey, val label: String) : Entity<SeatKey>
            data class SeatNote(@PK @FK val seat: Seat, val text: String) : Entity<Seat>
            @ProjectionOf(SeatNote::class)
            data class UniqueSeat(
                @UK @Projected("seat.id") val seatId: SeatKey, @UK @Projected("seat.id.row") val row: Int,
                @UK @Projected("seat.label") val label: String,
            ) : Data
            @ProjectionOf(Pet::class)
            data class Wrong(
                @Projected("owner.nme") val misspelled: String,
                @Projected("name.first") val beyond: String,
                @Projected("tags.size") val size: Int,
                @Projected("owner.name") val notNullable: String,
                @PK @Projected("owner.id") val otherKey: Int,
                @FK @Projected("name") val noKey: Owner,
                @Projected("owner") val otherTarget: City?,
                @DbColumn("n") @Projected("name") val column: String,
                @Projected("owner.address") val otherRecord: City?,
                @Projected val nothing: String,
            ) : Data
            @ProjectionOf(Adoption::class) data class Sealed(val id: Int, @Projected("animal.name") val name: String) : Projection<Int>
            @ProjectionOf(Stay::class)
            data class StayView(val id: Int, @Projected("owner.pets") val list: Int, @Projected("owner.title") val mapped: String) : Projection<Int>
            data class NoProjection(@PK val id: Int, @Projected("name") val title: String) : Entity<Int>
            data class Details(@Projected("name") val title: String)
            data class Inlining(@PK val id: Int, @Inline val details: Details) : Entity<Int>
            @ProjectionOf(Pet::class) data class PetTitle(@PK val id: Int, @Projected("name") val title: String) : Projection<Int>
            data class Holder(@PK val id: Int, @FK val pet: PetTitle) : Entity<Int>
            @ProjectionOf(Stay::class) data class StayTitle(@PK val id: Int, @FK val pet: PetTitle) : Projection<Int>
            data class HolderOfHolder(@PK val id: Int, @FK val stay: StayTitle) : Entity<Int>
            @ProjectionOf(City::class) data class CityPets(@PK val id: Int, @Projected("owner.address.city") val pets: List<Pet>) : Projection<Int>
            data class HolderOfList(@PK val id: Int, @FK val city: CityPets) : Entity<Int>
            data class Filled(@FK val pet: PetTitle, val score: Int) : Data
            @ProjectionOf(City::class)
            data class Lists(
                @PK val id: Int, @Projected("owner") val pets: List<PetName>, @Projected("name") val owners: List<Owner>,
                @Projected("owner.street") val others: List<PetName>,
            ) : Projection<Int>
            @QueryColumn(field = "nameFolded", type = String::class)
            data class Folded(@PK val id: Int, val name: String, @FK val owner: Owner) : Entity<Int>
            @QueryColumn(field = "nameFolded", type = String::class)
            @QueryColumn(field = "nameUpper", type = String::class)
            @ProjectionOf(Folded::class)
            data class FoldedLine(@PK val id: Int, @Projected("owner.name") val ownerName: String) : Projection<Int>
            @QueryColumn(field = "nameLower", type = String::class)
            @ProjectionOf(Folded::class)
            data class FoldedName(@PK val id: Int, val name: String) : Projection<Int>
            """.trimIndent(),
            "Wrong.misspelled follows the path 'owner.nme' from Pet, but Owner has no component 'nme'.",
            "Wrong.beyond follows the path 'name.first' from Pet, but 'name' is one column, which has no components.",
            "Wrong.size follows the path 'tags.size' from Pet, but 'tags' is one column, which has no components.",
            "Wrong.notNullable is not nullable, but Pet.owner on its path is. Declare it nullable.",
            "Wrong.otherKey is marked as @PK, but Pet.owner.id is not the primary key of Pet. Remove @PK.",
            "Wrong.noKey is marked as @FK, but Pet.name is no foreign key. Remove @FK.",
            "Wrong.otherTarget refers to City, but the foreign key Pet.owner refers to Owner.",
            "Wrong.column takes its column from Pet.name. Remove the column name.",
            "Wrong.otherRecord has type City, but Pet.owner.address has type Address.",
            "Wrong.nothing has a @Projected that names no path and no type to go through, and joins nothing. Remove @Projected.",
            "Sealed.name follows the path 'animal.name' from Adoption, but Animal is a sealed type, whose components differ per row. End the " +
                "path at the foreign key to it.",
            "StayView.list follows the path 'owner.pets' from Stay, but 'pets' is a list of OwnerPets, which holds rows of another table.",
            "StayView.mapped follows the path 'owner.title' from Stay, but OwnerPets maps 'title' by path itself. Refer to Owner in place of OwnerPets.",
            "NoProjection.title is not a component of a projection with @ProjectionOf, so @Projected does not apply to it. Remove @Projected.",
            "Details.title is not a component of a projection with @ProjectionOf, so @Projected does not apply to it. Remove @Projected.",
            "Holder.pet refers to PetTitle, which maps a component by path from Pet. Such a projection is part of a projection with " +
                "@ProjectionOf, and of no other type. Refer to it as Ref<PetTitle>, or to Pet.",
            "Lists.pets follows the path 'owner' from Pet, which refers to Owner. The path of a list ends at a foreign key to City.",
            "Lists.owners follows the path 'name' from Owner, which is no foreign key. The path of a list ends at a foreign key to City.",
            "Lists.others follows the path 'owner.street' from Pet, but Owner has no component 'street'.",
            "MeterView.tag follows the path 'tag.value' from Meter, but 'tag' is one column, which has no components.",
            "MeterView.empty has a @Projected that names no path and no type to go through, and joins nothing. Remove @Projected.",
            "MeterView.key is marked as @PK, but Meter.amount is not the primary key of Meter. Remove @PK.",
            "HolderOfHolder.stay refers to StayTitle, which maps a component by path from Stay.",
            "HolderOfList.city refers to CityPets, which has a list.",
            "FoldedLine maps a component by path, so its query column 'nameUpper' is one of Folded. Declare it on Folded.",
            "UniqueName.ownerName is marked as @UK, but Pet.owner.name is a column of another row and no key of Pet. Remove @UK.",
            "UniqueSeat.row is marked as @UK, but SeatNote.seat.id.row is a column of another row and no key of SeatNote. Remove @UK.",
            "UniqueSeat.label is marked as @UK, but SeatNote.seat.label is a column of another row and no key of SeatNote. Remove @UK.",
        )
        // The key of the owner is the foreign key column of the pet, and the name is a column of the pet as well.
        assertFalse("UniqueName.ownerId is marked" in messages, messages)
        assertFalse("UniqueName.title is marked" in messages, messages)
        assertFalse("UniqueSeat.seatId is marked" in messages, messages)
        assertFalse("which maps a component by path from City" in messages, messages)
        // The source declares the one, and a projection that maps no property by path has query columns of its own.
        assertFalse("query column 'nameFolded'" in messages, messages)
        assertFalse("query column 'nameLower'" in messages, messages)
        // The caller fills this class.
        assertFalse("Filled.pet" in messages, messages)
    }

    @Test
    fun `a list follows the foreign key it names`() {
        val compilation = compile(
            clinic + """

            @ProjectionOf(Owner::class)
            data class Trader(
                val id: Int,
                @Projected("seller", through = Transfer::class) val sales: List<Transfer>,
                @Projected("buyer", through = Transfer::class, joined = true) val purchases: List<TransferView>,
                @Projected("seller", through = Transfer::class) val buyers: List<Owner>,
                @Projected(through = Pet::class) val pets: List<PetName>,
            ) : Projection<Int>
            data class Resident(@PK val id: Int, @Inline val address: Address, @FK val birthplace: Ref<City>) : Entity<Int>
            @ProjectionOf(City::class)
            data class CityView(
                val id: Int,
                @Projected("birthplace", through = Resident::class) val natives: List<Resident>,
                @Projected("address.city", through = Resident::class) val residents: List<Resident>,
            ) : Projection<Int>
            """.trimIndent(),
        )
        assertTrue("val id" in compilation.generatedSource("Trader_.kt"))
        assertTrue("val id" in compilation.generatedSource("CityView_.kt"))
    }

    /** A coupling table of another module can connect a list, and a class that may be a column can hold a second key. */
    @Test
    fun `a list that may be connected is left to the validation`() {
        compile(
            clinic + """

            data class Standalone(@PK val id: Int) : Projection<Int>
            data class Mover(@PK val id: Int, val address: Address, @FK val birthplace: City, @FK val pet: Pet) : Entity<Int>
            @ProjectionOf(City::class) data class Moved(@PK val id: Int, @Projected(through = Mover::class) val pets: List<Pet>) : Projection<Int>
            @ProjectionOf(Owner::class) data class Owned(@PK val id: Int, val pets: List<Standalone>) : Projection<Int>
            @ProjectionOf(City::class) data class Unconnected(@PK val id: Int, val pets: List<PetName>) : Projection<Int>
            """.trimIndent(),
        )
    }

    @Test
    fun `a projection that does not fit its entity is rejected`() {
        assertClinicError(
            """
            @ProjectionOf(Owner::class) data class Plain(val id: Int)
            @ProjectionOf(Owner::class) data class Own(@PK val id: Int) : Entity<Int>
            @ProjectionOf(Owner::class) @DbTable("o") data class Table(@PK val id: Int) : Projection<Int>
            sealed interface Animal : Entity<Int>
            data class Cat(@PK val id: Int) : Animal
            @ProjectionOf(Cat::class) data class CatView(@PK val id: Int) : Projection<Int>
            @ProjectionOf(Owner::class) data class Key(@PK val ownerId: Int) : Projection<Int>
            @ProjectionOf(Pet::class)
            data class Keys(@PK val id: Int, @FK val keeper: Owner, @FK val owner: City, val type: Int) : Projection<Int>
            """.trimIndent(),
            "@ProjectionOf must only be used on types that implement Projection or Data, and not on an entity: Plain.",
            "@ProjectionOf must only be used on types that implement Projection or Data, and not on an entity: Own.",
            "Table reads the rows of Owner, so @ProjectionOf cannot be combined with @DbTable.",
            "CatView cannot be a projection of Cat",
            "Key.ownerId is not the primary key of Owner. Name the component 'id', as Owner does.",
            "Keys.keeper takes its column from the foreign key of the same name, and Pet declares no foreign key 'keeper'.",
            "Keys.owner refers to City, but the foreign key Pet.owner refers to Owner. Use Owner, or a projection with @ProjectionOf(Owner).",
            "Keys.type has type Int, but Pet.type is a foreign key to PetType. Use PetType, Ref<PetType>, or a projection with @ProjectionOf(PetType).",
        )
    }

    /** A projection that leaves the keys to its source has the metamodel of one that repeats them. */
    @Test
    fun `the keys of the source are keys of the projection`() {
        val compilation = compilation(
            clinic + """

            data class Region(val country: String, val state: String?)
            data class Chip(
                @PK val id: Int, @UK val region: Region, @UK val code: String, @UK(nullsDistinct = false) val label: String?, @UK val note: String?,
                @UK @FK val pet: Pet, @UK @Json val codes: List<String>,
            ) : Entity<Int>
            @ProjectionOf(Chip::class)
            data class ChipMarked(
                @PK val id: Int, @UK val region: Region, @UK val code: String, @UK(nullsDistinct = false) val label: String?, @UK val note: String?,
                @UK @FK val pet: Pet, @UK val codes: List<String>,
            ) : Projection<Int>
            @ProjectionOf(Chip::class)
            data class ChipPlain(
                val id: Int, val region: Region, val code: String, val label: String?, val note: String?, val pet: Pet, val codes: List<String>,
            ) : Projection<Int>
            @ProjectionOf(Pet::class) data class PetPlain(val id: Int, val owner: Ref<OwnerPlain>?) : Projection<Int>
            @ProjectionOf(Owner::class) data class OwnerPlain(val id: Int, val pets: List<PetPlainName>) : Projection<Int>
            @ProjectionOf(Pet::class) data class PetPlainName(val name: String) : Data
            data class Scan(@PK val id: Int, @FK val chip: Chip) : Entity<Int>
            @ProjectionOf(Scan::class) data class ScanView(val id: Int) : Data
            @ProjectionOf(Chip::class) data class ChipScans(val id: Int, val note: List<ScanView>) : Projection<Int>
            """.trimIndent(),
        )
        val result = compilation.compile()
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        listOf("%s_.kt", "%s\$Metamodel.kt", "%s\$NullableMetamodel.kt").forEach { file ->
            val marked = compilation.generatedSource(file.format("ChipMarked"))
            assertEquals(marked.replace("ChipMarked", "ChipPlain"), compilation.generatedSource(file.format("ChipPlain")))
        }
        assertTrue("AbstractKeyMetamodel<ChipPlain, String" in compilation.generatedSource("ChipPlain_.kt"), compilation.generatedSource("ChipPlain_.kt"))
        // A list with the name of a unique key holds rows, which are no key of the chip.
        assertTrue("val note" !in compilation.generatedSource("ChipScans_.kt"), compilation.generatedSource("ChipScans_.kt"))
        // The class that declares a nullable key reports it: the entity and the projection that repeats the key.
        listOf("region", "note").forEach { field ->
            assertEquals(2, result.messages.split("Unique key field '$field'").size - 1, result.messages)
        }
    }

    @Test
    fun `a foreign key to a type without a primary key is rejected`() {
        assertClinicError(
            """
            @ProjectionOf(Owner::class) data class OwnerName(val name: String) : Data
            @ProjectionOf(Pet::class) data class Inlined(@PK val id: Int, @FK val owner: OwnerName?) : Projection<Int>
            @ProjectionOf(Pet::class) data class Referred(@FK val owner: Ref<OwnerName>?) : Data
            data class Reading(val temperature: Double) : Data
            data class Alarm(@PK val id: Int, @FK val reading: Reading) : Entity<Int>
            """.trimIndent(),
            "Inlined.owner is a foreign key to OwnerName, which has no primary key. Declare the key of OwnerName with @PK.",
            "Referred.owner is a foreign key to OwnerName, which has no primary key. Declare the key of OwnerName with @PK.",
            "Alarm.reading is a foreign key to Reading, which has no primary key. Declare the key of Reading with @PK.",
        )
    }

    /** A sealed type has the primary key of its subtypes. */
    @Test
    fun `a foreign key to a sealed type is accepted`() {
        val compilation = compile(
            clinic + """

            sealed interface Animal : Entity<Int>
            data class Cat(@PK val id: Int) : Animal
            sealed interface Commentable : Data
            data class Post(@PK val id: Int) : Commentable, Entity<Int>
            data class Comment(@PK val id: Int, @FK val animal: Ref<Animal>, @FK val target: Ref<Commentable>, @FK val cat: Ref<Cat>) : Entity<Int>
            """.trimIndent(),
        )
        assertTrue("val animal" in compilation.generatedSource("Comment_.kt"))
    }

    @Test
    fun `a foreign key that is nullable on the source is nullable on the projection`() {
        assertClinicError(
            """
            @ProjectionOf(Owner::class) data class OwnerName(@PK val id: Int, val name: String) : Projection<Int>
            @ProjectionOf(Pet::class) data class Inlined(@PK val id: Int, @FK val owner: OwnerName) : Projection<Int>
            @ProjectionOf(Pet::class) data class Referred(@PK val id: Int, @FK val owner: Ref<Owner>) : Projection<Int>
            """.trimIndent(),
            "Inlined.owner is not nullable, but the foreign key Pet.owner is. Declare it nullable.",
            "Referred.owner is not nullable, but the foreign key Pet.owner is. Declare it nullable.",
        )
    }

    @Test
    fun `a component declared through a type alias is typed by the type the alias stands for`() {
        val compilation = compile(
            clinic + """

            typealias Tags = List<String>
            typealias MaybeLabels = Set<String>?
            typealias Items<T> = List<T>
            typealias Name = String
            typealias Label = Name
            typealias Keeper = Owner
            typealias KeeperRef = Ref<Owner>
            data class Tagged(
                @PK val id: Int, val name: Name, val label: Label?, @Json val tags: Tags, @Json val labels: MaybeLabels,
                @Json val items: Items<Int>, @FK val keeper: Keeper, @FK val former: KeeperRef?,
            ) : Entity<Int>
            """.trimIndent(),
        )
        val metamodel = compilation.generatedSource("Tagged\$Metamodel.kt")
        assertTrue("val name: AbstractMetamodel<T, String, String>" in metamodel, metamodel)
        assertTrue("val label: AbstractMetamodel<T, String, String?>" in metamodel, metamodel)
        assertTrue("val tags: AbstractMetamodel<T, String, kotlin.collections.List<String>>" in metamodel, metamodel)
        // The alias is nullable, and so is the component.
        assertTrue("val labels: AbstractMetamodel<T, String, kotlin.collections.Set<String>?>" in metamodel, metamodel)
        assertTrue("val items: AbstractMetamodel<T, String, kotlin.collections.List<Int>>" in metamodel, metamodel)
        assertTrue("val keeper: `Owner\$Metamodel`<T>" in metamodel, metamodel)
        assertTrue("val former: `Owner\$RefMetamodel`<T, st.orm.Ref<Owner>?>" in metamodel, metamodel)
    }

    @Test
    fun `a foreign key is nullable when the type its alias stands for is`() {
        val messages = compileExpectingError(
            clinic + """

            typealias Keeper = Ref<Owner>?
            typealias Holder = Keeper
            data class Parcel(@PK val id: Int, @FK val sender: Holder) : Entity<Int>
            @ProjectionOf(Parcel::class) data class Required(@PK val id: Int, @FK val sender: Ref<Owner>) : Projection<Int>
            @ProjectionOf(Parcel::class) data class Aliased(@PK val id: Int, @FK val sender: Holder) : Projection<Int>
            """.trimIndent(),
        )
        assertTrue("Required.sender is not nullable, but the foreign key Parcel.sender is. Declare it nullable." in messages, messages)
        assertFalse("Aliased.sender is not nullable" in messages, messages)
    }

    @Test
    fun `a component that the source does not have is rejected`() {
        val messages = compileExpectingError(
            clinic + """

            data class Named(@PK val id: Int, val name: String) : Entity<Int> {
                val label: String = name
            }
            @ProjectionOf(Named::class) data class Computed(@PK val id: Int, val label: String) : Projection<Int>
            @ProjectionOf(Owner::class) data class Misspelled(@PK val id: Int, val nmae: String) : Projection<Int>
            @ProjectionOf(Owner::class) data class Extra(@PK val id: Int, @DbColumn("n") val nick: String) : Projection<Int>
            @ProjectionOf(Owner::class) data class Pets(@PK val id: Int, @Json val pets: List<PetName>) : Projection<Int>
            @ProjectionOf(Owner::class) data class Rows(@PK val id: Int, val pets: Set<PetName>) : Projection<Int>
            """.trimIndent(),
        )
        listOf("Misspelled.nmae", "Extra.nick", "Pets.pets").forEach {
            val expected = "$it is not a component of Owner. Use the name of a component of Owner, name the path it reads with @Projected, or map the column on Owner."
            assertTrue(expected in messages, "Expected '$expected' in: $messages")
        }
        assertTrue("Computed.label is not a component of Named." in messages, messages)
        assertFalse("Rows.pets is not a component" in messages, messages)
    }

    @Test
    fun `a source without a primary key or with a source of its own is rejected`() {
        assertClinicError(
            """
            data class Reading(val temperature: Double, @FK val owner: Ref<Owner>) : Data
            @ProjectionOf(Reading::class) data class Temperature(val temperature: Double) : Data
            @ProjectionOf(Reading::class) data class Keyed(@PK val temperature: Double) : Data
            @ProjectionOf(Owner::class) data class OwnerView(@PK val id: Int, val readings: List<Temperature>) : Data
            @ProjectionOf(PetName::class) data class Chained(val name: String) : Data
            """.trimIndent(),
            "Keyed.temperature is marked as @PK, but Reading has no primary key. Remove @PK.",
            "OwnerView.readings cannot be read: Reading has no primary key, which orders the elements of a list.",
            "Chained cannot be a projection of PetName, which is a projection of Pet itself. Use @ProjectionOf(Pet).",
        )
    }

    @Test
    fun `a component that differs from its entity is rejected`() {
        assertClinicError(
            """
            data class CatId(val number: Int, val breed: String)
            data class Named(
                @PK("named_id") val id: Int, @DbColumn("full_name") val name: String, @FK("home") val city: Ref<City>,
                @DbColumns(DbColumn("a"), DbColumn("b", escape = true)) val pair: CatId,
                @Convert(disableConversion = true) val address: Address,
            ) : Entity<Int>
            @ProjectionOf(Named::class) data class Renamed(
                @PK("id") val id: Int, @DbColumn(name = "name") val name: String, @FK("town") val city: Ref<City>,
                @DbColumns(DbColumn("a"), DbColumn("b")) val pair: CatId, val address: Street,
            ) : Projection<Int>
            data class Passport(@PK(generation = GenerationStrategy.NONE) @FK val owner: Ref<Owner>) : Entity<Owner>
            @ProjectionOf(Owner::class) data class Key(@PK val id: Long) : Projection<Long>
            @ProjectionOf(Owner::class) data class KeyRecord(@PK val id: CatId) : Data
            @ProjectionOf(Owner::class) data class Id(val name: String) : Projection<Long>
            @ProjectionOf(Passport::class) data class PassportView(@PK @FK val owner: Ref<Owner>) : Projection<Owner>
            data class Street(val street: String)
            @ProjectionOf(Owner::class) data class Narrowed(@PK val id: Int, val address: Street) : Projection<Int>
            """.trimIndent(),
            "Renamed.id takes its column from Named.id. Remove the column name.",
            "Renamed.name takes its column from Named.name. Remove the column name.",
            "Renamed.city takes its column from Named.city. Remove the column name.",
            "Renamed.pair takes its column from Named.pair. Remove the column name.",
            "Renamed.address has type Street, but Named.address has type Address.",
            "Key.id has type Long, but the primary key Owner.id has type Int.",
            "KeyRecord.id has type CatId, but the primary key Owner.id has type Int.",
            "Projection Key declares id type Long, but the primary key Owner.id identifies rows by Int.",
            "Projection Id declares id type Long, but the primary key Owner.id identifies rows by Int.",
            "Projection PassportView declares id type Owner, but the primary key Passport.owner identifies rows by Int.",
            "Narrowed.address has type Street, but Owner.address has type Address. " +
                "An inline record takes its columns from its own components, so both must have the same type.",
        )
    }

    @Test
    fun `a UUID in another form than its source is rejected`() {
        assertClinicError(
            """
            data class Clinic(
                @PK(generation = GenerationStrategy.NONE) @DbUuid(UuidType.BINARY) val id: java.util.UUID,
                val code: java.util.UUID, @DbUuid(UuidType.TEXT) val token: java.util.UUID,
            ) : Entity<java.util.UUID>
            data class Room(@PK val id: Int, @FK val clinic: Clinic) : Entity<Int>
            @ProjectionOf(Clinic::class) data class ClinicView(
                @PK @DbUuid(UuidType.TEXT) val id: java.util.UUID, @DbUuid(UuidType.BINARY) val code: java.util.UUID,
                @DbUuid val token: java.util.UUID,
            ) : Projection<java.util.UUID>
            @ProjectionOf(Room::class) data class RoomView(
                @PK val id: Int, @DbUuid @Projected("clinic.id") val clinicId: java.util.UUID,
            ) : Projection<Int>
            """.trimIndent(),
            "ClinicView.id stores its UUID in another form than Clinic.id. Remove @DbUuid.",
            "ClinicView.code stores its UUID in another form than Clinic.code. Remove @DbUuid.",
            "ClinicView.token stores its UUID in another form than Clinic.token. Remove @DbUuid.",
            "RoomView.clinicId stores its UUID in another form than Room.clinic.id. Remove @DbUuid.",
        )
    }

    @Test
    fun `a UUID in the form of its source is accepted`() {
        compile(
            clinic + """

            data class Clinic(
                @PK(generation = GenerationStrategy.NONE) @DbUuid(UuidType.BINARY) val id: java.util.UUID,
                @DbUuid val code: java.util.UUID, @DbUuid(UuidType.TEXT) val token: java.util.UUID, val badge: java.util.UUID,
            ) : Entity<java.util.UUID>
            @ProjectionOf(Clinic::class) data class ClinicView(
                @PK val id: java.util.UUID, val code: java.util.UUID, val token: java.util.UUID, val badge: java.util.UUID,
            ) : Projection<java.util.UUID>
            @ProjectionOf(Clinic::class) data class ClinicForms(
                @PK @DbUuid(UuidType.BINARY) val id: java.util.UUID, @DbUuid(UuidType.NATIVE) val code: java.util.UUID,
                @DbUuid(UuidType.TEXT) val token: java.util.UUID, @DbUuid val badge: java.util.UUID,
            ) : Projection<java.util.UUID>
            @ProjectionOf(Clinic::class) data class ClinicBadge(
                @PK val id: java.util.UUID, @DbUuid(UuidType.NATIVE) val badge: java.util.UUID,
            ) : Projection<java.util.UUID>
            """.trimIndent(),
        )
    }

    @Test
    fun `a list through another type has no path`() {
        val compilation = compile(
            clinic + """

            @ProjectionOf(Owner::class) data class OwnerName(val name: String) : Data
            @ProjectionOf(PetType::class)
            data class TypeView(
                @PK val id: Int,
                val name: String,
                @Projected(through = Pet::class) val owners: List<Owner>,
                @Projected(through = Pet::class, joined = true) val names: List<OwnerName>,
            ) : Projection<Int>
            """.trimIndent(),
        )
        assertTrue("val name" in compilation.generatedSource("TypeView_.kt"))
        assertFalse("val owners" in compilation.generatedSource("TypeView_.kt"))
        assertFalse("val names" in compilation.generatedSource("TypeView_.kt"))
    }

    @Test
    fun `a type that is not known is left to the validation`() {
        compile(
            clinic + """

            class Opaque : Data
            @ProjectionOf(PetType::class)
            data class ThroughOpaque(@PK val id: Int, @Projected(through = Opaque::class) val owners: List<Owner>) : Projection<Int>
            """.trimIndent(),
        )
        val messages = compileExpectingError(
            clinic + """

            @ProjectionOf(PetType::class)
            data class ThroughMissing(@PK val id: Int, @Projected(through = Missing::class) val owners: List<Owner>) : Projection<Int>
            """.trimIndent(),
        )
        assertFalse("ThroughMissing.owners" in messages, messages)
    }

    @Test
    fun `a list that cannot go through the type it names is rejected`() {
        assertClinicError(
            """
            sealed interface Animal : Entity<Int>
            data class Cat(@PK val id: Int, @FK val type: PetType, @FK val owner: Owner) : Animal
            data class Keyless(@FK val type: PetType, @FK val owner: Owner) : Data
            data class Handover(@PK val id: Int, @FK val type: PetType, @FK val from: Owner, @FK val to: Owner) : Entity<Int>
            @ProjectionOf(PetType::class) data class OnColumn(@PK val id: Int, @Projected(through = Pet::class) val name: String) : Projection<Int>
            @ProjectionOf(PetType::class)
            data class ThroughProjection(@PK val id: Int, @Projected(through = PetName::class) val owners: List<Owner>) : Projection<Int>
            @ProjectionOf(PetType::class)
            data class ThroughSubtype(@PK val id: Int, @Projected(through = Cat::class) val owners: List<Owner>) : Projection<Int>
            @ProjectionOf(PetType::class)
            data class ThroughKeyless(@PK val id: Int, @Projected(through = Keyless::class) val owners: List<Owner>) : Projection<Int>
            @ProjectionQuery("SELECT id, type_id, owner_id FROM pet")
            data class PetLink(@PK val id: Int, @FK val type: PetType, @FK val owner: Owner) : Projection<Int>
            @ProjectionOf(PetType::class)
            data class ThroughQuery(@PK val id: Int, @Projected(through = PetLink::class) val owners: List<Owner>) : Projection<Int>
            @ProjectionOf(Owner::class)
            data class Unnamed(@PK val id: Int, @Projected(through = Transfer::class) val buyers: List<Owner>) : Projection<Int>
            @ProjectionOf(Owner::class)
            data class UnknownKey(@PK val id: Int, @Projected("third", through = Transfer::class) val sales: List<Transfer>) : Projection<Int>
            @ProjectionOf(City::class)
            data class UnknownOwnerKey(@PK val id: Int, @Projected("nope", through = Owner::class) val owners: List<Owner>) : Projection<Int>
            @ProjectionOf(City::class)
            data class NoKeyToParent(@PK val id: Int, @Projected(through = Pet::class) val owners: List<Owner>) : Projection<Int>
            @ProjectionOf(PetType::class)
            data class NoKeyToElement(@PK val id: Int, @Projected(through = Pet::class) val cities: List<City>) : Projection<Int>
            @ProjectionOf(PetType::class)
            data class AmbiguousElement(@PK val id: Int, @Projected(through = Handover::class) val owners: List<Owner>) : Projection<Int>
            """.trimIndent(),
            "OnColumn.name is not a list of rows, so through and joined do not apply to it. Remove them from @Projected.",
            "ThroughProjection.owners cannot go through PetName. The type to go through is a record or data class that maps a table or a query by " +
                "itself, and not a sealed entity, one of its subtypes or a type with @ProjectionOf.",
            "ThroughSubtype.owners cannot go through Cat. The type to go through is a record or data class",
            "ThroughKeyless.owners cannot go through Keyless, which has no primary key. Declare the key of Keyless with @PK.",
            "ThroughQuery.owners cannot go through PetLink, which reads a query. Declare a list of PetLink instead, or of a projection of it.",
            "Unnamed.buyers is ambiguous: Transfer refers to Owner by more than one foreign key: Transfer.seller, Transfer.buyer. " +
                "Name the one to follow: @Projected(\"seller\", through = Transfer).",
            "UnknownKey.sales follows the path 'third' from Transfer, but Transfer has no component 'third'.",
            "UnknownOwnerKey.owners follows the path 'nope' from Owner, but Owner has no component 'nope'.",
            "NoKeyToParent.owners cannot be read: Pet declares no foreign key to City. Name the path from Pet to the foreign key with " +
                "@Projected(\"...\").",
            "NoKeyToElement.cities cannot be read: Pet declares no foreign key to City. The list holds rows of the type it goes through, or " +
                "the rows they refer to.",
            "AmbiguousElement.owners is ambiguous: Handover refers to Owner by more than one foreign key: Handover.from, Handover.to. " +
                "Declare a list of Handover instead, or of a projection of it, which holds the keys it shows.",
        )
    }

    @Test
    fun `a list that cannot be read is rejected`() {
        assertClinicError(
            """
            sealed interface Animal : Entity<Int>
            data class Cat(@PK val id: Int, @FK val owner: Ref<Owner>) : Animal
            @ProjectionOf(Owner::class) data class Sealed(@PK val id: Int, val animals: List<Animal>) : Projection<Int>
            @ProjectionOf(Owner::class) data class Subtype(@PK val id: Int, val cats: List<Cat>) : Projection<Int>
            @ProjectionOf(Owner::class) data class Column(@DbColumn("p") val pets: List<PetName>) : Projection<Int>
            @ProjectionOf(Owner::class) data class Ambiguous(@PK val id: Int, val transfers: List<TransferView>) : Projection<Int>
            @ProjectionOf(Owner::class) data class AmbiguousEntity(val id: Int, val transfers: List<Transfer>) : Data
            """.trimIndent(),
            "Sealed.animals is a list of Animal. The element of a list is an entity or a projection that is a record or data class, " +
                "and not a sealed entity or one of its subtypes.",
            "Subtype.cats is a list of Cat. The element of a list is an entity or a projection",
            "Column.pets is a list of PetName, which holds rows of Pet and has no column. Remove @DbColumn.",
            "Column declares the list Column.pets, so it must map its primary key",
            "Ambiguous.transfers is ambiguous: Transfer refers to Owner by more than one foreign key: Transfer.seller, Transfer.buyer. " +
                "Name the one to follow: @Projected(\"seller\").",
            "AmbiguousEntity.transfers is ambiguous: Transfer refers to Owner by more than one foreign key: Transfer.seller, Transfer.buyer. " +
                "Name the one to follow: @Projected(\"seller\").",
        )
    }

    @Test
    fun `a list outside a projection with a source is rejected`() {
        assertClinicError(
            """
            data class Holder(@PK val id: Int, val pets: List<Pet>) : Entity<Int>
            @ProjectionOf(Pet::class) data class PetData(val name: String) : Data
            data class Holding(@PK val id: Int, val pets: List<PetData>) : Entity<Int>
            data class Joining(@PK val id: Int, @Projected(through = Pet::class, joined = true) val pets: List<PetName>) : Entity<Int>
            data class Sourceless(@PK val id: Int, val pets: List<PetName>) : Projection<Int>
            data class Details(val text: String, val pets: List<Pet>)
            data class Inlining(@PK val id: Int, @Inline val details: Details) : Entity<Int>
            data class Node(val text: String, @Inline val next: Node?, val pets: List<Pet>)
            data class Cyclic(@PK val id: Int, @Inline val node: Node) : Entity<Int>
            """.trimIndent(),
            "Holder.pets holds rows of Pet, which only a projection with @ProjectionOf can have. " +
                "Declare a List on such a projection, or map it to a column with @Json.",
            "Holding.pets holds rows of PetData, which only a projection with @ProjectionOf can have.",
            "Joining.pets holds rows of PetName, which only a projection with @ProjectionOf can have.",
            "Sourceless.pets holds rows of PetName, which only a projection with @ProjectionOf can have.",
            "Details.pets holds rows of Pet, which only a projection with @ProjectionOf can have.",
            "Node.pets holds rows of Pet, which only a projection with @ProjectionOf can have.",
        )
    }

    @Test
    fun `rows are read as a List only`() {
        assertClinicError(
            """
            @ProjectionOf(Owner::class) data class Unique(@PK val id: Int, val pets: Set<PetName>) : Projection<Int>
            @ProjectionOf(Owner::class) data class Any(@PK val id: Int, @Projected(through = Pet::class, joined = true) val pets: Collection<PetName>) : Data
            @ProjectionOf(Owner::class) data class Keyed(@PK val id: Int, val pets: Map<Int, PetName>) : Data
            @ProjectionOf(Owner::class) data class Fixed(@PK val id: Int, val pets: Array<PetName>) : Data
            @ProjectionOf(Owner::class) data class Mutable(@PK val id: Int, val pets: MutableList<PetName>) : Data
            data class Holder(@PK val id: Int, val pets: Set<Pet>) : Entity<Int>
            """.trimIndent(),
            "Unique.pets holds rows of PetName, which are read as a List. Declare it as List<PetName>.",
            "Any.pets holds rows of PetName, which are read as a List.",
            "Keyed.pets holds rows of PetName, which are read as a List.",
            "Fixed.pets holds rows of PetName, which are read as a List.",
            "Mutable.pets holds rows of PetName, which are read as a List.",
            "Holder.pets holds rows of Pet, which only a projection with @ProjectionOf can have.",
        )
    }

    @Test
    fun `a mutable collection is rejected on an entity, a projection and an inline record`() {
        val remedy = "but a collection in a record is a value: it is replaced, not changed. Declare it as"
        assertClinicError(
            """
            typealias Names = MutableList<String>
            data class Tagged(
                @PK val id: Int, @Json val tags: MutableList<String>, @Json val labels: MutableSet<String>?,
                @Json val settings: MutableMap<String, MutableList<Int>>, @Json val aliases: MutableCollection<String?>,
                @Json val names: Names,
            ) : Entity<Int>
            data class Summary(@PK val id: Int, @Json val tags: MutableList<String>) : Projection<Int>
            @ProjectionOf(Pet::class) data class Tags(@PK val id: Int, val tags: MutableList<String>) : Data
            data class Preferences(@Json val labels: MutableSet<String>)
            data class Holder(@PK val id: Int, @Inline val preferences: Preferences) : Entity<Int>
            """.trimIndent(),
            "Tagged.tags is a MutableList, $remedy List<String>.",
            "Tagged.labels is a MutableSet, $remedy Set<String>?.",
            "Tagged.settings is a MutableMap, $remedy Map<String, MutableList<Int>>.",
            "Tagged.aliases is a MutableCollection, $remedy Collection<String?>.",
            "Tagged.names is a MutableList, $remedy List<String>.",
            "Summary.tags is a MutableList, $remedy List<String>.",
            "Tags.tags is a MutableList, $remedy List<String>.",
            "Preferences.labels is a MutableSet, $remedy Set<String>.",
        )
    }

    @Test
    fun `a mutable collection is rejected on a projection of a Java record`() {
        val result = compilation(
            SourceFile.java(
                "Account.java",
                """
                package fixtures;
                import st.orm.*;
                public record Account(@PK Integer id, @Json java.util.List<String> tags) implements Entity<Integer> {}
                """.trimIndent(),
            ),
            SourceFile.kotlin(
                "Views.kt",
                """
                package fixtures

                import st.orm.*

                @ProjectionOf(Account::class) data class AccountTags(@PK val id: Int, val tags: MutableList<String>) : Projection<Int>
                """.trimIndent(),
            ),
        ).compile()
        assertEquals(KotlinCompilation.ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        assertTrue("AccountTags.tags is a MutableList, but a collection in a record is a value" in result.messages, result.messages)
    }

    @Test
    fun `a mutable collection of rows is reported once, with the list to declare`() {
        val messages = compileExpectingError(
            clinic + """

            @ProjectionOf(Owner::class) data class Mutable(@PK val id: Int, val pets: MutableList<PetName>) : Data
            @ProjectionOf(Owner::class) data class Unique(@PK val id: Int, val pets: MutableSet<PetName>) : Data
            data class Holder(@PK val id: Int, val pets: MutableList<Pet>) : Entity<Int>
            data class Envelope<T>(@PK val id: Int, @Json val content: T) : Entity<Int>
            """.trimIndent(),
        )
        assertFalse("Envelope" in messages, messages)
        assertTrue("Mutable.pets holds rows of PetName, which are read as a List. Declare it as List<PetName>." in messages, messages)
        assertTrue("Unique.pets holds rows of PetName, which are read as a List. Declare it as List<PetName>." in messages, messages)
        assertTrue("Holder.pets holds rows of Pet, which only a projection with @ProjectionOf can have." in messages, messages)
        assertFalse("a collection in a record is a value" in messages, messages)
    }

    @Test
    fun `a list that is a column, is computed or is filled by the caller is left alone`() {
        compile(
            clinic + """

            class PetsConverter : Converter<String, List<Pet>> {
                override fun toDatabase(value: List<Pet>?): String? = null
                override fun fromDatabase(dbValue: String?): List<Pet>? = null
            }
            data class Litter(val pets: List<Pet>)
            class LitterConverter : Converter<String, Litter> {
                override fun toDatabase(value: Litter?): String? = null
                override fun fromDatabase(dbValue: String?): Litter? = null
            }
            data class Columns(
                @PK val id: Int,
                @Json val json: List<Pet>,
                @Convert(converter = PetsConverter::class) val converted: List<Pet>,
                @Convert(converter = LitterConverter::class) val litter: Litter,
                @Json val tags: Set<String>,
                @Json val named: Map<String, Pet>,
                val image: ByteArray,
            ) : Entity<Int> {
                val computed: List<Pet> get() = json + converted
            }
            @ProjectionOf(Columns::class) data class ColumnsView(@PK val id: Int, val json: List<Pet>) : Projection<Int>
            data class Filled(@FK val owner: Owner, val pets: List<Pet>) : Data
            """.trimIndent(),
        )
    }

    @Test
    fun `joined is rejected where it cannot apply`() {
        assertClinicError(
            """
            data class Plain(@PK val id: Int, @Projected(through = Pet::class, joined = true) val name: String) : Entity<Int>
            @ProjectionOf(Owner::class) data class Column(@PK val id: Int, @Projected(through = Pet::class, joined = true) @Json val pets: List<PetName>) : Projection<Int>
            @ProjectionOf(Owner::class)
            data class Twice(
                @PK val id: Int,
                @Projected(through = Pet::class, joined = true) val pets: List<PetName>,
                @Projected(through = Pet::class, joined = true) val others: List<PetName>,
            ) : Projection<Int>
            """.trimIndent(),
            "Plain.name is not a component of a projection with @ProjectionOf, so @Projected does not apply to it. Remove @Projected.",
            "Column.pets is not a list of rows, so through and joined do not apply to it.",
            "Twice.pets and Twice.others are joined to the same rows of Twice, and would multiply each other's rows.",
        )
    }

    @Test
    fun `a list that reads itself or is part of another row is rejected`() {
        assertClinicError(
            """
            @ProjectionOf(Owner::class) data class Keeper(@PK val id: Int, val pets: List<Kept>) : Projection<Int>
            @ProjectionOf(Pet::class) data class Kept(@PK val id: Int, @FK val owner: Keeper) : Projection<Int>
            @ProjectionOf(City::class) data class Town(@PK val id: Int, val owners: List<Keeper>) : Projection<Int>
            """.trimIndent(),
            "Keeper reads itself without end: Keeper.pets -> Kept.owner -> Keeper.",
            "Kept.owner refers to Keeper, which has a list.",
        )
    }
}
