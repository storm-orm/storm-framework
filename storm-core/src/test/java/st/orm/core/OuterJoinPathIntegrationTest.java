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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.Metamodel.outer;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IS_NOT_NULL;
import static st.orm.Operator.IS_NULL;
import static st.orm.core.template.SqlInterceptor.observe;
import static st.orm.core.template.TemplateString.raw;
import static st.orm.core.template.Templates.subquery;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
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
import st.orm.FK;
import st.orm.JoinType;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.Projected;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.Ref;
import st.orm.core.model.Owner;
import st.orm.core.model.Owner_;
import st.orm.core.model.Pet;
import st.orm.core.model.PetType;
import st.orm.core.model.PetType_;
import st.orm.core.model.Pet_;
import st.orm.core.model.Vet;
import st.orm.core.model.Visit;
import st.orm.core.model.Visit_;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.PredicateBuilder;
import st.orm.core.template.QueryBuilder;
import st.orm.core.template.WhereBuilder;

/**
 * The visits refer to the pet, so a path such as {@code Visit_.pet.name} leads from a joined visit to a pet. In a query
 * of pets, that is the pet the visit is joined on, unless an outer join has a row without a match: a pet without a
 * visit, for which the path has no value, or a visit whose pet does not meet the condition of the join, which still has
 * a pet. Each test holds for a query that reads the pet as the entity and as a projection of its table.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class OuterJoinPathIntegrationTest {

    @DbTable("pet")
    public record PetName(@PK Integer id, String name) implements Projection<Integer> {}

    /** A pet with its owner as a reference, which a query joins only where it names a column of the owner. */
    @DbTable("pet")
    public record PetReference(@PK Integer id, String name, @Nullable @FK Ref<Owner> owner) implements Projection<Integer> {}

    /** A visit as its description and the name of its pet, without a key. */
    @ProjectionOf(Visit.class)
    public record VisitLine(@Nullable String description, @Nullable @Projected("pet.name") String petName) implements Projection<Void> {}

    public record PetVisit(Pet pet, @Nullable Visit visit) {}

    public record PetNameVisit(PetName pet, @Nullable Visit visit) {}

    public record PetNameLine(PetName pet, @Nullable VisitLine line) {}

    private static final List<Class<? extends Data>> PETS = List.of(Pet.class, PetName.class);

    @Autowired
    private DataSource dataSource;

    private ORMTemplate orm;
    private String statement;
    private List<Visit> visits;
    private long petsWithoutVisit;

    @BeforeEach
    void readVisits() {
        orm = ORMTemplate.of(dataSource);
        visits = orm.entity(Visit.class).findAll();
        petsWithoutVisit = orm.entity(Pet.class).count() - visits.stream().map(visit -> visit.pet().id()).distinct().count();
        assertTrue(petsWithoutVisit > 0);
    }

    private <T> T capture(Supplier<T> query) {
        var statements = new ArrayList<String>();
        var result = new ArrayList<T>(1);
        observe(sql -> statements.add(sql.statement()), () -> result.add(query.get()));
        statement = statements.getFirst().replaceAll("\\s+", " ");
        return result.getFirst();
    }

    /** Returns how often the statement reads the table of the pets. */
    private long petTables() {
        return statement.split("(FROM|JOIN) pet ", -1).length - 1;
    }

    @Test
    void pathThroughALeftJoinHasNoValueForARowWithoutAMatch() {
        for (var pet : PETS) {
            var query = orm.selectFrom(pet).leftJoin(Visit.class).on(pet).widen();
            assertEquals(petsWithoutVisit, capture(() -> query.where(Visit_.pet.name, IS_NULL).getResultCount()));
            assertEquals(2, petTables(), statement);
            assertEquals(petsWithoutVisit, query.where(Visit_.pet.owner.lastName, IS_NULL).getResultCount());
            assertEquals(0, query.where(Visit_.pet.name, EQUALS, "Sly").getResultCount());
            var counts = orm.selectFrom(pet, Long.class, raw("COUNT(*)")).leftJoin(Visit.class).on(pet).widen()
                    .groupBy(Visit_.pet.name).orderBy(Visit_.pet.name).getResultList();
            assertEquals(visits.stream().map(visit -> visit.pet().name()).distinct().count() + 1, counts.size());
            assertTrue(counts.contains(petsWithoutVisit));
        }
    }

    /** The key of a selected visit tells that there is none, so the pet of the visit is read from the row of the query. */
    @Test
    void recordOfALeftJoinIsReadFromTheRowOfTheQueryUnlessAPathIsNamed() {
        var pets = orm.selectFrom(Pet.class, PetVisit.class, raw("\0, \0", Pet.class, Visit.class)).leftJoin(Visit.class).on(Pet.class);
        var names = orm.selectFrom(PetName.class, PetNameVisit.class, raw("\0, \0", PetName.class, Visit.class)).leftJoin(Visit.class).on(PetName.class);
        for (var query : List.of(pets, names)) {
            var rows = capture(query::getResultList);
            assertEquals(1, petTables(), statement);
            assertEquals(Set.copyOf(visits), visitsOf(rows));
            assertEquals(petsWithoutVisit, rows.size() - visits.size());
            var named = capture(() -> query.widen().where(Visit_.pet.name, IS_NOT_NULL).getResultList());
            assertEquals(2, petTables(), statement);
            assertEquals(Set.copyOf(visits), visitsOf(named));
            assertEquals(visits.size(), named.size());
            assertEquals(petsWithoutVisit, query.widen().where(Visit_.pet.name, IS_NULL).getResultCount());
        }
    }

    private static Set<Visit> visitsOf(List<? extends Record> rows) {
        return rows.stream()
                .map(row -> row instanceof PetVisit(var ignore, var visit) ? visit : ((PetNameVisit) row).visit())
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    /** Without a key, only its columns tell that a record is absent, so none of them is read from the row of the query. */
    @Test
    void recordWithoutAKeyIsAbsentForARowWithoutAMatch() {
        var rows = capture(() -> orm.selectFrom(PetName.class, PetNameLine.class, raw("\0, \0", PetName.class, VisitLine.class))
                .leftJoin(Visit.class).on(PetName.class).getResultList());
        assertEquals(2, petTables(), statement);
        assertEquals(petsWithoutVisit, rows.stream().filter(row -> row.line() == null).count());
        assertTrue(rows.stream().allMatch(row -> row.line() == null || row.pet().name().equals(row.line().petName())));
        capture(() -> orm.selectFrom(PetName.class, PetNameLine.class, raw("\0, \0", PetName.class, VisitLine.class))
                .innerJoin(Visit.class).on(PetName.class).getResultList());
        assertEquals(1, petTables(), statement);
    }

    /** The condition leaves most visits without a matched row, and they still have the pet their key refers to. */
    @Test
    void pathThroughARightJoinWithAConditionLeadsToTheReferencedRow() {
        for (var pet : PETS) {
            var query = orm.selectFrom(pet, Visit.class).rightJoin(Visit.class).on(pet, it -> it.where(Visit_.id, EQUALS, 1)).widen();
            assertEquals(Set.copyOf(visits), Set.copyOf(capture(query::getResultList)));
            assertEquals(2, petTables(), statement);
            assertEquals(visits.stream().filter(visit -> visit.pet().owner().lastName().equals("Coleman")).collect(Collectors.toSet()),
                    Set.copyOf(query.where(Visit_.pet.owner.lastName, EQUALS, "Coleman").getResultList()));
        }
    }

    /** Each visit has its matched row, or a key that refers to none, so the path reads the row of the query. */
    @Test
    void pathThroughARightJoinWithoutAConditionReadsTheMatchedRow() {
        for (var pet : PETS) {
            var query = orm.selectFrom(pet, Visit.class).rightJoin(Visit.class).on(pet).widen();
            assertEquals(Set.copyOf(visits), Set.copyOf(capture(query::getResultList)));
            assertEquals(1, petTables(), statement);
            assertFalse(capture(() -> query.where(Visit_.pet.name, EQUALS, "Samantha").getResultList()).isEmpty());
            assertEquals(1, petTables(), statement);
        }
    }

    /** The condition of a join says which rows match, so a path in it reads the row that the key is matched with. */
    @Test
    void conditionOfTheJoinReadsTheMatchedRow() {
        long matching = visits.stream().filter(visit -> visit.pet().name().equals("Samantha")).count();
        for (var pet : PETS) {
            var left = orm.selectFrom(pet).leftJoin(Visit.class).on(pet, it -> it.where(Visit_.pet.name, EQUALS, "Samantha")).widen();
            assertEquals(matching, capture(() -> left.where(Visit_.pet.name, IS_NOT_NULL).getResultCount()));
            assertTrue(statement.matches(".* LEFT JOIN visit v ON v\\.pet_id = (pn?)\\.id AND \\(\\1\\.name = \\?\\) LEFT JOIN pet .*"), statement);
            var right = orm.selectFrom(pet, Visit.class).rightJoin(Visit.class).on(pet, it -> it.where(Visit_.pet.name, EQUALS, "Samantha")).widen();
            assertEquals(Set.copyOf(visits), Set.copyOf(right.getResultList()));
        }
    }

    private static final List<JoinType> JOIN_TYPES = List.of(JoinType.inner(), JoinType.left(), JoinType.right());

    /**
     * Returns the queries that join the visits of a pet on a condition: each join type, with and without the visit
     * selected, and with and without another element that names the pet of the visit.
     */
    private List<QueryBuilder<?, ?, ?>> joinsOnCondition(Class<? extends Data> pet, JoinType type,
                                                        Function<WhereBuilder<Data, ?, ?>, PredicateBuilder<Data, ?, ?>> condition) {
        var queries = new ArrayList<QueryBuilder<?, ?, ?>>();
        for (var select : List.of(orm.selectFrom(pet, Long.class, raw("COUNT(*)")), orm.selectFrom(pet, Visit.class))) {
            var joined = select.join(type, Visit.class, "").on(pet, condition::apply).widen();
            queries.add(joined);
            queries.add(joined.where(Visit_.pet.name, IS_NOT_NULL));
            queries.add(joined.where(Visit_.pet.owner.firstName, IS_NOT_NULL));
        }
        return queries;
    }

    /** The condition names the same row whatever else the query names, and no table is joined for it. */
    @Test
    void conditionOfTheJoinDoesNotDependOnTheRestOfTheQuery() {
        long matching = visits.stream().filter(visit -> visit.pet().name().equals("Samantha")).count();
        long pets = orm.entity(Pet.class).count();
        long matched = visits.stream().map(Visit::pet).filter(it -> it.name().equals("Samantha")).distinct().count();
        for (var pet : PETS) {
            var alias = pet == Pet.class ? "p" : "pn";
            for (var type : JOIN_TYPES) {
                for (var query : joinsOnCondition(pet, type, it -> it.where(Visit_.pet.name, EQUALS, "Samantha"))) {
                    capture(query::getResultList);
                    assertTrue(statement.contains("JOIN visit v ON v.pet_id = %1$s.id AND (%1$s.name = ?)".formatted(alias)), statement);
                }
                var query = orm.selectFrom(pet).join(type, Visit.class, "").on(pet, it -> it.where(Visit_.pet.name, EQUALS, "Samantha"));
                long rows = capture(query::getResultCount);
                assertEquals(type == JoinType.inner() ? matching : type == JoinType.left() ? matching + pets - matched : visits.size(), rows);
                assertEquals(1, petTables(), statement);
                assertTrue(statement.endsWith("FROM pet %1$s %2$s visit v ON v.pet_id = %1$s.id AND (%1$s.name = ?)".formatted(alias, type.sql())), statement);
            }
        }
    }

    /** The owner of the pet is joined before the visits, also where only the condition of their join names it. */
    @Test
    void conditionOfTheJoinReadsTheTablesBeyondTheMatchedRow() {
        long matching = visits.stream().filter(visit -> visit.pet().owner().lastName().equals("Davis")).count();
        assertTrue(matching > 0);
        for (var pet : List.of(Pet.class, PetReference.class)) {
            var alias = pet == Pet.class ? "p" : "pr";
            var condition = "FROM pet %1$s LEFT JOIN owner o ON %1$s.owner_id = o.id ".formatted(alias);
            for (var type : JOIN_TYPES) {
                for (var query : joinsOnCondition(pet, type, it -> it.where(Visit_.pet.owner.lastName, EQUALS, "Davis"))) {
                    capture(query::getResultList);
                    assertTrue(statement.contains(condition), statement);
                    assertTrue(statement.contains("JOIN visit v ON v.pet_id = %s.id AND (o.last_name = ?)".formatted(alias)), statement);
                }
            }
            var inner = orm.selectFrom(pet).innerJoin(Visit.class).on(pet, it -> it.where(Visit_.pet.owner.lastName, EQUALS, "Davis"));
            assertEquals(matching, capture(inner::getResultCount));
            assertTrue(statement.endsWith(condition + "INNER JOIN visit v ON v.pet_id = %s.id AND (o.last_name = ?)".formatted(alias)), statement);
        }
    }

    /** The name of a pet does not lead to its owner, whose table would be joined after the visits. */
    @Test
    void conditionOfTheJoinIsRefusedWhereTheQueryDoesNotReachTheTable() {
        List<Function<WhereBuilder<Data, ?, ?>, PredicateBuilder<Data, ?, ?>>> conditions = List.of(
                it -> it.where(Visit_.pet.owner.lastName, EQUALS, "Davis"),
                it -> it.where(raw("\0 = 'Davis'", Visit_.pet.owner.lastName)),
                it -> it.exists(orm.selectFrom(Vet.class).where(raw("\0 = 'Davis'", outer(Visit_.pet.owner.lastName)))));
        for (var type : JOIN_TYPES) {
            for (var condition : conditions) {
                for (var query : joinsOnCondition(PetName.class, type, condition)) {
                    var exception = assertThrows(PersistenceException.class, query::getResultList);
                    assertTrue(exception.getMessage().contains("The condition of the join of Visit names a column of Owner at 'pet.owner', a table beyond the rows the join adds"), exception.getMessage());
                }
            }
        }
    }

    /** A table that the query joins after the join is not found by its type either. */
    @Test
    void conditionOfTheJoinDoesNotFindALaterTableByType() {
        for (var type : JOIN_TYPES) {
            for (var query : joinsOnCondition(PetName.class, type, it -> it.where(raw("\0 = 'Davis'", Owner_.lastName)))) {
                var exception = assertThrows(PersistenceException.class, query::getResultList);
                assertTrue(exception.getMessage().contains("Owner is not part of this query"), exception.getMessage());
            }
        }
    }

    /** A join that follows can name the path in its condition. The tables of the path come before it then. */
    @Test
    void conditionOfALaterJoinReadsTheTablesOfThePath() {
        for (var pet : PETS) {
            var types = orm.selectFrom(pet).leftJoin(Visit.class).on(pet)
                    .innerJoin(PetType.class).on(raw("\0 = \0", PetType_.id, Visit_.pet.type)).widen();
            assertEquals(visits.size(), capture(types::getResultCount));
            assertTrue(statement.contains(" JOIN pet_type pt ON pt.id = "), statement);
            assertTrue(statement.lastIndexOf("JOIN pet ") < statement.indexOf("JOIN pet_type pt ON pt.id = "), statement);
            assertEquals(visits.size(), types.where(Visit_.pet.name, IS_NOT_NULL).getResultCount());
            var named = orm.selectFrom(pet).leftJoin(Visit.class).on(pet)
                    .innerJoin(PetType.class).on(it -> it.where(Visit_.pet.name, EQUALS, "Samantha"));
            long matching = visits.stream().filter(visit -> visit.pet().name().equals("Samantha")).count();
            assertEquals(matching * orm.entity(PetType.class).count(), named.getResultCount());
        }
    }

    /** A subquery names the tables of the query around it, with or without saying so, unless it holds the table itself. */
    @Test
    void subqueryReadsTheTablesOfThePath() {
        for (var pet : PETS) {
            var query = orm.selectFrom(pet).leftJoin(Visit.class).on(pet).widen();
            var vets = orm.selectFrom(Vet.class);
            assertEquals(petsWithoutVisit, query.whereExists(vets.where(raw("\0 IS NULL", Visit_.pet.name))).getResultCount());
            assertEquals(petsWithoutVisit, query.whereNotExists(vets.where(raw("\0 IS NOT NULL", outer(Visit_.pet.name)))).getResultCount());
            var others = orm.selectFrom(Visit.class).where(Visit_.pet.name, EQUALS, outer(Visit_.pet.name));
            assertEquals(petsWithoutVisit, query.whereNotExists(others).getResultCount());
            capture(() -> query.whereExists(orm.selectFrom(Visit.class).where(Visit_.pet.name, EQUALS, "Leo")).getResultCount());
            assertEquals(2, petTables(), statement);
            // The path names the visits of the subquery, which joins them or holds them in a template.
            var joined = orm.selectFrom(Pet.class).innerJoin(Visit.class).on(Pet.class).widen().where(Visit_.pet.name, EQUALS, "Leo");
            capture(() -> query.whereExists(joined).getResultCount());
            assertEquals(2, petTables(), statement);
            var template = subquery(raw("SELECT 1 FROM \0 WHERE \0 IS NULL", Visit.class, Visit_.description), true);
            assertEquals(0, capture(() -> query.where(raw("EXISTS (\0)", template)).getResultCount()));
            assertEquals(1, petTables(), statement);
        }
    }

    /** A join type of one's own can keep the rows of both tables, so a path through it has a table of its own. */
    @Test
    void pathThroughAnotherOuterJoinHasATableOfItsOwn() {
        record FullerJoin(String sql, boolean isOuter) implements JoinType {}
        for (var pet : PETS) {
            var query = orm.selectFrom(pet).join(new FullerJoin("LEFT OUTER JOIN", true), Visit.class, "").on(pet).widen();
            assertEquals(petsWithoutVisit, capture(() -> query.where(Visit_.pet.name, IS_NULL).getResultCount()));
            assertEquals(2, petTables(), statement);
        }
    }

    /** The key beyond a foreign key is that foreign key, which the joined row has itself. */
    @Test
    void keyOfTheReferencedRowIsAColumnOfTheJoinedTable() {
        for (var pet : PETS) {
            var query = orm.selectFrom(pet).leftJoin(Visit.class).on(pet).widen();
            assertEquals(petsWithoutVisit, capture(() -> query.where(Visit_.pet.id, IS_NULL).getResultCount()));
            assertTrue(statement.endsWith("LEFT JOIN visit v ON v.pet_id = " + (pet == Pet.class ? "p" : "pn") + ".id WHERE v.pet_id IS NULL"), statement);
        }
    }

    /** The same holds for a path from the owner's pets, whose owner leads to a city. */
    @Test
    void pathBeyondTheReferencedRowHasNoValueForARowWithoutAMatch() {
        var owners = orm.selectFrom(Owner.class).leftJoin(Pet.class).on(Owner.class, it -> it.where(Pet_.name, EQUALS, "Leo")).widen();
        long others = orm.entity(Owner.class).count() - 1;
        assertEquals(others, owners.where(Pet_.owner.address.city.name, IS_NULL).getResultCount());
        assertEquals(1, owners.where(Pet_.owner.address.city.name, EQUALS, Owner_.address.city.name).getResultCount());
    }
}
