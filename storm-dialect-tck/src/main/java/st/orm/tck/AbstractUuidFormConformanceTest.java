/*
 * Copyright 2024 - 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package st.orm.tck;

import static java.util.stream.Collectors.toSet;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IN;
import static st.orm.UuidType.BINARY;
import static st.orm.UuidType.TEXT;

import java.nio.ByteBuffer;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import st.orm.DbTable;
import st.orm.DbUuid;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.Projected;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.Ref;
import st.orm.Scrollable;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.impl.SchemaValidator;

/**
 * Conformance of {@link DbUuid}: a UUID that is a key is stored in the form its field declares, and everything that
 * refers to the key uses that form, on every database.
 *
 * <p>A city has a key of 16 bytes and a user a key that is a text. The suite creates and drops its own tables, so a
 * dialect module runs it with {@code rollback = false}.</p>
 */
public abstract class AbstractUuidFormConformanceTest {

    @DbTable("uuid_city")
    public record City(@PK(generation = NONE) @DbUuid(BINARY) UUID id, String name) implements Entity<UUID> {}

    @DbTable("uuid_user")
    public record User(@PK(generation = NONE) @DbUuid(TEXT) UUID id, String name, @Nullable @FK City city,
                       @Nullable @DbUuid(BINARY) UUID token) implements Entity<UUID> {}

    @DbTable("uuid_user")
    public record UserOfCity(@PK(generation = NONE) @DbUuid(TEXT) UUID id, String name, @Nullable @FK Ref<City> city)
            implements Entity<UUID> {}

    public record VisitId(@DbUuid(TEXT) UUID userId, @DbUuid(BINARY) UUID cityId) {}

    @DbTable("uuid_visit")
    public record Visit(@PK(generation = NONE) VisitId id, int visits) implements Entity<VisitId> {}

    @DbTable("uuid_note")
    public record Note(@PK(generation = NONE) Integer id, @FK Ref<Visit> visit) implements Entity<Integer> {}

    @ProjectionOf(User.class)
    public record UserView(@PK UUID id, String name) implements Projection<UUID> {}

    @ProjectionOf(City.class)
    public record CityView(@PK UUID id, String name, List<UserView> users) implements Projection<UUID> {}

    @ProjectionOf(City.class)
    public record CityJoined(@PK UUID id, String name, @Projected(joined = true) List<UserView> users)
            implements Projection<UUID> {}

    private DataSource dataSource;
    private ORMTemplate orm;

    /** The column type for the 16 bytes of a UUID. */
    protected abstract String binaryType();

    /** The column type for a UUID as a text. */
    protected String textType() {
        return "VARCHAR(36)";
    }

    @BeforeEach
    final void prepare(DataSource dataSource) throws SQLException {
        this.dataSource = dataSource;
        this.orm = ORMTemplate.of(dataSource);
        dropTables();
        String binary = binaryType();
        String text = textType();
        execute("CREATE TABLE uuid_city (id %s NOT NULL PRIMARY KEY, name VARCHAR(40) NOT NULL)".formatted(binary));
        execute("CREATE TABLE uuid_user (id %s NOT NULL PRIMARY KEY, name VARCHAR(40) NOT NULL, city_id %s, token %2$s, FOREIGN KEY (city_id) REFERENCES uuid_city (id))"
                .formatted(text, binary));
        execute("CREATE TABLE uuid_visit (user_id %s NOT NULL, city_id %s NOT NULL, visits INTEGER NOT NULL, PRIMARY KEY (user_id, city_id))"
                .formatted(text, binary));
        execute("CREATE TABLE uuid_note (id INTEGER NOT NULL PRIMARY KEY, user_id %s NOT NULL, city_id %s NOT NULL, FOREIGN KEY (user_id, city_id) REFERENCES uuid_visit (user_id, city_id))"
                .formatted(text, binary));
    }

    @AfterEach
    final void dropTables() {
        // Not every dialect spells the drop conditionally: Oracle has no DROP TABLE IF EXISTS.
        for (var table : List.of("uuid_note", "uuid_visit", "uuid_user", "uuid_city")) {
            try {
                execute("DROP TABLE " + table);
            } catch (SQLException ignored) {
                // The table was not there to drop.
            }
        }
    }

    private void execute(String sql) throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    /** Returns a UUID whose first byte is above 127 for an odd number, which is negative as a signed byte. */
    private static UUID uuid(int number) {
        return new UUID((number % 2 == 0 ? 0x10L : 0xF0L) << 56 | number << 16 | 0x4000L, 0x8000_0000_0000_0000L | number);
    }

    private static byte[] bytes(UUID uuid) {
        return ByteBuffer.allocate(16).putLong(uuid.getMostSignificantBits()).putLong(uuid.getLeastSignificantBits()).array();
    }

    private static City city(int number) {
        return new City(uuid(number), "City " + number);
    }

    private static User user(int number, @Nullable City city) {
        return new User(uuid(100 + number), "User " + number, city, city == null ? null : uuid(200 + number));
    }

    private static Metamodel<City, UUID> cityId() {
        return Metamodel.of(City.class, "id");
    }

    @Test
    public void theSchemaIsAccepted() {
        assertEquals(List.of(), SchemaValidator.of(dataSource).validate(List.of(City.class, User.class, UserOfCity.class,
                Visit.class, Note.class, UserView.class, CityView.class, CityJoined.class)));
    }

    @Test
    public void aKeyIsStoredInItsForm() throws SQLException {
        var city = city(1);
        orm.entity(City.class).insert(city);
        orm.entity(User.class).insert(user(1, city));
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement();
             var resultSet = statement.executeQuery("SELECT u.id, u.city_id, u.token FROM uuid_user u")) {
            assertTrue(resultSet.next());
            assertEquals(uuid(101).toString(), resultSet.getString(1));
            assertArrayEquals(bytes(uuid(1)), resultSet.getBytes(2));
            assertArrayEquals(bytes(uuid(201)), resultSet.getBytes(3));
        }
    }

    @Test
    public void aLiteralHasTheBytesOfTheKey() throws SQLException {
        orm.entity(City.class).insert(List.of(city(1), city(2)));
        String sql = "SELECT name FROM uuid_city WHERE id = " + orm.dialect().toBinaryLiteral(bytes(uuid(1)));
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement();
             var resultSet = statement.executeQuery(sql)) {
            assertTrue(resultSet.next());
            assertEquals("City 1", resultSet.getString(1));
        }
    }

    @Test
    public void rowsAreFoundUpdatedAndRemovedByTheirKey() {
        var cities = orm.entity(City.class);
        cities.insert(List.of(city(1), city(2), city(3)));
        cities.update(new City(uuid(2), "Changed"));
        cities.update(List.of(new City(uuid(1), "One"), new City(uuid(3), "Three")));
        assertEquals("Changed", cities.getById(uuid(2)).name());
        assertEquals("Three", cities.getById(uuid(3)).name());
        cities.remove(new City(uuid(1), "One"));
        cities.removeById(uuid(2));
        assertEquals(List.of(uuid(3)), cities.select().getResultList().stream().map(City::id).toList());

        var users = orm.entity(User.class);
        users.insert(List.of(user(1, null), user(2, null)));
        users.update(new User(uuid(101), "Changed", null, uuid(9)));
        assertEquals(new User(uuid(101), "Changed", null, uuid(9)), users.getById(uuid(101)));
        users.removeById(uuid(101));
        assertEquals(List.of(user(2, null)), users.select().getResultList());
    }

    @Test
    public void aNullIsWritten() {
        orm.entity(City.class).insert(city(1));
        var users = orm.entity(User.class);
        users.insert(user(1, null));
        users.insert(List.of(user(2, null), user(3, city(1))));
        users.upsert(user(4, null));
        users.upsert(List.of(user(5, null), user(6, city(1))));
        users.update(user(3, null));
        users.update(List.of(user(4, city(1)), user(6, null)));
        var token = Metamodel.<User, UUID>of(User.class, "token");
        users.update().set(token, (UUID) null).where(uuid(104)).executeUpdate();
        assertEquals(List.of(uuid(104)), users.select().getResultList().stream()
                .filter(user -> user.city() != null).map(User::id).toList());
        assertTrue(users.select().getResultList().stream().allMatch(user -> user.token() == null));
        users.update().set(token, uuid(7)).where(uuid(104)).executeUpdate();
        assertEquals(uuid(7), users.getById(uuid(104)).token());
    }

    @Test
    public void anUpsertInsertsAndUpdates() {
        var cities = orm.entity(City.class);
        cities.upsert(city(1));
        cities.upsert(new City(uuid(1), "Changed"));
        assertEquals(List.of(new City(uuid(1), "Changed")), cities.select().getResultList());
        cities.upsert(List.of(city(1), city(2)));
        assertEquals(new HashSet<>(List.of(city(1), city(2))), new HashSet<>(cities.select().getResultList()));

        var users = orm.entity(User.class);
        users.upsert(List.of(user(1, city(1)), user(2, null)));
        users.upsert(List.of(user(1, city(2)), user(2, city(2))));
        assertEquals(new HashSet<>(List.of(user(1, city(2)), user(2, city(2)))), new HashSet<>(users.select().getResultList()));

        var visits = orm.entity(Visit.class);
        var id = new VisitId(uuid(101), uuid(1));
        visits.upsert(new Visit(id, 1));
        visits.upsert(new Visit(id, 2));
        assertEquals(List.of(new Visit(id, 2)), visits.select().getResultList());
    }

    @Test
    public void aListOfKeysFindsItsRows() {
        var all = IntStream.rangeClosed(1, 9).mapToObj(AbstractUuidFormConformanceTest::city).toList();
        orm.entity(City.class).insert(all);
        for (int size : new int[]{1, 2, 5, 9}) {
            var expected = new HashSet<>(all.subList(0, size));
            var ids = expected.stream().map(City::id).toList();
            assertEquals(expected, new HashSet<>(orm.entity(City.class).findAllById(ids)));
            assertEquals(expected, new HashSet<>(orm.entity(City.class).select().where(cityId(), IN, ids).getResultList()));
        }
        var users = orm.entity(User.class);
        users.insert(List.of(user(1, null), user(2, null), user(3, null)));
        assertEquals(new HashSet<>(List.of(user(1, null), user(3, null))),
                new HashSet<>(users.findAllById(List.of(uuid(101), uuid(103)))));
    }

    @Test
    public void aForeignKeyFollowsTheKeyItRefersTo() {
        orm.entity(City.class).insert(List.of(city(1), city(2)));
        var users = orm.entity(User.class);
        users.insert(List.of(user(1, city(1)), user(2, city(2)), user(3, null)));
        assertEquals(user(1, city(1)), users.getById(uuid(101)));
        assertNull(users.getById(uuid(103)).city());
        var path = Metamodel.<User, City>of(User.class, "city");
        assertEquals(List.of(user(2, city(2))), users.select().where(path, EQUALS, city(2)).getResultList());
        var name = Metamodel.<User, String>of(User.class, "city.name");
        assertEquals(List.of(user(1, city(1))), users.select().where(name, EQUALS, "City 1").getResultList());

        var refs = orm.entity(UserOfCity.class);
        var ref = refs.getById(uuid(102)).city();
        assertEquals(Ref.of(City.class, uuid(2)), ref);
        assertEquals(city(2), ref.fetch());
        assertEquals(List.of(city(2)), orm.entity(City.class).findAllByRef(List.of(ref)));
    }

    @Test
    public void aCompoundKeyKeepsTheFormOfEachComponent() {
        var visits = orm.entity(Visit.class);
        var all = List.of(new Visit(new VisitId(uuid(101), uuid(1)), 1), new Visit(new VisitId(uuid(101), uuid(2)), 2),
                new Visit(new VisitId(uuid(102), uuid(1)), 3));
        visits.insert(all);
        assertEquals(all.get(1), visits.getById(all.get(1).id()));
        assertEquals(new HashSet<>(all.subList(0, 2)), new HashSet<>(visits.findAllById(List.of(all.get(0).id(), all.get(1).id()))));
        visits.update(new Visit(all.get(2).id(), 4));
        assertEquals(4, visits.getById(all.get(2).id()).visits());

        orm.entity(Note.class).insert(new Note(1, Ref.of(Visit.class, all.getFirst().id())));
        assertEquals(all.getFirst(), orm.entity(Note.class).getById(1).visit().fetch());
    }

    @Test
    public void aScrollOverTheKeyVisitsEveryRowOnce() {
        var all = IntStream.rangeClosed(1, 10).mapToObj(AbstractUuidFormConformanceTest::city).toList();
        orm.entity(City.class).insert(all);
        var request = Scrollable.of(Metamodel.key(cityId()), 3);
        var visited = new ArrayList<UUID>();
        var window = orm.entity(City.class).select().scroll(request);
        window.content().forEach(city -> visited.add(city.id()));
        while (window.hasNext()) {
            window = orm.entity(City.class).select().scroll(request.from(window.nextCursor()));
            window.content().forEach(city -> visited.add(city.id()));
        }
        // The bytes are in the order of the text.
        assertEquals(all.stream().map(City::id).sorted(Comparator.comparing(UUID::toString)).toList(), visited);
    }

    @Test
    public void aProjectionReadsItsListByTheKey() {
        orm.entity(City.class).insert(List.of(city(1), city(2), city(3)));
        orm.entity(User.class).insert(List.of(user(1, city(1)), user(2, city(1)), user(3, city(2))));
        var expected = List.of(List.of(), List.of("User 1", "User 2"), List.of("User 3")).stream().collect(toSet());
        assertEquals(expected, orm.projection(CityView.class).select().getResultList().stream()
                .map(view -> view.users().stream().map(UserView::name).sorted().toList()).collect(toSet()));
        assertEquals(expected, orm.projection(CityJoined.class).select().getResultList().stream()
                .map(view -> view.users().stream().map(UserView::name).sorted().toList()).collect(toSet()));
        assertEquals("City 2", orm.projection(CityView.class).getById(uuid(2)).name());
        assertEquals("User 3", orm.projection(UserView.class).getById(uuid(103)).name());
    }

    @Test
    public void aWriteSetWritesWhatRefersToEachOther() {
        var city = city(1);
        orm.writeSet().insert(List.of(user(1, city), city));
        assertEquals(List.of(user(1, city)), orm.entity(User.class).select().getResultList());
    }
}
