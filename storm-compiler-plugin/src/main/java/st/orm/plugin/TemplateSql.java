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

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import st.orm.plugin.SqlTextScanner.Finding;

/**
 * The SQL text of a template, checked as a compiler plugin adds its parts in order.
 *
 * <p>A value that is bound is an error inside a string literal, in every template. A template that is a complete SQL
 * statement is also checked for what it leaves open, for which the plugin adds each text with the place in the source
 * file it is written at. A value that can add SQL text, such as a nested template, may hold a parenthesis or a quote of
 * its own, so a statement with one has no finding.</p>
 *
 * @since 1.17
 */
public final class TemplateSql {

    private static final String VALUE_IN_LITERAL =
            "This value is interpolated inside a SQL string literal, where it renders as '?': the database reads a "
                    + "string holding a question mark rather than a placeholder, so the value never reaches the "
                    + "statement while it stays bound, and the parameters after it bind one position early. "
                    + "Interpolate it without the quotes around it.";

    private static final String STORM_PACKAGE = "st.orm.";

    /**
     * The Storm types whose values add only bind parameters, or SQL that Storm generates and closes itself. A value of
     * any other Storm type, such as a template, an element or a query builder, can add SQL text.
     */
    private static final Set<String> CLOSED_STORM_TYPES =
            Set.of("st.orm.BindVars", "st.orm.Data", "st.orm.Navigable", "st.orm.Ref");

    /** The types that a value of such a Storm type can be declared as. */
    private static final Set<String> GENERAL_TYPES = Set.of("java.lang.Object", "java.lang.Record", "kotlin.Any");

    /** The types whose values render as the name of a table or of a column, which a string literal can hold. */
    private static final Set<String> NAME_TYPES = Set.of("java.lang.Class", "kotlin.reflect.KClass", "st.orm.Navigable");

    /**
     * A problem in the statement.
     *
     * @param offset the offset in the source file.
     * @param message the error to report there.
     */
    public record Problem(int offset, String message) {}

    /**
     * A text of the template and where it is written.
     *
     * @param position the length of the text before it.
     * @param text the text.
     * @param start the offset in the source file at which it is written.
     * @param end the offset in the source file after it.
     */
    private record Text(int position, String text, int start, int end) {}

    private final SqlTextScanner scanner = new SqlTextScanner();
    private final List<Text> texts = new ArrayList<>();
    private int length;
    private boolean closed = true;

    /**
     * Adds a text of the template.
     *
     * @param text the text.
     * @param start the offset in the source file at which it is written.
     * @param end the offset in the source file after it.
     */
    public void addText(String text, int start, int end) {
        texts.add(new Text(length, text, start, end));
        length += text.length();
        scanner.append(text);
    }

    /**
     * Adds a value of the template.
     *
     * @param types the qualified name of the type of the value, followed by those of its supertypes; empty when the
     *              type is not known.
     * @return the error to report at the value, or empty when it has none for certain.
     */
    public Optional<String> addValue(List<String> types) {
        boolean addsNoText = isClosed(types);
        boolean bound = addsNoText && types.stream().noneMatch(NAME_TYPES::contains);
        boolean misplaced = bound && scanner.isInsideLiteral();
        // A bound value inside a literal is an error of its own. What follows it is shifted by it.
        closed &= addsNoText && !misplaced;
        return misplaced ? Optional.of(VALUE_IN_LITERAL) : Optional.empty();
    }

    /** Checks whether a value can add no SQL text of its own: Storm binds every object that is not one of its types. */
    private static boolean isClosed(List<String> types) {
        return !types.isEmpty()
                && !GENERAL_TYPES.contains(types.get(0))
                && (types.stream().noneMatch(type -> type.startsWith(STORM_PACKAGE))
                        || types.stream().anyMatch(CLOSED_STORM_TYPES::contains));
    }

    /**
     * Returns what the template leaves open, which is a problem in a complete statement.
     *
     * @param source the text of the source file.
     * @return the problem, or empty when the template leaves nothing open for certain.
     */
    public Optional<Problem> findProblem(CharSequence source) {
        return closed
                ? scanner.findFault().map(finding -> new Problem(locate(finding, source), message(finding)))
                : Optional.empty();
    }

    /**
     * Returns the offset in the source file of a finding. The value of a text can differ from how it is written, by an
     * escape sequence or by its indentation. The character is therefore looked up by its rank among its equals, and
     * the start of the text is the answer where the two do not hold the same number of them.
     */
    private int locate(Finding finding, CharSequence source) {
        Text text = texts.stream()
                .filter(candidate -> finding.position() < candidate.position() + candidate.text().length())
                .findFirst()
                .orElseThrow();
        int index = finding.position() - text.position();
        char character = text.text().charAt(index);
        if (text.start() < 0 || text.end() > source.length()) {
            return text.start();
        }
        CharSequence written = source.subSequence(text.start(), text.end());
        List<Integer> occurrences = occurrences(written, character);
        List<Integer> expected = occurrences(text.text(), character);
        return occurrences.size() == expected.size()
                ? text.start() + occurrences.get(expected.indexOf(index))
                : text.start();
    }

    private static List<Integer> occurrences(CharSequence text, char character) {
        List<Integer> occurrences = new ArrayList<>();
        for (int index = 0; index < text.length(); index++) {
            if (text.charAt(index) == character) {
                occurrences.add(index);
            }
        }
        return occurrences;
    }

    private static String message(Finding finding) {
        return switch (finding.fault()) {
            case OPEN_LITERAL -> "This quote opens a SQL string literal that is not closed.";
            case OPEN_IDENTIFIER -> "This quote opens a SQL identifier that is not closed.";
            case OPEN_COMMENT -> "This SQL comment is not closed.";
            case OPEN_PARENTHESIS -> "This parenthesis is not closed in the SQL statement.";
            case SURPLUS_PARENTHESIS -> "This parenthesis closes nothing: the SQL statement has no open one before it.";
        };
    }
}
