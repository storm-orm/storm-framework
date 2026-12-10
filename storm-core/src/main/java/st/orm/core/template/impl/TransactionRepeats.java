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

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import st.orm.spi.QueryContext;

/**
 * What a transaction repeated, counted from every statement as it closes, on which the advice log advises when the
 * transaction completes.
 *
 * <p>A {@link TransactionRecord} keeps one while the advice log reports what a transaction repeats, which is
 * development, and tells it of each statement as the statement closes. A repeat is keyed by its shape and the call
 * site it ran from, so every statement is walked for its call site, which the record holds for whoever names the
 * statement after it.</p>
 *
 * <p>Not thread-safe: a transaction's connection serves one caller at a time.</p>
 *
 * @since 1.16
 */
final class TransactionRepeats {

    /**
     * The repeats transactions advised on, by transaction identity and repeat key, so a performance log summary
     * leaves those executions to the transaction. Holds the transactions that advised on something, which are few;
     * at most {@link AdviceLog#MAX_REPORTED} of them, after which it starts over.
     */
    private static final ConcurrentHashMap<Long, Set<Repeats.ShapeAtSite>> ADVISED = new ConcurrentHashMap<>();

    private final Repeats repeats = new Repeats(false);

    /**
     * Records a statement that has closed, keyed by its shape and the call site it ran from, walked while the
     * caller is on the stack. The execution that makes a statement a repeat is where whether the application accepts
     * the advice is decided, once per repeat, with both the statement's call path and the method running the
     * transaction on the stack: the same walk reads what the call site accepts.
     *
     * @param record the record of the transaction, which walks the call site of the statement.
     * @param context the execution.
     * @param startNanos when the statement was prepared.
     * @param executedNanos when it returned from the database.
     * @param rows the rows it produced or affected.
     * @param exactRows whether that count is exact.
     */
    void statementClosed(TransactionRecord record,
                         QueryContext context,
                         long startNanos,
                         long executedNanos,
                         long rows,
                         boolean exactRows) {
        repeats.observed(record.id(), context.operation(), startNanos, executedNanos);
        var captured = record.captured(context);
        if (UnitOfWorkRepeats.candidate(context)) {
            var repeat = repeats.record(context, startNanos, executedNanos, rows, exactRows, true, record.id(),
                    captured.site());
            if (repeat != null && (!AdviceLog.reports(repeat.advice) || AdviceAcceptance.accepts(
                    captured.flags() | AdviceAcceptance.accepted(repeat.type), repeat.advice))) {
                repeat.accepted = true;
            }
        }
    }

    /**
     * Returns the advice on what the transaction repeated, heaviest first, and remembers the repeats advised on,
     * so a performance log summary that covers the transaction leaves their executions to it.
     *
     * @param record the record of the transaction.
     * @return the advisories.
     */
    List<Repeats.Advisory> advisories(TransactionRecord record) {
        var advisories = repeats.advisories(true);
        if (!advisories.isEmpty()) {
            if (ADVISED.size() >= AdviceLog.MAX_REPORTED) {
                ADVISED.clear();
            }
            Set<Repeats.ShapeAtSite> keys = new HashSet<>();
            for (var advisory : advisories) {
                keys.add(advisory.key());
            }
            ADVISED.put(record.id(), keys);
        }
        return advisories;
    }

    /**
     * Returns whether the transaction advised on the repeat, which makes the repeat's executions in it the
     * transaction's rather than a unit of work's. A summary that records no call sites asks by shape alone, which
     * the transaction's advice at any call site answers.
     *
     * @param transactionId the identity of the transaction.
     * @param key the key of the repeat.
     * @return {@code true} if the transaction advised on it when it completed.
     */
    static boolean advised(long transactionId, Repeats.ShapeAtSite key) {
        var keys = ADVISED.get(transactionId);
        if (keys == null) {
            return false;
        }
        if (key.callSite() != null) {
            return keys.contains(key);
        }
        for (var advised : keys) {
            if (key.matches(advised)) {
                return true;
            }
        }
        return false;
    }

    /** Forgets which transactions advised on what. */
    static void reset() {
        ADVISED.clear();
    }
}
