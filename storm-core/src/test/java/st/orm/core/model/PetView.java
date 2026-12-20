/*
 * Copyright 2002-2013 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package st.orm.core.model;

import java.time.LocalDate;
import org.jspecify.annotations.Nullable;
import st.orm.FK;
import st.orm.PK;
import st.orm.Persist;
import st.orm.Projection;
import st.orm.ProjectionQuery;

/**
 * Simple business object representing a pet.
 */
@ProjectionQuery("SELECT * FROM pet")
public record PetView(
        @PK Integer id,
        String name,
        @Persist(updatable = false) LocalDate birthDate,
        @FK @Persist(updatable = false) PetType type,
        @Nullable @FK Owner owner
) implements Projection<Integer> {}
