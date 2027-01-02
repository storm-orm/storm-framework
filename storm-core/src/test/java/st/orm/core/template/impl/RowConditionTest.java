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
import static st.orm.Metamodel.outer;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.GREATER_THAN;
import static st.orm.Operator.IN;
import static st.orm.core.template.TemplateString.raw;
import static st.orm.core.template.TemplateString.wrap;
import static st.orm.core.template.Templates.alias;
import static st.orm.core.template.Templates.bindVar;
import static st.orm.core.template.Templates.column;
import static st.orm.core.template.Templates.param;
import static st.orm.core.template.Templates.subquery;
import static st.orm.core.template.Templates.unsafe;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import st.orm.Data;
import st.orm.Match;
import st.orm.Metamodel;
import st.orm.Ref;
import st.orm.SqlFunction;
import st.orm.core.model.City;
import st.orm.core.model.Owner;
import st.orm.core.model.Pet;
import st.orm.core.model.Pet_;
import st.orm.core.model.Visit_;
import st.orm.core.template.TemplateString;
import st.orm.core.template.impl.Elements.Expression;
import st.orm.core.template.impl.Elements.ObjectExpression;
import st.orm.core.template.impl.Elements.PathExpression;
import st.orm.core.template.impl.Elements.PositionExpression;
import st.orm.core.template.impl.Elements.RankingExpression;
import st.orm.core.template.impl.Elements.SearchExpression;
import st.orm.core.template.impl.Elements.TemplateExpression;
import st.orm.core.template.impl.Elements.Where;
import st.orm.core.template.impl.PredicateNode.Scope;
import st.orm.core.template.impl.PredicateNode.Search;
import st.orm.core.template.impl.PredicateNode.Term;

/**
 * The conditions of an UPDATE or DELETE of a pet that name the columns of a pet alone, and those that do not: the
 * statement tests the first on the row it writes, and the others in a subquery.
 */
public class RowConditionTest {

    private static final Ref<Owner> OWNER = Ref.of(Owner.class, 1);
    private static final Ref<Pet> PET = Ref.of(Pet.class, 1);

    private static boolean isOnRow(boolean joined, Where condition) {
        var split = RowCondition.split(Pet.class, joined, List.of(condition));
        assertEquals(1, split.row().size() + split.related().size());
        return split.related().isEmpty();
    }

    private static void assertOnRow(boolean expected, Expression expression) {
        assertEquals(expected, isOnRow(false, new Where(expression, null)));
        assertEquals(expected, isOnRow(true, new Where(expression, null)));
    }

    private static void assertOnRow(boolean expected, TemplateString template) {
        assertOnRow(expected, new TemplateExpression(template));
        assertOnRow(expected, new TemplateExpression(template, new Term(template, false)));
    }

    private static ObjectExpression comparison(Metamodel<?, ?> path) {
        return new ObjectExpression(path, EQUALS, 1);
    }

    @Test
    public void aComparisonNamesTheRowByItsPath() {
        assertOnRow(true, comparison(Pet_.name));
        assertOnRow(true, comparison(Pet_.owner));
        assertOnRow(true, comparison(Pet_.owner.id));
        assertOnRow(true, comparison(SqlFunction.<String>of("upper").apply(Pet_.name)));
        assertOnRow(false, comparison(Pet_.owner.lastName));
        assertOnRow(false, comparison(Pet_.owner.address.city.id));
        assertOnRow(false, comparison(Visit_.pet.name));
        assertOnRow(false, comparison(outer(Pet_.name)));
    }

    @Test
    public void aComparisonWithoutAPathNamesTheRowByTheKeyOfTheTable() {
        assertOnRow(true, new ObjectExpression(1));
        assertOnRow(true, new ObjectExpression(PET));
        assertOnRow(true, new ObjectExpression(new Pet(1, "Leo", null, null, null)));
        assertOnRow(true, new ObjectExpression(IN, List.of(1, 2)));
        assertOnRow(true, new ObjectExpression(IN, new Object[] {PET, 2}));
        assertOnRow(true, new ObjectExpression(IN, Arrays.asList(1, null)));
        assertOnRow(false, new ObjectExpression(OWNER));
        assertOnRow(false, new ObjectExpression(new City(1, "Madison")));
        assertOnRow(false, new ObjectExpression(IN, List.of(PET, OWNER)));
    }

    @Test
    public void aComparisonOfTwoColumnsNamesTheRowByBoth() {
        assertOnRow(true, new PathExpression(Pet_.id, GREATER_THAN, Pet_.owner.id));
        assertOnRow(false, new PathExpression(Pet_.name, EQUALS, Pet_.owner.lastName));
        assertOnRow(false, new PathExpression(Pet_.owner.lastName, EQUALS, Pet_.name));
        assertOnRow(false, new PathExpression(Pet_.name, EQUALS, outer(Pet_.name)));
    }

    @Test
    public void aDerivedComparisonNamesTheRowByTheComparisonItDerivesFrom() {
        assertOnRow(true, new RankingExpression(comparison(Pet_.name)));
        assertOnRow(false, new RankingExpression(comparison(Pet_.owner.lastName)));
        assertOnRow(true, new PositionExpression(comparison(Pet_.name)));
        assertOnRow(false, new PositionExpression(comparison(Pet_.owner.lastName)));
    }

    @Test
    public void aSearchNamesTheRowByAllItsFields() {
        var name = new Match.Anywhere<>(Pet_.name, 3, null);
        var lastName = new Match.Anywhere<>(Pet_.owner.lastName, 3, null);
        assertOnRow(true, new SearchExpression(name, "leo"));
        assertOnRow(false, new SearchExpression(lastName, "leo"));
        assertOnRow(true, search(name));
        assertOnRow(false, search(name, lastName));
        // A field that no word reaches is matched by its fallback, which may name another column.
        assertOnRow(true, search(new Match.Anywhere<>(Pet_.name, 3, new Match.Prefix<>(Pet_.name, 1, true, null))));
        assertOnRow(false, search(new Match.Anywhere<>(Pet_.name, 3, new Match.Prefix<>(Pet_.owner.lastName, 1, true, null))));
        assertOnRow(true, new TemplateExpression(TemplateString.EMPTY, new Scope(new Term(wrap(comparison(Pet_.name)), true))));
        assertOnRow(false, new TemplateExpression(TemplateString.EMPTY, new Scope(new Term(wrap(comparison(Pet_.owner.lastName)), true))));
    }

    private static TemplateExpression search(Match<?>... fields) {
        var search = new Search(List.of("leo"), "leo", List.of(fields), false);
        return new TemplateExpression(search.toTemplate(), search);
    }

    /** Asserts that a condition names the row, unless the statement names another table as well. */
    private static void assertOnRowAlone(TemplateString template) {
        for (var expression : List.of(new TemplateExpression(template), new TemplateExpression(template, new Term(template, false)))) {
            assertEquals(true, isOnRow(false, new Where(expression, null)));
            assertEquals(false, isOnRow(true, new Where(expression, null)));
        }
    }

    @Test
    public void aTemplateWithTextNamesTheRowByItsValuesWhereTheStatementNamesNoOtherTable() {
        assertOnRowAlone(raw("\0 > \0", Pet_.name, "Leo"));
        assertOnRowAlone(raw("\0 IS NOT DISTINCT FROM \0", Pet_.name, null));
        assertOnRowAlone(raw("\0.name = \0", Pet.class, param("Leo")));
        assertOnRowAlone(raw("\0.name = 'Leo'", alias(Pet.class)));
        assertOnRowAlone(raw("\0 = 'Leo'", column(Pet_.name)));
        assertOnRowAlone(raw("\0 = \0", Pet_.name, bindVar(new BindVarsImpl(), Data::toString)));
        assertOnRow(false, raw("\0 > \0", Pet_.owner.lastName, "Leo"));
        assertOnRow(false, raw("\0.last_name = \0", Owner.class, "Davis"));
        assertOnRow(false, raw("\0.last_name = 'Davis'", alias(Owner.class)));
        assertOnRow(false, raw("\0 = 'Davis'", column(Pet_.owner.lastName)));
        assertOnRow(false, raw("\0", comparison(Pet_.owner.lastName)));
        assertOnRow(false, raw("\0", OWNER));
        assertOnRow(false, raw("\0", new City(1, "Madison")));
        assertOnRow(false, raw("EXISTS (\0)", subquery(TemplateString.of("SELECT 1"), true)));
    }

    @Test
    public void aTemplateWithoutTextNamesTheRowByItsValue() {
        assertOnRow(true, raw("\0", comparison(Pet_.name)));
        assertOnRow(true, raw("\0", PET));
    }

    @Test
    public void aNameWrittenByHandNamesTheRowWhereTheStatementNamesNoOtherTable() {
        for (var text : List.of("name = 'Leo'", "\"name\" = 'Leo'", "p.name = 'Leo'", "\"p\".name = 'Leo'", "o1.name = 'Leo'",
                "[p] .name = 'Leo'", "id IN (SELECT pet_id FROM visit)", "birth_date < CURRENT_DATE")) {
            for (var template : List.of(TemplateString.of(text), wrap(unsafe(text)))) {
                var condition = new Where(new TemplateExpression(template), null);
                assertEquals(true, isOnRow(false, condition), text);
                assertEquals(false, isOnRow(true, condition), text);
                // Next to a condition that reaches the rows through another table, the name may be one of that table.
                var split = RowCondition.split(Pet.class, false, List.of(condition, new Where(comparison(Pet_.owner.lastName), null)));
                assertEquals(2, split.related().size(), text);
            }
        }
    }

    @Test
    public void theOperandsOfAConditionJoinedByAndAreSetApart() {
        var row = new Term(wrap(comparison(Pet_.name)), true);
        var related = new Term(wrap(comparison(Pet_.owner.lastName)), true);
        var and = PredicateNode.and(List.of(related, row, related));
        var split = RowCondition.split(Pet.class, false, List.of(new Where(new TemplateExpression(and.toTemplate(), and), null)));
        assertEquals(List.of(row), split.row().stream().map(RowConditionTest::predicate).toList());
        assertEquals(List.of(PredicateNode.and(List.of(related, related))), split.related().stream().map(RowConditionTest::predicate).toList());
        var or = PredicateNode.or(List.of(related, row));
        split = RowCondition.split(Pet.class, false, List.of(new Where(new TemplateExpression(or.toTemplate(), or), null)));
        assertEquals(List.of(), split.row());
        assertEquals(List.of(or), split.related().stream().map(RowConditionTest::predicate).toList());
    }

    private static PredicateNode predicate(Where where) {
        return ((TemplateExpression) where.expression()).predicate();
    }

    @Test
    public void bindVariablesNameTheRowByTheirKey() {
        assertEquals(true, isOnRow(true, new Where(null, new BindVarsImpl())));
        assertEquals(true, isOnRow(true, new Where(null, new BindVarsImpl(), Pet_.id)));
        assertEquals(false, isOnRow(true, new Where(null, new BindVarsImpl(), Pet_.owner.address.city)));
    }
}
