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

import st.orm.JoinType;

/**
 * The inner join of the rows a list goes through. A path from their type names this join, also where the elements of the
 * list refer to a row of that type themselves.
 *
 * @since 1.18
 */
enum LinkJoinType implements JoinType {
    LINK;

    @Override
    public String sql() {
        return JoinType.inner().sql();
    }
}
