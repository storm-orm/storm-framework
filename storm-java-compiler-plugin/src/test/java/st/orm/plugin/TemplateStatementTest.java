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

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import st.orm.plugin.TemplateStatement.Problem;

class TemplateStatementTest {

    private static final List<String> INTEGER = List.of("java.lang.Integer", "java.lang.Number", "java.lang.Object");

    private static Optional<Integer> offset(TemplateStatement statement, String source) {
        return statement.findProblem(source).map(Problem::offset);
    }

    private static Optional<String> message(String sql) {
        TemplateStatement statement = new TemplateStatement();
        statement.addText(sql, 0, sql.length());
        return statement.findProblem(sql).map(Problem::message);
    }

    @Test
    void problemIsLocatedInItsText() {
        String source = "\"a = ${id} AND (b = ${id}\"";
        TemplateStatement statement = new TemplateStatement();
        statement.addText("a = ", 1, 5);
        statement.addValue(INTEGER);
        statement.addText(" AND (b = ", 10, 20);
        statement.addValue(INTEGER);
        assertEquals(Optional.of(source.indexOf('(')), offset(statement, source));
    }

    @Test
    void problemIsLocatedByRankWhereTheTextIsWrittenDifferently() {
        String source = "\\tf(a)\\n  AND (b";
        TemplateStatement statement = new TemplateStatement();
        statement.addText("\tf(a)\nAND (b", 0, source.length());
        assertEquals(Optional.of(source.lastIndexOf('(')), offset(statement, source));
    }

    @Test
    void problemIsLocatedAtTheTextWhereItsCharacterIsNotFound() {
        TemplateStatement escaped = new TemplateStatement();
        escaped.addText("f(a) (b", 3, 12);
        assertEquals(Optional.of(3), offset(escaped, "   f(a) \\50b "));
        TemplateStatement unlocated = new TemplateStatement();
        unlocated.addText("(b", -1, -1);
        assertEquals(Optional.of(-1), offset(unlocated, "(b"));
        TemplateStatement unreadable = new TemplateStatement();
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
            TemplateStatement statement = new TemplateStatement();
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
            TemplateStatement statement = new TemplateStatement();
            statement.addText("WHERE (id = ", 0, 12);
            statement.addValue(types);
            assertEquals(Optional.of(6), offset(statement, "WHERE (id = "), types::toString);
        }
    }

    @Test
    void valueInsideLiteralLeavesTheStatementUnchecked() {
        TemplateStatement statement = new TemplateStatement();
        statement.addText("WHERE name = '", 0, 14);
        statement.addValue(INTEGER);
        assertEquals(Optional.empty(), offset(statement, "WHERE name = '"));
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
