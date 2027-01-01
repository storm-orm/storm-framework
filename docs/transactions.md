import Tabs from '@theme/Tabs';
import TabItem from '@theme/TabItem';

# Transactions

Storm does not invent new transaction abstractions. It supports the standard semantics directly and plugs into the transaction management you already run.

Storm works directly with JDBC transactions and supports both programmatic and declarative transaction management. For Kotlin, Storm provides a coroutine-friendly API inspired by Exposed. For Java, Storm provides the same programmatic API through `Transactions.transaction(...)`, and integrates with Spring's transaction management or works directly with JDBC connections.

---

<Tabs groupId="language">
<TabItem value="kotlin" label="Kotlin" default>

Storm for Kotlin provides a fully programmatic transaction solution (following the style popularized by [Exposed](https://github.com/JetBrains/Exposed)) that is **completely coroutine-friendly**. It supports **all isolation levels and propagation modes** found in traditional transaction management systems. You can freely switch coroutine dispatchers within a transaction (offload CPU-bound work to `Dispatchers.Default` or IO work to `Dispatchers.IO`) and still remain in the **same active transaction**.

While Storm's `transaction { }` blocks look similar to Exposed's, Storm goes further by supporting seven Spring-style propagation modes (`REQUIRED`, `REQUIRES_NEW`, `NESTED`, `MANDATORY`, `SUPPORTS`, `NOT_SUPPORTED`, `NEVER`). Exposed's native transaction API only supports basic nesting (shared transaction) and savepoint-based nesting (`useNestedTransactions = true`), without the ability to suspend an outer transaction, enforce transactional context, or run non-transactionally. See [Storm vs Exposed](comparison.md#storm-vs-exposed) for a detailed comparison.

The API is designed around Kotlin's type system and coroutine model. Import the transaction functions from `st.orm.template` and the option enums from `st.orm` (shared with the Java API):

```kotlin
import st.orm.template.transaction
import st.orm.template.transactionBlocking
import st.orm.TransactionPropagation.*
import st.orm.TransactionIsolation.*
```

### Suspend Transactions

Use `transaction` for coroutine code:

```kotlin
transaction {
    orm.removeAll<Visit>()
    orm insert User(email = "alice@example.com", name = "Alice")
    // Commits automatically on success, rolls back on exception
}
```

Suspend transactions allow **context switching** without losing the active transaction:

```kotlin
transaction {
    val orders = orderRepository.findPendingOrders()

    withContext(Dispatchers.Default) {
        // CPU-bound work on another dispatcher
        heavyComputation(orders)
    }

    // Still in the same transaction
    orderRepository.update(order.copy(pending = false))
}
```

### Blocking Transactions

Use `transactionBlocking` for synchronous code:

```kotlin
transactionBlocking {
    orm.removeAll<Visit>()
    orm insert User(email = "alice@example.com", name = "Alice")
    // Commits automatically on success, rolls back on exception
}
```

### Transaction Propagation

Propagation modes control how transactions interact when transactional code calls other transactional code. They are what lets each method state its own transactional requirements without knowing who calls it.

Storm supports seven Spring-style propagation modes.

#### REQUIRED (Default)

Joins an existing transaction if one is active, otherwise creates a new one. This is the most common mode: it allows methods to participate in a larger transactional context while still working standalone.

When called without an existing transaction, a new transaction is started:

```
[BEGIN] → insert(user) → insert(order) → [COMMIT]
```

When called within an existing transaction, the operations join that transaction. All operations commit or rollback together:

```
[BEGIN]
   ↓
   insert(user)
   ↓
   ┌─ transaction(REQUIRED) ─┐
   │  insert(order)          │  ← joins outer transaction
   └─────────────────────────┘
   ↓
   insert(payment)
   ↓
[COMMIT]  ← all three inserts committed together
```

In this example, `orderService.createOrder()` participates in the same transaction. If either operation fails, both are rolled back:

```kotlin
transaction(propagation = REQUIRED) {
    userRepository.insert(user)
    orderService.createOrder(order)  // Joins this transaction
}
```

**Use cases:** The default for most operations. Use when operations should be atomic with their caller.

#### REQUIRES_NEW

Always creates a new, independent transaction. If an outer transaction exists, it is suspended until the inner transaction completes. The inner transaction commits or rolls back independently of the outer one.

The following diagram shows the outer transaction being suspended while the inner transaction runs. Notice that the inner transaction commits before the outer transaction fails, so the audit log persists even though the outer transaction rolls back:

```
[BEGIN outer]
   ↓
   insert(user)
   ↓
   ~~~ outer suspended ~~~
   ↓
   [BEGIN inner]
      ↓
      insert(audit_log)
      ↓
   [COMMIT inner]  ← committed independently
   ↓
   ~~~ outer resumed ~~~
   ↓
   insert(order)
   ↓
[ROLLBACK outer]  ← audit_log survives!
```

This pattern is useful for audit logging. The audit record is preserved regardless of whether the business operation succeeds:

```kotlin
transaction {
    userRepository.insert(user)

    // Audit log commits even if outer transaction fails
    transaction(propagation = REQUIRES_NEW) {
        auditRepository.insert(AuditLog("User creation attempted"))
    }

    orderRepository.insert(order)  // If this fails, audit log is preserved
}
```

**Use cases:** Audit logging, error tracking, metrics recording, or any operation that must persist regardless of the outer transaction's outcome.

#### NESTED

Creates a savepoint within the current transaction. If the nested block fails, only changes since the savepoint are rolled back, and the outer transaction can continue. Unlike `REQUIRES_NEW`, nested transactions share the same database connection and only fully commit when the outer transaction commits. If no transaction exists, behaves like `REQUIRED`.

When the nested block succeeds, the savepoint is released and all changes commit together with the outer transaction:

```
[BEGIN]
   ↓
   insert(order)
   ↓
   [SAVEPOINT]
      ↓
      insert(discount)
      ↓
   [RELEASE SAVEPOINT]
   ↓
   insert(payment)
   ↓
[COMMIT]  ← all three inserts committed
```

When the nested block fails or calls `setRollbackOnly()`, only changes within the savepoint are discarded. The outer transaction continues with its prior work intact:

```
[BEGIN]
   ↓
   insert(order)           ✓ kept
   ↓
   [SAVEPOINT]
      ↓
      insert(discount)     ✗ discarded
      insert(bonus)        ✗ discarded
      ↓
   [ROLLBACK TO SAVEPOINT]
   ↓
   insert(payment)         ✓ kept
   ↓
[COMMIT]  ← order + payment committed, discount + bonus discarded
```

This pattern is useful for optional operations that shouldn't abort the main flow. Here, the discount is applied if a valid promo code exists, but the order proceeds either way:

```kotlin
transaction {
    val order = orderRepository.insertAndFetch(newOrder)

    transaction(propagation = NESTED) {
        val promo = promoRepository.findByCode(promoCode) ?: return@transaction
        discountRepository.insert(Discount(order.id, promo.amount))

        if (promo.expired) {
            setRollbackOnly()  // Rolls back the discount insert
        }
    }

    // Continues regardless of whether discount was applied
    paymentRepository.insert(Payment(order.id, calculateTotal(order)))
}
```

**Use cases:** Optional features that shouldn't abort the main flow, retry logic within a transaction, or "best effort" operations.

#### MANDATORY

Requires an active transaction; throws `IllegalTransactionStateException` if none exists. Use this to enforce that a method is never called outside a transactional context. This is a defensive programming technique to catch integration errors early.

```
No transaction active:
   transaction(MANDATORY) → ✗ IllegalTransactionStateException

Transaction active:
   [BEGIN]
      ↓
      transaction(MANDATORY) → ✓ joins outer
      ↓
   [COMMIT]
```

This pattern is useful for operations that must never run standalone. A fund transfer should always be part of a larger transactional context:

```kotlin
// In a repository or service that must run within a transaction
suspend fun transferFunds(from: Account, to: Account, amount: BigDecimal) {
    transaction(propagation = MANDATORY) {
        // Guaranteed to be in a transaction. Fails fast if not.
        accountRepository.debit(from, amount)
        accountRepository.credit(to, amount)
    }
}
```

**Use cases:** Critical operations that must be part of a larger transaction, enforcing transactional boundaries in service layers.

#### SUPPORTS

Uses an existing transaction if available, otherwise runs without one. The code adapts to its calling context: transactional when called from a transaction, non-transactional otherwise.

```
No transaction active:
   transaction(SUPPORTS) → runs without transaction

Transaction active:
   [BEGIN]
      ↓
      transaction(SUPPORTS) → joins outer transaction
      ↓
   [COMMIT]
```

This pattern is useful for read operations that don't require transactional guarantees but benefit from them when available:

```kotlin
suspend fun findUserById(id: Long): User? {
    return transaction(propagation = SUPPORTS) {
        // Benefits from transactional consistency if caller has a transaction,
        // but works fine standalone for simple lookups
        userRepository.findById(id)
    }
}
```

**Use cases:** Read-only operations, caching layers, or queries that benefit from transactional consistency when available but don't require it.

#### NOT_SUPPORTED

Suspends any active transaction and runs non-transactionally. The outer transaction resumes after the block completes. The suspended transaction's locks are retained, but this block won't see uncommitted changes from it.

```
[BEGIN outer]
   ↓
   insert(order)
   ↓
   ~~~ outer suspended ~~~
   ↓
   callExternalApi()  ← runs without transaction
   ↓
   ~~~ outer resumed ~~~
   ↓
   insert(confirmation)
   ↓
[COMMIT outer]
```

This pattern is useful for operations that shouldn't hold database resources or need to see committed data:

```kotlin
transaction {
    orderRepository.insert(order)

    // External API call shouldn't hold database locks
    transaction(propagation = NOT_SUPPORTED) {
        paymentGateway.processPayment(order.total)  // May take time
    }

    orderRepository.markAsPaid(order.id)
}
```

**Use cases:** External API calls, long-running computations, operations that must see committed data from other transactions, or reducing lock contention.

#### NEVER

Fails with `IllegalTransactionStateException` if a transaction is active. Use this to enforce that code runs outside any transactional context. This is the opposite of `MANDATORY`, serving as a defensive check to prevent accidental transactional execution.

```
No transaction active:
   transaction(NEVER) → ✓ runs without transaction

Transaction active:
   [BEGIN]
      ↓
      transaction(NEVER) → ✗ IllegalTransactionStateException
```

This pattern is useful for operations that should never participate in a transaction, such as batch jobs that manage their own transaction boundaries:

```kotlin
suspend fun runBatchJob() {
    transaction(propagation = NEVER) {
        // Ensures this is never accidentally called within another transaction
        // Each batch item will manage its own transaction
        items.forEach { item ->
            transaction {
                processItem(item)
            }
        }
    }
}
```

**Use cases:** Batch operations with custom transaction boundaries, operations that must see real-time committed data, or enforcing architectural boundaries.

#### Propagation Summary

| Mode | No Active Tx | Active Tx Exists |
|------|--------------|------------------|
| `REQUIRED` | Create new | Join existing |
| `REQUIRES_NEW` | Create new | Suspend outer, create new |
| `NESTED` | Create new | Create savepoint |
| `MANDATORY` | **Error** | Join existing |
| `SUPPORTS` | Run without tx | Join existing |
| `NOT_SUPPORTED` | Run without tx | Suspend outer, run without tx |
| `NEVER` | Run without tx | **Error** |

"Active Tx Exists" is a property of the enclosing block, not of what it has done so far. A block declares a
transaction by its propagation: `REQUIRED`, `REQUIRES_NEW`, `NESTED` and `MANDATORY` blocks are transactional,
`NOT_SUPPORTED` and `NEVER` blocks are not, and `SUPPORTS` is whatever its enclosing block is. So a `REQUIRED`
block inside a `NOT_SUPPORTED` block starts a transaction of its own rather than sharing the connection the
non-transactional block runs on, `MANDATORY` inside `NOT_SUPPORTED` fails, `NEVER` inside `NOT_SUPPORTED`
runs, and `NEVER` inside a `REQUIRED` block fails whether or not that block has executed a statement yet.

### Isolation Levels

Transactions running at the same time can interfere with each other. The SQL standard defines four isolation levels, each preventing a different set of concurrency anomalies.

Storm exposes all four through its API, so the consistency-performance trade-off is yours to make. Most applications are fine on the database default (usually `READ_COMMITTED`); the cases that are not are worth recognizing.

#### Concurrency Phenomena

The three phenomena the isolation levels prevent. Each is a different way concurrent transactions can produce unexpected results:

| Phenomenon | Description |
|------------|-------------|
| **Dirty Read** | Reading uncommitted changes from another transaction that might roll back |
| **Non-Repeatable Read** | Reading the same row twice yields different values because another transaction modified it |
| **Phantom Read** | Re-executing a query returns new rows that another transaction inserted |

#### READ_UNCOMMITTED

The lowest isolation level. Transactions can see uncommitted changes from other transactions, which means you might read data that will never actually be committed (dirty reads). This offers the highest concurrency but the weakest consistency guarantees.

The following timeline shows two concurrent transactions. Transaction A reads a user that Transaction B inserted but hasn't committed yet. When Transaction B rolls back, the data Transaction A read effectively never existed:

```
Time    Transaction A                   Transaction B
─────────────────────────────────────────────────────────────────────
 t1     [BEGIN]
 t2                                     [BEGIN]
 t3                                     INSERT user ('Alice')
 t4     SELECT → sees 'Alice'           (not committed yet)
        ↑ dirty read!
 t5                                     [ROLLBACK]
 t6     SELECT → empty
        ↑ data disappeared!
 t7     [COMMIT]
```

This level is rarely used in practice, but can be useful when you need approximate results and maximum performance:

```kotlin
transaction(isolation = READ_UNCOMMITTED) {
    // Can see uncommitted changes - use with caution
    val count = userRepository.count()  // May include uncommitted rows
}
```

**Use cases:** Approximate counts for dashboards, monitoring queries, or any scenario where "close enough" is acceptable and performance matters more than accuracy.

> **Note:** At `READ_UNCOMMITTED` and `READ_COMMITTED` isolation levels, Storm returns fresh data from the database on every read rather than cached instances. This ensures repeated reads see the latest database state. Dirty checking remains available at all isolation levels. Storm stores observed state for detecting changes even when not returning cached instances, in every transaction that accepts writes. See [dirty checking](dirty-checking.md) for details.

#### READ_COMMITTED

Transactions only see data that has been committed. This prevents dirty reads: you will never see data that might be rolled back. However, if you read the same row twice, you might get different values if another transaction modified and committed it in between (non-repeatable read).

In this timeline, Transaction A reads a balance of 1000. While it's still running, Transaction B updates and commits a new balance. When Transaction A reads again, it sees the new value:

```
Time    Transaction A                   Transaction B
─────────────────────────────────────────────────────────────────────
 t1     [BEGIN]
 t2     SELECT balance → 1000
 t3                                     [BEGIN]
 t4                                     UPDATE balance = 500
 t5                                     [COMMIT]
 t6     SELECT balance → 500
        ↑ non-repeatable read!
 t7     [COMMIT]
```

This is the default isolation level for most databases and applications. It provides a good balance between consistency and concurrency:

```kotlin
transaction(isolation = READ_COMMITTED) {
    val user = userRepository.findById(id)

    // Another transaction might modify the user here

    val sameUser = userRepository.findById(id)
    // sameUser might have different values than user
}
```

**Use cases:** The default choice for most applications. Suitable for operations where seeing the latest committed data is more important than having a consistent snapshot throughout the transaction.

> **Note:** Storm's [entity cache](entity-cache.md) behavior varies by isolation level. At `READ_COMMITTED`, fresh data is fetched on each read. At `REPEATABLE_READ` and above, cached instances are returned for consistent entity identity.

#### REPEATABLE_READ

Guarantees that if you read a row once, subsequent reads return the same data, even if other transactions modify and commit changes to that row. The transaction works with a consistent snapshot taken at the start. However, phantom reads may still occur: new rows inserted by other transactions can appear in range queries.

This timeline shows Transaction A getting consistent results for the same row, even though Transaction B modified it. The snapshot isolation ensures Transaction A sees the value as of when it started:

```
Time    Transaction A                   Transaction B
─────────────────────────────────────────────────────────────────────
 t1     [BEGIN]
 t2     SELECT balance → 1000
 t3                                     [BEGIN]
 t4                                     UPDATE balance = 500
 t5                                     [COMMIT]
 t6     SELECT balance → 1000
        ↑ same value (snapshot)
 t7     [COMMIT]
```

However, phantom reads can still occur with range queries. New rows that match the query criteria can appear between executions:

```
Time    Transaction A                   Transaction B
─────────────────────────────────────────────────────────────────────
 t1     [BEGIN]
 t2     SELECT pending orders → 3 rows
 t3                                     [BEGIN]
 t4                                     INSERT new pending order
 t5                                     [COMMIT]
 t6     SELECT pending orders → 4 rows
        ↑ phantom row!
 t7     [COMMIT]
```

This level is useful when you need consistent reads throughout a transaction, such as generating reports or performing calculations that must be internally consistent:

```kotlin
transaction(isolation = REPEATABLE_READ) {
    val user = userRepository.findById(id)

    // Even if another transaction modifies this user and commits,
    // we'll keep seeing the original values

    processUser(user)

    val sameUser = userRepository.findById(id)
    // Guaranteed: user == sameUser
}
```

**Use cases:** Financial calculations, generating reports, audit trails, or any scenario where you need a stable view of the data throughout the transaction.

#### SERIALIZABLE

The highest isolation level. Transactions execute as if they were run one after another (serially), even though they may actually run concurrently. This prevents all concurrency phenomena, including phantom reads. The database achieves this through locking or optimistic concurrency control, which may cause transactions to block or fail and retry.

In this timeline, Transaction B's insert is blocked (or will fail on commit) because Transaction A has read the range of pending orders. This ensures Transaction A sees a consistent set of rows throughout:

```
Time    Transaction A                   Transaction B
─────────────────────────────────────────────────────────────────────
 t1     [BEGIN]
 t2     SELECT pending orders → 3 rows
 t3                                     [BEGIN]
 t4                                     INSERT new pending order
                                        ↑ BLOCKED (or fails on commit)
 t5     SELECT pending orders → 3 rows
        ↑ no phantoms
 t6     [COMMIT]
 t7                                     ↑ now proceeds (or retries)
 t8                                     [COMMIT]
```

Use this level when correctness is critical and you cannot tolerate any anomalies. Be prepared for lower throughput and for transactions that fail with a `TransientPersistenceException` and need to run again (see [Rerunning a Transaction](#rerunning-a-transaction)):

```kotlin
transaction(isolation = SERIALIZABLE) {
    // Check seat availability and book atomically
    val availableSeats = seatRepository.findAvailable(flightId)

    if (availableSeats.isNotEmpty()) {
        // No other transaction can insert/modify seats for this flight
        // until we commit, which prevents double-booking
        seatRepository.book(availableSeats.first(), passengerId)
    }
}
```

**Use cases:** Booking systems, inventory management, financial transfers, or any operation where race conditions could cause serious problems like double-booking or overselling.

#### Isolation Level Summary

| Level | Dirty Read | Non-Repeatable Read | Phantom Read | Performance |
|-------|------------|---------------------|--------------|-------------|
| `READ_UNCOMMITTED` | Possible | Possible | Possible | Highest |
| `READ_COMMITTED` | Prevented | Possible | Possible | High |
| `REPEATABLE_READ` | Prevented | Prevented | Possible* | Medium |
| `SERIALIZABLE` | Prevented | Prevented | Prevented | Lowest |

*Some databases (e.g., PostgreSQL, MySQL/InnoDB) also prevent phantom reads at `REPEATABLE_READ` using snapshot isolation.

#### Isolation in Joined Blocks

The isolation level belongs to the transaction that owns the connection, and a database refuses to change it once a statement has run in the transaction. A `REQUIRED`, `SUPPORTS`, `MANDATORY` or `NESTED` block inside an open transaction therefore runs at that transaction's level. It may state that level or a lower one, which the transaction already honours. A block that states a stricter level is refused with an `IllegalTransactionStateException` naming both levels, as is any stated level inside a transaction running at the database default, whose level Storm does not know. A refused block fails as a joined block does, so the transaction it joined rolls back with it. State the level on the outermost block, open the block with `REQUIRES_NEW` for a transaction of its own, or leave its level unstated.

```kotlin
transaction(isolation = READ_COMMITTED) {
    transaction(isolation = SERIALIZABLE) {
        // IllegalTransactionStateException: states SERIALIZABLE but joins a READ_COMMITTED transaction
    }
    transaction(isolation = READ_UNCOMMITTED) {
        // Joins, and runs at READ_COMMITTED
    }
    transaction(propagation = REQUIRES_NEW, isolation = SERIALIZABLE) {
        // A transaction of its own, at SERIALIZABLE
    }
}
```

A default set with `setGlobalTransactionOptions` or `withTransactionOptions` is what a block states when it names no level of its own, and it counts the same way: a stricter default inside an outer block that explicitly lowered the level is refused as well. The [entity cache](entity-cache.md) follows the transaction that owns the connection. A joined block inside a `REPEATABLE_READ` transaction returns cached instances whether or not it states a level, and a block outside any transaction, opened with `NOT_SUPPORTED` or `NEVER`, reads no snapshot and returns fresh instances whatever it states. The same rules hold for a block inside a Spring-managed transaction, `@Transactional(isolation = ...)` included. A manager configured with `validateExistingTransaction` applies Spring's stricter rule, that a stated level must equal the transaction's, and its refusal is reported against the block the same way.

#### Choosing an Isolation Level

Start with `READ_COMMITTED` (often the database default) and only increase isolation when you have a specific consistency requirement. Here's a guide for common scenarios:

**Simple CRUD operations:** Use `READ_COMMITTED`. Seeing the latest committed data is usually what you want:

```kotlin
transaction(isolation = READ_COMMITTED) {
    userRepository.update(user)
}
```

**Reports and calculations:** Use `REPEATABLE_READ` when you need multiple queries to see a consistent snapshot. This ensures totals, counts, and details all reflect the same point in time:

```kotlin
transaction(isolation = REPEATABLE_READ) {
    val total = orderRepository.sumByUser(userId)
    val count = orderRepository.countByUser(userId)
    val average = total / count  // Safe: total and count are consistent
}
```

**Critical operations with race conditions:** Use `SERIALIZABLE` when concurrent transactions could cause problems like double-booking or overselling. The performance cost is worth the correctness guarantee:

```kotlin
transaction(isolation = SERIALIZABLE) {
    val inventory = inventoryRepository.findByProduct(productId)
    if (inventory.quantity >= requestedQuantity) {
        // Without SERIALIZABLE, two concurrent transactions could both
        // pass this check and oversell
        inventoryRepository.decrease(productId, requestedQuantity)
        orderRepository.create(order)
    }
}
```

### Rerunning a Transaction

A deadlock, a serialization failure or an optimistic lock conflict fails with a `TransientPersistenceException`: the failure stems from concurrent activity, and running the whole transaction again may succeed. The dialect recognises its database's codes, so the classification is the same on every database, and the same whether a statement reports the failure or the commit does, as a database that detects a serialization conflict only at commit reports it. A lock wait that runs out and a lost connection, including one lost during the commit, are not transient. See [Deadlocks and Serialization Failures](error-handling.md#deadlocks-and-serialization-failures).

`retries` reruns the block on such a failure. It counts the reruns after the first attempt, so `retries = 2` runs the block up to three times, and it defaults to `0`:

```kotlin
transaction(isolation = SERIALIZABLE, retries = 2) {
    inventoryRepository.decrease(productId, requestedQuantity)
    val created = orderRepository.insertAndFetch(order)
    onCommit { emailService.sendOrderConfirmation(created) }
}
```

`transactionBlocking` takes the same parameter. The rerun decides on Storm's classification of the failure, not on the type of the exception, so it holds under any exception mapper: under Spring the failure surfaces as a `TransientDataAccessException` and the block still reruns. A block whose commit fails transiently reruns too, also when Spring's transaction manager runs the commit for it. Every other failure leaves the block at the attempt it occurred in. When the last attempt fails, its exception leaves the block with the earlier attempts' failures as suppressed. Each rerun logs one line at INFO on the `st.orm.transaction` logger, naming the attempt and the failure.

Each attempt is a transaction of its own. The timeout counts from the start of the attempt, and the callbacks an attempt registers fire by that attempt's outcome: a failed attempt fires its `onRollback` and `onCompletion(false)`, and `onCommit` fires for the attempt that committed only. Between attempts the block pauses for a short, jittered time that grows per attempt: the suspend variant waits with `delay`, the blocking variant sleeps. A cancelled coroutine or an interrupted thread stops the reruns.

A rerun starts the transaction over, so only a block that starts its own transaction can take `retries`: `REQUIRES_NEW`, or `REQUIRED` or `NESTED` while no transaction is active. A block that joins an active transaction, including one Spring manages, or that runs without a transaction fails at its start with `IllegalTransactionStateException` when `retries` is above `0`; state the count on the block that starts the transaction. The count is not a transaction option: it is never inherited from thread or global defaults, and holds only for the block that states it.

A block that may be rerun touches nothing outside the database except through `onCommit`. Its database writes roll back with the failed attempt, but anything else it does happens again: a message sent, a call to another service, a change to state the block captured. `onCommit` keeps such work out of the failed attempts, within limits:

- **It runs at most once.** A crash between the commit and the callback loses it. A side effect that must not be lost goes into an outbox row written in the transaction, which a separate process delivers after the commit.
- **Captured state repeats.** A block that adds to a list or a counter it captured from outside adds again on every attempt. Build such state inside the block, or reset it at its start.
- **Writes outside the database repeat.** A file written, a cache updated or a request sent from the block itself, rather than from `onCommit`, happens once per attempt.

### Transaction Timeout

Long-running transactions hold database locks and consume connection pool resources. Setting a timeout ensures that a stuck or unexpectedly slow transaction is automatically rolled back rather than blocking indefinitely. The timeout is measured from the start of the transaction block.

```kotlin
transaction(timeoutSeconds = 30) {
    orm.removeAll<Visit>()
    delay(35_000)  // Will cause timeout
}
```

Storm holds a block to its deadline at every statement and again when the block completes. Each statement runs with the time left until the deadline as its query timeout, in whole seconds rounded up, so a statement that runs past the deadline is cancelled, and the block completes with `TransactionTimedOutException` whether the driver reports a timeout or, as some do, the cancellation of the statement. A driver that applies the query timeout as the time to wait for a lock, as the SQLite driver does, lets the statement run to its end, and the block completes with the timeout once it returns. A statement issued once the deadline has passed is refused with `TransactionTimedOutException` before it reaches the database: a block past its deadline can only complete with that exception, so the statement's work would be rolled back, or, outside a transaction, committed by a block that reports failure. A block that completes after its deadline, having spent the time outside the database as the example above does, raises the same exception and rolls back. A block made of many short statements therefore stops at its deadline instead of running its remaining statements only to roll them back.

The timeout is optional, so leaving it unset is how a block runs without one, and `timeoutSeconds = 0` means no time is left: the block's first statement is refused. Spring's `DataSourceTransactionManager` reads a zero timeout the same way, and marks `TIMEOUT_DEFAULT` (`-1`) as having none, since its timeout is a plain `int`.

### Transaction Cancellation

Cancelling the coroutine of a suspend `transaction { }` cancels the transaction. The statement the block is blocked on is stopped through the driver, which asks the database to abandon it, no further statement runs in the block, and the block fails at that statement, so the transaction rolls back and releases its connection. The block completes with the coroutine's `CancellationException`, as any cancelled coroutine does, never with the driver's error for the stopped statement. A search box that suggests as the user types is the typical case: every keystroke aborts the previous request, and the query that request was running stops with it instead of running to its end on the database.

```kotlin
get("/api/users/suggestions") {
    val input = call.request.queryParameters.getOrFail("query")
    val users = transaction(readOnly = true) {
        orm.selectFrom<User>()
            .where(suggest(input, User_.email))
            .limit(6)
            .resultList
    }
    call.respond(users)
}
```

A cancellation states no further interest in the block's work, not an outcome: a block whose statements all completed before it arrived commits as usual. A joined block that fails this way dooms the transaction it joined, as any failing joined block does. Outside a `transaction { }` block a statement runs to its end whatever happens to the coroutine, so a query a client may abort belongs in one. Whether a server engine cancels a handler when the client aborts its request is the engine's choice; `withTimeout` cancels on its own.

The handle a block receives cancels the transaction the same way with `cancel()`, from any thread or coroutine, which is how a blocking block is cancelled and how a suspending block is cancelled by a party that holds no reference to its coroutine, such as a watchdog or a stop action. The block hands its handle out and fails at the statement the cancellation stops, or at its next one, with a `PersistenceException`:

```kotlin
val handle = CompletableFuture<Transaction>()
executor.submit {
    transactionBlocking {
        handle.complete(this)
        orm.selectFrom<Visit>().where(...).resultList
    }
}
// Once the result is no longer wanted:
handle.join().cancel()
```

A blocking block whose thread is interrupted is refused its next statement as well. The interrupt does not reach a statement that is already running, since a driver does not observe it, and on a virtual thread it closes the connection instead, so a running statement is stopped through the handle.

### Read-Only Transactions

JDBC defines the read-only flag as a hint, and drivers treat it as one: some carry it to the server, some keep it to themselves. Storm makes read-only mean the same thing on every database, in two layers. An `INSERT`, `UPDATE` or `DELETE` issued inside a read-only transaction, through a repository or as a template, is refused with `ReadOnlyTransactionException` before it reaches the database. An `update` or `upsert` of an entity is refused whether or not the entity changed: [dirty checking](dirty-checking.md) issues no statement for an entity that did not change, so the repository refuses the update before that check. A write in a form Storm does not recognise, such as a stored procedure call or a `MERGE`, reaches the database, and where the driver does not carry the flag, the dialect opens the transaction read-only on the server itself: on Oracle and MariaDB, Storm sends `SET TRANSACTION READ ONLY` as the transaction's first statement. PostgreSQL, MySQL and MariaDB refuse such a write with SQL state 25006 or the driver's own state, Oracle with ORA-01456; H2, SQL Server and SQLite have no server-side mode and execute it. Marking a transaction read-only also lets the database take lighter locks, and on Oracle it reads the whole transaction from one snapshot. That snapshot is taken when the transaction opens, and Oracle refuses to read a table from it whose definition changed in the same second, with ORA-01466; a read-only transaction opened in the second a migration altered the table it reads therefore fails, and succeeds on the retry.

```kotlin
transaction(readOnly = true) {
    val users = orm.findAll<User>()
    orm remove users.first()  // ReadOnlyTransactionException
}
```

The mode belongs to the transaction that owns the connection, and a block that declares itself read-only holds that promise for its own body. A `REQUIRED` block inside a read-only transaction joins it and is read-only too, whatever it declares; a write from inside one needs a transaction of its own, opened with `REQUIRES_NEW`, or a read-write enclosing transaction. A block that declares `readOnly = true` inside a read-write transaction joins it without changing the connection's mode, and Storm refuses the writes issued inside it, from the blocks it encloses included; the database side of the mode, the lighter locks and the dialect's statement, belongs to the transaction and is not applied for the block. The same holds under Spring-managed transactions, `@Transactional(readOnly = true)` included; inside a Spring transaction Storm did not open, the transaction manager's `enforceReadOnly` setting stands in for the dialect's statement.

A read-only transaction also holds less memory. At `READ_COMMITTED` or lower, Storm keeps no [dirty checking state](entity-cache.md#cache-behavior) for the rows it reads, since no update can follow in it, so a transaction that streams a large table holds only the rows the application holds. This follows the transaction that owns the connection: a read-only block that joins a read-write transaction keeps its rows, because an update can follow once the block ends.

### Manual Rollback

Sometimes you need to abort a transaction based on a runtime condition rather than an exception. Calling `setRollbackOnly()` marks the transaction for rollback without throwing. The block continues executing, but the transaction rolls back when it completes instead of committing.

```kotlin
transaction {
    orm.removeAll<Visit>()

    if (someCondition) {
        setRollbackOnly()  // Mark for rollback
    }
    // Transaction will roll back instead of commit
}
```

### Transaction Callbacks

Database transactions often need to trigger side effects, but only when the outcome is certain. Sending a confirmation email before the order is committed risks notifying a customer about an order that never persisted. Conversely, cleanup logic (releasing external locks, closing temporary resources) should run after a rollback, not during regular flow where it might mask the real failure.

Storm's `onCommit` and `onRollback` callbacks solve this by letting you register logic that fires **after** the physical transaction completes. Callbacks are registered inside the transaction block but execute outside it, once the outcome is final. Note that running such logic right after the block is not a substitute: with `REQUIRED` propagation the block may have joined an outer transaction, in which case the end of the block commits nothing and the outer transaction may still roll back. Callbacks bind to the physical transaction, so they remain correct however deeply the block is nested.

Work that has to happen either way, such as releasing a lock or closing a span, registers once with `onCompletion`, which receives whether the transaction committed. `onCommit` and `onRollback` stay the simpler form when only one outcome is of interest, and say so at the registration site.

#### Basic Usage

Register callbacks anywhere inside a `transaction` or `transactionBlocking` block:

```kotlin
transaction {
    val order = orderRepository.insertAndFetch(newOrder)
    inventoryRepository.decrease(order.productId, order.quantity)

    onCommit {
        // Only runs after the transaction has successfully committed.
        // The order and inventory changes are durable at this point.
        emailService.sendOrderConfirmation(order)
        eventBus.publish(OrderCreatedEvent(order.id))
    }

    onRollback {
        // Only runs after the transaction has rolled back.
        // No changes were persisted.
        metrics.increment("orders.failed")
    }

    onCompletion { committed ->
        // Runs either way; committed says which outcome it followed.
        lockService.release(order.id)
    }
}
```

In a block with [`retries`](#rerunning-a-transaction), every failed attempt fires its own `onRollback`, so a counter such as `orders.failed` counts failed attempts, not failed orders.

Both variants work identically with `transactionBlocking`:

```kotlin
transactionBlocking {
    cacheRepository.update(entry)

    onCommit {
        cache.invalidate(entry.key)  // Evict stale cache entry only after new data is durable
    }
}
```

#### When Callbacks Fire

Callbacks are deferred until the transaction outcome is determined. The following table summarizes the trigger conditions:

| Scenario | `onCommit` | `onRollback` | `onCompletion` receives |
|----------|------------|--------------|-------------------------|
| Block completes normally | Fires | Does not fire | `true` |
| Block throws an exception | Does not fire | Fires | `false` |
| `setRollbackOnly()` called, block completes | Does not fire | Fires | `false` |
| Transaction timeout expires | Does not fire | Fires | `false` |
| Commit itself throws (e.g., constraint violation during flush) | Does not fire | Fires | `false` |

The key guarantee is that `onCommit` callbacks only execute when data is actually durable. If the commit itself fails for any reason, `onCommit` callbacks are skipped and `onRollback` callbacks run instead. `onCompletion` fires in every scenario and receives `true` exactly when the data is durable.

This timeline shows the execution order for a successful transaction:

```
[BEGIN]
   ↓
   insert(order)
   onCommit { sendEmail() }       ← registered, not yet executed
   onRollback { logFailure() }    ← registered, not yet executed
   ↓
[COMMIT]                          ← transaction commits successfully
   ↓
   sendEmail()                    ← onCommit fires now
                                     (onRollback is discarded)
```

And for a failed transaction:

```
[BEGIN]
   ↓
   insert(order)
   onCommit { sendEmail() }       ← registered, not yet executed
   onRollback { logFailure() }    ← registered, not yet executed
   ↓
   decreaseInventory()
   ↓
   ✗ exception thrown
   ↓
[ROLLBACK]                        ← transaction rolls back
   ↓
   logFailure()                   ← onRollback fires now
                                     (onCommit is discarded)
```

#### Multiple Callbacks and Ordering

You can register any number of callbacks. All three kinds share a single registration order: each run executes them in the order they were registered, skipping the ones that do not apply to the outcome. That makes it straightforward to reason about sequencing when multiple components register their own callbacks:

```kotlin
transaction {
    val user = userRepository.insertAndFetch(newUser)
    profileRepository.insert(Profile(userId = user.id))

    onCommit { searchIndex.addUser(user) }         // 1st
    onCommit { cache.warm(user.id) }                // 2nd
    onCommit { eventBus.publish(UserCreated(user)) } // 3rd
}
// After commit: searchIndex → cache → eventBus, in that order
```

#### Exception Handling in Callbacks

If a callback throws, the remaining callbacks still execute. This prevents one failing callback from silently skipping others. The failures surface as a `TransactionCallbackException` whose cause is the first one, with the rest attached to it as suppressed:

```kotlin
transaction {
    orderRepository.insert(order)

    onCommit { throw RuntimeException("email failed") }   // throws, but...
    onCommit { cache.invalidate(order.productId) }         // ...still executes
}
// Caller catches TransactionCallbackException: isCommitted() == true,
// cause is RuntimeException("email failed").
// cache.invalidate() ran successfully; the order IS persisted.
```

The distinct type is what lets a caller tell "the work was not persisted" apart from "the work was persisted and something after it failed". The two need opposite responses: the first is a candidate for a retry, the second usually is not, because retrying repeats work that already succeeded. `isCommitted()` says which completion the failure followed.

When the transaction itself fails and a rollback callback also throws, the callback failure does not replace the original exception: it is attached to it as suppressed, still wrapped in `TransactionCallbackException`:

```kotlin
try {
    transaction {
        onRollback { throw RuntimeException("cleanup failed") }
        throw IllegalStateException("business error")
    }
} catch (e: IllegalStateException) {
    // e.message == "business error"                       ← primary exception
    // e.suppressed[0] is TransactionCallbackException     ← callback failure,
    //   whose cause is RuntimeException("cleanup failed")    attached, not thrown
}
```

This design ensures that the root cause of a failure is never masked by callback errors.

Callbacks a block defers to a Spring-managed transaction run as Spring synchronizations and follow Spring's
rules instead: a failure there is logged by Spring rather than thrown. See
[Mixed-Usage Caveats](#mixed-usage-caveats).

#### Propagation Interaction

Callbacks are tied to the **physical** transaction, not the logical scope. This distinction matters when nesting transactions with different propagation modes.

**Joining propagations (`REQUIRED`, `NESTED`, `SUPPORTS`, `MANDATORY`):** Callbacks registered in an inner scope are deferred to the outer physical transaction. They fire when the outermost transaction commits or rolls back. This is the correct behavior, because in a joined transaction, the inner scope's changes are not durable until the outer transaction commits.

```
[BEGIN outer]
   ↓
   insert(user)
   ↓
   ┌─ transaction(REQUIRED) ──────────────────────┐
   │  insert(order)                               │
   │  onCommit { notify(order) }  ← deferred      │
   └──────────────────────────────────────────────┘
   ↓
   insert(payment)
   onCommit { sendReceipt() }     ← also deferred
   ↓
[COMMIT outer]
   ↓
   notify(order)                  ← inner callback fires now
   sendReceipt()                  ← outer callback fires now
```

A practical example: the inner service registers a callback, but it only fires when the outer transaction actually commits. If the outer transaction rolls back, the inner callback is discarded along with it:

```kotlin
// Outer transaction
transaction {
    userRepository.insert(user)

    // Inner REQUIRED: joins the outer transaction
    transaction(propagation = REQUIRED) {
        orderRepository.insert(order)
        onCommit { eventBus.publish(OrderCreated(order.id)) }
    }
    // At this point, the inner onCommit has NOT fired yet.
    // The order is not yet durable.

    paymentRepository.insert(payment)
}
// NOW the outer commits, and the inner's onCommit fires.
```

If the outer transaction rolls back (explicitly or via exception), the inner callback never fires:

```kotlin
transaction {
    transaction(propagation = REQUIRED) {
        orderRepository.insert(order)
        onCommit { eventBus.publish(OrderCreated(order.id)) }
    }

    setRollbackOnly()  // Outer rolls back everything
}
// onCommit never fires. The order was never durable.
```

**`REQUIRES_NEW`:** Creates an independent physical transaction. Callbacks registered in the inner scope fire when the **inner** transaction completes, regardless of the outer transaction's outcome:

```
[BEGIN outer]
   ↓
   insert(user)
   ↓
   ~~~ outer suspended ~~~
   ↓
   [BEGIN inner]
      ↓
      insert(audit_log)
      onCommit { notify() }
      ↓
   [COMMIT inner]
      ↓
      notify()                 ← fires immediately, inner is committed
   ↓
   ~~~ outer resumed ~~~
   ↓
[ROLLBACK outer]              ← does not affect inner's callbacks
```

This is especially useful for audit logging or event publishing that must survive regardless of the outer outcome:

```kotlin
transaction {
    userRepository.insert(user)

    transaction(propagation = REQUIRES_NEW) {
        auditRepository.insert(AuditLog("User creation attempted"))
        onCommit { auditMetrics.increment("audit.committed") }
    }
    // Inner onCommit has already fired here.

    setRollbackOnly()  // Outer rolls back, but audit is committed and notified
}
```

**`NESTED` (savepoint):** Shares the outer physical transaction. Even though the nested scope can roll back independently (to the savepoint), callbacks are deferred to the outer transaction. This is because savepoint changes only become durable when the outer transaction commits:

```
[BEGIN outer]
   ↓
   insert(order)
   ↓
   [SAVEPOINT]
      ↓
      insert(discount)
      onCommit { notify() }   ← deferred to outer
      ↓
   [RELEASE SAVEPOINT]
   ↓
[COMMIT outer]
   ↓
   notify()                    ← fires now
```

The following table summarizes callback behavior across propagation modes:

| Propagation | Callback scope | When callbacks fire |
|-------------|---------------|---------------------|
| `REQUIRED` | Deferred to outer | When outermost transaction commits/rolls back |
| `REQUIRES_NEW` | Own scope | When inner transaction commits/rolls back |
| `NESTED` | Deferred to outer | When outermost transaction commits/rolls back |
| `SUPPORTS` | Deferred to outer (if tx exists) | When outermost transaction commits/rolls back |
| `MANDATORY` | Deferred to outer | When outermost transaction commits/rolls back |
| `NOT_SUPPORTED` | Own scope | When inner block completes/throws |
| `NEVER` | Own scope | When inner block completes/throws |

#### Common Patterns

**Cache invalidation after write:**

```kotlin
transaction {
    val updatedProduct = productRepository.updateAndFetch(product)

    onCommit {
        // Only evict after the update is durable.
        // Evicting before commit risks serving stale data from the database
        // while the cache is empty and the transaction hasn't committed yet.
        productCache.evict(updatedProduct.id)
    }
}
```

**Event publishing:**

```kotlin
transaction {
    val savedOrder = orderRepository.insertAndFetch(order)
    paymentRepository.insert(Payment(orderId = savedOrder.id, amount = total))

    onCommit {
        // Publish domain events only after all writes are durable.
        // Subscribers can safely query the database for the new data.
        eventBus.publish(OrderPlacedEvent(savedOrder.id, total))
    }

    onRollback {
        // Track failed order attempts for monitoring
        metrics.increment("orders.failed")
        logger.warn("Order placement rolled back for customer ${order.customerId}")
    }
}
```

**Releasing external resources:**

```kotlin
transaction {
    val lockToken = distributedLock.acquire("import-job")

    onCommit {
        distributedLock.release(lockToken)
    }

    onRollback {
        distributedLock.release(lockToken)
        cleanupPartialImport()
    }

    importService.runImport(data)
}
```

#### Registering from Nested Code

The callbacks above are registered on the block's own handle, which works wherever the block is in view. Code
that runs *beneath* the block never sees that handle: an [entity callback](entity-lifecycle.md#logging), a
service method several frames down is called by Storm or by your own code, not handed the transaction.

Such code participates the same way any transactional code does: it opens a `transaction { }` block of its own.
With joining propagation, the default, the block is the same transaction, and its callbacks defer to the
outermost physical commit exactly as the [propagation rules](#propagation-interaction) describe:

```kotlin
class ArticleCallback : EntityCallback<Article> {
    override fun afterInsert(entity: Article) {
        transactionBlocking {
            // Joins the transaction the insert runs in; the publish waits for its commit.
            onCommit { events.publish(ArticlePublished(entity)) }
        }
    }
}
```

The nested block adds no transaction of its own and, when it performs no database work, no work at all: it is a
registration point. This holds inside Spring-managed transactions as well; see
[Mixed-Usage Caveats](#mixed-usage-caveats) for the fine print.

Register once per unit of work rather than once per record. An entity callback fires per entity, including for
each row of a batch, so registering from the single-entity form means one callback per row held until commit. Its
[list form](entity-lifecycle.md#batch-operations) receives the batch as one list, so a single callback registered
there covers the whole batch.

### Global Transaction Options

Set defaults for all transactions:

```kotlin
setGlobalTransactionOptions(
    propagation = REQUIRED,
    isolation = null,  // Use database default
    timeoutSeconds = null,
    readOnly = false
)
```

### Scoped Transaction Options

When you need different transaction settings for a specific section of code without changing global defaults, use scoped options. All transactions created within the scope inherit the overridden settings. This is useful for test harnesses, batch processing regions, or any bounded context that needs distinct transaction behavior.

```kotlin
withTransactionOptions(timeoutSeconds = 60) {
    transaction {
        // Uses 60 second timeout
        orm.removeAll<Visit>()
    }
}

withTransactionOptionsBlocking(isolation = SERIALIZABLE) {
    transactionBlocking {
        // Uses SERIALIZABLE isolation
        orm.removeAll<Visit>()
    }
}
```

Options a transaction does not state itself come from the nearest scope: the coroutine context's, set with `withTransactionOptions`; otherwise the calling thread's, set with `withTransactionOptionsBlocking`; otherwise the global defaults. Explicit arguments win over all three. A coroutine bridged from a thread with `runBlocking`, the shape of a Spring MVC handler calling a suspending service, carries no scoped options of its own and so inherits what the thread declared. That is how a servlet filter declares a reading request read only once and every transaction the request opens, blocking or suspending, follows it:

```kotlin
withTransactionOptionsBlocking(readOnly = true) {   // a servlet filter, around the dispatch
    runBlocking {                                    // the handler's bridge into the service
        transaction {                                // read only
            users.findAll()
        }
    }
}
```

The thread's defaults are read where the coroutine still runs on that thread. A coroutine that switches dispatchers before opening its transaction reads the thread it lands on, so a bridge that switches opens `withTransactionOptions { }` first, without arguments, which pins the thread's defaults into the coroutine context.

### How Transactions Bind to Templates

Since 1.13, a `transaction` or `transactionBlocking` block binds to the first `ORMTemplate` that executes inside it. Opening the block only records the requested options (propagation, isolation, timeout, read-only); the actual transaction is opened by that first template's transaction provider. This means the block automatically uses whatever transaction system the template is configured with, whether that is Storm's own JDBC transactions or a platform bridge such as Spring's transaction management. A block that never touches a template completes as a no-op; callbacks it registered and a rollback-only mark still settle against the transaction that surrounds it, whether that is an outer Storm block or a detected externally managed transaction (see [Mixed-Usage Caveats](#mixed-usage-caveats)).

Templates that should share a transaction must use the same transaction provider instance. This is automatic for repositories of one application (the Spring Boot starter and the Ktor plugin configure one provider per application context or plugin installation). Mixing templates with *different* transaction providers inside one block fails fast with a descriptive error, since a single commit cannot span two transaction systems.

The same holds one level down, for data sources. A physical transaction runs on one connection, so every block that shares it must use the same data source: a block that touches a second data source fails with `Incompatible DataSource`, and so does a joining block (`REQUIRED`, `SUPPORTS`, `MANDATORY`, `NESTED`) whose data source differs from the block it joins. A block that opens a physical transaction of its own, or runs without one, is a boundary: `REQUIRES_NEW` and `NOT_SUPPORTED` bind whichever data source they first touch, independently of the block that encloses them, which is how an audit entry goes to a second database from inside an order transaction:

```kotlin
transactionBlocking {
    orders insert order                       // orders database
    transactionBlocking(REQUIRES_NEW) {
        auditLog insert AuditEntry(order.id)  // audit database, its own transaction
    }
}
```

Because binding is lazy, the order of the two does not matter: had the audit block come first, the enclosing block would still be unbound when it ran, and would bind to the orders database on its own first touch afterwards. A boundary never binds the block that encloses it. What the enclosing block declares still counts, though: a `NEVER` block inside a transactional block fails whether that block has started or not.

### Manual-Commit Connection Pools

Storm-managed transactions expect connections to arrive from the `DataSource` in auto-commit mode and fail fast otherwise: a connection arriving with auto-commit disabled is indistinguishable from a connection carrying an unfinished transaction, and silently adopting it would let Storm commit or roll back work it does not own.

Some pools are deliberately configured to hand out manual-commit connections, for example HikariCP with `autoCommit=false`, to save the two `setAutoCommit` round trips per transaction on drivers that issue a statement for them. Declare that mode on the template builder:

```kotlin
val orm = ORMTemplate.builder(dataSource)
    .manualCommitConnections()
    .build()
```

```java
ORMTemplate orm = ORMTemplate.builder(dataSource)
        .manualCommitConnections()
        .build();
```

The declaration only selects which arrival state is correct; it is verified in both directions, so misconfiguration stays loud in every combination. A declared template that receives an auto-commit connection fails fast naming the misdeclaration, exactly like an undeclared template that receives a manual-commit one.

With the declaration in place:

- The transactional path performs no `setAutoCommit` flips and releases connections in their arrived state, so the pool gets back exactly what it handed out.
- Statements executed outside a transaction still commit per statement: Storm enables auto-commit while it uses the connection and restores the arrived state before release. Without this, the pool would roll back uncommitted work when the connection is returned.

The declaration configures Storm's built-in JDBC connection handling and cannot be combined with a custom connection provider; integrations that construct the provider themselves pass the declared mode to its constructor, `JdbcConnectionProviderImpl(true)`. Platform-managed connections, such as templates wired to Spring's transaction management, are not affected: the platform owns commit semantics there.

### Spring-Managed Transactions

While Storm's programmatic transaction API works standalone, many applications use Spring's transaction management for its declarative `@Transactional` support and integration with other Spring components. Storm integrates seamlessly with Spring's transaction management.

When a template is wired to Spring's transaction management, Storm's programmatic `transactionBlocking` blocks run through Spring's `PlatformTransactionManager` and participate in Spring-managed transactions. This gives you the best of both worlds: Spring's declarative transaction boundaries with Storm's programmatic transaction blocks. The suspending `transaction` variant is not supported with Spring-managed transactions; use `transactionBlocking` there.

#### Configuration

The Spring Boot starter wires this automatically when a `PlatformTransactionManager` is present. Without the starter, compose the template with `springOrmTemplate`:

```kotlin
@Configuration
@EnableTransactionManagement
class ORMConfiguration {
    @Bean
    fun ormTemplate(
        dataSource: DataSource,
        transactionManagers: ObjectProvider<PlatformTransactionManager>,
    ): ORMTemplate = springOrmTemplate(dataSource) { transactionManagers.orderedStream().toList() }
}
```

#### Combining Declarative and Programmatic Transactions

You can use Spring's `@Transactional` annotation alongside Storm's programmatic `transactionBlocking` blocks. Storm will join the existing Spring transaction:

```kotlin
@Service
class UserService(private val orm: ORMTemplate) {

    @Transactional
    fun createUserWithOrders(user: User, orders: List<Order>) {
        // Spring starts the transaction

        transactionBlocking {
            // Storm joins the Spring transaction (REQUIRED propagation by default)
            orm insert user
        }

        transactionBlocking {
            // Still in the same Spring transaction
            orders.forEach { orm insert it }
        }

        // Spring commits when the method returns successfully
    }
}
```

#### Mixed-Usage Caveats

Storm blocks and Spring-managed transactions compose without special care. A Storm block finds the transaction
it belongs to in one of three ways: through Storm's own scope chain, when the surrounding transaction is
another Storm block; through the first query that executes inside it (see
[How Transactions Bind to Templates](#how-transactions-bind-to-templates)); or, when neither exists and the
propagation is joining, by detecting the Spring transaction active on the thread. In every case the result is
the same, whether or not the block performs database work: `onCommit` and `onRollback` wait for the transaction
that actually commits, and `setRollbackOnly()` dooms it.

That is what makes the [nested-code pattern](#registering-from-nested-code) work identically under
`@Transactional`. An entity callback that runs inside a Spring-managed write registers its commit hook the same
way it would inside a Storm-managed one:

```kotlin
class ArticlePublishingCallback : EntityCallback<Article> {
    override fun afterInsert(entity: Article) {
        transactionBlocking {
            // The block detects the Spring transaction the insert runs in; the publish waits for its commit.
            onCommit { events.publish(ArticlePublished(entity)) }
        }
    }
}
```

Two limits remain:

- Callbacks that wait for Spring's completion run as Spring transaction synchronizations, so a callback that
  throws is logged by Spring rather than surfacing as a `TransactionCallbackException`.
- The rules above describe joining propagation, the default. A `REQUIRES_NEW` block opens its own independent
  transaction and fires its own callbacks, exactly as within Storm-managed transactions.

#### Propagation with @Transactional

Storm's propagation modes work with Spring transactions:

```kotlin
@Transactional
fun processWithAudit(user: User) {
    transactionBlocking {
        orm insert user
    }

    // REQUIRES_NEW creates an independent transaction, even within Spring's transaction
    transactionBlocking(propagation = REQUIRES_NEW) {
        auditRepository.log("User created: ${user.id}")
        // Commits independently - audit survives even if outer transaction rolls back
    }
}
```

#### Suspend Functions and @Transactional

Spring's `@Transactional` does not support suspending functions with a JDBC `PlatformTransactionManager`:
Spring requires a `ReactiveTransactionManager` for suspending methods, which JDBC does not provide. Storm's
suspending `transaction { }` variant is likewise rejected with Spring-managed transactions, since Spring binds
its transaction state to the calling thread.

Keep the transactional boundary blocking and call it from coroutine code on an IO dispatcher:

```kotlin
@Service
class OrderService(private val orm: ORMTemplate) {

    @Transactional
    fun placeOrder(order: Order): Order = orm insert order
}

// From coroutine code:
val saved = withContext(Dispatchers.IO) { orderService.placeOrder(order) }
```

Dispatcher freedom inside a transaction, switching with `withContext` while staying in the same transaction,
is a property of Storm-managed [suspend transactions](#suspend-transactions), as is their
[cancellation](#transaction-cancellation); a Spring-managed transaction stays on the thread that started it. An
application written with suspending functions keeps a Storm-managed template for that reason, see
[Transaction Integration](spring-integration.md#transaction-integration).

A Storm-managed template does not join `@Transactional`. In such an application, a `@Transactional` method that
calls Storm runs each statement on a connection of its own, which commits on its own. Open the transaction with
`transactionBlocking { }` instead. The advice log reports a statement that runs inside a Spring transaction on a
connection of its own, see [unjoined-transaction](advice.md#unjoined-transaction).

#### Using Storm Without @Transactional

You can also use Storm's programmatic transactions without Spring's `@Transactional`. With the Spring-composed
template the blocks run through Spring's transaction manager all the same; only the boundary is programmatic:

```kotlin
@Service
class UserService(private val orm: ORMTemplate) {

    // No @Transactional needed - the block drives the transaction
    fun createUser(user: User): User = transactionBlocking {
        orm insert user
    }

    // Explicit propagation and isolation
    fun transferFunds(from: Account, to: Account, amount: BigDecimal) {
        transactionBlocking(propagation = REQUIRED, isolation = SERIALIZABLE) {
            accountRepository.debit(from, amount)
            accountRepository.credit(to, amount)
        }
    }
}
```

#### Which Transaction Manager Runs the Block

A Storm block resolves its manager from the data source it first touches. A manager owns the data source when
it works on it directly, as `DataSourceTransactionManager` and `JdbcTransactionManager` do, or when it is a
`JpaTransactionManager` whose entity manager factory is backed by it, which is what Spring Boot registers when
JPA is on the classpath. Two managers owning the same data source is an error at the first query, naming both;
define a `TransactionTemplateProvider` bean with the one that should complete Storm-initiated transactions.

A `JtaTransactionManager` owns no single data source: a global transaction spans every resource enlisted in
it. Storm uses it when no resource-bound manager claims the data source, so an application on JTA needs no
extra configuration, and an application that configures both keeps the resource-bound manager for Storm's
blocks. Three options are refused by a JTA manager unless it is configured for them, and Storm reports the
refusal against the option you passed:

- An explicit isolation level. JTA has no portable way to apply one; leave it at the default, or enable
  `allowCustomIsolationLevels` on the manager.
- `NESTED` propagation. Savepoints need a `jakarta.transaction.TransactionManager` on the Spring manager; use
  `REQUIRES_NEW` for an independent transaction or `REQUIRED` to join.
- `REQUIRES_NEW` and `NOT_SUPPORTED` inside an active transaction. Both suspend it, which needs that same
  `jakarta.transaction.TransactionManager` for suspend and resume. A manager built from a `UserTransaction`
  alone cannot; the JTA starters and application servers configure both.

Statements inside `@Transactional` need none of this. The Spring connection provider acquires through
`DataSourceUtils` and rides whichever manager opened the transaction, JTA included.

### Ktor Route Transactions

In Ktor, the [`transactional { }` route DSL](ktor-integration.md#route-scoped-transactions) wraps a group of routes so that
every call to a route inside it runs in its own transaction, opened before the handler and committed when it returns.
It takes the same options as `transaction { }` except `retries`, and leaves the handlers free of transaction code. A
rerun would run the handler again after it may have responded, so a route that reruns on a transient failure calls
`transaction(retries = ...) { }` in its handler, outside `transactional { }`, where the block would join the route's
transaction and be refused.

</TabItem>
<TabItem value="java" label="Java">

Storm for Java provides a fully programmatic transaction API with the same semantics as the Kotlin `transaction { }` blocks: all seven propagation modes, isolation levels, timeouts, read-only transactions, rollback-only marks, and completion callbacks. The blocking API is virtual-thread friendly: the block parks on I/O rather than pinning carrier threads.

Storm also integrates with your existing transaction infrastructure: inside Spring applications, `@Transactional` and Spring's own `TransactionTemplate` remain first-class citizens, and Storm participates correctly in the active transaction.

### Programmatic Transactions

Import the static entry points and the option enums:

```java
import static st.orm.template.Transactions.transaction;
import static st.orm.template.Transactions.withTransactionOptions;
import static st.orm.template.Transactions.setGlobalTransactionOptions;
import st.orm.TransactionOptions;
import st.orm.TransactionPropagation;
import st.orm.TransactionIsolation;
```

The transaction binds to the first ORM template that executes inside the block: opening the block only records the requested options, and the template's transaction provider opens the actual transaction on first use. The block commits when it completes normally and rolls back when it throws; checked exceptions propagate to the caller unchanged and trigger rollback.

```java
// Commit on success; the block's value is returned.
User created = transaction(tx -> users.insertAndFetch(user));

// Roll back on exception: the original exception propagates.
transaction(tx -> {
    orders.insert(order);
    inventory.update(stock);
    return null;
});

// Checked exceptions need no wrapping: the call site declares what the block throws.
void importFile(Path path) throws IOException {
    transaction(tx -> {
        var data = Files.readString(path);   // IOException propagates and rolls back.
        return imports.insertAndFetch(parse(data));
    });
}
```

### Propagation, Isolation, Timeout, Read-Only

The common case takes the propagation directly; full control goes through `TransactionOptions`, an immutable record with withers. Options left unset are inherited from the surrounding defaults.

```java
// Independent transaction: commits even if the surrounding transaction rolls back.
transaction(TransactionPropagation.REQUIRES_NEW, tx -> audit.insertAndFetch(entry));

// Full control.
transaction(TransactionOptions.defaults()
        .withIsolation(TransactionIsolation.SERIALIZABLE)
        .withTimeoutSeconds(30)
        .withReadOnly(true), tx -> reports.generate());
```

The propagation semantics are identical to the Kotlin API; see the propagation behavior matrix in the Kotlin tab. `MANDATORY` without an active transaction and `NEVER` inside one fail with an `IllegalTransactionStateException`, and so does a joined block that states a stricter isolation level than the transaction it joins, or any level inside a transaction at the database default; an expired timeout raises `TransactionTimedOutException`; a joined inner scope that marks the transaction rollback-only makes the outer commit raise `UnexpectedRollbackException`. A joined block that declares read-only has its own writes refused with `ReadOnlyTransactionException`, whatever the mode of the transaction it joins.

### Rollback Control and Callbacks

The block receives a `Transaction` handle:

```java
transaction(tx -> {
    orders.insert(order);
    if (!validator.accepts(order)) {
        tx.setRollbackOnly();   // Complete normally, then roll back.
    }
    tx.onCommit(() -> notifications.orderPlaced(order));
    tx.onRollback(() -> log.warn("Order {} rolled back.", order.id()));
    tx.onCompletion(committed -> locks.release(order.id()));
    return order;
});
```

Callbacks registered in a scope that joins an outer transaction are deferred to the outermost physical transaction's completion; `REQUIRES_NEW` scopes fire their own callbacks independently. In a block with retries each attempt fires its own callbacks, so the `onRollback` above logs once per failed attempt. The three kinds share one registration order: callbacks run in the order they were registered after the transaction has fully completed, skipping the ones that do not apply to the outcome. `onCompletion` receives whether the transaction committed, which is the variant for work that has to happen either way. If a callback throws, the remaining callbacks still execute and the failures surface as a `TransactionCallbackException` whose cause is the first one, with the rest suppressed; `isCommitted()` tells a failed side effect apart from a failed transaction, which need opposite responses, since retrying the former repeats work that already succeeded.

### Rerunning on a Transient Failure

A deadlock, a serialization failure or an optimistic lock conflict fails with a `TransientPersistenceException`: running the whole transaction again may succeed. A serialization failure the commit reports counts the same as one a statement reports. The `transaction` entry points take the number of reruns after the first attempt, in front of the block; `0` runs the block once:

```java
transaction(TransactionOptions.defaults().withIsolation(SERIALIZABLE), 2, tx -> {
    inventory.decrease(productId, requestedQuantity);
    var created = orders.insertAndFetch(order);
    tx.onCommit(() -> mail.sendOrderConfirmation(created));
    return created;
});
```

`transaction(2, tx -> ...)` and `transaction(REQUIRES_NEW, 2, tx -> ...)` take the count with the default options or a propagation. The count is not part of `TransactionOptions`, so it is never inherited from thread or global defaults. The rerun decides on Storm's classification of the failure, not on the exception's type, so it holds under Spring's exception translation and any other mapper. Each attempt is a transaction of its own with its own timeout and callbacks; between attempts the thread sleeps for a short, jittered pause that grows per attempt, and an interrupt stops the reruns. When the last attempt fails, its exception leaves the block with the earlier attempts' failures as suppressed. A block that joins an active transaction, including a Spring-managed one, or runs without one is refused at its start with `IllegalTransactionStateException`.

A block that may be rerun touches nothing outside the database except through `tx.onCommit`, and a side effect that must not be lost goes into an outbox row written in the transaction. The Kotlin tab's [Rerunning a Transaction](#rerunning-a-transaction) covers what `onCommit` does not: it runs at most once, captured state the block mutates and writes outside the database repeat per attempt. See [Deadlocks and Serialization Failures](error-handling.md#deadlocks-and-serialization-failures).

### Cancelling a Transaction

The handle a block receives cancels its transaction with `cancel()`, from any thread, which is how a party that decides the result is no longer wanted, such as a watchdog or a stop action, stops a running query. The statement the block is running is stopped through the driver, which asks the database to abandon it, no further statement runs, and the block fails at that statement, or at its next one, with a `PersistenceException`, so the transaction rolls back and releases its connection. A block whose statements all completed before the cancellation commits as usual. The block hands its handle out:

```java
var handle = new CompletableFuture<Transaction>();
executor.submit(() -> transaction(tx -> {
    handle.complete(tx);
    return reports.select().where(...).getResultList();
}));
// Once the result is no longer wanted:
handle.join().cancel();
```

A block whose thread is interrupted is refused its next statement as well. The interrupt does not reach a statement that is already running, since a driver does not observe it, and on a virtual thread it closes the connection instead, so a running statement is stopped through the handle.

### Registering from Nested Code

Code that does not see the block's `tx` handle, such as an [entity callback](entity-lifecycle.md#logging) or a helper
several frames down, participates by opening a joining block of its own. With the default `REQUIRED`
propagation its callbacks register on the transaction it joins and defer to the outermost physical commit:

```java
public class ArticleCallback implements EntityCallback<Article> {
    @Override
    public void afterInsert(Article entity) {
        Transactions.transaction(tx -> {
            // Joins the transaction the insert runs in; the publish waits for its commit.
            tx.onCommit(() -> events.publish(new ArticlePublished(entity)));
            return null;
        });
    }
}
```

The nested block adds no transaction of its own and, when it performs no database work, no work at all: it is a
registration point. This holds inside Spring-managed transactions as well; see
[Mixed-Usage Caveats](#mixed-usage-caveats-1) for the fine print. Register once per unit of work rather than once
per record: an entity callback fires per entity, including for each row of a batch.

### Global and Scoped Defaults

```java
// Application-wide defaults, typically set once at startup.
setGlobalTransactionOptions(TransactionOptions.defaults().withTimeoutSeconds(60));

// Thread-scoped defaults for a code region; restored afterwards.
withTransactionOptions(TransactionOptions.defaults().withReadOnly(true), () -> {
    var summary = transaction(tx -> reports.summarize());
    return summary;
});
```

Explicit options on a `transaction(...)` call always win over scoped defaults, which win over the global defaults.

### Spring-Managed Transactions

Spring's transaction management is the most common approach for Java enterprise applications. Storm integrates naturally with Spring's `@Transactional` annotation, participating in the same transaction as other Spring-managed components like JPA repositories, JDBC templates, or other data access code.

#### Configuration

Configure Storm with Spring's transaction management. The Spring Boot starter does this automatically when a `PlatformTransactionManager` is present; without the starter, compose the template with `SpringOrmTemplate.of`:

```java
@Configuration
@EnableTransactionManagement
public class ORMConfiguration {

    @Bean
    public PlatformTransactionManager transactionManager(DataSource dataSource) {
        return new DataSourceTransactionManager(dataSource);
    }

    @Bean
    public ORMTemplate ormTemplate(DataSource dataSource,
                                   ObjectProvider<PlatformTransactionManager> transactionManagers) {
        return SpringOrmTemplate.of(dataSource, () -> transactionManagers.orderedStream().toList());
    }
}
```

With this composition, Spring's `@Transactional` and Storm's programmatic `transaction(...)` blocks share the same transaction system: a Storm block inside a `@Transactional` method joins the Spring-managed transaction, and a standalone Storm block runs through Spring's transaction manager.

#### Declarative Transactions with @Transactional

Use Spring's `@Transactional` annotation on service methods. Storm automatically participates in the active transaction:

```java
@Service
public class UserService {

    private final ORMTemplate orm;

    public UserService(ORMTemplate orm) {
        this.orm = orm;
    }

    @Transactional
    public void createUserWithOrders(User user, List<Order> orders) {
        // Storm uses the Spring-managed transaction
        orm.entity(User.class).insert(user);

        for (Order order : orders) {
            orm.entity(Order.class).insert(order);
        }
        // Spring commits when the method returns successfully
        // Rolls back automatically on unchecked exceptions
    }

    @Transactional(readOnly = true)
    public List<User> findUsersByName(String name) {
        return orm.entity(User.class)
            .select()
            .where(User_.name, EQUALS, name)
            .getResultList();
    }

    @Transactional(isolation = Isolation.SERIALIZABLE)
    public void transferFunds(Account from, Account to, BigDecimal amount) {
        orm.entity(Account.class).update(from.debit(amount));
        orm.entity(Account.class).update(to.credit(amount));
    }
}
```

#### Propagation with @Transactional

Spring's propagation modes control how transactions interact:

```java
@Service
public class OrderService {

    @Transactional
    public void placeOrder(Order order) {
        Order saved = orm.entity(Order.class).insertAndFetch(order);

        // Audit log commits independently - survives even if outer transaction rolls back
        auditService.logOrderCreated(saved);

        inventoryService.decreaseStock(saved.productId(), saved.quantity());
    }
}

@Service
public class AuditService {

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void logOrderCreated(Order order) {
        orm.entity(AuditLog.class).insert(AuditLog_.builder().message("Order created: " + order.id()).build());
        // Commits in its own transaction
    }
}
```

#### Spring's TransactionTemplate

While `@Transactional` works well for most cases, sometimes you need finer control over transaction boundaries. For example, processing a batch where each item should be in its own transaction, or conditionally rolling back based on runtime conditions. Spring's `TransactionTemplate` provides this control while still integrating with Spring's transaction infrastructure. Storm's own [`transaction(...)`](#programmatic-transactions) blocks are the alternative, with the same boundaries and Storm's callback API.

```java
@Service
public class BatchService {

    private final TransactionTemplate transactionTemplate;
    private final ORMTemplate orm;

    public BatchService(PlatformTransactionManager transactionManager, ORMTemplate orm) {
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.orm = orm;
    }

    public void processBatch(List<Item> items) {
        for (Item item : items) {
            // Each item processed in its own transaction
            transactionTemplate.execute(status -> {
                orm.entity(Item.class).update(item.markProcessed());
                return null;
            });
        }
    }

    public User createUserOrRollback(User user, boolean shouldRollback) {
        return transactionTemplate.execute(status -> {
            User saved = orm.entity(User.class).insertAndFetch(user);

            if (shouldRollback) {
                status.setRollbackOnly();  // Mark for rollback
            }

            return saved;
        });
    }
}
```

Configure `TransactionTemplate` with specific settings:

```java
TransactionTemplate template = new TransactionTemplate(transactionManager);
template.setIsolationLevel(TransactionDefinition.ISOLATION_SERIALIZABLE);
template.setTimeout(30);  // 30 seconds
template.setReadOnly(true);

List<User> users = template.execute(status -> {
    return orm.entity(User.class).select().getResultList();
});
```

#### Mixed-Usage Caveats

Storm blocks and Spring-managed transactions compose without special care. A Storm block finds the transaction
it belongs to in one of three ways: through Storm's own scope chain, when the surrounding transaction is
another Storm block; through the first query that executes inside it; or, when neither exists and the
propagation is joining, by detecting the Spring transaction active on the thread. In every case the result is
the same, whether or not the block performs database work: `onCommit` and `onRollback` wait for the transaction
that actually commits, and `setRollbackOnly()` dooms it.

That is what makes the [nested-code pattern](#registering-from-nested-code-1) work identically under
`@Transactional`. An entity callback that runs inside a Spring-managed write registers its commit hook the same
way it would inside a Storm-managed one:

```java
public class ArticlePublishingCallback implements EntityCallback<Article> {
    @Override
    public void afterInsert(Article entity) {
        Transactions.transaction(tx -> {
            // The block detects the Spring transaction the insert runs in; the publish waits for its commit.
            tx.onCommit(() -> events.publish(new ArticlePublished(entity)));
            return null;
        });
    }
}
```

Two limits remain:

- Callbacks that wait for Spring's completion run as Spring transaction synchronizations, so a callback that
  throws is logged by Spring rather than surfacing as a `TransactionCallbackException`.
- The rules above describe joining propagation, the default. A `REQUIRES_NEW` block opens its own independent
  transaction and fires its own callbacks, exactly as within Storm-managed transactions.

### JDBC Transactions

For applications not using Spring, or for maximum control, you can manage transactions directly through JDBC. Storm works with any JDBC connection. Create an `ORMTemplate` from the connection and use it within your transaction scope.

```java
try (Connection connection = dataSource.getConnection()) {
    connection.setAutoCommit(false);

    try {
        var orm = ORMTemplate.of(connection);
        orm.entity(User.class).insert(user);
        orm.entity(Order.class).insert(order);

        connection.commit();
    } catch (Exception e) {
        connection.rollback();
        throw e;
    }
}
```

### JPA EntityManager

Storm can coexist with JPA in the same application. This is useful when migrating from JPA to Storm gradually, or when you want to use Storm for specific operations (like bulk inserts or complex queries) while keeping JPA for others. Storm can create an `ORMTemplate` directly from a JPA `EntityManager`, sharing the same underlying connection and transaction.

```java
@Service
public class HybridService {

    @PersistenceContext
    private EntityManager entityManager;

    @Transactional
    public void processWithBothOrms(User user) {
        // Use Storm for efficient bulk operations
        var orm = ORMTemplate.of(entityManager);
        orm.entity(User.class).insert(user);

        // JPA and Storm share the same transaction
        entityManager.flush();
    }
}
```

</TabItem>
</Tabs>

---

## A Transaction Runs One Thing at a Time

A transaction owns a single database connection, and a connection can serve only one caller at a time. That, rather than any particular thread, is what bounds a transaction.

**Moving between threads is fine.** A Storm-managed suspend `transaction { }` travels with the coroutine context, so `withContext(Dispatchers.IO)` or `Dispatchers.Default` inside the block offloads work and comes back in the same transaction. `withContext` suspends the caller until it returns, so the transaction is still doing one thing at a time. The same holds for the blocking API on virtual threads: a block parks on I/O rather than pinning its carrier thread, and the transaction goes with it.

**Doing two things at once is not.** A coroutine started with `async` or `launch` *inherits* the transaction and would use its connection at the same time as its parent, which the connection cannot serve. A statement that reaches the connection while another caller still holds it is refused with a `PersistenceException` (`Concurrent access on ...`) instead of waiting behind the running statement. Await each unit before starting the next, or give the parallel work its own transactions.

**Other threads are outside the transaction.** The blocking API binds a transaction to the thread that runs it, so work handed to an `ExecutorService` does not inherit it: its statements run outside the transaction, each committing on its own and none of them seeing the transaction's uncommitted changes. A parallel stream mixes the two, since part of it runs on the calling thread and the rest on the common pool. Open a transaction inside the task when the work needs one.

```kotlin
transaction {
    // Fine: sequential, even though it changes dispatcher and thread.
    val report = withContext(Dispatchers.Default) { render(orm.findAll<Order>()) }
    orm insert Archive(report)

    // Not supported: both halves would use this transaction's connection at once.
    // val a = async { orm insert first }
    // val b = async { orm insert second }
    // awaitAll(a, b)
}
```

A Spring-managed transaction is bound to its thread rather than a coroutine context, so it does not travel across dispatchers at all; see [Suspend Functions and @Transactional](#suspend-functions-and-transactional).
