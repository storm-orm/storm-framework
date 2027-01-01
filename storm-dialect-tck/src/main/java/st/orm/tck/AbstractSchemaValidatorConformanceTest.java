package st.orm.tck;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.GenerationStrategy.SEQUENCE;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IN;
import static st.orm.Operator.NOT_EQUALS;
import static st.orm.Operator.NOT_IN;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import st.orm.DbColumn;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Inline;
import st.orm.Json;
import st.orm.Metamodel;
import st.orm.Operator.Comparison;
import st.orm.Operator.Membership;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.Projection;
import st.orm.ProjectionQuery;
import st.orm.QueryColumn;
import st.orm.StormConfig;
import st.orm.UK;
import st.orm.core.spi.Providers;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.QueryBuilder;
import st.orm.core.template.impl.DatabaseSchema;
import st.orm.core.template.impl.DatabaseSchema.ConstraintKind;
import st.orm.core.template.impl.DatabaseSchema.DbIndex;
import st.orm.core.template.impl.SchemaValidationError;
import st.orm.core.template.impl.SchemaValidationError.ErrorKind;
import st.orm.core.template.impl.SchemaValidator;
import st.orm.core.template.impl.SlowStatementLog;

/**
 * The schema mismatches every dialect is expected to report.
 *
 * <p>None of these assertions depends on the SQL a dialect generates, so unlike
 * {@link AbstractEntityRepositoryConformanceTest} this suite pins no statements. A dialect runs it by extending it and
 * annotating the subclass with {@code @StormTest}.
 *
 * <p>The entities are declared here rather than reused from {@code st.orm.tck.model} because they exist to be wrong in
 * specific ways: a table that is absent, a column that is absent, a type that cannot hold the column, a non-null
 * component over a nullable column, a key that does not match. Reusing the model would make them right.
 */
public abstract class AbstractSchemaValidatorConformanceTest {

    protected DataSource dataSource;

    @BeforeEach
    final void bindDataSource(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    /**
     * The statement that creates a unique index on an expression, {@code lower(a)}, on {@code index_probe}, named
     * {@code index_probe_lower}; {@code null} for a database without expression indexes.
     */
    protected @Nullable String expressionIndexDdl() {
        return null;
    }

    /**
     * Whether the database creates an index for every foreign key it enforces, so that a delete never checks a
     * referencing table without one.
     */
    protected boolean indexesForeignKeys() {
        return false;
    }

    /** Whether the dialect has sequences, and so reports {@code SEQUENCE_NOT_FOUND} at all. */
    protected boolean supportsSequences() {
        return true;
    }

    /**
     * The statement that creates {@code generated_probe} with an integer primary key {@code id}, a {@code NOT NULL}
     * text column {@code name}, and a {@code NOT NULL} text column {@code name_folded} the database generates from
     * {@code name}; {@code null} for a database without generated columns.
     */
    protected @Nullable String generatedColumnProbeDdl() {
        return null;
    }

    /**
     * The statement that creates {@code type_probe}, with a {@code NOT NULL} column for each field of {@link TypeProbe},
     * of the type the database has for its values.
     */
    protected abstract String typeProbeDdl();

    /** The column types of the database, as a statement declares them, to check every type of a field against. */
    protected abstract List<String> columnTypes();

    /** The column types that the documentation names for a {@link Json} field. */
    protected abstract List<String> jsonColumnTypes();

    /** Whether the database compares a {@link Json} field as JSON, where neither the spaces nor the order of the properties count. */
    protected boolean comparesJson() {
        return false;
    }

    /** The statements that create the types of {@link #columnTypes()} that the database does not have by itself. */
    protected List<String> columnTypeDdl() {
        return List.of();
    }

    /**
     * The types of {@link ColumnTypeMatrix} that validation accepts for a column type although a value cannot always be
     * written or found, by the column type: the database compares no long text, or the column has a rule of its own for
     * what it holds, which the type does not tell.
     */
    protected Map<String, Set<String>> uncheckedTypes() {
        return Map.of();
    }

    /** The types of {@link ColumnTypeMatrix} that the database has no column type for. */
    protected Set<String> typesWithoutColumn() {
        return Set.of();
    }

    /** Whether a query can select a condition, as in {@code COUNT(p.id) > 0 AS has_pets}. */
    protected boolean selectsConditions() {
        return true;
    }

    @DbTable("json_probe")
    public record JsonProbe(@PK(generation = NONE) Integer id, @Json Map<String, String> content) implements Entity<Integer> {}

    @ProjectionQuery("SELECT id, content FROM json_probe")
    public record JsonProbeQuery(@PK Integer id, @Json Map<String, String> content) implements Projection<Integer> {}

    public record Labeled(String label, @Json Map<String, String> content) {}

    @DbTable("json_condition")
    public record JsonCondition(@PK(generation = NONE) Integer id, @Inline Labeled labeled,
                                @Json @Nullable Map<String, String> original) implements Entity<Integer> {}

    /** {@code generated_probe} with its generated column declared as a query column. */
    @QueryColumn(field = "nameFolded", type = String.class)
    public record GeneratedProbe(@PK Integer id, String name) implements Entity<Integer> {}

    /** {@code generated_probe} with its generated column left unmapped. */
    @DbTable("generated_probe")
    public record GeneratedProbeUnmapped(@PK Integer id, String name) implements Entity<Integer> {}

    public record Vet(
            @PK Integer id,
            @Nullable String firstName,
            @Nullable String lastName
    ) implements Entity<Integer> {}

    public record Address(
            @Nullable String address,
            @Nullable String city
    ) {}

    public record Owner(
            @PK Integer id,
            @Nullable String firstName,
            @Nullable String lastName,
            Address address,
            @Nullable String telephone,
            @Nullable Integer version
    ) implements Entity<Integer> {}

    /** A table that {@code fk_probe_child.parent_id} references. */
    @DbTable("fk_probe_parent")
    public record FkProbeParent(@PK(generation = NONE) Integer id) implements Entity<Integer> {}

    /** A view on {@code fk_probe_parent}, whose key is the key of the parent. */
    @DbTable("fk_probe_view")
    public record FkProbeView(@PK @FK FkProbeParent parent) implements Projection<Integer> {}

    /** A row that refers to the view, by the column whose constraint refers to {@code fk_probe_parent}. */
    @DbTable("fk_probe_child")
    public record FkProbeChild(@PK(generation = NONE) Integer id, @FK("parent_id") FkProbeView view) implements Entity<Integer> {}

    /** A unique key on {@code c}, which a unique index enforces. */
    @DbTable("index_probe")
    public record IndexProbeUniqueC(
            @PK Integer id,
            @Nullable String a,
            @Nullable String b,
            @UK @Nullable Integer c
    ) implements Entity<Integer> {}

    /** A unique key on {@code a}, which a unique index on {@code lower(a)} does not enforce. */
    @DbTable("index_probe")
    public record IndexProbeUniqueA(
            @PK Integer id,
            @UK @Nullable String a,
            @Nullable String b,
            @Nullable Integer c
    ) implements Entity<Integer> {}

    public record MissingTableEntity(
            @PK Integer id,
            String value
    ) implements Entity<Integer> {}

    @DbTable("vet")
    public record MissingColumnEntity(
            @PK Integer id,
            String firstName,
            String nonExistentColumn
    ) implements Entity<Integer> {}

    @DbTable("vet")
    public record TypeMismatchEntity(
            @PK Integer id,
            LocalDate firstName
    ) implements Entity<Integer> {}

    @DbTable("pet_type")
    public record NullabilityMismatchEntity(
            @PK Integer id,
            String name,
            String description
    ) implements Entity<Integer> {}

    @DbTable("vet_specialty")
    public record PrimaryKeyMismatchEntity(
            @PK(generation = NONE) Integer vetId,
            Integer specialtyId
    ) implements Entity<Integer> {}

    @DbTable("vet")
    public record SequenceExistsEntity(
            @PK(generation = SEQUENCE, sequence = "pet_id_seq") Integer id,
            String firstName,
            String lastName
    ) implements Entity<Integer> {}

    @DbTable("vet")
    public record SequenceNotFoundEntity(
            @PK(generation = SEQUENCE, sequence = "nonexistent_seq") Integer id,
            String firstName,
            String lastName
    ) implements Entity<Integer> {}

    /** The values a table commonly holds, each in the type that fits it. */
    @DbTable("type_probe")
    public record TypeProbe(
            @PK(generation = NONE) Integer id,
            LocalDate birthDate,
            Instant createdAt,
            LocalDateTime openedAt,
            boolean active,
            BigDecimal amount,
            double ratio,
            ByteBuffer content,
            UUID code
    ) implements Entity<Integer> {}

    /** The columns of {@code type_probe} as the result of a query. */
    @ProjectionQuery("SELECT p.* FROM type_probe p")
    public record TypeProbeQuery(
            @PK Integer id,
            LocalDate birthDate,
            Instant createdAt,
            LocalDateTime openedAt,
            boolean active,
            BigDecimal amount,
            double ratio,
            ByteBuffer content,
            UUID code
    ) implements Projection<Integer> {}

    /** A query with the columns such a query usually computes, each in a field of the type that fits it. */
    @ProjectionQuery("""
            SELECT o.id, o.first_name, COUNT(p.id) AS pet_count, MIN(p.birth_date) AS first_birth_date,
                   MAX(p.name) AS pet_name, AVG(p.id * 1.5) AS average_id, SUM(p.id) AS total_id,
                   CASE WHEN COUNT(p.id) > 0 THEN 1 ELSE 0 END AS has_pets,
                   CASE WHEN COUNT(p.id) > 1 THEN 'many' ELSE 'few' END AS amount
            FROM owner o
              LEFT JOIN pet p ON p.owner_id = o.id
            GROUP BY o.id, o.first_name
            """)
    public record OwnerSummary(
            @PK Integer id,
            String firstName,
            int petCount,
            @Nullable LocalDate firstBirthDate,
            @Nullable String petName,
            @Nullable BigDecimal averageId,
            @Nullable Long totalId,
            boolean hasPets,
            String amount
    ) implements Projection<Integer> {}

    /** A query that selects a condition. */
    @ProjectionQuery("""
            SELECT o.id, COUNT(p.id) > 0 AS has_pets
            FROM owner o
              LEFT JOIN pet p ON p.owner_id = o.id
            GROUP BY o.id
            """)
    public record OwnerWithPets(@PK Integer id, boolean hasPets) implements Projection<Integer> {}

    /** A query with a column that is null in every row. The cast gives it a type, which a database can need to report one. */
    @ProjectionQuery("SELECT id, CAST(NULL AS DATE) AS last_visit FROM owner")
    public record OwnerWithoutVisit(@PK Integer id, @Nullable LocalDate lastVisit) implements Projection<Integer> {}

    /** A query that names a column its table does not have. */
    @ProjectionQuery("SELECT id, frist_name AS first_name FROM owner")
    public record InvalidQuery(@PK Integer id, @Nullable String firstName) implements Projection<Integer> {}

    /** A query that does not return the column of a field. */
    @ProjectionQuery("SELECT id, first_name FROM owner")
    public record MissingQueryColumn(
            @PK Integer id,
            @Nullable String firstName,
            @Nullable String telephone
    ) implements Projection<Integer> {}

    /** A query that returns a text where the field is a date, which is read where the text has the form of one. */
    @ProjectionQuery("SELECT id, first_name FROM owner")
    public record QueryTypeConverted(@PK Integer id, @Nullable LocalDate firstName) implements Projection<Integer> {}

    /** A query that returns a date where the field is a number. */
    @ProjectionQuery("SELECT id, birth_date FROM pet")
    public record QueryTypeMismatch(@PK Integer id, @Nullable Integer birthDate) implements Projection<Integer> {}

    /** A query that names a column with a capital. */
    @ProjectionQuery("SELECT id, first_name AS \"firstName\" FROM owner")
    public record QuotedColumn(
            @PK Integer id,
            @DbColumn(name = "firstName", escape = true) String firstName
    ) implements Projection<Integer> {}

    @Test
    public void testValidEntitiesPass() {
        var errors = SchemaValidator.of(dataSource).validate(List.of(Vet.class, Owner.class));
        assertTrue(errors.isEmpty(), () -> "Expected no errors but got: " + errors);
    }

    @Test
    public void testWhatIsAcceptedCanBeWrittenReadAndFound() throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            for (var sql : columnTypeDdl()) {
                statement.execute(sql);
            }
        }
        var matrix = new ColumnTypeMatrix(dataSource);
        var failures = new ArrayList<String>();
        for (var columnType : columnTypes()) {
            failures.addAll(matrix.check(columnType, uncheckedTypes().getOrDefault(columnType, Set.of())));
        }
        assertEquals(List.of(), failures);
        assertEquals(typesWithoutColumn(), matrix.notAccepted());
    }

    @Test
    public void testAJsonFieldIsStoredInTheColumnTypesForJson() throws SQLException {
        for (var columnType : jsonColumnTypes()) {
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                statement.execute("CREATE TABLE json_probe (id INTEGER NOT NULL PRIMARY KEY, content %s NOT NULL)".formatted(columnType));
                try {
                    var errors = SchemaValidator.of(dataSource).validate(List.of(JsonProbe.class, JsonProbeQuery.class));
                    assertTrue(errors.isEmpty(), () -> "Expected no errors on %s but got: %s".formatted(columnType, errors));
                    // What passes can be written, merged and read.
                    var orm = ORMTemplate.of(dataSource);
                    var probes = orm.entity(JsonProbe.class);
                    probes.insert(new JsonProbe(1, Map.of("city", "Madison")));
                    probes.upsert(List.of(new JsonProbe(1, Map.of("city", "Monona")), new JsonProbe(2, Map.of())));
                    probes.update(new JsonProbe(2, Map.of("city", "Windsor")));
                    // A long text can take a binding of its own.
                    var story = Map.of("story", "x".repeat(50_000));
                    probes.upsert(List.of(new JsonProbe(1, Map.of("city", "Monona")), new JsonProbe(3, story)));
                    assertEquals(story, probes.getById(3).content(), columnType);
                    assertEquals(Map.of("city", "Monona"), probes.getById(1).content(), columnType);
                    assertEquals(new JsonProbeQuery(2, Map.of("city", "Windsor")),
                            orm.projection(JsonProbeQuery.class).getById(2), columnType);
                } finally {
                    statement.execute("DROP TABLE json_probe");
                }
            }
        }
    }

    @Test
    public void testAJsonFieldIsFoundInTheColumnTypesForJson() throws SQLException {
        var madison = Map.of("city", "Madison");
        var monona = Map.of("city", "Monona");
        var windsor = Map.of("city", "Windsor");
        var story = Map.of("story", "x".repeat(50_000));
        for (var columnType : jsonColumnTypes()) {
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                statement.execute("CREATE TABLE json_condition (id INTEGER NOT NULL PRIMARY KEY, label VARCHAR(20) NOT NULL, content %s NOT NULL, original %s)"
                        .formatted(columnType, columnType));
                try {
                    ORMTemplate.of(dataSource).entity(JsonCondition.class).insert(List.of(
                            new JsonCondition(1, new Labeled("home", madison), madison),
                            new JsonCondition(2, new Labeled("work", monona), madison),
                            new JsonCondition(3, new Labeled("home", windsor), null)));
                    // By the value of the field, by the text of the JSON, and by each value of a list.
                    assertEquals(List.of(1), findJson("labeled.content", EQUALS, madison), columnType);
                    assertEquals(List.of(1), findJson("labeled.content", EQUALS, "{\"city\":\"Madison\"}"), columnType);
                    assertEquals(List.of(2, 3), findJson("labeled.content", NOT_EQUALS, madison), columnType);
                    assertEquals(List.of(1, 3), findJson("labeled.content", IN, madison, windsor, story), columnType);
                    assertEquals(List.of(2), findJson("labeled.content", NOT_IN, madison, windsor, story), columnType);
                    assertEquals(List.of(), findJson("labeled.content", IN), columnType);
                    // A null equals nothing, and does not differ from anything either.
                    assertEquals(List.of(1, 2), findJson("original", NOT_EQUALS, windsor), columnType);
                    assertEquals(List.of(1, 2), findJson("original", IN, madison, null), columnType);
                    assertEquals(List.of(), findJson("original", NOT_IN, windsor, null), columnType);
                    // Together with another column.
                    assertEquals(List.of(1), findJson("labeled", EQUALS, new Labeled("home", madison)), columnType);
                    assertEquals(List.of(2, 3), findJson("labeled", NOT_EQUALS, new Labeled("home", madison)), columnType);
                    assertEquals(List.of(2, 3), findJson("labeled", IN, new Labeled("work", monona),
                            new Labeled("home", windsor), new Labeled("work", madison)), columnType);
                    assertEquals(List.of(1), findJson("labeled", NOT_IN, new Labeled("work", monona),
                            new Labeled("home", windsor)), columnType);
                    // With another column in place of the value.
                    assertEquals(List.of(1), findJsonLikeOriginal(EQUALS), columnType);
                    assertEquals(List.of(2), findJsonLikeOriginal(NOT_EQUALS), columnType);
                    // Written in another way.
                    statement.execute("UPDATE json_condition SET content = '{\"b\": \"2\", \"a\": \"1\"}' WHERE id = 1");
                    assertEquals(comparesJson() ? List.of(1) : List.of(),
                            findJson("labeled.content", EQUALS, "{\"a\":\"1\",\"b\":\"2\"}"), columnType);
                } finally {
                    statement.execute("DROP TABLE json_condition");
                }
            }
        }
    }

    private List<Integer> findJson(String path, Comparison operator, Object value) {
        return idsOf(select -> select.where(Metamodel.<JsonCondition, Object>of(JsonCondition.class, path), operator, value));
    }

    private List<Integer> findJson(String path, Membership operator, Object... values) {
        return idsOf(select -> select.where(Metamodel.<JsonCondition, Object>of(JsonCondition.class, path), operator,
                Arrays.asList(values)));
    }

    private List<Integer> findJsonLikeOriginal(Comparison operator) {
        return idsOf(select -> select.where(Metamodel.<JsonCondition, String>of(JsonCondition.class, "labeled.content"),
                operator, Metamodel.<JsonCondition, String>of(JsonCondition.class, "original")));
    }

    private List<Integer> idsOf(UnaryOperator<QueryBuilder<JsonCondition, JsonCondition, Integer>> condition) {
        return condition.apply(ORMTemplate.of(dataSource).entity(JsonCondition.class).select()).getResultList().stream()
                .map(JsonCondition::id)
                .sorted()
                .toList();
    }

    @Test
    public void testTheTypesOfTheDatabasePass() throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute(typeProbeDdl());
            try {
                var errors = SchemaValidator.of(dataSource).validate(List.of(TypeProbe.class, TypeProbeQuery.class));
                assertTrue(errors.isEmpty(), () -> "Expected no errors but got: " + errors);
                // What passes can be written and read.
                var orm = ORMTemplate.of(dataSource);
                var probe = new TypeProbe(1, LocalDate.of(2024, 5, 17), Instant.parse("2024-05-17T10:15:30Z"),
                        LocalDateTime.of(2024, 5, 17, 10, 15, 30), true, new BigDecimal("12.25"), 0.5,
                        ByteBuffer.wrap(new byte[]{1, 2, 3}), UUID.fromString("7b1f4f0e-3c55-4f0a-9d0e-2f1f6c0d9a11"));
                orm.entity(TypeProbe.class).insert(probe);
                assertEquals(probe, orm.entity(TypeProbe.class).getById(1));
                assertEquals(new TypeProbeQuery(1, probe.birthDate(), probe.createdAt(), probe.openedAt(), true,
                        probe.amount(), probe.ratio(), probe.content(), probe.code()),
                        orm.projection(TypeProbeQuery.class).select().getSingleResult());
            } finally {
                statement.execute("DROP TABLE type_probe");
            }
        }
    }

    @Test
    public void testTableNotFound() {
        var errors = SchemaValidator.of(dataSource).validate(List.of(MissingTableEntity.class));
        assertEquals(1, errors.size());
        assertEquals(ErrorKind.TABLE_NOT_FOUND, errors.getFirst().kind());
        assertTrue(errors.getFirst().message().contains("missing_table_entity"));
    }

    @Test
    public void testColumnNotFound() {
        var errors = SchemaValidator.of(dataSource).validate(List.of(MissingColumnEntity.class));
        assertFalse(errors.isEmpty());
        assertTrue(errors.stream().anyMatch(
                error -> error.kind() == ErrorKind.COLUMN_NOT_FOUND
                        && error.message().contains("non_existent_column")));
    }

    @Test
    public void testTypeIncompatible() {
        var errors = SchemaValidator.of(dataSource).validate(List.of(TypeMismatchEntity.class));
        assertFalse(errors.isEmpty());
        assertTrue(errors.stream().anyMatch(
                error -> error.kind() == ErrorKind.TYPE_INCOMPATIBLE
                        && error.message().contains("first_name")));
    }

    @Test
    public void testNullabilityMismatch() {
        var errors = SchemaValidator.of(dataSource).validate(List.of(NullabilityMismatchEntity.class));
        assertFalse(errors.isEmpty());
        assertTrue(errors.stream().anyMatch(
                error -> error.kind() == ErrorKind.NULLABILITY_MISMATCH
                        && error.message().contains("description")));
    }

    @Test
    public void testPrimaryKeyMismatch() {
        var errors = SchemaValidator.of(dataSource).validate(List.of(PrimaryKeyMismatchEntity.class));
        assertFalse(errors.isEmpty());
        assertTrue(errors.stream().anyMatch(error -> error.kind() == ErrorKind.PRIMARY_KEY_MISMATCH));
    }

    @Test
    public void testAProjectionQueryThatCanBeReadPasses() {
        var errors = SchemaValidator.of(dataSource).validate(List.of(OwnerSummary.class));
        assertTrue(errors.isEmpty(), () -> "Expected no errors but got: " + errors);
        assertFalse(ORMTemplate.of(dataSource).projection(OwnerSummary.class).select().getResultList().isEmpty());
    }

    @Test
    public void testAProjectionQueryThatSelectsAConditionPasses() {
        assumeTrue(selectsConditions());
        var errors = SchemaValidator.of(dataSource).validate(List.of(OwnerWithPets.class));
        assertTrue(errors.isEmpty(), () -> "Expected no errors but got: " + errors);
        assertTrue(ORMTemplate.of(dataSource).projection(OwnerWithPets.class).select().getResultList().stream()
                .anyMatch(OwnerWithPets::hasPets));
    }

    @Test
    public void testAProjectionQueryWithATypedNullPasses() {
        var errors = SchemaValidator.of(dataSource).validate(List.of(OwnerWithoutVisit.class));
        assertTrue(errors.isEmpty(), () -> "Expected no errors but got: " + errors);
        var owners = ORMTemplate.of(dataSource).projection(OwnerWithoutVisit.class).select().getResultList();
        assertFalse(owners.isEmpty());
        assertTrue(owners.stream().allMatch(owner -> owner.lastVisit() == null));
    }

    @Test
    public void testAnInvalidProjectionQueryIsReported() {
        var errors = SchemaValidator.of(dataSource).validate(List.of(InvalidQuery.class));
        assertEquals(1, errors.size(), errors::toString);
        assertEquals(ErrorKind.QUERY_INVALID, errors.getFirst().kind());
        assertTrue(errors.getFirst().message().toLowerCase().contains("frist_name"), errors::toString);
        var query = ORMTemplate.of(dataSource).projection(InvalidQuery.class).select();
        assertThrows(PersistenceException.class, query::getResultList);
    }

    @Test
    public void testAColumnTheProjectionQueryDoesNotReturnIsReported() {
        var errors = SchemaValidator.of(dataSource).validate(List.of(MissingQueryColumn.class));
        assertEquals(1, errors.size(), errors::toString);
        assertEquals(ErrorKind.COLUMN_NOT_FOUND, errors.getFirst().kind());
        assertTrue(errors.getFirst().message().contains("telephone"), errors::toString);
        var query = ORMTemplate.of(dataSource).projection(MissingQueryColumn.class).select();
        assertThrows(PersistenceException.class, query::getResultList);
    }

    @Test
    public void testAColumnOfAnotherTypeInTheProjectionQueryIsReported() throws SQLException {
        try (var connection = dataSource.getConnection()) {
            assumeTrue(Providers.getSqlDialect(connection, StormConfig.defaults()).reportsExpressionTypes());
        }
        var errors = SchemaValidator.of(dataSource).validate(List.of(QueryTypeMismatch.class, QueryTypeConverted.class));
        assertEquals(List.of(ErrorKind.TYPE_INCOMPATIBLE, ErrorKind.TYPE_NARROWING),
                errors.stream().map(SchemaValidationError::kind).toList(), errors::toString);
        assertTrue(errors.getFirst().message().contains("birth_date"), errors::toString);
        assertTrue(errors.getLast().message().contains("first_name"), errors::toString);
        var query = ORMTemplate.of(dataSource).projection(QueryTypeMismatch.class).select();
        assertThrows(PersistenceException.class, query::getResultList);
    }

    @Test
    public void testAColumnIsFoundWhereAReadFindsIt() {
        var errors = SchemaValidator.of(dataSource).validate(List.of(QuotedColumn.class));
        assertTrue(errors.isEmpty(), () -> "Expected no errors but got: " + errors);
        assertFalse(ORMTemplate.of(dataSource).projection(QuotedColumn.class).select().getResultList().isEmpty());
    }

    @Test
    public void testAnInvalidProjectionQueryLeavesTheOtherTypesToCheck() {
        // Without auto-commit all checks share a transaction, which a failed statement ends on some databases.
        var errors = SchemaValidator.of(withoutAutoCommit())
                .validate(List.of(InvalidQuery.class, OwnerSummary.class, Vet.class, MissingTableEntity.class));
        assertEquals(List.of(ErrorKind.QUERY_INVALID, ErrorKind.TABLE_NOT_FOUND),
                errors.stream().map(SchemaValidationError::kind).toList(), errors::toString);
    }

    /** The data source of the test, with connections that do not commit by themselves. */
    private DataSource withoutAutoCommit() {
        return (DataSource) Proxy.newProxyInstance(DataSource.class.getClassLoader(), new Class<?>[]{DataSource.class},
                (proxy, method, arguments) -> {
                    var result = method.invoke(dataSource, arguments);
                    if (result instanceof Connection connection) {
                        connection.setAutoCommit(false);
                    }
                    return result;
                });
    }

    @Test
    public void testSequenceExists() {
        assumeTrue(supportsSequences());
        var errors = SchemaValidator.of(dataSource).validate(List.of(SequenceExistsEntity.class));
        assertFalse(errors.stream().anyMatch(error -> error.kind() == ErrorKind.SEQUENCE_NOT_FOUND),
                "Expected no SEQUENCE_NOT_FOUND when pet_id_seq exists.");
    }

    @Test
    public void testSequenceNotFound() {
        assumeTrue(supportsSequences());
        var errors = SchemaValidator.of(dataSource).validate(List.of(SequenceNotFoundEntity.class));
        assertTrue(errors.stream().anyMatch(
                error -> error.kind() == ErrorKind.SEQUENCE_NOT_FOUND
                        && error.message().contains("nonexistent_seq")));
    }

    @Test
    public void testIndexesAreDiscovered() throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE index_probe (id INTEGER NOT NULL PRIMARY KEY, a VARCHAR(50), b VARCHAR(50), c INTEGER)");
            try {
                statement.execute("CREATE INDEX index_probe_ab ON index_probe (a, b)");
                statement.execute("CREATE UNIQUE INDEX index_probe_c ON index_probe (c)");
                var dialect = Providers.getSqlDialect(connection, StormConfig.defaults());
                var schema = DatabaseSchema.read(connection, connection.getCatalog(), connection.getSchema(),
                    DatabaseSchema.Discovery.of(dialect));
                assertTrue(schema.isDiscovered("index_probe", ConstraintKind.INDEX));
                var indexes = schema.getIndexes("index_probe");
                var composite = indexes.stream()
                        .filter(index -> index.indexName().equalsIgnoreCase("index_probe_ab"))
                        .sorted(Comparator.comparingInt(DbIndex::ordinalPosition))
                        .toList();
                assertEquals(2, composite.size(), indexes::toString);
                assertTrue(composite.get(0).columnName().equalsIgnoreCase("a"), indexes::toString);
                assertEquals(1, composite.get(0).ordinalPosition());
                assertTrue(composite.get(1).columnName().equalsIgnoreCase("b"), indexes::toString);
                assertEquals(2, composite.get(1).ordinalPosition());
                assertFalse(composite.get(0).unique());
                var unique = indexes.stream()
                        .filter(index -> index.indexName().equalsIgnoreCase("index_probe_c"))
                        .toList();
                assertEquals(1, unique.size(), indexes::toString);
                assertTrue(unique.getFirst().columnName().equalsIgnoreCase("c"), indexes::toString);
                assertTrue(unique.getFirst().unique());
                assertFalse(unique.getFirst().partial());
                // A unique index makes the column unique as a unique constraint does.
                var errors = SchemaValidator.of(dataSource).validate(List.of(IndexProbeUniqueC.class));
                assertFalse(errors.stream().anyMatch(error -> error.kind() == ErrorKind.UNIQUE_KEY_MISSING),
                        errors::toString);
            } finally {
                statement.execute("DROP TABLE index_probe");
            }
        }
    }

    @Test
    public void testAGeneratedColumnIsFilledByTheDatabase() throws SQLException {
        var ddl = generatedColumnProbeDdl();
        assumeTrue(ddl != null);
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute(ddl);
            try {
                var dialect = Providers.getSqlDialect(connection, StormConfig.defaults());
                var schema = DatabaseSchema.read(connection, connection.getCatalog(), connection.getSchema(),
                    DatabaseSchema.Discovery.of(dialect));
                var column = schema.getColumn("generated_probe", "name_folded").orElseThrow();
                // The driver reports the column as generated or with its expression as default; either way the
                // database fills it, so neither a query column nor an unmapped column over it fails an insert.
                assertTrue(column.generated() || column.hasDefault(), column::toString);
                var errors = SchemaValidator.of(dataSource).validate(List.of(GeneratedProbe.class, GeneratedProbeUnmapped.class));
                assertFalse(errors.stream().anyMatch(error -> error.kind() == ErrorKind.UNMAPPED_COLUMN
                        || error.kind() == ErrorKind.COLUMN_NOT_FOUND || error.kind() == ErrorKind.TYPE_INCOMPATIBLE),
                        errors::toString);
            } finally {
                statement.execute("DROP TABLE generated_probe");
            }
        }
    }

    @Test
    public void testAnExpressionIndexHasNoColumn() throws SQLException {
        var ddl = expressionIndexDdl();
        assumeTrue(ddl != null);
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE index_probe (id INTEGER NOT NULL PRIMARY KEY, a VARCHAR(50), b VARCHAR(50), c INTEGER)");
            try {
                statement.execute(ddl);
                // The load publishes the indexes for the data source, which reads the expression as unknown.
                SchemaValidator.of(dataSource).load(List.of());
                var dialect = Providers.getSqlDialect(connection, StormConfig.defaults());
                var schema = DatabaseSchema.read(connection, connection.getCatalog(), connection.getSchema(),
                    DatabaseSchema.Discovery.of(dialect));
                var expression = schema.getIndexes("index_probe").stream()
                        .filter(index -> index.indexName().equalsIgnoreCase("index_probe_lower"))
                        .toList();
                assertEquals(1, expression.size(), () -> schema.getIndexes("index_probe").toString());
                assertEquals(null, expression.getFirst().columnName());
                // A unique index on lower(a) does not make a itself unique.
                var errors = SchemaValidator.of(dataSource).validate(List.of(IndexProbeUniqueA.class));
                assertTrue(errors.stream().anyMatch(error -> error.kind() == ErrorKind.UNIQUE_KEY_MISSING),
                        errors::toString);
            } finally {
                statement.execute("DROP TABLE index_probe");
            }
        }
    }

    @Test
    public void testASlowDeleteNamesTheIndexAReferencingForeignKeyLacks() throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE fk_probe_parent (id INTEGER NOT NULL PRIMARY KEY)");
            statement.execute("""
                    CREATE TABLE fk_probe_child (id INTEGER NOT NULL PRIMARY KEY, parent_id INTEGER NOT NULL,
                        CONSTRAINT fk_probe_child_parent FOREIGN KEY (parent_id) REFERENCES fk_probe_parent (id))""");
            try {
                statement.execute("INSERT INTO fk_probe_parent (id) VALUES (1)");
                var orm = ORMTemplate.of(dataSource);
                orm.loadSchema();
                var advice = slowAdvice(() -> {
                    orm.entity(FkProbeParent.class).removeById(1);
                    return null;
                });
                if (indexesForeignKeys()) {
                    assertEquals(List.of(), advice);
                } else {
                    assertEquals(1, advice.size(), advice::toString);
                    assertTrue(advice.getFirst().toLowerCase().contains("is checked against the foreign key "
                            + "fk_probe_child(parent_id), and no index"), advice.getFirst());
                }
            } finally {
                statement.execute("DROP TABLE fk_probe_child");
                statement.execute("DROP TABLE fk_probe_parent");
            }
        }
    }

    @Test
    public void testAForeignKeyToAViewHasTheConstraintOfItsTable() throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE fk_probe_parent (id INTEGER NOT NULL PRIMARY KEY)");
            statement.execute("CREATE VIEW fk_probe_view AS SELECT id AS parent_id FROM fk_probe_parent");
            statement.execute("""
                    CREATE TABLE fk_probe_child (id INTEGER NOT NULL PRIMARY KEY, parent_id INTEGER NOT NULL,
                        CONSTRAINT fk_probe_child_parent FOREIGN KEY (parent_id) REFERENCES fk_probe_parent (id))""");
            try {
                statement.execute("INSERT INTO fk_probe_parent (id) VALUES (1)");
                statement.execute("INSERT INTO fk_probe_child (id, parent_id) VALUES (2, 1)");
                assertEquals(List.of(), SchemaValidator.of(dataSource).validate(List.of(FkProbeView.class, FkProbeChild.class)));
                var child = ORMTemplate.of(dataSource).entity(FkProbeChild.class).getById(2);
                assertEquals(1, child.view().parent().id());
            } finally {
                statement.execute("DROP TABLE fk_probe_child");
                statement.execute("DROP VIEW fk_probe_view");
                statement.execute("DROP TABLE fk_probe_parent");
            }
        }
    }

    /** Returns the unindexed-foreign-key advice on the slow lines the action logs, every execution counting as slow. */
    private static List<String> slowAdvice(Supplier<?> action) {
        var context = (LoggerContext) LoggerFactory.getILoggerFactory();
        var logger = context.getLogger("st.orm.sql.slow");
        var appender = new ListAppender<ILoggingEvent>();
        appender.setContext(context);
        appender.start();
        Level previousLevel = logger.getLevel();
        Duration previousThreshold = SlowStatementLog.threshold();
        logger.setLevel(Level.WARN);
        logger.addAppender(appender);
        // Captured events stay out of the build log.
        logger.setAdditive(false);
        SlowStatementLog.threshold(Duration.ofNanos(1));
        try {
            action.get();
        } finally {
            SlowStatementLog.threshold(previousThreshold);
            logger.detachAppender(appender);
            logger.setAdditive(true);
            logger.setLevel(previousLevel);
            appender.stop();
        }
        return appender.list.stream()
                .flatMap(event -> LoggedAdvice.in(event.getFormattedMessage()).stream())
                .filter(advice -> advice.contains("#unindexed-foreign-key"))
                .toList();
    }
}
