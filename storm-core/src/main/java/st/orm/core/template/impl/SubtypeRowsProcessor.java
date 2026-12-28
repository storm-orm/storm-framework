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

import java.util.List;
import st.orm.SqlTemplateException;
import st.orm.core.template.impl.Elements.SubtypeRows;
import st.orm.core.template.impl.WhereProcessor.WhereBindHint;

/**
 * Renders a {@link SubtypeRows} element: a WHERE clause that holds the discriminator of the subtype alone, or nothing
 * for a statement that reads the rows of every subtype.
 *
 * @since 1.18
 */
final class SubtypeRowsProcessor implements ElementProcessor<SubtypeRows> {

    /**
     * Returns a key that represents the compiled shape of the given element.
     *
     * <p>The compilation key is used for caching compiled results. It must include all fields that can affect the
     * compilation output (SQL text, emitted fragments, placeholder shape, etc.). The key is compared using
     * value-based equality, so it should be immutable and implement stable {@code equals}/{@code hashCode}.</p>
     *
     * @param rows the element to compute a key for.
     * @return an immutable key for caching, or {@code null} if the element (or its compilation) cannot be cached.
     */
    @Override
    public Object getCompilationKey(SubtypeRows rows) {
        return rows;
    }

    /**
     * Compiles the given element into an {@link CompiledElement}.
     *
     * @param rows the element to compile.
     * @param compiler the active compiler context.
     * @return the compiled result for this element.
     * @throws SqlTemplateException if compilation fails.
     */
    @Override
    public CompiledElement compile(SubtypeRows rows, TemplateCompiler compiler) throws SqlTemplateException {
        if (rows.subtype() == null) {
            return new CompiledElement("");
        }
        var discriminator = SubtypeDiscriminator.of(rows.subtype()).orElseThrow();
        return new CompiledElement(
                "\nWHERE " + discriminator.predicate(compiler.getQueryModel().getTable().alias(), compiler),
                new WhereBindHint(List.of(), discriminator));
    }

    /**
     * Performs post-processing after compilation, typically binding runtime values for the element.
     *
     * @param rows the element that was compiled.
     * @param binder the binder used to bind runtime values.
     * @param bindHint the bind hint for the element, providing additional context for binding.
     */
    @Override
    public void bind(SubtypeRows rows, TemplateBinder binder, BindHint bindHint) {
        if (bindHint instanceof WhereBindHint(var ignore, var discriminator) && discriminator != null) {
            binder.bindParameter(discriminator.value());
        }
    }
}
