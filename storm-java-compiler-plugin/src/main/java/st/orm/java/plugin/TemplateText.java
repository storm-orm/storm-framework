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

import java.util.ArrayList;
import java.util.List;

/**
 * Finds the {@code ${expression}} holes in the text of a SQL template.
 *
 * <p>A hole runs from <code>${</code> to its matching closing brace. Braces nest, and a brace inside a string or
 * character literal of the expression does not count, so
 * {@code ${names.stream().map(name -> { return name; }).toList()}} and {@code ${label("}")}} are each one hole.</p>
 *
 * <p>A backslash in front of <code>${</code> keeps it text: <code>\${</code> stands for the two characters
 * <code>${</code>.</p>
 *
 * @since 1.17
 */
final class TemplateText {

    /**
     * A hole in the template text.
     *
     * @param start the offset of the {@code $} that opens the hole.
     * @param end the offset after the closing brace.
     * @param expression the text between the braces.
     */
    record Hole(int start, int end, String expression) {

        /** The offset of the first character of the expression. */
        int expressionStart() {
            return start + 2;
        }
    }

    /**
     * The holes of a template text.
     *
     * @param holes the terminated holes, in order.
     * @param escapes the offsets of the backslashes that keep a <code>${</code> text.
     * @param unterminated the offset of a <code>${</code> that is never closed, or -1 when every hole is closed.
     */
    record Holes(List<Hole> holes, List<Integer> escapes, int unterminated) {

        /**
         * Returns a stretch of the scanned text as SQL text, without the backslashes that escape a <code>${</code>.
         *
         * @param text the scanned text.
         * @param from the offset of the first character.
         * @param to the offset after the last character.
         * @return the SQL text of the stretch.
         */
        String sql(CharSequence text, int from, int to) {
            StringBuilder sql = new StringBuilder();
            int position = from;
            for (int escape : escapes) {
                if (escape >= from && escape < to) {
                    sql.append(text, position, escape);
                    position = escape + 1;
                }
            }
            return sql.append(text, position, to).toString();
        }
    }

    private TemplateText() {
    }

    /**
     * Scans the text for holes.
     *
     * @param text the template text.
     * @return the holes of the text.
     */
    static Holes scan(CharSequence text) {
        List<Hole> holes = new ArrayList<>();
        List<Integer> escapes = new ArrayList<>();
        int index = 0;
        while (index < text.length()) {
            if (!opensHole(text, index)) {
                index++;
            } else if (index > 0 && text.charAt(index - 1) == '\\') {
                escapes.add(index - 1);
                index += 2;
            } else {
                int close = closingBrace(text, index + 2);
                if (close < 0) {
                    return new Holes(List.copyOf(holes), List.copyOf(escapes), index);
                }
                holes.add(new Hole(index, close + 1, text.subSequence(index + 2, close).toString()));
                index = close + 1;
            }
        }
        return new Holes(List.copyOf(holes), List.copyOf(escapes), -1);
    }

    private static boolean opensHole(CharSequence text, int index) {
        return text.charAt(index) == '$' && index + 1 < text.length() && text.charAt(index + 1) == '{';
    }

    /** Returns the offset of the brace that closes the hole whose expression starts at the given offset, or -1. */
    private static int closingBrace(CharSequence text, int from) {
        int depth = 1;
        int index = from;
        while (index < text.length()) {
            char character = text.charAt(index);
            if (character == '"' || character == '\'') {
                index = closingQuote(text, index);
                if (index < 0) {
                    return -1;
                }
            } else if (character == '{') {
                depth++;
            } else if (character == '}' && --depth == 0) {
                return index;
            }
            index++;
        }
        return -1;
    }

    /** Returns the offset of the quote that closes the literal opened at the given offset, or -1. */
    private static int closingQuote(CharSequence text, int open) {
        char quote = text.charAt(open);
        int index = open + 1;
        while (index < text.length()) {
            char character = text.charAt(index);
            if (character == '\\') {
                index++;
            } else if (character == quote) {
                return index;
            }
            index++;
        }
        return -1;
    }
}
