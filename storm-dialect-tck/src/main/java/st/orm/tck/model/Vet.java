package st.orm.tck.model;

import st.orm.Entity;
import st.orm.PK;

public record Vet(
        @PK Integer id,
        String firstName,
        String lastName
) implements Entity<Integer> {}
