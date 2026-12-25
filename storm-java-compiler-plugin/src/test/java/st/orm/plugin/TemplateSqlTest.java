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
package st.orm.plugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import st.orm.plugin.TemplateSql.Problem;

class TemplateSqlTest {

    private static final List<String> INTEGER = List.of("java.lang.Integer", "java.lang.Number", "java.lang.Object");

    private static Optional<Integer> offset(TemplateSql statement, String source) {
        return statement.findProblem(source).map(Problem::offset);
    }

    private static Optional<String> message(String sql) {
        TemplateSql statement = new TemplateSql();
        statement.addText(sql, 0, sql.length());
        return statement.findProblem(sql).map(Problem::message);
    }

    @Test
    void problemIsLocatedInItsText() {
        String source = "\"a = ${id} AND (b = ${id}\"";
        TemplateSql statement = new TemplateSql();
        statement.addText("a = ", 1, 5);
        statement.addValue(INTEGER);
        statement.addText(" AND (b = ", 10, 20);
        statement.addValue(INTEGER);
        assertEquals(Optional.of(source.indexOf('(')), offset(statement, source));
    }

    @Test
    void problemIsLocatedByRankWhereTheTextIsWrittenDifferently() {
        String source = "\\tf(a)\\n  AND (b";
        TemplateSql statement = new TemplateSql();
        statement.addText("\tf(a)\nAND (b", 0, source.length());
        assertEquals(Optional.of(source.lastIndexOf('(')), offset(statement, source));
    }

    @Test
    void problemIsLocatedAtTheTextWhereItsCharacterIsNotFound() {
        TemplateSql escaped = new TemplateSql();
        escaped.addText("f(a) (b", 3, 12);
        assertEquals(Optional.of(3), offset(escaped, "   f(a) \\50b "));
        TemplateSql unlocated = new TemplateSql();
        unlocated.addText("(b", -1, -1);
        assertEquals(Optional.of(-1), offset(unlocated, "(b"));
        TemplateSql unreadable = new TemplateSql();
        unreadable.addText("(b", 4, 6);
        assertEquals(Optional.of(4), offset(unreadable, ""));
    }

    @Test
    void valueOfUnknownContentLeavesTheStatementUnchecked() {
        for (List<String> types : List.of(
                List.<String>of(),
                List.of("java.lang.Object"),
                List.of("java.lang.Record", "java.lang.Object"),
                List.of("kotlin.Any"),
                List.of("st.orm.Element", "java.lang.Object"),
                List.of("st.orm.template.Template", "java.lang.Object"),
                List.of("app.Custom", "java.lang.Object", "st.orm.Element"))) {
            TemplateSql statement = new TemplateSql();
            statement.addText("WHERE (id = ", 0, 12);
            statement.addValue(types);
            statement.addValue(INTEGER);
            assertEquals(Optional.empty(), offset(statement, "WHERE (id = "));
        }
    }

    @Test
    void valueThatIsBoundLeavesTheStatementChecked() {
        for (List<String> types : List.of(
                INTEGER,
                List.of("java.sql.Date", "java.util.Date", "java.lang.Object"),
                List.of("byte[]"),
                List.of("app.Money", "java.lang.Record", "java.lang.Object"),
                List.of("app.User", "java.lang.Record", "st.orm.Entity", "st.orm.Data"),
                List.of("st.orm.Metamodel", "java.lang.Object", "st.orm.Navigable"))) {
            TemplateSql statement = new TemplateSql();
            statement.addText("WHERE (id = ", 0, 12);
            statement.addValue(types);
            assertEquals(Optional.of(6), offset(statement, "WHERE (id = "), types::toString);
        }
    }

    @Test
    void boundValueInsideLiteralIsAnError() {
        for (List<String> types : List.of(
                INTEGER,
                List.of("java.lang.String", "java.lang.Object"),
                List.of("byte[]"),
                List.of("app.Money", "java.lang.Record", "java.lang.Object"),
                List.of("app.User", "java.lang.Record", "st.orm.Entity", "st.orm.Data"),
                List.of("st.orm.Ref", "java.lang.Object"),
                List.of("st.orm.BindVars", "java.lang.Object"))) {
            TemplateSql statement = new TemplateSql();
            statement.addText("WHERE (name = '", 0, 15);
            Optional<String> error = statement.addValue(types);
            assertTrue(error.orElseThrow().startsWith("This value is interpolated inside a SQL string literal"));
            assertEquals(Optional.empty(), offset(statement, "WHERE (name = '"), types::toString);
        }
    }

    @Test
    void valueThatMayWriteTextInsideLiteralIsNoError() {
        for (List<String> types : List.of(
                List.<String>of(),
                List.of("java.lang.Object"),
                List.of("java.lang.Record", "java.lang.Object"),
                List.of("kotlin.Any"),
                List.of("st.orm.Element", "java.lang.Object"),
                List.of("st.orm.template.Template", "java.lang.Object"),
                List.of("app.Custom", "java.lang.Object", "st.orm.Element"))) {
            TemplateSql statement = new TemplateSql();
            statement.addText("WHERE (name = '", 0, 15);
            assertEquals(Optional.empty(), statement.addValue(types), types::toString);
            statement.addText("'", 20, 21);
            assertEquals(Optional.empty(), offset(statement, "WHERE (name = '"), types::toString);
        }
    }

    @Test
    void nameInsideLiteralIsNoErrorAndLeavesTheStatementChecked() {
        for (List<String> types : List.of(
                List.of("java.lang.Class", "java.lang.Object"),
                List.of("kotlin.reflect.KClass", "kotlin.Any"),
                List.of("st.orm.Metamodel", "java.lang.Object", "st.orm.Navigable"))) {
            TemplateSql statement = new TemplateSql();
            statement.addText("WHERE (name = '", 0, 15);
            assertEquals(Optional.empty(), statement.addValue(types), types::toString);
            statement.addText("'", 20, 21);
            assertEquals(Optional.of(6), offset(statement, "WHERE (name = '"), types::toString);
        }
    }

    @Test
    void valueOutsideLiteralIsNoError() {
        TemplateSql statement = new TemplateSql();
        statement.addText("WHERE name = 'a' AND id = ", 0, 26);
        assertEquals(Optional.empty(), statement.addValue(INTEGER));
    }

    @Test
    void messageNamesWhatIsOpen() {
        assertEquals(Optional.empty(), message("SELECT 1"));
        assertEquals(Optional.of("This parenthesis is not closed in the SQL statement."), message("SELECT (1"));
        assertEquals(Optional.of("This parenthesis closes nothing: the SQL statement has no open one before it."),
                message("SELECT 1)"));
        assertEquals(Optional.of("This quote opens a SQL string literal that is not closed."), message("SELECT 'a"));
        assertEquals(Optional.of("This quote opens a SQL identifier that is not closed."), message("SELECT \"a"));
        assertEquals(Optional.of("This SQL comment is not closed."), message("SELECT 1 /* a"));
    }
}
