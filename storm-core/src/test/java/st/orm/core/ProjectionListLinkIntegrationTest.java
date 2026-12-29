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
import static st.orm.GenerationStrategy.NONE;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import st.orm.Data;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.PK;
import st.orm.Projected;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.Ref;
import st.orm.core.template.ORMTemplate;

/**
 * Lists through a link: elements that refer to their own table or to the link, a link that holds its foreign keys in an
 * inline record or in its key, and projections whose key is a row of another table.
 */
public class ProjectionListLinkIntegrationTest {

    // Teams have employees through a membership, which has a key of its own.

    @DbTable("link_team")
    public record Team(@PK Integer id, String name, @Nullable @FK Ref<Member> lead) implements Entity<Integer> {}

    @DbTable("link_emp")
    public record Emp(@PK Integer id, String name, @Nullable @FK Ref<Emp> manager,
               @Nullable @FK Ref<Member> main) implements Entity<Integer> {}

    @DbTable("link_member")
    public record Member(@PK Integer id, @FK Ref<Team> team, @FK Ref<Emp> emp) implements Entity<Integer> {}

    /** The same table as {@link Team}, with the membership as a record. */
    @DbTable("link_team")
    public record LedTeam(@PK Integer id, String name, @Nullable @FK LedMember lead) implements Entity<Integer> {}

    @DbTable("link_member")
    public record LedMember(@PK Integer id, @FK Ref<LedTeam> team, @FK Ref<Emp> emp) implements Entity<Integer> {}

    @ProjectionOf(Emp.class)
    public record EmpWithManager(Integer id, String name, @Nullable Ref<Emp> manager) implements Projection<Integer> {}

    @ProjectionOf(Emp.class)
    public record EmpWithMain(Integer id, String name, @Nullable Ref<Member> main) implements Projection<Integer> {}

    @ProjectionOf(Team.class)
    public record TeamWithLead(Integer id, String name, @Nullable Ref<Member> lead) implements Projection<Integer> {}

    @ProjectionOf(Team.class)
    public record TeamEntities(Integer id, @Projected(through = Member.class) List<Emp> emps) implements Projection<Integer> {}

    @ProjectionOf(Team.class)
    public record TeamManagers(Integer id, @Projected(through = Member.class) List<EmpWithManager> emps)
            implements Projection<Integer> {}

    @ProjectionOf(Team.class)
    public record TeamManagersJoined(Integer id, @Projected(through = Member.class, joined = true) List<EmpWithManager> emps)
            implements Projection<Integer> {}

    @ProjectionOf(Team.class)
    public record TeamMains(Integer id, @Projected(through = Member.class) List<EmpWithMain> emps) implements Projection<Integer> {}

    @ProjectionOf(Emp.class)
    public record EmpTeams(Integer id, @Projected(through = Member.class) List<TeamWithLead> teams) implements Projection<Integer> {}

    @ProjectionOf(Emp.class)
    public record EmpLedTeams(Integer id, @Projected(through = LedMember.class) List<LedTeam> teams) implements Projection<Integer> {}

    // A link whose foreign keys are in an inline record, and one whose key is its foreign keys.

    public record Link(@FK("team_id") Ref<Team> team, @FK("emp_id") Ref<Emp> emp) {}

    @DbTable("link_member")
    public record LinkedMember(@PK Integer id, Link link) implements Entity<Integer> {}

    @DbTable("link_grant")
    public record Grant(@PK(generation = NONE) Link id, String note) implements Entity<Link> {}

    @ProjectionOf(Emp.class)
    public record EmpName(String name) implements Data {}

    @ProjectionOf(Team.class)
    public record TeamLinks(Integer id, @Projected(through = LinkedMember.class) List<EmpName> emps) implements Projection<Integer> {}

    @ProjectionOf(Team.class)
    public record TeamGrants(Integer id, @Projected(through = Grant.class) List<EmpName> emps) implements Projection<Integer> {}

    @DbTable("link_team")
    public record Group(@PK Integer id, String name) implements Entity<Integer> {}

    @DbTable("link_tag")
    public record Tag(@PK Integer id, String name) implements Entity<Integer> {}

    public record GroupTagKey(@FK Ref<Group> group, @FK Ref<Tag> tag) {}

    @DbTable("link_group_tag")
    public record GroupTag(@PK(generation = NONE) GroupTagKey id) implements Entity<GroupTagKey> {}

    @ProjectionOf(Group.class)
    public record GroupTags(Integer id, List<Tag> tags) implements Projection<Integer> {}

    // A profile that shares the key of its user.

    @DbTable("link_emp")
    public record User(@PK Integer id, String name) implements Entity<Integer> {}

    @DbTable("link_profile")
    public record Profile(@PK(generation = NONE) @FK User user, String bio) implements Entity<User> {}

    @DbTable("link_post")
    public record Post(@PK Integer id, String title, @FK Profile profile) implements Entity<Integer> {}

    @ProjectionOf(User.class)
    public record UserName(Integer id, String name) implements Projection<Integer> {}

    @ProjectionOf(Profile.class)
    public record ProfileOfEntity(User user, List<Post> posts) implements Projection<Integer> {}

    @ProjectionOf(Profile.class)
    public record ProfileOfRef(Ref<User> user, List<Post> posts) implements Projection<Integer> {}

    @ProjectionOf(Profile.class)
    public record ProfileOfView(UserName user, List<Post> posts) implements Projection<Integer> {}

    private ORMTemplate orm;

    @BeforeEach
    void createTables() throws SQLException {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:projection_list_link;DB_CLOSE_DELAY=-1");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            for (String sql : List.of(
                    "DROP ALL OBJECTS",
                    "CREATE TABLE link_team (id INT PRIMARY KEY, name VARCHAR(10), lead_id INT)",
                    "CREATE TABLE link_emp (id INT PRIMARY KEY, name VARCHAR(10), manager_id INT, main_id INT)",
                    "CREATE TABLE link_member (id INT PRIMARY KEY, team_id INT, emp_id INT)",
                    "CREATE TABLE link_grant (team_id INT, emp_id INT, note VARCHAR(10), PRIMARY KEY (team_id, emp_id))",
                    "CREATE TABLE link_profile (user_id INT PRIMARY KEY, bio VARCHAR(10))",
                    "CREATE TABLE link_post (id INT PRIMARY KEY, title VARCHAR(10), profile_id INT)",
                    "CREATE TABLE link_tag (id INT PRIMARY KEY, name VARCHAR(10))",
                    "CREATE TABLE link_group_tag (group_id INT, tag_id INT, PRIMARY KEY (group_id, tag_id))",
                    "INSERT INTO link_tag VALUES (1, 'p'), (2, 'q')",
                    "INSERT INTO link_group_tag VALUES (7, 1), (7, 2)",
                    "INSERT INTO link_emp VALUES (1, 'boss', NULL, 11), (2, 'ann', 1, 12), (3, 'bob', 1, NULL)",
                    "INSERT INTO link_team VALUES (7, 'red', 12), (8, 'blue', 11)",
                    "INSERT INTO link_member VALUES (11, 7, 2), (12, 7, 1), (13, 8, 2)",
                    "INSERT INTO link_grant VALUES (7, 2, 'a'), (7, 1, 'b')",
                    "INSERT INTO link_profile VALUES (1, 'x'), (2, 'y')",
                    "INSERT INTO link_post VALUES (5, 'p', 1), (6, 'q', 2)")) {
                statement.execute(sql);
            }
        }
        orm = ORMTemplate.of(dataSource);
    }

    private <T extends Data> Map<Integer, String> read(Class<T> type, Function<T, Integer> id,
                                                       Function<T, List<?>> list, Function<Object, String> name) {
        return orm.selectFrom(type).getResultList().stream().collect(Collectors.toMap(id,
                row -> list.apply(row).stream().map(name).collect(Collectors.joining(","))));
    }

    /** The oracle: the same list with the entity as its element. */
    @Test
    void entitiesThroughAMembership() {
        assertEquals(Map.of(7, "boss,ann", 8, "ann"),
                read(TeamEntities.class, TeamEntities::id, TeamEntities::emps, it -> ((Emp) it).name()));
    }

    @Test
    void elementThatRefersToItsOwnTable() {
        assertEquals(Map.of(7, "boss,ann", 8, "ann"),
                read(TeamManagers.class, TeamManagers::id, TeamManagers::emps, it -> ((EmpWithManager) it).name()));
    }

    @Test
    void joinedElementThatRefersToItsOwnTable() {
        assertEquals(Map.of(7, "boss,ann", 8, "ann"), read(TeamManagersJoined.class, TeamManagersJoined::id,
                TeamManagersJoined::emps, it -> ((EmpWithManager) it).name()));
    }

    @Test
    void elementThatRefersToTheLink() {
        assertEquals(Map.of(1, "red", 2, "red,blue", 3, ""),
                read(EmpTeams.class, EmpTeams::id, EmpTeams::teams, it -> ((TeamWithLead) it).name()));
    }

    @Test
    void elementThatReachesItsOwnTableAlongMorePaths() {
        assertEquals(Map.of(7, "boss,ann", 8, "ann"),
                read(TeamMains.class, TeamMains::id, TeamMains::emps, it -> ((EmpWithMain) it).name()));
    }

    @Test
    void entityThatHoldsARowOfTheLink() {
        assertEquals(Map.of(1, "red", 2, "red,blue", 3, ""),
                read(EmpLedTeams.class, EmpLedTeams::id, EmpLedTeams::teams, it -> ((LedTeam) it).name()));
    }

    @Test
    void linkWithItsForeignKeysInAnInlineRecord() {
        assertEquals(Map.of(7, "boss,ann", 8, "ann"),
                read(TeamLinks.class, TeamLinks::id, TeamLinks::emps, it -> ((EmpName) it).name()));
    }

    @Test
    void linkWithItsForeignKeysInItsKey() {
        assertEquals(Map.of(7, "boss,ann", 8, ""),
                read(TeamGrants.class, TeamGrants::id, TeamGrants::emps, it -> ((EmpName) it).name()));
    }

    /** An entity whose key is its two references is a coupling table, which a list finds by itself. */
    @Test
    void couplingTableHoldsItsForeignKeysInItsKey() {
        assertEquals(Map.of(7, "p,q", 8, ""),
                read(GroupTags.class, GroupTags::id, GroupTags::tags, it -> ((Tag) it).name()));
    }

    @Test
    void listOfAProjectionWhoseKeyIsAnEntity() {
        assertEquals(Map.of(1, "p", 2, "q"), read(ProfileOfEntity.class, it -> it.user().id(),
                ProfileOfEntity::posts, it -> ((Post) it).title()));
    }

    @Test
    void listOfAProjectionWhoseKeyIsAReference() {
        assertEquals(Map.of(1, "p", 2, "q"), read(ProfileOfRef.class, it -> (Integer) it.user().id(),
                ProfileOfRef::posts, it -> ((Post) it).title()));
    }

    @Test
    void listOfAProjectionWhoseKeyIsAProjection() {
        assertEquals(Map.of(1, "p", 2, "q"), read(ProfileOfView.class, it -> it.user().id(),
                ProfileOfView::posts, it -> ((Post) it).title()));
    }
}
