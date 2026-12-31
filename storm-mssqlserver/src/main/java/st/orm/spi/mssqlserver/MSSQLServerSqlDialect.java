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
package st.orm.spi.mssqlserver;

import java.nio.ByteBuffer;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import st.orm.StormConfig;
import st.orm.core.spi.DefaultSqlDialect;
import st.orm.core.template.Column;
import st.orm.core.template.SqlDialect;
import st.orm.core.template.SqlFailureClassifier;

public class MSSQLServerSqlDialect extends DefaultSqlDialect {

    private static final SqlFailureClassifier SQL_FAILURE_CLASSIFIER = new MSSQLServerSqlFailureClassifier();

    public MSSQLServerSqlDialect() {
    }

    public MSSQLServerSqlDialect(StormConfig config) {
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
        return "MS SQL Server";
    }

    /**
     * Names the written table by its alias and joins it in a FROM clause, as SQL Server writes an UPDATE or DELETE
     * through other tables.
     *
     * @return {@link WriteJoinSyntax#FROM_CLAUSE}.
     * @since 1.16
     */
    @Override
    public WriteJoinSyntax writeJoinSyntax() {
        return WriteJoinSyntax.FROM_CLAUSE;
    }

    /**
     * Returns the most bytes the key of a nonclustered index may hold: 1700. The database creates an index on wider
     * columns with a warning and refuses a row whose key values pass the limit.
     *
     * @return {@code 1700}.
     * @since 1.16
     */
    @Override
    public int maxIndexKeyBytes() {
        return 1_700;
    }

    /**
     * Returns the selected columns rather than the key alone.
     *
     * <p>SQL Server does not resolve functional dependency from a grouped key, so every non-aggregated column of the
     * select list has to appear in the GROUP BY. The rows are the ones the key identifies either way; only the
     * text differs.</p>
     */
    @Override
    public List<Column> groupBy(List<Column> key, List<Column> selected) {
        return selected;
    }

    private static final Pattern MSSQL_IDENTIFIER = Pattern.compile("^[_A-Za-z#][_A-Za-z0-9]*$");

    /**
     * Returns the pattern for valid identifiers.
     *
     * @return the pattern for valid identifiers.
     * @since 1.2
     */
    @Override
    public Pattern getValidIdentifierPattern() {
        return MSSQL_IDENTIFIER;
    }

    /**
     * The reserved keywords Microsoft documents for Transact-SQL, and {@code REGEXP_LIKE}, which SQL Server 2025
     * refuses as an unquoted identifier without documenting it as reserved.
     */
    private static final Set<String> RESERVED_WORDS = Set.of(
            "ADD", "ALL", "ALTER", "AND", "ANY", "AS", "ASC", "AUTHORIZATION", "BACKUP", "BEGIN", "BETWEEN", "BREAK",
            "BROWSE", "BULK", "BY", "CASCADE", "CASE", "CHECK", "CHECKPOINT", "CLOSE", "CLUSTERED", "COALESCE",
            "COLLATE", "COLUMN", "COMMIT", "COMPUTE", "CONSTRAINT", "CONTAINS", "CONTAINSTABLE", "CONTINUE", "CONVERT",
            "CREATE", "CROSS", "CURRENT", "CURRENT_DATE", "CURRENT_TIME", "CURRENT_TIMESTAMP", "CURRENT_USER", "CURSOR",
            "DATABASE", "DBCC", "DEALLOCATE", "DECLARE", "DEFAULT", "DELETE", "DENY", "DESC", "DISK", "DISTINCT",
            "DISTRIBUTED", "DOUBLE", "DROP", "DUMP", "ELSE", "END", "ERRLVL", "ESCAPE", "EXCEPT", "EXEC", "EXECUTE",
            "EXISTS", "EXIT", "EXTERNAL", "FETCH", "FILE", "FILLFACTOR", "FOR", "FOREIGN", "FREETEXT", "FREETEXTTABLE",
            "FROM", "FULL", "FUNCTION", "GOTO", "GRANT", "GROUP", "HAVING", "HOLDLOCK", "IDENTITY", "IDENTITYCOL",
            "IDENTITY_INSERT", "IF", "IN", "INDEX", "INNER", "INSERT", "INTERSECT", "INTO", "IS", "JOIN", "KEY", "KILL",
            "LEFT", "LIKE", "LINENO", "LOAD", "MERGE", "NATIONAL", "NOCHECK", "NONCLUSTERED", "NOT", "NULL", "NULLIF",
            "OF", "OFF", "OFFSETS", "ON", "OPEN", "OPENDATASOURCE", "OPENQUERY", "OPENROWSET", "OPENXML", "OPTION",
            "OR", "ORDER", "OUTER", "OVER", "PERCENT", "PIVOT", "PLAN", "PRECISION", "PRIMARY", "PRINT", "PROC",
            "PROCEDURE", "PUBLIC", "RAISERROR", "READ", "READTEXT", "RECONFIGURE", "REFERENCES", "REGEXP_LIKE",
            "REPLICATION", "RESTORE", "RESTRICT", "RETURN", "REVERT", "REVOKE", "RIGHT", "ROLLBACK", "ROWCOUNT",
            "ROWGUIDCOL", "RULE", "SAVE", "SCHEMA", "SECURITYAUDIT", "SELECT", "SEMANTICKEYPHRASETABLE",
            "SEMANTICSIMILARITYDETAILSTABLE", "SEMANTICSIMILARITYTABLE", "SESSION_USER", "SET", "SETUSER", "SHUTDOWN",
            "SOME", "STATISTICS", "SYSTEM_USER", "TABLE", "TABLESAMPLE", "TEXTSIZE", "THEN", "TO", "TOP", "TRAN",
            "TRANSACTION", "TRIGGER", "TRUNCATE", "TRY_CONVERT", "TSEQUAL", "UNION", "UNIQUE", "UNPIVOT", "UPDATE",
            "UPDATETEXT", "USE", "USER", "VALUES", "VARYING", "VIEW", "WAITFOR", "WHEN", "WHERE", "WHILE", "WITH",
            "WRITETEXT"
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

    /**
     * Escapes the given database identifier (e.g., table or column name) according to SQL Server.
     *
     * @param name the identifier to escape (must not be {@code null})
     * @return the escaped identifier
     */
    @Override
    public String escape(String name) {
        // Escape identifier for SQL Server by wrapping it in square brackets and doubling any closing brackets.
        return "[%s]".formatted(name.replace("]", "]]"));
    }

    /**
     * Escapes text for a literal {@code LIKE} match. SQL Server reads {@code [} as the start of a character range,
     * so it is escaped along with the standard wildcards.
     *
     * @param text the text to match literally.
     * @return the escaped text.
     * @since 1.15
     */
    @Override
    public String escapeLike(String text) {
        return SqlDialect.escapeLike(text, "%_[");
    }

    /**
     * Regex for identifiers. Supports SQL Server's square bracket quoting as well as double quotes.
     */
    private static final Pattern IDENTIFIER_PATTERN = Pattern.compile(
            "\\[(?:[^]]++|]])++]|\"(?:[^\"]++|\"\")++\""
    );

    /**
     * Returns the pattern for identifiers.
     *
     * @return the pattern for identifiers.
     * @since 1.2
     */
    @Override
    public Pattern getIdentifierPattern() {
        return IDENTIFIER_PATTERN;
    }

    /**
     * Returns {@code true} if the limit should be applied after the SELECT clause, {@code false} to apply the limit at
     * the end of the query.
     *
     * @return {@code true} if the limit should be applied after the SELECT clause, {@code false} to apply the limit at
     * the end of the query.
     * @since 1.2
     */
    @Override
    public boolean applyLimitAfterSelect() {
        return true;
    }

    /**
     * Returns a string template for the given limit.
     *
     * @param limit the maximum number of records to return.
     * @return a string template for the given limit.
     * @since 1.2
     */
    @Override
    public String limit(int limit) {
        // For SQL Server, use the TOP clause. Note: TOP must appear immediately after SELECT.
        return "TOP %d".formatted(limit);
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
        // Note: An ORDER BY clause is required for OFFSET to work correctly.
        return "OFFSET %d ROWS".formatted(offset);
    }

    /**
     * Returns a string template for the given limit and offset.
     *
     * @param offset the offset.
     * @param limit the maximum number of records to return.
     * @return a string template for the given limit and offset.
     * @since 1.2
     */
    @Override
    public String limit(int offset, int limit) {
        // For SQL Server 2012 and later, use the OFFSET-FETCH clause.
        // Note: An ORDER BY clause is required for OFFSET-FETCH to work correctly.
        return "OFFSET %d ROWS FETCH NEXT %d ROWS ONLY".formatted(offset, limit);
    }

    @Override
    public String orderByForOffset() {
        // OFFSET and OFFSET-FETCH are only valid after an ORDER BY. A constant ordering satisfies the grammar
        // without imposing an order the query did not ask for.
        return "ORDER BY (SELECT NULL)";
    }

    /**
     * Returns {@code true} if the lock hint should be applied after the FROM clause.
     *
     * @return {@code true} if the lock hint should be applied after the FROM clause.
     * @since 1.2
     */
    @Override
    public boolean applyLockHintAfterFrom() {
        // In SQL Server, table hints are applied immediately after the table name in the FROM clause.
        return true;
    }

    /**
     * Returns the lock hint for a shared reading lock.
     *
     * @return the lock hint for a shared reading lock.
     * @since 1.2
     */
    @Override
    public String forShareLockHint() {
        return "WITH (HOLDLOCK)";
    }

    /**
     * Returns the lock hint for a write lock.
     *
     * @return the lock hint for a write lock.
     * @since 1.2
     */
    @Override
    public String forUpdateLockHint() {
        return "WITH (UPDLOCK)";
    }

    /**
     * Returns the strategy for discovering constraints in the database schema.
     *
     * <p>Falls back to per-table JDBC metadata calls because the required
     * {@code POSITION_IN_UNIQUE_CONSTRAINT} column is not available in
     * {@code INFORMATION_SCHEMA.KEY_COLUMN_USAGE}.</p>
     *
     * @return {@link ConstraintDiscoveryStrategy#JDBC_METADATA}.
     * @since 1.9
     */
    @Override
    public ConstraintDiscoveryStrategy constraintDiscoveryStrategy() {
        return ConstraintDiscoveryStrategy.JDBC_METADATA;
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
        return "NEXT VALUE FOR " + getSafeIdentifier(sequenceName);
    }

    /**
     * Returns {@code false}: the SQL Server driver rejects reading a batch's generated keys, failing with
     * "The statement must be executed before any results can be obtained". Keys come from an
     * {@code OUTPUT INSERTED} clause on the insert statement instead.
     *
     * @return {@code false}.
     * @since 1.13
     */
    @Override
    public boolean supportsBatchGeneratedKeys() {
        return false;
    }

    /**
     * Returns {@code 2098}: SQL Server takes at most 2100 parameters in a request, and the driver's prepared
     * execution takes two of them for itself, so a statement binds at most 2098 values.
     *
     * @return {@code 2098}.
     * @since 1.16
     */
    @Override
    public int maxBindParameters() {
        return 2_098;
    }

    /**
     * Renders the optimizer hints as one {@code OPTION (...)} clause, SQL Server's query hints.
     *
     * @param hints the hint texts, in the order they were added.
     * @return the {@code OPTION} clause.
     * @since 1.15
     */
    @Override
    public String optimizerHint(List<String> hints) {
        return "OPTION (%s)".formatted(String.join(", ", hints));
    }

    /**
     * SQL Server reads its query hints from the {@code OPTION} clause that ends the statement.
     *
     * @return {@code false}.
     * @since 1.15
     */
    @Override
    public boolean applyOptimizerHintAfterKeyword() {
        return false;
    }

    /**
     * Renders a word start as two {@code LIKE} patterns, the word as a prefix and the word behind a bracket
     * expression of the separators, which SQL Server's {@code LIKE} reads as a character set; the hyphen leads it,
     * where it stands for itself.
     *
     * @since 1.16
     */
    @Override
    public String wordStartMatch(String expression, String word, Function<String, String> bind) {
        String escaped = escapeLike(word);
        return "LOWER(%1$s) LIKE LOWER(%2$s) ESCAPE '!' OR LOWER(%1$s) LIKE LOWER(%3$s) ESCAPE '!'".formatted(
                expression, bind.apply(escaped + "%"), bind.apply("%[-" + WORD_SEPARATORS.replace("-", "") + "]" + escaped + "%"));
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
     * The driver returns the value of a {@code DATE} column as a {@code LocalDate}.
     *
     * @return {@code true}.
     * @since 1.17
     */
    @Override
    public boolean readsDateAsLocalDate() {
        return true;
    }

    /**
     * The driver sends a time as a {@code datetime} unless its {@code sendTimeAsDatetime} property is off, and SQL
     * Server does not compare that with a {@code time}. A text is converted to the type of the column.
     *
     * @since 1.18
     */
    @Override
    public void setParameter(PreparedStatement preparedStatement, int index, LocalTime time) throws SQLException {
        preparedStatement.setString(index, time.truncatedTo(ChronoUnit.MILLIS).toString());
    }

    /**
     * The driver has a code of its own for a timestamp with a time zone.
     *
     * @since 1.18
     */
    @Override
    public String jdbcTypeName(String typeName) {
        return typeName.equalsIgnoreCase("datetimeoffset") ? "TIMESTAMP_WITH_TIMEZONE" : typeName;
    }

    /**
     * Returns the expression with which a statement writes a parameter to a column. The driver binds a {@code null}
     * without a type as a text, which SQL Server does not convert to a binary type by itself.
     *
     * @param parameter the parameter, as the statement names it.
     * @param type the type of the values that are bound for the column.
     * @return the parameter, or an expression that holds it once.
     * @since 1.18
     */
    @Override
    public String writeExpression(String parameter, Class<?> type) {
        return type == ByteBuffer.class ? "CAST(%s AS VARBINARY(MAX))".formatted(parameter) : parameter;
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
        return "0x%s".formatted(HexFormat.of().formatHex(bytes));
    }
}
