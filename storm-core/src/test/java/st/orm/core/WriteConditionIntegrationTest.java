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
import static st.orm.Metamodel.outer;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IN;
import static st.orm.core.template.SqlInterceptor.observe;
import static st.orm.core.template.TemplateString.raw;
import static st.orm.core.template.Templates.table;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.Data;
import st.orm.Match;
import st.orm.Metamodel;
import st.orm.Ref;
import st.orm.core.model.City;
import st.orm.core.model.Owner;
import st.orm.core.model.Owner_;
import st.orm.core.model.Pet;
import st.orm.core.model.PetOwnerRef;
import st.orm.core.model.PetOwnerRef_;
import st.orm.core.model.Pet_;
import st.orm.core.model.Visit;
import st.orm.core.model.Visit_;
import st.orm.core.model.polymorphic.Animal;
import st.orm.core.model.polymorphic.Cat;
import st.orm.core.model.polymorphic.Cat_;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.QueryBuilder;
import st.orm.core.template.TemplateString;
import st.orm.core.template.impl.PredicateBuilderFactory;

/**
 * Integration tests for where an UPDATE or DELETE tests its conditions: a condition on the written table on the row
 * itself, and a condition that reaches the rows through other tables in a subquery.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class WriteConditionIntegrationTest {

    private static final String OWNER_ROW = "UPDATE owner o SET telephone = ?, version = version + 1 WHERE ";
    private static final String PET_ROW = "UPDATE pet p SET name = ? WHERE ";
    private static final String PET_THROUGH_OWNER = "(p.id) IN ( SELECT p.id FROM pet p LEFT JOIN owner o ON p.owner_id = o.id WHERE ";

    @Autowired
    private DataSource dataSource;

    private ORMTemplate orm() {
        return ORMTemplate.of(dataSource);
    }

    /** A statement as it runs, with the number of rows it wrote. */
    private record Written(String statement, int rows) {}

    private static Written run(QueryBuilder<?, ?, ?> builder) {
        var statements = new ArrayList<String>();
        var rows = new int[1];
        observe(sql -> statements.add(sql.statement()), () -> rows[0] = builder.executeUpdate());
        assertEquals(1, statements.size());
        return new Written(statements.getFirst().replaceAll("\\s+", " ").trim(), rows[0]);
    }

    private Written updateOwners(Function<QueryBuilder<Owner, ?, Integer>, QueryBuilder<?, ?, ?>> conditions) {
        return run(conditions.apply(orm().entity(Owner.class).update().set(Owner_.telephone, "5550000")));
    }

    private Written updatePets(Function<QueryBuilder<Pet, ?, Integer>, QueryBuilder<?, ?, ?>> conditions) {
        return run(conditions.apply(orm().entity(Pet.class).update().set(Pet_.name, "Renamed")));
    }

    // Conditions on the written table.

    @Test
    public void testsAConditionOnAColumnOnTheRow() {
        assertEquals(new Written(OWNER_ROW + "o.last_name = ?", 2),
                updateOwners(it -> it.where(Owner_.lastName, EQUALS, "Davis")));
        assertEquals(new Written("DELETE FROM visit v WHERE v.description = ?", 4),
                run(orm().entity(Visit.class).delete().where(Visit_.description, EQUALS, "rabies shot")));
    }

    @Test
    public void testsAConditionOnAFieldOfAnInlineRecordOnTheRow() {
        assertEquals(new Written(OWNER_ROW + "o.address = ?", 1),
                updateOwners(it -> it.where(Owner_.address.address, EQUALS, "638 Cardinal Ave.")));
    }

    @Test
    public void testsAConditionOnAForeignKeyOnTheRow() {
        var expected = new Written(PET_ROW + "p.owner_id = ?", 2);
        assertEquals(expected, updatePets(it -> it.whereRef(Pet_.owner, EQUALS, Ref.of(Owner.class, 3))));
        assertEquals(expected, updatePets(it -> it.where(Pet_.owner.id, EQUALS, 3)));
        assertEquals(expected, updatePets(it -> it.where(raw("\0 = \0", Pet_.owner.id, 3))));
        assertEquals(new Written("UPDATE pet por SET name = ? WHERE por.owner_id = ?", 2),
                run(orm().entity(PetOwnerRef.class).update().set(PetOwnerRef_.name, "Renamed")
                        .where(raw("\0 = \0", PetOwnerRef_.owner.id, 3))));
    }

    @Test
    public void testsAConditionOnTheKeyOnTheRow() {
        var owner = orm().entity(Owner.class).getById(1);
        var owners = List.of(owner, orm().entity(Owner.class).getById(2));
        var expected = new Written(OWNER_ROW + "o.id = ?", 1);
        assertEquals(expected, updateOwners(it -> it.where(1)));
        assertEquals(expected, updateOwners(it -> it.where(Ref.of(Owner.class, 1))));
        assertEquals(expected, updateOwners(it -> it.where(owner)));
        assertEquals(new Written(OWNER_ROW + "o.id IN (?, ?)", 2), updateOwners(it -> it.whereId(List.of(1, 2))));
        assertEquals(new Written(OWNER_ROW + "o.id IN (?, ?)", 2),
                updateOwners(it -> it.where(predicate -> predicate.where(owners))));
    }

    @Test
    public void testsATemplateOnTheRow() {
        assertEquals(new Written(OWNER_ROW + "LENGTH(o.last_name) > ? AND o.version < 1.5", 10),
                updateOwners(it -> it.where(raw("LENGTH(\0) > \0 AND \0.version < 1.5", Owner_.lastName, 1, Owner.class))));
        // The statement names no other table, so the alias written by hand is the one of the row.
        assertEquals(new Written(OWNER_ROW + "o.last_name = 'Davis'", 2),
                updateOwners(it -> it.where(TemplateString.of("o.last_name = 'Davis'"))));
    }

    @Test
    public void testsASearchOnTheRow() {
        assertEquals(new Written(OWNER_ROW + "LOWER(o.first_name) LIKE LOWER(?) ESCAPE '!' OR LOWER(o.last_name) LIKE LOWER(?) ESCAPE '!'", 2),
                updateOwners(it -> it.where(ignore -> PredicateBuilderFactory.<Owner, Owner, Integer>search("davis", Owner_.firstName, Owner_.lastName))));
    }

    @Test
    public void writesEveryRowWithoutAWhereClause() {
        assertEquals(new Written("UPDATE pet p SET name = ?", 13), updatePets(QueryBuilder::unsafe));
    }

    // Conditions that reach the rows through other tables.

    @Test
    public void matchesTheRowsAPathReachesInASubquery() {
        assertEquals(new Written(PET_ROW + PET_THROUGH_OWNER + "o.last_name = ? )", 2),
                updatePets(it -> it.where(Pet_.owner.lastName, EQUALS, "Davis")));
        assertEquals(new Written("DELETE FROM visit v WHERE (v.id) IN ( SELECT v.id FROM visit v INNER JOIN pet p ON v.pet_id = p.id WHERE p.name = ? )", 0),
                run(orm().entity(Visit.class).delete().where(Visit_.pet.name, EQUALS, "Nobody")));
    }

    @Test
    public void setsTheConditionsOnTheWrittenTableApart() {
        var expected = new Written(PET_ROW + "p.name = ? AND " + PET_THROUGH_OWNER + "o.last_name = ? )", 1);
        assertEquals(expected, updatePets(it -> it
                .where(Pet_.owner.lastName, EQUALS, "Davis")
                .where(Pet_.name, EQUALS, "Leo")));
        // The operands of one condition joined by AND.
        assertEquals(new Written(expected.statement(), 0), updatePets(it -> it
                .where(pet -> pet.where(Pet_.owner.lastName, EQUALS, "Davis").and(pet.where(Pet_.name, EQUALS, "Nobody")))));
    }

    @Test
    public void keepsAConditionThatJoinsBothByOrInTheSubquery() {
        assertEquals(new Written(PET_ROW + PET_THROUGH_OWNER + "o.last_name = ? OR p.name = ? )", 3),
                updatePets(it -> it.where(pet -> pet.where(Pet_.owner.lastName, EQUALS, "Davis").or(pet.where(Pet_.name, EQUALS, "Max")))));
    }

    @Test
    public void keepsParenthesesAroundAConditionOnTheRowJoinedByOr() {
        assertEquals(new Written(PET_ROW + "(p.name = ? OR p.name = ?) AND " + PET_THROUGH_OWNER + "o.last_name = ? )", 1),
                updatePets(it -> it
                        .where(pet -> pet.where(Pet_.name, EQUALS, "Leo").or(pet.where(Pet_.name, EQUALS, "Max")))
                        .where(Pet_.owner.lastName, EQUALS, "Davis")));
    }

    @Test
    public void matchesTheRowsAJoinReachesInASubquery() {
        assertEquals(new Written(PET_ROW + "p.name = ? AND (p.id) IN ( SELECT p.id FROM pet p INNER JOIN visit v ON v.pet_id = p.id )", 1),
                updatePets(it -> it.innerJoin(Visit.class).on(Pet.class).where(Pet_.name, EQUALS, "Samantha")));
        // A name written by hand may be the alias of the joined table, or one of its columns.
        for (var description : List.of("v.description", "description")) {
            assertEquals(new Written(PET_ROW + "(p.id) IN ( SELECT p.id FROM pet p INNER JOIN visit v ON v.pet_id = p.id WHERE " + description + " = 'spayed' )", 6),
                    updatePets(it -> it.innerJoin(Visit.class).on(Pet.class).where(TemplateString.of(description + " = 'spayed'"))));
        }
        assertEquals(new Written(PET_ROW + PET_THROUGH_OWNER + "o.last_name = ? AND (first_name = 'Betty') )", 1),
                updatePets(it -> it.where(Pet_.owner.lastName, EQUALS, "Davis").where(TemplateString.of("first_name = 'Betty'"))));
        // The text is not read, so one that names no column is tested in the subquery as well.
        assertEquals(new Written(PET_ROW + "(p.id) IN ( SELECT p.id FROM pet p INNER JOIN visit v ON v.pet_id = p.id WHERE ABS(p.id) BETWEEN 7 AND 8 )", 2),
                updatePets(it -> it.innerJoin(Visit.class).on(Pet.class).where(raw("ABS(\0) BETWEEN 7 AND 8", Pet_.id))));
    }

    @Test
    public void matchesTheRowsTheFallbackOfASearchReachesInASubquery() {
        // No word reaches the name of the pet, so the search matches the fallback of that field, the name of the owner.
        var search = PredicateBuilderFactory.<Pet, Pet, Integer>search("da",
                new Match.Anywhere<>(Pet_.name, 3, new Match.Prefix<>(Pet_.owner.lastName, 1, true, null)));
        assertEquals(new Written(PET_ROW + PET_THROUGH_OWNER + "LOWER(o.last_name) LIKE LOWER(?) ESCAPE '!' )", 2),
                updatePets(it -> it.where(ignore -> search)));
    }

    @Test
    public void readsATableThatAnExpressionNamesItself() {
        var lastName = raw("(SELECT MAX(\0) FROM \0)", Owner_.lastName, table(Owner.class, "o1"));
        var pets = orm().entity(Pet.class);
        assertEquals(new Written("UPDATE pet p SET name = (SELECT MAX(o1.last_name) FROM owner o1) WHERE p.id = ?", 1),
                run(pets.update().set(Pet_.name, lastName).where(Pet_.id, EQUALS, 1)));
        assertEquals(new Written("UPDATE pet p SET name = (SELECT MAX(o1.last_name) FROM owner o1) WHERE " + PET_THROUGH_OWNER + "o.last_name = ? )", 2),
                run(pets.update().set(Pet_.name, lastName).where(Pet_.owner.lastName, EQUALS, "Davis")));
    }

    @Test
    public void matchesTheRowsASemiJoinSelectsInASubquery() {
        assertEquals(new Written(OWNER_ROW + "o.last_name = ? AND (o.id) IN ( SELECT o.id FROM owner o WHERE EXISTS ( SELECT 1 FROM pet p WHERE p.owner_id = o.id ) )", 2),
                updateOwners(it -> it.semiJoin(Pet.class).on(Owner.class).where(Owner_.lastName, EQUALS, "Davis")));
    }

    @Test
    public void leavesOutASemiJoinWhoseColumnsTheSearchLeavesOut() {
        // No word reaches the name of the pet, so the semi-join the search names takes no part.
        var search = PredicateBuilderFactory.<Data, Owner, Integer>search("davis",
                new Match.Anywhere<>(Owner_.lastName, 3, null), new Match.Anywhere<>(Pet_.name, 10, null));
        assertEquals(new Written(OWNER_ROW + "o.first_name = ? AND (o.id) IN ( SELECT o.id FROM owner o WHERE LOWER(o.last_name) LIKE LOWER(?) ESCAPE '!' )", 1),
                updateOwners(it -> it.semiJoin(Pet.class).on(Owner.class).where(ignore -> search).where(Owner_.firstName, EQUALS, "Betty")));
    }

    @Test
    public void matchesTheRowsASubqueryConditionSelectsInASubquery() {
        var visits = orm().selectFrom(Visit.class).where(Visit_.pet.id, EQUALS, outer(Pet_.id));
        assertEquals(new Written(PET_ROW + "p.name = ? AND (p.id) IN ( SELECT p.id FROM pet p WHERE EXISTS ( SELECT 1 FROM visit v WHERE v.pet_id = p.id ) )", 1),
                updatePets(it -> it.whereExists(visits).where(Pet_.name, EQUALS, "Samantha")));
        assertEquals(new Written(PET_ROW + "(p.id) IN ( SELECT p.id FROM pet p WHERE p.id IN ( SELECT v.pet_id FROM visit v ) )", 8),
                updatePets(it -> it.where(raw("\0 IN (\0)", Pet_.id, orm().subquery(Visit.class, raw("\0", Visit_.pet))))));
    }

    @Test
    public void matchesTheRowsARecordOfARelatedTableSelects() {
        var city = orm().entity(City.class).getById(2);
        assertEquals(4, updateOwners(it -> it.where(raw("\0", city))).rows());
        assertEquals(4, updateOwners(it -> it.where(raw("\0", Ref.of(City.class, 2)))).rows());
    }

    // A subtype of a single-table hierarchy.

    @Test
    public void testsAConditionOnAFieldOfASubtypeOnTheRow() {
        var animals = orm().entity(Animal.class);
        assertEquals(new Written("UPDATE animal a SET name = ? WHERE a.indoor = ?", 1),
                run(animals.update().set(Metamodel.of(Animal.class, "name"), "Renamed").where(Cat_.indoor, EQUALS, true)));
    }

    @Test
    public void selectsTheRowsOfASubtypeByItsDiscriminator() {
        var cats = orm().entity(Cat.class);
        assertEquals(new Written("UPDATE animal c SET name = ? WHERE c.dtype = ? AND (c.name = ?)", 1),
                run(cats.update().set(Cat_.name, "Renamed").where(Cat_.name, EQUALS, "Whiskers")));
        assertEquals(new Written("UPDATE animal c SET name = ? WHERE c.dtype = ? AND (c.id IN (?, ?)) AND (c.id) IN ( SELECT c.id FROM animal c INNER JOIN city c1 ON c1.id = c.id WHERE c.dtype = ? )", 1),
                run(cats.update().set(Cat_.name, "Renamed").innerJoin(City.class).on(raw("\0.id = \0.id", City.class, Cat.class)).where(Cat_.id, IN, List.of(1, 3))));
        // Without a condition on the row, the discriminator stands alone.
        assertEquals(new Written("UPDATE animal c SET name = ? WHERE c.dtype = ?", 2),
                run(cats.update().set(Cat_.name, "Renamed").unsafe()));
        assertEquals(new Written("DELETE FROM animal c WHERE c.dtype = ? AND (c.id) IN ( SELECT c.id FROM animal c INNER JOIN city c1 ON c1.id = 0 WHERE c.dtype = ? )", 0),
                run(cats.delete().innerJoin(City.class).on(raw("\0.id = 0", City.class)).unsafe()));
    }
}
