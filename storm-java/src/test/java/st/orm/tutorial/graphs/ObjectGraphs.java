package st.orm.tutorial.graphs;

import java.util.List;
import st.orm.Entity;
import st.orm.FK;
import st.orm.PK;
import st.orm.template.ORMTemplate;

// snippet: model
// The graph lives in the values: a row names its parents, like the FK column does
record Owner(
    @PK Integer id,
    String firstName
) implements Entity<Integer> {}

record Pet(
    @PK Integer id,
    String name,
    @FK Owner owner
) implements Entity<Integer> {}

record Visit(
    @PK Integer id,
    String description,
    @FK Pet pet
) implements Entity<Integer> {}
// end

/** The Java examples of the tutorial on object graphs. */
class ObjectGraphs {

    void graph(ORMTemplate orm) {
        // snippet: insert
        // Build the graph by holding parent instances, then write it in one call
        var owner = Owner_.builder().firstName("Alice").build();
        var wolfie = Pet_.builder().name("Wolfie").owner(owner).build();
        var rex = Pet_.builder().name("Rex").owner(owner).build();     // same instance
        var visit = Visit_.builder().description("Check-up").pet(wolfie).build();

        orm.writeSet().insert(wolfie, rex, visit);
        // end

        // snippet: fetch
        // Values never mutate: fetch the persisted graph back, or just its keys
        Visit saved = orm.writeSet().insertAndFetch(visit);
        // saved.pet().owner().id() carries the generated key; visit itself is untouched

        var ids = orm.writeSet().insertAndFetchIds(List.of(visit));
        // keys in input order, straight from the insert: no re-read
        // end

        // snippet: remove
        // remove deletes exactly what you pass, children before parents
        orm.writeSet().remove(saved.pet().owner(), saved.pet(), saved);
        // executed as: visit, pet, owner

        // reactive cleanup of dependents is the schema's job:
        // pet.owner_id REFERENCES owner(id) ON DELETE CASCADE
        // end
    }
}
