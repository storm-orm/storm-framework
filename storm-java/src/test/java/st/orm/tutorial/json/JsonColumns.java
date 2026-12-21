package st.orm.tutorial.json;

import static st.orm.template.Templates.sql;

import java.util.List;
import java.util.Map;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Json;
import st.orm.PK;
import st.orm.repository.EntityRepository;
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

// snippet: aggregate
// The pet names of each owner, aggregated into a JSON array by the database
record PetNamesByOwner(
    Owner owner,
    @Json List<String> pets
) {}

interface OwnerRepository extends EntityRepository<Owner, Integer> {

    default List<PetNamesByOwner> getPetNames() {
        return select(PetNamesByOwner.class, sql("${Owner.class}, JSON_ARRAYAGG(" + Pet_.name + ")"))
            .innerJoin(Pet.class).on(Owner.class)
            .groupBy(Owner_.id)
            .getResultList();
    }
}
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
}
