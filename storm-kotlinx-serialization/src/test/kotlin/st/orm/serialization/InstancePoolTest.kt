package st.orm.serialization

import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.shouldBe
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
 * consecutive and, nearly always, when their ids are spread.
 */
internal class InstancePoolTest {

    @Serializable
    data class Pet(
        @PK val id: Int = 0,
        val name: String,
    ) : Entity<Int>

    @Serializable
    data class Visit(
        @PK val id: Int = 0,
        @Contextual val pet: Ref<Pet>,
    ) : Entity<Int>

    private val json = Json { serializersModule = StormSerializersModule() }

    private val visits = ListSerializer(Visit.serializer())

    @BeforeEach
    fun startWithAnEmptyTable() {
        InstancePool.release()
    }

    /** Returns distinct ids spread over a large table, as the pets of one clinic are. */
    private fun spreadIds(count: Int, random: Random): List<Int> = generateSequence { random.nextInt(1, 50_000_000) }.distinct().take(count).toList()

    /** Returns the given ids, each the given number of times, in a random order. */
    private fun repeated(ids: List<Int>, times: Int, random: Random): List<Int> = List(ids.size * times) { ids[it % ids.size] }.shuffled(random)

    private fun visits(pets: List<Int>): String = pets.withIndex().joinToString(",", "[", "]") { (index, pet) -> """{"id":$index,"pet":$pet}""" }

    private fun instances(values: List<Any>): Int = IdentityHashMap<Any, Unit>().apply { values.forEach { put(it, Unit) } }.size

    @Test
    fun `many visits of pets with consecutive ids hold one ref for each pet`() {
        val random = Random(42)
        val pets = (1..60_000).toList()
        val result = json.decodeFromString(visits, visits(repeated(pets, 10, random)))
        result.size shouldBe 600_000
        instances(result.map { it.pet }) shouldBe pets.size
    }

    @Test
    fun `many visits of pets with spread ids hold little more than one ref for each pet`() {
        val random = Random(42)
        val pets = spreadIds(20_000, random)
        val result = json.decodeFromString(visits, visits(repeated(pets, 10, random)))
        instances(result.map { it.pet }).toDouble() / pets.size shouldBeLessThan 1.2
    }

    @Test
    fun `more pets than the table holds read as equal refs, each visit with its own pet`() {
        val random = Random(42)
        val pets = repeated(spreadIds(200_000, random), 3, random)
        val result = json.decodeFromString(visits, visits(pets))
        result.map { it.pet.id() } shouldBe pets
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
