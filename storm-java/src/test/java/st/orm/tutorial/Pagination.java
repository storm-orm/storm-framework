package st.orm.tutorial;

import static st.orm.Operator.EQUALS;

import java.util.List;
import org.jspecify.annotations.Nullable;
import st.orm.Pageable;
import st.orm.Scrollable;
import st.orm.template.ORMTemplate;
import st.orm.template.model.City;
import st.orm.template.model.Owner;
import st.orm.template.model.Owner_;

/** The Java examples of the tutorial on pagination and keyset scrolling. */
class Pagination {

    record OwnerList(List<Owner> owners, @Nullable String nextCursor) {}

    void page(ORMTemplate orm, City city) {
        // snippet: page
        var owners = orm.entity(Owner.class);
        var pageable = Pageable.ofSize(10).sortBy(Owner_.lastName);

        var page = owners.select()
            .where(Owner_.address.city, EQUALS, city)
            .page(pageable);

        page.content();        // the rows
        page.totalCount();     // the matching rows
        page.totalPages();
        page.next();           // the Pageable for page 2, same sort
        // end
    }

    void scroll(ORMTemplate orm) {
        var owners = orm.entity(Owner.class);
        // snippet: scroll
        // The ordering: last name first, the primary key breaks ties
        var request = Scrollable.of(Owner_.id, 20).sortBy(Owner_.lastName);

        var first = owners.scroll(request);
        render(first.content());

        if (first.hasNext()) {
            // next() is the request positioned after the last row of the window
            var second = owners.scroll(first.next());
        }
        // end
    }

    OwnerList cursor(ORMTemplate orm, int size, @Nullable String cursor) {
        var owners = orm.entity(Owner.class);
        // snippet: cursor
        // The ordering lives in code; the position comes from the client
        var request = Scrollable.of(Owner_.id, size).sortBy(Owner_.lastName);
        var window = owners.scroll(cursor != null ? request.from(cursor) : request);

        // nextCursor() is null when no rows followed the window
        return new OwnerList(window.content(), window.nextCursor());
        // end
    }

    private void render(List<Owner> owners) {
    }
}
