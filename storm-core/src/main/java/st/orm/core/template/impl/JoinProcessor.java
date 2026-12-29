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

import static java.util.Optional.empty;
import static java.util.stream.Collectors.joining;
import static st.orm.DefaultJoinType.CROSS;
import static st.orm.ResolveScope.INNER;
import static st.orm.core.template.impl.RecordReflection.findExtensionOwner;
import static st.orm.core.template.impl.RecordReflection.findPkField;
import static st.orm.core.template.impl.RecordReflection.findRecordFields;
import static st.orm.core.template.impl.RecordReflection.findRecordFieldsByTable;
import static st.orm.core.template.impl.RecordReflection.getFkFields;
import static st.orm.core.template.impl.RecordReflection.getForeignKeys;
import static st.orm.core.template.impl.RecordReflection.getPrimaryKeys;
import static st.orm.core.template.impl.RecordReflection.getTableName;
import static st.orm.core.template.impl.RecordReflection.isTableJoinCandidate;
import static st.orm.core.template.impl.RecordValidation.validateDataType;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.DefaultJoinType;
import st.orm.Metamodel;
import st.orm.ResolveScope;
import st.orm.SqlTemplateException;
import st.orm.core.template.TemplateString;
import st.orm.core.template.impl.Elements.PredicateTarget;
import st.orm.core.template.impl.Elements.TableSource;
import st.orm.core.template.impl.Elements.TableTarget;
import st.orm.core.template.impl.Elements.TemplateExpression;
import st.orm.core.template.impl.Elements.TemplateSource;
import st.orm.core.template.impl.Elements.TemplateTarget;
import st.orm.mapping.RecordField;

final class JoinProcessor implements ElementProcessor<Join> {

    /**
     * Returns a key that represents the compiled shape of the given element.
     *
     * <p>The compilation key is used for caching compiled results. It must include all fields that can affect the
     * compilation output (SQL text, emitted fragments, placeholder shape, etc.). The key is compared using
     * value-based equality, so it should be immutable and implement stable {@code equals}/{@code hashCode}.</p>
     *
     * <p>If this method returns {@code null} for any element in a template, the compiled result is considered
     * non-cacheable and the template must be recompiled each time it is requested.</p>
     *
     * @param join the element to compute a key for.
     * @return an immutable key for caching, or {@code null} if the element (or its compilation) cannot be cached.
     */
    @Override
    public Object getCompilationKey(Join join) {
        if (join.source() instanceof TemplateSource || join.target() instanceof TemplateTarget) {
            return null;
        }
        if (join.target() instanceof TableTarget target && target.condition() != null
                || join.target() instanceof PredicateTarget) {
            return null;    // The condition's values are no part of the shape; the key generator variant keys it.
        }
        return join;
    }

    /**
     * Returns a key for the given element, keying the condition a table join adds to its ON clause by the condition's
     * shape rather than its values.
     *
     * @param join the element to compute a key for.
     * @param keyGenerator a function that generates compilation keys for sub-templates.
     * @return an immutable key for caching, or {@code null} if the element (or its compilation) cannot be cached.
     */
    @Override
    public @Nullable Object getCompilationKey(Join join, Function<TemplateString, @Nullable Object> keyGenerator) {
        if (join.source() instanceof TableSource
                && join.target() instanceof TableTarget(var table, var sourceKey, var targetKey, var condition) && condition != null) {
            var conditionKey = keyGenerator.apply(condition.toTemplate());
            if (conditionKey == null) {
                return null;
            }
            var withoutCondition = new Join(join.source(), join.sourceAlias(), new TableTarget(table, sourceKey, targetKey, null),
                    join.targetAlias(), join.type(), join.autoJoin(), join.subtype());
            return List.of(withoutCondition, conditionKey);
        }
        if (join.source() instanceof TableSource && join.target() instanceof PredicateTarget(var predicate)) {
            var predicateKey = keyGenerator.apply(predicate.toTemplate());
            if (predicateKey == null) {
                return null;
            }
            return List.of(join.source(), join.sourceAlias(), Optional.ofNullable(join.targetAlias()), join.type(), predicateKey);
        }
        return getCompilationKey(join);
    }

    /**
     * Compiles the given element into an {@link CompiledElement}.
     *
     * <p>This method is responsible for producing the compile-time representation of the element. It must not perform
     * runtime binding. Any binding should be deferred to {@link #bind(Join, TemplateBinder, BindHint)}.</p>
     *
     * @param join the element to compile.
     * @param compiler the active compiler context.
     * @return the compiled result for this element.
     * @throws SqlTemplateException if compilation fails.
     */
    @Override
    public CompiledElement compile(Join join, TemplateCompiler compiler)
            throws SqlTemplateException{
        if (join.autoJoin() && join.source() instanceof TableSource(var table)) {
            // Prune the join if the table is not referenced in the template, for instance, in case of a SelectMode.DECLARED.
            return new CompiledElement(
                    () -> compiler.isReferenced(table, join.sourceAlias()) ? compileJoin(join, compiler) : "");
        }
        return new CompiledElement(compileJoin(join, compiler));
    }

    /**
     * Performs post-processing after compilation, typically binding runtime values for the element.
     *
     * <p>This method is called after the element has been compiled. Typical responsibilities include binding
     * parameters, registering bind variables, or applying runtime-only adjustments that must not affect the compiled
     * SQL shape.</p>
     *
     * @param join the element that was compiled.
     * @param binder the binder used to bind runtime values.
     * @param bindHint the bind hint for the element, providing additional context for binding.
     */
    @Override
    public void bind(Join join, TemplateBinder binder, BindHint bindHint) throws SqlTemplateException {
        // The source is written before the ON clause, so its values come first.
        if (join.source() instanceof TemplateSource source) {
            binder.bind(source.template());
        }
        if (join.target() instanceof TemplateTarget(var template)) {
            binder.bind(template);
        }
        if (join.target() instanceof TableTarget target && target.condition() != null) {
            binder.getQueryModel().bindExpression(new TemplateExpression(target.condition().toTemplate()), binder);
        }
        if (join.target() instanceof PredicateTarget(var predicate)) {
            binder.getQueryModel().bindExpression(new TemplateExpression(predicate.toTemplate()), binder);
        }
    }

    private String compileJoin(Join join, TemplateCompiler compiler)
            throws SqlTemplateException {
        // The rows of a subtype are selected in the ON clause. A cross join has none, and returns the same rows as an
        // inner join on that condition alone.
        String joinType = join.subtype() != null && join.type() == CROSS
                ? DefaultJoinType.INNER.sql()
                : join.type().sql();
        if (join.subtype() != null && !join.type().hasOnClause() && join.type() != CROSS) {
            throw new SqlTemplateException("%s has no ON clause, so it cannot select the rows of %s in the table it shares. Use a join type with an ON clause, such as an inner or left join.".formatted(joinType, join.subtype().getSimpleName()));
        }
        if (!join.type().hasOnClause() && hasJoinCondition(join)) {
            throw new SqlTemplateException("%s has no ON clause, so it cannot take a join condition. Use a join type with an ON clause, such as an inner or left join, to join on a condition.".formatted(joinType));
        }
        return switch (join.source()) {
            case TableSource ts -> {
                String onClause = compileOnClause(join, compiler);
                var table = getTableName(ts.table(), compiler.template().tableNameResolver(), compiler.template().schemaResolver());
                var alias = compiler.useAlias(ts.table(), join.sourceAlias());
                String discriminator = join.subtype() == null
                        ? ""
                        : SubtypeDiscriminator.of(join.subtype()).orElseThrow().literalPredicate(alias, compiler.dialect());
                String condition = Stream.of(onClause, discriminator).filter(it -> !it.isEmpty()).collect(joining(" AND "));
                String clause = condition.isEmpty() ? "" : " ON " + condition;
                yield compiler.dialectTemplate().process("\n\0 \0 \0\0", joinType, table, alias, clause);
            }
            case TemplateSource ts -> {
                // The source is written before the ON clause, so its values come first.
                var source = compiler.compile(ts.template(), false);
                String onClause = compileOnClause(join, compiler);
                var alias = join.sourceAlias();
                String clause = onClause.isEmpty() ? "" : " ON " + onClause;
                yield compiler.dialectTemplate().process("\n\0 (\0) \0\0", joinType, source, alias, clause);
            }
        };
    }

    /**
     * Compiles the condition of a join, which is empty for a join type without an ON clause.
     */
    private String compileOnClause(Join join, TemplateCompiler compiler) throws SqlTemplateException {
        if (!join.type().hasOnClause()) {
            return "";
        }
        var queryModel = compiler.getQueryModel();
        return switch (join.target()) {
            case TableTarget(var toTable, var sourceKey, var targetKey, var condition) when join.source() instanceof TableSource(var fromTable) -> {
                var derived = compileDerivedCondition(fromTable, join.sourceAlias(), toTable, join.targetAlias(), sourceKey, targetKey, compiler);
                yield condition == null
                        ? derived
                        : "%s AND (%s)".formatted(derived, queryModel.compileJoinCondition(fromTable, join.sourceAlias(),
                                () -> queryModel.compileExpression(new TemplateExpression(condition.toTemplate()), compiler)));
            }
            case PredicateTarget(var predicate) when join.source() instanceof TableSource(var fromTable) ->
                    queryModel.compileJoinCondition(fromTable, join.sourceAlias(),
                            () -> queryModel.compileExpression(new TemplateExpression(predicate.toTemplate()), compiler));
            case TemplateTarget ts when join.source() instanceof TableSource(var fromTable) ->
                    queryModel.compileJoinCondition(fromTable, join.sourceAlias(), () -> compiler.compile(ts.template(), true));
            case TemplateTarget ts -> compiler.compile(ts.template(), true);
            default -> throw new SqlTemplateException("Unsupported join target type: %s. Join targets must be either a table type (Class<? extends Data>) or a template expression.".formatted(join.target().getClass().getSimpleName()));
        };
    }

    /**
     * Returns whether the join carries a condition: a table to join on, or an ON template with content.
     */
    private static boolean hasJoinCondition(Join join) {
        return !(join.target() instanceof TemplateTarget(var template))
                || !template.values().isEmpty()
                || template.fragments().stream().anyMatch(fragment -> !fragment.isBlank());
    }

    private String compileDerivedCondition(
            Class<? extends Data> fromTable,
            String alias,
            Class<? extends Data> toTable,
            @Nullable String toAlias,
            @Nullable RecordField sourceKey,
            @Nullable RecordField targetKey,
            TemplateCompiler compiler
    ) throws SqlTemplateException {
        if (sourceKey != null && targetKey != null) {
            // Both tables hold a key to one table: the joined rows are read by their key, which the key of the table
            // joined on matches.
            requireOwnKey(fromTable, sourceKey, toTable);
            recordJoinedKeyUse(fromTable, sourceKey, compiler);
            return compileKeyCondition(fromTable, alias, toTable, toAlias, sourceKey, targetKey, compiler);
        }
        if (targetKey != null) {
            // A key of the table joined on, resolved for a graph-derived join or named by the join, references the
            // joined table; no type-based resolution is needed, so several keys of one type stay unambiguous.
            validateDataType(fromTable, true);
            return compileJoinCondition(fromTable, alias, toTable, toAlias, targetKey,
                    findPkField(fromTable).orElseThrow(), compiler);
        }
        if (sourceKey != null) {
            // A key of the joined table, named by the join, references the table joined on.
            validateDataType(toTable, true);
            requireOwnKey(fromTable, sourceKey, toTable);
            recordJoinedKeyUse(fromTable, sourceKey, compiler);
            return compileJoinCondition(toTable, toAlias, fromTable, alias, sourceKey,
                    findPkField(toTable).orElseThrow(), compiler);
        }
        var rightComponent = findExactJoinField(toTable, fromTable);
        if (rightComponent.isPresent()) {
            validateDataType(fromTable, true);
            // Joins foreign key of right table to the primary key of left table.
            return compileJoinCondition(fromTable, alias, toTable, toAlias, rightComponent.get(),
                    findPkField(fromTable).orElseThrow(), compiler);
        }
        var leftComponent = findExactJoinField(fromTable, toTable);
        if (leftComponent.isPresent()) {
            validateDataType(toTable, true);
            requireOwnKey(fromTable, leftComponent.get(), toTable);
            recordJoinedKeyUse(fromTable, leftComponent.get(), compiler);
            // Joins foreign key of left table to the primary key of right table.
            return compileJoinCondition(toTable, toAlias, fromTable, alias, leftComponent.get(),
                    findPkField(toTable).orElseThrow(), compiler);
        }
        // Table-based fallback: foreign keys reference entity types, but other table-backed types
        // (projections, alternative entities over the same table) map the same table — any foreign
        // key referencing that table can join them.
        var rightTableComponent = findTableJoinField(toTable, fromTable, compiler);
        if (rightTableComponent.isPresent()) {
            validateDataType(fromTable, true);
            return compileJoinCondition(fromTable, alias, toTable, toAlias, rightTableComponent.get(),
                    findPkField(fromTable).orElseThrow(), compiler);
        }
        var leftTableComponent = findTableJoinField(fromTable, toTable, compiler);
        if (leftTableComponent.isPresent()) {
            validateDataType(toTable, true);
            requireOwnKey(fromTable, leftTableComponent.get(), toTable);
            recordJoinedKeyUse(fromTable, leftTableComponent.get(), compiler);
            return compileJoinCondition(toTable, toAlias, fromTable, alias, leftTableComponent.get(),
                    findPkField(toTable).orElseThrow(), compiler);
        }
        throw new SqlTemplateException(
                "Failed to join %1$s with %2$s: no matching foreign key relationship found. Ensure one of the types has an @FK-annotated field referencing the other, state the relation as a predicate, on(%1$s_.<key> eq %2$s_.<key>) for the keys both hold to one table, or use an explicit ON clause with a template-based join.".formatted(fromTable.getSimpleName(), toTable.getSimpleName()));
    }

    /**
     * Requires that the joined table itself holds the foreign key a join matches. The key of a subtype in a joined
     * hierarchy is in the extension table, which is joined after the hierarchy's own table.
     */
    private static void requireOwnKey(Class<? extends Data> joined, RecordField foreignKey, Class<? extends Data> table)
            throws SqlTemplateException {
        var owner = findExtensionOwner(joined, foreignKey);
        if (owner.isPresent()) {
            throw new SqlTemplateException("Cannot join %1$s on %2$s by %3$s.%4$s: the key is in the table of %3$s, which is joined after %1$s. Start from %1$s and join %2$s."
                    .formatted(joined.getSimpleName(), table.getSimpleName(), owner.get().getSimpleName(), foreignKey.name()));
        }
    }

    /**
     * Records that a to-many join reads the joined table by its foreign key: the database looks the joined rows up by
     * that key for every row it joins them to, which an index on the key serves. The other direction joins on the
     * joined table's primary key, which is always indexed.
     */
    private static void recordJoinedKeyUse(Class<? extends Data> joined,
                                        RecordField foreignKey,
                                        TemplateCompiler compiler) throws SqlTemplateException {
        if (ColumnUsage.inJoinedHierarchy(joined)) {
            return;
        }
        var model = compiler.getModel(joined);
        for (var column : getForeignKeys(foreignKey, compiler.template().foreignKeyResolver(),
                compiler.template().columnNameResolver())) {
            compiler.recordIndexUse(model, column.name(), IndexUsage.Kind.JOIN);
        }
    }

    /**
     * Attempts to resolve the foreign key field of {@code fkSide} whose declared type matches the
     * specified target type. Returns empty when no foreign key matches; throws when multiple
     * foreign keys reference the target type, as the join is ambiguous and must be specified
     * explicitly.
     */
    private Optional<RecordField> findExactJoinField(
            Class<? extends Data> fkSide,
            Class<? extends Data> targetSide
    ) throws SqlTemplateException {
        var matches = findRecordFields(getFkFields(fkSide).toList(), targetSide);
        if (matches.size() > 1) {
            throw new SqlTemplateException(
                    "Failed to join %1$s with %2$s: multiple foreign keys reference %2$s (fields: %3$s). Name the one to join on: on(%4$s_.%5$s.%6$s eq %2$s_.%6$s).".formatted(
                            fkSide.getSimpleName(),
                            targetSide.getSimpleName(),
                            keyNames(fkSide, matches),
                            keyHolder(fkSide, matches.getFirst()).getSimpleName(),
                            matches.getFirst().name(),
                            primaryKeyName(targetSide)));
        }
        return matches.stream().findFirst();
    }

    /**
     * Attempts to resolve the foreign key field of {@code fkSide} that joins the specified
     * table-backed type by matching the referenced type's table against that type's table.
     * Returns empty when {@code tableSide} is not a table-backed type with a primary key, or when
     * no foreign key references its table; throws when multiple foreign keys reference the table,
     * as the join is ambiguous and must be specified explicitly.
     */
    private Optional<RecordField> findTableJoinField(
            Class<? extends Data> fkSide,
            Class<? extends Data> tableSide,
            TemplateCompiler compiler
    ) throws SqlTemplateException {
        if (!isTableJoinCandidate(tableSide)) {
            return empty();
        }
        var tableNameResolver = compiler.template().tableNameResolver();
        var matches = findRecordFieldsByTable(getFkFields(fkSide).toList(), tableSide, tableNameResolver);
        if (matches.size() > 1) {
            throw new SqlTemplateException(
                    "Failed to join %1$s with %2$s: multiple foreign keys reference table '%3$s' (fields: %4$s). Name the one to join on: on(%5$s_.%6$s.%7$s eq %2$s_.%7$s).".formatted(
                            fkSide.getSimpleName(),
                            tableSide.getSimpleName(),
                            getTableName(tableSide, tableNameResolver).table(),
                            keyNames(fkSide, matches),
                            keyHolder(fkSide, matches.getFirst()).getSimpleName(),
                            matches.getFirst().name(),
                            primaryKeyName(tableSide)));
        }
        return matches.stream().findFirst();
    }

    /**
     * Returns the type a path to a foreign key starts at: the subtype of a joined hierarchy that has the key in its own
     * table, or the type itself.
     */
    static Class<? extends Data> keyHolder(Class<? extends Data> table, RecordField key) {
        return findExtensionOwner(table, key).orElse(table);
    }

    /**
     * Returns the path to a foreign key for a message, from the type it starts at: {@code Pet.owner}.
     */
    static String keyPath(Class<? extends Data> table, RecordField key) {
        return "%s.%s".formatted(keyHolder(table, key).getSimpleName(), key.name());
    }

    /**
     * Returns the names of the foreign keys of a type for a message, with the subtype for a key that a subtype holds.
     */
    static String keyNames(Class<? extends Data> table, List<RecordField> keys) {
        return keys.stream()
                .map(key -> keyHolder(table, key) == table ? key.name() : keyPath(table, key))
                .collect(joining(", "));
    }

    /**
     * Returns the name of the table's primary key field, as a message naming the key form writes it.
     */
    static String primaryKeyName(Class<? extends Data> table) {
        return findPkField(table).map(RecordField::name).orElse("id");
    }

    /**
     * Renders the condition matching a foreign key of the joined table with a foreign key of the table joined on,
     * where both reference one table.
     */
    private String compileKeyCondition(
            Class<? extends Data> fromTable,
            @Nullable String fromAlias,
            Class<? extends Data> toTable,
            @Nullable String toAlias,
            RecordField fromKey,
            RecordField toKey,
            TemplateCompiler compiler
    ) throws SqlTemplateException {
        fromAlias = keyAlias(fromTable, fromAlias, fromKey, INNER, compiler);
        toAlias = keyAlias(toTable, toAlias, toKey, INNER, compiler);
        var foreignKeyResolver = compiler.template().foreignKeyResolver();
        var columnNameResolver = compiler.template().columnNameResolver();
        var fromColumns = getForeignKeys(fromKey, foreignKeyResolver, columnNameResolver);
        var toColumns = getForeignKeys(toKey, foreignKeyResolver, columnNameResolver);
        if (fromColumns.size() != toColumns.size()) {
            throw new SqlTemplateException("Mismatch in foreign key column count between %s.%s and %s.%s: found %d and %d column(s). Ensure both keys reference the same primary key structure.".formatted(fromTable.getSimpleName(), fromKey.name(), toTable.getSimpleName(), toKey.name(), fromColumns.size(), toColumns.size()));
        }
        StringBuilder joinCondition = new StringBuilder();
        for (int i = 0; i < fromColumns.size(); i++) {
            if (i > 0) {
                joinCondition.append(" AND ");
            }
            joinCondition.append(compiler.dialectTemplate()
                    .process("\0.\0 = \0.\0", fromAlias, fromColumns.get(i), toAlias, toColumns.get(i)));
        }
        return joinCondition.toString();
    }

    /**
     * Returns the alias of the table that holds a foreign key: the extension table of the subtype declaring it when
     * only some subtypes of a joined hierarchy do, and the type's own table otherwise.
     *
     * @param table the type that declares the key, or the hierarchy a subtype of which does.
     * @param alias the alias of the type's own table, or {@code null} to resolve it.
     * @param key the foreign key.
     * @param scope the scope the aliases resolve in.
     * @param compiler the active compiler context.
     */
    static String keyAlias(Class<? extends Data> table,
                           @Nullable String alias,
                           RecordField key,
                           ResolveScope scope,
                           TemplateCompiler compiler) {
        var owner = findExtensionOwner(table, key);
        if (owner.isPresent()) {
            return compiler.getAlias(Metamodel.root(owner.get()), scope);
        }
        return alias == null ? compiler.getAlias(Metamodel.root(table), scope) : alias;
    }

    @SuppressWarnings("DuplicatedCode")
    private String compileJoinCondition(
            Class<? extends Data> fromTable,
            @Nullable String fromAlias,
            Class<? extends Data> toTable,
            @Nullable String toAlias,
            RecordField left,
            RecordField right,
            TemplateCompiler compiler
    ) throws SqlTemplateException {
        fromAlias = fromAlias == null ? compiler.getAlias(Metamodel.root(fromTable), INNER) : fromAlias;
        toAlias = keyAlias(toTable, toAlias, left, INNER, compiler);
        var foreignKeyResolver = compiler.template().foreignKeyResolver();
        var columnNameResolver = compiler.template().columnNameResolver();
        var fkColumns = getForeignKeys(left, foreignKeyResolver, columnNameResolver);
        var pkColumns = getPrimaryKeys(right, foreignKeyResolver, columnNameResolver);
        if (fkColumns.size() != pkColumns.size()) {
            throw new SqlTemplateException("Mismatch in PK/FK column count between %s and %s: found %d foreign key column(s) but %d primary key column(s). Ensure the foreign key definition matches the referenced primary key structure.".formatted(toTable.getSimpleName(), fromTable.getSimpleName(), fkColumns.size(), pkColumns.size()));
        }
        StringBuilder joinCondition = new StringBuilder();
        for (int i = 0; i < fkColumns.size(); i++) {
            if (i > 0) {
                joinCondition.append(" AND ");
            }
            joinCondition.append(compiler.dialectTemplate()
                    .process("\0.\0 = \0.\0", toAlias, fkColumns.get(i), fromAlias, pkColumns.get(i)));
        }
        return joinCondition.toString();
    }
}
