package st.orm.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static st.orm.template.Templates.from;
import static st.orm.template.Templates.sql;
import static st.orm.template.Templates.template;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.template.model.City;
import st.orm.template.model.City_;
import st.orm.template.model.Owner;
import st.orm.template.model.Owner_;

/**
 * The forms a template is written in with {@link Templates#sql(String)}, compiled by the Storm compiler plugin and run
 * against the database.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@SpringBootTest
@Sql("/data.sql")
public class SqlTemplateFormsTest {

    private static final String MADISON = "Madison";

    private static final List<String> FRAGMENTS = List.of("SELECT ", "\nFROM ", "\nWHERE ", " = ", "");

    @Autowired
    private ORMTemplate orm;

    // One template, every form.

    @Test
    public void textBlockWithHoles() {
        String name = "Madison";
        assertSelectsMadison(name, sql("""
                SELECT ${City.class}
                FROM ${City.class}
                WHERE ${City_.name} = ${name}"""));
    }

    @Test
    public void literalWithHoles() {
        String name = "Madison";
        assertSelectsMadison(name,
                sql("SELECT ${City.class}\nFROM ${City.class}\nWHERE ${City_.name} = ${name}"));
    }

    @Test
    public void concatenation() {
        String name = "Madison";
        assertSelectsMadison(name,
                sql("SELECT " + City.class + "\nFROM " + City.class + "\nWHERE " + City_.name + " = " + name));
    }

    @Test
    public void concatenationThatStartsWithAValue() {
        List<City> cities = orm.entity(City.class).select()
                .where(sql(City_.name + " = " + "'Madison'"))
                .getResultList();
        assertEquals(List.of(new City(2, "Madison")), cities);
    }

    @Test
    public void holesAndConcatenationInOneTemplate() {
        String name = "Madison";
        assertSelectsMadison(name,
                sql("SELECT ${City.class}\nFROM " + City.class + "\nWHERE ${City_.name} = " + name));
    }

    @Test
    public void textBlockConcatenatedWithValues() {
        String name = "Madison";
        assertSelectsMadison(name, sql("""
                SELECT ${City.class}
                FROM\s""" + City.class + """

                WHERE ${City_.name} =\s""" + name));
    }

    @Test
    public void textAndValuesWithoutThePlugin() {
        String name = "Madison";
        assertSelectsMadison(name, template("""
                SELECT \0
                FROM \0
                WHERE \0 = \0""", City.class, City.class, City_.name, name));
    }

    @Test
    public void fragmentsAndValuesAsThePluginWritesThem() {
        String name = "Madison";
        assertSelectsMadison(name, sql(
                new String[] {"SELECT ", "\nFROM ", "\nWHERE ", " = ", ""},
                new Object[] {City.class, City.class, City_.name, name}));
    }

    // What is text and what is a value.

    @Test
    public void stringLiteralIsSqlText() {
        assertEquals(1, count(sql("SELECT COUNT(*) FROM city WHERE name = " + "'Madison'")));
    }

    @Test
    public void stringLiteralInParenthesesIsAValue() {
        assertEquals(1, count(sql("SELECT COUNT(*) FROM city WHERE name = " + ("Madison"))));
    }

    @Test
    public void stringLiteralInAHoleIsAValue() {
        assertEquals(1, count(sql("SELECT COUNT(*) FROM city WHERE name = ${\"Madison\"}")));
        assertEquals(1, count(sql("""
                SELECT COUNT(*) FROM city WHERE name = ${"Madison"}""")));
    }

    @Test
    public void stringConstantIsAValue() {
        assertEquals(1, count(sql("SELECT COUNT(*) FROM city WHERE name = " + MADISON)));
        assertEquals(1, count(sql("SELECT COUNT(*) FROM city WHERE name = ${MADISON}")));
    }

    @Test
    public void parenthesizedOperandIsOneValue() {
        String part = "on";
        List<City> cities = orm.entity(City.class).select()
                .where(sql(City_.name + " LIKE " + ("%" + part + "%")))
                .getResultList();
        assertEquals(List.of("Madison", "Monona"), cities.stream().map(City::name).toList());
    }

    @Test
    public void concatenationInsideAHoleIsOneValue() {
        String part = "on";
        assertEquals(2, count(sql("SELECT COUNT(*) FROM city WHERE name LIKE ${\"%\" + part + \"%\"}")));
    }

    @Test
    public void arithmeticOnAValueIsParenthesized() {
        int limit = 2;
        assertEquals(2, count(sql("SELECT COUNT(*) FROM city WHERE id < " + (limit + 1))));
        assertEquals(2, count(sql("SELECT COUNT(*) FROM city WHERE id < ${limit + 1}")));
    }

    @Test
    public void plusJoinsTheOperandsAsSeparateValues() {
        int low = 2;
        int high = 4;
        var template = sql("SELECT COUNT(*) FROM city WHERE id BETWEEN " + low + " AND " + high + 1);
        assertEquals(List.of("SELECT COUNT(*) FROM city WHERE id BETWEEN ", " AND ", "", ""), template.fragments());
        assertEquals(List.of(2, 4, 1), template.values());
    }

    @Test
    public void escapedHoleOpenerIsSqlText() {
        assertEquals("${name}", orm.query(sql("SELECT '\\${name}'")).getSingleResult(String.class));
    }

    @Test
    public void dollarWithoutBraceIsSqlText() {
        assertEquals("$1 $$", orm.query(sql("SELECT '$1 $$'")).getSingleResult(String.class));
    }

    // A value never becomes SQL text.

    @Test
    public void valueThatLooksLikeSqlIsBoundInEveryForm() {
        String name = "Madison' OR '1' = '1";
        assertEquals(0, count(sql("SELECT COUNT(*) FROM city WHERE name = ${name}")));
        assertEquals(0, count(sql("SELECT COUNT(*) FROM city WHERE name = " + name)));
        assertEquals(0, count(sql("SELECT COUNT(*) FROM city WHERE name = " + ("" + name))));
        assertEquals(0, count(sql("""
                SELECT COUNT(*)
                FROM city
                WHERE name = ${name}""")));
        assertEquals(0, count(template("SELECT COUNT(*) FROM city WHERE name = \0", name)));
    }

    @Test
    public void valueThatLooksLikeAHoleStaysAValue() {
        String text = "${City.class} \\${name} ? :name";
        assertEquals(text, orm.query(sql("SELECT ${text}")).getSingleResult(String.class));
        assertEquals(text, orm.query(sql("SELECT " + text)).getSingleResult(String.class));
        assertEquals(text, orm.query(template("SELECT \0", text)).getSingleResult(String.class));
    }

    // The values a template takes.

    @Test
    public void typeAndMetamodelValuesResolveToTablesAndColumns() {
        String lastName = "Davis";
        List<Owner> owners = orm.query(sql("""
                SELECT ${Owner.class}
                FROM ${Owner.class}
                WHERE\s""" + Owner_.lastName + " = ${lastName} AND " + Owner_.address.city.name + " = ${\"Windsor\"}"))
                .getResultList(Owner.class);
        assertEquals(List.of("Harold"), owners.stream().map(Owner::firstName).toList());
    }

    @Test
    public void collectionValueIsBoundPerElement() {
        List<Integer> ids = List.of(1, 2, 3);
        assertEquals(3, count(sql("SELECT COUNT(*) FROM city WHERE id IN (${ids})")));
        assertEquals(3, count(sql("SELECT COUNT(*) FROM city WHERE id IN (" + ids + ")")));
    }

    @Test
    public void nullValueIsBound() {
        String missing = null;
        assertEquals("none", orm.query(sql("SELECT COALESCE(CAST(${missing} AS VARCHAR), 'none')"))
                .getSingleResult(String.class));
        assertEquals("none", orm.query(sql("SELECT COALESCE(CAST(" + missing + " AS VARCHAR), 'none')"))
                .getSingleResult(String.class));
    }

    @Test
    public void methodCallAndLambdaInAHoleAreEvaluated() {
        List<String> names = List.of("madison", "monona");
        assertEquals(2, count(sql("""
                SELECT COUNT(*)
                FROM city
                WHERE LOWER(name) IN (${names.stream().map(name -> name.toLowerCase()).toList()})""")));
    }

    @Test
    public void templateIsAValueOfAnotherTemplate() {
        int minimum = 2;
        int maximum = 5;
        assertEquals(2, count(sql("""
                SELECT COUNT(*)
                FROM ${from(sql("SELECT id FROM city WHERE id > ${minimum}"), "x")}
                WHERE x.id < ${maximum}""")));
        assertEquals(2, count(sql("SELECT COUNT(*) FROM "
                + from(sql("SELECT id FROM city WHERE id > " + minimum), "x")
                + " WHERE x.id < " + maximum)));
    }

    @Test
    public void templateNestsInAnotherTemplateWithoutAnElement() {
        int minimum = 2;
        Template filter = sql("id > ${minimum}");
        assertEquals(4, count(sql("SELECT COUNT(*) FROM city WHERE ${filter}")));
        assertEquals(4, count(sql("SELECT COUNT(*) FROM city WHERE " + filter)));
        assertEquals(3, count(sql("SELECT COUNT(*) FROM city WHERE " + filter + " AND " + sql("id < ${6}"))));
        // A template and a plain value side by side: the template joins the text, the value is bound.
        assertEquals(3, count(sql("SELECT COUNT(*) FROM city WHERE ${filter} AND id < ${6}")));
    }

    // Where a template is passed.

    @Test
    public void templateOrdersAQuery() {
        List<City> cities = orm.entity(City.class).select()
                .where(sql(City_.id + " <= ${3}"))
                .orderByDescending(sql("${City_.name}"))
                .getResultList();
        assertEquals(List.of("Sun Paririe", "McFarland", "Madison"), cities.stream().map(City::name).toList());
    }

    @Test
    public void templateCombinesInAPredicate() {
        List<City> cities = orm.entity(City.class).select()
                .where(predicate -> predicate.where(sql(City_.id + " = " + 1)).or(sql("${City_.id} = ${2}")))
                .getResultList();
        assertEquals(2, cities.size());
    }

    private long count(Template template) {
        return orm.query(template).getSingleResult(long.class);
    }

    private void assertSelectsMadison(String name, Template template) {
        assertEquals(FRAGMENTS, template.fragments());
        assertEquals(List.of(City.class, City.class, City_.name, name), template.values());
        assertEquals(List.of(new City(2, "Madison")), orm.query(template).getResultList(City.class));
    }
}
