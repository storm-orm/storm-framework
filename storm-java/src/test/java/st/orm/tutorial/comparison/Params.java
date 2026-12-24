package st.orm.tutorial.comparison;

import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;

/** The parameters of the storm-benchmarks suite: every call takes the next one of a fixed sequence. */
final class Params {

    private long visitCounter;
    private long cityCounter;
    private long batchCounter;
    private long windowCounter;
    private long ownerCounter;
    private long keysetCounter;
    private long dynamicCounter;
    private long multiCounter;
    private long graphCounter;

    long nextVisitId() {
        return (visitCounter++ % Dataset.VISITS) + 1;
    }

    long nextCityId() {
        return (cityCounter++ % Dataset.CITIES) + 1;
    }

    int nextBatchBase() {
        return (int) ((batchCounter++ * Dataset.BATCH_SIZE) % Dataset.PETS);
    }

    static long petIdForBatch(int batchBase, int offset) {
        return ((batchBase + offset) % Dataset.PETS) + 1;
    }

    long nextWindowBase(int rows) {
        return (windowCounter++ * rows) % (Dataset.PETS - rows + 1);
    }

    long nextOwnerId() {
        return (ownerCounter++ % Dataset.OWNERS) + 1;
    }

    long nextKeysetCursor() {
        return (keysetCounter++ * Dataset.PAGE_SIZE) % (Dataset.PETS - Dataset.PAGE_SIZE);
    }

    /** The city is always filtered on; the date and the type take turns, the first call has neither. */
    DynamicFilter nextDynamicFilter() {
        long n = dynamicCounter++;
        int combination = (int) (n % 4);
        return new DynamicFilter((n % Dataset.CITIES) + 1, combination == 1 || combination == 3, combination >= 2,
                Dataset.DYNAMIC_MIN_BIRTH_DATE, (n % Dataset.PET_TYPES) + 1);
    }

    long nextMultiPetId() {
        return (multiCounter++ % Dataset.PETS) + 1;
    }

    GraphInsert nextGraphInsert() {
        long n = graphCounter++;
        return new GraphInsert((n % Dataset.CITIES) + 1, (n % Dataset.PET_TYPES) + 1, (int) (n % Dataset.OWNERS) + 1);
    }

    List<GraphInsert> nextGraphInserts() {
        return Stream.generate(this::nextGraphInsert).limit(Dataset.GRAPH_SIZE).toList();
    }

    record DynamicFilter(long cityId, boolean byDate, boolean byType, LocalDate minBirthDate, long typeId) {
    }

    record GraphInsert(long cityId, long typeId, int seed) {
    }

    static String toggleTelephone(String current) {
        return (current.startsWith("555") ? "666" : "555") + current.substring(3);
    }
}
