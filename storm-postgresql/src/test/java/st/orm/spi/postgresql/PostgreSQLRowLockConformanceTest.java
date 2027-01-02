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
package st.orm.spi.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.core.template.SqlInterceptor.observe;
import static st.orm.core.template.TemplateString.raw;
import static st.orm.core.template.Templates.alias;

import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import st.orm.core.template.PreparedStatementTemplate;
import st.orm.tck.AbstractRowLockConformanceTest;
import st.orm.tck.ContainerDataSource;
import st.orm.test.StormTest;

@StormTest(rollback = false)
public class PostgreSQLRowLockConformanceTest extends AbstractRowLockConformanceTest {
    private static PostgreSQLContainer<?> container;

    public static synchronized DataSource dataSource() {
        if (container == null) {
            container = new PostgreSQLContainer<>("postgres:17");
            container.start();
        }
        return ContainerDataSource.of(container.getJdbcUrl(), container.getUsername(), container.getPassword());
    }

    /**
     * Stops the database when the class is done: each test class starts its own, and one left running holds its
     * memory until the module's tests end.
     */
    @AfterAll
    static synchronized void stopContainer() {
        if (container != null) {
            container.stop();
            container = null;
        }
    }

    /** A lock can name a table of the query, by an alias that Storm writes. */
    @Test
    public void aLockNamesATableOfTheQuery(DataSource dataSource) {
        var statements = new ArrayList<String>();
        var rows = new ArrayList<LockItem>();
        observe(sql -> statements.add(sql.statement()), () -> rows.addAll(PreparedStatementTemplate.ORM(dataSource)
                .selectFrom(LockItem.class)
                .forLock(raw("FOR UPDATE OF \0 SKIP LOCKED", alias(LockItem.class)))
                .getResultList()));
        assertEquals(List.of(new LockItem(1, "free")), rows);
        assertTrue(statements.getFirst().matches("(?s).*\\nFOR UPDATE OF \\w+ SKIP LOCKED"), statements.getFirst());
    }
}
