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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import st.orm.Entity;
import st.orm.PK;
import st.orm.core.model.Owner;
import st.orm.core.spi.TypeDiscovery;

class ExposedDataTypesTest {

    record Exposed(@PK Integer id) implements Entity<Integer> {}

    private record Hidden(@PK Integer id) implements Entity<Integer> {}

    private static final class Holder {
        record NestedInPrivate(@PK Integer id) implements Entity<Integer> {}
    }

    @Test
    void aPrivateTypeOrOneNestedInAPrivateTypeIsNotExposed() {
        assertTrue(ExposedDataTypes.isExposed(Owner.class));
        assertTrue(ExposedDataTypes.isExposed(Exposed.class));
        assertFalse(ExposedDataTypes.isExposed(Hidden.class));
        assertFalse(ExposedDataTypes.isExposed(Holder.NestedInPrivate.class));
    }

    @Test
    void privateTypesAreIndexedButLeftOutOfTheExposedTypes() {
        assertTrue(TypeDiscovery.getDataTypes().contains(Hidden.class), "the index lists the private entity");
        assertFalse(ExposedDataTypes.get().contains(Hidden.class), "whole-model work leaves it out");
        assertTrue(ExposedDataTypes.get().contains(Exposed.class));
        assertTrue(ExposedDataTypes.get().contains(Owner.class));
    }
}
