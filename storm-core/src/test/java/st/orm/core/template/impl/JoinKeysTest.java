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
import static st.orm.core.template.impl.RecordReflection.getFkFields;

import java.util.List;
import org.junit.jupiter.api.Test;
import st.orm.Data;
import st.orm.DbTable;
import st.orm.Entity;
import st.orm.PK;
import st.orm.Projection;
import st.orm.SqlTemplateException;
import st.orm.core.model.Owner;
import st.orm.core.model.Pet;
import st.orm.core.template.SqlTemplate;
import st.orm.core.template.impl.JoinKeys.TableNames;

/** The foreign keys that refer to the table of a type, whatever type of that table they name. */
class JoinKeysTest {

    @DbTable("owner")
    record OwnerName(@PK Integer id, String firstName) implements Projection<Integer> {}

    /** An owner in a table of the same name in another schema. */
    @DbTable(value = "owner", schema = "archive")
    record ArchivedOwner(@PK Integer id, String firstName) implements Entity<Integer> {}

    private static List<String> keysTo(Class<? extends Data> type, Class<? extends Data> holder) throws SqlTemplateException {
        return JoinKeys.findKeysByTable(getFkFields(holder).toList(), type, TableNames.of(SqlTemplate.PS)).stream()
                .map(key -> key.name())
                .toList();
    }

    @Test
    void keyRefersToEachTypeOfItsTable() throws SqlTemplateException {
        assertEquals(List.of("owner"), keysTo(Owner.class, Pet.class));
        assertEquals(List.of("owner"), keysTo(OwnerName.class, Pet.class));
    }

    @Test
    void tableOfTheSameNameInAnotherSchemaIsAnotherTable() throws SqlTemplateException {
        assertEquals(List.of(), keysTo(ArchivedOwner.class, Pet.class));
    }
}
