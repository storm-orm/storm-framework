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

import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.Operator.EQUALS;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import st.orm.DbColumn;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.Ref;
import st.orm.SqlTemplateException;
import st.orm.core.template.Column;
import st.orm.core.template.ORMTemplate;

/**
 * References to rows whose primary key is a foreign key. The reference that a query returns holds the value of its
 * column, which is the key at the end of the chain, and one that is made from a record holds the record of the key.
 */
public class ForeignKeyAsKeyIntegrationTest {

    public record Club(@PK Integer id, String name) implements Entity<Integer> {}

    /** A row whose key is a club, and a row whose key is such a row. */
    public record Badge(@PK(generation = NONE) @FK Club club, String color) implements Entity<Club> {}
    public record Polish(@PK(generation = NONE) @FK("club_id") Badge badge, String brand) implements Entity<Badge> {}

    public record Post(@PK(generation = NONE) Integer id, @Nullable @FK Ref<Badge> badge, @Nullable @FK("polish_id") Ref<Polish> polish,
                       String file) implements Entity<Integer> {}

    /** A row whose key is a reference to a club, and one that refers to it. */
    @DbTable("badge")
    public record ClubBadge(@PK(generation = NONE) @FK Ref<Club> club, String color) implements Entity<Ref<Club>> {}
    @DbTable("post")
    public record ClubPost(@PK(generation = NONE) Integer id, @Nullable @FK("badge_id") Ref<ClubBadge> badge) implements Entity<Integer> {}

    /** A key of more than one column, a row whose key is a foreign key to it, and a reference to that row. */
    public record SeatKey(@DbColumn("line") int line, @DbColumn("number") int number) {}
    public record Seat(@PK(generation = NONE) SeatKey id, String color) implements Entity<SeatKey> {}
    public record Cushion(@PK(generation = NONE) @FK Seat seat, String color) implements Entity<Seat> {}
    public record Repair(@PK(generation = NONE) Integer id, @Nullable @FK Ref<Cushion> cushion, String note) implements Entity<Integer> {}

    /** A key that is a row of an id and a reference, which are as many columns as the row has components. */
    public record Member(@PK(generation = NONE) Integer id, @Nullable @FK("sponsor_id") Ref<Club> sponsor) implements Entity<Integer> {}
    public record Locker(@PK(generation = NONE) @FK Member member, String code) implements Entity<Member> {}
    public record Towel(@PK(generation = NONE) Integer id, @Nullable @FK("member_id") Locker locker) implements Entity<Integer> {}
    public record TowelRef(@PK(generation = NONE) Integer id, @Nullable @FK("member_id") Ref<Locker> locker) implements Entity<Integer> {}

    private ORMTemplate orm;

    @BeforeEach
    void setUp() throws SQLException {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:foreign_key_as_key;DB_CLOSE_DELAY=-1");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("""
                    DROP ALL OBJECTS;
                    CREATE TABLE club (id INTEGER PRIMARY KEY, name VARCHAR(10) NOT NULL);
                    CREATE TABLE badge (club_id INTEGER PRIMARY KEY REFERENCES club (id), color VARCHAR(10) NOT NULL);
                    CREATE TABLE polish (club_id INTEGER PRIMARY KEY REFERENCES badge (club_id), brand VARCHAR(10) NOT NULL);
                    CREATE TABLE post (id INTEGER PRIMARY KEY, badge_id INTEGER REFERENCES badge (club_id),
                        polish_id INTEGER REFERENCES polish (club_id), file VARCHAR(10) NOT NULL);
                    CREATE TABLE seat (line INTEGER, number INTEGER, color VARCHAR(10) NOT NULL, PRIMARY KEY (line, number));
                    CREATE TABLE cushion (line INTEGER, number INTEGER, color VARCHAR(10) NOT NULL, PRIMARY KEY (line, number));
                    CREATE TABLE repair (id INTEGER PRIMARY KEY, line INTEGER, number INTEGER, note VARCHAR(10) NOT NULL);
                    CREATE TABLE member (id INTEGER PRIMARY KEY, sponsor_id INTEGER);
                    CREATE TABLE locker (member_id INTEGER PRIMARY KEY, code VARCHAR(10) NOT NULL);
                    CREATE TABLE towel (id INTEGER PRIMARY KEY, member_id INTEGER);
                    CREATE TABLE towel_ref (id INTEGER PRIMARY KEY, member_id INTEGER);
                    INSERT INTO member VALUES (1, 2), (2, NULL);
                    INSERT INTO locker VALUES (1, 'x'), (2, 'y');
                    INSERT INTO towel VALUES (1, 1), (2, 2), (3, NULL);
                    INSERT INTO towel_ref VALUES (1, 1), (2, 2), (3, NULL);
                    INSERT INTO club VALUES (1, 'red'), (2, 'blue');
                    INSERT INTO badge VALUES (1, 'gold'), (2, 'silver');
                    INSERT INTO polish VALUES (2, 'shiny');
                    INSERT INTO post VALUES (1, 1, NULL, 'a.png'), (2, NULL, 2, 'b.png'), (3, NULL, NULL, 'c.png');
                    INSERT INTO seat VALUES (3, 4, 'green');
                    INSERT INTO cushion VALUES (3, 4, 'white');
                    INSERT INTO repair VALUES (7, 3, 4, 'loose'), (8, NULL, NULL, 'gone'), (9, 3, NULL, 'half');
                    """);
        }
        orm = ORMTemplate.of(dataSource);
    }

    /** The values of the foreign key columns that a record is written with. */
    private <E extends Entity<Integer>> List<Object> keys(E record, Class<E> type) throws SqlTemplateException {
        var model = orm.model(type);
        var keys = new ArrayList<>();
        model.forEachValue(model.columns().stream().filter(Column::foreignKey).toList(), record, (column, value) -> keys.add(value));
        return keys;
    }

    @Test
    void entityIsWrittenWithTheReferencesItWasReadWith() throws SqlTemplateException {
        var posts = orm.entity(Post.class);
        for (var post : posts.findAll()) {
            var changed = new Post(post.id(), post.badge(), post.polish(), "new.png");
            posts.update(changed);
            assertEquals(changed, posts.getById(post.id()));
            posts.insert(new Post(post.id() + 10, post.badge(), post.polish(), "copy.png"));
            assertEquals(keys(post, Post.class), keys(posts.getById(post.id() + 10), Post.class));
        }
    }

    @Test
    void referenceHoldsTheSameKeyWhetherItIsReadOrMade() throws SqlTemplateException {
        var club = new Club(1, "red");
        var badge = new Badge(club, "gold");
        var blue = new Badge(new Club(2, "blue"), "silver");
        var read = orm.entity(Post.class).findAll();
        assertEquals(keys(read.get(0), Post.class), keys(new Post(1, Ref.of(badge), null, "a.png"), Post.class));
        assertEquals(keys(read.get(0), Post.class), keys(new Post(1, Ref.of(Badge.class, club), null, "a.png"), Post.class));
        assertEquals(keys(read.get(1), Post.class), keys(new Post(2, null, Ref.of(new Polish(blue, "shiny")), "b.png"), Post.class));
        assertEquals(keys(read.get(1), Post.class), keys(new Post(2, null, Ref.of(Polish.class, blue), "b.png"), Post.class));
    }

    @Test
    void referenceWithAKeyOfMoreColumnsIsWritten() throws SqlTemplateException {
        var seat = new Seat(new SeatKey(3, 4), "green");
        assertEquals(List.of(3, 4), keys(new Repair(1, Ref.of(new Cushion(seat, "white")), "torn"), Repair.class));
        assertEquals(List.of(3, 4), keys(new Repair(1, Ref.of(Cushion.class, seat), "torn"), Repair.class));
        assertEquals(List.of(3, 4), keys(new Repair(1, Ref.of(Cushion.class, seat.id()), "torn"), Repair.class));
    }

    /** One value is not a key of two columns, so it is refused and not written to both. */
    @Test
    void referenceWithAValueThatIsNoKeyIsRefused() {
        assertThrows(PersistenceException.class,
                () -> orm.entity(Repair.class).insert(new Repair(2, Ref.of(Cushion.class, 3), "torn")));
    }

    @Test
    void referenceIsReadWithTheRowThatRefersToIt() {
        var badge = new Badge(new Club(1, "red"), "gold");
        Metamodel<Post, Badge> path = Metamodel.of(Post.class, "badge");
        Metamodel<Post, String> name = Metamodel.of(Post.class, "badge.club.name");
        var posts = orm.entity(Post.class).select().fetch(path).orderBy(Metamodel.of(Post.class, "id")).getResultList();
        assertEquals(badge, posts.get(0).badge().getOrNull());
        assertNull(posts.get(1).badge());
        var found = orm.entity(Post.class).select().fetch(path).where(name, EQUALS, "red").getSingleResult();
        assertEquals(badge, found.badge().getOrNull());
        assertEquals(1, orm.entity(Post.class).select().where(name, EQUALS, "red").getSingleResult().id());
        assertEquals(badge, orm.entity(Post.class).getById(1).badge().fetch());
        assertEquals(new Polish(new Badge(new Club(2, "blue"), "silver"), "shiny"), orm.entity(Post.class).getById(2).polish().fetch());
    }

    /** A key that is a reference is read as such, or with the row it refers to, whichever way the path is written. */
    @Test
    void keyThatIsAReferenceIsReadWithTheRowThatRefersToIt() {
        Metamodel<ClubPost, ClubBadge> badge = Metamodel.of(ClubPost.class, "badge");
        Metamodel<ClubPost, Club> club = Metamodel.of(ClubPost.class, "badge.club");
        var posts = orm.entity(ClubPost.class);
        var read = requireNonNull(posts.getById(1).badge());
        assertEquals("gold", read.fetch().color());
        var badgeOnly = requireNonNull(posts.select().fetch(badge).where(1).getSingleResult().badge());
        assertEquals(read, badgeOnly);
        assertEquals("gold", requireNonNull(badgeOnly.getOrNull()).color());
        assertNull(badgeOnly.getOrNull().club().getOrNull());
        for (var query : List.of(posts.select().fetch(club), posts.select().fetch(ForeignKeyAsKeyIntegrationTest_.ClubPost_.badge.club))) {
            var withClub = requireNonNull(query.where(1).getSingleResult().badge());
            assertEquals(read, withClub);
            assertEquals("red", requireNonNull(requireNonNull(withClub.getOrNull()).club().getOrNull()).name());
        }
        var red = orm.entity(Club.class).getById(1);
        assertEquals(1, posts.select().where(club, EQUALS, red).getResultList().size());
        assertEquals(1, posts.select().where(Metamodel.<ClubPost, String>of(ClubPost.class, "badge.club.name"), EQUALS, "red").getResultList().size());
    }

    /** A reference without a value in each of the columns of its key refers to no row. */
    @Test
    void referenceWithAKeyOfMoreColumnsIsRead() throws SqlTemplateException {
        var repairs = orm.entity(Repair.class);
        var loose = repairs.getById(7);
        assertEquals(new SeatKey(3, 4), requireNonNull(loose.cushion()).id());
        assertEquals("white", loose.cushion().fetch().color());
        assertNull(repairs.getById(8).cushion());
        assertNull(repairs.getById(9).cushion());
        repairs.update(new Repair(8, loose.cushion(), "found"));
        assertEquals(loose.cushion(), repairs.getById(8).cushion());
        assertEquals(keys(loose, Repair.class), keys(repairs.getById(8), Repair.class));
    }

    @Test
    void referenceWithAKeyOfMoreColumnsIsReadWithItsRow() {
        Metamodel<Repair, Cushion> path = Metamodel.of(Repair.class, "cushion");
        var repair = orm.entity(Repair.class).select().fetch(path).where(7).getSingleResult();
        assertEquals("green", requireNonNull(requireNonNull(repair.cushion()).getOrNull()).seat().color());
        assertEquals(new SeatKey(3, 4), repair.cushion().id());
    }

    @Test
    void keyThatIsARowWithAReferenceIsRead() {
        var towels = orm.entity(Towel.class).select().orderBy(Metamodel.of(Towel.class, "id")).getResultList();
        assertEquals(List.of(1, 2, 3), towels.stream().map(Towel::id).toList());
        var member = requireNonNull(towels.get(0).locker()).member();
        assertEquals("blue", requireNonNull(member.sponsor()).fetch().name());
        assertNull(requireNonNull(towels.get(1).locker()).member().sponsor());
        assertNull(towels.get(2).locker());
        Metamodel<TowelRef, Locker> path = Metamodel.of(TowelRef.class, "locker");
        var refs = orm.entity(TowelRef.class).select().fetch(path).orderBy(Metamodel.of(TowelRef.class, "id")).getResultList();
        assertEquals("x", requireNonNull(requireNonNull(refs.get(0).locker()).getOrNull()).code());
        assertEquals(1, requireNonNull(refs.get(0).locker()).id());
        assertNull(refs.get(2).locker());
    }
}
