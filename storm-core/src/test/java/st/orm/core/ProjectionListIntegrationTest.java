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

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.joining;
import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.transaction.annotation.Isolation.REPEATABLE_READ;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IN;
import static st.orm.UpdateMode.ENTITY;
import static st.orm.core.template.SqlInterceptor.observe;
import static st.orm.core.template.TemplateString.raw;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.transaction.annotation.Transactional;
import st.orm.Data;
import st.orm.DbTable;
import st.orm.DynamicUpdate;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Metamodel;
import st.orm.NoResultException;
import st.orm.NonUniqueResultException;
import st.orm.PK;
import st.orm.Pageable;
import st.orm.PersistenceException;
import st.orm.Projected;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.ProjectionQuery;
import st.orm.Ref;
import st.orm.Scrollable;
import st.orm.SqlFunction;
import st.orm.core.model.Address;
import st.orm.core.model.City;
import st.orm.core.model.Owner;
import st.orm.core.model.Pet;
import st.orm.core.model.PetPair;
import st.orm.core.model.PetType;
import st.orm.core.model.Pet_;
import st.orm.core.model.Specialty;
import st.orm.core.model.Vet;
import st.orm.core.model.VetSpecialty;
import st.orm.core.model.VetSpecialtyPK;
import st.orm.core.model.Visit;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.QueryBuilder;

@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class ProjectionListIntegrationTest {

    @ProjectionOf(Visit.class)
    public record VisitView(@PK Integer id, LocalDate visitDate) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    public record PetView(@PK Integer id, String name, @FK PetType type, List<VisitView> visits)
            implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerView(@PK Integer id, String firstName, List<PetView> pets) implements Projection<Integer> {}

    /** The owners of {@link OwnerView}, with the pets joined to them and the visits to the pets. */
    @ProjectionOf(Owner.class)
    public record OwnerJoined(@PK Integer id, String firstName, @Projected(through = Pet.class, joined = true) List<PetJoined> pets)
            implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    public record PetJoined(@PK Integer id, String name, @FK PetType type, @Projected(through = Visit.class, joined = true) List<VisitView> visits)
            implements Projection<Integer> {}

    /** An element that leaves out its own key. */
    @ProjectionOf(Pet.class)
    public record PetName(String name) implements Projection<Integer> {}

    /** An element that refers to its parent without reading it. */
    @ProjectionOf(Pet.class)
    public record PetWithOwnerRef(@PK Integer id, @Nullable @FK Ref<Owner> owner) implements Projection<Integer> {}

    /** Two lists of the same table beside each other, and a joined component. */
    @ProjectionOf(Owner.class)
    public record OwnerSiblings(@PK Integer id, List<PetName> names, Address address, List<PetWithOwnerRef> refs)
            implements Projection<Integer> {}

    /** The foreign key of the elements is part of an inline record. */
    @ProjectionOf(Owner.class)
    public record OwnerName(@PK Integer id, String firstName) implements Projection<Integer> {}

    @ProjectionOf(City.class)
    public record CityView(@PK Integer id, String name, @Projected(through = Owner.class, joined = true) List<OwnerName> owners) implements Projection<Integer> {}

    /** An element with a compound key. */
    @ProjectionOf(VetSpecialty.class)
    public record SpecialtyLink(@PK VetSpecialtyPK id) implements Projection<VetSpecialtyPK> {}

    @ProjectionOf(Vet.class)
    public record VetView(@PK Integer id, String lastName, List<SpecialtyLink> specialties)
            implements Projection<Integer> {}

    /** A constructor that takes its own copy of the list, which has to be complete by then. */
    @ProjectionOf(Owner.class)
    public record OwnerWithCount(@PK Integer id, List<PetName> pets) implements Projection<Integer> {
        public OwnerWithCount {
            pets = pets.stream().map(pet -> new PetName(pet.name().toUpperCase())).toList();
        }
    }

    @Autowired
    private DataSource dataSource;

    private ORMTemplate orm;
    private final List<String> statements = new ArrayList<>();

    @BeforeEach
    void setUp() {
        orm = ORMTemplate.of(dataSource);
    }

    /** How owners are read together with their pets and the visits of those. */
    private enum Strategy {
        /** The owners, the pets and the visits each have a statement. */
        BATCHED(3),
        /** One statement reads the joined lists. */
        JOINED(1),
        /** A query whose rows cannot be joined is a statement of its own, and the visits are joined to the pets. */
        SPLIT(2);

        private final int statements;

        Strategy(int statements) {
            this.statements = statements;
        }
    }

    /** A query of owners, for the projection a strategy reads. */
    private record Owners(QueryBuilder<Projection<Integer>, Projection<Integer>, Integer> select,
                          Metamodel<Projection<Integer>, Integer> id,
                          Metamodel<Projection<Integer>, String> firstName) {}

    @SuppressWarnings({"unchecked", "rawtypes"})
    private Owners owners(Strategy strategy) {
        Class type = strategy == Strategy.BATCHED ? OwnerView.class : OwnerJoined.class;
        QueryBuilder select = orm.projection(type).select();
        return new Owners(strategy == Strategy.SPLIT ? select.distinct() : select, Metamodel.of(type, "id"),
                Metamodel.of(type, "firstName"));
    }

    private static OwnerView view(Projection<Integer> owner) {
        return owner instanceof OwnerJoined joined
                ? new OwnerView(joined.id(), joined.firstName(), joined.pets().stream()
                        .map(pet -> new PetView(pet.id(), pet.name(), pet.type(), pet.visits())).toList())
                : (OwnerView) owner;
    }

    private static List<OwnerView> views(List<Projection<Integer>> owners) {
        return owners.stream().map(ProjectionListIntegrationTest::view).toList();
    }

    private static List<?> pets(Projection<Integer> owner) {
        return owner instanceof OwnerJoined joined ? joined.pets() : ((OwnerView) owner).pets();
    }

    private <T> T capture(Supplier<T> supplier) {
        statements.clear();
        return observe(sql -> statements.add(sql.statement()), supplier);
    }

    private Integer insertOwner(String name) {
        var city = orm.entity(City.class).getById(1);
        return orm.entity(Owner.class).insertAndFetchId(new Owner(0, name, "Test", new Address("Street", city), null, 0));
    }

    private Integer insertPet(String name, Integer owner) {
        return orm.entity(Pet.class).insertAndFetchId(new Pet(0, name, LocalDate.of(2024, 1, 1),
                Ref.of(PetType.class, 1), orm.entity(Owner.class).getById(owner)));
    }

    private Integer insertVisit(LocalDate date, Integer pet) {
        return orm.entity(Visit.class).insertAndFetchId(new Visit(date, "test", orm.entity(Pet.class).getById(pet)));
    }

    @ParameterizedTest
    @EnumSource
    void pageOfParentsHoldsCompleteLists(Strategy strategy) {
        var a = insertOwner("A");
        var b = insertOwner("B");
        var c = insertOwner("C");
        var first = insertPet("First", a);
        var second = insertPet("Second", a);
        insertPet("Other", c);
        var visit1 = insertVisit(LocalDate.of(2024, 2, 1), first);
        var visit2 = insertVisit(LocalDate.of(2024, 1, 1), first);
        var dog = orm.entity(PetType.class).getById(1);

        var owners = owners(strategy);
        var page = capture(() -> owners.select().where(raw("\0 >= \0", owners.id(), a))
                .page(Pageable.ofSize(2).sortBy(owners.id())));

        assertEquals(List.of(
                new OwnerView(a, "A", List.of(
                        new PetView(first, "First", dog, List.of(
                                new VisitView(visit1, LocalDate.of(2024, 2, 1)),
                                new VisitView(visit2, LocalDate.of(2024, 1, 1)))),
                        new PetView(second, "Second", dog, List.of()))),
                new OwnerView(b, "B", List.of())), views(page.content()));
        assertEquals(3, page.totalCount());
        // A full page is followed by its count.
        assertEquals(strategy.statements + 1, statements.size(), statements::toString);
        assertThrows(UnsupportedOperationException.class, () -> pets(page.content().get(0)).clear());
        assertThrows(UnsupportedOperationException.class, () -> pets(page.content().get(1)).add(null));
    }

    @ParameterizedTest
    @EnumSource
    void numberOfStatementsFollowsFromTheShape(Strategy strategy) {
        var owners = owners(strategy);
        var two = capture(() -> owners.select().limit(2).orderBy(owners.id()).getResultList());
        assertEquals(List.of(1, 2), views(two).stream().map(OwnerView::id).toList());
        assertEquals(strategy.statements, statements.size(), statements::toString);
        var all = capture(() -> owners.select().getResultList());
        assertTrue(all.size() >= 10);
        assertEquals(strategy.statements, statements.size(), statements::toString);
    }

    @Test
    void joinedStatementPagesTheParentsBeforeItJoinsTheLists() {
        capture(() -> orm.projection(OwnerJoined.class).select().limit(2)
                .orderByDescending(ProjectionListIntegrationTest_.OwnerJoined_.firstName).getResultList());
        assertEquals("""
                SELECT r.c1, r.c2, l1.c1, l1.c2, l1.c3, l1.c4, l2.c1, l2.c2
                FROM (
                  SELECT oj.id AS c1, oj.first_name AS c2, oj.id AS k1, oj.first_name AS k2
                  FROM owner oj
                  ORDER BY oj.first_name DESC
                  LIMIT 2
                ) r
                LEFT JOIN (
                  SELECT pj.id AS c1, pj.name AS c2, pj.type_id AS c3, pt.name AS c4, pj.owner_id AS k1, pj.id AS k2
                  FROM pet pj
                  INNER JOIN pet_type pt ON pj.type_id = pt.id
                ) l1 ON l1.k1 = r.k1
                LEFT JOIN (
                  SELECT vv.id AS c1, vv.visit_date AS c2, vv.pet_id AS k1, vv.id AS k2
                  FROM visit vv
                ) l2 ON l2.k1 = l1.k2
                ORDER BY r.k2 DESC, r.k1, l1.k2, l2.k2""", statements.getFirst());
    }

    @Test
    void readsOfTheRepositoryJoinTheLists() {
        var repository = orm.projection(OwnerJoined.class);
        for (var read : List.<Supplier<?>>of(repository::findAll, () -> repository.findById(1), () -> repository.getById(1),
                () -> repository.findAllById(List.of(1, 2)), () -> repository.slice(0, 2),
                () -> repository.scroll(Scrollable.of(ProjectionListIntegrationTest_.OwnerJoined_.id, 2)))) {
            capture(read);
            assertEquals(1, statements.size(), statements::toString);
        }
    }

    @Test
    void strategiesReturnEqualValues() {
        var repository = orm.projection(OwnerView.class);
        var name = ProjectionListIntegrationTest_.OwnerView_.firstName;
        var all = repository.select().orderBy(name).getResultList();
        var some = repository.select().orderByDescending(name).offset(2).limit(5).getResultList();
        for (var strategy : Strategy.values()) {
            var owners = owners(strategy);
            assertEquals(all, views(owners.select().orderBy(owners.firstName()).getResultList()));
            assertEquals(some, views(owners.select().orderByDescending(owners.firstName()).offset(2).limit(5).getResultList()));
        }
        // A template the caller writes is run as it is, and its lists are read after it.
        assertEquals(all,
                orm.query(raw("SELECT \0 FROM \0 ORDER BY \0", OwnerView.class, OwnerView.class, name))
                        .getResultList(OwnerView.class));
    }

    /** Orders of the parents that are columns, with the owners each puts first. */
    @Test
    void parentsAreOrderedByAnyColumn() {
        var city = ProjectionListIntegrationTest_.OwnerWithAddress_.address.city.name;
        var name = ProjectionListIntegrationTest_.OwnerWithAddress_.firstName;
        var id = ProjectionListIntegrationTest_.OwnerWithAddress_.id;
        var lower = SqlFunction.<String>of("lower").apply(name);
        var owners = orm.projection(OwnerWithAddress.class);
        for (var order : List.<UnaryOperator<QueryBuilder<OwnerWithAddress, OwnerWithAddress, Integer>>>of(
                query -> query.orderBy(id),
                query -> query.orderByDescending(id),
                query -> query.orderBy(city, id),
                query -> query.orderByDescending(city).orderBy(id),
                query -> query.orderBy(lower),
                query -> query.orderByDescending(lower, id))) {
            var expected = order.apply(owners.select().distinct()).getResultList();
            assertEquals(expected, capture(() -> order.apply(owners.select()).getResultList()));
            assertEquals(1, statements.size(), statements::toString);
            assertEquals(expected.subList(1, 5), order.apply(owners.select()).offset(1).limit(4).getResultList());
        }
        // Parents the order leaves equal keep their own lists.
        assertEquals(owners.findAll().size(), owners.select().orderBy(city).getResultList().size());
    }

    @ProjectionOf(Owner.class)
    public record OwnerWithAddress(@PK Integer id, String firstName, Address address,
                                   @Projected(through = Pet.class, joined = true) List<PetWithOwnerRef> pets) implements Projection<Integer> {}

    @Test
    void parentsOrderedByAnExpressionHaveTheirListsReadApart() {
        var name = ProjectionListIntegrationTest_.CityView_.name;
        var id = ProjectionListIntegrationTest_.CityView_.id;
        var cities = orm.projection(CityView.class);
        var ordered = capture(() -> cities.select().orderBy(raw("LOWER(\0) DESC", name)).getResultList());
        assertEquals(2, statements.size(), statements::toString);
        assertEquals("Windsor", ordered.getFirst().name());
        var first = capture(() -> cities.select().orderFirst(it -> it.where(name, EQUALS, "Monona"))
                .orderBy(id).limit(2).getResultList());
        assertEquals(2, statements.size(), statements::toString);
        assertEquals(List.of(5, 1), first.stream().map(CityView::id).toList());
        assertEquals(List.of(6, 7), first.getFirst().owners().stream().map(OwnerName::id).toList());
        var window = cities.select().orderFirst(it -> it.where(name, EQUALS, "Monona")).scroll(Scrollable.of(id, 2));
        assertEquals(List.of(5, 1), window.content().stream().map(CityView::id).toList());
        assertEquals(List.of(2, 3), cities.select().orderFirst(it -> it.where(name, EQUALS, "Monona"))
                .scroll(window.next()).content().stream().map(CityView::id).toList());
    }

    @ParameterizedTest
    @EnumSource
    void listWithoutParentsRunsNoStatement(Strategy strategy) {
        var owner = insertOwner("Alone");
        assertEquals(new OwnerView(owner, "Alone", List.of()),
                view(capture(() -> owners(strategy).select().where(owner).getSingleResult())));
        assertEquals(Math.min(strategy.statements, 2), statements.size(), statements::toString);
    }

    /** Only the outer list is joined, or only the inner one, or one of two lists beside each other. */
    @ProjectionOf(Owner.class)
    public record OwnerWithJoinedPets(@PK Integer id, @Projected(through = Pet.class, joined = true) List<PetView> pets) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerWithJoinedVisits(@PK Integer id, List<PetJoined> pets) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerWithJoinedSibling(@PK Integer id, List<PetName> names, @Projected(through = Pet.class, joined = true) List<PetView> pets)
            implements Projection<Integer> {}

    @Test
    void eachListDecidesForItself() {
        assertStatements(OwnerView.class, OwnerView::pets, "owner", "pet", "visit");
        assertStatements(OwnerWithJoinedPets.class, OwnerWithJoinedPets::pets, "owner pet", "visit");
        assertStatements(OwnerWithJoinedVisits.class, owner -> view(new OwnerJoined(owner.id(), "", owner.pets())).pets(),
                "owner", "pet visit");
        assertStatements(OwnerWithJoinedSibling.class, OwnerWithJoinedSibling::pets, "owner pet", "pet", "visit");
        assertEquals(List.of("Samantha", "Max"), orm.projection(OwnerWithJoinedSibling.class).getById(6).names().stream()
                .map(PetName::name).toList());
    }

    /** Asserts which tables each statement reads the lists of, and that the pets are the same either way. */
    private <T extends Projection<Integer>> void assertStatements(Class<T> type, Function<T, List<PetView>> pets,
                                                                  String... tables) {
        var expected = orm.projection(OwnerView.class).select().orderBy(ProjectionListIntegrationTest_.OwnerView_.id)
                .getResultList().stream().map(OwnerView::pets).toList();
        assertEquals(expected, capture(() -> orm.projection(type).select().orderBy(Metamodel.of(type, "id"))
                .getResultList()).stream().map(pets).toList());
        assertEquals(List.of(tables), statements.stream()
                .map(statement -> Stream.of("owner", "pet", "visit")
                        .filter(table -> statement.contains("FROM " + table + " ")).collect(joining(" ")))
                .toList(), statements::toString);
    }

    @Test
    void siblingListsAreReadApart() {
        var owner = insertOwner("Siblings");
        var ids = List.of(insertPet("One", owner), insertPet("Two", owner), insertPet("Three", owner));
        var result = capture(() -> orm.projection(OwnerSiblings.class).getById(owner));
        assertEquals(3, statements.size(), statements::toString);
        assertEquals(List.of(new PetName("One"), new PetName("Two"), new PetName("Three")), result.names());
        assertEquals(ids, result.refs().stream().map(PetWithOwnerRef::id).toList());
        assertEquals(List.of(owner), result.refs().stream().map(pet -> pet.owner().id()).distinct().toList());
        assertEquals("Sun Paririe", result.address().city().name());
    }

    /** Projections that implement {@link Data} alone, whose innermost elements need no key either. */
    @ProjectionOf(Visit.class)
    public record VisitDate(LocalDate visitDate) implements Data {}

    @ProjectionOf(Pet.class)
    public record PetData(@PK Integer id, String name, @FK PetType type, List<VisitDate> visits) implements Data {}

    @ProjectionOf(Owner.class)
    public record OwnerData(@PK Integer id, String firstName, List<PetData> pets) implements Data {}

    @ProjectionOf(Pet.class)
    public record PetDataJoined(@PK Integer id, String name, @FK PetType type, @Projected(through = Visit.class, joined = true) List<VisitDate> visits)
            implements Data {}

    @ProjectionOf(Owner.class)
    public record OwnerDataJoined(@PK Integer id, String firstName, @Projected(through = Pet.class, joined = true) List<PetDataJoined> pets) implements Data {}

    /** A foreign key refers to such a projection as it does to any other. */
    @ProjectionOf(Owner.class)
    public record OwnerFirstName(@PK Integer id, String firstName) implements Data {}

    @ProjectionOf(Pet.class)
    public record PetWithFirstName(String name, @Nullable @FK OwnerFirstName owner) implements Data {}

    @Test
    void dataReadsTheListsOfAProjection() {
        var expected = orm.projection(OwnerView.class).select().orderBy(ProjectionListIntegrationTest_.OwnerView_.id)
                .getResultList().stream()
                .map(owner -> new OwnerData(owner.id(), owner.firstName(), owner.pets().stream()
                        .map(pet -> new PetData(pet.id(), pet.name(), pet.type(), pet.visits().stream()
                                .map(visit -> new VisitDate(visit.visitDate())).toList()))
                        .toList()))
                .toList();
        assertEquals(expected, capture(() -> orm.selectFrom(OwnerData.class)
                .orderBy(ProjectionListIntegrationTest_.OwnerData_.id).getResultList()));
        assertEquals(3, statements.size(), statements::toString);
        assertEquals(expected, capture(() -> orm.selectFrom(OwnerDataJoined.class)
                .orderBy(ProjectionListIntegrationTest_.OwnerDataJoined_.id).getResultList()).stream()
                .map(owner -> new OwnerData(owner.id(), owner.firstName(), owner.pets().stream()
                        .map(pet -> new PetData(pet.id(), pet.name(), pet.type(), pet.visits())).toList()))
                .toList());
        assertEquals(1, statements.size(), statements::toString);
        assertEquals(expected.subList(0, 3), orm.selectFrom(OwnerData.class)
                .page(Pageable.ofSize(3).sortBy(ProjectionListIntegrationTest_.OwnerData_.id)).content());
        assertEquals(List.of(), orm.validateSchema(List.of(OwnerData.class, PetData.class, VisitDate.class)));
    }

    @Test
    void dataIsTheTargetOfAForeignKey() {
        assertEquals(new PetWithFirstName("Leo", new OwnerFirstName(1, "Betty")), orm.selectFrom(PetWithFirstName.class)
                .where(ProjectionListIntegrationTest_.PetWithFirstName_.name, EQUALS, "Leo").getSingleResult());
    }

    @ProjectionOf(City.class)
    public record CityOwners(@PK Integer id, String name, List<OwnerName> owners) implements Projection<Integer> {}

    @Test
    void foreignKeyInInlineRecordConnectsTheList() {
        var cities = capture(() -> orm.projection(CityView.class).select()
                .orderBy(ProjectionListIntegrationTest_.CityView_.id).getResultList());
        assertEquals(1, statements.size(), statements::toString);
        assertEquals(cities.stream().map(CityView::owners).toList(), capture(() -> orm.projection(CityOwners.class).select()
                .orderBy(ProjectionListIntegrationTest_.CityOwners_.id).getResultList()).stream()
                .map(CityOwners::owners).toList());
        assertEquals(2, statements.size(), statements::toString);
        var madison = cities.get(1);
        assertEquals("Madison", madison.name());
        assertEquals(List.of(2, 5, 8, 9), madison.owners().stream().map(OwnerName::id).filter(id -> id <= 10).toList());
    }

    @Test
    void compoundKeyOrdersTheElements() {
        var vet = orm.projection(VetView.class).getById(3);
        assertEquals(List.of(new VetSpecialtyPK(3, 2), new VetSpecialtyPK(3, 3)),
                vet.specialties().stream().map(SpecialtyLink::id).toList());
        assertEquals(List.of(), orm.projection(VetView.class).getById(1).specialties());
        assertEquals(vet.specialties(), orm.projection(VetJoined.class).getById(3).specialties());
        assertEquals(List.of(), orm.projection(VetJoined.class).getById(1).specialties());
    }

    @ProjectionOf(Vet.class)
    public record VetJoined(@PK Integer id, @Projected(through = VetSpecialty.class, joined = true) List<SpecialtyLink> specialties) implements Projection<Integer> {}

    /** A key of another type than the one of its source, which the record reads as its own type. */
    @ProjectionOf(Owner.class)
    public record OwnerByNumber(@PK int id, @Projected(through = Pet.class, joined = true) List<PetByNumber> pets) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    public record PetByNumber(@PK int id, String name, @Projected(through = Visit.class, joined = true) List<VisitView> visits)
            implements Projection<Integer> {}

    @Test
    void keyOfAnotherTypeThanItsSourceKeepsTheRowsOfARecordTogether() {
        var expected = orm.projection(OwnerJoined.class).getById(6);
        var owner = orm.projection(OwnerByNumber.class).getById(6);
        assertEquals(6, owner.id());
        assertEquals(expected.pets().stream().map(PetJoined::id).toList(),
                owner.pets().stream().map(PetByNumber::id).toList());
        assertEquals(expected.pets().stream().map(PetJoined::visits).toList(),
                owner.pets().stream().map(PetByNumber::visits).toList());
    }

    @Test
    void constructorReceivesCompleteLists() {
        assertEquals(List.of(new PetName("ROSY"), new PetName("JEWEL")),
                orm.projection(OwnerWithCount.class).getById(3).pets());
        assertEquals(List.of(new PetName("ROSY"), new PetName("JEWEL")),
                orm.projection(OwnerJoinedWithCount.class).getById(3).pets());
    }

    @ProjectionOf(Owner.class)
    public record OwnerJoinedWithCount(@PK Integer id, @Projected(through = Pet.class, joined = true) List<PetName> pets) implements Projection<Integer> {
        public OwnerJoinedWithCount {
            pets = pets.stream().map(pet -> new PetName(pet.name().toUpperCase())).toList();
        }
    }

    @ParameterizedTest
    @EnumSource
    void repeatedParentHoldsItsListEveryTime(Strategy strategy) {
        // The join repeats an owner for each of its pets, as it does in a read without lists.
        var query = owners(strategy);
        var type = strategy == Strategy.BATCHED ? OwnerView.class : OwnerJoined.class;
        var owners = views(capture(() -> query.select()
                .innerJoin(Pet.class).on(raw("\0.owner_id = \0.id", Pet.class, type))
                .where(raw("\0 = \0", query.id(), 3))
                .getResultList()));
        // The key of an owner does not tell its rows apart here, so the lists are read apart, for each key once.
        assertEquals(strategy == Strategy.SPLIT ? 1 : 2, owners.size());
        assertEquals(strategy == Strategy.BATCHED ? 3 : 2, statements.size(), statements::toString);
        assertEquals(owners.getFirst(), owners.getLast());
        assertEquals(List.of("Rosy", "Jewel"), owners.get(0).pets().stream().map(PetView::name).toList());
    }

    @Test
    void parentsBeyondOneChunkAddOneStatementPerChunk() {
        int first = insertOwner("Chunk0");
        orm.entity(Owner.class).insert(IntStream.range(1, 1001)
                .mapToObj(i -> new Owner(0, "Chunk" + i, "Test",
                        new Address("Street", new City(1, "Sun Paririe")), null, 0)).toList());
        int last = orm.entity(Owner.class).select().getResultList().stream().mapToInt(Owner::id).max().orElseThrow();
        insertPet("InFirst", first);
        insertPet("InLast", last);
        var owners = capture(() -> orm.projection(OwnerWithCount.class).select()
                .where(raw("\0 >= \0", ProjectionListIntegrationTest_.OwnerWithCount_.id, first))
                .orderBy(ProjectionListIntegrationTest_.OwnerWithCount_.id)
                .getResultList());
        assertEquals(1001, owners.size());
        assertEquals(3, statements.size(), statements::toString);
        assertEquals(List.of(new PetName("INFIRST")), owners.getFirst().pets());
        assertEquals(List.of(new PetName("INLAST")), owners.getLast().pets());
        assertEquals(2, owners.stream().mapToInt(owner -> owner.pets().size()).sum());
    }

    @ParameterizedTest
    @EnumSource
    void sliceAndScrollLeaveOutTheExtraParent(Strategy strategy) {
        var owners = owners(strategy);
        var key = Metamodel.key(owners.id());
        var select = owners.select();
        var slice = capture(() -> select.slice(Pageable.ofSize(2).sortBy(key)));
        assertEquals(List.of(1, 2), views(slice.content()).stream().map(OwnerView::id).toList());
        assertTrue(slice.hasNext());
        assertFalse(slice.hasPrevious());
        assertReadsListsOfTwoParents(strategy);

        var window = capture(() -> select.scroll(Scrollable.of(key, 2)));
        assertEquals(slice.content(), window.content());
        assertTrue(window.hasNext());
        assertReadsListsOfTwoParents(strategy);

        var next = select.scroll(window.next());
        assertEquals(List.of(3, 4), views(next.content()).stream().map(OwnerView::id).toList());
        assertEquals(2, pets(next.content().getFirst()).size());
        assertEquals(slice.content(), select.scroll(next.previous()).content());
        assertFalse(select.slice(Pageable.ofSize(1000)).hasNext());
    }

    private void assertReadsListsOfTwoParents(Strategy strategy) {
        assertEquals(strategy.statements, statements.size(), statements::toString);
        if (strategy != Strategy.JOINED) {
            assertEquals(2, placeholders(statements.get(1)), statements.get(1));
        }
    }

    private static long placeholders(String statement) {
        return statement.chars().filter(character -> character == '?').count();
    }

    @Test
    void windowsAreComplete() {
        var windows = orm.projection(OwnerView.class).select().windows(4).limit(2).toList();
        assertEquals(List.of(1, 2, 3, 4, 5, 6, 7, 8),
                windows.stream().flatMap(window -> window.content().stream()).map(OwnerView::id).toList());
        assertEquals(List.of("Samantha", "Max"),
                windows.get(1).content().get(1).pets().stream().map(PetView::name).toList());
    }

    @Test
    void everyMaterializedReadIsComplete() {
        var repository = orm.projection(OwnerView.class);
        var expected = repository.getById(3);
        assertEquals(List.of("Rosy", "Jewel"), expected.pets().stream().map(PetView::name).toList());
        assertEquals(expected, repository.findById(3).orElseThrow());
        assertEquals(expected, repository.getByRef(repository.ref(3)));
        assertEquals(expected, repository.findByRef(repository.ref(3)).orElseThrow());
        assertEquals(expected, repository.ref(3).fetch());
        assertEquals(List.of(expected), repository.findAllById(List.of(3)));
        assertEquals(List.of(expected), repository.findAllByRef(List.of(repository.ref(3))));
        assertEquals(expected, repository.select().where(3).getSingleResult());
        assertEquals(expected, repository.select().where(3).getOptionalResult().orElseThrow());
        var query = raw("SELECT \0 FROM \0 WHERE \0 = \0", OwnerView.class, OwnerView.class,
                ProjectionListIntegrationTest_.OwnerView_.id, 3);
        assertEquals(List.of(expected), orm.query(query).getResultList(OwnerView.class));
        assertEquals(expected, orm.query(query).getSingleResult(OwnerView.class));
        assertEquals(expected, orm.query(query).getOptionalResult(OwnerView.class).orElseThrow());
        assertThrows(NonUniqueResultException.class, () -> repository.select().getSingleResult());
        assertThrows(NonUniqueResultException.class, () -> repository.select().getOptionalResult());
    }

    @Test
    void countsExistenceChecksAndRefsReadNoList() {
        var repository = orm.projection(OwnerView.class);
        assertTrue(capture(repository::count) >= 10);
        assertEquals(1, statements.size());
        assertTrue(capture(repository::exists));
        assertEquals(1, statements.size());
        assertTrue(capture(() -> repository.existsById(1)));
        assertEquals(1, statements.size());
        assertTrue(capture(() -> repository.selectRef().getResultList()).size() >= 10);
        assertEquals(1, statements.size());
        assertTrue(capture(() -> repository.select().forUpdate().getResultCount()) >= 10);
        assertEquals(1, statements.size());
        assertTrue(capture(() -> repository.select().forUpdate().exists()));
        assertEquals(1, statements.size());
    }

    @Test
    void streamIsRefusedBeforeAStatementRuns() {
        var select = orm.projection(OwnerView.class).select();
        var exception = capture(() -> assertThrows(PersistenceException.class, select::getResultStream));
        assertTrue(exception.getMessage().contains("OwnerView.pets is a list"), exception.getMessage());
        assertEquals(List.of(), statements);
        var query = orm.query(raw("SELECT \0 FROM \0", OwnerView.class, OwnerView.class));
        assertThrows(PersistenceException.class, () -> query.getResultStream(OwnerView.class));
    }

    @Test
    void listIsNoColumn() {
        var exception = assertThrows(PersistenceException.class, () -> Metamodel.of(OwnerView.class, "pets"));
        assertTrue(exception.getCause().getMessage().contains("OwnerView.pets is a list"), exception.getCause().getMessage());
        assertEquals(List.of("id", "first_name"), orm.model(OwnerView.class).columns().stream()
                .map(column -> column.name()).toList());
        assertEquals(List.of(), orm.projection(OwnerView.class).select()
                .where(ProjectionListIntegrationTest_.OwnerView_.id, IN, List.of(-1)).getResultList());
        assertEquals(1, orm.projection(OwnerView.class).select()
                .where(ProjectionListIntegrationTest_.OwnerView_.firstName, EQUALS, "Betty").getResultList().size());
    }

    /** A projection with a list beside a reference, which a query can resolve in its own statement. */
    @ProjectionOf(Pet.class)
    public record PetWithVisits(@PK Integer id, @Nullable @FK Ref<Owner> owner, @Projected(through = Visit.class, joined = true) List<VisitView> visits)
            implements Projection<Integer> {}

    @Test
    void queryThatLocksHintsOrResolvesReferencesReadsItsListsApart() {
        var owners = orm.projection(OwnerJoined.class);
        var expected = owners.getById(6);
        assertEquals(expected, capture(() -> owners.select().where(6).forUpdate().getSingleResult()));
        assertEquals(2, statements.size(), statements::toString);
        assertTrue(statements.getFirst().contains("FOR UPDATE"), statements.getFirst());
        assertEquals(expected, capture(() -> owners.select().where(6).hint("NO_MERGE(x)").getSingleResult()));
        assertEquals(2, statements.size(), statements::toString);

        var pet = capture(() -> orm.projection(PetWithVisits.class).select()
                .fetch(ProjectionListIntegrationTest_.PetWithVisits_.owner).where(7).getSingleResult());
        assertEquals(2, statements.size(), statements::toString);
        assertEquals("Jean", pet.owner().getOrNull().firstName());
        assertEquals(2, pet.visits().size());
    }

    @Test
    void queryThatGroupsReadsItsListsApart() {
        var id = ProjectionListIntegrationTest_.OwnerWithJoinedPets_.id;
        var owners = orm.projection(OwnerWithJoinedPets.class);
        var expected = owners.getById(6);
        assertEquals(List.of(expected), capture(() -> owners.select().where(6).groupBy(id).getResultList()));
        // The owners, the pets and the visits.
        assertEquals(3, statements.size(), statements::toString);
        assertEquals(List.of(expected), capture(() -> owners.select().groupBy(id).having(id, EQUALS, 6).getResultList()));
        assertEquals(3, statements.size(), statements::toString);
    }

    /** The other side of a many-to-many relationship, read through the join table. */
    @ProjectionOf(VetSpecialty.class)
    public record SpecialtyOfVet(@FK Specialty specialty) implements Data {}

    @ProjectionOf(Vet.class)
    public record VetWithSpecialties(@PK Integer id, List<SpecialtyOfVet> specialties) implements Projection<Integer> {}

    @ProjectionOf(Vet.class)
    public record VetJoinedWithSpecialties(@PK Integer id, @Projected(through = VetSpecialty.class, joined = true) List<SpecialtyOfVet> specialties)
            implements Projection<Integer> {}

    @Test
    void joinTableConnectsAManyToManyRelationship() {
        var vets = capture(() -> orm.projection(VetWithSpecialties.class).findAll());
        assertEquals(2, statements.size(), statements::toString);
        assertEquals(orm.entity(Vet.class).count(), vets.size());
        assertEquals(List.of("surgery", "dentistry"), vets.stream().filter(vet -> vet.id() == 3).findFirst().orElseThrow()
                .specialties().stream().map(link -> link.specialty().name()).toList());
        assertTrue(vets.stream().anyMatch(vet -> vet.specialties().isEmpty()));
        var joined = capture(() -> orm.projection(VetJoinedWithSpecialties.class).findAll());
        assertEquals(1, statements.size(), statements::toString);
        assertEquals(vets, joined.stream().map(vet -> new VetWithSpecialties(vet.id(), vet.specialties())).toList());
    }

    @Test
    void queryWithASelectListOfItsOwnReadsItsListsApart() {
        var id = ProjectionListIntegrationTest_.OwnerWithJoinedPets_.id;
        var expected = orm.projection(OwnerWithJoinedPets.class).getById(6);
        assertEquals(expected, capture(() -> orm
                .selectFrom(OwnerWithJoinedPets.class, OwnerWithJoinedPets.class, raw("\0.id", OwnerWithJoinedPets.class))
                .where(id, EQUALS, 6).getSingleResult()));
        // The owners, the pets and the visits.
        assertEquals(3, statements.size(), statements::toString);
        assertEquals(List.of(expected), capture(() -> orm
                .selectFrom(Pet.class, OwnerWithJoinedPets.class, raw("\0.owner_id", Pet.class))
                .where(raw("\0.id = \0", Pet.class, 7)).getResultList()));
        assertEquals(3, statements.size(), statements::toString);
    }

    @Test
    void queryOrderedByATemplateReadsItsListsApart() {
        var firstName = ProjectionListIntegrationTest_.OwnerJoined_.firstName;
        var owners = orm.projection(OwnerJoined.class);
        var expected = owners.select().orderBy(firstName).limit(3).getResultList();
        assertEquals(expected, capture(() -> owners.select().orderBy(raw("\0", firstName)).limit(3).getResultList()));
        assertEquals(2, statements.size(), statements::toString);
    }

    @ParameterizedTest
    @EnumSource
    void offsetWithoutALimitSkipsParents(Strategy strategy) {
        var owners = owners(strategy);
        var all = views(owners.select().orderBy(owners.id()).getResultList());
        assertEquals(all.subList(3, all.size()), views(capture(() -> owners.select().orderBy(owners.id()).offset(3)
                .getResultList())));
        assertEquals(strategy.statements, statements.size(), statements::toString);
    }

    @Test
    void readsByAUniqueKeyAreComplete() {
        var key = Metamodel.key(ProjectionListIntegrationTest_.OwnerView_.firstName);
        var expected = orm.projection(OwnerView.class).getById(6);
        assertEquals(expected, orm.projection(OwnerView.class).getBy(key, "Jean"));
        assertEquals(expected, orm.projection(OwnerView.class).findBy(key, "Jean").orElseThrow());
    }

    @Test
    void templateQueryReportsAMissingAndASecondResult() {
        var all = orm.query(raw("SELECT \0 FROM \0", OwnerView.class, OwnerView.class));
        assertThrows(NonUniqueResultException.class, () -> all.getSingleResult(OwnerView.class));
        var none = orm.query(raw("SELECT \0 FROM \0 WHERE \0 = \0", OwnerView.class, OwnerView.class,
                ProjectionListIntegrationTest_.OwnerView_.id, -1));
        assertTrue(none.getOptionalResult(OwnerView.class).isEmpty());
        assertThrows(NoResultException.class, () -> none.getSingleResult(OwnerView.class));
        var narrow = orm.query("SELECT id FROM owner");
        var exception = assertThrows(PersistenceException.class, () -> narrow.getResultList(OwnerView.class));
        assertTrue(exception.getMessage().contains("OwnerView takes 2 columns, but the result has 1."), exception.getMessage());
        var swapped = orm.query("SELECT first_name, id FROM owner");
        exception = assertThrows(PersistenceException.class, () -> swapped.getResultList(OwnerView.class));
        assertTrue(exception.getMessage().contains("Cannot read column 1 (FIRST_NAME) as Integer for OwnerView.id."),
                exception.getMessage());
    }

    /** A projection of an entity joins through the foreign keys that refer to the entity. */
    @Test
    void projectionJoinsThroughTheForeignKeysOfItsEntity() {
        var visits = orm.entity(Visit.class).select()
                .innerJoin(PetWithOwnerRef.class).on(Visit.class)
                .where(raw("\0.name = \0", PetWithOwnerRef.class, "Samantha"))
                .getResultList();
        assertEquals(List.of(1, 14), visits.stream().map(Visit::id).sorted().toList());
    }

    @ProjectionOf(Owner.class)
    public record OwnerWithEntities(@PK Integer id, String firstName, List<Pet> pets) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerWithJoinedEntities(@PK Integer id, String firstName, @Projected(through = Pet.class, joined = true) List<Pet> pets)
            implements Projection<Integer> {}

    /** An entity is read as any query reads it, with the relationships it declares. */
    @Test
    void listHoldsEntities() {
        insertOwner("Without");
        var petsByOwner = orm.entity(Pet.class).select().orderBy(Pet_.id).getResultList().stream()
                .filter(pet -> pet.owner() != null)
                .collect(groupingBy(pet -> pet.owner().id()));
        var owners = capture(() -> orm.projection(OwnerWithEntities.class).findAll());
        assertEquals(2, statements.size(), statements.toString());
        assertEquals(orm.entity(Owner.class).count(), owners.size());
        for (var owner : owners) {
            assertEquals(petsByOwner.getOrDefault(owner.id(), List.of()), owner.pets(), owner.firstName());
        }
        var joined = capture(() -> orm.projection(OwnerWithJoinedEntities.class).findAll());
        assertEquals(1, statements.size(), statements.toString());
        assertEquals(owners, joined.stream()
                .map(owner -> new OwnerWithEntities(owner.id(), owner.firstName(), owner.pets())).toList());
    }

    @Test
    void entityOfAListIsUpdatedAsAnyOther() {
        var pet = orm.projection(OwnerWithEntities.class).getById(6).pets().getFirst();
        var renamed = new Pet(pet.id(), "Renamed", pet.birthDate(), pet.type(), pet.owner());
        orm.entity(Pet.class).update(renamed);
        assertEquals(renamed, orm.projection(OwnerWithEntities.class).getById(6).pets().getFirst());
    }

    /** The pets of owner 6, read by a statement of their own and joined to the owner. */
    private List<Supplier<List<Pet>>> petsOfTheOwner() {
        return List.of(() -> orm.projection(OwnerWithEntities.class).getById(6).pets(),
                () -> orm.projection(OwnerWithJoinedEntities.class).getById(6).pets());
    }

    /** An entity that is compared with the row it was read from, and refers to its owner without reading it. */
    @DynamicUpdate(ENTITY)
    @DbTable("pet")
    public record TrackedPet(@PK Integer id, String name, @Nullable @FK Ref<Owner> owner) implements Entity<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerWithTrackedPets(@PK Integer id, List<TrackedPet> pets) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerWithJoinedTrackedPets(@PK Integer id, @Projected(through = TrackedPet.class, joined = true) List<TrackedPet> pets) implements Projection<Integer> {}

    @Test
    void entityOfAListIsComparedWithItsRowWhenItIsUpdated() {
        assertComparedWithItsRow(() -> orm.projection(OwnerWithTrackedPets.class).getById(6).pets());
        assertComparedWithItsRow(() -> orm.projection(OwnerWithJoinedTrackedPets.class).getById(6).pets());
    }

    private void assertComparedWithItsRow(Supplier<List<TrackedPet>> pets) {
        var pet = capture(pets).getFirst();
        assertFalse(String.join(" ", statements).contains("last_name"), statements.toString());
        assertEquals(List.of(), updateStatements(pet));
        assertEquals(1, updateStatements(new TrackedPet(pet.id(), pet.name() + "!", pet.owner())).size());
    }

    private List<String> updateStatements(TrackedPet pet) {
        capture(() -> {
            orm.entity(TrackedPet.class).update(pet);
            return null;
        });
        return statements;
    }

    @Test
    @Transactional(isolation = REPEATABLE_READ)
    void entityOfAListIsTheInstanceTheTransactionHolds() {
        var pet = orm.entity(Pet.class).getById(7);
        for (var pets : petsOfTheOwner()) {
            assertSame(pet, pets.get().getFirst());
        }
    }

    @Test
    @Transactional(isolation = REPEATABLE_READ)
    void transactionHoldsTheEntitiesOfAList() {
        for (var pets : petsOfTheOwner()) {
            assertSame(pets.get().getLast(), orm.entity(Pet.class).getById(8));
        }
    }

    /** A pet as it is read by itself, with a reference to its owner, and as the element of the list of that owner. */
    @ProjectionOf(Pet.class)
    public record PetOfOwner(@PK Integer id, String name, @Nullable @FK Ref<OwnerOfPets> owner)
            implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerOfPets(@PK Integer id, String firstName, List<PetOfOwner> pets) implements Projection<Integer> {}

    @Test
    void elementRefersBackToTheProjectionThatHoldsIt() {
        var pet = orm.projection(PetOfOwner.class).getById(7);
        var owner = pet.owner().fetch();
        assertEquals("Jean", owner.firstName());
        assertEquals(List.of(7, 8), owner.pets().stream().map(PetOfOwner::id).toList());
        assertEquals(pet, owner.pets().getFirst());
        assertEquals(owner, orm.projection(OwnerOfPets.class).getById(6));
    }

    /** An entity in a list of an element, whose foreign key leads back to the first row. */
    @ProjectionOf(Pet.class)
    public record PetWithVisitEntities(@PK Integer id, List<Visit> visits) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerWithVisitEntities(@PK Integer id, List<PetWithVisitEntities> pets) implements Projection<Integer> {}

    @Test
    void elementHoldsAListOfEntities() {
        var owner = orm.projection(OwnerWithVisitEntities.class).getById(6);
        var visits = owner.pets().stream().flatMap(pet -> pet.visits().stream()).toList();
        assertFalse(visits.isEmpty());
        assertEquals(orm.entity(Visit.class).findAll().stream()
                .filter(visit -> visit.pet().owner() != null && visit.pet().owner().id() == 6)
                .collect(toSet()), Set.copyOf(visits));
    }

    @ProjectionOf(Pet.class)
    public record PetWithJoinedVisitEntities(@PK Integer id, @Projected(through = Visit.class, joined = true) List<Visit> visits) implements Projection<Integer> {}

    /** The pet of a visit is required, and a pet without visits is part of the result all the same. */
    @Test
    void joinedEntityWithARequiredForeignKeyKeepsItsParent() {
        var pets = Set.copyOf(orm.projection(PetWithVisitEntities.class).findAll());
        assertEquals(orm.entity(Pet.class).count(), pets.size());
        assertTrue(pets.stream().anyMatch(pet -> pet.visits().isEmpty()));
        assertEquals(pets, orm.projection(PetWithJoinedVisitEntities.class).findAll().stream()
                .map(pet -> new PetWithVisitEntities(pet.id(), pet.visits())).collect(toSet()));
    }

    /** A projection that maps a query by itself, with a foreign key of its own. */
    @ProjectionQuery("SELECT id, visit_date, pet_id FROM visit WHERE visit_date >= DATE '2023-01-04'")
    public record LateVisit(@PK Integer id, LocalDate visitDate, @FK Ref<Pet> pet) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    public record PetWithLateVisits(@PK Integer id, List<LateVisit> visits) implements Projection<Integer> {}

    @Test
    void listHoldsAProjectionThatNamesNoSource() {
        var pets = orm.projection(PetWithLateVisits.class).findAll();
        assertEquals(orm.projection(LateVisit.class).findAll().stream().map(LateVisit::id).sorted().toList(),
                pets.stream().flatMap(pet -> pet.visits().stream()).map(LateVisit::id).sorted().toList());
        assertTrue(pets.stream().allMatch(pet -> pet.visits().stream().allMatch(visit -> pet.id().equals(visit.pet().id()))));
        assertTrue(pets.stream().anyMatch(pet -> !pet.visits().isEmpty()));
        assertTrue(pets.stream().anyMatch(pet -> pet.visits().isEmpty()));
    }

    /** A pair refers to two pets. Each list follows the key it names, and not the other. */
    @ProjectionOf(PetPair.class)
    public record PairOfFirst(Integer id, Ref<PetWithPairs> first, Pet second) implements Projection<Integer> {}

    @ProjectionOf(PetPair.class)
    public record PairOfSecond(Integer id, PetLabel first, Ref<PetWithPairs> second) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    public record PetLabel(Integer id, String name) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    public record PetWithPairs(Integer id,
                               @Projected(value = "first", through = PetPair.class) List<PairOfFirst> first,
                               @Projected(value = "second", through = PetPair.class, joined = true) List<PairOfSecond> second)
            implements Projection<Integer> {}

    @Test
    void listFollowsTheForeignKeyItNames() {
        var pets = orm.entity(Pet.class);
        orm.entity(PetPair.class).insert(List.of(
                new PetPair(null, pets.getById(1), pets.getById(3)),
                new PetPair(null, pets.getById(2), pets.getById(1))));
        var pairs = orm.entity(PetPair.class).findAll();
        var read = pets.select(PetWithPairs.class).getResultList();
        assertEquals(pets.count(), read.size());
        for (var pet : read) {
            assertEquals(pairs.stream().filter(pair -> pair.first().id().equals(pet.id()))
                            .collect(toMap(PetPair::id, PetPair::second)),
                    pet.first().stream().collect(toMap(PairOfFirst::id, PairOfFirst::second)));
            assertEquals(pairs.stream().filter(pair -> pair.second().id().equals(pet.id()))
                            .collect(toMap(PetPair::id, pair -> pair.first().name())),
                    pet.second().stream().collect(toMap(PairOfSecond::id, pair -> pair.first().name())));
            assertTrue(pet.first().stream().allMatch(pair -> pet.id().equals(pair.first().id())));
            assertTrue(pet.second().stream().allMatch(pair -> pet.id().equals(pair.second().id())));
        }
        assertTrue(read.stream().anyMatch(pet -> pet.first().size() == 2 && pet.second().size() == 1));
    }

    /** Refers to a city twice: in its address, and by itself. */
    @DbTable("owner")
    public record Resident(@PK Integer id, Address address, @FK("city_id") Ref<City> home) implements Entity<Integer> {}

    @ProjectionOf(Resident.class)
    public record ResidentView(Integer id, Address address, Ref<CityWithResidents> home) implements Projection<Integer> {}

    @ProjectionOf(City.class)
    public record CityWithResidents(Integer id,
                                    @Projected(value = "home", through = Resident.class) List<ResidentView> residents,
                                    @Projected(value = "address.city", through = Resident.class) List<ResidentView> addressed)
            implements Projection<Integer> {}

    @Test
    void listFollowsTheForeignKeyItNamesNextToOneInAnInlineRecord() {
        var cities = orm.entity(City.class).select(CityWithResidents.class).getResultList();
        var owners = orm.entity(Owner.class).findAll();
        for (var city : cities) {
            assertEquals(owners.stream().filter(owner -> owner.address().city().id().equals(city.id()))
                    .map(Owner::id).sorted().toList(), city.residents().stream().map(ResidentView::id).toList());
            assertEquals(city.residents(), city.addressed());
        }
        assertEquals(owners.size(), cities.stream().mapToInt(city -> city.residents().size()).sum());
    }

    /** A condition on a child selects the parent, whose list still holds every child. */
    @Test
    void conditionOnAChildLeavesTheListComplete() {
        assertSelectedByAChild(OwnerView.class);
        assertSelectedByAChild(OwnerJoined.class);
    }

    private <T extends Projection<Integer>> void assertSelectedByAChild(Class<T> type) {
        var owners = orm.projection(type);
        var expected = List.of(owners.getById(6));
        assertEquals(expected, owners.select()
                .semiJoin(Pet.class).on(type).where(Pet_.name, EQUALS, "Samantha").getResultList());
        assertEquals(expected, owners.select()
                .innerJoin(Pet.class).on(type).where(Pet_.name, EQUALS, "Samantha").getResultList());
    }

    /** A constructor that refuses its list. */
    @ProjectionOf(Owner.class)
    public record OwnerOfOne(@PK Integer id, List<PetName> pets) implements Projection<Integer> {
        public OwnerOfOne {
            if (pets.size() > 1) {
                throw new IllegalArgumentException("more than one pet");
            }
        }
    }

    @ProjectionOf(Owner.class)
    public record OwnerJoinedOfOne(@PK Integer id, @Projected(through = Pet.class, joined = true) List<PetName> pets) implements Projection<Integer> {
        public OwnerJoinedOfOne {
            if (pets.size() > 1) {
                throw new IllegalArgumentException("more than one pet");
            }
        }
    }

    @Test
    void failureOfAConstructorIsReported() {
        assertEquals(1, orm.projection(OwnerOfOne.class).getById(1).pets().size());
        assertEquals(1, orm.projection(OwnerJoinedOfOne.class).getById(1).pets().size());
        for (var type : List.of(OwnerOfOne.class, OwnerJoinedOfOne.class)) {
            var exception = assertThrows(PersistenceException.class, () -> orm.projection(type).getById(3));
            assertTrue(exception.getMessage().contains(type.getSimpleName()), exception.getMessage());
        }
    }
}
