package st.orm.core.template.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static st.orm.GenerationStrategy.NONE;

import java.util.List;
import org.junit.jupiter.api.Test;
import st.orm.Data;
import st.orm.DbColumn;
import st.orm.Entity;
import st.orm.FK;
import st.orm.PK;
import st.orm.Ref;
import st.orm.SqlTemplateException;
import st.orm.core.template.Column;

/**
 * Tests that a foreign key names as many columns as it has.
 */
public class ForeignKeyColumnCountTest {

    private record SeatKey(int row, int number) {}

    private record Seat(@PK(generation = NONE) SeatKey id) implements Entity<SeatKey> {}

    private record Ticket(@PK Integer id,
                          @FK @DbColumn("seat_row") @DbColumn("seat_number") Ref<Seat> seat) implements Entity<Integer> {}

    private record OneNameForTwoColumns(@PK Integer id, @FK("seat_id") Ref<Seat> seat) implements Entity<Integer> {}

    private record ThreeNamesForTwoColumns(@PK Integer id,
                                           @FK @DbColumn("a") @DbColumn("b") @DbColumn("c") Ref<Seat> seat)
            implements Entity<Integer> {}

    private sealed interface Target extends Data permits Post, Photo {}

    private record Post(@PK Integer id) implements Target, Entity<Integer> {}

    private record Photo(@PK Integer id) implements Target, Entity<Integer> {}

    private record Remark(@PK Integer id,
                          @FK @DbColumn("target_kind") @DbColumn("target_key") Ref<Target> target)
            implements Entity<Integer> {}

    private record OneNameForATarget(@PK Integer id, @FK @DbColumn("target") Ref<Target> target)
            implements Entity<Integer> {}

    private static List<String> columnNames(Class<? extends Data> type) throws SqlTemplateException {
        return ModelBuilder.newInstance().build(type, false).columns().stream().map(Column::name).toList();
    }

    private static void assertRefused(Class<? extends Data> type, String expected) {
        var exception = assertThrows(SqlTemplateException.class, () -> columnNames(type));
        assertEquals(expected, exception.getMessage());
    }

    @Test
    void aNameForEachColumnIsAccepted() throws SqlTemplateException {
        assertEquals(List.of("id", "seat_row", "seat_number"), columnNames(Ticket.class));
        assertEquals(List.of("id", "target_kind", "target_key"), columnNames(Remark.class));
    }

    @Test
    void anotherNumberOfNamesThanTheKeyHasIsRefused() {
        assertRefused(OneNameForTwoColumns.class,
                "OneNameForTwoColumns.seat declares 1 column name(s), but its foreign key has 2 column(s). Declare one name for each column.");
        assertRefused(ThreeNamesForTwoColumns.class,
                "ThreeNamesForTwoColumns.seat declares 3 column name(s), but its foreign key has 2 column(s). Declare one name for each column.");
    }

    @Test
    void anotherNumberOfNamesThanAPolymorphicForeignKeyHasIsRefused() {
        assertRefused(OneNameForATarget.class,
                "OneNameForATarget.target declares 1 column name(s), but its foreign key has 2 column(s). Declare one name for each column.");
    }
}
