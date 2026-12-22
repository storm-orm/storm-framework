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
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.lang.ref.WeakReference;
import java.util.List;
import org.junit.jupiter.api.Test;
import st.orm.Entity;
import st.orm.PK;
import st.orm.Ref;

/**
 * The refs and records of one JSON read: equal unloaded refs are one instance, loaded refs and records are shared
 * by the JSON they are read from, and none stands in for another.
 */
class InstanceSharingTest {

    record Owner(@PK Integer id, String name) implements Entity<Integer> {}

    record Pet(@PK Integer id, String name) implements Entity<Integer> {}

    @Test
    void equalUnloadedRefsAreOneInstance() {
        var sharing = new InstanceSharing();
        Ref<Owner> first = Ref.of(Owner.class, 1);
        assertSame(first, sharing.unloaded(first));
        assertSame(first, sharing.unloaded(Ref.of(Owner.class, 1)));
        assertNotSame(first, sharing.unloaded(Ref.of(Owner.class, 2)));
        assertNotSame(first, sharing.unloaded(Ref.of(Pet.class, 1)));
        assertNull(sharing.<Owner>unloaded(null));
    }

    @Test
    void aLoadedRefIsSharedByTheJsonItIsReadFrom() {
        var sharing = new InstanceSharing();
        var source = List.of("id", 1, "name", "Betty");
        assertNull(sharing.loaded(Owner.class, source));
        Ref<Owner> first = Ref.of(new Owner(1, "Betty"));
        assertSame(first, sharing.loaded(Owner.class, source, first));
        assertSame(first, sharing.loaded(Owner.class, List.of("id", 1, "name", "Betty")));
        // The same key with other content is another record, and the same JSON is another ref for another type.
        assertNull(sharing.loaded(Owner.class, List.of("id", 1, "name", "Elizabeth")));
        assertNull(sharing.loaded(Pet.class, source));
        assertNull(sharing.loaded(Owner.class, source, null));
    }

    @Test
    void aRecordIsSharedByTheJsonItIsReadFrom() {
        var sharing = new InstanceSharing();
        assertNull(sharing.record(Owner.class, "betty"));
        var first = new Owner(1, "Betty");
        assertSame(first, sharing.record(Owner.class, "betty", first));
        assertSame(first, sharing.record(Owner.class, "betty"));
        assertNull(sharing.record(Owner.class, "elizabeth"));
        assertNull(sharing.record(Pet.class, "betty"));
        assertNull(sharing.<Owner>record(Owner.class, "betty", null));
        // A record and a loaded ref read from the same JSON are kept apart.
        assertNull(sharing.loaded(Owner.class, "betty"));
    }

    @Test
    void anUnloadedRefStaysUnloadedNextToItsLoadedForm() {
        var sharing = new InstanceSharing();
        Ref<Owner> loaded = sharing.loaded(Owner.class, "betty", Ref.of(new Owner(1, "Betty")));
        Ref<Owner> unloaded = sharing.unloaded(Ref.of(Owner.class, 1));
        assertEquals(loaded, unloaded);
        assertNotSame(loaded, unloaded);
        assertFalse(unloaded.isLoaded());
    }

    @Test
    void aLoadedRefThatIsNoLongerHeldIsReleasedWithItsJson() throws Exception {
        var sharing = new InstanceSharing();
        var released = new WeakReference<>(sharing.loaded(Owner.class, "betty", Ref.of(new Owner(1, "Betty"))));
        for (int attempt = 0; attempt < 50 && released.get() != null; attempt++) {
            System.gc();
            Thread.sleep(20);
        }
        assertNull(released.get());
        assertNull(sharing.loaded(Owner.class, "betty"));
        // The source is recorded again by the next occurrence.
        Ref<Owner> next = Ref.of(new Owner(1, "Betty"));
        assertSame(next, sharing.loaded(Owner.class, "betty", next));
        assertSame(next, sharing.loaded(Owner.class, "betty"));
    }
}
