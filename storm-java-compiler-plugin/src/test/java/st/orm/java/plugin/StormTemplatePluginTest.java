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
package st.orm.java.plugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.source.util.JavacTask;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.Processor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Compiles sources that call {@code Templates.sql(...)} with the plugin on the compiler's class path, then runs the
 * compiled code against a stand-in {@code Templates} that returns the fragments and values it receives.
 */
class StormTemplatePluginTest {

    /** Stands in for Storm's {@code Templates}: the one-argument form marks a call the plugin left alone. */
    private static final Source TEMPLATES = new Source("st/orm/template/Templates.java", """
            package st.orm.template;

            import java.util.Arrays;
            import java.util.List;

            public interface Templates {

                static Object sql(String template) {
                    return "unprocessed:" + template;
                }

                static Object sql(String[] fragments, Object[] values) {
                    return List.of(List.of(fragments), Arrays.asList(values));
                }
            }
            """);

    /** A second {@code Templates} in another package, which the plugin leaves alone. */
    private static final Source OTHER_TEMPLATES = new Source("other/Templates.java", """
            package other;

            public interface Templates {

                static Object sql(String template) {
                    return "other:" + template;
                }
            }
            """);

    @TempDir
    Path directory;

    // Rewriting.

    @Test
    void textBlockHolesBecomeValues() {
        Template template = template("""
                sql(\"""
                        SELECT ${User.class}
                        FROM ${User.class}
                        WHERE name = ${name} AND note = "x" AND other = ""
                          AND age >= ${age + 3}\""")""");
        assertEquals(List.of(
                "SELECT ",
                "\nFROM ",
                "\nWHERE name = ",
                " AND note = \"x\" AND other = \"\"\n  AND age >= ",
                ""), template.fragments());
        assertEquals(List.of("class app.Sample$User", "class app.Sample$User", "Alice", "21"), template.described());
    }

    @Test
    void concatenatedOperandsBecomeValues() {
        Template template = template("""
                sql(User.class + " WHERE name = " + name + " AND status = " + ACTIVE + " AND age = " + age * 2)""");
        assertEquals(List.of("", " WHERE name = ", " AND status = ", " AND age = ", ""), template.fragments());
        assertEquals(List.of("class app.Sample$User", "Alice", "active", "36"), template.described());
    }

    @Test
    void parenthesizedOperandIsOneValue() {
        Template template = template("""
                sql("LIKE " + ("%" + name + "%") + " AND age > " + (age + 3) + " AND note = " + null)""");
        assertEquals(List.of("LIKE ", " AND age > ", " AND note = ", ""), template.fragments());
        assertEquals(Arrays.asList("%Alice%", 21, null), template.values());
    }

    @Test
    void holesAndConcatenationMixInOneTemplate() {
        Template template = template("""
                sql("SELECT " + User.class + " WHERE name = ${name} AND age = " + age + " ORDER BY ${ACTIVE}")""");
        assertEquals(List.of("SELECT ", " WHERE name = ", " AND age = ", " ORDER BY ", ""), template.fragments());
        assertEquals(List.of("class app.Sample$User", "Alice", "18", "active"), template.described());
    }

    @Test
    void adjacentLiteralsFormOneFragment() {
        Template template = template("""
                sql("SELECT 1" + " FROM dual")""");
        assertEquals(List.of("SELECT 1 FROM dual"), template.fragments());
        assertEquals(List.of(), template.values());
    }

    @Test
    void literalWithoutHolesIsOneFragment() {
        Template template = template("""
                sql("")""");
        assertEquals(List.of(""), template.fragments());
        assertEquals(List.of(), template.values());
    }

    @Test
    void holeWrittenAcrossLiteralsIsAHole() {
        Template leading = template("""
                sql("WHERE name = $" + "{name} AND cost > $")""");
        assertEquals(List.of("WHERE name = ", " AND cost > $"), leading.fragments());
        assertEquals(List.of("Alice"), leading.values());
        Template trailing = template("""
                sql(age + " = age AND name = $" + "{name}")""");
        assertEquals(List.of("", " = age AND name = ", ""), trailing.fragments());
        assertEquals(List.of(18, "Alice"), trailing.values());
    }

    @Test
    void holeWrittenAcrossLiteralsIsAHoleWhenTheParserKeepsTheLiteralsApart() {
        Result result = compileWithOption("-XDallowStringFolding=false", sample("""
                sql("WHERE name = $" + "{name} AND cost > $")"""));
        Template template = result.template("app.Sample");
        assertEquals(List.of("WHERE name = ", " AND cost > $"), template.fragments());
        assertEquals(List.of("Alice"), template.values());
    }

    @Test
    void backslashWrittenAsUnicodeEscapeKeepsHoleOpenerText() {
        Template template = template("""
                sql("a \\u005C\\u005C${name b")""");
        assertEquals(List.of("a ${name b"), template.fragments());
        assertEquals(List.of(), template.values());
    }

    @Test
    void warningInsideAHoleDoesNotFailTheHole() {
        Result result = compileWithOption("-Xlint:text-blocks", sample("""
                sql(\"""
                        WHERE name = ${\\\"""
                          \tAlice
                           Bob\\\""".isEmpty() ? null : name}\""")"""));
        assertEquals(List.of("Alice"), result.template("app.Sample").values());
    }

    @Test
    void backslashKeepsHoleOpenerText() {
        Template template = template("""
                sql("SELECT $\\\\${\\"name\\": 1}$$ WHERE name = ${name}")""");
        assertEquals(List.of("SELECT $${\"name\": 1}$$ WHERE name = ", ""), template.fragments());
        assertEquals(List.of("Alice"), template.values());
    }

    @Test
    void holeTakesAnyExpression() {
        Template template = template("""
                sql(\"""
                        a ${ name } b ${List.of(name).stream().map(item -> { return item + "}"; }).toList()}
                        c ${'}'}\""")""");
        assertEquals(List.of("a ", " b ", "\nc ", ""), template.fragments());
        assertEquals(List.of("Alice", List.of("Alice}"), '}'), template.values());
    }

    @Test
    void holeWithEscapedQuotesIsRewritten() {
        Template template = template("""
                sql("WHERE name = ${name.equals(\\"Alice\\") ? name : ACTIVE}")""");
        assertEquals(List.of("WHERE name = ", ""), template.fragments());
        assertEquals(List.of("Alice"), template.values());
    }

    @Test
    void nestedTemplateIsAValueOfTheEnclosingTemplate() {
        Template template = template("""
                sql("SELECT * FROM (" + sql("SELECT ${name}") + ") x WHERE age = ${age}")""");
        assertEquals(List.of("SELECT * FROM (", ") x WHERE age = ", ""), template.fragments());
        assertEquals(List.of(List.of(List.of("SELECT ", ""), List.of("Alice")), 18), template.values());
    }

    @Test
    void templateInAHoleIsRewritten() {
        Template template = template("""
                sql(\"""
                        SELECT * FROM ${sql("SELECT ${name}")} x
                        WHERE age IN (${List.of(sql("${age}"), sql("${age + 1}"))})\""")""");
        assertEquals(List.of("SELECT * FROM ", " x\nWHERE age IN (", ")"), template.fragments());
        assertEquals(List.of(
                List.of(List.of("SELECT ", ""), List.of("Alice")),
                List.of(List.of(List.of("", ""), List.of(18)), List.of(List.of("", ""), List.of(19)))),
                template.values());
    }

    @Test
    void templateInAHoleWithEscapedQuotesIsRewritten() {
        Template template = template("""
                sql("SELECT * FROM ${sql(\\"SELECT ${name}\\")} x")""");
        assertEquals(List.of("SELECT * FROM ", " x"), template.fragments());
        assertEquals(List.of(List.of(List.of("SELECT ", ""), List.of("Alice"))), template.values());
    }

    @Test
    void holesAtTheEdgesLeaveEmptyFragments() {
        Template template = template("""
                sql("${name} = ${age}")""");
        assertEquals(List.of("", " = ", ""), template.fragments());
        assertEquals(List.of("Alice", 18), template.values());
    }

    @Test
    void adjacentValuesHaveAnEmptyFragmentBetweenThem() {
        Template template = template("""
                sql("${name}${age}" + name + age)""");
        assertEquals(List.of("", "", "", "", ""), template.fragments());
        assertEquals(List.of("Alice", 18, "Alice", 18), template.values());
    }

    @Test
    void literalThatIsNotAStringIsAValue() {
        Template template = template("""
                sql("a " + 1 + " b " + 'c' + " d " + true + " e " + 1.5 + " f " + 2L + " g ${3} h ${'i'} j ${null}")""");
        assertEquals(List.of("a ", " b ", " d ", " e ", " f ", " g ", " h ", " j ", ""), template.fragments());
        assertEquals(Arrays.asList(1, 'c', true, 1.5, 2L, 3, 'i', null), template.values());
    }

    @Test
    void stringLiteralInParenthesesOrInAHoleIsAValue() {
        Template template = template("""
                sql("name = " + ("Alice") + " OR name = ${\\"Bob\\"}")""");
        assertEquals(List.of("name = ", " OR name = ", ""), template.fragments());
        assertEquals(List.of("Alice", "Bob"), template.values());
    }

    @Test
    void plusAlwaysJoinsPartsOfTheTemplate() {
        Template trailing = template("""
                sql("LIMIT " + age + 1 + " OFFSET " + (age + 1))""");
        assertEquals(List.of("LIMIT ", "", " OFFSET ", ""), trailing.fragments());
        assertEquals(List.of(18, 1, 19), trailing.values());
        Template leading = template("""
                sql(age + age + " = total")""");
        assertEquals(List.of("", "", " = total"), leading.fragments());
        assertEquals(List.of(18, 18), leading.values());
    }

    @Test
    void operandKeepsOperatorsThatBindTighterThanPlus() {
        Template template = template("""
                sql("a " + age * 2 + " b " + -age + " c " + (Object) name + " d " + (age > 1 ? name : ACTIVE))""");
        assertEquals(List.of("a ", " b ", " c ", " d ", ""), template.fragments());
        assertEquals(List.of(36, -18, "Alice", "Alice"), template.values());
    }

    @Test
    void textBlocksAndLiteralsConcatenate() {
        Template template = template("""
                sql(\"""
                        SELECT *
                        FROM user
                        \""" + "WHERE name = " + name + \"""

                        AND age = ${age}\""")""");
        assertEquals(List.of("SELECT *\nFROM user\nWHERE name = ", "\nAND age = ", ""), template.fragments());
        assertEquals(List.of("Alice", 18), template.values());
    }

    @Test
    void escapeSequencesAreSqlText() {
        Template literal = template("""
                sql("a\\tb\\n'c' \\"d\\" \\\\ e\\u00e9 ${name}")""");
        assertEquals(List.of("a\tb\n'c' \"d\" \\ eé ", ""), literal.fragments());
        assertEquals(List.of("Alice"), literal.values());
        Template textBlock = template("""
                sql(\"""
                        SELECT ${name} \\
                        FROM x\\s
                        \""")""");
        assertEquals(List.of("SELECT ", " FROM x \n"), textBlock.fragments());
        assertEquals(List.of("Alice"), textBlock.values());
    }

    @Test
    void dollarAndBracesOutsideAHoleAreText() {
        Template template = template("""
                sql("$1 a$b $ {x} } { $$ ${name} $")""");
        assertEquals(List.of("$1 a$b $ {x} } { $$ ", " $"), template.fragments());
        assertEquals(List.of("Alice"), template.values());
    }

    @Test
    void holeSpansLinesAndTakesEveryExpressionForm() {
        Template template = template("""
                sql(\"""
                        a ${
                            name
                                .toUpperCase()
                        } b ${(Object) age} c ${new int[] {1, 2}.length} d ${List.<String>of(name)}
                        e ${switch (age) { case 18 -> "adult"; default -> "other"; }}
                        f ${name instanceof String text ? text.length() : 0} g ${"%" + name + "%"}
                        h ${String.valueOf(new char[] {'{', '}'})}\""")""");
        assertEquals(List.of("a ", " b ", " c ", " d ", "\ne ", "\nf ", " g ", "\nh ", ""), template.fragments());
        assertEquals(List.of("ALICE", 18, 2, List.of("Alice"), "adult", 5, "%Alice%", "{}"), template.values());
    }

    @Test
    void commentsAndLineBreaksBetweenOperandsAreNotPartOfTheTemplate() {
        Template template = template("""
                sql("a " // The name.
                        + name /* and the age */ + " b "
                        + age)""");
        assertEquals(List.of("a ", " b ", ""), template.fragments());
        assertEquals(List.of("Alice", 18), template.values());
    }

    @Test
    void templateWithManyValuesKeepsTheirOrder() {
        List<Integer> numbers = IntStream.range(0, 500).boxed().toList();
        String holes = numbers.stream().map(number -> "${" + number + "},").collect(Collectors.joining());
        Template template = template("sql(\"" + holes + "\")");
        assertEquals(501, template.fragments().size());
        assertEquals(numbers, template.values());
    }

    @Test
    void valuesAreEvaluatedOnceInTheOrderTheyAreWritten() {
        Result result = compile(new Source("app/Sample.java", """
                package app;

                import static st.orm.template.Templates.sql;

                public class Sample {
                    private static int count;

                    private static int next() {
                        return ++count;
                    }

                    public static Object template() {
                        return sql("a ${next()} b " + next() + " c ${next()} d " + (next() + 10) + sql("e ${next()}"));
                    }
                }
                """));
        Template template = result.template("app.Sample");
        assertEquals(List.of("a ", " b ", " c ", " d ", "", ""), template.fragments());
        assertEquals(List.of(1, 2, 3, 14, List.of(List.of("e ", ""), List.of(5))), template.values());
    }

    @Test
    void templateIsRewrittenWhereverAnExpressionIsWritten() {
        Result result = compile(new Source("app/Sample.java", """
                package app;

                import static st.orm.template.Templates.sql;

                import java.util.List;
                import java.util.function.Supplier;

                public class Sample {
                    static final Object CONSTANT = sql("constant ${1}");

                    final Object field = sql("field ${2}");
                    final Object assigned;

                    {
                        assigned = sql("initializer ${3}");
                    }

                    record Holder(int id) {
                        Object template() {
                            return sql("record ${4}");
                        }
                    }

                    enum Kind {
                        FIRST(sql("enum ${5}"));

                        final Object value;

                        Kind(Object value) {
                            this.value = value;
                        }
                    }

                    interface Origin {
                        default Object template() {
                            return sql("interface ${6}");
                        }
                    }

                    public static Object template() {
                        Sample sample = new Sample();
                        Supplier<Object> lambda = () -> sql("lambda ${7}");
                        Supplier<Object> anonymous = new Supplier<>() {
                            @Override
                            public Object get() {
                                return sql("anonymous ${8}");
                            }
                        };
                        class Local {
                            Object template() {
                                return sql("local ${9}");
                            }
                        }
                        int choice = 1;
                        Object switched = switch (choice) {
                            case 1 -> sql("switch ${10}");
                            default -> sql("default ${0}");
                        };
                        Object conditional = choice == 1 ? sql("conditional ${11}") : sql("other ${0}");
                        Object[] array = {sql("array ${12}")};
                        Object argument = List.of(sql("argument ${13}")).get(0);
                        var inferred = sql("var ${14}");
                        return sql("all " + List.of(
                                CONSTANT, sample.field, sample.assigned, new Holder(1).template(), Kind.FIRST.value,
                                new Origin() {}.template(), lambda.get(), anonymous.get(), new Local().template(),
                                switched, conditional, array[0], argument, inferred));
                    }
                }
                """));
        List<String> places = List.of("constant", "field", "initializer", "record", "enum", "interface", "lambda",
                "anonymous", "local", "switch", "conditional", "array", "argument", "var");
        List<Object> expected = new ArrayList<>();
        for (String place : places) {
            expected.add(List.of(List.of(place + " ", ""), List.of(expected.size() + 1)));
        }
        assertEquals(List.of(expected), result.template("app.Sample").values());
    }

    // Recognizing the call.

    @Test
    void staticOnDemandImportIsRecognized() {
        Result result = compile(new Source("app/Sample.java", """
                package app;

                import static java.util.List.of;
                import static st.orm.template.Templates.*;

                public class Sample {
                    public static Object template() {
                        String name = "Alice";
                        return sql("a ${name} b " + of(name));
                    }
                }
                """));
        assertEquals(List.of("Alice", List.of("Alice")), result.template("app.Sample").values());
    }

    @Test
    void typeImportIsRecognized() {
        Result result = compile(new Source("app/Sample.java", """
                package app;

                import java.util.List;
                import st.orm.template.Templates;

                public class Sample {
                    static class Helper {
                        Object sql(String text) {
                            return "helper:" + text;
                        }
                    }

                    public static Object template() {
                        String name = "Alice";
                        return List.of(Templates.sql("a ${name}"), new Helper().sql("b ${name}"));
                    }

                    public static Object helper() {
                        Helper helper = new Helper();
                        return helper.sql("c ${name}");
                    }
                }
                """));
        List<?> templates = (List<?>) result.invoke("app.Sample", "template");
        assertEquals(List.of(List.of("a ", ""), List.of("Alice")), templates.get(0));
        assertEquals("helper:b ${name}", templates.get(1));
        assertEquals("helper:c ${name}", result.invoke("app.Sample", "helper"));
    }

    @Test
    void onDemandImportIsRecognized() {
        Result result = compile(new Source("app/Sample.java", """
                package app;

                import st.orm.template.*;

                public class Sample {
                    public static Object template() {
                        String name = "Alice";
                        return Templates.sql("a ${name}");
                    }
                }
                """));
        assertEquals(List.of("Alice"), result.template("app.Sample").values());
    }

    @Test
    void samePackageIsRecognized() {
        Result result = compile(new Source("st/orm/template/Sample.java", """
                package st.orm.template;

                public class Sample {
                    public static Object template() {
                        String name = "Alice";
                        return Templates.sql("a ${name}");
                    }
                }
                """));
        assertEquals(List.of("Alice"), result.template("st.orm.template.Sample").values());
    }

    @Test
    void qualifiedNameIsRecognizedWithoutImport() {
        Result result = compile(new Source("Sample.java", """
                public class Sample {
                    public static Object template() {
                        String name = "Alice";
                        return st.orm.template.Templates.sql("a ${name}");
                    }
                }
                """));
        assertEquals(List.of("Alice"), result.template("Sample").values());
    }

    @Test
    void templatesOfAnotherPackageIsLeftAlone() {
        Result result = compile(OTHER_TEMPLATES, new Source("app/Sample.java", """
                package app;

                import other.Templates;
                import st.orm.template.*;

                public class Sample {
                    public static Object template() {
                        return Templates.sql("a ${name}");
                    }
                }
                """));
        assertEquals("other:a ${name}", result.invoke("app.Sample", "template"));
    }

    @Test
    void templatesOfAnotherPackageIsLeftAloneInsideThePackage() {
        Result result = compile(OTHER_TEMPLATES, new Source("st/orm/template/Sample.java", """
                package st.orm.template;

                import other.Templates;

                public class Sample {
                    public static Object template() {
                        return Templates.sql("a ${name}");
                    }
                }
                """));
        assertEquals("other:a ${name}", result.invoke("st.orm.template.Sample", "template"));
    }

    @Test
    void typeNamedTemplatesWithoutImportIsLeftAlone() {
        Result result = compile(new Source("app/Sample.java", """
                package app;

                public class Sample {
                    interface Templates {
                        static Object sql(String text) {
                            return "nested:" + text;
                        }
                    }

                    public static Object template() {
                        return Templates.sql("a ${name}");
                    }
                }
                """));
        assertEquals("nested:a ${name}", result.invoke("app.Sample", "template"));
    }

    @Test
    void methodOfTheSameNameWithoutImportIsLeftAlone() {
        Result result = compile(new Source("app/Sample.java", """
                package app;

                public class Sample {
                    static Object sql(String text) {
                        return "own:" + text;
                    }

                    public static Object template() {
                        return sql("a ${name}");
                    }
                }
                """));
        assertEquals("own:a ${name}", result.invoke("app.Sample", "template"));
    }

    @Test
    void methodDeclaredInAnEnclosingClassTakesPrecedenceOverTheImport() {
        Result result = compile(new Source("app/Sample.java", """
                package app;

                import static st.orm.template.Templates.sql;

                public class Sample {
                    static Object sql(String text) {
                        return "own:" + text;
                    }

                    static String identity(String text) {
                        return text;
                    }

                    static class Nested {
                        static Object template() {
                            return sql("b ${name}");
                        }
                    }

                    public static Object template() {
                        return sql(identity("a ${name}"));
                    }

                    public static Object nested() {
                        return Nested.template();
                    }

                    public static Object sibling() {
                        return Sibling.template();
                    }
                }

                class Sibling {
                    static Object template() {
                        String name = "Alice";
                        return sql("c ${name}");
                    }
                }
                """));
        assertEquals("own:a ${name}", result.invoke("app.Sample", "template"));
        assertEquals("own:b ${name}", result.invoke("app.Sample", "nested"));
        assertEquals(List.of(List.of("c ", ""), List.of("Alice")), result.invoke("app.Sample", "sibling"));
    }

    @Test
    void methodDeclaredInAnEnclosingClassTakesPrecedenceInsideAHole() {
        Result result = compile(new Source("app/Sample.java", """
                package app;

                import static st.orm.template.Templates.sql;

                import st.orm.template.Templates;

                public class Sample {
                    static Object sql(String text) {
                        return "own:" + text;
                    }

                    public static Object template() {
                        return Templates.sql("a ${sql(\\"b ${name}\\")} c ${Templates.sql(\\"d\\")}");
                    }
                }
                """));
        assertEquals(List.of("own:b ${name}", List.of(List.of("d"), List.of())),
                result.template("app.Sample").values());
    }

    @Test
    void rewrittenFormIsLeftAlone() {
        Template template = template("""
                sql(new String[] {"a ", ""}, new Object[] {name})""");
        assertEquals(List.of("a ", ""), template.fragments());
        assertEquals(List.of("Alice"), template.values());
    }

    @Test
    void templateInAGeneratedSourceIsRewritten() {
        Result result = compile(List.of(new GeneratingProcessor()), sample("""
                sql("a ${name}")"""));
        assertEquals(List.of("Alice"), result.template("app.Sample").values());
        assertEquals(List.of("generated"), result.template("app.Generated").values());
    }

    // Errors.

    @Test
    void argumentWithoutLiteralIsAnError() {
        Source source = sample("""
                sql(name)""");
        Diagnostic<? extends JavaFileObject> error = onlyError(compile(source));
        assertEquals("sql(...) has no string literal. SQL text is written as string literals; everything else is "
                + "bound as a value.", error.getMessage(null));
        assertPosition(source, "name)", error);
    }

    @Test
    void conditionalBetweenLiteralsIsAnError() {
        Diagnostic<? extends JavaFileObject> error = onlyError(compile(sample("""
                sql(age > 1 ? "a ${name}" : "b")""")));
        assertTrue(error.getMessage(null).startsWith("sql(...) has no string literal."));
    }

    @Test
    void methodCallThatBuildsTheTextIsAnError() {
        for (String expression : List.of(
                "sql(\"a %s\".formatted(name))",
                "sql(String.format(\"a %s\", name))",
                "sql(\"a \".concat(name))",
                "sql(new StringBuilder(\"a \").append(name).toString())")) {
            Diagnostic<? extends JavaFileObject> error = onlyError(compile(sample(expression)));
            assertTrue(error.getMessage(null).startsWith("sql(...) has no string literal."), expression);
        }
    }

    @Test
    void parenthesizedTemplateIsAnError() {
        Diagnostic<? extends JavaFileObject> error = onlyError(compile(sample("""
                sql(("a " + name))""")));
        assertTrue(error.getMessage(null).startsWith("sql(...) has no string literal."));
    }

    @Test
    void emptyHoleIsAnError() {
        Source source = sample("""
                sql("a ${name} b ${ } c")""");
        Diagnostic<? extends JavaFileObject> error = onlyError(compile(source));
        assertEquals("Empty ${} in the SQL template.", error.getMessage(null));
        assertPosition(source, "${ }", error);
    }

    @Test
    void unterminatedHoleIsAnError() {
        Source source = sample("""
                sql("a ${name} b ${name")""");
        Diagnostic<? extends JavaFileObject> error = onlyError(compile(source));
        assertEquals("Unterminated ${ in the SQL template. Write a literal ${ as \\\\${.", error.getMessage(null));
        assertPosition(source, "${name\"", error);
    }

    @Test
    void holeWithSyntaxErrorIsAnError() {
        Source source = sample("""
                sql("a ${name.length(} b")""");
        Diagnostic<? extends JavaFileObject> error = onlyError(compile(source));
        String message = error.getMessage(null);
        assertTrue(message.startsWith("Invalid expression in ${name.length(}: "), message);
        assertPosition(source, "${name.length(}", error);
    }

    @Test
    void holeWithIllegalCharacterIsAnError() {
        Diagnostic<? extends JavaFileObject> error = onlyError(compile(sample("""
                sql("a ${#} b")""")));
        assertTrue(error.getMessage(null).startsWith("Invalid expression in ${#}: "), error.getMessage(null));
    }

    @Test
    void holeWithTwoExpressionsIsAnError() {
        Source source = sample("""
                sql("a ${ name age } b")""");
        Diagnostic<? extends JavaFileObject> error = onlyError(compile(source));
        assertEquals("Invalid expression in ${name age}.", error.getMessage(null));
        assertPosition(source, "${ name age }", error);
    }

    @Test
    void everyInvalidHoleOfATemplateIsReported() {
        Result result = compile(sample("""
                sql("a ${} b " + name + " c ${ } d ${name")"""));
        assertEquals(List.of(
                "Empty ${} in the SQL template.",
                "Empty ${} in the SQL template.",
                "Unterminated ${ in the SQL template. Write a literal ${ as \\\\${."),
                result.errors().stream().map(error -> error.getMessage(null)).toList());
    }

    @Test
    void unknownNameInAHoleIsReportedWhereItIsWritten() {
        Source source = sample("""
                sql("WHERE name = ${name} AND age = ${agee + 1}")""");
        Diagnostic<? extends JavaFileObject> error = onlyError(compile(source));
        assertTrue(error.getMessage(null).contains("agee"), error.getMessage(null));
        assertPosition(source, "agee", error);
    }

    @Test
    void unknownNameInATextBlockHoleIsReportedWhereItIsWritten() {
        Source source = sample("""
                sql(\"""
                        SELECT *
                        FROM user
                        WHERE name = ${name}
                          AND age = ${name.size()}\""")""");
        Diagnostic<? extends JavaFileObject> error = onlyError(compile(source));
        assertTrue(error.getMessage(null).contains("size"), error.getMessage(null));
        assertPosition(source, ".size()", error);
    }

    @Test
    void unknownNameInATemplateInsideAHoleIsReportedWhereItIsWritten() {
        Source source = sample("""
                sql(\"""
                        SELECT * FROM ${sql("SELECT ${nmae}")} x\""")""");
        Diagnostic<? extends JavaFileObject> error = onlyError(compile(source));
        assertTrue(error.getMessage(null).contains("nmae"), error.getMessage(null));
        assertPosition(source, "nmae", error);
    }

    @Test
    void unknownNameInAHoleThatSpansLinesIsReportedAtTheHole() {
        Source source = sample("""
                sql(\"""
                        WHERE name = ${name
                                .size()}\""")""");
        Diagnostic<? extends JavaFileObject> error = onlyError(compile(source));
        assertTrue(error.getMessage(null).contains("size"), error.getMessage(null));
        assertPosition(source, "${name", error);
    }

    @Test
    void unknownNameInAHoleWithEscapesIsReportedAtTheLiteral() {
        Source source = sample("""
                sql("WHERE name = ${name.equals(\\"Alice\\") ? nmae : name}")""");
        Diagnostic<? extends JavaFileObject> error = onlyError(compile(source));
        assertTrue(error.getMessage(null).contains("nmae"), error.getMessage(null));
        assertPosition(source, "\"WHERE", error);
    }

    @Test
    void unknownNameInAHoleWrittenAcrossLiteralsIsReportedAtTheFirstLiteral() {
        Source source = sample("""
                sql(age + " = age AND name = $" + "{nmae}")""");
        Diagnostic<? extends JavaFileObject> error = onlyError(compile(source));
        assertTrue(error.getMessage(null).contains("nmae"), error.getMessage(null));
        assertPosition(source, "\" = age", error);
    }

    @Test
    void unknownNameInALiteralOpenedByAUnicodeEscapeIsReportedAtTheLiteral() {
        Source source = sample("""
                sql(\\u0022WHERE name = ${nmae}")""");
        Diagnostic<? extends JavaFileObject> error = onlyError(compile(source));
        assertTrue(error.getMessage(null).contains("nmae"), error.getMessage(null));
        assertPosition(source, "\\u0022WHERE", error);
    }

    @Test
    void literalClosedByAUnicodeEscapeIsScannedToTheEndOfTheFile() {
        Source source = new Source("app/Sample.java", """
                package app;

                import static st.orm.template.Templates.sql;

                public class Sample {
                    public static Object template() {
                        return sql("WHERE name = ${nmae}\\u0022);
                    }
                }
                // \\""".stripTrailing());
        Diagnostic<? extends JavaFileObject> error = onlyError(compile(source));
        assertTrue(error.getMessage(null).contains("nmae"), error.getMessage(null));
        assertPosition(source, "nmae", error);
    }

    @Test
    void textBlockClosedByUnicodeEscapesIsScannedToTheEndOfTheFile() {
        Source source = new Source("app/Sample.java", """
                package app;

                import static st.orm.template.Templates.sql;

                public class Sample {
                    public static Object template() {
                        return sql(\"""
                                WHERE name = ${nmae}\\u0022\\u0022\\u0022);
                    }
                }
                // \"""");
        Diagnostic<? extends JavaFileObject> error = onlyError(compile(source.stripped()));
        assertTrue(error.getMessage(null).contains("nmae"), error.getMessage(null));
        assertPosition(source, "nmae", error);
    }

    // The plugin itself.

    @Test
    void pluginIsNamedAndStartsOnItsOwn() {
        StormTemplatePlugin plugin = new StormTemplatePlugin();
        assertEquals("StormTemplates", plugin.getName());
        assertTrue(plugin.autoStart());
    }

    @Test
    void missingExportsAreReportedOncePerBuild() {
        Predicate<String> exported = packageName -> packageName.equals("com.sun.tools.javac.api");
        Result result = compile(new StormTemplatePlugin(exported), List.of(),
                sample("""
                        sql("a ${name}")"""),
                new Source("app/Second.java", """
                        package app;

                        import static st.orm.template.Templates.sql;

                        public class Second {
                            public static Object template() {
                                return sql("b");
                            }
                        }
                        """));
        Diagnostic<? extends JavaFileObject> error = onlyError(result);
        assertEquals("Storm rewrites sql(...) through the compiler's syntax tree, which the JVM that runs the "
                + "compiler does not export to the plugin. Start that JVM with:"
                + " --add-exports=jdk.compiler/com.sun.tools.javac.code=ALL-UNNAMED"
                + " --add-exports=jdk.compiler/com.sun.tools.javac.parser=ALL-UNNAMED"
                + " --add-exports=jdk.compiler/com.sun.tools.javac.tree=ALL-UNNAMED"
                + " --add-exports=jdk.compiler/com.sun.tools.javac.util=ALL-UNNAMED"
                + ". See https://orm.st/string-templates for setup instructions.", error.getMessage(null));
    }

    @Test
    void fileWithoutTemplatesCompilesWithoutExports() {
        Result result = compile(new StormTemplatePlugin(packageName -> false), List.of(),
                new Source("app/Plain.java", """
                        package app;

                        public class Plain {
                            public static Object template() {
                                return "${name}";
                            }
                        }
                        """));
        assertEquals("${name}", result.invoke("app.Plain", "template"));
    }

    @Test
    void unreadableSourceFailsTheBuild() {
        Source source = sample("""
                sql("a ${name}")""");
        RuntimeException exception = assertThrows(RuntimeException.class,
                () -> compile(null, List.of(), true, List.of(), List.of(TEMPLATES, source)));
        Throwable cause = exception;
        while (cause != null && !(cause instanceof UncheckedIOException)) {
            cause = cause.getCause();
        }
        assertInstanceOf(UncheckedIOException.class, cause);
    }

    // Harness.

    /** A source file by its path relative to the source root. */
    private record Source(String path, String code) {

        Source stripped() {
            return new Source(path, code.stripTrailing());
        }
    }

    // Checks of the SQL text.

    private static final String VALUE_IN_LITERAL = "This value is interpolated inside a SQL string literal";

    @Test
    void valueInsideSqlLiteralIsAnError() {
        Source source = sample("""
                sql(\"""
                        SELECT 'a' -- the user's row
                        WHERE name = '${name}' AND age = ${age}\""")""");
        Diagnostic<? extends JavaFileObject> error = onlyError(compile(source));
        assertTrue(error.getMessage(null).contains(VALUE_IN_LITERAL), error.getMessage(null));
        assertPosition(source, "${name}", error);
    }

    @Test
    void operandInsideSqlLiteralIsAnError() {
        Source source = sample("sql(\"WHERE name LIKE '%\" + name + \"%' AND age = \" + age)");
        Diagnostic<? extends JavaFileObject> error = onlyError(compile(source));
        assertTrue(error.getMessage(null).contains(VALUE_IN_LITERAL), error.getMessage(null));
        assertPosition(source, "name + \"%'", error);
    }

    @Test
    void valueInsideSqlLiteralIsReportedInATemplateInsideAHole() {
        Source source = sample("sql(\"WHERE ${sql(\\\"name = '${name}'\\\")}\")");
        Diagnostic<? extends JavaFileObject> error = onlyError(compile(source));
        assertTrue(error.getMessage(null).contains(VALUE_IN_LITERAL), error.getMessage(null));
    }

    @Test
    void valueInsideSqlLiteralIsTheOnlyErrorOfItsStatement() {
        Source source = statement("orm.query(sql(\"SELECT ('${name}'\"))");
        Diagnostic<? extends JavaFileObject> error = statementError(source);
        assertTrue(error.getMessage(null).contains(VALUE_IN_LITERAL), error.getMessage(null));
        assertPosition(source, "${name}", error);
    }

    @Test
    void valueThatMayWriteTextInsideSqlLiteralIsAccepted() {
        for (String value : List.of("any", "row", "null", "generic", "sql(\"a\")", "User.class")) {
            assertAccepted("orm.where(sql(\"note = '${" + value.replace("\"", "\\\"") + "}'\"))");
            assertAccepted("orm.where(sql(\"note = '\" + " + value + " + \"'\"))");
            assertAccepted("orm.query(sql(\"SELECT '${" + value.replace("\"", "\\\"") + "}'\"))");
        }
    }

    @Test
    void valueInsideSqlLiteralGetsNoErrorWhereItDoesNotCompile() {
        String error = statementError(statement("orm.where(sql(\"name = '${missing}'\"))")).getCode();
        assertTrue(error.startsWith("compiler.err.cant"), error);
    }

    /** Stands in for the interface that declares {@code query}. */
    private static final Source QUERY_TEMPLATE = new Source("st/orm/template/QueryTemplate.java", """
            package st.orm.template;

            public class QueryTemplate {
                public Object query(Object template) { return template; }
                public Object query(Object template, int limit) { return template; }
                public Object where(Object template) { return template; }
            }
            """);

    /** A class that passes a template to a method of {@code QueryTemplate} or of its own. */
    private static Source statement(String call) {
        return new Source("app/Statement.java", """
                package app;

                import static st.orm.template.Templates.sql;

                import java.time.LocalDate;
                import java.util.List;
                import st.orm.template.QueryTemplate;

                public class Statement {
                    record User(int id) {}
                    enum Status { ACTIVE }

                    static Object query(Object template) { return template; }

                    static <E extends Number> Object run(QueryTemplate orm, String name, int age, Object any, E generic,
                            LocalDate date, List<Integer> ids, Record row, byte[] bytes) {
                        return @call@;
                    }
                }
                """.replace("@call@", call.stripTrailing()));
    }

    private Diagnostic<? extends JavaFileObject> statementError(Source source) {
        return onlyError(compile(QUERY_TEMPLATE, source));
    }

    private void assertAccepted(String call) {
        assertEquals(List.of(), compile(QUERY_TEMPLATE, statement(call)).errors(), call);
    }

    @Test
    void openParenthesisInStatementIsAnError() {
        Source source = statement("""
                orm.query(sql(\"""
                        SELECT ${User.class}
                        FROM ${User.class}
                        WHERE f(id) = ${age} AND (name = ${name}
                        \"""))""");
        Diagnostic<? extends JavaFileObject> error = statementError(source);
        assertEquals("This parenthesis is not closed in the SQL statement.", error.getMessage(null));
        assertPosition(source, "(name = ", error);
    }

    @Test
    void surplusParenthesisInStatementIsAnError() {
        Source source = statement("orm.query(sql(\"SELECT 1 WHERE a = ${age}) AND \\\"b\\\" = 1\"))");
        Diagnostic<? extends JavaFileObject> error = statementError(source);
        assertTrue(error.getMessage(null).startsWith("This parenthesis closes nothing"), error.getMessage(null));
        assertPosition(source, ") AND", error);
    }

    @Test
    void openQuoteAndCommentInStatementAreErrors() {
        Source quote = statement("orm.query(sql(\"SELECT ${age}, 'a\"))");
        assertPosition(quote, "'a", statementError(quote));
        Source comment = statement("orm.query(sql(\"SELECT ${age} /* a\"))");
        assertPosition(comment, "/* a", statementError(comment));
    }

    @Test
    void errorInConcatenatedStatementIsReportedAtItsLiteral() {
        Source source = statement("orm.query(sql(\"SELECT \" + age + \", (\" + name))");
        assertPosition(source, "(\" + name", statementError(source));
        Source joined = statement("orm.query(sql(\"SELECT \" + age + \", 1\" + \", (2\"))");
        assertPosition(joined, ", 1\"", statementError(joined));
    }

    @Test
    void valuesThatHoldNoSqlOfTheirOwnAreChecked() {
        for (String value : List.of(
                "name", "age", "generic.intValue()", "date", "ids", "Status.ACTIVE", "User.class", "new User(1)", "bytes",
                "new Integer[0]", "java.sql.Date.valueOf(date)", "new java.sql.Time(0)", "new java.sql.Timestamp(0)",
                "new java.util.Date()", "java.util.Calendar.getInstance()", "java.time.Instant.now()",
                "java.time.Duration.ZERO", "java.nio.ByteBuffer.allocate(1)", "java.util.UUID.randomUUID()",
                "java.math.BigDecimal.ONE", "'a'", "true")) {
            Source source = statement("orm.query(sql(\"SELECT (${" + value + "}\"))");
            assertPosition(source, "(${", statementError(source));
        }
    }

    @Test
    void valuesThatMayHoldSqlLeaveTheStatementUnchecked() {
        for (String value : List.of("any", "row", "null", "generic", "sql(\"1)\")")) {
            assertAccepted("orm.query(sql(\"SELECT (${" + value.replace("\"", "\\\"") + "}\"))");
        }
    }

    @Test
    void templateThatIsNoStatementIsNotCheckedForParentheses() {
        assertAccepted("sql(\"(a = ${age}\")");
        assertAccepted("orm.where(sql(\"(a = ${age}\"))");
        assertAccepted("query(sql(\"(a = ${age}\"))");
        assertAccepted("orm.query(sql(\"(a = ${age}\"), 1)");
        assertAccepted("orm.query(\"(a = \" + age)");
        assertAccepted("orm.query(String.valueOf(age))");
    }

    @Test
    void completeStatementCompiles() {
        assertAccepted("""
                orm.query(sql(\"""
                        SELECT COUNT(*), ':(' -- the first (
                        FROM ${User.class}
                        WHERE (id IN (${ids}) OR created > ${date})
                        \"""))""");
    }

    @Test
    void statementThatDoesNotCompileGetsNoFurtherError() {
        for (String call : List.of(
                "orm.query(sql(\"SELECT (${missing}\"))",
                "orm.query(sql(\"SELECT (${age.missing()}\"))",
                "missing.query(sql(\"SELECT (${age}\"))",
                "orm.missing().query(sql(\"SELECT (${age}\"))",
                "orm.query(sql(\"SELECT (${new Missing()}\"))")) {
            String error = statementError(statement(call)).getCode();
            assertTrue(error.startsWith("compiler.err.cant"), () -> call + ": " + error);
        }
    }

    @Test
    void statementInLambdaAndNestedClassIsChecked() {
        Source source = statement("""
                new Object() {
                    java.util.function.Supplier<Object> supplier = () -> orm.query(sql("SELECT (${age}"));
                }""");
        assertPosition(source, "(${age}", statementError(source));
    }

    /** The fragments and values that the stand-in {@code Templates} received. */
    private record Template(List<String> fragments, List<Object> values) {

        List<String> described() {
            return values.stream().map(String::valueOf).toList();
        }
    }

    private record Result(List<Diagnostic<? extends JavaFileObject>> diagnostics, Path classes) {

        List<Diagnostic<? extends JavaFileObject>> errors() {
            return diagnostics.stream().filter(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.ERROR).toList();
        }

        Object invoke(String className, String method) {
            assertEquals(List.of(), errors());
            try (URLClassLoader loader = new URLClassLoader(new URL[] {classes.toUri().toURL()})) {
                return loader.loadClass(className).getMethod(method).invoke(null);
            } catch (ReflectiveOperationException | IOException e) {
                throw new AssertionError(e);
            }
        }

        @SuppressWarnings("unchecked")
        Template template(String className) {
            List<Object> template = (List<Object>) invoke(className, "template");
            return new Template((List<String>) template.get(0), (List<Object>) template.get(1));
        }
    }

    /** A class whose {@code template()} method returns the given expression. */
    private static Source sample(String expression) {
        return new Source("app/Sample.java", """
                package app;

                import static st.orm.template.Templates.sql;

                import java.util.List;

                public class Sample {
                    public record User(int id) {}

                    public static final String ACTIVE = "active";

                    public static Object template() {
                        String name = "Alice";
                        int age = 18;
                        return @expression@;
                    }
                }
                """.replace("@expression@", expression.stripTrailing()));
    }

    private Template template(String expression) {
        return compile(sample(expression)).template("app.Sample");
    }

    private Result compile(Source... sources) {
        return compile(List.of(), sources);
    }

    private Result compile(List<Processor> processors, Source... sources) {
        return compile(null, processors, sources);
    }

    private Result compile(StormTemplatePlugin plugin, List<Processor> processors, Source... sources) {
        List<Source> all = new ArrayList<>(List.of(TEMPLATES));
        all.addAll(List.of(sources));
        return compile(plugin, processors, false, List.of(), all);
    }

    private Result compileWithOption(String option, Source source) {
        return compile(null, List.of(), false, List.of(option), List.of(TEMPLATES, source));
    }

    /**
     * Compiles the sources.
     *
     * @param plugin the plugin to start by hand, or {@code null} to let the compiler find the plugin on its class path,
     *               the way a build does.
     * @param processors annotation processors to run.
     * @param unreadable whether reading a source a second time fails.
     * @param compilerOptions further options for the compiler.
     * @param sources the sources.
     */
    private Result compile(
            StormTemplatePlugin plugin,
            List<Processor> processors,
            boolean unreadable,
            List<String> compilerOptions,
            List<Source> sources
    ) {
        try {
            Path classes = Files.createDirectories(directory.resolve("classes"));
            URL pluginClasses = StormTemplatePlugin.class.getProtectionDomain().getCodeSource().getLocation();
            List<String> options = new ArrayList<>(List.of(
                    "-d", classes.toString(),
                    "-classpath", Path.of(pluginClasses.toURI()).toString()));
            options.addAll(compilerOptions);
            if (plugin != null) {
                // A processor path without services keeps the compiler from starting a second plugin.
                Path empty = Files.createDirectories(directory.resolve("empty"));
                options.addAll(List.of("-processorpath", empty.toString()));
            }
            DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
            List<JavaFileObject> files = sources.stream().map(source -> file(source, unreadable)).toList();
            JavacTask task = (JavacTask) ToolProvider.getSystemJavaCompiler()
                    .getTask(null, null, diagnostics, options, null, files);
            if (!processors.isEmpty()) {
                task.setProcessors(processors);
            }
            if (plugin != null) {
                plugin.init(task);
            }
            task.call();
            return new Result(diagnostics.getDiagnostics(), classes);
        } catch (IOException | URISyntaxException e) {
            throw new AssertionError(e);
        }
    }

    private static JavaFileObject file(Source source, boolean unreadable) {
        return new SimpleJavaFileObject(URI.create("string:///" + source.path()), JavaFileObject.Kind.SOURCE) {
            private int reads;

            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) throws IOException {
                if (unreadable && source.code().contains("sql(\"") && ++reads > 1) {
                    throw new IOException("unreadable");
                }
                return source.code();
            }
        };
    }

    private static Diagnostic<? extends JavaFileObject> onlyError(Result result) {
        assertEquals(1, result.errors().size(), () -> String.valueOf(result.errors()));
        return result.errors().get(0);
    }

    /** Asserts that the diagnostic points at the first occurrence of the marker in the source. */
    private static void assertPosition(Source source, String marker, Diagnostic<? extends JavaFileObject> diagnostic) {
        int offset = source.code().indexOf(marker);
        assertFalse(offset < 0, marker);
        String before = source.code().substring(0, offset);
        long line = before.chars().filter(character -> character == '\n').count() + 1;
        long column = offset - before.lastIndexOf('\n');
        assertEquals(line + ":" + column, diagnostic.getLineNumber() + ":" + diagnostic.getColumnNumber());
    }

    /** Generates a class that holds a template of its own, in the first round. */
    @SupportedAnnotationTypes("*")
    private static final class GeneratingProcessor extends AbstractProcessor {
        private boolean generated;

        @Override
        public SourceVersion getSupportedSourceVersion() {
            return SourceVersion.latestSupported();
        }

        @Override
        public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
            if (!generated) {
                generated = true;
                try (Writer writer = processingEnv.getFiler().createSourceFile("app.Generated").openWriter()) {
                    writer.write("""
                            package app;

                            import static st.orm.template.Templates.sql;

                            public class Generated {
                                public static Object template() {
                                    String name = "generated";
                                    return sql("a ${name}");
                                }
                            }
                            """);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
            return false;
        }
    }
}
