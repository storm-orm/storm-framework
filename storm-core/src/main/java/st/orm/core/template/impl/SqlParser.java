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

import static java.lang.Boolean.TRUE;
import static java.lang.Character.isWhitespace;
import static java.util.Collections.frequency;
import static java.util.Locale.ROOT;
import static java.util.stream.IntStream.range;
import static st.orm.spi.SqlOperation.DELETE;
import static st.orm.spi.SqlOperation.INSERT;
import static st.orm.spi.SqlOperation.SELECT;
import static st.orm.spi.SqlOperation.UNDEFINED;
import static st.orm.spi.SqlOperation.UPDATE;

import java.util.ArrayDeque;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import st.orm.core.template.SqlDialect;
import st.orm.core.template.TemplateString;
import st.orm.core.template.impl.Elements.Unsafe;
import st.orm.spi.SqlOperation;

/**
 * SQL parser for basic SQL processing.
 */
final class SqlParser {

    /** The length of each of the keywords that tell the operation: SELECT, INSERT, UPDATE and DELETE. */
    private static final int KEYWORD_LENGTH = 6;

    /** Stands for a value of the template. */
    private static final String VALUE = "\0";

    /** Stand for a parenthesis of the statement text itself; no SQL text has them. */
    private static final char OPENING = '\u0002';
    private static final char CLOSING = '\u0003';

    /** A word, or any other character that is no space. */
    private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{N}_]+|\\S");

    /** The keywords a clause of a statement starts with, where the condition of its WHERE clause starts or ends. */
    private static final Set<String> CLAUSES = Set.of("WHERE", "GROUP", "HAVING", "WINDOW", "ORDER", "LIMIT", "OFFSET",
            "FETCH", "UNION", "EXCEPT", "INTERSECT", "RETURNING");

    /** The words before a parenthesis around what an aggregate reads from each row of a group. */
    private static final Set<String> AGGREGATES = Set.of("COUNT", "SUM", "AVG", "MIN", "MAX", "FILTER");

    private SqlParser() {
    }

    private static String getRawSql(TemplateString template) {
        StringBuilder sb = new StringBuilder();
        List<String> fragments = template.fragments();
        List<Object> values = template.values();
        // Go through as many fragments as there are values.
        int size = Math.min(fragments.size(), values.size());
        for (int i = 0; i < size; i++) {
            sb.append(fragments.get(i));
            Object value = values.get(i);
            if (value instanceof Unsafe) {
                sb.append(((Unsafe) value).sql());
            }
        }
        // Append any leftover fragments if there are more fragments than values.
        for (int i = size; i < fragments.size(); i++) {
            sb.append(fragments.get(i));
        }
        return sb.toString();
    }

    /**
     * Determines the SQL mode for the specified {@code sql} string.
     *
     * @param sql the sql to inspect.
     * @return the SQL mode.
     */
    private static SqlOperation getSqlOperation(String sql) {
        // Match a leading SQL keyword followed by a word boundary, mirroring the "^(?i:KEYWORD)\b" patterns without
        // evaluating a stream of regexes on every call.
        if (startsWithKeyword(sql, "SELECT")) return SELECT;
        if (startsWithKeyword(sql, "INSERT")) return INSERT;
        if (startsWithKeyword(sql, "UPDATE")) return UPDATE;
        if (startsWithKeyword(sql, "DELETE")) return DELETE;
        return UNDEFINED;
    }

    /**
     * Returns whether {@code sql} begins with {@code keyword} (case-insensitive) followed by a word boundary, matching
     * the semantics of the {@code ^(?i:keyword)\b} anchored pattern.
     */
    static boolean startsWithKeyword(String sql, String keyword) {
        int length = keyword.length();
        if (sql.length() < length || !sql.regionMatches(true, 0, keyword, 0, length)) {
            return false;
        }
        return sql.length() == length || !isIdentifierChar(sql.charAt(length));
    }

    /**
     * Returns whether {@code sql} ends with {@code keyword} (case-insensitive) preceded by a word boundary, matching
     * the semantics of the {@code \b(?i:keyword)$} anchored pattern. A bare {@code endsWith} would also match an
     * identifier that merely carries the keyword as a suffix, such as {@code nowhere} or {@code dataset}.
     */
    static boolean endsWithKeyword(String sql, String keyword) {
        int offset = sql.length() - keyword.length();
        if (offset < 0 || !sql.regionMatches(true, offset, keyword, 0, keyword.length())) {
            return false;
        }
        return offset == 0 || !isIdentifierChar(sql.charAt(offset - 1));
    }

    /**
     * Returns whether {@code ch} can be part of an SQL identifier, the character class that separates a keyword from
     * an identifier that carries it as a prefix or suffix.
     */
    private static boolean isIdentifierChar(char ch) {
        return Character.isLetterOrDigit(ch) || ch == '_';
    }

    /**
     * Determines the SQL operation for the specified {@code template}.
     *
     * @param template the string template.
     * @return the SQL operation.
     */
    static SqlOperation getSqlOperation(TemplateString template, SqlDialect dialect) {
        // The keyword is the first word of the text, so the first fragment tells the operation as soon as it goes on
        // after the word: no value that follows can lengthen the word.
        String start = template.fragments().getFirst().stripLeading();
        SqlOperation operation = start.length() > KEYWORD_LENGTH ? getSqlOperation(start) : UNDEFINED;
        if (operation != UNDEFINED) {
            return operation;
        }
        String rawSql = getRawSql(template);
        // Templates regularly start with a newline or indentation; stripping it lets them hit the keyword fast
        // path directly.
        operation = getSqlOperation(rawSql.stripLeading());  // First try directly.
        if (operation != UNDEFINED) {
            return operation;
        }
        rawSql = removeComments(rawSql, dialect).stripLeading();
        operation = getSqlOperation(rawSql);  // Remove potential leading comments and retry.
        if (operation != UNDEFINED) {
            return operation;
        }
        if (startsWithKeyword(rawSql, "WITH")) {   // Remove potential WITH clause and retry.
            operation = getSqlOperation(removeWithClause(rawSql, dialect));
        }
        return operation;
    }

    /**
     * Returns whether {@code sql} has a WHERE clause at the top level of the statement. A WHERE inside parentheses
     * belongs to a subquery and says nothing about the statement itself: an unqualified UPDATE or DELETE whose only
     * WHERE sits in a subquery still touches every row, which is exactly what the safety check exists to flag.
     */
    static boolean hasWhereClause(String sql, SqlDialect dialect) {
        String cleared = clearQuotedText(sql, dialect);
        int depth = 0;
        for (int i = 0; i < cleared.length(); i++) {
            char ch = cleared.charAt(i);
            if (ch == '(') {
                depth++;
            } else if (ch == ')') {
                depth--;
            } else if (depth == 0
                    && (ch == 'W' || ch == 'w')
                    && cleared.regionMatches(true, i, "WHERE", 0, 5)
                    && (i == 0 || !isIdentifierChar(cleared.charAt(i - 1)))
                    && (i + 5 == cleared.length() || !isIdentifierChar(cleared.charAt(i + 5)))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns whether each row of a statement meets the condition that a value of its template stands for: the value is
     * the WHERE clause of the statement, or one of the conditions the clause joins by AND, in parentheses or not. With
     * an OR beside it or a NOT before it, the clause can be true without the condition.
     *
     * @param fragments the fragments of the template.
     * @param index the index of the value.
     * @param dialect the SQL dialect.
     */
    static boolean isRequiredCondition(List<String> fragments, int index, SqlDialect dialect) {
        String sql = clearQuotedText(String.join(VALUE, fragments), dialect);
        var tokens = TOKEN.matcher(sql).results().map(token -> token.group().toUpperCase(ROOT)).toList();
        var values = range(0, tokens.size()).filter(i -> tokens.get(i).equals(VALUE)).toArray();
        if (values.length != fragments.size() - 1) {
            return false;   // A comment holds a value, so the text does not tell which one the condition is.
        }
        int before = values[index] - 1;
        int after = values[index] + 1;
        while (before >= 0 && Set.of("WHERE", "AND", "(").contains(tokens.get(before))) {
            var start = findEnd(tokens, before, -1);
            var end = findEnd(tokens, after, 1);
            if (start.isEmpty() || end.isEmpty() || start.getAsInt() < 0) {
                return false;
            }
            if (!tokens.get(start.getAsInt()).equals("(")) {
                var preceding = tokens.subList(0, start.getAsInt());
                return tokens.get(start.getAsInt()).equals("WHERE")
                        && frequency(preceding, "(") == frequency(preceding, ")");   // Not the one of a subquery.
            }
            // The conditions are in parentheses, which are a condition themselves.
            before = start.getAsInt() - 1;
            after = end.getAsInt() + 1;
        }
        return false;
    }

    /**
     * Walks over the conditions that AND joins, and returns the index of the token they end at: the parenthesis around
     * them, the keyword of a clause, or the end of the statement. Returns nothing if there is an OR among them.
     */
    private static OptionalInt findEnd(List<String> tokens, int from, int step) {
        String opening = step > 0 ? "(" : ")";
        String closing = step > 0 ? ")" : "(";
        int depth = 0;
        int i = from;
        for (; i >= 0 && i < tokens.size(); i += step) {
            String token = tokens.get(i);
            if (token.equals(opening)) {
                depth++;
            } else if (token.equals(closing) && depth-- == 0) {
                break;
            } else if (depth == 0 && CLAUSES.contains(token)) {
                break;
            } else if (depth == 0 && (token.equals("OR") || token.equals("XOR"))) {
                return OptionalInt.empty();
            }
        }
        return OptionalInt.of(i);
    }

    private static String removeWithClause(String sql, SqlDialect dialect) {
        sql = clearQuotedText(sql, dialect);
        assert sql.trim().toUpperCase().startsWith("WITH");
        int depth = 0; // Depth of nested parentheses.
        int startIndex = sql.indexOf('('); // Find the first opening parenthesis.
        // If there's no opening parenthesis after "WITH", return the original string.
        if (startIndex == -1) {
            return sql;
        }
        for (int i = startIndex; i < sql.length(); i++) {
            char ch = sql.charAt(i);
            if (ch == '(') {
                depth++;
            } else if (ch == ')') {
                depth--;
                if (depth == 0) {
                    // Found the matching closing parenthesis for the first opening parenthesis.
                    String afterWithClause = sql.substring(i + 1).trim();
                    // Check if it needs to remove a comma right after the closing parenthesis of WITH clause.
                    if (afterWithClause.startsWith(",")) {
                        afterWithClause = afterWithClause.substring(1).trim();
                    }
                    return afterWithClause;
                }
            }
        }
        // If depth never reaches 0, return the original string as it might be malformed or the logic above didn't
        // correctly parse it.
        return sql;
    }

    /**
     * Replaces each comment with a space, which is what a comment stands for between two words.
     *
     * @param sql the original SQL string.
     * @param dialect the SQL dialect.
     * @return the SQL string without comments.
     */
    static String removeComments(String sql, SqlDialect dialect) {
        // Every supported comment syntax starts with one of these characters.
        if (!containsAny(sql, "-/#")) {
            return sql;
        }
        return rewrite(sql, dialect, UnaryOperator.identity(), " ", null, null);
    }

    /**
     * Returns the text of the statement itself: each comment is replaced with a space, each quoted identifier with an
     * empty one and each string literal with {@code ''}.
     *
     * @param sql the original SQL string.
     * @param dialect the SQL dialect.
     * @return the SQL string without the content of comments, quoted identifiers and string literals.
     */
    static String clearQuotedText(String sql, SqlDialect dialect) {
        // Every supported comment, identifier and literal syntax has one of these characters.
        if (!containsAny(sql, "-/#\"`['$")) {
            return sql;
        }
        return rewrite(sql, dialect, UnaryOperator.identity(), " ", dialect.escape(""), "''");
    }

    /**
     * Returns whether the text of a statement asks for distinct rows itself, with {@code SELECT DISTINCT}. A statement
     * with {@code DISTINCT ON} does not: it keeps one row for each value of the expressions it names itself, by which it
     * has to be ordered as well.
     *
     * @param sql the text the statement starts with.
     * @param dialect the SQL dialect.
     */
    static boolean selectsDistinct(String sql, SqlDialect dialect) {
        String text = removeComments(sql, dialect).stripLeading();
        if (!startsWithKeyword(text, "SELECT")) {
            return false;
        }
        text = text.substring(KEYWORD_LENGTH).stripLeading();
        return startsWithKeyword(text, "DISTINCT") && !startsWithKeyword(text.substring("DISTINCT".length()).stripLeading(), "ON");
    }

    /**
     * Returns the number of parentheses that are open at each element of a template. A parenthesis in a comment, a
     * quoted identifier or a string literal does not count.
     *
     * @param fragments the text of the template, with an element between each two fragments.
     * @param dialect the SQL dialect.
     * @return the depth at each element, in the order of the elements.
     */
    static int[] parenthesisDepths(List<String> fragments, SqlDialect dialect) {
        String marked = markParentheses(fragments, dialect);
        int[] depths = new int[fragments.size() - 1];
        int depth = 0;
        int element = 0;
        for (int i = 0; i < marked.length(); i++) {
            char character = marked.charAt(i);
            if (character == OPENING) {
                depth++;
            } else if (character == CLOSING) {
                depth--;
            } else if (character == VALUE.charAt(0)) {
                depths[element++] = depth;
            }
        }
        return depths;
    }

    /**
     * Returns for each element of a template whether an aggregate computes its value from the rows of a group, as in
     * {@code MAX(...)} and {@code SUM(COALESCE(..., 0))}. The condition of a {@code FILTER} clause is tested for the
     * same rows. An aggregate that only some databases have is not recognized.
     *
     * @param fragments the text of the template, with an element between each two fragments.
     * @param dialect the SQL dialect.
     * @return whether an aggregate takes the element, in the order of the elements.
     */
    static boolean[] aggregated(List<String> fragments, SqlDialect dialect) {
        String marked = markParentheses(fragments, dialect);
        boolean[] aggregated = new boolean[fragments.size() - 1];
        var open = new ArrayDeque<Boolean>();
        int element = 0;
        for (int i = 0; i < marked.length(); i++) {
            char character = marked.charAt(i);
            if (character == OPENING) {
                open.push(TRUE.equals(open.peek()) || AGGREGATES.contains(wordBefore(marked, i)));
            } else if (character == CLOSING) {
                open.poll();
            } else if (character == VALUE.charAt(0)) {
                aggregated[element++] = TRUE.equals(open.peek());
            }
        }
        return aggregated;
    }

    /** Joins the text of a template and marks the parentheses that belong to the statement itself. */
    private static String markParentheses(List<String> fragments, SqlDialect dialect) {
        return rewriteStatementText(String.join(VALUE, fragments), dialect,
                text -> text.replace('(', OPENING).replace(')', CLOSING));
    }

    /** Returns the word that ends before a position, in upper case. Whitespace can stand between the two. */
    private static String wordBefore(String text, int position) {
        int end = position;
        while (end > 0 && isWhitespace(text.charAt(end - 1))) {
            end--;
        }
        int start = end;
        while (start > 0 && isIdentifierChar(text.charAt(start - 1))) {
            start--;
        }
        return text.substring(start, end).toUpperCase(ROOT);
    }

    /**
     * Rewrites the text of the statement itself and keeps its comments, quoted identifiers and string literals.
     *
     * @param sql the original SQL string.
     * @param dialect the SQL dialect.
     * @param rewriter rewrites a stretch of statement text; called for each stretch, from left to right.
     * @return the rewritten SQL string.
     */
    static String rewriteStatementText(String sql, SqlDialect dialect, UnaryOperator<String> rewriter) {
        return rewrite(sql, dialect, rewriter, null, null, null);
    }

    /**
     * Tells the text of a statement apart from its comments, quoted identifiers and string literals. It does so in
     * one pass, so that a marker of one kind inside another is text: the dashes in {@code '--'} start no comment, and
     * the apostrophe in {@code -- the user's row} starts no literal.
     *
     * @param rewriter rewrites a stretch of statement text.
     * @param comment the replacement for a comment, or {@code null} to keep it.
     * @param identifier the replacement for a quoted identifier, or {@code null} to keep it.
     * @param literal the replacement for a string literal, or {@code null} to keep it.
     */
    private static String rewrite(
            String sql,
            SqlDialect dialect,
            UnaryOperator<String> rewriter,
            @Nullable String comment,
            @Nullable String identifier,
            @Nullable String literal
    ) {
        List<QuotedText> kinds = List.of(
                new QuotedText(dialect.getMultiLineCommentPattern().matcher(sql), comment),
                new QuotedText(dialect.getSingleLineCommentPattern().matcher(sql), comment),
                new QuotedText(dialect.getIdentifierPattern().matcher(sql), identifier),
                new QuotedText(dialect.getQuoteLiteralPattern().matcher(sql), literal));
        StringBuilder result = new StringBuilder(sql.length());
        int position = 0;
        while (true) {
            QuotedText first = null;
            for (QuotedText kind : kinds) {
                if (kind.findFrom(position) && (first == null || kind.start < first.start)) {
                    first = kind;
                }
            }
            if (first == null) {
                return result.append(rewriter.apply(sql.substring(position))).toString();
            }
            result.append(rewriter.apply(sql.substring(position, first.start)));
            result.append(first.replacement == null ? first.matcher.group() : first.replacement);
            position = first.matcher.end();
        }
    }

    /** The occurrences of one kind of comment, quoted identifier or string literal in a statement. */
    private static final class QuotedText {
        private final Matcher matcher;
        private final @Nullable String replacement;
        private int start = -1;
        private boolean exhausted;

        private QuotedText(Matcher matcher, @Nullable String replacement) {
            this.matcher = matcher;
            this.replacement = replacement;
        }

        /** Moves to the first occurrence at or after the position, and returns whether there is one. */
        private boolean findFrom(int position) {
            if (!exhausted && start < position) {
                exhausted = !matcher.find(position);
                start = exhausted ? start : matcher.start();
            }
            return !exhausted;
        }
    }

    /** Returns whether {@code sql} contains any of the given characters. */
    private static boolean containsAny(String sql, String characters) {
        for (int i = 0, length = sql.length(); i < length; i++) {
            if (characters.indexOf(sql.charAt(i)) >= 0) {
                return true;
            }
        }
        return false;
    }
}
