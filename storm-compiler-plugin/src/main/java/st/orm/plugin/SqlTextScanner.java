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

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Follows the SQL text of a template and tells where it is inside a string literal, and what it leaves open.
 *
 * <p>A quote or a parenthesis only counts in the text of the statement itself, not in a comment, a quoted identifier,
 * a string literal or a dollar-quoted body. Databases disagree on where those start and end, and the compiler does not
 * know which database the template is written for. The text is therefore read by the rules of each {@link SqlQuoting},
 * and the scanner only answers what all of them agree on.</p>
 *
 * @since 1.17
 */
public final class SqlTextScanner {

    /** What is wrong with the text. */
    public enum Fault {
        /** A string literal that is not closed. */
        OPEN_LITERAL,
        /** A quoted identifier that is not closed. */
        OPEN_IDENTIFIER,
        /** A block comment that is not closed. */
        OPEN_COMMENT,
        /** A parenthesis that is not closed. */
        OPEN_PARENTHESIS,
        /** A closing parenthesis without an open one before it. */
        SURPLUS_PARENTHESIS
    }

    /**
     * A fault in the text.
     *
     * @param fault what is wrong.
     * @param position the offset of the quote, comment or parenthesis in all text added to the scanner.
     */
    public record Finding(Fault fault, int position) {}

    private final StringBuilder pending = new StringBuilder();
    private final List<Reading> readings = Stream.of(SqlQuoting.values()).map(Reading::new).toList();
    private int length;

    /**
     * Adds literal text of the template.
     *
     * @param text the text that follows the text or the value before it.
     */
    public void append(String text) {
        pending.append(text);
    }

    /**
     * Returns whether a value after the text added so far is inside a string literal.
     *
     * @return {@code true} if it is on every database.
     */
    public boolean isInsideLiteral() {
        read();
        return readings.stream().allMatch(reading -> reading.region == Region.LITERAL);
    }

    /**
     * Returns the fault of the text added so far, taken as a complete statement.
     *
     * @return the fault, or empty when the text has none on some database.
     */
    public Optional<Finding> findFault() {
        read();
        List<Optional<Finding>> findings = readings.stream().map(Reading::findFault).distinct().toList();
        return findings.size() == 1 ? findings.get(0) : Optional.empty();
    }

    private void read() {
        String text = pending.toString();
        pending.setLength(0);
        readings.forEach(reading -> reading.read(text, length));
        length += text.length();
    }

    /** The rules by which databases tell literals, quoted identifiers and comments apart, where they differ. */
    private enum SqlQuoting {
        MYSQL,
        ORACLE,
        POSTGRESQL,
        SQL_SERVER;

        /** A backslash in a literal escapes the character after it. */
        boolean backslashEscapes() {
            return this == MYSQL;
        }

        /** {@code #} starts a line comment, and {@code --} only does so before a space. */
        boolean hashComments() {
            return this == MYSQL;
        }

        /** A block comment can hold block comments. */
        boolean nestedComments() {
            return this == POSTGRESQL || this == SQL_SERVER;
        }

        /** {@code $$} and {@code $tag$} open a body that ends at the same tag. */
        boolean dollarQuotes() {
            return this == POSTGRESQL;
        }

        /** {@code [} opens a quoted identifier. */
        boolean bracketIdentifiers() {
            return this == SQL_SERVER;
        }

        /** {@code q'[} opens a literal that ends at {@code ]'}. */
        boolean alternativeQuotes() {
            return this == ORACLE;
        }
    }

    /** What the text at some point is part of. */
    private enum Region { STATEMENT, LITERAL, IDENTIFIER, LINE_COMMENT, BLOCK_COMMENT }

    /** The state of the text read so far by the rules of one {@link SqlQuoting}. */
    private static final class Reading {

        private static final Pattern DOLLAR_TAG = Pattern.compile("\\$(?:[\\p{L}_][\\p{L}\\p{N}_]*)?\\$");
        private static final Map<Character, Character> CLOSING_DELIMITERS = Map.of('[', ']', '{', '}', '(', ')', '<', '>');

        private final SqlQuoting quoting;
        private final Deque<Integer> parentheses = new ArrayDeque<>();
        private Region region = Region.STATEMENT;

        /** The text that ends the region, and the offset the region starts at. */
        private String terminator = "";
        private int regionStart;

        /** The number of block comments around the one being read. */
        private int enclosingComments;
        private int surplusParenthesis = -1;

        Reading(SqlQuoting quoting) {
            this.quoting = quoting;
        }

        /**
         * Reads the next stretch of text.
         *
         * @param text the text.
         * @param offset the length of the text read before it.
         */
        void read(String text, int offset) {
            int position = 0;
            while (position < text.length()) {
                position = region == Region.STATEMENT
                        ? readStatement(text, position, offset)
                        : readRegion(text, position);
            }
        }

        Optional<Finding> findFault() {
            return switch (region) {
                case LITERAL -> Optional.of(new Finding(Fault.OPEN_LITERAL, regionStart));
                case IDENTIFIER -> Optional.of(new Finding(Fault.OPEN_IDENTIFIER, regionStart));
                case BLOCK_COMMENT -> Optional.of(new Finding(Fault.OPEN_COMMENT, regionStart));
                case STATEMENT, LINE_COMMENT -> {
                    if (surplusParenthesis >= 0) {
                        yield Optional.of(new Finding(Fault.SURPLUS_PARENTHESIS, surplusParenthesis));
                    }
                    yield Optional.ofNullable(parentheses.peek())
                            .map(open -> new Finding(Fault.OPEN_PARENTHESIS, open));
                }
            };
        }

        /** Reads one character or marker of the statement itself, and returns the position after it. */
        private int readStatement(String text, int position, int offset) {
            regionStart = offset + position;
            char character = text.charAt(position);
            return switch (character) {
                case '(' -> {
                    parentheses.push(regionStart);
                    yield position + 1;
                }
                case ')' -> {
                    if (parentheses.poll() == null && surplusParenthesis < 0) {
                        surplusParenthesis = regionStart;
                    }
                    yield position + 1;
                }
                case '\'' -> openLiteral(text, position);
                case '"', '`' -> open(Region.IDENTIFIER, String.valueOf(character), position + 1);
                case '[' -> quoting.bracketIdentifiers()
                        ? open(Region.IDENTIFIER, "]", position + 1)
                        : position + 1;
                case '#' -> quoting.hashComments() ? open(Region.LINE_COMMENT, "\n", position + 1) : position + 1;
                case '-' -> opensLineComment(text, position)
                        ? open(Region.LINE_COMMENT, "\n", position + 2)
                        : position + 1;
                case '/' -> text.startsWith("/*", position)
                        ? open(Region.BLOCK_COMMENT, "*/", position + 2)
                        : position + 1;
                case '$' -> {
                    Matcher tag = DOLLAR_TAG.matcher(text).region(position, text.length());
                    yield quoting.dollarQuotes() && tag.lookingAt()
                            ? open(Region.LITERAL, tag.group(), tag.end())
                            : position + 1;
                }
                default -> position + 1;
            };
        }

        /** Where a hash starts a comment, two dashes before anything but a space are two minus signs. */
        private boolean opensLineComment(String text, int position) {
            return text.startsWith("--", position) && (!quoting.hashComments()
                    || position + 2 < text.length() && Character.isWhitespace(text.charAt(position + 2)));
        }

        private int openLiteral(String text, int quote) {
            boolean alternative = quoting.alternativeQuotes()
                    && quote + 1 < text.length()
                    && quote > 0
                    && Character.toLowerCase(text.charAt(quote - 1)) == 'q';
            if (!alternative) {
                return open(Region.LITERAL, "'", quote + 1);
            }
            char delimiter = text.charAt(quote + 1);
            return open(Region.LITERAL, CLOSING_DELIMITERS.getOrDefault(delimiter, delimiter) + "'", quote + 2);
        }

        private int open(Region region, String terminator, int next) {
            this.region = region;
            this.terminator = terminator;
            return next;
        }

        /**
         * Reads one character or marker of the region. A doubled quote closes the region and opens it again, which
         * leaves the state as it was. A doubled bracket is read as a pair, since a closing one opens nothing.
         */
        private int readRegion(String text, int position) {
            boolean quoted = terminator.equals("'") || terminator.equals("\"");
            if (quoting.backslashEscapes() && quoted && text.charAt(position) == '\\') {
                return position + 2;
            }
            if (region == Region.BLOCK_COMMENT && quoting.nestedComments() && text.startsWith("/*", position)) {
                enclosingComments++;
                return position + 2;
            }
            if (terminator.equals("]") && text.startsWith("]]", position)) {
                return position + 2;
            }
            if (!text.startsWith(terminator, position)) {
                return position + 1;
            }
            if (enclosingComments > 0) {
                enclosingComments--;
            } else {
                region = Region.STATEMENT;
            }
            return position + terminator.length();
        }
    }
}
