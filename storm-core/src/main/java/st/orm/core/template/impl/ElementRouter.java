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

import static java.util.Map.entry;

import java.util.Map;
import st.orm.Element;
import st.orm.core.template.impl.Elements.Alias;
import st.orm.core.template.impl.Elements.BindVar;
import st.orm.core.template.impl.Elements.Column;
import st.orm.core.template.impl.Elements.Columns;
import st.orm.core.template.impl.Elements.Correlation;
import st.orm.core.template.impl.Elements.Cursor;
import st.orm.core.template.impl.Elements.Delete;
import st.orm.core.template.impl.Elements.DerivedSelect;
import st.orm.core.template.impl.Elements.DistinctRows;
import st.orm.core.template.impl.Elements.Fetch;
import st.orm.core.template.impl.Elements.From;
import st.orm.core.template.impl.Elements.Insert;
import st.orm.core.template.impl.Elements.JoinedTables;
import st.orm.core.template.impl.Elements.Param;
import st.orm.core.template.impl.Elements.RelationKey;
import st.orm.core.template.impl.Elements.Select;
import st.orm.core.template.impl.Elements.SelectedRows;
import st.orm.core.template.impl.Elements.Set;
import st.orm.core.template.impl.Elements.Subquery;
import st.orm.core.template.impl.Elements.SubtypeRows;
import st.orm.core.template.impl.Elements.Table;
import st.orm.core.template.impl.Elements.Unsafe;
import st.orm.core.template.impl.Elements.Update;
import st.orm.core.template.impl.Elements.UpdateTarget;
import st.orm.core.template.impl.Elements.Values;
import st.orm.core.template.impl.Elements.Where;
import st.orm.core.template.impl.Elements.WrittenTable;
import st.orm.core.template.impl.SqlTemplateImpl.Wrapped;

/**
 * Finds the processor that compiles and binds an element.
 */
final class ElementRouter {

    /** Consulted several times for every element of every statement that is built, hence a table and not a switch. */
    static final Map<Class<? extends Element>, ElementProcessor<?>> PROCESSORS = Map.ofEntries(
            entry(Select.class, new SelectProcessor()),
            entry(Insert.class, new InsertProcessor()),
            entry(Update.class, new UpdateProcessor()),
            entry(UpdateTarget.class, new UpdateProcessor.TargetProcessor()),
            entry(WrittenTable.class, new WrittenTableProcessor()),
            entry(Delete.class, new DeleteProcessor()),
            entry(From.class, new FromProcessor()),
            entry(Join.class, new JoinProcessor()),
            entry(JoinedTables.class, new JoinedTablesProcessor()),
            entry(DistinctRows.class, new DistinctRowsProcessor()),
            entry(Table.class, new TableProcessor()),
            entry(Alias.class, new AliasProcessor()),
            entry(Column.class, new ColumnProcessor()),
            entry(Columns.class, new ColumnsProcessor()),
            entry(Fetch.class, new FetchProcessor()),
            entry(SelectedRows.class, new SelectedRowsProcessor()),
            entry(SubtypeRows.class, new SubtypeRowsProcessor()),
            entry(Cursor.class, new CursorProcessor()),
            entry(DerivedSelect.class, new DerivedSelectProcessor()),
            entry(Set.class, new SetProcessor()),
            entry(Where.class, new WhereProcessor()),
            entry(Values.class, new ValuesProcessor()),
            entry(Param.class, new ParamProcessor()),
            entry(BindVar.class, new VarProcessor()),
            entry(Subquery.class, new SubqueryProcessor()),
            entry(Unsafe.class, new UnsafeProcessor()),
            entry(Cacheable.class, new CacheableProcessor()),
            entry(RelationKey.class, new RelationKeyProcessor()),
            entry(Correlation.class, new RelationKeyProcessor.CorrelationProcessor()));

    private ElementRouter() {}

    /**
     * Returns the processor of the given element.
     *
     * @param element the element.
     * @return the processor of the element's type.
     * @throws IllegalStateException if the element has no processor, which a {@link Wrapped} element never has: the
     * elements it holds are processed one by one.
     */
    static ElementProcessor<Element> getElementProcessor(Element element) {
        //noinspection unchecked
        var processor = (ElementProcessor<Element>) PROCESSORS.get(element.getClass());
        if (processor == null) {
            throw new IllegalStateException("Unsupported element type: %s.".formatted(element.getClass().getName()));
        }
        return processor;
    }
}
