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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.core.template.impl.RecordReflection.getRecordField;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import st.orm.Convert;
import st.orm.Data;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Json;
import st.orm.PK;
import st.orm.Projected;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.Ref;
import st.orm.SqlTemplateException;
import st.orm.core.spi.ProjectionSource;

/** The paths of components that validation refuses, and of types it never sees. */
public class ProjectionPathsTest {

    private record Owner(@PK Integer id, String name) implements Entity<Integer> {}

    @SuppressWarnings("rawtypes")
    private record Pet(@PK Integer id, @Nullable @FK Ref<Owner> owner, @FK Ref unknown, @FK Ref<? extends Owner> keeper,
                       @Projected("id") Integer number) implements Entity<Integer> {}

    private record Node(String text, @Nullable Node next) {}

    @ProjectionOf(Pet.class)
    private record PetNode(@PK Integer id, Node node) implements Projection<Integer> {}

    @ProjectionOf(Pet.class)
    private interface PetShape extends Data {}

    @ProjectionOf(Owner.class)
    private record OwnerLists(@PK Integer id,
                              @Projected("name") List<Pet> pets,
                              @Projected("name") List<? extends Pet> bounded,
                              @Projected("name") Integer value) implements Projection<Integer> {}

    @SuppressWarnings("rawtypes")
    @ProjectionOf(Owner.class)
    private record OwnerColumns(@Projected("name") @Json List<Pet> document,
                                @Projected("name") @Convert List<Pet> converted,
                                @Projected("name") List raw,
                                @Projected("name") List<String> values,
                                @Projected("name") List<List<Pet>> nested) implements Data {}

    @Test
    void typeWithoutASourceMapsNoPath() throws SqlTemplateException {
        assertNull(ProjectionSource.findPath(getRecordField(Pet.class, "number")));
        assertFalse(ProjectionPaths.mapsPaths(Pet.class));
        assertFalse(ProjectionPaths.mapsPaths(PetShape.class));
        assertFalse(ProjectionPaths.mapsPaths(PetNode.class));
        assertTrue(ProjectionPaths.mapsPaths(OwnerLists.class));
    }

    @Test
    void pathOfAListOfRowsNamesNoComponentOfTheSource() throws SqlTemplateException {
        for (String list : List.of("pets", "bounded")) {
            assertNull(ProjectionSource.findField(getRecordField(OwnerLists.class, list)), list);
        }
        for (String column : List.of("document", "converted", "raw", "values", "nested")) {
            assertEquals(getRecordField(Owner.class, "name"), ProjectionSource.findField(getRecordField(OwnerColumns.class, column)), column);
        }
    }

    @Test
    void referenceLeadsToTheTypeItNames() throws SqlTemplateException {
        assertEquals(Owner.class, ProjectionSource.referredType(getRecordField(Pet.class, "owner")));
        assertEquals(Ref.class, ProjectionSource.referredType(getRecordField(Pet.class, "unknown")));
        assertEquals(Ref.class, ProjectionSource.referredType(getRecordField(Pet.class, "keeper")));
        assertEquals(List.of(), ProjectionSource.follow(Pet.class, "unknown.name"));
    }
}
