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
package st.orm.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.EnumType.ORDINAL;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.Operator.EQUALS;
import static st.orm.core.template.SqlInterceptor.observe;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import st.orm.Convert;
import st.orm.Converter;
import st.orm.DbColumn;
import st.orm.DbEnum;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.Projected;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.Ref;
import st.orm.SqlFunction;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.PreparedStatementTemplate;

/**
 * A projection reads the table and the columns of the entity it names, whatever they are called and however their
 * values are converted, by itself and as the element of a list.
 */
public class ProjectionOfIntegrationTest {

    public enum Genre { FICTION, SCIENCE }

    public record Money(BigDecimal amount) {}

    public static class MoneyConverter implements Converter<BigDecimal, Money> {
        @Override
        public BigDecimal toDatabase(@Nullable Money value) {
            return value == null ? null : value.amount();
        }

        @Override
        public Money fromDatabase(@Nullable BigDecimal value) {
            return value == null ? null : new Money(value);
        }
    }

    public static class TextConverter implements Converter<BigDecimal, String> {
        @Override
        public BigDecimal toDatabase(@Nullable String value) {
            return value == null ? null : new BigDecimal(value);
        }

        @Override
        public String fromDatabase(@Nullable BigDecimal value) {
            return value == null ? null : value.toPlainString();
        }
    }

    public record Name(@DbColumn("given_name") String first, @DbColumn("family_name") String last) {}

    @DbTable("writers")
    public record Author(@PK("writer_key") Integer id, Name name) implements Entity<Integer> {}

    @DbTable("books")
    public record Book(@PK(value = "isbn", generation = NONE) UUID id,
                       @DbColumn("book_title") String title,
                       @FK("written_by") Ref<Author> author,
                       @Convert(converter = MoneyConverter.class) Money price,
                       @DbEnum(ORDINAL) @DbColumn("kind") Genre genre,
                       LocalDate published,
                       LocalDateTime printed,
                       Instant updated,
                       byte[] cover,
                       @Nullable String subtitle) implements Entity<UUID> {}

    @ProjectionOf(Author.class)
    public record AuthorName(@PK Integer id, Name name) implements Projection<Integer> {}

    @ProjectionOf(Book.class)
    public record BookView(@PK UUID id, String title, @FK AuthorName author, Money price, Genre genre,
                           LocalDate published, LocalDateTime printed, Instant updated, byte[] cover,
                           @Nullable String subtitle) implements Projection<UUID> {}

    /** Every value of a book, in another order and without its key and its foreign key. */
    @ProjectionOf(Book.class)
    public record BookValues(@Nullable String subtitle, byte[] cover, Instant updated, LocalDateTime printed,
                             LocalDate published, Genre genre, Money price, String title) implements Projection<UUID> {}

    @ProjectionOf(Author.class)
    public record AuthorView(@PK Integer id, List<BookValues> books) implements Projection<Integer> {}

    /** The projection reads the column of the entity through a converter of its own. */
    @ProjectionOf(Book.class)
    public record BookPrice(@PK UUID id, @Convert(converter = TextConverter.class) String price)
            implements Projection<UUID> {}

    private static final UUID FIRST = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID SECOND = UUID.fromString("00000000-0000-0000-0000-000000000002");

    private DataSource dataSource;
    private ORMTemplate orm;

    @BeforeEach
    void setUp() throws SQLException {
        dataSource = new DriverManagerDataSource("jdbc:h2:mem:projection_of;DB_CLOSE_DELAY=-1");
        execute("""
                DROP ALL OBJECTS;
                CREATE TABLE writers (writer_key INTEGER PRIMARY KEY, given_name VARCHAR(50) NOT NULL,
                    family_name VARCHAR(50) NOT NULL);
                CREATE TABLE books (isbn UUID PRIMARY KEY, book_title VARCHAR(50) NOT NULL,
                    written_by INTEGER NOT NULL REFERENCES writers (writer_key), price DECIMAL(12, 4) NOT NULL,
                    kind INTEGER NOT NULL, published DATE NOT NULL, printed TIMESTAMP(9) NOT NULL,
                    updated TIMESTAMP(9) NOT NULL, cover VARBINARY(10) NOT NULL, subtitle VARCHAR(50));
                INSERT INTO writers VALUES (1, 'Ursula', 'Le Guin'), (2, 'Mary', 'Shelley');
                """);
        orm = ORMTemplate.of(dataSource);
        orm.entity(Book.class).insert(List.of(
                new Book(SECOND, "Second", Ref.of(Author.class, 1), new Money(new BigDecimal("0.1000")), Genre.SCIENCE,
                        LocalDate.of(1969, 3, 1), LocalDateTime.of(1969, 3, 1, 23, 59, 59, 123456789),
                        Instant.parse("1969-12-31T23:59:59.999999999Z"), new byte[] {0, -1}, null),
                new Book(FIRST, "First", Ref.of(Author.class, 1), new Money(new BigDecimal("12345678.1234")),
                        Genre.FICTION, LocalDate.of(2024, 2, 29), LocalDateTime.of(2024, 3, 31, 2, 30),
                        Instant.parse("2024-03-31T01:30:00.000000001Z"), new byte[0], "Sub")));
    }

    private void execute(String script) throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute(script);
        }
    }

    @Test
    void projectionReadsTheColumnsOfItsEntity() {
        var book = orm.entity(Book.class).getById(SECOND);
        var view = orm.projection(BookView.class).getById(SECOND);
        assertEquals(book.title(), view.title());
        assertEquals(new AuthorName(1, new Name("Ursula", "Le Guin")), view.author());
        assertEquals(book.price(), view.price());
        assertEquals(book.genre(), view.genre());
        assertEquals(book.printed(), view.printed());
        assertEquals(book.updated(), view.updated());
        assertArrayEquals(book.cover(), view.cover());
        assertEquals(1, orm.projection(BookView.class).select()
                .where(ProjectionOfIntegrationTest_.BookView_.title, EQUALS, "First").getResultList().size());
    }

    @Test
    void valuesOfAListReadAsTheyDoByThemselves() {
        assertValues(orm.projection(AuthorView.class).getById(1).books());
        assertValues(orm.projection(AuthorView.class).select().distinct().where(1).getSingleResult().books());
        assertEquals(List.of(), orm.projection(AuthorView.class).getById(2).books());
    }

    private void assertValues(List<BookValues> books) {
        assertEquals(List.of("First", "Second"), books.stream().map(BookValues::title).toList());
        for (var value : books) {
            var book = orm.entity(Book.class).select()
                    .where(ProjectionOfIntegrationTest_.Book_.title, EQUALS, value.title()).getSingleResult();
            assertEquals(book.price(), value.price());
            assertEquals(book.genre(), value.genre());
            assertEquals(book.published(), value.published());
            assertEquals(book.printed(), value.printed());
            assertEquals(book.updated(), value.updated());
            assertArrayEquals(book.cover(), value.cover());
            assertEquals(book.subtitle(), value.subtitle());
        }
    }

    @Test
    void componentWithItsOwnValueMappingKeepsTheColumn() {
        var price = orm.projection(BookPrice.class).getById(FIRST);
        assertEquals("12345678.1234", price.price());
    }

    @Test
    void schemaValidationAcceptsProjectionsWithLists() {
        assertEquals(List.of(), orm.validateSchema(List.of(AuthorView.class, BookView.class, BookValues.class,
                BookPrice.class, AuthorName.class)));
    }

    @Test
    void nameResolversSeeTheEntity() throws SQLException {
        execute("""
                CREATE TABLE t_shelf (c_id INTEGER PRIMARY KEY, c_label VARCHAR(10) NOT NULL);
                CREATE TABLE t_slot (c_id INTEGER PRIMARY KEY, f_shelf INTEGER NOT NULL, c_label VARCHAR(10) NOT NULL);
                INSERT INTO t_shelf VALUES (1, 'top');
                INSERT INTO t_slot VALUES (5, 1, 'left');
                """);
        var seen = new ArrayList<Class<?>>();
        var resolved = PreparedStatementTemplate.of(dataSource)
                .withTableNameResolver(type -> {
                    seen.add(type.type());
                    return "t_" + type.type().getSimpleName().toLowerCase();
                })
                .withColumnNameResolver(field -> {
                    seen.add(field.declaringType());
                    return "c_" + field.name();
                })
                .withForeignKeyResolver((field, type) -> {
                    seen.add(field.declaringType());
                    return "f_" + field.name();
                })
                .toORM();
        assertEquals(new ShelfView(1, "top", List.of(new SlotView("left"))),
                resolved.projection(ShelfView.class).getById(1));
        assertEquals(List.of(), seen.stream().filter(type -> Projection.class.isAssignableFrom(type)).toList());
    }

    public record Shelf(@PK Integer id, String label) implements Entity<Integer> {}

    public record Slot(@PK Integer id, @FK Shelf shelf, String label) implements Entity<Integer> {}

    @ProjectionOf(Shelf.class)
    public record ShelfView(@PK Integer id, String label, List<SlotView> slots) implements Projection<Integer> {}

    @ProjectionOf(Slot.class)
    public record SlotView(String label) implements Projection<Integer> {}

    /** The primary key of the parent is a foreign key itself, and one with two columns. */
    @DbTable("passport")
    public record Passport(@PK(generation = NONE) @FK("writer") Author author, String number) implements Entity<Author> {}

    @DbTable("stamp")
    public record Stamp(@PK Integer id, @FK("passport") Passport passport, String country) implements Entity<Integer> {}

    public record RoomKey(int floor, int number) {}

    @DbTable("room")
    public record Room(@PK RoomKey id, String name) implements Entity<RoomKey> {}

    @DbTable("desk")
    public record Desk(@PK Integer id, @FK @DbColumn("room_floor") @DbColumn("room_number") Room room)
            implements Entity<Integer> {}

    @ProjectionOf(Stamp.class)
    public record StampView(@PK Integer id, String country) implements Projection<Integer> {}

    @ProjectionOf(Passport.class)
    public record PassportView(@PK @FK Ref<Author> author, List<StampView> stamps) implements Projection<Integer> {}

    @ProjectionOf(Passport.class)
    public record PassportWithAuthor(@PK @FK Author author, List<StampView> stamps) implements Projection<Integer> {}

    /** The key is an author with columns of its own, so the joined statement selects the key apart. */
    @ProjectionOf(Passport.class)
    public record PassportJoined(@PK @FK Author author,
                                 @Projected(through = Stamp.class, joined = true) List<StampView> stamps)
            implements Projection<Integer> {}

    @ProjectionOf(Desk.class)
    public record DeskView(@PK Integer id) implements Projection<Integer> {}

    @ProjectionOf(Room.class)
    public record RoomView(@PK RoomKey id, String name, List<DeskView> desks) implements Projection<RoomKey> {}

    @Test
    void primaryKeyThatIsAForeignKeyConnectsTheList() throws SQLException {
        execute("""
                CREATE TABLE passport (writer INTEGER PRIMARY KEY, number VARCHAR(10) NOT NULL);
                CREATE TABLE stamp (id INTEGER PRIMARY KEY, passport INTEGER NOT NULL, country VARCHAR(10) NOT NULL);
                INSERT INTO passport VALUES (1, 'A1'), (2, 'B2');
                INSERT INTO stamp VALUES (1, 2, 'NL'), (2, 2, 'BE');
                """);
        var byAuthor = orm.projection(PassportView.class).select()
                .orderBy(ProjectionOfIntegrationTest_.PassportView_.author).getResultList();
        assertEquals(List.of(List.of(), List.of(new StampView(1, "NL"), new StampView(2, "BE"))),
                byAuthor.stream().map(PassportView::stamps).toList());
        assertEquals(List.of(List.of(), List.of(new StampView(1, "NL"), new StampView(2, "BE"))),
                orm.projection(PassportWithAuthor.class).findAll().stream().map(PassportWithAuthor::stamps).toList());
        assertEquals(orm.projection(PassportWithAuthor.class).findAll().stream()
                        .map(passport -> new PassportJoined(passport.author(), passport.stamps())).toList(),
                orm.projection(PassportJoined.class).findAll());
        assertEquals(orm.projection(PassportWithAuthor.class).findAll(),
                orm.projection(PassportWithAuthor.class).select().distinct()
                        .orderBy(ProjectionOfIntegrationTest_.PassportWithAuthor_.author).getResultList());
    }

    @Test
    void compoundPrimaryKeyConnectsTheList() throws SQLException {
        execute("""
                CREATE TABLE room (floor INTEGER, number INTEGER, name VARCHAR(10) NOT NULL, PRIMARY KEY (floor, number));
                CREATE TABLE desk (id INTEGER PRIMARY KEY, room_floor INTEGER NOT NULL, room_number INTEGER NOT NULL);
                INSERT INTO room VALUES (1, 1, 'a'), (1, 2, 'b'), (2, 1, 'c');
                INSERT INTO desk VALUES (1, 2, 1), (2, 1, 2), (3, 2, 1);
                """);
        var expected = List.of(
                new RoomView(new RoomKey(1, 1), "a", List.of()),
                new RoomView(new RoomKey(1, 2), "b", List.of(new DeskView(2))),
                new RoomView(new RoomKey(2, 1), "c", List.of(new DeskView(1), new DeskView(3))));
        assertEquals(expected, orm.projection(RoomView.class).findAll());
        var statements = new ArrayList<String>();
        var joined = observe(sql -> statements.add(sql.statement()), () -> orm.projection(RoomDesks.class).findAll());
        assertEquals(expected.stream().map(RoomView::desks).toList(), joined.stream().map(RoomDesks::desks).toList());
        assertEquals(1, statements.size());
    }

    @Test
    void functionOnACompoundKeyIsRefused() {
        var upper = SqlFunction.<RoomKey>of("upper");
        for (var query : List.<Supplier<?>>of(
                () -> orm.projection(RoomView.class).select()
                        .orderBy(upper.apply(ProjectionOfIntegrationTest_.RoomView_.id)).getResultList(),
                () -> orm.projection(RoomDesks.class).select()
                        .orderBy(upper.apply(ProjectionOfIntegrationTest_.RoomDesks_.id)).getResultList())) {
            var exception = assertThrows(PersistenceException.class, query::get);
            assertTrue(exception.getMessage().contains("which spans 2 columns. Name one of its fields instead."),
                    exception.getMessage());
        }
    }

    @ProjectionOf(Room.class)
    public record RoomDesks(@PK RoomKey id, @Projected(through = Desk.class, joined = true) List<DeskView> desks) implements Projection<RoomKey> {}

    @DbTable("country")
    public record Country(@PK(generation = NONE) String code, String name) implements Entity<String> {}

    @DbTable("town")
    public record Town(@PK Integer id, String name, @FK("country") Ref<Country> country) implements Entity<Integer> {}

    @ProjectionOf(Town.class)
    public record TownView(String name) implements Projection<Integer> {}

    @ProjectionOf(Country.class)
    public record CountryView(@PK String code, List<TownView> towns) implements Projection<String> {}

    @ProjectionOf(Country.class)
    public record CountryTowns(@PK String code, @Projected(through = Town.class, joined = true) List<TownView> towns) implements Projection<String> {}

    @Test
    void keyThatTheDatabaseMatchesLooselyIsJoinedOrReported() throws SQLException {
        execute("""
                CREATE TABLE country (code VARCHAR_IGNORECASE(2) PRIMARY KEY, name VARCHAR(20) NOT NULL);
                CREATE TABLE town (id INTEGER PRIMARY KEY, name VARCHAR(20) NOT NULL,
                    country VARCHAR_IGNORECASE(2) NOT NULL REFERENCES country (code));
                INSERT INTO country VALUES ('NL', 'Netherlands');
                INSERT INTO town VALUES (1, 'The Hague', 'nl');
                """);
        assertEquals(List.of(new CountryTowns("NL", List.of(new TownView("The Hague")))),
                orm.projection(CountryTowns.class).findAll());
        // Read apart, the rows are assigned by their keys, which differ. A list that lacks the row would be wrong.
        var countries = orm.projection(CountryView.class);
        var exception = assertThrows(PersistenceException.class, countries::findAll);
        assertTrue(exception.getMessage().contains("CountryView.towns"), exception.getMessage());
        assertTrue(exception.getMessage().contains("'nl'"), exception.getMessage());
        assertTrue(exception.getMessage().contains("joined with @Projected"), exception.getMessage());
    }
}
