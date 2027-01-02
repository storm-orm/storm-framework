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

import static java.util.stream.Collectors.joining;
import static st.orm.core.template.impl.Elements.Clause.GROUP_BY;

import java.util.List;
import st.orm.Metamodel;
import st.orm.ResolveScope;
import st.orm.SqlFunction;
import st.orm.SqlTemplateException;
import st.orm.core.template.Column;
import st.orm.core.template.impl.Elements.Columns;

/**
 * Renders a {@link Columns} element: every column the metamodel resolves to, comma-separated.
 *
 * <p>Resolution mirrors {@link ColumnProcessor}, but where a {@code Column} requires the metamodel to resolve to
 * exactly one column, this processor accepts multi-column paths (a foreign key to a table with a compound primary
 * key, or an inline record) and expands them in model column order. This is the expansion used by the
 * {@code groupBy} and {@code orderBy} metamodel overloads, keeping their column resolution identical to predicate
 * resolution.</p>
 *
 * @since 1.13
 */
final class ColumnsProcessor implements ElementProcessor<Columns> {

    /**
     * Returns a key that represents the compiled shape of the given element.
     *
     * <p>The compilation key is used for caching compiled results. It must include all fields that can affect the
     * compilation output (SQL text, emitted fragments, placeholder shape, etc.). The key is compared using
     * value-based equality, so it should be immutable and implement stable {@code equals}/{@code hashCode}.</p>
     *
     * @param columns the element to compute a key for.
     * @return an immutable key for caching, or {@code null} if the element (or its compilation) cannot be cached.
     */
    @Override
    public Object getCompilationKey(Columns columns) {
        return columns;
    }

    /**
     * Compiles the given element into an {@link CompiledElement}.
     *
     * <p>This method is responsible for producing the compile-time representation of the element. It must not perform
     * runtime binding. Any binding should be deferred to {@link #bind(Columns, TemplateBinder, BindHint)}.</p>
     *
     * @param columns the element to compile.
     * @param compiler the active compiler context.
     * @return the compiled result for this element.
     * @throws SqlTemplateException if compilation fails.
     */
    @Override
    public CompiledElement compile(Columns columns, TemplateCompiler compiler)
            throws SqlTemplateException {
        var sql = new StringBuilder();
        for (var field : columns.fields()) {
            if (!sql.isEmpty()) {
                sql.append(", ");
            }
            sql.append(render(field, columns, compiler));
        }
        return new CompiledElement(sql.toString());
    }

    /**
     * Renders one path: every column it resolves to, in model column order.
     */
    private static String render(Metamodel<?, ?> metamodel, Columns columns, TemplateCompiler compiler)
            throws SqlTemplateException {
        String suffix = columns.clause().isDescending() ? " DESC" : "";
        if (metamodel instanceof SqlFunction.Call<?, ?>) {
            return select(metamodel, columns.scope(), compiler).getFirst() + suffix;
        }
        var resolved = resolve(metamodel, compiler);
        if (columns.clause() == GROUP_BY
                && compiler.findQueryModel().map(model -> model.getTable().type() == metamodel.tableType()).orElse(false)) {
            // Grouped rows read in the order of an index on the group columns come out grouped, without sorting them
            // into groups first. Only the group columns of the query's own table can be read that way.
            ColumnUsage.record(resolved, IndexUsage.Kind.GROUP, compiler);
        }
        if (columns.clause() == GROUP_BY) {
            var declared = compiler.getModel(metamodel.tableType()).declaredColumns();
            if (isKey(resolved, declared)) {
                // The caller stated one row per row of this table, and the dialect states what it takes to express
                // that. Any other path is emitted as written: a foreign key names a row of the table it refers to, and
                // the other columns of its own table differ within that group.
                resolved = compiler.dialect().groupBy(resolved, declared);
            }
        }
        String prefix = ColumnProcessor.aliasPrefix(metamodel, columns.scope(), compiler);
        return resolved.stream()
                .map(column -> prefix + column.qualifiedName(compiler.dialect()) + suffix)
                .collect(joining(", "));
    }

    /** Returns whether the columns are the key of the table that declares the others. */
    private static boolean isKey(List<Column> columns, List<Column> declared) {
        return columns.stream().allMatch(Column::primaryKey)
                && columns.size() == declared.stream().filter(Column::primaryKey).count();
    }

    /**
     * Renders the values a path names: every column it resolves to, in model column order, or the one value of a
     * function call, which renders around the single column it is applied to.
     */
    static List<String> select(Metamodel<?, ?> metamodel, ResolveScope scope, TemplateCompiler compiler)
            throws SqlTemplateException {
        var column = FunctionCalls.column(metamodel);
        var resolved = resolve(column, compiler);
        if (column != metamodel && resolved.size() != 1) {
            throw new SqlTemplateException("%s applies a SQL function to %s, which spans %d columns. Name one of its fields instead."
                    .formatted(metamodel, column.fieldPath(), resolved.size()));
        }
        String prefix = ColumnProcessor.aliasPrefix(column, scope, compiler);
        return resolved.stream()
                .map(it -> FunctionCalls.render(metamodel, prefix + it.qualifiedName(compiler.dialect())))
                .toList();
    }

    /**
     * Returns the columns a path resolves to on the table that holds them, in model column order.
     */
    static List<Column> resolve(Metamodel<?, ?> metamodel, TemplateCompiler compiler) throws SqlTemplateException {
        var resolved = compiler.getModel(metamodel.tableType()).getColumns(metamodel);
        if (resolved.isEmpty()) {
            throw new SqlTemplateException("No columns found for metamodel: %s.%s.%s"
                    .formatted(metamodel.fieldType(), metamodel.path(), metamodel.field()));
        }
        return resolved;
    }

    /**
     * Performs post-processing after compilation, typically binding runtime values for the element.
     *
     * <p>This method is called after the element has been compiled. Typical responsibilities include binding
     * parameters, registering bind variables, or applying runtime-only adjustments that must not affect the compiled
     * SQL shape.</p>
     *
     * @param columns the element that was compiled.
     * @param binder the binder used to bind runtime values.
     * @param bindHint the bind hint for the element, providing additional context for binding.
     */
    @Override
    public void bind(Columns columns, TemplateBinder binder, BindHint bindHint) {
    }
}
