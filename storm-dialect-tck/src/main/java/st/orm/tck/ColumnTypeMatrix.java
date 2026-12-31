package st.orm.tck;

import static st.orm.EnumType.ORDINAL;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.UuidType.BINARY;
import static st.orm.UuidType.TEXT;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.DbEnum;
import st.orm.DbTable;
import st.orm.DbUuid;
import st.orm.Entity;
import st.orm.Json;
import st.orm.Metamodel;
import st.orm.Operator;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.impl.SchemaValidationError;
import st.orm.core.template.impl.SchemaValidator;

/**
 * Checks every type a field can have against the column types of a database: what schema validation accepts can be
 * written, read back, found and merged.
 */
final class ColumnTypeMatrix {

    public enum Status { OPEN, CLOSED }

    /** A row of a table with a column of the type that is checked. */
    public interface Probe<T> extends Entity<Integer> {
        T content();
    }

    @DbTable("column_probe")
    public record Flag(@PK(generation = NONE) Integer id, Boolean content) implements Probe<Boolean> {}

    @DbTable("column_probe")
    public record Tiny(@PK(generation = NONE) Integer id, Byte content) implements Probe<Byte> {}

    @DbTable("column_probe")
    public record Small(@PK(generation = NONE) Integer id, Short content) implements Probe<Short> {}

    @DbTable("column_probe")
    public record Whole(@PK(generation = NONE) Integer id, Integer content) implements Probe<Integer> {}

    @DbTable("column_probe")
    public record Big(@PK(generation = NONE) Integer id, Long content) implements Probe<Long> {}

    @DbTable("column_probe")
    public record Single(@PK(generation = NONE) Integer id, Float content) implements Probe<Float> {}

    @DbTable("column_probe")
    public record Fraction(@PK(generation = NONE) Integer id, Double content) implements Probe<Double> {}

    @DbTable("column_probe")
    public record Amount(@PK(generation = NONE) Integer id, BigDecimal content) implements Probe<BigDecimal> {}

    @DbTable("column_probe")
    public record Huge(@PK(generation = NONE) Integer id, BigInteger content) implements Probe<BigInteger> {}

    @DbTable("column_probe")
    public record Text(@PK(generation = NONE) Integer id, String content) implements Probe<String> {}

    @DbTable("column_probe")
    public record Named(@PK(generation = NONE) Integer id, Status content) implements Probe<Status> {}

    @DbTable("column_probe")
    public record Numbered(@PK(generation = NONE) Integer id, @DbEnum(ORDINAL) Status content) implements Probe<Status> {}

    @DbTable("column_probe")
    public record Code(@PK(generation = NONE) Integer id, UUID content) implements Probe<UUID> {}

    @DbTable("column_probe")
    public record CodeText(@PK(generation = NONE) Integer id, @DbUuid(TEXT) UUID content) implements Probe<UUID> {}

    @DbTable("column_probe")
    public record CodeBytes(@PK(generation = NONE) Integer id, @DbUuid(BINARY) UUID content) implements Probe<UUID> {}

    @DbTable("column_probe")
    public record Day(@PK(generation = NONE) Integer id, LocalDate content) implements Probe<LocalDate> {}

    @DbTable("column_probe")
    public record Clock(@PK(generation = NONE) Integer id, LocalTime content) implements Probe<LocalTime> {}

    @DbTable("column_probe")
    public record Local(@PK(generation = NONE) Integer id, LocalDateTime content) implements Probe<LocalDateTime> {}

    @DbTable("column_probe")
    public record Moment(@PK(generation = NONE) Integer id, Instant content) implements Probe<Instant> {}

    @DbTable("column_probe")
    public record Offset(@PK(generation = NONE) Integer id, OffsetDateTime content) implements Probe<OffsetDateTime> {}

    @DbTable("column_probe")
    public record Zoned(@PK(generation = NONE) Integer id, ZonedDateTime content) implements Probe<ZonedDateTime> {}

    @DbTable("column_probe")
    public record Bytes(@PK(generation = NONE) Integer id, ByteBuffer content) implements Probe<ByteBuffer> {}

    @DbTable("column_probe")
    public record Document(@PK(generation = NONE) Integer id, @Json Map<String, String> content)
            implements Probe<Map<String, String>> {}

    private static final Instant INSTANT = Instant.parse("2024-07-09T10:05:00Z");
    private static final String UUID_TEXT = "7b1f4f0e-3c55-4f0a-9d0e-2f1f6c0d9a11";

    /**
     * The rows to write for each type. A column can take only some of the values of a type, such as a number that
     * holds two decimals, so one of the values has to work.
     */
    private static final Map<Class<? extends Probe<?>>, List<Probe<?>>> PROBES = Map.ofEntries(
            Map.entry(Flag.class, List.of(new Flag(1, true))),
            Map.entry(Tiny.class, List.of(new Tiny(1, (byte) 7))),
            Map.entry(Small.class, List.of(new Small(1, (short) 7), new Small(1, (short) 2024))),
            Map.entry(Whole.class, List.of(new Whole(1, 7), new Whole(1, 2024))),
            Map.entry(Big.class, List.of(new Big(1, 7L), new Big(1, 2024L))),
            Map.entry(Single.class, List.of(new Single(1, 12.5f), new Single(1, 7f), new Single(1, 2024f))),
            Map.entry(Fraction.class, List.of(new Fraction(1, 12.5), new Fraction(1, 7d), new Fraction(1, 2024d))),
            Map.entry(Amount.class, List.of(new Amount(1, new BigDecimal("12.5")), new Amount(1, new BigDecimal("7")),
                    new Amount(1, new BigDecimal("2024")))),
            Map.entry(Huge.class, List.of(new Huge(1, BigInteger.valueOf(7)), new Huge(1, BigInteger.valueOf(2024)))),
            Map.entry(Text.class, List.of(new Text(1, "OPEN"), new Text(1, UUID_TEXT))),
            Map.entry(Named.class, List.of(new Named(1, Status.CLOSED))),
            Map.entry(Numbered.class, List.of(new Numbered(1, Status.CLOSED))),
            Map.entry(Code.class, List.of(new Code(1, UUID.fromString(UUID_TEXT)))),
            Map.entry(CodeText.class, List.of(new CodeText(1, UUID.fromString(UUID_TEXT)))),
            Map.entry(CodeBytes.class, List.of(new CodeBytes(1, UUID.fromString(UUID_TEXT)))),
            Map.entry(Day.class, List.of(new Day(1, LocalDate.of(2024, 7, 9)))),
            Map.entry(Clock.class, List.of(new Clock(1, LocalTime.of(10, 5)))),
            Map.entry(Local.class, List.of(new Local(1, LocalDateTime.of(2024, 7, 9, 10, 5)))),
            Map.entry(Moment.class, List.of(new Moment(1, INSTANT))),
            Map.entry(Offset.class, List.of(new Offset(1, INSTANT.atOffset(ZoneOffset.UTC)))),
            Map.entry(Zoned.class, List.of(new Zoned(1, INSTANT.atZone(ZoneOffset.UTC)))),
            Map.entry(Bytes.class, List.of(new Bytes(1, bytes(3)), new Bytes(1, bytes(16)))),
            Map.entry(Document.class, List.of(new Document(1, Map.of()))));

    private static ByteBuffer bytes(int length) {
        return ByteBuffer.wrap(new byte[length]).asReadOnlyBuffer();
    }

    private final DataSource dataSource;

    /** The types that a column accepts. */
    private final Set<Class<?>> accepted = new HashSet<>();

    ColumnTypeMatrix(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    /**
     * Checks every type against a column type, and returns what validation accepts although it does not work.
     *
     * @param columnType the column type, as a statement declares it.
     * @param unchecked the types to leave out for this column type.
     */
    List<String> check(String columnType, Set<String> unchecked) throws SQLException {
        execute("CREATE TABLE column_probe (id INTEGER NOT NULL PRIMARY KEY, content %s)".formatted(columnType));
        List<String> failures;
        try {
            failures = findFailures(columnType, unchecked);
        } catch (SQLException | RuntimeException e) {
            throw new IllegalStateException("Failed to check the column type %s.".formatted(columnType), e);
        }
        execute("DROP TABLE column_probe");
        return failures;
    }

    private List<String> findFailures(String columnType, Set<String> unchecked) throws SQLException {
        // A warning says that a value can fail.
        var reported = SchemaValidator.of(dataSource)
                .validate(new ArrayList<Class<? extends Data>>(PROBES.keySet())).stream()
                .filter(error -> switch (error.kind()) {
                    case TYPE_INCOMPATIBLE, TYPE_NARROWING -> true;
                    default -> false;
                })
                .map(SchemaValidationError::entityType)
                .collect(Collectors.toSet());
        var failures = new ArrayList<String>();
        for (var entry : PROBES.entrySet()) {
            if (reported.contains(entry.getKey()) || unchecked.contains(entry.getKey().getSimpleName())) {
                continue;
            }
            accepted.add(entry.getKey());
            String failure = null;
            for (var probe : entry.getValue()) {
                failure = findFailure(probe);
                if (failure == null) {
                    break;
                }
            }
            if (failure != null) {
                failures.add("%s on %s: %s".formatted(entry.getKey().getSimpleName(), columnType, failure));
            }
        }
        return failures;
    }

    /** Returns the types that no column accepted. */
    Set<String> notAccepted() {
        return PROBES.keySet().stream()
                .filter(type -> !accepted.contains(type))
                .map(Class::getSimpleName)
                .collect(Collectors.toSet());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private @Nullable String findFailure(Probe<?> probe) throws SQLException {
        execute("DELETE FROM column_probe");
        var probes = ORMTemplate.of(dataSource).entity((Class) probe.getClass());
        String step = "written";
        try {
            probes.insert(probe);
            step = "read";
            var content = ((Probe<?>) probes.getById(1)).content();
            if (!Objects.equals(normalize(probe.content()), normalize(content))) {
                return "%s is read as %s".formatted(probe.content(), content);
            }
            step = "found";
            var path = Metamodel.of((Class<? extends Data>) probe.getClass(), "content");
            if (probes.select().where(path, Operator.EQUALS, probe.content()).getResultList().size() != 1) {
                return "%s is not found".formatted(probe.content());
            }
            step = "merged";
            probes.upsert(probe);
            return null;
        } catch (PersistenceException e) {
            Throwable cause = e;
            while (cause.getCause() != null) {
                cause = cause.getCause();
            }
            return "%s is not %s: %s".formatted(probe.content(), step, cause.getMessage());
        }
    }

    /** Returns a value to compare, as a database adds decimals to a number. */
    private static @Nullable Object normalize(@Nullable Object value) {
        return value instanceof BigDecimal decimal ? decimal.stripTrailingZeros() : value;
    }

    private void execute(String sql) throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
