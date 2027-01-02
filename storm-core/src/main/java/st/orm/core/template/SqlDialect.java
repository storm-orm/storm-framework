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
package st.orm.core.template;

import static java.util.stream.Collectors.joining;
import static st.orm.Operator.BETWEEN;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.GREATER_THAN;
import static st.orm.Operator.GREATER_THAN_OR_EQUAL;
import static st.orm.Operator.IS_NOT_NULL;
import static st.orm.Operator.IS_NULL;
import static st.orm.Operator.LESS_THAN;
import static st.orm.Operator.LESS_THAN_OR_EQUAL;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SequencedMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import st.orm.Operator;
import st.orm.SqlTemplateException;
import st.orm.core.spi.JsonString;

/**
 * Represents a specific SQL dialect with methods to determine feature support and handle identifier escaping.
 *
 * @since 1.1
 */
public interface SqlDialect {

    /**
     * Returns the name of the SQL dialect.
     *
     * @return the name of the SQL dialect.
     * @since 1.2
     */
    String name();

    /**
     * The forms an UPDATE or DELETE statement can take to reach the rows it writes through other tables, as the update
     * and delete builders do for a condition on a related table or an explicit join.
     *
     * @since 1.16
     */
    enum WriteJoinSyntax {
        /**
         * The statement names one table and tests the conditions on that table on the row itself: {@code UPDATE t a
         * SET c = ? WHERE a.d = ?}. A condition that reaches the rows through other tables matches them by primary key
         * in a subquery that holds the joins: {@code UPDATE t a SET c = ? WHERE a.d = ? AND a.id IN (SELECT a.id FROM t
         * a JOIN u b ON ... WHERE ...)}. A DELETE takes the same form.
         */
        SUBQUERY,
        /**
         * The joins follow the written table in a multiple-table statement: {@code UPDATE t a JOIN u b ON ... SET a.c = ?
         * WHERE ...} and {@code DELETE a FROM t a JOIN u b ON ... WHERE ...}.
         */
        MULTI_TABLE,
        /**
         * The statement names the written table by its alias, and a FROM clause holds the table and its joins:
         * {@code UPDATE a SET a.c = ? FROM t a JOIN u b ON ... WHERE ...} and {@code DELETE a FROM t a JOIN u b ON ...
         * WHERE ...}.
         */
        FROM_CLAUSE
    }

    /**
     * Returns how an UPDATE or DELETE statement reaches its rows through other tables.
     *
     * <p>The default is {@link WriteJoinSyntax#SUBQUERY}. A dialect whose database refuses a subquery that reads the
     * table being written, or that joins tables into an UPDATE and a DELETE of its own, returns that form.</p>
     *
     * @return the form an UPDATE or DELETE takes to reach its rows through other tables.
     * @since 1.16
     */
    default WriteJoinSyntax writeJoinSyntax() {
        return WriteJoinSyntax.SUBQUERY;
    }

    /**
     * Returns the alias of the table an UPDATE or DELETE writes as it follows the table's name, such as {@code p} in
     * {@code UPDATE pet p SET ...}, for a statement of the form {@link WriteJoinSyntax#SUBQUERY}.
     *
     * <p>The default is the alias itself, as in a FROM clause. A dialect whose database takes the alias of a written
     * table only behind a keyword returns it with the keyword.</p>
     *
     * @param alias the alias.
     * @return the alias as it follows the table's name.
     * @since 1.17
     */
    default String writtenTableAlias(String alias) {
        return alias;
    }

    /**
     * Indicates whether the SQL dialect supports multi-value tuples in the IN clause.
     *
     * @return {@code true} if multi-value tuples are supported, {@code false} otherwise.
     * @since 1.2
     */
    boolean supportsMultiValueTuples();

    /**
     * Returns the columns to emit in GROUP BY for an identity grouping: one row per row of a table.
     *
     * <p>The caller states the identity and the dialect states what it takes to express it here. Most products
     * resolve functional dependency from a grouped key and accept the key alone, which is what this returns.
     * A product that does not implement the relaxation overrides this and returns {@code selected}, because it
     * requires every non-aggregated column of the select list to appear in the GROUP BY.</p>
     *
     * <p>Both column lists describe the same rows, so the choice never changes what the statement returns: the key
     * identifies one row of the table and the selected columns are read from that row. Only the text differs.</p>
     *
     * @param key the columns identifying one row of the table.
     * @param selected the columns of that table the select list carries.
     * @return the columns to emit, in the order they should appear.
     * @since 1.14
     */
    default List<Column> groupBy(List<Column> key, List<Column> selected) {
        return key;
    }

    /**
     * Returns the pattern for valid identifiers.
     *
     * @return the pattern for valid identifiers.
     * @since 1.2
     */
    Pattern getValidIdentifierPattern();

    /**
     * Indicates whether the given name is a keyword in this SQL dialect.
     *
     * @param name the name to check.
     * @return {@code true} if the name is a keyword, {@code false} otherwise.
     * @since 1.2
     */
    boolean isKeyword(String name);

    /**
     * Escapes the given database identifier (e.g., table or column name) according to this SQL dialect.
     *
     * @param name the identifier to escape (must not be {@code null})
     * @return the escaped identifier
     */
    String escape(String name);

    /**
     * Returns a safe identifier for the given name, possibly escaping it if it is a keyword or contains invalid
     * characters.
     *
     * @param name the name to check.
     * @return a safe identifier for the given name.
     * @since 1.2
     */
    default String getSafeIdentifier(String name) {
        if (isKeyword(name) || !getValidIdentifierPattern().matcher(name).matches()) {
            return escape(name);
        }
        return name;
    }

    /**
     * Returns the pattern for single line comments.
     *
     * @return the pattern for single line comments.
     * @since 1.2
     */
    Pattern getSingleLineCommentPattern();

    /**
     * Returns the pattern for multi line comments.
     *
     * @return the pattern for multi line comments.
     * @since 1.2
     */
    Pattern getMultiLineCommentPattern();

    /**
     * Returns the pattern for identifiers.
     *
     * @return the pattern for identifiers.
     * @since 1.2
     */
    Pattern getIdentifierPattern();

    /**
     * Returns the pattern for string literals.
     *
     * @return the pattern for string literals.
     * @since 1.2
     */
    Pattern getQuoteLiteralPattern();

    /**
     * Returns the string literal that the database reads as the given text.
     *
     * <p>A quote is doubled. A dialect in which another character has a meaning inside a literal, such as a
     * backslash, escapes that too.</p>
     *
     * @param text the text.
     * @return the string literal, with its quotes.
     * @since 1.17
     */
    default String toStringLiteral(String text) {
        return "'%s'".formatted(text.replace("'", "''"));
    }

    /**
     * Returns the expression with which a statement writes a parameter to a column.
     *
     * <p>A {@code null} is bound without a type, and a database can refuse one for a column of some types. A dialect for
     * such a database casts the parameter to the type of the column.</p>
     *
     * @param parameter the parameter, as the statement names it.
     * @param type the type of the values that are bound for the column.
     * @return the parameter, or an expression that holds it once.
     * @since 1.18
     */
    default String writeExpression(String parameter, Class<?> type) {
        return parameter;
    }

    /**
     * Returns the literal that the database reads as the given bytes.
     *
     * @param bytes the bytes.
     * @return the binary literal.
     * @since 1.18
     */
    default String toBinaryLiteral(byte[] bytes) {
        return "X'%s'".formatted(HexFormat.of().formatHex(bytes));
    }

    /**
     * Builds a multi-value IN clause.
     *
     * <p>The provided values are processed in a deterministic order. First, the list is iterated row by row. For each
     * row, the values of the map are then processed in the map’s iteration order. This order is used both for SQL
     * rendering and for parameter binding.</p>
     *
     * @param values the multi-row values to use in the IN clause. Each map represents a single row.
     * @param parameterFunction the function responsible for binding the parameters to the SQL template and returning
     * the string representation of each parameter, either a '?' placeholder or a literal value.
     * @return the string that represents the multi-value IN clause.
     * @throws SqlTemplateException if the values are incompatible.
     * @since 1.2
     */
    String multiValueIn(List<SequencedMap<String, Object>> values,
                        Function<Object, String> parameterFunction)
            throws SqlTemplateException;

    /**
     * Builds a multi-column expression for the given operator.
     *
     * <p>This method generalizes {@link #multiValueIn} to support all comparison operators when multiple columns are
     * involved (e.g., inline records or compound keys). The default implementation produces universally supported SQL.
     * Dialects that support tuple comparison syntax can override this method to produce more
     * compact SQL like {@code (a, b) > (?, ?)}.</p>
     *
     * <p>For comparison operators ({@code >}, {@code >=}, {@code <}, {@code <=}), the default implementation uses
     * lexicographic expansion. For example, {@code (a, b) > (v1, v2)} expands to:</p>
     * <pre>{@code (a > v1) OR (a = v1 AND b > v2)}</pre>
     *
     * <p>The provided values are processed in a deterministic order. The {@code parameterFunction} is called for each
     * value in the order they appear in the generated SQL, which may differ from the input order when values are
     * repeated (e.g., in lexicographic expansion). This same method must be used for both compilation and binding to
     * ensure the parameter order is consistent.</p>
     *
     * @param operator the comparison operator to apply.
     * @param values the multi-row values. Each map represents a single row of column-name-to-value mappings.
     * @param parameterFunction the function responsible for binding the parameters to the SQL template and returning
     *                          the string representation of each parameter, either a '?' placeholder or a literal value.
     * @return the SQL fragment representing the multi-column expression.
     * @throws SqlTemplateException if the operator is not supported for multi-column expressions.
     * @since 1.9
     */
    default String multiColumnExpression(Operator operator,
                                         List<SequencedMap<String, Object>> values,
                                         Function<Object, String> parameterFunction)
            throws SqlTemplateException {
        if (operator == EQUALS || operator == Operator.IN) {
            return multiValueIn(values, parameterFunction);
        }
        if (operator == Operator.NOT_EQUALS || operator == Operator.NOT_IN) {
            // NOT has higher precedence than AND in SQL, so we always need parentheses to ensure NOT
            // applies to the entire expression: NOT (a = ? AND b = ?).
            return "NOT (%s)".formatted(multiValueIn(values, parameterFunction));
        }
        if (operator == IS_NULL) {
            if (values.size() != 1) {
                throw new SqlTemplateException("IS_NULL operator requires exactly one value set.");
            }
            return values.getFirst().keySet().stream()
                    .map(IS_NULL::format)
                    .collect(joining(" AND "));
        }
        if (operator == IS_NOT_NULL) {
            if (values.size() != 1) {
                throw new SqlTemplateException("IS_NOT_NULL operator requires exactly one value set.");
            }
            return values.getFirst().keySet().stream()
                    .map(IS_NOT_NULL::format)
                    .collect(joining(" AND "));
        }
        // Lexicographic comparison operators.
        if (operator == GREATER_THAN || operator == GREATER_THAN_OR_EQUAL
                || operator == LESS_THAN || operator == LESS_THAN_OR_EQUAL) {
            if (values.size() != 1) {
                throw new SqlTemplateException("Comparison operator requires exactly one value set for multi-column expression.");
            }
            return lexicographicComparison(operator, values.getFirst(), parameterFunction);
        }
        if (operator == BETWEEN) {
            if (values.size() != 2) {
                throw new SqlTemplateException("BETWEEN operator requires exactly two value sets for multi-column expression.");
            }
            String lower = lexicographicComparison(GREATER_THAN_OR_EQUAL, values.getFirst(), parameterFunction);
            String upper = lexicographicComparison(LESS_THAN_OR_EQUAL, values.getLast(), parameterFunction);
            return "(%s AND %s)".formatted(lower, upper);
        }
        throw new SqlTemplateException("Operator %s is not supported for multi-column expressions.".formatted(operator));
    }

    /**
     * Builds a lexicographic comparison for multiple columns.
     *
     * <p>For columns {@code (a, b, c)} with values {@code (v1, v2, v3)} and operator {@code >}, this produces:</p>
     * <pre>{@code (a > v1) OR (a = v1 AND b > v2) OR (a = v1 AND b = v2 AND c > v3)}</pre>
     *
     * <p>For {@code >=}, the last column uses {@code >=} while all others use {@code >}:</p>
     * <pre>{@code (a > v1) OR (a = v1 AND b > v2) OR (a = v1 AND b = v2 AND c >= v3)}</pre>
     *
     * @param operator the comparison operator ({@code >}, {@code >=}, {@code <}, or {@code <=}).
     * @param valueMap the column-name-to-value mappings in column order.
     * @param parameterFunction the function for binding parameters.
     * @return the lexicographic comparison SQL fragment.
     */
    private static String lexicographicComparison(Operator operator,
                                                  SequencedMap<String, Object> valueMap,
                                                  Function<Object, String> parameterFunction) {
        // Determine the strict and non-strict variants of the operator.
        Operator strictOperator;
        boolean includeEqual;
        if (operator == GREATER_THAN) {
            strictOperator = GREATER_THAN;
            includeEqual = false;
        } else if (operator == GREATER_THAN_OR_EQUAL) {
            strictOperator = GREATER_THAN;
            includeEqual = true;
        } else if (operator == LESS_THAN) {
            strictOperator = LESS_THAN;
            includeEqual = false;
        } else {
            // LESS_THAN_OR_EQUAL
            strictOperator = LESS_THAN;
            includeEqual = true;
        }
        List<Map.Entry<String, Object>> entries = new ArrayList<>(valueMap.entrySet());
        int columnCount = entries.size();
        List<String> disjuncts = new ArrayList<>();
        for (int i = 0; i < columnCount; i++) {
            List<String> conjuncts = new ArrayList<>();
            // Add equality conditions for all preceding columns.
            for (int j = 0; j < i; j++) {
                var entry = entries.get(j);
                conjuncts.add(EQUALS.format(entry.getKey(), parameterFunction.apply(entry.getValue())));
            }
            // Add the comparison condition for the current column.
            var entry = entries.get(i);
            boolean isLastColumn = (i == columnCount - 1);
            Operator columnOperator = (isLastColumn && includeEqual) ? operator : strictOperator;
            conjuncts.add(columnOperator.format(entry.getKey(), parameterFunction.apply(entry.getValue())));
            disjuncts.add(conjuncts.size() == 1 ? conjuncts.getFirst() : "(%s)".formatted(String.join(" AND ", conjuncts)));
        }
        return disjuncts.size() == 1 ? disjuncts.getFirst() : "(%s)".formatted(String.join(" OR ", disjuncts));
    }

    /**
     * Returns whether a derived table can name its columns after its alias, as in {@code FROM (...) c (column_1)}.
     *
     * <p>A statement that counts the rows of a query uses it, as the query can have columns that share a name or have
     * none. {@code true} by default, as in standard SQL. A database that does not know these names returns
     * {@code false}, and then has to accept such columns in a derived table.</p>
     *
     * @return {@code true} if a derived table can name its columns.
     * @since 1.18
     */
    default boolean supportsDerivedColumnNames() {
        return true;
    }

    /**
     * Returns {@code true} if the limit should be applied after the SELECT clause, {@code false} to apply the limit at
     * the end of the query.
     *
     * @return {@code true} if the limit should be applied after the SELECT clause, {@code false} to apply the limit at
     * the end of the query.
     * @since 1.2
     */
    boolean applyLimitAfterSelect();

    /**
     * Returns the LIMIT clause for the given limit, with the value inlined as a literal rather than bound.
     *
     * <p>Inlining is deliberate. A literal lets the planner see the value at plan time and choose an
     * early-terminating plan (an index scan plus a nested loop that stops after {@code limit} rows), which is exactly
     * what pagination wants. A bound limit forces a generic plan for an unknown row count, which is materially slower
     * for small pages over large tables, and a planner that caches a generic plan for a prepared statement degrades
     * to it after a few executions. Limits come from a small, fixed set of page sizes, so inlining
     * them costs negligible plan-cache churn in return.</p>
     *
     * @param limit the maximum number of records to return.
     * @return the LIMIT clause with the value inlined as a literal.
     * @since 1.2
     */
    String limit(int limit);

    /**
     * Returns the OFFSET clause for the given offset, with the value inlined as a literal rather than bound.
     *
     * <p>Inlined for the same reason as {@link #limit(int)}: a literal lets the planner account for the value at plan
     * time, and offsets come from a small, fixed set of page positions, so inlining costs negligible plan-cache
     * churn.</p>
     *
     * @param offset the offset.
     * @return the OFFSET clause with the value inlined as a literal.
     * @since 1.2
     */
    String offset(int offset);

    /**
     * Returns the combined LIMIT/OFFSET clause, with both values inlined as literals rather than bound; see
     * {@link #limit(int)} for why.
     *
     * @param offset the offset.
     * @param limit the maximum number of records to return.
     * @return the LIMIT/OFFSET clause with both values inlined as literals.
     * @since 1.2
     */
    String limit(int offset, int limit);

    /**
     * Returns the ORDER BY clause an offset needs where the database refuses an offset on an unordered result, or
     * {@code null} where it accepts one. The clause renders only when a query applies an offset without an ordering
     * of its own, so an unordered first page reads the same on every database.
     *
     * @return the ORDER BY clause for an unordered offset, or {@code null} if none is needed.
     * @since 1.14
     */
    default @Nullable String orderByForOffset() {
        return null;
    }

    /**
     * Renders the optimizer hints a query builder carries, in the database's own hint syntax, or returns an empty
     * string when the database has no hint syntax, in which case the hints are left out: a hint never changes what a
     * statement returns. {@link #applyOptimizerHintAfterKeyword()} says where the rendered hints go.
     *
     * <p>Empty by default. A dialect whose database reads hints renders all of them in one comment or clause, since
     * a database reads a statement's hints from one place.</p>
     *
     * @param hints the hint texts, in the order they were added, never empty.
     * @return the rendered hints, or an empty string when the database has no hint syntax.
     * @since 1.15
     */
    default String optimizerHint(List<String> hints) {
        return "";
    }

    /**
     * Returns {@code true} if optimizer hints go right after the statement's leading keyword, as a
     * {@code /*+ ... *}{@code /} comment does, and {@code false} if they end the statement, as an
     * {@code OPTION (...)} clause does.
     *
     * @return {@code true} to render the hints after the leading keyword, {@code false} to render them at the end of
     * the statement.
     * @since 1.15
     */
    default boolean applyOptimizerHintAfterKeyword() {
        return true;
    }

    /**
     * Returns the kind of index the database has for substring matching, as the search advice names it, such as
     * {@code a trigram index}, or {@code null} where the database has none. Such an index serves a match anywhere
     * and at a word start over the lowered column; without one, the advice points to a word-suffix table.
     *
     * <p>The default is {@code null}: no index of the database serves a substring.</p>
     *
     * @return the kind of index, or {@code null}.
     * @since 1.16
     */
    default @Nullable String substringIndex() {
        return null;
    }

    /**
     * The characters a word follows in a value, besides the value's start: a space, and the punctuation that joins
     * or separates the words of a name, so that a word-start match of {@code marie} finds "Anne-Marie",
     * {@code brien} "O'Brien" and {@code john} "St. John". The set is the same on every database, so a word start
     * finds the same rows everywhere, and a word-suffix table that stands in for a substring index splits its values
     * on the same set.
     *
     * @since 1.16
     */
    String WORD_SEPARATORS = " -'(/:.,";

    /**
     * Renders a word-start match of an expression against a typed word, ignoring case: the word at the start of the
     * value, or after one of the {@link #WORD_SEPARATORS}. Each pattern the comparison compares is bound through
     * the given function, which returns the placeholder of the value it binds; the dialect calls it once per
     * pattern, in the order the comparison names them, so a statement binds its values as it rendered them.
     *
     * <p>The default renders a {@code LIKE} per pattern, the word as a prefix and the word behind each separator,
     * with the word escaped by {@link #escapeLike(String)} and the expression and each placeholder lowered. A
     * dialect whose database matches a regular expression renders its operator against the one pattern
     * {@link #wordStartRegex(String)} builds, which an index for substring matching serves as it serves a
     * {@code LIKE}.</p>
     *
     * @param expression the expression to match, a column or a function call around one.
     * @param word the typed word, as the input holds it.
     * @param bind binds a pattern and returns its placeholder.
     * @return the comparison, one term in a condition.
     * @since 1.16
     */
    default String wordStartMatch(String expression, String word, Function<String, String> bind) {
        String escaped = escapeLike(word);
        var terms = new ArrayList<String>(WORD_SEPARATORS.length() + 1);
        terms.add("LOWER(%s) LIKE LOWER(%s) ESCAPE '!'".formatted(expression, bind.apply(escaped + "%")));
        for (char separator : WORD_SEPARATORS.toCharArray()) {
            terms.add("LOWER(%s) LIKE LOWER(%s) ESCAPE '!'".formatted(expression,
                    bind.apply("%" + separator + escaped + "%")));
        }
        return String.join(" OR ", terms);
    }

    /**
     * Returns the regular expression that matches a word at a word start: at the start of the value or after one of
     * the {@link #WORD_SEPARATORS}, with the characters the word holds matched literally. The expression uses the
     * syntax the common regular expression engines share: an anchor, a bracket expression and backslash escapes.
     *
     * @param word the typed word.
     * @return the regular expression.
     * @since 1.16
     */
    static String wordStartRegex(String word) {
        // The hyphen leads the bracket expression, where every engine reads it as itself.
        return "(^|[-" + WORD_SEPARATORS.replace("-", "") + "])" + escapeRegex(word);
    }

    /**
     * Escapes text so that a regular expression built from it matches the text literally: each character the
     * common engines read as syntax is preceded by a backslash.
     */
    private static String escapeRegex(String text) {
        var escaped = new StringBuilder(text.length() + 8);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ("\\^$.|?*+()[]{}".indexOf(c) >= 0) {
                escaped.append('\\');
            }
            escaped.append(c);
        }
        return escaped.toString();
    }

    /**
     * Escapes text so that a {@code LIKE} pattern built from it matches the text literally. Every character the
     * database reads as a wildcard, and the escape character itself, is preceded by {@code !}, the escape character
     * that {@link Operator#CONTAINS}, {@link Operator#STARTS_WITH}, {@link Operator#ENDS_WITH} and their negations
     * render. No other character is escaped, since a database may refuse an escape character that precedes anything
     * but a wildcard or itself.
     *
     * <p>The default escapes {@code %} and {@code _}, the wildcards of standard SQL. A dialect whose database reads
     * further characters as wildcards escapes those as well.</p>
     *
     * @param text the text to match literally.
     * @return the escaped text, without the wildcards the operator adds.
     * @since 1.15
     */
    default String escapeLike(String text) {
        return escapeLike(text, "%_");
    }

    /**
     * Escapes the given wildcard characters and the escape character {@code !} in the text, for
     * {@link #escapeLike(String)}.
     *
     * @param text the text to match literally.
     * @param wildcards the characters the database reads as wildcards.
     * @return the escaped text.
     * @since 1.15
     */
    static String escapeLike(String text, String wildcards) {
        var escaped = new StringBuilder(text.length() + 8);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '!' || wildcards.indexOf(c) >= 0) {
                escaped.append('!');
            }
            escaped.append(c);
        }
        return escaped.toString();
    }

    /**
     * The statement that makes the database itself refuse writes in the transaction that has just begun. Storm
     * sends it as the first statement of every read-only transaction it opens, right after the connection's
     * read-only flag is set and autocommit is switched off, so the database enforces the mode whatever the driver
     * does with the flag.
     *
     * <p>Empty by default: a database without such a statement has nothing to send, and a dialect whose driver
     * already carries the flag to the server keeps it empty as well,
     * since a second statement would only cost a round trip. A dialect whose driver keeps the flag to itself, or
     * carries it only from some release on, returns the statement.</p>
     *
     * @return the statement that opens the transaction read-only on the server, or empty when there is none to
     * send.
     * @since 1.14
     */
    default Optional<String> readOnlyTransactionStatement() {
        return Optional.empty();
    }

    /**
     * Returns the classifier of the errors the dialect's database reports. Storm asks it whether a failure of a
     * statement or a commit is transient, and what rule of a table a refused write broke.
     *
     * <p>The default is {@link SqlFailureClassifier#STANDARD}, which recognises the SQL states the standard assigns.
     * A dialect returns the classifier that reads its database's own codes and names.</p>
     *
     * @return the classifier of the database's errors.
     * @since 1.16
     */
    default SqlFailureClassifier sqlFailureClassifier() {
        return SqlFailureClassifier.STANDARD;
    }

    /**
     * Returns whether the database refuses a value larger than its column's declared size: a string longer than a
     * character column's length, or a decimal with more digits before the decimal point than the column's
     * precision holds. The checks of {@code validate} compare a value with the column's declared size only where
     * the database would refuse it, so they are never stricter than the database.
     *
     * <p>{@code true} by default. A database that stores any value whatever the declared size returns
     * {@code false}.</p>
     *
     * @return {@code true} if the database enforces the declared sizes of its columns.
     * @since 1.16
     */
    default boolean enforcesColumnSizes() {
        return true;
    }

    /**
     * Returns {@code true} if the lock hint should be applied after the FROM clause, {@code false} to apply the lock
     * hint at the end of the query.
     *
     * @return {@code true} if the lock hint should be applied after the FROM clause, {@code false} to apply the lock
     * hint at the end of the query.
     * @since 1.2
     */
    boolean applyLockHintAfterFrom();

    /**
     * Returns the lock hint for a shared reading lock, under which other transactions can read the selected rows and
     * not change them.
     *
     * @return the lock hint, or an empty string if the database has no such lock, for which {@code forShare()} raises an
     * exception.
     * @since 1.2
     */
    String forShareLockHint();

    /**
     * Returns the lock hint for a write lock, under which other transactions can neither change nor lock the selected
     * rows.
     *
     * @return the lock hint, or an empty string if the database has no such lock, for which {@code forUpdate()} raises an
     * exception.
     * @since 1.2
     */
    String forUpdateLockHint();

    /**
     * Sets a text parameter on the given prepared statement.
     *
     * <p>The default implementation uses {@link PreparedStatement#setString(int, String)}. Dialects whose JDBC driver
     * binds a long text in a way that not every statement accepts override this method.</p>
     *
     * @param preparedStatement the prepared statement.
     * @param index the parameter index.
     * @param text the text.
     * @throws SQLException if a database access error occurs.
     * @since 1.18
     */
    default void setParameter(PreparedStatement preparedStatement, int index, String text) throws SQLException {
        preparedStatement.setString(index, text);
    }

    /**
     * Sets a binary parameter on the given prepared statement.
     *
     * <p>The default implementation uses {@link PreparedStatement#setBytes(int, byte[])}. Dialects whose JDBC driver
     * binds a long value in a way that not every statement accepts override this method.</p>
     *
     * @param preparedStatement the prepared statement.
     * @param index the parameter index.
     * @param bytes the bytes.
     * @throws SQLException if a database access error occurs.
     * @since 1.18
     */
    default void setParameter(PreparedStatement preparedStatement, int index, byte[] bytes) throws SQLException {
        preparedStatement.setBytes(index, bytes);
    }

    /**
     * Sets a UUID parameter on the given prepared statement.
     *
     * <p>The default implementation sets the UUID as a string, which is compatible with databases that store UUIDs as
     * character types. Dialects that support native UUID types should override this method to use
     * {@link PreparedStatement#setObject(int, Object)}.</p>
     *
     * @param preparedStatement the prepared statement.
     * @param index the parameter index.
     * @param uuid the UUID value.
     * @throws SQLException if a database access error occurs.
     * @since 1.9
     */
    default void setParameter(PreparedStatement preparedStatement, int index,
                              UUID uuid) throws SQLException {
        preparedStatement.setString(index, uuid.toString());
    }

    /**
     * Sets a {@link Timestamp} parameter on the given prepared statement.
     *
     * <p>The default implementation uses {@link PreparedStatement#setTimestamp(int, Timestamp, Calendar)}.
     * Dialects where the JDBC driver does not store timestamps in a text-comparable format should override this
     * method to bind the timestamp in a format that ensures round-trip consistency for optimistic lock
     * comparisons.</p>
     *
     * @param preparedStatement the prepared statement.
     * @param index the parameter index.
     * @param timestamp the timestamp value.
     * @param calendar the calendar to use for timezone conversion.
     * @throws SQLException if a database access error occurs.
     * @since 1.11
     */
    default void setParameter(PreparedStatement preparedStatement, int index,
                              Timestamp timestamp, Calendar calendar) throws SQLException {
        preparedStatement.setTimestamp(index, timestamp, calendar);
    }

    /**
     * Sets a time parameter on the given prepared statement, with the milliseconds of the time.
     *
     * <p>The default implementation uses {@link PreparedStatement#setTime(int, Time)}. Dialects whose JDBC driver binds
     * such a value as a type that does not compare with a time column override this method.</p>
     *
     * @param preparedStatement the prepared statement.
     * @param index the parameter index.
     * @param time the time value.
     * @throws SQLException if a database access error occurs.
     * @since 1.18
     */
    default void setParameter(PreparedStatement preparedStatement, int index, LocalTime time) throws SQLException {
        // Time.valueOf keeps whole seconds only, so the milliseconds are added to it.
        preparedStatement.setTime(index, new Time(Time.valueOf(time).getTime() + time.getNano() / 1_000_000));
    }

    /**
     * Sets a serialized JSON parameter on the given prepared statement.
     *
     * <p>The default implementation sets the JSON as a text, which is compatible with databases that store JSON
     * in character types or have implicit string-to-JSON conversion. Dialects with strictly typed native JSON
     * columns override this method, for example to bind the value as an untyped parameter so the server casts it to
     * its native JSON type.</p>
     *
     * @param preparedStatement the prepared statement.
     * @param index the parameter index.
     * @param json the serialized JSON value.
     * @throws SQLException if a database access error occurs.
     * @since 1.12
     */
    default void setParameter(PreparedStatement preparedStatement, int index,
                              JsonString json) throws SQLException {
        setParameter(preparedStatement, index, json.value());
    }

    /**
     * Returns whether the JDBC driver returns the value of a {@code DATE} column as a {@code LocalDate} through
     * {@link ResultSet#getObject(int, Class)}.
     *
     * <p>Where it does, a {@code LocalDate} is read from a {@code DATE} column as the calendar date it is. Elsewhere
     * it is read as a {@code java.sql.Date}, which every driver returns and which computes the date in the time zone
     * of the JVM for every row. A driver may refuse the direct read, so a dialect confirms it.</p>
     *
     * @return {@code true} if a {@code LocalDate} is read directly from a {@code DATE} column.
     * @since 1.17
     */
    default boolean readsDateAsLocalDate() {
        return false;
    }

    /**
     * Returns whether the JDBC driver reports the type of a column that a query computes, such as {@code COUNT(*)}, in
     * the metadata of the result.
     *
     * <p>The default is {@code true}. A dialect whose database types the values rather than the columns returns
     * {@code false}: schema validation then checks that the query of a {@link st.orm.ProjectionQuery} returns the
     * columns of its projection, and leaves out their types. A {@code LocalDate} is then read directly from every
     * column where {@link #readsDateAsLocalDate()} is {@code true}, as the metadata does not tell a date.</p>
     *
     * @return {@code true} if the metadata of a result holds the type of a computed column.
     * @since 1.18
     */
    default boolean reportsExpressionTypes() {
        return true;
    }

    /**
     * Returns the name that {@link java.sql.JDBCType} has for a column type, for a type that the code of the JDBC
     * driver does not tell: one that has a code of the database's own, or a general code such as
     * {@link java.sql.Types#OTHER}. Schema validation checks a field against the type with that name, in place of the
     * code that the driver reports. Where {@link #reportsExpressionTypes()} is {@code false}, it accepts what fits either.
     *
     * @param typeName the type name that the driver reports.
     * @return the name of the {@code JDBCType} the type stands for, or the given name where there is none to add.
     * @since 1.18
     */
    default String jdbcTypeName(String typeName) {
        return typeName;
    }

    /**
     * Returns whether a column of the given type accepts the JSON that
     * {@link #setParameter(PreparedStatement, int, JsonString)} binds, although the driver does not report the type as a
     * text.
     *
     * <p>Schema validation accepts a JSON field on a text column by itself, and on a column of a type for which this
     * method returns {@code true}. The default is {@code false}.</p>
     *
     * @param typeName the type name that the driver reports.
     * @return {@code true} if a column of the type accepts the JSON that the dialect binds.
     * @since 1.18
     */
    default boolean acceptsJson(String typeName) {
        return false;
    }

    /**
     * Returns the condition that a column holds the same JSON as another expression.
     *
     * <p>The default compares the texts. A database that has a type for JSON does not take a text for the same value as
     * a column of that type, so the dialect of such a database compares both sides as JSON, whether the column has that
     * type or holds a text.</p>
     *
     * @param column the column, as the statement names it.
     * @param other the parameter, the literal or the other column.
     * @return the condition, which holds each side once and in the order given.
     * @since 1.18
     */
    default String jsonEquals(String column, String other) {
        return "%s = %s".formatted(column, other);
    }

    /**
     * Returns whether the database takes the type of a parameter into account, and refuses to compare a column with a
     * parameter of a type that it has no operator for, such as a number with a boolean.
     *
     * <p>The default is {@code false}: the database converts the value to the type of the column. Where a dialect
     * returns {@code true}, schema validation asks the database whether each column can be compared with a value of its
     * field.</p>
     *
     * @return {@code true} if the database checks the types of parameters.
     * @since 1.18
     */
    default boolean checksParameterTypes() {
        return false;
    }

    /**
     * Returns the SQL statement for getting the next value of the given sequence.
     *
     * @param sequenceName the name of the sequence.
     * @return the SQL statement for getting the next value of the given sequence.
     * @since 1.6
     */
    String sequenceNextVal(String sequenceName);

    /**
     * Strategy for discovering sequences in the database schema.
     *
     * @since 1.9
     */
    enum SequenceDiscoveryStrategy {
        /** Use {@code INFORMATION_SCHEMA.SEQUENCES}. */
        INFORMATION_SCHEMA,
        /** Use {@code INFORMATION_SCHEMA.TABLES} rows with {@code TABLE_TYPE = 'SEQUENCE'}. */
        INFORMATION_SCHEMA_TABLES,
        /** Sequences are not discoverable; skip sequence validation. */
        NONE
    }

    /**
     * Strategy for discovering primary keys, unique keys, and foreign keys in the database schema.
     *
     * <p>The default {@link #INFORMATION_SCHEMA} strategy executes a small number of bulk SQL queries against
     * standard {@code INFORMATION_SCHEMA} views, regardless of the number of tables in the schema. This is
     * significantly faster than the per-table {@link #JDBC_METADATA} fallback when the database is accessed over
     * a high-latency connection.</p>
     *
     * @since 1.9
     */
    enum ConstraintDiscoveryStrategy {
        /**
         * Per-table JDBC {@link java.sql.DatabaseMetaData} calls. Safe, portable fallback that works with any
         * JDBC driver but issues three metadata queries per table in the schema.
         */
        JDBC_METADATA,
        /**
         * Bulk queries using standard {@code INFORMATION_SCHEMA} views ({@code TABLE_CONSTRAINTS},
         * {@code KEY_COLUMN_USAGE}, {@code REFERENTIAL_CONSTRAINTS}). Requires the driver to expose
         * {@code POSITION_IN_UNIQUE_CONSTRAINT} in {@code KEY_COLUMN_USAGE} for foreign key discovery.
         */
        INFORMATION_SCHEMA,
        /**
         * Bulk queries using {@code INFORMATION_SCHEMA} views with {@code REFERENCED_TABLE_NAME} and
         * {@code REFERENCED_COLUMN_NAME} columns in {@code KEY_COLUMN_USAGE} for foreign key discovery.
         */
        INFORMATION_SCHEMA_REFERENCING
    }

    /**
     * Returns a query that lists the primary and unique keys of one schema in a single statement, or {@code null} to
     * discover them with the {@link #constraintDiscoveryStrategy()}. A dialect whose database lists its constraints in
     * a catalog of its own, rather than in the standard {@code INFORMATION_SCHEMA}, supplies the query here.
     *
     * <p>The query takes the schema name as its only parameter and returns one row per key column, with
     * {@code CONSTRAINT_TYPE} ({@code PRIMARY KEY} or {@code UNIQUE}), {@code CONSTRAINT_NAME}, {@code TABLE_NAME},
     * {@code COLUMN_NAME} and {@code ORDINAL_POSITION} (starting at 1). Without a schema name to bind, the strategy is
     * used instead.</p>
     *
     * @return the query, or {@code null} to use the strategy.
     * @since 1.16
     */
    default @Nullable String keyDiscoveryQuery() {
        return null;
    }

    /**
     * Returns a query that lists the foreign keys of one schema in a single statement, or {@code null} to discover
     * them with the {@link #constraintDiscoveryStrategy()}.
     *
     * <p>The query takes the schema name as its only parameter and returns one row per foreign key column, in key
     * order, with {@code FK_TABLE} and {@code FK_COLUMN}, the referencing table and column, {@code FK_NAME}, the name
     * of the foreign key constraint, which the columns of a compound key share, and {@code PK_TABLE} and
     * {@code PK_COLUMN}, the referenced ones. Without a schema name to bind, the strategy is used instead.</p>
     *
     * @return the query, or {@code null} to use the strategy.
     * @since 1.16
     */
    default @Nullable String foreignKeyDiscoveryQuery() {
        return null;
    }

    /**
     * Returns a query that lists the partitions of the tables of one schema, or {@code null} for a database whose
     * errors do not name them. A database that reports the partition for a row of a partitioned table supplies the
     * query, which tells a partition from a table that refers to the row.
     *
     * <p>The query takes the schema name as its only parameter and returns one row per table and partition, with
     * {@code TABLE_NAME}, the partitioned table, and {@code PARTITION_NAME}. A partition that is partitioned itself is
     * listed as a table as well, and its partitions are also listed for the tables above it.</p>
     *
     * @return the query, or {@code null} where there is nothing to tell apart.
     * @since 1.18
     */
    default @Nullable String partitionDiscoveryQuery() {
        return null;
    }

    /**
     * Returns a query that lists the sequences of one schema, or {@code null} to discover them with the
     * {@link #sequenceDiscoveryStrategy()}.
     *
     * <p>The query takes the schema name as its only parameter and returns one row per sequence, with
     * {@code SEQUENCE_NAME}. Without a schema name to bind, the strategy is used instead.</p>
     *
     * @return the query, or {@code null} to use the strategy.
     * @since 1.16
     */
    default @Nullable String sequenceDiscoveryQuery() {
        return null;
    }

    /**
     * Returns a query that lists the indexes of one schema, unique and non-unique, in a single statement, or
     * {@code null} to read them per table through {@link java.sql.DatabaseMetaData#getIndexInfo}, which works with any
     * JDBC driver at one metadata query per table.
     *
     * <p>Indexes are not part of the standard {@code INFORMATION_SCHEMA}, so a dialect whose database lists its
     * indexes in a catalog of its own supplies the query here. The query takes the schema name as its only parameter
     * and returns one row per index column, with these columns:</p>
     * <ul>
     *   <li>{@code TABLE_NAME}: the table the index is on.</li>
     *   <li>{@code INDEX_NAME}: the index.</li>
     *   <li>{@code COLUMN_NAME}: the column, or {@code NULL} when the position holds an expression.</li>
     *   <li>{@code ORDINAL_POSITION}: the position of the column within the index, starting at 1. Only the columns an
     *       index is keyed on are listed, not columns it merely carries along.</li>
     *   <li>{@code IS_UNIQUE}: {@code 1} for a unique index, {@code 0} otherwise.</li>
     *   <li>{@code IS_PARTIAL}: {@code 1} for an index that covers only the rows a condition selects, {@code 0}
     *       otherwise.</li>
     * </ul>
     *
     * <p>Without a schema name to bind, the indexes are read per table instead.</p>
     *
     * @return the query, or {@code null} to read the indexes per table.
     * @since 1.16
     */
    default @Nullable String indexDiscoveryQuery() {
        return null;
    }

    /**
     * Returns a query that reads the time zone of the session, or {@code null} where a value keeps its point in time in
     * a column with a time zone, whatever the time zone of the session.
     *
     * <p>Storm binds a point in time as its date and time in UTC. A database that takes a timestamp parameter to be in
     * the time zone of the session stores another point in time in a column with a time zone, unless the session is at
     * UTC. Such a dialect supplies the query, and schema validation refuses the column where the values shift.</p>
     *
     * <p>The query returns one row with one column: a zone id that {@link java.time.ZoneId#of(String)} accepts.</p>
     *
     * @return the query, or {@code null} where the time zone of the session does not matter.
     * @since 1.18
     */
    default @Nullable String sessionTimeZoneQuery() {
        return null;
    }

    /**
     * Returns the strategy for discovering sequences in the database schema.
     *
     * <p>The default strategy queries {@code INFORMATION_SCHEMA.SEQUENCES}. Database dialects that use a different
     * mechanism or do not support sequences at all should override this method.</p>
     *
     * @return the sequence discovery strategy.
     * @since 1.9
     */
    default SequenceDiscoveryStrategy sequenceDiscoveryStrategy() {
        return SequenceDiscoveryStrategy.INFORMATION_SCHEMA;
    }

    /**
     * Returns the strategy for discovering primary keys, unique keys, and foreign keys in the database schema.
     *
     * <p>The default strategy uses bulk {@code INFORMATION_SCHEMA} queries, which reduces the number of database
     * round-trips from three per table to a fixed number of queries regardless of table count. Dialects that do not
     * support the required {@code INFORMATION_SCHEMA} views should override this method to return an appropriate
     * alternative strategy.</p>
     *
     * @return the constraint discovery strategy.
     * @since 1.9
     */
    default ConstraintDiscoveryStrategy constraintDiscoveryStrategy() {
        return ConstraintDiscoveryStrategy.INFORMATION_SCHEMA;
    }

    /**
     * Returns whether the database uses JDBC catalogs in place of schemas.
     *
     * <p>Some databases do not support JDBC schemas. Instead, the database name is exposed as
     * the JDBC catalog. When this method returns {@code true}, schema validation will pass the entity's schema value as
     * the JDBC catalog parameter instead of the schema pattern.</p>
     *
     * @return {@code true} if the database uses catalogs as schemas, {@code false} otherwise.
     * @since 1.9
     */
    default boolean useCatalogAsSchema() {
        return false;
    }

    /**
     * Returns the default JDBC fetch size hint for queries.
     *
     * <p>The returned value is passed to {@link PreparedStatement#setFetchSize(int)} to control how many rows the
     * JDBC driver fetches from the database at a time. A value of {@code 0} (the default) leaves the fetch size
     * unset, deferring to driver defaults.</p>
     *
     * <p>The fetch size decides how a result stream reads its rows, not what the connection may do meanwhile.
     * Drivers differ there: some interleave a second statement with the open result, some reject it, and some
     * read the rest of the open result into memory first. Storm refuses a statement on a connection with an
     * open result stream on every dialect, so streaming code behaves the same on each of them.</p>
     *
     * @return the default fetch size.
     * @since 1.10
     */
    default int defaultFetchSize() {
        return 0;
    }

    /**
     * Returns whether the default fetch size should only be applied for streaming result consumption
     * (i.e., {@code getResultStream()} and flow-based access), not for eager methods like
     * {@code getResultList()} or {@code getSingleResult()}.
     *
     * @return {@code true} if fetch size should only apply to streaming access.
     * @since 1.10
     */
    default boolean streamOnlyFetchSize() {
        return false;
    }

    /**
     * Returns whether streaming result sets require an active transaction for the fetch size hint to take effect.
     *
     * <p>Some JDBC drivers silently ignore {@link PreparedStatement#setFetchSize(int)} when the connection is in
     * auto-commit mode. When this method returns {@code true} and a streaming method ({@code getResultStream()}) is
     * called without an active transaction, a warning is logged to alert the caller that the entire result set will
     * be buffered in memory instead of being fetched in batches.</p>
     *
     * @return {@code true} if an active transaction is required for cursor-based streaming.
     * @since 1.10
     */
    default boolean streamingRequiresTransaction() {
        return false;
    }

    /**
     * Returns the SQL expression for the current timestamp.
     *
     * <p>The default implementation returns {@code CURRENT_TIMESTAMP}, which is the ANSI SQL standard. Dialects where
     * the JDBC driver's timestamp format does not match the database's {@code CURRENT_TIMESTAMP} output should
     * override this method to return an expression that produces a format compatible with the JDBC driver's parameter
     * binding.</p>
     *
     * @return the SQL expression for the current timestamp.
     * @since 1.11
     */
    default String currentTimestamp() {
        return "CURRENT_TIMESTAMP";
    }

    /**
     * Returns whether this dialect supports an {@code INSERT ... RETURNING <columns>} clause that returns the inserted
     * rows' generated keys as a result set.
     *
     * <p>When {@code true}, batch {@code insertAndFetchIds} emits a single multi-row
     * {@code INSERT INTO t (...) VALUES (...),(...) RETURNING <pk>} statement and reads the keys from the result set.
     * This is the preferred multi-row key-fetch mechanism: the keys come back explicitly and in row order, with no
     * reliance on driver-specific {@code getGeneratedKeys} behavior.</p>
     *
     * @return {@code true} if the dialect supports {@code INSERT ... RETURNING}.
     * @since 1.13
     */
    default boolean supportsInsertReturning() {
        return false;
    }

    /**
     * Returns whether the JDBC driver for this dialect returns every generated key of a multi-row {@code INSERT} in a
     * single round trip via {@code getGeneratedKeys}.
     *
     * <p>This is the fallback multi-row key-fetch mechanism for dialects that have no {@code RETURNING} clause (see
     * {@link #supportsInsertReturning()}). When {@code true}, batch {@code insertAndFetchIds} emits a single multi-row
     * {@code INSERT INTO t (...) VALUES (...),(...)} statement and reads the keys back with {@code getGeneratedKeys},
     * rather than issuing a JDBC {@code executeBatch}.</p>
     *
     * <p>Defaults to {@code false} because not every driver returns all keys for a multi-row insert (some return only
     * the first), so dialects opt in explicitly.</p>
     *
     * @return {@code true} if the driver returns all generated keys for a multi-row insert.
     * @since 1.13
     */
    default boolean supportsMultiRowGeneratedKeys() {
        return false;
    }

    /**
     * Returns whether the JDBC driver for this dialect reports generated keys through {@code getGeneratedKeys} after
     * an {@code executeBatch}.
     *
     * <p>This is the per-row key-fetch mechanism, used where neither multi-row form applies (see
     * {@link #supportsInsertReturning()} and {@link #supportsMultiRowGeneratedKeys()}). When {@code true}, a caller
     * that reads keys back may bind one prepared insert statement across several batches and read the keys from it.
     * When {@code false}, the keys have to come from the insert statement itself, so those callers go through
     * {@code insertAndFetchIds} and let the dialect emit the statement that carries them.</p>
     *
     * <p>Defaults to {@code true}, which is what the JDBC contract asks of a driver; a dialect whose driver rejects
     * reading a batch's generated keys returns {@code false}.</p>
     *
     * @return {@code true} if a prepared batch reports its generated keys.
     * @since 1.13
     */
    default boolean supportsBatchGeneratedKeys() {
        return true;
    }

    /**
     * Returns the maximum number of bind parameters a single statement may carry.
     *
     * <p>Multi-row inserts are chunked so that the total number of bound values ({@code rows × bound columns}) never
     * exceeds this limit. The default is a conservative {@code 32767}, matching the smallest common driver limit; a
     * dialect whose protocol allows more overrides it.</p>
     *
     * @return the maximum number of bind parameters per statement.
     * @since 1.13
     */
    default int maxBindParameters() {
        return 32_767;
    }

    /**
     * Returns the maximum number of elements an {@code IN} list may hold.
     *
     * <p>A padded {@code IN} list never exceeds it. The default is no limit beyond {@link #maxBindParameters()}; the
     * dialect of a database that limits the list itself overrides it.</p>
     *
     * @return the maximum number of elements per list.
     * @since 1.16
     */
    default int maxInListElements() {
        return Integer.MAX_VALUE;
    }

    /**
     * Returns whether the database keeps a plan per distinct statement text, so that an {@code IN} list rendered
     * with a placeholder per value is a plan of its own for every length it runs in, filling the plan cache with
     * the variants of one statement.
     *
     * <p>The default is {@code true}, which fits a database that caches plans by statement text or prepares
     * statements on the server. A dialect whose database plans every execution anew, and whose driver sends a
     * prepared statement as text by default, returns {@code false}: a list of one length then costs the database
     * what a list of any other costs, and the advice to pad lists to a few lengths is withheld.</p>
     *
     * @return {@code true} when each length of an {@code IN} list is a plan of its own to the database.
     * @since 1.16
     */
    default boolean keepsPlanPerStatementText() {
        return true;
    }

    /**
     * Returns whether the database plans an {@code IN} over a {@code UNION} subquery as a semi-join, computing each
     * branch of the union once, rather than as a dependent subquery that runs the union once per row of the outer
     * query.
     *
     * <p>The default is {@code true}. A dialect whose database runs the union per row returns {@code false}: an
     * {@code OR} across semi-joined tables, and each word of a search over them, then renders as an {@code EXISTS}
     * per table, each correlated through its foreign key, which the database tests on the rows the rest of the
     * condition found.</p>
     *
     * @return {@code true} when an {@code IN} over a {@code UNION} is planned as a semi-join.
     * @since 1.16
     */
    default boolean flattensInOverUnion() {
        return true;
    }

    /**
     * Returns the most bytes the key of an ordinary index may hold, where the database checks the declared sizes of
     * the key's columns against a limit when the index is created, so that an index on columns too wide for it cannot
     * be created, or takes no value past it.
     *
     * <p>The default is {@code 0}: the database sets no such limit, or checks the values it stores rather than the
     * declared sizes, so an index on wide columns is created and only an outsized value is refused. The missing-index
     * advice names an index only if its key is certain to hold no more than the limit.</p>
     *
     * @return the limit in bytes, or {@code 0} where there is none to check declared sizes against.
     * @since 1.16
     */
    default int maxIndexKeyBytes() {
        return 0;
    }

    /**
     * Returns whether an upsert that leaves the key to the database and updates an existing row, found by another
     * unique key, still takes a value from the table's generated key, as a database does that draws the key for the
     * insert before it finds the row to update. An upsert repeated on rows that exist then advances the key by one
     * per execution, which the advice on the repeat says.
     *
     * <p>The default is {@code false}: the database draws a generated key only for a row it inserts, or finds the
     * row to update by the key the statement names, which no generated value is drawn for.</p>
     *
     * @return {@code true} when an upsert that updates draws a generated key value all the same.
     * @since 1.16
     */
    default boolean upsertTakesGeneratedKeyOnUpdate() {
        return false;
    }

    /**
     * Returns the name of the array element type the dialect binds values of the given Java type as, when an
     * {@code IN} list binds as one array parameter, or {@code null} when the dialect binds no array of the type.
     *
     * <p>A dialect that binds arrays names the type {@link java.sql.Connection#createArrayOf(String, Object[])}
     * takes for the values, such as {@code int4} for an {@link Integer}. An enum value is offered as a
     * {@link String}, its name. The default binds no arrays, so every {@code IN} list renders with a placeholder per
     * value.</p>
     *
     * @param type the Java type of the values; never a primitive.
     * @return the element type name, or {@code null}.
     * @since 1.16
     */
    default @Nullable String arrayElementType(Class<?> type) {
        return null;
    }

    /**
     * Renders the membership of a column's value in an array parameter: {@code column = ANY(?)}, or
     * {@code column <> ALL(?)} for the negation. Called only where {@link #arrayElementType(Class)} named a type for
     * the values.
     *
     * @param column the column.
     * @param placeholder the placeholder of the array parameter.
     * @param negated whether the list is a {@code NOT IN} list.
     * @return the rendered comparison.
     * @since 1.16
     */
    default String arrayMembership(String column, String placeholder, boolean negated) {
        return negated
                ? "%s <> ALL(%s)".formatted(column, placeholder)
                : "%s = ANY(%s)".formatted(column, placeholder);
    }

}
