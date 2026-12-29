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

import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static st.orm.GenerationStrategy.NONE;

import java.io.IOException;
import java.net.URL;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import org.junit.jupiter.api.Test;
import st.orm.Entity;
import st.orm.FK;
import st.orm.Metamodel;
import st.orm.PK;
import st.orm.Persist;
import st.orm.PersistenceException;
import st.orm.Projected;
import st.orm.Projection;
import st.orm.ProjectionOf;
import st.orm.Ref;
import st.orm.SqlTemplateException;

/**
 * How a list finds the rows it holds: by the type a list goes through, else by a foreign key of its elements, else by
 * the one coupling table between the two.
 */
public class ProjectionListsTest {

    public record Shelf(@PK Integer id, String name) implements Entity<Integer> {}

    public record Tag(@PK Integer id, String name) implements Entity<Integer> {}

    /** A book stands on a shelf, and a second key says where it was before. */
    public record Book(@PK Integer id, String title, @FK Shelf shelf, @FK Shelf previous) implements Entity<Integer> {}

    /** A magazine stands on one shelf. */
    public record Magazine(@PK Integer id, String title, @FK Shelf shelf) implements Entity<Integer> {}

    public record ShelfMagazineKey(int shelfId, int magazineId) {}

    /** A coupling table between two types of which one refers to the other itself. */
    public record ShelfMagazine(@PK(generation = NONE) ShelfMagazineKey id,
                                @Persist(insertable = false) @FK Shelf shelf,
                                @Persist(insertable = false) @FK Magazine magazine) implements Entity<ShelfMagazineKey> {}

    public record ShelfTagKey(int shelfId, int tagId) {}

    /** A coupling table that refers to both sides by a reference, and has a column of its own. */
    public record ShelfTag(@PK(generation = NONE) ShelfTagKey id,
                           @Persist(insertable = false) @FK Ref<Shelf> shelf,
                           @Persist(insertable = false) @FK Ref<Tag> tag,
                           String note) implements Entity<ShelfTagKey> {}

    public record Label(@PK Integer id, String text) implements Entity<Integer> {}

    public record ShelfLabelKey(int shelfId, int labelId, int position) {}

    /** The key holds a third column, so a shelf can have a label more than once: no coupling table. */
    public record ShelfLabel(@PK(generation = NONE) ShelfLabelKey id,
                             @Persist(insertable = false) @FK Shelf shelf,
                             @Persist(insertable = false) @FK Label label) implements Entity<ShelfLabelKey> {}

    @ProjectionOf(Shelf.class)
    private record ShelfLabels(@PK Integer id, List<Label> labels) implements Projection<Integer> {}

    @ProjectionOf(Shelf.class)
    public record ShelfView(@PK Integer id,
                            List<Magazine> magazines,
                            @Projected(through = ShelfMagazine.class) List<Magazine> coupled,
                            List<Tag> tags,
                            @Projected(value = "previous", through = Book.class, joined = true) List<Book> moved,
                            @Projected(value = "shelf", through = Book.class) List<Book> books) implements Projection<Integer> {}

    private static ProjectionLists.ProjectionList list(String name) {
        return ProjectionLists.of(ShelfView.class).stream().filter(list -> list.name().equals(name)).findFirst().orElseThrow();
    }

    @Test
    void foreignKeyOfTheElementsComesBeforeACouplingTable() {
        var magazines = list("magazines");
        assertNull(magazines.link());
        assertEquals(Metamodel.of(Magazine.class, "shelf"), magazines.foreignKey());
        assertFalse(magazines.joined());
    }

    @Test
    void namedTypeComesBeforeTheForeignKeyOfTheElements() {
        var coupled = list("coupled");
        var link = coupled.link();
        assertNotNull(link);
        assertEquals(ShelfMagazine.class, link.type());
        assertTrue(link.distinct());
        assertEquals(Metamodel.of(ShelfMagazine.class, "shelf"), coupled.foreignKey());
        assertEquals(Metamodel.of(ShelfMagazine.class, "magazine.id"), link.elementKey());
    }

    @Test
    void couplingTableConnectsElementsWithoutAForeignKey() {
        var tags = list("tags");
        var link = tags.link();
        assertNotNull(link);
        assertEquals(ShelfTag.class, link.type());
        assertEquals(Metamodel.of(ShelfTag.class, "shelf"), tags.foreignKey());
        assertEquals(Metamodel.of(ShelfTag.class, "id"), link.key());
        assertEquals(Metamodel.of(ShelfTag.class, "tag.id"), link.elementKey());
        assertTrue(link.distinct());
    }

    @Test
    void entityWithAnotherColumnInItsKeyIsNoCouplingTable() {
        var exception = assertThrows(PersistenceException.class, () -> ProjectionLists.of(ShelfLabels.class));
        assertTrue(exception.getMessage().contains("ShelfLabels.labels cannot be read: Label declares no foreign key to Shelf, and no "
                + "entity whose primary key is a foreign key to each of them connects the two."), exception.getMessage());
    }

    /** Loads the types of this test again, without the index of the metamodel processor. */
    private static class WithoutTypeIndex extends ClassLoader {

        WithoutTypeIndex() {
            super(ProjectionListsTest.class.getClassLoader());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                if (!name.startsWith(ProjectionListsTest.class.getName()) || findLoadedClass(name) != null) {
                    return super.loadClass(name, resolve);
                }
                try (var resource = requireNonNull(getResourceAsStream(name.replace('.', '/') + ".class"))) {
                    byte[] bytes = resource.readAllBytes();
                    return defineClass(name, bytes, 0, bytes.length);
                } catch (IOException e) {
                    throw new ClassNotFoundException(name, e);
                }
            }
        }

        @Override
        public Enumeration<URL> getResources(String name) {
            return Collections.emptyEnumeration();
        }
    }

    /** Without the index of the metamodel processor, the entities that could connect the two are not known. */
    @Test
    void couplingTableIsNotFoundWithoutTheTypeIndex() throws ClassNotFoundException {
        var view = new WithoutTypeIndex().loadClass(ShelfView.class.getName());
        var tags = RecordReflection.getRecordFields(view).stream()
                .filter(field -> field.name().equals("tags")).findFirst().orElseThrow();
        var exception = assertThrows(SqlTemplateException.class, () -> ProjectionLists.connect(tags));
        assertEquals("ShelfView.tags cannot be read: Tag declares no foreign key to Shelf, and a coupling table between the two "
                + "cannot be found without the type index, which the metamodel processor writes. Let the processor run for the "
                + "entities, name the type that connects them with @Projected(through = ...), or the path from Tag to Shelf "
                + "with @Projected(\"...\").", exception.getMessage());
    }

    @Test
    void namedKeyIsFollowed() {
        var moved = list("moved");
        assertNull(moved.link());
        assertEquals(Metamodel.of(Book.class, "previous"), moved.foreignKey());
        assertTrue(moved.joined());
        assertEquals(Metamodel.of(Book.class, "shelf"), list("books").foreignKey());
        assertFalse(list("books").joined());
    }
}
