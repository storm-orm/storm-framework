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

import static java.util.Comparator.comparing;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.Operator.EQUALS;
import static st.orm.core.template.SqlInterceptor.observe;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import st.orm.Data;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.Pageable;
import st.orm.Projected;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.ProjectionQuery;
import st.orm.Ref;
import st.orm.Scrollable;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.QueryBuilder;

/**
 * Projection list conformance: a projection reads the same lists on every database, whether they are joined into the
 * statement of the query or read by statements of their own.
 *
 * <p>Each list is read by a statement of its own, and a {@linkplain Projected#joined() joined} one by the statement that reads the rows it is
 * joined to. A query whose rows cannot be joined, as a distinct one, reads its joined lists apart as well. Every read
 * runs all three ways here and returns equal values: the same rows in the same order, with the same elements in
 * theirs.</p>
 *
 * <p>The suite creates and drops its own tables, so a dialect module runs it with {@code rollback = false}.</p>
 */
public abstract class AbstractProjectionListConformanceTest {

    @DbTable("list_kind")
    public record Kind(@PK(generation = NONE) Integer id, String name) implements Entity<Integer> {}

    @DbTable("list_owner")
    public record Owner(@PK(generation = NONE) Integer id, String name) implements Entity<Integer> {}

    @DbTable("list_pet")
    public record Pet(@PK(generation = NONE) Integer id, String name, @FK Ref<Owner> owner, @FK Kind kind,
                      @Nullable BigDecimal weight) implements Entity<Integer> {}

    @DbTable("list_visit")
    public record Visit(@PK(generation = NONE) Integer id, LocalDate visitDate, @FK Ref<Pet> pet)
            implements Entity<Integer> {}

    @ProjectionOf(Visit.class)
    public record VisitView(LocalDate visitDate) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    public record PetView(@PK Integer id, @Nullable BigDecimal weight, @FK Kind kind, List<VisitView> visits)
            implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerView(@PK Integer id, String name, List<PetView> pets) implements Projection<Integer> {}

    /** The owners of {@link OwnerView}, with the pets joined to them and the visits to the pets. */
    @ProjectionOf(Owner.class)
    public record OwnerJoined(@PK Integer id, String name, @Projected(joined = true) List<PetJoined> pets) implements Projection<Integer> {

        OwnerView view() {
            return new OwnerView(id, name, pets.stream()
                    .map(pet -> new PetView(pet.id(), pet.weight(), pet.kind(), pet.visits())).toList());
        }
    }

    @ProjectionOf(Pet.class)
    public record PetJoined(@PK Integer id, @Nullable BigDecimal weight, @FK Kind kind, @Projected(joined = true) List<VisitView> visits)
            implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    public record PetName(String name) implements Projection<Integer> {}

    /** Two lists beside each other, of which one can be joined. */
    @ProjectionOf(Owner.class)
    public record OwnerLists(@PK Integer id, List<PetName> names, @Projected(joined = true) List<PetView> pets)
            implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerName(@PK Integer id, String name) implements Projection<Integer> {}

    public record KindOfOwner(int ownerId, int kindId) {}

    /** The pets of an owner by kind, which the query counts. */
    @ProjectionQuery("SELECT owner_id, kind_id, COUNT(*) AS pets FROM list_pet GROUP BY owner_id, kind_id")
    public record PetCount(@PK KindOfOwner id, @FK Ref<Owner> owner, @FK Kind kind, int pets)
            implements Projection<KindOfOwner> {}

    @ProjectionOf(PetCount.class)
    public record PetCountView(@FK Kind kind, int pets) implements Data {}

    @ProjectionOf(Owner.class)
    public record OwnerCounts(@PK Integer id, List<PetCountView> counts) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerCountsJoined(@PK Integer id, @Projected(joined = true) List<PetCountView> counts) implements Projection<Integer> {}

    /** The owners that have a pet of a kind: the pets link the two. */
    @ProjectionOf(Kind.class)
    public record KindOwners(@PK Integer id, @Projected(through = Pet.class) List<OwnerName> owners) implements Projection<Integer> {}

    @ProjectionOf(Kind.class)
    public record KindOwnersJoined(@PK Integer id, @Projected(through = Pet.class, joined = true) List<OwnerName> owners)
            implements Projection<Integer> {}

    public record StudentKey(String school, int nr) {}

    @DbTable("list_student")
    public record Student(@PK(generation = NONE) StudentKey id, String name) implements Entity<StudentKey> {}

    public record CourseKey(String dept, int code) {}

    @DbTable("list_course")
    public record Course(@PK(generation = NONE) CourseKey id, String title) implements Entity<CourseKey> {}

    /** The lessons of a student, who has more than one for a course. */
    @DbTable("list_lesson")
    public record Lesson(@PK(generation = NONE) Integer id, @FK Ref<Student> student, @FK Ref<Course> course)
            implements Entity<Integer> {}

    /** Leaves out the key, by which two courses with the same title differ. */
    @ProjectionOf(Course.class)
    public record CourseTitle(String title) implements Data {}

    @ProjectionOf(Student.class)
    public record StudentCourses(@PK StudentKey id,
                                 @Projected(through = Lesson.class) List<Course> courses,
                                 @Projected(through = Lesson.class) List<CourseTitle> titles)
            implements Projection<StudentKey> {}

    @ProjectionOf(Student.class)
    public record StudentCoursesJoined(@PK StudentKey id, @Projected(through = Lesson.class, joined = true) List<Course> courses)
            implements Projection<StudentKey> {}

    @ProjectionOf(Student.class)
    public record StudentTitlesJoined(@PK StudentKey id, @Projected(through = Lesson.class, joined = true) List<CourseTitle> titles)
            implements Projection<StudentKey> {}

    public record OwnerKindKey(int ownerId, int kindId) {}

    /** The kinds an owner is allowed to keep. The key of the table is its two foreign keys, so a list finds it by itself. */
    @DbTable("list_owner_kind")
    public record OwnerKind(@PK(generation = NONE) OwnerKindKey id,
                            @FK Owner owner,
                            @FK Kind kind) implements Entity<OwnerKindKey> {}

    @ProjectionOf(Owner.class)
    public record OwnerKinds(@PK Integer id, List<Kind> kinds) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerKindsJoined(@PK Integer id, @Projected(joined = true) List<Kind> kinds)
            implements Projection<Integer> {}

    /** A row of a visit with columns of the pet, its owner and its kind, which the paths lead to. */
    @ProjectionOf(Visit.class)
    public record VisitSummary(@PK Integer id,
                               @Projected("pet.name") String petName,
                               @Projected("pet.owner.name") String ownerName,
                               @Projected("pet.owner.id") Integer ownerId,
                               @Projected("pet.kind.name") String kindName) implements Projection<Integer> {}

    /** The visits of an owner, which are two foreign keys away. */
    @ProjectionOf(Owner.class)
    public record OwnerVisits(@PK Integer id, @Projected("pet.owner") List<VisitSummary> visits) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerVisitsJoined(@PK Integer id, @Projected(value = "pet.owner", joined = true) List<VisitSummary> visits)
            implements Projection<Integer> {}

    /** A query of owners, written once for the projections that read them. */
    private record Owners(QueryBuilder<Projection<Integer>, Projection<Integer>, Integer> select,
                          Metamodel<Projection<Integer>, Integer> id,
                          Metamodel<Projection<Integer>, String> name) {}

    private static final Kind CAT = new Kind(1, "cat");

    private DataSource dataSource;
    private ORMTemplate orm;
    private final List<String> statements = new ArrayList<>();

    /**
     * {@code @StormTest} resolves the data source as a parameter, so it is bound here rather than injected into the
     * field directly. The drop guards against a table a previous run left behind.
     */
    @BeforeEach
    final void prepare(DataSource dataSource) throws SQLException {
        this.dataSource = dataSource;
        this.orm = ORMTemplate.of(dataSource);
        dropTables();
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE list_kind (id INT PRIMARY KEY, name VARCHAR(20) NOT NULL)");
            statement.execute("CREATE TABLE list_owner (id INT PRIMARY KEY, name VARCHAR(20) NOT NULL)");
            statement.execute("CREATE TABLE list_pet (id INT PRIMARY KEY, name VARCHAR(20) NOT NULL, owner_id INT NOT NULL, kind_id INT NOT NULL, weight DECIMAL(8, 3))");
            statement.execute("CREATE TABLE list_visit (id INT PRIMARY KEY, visit_date DATE NOT NULL, pet_id INT NOT NULL)");
            statement.execute("CREATE TABLE list_owner_kind (owner_id INT NOT NULL, kind_id INT NOT NULL, PRIMARY KEY (owner_id, kind_id))");
            statement.execute("CREATE TABLE list_student (school VARCHAR(10) NOT NULL, nr INT NOT NULL, name VARCHAR(20) NOT NULL, PRIMARY KEY (school, nr))");
            statement.execute("CREATE TABLE list_course (dept VARCHAR(10) NOT NULL, code INT NOT NULL, title VARCHAR(20) NOT NULL, PRIMARY KEY (dept, code))");
            statement.execute("CREATE TABLE list_lesson (id INT PRIMARY KEY, school VARCHAR(10) NOT NULL, nr INT NOT NULL, dept VARCHAR(10) NOT NULL, code INT NOT NULL)");
        }
        orm.entity(Kind.class).insert(CAT);
        // The names run against the ids, so an order by name is not the order of the keys. Every third owner has no pets.
        for (int owner = 1; owner <= 9; owner++) {
            orm.entity(Owner.class).insert(new Owner(owner, "owner" + (9 - owner)));
            for (int pet = 0; pet < owner % 3; pet++) {
                int id = owner * 10 + 5 - pet;
                orm.entity(Pet.class).insert(new Pet(id, "pet" + id, Ref.of(Owner.class, owner), CAT,
                        pet == 0 ? new BigDecimal("1.125") : null));
                for (int visit = 0; visit < id % 4; visit++) {
                    orm.entity(Visit.class).insert(new Visit(id * 10 + visit, LocalDate.of(2024, 1, 28 - visit),
                            Ref.of(Pet.class, id)));
                }
            }
        }
    }

    @AfterEach
    final void dropTables() {
        // Not every dialect spells the drop conditionally: Oracle has no DROP TABLE IF EXISTS.
        for (var table : List.of("list_lesson", "list_course", "list_student", "list_owner_kind", "list_visit", "list_pet", "list_owner", "list_kind")) {
            try (Connection connection = dataSource.getConnection();
                 Statement statement = connection.createStatement()) {
                statement.execute("DROP TABLE " + table);
            } catch (SQLException ignored) {
                // The table was not there to drop.
            }
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private Owners owners(Class type) {
        return new Owners((QueryBuilder) orm.projection(type).select(), Metamodel.of(type, "id"), Metamodel.of(type, "name"));
    }

    /** Reads the owners each way, in the number of statements it takes, and returns the one result. */
    private List<OwnerView> read(Function<Owners, List<Projection<Integer>>> read) {
        var expected = views(capture(() -> read.apply(owners(OwnerView.class))));
        assertEquals(3, statements.size(), statements::toString);
        var joined = owners(OwnerJoined.class);
        assertEquals(expected, views(capture(() -> read.apply(joined))));
        assertEquals(1, statements.size(), statements::toString);
        var distinct = new Owners(joined.select().distinct(), joined.id(), joined.name());
        assertEquals(expected, views(capture(() -> read.apply(distinct))));
        assertEquals(2, statements.size(), statements::toString);
        return expected;
    }

    private static List<OwnerView> views(List<Projection<Integer>> owners) {
        return owners.stream()
                .map(owner -> owner instanceof OwnerJoined joined ? joined.view() : (OwnerView) owner).toList();
    }

    private <T> T capture(Supplier<T> supplier) {
        statements.clear();
        return observe(sql -> statements.add(sql.statement()), supplier);
    }

    private static List<Integer> ids(List<OwnerView> owners) {
        return owners.stream().map(OwnerView::id).toList();
    }

    @Test
    public void chainOfListsIsComplete() {
        var owners = read(query -> query.select().orderBy(query.id()).getResultList());
        assertEquals(List.of(1, 2, 3, 4, 5, 6, 7, 8, 9), ids(owners));
        assertEquals(List.of(), owners.get(2).pets());
        var pets = owners.get(1).pets();
        assertEquals(List.of(24, 25), pets.stream().map(PetView::id).toList());
        assertEquals(List.of(), pets.get(0).visits());
        assertEquals(new PetView(25, new BigDecimal("1.125"), CAT, List.of(new VisitView(LocalDate.of(2024, 1, 28)))),
                pets.get(1));
    }

    @Test
    public void unorderedQueryIsComplete() {
        var ordered = joined(query -> query.select().orderBy(query.id()).getResultList());
        assertEquals(9, ordered.size());
        assertEquals(ordered, orm.projection(OwnerJoined.class).findAll().stream().map(OwnerJoined::view).toList());
    }

    private List<OwnerView> joined(Function<Owners, List<Projection<Integer>>> read) {
        return views(read.apply(owners(OwnerJoined.class)));
    }

    @Test
    public void pagesHoldParents() {
        assertEquals(List.of(9, 8, 7), ids(read(query -> query.select().orderBy(query.name()).limit(3).getResultList())));
        assertEquals(List.of(7, 6), ids(read(query -> query.select().orderBy(query.name()).offset(2).limit(2).getResultList())));
        assertEquals(List.of(3, 4), ids(read(query -> query.select().orderByDescending(query.name()).offset(2).limit(2)
                .getResultList())));
        assertEquals(List.of(8, 9), ids(read(query -> query.select().orderBy(query.id()).offset(7).getResultList())));
    }

    @Test
    public void slicesAndWindowsHoldParents() {
        assertEquals(List.of(1, 2), ids(read(query -> query.select().slice(Pageable.ofSize(2).sortBy(query.id())).content())));
        var owners = owners(OwnerJoined.class);
        assertTrue(owners.select().slice(Pageable.ofSize(8).sortBy(owners.id())).hasNext());
        assertFalse(owners.select().slice(Pageable.ofSize(9).sortBy(owners.id())).hasNext());
        var key = Metamodel.key(owners.id());
        var first = owners.select().scroll(Scrollable.of(key, 4));
        assertEquals(read(query -> query.select().scroll(Scrollable.of(Metamodel.key(query.id()), 4)).content()),
                views(first.content()));
        var second = owners.select().scroll(first.next());
        assertEquals(List.of(5, 6, 7, 8), ids(views(second.content())));
        assertEquals(first.content(), owners.select().scroll(second.previous()).content());
    }

    @Test
    public void conditionSelectsParents() {
        assertEquals(List.of(5), ids(read(query -> query.select().where(5).getResultList())));
        assertEquals(List.of(2, 8), ids(read(query -> query.select().whereId(List.of(8, 2)).orderBy(query.id())
                .getResultList())));
    }

    @Test
    public void listHoldsTheRowsOfAQuery() {
        var id = Metamodel.<OwnerCounts, Integer>of(OwnerCounts.class, "id");
        var owners = orm.projection(OwnerCounts.class).select().orderBy(id).limit(3).getResultList();
        assertEquals(List.of(new OwnerCounts(1, List.of(new PetCountView(CAT, 1))),
                new OwnerCounts(2, List.of(new PetCountView(CAT, 2))), new OwnerCounts(3, List.of())), owners);
        var joinedId = Metamodel.<OwnerCountsJoined, Integer>of(OwnerCountsJoined.class, "id");
        var joined = capture(() -> orm.projection(OwnerCountsJoined.class).select().orderBy(joinedId).limit(3)
                .getResultList());
        assertEquals(1, statements.size(), statements::toString);
        assertEquals(owners, joined.stream().map(owner -> new OwnerCounts(owner.id(), owner.counts())).toList());
        assertEquals(6, orm.projection(PetCount.class).count());
        assertTrue(orm.projection(PetCount.class).existsById(new KindOfOwner(1, 1)));
    }

    @Test
    public void siblingListsAreReadApart() {
        var owner = capture(() -> orm.projection(OwnerLists.class).getById(5));
        // The pets are joined to the owner. Their visits and the names have a statement each.
        assertEquals(3, statements.size(), statements::toString);
        assertEquals(List.of(new PetName("pet54"), new PetName("pet55")), owner.names());
        assertEquals(orm.projection(OwnerView.class).getById(5).pets(), owner.pets());
    }

    @Test
    public void listGoesThroughALink() {
        var kinds = orm.entity(Kind.class);
        kinds.insert(new Kind(2, "dog"));
        var id = Metamodel.<Kind, Integer>of(Kind.class, "id");
        var batched = capture(() -> kinds.select(KindOwners.class).orderBy(id).getResultList());
        assertEquals(2, statements.size(), statements::toString);
        // Three owners have two pets, and are in the list once. A kind without pets has no owners.
        assertEquals(List.of(1, 2, 4, 5, 7, 8), batched.get(0).owners().stream().map(OwnerName::id).toList());
        assertEquals(new OwnerName(4, "owner5"), batched.get(0).owners().get(2));
        assertEquals(List.of(), batched.get(1).owners());
        var joined = capture(() -> kinds.select(KindOwnersJoined.class).orderBy(id).getResultList());
        assertEquals(1, statements.size(), statements::toString);
        assertEquals(batched, joined.stream().map(kind -> new KindOwners(kind.id(), kind.owners())).toList());
    }

    /** Two keys that share a column are two elements, and an element with more than one row is in the list once. */
    @Test
    public void elementWithACompoundKeyIsInTheListOnce() {
        var students = orm.entity(Student.class);
        for (var key : List.of(new StudentKey("east", 1), new StudentKey("east", 2), new StudentKey("west", 1))) {
            students.insert(new Student(key, "ann"));
        }
        var art = new Course(new CourseKey("art", 1), "intro");
        var artTwo = new Course(new CourseKey("art", 2), "intro");
        var law = new Course(new CourseKey("law", 1), "intro");
        orm.entity(Course.class).insert(List.of(law, artTwo, art));
        int id = 0;
        for (var course : List.of(law, art, artTwo, art, law, art)) {
            orm.entity(Lesson.class).insert(new Lesson(++id, Ref.of(Student.class, new StudentKey("east", 1)), Ref.of(Course.class, course.id())));
        }
        for (var course : List.of(law, law)) {
            orm.entity(Lesson.class).insert(new Lesson(++id, Ref.of(Student.class, new StudentKey("east", 2)), Ref.of(Course.class, course.id())));
        }
        List<List<Course>> expected = List.of(List.of(art, artTwo, law), List.of(law), List.of());
        var titles = expected.stream().map(courses -> courses.stream().map(course -> new CourseTitle(course.title())).toList()).toList();
        Metamodel<Student, StudentKey> key = Metamodel.of(Student.class, "id");
        Metamodel<Student, String> name = Metamodel.of(Student.class, "name");
        // The students have the same name, so the order of the query leaves their rows to the key.
        var apart = capture(() -> students.select(StudentCourses.class).where(name, EQUALS, "ann").orderBy(name, key).getResultList());
        assertEquals(3, statements.size(), statements::toString);
        assertEquals(expected, apart.stream().map(StudentCourses::courses).toList());
        assertEquals(titles, apart.stream().map(StudentCourses::titles).toList());
        var joined = capture(() -> students.select(StudentCoursesJoined.class).where(name, EQUALS, "ann").orderBy(name, key).limit(3).getResultList());
        assertEquals(1, statements.size(), statements::toString);
        assertEquals(expected, joined.stream().map(StudentCoursesJoined::courses).toList());
        assertEquals(titles, students.select(StudentTitlesJoined.class).orderBy(key).getResultList().stream().map(StudentTitlesJoined::titles).toList());
    }

    @Test
    public void listFindsACouplingTable() {
        var dog = new Kind(2, "dog");
        orm.entity(Kind.class).insert(dog);
        var owners = orm.entity(Owner.class);
        var first = owners.getById(1);
        var second = owners.getById(2);
        orm.entity(OwnerKind.class).insert(List.of(
                new OwnerKind(new OwnerKindKey(1, 2), first, dog),
                new OwnerKind(new OwnerKindKey(1, 1), first, CAT),
                new OwnerKind(new OwnerKindKey(2, 2), second, dog)));
        var id = Metamodel.<Owner, Integer>of(Owner.class, "id");
        var batched = capture(() -> owners.select(OwnerKinds.class).orderBy(id).limit(3).getResultList());
        assertEquals(2, statements.size(), statements::toString);
        // An owner without a row in the coupling table has no kinds.
        assertEquals(List.of(new OwnerKinds(1, List.of(CAT, dog)), new OwnerKinds(2, List.of(dog)), new OwnerKinds(3, List.of())),
                batched);
        var joined = capture(() -> owners.select(OwnerKindsJoined.class).orderBy(id).limit(3).getResultList());
        assertEquals(1, statements.size(), statements::toString);
        assertEquals(batched, joined.stream().map(owner -> new OwnerKinds(owner.id(), owner.kinds())).toList());
    }

    @Test
    public void componentReadsTheColumnItsPathLeadsTo() {
        var id = Metamodel.<VisitSummary, Integer>of(VisitSummary.class, "id");
        var ownerName = Metamodel.<VisitSummary, String>of(VisitSummary.class, "ownerName");
        var visits = capture(() -> orm.projection(VisitSummary.class).select().where(ownerName, EQUALS, "owner5").orderBy(id)
                .getResultList());
        assertEquals(1, statements.size(), statements::toString);
        // The pets of owner 4 and their visits: pet 45 has one.
        assertEquals(List.of(new VisitSummary(450, "pet45", "owner5", 4, "cat")), visits);
        var all = orm.projection(VisitSummary.class).select().orderBy(id).getResultList();
        assertEquals(orm.entity(Visit.class).count(), all.size());
        assertEquals(all, orm.entity(Visit.class).select(VisitSummary.class).orderBy(Metamodel.<Visit, Integer>of(Visit.class, "id"))
                .getResultList());
        assertEquals(all.subList(0, 3), orm.projection(VisitSummary.class).select().scroll(Scrollable.of(Metamodel.key(id), 3)).content());
    }

    @Test
    public void listFollowsThePathToItsParent() {
        var id = Metamodel.<Owner, Integer>of(Owner.class, "id");
        var owners = orm.entity(Owner.class);
        var batched = capture(() -> owners.select(OwnerVisits.class).orderBy(id).getResultList());
        assertEquals(2, statements.size(), statements::toString);
        assertEquals(9, batched.size());
        assertEquals(List.of(new VisitSummary(450, "pet45", "owner5", 4, "cat")), batched.get(3).visits());
        assertEquals(orm.entity(Visit.class).count(), batched.stream().mapToLong(owner -> owner.visits().size()).sum());
        var joined = capture(() -> owners.select(OwnerVisitsJoined.class).orderBy(id).getResultList());
        assertEquals(1, statements.size(), statements::toString);
        assertEquals(batched, joined.stream().map(owner -> new OwnerVisits(owner.id(), owner.visits())).toList());
    }

    @Test
    public void queryOfAnEntityReadsItsProjection() {
        var id = Metamodel.<Owner, Integer>of(Owner.class, "id");
        var name = Metamodel.<Owner, String>of(Owner.class, "name");
        var expected = orm.projection(OwnerView.class).select()
                .orderBy(Metamodel.<OwnerView, Integer>of(OwnerView.class, "id")).getResultList();
        var owners = orm.entity(Owner.class);
        assertEquals(expected, owners.select(OwnerView.class).orderBy(id).getResultList());
        var joined = capture(() -> owners.select(OwnerJoined.class).orderBy(id).getResultList());
        assertEquals(expected, joined.stream().map(OwnerJoined::view).toList());
        assertEquals(1, statements.size(), statements::toString);
        assertEquals(List.of(expected.get(3)),
                owners.select(OwnerView.class).where(name, EQUALS, "owner5").getResultList());
        var page = owners.select(OwnerView.class).page(Pageable.ofSize(4).sortBy(id));
        assertEquals(expected.subList(0, 4), page.content());
        assertEquals(9, page.totalCount());
    }

    @Test
    public void queryThatHoldsAnEntityReadsItsProjection() {
        var id = Metamodel.<Pet, Integer>of(Pet.class, "id");
        var name = Metamodel.<Pet, String>of(Pet.class, "name");
        var owners = orm.projection(OwnerView.class).findAll().stream().collect(toMap(OwnerView::id, identity()));
        // A pet leads to its owner, so an owner is read once for each of its pets.
        var query = orm.entity(Pet.class).select(OwnerView.class);
        assertEquals(Stream.of(1, 2, 2, 4, 5, 5, 7, 8, 8).map(owners::get).toList(),
                query.orderBy(id).getResultList());
        assertEquals(9, query.getResultCount());
        assertEquals(List.of(owners.get(5)), query.where(name, EQUALS, "pet54").getResultList());
        assertTrue(query.where(name, EQUALS, "pet54").exists());
        assertFalse(query.where(name, EQUALS, "none").exists());
        assertEquals(Set.of(1, 2, 4, 5, 7, 8), orm.entity(Pet.class).select(OwnerName.class).distinct().getResultList()
                .stream().map(OwnerName::id).collect(toSet()));
    }

    @Test
    public void queryThatJoinsAnEntityReadsItsProjection() {
        var id = Metamodel.<Pet, Integer>of(Pet.class, "id");
        var expected = orm.entity(Pet.class).select(PetView.class).orderBy(id).getResultList();
        assertEquals(9, expected.size());
        var owners = orm.entity(Owner.class);
        // The selected rows are the pets, so an owner without pets has no row in an outer join either.
        for (var query : List.of(owners.select(PetView.class).innerJoin(Pet.class).on(Owner.class),
                owners.select(PetView.class).leftJoin(Pet.class).on(Owner.class))) {
            assertEquals(expected, query.getResultList().stream().sorted(comparing(PetView::id)).toList());
            assertEquals(9, query.getResultCount());
        }
    }
}
