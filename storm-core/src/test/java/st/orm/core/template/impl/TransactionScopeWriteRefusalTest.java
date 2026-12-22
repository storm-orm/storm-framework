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
import static st.orm.core.template.impl.TransactionScope.WriteRefusal.ACCEPTED;
import static st.orm.core.template.impl.TransactionScope.WriteRefusal.DECIDED_ON_OPEN;
import static st.orm.core.template.impl.TransactionScope.WriteRefusal.REFUSED;

import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import st.orm.Entity;
import st.orm.TransactionIsolation;
import st.orm.TransactionOptions;
import st.orm.TransactionPropagation;
import st.orm.core.spi.CacheRetention;
import st.orm.core.spi.EntityCache;
import st.orm.core.spi.TransactionContext;
import st.orm.core.spi.TransactionTemplate;
import st.orm.core.spi.TransactionTemplateProvider;

/**
 * What is known about a write before the transaction block it runs in has opened its frame, for a provider whose
 * own transaction, one it did not open through a block, may be read-only.
 */
class TransactionScopeWriteRefusalTest {

    private static final TransactionOptions READ_ONLY = TransactionOptions.defaults().withReadOnly(true);
    private static final TransactionOptions READ_WRITE = TransactionOptions.defaults().withReadOnly(false);

    /** A provider with a transaction of its own in the given mode, or with none for {@code null}. */
    private static TransactionTemplateProvider provider(@Nullable Boolean readOnly) {
        TransactionContext context = readOnly == null ? null : new TransactionContext() {
            @Override
            public boolean isReadOnly() {
                return readOnly;
            }

            @Override
            public EntityCache<? extends Entity<?>, ?> entityCache(Class<? extends Entity<?>> entityType,
                                                                   CacheRetention retention) {
                throw new UnsupportedOperationException();
            }

            @Override
            public EntityCache<? extends Entity<?>, ?> getEntityCache(Class<? extends Entity<?>> entityType) {
                throw new UnsupportedOperationException();
            }

            @Override
            public @Nullable EntityCache<? extends Entity<?>, ?> findEntityCache(
                    Class<? extends Entity<?>> entityType) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void clearAllEntityCaches() {
                throw new UnsupportedOperationException();
            }

            @Override
            public <T> Decorator<T> getDecorator(Class<T> resourceType) {
                throw new UnsupportedOperationException();
            }
        };
        return () -> new TransactionTemplate() {
            @Override
            public TransactionTemplate propagation(TransactionPropagation propagation) {
                throw new UnsupportedOperationException();
            }

            @Override
            public TransactionTemplate isolation(TransactionIsolation isolation) {
                throw new UnsupportedOperationException();
            }

            @Override
            public TransactionTemplate readOnly(boolean readOnly) {
                throw new UnsupportedOperationException();
            }

            @Override
            public TransactionTemplate timeout(int timeoutSeconds) {
                throw new UnsupportedOperationException();
            }

            @Override
            public TransactionHandle open(@Nullable TransactionContext existing, boolean suspendMode) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Optional<TransactionContext> currentContext() {
                return Optional.ofNullable(context);
            }

            @Override
            public ThreadLocal<TransactionContext> contextHolder() {
                throw new UnsupportedOperationException();
            }
        };
    }

    @Test
    void outsideABlockTheTransactionOfTheProviderDecides() {
        assertEquals(ACCEPTED, TransactionScope.peekWriteRefusal(provider(null)));
        assertEquals(ACCEPTED, TransactionScope.peekWriteRefusal(provider(false)));
        assertEquals(REFUSED, TransactionScope.peekWriteRefusal(provider(true)));
    }

    @Test
    void aBlockThatHasNotOpenedIsDecidedOnOpenWhenAReadOnlyTransactionIsInReach() {
        var block = TransactionScope.open(READ_WRITE, false);
        try {
            assertEquals(ACCEPTED, TransactionScope.peekWriteRefusal(provider(null)));
            assertEquals(ACCEPTED, TransactionScope.peekWriteRefusal(provider(false)));
            // The block joins the provider's read-only transaction, or leaves it, as its propagation says.
            assertEquals(DECIDED_ON_OPEN, TransactionScope.peekWriteRefusal(provider(true)));
        } finally {
            block.close();
        }
    }

    @Test
    void aBlockThatDeclaresReadOnlyIsDecidedOnOpen() {
        var block = TransactionScope.open(READ_ONLY, false);
        try {
            assertEquals(DECIDED_ON_OPEN, TransactionScope.peekWriteRefusal(provider(null)));
            var inner = TransactionScope.open(READ_WRITE, false);
            try {
                assertEquals(DECIDED_ON_OPEN, TransactionScope.peekWriteRefusal(provider(null)));
            } finally {
                inner.close();
            }
        } finally {
            block.close();
        }
    }
}
