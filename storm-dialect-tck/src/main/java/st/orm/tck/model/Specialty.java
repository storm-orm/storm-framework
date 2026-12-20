package st.orm.tck.model;

import static st.orm.GenerationStrategy.NONE;

import st.orm.Entity;
import st.orm.PK;

public record Specialty(
        @PK(generation = NONE) Integer id,
        String name
) implements Entity<Integer> {}
