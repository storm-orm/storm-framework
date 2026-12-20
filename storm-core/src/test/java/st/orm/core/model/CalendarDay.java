package st.orm.core.model;

import static st.orm.GenerationStrategy.NONE;

import java.time.LocalDate;
import st.orm.Entity;
import st.orm.PK;

/**
 * Entity keyed on a date alone.
 */
public record CalendarDay(
        @PK(generation = NONE) LocalDate calendarDate,
        boolean holiday
) implements Entity<LocalDate> {}
