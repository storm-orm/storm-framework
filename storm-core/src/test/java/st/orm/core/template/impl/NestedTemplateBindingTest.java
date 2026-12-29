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
package st.orm.core.template.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.core.template.TemplateString.raw;
import static st.orm.core.template.Templates.from;
import static st.orm.core.template.Templates.subquery;
import static st.orm.core.template.Templates.where;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import st.orm.SqlTemplateException;
import st.orm.core.model.City;
import st.orm.core.model.Owner;
import st.orm.core.model.PetType;
import st.orm.core.model.Specialty;
import st.orm.core.template.Sql;
import st.orm.core.template.SqlTemplate;
import st.orm.core.template.SqlTemplate.NamedParameter;
import st.orm.core.template.SqlTemplate.Parameter;
import st.orm.core.template.TableAliasResolver;
import st.orm.core.template.TemplateString;

/** The values of the templates inside a statement, which are bound to the statement as it was compiled once. */
class NestedTemplateBindingTest {

    /** Counts the aliases that are worked out, which a compiled statement holds already. */
    private final AtomicInteger aliases = new AtomicInteger();
    private final SqlTemplate template = SqlTemplate.PS.withTableAliasResolver((type, counter) -> {
        aliases.incrementAndGet();
        return TableAliasResolver.DEFAULT.resolveTableAlias(type, counter);
    });

    private static List<Object> values(Sql sql) {
        return sql.parameters().stream().map(Parameter::dbValue).toList();
    }

    @Test
    void nestedTemplateIsWorkedOutOnce() throws SqlTemplateException {
        assertEquals(List.of(1, 2), values(template.process(citiesOfOwners(1, 2))));
        int worked = aliases.get();
        assertTrue(worked > 0);
        assertEquals(List.of(3, 4), values(template.process(citiesOfOwners(3, 4))));
        assertEquals(worked, aliases.get());
    }

    private static TemplateString citiesOfOwners(int city, int owner) {
        return raw("SELECT \0 FROM \0 WHERE \0.id > \0 AND \0.id IN (\0)", City.class, from(City.class, false),
                City.class, city, City.class,
                subquery(raw("SELECT \0.city_id FROM \0 WHERE \0.id > \0", Owner.class, from(Owner.class, false),
                        Owner.class, owner), false));
    }

    /** A nested template is bound for its named values, as it is for its positional ones. */
    @Test
    void namedValuesOfNestedTemplateAreBound() throws SqlTemplateException {
        for (int start : List.of(1, 3)) {
            var sql = SqlTemplate.JPA.process(citiesOfOwners(start, start + 1));
            assertEquals(List.of(start, start + 1), values(sql));
            assertTrue(sql.parameters().stream().allMatch(NamedParameter.class::isInstance));
        }
    }

    /** A nested template is bound for its bind variables, which hold no value until a record is given. */
    @Test
    void bindVarsOfNestedTemplateAreBound() throws SqlTemplateException {
        for (int call = 0; call < 2; call++) {
            var sql = SqlTemplate.PS.process(raw("SELECT \0 FROM \0 WHERE \0.id IN (\0)", City.class,
                    from(City.class, false), City.class,
                    subquery(raw("SELECT \0.city_id FROM \0 WHERE \0", Owner.class, from(Owner.class, false),
                            where(SqlTemplate.PS.createBindVars())), false)));
            assertEquals(List.of(), values(sql));
            assertTrue(sql.bindVariables().isPresent());
        }
    }

    @Test
    void valuesFollowTheOrderOfTheStatementOnEveryLevel() throws SqlTemplateException {
        for (int start : List.of(1, 11)) {
            var sql = template.process(raw("SELECT \0 FROM \0 WHERE EXISTS (\0) AND EXISTS (\0) AND \0.id = \0",
                    City.class, from(City.class, false),
                    // A template without values and one with elements alone are passed over, on their own level.
                    subquery(raw("SELECT 1 FROM \0 WHERE EXISTS (\0) AND EXISTS (\0) AND \0.id = \0 AND EXISTS (\0)",
                            from(Owner.class, false),
                            subquery(raw("SELECT 1 FROM \0", from(PetType.class, false)), false),
                            subquery(raw("SELECT 1 FROM \0 WHERE \0.id = \0", from(Specialty.class, false),
                                    Specialty.class, start), false),
                            Owner.class, start + 1,
                            subquery(raw("SELECT 1"), false)), false),
                    subquery(raw("SELECT 1 FROM \0", from(PetType.class, false)), false),
                    City.class, start + 2));
            assertEquals(List.of(start, start + 1, start + 2), values(sql));
        }
    }
}
