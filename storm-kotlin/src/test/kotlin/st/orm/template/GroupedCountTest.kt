package st.orm.template

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import st.orm.Metamodel
import st.orm.template.model.Owner
import st.orm.template.model.Pet
import st.orm.test.SqlCapture
import st.orm.test.StormTest

/**
 * A count reads only what decides how many rows there are. A record in the select list does not, and a template in Kotlin
 * names it by its [kotlin.reflect.KClass].
 */
@StormTest(scripts = ["/data.sql"])
internal class GroupedCountTest {

    private val owner = Metamodel.of<Pet, Owner>(Pet::class.java, "owner")

    data class OwnerPetCount(val owner: Owner, val petCount: Long)

    @Test
    fun `a grouped query should be counted without the record it selects`(orm: ORMTemplate, capture: SqlCapture) {
        val query = orm.entity(Pet::class)
            .select(OwnerPetCount::class) { "${Owner::class}, COUNT(*)" }
            .groupBy(owner)
        val groups = query.resultList.size
        capture.execute { query.resultCount } shouldBe groups.toLong()
        query.page(0, 2).totalCount shouldBe groups.toLong()
        val statement = capture.statements().single().statement()
        statement shouldContain "SELECT COUNT(*) AS column_1"
        statement shouldNotContain "last_name"
    }

    @Test
    fun `a record of a template should be counted by the rows of the query`(orm: ORMTemplate, capture: SqlCapture) {
        val query = orm.entity(Owner::class).select(Owner::class) { "${Owner::class}" }
        capture.execute { query.resultCount } shouldBe query.resultList.size.toLong()
        capture.statements().single().statement() shouldNotContain "column_1"
    }
}
