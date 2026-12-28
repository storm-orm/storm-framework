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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import st.orm.repository.EntityRepository;
import st.orm.template.model.Owner;
import st.orm.template.model.OwnerRepository;

/** A repository interface of a named module, which requires Storm while Storm does not require it. */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = IntegrationConfig.class)
@SpringBootTest
@Sql("/data.sql")
public class RepositoryModuleTest {

    /** A public interface in a package that is exported, and not open to Storm. */
    public interface ExportedOwnerRepository extends EntityRepository<Owner, Integer> {

        default List<String> findAllFirstNames() {
            return findAll().stream().map(Owner::firstName).sorted().toList();
        }

        default String fail(RuntimeException exception) {
            throw exception;
        }
    }

    @Autowired
    private DataSource dataSource;

    @Test
    void defaultMethodOfAnOpenPackageIsCalled() {
        assertTrue(OwnerRepository.class.getModule().isNamed());
        var names = ORMTemplate.of(dataSource).repository(OwnerRepository.class).findAllFirstNames();
        assertEquals(10, names.size());
        assertEquals("Betty", names.getFirst());
    }

    @Test
    void defaultMethodOfAnExportedPackageIsCalled() {
        var owners = ORMTemplate.of(dataSource).repository(ExportedOwnerRepository.class);
        assertEquals(10, owners.findAllFirstNames().size());
        var exception = new IllegalStateException("Refused.");
        assertSame(exception, assertThrows(IllegalStateException.class, () -> owners.fail(exception)));
    }
}
