package st.orm.tutorial.comparison;

import static st.orm.GenerationStrategy.NONE;

import java.time.LocalDate;
import java.util.List;
import st.orm.DbTable;
import st.orm.DynamicUpdate;
import st.orm.Entity;
import st.orm.FK;
import st.orm.PK;
import st.orm.Persist;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.Ref;
import st.orm.Through;
import st.orm.UpdateMode;

// snippet: model
record City(
    @PK Long id,
    String name
) implements Entity<Long> {}

record Owner(
    @PK Long id,
    String firstName,
    String lastName,
    String address,
    String telephone,
    @FK City city
) implements Entity<Long> {}

// OwnerCityRef: made for one workload, counted with its queries

record PetType(
    @PK Long id,
    String name
) implements Entity<Long> {}

record Pet(
    @PK Long id,
    String name,
    LocalDate birthDate,
    @FK Ref<PetType> type,
    @FK Owner owner
) implements Entity<Long> {}

record Visit(
    @PK Long id,
    @FK Ref<Pet> pet,
    LocalDate visitDate,
    String description
) implements Entity<Long> {}

record Specialty(
    @PK Long id,
    String name
) implements Entity<Long> {}

record Vet(
    @PK Long id,
    String firstName,
    String lastName,
    @FK Ref<City> city
) implements Entity<Long> {}

record VetSpecialtyPk(long vetId, long specialtyId) {}

record VetSpecialty(
    @PK(generation = NONE) VetSpecialtyPk id,
    @FK @Persist(insertable = false, updatable = false) Ref<Vet> vet,
    @FK @Persist(insertable = false, updatable = false) Ref<Specialty> specialty
) implements Entity<VetSpecialtyPk> {}

record PetRow(String petName, String ownerLastName, String cityName) {}

@ProjectionOf(Owner.class)
record OwnerView(
    Long id,
    String firstName,
    String lastName,
    String address,
    String telephone,
    City city,
    List<PetView> pets
) implements Projection<Long> {}

@ProjectionOf(Pet.class)
record PetView(
    Long id,
    String name,
    LocalDate birthDate,
    Ref<PetType> type
) implements Projection<Long> {}

@ProjectionOf(Vet.class)
record VetView(
    Long id,
    String firstName,
    String lastName,
    @Through(value = VetSpecialty.class, joined = true) List<Specialty> specialties
) implements Projection<Long> {}
// end

// snippet: ownerCityRef
@DbTable("owner")
@DynamicUpdate(UpdateMode.FIELD)
record OwnerCityRef(
    @PK Long id,
    String firstName,
    String lastName,
    String address,
    String telephone,
    @FK Ref<City> city
) implements Entity<Long> {}
// end
