package st.orm.tutorial.streaming;

import static st.orm.Operator.EQUALS;
import static st.orm.template.Transactions.transaction;

import java.util.List;
import java.util.stream.Stream;
import st.orm.Entity;
import st.orm.FK;
import st.orm.PK;
import st.orm.template.ORMTemplate;

record City(@PK Integer id, String name) implements Entity<Integer> {}

record User(@PK Integer id, String email, @FK City city) implements Entity<Integer> {}

/** The Java examples of the tutorial on streaming. */
class Streaming {

    void stream(ORMTemplate orm) {
        // snippet: stream
        // A Stream reads lazily; it holds the statement open until it is closed
        try (Stream<User> users = orm.entity(User.class).select().getResultStream()) {
            users.forEach(user -> processUser(user));   // one row in memory at a time
        }

        // Stream operations apply row by row as the rows arrive
        try (var users = orm.entity(User.class).select().getResultStream()) {
            List<String> emails = users.map(User::email).toList();
        }
        // end
    }

    void filtered(ORMTemplate orm, City city) {
        // snippet: filtered
        // Filter in the database, stream what remains
        try (Stream<User> residents = orm.selectFrom(User.class)
                .where(User_.city, EQUALS, city)
                .getResultStream()) {
            residents.forEach(this::processUser);
        }
        // end
    }

    void refused(ORMTemplate orm) {
        // snippet: refused
        var users = orm.entity(User.class);
        transaction(tx -> {
            try (var all = users.select().getResultStream()) {
                all.forEach(user -> users.update(User_.builder(user).email(user.email().toLowerCase()).build()));
                // PersistenceException: a result stream is still open
            }
            return null;
        });
        // end
    }

    void windows(ORMTemplate orm, City city) {
        // snippet: windows
        var users = orm.entity(User.class);

        // One closed statement per 1000 rows; the connection is free in between
        transaction(tx -> {
            users.select()
                .where(User_.city, EQUALS, city)
                .windows(1000)
                .forEach(window -> users.update(window.content().stream()
                    .map(user -> User_.builder(user).email(user.email().toLowerCase()).build())
                    .toList()));
            return null;
        });
        // end
    }

    void batch(ORMTemplate orm, List<User> newUsers) {
        // snippet: batch
        var users = orm.entity(User.class);

        users.insert(newUsers);   // a list, written in batches of 1000

        Stream<User> incoming = readFromKafka();
        users.update(incoming, 500);   // a stream, written in batches of 500
        // end
    }

    private void processUser(User user) {
    }

    private Stream<User> readFromKafka() {
        return Stream.empty();
    }
}
