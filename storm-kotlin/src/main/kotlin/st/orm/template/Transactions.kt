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
package st.orm.template

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CopyableThreadContextElement
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import st.orm.IllegalTransactionStateException
import st.orm.TransactionIsolation
import st.orm.TransactionOptions
import st.orm.TransactionPropagation
import st.orm.TransactionPropagation.MANDATORY
import st.orm.TransactionPropagation.NESTED
import st.orm.TransactionPropagation.NEVER
import st.orm.TransactionPropagation.NOT_SUPPORTED
import st.orm.TransactionPropagation.REQUIRED
import st.orm.TransactionPropagation.REQUIRES_NEW
import st.orm.TransactionPropagation.SUPPORTS
import st.orm.core.spi.ConnectionGuard
import st.orm.core.spi.TransactionRunner
import st.orm.core.template.impl.TransactionRetries
import st.orm.core.template.impl.TransactionScope
import st.orm.template.impl.TransactionCallbacks
import java.util.concurrent.atomic.AtomicReference
import java.util.function.Consumer
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Executes the given [block] within a database transaction.
 *
 * The transaction binds to the first ORM template that executes inside the block: opening the block only records the
 * requested options, and the template's transaction provider opens the actual transaction on first use. A block that
 * never touches a template completes as a no-op.
 *
 * ## Propagation behavior matrix
 *
 * | Propagation       | Inner commit                                     | Inner rollback                                                   | Outer commit                                         | Outer rollback                                                      |
 * |-------------------|--------------------------------------------------|------------------------------------------------------------------|------------------------------------------------------|----------------------------------------------------------------------|
 * | `REQUIRED`        | Joins outer tx—no actual commit until outer ends | Marks whole tx rollback-only; everything rolls back at end       | Commits entire tx (all work)                         | Rolls back entire tx (all work)                                     |
 * | `REQUIRES_NEW`    | Commits only the new (inner) tx                  | Rolls back only the inner tx; outer stays active                 | Commits the outer tx (inner work stays committed)    | Rolls back the outer tx; inner-committed work remains               |
 * | `NESTED`          | Releases the JDBC savepoint—inner changes are now visible to the outer transaction  | Rolls back to savepoint—undoes just inner work, outer stays open | Commits entire tx (savepoints dropped, all work kept) | Rolls back entire tx (including inner work, regardless of savepoint) |
 *
 * ## Retries
 *
 * With [retries] above `0`, an attempt that fails transiently runs again, up to [retries] times. A failure is transient
 * as the framework classifies it: a deadlock, a serialization failure or an optimistic lock conflict, whatever type the
 * template's exception mapper translates it to. Every other failure leaves the block on the attempt it occurred in.
 * Each attempt is a transaction of its own: the timeout counts from the start of the attempt, and the callbacks an
 * attempt registered fire by that attempt's outcome, so `onCommit` runs only for the attempt that committed. Between
 * attempts the block pauses for a short, jittered time that grows per attempt; the thread sleeps, and an interrupt ends
 * the reruns. When the last attempt fails, its failure leaves the block with the earlier attempts' failures as
 * suppressed.
 *
 * A rerun starts the transaction over, so the block must start its own: `REQUIRES_NEW`, or `REQUIRED` or `NESTED`
 * while no transaction is active. A block that joins an active transaction, including one an external transaction
 * manager owns, or runs without one fails at its start with [IllegalTransactionStateException] when [retries]
 * is positive. A block that may be rerun touches nothing outside the database except through `onCommit`.
 *
 * @param propagation    Controls how this call participates in an existing transaction:
 *                       - `REQUIRED` (default): join or start if none
 *                       - `REQUIRES_NEW`: suspend outer, start fresh
 *                       - `NESTED`: create JDBC savepoint
 * @param isolation      The isolation level for the transaction. If `null`, uses the provider default.
 * @param timeoutSeconds The transaction timeout in seconds, counted from the start of the block. `0` means no time
 * is left, so the block's first statement is refused with [st.orm.TransactionTimedOutException]. If `null`, uses the
 * provider's default.
 * @param readOnly       Whether the transaction is read-only. If `null`, no mode is requested and the connection
 *                       keeps the mode it arrives with.
 * @param retries        The number of reruns after the first attempt when an attempt fails transiently; `0` runs the
 *                       block once. See "Retries" above. Since 1.16.
 * @param block          The transactional logic to execute.
 * @return The result of executing [block].
 * @throws st.orm.PersistenceException if transaction execution fails.
 * @since 1.5
 */
public fun <T> transactionBlocking(
    propagation: TransactionPropagation? = null,
    isolation: TransactionIsolation? = null,
    timeoutSeconds: Int? = null,
    readOnly: Boolean? = null,
    retries: Int = 0,
    block: Transaction.() -> T,
): T {
    val options = localTransactionOptions.get() ?: globalTransactionOptions.get()
    val scopeOptions = TransactionOptions(
        propagation ?: options.propagation,
        isolation ?: options.isolation,
        timeoutSeconds ?: options.timeoutSeconds,
        readOnly ?: options.readOnly,
    )
    // The blocking orchestration lives once, in core's TransactionRunner; wrap the language-neutral handle in
    // the Kotlin Transaction so the receiver keeps its suspend-friendly callback overloads.
    return TransactionRunner.execute<T, RuntimeException>(scopeOptions, retries) { transaction ->
        block(transaction.asKotlinTransaction())
    }
}

/**
 * Executes the given [block] within a coroutine-friendly database transaction.
 *
 * This variant ensures the transactional logic runs on the specified coroutine [dispatcher]
 * (e.g. a dispatcher) while preserving all the usual Spring semantics for propagation,
 * isolation, timeout and read-only settings.
 *
 * The transaction binds to the first ORM template that executes inside the block: opening the block only records the
 * requested options, and the template's transaction provider opens the actual transaction on first use. A block that
 * never touches a template completes as a no-op.
 *
 * The options not given here come from the defaults in scope: the coroutine context's, set with
 * [withTransactionOptions]; otherwise the calling thread's, set with [withTransactionOptionsBlocking], which is how a
 * coroutine bridged from a thread with `runBlocking` inherits what that thread declared; otherwise the global defaults
 * of [setGlobalTransactionOptions].
 *
 * ## Cancellation
 *
 * Cancelling the coroutine cancels the transaction: the statement the block is blocked on is stopped through the
 * driver, no further statement runs in the block, and the block fails at that statement, so the transaction rolls
 * back and releases its connection. The block then completes with the coroutine's [CancellationException], as any
 * cancelled coroutine does, never with the driver's error for the stopped statement. A cancellation states no
 * further interest in the block's work, not an outcome: a block whose statements all completed before it arrived
 * commits as usual. A joined block that fails this way dooms the transaction it joined, as a failing joined block
 * does: the outer block rolls back and fails with [st.orm.UnexpectedRollbackException].
 *
 * ## Propagation behavior matrix
 *
 * | Propagation       | Inner commit                                     | Inner rollback                                                   | Outer commit                                         | Outer rollback                                                      |
 * |-------------------|--------------------------------------------------|------------------------------------------------------------------|------------------------------------------------------|----------------------------------------------------------------------|
 * | `REQUIRED`        | Joins outer tx—no real commit until outer ends   | Marks whole tx rollback-only; rolls back all on outer exit      | Commits entire tx (all work)                         | Rolls back entire tx (all work)                                     |
 * | `REQUIRES_NEW`    | Commits only the new (inner) tx                  | Rolls back only the inner tx; outer stays active                 | Commits outer tx (inner stays committed)             | Rolls back outer tx; inner-committed work remains                  |
 * | `NESTED`          | Releases the JDBC savepoint—inner changes are now visible to the outer transaction  | Rolls back to savepoint—undoes just inner work, outer stays open | Commits entire tx (savepoints dropped, all work kept) | Rolls back entire tx (including inner work, regardless of savepoint) |
 *
 * ## Retries
 *
 * With [retries] above `0`, an attempt that fails transiently runs again, up to [retries] times. A failure is transient
 * as the framework classifies it: a deadlock, a serialization failure or an optimistic lock conflict, whatever type the
 * template's exception mapper translates it to. Every other failure leaves the block on the attempt it occurred in.
 * Each attempt is a transaction of its own: the timeout counts from the start of the attempt, and the callbacks an
 * attempt registered fire by that attempt's outcome, so `onCommit` runs only for the attempt that committed. Between
 * attempts the block pauses for a short, jittered time that grows per attempt; the coroutine suspends in `delay`, and a
 * cancellation ends the reruns. When the last attempt fails, its failure leaves the block with the earlier attempts'
 * failures as suppressed.
 *
 * A rerun starts the transaction over, so the block must start its own: `REQUIRES_NEW`, or `REQUIRED` or `NESTED`
 * while no transaction is active. A block that joins an active transaction, including one an external transaction
 * manager owns, or runs without one fails at its start with [IllegalTransactionStateException] when [retries]
 * is positive. A block that may be rerun touches nothing outside the database except through `onCommit`.
 *
 * @param dispatcher        The [CoroutineDispatcher] in which to run the transaction.
 *                          For example, `Dispatchers.IO`.
 * @param propagation       Controls how this call participates in an existing transaction:
 *                          - `REQUIRED` (default): join or start if none
 *                          - `REQUIRES_NEW`: suspend outer, start fresh
 *                          - `NESTED`: create JDBC savepoint
 * @param isolation         The isolation level for the transaction. If `null`, uses the provider default.
 * @param timeoutSeconds    The transaction timeout in seconds, counted from the start of the block. `0` means no
 *                          time is left, so the block's first statement is refused with
 *                          [st.orm.TransactionTimedOutException]. If `null`, uses the provider's default.
 * @param readOnly          Whether the transaction is read-only. If `null`, no mode is requested and the
 *                          connection keeps the mode it arrives with.
 * @param retries           The number of reruns after the first attempt when an attempt fails transiently; `0` runs
 *                          the block once. See "Retries" above. Since 1.16.
 * @param block             The transactional logic to execute, with `this` bound to a [Transaction].
 * @return The result of executing [block].
 * @throws st.orm.PersistenceException if transaction execution or rollback/commit fails.
 * @since 1.5
 */
public suspend fun <T> transaction(
    dispatcher: CoroutineDispatcher = TransactionDispatchers.Default,
    propagation: TransactionPropagation? = null,
    isolation: TransactionIsolation? = null,
    timeoutSeconds: Int? = null,
    readOnly: Boolean? = null,
    retries: Int = 0,
    block: suspend Transaction.() -> T,
): T {
    val currentContext = currentCoroutineContext()
    // The coroutine context's defaults win; a coroutine bridged from a thread carries none and takes the thread's,
    // as the blocking variant does, before the global ones.
    val options = currentContext[Scoped]?.options ?: localTransactionOptions.get() ?: globalTransactionOptions.get()
    val resolvedPropagation = propagation ?: options.propagation
    val scopeOptions = TransactionOptions(
        resolvedPropagation,
        isolation ?: options.isolation,
        timeoutSeconds ?: options.timeoutSeconds,
        readOnly ?: options.readOnly,
    )
    TransactionRetries.check(scopeOptions, retries)
    if (retries == 0) {
        return runAttempt(dispatcher, options, resolvedPropagation, scopeOptions, null, block)
    }
    val failures = mutableListOf<Throwable>()
    var rerun = 0
    var firstAttempt: TransactionScope? = null
    while (true) {
        val attempt = Attempt(firstAttempt)
        try {
            return runAttempt(dispatcher, options, resolvedPropagation, scopeOptions, attempt, block)
        } catch (failure: Throwable) {
            if (!attempt.transientFailure || rerun == retries) {
                throw TransactionRetries.withEarlierFailures(failure, failures)
            }
            firstAttempt = firstAttempt ?: attempt.scope
            failures += failure
            rerun++
            TransactionRetries.logRerun(rerun, retries, failure)
            // A cancellation during the pause ends the reruns and leaves the block with the coroutine's own
            // cancellation, as any cancelled coroutine does.
            delay(TransactionRetries.pauseMillis(rerun))
        }
    }
}

/**
 * One attempt of a block that reruns: the scope of the block's first attempt when this one is a rerun, the scope the
 * attempt ran in, and whether it failed transiently. The pause before a rerun suspends the block, so a rerun starts
 * with nothing of its caller on the stack and takes what the first attempt's scope read from it.
 */
private class Attempt(val firstAttempt: TransactionScope?) {
    var scope: TransactionScope? = null
    var transientFailure: Boolean = false
}

/**
 * Runs one attempt of a suspending transactional block, recording on [attempt], when given, whether it failed
 * transiently.
 */
private suspend fun <T> runAttempt(
    dispatcher: CoroutineDispatcher,
    options: TransactionDefaults,
    resolvedPropagation: TransactionPropagation,
    scopeOptions: TransactionOptions,
    attempt: Attempt?,
    block: suspend Transaction.() -> T,
): T {
    val currentContext = currentCoroutineContext()
    val parentScope = TransactionScope.current()
    val firstAttempt = attempt?.firstAttempt
    val scope = if (firstAttempt == null) {
        TransactionScope.create(scopeOptions, true, parentScope)
    } else {
        TransactionScope.createRerun(scopeOptions, true, parentScope, firstAttempt)
    }
    attempt?.scope = scope
    val parentCallbacks = currentContext[CallbacksKey]?.callbacks
    // A block joins the callbacks of the enclosing block only when it joins that block's transaction; a block inside
    // one that runs without a transaction starts a transaction of its own and settles its own callbacks.
    if (resolvedPropagation.isJoining &&
        parentScope != null &&
        parentScope.runsInTransaction() &&
        parentCallbacks != null
    ) {
        // Joining an outer transaction block: delegate callbacks to the outer holder; do not fire here.
        val elements = CallbacksKey(parentCallbacks) +
            TransactionScope.holder().asContextElement(scope) +
            TransactionRunner.callbacksHolder().asContextElement(parentCallbacks) +
            localTransactionOptions.asContextElement(options) +
            sqlLogContext() +
            (currentContext[TransactionCaller] ?: TransactionCaller())
        val result = try {
            withContext(currentContext + elements) {
                cancelling(scope) { block(scopeTransaction(scope, parentCallbacks)) }
            }
        } catch (e: Throwable) {
            throw cancellationOr(scope.completeAfterFailure(e))
        }
        scope.complete(false)
        scope.afterSuccessfulCompletion()
        return result
    }
    // Owner of the callback lifecycle: outermost block, REQUIRES_NEW / NOT_SUPPORTED, or no parent callbacks.
    val callbacks = TransactionCallbacks()
    val elements = CallbacksKey(callbacks) +
        TransactionScope.holder().asContextElement(scope) + // Make the scope available via the ThreadLocal.
        TransactionRunner.callbacksHolder().asContextElement(callbacks) +
        // Make the options available via the ThreadLocal in case the blocking variant is invoked from suspend context.
        localTransactionOptions.asContextElement(options) +
        sqlLogContext() +
        // Identifies the coroutine to the transaction's connection, which serves one caller at a time.
        (currentContext[TransactionCaller] ?: TransactionCaller())
    // The dispatcher only applies to outermost transactions; nested blocks stay on the caller's dispatcher.
    val context = if (parentScope == null) currentContext + dispatcher + elements else currentContext + elements
    // The scope completes inside the dispatched block, on the dispatcher that ran it: the connection is released
    // without a hop back to the caller's dispatcher, which may be saturated while the block is in flight.
    // Callbacks fire AFTER withContext returns, so CallbacksKey and ThreadLocals are restored.
    val outcome = try {
        withContext(context) {
            cancelling(scope) {
                val value = try {
                    block(scopeTransaction(scope, callbacks))
                } catch (e: Throwable) {
                    // Read while the scope still holds its transaction state, which completing releases.
                    val mayDefer = scope.mayDeferToExternal()
                    val mayMark = scope.mayMarkExternalRollbackOnly()
                    val wrapped = try {
                        scope.completeAfterFailure(e)
                    } catch (completionException: Throwable) {
                        completionException
                    }
                    return@cancelling TransactionOutcome<T>(null, false, mayDefer, mayMark, cancellationOr(wrapped))
                }
                val rollbackOnly = scope.isRollbackOnly
                val mayDefer = scope.mayDeferToExternal()
                val mayMark = scope.mayMarkExternalRollbackOnly()
                try {
                    scope.complete(false)
                    scope.afterSuccessfulCompletion()
                } catch (completionException: Throwable) {
                    return@cancelling TransactionOutcome<T>(null, rollbackOnly, mayDefer, mayMark, cancellationOr(completionException))
                }
                TransactionOutcome(value, rollbackOnly, mayDefer, mayMark, null)
            }
        }
    } catch (e: Throwable) {
        // withContext itself failed before the block could complete the scope, as when the coroutine is cancelled
        // while entering the dispatcher; completing an untouched scope is a no-op.
        val mayDefer = scope.mayDeferToExternal()
        val mayMark = scope.mayMarkExternalRollbackOnly()
        val wrapped = try {
            scope.completeAfterFailure(e)
        } catch (completionException: Throwable) {
            completionException
        }
        try {
            callbacks.settle(mayDefer, mayMark, committed = false)
        } catch (callbackException: Throwable) {
            wrapped.addSuppressed(callbackException)
        }
        throw wrapped
    }
    val failure = outcome.failure
    if (failure != null) {
        attempt?.transientFailure = failure !is CancellationException && TransactionRetries.isTransient(scope, failure)
        try {
            callbacks.settle(outcome.mayDefer, outcome.mayMark, committed = false)
        } catch (callbackException: Throwable) {
            failure.addSuppressed(callbackException)
        }
        throw failure
    }
    callbacks.settle(outcome.mayDefer, outcome.rollbackOnly && outcome.mayMark, committed = !outcome.rollbackOnly)
    @Suppress("UNCHECKED_CAST")
    return outcome.value as T
}

/**
 * Coroutine context element that carries the [TransactionCallbacks] holder for the current physical transaction.
 */
private class CallbacksKey(val callbacks: TransactionCallbacks) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<CallbacksKey>
}

/**
 * Runs [block] with the transaction of [scope] cancelled when this coroutine is cancelled, which stops the statement
 * the block is blocked on.
 *
 * The block observes cancellation only at a suspension point, and a blocking statement is none, so a watcher
 * coroutine suspends on a cancellable continuation whose cancellation handler is invoked synchronously on the
 * cancelling thread, which is the public hook for that moment. The watcher is unconfined, so neither its start nor
 * its own cancellation, once the block is done, waits on a dispatcher; the handler then finds this coroutine alive
 * and does nothing.
 */
private suspend fun <T> CoroutineScope.cancelling(scope: TransactionScope, block: suspend () -> T): T {
    val job = coroutineContext.job
    val watcher = launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) {
        suspendCancellableCoroutine<Nothing> { continuation ->
            continuation.invokeOnCancellation {
                if (job.isCancelled) {
                    scope.cancel()
                }
            }
        }
    }
    try {
        return block()
    } finally {
        watcher.cancel()
    }
}

/**
 * Returns the failure a block reports: the coroutine's own cancellation when the coroutine is cancelled, so what
 * reaches the caller is that cancellation, such as the timeout of a `withTimeout`, rather than the driver's error for
 * the statement the cancellation stopped or refused; [failure] itself otherwise. A dispatched `withContext` reports
 * a cancelled coroutine's result this way on its own; a block that joined its enclosing transaction runs in place
 * and would report the driver's error instead.
 */
private suspend fun cancellationOr(failure: Throwable): Throwable {
    if (failure is CancellationException) {
        return failure
    }
    try {
        currentCoroutineContext().ensureActive()
    } catch (cancellation: CancellationException) {
        return cancellation
    }
    return failure
}

/**
 * Coroutine context element that identifies the running coroutine as the caller of the statements it issues.
 *
 * The identity stays with the coroutine when it resumes on another thread and through `withContext`, which suspends
 * the caller until it returns, so sequential work is one caller. A coroutine started with `launch` or `async` runs
 * alongside its parent and gets an identity of its own, so the transaction's connection refuses it while another
 * caller holds the connection.
 *
 * kotlinx marks the copyable element delicate and its per-child copy experimental: the copy is what gives each
 * concurrently started coroutine its own identity.
 */
@OptIn(DelicateCoroutinesApi::class, ExperimentalCoroutinesApi::class)
private class TransactionCaller : CopyableThreadContextElement<Any?> {
    companion object Key : CoroutineContext.Key<TransactionCaller>

    override val key: CoroutineContext.Key<TransactionCaller> get() = Key

    override fun updateThreadContext(context: CoroutineContext): Any? {
        val holder = ConnectionGuard.callerHolder()
        val previous = holder.get()
        holder.set(this)
        return previous
    }

    // Restores by setting, as the kotlinx thread-local elements do: removing and recreating the entry on every
    // resume costs about ten times as much.
    override fun restoreThreadContext(context: CoroutineContext, oldState: Any?) {
        ConnectionGuard.callerHolder().set(oldState)
    }

    override fun copyForChild(): CopyableThreadContextElement<Any?> = TransactionCaller()

    override fun mergeForChild(overwritingElement: CoroutineContext.Element): CoroutineContext = overwritingElement
}

/**
 * Returns `true` when this propagation joins an existing physical transaction rather than starting a new one.
 */
private val TransactionPropagation.isJoining: Boolean
    get() = when (this) {
        REQUIRED, SUPPORTS, MANDATORY, NESTED -> true
        REQUIRES_NEW, NOT_SUPPORTED, NEVER -> false
    }

/**
 * Captures the result and rollback-only status of a transaction execution.
 */
private class TransactionOutcome<T>(
    val value: T?,
    val rollbackOnly: Boolean,
    val mayDefer: Boolean,
    val mayMark: Boolean,
    val failure: Throwable?,
)

/**
 * Wraps the language-neutral transaction handle in the Kotlin [Transaction], bridging suspend callbacks via
 * `runBlocking` with an empty coroutine context (the blocking flow's documented callback semantics).
 */
private fun st.orm.Transaction.asKotlinTransaction(): Transaction {
    val base = this
    return object : Transaction, st.orm.Transaction by base {
        override fun onCommit(callback: suspend () -> Unit) {
            base.onCommit { runBlocking { callback() } }
        }

        override fun onRollback(callback: suspend () -> Unit) {
            base.onRollback { runBlocking { callback() } }
        }

        override fun onCompletion(callback: suspend (Boolean) -> Unit) {
            base.onCompletion { committed -> runBlocking { callback(committed) } }
        }
    }
}

/**
 * Returns the [Transaction] receiver for the given scope, delegating callback registration to [callbacks].
 */
private fun scopeTransaction(scope: TransactionScope, callbacks: TransactionCallbacks): Transaction = object : Transaction {
    override fun isRollbackOnly(): Boolean = scope.isRollbackOnly

    override fun setRollbackOnly() {
        scope.setRollbackOnly()
    }

    override fun cancel() {
        scope.cancel()
    }

    override fun onCommit(callback: suspend () -> Unit) {
        callbacks.addOnCommit(callback)
    }

    override fun onRollback(callback: suspend () -> Unit) {
        callbacks.addOnRollback(callback)
    }

    override fun onCompletion(callback: suspend (Boolean) -> Unit) {
        callbacks.addOnCompletion(callback)
    }

    override fun onCommit(callback: Runnable) {
        callbacks.addOnCommit(callback)
    }

    override fun onRollback(callback: Runnable) {
        callbacks.addOnRollback(callback)
    }

    override fun onCompletion(callback: Consumer<Boolean>) {
        callbacks.addOnCompletion(callback)
    }
}

/**
 * Global transaction options that are applied to all transactions by default.
 */
private val globalTransactionOptions = AtomicReference(TransactionDefaults())

/**
 * Coroutine context element for transaction options that are applied to all transactions started in the current
 * coroutine context.
 */
private class Scoped(val options: TransactionDefaults) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<Scoped>
}

/**
 * Thread-local transaction options that are applied to all transactions started in the current thread: the blocking
 * ones, and the suspending ones whose coroutine context carries no scoped options of its own.
 */
private val localTransactionOptions: ThreadLocal<TransactionDefaults?> = ThreadLocal.withInitial { null }

/**
 * Sets the global transaction options.
 *
 * This affects *new* transactions that do not override options locally.
 *
 * Typical usage: call once during application startup to configure default options that apply to all transactions.
 *
 * @param propagation The transaction propagation behavior.
 * @param isolation The transaction isolation level.
 * @param timeoutSeconds The transaction timeout in seconds; `0` means no time is left.
 * @param readOnly Whether the transaction is read-only.
 * @since 1.6
 */
public fun setGlobalTransactionOptions(
    propagation: TransactionPropagation? = null,
    isolation: TransactionIsolation? = null,
    timeoutSeconds: Int? = null,
    readOnly: Boolean? = null,
) {
    val defaults = TransactionDefaults()
    globalTransactionOptions.set(
        defaults.copy(
            propagation = propagation ?: defaults.propagation,
            isolation = isolation ?: defaults.isolation,
            timeoutSeconds = timeoutSeconds ?: defaults.timeoutSeconds,
            readOnly = readOnly ?: defaults.readOnly,
        ),
    )
}

/**
 * Set the default transaction options for the current coroutine context.
 *
 * This function is intended to be used in combination with [transaction]. The options not given here are inherited
 * from the defaults already in scope: the enclosing coroutine context's, otherwise the calling thread's, set with
 * [withTransactionOptionsBlocking], otherwise the global ones. Opened without arguments at the start of a coroutine
 * bridged from a thread, it pins the thread's defaults into the coroutine context, so they survive a later dispatcher
 * switch.
 *
 * @param propagation The transaction propagation behavior.
 * @param isolation The transaction isolation level.
 * @param timeoutSeconds The transaction timeout in seconds; `0` means no time is left.
 * @param readOnly Whether the transaction is read-only.
 * @param block The coroutine code to execute.
 * @return The result of executing [block].
 * @since 1.6
 */
public suspend fun <T> withTransactionOptions(
    propagation: TransactionPropagation? = null,
    isolation: TransactionIsolation? = null,
    timeoutSeconds: Int? = null,
    readOnly: Boolean? = null,
    block: suspend () -> T,
): T {
    val currentContext = currentCoroutineContext()
    val current = currentContext[Scoped]?.options ?: localTransactionOptions.get() ?: globalTransactionOptions.get()
    val scoped = TransactionDefaults().copy(
        propagation = propagation ?: current.propagation,
        isolation = isolation ?: current.isolation,
        timeoutSeconds = timeoutSeconds ?: current.timeoutSeconds,
        readOnly = readOnly ?: current.readOnly,
    )
    return withContext(
        Scoped(scoped) +
            sqlLogContext() +
            localTransactionOptions.asContextElement(scoped), // Make the defaults available via the ThreadLocal in case the blocking variant is invoked from suspend context.
    ) { block() }
}

/**
 * Set the default transaction options for the current thread.
 *
 * This function is intended to be used in combination with [transactionBlocking]. A suspending [transaction] or
 * [withTransactionOptions] entered on this thread whose coroutine context carries no scoped options of its own, as one
 * bridged with `runBlocking` does, inherits them as well: a servlet filter that declares a reading request read only
 * here reaches every transaction the request opens, blocking or suspending.
 *
 * @param propagation The transaction propagation behavior.
 * @param isolation The transaction isolation level.
 * @param timeoutSeconds The transaction timeout in seconds; `0` means no time is left.
 * @param readOnly Whether the transaction is read-only.
 * @param block The code to execute.
 * @return The result of executing [block].
 * @since 1.6
 */
public fun <T> withTransactionOptionsBlocking(
    propagation: TransactionPropagation? = null,
    isolation: TransactionIsolation? = null,
    timeoutSeconds: Int? = null,
    readOnly: Boolean? = null,
    block: () -> T,
): T {
    val previous = localTransactionOptions.get()
    val current = previous ?: globalTransactionOptions.get()
    localTransactionOptions.set(
        TransactionDefaults(
            propagation = propagation ?: current.propagation,
            isolation = isolation ?: current.isolation,
            timeoutSeconds = timeoutSeconds ?: current.timeoutSeconds,
            readOnly = readOnly ?: current.readOnly,
        ),
    )
    return try {
        block()
    } finally {
        if (previous == null) localTransactionOptions.remove() else localTransactionOptions.set(previous)
    }
}
