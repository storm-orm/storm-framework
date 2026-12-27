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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.Operator.EQUALS;
import static st.orm.core.template.SqlInterceptor.observe;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.jspecify.annotations.NullUnmarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import st.orm.Data;
import st.orm.DbColumn;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.ProjectionQuery;
import st.orm.Ref;
import st.orm.Scrollable;
import st.orm.UK;
import st.orm.core.spi.Providers;
import st.orm.core.template.ORMTemplate;

/**
 * A component of a projection is a key when the component of its source is, so a projection that leaves out {@link PK},
 * {@link FK} and {@link UK} is read by the same statements, into the same values, as one that repeats them.
 */
public class ProjectionKeysIntegrationTest {

    @DbTable("clubs")
    public record Club(@PK("club_key") Integer id, @UK @DbColumn("club_code") String code,
                       @Nullable @UK String motto) implements Entity<Integer> {}

    public record MemberKey(@DbColumn("series") int series, @DbColumn("number") int number) {}

    @DbTable("members")
    public record Member(@PK(generation = NONE) MemberKey id, String name, @FK("plays_for") Club club,
                         @Nullable @FK("trained_by") Ref<Club> trainer) implements Entity<MemberKey> {}

    @DbTable("badges")
    public record Badge(@PK(generation = NONE) @FK("club") Club club, String color) implements Entity<Club> {}

    @ProjectionOf(Club.class)
    public record ClubPlain(Integer id, String code, @Nullable String motto) implements Projection<Integer> {}

    @ProjectionOf(Club.class)
    public record ClubMarked(@PK Integer id, @UK String code, @Nullable @UK String motto) implements Projection<Integer> {}

    @ProjectionOf(Member.class)
    public record MemberPlain(MemberKey id, String name, ClubPlain club, @Nullable Ref<ClubPlain> trainer)
            implements Projection<MemberKey> {}

    @ProjectionOf(Member.class)
    public record MemberMarked(@PK MemberKey id, String name, @FK ClubMarked club, @Nullable @FK Ref<ClubMarked> trainer)
            implements Projection<MemberKey> {}

    @ProjectionOf(Badge.class)
    public record BadgePlain(ClubPlain club, String color) implements Projection<Integer> {}

    @ProjectionOf(Badge.class)
    public record BadgeMarked(@PK @FK ClubMarked club, String color) implements Projection<Integer> {}

    @ProjectionOf(Member.class)
    public record MemberName(String name) implements Data {}

    @ProjectionOf(Badge.class)
    public record BadgeColor(String color) implements Data {}

    @ProjectionOf(Club.class)
    public record ClubPlainView(Integer id, String code, List<BadgeColor> motto)
            implements Projection<Integer> {}

    @ProjectionOf(Club.class)
    public record ClubMarkedView(@PK Integer id, String code, List<BadgeColor> motto)
            implements Projection<Integer> {}

    /** The source is a query, whose keys only its projection declares. */
    @ProjectionQuery("SELECT plays_for, COUNT(*) AS members FROM members GROUP BY plays_for")
    public record ClubSize(@PK @FK("plays_for") Club club, int members) implements Projection<Integer> {}

    @ProjectionOf(ClubSize.class)
    public record ClubSizePlain(Ref<Club> club, int members) implements Projection<Integer> {}

    /** Classes whose types say nothing about null values, so that only the primary key is required. */
    @NullUnmarked
    @ProjectionQuery("SELECT CAST(NULL AS INTEGER) AS id, 'red' AS code")
    public record Unidentified(@PK Integer id, String code) implements Projection<Integer> {}

    @NullUnmarked
    @ProjectionOf(Unidentified.class)
    public record UnidentifiedPlain(Integer id, String code) implements Projection<Integer> {}

    @NullUnmarked
    @ProjectionOf(Unidentified.class)
    public record UnidentifiedMarked(@PK Integer id, String code) implements Projection<Integer> {}

    private final List<String> statements = new ArrayList<>();
    private ORMTemplate orm;

    @BeforeEach
    void setUp() throws SQLException {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:projection_keys;DB_CLOSE_DELAY=-1");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("""
                    DROP ALL OBJECTS;
                    CREATE TABLE clubs (club_key INTEGER PRIMARY KEY, club_code VARCHAR(10) NOT NULL UNIQUE, motto VARCHAR(10) UNIQUE);
                    CREATE TABLE members (series INTEGER, number INTEGER, name VARCHAR(10) NOT NULL,
                        plays_for INTEGER NOT NULL REFERENCES clubs (club_key), trained_by INTEGER REFERENCES clubs (club_key),
                        PRIMARY KEY (series, number));
                    CREATE TABLE badges (club INTEGER PRIMARY KEY REFERENCES clubs (club_key), color VARCHAR(10) NOT NULL);
                    INSERT INTO clubs VALUES (1, 'red', 'up'), (2, 'blue', NULL), (3, 'green', NULL);
                    INSERT INTO members VALUES (1, 1, 'Ann', 1, 2), (1, 2, 'Bob', 1, NULL), (2, 1, 'Cas', 2, NULL);
                    INSERT INTO badges VALUES (1, 'gold'), (2, 'silver');
                    """);
        }
        orm = ORMTemplate.of(dataSource);
    }

    private static ClubMarked marked(ClubPlain club) {
        return new ClubMarked(club.id(), club.code(), club.motto());
    }

    private static MemberMarked marked(MemberPlain member) {
        return new MemberMarked(member.id(), member.name(), marked(member.club()), member.trainer() == null
                ? null
                : Ref.of(ClubMarked.class, (Integer) member.trainer().id()));
    }

    /** Runs a read and returns its result, with the statements that differ by the names of the projections alone. */
    private <T> T read(Function<ORMTemplate, T> query) {
        statements.clear();
        return observe(sql -> statements.add(sql.statement().replaceAll("\\bcm\\b|\\bcp\\b", "c")
                .replaceAll("\\bmm\\b|\\bmp\\b", "m").replaceAll("\\bbm\\b|\\bbp\\b", "b")
                .replaceAll("\\bcmv\\b|\\bcpv\\b", "cv")), () -> query.apply(orm));
    }

    private <P, M> void assertSame(Function<ORMTemplate, P> plain, Function<ORMTemplate, M> marked, Function<P, M> convert) {
        var values = convert.apply(read(plain));
        var plainStatements = List.copyOf(statements);
        assertEquals(read(marked), values);
        assertFalse(statements.isEmpty());
        assertEquals(statements, plainStatements);
    }

    @Test
    void primaryKeyIsFoundByTheRepository() {
        assertSame(orm -> orm.projection(ClubPlain.class).getById(1), orm -> orm.projection(ClubMarked.class).getById(1),
                ProjectionKeysIntegrationTest::marked);
        assertSame(orm -> orm.projection(ClubPlain.class).findAllById(List.of(1, 3)),
                orm -> orm.projection(ClubMarked.class).findAllById(List.of(1, 3)),
                clubs -> clubs.stream().map(ProjectionKeysIntegrationTest::marked).toList());
        assertSame(orm -> orm.projection(MemberPlain.class).getById(new MemberKey(1, 1)),
                orm -> orm.projection(MemberMarked.class).getById(new MemberKey(1, 1)),
                ProjectionKeysIntegrationTest::marked);
        assertTrue(orm.projection(MemberPlain.class).existsById(new MemberKey(2, 1)));
        assertFalse(orm.projection(MemberPlain.class).existsById(new MemberKey(2, 2)));
    }

    @Test
    void primaryKeyIsRequired() {
        for (var type : List.of(Unidentified.class, UnidentifiedMarked.class, UnidentifiedPlain.class)) {
            var exception = assertThrows(PersistenceException.class, () -> orm.projection(type).findAll());
            assertTrue(exception.getMessage().contains("Database returned NULL for non-nullable component '%s.id'".formatted(type.getSimpleName())),
                    exception.getMessage());
        }
    }

    @Test
    void foreignKeyIsJoinedOrKeptAsAReference() {
        assertSame(orm -> orm.entity(Member.class).select(MemberPlain.class).getResultList(),
                orm -> orm.entity(Member.class).select(MemberMarked.class).getResultList(),
                members -> members.stream().map(ProjectionKeysIntegrationTest::marked).toList());
        assertTrue(statements.getFirst().contains("INNER JOIN clubs c ON m.plays_for = c.club_key"), statements::toString);
        var trainer = orm.projection(MemberPlain.class).getById(new MemberKey(1, 1)).trainer();
        assertEquals("blue", trainer.fetch().code());
    }

    @Test
    void primaryKeyThatIsAForeignKeyIsBoth() {
        assertSame(orm -> orm.projection(BadgePlain.class).getById(2), orm -> orm.projection(BadgeMarked.class).getById(2),
                badge -> new BadgeMarked(marked(badge.club()), badge.color()));
        assertEquals(List.of(new ClubSizePlain(Ref.of(Club.class, 1), 2), new ClubSizePlain(Ref.of(Club.class, 2), 1)),
                orm.projection(ClubSizePlain.class).findAllById(List.of(1, 2)));
    }

    /** A list may have the name of a unique column of the entity, and is no key by it. */
    @Test
    void listsAreReadByThePrimaryKey() {
        assertSame(orm -> orm.projection(ClubPlainView.class).findAll(), orm -> orm.projection(ClubMarkedView.class).findAll(),
                clubs -> clubs.stream().map(club -> new ClubMarkedView(club.id(), club.code(), club.motto())).toList());
        assertEquals(List.of(new BadgeColor("gold")), orm.projection(ClubPlainView.class).getById(1).motto());
    }

    @Test
    void conditionsTakeTheRecordAndTheIdOfAProjection() {
        var club = orm.projection(ClubPlain.class).getById(1);
        assertEquals(1, Providers.getORMReflection().getId(club));
        assertEquals(2, orm.selectFrom(MemberPlain.class)
                .where(ProjectionKeysIntegrationTest_.MemberPlain_.club, EQUALS, club).getResultCount());
        assertEquals(List.of(club), orm.projection(ClubPlain.class).select().where(club).getResultList());
        var name = assertThrows(PersistenceException.class, () -> Providers.getORMReflection().getId(new MemberName("Ann")));
        assertEquals("No PK found for %s.".formatted(MemberName.class.getName()), name.getMessage());
    }

    /** A unique key of the entity orders a scroll, and finds a row, in the projection as well. */
    @Test
    void uniqueKeyIsAKeyInTheMetamodel() {
        Metamodel.Key<ClubPlain, String> code = ProjectionKeysIntegrationTest_.ClubPlain_.code;
        assertEquals(List.of("blue", "green"), orm.projection(ClubPlain.class).scroll(Scrollable.of(code, 2)).content().stream()
                .map(ClubPlain::code).toList());
        assertEquals(3, orm.projection(ClubPlain.class).select()
                .where(ProjectionKeysIntegrationTest_.ClubPlain_.code, EQUALS, "green").getSingleResult().id());
        assertInstanceOf(Metamodel.Key.class, Metamodel.of(ClubPlain.class, "code"));
        assertInstanceOf(Metamodel.Key.class, Metamodel.of(ClubPlain.class, "id"));
        assertTrue(ProjectionKeysIntegrationTest_.ClubPlain_.motto.isNullable());
        assertFalse(code.isNullable());
    }

    @Test
    void schemaValidationReadsTheKeysOfTheEntity() {
        assertEquals(List.of(), orm.validateSchema(List.of(ClubPlain.class, MemberPlain.class, BadgePlain.class,
                ClubPlainView.class)));
    }
}
