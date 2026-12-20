package st.orm.template.model;

import static st.orm.GenerationStrategy.SEQUENCE;

import st.orm.DbTable;
import st.orm.Entity;
import st.orm.PK;

/** A city whose primary key comes from a sequence. */
@DbTable("city")
public record SequencedCity(
        @PK(generation = SEQUENCE, sequence = "city_seq") Integer id,
        String name
) implements Entity<Integer> {}
