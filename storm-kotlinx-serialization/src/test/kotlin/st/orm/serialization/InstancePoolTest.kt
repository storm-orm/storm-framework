package st.orm.serialization

import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.doubles.shouldBeLessThan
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
import st.orm.StormConfig.JSON_INSTANCE_POOL_SIZE
import java.util.IdentityHashMap
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import kotlin.random.Random

/**
 * Runs the given block with the instance pool configured for the given number of detached refs, and leaves the
 * pool as it is without configuration.
 */
internal fun <R> withInstancePoolSize(size: Int, block: () -> R): R {
    System.setProperty(JSON_INSTANCE_POOL_SIZE, size.toString())
    InstancePool.configure()
    try {
        return block()
    } finally {
        System.clearProperty(JSON_INSTANCE_POOL_SIZE)
        InstancePool.configure()
    }
}

/**
 * The table of detached refs at the size of a large value: refs that repeat share one instance when their ids are
 * consecutive and, nearly always, when their ids are spread. Its size comes from configuration.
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
    fun `a pool configured for more refs holds one ref for nearly every one of many pets with spread ids`() {
        val random = Random(42)
        val pets = spreadIds(60_000, random)
        val text = visits(repeated(pets, 10, random))
        instances(json.decodeFromString(visits, text).map { it.pet }).toDouble() / pets.size shouldBeGreaterThan 1.5
        withInstancePoolSize(250_000) {
            InstancePool.refSlots() shouldBe 262_144
            instances(json.decodeFromString(visits, text).map { it.pet }).toDouble() / pets.size shouldBeLessThan 1.05
        }
        InstancePool.refSlots() shouldBe InstancePool.REF_SLOTS
    }

    @Test
    fun `the configured size is rounded up to a power of two between one group and the largest table`() {
        withInstancePoolSize(1) { InstancePool.refSlots() shouldBe InstancePool.GROUP }
        withInstancePoolSize(1_000) { InstancePool.refSlots() shouldBe 1_024 }
        withInstancePoolSize(65_536) { InstancePool.refSlots() shouldBe 65_536 }
        withInstancePoolSize(Int.MAX_VALUE) { InstancePool.refSlots() shouldBe InstancePool.MAX_REF_SLOTS }
    }

    @Test
    fun `a pool of size zero, or less, holds nothing`() {
        val shared = InstancePool.unloadedRef(Pet::class.java, 7)
        InstancePool.unloadedRef(Pet::class.java, 7) shouldBeSameInstanceAs shared
        for (size in listOf(0, -1)) {
            withInstancePoolSize(size) {
                InstancePool.refSlots() shouldBe 0
                val first = InstancePool.unloadedRef(Pet::class.java, 7)
                InstancePool.unloadedRef(Pet::class.java, 7) shouldNotBeSameInstanceAs first
                InstancePool.unloadedRef(Pet::class.java, 7) shouldBe first
                InstancePool.release()
            }
        }
    }

    @Test
    fun `a pool of one group holds the refs that joined it last`() {
        withInstancePoolSize(InstancePool.GROUP) {
            val refs = (1..InstancePool.GROUP + 1).map { InstancePool.unloadedRef(Pet::class.java, it) }
            (2..InstancePool.GROUP + 1).forEach { InstancePool.unloadedRef(Pet::class.java, it) shouldBeSameInstanceAs refs[it - 1] }
            InstancePool.unloadedRef(Pet::class.java, 1) shouldNotBeSameInstanceAs refs[0]
        }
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
