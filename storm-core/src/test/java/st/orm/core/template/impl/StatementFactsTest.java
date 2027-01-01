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
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.List;
import org.junit.jupiter.api.Test;
import st.orm.core.model.Owner_;

/** The facts of a statement are part of the key it is compiled under, so facts that differ compile on their own. */
class StatementFactsTest {

    @Test
    void factsAreEqualWhereEachOfThemIs() {
        var facts = new StatementFacts(List.of("advice"), List.of(Owner_.id), null, true, true);
        var same = new StatementFacts(List.of("advice"), List.of(Owner_.id), null, true, true);
        assertEquals(facts, same);
        assertEquals(facts.hashCode(), same.hashCode());
        assertNotEquals(facts, new StatementFacts(List.of(), List.of(Owner_.id), null, true, true));
        assertNotEquals(facts, new StatementFacts(List.of("advice"), List.of(), null, true, true));
        assertNotEquals(facts, new StatementFacts(List.of("advice"), List.of(Owner_.id), null, false, true));
        assertNotEquals(facts, new StatementFacts(List.of("advice"), List.of(Owner_.id), null, true, false));
        assertNotEquals(facts, "advice");
    }
}
