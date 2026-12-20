package st.orm.tutorial.nplusone.ref;

import java.time.LocalDate;
import st.orm.Entity;
import st.orm.FK;
import st.orm.PK;
import st.orm.Ref;
import st.orm.repository.EntityRepository;
import st.orm.template.ORMTemplate;

record Owner(@PK Integer id, String firstName, String lastName) implements Entity<Integer> {}

// snippet: ref
record Pet(
    @PK Integer id,
    String name,
    LocalDate birthDate,
    @FK Ref<Owner> owner   // Ref field: reads owner_id, joins nothing
) implements Entity<Integer> {}
// end

interface PetRepository extends EntityRepository<Pet, Integer> {}

/** The Java examples of the tutorial on the N+1 problem, with the owner as a ref. */
class NPlusOneRef {

    void ref(PetRepository petRepository) {
        // snippet: ref-use
        var pet = petRepository.getById(1);   // no join issued
        var owner = pet.owner().fetch();      // loads the owner here, one query
        // end
    }

    void fetchPlan(ORMTemplate orm) {
        // snippet: fetch-plan
        // A query that needs the owners resolves them in the same statement
        var pets = orm.entity(Pet.class).select()
            .fetch(Pet_.owner)
            .getResultList();

        var owner = pets.getFirst().owner().getOrThrow();   // loaded by the query, never queries
        // end
    }
}
