package st.orm.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.UuidType.BINARY;
import static st.orm.UuidType.NATIVE;
import static st.orm.UuidType.TEXT;

import java.nio.ByteBuffer;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.h2.Driver;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import st.orm.Data;
import st.orm.DbTable;
import st.orm.DbUuid;
import st.orm.Discriminator;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Metamodel;
import st.orm.Operator;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.Ref;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.SqlInterceptor;
import st.orm.core.template.impl.SchemaValidationError;
import st.orm.core.template.impl.SchemaValidator;

/**
 * Tests a UUID that is stored as 16 bytes or as a text: the key declares the form, and what refers to it follows.
 */
class UuidFormIntegrationTest {

    private static final UUID FIRST = UUID.fromString("7b1f4f0e-3c55-4f0a-9d0e-2f1f6c0d9a11");
    private static final UUID SECOND = UUID.fromString("f0eebc99-9c0b-4ef8-bb6d-6bb9bd380a11");

    @DbTable("city")
    record City(@PK(generation = NONE) @DbUuid(BINARY) UUID id, String name) implements Entity<UUID> {}

    @DbTable("users")
    record User(@PK(generation = NONE) @DbUuid(TEXT) UUID id, @Nullable @FK City city,
                @Nullable @DbUuid(BINARY) UUID token, @Nullable @DbUuid(NATIVE) UUID code) implements Entity<UUID> {}

    @DbTable("users")
    record UserRef(@PK(generation = NONE) @DbUuid(TEXT) UUID id, @Nullable @FK Ref<City> city) implements Entity<UUID> {}

    record VisitId(@DbUuid(BINARY) UUID cityId, @DbUuid(TEXT) UUID userId) {}

    @DbTable("visit")
    record Visit(@PK(generation = NONE) VisitId id, String note) implements Entity<VisitId> {}

    @DbTable("visit_note")
    record VisitNote(@PK(generation = NONE) Integer id, @FK Ref<Visit> visit) implements Entity<Integer> {}

    sealed interface Target extends Data permits Post, Photo {}

    @DbTable("post")
    record Post(@PK(generation = NONE) @DbUuid(BINARY) UUID id, String title) implements Target, Entity<UUID> {}

    @DbTable("photo")
    record Photo(@PK(generation = NONE) @DbUuid(BINARY) UUID id, String title) implements Target, Entity<UUID> {}

    @DbTable("remark")
    record Remark(@PK(generation = NONE) Integer id, @Nullable @FK Ref<Target> target) implements Entity<Integer> {}

    @Discriminator
    @DbTable("animal")
    sealed interface Animal extends Entity<UUID> permits Cat, Dog {}

    @Discriminator("cat")
    record Cat(@PK(generation = NONE) @DbUuid(BINARY) UUID id, String name) implements Animal {}

    @Discriminator("dog")
    record Dog(@PK(generation = NONE) @DbUuid(BINARY) UUID id, String name) implements Animal {}

    @DbTable("owner")
    record Owner(@PK(generation = NONE) Integer id, @FK Ref<Animal> animal) implements Entity<Integer> {}

    @DbTable("legacy")
    record Legacy(@PK(generation = NONE) Integer id, @DbUuid(TEXT) UUID code, @DbUuid(BINARY) UUID content) implements Entity<Integer> {}

    private final SimpleDriverDataSource dataSource = new SimpleDriverDataSource(new Driver(),
            "jdbc:h2:mem:%s;DB_CLOSE_DELAY=-1".formatted(UUID.randomUUID()));
    private final ORMTemplate orm = ORMTemplate.of(dataSource);

    @BeforeEach
    void setUp() throws SQLException {
        execute("""
                CREATE TABLE city (id VARBINARY(16) PRIMARY KEY, name VARCHAR(20) NOT NULL);
                CREATE TABLE users (id VARCHAR(36) PRIMARY KEY, city_id VARBINARY(16) REFERENCES city,
                    token VARBINARY(16), code UUID);
                CREATE TABLE visit (city_id VARBINARY(16), user_id VARCHAR(36), note VARCHAR(20) NOT NULL,
                    PRIMARY KEY (city_id, user_id));
                CREATE TABLE visit_note (id INTEGER PRIMARY KEY, city_id VARBINARY(16) NOT NULL, user_id VARCHAR(36) NOT NULL,
                    FOREIGN KEY (city_id, user_id) REFERENCES visit);
                CREATE TABLE post (id BINARY(16) PRIMARY KEY, title VARCHAR(20) NOT NULL);
                CREATE TABLE photo (id BINARY(16) PRIMARY KEY, title VARCHAR(20) NOT NULL);
                CREATE TABLE remark (id INTEGER PRIMARY KEY, target_type VARCHAR(20), target_id BINARY(16));
                CREATE TABLE animal (id BINARY(16) PRIMARY KEY, dtype VARCHAR(10) NOT NULL, name VARCHAR(20) NOT NULL);
                CREATE TABLE owner (id INTEGER PRIMARY KEY, animal_id BINARY(16) NOT NULL REFERENCES animal);
                CREATE TABLE legacy (id INTEGER PRIMARY KEY, code CHAR(40) NOT NULL, content BLOB NOT NULL)""");
    }

    private void execute(String sql) throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private Object stored(String sql) throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement();
             var resultSet = statement.executeQuery(sql)) {
            resultSet.next();
            return resultSet.getObject(1);
        }
    }

    private static byte[] bytes(UUID uuid) {
        return ByteBuffer.allocate(16).putLong(uuid.getMostSignificantBits()).putLong(uuid.getLeastSignificantBits()).array();
    }

    @Test
    void aUuidIsStoredInTheFormThatItsFieldDeclares() throws SQLException {
        var city = new City(FIRST, "Sunne");
        orm.entity(City.class).insert(city);
        orm.entity(User.class).insert(new User(SECOND, city, FIRST, FIRST));

        assertArrayEquals(bytes(FIRST), (byte[]) stored("SELECT id FROM city"));
        assertEquals(SECOND.toString(), stored("SELECT id FROM users"));
        assertArrayEquals(bytes(FIRST), (byte[]) stored("SELECT city_id FROM users"));
        assertArrayEquals(bytes(FIRST), (byte[]) stored("SELECT token FROM users"));
        assertEquals(FIRST, stored("SELECT code FROM users"));
        assertEquals(new User(SECOND, city, FIRST, FIRST), orm.entity(User.class).getById(SECOND));
    }

    @Test
    void aRowIsFoundUpdatedAndDeletedByItsKey() {
        var cities = orm.entity(City.class);
        cities.insert(List.of(new City(FIRST, "Sunne"), new City(SECOND, "Madison")));

        cities.update(new City(SECOND, "Windsor"));
        assertEquals("Sunne", cities.getById(FIRST).name());
        assertEquals("Windsor", cities.getById(SECOND).name());
        assertEquals(2, cities.findAllById(List.of(FIRST, SECOND)).size());
        assertEquals(2, cities.findAllByRef(List.of(Ref.of(City.class, FIRST), Ref.of(City.class, SECOND))).size());

        cities.removeById(FIRST);
        assertEquals(List.of(SECOND), cities.select().getResultList().stream().map(City::id).toList());
    }

    @Test
    void aForeignKeyFollowsTheKeyThatItRefersTo() {
        var city = new City(FIRST, "Sunne");
        orm.entity(City.class).insert(city);
        var users = orm.entity(User.class);
        users.insert(List.of(new User(FIRST, city, null, null), new User(SECOND, null, null, null)));

        assertEquals(List.of(FIRST), users.select()
                .where(Metamodel.<User, City>of(User.class, "city"), Operator.EQUALS, city)
                .getResultList().stream().map(User::id).toList());
        assertEquals(List.of(FIRST), users.select()
                .where(Metamodel.<User, UUID>of(User.class, "city.id"), Operator.IN, List.of(FIRST, SECOND))
                .getResultList().stream().map(User::id).toList());
        assertNull(users.getById(SECOND).city());
        assertNull(users.getById(SECOND).token());
    }

    @Test
    void aReferenceHoldsTheUuid() {
        orm.entity(City.class).insert(new City(FIRST, "Sunne"));
        var users = orm.entity(UserRef.class);
        var user = new UserRef(SECOND, Ref.of(City.class, FIRST));
        users.insert(user);

        assertEquals(user, users.getById(SECOND));
        assertEquals("Sunne", users.getById(SECOND).city().fetch().name());
    }

    @Test
    void aCompoundKeyKeepsTheFormOfEachComponent() {
        var id = new VisitId(FIRST, SECOND);
        var visit = new Visit(id, "Yearly");
        orm.entity(Visit.class).insert(visit);
        orm.entity(VisitNote.class).insert(new VisitNote(1, Ref.of(Visit.class, id)));

        assertEquals(visit, orm.entity(Visit.class).getById(id));
        assertEquals(List.of(visit), orm.entity(Visit.class).findAllById(List.of(id)));
        assertEquals(visit, orm.entity(VisitNote.class).getById(1).visit().fetch());
    }

    @Test
    @SuppressWarnings("unchecked")
    void aForeignKeyToOneOfSeveralTypesFollowsTheirKey() throws SQLException {
        var photo = new Photo(FIRST, "Lake");
        orm.entity(Photo.class).insert(photo);
        var target = (Ref<Target>) (Ref<?>) Ref.of(Photo.class, FIRST);
        var remarks = orm.entity(Remark.class);
        remarks.insert(List.of(new Remark(1, target), new Remark(2, null)));

        assertArrayEquals(bytes(FIRST), (byte[]) stored("SELECT target_id FROM remark WHERE id = 1"));
        assertEquals(new Remark(1, target), remarks.getById(1));
        assertEquals(photo, remarks.getById(1).target().fetch());
        assertNull(remarks.getById(2).target());
        assertEquals(List.of(), SchemaValidator.of(dataSource).validate(List.of(Remark.class, Photo.class, Post.class)));
        execute("ALTER TABLE remark ALTER COLUMN target_id VARCHAR(36)");
        assertEquals(List.of("Column 'target_id' in table 'remark': Java type 'UUID' (stored as 16 bytes) is not compatible with SQL type 'CHARACTER VARYING' (12). Declare @DbUuid(TEXT) on the key it refers to, to use this column."),
                SchemaValidator.of(dataSource).validate(List.of(Remark.class)).stream().map(SchemaValidationError::message).toList());
    }

    @Test
    void aSealedEntityIsFoundByItsKey() {
        var animals = orm.entity(Animal.class);
        animals.insert(List.of(new Cat(FIRST, "Leo"), new Dog(SECOND, "Lucky")));
        orm.entity(Owner.class).insert(new Owner(1, Ref.of(Animal.class, SECOND)));

        assertEquals(new Cat(FIRST, "Leo"), animals.getById(FIRST));
        assertEquals(new Dog(SECOND, "Lucky"), orm.entity(Owner.class).getById(1).animal().fetch());
    }

    @Test
    void aTextWithBlanksAndABlobAreReadAsAUuid() {
        var legacy = new Legacy(1, FIRST, SECOND);
        orm.entity(Legacy.class).insert(legacy);
        assertEquals(legacy, orm.entity(Legacy.class).getById(1));
    }

    @Test
    void anInlinedStatementHoldsTheBytes() {
        orm.entity(City.class).insert(new City(FIRST, "Sunne"));
        var statements = new ArrayList<String>();
        SqlInterceptor.observe(template -> template.withInlineParameters(true), sql -> statements.add(sql.statement()),
                () -> assertEquals("Sunne", orm.entity(City.class).getById(FIRST).name()));
        assertTrue(statements.getFirst().contains("X'7b1f4f0e3c554f0a9d0e2f1f6c0d9a11'"), statements::toString);
    }

    @Test
    void bytesOfAnotherLengthAreRefused() throws SQLException {
        execute("INSERT INTO city VALUES (X'0102', 'Sunne')");
        var cities = orm.entity(City.class);
        var failure = assertThrows(PersistenceException.class, () -> cities.select().getResultList());
        var cause = (Throwable) failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        assertEquals("A UUID takes 16 bytes, and the column holds 2.", cause.getMessage());
    }
}
