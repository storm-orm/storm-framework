package st.orm.tutorial.nplusone;

import java.time.LocalDate;
import st.orm.Entity;
import st.orm.FK;
import st.orm.PK;
import st.orm.repository.EntityRepository;

// snippet: entities
// The field type decides what every read of Pet loads
record Owner(
    @PK Integer id,
    String firstName,
    String lastName
) implements Entity<Integer> {}

record Pet(
    @PK Integer id,
    String name,
    LocalDate birthDate,
    @FK Owner owner   // entity field: joined in the same query
) implements Entity<Integer> {}
// end

interface PetRepository extends EntityRepository<Pet, Integer> {}

/** The Java examples of the tutorial on the N+1 problem. */
class NPlusOne {

    void loop(PetRepository petRepository) {
        // snippet: loop
        var pets = petRepository.findAll();   // 1 query, owners included
        for (var pet : pets) {
            render(pet.owner().lastName());   // plain field access, no database call
        }
        // end
    }

    private static void render(String text) {
    }
}
