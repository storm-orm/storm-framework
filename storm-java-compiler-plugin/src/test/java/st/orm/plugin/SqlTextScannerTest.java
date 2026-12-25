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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import st.orm.plugin.SqlTextScanner.Fault;
import st.orm.plugin.SqlTextScanner.Finding;

class SqlTextScannerTest {

    /** Reads the fragments with a value between each two of them. */
    private static SqlTextScanner scan(String... fragments) {
        SqlTextScanner scanner = new SqlTextScanner();
        for (int index = 0; index < fragments.length; index++) {
            if (index > 0) {
                scanner.isInsideLiteral();
            }
            scanner.append(fragments[index]);
        }
        return scanner;
    }

    private static void assertInside(String... fragments) {
        assertTrue(scan(fragments).isInsideLiteral(), () -> Arrays.toString(fragments));
    }

    private static void assertOutside(String... fragments) {
        assertFalse(scan(fragments).isInsideLiteral(), () -> Arrays.toString(fragments));
    }

    private static void assertFault(Fault fault, int position, String... fragments) {
        assertEquals(Optional.of(new Finding(fault, position)), scan(fragments).findFault());
    }

    private static void assertNoFault(String... fragments) {
        assertEquals(Optional.empty(), scan(fragments).findFault(), () -> Arrays.toString(fragments));
    }

    // Values inside a literal.

    @Test
    void openQuoteIsLiteral() {
        assertInside("WHERE name = '");
        assertInside("WHERE name LIKE '%");
        assertInside("WHERE name = 'a' AND city = '");
        assertInside("WHERE id = ", " AND name = '");
    }

    @Test
    void closedQuoteIsNoLiteral() {
        assertOutside("WHERE name = ");
        assertOutside("WHERE mark = '?' AND id = ");
        assertOutside("WHERE name = '", "' AND id = ");
    }

    @Test
    void doubledQuoteStaysInLiteral() {
        assertInside("WHERE name = 'it''s ");
        assertOutside("WHERE name = 'it''s' AND id = ");
        assertOutside("WHERE name = '' AND id = ");
    }

    @Test
    void quotesInCommentsDoNotCount() {
        assertOutside("-- the user's row\nWHERE id = ");
        assertInside("-- the user's row\nWHERE name = '");
        assertInside("WHERE total = 5 - 3 AND name = '");
        assertOutside("# the user's row\nWHERE id = ");
        assertOutside("/* the user's\nrow */ WHERE id = ");
        assertInside("/* the user's row */ WHERE name = '");
        assertInside("WHERE total = 6 / 3 AND name = '");
        assertOutside("/* a /* nested */ user's */ WHERE id = ");
        assertOutside("/* id ", " of the user's row */ WHERE id = ");
    }

    @Test
    void quotesInQuotedIdentifiersDoNotCount() {
        assertOutside("SELECT \"owner's id\" FROM pet WHERE id = ");
        assertOutside("SELECT `owner's id` FROM pet WHERE id = ");
        assertOutside("SELECT [owner's id] FROM pet WHERE id = ");
        assertInside("SELECT \"owner's id\" FROM pet WHERE name = '");
    }

    @Test
    void markersInLiteralAreText() {
        assertOutside("WHERE mark = '--' AND id = ");
        assertOutside("WHERE mark = '/*' AND id = ");
        assertOutside("WHERE mark = '\"' AND id = ");
        assertInside("WHERE mark = '--' AND name = '");
    }

    @Test
    void quotesInDollarQuotedBodyDoNotCount() {
        assertOutside("SELECT $$ it's $$ WHERE id = ");
        assertOutside("SELECT $body$ it's $$ here $body$ WHERE id = ");
        assertInside("SELECT $1 WHERE name = '");
        assertInside("SELECT $$ it is $$ WHERE name = '");
    }

    @Test
    void alternativeQuotingEndsAtItsOwnDelimiter() {
        assertOutside("SELECT q'[it's]' FROM dual WHERE id = ");
        assertOutside("SELECT Q'!it's!' FROM dual WHERE id = ");
        assertInside("SELECT q'[it is ");
        assertInside("SELECT q'");
        assertInside("'");
        assertInside("'a");
    }

    @Test
    void textThatDatabasesReadDifferentlyIsUndecided() {
        assertOutside("WHERE name = 'it\\'s' AND id = ");
        assertOutside("WHERE path = '\\' AND id = ");
        assertInside("WHERE path = 'a\\b' AND name = '");
        assertOutside("WHERE data #>> '");
        assertOutside("SELECT ARRAY['");
        assertInside("SELECT ARRAY['a'] WHERE name = '");
    }

    // What a statement leaves open.

    @Test
    void completeStatementHasNoFault() {
        assertNoFault("SELECT id FROM users");
        assertNoFault("SELECT COUNT(*) FROM users WHERE (id = ", " OR (name = 'a' AND id IN (", ")))");
        assertNoFault("SELECT id FROM users -- the first (");
        assertNoFault("");
    }

    @Test
    void unmatchedParenthesisIsFault() {
        assertFault(Fault.OPEN_PARENTHESIS, 6, "WHERE (id = ");
        assertFault(Fault.OPEN_PARENTHESIS, 6, "WHERE (id = ", " AND (name = ", ")");
        assertFault(Fault.OPEN_PARENTHESIS, 12, "WHERE id IN (", ", ", "");
        assertFault(Fault.SURPLUS_PARENTHESIS, 11, "WHERE id = ", ") AND (a = 1)) OR (b = 2)");
        assertFault(Fault.SURPLUS_PARENTHESIS, 0, ")(");
    }

    @Test
    void parenthesesOutsideTheStatementTextDoNotCount() {
        assertNoFault("SELECT ':(' FROM users");
        assertNoFault("SELECT id AS \"a (\", b AS `b (` FROM users");
        assertNoFault("SELECT id /* a ( */ FROM users -- b (\n");
        assertNoFault("SELECT $$ ( $$");
        assertNoFault("SELECT id AS [a (] FROM users");
        assertNoFault("SELECT id AS [a]](b] FROM users");
        assertNoFault("SELECT q'[ it's ( ]' FROM dual");
    }

    @Test
    void openQuoteOrCommentIsFault() {
        assertFault(Fault.OPEN_LITERAL, 7, "SELECT 'a FROM users");
        assertFault(Fault.OPEN_LITERAL, 8, "SELECT ('a FROM users)");
        assertFault(Fault.OPEN_IDENTIFIER, 7, "SELECT \"a FROM users");
        assertFault(Fault.OPEN_IDENTIFIER, 7, "SELECT `a FROM users");
        assertFault(Fault.OPEN_COMMENT, 10, "SELECT id /* a FROM users");
    }

    @Test
    void faultThatDatabasesReadDifferentlyIsNone() {
        assertNoFault("SELECT id /* a /* b */ FROM users");
        assertNoFault("SELECT 'it\\'s' FROM users");
        assertNoFault("SELECT (data #>> '{a}') FROM users");
        assertNoFault("SELECT id # a (\nFROM users");
        assertNoFault("SELECT 1 --1 (");
        assertNoFault("SELECT 1 --");
        assertNoFault("SELECT tags[1 FROM users");
        assertNoFault("SELECT data ? 'a', data ?| ARRAY['b'] FROM users");
    }
}
