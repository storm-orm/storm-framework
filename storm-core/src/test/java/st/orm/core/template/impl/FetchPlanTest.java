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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import st.orm.PersistenceException;
import st.orm.core.model.PetOwnerCityRef;
import st.orm.core.model.PetOwnerRef;
import st.orm.core.template.impl.Elements.Fetch;

/**
 * Equivalent plans compare equal, however their paths were spelled, so they share a compiled statement.
 */
public class FetchPlanTest {

    @Test
    public void pathsArePrefixClosed() {
        assertEquals(Set.of("city", "city.country"), FetchPlan.of(Set.of("city.country")).paths());
    }

    @Test
    public void equivalentPlansCompareEqual() {
        assertEquals(new Fetch(FetchPlan.of(Set.of("city", "city.country"))), new Fetch(FetchPlan.of(Set.of("city.country"))));
        assertEquals(new Fetch(FetchPlan.of(List.of("city.country", "city"))), new Fetch(FetchPlan.of(List.of("city.country"))));
    }

    @Test
    public void emptyPlanIsEmpty() {
        assertSame(FetchPlan.NONE, FetchPlan.of(Set.of()));
        assertTrue(FetchPlan.NONE.isEmpty());
    }

    @Test
    public void aPlanResolvesTheReferencesOfBothPlans() {
        var city = FetchPlan.of(List.of("city"));
        var type = FetchPlan.of(List.of("type"));
        assertEquals(Set.of("city", "type"), city.and(type).paths());
        assertSame(city, city.and(FetchPlan.NONE));
        assertSame(city, FetchPlan.NONE.and(city));
        assertSame(city, city.and(FetchPlan.of(List.of("city"))));
    }

    @Test
    public void theSamePathsOfATypeAreValidatedAndClosedOnce() {
        var plan = FetchPlan.NONE.with(PetOwnerCityRef.class, List.of("owner.city"));
        assertEquals(Set.of("owner", "owner.city"), plan.paths());
        assertSame(plan, FetchPlan.NONE.with(PetOwnerCityRef.class, List.of("owner.city")));
    }

    @Test
    public void pathsAccumulateInAnyOrder() {
        var outerFirst = FetchPlan.NONE.with(PetOwnerCityRef.class, List.of("owner"))
                .with(PetOwnerCityRef.class, List.of("owner.city"));
        var innerFirst = FetchPlan.NONE.with(PetOwnerCityRef.class, List.of("owner.city"))
                .with(PetOwnerCityRef.class, List.of("owner"));
        assertEquals(outerFirst, innerFirst);
        assertEquals(Set.of("owner", "owner.city"), outerFirst.paths());
    }

    @Test
    public void aPathThatCrossesNoReferenceIsRefusedEachTime() {
        // The owner of PetOwnerRef is a reference, so the plan holds "owner". The city of that owner is no reference.
        var plan = FetchPlan.NONE.with(PetOwnerRef.class, List.of("owner"));
        for (int i = 0; i < 2; i++) {
            assertThrows(PersistenceException.class, () -> plan.with(PetOwnerRef.class, List.of("name")));
        }
        assertFalse(plan.fetches("name"));
    }
}
