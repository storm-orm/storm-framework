package st.orm.template

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.ContextConfiguration
import org.springframework.test.context.jdbc.Sql
import org.springframework.test.context.junit.jupiter.SpringExtension
import st.orm.Data
import st.orm.Entity
import st.orm.FK
import st.orm.GenerationStrategy.NONE
import st.orm.Metamodel
import st.orm.PK
import st.orm.Pageable
import st.orm.Persist
import st.orm.PersistenceException
import st.orm.Projected
import st.orm.Projection
import st.orm.ProjectionOf
import st.orm.Ref
import st.orm.Scrollable
import st.orm.TransactionIsolation.REPEATABLE_READ
import st.orm.core.template.SqlInterceptor.observe
import st.orm.repository.EntityRepository
import st.orm.repository.projection
import st.orm.repository.repository
import st.orm.template.model.Address
import st.orm.template.model.Owner
import st.orm.template.model.Pet
import st.orm.template.model.PetType
import st.orm.template.model.Vet
import st.orm.template.model.Visit
import java.time.LocalDate
import java.util.function.Supplier

@ProjectionOf(Visit::class)
internal data class VisitItem(@PK val id: Int, val visitDate: LocalDate) : Projection<Int>

@ProjectionOf(Pet::class)
internal data class PetItem(
    @PK val id: Int,
    val name: String,
    @FK val type: PetType,
    @Projected(through = Visit::class, joined = true) val visits: List<VisitItem>,
) : Projection<Int>

@ProjectionOf(Owner::class)
internal data class OwnerItem(@PK val id: Int, val firstName: String, @Projected(through = Pet::class, joined = true) val pets: List<PetItem>) : Projection<Int>

@ProjectionOf(Pet::class)
internal data class PetLabel(val name: String, @FK val type: Ref<PetType>) : Projection<Int>

@ProjectionOf(Owner::class)
internal data class OwnerWithSiblings(
    @PK val id: Int,
    val address: Address,
    val labels: List<PetLabel>,
    val pets: List<PetItem>,
) : Projection<Int> {
    /** Computed as the class is constructed, from lists that are complete by then. */
    val petCount = pets.size

    val petsByName get() = pets.sortedBy { it.name }
}

/** Projections that implement [Data] alone, which are selected rather than read through a repository. */
@ProjectionOf(Pet::class)
internal data class PetName(val name: String) : Data

@ProjectionOf(Owner::class)
internal data class OwnerWithNames(@PK val id: Int, val firstName: String, val pets: List<PetName>) : Data

/** Lists of entities, joined to the parent and read by a statement of their own. */
@ProjectionOf(Owner::class)
internal data class OwnerWithPets(@PK val id: Int, val pets: List<Pet>) : Projection<Int>

@ProjectionOf(Owner::class)
internal data class OwnerWithJoinedPets(@PK val id: Int, @Projected(through = Pet::class, joined = true) val pets: List<Pet>) : Projection<Int>

/** A view of a pet that refers to the view of its owner, which holds a list of these. */
@ProjectionOf(Pet::class)
internal data class PetView(@PK val id: Int, val name: String, @FK val owner: Ref<OwnerWithPetViews>?) : Projection<Int>

@ProjectionOf(Owner::class)
internal data class OwnerWithPetViews(@PK val id: Int, val firstName: String, val pets: List<PetView>) : Projection<Int>

/** Projections that leave their keys to the entity: a row identity, two foreign keys and a reference. */
@ProjectionOf(Owner::class)
internal data class OwnerCard(val id: Int, val firstName: String) : Projection<Int>

@ProjectionOf(Pet::class)
internal data class PetCard(val id: Int, val name: String, val type: Ref<PetType>, val owner: OwnerCard?) : Projection<Int>

/** The owners that have a pet of a type: the pets link the two. */
@ProjectionOf(PetType::class)
internal data class TypeWithOwners(val id: Int, val name: String, @Projected(through = Pet::class) val owners: List<OwnerCard>) : Projection<Int>

@ProjectionOf(PetType::class)
internal data class TypeWithJoinedOwners(val id: Int, @Projected(through = Pet::class, joined = true) val owners: List<OwnerCard>) : Projection<Int>

@ProjectionOf(Owner::class)
internal data class OwnerWithCards(val id: Int, val pets: List<PetCard>) : Projection<Int>

/** A visit that refers to a vet twice. Each list names the key it follows. */
internal data class ClinicVisit(
    @PK val id: Int = 0,
    val visitDate: LocalDate,
    @FK val vet: Vet,
    @FK val assistant: Vet?,
) : Entity<Int>

@ProjectionOf(Vet::class)
internal data class VetSummary(val id: Int, val lastName: String) : Projection<Int>

@ProjectionOf(ClinicVisit::class)
internal data class VisitSummary(val id: Int, val vet: VetSummary) : Projection<Int>

@ProjectionOf(Vet::class)
internal data class VetView(
    val id: Int,
    val lastName: String,
    @Projected("vet", through = ClinicVisit::class) val visits: List<ClinicVisit>,
    @Projected("assistant", through = ClinicVisit::class, joined = true) val assisted: List<VisitSummary>,
    @Projected("vet", through = ClinicVisit::class) val assistants: List<VetSummary>,
) : Projection<Int>

internal data class Specialty(@PK val id: Int = 0, val name: String) : Entity<Int>

internal data class VetSpecialtyKey(val vetId: Int, val specialtyId: Int)

/** A coupling table: its primary key is its two foreign keys. */
internal data class VetSpecialty(
    @PK(generation = NONE) val id: VetSpecialtyKey,
    @FK @Persist(insertable = false, updatable = false) val vet: Vet,
    @FK @Persist(insertable = false, updatable = false) val specialty: Specialty,
) : Entity<VetSpecialtyKey>

@ProjectionOf(Vet::class)
internal data class VetWithSpecialties(
    val id: Int,
    val lastName: String,
    @Projected(through = VetSpecialty::class) val specialties: List<Specialty>,
) : Projection<Int>

/** These tests run without the metamodel processor, so no type index lists the coupling table. */
@ProjectionOf(Vet::class)
internal data class VetWithUnnamedSpecialties(val id: Int, val specialties: List<Specialty>) : Projection<Int>

/** A list that does not say which of the two keys it follows. */
@ProjectionOf(Vet::class)
internal data class VetWithUnnamedVisits(val id: Int, val visits: List<VisitSummary>) : Projection<Int>

/** A pet with columns of its owner, and of the city its owner lives in. */
@ProjectionOf(Pet::class)
internal data class PetSummary(
    @Projected("name") val petName: String,
    @Projected("owner.lastName") val ownerLastName: String?,
    @Projected("owner.address.city.name") val cityName: String?,
) : Data

/** The visits of an owner, which are two foreign keys away. */
@ProjectionOf(Owner::class)
internal data class OwnerWithVisits(@PK val id: Int, @Projected("pet.owner") val visits: List<Visit>) : Projection<Int>

/** The repository of an entity returns the entity and its projections. */
internal interface OwnerRepository : EntityRepository<Owner, Int> {

    fun findItemById(id: Int): OwnerItem? = select(OwnerItem::class).where(id).optionalResult

    fun findAllWithNamesByLastName(lastName: String): List<OwnerWithNames> = select(OwnerWithNames::class)
        .where(Metamodel.of<Owner, String>(Owner::class.java, "lastName") eq lastName)
        .orderBy(Metamodel.of<Owner, String>(Owner::class.java, "firstName"))
        .resultList
}

/** A projection reads its lists from Kotlin as it does from Java. */
@ExtendWith(SpringExtension::class)
@ContextConfiguration(classes = [IntegrationConfig::class])
@Sql("/data.sql")
internal open class ProjectionListTest(
    @Autowired val orm: ORMTemplate,
) {
    private val id = Metamodel.key(Metamodel.of<OwnerItem, Int>(OwnerItem::class.java, "id"))
    private val firstName = Metamodel.of<OwnerItem, String>(OwnerItem::class.java, "firstName")
    private val statements = mutableListOf<String>()

    private fun <T> capture(block: () -> T): T {
        statements.clear()
        return observe({ statements += it.statement() }, Supplier { block() })
    }

    @Test
    fun `joined lists are read in one statement`() {
        val owners = capture { orm.projection(OwnerItem::class).findAll() }
        statements shouldHaveSize 1
        owners shouldHaveSize 10
        val jean = owners.single { it.firstName == "Jean" }
        jean.pets.map { it.name } shouldBe listOf("Samantha", "Max")
        jean.pets.first().type.name shouldBe "cat"
        jean.pets.first().visits.map { it.visitDate } shouldBe listOf(LocalDate.of(2023, 1, 1), LocalDate.of(2023, 1, 13))
        assertThrows<UnsupportedOperationException> { (jean.pets as MutableList<PetItem>).clear() }
    }

    @Test
    fun `lists are read by a statement each`() {
        val owner = capture { orm.projection<OwnerWithSiblings, Int>().getById(6) }
        // The owner and both lists, with the visits joined to the pets.
        statements shouldHaveSize 3
        owner.labels.map { it.name } shouldBe listOf("Samantha", "Max")
        owner.pets.map { it.name } shouldBe owner.labels.map { it.name }
        owner.petCount shouldBe 2
        owner.address.city?.name shouldBe "Monona"
    }

    @Test
    fun `a data class reads its lists without a repository`() {
        val id = Metamodel.of<OwnerWithNames, Int>(OwnerWithNames::class.java, "id")
        val owners = capture { orm.selectFrom(OwnerWithNames::class).orderBy(id).resultList }
        statements shouldHaveSize 2
        owners shouldHaveSize 10
        owners[5] shouldBe OwnerWithNames(6, "Jean", listOf(PetName("Samantha"), PetName("Max")))
    }

    @Test
    fun `a list holds entities`() {
        val pets = orm.entity(Pet::class).findAll().filter { it.owner?.id == 6 }.sortedBy { it.id }
        val owner = capture { orm.projection(OwnerWithPets::class).getById(6) }
        statements shouldHaveSize 2
        owner.pets shouldBe pets
        val joined = capture { orm.projection(OwnerWithJoinedPets::class).getById(6) }
        statements shouldHaveSize 1
        joined.pets shouldBe pets
    }

    @Test
    fun `the keys of a projection come from its entity`() {
        val pet = capture { orm.projection(PetCard::class).getById(7) }
        statements shouldHaveSize 1
        pet shouldBe PetCard(7, "Samantha", Ref.of(PetType::class.java, 0), OwnerCard(6, "Jean"))
        pet.type.fetch().name shouldBe "cat"
        // The record of a projection is a value of its foreign key.
        val owner = Metamodel.of<PetCard, OwnerCard>(PetCard::class.java, "owner")
        orm.projection(PetCard::class).select().where(owner eq pet.owner!!).resultList.map { it.name } shouldBe
            listOf("Samantha", "Max")
        orm.projection(OwnerCard::class).select().where(pet.owner).singleResult shouldBe pet.owner
        orm.projection(OwnerWithCards::class).getById(6).pets.first() shouldBe pet
    }

    @Test
    fun `a list goes through the coupling table it names`() {
        val vets = capture { orm.entity(Vet::class).select(VetWithSpecialties::class).resultList }.sortedBy { it.id }
        statements shouldHaveSize 2
        vets.take(3).map { vet -> vet.specialties.map { it.name } } shouldBe listOf(
            listOf(),
            listOf("radiology"),
            listOf("surgery", "dentistry"),
        )
        val exception = assertThrows<PersistenceException> {
            orm.entity(Vet::class).select(VetWithUnnamedSpecialties::class).resultList
        }
        exception.message!! shouldContain "cannot be found without the type index, which the metamodel processor writes"
    }

    @Test
    fun `a list follows the foreign key it names`() {
        val (first, second, third) = orm.entity(Vet::class).findAllById(listOf(1, 2, 3)).sortedBy { it.id }
        val date = LocalDate.of(2023, 1, 1)
        val ids = orm.entity(ClinicVisit::class).insertAndFetchIds(
            listOf(ClinicVisit(0, date, first, second), ClinicVisit(0, date, second, null), ClinicVisit(0, date, first, third)),
        )
        val vets = capture { orm.projection(VetView::class).findAllById(listOf(1, 2, 3)) }.sortedBy { it.id }
        // The vets with the visits they assisted, the visits they led, and the assistants of those.
        statements shouldHaveSize 3
        vets.map { vet -> vet.visits.map { it.id } } shouldBe listOf(listOf(ids[0], ids[2]), listOf(ids[1]), listOf())
        vets.map { vet -> vet.assisted.map { it.id to it.vet } } shouldBe listOf(
            listOf(),
            listOf(ids[0] to VetSummary(1, first.lastName)),
            listOf(ids[2] to VetSummary(1, first.lastName)),
        )
        vets.map { it.assistants } shouldBe listOf(
            listOf(VetSummary(2, second.lastName), VetSummary(3, third.lastName)),
            listOf(),
            listOf(),
        )
        val exception = assertThrows<PersistenceException> {
            orm.entity(Vet::class).select(VetWithUnnamedVisits::class).resultList
        }
        exception.message!! shouldContain "Name the one to follow: @Projected(\"vet\")."
    }

    @Test
    fun `a list goes through the type that links both sides`() {
        val types = capture { orm.entity(PetType::class).select(TypeWithOwners::class).resultList }
        statements shouldHaveSize 2
        // Jean has two cats, so the pets link her to the type twice.
        types.single { it.name == "cat" }.owners shouldBe listOf(OwnerCard(1, "Betty"), OwnerCard(6, "Jean"), OwnerCard(6, "Jean"))
        val joined = capture { orm.entity(PetType::class).select(TypeWithJoinedOwners::class).resultList }
        statements shouldHaveSize 1
        joined.associate { it.id to it.owners } shouldBe types.associate { it.id to it.owners }
    }

    @Test
    fun `a repository of the entity selects its projections`() {
        val owners = orm.repository<OwnerRepository>()
        val owner = capture { owners.findItemById(6) }
        statements shouldHaveSize 1
        owner shouldBe orm.projection(OwnerItem::class).getById(6)
        owners.findItemById(100) shouldBe null
        val names = capture { owners.findAllWithNamesByLastName("Davis") }
        statements shouldHaveSize 2
        names shouldBe orm.projection(OwnerItem::class).findAllById(listOf(1, 4))
            .sortedBy { it.firstName }
            .map { item -> OwnerWithNames(item.id, item.firstName, item.pets.map { PetName(it.name) }) }
    }

    @Test
    fun `a property reads the column its path leads to`() {
        val pets = orm.entity(Pet::class)
        val lastName = Metamodel.of<Pet, String>(Pet::class.java, "owner.lastName")
        val expected = listOf(PetSummary("Max", "Coleman", "Monona"), PetSummary("Samantha", "Coleman", "Monona"))
        val selected = capture {
            pets.select(PetSummary::class).where(lastName eq "Coleman").orderBy(Metamodel.of<Pet, String>(Pet::class.java, "name")).resultList
        }
        statements shouldHaveSize 1
        selected shouldBe expected
        // The projection is the root of the query, and its own paths select the rows.
        val ownerLastName = Metamodel.of<PetSummary, String>(PetSummary::class.java, "ownerLastName")
        val petName = Metamodel.of<PetSummary, String>(PetSummary::class.java, "petName")
        orm.selectFrom(PetSummary::class).where(ownerLastName eq "Coleman").orderBy(petName).resultList shouldBe expected
        // A pet without an owner has neither of the two.
        pets.select(PetSummary::class).resultList.single { it.ownerLastName == null } shouldBe PetSummary("Sly", null, null)
    }

    @Test
    fun `a list follows the path to its parent`() {
        val owner = capture { orm.projection<OwnerWithVisits, Int>().getById(6) }
        statements shouldHaveSize 2
        owner.visits.map { it.pet.id }.toSet() shouldBe setOf(7, 8)
    }

    @Test
    fun `views are built from each other`() {
        val pet = orm.projection(PetView::class).getById(7)
        val owner = pet.owner!!.fetch()
        owner.firstName shouldBe "Jean"
        owner.pets shouldHaveSize 2
        owner.pets.first() shouldBe pet
    }

    @Test
    fun `pages, slices and windows hold complete parents`() {
        val owners = orm.projection(OwnerItem::class)
        val all = owners.select().orderBy(id).resultList
        owners.page(Pageable.ofSize(3).sortBy(id)).content() shouldBe all.take(3)
        owners.slice(Pageable.ofSize(3).sortBy(id)).content() shouldBe all.take(3)
        owners.scroll(Scrollable.of(id, 3)).content() shouldBe all.take(3)
        owners.select().where(firstName eq "Jean").singleResult shouldBe all[5]
    }

    @Test
    fun `a widened query reads a column that the projection leaves out`() {
        val lastName = Metamodel.of<Owner, String>(Owner::class.java, "lastName")
        val owners = orm.selectFrom(OwnerWithNames::class).widen()
            .where(lastName eq "Coleman")
            .resultList
        owners shouldBe listOf(OwnerWithNames(6, "Jean", listOf(PetName("Samantha"), PetName("Max"))))
    }

    @Test
    fun `the block of a select reads a column that the projection leaves out`() {
        val ownerId = Metamodel.of<Owner, Int>(Owner::class.java, "id")
        val lastName = Metamodel.of<Owner, String>(Owner::class.java, "lastName")
        val names = listOf("Coleman", "Davis")
        val expected = orm.entity(Owner::class).findAll(lastName inList names).sortedWith(compareBy({ it.lastName }, { it.id }))
        val owners = orm.projection(OwnerItem::class).select {
            where(lastName inList names)
            orderBy(lastName, ownerId)
        }.resultList
        owners.map { it.id } shouldBe expected.map { it.id }
    }

    @Test
    fun `a property orders a complete list`() {
        val owner = orm.projection(OwnerWithSiblings::class).getById(6)
        owner.petsByName.map { it.name } shouldBe listOf("Max", "Samantha")
        owner.pets.map { it.name } shouldBe listOf("Samantha", "Max")
    }

    @Test
    fun `a flow is refused before a statement runs`() {
        val exception = capture {
            assertThrows<PersistenceException> { runBlocking { orm.projection(OwnerItem::class).select().resultFlow.toList() } }
        }
        exception.message!! shouldContain "OwnerItem.pets is a list"
        statements.shouldBeEmpty()
    }

    @Test
    fun `the model has no column for a list`() {
        orm.model(OwnerItem::class).columns.map { it.name } shouldBe listOf("id", "first_name")
    }

    @Test
    fun `lists are read in the active transaction`() {
        val owners = orm.projection(OwnerItem::class)
        val before = owners.getById(1)
        transactionBlocking(isolation = REPEATABLE_READ) {
            setRollbackOnly()
            val owner = orm.entity(Owner::class).getById(1)
            val type = orm.entity(PetType::class).getById(1)
            orm.entity(Pet::class).insert(Pet(name = "New", birthDate = LocalDate.of(2024, 1, 1), type = type, owner = owner))
            // Joined into the statement of the query, and read by a statement of their own.
            val joined = owners.getById(1)
            joined.pets.map { it.name } shouldBe listOf("Leo", "New")
            joined.pets.last().type shouldBe type
            owners.select().distinct().where(1).singleResult shouldBe joined
        }
        owners.getById(1) shouldBe before
    }
}
