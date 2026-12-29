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

import static java.util.Objects.requireNonNull;

import java.lang.ref.WeakReference;

/** The cache registry must not keep application-provided resolvers alive through its keys. */
final class IdentityKey extends WeakReference<Object> {
    private final int hash;

    IdentityKey(Object ref) {
        super(requireNonNull(ref, "ref"));
        hash = System.identityHashCode(ref);
    }

    @Override public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        var ref = get();
        return ref != null && o instanceof IdentityKey other && other.refersTo(ref);
    }

    @Override public int hashCode() {
        return hash;    // Eviction still needs the original hash after collection.
    }

    @Override public String toString() {
        var ref = get();
        return "IdentityKey(" + (ref == null ? "cleared" : ref.getClass().getName()) + "@" + Integer.toHexString(hash) + ")";
    }
}
