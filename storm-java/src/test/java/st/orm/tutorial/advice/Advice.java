package st.orm.tutorial.advice;

import static st.orm.Operator.EQUALS;
import static st.orm.template.Transactions.transaction;

import java.util.List;
import st.orm.AcceptAdvice;
import st.orm.Page;
import st.orm.Pageable;
import st.orm.repository.EntityRepository;
import st.orm.template.ORMTemplate;
import st.orm.template.model.Owner;
import st.orm.template.model.Pet;
import st.orm.template.model.Pet_;
import st.orm.template.model.Visit;

interface PetRepository extends EntityRepository<Pet, Integer> {}

interface Mailer {
    void sendConfirmation(Visit visit);
}

// snippet: accept
interface OwnerRepository extends EntityRepository<Owner, Integer> {

    // The admin screen jumps to any page, so it keeps the offset.
    @AcceptAdvice("deep-offset")
    default Page<Owner> adminList(Pageable pageable) {
        return select().page(pageable);
    }
}
// end

/** The Java examples of the tutorial on statement advice. */
class Advice {

    void distinct(ORMTemplate orm) {
        // snippet: distinct
        // Owners with a cat, each once
        var owners = orm.entity(Owner.class)
            .select()
            .distinct()
            .innerJoin(Pet.class).on(Owner.class)
            .where(Pet_.type.name, EQUALS, "cat")
            .getResultList();
        // end
    }

    void semi(ORMTemplate orm) {
        // snippet: semi
        var owners = orm.entity(Owner.class)
            .select()
            .semiJoin(Pet.class).on(Owner.class)
            .where(Pet_.type.name, EQUALS, "cat")
            .getResultList();
        // end
    }

    // snippet: repeat
    static class VisitReminderService {
        private final PetRepository pets;

        VisitReminderService(PetRepository pets) {
            this.pets = pets;
        }

        List<Pet> remindersDue(List<Integer> petIds) {
            return transaction(tx -> petIds.stream()
                .map(pets::getById)                         // one statement per id
                .filter(VisitReminderService::dueForVaccination)
                .toList());
        }
        // end

        private static boolean dueForVaccination(Pet pet) {
            return true;
        }
    }

    void idle(EntityRepository<Visit, Integer> visits, Mailer mailer, Visit visit) {
        // snippet: idle
        transaction(tx -> {
            visits.insert(visit);
            mailer.sendConfirmation(visit);     // a 2-second SMTP call inside the transaction
            return null;
        });
        // end
        // snippet: idle-fix
        transaction(tx -> {
            visits.insert(visit);
            tx.onCommit(() -> mailer.sendConfirmation(visit));   // runs once the visit is committed
            return null;
        });
        // end
    }
}
