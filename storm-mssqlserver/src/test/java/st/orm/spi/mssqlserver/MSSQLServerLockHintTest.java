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
package st.orm.spi.mssqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static st.orm.Operator.EQUALS;
import static st.orm.core.template.SqlInterceptor.observe;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.PersistenceException;
import st.orm.core.template.ORMTemplate;
import st.orm.core.template.QueryBuilder;

/** The place of the lock hint in a statement, which is written without a database. */
class MSSQLServerLockHintTest {

    @DbTable("owner")
    public record Owner(@PK Integer id, String name) implements Entity<Integer> {}
    @DbTable("pet")
    public record Pet(@PK Integer id, String name, @Nullable @FK Owner owner) implements Entity<Integer> {}

    private final ORMTemplate orm = ORMTemplate.of((DataSource) proxy(DataSource.class));

    private static Object proxy(Class<?> type) {
        return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (self, method, arguments) -> switch (method.getName()) {
            case "getConnection" -> proxy(Connection.class);
            case "getMetaData" -> proxy(DatabaseMetaData.class);
            case "getDatabaseProductName" -> "Microsoft SQL Server";
            case "getAutoCommit" -> true;
            case "prepareStatement" -> throw new SQLException("No database.");
            case "hashCode" -> System.identityHashCode(self);
            case "equals" -> self == arguments[0];
            case "toString" -> type.getSimpleName();
            default -> method.getReturnType() == boolean.class ? false : method.getReturnType() == int.class ? 0 : null;
        });
    }

    private static String statement(QueryBuilder<?, ?, ?> query) {
        var statements = new ArrayList<String>();
        observe(sql -> statements.add(sql.statement().replaceAll("\\s+", " ").trim()),
                () -> assertThrows(PersistenceException.class, query::getResultList));
        return statements.getFirst();
    }

    @Test
    void theHintFollowsTheTableItLocks() {
        assertEquals("SELECT o.id, o.name FROM owner o WITH (UPDLOCK) WHERE o.name = ?",
                statement(orm.entity(Owner.class).select().where(Metamodel.<Owner, String>of(Owner.class, "name"), EQUALS, "a").forUpdate()));
    }

    @Test
    void theHintPrecedesTheJoins() {
        assertEquals("SELECT p.id, p.name, p.owner_id, o.name FROM pet p WITH (UPDLOCK) LEFT JOIN owner o ON p.owner_id = o.id",
                statement(orm.entity(Pet.class).select().forUpdate()));
        assertEquals("SELECT o.id, o.name FROM owner o WITH (HOLDLOCK) INNER JOIN pet p ON p.owner_id = o.id",
                statement(orm.entity(Owner.class).select().innerJoin(Pet.class).on(Owner.class).forShare()));
    }

    /** The joins follow the hint, and the values of the statement are bound as they are without it. */
    @Test
    void theHintLeavesTheValuesOfAJoinedStatementInPlace() {
        assertEquals("SELECT p.id, p.name, p.owner_id, o.name FROM pet p WITH (UPDLOCK) LEFT JOIN owner o ON p.owner_id = o.id WHERE p.name = ?",
                statement(orm.entity(Pet.class).select().where(Metamodel.<Pet, String>of(Pet.class, "name"), EQUALS, "a").forUpdate()));
        assertEquals("SELECT o.id, o.name FROM owner o WITH (HOLDLOCK) INNER JOIN pet p ON p.owner_id = o.id WHERE o.name = ?",
                statement(orm.entity(Owner.class).select().innerJoin(Pet.class).on(Owner.class)
                        .where(Metamodel.<Owner, String>of(Owner.class, "name"), EQUALS, "a").forShare()));
    }
}
