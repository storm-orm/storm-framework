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
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.Persist;
import st.orm.Projected;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.Ref;
import st.orm.core.template.ORMTemplate;

/**
 * Lists through coupling tables on more than one level, where the same element is in the lists of several parents. Random
 * links are read joined, in batches and in each mix of the two, and compared with the links themselves.
 */
public class ProjectionListCouplingIntegrationTest {

    public record Member(@PK(generation = NONE) Integer id) implements Entity<Integer> {}
    public record Role(@PK(generation = NONE) Integer id) implements Entity<Integer> {}
    public record Permission(@PK(generation = NONE) Integer id) implements Entity<Integer> {}
    public record Note(@PK(generation = NONE) Integer id, @FK Ref<Permission> permission) implements Entity<Integer> {}
    public record MemberRoleKey(int memberId, int roleId) {}
    public record MemberRole(@PK(generation = NONE) MemberRoleKey id,
                             @FK @Persist(insertable = false, updatable = false) Ref<Member> member,
                             @FK @Persist(insertable = false, updatable = false) Ref<Role> role) implements Entity<MemberRoleKey> {}
    public record RolePermissionKey(int roleId, int permissionId) {}
    public record RolePermission(@PK(generation = NONE) RolePermissionKey id,
                                 @FK @Persist(insertable = false, updatable = false) Ref<Role> role,
                                 @FK @Persist(insertable = false, updatable = false) Ref<Permission> permission) implements Entity<RolePermissionKey> {}

    @ProjectionOf(Note.class)
    public record NoteView(@PK Integer id) implements Projection<Integer> {}
    @ProjectionOf(Permission.class)
    public record BatchedPermission(@PK Integer id, List<NoteView> notes) implements Projection<Integer> {}
    @ProjectionOf(Permission.class)
    public record JoinedPermission(@PK Integer id, @Projected(through = Note.class, joined = true) List<NoteView> notes) implements Projection<Integer> {}
    @ProjectionOf(Role.class)
    public record BatchedRole(@PK Integer id, List<BatchedPermission> permissions) implements Projection<Integer> {}
    @ProjectionOf(Role.class)
    public record JoinedRole(@PK Integer id, @Projected(through = RolePermission.class, joined = true) List<JoinedPermission> permissions) implements Projection<Integer> {}
    @ProjectionOf(Role.class)
    public record JoinedRoleOfBatched(@PK Integer id, @Projected(through = RolePermission.class, joined = true) List<BatchedPermission> permissions) implements Projection<Integer> {}
    @ProjectionOf(Member.class)
    public record BatchedMember(@PK Integer id, List<BatchedRole> roles) implements Projection<Integer> {}
    @ProjectionOf(Member.class)
    public record JoinedMember(@PK Integer id, @Projected(through = MemberRole.class, joined = true) List<JoinedRole> roles) implements Projection<Integer> {}
    @ProjectionOf(Member.class)
    public record JoinedMemberOfBatched(@PK Integer id, @Projected(through = MemberRole.class, joined = true) List<JoinedRoleOfBatched> roles) implements Projection<Integer> {}
    @ProjectionOf(Member.class)
    public record BatchedMemberOfJoined(@PK Integer id, List<JoinedRole> roles) implements Projection<Integer> {}

    private static final List<Class<? extends Projection<Integer>>> VIEWS = List.of(BatchedMember.class, JoinedMember.class,
            JoinedMemberOfBatched.class, BatchedMemberOfJoined.class);

    @Test
    void anElementInTheListsOfSeveralParentsHasItsOwnListInEach() throws SQLException {
        var expected = "[[1, [[7, [[70, [700, 701]]]]]], [2, [[7, [[70, [700, 701]]]]]]]";
        read(new int[] {1, 2}, List.of(new int[] {1, 7}, new int[] {2, 7}), List.of(new int[] {7, 70}),
                List.of(new int[] {700, 70}, new int[] {701, 70}), expected, "");
    }

    @Test
    void randomLinksAreReadAsTheyAre() throws SQLException {
        for (int seed = 0; seed < 25; seed++) {
            var random = new Random(seed);
            int size = 2 + random.nextInt(4);
            var ids = random.ints(size, 1, 100).distinct().sorted().toArray();
            var roles = links(random, ids);
            var permissions = links(random, ids);
            var notes = new ArrayList<int[]>();
            for (int id = 0; id < random.nextInt(8); id++) {
                notes.add(new int[] {id, ids[random.nextInt(ids.length)]});
            }
            var expected = new ArrayList<>();
            for (int id : ids) {
                expected.add(List.of(id, targets(roles, id).stream().map(role ->
                        List.of(role, targets(permissions, role).stream().map(permission ->
                                List.of(permission, notes.stream().filter(note -> note[1] == permission).map(note -> note[0]).toList()))
                                .toList())).toList()));
            }
            read(ids, roles, permissions, notes, expected.toString(), "seed " + seed);
        }
    }

    @ProjectionOf(Role.class)
    public record RoleReadElsewhere(@PK Integer id, List<Permission> permissions) implements Projection<Integer> {}
    @ProjectionOf(Role.class)
    public record RoleValidatedHere(@PK Integer id, List<Permission> permissions) implements Projection<Integer> {}

    /**
     * The coupling table is found through the class loader of the projection, and so on a thread that has another one for
     * its context as well. What the first thread finds is kept for every other.
     */
    @Test
    void theCouplingTableIsFoundOnAnyThread() throws Exception {
        var orm = ORMTemplate.of(create(new int[] {1}, List.of(new int[] {1, 7}), List.of(new int[] {7, 70}), List.of()));
        orm.projection(RoleValidatedHere.class);
        for (var view : List.of(RoleReadElsewhere.class, RoleValidatedHere.class)) {
            var read = new CompletableFuture<List<?>>();
            var thread = new Thread(() -> {
                try {
                    read.complete(findAll(orm, view));
                } catch (Throwable e) {
                    read.completeExceptionally(e);
                }
            });
            thread.setContextClassLoader(ClassLoader.getPlatformClassLoader());
            thread.start();
            assertEquals("[[7, [[70]]]]", text(read.get()));
            assertEquals("[[7, [[70]]]]", text(findAll(orm, view)));
        }
    }

    /** Returns random pairs of the ids, in the order of the first and then the second. */
    private static List<int[]> links(Random random, int[] ids) {
        var links = new TreeMap<Integer, TreeSet<Integer>>();
        for (int i = 0; i < ids.length * 2; i++) {
            links.computeIfAbsent(ids[random.nextInt(ids.length)], ignore -> new TreeSet<>()).add(ids[random.nextInt(ids.length)]);
        }
        return links.entrySet().stream().flatMap(entry -> entry.getValue().stream().map(target -> new int[] {entry.getKey(), target})).toList();
    }

    private static List<Integer> targets(List<int[]> links, int id) {
        return links.stream().filter(link -> link[0] == id).map(link -> link[1]).toList();
    }

    private static void read(int[] members, List<int[]> roles, List<int[]> permissions, List<int[]> notes, String expected,
                             String label) throws SQLException {
        var orm = ORMTemplate.of(create(members, roles, permissions, notes));
        for (var view : VIEWS) {
            assertEquals(expected, text(findAll(orm, view)), () -> label + " " + view.getSimpleName());
        }
    }

    private static DataSource create(int[] members, List<int[]> roles, List<int[]> permissions, List<int[]> notes) throws SQLException {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:projection_list_coupling;DB_CLOSE_DELAY=-1");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("""
                    DROP ALL OBJECTS;
                    CREATE TABLE member (id INT PRIMARY KEY);
                    CREATE TABLE role (id INT PRIMARY KEY);
                    CREATE TABLE permission (id INT PRIMARY KEY);
                    CREATE TABLE note (id INT PRIMARY KEY, permission_id INT NOT NULL);
                    CREATE TABLE member_role (member_id INT, role_id INT, PRIMARY KEY (member_id, role_id));
                    CREATE TABLE role_permission (role_id INT, permission_id INT, PRIMARY KEY (role_id, permission_id));
                    """);
            for (int member : members) {
                statement.execute("INSERT INTO member VALUES (%d)".formatted(member));
            }
            for (int[] link : roles) {
                statement.execute("INSERT INTO member_role VALUES (%d, %d)".formatted(link[0], link[1]));
                statement.execute("MERGE INTO role VALUES (%d)".formatted(link[1]));
            }
            for (int[] link : permissions) {
                statement.execute("INSERT INTO role_permission VALUES (%d, %d)".formatted(link[0], link[1]));
                statement.execute("MERGE INTO permission VALUES (%d)".formatted(link[1]));
            }
            for (int[] note : notes) {
                statement.execute("INSERT INTO note VALUES (%d, %d)".formatted(note[0], note[1]));
            }
        }
        return dataSource;
    }

    private static <P extends Projection<Integer>> List<P> findAll(ORMTemplate orm, Class<P> view) {
        return orm.projection(view).select().orderBy(Metamodel.of(view, "id")).getResultList();
    }

    /** Leaves out the names of the records and their components, which is how the expected lists are written. */
    private static String text(Object records) {
        return records.toString()
                .replaceAll("NoteView\\[id=(\\d+)]", "$1")
                .replaceAll("[A-Z]\\w+\\[", "[")
                .replaceAll("[a-z]\\w*=", "");
    }
}
