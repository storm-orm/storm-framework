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

import java.util.List;
import org.junit.jupiter.api.Test;
import st.orm.java.plugin.TemplateText.Hole;
import st.orm.java.plugin.TemplateText.Holes;

class TemplateTextTest {

    @Test
    void textWithoutHolesHasNone() {
        assertEquals(new Holes(List.of(), List.of(), -1), TemplateText.scan("SELECT * FROM user WHERE price > $1"));
    }

    @Test
    void emptyTextHasNoHoles() {
        assertEquals(new Holes(List.of(), List.of(), -1), TemplateText.scan(""));
    }

    @Test
    void dollarAtTheEndIsText() {
        assertEquals(new Holes(List.of(), List.of(), -1), TemplateText.scan("cost in $"));
    }

    @Test
    void holeIsFoundWithItsOffsets() {
        Holes holes = TemplateText.scan("WHERE id = ${id}");
        assertEquals(new Holes(List.of(new Hole(11, 16, "id")), List.of(), -1), holes);
        assertEquals(13, holes.holes().get(0).expressionStart());
    }

    @Test
    void holesAreFoundInOrder() {
        Holes holes = TemplateText.scan("${a} = ${b}${c}");
        assertEquals(
                List.of(new Hole(0, 4, "a"), new Hole(7, 11, "b"), new Hole(11, 15, "c")),
                holes.holes());
    }

    @Test
    void bracesNestInsideHole() {
        Holes holes = TemplateText.scan("IN ${ids.stream().map(id -> { return id; }).toList()} AND x");
        assertEquals(List.of("ids.stream().map(id -> { return id; }).toList()"),
                holes.holes().stream().map(Hole::expression).toList());
    }

    @Test
    void braceInsideStringLiteralDoesNotCloseHole() {
        Holes holes = TemplateText.scan("= ${label(\"}\")} AND y");
        assertEquals(List.of("label(\"}\")"), holes.holes().stream().map(Hole::expression).toList());
    }

    @Test
    void braceInsideCharacterLiteralDoesNotCloseHole() {
        Holes holes = TemplateText.scan("= ${'}'}");
        assertEquals(List.of("'}'"), holes.holes().stream().map(Hole::expression).toList());
    }

    @Test
    void escapedQuoteDoesNotCloseStringLiteral() {
        Holes holes = TemplateText.scan("= ${label(\"\\\"}\")}");
        assertEquals(List.of("label(\"\\\"}\")"), holes.holes().stream().map(Hole::expression).toList());
    }

    @Test
    void holeWithoutClosingBraceIsUnterminated() {
        assertEquals(new Holes(List.of(new Hole(0, 4, "a")), List.of(), 9), TemplateText.scan("${a} AND ${b"));
    }

    @Test
    void holeWithUnclosedStringLiteralIsUnterminated() {
        assertEquals(new Holes(List.of(), List.of(), 2), TemplateText.scan("= ${\"abc}"));
    }

    @Test
    void holeEndingInEscapeIsUnterminated() {
        assertEquals(new Holes(List.of(), List.of(), 0), TemplateText.scan("${\"abc\\"));
    }

    @Test
    void backslashKeepsHoleOpenerText() {
        String text = "a \\${b} c ${d} e \\${f";
        Holes holes = TemplateText.scan(text);
        assertEquals(new Holes(List.of(new Hole(10, 14, "d")), List.of(2, 17), -1), holes);
        assertEquals("a ${b} c ", holes.sql(text, 0, 10));
        assertEquals(" e ${f", holes.sql(text, 14, text.length()));
    }

    @Test
    void backslashElsewhereIsText() {
        String text = "a \\ b \\$ c";
        Holes holes = TemplateText.scan(text);
        assertEquals(new Holes(List.of(), List.of(), -1), holes);
        assertEquals(text, holes.sql(text, 0, text.length()));
    }
}
