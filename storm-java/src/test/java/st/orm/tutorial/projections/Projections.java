package st.orm.tutorial.projections;

import static st.orm.Operator.EQUALS;
import static st.orm.Operator.GREATER_THAN_OR_EQUAL;
import static st.orm.template.Predicates.where;

import st.orm.DbTable;
import st.orm.FK;
import st.orm.PK;
import st.orm.Projection;
import st.orm.ProjectionQuery;
import st.orm.template.ORMTemplate;

// snippet: subset
// Three columns of the owner table, read-only
@DbTable("owner")
record OwnerSummary(
    @PK Integer id,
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
@DbTable("pet")
record PetView(
    @PK Integer id,
    String name,
    @FK OwnerSummary owner   // a projection inside a projection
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

    void query(ORMTemplate orm) {
        // snippet: query
        var ownerSummaries = orm.projection(OwnerSummary.class);

        var all = ownerSummaries.findAll();
        var smiths = ownerSummaries.findAll(where(OwnerSummary_.lastName, EQUALS, "Smith"));
        // end
    }

    void nested(ORMTemplate orm) {
        // snippet: nested-query
        // The predicate follows the path into the nested projection
        var smithsPets = orm.projection(PetView.class)
            .findAll(where(PetView_.owner.lastName, EQUALS, "Smith"));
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
