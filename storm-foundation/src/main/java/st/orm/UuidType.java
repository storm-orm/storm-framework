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
package st.orm;

/**
 * Defines how a {@link java.util.UUID} is stored.
 *
 * @since 1.18
 */
public enum UuidType {
    /**
     * Store in the type the database has for a UUID, or as a text where it has none (default).
     */
    NATIVE,

    /**
     * Store as a text of 36 characters.
     */
    TEXT,

    /**
     * Store as 16 bytes, the most significant byte first.
     */
    BINARY
}
