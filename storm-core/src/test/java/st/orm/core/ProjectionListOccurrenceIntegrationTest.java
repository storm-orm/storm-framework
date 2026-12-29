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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.Operator.EQUALS;
import static st.orm.core.template.SqlInterceptor.observe;
import static st.orm.core.template.TemplateString.raw;
import static st.orm.core.template.TemplateString.wrap;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import st.orm.Data;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.Pageable;
import st.orm.PersistenceException;
import st.orm.Projected;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.Ref;
import st.orm.core.template.ORMTemplate;

/**
 * Queries of a projection, and the lists of one, that hold a table more than once: a path names the row it is about, whichever
 * other rows of that table the projection reads.
 */
public class ProjectionListOccurrenceIntegrationTest {

    @DbTable("occ_firm")
    public record Firm(@PK(generation = NONE) Integer id, String name) implements Entity<Integer> {}

    @DbTable("occ_dept")
    public record Dept(@PK(generation = NONE) Integer id, String name, @FK Firm firm, @Nullable @FK Ref<Staff> head)
            implements Entity<Integer> {}

    @DbTable("occ_staff")
    public record Staff(@PK(generation = NONE) Integer id, String name, @Nullable @FK Dept dept, @Nullable @FK Ref<Staff> boss)
            implements Entity<Integer> {}

    @ProjectionOf(Staff.class)
    public record StaffName(@PK Integer id, String name) implements Projection<Integer> {}

    /** An element that joins the table of the elements once more. */
    @ProjectionOf(Staff.class)
    public record StaffWithBoss(@PK Integer id, String name, @Nullable @FK StaffName boss) implements Projection<Integer> {}

    @ProjectionOf(Staff.class)
    public record StaffWithBossEntity(@PK Integer id, String name, @Nullable @FK Staff boss) implements Projection<Integer> {}

    /** The element leaves its key out and joins the same table. */
    @ProjectionOf(Staff.class)
    public record BossOnly(@Nullable @FK Staff boss) implements Data {}

    @ProjectionOf(Staff.class)
    public record Reports(@PK Integer id, @Nullable @FK Staff boss, List<StaffWithBoss> reports) implements Projection<Integer> {}

    @ProjectionOf(Staff.class)
    public record ReportsJoined(@PK Integer id, @Nullable @FK Staff boss,
                                @Projected(through = Staff.class, joined = true) List<StaffWithBoss> reports)
            implements Projection<Integer> {}

    @ProjectionOf(Staff.class)
    public record ReportsEntity(@PK Integer id, @Nullable @FK Staff boss, List<StaffWithBossEntity> reports) implements Projection<Integer> {}

    @ProjectionOf(Staff.class)
    public record ReportsEntityJoined(@PK Integer id, @Nullable @FK Staff boss,
                                      @Projected(through = Staff.class, joined = true) List<StaffWithBossEntity> reports)
            implements Projection<Integer> {}

    @ProjectionOf(Staff.class)
    public record ReportsBossOnly(@PK Integer id, List<BossOnly> reports) implements Projection<Integer> {}

    @ProjectionOf(Staff.class)
    public record ReportsBossOnlyJoined(@PK Integer id, @Projected(through = Staff.class, joined = true) List<BossOnly> reports)
            implements Projection<Integer> {}

    /** The elements join the type the list goes through by a key of their own. */
    @ProjectionOf(Firm.class)
    public record FirmHeads(@PK Integer id, @Projected(through = Dept.class) List<Staff> heads) implements Projection<Integer> {}

    @ProjectionOf(Firm.class)
    public record FirmHeadsJoined(@PK Integer id, @Projected(through = Dept.class, joined = true) List<Staff> heads)
            implements Projection<Integer> {}

    @ProjectionOf(Firm.class)
    public record FirmStaff(@PK Integer id, List<DeptStaff> depts) implements Projection<Integer> {}

    @ProjectionOf(Dept.class)
    public record DeptStaff(@PK Integer id, @FK Firm firm, List<Staff> staff) implements Projection<Integer> {}

    private DriverManagerDataSource dataSource;
    private Connection keepAlive;
    private ORMTemplate orm;
    private final List<String> statements = new ArrayList<>();

    @BeforeEach
    void setUp() throws SQLException {
        dataSource = new DriverManagerDataSource("jdbc:h2:mem:projection_list_occurrence");
        keepAlive = dataSource.getConnection();
        try (Statement statement = keepAlive.createStatement()) {
            statement.execute("CREATE TABLE occ_firm (id INT PRIMARY KEY, name VARCHAR(20) NOT NULL)");
            statement.execute("CREATE TABLE occ_dept (id INT PRIMARY KEY, name VARCHAR(20) NOT NULL, firm_id INT NOT NULL, head_id INT)");
            statement.execute("CREATE TABLE occ_staff (id INT PRIMARY KEY, name VARCHAR(20) NOT NULL, dept_id INT, boss_id INT)");
            statement.execute("INSERT INTO occ_firm VALUES (1, 'one'), (2, 'two'), (3, 'three')");
            // Staff 10 works in dept 100 of firm 1, and heads dept 200 of firm 2.
            statement.execute("INSERT INTO occ_dept VALUES (100, 'a', 1, 11), (200, 'b', 2, 10), (201, 'c', 2, 10), (202, 'd', 2, NULL)");
            statement.execute("INSERT INTO occ_staff VALUES (10, 'ann', 100, NULL), (11, 'bob', NULL, 10), (12, 'cid', 200, 10), (13, 'dan', 201, 11), (14, 'eve', 100, 14)");
        }
        orm = ORMTemplate.of(dataSource);
    }

    @AfterEach
    void tearDown() throws SQLException {
        keepAlive.createStatement().execute("SHUTDOWN");
    }

    private <T> T capture(Supplier<T> supplier) {
        statements.clear();
        return observe(sql -> statements.add(sql.statement()), supplier);
    }

    private static Metamodel<Staff, Integer> staffId() {
        return Metamodel.of(Staff.class, "id");
    }

    private static String reports(List<List<Integer>> ids) {
        return ids.toString();
    }

    private static final String REPORTS = "[[11, 12], [13], [], [], [14]]";

    @Test
    void selfReferenceBatched() {
        var staff = capture(() -> orm.entity(Staff.class).select(Reports.class).orderBy(staffId()).getResultList());
        assertEquals(REPORTS, reports(staff.stream().map(it -> it.reports().stream().map(StaffWithBoss::id).toList()).toList()), statements::toString);
        for (var it : staff) {
            for (var report : it.reports()) {
                assertEquals(it.id(), report.boss().id());
            }
        }
    }

    @Test
    void selfReferenceJoined() {
        var staff = capture(() -> orm.entity(Staff.class).select(ReportsJoined.class).orderBy(staffId()).getResultList());
        assertEquals(REPORTS, reports(staff.stream().map(it -> it.reports().stream().map(StaffWithBoss::id).toList()).toList()), statements::toString);
        assertEquals("[null, 10, 10, 11, 14]", staff.stream().map(it -> it.boss() == null ? null : it.boss().id()).toList().toString());
        assertEquals(1, statements.size());
    }

    @Test
    void selfReferenceEntityBatched() {
        var staff = capture(() -> orm.projection(ReportsEntity.class).findAll());
        assertEquals(REPORTS, reports(staff.stream().map(it -> it.reports().stream().map(StaffWithBossEntity::id).toList()).toList()), statements::toString);
    }

    @Test
    void selfReferenceEntityJoined() {
        var staff = capture(() -> orm.projection(ReportsEntityJoined.class).findAll());
        assertEquals(REPORTS, reports(staff.stream().map(it -> it.reports().stream().map(StaffWithBossEntity::id).toList()).toList()), statements::toString);
        assertEquals(1, statements.size());
    }

    @Test
    void selfReferenceWithoutKeyBatched() {
        var staff = capture(() -> orm.projection(ReportsBossOnly.class).findAll());
        assertEquals("[[10, 10], [11], [], [], [14]]", reports(staff.stream().map(it -> it.reports().stream().map(r -> r.boss().id()).toList()).toList()), statements::toString);
    }

    @Test
    void selfReferenceWithoutKeyJoined() {
        var staff = capture(() -> orm.projection(ReportsBossOnlyJoined.class).findAll());
        assertEquals("[[10, 10], [11], [], [], [14]]", reports(staff.stream().map(it -> it.reports().stream().map(r -> r.boss().id()).toList()).toList()), statements::toString);
    }

    private static final String HEADS = "[[11], [10, 10], []]";

    @Test
    void linkIsAlsoJoinedByTheElementsBatched() {
        var firms = capture(() -> orm.projection(FirmHeads.class).findAll());
        assertEquals(HEADS, reports(firms.stream().map(it -> it.heads().stream().map(Staff::id).toList()).toList()), statements::toString);
        assertEquals(orm.entity(Staff.class).getById(10), firms.get(1).heads().getFirst());
    }

    @Test
    void linkIsAlsoJoinedByTheElementsJoined() {
        var firms = capture(() -> orm.projection(FirmHeadsJoined.class).findAll());
        assertEquals(HEADS, reports(firms.stream().map(it -> it.heads().stream().map(Staff::id).toList()).toList()), statements::toString);
        assertEquals(orm.entity(Staff.class).getById(10), firms.get(1).heads().getFirst());
    }

    @Test
    void nestedEntitiesThatHoldTheParents() {
        var firms = capture(() -> orm.projection(FirmStaff.class).findAll());
        assertEquals("[[[10, 14]], [[12], [13], []], []]", firms.stream().map(it -> it.depts().stream()
                .map(dept -> dept.staff().stream().map(Staff::id).toList()).toList()).toList().toString(), statements::toString);
    }

    /** The order names a table that the projection joins, whose key has the name of the key of the projection. */
    @ProjectionOf(Staff.class)
    public record StaffOfDept(@PK Integer id, @Nullable @FK Dept dept, List<StaffName> reports) implements Projection<Integer> {}

    @ProjectionOf(Staff.class)
    public record StaffOfDeptJoined(@PK Integer id, @Nullable @FK Dept dept,
                                    @Projected(through = Staff.class, joined = true) List<StaffName> reports)
            implements Projection<Integer> {}

    @Test
    void orderByTheKeyOfAnotherTable() {
        Metamodel<Dept, Integer> deptId = Metamodel.of(Dept.class, "id");
        for (int size : List.of(2, 10)) {
            var pageable = Pageable.ofSize(size).sortByDescending(deptId).sortBy(staffId());
            List<StaffOfDept> batched = capture(() -> orm.entity(Staff.class).select(StaffOfDept.class).page(pageable).content());
            List<StaffOfDeptJoined> joined = capture(() -> orm.entity(Staff.class).select(StaffOfDeptJoined.class).page(pageable).content());
            assertEquals(batched.stream().map(StaffOfDept::id).toList(), joined.stream().map(StaffOfDeptJoined::id).toList(), statements::toString);
        }
    }

    /** The elements join the type the list goes through as a projection of it. */
    @ProjectionOf(Dept.class)
    public record DeptName(@PK Integer id, String name) implements Projection<Integer> {}

    @ProjectionOf(Staff.class)
    public record StaffInDept(@PK Integer id, @Nullable @FK DeptName dept) implements Projection<Integer> {}

    @ProjectionOf(Firm.class)
    public record FirmHeadsInDept(@PK Integer id, @Projected(through = Dept.class) List<StaffInDept> heads) implements Projection<Integer> {}

    @ProjectionOf(Firm.class)
    public record FirmHeadsInDeptJoined(@PK Integer id, @Projected(through = Dept.class, joined = true) List<StaffInDept> heads)
            implements Projection<Integer> {}

    @Test
    void linkIsAlsoJoinedByTheElementsAsAProjection() {
        var firms = capture(() -> orm.projection(FirmHeadsInDept.class).findAll());
        assertEquals(HEADS, reports(firms.stream().map(it -> it.heads().stream().map(StaffInDept::id).toList()).toList()), statements::toString);
        assertEquals(new StaffInDept(10, new DeptName(100, "a")), firms.get(1).heads().getFirst());
        var joined = capture(() -> orm.projection(FirmHeadsInDeptJoined.class).findAll());
        assertEquals(HEADS, reports(joined.stream().map(it -> it.heads().stream().map(StaffInDept::id).toList()).toList()), statements::toString);
        assertEquals(new StaffInDept(10, new DeptName(100, "a")), joined.get(1).heads().getFirst());
    }

    /** The head of a department is an entity that holds the department it works in. */
    @ProjectionOf(Dept.class)
    public record DeptWithHead(@PK Integer id, String name, @Nullable @FK Staff head) implements Projection<Integer> {}

    @ProjectionOf(Firm.class)
    public record FirmDepts(@PK Integer id, List<DeptWithHead> depts) implements Projection<Integer> {}

    @ProjectionOf(Firm.class)
    public record FirmDeptsJoined(@PK Integer id, @Projected(through = Dept.class, joined = true) List<DeptWithHead> depts) implements Projection<Integer> {}

    @Test
    void elementsReachTheirOwnTableThroughAnEntityBatched() {
        var firms = capture(() -> orm.projection(FirmDepts.class).findAll());
        assertEquals("[[100], [200, 201, 202], []]", reports(firms.stream().map(it -> it.depts().stream().map(DeptWithHead::id).toList()).toList()), statements::toString);
    }

    @Test
    void elementsReachTheirOwnTableThroughAnEntityJoined() {
        var firms = capture(() -> orm.projection(FirmDeptsJoined.class).findAll());
        assertEquals("[[100], [200, 201, 202], []]", reports(firms.stream().map(it -> it.depts().stream().map(DeptWithHead::id).toList()).toList()), statements::toString);
    }

    /** The documentation: a query on the projection can filter and sort by every column of the entity's own table. */
    @Test
    void conditionOnTheSourceOfAProjectionThatHoldsAnotherRowOfIt() {
        Metamodel<Staff, String> name = Metamodel.of(Staff.class, "name");
        var staff = capture(() -> orm.projection(StaffWithBossEntity.class).select().widen().where(name, EQUALS, "bob").getResultList());
        assertEquals(List.of(11), staff.stream().map(StaffWithBossEntity::id).toList(), statements::toString);
    }

    @Test
    void readByTheKeyOfAProjectionThatHoldsAnotherRowOfItsSource() {
        var repository = orm.projection(StaffWithBossEntity.class);
        assertEquals("cid", repository.getById(12).name());
        assertEquals(List.of("bob"), repository.findAllById(List.of(11)).stream().map(StaffWithBossEntity::name).toList());
        assertEquals("cid", repository.ref(12).fetch().name());
        assertEquals("cid", orm.entity(Staff.class).select(StaffWithBossEntity.class).where(12).getSingleResult().name());
    }

    /** The documented way: the query starts from the entity and selects the projection. */
    @Test
    void conditionInAQueryOfTheEntityThatSelectsSuchAProjection() {
        Metamodel<Staff, String> name = Metamodel.of(Staff.class, "name");
        var staff = capture(() -> orm.entity(Staff.class).select(StaffWithBossEntity.class).where(name, EQUALS, "bob").getResultList());
        assertEquals(List.of(11), staff.stream().map(StaffWithBossEntity::id).toList(), statements::toString);
    }

    @Test
    void orderInAQueryOfTheEntityThatSelectsSuchAProjection() {
        Metamodel<Staff, Integer> id = Metamodel.of(Staff.class, "id");
        var staff = capture(() -> orm.entity(Staff.class).select(StaffWithBossEntity.class).orderByDescending(id).getResultList());
        assertEquals(List.of(14, 13, 12, 11, 10), staff.stream().map(StaffWithBossEntity::id).toList(), statements::toString);
    }

    @Test
    void orderBySourceInAQueryOfSuchAProjection() {
        Metamodel<Staff, Integer> id = Metamodel.of(Staff.class, "id");
        var staff = capture(() -> orm.projection(StaffWithBossEntity.class).select().widen().orderByDescending(id).getResultList());
        assertEquals(List.of(14, 13, 12, 11, 10), staff.stream().map(StaffWithBossEntity::id).toList(), statements::toString);
    }

    @ProjectionOf(Staff.class)
    public record StaffWithBossRef(@PK Integer id, String name, @Nullable @FK Ref<Staff> boss) implements Projection<Integer> {}

    /** The source names the row itself, and not the one the reference of the projection leads to. */
    @Test
    void conditionOnTheSourceOfAProjectionThatRefersToAnotherRowOfIt() {
        Metamodel<Staff, String> name = Metamodel.of(Staff.class, "name");
        var staff = orm.projection(StaffWithBossRef.class).select().widen().where(name, EQUALS, "bob").getResultList();
        assertEquals(List.of(11), staff.stream().map(StaffWithBossRef::id).toList());
    }

    /**
     * A query that joins the source itself names that join, unless the projection reads a row of the source as well: the
     * source then names that row, and the condition of the join the rows the join adds.
     */
    @Test
    void conditionOnTheSourceThatTheQueryJoins() {
        Metamodel<Staff, String> name = Metamodel.of(Staff.class, "name");
        var bosses = orm.projection(StaffWithBossRef.class).select().innerJoin(Staff.class)
                .on(raw("\0 = \0", Metamodel.of(Staff.class, "boss"), Metamodel.of(StaffWithBossRef.class, "id")))
                .where(name, EQUALS, "bob").getResultList();
        assertEquals(List.of(10), bosses.stream().map(StaffWithBossRef::id).toList());
        // Ann is the boss of bob and of cid, and only bob has a report to join.
        var reportsToAnn = capture(() -> orm.projection(StaffWithBossEntity.class).select().innerJoin(Staff.class)
                .on(raw("\0 = \0", Metamodel.of(Staff.class, "boss"), Metamodel.of(StaffWithBossEntity.class, "id")))
                .where(name, EQUALS, "ann").getResultList());
        assertEquals(List.of(11), reportsToAnn.stream().map(StaffWithBossEntity::id).toList(), statements::toString);
        assertTrue(statements.getFirst().contains("INNER JOIN occ_staff s ON s.boss_id = swbe.id\nWHERE s1.name = ?"), statements::toString);
    }

    /** The projection does not read the row of the source as a whole, and the boss is another row than the one a path names. */
    @Test
    void theSourceIsNotSelectedFromItsProjection() {
        var exception = assertThrows(PersistenceException.class,
                () -> orm.selectFrom(StaffWithBossEntity.class, Staff.class, wrap(Staff.class)).getResultList());
        assertTrue(exception.getMessage().contains("Staff is not part of this query"), exception::getMessage);
    }
}
