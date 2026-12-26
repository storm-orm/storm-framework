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

import st.orm.SqlTemplateException;
import st.orm.core.template.impl.Elements.WrittenTable;

/**
 * Processes the table an UPDATE or DELETE writes: its name with its alias, in the form the dialect gives the alias of
 * a written table. It marks the table as written, so the entity cache of its type is invalidated once the statement
 * runs.
 *
 * @since 1.17
 */
final class WrittenTableProcessor implements ElementProcessor<WrittenTable> {

    @Override
    public Object getCompilationKey(WrittenTable writtenTable) {
        return writtenTable;
    }

    @Override
    public CompiledElement compile(WrittenTable writtenTable, TemplateCompiler compiler) throws SqlTemplateException {
        var table = compiler.getQueryModel().getTable();
        compiler.setAffectedType(writtenTable.table());
        compiler.setDataType(writtenTable.table());
        return new CompiledElement("%s %s".formatted(table.name(),
                compiler.template().dialect().writtenTableAlias(table.alias())));
    }

    @Override
    public void bind(WrittenTable writtenTable, TemplateBinder binder, BindHint bindHint) {
    }
}
