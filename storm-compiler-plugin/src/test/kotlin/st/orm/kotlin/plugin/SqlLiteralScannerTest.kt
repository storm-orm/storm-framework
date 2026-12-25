package st.orm.kotlin.plugin

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SqlLiteralScannerTest {

    /** Returns whether a value after the last fragment is inside a literal, with a value between each two fragments. */
    private fun isInsideLiteral(vararg fragments: String): Boolean {
        val scanner = SqlLiteralScanner()
        fragments.dropLast(1).forEach {
            scanner.append(it)
            scanner.isInsideLiteral()
        }
        scanner.append(fragments.last())
        return scanner.isInsideLiteral()
    }

    private fun assertInside(vararg fragments: String) = assertTrue(isInsideLiteral(*fragments), fragments.joinToString("?"))

    private fun assertOutside(vararg fragments: String) = assertFalse(isInsideLiteral(*fragments), fragments.joinToString("?"))

    @Test
    fun `an open quote is a literal`() {
        assertInside("WHERE name = '")
        assertInside("WHERE name LIKE '%")
        assertInside("WHERE name = 'a' AND city = '")
        assertInside("WHERE id = ", " AND name = '")
    }

    @Test
    fun `a closed quote is not a literal`() {
        assertOutside("WHERE name = ")
        assertOutside("WHERE mark = '?' AND id = ")
        assertOutside("WHERE name = '", "' AND id = ")
    }

    @Test
    fun `a doubled quote stays in the literal`() {
        assertInside("WHERE name = 'it''s ")
        assertOutside("WHERE name = 'it''s' AND id = ")
        assertOutside("WHERE name = '' AND id = ")
    }

    @Test
    fun `quotes in line comments do not count`() {
        assertOutside("-- the user's row\nWHERE id = ")
        assertInside("-- the user's row\nWHERE name = '")
        assertInside("WHERE total = 5 - 3 AND name = '")
        assertOutside("# the user's row\nWHERE id = ")
    }

    @Test
    fun `quotes in block comments do not count`() {
        assertOutside("/* the user's\nrow */ WHERE id = ")
        assertInside("/* the user's row */ WHERE name = '")
        assertInside("WHERE total = 6 / 3 AND name = '")
        assertOutside("/* a /* nested */ user's */ WHERE id = ")
    }

    @Test
    fun `a comment that holds a value stays a comment`() {
        assertOutside("/* id ", " of the user's row */ WHERE id = ")
    }

    @Test
    fun `quotes in quoted identifiers do not count`() {
        assertOutside("SELECT \"owner's id\" FROM pet WHERE id = ")
        assertOutside("SELECT `owner's id` FROM pet WHERE id = ")
        assertOutside("SELECT [owner's id] FROM pet WHERE id = ")
        assertInside("SELECT \"owner's id\" FROM pet WHERE name = '")
    }

    @Test
    fun `comment markers and quotes in a literal are text`() {
        assertOutside("WHERE mark = '--' AND id = ")
        assertOutside("WHERE mark = '/*' AND id = ")
        assertOutside("WHERE mark = '\"' AND id = ")
        assertInside("WHERE mark = '--' AND name = '")
    }

    @Test
    fun `quotes in a dollar-quoted body do not count`() {
        assertOutside("SELECT $$ it's $$ WHERE id = ")
        assertOutside("SELECT \$body$ it's $$ here \$body$ WHERE id = ")
        assertInside("SELECT $1 WHERE name = '")
        assertInside("SELECT $$ it is $$ WHERE name = '")
    }

    @Test
    fun `alternative quoting ends at its own delimiter`() {
        assertOutside("SELECT q'[it's]' FROM dual WHERE id = ")
        assertOutside("SELECT Q'!it's!' FROM dual WHERE id = ")
        assertInside("SELECT q'[it is ")
        assertInside("SELECT q'")
    }

    @Test
    fun `a backslash that may escape a quote leaves the literal undecided`() {
        assertOutside("WHERE name = 'it\\'s' AND id = ")
        assertOutside("WHERE path = '\\' AND id = ")
        assertInside("WHERE path = 'a\\b' AND name = '")
    }

    @Test
    fun `text that only some databases read as a comment or an identifier is undecided`() {
        assertOutside("WHERE data #>> '")
        assertOutside("SELECT ARRAY['")
        assertInside("SELECT ARRAY['a'] WHERE name = '")
    }
}
