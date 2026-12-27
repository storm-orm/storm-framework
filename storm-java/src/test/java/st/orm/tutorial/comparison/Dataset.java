package st.orm.tutorial.comparison;

import java.time.LocalDate;

/** The dataset of the storm-benchmarks suite, small enough for a test: the same rules, fewer rows. */
final class Dataset {

    static final int CITIES = 10;
    static final int PET_TYPES = 6;
    static final int OWNERS = 500;
    static final int PETS = 1_000;
    static final int VISITS = 3_000;
    static final int SPECIALTIES = 20;
    static final int VETS = 500;
    /** The specialties of the vets of one city together: 13 vets have none, 13 one, 12 two and 12 three. */
    static final int VET_SPECIALTIES_PER_CITY = 73;

    static final int BATCH_SIZE = 100;
    static final int PAGE_SIZE = 20;
    static final int GRAPH_SIZE = 20;

    static final LocalDate PET_EPOCH = LocalDate.of(2015, 1, 1);
    static final LocalDate VISIT_EPOCH = LocalDate.of(2020, 1, 1);
    static final LocalDate DYNAMIC_MIN_BIRTH_DATE = PET_EPOCH.plusDays(500);

    /** The number of specialties of a vet, none to three. The vets of a city take each number in turn. */
    static int specialtyCount(int vetIndex) {
        return ((vetIndex - 1) / CITIES) % 4;
    }

    /** The id of a specialty of a vet, for a position below {@link #specialtyCount(int)}. The ids of a vet differ. */
    static long specialtyId(int vetIndex, int position) {
        return ((vetIndex + position * 7) % SPECIALTIES) + 1;
    }

    static String firstName(int index) {
        return "First%05d".formatted(index);
    }

    static String lastName(int index) {
        return "Last%05d".formatted(index);
    }

    static String address(int index) {
        return "%d Main Street".formatted(index);
    }

    static String telephone(int index) {
        return "555%07d".formatted(index);
    }

    static String petName(int index) {
        return "Pet%05d".formatted(index);
    }

    static LocalDate petBirthDate(int index) {
        return PET_EPOCH.plusDays(index % 3650);
    }

    static LocalDate visitDate(long index) {
        return VISIT_EPOCH.plusDays(index % 2000);
    }

    static String visitDescription(long index) {
        return "Checkup %d".formatted(index);
    }

    private Dataset() {
    }
}
