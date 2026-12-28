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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IN;
import static st.orm.Operator.NOT_IN;

import java.sql.SQLException;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import st.orm.DbColumn;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.Ref;
import st.orm.core.template.ORMTemplate;

/**
 * Compound keys whose components are references, or have a column name of their own, and the rows that refer to them.
 */
public class CompoundKeyComponentIntegrationTest {

    public record Team(@PK(generation = NONE) Integer id, String name) implements Entity<Integer> {}
    public record Person(@PK(generation = NONE) Integer id, String name) implements Entity<Integer> {}

    /** A key of two references. */
    public record MembershipKey(@FK Ref<Team> team, @FK Ref<Person> person) {}
    public record Membership(@PK(generation = NONE) MembershipKey id, String note) implements Entity<MembershipKey> {}

    /** A key of a value and two references, of which the columns have names of their own. */
    public record ShiftKey(@DbColumn("shift_day") int day, @FK("worker_id") Ref<Person> person, @FK Ref<Badge> badge) {}
    public record Badge(@PK(generation = NONE) Integer id, String color) implements Entity<Integer> {}
    public record Shift(@PK(generation = NONE) ShiftKey id, String note) implements Entity<ShiftKey> {}

    public record Audit(@PK(generation = NONE) Integer id, @Nullable @FK Membership membership, @Nullable @FK Shift shift) implements Entity<Integer> {}
    public record AuditRef(@PK(generation = NONE) Integer id, @Nullable @FK Ref<Membership> membership, @Nullable @FK Ref<Shift> shift) implements Entity<Integer> {}

    private ORMTemplate orm;

    private static MembershipKey membershipKey(int team, int person) {
        return new MembershipKey(Ref.of(Team.class, team), Ref.of(Person.class, person));
    }

    private static ShiftKey shiftKey(int day, int person, int badge) {
        return new ShiftKey(day, Ref.of(Person.class, person), Ref.of(Badge.class, badge));
    }

    @BeforeEach
    void setUp() throws SQLException {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:compound_key_component;DB_CLOSE_DELAY=-1");
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.execute("""
                    DROP ALL OBJECTS;
                    CREATE TABLE team (id INTEGER PRIMARY KEY, name VARCHAR(10) NOT NULL);
                    CREATE TABLE person (id INTEGER PRIMARY KEY, name VARCHAR(10) NOT NULL);
                    CREATE TABLE badge (id INTEGER PRIMARY KEY, color VARCHAR(10) NOT NULL);
                    CREATE TABLE membership (team_id INTEGER, person_id INTEGER, note VARCHAR(10) NOT NULL, PRIMARY KEY (team_id, person_id));
                    CREATE TABLE shift (shift_day INTEGER, worker_id INTEGER, badge_id INTEGER, note VARCHAR(10) NOT NULL,
                        PRIMARY KEY (shift_day, worker_id, badge_id));
                    CREATE TABLE audit (id INTEGER PRIMARY KEY, team_id INTEGER, person_id INTEGER, shift_day INTEGER, worker_id INTEGER, badge_id INTEGER);
                    CREATE TABLE audit_ref (id INTEGER PRIMARY KEY, team_id INTEGER, person_id INTEGER, shift_day INTEGER, worker_id INTEGER, badge_id INTEGER);
                    INSERT INTO team VALUES (7, 'seven'), (8, 'eight');
                    INSERT INTO person VALUES (1, 'ann'), (2, 'bob');
                    INSERT INTO badge VALUES (5, 'red'), (6, 'blue');
                    INSERT INTO membership VALUES (7, 1, 'a'), (7, 2, 'b'), (8, 1, 'c');
                    INSERT INTO shift VALUES (3, 1, 5, 'x'), (3, 2, 6, 'y'), (4, 1, 6, 'z');
                    """);
        }
        orm = ORMTemplate.of(dataSource);
    }

    @Test
    void rowIsFoundByAKeyOfReferences() {
        var memberships = orm.entity(Membership.class);
        assertEquals("b", memberships.getById(membershipKey(7, 2)).note());
        assertTrue(memberships.findById(membershipKey(8, 2)).isEmpty());
        assertEquals(List.of("a", "c"), memberships.findAllById(List.of(membershipKey(7, 1), membershipKey(8, 1), membershipKey(8, 2))).stream()
                .map(Membership::note).sorted().toList());
        assertEquals("seven", memberships.getById(membershipKey(7, 2)).id().team().fetch().name());
    }

    @Test
    void rowWithAKeyOfReferencesIsWritten() {
        var memberships = orm.entity(Membership.class);
        memberships.insert(new Membership(membershipKey(8, 2), "d"));
        assertEquals("d", memberships.getById(membershipKey(8, 2)).note());
        memberships.update(new Membership(membershipKey(8, 2), "e"));
        assertEquals("e", memberships.getById(membershipKey(8, 2)).note());
        memberships.remove(memberships.getById(membershipKey(8, 2)));
        memberships.removeById(membershipKey(7, 2));
        assertEquals(List.of(membershipKey(7, 1), membershipKey(8, 1)), memberships.findAll().stream().map(Membership::id).toList());
    }

    @Test
    void rowWithAKeyOfValuesAndReferencesIsWritten() {
        var shifts = orm.entity(Shift.class);
        shifts.insert(new Shift(shiftKey(4, 2, 5), "w"));
        assertEquals("w", shifts.getById(shiftKey(4, 2, 5)).note());
        shifts.update(new Shift(shiftKey(4, 2, 5), "v"));
        assertEquals(new Shift(shiftKey(4, 2, 5), "v"), shifts.getById(shiftKey(4, 2, 5)));
        shifts.removeById(shiftKey(3, 1, 5));
        assertEquals(List.of("v", "y", "z"), shifts.findAll().stream().map(Shift::note).sorted().toList());
        assertEquals(List.of("y"), shifts.findAllById(List.of(shiftKey(3, 2, 6), shiftKey(3, 1, 5))).stream().map(Shift::note).toList());
    }

    @Test
    void conditionNamesTheKeyOrAComponent() {
        Metamodel<Membership, MembershipKey> key = Metamodel.of(Membership.class, "id");
        Metamodel<Membership, Team> team = Metamodel.of(Membership.class, "id.team");
        Metamodel<Shift, ShiftKey> shiftKey = Metamodel.of(Shift.class, "id");
        Metamodel<Shift, Integer> day = Metamodel.of(Shift.class, "id.day");
        Metamodel<Shift, Badge> badge = Metamodel.of(Shift.class, "id.badge");
        var memberships = orm.entity(Membership.class);
        var shifts = orm.entity(Shift.class);
        assertEquals(List.of("c"), memberships.select().where(key, EQUALS, membershipKey(8, 1)).getResultList().stream().map(Membership::note).toList());
        assertEquals(List.of("a", "b"), memberships.select().where(team, EQUALS, new Team(7, "seven")).orderBy(key).getResultList().stream().map(Membership::note).toList());
        assertEquals(List.of("a", "c"), memberships.select().where(key, IN, List.of(membershipKey(7, 1), membershipKey(8, 1))).orderBy(key).getResultList().stream().map(Membership::note).toList());
        assertEquals(List.of("y"), shifts.select().where(shiftKey, NOT_IN, List.of(shiftKey(3, 1, 5), shiftKey(4, 1, 6))).getResultList().stream().map(Shift::note).toList());
        assertEquals(List.of("x", "y"), shifts.select().where(day, EQUALS, 3).orderBy(shiftKey).getResultList().stream().map(Shift::note).toList());
        assertEquals(List.of("y", "z"), shifts.select().where(badge, EQUALS, new Badge(6, "blue")).orderBy(shiftKey).getResultList().stream().map(Shift::note).toList());
    }

    /** The columns of a foreign key are named as the columns of the key it refers to. */
    @Test
    void foreignKeyRefersToSuchAKey() {
        var membership = orm.entity(Membership.class).getById(membershipKey(7, 1));
        var shift = orm.entity(Shift.class).getById(shiftKey(4, 1, 6));
        var audits = orm.entity(Audit.class);
        audits.insert(new Audit(1, membership, shift));
        assertEquals(new Audit(1, membership, shift), audits.getById(1));
        Metamodel<Audit, Membership> path = Metamodel.of(Audit.class, "membership");
        Metamodel<Audit, Shift> shiftPath = Metamodel.of(Audit.class, "shift");
        assertEquals(1, audits.select().where(path, EQUALS, membership).getSingleResult().id());
        assertEquals(1, audits.select().where(shiftPath, EQUALS, shift).getSingleResult().id());
        assertTrue(audits.select().where(path, EQUALS, new Membership(membershipKey(8, 1), "c")).getResultList().isEmpty());
    }

    @Test
    void referenceRefersToSuchAKey() {
        var audits = orm.entity(AuditRef.class);
        audits.insert(new AuditRef(1, Ref.of(Membership.class, membershipKey(7, 1)), Ref.of(Shift.class, shiftKey(4, 1, 6))));
        audits.insert(new AuditRef(2, null, null));
        var audit = audits.getById(1);
        assertEquals("a", audit.membership().fetch().note());
        assertEquals("z", audit.shift().fetch().note());
        assertEquals(membershipKey(7, 1), audit.membership().id());
        assertNull(audits.getById(2).membership());
        Metamodel<AuditRef, Shift> shift = Metamodel.of(AuditRef.class, "shift");
        assertEquals("z", audits.select().fetch(shift).where(1).getSingleResult().shift().getOrNull().note());
        assertEquals(1, audits.select().where(shift, EQUALS, orm.entity(Shift.class).getById(shiftKey(4, 1, 6))).getSingleResult().id());
    }

    /** The references of a key are read as the ids that identify the row, wherever the key is. */
    @Test
    void componentOfAKeyIsNotFetchedWithTheRow() {
        Metamodel<Membership, Team> team = Metamodel.of(Membership.class, "id.team");
        Metamodel<AuditRef, Team> beyondReference = Metamodel.of(AuditRef.class, "membership.id.team");
        Metamodel<Audit, Team> beyondEntity = Metamodel.of(Audit.class, "membership.id.team");
        assertRefused("Cannot resolve 'id.team' on Membership: 'id.team' is part of a compound key", () -> orm.entity(Membership.class).select().fetch(team));
        assertRefused("Cannot resolve 'membership.id.team' on AuditRef: 'membership.id.team' is part of a compound key", () -> orm.entity(AuditRef.class).select().fetch(beyondReference));
        assertRefused("Cannot resolve 'membership.id.team' on Audit: 'membership.id.team' is part of a compound key", () -> orm.entity(Audit.class).select().fetch(beyondEntity));
    }

    private static void assertRefused(String message, Executable query) {
        var exception = assertThrows(PersistenceException.class, query);
        assertTrue(exception.getMessage().startsWith(message), exception.getMessage());
    }
}
