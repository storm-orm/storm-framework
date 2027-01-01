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

import static java.util.Arrays.asList;
import static java.util.stream.Collectors.joining;
import static st.orm.ResolveScope.CASCADE;
import static st.orm.ResolveScope.INNER;
import static st.orm.ResolveScope.OUTER;
import static st.orm.core.template.Templates.alias;
import static st.orm.core.template.Templates.param;
import static st.orm.core.template.impl.ProjectionPaths.tableOf;
import static st.orm.core.template.impl.RecordReflection.findPkField;
import static st.orm.core.template.impl.RecordReflection.getDiscriminatorType;
import static st.orm.core.template.impl.RecordReflection.getRecordField;
import static st.orm.core.template.impl.RecordReflection.hasDiscriminator;
import static st.orm.core.template.impl.RecordReflection.isExtensionField;
import static st.orm.core.template.impl.RecordReflection.isJoinedEntity;
import static st.orm.core.template.impl.RecordReflection.isRootedAt;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.SequencedMap;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import st.orm.BindVars;
import st.orm.Data;
import st.orm.Discriminator.DiscriminatorType;
import st.orm.Element;
import st.orm.Metamodel;
import st.orm.Navigable;
import st.orm.Operator;
import st.orm.Ref;
import st.orm.SelectMode;
import st.orm.SqlTemplateException;
import st.orm.core.spi.ORMReflection;
import st.orm.core.spi.Providers;
import st.orm.core.template.Column;
import st.orm.core.template.Model;
import st.orm.core.template.Query;
import st.orm.core.template.SqlTemplate;
import st.orm.core.template.TemplateString;
import st.orm.core.template.impl.Elements.Expression;
import st.orm.core.template.impl.Elements.ObjectExpression;
import st.orm.core.template.impl.Elements.PathExpression;
import st.orm.core.template.impl.Elements.PositionExpression;
import st.orm.core.template.impl.Elements.RankingExpression;
import st.orm.core.template.impl.Elements.SearchExpression;
import st.orm.core.template.impl.Elements.Subquery;
import st.orm.core.template.impl.Elements.TemplateExpression;
import st.orm.core.template.impl.ModelImpl.SubtypeRelation;
import st.orm.mapping.RecordField;

/**
 * Query model implementation responsible for translating high-level query expressions into SQL fragments and bind
 * values.
 *
 * <p>This class acts as the central coordinator between template parsing, model resolution, alias management,
 * expression compilation, and parameter binding.</p>
 *
 * <p>It is stateful per query and assumes that table aliases, joins, and models have already been established by the
 * surrounding query building process.</p>
 *
 * @since 1.8
 */
final class QueryModelImpl implements QueryModel {

    private static final ORMReflection REFLECTION = Providers.getORMReflection();

    private final SqlTemplate template;
    private final InListShape.Mode inListMode;
    private final ModelBuilder modelBuilder;
    private final AliasedTable table;
    private final QueryTables queryTables;
    private final TableMapper tableMapper;
    private final AliasMapper aliasMapper;

    private final Model<?, ?> model;

    /** The keys that the expression being compiled names in place of a foreign key column. */
    private GroupedKeys groupedKeys = GroupedKeys.NONE;

    /**
     * Creates a new query model for the given SQL template and root table.
     *
     * @param template     the SQL template driving compilation and dialect behavior.
     * @param modelBuilder the model builder used to resolve entity metadata.
     * @param table        the root aliased table of the query.
     * @param queryTables  the tables the query holds.
     * @param tableMapper  mapper tracking table usage and uniqueness.
     * @param aliasMapper  mapper responsible for resolving table aliases.
     * @throws SqlTemplateException if the root model cannot be built.
     */
    QueryModelImpl(
            SqlTemplate template,
            ModelBuilder modelBuilder,
            AliasedTable table,
            QueryTables queryTables,
            TableMapper tableMapper,
            AliasMapper aliasMapper) throws SqlTemplateException {
        this.template = template;
        this.inListMode = InListShape.Mode.of(template.config());
        this.modelBuilder = modelBuilder;
        this.table = table;
        this.queryTables = queryTables;
        this.tableMapper = tableMapper;
        this.aliasMapper = aliasMapper;
        this.model = modelBuilder.build(table.type(), false);
    }

    /**
     * Returns the root table of this query model.
     *
     * <p>The returned table represents the primary table involved in the query and is used as the anchor for alias
     * resolution, column qualification, and model construction.</p>
     *
     * @return the aliased root table of the query.
     */
    @Override
    public AliasedTable getTable() {
        return table;
    }

    /**
     * Returns the columns to be selected for the root table, according to the specified selection mode.
     *
     * <p>The selection mode determines whether only primary key columns, only declared columns, or all nested columns
     * are included.</p>
     *
     * @param mode the selection mode that controls which columns are returned.
     * @return the list of column expressions for the root table.
     */
    @Override
    public List<ColumnExpression> getColumns(SelectMode mode) {
        return getColumns(table.type(), mode);
    }

    /**
     * Returns the columns to be selected for the specified table type, according to the given selection mode.
     *
     * <p>If the requested table type differs from the root table, a corresponding model is resolved or built to
     * determine the correct column set.</p>
     *
     * @param table the table type for which columns should be returned.
     * @param mode  the selection mode that controls which columns are included.
     * @return the list of column expressions for the specified table type.
     */
    @Override
    public List<ColumnExpression> getColumns(Class<? extends Data> table, SelectMode mode) {
        return getColumns(table, mode, FetchPlan.NONE);
    }

    /**
     * Returns the columns to be selected for the specified table type, with the references the plan resolves selected
     * as the referenced table's columns.
     *
     * <p>A resolved reference contributes its target's columns, which resolve against the join derivation materialized
     * for that path. Only NESTED expands: it is the mode that materializes a record, and a reference that is not
     * materialized cannot hold one.</p>
     *
     * @param table the table type for which columns should be returned.
     * @param mode  the selection mode that controls which columns are included.
     * @param fetchPlan the references the query resolves as part of the statement.
     * @return the list of column expressions for the specified table type.
     * @since 1.13
     */
    @Override
    public List<ColumnExpression> getColumns(Class<? extends Data> table, SelectMode mode,
                                             FetchPlan fetchPlan) {
        try {
            FetchPlan effectivePlan = mode == SelectMode.NESTED ? fetchPlan : FetchPlan.NONE;
            var m = effectivePlan.isEmpty() && model.type() == table
                    ? model
                    : modelBuilder.build(table, false, effectivePlan);
            return switch (mode) {
                case PK -> m.declaredColumns().stream().filter(Column::primaryKey)
                        .map(column -> toColumnExpression(column, table, null)).toList();
                case DECLARED -> m.declaredColumns().stream()
                        .map(column -> toColumnExpression(column, table, null)).toList();
                case NESTED -> withSubtypeDiscriminators((ModelImpl<?, ?>) m,
                        m.columns().stream().map(column -> toColumnExpression(column, table, null)).toList());
            };
        } catch (SqlTemplateException e) {
            throw new UncheckedSqlTemplateException(e);
        }
    }

    /**
     * Requires that the query holds every column a select of the specified table type reads, without reading one.
     *
     * @param table the table type whose columns the select reads.
     * @param mode  the selection mode that controls which columns are included.
     * @param fetchPlan the references the query resolves as part of the statement.
     * @throws SqlTemplateException if the query does not hold a table the columns belong to, or holds it more than once.
     */
    @Override
    public void requireColumns(Class<? extends Data> table, SelectMode mode, FetchPlan fetchPlan)
            throws SqlTemplateException {
        aliasMapper.withoutUse(() -> getColumns(table, mode, fetchPlan));
    }

    /**
     * Returns the columns with the discriminator of each relation to a subtype of a single-table entity after the
     * relation's columns, where the row mapper reads it.
     *
     * <p>The relation joins the hierarchy's table on the primary key, which identifies a row of any subtype. The
     * discriminator tells the row mapper which subtype the row is, so it refuses a row of another subtype rather
     * than read its columns as the subtype the relation declares.</p>
     */
    private List<ColumnExpression> withSubtypeDiscriminators(ModelImpl<?, ?> model, List<ColumnExpression> columns)
            throws SqlTemplateException {
        var relations = model.subtypeRelations();
        if (relations.isEmpty()) {
            return columns;
        }
        var result = new ArrayList<ColumnExpression>(columns.size() + relations.size());
        int next = 0;
        for (var relation : relations) {
            result.addAll(columns.subList(next, relation.position()));
            next = relation.position();
            result.add(discriminatorExpression(relation, model.type()));
        }
        result.addAll(columns.subList(next, columns.size()));
        return result;
    }

    /**
     * Returns the discriminator column of the table a relation to a subtype of a single-table entity joins, at the
     * alias the relation's own columns are read from.
     */
    private ColumnExpression discriminatorExpression(SubtypeRelation relation, Class<? extends Data> source)
            throws SqlTemplateException {
        var discriminator = SubtypeDiscriminator.of(relation.subtype()).orElseThrow();
        String columnName = discriminator.columnName(template.dialect());
        // A column of the subtype's own table, joined at the relation's path.
        String path = relation.path();
        String alias = ProjectionPaths.mapsPaths(relation.root())
                ? sourceAlias(ProjectionPaths.tableOf(relation.root()), relation.subtype(),
                        ProjectionPaths.sourcePath(relation.root(), path), columnName)
                : resolveAlias(source, relation.root(), relation.subtype(), path, path, null, columnName);
        return new ColumnExpression(discriminator.value().getClass(), columnName, alias, 0);
    }

    /**
     * Resolves the metamodel to be used for an object-based expression.
     *
     * <p>The metamodel may be explicitly provided by the expression or inferred from the runtime object type,
     * reference type, or primary key value.</p>
     *
     * @param objectExpression the expression containing the object reference.
     * @return the resolved metamodel.
     * @throws SqlTemplateException if the metamodel cannot be uniquely determined.
     */
    private Metamodel<?, ?> getMetamodel(ObjectExpression objectExpression)
            throws SqlTemplateException {
        Metamodel<?, ?> metamodel = objectExpression.metamodel();
        if (metamodel != null) {
            return metamodel;
        }
        for (var object : getObjectIterable(objectExpression.object())) {
            var type = switch (object) {
                case Ref<?> ref -> ref.type();
                case Data data -> data.getClass();
                default -> null;
            };
            if (type != null) {
                if (model.type().isAssignableFrom(type) || model.type() == tableOf(type)
                        || (isJoinedEntity(type) && type.isAssignableFrom(model.type()))) {
                    // Also works for sealed entities and for Ref<SealedParent> used against a concrete
                    // subtype table in joined table inheritance.
                    return getPrimaryKeyMetamodel();
                }
                if (tableMapper.isUnique(type)) {
                    var m = model.findMetamodel(type);
                    if (m.isPresent()) {
                        return m.get();
                    } else {
                        return modelBuilder.build(type, true).getPrimaryKeyMetamodel().orElseThrow();
                    }
                }
                if (type == model.primaryKeyType()) {
                    // Entity-typed primary key: the object is the root's primary key value (e.g., a junction
                    // table keyed by an entity whose table also appears elsewhere in the join graph). Mirrors
                    // the primary-key fallback for scalar values below.
                    return getPrimaryKeyMetamodel();
                }
                throw new SqlTemplateException("Cannot uniquely identify object in expression: multiple matches found for type %s. Ensure the expression resolves to a single, unambiguous metamodel path.".formatted(type.getSimpleName()));
            }
            var primaryKey = getPrimaryKeyMetamodel();
            if (isPrimaryKeyValue(object, model.primaryKeyType())) {
                return primaryKey;
            }
            throw new SqlTemplateException("Cannot identify object in expression: no matching metamodel path found for %s. Ensure the expression references a valid field or relationship defined in the entity model.".formatted(object.getClass().getSimpleName()));
        }
        // We cannot check the metamodel in case of an empty list. In this case, we return a root metamodel and deal
        // with the empty list later.
        return getPrimaryKeyMetamodel();
    }

    /**
     * Returns the metamodel of the primary key, by which a record, a ref or an id identifies a row of the root table.
     *
     * @return the metamodel of the primary key.
     * @throws SqlTemplateException if the root table is read by a type that maps no primary key.
     */
    private Metamodel<?, ?> getPrimaryKeyMetamodel() throws SqlTemplateException {
        var primaryKey = model.getPrimaryKeyMetamodel();
        if (primaryKey.isPresent()) {
            return primaryKey.get();
        }
        String type = model.type().getSimpleName();
        String source = model.source().getSimpleName();
        throw new SqlTemplateException(findPkField(model.source())
                .map(key -> "%s does not map its primary key, so a record or an id cannot identify its rows. Add the component '%s', the primary key of %s."
                        .formatted(type, key.name(), source))
                .orElseGet(() -> "%s has no primary key, so a record or an id cannot identify its rows. Declare the key of %s with @PK."
                        .formatted(type, source)));
    }

    /**
     * Compiles the given expression into its SQL representation.
     *
     * <p>This method resolves the expression type and delegates to the appropriate compilation strategy. Any template
     * placeholders or object-based expressions are converted into SQL fragments using the provided compiler.</p>
     *
     * @param expression the expression to compile.
     * @param compiler   the compiler responsible for producing SQL fragments.
     * @return the compiled SQL fragment representing the expression.
     */
    @Override
    public String compileExpression(Expression expression, TemplateCompiler compiler) {
        try {
            return switch (expression) {
                case TemplateExpression it -> compileTemplateExpression(it.template(), compiler);
                case ObjectExpression it -> compileObjectExpression(it, true, false, compiler);
                case RankingExpression(var it) -> compileObjectExpression(it, false, false, compiler);
                case PositionExpression(var it) -> compileObjectExpression(it, true, true, compiler);
                case PathExpression it -> compilePathExpression(it.path(), it.operator(), it.other(), compiler);
                case SearchExpression it -> compileSearchExpression(it, compiler);
            };
        } catch (SqlTemplateException e) {
            throw new UncheckedSqlTemplateException(e);
        }
    }

    @Override
    public String compileExpression(Expression expression, GroupedKeys groupedKeys, TemplateCompiler compiler) {
        var enclosing = this.groupedKeys;
        this.groupedKeys = groupedKeys;
        try {
            return compileExpression(expression, compiler);
        } finally {
            this.groupedKeys = enclosing;
        }
    }

    /**
     * Returns how the columns of a path are named: at the occurrence the path reaches, or by the columns of the key that
     * the statement names in place of the foreign key.
     *
     * @param resolved the path in its canonical form.
     */
    private Function<Column, String> columnNames(Metamodel<?, ?> resolved, TemplateCompiler compiler)
            throws SqlTemplateException {
        var key = groupedKeys.resolve(resolved);
        if (key == resolved) {
            // A predicate column is looked up in the model of the table it belongs to, which drops the root and path
            // it was navigated from. Keep them so the column resolves against the occurrence the path reaches: the
            // joined occurrence rather than the root one beyond a reference, the occurrence the path from an explicitly
            // joined table reaches otherwise.
            Metamodel<?, ?> navigated = isOwnModel(resolved) ? null : resolved;
            return column -> toFullyQualifiedColumn(column, navigated);
        }
        var foreignKeyColumns = getModel(resolved).getColumns(resolved);
        var keyColumns = ColumnsProcessor.resolve(key, compiler);
        String prefix = ColumnProcessor.aliasPrefix(key, CASCADE, compiler);
        return column -> prefix + keyColumns.get(foreignKeyColumns.indexOf(column)).qualifiedName(template.dialect());
    }

    @Override
    public String compileJoinCondition(Class<? extends Data> table, String alias, Supplier<String> condition) {
        return aliasMapper.inConditionOf(table, alias, condition);
    }

    /**
     * Binds all parameters required by the given expression to the provided binder.
     *
     * <p>The binding order is guaranteed to match the order used during compilation of the same expression. Nested
     * expressions and object-based expressions are handled recursively.</p>
     *
     * @param expression the expression whose parameters should be bound.
     * @param binder     the binder responsible for collecting parameter values.
     */
    @Override
    public void bindExpression(Expression expression, TemplateBinder binder) {
        try {
            switch (expression) {
                case TemplateExpression it -> bindTemplateExpression(it.template(), binder);
                case ObjectExpression it -> bindObjectExpression(it, false, binder);
                case RankingExpression(var it) -> bindObjectExpression(it, false, binder);
                case PositionExpression(var it) -> bindObjectExpression(it, true, binder);
                case PathExpression ignore -> { }  // Two columns of the query; nothing to bind.
                case SearchExpression it -> bindSearchExpression(it, binder);
            }
        } catch (SqlTemplateException e) {
            throw new UncheckedSqlTemplateException(e);
        }
    }

    /**
     * Compiles a comparison of two columns of the query: each path resolves to its columns, which are compared
     * pairwise. A single column renders through the operator; several render through the dialect's multi-column
     * expression, with the columns of the other path in place of the values.
     *
     * @param path the path on the left of the operator.
     * @param operator the operator.
     * @param other the path on the right of the operator.
     * @param compiler the compiler, which resolves a path named in an enclosing query.
     * @return the compiled SQL fragment.
     * @throws SqlTemplateException if a path is not part of the query, or the paths resolve to a different number of
     *                              columns.
     */
    private String compilePathExpression(Metamodel<?, ?> path,
                                         Operator operator,
                                         Metamodel<?, ?> other,
                                         TemplateCompiler compiler) throws SqlTemplateException {
        Set<String> jsonColumns = new HashSet<>();
        var columns = qualifiedColumns(path, jsonColumns, compiler);
        var otherColumns = qualifiedColumns(other, jsonColumns, compiler);
        if (columns.size() != otherColumns.size()) {
            throw new SqlTemplateException("Cannot compare %s with %s: %s resolves to %d column(s), %s to %d. Compare a key with a key of the same table, or a column with a column.".formatted(
                    path, other, path, columns.size(), other, otherColumns.size()));
        }
        SequencedMap<String, Object> pairs = new LinkedHashMap<>();
        for (int i = 0; i < columns.size(); i++) {
            pairs.put(columns.get(i), otherColumns.get(i));
            if (jsonColumns.contains(otherColumns.get(i))) {
                jsonColumns.add(columns.get(i));
            }
        }
        return ColumnComparison.render(operator, null, List.of(), List.of(pairs), jsonColumns, String.class::cast,
                template.dialect());
    }

    /**
     * Returns the qualified columns of the path, resolved at the occurrence the path reaches: in this query, or, for
     * a path named through {@link Metamodel#outer(Navigable)}, in the nearest enclosing query that holds its
     * table. A {@code SqlFunction} call renders around the single column it is applied to. The columns that hold JSON
     * are added to {@code jsonColumns}.
     */
    private List<String> qualifiedColumns(Metamodel<?, ?> metamodel, Set<String> jsonColumns, TemplateCompiler compiler)
            throws SqlTemplateException {
        var path = OuterPaths.strip(metamodel);
        var field = FunctionCalls.column(path);
        var resolved = MetamodelFactory.canonical(field);
        List<String> columns = new ArrayList<>();
        BiConsumer<Column, String> collector = (column, name) -> {
            columns.add(name);
            if (path == field && ColumnComparison.storesJson(column)) {
                jsonColumns.add(name);
            }
        };
        if (OuterPaths.isOuter(metamodel)) {
            String prefix = ColumnProcessor.aliasPrefix(resolved, OUTER, compiler);
            for (var column : ColumnsProcessor.resolve(resolved, compiler)) {
                collector.accept(column, prefix + column.qualifiedName(template.dialect()));
            }
        } else {
            var names = columnNames(resolved, compiler);
            for (var column : getModel(resolved).getColumns(field)) {
                collector.accept(column, names.apply(column));
            }
        }
        if (path != field) {
            if (columns.size() != 1) {
                throw new SqlTemplateException("%s applies a SQL function to %s, which spans %d columns. Name one of its fields instead."
                        .formatted(path, field.fieldPath(), columns.size()));
            }
            return List.of(FunctionCalls.render(path, columns.getFirst()));
        }
        return columns;
    }

    /**
     * Compiles a {@link TemplateString} into an SQL fragment.
     *
     * <p>Template fragments are concatenated while embedded values are resolved into SQL elements, parameters,
     * aliases, or nested expressions.</p>
     *
     * @param stringTemplate the template to compile.
     * @param compiler       the compiler used to generate SQL fragments.
     * @return the compiled SQL fragment.
     * @throws SqlTemplateException if an unsupported value is encountered.
     */
    private String compileTemplateExpression(TemplateString stringTemplate, TemplateCompiler compiler) throws SqlTemplateException{
        var fragments = stringTemplate.fragments();
        var values = stringTemplate.values();
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < fragments.size(); i++) {
            String fragment = fragments.get(i);
            parts.add(fragment);
            if (i < values.size()) {
                Object resolved = resolveElements(values.get(i));
                switch (resolved) {
                    case Stream<?> ignore -> throw new SqlTemplateException("Stream is not supported in expressions. Collect the Stream into a List before passing it.");
                    case Query ignore -> throw new SqlTemplateException("Query is not supported in expressions. Use a QueryBuilder subquery instead.");
                    case Expression it -> parts.add(compileExpression(it, compiler));
                    case Ref<?> it -> parts.add(compileExpression(new ObjectExpression(it), compiler));
                    case Data it -> parts.add(compileExpression(new ObjectExpression(it), compiler));
                    case Class<?> it -> parts.add(compiler.compile(alias(REFLECTION.getDataType(it))));
                    case Object it when REFLECTION.isSupportedType(it) -> parts.add(compiler.compile(alias(REFLECTION.getDataType(it))));
                    case Element it -> parts.add(compiler.compile(it));
                    case null, default -> parts.add(compiler.compile(param(resolved)));
                }
            }
        }
        return String.join("", parts);
    }

    /**
     * Binds all parameters required by a {@link TemplateString}.
     *
     * <p>The binding order matches the order used during compilation of the same template.</p>
     *
     * @param stringTemplate the template whose parameters should be bound.
     * @param binder         the binder collecting parameter values.
     * @throws SqlTemplateException if an unsupported value is encountered.
     */
    private void bindTemplateExpression(TemplateString stringTemplate, TemplateBinder binder) throws SqlTemplateException{
        for (var value : stringTemplate.values()) {
            Object resolved = resolveElements(value);
            switch (resolved) {
                case Stream<?> ignore -> throw new SqlTemplateException("Stream is not supported in expressions. Collect the Stream into a List before passing it.");
                case Query ignore -> throw new SqlTemplateException("Query is not supported in expressions. Use a QueryBuilder subquery instead.");
                case Expression it -> bindExpression(it, binder);
                case Ref<?> it -> bindExpression(new ObjectExpression(it), binder);
                case Data it -> bindExpression(new ObjectExpression(it), binder);
                case Class<?> it -> binder.bind(alias(REFLECTION.getDataType(it)));
                case Object it when REFLECTION.isSupportedType(it) -> binder.bind(alias(REFLECTION.getDataType(it)));
                case Element it -> binder.bind(it);
                case null, default -> binder.bind(param(resolved));
            }
        }
    }

    /**
     * Transforms or casts the specified {@code object} into an iterable based on its type.
     *
     * @param object the object to transform.
     * @return the iterable based on the object type.
     * @throws SqlTemplateException if the object cannot be transformed or cast into an iterable.
     */
    private Iterable<?> getObjectIterable(@Nullable Object object) throws SqlTemplateException {
        return switch (object) {
            case null -> throw new SqlTemplateException("Null value not allowed as a direct parameter. To check for NULL, use the IS_NULL operator instead (e.g., where(field, IS_NULL)).");
            case Object[] a -> asList(a);   // Use this instead of List.of() to allow null values.
            case Iterable<?> i -> i;
            case BindVars ignore -> throw new SqlTemplateException("BindVars is not allowed in this context. Use BindVars with the where(BindVars) or values(BindVars) template methods instead.");
            case Stream<?> ignore -> throw new SqlTemplateException("Stream is not allowed in this context. Collect the Stream into a List, or use Iterable or varargs instead.");
            case TemplateString ignore -> throw new SqlTemplateException("TemplateString is not allowed in this context. Use the expression() builder method instead.");
            default -> List.of(object); // Not expected at the moment though.
        };
    }

    /**
     * Compiles an object-based expression into an SQL predicate.
     *
     * <p>The object may represent a primary key value, entity instance, reference, or a collection
     * thereof. Multi-column and multi-value expressions are handled transparently.</p>
     *
     * @param expression the comparison.
     * @param indexable  whether the comparison selects rows, and so records the index use of its column; a
     *                   {@link RankingExpression} does not.
     * @param fromRow    whether the value was read from a row, as a {@link PositionExpression} holds it, and so
     *                   is compared without the function a query column names for the values a caller supplies.
     * @param compiler   the compiler used to generate SQL fragments.
     * @return the compiled SQL predicate.
     * @throws SqlTemplateException if the object cannot be mapped to columns or values.
     */
    private String compileObjectExpression(ObjectExpression expression,
                                           boolean indexable,
                                           boolean fromRow,
                                           TemplateCompiler compiler) throws SqlTemplateException {
        Operator operator = expression.operator();
        Object object = expression.object();
        // A SqlFunction call compares the column it is applied to, with the call around the column and around each
        // value, so the database computes both sides alike.
        Metamodel<?, ?> path = getMetamodel(expression);
        Metamodel<?, ?> metamodel = FunctionCalls.column(path);
        // The key of a table reached through a foreign key is the foreign key column, which belongs to the table
        // holding the key: the column resolves in that table's model and at that table's occurrence.
        var resolved = MetamodelFactory.canonical(metamodel);
        //noinspection DuplicatedCode
        Model<Data, ?> model = getModel(resolved);
        // A query column that names a function takes each value a caller supplies through it, on the value side
        // only; a value read from a row is in the column's form already.
        String valueFunction = fromRow ? "" : valueFunction(model, metamodel);
        var names = columnNames(resolved, compiler);
        // The values of a list name the same columns, so each column is resolved once however long the list is.
        var qualifiedColumns = new IdentityHashMap<Column, String>();
        Set<String> jsonColumns = new HashSet<>();
        Function<Column, String> qualified = it -> qualifiedColumns.computeIfAbsent(it, k -> {
            String name = names.apply(k);
            if (ColumnComparison.storesJson(k)) {
                jsonColumns.add(name);
            }
            return name;
        });
        List<SequencedMap<String, Object>> multiValues = new ArrayList<>();
        List<Object> values = new ArrayList<>();
        String column = null;
        for (var o : getObjectIterable(object)) {
            //noinspection DuplicatedCode
            SequencedMap<String, Object> valueMap = new LinkedHashMap<>();
            if (o == null) {
                // A NULL among the values of a list binds as NULL, which matches no row, as it does in SQL.
                valueMap.put(qualified.apply(model.getSingleColumn(metamodel)), null);
            } else {
                var derivedObject = switch (o) {
                    case Ref<?> ref -> ref.id();
                    case Data data -> data;
                    case Object it -> it;
                };
                //noinspection unchecked
                model.forEachValue((Metamodel<Data, ?>) metamodel, derivedObject,
                        (k, v) -> valueMap.put(qualified.apply(k), v));
            }
            if (compiler.isVersionAware()) {
                if (o instanceof Data data) {
                    var versionColumn = model.declaredColumns().stream()
                            .filter(Column::version)
                            .findFirst()
                            .orElseThrow();
                    model.forEachValue(List.of(versionColumn), data,
                            (k, v) -> valueMap.put(qualified.apply(k), v));
                } else {
                    throw new SqlTemplateException("Data object expected for version-aware statement. When using optimistic locking, the WHERE clause value must be a Data instance that contains the version field.");
                }
            }
            if (multiValues.isEmpty() && valueMap.size() == 1) {
                var entry = valueMap.entrySet().iterator().next();
                var k = entry.getKey();
                if (column != null && !column.equals(k)) {
                    throw new SqlTemplateException("Multiple columns specified by WHERE clause argument: %s and %s.".formatted(column, k));
                }
                values.add(TextMatch.bindValue(operator, o, entry.getValue(), metamodel, compiler.dialect()));
                column = k;
            } else {
                TextMatch.requireSingleColumn(operator, metamodel);
                if (column != null) {
                    throw new SqlTemplateException("Multiple columns specified by WHERE clause arguments. When passing multiple objects, each must resolve to the same single column.");
                }
                multiValues.add(valueMap);
            }
        }
        if (multiValues.isEmpty() && column == null) {
            var columns = model.getColumns(metamodel);
            if (columns.size() > 1 && path == metamodel) {
                if (operator == Operator.IS_NULL || operator == Operator.IS_NOT_NULL) {
                    return nullCheck(operator, columns, qualified);
                }
                if (operator instanceof Operator.Membership) {
                    return operator.format(qualified.apply(columns.getFirst()));   // The empty list names no column.
                }
            }
            column = qualified.apply(model.getSingleColumn(metamodel));
        }
        if (path != metamodel) {
            if (!multiValues.isEmpty()) {
                throw new SqlTemplateException("%s applies a SQL function to %s, which spans several columns. Name one of its fields instead."
                        .formatted(path, metamodel.fieldPath()));
            }
            column = FunctionCalls.render(path, column);
        } else if (indexable) {
            // A comparison on the bare column is one an index on it can serve; one on a function call or of JSON is not.
            var kind = IndexUsage.kindOf(operator);
            if (kind != null) {
                ColumnUsage.record(model.getColumns(metamodel).stream()
                        .filter(it -> !ColumnComparison.storesJson(it))
                        .toList(), kind, compiler);
            }
        }
        try {
            // An IN list keeps one shape whatever its length: bound as one array, or padded to a power of two. A
            // template that inlines its parameters renders the values as literals and keeps every one of them.
            if (InListShape.applies(operator) && !template.inlineParameters()) {
                int length = Math.max(values.size(), multiValues.size());
                if (!multiValues.isEmpty()) {
                    multiValues = InListShape.padRows(inListMode, multiValues, multiValues.getFirst().size(),
                            compiler.dialect());
                } else if (!values.isEmpty()) {
                    var shape = InListShape.shape(inListMode, values,
                            model.getColumns(metamodel).getFirst().valueType(),
                            path != metamodel || !valueFunction.isEmpty() || jsonColumns.contains(column),
                            compiler.dialect());
                    if (shape.array() != null) {
                        return compiler.dialect().arrayMembership(column, compiler.mapParameter(shape.array()),
                                operator == Operator.NOT_IN);
                    }
                    values = shape.values();
                }
                // The key of a longer list does not hold its length.
                if (length > CacheableProcessor.MAX_ARITY) {
                    compiler.setLengthDependent();
                }
            }
            List<String> placeholders = new ArrayList<>(values.size());
            for (var value : values) {
                placeholders.add(valueExpression(path, valueFunction, compiler.mapParameter(value)));
            }
            return ColumnComparison.render(operator, column, placeholders, multiValues, jsonColumns,
                    compiler::mapParameter, compiler.dialect());
        } catch (IllegalArgumentException e) {
            throw new SqlTemplateException(e);
        }
    }

    /**
     * Compiles a search word against its column in the column's match form. The column resolves as it does for a
     * value comparison, joined on demand where a path reaches it, and the comparison wraps it in the function calls
     * of the path. A match anywhere, a prefix and an exact match render through the operator the form names, with
     * the text the form compares bound as the operator binds it; a word start renders through the dialect, which
     * binds each pattern as it renders it. The column and its form are recorded for the search advice, unless the
     * word ranks the rows, which no index serves.
     */
    private String compileSearchExpression(SearchExpression expression, TemplateCompiler compiler)
            throws SqlTemplateException {
        var match = expression.match();
        var form = MatchForm.of(match);
        Metamodel<?, ?> path = match.path();
        Metamodel<?, ?> metamodel = FunctionCalls.column(path);
        var resolved = MetamodelFactory.canonical(metamodel);
        Model<Data, ?> model = getModel(resolved);
        Metamodel<?, ?> navigated = isOwnModel(resolved) ? null : resolved;
        Column column = model.getSingleColumn(metamodel);
        String field = FunctionCalls.render(path, column.name());
        if (!expression.ranking()) {
            ColumnUsage.recordSearchUse(column, form, field, form.lowered() ? "LOWER(" + field + ")" : field, compiler);
        }
        String rendered = FunctionCalls.render(path, toFullyQualifiedColumn(column, navigated));
        String valueFunction = valueFunction(model, metamodel);
        var operator = form.operator();
        Function<Object, String> value = v -> valueExpression(path, valueFunction, compiler.mapParameter(v));
        if (operator == null) {
            return compiler.dialect().wordStartMatch(rendered, expression.word(), value::apply);
        }
        try {
            return operator.format(rendered, value.apply(
                    TextMatch.bindValue(operator, form.text(expression.word()), metamodel, compiler.dialect())));
        } catch (IllegalArgumentException e) {
            throw new SqlTemplateException(e);
        }
    }

    /**
     * Binds the value of a search word as {@link #compileSearchExpression(SearchExpression, TemplateCompiler)}
     * rendered it: the one text the form compares, or the patterns the dialect's word start binds, in its order.
     */
    private void bindSearchExpression(SearchExpression expression, TemplateBinder binder) throws SqlTemplateException {
        var form = MatchForm.of(expression.match());
        var operator = form.operator();
        if (operator == null) {
            // The rendering is discarded; what it binds, in its order, is what the statement binds.
            template.dialect().wordStartMatch("", expression.word(), pattern -> {
                binder.bindParameter(pattern);
                return "?";
            });
            return;
        }
        binder.bindParameter(TextMatch.bindValue(operator, form.text(expression.word()),
                FunctionCalls.column(expression.match().path()), template.dialect()));
    }

    /**
     * Binds parameter values for an object-based expression.
     *
     * <p>The binding order matches the placeholder order produced during compilation.</p>
     *
     * @param metamodel the metamodel describing the target columns.
     * @param object    the object providing the bind values.
     * @param binder    the binder collecting parameter values.
     * @throws SqlTemplateException if binding fails or versioning rules are violated.
     */
    /**
     * Collects the column values of an object expression. Single-column expressions, the vast majority, bind their
     * one value straight from the first-column slots; the name-keyed map is materialized only when a second column
     * appears, since only multi-column expressions need it.
     */
    private static final class ObjectExpressionValues implements BiConsumer<Column, Object> {
        private Column firstColumn;
        private Object firstValue;
        private SequencedMap<String, Object> map;
        private int size;

        void reset() {
            firstColumn = null;
            firstValue = null;
            map = null;
            size = 0;
        }

        @Override
        public void accept(Column column, Object value) {
            if (size++ == 0) {
                firstColumn = column;
                firstValue = value;
                return;
            }
            if (map == null) {
                map = new LinkedHashMap<>();
                map.put(firstColumn.name(), firstValue);
            }
            map.put(column.name(), value);
        }

        /** Hands off the collected values as a map; ownership transfers to the caller. */
        SequencedMap<String, Object> toMap() {
            if (map == null) {
                map = new LinkedHashMap<>();
                if (size == 1) {
                    map.put(firstColumn.name(), firstValue);
                }
            }
            return map;
        }
    }

    /**
     * Renders the test for null of a value in more than one column, as Storm reads it: a foreign key refers to no row
     * when one of its columns is null, and a record without a table of its own is null when all of them are.
     */
    private static String nullCheck(Operator operator, List<Column> columns, Function<Column, String> qualified) {
        boolean foreignKey = columns.stream().allMatch(Column::foreignKey);
        String separator = foreignKey == (operator == Operator.IS_NULL) ? " OR " : " AND ";
        return columns.stream()
                .map(column -> operator.format(qualified.apply(column)))
                .collect(joining(separator, "(", ")"));
    }

    /**
     * Returns the function a value compared with the path passes through: the function a query column names, when
     * the path resolves to that one column, or an empty string.
     */
    private static String valueFunction(Model<Data, ?> model, Metamodel<?, ?> metamodel) throws SqlTemplateException {
        var columns = model.getColumns(metamodel);
        var function = columns.size() == 1 ? columns.getFirst().function() : null;
        return function == null ? "" : function;
    }

    /**
     * Renders a value compared with the path: the bound value passed through the function its query column names and
     * through the path's function calls.
     */
    private static String valueExpression(Metamodel<?, ?> path, String valueFunction, String parameter) {
        return FunctionCalls.render(path, applyFunction(valueFunction, parameter));
    }

    /**
     * Wraps the rendered value in the function, or returns it as it is when there is none.
     */
    private static String applyFunction(String function, String sql) {
        return function.isEmpty() ? sql : function + "(" + sql + ")";
    }

    private void bindObjectExpression(ObjectExpression expression,
                                      boolean fromRow,
                                      TemplateBinder binder) throws SqlTemplateException {
        Operator operator = expression.operator();
        Object object = expression.object();
        Metamodel<?, ?> path = getMetamodel(expression);
        Metamodel<?, ?> metamodel = FunctionCalls.column(path);
        var model = getModel(MetamodelFactory.canonical(metamodel));
        boolean valueFunction = !fromRow && !valueFunction(model, metamodel).isEmpty();
        List<SequencedMap<String, Object>> multiValues = null;
        List<Object> singleValues = new ArrayList<>();
        var values = new ObjectExpressionValues();
        for (var o : getObjectIterable(object)) {
            values.reset();
            if (o == null) {
                values.accept(model.getSingleColumn(metamodel), null);
            } else {
                var derivedObject = switch (o) {
                    case Ref<?> ref -> ref.id();
                    case Data data -> data;
                    case Object it -> it;
                };
                //noinspection unchecked
                model.forEachValue((Metamodel<Data, ?>) metamodel, derivedObject, values);
            }
            if (binder.isVersionAware()) {
                if (o instanceof Data data) {
                    model.forEachValue(List.of(versionColumn(model)), data, values);
                } else {
                    throw new SqlTemplateException("Data object expected for version-aware statement. When using optimistic locking, the WHERE clause value must be a Data instance that contains the version field.");
                }
            }
            if ((multiValues == null || multiValues.isEmpty()) && values.size == 1) {
                singleValues.add(TextMatch.bindValue(operator, o, values.firstValue, metamodel, template.dialect()));
            } else {
                TextMatch.requireSingleColumn(operator, metamodel);
                if (multiValues == null) {
                    multiValues = new ArrayList<>();
                }
                multiValues.add(values.toMap());
            }
        }
        // The list is shaped as it was compiled, so the bound values match the placeholders.
        boolean shaped = InListShape.applies(operator) && !template.inlineParameters();
        if (multiValues != null && !multiValues.isEmpty()) {
            if (shaped) {
                if (inListMode == InListShape.Mode.AUTO) {
                    binder.inListRendered(multiValues.size());
                }
                multiValues = InListShape.padRows(inListMode, multiValues, multiValues.getFirst().size(),
                        template.dialect());
            }
            bindMultiValues(operator, multiValues, binder);
            return;
        }
        if (shaped && !singleValues.isEmpty()) {
            var shape = InListShape.shape(inListMode, singleValues, values.firstColumn.valueType(),
                    path != metamodel || valueFunction || ColumnComparison.storesJson(values.firstColumn),
                    template.dialect());
            if (shape.array() != null) {
                binder.bindParameter(shape.array());
                return;
            }
            if (inListMode == InListShape.Mode.AUTO) {
                // The default mode left the list as placeholders: a statement per length to the database.
                binder.inListRendered(singleValues.size());
            }
            singleValues = shape.values();
        }
        for (var value : singleValues) {
            binder.bindParameter(value);
        }
    }

    /** Returns the version column of the given model. */
    private static Column versionColumn(Model<?, ?> model) {
        for (var column : model.declaredColumns()) {
            if (column.version()) {
                return column;
            }
        }
        throw new NoSuchElementException("No value present");
    }

    /**
     * Binds all values of a multi-column expression in the correct order.
     *
     * <p>The binding order is determined by the dialect's multi-column expression method, ensuring it matches the
     * placeholder order produced during compilation.</p>
     *
     * @param operator    the operator that was used during compilation.
     * @param multiValues the column-to-value mappings to bind.
     * @param binder      the binder collecting parameter values.
     */
    private void bindMultiValues(Operator operator,
                                 List<SequencedMap<String, Object>> multiValues,
                                 TemplateBinder binder) {
        try {
            template.dialect().multiColumnExpression(operator, multiValues, value -> {
                binder.bindParameter(value);
                return "?";
            });
        } catch (SqlTemplateException e) {
            throw new UncheckedSqlTemplateException(e);
        }
    }

    /**
     * Determines whether the given value matches the expected primary key type.
     *
     * @param value  the value to test.
     * @param pkType the primary key type.
     * @return {@code true} if the value represents a primary key value.
     */
    private boolean isPrimaryKeyValue(Object value, @Nullable Class<?> pkType) {
        if (pkType == null) {
            return false;
        }
        if (pkType == value.getClass()) {
            return true;
        }
        return pkType.isPrimitive() && isPrimitiveCompatible(value, pkType);
    }

    /**
     * Tests if the specified object is compatible with the specified primitive class.
     *
     * @param o the object to test.
     * @param clazz the primitive class to test against.
     * @return {@code true} if the object is compatible with the primitive class, {@code false} otherwise.
     */
    private static boolean isPrimitiveCompatible(Object o, Class<?> clazz) {
        if (clazz == int.class) return o instanceof Integer;
        if (clazz == long.class) return o instanceof Long;
        if (clazz == boolean.class) return o instanceof Boolean;
        if (clazz == byte.class) return o instanceof Byte;
        if (clazz == char.class) return o instanceof Character;
        if (clazz == short.class) return o instanceof Short;
        if (clazz == float.class) return o instanceof Float;
        if (clazz == double.class) return o instanceof Double;
        return false;
    }

    /**
     * Resolves a template value into a form that can be processed by the compiler or binder.
     *
     * <p>This method transforms known template value types into their corresponding internal representations
     * (e.g., {@link Subqueryable} to {@link Subquery}, column-level {@link Metamodel} to {@link Column}), and rejects
     * invalid types such as {@link TemplateString} and {@link Stream}.</p>
     *
     * <p>{@link Data} and {@link Ref} instances pass through unchanged and are handled by the caller's switch
     * (compiled via {@code ObjectExpression}, which resolves columns through the model). Other values (scalars,
     * {@link Element} instances, etc.) also pass through unchanged and are compiled or bound by the caller.</p>
     *
     * @param value the value to resolve.
     * @return the resolved value.
     * @throws SqlTemplateException if the value is invalid in this context.
     */
    private @Nullable Object resolveElements(@Nullable Object value) throws SqlTemplateException {
        return switch (value) {
            case TemplateString ignore -> throw new SqlTemplateException("TemplateString is not allowed as a string template value.");
            case Stream<?> ignore -> throw new SqlTemplateException("Stream is not supported as a string template value. Collect the Stream into a List before passing it.");
            case Subqueryable t -> new Subquery(t.getSubquery(), true);
            case Navigable<?, ?> m when m.isColumn() -> new Elements.Column(toColumnMetamodel(m), CASCADE);
            case Navigable<?, ?> ignore -> throw new SqlTemplateException("Path does not reference a column. Use a column-level path (e.g., User_.name) rather than a table-level path.");
            case null, default -> value;
        };
    }

    /**
     * Resolves a navigable used as a template value into a column metamodel. Full metamodels are used as-is; a
     * navigation-only node (one that navigates beyond a {@link Ref}) is rebuilt into a resolvable metamodel for its
     * path so it can be selected or filtered. The rebuilt metamodel is query-only and cannot extract a value.
     */
    private static <T extends Data> Metamodel<T, ?> toColumnMetamodel(Navigable<T, ?> navigable) {
        return navigable instanceof Metamodel<T, ?> metamodel
                ? metamodel
                : Metamodel.of(navigable.root(), navigable.fieldPath());
    }

    /**
     * Resolves the {@link Model} instance corresponding to the given metamodel.
     *
     * @param metamodel the metamodel describing the table.
     * @param <T>       the entity type.
     * @return the resolved model.
     */
    private <T extends Data> Model<T, ?> getModel(Metamodel<?, ?> metamodel) {
        if (isOwnModel(metamodel)) {
            //noinspection unchecked
            return (Model<T, ?>) model;
        }
        try {
            //noinspection unchecked
            return (Model<T, ?>) modelBuilder.build(metamodel.tableType(), false);
        } catch (SqlTemplateException e) {
            throw new UncheckedSqlTemplateException(e);
        }
    }

    /**
     * Returns whether the metamodel's columns are those of the query's own model: a metamodel that crosses no
     * reference and is rooted at the model's type, or at a permitted subtype of the sealed entity the model is of (the
     * metamodel root may be the first permitted subclass, such as Car, while the model is of the sealed interface,
     * such as Vehicle). Any other metamodel is looked up in the model of the table its columns belong to.
     */
    private boolean isOwnModel(Metamodel<?, ?> metamodel) {
        return isRootedAt(model.type(), metamodel.root()) && !crossesReference(metamodel);
    }

    /**
     * Returns whether the given metamodel navigates through a Ref foreign key. Such a metamodel resolves in the
     * referenced table's model rather than the root model, because selecting the root keeps the reference as its
     * foreign key column instead of expanding the referenced entity into the root's columns.
     */
    private static boolean crossesReference(Metamodel<?, ?> metamodel) {
        String path = metamodel.path();
        if (path.isEmpty()) {
            return false;
        }
        Class<?> current = metamodel.root();
        try {
            for (String segment : path.split("\\.")) {
                RecordField field = getRecordField(current, segment);
                if (Ref.class.isAssignableFrom(field.type())) {
                    return true;
                }
                current = field.type();
            }
        } catch (SqlTemplateException e) {
            return false;
        }
        return false;
    }

    /**
     * Converts the specified column into a {@link ColumnExpression} using the current alias resolution rules.
     *
     * <p>The resolved alias depends on the column's metamodel path and the joins that were introduced while building
     * the query model. An exception is thrown if no suitable alias can be found.</p>
     *
     * @param column the column to convert.
     * @return the column expression with alias and optional SQL expression override.
     */
    @Override
    public ColumnExpression toColumnExpression(Column column) {
        return toColumnExpression(column, model.type(), null);
    }

    /**
     * Converts the specified column into a {@link ColumnExpression}, resolving its alias at the metamodel the column
     * was navigated by when that is not a metamodel of the query's own model.
     *
     * <p>A column that is reached through a reference, or by a path from a table other than the query's own, is
     * looked up in the model of the table it belongs to, where its own path is empty. When that table is also the
     * type the query is rooted at, the column would otherwise resolve to the root occurrence, which is the wrong one
     * for a table joined to itself. Resolving at the navigated metamodel selects the occurrence that the join was
     * generated for: at the path the reference was navigated from, or at the path from the explicitly joined table
     * the metamodel is rooted at.</p>
     *
     * <p>A column navigated from a table other than the query's own that the query does not hold at the path names
     * the nearest enclosing query that holds it, as SQL resolves a name in the nearest enclosing scope: the subquery
     * is correlated on that query's row. It never resolves to the query's own table, nor to a table of the same type
     * reached another way, since the row at the navigated path is a different one.</p>
     */
    private ColumnExpression toColumnExpression(Column column, Class<? extends Data> source,
                                                @Nullable Metamodel<?, ?> navigated) {
        try {
            var metamodel = column.metamodel();
            if (navigated == null && ProjectionPaths.mapsPaths(metamodel.root())) {
                var place = MetamodelFactory.canonical(metamodel);
                String columnName = column.qualifiedName(template.dialect());
                return new ColumnExpression(column.type(), columnName,
                        sourceAlias(place.root(), place.tableType(), place.path(), columnName), column.index());
            }
            var held = isRootedAt(source, metamodel.root()) ? source : metamodel.root();
            String alias = resolveAlias(held, metamodel.root(), metamodel.tableType(), metamodel.path(), metamodel.fieldPath(),
                    navigated, column.qualifiedName(template.dialect()));
            // For JOINED sealed entities without a discriminator, the discriminator column (index 1)
            // is replaced by a CASE expression that resolves the concrete type from extension table PKs.
            if (column.index() == 1 && !column.insertable() && navigated == null
                    && isJoinedEntity(source) && !hasDiscriminator(source)) {
                String caseExpression = buildDiscriminatorCaseExpression(source, alias);
                return new ColumnExpression(column.type(), column.qualifiedName(template.dialect()), alias, column.index(), caseExpression);
            }
            return new ColumnExpression(column.type(), column.qualifiedName(template.dialect()), alias, column.index());
        } catch (SqlTemplateException e) {
            throw new UncheckedSqlTemplateException(e);
        }
    }

    /**
     * Resolves the alias of the table a column is read from, as
     * {@link #toColumnExpression(Column, Class, Metamodel)} states.
     *
     * @param source the type whose rows the column belongs to: the sealed entity for a column rooted at the subtype
     *               declaring its field, and the type the column's path starts at otherwise.
     * @param root the type the column's path starts at.
     * @param tableType the table the column belongs to.
     * @param path the path from {@code root} to {@code tableType}.
     * @param fieldPath the path from {@code root} to the column's field.
     * @param navigated the metamodel the column was navigated by, or {@code null}.
     * @param columnName the column's name, for the message of a column the query does not hold.
     * @return the alias.
     * @throws SqlTemplateException if the query holds no table for the column.
     */
    private String resolveAlias(Class<? extends Data> source, Class<? extends Data> root,
                                Class<? extends Data> tableType, String path, String fieldPath,
                                @Nullable Metamodel<?, ?> navigated, String columnName) throws SqlTemplateException {
        String alias = null;
        if (navigated != null) {
            if (!isRootedAt(model.type(), navigated.root())) {
                alias = aliasMapper.findAlias(navigated, INNER).orElse(null);
                if (alias == null) {
                    alias = aliasMapper.findAlias(navigated, OUTER).orElse(null);
                }
                if (alias == null) {
                    throw new SqlTemplateException(aliasMapper.isConditionOf(navigated.root())
                            ? "The condition of the join of %1$s names a column of %2$s at '%3$s', a table beyond the rows the join adds, which the condition cannot read. Compare the columns of %1$s itself, or name the table by a path from %4$s."
                                    .formatted(navigated.root().getSimpleName(), tableType.getSimpleName(), navigated.path(), model.type().getSimpleName())
                            : "Cannot find alias for column %s at %s: %s is not part of this query rooted at %s. Join the table or correct the metamodel path.".formatted(
                                    columnName, navigated, tableType.getSimpleName(), model.type().getSimpleName()));
                }
            } else if (!navigated.path().isEmpty()) {
                alias = aliasMapper.findOwnAlias(navigated.root(), navigated.tableType(), navigated.path()).orElse(null);
            }
            if (alias != null) {
                return alias;
            }
        }
        boolean ownTable = isRootedAt(model.type(), root);
        var held = ownTable || navigated != null ? root : queryTables.heldType(root);
        if (held != root) {
            return sourceAlias(held, tableType, path, columnName);
        }
        if (ownTable) {
            alias = path.isEmpty()
                    ? fieldAlias(model.type(), table.alias(), root, fieldPath)
                    : aliasMapper.findOwnAlias(root, tableType, path).orElse(null);
        } else if (source != root) {
            // A sealed entity the query joins, whose columns are rooted at the subtypes declaring their fields.
            alias = path.isEmpty()
                    ? fieldAlias(source, aliasMapper.findAlias(source, source, path).orElse(null), root, fieldPath)
                    : aliasMapper.findSubtypeAlias(source, root, tableType, path).orElse(null);
        } else {
            // The column's metamodel is rooted at a different table than the query model root: the SELECT
            // target differs from the FROM table, or the root is joined explicitly. The alias mapper places the
            // path from the query model root, or from the join.
            alias = aliasMapper.findAlias(root, tableType, path, fieldPath, INNER).orElse(null);
        }
        if (alias == null) {
            alias = aliasMapper.findAlias(tableType, null, INNER).orElse(null);
        }
        if (alias == null) {
            throw aliasNotFound(columnName, tableType);
        }
        return alias;
    }

    /**
     * Returns the alias of a table that a projection reads which the query selects from the rows of its source.
     *
     * @param source the source of the projection.
     * @param tableType the type of the table, as the projection or its source holds it.
     * @param path the path from the source to the table.
     * @param columnName the name of the column to read, for the message of a column the query does not hold.
     * @return the alias.
     * @throws SqlTemplateException if the query holds no table at the path.
     */
    private String sourceAlias(Class<? extends Data> source, Class<? extends Data> tableType, String path,
                               String columnName) throws SqlTemplateException {
        return path.isEmpty() && source == model.type()
                ? table.alias()
                : aliasMapper.findSourceAlias(source, tableType, path)
                        .orElseThrow(() -> aliasNotFound(columnName, tableType));
    }

    /**
     * Returns the alias of the table that holds a field of a type: the alias of the type's own table, or of the
     * extension table of the declaring subtype for a field only some subtypes of a joined hierarchy declare. The
     * discriminator maps no field, and is a column of the hierarchy's own table.
     */
    private @Nullable String fieldAlias(Class<? extends Data> type, @Nullable String alias,
                                        Class<? extends Data> subtype, String fieldPath) throws SqlTemplateException {
        return alias != null && isExtensionField(type, fieldPath)
                ? aliasMapper.findExtensionAlias(subtype, alias, INNER).orElse(null)
                : alias;
    }

    private SqlTemplateException aliasNotFound(String columnName, Class<? extends Data> tableType) {
        return new SqlTemplateException("Cannot find alias for column %s: %s is not part of this query rooted at %s. Join the table or correct the metamodel path.".formatted(
                columnName, tableType.getSimpleName(), model.type().getSimpleName()));
    }

    /**
     * Builds a CASE expression that resolves the concrete type for a JOINED sealed entity without a
     * discriminator column. The expression checks which extension table has a matching row via LEFT JOIN.
     *
     * <p>Example output: {@code CASE WHEN jc.id IS NOT NULL THEN 'JoinedCat' WHEN jd.id IS NOT NULL THEN 'JoinedDog' END}</p>
     *
     * @param sealedType the sealed entity.
     * @param alias the alias of the sealed entity's own table.
     */
    private String buildDiscriminatorCaseExpression(Class<?> sealedType, String alias) throws SqlTemplateException {
        Class<?>[] permitted = sealedType.getPermittedSubclasses();
        if (permitted == null || permitted.length == 0) {
            throw new SqlTemplateException("Sealed type %s has no permitted subclasses.".formatted(sealedType.getSimpleName()));
        }
        DiscriminatorType discriminatorType = getDiscriminatorType(sealedType);
        StringBuilder sb = new StringBuilder("CASE");
        for (Class<?> subtype : permitted) {
            // Find the alias for this subtype's extension table.
            @SuppressWarnings("unchecked")
            Class<? extends Data> subtypeData = (Class<? extends Data>) subtype;
            String extAlias = aliasMapper.findExtensionAlias(subtypeData, alias, INNER).orElse(null);
            if (extAlias == null) {
                throw new SqlTemplateException("Cannot find alias for extension table of subtype: %s.".formatted(subtype.getSimpleName()));
            }
            // Get the PK column name from the subtype's model.
            var subtypeModel = modelBuilder.build(subtypeData, false);
            String pkColumnName = subtypeModel.declaredColumns().stream()
                    .filter(Column::primaryKey)
                    .findFirst()
                    .map(c -> c.qualifiedName(template.dialect()))
                    .orElseThrow(() -> new SqlTemplateException("No PK column in %s model.".formatted(subtype.getSimpleName())));
            Object discriminatorValue = RecordReflection.getDiscriminatorValue(subtype, sealedType);
            String thenClause = switch (discriminatorType) {
                case INTEGER -> " WHEN %s.%s IS NOT NULL THEN %s".formatted(extAlias, pkColumnName, discriminatorValue);
                case STRING, CHAR -> " WHEN %s.%s IS NOT NULL THEN '%s'".formatted(extAlias, pkColumnName, discriminatorValue);
            };
            sb.append(thenClause);
        }
        sb.append(" END");
        return sb.toString();
    }

    /**
     * Returns the fully qualified column name including its table alias.
     *
     * @param column the column to qualify.
     * @return the fully qualified column name.
     */
    private String toFullyQualifiedColumn(Column column) {
        return toFullyQualifiedColumn(column, null);
    }

    private String toFullyQualifiedColumn(Column column, @Nullable Metamodel<?, ?> navigated) {
        return toColumnExpression(column, model.type(), navigated).toSql();
    }
}
