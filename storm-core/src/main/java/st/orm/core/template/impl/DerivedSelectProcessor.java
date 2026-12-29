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

import static st.orm.ResolveScope.CASCADE;
import static st.orm.SelectMode.NESTED;

import java.util.ArrayList;
import st.orm.SqlTemplateException;
import st.orm.core.template.impl.Elements.DerivedSelect;

/**
 * Renders a {@link DerivedSelect} element: the columns of a nested select and those of further paths, each under a
 * name of its own.
 *
 * @since 1.18
 */
final class DerivedSelectProcessor implements ElementProcessor<DerivedSelect> {

    /**
     * Returns a key that represents the compiled shape of the given element.
     *
     * @param select the element to compute a key for.
     * @return an immutable key for caching.
     */
    @Override
    public Object getCompilationKey(DerivedSelect select) {
        return select;
    }

    /**
     * Compiles the given element into an {@link CompiledElement}.
     *
     * @param select the element to compile.
     * @param compiler the active compiler context.
     * @return the named columns.
     * @throws SqlTemplateException if a path does not resolve to a column.
     */
    @Override
    public CompiledElement compile(DerivedSelect select, TemplateCompiler compiler) throws SqlTemplateException {
        var columns = new ArrayList<String>();
        if (select.table() != null) {
            for (var column : compiler.getQueryModel().getColumns(select.table(), NESTED, FetchPlan.NONE)) {
                columns.add("%s AS c%d".formatted(column.toSql(), columns.size() + 1));
            }
        }
        int key = 0;
        for (var path : select.keys()) {
            for (var column : ColumnsProcessor.select(FunctionCalls.map(path, MetamodelFactory::canonical), CASCADE, compiler)) {
                columns.add("%s AS k%d".formatted(column, ++key));
            }
        }
        return new CompiledElement(String.join(", ", columns));
    }

    /**
     * A select list binds no values.
     */
    @Override
    public void bind(DerivedSelect select, TemplateBinder binder, BindHint bindHint) {
    }
}
