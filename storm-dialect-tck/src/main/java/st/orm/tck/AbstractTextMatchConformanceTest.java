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
package st.orm.tck;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.Operator.CONTAINS;
import static st.orm.Operator.CONTAINS_IGNORE_CASE;
import static st.orm.Operator.ENDS_WITH;
import static st.orm.Operator.ENDS_WITH_IGNORE_CASE;
import static st.orm.Operator.EQUALS_IGNORE_CASE;
import static st.orm.Operator.NOT_CONTAINS;
import static st.orm.Operator.NOT_CONTAINS_IGNORE_CASE;
import static st.orm.Operator.NOT_ENDS_WITH;
import static st.orm.Operator.NOT_ENDS_WITH_IGNORE_CASE;
import static st.orm.Operator.NOT_EQUALS_IGNORE_CASE;
import static st.orm.Operator.NOT_STARTS_WITH;
import static st.orm.Operator.NOT_STARTS_WITH_IGNORE_CASE;
import static st.orm.Operator.STARTS_WITH;
import static st.orm.Operator.STARTS_WITH_IGNORE_CASE;
import static st.orm.core.template.TemplateString.raw;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import st.orm.Entity;
import st.orm.Match;
import st.orm.Metamodel;
import st.orm.Operator;
import st.orm.Operator.Comparison;
import st.orm.PK;
import st.orm.Scrollable;
import st.orm.SqlFunction;
import st.orm.Window;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.PreparedStatementTemplate;
import st.orm.core.template.SqlInterceptor;
import st.orm.core.template.impl.PredicateBuilderFactory;

/**
 * Text match conformance: {@link Operator#CONTAINS}, {@link Operator#STARTS_WITH}, {@link Operator#ENDS_WITH} and their
 * negations match their text literally on every database, and the operators that ignore case match it whatever its
 * case on every database, whatever the collation of the column.
 *
 * <p>The rows hold the characters a {@code LIKE} pattern gives meaning to on some database: the standard wildcards
 * {@code %} and {@code _}, the escape character {@code !} Storm renders, SQL Server's character range {@code [...]},
 * and the backslash that PostgreSQL, MySQL, MariaDB and H2 read as their default escape character. Each search is
 * answered by the rows that hold its text, and by no row a wildcard reading would add. Two rows hold one word in two
 * cases, and the searches that ignore case are written in a case no row holds, in ASCII letters, which every database
 * lowers.</p>
 *
 * <p>The suite creates and drops its own table, so a dialect module runs it with {@code rollback = false}.</p>
 */
public abstract class AbstractTextMatchConformanceTest {

    private static final List<String> CONTENTS = List.of(
            "50%", "50 dollars", "a_b", "axb", "a!b", "a[b]c", "abc", "a\\b", "a\\%b", "Madison", "MADISON");

    private static final Metamodel<Phrase, String> CONTENT = Metamodel.of(Phrase.class, "content");
    private static final Metamodel<Phrase, Integer> ID = Metamodel.of(Phrase.class, "id");
    private static final Metamodel.Key<Phrase, Object> KEY = Metamodel.key(Metamodel.of(Phrase.class, "id"));

    public record Phrase(@PK(generation = NONE) Integer id, String content) implements Entity<Integer> {}

    private DataSource dataSource;
    private ORMTemplate orm;

    /**
     * {@code @StormTest} resolves the data source as a parameter, so it is bound here rather than injected into the
     * field directly. The drop guards against a table a previous run left behind.
     */
    @BeforeEach
    final void prepare(DataSource dataSource) throws SQLException {
        this.dataSource = dataSource;
        dropPhrase();
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE phrase (id INT PRIMARY KEY, content VARCHAR(100) NOT NULL)");
        }
        orm = PreparedStatementTemplate.ORM(dataSource);
        var phrases = orm.entity(Phrase.class);
        for (int i = 0; i < CONTENTS.size(); i++) {
            phrases.insert(new Phrase(i + 1, CONTENTS.get(i)));
        }
    }

    @AfterEach
    final void dropPhrase() {
        // Not every dialect spells the drop conditionally: Oracle has no DROP TABLE IF EXISTS.
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("DROP TABLE phrase");
        } catch (SQLException ignored) {
            // The table was not there to drop.
        }
    }

    private Set<String> match(Comparison operator, String text) {
        return match(CONTENT, operator, text);
    }

    private Set<String> match(Metamodel<Phrase, String> content, Comparison operator, String text) {
        var contents = new TreeSet<String>();
        orm.entity(Phrase.class).select().where(content, operator, text).getResultList()
                .forEach(phrase -> contents.add(phrase.content()));
        return contents;
    }

    private static Set<String> allBut(String... excluded) {
        var contents = new TreeSet<>(CONTENTS);
        List.of(excluded).forEach(contents::remove);
        return contents;
    }

    /** Searches the phrases, taking every word in its form, however short, as the literal text it matches. */
    private Set<String> search(String input) {
        var contents = new TreeSet<String>();
        orm.entity(Phrase.class).select()
                .where(it -> PredicateBuilderFactory.<Phrase, Phrase, Integer>search(input, Match.anywhere(CONTENT, 0)))
                .getResultList()
                .forEach(phrase -> contents.add(phrase.content()));
        return contents;
    }

    /**
     * Returns {@code true} if the dialect's test database compares text ignoring accents under its default collation,
     * as MySQL and MariaDB do.
     */
    protected boolean ignoresAccents() {
        return false;
    }

    @Test
    public void accentsFollowTheCollation() {
        orm.entity(Phrase.class).insert(new Phrase(100, "Am\u00e9lie"));
        assertEquals(ignoresAccents() ? Set.of("Am\u00e9lie") : Set.of(), match(CONTAINS_IGNORE_CASE, "amelie"));
        assertEquals(Set.of("Am\u00e9lie"), match(CONTAINS_IGNORE_CASE, "AM\u00e9LIE"));
    }

    @Test
    public void searchMatchesEveryWordIgnoringCase() {
        assertEquals(Set.of("50 dollars"), search("DOLLARS 50"));
        assertEquals(Set.of("Madison", "MADISON"), search("madison"));
        assertEquals(Set.of(), search("madison dollars"));
    }

    @Test
    public void searchMatchesWildcardsAndPhrasesLiterally() {
        assertEquals(Set.of("50%"), search("% 50"));
        assertEquals(Set.of("a_b"), search("_"));
        assertEquals(Set.of("50 dollars"), search("\"50 d\""));
    }

    @Test
    public void searchWithoutWordsMatchesEveryRow() {
        assertEquals(new TreeSet<>(CONTENTS), search("  "));
    }

    @Test
    public void aFunctionAppliesToTheColumnAndTheValueAndKeepsTheTextLiteral() {
        // UPPER on the column alone would compare 'MADISON' with 'madison' and match nothing.
        var upper = SqlFunction.<String>of("UPPER");
        var content = upper.apply(CONTENT);
        assertEquals(Set.of("Madison", "MADISON"), match(content, Operator.EQUALS, "madison"));
        assertEquals(Set.of("50%", "a\\%b"), match(content, CONTAINS, "%"));
        assertEquals(Set.of("a_b"), match(content, CONTAINS, "_"));
        assertEquals(Set.of("a!b"), match(content, CONTAINS, "!"));
        assertEquals(Set.of("a\\b", "a\\%b"), match(content, CONTAINS, "\\"));
        assertEquals(Set.of("a_b"), match(content, ENDS_WITH, "_b"));
        var contents = new TreeSet<String>();
        orm.entity(Phrase.class).select()
                .where(it -> PredicateBuilderFactory.<Phrase, Phrase, Integer>search("DOLLARS 50", content))
                .getResultList()
                .forEach(phrase -> contents.add(phrase.content()));
        assertEquals(Set.of("50 dollars"), contents);
    }

    @Test
    public void containsMatchesAPercentSignLiterally() {
        assertEquals(Set.of("50%", "a\\%b"), match(CONTAINS, "%"));
    }

    @Test
    public void containsMatchesAnUnderscoreLiterally() {
        assertEquals(Set.of("a_b"), match(CONTAINS, "_"));
    }

    @Test
    public void containsMatchesTheEscapeCharacterLiterally() {
        assertEquals(Set.of("a!b"), match(CONTAINS, "!"));
    }

    @Test
    public void containsMatchesBracketsLiterally() {
        assertEquals(Set.of("a[b]c"), match(CONTAINS, "[b]"));
    }

    @Test
    public void containsMatchesABackslashLiterally() {
        assertEquals(Set.of("a\\b", "a\\%b"), match(CONTAINS, "\\"));
        assertEquals(Set.of("a\\%b"), match(CONTAINS, "\\%"));
    }

    @Test
    public void emptyTextMatchesEveryRow() {
        assertEquals(new TreeSet<>(CONTENTS), match(CONTAINS, ""));
    }

    @Test
    public void startsWithAndEndsWithAnchorTheirText() {
        assertEquals(Set.of("50%", "50 dollars"), match(STARTS_WITH, "50"));
        assertEquals(Set.of("50%"), match(STARTS_WITH, "50%"));
        assertEquals(Set.of("50%"), match(ENDS_WITH, "%"));
        assertEquals(Set.of("a_b"), match(ENDS_WITH, "_b"));
    }

    @Test
    public void theNegationsMatchTheRemainingRows() {
        assertEquals(allBut("50%", "a\\%b"), match(NOT_CONTAINS, "%"));
        assertEquals(allBut("a_b"), match(NOT_STARTS_WITH, "a_"));
        assertEquals(allBut("a[b]c"), match(NOT_ENDS_WITH, "]c"));
    }

    @Test
    public void equalsIgnoreCaseMatchesTheTextInAnyCase() {
        assertEquals(Set.of("Madison", "MADISON"), match(EQUALS_IGNORE_CASE, "mADISON"));
        assertEquals(Set.of("50 dollars"), match(EQUALS_IGNORE_CASE, "50 DOLLARS"));
        assertEquals(Set.of(), match(EQUALS_IGNORE_CASE, "mADIS"));
        assertEquals(allBut("Madison", "MADISON"), match(NOT_EQUALS_IGNORE_CASE, "mADISON"));
    }

    @Test
    public void equalsIgnoreCaseReadsNoWildcardInItsText() {
        assertEquals(Set.of("a_b"), match(EQUALS_IGNORE_CASE, "A_B"));
        assertEquals(Set.of("50%"), match(EQUALS_IGNORE_CASE, "50%"));
    }

    @Test
    public void theTextOperatorsIgnoringCaseMatchTheTextInAnyCase() {
        assertEquals(Set.of("Madison", "MADISON"), match(CONTAINS_IGNORE_CASE, "aDiS"));
        assertEquals(Set.of("Madison", "MADISON"), match(STARTS_WITH_IGNORE_CASE, "mAD"));
        assertEquals(Set.of("Madison", "MADISON"), match(ENDS_WITH_IGNORE_CASE, "sON"));
        assertEquals(Set.of(), match(STARTS_WITH_IGNORE_CASE, "aDiS"));
        assertEquals(Set.of(), match(ENDS_WITH_IGNORE_CASE, "aDiS"));
    }

    @Test
    public void theTextOperatorsIgnoringCaseMatchTheirTextLiterally() {
        assertEquals(Set.of("a_b"), match(CONTAINS_IGNORE_CASE, "A_B"));
        assertEquals(Set.of("a!b"), match(CONTAINS_IGNORE_CASE, "A!B"));
        assertEquals(Set.of("a[b]c"), match(CONTAINS_IGNORE_CASE, "A[B]C"));
        assertEquals(Set.of("a\\%b"), match(CONTAINS_IGNORE_CASE, "A\\%B"));
        assertEquals(Set.of("50%"), match(ENDS_WITH_IGNORE_CASE, "0%"));
        assertEquals(Set.of("a_b"), match(STARTS_WITH_IGNORE_CASE, "A_"));
    }

    @Test
    public void theNegationsIgnoringCaseMatchTheRemainingRows() {
        assertEquals(allBut("Madison", "MADISON"), match(NOT_CONTAINS_IGNORE_CASE, "aDiS"));
        assertEquals(allBut("Madison", "MADISON"), match(NOT_STARTS_WITH_IGNORE_CASE, "mAD"));
        assertEquals(allBut("Madison", "MADISON"), match(NOT_ENDS_WITH_IGNORE_CASE, "sON"));
        assertEquals(allBut("a_b"), match(NOT_CONTAINS_IGNORE_CASE, "A_B"));
    }

    @Test
    public void orderFirstPutsTheMatchingRowsFirstInTheOrderOfTheCalls() {
        // An exact match first, the rows starting with the text next, and the rest after, each part in key order.
        var contents = new ArrayList<String>();
        orm.entity(Phrase.class).select()
                .orderFirst(it -> it.where(CONTENT, EQUALS_IGNORE_CASE, "ABC"))
                .orderFirst(it -> it.where(CONTENT, STARTS_WITH_IGNORE_CASE, "A"))
                .orderBy(ID)
                .getResultList()
                .forEach(phrase -> contents.add(phrase.content()));
        assertEquals(List.of("abc", "a_b", "axb", "a!b", "a[b]c", "a\\b", "a\\%b", "50%", "50 dollars", "Madison",
                "MADISON"), contents);
    }

    @Test
    public void orderFirstMatchesItsTextLiterally() {
        var contents = new ArrayList<String>();
        orm.entity(Phrase.class).select()
                .orderFirst(it -> it.where(CONTENT, STARTS_WITH, "a_"))
                .orderBy(ID)
                .limit(2)
                .getResultList()
                .forEach(phrase -> contents.add(phrase.content()));
        assertEquals(List.of("a_b", "50%"), contents);
    }

    @Test
    public void orderFirstRanksTheRowsASuggestionMatchesAtAWordStart() {
        // A word start renders as the database matches one, and ranks inside the key as it filters in a WHERE
        // clause: a word after a separator first, then a word at the value's start in either case, by id.
        var contents = new ArrayList<String>();
        orm.entity(Phrase.class).select()
                .orderFirst(PredicateBuilderFactory.<Phrase, Phrase, Integer>suggest("DOL", Set.of(), CONTENT))
                .orderFirst(PredicateBuilderFactory.<Phrase, Phrase, Integer>suggest("mAD", Set.of(), CONTENT))
                .orderBy(ID)
                .getResultList()
                .forEach(phrase -> contents.add(phrase.content()));
        assertEquals(List.of("50 dollars", "Madison", "MADISON", "50%", "a_b", "axb", "a!b", "a[b]c", "abc", "a\\b",
                "a\\%b"), contents);
    }

    @Test
    public void orderFirstOrdersByTheKeysAfterItForASearchWithoutAWordToMatch() {
        // An empty search box tells no row from another, so the ranking adds no key and the ORDER BY clause holds no
        // constant, which not every database accepts there.
        var contents = new ArrayList<String>();
        orm.entity(Phrase.class).select()
                .orderFirst(PredicateBuilderFactory.<Phrase, Phrase, Integer>suggest("", Set.of(), CONTENT))
                .orderFirst(PredicateBuilderFactory.<Phrase, Phrase, Integer>search("", Match.anywhere(CONTENT)))
                .orderBy(ID)
                .limit(3)
                .getResultList()
                .forEach(phrase -> contents.add(phrase.content()));
        assertEquals(List.of("50%", "50 dollars", "a_b"), contents);
    }

    @Test
    public void scrollFollowsOrderFirstAcrossTheRankInBothDirections() {
        // The rank each window reads from its last row is the database's own number type, which the position carries
        // and the next window compares; the rows starting with "a" come first, by id, then the rest.
        var expected = List.of("a_b", "axb", "a!b", "a[b]c", "abc", "a\\b", "a\\%b", "50%", "50 dollars", "Madison",
                "MADISON");
        var forward = new ArrayList<String>();
        Window<Phrase> window = rankedScroll(Scrollable.of(KEY, 4));
        while (true) {
            window.content().forEach(phrase -> forward.add(phrase.content()));
            if (!window.hasNext()) {
                break;
            }
            window = rankedScroll(Scrollable.of(KEY, 4).from(window.nextCursor()));
        }
        assertEquals(expected, forward);
        var backward = new ArrayList<String>();
        while (true) {
            backward.addAll(0, window.content().stream().map(Phrase::content).toList());
            if (!window.hasPrevious()) {
                break;
            }
            window = rankedScroll(window.previous());
        }
        assertEquals(expected, backward);
    }

    private Window<Phrase> rankedScroll(Scrollable<Phrase> scrollable) {
        return orm.entity(Phrase.class).select()
                .orderFirst(it -> it.where(CONTENT, STARTS_WITH_IGNORE_CASE, "A"))
                .scroll(scrollable);
    }

    /** A text is the same whether it is bound or written into the statement as a literal. */
    @Test
    public void testInlinedTextIsReadAsItIsWritten() {
        var texts = List.of("a\\b", "a\\%b", "it's", "it\\'s", "ends with \\", "-- a ? /* b */");
        SqlInterceptor.observe(template -> template.withInlineParameters(true), sql -> {}, () -> {
            for (int i = 0; i < texts.size(); i++) {
                assertEquals(1, orm.query(raw("INSERT INTO phrase (id, content) VALUES (\0, \0)", 100 + i, texts.get(i)))
                        .executeUpdate());
            }
            assertEquals(List.of(8, 100), orm.query(raw("SELECT id FROM phrase WHERE content = \0 ORDER BY id", "a\\b"))
                    .getResultList(Integer.class));
        });
        for (int i = 0; i < texts.size(); i++) {
            assertEquals(texts.get(i), orm.entity(Phrase.class).getById(100 + i).content());
        }
    }
}
