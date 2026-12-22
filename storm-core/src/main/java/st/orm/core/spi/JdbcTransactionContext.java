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
package st.orm.core.spi;

import static java.sql.Connection.TRANSACTION_NONE;
import static java.sql.Connection.TRANSACTION_READ_COMMITTED;
import static java.sql.Connection.TRANSACTION_READ_UNCOMMITTED;
import static java.sql.Connection.TRANSACTION_REPEATABLE_READ;
import static java.sql.Connection.TRANSACTION_SERIALIZABLE;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import st.orm.Entity;
import st.orm.IllegalTransactionStateException;
import st.orm.PersistenceException;
import st.orm.TransactionPropagation;
import st.orm.TransactionTimedOutException;
import st.orm.UnexpectedRollbackException;
import st.orm.core.template.impl.RecordingTransactionContext;
import st.orm.core.template.impl.TransactionRecord;

/**
 * A JDBC transaction context implementation that provides lightweight transaction management based on JDBC.
 * This supports various transaction propagation behaviors.
 *
 * <p>Key features:</p>
 * <ul>
 *   <li>Supports all transaction propagation modes</li>
 *   <li>Manages transaction isolation levels and read-only settings</li>
 *   <li>Handles connection lifecycle and savepoint management</li>
 *   <li>Binds all state to the context object rather than a thread, supporting coroutines and virtual
 *   threads</li>
 * </ul>
 *
 * <p>Transaction state management: the context maintains a stack of transaction frames. Each frame tracks the
 * connection, savepoint, and transaction attributes; nested transactions are supported through savepoints; the
 * physical connection is bound lazily, when the first data source touches this context.</p>
 *
 * <p>Connection settings are touched only when requested. A frame that opens a connection states the isolation
 * level and the read-only mode it was given, the read-only mode only when it differs from the mode the connection
 * arrived with, and restores on release what it changed; a frame given no isolation level or no mode makes no
 * call for it at all.</p>
 *
 * <p>A joined frame runs on the owner's connection and changes nothing on it: the isolation level and the
 * read-only mode belong to the transaction that owns the connection, and neither can change once that
 * transaction is open. A joined frame may therefore state the owner's isolation level or a lower one, which the
 * owner's already honours, and is refused when it begins if it states a stricter one, or any level inside an
 * owner running at the database's default, whose level is not known here. The read-only mode is held on
 * Storm's side, so a joined frame that declares read-only has its own writes refused whatever the owner's
 * mode, while a read-write frame inside a read-only owner joins it and is refused on write.</p>
 *
 * <p>A frame is cancelled through the {@link Frame} its handle holds, from any thread: the statement running on the
 * context's connection is stopped, and the frame and the frames above it, which run in its block, refuse every
 * further statement. The block then fails at that statement and rolls back, as a failing block does; a block whose
 * statements all completed before the cancellation arrived completes as usual.</p>
 *
 * <p>What a frame joins, and which frames share a connection, follows from the frame structure alone, decided
 * when the frame begins and independent of what is bound at the time. A frame is transactional by its
 * propagation, with {@code SUPPORTS} taking after its enclosing frame, and a joining propagation joins the
 * enclosing frame only when that frame is transactional. Frames that share a physical transaction, or the
 * absence of one, form a range owned by the frame that opened it: {@code REQUIRES_NEW}, {@code NOT_SUPPORTED}
 * and {@code NEVER} always open their own, and every propagation does when the enclosing frame is not
 * transactional. Binding a data source binds the range the touching frame belongs to, bottom-up, and the data
 * source is checked for consistency within that range only, so a boundary may switch to another data source
 * and the frames beyond it stay unbound until their own first touch.</p>
 *
 * @see TransactionPropagation for supported transaction propagation modes
 * @since 1.13
 */
public final class JdbcTransactionContext implements TransactionContext, RecordingTransactionContext {

    private static final Logger LOGGER = LoggerFactory.getLogger("st.orm.transaction");

    private static final long NANOS_PER_SECOND = 1_000_000_000L;

    /** The source of the numbers that name transaction frames in log lines. */
    private static final AtomicLong FRAME_IDS = new AtomicLong();

    /**
     * The state of one transaction frame.
     *
     * <p>Joined REQUIRED/SUPPORTS/MANDATORY frames share the same entity-cache map instance for identity
     * stability. NESTED also shares the map (same connection), but on savepoint rollback the map is cleared to
     * avoid stale state.</p>
     */
    private final class TransactionState implements Frame {
        final TransactionPropagation propagation;
        final @Nullable Integer isolationLevel;
        final @Nullable Integer timeoutSeconds;
        final @Nullable Boolean readOnly;
        // Position on the stack, the frame that owns this frame's physical transaction range (this frame when it
        // opens its own connection), and whether the frame runs inside a transaction. All three follow from the
        // frame structure and are fixed when the frame begins.
        final int index;
        final int ownerIndex;
        final boolean transactional;
        // Names the frame in log lines; a counter is unique within the JVM, which is all a log line needs, and costs
        // nothing where a random identifier would draw on the secure random source for every transaction.
        final long transactionId = FRAME_IDS.incrementAndGet();
        // Guards lazy connection binding: two threads (e.g. a coroutine resumption racing a task) must not
        // assign different connections to the same state. A lock rather than synchronized, so JDBC calls do
        // not pin virtual threads.
        final ReentrantLock bindLock = new ReentrantLock();
        @Nullable DataSource dataSource;
        volatile @Nullable Connection connection;
        boolean ownsConnection;
        // Set when this frame opens a physical transaction, cleared when the template takes it to run the
        // dialect's transaction-opening statements.
        boolean freshTransaction;
        @Nullable Integer originalIsolationLevel;
        @Nullable Boolean originalReadOnly;
        @Nullable Boolean originalAutoCommit;
        @Nullable Savepoint savepoint;
        boolean rollbackOnly;
        boolean rollbackInherited;
        // Set from any thread; read by the frame's own thread before a statement runs and when the frame completes.
        volatile boolean cancelled;
        @Nullable Long deadlineNanos;
        // The record of this frame's transaction, taken with the connection while transactions are recorded and
        // released with it.
        @Nullable TransactionRecord transactionRecord;
        Map<Class<?>, EntityCache<?, ?>> entityCacheMap = new HashMap<>();

        TransactionState(TransactionPropagation propagation,
                         @Nullable Integer isolationLevel,
                         @Nullable Integer timeoutSeconds,
                         @Nullable Boolean readOnly,
                         int index,
                         int ownerIndex,
                         boolean transactional) {
            this.propagation = propagation;
            this.isolationLevel = isolationLevel;
            this.timeoutSeconds = timeoutSeconds;
            this.readOnly = readOnly;
            this.index = index;
            this.ownerIndex = ownerIndex;
            this.transactional = transactional;
        }

        boolean ownsRange() {
            return index == ownerIndex;
        }

        @Override
        public void cancel() {
            cancelled = true;
            connectionGuard.cancel();
        }

        String timeoutDescription() {
            return "isolation=" + isolationName(isolationLevel) + ", timeout="
                    + (timeoutSeconds == null ? "<none>" : timeoutSeconds + "s");
        }

        /**
         * Returns the seconds left until the frame's deadline, rounded up, so {@code 0} means the deadline has
         * passed rather than that less than a second is left; {@code null} when the frame has no deadline.
         */
        @Nullable
        Integer remainingSeconds() {
            if (deadlineNanos == null) {
                return null;
            }
            long remaining = deadlineNanos - nowNanos();
            if (remaining <= 0L) {
                return 0;
            }
            if (remaining >= (long) Integer.MAX_VALUE * NANOS_PER_SECOND) {
                return Integer.MAX_VALUE;
            }
            return (int) ((remaining + NANOS_PER_SECOND - 1) / NANOS_PER_SECOND);
        }
    }

    private final List<TransactionState> stack = new ArrayList<>();
    private final ConnectionGuard connectionGuard = new ConnectionGuard();

    private static long nowNanos() {
        return System.nanoTime();
    }

    private static long deadlineFromNow(int timeoutSeconds) {
        return nowNanos() + (long) timeoutSeconds * NANOS_PER_SECOND;
    }

    private static String isolationName(@Nullable Integer isolation) {
        if (isolation == null) {
            return "DEFAULT";
        }
        return switch (isolation) {
            case TRANSACTION_NONE -> "NONE";
            case TRANSACTION_READ_UNCOMMITTED -> "READ_UNCOMMITTED";
            case TRANSACTION_READ_COMMITTED -> "READ_COMMITTED";
            case TRANSACTION_REPEATABLE_READ -> "REPEATABLE_READ";
            case TRANSACTION_SERIALIZABLE -> "SERIALIZABLE";
            default -> "UNKNOWN (" + isolation + ")";
        };
    }

    /**
     * Refuses a joining frame that states a stricter isolation level than the transaction it joins runs at. The
     * level belongs to the transaction owning the connection and cannot change once that transaction is open, so
     * a frame stating a higher level would run below what it declares without a signal; a lower or equal level is
     * honoured by what the owner already has. An owner that states no level runs at the database's default,
     * which is not known here, so any level stated inside it is refused as well.
     */
    private static void refuseStricterIsolation(TransactionPropagation propagation,
                                                @Nullable Integer isolation,
                                                @Nullable Integer ownerIsolation) {
        if (isolation == null) {
            return;
        }
        if (ownerIsolation == null) {
            throw new IllegalTransactionStateException(("A %s block states %s isolation but joins a transaction running at the " +
                    "database's default isolation level, which is not known to be as strict; the isolation level " +
                    "belongs to the transaction owning the connection and cannot change once it is open. State the " +
                    "level on the transaction it joins, open the block with REQUIRES_NEW for a transaction of its " +
                    "own, or leave its isolation unstated.").formatted(propagation, isolationName(isolation)));
        }
        if (isolation > ownerIsolation) {
            throw new IllegalTransactionStateException(("A %s block states %s isolation but joins a %s transaction; the isolation " +
                    "level belongs to the transaction owning the connection and cannot change once it is open. State " +
                    "at least %s on the transaction it joins, open the block with REQUIRES_NEW for a transaction of " +
                    "its own, or leave its isolation unstated.").formatted(propagation, isolationName(isolation),
                    isolationName(ownerIsolation), isolationName(isolation)));
        }
    }

    private TransactionState currentState() {
        if (stack.isEmpty()) {
            throw new IllegalStateException("No transaction active.");
        }
        return stack.getLast();
    }

    @Nullable
    private TransactionState lastOrNull() {
        return stack.isEmpty() ? null : stack.getLast();
    }

    /**
     * Whether the given frame or a frame enclosing it was cancelled. The frames above a cancelled frame run in its
     * block, so they are cancelled with it. Read before a statement runs, on the frame's own thread.
     */
    private boolean cancelled(TransactionState state) {
        for (int i = state.index; i >= 0; i--) {
            if (stack.get(i).cancelled) {
                return true;
            }
        }
        return false;
    }

    @Override
    public Optional<String> describe() {
        var state = lastOrNull();
        return Optional.ofNullable(state == null ? null : state.timeoutDescription());
    }

    @Override
    public boolean isDeadlineExpired() {
        var state = lastOrNull();
        if (state == null) {
            return false;
        }
        Integer remaining = state.remainingSeconds();
        return remaining != null && remaining == 0;
    }

    /**
     * Obtains a JDBC connection for the current transaction, creating or reusing one based on the transaction
     * propagation rules.
     *
     * <p>Connections are expected to arrive from the data source in auto-commit mode.</p>
     *
     * @param dataSource the data source to get the connection from.
     * @return the JDBC connection.
     * @throws PersistenceException if the connection cannot be obtained.
     */
    public Connection getConnection(DataSource dataSource) {
        return getConnection(dataSource, false);
    }

    /**
     * Obtains a JDBC connection for the current transaction, creating or reusing one based on the transaction
     * propagation rules.
     *
     * <p>The {@code manualCommitConnections} declaration selects which arrival state is correct for connections
     * freshly obtained from the data source; the arrival state is verified in both directions, so a wrong
     * declaration fails fast rather than silently corrupting transaction semantics. In declared mode the
     * transactional path performs no auto-commit flips and releases connections in their arrived state.</p>
     *
     * @param dataSource the data source to get the connection from.
     * @param manualCommitConnections whether the data source is declared to hand out connections with
     * auto-commit disabled.
     * @return the JDBC connection.
     * @throws PersistenceException if the connection cannot be obtained.
     * @since 1.14
     */
    public Connection getConnection(DataSource dataSource, boolean manualCommitConnections) {
        useDataSource(dataSource, manualCommitConnections);
        return currentState().connection;
    }

    @Override
    public @Nullable TransactionRecord transactionRecord() {
        var state = lastOrNull();
        return state == null ? null : stack.get(state.ownerIndex).transactionRecord;
    }

    @Override
    public ConnectionGuard connectionGuard() {
        return connectionGuard;
    }

    /**
     * Returns the current active connection, or {@code null} when no connection is bound.
     */
    @Nullable
    public Connection currentConnection() {
        var state = lastOrNull();
        return state == null ? null : state.connection;
    }

    /**
     * Returns true if the transaction has repeatable-read semantics: the isolation level is
     * {@code REPEATABLE_READ} or higher. When the isolation level is not explicitly set, the database default is
     * used; since most databases default to {@code READ_COMMITTED}, this returns false so fresh data is fetched
     * on each read. The level is that of the frame owning the physical transaction, since a joined frame runs on
     * its connection and the level it declares is never applied there; a frame outside a transaction reads no
     * snapshot, whatever it declares.
     */
    @Override
    public boolean isRepeatableRead() {
        var owner = stack.get(currentState().ownerIndex);
        if (!owner.transactional || owner.isolationLevel == null) {
            return false;
        }
        return owner.isolationLevel >= TRANSACTION_REPEATABLE_READ;
    }

    @Override
    public boolean isReadOnly() {
        var state = lastOrNull();
        if (state == null) {
            return false;
        }
        var owner = stack.get(state.ownerIndex);
        if (!owner.transactional) {
            return false;
        }
        // The owner's mode is the connection's. A joined frame that declares read-only never reaches the
        // connection, but its declaration is a promise about its own body, the frames it encloses included, so
        // a write issued inside it is refused whatever the owner's mode.
        for (int i = state.ownerIndex; i <= state.index; i++) {
            if (Boolean.TRUE.equals(stack.get(i).readOnly)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean isTransactionReadOnly() {
        var state = lastOrNull();
        if (state == null) {
            return false;
        }
        // The owner's mode is the connection's and holds until the transaction ends. A joined frame that declares
        // read-only holds its promise for its own body only, so the transaction accepts a write after it.
        var owner = stack.get(state.ownerIndex);
        return owner.transactional && Boolean.TRUE.equals(owner.readOnly);
    }

    @Override
    public boolean beginsTransaction() {
        var state = lastOrNull();
        if (state == null) {
            return false;
        }
        var owner = stack.get(state.ownerIndex);
        if (!owner.freshTransaction) {
            return false;
        }
        owner.freshTransaction = false;
        return true;
    }

    @SuppressWarnings("unchecked")
    @Override
    public EntityCache<? extends Entity<?>, ?> entityCache(Class<? extends Entity<?>> entityType,
                                                           CacheRetention retention) {
        RowIdentity.requireEntityType(entityType);
        return (EntityCache<? extends Entity<?>, ?>) EntityCacheImpl.entityCache(
                currentState().entityCacheMap, entityType, retention);
    }

    @SuppressWarnings("unchecked")
    @Override
    public EntityCache<? extends Entity<?>, ?> getEntityCache(Class<? extends Entity<?>> entityType) {
        RowIdentity.requireEntityType(entityType);
        var cache = (EntityCache<? extends Entity<?>, ?>) currentState().entityCacheMap.get(entityType);
        if (cache == null) {
            throw new IllegalStateException("No entity cache exists for " + entityType.getName() + ".");
        }
        return cache;
    }

    @SuppressWarnings("unchecked")
    @Nullable
    @Override
    public EntityCache<? extends Entity<?>, ?> findEntityCache(Class<? extends Entity<?>> entityType) {
        RowIdentity.requireEntityType(entityType);
        return (EntityCache<? extends Entity<?>, ?>) currentState().entityCacheMap.get(entityType);
    }

    /**
     * Clears all entity caches associated with this transaction context.
     */
    @Override
    public void clearAllEntityCaches() {
        currentState().entityCacheMap.values().forEach(EntityCache::clear);
    }

    @SuppressWarnings("unchecked")
    @Override
    public <T> Decorator<T> getDecorator(Class<T> resourceType) {
        if (resourceType != PreparedStatement.class) {
            return resource -> resource; // No-op.
        }
        return resource -> {
            var preparedStatement = (PreparedStatement) resource;
            var state = currentState();
            Integer remaining = state.remainingSeconds();
            // A frame past its deadline completes with a timeout whatever its statements do, so a statement it
            // issues now is refused before it runs: in a transaction its work could only be rolled back, and
            // outside one it would be committed by a block that reports failure.
            if (remaining != null && remaining == 0) {
                throw new TransactionTimedOutException(
                        "Did not complete within timeout [" + state.timeoutDescription() + "].");
            }
            // A cancelled frame has no further interest in its work, so a statement it issues now is refused the
            // same way.
            if (cancelled(state)) {
                throw new PersistenceException("Transaction was cancelled, so no further statement runs in it.");
            }
            // An interrupted thread states the same lack of interest; the flag is read, not cleared, so the
            // thread's own handling of the interrupt is unaffected.
            if (Thread.currentThread().isInterrupted()) {
                throw new PersistenceException("The thread running the transaction was interrupted, so no further statement runs in it.");
            }
            // The statement may take the time left until the deadline, or the static seconds without one.
            Integer seconds = remaining != null ? remaining : state.timeoutSeconds;
            if (seconds != null && seconds > 0) {
                try {
                    preparedStatement.setQueryTimeout(seconds);
                } catch (SQLException e) {
                    throw new PersistenceException("Failed to set query timeout.", e);
                }
            }
            connectionGuard.running(preparedStatement);
            return resource;
        };
    }

    /**
     * Begins a transaction frame with the specified attributes.
     *
     * <p>The physical connection is bound lazily, when the first data source touches this context via
     * {@code useDataSource}. The frame is finished with {@link #complete(boolean)}.</p>
     *
     * <p>Whether the frame runs inside a transaction, and which frame owns its physical transaction range, are
     * decided here from the enclosing frame, so {@code MANDATORY} and {@code NEVER} are checked against the
     * transaction the enclosing block declares rather than against whatever it has bound so far.</p>
     *
     * @return the frame, through which the handle that began it cancels it.
     * @throws IllegalTransactionStateException if the propagation is {@code MANDATORY} and no enclosing transaction
     * exists, {@code NEVER} and one does, or the frame joins a transaction and states a stricter isolation level than
     * that transaction runs at.
     */
    public Frame begin(TransactionPropagation propagation,
                       @Nullable Integer isolation,
                       @Nullable Integer timeoutSeconds,
                       @Nullable Boolean readOnly) {
        var enclosing = lastOrNull();
        boolean enclosingTransactional = enclosing != null && enclosing.transactional;
        int index = stack.size();
        boolean transactional = switch (propagation) {
            case REQUIRED, REQUIRES_NEW, NESTED -> true;
            case MANDATORY -> {
                if (!enclosingTransactional) {
                    throw new IllegalTransactionStateException("No existing transaction for MANDATORY propagation.");
                }
                yield true;
            }
            case NEVER -> {
                if (enclosingTransactional) {
                    throw new IllegalTransactionStateException("Existing transaction found for NEVER propagation.");
                }
                yield false;
            }
            case SUPPORTS -> enclosingTransactional;
            case NOT_SUPPORTED -> false;
        };
        int ownerIndex = switch (propagation) {
            case REQUIRES_NEW, NOT_SUPPORTED, NEVER -> index;
            // A joining propagation shares the enclosing frame's range when that frame is transactional; inside
            // a non-transactional frame it opens its own, a transaction or a plain connection as its own
            // transactionality says.
            case REQUIRED, SUPPORTS, MANDATORY, NESTED -> enclosingTransactional ? enclosing.ownerIndex : index;
        };
        if (ownerIndex != index) {
            refuseStricterIsolation(propagation, isolation, stack.get(ownerIndex).isolationLevel);
        }
        var state = new TransactionState(propagation, isolation, timeoutSeconds, readOnly, index, ownerIndex,
                transactional);
        if (LOGGER.isDebugEnabled()) {
            LOGGER.debug("""
                    Starting transaction ({}):
                        propagation: {}
                        isolation: {}
                        timeout: {}
                        readOnly: {}""",
                    state.transactionId, propagation, isolationName(isolation),
                    timeoutSeconds == null ? "<no timeout>" : timeoutSeconds + " second(s)", readOnly);
        }
        state.deadlineNanos = timeoutSeconds == null ? null : deadlineFromNow(timeoutSeconds);
        stack.add(state);
        return state;
    }

    /**
     * Completes the current transaction frame.
     *
     * <p>When {@code rollback} is {@code true}, the frame rolls back and any rollback failure is suppressed so
     * the caller can surface the original error. Otherwise the frame commits; the commit path detects timeouts
     * and rollback-only marks and rolls back instead, throwing accordingly.</p>
     *
     * @param rollback whether the transactional work failed and the frame must be rolled back.
     */
    public void complete(boolean rollback) {
        if (rollback) {
            if (LOGGER.isTraceEnabled()) {
                var state = lastOrNull();
                LOGGER.trace("Transaction failed ({}).", state == null ? null : state.transactionId);
            }
            rollback(true); // Suppress any rollback exception to ensure handling of exception.
        } else {
            // Let commit detect timeout or rollback-only.
            commit();
        }
    }

    /**
     * Whether the current transaction is marked for rollback-only.
     */
    public boolean isRollbackOnly() {
        var state = lastOrNull();
        return state != null && state.rollbackOnly;
    }

    /**
     * Marks the current transaction so that it will roll back on completion.
     */
    public void setRollbackOnly() {
        var currentState = currentState();
        LOGGER.debug("Marking transaction for rollback ({}).", currentState.transactionId);
        currentState.rollbackOnly = true;
        currentState.rollbackInherited = false; // Reset inherited flag, if applicable.
        // Do NOT propagate from NESTED (savepoint) scopes and do NOT propagate from owners (outermost or
        // REQUIRES_NEW).
        if (currentState.propagation == TransactionPropagation.NESTED || currentState.ownsRange()) {
            return;
        }
        markRangeRollbackOnly(currentState);
    }

    /**
     * Marks the joined frames beneath the given frame rollback-only, up to and including the frame that owns
     * the physical transaction, stopping at a NESTED boundary because a savepoint scope settles on its own.
     */
    private void markRangeRollbackOnly(TransactionState from) {
        for (int i = from.index - 1; i >= from.ownerIndex; i--) {
            var state = stack.get(i);
            if (state.propagation == TransactionPropagation.NESTED) {
                break; // Do not cross NESTED boundary.
            }
            state.rollbackOnly = true;
            state.rollbackInherited = true; // Indicates caller-triggered.
        }
    }

    /**
     * Binds the physical transaction range the current frame belongs to, from its owner up to the current frame,
     * to the given data source. Frames beyond the owner belong to another range: they are neither bound nor
     * consulted, so a boundary such as {@code REQUIRES_NEW} may run against a different data source than the
     * block that encloses it, and an enclosing frame that has not been touched yet binds on its own first touch.
     */
    private void useDataSource(DataSource dataSource, boolean manualCommitConnections) {
        var current = currentState();
        for (int i = current.ownerIndex; i < stack.size(); i++) {
            var state = stack.get(i);
            if (state.connection != null) {
                // Already bound: the frames of one range share one connection, so they share one data source.
                if (state.dataSource != dataSource) {
                    throw new PersistenceException(
                            "Incompatible DataSource: " + dataSource + " but already using " + state.dataSource + ".");
                }
                continue;
            }
            if (state.ownsRange()) {
                if (state.transactional) {
                    openNewTransaction(state, dataSource, manualCommitConnections);
                } else {
                    openConnection(state, dataSource, manualCommitConnections); // Non-transactional.
                }
                continue;
            }
            // A joined frame: the enclosing frame is in the same range and, walking bottom-up, bound by now.
            var outer = stack.get(i - 1);
            if (state.propagation == TransactionPropagation.NESTED) {
                openNestedTransaction(state, outer, dataSource);
            } else {
                joinOuterTransaction(state, outer);
            }
        }
    }

    private void openNestedTransaction(TransactionState state,
                                       TransactionState outer,
                                       DataSource dataSource) {
        if (outer.dataSource != dataSource) {
            throw new PersistenceException(
                    "Incompatible DataSource: expected " + outer.dataSource + ", got " + dataSource + ".");
        }
        try {
            var outerConnection = outer.connection;
            var savepoint = outerConnection.setSavepoint();
            LOGGER.debug("Creating nested transaction with savepoint {} on {} ({}).",
                    savepoint, outerConnection, state.transactionId);
            state.connection = outerConnection;
            state.dataSource = dataSource;
            state.savepoint = savepoint;
            state.ownsConnection = false;
            // Share caches since this is the same JDBC connection/transaction. If we roll back to this
            // savepoint, we will clear the shared cache to avoid stale state. The connection settings are not
            // captured: close() only restores settings on frames that own the connection.
            state.entityCacheMap = outer.entityCacheMap;
            Long innerRequested = state.timeoutSeconds == null ? null : deadlineFromNow(state.timeoutSeconds);
            if (outer.deadlineNanos == null && innerRequested == null) {
                state.deadlineNanos = null;
            } else if (outer.deadlineNanos == null) {
                state.deadlineNanos = innerRequested;
            } else if (innerRequested == null) {
                state.deadlineNanos = outer.deadlineNanos;
            } else {
                state.deadlineNanos = Math.min(outer.deadlineNanos, innerRequested);
            }
        } catch (SQLException e) {
            throw new PersistenceException("Failed to create savepoint.", e);
        }
    }

    /**
     * Commits the current transaction block. If nested, releases the savepoint; if outermost (or REQUIRES_NEW),
     * commits and closes; if joined REQUIRED, just restores settings.
     */
    private void commit() {
        var current = currentState();
        boolean expired = current.deadlineNanos != null && nowNanos() >= current.deadlineNanos;
        if (current.rollbackOnly || expired) {
            rollback(false);
            return;
        }
        var state = popState();
        var connection = state.connection;
        // If no connection was ever used, still enforce timeout deterministically.
        if (connection == null) {
            boolean expiredAfter = state.deadlineNanos != null && nowNanos() >= state.deadlineNanos;
            if (expiredAfter) {
                throw new TransactionTimedOutException(
                        "Did not complete within timeout [" + state.timeoutDescription() + "].");
            }
            return;
        }
        try {
            if (state.savepoint != null) {
                LOGGER.debug("Committing nested scope; releasing savepoint {} on {} ({}).",
                        state.savepoint, connection, state.transactionId);
                connection.releaseSavepoint(state.savepoint);
            } else if (state.ownsConnection) {
                LOGGER.debug("Committing transaction on {} ({}).", connection, state.transactionId);
                try {
                    if (!connection.getAutoCommit()) {
                        connection.commit();
                    }
                } finally {
                    // Always return the connection to the pool — even if commit() threw — so the pool does not
                    // retain a connection in a different state than it handed out (which would fail the
                    // arrival-state precondition on the next openNewTransaction()).
                    try {
                        close(connection, state);
                    } catch (SQLException closeException) {
                        LOGGER.warn("Failed to close connection after commit ({}).", state.transactionId, closeException);
                    }
                }
            }
            // else: joined REQUIRED: nothing to do yet.
        } catch (SQLException e) {
            throw new PersistenceException("Commit failed.", e);
        }
    }

    /**
     * Rolls back the current transaction frame.
     */
    private void rollback(boolean suppressException) {
        var state = popState();
        boolean expired = state.deadlineNanos != null && nowNanos() >= state.deadlineNanos;
        var connection = state.connection;
        try {
            if (state.savepoint != null && connection != null) {
                LOGGER.debug("Rolling back to savepoint {} on {} ({}).", state.savepoint, connection, state.transactionId);
                connection.rollback(state.savepoint);
                // We shared the cache map with the outer scope. After savepoint rollback, cached entities can
                // be inconsistent with the DB state. Invalidate the cache for the remainder of the outer
                // transaction.
                var outer = lastOrNull();
                if (outer != null) {
                    outer.entityCacheMap.clear();
                }
            } else if (state.ownsConnection && connection != null) {
                LOGGER.debug("Rolling back transaction on {} ({}).", connection, state.transactionId);
                try {
                    if (!connection.getAutoCommit()) {
                        connection.rollback();
                    }
                } finally {
                    // Always return the connection to the pool — even if rollback() threw — so the pool does
                    // not retain a connection in a different state than it handed out (which would fail the
                    // arrival-state precondition on the next openNewTransaction()).
                    try {
                        close(connection, state);
                    } catch (SQLException closeException) {
                        LOGGER.warn("Failed to close connection after rollback ({}).", state.transactionId, closeException);
                    }
                }
            } else if (!state.ownsRange()) {
                // A joined frame, bound or not: its failure dooms the physical transaction it belongs to.
                LOGGER.debug("Marking transaction for rollback ({}).", state.transactionId);
                markRangeRollbackOnly(state);
            }
            // else: an owner that never bound a connection; nothing physical happened, and the frames beyond
            // it belong to another range.
        } catch (SQLException e) {
            if (!suppressException) {
                throw new PersistenceException("Rollback failed.", e);
            }
        }
        if (!suppressException && expired) {
            throw new TransactionTimedOutException(
                    "Did not complete within timeout [" + state.timeoutDescription() + "].");
        }
        if (!suppressException && state.rollbackInherited) {
            throw new UnexpectedRollbackException("Transaction was marked rollback-only by a joined scope.");
        }
    }

    /**
     * Restores the connection's state and closes it. The connection is closed even when restoring its state fails,
     * so a pool always gets it back. A connection that is closed already, such as one the database or the network
     * dropped, has no state left to restore.
     */
    private void close(Connection connection, TransactionState state) throws SQLException {
        try {
            if (!connection.isClosed()) {
                if (state.originalIsolationLevel != null) {
                    connection.setTransactionIsolation(state.originalIsolationLevel);
                }
                if (state.originalReadOnly != null) {
                    connection.setReadOnly(state.originalReadOnly);
                }
                // Restore auto-commit only when this frame changed it, so the pool gets the connection back in its
                // arrived state: auto-commit for regular pools, manual-commit for declared pools.
                if (state.originalAutoCommit != null) {
                    connection.setAutoCommit(state.originalAutoCommit);
                }
            }
        } finally {
            try {
                connection.close();
            } finally {
                if (state.transactionRecord != null) {
                    state.transactionRecord.released();
                }
            }
        }
    }

    private TransactionState popState() {
        if (stack.isEmpty()) {
            throw new IllegalStateException("No transaction active.");
        }
        return stack.removeLast();
    }

    /**
     * Opens a fresh JDBC connection for REQUIRED (when no outer) or REQUIRES_NEW.
     */
    private void openNewTransaction(TransactionState state, DataSource dataSource, boolean manualCommitConnections) {
        // Lock the TransactionState so that only one thread can initialize its connection. Without this, two
        // threads could race to assign different connections (or tx modes) to the same state. Ensuring a
        // single, consistent connection instance lets downstream logic detect and fail fast on concurrent
        // access within the same transaction.
        if (state.connection != null) {
            return;
        }
        state.bindLock.lock();
        try {
            if (state.connection != null) {
                return;
            }
            LOGGER.trace("Opening new transaction ({}).", state.transactionId);
            Connection connection;
            try {
                connection = dataSource.getConnection();
            } catch (SQLException e) {
                throw new PersistenceException("Failed to open transaction.", e);
            }
            LOGGER.trace("Obtained connection {} ({}).", connection, state.transactionId);
            verifyArrivedAutoCommitState(connection, manualCommitConnections);
            try {
                // Only read and change the connection settings when explicitly requested: reading the isolation
                // level can cost a round trip on some drivers, and close() restores (another round trip) only what
                // was captured here.
                if (state.isolationLevel != null) {
                    state.originalIsolationLevel = connection.getTransactionIsolation();
                    connection.setTransactionIsolation(state.isolationLevel);
                }
                // The read-only mode is stated only when it differs from the mode the connection arrived with:
                // a driver that carries the flag to the server spends a round trip on every change, so a mode
                // the connection already has is left alone and nothing is restored for it on close().
                if (state.readOnly != null) {
                    boolean arrivedReadOnly = connection.isReadOnly();
                    if (arrivedReadOnly != state.readOnly) {
                        connection.setReadOnly(state.readOnly);
                        state.originalReadOnly = arrivedReadOnly;
                    }
                }
                // A declared manual-commit pool hands the connection out with auto-commit already disabled (the
                // arrival state is verified above), so the transactional path performs no flips and the
                // connection is released in its arrived state.
                if (!manualCommitConnections) {
                    connection.setAutoCommit(false);
                    state.originalAutoCommit = true;
                }
            } catch (SQLException e) {
                closeQuietly(connection, state.transactionId);
                throw new PersistenceException("Failed to open transaction.", e);
            }
            state.dataSource = dataSource;
            state.ownsConnection = true;
            state.freshTransaction = true;
            if (state.deadlineNanos == null && state.timeoutSeconds != null) {
                state.deadlineNanos = deadlineFromNow(state.timeoutSeconds);
            }
            state.transactionRecord = TransactionRecord.take(false);
            state.connection = connection;
        } finally {
            state.bindLock.unlock();
        }
    }

    /**
     * Opens a non-transactional connection (auto-commit).
     */
    private void openConnection(TransactionState state, DataSource dataSource, boolean manualCommitConnections) {
        // Lock the TransactionState so that only one thread can initialize its connection; see
        // openNewTransaction for the rationale.
        if (state.connection != null) {
            return;
        }
        state.bindLock.lock();
        try {
            if (state.connection != null) {
                return;
            }
            LOGGER.trace("Opening connection ({}).", state.transactionId);
            Connection connection;
            try {
                connection = dataSource.getConnection();
            } catch (SQLException e) {
                throw new PersistenceException("Failed to open connection.", e);
            }
            LOGGER.trace("Obtained connection {} ({}).", connection, state.transactionId);
            verifyArrivedAutoCommitState(connection, manualCommitConnections);
            // Non-transactional scopes execute each statement in auto-commit mode. On a declared manual-commit
            // pool the connection arrives with auto-commit disabled, so auto-commit is enabled for the scope and
            // restored to the arrived state before the connection is released; leaving it disabled would let the
            // pool roll back uncommitted statements on release, silently losing writes.
            if (manualCommitConnections) {
                try {
                    connection.setAutoCommit(true);
                    state.originalAutoCommit = false;
                } catch (SQLException e) {
                    closeQuietly(connection, state.transactionId);
                    throw new PersistenceException("Failed to open connection.", e);
                }
            }
            state.dataSource = dataSource;
            state.ownsConnection = true;
            // Non-transactional: deadline is not meaningful (no commit), but the decorator still uses
            // remainingSeconds().
            state.deadlineNanos = state.timeoutSeconds == null ? null : deadlineFromNow(state.timeoutSeconds);
            state.connection = connection;
        } finally {
            state.bindLock.unlock();
        }
    }

    /**
     * Verifies that a connection freshly obtained from a data source arrived in the declared auto-commit state,
     * closing the connection and failing fast on a mismatch.
     *
     * <p>An undeclared template requires auto-commit arrivals: a connection arriving with auto-commit disabled
     * is indistinguishable from a connection carrying an unfinished transaction, and silently adopting it would
     * let Storm commit or roll back work it does not own. A declared template requires manual-commit arrivals
     * for the same reason in the opposite direction: a trusted-but-wrong declaration would commit transactional
     * work per statement and turn rollback into a no-op. The declaration only selects which arrival state is
     * correct; misconfiguration stays loud in every combination.</p>
     */
    static void verifyArrivedAutoCommitState(Connection connection, boolean manualCommitConnections) {
        boolean autoCommit;
        try {
            autoCommit = connection.getAutoCommit();
        } catch (SQLException e) {
            closeQuietly(connection, null);
            throw new PersistenceException("Failed to determine the auto-commit state of the connection.", e);
        }
        if (autoCommit == manualCommitConnections) {
            closeQuietly(connection, null);
            if (manualCommitConnections) {
                throw new PersistenceException("""
                        Connection returned from DataSource arrived in auto-commit mode, but the template \
                        declares manual-commit connections. Remove the manualCommitConnections declaration, or \
                        configure the pool to hand out manual-commit connections.""");
            }
            throw new PersistenceException("""
                    Connection returned from DataSource must be in auto-commit mode, but arrived with \
                    auto-commit disabled. Either the pool is configured for manual-commit connections, or the \
                    connection carries an unfinished transaction. Configure the pool to hand out auto-commit \
                    connections, or declare the pool's mode via \
                    ORMTemplate.builder(dataSource).manualCommitConnections() if manual-commit connections are \
                    intended.""");
        }
    }

    private static void closeQuietly(Connection connection, @Nullable Long transactionId) {
        try {
            connection.close();
        } catch (SQLException e) {
            LOGGER.warn("Failed to close connection after failed open ({}).", transactionId, e);
        }
    }

    /**
     * Joins an existing transaction.
     */
    private void joinOuterTransaction(TransactionState state, TransactionState outer) {
        LOGGER.debug("Joining transaction ({} -> {}).", state.transactionId, outer.transactionId);
        var connection = outer.connection;
        if (connection == null) {
            throw new PersistenceException("No outer connection to join.");
        }
        state.dataSource = outer.dataSource;
        state.ownsConnection = false;
        // Share the entity cache map with the transaction we joined. The connection settings are not
        // captured: close() only restores settings on frames that own the connection.
        state.entityCacheMap = outer.entityCacheMap;
        Long innerRequested = state.timeoutSeconds == null ? null : deadlineFromNow(state.timeoutSeconds);
        if (outer.deadlineNanos == null && innerRequested == null) {
            // Keep any deadline already set when the frame began.
        } else if (outer.deadlineNanos == null) {
            state.deadlineNanos = innerRequested;
        } else if (innerRequested == null) {
            state.deadlineNanos = outer.deadlineNanos;
        } else {
            state.deadlineNanos = Math.min(outer.deadlineNanos, innerRequested);
        }
        state.connection = connection;
    }
}
