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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IN;
import static st.orm.Operator.NOT_EQUALS;
import static st.orm.core.template.SqlInterceptor.observe;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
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
import st.orm.Ref;
import st.orm.Scrollable;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.QueryBuilder;

/**
 * A list holds an element once, however many rows lead to it: with a compound key on either side, whether the list is
 * joined or read by a statement of its own, at every level, and whatever the query selects. The expected lists are the
 * ones a {@code SELECT DISTINCT} returns.
 */
public class ProjectionListDistinctIntegrationTest {

    public record StudentKey(String school, int nr) {}

    @DbTable("distinct_student")
    public record Student(@PK(generation = NONE) StudentKey id, String name) implements Entity<StudentKey> {}

    public record CourseKey(String dept, int code) {}

    @DbTable("distinct_course")
    public record Course(@PK(generation = NONE) CourseKey id, String title) implements Entity<CourseKey> {}

    /** A lesson a student was at, so the student has as many rows for a course as lessons. A lesson can have no course. */
    @DbTable("distinct_lesson")
    public record Lesson(@PK(generation = NONE) Integer id, @FK Ref<Student> student, @Nullable @FK Ref<Course> course)
            implements Entity<Integer> {}

    public record ExamKey(String school, int nr, String dept, int code, int attempt) {}

    /** The key holds both foreign keys and one more column, so it tells two exams of a student for a course apart. */
    @DbTable("distinct_exam")
    public record Exam(@PK(generation = NONE) ExamKey id, @FK Ref<Student> student, @FK Ref<Course> course)
            implements Entity<ExamKey> {}

    public record MemberKey(String school, int nr, String dept, int code) {}

    /** A coupling table, which holds a pair once. */
    @DbTable("distinct_member")
    public record Member(@PK(generation = NONE) MemberKey id, @FK Ref<Student> student, @FK Ref<Course> course)
            implements Entity<MemberKey> {}

    @ProjectionOf(Course.class)
    public record CourseLine(CourseKey id, String title) implements Projection<CourseKey> {}

    /** Leaves out the key, which tells two courses with the same title apart. */
    @ProjectionOf(Course.class)
    public record CourseTitle(String title) implements Data {}

    /** What the projections of a student have in common. */
    public interface Courses {
        StudentKey id();
        List<?> courses();
    }

    @ProjectionOf(Student.class)
    public record WithLines(StudentKey id, String name, @Projected(through = Lesson.class) List<CourseLine> courses)
            implements Projection<StudentKey>, Courses {}

    @ProjectionOf(Student.class)
    public record WithLinesJoined(StudentKey id, String name,
                                  @Projected(through = Lesson.class, joined = true) List<CourseLine> courses)
            implements Projection<StudentKey>, Courses {}

    @ProjectionOf(Student.class)
    public record WithTitles(StudentKey id, @Projected(through = Lesson.class) List<CourseTitle> courses)
            implements Projection<StudentKey>, Courses {}

    @ProjectionOf(Student.class)
    public record WithTitlesJoined(StudentKey id, @Projected(through = Lesson.class, joined = true) List<CourseTitle> courses)
            implements Projection<StudentKey>, Courses {}

    @ProjectionOf(Student.class)
    public record WithEntities(StudentKey id, @Projected(through = Lesson.class) List<Course> courses)
            implements Projection<StudentKey>, Courses {}

    @ProjectionOf(Student.class)
    public record WithEntitiesJoined(StudentKey id, @Projected(through = Lesson.class, joined = true) List<Course> courses)
            implements Projection<StudentKey>, Courses {}

    @ProjectionOf(Student.class)
    public record WithExams(StudentKey id, @Projected(through = Exam.class) List<CourseLine> courses)
            implements Projection<StudentKey>, Courses {}

    @ProjectionOf(Student.class)
    public record WithExamsJoined(StudentKey id, @Projected(through = Exam.class, joined = true) List<CourseLine> courses)
            implements Projection<StudentKey>, Courses {}

    @ProjectionOf(Student.class)
    public record WithMembership(StudentKey id, List<CourseLine> courses) implements Projection<StudentKey>, Courses {}

    @ProjectionOf(Student.class)
    public record WithMembershipJoined(StudentKey id, @Projected(joined = true) List<CourseLine> courses)
            implements Projection<StudentKey>, Courses {}

    /** The students of a course, each with the courses of the student, so both levels find an element more than once. */
    @ProjectionOf(Course.class)
    public record ApartApart(CourseKey id, @Projected(through = Lesson.class) List<WithLines> students)
            implements Projection<CourseKey> {}

    @ProjectionOf(Course.class)
    public record ApartJoined(CourseKey id, @Projected(through = Lesson.class) List<WithLinesJoined> students)
            implements Projection<CourseKey> {}

    @ProjectionOf(Course.class)
    public record JoinedApart(CourseKey id, @Projected(through = Lesson.class, joined = true) List<WithLines> students)
            implements Projection<CourseKey> {}

    @ProjectionOf(Course.class)
    public record JoinedJoined(CourseKey id, @Projected(through = Lesson.class, joined = true) List<WithLinesJoined> students)
            implements Projection<CourseKey> {}

    /** A course by its members, who are in the list once, with their courses by lesson, of which they have more rows. */
    @ProjectionOf(Course.class)
    public record MembersJoined(CourseKey id, @Projected(joined = true) List<WithLinesJoined> students)
            implements Projection<CourseKey> {}

    /** A course by lesson, with the courses the students are a member of: the outer list alone finds an element twice. */
    @ProjectionOf(Course.class)
    public record JoinedMembership(CourseKey id, @Projected(through = Lesson.class, joined = true) List<WithMembershipJoined> students)
            implements Projection<CourseKey> {}

    private static final Metamodel<Student, StudentKey> ID = Metamodel.of(Student.class, "id");
    private static final Metamodel<Student, String> NAME = Metamodel.of(Student.class, "name");
    private static final Metamodel<Course, CourseKey> COURSE_ID = Metamodel.of(Course.class, "id");

    private DriverManagerDataSource dataSource;
    private JdbcTemplate jdbc;
    private ORMTemplate orm;
    private final List<String> statements = new ArrayList<>();

    /**
     * Three schools of five students and three departments of three courses. The keys of either side share their first
     * column with others, as well as their second. Two courses in three share their title, and two students their name.
     */
    @BeforeEach
    void createTables() {
        dataSource = new DriverManagerDataSource("jdbc:h2:mem:projection_list_distinct;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(dataSource);
        for (String sql : List.of(
                "DROP ALL OBJECTS",
                "CREATE TABLE distinct_student (school VARCHAR(10), nr INT, name VARCHAR(20), PRIMARY KEY (school, nr))",
                "CREATE TABLE distinct_course (dept VARCHAR(10), code INT, title VARCHAR(20), PRIMARY KEY (dept, code))",
                "CREATE TABLE distinct_lesson (id INT PRIMARY KEY, school VARCHAR(10), nr INT, dept VARCHAR(10), code INT)",
                "CREATE TABLE distinct_exam (school VARCHAR(10), nr INT, dept VARCHAR(10), code INT, attempt INT, PRIMARY KEY (school, nr, dept, code, attempt))",
                "CREATE TABLE distinct_member (school VARCHAR(10), nr INT, dept VARCHAR(10), code INT, PRIMARY KEY (school, nr, dept, code))",
                "INSERT INTO distinct_student SELECT CHAR(64 + s.x), n.x, 'name ' || MOD(s.x * 3 + n.x, 7) FROM SYSTEM_RANGE(1, 3) s, SYSTEM_RANGE(1, 5) n",
                "INSERT INTO distinct_course SELECT CHAR(96 + d.x), c.x, 'title ' || MOD(c.x, 2) FROM SYSTEM_RANGE(1, 3) d, SYSTEM_RANGE(1, 3) c")) {
            jdbc.execute(sql);
        }
        var random = new Random(1);
        for (int id = 1; id <= 150; id++) {
            // The last student of every school has no lessons, and one lesson in ten has no course.
            String school = "" + (char) ('A' + random.nextInt(3));
            int nr = 1 + random.nextInt(4);
            boolean course = random.nextInt(10) > 0;
            String dept = "" + (char) ('a' + random.nextInt(3));
            int code = 1 + random.nextInt(3);
            jdbc.update("INSERT INTO distinct_lesson VALUES (?, ?, ?, ?, ?)", id, school, nr, course ? dept : null, course ? code : null);
            jdbc.update("INSERT INTO distinct_exam SELECT ?, ?, ?, ?, COALESCE(MAX(attempt), 0) + 1 FROM distinct_exam WHERE school = ? AND nr = ? AND dept = ? AND code = ?",
                    school, nr, dept, code, school, nr, dept, code);
            jdbc.update("MERGE INTO distinct_member VALUES (?, ?, ?, ?)", school, nr, dept, code);
        }
        orm = ORMTemplate.of(dataSource);
    }

    @AfterEach
    void dropTables() {
        jdbc.execute("SHUTDOWN");
    }

    private <T> T capture(Supplier<T> supplier) {
        statements.clear();
        return observe(sql -> statements.add(sql.statement()), supplier);
    }

    private List<Course> coursesOf(StudentKey student, String link) {
        return jdbc.query("""
                SELECT DISTINCT c.dept, c.code, c.title FROM %s l JOIN distinct_course c ON c.dept = l.dept AND c.code = l.code
                WHERE l.school = ? AND l.nr = ? ORDER BY c.dept, c.code""".formatted(link),
                (row, ignore) -> new Course(new CourseKey(row.getString(1), row.getInt(2)), row.getString(3)),
                student.school(), student.nr());
    }

    private List<StudentKey> studentsOf(CourseKey course, String link) {
        return jdbc.query("SELECT DISTINCT school, nr FROM %s WHERE dept = ? AND code = ? ORDER BY school, nr".formatted(link),
                (row, ignore) -> new StudentKey(row.getString(1), row.getInt(2)), course.dept(), course.code());
    }

    /** Asserts that the student has the courses the link leads to, each once and in the order of their keys. */
    private void assertCourses(Courses student) {
        String link = switch (student) {
            case WithExams ignore -> "distinct_exam";
            case WithExamsJoined ignore -> "distinct_exam";
            case WithMembership ignore -> "distinct_member";
            case WithMembershipJoined ignore -> "distinct_member";
            default -> "distinct_lesson";
        };
        var expected = coursesOf(student.id(), link).stream().map(course -> switch (student) {
            case WithTitles ignore -> new CourseTitle(course.title());
            case WithTitlesJoined ignore -> new CourseTitle(course.title());
            case WithEntities ignore -> course;
            case WithEntitiesJoined ignore -> course;
            default -> new CourseLine(course.id(), course.title());
        }).toList();
        assertEquals(expected, student.courses(), () -> "The courses of " + student.id());
    }

    private static Stream<Class<? extends Courses>> projections() {
        return Stream.of(WithLines.class, WithLinesJoined.class, WithTitles.class, WithTitlesJoined.class,
                WithEntities.class, WithEntitiesJoined.class, WithExams.class, WithExamsJoined.class,
                WithMembership.class, WithMembershipJoined.class);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private QueryBuilder<Student, Courses, StudentKey> select(Class<? extends Courses> type) {
        return (QueryBuilder) orm.entity(Student.class).select((Class) type);
    }

    /** The data has what the tests are about: students with a course more than once, and one without courses. */
    @Test
    void rowsRepeat() {
        assertTrue(jdbc.queryForObject("SELECT MAX(n) FROM (SELECT COUNT(*) AS n FROM distinct_lesson WHERE dept IS NOT NULL GROUP BY school, nr, dept, code)", Integer.class) > 2);
        assertTrue(jdbc.queryForObject("SELECT MAX(attempt) FROM distinct_exam", Integer.class) > 2);
        assertEquals(List.of(), coursesOf(new StudentKey("A", 5), "distinct_lesson"));
    }

    @ParameterizedTest
    @MethodSource("projections")
    void elementIsInTheListOnce(Class<? extends Courses> type) {
        var students = capture(() -> select(type).getResultList());
        assertEquals(15, students.size());
        assertEquals(type.getSimpleName().endsWith("Joined") ? 1 : 2, statements.size(), statements::toString);
        students.forEach(this::assertCourses);
        assertEquals(List.of(), students.stream().filter(student -> student.id().equals(new StudentKey("A", 5)))
                .findFirst().orElseThrow().courses());
    }

    /** The rows of an element follow each other whatever the query selects, and in whatever order. */
    @ParameterizedTest
    @MethodSource("projections")
    void queryChoosesTheRowsAndTheirOrder(Class<? extends Courses> type) {
        Map<String, UnaryOperator<QueryBuilder<Student, Courses, StudentKey>>> queries = Map.of(
                "WHERE school <> 'B' ORDER BY name, school, nr", query -> query.where(Metamodel.of(Student.class, "id.school"), NOT_EQUALS, "B").orderBy(NAME, ID),
                "ORDER BY name DESC, school DESC, nr DESC", query -> query.orderByDescending(NAME, ID),
                "ORDER BY school DESC, nr DESC", query -> query.orderByDescending(ID),
                "ORDER BY nr, school", query -> query.orderBy(Metamodel.of(Student.class, "id.nr"), Metamodel.of(Student.class, "id.school")),
                "ORDER BY name, school, nr LIMIT 4", query -> query.orderBy(NAME, ID).limit(4),
                "ORDER BY name, school, nr OFFSET 3 ROWS FETCH NEXT 5 ROWS ONLY", query -> query.orderBy(NAME, ID).offset(3).limit(5),
                "WHERE name = 'name 4' ORDER BY school, nr LIMIT 1", query -> query.where(NAME, EQUALS, "name 4").orderBy(ID).limit(1),
                "WHERE school = 'C' AND nr IN (2, 5) OR school = 'A' AND nr = 1 ORDER BY school, nr", query -> query
                        .where(ID, IN, List.of(new StudentKey("C", 5), new StudentKey("A", 1), new StudentKey("C", 2))).orderBy(ID));
        queries.forEach((sql, query) -> {
            var students = query.apply(select(type)).getResultList();
            var keys = jdbc.query("SELECT school, nr FROM distinct_student " + sql,
                    (row, ignore) -> new StudentKey(row.getString(1), row.getInt(2)));
            assertEquals(keys, students.stream().map(Courses::id).toList(), sql);
            students.forEach(this::assertCourses);
        });
    }

    /** Students of the same name are equal in the order of the query, which leaves their rows to the keys. */
    @ParameterizedTest
    @MethodSource("projections")
    void orderLeavesRowsEqual(Class<? extends Courses> type) {
        var students = select(type).orderBy(NAME).getResultList();
        assertEquals(15, students.stream().map(Courses::id).distinct().count());
        students.forEach(this::assertCourses);
    }

    @ParameterizedTest
    @MethodSource("projections")
    void pagesSlicesAndSingleRowsHoldTheElementsOnce(Class<? extends Courses> type) {
        var page = select(type).page(Pageable.ofSize(4).sortBy(NAME).sortBy(ID));
        assertEquals(15, page.totalCount());
        assertEquals(4, page.content().size());
        page.content().forEach(this::assertCourses);
        var slice = select(type).slice(Pageable.ofSize(7).sortBy(ID));
        assertEquals(7, slice.content().size());
        assertTrue(slice.hasNext());
        slice.content().forEach(this::assertCourses);
        assertCourses(select(type).where(ID, EQUALS, new StudentKey("B", 2)).getSingleResult());
        assertCourses(select(type).where(ID, EQUALS, new StudentKey("B", 5)).getOptionalResult().orElseThrow());
    }

    @ParameterizedTest
    @MethodSource("projections")
    void windowsHoldTheElementsOnce(Class<? extends Courses> type) {
        var first = select(type).scroll(Scrollable.of(Metamodel.key(ID), 6));
        var second = select(type).scroll(first.next());
        var third = select(type).scroll(second.next());
        assertEquals(15, Stream.of(first, second, third).flatMap(window -> window.content().stream()).map(Courses::id).distinct().count());
        for (var window : List.of(first, second, third)) {
            window.content().forEach(this::assertCourses);
        }
    }

    /** A query whose rows cannot be joined reads the joined list by a statement of its own. */
    @ParameterizedTest
    @MethodSource("projections")
    void distinctQueryHoldsTheElementsOnce(Class<? extends Courses> type) {
        var students = capture(() -> select(type).distinct().getResultList());
        assertEquals(2, statements.size(), statements::toString);
        assertEquals(15, students.size());
        students.forEach(this::assertCourses);
    }

    /** Asserts that the course has the students the link leads to, each once, and each with their own courses once. */
    private void assertStudents(CourseKey course, String link, List<? extends Courses> students) {
        assertEquals(studentsOf(course, link), students.stream().map(Courses::id).toList(), () -> "The students of " + course);
        students.forEach(this::assertCourses);
    }

    @Test
    void elementIsOnceInTheListsOfEveryLevel() {
        var courses = orm.entity(Course.class);
        var apart = capture(() -> courses.select(ApartApart.class).getResultList());
        assertEquals(3, statements.size(), statements::toString);
        apart.forEach(course -> assertStudents(course.id(), "distinct_lesson", course.students()));
        capture(() -> courses.select(ApartJoined.class).getResultList())
                .forEach(course -> assertStudents(course.id(), "distinct_lesson", course.students()));
        capture(() -> courses.select(JoinedApart.class).getResultList())
                .forEach(course -> assertStudents(course.id(), "distinct_lesson", course.students()));
        assertEquals(2, statements.size(), statements::toString);
        var joined = capture(() -> courses.select(JoinedJoined.class).orderByDescending(COURSE_ID).limit(5).getResultList());
        assertEquals(1, statements.size(), statements::toString);
        assertEquals(5, joined.size());
        joined.forEach(course -> assertStudents(course.id(), "distinct_lesson", course.students()));
    }

    @Test
    void oneOfTwoLevelsFindsAnElementMoreThanOnce() {
        var courses = orm.entity(Course.class);
        var members = capture(() -> courses.select(MembersJoined.class).getResultList());
        assertEquals(1, statements.size(), statements::toString);
        assertEquals(9, members.size());
        members.forEach(course -> assertStudents(course.id(), "distinct_member", course.students()));
        var lessons = capture(() -> courses.select(JoinedMembership.class).getResultList());
        assertEquals(1, statements.size(), statements::toString);
        assertEquals(9, lessons.size());
        lessons.forEach(course -> assertStudents(course.id(), "distinct_lesson", course.students()));
    }

    /** Both keys are compared where a row can repeat. The coupling table holds a pair once, so there is nothing to compare. */
    @Test
    void statementOrdersByBothKeysOnlyWhereARowCanRepeat() {
        capture(() -> select(WithTitles.class).where(ID, EQUALS, new StudentKey("A", 1)).getResultList());
        assertEquals("""
                SELECT ct.title, l.school, l.nr, ct.dept, ct.code
                FROM distinct_course ct
                INNER JOIN distinct_lesson l ON l.dept = ct.dept AND l.code = ct.code
                WHERE l.school = ? AND l.nr = ?
                ORDER BY l.school, l.nr, ct.dept, ct.code""", statements.getLast());
        capture(() -> select(WithMembership.class).where(ID, EQUALS, new StudentKey("A", 1)).getResultList());
        assertEquals("""
                SELECT cl.dept, cl.code, cl.title, m.school, m.nr
                FROM distinct_course cl
                INNER JOIN distinct_member m ON m.dept = cl.dept AND m.code = cl.code
                WHERE m.school = ? AND m.nr = ?
                ORDER BY cl.dept, cl.code""", statements.getLast());
    }

    /** An entity of the list is the one the transaction holds, whose columns are not read again. */
    @Test
    void entityIsTheInstanceOfTheTransaction() {
        var transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        transaction.setIsolationLevel(ISOLATION_REPEATABLE_READ);
        transaction.executeWithoutResult(ignore -> {
            var courses = orm.entity(Course.class).findAll();
            for (var type : List.of(WithEntities.class, WithEntitiesJoined.class)) {
                for (var student : select(type).getResultList()) {
                    assertCourses(student);
                    student.courses().forEach(course -> assertSame(courses.get(courses.indexOf(course)), course));
                }
            }
        });
    }

    /** The lists of many rows are read in parts, by more than one statement. */
    @Test
    void rowsOfMoreThanOneStatementHoldTheElementsOnce() {
        jdbc.execute("INSERT INTO distinct_student SELECT 'Z', x, 'many' FROM SYSTEM_RANGE(1, 2100)");
        jdbc.execute("INSERT INTO distinct_lesson SELECT 1000 + n.x * 10 + k.x, 'Z', n.x, 'a', 1 + MOD(k.x, 2) FROM SYSTEM_RANGE(1, 2100) n, SYSTEM_RANGE(0, 3) k");
        var expected = coursesOf(new StudentKey("Z", 1), "distinct_lesson").stream().map(course -> new CourseLine(course.id(), course.title())).toList();
        assertEquals(2, expected.size());
        for (var type : List.of(WithLines.class, WithLinesJoined.class)) {
            var students = capture(() -> select(type).where(NAME, EQUALS, "many").getResultList());
            assertEquals(type == WithLines.class, statements.size() > 2, statements.size() + " statements");
            assertEquals(2100, students.size());
            students.forEach(student -> assertEquals(expected, student.courses()));
        }
    }
}
