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
package st.orm.jackson.model;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import st.orm.Entity;
import st.orm.Json;
import st.orm.PK;

/**
 * An account whose collections are stored as JSON, one per kind of collection.
 */
public record Account(
        @PK Integer id,
        String name,
        @Json List<String> tags,
        @Json Set<String> labels,
        @Json Map<String, String> settings,
        @Json Collection<String> aliases,
        @Nullable @Json List<String> notes
) implements Entity<Integer> {
}
