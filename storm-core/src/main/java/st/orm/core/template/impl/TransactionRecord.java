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

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import st.orm.TransactionPropagation;
import st.orm.core.template.impl.CallSiteCapture.Captured;
import st.orm.core.template.impl.TransactionIdleTime.Gaps;
import st.orm.spi.QueryContext;
import st.orm.spi.SqlOperation;

/**
 * What a transaction did on its connection, from the moment it took it to the moment it returned it: how many
 * statements it ran, the time they spent on the connection, and from its first write the time its row locks were
 * held.
 *
 * <p>The record keeps what happened and leaves what it means to its two readers, each present only while its log
 * asks for it: {@link TransactionIdleTime}, with which the slow statement log measures the time the connection was
 * held while the application did other work, and {@link TransactionRepeats}, on which the advice log advises when
 * the transaction completes. Either may name a statement at its line of code, which costs a walk of the stack while
 * the statement's caller is on it. The record walks the call site of a statement where a reader asks for it, at most
 * once per statement; whether a statement is worth that walk is the reader's to decide.</p>
 *
 * <p>A transaction context takes one when its transaction starts using a connection, credits it with each statement
 * as the statement closes, and releases it when the connection goes back to the pool. Nothing is taken while the
 * slow statement log does not watch transactions and the advice log reports no advice on what a transaction repeats,
 * so a transaction then costs one volatile read. The repeats are recorded only while the advice log reports them,
 * which is development.</p>
 *
 * <p>The fields are plain: a transaction's connection serves one caller at a time, and a transaction that moves
 * between threads does so with the ordering its own machinery gives.</p>
 *
 * @since 1.16
 */
public final class TransactionRecord {

    private static final AtomicLong IDS = new AtomicLong();

    /**
     * The identity, taken from {@link #IDS} on first request: only a performance log scope and the advice log ask for
     * it, so a transaction that neither observes leaves the shared counter alone.
     */
    private long id;
    private final long takenNanos = System.nanoTime();
    private final boolean fromFirstStatement;
    /** The scope that began the transaction, which read its call site where its block was entered, or {@code null}. */
    private final @Nullable TransactionScope began;
    /** Where the connection was held idle, while the slow statement log watches transactions. */
    private final @Nullable TransactionIdleTime idleTime;
    /** What the transaction repeated, while the advice log reports it. */
    private final @Nullable TransactionRepeats repeats;
    private long busyNanos;
    private int statements;
    /** When the first write started, or zero while the transaction has not written. */
    private long firstWriteNanos;
    /** The time the statements spent on the connection from the first write on. */
    private long busyFromFirstWriteNanos;
    /** When the latest of the statements so far closed, or zero before the first. */
    private long lastEndNanos;
    /** The call site of the statement being credited, once a reader asked for it. */
    private @Nullable String site;

    private TransactionRecord(boolean fromFirstStatement, boolean watchIdleTime, boolean recordRepeats) {
        this.fromFirstStatement = fromFirstStatement;
        // Read from the scope, which walked it where the block was entered; no walk of its own.
        this.began = began(TransactionScope.current());
        this.idleTime = watchIdleTime ? new TransactionIdleTime() : null;
        this.repeats = recordRepeats ? new TransactionRepeats() : null;
    }

    /**
     * Returns the scope that began the transaction the scope runs in: the outermost of the scopes the current one
     * joined, since a joined block is part of the transaction it joined, which is where the repeats are counted too.
     */
    private static @Nullable TransactionScope began(@Nullable TransactionScope scope) {
        if (scope == null) {
            return null;
        }
        var parent = scope.parent();
        while (parent != null && joins(scope.options().propagation())) {
            scope = parent;
            parent = scope.parent();
        }
        return scope;
    }

    /** Returns whether a block with the propagation joins the transaction around it rather than opening its own. */
    private static boolean joins(TransactionPropagation propagation) {
        return switch (propagation) {
            case REQUIRED, SUPPORTS, MANDATORY, NESTED -> true;
            case REQUIRES_NEW, NOT_SUPPORTED, NEVER -> false;
        };
    }

    /**
     * Returns whether transactions are recorded: while the slow statement log watches them, or the advice log
     * reports what a transaction repeats.
     *
     * @return {@code true} if a transaction that starts now is recorded.
     */
    static boolean records() {
        return SlowStatementLog.watchesTransactions() || AdviceLog.recordsRepeats();
    }

    /**
     * Takes the record of a transaction that starts using its connection now, or returns {@code null} while
     * transactions are not recorded.
     *
     * @param fromFirstStatement whether the hold is measured from the transaction's first statement rather than from
     *                           the moment it took its connection, as for a transaction another manager opened.
     * @return the record, or {@code null}.
     */
    public static @Nullable TransactionRecord take(boolean fromFirstStatement) {
        boolean watchIdleTime = SlowStatementLog.watchesTransactions();
        boolean recordRepeats = AdviceLog.recordsRepeats();
        return watchIdleTime || recordRepeats
                ? new TransactionRecord(fromFirstStatement, watchIdleTime, recordRepeats)
                : null;
    }

    /**
     * Returns the identity of the transaction: a number no other transaction of the application has.
     *
     * @return the identity.
     */
    public long id() {
        // A transaction's connection serves one caller at a time, so the identity is taken once.
        if (id == 0) {
            id = IDS.incrementAndGet();
        }
        return id;
    }

    /**
     * Credits the record with a statement that has closed: the time from its preparation to its close, which covers
     * its execution and the reading of its rows, and tells the readers of it. The time on the connection is the union
     * of the statements' intervals: a statement run while another was open, such as one run while a stream is read,
     * adds only the part past the latest close so far.
     *
     * @param context the execution.
     * @param startNanos when the statement was prepared.
     * @param executedNanos when it returned from the database.
     * @param endNanos when it closed.
     * @param rows the rows it produced or affected.
     * @param exactRows whether that count is exact.
     */
    void statementClosed(QueryContext context,
                         long startNanos,
                         long executedNanos,
                         long endNanos,
                         long rows,
                         boolean exactRows) {
        statements++;
        long previousEndNanos = lastEndNanos;
        // A SELECT reads; anything else, a call to a procedure included, may have written and taken locks.
        if (context.operation() != SqlOperation.SELECT && firstWriteNanos == 0) {
            firstWriteNanos = startNanos;
        }
        if (endNanos > previousEndNanos) {
            busyNanos += endNanos - Math.max(startNanos, previousEndNanos);
            if (firstWriteNanos != 0) {
                busyFromFirstWriteNanos += endNanos
                        - Math.max(Math.max(startNanos, firstWriteNanos), previousEndNanos);
            }
            lastEndNanos = endNanos;
        }
        site = null;
        // The repeats walk every statement, so they are told first: the idle time then names the statement at the
        // call site the record already holds.
        if (repeats != null) {
            repeats.statementClosed(this, context, startNanos, executedNanos, rows, exactRows);
        }
        if (idleTime != null) {
            idleTime.statementClosed(this, context, startNanos, endNanos, previousEndNanos);
        }
    }

    /**
     * Returns the call site of the statement being credited, walked now, while its caller is on the stack, unless a
     * reader asked for it before.
     *
     * @param context the execution being credited.
     * @return the call site, or {@code null} when none is found.
     */
    @Nullable String site(QueryContext context) {
        if (site == null) {
            site = CallSiteCapture.callSite(context);
        }
        return site;
    }

    /**
     * Returns the call site of the statement being credited as {@link #site(QueryContext)} does, with what the
     * frames the walk read flag, such as the advice they accept.
     *
     * @param context the execution being credited.
     * @return the call site, and the flags of the frames read.
     */
    Captured captured(QueryContext context) {
        var captured = CallSiteCapture.callSite(context, AdviceAcceptance::accepted);
        site = captured.site();
        return captured;
    }

    /**
     * Returns the call site of the statement being credited where a reader asked for it, without a walk.
     *
     * @return the call site, or {@code null} where the statement was not walked.
     */
    @Nullable String knownSite() {
        return site;
    }

    /**
     * Returns where the transaction held its connection idle, up to the given moment; the idle time known only by
     * its total for a transaction taken while the slow statement log did not watch transactions.
     *
     * @param now the moment the connection is returned.
     * @return the gaps.
     */
    Gaps gaps(long now) {
        return idleTime == null ? Gaps.NONE : idleTime.gaps(this, now);
    }

    /**
     * Releases the record, now that the connection goes back to the pool: the advice log reports what the
     * transaction repeated, and the slow statement log reports the transaction when it held the connection idle for
     * longer than its threshold.
     */
    public void released() {
        SlowStatementLog.transactionCompleted(this, System.nanoTime());
    }

    long takenNanos() {
        return takenNanos;
    }

    long busyNanos() {
        return busyNanos;
    }

    /** Returns when the latest of the statements so far closed, or zero before the first. */
    long lastEndNanos() {
        return lastEndNanos;
    }

    int statements() {
        return statements;
    }

    boolean wrote() {
        return firstWriteNanos != 0;
    }

    /**
     * Returns the time the connection was held while the application did other work from the first write on, when
     * the row locks of the writes were held with it: the time from the first write to now, less what the statements
     * spent on the connection in it. Zero for a transaction that has not written.
     *
     * @param now the moment the connection is returned.
     * @return the idle time from the first write on.
     */
    long lockedIdleNanos(long now) {
        if (firstWriteNanos == 0) {
            return 0;
        }
        // A hold measured from the first statement started after that statement was prepared, so the time from the
        // first write is capped at the idle time of the whole hold.
        long idleNanos = now - takenNanos - busyNanos;
        return Math.max(0, Math.min(idleNanos, now - firstWriteNanos - busyFromFirstWriteNanos));
    }

    boolean fromFirstStatement() {
        return fromFirstStatement;
    }

    /**
     * Returns the call site that began the transaction, walked where its block was entered while the advice log
     * reports what a transaction repeats or, for a suspending block, while the slow statement log watches
     * transactions; {@code null} when it was not walked: for a transaction another manager opened, or a blocking
     * one in production, which completes with the method running it on the stack.
     *
     * @return the call site, or {@code null}.
     */
    @Nullable String beganAt() {
        return began == null ? null : began.beganAt();
    }

    /**
     * Returns whether the application accepts the idle-transaction advice on this transaction, at the call site the
     * transaction is reported under: the method that runs it, its class or a repository method it runs through. A
     * suspending block read it where the block was entered, since it completes where none of its caller is on the
     * stack; a blocking transaction completes with the method running it on the stack, which is read now.
     *
     * @return {@code true} if the advice is accepted.
     */
    boolean acceptsIdle() {
        long accepted = began != null && began.suspendMode() ? began.accepted()
                : CallSiteCapture.captureCallSite(AdviceAcceptance::accepted).flags();
        return AdviceAcceptance.accepts(accepted, Advice.IDLE_TRANSACTION);
    }

    /**
     * Returns the advice on what the transaction repeated, heaviest first.
     *
     * @return the advisories; empty while repeats are not recorded.
     */
    List<Repeats.Advisory> advisories() {
        return repeats == null ? List.of() : repeats.advisories(this);
    }
}
