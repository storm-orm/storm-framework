package st.orm.tutorial.projections;

import static st.orm.Operator.EQUALS;
import static st.orm.Operator.GREATER_THAN_OR_EQUAL;
import static st.orm.template.Predicates.where;

import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.PK;
import st.orm.Projected;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.ProjectionQuery;
import st.orm.Ref;
import st.orm.template.ORMTemplate;

record Owner(
    @PK Integer id,
    String firstName,
    String lastName,
    String address,
    String city,
    @Nullable String telephone
) implements Entity<Integer> {}

record Pet(
    @PK Integer id,
    String name,
    LocalDate birthDate,
    @FK Owner owner
) implements Entity<Integer> {}

// snippet: subset
// Three columns of the Owner entity, read-only
@ProjectionOf(Owner.class)
record OwnerSummary(
    Integer id,
    String firstName,
    String lastName
) implements Projection<Integer> {}
// end

// snippet: view
// The class name maps to the view: OwnerAddressView -> owner_address_view
record OwnerAddressView(
    @PK Integer id,
    String fullName,
    String address,
    String city
) implements Projection<Integer> {}
// end

// snippet: nested
@ProjectionOf(Pet.class)
record PetWithOwner(
    Integer id,
    String name,
    OwnerSummary owner   // a projection inside a projection
) implements Projection<Integer> {}
// end

// snippet: row
// One flat row, with columns of the owner
@ProjectionOf(Pet.class)
record PetRow(
    Integer id,
    String name,
    @Projected("owner.lastName") String ownerLastName,
    @Projected("owner.city") String ownerCity
) implements Projection<Integer> {}
// end

// snippet: list
@ProjectionOf(Owner.class)
record OwnerView(
    Integer id,
    String lastName,
    List<PetView> pets
) implements Projection<Integer> {}

@ProjectionOf(Pet.class)
record PetView(
    Integer id,
    String name,
    Ref<Owner> owner   // the key of the owner, without a join
) implements Projection<Integer> {}
// end

// snippet: projection-query
@ProjectionQuery("""
    SELECT o.id, o.first_name, o.last_name, COUNT(p.id) AS pet_count
    FROM owner o
    LEFT JOIN pet p ON p.owner_id = o.id
    GROUP BY o.id, o.first_name, o.last_name
    """)
record OwnerWithPetCount(
    @PK Integer id,
    String firstName,
    String lastName,
    int petCount
) implements Projection<Integer> {}
// end

/** The Java examples of the tutorial on projections. */
class Projections {

    void view(ORMTemplate orm) {
        // snippet: view-query
        var inMadison = orm.projection(OwnerAddressView.class)
            .findAll(where(OwnerAddressView_.city, EQUALS, "Madison"));
        // end
    }

    void query(ORMTemplate orm) {
        // snippet: query
        // From the projection, with its own fields
        var summaries = orm.projection(OwnerSummary.class);

        var all = summaries.findAll();
        var smiths = summaries.findAll(where(OwnerSummary_.lastName, EQUALS, "Smith"));

        // From the entity, with every field of Owner
        var inMadison = orm.entity(Owner.class).select(OwnerSummary.class)
            .where(Owner_.city, EQUALS, "Madison")
            .getResultList();
        // end
    }

    void nested(ORMTemplate orm) {
        // snippet: nested-query
        // The predicate follows the path to the owner
        var smithsPets = orm.projection(PetWithOwner.class)
            .findAll(where(PetWithOwner_.owner.lastName, EQUALS, "Smith"));
        // end
    }

    void row(ORMTemplate orm) {
        // snippet: row-query
        var rows = orm.projection(PetRow.class).findAll(where(PetRow_.ownerLastName, EQUALS, "Smith"));
        // end
    }

    void list(ORMTemplate orm) {
        // snippet: list-use
        var owners = orm.projection(OwnerView.class).findAll();
        // end
    }

    void projectionQuery(ORMTemplate orm) {
        // snippet: projection-query-use
        // A typed predicate on the aggregate
        var ownersWithThreePets = orm.projection(OwnerWithPetCount.class)
            .findAll(where(OwnerWithPetCount_.petCount, GREATER_THAN_OR_EQUAL, 3));
        // end
    }
}
