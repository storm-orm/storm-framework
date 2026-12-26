package st.orm.tutorial.templates;

import static st.orm.template.Templates.sql;

import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.Entity;
import st.orm.FK;
import st.orm.PK;
import st.orm.ProjectionOf;
import st.orm.template.ORMTemplate;
import st.orm.template.model.City;
import st.orm.template.model.Owner;
import st.orm.template.model.Owner_;

record Pet(
    @PK Integer id,
    String name,
    @Nullable LocalDate birthDate,
    @FK Owner owner
) implements Entity<Integer> {}

// snippet: data
// Data enables template expansion for a type without a repository
@ProjectionOf(Pet.class)
record PetWithOwner(
    String name,
    @Nullable LocalDate birthDate,
    @FK Owner owner
) implements Data {}
// end

/** The Java examples of the tutorial on SQL templates. */
class SqlTemplates {

    // The examples name Owner_ only inside template holes, which an import cleanup does not see; this reference
    // keeps the import.
    private static final Object METAMODEL = Owner_.address;

    // snippet: query
    record RankedCity(String name, long population, long rank) {}
    // end

    void query(ORMTemplate orm, long minPopulation) {
        // snippet: query-use
        var ranked = orm.query(sql("""
                SELECT name, population, RANK() OVER (ORDER BY population DESC)
                FROM city
                WHERE population >= ${minPopulation}"""))
            .getResultList(RankedCity.class);
        // end
    }

    void template(ORMTemplate orm, String cityName) {
        // snippet: template
        // A type expands to its columns, or to its table and joins
        var owners = orm.query(sql("""
                SELECT ${Owner.class}
                FROM ${Owner.class}
                WHERE ${Owner_.address.city.name} = ${cityName}"""))
            .getResultList(Owner.class);
        // end
    }

    void data(ORMTemplate orm, City city) {
        // snippet: data-use
        var pets = orm.query(sql("""
                SELECT ${PetWithOwner.class}
                FROM ${PetWithOwner.class}
                WHERE ${Owner_.address.city} = ${city}"""))
            .getResultList(PetWithOwner.class);
        // end
    }
}
