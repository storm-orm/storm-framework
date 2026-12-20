package st.orm.tutorial;

import static st.orm.GenerationStrategy.NONE;
import static st.orm.template.Transactions.transaction;

import java.util.List;
import st.orm.Entity;
import st.orm.PK;
import st.orm.template.ORMTemplate;

/** The Java examples of the tutorial on upserts. */
class Upserts {

    // snippet: city
    record City(
        @PK(generation = NONE) String code,   // assigned by the source
        String name,
        long population
    ) implements Entity<String> {}
    // end

    record CityRow(String code, String name, long population) {}

    void upsert(ORMTemplate orm) {
        // snippet: upsert
        var city = orm.entity(City.class).upsertAndFetch(new City("NL-AMS", "Amsterdam", 931_298));
        // end
    }

    void batch(ORMTemplate orm, List<CityRow> rows) {
        // snippet: batch
        var cities = rows.stream().map(row -> new City(row.code(), row.name(), row.population())).toList();

        transaction(tx -> {
            orm.entity(City.class).upsert(cities);   // JDBC batches of 1000 rows
            return null;
        });
        // end
    }
}
