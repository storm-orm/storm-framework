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
package st.orm.spi.oracle;

import static java.nio.charset.StandardCharsets.UTF_8;
import static st.orm.Operator.BETWEEN;
import static st.orm.Operator.GREATER_THAN;
import static st.orm.Operator.GREATER_THAN_OR_EQUAL;
import static st.orm.Operator.LESS_THAN;
import static st.orm.Operator.LESS_THAN_OR_EQUAL;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import st.orm.Operator;
import st.orm.StormConfig;
import st.orm.core.spi.DefaultSqlDialect;
import st.orm.core.template.Column;
import st.orm.core.template.SqlDialect;
import st.orm.core.template.SqlFailureClassifier;

public class OracleSqlDialect extends DefaultSqlDialect {

    private static final SqlFailureClassifier SQL_FAILURE_CLASSIFIER = new OracleSqlFailureClassifier();

    /** The most bytes that the driver binds as a value of a statement; it binds more as a stream. */
    private static final int MAX_INLINE_BYTES = 32_766;

    public OracleSqlDialect() {
    }

    public OracleSqlDialect(StormConfig config) {
        super(config);
    }

    /**
     * Returns the name of the SQL dialect.
     *
     * @return the name of the SQL dialect.
     * @since 1.2
     */
    @Override
    public String name() {
        return "Oracle";
    }

    /**
     * Indicates whether the SQL dialect supports multi-value tuples in the IN clause.
     *
     * @return {@code true} if multi-value tuples are supported, {@code false} otherwise.
     * @since 1.2
     */
    @Override
    public boolean supportsMultiValueTuples() {
        // Oracle supports multi-column IN (col1, col2) IN ((v1_1, v1_2), ...).
        return true;
    }

    /**
     * Returns the selected columns rather than the key alone.
     *
     * <p>Oracle does not resolve functional dependency from a grouped key, so every non-aggregated column of the
     * select list has to appear in the GROUP BY. The rows are the ones the key identifies either way; only the
     * text differs.</p>
     */
    @Override
    public List<Column> groupBy(List<Column> key, List<Column> selected) {
        return selected;
    }

    /**
     * The words Oracle refuses as an unquoted identifier, which {@code V$RESERVED_WORDS} marks as reserved or
     * semi-reserved. Oracle folds an unquoted name to upper case, so quoting any other word would make the lower-case
     * name Storm renders case-sensitive, and it would no longer match a column created without quotes. Package-private
     * for the conformance test, which checks that Oracle refuses every word on it.
     */
    static final Set<String> RESERVED_WORDS = Set.of(
            "ACCESS", "ADD", "ALL", "ALTER", "AND", "ANY", "AS", "ASC", "AUDIT", "BETWEEN", "BY", "CHAR", "CHECK",
            "CLUSTER", "COLUMN", "COMMENT", "COMPRESS", "CONNECT", "CREATE", "CURRENT", "DATE", "DECIMAL", "DEFAULT",
            "DELETE", "DESC", "DISTINCT", "DROP", "ELSE", "EXCEPT", "EXCLUSIVE", "EXISTS", "FILE", "FLOAT", "FOR",
            "FROM", "GRANT", "GROUP", "HAVING", "IDENTIFIED", "IMMEDIATE", "IN", "INCREMENT", "INDEX", "INITIAL",
            "INSERT", "INTEGER", "INTERSECT", "INTO", "IS", "LEVEL", "LIKE", "LOCK", "LONG", "MAXEXTENTS", "MINUS",
            "MLSLABEL", "MODE", "MODIFY", "NOAUDIT", "NOCOMPRESS", "NOT", "NOWAIT", "NULL", "NUMBER", "OF", "OFFLINE",
            "ON", "ONLINE", "OPTION", "OR", "ORDER", "PCTFREE", "PRIOR", "PUBLIC", "RAW", "RENAME", "RESOURCE",
            "REVOKE", "ROW", "ROWID", "ROWNUM", "ROWS", "SELECT", "SESSION", "SET", "SHARE", "SIZE", "SMALLINT",
            "START", "SUCCESSFUL", "SYNONYM", "SYSDATE", "TABLE", "THEN", "TO", "TRIGGER", "UID", "UNION", "UNIQUE",
            "UPDATE", "USER", "VALIDATE", "VALUES", "VARCHAR", "VARCHAR2", "VIEW", "WHENEVER", "WHERE", "WITH"
    );

    /**
     * Indicates whether the given name is a keyword in this SQL dialect.
     *
     * @param name the name to check.
     * @return {@code true} if the name is a keyword, {@code false} otherwise.
     * @since 1.2
     */
    @Override
    public boolean isKeyword(String name) {
        return RESERVED_WORDS.contains(name.toUpperCase(Locale.ROOT));
    }

    @Override
    public String escape(String name) {
        return "\"%s\"".formatted(name.replace("\"", "\"\""));
    }

    /**
     * Regex for string literals: one with alternative quoting such as {@code q'[it's]'}, and a single-quoted string.
     */
    private static final Pattern QUOTE_LITERAL_PATTERN = Pattern.compile(
            "[qQ]'(?:\\[.*?]|\\{.*?}|\\(.*?\\)|<.*?>|(?<delimiter>[^\\[{(<\\s]).*?\\k<delimiter>)'"
            + "|"
            + "'(?:[^']++|'')*+'", Pattern.DOTALL);

    /**
     * Returns the pattern for string literals.
     *
     * @return the pattern for string literals.
     */
    @Override
    public Pattern getQuoteLiteralPattern() {
        return QUOTE_LITERAL_PATTERN;
    }

    /**
     * Returns whether a multi-column comparison renders as a row value tuple, which for Oracle is the case for an
     * ordering comparison and for a multi-row list.
     *
     * <p>Unlike the other tuple-rendering dialects, Oracle's plans have not been measured here, so this answer is
     * reasoned rather than observed and the table other dialects carry is deliberately absent.</p>
     *
     * <p>A single row of equality renders as the {@code AND} expansion. Across every dialect that has been
     * measured the expansion ties the tuple or beats it for that shape, and the shape is the identifying
     * comparison behind every keyed update, delete and lookup, so it takes the form known to be safe rather than
     * one resting on an assumption about how this planner rewrites a row value comparison.</p>
     *
     * <p>The ordering comparison and the multi-row list keep the tuple, which is the behaviour that predates this
     * distinction; Oracle documents row value comparison for both. Should the plans be measured and disagree,
     * this is the one method to revisit.</p>
     *
     * @param operator the comparison operator to apply.
     * @param rowCount the number of value rows in the comparison.
     * @return {@code true} to render a row value tuple, {@code false} to render the {@code AND} expansion.
     * @since 1.13
     */
    @Override
    protected boolean rendersTupleComparison(Operator operator, int rowCount) {
        return isMultiRowEquality(operator, rowCount)
                || operator == GREATER_THAN || operator == GREATER_THAN_OR_EQUAL
                || operator == LESS_THAN || operator == LESS_THAN_OR_EQUAL
                || operator == BETWEEN;
    }

    /**
     * Returns a fetch size of 1000 to control Oracle's row prefetch behavior.
     *
     * <p>The Oracle JDBC driver uses a prefetch mechanism to reduce database round-trips. Setting the fetch
     * size to 1000 instructs the driver to prefetch rows in batches of 1000, providing a good balance between
     * memory consumption and network efficiency for both streaming and eager result consumption.</p>
     *
     * @return {@code 1000}.
     * @since 1.10
     */
    @Override
    public int defaultFetchSize() {
        return 1000;
    }

    /**
     * The Oracle driver keeps the connection's read-only flag to itself, so the transaction is opened read-only on
     * the server here, which also gives it transaction-level read consistency.
     *
     * @since 1.14
     */
    @Override
    public Optional<String> readOnlyTransactionStatement() {
        return Optional.of("SET TRANSACTION READ ONLY");
    }

    /**
     * For Oracle 12c+ you can use:
     *   SELECT ... FETCH FIRST n ROWS ONLY
     */
    @Override
    public String limit(int limit) {
        return "FETCH FIRST %d ROWS ONLY".formatted(limit);
    }

    /**
     * Returns a string template for the given offset.
     *
     * @param offset the offset.
     * @return a string template for the given offset.
     * @since 1.2
     */
    @Override
    public String offset(int offset) {
        return "OFFSET %d ROWS".formatted(offset);
    }

    /**
     * Oracle 12c+ offset syntax is:
     *   SELECT ...
     *   OFFSET {offset} ROWS FETCH NEXT {limit} ROWS ONLY
     */
    @Override
    public String limit(int offset, int limit) {
        return "OFFSET %d ROWS FETCH NEXT %d ROWS ONLY".formatted(offset, limit);
    }

    /**
     * Oracle does not support a shared lock hint for SELECT statements. Return an empty string.
     *
     * @return an empty string.
     */
    @Override
    public String forShareLockHint() {
        // We may add configuration flags to choose between an empty String and a PersistenceException.
        return "";
    }

    /**
     * Returns the strategy for discovering sequences in the database schema.
     *
     * <p>Oracle does not support {@code INFORMATION_SCHEMA}; its sequences are listed by
     * {@link #sequenceDiscoveryQuery()}. Without a schema to list them for, they are not discovered.</p>
     *
     * @return {@link SequenceDiscoveryStrategy#NONE}.
     * @since 1.9
     */
    @Override
    public SequenceDiscoveryStrategy sequenceDiscoveryStrategy() {
        return SequenceDiscoveryStrategy.NONE;
    }

    /**
     * Oracle lists its sequences in the {@code ALL_SEQUENCES} dictionary view.
     *
     * @return the query on {@code ALL_SEQUENCES}.
     * @since 1.16
     */
    @Override
    public String sequenceDiscoveryQuery() {
        return "SELECT SEQUENCE_NAME FROM ALL_SEQUENCES WHERE SEQUENCE_OWNER = ?";
    }

    /**
     * Returns the strategy for discovering constraints in the database schema.
     *
     * <p>Oracle does not support {@code INFORMATION_SCHEMA}; its constraints are listed by
     * {@link #keyDiscoveryQuery()} and {@link #foreignKeyDiscoveryQuery()}. Without a schema to list them for, they
     * are read per table through JDBC metadata.</p>
     *
     * @return {@link ConstraintDiscoveryStrategy#JDBC_METADATA}.
     * @since 1.9
     */
    @Override
    public ConstraintDiscoveryStrategy constraintDiscoveryStrategy() {
        return ConstraintDiscoveryStrategy.JDBC_METADATA;
    }

    /**
     * Oracle lists its primary and unique keys in the {@code ALL_CONSTRAINTS} and {@code ALL_CONS_COLUMNS} dictionary
     * views, with constraint types {@code P} and {@code U}.
     *
     * @return the query on {@code ALL_CONSTRAINTS}.
     * @since 1.16
     */
    @Override
    public String keyDiscoveryQuery() {
        return """
                SELECT CASE ac.CONSTRAINT_TYPE WHEN 'P' THEN 'PRIMARY KEY' ELSE 'UNIQUE' END AS CONSTRAINT_TYPE,
                       ac.CONSTRAINT_NAME, acc.TABLE_NAME, acc.COLUMN_NAME, acc.POSITION AS ORDINAL_POSITION
                FROM ALL_CONSTRAINTS ac
                JOIN ALL_CONS_COLUMNS acc
                  ON ac.OWNER = acc.OWNER
                  AND ac.CONSTRAINT_NAME = acc.CONSTRAINT_NAME
                WHERE ac.CONSTRAINT_TYPE IN ('P', 'U')
                  AND ac.OWNER = ?""";
    }

    /**
     * Oracle lists its foreign keys in the {@code ALL_CONSTRAINTS} and {@code ALL_CONS_COLUMNS} dictionary views,
     * with constraint type {@code R}, each referencing the constraint of the key it points to.
     *
     * @return the query on {@code ALL_CONSTRAINTS}.
     * @since 1.16
     */
    @Override
    public String foreignKeyDiscoveryQuery() {
        return """
                SELECT fkc.TABLE_NAME AS FK_TABLE, fk.CONSTRAINT_NAME AS FK_NAME, fkc.COLUMN_NAME AS FK_COLUMN,
                       pkc.TABLE_NAME AS PK_TABLE, pkc.COLUMN_NAME AS PK_COLUMN
                FROM ALL_CONSTRAINTS fk
                JOIN ALL_CONS_COLUMNS fkc
                  ON fk.OWNER = fkc.OWNER
                  AND fk.CONSTRAINT_NAME = fkc.CONSTRAINT_NAME
                JOIN ALL_CONSTRAINTS pk
                  ON fk.R_OWNER = pk.OWNER
                  AND fk.R_CONSTRAINT_NAME = pk.CONSTRAINT_NAME
                JOIN ALL_CONS_COLUMNS pkc
                  ON pk.OWNER = pkc.OWNER
                  AND pk.CONSTRAINT_NAME = pkc.CONSTRAINT_NAME
                  AND fkc.POSITION = pkc.POSITION
                WHERE fk.CONSTRAINT_TYPE = 'R'
                  AND fk.OWNER = ?
                ORDER BY fkc.TABLE_NAME, fk.CONSTRAINT_NAME, fkc.POSITION""";
    }

    /**
     * Oracle lists its indexes in the {@code ALL_INDEXES} and {@code ALL_IND_COLUMNS} dictionary views, so the
     * indexes of a schema are read in one query. A function-based index keys on a hidden virtual column, named
     * {@code SYS_NC...}, which stands for an expression.
     *
     * @return the query on {@code ALL_IND_COLUMNS}.
     * @since 1.16
     */
    @Override
    public String indexDiscoveryQuery() {
        return """
                SELECT ic.TABLE_NAME, ic.INDEX_NAME,
                       CASE WHEN ic.COLUMN_NAME LIKE 'SYS!_NC%' ESCAPE '!' THEN NULL ELSE ic.COLUMN_NAME END AS COLUMN_NAME,
                       ic.COLUMN_POSITION AS ORDINAL_POSITION,
                       CASE WHEN i.UNIQUENESS = 'UNIQUE' THEN 1 ELSE 0 END AS IS_UNIQUE,
                       0 AS IS_PARTIAL
                FROM ALL_IND_COLUMNS ic
                JOIN ALL_INDEXES i
                  ON i.OWNER = ic.INDEX_OWNER
                  AND i.INDEX_NAME = ic.INDEX_NAME
                WHERE ic.TABLE_OWNER = ?""";
    }

    /**
     * Returns the SQL statement for getting the next value of the given sequence.
     *
     * @param sequenceName the name of the sequence.
     * @return the SQL statement for getting the next value of the given sequence.
     * @since 1.6
     */
    @Override
    public String sequenceNextVal(String sequenceName) {
        return getSafeIdentifier(sequenceName) + ".NEXTVAL";
    }

    /**
     * Renders the optimizer hints as one {@code /*+ ... *}{@code /} comment, which Oracle reads right after the
     * statement's leading keyword.
     *
     * @param hints the hint texts, in the order they were added.
     * @return the hint comment.
     * @since 1.15
     */
    @Override
    public String optimizerHint(List<String> hints) {
        return "/*+ %s */".formatted(String.join(" ", hints));
    }

    /**
     * Oracle refuses an {@code IN} list of more than 1,000 elements ({@code ORA-01795}) before version 23, so a
     * padded list stays within it.
     *
     * @return {@code 1000}.
     * @since 1.16
     */
    @Override
    public int maxInListElements() {
        return 1_000;
    }

    /**
     * Returns the most bytes an index key may hold: 6398, three quarters of the default 8 KB block less the overhead
     * of an index entry, which the database checks against the declared sizes of the key's columns when the index is
     * created. A tablespace with a larger block allows proportionally more.
     *
     * @return {@code 6398}.
     * @since 1.16
     */
    @Override
    public int maxIndexKeyBytes() {
        return 6_398;
    }

    /**
     * Renders a word start as one regular expression, through {@code REGEXP_LIKE}: the word at the start of the
     * value or behind a separator, lowered on both sides.
     *
     * @since 1.16
     */
    @Override
    public String wordStartMatch(String expression, String word, Function<String, String> bind) {
        return "REGEXP_LIKE(LOWER(%s), LOWER(%s))".formatted(expression, bind.apply(SqlDialect.wordStartRegex(word)));
    }

    /**
     * Returns the classifier of the errors the database reports.
     *
     * @return the classifier.
     * @since 1.16
     */
    @Override
    public SqlFailureClassifier sqlFailureClassifier() {
        return SQL_FAILURE_CLASSIFIER;
    }

    /**
     * Oracle takes the point in time that is written to a column with a time zone to be in the time zone of the
     * session.
     *
     * @return the query that reads the time zone of the session.
     * @since 1.18
     */
    @Override
    public String sessionTimeZoneQuery() {
        return "SELECT SESSIONTIMEZONE FROM DUAL";
    }

    /**
     * The driver has codes of its own for a timestamp with a time zone and for the binary floating-point types.
     *
     * @since 1.18
     */
    @Override
    public String jdbcTypeName(String typeName) {
        if (typeName.startsWith("TIMESTAMP") && typeName.endsWith(" TIME ZONE")) {
            return "TIMESTAMP_WITH_TIMEZONE";
        }
        return switch (typeName) {
            case "BINARY_FLOAT" -> "REAL";
            case "BINARY_DOUBLE" -> "DOUBLE";
            default -> typeName;
        };
    }

    /**
     * Oracle has a condition for JSON, as an operator does not compare a {@code JSON} or a {@code CLOB} column.
     *
     * @since 1.18
     */
    @Override
    public String jsonEquals(String column, String other) {
        return "JSON_EQUAL(%s, %s)".formatted(column, other);
    }

    /**
     * Binds a long text as a {@code CLOB}. The driver binds one of more than 32,766 bytes as a stream, which Oracle takes
     * for a column that is written, but not in a merge or a condition.
     *
     * @since 1.18
     */
    @Override
    public void setParameter(PreparedStatement preparedStatement, int index, String text) throws SQLException {
        // A character takes three bytes at most, so the bytes of a short text need no counting.
        if (text.length() <= MAX_INLINE_BYTES / 3 || text.getBytes(UTF_8).length <= MAX_INLINE_BYTES) {
            preparedStatement.setString(index, text);
        } else {
            preparedStatement.setClob(index, new StringReader(text), text.length());
        }
    }

    /**
     * Binds a long binary value as a {@code BLOB}, for the reason that a long text is bound as a {@code CLOB}.
     *
     * @since 1.18
     */
    @Override
    public void setParameter(PreparedStatement preparedStatement, int index, byte[] bytes) throws SQLException {
        if (bytes.length <= MAX_INLINE_BYTES) {
            preparedStatement.setBytes(index, bytes);
        } else {
            preparedStatement.setBlob(index, new ByteArrayInputStream(bytes), bytes.length);
        }
    }

    /**
     * Returns the literal that the database reads as the given bytes.
     *
     * @param bytes the bytes.
     * @return the binary literal.
     * @since 1.18
     */
    @Override
    public String toBinaryLiteral(byte[] bytes) {
        return "HEXTORAW('%s')".formatted(HexFormat.of().formatHex(bytes));
    }

    /**
     * Oracle does not know names for the columns of a derived table, and accepts columns that share a name or have none.
     */
    @Override
    public boolean supportsDerivedColumnNames() {
        return false;
    }
}
