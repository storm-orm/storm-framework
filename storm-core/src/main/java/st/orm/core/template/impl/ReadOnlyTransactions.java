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

import st.orm.ReadOnlyTransactionException;

/**
 * The refusal of a write in a read-only transaction, worded the same wherever the write is refused: where its
 * statement is issued, and in a repository that decides before that whether there is a statement to issue.
 *
 * @since 1.17
 */
public final class ReadOnlyTransactions {

    private ReadOnlyTransactions() {
    }

    /**
     * Returns the exception that refuses the given operation in a read-only transaction.
     *
     * @param operation the operation as the message names it, such as {@code UPDATE}.
     * @return the exception to throw.
     */
    public static ReadOnlyTransactionException refusal(String operation) {
        return new ReadOnlyTransactionException(
                "Cannot execute %s in a read-only transaction; a write needs a transaction of its own, opened with REQUIRES_NEW, or a read-write enclosing transaction."
                        .formatted(operation));
    }
}
