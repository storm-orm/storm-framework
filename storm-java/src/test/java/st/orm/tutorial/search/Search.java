package st.orm.tutorial.search;

import static st.orm.Match.exact;
import static st.orm.Match.wordStart;
import static st.orm.Operator.EQUALS_IGNORE_CASE;
import static st.orm.Operator.STARTS_WITH_IGNORE_CASE;
import static st.orm.template.Predicates.where;

import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.PK;
import st.orm.repository.EntityRepository;

record City(@PK Integer id, String name) implements Entity<Integer> {}

// snippet: model
record Owner(
    @PK Integer id,
    String firstName,
    String lastName,
    Address address,
    @Nullable String telephone
) implements Entity<Integer> {}

record Address(String street, @FK City city) {}

record Pet(
    @PK Integer id,
    String name,
    @FK Owner owner
) implements Entity<Integer> {}
// end

// snippet: search
interface OwnerRepository extends EntityRepository<Owner, Integer> {

    // "davis madison": every word must match the last name or the city
    default List<Owner> find(String input) {
        return select()
            .where(it -> it.search(input, Owner_.lastName, Owner_.address.city.name))
            .orderBy(Owner_.lastName)
            .getResultList();
    }
}
// end

/** The other queries of the tutorial, shown as methods of the repository. */
interface OwnerQueries extends EntityRepository<Owner, Integer> {

    // snippet: suggest
    // "dav" as the receptionist types: owners first, best match on top
    default List<Owner> suggestions(String input) {
        return select()
            .where(it -> it.suggest(input, Owner_.lastName, Owner_.firstName))
            .orderFirst(where(Owner_.lastName, EQUALS_IGNORE_CASE, input))
            .orderFirst(where(Owner_.lastName, STARTS_WITH_IGNORE_CASE, input))
            .orderBy(Owner_.lastName)
            .limit(6)
            .getResultList();
    }
    // end

    // snippet: related
    // "davis leo": the owner named Davis who has a pet called Leo
    default List<Owner> findWithPet(String input) {
        return select()
            .semiJoin(Pet.class).on(Owner.class)
            .where(it -> it.search(input, Owner_.lastName, Pet_.name))
            .getResultList();
    }
    // end

    // snippet: forms
    default List<Owner> suggestionsWithPets(String input) {
        var nameNoise = Set.of("van", "de", "der", "den");
        return select()
            .semiJoin(Pet.class).on(Owner.class)
            .where(it -> it.suggest(
                input,
                nameNoise,                                  // words that narrow nothing
                wordStart(Owner_.lastName),
                wordStart(Pet_.name).withoutFallback(),     // pets join in from three characters
                exact(Owner_.telephone)))                   // a whole number, on an ordinary index
            .orderBy(Owner_.lastName)
            .limit(6)
            .getResultList();
    }
    // end
}
