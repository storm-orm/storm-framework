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

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLTransientException;
import java.sql.Savepoint;
import java.util.List;
import org.jspecify.annotations.Nullable;
import st.orm.PersistenceException;

/**
 * Runs statements that ask the database whether it accepts something, for schema validation. A refusal is an answer, and
 * leaves the transaction of the connection as it was. Any other failure, such as a lost connection, is thrown.
 *
 * @since 1.18
 */
final class SchemaProbe {

    /** The seconds the connection has to answer after a failure. */
    private static final int VALIDITY_TIMEOUT = 5;

    /**
     * The start of the SQL states that report on the connection, the transaction or the server: a lost connection, a
     * rollback, a lack of resources, an object in use, an intervention of the operator, a system error and a timeout.
     */
    private static final List<String> ENVIRONMENT_STATES = List.of("08", "40", "53", "55", "57", "58", "HYT");

    /** A transaction, which ends when it is closed. */
    @FunctionalInterface
    interface Transaction extends AutoCloseable {
        @Override
        void close() throws SQLException;
    }

    /** Sets the parameters of a statement. */
    @FunctionalInterface
    interface Binder {
        void bind(PreparedStatement statement) throws SQLException;
    }

    /** Reads the answer from the result of a statement. */
    @FunctionalInterface
    interface Reader<T> {
        T read(ResultSet resultSet) throws SQLException;
    }

    private final Connection connection;
    private final String failure;

    /**
     * @param connection the connection to run the statements on.
     * @param failure the message of the exception that is thrown where the database cannot answer.
     */
    SchemaProbe(Connection connection, String failure) {
        this.connection = connection;
        this.failure = failure;
    }

    /**
     * Runs a statement and reads its answer.
     *
     * @throws SQLException if the database refuses the statement.
     * @throws PersistenceException if the database cannot answer.
     */
    <T> T select(String sql, Binder binder, Reader<T> reader) throws SQLException {
        // A statement that fails can end the transaction, and with it the reads that follow.
        Savepoint savepoint = setSavepoint();
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            binder.bind(statement);
            try (ResultSet resultSet = statement.executeQuery()) {
                return reader.read(resultSet);
            }
        } catch (SQLException e) {
            if (!recover(savepoint, e) || !isRefusal(e)) {
                throw new PersistenceException(failure, e);
            }
            throw e;
        }
    }

    /**
     * Begins a transaction where none is open, so that there is one to set savepoints in. A connection can report that
     * it commits every statement while it runs in a transaction that its data source keeps open, as in a test.
     */
    Transaction beginTransaction() throws SQLException {
        if (!connection.getAutoCommit() || !connection.getMetaData().supportsSavepoints()) {
            return () -> { };
        }
        connection.setAutoCommit(false);
        return () -> connection.setAutoCommit(true);
    }

    private @Nullable Savepoint setSavepoint() {
        try {
            return connection.getAutoCommit() || !connection.getMetaData().supportsSavepoints()
                    ? null
                    : connection.setSavepoint();
        } catch (SQLException e) {
            throw new PersistenceException(failure, e);
        }
    }

    /**
     * Returns the transaction to where it was before the statement that failed, and returns whether that succeeded.
     */
    private boolean recover(@Nullable Savepoint savepoint, SQLException refusal) {
        try {
            if (savepoint != null) {
                connection.rollback(savepoint);
            }
            return connection.isValid(VALIDITY_TIMEOUT);
        } catch (SQLException e) {
            refusal.addSuppressed(e);
            return false;
        }
    }

    /**
     * Returns whether a failure is an answer about the statement, rather than one about the connection, the
     * transaction or the server.
     */
    private static boolean isRefusal(SQLException refusal) {
        String state = refusal.getSQLState();
        return !(refusal instanceof SQLTransientException)
                && (state == null || ENVIRONMENT_STATES.stream().noneMatch(state::startsWith));
    }
}
