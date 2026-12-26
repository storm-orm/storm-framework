package st.orm.tutorial.collections;

import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IN;
import static st.orm.template.Predicates.where;

import java.util.List;
import java.util.Map;
import st.orm.Data;
import st.orm.Entity;
import st.orm.FK;
import st.orm.PK;
import st.orm.Persist;
import st.orm.Projection;
import st.orm.ProjectionOf;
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

// snippet: owners-with-pets
// The view of an owner, for every read that shows the pets
@ProjectionOf(Owner.class)
record OwnerView(
    @PK Integer id,
    String name,
    List<PetView> pets
) implements Projection<Integer> {}

@ProjectionOf(Pet.class)
record PetView(@PK Integer id, String name) implements Projection<Integer> {}
// end

// snippet: users-with-roles
// The list holds the rows of the join entity, each with its role
@ProjectionOf(User.class)
record UserWithRoles(
    @PK Integer id,
    String name,
    List<UserRoleView> userRoles
) implements Projection<Integer> {
    List<Role> roles() {
        return userRoles.stream().map(UserRoleView::role).toList();
    }
}

@ProjectionOf(UserRole.class)
record UserRoleView(@FK Role role) implements Data {}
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

        // The pets of these owners as entities, grouped per owner
        Map<Owner, List<Pet>> petsByOwner = orm.entity(Pet.class).select()
            .where(Pet_.owner, IN, owners)
            .getResultGroupedBy(Pet_.owner);
        // end
    }

    void ownersWithPets(ORMTemplate orm) {
        // snippet: owners-with-pets-use
        // Every owner, with the pets or with an empty list
        var owners = orm.entity(Owner.class).select(OwnerView.class).getResultList();
        // end
    }

    void usersWithRoles(ORMTemplate orm) {
        // snippet: users-with-roles-use
        var users = orm.entity(User.class).select(UserWithRoles.class).getResultList();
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
