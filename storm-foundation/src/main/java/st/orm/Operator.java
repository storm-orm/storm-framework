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
package st.orm;

import org.jspecify.annotations.Nullable;

/**
 * Represents a comparison operator in a SQL query.
 *
 * <p>An operator is of one of four kinds, by the number of values it takes: a {@link Check} takes none, a
 * {@link Comparison} one, a {@link Range} two and a {@link Membership} a list. The methods that build a predicate
 * take the kind, so the compiler checks the values against the operator. A custom operator implements the kind that
 * fits it.</p>
 *
 * <p><strong>Caching contract:</strong> Operators may participate in template caching where the operator instance
 * becomes part of the cache key for a compiled SQL shape. Custom operator implementations must therefore implement
 * stable {@link Object#equals(Object)} and {@link Object#hashCode()} semantics. Two operators must be considered equal
 * (and have the same hash code) if they produce the same SQL shape, so that equivalent templates map to the same cached
 * compilation result.</p>
 */
@SuppressWarnings({"SwitchStatementWithTooFewBranches", "unused"})
public interface Operator {

    /**
     * An operator that takes no value, such as {@link #IS_NULL}.
     *
     * @since 1.17
     */
    interface Check extends Operator {}

    /**
     * An operator that takes one value, or another column in place of the value, such as {@link #EQUALS}.
     *
     * @since 1.17
     */
    interface Comparison extends Operator {}

    /**
     * An operator that takes two values, a lower and an upper bound, such as {@link #BETWEEN}.
     *
     * @since 1.17
     */
    interface Range extends Operator {}

    /**
     * An operator that takes a list of values, such as {@link #IN}.
     *
     * @since 1.17
     */
    interface Membership extends Operator {}

    /**
     * The {@code IN} operator.
     */
    Membership IN = (column, placeholders) -> switch (placeholders.length) {
        case 0 -> "1 <> 1";
        default -> "%s IN (%s)".formatted(requireColumn(column), String.join(", ", placeholders));
    };

    /**
     * The {@code NOT IN} operator.
     */
    Membership NOT_IN = (column, placeholders) -> switch (placeholders.length) {
        case 0 -> "1 = 1";
        default -> "%s NOT IN (%s)".formatted(requireColumn(column), String.join(", ", placeholders));
    };

    /**
     * The {@code =} operator.
     */
    Comparison EQUALS = (column, placeholders) -> format("Equals", 1, placeholders.length, "%s = %s".formatted(requireColumn(column), get(placeholders)));

    /**
     * The {@code <>} operator.
     */
    Comparison NOT_EQUALS = (column, placeholders) -> format("Not equals", 1, placeholders.length, "%s <> %s".formatted(requireColumn(column), Operator.get(placeholders)));

    /**
     * The {@code LIKE} operator.
     */
    Comparison LIKE = (column, placeholders) -> format("Like", 1, placeholders.length, "%s LIKE %s".formatted(requireColumn(column), get(placeholders)));

    /**
     * The {@code NOT LIKE} operator.
     */
    Comparison NOT_LIKE = (column, placeholders) -> format("Not like", 1, placeholders.length, "%s NOT LIKE %s".formatted(requireColumn(column), get(placeholders)));

    /**
     * Matches a column that contains the given text anywhere in its value.
     *
     * <p>The value is literal text rather than a pattern: Storm escapes the characters the database reads as
     * wildcards, adds the wildcards itself and renders {@code column LIKE ? ESCAPE '!'}, so {@code 50%} matches exactly
     * {@code 50%} on every database. Empty text matches every non-null value. Case sensitivity follows the column's
     * collation, as it does for {@link #LIKE}. The operator applies to a single column holding text.</p>
     *
     * @since 1.15
     */
    Comparison CONTAINS = (column, placeholders) -> format("Contains", 1, placeholders.length, "%s LIKE %s ESCAPE '!'".formatted(requireColumn(column), get(placeholders)));

    /**
     * Matches a column that does not contain the given text, the negation of {@link #CONTAINS}.
     *
     * @since 1.15
     */
    Comparison NOT_CONTAINS = (column, placeholders) -> format("Not contains", 1, placeholders.length, "%s NOT LIKE %s ESCAPE '!'".formatted(requireColumn(column), get(placeholders)));

    /**
     * Matches a column whose value starts with the given text. The value is literal text, as for {@link #CONTAINS}.
     *
     * @since 1.15
     */
    Comparison STARTS_WITH = (column, placeholders) -> format("Starts with", 1, placeholders.length, "%s LIKE %s ESCAPE '!'".formatted(requireColumn(column), get(placeholders)));

    /**
     * Matches a column whose value does not start with the given text, the negation of {@link #STARTS_WITH}.
     *
     * @since 1.15
     */
    Comparison NOT_STARTS_WITH = (column, placeholders) -> format("Not starts with", 1, placeholders.length, "%s NOT LIKE %s ESCAPE '!'".formatted(requireColumn(column), get(placeholders)));

    /**
     * Matches a column whose value ends with the given text. The value is literal text, as for {@link #CONTAINS}.
     *
     * @since 1.15
     */
    Comparison ENDS_WITH = (column, placeholders) -> format("Ends with", 1, placeholders.length, "%s LIKE %s ESCAPE '!'".formatted(requireColumn(column), get(placeholders)));

    /**
     * Matches a column whose value does not end with the given text, the negation of {@link #ENDS_WITH}.
     *
     * @since 1.15
     */
    Comparison NOT_ENDS_WITH = (column, placeholders) -> format("Not ends with", 1, placeholders.length, "%s NOT LIKE %s ESCAPE '!'".formatted(requireColumn(column), get(placeholders)));

    /**
     * Matches a column whose value equals the given text, ignoring case.
     *
     * <p>The column and the value are both lowered by the database, {@code LOWER(column) = LOWER(?)}, so the
     * comparison ignores case on every database, whatever the column's collation. It ignores case and nothing else:
     * accents are compared as they are, and a database lowers the letters it knows, which on SQLite without ICU are
     * the ASCII letters. A plain index on the column does not serve the lowered comparison; index the lowered
     * expression where it must be served by one, and use {@link #EQUALS} on a column whose collation ignores case
     * already. The operator applies to a single column holding text.</p>
     *
     * @since 1.15
     */
    Comparison EQUALS_IGNORE_CASE = (column, placeholders) -> format("Equals ignore case", 1, placeholders.length, "LOWER(%s) = LOWER(%s)".formatted(requireColumn(column), get(placeholders)));

    /**
     * Matches a column whose value does not equal the given text, ignoring case, the negation of
     * {@link #EQUALS_IGNORE_CASE}.
     *
     * @since 1.15
     */
    Comparison NOT_EQUALS_IGNORE_CASE = (column, placeholders) -> format("Not equals ignore case", 1, placeholders.length, "LOWER(%s) <> LOWER(%s)".formatted(requireColumn(column), get(placeholders)));

    /**
     * Matches a column that contains the given text anywhere in its value, ignoring case.
     *
     * <p>The value is literal text, as for {@link #CONTAINS}, and the column and the pattern are both lowered by the
     * database: {@code LOWER(column) LIKE LOWER(?) ESCAPE '!'}. The comparison ignores case on every database,
     * whatever the column's collation, and nothing else, as {@link #EQUALS_IGNORE_CASE} describes.</p>
     *
     * @since 1.15
     */
    Comparison CONTAINS_IGNORE_CASE = (column, placeholders) -> format("Contains ignore case", 1, placeholders.length, "LOWER(%s) LIKE LOWER(%s) ESCAPE '!'".formatted(requireColumn(column), get(placeholders)));

    /**
     * Matches a column that does not contain the given text, ignoring case, the negation of
     * {@link #CONTAINS_IGNORE_CASE}.
     *
     * @since 1.15
     */
    Comparison NOT_CONTAINS_IGNORE_CASE = (column, placeholders) -> format("Not contains ignore case", 1, placeholders.length, "LOWER(%s) NOT LIKE LOWER(%s) ESCAPE '!'".formatted(requireColumn(column), get(placeholders)));

    /**
     * Matches a column whose value starts with the given text, ignoring case, as {@link #CONTAINS_IGNORE_CASE}
     * matches it anywhere.
     *
     * @since 1.15
     */
    Comparison STARTS_WITH_IGNORE_CASE = (column, placeholders) -> format("Starts with ignore case", 1, placeholders.length, "LOWER(%s) LIKE LOWER(%s) ESCAPE '!'".formatted(requireColumn(column), get(placeholders)));

    /**
     * Matches a column whose value does not start with the given text, ignoring case, the negation of
     * {@link #STARTS_WITH_IGNORE_CASE}.
     *
     * @since 1.15
     */
    Comparison NOT_STARTS_WITH_IGNORE_CASE = (column, placeholders) -> format("Not starts with ignore case", 1, placeholders.length, "LOWER(%s) NOT LIKE LOWER(%s) ESCAPE '!'".formatted(requireColumn(column), get(placeholders)));

    /**
     * Matches a column whose value ends with the given text, ignoring case, as {@link #CONTAINS_IGNORE_CASE} matches
     * it anywhere.
     *
     * @since 1.15
     */
    Comparison ENDS_WITH_IGNORE_CASE = (column, placeholders) -> format("Ends with ignore case", 1, placeholders.length, "LOWER(%s) LIKE LOWER(%s) ESCAPE '!'".formatted(requireColumn(column), get(placeholders)));

    /**
     * Matches a column whose value does not end with the given text, ignoring case, the negation of
     * {@link #ENDS_WITH_IGNORE_CASE}.
     *
     * @since 1.15
     */
    Comparison NOT_ENDS_WITH_IGNORE_CASE = (column, placeholders) -> format("Not ends with ignore case", 1, placeholders.length, "LOWER(%s) NOT LIKE LOWER(%s) ESCAPE '!'".formatted(requireColumn(column), get(placeholders)));

    /**
     * The {@code >} operator.
     */
    Comparison GREATER_THAN = (column, placeholders) -> format("Greater than", 1 , placeholders.length, "%s > %s".formatted(requireColumn(column), get(placeholders)));

    /**
     * The {@code >=} operator.
     */
    Comparison GREATER_THAN_OR_EQUAL = (column, placeholders) -> format("Greater than or equal", 1, placeholders.length, "%s >= %s".formatted(requireColumn(column), get(placeholders)));

    /**
     * The {@code <} operator.
     */
    Comparison LESS_THAN = (column, placeholders) -> format("Less than", 1, placeholders.length, "%s < %s".formatted(requireColumn(column), get(placeholders)));

    /**
     * The {@code <=} operator.
     */
    Comparison LESS_THAN_OR_EQUAL= (column, placeholders) -> format("Less than or equal", 1, placeholders.length, "%s <= %s".formatted(requireColumn(column), get(placeholders)));

    /**
     * The {@code BETWEEN} operator.
     */
    Range BETWEEN = (column, placeholders) -> format("Between", 2, placeholders.length, "%s BETWEEN %s AND %s".formatted(requireColumn(column), get(placeholders), get(1, placeholders)));

    /**
     * The {@code IS TRUE} operator.
     */
    Check IS_TRUE = (column, placeholders) -> format("Is true", 0, placeholders.length, "%s IS TRUE".formatted(requireColumn(column)));

    /**
     * The {@code IS FALSE} operator.
     */
    Check IS_FALSE = (column, placeholders) -> format("Is false", 0, placeholders.length, "%s IS FALSE".formatted(requireColumn(column)));

    /**
     * The {@code IS NULL} operator.
     */
    Check IS_NULL = (column, placeholders) -> format("Is null", 0, placeholders.length, "%s IS NULL".formatted(requireColumn(column)));

    /**
     * The {@code IS NOT NULL} operator.
     */
    Check IS_NOT_NULL = (column, placeholders) -> format("Is not null", 0, placeholders.length, "%s IS NOT NULL".formatted(requireColumn(column)));

    /**
     * Formats the operator with bind variables matching the specified size.
     *
     * @param column the column to compare.
     * @param placeholders the placeholders to use in the template.
     * @return the formatted operator.
     * @throws IllegalArgumentException if the column is null but required by the operator, or if the number of
     * placeholders is not supported by the operator.
     */
    String format(@Nullable String column, String... placeholders);

    private static String format(String name, int requiredSize, int actualSize, String operator) {
        if (requiredSize != actualSize) {
            throw new IllegalArgumentException("%s operator requires %s value(s). Found %s value(s).".formatted(name, requiredSize, actualSize));
        }
        return operator;
    }

    private static String requireColumn(@Nullable String column) {
        if (column == null) {
            throw new IllegalArgumentException("Column name cannot be null.");
        }
        return column;
    }

    private static String get(String... placeholders) {
        return get(0, placeholders);
    }

    private static String get(int index, String... placeholders) {
        if (index < 0 || index >= placeholders.length) {
            throw new IllegalArgumentException("Unexpected number of placeholders. Expected at least %s but found %d.".formatted(index + 1, placeholders.length));
        }
        return placeholders[index];
    }
}
