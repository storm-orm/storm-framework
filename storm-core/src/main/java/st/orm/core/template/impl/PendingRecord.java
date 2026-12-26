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

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import st.orm.SqlTemplateException;
import st.orm.core.template.impl.ObjectMapperFactory.Construction;

/**
 * A record that is read from its row and not constructed yet, because the lists it holds are not complete.
 *
 * <p>A constructor may copy or check the lists it receives, so a record is constructed once, with its lists
 * complete.</p>
 *
 * @param arguments the constructor arguments, one per component; the ones of lists are set before construction.
 * @param construction constructs the record.
 * @param elements the elements of its joined list, or {@code null} when the statement that read the record joins none.
 * @param <T> the type of the record.
 * @since 1.18
 */
record PendingRecord<T>(Object[] arguments, Construction<T> construction, @Nullable List<PendingRecord<?>> elements) {

    PendingRecord(Object[] arguments, Construction<T> construction) {
        this(arguments, construction, null);
    }

    /**
     * Returns this record with an empty list for the elements the same statement reads.
     */
    PendingRecord<T> withElements() {
        return new PendingRecord<>(arguments, construction, new ArrayList<>());
    }

    /**
     * Constructs the record from its arguments.
     *
     * @return the record.
     * @throws SqlTemplateException if the record could not be created.
     */
    T construct() throws SqlTemplateException {
        return construction.construct(arguments, 0);
    }
}
