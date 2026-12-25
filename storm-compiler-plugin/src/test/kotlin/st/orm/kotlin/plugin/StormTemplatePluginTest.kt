package st.orm.kotlin.plugin

import com.tschuchort.compiletesting.JvmCompilationResult
import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.SourceFile
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * Tags the tests whose fixtures use multi-dollar interpolation, stable from Kotlin 2.2; the modules that build the
 * plugin for an older compiler exclude them.
 */
internal const val MULTI_DOLLAR = "multi-dollar"

/**
 * Tests for the Storm Template compiler plugin.
 *
 * Each test compiles a Kotlin source snippet with the plugin applied and verifies
 * that string interpolations inside TemplateBuilder lambdas are auto-wrapped in t() calls.
 */
@OptIn(ExperimentalCompilerApi::class)
class StormTemplatePluginTest {

    private val templateContextStub = SourceFile.kotlin(
        "TemplateContext.kt",
        """
        package st.orm.template

        interface TemplateContext {
            fun t(o: Any?): String = interpolate(o)
            fun interpolate(o: Any?): String
            fun autoInterpolation() {}
        }

        typealias TemplateBuilder = TemplateContext.() -> String

        data class TemplateString(
            val fragments: List<String>,
            val values: List<Any?>,
            val autoInterpolation: Boolean = false,
        )

        fun TemplateBuilder.build(): TemplateString {
            var autoInterpolation = false
            val values = mutableListOf<Any?>()
            val raw = this(object : TemplateContext {
                override fun interpolate(o: Any?): String {
                    values.add(o)
                    return "\u0000"
                }
                override fun autoInterpolation() {
                    autoInterpolation = true
                }
            })
            val fragments = raw.split("\u0000")
            return TemplateString(fragments, values, autoInterpolation)
        }
        """,
    )

    private fun compile(vararg sources: SourceFile): JvmCompilationResult = KotlinCompilation().apply {
        this.sources = listOf(templateContextStub) + sources.toList()
        compilerPluginRegistrars = listOf(StormTemplatePluginRegistrar())
        inheritClassPath = true
        verbose = false
        // The messages are the fixtures' own diagnostics, which the tests read from the result.
        messageOutputStream = java.io.OutputStream.nullOutputStream()
    }.compile()

    private fun JvmCompilationResult.runMain(): String {
        val output = StringBuilder()
        val mainClass = classLoader.loadClass("TestKt")
        val oldOut = System.out
        val capture = java.io.ByteArrayOutputStream()
        System.setOut(java.io.PrintStream(capture))
        try {
            mainClass.getMethod("main").invoke(null)
        } finally {
            System.setOut(oldOut)
        }
        return capture.toString().trim()
    }

    @Test
    fun `interpolation inside a string literal is rejected`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val format = "%Y-%m"
                val builder: TemplateBuilder = { "SELECT DATE_FORMAT(created, '${'$'}format') FROM users" }
                println(builder.build().fragments.size)
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        assertTrue(result.messages.contains("interpolated inside a SQL string literal"), result.messages)
    }

    /** Stands in for the interface that declares `query`. */
    private val queryTemplateStub = SourceFile.kotlin(
        "QueryTemplate.kt",
        """
        package st.orm.template

        interface QueryTemplate {
            fun query(): Any = "none"
            fun query(query: String): Any = query
            fun query(template: TemplateBuilder): Any = template.build()
            fun where(template: TemplateBuilder): Any = template.build()
        }

        interface ORMTemplate : QueryTemplate
        """,
    )

    /** Compiles a function that returns the given call; `#` stands for the dollar sign. */
    private fun compileStatement(call: String): JvmCompilationResult = compile(
        queryTemplateStub,
        SourceFile.kotlin(
            "Statement.kt",
            "import st.orm.template.*\n" +
                "class User\n" +
                "enum class Status { ACTIVE }\n" +
                "fun query(template: TemplateBuilder): Any = template.build()\n" +
                "fun run(orm: ORMTemplate, name: String?, id: Int, any: Any, ids: List<Int>, date: java.time.LocalDate): Any =\n" +
                call.replace('#', '$'),
        ),
    )

    /** Asserts that the call fails with [message] at [marker], with the call starting at line 6. */
    private fun assertStatementError(call: String, message: String, marker: String) {
        val result = compileStatement(call)
        assertEquals(KotlinCompilation.ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        val before = call.substringBefore(marker)
        val position = "Statement.kt:${6 + before.count { it == '\n' }}:${before.length - before.lastIndexOf('\n')}"
        assertTrue(result.messages.lines().any { position in it && message in it }, "$position in ${result.messages}")
    }

    private fun assertStatementAccepted(call: String) {
        val result = compileStatement(call)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, "$call: ${result.messages}")
    }

    @Test
    fun `an open parenthesis in a statement is rejected`() {
        val call = "orm.query { \"\"\"\n    SELECT #{User::class}\n    WHERE f(id) = #id AND (name = #name\n\"\"\" }"
        assertStatementError(call, "This parenthesis is not closed in the SQL statement.", "(name = ")
        val trimmed = call.replace("\"\"\" }", "\"\"\".trimIndent() }")
        assertStatementError(trimmed, "This parenthesis is not closed in the SQL statement.", "(name = ")
    }

    @Test
    fun `a surplus parenthesis in a statement is rejected`() {
        assertStatementError("orm.query { \"SELECT 1 WHERE a = #id) AND b = 1\" }", "This parenthesis closes nothing", ") AND")
    }

    @Test
    fun `an open quote and an open comment in a statement are rejected`() {
        assertStatementError("orm.query { \"SELECT #id, 'a\" }", "SQL string literal that is not closed", "'a")
        assertStatementError("orm.query { \"SELECT #id /* a\" }", "This SQL comment is not closed.", "/* a")
    }

    @Test
    fun `a statement without values is checked`() {
        assertStatementError("orm.query { \"SELECT (1\" }", "This parenthesis is not closed", "(1")
    }

    @Test
    fun `an explicitly interpolated value is checked`() {
        assertStatementError("orm.query { \"SELECT (#{t(id)}\" }", "This parenthesis is not closed", "(#{")
    }

    @Test
    fun `values that hold no SQL of their own are checked`() {
        val values = listOf(
            "name", "id", "ids", "date", "Status.ACTIVE", "User::class", "User::class.java", "User()", "byteArrayOf(1)",
            "arrayOf(1)", "java.sql.Date.valueOf(date)", "java.sql.Time(0)", "java.sql.Timestamp(0)", "java.util.Date()",
            "java.util.Calendar.getInstance()", "java.time.Instant.now()", "java.time.Duration.ZERO",
            "java.nio.ByteBuffer.allocate(1)", "java.util.UUID.randomUUID()", "java.math.BigDecimal.ONE",
        )
        // One compilation for all of them: each call is on a line of its own.
        val result = compileStatement("listOf(\n" + values.joinToString(",\n") { "orm.query { \"SELECT (#{$it}\" }" } + "\n)")
        assertEquals(KotlinCompilation.ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        val lines = Regex("Statement\\.kt:(\\d+):\\d+ This parenthesis is not closed").findAll(result.messages)
        assertEquals(values.indices.map { it + 7 }, lines.map { it.groupValues[1].toInt() }.toList(), result.messages)
    }

    @Test
    fun `values that may hold SQL leave the statement unchecked`() {
        assertStatementAccepted("orm.query { \"SELECT (#any\" }")
        assertStatementAccepted("orm.query { \"SELECT (#{any as Record}\" }")
        assertStatementAccepted("orm.query { \"SELECT (#{orm}\" }")
        assertStatementAccepted("orm.query { \"SELECT (#{orm.where { \"1)\" }}\" }")
    }

    @Test
    fun `a template that is no statement is not checked for parentheses`() {
        assertStatementAccepted("orm.where { \"(a = #id\" }")
        assertStatementAccepted("query { \"(a = #id\" }")
        assertStatementAccepted("orm.query(\"(a = #id\")")
        assertStatementAccepted("orm.query()")
        assertStatementAccepted("orm.query { if (id > 1) \"(a = #id\" else \"(b = #id\" }")
        assertStatementAccepted("orm.query { \"(a = #id\".lowercase() }")
    }

    @Test
    fun `a complete statement compiles`() {
        assertStatementAccepted(
            "orm.query { \"\"\"\n    SELECT COUNT(*), ':(' -- the first (\n    FROM #{User::class}\n" +
                "    WHERE (id IN (#ids) OR created > #date)\n\"\"\" }",
        )
    }

    @Test
    fun `a like pattern built inside quotes is rejected too`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val name = "ann"
                val builder: TemplateBuilder = { "SELECT id FROM users WHERE name LIKE '%${'$'}name%'" }
                println(builder.build().fragments.size)
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
    }

    @Test
    fun `a value inside quotes that may write text of its own is accepted`() {
        assertStatementAccepted("orm.where { \"note = '#any'\" }")
        assertStatementAccepted("orm.where { \"note = '#{any as Record}'\" }")
        assertStatementAccepted("orm.where { \"note = '#{orm}'\" }")
        assertStatementAccepted("orm.where { \"note = '#{orm.where { \"a\" }}'\" }")
        assertStatementAccepted("orm.where { \"note = '#{User::class}'\" }")
        assertStatementAccepted("orm.where { \"note = '#{User::class.java}'\" }")
        assertStatementAccepted("orm.query { \"SELECT '#any'\" }")
    }

    @Test
    fun `a bound value inside quotes is rejected after one that may write text of its own`() {
        val message = "interpolated inside a SQL string literal"
        assertStatementError("orm.where { \"note = '#any #name'\" }", message, "name'")
        assertStatementError("orm.query { \"SELECT ('#any', '#id'\" }", message, "id'")
    }

    @Test
    fun `a quoted constant with no interpolation is left alone`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 1
                val builder: TemplateBuilder = { "SELECT id FROM users WHERE mark = '?' AND id = ${'$'}id" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.size)
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        assertEquals("1", result.runMain().lines()[1])
    }

    @Test
    fun `an apostrophe in a comment does not open a string literal`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 1
                val builder: TemplateBuilder = { "SELECT id FROM users -- the user's own row\nWHERE id = ${'$'}id" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values)
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        assertEquals("SELECT id FROM users -- the user's own row\nWHERE id = |\n[1]", result.runMain())
    }

    @Test
    fun `interpolation inside a string literal after a comment with an apostrophe is rejected`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val name = "ann"
                val builder: TemplateBuilder = { "SELECT id FROM users -- the user's own row\nWHERE name = '${'$'}name'" }
                println(builder.build().fragments.size)
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        assertTrue(result.messages.contains("interpolated inside a SQL string literal"), result.messages)
    }

    @Test
    fun `plain string literal is unchanged`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val builder: TemplateBuilder = { "SELECT COUNT(*) FROM users" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.size)
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT COUNT(*) FROM users", lines[0])
        assertEquals("0", lines[1])
    }

    @Test
    fun `single interpolation is auto-wrapped`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val builder: TemplateBuilder = { "SELECT * FROM users WHERE id = ${'$'}id" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE id = |", lines[0])
        assertEquals("42", lines[1])
    }

    @Test
    fun `multiple interpolations are auto-wrapped`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val status = "active"
                val builder: TemplateBuilder = { "SELECT * FROM users WHERE id = ${'$'}id AND status = ${'$'}status" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE id = | AND status = |", lines[0])
        assertEquals("42,active", lines[1])
    }

    @Test
    fun `explicit t() is not double-wrapped`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val builder: TemplateBuilder = { "SELECT * FROM users WHERE id = ${'$'}{t(id)}" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE id = |", lines[0])
        assertEquals("42", lines[1])
    }

    @Test
    fun `mixed explicit and auto-wrapped interpolations`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val name = "Alice"
                val builder: TemplateBuilder = { "SELECT * FROM users WHERE id = ${'$'}{t(id)} AND name = ${'$'}name" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE id = | AND name = |", lines[0])
        assertEquals("42,Alice", lines[1])
    }

    @Test
    fun `multiline template is auto-wrapped`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val name = "Alice"
                val builder: TemplateBuilder = {
                    ${"\"\"\""}
                    SELECT *
                    FROM users
                    WHERE id = ${'$'}id
                      AND name = ${'$'}name
                    ${"\"\"\""}.trimIndent()
                }
                val result = builder.build()
                println(result.values.joinToString(","))
                println(result.fragments.size)
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("42,Alice", lines[0])
        assertEquals("3", lines[1])
    }

    @Test
    fun `function parameter typed as TemplateBuilder is rewritten`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun query(template: TemplateBuilder): TemplateString = template.build()

            fun main() {
                val id = 42
                val result = query { "SELECT * FROM users WHERE id = ${'$'}id" }
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE id = |", lines[0])
        assertEquals("42", lines[1])
    }

    @Test
    fun `interpolate() is not double-wrapped`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val builder: TemplateBuilder = { "SELECT * FROM users WHERE id = ${'$'}{interpolate(id)}" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE id = |", lines[0])
        assertEquals("42", lines[1])
    }

    @Test
    fun `string outside TemplateBuilder is not rewritten`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val regular = "id is ${'$'}id"
                println(regular)
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        assertEquals("id is 42", output)
    }

    @Test
    fun `null value interpolation is auto-wrapped`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val name: String? = null
                val builder: TemplateBuilder = { "SELECT * FROM users WHERE name = ${'$'}name" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(",") { it?.toString() ?: "NULL" })
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE name = |", lines[0])
        assertEquals("NULL", lines[1])
    }

    @Test
    fun `autoInterpolation is called for template with interpolations`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val builder: TemplateBuilder = { "SELECT * FROM users WHERE id = ${'$'}id" }
                val result = builder.build()
                println(result.autoInterpolation)
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        assertEquals("true", output)
    }

    @Test
    fun `autoInterpolation is called for plain literal template`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val builder: TemplateBuilder = { "SELECT COUNT(*) FROM users" }
                val result = builder.build()
                println(result.autoInterpolation)
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        assertEquals("true", output)
    }

    @Test
    fun `inline string constant between expressions is auto-wrapped`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val status = "active"
                val builder: TemplateBuilder = { "SELECT * FROM users WHERE id = ${'$'}id AND email LIKE ${'$'}{"%@gmail.com"} AND status = ${'$'}status" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE id = | AND email LIKE | AND status = |", lines[0])
        assertEquals("42,%@gmail.com,active", lines[1])
    }

    @Test
    fun `inline string constant at end of template is auto-wrapped`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val builder: TemplateBuilder = { "SELECT * FROM users WHERE id = ${'$'}id AND email LIKE ${'$'}{"%@gmail.com"}" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE id = | AND email LIKE |", lines[0])
        assertEquals("42,%@gmail.com", lines[1])
    }

    @Test
    fun `inline string constant in multiline template is auto-wrapped`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val status = "active"
                val builder: TemplateBuilder = {
                    ${"\"\"\""}
                    SELECT *
                    FROM users
                    WHERE id = ${'$'}id
                      AND email LIKE ${'$'}{"%@gmail.com"}
                      AND status = ${'$'}status
                    ${"\"\"\""}.trimIndent()
                }
                val result = builder.build()
                println(result.values.joinToString(","))
                println(result.values.size)
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("42,%@gmail.com,active", lines[0])
        assertEquals("3", lines[1])
    }

    @Test
    fun `nested TemplateBuilder lambdas are independently rewritten`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun query(template: TemplateBuilder): TemplateString = template.build()

            fun main() {
                val outerValue = 1
                val innerValue = 2
                var innerValues = ""
                val outerResult = query {
                    val innerResult = query { "SELECT ${'$'}innerValue" }
                    innerValues = innerResult.values.joinToString(",")
                    "SELECT ${'$'}outerValue"
                }
                println(innerValues)
                println(outerResult.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("2", lines[0])
        assertEquals("1", lines[1])
    }

    @Test
    fun `nested TemplateBuilder lambda inside string interpolation is rewritten`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun subquery(template: TemplateBuilder): TemplateString = template.build()

            fun main() {
                val outerValue = 1
                val innerValue = 2
                val outerResult: TemplateBuilder = {
                    "HAVING COUNT(${'$'}outerValue) = (${'$'}{subquery { "COUNT(${'$'}innerValue)" }})"
                }
                val result = outerResult.build()
                println(result.values.size)
                println(result.values[0])
                val subResult = result.values[1] as TemplateString
                println(subResult.values.size)
                println(subResult.values[0])
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("2", lines[0]) // outer has 2 interpolated values
        assertEquals("1", lines[1]) // first outer value is 1
        assertEquals("1", lines[2]) // inner subquery has 1 interpolated value
        assertEquals("2", lines[3]) // inner value is 2
    }

    @Test
    fun `lambda with non-TemplateContext receiver is not rewritten`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun StringBuilder.buildString(block: StringBuilder.() -> String): String = block()

            fun main() {
                val id = 42
                val result = StringBuilder().buildString { "id = ${'$'}id" }
                println(result)
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        assertEquals("id = 42", output)
    }

    @Test
    fun `non-t function call in interpolation is auto-wrapped`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val builder: TemplateBuilder = { "SELECT * FROM users WHERE id = ${'$'}{id.toString()}" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE id = |", lines[0])
        assertEquals("42", lines[1])
    }

    @Test
    fun `multiple string templates in one lambda are all rewritten`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val name = "Alice"
                val builder: TemplateBuilder = {
                    if (id > 0) {
                        "SELECT * FROM users WHERE id = ${'$'}id AND name = ${'$'}name"
                    } else {
                        "SELECT * FROM users WHERE name = ${'$'}name"
                    }
                }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE id = | AND name = |", lines[0])
        assertEquals("42,Alice", lines[1])
    }

    @Test
    fun `expression interpolation is auto-wrapped`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val ids = listOf(1, 2, 3)
                val builder: TemplateBuilder = { "SELECT * FROM users WHERE id IN ${'$'}{ids}" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values[0])
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE id IN |", lines[0])
        assertEquals("[1, 2, 3]", lines[1])
    }

    // -- String concatenation (+) tests --

    @Test
    fun `interpolation concatenated with a literal is auto-wrapped`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val country = "NL"
                val builder: TemplateBuilder = { "SELECT ${'$'}{country}, " + "COUNT(*) FROM users" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT |, COUNT(*) FROM users", lines[0])
        assertEquals("NL", lines[1])
    }

    @Test
    fun `literal concatenated with an interpolation is auto-wrapped`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val builder: TemplateBuilder = { "SELECT * FROM users " + "WHERE id = ${'$'}id" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE id = |", lines[0])
        assertEquals("42", lines[1])
    }

    @Test
    fun `value concatenated with a literal is auto-wrapped`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val builder: TemplateBuilder = { "SELECT * FROM users WHERE id = " + id }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE id = |", lines[0])
        assertEquals("42", lines[1])
    }

    @Test
    fun `value between literals is auto-wrapped`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val builder: TemplateBuilder = { "SELECT * FROM users WHERE id = " + id + " ORDER BY name" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE id = | ORDER BY name", lines[0])
        assertEquals("42", lines[1])
    }

    @Test
    fun `concatenated non-string constant is auto-wrapped`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val builder: TemplateBuilder = { "SELECT * FROM users WHERE id = " + 42 + " ORDER BY name" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE id = | ORDER BY name", lines[0])
        assertEquals("42", lines[1])
    }

    @Test
    fun `concatenated literals stay a single fragment`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val builder: TemplateBuilder = { "SELECT COUNT(*) " + "FROM users" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.size)
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT COUNT(*) FROM users", lines[0])
        assertEquals("0", lines[1])
    }

    @Test
    fun `concatenated interpolations are auto-wrapped in order`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val status = "active"
                val builder: TemplateBuilder = { "SELECT * FROM users WHERE id = ${'$'}id" + " AND status = ${'$'}status" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE id = | AND status = |", lines[0])
        assertEquals("42,active", lines[1])
    }

    @Test
    fun `explicit t() concatenated with a literal is not double-wrapped`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val builder: TemplateBuilder = { "SELECT * FROM users WHERE id = " + t(id) + " ORDER BY name" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE id = | ORDER BY name", lines[0])
        assertEquals("42", lines[1])
    }

    @Test
    fun `concatenation in a conditional branch is auto-wrapped`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val builder: TemplateBuilder = {
                    if (id > 0) "SELECT * FROM users WHERE id = " + id else "SELECT * FROM users"
                }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE id = |", lines[0])
        assertEquals("42", lines[1])
    }

    @Test
    fun `concatenation inside an interpolation stays a single value`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val name = "Alice"
                val builder: TemplateBuilder = { "SELECT * FROM users WHERE name LIKE ${'$'}{"%" + name + "%"}" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE name LIKE |", lines[0])
        assertEquals("%Alice%", lines[1])
    }

    @Test
    fun `nested template inside an interpolation stays a single value`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val name = "Alice"
                val builder: TemplateBuilder = { "SELECT * FROM users WHERE name LIKE ${'$'}{"%${'$'}name%"}" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE name LIKE |", lines[0])
        assertEquals("%Alice%", lines[1])
    }

    @Test
    fun `concatenation outside TemplateBuilder is not rewritten`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val regular = "id is " + id
                println(regular)
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        assertEquals("id is 42", output)
    }

    // -- Multi-dollar string interpolation ($$) tests --

    @Test
    @Tag(MULTI_DOLLAR)
    fun `multi-dollar single interpolation is auto-wrapped`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val builder: TemplateBuilder = { ${'$'}${'$'}"SELECT * FROM users WHERE id = ${'$'}${'$'}id" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE id = |", lines[0])
        assertEquals("42", lines[1])
    }

    @Test
    @Tag(MULTI_DOLLAR)
    fun `multi-dollar literal dollar sign is preserved as fragment`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val builder: TemplateBuilder = { ${'$'}${'$'}"SELECT * FROM users WHERE cost > ${'$'}5 AND id = ${'$'}${'$'}id" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE cost > ${'$'}5 AND id = |", lines[0])
        assertEquals("42", lines[1])
    }

    @Test
    @Tag(MULTI_DOLLAR)
    fun `multi-dollar multiple interpolations are auto-wrapped`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val status = "active"
                val builder: TemplateBuilder = { ${'$'}${'$'}"SELECT * FROM users WHERE id = ${'$'}${'$'}id AND status = ${'$'}${'$'}status" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE id = | AND status = |", lines[0])
        assertEquals("42,active", lines[1])
    }

    @Test
    @Tag(MULTI_DOLLAR)
    fun `multi-dollar inline string constant is auto-wrapped`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val id = 42
                val builder: TemplateBuilder = { ${'$'}${'$'}"SELECT * FROM users WHERE id = ${'$'}${'$'}id AND email LIKE ${'$'}${'$'}{"%@gmail.com"}" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT * FROM users WHERE id = | AND email LIKE |", lines[0])
        assertEquals("42,%@gmail.com", lines[1])
    }

    @Test
    @Tag(MULTI_DOLLAR)
    fun `multi-dollar plain string literal is unchanged`() {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            fun main() {
                val builder: TemplateBuilder = { ${'$'}${'$'}"SELECT COUNT(*) FROM users" }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.size)
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val output = result.runMain()
        val lines = output.lines()
        assertEquals("SELECT COUNT(*) FROM users", lines[0])
        assertEquals("0", lines[1])
    }

    // -- Folded constant tests --
    //
    // The compiler folds constant interpolations like ${"value"} into the surrounding template text before the
    // plugin runs. The plugin parses the source to split such constants back into text and values, verifying the
    // result against the folded value, and reports a compiler error when a constant cannot be split. These tests
    // pin the split for the source shapes that used to defeat it: escape sequences, adjacent constants, fully
    // constant templates, and multi-dollar interpolation.

    private fun JvmCompilationResult.runMainEscaped(): List<String> {
        val mainClass = classLoader.loadClass("TestKt")
        val oldOut = System.out
        val capture = java.io.ByteArrayOutputStream()
        System.setOut(java.io.PrintStream(capture))
        try {
            mainClass.getMethod("main").invoke(null)
        } finally {
            System.setOut(oldOut)
        }
        return capture.toString().trim().lines()
    }

    /** Compiles a TemplateBuilder body and asserts the resulting fragments and values, newlines and tabs escaped. */
    private fun assertTemplate(body: String, expectedFragments: String, expectedValues: String, prelude: String = "") {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            $prelude

            fun main() {
                val builder: TemplateBuilder = { $body }
                val result = builder.build()
                println(result.fragments.joinToString("|").replace("\n", "\\n").replace("\t", "\\t"))
                println(result.values.joinToString(",").replace("\n", "\\n"))
            }
            """,
        )
        val result = compile(source)
        assertEquals(KotlinCompilation.ExitCode.OK, result.exitCode, result.messages)
        val lines = result.runMainEscaped()
        assertEquals(expectedFragments, lines[0])
        assertEquals(expectedValues, lines.getOrElse(1) { "" })
    }

    /**
     * Compiles a TemplateBuilder body whose folded constant the plugin cannot split. Compiler versions that fold
     * the constant must report an error rather than leave the interpolation as SQL text; versions that keep the
     * interpolation as a runtime value already bind it correctly and must compile.
     */
    private fun assertUnsplittableConstant(body: String, expectedFragments: String, expectedValues: String, prelude: String = "") {
        val source = SourceFile.kotlin(
            "Test.kt",
            """
            import st.orm.template.*

            $prelude

            fun main() {
                val builder: TemplateBuilder = { $body }
                val result = builder.build()
                println(result.fragments.joinToString("|"))
                println(result.values.joinToString(","))
            }
            """,
        )
        val result = compile(source)
        if (result.exitCode == KotlinCompilation.ExitCode.OK) {
            val lines = result.runMainEscaped()
            assertEquals(expectedFragments, lines[0])
            assertEquals(expectedValues, lines.getOrElse(1) { "" })
        } else {
            assertEquals(KotlinCompilation.ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
            assertTrue(
                result.messages.contains("Storm compiler plugin cannot determine"),
                "Expected the Storm unsplittable-constant error, got: ${result.messages}",
            )
        }
    }

    @Test
    fun `escape sequence before inline constant is split`() {
        assertTemplate(""" "a\nb${'$'}{"c"}d" """.trim(), """a\nb|d""", "c")
    }

    @Test
    fun `escape sequence before inline constant at end of template is split`() {
        assertTemplate(""" "a\tb${'$'}{"c"}" """.trim(), """a\tb|""", "c")
    }

    @Test
    fun `escaped quote before inline constant is split`() {
        assertTemplate(""" "a\"b${'$'}{"c"}" """.trim(), """a"b|""", "c")
    }

    @Test
    fun `unicode escape before inline constant is split`() {
        assertTemplate(""" "a\u00e9${'$'}{"c"}" """.trim(), "aé|", "c")
    }

    @Test
    fun `escape sequence after inline constant is split`() {
        assertTemplate(""" "a${'$'}{"c"}\nd" """.trim(), """a|\nd""", "c")
    }

    @Test
    fun `escape sequence inside inline constant is split`() {
        assertTemplate(""" "x${'$'}{"a\nb"}y" """.trim(), "x|y", """a\nb""")
    }

    @Test
    fun `escaped dollar before inline constant is split`() {
        assertTemplate(""" "a\${'$'}x ${'$'}{"c"} b" """.trim(), "a${'$'}x | b", "c")
    }

    @Test
    fun `escaped interpolation marker stays text`() {
        assertTemplate(""" "a\${'$'}{x}b" """.trim(), "a${'$'}{x}b", "")
    }

    @Test
    fun `template consisting of only an inline constant is a value`() {
        assertTemplate(""" "${'$'}{"c"}" """.trim(), "|", "c")
    }

    @Test
    fun `adjacent inline constants are values`() {
        assertTemplate(""" "${'$'}{"a"}${'$'}{"b"}" """.trim(), "||", "a,b")
    }

    @Test
    fun `leading inline constant is a value`() {
        assertTemplate(""" "${'$'}{"a"} b" """.trim(), "| b", "a")
    }

    @Test
    fun `raw string with backslash before inline constant is split`() {
        assertTemplate("\"\"\"a\\n${'$'}{\"c\"}b\"\"\"", """a\n|b""", "c")
    }

    @Test
    fun `chain operand with escape and inline constant is split`() {
        assertTemplate(""" "a\n" + "b${'$'}{"c"}d" """.trim(), """a\nb|d""", "c")
    }

    @Test
    fun `inline int constant is a value`() {
        assertTemplate(""" "LIMIT ${'$'}{42}" """.trim(), "LIMIT |", "42")
    }

    @Test
    fun `inline char constant is a value`() {
        assertTemplate(""" "a${'$'}{'c'}b" """.trim(), "a|b", "c")
    }

    @Test
    fun `inline boolean constant is a value`() {
        assertTemplate(""" "WHERE active = ${'$'}{true}" """.trim(), "WHERE active = |", "true")
    }

    @Test
    fun `inline constant with whitespace inside braces is a value`() {
        assertTemplate(""" "x${'$'}{ "c" }y" """.trim(), "x|y", "c")
    }

    @Test
    @Tag(MULTI_DOLLAR)
    fun `multi-dollar escape before inline constant is split`() {
        assertTemplate(
            """ ${'$'}${'$'}"a\nb${'$'}${'$'}{"c"}d" """.trim(),
            """a\nb|d""",
            "c",
        )
    }

    @Test
    @Tag(MULTI_DOLLAR)
    fun `multi-dollar literal marker with inline constant stays text`() {
        assertTemplate(
            """ ${'$'}${'$'}"WHERE ${'$'}{x} = ${'$'}${'$'}{"c"}" """.trim(),
            "WHERE ${'$'}{x} = |",
            "c",
        )
    }

    @Test
    @Tag(MULTI_DOLLAR)
    fun `multi-dollar surplus dollar before inline constant stays text`() {
        assertTemplate(
            """ ${'$'}${'$'}"a${'$'}${'$'}${'$'}{"c"}b" """.trim(),
            "a${'$'}|b",
            "c",
        )
    }

    @Test
    fun `fully constant raw string with trimIndent is split`() {
        assertTemplate(
            "\"\"\"SELECT ${'$'}{\"c\"} FROM users\"\"\".trimIndent()",
            "SELECT | FROM users",
            "c",
        )
    }

    @Test
    fun `fully constant conditional branches are split`() {
        assertTemplate(
            """ if (System.currentTimeMillis() > 0) "a${'$'}{"c"}b" else "x${'$'}{"y"}z" """.trim(),
            "a|b",
            "c",
        )
    }

    @Test
    fun `folded constant reference is a value`() {
        assertTemplate(
            """
                val id = 42
                "a ${'$'}id ${'$'}{LIMIT} b"
            """.trimIndent(),
            "a | | b",
            "42,10",
            prelude = """const val LIMIT = "10"""",
        )
    }

    @Test
    fun `folded simple-name constant reference is a value`() {
        assertTemplate(
            """ "a ${'$'}LIMIT b" """.trim(),
            "a | b",
            "10",
            prelude = """const val LIMIT = "10"""",
        )
    }

    @Test
    fun `numbers in template text stay text`() {
        assertTemplate(""" "SELECT name FROM users LIMIT 5" """.trim(), "SELECT name FROM users LIMIT 5", "")
    }

    @Test
    fun `numbers in template text next to an inline constant stay text`() {
        assertTemplate(""" "SELECT ${'$'}{"name"} FROM users LIMIT 5" """.trim(), "SELECT | FROM users LIMIT 5", "name")
    }

    @Test
    fun `inline float constant binds or is reported`() {
        // Kotlin 2.0 folds numeric interpolations into the template text; a float's rendering is not derived from
        // the source, so the fold must surface as a compiler error rather than SQL text. Later compilers keep the
        // interpolation as a runtime value.
        assertUnsplittableConstant(""" "LIMIT ${'$'}{1.5}" """.trim(), "LIMIT |", "1.5")
    }
}
