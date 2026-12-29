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

import java.io.IOException;
import st.orm.core.repository.EntityRepository;

/** A repository as Kotlin compiles it: the body of the interface method is a static method of {@link DefaultImpls}. */
public interface ExportingCustomerRepository extends EntityRepository<Customer, Integer> {

    void export() throws IOException;

    final class DefaultImpls {

        private DefaultImpls() {
        }

        public static void export(ExportingCustomerRepository customers) throws IOException {
            throw new IOException("disk full");
        }
    }
}
