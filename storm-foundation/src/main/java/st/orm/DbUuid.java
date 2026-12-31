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

import static java.lang.annotation.ElementType.PARAMETER;
import static java.lang.annotation.ElementType.RECORD_COMPONENT;
import static java.lang.annotation.RetentionPolicy.RUNTIME;
import static st.orm.UuidType.NATIVE;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;

/**
 * Specifies how a {@link java.util.UUID} is stored in its column.
 *
 * <p>By default, a UUID is stored in the type the database has for it. Use {@code @DbUuid(UuidType.TEXT)} for a text
 * column and {@code @DbUuid(UuidType.BINARY)} for a column of 16 bytes. The field holds a UUID in every case.</p>
 *
 * <p>On a primary key, or on a component of a compound key, the annotation applies to every foreign key that refers to
 * it as well. A foreign key does not declare it.</p>
 *
 * @since 1.18
 */
@Target({RECORD_COMPONENT, PARAMETER})
@Retention(RUNTIME)
public @interface DbUuid {

    /**
     * The form the UUID is stored in.
     *
     * @return the form the UUID is stored in.
     */
    UuidType value() default NATIVE;
}
