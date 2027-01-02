/*
 * Copyright 2024 - 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package st.orm.core;

import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toMap;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.GenerationStrategy.NONE;
import static st.orm.Operator.EQUALS;
import static st.orm.core.template.SqlInterceptor.observe;
import static st.orm.core.template.TemplateString.raw;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.Data;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.JoinType;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.Projection;
import st.orm.Ref;
import st.orm.core.model.Owner;
import st.orm.core.model.Owner_;
import st.orm.core.model.Pet;
import st.orm.core.model.PetExtension;
import st.orm.core.model.PetType;
import st.orm.core.model.Pet_;
import st.orm.core.model.Visit;
import st.orm.core.model.Visit_;
import st.orm.core.model.polymorphic.JoinedTreatment;
import st.orm.core.model.polymorphic.Treatment;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.QueryBuilder;
import st.orm.core.template.TypedJoinBuilder;

/**
 * A query of owners joins their pets, and the visits of those pets. A path such as {@code Visit_.pet.owner.lastName}
 * leads from a visit to the joined pet, and from there to the owner of the query, so neither is joined again. An outer
 * join can have a row without a match, for which the path reads the row that the key refers to.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class JoinedRowPathIntegrationTest {

    /** A pet whose type and owner are references, which a query joins only where it names a column of them. */
    @DbTable("pet")
    public record PetReference(@PK Integer id, String name, @FK Ref<PetType> type,
                               @Nullable @FK Ref<Owner> owner) implements Entity<Integer> {}

    @DbTable("pet")
    public record PetName(@PK Integer id, String name) implements Projection<Integer> {}

    /** The description of a visit, as a row that refers to the visit by its own key. */
    @DbTable("visit")
    public record VisitNote(@PK(generation = NONE) @FK("id") Visit visit, @Nullable String description) implements Entity<Visit> {}

    public record Values(@Nullable String first, @Nullable String second) {}

    public record VisitName(Visit visit, String name) {}

    public record OwnerVisit(@Nullable Owner owner, @Nullable Visit visit) {}

    public record OwnerVisitCount(@Nullable Owner owner, @Nullable Visit visit, long count) {}

    private static final List<JoinType> JOIN_TYPES = List.of(JoinType.inner(), JoinType.left(), JoinType.right());

    @Autowired
    private DataSource dataSource;

    private ORMTemplate orm;
    private String statement;
    private List<Owner> owners;
    private List<Pet> pets;
    private List<Visit> visits;
    private Map<Integer, String> typeNames;

    /**
     * Adds what leaves each join with a row that has no match: an owner without a pet, an owner with two pets that have no
     * visit, and a visit of a pet without an owner.
     */
    @BeforeEach
    void readRows() {
        orm = ORMTemplate.of(dataSource);
        var stray = orm.entity(Pet.class).findAll().stream().filter(pet -> pet.owner() == null).findFirst().orElseThrow();
        orm.entity(Visit.class).insert(new Visit(LocalDate.of(2023, 1, 9), "stray", stray));
        var first = orm.entity(Owner.class).getById(1);
        orm.entity(Owner.class).insert(new Owner(null, "Ann", "Petless", first.address(), null, 0));
        var unvisited = orm.entity(Owner.class).insertAndFetch(new Owner(null, "Bea", "Unvisited", first.address(), null, 0));
        for (var name : List.of("Ada", "Bo")) {
            orm.entity(Pet.class).insert(new Pet(null, name, LocalDate.of(2020, 1, 1), stray.type(), unvisited));
        }
        owners = orm.entity(Owner.class).findAll();
        pets = orm.entity(Pet.class).findAll();
        visits = orm.entity(Visit.class).findAll();
        typeNames = orm.entity(PetType.class).findAll().stream()
                .collect(toMap(PetType::id, PetType::name));
    }

    private <T> T capture(Supplier<T> query) {
        var statements = new ArrayList<String>();
        var result = new ArrayList<T>(1);
        observe(sql -> statements.add(sql.statement()), () -> result.add(query.get()));
        statement = statements.getFirst().replaceAll("\\s+", " ");
        return result.getFirst();
    }

    /** Returns how often the statement reads a table. */
    private long tables(String name) {
        return statement.split("(FROM|JOIN) " + name + " ", -1).length - 1;
    }

    /** A row of the joins, computed from the rows of the tables. */
    private record Line(@Nullable Owner owner, @Nullable Pet pet, @Nullable Visit visit) {}

    private static <T> boolean sameKey(@Nullable T left, @Nullable T right, Function<T, Integer> id) {
        return left != null && right != null && id.apply(left).equals(id.apply(right));
    }

    private List<Line> ownersAndPets(JoinType petJoin) {
        var ownersAndPets = new ArrayList<Line>();
        for (var owner : owners) {
            var matches = pets.stream().filter(pet -> sameKey(pet.owner(), owner, Owner::id)).toList();
            matches.forEach(pet -> ownersAndPets.add(new Line(owner, pet, null)));
            if (matches.isEmpty() && petJoin == JoinType.left()) {
                ownersAndPets.add(new Line(owner, null, null));
            }
        }
        if (petJoin == JoinType.right()) {
            pets.stream().filter(pet -> pet.owner() == null).forEach(pet -> ownersAndPets.add(new Line(null, pet, null)));
        }
        return ownersAndPets;
    }

    private List<Line> lines(JoinType petJoin, JoinType visitJoin) {
        var lines = new ArrayList<Line>();
        var matched = new HashSet<Visit>();
        for (var line : ownersAndPets(petJoin)) {
            var matches = visits.stream().filter(visit -> sameKey(visit.pet(), line.pet(), Pet::id)).toList();
            matches.forEach(visit -> lines.add(new Line(line.owner(), line.pet(), visit)));
            matched.addAll(matches);
            if (matches.isEmpty() && visitJoin == JoinType.left()) {
                lines.add(line);
            }
        }
        if (visitJoin == JoinType.right()) {
            visits.stream().filter(visit -> !matched.contains(visit)).forEach(visit -> lines.add(new Line(null, null, visit)));
        }
        return lines;
    }

    private record Path(Metamodel<?, ?> metamodel, Function<Line, @Nullable String> value) {}

    private static <T> Path path(Class<? extends Data> type, String path, Function<Line, @Nullable T> row, Function<T, @Nullable String> value) {
        return new Path(Metamodel.of(type, path), line -> {
            T found = row.apply(line);
            return found == null ? null : value.apply(found);
        });
    }

    /** Each pair of paths reads the values of the rows that the joins match, whatever the joins and the type of the pet. */
    @Test
    void pathsReadTheRowsThatTheJoinsMatch() {
        Function<Line, @Nullable Pet> petOfVisit = line -> line.visit() == null ? null : line.visit().pet();
        Function<Line, @Nullable Owner> ownerOfVisit = line -> petOfVisit.apply(line) == null ? null : petOfVisit.apply(line).owner();
        for (var pet : List.<Class<? extends Data>>of(Pet.class, PetReference.class, PetName.class)) {
            var paths = new ArrayList<>(List.of(
                    path(Owner.class, "lastName", Line::owner, Owner::lastName),
                    path(pet, "name", Line::pet, Pet::name),
                    path(Visit.class, "description", Line::visit, Visit::description),
                    path(Visit.class, "pet.name", petOfVisit, Pet::name),
                    path(Visit.class, "pet.type.name", petOfVisit, it -> typeNames.get(it.type().id())),
                    path(Visit.class, "pet.owner.lastName", ownerOfVisit, Owner::lastName),
                    path(Visit.class, "pet.owner.address.city.name", ownerOfVisit, it -> it.address().city() == null ? null : it.address().city().name())));
            if (pet != PetName.class) {
                paths.add(path(pet, "type.name", Line::pet, it -> typeNames.get(it.type().id())));
                paths.add(path(pet, "owner.lastName", line -> line.pet() == null ? null : line.pet().owner(), Owner::lastName));
            }
            for (var petJoin : JOIN_TYPES) {
                for (var visitJoin : JOIN_TYPES) {
                    var lines = lines(petJoin, visitJoin);
                    for (var first : paths) {
                        for (var second : paths) {
                            var owners = orm.selectFrom(Owner.class, Values.class, raw("\0, \0", first.metamodel(), second.metamodel()));
                            var joined = pet == PetName.class
                                    ? owners.join(petJoin, pet, "pn").on(raw("pn.owner_id = \0", Owner_.id))
                                    : owners.join(petJoin, pet, "").on(Owner.class);
                            var rows = capture(() -> joined.join(visitJoin, Visit.class, "").on(pet).getResultList());
                            var expected = lines.stream().map(line -> new Values(first.value().apply(line), second.value().apply(line)));
                            assertEquals(expected.collect(groupingBy(it -> it, counting())), rows.stream().collect(groupingBy(it -> it, counting())), statement);
                            if (pet != PetName.class && petJoin == JoinType.inner() && visitJoin == JoinType.inner()) {
                                assertEquals(1, tables("pet"), statement);
                                assertEquals(1, tables("owner"), statement);
                            }
                        }
                    }
                }
            }
        }
    }

    /** A projection of the pet has no owner, so the owner is joined from the row of the pet that the projection reads. */
    @Test
    void pathThatTheJoinedTypeDoesNotHaveStartsAtItsRow() {
        var query = orm.selectFrom(Owner.class, Values.class, raw("\0, \0", Visit_.pet.name, Visit_.pet.owner.lastName))
                .innerJoin(PetName.class).on(raw("\0 = \0", Owner_.id, 1))
                .innerJoin(Visit.class).on(PetName.class);
        var rows = capture(query::getResultList);
        assertTrue(statement.endsWith("INNER JOIN visit v ON v.pet_id = pn.id LEFT JOIN owner o1 ON pn.owner_id = o1.id"), statement);
        var expected = visits.stream().map(Visit::pet).map(pet -> new Values(pet.name(), pet.owner() == null ? null : pet.owner().lastName()));
        assertEquals(expected.collect(groupingBy(it -> it, counting())), rows.stream().collect(groupingBy(it -> it, counting())));
    }

    /** The rows are followed from the note to its visit, the pet of the visit and the owner of the pet. */
    @Test
    void joinedRowsAreFollowedOneAfterTheOther() {
        var lastName = Metamodel.<VisitNote, String>of(VisitNote.class, "visit.pet.owner.lastName");
        var typeName = Metamodel.<VisitNote, String>of(VisitNote.class, "visit.pet.type.name");
        var notes = orm.selectFrom(Owner.class, Values.class, raw("\0, \0", lastName, typeName))
                .innerJoin(Pet.class).on(Owner.class)
                .innerJoin(Visit.class).on(Pet.class)
                .innerJoin(VisitNote.class).on(Visit.class);
        var rows = capture(notes::getResultList);
        assertTrue(statement.startsWith("SELECT o.last_name, pt.name FROM owner o INNER JOIN pet p ON p.owner_id = o.id "
                + "INNER JOIN visit v ON v.pet_id = p.id INNER JOIN visit vn ON vn.id = v.id INNER JOIN pet_type pt ON p.type_id = pt.id"), statement);
        var expected = visits.stream().map(Visit::pet).filter(pet -> pet.owner() != null)
                .map(pet -> new Values(pet.owner().lastName(), typeNames.get(pet.type().id())));
        assertEquals(expected.collect(groupingBy(it -> it, counting())), rows.stream().collect(groupingBy(it -> it, counting())));
    }

    /** A left join that leaves a pet without a visit separates the two, while the visit still leads to the pet before it. */
    @Test
    void joinedRowsAreFollowedUpToAnOuterJoin() {
        var lastName = Metamodel.<VisitNote, String>of(VisitNote.class, "visit.pet.owner.lastName");
        var query = orm.selectFrom(Owner.class, Values.class, raw("\0, \0", Owner_.lastName, lastName))
                .innerJoin(Pet.class).on(Owner.class)
                .leftJoin(Visit.class).on(Pet.class)
                .innerJoin(VisitNote.class).on(Visit.class);
        var rows = capture(query::getResultList);
        assertEquals(visits.stream().filter(visit -> visit.pet().owner() != null).count(), rows.size());
        assertTrue(rows.stream().allMatch(row -> Objects.equals(row.first(), row.second())), statement);
        assertEquals(2, tables("pet"), statement);
    }

    @DbTable("adoption")
    public record TreatedAdoption(@PK Integer id, @FK("animal_id") Ref<Treatment> treatment) implements Entity<Integer> {}

    @DbTable("adoption")
    public record JoinedTreatedAdoption(@PK Integer id, @FK("animal_id") Ref<JoinedTreatment> treatment) implements Entity<Integer> {}

    /** A joined sealed entity leads to the pet by its own table, also where its subtypes have tables of their own. */
    @Test
    void joinedSealedEntityIsFollowedToTheRowOfTheQuery() {
        for (var adoption : List.<Class<? extends Data>>of(TreatedAdoption.class, JoinedTreatedAdoption.class)) {
            var treatment = adoption == TreatedAdoption.class ? Treatment.class : JoinedTreatment.class;
            var petName = Metamodel.of(adoption, "treatment.pet.name");
            var lastName = Metamodel.of(adoption, "treatment.pet.owner.lastName");
            var treated = orm.selectFrom(adoption, Values.class, raw("\0, \0", petName, lastName)).orderBy(raw("\0", petName));
            for (var type : JOIN_TYPES) {
                var query = orm.selectFrom(Pet.class, Values.class, raw("\0, \0", petName, lastName))
                        .innerJoin(treatment).on(Pet.class)
                        .join(type, adoption, "").on(treatment).orderBy(raw("\0", petName));
                var rows = capture(query::getResultList);
                if (type == JoinType.inner()) {
                    assertEquals(1, tables("pet"), statement);
                    assertEquals(1, tables(adoption == TreatedAdoption.class ? "treatment" : "joined_treatment"), statement);
                }
                if (type == JoinType.right()) {
                    assertEquals(orm.selectFrom(adoption).getResultCount(), rows.size(), statement);
                }
                assertEquals(treated.getResultList(), rows.stream().filter(row -> row.first() != null).toList(), statement);
            }
        }
    }

    /** A joined record that is selected reads its pet and its owner from the rows of the joins. */
    @Test
    void selectedRecordReadsTheRowsOfTheJoins() {
        var query = orm.selectFrom(Owner.class, VisitName.class, raw("\0, \0", Visit.class, Visit_.pet.owner.lastName))
                .innerJoin(Pet.class).on(Owner.class)
                .innerJoin(Visit.class).on(Pet.class);
        var rows = capture(query::getResultList);
        assertEquals(1, tables("pet"), statement);
        assertEquals(1, tables("owner"), statement);
        var expected = visits.stream().filter(visit -> visit.pet().owner() != null)
                .collect(toMap(visit -> visit, visit -> visit.pet().owner().lastName()));
        assertEquals(expected, rows.stream().collect(toMap(VisitName::visit, VisitName::name)));
    }

    /** The condition of a join reads the joined row that the key is matched with, and the tables beyond it. */
    @Test
    void conditionOfAJoinReadsTheJoinedRow() {
        for (var type : JOIN_TYPES) {
            var name = orm.selectFrom(Owner.class, Long.class, raw("COUNT(*)")).innerJoin(Pet.class).on(Owner.class)
                    .join(type, Visit.class, "").on(Pet.class, it -> it.where(Visit_.pet.name, EQUALS, "Samantha"));
            capture(name::getResultList);
            assertTrue(statement.endsWith("JOIN visit v ON v.pet_id = p.id AND (p.name = ?)"), statement);
            var typeName = orm.selectFrom(Owner.class, Long.class, raw("COUNT(*)")).innerJoin(Pet.class).on(Owner.class)
                    .join(type, Visit.class, "").on(Pet.class, it -> it.where(Visit_.pet.type.name, EQUALS, "cat"));
            capture(typeName::getResultList);
            assertTrue(statement.contains("JOIN pet_type pt ON p.type_id = pt.id "), statement);
            assertTrue(statement.endsWith("JOIN visit v ON v.pet_id = p.id AND (pt.name = ?)"), statement);
            var lastName = orm.selectFrom(Owner.class, Long.class, raw("COUNT(*)")).innerJoin(Pet.class).on(Owner.class)
                    .join(type, Visit.class, "").on(Pet.class, it -> it.where(Visit_.pet.owner.lastName, EQUALS, "Coleman"));
            capture(lastName::getResultList);
            assertTrue(statement.endsWith("JOIN visit v ON v.pet_id = p.id AND (o.last_name = ?)"), statement);
        }
    }

    /** A join that follows can name the path as well, so the table it reads comes before that join. */
    @Test
    void conditionOfALaterJoinReadsTheJoinedRow() {
        var query = orm.selectFrom(Owner.class).innerJoin(Pet.class).on(Owner.class)
                .innerJoin(Visit.class).on(Pet.class)
                .leftJoin(PetExtension.class).on(Pet.class, it -> it.where(Visit_.pet.type.name, EQUALS, "cat"));
        assertEquals(visits.stream().filter(visit -> visit.pet().owner() != null).count(), capture(query::getResultCount));
        assertTrue(statement.indexOf("JOIN pet_type pt ON p.type_id = pt.id") < statement.indexOf("JOIN pet_extension "), statement);
        assertTrue(statement.contains("AND (pt.name = ?)"), statement);
        assertEquals(1, tables("pet"), statement);
    }

    /** The condition cannot read a table that the joined type does not lead to, and the message names that type. */
    @Test
    void refusedConditionNamesTheTableTheJoinIsOn() {
        for (var type : JOIN_TYPES) {
            var query = orm.selectFrom(Owner.class).innerJoin(PetName.class).on(raw("\0 = \0", Metamodel.of(PetName.class, "id"), 1))
                    .join(type, Visit.class, "").on(PetName.class, it -> it.where(Visit_.pet.type.name, EQUALS, "cat"));
            var exception = assertThrows(PersistenceException.class, query::getResultList);
            assertTrue(exception.getMessage().contains("The condition of the join of Visit names a column of PetType at 'pet.type', a table beyond the rows the join adds, which the condition cannot read. "
                    + "Compare the columns of Visit itself, or name the table by a path from PetName."), exception.getMessage());
        }
    }

    /** The join of Leo leaves out the other owners, to whom the pets that the right join adds still refer. */
    @Test
    void pathThroughARightJoinAfterAJoinThatLeavesRowsOutReadsTheReferencedRow() {
        var name = Metamodel.<PetReference, String>of(PetReference.class, "name");
        var lastName = Metamodel.<PetReference, String>of(PetReference.class, "owner.lastName");
        var expected = pets.stream().collect(groupingBy(pet -> new Values(pet.name(), pet.owner() == null ? null : pet.owner().lastName()), counting()));
        for (var type : JOIN_TYPES) {
            var query = orm.selectFrom(Owner.class, Values.class, raw("\0, \0", name, lastName))
                    .join(type, Pet.class, "").on(Owner.class, it -> it.where(Pet_.name, EQUALS, "Leo"))
                    .rightJoin(PetReference.class).on(Owner.class);
            var rows = capture(query::getResultList);
            assertEquals(expected, rows.stream().collect(groupingBy(it -> it, counting())), statement);
            // A left join keeps each owner, so the key of a pet without a match refers to none.
            assertEquals(type == JoinType.left() ? 1 : 2, tables("owner"), statement);
        }
    }

    /** The visit of a pet without an owner has no joined pet, and stays in the result when a path names the type of that pet. */
    @Test
    void rightJoinKeepsItsRowsNextToAPathFromAnEarlierJoin() {
        var query = orm.selectFrom(Owner.class, Values.class, raw("\0, \0", Visit_.description, Pet_.type.name))
                .innerJoin(Pet.class).on(Owner.class)
                .rightJoin(Visit.class).on(Pet.class);
        var rows = capture(query::getResultList);
        assertEquals(visits.size(), rows.size(), statement);
        assertTrue(rows.contains(new Values("stray", null)), statement);
        assertFalse(statement.contains("INNER JOIN pet_type"), statement);
    }

    /** The joins of the visits with a left join, and the rows of their owner and visit. */
    private record LeftJoin(String name, Function<QueryBuilder<?, ?, ?>, QueryBuilder<?, ?, ?>> join, Class<? extends Data> from,
                            List<OwnerVisit> rows) {}

    /**
     * Returns the left joins of the visits on the pet of a query of pets, and on a pet that is joined itself, each with
     * and without a condition next to the key.
     */
    private List<LeftJoin> leftJoins() {
        var joins = new ArrayList<LeftJoin>();
        for (boolean conditional : List.of(false, true)) {
            Function<TypedJoinBuilder<?, ?, ?>, QueryBuilder<?, ?, ?>> onPet = join -> conditional
                    ? join.on(Pet.class, it -> it.where(Visit_.pet.name, EQUALS, "Samantha"))
                    : join.on(Pet.class);
            var own = new ArrayList<OwnerVisit>();
            // Each row has the owner, the first record that the query selects.
            pets.stream().filter(pet -> pet.owner() != null).forEach(pet -> own.addAll(visitsOf(pet.owner(), pet, conditional)));
            joins.add(new LeftJoin("own table, condition " + conditional, query -> onPet.apply(query.leftJoin(Visit.class)), Pet.class, own));
            for (var type : JOIN_TYPES) {
                var rows = new ArrayList<OwnerVisit>();
                for (var line : ownersAndPets(type)) {
                    rows.addAll(visitsOf(line.owner(), line.pet(), conditional));
                }
                joins.add(new LeftJoin(type + ", condition " + conditional,
                        query -> onPet.apply(query.join(type, Pet.class, "").on(Owner.class).leftJoin(Visit.class)), Owner.class, rows));
            }
        }
        return joins;
    }

    /** Returns a row per visit of a pet that meets the condition, or one without a visit. */
    private List<OwnerVisit> visitsOf(@Nullable Owner owner, @Nullable Pet pet, boolean conditional) {
        var matches = visits.stream()
                .filter(visit -> sameKey(visit.pet(), pet, Pet::id) && (!conditional || visit.pet().name().equals("Samantha")))
                .map(visit -> new OwnerVisit(owner, visit)).toList();
        return matches.isEmpty() ? List.of(new OwnerVisit(owner, null)) : matches;
    }

    /** An owner with two pets that have no visit is one row, as the columns of a visit that is absent hold no pet. */
    @Test
    void distinctRowsOfALeftJoinHaveNoDuplicates() {
        for (var left : leftJoins()) {
            assertTrue(left.rows().size() > Set.copyOf(left.rows()).size(), left.name());
            var query = left.join().apply(orm.selectFrom(left.from(), OwnerVisit.class, raw("\0, \0", Owner.class, Visit.class)));
            var plain = capture(query::getResultList);
            assertEquals(left.from() == Pet.class ? 1 : 2, tables("pet"), left.name() + ": " + statement);
            assertEquals(counts(left.rows()), counts(plain), left.name() + ": " + statement);
            var rows = capture(() -> query.distinct().getResultList());
            assertEquals(counts(Set.copyOf(left.rows())), counts(rows), left.name() + ": " + statement);
            assertEquals(Set.copyOf(left.rows()).size(), query.distinct().getResultCount(), left.name());
        }
    }

    /** The key of the visit determines its columns, also in a group of rows without a visit. */
    @Test
    void groupedRowsOfALeftJoinAreCountedPerVisit() {
        for (var left : leftJoins()) {
            var query = left.join().apply(orm.selectFrom(left.from(), OwnerVisitCount.class, raw("\0, \0, COUNT(*)", Owner.class, Visit.class))).widen();
            var expected = counts(left.rows());
            assertTrue(expected.entrySet().stream().anyMatch(group -> group.getKey().visit() == null && group.getValue() == 2), left.name());
            for (var grouped : List.of(query.groupBy(Owner_.id, Visit_.id), query.groupBy(Visit_.id, Owner_.id))) {
                var rows = capture(grouped::getResultList);
                assertEquals(expected, rows.stream().map(OwnerVisitCount.class::cast)
                        .collect(toMap(row -> new OwnerVisit(row.owner(), row.visit()), OwnerVisitCount::count)), left.name() + ": " + statement);
            }
        }
    }

    /** A statement can merge rows by text of its own as well, in the select list or in the grouping. */
    @Test
    void mergedRowsOfALeftJoinOnAJoinedTableAreWrittenAsText() {
        for (var left : leftJoins()) {
            if (left.from() == Pet.class) {
                continue;
            }
            var distinct = left.join().apply(orm.selectFrom(left.from(), OwnerVisit.class, raw("DISTINCT \0, \0", Owner.class, Visit.class)));
            var rows = capture(distinct::getResultList);
            assertEquals(counts(Set.copyOf(left.rows())), counts(rows), left.name() + ": " + statement);
            var grouped = left.join().apply(orm.selectFrom(left.from(), OwnerVisitCount.class, raw("\0, \0, COUNT(*)", Owner.class, Visit.class)))
                    .groupBy(raw("\0, \0", Owner_.id, Visit_.id));
            var groups = capture(grouped::getResultList);
            assertEquals(counts(left.rows()), groups.stream().map(OwnerVisitCount.class::cast)
                    .collect(toMap(row -> new OwnerVisit(row.owner(), row.visit()), OwnerVisitCount::count)), left.name() + ": " + statement);
        }
    }

    private static <T> Map<T, Long> counts(Collection<T> rows) {
        return rows.stream().collect(groupingBy(it -> it, counting()));
    }
}
