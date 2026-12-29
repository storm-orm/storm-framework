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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.GREATER_THAN_OR_EQUAL;
import static st.orm.Operator.IN;
import static st.orm.core.template.SqlInterceptor.observe;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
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
import st.orm.FK;
import st.orm.PK;
import st.orm.Pageable;
import st.orm.Projected;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.ProjectionQuery;
import st.orm.Ref;
import st.orm.core.model.Owner;
import st.orm.core.model.Owner_;
import st.orm.core.model.Pet;
import st.orm.core.model.PetPair;
import st.orm.core.model.PetType;
import st.orm.core.model.PetType_;
import st.orm.core.model.Pet_;
import st.orm.core.model.Specialty;
import st.orm.core.model.Vet;
import st.orm.core.model.VetSpecialty;
import st.orm.core.model.VetSpecialtyPK;
import st.orm.core.model.VetSpecialty_;
import st.orm.core.model.Vet_;
import st.orm.core.model.VisitWithCompoundFK;
import st.orm.core.template.ORMTemplate;

/**
 * Lists that go through another type, whose rows refer to the projection and to the elements of the list.
 *
 * <p>The vets have specialties through {@link VetSpecialty}. Its key is its two foreign keys, which makes it a coupling
 * table that a list finds by itself. The pet types have owners through {@link Pet}, which has a key of its own, so the
 * list names it with {@link Projected#through()}, and an owner with two pets of a type is in the list twice.</p>
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class ProjectionThroughIntegrationTest {

    @ProjectionOf(Specialty.class)
    public record SpecialtyView(@PK Integer id, String name) implements Projection<Integer> {}

    /** An element that leaves out its key. */
    @ProjectionOf(Specialty.class)
    public record SpecialtyName(String name) implements Data {}

    @ProjectionOf(Vet.class)
    public record VetView(@PK Integer id, String lastName, List<SpecialtyView> specialties)
            implements Projection<Integer> {}

    @ProjectionOf(Vet.class)
    public record VetJoined(@PK Integer id, String lastName,
                            @Projected(through = VetSpecialty.class, joined = true) List<SpecialtyView> specialties)
            implements Projection<Integer> {}

    @ProjectionOf(Vet.class)
    public record VetNames(@PK Integer id, List<SpecialtyName> specialties)
            implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    public record PetName(String name) implements Data {}

    /** An element with a list of its own. */
    @ProjectionOf(Owner.class)
    public record OwnerPets(@PK Integer id, String firstName, List<PetName> pets) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerPetsJoined(@PK Integer id, String firstName, @Projected(through = Pet.class, joined = true) List<PetName> pets)
            implements Projection<Integer> {}

    @ProjectionOf(PetType.class)
    public record TypeOwners(@PK Integer id, String name, @Projected(through = Pet.class) List<OwnerPets> owners)
            implements Projection<Integer> {}

    /** The owners are joined to the types, and the pets to the owners. */
    @ProjectionOf(PetType.class)
    public record TypeOwnersJoined(@PK Integer id, String name, @Projected(through = Pet.class, joined = true) List<OwnerPetsJoined> owners)
            implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerFirstName(String firstName) implements Data {}

    /** The elements leave out their key, and a pet can connect an owner to a type more than once. */
    @ProjectionOf(PetType.class)
    public record TypeNamesJoined(@PK Integer id, @Projected(through = Pet.class, joined = true) List<OwnerFirstName> owners)
            implements Projection<Integer> {}

    @ProjectionOf(PetType.class)
    public record TypeName(String name) implements Data {}

    /** A list through pets whose elements have a list through pets of their own. */
    @ProjectionOf(Owner.class)
    public record OwnerTypes(@PK Integer id, @Projected(through = Pet.class) List<TypeName> types) implements Projection<Integer> {}

    @ProjectionOf(PetType.class)
    public record TypeOwnerTypes(@PK Integer id, @Projected(through = Pet.class) List<OwnerTypes> owners) implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerTypesJoined(@PK Integer id, @Projected(through = Pet.class, joined = true) List<TypeName> types)
            implements Projection<Integer> {}

    @ProjectionOf(PetType.class)
    public record TypeOwnerTypesJoined(@PK Integer id,
                                       @Projected(through = Pet.class, joined = true) List<OwnerTypesJoined> owners)
            implements Projection<Integer> {}

    /** The elements are entities. */
    @ProjectionOf(PetType.class)
    public record TypeOwnerEntities(@PK Integer id, @Projected(through = Pet.class) List<Owner> owners) implements Projection<Integer> {}

    @ProjectionOf(VetSpecialty.class)
    public record SpecialtyLink(@PK VetSpecialtyPK id) implements Projection<VetSpecialtyPK> {}

    /** The elements have a key of two columns. */
    @ProjectionOf(Pet.class)
    public record PetSpecialties(@PK Integer id, @Projected(through = VisitWithCompoundFK.class) List<SpecialtyLink> specialties)
            implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    public record PetSpecialtiesJoined(@PK Integer id,
                                       @Projected(through = VisitWithCompoundFK.class, joined = true) List<SpecialtyLink> specialties)
            implements Projection<Integer> {}

    /** The projection has a key of two columns. */
    @ProjectionOf(VetSpecialty.class)
    public record SpecialtyPets(@PK VetSpecialtyPK id, @Projected(through = VisitWithCompoundFK.class) List<PetName> pets)
            implements Projection<VetSpecialtyPK> {}

    @ProjectionOf(VetSpecialty.class)
    public record SpecialtyPetsJoined(@PK VetSpecialtyPK id,
                                      @Projected(through = VisitWithCompoundFK.class, joined = true) List<PetName> pets)
            implements Projection<VetSpecialtyPK> {}

    /** A pair refers to two pets. A list follows the key it names, and holds the pets the other key refers to. */
    @ProjectionOf(Pet.class)
    public record PetPartners(@PK Integer id,
                              @Projected(value = "first", through = PetPair.class) List<PetName> partners,
                              @Projected(value = "second", through = PetPair.class, joined = true) List<PetName> partnerOf)
            implements Projection<Integer> {}

    /** Names the coupling table that the list would find by itself. */
    @ProjectionOf(Vet.class)
    public record VetNamed(@PK Integer id, String lastName, @Projected(through = VetSpecialty.class) List<SpecialtyView> specialties)
            implements Projection<Integer> {}

    /** The coupling table from its other side, with entities as the elements. */
    @ProjectionOf(Specialty.class)
    public record SpecialtyVets(@PK Integer id, String name, List<Vet> vets) implements Projection<Integer> {}

    /** The pets born since 2021, as rows that connect a type and an owner. */
    @ProjectionQuery("SELECT id, type_id, owner_id FROM pet WHERE birth_date >= DATE '2021-01-01'")
    public record YoungPet(@PK Integer id, @FK Ref<PetType> type, @Nullable @FK Ref<Owner> owner)
            implements Projection<Integer> {}

    @ProjectionOf(Owner.class)
    public record OwnerName(@PK Integer id, String firstName) implements Projection<Integer> {}

    /** The lists hold the rows of a query, which the type or the owner refers to. */
    @ProjectionOf(PetType.class)
    public record TypeYoungPets(@PK Integer id,
                                @Projected(through = YoungPet.class) List<YoungPet> pets,
                                @Projected(value = "type", through = YoungPet.class, joined = true) List<YoungPet> joined)
            implements Projection<Integer> {}

    /** A type that is neither an entity nor a projection, and maps the table of the pets by itself. */
    @DbTable("pet")
    public record PetRow(@PK Integer id, @FK Ref<PetType> type, @Nullable @FK Ref<Owner> owner) implements Data {}

    @ProjectionOf(PetType.class)
    public record TypeOwnerNames(@PK Integer id, @Projected(through = PetRow.class) List<OwnerName> owners) implements Projection<Integer> {}

    @ProjectionOf(PetType.class)
    public record TypeOwnersBoth(@PK Integer id,
                                 @Projected(through = Pet.class) List<OwnerName> owners,
                                 @Projected(through = Pet.class, joined = true) List<OwnerName> joined)
            implements Projection<Integer> {}

    @Autowired
    private DataSource dataSource;

    private ORMTemplate orm;
    private final List<String> statements = new ArrayList<>();

    @BeforeEach
    void setUp() {
        orm = ORMTemplate.of(dataSource);
    }

    private <T> T capture(Supplier<T> supplier) {
        statements.clear();
        return observe(sql -> statements.add(sql.statement()), supplier);
    }

    private static final SpecialtyView RADIOLOGY = new SpecialtyView(1, "radiology");
    private static final SpecialtyView SURGERY = new SpecialtyView(2, "surgery");
    private static final SpecialtyView DENTISTRY = new SpecialtyView(3, "dentistry");

    private static final List<VetView> VETS = List.of(
            new VetView(1, "Carter", List.of()),
            new VetView(2, "Leary", List.of(RADIOLOGY)),
            new VetView(3, "Douglas", List.of(SURGERY, DENTISTRY)),
            new VetView(4, "Ortega", List.of(SURGERY)),
            new VetView(5, "Stevens", List.of(RADIOLOGY)),
            new VetView(6, "Jenkins", List.of()));

    @Test
    void listFollowsTheKeyItNamesToTheOtherSide() {
        // The pairs of the first pet with the second and of the third with the fourth are there already.
        var pets = orm.entity(Pet.class);
        orm.entity(PetPair.class).insert(List.of(
                new PetPair(null, pets.getById(1), pets.getById(3)),
                new PetPair(null, pets.getById(2), pets.getById(1))));
        var read = pets.select(PetPartners.class).where(Pet_.id, IN, List.of(1, 2, 3)).orderBy(Pet_.id).getResultList();
        assertEquals(List.of(
                new PetPartners(1, List.of(new PetName("Basil"), new PetName("Rosy")), List.of(new PetName("Basil"))),
                new PetPartners(2, List.of(new PetName("Leo")), List.of(new PetName("Leo"))),
                new PetPartners(3, List.of(new PetName("Jewel")), List.of(new PetName("Leo")))), read);
    }

    @Test
    void couplingTableIsFoundFromEitherSide() {
        var vets = orm.entity(Vet.class);
        var specialties = capture(() -> orm.selectFrom(Specialty.class, SpecialtyVets.class).getResultList());
        assertEquals(2, statements.size(), statements::toString);
        assertEquals(List.of(
                new SpecialtyVets(1, "radiology", List.of(vets.getById(2), vets.getById(5))),
                new SpecialtyVets(2, "surgery", List.of(vets.getById(3), vets.getById(4))),
                new SpecialtyVets(3, "dentistry", List.of(vets.getById(3)))), specialties);
    }

    @Test
    void namedTypeIsAQueryWhoseRowsTheListHolds() {
        // Born since 2021: the cats Samantha, Max and Sly, and the dog Rosy.
        var types = orm.entity(PetType.class).select(TypeYoungPets.class)
                .where(PetType_.id, IN, List.of(0, 1, 2)).orderBy(PetType_.id).getResultList();
        assertEquals(List.of(List.of(7, 8, 13), List.of(3), List.of()),
                types.stream().map(type -> type.pets().stream().map(YoungPet::id).toList()).toList());
        for (var type : types) {
            assertEquals(type.pets(), type.joined());
        }
    }

    @Test
    void listGoesThroughATypeThatIsNoEntity() {
        var named = orm.entity(PetType.class).select(TypeOwnerNames.class).where(Ref.of(PetType.class, 1)).getSingleResult();
        assertEquals(List.of(3, 8, 10), named.owners().stream().map(OwnerName::id).toList());
    }

    /** The last element of one list is the first of the next. */
    @Test
    void elementIsInTheListOfEveryRowItBelongsTo() {
        var types = orm.entity(PetType.class);
        types.insert(List.of(new PetType(8, "horse"), new PetType(9, "pony")));
        var jean = orm.entity(Owner.class).getById(6);
        for (int type : List.of(8, 9)) {
            for (String name : List.of("Star", "Moon")) {
                orm.entity(Pet.class).insert(new Pet(0, name, LocalDate.of(2024, 1, 1), Ref.of(PetType.class, type), jean));
            }
        }
        var read = types.select(TypeOwnersBoth.class).where(PetType_.id, IN, List.of(8, 9)).getResultList();
        assertEquals(2, read.size());
        for (var type : read) {
            assertEquals(List.of(new OwnerName(6, "Jean")), type.owners());
            assertEquals(type.owners(), type.joined());
        }
    }

    @Test
    void namedCouplingTableReadsAsTheOneThatIsFound() {
        var vets = orm.entity(Vet.class).select(VetNamed.class).getResultList();
        assertEquals(VETS, vets.stream().map(vet -> new VetView(vet.id(), vet.lastName(), vet.specialties())).toList());
    }

    /** Two entities map the table of the specialties of a vet, which makes them one coupling table. */
    @Test
    void listFindsTheCouplingTable() {
        var vets = capture(() -> orm.entity(Vet.class).select(VetView.class).getResultList());
        assertEquals(VETS, vets);
        assertEquals(2, statements.size(), statements::toString);
        assertEquals("""
                SELECT sv.id, sv.name, vsl.vet_id
                FROM specialty sv
                INNER JOIN vet_specialty vsl ON vsl.specialty_id = sv.id
                WHERE vsl.vet_id IN (?, ?, ?, ?, ?, ?)
                ORDER BY sv.id""", statements.getLast());
    }

    @Test
    void joinedListIsReadWithItsParents() {
        var vets = capture(() -> orm.entity(Vet.class).select(VetJoined.class).getResultList());
        assertEquals(VETS, vets.stream().map(vet -> new VetView(vet.id(), vet.lastName(), vet.specialties())).toList());
        assertEquals(1, statements.size(), statements::toString);
        // The vet and the specialty map their keys, and the coupling table holds a pair once, so no key is selected apart.
        assertEquals("""
                SELECT r.c1, r.c2, l1.c1, l1.c2
                FROM (
                  SELECT v.id AS c1, v.last_name AS c2, v.id AS k1
                  FROM vet v
                ) r
                LEFT JOIN (
                  SELECT vs.vet_id AS k1, vs.specialty_id AS k2
                  FROM vet_specialty vs
                ) t1 ON t1.k1 = r.k1
                LEFT JOIN (
                  SELECT sv.id AS c1, sv.name AS c2, sv.id AS k1
                  FROM specialty sv
                ) l1 ON l1.k1 = t1.k2
                ORDER BY r.k1, l1.k1""", statements.getFirst());
    }

    /** An element that leaves out its key takes a key column, which also tells the rows of the same element. */
    @Test
    void keyIsSelectedApartOnlyWhereTheResultLacksIt() {
        capture(() -> orm.entity(PetType.class).select(TypeNamesJoined.class).where(Ref.of(PetType.class, 0)).getResultList());
        assertEquals("""
                SELECT r.c1, l1.c1, l1.k1
                FROM (
                  SELECT pt.id AS c1, pt.id AS k1
                  FROM pet_type pt
                  WHERE pt.id = ?
                ) r
                LEFT JOIN (
                  SELECT p.type_id AS k1, p.owner_id AS k2
                  FROM pet p
                ) t1 ON t1.k1 = r.k1
                LEFT JOIN (
                  SELECT ofn.first_name AS c1, ofn.id AS k1
                  FROM owner ofn
                ) l1 ON l1.k1 = t1.k2
                ORDER BY r.k1, l1.k1""", statements.getFirst());
        var cats = orm.entity(PetType.class).select(TypeNamesJoined.class).where(Ref.of(PetType.class, 0)).getSingleResult();
        assertEquals(List.of(new OwnerFirstName("Betty"), new OwnerFirstName("Jean")), cats.owners());
    }

    @Test
    void elementLeavesOutItsKey() {
        var vets = orm.entity(Vet.class).select(VetNames.class).getResultList();
        assertEquals(VETS.stream()
                .map(vet -> new VetNames(vet.id(), vet.specialties().stream()
                        .map(specialty -> new SpecialtyName(specialty.name())).toList()))
                .toList(), vets);
    }

    @Test
    void pageOfParentsHoldsCompleteLists() {
        var page = orm.entity(Vet.class).select(VetJoined.class)
                .where(Vet_.id, GREATER_THAN_OR_EQUAL, 3)
                .page(Pageable.ofSize(2).sortBy(Vet_.id));
        assertEquals(List.of(new VetJoined(3, "Douglas", List.of(SURGERY, DENTISTRY)), new VetJoined(4, "Ortega", List.of(SURGERY))),
                page.content());
        assertEquals(4, page.totalCount());
    }

    /** The owners of the cats and of the dogs. Jean has two cats, and Eduardo has two dogs. */
    private static final List<TypeOwners> TYPES = List.of(
            new TypeOwners(0, "cat", List.of(
                    new OwnerPets(1, "Betty", List.of(new PetName("Leo"))),
                    new OwnerPets(6, "Jean", List.of(new PetName("Samantha"), new PetName("Max"))))),
            new TypeOwners(1, "dog", List.of(
                    new OwnerPets(3, "Eduardo", List.of(new PetName("Rosy"), new PetName("Jewel"))),
                    new OwnerPets(8, "Maria", List.of(new PetName("Mulligan"))),
                    new OwnerPets(10, "Carlos", List.of(new PetName("Lucky"))))));

    @Test
    void elementIsInTheListOnce() {
        var types = capture(() -> orm.entity(PetType.class).select(TypeOwners.class)
                .where(PetType_.id, IN, List.of(0, 1))
                .orderBy(PetType_.id)
                .getResultList());
        assertEquals(TYPES, types);
        // The types, their owners, and the pets of the owners.
        assertEquals(3, statements.size(), statements::toString);
        // The rows that lead to the same owner follow each other.
        assertEquals("""
                SELECT op.id, op.first_name, p.type_id
                FROM owner op
                INNER JOIN pet p ON p.owner_id = op.id
                WHERE p.type_id IN (?, ?)
                ORDER BY p.type_id, op.id""", statements.get(1));
    }

    @Test
    void joinedElementIsInTheListOnceAtEveryLevel() {
        var types = capture(() -> orm.entity(PetType.class).select(TypeOwnersJoined.class)
                .where(PetType_.id, IN, List.of(0, 1))
                .orderBy(PetType_.id)
                .getResultList());
        assertEquals(TYPES, types.stream()
                .map(type -> new TypeOwners(type.id(), type.name(), type.owners().stream()
                        .map(owner -> new OwnerPets(owner.id(), owner.firstName(), owner.pets())).toList()))
                .toList());
        assertEquals(1, statements.size(), statements::toString);
    }

    @Test
    void listThroughATypeHoldsElementsWithSuchAListOfTheirOwn() {
        var cat = new TypeName("cat");
        var types = capture(() -> orm.entity(PetType.class).select(TypeOwnerTypes.class)
                .where(PetType_.id, IN, List.of(0, 5)).orderBy(PetType_.id).getResultList());
        assertEquals(3, statements.size(), statements::toString);
        // Jean has two cats, so two rows lead to her, and two from her to their type.
        assertEquals(List.of(
                new TypeOwnerTypes(0, List.of(
                        new OwnerTypes(1, List.of(cat)),
                        new OwnerTypes(6, List.of(cat)))),
                new TypeOwnerTypes(5, List.of(new OwnerTypes(2, List.of(new TypeName("hamster")))))), types);
        var joined = capture(() -> orm.entity(PetType.class).select(TypeOwnerTypesJoined.class)
                .where(PetType_.id, IN, List.of(0, 5)).orderBy(PetType_.id).getResultList());
        assertEquals(1, statements.size(), statements::toString);
        assertEquals(types, joined.stream()
                .map(type -> new TypeOwnerTypes(type.id(), type.owners().stream()
                        .map(owner -> new OwnerTypes(owner.id(), owner.types())).toList()))
                .toList());
    }

    @Test
    void elementsAreTheEntitiesAnyQueryReturns() {
        var owners = orm.entity(Owner.class);
        var types = orm.entity(PetType.class).select(TypeOwnerEntities.class)
                .where(Ref.of(PetType.class, 1))
                .getResultList();
        assertEquals(List.of(new TypeOwnerEntities(1,
                List.of(owners.getById(3), owners.getById(8), owners.getById(10)))), types);
    }

    @Test
    void keyOfEitherSideSpansSeveralColumns() {
        // One visit names a vet and a specialty: the visit of Max to the surgery of Douglas.
        var surgery = new VetSpecialtyPK(3, 2);
        var pets = orm.entity(Pet.class);
        assertEquals(List.of(new PetSpecialties(7, List.of()), new PetSpecialties(8, List.of(new SpecialtyLink(surgery)))),
                pets.select(PetSpecialties.class).where(Pet_.id, IN, List.of(7, 8)).orderBy(Pet_.id).getResultList());
        assertEquals(List.of(new PetSpecialtiesJoined(7, List.of()), new PetSpecialtiesJoined(8, List.of(new SpecialtyLink(surgery)))),
                pets.select(PetSpecialtiesJoined.class).where(Pet_.id, IN, List.of(7, 8)).orderBy(Pet_.id).getResultList());

        var specialties = orm.entity(VetSpecialty.class);
        var batched = specialties.select(SpecialtyPets.class).getResultList();
        assertEquals(5, batched.size());
        for (var specialty : batched) {
            assertEquals(specialty.id().equals(surgery) ? List.of(new PetName("Max")) : List.of(), specialty.pets());
        }
        assertEquals(batched, specialties.select(SpecialtyPetsJoined.class).getResultList().stream()
                .map(specialty -> new SpecialtyPets(specialty.id(), specialty.pets())).toList());
        // An order by the key of two columns is the order that keeps the rows of one record together.
        assertEquals(specialties.select(SpecialtyPets.class).orderByDescending(VetSpecialty_.id).getResultList(),
                specialties.select(SpecialtyPetsJoined.class).orderByDescending(VetSpecialty_.id).getResultList().stream()
                        .map(specialty -> new SpecialtyPets(specialty.id(), specialty.pets())).toList());
    }

    /** Betty and Harold are both named Davis, so the order of the query leaves them equal. */
    @Test
    void conditionAndOrderOfTheQueryKeepTheElementsOnce() {
        var owners = orm.entity(Owner.class);
        var separate = owners.select(OwnerTypes.class).where(Owner_.id, GREATER_THAN_OR_EQUAL, 2)
                .orderBy(Owner_.lastName, Owner_.id).limit(5).getResultList();
        var joined = capture(() -> owners.select(OwnerTypesJoined.class).where(Owner_.id, GREATER_THAN_OR_EQUAL, 2)
                .orderBy(Owner_.lastName, Owner_.id).limit(5).getResultList());
        assertEquals(1, statements.size(), statements::toString);
        assertEquals(separate, joined.stream().map(owner -> new OwnerTypes(owner.id(), owner.types())).toList());
        // The order of the query comes first, then the key of the owner, and then the one of the type.
        assertTrue(statements.getFirst().endsWith("ORDER BY r.k2, r.k1, l1.k1"), statements::toString);
    }

    /** Two keys that share a column are two elements, and a key that repeats is one. */
    @Test
    void compoundKeysAreComparedAsAWhole() {
        // Max went to the surgery of Douglas already.
        for (int specialty : List.of(3, 2, 3)) {
            orm.query("INSERT INTO visit (visit_date, pet_id, vet_id, specialty_id) VALUES ('2024-01-01', 8, 3, %d)".formatted(specialty))
                    .executeUpdate();
        }
        var surgery = new VetSpecialtyPK(3, 2);
        var dentistry = new VetSpecialtyPK(3, 3);
        var pets = orm.entity(Pet.class);
        var both = List.of(new SpecialtyLink(surgery), new SpecialtyLink(dentistry));
        assertEquals(both, pets.select(PetSpecialties.class).where(Pet_.id, EQUALS, 8).getSingleResult().specialties());
        assertEquals(both, pets.select(PetSpecialtiesJoined.class).where(Pet_.id, EQUALS, 8).getSingleResult().specialties());

        var specialties = orm.entity(VetSpecialty.class);
        var max = List.of(new PetName("Max"));
        for (var specialty : specialties.select(SpecialtyPets.class).getResultList()) {
            assertEquals(both.contains(new SpecialtyLink(specialty.id())) ? max : List.of(), specialty.pets());
        }
        for (var specialty : specialties.select(SpecialtyPetsJoined.class).getResultList()) {
            assertEquals(both.contains(new SpecialtyLink(specialty.id())) ? max : List.of(), specialty.pets());
        }
    }

    @Test
    void rowWithoutALinkHasAnEmptyList() {
        var types = orm.entity(PetType.class);
        types.insert(new PetType(9, "horse"));
        assertEquals(new TypeOwners(9, "horse", List.of()), types.select(TypeOwners.class)
                .where(Ref.of(PetType.class, 9)).getSingleResult());
        // A pet without an owner links no owner to its type.
        orm.entity(Pet.class).insert(new Pet(0, "Stray", LocalDate.of(2024, 1, 1), Ref.of(PetType.class, 9), null));
        assertEquals(List.of(), types.select(TypeOwnersJoined.class).where(Ref.of(PetType.class, 9)).getSingleResult().owners());
    }
}
