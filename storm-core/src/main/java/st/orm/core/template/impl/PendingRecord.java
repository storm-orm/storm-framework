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

/**
 * A record that is read from its row, whose lists are not complete yet.
 *
 * <p>A constructor may copy or check the lists it receives, so a record with lists is constructed once, with its lists
 * complete. A record without lists is constructed as its row is read.</p>
 *
 * @param <T> the type of the record.
 * @since 1.18
 */
final class PendingRecord<T> {

    private static final Object[] NO_ARGUMENTS = {};

    /** Constructs a record from its arguments. */
    @FunctionalInterface
    interface Construction<T> {
        T construct(Object[] arguments) throws SqlTemplateException;
    }

    private final Object[] arguments;
    private final Construction<T> construction;
    private final @Nullable List<PendingRecord<?>> elements;

    /**
     * Creates a record whose lists are read by other statements.
     *
     * @param arguments the constructor arguments, one per component.
     * @param construction constructs the record.
     */
    PendingRecord(Object[] arguments, Construction<T> construction) {
        this(arguments, construction, null);
    }

    /**
     * Creates a record that holds no lists, and is constructed already.
     *
     * @param record the record.
     */
    static <T> PendingRecord<T> of(T record) {
        return new PendingRecord<>(NO_ARGUMENTS, arguments -> record);
    }

    private PendingRecord(Object[] arguments, Construction<T> construction, @Nullable List<PendingRecord<?>> elements) {
        this.arguments = arguments;
        this.construction = construction;
        this.elements = elements;
    }

    /**
     * Returns this record with an empty list for the elements the same statement reads.
     */
    PendingRecord<T> withElements() {
        return new PendingRecord<>(arguments, construction, new ArrayList<>());
    }

    /**
     * Returns the elements of its joined list, or {@code null} when the statement that read the record joins none.
     */
    @Nullable List<PendingRecord<?>> elements() {
        return elements;
    }

    /**
     * Returns the value of a component.
     *
     * @param component the position of the component.
     */
    Object value(int component) {
        return arguments[component];
    }

    /**
     * Sets a list of the record.
     *
     * @param component the position of the list among the components.
     * @param list the elements of the list.
     */
    void setList(int component, List<?> list) {
        arguments[component] = list;
    }

    /**
     * Returns the record, constructed from its arguments when it holds lists.
     *
     * @return the record.
     * @throws SqlTemplateException if the record could not be created.
     */
    T construct() throws SqlTemplateException {
        return construction.construct(arguments);
    }
}
