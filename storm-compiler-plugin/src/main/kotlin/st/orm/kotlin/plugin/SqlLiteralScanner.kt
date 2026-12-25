package st.orm.kotlin.plugin

/**
 * Follows the SQL text of a template and tells whether a value written after it lands inside a string literal.
 *
 * A quote only opens a literal in the text of the statement itself, not in a comment, a quoted identifier or a
 * dollar-quoted body. Databases disagree on where those start and end, and the compiler does not know which database
 * the template is written for. The text is therefore read by the rules of each [SqlQuoting], and a value is inside a
 * literal when all of them agree that it is.
 */
internal class SqlLiteralScanner {

    private val text = StringBuilder()
    private val readings = SqlQuoting.entries.map(::Reading)

    /** Adds literal text of the template. */
    fun append(fragment: String) {
        text.append(fragment)
    }

    /** Returns whether a value at the end of the text added so far is inside a string literal. */
    fun isInsideLiteral(): Boolean {
        val fragment = text.toString()
        text.clear()
        readings.forEach { it.read(fragment) }
        return readings.all { it.insideLiteral }
    }

    /**
     * The rules by which databases tell literals, quoted identifiers and comments apart, where they differ.
     *
     * @property backslashEscapes a backslash in a literal escapes the character after it.
     * @property hashComments `#` starts a line comment.
     * @property nestedComments a block comment can hold block comments.
     * @property dollarQuotes `$$` and `$tag$` open a body that ends at the same tag.
     * @property bracketIdentifiers `[` opens a quoted identifier.
     * @property alternativeQuotes `q'[` opens a literal that ends at `]'`.
     */
    private enum class SqlQuoting(
        val backslashEscapes: Boolean = false,
        val hashComments: Boolean = false,
        val nestedComments: Boolean = false,
        val dollarQuotes: Boolean = false,
        val bracketIdentifiers: Boolean = false,
        val alternativeQuotes: Boolean = false,
    ) {
        MYSQL(backslashEscapes = true, hashComments = true),
        ORACLE(alternativeQuotes = true),
        POSTGRESQL(nestedComments = true, dollarQuotes = true),
        SQL_SERVER(nestedComments = true, bracketIdentifiers = true),
    }

    /** The state of the text read so far by the rules of one [SqlQuoting]. */
    private class Reading(private val quoting: SqlQuoting) {

        /** The text that ends the literal, identifier, body or comment being read; null in the statement itself. */
        private var terminator: String? = null

        /** The number of block comments around the one being read. */
        private var enclosingComments = 0

        var insideLiteral = false
            private set

        fun read(text: String) {
            var position = 0
            while (position < text.length) {
                val end = terminator
                position = if (end == null) readStatement(text, position) else readQuoted(text, position, end)
            }
        }

        private fun readStatement(text: String, position: Int): Int = when (val character = text[position]) {
            '\'' -> openLiteral(text, position)
            '"', '`' -> open(character.toString(), position + 1)
            '[' -> if (quoting.bracketIdentifiers) open("]", position + 1) else position + 1
            '#' -> if (quoting.hashComments) open("\n", position + 1) else position + 1
            '-' -> if (text.startsWith("--", position)) open("\n", position + 2) else position + 1
            '/' -> if (text.startsWith("/*", position)) open("*/", position + 2) else position + 1
            '$' -> {
                val tag = if (quoting.dollarQuotes) DOLLAR_TAG.matchAt(text, position)?.value else null
                if (tag == null) position + 1 else open(tag, position + tag.length)
            }
            else -> position + 1
        }

        private fun openLiteral(text: String, quote: Int): Int {
            insideLiteral = true
            val delimiter = text.getOrNull(quote + 1)
            if (quoting.alternativeQuotes && delimiter != null && text.getOrNull(quote - 1)?.lowercaseChar() == 'q') {
                return open("${CLOSING_DELIMITERS[delimiter] ?: delimiter}'", quote + 2)
            }
            return open("'", quote + 1)
        }

        private fun open(terminator: String, next: Int): Int {
            this.terminator = terminator
            return next
        }

        /** Reads up to [end]. A doubled quote closes and opens again, which leaves the state as it was. */
        private fun readQuoted(text: String, position: Int, end: String): Int {
            if (quoting.backslashEscapes && text[position] == '\\' && (end == "'" || end == "\"")) {
                return position + 2
            }
            if (quoting.nestedComments && end == "*/" && text.startsWith("/*", position)) {
                enclosingComments++
                return position + 2
            }
            if (!text.startsWith(end, position)) {
                return position + 1
            }
            if (enclosingComments > 0) {
                enclosingComments--
            } else {
                terminator = null
                insideLiteral = false
            }
            return position + end.length
        }
    }

    private companion object {
        private val DOLLAR_TAG = Regex("""\$(?:[\p{L}_][\p{L}\p{N}_]*)?\$""")
        private val CLOSING_DELIMITERS = mapOf('[' to ']', '{' to '}', '(' to ')', '<' to '>')
    }
}
