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
import static st.orm.DefaultJoinType.LEFT;
import static st.orm.Operator.EQUALS;
import static st.orm.core.template.SqlInterceptor.observe;
import static st.orm.core.template.TemplateString.raw;
import static st.orm.core.template.Templates.select;

import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.Pageable;
import st.orm.PersistenceException;
import st.orm.core.model.City;
import st.orm.core.model.Owner;
import st.orm.core.model.Pet;
import st.orm.core.model.PetPair;
import st.orm.core.model.Pet_;
import st.orm.core.model.Vet;
import st.orm.core.model.Visit;
import st.orm.core.model.VisitView;
import st.orm.core.model.polymorphic.Animal;
import st.orm.core.model.polymorphic.Cat;
import st.orm.core.model.polymorphic.JoinedAnimal;
import st.orm.core.model.polymorphic.JoinedCat;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.TemplateString;

/**
 * Integration tests for {@code getResultCount()}, which executes a dedicated count query derived from the builder's
 * shape rather than fetching and counting the results.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class ResultCountIntegrationTest {

    @Autowired
    private DataSource dataSource;

    private List<String> observeStatements(Runnable runnable) {
        List<String> statements = new ArrayList<>();
        observe(sql -> statements.add(sql.statement()), runnable);
        return statements;
    }

    @Test
    public void testPlainCountReplacesSelectClause() {
        var orm = ORMTemplate.of(dataSource);
        long expected = orm.selectFrom(Pet.class).getResultList().size();
        var statements = observeStatements(() ->
                assertEquals(expected, orm.selectFrom(Pet.class).getResultCount()));
        assertEquals(1, statements.size());
        assertTrue(statements.getFirst().startsWith("SELECT COUNT(*)"));
        assertFalse(statements.getFirst().contains("FROM ("));
    }

    @Test
    public void testCountWithWhere() {
        var orm = ORMTemplate.of(dataSource);
        var owner = orm.entity(Owner.class).getById(1);
        var filtered = orm.selectFrom(Pet.class)
                .where(Pet_.owner, EQUALS, owner);
        assertEquals(filtered.getResultList().size(), filtered.getResultCount());
    }

    @Test
    public void testCountWithRowExpandingJoin() {
        var orm = ORMTemplate.of(dataSource);
        var joined = orm.selectFrom(Pet.class)
                .innerJoin(Visit.class).on(Pet.class);
        assertEquals(joined.getResultList().size(), joined.getResultCount());
    }

    @Test
    public void testDistinctCountCountsDistinctPrimaryKeys() {
        var orm = ORMTemplate.of(dataSource);
        var distinct = orm.selectFrom(Pet.class)
                .distinct()
                .innerJoin(Visit.class).on(Pet.class);
        long expected = distinct.getResultList().size();
        var statements = observeStatements(() ->
                assertEquals(expected, distinct.getResultCount()));
        assertEquals(1, statements.size());
        assertTrue(statements.getFirst().startsWith("SELECT COUNT(*)"));
        assertTrue(statements.getFirst().contains("DISTINCT"));
    }

    @Test
    public void testDistinctCountWithCustomSelect() {
        var orm = ORMTemplate.of(dataSource);
        var distinctOwners = orm.entity(Pet.class)
                .select(Integer.class, raw("\0.id", Owner.class))
                .distinct();
        assertEquals(distinctOwners.getResultList().size(), distinctOwners.getResultCount());
    }

    @Test
    public void testCountRespectsLimitAndOffset() {
        var orm = ORMTemplate.of(dataSource);
        long total = orm.selectFrom(Visit.class).getResultCount();
        assertEquals(5, orm.selectFrom(Visit.class).limit(5).getResultCount());
        assertEquals(total - 10, orm.selectFrom(Visit.class).offset(10).getResultCount());
        assertEquals(2, orm.selectFrom(Visit.class).offset((int) total - 2).limit(5).getResultCount());
    }

    @Test
    public void testCountWithOrderByOmitsOrderBy() {
        var orm = ORMTemplate.of(dataSource);
        var ordered = orm.selectFrom(Pet.class).orderBy(Pet_.name);
        long expected = ordered.getResultList().size();
        var statements = observeStatements(() ->
                assertEquals(expected, ordered.getResultCount()));
        assertEquals(1, statements.size());
        assertFalse(statements.getFirst().contains("ORDER BY"));
    }

    @Test
    public void testCountWithCustomSelect() {
        var orm = ORMTemplate.of(dataSource);
        var names = orm.entity(City.class).select(String.class, raw("\0.name", City.class));
        long expected = names.getResultList().size();
        var statements = observeStatements(() ->
                assertEquals(expected, names.getResultCount()));
        assertEquals(1, statements.size());
        assertTrue(statements.getFirst().contains("FROM ("));
    }

    @Test
    public void testCountWithAggregateSelect() {
        var orm = ORMTemplate.of(dataSource);
        // The query returns a single aggregate row, so its result count is 1, not the number of rows counted.
        assertEquals(1, orm.entity(Pet.class)
                .select(Long.class, TemplateString.of("COUNT(*)"))
                .getResultCount());
    }

    @Test
    public void testCountWithGroupBy() {
        var orm = ORMTemplate.of(dataSource);
        var grouped = orm.entity(Pet.class)
                .select(Long.class, TemplateString.of("COUNT(*)"))
                .groupBy(Pet_.owner);
        assertEquals(grouped.getResultList().size(), grouped.getResultCount());
    }

    @Test
    public void testLockedCountFetchesResults() {
        var orm = ORMTemplate.of(dataSource);
        var locked = orm.selectFrom(Pet.class).forUpdate();
        long expected = orm.selectFrom(Pet.class).getResultList().size();
        var statements = observeStatements(() ->
                assertEquals(expected, locked.getResultCount()));
        assertEquals(1, statements.size());
        assertTrue(statements.getFirst().contains("FOR UPDATE"));
        assertFalse(statements.getFirst().contains("COUNT"));
    }

    @Test
    public void testRefCount() {
        var orm = ORMTemplate.of(dataSource);
        var refs = orm.entity(Pet.class).selectRef();
        assertEquals(refs.getResultList().size(), refs.getResultCount());
    }

    @Test
    public void testDistinctCountWithoutPrimaryKeyFetchesResults() {
        var orm = ORMTemplate.of(dataSource);
        // VisitView is a projection without a primary key, so no reduced column set preserves the distinct row
        // identity and the results are fetched and counted.
        var distinct = orm.projection(VisitView.class).select().distinct();
        long expected = distinct.getResultList().size();
        var statements = observeStatements(() ->
                assertEquals(expected, distinct.getResultCount()));
        assertEquals(1, statements.size());
        assertFalse(statements.getFirst().contains("COUNT"));
    }

    @Test
    public void testCountWithSelectElementTemplate() {
        var orm = ORMTemplate.of(dataSource);
        var cities = orm.entity(City.class).select(City.class, TemplateString.wrap(select(City.class)));
        long expected = cities.getResultList().size();
        var statements = observeStatements(() ->
                assertEquals(expected, cities.getResultCount()));
        assertEquals(1, statements.size());
        assertTrue(statements.getFirst().startsWith("SELECT COUNT(*)"));
    }

    @Test
    public void testCountOfAJoinedTypeLeavesOutRowsWithoutIt() {
        var orm = ORMTemplate.of(dataSource);
        var pets = orm.entity(Pet.class);
        // A pet can be without an owner, and such a pet yields no row.
        for (var owners : List.of(pets.select(Owner.class), pets.selectRef(Owner.class),
                pets.select(Owner.class).distinct(), pets.select(Owner.class).limit(100),
                pets.select(Owner.class).where(13), orm.entity(Visit.class).select(Owner.class),
                orm.entity(Owner.class).select(Pet.class).leftJoin(Pet.class).on(Owner.class),
                pets.select(Owner.class).innerJoin(Owner.class).on(Pet.class))) {
            assertEquals(owners.getResultList().size(), owners.getResultCount());
        }
        assertEquals(12, pets.select(Owner.class).getResultCount());
        assertEquals(0, pets.select(Owner.class).where(13).getResultCount());
        assertEquals(12, pets.select(Owner.class).page(Pageable.ofSize(5)).totalCount());
        var statements = observeStatements(() -> pets.select(Owner.class).getResultCount());
        assertEquals("SELECT COUNT(*) FROM pet p INNER JOIN owner o ON p.owner_id = o.id",
                statements.getFirst().replaceAll("\\s+", " "));
    }

    @Test
    public void testCountOfAJoinedTypeEveryRowHasNeedsNoJoin() {
        var orm = ORMTemplate.of(dataSource);
        var pets = orm.entity(Visit.class).select(Pet.class);
        long expected = pets.getResultList().size();
        var statements = observeStatements(() -> assertEquals(expected, pets.getResultCount()));
        assertEquals(List.of("SELECT COUNT(*) FROM visit v"),
                statements.stream().map(statement -> statement.replaceAll("\\s+", " ")).toList());
    }

    @Test
    public void testCountOfASubtypeCountsItsRows() {
        var orm = ORMTemplate.of(dataSource);
        var cats = orm.entity(Animal.class).select(Cat.class);
        assertEquals(orm.entity(Cat.class).findAll(), cats.getResultList());
        assertEquals(2, cats.getResultCount());
        assertTrue(cats.exists());
    }

    @Test
    public void testCountOfAJoinedSubtypeCountsTheRowsOfItsTable() {
        var orm = ORMTemplate.of(dataSource);
        var animals = orm.entity(JoinedAnimal.class);
        var expected = animals.findAll().stream().filter(JoinedCat.class::isInstance).toList();
        assertEquals(2, expected.size());
        var cats = animals.select(JoinedCat.class);
        assertEquals(expected, cats.getResultList());
        assertEquals(2, cats.getResultCount());
    }

    @Test
    public void testCountOfATypeTheQueryDoesNotHoldIsRefused() {
        var orm = ORMTemplate.of(dataSource);
        var owners = orm.entity(Vet.class).select(Owner.class);
        for (var count : List.<Executable>of(owners::getResultCount, owners::exists)) {
            var statements = observeStatements(() -> {
                var exception = assertThrows(PersistenceException.class, count);
                assertTrue(exception.getMessage().contains("Owner is not part of this query rooted at Vet"),
                        exception.getMessage());
            });
            assertEquals(List.of(), statements);
        }
    }

    @Test
    public void testCountOfATypeTheQueryHoldsTwiceIsRefused() {
        var orm = ORMTemplate.of(dataSource);
        // A pair holds two pets, and the query does not say which of them it selects.
        var pets = orm.entity(PetPair.class).select(Pet.class);
        for (var read : List.<Executable>of(pets::getResultList, pets::getResultCount, pets::exists,
                () -> pets.page(Pageable.ofSize(2)), pets.limit(2)::getResultCount, pets.limit(2)::exists,
                pets.distinct()::getResultCount, orm.entity(PetPair.class).selectRef(Pet.class)::getResultCount,
                () -> orm.selectFrom(City.class).where(it -> it.exists(orm.subquery(PetPair.class, Pet.class))).getResultList())) {
            var statements = observeStatements(() -> {
                var exception = assertThrows(PersistenceException.class, read);
                assertTrue(exception.getMessage().contains("Multiple paths found for Pet in table graph. Specify one "
                        + "of the following paths to uniquely identify the table: 'first', 'second'."), exception.getMessage());
            });
            assertEquals(List.of(), statements);
        }
    }

    @Test
    public void testAnotherJoinOfTheSelectedTableKeepsItsType() {
        var orm = ORMTemplate.of(dataSource);
        var visits = orm.entity(Visit.class);
        long expected = visits.count();
        // The pets are read through the foreign key of the visit, and the other join matches no pet.
        var pets = visits.select(Pet.class).join(LEFT, Pet.class, "other").on(raw("other.id = -1"));
        var statements = observeStatements(() -> {
            assertEquals(expected, pets.getResultList().size());
            assertEquals(expected, pets.getResultCount());
            assertTrue(pets.exists());
        });
        assertEquals(3, statements.size());
        for (var statement : statements) {
            assertTrue(statement.contains("LEFT JOIN pet other ON other.id = -1"), statement);
        }
    }

    @Test
    public void testPageUsesCountQuery() {
        var orm = ORMTemplate.of(dataSource);
        long total = orm.selectFrom(Visit.class).getResultList().size();
        var statements = observeStatements(() -> {
            var page = orm.selectFrom(Visit.class).page(Pageable.ofSize(5));
            assertEquals(total, page.totalCount());
            assertEquals(5, page.content().size());
        });
        assertEquals(2, statements.size());
        assertTrue(statements.stream().anyMatch(statement -> statement.startsWith("SELECT COUNT(*)")));
    }
}
