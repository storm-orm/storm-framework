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

import static st.orm.SelectMode.PK;
import static st.orm.core.template.TemplateString.wrap;
import static st.orm.core.template.impl.FunctionCalls.isCall;
import static st.orm.core.template.impl.RecordReflection.findPkField;

import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.Navigable;
import st.orm.core.template.TemplateString;
import st.orm.core.template.impl.Elements.Select;
import st.orm.core.template.impl.Elements.SelectedRows;

/**
 * The select list of a query, as far as it decides which rows the query returns. A statement that counts or tests those
 * rows selects no more than that.
 *
 * <ul>
 *   <li>A field does not decide on the rows.</li>
 *   <li>The first record does: a row without it is not returned. Any other record can be absent.</li>
 *   <li>A list with text can, as an aggregate makes one row of all. Its text is not read, so such a list stays as it is
 *       written.</li>
 * </ul>
 *
 * @param fromType the table of the query, whose rows it reads whatever it selects of them.
 * @param template the template of the select list.
 * @since 1.18
 */
record SelectList(Class<? extends Data> fromType, TemplateString template) {

    /** A column for a derived table that needs none. Named, since not every database accepts one without a name. */
    private static final TemplateString CONSTANT = TemplateString.of("1 AS one");

    /** Returns whether the list is a field or a record, so that it makes no other rows of those of the query. */
    boolean keepsRows() {
        return isField() || record() != null;
    }

    /**
     * Returns the select clause that selects the given expression for each row of a query whose rows this list keeps.
     *
     * @param expression the expression.
     */
    TemplateString rows(TemplateString expression) {
        var record = record();
        // The table of the query is there in each row, and any other table decides which rows there are.
        return record == null || record.table() == fromType
                ? expression
                : TemplateString.combine(expression, wrap(new SelectedRows(record, true)));
    }

    /**
     * Returns the select clause that gives the rows of this list with as few columns as tell them apart, or
     * {@code null} if the list has to stay as it is written. The names of the columns differ from each other, as a
     * derived table asks for: they are those of one table.
     *
     * @param distinct whether the query selects distinct rows.
     */
    @Nullable
    TemplateString derived(boolean distinct) {
        if (!keepsRows()) {
            return null;
        }
        if (!distinct) {
            return rows(CONSTANT);
        }
        var record = record();
        if (record == null) {
            return template;
        }
        return findPkField(record.table()).isPresent() ? rows(wrap(new Select(record.table(), PK))) : null;
    }

    /** Returns the value a template consists of, or {@code null} if it has text or more than one value. */
    static @Nullable Object valueOf(TemplateString template) {
        return template.values().size() == 1 && template.fragments().stream().allMatch(String::isEmpty)
                ? template.values().getFirst()
                : null;
    }

    /** Returns whether the list is a field. A function call is none, as it can be to an aggregate. */
    private boolean isField() {
        return valueOf(template) instanceof Navigable<?, ?> field && !isCall(field);
    }

    /** Returns the select of the record the list consists of, or {@code null} if it is something else. */
    @Nullable Select record() {
        return switch (valueOf(template)) {
            case Class<?> type when Data.class.isAssignableFrom(type) -> new Select(type.asSubclass(Data.class));
            case Select select -> select;
            case null, default -> null;
        };
    }
}
