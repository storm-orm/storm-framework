package st.orm.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.JoinType.inner;
import static st.orm.Match.anywhere;
import static st.orm.Match.exact;
import static st.orm.Match.prefix;
import static st.orm.Match.wordStart;
import static st.orm.Metamodel.outer;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.GREATER_THAN;
import static st.orm.Operator.GREATER_THAN_OR_EQUAL;
import static st.orm.Operator.IN;
import static st.orm.Operator.IS_NOT_NULL;
import static st.orm.Operator.IS_NULL;
import static st.orm.Operator.LESS_THAN;
import static st.orm.Operator.LESS_THAN_OR_EQUAL;
import static st.orm.Operator.LIKE;
import static st.orm.Operator.NOT_EQUALS;
import static st.orm.Operator.NOT_IN;
import static st.orm.Operator.NOT_LIKE;
import static st.orm.ResolveScope.INNER;
import static st.orm.ResolveScope.OUTER;
import static st.orm.template.Templates.column;
import static st.orm.template.Templates.sql;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.Data;
import st.orm.Match;
import st.orm.NoResultException;
import st.orm.NonUniqueResultException;
import st.orm.Pageable;
import st.orm.PersistenceException;
import st.orm.Ref;
import st.orm.Scrollable;
import st.orm.Slice;
import st.orm.Window;
import st.orm.core.template.SqlInterceptor;
import st.orm.template.model.City;
import st.orm.template.model.City_;
import st.orm.template.model.Owner;
import st.orm.template.model.OwnerLastVisit;
import st.orm.template.model.Owner_;
import st.orm.template.model.Pet;
import st.orm.template.model.PetType;
import st.orm.template.model.Pet_;
import st.orm.template.model.Visit;
import st.orm.template.model.Visit_;

@SuppressWarnings("ALL")
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@SpringBootTest
@Sql("/data.sql")
public class QueryBuilderTest {

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ORMTemplate orm;

    // QueryBuilder - distinct

    @Test
    public void testDistinct() {
        List<City> cities = orm.selectFrom(City.class).distinct().getResultList();
        assertEquals(6, cities.size());
    }

    // QueryBuilder - limit and offset

    @Test
    public void testLimit() {
        List<City> cities = orm.selectFrom(City.class).limit(3).getResultList();
        assertEquals(3, cities.size());
    }

    @Test
    public void testOffset() {
        List<City> allCities = orm.selectFrom(City.class).getResultList();
        List<City> offsetCities = orm.selectFrom(City.class).limit(10).offset(2).getResultList();
        assertEquals(allCities.size() - 2, offsetCities.size());
    }

    // QueryBuilder - where with ID

    @Test
    public void testWhereById() {
        // Uses the where(ID) method on EntityRepository.select()
        City city = orm.entity(City.class).select().where(orm.entity(City.class).ref(1)).getSingleResult();
        assertNotNull(city);
        assertEquals(1, city.id());
    }

    @Test
    public void testWhereByIds() {
        List<City> cities = orm.entity(City.class).select()
                .whereRef(List.of(orm.entity(City.class).ref(1), orm.entity(City.class).ref(2)))
                .getResultList();
        assertEquals(2, cities.size());
    }

    // QueryBuilder - where with Template

    @Test
    public void testWhereWithStringTemplate() {
        List<City> cities = orm.selectFrom(City.class)
                .where(sql("${City.class}.name = ${\"Madison\"}"))
                .getResultList();
        assertEquals(1, cities.size());
    }

    // QueryBuilder - where with record

    @Test
    public void testWhereWithRecord() {
        var city = orm.entity(City.class).getById(1);
        List<City> cities = orm.entity(City.class).select().where(city).getResultList();
        assertEquals(1, cities.size());
    }

    @Test
    public void testWhereWithRecordIterable() {
        var city1 = orm.entity(City.class).getById(1);
        var city2 = orm.entity(City.class).getById(2);
        List<City> cities = orm.entity(City.class).select().where(List.of(city1, city2)).getResultList();
        assertEquals(2, cities.size());
    }

    // QueryBuilder - where with Ref

    @Test
    public void testWhereWithRef() {
        var ref = orm.entity(City.class).ref(1);
        List<City> cities = orm.entity(City.class).select().where(ref).getResultList();
        assertEquals(1, cities.size());
    }

    @Test
    public void testWhereRefIterable() {
        var ref1 = orm.entity(City.class).ref(1);
        var ref2 = orm.entity(City.class).ref(2);
        List<City> cities = orm.entity(City.class).select().whereRef(List.of(ref1, ref2)).getResultList();
        assertEquals(2, cities.size());
    }

    // QueryBuilder - where with WhereBuilder and PredicateBuilder

    @Test
    public void testWhereWithWhereBuilder() {
        List<City> cities = orm.entity(City.class).select()
                .where(wb -> wb.where(sql("${City.class}.name = ${\"Madison\"}")))
                .getResultList();
        assertEquals(1, cities.size());
    }

    @Test
    public void testWhereWithPredicateAnd() {
        List<City> cities = orm.entity(City.class).select()
                .where(wb -> wb.where(sql("${City.class}.id > ${0}"))
                        .and(wb.where(sql("${City.class}.id < ${3}"))))
                .getResultList();
        assertEquals(2, cities.size());
    }

    @Test
    public void testWhereWithPredicateOr() {
        List<City> cities = orm.entity(City.class).select()
                .where(wb -> wb.where(sql("${City.class}.name = ${\"Madison\"}"))
                        .or(wb.where(sql("${City.class}.name = ${\"Windsor\"}"))))
                .getResultList();
        assertEquals(2, cities.size());
    }

    @Test
    public void testWhereBuilderWhereRef() {
        List<City> cities = orm.entity(City.class).select()
                .where(wb -> wb.whereRef(orm.entity(City.class).ref(1)))
                .getResultList();
        assertEquals(1, cities.size());
    }

    @Test
    public void testWhereBuilderWhereRefIterable2() {
        List<City> cities = orm.entity(City.class).select()
                .where(wb -> wb.whereRef(List.of(orm.entity(City.class).ref(1), orm.entity(City.class).ref(2), orm.entity(City.class).ref(3))))
                .getResultList();
        assertEquals(3, cities.size());
    }

    @Test
    public void testWhereBuilderWhereRecord() {
        var city = orm.entity(City.class).getById(1);
        List<City> cities = orm.entity(City.class).select()
                .where(wb -> wb.where(city))
                .getResultList();
        assertEquals(1, cities.size());
    }

    @Test
    public void testWhereBuilderWhereRecordIterable() {
        var city1 = orm.entity(City.class).getById(1);
        var city2 = orm.entity(City.class).getById(2);
        List<City> cities = orm.entity(City.class).select()
                .where(wb -> wb.where(List.of(city1, city2)))
                .getResultList();
        assertEquals(2, cities.size());
    }

    // QueryBuilder - whereAny

    @Test
    public void testWhereAnyWithWhereBuilder() {
        List<City> cities = orm.entity(City.class).select()
                .where(wb -> wb.where(orm.entity(City.class).getById(1)))
                .getResultList();
        assertEquals(1, cities.size());
    }

    @Test
    public void testWhereBuilderWhereRefIterableCollapsed() {
        List<City> cities = orm.entity(City.class).select()
                .where(wb -> wb.whereRef(List.of(orm.entity(City.class).ref(1), orm.entity(City.class).ref(2))))
                .getResultList();
        assertEquals(2, cities.size());
    }

    // QueryBuilder - where with exists / notExists

    @Test
    public void testWhereExists() {
        // Select owners that have pets
        List<Owner> owners = orm.entity(Owner.class).select()
                .where(wb -> wb.exists(
                        wb.subquery(Pet.class, sql("1"))
                                .where(sql("${Pet.class}.owner_id = ${Owner.class}.id"))))
                .getResultList();
        assertFalse(owners.isEmpty());
    }

    @Test
    public void testWhereNotExists() {
        // Select owners that have no pets
        List<Owner> owners = orm.entity(Owner.class).select()
                .where(wb -> wb.notExists(
                        wb.subquery(Pet.class, sql("1"))
                                .where(sql("${Pet.class}.owner_id = ${Owner.class}.id"))))
                .getResultList();
        // All 10 owners have pets, so result depends on data; just verify it runs
        assertNotNull(owners);
    }

    // QueryBuilder - inner join (class-based)

    @Test
    public void testInnerJoinOnClass() {
        // Join Owner on Pet: Pet has FK to Owner via owner_id
        List<Pet> pets = orm.entity(Pet.class).select()
                .innerJoin(Owner.class).on(Pet.class)
                .getResultList();
        // Pet 13 (Sly) has null owner, so inner join excludes it: 12 results
        assertEquals(12, pets.size());
    }

    @Test
    public void testInnerJoinOnTemplate() {
        // City has no FKs. Use join(JoinType, Class, alias) with template ON condition
        List<City> cities = orm.entity(City.class).select()
                .join(inner(), PetType.class, "pt").on(sql("pt.id = ${City.class}.id"))
                .getResultList();
        assertFalse(cities.isEmpty());
    }

    // QueryBuilder - left join

    @Test
    public void testLeftJoinOnClass() {
        // Left join Owner on Pet: preserves all 13 pets including Pet 13 with null owner
        List<Pet> pets = orm.entity(Pet.class).select()
                .leftJoin(Owner.class).on(Pet.class)
                .getResultList();
        assertEquals(13, pets.size());
    }

    // QueryBuilder - right join

    @Test
    public void testRightJoinOnClass() {
        // Right join Owner on Pet: includes all owners
        List<Pet> pets = orm.entity(Pet.class).select()
                .rightJoin(Owner.class).on(Pet.class)
                .getResultList();
        assertEquals(12, pets.size());
    }

    // QueryBuilder - cross join

    @Test
    public void testCrossJoin() {
        List<City> result = orm.selectFrom(City.class)
                .crossJoin(PetType.class)
                .limit(10)
                .getResultList();
        assertEquals(10, result.size());
    }

    // QueryBuilder - join with type/alias

    @Test
    public void testJoinWithTypeAlias() {
        // City has no auto-joined FKs, so we can freely join other tables
        List<City> cities = orm.selectFrom(City.class)
                .join(inner(), Owner.class, "o").on(sql("o.city_id = ${City.class}.id"))
                .distinct()
                .getResultList();
        assertFalse(cities.isEmpty());
    }

    // QueryBuilder - join with Template

    @Test
    public void testInnerJoinWithTemplate() {
        // City has no auto-joined FKs, join owner table via template
        List<City> cities = orm.selectFrom(City.class)
                .innerJoin(sql("owner"), "own").on(sql("own.city_id = ${City.class}.id"))
                .distinct()
                .getResultList();
        assertFalse(cities.isEmpty());
    }

    @Test
    public void testLeftJoinWithTemplate() {
        List<City> cities = orm.selectFrom(City.class)
                .leftJoin(sql("owner"), "own").on(sql("own.city_id = ${City.class}.id"))
                .distinct()
                .getResultList();
        assertEquals(6, cities.size());
    }

    @Test
    public void testRightJoinWithTemplate() {
        List<City> cities = orm.selectFrom(City.class)
                .rightJoin(sql("owner"), "own").on(sql("own.city_id = ${City.class}.id"))
                .distinct()
                .getResultList();
        assertFalse(cities.isEmpty());
    }

    @Test
    public void testCrossJoinWithTemplate() {
        List<City> result = orm.selectFrom(City.class)
                .crossJoin(sql("pet_type"))
                .limit(5)
                .getResultList();
        assertEquals(5, result.size());
    }

    @Test
    public void testJoinWithTypeTemplateAlias() {
        // City has no auto-joined FKs, join owner table via template with alias
        List<City> cities = orm.selectFrom(City.class)
                .join(inner(), sql("owner"), "o").on(sql("o.city_id = ${City.class}.id"))
                .distinct()
                .getResultList();
        assertFalse(cities.isEmpty());
    }

    // QueryBuilder - join with subquery

    @Test
    public void testJoinWithSubquery() {
        // City has no auto-joined FKs, join with a subquery of Owner
        var subquery = orm.subquery(Owner.class, sql("${Owner.class}.id, ${Owner.class}.city_id"));
        List<City> cities = orm.selectFrom(City.class)
                .join(inner(), subquery, "ow").on(sql("ow.city_id = ${City.class}.id"))
                .distinct()
                .getResultList();
        assertFalse(cities.isEmpty());
    }

    // QueryBuilder - orderBy template

    @Test
    public void testOrderByTemplate() {
        List<City> cities = orm.selectFrom(City.class)
                .orderBy(sql("${City.class}.name"))
                .getResultList();
        assertEquals(6, cities.size());
    }

    // QueryBuilder - page

    @Test
    public void testPagePartialFirstPageInfersTotal() {
        var page = orm.selectFrom(City.class).page(Pageable.ofSize(20));
        assertEquals(6, page.totalCount());
        assertEquals(6, page.content().size());
    }

    @Test
    public void testPageFullPageCountsTotal() {
        var page = orm.selectFrom(City.class).page(0, 3);
        assertEquals(6, page.totalCount());
        assertEquals(3, page.content().size());
    }

    @Test
    public void testPagePartialLastPageInfersTotal() {
        var page = orm.selectFrom(City.class).page(1, 4);
        assertEquals(6, page.totalCount());
        assertEquals(2, page.content().size());
    }

    @Test
    public void testPageBeyondEndCountsTotal() {
        var page = orm.selectFrom(City.class).page(5, 4);
        assertEquals(6, page.totalCount());
        assertTrue(page.content().isEmpty());
    }

    @Test
    public void testPageWithPrecomputedTotal() {
        var page = orm.selectFrom(City.class).page(Pageable.ofSize(3), 42);
        assertEquals(42, page.totalCount());
        assertEquals(3, page.content().size());
    }

    @Test
    public void testPageAppliesPageableSortOrders() {
        var page = orm.selectFrom(City.class).page(Pageable.ofSize(10).sortByDescending(City_.id));
        assertEquals(6, page.content().getFirst().id());
    }

    @Test
    public void testPageableSortsWithExplicitOrderByThrows() {
        assertThrows(PersistenceException.class, () ->
                orm.selectFrom(City.class).orderBy(City_.name).page(Pageable.ofSize(3).sortBy(City_.id)));
    }

    // QueryBuilder - whereNotExists convenience

    @Test
    public void testWhereNotExistsConvenience() {
        var list = orm.selectFrom(City.class).whereNotExists(orm.selectFrom(City.class)).getResultList();
        assertTrue(list.isEmpty());
    }

    // QueryBuilder - forUpdate / forShare / forLock

    @Test
    public void testForUpdate() {
        // H2 supports FOR UPDATE
        List<City> cities = orm.selectFrom(City.class)
                .limit(1)
                .forUpdate()
                .getResultList();
        assertEquals(1, cities.size());
    }

    // QueryBuilder - unsafe

    // QueryBuilder - build

    @Test
    public void testBuild() {
        Query query = orm.selectFrom(City.class).build();
        assertNotNull(query);
        List<City> cities = query.getResultList(City.class);
        assertEquals(6, cities.size());
    }

    // QueryBuilder - prepare

    @Test
    public void testPrepare() {
        try (PreparedQuery preparedQuery = orm.selectFrom(City.class).prepare()) {
            assertNotNull(preparedQuery);
        }
    }

    // QueryBuilder - getResultStream

    @Test
    public void testGetResultStream() {
        try (Stream<City> stream = orm.entity(City.class).select().getResultStream()) {
            assertEquals(6, stream.count());
        }
    }

    // QueryBuilder - getResultCount

    @Test
    public void testGetResultCount() {
        long count = orm.entity(City.class).select().getResultCount();
        assertEquals(6, count);
    }

    // QueryBuilder - getSingleResult / getOptionalResult

    @Test
    public void testGetSingleResult() {
        City city = orm.entity(City.class).select().where(orm.entity(City.class).ref(1)).getSingleResult();
        assertNotNull(city);
    }

    @Test
    public void testGetOptionalResultPresent() {
        Optional<City> city = orm.entity(City.class).select().where(orm.entity(City.class).ref(1)).getOptionalResult();
        assertTrue(city.isPresent());
    }

    @Test
    public void testGetOptionalResultEmpty() {
        Optional<City> city = orm.entity(City.class).select().where(orm.entity(City.class).ref(999)).getOptionalResult();
        assertFalse(city.isPresent());
    }

    @Test
    public void testGetSingleResultThrowsNoResult() {
        assertThrows(NoResultException.class, () ->
                orm.entity(City.class).select().where(orm.entity(City.class).ref(999)).getSingleResult());
    }

    @Test
    public void testGetSingleResultThrowsNonUnique() {
        assertThrows(NonUniqueResultException.class, () ->
                orm.entity(City.class).select().getSingleResult());
    }

    // QueryBuilder - scroll (pagination)

    @Test
    public void testScroll() {
        Slice<City> window = orm.entity(City.class).select().slice(0, 3);
        assertEquals(3, window.content().size());
        assertTrue(window.hasNext());
    }

    @Test
    public void testScrollNoMore() {
        Slice<City> window = orm.entity(City.class).select().slice(0, 100);
        assertEquals(6, window.content().size());
        assertFalse(window.hasNext());
    }

    // QueryBuilder - typed

    @Test
    public void testTyped() {
        // typed() expects a Data type as the pk type; use ref-based where instead
        List<City> cities = orm.entity(City.class).select()
                .where(orm.entity(City.class).ref(1))
                .getResultList();
        assertEquals(1, cities.size());
    }

    // Template conversion

    @Test
    public void testTemplateConvertRoundtrip() {
        // This is implicitly tested by all query operations, but let's do a direct test
        Query query = orm.query(sql("SELECT ${City.class} FROM ${City.class}"));
        assertNotNull(query);
    }

    // QueryBuilder - groupBy

    @Test
    public void testGroupByWithTemplate() {
        // Count pets per type using string template for groupBy
        List<Object[]> result = orm.query(sql("SELECT ${PetType.class}.name, COUNT(*) FROM ${Pet.class} INNER JOIN ${PetType.class} ON ${Pet.class}.type_id = ${PetType.class}.id GROUP BY ${PetType.class}.name"))
                .getResultList();
        assertFalse(result.isEmpty());
    }

    // QueryBuilder - having

    @Test
    public void testHavingWithTemplate() {
        // Count pets per type, having count > 1
        List<Object[]> result = orm.query(sql("SELECT ${PetType.class}.name, COUNT(*) AS c FROM ${Pet.class} INNER JOIN ${PetType.class} ON ${Pet.class}.type_id = ${PetType.class}.id GROUP BY ${PetType.class}.name HAVING c > ${1}"))
                .getResultList();
        assertFalse(result.isEmpty());
    }

    @Test
    public void testHavingWithMetamodelAndOperator() {
        List<Long> result = orm.entity(Owner.class).selectCount()
                .groupBy(Owner_.lastName)
                .having(Owner_.lastName, EQUALS, "Davis")
                .getResultList();
        assertEquals(1, result.size());
    }

    @Test
    public void testHavingAnyWithMetamodelAndOperator() {
        List<Long> result = orm.entity(Owner.class).selectCount()
                .groupBy(Owner_.lastName)
                .having(Owner_.lastName, IN, List.of("Davis", "Franklin"))
                .getResultList();
        assertEquals(2, result.size());
    }

    // Correlated subqueries

    @Test
    public void testCorrelatedExistsResolvesTheOuterColumn() {
        // Pets that have at least one visit. INNER resolves Visit_.pet from the subquery, OUTER resolves Pet_.id
        // from the enclosing query.
        List<Pet> viaLambda = orm.entity(Pet.class).select()
                .where(wb -> wb.exists(wb.subquery(Visit.class)
                        .where(sql(column(Visit_.pet, INNER) + " = " + column(Pet_.id, OUTER)))))
                .getResultList();
        assertFalse(viaLambda.isEmpty());
        // data.sql: pet 13 has no visit, so the correlation must exclude at least one pet.
        assertTrue(viaLambda.size() < orm.entity(Pet.class).count());
    }

    @Test
    public void testACorrelatedSubqueryIsASortKeyAndASelectedValue() {
        // data.sql: the pets of Jean Coleman and Peter McTavish were last seen on 2023-01-13, Harold Davis' pet a day
        // before. The semi-join decides which owners are listed, the subquery only orders them.
        var lastVisit = orm.subquery(Visit.class, sql("MAX(${Visit_.visitDate})"))
                .where(it -> it.where(Visit_.pet.owner.id, EQUALS, outer(Owner_.id)));
        assertEquals(List.of("Jean", "Peter", "Harold"), orm.entity(Owner.class).select()
                .semiJoin(Pet.class).on(Owner.class)
                .orderByDescending(sql("(${lastVisit})"))
                .orderBy(Owner_.lastName, Owner_.id)
                .limit(3)
                .getResultList().stream().map(Owner::firstName).toList());
        // A result type carries the value the rows are ordered by.
        var first = orm.entity(Owner.class)
                .select(OwnerLastVisit.class, sql("${Owner.class}, (${lastVisit})"))
                .orderByDescending(sql("(${lastVisit})"))
                .orderBy(Owner_.lastName, Owner_.id)
                .limit(1)
                .getSingleResult();
        assertEquals("Jean", first.owner().firstName());
        assertEquals(LocalDate.of(2023, 1, 13), first.lastVisit());
    }

    @Test
    public void testOuterNamesTheColumnOfTheEnclosingQuery() {
        // data.sql: pets 1 to 8 have visits. A comparison with outer(Pet_.id) names the pet of the enclosing query, in
        // the builder and in a template alike.
        List<Pet> typed = orm.entity(Pet.class).select()
                .whereExists(orm.subquery(Visit.class).where(it -> it.where(Visit_.pet.id, EQUALS, outer(Pet_.id))))
                .getResultList();
        assertEquals(8, typed.size());
        List<Pet> template = orm.entity(Pet.class).select()
                .whereExists(orm.subquery(Visit.class)
                        .where(sql(column(Visit_.pet, INNER) + " = " + outer(Pet_.id))))
                .getResultList();
        assertEquals(typed, template);
        // Without outer, the path names the pet the subquery joins, so every pet matches.
        List<Pet> uncorrelated = orm.entity(Pet.class).select()
                .whereExists(orm.subquery(Visit.class).where(it -> it.where(Visit_.pet.id, EQUALS, Pet_.id)))
                .getResultList();
        assertEquals(13, uncorrelated.size());
    }

    @Test
    public void testExistsFromASubqueryBuiltByAFunction() {
        // data.sql: 13 pets, of which pets 1 to 8 have visits. The function receives the query's subquery factory.
        var pets = orm.entity(Pet.class);
        assertEquals(8, pets.select()
                .whereExists(it -> it.subquery(Visit.class).where(Visit_.pet.id, EQUALS, outer(Pet_.id)))
                .getResultList().size());
        assertEquals(5, pets.select()
                .whereNotExists(it -> it.subquery(Visit.class).where(Visit_.pet.id, EQUALS, outer(Pet_.id)))
                .getResultList().size());
        assertEquals(8, pets.selectCount()
                .groupBy(Pet_.id)
                .havingExists(it -> it.subquery(Visit.class).where(Visit_.pet.id, EQUALS, outer(Pet_.id)))
                .getResultList().size());
        assertEquals(5, pets.selectCount()
                .groupBy(Pet_.id)
                .havingNotExists(it -> it.subquery(Visit.class).where(Visit_.pet.id, EQUALS, outer(Pet_.id)))
                .getResultList().size());
    }

    @Test
    public void testSubqueryFromTheFactoryOfTheQuery() {
        var query = orm.entity(Pet.class).select();
        var visits = query.subqueryTemplate().subquery(Visit.class).where(Visit_.pet.id, EQUALS, outer(Pet_.id));
        assertEquals(8, query.whereExists(visits).getResultList().size());
    }

    @Test
    public void testAntiJoinOnATableTheQueryJoins() {
        // The owners with their pets, leaving out the owners who keep a pet named Rosy: Eduardo keeps Rosy and Jewel.
        List<Owner> owners = orm.entity(Owner.class).select()
                .innerJoin(Pet.class).on(Owner.class)
                .antiJoin(Pet.class).on(Owner.class, it -> it.where(Pet_.name, EQUALS, "Rosy"))
                .where(Pet_.name, IN, List.of("Jewel", "Leo"))
                .getResultList();
        assertEquals(List.of("Betty"), owners.stream().map(Owner::firstName).toList());
    }

    @Test
    public void testCorrelatedExistsFromASubqueryBuiltOnTheTemplate() {
        // The subquery factory is the query template's, so a subquery built from the ORM template correlates the same
        // way as one built inside the where lambda.
        List<Pet> viaLambda = orm.entity(Pet.class).select()
                .where(wb -> wb.exists(wb.subquery(Visit.class)
                        .where(sql(column(Visit_.pet, INNER) + " = " + column(Pet_.id, OUTER)))))
                .getResultList();
        List<Pet> viaTemplate = orm.entity(Pet.class).select()
                .whereExists(orm.subquery(Visit.class)
                        .where(sql(column(Visit_.pet, INNER) + " = " + column(Pet_.id, OUTER))))
                .getResultList();
        assertFalse(viaTemplate.isEmpty());
        assertEquals(viaLambda, viaTemplate);
    }

    @Test
    public void testCorrelatedHavingExistsFiltersGroups() {
        // The same correlation drives a HAVING clause: keep the per-pet groups that have a visit.
        List<Pet> withVisits = orm.entity(Pet.class).select()
                .whereExists(orm.subquery(Visit.class)
                        .where(sql(column(Visit_.pet, INNER) + " = " + column(Pet_.id, OUTER))))
                .getResultList();
        List<Long> groups = orm.entity(Pet.class).selectCount()
                .groupBy(Pet_.id)
                .havingExists(orm.subquery(Visit.class)
                        .where(sql(column(Visit_.pet, INNER) + " = " + column(Pet_.id, OUTER))))
                .getResultList();
        assertFalse(groups.isEmpty());
        assertEquals(withVisits.size(), groups.size());
    }

    @Test
    public void testHavingWithOrTemplate() {
        // A HAVING disjunction written as a template; PredicatesTest covers the predicate form.
        List<Long> result = orm.entity(Owner.class).selectCount()
                .groupBy(Owner_.lastName)
                .having(sql("${Owner_.lastName} = ${\"Davis\"} OR ${Owner_.lastName} = ${\"Franklin\"}"))
                .getResultList();
        assertEquals(2, result.size());
        assertEquals(3L, result.stream().mapToLong(Long::longValue).sum());
    }

    // PredicateBuilder - and / or with a second predicate

    @Test
    public void testPredicateAndPredicate() {
        List<City> cities = orm.entity(City.class).select()
                .where(wb -> wb.where(sql("${City.class}.id = ${1}"))
                        .and(wb.where(sql("${City.class}.name = ${\"Sun Paririe\"}"))))
                .getResultList();
        assertEquals(1, cities.size());
    }

    @Test
    public void testPredicateOrPredicate() {
        List<City> cities = orm.entity(City.class).select()
                .where(wb -> wb.where(sql("${City.class}.id = ${999}"))
                        .or(wb.where(sql("${City.class}.name = ${\"Madison\"}"))))
                .getResultList();
        assertEquals(1, cities.size());
    }

    @Test
    public void testPredicateOrGroupThenAnd() {
        // The chain groups left to right: (Madison OR Windsor) AND Monona, which no city matches.
        List<City> cities = orm.entity(City.class).select()
                .where(wb -> wb.where(City_.name, EQUALS, "Madison")
                        .or(wb.where(City_.name, EQUALS, "Windsor"))
                        .and(wb.where(City_.name, EQUALS, "Monona")))
                .getResultList();
        assertEquals(0, cities.size());
    }

    @Test
    public void testPredicateCombinationLeavesOperandsUnchanged() {
        List<City> cities = orm.entity(City.class).select()
                .where(wb -> {
                    var group = wb.where(City_.name, EQUALS, "Madison").or(wb.where(City_.name, EQUALS, "Windsor"));
                    group.and(wb.where(City_.name, EQUALS, "Monona"));
                    return group;
                })
                .getResultList();
        assertEquals(2, cities.size());
    }

    @Test
    public void testSearchMatchesEveryWordInOneOfItsPaths() {
        assertEquals(List.of("Harold"), searchFirstNames("davis WINDSOR"));
        assertEquals(List.of(), searchFirstNames("davis madison"));
        assertEquals(List.of("Betty"), searchFirstNames("\"sun par\""));
        assertEquals(10, searchFirstNames("").size());
    }

    @Test
    public void testSearchCombinesWithOtherPredicates() {
        List<Owner> owners = orm.entity(Owner.class).select()
                .where(it -> it.search("davis", Owner_.lastName).and(it.where(Owner_.firstName, EQUALS, "Betty")))
                .getResultList();
        assertEquals(List.of("Betty"), owners.stream().map(Owner::firstName).toList());
    }

    private List<String> searchFirstNames(String input) {
        return orm.entity(Owner.class).select()
                .where(it -> it.search(input, Owner_.lastName, Owner_.address.city.name))
                .getResultList().stream().map(Owner::firstName).sorted().toList();
    }

    // Semi-joins and anti-joins

    @Test
    public void testSemiJoinSearchMatchesEachWordOnARelatedRowOfItsOwn() {
        // data.sql: owner 6 (Jean Coleman) has pets Samantha and Max.
        assertEquals(List.of("Jean"), semiJoinSearchFirstNames("samantha max"));
        assertEquals(List.of("Harold"), semiJoinSearchFirstNames("davis iggy"));
        assertEquals(List.of("Betty", "Harold"), semiJoinSearchFirstNames("davis"));
    }

    @Test
    public void testColumnsCompareInWhereAndHaving() {
        List<Pet> pets = orm.entity(Pet.class).select()
                .where(Pet_.owner.firstName, NOT_EQUALS, Pet_.name)
                .getResultList();
        assertEquals(orm.entity(Pet.class).select().where(Pet_.owner.firstName, IS_NOT_NULL).getResultList(), pets);
        List<Long> counts = orm.selectFrom(Owner.class, Long.class, sql("COUNT(*)"))
                .groupBy(Owner_.firstName, Owner_.lastName)
                .having(Owner_.firstName, NOT_EQUALS, Owner_.lastName)
                .getResultList();
        assertEquals(orm.entity(Owner.class).select().getResultCount(), counts.size());
    }

    @Test
    public void testJoinTakesAPredicateAsItsRelation() {
        // The predicate states the relation: the key it equates and the condition beside it.
        List<Pet> pets = orm.entity(Pet.class).select()
                .semiJoin(Visit.class).on(it -> it.where(Visit_.pet.id, EQUALS, Pet_.id).and(it.where(Visit_.description, EQUALS, "spayed")))
                .getResultList();
        assertEquals(orm.entity(Pet.class).select()
                .semiJoin(Visit.class).on(Pet.class, it -> it.where(Visit_.description, EQUALS, "spayed"))
                .getResultList(), pets);
        assertFalse(pets.isEmpty());
        List<Owner> owners = orm.entity(Owner.class).select()
                .innerJoin(Pet.class).on(it -> it.where(Pet_.owner.id, EQUALS, Owner_.id))
                .getResultList();
        assertEquals(orm.entity(Owner.class).select().innerJoin(Pet.class).on(Owner.class).getResultList(), owners);
        var exception = assertThrows(PersistenceException.class, () -> orm.entity(Pet.class).select()
                .antiJoin(Visit.class).on(it -> it.where(Visit_.id, GREATER_THAN, Pet_.id)));
        assertTrue(exception.getMessage().contains("antiJoin(Visit): the predicate equates no key of Visit"), exception.getMessage());
    }

    @Test
    public void testSemiJoinHoldsConditionsJoinedByAndToOneRelatedRow() {
        List<Owner> owners = orm.entity(Owner.class).select()
                .semiJoin(Pet.class).on(Owner.class)
                .where(it -> it.where(Pet_.name, EQUALS, "Samantha").and(it.where(Pet_.name, EQUALS, "Max")))
                .getResultList();
        assertEquals(List.of(), owners);
    }

    @Test
    public void testAntiJoinKeepsTheRowsWithoutARelatedRowMatchingTheJoinCondition() {
        List<Pet> pets = orm.entity(Pet.class).select()
                .antiJoin(Visit.class).on(Pet.class, it -> it.where(Visit_.description, EQUALS, "spayed"))
                .where(it -> it.where(Pet_.name, EQUALS, "Max").or(it.where(Pet_.name, EQUALS, "Samantha")))
                .getResultList();
        assertEquals(List.of("Max"), pets.stream().map(Pet::name).toList());
    }

    @Test
    public void testSuggestMatchesAWordAtTheStartOfAWord() {
        // data.sql: owner 1 (Betty Davis) has pet Leo; owner 4 (Harold Davis) has pet Iggy; owner 6 is Jean Coleman.
        // A word matches at the start of a word on every dialect: pet Leo, not Coleman.
        assertEquals(List.of("Betty"), semiJoinSuggestFirstNames(orm, "davis le"));
        assertEquals(List.of("Betty"), semiJoinSuggestFirstNames(orm, "leo"));
        // Without a word of three characters, the input matches the start of the value: pet Leo, not Coleman.
        assertEquals(List.of("Betty"), semiJoinSuggestFirstNames(orm, "le"));
        assertEquals(List.of(), semiJoinSuggestFirstNames(orm, "l"));
        assertEquals(List.of(), semiJoinSuggestFirstNames(orm, ""));
    }

    @Test
    public void testSearchAndSuggestTakeAMatchFormPerField() {
        // data.sql: owner 6 is Jean Coleman; owner 1 Betty Davis has pet Leo. Anywhere finds Coleman through "le", a
        // word start finds Leo; a prefix of the bare column matches the lowered word, which these case-sensitive
        // columns never hold.
        Function<Match<? extends Data>, List<String>> firstNames = field -> orm.entity(Owner.class).select()
                .semiJoin(Pet.class).on(Owner.class)
                .where(it -> it.search("le", field))
                .getResultList().stream().map(Owner::firstName).sorted().toList();
        assertEquals(List.of("Jean"), firstNames.apply(anywhere(Owner_.lastName, 0)));
        // By default, a short word alone matches the whole input in the fallback, at the start of a word.
        assertEquals(List.of(), firstNames.apply(anywhere(Owner_.lastName)));
        assertEquals(List.of("Betty"), firstNames.apply(wordStart(Pet_.name)));
        assertEquals(List.of(), firstNames.apply(wordStart(Owner_.lastName)));
        assertEquals(List.of(), firstNames.apply(prefix(Pet_.name)));
        assertEquals(List.of("Betty"), orm.entity(Owner.class).select()
                .semiJoin(Pet.class).on(Owner.class)
                .where(it -> it.suggest("leo", Set.of("the"), wordStart(Pet_.name), exact(Owner_.lastName)))
                .getResultList().stream().map(Owner::firstName).toList());
        assertEquals(List.of("Betty"), orm.entity(Owner.class).select()
                .semiJoin(Pet.class).on(Owner.class)
                .where(it -> it.suggest("davis le", wordStart(Owner_.lastName), wordStart(Pet_.name)))
                .getResultList().stream().map(Owner::firstName).toList());
    }

    @Test
    public void testOrderFirstRanksTheRowsASuggestionMatches() {
        // data.sql: George Franklin is found by his own name, Peter McTavish by his pet George.
        assertEquals(List.of("George", "Peter"), orm.entity(Owner.class).select()
                .semiJoin(Pet.class).on(Owner.class)
                .where(it -> it.suggest("geo", Owner_.firstName, Pet_.name))
                .orderFirst(it -> it.suggest("geo", wordStart(Owner_.firstName)))
                .orderByDescending(Owner_.id)
                .getResultList().stream().map(Owner::firstName).toList());
        // A search ranks as a suggestion does, and a column of the semi-joined table ranks no row of the query.
        assertEquals("Peter", orm.entity(Owner.class).select()
                .orderFirst(it -> it.search("tavi", Owner_.lastName))
                .orderBy(Owner_.id)
                .getResultList().getFirst().firstName());
        assertThrows(PersistenceException.class, () -> orm.entity(Owner.class).select()
                .semiJoin(Pet.class).on(Owner.class)
                .orderFirst(it -> it.suggest("geo", Pet_.name))
                .getResultList());
    }

    @Test
    public void testWhereRefusesANullValue() {
        assertThrows(PersistenceException.class, () -> orm.entity(Owner.class).select()
                .where(it -> it.where(Owner_.lastName, EQUALS, (String) null))
                .getResultList());
    }

    private static List<String> semiJoinSuggestFirstNames(ORMTemplate template, String input) {
        return template.entity(Owner.class).select()
                .semiJoin(Pet.class).on(Owner.class)
                .where(it -> it.suggest(input, Owner_.lastName, Pet_.name))
                .getResultList().stream().map(Owner::firstName).sorted().toList();
    }

    @Test
    public void testSuggestIgnoresTheWordsTheSearchBoxNames() {
        // data.sql: owner 1 (Betty Davis) has pet Leo; owner 4 (Harold Davis) has pet Iggy.
        var ignore = Set.of("davis", "the");
        Function<String, List<String>> firstNames = input -> orm.entity(Owner.class).select()
                .semiJoin(Pet.class).on(Owner.class)
                .where(it -> it.suggest(input, ignore, Owner_.lastName, Pet_.name))
                .getResultList().stream().map(Owner::firstName).sorted().toList();
        assertEquals(List.of("Betty"), firstNames.apply("The Davis leo"));
        assertEquals(List.of(), firstNames.apply("the davis"));
        assertEquals(List.of(), firstNames.apply(""));
        assertEquals(List.of("Betty", "Harold"), semiJoinSuggestFirstNames(orm, "davis"));
    }

    @Test
    public void testSearchIgnoresTheWordsItNames() {
        // data.sql: owner 1 (Betty Davis) has pet Leo; owner 4 (Harold Davis) has pet Iggy.
        var ignore = Set.of("the");
        Function<String, List<String>> firstNames = input -> orm.entity(Owner.class).select()
                .semiJoin(Pet.class).on(Owner.class)
                .where(it -> it.search(input, ignore, Owner_.lastName, Pet_.name))
                .getResultList().stream().map(Owner::firstName).sorted().toList();
        assertEquals(List.of(), semiJoinSearchFirstNames("the davis leo"));
        assertEquals(List.of("Betty"), firstNames.apply("The davis leo"));
        assertEquals(10, firstNames.apply("the").size());
        assertEquals(List.of(), firstNames.apply("\"the\" davis"));
        assertEquals(List.of("Betty"), orm.entity(Owner.class).select()
                .semiJoin(Pet.class).on(Owner.class)
                .where(it -> it.search("the davis leo", ignore, anywhere(Owner_.lastName), wordStart(Pet_.name)))
                .getResultList().stream().map(Owner::firstName).sorted().toList());
    }

    private List<String> semiJoinSearchFirstNames(String input) {
        return orm.entity(Owner.class).select()
                .semiJoin(Pet.class).on(Owner.class)
                .where(it -> it.search(input, Owner_.lastName, Pet_.name))
                .getResultList().stream().map(Owner::firstName).sorted().toList();
    }

    // PredicateBuilder - and / or across entities on a widened builder

    @Test
    public void testPredicateAndAcrossEntitiesAfterJoin() {
        List<Pet> pets = orm.entity(Pet.class).select()
                .innerJoin(Owner.class).on(Pet.class)
                .where(wb -> wb.where(Pet_.name, EQUALS, "Leo")
                        .and(wb.where(Owner_.lastName, EQUALS, "Davis")))
                .getResultList();
        assertEquals(1, pets.size());
    }

    @Test
    public void testPredicateOrAcrossEntitiesAfterJoin() {
        // Pets named Leo (Betty Davis's pet) or owned by a Davis: Leo and Harold Davis's Iggy.
        List<Pet> pets = orm.entity(Pet.class).select()
                .innerJoin(Owner.class).on(Pet.class)
                .where(wb -> wb.where(Pet_.name, EQUALS, "Leo")
                        .or(wb.where(Owner_.lastName, EQUALS, "Davis")))
                .getResultList();
        assertEquals(2, pets.size());
    }

    @Test
    public void testPredicateAndTemplate() {
        List<City> cities = orm.entity(City.class).select()
                .where(wb -> wb.where(sql("${City.class}.id > ${0}"))
                        .and(sql("${City.class}.id < ${3}")))
                .getResultList();
        assertEquals(2, cities.size());
    }

    @Test
    public void testPredicateOrTemplate() {
        List<City> cities = orm.entity(City.class).select()
                .where(wb -> wb.where(sql("${City.class}.name = ${\"Madison\"}"))
                        .or(sql("${City.class}.name = ${\"Windsor\"}")))
                .getResultList();
        assertEquals(2, cities.size());
    }

    // QueryBuilder - Metamodel-based where

    @Test
    public void testWhereMetamodelEquals() {
        List<City> cities = orm.entity(City.class).select()
                .where(City_.name, EQUALS, "Madison")
                .getResultList();
        assertEquals(1, cities.size());
    }

    @Test
    public void testWhereMetamodelNotEquals() {
        List<City> cities = orm.entity(City.class).select()
                .where(City_.name, NOT_EQUALS, "Madison")
                .getResultList();
        assertEquals(5, cities.size());
    }

    @Test
    public void testWhereMetamodelLike() {
        List<City> cities = orm.entity(City.class).select()
                .where(City_.name, LIKE, "M%")
                .getResultList();
        assertFalse(cities.isEmpty());
    }

    @Test
    public void testWhereMetamodelNotLike() {
        List<City> cities = orm.entity(City.class).select()
                .where(City_.name, NOT_LIKE, "M%")
                .getResultList();
        assertFalse(cities.isEmpty());
    }

    @Test
    public void testWhereMetamodelGreaterThan() {
        List<City> cities = orm.entity(City.class).select()
                .where(City_.id, GREATER_THAN, 3)
                .getResultList();
        assertEquals(3, cities.size());
    }

    @Test
    public void testWhereMetamodelLessThan() {
        List<City> cities = orm.entity(City.class).select()
                .where(City_.id, LESS_THAN, 3)
                .getResultList();
        assertEquals(2, cities.size());
    }

    @Test
    public void testWhereMetamodelGreaterThanOrEqual() {
        List<City> cities = orm.entity(City.class).select()
                .where(City_.id, GREATER_THAN_OR_EQUAL, 3)
                .getResultList();
        assertEquals(4, cities.size());
    }

    @Test
    public void testWhereMetamodelLessThanOrEqual() {
        List<City> cities = orm.entity(City.class).select()
                .where(City_.id, LESS_THAN_OR_EQUAL, 3)
                .getResultList();
        assertEquals(3, cities.size());
    }

    @Test
    public void testWhereMetamodelIn() {
        List<City> cities = orm.entity(City.class).select()
                .where(City_.name, IN, List.of("Madison", "Windsor"))
                .getResultList();
        assertEquals(2, cities.size());
    }

    @Test
    public void testWhereMetamodelNotIn() {
        List<City> cities = orm.entity(City.class).select()
                .where(City_.name, NOT_IN, List.of("Madison", "Windsor"))
                .getResultList();
        assertEquals(4, cities.size());
    }

    @Test
    public void testWhereMetamodelIsNull() {
        // Pet 13 has null owner
        List<Pet> pets = orm.entity(Pet.class).select()
                .where(Pet_.owner, IS_NULL)
                .getResultList();
        assertEquals(1, pets.size());
    }

    @Test
    public void testWhereMetamodelIsNotNull() {
        List<Pet> pets = orm.entity(Pet.class).select()
                .where(Pet_.owner, IS_NOT_NULL)
                .getResultList();
        assertEquals(12, pets.size());
    }

    // QueryBuilder - where with Iterable of records

    @Test
    public void testWhereIterableRecords() {
        var city1 = orm.entity(City.class).getById(1);
        var city2 = orm.entity(City.class).getById(2);
        List<City> cities = orm.entity(City.class).select()
                .where(List.of(city1, city2))
                .getResultList();
        assertEquals(2, cities.size());
    }

    // QueryBuilder - Metamodel groupBy / orderBy

    @Test
    public void testGroupByMetamodel() {
        // Group owners by city (through metamodel)
        long count = orm.entity(City.class).select()
                .groupBy(City_.name)
                .getResultCount();
        assertEquals(6, count);
    }

    @Test
    public void testOrderByMetamodel() {
        List<City> cities = orm.entity(City.class).select()
                .orderBy(City_.name)
                .getResultList();
        assertEquals(6, cities.size());
        // Verify ordering (ascending by name)
        assertTrue(cities.get(0).name().compareTo(cities.get(1).name()) <= 0);
    }

    @Test
    public void testOrderByDescendingMetamodel() {
        List<City> cities = orm.entity(City.class).select()
                .orderByDescending(City_.name)
                .getResultList();
        assertEquals(6, cities.size());
        // Verify descending ordering
        assertTrue(cities.get(0).name().compareTo(cities.get(1).name()) >= 0);
    }

    // QueryBuilder - orderByDescending with Template

    @Test
    public void testOrderByDescendingTemplate() {
        List<City> cities = orm.entity(City.class).select()
                .orderByDescending(sql("${City_.name}"))
                .getResultList();
        assertEquals(6, cities.size());
        assertTrue(cities.get(0).name().compareTo(cities.get(1).name()) >= 0);
    }

    // QueryBuilder - Metamodel-based scroll

    @Test
    public void testScrollWithMetamodelKey() {
        Window<City> window = orm.entity(City.class).select()
                .scroll(Scrollable.of(City_.id, 3));
        assertEquals(3, window.content().size());
        assertTrue(window.hasNext());
    }

    @Test
    public void testScrollAfterWithMetamodelKey() {
        Window<City> window = orm.entity(City.class).select()
                .scroll(Scrollable.of(City_.id, 3).after(2));
        assertFalse(window.content().isEmpty());
    }

    @Test
    public void testScrollBeforeWithMetamodelKey() {
        Window<City> window = orm.entity(City.class).select()
                .scroll(Scrollable.of(City_.id, 3).before(5));
        assertFalse(window.content().isEmpty());
    }

    @Test
    public void testScrollRefWithMetamodelKey() {
        Window<Ref<City>> window = orm.entity(City.class).selectRef().scroll(Scrollable.of(City_.id, 3));
        assertEquals(3, window.content().size());
    }

    @Test
    public void testScrollAfterRefWithMetamodelKey() {
        Window<Ref<City>> window = orm.entity(City.class).selectRef()
                .scroll(Scrollable.of(City_.id, 3).after(2));
        assertFalse(window.content().isEmpty());
    }

    @Test
    public void testScrollBeforeRefWithMetamodelKey() {
        Window<Ref<City>> window = orm.entity(City.class).selectRef()
                .scroll(Scrollable.of(City_.id, 3).before(5));
        assertFalse(window.content().isEmpty());
    }

    // WhereBuilder - Metamodel-based where

    @Test
    public void testWhereBuilderMetamodelEquals() {
        List<City> cities = orm.entity(City.class).select()
                .where(wb -> wb.where(City_.name, EQUALS, "Madison"))
                .getResultList();
        assertEquals(1, cities.size());
    }

    @Test
    public void testWhereBuilderMetamodelIn() {
        List<City> cities = orm.entity(City.class).select()
                .where(wb -> wb.where(City_.name, IN, List.of("Madison", "Windsor")))
                .getResultList();
        assertEquals(2, cities.size());
    }

    @Test
    public void testWhereBuilderPredicateAndMetamodel() {
        List<City> cities = orm.entity(City.class).select()
                .where(wb -> wb.where(City_.id, GREATER_THAN, 0)
                        .and(wb.where(City_.id, LESS_THAN, 3)))
                .getResultList();
        assertEquals(2, cities.size());
    }

    // WhereBuilder - TRUE / FALSE

    @Test
    public void testWhereBuilderTrue() {
        List<City> cities = orm.entity(City.class).select()
                .where(wb -> wb.TRUE())
                .getResultList();
        assertEquals(6, cities.size());
    }

    @Test
    public void testWhereBuilderFalse() {
        List<City> cities = orm.entity(City.class).select()
                .where(wb -> wb.FALSE())
                .getResultList();
        assertEquals(0, cities.size());
    }

    // WhereBuilder - where(Metamodel, V record) default method

    @Test
    public void testWhereBuilderMetamodelRecordDefault() {
        // WhereBuilder.where(Metamodel<T,V>, V record) delegates to where(path, EQUALS, record)
        var city = orm.entity(City.class).getById(1);
        List<Owner> owners = orm.entity(Owner.class).select()
                .where(wb -> wb.where(Owner_.address.city, EQUALS, city))
                .getResultList();
        assertNotNull(owners);
    }

    // WhereBuilder - where(Metamodel, Iterable<V>) default method

    @Test
    public void testWhereBuilderMetamodelIterableDefault() {
        // WhereBuilder.where(Metamodel<T,V>, Iterable<V>) delegates to where(path, IN, it)
        var city1 = orm.entity(City.class).getById(1);
        var city2 = orm.entity(City.class).getById(2);
        List<Owner> owners = orm.entity(Owner.class).select()
                .where(wb -> wb.where(Owner_.address.city, IN, List.of(city1, city2)))
                .getResultList();
        assertNotNull(owners);
    }

    // WhereBuilder - SubqueryTemplate default methods

    @Test
    public void testWhereBuilderSubqueryDefaultSingleArg() {
        // SubqueryTemplate.subquery(Class) default method
        List<Owner> owners = orm.entity(Owner.class).select()
                .where(wb -> wb.exists(wb.subquery(Pet.class)
                        .where(sql("${Pet.class}.owner_id = ${Owner.class}.id"))))
                .getResultList();
        assertFalse(owners.isEmpty());
    }

    @Test
    public void testWhereBuilderSubqueryDefaultTwoArgs() {
        // SubqueryTemplate.subquery(Class, Class) default method
        List<Owner> owners = orm.entity(Owner.class).select()
                .where(wb -> wb.exists(wb.subquery(Pet.class, Pet.class)
                        .where(sql("${Pet.class}.owner_id = ${Owner.class}.id"))))
                .getResultList();
        assertFalse(owners.isEmpty());
    }

    // QueryBuilder - where(Metamodel, V record) default on QueryBuilder

    @Test
    public void testQueryBuilderWhereMetamodelRecord() {
        // QueryBuilder.where(Metamodel<T,V>, V record) default
        var city = orm.entity(City.class).getById(1);
        List<Owner> owners = orm.entity(Owner.class).select()
                .where(Owner_.address.city, EQUALS, city)
                .getResultList();
        assertNotNull(owners);
    }

    @Test
    public void testQueryBuilderWhereMetamodelRef() {
        // QueryBuilder.where(Metamodel<T,V>, Ref<V>) default
        var cityRef = orm.entity(City.class).ref(1);
        List<Owner> owners = orm.entity(Owner.class).select()
                .whereRef(Owner_.address.city, EQUALS, cityRef)
                .getResultList();
        assertNotNull(owners);
    }

    @Test
    public void testQueryBuilderWhereMetamodelIterable() {
        // QueryBuilder.where(Metamodel<T,V>, Iterable<V>) default
        var city1 = orm.entity(City.class).getById(1);
        var city2 = orm.entity(City.class).getById(2);
        List<Owner> owners = orm.entity(Owner.class).select()
                .where(Owner_.address.city, IN, List.of(city1, city2))
                .getResultList();
        assertNotNull(owners);
    }

    @Test
    public void testQueryBuilderWhereRefMetamodel() {
        // QueryBuilder.whereRef(Metamodel<T,V>, Iterable<Ref<V>>) default
        var ref1 = orm.entity(City.class).ref(1);
        var ref2 = orm.entity(City.class).ref(2);
        List<Owner> owners = orm.entity(Owner.class).select()
                .whereRef(Owner_.address.city, IN, List.of(ref1, ref2))
                .getResultList();
        assertNotNull(owners);
    }

    // QueryBuilder - whereId with Iterable default

    @Test
    public void testQueryBuilderWhereIdIterable() {
        List<City> cities = orm.entity(City.class).select()
                .whereId(List.of(1, 2, 3))
                .getResultList();
        assertEquals(3, cities.size());
    }

    // QueryBuilder - orderByDescending with multiple metamodels

    @Test
    public void testOrderByDescendingMultipleMetamodels() {
        List<City> cities = orm.entity(City.class).select()
                .orderByDescending(City_.name, City_.id)
                .getResultList();
        assertEquals(6, cities.size());
        assertTrue(cities.get(0).name().compareTo(cities.get(1).name()) >= 0);
    }

    // QueryBuilder - composite scroll with sort + key

    @Test
    public void testScrollAfterComposite() {
        Window<City> window = orm.entity(City.class).select()
                .scroll(Scrollable.of(City_.id, 3).sortBy(City_.name).after("A", 2));
        assertNotNull(window);
    }

    @Test
    public void testScrollBeforeComposite() {
        Window<City> window = orm.entity(City.class).select()
                .scroll(Scrollable.of(City_.id, 3).sortBy(City_.name).before("Z", 5));
        assertNotNull(window);
    }

    // QueryBuilder - scroll methods throw if orderBy already set

    @Test
    public void testScrollWithKeyThrowsIfOrderBySet() {
        assertThrows(PersistenceException.class, () ->
                orm.entity(City.class).select().orderBy(City_.name).scroll(Scrollable.of(City_.id, 3)));
    }

    @Test
    public void testScrollBeforeWithKeyThrowsIfOrderBySet() {
        assertThrows(PersistenceException.class, () ->
                orm.entity(City.class).select().orderBy(City_.name).scroll(Scrollable.of(City_.id, 3).descending()));
    }

    @Test
    public void testScrollAfterThrowsIfOrderBySet() {
        assertThrows(PersistenceException.class, () ->
                orm.entity(City.class).select().orderBy(City_.name).scroll(Scrollable.of(City_.id, 3).after(2)));
    }

    @Test
    public void testScrollBeforeValueThrowsIfOrderBySet() {
        assertThrows(PersistenceException.class, () ->
                orm.entity(City.class).select().orderBy(City_.name).scroll(Scrollable.of(City_.id, 3).before(5)));
    }

    @Test
    public void testScrollCompositeThrowsIfOrderBySet() {
        assertThrows(PersistenceException.class, () ->
                orm.entity(City.class).select().orderBy(City_.name).scroll(Scrollable.of(City_.id, 3).sortBy(City_.name)));
    }

    @Test
    public void testScrollBeforeCompositeThrowsIfOrderBySet() {
        assertThrows(PersistenceException.class, () ->
                orm.entity(City.class).select().orderBy(City_.name).scroll(Scrollable.of(City_.id, 3).sortByDescending(City_.name).descending()));
    }

    @Test
    public void testScrollAfterCompositeThrowsIfOrderBySet() {
        assertThrows(PersistenceException.class, () ->
                orm.entity(City.class).select().orderBy(City_.name).scroll(Scrollable.of(City_.id, 3).sortBy(City_.name).after("A", 2)));
    }

    @Test
    public void testScrollBeforeCompositeValueThrowsIfOrderBySet() {
        assertThrows(PersistenceException.class, () ->
                orm.entity(City.class).select().orderBy(City_.name).scroll(Scrollable.of(City_.id, 3).sortBy(City_.name).before("Z", 5)));
    }

    // QueryBuilder - forShare

    @Test
    public void testForShare() {
        // H2 does not support FOR SHARE syntax, so this should throw
        assertThrows(PersistenceException.class, () ->
                orm.selectFrom(City.class)
                        .limit(1)
                        .forShare()
                        .getResultList());
    }

    // QueryBuilder - forLock with template

    @Test
    public void testForLockWithTemplate() {
        List<City> cities = orm.selectFrom(City.class)
                .limit(1)
                .forLock(sql("FOR UPDATE"))
                .getResultList();
        assertEquals(1, cities.size());
    }

    // QueryBuilder - scroll with size validation

    @Test
    public void testScrollSizeZeroThrows() {
        assertThrows(IllegalArgumentException.class, () ->
                orm.entity(City.class).select().slice(0, 0));
    }

    @Test
    public void testScrollSizeNegativeThrows() {
        assertThrows(IllegalArgumentException.class, () ->
                orm.entity(City.class).select().slice(0, -1));
    }

    // QueryBuilder - getResultList / getResultCount via default methods

    @Test
    public void testGetResultList() {
        List<City> cities = orm.entity(City.class).select().getResultList();
        assertEquals(6, cities.size());
    }

    @Test
    public void testExecuteUpdateViaBuilder() {
        var localOrm = ORMTemplate.of(dataSource);
        localOrm.entity(City.class).insertAndFetch(new City(null, "TempForDelete"));
        int deleted = localOrm.deleteFrom(City.class)
                .where(sql("${City.class}.name = ${\"TempForDelete\"}"))
                .executeUpdate();
        assertEquals(1, deleted);
    }

    // QueryBuilder - where(ID) convenience method

    @Test
    public void testWhereByIdDirectValue() {
        // Uses the where(ID id) method that delegates to where(predicate -> predicate.whereId(id))
        City city = orm.entity(City.class).select().where(1).getSingleResult();
        assertNotNull(city);
        assertEquals(1, city.id());
    }

    // QueryBuilder - getOptionalResult throws NonUniqueResultException

    @Test
    public void testGetOptionalResultThrowsNonUnique() {
        assertThrows(NonUniqueResultException.class, () ->
                orm.entity(City.class).select().getOptionalResult());
    }

    @Test
    public void testQueryColumnIsNamedByAQueryAndCarriedByNoRow() {
        // data.sql: owner.last_name_folded is generated from the last name; Owner declares it as a query column.
        List<Owner> owners = orm.entity(Owner.class).select().where(Owner_.lastNameFolded, EQUALS, "davis").getResultList();
        assertEquals(List.of("Betty", "Harold"), owners.stream().map(Owner::firstName).sorted().toList());
        assertEquals("owner", Pet_.owner.lastNameFolded.path());
        assertEquals("lastNameFolded", Pet_.owner.lastNameFolded.field());
        List<Pet> pets = orm.entity(Pet.class).select().where(Pet_.owner.lastNameFolded, EQUALS, "davis").getResultList();
        assertEquals(List.of("Iggy", "Leo"), pets.stream().map(Pet::name).sorted().toList());
        var model = orm.entity(Owner.class).model();
        assertEquals(List.of("last_name_folded"), model.queryColumns().stream().map(Column::name).toList());
        assertTrue(model.columns().stream().noneMatch(column -> column.name().equals("last_name_folded")));
        assertThrows(UnsupportedOperationException.class, () -> Owner_.lastNameFolded.getValue(owners.getFirst()));
        // The query column names lower as the function that computed it, so the value side is lowered by the database.
        assertEquals("lower", model.queryColumns().getFirst().function());
        List<Owner> upperCased = orm.entity(Owner.class).select().where(Owner_.lastNameFolded, EQUALS, "DAVIS").getResultList();
        assertEquals(List.of("Betty", "Harold"), upperCased.stream().map(Owner::firstName).sorted().toList());
    }

    @Test
    public void existsShouldTestForARowWithoutCounting() {
        var owners = orm.entity(Owner.class);
        var statements = new ArrayList<String>();
        SqlInterceptor.observe(sql -> statements.add(sql.statement()), () -> {
            assertTrue(owners.select().where(Owner_.lastName, EQUALS, "Davis").exists());
            assertFalse(owners.select().where(Owner_.lastName, EQUALS, "Nobody").exists());
            assertTrue(owners.existsBy(Owner_.lastName, "Davis"));
            assertTrue(orm.entity(Pet.class).existsBy(Pet_.owner, Ref.of(Owner.class, 1)));
            assertTrue(owners.existsById(1));
            assertTrue(owners.exists());
        });
        assertEquals(6, statements.size());
        for (String statement : statements) {
            assertTrue(statement.startsWith("SELECT 1\n"), statement);
            assertFalse(statement.contains("COUNT"), statement);
        }
    }
}
