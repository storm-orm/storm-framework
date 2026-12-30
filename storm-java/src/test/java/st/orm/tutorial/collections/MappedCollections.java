package st.orm.tutorial.collections;

import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IN;
import static st.orm.template.Predicates.where;

import java.util.List;
import java.util.Map;
import st.orm.Entity;
import st.orm.FK;
import st.orm.PK;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.Ref;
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
record UserRolePk(Integer userId, Integer roleId) {}

record UserRole(
    @PK UserRolePk userRolePk,
    @FK User user,
    @FK Role role
) implements Entity<UserRolePk> {

    // Takes the two entities, and derives the key from them
    public UserRole(User user, Role role) {
        this(new UserRolePk(user.id(), role.id()), user, role);
    }
}
// end

// snippet: owners-with-pets
// An owner with the pets, for every read that shows them
@ProjectionOf(Owner.class)
record OwnerView(
    Integer id,
    String name,
    List<PetView> pets
) implements Projection<Integer> {}

// A pet, which knows its owner by the key
@ProjectionOf(Pet.class)
record PetView(
    Integer id,
    String name,
    Ref<Owner> owner
) implements Projection<Integer> {}
// end

// snippet: users-with-roles
// The list holds the roles, which Storm reads through the join entity
@ProjectionOf(User.class)
record UserView(
    Integer id,
    String name,
    List<Role> roles
) implements Projection<Integer> {}
// end

/** The Java examples of the tutorial on mapped collections. */
class MappedCollections {

    void oneToMany(ORMTemplate orm, Owner owner) {
        // snippet: one-to-many-use
        // The pets of one owner: one line, loaded when you ask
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
        var owners = orm.projection(OwnerView.class).findAll();
        // end
    }

    void usersWithRoles(ORMTemplate orm) {
        // snippet: users-with-roles-use
        var users = orm.projection(UserView.class).findAll();
        // end
    }

    void linkOneToMany(ORMTemplate orm, Owner owner, Owner newOwner) {
        // snippet: link-one-to-many
        // Create the link: insert the pet with its owner
        var pet = orm.entity(Pet.class)
            .insertAndFetch(Pet_.builder().name("Rex").owner(owner).build());

        // Change the link: update the pet with another owner
        orm.entity(Pet.class).update(Pet_.builder(pet).owner(newOwner).build());
        // end
    }

    void linkManyToMany(ORMTemplate orm, User user, Role role, Role admin, Role editor) {
        // snippet: link-many-to-many
        // Create the link: insert a row of the join entity
        orm.entity(UserRole.class).insert(new UserRole(user, role));

        // Remove the link: the user and the role stay
        orm.entity(UserRole.class).remove(new UserRole(user, role));

        // A new user with two roles, in one call: the user is inserted first
        var alice = User_.builder().name("Alice").build();
        orm.writeSet().insert(new UserRole(alice, admin), new UserRole(alice, editor));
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
