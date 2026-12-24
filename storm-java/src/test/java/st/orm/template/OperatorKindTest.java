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
package st.orm.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static st.orm.Operator.BETWEEN;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IN;
import static st.orm.Operator.IS_NOT_NULL;
import static st.orm.Operator.IS_NULL;
import static st.orm.Operator.NOT_EQUALS;
import static st.orm.Operator.NOT_IN;
import static st.orm.template.Predicates.where;
import static st.orm.template.Predicates.whereRef;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.PersistenceException;
import st.orm.Ref;
import st.orm.repository.EntityRepository;
import st.orm.template.model.City;
import st.orm.template.model.Owner;
import st.orm.template.model.Owner_;

/**
 * Each kind of operator takes its own number of values in {@code where}, {@code whereRef}, {@code having}, the
 * predicates built as values and the template elements.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@SpringBootTest
@Sql("/data.sql")
public class OperatorKindTest {

    @Autowired
    private ORMTemplate orm;

    private EntityRepository<Owner, Integer> owners() {
        return orm.entity(Owner.class);
    }

    private QueryBuilder<Owner, Long, Integer> ownerGroups() {
        return owners().selectCount().groupBy(Owner_.id);
    }

    @Test
    public void whereTakesTheValuesOfEachKind() {
        assertEquals(10, owners().select().where(Owner_.lastName, IS_NOT_NULL).getResultCount());
        assertEquals(0, owners().select().where(Owner_.lastName, IS_NULL).getResultCount());
        assertEquals(2, owners().select().where(Owner_.lastName, EQUALS, "Davis").getResultCount());
        assertEquals(3, owners().select().where(Owner_.id, BETWEEN, 2, 4).getResultCount());
        assertEquals(2, owners().select().where(Owner_.id, IN, List.of(1, 2)).getResultCount());
        assertEquals(8, owners().select().where(Owner_.id, NOT_IN, List.of(1, 2)).getResultCount());
        assertEquals(10, owners().select().where(Owner_.firstName, NOT_EQUALS, Owner_.lastName).getResultCount());
    }

    @Test
    public void whereBuilderTakesTheValuesOfEachKind() {
        assertEquals(2, owners().select()
                .where(it -> it.where(Owner_.lastName, IS_NOT_NULL)
                        .and(it.where(Owner_.id, BETWEEN, 2, 4))
                        .and(it.where(Owner_.id, IN, List.of(1, 2, 3)))
                        .and(it.where(Owner_.firstName, NOT_EQUALS, Owner_.lastName)))
                .getResultCount());
    }

    @Test
    public void whereRefTakesAComparisonAndAMembership() {
        Ref<City> madison = Ref.of(City.class, 2);
        Ref<City> sunPrairie = Ref.of(City.class, 1);
        assertEquals(4, owners().select().whereRef(Owner_.address.city, EQUALS, madison).getResultCount());
        assertEquals(6, owners().select().whereRef(Owner_.address.city, NOT_EQUALS, madison).getResultCount());
        assertEquals(5, owners().select()
                .whereRef(Owner_.address.city, IN, List.of(madison, sunPrairie)).getResultCount());
        assertEquals(5, owners().select()
                .whereRef(Owner_.address.city, NOT_IN, List.of(madison, sunPrairie)).getResultCount());
        assertEquals(4, owners().select()
                .where(it -> it.whereRef(Owner_.address.city, EQUALS, madison)
                        .and(it.whereRef(Owner_.address.city, IN, List.of(madison, sunPrairie))))
                .getResultCount());
    }

    @Test
    public void havingTakesTheValuesOfEachKind() {
        assertEquals(10, ownerGroups().having(Owner_.id, IS_NOT_NULL).getResultList().size());
        assertEquals(1, ownerGroups().having(Owner_.id, EQUALS, 1).getResultList().size());
        assertEquals(3, ownerGroups().having(Owner_.id, BETWEEN, 2, 4).getResultList().size());
        assertEquals(2, ownerGroups().having(Owner_.id, IN, List.of(1, 2)).getResultList().size());
        assertEquals(10, owners().selectCount().groupBy(Owner_.firstName, Owner_.lastName)
                .having(Owner_.firstName, NOT_EQUALS, Owner_.lastName).getResultList().size());
    }

    @Test
    public void predicatesTakeTheValuesOfEachKind() {
        Ref<City> madison = Ref.of(City.class, 2);
        Ref<City> sunPrairie = Ref.of(City.class, 1);
        assertEquals(10, owners().count(where(Owner_.lastName, IS_NOT_NULL)));
        assertEquals(2, owners().count(where(Owner_.lastName, EQUALS, "Davis")));
        assertEquals(3, owners().count(where(Owner_.id, BETWEEN, 2, 4)));
        assertEquals(2, owners().count(where(Owner_.id, IN, List.of(1, 2))));
        assertEquals(10, owners().count(where(Owner_.firstName, NOT_EQUALS, Owner_.lastName)));
        assertEquals(6, owners().count(whereRef(Owner_.address.city, NOT_EQUALS, madison)));
        assertEquals(5, owners().count(whereRef(Owner_.address.city, NOT_IN, List.of(madison, sunPrairie))));
    }

    @Test
    public void aNullValueIsRefused() {
        var exception = assertThrows(PersistenceException.class, () -> where(Owner_.lastName, EQUALS, (String) null));
        assertEquals("Null value not allowed.", exception.getCause().getMessage());
        exception = assertThrows(PersistenceException.class, () -> where(Owner_.id, BETWEEN, 1, (Integer) null));
        assertEquals("Null value not allowed.", exception.getCause().getMessage());
        exception = assertThrows(PersistenceException.class,
                () -> whereRef(Owner_.address.city, EQUALS, (Ref<City>) null));
        assertEquals("Null value not allowed.", exception.getCause().getMessage());
        exception = assertThrows(PersistenceException.class,
                () -> owners().select().where(Owner_.lastName, EQUALS, (String) null).getResultCount());
        assertEquals("Null value not allowed.", exception.getCause().getMessage());
        exception = assertThrows(PersistenceException.class,
                () -> ownerGroups().having(Owner_.id, BETWEEN, 1, (Integer) null).getResultList());
        assertEquals("Null value not allowed.", exception.getCause().getMessage());
    }

    @Test
    public void templateElementsTakeTheValuesOfEachKind() {
        assertNotNull(Templates.where(Owner_.lastName, IS_NULL));
        assertNotNull(Templates.where(Owner_.lastName, EQUALS, "Davis"));
        assertNotNull(Templates.where(Owner_.id, BETWEEN, 2, 4));
        assertNotNull(Templates.where(Owner_.id, IN, List.of(1, 2)));
    }
}
