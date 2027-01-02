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
package st.orm.core.template.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import st.orm.Operator;
import st.orm.core.spi.DefaultSqlDialect;
import st.orm.core.template.SqlDialect.ConstraintDiscoveryStrategy;
import st.orm.core.template.SqlDialect.SequenceDiscoveryStrategy;
import st.orm.core.template.impl.IndexUsage.Kind;

/**
 * The missing-index decision of a statement shape is made once per catalog: a shape that is slow again reuses it, and
 * a catalog published by a later schema load is decided anew.
 */
public class IndexUsageTest {

    private DriverManagerDataSource dataSource;

    @BeforeEach
    public void database() throws SQLException {
        dataSource = new DriverManagerDataSource("jdbc:h2:mem:index_usage_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE customer (id INTEGER PRIMARY KEY, last_name VARCHAR(255), email VARCHAR(255))");
            statement.execute("CREATE INDEX customer_email ON customer (email)");
            statement.execute("CREATE TABLE owner (id INTEGER PRIMARY KEY, source ENUM('Online', 'Referral', 'Walk-in'), "
                    + "active BOOLEAN, city VARCHAR(50), last_name VARCHAR(50), first_name VARCHAR(50))");
            statement.execute("CREATE TABLE pet (id INTEGER PRIMARY KEY, type_id INTEGER, birth_date DATE, "
                    + "name VARCHAR(50))");
            statement.execute("CREATE TABLE note (id INTEGER PRIMARY KEY, pet_id INTEGER, title VARCHAR(2000), "
                    + "body VARCHAR(2000))");
        }
    }

    private IndexCatalog catalog() throws SQLException {
        return catalog(0);
    }

    /** The catalog of a database whose index keys may hold the given bytes at most. */
    private IndexCatalog catalog(int maxKeyBytes) throws SQLException {
        try (var connection = dataSource.getConnection()) {
            return IndexCatalog.of(Map.of("", DatabaseSchema.read(connection)), new DefaultSqlDialect() {
                @Override
                public int maxIndexKeyBytes() {
                    return maxKeyBytes;
                }
            });
        }
    }

    private static IndexUsage usage(String column, Kind kind) {
        var builder = new IndexUsage.Builder();
        builder.add("", "customer", column, kind);
        var usage = builder.build();
        assert usage != null;
        return usage;
    }

    @Test
    public void aRepeatedDecisionReusesTheFirst() throws SQLException {
        var usage = usage("last_name", Kind.EQUALITY);
        var catalog = catalog();
        var first = usage.advise(catalog);
        assertEquals(1, first.size(), first.toString());
        assertSame(first, usage.advise(catalog));
    }

    @Test
    public void aNewCatalogIsDecidedAnew() throws SQLException {
        var usage = usage("last_name", Kind.EQUALITY);
        var first = usage.advise(catalog());
        var second = usage.advise(catalog());
        assertNotSame(first, second);
        assertEquals(first, second);
    }

    @Test
    public void withoutACatalogNothingIsAdvised() {
        assertEquals(List.of(), usage("last_name", Kind.EQUALITY).advise(null));
    }

    @Test
    public void aColumnAnIndexStartsWithIsServed() throws SQLException {
        var catalog = catalog();
        assertEquals(List.of(), usage("email", Kind.EQUALITY).advise(catalog));
        assertEquals(List.of(), usage("ID", Kind.RANGE).advise(catalog));
    }

    @Test
    public void anUnknownTableIsNotAdvised() throws SQLException {
        var builder = new IndexUsage.Builder();
        builder.add("", "created_after_the_load", "name", Kind.EQUALITY);
        var usage = builder.build();
        assert usage != null;
        assertEquals(List.of(), usage.advise(catalog()));
    }

    @Test
    public void aStatementWithoutUsageHasNone() {
        assertNull(new IndexUsage.Builder().build());
    }

    @Test
    public void onlyComparisonsAnIndexServesAreRecorded() {
        assertEquals(Kind.EQUALITY, IndexUsage.kindOf(Operator.EQUALS));
        assertEquals(Kind.EQUALITY, IndexUsage.kindOf(Operator.IN));
        assertEquals(Kind.RANGE, IndexUsage.kindOf(Operator.BETWEEN));
        assertEquals(Kind.RANGE, IndexUsage.kindOf(Operator.LESS_THAN_OR_EQUAL));
        for (var operator : List.of(Operator.NOT_EQUALS, Operator.NOT_IN, Operator.LIKE, Operator.CONTAINS,
                Operator.EQUALS_IGNORE_CASE, Operator.IS_NULL, Operator.IS_TRUE)) {
            assertNull(IndexUsage.kindOf(operator), operator.toString());
        }
    }

    @Test
    public void theSuggestedIndexPutsEqualityFirst() throws SQLException {
        var builder = new IndexUsage.Builder();
        builder.add("", "customer", "last_name", Kind.RANGE);
        builder.add("", "customer", "id_card", Kind.EQUALITY);
        var usage = builder.build();
        assert usage != null;
        var advice = usage.advise(catalog());
        assertEquals(1, advice.size(), advice.toString());
        assertTrue(advice.getFirst().contains("customer(id_card, last_name)"), advice.getFirst());
    }

    @Test
    public void aRangeOnAnEqualityColumnAddsNoSecondColumn() throws SQLException {
        var builder = new IndexUsage.Builder();
        builder.add("", "customer", "last_name", Kind.EQUALITY);
        builder.add("", "customer", "LAST_NAME", Kind.EQUALITY);
        builder.add("", "customer", "last_name", Kind.RANGE);
        var usage = builder.build();
        assert usage != null;
        var advice = usage.advise(catalog());
        assertEquals(1, advice.size(), advice.toString());
        assertTrue(advice.getFirst().contains("starts with the column last_name, so"), advice.getFirst());
        assertTrue(advice.getFirst().contains("\nindex: customer(last_name) finds"), advice.getFirst());
    }

    @Test
    public void aTableWhoseIndexesWereNotReadIsUnknown() throws SQLException {
        try (var connection = dataSource.getConnection()) {
            // A query the database cannot answer leaves the indexes unknown.
            var schema = DatabaseSchema.read(connection, connection.getCatalog(), connection.getSchema(),
                    new DatabaseSchema.Discovery(
                            SequenceDiscoveryStrategy.INFORMATION_SCHEMA,
                            ConstraintDiscoveryStrategy.INFORMATION_SCHEMA,
                            null, null, null, null, "SELECT * FROM no_such_catalog WHERE schema_name = ?"));
            assertNull(IndexCatalog.of(Map.of("", schema)).find("", "customer"));
        }
    }

    /** Usage of one table, each a column and how the statement uses it. */
    private static IndexUsage usageOf(String table, Object... columnsAndKinds) {
        var builder = new IndexUsage.Builder();
        for (int i = 0; i < columnsAndKinds.length; i += 2) {
            builder.add("", table, (String) columnsAndKinds[i], (Kind) columnsAndKinds[i + 1]);
        }
        var usage = builder.build();
        assert usage != null;
        return usage;
    }

    private String adviceOf(IndexUsage usage) throws SQLException {
        var advice = usage.advise(catalog());
        assertEquals(1, advice.size(), advice.toString());
        return advice.getFirst();
    }

    @Test
    public void aGroupedReadOnAnEnumIsAdvisedTheIndexThatReadsInGroupOrderFirst() throws SQLException {
        var advice = adviceOf(usageOf("owner", "source", Kind.EQUALITY, "city", Kind.GROUP, "last_name",
                Kind.GROUP));
        assertEquals("no index on owner starts with the column source, so the database reads the table in full and "
                + "sorts the matching rows into groups.\n"
                + "index: owner(source, city, last_name) finds the matching rows and reads them already grouped, "
                + "without a temporary table or sort\n"
                + "covering: it reads the index alone when it also holds the columns the select reads\n"
                + "or: owner(source) finds them directly when the condition selects few of them; source is an ENUM, "
                + "with few distinct values, so an index on it alone is often not chosen.\nsee: "
                + "https://orm.st/docs/advice#missing-index", advice);
    }

    @Test
    public void aSelectThatNamesEveryColumnItReadsIsSaidToBeHeldByTheGroupedIndex() throws SQLException {
        // A count reads no column: the grouped index holds everything the select reads.
        var advice = adviceOf(usageOf("owner", "source", Kind.EQUALITY, "city", Kind.GROUP, "", Kind.WHOLE_SELECT));
        assertTrue(advice.contains("owner(source, city) finds the matching rows and reads them already grouped, without "
                + "a temporary table or sort\ncovering: it reads the index alone, since it holds every column the "
                + "select reads\nor: owner(source)"), advice);
        // A select of columns past the index names them apart, as an appendix the reader weighs.
        advice = adviceOf(usageOf("owner", "source", Kind.EQUALITY, "city", Kind.GROUP, "first_name",
                Kind.WHOLE_SELECT, "last_name", Kind.WHOLE_SELECT));
        assertTrue(advice.contains("owner(source, city) finds the matching rows and reads them already grouped, without "
                + "a temporary table or sort\ncovering: with first_name, last_name appended it reads the index alone, "
                + "since it then holds every column the select reads\nor: owner(source)"), advice);
    }

    @Test
    public void theCoveringColumnsAreNamedOnlyWhereTheKeyIsCertainToFit() throws SQLException {
        var usage = usageOf("note", "pet_id", Kind.EQUALITY, "title", Kind.GROUP, "body", Kind.WHOLE_SELECT);
        var unlimited = usage.advise(catalog(0)).getFirst();
        assertTrue(unlimited.contains("note(pet_id, title) finds the matching rows and reads them already grouped, "
                + "without a temporary table or sort\ncovering: with body appended it reads the index alone, since it "
                + "then holds every column the select reads\nor: note(pet_id)"), unlimited);
        var limited = usage.advise(catalog(3_072)).getFirst();
        assertTrue(limited.contains("note(pet_id, title) finds the matching rows and reads them already grouped, "
                + "without a temporary table or sort\nor: note(pet_id)"), limited);
    }

    @Test
    public void anIndexIsNamedOnlyWhereItsKeyIsCertainToFit() throws SQLException {
        var usage = usageOf("note", "pet_id", Kind.EQUALITY, "title", Kind.GROUP, "body", Kind.GROUP);
        var unlimited = usage.advise(catalog(0)).getFirst();
        assertTrue(unlimited.contains("\nindex: note(pet_id, title, body) finds"), unlimited);
        var limited = usage.advise(catalog(3_072)).getFirst();
        assertTrue(limited.contains("into groups.\nindex: note(pet_id) finds them directly when the condition selects "
                + "few of them.\nsee: "), limited);
    }

    @Test
    public void withoutAnIndexThatIsCertainToFitTheAdviceNamesNone() throws SQLException {
        for (var usage : List.of(usageOf("note", "title", Kind.EQUALITY), usageOf("note", "title", Kind.GROUP),
                usageOf("note", "title", Kind.RANGE, "body", Kind.ORDER))) {
            var advice = usage.advise(catalog(1_000)).getFirst();
            assertTrue(advice.startsWith("no index on note starts with "), advice);
            assertFalse(advice.contains("index: "), advice);
            assertFalse(advice.contains("bytes"), advice);
            assertEquals(2, advice.lines().count(), advice);
        }
        index("CREATE INDEX note_pet ON note (pet_id)");
        var continued = usageOf("note", "pet_id", Kind.EQUALITY, "title", Kind.GROUP).advise(catalog(1_000)).getFirst();
        assertTrue(continued.startsWith("no index on note starts with the columns pet_id, title, so the database sorts "
                + "the matching rows into groups.\nsee: "), continued);
    }

    @Test
    public void aSearchIsAdvisedAnIndexOnlyWhereItsKeyIsCertainToFit() throws SQLException {
        for (var form : List.of(MatchForm.PREFIX, MatchForm.PREFIX_IGNORE_CASE)) {
            var builder = new IndexUsage.Builder();
            builder.addSearch("", "note", "title", form, "title", form == MatchForm.PREFIX ? "title" : "LOWER(title)");
            var usage = builder.build();
            assertTrue(usage.advise(catalog(10_000)).getFirst().contains("\nfix: an index on "));
            var advice = usage.advise(catalog(1_000)).getFirst();
            assertTrue(advice.contains("so the database reads note in full to match it.\nsee: "), advice);
        }
    }

    /** Returns whether the advice names an index on the column, on a database with the given key limit. */
    private boolean namesIndex(String column, int maxKeyBytes) throws SQLException {
        return usageOf("sized", column, Kind.EQUALITY).advise(catalog(maxKeyBytes)).getFirst().contains("\nindex: ");
    }

    @Test
    public void aColumnCountsForTheMostItsTypeTakes() throws SQLException {
        index("CREATE TABLE sized (id INTEGER PRIMARY KEY, amount DECIMAL(38, 10), born DATE, photo VARBINARY(100), "
                + "name VARCHAR(10), reference UUID)");
        for (var column : List.of("amount", "born", "reference")) {
            assertTrue(namesIndex(column, 32), column);
            assertFalse(namesIndex(column, 31), column);
        }
        assertTrue(namesIndex("photo", 104));
        assertFalse(namesIndex("photo", 103));
        assertTrue(namesIndex("name", 44));
        assertFalse(namesIndex("name", 13));
    }

    @Test
    public void aColumnWhoseTypeDoesNotTellItsSizeIsInNoIndex() {
        var bytes = new TreeMap<String, Long>(String.CASE_INSENSITIVE_ORDER);
        bytes.put("name", 100L);
        var indexes = new IndexCatalog.TableIndexes(new TreeSet<>(), List.of(), new TreeMap<>(), List.of(), bytes, false);
        assertTrue(indexes.keyFits(List.of("NAME"), 100));
        assertFalse(indexes.keyFits(List.of("name"), 99));
        assertFalse(indexes.keyFits(List.of("name", "shape"), 1_000));
    }

    @Test
    public void aGroupedReadOnItsEqualityColumnsAloneIsAdvisedOneIndex() throws SQLException {
        var advice = adviceOf(usageOf("owner", "city", Kind.EQUALITY, "city", Kind.GROUP));
        assertTrue(advice.contains("\nindex: owner(city) finds them directly"), advice);
    }

    @Test
    public void aGroupedReadWithoutAFilterIsAdvisedTheIndexThatReadsInGroupOrder() throws SQLException {
        var advice = adviceOf(usageOf("owner", "city", Kind.GROUP, "last_name", Kind.GROUP));
        assertTrue(advice.startsWith("no index on owner starts with any of the columns city, last_name, so the database "
                + "sorts every row into groups.\nindex: owner(city, last_name) reads the rows already grouped, "
                + "without a temporary table or sort"), advice);
    }

    @Test
    public void aRangeAndALimitedOrderOnAnotherColumnAreAdvisedBothIndexesWithWhenEachWins() throws SQLException {
        var advice = adviceOf(usageOf("pet", "type_id", Kind.EQUALITY, "birth_date", Kind.RANGE, "name",
                Kind.ORDER));
        assertTrue(advice.contains("\nindex: pet(type_id, birth_date) finds the matching rows directly, then sorts "
                + "them, which is best when the range selects few of them\nor: pet(type_id, name) reads the rows in "
                + "name order, "
                + "checks the range on each and stops at the limit, which is best when the range selects many of "
                + "them.\nsee:"), advice);
    }

    @Test
    public void aBooleanConditionAloneSaysAnIndexOnItIsOftenNotChosen() throws SQLException {
        var advice = adviceOf(usageOf("owner", "active", Kind.EQUALITY));
        assertTrue(advice.contains("\nindex: owner(active) finds them directly when the condition selects few of "
                + "them; active is a BOOLEAN, with few distinct values, so an index on it alone is often not chosen."),
                advice);
    }

    @Test
    public void anIndexLeadingWithAGroupColumnServesTheGroupedRead() throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE INDEX owner_city ON owner (city)");
        }
        assertEquals(List.of(), usageOf("owner", "city", Kind.GROUP).advise(catalog()));
    }

    private void index(String ddl) throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute(ddl);
        }
    }

    @Test
    public void anIndexedFilterWhoseIndexStopsBeforeTheGroupsIsAdvisedTheIndexThatContinuesIt() throws SQLException {
        index("CREATE INDEX owner_source ON owner (source)");
        var advice = adviceOf(usageOf("owner", "source", Kind.EQUALITY, "city", Kind.GROUP, "last_name",
                Kind.GROUP));
        assertEquals("no index on owner starts with the columns source, city, last_name, so the database sorts the "
                + "matching rows into groups.\nindex: owner(source, city, last_name), extending OWNER_SOURCE, finds "
                + "the matching rows and reads them already grouped, without a temporary table or sort\ncovering: it "
                + "reads the index alone when it also holds the columns the select reads.\nsee: "
                + "https://orm.st/docs/advice#missing-index", advice);
    }

    @Test
    public void anIndexThatContinuesTheFilterWithTheGroupsInAnyOrderServesTheGroupedRead() throws SQLException {
        index("CREATE INDEX owner_source_groups ON owner (source, last_name, city)");
        assertEquals(List.of(), usageOf("owner", "source", Kind.EQUALITY, "city", Kind.GROUP, "last_name",
                Kind.GROUP).advise(catalog()));
    }

    @Test
    public void aLimitedOrderOnSeveralColumnsIsServedOnlyInItsOwnOrder() throws SQLException {
        index("CREATE INDEX pet_type ON pet (type_id)");
        var advice = adviceOf(usageOf("pet", "type_id", Kind.EQUALITY, "name", Kind.ORDER, "birth_date",
                Kind.ORDER));
        assertTrue(advice.startsWith("no index on pet starts with the columns type_id, name, birth_date, so the "
                + "database sorts every matching row before it returns the first ones.\nindex: pet(type_id, name, "
                + "birth_date), extending PET_TYPE, reads the matching rows in order and stops at the limit."), advice);
        index("CREATE INDEX pet_type_reversed ON pet (type_id, birth_date, name)");
        assertEquals(1, usageOf("pet", "type_id", Kind.EQUALITY, "name", Kind.ORDER, "birth_date", Kind.ORDER)
                .advise(catalog()).size());
        index("CREATE INDEX pet_type_ordered ON pet (type_id, name, birth_date)");
        assertEquals(List.of(), usageOf("pet", "type_id", Kind.EQUALITY, "name", Kind.ORDER, "birth_date",
                Kind.ORDER).advise(catalog()));
    }

    @Test
    public void aGroupThatHoldsThePrimaryKeyOrAnEqualityOnAUniqueKeyNeedsNoIndex() throws SQLException {
        assertEquals(List.of(), usageOf("owner", "id", Kind.GROUP, "city", Kind.GROUP).advise(catalog()));
        index("CREATE UNIQUE INDEX pet_name ON pet (name)");
        assertEquals(List.of(), usageOf("pet", "name", Kind.EQUALITY, "birth_date", Kind.ORDER).advise(catalog()));
    }

    @Test
    public void aJoinOnTheTableIsNamedAsOne() throws SQLException {
        var advice = adviceOf(usageOf("pet", "type_id", Kind.JOIN));
        assertTrue(advice.startsWith("no index on pet starts with the column type_id, so the database reads the table "
                + "in full to find the joined rows.\nindex: pet(type_id)"), advice);
        var both = adviceOf(usageOf("pet", "type_id", Kind.JOIN, "name", Kind.EQUALITY));
        assertTrue(both.contains("so the database reads the table in full to find the matching rows"), both);
    }

    @Test
    public void theColumnsTheSelectNamesAreHeldByTheGroupedIndexAndAnOrderOnTheGroupsIsServedByIt()
            throws SQLException {
        var advice = adviceOf(usageOf("owner", "source", Kind.EQUALITY, "city", Kind.GROUP, "city", Kind.ORDER,
                "first_name", Kind.SELECT));
        assertTrue(advice.contains("owner(source, city) finds the matching rows and reads them already grouped and in "
                + "the order the ORDER BY names, without a temporary table or sort\ncovering: with first_name appended "
                + "it reads the index alone if the select reads no other columns"), advice);
    }
}
