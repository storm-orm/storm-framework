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
package st.orm.tck;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.MINUTES;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.Operator.EQUALS;
import static st.orm.core.template.SqlInterceptor.observe;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeoutException;
import java.util.function.UnaryOperator;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.PreparedStatementTemplate;
import st.orm.core.template.QueryBuilder;

/**
 * Row lock conformance: a row that a query locks cannot be changed by another transaction until the locking transaction
 * ends, and a query that asks for a lock the database does not have is refused rather than run without it.
 *
 * <p>Each case holds the lock on one connection, and changes the row on another, on a thread of its own: the change has
 * to wait for as long as the lock is held, and to succeed after it. It changes a column that is no key, which every lock
 * has to protect.</p>
 *
 * <p>A dialect module states the locks its database has through {@link #hasShareLock()} and {@link #hasUpdateLock()}.
 * The suite creates and drops its own table, so a dialect module runs it with {@code rollback = false}.</p>
 */
@Timeout(value = 5, unit = MINUTES)
public abstract class AbstractRowLockConformanceTest {

    private static final String TABLE = "lock_item";

    /** How long a change has to wait to count as held back by the lock. */
    private static final int HELD_MILLIS = 500;

    @DbTable(TABLE)
    public record LockItem(@PK(generation = NONE) Integer id, String name) implements Entity<Integer> {}

    private static final Metamodel<LockItem, Integer> ID = Metamodel.of(LockItem.class, "id");
    private static final Metamodel<LockItem, String> NAME = Metamodel.of(LockItem.class, "name");

    private DataSource dataSource;

    /** Whether the database has a lock under which others read a row and cannot change it. */
    protected boolean hasShareLock() {
        return true;
    }

    /** Whether the database has a lock on a row for writing. */
    protected boolean hasUpdateLock() {
        return true;
    }

    /**
     * {@code @StormTest} resolves the data source as a parameter, so it is bound here rather than injected into the
     * field directly. The drop guards against a table a previous run left behind.
     */
    @BeforeEach
    final void prepare(DataSource dataSource) throws SQLException {
        this.dataSource = dataSource;
        drop();
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE " + TABLE + " (id INT PRIMARY KEY, name VARCHAR(100) NOT NULL)");
        }
        PreparedStatementTemplate.ORM(dataSource).entity(LockItem.class).insert(new LockItem(1, "free"));
    }

    @AfterEach
    final void drop() {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("DROP TABLE " + TABLE);
        } catch (SQLException ignored) {
            // The table was not there to drop: not every dialect spells the drop conditionally.
        }
    }

    private Connection transaction() throws SQLException {
        var connection = dataSource.getConnection();
        connection.setAutoCommit(false);
        return connection;
    }

    private static List<LockItem> read(ORMTemplate orm, UnaryOperator<QueryBuilder<LockItem, LockItem, Integer>> lock) {
        return lock.apply(orm.entity(LockItem.class).select().where(ID, EQUALS, 1)).getResultList();
    }

    /** Asserts that a change of the row by another transaction waits until the one that locks it ends. */
    private void assertHoldsBackAChange(UnaryOperator<QueryBuilder<LockItem, LockItem, Integer>> lock) throws Exception {
        CompletableFuture<Integer> change;
        try (var locking = transaction()) {
            assertEquals(List.of(new LockItem(1, "free")), read(PreparedStatementTemplate.ORM(locking), lock));
            var started = new CountDownLatch(1);
            change = CompletableFuture.supplyAsync(() -> {
                try (var changing = transaction()) {
                    started.countDown();
                    int changed = PreparedStatementTemplate.ORM(changing).entity(LockItem.class).update()
                            .set(NAME, "changed").where(ID, EQUALS, 1).executeUpdate();
                    changing.commit();
                    return changed;
                } catch (SQLException e) {
                    throw new PersistenceException(e);
                }
            });
            assertTrue(started.await(60, SECONDS));
            assertThrows(TimeoutException.class, () -> change.get(HELD_MILLIS, MILLISECONDS),
                    "The row was changed while it was locked.");
            locking.commit();
        }
        assertEquals(1, change.get(60, SECONDS));
        assertEquals("changed", PreparedStatementTemplate.ORM(dataSource).entity(LockItem.class).getById(1).name());
    }

    /** Asserts that the lock is refused, and that no statement runs without it. */
    private void assertRefused(String method, UnaryOperator<QueryBuilder<LockItem, LockItem, Integer>> lock) {
        var orm = PreparedStatementTemplate.ORM(dataSource);
        var statements = new ArrayList<String>();
        var refused = assertThrows(PersistenceException.class,
                () -> observe(sql -> statements.add(sql.statement()), () -> read(orm, lock)));
        assertEquals("%s is not supported: %s has no such lock on a row.".formatted(method, orm.dialect().name()),
                refused.getMessage());
        assertEquals(List.of(), statements);
    }

    @Test
    public void aShareLockHoldsBackAChange() throws Exception {
        if (hasShareLock()) {
            assertHoldsBackAChange(QueryBuilder::forShare);
        } else {
            assertRefused("forShare()", QueryBuilder::forShare);
        }
    }

    @Test
    public void anUpdateLockHoldsBackAChange() throws Exception {
        if (hasUpdateLock()) {
            assertHoldsBackAChange(QueryBuilder::forUpdate);
        } else {
            assertRefused("forUpdate()", QueryBuilder::forUpdate);
        }
    }

    @Test
    public void twoTransactionsShareAShareLock() throws Exception {
        assumeTrue(hasShareLock(), "The database has no shared lock on a row.");
        try (var first = transaction(); var second = transaction()) {
            var expected = List.of(new LockItem(1, "free"));
            assertEquals(expected, read(PreparedStatementTemplate.ORM(first), QueryBuilder::forShare));
            assertEquals(expected, read(PreparedStatementTemplate.ORM(second), QueryBuilder::forShare));
            first.rollback();
            second.rollback();
        }
    }
}
