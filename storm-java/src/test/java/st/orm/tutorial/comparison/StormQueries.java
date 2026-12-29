package st.orm.tutorial.comparison;

import static st.orm.Operator.EQUALS;
import static st.orm.Operator.GREATER_THAN;
import static st.orm.Operator.GREATER_THAN_OR_EQUAL;
import static st.orm.Operator.LESS_THAN_OR_EQUAL;
import static st.orm.template.Predicates.where;
import static st.orm.template.Transactions.transaction;

import java.util.List;
import java.util.stream.IntStream;
import st.orm.Data;
import st.orm.Projected;
import st.orm.ProjectionOf;
import st.orm.Scrollable;
import st.orm.repository.EntityRepository;
import st.orm.template.ORMTemplate;

/**
 * The queries of the storm-benchmarks suite in Java, one method per workload under the name it has there. The suite
 * itself runs Storm from Kotlin; the landing page of orm.st shows this text when the visitor reads the site in Java.
 * {@code StormQueriesTest} runs every method and applies the result checks of the suite.
 */
class StormQueries {

    private final ORMTemplate orm;
    private final EntityRepository<Visit, Long> visits;
    private final EntityRepository<Pet, Long> pets;
    private final EntityRepository<Owner, Long> owners;
    private final EntityRepository<Vet, Long> vets;

    StormQueries(ORMTemplate orm) {
        this.orm = orm;
        this.visits = orm.entity(Visit.class);
        this.pets = orm.entity(Pet.class);
        this.owners = orm.entity(Owner.class);
        this.vets = orm.entity(Vet.class);
    }

    // snippet: singleRowById
    Visit singleRowById(long id) {
        return visits.getById(id);
    }
    // end

    // snippet: joinWithMapping
    List<Pet> joinWithMapping(long base, int rows) {
        return pets.select()
                .fetch(Pet_.owner.city)
                .where(where(Pet_.id, GREATER_THAN, base).and(where(Pet_.id, LESS_THAN_OR_EQUAL, base + rows)))
                .getResultList();
    }
    // end

    // snippet: updateById
    Owner updateById(long id) {
        return transaction(tx -> {
            var owner = owners.getById(id);
            var updated = Owner_.builder(owner)
                    .telephone(Params.toggleTelephone(owner.telephone()))
                    .build();
            owners.update(updated);
            return updated;
        });
    }
    // end

    // snippet: PetRow
    @ProjectionOf(Pet.class)
    record PetRow(
        @Projected("name") String petName,
        @Projected("owner.lastName") String ownerLastName,
        @Projected("owner.city.name") String cityName
    ) implements Data {}
    // end

    // snippet: selectedColumns
    List<PetRow> selectedColumns(long cityId) {
        return pets.select(PetRow.class)
                .where(Pet_.owner.city.id, EQUALS, cityId)
                .getResultList();
    }
    // end

    // snippet: batchInsert
    List<Long> batchInsert(int base) {
        var newVisits = IntStream.range(0, Dataset.BATCH_SIZE)
                .mapToObj(i -> Visit_.builder()
                        .pet(Params.petIdForBatch(base, i))
                        .visitDate(Dataset.visitDate(base + i))
                        .description(Dataset.visitDescription(base + i))
                        .build())
                .toList();
        return transaction(tx -> visits.insertAndFetchIds(newVisits));
    }
    // end

    // snippet: objectGraph
    List<OwnerView> objectGraph(long cityId) {
        return owners.select(OwnerView.class)
                .where(Owner_.city.id, EQUALS, cityId)
                .orderBy(Owner_.id)
                .getResultList();
    }
    // end

    // snippet: manyToMany
    List<VetView> manyToMany(long cityId) {
        return vets.select(VetView.class)
                .where(Vet_.city.id, EQUALS, cityId)
                .orderBy(Vet_.id)
                .getResultList();
    }
    // end

    // snippet: keyset
    List<Pet> keyset(long cursor) {
        return pets.select()
                .fetch(Pet_.owner.city)
                .scroll(Scrollable.of(Pet_.id, Dataset.PAGE_SIZE).after(cursor))
                .content();
    }
    // end

    // snippet: dynamic
    List<PetRow> dynamic(Params.DynamicFilter filter) {
        var query = pets.select(PetRow.class)
                .where(Pet_.owner.city.id, EQUALS, filter.cityId());
        if (filter.byDate()) {
            query = query.where(Pet_.birthDate, GREATER_THAN_OR_EQUAL, filter.minBirthDate());
        }
        if (filter.byType()) {
            query = query.where(Pet_.type.id, EQUALS, filter.typeId());
        }
        return query.getResultList();
    }
    // end

    // snippet: multiStatement
    Long multiStatement(long petId) {
        return transaction(tx -> {
            var visit = Visit_.builder()
                    .pet(petId)
                    .visitDate(Dataset.visitDate(petId))
                    .description(Dataset.visitDescription(petId))
                    .build();
            var id = visits.insertAndFetchId(visit);
            visits.update(Visit_.builder(visit).id(id).description(visit.description() + " (rechecked)").build());
            return id;
        });
    }
    // end

    // snippet: graphInsert
    List<Long> graphInsert(List<Params.GraphInsert> graphs) {
        return transaction(tx -> {
            var visits = graphs.stream().map(graph -> {
                int seed = graph.seed();
                var owner = Owner_.builder()
                        .firstName(Dataset.firstName(seed))
                        .lastName(Dataset.lastName(seed))
                        .address(Dataset.address(seed))
                        .telephone(Dataset.telephone(seed))
                        .city(graph.cityId())
                        .build();
                var pet = Pet_.builder()
                        .name(Dataset.petName(seed))
                        .birthDate(Dataset.petBirthDate(seed))
                        .type(graph.typeId())
                        .owner(owner)
                        .build();
                return Visit_.builder()
                        .pet(pet)
                        .visitDate(Dataset.visitDate(seed))
                        .description(Dataset.visitDescription(seed))
                        .build();
            }).toList();
            return orm.writeSet().insertAndFetchIds(visits);
        });
    }
    // end
}
