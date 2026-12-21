package st.orm.tutorial.upserts;

import static st.orm.GenerationStrategy.NONE;
import static st.orm.template.Transactions.transaction;

import java.util.List;
import st.orm.Entity;
import st.orm.PK;
import st.orm.template.ORMTemplate;

// snippet: city
record City(
    @PK(generation = NONE) String code,   // assigned by the source
    String name,
    long population
) implements Entity<String> {}
// end

record CityRow(String code, String name, long population) {}

/** The Java examples of the tutorial on upserts. */
class Upserts {

    void upsert(ORMTemplate orm) {
        // snippet: upsert
        var city = orm.entity(City.class).upsertAndFetch(
            City_.builder().code("NL-AMS").name("Amsterdam").population(931_298).build());
        // end
    }

    void batch(ORMTemplate orm, List<CityRow> rows) {
        // snippet: batch
        var cities = rows.stream()
            .map(row -> City_.builder().code(row.code()).name(row.name()).population(row.population()).build())
            .toList();

        transaction(tx -> {
            orm.entity(City.class).upsert(cities);   // JDBC batches of 1000 rows
            return null;
        });
        // end
    }
}
