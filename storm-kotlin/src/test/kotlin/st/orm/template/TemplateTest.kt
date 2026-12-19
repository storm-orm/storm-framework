package st.orm.template

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.ContextConfiguration
import org.springframework.test.context.jdbc.Sql
import org.springframework.test.context.junit.jupiter.SpringExtension
import st.orm.template.Templates.sql
import st.orm.template.model.*

@ExtendWith(SpringExtension::class)
@ContextConfiguration(classes = [IntegrationConfig::class])
@Sql("/data.sql")
internal open class TemplateTest(
    @Autowired val orm: ORMTemplate,
) {

    // A template that is only SQL text

    @Test
    fun `literal template should create a Template`() {
        val template = sql { "SELECT 1" }
        template.shouldNotBeNull()
        template.shouldBeInstanceOf<Template>()
    }

    @Test
    fun `literal template should produce executable query`() {
        val template = sql { "SELECT 1" }
        val query = orm.query(template)
        val result = query.singleResult
        result.shouldNotBeNull()
    }

    @Test
    fun `literal template with full SQL should return correct results`() {
        // Use raw string to select all cities.
        val template = sql { "SELECT id, name FROM city ORDER BY id" }
        val query = orm.query(template)
        val results = query.resultList
        results shouldHaveSize 6
    }

    @Test
    fun `empty template should create a Template`() {
        val template = sql { "" }
        template.shouldNotBeNull()
        template.shouldBeInstanceOf<Template>()
    }

    // Templates.sql tests

    @Test
    fun `sql should create a Template`() {
        val template = sql { "SELECT ${t(City::class)} FROM ${t(City::class)}" }
        template.shouldNotBeNull()
        template.shouldBeInstanceOf<Template>()
    }

    @Test
    fun `sql should produce executable query returning all cities`() {
        val template = sql { "SELECT ${t(City::class)} FROM ${t(City::class)}" }
        val results = orm.query(template).getResultList(City::class)
        results shouldHaveSize 6
    }

    @Test
    fun `sql with parameter interpolation should bind values`() {
        val template = sql {
            "SELECT ${t(City::class)} FROM ${t(City::class)} WHERE ${t(Templates.column(st.orm.Metamodel.of<City, String>(City::class.java, "name")))} = ${t("Madison")}"
        }
        val results = orm.query(template).getResultList(City::class)
        results shouldHaveSize 1
        results[0].name shouldBe "Madison"
    }

    // sql { "${t()}" } tests

    @Test
    fun `template of a value should create a Template`() {
        val template = sql { "${t(42)}" }
        template.shouldNotBeNull()
        template.shouldBeInstanceOf<Template>()
    }

    @Test
    fun `template of a null value should create a Template`() {
        val template = sql { "${t(null)}" }
        template.shouldNotBeNull()
        template.shouldBeInstanceOf<Template>()
    }

    @Test
    fun `template of a entity class should create usable Template`() {
        // Wrapping a KClass is used for select clauses.
        val template = sql { "${t(City::class)}" }
        template.shouldNotBeNull()
        template.shouldBeInstanceOf<Template>()
    }

    @Test
    fun `template should nest in another template`() {
        val filter = sql { "id > ${t(2)}" }
        val upper = sql { "id < ${t(6)}" }
        val count = orm.query(sql { "SELECT COUNT(*) FROM city WHERE ${t(filter)} AND ${t(upper)}" })
            .getSingleResult(Long::class)
        count shouldBe 3
    }

    // sql { "${t()}" } tests

    @Test
    fun `nested templates should form one template`() {
        val part1 = sql { "SELECT id, name FROM city WHERE id = " }
        val part2 = sql { "${t(1)}" }
        val combined = sql { "${t(part1)}${t(part2)}" }
        combined.shouldNotBeNull()
        combined.shouldBeInstanceOf<Template>()
    }

    @Test
    fun `nested templates should produce executable query`() {
        val selectPart = sql { "SELECT id, name FROM city WHERE id = " }
        val paramPart = sql { "${t(1)}" }
        val combined = sql { "${t(selectPart)}${t(paramPart)}" }
        val query = orm.query(combined)
        val result = query.getResultList(City::class)
        result shouldHaveSize 1
        result[0].id shouldBe 1
        result[0].name shouldBe "Sun Paririe"
    }

    @Test
    fun `three nested templates should produce correct query`() {
        val prefix = sql { "SELECT id, name FROM city WHERE name = " }
        val value = sql { "${t("Madison")}" }
        val suffix = sql { " ORDER BY id" }
        val combined = sql { "${t(prefix)}${t(value)}${t(suffix)}" }
        val results = orm.query(combined).getResultList(City::class)
        results shouldHaveSize 1
        results[0].name shouldBe "Madison"
    }

    @Test
    fun `single nested template should return equivalent template`() {
        val original = sql { "SELECT 1" }
        val combined = sql { "${t(original)}" }
        combined.shouldNotBeNull()
        // Should still produce the same result.
        val result = orm.query(combined).singleResult
        result.shouldNotBeNull()
    }

    // TemplateBuilder.build() extension tests

    @Test
    fun `TemplateBuilder build should create Template`() {
        val builder: TemplateBuilder = { "SELECT ${t(City::class)} FROM ${t(City::class)}" }
        val template = builder.build()
        template.shouldNotBeNull()
        template.shouldBeInstanceOf<Template>()
    }

    @Test
    fun `TemplateBuilder build should produce query returning all cities`() {
        val builder: TemplateBuilder = { "SELECT ${t(City::class)} FROM ${t(City::class)}" }
        val results = orm.query(builder.build()).getResultList(City::class)
        results shouldHaveSize 6
    }

    // Integration: Template with orm.query(TemplateBuilder)

    @Test
    fun `query with TemplateBuilder lambda should return results`() {
        val results = orm.query { "SELECT ${t(City::class)} FROM ${t(City::class)}" }.getResultList(City::class)
        results shouldHaveSize 6
    }

    @Test
    fun `query with TemplateBuilder using parameter should filter results`() {
        val results = orm.query {
            "SELECT ${t(City::class)} FROM ${t(City::class)} WHERE ${t(Templates.column(st.orm.Metamodel.of<City, String>(City::class.java, "name")))} = ${t("Monona")}"
        }.getResultList(City::class)
        results shouldHaveSize 1
        results[0].name shouldBe "Monona"
    }

    // TemplateContext.t and TemplateContext.interpolate tests

    @Test
    fun `TemplateContext t and interpolate should produce same results`() {
        // Both t() and interpolate() should behave identically.
        val resultsViaT = orm.query { "SELECT ${t(City::class)} FROM ${t(City::class)}" }.getResultList(City::class)
        val resultsViaInterpolate = orm.query { "SELECT ${interpolate(City::class)} FROM ${interpolate(City::class)}" }.getResultList(City::class)
        resultsViaT shouldHaveSize 6
        resultsViaInterpolate shouldHaveSize 6
        resultsViaT.map { it.id }.sorted() shouldBe resultsViaInterpolate.map { it.id }.sorted()
    }
}
