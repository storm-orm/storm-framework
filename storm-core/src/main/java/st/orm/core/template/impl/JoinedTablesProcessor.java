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

import st.orm.core.template.impl.Elements.JoinedTables;

/**
 * A processor for the place of the joins of a statement, where {@link TemplatePreparation} puts the joins themselves. The
 * element is left in a statement that has none.
 */
final class JoinedTablesProcessor implements ElementProcessor<JoinedTables> {

    /**
     * Returns a key that represents the compiled shape of the given element.
     *
     * @param joinedTables the element to compute a key for.
     * @return an immutable key for caching.
     */
    @Override
    public Object getCompilationKey(JoinedTables joinedTables) {
        return joinedTables;
    }

    /**
     * Compiles the given element into an {@link CompiledElement}.
     *
     * @param joinedTables the element to compile.
     * @param compiler the active compiler context.
     * @return the compiled result for this element, which has no text.
     */
    @Override
    public CompiledElement compile(JoinedTables joinedTables, TemplateCompiler compiler) {
        return new CompiledElement("");
    }

    /**
     * Binds nothing, as the element has no values.
     *
     * @param joinedTables the element that was compiled.
     * @param binder the binder used to bind runtime values.
     * @param bindHint the bind hint for the element, providing additional context for binding.
     */
    @Override
    public void bind(JoinedTables joinedTables, TemplateBinder binder, BindHint bindHint) {
    }
}
