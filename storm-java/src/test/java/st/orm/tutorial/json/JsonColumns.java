package st.orm.tutorial.json;

import java.util.List;
import java.util.Map;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Json;
import st.orm.PK;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.Ref;
import st.orm.template.ORMTemplate;

// snippet: basic
// @Json maps a field onto a JSON column
record Owner(
    @PK Integer id,
    String firstName,
    String lastName,
    @Json Map<String, String> preferences
) implements Entity<Integer> {}
// end

// snippet: complex
// A structured object with a fixed shape and no table of its own
record Diet(
    String food,
    int gramsPerDay,
    List<String> allergies
) {}

record Pet(
    @PK Integer id,
    String name,
    @FK Owner owner,
    @Json Diet diet
) implements Entity<Integer> {}
// end

// snippet: rows
// Owners with their pets, which have a table of their own
@ProjectionOf(Owner.class)
record OwnerView(
    Integer id,
    String firstName,
    List<PetView> pets
) implements Projection<Integer> {}

// The diet is read as it is on Pet, from the JSON column
@ProjectionOf(Pet.class)
record PetView(
    Integer id,
    String name,
    Diet diet,
    Ref<Owner> owner
) implements Projection<Integer> {}
// end

/** The Java examples of the tutorial on JSON columns. */
class JsonColumns {

    void basic(ORMTemplate orm) {
        // snippet: basic-use
        // Written as JSON, read back as a Map
        var owner = orm.entity(Owner.class).insertAndFetch(Owner_.builder()
            .firstName("Betty")
            .lastName("Davis")
            .preferences(Map.of("reminders", "email", "locale", "en"))
            .build());
        // end
    }

    void rows(ORMTemplate orm) {
        // snippet: rows-use
        var owners = orm.projection(OwnerView.class).findAll();
        // end
    }
}
