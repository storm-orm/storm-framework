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
package st.orm.spi.mysql;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import st.orm.Operator;
import st.orm.PersistenceException;
import st.orm.StormConfig;
import st.orm.core.spi.DefaultSqlDialect;
import st.orm.core.template.SqlDialect;
import st.orm.core.template.SqlFailureClassifier;

public class MySQLSqlDialect extends DefaultSqlDialect {

    private static final SqlFailureClassifier SQL_FAILURE_CLASSIFIER = new MySQLSqlFailureClassifier();

    public MySQLSqlDialect() {
    }

    public MySQLSqlDialect(StormConfig config) {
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
        return "MySQL";
    }

    /**
     * Joins the tables an UPDATE or DELETE reaches its rows through after the written table, in MySQL's multiple-table
     * form, since MySQL refuses a subquery that reads the table being written.
     *
     * @return {@link WriteJoinSyntax#MULTI_TABLE}.
     * @since 1.16
     */
    @Override
    public WriteJoinSyntax writeJoinSyntax() {
        return WriteJoinSyntax.MULTI_TABLE;
    }

    /**
     * Indicates whether the SQL dialect supports multi-value tuples in the IN clause.
     *
     * @return {@code true} if multi-value tuples are supported, {@code false} otherwise.
     * @since 1.2
     */
    @Override
    public boolean supportsMultiValueTuples() {
        // Note that tuple IN is only supported as of MySQL 8.0.19. We will account for this in the future.
        return true;
    }

    private static final Pattern MYSQL_IDENTIFIER = Pattern.compile("^[_A-Za-z][_A-Za-z0-9]*$");

    /**
     * Returns the pattern for valid identifiers.
     *
     * @return the pattern for valid identifiers.
     * @since 1.2
     */
    @Override
    public Pattern getValidIdentifierPattern() {
        return MYSQL_IDENTIFIER;
    }

    /**
     * The words MySQL reserves, as {@code information_schema.KEYWORDS} lists them from 8.0 through 9.x. A word that
     * only some of these versions reserve is on the list too, since quoting a name leaves its meaning unchanged in
     * MySQL.
     */
    private static final Set<String> RESERVED_WORDS = Set.of(
            "ACCESSIBLE", "ADD", "ALL", "ALTER", "ANALYZE", "AND", "AS", "ASC", "ASENSITIVE", "BEFORE", "BETWEEN",
            "BIGINT", "BINARY", "BLOB", "BOTH", "BY", "CALL", "CASCADE", "CASE", "CHANGE", "CHAR", "CHARACTER", "CHECK",
            "COLLATE", "COLUMN", "CONDITION", "CONSTRAINT", "CONTINUE", "CONVERT", "CREATE", "CROSS", "CUBE",
            "CUME_DIST", "CURRENT_DATE", "CURRENT_TIME", "CURRENT_TIMESTAMP", "CURRENT_USER", "CURSOR", "DATABASE",
            "DATABASES", "DAY_HOUR", "DAY_MICROSECOND", "DAY_MINUTE", "DAY_SECOND", "DEC", "DECIMAL", "DECLARE",
            "DEFAULT", "DELAYED", "DELETE", "DENSE_RANK", "DESC", "DESCRIBE", "DETERMINISTIC", "DISTINCT",
            "DISTINCTROW", "DIV", "DOUBLE", "DROP", "DUAL", "EACH", "ELSE", "ELSEIF", "EMPTY", "ENCLOSED", "ESCAPED",
            "EXCEPT", "EXISTS", "EXIT", "EXPLAIN", "EXTERNAL", "FALSE", "FETCH", "FIRST_VALUE", "FLOAT", "FLOAT4",
            "FLOAT8", "FOR", "FORCE", "FOREIGN", "FROM", "FULLTEXT", "FUNCTION", "GENERATED", "GET", "GRANT", "GROUP",
            "GROUPING", "GROUPS", "HAVING", "HIGH_PRIORITY", "HOUR_MICROSECOND", "HOUR_MINUTE", "HOUR_SECOND", "IF",
            "IGNORE", "IN", "INDEX", "INFILE", "INNER", "INOUT", "INSENSITIVE", "INSERT", "INT", "INT1", "INT2", "INT3",
            "INT4", "INT8", "INTEGER", "INTERSECT", "INTERVAL", "INTO", "IO_AFTER_GTIDS", "IO_BEFORE_GTIDS", "IS",
            "ITERATE", "JOIN", "JSON_TABLE", "KEY", "KEYS", "KILL", "LAG", "LAST_VALUE", "LATERAL", "LEAD", "LEADING",
            "LEAVE", "LEFT", "LIBRARY", "LIKE", "LIMIT", "LINEAR", "LINES", "LOAD", "LOCALTIME", "LOCALTIMESTAMP",
            "LOCK", "LONG", "LONGBLOB", "LONGTEXT", "LOOP", "LOW_PRIORITY", "MASTER_BIND",
            "MASTER_SSL_VERIFY_SERVER_CERT", "MATCH", "MAXVALUE", "MEDIUMBLOB", "MEDIUMINT", "MEDIUMTEXT", "MIDDLEINT",
            "MINUTE_MICROSECOND", "MINUTE_SECOND", "MOD", "MODIFIES", "NATURAL", "NOT", "NO_WRITE_TO_BINLOG",
            "NTH_VALUE", "NTILE", "NULL", "NUMERIC", "OF", "ON", "OPTIMIZE", "OPTIMIZER_COSTS", "OPTION", "OPTIONALLY",
            "OR", "ORDER", "OUT", "OUTER", "OUTFILE", "OVER", "PARTITION", "PERCENT_RANK", "PRECISION", "PRIMARY",
            "PROCEDURE", "PURGE", "QUALIFY", "RANGE", "RANK", "READ", "READS", "READ_WRITE", "REAL", "RECURSIVE",
            "REFERENCES", "REGEXP", "RELEASE", "RENAME", "REPEAT", "REPLACE", "REQUIRE", "RESIGNAL", "RESTRICT",
            "RETURN", "REVOKE", "RIGHT", "RLIKE", "ROW", "ROWS", "ROW_NUMBER", "SCHEMA", "SCHEMAS",
            "SECOND_MICROSECOND", "SELECT", "SENSITIVE", "SEPARATOR", "SET", "SHOW", "SIGNAL", "SMALLINT", "SPATIAL",
            "SPECIFIC", "SQL", "SQLEXCEPTION", "SQLSTATE", "SQLWARNING", "SQL_BIG_RESULT", "SQL_CALC_FOUND_ROWS",
            "SQL_SMALL_RESULT", "SSL", "STARTING", "STORED", "STRAIGHT_JOIN", "SYSTEM", "TABLE", "TABLESAMPLE",
            "TERMINATED", "THEN", "TINYBLOB", "TINYINT", "TINYTEXT", "TO", "TRAILING", "TRIGGER", "TRUE", "UNDO",
            "UNION", "UNIQUE", "UNLOCK", "UNSIGNED", "UPDATE", "USAGE", "USE", "USING", "UTC_DATE", "UTC_TIME",
            "UTC_TIMESTAMP", "VALUES", "VARBINARY", "VARCHAR", "VARCHARACTER", "VARYING", "VIRTUAL", "WHEN", "WHERE",
            "WHILE", "WINDOW", "WITH", "WRITE", "XOR", "YEAR_MONTH", "ZEROFILL"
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
     * Escapes the given database identifier (e.g., table or column name) according to this SQL dialect.
     *
     * @param name the identifier to escape (must not be {@code null})
     * @return the escaped identifier
     */
    @Override
    public String escape(String name) {
        return "`%s`".formatted(name.replace("`", "``"));
    }

    /**
     * Regex for double-quoted identifiers (including escaped quotes inside). In ANSI SQL, an embedded double quote is
     * escaped by doubling it (""). Look for sequences of "" or any non-quote character, all enclosed between double
     * quotes.
     */
    private static final Pattern IDENTIFIER_PATTERN = Pattern.compile(
            "\"(?:[^\"]++|\"\")*+\""   // Either: double‐quoted identifier (with "" as escape)
            + "|" +
            "`(?:[^`]++|``)*+`"    // Or: backtick‐quoted identifier (with `` as escape)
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

    /** Regex for single line comments, which MySQL also starts with a hash. */
    private static final Pattern SINGLE_LINE_COMMENT_PATTERN = Pattern.compile("(--|#).*?(\\n|$)");

    /**
     * Returns the pattern for single line comments.
     *
     * @return the pattern for single line comments.
     */
    @Override
    public Pattern getSingleLineCommentPattern() {
        return SINGLE_LINE_COMMENT_PATTERN;
    }

    /**
     * Regex for single-quoted string literals, in which a quote is escaped by doubling it or with a backslash.
     */
    private static final Pattern QUOTE_LITERAL_PATTERN = Pattern.compile(
            "'(?:[^'\\\\]++|''|\\\\.)*+'", Pattern.DOTALL);

    /**
     * Returns the pattern for string literals.
     *
     * @return the pattern for string literals.
     */
    @Override
    public Pattern getQuoteLiteralPattern() {
        return QUOTE_LITERAL_PATTERN;
    }

    /** {@inheritDoc} MySQL reads a backslash as an escape character, so it is doubled as well. */
    @Override
    public String toStringLiteral(String text) {
        return super.toStringLiteral(text.replace("\\", "\\\\"));
    }

    /**
     * Returns whether a multi-column comparison renders as a row value tuple, which for MySQL is the case for a
     * multi-row list only.
     *
     * <p>MySQL accepts a row value comparison for every operator, but accepting one and planning it well are
     * different things. Measured on MySQL 8.4 against a 100k-row table keyed on {@code (a, b)}:</p>
     *
     * <table border="1">
     *   <caption>MySQL 8.4 plan for each comparison shape</caption>
     *   <tr><th>Shape</th><th>As a tuple</th><th>As the expansion</th><th>Rendered as</th></tr>
     *   <tr><td>Single row of equality, SELECT</td><td>{@code const}, primary key</td>
     *       <td>{@code const}, primary key</td><td>Expansion</td></tr>
     *   <tr><td>Single row of equality, UPDATE / DELETE</td><td>{@code range}, primary key</td>
     *       <td>{@code range}, primary key</td><td>Expansion</td></tr>
     *   <tr><td>Multi-row list (500 keys)</td><td>{@code range}, primary key — <strong>~4x faster</strong></td>
     *       <td>{@code range}, primary key</td><td><strong>Tuple</strong></td></tr>
     *   <tr><td>Ordering comparison</td><td>{@code ALL}, all rows</td>
     *       <td>{@code range}, primary key</td><td>Expansion</td></tr>
     * </table>
     *
     * <p>Equality plans identically either way, so it takes the expansion, which is the form that is safe on every
     * dialect. The list is the one shape the tuple wins: same plan, but the optimizer is spared a 500-branch OR
     * tree. The ordering comparison is the shape it loses outright, so that renders lexicographically.</p>
     *
     * <p>{@code MariaDBSqlDialect} inherits this and measures the same way, more sharply.</p>
     *
     * @param operator the comparison operator to apply.
     * @param rowCount the number of value rows in the comparison.
     * @return {@code true} to render a row value tuple, {@code false} to render the {@code AND} expansion.
     * @since 1.13
     */
    @Override
    protected boolean rendersTupleComparison(Operator operator, int rowCount) {
        return isMultiRowEquality(operator, rowCount);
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
        // Taking the most basic approach that is supported by most database in test (containers).
        // For production use, ensure the right dialect is used.
        return "LIMIT %d".formatted(limit);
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
        return "LIMIT 18446744073709551615 OFFSET %d".formatted(offset);
    }

    /**
     * Returns a string template for the given limit and offset.
     *
     * @param limit the maximum number of records to return.
     * @param offset the offset.
     * @return a string template for the given limit and offset.
     * @since 1.2
     */
    @Override
    public String limit(int offset, int limit) {
        // Taking the most basic approach that is supported by most database in test (containers).
        // For production use, ensure the right dialect is used.
        return "LIMIT %d OFFSET %d".formatted(limit, offset);
    }

    /**
     * Returns the strategy for discovering sequences in the database schema.
     *
     * <p>MySQL does not support sequences.</p>
     *
     * @return {@link SequenceDiscoveryStrategy#NONE}.
     * @since 1.9
     */
    @Override
    public SequenceDiscoveryStrategy sequenceDiscoveryStrategy() {
        return SequenceDiscoveryStrategy.NONE;
    }

    /**
     * Returns whether the database uses JDBC catalogs in place of schemas.
     *
     * <p>MySQL does not support JDBC schemas. The database name is exposed as the JDBC catalog.</p>
     *
     * @return {@code true}.
     * @since 1.9
     */
    @Override
    public boolean useCatalogAsSchema() {
        return true;
    }

    /**
     * Returns the strategy for discovering constraints in the database schema.
     *
     * <p>MySQL exposes {@code REFERENCED_TABLE_NAME} and {@code REFERENCED_COLUMN_NAME} columns in
     * {@code INFORMATION_SCHEMA.KEY_COLUMN_USAGE}, which enables efficient bulk foreign key discovery.</p>
     *
     * @return {@link ConstraintDiscoveryStrategy#INFORMATION_SCHEMA_REFERENCING}.
     * @since 1.9
     */
    @Override
    public ConstraintDiscoveryStrategy constraintDiscoveryStrategy() {
        return ConstraintDiscoveryStrategy.INFORMATION_SCHEMA_REFERENCING;
    }

    /**
     * MySQL lists every index column in {@code INFORMATION_SCHEMA.STATISTICS}, so the indexes of a schema are read in
     * one query. The column of a functional key part is {@code NULL}.
     *
     * @return the query on {@code INFORMATION_SCHEMA.STATISTICS}.
     * @since 1.16
     */
    @Override
    public String indexDiscoveryQuery() {
        return """
                SELECT TABLE_NAME, INDEX_NAME, COLUMN_NAME, SEQ_IN_INDEX AS ORDINAL_POSITION,
                       CASE WHEN NON_UNIQUE = 0 THEN 1 ELSE 0 END AS IS_UNIQUE,
                       0 AS IS_PARTIAL
                FROM INFORMATION_SCHEMA.STATISTICS
                WHERE TABLE_SCHEMA = ?""";
    }

    /**
     * Returns {@code Integer.MIN_VALUE} to enable the MySQL Connector/J row-by-row streaming mode.
     *
     * <p>By default, the MySQL JDBC driver buffers the entire result set in memory during
     * {@code executeQuery()}. Setting the fetch size to {@code Integer.MIN_VALUE} switches the driver to
     * streaming mode, where rows are fetched one at a time from the server. This prevents
     * {@code OutOfMemoryError} for large result sets when consumed lazily via {@code getResultStream()}.</p>
     *
     * <p>Because row-by-row streaming incurs per-row network latency, this fetch size is only applied for
     * streaming access (see {@link #streamOnlyFetchSize()}).</p>
     *
     * @return {@code Integer.MIN_VALUE}.
     * @since 1.10
     */
    @Override
    public int defaultFetchSize() {
        return Integer.MIN_VALUE;
    }

    /**
     * Returns {@code true} to restrict the streaming fetch size to stream-based methods only.
     *
     * <p>The MySQL row-by-row streaming mode ({@code fetchSize = Integer.MIN_VALUE}) imposes constraints on
     * the connection: the result set must be fully consumed or closed before another query can execute on the
     * same connection, and the driver rejects a statement issued in between. Storm refuses such a statement
     * itself, on every dialect, so the constraint is the same everywhere. Applying this mode to eager methods
     * (such as {@code getResultList()} or {@code getSingleResult()}) would add unnecessary per-row latency
     * without memory benefits, since those methods collect all results immediately.</p>
     *
     * @return {@code true}.
     * @since 1.10
     */
    @Override
    public boolean streamOnlyFetchSize() {
        return true;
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
        throw new PersistenceException("MySQL does not support sequence-based generation.");
    }

    /**
     * MySQL's driver returns every generated key for a single multi-row {@code INSERT}: it reports the first
     * auto-increment value and, because a bounded multi-row {@code VALUES} statement reserves a contiguous block of
     * auto-increment values, derives the remaining keys from it. Batch {@code insertAndFetchIds} can therefore emit one
     * multi-row {@code VALUES} statement rather than a JDBC {@code executeBatch}.
     *
     * @return {@code true}.
     * @since 1.13
     */
    @Override
    public boolean supportsMultiRowGeneratedKeys() {
        return true;
    }

    /**
     * The MySQL client/server protocol encodes the placeholder count in a 16-bit field, capping a single statement at
     * {@code 65535} bind parameters.
     *
     * @return {@code 65535}.
     * @since 1.13
     */
    /**
     * MySQL plans every execution anew and keeps no plan cache keyed by statement text, and Connector/J emulates
     * prepared statements on the client by default, sending each execution as text; an {@code IN} list rendered in
     * one length then costs the server what a list of any other length costs, so padding lists gains nothing. MariaDB,
     * whose dialect extends this one, does the same: its server keeps no plan per statement text either, and its own
     * driver sends prepared statements as text unless {@code useServerPrepStmts} is set.
     *
     * @return {@code false}.
     * @since 1.16
     */
    @Override
    public boolean keepsPlanPerStatementText() {
        return false;
    }

    /**
     * The semi-join transformations of this database exclude a {@code UNION} subquery, so an {@code IN} over a
     * {@code UNION} is planned as a dependent subquery, run once per row of the outer query. MariaDB, whose dialect
     * extends this one, plans it the same way.
     *
     * @return {@code false}.
     * @since 1.16
     */
    @Override
    public boolean flattensInOverUnion() {
        return false;
    }

    /**
     * Returns the most bytes an index key may hold: 3072, the limit of the default row format, which the database
     * checks against the declared sizes of the key's columns when the index is created. A table in a legacy row
     * format allows a quarter of it.
     *
     * @return {@code 3072}.
     * @since 1.16
     */
    @Override
    public int maxIndexKeyBytes() {
        return 3_072;
    }

    /**
     * Returns whether an upsert that leaves the key to the database and updates the row another unique key finds
     * draws an auto-increment value all the same: it does, as the value is drawn for the insert before the duplicate
     * key is found, so an upsert repeated on rows that exist advances the auto-increment counter by one per
     * execution.
     *
     * @return {@code true}.
     * @since 1.16
     */
    @Override
    public boolean upsertTakesGeneratedKeyOnUpdate() {
        return true;
    }

    @Override
    public int maxBindParameters() {
        return 65_535;
    }

    /**
     * Renders the optimizer hints as one {@code /*+ ... *}{@code /} comment, which MySQL reads right after the
     * statement's leading keyword, as MariaDB does from 12.0 on; an earlier MariaDB reads it as a plain comment.
     *
     * @param hints the hint texts, in the order they were added.
     * @return the hint comment.
     * @since 1.15
     */
    @Override
    public String optimizerHint(List<String> hints) {
        return "/*+ %s */".formatted(String.join(" ", hints));
    }

    private static final Pattern ON_DUPLICATE_KEY_UPDATE = Pattern.compile("\\bON\\s+DUPLICATE\\s+KEY\\s+UPDATE\\b", Pattern.CASE_INSENSITIVE);

    /**
     * Returns whether the statement is an upsert: an {@code INSERT ... ON DUPLICATE KEY UPDATE}, the database's own
     * form, or a {@code MERGE} that both updates and inserts.
     *
     * @param sql the compiled statement.
     * @return {@code true} when the statement is an upsert.
     * @since 1.16
     */
    @Override
    public boolean isUpsert(String sql) {
        return super.isUpsert(sql)
                || ("INSERT".equals(statementKeyword(sql)) && mentions(sql, "DUPLICATE")
                        && ON_DUPLICATE_KEY_UPDATE.matcher(sql).find());
    }

    /**
     * Renders a word start as one regular expression, through the {@code REGEXP} operator MySQL and MariaDB share:
     * the word at the start of the value or behind a separator, lowered on both sides.
     *
     * @since 1.16
     */
    @Override
    public String wordStartMatch(String expression, String word, Function<String, String> bind) {
        return "LOWER(%s) REGEXP LOWER(%s)".formatted(expression, bind.apply(SqlDialect.wordStartRegex(word)));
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
     * The driver reports a year as a date, while it is read and written as a number.
     *
     * @since 1.18
     */
    @Override
    public String jdbcTypeName(String typeName) {
        return typeName.startsWith("YEAR") ? "SMALLINT" : typeName;
    }

    /**
     * MySQL compares a {@code JSON} column with a text as an object with a string, which are never equal.
     *
     * @since 1.18
     */
    @Override
    public String jsonEquals(String column, String other) {
        return "CAST(%s AS JSON) = CAST(%s AS JSON)".formatted(column, other);
    }
}
