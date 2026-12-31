package st.orm.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static st.orm.EnumType.ORDINAL;
import static st.orm.GenerationStrategy.NONE;

import java.math.BigInteger;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import st.orm.DbColumn;
import st.orm.DbEnum;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Metamodel;
import st.orm.Operator;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.Ref;
import st.orm.core.template.ORMTemplate;

/**
 * Tests a key that is an enum: what refers to it stores the enum in the same form.
 */
class EnumKeyIntegrationTest {

    enum Level { LOW, HIGH }

    @DbTable("priority")
    record Priority(@PK(generation = NONE) @DbEnum(ORDINAL) Level id, String name) implements Entity<Level> {}

    @DbTable("visit")
    record Visit(@PK(generation = NONE) Integer id, @Nullable @FK Priority priority) implements Entity<Integer> {}

    @DbTable("visit")
    record VisitRef(@PK(generation = NONE) Integer id, @Nullable @FK("priority_id") Ref<Priority> priority) implements Entity<Integer> {}

    @DbTable("room")
    record Room(@PK(generation = NONE) Level id) implements Entity<Level> {}

    @DbTable("booking")
    record Booking(@PK(generation = NONE) Integer id, @FK Ref<Room> room) implements Entity<Integer> {}

    record BookingId(@DbColumn("room_id") Level room, @DbEnum(ORDINAL) Level level) {}

    @DbTable("planning")
    record Planning(@PK(generation = NONE) BookingId id, BigInteger minutes) implements Entity<BookingId> {}

    @DbTable("tally")
    record Tally(@PK(generation = NONE) Integer id, @Nullable BigInteger total) implements Entity<Integer> {}

    @DbTable("planning_note")
    record PlanningNote(@PK(generation = NONE) Integer id, @FK Ref<Planning> planning) implements Entity<Integer> {}

    private final SimpleDriverDataSource dataSource = new SimpleDriverDataSource(new org.h2.Driver(),
            "jdbc:h2:mem:%s;DB_CLOSE_DELAY=-1".formatted(UUID.randomUUID()));
    private final ORMTemplate orm = ORMTemplate.of(dataSource);

    @BeforeEach
    void setUp() throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE priority (id SMALLINT PRIMARY KEY, name VARCHAR(20) NOT NULL);
                    CREATE TABLE visit (id INTEGER PRIMARY KEY, priority_id SMALLINT REFERENCES priority);
                    CREATE TABLE room (id CHAR(10) PRIMARY KEY);
                    CREATE TABLE booking (id INTEGER PRIMARY KEY, room_id CHAR(10) NOT NULL REFERENCES room);
                    CREATE TABLE planning (room_id CHAR(10) NOT NULL REFERENCES room, level NUMERIC(9, 2) NOT NULL,
                        minutes NUMERIC(30, 1) NOT NULL, PRIMARY KEY (room_id, level));
                    CREATE TABLE tally (id INTEGER PRIMARY KEY, total NUMERIC(30));
                    CREATE TABLE planning_note (id INTEGER PRIMARY KEY, room_id CHAR(10) NOT NULL, level NUMERIC(9, 2) NOT NULL,
                        FOREIGN KEY (room_id, level) REFERENCES planning)""");
        }
    }

    @Test
    void aForeignKeyToAnOrdinalIsWrittenReadAndFound() {
        var high = new Priority(Level.HIGH, "High");
        orm.entity(Priority.class).insert(high);
        var visits = orm.entity(Visit.class);
        visits.insert(List.of(new Visit(1, high), new Visit(2, null)));

        assertEquals(new Visit(1, high), visits.getById(1));
        assertNull(visits.getById(2).priority());
        assertEquals(List.of(1), visits.select()
                .where(Metamodel.<Visit, Priority>of(Visit.class, "priority"), Operator.EQUALS, high)
                .getResultList().stream().map(Visit::id).toList());

        visits.update(new Visit(2, high));
        assertEquals(high, visits.getById(2).priority());
    }

    @Test
    void aReferenceToAnOrdinalHoldsTheEnum() {
        orm.entity(Priority.class).insert(new Priority(Level.HIGH, "High"));
        var visits = orm.entity(VisitRef.class);
        var priority = Ref.of(Priority.class, Level.HIGH);
        visits.insert(List.of(new VisitRef(1, priority), new VisitRef(2, null)));

        var visit = visits.getById(1);
        assertEquals(Level.HIGH, visit.priority().id());
        assertEquals(new VisitRef(1, priority), visit);
        assertEquals("High", visit.priority().fetch().name());
        assertNull(visits.getById(2).priority());
    }

    @Test
    void aReferenceToANameHoldsTheEnum() {
        orm.entity(Room.class).insert(new Room(Level.LOW));
        orm.entity(Booking.class).insert(new Booking(1, Ref.of(Room.class, Level.LOW)));

        var booking = orm.entity(Booking.class).getById(1);
        assertEquals(Level.LOW, booking.room().id());
        assertEquals(new Room(Level.LOW), booking.room().fetch());
    }

    @Test
    void aCompoundKeyKeepsTheFormOfEachComponent() {
        orm.entity(Room.class).insert(new Room(Level.LOW));
        var id = new BookingId(Level.LOW, Level.HIGH);
        var planning = new Planning(id, new BigInteger("12345678901234567890"));
        orm.entity(Planning.class).insert(planning);
        orm.entity(PlanningNote.class).insert(new PlanningNote(1, Ref.of(Planning.class, id)));

        assertEquals(planning, orm.entity(Planning.class).getById(id));
        assertEquals(planning, orm.entity(PlanningNote.class).getById(1).planning().fetch());
    }

    @Test
    void aWholeNumberOfAnySizeIsWrittenReadAndFound() {
        var tallies = orm.entity(Tally.class);
        var total = new BigInteger("123456789012345678901234567890");
        tallies.insert(List.of(new Tally(1, total), new Tally(2, null)));

        assertEquals(total, tallies.getById(1).total());
        assertNull(tallies.getById(2).total());
        assertEquals(List.of(1), tallies.select()
                .where(Metamodel.<Tally, BigInteger>of(Tally.class, "total"), Operator.EQUALS, total)
                .getResultList().stream().map(Tally::id).toList());
    }

    @Test
    void aFractionIsNotReadAsAWholeNumber() throws SQLException {
        orm.entity(Room.class).insert(new Room(Level.LOW));
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("INSERT INTO planning VALUES ('LOW', 1, 0.5)");
        }
        var plannings = orm.entity(Planning.class);
        var failure = assertThrows(PersistenceException.class, () -> plannings.select().getResultList());
        assertInstanceOf(ArithmeticException.class, failure.getCause().getCause());
    }
}
