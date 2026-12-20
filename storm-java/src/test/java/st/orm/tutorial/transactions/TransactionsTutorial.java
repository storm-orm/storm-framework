package st.orm.tutorial.transactions;

import static st.orm.TransactionIsolation.SERIALIZABLE;
import static st.orm.template.Transactions.transaction;

import java.util.List;
import st.orm.Entity;
import st.orm.PK;
import st.orm.TransactionOptions;
import st.orm.repository.EntityRepository;

record Order(@PK Integer id, String product, int quantity) implements Entity<Integer> {}

record OrderCreated(Order order) {}

interface OrderRepository extends EntityRepository<Order, Integer> {
    default List<Order> findAllPending() {
        return findAll();
    }
}

interface Inventory {
    void decrease(String product, int quantity);
}

interface Mailer {
    void sendConfirmation(Order order);
}

interface Events {
    void publish(Object event);
}

interface Metrics {
    void increment(String name);
}

/** The Java examples of the tutorial on transactions. */
class TransactionsTutorial {

    OrderRepository orders;
    Inventory inventory;
    Mailer mailer;
    Events events;
    Metrics metrics;

    void block(Order newOrder) {
        // snippet: block
        // The transaction is the block
        transaction(tx -> {
            var order = orders.insertAndFetch(newOrder);
            inventory.decrease(order.product(), order.quantity());
            return order;
        });
        // commits when the block returns, rolls back when it throws
        // end
    }

    void callbacks(Order newOrder) {
        // snippet: callbacks
        transaction(tx -> {
            var order = orders.insertAndFetch(newOrder);
            inventory.decrease(order.product(), order.quantity());

            tx.onCommit(() -> {
                // runs after the commit succeeded
                mailer.sendConfirmation(order);
                events.publish(new OrderCreated(order));
            });

            tx.onRollback(() -> metrics.increment("orders.failed"));
            return order;
        });
        // end
    }

    void config(Order newOrder) {
        // snippet: config
        // Isolation, timeout and reruns, stated at the call site
        var options = TransactionOptions.defaults().withIsolation(SERIALIZABLE).withTimeoutSeconds(5);
        transaction(options, 2, tx -> {
            inventory.decrease(newOrder.product(), newOrder.quantity());
            var order = orders.insertAndFetch(newOrder);
            tx.onCommit(() -> mailer.sendConfirmation(order));
            return order;
        });
        // end
    }

    void thread() {
        // snippet: thread
        // A transaction is bound to its thread: compute inside the block, on that thread
        transaction(tx -> {
            var pending = orders.findAllPending();

            var updated = heavyComputation(pending);

            orders.update(updated);   // the same transaction
            return null;
        });
        // end
    }

    private List<Order> heavyComputation(List<Order> pending) {
        return pending;
    }
}
