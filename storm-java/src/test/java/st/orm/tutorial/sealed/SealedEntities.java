package st.orm.tutorial.sealed;

import static st.orm.Operator.EQUALS;
import static st.orm.Operator.LIKE;

import st.orm.Discriminator;
import st.orm.Entity;
import st.orm.PK;
import st.orm.template.ORMTemplate;

// snippet: sealed
// The sealed interface is the entity; subtypes are records
@Discriminator
sealed interface Pet extends Entity<Integer> permits Cat, Dog {
    String name();   // shared: a path of the Pet_ metamodel
}

record Cat(
    @PK Integer id,
    String name,
    boolean indoor
) implements Pet {}

record Dog(
    @PK Integer id,
    String name,
    int weight
) implements Pet {}
// end

/** The Java examples of the tutorial on sealed entities. */
class SealedEntities {

    void crud(ORMTemplate orm, Cat someCat) {
        // snippet: crud
        var pets = orm.entity(Pet.class);

        // Reads return the concrete subtypes
        for (var pet : pets.findAll()) {
            switch (pet) {
                case Cat cat -> render(cat.name() + ", indoor=" + cat.indoor());
                case Dog dog -> render(dog.name() + ", " + dog.weight() + "kg");
            }   // add a Bird subtype and this stops compiling until handled
        }

        // Writes go through the same repository
        pets.insert(Cat_.builder().name("Bella").indoor(true).build());
        pets.update(Cat_.builder(someCat).name("Sir Whiskers").build());
        // end
    }

    void filter(ORMTemplate orm) {
        // snippet: filter
        // A shared field filters the whole hierarchy
        var named = orm.entity(Pet.class).select()
            .where(Pet_.name, LIKE, "B%")
            .getResultList();   // List<Pet>: cats and dogs

        // A subtype is an entity of its own; its statements add the discriminator
        var indoorCats = orm.entity(Cat.class).select()
            .where(Cat_.indoor, EQUALS, true)
            .getResultList();   // List<Cat>
        // end
    }

    private void render(String text) {
    }
}
