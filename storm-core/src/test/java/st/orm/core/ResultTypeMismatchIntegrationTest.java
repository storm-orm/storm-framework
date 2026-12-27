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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static st.orm.core.template.TemplateString.raw;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.PersistenceException;
import st.orm.SqlTemplateException;
import st.orm.core.model.City;
import st.orm.core.model.Pet;
import st.orm.core.model.Pet_;
import st.orm.core.model.polymorphic.Animal;
import st.orm.core.template.ORMTemplate;

/**
 * A result that does not fit the type it is read as tells which type and which column.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@JdbcTest
public class ResultTypeMismatchIntegrationTest {

    @Autowired
    private DataSource dataSource;

    record PetRow(String petName, LocalDate birthDate) {}

    record CityCount(City city, long count) {}

    static class Pair {
        Pair(String first, String second) {
        }
    }

    private static SqlTemplateException mismatch(Executable executable) {
        var exception = assertThrows(PersistenceException.class, executable);
        return assertInstanceOf(SqlTemplateException.class, exception.getCause());
    }

    @Test
    public void aResultWithTooManyColumnsTellsHowManyTheTypeTakes() {
        var query = ORMTemplate.of(dataSource).entity(Pet.class)
                .select(PetRow.class, raw("\0, \0, \0", Pet_.name, Pet_.birthDate, Pet_.id));
        String message = "PetRow takes 2 columns, but the result has 3.";
        assertEquals(message, mismatch(query::getResultList).getMessage());
        assertEquals(message, mismatch(query.limit(1)::getSingleResult).getMessage());
        assertEquals(message, mismatch(() -> query.slice(0, 2)).getMessage());
    }

    @Test
    public void aResultWithTooFewColumnsCountsThoseOfNestedRecords() {
        var query = ORMTemplate.of(dataSource).query("SELECT id, name FROM city");
        assertEquals("CityCount takes 3 columns, but the result has 2.",
                mismatch(() -> query.getResultList(CityCount.class)).getMessage());
    }

    @Test
    public void aSingleValueTakesOneColumn() {
        var orm = ORMTemplate.of(dataSource);
        var query = orm.query("SELECT id, name FROM city");
        assertEquals("String takes 1 column, but the result has 2.",
                mismatch(() -> query.getResultList(String.class)).getMessage());
        assertEquals("LocalDate takes 1 column, but the result has 3.",
                mismatch(() -> orm.query("SELECT 2020, 1, 2").getResultList(LocalDate.class)).getMessage());
        assertEquals("int takes 1 column, but the result has 2.",
                mismatch(() -> query.getResultList(int.class)).getMessage());
        assertEquals("DayOfWeek takes 1 column, but the result has 2.",
                mismatch(() -> query.getResultList(DayOfWeek.class)).getMessage());
    }

    @Test
    public void aClassWithoutAMatchingConstructorTellsTheNumberOfColumns() {
        var query = ORMTemplate.of(dataSource).query("SELECT id FROM city");
        assertEquals("Pair has no constructor that takes 1 column.",
                mismatch(() -> query.getResultList(Pair.class)).getMessage());
    }

    @Test
    public void aSealedTypeTellsTheColumnsOfAllItsSubtypes() {
        var orm = ORMTemplate.of(dataSource);
        assertEquals("Animal takes 5 columns, but the result has 1.",
                mismatch(() -> orm.query("SELECT id FROM city").getResultList(Animal.class)).getMessage());
    }

    @Test
    public void aValueThatCannotBeReadTellsTheColumnAndTheComponent() {
        var query = ORMTemplate.of(dataSource).entity(Pet.class)
                .select(PetRow.class, raw("\0, \0", Pet_.birthDate, Pet_.name));
        String message = "Cannot read column 2 (NAME) as LocalDate for PetRow.birthDate.";
        assertEquals(message, mismatch(query::getResultList).getMessage());
        assertEquals(message, mismatch(query.limit(1)::getSingleResult).getMessage());
        assertEquals(message, mismatch(() -> query.slice(0, 2)).getMessage());
    }

    @Test
    public void aValueInANestedRecordIsNamedByItsPath() {
        var query = ORMTemplate.of(dataSource).query("SELECT id, name, name AS total FROM city");
        assertEquals("Cannot read column 3 (TOTAL) as long for CityCount.count.",
                mismatch(() -> query.getResultList(CityCount.class)).getMessage());
        var shifted = ORMTemplate.of(dataSource).query("SELECT name, id, id FROM city");
        assertEquals("Cannot read column 1 (NAME) as Integer for CityCount.city.id.",
                mismatch(() -> shifted.getResultList(CityCount.class)).getMessage());
    }

    @Test
    public void aSingleValueThatCannotBeReadHasNoComponent() {
        var query = ORMTemplate.of(dataSource).query("SELECT name FROM city");
        assertEquals("Cannot read column 1 (NAME) as Integer.",
                mismatch(() -> query.getResultList(Integer.class)).getMessage());
    }

    /** A lost connection says nothing about the type of a column. */
    @Test
    public void aFailureThatIsNotAboutTheValueIsPassedOnAsItIs() {
        var lost = new SQLException("Connection reset.", "08006");
        var orm = ORMTemplate.of(failing(lost));
        var exception = assertThrows(PersistenceException.class,
                () -> orm.query("SELECT name FROM city").getResultList(String.class));
        assertSame(lost, exception.getCause());
        var unknown = new SQLException("Failed.");
        var failingWithoutState = ORMTemplate.of(failing(unknown));
        assertSame(unknown, assertThrows(PersistenceException.class,
                () -> failingWithoutState.query("SELECT name FROM city").getResultList(String.class)).getCause());
    }

    /** Returns a data source whose result sets fail to read text. */
    private DataSource failing(SQLException failure) {
        return new DelegatingDataSource(dataSource) {
            @Override
            public Connection getConnection() throws SQLException {
                return wrap(Connection.class, super.getConnection(), "prepareStatement", statement ->
                        wrap(PreparedStatement.class, (PreparedStatement) statement, "executeQuery", resultSet ->
                                wrap(ResultSet.class, (ResultSet) resultSet, "getString", ignore -> {
                                    throw failure;
                                })));
            }
        };
    }

    private interface Wrapper {
        Object wrap(Object result) throws SQLException;
    }

    private static <T> T wrap(Class<T> type, T target, String methodName, Wrapper wrapper) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, arguments) -> {
            try {
                Object result = method.invoke(target, arguments);
                return method.getName().equals(methodName) ? wrapper.wrap(result) : result;
            } catch (InvocationTargetException e) {
                throw e.getTargetException();
            }
        }));
    }
}
