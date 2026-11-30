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
package st.orm.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.Match.anywhere;
import static st.orm.Match.exact;
import static st.orm.Match.exactIgnoreCase;
import static st.orm.Match.prefix;
import static st.orm.Match.wordStart;
import static st.orm.Operator.EQUALS;
import static st.orm.core.template.SqlInterceptor.observe;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.Data;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.Match;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.Scrollable;
import st.orm.SqlFunction;
import st.orm.Window;
import st.orm.core.model.Owner;
import st.orm.core.model.Owner_;
import st.orm.core.model.Pet;
import st.orm.core.model.Pet_;
import st.orm.core.model.Visit;
import st.orm.core.model.Visit_;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.PredicateBuilder;
import st.orm.core.template.QueryBuilder;
import st.orm.core.template.SqlDialect;
import st.orm.core.template.WhereBuilder;
import st.orm.core.template.impl.PredicateBuilderFactory;

/**
 * A search matches every term in at least one of its fields, ignoring case and literally, over a relation as well,
 * each field in its match form: anywhere by default, at the start of a word for a suggestion, as a prefix of the
 * value or as the whole value where the call says so. The forms find the same rows on every database.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class SearchIntegrationTest {

    @Autowired
    private DataSource dataSource;

    private List<String> statements;

    @SafeVarargs
    private List<String> search(String input, Metamodel<Owner, String>... paths) {
        var orm = ORMTemplate.of(dataSource);
        statements = new ArrayList<>();
        List<String> names = new ArrayList<>();
        observe(sql -> statements.add(sql.statement()), () -> orm.entity(Owner.class).select()
                .where(it -> PredicateBuilderFactory.<Owner, Owner, Integer>search(input, paths))
                .getResultList()
                .forEach(owner -> names.add(owner.firstName())));
        return names.stream().sorted().toList();
    }

    /** A table of names stored lowered, as a column a prefix or exact match compares on its own. */
    @DbTable("suggestion")
    public record Suggestion(@PK Integer id, String nameLower) implements Entity<Integer> {}

    private static final Metamodel<Suggestion, String> NAME_LOWER = Metamodel.of(Suggestion.class, "nameLower");

    private List<String> names(boolean suggest, String input, Set<String> ignore, Match<Suggestion> field) {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE IF NOT EXISTS suggestion (id INTEGER PRIMARY KEY, name_lower VARCHAR(100) NOT NULL)");
            statement.execute("DELETE FROM suggestion");
            statement.execute("INSERT INTO suggestion (id, name_lower) VALUES (1, 'davis'), (2, 'dave'), (3, 'van der berg'), (4, 'upton'), (5, 'anne-marie'), (6, 'o''brien (jr.)')");
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
        var orm = ORMTemplate.of(dataSource);
        statements = new ArrayList<>();
        List<String> names = new ArrayList<>();
        observe(sql -> statements.add(sql.statement()), () -> orm.entity(Suggestion.class).select()
                .where(it -> suggest
                        ? PredicateBuilderFactory.<Suggestion, Suggestion, Integer>suggest(input, ignore, field)
                        : PredicateBuilderFactory.<Suggestion, Suggestion, Integer>search(input, ignore, field))
                .getResultList()
                .forEach(suggestion -> names.add(suggestion.nameLower())));
        return names.stream().sorted().toList();
    }

    private List<String> suggestNames(String input, Match<Suggestion> field) {
        return names(true, input, Set.of(), field);
    }

    private List<String> searchNames(String input, Match<Suggestion> field) {
        return names(false, input, Set.of(), field);
    }

    @SafeVarargs
    private List<String> suggest(String input, Metamodel<Owner, String>... paths) {
        return suggest(input, Set.of(), paths);
    }

    @SafeVarargs
    private List<String> suggest(String input, Set<String> ignore, Metamodel<Owner, String>... paths) {
        statements = new ArrayList<>();
        List<String> names = new ArrayList<>();
        observe(sql -> statements.add(sql.statement()), () -> ORMTemplate.of(dataSource).entity(Owner.class).select()
                .where(it -> PredicateBuilderFactory.<Owner, Owner, Integer>suggest(input, ignore, paths))
                .getResultList()
                .forEach(owner -> names.add(owner.firstName())));
        return names.stream().sorted().toList();
    }

    private String whereClause() {
        String statement = statements.getFirst().replaceAll("\\s+", " ");
        return statement.substring(statement.indexOf("WHERE ") + 6).trim();
    }

    @Test
    public void everyTermMustMatchSomePath() {
        assertEquals(List.of("Harold"), search("davis WINDSOR", Owner_.lastName, Owner_.address.city.name));
        assertEquals(List.of(), search("davis madison", Owner_.lastName, Owner_.address.city.name));
    }

    @Test
    public void termsAreGroupedPerTermAcrossPaths() {
        search("davis windsor", Owner_.lastName, Owner_.address.city.name);
        assertEquals(2, whereClause().split("\\) AND \\(").length);
        assertEquals(4, whereClause().split("LIKE").length - 1);
    }

    @Test
    public void singlePathRendersNoParentheses() {
        assertEquals(List.of("Betty", "Harold"), search("dav", Owner_.lastName));
        assertFalse(whereClause().startsWith("("));
        assertFalse(whereClause().contains(" OR "));
    }

    @Test
    public void quotedPhraseMatchesAsOneTerm() {
        assertEquals(List.of("Betty"), search("\"sun par\"", Owner_.address.city.name));
        assertEquals(List.of(), search("\"sun madison\"", Owner_.address.city.name));
    }

    @Test
    public void anOpenQuoteRunsToTheEndOfTheInput() {
        // The user is still typing the phrase: it matches as the closed phrase does.
        assertEquals(List.of("Betty"), search("\"sun par", Owner_.address.city.name));
        assertEquals(List.of("Betty"), suggest("\"sun par", Owner_.address.city.name));
        assertEquals(List.of(), search("\"par sun", Owner_.address.city.name));
        // A quote inside a word is an ordinary character.
        assertEquals(List.of(), search("sun\"", Owner_.address.city.name));
    }

    @Test
    public void wildcardsMatchLiterally() {
        assertEquals(List.of(), search("%", Owner_.lastName));
        assertEquals(List.of(), search("_", Owner_.lastName));
    }

    @Test
    public void searchMatchesAnywhereAndSuggestAtTheStartOfAWordOnEveryDialect() {
        // No substring index configured: search still matches anywhere, McTavish included, suggest at the start of
        // a word.
        assertEquals(List.of("Betty", "Harold", "Peter"), search("avis", Owner_.lastName));
        assertEquals(List.of(), suggest("avis", Owner_.lastName));
        assertEquals(List.of("Betty", "Harold"), suggest("dav", Owner_.lastName));
        // The default dialect renders a word start as a LIKE per separator and one for the value's start; a dialect
        // whose database matches a regular expression renders one, which its conformance test covers.
        assertEquals(1 + SqlDialect.WORD_SEPARATORS.length(), whereClause().split("LIKE LOWER\\(\\?\\) ESCAPE").length - 1, whereClause());
        assertEquals(List.of(), suggest("dav is", Owner_.lastName));
        assertEquals(List.of("David"), suggest("sch", Owner_.lastName));
        // Without a word of three characters, the input matches the start of the value; one character matches none.
        assertEquals(List.of("Betty", "Harold"), suggest("da", Owner_.lastName));
        assertEquals(List.of(), suggest("vi", Owner_.lastName));
        assertEquals(List.of(), suggest("d", Owner_.lastName));
        assertEquals("1 <> 1", whereClause());
        assertEquals(List.of(), suggest("", Owner_.lastName));
        // A short word next to one of three characters is tested on the rows the long word found.
        assertEquals(List.of("Betty", "Harold"), suggest("dav da", Owner_.lastName));
    }

    @Test
    public void eachFieldMatchesInItsStatedForm() {
        // A length of 0 takes every word in its form; by default, a word of two characters alone matches the whole
        // input at a word start.
        assertEquals(List.of("dave", "davis"), searchNames("av", anywhere(NAME_LOWER, 0)));
        assertEquals(List.of(), searchNames("av", anywhere(NAME_LOWER)));
        assertEquals(List.of(), searchNames("av", wordStart(NAME_LOWER)));
        assertEquals(List.of("upton"), searchNames("up", wordStart(NAME_LOWER)));
        // A word follows a space or a punctuation character that joins or separates words, not only a space.
        assertEquals(List.of("anne-marie"), searchNames("marie", wordStart(NAME_LOWER)));
        assertEquals(List.of("o'brien (jr.)"), searchNames("brien jr.", wordStart(NAME_LOWER)));
        assertEquals(List.of(), searchNames("rien", wordStart(NAME_LOWER)));
        // The word is matched literally: its characters are no regular expression syntax.
        assertEquals(List.of("o'brien (jr.)"), searchNames("(jr.)", wordStart(NAME_LOWER)));
        assertEquals(List.of(), searchNames(".", wordStart(NAME_LOWER)));
        assertEquals(List.of(), searchNames("d.v", anywhere(NAME_LOWER)));
        // A prefix or exact match leaves the column bare, for an ordinary index over it, and lowers the word: the
        // column is one that compares case-insensitively on its own, here a stored lowered name.
        assertEquals(List.of("upton"), searchNames("Up", prefix(NAME_LOWER)));
        assertTrue(whereClause().contains("name_lower LIKE ? ESCAPE '!'"), whereClause());
        assertFalse(whereClause().contains("LOWER("), whereClause());
        assertEquals(List.of("davis"), searchNames("DAVIS", exact(NAME_LOWER)));
        assertTrue(whereClause().contains("name_lower = ?"), whereClause());
        assertEquals(List.of(), searchNames("davi", exact(NAME_LOWER)));
        assertEquals(List.of(), searchNames("avis", prefix(NAME_LOWER)));
        // A phrase is one term in every form.
        assertEquals(List.of("van der berg"), searchNames("\"der berg\"", wordStart(NAME_LOWER)));
        assertEquals(List.of("van der berg"), searchNames("\"van der berg\"", exact(NAME_LOWER)));
        // suggest takes the forms as search does, with its own input contract.
        assertEquals(List.of("dave", "davis"), suggestNames("dav", anywhere(NAME_LOWER)));
        assertEquals(List.of("upton"), suggestNames("Up", prefix(NAME_LOWER)));
        assertEquals(List.of(), suggestNames("u", prefix(NAME_LOWER)));
        assertEquals(List.of(), suggestNames("", exact(NAME_LOWER)));
        assertEquals(6, searchNames("", exact(NAME_LOWER)).size());
    }

    @Test
    public void aSearchIgnoresTheWordsItNames() {
        // Every word must match, so a frequent word the row lacks drops it; ignored, the other words match alone.
        var noise = Set.of("THE", "van", "der");
        assertEquals(List.of(), searchNames("the upton", anywhere(NAME_LOWER)));
        assertEquals(List.of("upton"), names(false, "the upton", noise, anywhere(NAME_LOWER)));
        assertEquals(List.of("upton"), names(false, "The upton", noise, wordStart(NAME_LOWER)));
        // An input of ignored words alone matches as an empty input: every row for search, none for suggest.
        assertEquals(6, names(false, "van der", noise, anywhere(NAME_LOWER)).size());
        assertEquals(List.of(), names(true, "van der", noise, wordStart(NAME_LOWER)));
        // A quoted word is never ignored.
        assertEquals(List.of("van der berg"), names(false, "\"der\"", noise, anywhere(NAME_LOWER)));
        assertEquals(List.of(), names(false, "\"the\" upton", noise, anywhere(NAME_LOWER)));
    }

    @Test
    public void aSuggestionOfShortWordsMatchesInTheFallback() {
        // "der" reaches the minimum word length and matches at a word start; "de" alone matches as the whole input,
        // by default as the start of the value, ignoring case.
        assertEquals(List.of("van der berg"), suggestNames("der", wordStart(NAME_LOWER)));
        assertEquals(List.of(), suggestNames("de", wordStart(NAME_LOWER)));
        assertEquals(List.of("dave", "davis"), suggestNames("da", wordStart(NAME_LOWER)));
        assertTrue(whereClause().startsWith("LOWER(s.name_lower) LIKE LOWER(?) ESCAPE '!'"), whereClause());
        assertEquals(List.of(), suggestNames("av", anywhere(NAME_LOWER)));
        // The whole input is one start, its words joined by one space, the ignored ones included.
        assertEquals(List.of("van der berg"), suggestNames("va", wordStart(NAME_LOWER)));
        assertEquals(List.of(), suggestNames("va de", wordStart(NAME_LOWER)));
        assertEquals(List.of("van der berg"), names(true, "van  de", Set.of("van"), wordStart(NAME_LOWER)));
        assertEquals(List.of(), names(true, "van", Set.of("van"), wordStart(NAME_LOWER)));
        assertEquals(List.of("van der berg"), names(false, "van  de", Set.of("van"), anywhere(NAME_LOWER)));
        // A prefix or exact field keeps its form, the whole input as the word, on the bare column.
        assertEquals(List.of("dave", "davis"), suggestNames("da", prefix(NAME_LOWER)));
        assertTrue(whereClause().startsWith("s.name_lower LIKE ? ESCAPE '!'"), whereClause());
        assertEquals(List.of(), suggestNames("d", prefix(NAME_LOWER)));
        // Next to a word that reaches the length, a short word matches in its form, on the rows the long word found.
        assertEquals(List.of("van der berg"), suggestNames("van de", wordStart(NAME_LOWER)));
        assertEquals(List.of("van der berg"), suggestNames("van d", wordStart(NAME_LOWER)));
        assertEquals(List.of(), suggestNames("van xy", wordStart(NAME_LOWER)));
        // Without a fallback, the column takes no part until a word reaches its length.
        assertEquals(List.of(), suggestNames("de", wordStart(NAME_LOWER).withoutFallback()));
        // The fallback's length counts the whole input, the ignored words included.
        assertEquals(List.of("van der berg"), names(true, "van de", Set.of("van"), wordStart(NAME_LOWER).withFallback(wordStart(NAME_LOWER, 6))));
        assertEquals(List.of(), names(true, "van d", Set.of("van"), wordStart(NAME_LOWER).withFallback(wordStart(NAME_LOWER, 6))));
        assertThrows(IllegalArgumentException.class, () -> wordStart(NAME_LOWER, -1));
    }

    @Test
    public void aMatchStatesTheFallbackOfAShortInput() {
        // A match anywhere or at a word start takes words of three characters, and before them the whole input as the
        // start of the value, ignoring case, of two characters or more; a prefix or exact match is narrow on its own,
        // so it takes words of two characters, without a fallback.
        assertEquals(new Match.Prefix<>(NAME_LOWER, 2, true, null), wordStart(NAME_LOWER).fallback());
        assertEquals(new Match.Prefix<>(NAME_LOWER, 2, true, null), anywhere(NAME_LOWER, 5).fallback());
        assertEquals(3, wordStart(NAME_LOWER).minLength());
        assertNull(prefix(NAME_LOWER).fallback());
        assertEquals(2, prefix(NAME_LOWER).minLength());
        assertEquals(2, exactIgnoreCase(NAME_LOWER).minLength());
        assertEquals(List.of("upton"), suggestNames("Up", prefix(NAME_LOWER)));
        assertEquals(List.of(), suggestNames("u", prefix(NAME_LOWER)));
        // Another fallback takes the whole input in its form: at a word start, "de" matches inside the value too.
        assertEquals(List.of("van der berg"), suggestNames("de", wordStart(NAME_LOWER).withFallback(wordStart(NAME_LOWER, 2))));
        // A shorter length takes a short word in the form itself, each word on its own rather than the input as one.
        assertEquals(List.of("van der berg"), suggestNames("de", wordStart(NAME_LOWER, 2)));
        assertEquals(List.of("van der berg"), suggestNames("de b", wordStart(NAME_LOWER, 2)));
        assertEquals(List.of(), suggestNames("de b", wordStart(NAME_LOWER).withFallback(wordStart(NAME_LOWER, 2))));
        assertEquals(List.of(), suggestNames("d", wordStart(NAME_LOWER, 2)));
        assertEquals(List.of(), suggestNames("de", wordStart(NAME_LOWER).withFallback(prefix(NAME_LOWER, 2))));
        assertEquals(List.of("dave", "davis"), suggestNames("Da", wordStart(NAME_LOWER).withFallback(prefix(NAME_LOWER, 2))));
        assertTrue(whereClause().startsWith("s.name_lower LIKE ? ESCAPE '!'"), whereClause());
        // A match given as the fallback takes an input of its own length.
        assertEquals(List.of(), suggestNames("Da", wordStart(NAME_LOWER).withFallback(prefix(NAME_LOWER, 3))));
        // The fallback is the match as given, whatever the length of the match it falls back from.
        assertEquals(new Match.Prefix<>(NAME_LOWER, 2, false, null), wordStart(NAME_LOWER, 5).withFallback(prefix(NAME_LOWER)).fallback());
        assertEquals(List.of(), suggestNames("d", wordStart(NAME_LOWER).withFallback(prefix(NAME_LOWER))));
        // Its length applies to the whole input, so a fallback may take a single character.
        assertEquals(List.of("dave", "davis"), suggestNames("d", wordStart(NAME_LOWER).withFallback(prefix(NAME_LOWER, 1))));
        // Without a fallback, the column takes no part until a word reaches the length.
        assertNull(wordStart(NAME_LOWER).withoutFallback().fallback());
        assertEquals(List.of(), suggestNames("da", wordStart(NAME_LOWER).withoutFallback()));
        assertEquals(List.of("dave", "davis"), suggestNames("dav", wordStart(NAME_LOWER).withoutFallback()));
        // A fallback's own fallback takes no part, and search takes the fallback as suggest does.
        assertNull(wordStart(NAME_LOWER).withFallback(anywhere(NAME_LOWER, 2)).fallback().fallback());
        assertEquals(List.of(), searchNames("av", anywhere(NAME_LOWER).withFallback(exact(NAME_LOWER))));
        assertEquals(List.of("upton"), searchNames("up", anywhere(NAME_LOWER).withFallback(prefix(NAME_LOWER))));
        assertEquals(List.of("dave", "davis"), searchNames("av", anywhere(NAME_LOWER).withFallback(anywhere(NAME_LOWER, 2))));
    }

    /** Returns the first names of the owners in the order the ranked query returns them, ordered by id within a rank. */
    private List<String> ranked(PredicateBuilder<Owner, ?, ?> rank) {
        return ranked(it -> rank);
    }

    /** Returns the first names of the owners in the order the ranked query returns them, ordered by id within a rank. */
    private List<String> ranked(Function<WhereBuilder<Owner, Owner, Integer>, PredicateBuilder<Owner, ?, ?>> rank) {
        statements = new ArrayList<>();
        List<String> names = new ArrayList<>();
        observe(sql -> statements.add(sql.statement()), () -> ORMTemplate.of(dataSource).entity(Owner.class).select()
                .orderFirst(rank)
                .orderBy(Owner_.id)
                .getResultList()
                .forEach(owner -> names.add(owner.firstName())));
        return names;
    }

    private String orderByClause() {
        String statement = statements.getFirst().replaceAll("\\s+", " ");
        return statement.substring(statement.indexOf("ORDER BY ") + 9).trim();
    }

    @Test
    public void orderFirstRanksTheRowsFoundThroughTheColumnsItsSearchNames() {
        var orm = ORMTemplate.of(dataSource);
        // The owners found by their own name or by a pet's, the ones found by their own name first.
        var owners = orm.entity(Owner.class).select()
                .semiJoin(Pet.class).on(Owner.class)
                .where(it -> PredicateBuilderFactory.<Data, Owner, Integer>suggest("geo", Set.of(), Owner_.firstName, Pet_.name))
                .orderFirst(PredicateBuilderFactory.<Owner, Owner, Integer>suggest("geo", Set.of(), Owner_.firstName))
                .orderByDescending(Owner_.id)
                .getResultList();
        assertEquals(List.of("George", "Peter"), owners.stream().map(Owner::firstName).toList());
        // A word start ranks as it filters, in the dialect's rendering, inside the key's CASE expression.
        assertEquals(List.of("Betty", "Harold", "George", "Eduardo", "Peter", "Jean", "Jeff", "Maria", "David", "Carlos"),
                ranked(PredicateBuilderFactory.suggest("dav", Set.of(), Owner_.lastName)));
        assertTrue(orderByClause().startsWith("CASE WHEN LOWER(o.last_name) LIKE LOWER(?) ESCAPE '!' OR "), orderByClause());
        assertTrue(orderByClause().endsWith("THEN 0 ELSE 1 END, o.id"), orderByClause());
        assertEquals(1 + SqlDialect.WORD_SEPARATORS.length(), orderByClause().split("LIKE LOWER\\(\\?\\) ESCAPE").length - 1, orderByClause());
        // Every word must match, each in any of the columns, as in a WHERE clause.
        assertEquals(List.of("Harold", "Betty", "George", "Eduardo", "Peter", "Jean", "Jeff", "Maria", "David", "Carlos"),
                ranked(PredicateBuilderFactory.suggest("har dav", Set.of(), Owner_.lastName, Owner_.firstName)));
        // An ignored word takes no part, and a search matches anywhere in the value.
        assertEquals(List.of("Betty", "Harold", "Peter", "George", "Eduardo", "Jean", "Jeff", "Maria", "David", "Carlos"),
                ranked(PredicateBuilderFactory.search("van avis", Set.of("van"), Owner_.lastName)));
        // Each field ranks in its stated form.
        assertEquals(List.of("David", "Betty", "George", "Eduardo", "Harold", "Peter", "Jean", "Jeff", "Maria", "Carlos"),
                ranked(PredicateBuilderFactory.search("david", Set.of(), exactIgnoreCase(Owner_.firstName))));
        assertEquals("CASE WHEN LOWER(o.first_name) = LOWER(?) THEN 0 ELSE 1 END, o.id", orderByClause());
        // A search ranks next to a comparison in one predicate.
        assertEquals(List.of("Betty", "Harold", "David", "George", "Eduardo", "Peter", "Jean", "Jeff", "Maria", "Carlos"),
                ranked(it -> it.where(Owner_.lastName, EQUALS, "Davis")
                        .or(PredicateBuilderFactory.<Owner, Owner, Integer>suggest("dav", Set.of(), Owner_.firstName))));
        // A column reached through a foreign key ranks the rows of the query by the row it refers to.
        assertEquals(List.of("Leo", "Iggy", "Basil"), orm.entity(Pet.class).select()
                .orderFirst(PredicateBuilderFactory.<Pet, Pet, Integer>suggest("dav", Set.of(), Pet_.owner.lastName))
                .orderBy(Pet_.id)
                .limit(3)
                .getResultList().stream().map(Pet::name).toList());
    }

    @Test
    public void orderFirstRanksAShortInputInTheFallback() {
        // Without a word of three characters, the input ranks the rows whose value starts with it.
        assertEquals(List.of("Maria", "Carlos", "Betty", "George", "Eduardo", "Harold", "Peter", "Jean", "Jeff", "David"),
                ranked(PredicateBuilderFactory.suggest("es", Set.of(), Owner_.lastName)));
        assertEquals("CASE WHEN LOWER(o.last_name) LIKE LOWER(?) ESCAPE '!' THEN 0 ELSE 1 END, o.id", orderByClause());
    }

    @Test
    public void orderFirstAddsNoKeyForASearchWithoutAWordToMatch() {
        // An empty suggestion holds for no row and an empty search for every row, so neither tells a row from
        // another: the keys after it order the rows, and the ORDER BY clause holds no constant.
        var byId = List.of("Betty", "George", "Eduardo", "Harold", "Peter", "Jean", "Jeff", "Maria", "David", "Carlos");
        assertEquals(byId, ranked(PredicateBuilderFactory.suggest("", Set.of(), Owner_.lastName)));
        assertEquals("o.id", orderByClause());
        assertEquals(byId, ranked(PredicateBuilderFactory.search("", Owner_.lastName)));
        assertEquals("o.id", orderByClause());
        // An input no column takes matches no row either.
        assertEquals(byId, ranked(PredicateBuilderFactory.suggest("es", Set.of(), wordStart(Owner_.lastName).withoutFallback())));
        assertEquals("o.id", orderByClause());
        // No rows decides a conjunction and every row a disjunction, whatever the comparison next to it holds.
        assertEquals(byId, ranked(it -> it.where(Owner_.lastName, EQUALS, "Davis")
                .and(PredicateBuilderFactory.<Owner, Owner, Integer>suggest("", Set.of(), Owner_.lastName))));
        assertEquals("o.id", orderByClause());
        assertEquals(byId, ranked(it -> it.where(Owner_.lastName, EQUALS, "Davis")
                .or(PredicateBuilderFactory.<Owner, Owner, Integer>search("", Owner_.lastName))));
        assertEquals("o.id", orderByClause());
        assertEquals(byId, ranked(PredicateBuilderFactory.<Owner, Owner, Integer>search("", Owner_.lastName)
                .and(PredicateBuilderFactory.<Owner, Owner, Integer>search("", Owner_.firstName))));
        assertEquals("o.id", orderByClause());
        assertEquals(byId, ranked(PredicateBuilderFactory.<Owner, Owner, Integer>suggest("", Set.of(), Owner_.lastName)
                .or(PredicateBuilderFactory.<Owner, Owner, Integer>suggest("", Set.of(), Owner_.firstName))));
        assertEquals("o.id", orderByClause());
        // Where the comparison next to it decides, the key ranks by the comparison.
        var davisFirst = List.of("Betty", "Harold", "George", "Eduardo", "Peter", "Jean", "Jeff", "Maria", "David", "Carlos");
        assertEquals(davisFirst, ranked(it -> it.where(Owner_.lastName, EQUALS, "Davis")
                .and(PredicateBuilderFactory.<Owner, Owner, Integer>search("", Owner_.lastName))));
        assertTrue(orderByClause().startsWith("CASE WHEN o.last_name = ?"), orderByClause());
        assertEquals(davisFirst, ranked(it -> it.where(Owner_.lastName, EQUALS, "Davis")
                .or(PredicateBuilderFactory.<Owner, Owner, Integer>suggest("", Set.of(), Owner_.lastName))));
        assertTrue(orderByClause().startsWith("CASE WHEN o.last_name = ?"), orderByClause());
        // A scroll reads no rank for it.
        var window = ORMTemplate.of(dataSource).entity(Owner.class).select()
                .orderFirst(PredicateBuilderFactory.<Owner, Owner, Integer>suggest("", Set.of(), Owner_.lastName))
                .scroll(Scrollable.of(Owner_.id, 4));
        assertEquals(byId.subList(0, 4), window.content().stream().map(Owner::firstName).toList());
    }

    @Test
    public void orderFirstRefusesASearchOnASemiJoinedTable() {
        var orm = ORMTemplate.of(dataSource);
        // A semi-joined table adds no columns to the query, so a search on its column ranks no row of the query.
        var exception = assertThrows(PersistenceException.class, () -> orm.entity(Owner.class).select()
                .semiJoin(Pet.class).on(Owner.class)
                .orderFirst(PredicateBuilderFactory.<Owner, Owner, Integer>suggest("leo", Set.of(), Pet_.name))
                .getResultList());
        assertTrue(exception.getMessage().startsWith("Pet is semi-joined"), exception.getMessage());
    }

    @Test
    public void scrollFollowsARankingSearchThroughEveryWindowInBothDirections() {
        var orm = ORMTemplate.of(dataSource);
        Supplier<QueryBuilder<Owner, Owner, Integer>> query = () -> orm.entity(Owner.class).select()
                .orderFirst(PredicateBuilderFactory.<Owner, Owner, Integer>suggest("dav", Set.of(), Owner_.lastName, Owner_.firstName));
        var expected = List.of("Betty", "Harold", "David", "George", "Eduardo", "Peter", "Jean", "Jeff", "Maria", "Carlos");
        var forward = new ArrayList<String>();
        Window<Owner> window = query.get().scroll(Scrollable.of(Owner_.id, 4));
        while (true) {
            window.content().forEach(owner -> forward.add(owner.firstName()));
            if (!window.hasNext()) {
                break;
            }
            window = query.get().scroll(Scrollable.of(Owner_.id, 4).from(window.nextCursor()));
        }
        assertEquals(expected, forward);
        var backward = new ArrayList<String>();
        while (true) {
            backward.addAll(0, window.content().stream().map(Owner::firstName).toList());
            if (!window.hasPrevious()) {
                break;
            }
            window = query.get().scroll(window.previous());
        }
        assertEquals(expected, backward);
    }

    @Test
    public void aSearchFiltersRowsOnlyInWhereAndInASemiJoinCondition() {
        var orm = ORMTemplate.of(dataSource);
        var having = assertThrows(PersistenceException.class, () -> orm.entity(Owner.class).select()
                .having(PredicateBuilderFactory.<Owner, Owner, Integer>suggest("davis", Set.of(), Owner_.lastName)));
        assertTrue(having.getMessage().startsWith("having takes no search or suggest"), having.getMessage());
        var join = assertThrows(PersistenceException.class, () -> orm.entity(Pet.class).select()
                .innerJoin(Visit.class).on(Pet.class, it -> PredicateBuilderFactory.<Data, Pet, Integer>search("rabies", Visit_.description)));
        assertTrue(join.getMessage().startsWith("A join condition takes no search or suggest"), join.getMessage());
        // A semi-join filters the query's rows by its condition, so a search resolves there as it does in where.
        var owners = orm.entity(Owner.class).select()
                .semiJoin(Pet.class).on(Owner.class, it -> PredicateBuilderFactory.<Data, Owner, Integer>suggest("leo", Set.of(), Pet_.name))
                .getResultList();
        assertEquals(List.of("Betty"), owners.stream().map(Owner::firstName).toList());
    }

    @Test
    public void aMatchComposesWithASqlFunction() {
        SqlFunction<String> upper = SqlFunction.of("UPPER");
        search("DAV", Match.anywhere(upper.apply(Owner_.lastName)).path());
        assertTrue(whereClause().contains("LOWER(UPPER(o.last_name)) LIKE LOWER(UPPER(?)) ESCAPE '!'"), whereClause());
        assertEquals(List.of("upton"), searchNames("UPT", prefix(SqlFunction.<String>of("UPPER").apply(NAME_LOWER))));
        assertTrue(whereClause().contains("UPPER(s.name_lower) LIKE UPPER(?) ESCAPE '!'"), whereClause());
    }

    @Test
    public void suggestIgnoresTheWordsTheSearchBoxNames() {
        var ignore = Set.of("Davis", "the");
        // An ignored word takes no part, whatever its case; alone, it matches no rows.
        assertEquals(List.of("Betty", "Harold"), suggest("davis", Owner_.lastName));
        assertEquals(List.of(), suggest("davis", ignore, Owner_.lastName));
        assertEquals("1 <> 1", whereClause());
        assertEquals(List.of(), suggest("DAVIS the", ignore, Owner_.lastName));
        // The other words match as before, each over every path, at a word start on each.
        assertEquals(List.of("Betty"), suggest("the davis betty", ignore, Owner_.lastName, Owner_.firstName));
        assertEquals(2 * (1 + SqlDialect.WORD_SEPARATORS.length()), whereClause().split("LIKE LOWER\\(\\?\\) ESCAPE").length - 1);
        // A quoted word is an explicit request: it is never ignored.
        assertEquals(List.of("Betty", "Harold"), suggest("\"Davis\"", ignore, Owner_.lastName));
        assertEquals(List.of("Betty", "Harold"), suggest("\"davis", ignore, Owner_.lastName));
        // Ignored in every form alike.
        assertEquals(List.of("upton"), names(true, "the upton", ignore, prefix(NAME_LOWER)));
        assertEquals(List.of(), names(true, "the", ignore, prefix(NAME_LOWER)));
    }

    @Test
    public void aSearchWithoutFieldsIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> PredicateBuilderFactory.<Owner, Owner, Integer>search("davis", new Match<?>[0]));
        assertThrows(IllegalArgumentException.class, () -> PredicateBuilderFactory.<Owner, Owner, Integer>suggest("davis", Set.of(), new Match<?>[0]));
    }

    @Test
    public void inputWithoutTermsMatchesEveryRow() {
        assertEquals(10, search("", Owner_.lastName).size());
        assertEquals(10, search("  \"\" ", Owner_.lastName, Owner_.firstName).size());
    }
}
