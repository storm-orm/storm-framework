package st.orm.core.template.impl;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.core.spi.Providers.getSqlDialect;
import static st.orm.core.template.impl.SqlParser.aggregated;
import static st.orm.core.template.impl.SqlParser.clearQuotedText;
import static st.orm.core.template.impl.SqlParser.endsWithKeyword;
import static st.orm.core.template.impl.SqlParser.hasWhereClause;
import static st.orm.core.template.impl.SqlParser.parenthesisDepths;
import static st.orm.core.template.impl.SqlParser.removeComments;
import static st.orm.core.template.impl.SqlParser.startsWithKeyword;
import static st.orm.spi.SqlOperation.DELETE;
import static st.orm.spi.SqlOperation.INSERT;
import static st.orm.spi.SqlOperation.SELECT;
import static st.orm.spi.SqlOperation.UNDEFINED;
import static st.orm.spi.SqlOperation.UPDATE;

import java.util.List;
import org.junit.jupiter.api.Test;
import st.orm.core.template.TemplateString;
import st.orm.core.template.impl.Elements.Unsafe;
import st.orm.spi.SqlOperation;

public class SqlParserTest {

    private static String clear(String sql) {
        return clearQuotedText(sql, getSqlDialect());
    }

    // clearQuotedText

    @Test
    public void testClearQuotedTextEmptiesIdentifiersAndLiterals() {
        assertEquals("SELECT * FROM \"\" WHERE x = ''", clear("SELECT * FROM \"table\" WHERE x = 'value'"));
        assertEquals("SELECT * FROM \"\" WHERE x = ''", clear("SELECT * FROM \"\"\"table\"\"\" WHERE x = '''value'''"));
        assertEquals("SELECT 1 FROM t WHERE x = y", clear("SELECT 1 FROM t WHERE x = y"));
    }

    @Test
    public void testClearQuotedTextKeepsWhatFollowsAMarkerInsideALiteral() {
        assertEquals("WHERE x = '' AND id = ?", clear("WHERE x = '--' AND id = ?"));
        assertEquals("WHERE x = '' AND id = ?  ", clear("WHERE x = '/*' AND id = ? /* c */"));
        assertEquals("WHERE x = '' AND id = ? AND y = ''", clear("WHERE x = '\"' AND id = ? AND y = '\"'"));
    }

    @Test
    public void testClearQuotedTextKeepsWhatFollowsAMarkerInsideAnIdentifierOrComment() {
        assertEquals("SELECT \"\" FROM t WHERE id = ?", clear("SELECT \"owner's -- id\" FROM t WHERE id = ?"));
        assertEquals("FROM t  WHERE id = ? AND x = ''", clear("FROM t -- the user's\nWHERE id = ? AND x = 'a'"));
        assertEquals("FROM t   WHERE id = ? AND x = ''", clear("FROM t /* \"user's */ WHERE id = ? AND x = 'a'"));
    }

    @Test
    public void testClearQuotedTextReadsABackslashAsText() {
        assertEquals("WHERE x LIKE ? ESCAPE '' AND y = ? AND z = ''",
                clear("WHERE x LIKE ? ESCAPE '\\' AND y = ? AND z = 'a'"));
    }

    @Test
    public void testClearQuotedTextReadsAHashAsText() {
        assertEquals("WHERE data #>> '' = ?", clear("WHERE data #>> '{name}' = ?"));
    }

    @Test
    public void testClearQuotedTextLeavesUnclosedTextInPlace() {
        assertEquals("WHERE x = 'a", clear("WHERE x = 'a"));
        assertEquals("WHERE id = 1 /* a", clear("WHERE id = 1 /* a"));
    }

    @Test
    public void testClearQuotedTextReadsALongLiteral() {
        assertEquals("WHERE x = '' AND id = ?", clear("WHERE x = '" + "it''s ".repeat(50_000) + "' AND id = ?"));
    }

    // removeComments

    @Test
    public void testRemoveCommentsKeepsIdentifiersAndLiterals() {
        assertEquals("SELECT \"a--b\", '/* x */'  FROM t", removeComments("SELECT \"a--b\", '/* x */' /* c */FROM t",
                getSqlDialect()));
        assertEquals("FROM t WHERE x = 'a'", removeComments("FROM t WHERE x = 'a'", getSqlDialect()));
    }

    // endsWithKeyword

    @Test
    public void testEndsWithKeywordMatchesKeywordAfterBoundary() {
        assertTrue(endsWithKeyword("SELECT * FROM T WHERE", "WHERE"));
        assertTrue(endsWithKeyword("SELECT * FROM T\nWHERE", "WHERE"));
        assertTrue(endsWithKeyword("(WHERE", "WHERE"));
        assertTrue(endsWithKeyword("A SET", "SET"));
        assertTrue(endsWithKeyword("WHERE", "WHERE"));
    }

    @Test
    public void testEndsWithKeywordIsCaseInsensitive() {
        assertTrue(endsWithKeyword("select * from t where", "WHERE"));
    }

    @Test
    public void testEndsWithKeywordRejectsIdentifierSuffix() {
        assertFalse(endsWithKeyword("SELECT * FROM nowhere", "WHERE"));
        assertFalse(endsWithKeyword("SELECT dataset", "SET"));
        assertFalse(endsWithKeyword("LIMIT 1 OFFSET", "SET"));
        assertFalse(endsWithKeyword("INSERT INTO key_values", "VALUES"));
        assertFalse(endsWithKeyword("SELECT copied_from", "FROM"));
        assertFalse(endsWithKeyword("SELECT 7SET", "SET"));
    }

    @Test
    public void testEndsWithKeywordRejectsShorterString() {
        assertFalse(endsWithKeyword("SET", "WHERE"));
    }

    // startsWithKeyword

    @Test
    public void testStartsWithKeywordMatchesKeywordBeforeBoundary() {
        assertTrue(startsWithKeyword("FROM t", "FROM"));
        assertTrue(startsWithKeyword("FROM", "FROM"));
        assertTrue(startsWithKeyword("from t", "FROM"));
        assertTrue(startsWithKeyword("FROM(", "FROM"));
    }

    @Test
    public void testStartsWithKeywordRejectsIdentifierPrefix() {
        assertFalse(startsWithKeyword("FROMAGE", "FROM"));
        assertFalse(startsWithKeyword("FROM_TABLE t", "FROM"));
        assertFalse(startsWithKeyword("FROM2 t", "FROM"));
    }

    // hasWhereClause

    @Test
    public void testHasWhereClauseDetectsTopLevelWhere() {
        assertTrue(hasWhereClause("DELETE FROM t WHERE id = 1", getSqlDialect()));
        assertTrue(hasWhereClause("update t set x = 1 where id = 1", getSqlDialect()));
        assertTrue(hasWhereClause("DELETE FROM t WHERE EXISTS (SELECT 1 FROM b WHERE b.id = t.id)", getSqlDialect()));
        assertTrue(hasWhereClause("UPDATE t SET x = (SELECT a FROM b WHERE c = 1) WHERE t.id = 1", getSqlDialect()));
    }

    @Test
    public void testHasWhereClauseIgnoresSubqueryWhere() {
        assertFalse(hasWhereClause("UPDATE t SET x = (SELECT a FROM b WHERE c = 1)", getSqlDialect()));
        assertFalse(hasWhereClause("DELETE FROM t USING (SELECT id FROM b WHERE b.x = 1) s", getSqlDialect()));
    }

    @Test
    public void testHasWhereClauseIgnoresMissingWhere() {
        assertFalse(hasWhereClause("DELETE FROM t", getSqlDialect()));
        assertFalse(hasWhereClause("UPDATE t SET x = 1", getSqlDialect()));
    }

    @Test
    public void testHasWhereClauseIgnoresIdentifiersAndLiterals() {
        assertFalse(hasWhereClause("UPDATE nowhere SET x = 1", getSqlDialect()));
        assertFalse(hasWhereClause("UPDATE t SET x = 'WHERE'", getSqlDialect()));
        assertFalse(hasWhereClause("UPDATE t SET \"where\" = 1", getSqlDialect()));
        assertFalse(hasWhereClause("UPDATE t SET x = 1 -- WHERE id = 1", getSqlDialect()));
    }

    @Test
    public void testHasWhereClauseDetectsWhereAfterQuotedTextOrComment() {
        assertTrue(hasWhereClause("UPDATE t SET x = '--' WHERE id = 1", getSqlDialect()));
        assertTrue(hasWhereClause("DELETE FROM t--all\nWHERE id = 1", getSqlDialect()));
    }

    // getSqlOperation

    private static SqlOperation operation(TemplateString template) {
        return SqlParser.getSqlOperation(template, getSqlDialect());
    }

    @Test
    public void testOperationIsTheFirstWordOfTheText() {
        assertEquals(SELECT, operation(TemplateString.raw("SELECT \0 FROM t", 1)));
        assertEquals(INSERT, operation(TemplateString.raw("\n  insert INTO \0", 1)));
        assertEquals(UPDATE, operation(TemplateString.raw("UPDATE\n\0", 1)));
        assertEquals(DELETE, operation(TemplateString.of("Delete FROM t")));
    }

    @Test
    public void testOperationReadsAWordThatGoesOnInAValue() {
        assertEquals(SELECT, operation(TemplateString.raw("SELECT\0", new Unsafe(" 1"))));
        assertEquals(SELECT, operation(TemplateString.raw("\0 1", new Unsafe("SELECT"))));
        assertEquals(SELECT, operation(TemplateString.of("SELECT")));
        assertEquals(UNDEFINED, operation(TemplateString.raw("SELECT\0", new Unsafe("ed rows"))));
        assertEquals(UNDEFINED, operation(TemplateString.of("SELECTED rows")));
    }

    @Test
    public void testOperationSkipsCommentsAndCommonTableExpressions() {
        assertEquals(DELETE, operation(TemplateString.of("/* SELECT */ DELETE FROM t")));
        assertEquals(UPDATE, operation(TemplateString.of("WITH x AS (SELECT 1) UPDATE t SET a = 1")));
        assertEquals(UNDEFINED, operation(TemplateString.of("TRUNCATE TABLE t")));
    }

    // isRequiredCondition

    /** Whether the value of the index is a condition that each row meets, where a question mark stands for a value. */
    private static boolean isRequired(String sql, int index) {
        return SqlParser.isRequiredCondition(List.of(sql.split("\\?", -1)), index, getSqlDialect());
    }

    @Test
    public void testConditionThatEachRowMeets() {
        for (String sql : List.of("SELECT * FROM t WHERE ?", "SELECT * FROM t WHERE (?)", "SELECT * FROM t WHERE ((?) AND a = 1)",
                "SELECT * FROM t WHERE a = 1 AND ? ORDER BY a", "SELECT * FROM t WHERE ? AND (a = 1 OR b = 2) GROUP BY a",
                "SELECT * FROM t WHERE ? AND a IN (SELECT b FROM u WHERE c = 1 OR d = 2)", "UPDATE t SET a = 1 WHERE ? AND a <> 'x OR y'")) {
            assertTrue(isRequired(sql, 0), sql);
        }
        assertTrue(isRequired("SELECT * FROM t JOIN u ON ? WHERE a = ? AND ?", 2));
    }

    @Test
    public void testConditionThatARowCanLack() {
        for (String sql : List.of("SELECT * FROM t WHERE a = 1 OR ?", "SELECT * FROM t WHERE ? OR a = 1", "SELECT * FROM t WHERE (? OR a = 1) AND b = 2",
                "SELECT * FROM t WHERE ? XOR a = 1", "SELECT * FROM t WHERE (? AND a = 1) OR b = 2", "SELECT * FROM t WHERE NOT ?", "SELECT * FROM t WHERE NOT (?)",
                "SELECT * FROM t WHERE EXISTS (SELECT 1 FROM u WHERE ?)", "SELECT ? FROM t", "SELECT * FROM t JOIN u ON (?)", "(?)", "?")) {
            assertFalse(isRequired(sql, 0), sql);
        }
        assertFalse(isRequired("SELECT * FROM t JOIN u ON ? WHERE a = ? AND ?", 0));
    }

    /** The text does not tell which value is the condition when another one is in a comment. */
    @Test
    public void testConditionBesideAValueInAComment() {
        assertFalse(isRequired("SELECT * FROM t /* ? */ WHERE ?", 1));
        assertTrue(isRequired("SELECT * FROM t /* a OR b */ WHERE ?", 0));
    }

    // selectsDistinct

    @Test
    public void testSelectsDistinctReadsTheStartOfTheStatement() {
        assertTrue(SqlParser.selectsDistinct("SELECT DISTINCT ", getSqlDialect()));
        assertTrue(SqlParser.selectsDistinct("  /* all owners */ select\n  distinct ", getSqlDialect()));
        assertFalse(SqlParser.selectsDistinct("SELECT ", getSqlDialect()));
        assertFalse(SqlParser.selectsDistinct("SELECT DISTINCTION, ", getSqlDialect()));
        assertFalse(SqlParser.selectsDistinct("UPDATE t SET distinct = ", getSqlDialect()));
        assertFalse(SqlParser.selectsDistinct("", getSqlDialect()));
    }

    /** {@code DISTINCT ON} names the columns the rows are distinct by, and the database orders by the same ones. */
    @Test
    public void testSelectsDistinctLeavesDistinctOnAsWritten() {
        assertFalse(SqlParser.selectsDistinct("SELECT DISTINCT ON (", getSqlDialect()));
        assertFalse(SqlParser.selectsDistinct("select distinct\n  on(", getSqlDialect()));
        assertTrue(SqlParser.selectsDistinct("SELECT DISTINCT only_owner, ", getSqlDialect()));
    }

    // parenthesisDepths

    @Test
    public void testParenthesisDepthsCountsTheOpenParenthesesAtEachElement() {
        assertArrayEquals(new int[] {0, 1, 0, 2, 0},
                parenthesisDepths(List.of("SELECT ", ", COUNT(DISTINCT ", "), ", ", COALESCE(MAX(", "), 0) FROM ", ""), getSqlDialect()));
        assertArrayEquals(new int[0], parenthesisDepths(List.of("SELECT 1"), getSqlDialect()));
    }

    /** A parenthesis in a literal, a quoted identifier or a comment opens nothing, and an element there still counts. */
    @Test
    public void testParenthesisDepthsSkipsQuotedText() {
        assertArrayEquals(new int[] {0, 0, 0, 0},
                parenthesisDepths(List.of("SELECT '(' || ", ", \"a(\" || ", " /* ( ", " */ -- (\n, ", " FROM t"), getSqlDialect()));
    }

    // aggregated

    @Test
    public void testAggregatedFindsTheArgumentsOfAnAggregate() {
        assertArrayEquals(new boolean[] {false, true, false, true, true, false},
                aggregated(List.of("SELECT ", ", max (", "), COALESCE(", ", '-'), SUM(COALESCE(", ", 0) + ", "), ", " FROM t"), getSqlDialect()));
        assertArrayEquals(new boolean[] {true, false, false},
                aggregated(List.of("SELECT COUNT(*) FILTER (WHERE ", " = 1), (", "), my_max(", ")"), getSqlDialect()));
    }

    @Test
    public void testAggregatedReadsTheWordAtTheStartOfTheText() {
        assertArrayEquals(new boolean[] {false}, aggregated(List.of("(", ")"), getSqlDialect()));
        assertArrayEquals(new boolean[] {true}, aggregated(List.of("MAX(", ")"), getSqlDialect()));
    }

    /** A parenthesis in a literal opens nothing, and one that closes without an opening ends nothing. */
    @Test
    public void testAggregatedSkipsQuotedText() {
        assertArrayEquals(new boolean[] {false, false},
                aggregated(List.of("SELECT 'MAX(' || ", "), (", ")"), getSqlDialect()));
    }
}
