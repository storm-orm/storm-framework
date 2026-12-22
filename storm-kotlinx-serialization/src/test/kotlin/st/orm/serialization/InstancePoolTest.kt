package st.orm.serialization

import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.kotest.matchers.types.shouldNotBeSameInstanceAs
import kotlinx.serialization.Contextual
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import st.orm.Entity
import st.orm.PK
import st.orm.Ref
import java.util.IdentityHashMap
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import kotlin.random.Random

/**
 * The table of detached refs at the size of a large value: refs that repeat share one instance when their ids are
 * spread and when there are more of them than the table starts with, and the table grows for refs that come back
 * after they left and for nothing else.
 */
internal class InstancePoolTest {

    @Serializable
    data class Pet(
        @PK val id: Int = 0,
        val name: String,
    ) : Entity<Int>

    @Serializable
    data class Vet(
        @PK val id: Int = 0,
        val name: String,
    ) : Entity<Int>

    @Serializable
    data class Visit(
        @PK val id: Int = 0,
        @Contextual val pet: Ref<Pet>,
    ) : Entity<Int>

    @Serializable
    data class Appointment(
        @PK val id: Int = 0,
        @Contextual val pet: Ref<Pet>,
        @Contextual val vet: Ref<Vet>,
    ) : Entity<Int>

    private val json = Json { serializersModule = StormSerializersModule() }

    private val visits = ListSerializer(Visit.serializer())

    private val appointments = ListSerializer(Appointment.serializer())

    @BeforeEach
    fun startWithAnEmptyTable() {
        InstancePool.release()
    }

    /** Returns distinct ids spread over a large table, as the pets of one clinic are. */
    private fun spreadIds(count: Int, random: Random): List<Int> = generateSequence { random.nextInt(1, 50_000_000) }.distinct().take(count).toList()

    /** Returns the given ids, each the given number of times, in a random order. */
    private fun repeated(ids: List<Int>, times: Int, random: Random): List<Int> = List(ids.size * times) { ids[it % ids.size] }.shuffled(random)

    private fun visits(pets: List<Int>): String = pets.withIndex().joinToString(",", "[", "]") { (index, pet) -> """{"id":$index,"pet":$pet}""" }

    /** Returns appointments of the given pets, each with one of the given number of vets. */
    private fun appointments(pets: List<Int>, vets: Int): String = pets.withIndex().joinToString(",", "[", "]") { (index, pet) -> """{"id":$index,"pet":$pet,"vet":${1 + index % vets}}""" }

    private fun instances(values: List<Any>): Int = IdentityHashMap<Any, Unit>().apply { values.forEach { put(it, Unit) } }.size

    private fun pet(id: Int): Ref<Pet> = InstancePool.unloadedRef(Pet::class.java, id)

    /** Returns the given number of pet ids whose refs fall in one group of a table of the given number of slots. */
    private fun petsOfOneGroup(slots: Int, count: Int): List<Int> {
        fun group(id: Int) = InstancePool.group(InstancePool.unloadedRefHash(Pet::class.java, id), slots)
        return generateSequence(1) { it + 1 }.filter { group(it) == group(1) }.take(count).toList()
    }

    @Test
    fun `many visits of pets with spread ids hold little more than one ref for each pet`() {
        val random = Random(42)
        val pets = spreadIds(60_000, random)
        val result = json.decodeFromString(visits, visits(repeated(pets, 10, random)))
        result.size shouldBe 600_000
        instances(result.map { it.pet }).toDouble() / pets.size shouldBeLessThan 1.1
        InstancePool.unloadedRefSlots() shouldBe InstancePool.REF_SLOTS * 4
    }

    @Test
    fun `many visits of pets with consecutive ids hold one ref for each pet`() {
        val random = Random(42)
        val pets = (1..60_000).toList()
        val result = json.decodeFromString(visits, visits(repeated(pets, 10, random)))
        instances(result.map { it.pet }) shouldBe pets.size
        InstancePool.unloadedRefSlots() shouldBe InstancePool.REF_SLOTS
    }

    @Test
    fun `more pets with consecutive ids than the table starts with hold little more than one ref for each pet`() {
        val random = Random(42)
        val pets = (1..200_000).toList()
        val refs = repeated(pets, 5, random).map { pet(it) }
        instances(refs).toDouble() / pets.size shouldBeLessThan 1.1
        InstancePool.unloadedRefSlots() shouldBe InstancePool.REF_SLOTS * 4
    }

    @Test
    fun `refs that never repeat leave the table at its size`() {
        val result = json.decodeFromString(visits, visits(spreadIds(200_000, Random(42))))
        instances(result.map { it.pet }) shouldBe 200_000
        InstancePool.unloadedRefSlots() shouldBe InstancePool.REF_SLOTS
    }

    @Test
    fun `a few refs that repeat often among many that never do leave the table at its size`() {
        val result = json.decodeFromString(appointments, appointments(spreadIds(200_000, Random(42)), 20))
        instances(result.map { it.vet }) shouldBeLessThan 30
        instances(result.map { it.pet }) shouldBe 200_000
        InstancePool.unloadedRefSlots() shouldBe InstancePool.REF_SLOTS
    }

    @Test
    fun `pets that repeat next to a few vets that repeat often hold little more than one ref for each pet`() {
        val random = Random(42)
        val pets = spreadIds(60_000, random)
        val result = json.decodeFromString(appointments, appointments(repeated(pets, 5, random), 20))
        instances(result.map { it.vet }) shouldBeLessThan 30
        instances(result.map { it.pet }).toDouble() / pets.size shouldBeLessThan 1.1
        InstancePool.unloadedRefSlots() shouldBe InstancePool.REF_SLOTS * 4
    }

    @Test
    fun `refs that crowd one group of a table with room share their instances and leave the table at its size`() {
        val crowd = petsOfOneGroup(InstancePool.REF_SLOTS, InstancePool.GROUP + 1)
        val refs = List(3 * InstancePool.WINDOW) { pet(crowd[it % crowd.size]) }
        instances(refs) shouldBe crowd.size
        InstancePool.unloadedRefSlots() shouldBe InstancePool.REF_SLOTS
    }

    @Test
    fun `a ref keeps its instance while the table grows to its largest size, where it stays`() {
        val random = Random(42)
        val regular = pet(50_000_001)
        repeated(spreadIds(200_000, random), 3, random).forEachIndexed { index, id ->
            pet(id)
            if (index % 10 == 0) pet(50_000_001) shouldBeSameInstanceAs regular
        }
        InstancePool.unloadedRefSlots() shouldBe InstancePool.MAX_REF_SLOTS
        // Refs that keep coming back right after they left find a table of the largest size as it is.
        val crowd = petsOfOneGroup(InstancePool.MAX_REF_SLOTS, InstancePool.GROUP + 1)
        val refs = List(3 * InstancePool.WINDOW) { pet(crowd[it % crowd.size]) }
        instances(refs) shouldBe crowd.size
        InstancePool.unloadedRefSlots() shouldBe InstancePool.MAX_REF_SLOTS
    }

    @Test
    fun `a table that grew starts at its first size after it was let go`() {
        val random = Random(42)
        repeated(spreadIds(60_000, random), 5, random).forEach { pet(it) }
        InstancePool.unloadedRefSlots() shouldBe InstancePool.REF_SLOTS * 4
        val before = pet(7)
        InstancePool.release()
        InstancePool.unloadedRefSlots() shouldBe InstancePool.REF_SLOTS
        pet(7) shouldNotBeSameInstanceAs before
        pet(7) shouldBe before
    }

    @Test
    fun `several threads that read large values at once read what one thread reads`() {
        val random = Random(42)
        val text = visits(repeated(spreadIds(60_000, random), 5, random))
        val expected = json.decodeFromString(visits, text)
        InstancePool.release()
        val threads = 4
        val barrier = CyclicBarrier(threads)
        val executor = Executors.newFixedThreadPool(threads)
        try {
            val results = (1..threads)
                .map {
                    executor.submit(
                        Callable {
                            barrier.await()
                            json.decodeFromString(visits, text)
                        },
                    )
                }
                .map { it.get() }
            results.forEach { it shouldBe expected }
        } finally {
            executor.shutdownNow()
        }
    }
}
