/*
 * Copyright 2024 - 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package st.orm.template

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import st.orm.Metamodel
import st.orm.Operator
import st.orm.Operator.BETWEEN
import st.orm.Operator.EQUALS
import st.orm.Operator.IN
import st.orm.Operator.IS_NOT_NULL
import st.orm.Operator.IS_NULL
import st.orm.Operator.NOT_EQUALS
import st.orm.Operator.NOT_IN
import st.orm.Ref
import st.orm.core.template.impl.Elements
import st.orm.template.model.City
import st.orm.template.model.Owner
import st.orm.test.StormTest

/**
 * `compare` and `compareRef` create a predicate from an operator of each kind, a custom one included.
 */
@StormTest(scripts = ["/data.sql"])
internal class OperatorKindTest {

    private val firstName = Metamodel.of<Owner, String>(Owner::class.java, "firstName")
    private val lastName = Metamodel.of<Owner, String>(Owner::class.java, "lastName")
    private val id = Metamodel.of<Owner, Int>(Owner::class.java, "id")
    private val city = Metamodel.of<Owner, City>(Owner::class.java, "address.city")

    private val equalsIgnoringCase = Operator.Comparison { column, placeholders -> "LOWER($column) = LOWER(${placeholders[0]})" }

    @Test
    fun `compare takes the values of each kind`(orm: ORMTemplate) {
        val owners = orm.entity(Owner::class)
        owners.select().where(lastName.compare(IS_NOT_NULL)).resultList shouldHaveSize 10
        owners.select().where(lastName.compare(equalsIgnoringCase, "DAVIS")).resultList shouldHaveSize 2
        owners.select().where(id.compare(BETWEEN, 2, 4)).resultList shouldHaveSize 3
        owners.select().where(id.compare(IN, listOf(1, 2))).resultList shouldHaveSize 2
        owners.select().where(firstName.compare(NOT_EQUALS, lastName)).resultList shouldHaveSize 10
    }

    @Test
    fun `compareRef takes a comparison and a membership`(orm: ORMTemplate) {
        val owners = orm.entity(Owner::class)
        val madison: Ref<City> = Ref.of(City::class.java, 2)
        val sunPrairie: Ref<City> = Ref.of(City::class.java, 1)
        owners.select().where(city.compareRef(NOT_EQUALS, madison)).resultList shouldHaveSize 6
        owners.select().where(city.compareRef(NOT_IN, listOf(madison, sunPrairie))).resultList shouldHaveSize 5
    }

    @Test
    fun `template elements take no value or one value`() {
        Templates.where(lastName, IS_NULL).shouldBeInstanceOf<Elements.Where>()
        Templates.where(lastName, EQUALS, "Davis").shouldBeInstanceOf<Elements.Where>()
    }
}
