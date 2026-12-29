package st.orm.tutorial.comparison;

import static st.orm.GenerationStrategy.NONE;

import java.time.LocalDate;
import java.util.List;
import st.orm.Data;
import st.orm.Entity;
import st.orm.FK;
import st.orm.PK;
import st.orm.Projected;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.Ref;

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
    @FK Ref<City> city
) implements Entity<Long> {}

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
    @FK Ref<Vet> vet,
    @FK Ref<Specialty> specialty
) implements Entity<VetSpecialtyPk> {}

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

@ProjectionOf(Pet.class)
record PetSummary(
    @Projected("name") String petName,
    @Projected("owner.lastName") String ownerLastName,
    @Projected("owner.city.name") String cityName
) implements Data {}

@ProjectionOf(Vet.class)
record VetView(
    Long id,
    String firstName,
    String lastName,
    @Projected(joined = true) List<Specialty> specialties
) implements Projection<Long> {}
// end
