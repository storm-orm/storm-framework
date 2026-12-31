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

import static java.lang.Integer.toHexString;
import static java.lang.System.identityHashCode;
import static java.util.Objects.requireNonNull;
import static java.util.Optional.ofNullable;
import static st.orm.core.template.impl.LazySupplier.lazy;
import static st.orm.core.template.impl.ObjectMapperFactory.columnMismatch;
import static st.orm.core.template.impl.ObjectMapperFactory.getObjectMapper;
import static st.orm.core.template.impl.RecordReflection.getRecordType;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.sql.Blob;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLDataException;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.TimeZone;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.Entity;
import st.orm.NoResultException;
import st.orm.NonUniqueResultException;
import st.orm.PersistenceException;
import st.orm.Ref;
import st.orm.Slice;
import st.orm.SqlTemplateException;
import st.orm.StormConfig;
import st.orm.core.spi.ExternalTransactionProvider;
import st.orm.core.spi.RefFactory;
import st.orm.core.spi.RowIdentity;
import st.orm.core.spi.TransactionTemplateProvider;
import st.orm.core.spi.WeakInterner;
import st.orm.core.template.PreparedQuery;
import st.orm.core.template.Query;
import st.orm.core.template.QueryTemplate;
import st.orm.core.template.SqlDialect;
import st.orm.core.template.SqlTemplate.Parameter;
import st.orm.core.template.impl.CallSiteCapture.BuiltBy;
import st.orm.core.template.impl.JoinedRowReader.CursorValues;
import st.orm.spi.QueryContext;
import st.orm.spi.QueryContext.ExecutionKind;
import st.orm.spi.QueryObserver;
import st.orm.spi.QueryObserver.Observation;
import st.orm.spi.SqlCommenter;
import st.orm.spi.SqlOperation;
import st.orm.spi.StatementOrigin;

@SuppressWarnings("ALL")
class QueryImpl implements Query, KeyedQuery {

    /**
     * The template-scoped services and statement metadata shared by a query and the prepared queries derived from it.
     */
    record Environment(QueryTemplate queryTemplate,
                       RefFactory refFactory,
                       TransactionTemplateProvider transactionTemplateProvider,
                       QueryObserver queryObserver,
                       Function<Throwable, RuntimeException> exceptionTransformer,
                       SqlOperation operation,
                       boolean upsert,
                       @Nullable Class<? extends Data> dataType,
                       FetchPlan fetchPlan,
                       List<List<Integer>> cursorColumns,
                       @Nullable String statementText,
                       StatementOrigin origin,
                       long shapeId,
                       List<Parameter> parameters,
                       @Nullable SqlCommenter sqlCommenter,
                       List<String> advisories,
                       @Nullable IndexUsage indexUsage,
                       @Nullable DataSource dataSource,
                       List<ExternalTransactionProvider> externalTransactionProviders,
                       SqlDialect dialect,
                       StormConfig config) {

        /**
         * Returns the references to resolve while mapping rows into the given type.
         *
         * <p>The plan widened the select list of the statement's own data type, so it only applies when the caller
         * reads the rows back as that type. Reading the same statement as anything else, a primary key for a ref
         * stream in particular, consumes the columns by that type's own shape.</p>
         */
        FetchPlan fetchPlanFor(Class<?> type) {
            return dataType == type ? fetchPlan : FetchPlan.NONE;
        }
    }

    /** The cursor of a read that takes nothing from a row but its result. */
    private static final Class<?>[] NO_CURSOR = new Class<?>[0];

    final Environment environment;
    private final RefFactory refFactory;
    /** Leases the statement the query executes, closed wherever the query closes its statement. */
    private final Function<Boolean, StatementLease> statement;
    private final BindVarsHandle bindVarsHandle;
    private final boolean versionAware;
    private final Class<? extends Data> affectedType;
    private final boolean unsafe;
    private final boolean managed;
    private final int defaultFetchSize;
    private final boolean streamOnlyFetchSize;
    private final boolean streamingRequiresTransaction;
    private final Function<Throwable, RuntimeException> exceptionTransformer;

    QueryImpl(Environment environment,
              Function<Boolean, StatementLease> statement,
              @Nullable BindVarsHandle bindVarsHandle,
              @Nullable Class<? extends Data> affectedType,
              boolean versionAware,
              boolean managed,
              boolean unsafe,
              int defaultFetchSize,
              boolean streamOnlyFetchSize,
              boolean streamingRequiresTransaction) {
        this.environment = environment;
        this.refFactory = environment.refFactory();
        this.statement = statement;
        this.bindVarsHandle = bindVarsHandle;
        this.versionAware = versionAware;
        this.affectedType = affectedType;
        this.managed = managed;
        this.unsafe = unsafe;
        this.defaultFetchSize = defaultFetchSize;
        this.streamOnlyFetchSize = streamOnlyFetchSize;
        this.streamingRequiresTransaction = streamingRequiresTransaction;
        this.exceptionTransformer = environment.exceptionTransformer();
    }

    /**
     * Prepares the query for execution.
     *
     * <p>Queries are normally constructed in a lazy fashion, unlike prepared queries which are constructed eagerly.
     * Prepared queries allow the use of bind variables and enable reading generated keys after row insertion.</p>
     *
     * <p><strong>Note:</strong> The prepared query must be closed after usage to prevent resource leaks. As the prepared
     * query is {@code AutoCloseable}, it is recommended to use it within a {@code try-with-resources} block.</p>
     *
     * @return the prepared query.
     * @throws PersistenceException if the query preparation fails.
     */
    @Override
    public PreparedQuery prepare() {
        return MonitoredResource.wrap(prepared(false));
    }

    /**
     * Prepares the query for a caller that uses and closes it in the same call, as a repository does with the
     * statements it prepares for its own writes; neither the prepared query nor the keys it reads back are watched
     * for a missing close.
     *
     * @return the prepared query.
     * @see ConsumedQueries#prepare(Query)
     */
    PreparedQuery prepareConsumed() {
        return prepared(true);
    }

    private PreparedQueryImpl prepared(boolean consumed) {
        return new PreparedQueryImpl(environment, statement.apply(unsafe), bindVarsHandle, affectedType, versionAware,
                managed, defaultFetchSize, streamOnlyFetchSize, streamingRequiresTransaction, consumed);
    }

    /**
     * Returns a new query that is marked as managed. This indicates that the query is managed by a repository.
     *
     * @return a new query that is marked as managed.
     * @since 1.8
     */
    @Override
    public Query managed() {
        return new QueryImpl(environment, statement, bindVarsHandle, affectedType, versionAware, true, unsafe, defaultFetchSize, streamOnlyFetchSize, streamingRequiresTransaction);
    }

    /**
     * Returns a new query that allows dangerous operations, such as DELETE and UPDATE without a WHERE clause.
     *
     * @return a new query that allows dangerous operations.
     * @since 1.2
     */
    @Override
    public Query unsafe() {
        return new QueryImpl(environment, statement, bindVarsHandle, affectedType, versionAware, managed, true, defaultFetchSize, streamOnlyFetchSize, streamingRequiresTransaction);
    }

    @Override
    public QueryImpl withoutFetchSize() {
        if (defaultFetchSize == 0) {
            return this;
        }
        return new QueryImpl(environment, statement, bindVarsHandle, affectedType, versionAware, managed, unsafe, 0, false, false);
    }

    private StatementLease getStatement() {
        return statement.apply(unsafe);
    }

    private void applyFetchSize(PreparedStatement statement) throws SQLException {
        if (defaultFetchSize != 0) {
            statement.setFetchSize(defaultFetchSize);
        }
    }

    /**
     * Configures the connection for cursor-based streaming when the dialect requires an active transaction.
     *
     * <p>If the connection is in auto-commit mode and the dialect indicates that streaming requires a transaction,
     * auto-commit is disabled to enable cursor-based result batching. The returned {@code Runnable} restores the
     * connection to its original state when the stream is closed.</p>
     *
     * @param statement the prepared statement whose connection to configure.
     * @return a cleanup action that restores auto-commit, or {@code null} if no configuration was needed.
     */
    private @Nullable Runnable configureStreamingTransaction(PreparedStatement statement) {
        if (streamingRequiresTransaction && defaultFetchSize != 0) {
            try {
                var connection = statement.getConnection();
                if (connection.getAutoCommit()) {
                    connection.setAutoCommit(false);
                    return () -> {
                        try {
                            connection.commit();
                            connection.setAutoCommit(true);
                        } catch (SQLException e) {
                            throw new PersistenceException(e);
                        }
                    };
                }
            } catch (SQLException ignore) {
                // Unable to determine or change auto-commit state; proceed without cursor-based streaming.
            }
        }
        return null;
    }

    protected boolean closeStatement() {
        return true;
    }

    /**
     * Notifies the query observer of a starting execution. Observer failures never affect query execution.
     */
    private Observation observe(ExecutionKind kind) {
        return observe(kind, null);
    }

    /**
     * Notifies the query observer of a starting execution of a read that maps its rows to the given type, which
     * says whether the read returns rows of an entity or projection, or computed values such as a count.
     */
    private Observation observe(ExecutionKind kind, @Nullable Class<?> resultType) {
        try {
            var queryObserver = environment.queryObserver();
            var operators = SqlInterceptorManager.localOperators();
            // Whether the statement runs in a transaction: what the slow log needs to decide whether to observe it,
            // and what the context says to whoever records it. Asked only while something could observe, so a
            // statement with every log off pays the volatile reads alone; unasked, it counts as transactional.
            boolean observable = queryObserver != QueryObserver.NOOP || operators != null
                    || SlowStatementLog.active();
            boolean transactional = !observable
                    || TransactionScope.inTransaction(environment.transactionTemplateProvider());
            var advisories = environment.advisories();
            if (unjoined()) {
                // Unlike the rest of the advice, this depends on the thread rather than the statement.
                advisories = Stream.concat(advisories.stream(), Stream.of(Advice.UNJOINED_TRANSACTION.format()))
                        .toList();
            }
            StatementListener.Handle advice = null;
            if (!advisories.isEmpty() && AdviceLog.enabled(advisories)) {
                // Advice is decided when the statement is built; a statement without any costs this test alone.
                // Advice that is reported now is reported when the execution closes, with what it cost.
                advice = AdviceLog.onExecute(new QueryContextImpl(environment.operation(), environment.upsert(), environment.dataType(),
                        kind, environment.statementText(), environment.origin(), environment.shapeId(),
                        transactional, environment.transactionTemplateProvider(), readsRecords(resultType),
                        repositoryCall(), upsertTakesGeneratedKey(), CallSiteCapture.builtBy(),
                        environment.indexUsage(), environment.dataSource()), environment.statementText(), advisories);
            }
            boolean slowLog = SlowStatementLog.observes(transactional);
            if (queryObserver == QueryObserver.NOOP && operators == null && !slowLog && advice == null) {
                // Fast path: skip context creation when nothing is observing.
                return Observation.NOOP;
            }
            var context = new QueryContextImpl(environment.operation(), environment.upsert(), environment.dataType(), kind,
                    environment.statementText(), environment.origin(), environment.shapeId(), transactional,
                    environment.transactionTemplateProvider(), readsRecords(resultType), repositoryCall(),
                    upsertTakesGeneratedKey(), CallSiteCapture.builtBy(), environment.indexUsage(),
                    environment.dataSource());
            var observation = queryObserver == QueryObserver.NOOP
                    ? Observation.NOOP
                    : queryObserver.onExecute(context);
            // A scope times the execution rather than the statement, so it is notified here and closed with it.
            var handles = listen(operators, context, environment.parameters());
            if (slowLog) {
                // The slow log listens the way a scope does, at the same point, for every execution.
                handles = append(handles, SlowStatementLog.onExecute(context, environment.parameters(), environment.dialect(),
                        environment.sqlCommenter(), advisories, environment.indexUsage(),
                        environment.dataSource(), environment.transactionTemplateProvider()));
            }
            if (advice != null) {
                handles = append(handles, advice);
            }
            if (handles == null) {
                return observation;
            }
            return new ListenedObservation(observation, handles);
        } catch (Throwable ignore) {
            return Observation.NOOP;
        }
    }

    /**
     * Returns whether the statement runs outside a transaction that an external transaction manager holds on the
     * thread with a connection of the template's data source: outside every transaction of the template, the
     * statement takes a connection of its own, so it neither reads in that transaction nor commits or rolls back
     * with it. The template names the providers to ask, and names none unless its statements take their connections
     * from the data source itself, so a statement of any other template pays the walk of an empty list; with a
     * provider, a statement pays a test of the thread's transaction state.
     */
    private boolean unjoined() {
        for (var provider : environment.externalTransactionProviders()) {
            if (provider.holdsConnection(requireNonNull(environment.dataSource()))) {
                return !TransactionScope.inTransaction(environment.transactionTemplateProvider());
            }
        }
        return false;
    }

    /**
     * Returns the built-in repository call the statement serves, or {@code null} for none. Asked only while
     * something observes the execution, so a statement with every log off reads no thread-local.
     */
    private @Nullable RepositoryCall repositoryCall() {
        return RepositoryCall.of(environment.operation(), environment.upsert(), managed);
    }

    /** Returns whether the statement is an upsert that draws a generated key value even where it updates. */
    private boolean upsertTakesGeneratedKey() {
        return environment.upsert() && environment.dialect().upsertTakesGeneratedKeyOnUpdate();
    }

    /**
     * Returns whether a read maps its rows to an entity or projection: one to a scalar or a plain record returns
     * computed values, such as a count, or columns picked from the rows. Without a result type, as for a write or an
     * untyped read, it is not known, and counts as a read of records, as the context's default has it.
     */
    private static boolean readsRecords(@Nullable Class<?> resultType) {
        return resultType == null || Data.class.isAssignableFrom(resultType);
    }

    /** Returns the handles with one more, which may be the first. */
    private static StatementListener.Handle[] append(StatementListener.Handle @Nullable [] handles,
                                                     StatementListener.Handle handle) {
        if (handles == null) {
            return new StatementListener.Handle[] {handle};
        }
        var appended = Arrays.copyOf(handles, handles.length + 1);
        appended[handles.length] = handle;
        return appended;
    }

    /**
     * Notifies the listeners scoped to the calling thread that an execution is starting, returning the handles to
     * close when it completes, or {@code null} when no scope listens.
     */
    static StatementListener.Handle[] listen(SqlInterceptorManager.Operator[] operators,
                                                     QueryContext context,
                                                     List<Parameter> parameters) {
        if (operators == null) {
            return null;
        }
        StatementListener.Handle[] handles = null;
        int count = 0;
        for (var operator : operators) {
            var listener = operator.listener();
            if (listener == null) {
                continue;
            }
            if (handles == null) {
                handles = new StatementListener.Handle[operators.length];
            }
            try {
                handles[count++] = listener.onExecute(context, parameters);
            } catch (Throwable ignore) {
                handles[count++] = StatementListener.Handle.NOOP;
            }
        }
        if (handles == null) {
            return null;
        }
        return count == handles.length ? handles : Arrays.copyOf(handles, count);
    }

    /**
     * Observation of an execution a scope listens to, carrying the rows the execution produced or affected.
     *
     * <p>Counting exists on this path alone: with no listener this class is never constructed and no counting
     * wrapper is installed, so an unobserved execution does exactly the work it does without observation.</p>
     */
    static final class ListenedObservation implements Observation {
        private final Observation delegate;
        private final StatementListener.Handle[] handles;
        private boolean executed;
        private long rows;
        private boolean exact = true;

        ListenedObservation(Observation delegate, StatementListener.Handle[] handles) {
            this.delegate = delegate;
            this.handles = handles;
        }

        /**
         * Marks that the statement returned from the database, which is where its database time ends. Called on
         * the executing thread as soon as the execute call returns; a failed execute is marked by the close that
         * reports it, so every handle sees the mark exactly once, before its close.
         */
        void executed() {
            if (executed) {
                return;
            }
            executed = true;
            for (var handle : handles) {
                try {
                    handle.executed();
                } catch (Throwable ignore) {
                    // Scope failures never affect query execution.
                }
            }
        }

        /**
         * Counts one produced row; result sets are consumed sequentially, so a plain field suffices. The count
         * stays a lower bound until the stream reports its end.
         */
        void row() {
            rows++;
            exact = false;
        }

        /** Marks that the stream reached its end, making the counted rows exact. */
        void exhausted() {
            exact = true;
        }

        /** Records the rows the execution produced or affected. */
        void rows(long rows) {
            this.rows = rows;
            this.exact = true;
        }

        /** Records a count a driver reported incompletely, keeping it a lower bound. */
        void rowsAtLeast(long rows) {
            this.rows = rows;
            this.exact = false;
        }

        @Override
        public void error(Throwable throwable) {
            for (var handle : handles) {
                try {
                    handle.error(throwable);
                } catch (Throwable ignore) {
                    // Scope failures never affect query execution.
                }
            }
            delegate.error(throwable);
        }

        @Override
        public void close() {
            executed();
            for (var handle : handles) {
                try {
                    handle.close(rows, exact);
                } catch (Throwable ignore) {
                    // Scope failures never affect query execution.
                }
            }
            delegate.close();
        }
    }

    /** Wraps the spliterator to count the rows the stream produces; installed only when a scope listens. */
    static <T> Spliterator<T> counting(Spliterator<T> spliterator,
                                               ListenedObservation observation) {
        return new Spliterators.AbstractSpliterator<>(spliterator.estimateSize(), spliterator.characteristics()) {
            @Override
            public boolean tryAdvance(Consumer<? super T> action) {
                boolean advanced = spliterator.tryAdvance(action);
                if (advanced) {
                    observation.row();
                } else {
                    observation.exhausted();
                }
                return advanced;
            }
        };
    }

    /**
     * Wraps the spliterator to release the stream guard once the rows are read to the end: a result that has been
     * fully read blocks nothing on any driver, so the connection is free from that moment on, closed or not.
     */
    static <T> Spliterator<T> releasing(Spliterator<T> spliterator, StreamGuard.Handle guard) {
        return new Spliterators.AbstractSpliterator<>(spliterator.estimateSize(), spliterator.characteristics()) {
            @Override
            public boolean tryAdvance(Consumer<? super T> action) {
                boolean advanced = spliterator.tryAdvance(action);
                if (!advanced) {
                    guard.close();
                }
                return advanced;
            }
        };
    }

    private static void observationError(Observation observation, Throwable throwable) {
        try {
            observation.error(throwable);
        } catch (Throwable ignore) {
            // Observer failures never affect query execution.
        }
    }

    private static void closeObservation(Observation observation) {
        try {
            observation.close();
        } catch (Throwable ignore) {
            // Observer failures never affect query execution.
        }
    }

    /**
     * Execute a SELECT query and return the resulting rows as a stream of row instances.
     *
     * <p>Each element in the stream represents a row in the result, where the columns of the row corresponds to the
     * order of values in the row array.</p>
     *
     * <p>The resulting stream is lazily loaded, meaning that the records are only retrieved from the database as they
     * are consumed by the stream. This approach is efficient and minimizes the memory footprint, especially when
     * dealing with large volumes of records.</p>
     *
     * <p><strong>Note:</strong> Calling this method does trigger the execution of the underlying query, so it should
     * only be invoked when the query is intended to run. Since the stream holds resources open while in use, it must be
     * closed after usage to prevent resource leaks. As the stream is {@code AutoCloseable}, it is recommended to use it
     * within a {@code try-with-resources} block.</p>
     *
     * @return a stream of results.
     * @throws PersistenceException if the query operation fails due to underlying database issues, such as
     *                              connectivity.
     */
    @Override
    public Stream<Object[]> getResultStream() {
        return resultStream(false);
    }

    /**
     * Executes the query and returns its rows as a stream. A stream handed to the caller is watched, so one the caller
     * fails to close is reported and closed when it is collected; a stream that is consumed and closed in the same
     * call, as an eager terminal does, needs no watch.
     *
     * @param consumed whether the stream is consumed and closed in the call that asks for it.
     */
    private Stream<Object[]> resultStream(boolean consumed) {
        var observation = observe(ExecutionKind.QUERY);
        boolean handedOff = false;
        try {
            StatementLease lease = getStatement();
            PreparedStatement statement = lease.statement();
            boolean close = true;
            try {
                applyFetchSize(statement);
                StreamGuard.check(statement, environment);
                Runnable streamingCleanup = configureStreamingTransaction(statement);
                ResultSet resultSet = statement.executeQuery();
                if (observation instanceof ListenedObservation listened) {
                    listened.executed();
                }
                try {
                    int columnCount = resultSet.getMetaData().getColumnCount();
                    close = false;
                    handedOff = true;
                    var spliterator = rawRowSpliterator(resultSet, columnCount);
                    if (observation instanceof ListenedObservation listened) {
                        spliterator = counting(spliterator, listened);
                    }
                    // The stream leaves this call with rows unread; the guard holds the connection consume-only
                    // until the last row is read or the stream closes.
                    var guard = StreamGuard.open(statement, environment);
                    var stream = StreamSupport.stream(releasing(spliterator, guard), false)
                            .onClose(() -> {
                                try {
                                    guard.close();
                                    close(resultSet, lease, streamingCleanup);
                                } finally {
                                    closeObservation(observation);
                                }
                            });
                    return consumed ? stream : MonitoredResource.wrap(stream);
                } finally {
                    if (close) {
                        resultSet.close();
                    }
                }
            } finally {
                if (close && closeStatement()) {
                    lease.close();
                }
            }
        } catch (Exception e) {
            if (!handedOff) {
                observationError(observation, e);
                closeObservation(observation);
            }
            throw exceptionTransformer.apply(e);
        }
    }

    /**
     * Execute a SELECT query and return the resulting rows as a stream of row instances.
     *
     * <p>Each element in the stream represents a row in the result, where the columns of the row are mapped to the
     * constructor arguments of the specified {@code type}.</p>
     *
     * <p>The resulting stream is lazily loaded, meaning that the records are only retrieved from the database as they
     * are consumed by the stream. This approach is efficient and minimizes the memory footprint, especially when
     * dealing with large volumes of records.</p>
     *
     * <p><strong>Note:</strong> Calling this method does trigger the execution of the underlying query, so it should
     * only be invoked when the query is intended to run. Since the stream holds resources open while in use, it must be
     * closed after usage to prevent resource leaks. As the stream is {@code AutoCloseable}, it is recommended to use it
     * within a {@code try-with-resources} block.</p>
     *
     * @return a stream of results.
     * @throws PersistenceException if the query operation fails due to underlying database issues, such as
     *                              connectivity.
     */
    @Override
    public <T> Stream<T> getResultStream(Class<T> type) {
        return resultStream(type, false);
    }

    /**
     * Executes the query and returns its rows as a stream of the given type, watched for a missing close unless it is
     * consumed and closed in the call that asks for it; see {@link #resultStream(boolean)}.
     *
     * @param consumed whether the stream is consumed and closed in the call that asks for it.
     */
    private <T> Stream<T> resultStream(Class<T> type, boolean consumed) {
        ProjectionLists.requireStreamable(type);
        var observation = observe(ExecutionKind.QUERY, type);
        boolean handedOff = false;
        try {
            StatementLease lease = getStatement();
            PreparedStatement statement = lease.statement();
            boolean close = true;
            try {
                applyFetchSize(statement);
                StreamGuard.check(statement, environment);
                Runnable streamingCleanup = configureStreamingTransaction(statement);
                ResultSet resultSet = statement.executeQuery();
                if (observation instanceof ListenedObservation listened) {
                    listened.executed();
                }
                int columnCount = resultSet.getMetaData().getColumnCount();
                var mapper = objectMapper(columnCount, type);
                var spliterator = rowSpliterator(resultSet, columnCount, mapper);
                close = false;
                handedOff = true;
                if (observation instanceof ListenedObservation listened) {
                    spliterator = counting(spliterator, listened);
                }
                // The stream leaves this call with rows unread; the guard holds the connection consume-only
                // until the last row is read or the stream closes.
                var guard = StreamGuard.open(statement, environment);
                var stream = StreamSupport.stream(releasing(spliterator, guard), false)
                        .onClose(() -> {
                            try {
                                guard.close();
                                close(resultSet, lease, streamingCleanup);
                            } finally {
                                closeObservation(observation);
                            }
                        });
                return consumed ? stream : MonitoredResource.wrap(stream);
            } finally {
                if (close && closeStatement()) {
                    lease.close();
                }
            }
        } catch (Exception e) {
            if (!handedOff) {
                observationError(observation, e);
                closeObservation(observation);
            }
            throw exceptionTransformer.apply(e);
        }
    }

    /**
     * Execute a SELECT query and return the resulting rows as a stream of ref instances.
     *
     * <p>Each element in the stream represents a row in the result, where the columns of the row are mapped to the
     * constructor arguments primary key type.</p>
     *
     * <p><strong>Note:</strong> Calling this method does trigger the execution of the underlying query, so it should
     * only be invoked when the query is intended to run. Since the stream holds resources open while in use, it must be
     * closed after usage to prevent resource leaks. As the stream is {@code AutoCloseable}, it is recommended to use it
     * within a {@code try-with-resources} block.</p>
     *
     * @param type the type of the results that are being referenced.
     * @param pkType the primary key type.
     * @return a stream of ref instances.
     * @throws PersistenceException if the query fails.
     * @since 1.3
     */
    @Override
    public <T extends Data> Stream<Ref<T>> getRefStream(Class<T> type, Class<?> pkType) {
        return refStream(type, pkType, false);
    }

    /**
     * Returns the rows of the given type as a stream the caller consumes and closes in the same call, as a builder's
     * eager terminal does, which is not watched for a missing close.
     *
     * @param type the type of the rows.
     * @return the rows.
     * @param <T> the type of the rows.
     */
    <T> Stream<T> consumedResultStream(Class<T> type) {
        return resultStream(type, true);
    }

    /**
     * Returns the refs of the rows as a stream the caller consumes and closes in the same call, as a builder's eager
     * terminal does, which is not watched for a missing close.
     *
     * @param type the type the refs point at.
     * @param pkType the type of the primary key.
     * @return the refs.
     * @param <T> the type the refs point at.
     */
    <T extends Data> Stream<Ref<T>> consumedRefStream(Class<T> type, Class<?> pkType) {
        return refStream(type, pkType, true);
    }

    private <T extends Data> Stream<Ref<T>> refStream(Class<T> type, Class<?> pkType, boolean consumed) {
        var interner = new WeakInterner();
        return resultStream(pkType, consumed)
                .map(pk -> {
                    if (pk == null) {
                        throw new PersistenceException(
                            "Primary key for %s is NULL. This usually indicates an invalid query result or incorrect mapping."
                                .formatted(type.getName())
                        );
                    }
                    return interner.internRef(type, pk, refFactory);
                });
    }

    /**
     * The at-most-one row read by {@link #readSingleRow(Class)}: {@code present} distinguishes an absent row from a
     * present row whose mapped value is {@code null} (a value-type pass-through for a SQL NULL column), which a bare
     * nullable reference could not.
     */
    private record SingleRow<T>(boolean present, @Nullable T value) {}

    /**
     * Executes the query and reads at most one row without materializing a stream. This mirrors the resource handling
     * of {@link #getResultStream(Class)} but consumes and closes synchronously in the same call, so it skips the
     * stream pipeline, the leak-detection proxy, and the deferred close registered by {@code getResultStream}, none of
     * which earn anything when the caller wants a single row. Reads a second row only to enforce uniqueness.
     *
     * @throws NonUniqueResultException if the query returns more than one row.
     */
    private <T> SingleRow<T> readSingleRow(Class<T> type) {
        if (!ProjectionLists.of(type).isEmpty()) {
            var records = getSlice(type, 1);
            if (records.hasNext()) {
                throw exceptionTransformer.apply(new NonUniqueResultException("Expected single result, but found more than one."));
            }
            return records.content().isEmpty()
                    ? new SingleRow<>(false, null)
                    : new SingleRow<>(true, records.content().getFirst());
        }
        var observation = observe(ExecutionKind.QUERY, type);
        try {
            StatementLease lease = getStatement();
            PreparedStatement statement = lease.statement();
            boolean closeStatementHere = true;
            try {
                applyFetchSize(statement);
                StreamGuard.check(statement, environment);
                Runnable streamingCleanup = configureStreamingTransaction(statement);
                ResultSet resultSet = statement.executeQuery();
                if (observation instanceof ListenedObservation listened) {
                    listened.executed();
                }
                closeStatementHere = false;  // close(resultSet, statement, ...) below owns the statement from here.
                try {
                    int columnCount = resultSet.getMetaData().getColumnCount();
                    var mapper = objectMapper(columnCount, type);
                    var spliterator = rowSpliterator(resultSet, columnCount, mapper);
                    var holder = new Object[1];
                    // tryAdvance's boolean return, not the value, signals presence: the mapped value may itself be null.
                    boolean present = spliterator.tryAdvance(value -> holder[0] = value);
                    if (present && spliterator.tryAdvance(ignore -> { })) {
                        throw new NonUniqueResultException("Expected single result, but found more than one.");
                    }
                    if (observation instanceof ListenedObservation listened) {
                        listened.rows(present ? 1 : 0);
                    }
                    //noinspection unchecked
                    return new SingleRow<>(present, (T) holder[0]);
                } finally {
                    close(resultSet, lease, streamingCleanup);
                }
            } finally {
                if (closeStatementHere && closeStatement()) {
                    lease.close();
                }
            }
        } catch (Exception e) {
            observationError(observation, e);
            throw exceptionTransformer.apply(e);
        } finally {
            closeObservation(observation);
        }
    }

    @Override
    public <T> KeyedQuery.Rows<T> getKeyedRows(Class<T> type, @Nullable JoinedLists lists, Class<?>[] cursorTypes,
                                               int size) {
        if (ProjectionLists.of(type).isEmpty()) {
            return firstRows(readKeyedRows(type, cursorTypes, columnCount -> objectMapper(columnCount, type)), size);
        }
        return complete(type, getPendingRows(type, lists, cursorTypes, size));
    }

    @Override
    public <T> List<KeyedQuery.Row<T>> getDistinctRows(Class<T> type, Class<?>[] cursorTypes) {
        return complete(type, readDistinctRows(type, cursorTypes)).content();
    }

    /** Constructs the given records with their lists, once the statement that read the records is closed. */
    private <T> KeyedQuery.Rows<T> complete(Class<T> type, KeyedQuery.Rows<PendingRecord<T>> rows) {
        try {
            return new ProjectionListReader(environment.queryTemplate()).complete(type, rows);
        } catch (SqlTemplateException e) {
            throw exceptionTransformer.apply(e);
        }
    }

    private static <T> KeyedQuery.Rows<T> firstRows(List<KeyedQuery.Row<T>> rows, int size) {
        return rows.size() > size ? new KeyedQuery.Rows<>(rows.subList(0, size), true) : new KeyedQuery.Rows<>(rows, false);
    }

    /**
     * Executes the query and reads its first rows as records of the given type whose lists are not read yet.
     */
    private <T> KeyedQuery.Rows<PendingRecord<T>> getPendingRows(Class<T> type, @Nullable JoinedLists lists,
                                                                Class<?>[] cursorTypes, int size) {
        return lists == null
                ? firstRows(readKeyedRows(type, cursorTypes, columnCount -> pendingMapper(type, columnCount)), size)
                : readJoinedRows(type, lists, cursorTypes, size);
    }

    /**
     * Executes the query and returns its first rows as the given type, with whether the result holds more.
     *
     * @param type the type of the results.
     * @param size the maximum number of results.
     * @return the results.
     */
    <T> Slice<T> getSlice(Class<T> type, int size) {
        var rows = getKeyedRows(type, null, NO_CURSOR, size);
        return Slice.of(rows.content().stream().map(KeyedQuery.Row::value).toList(), rows.more(), false);
    }

    /** Creates the mapper that constructs a row as the given type. */
    <T> ObjectMapper<T> objectMapper(int columnCount, Class<T> type) throws SqlTemplateException {
        return objectMapper(environment, columnCount, type, environment.fetchPlanFor(type));
    }

    private static <T> ObjectMapper<T> objectMapper(Environment environment, int columnCount, Class<T> type,
                                                    FetchPlan fetchPlan) throws SqlTemplateException {
        var mapper = getObjectMapper(columnCount, type, environment.refFactory(), fetchPlan, environment.config());
        if (mapper.isEmpty()) {
            throw columnMismatch(columnCount, type, environment.refFactory(), fetchPlan);
        }
        return mapper.get();
    }

    /** Creates the mapper that reads a row as a record of the given type that is not constructed yet. */
    private <T> ObjectMapper<PendingRecord<T>> pendingMapper(Class<T> type, int columnCount) throws SqlTemplateException {
        var fetchPlan = environment.fetchPlanFor(type);
        var mapper = RecordMapper.<T>getPendingFactory(columnCount, getRecordType(type), refFactory,
                QueryEntityCaches.of(refFactory.transactionContext(), environment.config()), fetchPlan);
        if (mapper.isEmpty()) {
            throw columnMismatch(columnCount, type, refFactory, fetchPlan);
        }
        return mapper.get();
    }

    /** Creates the mapper of a result once its number of columns is known. */
    @FunctionalInterface
    private interface MapperFactory<T> {
        ObjectMapper<T> create(int columnCount) throws SqlTemplateException;
    }

    @Override
    public <T extends Data> KeyedQuery.Rows<Ref<T>> getKeyedRefRows(Class<T> type, Class<?> pkType,
                                                                    Class<?>[] cursorTypes, int size) {
        var interner = new WeakInterner();
        var keys = getKeyedRows(pkType, null, cursorTypes, size);
        return new KeyedQuery.Rows<>(keys.content().stream()
                .map(row -> {
                    if (row.value() == null) {
                        throw new PersistenceException(
                                "Primary key for %s is NULL. This usually indicates an invalid query result or incorrect mapping."
                                        .formatted(type.getName()));
                    }
                    return new KeyedQuery.Row<>(interner.internRef(type, row.value(), refFactory), row.cursor());
                })
                .toList(), keys.more());
    }

    /**
     * Executes the query and reads every row eagerly: the leading columns mapped by the given mapper, the cursor
     * values decoded from the columns the statement reports for them.
     */
    private <T> List<KeyedQuery.Row<T>> readKeyedRows(Class<?> type, Class<?>[] cursorTypes,
                                                      MapperFactory<T> mapperFactory) {
        return read(type, (resultSet, rowCount) -> {
            var metaData = resultSet.getMetaData();
            int columnCount = metaData.getColumnCount() - appendedColumns(environment.cursorColumns());
            var cursor = CursorReader.of(environment, environment.cursorColumns(), columnCount, cursorTypes, metaData);
            var calendarSupplier = calendarSupplier();
            var spliterator = rowSpliterator(resultSet, columnCount, mapperFactory.create(columnCount));
            var rows = new ArrayList<KeyedQuery.Row<T>>();
            // The spliterator hands the mapped value over while the result set still sits on the row, so the cursor
            // values are read from the same row.
            spliterator.forEachRemaining(value -> {
                try {
                    rows.add(new KeyedQuery.Row<>(value, cursor.read(resultSet, calendarSupplier)));
                } catch (SQLException e) {
                    throw new PersistenceException(e);
                }
            });
            rowCount.accept(rows.size());
            return rows;
        });
    }

    /**
     * Executes a statement that joins lists to its rows and reads its first records, which take a row per element.
     */
    private <T> KeyedQuery.Rows<PendingRecord<T>> readJoinedRows(Class<T> type, JoinedLists lists,
                                                                 Class<?>[] cursorTypes, int size) {
        return read(type, (resultSet, rowCount) -> {
            var cursor = CursorReader.of(environment, lists.cursor(), 0, cursorTypes, resultSet.getMetaData());
            var calendarSupplier = calendarSupplier();
            return readRecords(resultSet, lists.levels(), ignore -> cursor.read(resultSet, calendarSupplier), size, rowCount);
        });
    }

    /**
     * Executes the query and reads a record from every row, except from one whose cursor values are those of the row
     * before it.
     */
    private <T> KeyedQuery.Rows<PendingRecord<T>> readDistinctRows(Class<T> type, Class<?>[] cursorTypes) {
        return read(type, (resultSet, rowCount) -> {
            var metaData = resultSet.getMetaData();
            int columnCount = metaData.getColumnCount() - appendedColumns(environment.cursorColumns());
            var cursor = CursorReader.of(environment, environment.cursorColumns(), columnCount, cursorTypes, metaData);
            var level = new JoinedLists.Level(type, 0, columnCount, cursor.columnTypes(), cursor.columnPositions(), true);
            return readRecords(resultSet, List.of(level), cursor::build, Integer.MAX_VALUE, rowCount);
        });
    }

    /** Reads the first records of a result in which a record can have more than one row. */
    private <T> KeyedQuery.Rows<PendingRecord<T>> readRecords(ResultSet resultSet, List<JoinedLists.Level> levels,
                                                              CursorValues cursorValues, int size,
                                                              IntConsumer rowCount) throws SQLException {
        var metaData = resultSet.getMetaData();
        var calendarSupplier = calendarSupplier();
        var reader = new JoinedRowReader<T>(levels, (columnType, position) -> {
            var column = columnReaderFor(columnType, metaData, position, environment.dialect());
            return row -> readColumn(column, row, position, calendarSupplier, columnType, null);
        }, this::pendingMapper, cursorValues);
        var rows = reader.read(resultSet, size);
        rowCount.accept(reader.rowCount());
        return rows;
    }

    private static Supplier<Calendar> calendarSupplier() {
        return lazy(() -> Calendar.getInstance(TimeZone.getTimeZone(ZoneOffset.UTC)));
    }

    /** Returns the number of columns a statement selects for a cursor alone, after those of its select list. */
    private static int appendedColumns(List<List<Integer>> cursorColumns) {
        int appended = 0;
        for (var positions : cursorColumns) {
            for (int position : positions) {
                if (position < 0) {
                    appended++;
                }
            }
        }
        return appended;
    }

    /** Reads the whole of a result, and reports how many rows it held. */
    @FunctionalInterface
    private interface ResultReader<T> {
        T read(ResultSet resultSet, IntConsumer rowCount) throws SQLException;
    }

    /**
     * Executes the query and reads its result within the call, which closes the result and the statement, like
     * {@link #readSingleRow(Class)}.
     */
    private <T> T read(Class<?> type, ResultReader<T> reader) {
        var observation = observe(ExecutionKind.QUERY, type);
        try {
            StatementLease lease = getStatement();
            PreparedStatement statement = lease.statement();
            boolean closeStatementHere = true;
            try {
                applyFetchSize(statement);
                StreamGuard.check(statement, environment);
                Runnable streamingCleanup = configureStreamingTransaction(statement);
                ResultSet resultSet = statement.executeQuery();
                if (observation instanceof ListenedObservation listened) {
                    listened.executed();
                }
                closeStatementHere = false;  // close(resultSet, statement, ...) below owns the statement from here.
                try {
                    return reader.read(resultSet, rowCount -> {
                        if (observation instanceof ListenedObservation listened) {
                            listened.rows(rowCount);
                        }
                    });
                } finally {
                    close(resultSet, lease, streamingCleanup);
                }
            } finally {
                if (closeStatementHere && closeStatement()) {
                    lease.close();
                }
            }
        } catch (Exception e) {
            observationError(observation, e);
            throw exceptionTransformer.apply(e);
        } finally {
            closeObservation(observation);
        }
    }

    @Override
    public Object[] getSingleResult() {
        if (streamOnlyFetchSize && defaultFetchSize != 0) {
            return withoutFetchSize().getSingleResult();
        }
        return singleResult(readSingleRow(getResultStream()));
    }

    @Override
    public <T> T getSingleResult(Class<T> type) {
        if (streamOnlyFetchSize && defaultFetchSize != 0) {
            return withoutFetchSize().getSingleResult(type);
        }
        // Read the single row directly instead of building the full stream pipeline (see readSingleRow).
        return singleResult(readSingleRow(type));
    }

    @Override
    public Optional<Object[]> getOptionalResult() {
        if (streamOnlyFetchSize && defaultFetchSize != 0) {
            return withoutFetchSize().getOptionalResult();
        }
        return optionalResult(readSingleRow(getResultStream()));
    }

    @Override
    public <T> Optional<T> getOptionalResult(Class<T> type) {
        if (streamOnlyFetchSize && defaultFetchSize != 0) {
            return withoutFetchSize().getOptionalResult(type);
        }
        // Read the single row directly instead of building the full stream pipeline (see readSingleRow).
        return optionalResult(readSingleRow(type));
    }

    /**
     * Returns the value of the single row, or throws the mapped failure when the row is missing or its value is
     * {@code null}. A failure Storm detects after the statement ran passes through the template's exception mapper
     * like a failure the database reported, so a caller sees one exception family whichever side detected it.
     */
    private <T> T singleResult(SingleRow<T> row) {
        if (!row.present()) {
            throw exceptionTransformer.apply(new NoResultException("Expected single result, but found none."));
        }
        if (row.value() == null) {
            throw exceptionTransformer.apply(new PersistenceException("Expected single result, but found null. Wrap the field in COALESCE() to provide a non-null default."));
        }
        return row.value();
    }

    /**
     * Returns the value of the single row, empty when the row is missing, or throws the mapped failure when its
     * value is {@code null}.
     */
    private <T> Optional<T> optionalResult(SingleRow<T> row) {
        if (!row.present()) {
            return Optional.empty();
        }
        if (row.value() == null) {
            throw exceptionTransformer.apply(new PersistenceException("Result is null. Wrap the field in COALESCE() to provide a non-null default."));
        }
        return Optional.of(row.value());
    }

    /**
     * Reads at most one row from the stream, reading a second only to enforce uniqueness, and closes the stream.
     *
     * @throws NonUniqueResultException mapped through the template's exception mapper, if the stream holds more
     *                                  than one row.
     */
    private <T> SingleRow<T> readSingleRow(Stream<T> stream) {
        try (stream) {
            var iterator = stream.iterator();
            if (!iterator.hasNext()) {
                return new SingleRow<>(false, null);
            }
            T value = iterator.next();
            if (iterator.hasNext()) {
                throw exceptionTransformer.apply(new NonUniqueResultException("Expected single result, but found more than one."));
            }
            return new SingleRow<>(true, value);
        }
    }

    @Override
    public List<Object[]> getResultList() {
        if (streamOnlyFetchSize && defaultFetchSize != 0) {
            return withoutFetchSize().getResultList();
        }
        try (var stream = resultStream(true)) {
            return stream.toList();
        }
    }

    @Override
    public <T> List<T> getResultList(Class<T> type) {
        if (streamOnlyFetchSize && defaultFetchSize != 0) {
            return withoutFetchSize().getResultList(type);
        }
        if (!ProjectionLists.of(type).isEmpty()) {
            return getSlice(type, Integer.MAX_VALUE).content();
        }
        try (var stream = consumedResultStream(type)) {
            return stream.toList();
        }
    }

    @Override
    public <T extends Data> List<Ref<T>> getRefList(Class<T> type, Class<?> pkType) {
        return streamOnlyFetchSize && defaultFetchSize != 0
                ? withoutFetchSize().getRefList(type, pkType)
                : Query.super.getRefList(type, pkType);
    }

    @Override
    public long getResultCount() {
        return streamOnlyFetchSize && defaultFetchSize != 0
                ? withoutFetchSize().getResultCount()
                : Query.super.getResultCount();
    }

    protected void close(ResultSet resultSet, StatementLease lease) {
        close(resultSet, lease, null);
    }

    protected void close(ResultSet resultSet, StatementLease lease,
                          @Nullable Runnable streamingCleanup) {
        try {
            try {
                try {
                    resultSet.close();
                } finally {
                    if (streamingCleanup != null) {
                        streamingCleanup.run();
                    }
                }
            } finally {
                if (closeStatement()) {
                    lease.close();
                }
            }
        } catch (SQLException e) {
            throw new PersistenceException(e);
        }
    }

    /**
     * Returns true if the query is version aware, false otherwise.
     *
     * @return true if the query is version aware, false otherwise.
     */
    @Override
    public boolean isVersionAware() {
        return versionAware;
    }

    /**
     * Execute a command, such as an INSERT, UPDATE, or DELETE statement.
     *
     * @return the number of rows impacted as result of the statement.
     * @throws PersistenceException if the statement fails.
     */
    @Override
    public int executeUpdate() {
        var observation = observe(ExecutionKind.UPDATE);
        try {
            StatementLease lease = getStatement();
            PreparedStatement statement = lease.statement();
            try {
                try {
                    StreamGuard.check(statement, environment);
                    int result = statement.executeUpdate();
                    if (observation instanceof ListenedObservation listened) {
                        listened.executed();
                        listened.rows(result);
                    }
                    invalidateAffectedEntityCaches();
                    return result;
                } finally {
                    if (closeStatement()) {
                        lease.close();
                    }
                }
            } catch (SQLException e) {
                throw exceptionTransformer.apply(e);
            }
        } catch (Throwable t) {
            observationError(observation, t);
            throw t;
        } finally {
            closeObservation(observation);
        }
    }

    /**
     * Invalidates the entity cache for the type affected by this INSERT, UPDATE, or DELETE operation.
     *
     * <p>If the affected type is known, only the cache for that type is cleared; a subtype of a sealed entity
     * clears the cache of its sealed type, which holds the rows of every subtype. If the affected type is unknown
     * (e.g., for raw SQL mutations), all entity caches are cleared to ensure dirty checking does not rely on stale
     * observed state.</p>
     */
    @SuppressWarnings("unchecked")
    private void invalidateAffectedEntityCaches() {
        if (managed) {
            return;  // Caller is managing cache.
        }
        var context = TransactionScope.peekContext(environment.transactionTemplateProvider());
        if (context == null) {
            return;
        }
        if (affectedType == null) {
            // Unknown affected type: clear all caches to avoid stale observed state.
            context.clearAllEntityCaches();
        } else if (Entity.class.isAssignableFrom(affectedType)) {
            var cache = context.findEntityCache(RowIdentity.entityType((Class<? extends Entity<?>>) affectedType));
            if (cache != null) {
                cache.clear();
            }
        }
    }

    /**
     * Execute a batch of commands.
     *
     * @return an array of update counts containing one element for each command in the batch. The elements of the
     * array are ordered according to the order in which commands were added to the batch, following
     * {@code Statement.executeBatch} semantics.
     * @throws PersistenceException if the batch fails.
     */
    @Override
    public int[] executeBatch() {
        var observation = observe(ExecutionKind.BATCH);
        try {
            StatementLease lease = getStatement();
            PreparedStatement statement = lease.statement();
            try {
                try {
                    StreamGuard.check(statement, environment);
                    int[] result = statement.executeBatch();
                    if (observation instanceof ListenedObservation listened) {
                        listened.executed();
                        long affected = 0;
                        boolean exact = true;
                        for (int count : result) {
                            if (count > 0) {
                                affected += count;
                            } else if (count < 0) {
                                // The driver declined to report this entry's count; the sum is a lower bound.
                                exact = false;
                            }
                        }
                        if (exact) {
                            listened.rows(affected);
                        } else {
                            listened.rowsAtLeast(affected);
                        }
                    }
                    invalidateAffectedEntityCaches();
                    return result;
                } finally {
                    if (closeStatement()) {
                        lease.close();
                    }
                }
            } catch (SQLException e) {
                throw exceptionTransformer.apply(e);
            }
        } catch (Throwable t) {
            observationError(observation, t);
            throw t;
        } finally {
            closeObservation(observation);
        }
    }

    /**
     * Returns a spliterator that yields raw {@code Object[]} rows from the ResultSet. End-of-stream is signaled by
     * {@code tryAdvance} returning {@code false}, which allows individual row values to be {@code null} without
     * prematurely terminating the stream.
     */
    private Spliterator<Object[]> rawRowSpliterator(ResultSet resultSet, int columnCount) {
        return new Spliterators.AbstractSpliterator<>(Long.MAX_VALUE, Spliterator.ORDERED) {
            @Override
            public boolean tryAdvance(Consumer<? super Object[]> action) {
                try {
                    if (!resultSet.next()) {
                        return false;
                    }
                    Object[] row = new Object[columnCount];
                    for (int i = 0; i < columnCount; i++) {
                        row[i] = resultSet.getObject(i + 1);
                    }
                    action.accept(row);
                    return true;
                } catch (Exception e) {
                    throw exceptionTransformer.apply(e);
                }
            }
        };
    }

    /**
     * Returns a spliterator that yields mapped rows from the ResultSet. End-of-stream is signaled by {@code tryAdvance}
     * returning {@code false}, which allows the mapper to legitimately return {@code null} (e.g. a value-type
     * pass-through for a column whose value is SQL NULL) without prematurely terminating the stream.
     */
    protected <T> Spliterator<T> rowSpliterator(ResultSet resultSet, int columnCount, ObjectMapper<T> mapper) {
        var columnSkipper = mapper.columnSkipper();
        var calendarSupplier = calendarSupplier();
        // Resolve the per-column reader once per query rather than re-evaluating the target-type dispatch for every
        // column of every row. The column types are fixed for the lifetime of the result set; the reader of a text
        // column is replaced once, at the row from which the result shares its text.
        Class<?>[] types;
        ColumnReader[] readers = new ColumnReader[columnCount];
        try {
            types = mapper.getParameterTypes();
            var metaData = resultSet.getMetaData();
            for (int i = 0; i < columnCount; i++) {
                readers[i] = columnReaderFor(types[i], metaData, i + 1, environment.dialect());
            }
        } catch (SQLException e) {
            throw new PersistenceException(e);
        }
        ColumnSkipper.ColumnReader rowReader =
                index -> readColumn(readers[index], resultSet, index + 1, calendarSupplier, types[index], mapper);
        return new Spliterators.AbstractSpliterator<>(Long.MAX_VALUE, Spliterator.ORDERED) {
            private int rows;

            @Override
            public boolean tryAdvance(Consumer<? super T> action) {
                try {
                    if (!resultSet.next()) {
                        return false;
                    }
                    if (rows < TextSharing.FROM_ROW && ++rows == TextSharing.FROM_ROW) {
                        // The result is large enough for the repeated values of its text columns to add up.
                        shareText(readers, types);
                    }
                    Object[] args = new Object[columnCount];
                    if (columnSkipper != null) {
                        // Skip decoding non-key columns of entities that are already cached.
                        columnSkipper.readRow(args, rowReader);
                    } else {
                        for (int i = 0; i < columnCount; i++) {
                            args[i] = rowReader.read(i);
                        }
                    }
                    action.accept(mapper.newInstance(args));
                    return true;
                } catch (Exception e) {
                    throw exceptionTransformer.apply(e);
                }
            }
        };
    }

    /**
     * Replaces the reader of every text column by one that shares the repeated values of the column among the rows
     * read from here on. A column whose text a converter takes is among them: its type does not tell whether the
     * converter keeps the text, as one that wraps it in a value type does, or reads it and drops it, as a JSON
     * column does. An enum column has a type of its own and is mapped to its constant, so none of its text is held.
     */
    private static void shareText(ColumnReader[] readers, Class<?>[] types) {
        for (int i = 0; i < readers.length; i++) {
            if (types[i] == String.class) {
                var sharing = new TextSharing();
                readers[i] = (rs, index, cal) -> sharing.share(rs.getString(index));
            }
        }
    }

    /**
     * Reads the values of a cursor's fields from a row at the positions the statement reports. Each value is built
     * from the columns its field spans the way a result row is built from its columns, so an inline record comes
     * back as the record and a single column as its decoded value.
     *
     * @param columnCount the number of leading columns, which map to the result type.
     * @param positions the one-based column positions of each cursor value, in row order.
     * @param readers the column readers of each cursor value, one per position.
     * @param mappers the mapper building each cursor value from its columns.
     */
    private record CursorReader(int[][] positions, ColumnReader[][] readers, ObjectMapper<?>[] mappers) {

        /**
         * Resolves the positions the statement reports against the row: a negative position {@code -n} is the
         * {@code n}-th column after the leading columns.
         */
        static CursorReader of(Environment environment, List<List<Integer>> cursorColumns, int columnCount,
                               Class<?>[] types, ResultSetMetaData metaData) throws SQLException {
            if (cursorColumns.size() != types.length) {
                throw new SqlTemplateException("The statement reports %d cursor fields, but %d are read."
                        .formatted(cursorColumns.size(), types.length));
            }
            int[][] positions = new int[types.length][];
            ColumnReader[][] readers = new ColumnReader[types.length][];
            ObjectMapper<?>[] mappers = new ObjectMapper<?>[types.length];
            for (int i = 0; i < types.length; i++) {
                var field = cursorColumns.get(i);
                var type = types[i];
                var mapper = objectMapper(environment, field.size(), type, FetchPlan.NONE);
                Class<?>[] columnTypes = mapper.getParameterTypes();
                positions[i] = new int[field.size()];
                readers[i] = new ColumnReader[field.size()];
                for (int j = 0; j < field.size(); j++) {
                    int position = field.get(j);
                    positions[i][j] = position > 0 ? position : columnCount - position;
                    readers[i][j] = columnReaderFor(columnTypes[j], metaData, positions[i][j], environment.dialect());
                }
                mappers[i] = mapper;
            }
            return new CursorReader(positions, readers, mappers);
        }

        /** Returns the types of the columns the values are built from. */
        List<Class<?>> columnTypes() throws SqlTemplateException {
            var types = new ArrayList<Class<?>>();
            for (var mapper : mappers) {
                types.addAll(List.of(mapper.getParameterTypes()));
            }
            return types;
        }

        /** Returns the positions of the columns the values are built from. */
        List<Integer> columnPositions() {
            return Arrays.stream(positions).flatMapToInt(Arrays::stream).boxed().toList();
        }

        /** Builds the values from the values of their columns. */
        Object[] build(Object[] columns) throws SQLException {
            Object[] cursor = new Object[mappers.length];
            int from = 0;
            for (int i = 0; i < mappers.length; i++) {
                int to = from + positions[i].length;
                cursor[i] = mappers[i].newInstance(Arrays.copyOfRange(columns, from, to));
                from = to;
            }
            return cursor;
        }

        Object[] read(ResultSet resultSet, Supplier<Calendar> calendarSupplier) throws SQLException {
            Object[] cursor = new Object[positions.length];
            for (int i = 0; i < positions.length; i++) {
                Object[] args = new Object[positions[i].length];
                for (int j = 0; j < args.length; j++) {
                    args[j] = readers[i][j].read(resultSet, positions[i][j], calendarSupplier);
                }
                cursor[i] = mappers[i].newInstance(args);
            }
            return cursor;
        }
    }

    /**
     * Reads the value of a column from the current row. A value that cannot be read as the target type is reported with
     * the column it is in.
     *
     * @param reader the reader of the target type.
     * @param resultSet the result set, positioned on the row.
     * @param position the one-based position of the column.
     * @param calendarSupplier supplies the calendar a time without a zone is read with.
     * @param type the target type.
     * @param mapper the mapper that takes the column, whose first column is the first of the result, or {@code null}
     *               if the column belongs to no such mapper.
     */
    private static Object readColumn(ColumnReader reader, ResultSet resultSet, int position,
                                     Supplier<Calendar> calendarSupplier, Class<?> type,
                                     @Nullable ObjectMapper<?> mapper) throws SQLException {
        try {
            return reader.read(resultSet, position, calendarSupplier);
        } catch (SQLException | RuntimeException e) {
            if (e instanceof SQLException failure && !isDataFailure(failure)) {
                throw failure;
            }
            var component = mapper != null ? mapper.componentOf(position - 1) : null;
            throw new SqlTemplateException("Cannot read column %d (%s) as %s%s.".formatted(position,
                    resultSet.getMetaData().getColumnLabel(position), type.getSimpleName(),
                    component != null ? " for " + component : ""), e);
        }
    }

    /** Returns whether the failure is about the value that is read, unlike a lost connection or a canceled query. */
    private static boolean isDataFailure(SQLException failure) {
        return failure instanceof SQLDataException
                || failure.getSQLState() != null && failure.getSQLState().startsWith("22");
    }

    /**
     * Reads a single column value from a result set, decoding it to the resolved target type. One reader is resolved
     * per column (see {@link #columnReaderFor}) and reused for every row, so the target-type dispatch is not repeated
     * for every column of every row.
     */
    @FunctionalInterface
    private interface ColumnReader {
        Object read(ResultSet rs, int columnIndex, Supplier<Calendar> calendarSupplier)
                throws SQLException;
    }

    /**
     * Cache of resolved column readers, keyed by target type. Readers are stateless (the calendar is supplied per
     * call), so a single instance per type is shared across every query for the lifetime of the VM. The value is
     * computed at most once per type and read on a fast, lock-free path.
     */
    private static final ClassValue<ColumnReader> COLUMN_READERS = new ClassValue<>() {
        @Override
        protected ColumnReader computeValue(Class<?> type) {
            return buildColumnReader(type);
        }
    };

    /**
     * Reads a {@code DATE} column as the calendar date it is. Reading it as a {@link java.sql.Date} instead computes
     * the instant the date starts in the time zone of the JVM, and the date from that instant again, for every row.
     */
    private static final ColumnReader DATE_READER = (rs, i, cal) -> rs.getObject(i, LocalDate.class);

    /**
     * Resolves the column reader for the given target type, computing it at most once per type for the lifetime of
     * the VM.
     *
     * <p>A {@link LocalDate} is read directly where the dialect confirms the driver returns one, and from a
     * {@code DATE} column only, the column type JDBC defines that conversion for. A driver may refuse it for a column
     * of another type, such as a timestamp with time zone, or take the date in another time zone than that of the
     * JVM. Where the driver does not report the type of a computed column, such as {@code MIN(visit_date)}, the type
     * says nothing about its values, and the date is read directly as well.</p>
     *
     * @param targetType the type to read the column as.
     * @param metaData the metadata of the result set.
     * @param columnIndex the one-based position of the column.
     * @param dialect the dialect of the database.
     */
    private static ColumnReader columnReaderFor(Class<?> targetType, ResultSetMetaData metaData, int columnIndex,
                                                SqlDialect dialect) throws SQLException {
        if (targetType == LocalDate.class && dialect.readsDateAsLocalDate()
                && (metaData.getColumnType(columnIndex) == Types.DATE || !dialect.reportsExpressionTypes())) {
            return DATE_READER;
        }
        return COLUMN_READERS.get(targetType);
    }

    /**
     * Returns the UUID that the given bytes hold, the most significant byte first.
     */
    private static UUID toUuid(byte[] bytes) throws SQLException {
        if (bytes.length != 2 * Long.BYTES) {
            throw new SQLException("A UUID takes 16 bytes, and the column holds %d.".formatted(bytes.length));
        }
        var buffer = ByteBuffer.wrap(bytes);
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    /**
     * Builds the column reader for the given target type. Primitive-returning JDBC getters honour
     * {@link ResultSet#wasNull()} so that a SQL NULL maps to {@code null} rather than the getter's zero value;
     * reference-returning getters already yield {@code null} for SQL NULL, so no {@code wasNull} probe is needed.
     */
    private static ColumnReader buildColumnReader(Class<?> targetType) {
        return switch (targetType) {
            // Ordered most-common-first. Resolution is paid once per column per query, so this mainly trims the
            // setup path, but keeping the frequent types (identifiers, names, flags) at the front is free.
            case Class<?> c when c == String.class -> (rs, i, cal) -> rs.getString(i);
            case Class<?> c when c == Integer.TYPE || c == Integer.class ->
                    (rs, i, cal) -> { int v = rs.getInt(i); return rs.wasNull() ? null : v; };
            case Class<?> c when c == Long.TYPE || c == Long.class ->
                    (rs, i, cal) -> { long v = rs.getLong(i); return rs.wasNull() ? null : v; };
            case Class<?> c when c == Boolean.TYPE || c == Boolean.class ->
                    (rs, i, cal) -> { boolean v = rs.getBoolean(i); return rs.wasNull() ? null : v; };
            case Class<?> c when c == Double.TYPE || c == Double.class ->
                    (rs, i, cal) -> { double v = rs.getDouble(i); return rs.wasNull() ? null : v; };
            // Remaining numeric primitives. wasNull distinguishes a genuine zero from a SQL NULL.
            case Class<?> c when c == Short.TYPE || c == Short.class ->
                    (rs, i, cal) -> { short v = rs.getShort(i); return rs.wasNull() ? null : v; };
            case Class<?> c when c == Float.TYPE || c == Float.class ->
                    (rs, i, cal) -> { float v = rs.getFloat(i); return rs.wasNull() ? null : v; };
            case Class<?> c when c == Byte.TYPE || c == Byte.class ->
                    (rs, i, cal) -> { byte v = rs.getByte(i); return rs.wasNull() ? null : v; };
            case Class<?> c when c == BigDecimal.class -> (rs, i, cal) -> rs.getBigDecimal(i);
            case Class<?> c when c == BigInteger.class -> (rs, i, cal) -> {
                BigDecimal v = rs.getBigDecimal(i);
                return v != null ? v.toBigIntegerExact() : null;
            };
            case Class<?> c when c == ByteBuffer.class -> (rs, i, cal) -> {
                byte[] bytes = rs.getBytes(i);
                return bytes != null ? ByteBuffer.wrap(bytes).asReadOnlyBuffer() : null;
            };
            case Class<?> c when c == UUID.class -> (rs, i, cal) -> {
                return switch (rs.getObject(i)) {
                    case null -> null;
                    case UUID uuid -> uuid;
                    case byte[] bytes -> toUuid(bytes);
                    case Blob ignore -> toUuid(rs.getBytes(i));
                    // A column of a fixed length pads a text with blanks.
                    case Object text -> UUID.fromString(text.toString().stripTrailing());
                };
            };
            case Class<?> c when c.isEnum() -> (rs, i, cal) -> rs.getString(i); // Enum handled by mapper.
            case Class<?> c when c == java.util.Date.class -> (rs, i, cal) -> {
                Timestamp ts = rs.getTimestamp(i, cal.get());
                return ts != null ? new java.util.Date(ts.getTime()) : null;
            };
            case Class<?> c when c == Calendar.class -> (rs, i, cal) -> {
                Timestamp ts = rs.getTimestamp(i, cal.get());
                if (ts == null) return null;
                Calendar out = (Calendar) cal.get().clone();
                out.setTimeInMillis(ts.getTime());
                return out;
            };
            case Class<?> c when c == Timestamp.class     -> (rs, i, cal) -> rs.getTimestamp(i, cal.get());
            case Class<?> c when c == java.sql.Date.class -> (rs, i, cal) -> rs.getDate(i);
            case Class<?> c when c == Time.class          -> (rs, i, cal) -> rs.getTime(i);
            // java.time using vendor-safe approach.
            case Class<?> c when c == LocalDateTime.class -> (rs, i, cal) -> {
                Timestamp ts = rs.getTimestamp(i, cal.get());
                return ts != null ? LocalDateTime.ofInstant(ts.toInstant(), ZoneOffset.UTC) : null;
            };
            case Class<?> c when c == LocalDate.class -> (rs, i, cal) -> {
                java.sql.Date d = rs.getDate(i);
                return d != null ? d.toLocalDate() : null;
            };
            case Class<?> c when c == LocalTime.class -> (rs, i, cal) -> {
                Time t = rs.getTime(i);
                // Time.toLocalTime keeps whole seconds only, so the milliseconds are added to it.
                return t != null ? t.toLocalTime().plusNanos(Math.floorMod(t.getTime(), 1000) * 1_000_000L) : null;
            };
            case Class<?> c when c == Instant.class -> (rs, i, cal) -> {
                Timestamp ts = rs.getTimestamp(i, cal.get());
                return ts != null ? ts.toInstant() : null;
            };
            case Class<?> c when c == OffsetDateTime.class -> (rs, i, cal) -> {
                Timestamp ts = rs.getTimestamp(i, cal.get());
                return ts != null ? OffsetDateTime.ofInstant(ts.toInstant(), ZoneOffset.UTC) : null;
            };
            case Class<?> c when c == ZonedDateTime.class -> (rs, i, cal) -> {
                Timestamp ts = rs.getTimestamp(i, cal.get());
                return ts != null ? ZonedDateTime.ofInstant(ts.toInstant(), ZoneOffset.UTC) : null;
            };
            default -> (rs, i, cal) -> {
                Object value = rs.getObject(i);
                return rs.wasNull() ? null : value;
            };
        };
    }

    @Override
    public String toString() {
        var lease = getStatement();
        try {
            try {
                return "Query@%s wrapping %s".formatted(toHexString(identityHashCode(this)), lease.statement());
            } finally {
                if (closeStatement()) {
                    lease.close();
                }
            }
        } catch (SQLException e) {
            throw new PersistenceException(e);
        }
    }

    /**
     * Describes one execution for the query observer. The transaction it runs in is identified on request, since a
     * block that opens its transaction at its first statement has none to identify before that statement has run.
     */
    record QueryContextImpl(SqlOperation operation,
                                    boolean upsert,
                                    @Nullable Class<? extends Data> type,
                                    ExecutionKind kind,
                                    @Nullable String statementText,
                                    StatementOrigin origin,
                                    long shapeId,
                                    boolean transactional,
                                    @Nullable TransactionTemplateProvider transactionTemplateProvider,
                                    boolean readsRecords,
                                    @Nullable RepositoryCall call,
                                    boolean upsertTakesGeneratedKey,
                                    @Nullable BuiltBy builtBy,
                                    @Nullable IndexUsage indexUsage,
                                    @Nullable DataSource dataSource)
            implements QueryContext {
        @Override
        public Optional<Class<? extends Data>> dataType() {
            return ofNullable(type);
        }

        @Override
        public long transactionId() {
            if (transactionTemplateProvider == null) {
                return 0L;
            }
            // Looked up without starting a transaction: the identity is that of the record the transaction keeps
            // while transactions are recorded, and unknown otherwise.
            var transactionContext = TransactionScope.peekContext(transactionTemplateProvider);
            var record = transactionContext instanceof RecordingTransactionContext recording
                    ? recording.transactionRecord()
                    : null;
            return record == null ? 0L : record.id();
        }

        @Override
        public OptionalInt batchSize() {
            return OptionalInt.empty();
        }

        @Override
        public Optional<String> statement() {
            return ofNullable(statementText);
        }
    }
}
