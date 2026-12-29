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

import org.jspecify.annotations.Nullable;

/**
 * The advice a statement can carry, each with the anchor of its section on the advice page and its category. The slow
 * statement log prints every piece of advice a slow statement carries. The advice log reports advice on correctness,
 * such as rows returned in no stated order, and on design, such as an entity whose read exceeds the design budget, by
 * default, and advice on performance once the application asks for its category; advice on a deliberate choice, such as
 * a page that reports its total, holds only once the statement is slow, so only the slow statement log reports it, as
 * it reports advice that needs a slow execution as evidence, such as an index the statement lacks, or one the
 * database's check of a foreign key lacks when the statement deletes. The advice on what a transaction repeated is
 * reported when the transaction completes, and the advice on what repeated across the transactions of one unit of
 * work closes the performance log's summary. The page keeps an anchor for as long as Storm emits the advice, so the
 * link in a log line outlives any change to the rest of the documentation.
 *
 * @since 1.16
 */
enum Advice {

    /**
     * A field of a {@code search} or {@code suggest} that no index of its table serves in its match form: no index
     * leads with the bare column a prefix or exact match compares, or no index starts with an expression where the
     * match compares the lowered column. Whether the read matters is the slow execution's to say, so only the slow
     * statement log reports it.
     */
    UNINDEXED_SEARCH("unindexed-search", Category.PERFORMANCE, true,
            "%1$s, so the database reads %2$s in full to match it.\nfix: %3$s."),

    /** A distinct select over a join that repeats its rows. */
    DISTINCT_OVER_JOIN("distinct-over-join", Category.PERFORMANCE, false,
            "the join to %1$s repeats each row once per related row, and DISTINCT removes the copies afterwards.\n"
                    + "fix: semiJoin(%1$s) filters by %1$s without repeating rows, so the query needs no DISTINCT."),

    /**
     * A table none of whose indexes starts with a column the statement filters or sorts it by. Without row counts an
     * index cannot be judged worth its cost in advance, so the advice waits for a slow execution to say it is.
     */
    MISSING_INDEX("missing-index", Category.PERFORMANCE, true,
            "no index on %1$s %2$s, %3$s.\n%4$s."),

    /**
     * A delete from a table that a foreign key references, with no index on the referencing table to serve the check
     * the database makes for every row it deletes. The statement does not name the referencing table, so only the
     * loaded schema shows the cost, and a slow execution that it matters.
     */
    UNINDEXED_FOREIGN_KEY("unindexed-foreign-key", Category.PERFORMANCE, true,
            "every row deleted from %1$s is checked against the foreign key %2$s(%3$s), and no index on %2$s "
                    + "starts with %4$s, so the database reads %2$s in full for each deleted row.\n"
                    + "fix: an index on %2$s(%3$s) serves the check."),

    /**
     * A transaction that held its connection, and from its first write its row locks, while the application did
     * other work. Every statement may be fast, so only the time the connection was held shows it; the locks are
     * claimed for the part of that time that followed the first write. Where the time was spent, before the first
     * statement, between the statements or after the last, decides the remedy.
     */
    IDLE_TRANSACTION("idle-transaction", Category.PERFORMANCE, true,
            "the transaction held its connection for %1$s, %2$s of it idle%3$s%4$s.%5$s\nfix: %6$s."),

    /** The count query behind a page, a deliberate choice of page over slice, so advised only when slow. */
    PAGE_COUNT("page-count", Category.PERFORMANCE, true,
            "page(...) runs a count of every matching row to report the total.\n"
                    + "fix: slice(...) reads the same page without the count, and says whether a next page exists."),

    /**
     * A joined list in a statement that can read more than {@link #JOINED_LIST_ROWS} rows of the projection
     * that holds it. How many it reads is the caller's to know, and joining the lists of a few rows saves a round
     * trip, so only the slow statement log reports it.
     */
    JOINED_LIST("joined-list", Category.PERFORMANCE, true,
            "the statement joins %1$s, so each row it returns repeats the columns of the rows that hold the list, and "
                    + "to join the lists of many rows the database can read the joined table in full.\n"
                    + "fix: if the statement reads many rows, remove joined from the @Projected of %1$s, so each list is read by a "
                    + "statement of its own."),

    /** A limit or offset without an ORDER BY. */
    UNORDERED_LIMIT("unordered-limit", Category.CORRECTNESS, false,
            "the statement takes part of the result without an ORDER BY, so the database picks the rows, which can "
                    + "change between executions, and pages can repeat or skip rows.\n"
                    + "fix: order by a unique key, or by sort fields that end in one."),

    /**
     * A statement outside any transaction of its template while a transaction that an external transaction manager
     * owns holds a connection of the same data source on the thread: the statement runs on a connection of its own,
     * which the application meant to be that transaction's.
     */
    UNJOINED_TRANSACTION("unjoined-transaction", Category.CORRECTNESS, false,
            "the statement ran on a connection of its own while a transaction that the template does not take part "
                    + "in held a connection of the same data source, so it reads outside that transaction and commits "
                    + "on its own, whether the transaction commits or rolls back.\n"
                    + "fix: give the template the transaction integration of the manager that opened the transaction, "
                    + "or run the work in a transaction block of the template."),

    /** An offset of at least {@link #DEEP_OFFSET_ROWS} rows. */
    DEEP_OFFSET("deep-offset", Category.PERFORMANCE, false,
            "the database reads and discards the %d rows the offset skips before it returns any.\n"
                    + "fix: scroll(...) continues from the last row read (keyset pagination), so every page costs "
                    + "what the first one does."),

    /**
     * An {@code IN} list rendered with a placeholder per value in {@link #IN_LIST_LENGTHS} distinct lengths, each a
     * statement of its own to the database, where padding would render them as a few.
     */
    IN_LIST_SHAPES("in-list-shapes", Category.PERFORMANCE, false,
            "the IN list has run with %d or more different lengths, and the database parses, plans and caches each "
                    + "length as a separate statement.\nfix: storm.in_list=padded pads every list the template "
                    + "renders to the next power of two by repeating its last value, which changes no result and keeps "
                    + "the statements to a few."),

    /**
     * References of one type fetched one statement at a time, in one transaction or across the transactions of one
     * unit of work. The facts follow the count: what the statements cost, the transactions they ran in where they
     * spanned several, and the call site of the fetch where it is known.
     */
    REPEATED_FETCH("repeated-fetch", Category.DESIGN, false,
            "%1$d statements each fetched one %2$s through a Ref%3$s.%4$s\nfix: declare the field as %2$s instead of "
                    + "Ref<%2$s>, so every read joins it in\nor: keep the Ref and fetch it in the query that reads the "
                    + "rows, such as select().fetch(...), so one statement reads both."),

    /** An entity whose read exceeds the design budget. */
    ENTITY_BUDGET("entity-budget", Category.DESIGN, false,
            "every read of %1$s joins %2$d tables and selects %3$d columns beyond its own, past the design budget of "
                    + "%5$d joins and %6$d columns.\nfix: %4$s."),

    /** A slow read of an entity whose read is at least half the design budget. */
    WIDE_ENTITY_READ("wide-entity-read", Category.DESIGN, true,
            "every read of %1$s joins %2$d tables and selects %3$d columns beyond its own.\n"
                    + "fix: if the width is what makes the read slow, %4$s."),

    /**
     * The same single-row read repeated, in one transaction or across the transactions of one unit of work. The
     * read is named by the built-in repository call it served where it served one, or as the same SELECT. The
     * time the executions spent and the mean per execution follow the count, the transactions they ran in and the
     * call site follow the rows, each where known, and the remedy fits the read: the list form of the call, a
     * lookup of the rows by key for a read of records, the keys that exist for a read of computed values. Across
     * transactions the remedy fits what each transaction ran: one query per transaction for a loop inside each,
     * and none for a read run about once in each of transactions that also wrote, nor where the transactions are
     * not all identified, which is advised on only where the statement itself is the cost.
     */
    REPEATED_SELECT("repeated-select", Category.PERFORMANCE, false,
            "%1$s of %2$s ran %3$d times%4$s, %5$s%6$s.%7$s."),

    /**
     * The same single-row write repeated without a batch, in one transaction or across the transactions of one unit
     * of work. The remedy fits the write: the overloads that take a list for an insert or a write a repository made
     * for given entities, one statement whose condition covers all of them for a write by condition. The write is
     * named by the built-in repository call it served where it served one, or as the same statement. Where every
     * write ran in a transaction that held nothing else, the advice says that the combined write commits them
     * together, which is what changes. A loop inside each of several transactions is batched per transaction, and
     * a write run about once in each of transactions that held another statement carries no remedy for the loop,
     * as one in transactions that are not all identified.
     */
    REPEATED_WRITE("repeated-write", Category.PERFORMANCE, false,
            "%1$s of %2$s ran %3$d times%4$s, %5$s%6$s.%7$s."),

    /**
     * A write outside any transaction to a type that references a type an earlier write outside any transaction
     * wrote, in one unit of work: each committed on its own, so the first stays when the second fails.
     */
    WRITES_WITHOUT_TRANSACTION("writes-without-transaction", Category.CORRECTNESS, false,
            "the unit of work wrote %1$s and then %2$s, which references %1$s, each committing on its own, so when a "
                    + "later write fails, the earlier ones stay.\nfix: run them in one transaction.");

    /**
     * The executions in one transaction, or across the transactions of one unit of work, from which a repeated
     * statement or fetch carries advice.
     */
    static final int REPEAT_THRESHOLD = 10;

    /**
     * The mean time per execution from which a repeat's advice says the statement itself is the cost: a round trip
     * on a local network takes well under a millisecond, so at ten milliseconds per execution, combining the
     * executions saves little next to what each one costs on its own.
     */
    static final long STATEMENT_COST_NANOS = 10_000_000L;

    /** The rows up to which a statement that reads no more, by its limit or its keys, does not carry {@link #JOINED_LIST}. */
    static final int JOINED_LIST_ROWS = 100;

    /** The offset from which a statement carries {@link #DEEP_OFFSET}. */
    static final int DEEP_OFFSET_ROWS = 1_000;

    /**
     * The distinct lengths of an {@code IN} list from which a statement shape carries {@link #IN_LIST_SHAPES}: enough
     * to show that the length follows the input rather than a fixed set.
     */
    static final int IN_LIST_LENGTHS = 8;

    /** The page that documents every piece of advice, one section per anchor. */
    static final String PAGE = "https://orm.st/docs/advice";

    /** What a piece of advice is about. */
    enum Category {

        /** The statement can return other rows than intended, however fast it runs. */
        CORRECTNESS,

        /** The statement costs more than it needs to as the data grows. */
        PERFORMANCE,

        /** The entity model makes reads cost more than the application needs, a choice of {@code Ref} or entity. */
        DESIGN
    }

    private final String anchor;
    private final Category category;
    private final boolean slowOnly;
    private final String text;
    private final String link;

    Advice(String anchor, Category category, boolean slowOnly, String text) {
        this.anchor = anchor;
        this.category = category;
        this.slowOnly = slowOnly;
        this.text = text;
        this.link = "\nsee: " + PAGE + "#" + anchor;
    }

    /**
     * Returns what the advice is about.
     *
     * @return the category.
     */
    Category category() {
        return category;
    }

    /**
     * Returns whether the advice holds only once the statement is slow, as for a deliberate choice of API, so only the
     * slow statement log reports it.
     *
     * @return {@code true} for advice the advice log never reports.
     */
    boolean slowOnly() {
        return slowOnly;
    }

    /**
     * Returns the advice an advisory, as {@link #format(Object...)} rendered it, gives.
     *
     * @param advisory the advisory a statement carries.
     * @return the advice the advisory links to, or {@code null} if it links to none.
     */
    static @Nullable Advice of(String advisory) {
        for (var advice : values()) {
            if (advisory.endsWith(advice.link)) {
                return advice;
            }
        }
        return null;
    }

    /**
     * Returns the anchor of the advice's section on the advice page.
     *
     * @return the anchor.
     */
    String anchor() {
        return anchor;
    }

    /**
     * Returns the advice as a log line reports it: the text with its arguments, and the link to its section on a
     * line of its own.
     *
     * @param args the arguments the text is formatted with.
     * @return the advice.
     */
    String format(Object... args) {
        return text.formatted(args) + link;
    }

    /**
     * Renders an advisory as the lines a log entry carries: the first after {@code advice:}, each further line of it,
     * which an advisory separates with {@code \n}, one level deeper, so a reader tells the parts of one piece of advice
     * from the next piece.
     *
     * @param advisory the advisory.
     * @return the lines, starting with the line separator that puts them below what precedes them.
     */
    static String lines(String advisory) {
        return System.lineSeparator() + "\tadvice: " + advisory.replace("\n", System.lineSeparator() + "\t\t");
    }
}
