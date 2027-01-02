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
import static st.orm.core.template.Templates.unsafe;

import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.Metamodel;
import st.orm.Pageable;
import st.orm.PersistenceException;
import st.orm.Ref;
import st.orm.SqlFunction;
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
import st.orm.core.template.QueryBuilder;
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
    public void testDistinctCountWithoutPrimaryKeyCountsAllColumns() {
        var orm = ORMTemplate.of(dataSource);
        // VisitView is a projection without a primary key, so all of its columns tell its rows apart.
        var distinct = orm.projection(VisitView.class).select().distinct();
        long expected = distinct.getResultList().size();
        var statements = observeStatements(() ->
                assertEquals(expected, distinct.getResultCount()));
        assertEquals(1, statements.size());
        assertTrue(statements.getFirst().startsWith("SELECT COUNT(*)\nFROM (\nSELECT DISTINCT "), statements.getFirst());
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

    record Names(@Nullable String first, @Nullable String second) {}

    record OwnerName(Owner owner, @Nullable String name) {}

    record OwnerCount(Owner owner, City city, long count) {}

    /** Asserts that a query counts the rows it returns, in one statement, and that it exists if it returns any. */
    private String assertCounted(QueryBuilder<?, ?, ?> query) {
        long expected = query.getResultList().size();
        var statements = observeStatements(() -> assertEquals(expected, query.getResultCount()));
        assertEquals(1, statements.size(), statements::toString);
        assertEquals(expected > 0, query.exists());
        return statements.getFirst().replaceAll("\\s+", " ");
    }

    @Test
    public void testCountOfAFieldOrARecordLeavesItOut() {
        var pets = ORMTemplate.of(dataSource).entity(Pet.class);
        var name = pets.select(String.class, raw("\0", Pet_.name));
        assertEquals("SELECT COUNT(*) FROM pet p", assertCounted(name));
        assertEquals("SELECT COUNT(*) FROM pet p WHERE p.name = ?", assertCounted(name.where(Pet_.name, EQUALS, "Leo")));
        assertEquals("SELECT COUNT(*) FROM ( SELECT 1 AS one FROM pet p LIMIT 3 ) c", assertCounted(name.limit(3)));
        assertEquals("SELECT COUNT(*) FROM ( SELECT DISTINCT p.name FROM pet p ) c", assertCounted(name.distinct()));
        assertFalse(name.where(Pet_.name, EQUALS, "No such pet").exists());
        assertFalse(name.offset(13).exists());
        assertTrue(name.offset(12).exists());
        // A pet can be without an owner, and such a pet yields no row.
        var owners = pets.select(Owner.class, raw("\0", Owner.class));
        assertEquals("SELECT COUNT(*) FROM pet p INNER JOIN owner o ON p.owner_id = o.id", assertCounted(owners));
        assertEquals(12, owners.getResultCount());
    }

    /** The columns of the list have a name of their own, as two of them can share one and a function call has none. */
    @Test
    public void testCountOfAListWithTextKeepsItAsItIsWritten() {
        var pets = ORMTemplate.of(dataSource).entity(Pet.class);
        var names = pets.select(Names.class, raw("\0, \0", Pet_.name, Pet_.owner.address.city.name));
        assertEquals("SELECT COUNT(*) FROM ( SELECT p.name, c.name FROM pet p LEFT JOIN owner o ON p.owner_id = o.id "
                + "LEFT JOIN city c ON o.city_id = c.id ) c (column_1, column_2)", assertCounted(names));
        assertEquals(13, names.orderBy(Pet_.id).page(0, 5).totalCount());
        assertCounted(names.limit(3));
        assertCounted(names.distinct());
        assertCounted(names.distinct().offset(2));
        assertCounted(pets.select(Names.class, raw("DISTINCT \0, \0", Pet_.name, Pet_.name)));
        assertEquals(1, pets.select(Names.class, raw("MIN(\0), MAX(\0)", Pet_.name, Pet_.name)).getResultCount());
        assertCounted(pets.select(Names.class, raw("\0.name, \0.name", Pet.class, Pet.class)));
        assertCounted(pets.select(Names.class, raw("""
                COALESCE(\0, 'a, b'), -- a comment, with a comma
                \0""", Pet_.name, Pet_.name)));
        // A pet can be without an owner, and such a pet yields no row.
        var owners = pets.select(OwnerName.class, raw("\0, \0", Owner.class, Pet_.name));
        assertCounted(owners);
        assertEquals(12, owners.getResultCount());
        assertCounted(owners.distinct());
        assertCounted(owners.offset(4));
    }

    @Test
    public void testCountOfGroupsKeepsTheListAsItIsWritten() {
        var pets = ORMTemplate.of(dataSource).entity(Pet.class);
        var counts = pets.select(OwnerCount.class, raw("\0, \0, COUNT(*)", Owner.class, City.class))
                .groupBy(Pet_.owner, Pet_.owner.address.city);
        assertCounted(counts);
        assertCounted(counts.having(raw("COUNT(*) > 1")));
        assertFalse(counts.having(raw("COUNT(*) > 100")).exists());
        // A clause of the query can use a name that the list gives.
        assertCounted(pets.select(OwnerCount.class, raw("\0, \0, COUNT(*) AS total", Owner.class, City.class))
                .groupBy(Pet_.owner, Pet_.owner.address.city).having(raw("total > 1")));
        var owners = pets.select(Owner.class).groupBy(Pet_.owner);
        assertTrue(assertCounted(owners).startsWith("SELECT COUNT(*) FROM ( SELECT 1 AS one FROM pet p "));
    }

    /** The type of the result tells how many columns the list has, which a class that is no record does not. */
    @Test
    public void testCountNamesTheColumnsOfEachTypeOfResult() {
        var orm = ORMTemplate.of(dataSource);
        assertTrue(assertCounted(orm.entity(Pet.class).select(String.class, raw("UPPER(\0)", Pet_.name))).endsWith(") c (column_1)"));
        assertTrue(assertCounted(orm.entity(Animal.class).select(Animal.class, raw("DISTINCT \0", Animal.class))).contains(") c (column_1, column_2, "));
        assertTrue(assertCounted(orm.entity(Pet.class).select(NameHolder.class, raw("UPPER(\0)", Pet_.name))).endsWith(") c"));
    }

    record ViewReference(Ref<VisitView> view) {}

    /** A reference needs a key, which the projection does not have. */
    @Test
    public void testCountOfATypeWithoutKnownColumnsIsRefusedAsItsRowsAre() {
        var query = ORMTemplate.of(dataSource).entity(Pet.class).select(ViewReference.class, raw("UPPER(\0)", Pet_.name));
        assertThrows(PersistenceException.class, query::getResultList);
        assertThrows(PersistenceException.class, query::getResultCount);
    }

    public static final class NameHolder {
        private final String name;

        public NameHolder(String name) {
            this.name = name;
        }
    }

    @Test
    public void testDistinctRowsAfterAnOffsetExist() {
        var pets = ORMTemplate.of(dataSource).entity(Pet.class);
        var distinct = pets.select().distinct().orderBy(Pet_.id);
        assertTrue(distinct.offset(12).exists());
        assertFalse(distinct.offset(13).exists());
        assertTrue(pets.select().distinct().offset(12).exists());
    }

    @Test
    public void testCountOfAFunctionCallKeepsTheCall() {
        var pets = ORMTemplate.of(dataSource).entity(Pet.class);
        SqlFunction<String> max = SqlFunction.of("MAX");
        // The function can be an aggregate, which makes one row of all.
        assertEquals(1, pets.select(String.class, raw("\0", max.apply(Pet_.name))).getResultCount());
        assertEquals(1, pets.select(String.class, raw("\0", Metamodel.key(max.apply(Pet_.name)))).getResultCount());
        assertCounted(pets.select(Names.class, raw("\0, \0", max.apply(Pet_.name), max.apply(Pet_.owner.firstName))));
    }

    @Test
    public void testCountOfNestedSqlKeepsItsNames() {
        var pets = ORMTemplate.of(dataSource).entity(Pet.class);
        assertCounted(pets.select(String.class, raw("\0", unsafe("DISTINCT p.name AS pet_name"))));
        assertCounted(pets.select(Names.class, raw("\0, p.name || \0", Pet_.name, "text")));
        assertCounted(pets.select(Names.class, raw("p.name, \0", unsafe("p.name AS name_again"))));
    }

    @Test
    public void testCountOfATemplateWithAFieldInAComment() {
        var pets = ORMTemplate.of(dataSource).entity(Pet.class);
        assertCounted(pets.select(String.class, raw("\0 /* not \0, but the name */", Pet_.name, Pet_.id)));
    }

    @Test
    public void testDistinctRecordsWithoutAPrimaryKeyAreCountedByAllColumns() {
        var views = ORMTemplate.of(dataSource).projection(VisitView.class);
        var distinct = views.select(VisitView.class, raw("DISTINCT \0", VisitView.class));
        long expected = distinct.getResultList().size();
        assertEquals(expected, distinct.getResultCount());
        var rows = views.select().distinct();
        int count = rows.getResultList().size();
        assertTrue(rows.offset(count - 1).exists());
        assertFalse(rows.offset(count).exists());
    }

    @Test
    public void testDistinctRowsOfASubqueryAfterAnOffsetExist() {
        var orm = ORMTemplate.of(dataSource);
        var cities = orm.selectFrom(City.class);
        int count = cities.getResultList().size();
        assertEquals(count, cities.where(it -> it.exists(orm.subquery(Pet.class).distinct().offset(12))).getResultList().size());
        assertEquals(0, cities.where(it -> it.exists(orm.subquery(Pet.class).distinct().offset(13))).getResultList().size());
    }
}
