package st.orm.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IN;
import static st.orm.Operator.IS_NOT_NULL;
import static st.orm.Operator.IS_NULL;
import static st.orm.Operator.NOT_EQUALS;
import static st.orm.template.Predicates.where;
import static st.orm.template.Predicates.whereRef;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.Metamodel;
import st.orm.NoResultException;
import st.orm.NonUniqueResultException;
import st.orm.PersistenceException;
import st.orm.Ref;
import st.orm.repository.EntityRepository;
import st.orm.repository.ProjectionRepository;
import st.orm.template.model.City;
import st.orm.template.model.Owner;
import st.orm.template.model.OwnerView;
import st.orm.template.model.OwnerView_;
import st.orm.template.model.Owner_;
import st.orm.template.model.Visit;
import st.orm.template.model.Visit_;

/**
 * Predicates built as values with {@link Predicates}, and the query builder and repository methods that take one.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@SpringBootTest
@Sql("/data.sql")
public class PredicatesTest {

    @Autowired
    private ORMTemplate orm;

    private EntityRepository<Owner, Integer> owners() {
        return orm.entity(Owner.class);
    }

    private ProjectionRepository<OwnerView, Integer> ownerViews() {
        return orm.projection(OwnerView.class);
    }

    private City madison() {
        return orm.entity(City.class).getById(2);
    }

    // The factory.

    @Test
    public void valuePredicate() {
        assertEquals(2, owners().count(where(Owner_.lastName, EQUALS, "Davis")));
        assertEquals(3, owners().count(where(Owner_.lastName, IN, "Davis", "Black")));
    }

    @Test
    public void valuePredicateRejectsNull() {
        var exception = assertThrows(PersistenceException.class,
                () -> where(Owner_.lastName, EQUALS, (String) null));
        assertEquals("Null value not allowed.", exception.getCause().getMessage());
    }

    @Test
    public void plainValuePredicateNeedsNoOperator() {
        assertEquals(2, owners().count(where(Owner_.lastName, "Davis")));
        assertEquals(4, owners().count(where(Owner_.address.city.id, 2)));
        assertEquals(1, owners().count(where(Owner_.lastName, "Davis").and(where(Owner_.firstName, "Betty"))));
    }

    @Test
    public void plainValuesPredicateNeedsNoOperator() {
        assertEquals(3, owners().count(where(Owner_.lastName, List.of("Davis", "Black"))));
        assertEquals(5, owners().count(where(Owner_.address.city.id, Set.of(1, 2))));
        assertEquals(0, owners().count(where(Owner_.lastName, List.of())));
    }

    @Test
    public void plainValuePredicateRejectsNull() {
        var exception = assertThrows(PersistenceException.class, () -> where(Owner_.lastName, (String) null));
        assertEquals("Null value not allowed.", exception.getCause().getMessage());
    }

    @Test
    public void operatorWithoutValueOnPathOfInferredType() {
        assertEquals(0, owners().count(where(Metamodel.of(Owner.class, "lastName"), IS_NULL)));
        assertEquals(10, owners().count(where(Metamodel.of(Owner.class, "lastName"), IS_NOT_NULL)));
        assertEquals(10, owners().select()
                .where(Metamodel.of(Owner.class, "lastName"), IS_NOT_NULL).getResultCount());
        assertEquals(10, owners().select()
                .where(it -> it.where(Metamodel.of(Owner.class, "lastName"), IS_NOT_NULL)).getResultCount());
    }

    @Test
    public void iterablePredicate() {
        assertEquals(3, owners().count(where(Owner_.lastName, IN, List.of("Davis", "Black"))));
    }

    @Test
    public void pathPredicate() {
        assertEquals(0, owners().count(where(Owner_.firstName, EQUALS, Owner_.lastName)));
        assertEquals(10, owners().count(where(Owner_.firstName, NOT_EQUALS, Owner_.lastName)));
    }

    @Test
    public void recordPredicate() {
        assertEquals(4, owners().count(where(Owner_.address.city, madison())));
        assertEquals(5, owners().count(where(Owner_.address.city,
                List.of(madison(), orm.entity(City.class).getById(1)))));
    }

    @Test
    public void refPredicate() {
        assertEquals(4, owners().count(where(Owner_.address.city, Ref.of(City.class, 2))));
        assertEquals(5, owners().count(whereRef(Owner_.address.city,
                List.of(Ref.of(City.class, 1), Ref.of(City.class, 2)))));
    }

    @Test
    public void predicatesCombineAndAreReused() {
        var davis = where(Owner_.lastName, EQUALS, "Davis");
        var inWindsor = where(Owner_.address.city, Ref.of(City.class, 4));
        assertEquals(List.of("Harold"),
                owners().findAll(davis.and(inWindsor)).stream().map(Owner::firstName).toList());
        assertEquals(3, owners().count(davis.or(where(Owner_.lastName, EQUALS, "Black"))));
        assertEquals(4, owners().count(
                where(Owner_.address.city, madison()).and(davis.or(where(Owner_.lastName, NOT_EQUALS, "Davis")))));
        // The predicate is a value: using it does not change it.
        assertEquals(2, owners().count(davis));
    }

    // The query builder.

    @Test
    public void queryBuilderWhere() {
        var davis = where(Owner_.lastName, EQUALS, "Davis");
        assertEquals(List.of("Betty", "Harold"), owners().select().where(davis).orderBy(Owner_.id)
                .getResultList().stream().map(Owner::firstName).toList());
        // Consecutive where calls are AND-combined, whichever form they take.
        assertEquals(1, owners().select().where(davis).where(Owner_.firstName, EQUALS, "Betty").getResultCount());
    }

    @Test
    public void queryBuilderWherePlainValue() {
        assertEquals(2, owners().select().where(Owner_.lastName, "Davis").getResultCount());
        assertEquals(4, owners().select().where(Owner_.address.city.id, 2).getResultCount());
        assertEquals(3, owners().select().where(Owner_.lastName, List.of("Davis", "Black")).getResultCount());
        assertEquals(0, owners().select().where(Owner_.lastName, List.of()).getResultCount());
    }

    @Test
    public void whereBuilderPlainValue() {
        assertEquals(3, owners().select()
                .where(it -> it.where(Owner_.lastName, "Davis").or(it.where(Owner_.lastName, "Black")))
                .getResultCount());
        assertEquals(1, owners().select()
                .where(it -> it.where(Owner_.lastName, List.of("Davis", "Black"))
                        .and(it.where(Owner_.firstName, "Betty")))
                .getResultCount());
    }

    @Test
    public void queryBuilderHavingWithDisjunction() {
        List<Long> counts = owners().selectCount()
                .groupBy(Owner_.lastName)
                .having(where(Owner_.lastName, EQUALS, "Davis").or(where(Owner_.lastName, EQUALS, "Franklin")))
                .getResultList();
        assertEquals(2, counts.size());
        assertEquals(3L, counts.stream().mapToLong(Long::longValue).sum());
    }

    @Test
    public void queryBuilderOrderFirst() {
        assertEquals("Eduardo", owners().select()
                .orderFirst(where(Owner_.lastName, EQUALS, "Rodriquez"))
                .orderBy(Owner_.id)
                .getResultList().getFirst().firstName());
    }

    // The entity repository.

    @Test
    public void entitySelect() {
        var davis = where(Owner_.lastName, EQUALS, "Davis");
        assertEquals(2, owners().select(davis).getResultList().size());
        assertEquals(List.of(1, 4), owners().selectRef(davis).getResultList().stream().map(Ref::id).sorted().toList());
    }

    @Test
    public void entityFindAll() {
        var davis = where(Owner_.lastName, EQUALS, "Davis");
        assertEquals(2, owners().findAll(davis).size());
        assertEquals(2, owners().findAllRef(davis).size());
    }

    @Test
    public void entityFindAndGet() {
        var franklin = where(Owner_.lastName, EQUALS, "Franklin");
        var nobody = where(Owner_.lastName, EQUALS, "Nobody");
        var davis = where(Owner_.lastName, EQUALS, "Davis");
        assertEquals("George", owners().find(franklin).orElseThrow().firstName());
        assertTrue(owners().find(nobody).isEmpty());
        assertEquals(2, owners().findRef(franklin).orElseThrow().id());
        assertTrue(owners().findRef(nobody).isEmpty());
        assertEquals("George", owners().get(franklin).firstName());
        assertEquals(2, owners().getRef(franklin).id());
        assertThrows(NoResultException.class, () -> owners().get(nobody));
        assertThrows(NoResultException.class, () -> owners().getRef(nobody));
        assertThrows(NonUniqueResultException.class, () -> owners().get(davis));
        assertThrows(NonUniqueResultException.class, () -> owners().find(davis));
    }

    @Test
    public void entityCountAndExists() {
        assertEquals(2, owners().count(where(Owner_.lastName, EQUALS, "Davis")));
        assertTrue(owners().exists(where(Owner_.lastName, EQUALS, "Davis")));
        assertFalse(owners().exists(where(Owner_.lastName, EQUALS, "Nobody")));
    }

    @Test
    public void entityDeleteAndRemoveAll() {
        var visits = orm.entity(Visit.class);
        var spayed = where(Visit_.description, EQUALS, "spayed");
        var neutered = where(Visit_.description, EQUALS, "neutered");
        long before = visits.count();
        long spayedCount = visits.count(spayed);
        long neuteredCount = visits.count(neutered);
        assertTrue(spayedCount > 0 && neuteredCount > 0);
        assertEquals(spayedCount, visits.removeAll(spayed));
        assertEquals(neuteredCount, visits.delete(neutered).executeUpdate());
        assertEquals(before - spayedCount - neuteredCount, visits.count());
    }

    // The projection repository.

    @Test
    public void projectionSelectAndFindAll() {
        var davis = where(OwnerView_.lastName, EQUALS, "Davis");
        assertEquals(2, ownerViews().select(davis).getResultList().size());
        assertEquals(2, ownerViews().selectRef(davis).getResultList().size());
        assertEquals(2, ownerViews().findAll(davis).size());
        assertEquals(2, ownerViews().findAllRef(davis).size());
    }

    @Test
    public void projectionFindAndGet() {
        var franklin = where(OwnerView_.lastName, EQUALS, "Franklin");
        var nobody = where(OwnerView_.lastName, EQUALS, "Nobody");
        assertEquals("George", ownerViews().find(franklin).orElseThrow().firstName());
        assertTrue(ownerViews().find(nobody).isEmpty());
        assertEquals(2, ownerViews().findRef(franklin).orElseThrow().id());
        assertEquals("George", ownerViews().get(franklin).firstName());
        assertEquals(2, ownerViews().getRef(franklin).id());
        assertThrows(NoResultException.class, () -> ownerViews().get(nobody));
    }

    @Test
    public void projectionCountAndExists() {
        assertEquals(2, ownerViews().count(where(OwnerView_.lastName, EQUALS, "Davis")));
        assertTrue(ownerViews().exists(where(OwnerView_.lastName, EQUALS, "Davis")));
        assertFalse(ownerViews().exists(where(OwnerView_.lastName, EQUALS, "Nobody")));
    }
}
