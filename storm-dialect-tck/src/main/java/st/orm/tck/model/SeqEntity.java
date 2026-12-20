package st.orm.tck.model;

import static st.orm.GenerationStrategy.SEQUENCE;

import st.orm.DbTable;
import st.orm.Entity;
import st.orm.PK;
import st.orm.Version;

/**
 * Sequence-backed key. The sequence is named explicitly because the dialects that support sequences at all expect to
 * be told which one; a dialect without named sequences skips the tests that need the table through
 * {@code AbstractEntityRepositoryConformanceTest#supportsSequences()}.
 */
@DbTable("seq_entity")
public record SeqEntity(
        @PK(generation = SEQUENCE, sequence = "seq_entity_id_seq") Integer id,
        String name,
        @Version int version
) implements Entity<Integer> {}
