package st.orm.tutorial.collections;

import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IN;
import static st.orm.template.Predicates.where;

import java.util.List;
import java.util.Map;
import st.orm.Entity;
import st.orm.FK;
import st.orm.PK;
import st.orm.Persist;
import st.orm.template.ORMTemplate;

record Owner(@PK Integer id, String name) implements Entity<Integer> {}

record User(@PK Integer id, String name) implements Entity<Integer> {}

record Role(@PK Integer id, String name) implements Entity<Integer> {}

// snippet: one-to-many
// The many side owns the relation, as it does in the schema
record Pet(
    @PK Integer id,
    String name,
    @FK Owner owner
) implements Entity<Integer> {}
// end

// snippet: many-to-many
// The join table is a real entity with a composite key
record UserRolePk(int userId, int roleId) {}

record UserRole(
    @PK UserRolePk userRolePk,
    @FK @Persist(insertable = false, updatable = false) User user,
    @FK @Persist(insertable = false, updatable = false) Role role
) implements Entity<UserRolePk> {}
// end

/** The Java examples of the tutorial on mapped collections. */
class MappedCollections {

    void oneToMany(ORMTemplate orm, Owner owner) {
        // snippet: one-to-many-use
        // The "collection" is a query: one line, loaded when you ask
        var pets = orm.entity(Pet.class).findAll(where(Pet_.owner, EQUALS, owner));
        // end
    }

    void compose(ORMTemplate orm, Owner owner, List<Owner> owners) {
        // snippet: compose
        // The association is a query, so it takes an order and a limit
        var firstTen = orm.entity(Pet.class).select()
            .where(Pet_.owner, EQUALS, owner)
            .orderBy(Pet_.name)
            .limit(10)
            .getResultList();

        // The pets of many owners in one query, grouped per owner
        Map<Owner, List<Pet>> petsByOwner = orm.entity(Pet.class).select()
            .where(Pet_.owner, IN, owners)
            .getResultGroupedBy(Pet_.owner);
        // end
    }

    void manyToMany(ORMTemplate orm, User user) {
        // snippet: many-to-many-use
        // Roles of a user, through the join entity ...
        var roles = orm.entity(UserRole.class).findAll(where(UserRole_.user, EQUALS, user))
            .stream().map(UserRole::role).toList();

        // ... or Role filtered by the join table, which adds no rows
        var sameRoles = orm.entity(Role.class).select()
            .semiJoin(UserRole.class).on(Role.class)
            .where(UserRole_.user, EQUALS, user)
            .getResultList();
        // end
    }
}
