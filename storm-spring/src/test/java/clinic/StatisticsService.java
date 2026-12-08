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
package clinic;

import st.orm.AcceptAdvice;
import st.orm.core.template.ORMTemplate;

/**
 * A service outside Storm's packages, so that the call site walker treats it as application code, whose methods
 * read on a template that may or may not take part in the Spring transaction around them.
 */
public class StatisticsService {
    private final ORMTemplate orm;

    public StatisticsService(ORMTemplate orm) {
        this.orm = orm;
    }

    public long countVisits() {
        return orm.query("SELECT COUNT(*) FROM unjoined_visit").getSingleResult(Long.class);
    }

    @AcceptAdvice("unjoined-transaction")
    public long countVisitsOnPurpose() {
        return orm.query("SELECT COUNT(*) FROM unjoined_visit").getSingleResult(Long.class);
    }
}
