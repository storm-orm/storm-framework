package st.orm.tutorial;

import static st.orm.template.Transactions.transaction;

import java.time.Instant;
import java.time.LocalDate;
import lombok.Builder;
import org.jspecify.annotations.Nullable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.OptimisticLockException;
import st.orm.PK;
import st.orm.Version;
import st.orm.template.ORMTemplate;
import st.orm.template.model.Pet;

/** The Java examples of the tutorial on optimistic locking. */
class OptimisticLocking {

    record OwnerForm(String lastName, int version) {}

    // snippet: owner
    @Builder(toBuilder = true)
    record Owner(
        @PK Integer id,
        String firstName,
        String lastName,
        @Version int version
    ) implements Entity<Integer> {}
    // end

    void version(ORMTemplate orm, int ownerId, OwnerForm form) {
        // snippet: version
        var owners = orm.entity(Owner.class);

        // GET: the version leaves with the record
        var owner = owners.getById(ownerId);

        // PUT: the version comes back with the edit
        var updated = owners.updateAndFetch(
            owner.toBuilder().lastName(form.lastName()).version(form.version()).build());
        // end
    }

    void conflict(ORMTemplate orm, Owner owner, OwnerForm form) {
        var owners = orm.entity(Owner.class);
        // snippet: conflict
        var edited = owner.toBuilder().lastName(form.lastName()).version(form.version()).build();
        try {
            owners.update(edited);
        } catch (OptimisticLockException exception) {
            var current = owners.getById(edited.id());
            // edited and current are both values: return them with a 409
            // and let the user decide which change wins
        }
        // end
    }

    void retry(ORMTemplate orm, int ownerId) {
        var owners = orm.entity(Owner.class);
        // snippet: retry
        // Reads and writes in one block: a rerun reads the row again
        transaction(2, tx -> {
            var owner = owners.getById(ownerId);
            owners.update(owner.toBuilder().lastName(owner.lastName().trim()).build());
            return null;
        });
        // end
    }

    // snippet: timestamp
    // A timestamp works as the version too
    record Visit(
        @PK Integer id,
        LocalDate visitDate,
        @Nullable String description,
        @FK Pet pet,
        @Version @Nullable Instant timestamp
    ) implements Entity<Integer> {}
    // end
}
