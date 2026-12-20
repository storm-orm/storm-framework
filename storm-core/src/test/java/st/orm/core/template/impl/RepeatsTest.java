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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import st.orm.Data;
import st.orm.Entity;
import st.orm.PK;
import st.orm.core.template.impl.IndexUsage.Kind;
import st.orm.spi.QueryContext.ExecutionKind;
import st.orm.spi.SqlOperation;
import st.orm.spi.StatementOrigin;

/**
 * What a unit of work repeated is counted within bounds: a statement whose repetition carries no advice is not
 * counted, a scope counts at most {@link Repeats#MAX_REPEATS} repeats, and a repeat counts the first
 * {@link Repeats#MAX_PARTS} transactions apart and the rest together, still counting them.
 */
class RepeatsTest {

    record Owner(@PK Integer id) implements Entity<Integer> {}

    @BeforeEach
    void noFloor() {
        AdviceLog.repeatFloor(null);
    }

    @AfterEach
    void restore() {
        AdviceLog.reset();
    }

    private static QueryImpl.QueryContextImpl context(SqlOperation operation, boolean upsert,
                                                      @Nullable Class<? extends Data> type, long shapeId,
                                                      @Nullable RepositoryCall call, boolean upsertTakesGeneratedKey) {
        return new QueryImpl.QueryContextImpl(operation, upsert, type, ExecutionKind.QUERY, "SQL",
                StatementOrigin.DIRECT, shapeId, true, null, true, call, upsertTakesGeneratedKey, null, null,
                null);
    }

    private static QueryImpl.QueryContextImpl context(SqlOperation operation, @Nullable RepositoryCall call,
                                                      @Nullable IndexUsage indexUsage,
                                                      @Nullable DataSource dataSource) {
        return new QueryImpl.QueryContextImpl(operation, false, Owner.class, ExecutionKind.QUERY, "SQL",
                StatementOrigin.DIRECT, 13, true, null, true, call, false, null, indexUsage, dataSource);
    }

    /**
     * Records ten executions of the statement, one in each of ten transactions, each taking the given time; where
     * {@code alongside} is given, each transaction holds another statement of that operation too.
     */
    private static Repeats perTransaction(QueryImpl.QueryContextImpl context, long nanos,
                                          @Nullable SqlOperation alongside) {
        var repeats = new Repeats(true);
        for (int i = 0; i < Advice.REPEAT_THRESHOLD; i++) {
            long start = i * 2 * nanos;
            repeats.observed(i + 1, context.operation(), start, start + nanos);
            repeats.record(context, start, start + nanos, 1, true, true, i + 1, null);
            if (alongside != null) {
                repeats.observed(i + 1, alongside, start + nanos, start + nanos + 1_000_000);
            }
        }
        return repeats;
    }

    /**
     * Records the statement in one transaction per count given, as many times as the count says and one after
     * another, each execution taking the given time; where {@code alongside} is given, each transaction holds
     * another statement of that operation too.
     */
    private static Repeats inEach(QueryImpl.QueryContextImpl context, long nanos, @Nullable SqlOperation alongside,
                                  int... executions) {
        var repeats = new Repeats(true);
        long clock = 0;
        for (int transaction = 1; transaction <= executions.length; transaction++) {
            for (int i = 0; i < executions[transaction - 1]; i++) {
                repeats.observed(transaction, context.operation(), clock, clock + nanos);
                repeats.record(context, clock, clock + nanos, 1, true, true, transaction, null);
                clock += nanos;
            }
            if (alongside != null) {
                repeats.observed(transaction, alongside, clock, clock + 1_000_000);
                clock += 1_000_000;
            }
        }
        return repeats;
    }

    /** The same number of executions in each of the given number of transactions. */
    private static int[] each(int transactions, int executions) {
        return IntStream.generate(() -> executions).limit(transactions).toArray();
    }

    private static Repeats.Repeat record(Repeats repeats, SqlOperation operation, long shapeId, long transactionId) {
        var context = context(operation, false, Owner.class, shapeId, null, false);
        repeats.observed(transactionId, operation, 0, 1_000_000);
        return repeats.record(context, 0, 1_000_000, 1, true, true, transactionId, null);
    }

    @Test
    void aStatementWhoseRepetitionCarriesNoAdviceIsNotCounted() {
        assertNull(Repeats.adviceOn(context(SqlOperation.UNDEFINED, false, Owner.class, 7, null, false)));
        // A MERGE that both updates and inserts: an undefined operation the dialect recognizes as an upsert.
        assertEquals(Advice.REPEATED_WRITE,
                Repeats.adviceOn(context(SqlOperation.UNDEFINED, true, Owner.class, 7, null, false)));
        var repeats = new Repeats(true);
        for (int i = 0; i < 20; i++) {
            assertNull(record(repeats, SqlOperation.UNDEFINED, 7, i + 1));
        }
        assertEquals(List.of(), repeats.advisories(false));
        assertFalse(UnitOfWorkRepeats.candidate(context(SqlOperation.SELECT, false, null, 7, null, false)));
        assertTrue(UnitOfWorkRepeats.candidate(context(SqlOperation.SELECT, false, Owner.class, 7, null, false)));
    }

    @Test
    void aScopeCountsABoundedNumberOfRepeats() {
        var repeats = new Repeats(false);
        for (int shape = 1; shape <= Repeats.MAX_REPEATS; shape++) {
            record(repeats, SqlOperation.SELECT, shape, 1);
        }
        // A further statement is not counted, however often it runs.
        for (int i = 0; i < 20; i++) {
            assertNull(record(repeats, SqlOperation.SELECT, Repeats.MAX_REPEATS + 1, 1));
        }
        assertEquals(List.of(), repeats.advisories(true));
    }

    @Test
    void aRepeatInMoreTransactionsThanAreCountedApartNamesNoRemedyAcrossThem() {
        int transactions = Repeats.MAX_PARTS + 76;
        // What the transactions past the ones counted apart ran is not known, so neither a read once in each, a
        // write once in each nor a loop inside each is given a remedy, which would fit some loops and not others.
        var reads = new Repeats(true);
        var writes = new Repeats(true);
        var loops = new Repeats(true);
        for (int transaction = 1; transaction <= transactions; transaction++) {
            record(reads, SqlOperation.SELECT, 7, transaction);
            record(writes, SqlOperation.INSERT, 8, transaction);
            record(loops, SqlOperation.SELECT, 7, transaction);
            record(loops, SqlOperation.SELECT, 7, transaction);
        }
        assertEquals(List.of(), reads.advisories(false));
        assertEquals(List.of(), writes.advisories(false));
        assertEquals(List.of(), loops.advisories(false));
        // Every execution is still counted, and a statement that is the cost itself is still named as that,
        // without a word on the transactions.
        var costly = new Repeats(true);
        var read = context(SqlOperation.SELECT, false, Owner.class, 7, null, false);
        for (int transaction = 1; transaction <= transactions; transaction++) {
            long start = transaction * Advice.STATEMENT_COST_NANOS;
            costly.observed(transaction, SqlOperation.SELECT, start, start + Advice.STATEMENT_COST_NANOS);
            costly.record(read, start, start + Advice.STATEMENT_COST_NANOS, 1, true, true, transaction, null);
        }
        var advisories = costly.advisories(false);
        assertEquals(1, advisories.size(), advisories.toString());
        assertEquals("the same SELECT of Owner ran " + transactions + " times, " + transactions * 10 + " ms, 10 ms "
                + "each, one row each.\ncost: at 10 ms each the statement itself is the cost, not the round trip, so "
                + "look at the statement.\nsee: https://orm.st/docs/advice#repeated-select",
                advisories.getFirst().text());
    }

    @Test
    void aReadBesideOtherReadsKeepsTheAdviceOfOneQueryForAllOfThem() {
        var repeats = new Repeats(true);
        for (int transaction = 1; transaction <= Advice.REPEAT_THRESHOLD; transaction++) {
            record(repeats, SqlOperation.SELECT, 7, transaction);
            // Another read of the same transaction: a call that opens a transaction to read, run in a loop.
            repeats.observed(transaction, SqlOperation.SELECT, 2_000_000, 3_000_000);
        }
        var text = repeats.advisories(false).getFirst().text();
        assertTrue(text.contains("in 10 transactions.\nfix: one query for all of them, such as findAllById or a "
                + "where with IN, reads the rows in one round trip.\n"), text);
        assertFalse(text.contains("of their own"), text);
    }

    @Test
    void aReadRunOnceInEachOfTransactionsThatHeldMoreIsNoRepeatWhileItIsCheap() {
        var read = context(SqlOperation.SELECT, RepositoryCall.FIND_BY_ID, null, null);
        // Each transaction wrote as well, and may have decided the write on what it read.
        assertEquals(List.of(), perTransaction(read, 1_000_000, SqlOperation.INSERT).advisories(false));
        assertEquals(List.of(), perTransaction(read, 1_000_000, SqlOperation.UNDEFINED).advisories(false));
        // Held alone, nothing in the transactions depends on the read, which one query for all of them replaces.
        var own = perTransaction(read, 1_000_000, null).advisories(false);
        assertEquals(1, own.size(), own.toString());
        assertTrue(own.getFirst().text().contains(", in 10 transactions of their own.\nfix: findAllById over the "
                + "keys reads the rows in one round trip.\n"), own.toString());
    }

    @Test
    void aCostlyReadRunOnceInEachOfTransactionsThatHeldMoreIsTheStatementToLookAt() {
        var read = context(SqlOperation.SELECT, RepositoryCall.FIND_BY_ID, null, null);
        var advisories = perTransaction(read, Advice.STATEMENT_COST_NANOS, SqlOperation.UPDATE).advisories(false);
        assertEquals(1, advisories.size(), advisories.toString());
        var text = advisories.getFirst().text();
        assertTrue(text.contains(", in 10 transactions.\ncost: at 10 ms each the statement itself is the cost, not the "
                + "round trip, and it runs once per transaction, so look at the statement.\nsee: "), text);
        assertFalse(text.contains("fix:"), text);
    }

    @Test
    void oneTransactionThatWroteMakesTheLoopOneOverUnitsOfWork() {
        var read = context(SqlOperation.SELECT, RepositoryCall.FIND_BY_ID, null, null);
        var repeats = inEach(read, 1_000_000, null, each(Advice.REPEAT_THRESHOLD, 1));
        assertTrue(repeats.advisories(false).getFirst().text().contains("transactions of their own"));
        // The same line of code, in a transaction that went on to read something else: still a loop of reads.
        repeats.observed(1, SqlOperation.SELECT, 50_000_000, 51_000_000);
        assertTrue(repeats.advisories(false).getFirst().text().contains(", in 10 transactions.\nfix: findAllById "));
        // And in one that went on to write, as a read that inserts the row it did not find does on some runs.
        repeats.observed(2, SqlOperation.INSERT, 52_000_000, 53_000_000);
        assertEquals(List.of(), repeats.advisories(false));
    }

    @Test
    void transactionsWhoseStatementsWereNotCountedNameNoRemedyAcrossThem() {
        var read = context(SqlOperation.SELECT, RepositoryCall.FIND_BY_ID, null, null);
        var update = context(SqlOperation.UPDATE, false, Owner.class, 14, RepositoryCall.UPDATE, false);
        var repeats = new Repeats(true);
        // The scope counts the statements of its first transactions; the read and the write run in later ones.
        for (int transaction = 1; transaction <= Repeats.MAX_COUNTED_TRANSACTIONS; transaction++) {
            repeats.observed(transaction, SqlOperation.SELECT, 0, 1_000_000);
        }
        for (int i = 1; i <= Advice.REPEAT_THRESHOLD; i++) {
            long transaction = Repeats.MAX_COUNTED_TRANSACTIONS + i;
            repeats.observed(transaction, SqlOperation.SELECT, 0, 1_000_000);
            repeats.record(read, 0, 1_000_000, 1, true, true, transaction, null);
            repeats.observed(transaction, SqlOperation.UPDATE, 2_000_000, 3_000_000);
            repeats.record(update, 2_000_000, 3_000_000, 1, true, true, transaction, null);
        }
        // Whether those transactions act on the read or the write is not known, so neither is given a remedy.
        assertEquals(List.of(), repeats.advisories(false));
    }

    @Test
    void transactionsThatMostlyRunAStatementOnceAreUnitsOfWork() {
        // Sixteen executions in ten transactions: a batch per transaction would leave ten of them.
        int[] executions = {1, 1, 1, 1, 4, 1, 1, 1, 1, 4};
        for (var context : List.of(context(SqlOperation.SELECT, RepositoryCall.FIND_BY_ID, null, null),
                context(SqlOperation.UPDATE, RepositoryCall.UPDATE, null, null))) {
            assertEquals(List.of(), inEach(context, 1_000_000, SqlOperation.INSERT, executions).advisories(false));
            var costly = inEach(context, Advice.STATEMENT_COST_NANOS, SqlOperation.INSERT, executions)
                    .advisories(false);
            assertEquals(1, costly.size(), costly.toString());
            var text = costly.getFirst().text();
            assertTrue(text.contains(" ran 16 times, 160 ms, 10 ms each, one row each, in 10 transactions.\ncost: at "
                    + "10 ms each the statement itself is the cost, not the round trip, and it runs 1 to 4 times per "
                    + "transaction, so look at the statement.\nsee: "), text);
        }
    }

    @Test
    void aReadLoopInsideEachTransactionIsOneQueryPerTransaction() {
        // Sixteen in each of twenty transactions that each write as well: 16 ms per transaction, which no
        // transaction advises on with the floor at its default.
        var exists = context(SqlOperation.SELECT, RepositoryCall.EXISTS_BY_ID, null, null);
        var advisories = inEach(exists, 1_000_000, SqlOperation.INSERT, each(20, 16)).advisories(false);
        assertEquals(1, advisories.size(), advisories.toString());
        assertEquals("existsById of Owner ran 320 times, 320 ms, 1.0 ms each, one row each, in 20 transactions, 16 in "
                + "each.\nfix: findAllById over the keys of each transaction reads the ones that exist in one round "
                + "trip per transaction.\nsee: https://orm.st/docs/advice#repeated-select",
                advisories.getFirst().text());
        // A query of the application's own for records, and one for computed values.
        var records = context(SqlOperation.SELECT, null, null, null);
        var text = inEach(records, 1_000_000, SqlOperation.INSERT, each(20, 16)).advisories(false).getFirst().text();
        assertTrue(text.contains(", in 20 transactions, 16 in each.\nfix: one query for all of them in each "
                + "transaction, such as findAllById or a where with IN, reads the rows in one round trip per "
                + "transaction.\n"), text);
        var computed = new QueryImpl.QueryContextImpl(SqlOperation.SELECT, false, Owner.class, ExecutionKind.QUERY,
                "SQL", StatementOrigin.DIRECT, 13, true, null, false, null, false, null, null, null);
        text = inEach(computed, 1_000_000, SqlOperation.INSERT, each(20, 16)).advisories(false).getFirst().text();
        assertTrue(text.contains("\nfix: one query in each transaction with a where with IN over the values the loop "
                + "varies selects the ones that exist in one round trip per transaction\nor: if the loop uses the "
                + "counts, group that query by the same column.\n"), text);
        // Transactions that held the reads alone ran the loop inside them all the same.
        text = inEach(exists, 1_000_000, null, each(20, 16)).advisories(false).getFirst().text();
        assertTrue(text.contains(", in 20 transactions, 16 in each.\nfix: findAllById over the keys of each "
                + "transaction "), text);
        // Where the transactions did not run as many, the line states the fewest and the most.
        text = inEach(exists, 1_000_000, SqlOperation.INSERT, 2, 2, 2, 2, 3, 2, 2, 2, 2, 3).advisories(false)
                .getFirst().text();
        assertTrue(text.contains(" ran 22 times, 22 ms, 1.0 ms each, one row each, in 10 transactions, 2 to 3 in "
                + "each.\n"), text);
    }

    @Test
    void aLoopInsideOneTransactionAmongManyStatesTheRangeTheTransactionsRan() {
        // Twenty transactions read once and one reads sixty times: no single count describes them.
        var read = context(SqlOperation.SELECT, RepositoryCall.FIND_BY_ID, null, null);
        int[] executions = each(21, 1);
        executions[7] = 60;
        var text = inEach(read, 1_000_000, SqlOperation.INSERT, executions).advisories(false).getFirst().text();
        assertTrue(text.contains(" ran 80 times, 80 ms, 1.0 ms each, one row each, in 21 transactions, 1 to 60 in "
                + "each.\nfix: findAllById over the keys of each transaction reads the rows in one round trip per "
                + "transaction.\n"), text);
    }

    @Test
    void aWriteLoopInsideEachTransactionIsOneBatchPerTransaction() {
        var insert = context(SqlOperation.INSERT, RepositoryCall.INSERT, null, null);
        var text = inEach(insert, 1_000_000, SqlOperation.SELECT, each(20, 16)).advisories(false).getFirst().text();
        assertEquals("insert of Owner ran 320 times, 320 ms, 1.0 ms each, one row each, in 20 transactions, 16 in "
                + "each.\nfix: the overloads that take a list send the rows of each transaction as one batch.\nsee: "
                + "https://orm.st/docs/advice#repeated-write", text);
        // A write by condition has no list form: one statement per transaction covers its writes.
        var delete = context(SqlOperation.DELETE, null, null, null);
        text = inEach(delete, 1_000_000, SqlOperation.SELECT, each(20, 16)).advisories(false).getFirst().text();
        assertTrue(text.contains("\nfix: one statement in each transaction whose condition covers all of them, such "
                + "as a where with IN over what the loop varies, writes them in one round trip per transaction.\n"),
                text);
        // An upsert is read first, and batched per transaction second.
        var upsert = context(SqlOperation.INSERT, true, Owner.class, 11, RepositoryCall.UPSERT, false);
        text = inEach(upsert, 1_000_000, SqlOperation.SELECT, each(20, 16)).advisories(false).getFirst().text();
        assertTrue(text.contains("which skips the needless writes\nor: the overloads that take a list send the rows "
                + "of each transaction as one batch.\n"), text);
    }

    @Test
    void aSpreadWriteLoopInsideEachTransactionIsCollectedPerTransaction() {
        // Two inserts of 1 ms in each of ten transactions, 100 ms apart with nothing in the database between them.
        var insert = context(SqlOperation.INSERT, RepositoryCall.INSERT, null, null);
        var repeats = new Repeats(true);
        for (int i = 0; i < 2 * Advice.REPEAT_THRESHOLD; i++) {
            long start = i * 100_000_000L;
            repeats.observed(i / 2 + 1, SqlOperation.INSERT, start, start + 1_000_000);
            repeats.record(insert, start, start + 1_000_000, 1, true, true, i / 2 + 1, null);
        }
        var text = repeats.advisories(false).getFirst().text();
        assertTrue(text.contains(", in 10 transactions, 2 in each, spread over 1901 ms with work outside the "
                + "database between them.\nfix: collect the rows of each transaction and write them after its loop "
                + "through the overloads that take a list, which sends them as one batch.\n"), text);
    }

    @Test
    void theTimeOtherStatementsSpentBetweenAWritesExecutionsIsNotWorkOutsideTheDatabase() {
        // Ten inserts of 1 ms, 100 ms apart: spread, unless other statements of the scope fill the gaps.
        var insert = context(SqlOperation.INSERT, false, Owner.class, 11, RepositoryCall.INSERT, false);
        var spread = new Repeats(true);
        var filled = new Repeats(true);
        for (int i = 0; i < Advice.REPEAT_THRESHOLD; i++) {
            long start = i * 100_000_000L;
            for (var repeats : List.of(spread, filled)) {
                repeats.observed(i + 1, SqlOperation.INSERT, start, start + 1_000_000);
                repeats.record(insert, start, start + 1_000_000, 1, true, true, i + 1, null);
            }
            // A statement outside any counted transaction, which spent the gap in the database.
            filled.observed(0, SqlOperation.SELECT, start + 1_000_000, start + 100_000_000L);
        }
        var spreadText = spread.advisories(false).getFirst().text();
        assertTrue(spreadText.contains(", in 10 transactions of their own, spread over "), spreadText);
        assertTrue(spreadText.contains(" with work outside the database between them.\nfix: collect the rows"), spreadText);
        var filledText = filled.advisories(false).getFirst().text();
        assertTrue(filledText.contains(", in 10 transactions of their own.\nfix: the overloads"), filledText);
        assertFalse(filledText.contains("outside the database"), filledText);
    }

    @Test
    void aReadIsNeverSaidToBeSpread() {
        var read = context(SqlOperation.SELECT, false, Owner.class, 7, RepositoryCall.FIND_BY_ID, false);
        var repeats = new Repeats(true);
        for (int i = 0; i < Advice.REPEAT_THRESHOLD; i++) {
            long start = i * 100_000_000L;
            repeats.observed(i + 1, SqlOperation.SELECT, start, start + 1_000_000);
            repeats.record(read, start, start + 1_000_000, 1, true, true, i + 1, null);
        }
        var text = repeats.advisories(false).getFirst().text();
        assertTrue(text.startsWith("findById of Owner ran 10 times, "), text);
        assertTrue(text.contains(", in 10 transactions of their own.\nfix: findAllById over the keys reads the rows"), text);
        assertFalse(text.contains("outside the database"), text);
    }

    @Test
    void anUpsertThatDrawsAGeneratedKeyOnUpdateIsSaidToTakeOne() {
        var repeats = new Repeats(false);
        var upsert = context(SqlOperation.INSERT, true, Owner.class, 11, RepositoryCall.UPSERT, true);
        for (int i = 0; i < Advice.REPEAT_THRESHOLD; i++) {
            repeats.observed(1, SqlOperation.INSERT, i * 2_000_000L, i * 2_000_000L + 1_000_000L);
            repeats.record(upsert, i * 2_000_000L, i * 2_000_000L + 1_000_000L, 1, true, true, 1, null);
        }
        var text = repeats.advisories(true).getFirst().text();
        assertTrue(text.startsWith("upsert of Owner ran 10 times, "), text);
        assertTrue(text.contains("skips the needless writes and the generated key each upsert draws even when it "
                + "updates\nor: the overloads that take a list send the rows as one batch."), text);
    }

    @Test
    void aWriteRunOnceInEachOfTransactionsThatHeldMoreIsNoRepeatWhileItIsCheap() {
        var update = context(SqlOperation.UPDATE, RepositoryCall.UPDATE, null, null);
        assertEquals(List.of(), perTransaction(update, 1_000_000, SqlOperation.SELECT).advisories(false));
        // Held alone, the transactions are the loop, which the list form commits together.
        var own = perTransaction(update, 1_000_000, null).advisories(false);
        assertEquals(1, own.size(), own.toString());
        assertTrue(own.getFirst().text().contains("transactions of their own"), own.toString());
    }

    @Test
    void aCostlyWriteRunOnceInEachOfTransactionsThatHeldMoreIsTheStatementToLookAt() {
        var update = context(SqlOperation.UPDATE, RepositoryCall.UPDATE, null, null);
        var advisories = perTransaction(update, Advice.STATEMENT_COST_NANOS, SqlOperation.SELECT).advisories(false);
        assertEquals(1, advisories.size(), advisories.toString());
        var text = advisories.getFirst().text();
        assertTrue(text.contains("\ncost: at 10 ms each the statement itself is the cost, not the round trip, and it runs once per transaction, so look at the statement."),
                text);
        assertFalse(text.contains("as one batch"), text);
    }

    @Test
    void aCostlyRepeatNamesTheIndexItLacksRightAfterIt() throws SQLException {
        DataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:repeats_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE owner (id INTEGER PRIMARY KEY, last_name VARCHAR(50))");
            IndexCatalog.publish(dataSource, IndexCatalog.of(Map.of("", DatabaseSchema.read(connection))));
        }
        var builder = new IndexUsage.Builder();
        builder.add("", "owner", "last_name", Kind.EQUALITY);
        var select = context(SqlOperation.SELECT, null, builder.build(), dataSource);
        var costly = perTransaction(select, Advice.STATEMENT_COST_NANOS, null).advisories(false);
        assertEquals(2, costly.size(), costly.toString());
        assertEquals(Advice.REPEATED_SELECT, costly.get(0).advice());
        assertEquals(Advice.MISSING_INDEX, costly.get(1).advice());
        assertTrue(costly.get(1).text().contains("last_name"), costly.toString());
        // A cheap repeat is its round trips, which no index saves.
        var cheap = perTransaction(select, 1_000_000, null).advisories(false);
        assertEquals(1, cheap.size(), cheap.toString());
    }

    @Test
    void noIntervalsCoverNoTime() {
        assertEquals(0, Repeats.Intervals.union(List.of(new Repeats.Intervals())));
    }
}
