package st.orm.tutorial.auditing;

import java.time.Instant;
import javax.sql.DataSource;
import lombok.Builder;
import org.jspecify.annotations.Nullable;
import st.orm.Entity;
import st.orm.EntityCallback;
import st.orm.PK;
import st.orm.Persist;
import st.orm.template.ORMTemplate;

// snippet: callback
@Builder(toBuilder = true)
record Owner(
    @PK Integer id,
    String firstName,
    String lastName,
    @Persist(updatable = false) @Nullable Instant createdAt,
    @Nullable Instant updatedAt
) implements Entity<Integer> {}

// A before-hook returns the entity to write
class AuditCallback implements EntityCallback<Owner> {

    @Override
    public Owner beforeInsert(Owner entity) {
        var now = Instant.now();
        return entity.toBuilder().createdAt(now).updatedAt(now).build();
    }

    @Override
    public Owner beforeUpdate(Owner entity) {
        return entity.toBuilder().updatedAt(Instant.now()).build();
    }
}
// end

// snippet: validation
// A before-hook runs ahead of the statement, so it can refuse the write
class OwnerValidation implements EntityCallback<Owner> {

    @Override
    public Owner beforeInsert(Owner entity) {
        if (entity.lastName().isBlank()) {
            throw new IllegalArgumentException("Last name must not be blank");
        }
        return entity;
    }
}
// end

/** The Java examples of the tutorial on auditing. */
class Auditing {

    void register(DataSource dataSource) {
        // snippet: register
        // A new template with the callback; the original is unchanged
        var orm = ORMTemplate.of(dataSource).withEntityCallback(new AuditCallback());

        var owner = orm.entity(Owner.class).insertAndFetch(new Owner(null, "Betty", "Davis", null, null));
        // owner.createdAt() and owner.updatedAt() are set
        // end
    }

    void order(DataSource dataSource) {
        // snippet: validation-use
        // Callbacks fire in registration order
        var orm = ORMTemplate.of(dataSource)
            .withEntityCallback(new OwnerValidation())
            .withEntityCallback(new AuditCallback());
        // end
    }
}
