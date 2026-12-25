package st.orm.core.template.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.core.spi.Providers.getSqlDialect;
import static st.orm.core.template.impl.SqlParser.clearQuotedText;
import static st.orm.core.template.impl.SqlParser.endsWithKeyword;
import static st.orm.core.template.impl.SqlParser.hasWhereClause;
import static st.orm.core.template.impl.SqlParser.removeComments;
import static st.orm.core.template.impl.SqlParser.startsWithKeyword;

import org.junit.jupiter.api.Test;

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
}
