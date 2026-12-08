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

import static st.orm.core.template.impl.SlowStatementLog.millis;

import java.util.ArrayList;
import org.jspecify.annotations.Nullable;
import st.orm.spi.QueryContext;
import st.orm.spi.SqlOperation;

/**
 * Where a transaction held its connection while the application did other work: before its first statement, between
 * its statements and after its last, with the statements at those edges and around the longest gap, and the advice
 * that follows from where the time went.
 *
 * <p>A {@link TransactionRecord} keeps one while the slow statement log watches transactions, and tells it of each
 * statement as the statement closes. The record knows when its statements ran; what that says about the idle time,
 * and which statement is worth naming at its line of code, is decided here.</p>
 *
 * <p>A line of code costs a walk of the stack, which is taken while the statement's caller is on it, before the
 * transaction is known to be worth reporting. A statement is therefore walked only where the advice would name it,
 * the first statement and the one that ends a gap longer than every gap before it, and only where the time the
 * application spent before it pays for the walk, {@link #WALK_BUDGET_NANOS}. A call site the record holds for
 * another reader, as the repeats ask for one per statement in development, is kept wherever the advice names the
 * statement.</p>
 *
 * <p>The fields are plain, as the record's are: a transaction's connection serves one caller at a time.</p>
 *
 * @since 1.16
 */
final class TransactionIdleTime {

    /**
     * The time the application spent before a statement from which the statement is walked for its line of code: a
     * walk costs a few microseconds, less than a hundredth of the time already spent.
     */
    static final long WALK_BUDGET_NANOS = 1_000_000L;

    /**
     * The shortest gap between statements counted as the application's work rather than reading the results. No
     * shorter than {@link #WALK_BUDGET_NANOS}, so a gap that is counted, the longest among them, pays for the walk
     * that names the statement it ended at.
     */
    static final long GAP_FLOOR_NANOS = WALK_BUDGET_NANOS;

    /** When the first statement was prepared, or zero before it. */
    private long firstStartNanos;
    /** The statement that closed first, which ended the time before the first statement. */
    private @Nullable QueryContext firstStatement;
    /** The call site of {@link #firstStatement} where it was walked. */
    private @Nullable String firstStatementSite;
    /** The statement that closed last, which precedes the next gap. */
    private @Nullable QueryContext previous;
    /** The call site of {@link #previous} where it was walked. */
    private @Nullable String previousSite;
    /** The time between the statements, from one closing to the next being prepared. */
    private long betweenNanos;
    /** The gaps between the statements of at least {@link #GAP_FLOOR_NANOS}. */
    private int gaps;
    private long longestGapNanos;
    private @Nullable QueryContext longestGapBefore;
    private @Nullable String longestGapBeforeSite;
    private @Nullable QueryContext longestGapAfter;
    private @Nullable String longestGapSite;

    /**
     * Credits the idle time with a statement that has closed. The first statement ended the time before it, and is
     * walked for its line of code where that time reached {@link #WALK_BUDGET_NANOS}. Any other statement ended the
     * gap since the latest statement before it closed, which a statement prepared while another was open, such as
     * one run while a stream is read, does not leave: a gap of at least {@link #GAP_FLOOR_NANOS} is counted, and the
     * longest so far keeps the statements around it, the one that ended it walked for its line of code. The latest
     * statement to close is kept as the one the next gap, or the time after the last statement, follows, with its
     * call site where the record holds it: which statement is the last is known only once the transaction
     * completes, and walking every statement for that would cost a walk per statement.
     *
     * @param record the record of the transaction, which holds the call site of the statement where it was walked
     *               and walks it where it is asked to.
     * @param context the execution.
     * @param startNanos when the statement was prepared.
     * @param endNanos when it closed.
     * @param previousEndNanos when the latest of the statements before it closed, or zero for the first statement.
     */
    void statementClosed(TransactionRecord record,
                         QueryContext context,
                         long startNanos,
                         long endNanos,
                         long previousEndNanos) {
        if (previousEndNanos == 0) {
            firstStartNanos = startNanos;
            firstStatement = context;
            firstStatementSite = startNanos - record.takenNanos() >= WALK_BUDGET_NANOS
                    ? record.site(context)
                    : record.knownSite();
        } else if (startNanos > previousEndNanos) {
            long gap = startNanos - previousEndNanos;
            betweenNanos += gap;
            if (gap >= GAP_FLOOR_NANOS) {
                gaps++;
                if (gap > longestGapNanos) {
                    longestGapNanos = gap;
                    longestGapBefore = previous;
                    longestGapBeforeSite = previousSite;
                    longestGapAfter = context;
                    longestGapSite = record.site(context);
                }
            }
        }
        if (endNanos > previousEndNanos) {
            previous = context;
            previousSite = record.knownSite();
        }
    }

    /**
     * Where a transaction held its connection while the application did other work: before its first statement,
     * between its statements, and after its last until the connection was returned; the statements at the edges,
     * the first and the last; and of the gaps between the statements, how many took at least
     * {@link #GAP_FLOOR_NANOS}, and the longest, with the statements around it and the call site of the one that
     * ended it.
     *
     * @param statements the statements the transaction ran.
     * @param beforeNanos the time before the first statement.
     * @param betweenNanos the time between the statements.
     * @param afterNanos the time after the last statement.
     * @param gaps the gaps between the statements of at least {@link #GAP_FLOOR_NANOS}.
     * @param longestNanos the longest gap between the statements.
     * @param longestBefore the statement before the longest gap, or {@code null} without one.
     * @param longestBeforeSite the call site of the statement before the longest gap, or {@code null} where not
     *                          walked.
     * @param longestAfter the statement after the longest gap, or {@code null} without one.
     * @param longestSite the call site of the statement after the longest gap, or {@code null} where not walked.
     * @param first the first statement, which ended the time before it, or {@code null} without one.
     * @param firstSite the call site of the first statement, or {@code null} where not walked.
     * @param last the last statement, which the time after it followed, or {@code null} without one.
     * @param lastSite the call site of the last statement, or {@code null} where not walked.
     */
    record Gaps(int statements,
                long beforeNanos,
                long betweenNanos,
                long afterNanos,
                int gaps,
                long longestNanos,
                @Nullable QueryContext longestBefore,
                @Nullable String longestBeforeSite,
                @Nullable QueryContext longestAfter,
                @Nullable String longestSite,
                @Nullable QueryContext first,
                @Nullable String firstSite,
                @Nullable QueryContext last,
                @Nullable String lastSite) {

        /** No gaps: the idle time of a transaction known only by its total. */
        static final Gaps NONE = new Gaps(0, 0, 0, 0, 0, 0, null, null, null, null, null, null, null, null);
    }

    /**
     * Returns where the transaction held its connection idle, up to the given moment.
     *
     * @param record the record of the transaction.
     * @param now the moment the connection is returned.
     * @return the gaps.
     */
    Gaps gaps(TransactionRecord record, long now) {
        if (record.lastEndNanos() == 0) {
            return new Gaps(record.statements(), Math.max(0, now - record.takenNanos()), 0, 0, 0, 0, null, null,
                    null, null, null, null, null, null);
        }
        return new Gaps(record.statements(), Math.max(0, firstStartNanos - record.takenNanos()), betweenNanos,
                Math.max(0, now - record.lastEndNanos()), gaps, longestGapNanos, longestGapBefore,
                longestGapBeforeSite, longestGapAfter, longestGapSite, firstStatement, firstStatementSite, previous,
                previousSite);
    }

    /**
     * Returns whether a transaction's idle time is worth acting on: at least {@link #IDLE_SHARE_PERCENT} percent of
     * the time it held its connection, or row locks held for at least {@link #LOCKED_IDLE_NANOS} of it, which other
     * transactions pay for however small the share.
     */
    static boolean worthActingOn(long heldNanos, long idleNanos, long lockedIdleNanos) {
        return idleNanos * 100 >= heldNanos * IDLE_SHARE_PERCENT || lockedIdleNanos >= LOCKED_IDLE_NANOS;
    }

    /** The share of the hold, in percent, from which idle time is worth acting on. */
    static final long IDLE_SHARE_PERCENT = 25;

    /** The time row locks are held while idle from which idle time is worth acting on, whatever its share. */
    static final long LOCKED_IDLE_NANOS = 1_000_000_000L;

    /**
     * Renders the idle advice of a transaction, one fact per line: how long it held its connection and how much of
     * that was idle, where, with the row locks held through it; the statement that ended the time before the first
     * or began the time after the last, the longest gap between the statements and how many there were; and the
     * remedy that fits where the time went. Each statement named is named at its call site where it was walked, so
     * the reader has a line of code whatever the header names. Time at the edges, before the first statement or
     * after the last, is work that can move out of the transaction; time between the statements is work the reads
     * feed and the writes may depend on, which moves out only by splitting the transaction. A transaction that only
     * reads is split by reading inside it and computing after it returns; reading without it is offered only where
     * the statements are far enough apart, {@link #BORROW_WORTH_NANOS} on average, for a connection borrowed per
     * statement to cost less than the one held between them.
     */
    static String advisory(long heldNanos,
                           long idleNanos,
                           long lockedIdleNanos,
                           boolean wrote,
                           Gaps gaps) {
        String remedy;
        if (gaps.betweenNanos() <= gaps.beforeNanos() + gaps.afterNanos()) {
            remedy = edgeRemedy(gaps);
        } else if (wrote) {
            remedy = "if the writes need not see this transaction's reads, do the reads and the work between them "
                    + "first, then write in a short transaction of its own";
        } else if (gaps.betweenNanos() / Math.max(1, gaps.statements() - 1) >= BORROW_WORTH_NANOS) {
            remedy = "read what the work needs inside the transaction and do the work after it returns; if the "
                    + "reads need not see one consistent state of the database, read without a transaction, which "
                    + "holds a connection only while each statement runs";
        } else {
            remedy = "read what the work needs inside the transaction and do the work after it returns";
        }
        long floor = Math.max(GAP_FLOOR_NANOS,
                (gaps.beforeNanos() + gaps.betweenNanos() + gaps.afterNanos()) / PART_SHARE);
        boolean before = gaps.beforeNanos() >= floor;
        boolean between = gaps.betweenNanos() >= floor;
        boolean after = gaps.afterNanos() >= floor;
        int parts = (before ? 1 : 0) + (between ? 1 : 0) + (after ? 1 : 0);
        String where = "";
        var lines = new StringBuilder();
        if (parts == 1) {
            where = before ? " before its first statement" : after ? " after its last statement" : " between statements";
        } else if (parts > 1) {
            var named = new ArrayList<String>(3);
            if (before) {
                named.add(millis(gaps.beforeNanos()) + " before its first statement");
            }
            if (between) {
                named.add(millis(gaps.betweenNanos()) + " between statements");
            }
            if (after) {
                named.add(millis(gaps.afterNanos()) + " after its last statement");
            }
            lines.append("\nidle: ").append(String.join("; ", named));
        }
        if (before && gaps.first() != null) {
            lines.append("\nfirst statement: ").append(end(gaps.first(), gaps.firstSite()));
        }
        if (between) {
            String longest = longestGap(gaps);
            if (!longest.isEmpty()) {
                lines.append("\n").append(longest);
            }
        }
        if (after && gaps.last() != null) {
            lines.append("\nlast statement: ").append(end(gaps.last(), gaps.lastSite()));
        }
        return Advice.IDLE_TRANSACTION.format(millis(heldNanos), millis(idleNanos), where,
                wrote ? ", with its row locks held for " + millis(lockedIdleNanos) + " of that" : "", lines, remedy);
    }

    /**
     * The remedy for time at the edges, which names the line the work sits beyond: the work after the last
     * statement can follow the commit, the work before the first can precede the transaction, whichever edge holds
     * more of the time. Without the statement at that edge, as for a transaction that ran none, the move is named
     * alone.
     */
    private static String edgeRemedy(Gaps gaps) {
        if (gaps.afterNanos() >= gaps.beforeNanos() && gaps.last() != null) {
            return "the work after " + where(gaps.last(), gaps.lastSite())
                    + " can run after the commit; an onCommit callback runs it there";
        }
        if (gaps.beforeNanos() > gaps.afterNanos() && gaps.first() != null) {
            return "the work before " + where(gaps.first(), gaps.firstSite()) + " can run before the transaction";
        }
        return "move that work before the transaction or after it commits";
    }

    /** Names the line a statement ran from where its call site was walked, otherwise the statement. */
    private static String where(QueryContext context, @Nullable String site) {
        if (site == null) {
            return statement(context);
        }
        int arrow = site.indexOf(" -> ");
        return arrow < 0 ? site : site.substring(0, arrow);
    }

    /**
     * The mean time between a read-only transaction's statements from which reading without the transaction is
     * advised: a connection borrowed from the pool per statement can cost a validation query and a reset of its
     * settings, each a round trip, which a gap this long outweighs many times.
     */
    static final long BORROW_WORTH_NANOS = 10_000_000L;

    /** The part of a transaction's idle time, one in this many, below which a part is not named. */
    private static final long PART_SHARE = 10;

    /**
     * Describes the longest gap between the statements and how many reached the floor: one gap is one step to look
     * at, many are a loop whose work adds up, and none, time spread over gaps too short to count, which is the work
     * of reading the results. The gap is named from the statement before it, where the work began, to the one that
     * ended it, so the reader has the range of code the work ran in.
     */
    private static String longestGap(Gaps gaps) {
        String floor = millis(GAP_FLOOR_NANOS);
        if (gaps.gaps() == 0) {
            return "idle gaps: all under " + floor;
        }
        if (gaps.longestBefore() == null || gaps.longestAfter() == null) {
            return "";
        }
        String before = end(gaps.longestBefore(), gaps.longestBeforeSite());
        String after = end(gaps.longestAfter(), gaps.longestSite());
        String range = "after " + before + ", before "
                + (after.equals(before) ? "the next run of the same statement" : after);
        if (gaps.gaps() == 1) {
            return "longest idle: " + millis(gaps.longestNanos()) + ", " + range + ", the only gap of " + floor
                    + " or more";
        }
        return "longest idle: " + millis(gaps.longestNanos()) + ", " + range + "; " + gaps.gaps() + " gaps of "
                + floor + " or more in all";
    }

    /**
     * Names one end of a gap, or a statement at the edge of the transaction: its call site where it names the
     * repository method, which names the entity too; otherwise the statement, at its call site where it was walked.
     */
    private static String end(QueryContext context, @Nullable String site) {
        if (site != null && site.contains(" -> ")) {
            return site;
        }
        return statement(context) + (site != null ? " at " + site : "");
    }

    /** Names a statement around a gap: the SELECT of Slot, or the SELECT where it reads no entity. */
    private static String statement(QueryContext context) {
        String operation = context.operation() == SqlOperation.UNDEFINED ? "statement" : context.operation().name();
        return context.dataType()
                .map(type -> "the %s of %s".formatted(operation, type.getSimpleName()))
                .orElseGet(() -> "the " + operation);
    }
}
