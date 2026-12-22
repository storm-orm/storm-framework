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

import static java.util.Objects.requireNonNull;

import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import st.orm.PersistenceException;
import st.orm.TransactionOptions;
import st.orm.TransactionPropagation;
import st.orm.TransactionTimedOutException;
import st.orm.UnexpectedRollbackException;
import st.orm.core.spi.ExternalTransactionProvider;
import st.orm.core.spi.TransactionContext;
import st.orm.core.spi.TransactionTemplate.TransactionHandle;
import st.orm.core.spi.TransactionTemplateProvider;
import st.orm.core.template.impl.CallSiteCapture.Captured;
import st.orm.spi.QueryObserver;

/**
 * A pending transaction scope that binds to the first ORM template that executes inside it.
 *
 * <p>A scope is opened by the transaction API before the transactional block runs, carrying only the requested
 * transaction options. No transaction subsystem is selected at that point. The scope is <em>materialized</em> by the
 * first template that acquires a connection inside the block: that template's
 * {@link TransactionTemplateProvider} opens the actual transaction with the scope's options. Subsequent executions
 * by templates configured with the <em>same provider instance</em> join the materialized transaction; executions by
 * templates configured with a different provider fail fast, since a single commit cannot span two transaction
 * subsystems.</p>
 *
 * <p>Scopes nest: a scope opened while another scope is active joins or suspends the outer transaction according to
 * its propagation, evaluated by the owning provider at materialization time. A scope that is never materialized
 * completes as a no-op, propagating a buffered rollback-only mark to its parent when its propagation joins the outer
 * transaction.</p>
 *
 * <p>The current scope is tracked per thread via {@link #holder()}; coroutine or executor integrations propagate it
 * across threads by installing the scope in the holder for the duration of a task.</p>
 *
 * @see TransactionTemplateProvider
 * @see TransactionTemplate
 * @since 1.13
 */
public final class TransactionScope {

    private static final ThreadLocal<TransactionScope> CURRENT = new ThreadLocal<>();

    private static final java.util.logging.Logger OBSERVER_LOGGER =
            java.util.logging.Logger.getLogger("st.orm.transaction");

    /**
     * Returns the thread local that holds the current transaction scope.
     *
     * <p>Intended for integrations that propagate the scope across threads, such as coroutine context elements.
     * Application code should not modify the holder directly.</p>
     *
     * @return the thread local holding the current transaction scope.
     */
    public static ThreadLocal<TransactionScope> holder() {
        return CURRENT;
    }

    /**
     * Returns the transaction scope that is active on the current thread, if any.
     *
     * @return the current transaction scope, or {@code null} when no scope is active.
     */
    public static @Nullable TransactionScope current() {
        return CURRENT.get();
    }

    /**
     * Opens a new transaction scope on the current thread.
     *
     * <p>The new scope's parent is the scope currently active on this thread. The scope is installed as the current
     * scope; callers must invoke {@link #close()} on the same thread when the transactional block completes.</p>
     *
     * @param options the requested transaction options.
     * @param suspendMode whether the transaction is created to be used in suspend mode.
     * @return the newly opened scope.
     */
    public static TransactionScope open(TransactionOptions options, boolean suspendMode) {
        var scope = new TransactionScope(options, suspendMode, CURRENT.get(), null);
        CURRENT.set(scope);
        return scope;
    }

    /**
     * Creates a new transaction scope without installing it on the current thread.
     *
     * <p>Intended for integrations that manage scope propagation themselves, such as coroutine context elements.
     * {@link #close()} must not be called on scopes created through this method.</p>
     *
     * @param options the requested transaction options.
     * @param suspendMode whether the transaction is created to be used in suspend mode.
     * @param parent the parent scope, or {@code null} when this is an outermost scope.
     * @return the new scope.
     */
    public static TransactionScope create(TransactionOptions options, boolean suspendMode,
                                          @Nullable TransactionScope parent) {
        return new TransactionScope(options, suspendMode, parent, null);
    }

    /**
     * Creates the scope of a rerun of a block, as {@link #create(TransactionOptions, boolean, TransactionScope)}
     * creates the scope of its first attempt.
     *
     * <p>A suspending block pauses before a rerun, so the rerun starts with nothing of its caller on the stack. Its
     * scope therefore takes over what the first attempt's scope read from the stack: the call site that began the
     * block, and whether the method that runs it accepts the advice on its transaction.</p>
     *
     * @param options the requested transaction options.
     * @param suspendMode whether the transaction is created to be used in suspend mode.
     * @param parent the parent scope, or {@code null} when this is an outermost scope.
     * @param firstAttempt the scope of the block's first attempt.
     * @return the new scope.
     * @since 1.16
     */
    public static TransactionScope createRerun(TransactionOptions options, boolean suspendMode,
                                               @Nullable TransactionScope parent, TransactionScope firstAttempt) {
        return new TransactionScope(options, suspendMode, parent, firstAttempt);
    }

    /**
     * Returns the transaction context for the given provider, materializing the current scope if needed.
     *
     * <p>This is the connection-acquisition entry point used by ORM templates. When no scope is active, the
     * provider's own current context is returned, which covers externally managed transactions.</p>
     *
     * @param provider the transaction template provider of the executing template.
     * @param queryObserver the query observer of the executing template, or {@code null} to observe nothing.
     * @param commitExceptionTransformer maps a failure of the commit of a transaction the template opens to the
     *                                   exception thrown to the caller, as the template maps a statement's failure.
     * @return the transaction context to execute under, or {@code null} when no transaction is active.
     * @throws PersistenceException if the active scope is owned by a different provider.
     * @since 1.16
     */
    public static @Nullable TransactionContext resolveContext(
            TransactionTemplateProvider provider,
            @Nullable QueryObserver queryObserver,
            Function<Throwable, RuntimeException> commitExceptionTransformer) {
        var scope = current();
        if (scope != null) {
            return scope.getOrMaterializeContext(provider, queryObserver, commitExceptionTransformer);
        }
        return provider.getTransactionTemplate().currentContext().orElse(null);
    }

    /**
     * Returns whether the calling thread is in a transaction: a transaction block, opened or still to open at its
     * first statement, or a transaction of the provider.
     *
     * @param provider the provider whose transaction counts.
     * @return {@code true} when a statement on this thread would run in a transaction.
     * @since 1.16
     */
    public static boolean inTransaction(TransactionTemplateProvider provider) {
        return CURRENT.get() != null || provider.getTransactionTemplate().currentContext().isPresent();
    }

    /**
     * Returns the transaction context for the given provider without materializing any scope.
     *
     * <p>Intended for diagnostic and cache lookups that must observe, but never start, a transaction. Returns the
     * context of the nearest materialized scope when it is owned by the given provider, or the provider's own
     * current context when no scope is active.</p>
     *
     * <p>A scope that has not materialized has no frame in that context yet, so the context answers for the frame
     * of the scope around it: its isolation level and its entity caches. That holds for a scope that joins the
     * transaction around it, and not for one that runs outside it, with {@code REQUIRES_NEW},
     * {@code NOT_SUPPORTED} or {@code NEVER}. Such a scope, and every scope inside it, has no context until it
     * materializes.</p>
     *
     * @param provider the transaction template provider of the executing template.
     * @return the active transaction context, or {@code null} when none is active for this provider.
     */
    public static @Nullable TransactionContext peekContext(TransactionTemplateProvider provider) {
        var scope = CURRENT.get();
        if (scope != null) {
            for (var candidate = scope; candidate != null; candidate = candidate.parent) {
                var candidateHandle = candidate.handle;
                if (candidateHandle != null) {
                    return candidate.owner == provider ? candidateHandle.context() : null;
                }
                if (!joiningPropagation(candidate.options.propagation())) {
                    return null;
                }
            }
            return null;
        }
        return provider.getTransactionTemplate().currentContext().orElse(null);
    }

    /**
     * What is known, without opening a transaction block, about a write issued now.
     *
     * @since 1.17
     */
    public enum WriteRefusal {

        /** The write runs in no read-only transaction. */
        ACCEPTED,

        /** The write is refused: the transaction it runs in is read-only. */
        REFUSED,

        /**
         * The write runs in a block that has run no statement yet, so the block's frame is not open, and a
         * read-only transaction is in reach: the block or one around it declares read-only, or the transaction
         * around them is read-only. Whether the write is refused is decided when the frame opens, by its
         * propagation: it joins that transaction, or runs outside it or in one of its own.
         */
        DECIDED_ON_OPEN
    }

    /**
     * Returns what is known about a write issued now, without materializing any scope.
     *
     * <p>A caller that decides before a statement exists whether to issue one, as a repository does in its dirty
     * check, asks here: it refuses the write itself when the answer is {@link WriteRefusal#REFUSED}, and issues
     * the statement when it is {@link WriteRefusal#DECIDED_ON_OPEN}, so the template refuses or runs it against
     * the frame the block opens.</p>
     *
     * @param provider the transaction template provider of the executing template.
     * @return what is known about the write.
     * @since 1.17
     */
    public static WriteRefusal peekWriteRefusal(TransactionTemplateProvider provider) {
        var scope = CURRENT.get();
        if (scope == null) {
            return isReadOnly(provider.getTransactionTemplate().currentContext().orElse(null))
                    ? WriteRefusal.REFUSED
                    : WriteRefusal.ACCEPTED;
        }
        var scopeHandle = scope.handle;
        if (scopeHandle != null) {
            return scope.owner == provider && scopeHandle.context().isReadOnly()
                    ? WriteRefusal.REFUSED
                    : WriteRefusal.ACCEPTED;
        }
        for (var candidate = scope; candidate != null; candidate = candidate.parent) {
            var candidateHandle = candidate.handle;
            if (candidateHandle != null) {
                return candidate.owner == provider && candidateHandle.context().isReadOnly()
                        ? WriteRefusal.DECIDED_ON_OPEN
                        : WriteRefusal.ACCEPTED;
            }
            if (Boolean.TRUE.equals(candidate.options.readOnly())) {
                return WriteRefusal.DECIDED_ON_OPEN;
            }
        }
        return isReadOnly(provider.getTransactionTemplate().currentContext().orElse(null))
                ? WriteRefusal.DECIDED_ON_OPEN
                : WriteRefusal.ACCEPTED;
    }

    private static boolean isReadOnly(@Nullable TransactionContext context) {
        return context != null && context.isReadOnly();
    }

    private final TransactionOptions options;
    private final boolean suspendMode;
    private final @Nullable TransactionScope parent;
    private final @Nullable Long deadlineNanos;
    private final @Nullable Captured began;

    private volatile @Nullable TransactionTemplateProvider owner;
    private volatile @Nullable TransactionHandle handle;
    // Set with the handle, by the template that materialized the scope; guarded by this.
    private @Nullable Function<Throwable, RuntimeException> commitExceptionTransformer;
    private QueryObserver.@Nullable TransactionObservation observation;
    private boolean rollbackOnly;       // Buffered until materialization; guarded by this.
    private boolean rollbackInherited;  // Set when the mark came from a joined inner scope; guarded by this.
    private volatile boolean cancelled;
    private @Nullable Set<Throwable> transientFailures; // Guarded by this.

    private TransactionScope(TransactionOptions options, boolean suspendMode, @Nullable TransactionScope parent,
                             @Nullable TransactionScope firstAttempt) {
        this.options = options;
        this.suspendMode = suspendMode;
        this.parent = parent;
        this.deadlineNanos = options.timeoutSeconds() != null
                ? System.nanoTime() + options.timeoutSeconds() * 1_000_000_000L
                : null;
        if (firstAttempt != null) {
            // A rerun begins where the first attempt did, which read it from a stack the rerun no longer has.
            this.began = firstAttempt.began;
        } else if (suspendMode && SlowStatementLog.watchesTransactions()) {
            // The method that runs a suspending block is on the stack where the scope is created, which the block's
            // completion is not, so the slow statement log's questions are answered here, in one walk per suspending
            // transaction that reads no further than the frame that began it: where the transaction began, which is
            // rendered only once it is reported, and what advice on the transaction that method accepts. The callers
            // beyond that frame are not asked, since they are on the stack only while nothing has suspended on the
            // way here. A blocking transaction completes with the method running it on the stack, where the slow
            // statement log walks it only once the transaction was idle too long, so production pays nothing for
            // one.
            this.began = CallSiteCapture.captureCallSite(AdviceAcceptance::accepted);
        } else {
            // Walked while the advice log reports what a transaction repeats, which is reported under the site.
            this.began = AdviceLog.recordsRepeats() ? CallSiteCapture.captureCallSite(null) : null;
        }
    }

    /**
     * Returns whether this scope runs a suspending block, which completes where none of its caller is on the stack.
     */
    boolean suspendMode() {
        return suspendMode;
    }

    /**
     * Returns the advice on its transaction that the call site of a suspending block accepts: the method that runs
     * the block, its class and a repository method it runs through, read as the block was entered while the slow
     * statement log watched transactions; none otherwise.
     */
    long accepted() {
        return began == null ? 0 : began.flags();
    }

    /**
     * Returns the call site that began this scope, walked where the scope was created while the advice log reports
     * what a transaction repeats or, for a scope in suspend mode, while the slow statement log watches
     * transactions: the application frame, the launch site carried onto this thread, or the innermost plumbing
     * frame where the stack holds nothing else. {@code null} when it was not walked or the stack held no frame
     * to name.
     *
     * @return the call site that began the scope, or {@code null}.
     * @since 1.16
     */
    public @Nullable String beganAt() {
        // Rendered when asked for, which is when a transaction is reported: reading the frames is what the walk
        // costs every suspending transaction, and naming one is left to the few that are reported.
        return began == null ? null : began.site();
    }

    /**
     * Returns the requested transaction options.
     *
     * @return the transaction options.
     */
    public TransactionOptions options() {
        return options;
    }

    /**
     * Returns the parent scope.
     *
     * @return the parent scope, or {@code null} when this is an outermost scope.
     */
    public @Nullable TransactionScope parent() {
        return parent;
    }

    /**
     * Returns whether this scope has been materialized by a provider.
     *
     * @return {@code true} if a transaction has been opened for this scope.
     */
    public boolean isMaterialized() {
        return handle != null;
    }

    /**
     * Returns the provider that materialized this scope.
     *
     * @return the owning provider, or {@code null} when the scope has not been materialized.
     */
    public @Nullable TransactionTemplateProvider owner() {
        return owner;
    }

    /**
     * Returns whether this scope joined a physical transaction that an external transaction manager had already
     * opened, which makes that manager, rather than this scope, the owner of its completion.
     *
     * <p>Must be read before the scope completes, since a provider releases the underlying transaction state as
     * part of completing.</p>
     *
     * @return {@code true} if this scope materialized into an externally owned physical transaction.
     * @since 1.13
     */
    public boolean joinedExistingTransaction() {
        var currentHandle = handle;
        return currentHandle != null && currentHandle.joinedExistingTransaction();
    }

    /**
     * Hands a completion callback to the physical transaction this scope joined, so the external manager that
     * owns it fires the callback on the real outcome.
     *
     * <p>Only valid for scopes that {@link #joinedExistingTransaction() joined an existing transaction}; the
     * owning provider registers the callback with its transaction manager.</p>
     *
     * @param callback receives {@code true} when the external transaction commits and {@code false} when it
     * rolls back.
     * @since 1.13
     */
    public void deferCompletion(Consumer<Boolean> callback) {
        var currentHandle = handle;
        if (currentHandle == null) {
            throw new IllegalStateException("Scope has not been materialized.");
        }
        currentHandle.deferCompletion(callback);
    }

    /**
     * Returns the transaction context of this scope, without materializing it.
     *
     * <p>Intended for diagnostics, such as describing the transaction's characteristics in error messages.</p>
     *
     * @return the materialized transaction context, or {@code null} when the scope has not been materialized.
     */
    public @Nullable TransactionContext materializedContext() {
        var currentHandle = handle;
        return currentHandle != null ? currentHandle.context() : null;
    }

    /**
     * Returns the transaction context of this scope, materializing it through the given provider if needed and
     * reporting a newly opened physical transaction to the given query observer.
     *
     * <p>The scope keeps the given transformer when it materializes, and so does every enclosing scope it
     * materializes with it: a failure of the commit is mapped by the template that opened the transaction.</p>
     *
     * @param provider the transaction template provider of the executing template.
     * @param queryObserver the query observer of the executing template, or {@code null} to observe nothing.
     * @param commitExceptionTransformer maps a failure of the commit to the exception thrown to the caller.
     * @return the transaction context of this scope.
     * @throws PersistenceException if this scope, or an outer scope it must join, is owned by a different provider.
     * @since 1.16
     */
    public synchronized TransactionContext getOrMaterializeContext(
            TransactionTemplateProvider provider,
            @Nullable QueryObserver queryObserver,
            Function<Throwable, RuntimeException> commitExceptionTransformer) {
        var existingHandle = handle;
        if (existingHandle != null) {
            if (owner != provider) {
                throw providerMismatch(provider, owner);
            }
            return existingHandle.context();
        }
        // Materialize enclosing scopes first, outermost-down, so every enclosing transaction block has its frame in
        // place before this scope opens. This preserves the semantics of eagerly entered transaction blocks: joining
        // propagations share the outer transaction, MANDATORY finds it, NEVER detects it, and REQUIRES_NEW suspends
        // it. The provider-identity check happens naturally in the ancestor's own materialization.
        TransactionContext outerContext = parent != null
                ? parent.getOrMaterializeContext(provider, queryObserver, commitExceptionTransformer)
                : null;
        var template = provider.getTransactionTemplate();
        if (options.propagation() != null) {
            template = template.propagation(options.propagation());
        }
        if (options.isolation() != null) {
            template = template.isolation(options.isolation());
        }
        if (deadlineNanos != null) {
            // The timeout counts from the moment the scope was opened, not from materialization.
            template = template.timeout(remainingSeconds());
        }
        if (options.readOnly() != null) {
            template = template.readOnly(options.readOnly());
        }
        var newHandle = template.open(outerContext, suspendMode);
        if (rollbackOnly) {
            newHandle.status().setRollbackOnly();
        }
        this.owner = provider;
        this.commitExceptionTransformer = commitExceptionTransformer;
        this.handle = newHandle;
        if (cancelled) {
            // Cancelled before its first statement: the frame refuses it. Nothing runs yet, so nothing waits on the
            // driver here.
            newHandle.cancel();
        }
        if (queryObserver != null && isPhysicalTransaction(outerContext)) {
            try {
                this.observation = queryObserver.onTransaction(options);
            } catch (Throwable observerFailure) {
                OBSERVER_LOGGER.log(java.util.logging.Level.WARNING,
                        "Transaction observer failed on open; transaction unaffected.", observerFailure);
            }
        }
        return newHandle.context();
    }

    /**
     * Returns whether this scope opens a physical transaction of its own: an outermost transactional block,
     * or a block that suspends the enclosing transaction with {@code REQUIRES_NEW}. Joined blocks and
     * savepoint scopes run inside an existing physical transaction.
     */
    private boolean isPhysicalTransaction(@Nullable TransactionContext outerContext) {
        var propagation = options.propagation();
        if (propagation == TransactionPropagation.REQUIRES_NEW) {
            return true;
        }
        return outerContext == null
                && (propagation == null
                        || propagation == TransactionPropagation.REQUIRED
                        || propagation == TransactionPropagation.MANDATORY);
    }

    /**
     * Returns the number of seconds remaining until the scope's deadline, rounded up; {@code 0} when the deadline
     * has already passed.
     */
    private int remainingSeconds() {
        assert deadlineNanos != null;
        long remainingNanos = deadlineNanos - System.nanoTime();
        if (remainingNanos <= 0) {
            return 0;
        }
        return (int) Math.min(Integer.MAX_VALUE, (remainingNanos + 999_999_999L) / 1_000_000_000L);
    }

    /**
     * Cancels the transaction of this scope: the statement running in it is stopped, and no further statement runs
     * in it. The block running in the scope then fails at the statement that was stopped, or at its next one, with
     * a {@link PersistenceException} naming the cancellation, and rolls back as a failing block does. A cancellation
     * states no further interest in the block's work, not an outcome: a block whose statements all completed before
     * it arrived completes as usual.
     *
     * <p>May be called from any thread, as a coroutine's cancellation handler does, and returns at once: the driver
     * is asked to stop the statement on a thread of its own, since a cancellation handler runs on the cancelling
     * thread, which may be a timer or an event loop that cannot wait on a round trip to the database. A scope that
     * has not been materialized yet refuses its first statement.</p>
     *
     * @since 1.16
     */
    public void cancel() {
        cancelled = true;
        var currentHandle = handle;
        if (currentHandle != null) {
            Thread.ofVirtual().name("storm-cancel").start(currentHandle::cancel);
        }
    }

    /**
     * Records a failure the framework classified as transient while this scope was current: the failure as it
     * occurred and the exception the exception mapper translated it to. The failure is recorded on this scope and
     * on every enclosing scope, so a block that reruns on a transient failure recognises one raised in a block it
     * encloses, whatever the type the mapper chose.
     *
     * @param failure the failure classified as transient.
     * @since 1.16
     */
    public void recordTransientFailure(Throwable failure) {
        for (var scope = this; scope != null; scope = scope.parent) {
            scope.addTransientFailure(failure);
        }
    }

    private synchronized void addTransientFailure(Throwable failure) {
        if (transientFailures == null) {
            transientFailures = Collections.newSetFromMap(new IdentityHashMap<>());
        }
        transientFailures.add(failure);
    }

    /**
     * Returns whether the given exception is one {@linkplain #recordTransientFailure(Throwable) recorded} as a
     * transient failure while this scope, or a scope it encloses, was current.
     *
     * @param failure the exception to look up, by identity.
     * @return {@code true} if the exception was recorded as a transient failure.
     * @since 1.16
     */
    public synchronized boolean isTransientFailure(Throwable failure) {
        return transientFailures != null && transientFailures.contains(failure);
    }

    /**
     * Returns whether this scope was {@linkplain #cancel() cancelled}.
     *
     * @return {@code true} if the scope was cancelled.
     * @since 1.16
     */
    public boolean isCancelled() {
        return cancelled;
    }

    /**
     * Returns whether this scope's deadline has passed.
     *
     * <p>Always {@code false} for scopes without a timeout. Callers use this to enforce timeouts on scopes that were
     * never materialized; materialized scopes enforce their deadline through the owning provider.</p>
     *
     * @return {@code true} if the scope has a timeout and it has expired.
     */
    public boolean isDeadlineExpired() {
        return deadlineNanos != null && System.nanoTime() >= deadlineNanos;
    }

    /**
     * Marks this scope so that the only possible outcome of the transaction is a rollback.
     *
     * <p>Before materialization the mark is buffered and applied when the transaction is opened; when this scope's
     * propagation joins an outer transaction, the mark is propagated to the parent scope immediately.</p>
     */
    public synchronized void setRollbackOnly() {
        var currentHandle = handle;
        if (currentHandle != null) {
            currentHandle.status().setRollbackOnly();
            return;
        }
        rollbackOnly = true;
        if (isJoining() && parent != null) {
            parent.markRollbackInherited();
        }
    }

    /**
     * Marks this scope rollback-only on behalf of a joined inner scope.
     *
     * <p>The inherited mark distinguishes "a joined scope doomed this transaction" from "this scope marked itself";
     * transaction APIs use it to raise an unexpected-rollback error when the outer block attempts to commit.</p>
     */
    private synchronized void markRollbackInherited() {
        rollbackOnly = true;
        rollbackInherited = true;
        var currentHandle = handle;
        if (currentHandle != null) {
            currentHandle.status().setRollbackOnly();
        }
        if (isJoining() && parent != null) {
            parent.markRollbackInherited();
        }
    }

    /**
     * Returns whether this scope was marked rollback-only by a joined inner scope.
     *
     * @return {@code true} if the rollback-only mark was inherited from a joined inner scope.
     */
    public synchronized boolean isRollbackInherited() {
        return rollbackInherited;
    }

    /**
     * Returns whether this scope has been marked rollback-only.
     *
     * @return {@code true} if the transaction can only be rolled back.
     */
    public synchronized boolean isRollbackOnly() {
        var currentHandle = handle;
        if (currentHandle != null) {
            return currentHandle.status().isRollbackOnly();
        }
        if (rollbackOnly) {
            return true;
        }
        return isJoining() && parent != null && parent.isRollbackOnly();
    }

    /**
     * Completes this scope.
     *
     * <p>When the scope has been materialized, the owning provider completes the transaction: it rolls back when
     * {@code rollback} is {@code true} or the transaction has been marked rollback-only, and commits otherwise.
     * When the scope was never materialized this is a no-op, except that a rollback outcome is propagated to the
     * parent scope when this scope's propagation joins the outer transaction.</p>
     *
     * <p>A failure of the commit passes the exception transformer of the template that materialized the scope, as
     * a failure of one of its statements does: the dialect classifies it, a transient one is recorded on the scope
     * current on this thread, and the template's exception mapper decides the exception thrown. A failure of a
     * rollback, and an {@link Error}, are thrown unmapped.</p>
     *
     * <p>This method does not uninstall the scope from the current thread; callers opened via {@link #open(TransactionOptions, boolean)}
     * must additionally call {@link #close()}.</p>
     *
     * @param rollback whether the transactional block failed and the transaction must be rolled back.
     * @throws PersistenceException if the transaction subsystem raised an issue while completing.
     */
    public synchronized void complete(boolean rollback) {
        var currentHandle = handle;
        if (currentHandle != null) {
            var currentObservation = observation;
            observation = null;
            try {
                currentHandle.complete(rollback);
            } catch (Throwable completionFailure) {
                closeObservation(currentObservation, true, completionFailure);
                if (rollback || completionFailure instanceof Error) {
                    throw completionFailure;
                }
                throw requireNonNull(commitExceptionTransformer).apply(completionFailure);
            }
            closeObservation(currentObservation, rollback || rollbackOnly, null);
            return;
        }
        if ((rollback || rollbackOnly) && isJoining() && parent != null) {
            parent.markRollbackInherited();
        }
    }

    private static void closeObservation(QueryObserver.@Nullable TransactionObservation observation,
                                         boolean rolledBack,
                                         @Nullable Throwable error) {
        if (observation == null) {
            return;
        }
        try {
            if (error != null) {
                observation.error(error);
            }
            observation.close(rolledBack);
        } catch (Throwable observerFailure) {
            OBSERVER_LOGGER.log(java.util.logging.Level.WARNING,
                    "Transaction observer failed on completion; transaction unaffected.", observerFailure);
        }
    }

    /**
     * Uninstalls this scope from the current thread, restoring its parent as the current scope.
     *
     * <p>Must be called on the thread that opened the scope via {@link #open(TransactionOptions, boolean)}, after {@link #complete(boolean)}.</p>
     *
     * @throws IllegalStateException if this scope is not the current scope of this thread.
     */
    public void close() {
        if (CURRENT.get() != this) {
            throw new IllegalStateException("Transaction scope closed out of order or on a different thread.");
        }
        if (parent == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(parent);
        }
    }

    /**
     * Returns whether this scope's propagation joins an outer transaction rather than starting an independent one:
     * a joining propagation, inside a parent that runs in a transaction.
     */
    private boolean isJoining() {
        return joinsOutright() && parent != null && parent.runsInTransaction();
    }

    /**
     * Returns whether this scope runs in a transaction, by its propagation: {@code REQUIRED}, {@code REQUIRES_NEW},
     * {@code NESTED} and {@code MANDATORY} do, {@code NOT_SUPPORTED} and {@code NEVER} do not, and {@code SUPPORTS}
     * takes after its parent. Whether an outermost {@code SUPPORTS} scope joins an externally managed transaction
     * is known only to the provider that materializes it, so it is assumed to: a rollback-only mark that travels
     * one block too far is the safer error.
     *
     * @return {@code true} if a statement in this scope runs in a transaction.
     * @since 1.16
     */
    public boolean runsInTransaction() {
        var propagation = options.propagation();
        if (propagation == null) {
            return true;
        }
        return switch (propagation) {
            case REQUIRED, REQUIRES_NEW, NESTED, MANDATORY -> true;
            case NOT_SUPPORTED, NEVER -> false;
            case SUPPORTS -> parent == null || parent.runsInTransaction();
        };
    }

    /**
     * Post-completion checks that mirror the semantics of eagerly entered transaction frames.
     *
     * <p>A scope that never touched a template still fails deterministically when its deadline has passed,
     * marking a joined outer scope rollback-only. A scope whose rollback-only mark was inherited from a joined
     * inner scope raises an {@link UnexpectedRollbackException} when its block attempts to commit; materialized
     * frames raise this from the provider's commit path, this check covers marks that were propagated at the
     * scope level.</p>
     */
    public void afterSuccessfulCompletion() {
        if (!isMaterialized() && isDeadlineExpired()) {
            if (joinsOutright() && parent != null) {
                parent.setRollbackOnly();
            }
            throw new TransactionTimedOutException("Did not complete within timeout.");
        }
        if (isRollbackInherited()) {
            throw new UnexpectedRollbackException("Transaction was marked rollback-only by a joined scope.");
        }
    }

    /**
     * Completes the scope after a failed block and returns the exception to throw: the original failure, or a
     * {@link TransactionTimedOutException} when the failure was a statement timeout. A driver reports one as a
     * {@link SQLTimeoutException}, or, where it cancels a timed-out statement as it cancels any other, as the
     * failure of a cancelled statement; so a statement that failed once the frame's deadline had passed, in a
     * transaction that was not cancelled, timed out whatever the driver says. Completion failures are suppressed
     * onto the original failure.
     */
    public Throwable completeAfterFailure(Throwable e) {
        String description;
        boolean expired;
        try {
            var context = materializedContext();
            description = context == null ? null : context.describe().orElse(null);
            expired = isDeadlineExpired() || (context != null && context.isDeadlineExpired());
        } catch (Throwable ignore) {
            description = null;
            expired = isDeadlineExpired();
        }
        try {
            complete(true); // Suppresses rollback exceptions internally to surface the original error.
        } catch (Throwable completionException) {
            e.addSuppressed(completionException);
        }
        if (timedOut(e, expired && !isCancelled())) {
            var base = e.getMessage() == null ? "Did not complete within timeout." : e.getMessage();
            return new TransactionTimedOutException(description != null ? base + " [" + description + "]" : base, e);
        }
        return e;
    }

    /**
     * Returns whether a failure is a statement timeout: a {@link SQLTimeoutException} in its cause chain, or any
     * database failure once the deadline has passed. Each cause is visited once, so a chain whose causes form a
     * cycle ends.
     */
    private static boolean timedOut(Throwable e, boolean pastDeadline) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = e; cause != null && visited.add(cause); cause = cause.getCause()) {
            if (cause instanceof SQLTimeoutException) {
                return true;
            }
            if (pastDeadline && cause instanceof SQLException) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns whether the block may sit inside an externally managed transaction it never bound to: its scope
     * never materialized while its propagation joins whatever transaction surrounds it. Settlement then asks
     * the {@link ExternalTransactionProvider external transaction providers} whether one is active.
     *
     * <p>Must be called before the scope completes, since completing releases the transaction state this
     * reads.</p>
     *
     * @return {@code true} if the block's callbacks may belong to an external transaction.
     * @since 1.13
     */
    public boolean mayDeferToExternal() {
        return !isMaterialized() && joiningPropagation(options.propagation());
    }

    /**
     * Returns whether a rollback demand of an unbound block must be pushed onto the surrounding external
     * transaction.
     *
     * <p>Mirrors the parent-mark propagation: {@code REQUIRED}, {@code SUPPORTS} and
     * {@code MANDATORY} join the surrounding transaction outright, so their rollback dooms it, while
     * {@code NESTED} bounds its rollback at a savepoint. A materialized scope delivers the mark through its
     * own handle, and needs no push here.</p>
     *
     * <p>Must be called before the scope completes, since completing releases the transaction state this
     * reads.</p>
     *
     * @return {@code true} if a rollback of the block must mark the surrounding external transaction.
     * @since 1.13
     */
    public boolean mayMarkExternalRollbackOnly() {
        if (isMaterialized()) {
            return false;
        }
        return joinsOutright();
    }

    /**
     * Returns whether a propagation joins whatever transaction surrounds it: {@code REQUIRED}, {@code SUPPORTS},
     * {@code MANDATORY} and {@code NESTED} do, {@code REQUIRES_NEW}, {@code NOT_SUPPORTED} and {@code NEVER} start
     * or run without one of their own. An unstated propagation is the provider's default, {@code REQUIRED}.
     *
     * @param propagation the propagation, or {@code null} for the provider's default.
     * @return {@code true} if a block of the propagation joins the surrounding transaction.
     * @since 1.16
     */
    public static boolean joiningPropagation(@Nullable TransactionPropagation propagation) {
        if (propagation == null) {
            return true;
        }
        return switch (propagation) {
            case REQUIRED, SUPPORTS, MANDATORY, NESTED -> true;
            case REQUIRES_NEW, NOT_SUPPORTED, NEVER -> false;
        };
    }

    /**
     * Returns whether this scope's propagation joins the surrounding transaction outright, so that its rollback
     * dooms that transaction: {@code REQUIRED}, {@code SUPPORTS} and {@code MANDATORY}, while {@code NESTED} bounds
     * its rollback at a savepoint.
     */
    private boolean joinsOutright() {
        var propagation = options.propagation();
        return propagation == null
                || propagation == TransactionPropagation.REQUIRED
                || propagation == TransactionPropagation.SUPPORTS
                || propagation == TransactionPropagation.MANDATORY;
    }

    private static PersistenceException providerMismatch(TransactionTemplateProvider provider,
                                                         @Nullable TransactionTemplateProvider owner) {
        return new PersistenceException(("Transaction was started by %s, but the executing template is configured " +
                "with %s. A transaction cannot span templates that use different transaction template providers; " +
                "use templates that share the same provider instance within one transaction block.")
                .formatted(describeProvider(owner), describeProvider(provider)));
    }

    private static String describeProvider(@Nullable TransactionTemplateProvider provider) {
        if (provider == null) {
            return "<none>";
        }
        return "%s@%s".formatted(provider.getClass().getName(), Integer.toHexString(System.identityHashCode(provider)));
    }
}
