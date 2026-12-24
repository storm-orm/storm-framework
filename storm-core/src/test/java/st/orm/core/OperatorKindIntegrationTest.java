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
package st.orm.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static st.orm.Operator.BETWEEN;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IN;
import static st.orm.Operator.IS_NOT_NULL;
import static st.orm.Operator.IS_NULL;
import static st.orm.Operator.NOT_EQUALS;
import static st.orm.Operator.NOT_IN;
import static st.orm.core.template.TemplateString.raw;
import static st.orm.core.template.Templates.where;

import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.PersistenceException;
import st.orm.Ref;
import st.orm.core.model.City;
import st.orm.core.model.Owner;
import st.orm.core.model.Owner_;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.QueryBuilder;

/**
 * Each kind of operator takes its own number of values in {@code where}, {@code whereRef}, {@code having} and the
 * template elements.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class OperatorKindIntegrationTest {

    @Autowired
    private DataSource dataSource;

    private ORMTemplate orm() {
        return ORMTemplate.of(dataSource);
    }

    private QueryBuilder<Owner, Owner, Integer> owners() {
        return orm().entity(Owner.class).select();
    }

    private QueryBuilder<Owner, Long, ?> ownerGroups() {
        return orm().selectFrom(Owner.class, Long.class, raw("COUNT(*)")).groupBy(Owner_.id);
    }

    @Test
    public void whereTakesTheValuesOfEachKind() {
        assertEquals(10, owners().where(Owner_.lastName, IS_NOT_NULL).getResultCount());
        assertEquals(0, owners().where(Owner_.lastName, IS_NULL).getResultCount());
        assertEquals(2, owners().where(Owner_.lastName, EQUALS, "Davis").getResultCount());
        assertEquals(3, owners().where(Owner_.id, BETWEEN, 2, 4).getResultCount());
        assertEquals(2, owners().where(Owner_.id, IN, List.of(1, 2)).getResultCount());
        assertEquals(8, owners().where(Owner_.id, NOT_IN, List.of(1, 2)).getResultCount());
        assertEquals(10, owners().where(Owner_.firstName, NOT_EQUALS, Owner_.lastName).getResultCount());
    }

    @Test
    public void whereBuilderTakesTheValuesOfEachKind() {
        assertEquals(2, owners()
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
        assertEquals(4, owners().whereRef(Owner_.address.city, EQUALS, madison).getResultCount());
        assertEquals(6, owners().whereRef(Owner_.address.city, NOT_EQUALS, madison).getResultCount());
        assertEquals(5, owners().whereRef(Owner_.address.city, IN, List.of(madison, sunPrairie)).getResultCount());
        assertEquals(5, owners().whereRef(Owner_.address.city, NOT_IN, List.of(madison, sunPrairie)).getResultCount());
        assertEquals(4, owners()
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
    }

    @Test
    public void aNullValueIsRefused() {
        var exception = assertThrows(PersistenceException.class,
                () -> owners().where(Owner_.lastName, EQUALS, (String) null).getResultCount());
        assertEquals("Null value not allowed.", exception.getCause().getMessage());
        exception = assertThrows(PersistenceException.class,
                () -> owners().where(Owner_.id, BETWEEN, 1, (Integer) null).getResultCount());
        assertEquals("Null value not allowed.", exception.getCause().getMessage());
        exception = assertThrows(PersistenceException.class,
                () -> owners().whereRef(Owner_.address.city, EQUALS, (Ref<City>) null).getResultCount());
        assertEquals("Null value not allowed.", exception.getCause().getMessage());
        exception = assertThrows(PersistenceException.class,
                () -> ownerGroups().having(Owner_.id, EQUALS, (Integer) null).getResultList());
        assertEquals("Null value not allowed.", exception.getCause().getMessage());
    }

    @Test
    public void templateElementsTakeTheValuesOfEachKind() {
        assertEquals(10, ownersWhere(where(Owner_.lastName, IS_NOT_NULL)));
        assertEquals(2, ownersWhere(where(Owner_.lastName, EQUALS, "Davis")));
        assertEquals(3, ownersWhere(where(Owner_.id, BETWEEN, 2, 4)));
        assertEquals(2, ownersWhere(where(Owner_.id, IN, List.of(1, 2))));
    }

    private int ownersWhere(Object where) {
        return orm().query(raw("""
                SELECT \0
                FROM \0
                WHERE \0""", Owner.class, Owner.class, where))
            .getResultList(Owner.class).size();
    }
}
