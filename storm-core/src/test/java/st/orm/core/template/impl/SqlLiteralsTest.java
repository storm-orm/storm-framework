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
package st.orm.core.template.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static st.orm.core.spi.Providers.getSqlDialect;

import java.nio.ByteBuffer;
import java.util.List;
import org.junit.jupiter.api.Test;
import st.orm.core.template.SqlTemplate.NamedParameter;
import st.orm.core.template.SqlTemplate.Parameter;
import st.orm.core.template.SqlTemplate.PositionalParameter;

/**
 * Tests rendering database values as literals and inlining them into a statement, which is what makes a logged
 * statement runnable in a database console.
 */
public class SqlLiteralsTest {

    private static String inline(String statement, List<Parameter> parameters) {
        return SqlLiterals.inline(statement, parameters, getSqlDialect());
    }

    private static Parameter positional(int position, Object value) {
        return new PositionalParameter(position, value);
    }

    @Test
    public void nullRendersAsSqlNull() {
        assertEquals("NULL", SqlLiterals.toLiteral(null, getSqlDialect()));
    }

    @Test
    public void numbersRenderUnquoted() {
        assertEquals("42", SqlLiterals.toLiteral(42, getSqlDialect()));
        assertEquals("42", SqlLiterals.toLiteral(42L, getSqlDialect()));
    }

    @Test
    public void stringsAreQuotedAndEscaped() {
        assertEquals("'O''Hara'", SqlLiterals.toLiteral("O'Hara", getSqlDialect()));
        assertEquals("'a\\b'", SqlLiterals.toLiteral("a\\b", getSqlDialect()));
    }

    @Test
    public void bytesRenderAsABinaryLiteral() {
        var bytes = ByteBuffer.wrap(new byte[]{1, 2, (byte) 0xAB});
        bytes.get();
        assertEquals("X'02ab'", SqlLiterals.toLiteral(bytes, getSqlDialect()));
        assertEquals(1, bytes.position());
    }

    @Test
    public void positionalPlaceholdersAreReplacedInOrder() {
        assertEquals("SELECT * FROM city WHERE name = 'Rome' AND id = 7",
                inline("SELECT * FROM city WHERE name = ? AND id = ?",
                        List.of(positional(1, "Rome"), positional(2, 7))));
    }

    @Test
    public void namedPlaceholdersAreReplacedByName() {
        assertEquals("SELECT * FROM city WHERE name = 'Rome' AND id = 7",
                inline("SELECT * FROM city WHERE name = :name AND id = :id",
                        List.of(new NamedParameter("name", "Rome"), new NamedParameter("id", 7))));
    }

    @Test
    public void placeholdersInsideStringLiteralsAreLeftAlone() {
        // A quoted value carrying a placeholder character is part of the statement, not a placeholder.
        assertEquals("SELECT '?' , 'a:b' FROM city WHERE id = 7",
                inline("SELECT '?' , 'a:b' FROM city WHERE id = ?", List.of(positional(1, 7))));
    }

    @Test
    public void quotedValuesDoNotConsumeParameters() {
        // The first ? is inside quotes, so the parameter belongs to the second.
        assertEquals("SELECT '?' FROM city WHERE id = 7",
                inline("SELECT '?' FROM city WHERE id = ?", List.of(positional(1, 7))));
    }

    @Test
    public void castOperatorIsNotMistakenForANamedPlaceholder() {
        assertEquals("SELECT id::text FROM city WHERE name = 'Rome'",
                inline("SELECT id::text FROM city WHERE name = :name",
                        List.of(new NamedParameter("name", "Rome"))));
    }

    @Test
    public void unmatchedPlaceholdersAreLeftAsTheyAre() {
        // Reporting the wrong value would be worse than reporting an unresolved placeholder.
        assertEquals("SELECT * FROM city WHERE name = 'Rome' AND id = ?",
                inline("SELECT * FROM city WHERE name = ? AND id = ?",
                        List.of(positional(1, "Rome"))));
        assertEquals("SELECT * FROM city WHERE id = :missing",
                inline("SELECT * FROM city WHERE id = :missing",
                        List.of(new NamedParameter("other", 1))));
    }

    @Test
    public void anEscapedQuoteInsideAValueDoesNotUnbalanceTheScan() {
        assertEquals("SELECT 'it''s' FROM city WHERE id = 7",
                inline("SELECT 'it''s' FROM city WHERE id = ?", List.of(positional(1, 7))));
    }

    @Test
    public void commentsAndQuotedIdentifiersKeepTheirText() {
        assertEquals("SELECT \"owner's?\" -- the user's row?\nFROM city /* :id */ WHERE id = 7 AND name = 'Rome'",
                inline("SELECT \"owner's?\" -- the user's row?\nFROM city /* :id */ WHERE id = ? AND name = ?",
                        List.of(positional(1, 7), positional(2, "Rome"))));
    }

    @Test
    public void aCommentMarkerInsideAStringLiteralIsText() {
        assertEquals("SELECT '--' FROM city WHERE id = 7",
                inline("SELECT '--' FROM city WHERE id = ?", List.of(positional(1, 7))));
    }
}
