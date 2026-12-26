package st.orm.tutorial.results;

import static st.orm.Operator.LIKE;
import static st.orm.template.Templates.sql;

import java.time.LocalDate;
import st.orm.Data;
import st.orm.PK;
import st.orm.ProjectionOf;
import st.orm.template.ORMTemplate;
import st.orm.template.model.City;
import st.orm.template.model.Owner;
import st.orm.template.model.Owner_;

// snippet: result
@ProjectionOf(Owner.class)
record OwnerListItem(@PK Integer id, String firstName, String lastName) implements Data {}
// end

/** The Java examples of the tutorial on typed query results. */
class QueryResults {

    // snippet: builder
    record CityCount(City city, long count) {}
    // end

    void builder(ORMTemplate orm) {
        // snippet: builder-use
        var counts = orm.entity(Owner.class)
            .select(CityCount.class, sql("${City.class}, COUNT(*)"))
            .where(Owner_.address.city.name, LIKE, "S%")
            .groupBy(Owner_.address.city)
            .getResultList();
        // end
    }

    void result(ORMTemplate orm) {
        // snippet: result-use
        var owners = orm.selectFrom(OwnerListItem.class)
            .orderBy(OwnerListItem_.lastName)
            .getResultList();
        // end
    }

    // snippet: aggregate
    record VisitCount(String petName, long visits) {}
    // end

    void aggregate(ORMTemplate orm, LocalDate since) {
        // snippet: aggregate-use
        var counts = orm.query(sql("""
                SELECT p.name, COUNT(v.id)
                FROM pet p
                JOIN visit v ON v.pet_id = p.id
                WHERE v.visit_date >= ${since}
                GROUP BY p.name"""))
            .getResultList(VisitCount.class);
        // end
    }
}
