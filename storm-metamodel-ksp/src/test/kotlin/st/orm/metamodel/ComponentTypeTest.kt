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

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessor
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.processing.SymbolProcessorProvider
import com.google.devtools.ksp.symbol.KSAnnotated
import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.SourceFile
import com.tschuchort.compiletesting.symbolProcessorProviders
import com.tschuchort.compiletesting.useKsp2
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.OutputStream

/** Components whose type is an alias, a reference or a type that another processor generates in the same build. */
@OptIn(ExperimentalCompilerApi::class)
class ComponentTypeTest {

    @Test
    fun `list declared by an alias with a parameter`() = assertCompiles(
        model =
        """
        data class Owner(@PK val id: Int, val name: String) : Entity<Int>
        data class Pet(@PK val id: Int, @FK val owner: Owner?) : Entity<Int>
        typealias Items<T> = List<T>
        @ProjectionOf(Owner::class) data class OwnerView(val id: Int, val pets: Items<Pet>) : Projection<Int>
        """,
    )

    @Test
    fun `key that is a reference without a foreign key annotation`() = assertCompiles(
        model =
        """
        data class Owner(@PK val id: Int, val name: String) : Entity<Int>
        data class Profile(@PK val owner: Ref<Owner>, val bio: String) : Projection<Int>
        @ProjectionOf(Profile::class) data class ProfileView(val owner: Ref<Owner>, val bio: String) : Projection<Int>
        """,
    )

    @Test
    fun `entity with a generated type that another entity refers to`() = assertCompiles(
        generated = "enum class Color { RED }",
        model =
        """
        data class Owner(@PK val id: Int, val color: Color) : Entity<Int>
        data class Pet(@PK val id: Int, @FK val owner: Owner) : Entity<Int>
        """,
    )

    @Test
    fun `alias of a nullable reference`() = assertCompiles(
        model =
        """
        data class Owner(@PK val id: Int, val name: String) : Entity<Int>
        typealias Link<T> = Ref<T>?
        data class Pet(@PK val id: Int, @FK val owner: Link<Owner>) : Entity<Int>
        """,
    )

    /** The arguments of the alias are not those of the type it stands for. */
    @Test
    fun `alias with arguments inside those of its type`() = assertCompiles(
        model =
        """
        typealias Groups<T> = Map<String, List<T>>
        data class Owner(@PK val id: Int, @Json val attributes: Groups<Int>, @Json val former: Groups<Int>?) : Entity<Int>
        val attributes: TypedMetamodel<Owner, String, Map<String, List<Int>>> = Owner_.attributes
        val former: TypedMetamodel<Owner, String, Map<String, List<Int>>?> = Owner_.former
        """,
    )

    @Test
    fun `alias of a nullable map`() = assertCompiles(
        model =
        """
        typealias OptionalPairs<A> = Map<A, A>?
        data class Owner(@PK val id: Int, @Json val attributes: OptionalPairs<String>) : Entity<Int>
        """,
    )

    @Test
    fun `path beyond a reference declared by an alias`() = assertCompiles(
        model =
        """
        data class Owner(@PK val id: Int, val name: String) : Entity<Int>
        typealias Reference<T> = Ref<T>
        data class Pet(@PK val id: Int, @FK val owner: Reference<Owner>) : Entity<Int>
        val name = Pet_.owner.name
        """,
    )

    private fun assertCompiles(model: String, generated: String? = null) {
        val compilation = KotlinCompilation().apply {
            sources = listOf(SourceFile.kotlin("Model.kt", "package clinic\n\nimport st.orm.*\n\n" + model.trimIndent()))
            useKsp2()
            symbolProcessorProviders = mutableListOf(GeneratorProvider(generated), MetamodelProcessorProvider())
            inheritClassPath = true
            verbose = false
            messageOutputStream = OutputStream.nullOutputStream()
        }
        val errors = compilation.compile().messages.lines().filter { it.startsWith("e: ") }
        assertEquals("", errors.joinToString("\n"))
    }

    /** Another processor, which writes its type in the first round. */
    private class GeneratorProvider(private val source: String?) : SymbolProcessorProvider {
        override fun create(environment: SymbolProcessorEnvironment) = Generator(source, environment.codeGenerator)
    }

    private class Generator(private var source: String?, private val codeGenerator: CodeGenerator) : SymbolProcessor {
        override fun process(resolver: Resolver): List<KSAnnotated> {
            source?.let { text ->
                codeGenerator.createNewFile(Dependencies(false), "clinic", "Generated")
                    .use { it.write("package clinic\n\n$text\n".toByteArray()) }
            }
            source = null
            return emptyList()
        }
    }
}
