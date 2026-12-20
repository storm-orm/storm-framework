package st.orm.tck.model;

import org.jspecify.annotations.Nullable;
import st.orm.Entity;
import st.orm.PK;

public record PetType(
        @PK Integer id,
        String name,
        @Nullable String description
) implements Entity<Integer> {}
