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

import static java.util.List.copyOf;
import static java.util.stream.Collectors.joining;
import static java.util.stream.Collectors.toSet;
import static st.orm.ResolveScope.CASCADE;
import static st.orm.ResolveScope.INNER;
import static st.orm.core.spi.Providers.getORMConverter;
import static st.orm.core.template.Templates.delete;
import static st.orm.core.template.Templates.from;
import static st.orm.core.template.Templates.insert;
import static st.orm.core.template.Templates.param;
import static st.orm.core.template.Templates.select;
import static st.orm.core.template.Templates.set;
import static st.orm.core.template.Templates.table;
import static st.orm.core.template.Templates.update;
import static st.orm.core.template.Templates.values;
import static st.orm.core.template.Templates.where;
import static st.orm.core.template.impl.Elements.Clause.GROUP_BY;
import static st.orm.core.template.impl.RecordReflection.findJoinedSealedParent;
import static st.orm.core.template.impl.RecordReflection.findPkField;
import static st.orm.core.template.impl.RecordReflection.findProjectionQuery;
import static st.orm.core.template.impl.RecordReflection.findRecordFields;
import static st.orm.core.template.impl.RecordReflection.findSingleTableSealedParent;
import static st.orm.core.template.impl.RecordReflection.getFkFields;
import static st.orm.core.template.impl.RecordReflection.getForeignKeys;
import static st.orm.core.template.impl.RecordReflection.getPrimaryKeys;
import static st.orm.core.template.impl.RecordReflection.getRecordType;
import static st.orm.core.template.impl.RecordReflection.getRefDataType;
import static st.orm.core.template.impl.RecordReflection.getSealedFields;
import static st.orm.core.template.impl.RecordReflection.isJoinedEntity;
import static st.orm.core.template.impl.RecordReflection.isRecord;
import static st.orm.core.template.impl.RecordReflection.isRootedAt;
import static st.orm.core.template.impl.RecordReflection.isSealedEntity;
import static st.orm.core.template.impl.RecordReflection.isTypePresent;
import static st.orm.core.template.impl.RecordReflection.isTypeSelected;
import static st.orm.core.template.impl.RecordReflection.mapForeignKeys;
import static st.orm.core.template.impl.RecordReflection.selectedOccurrences;
import static st.orm.core.template.impl.RecordValidation.validateDataType;
import static st.orm.core.template.impl.SqlParser.endsWithKeyword;
import static st.orm.core.template.impl.SqlParser.getSqlOperation;
import static st.orm.core.template.impl.SqlParser.isRequiredCondition;
import static st.orm.core.template.impl.SqlParser.removeComments;
import static st.orm.core.template.impl.SqlParser.startsWithKeyword;
import static st.orm.core.template.impl.SubtypeDiscriminator.isSingleTableSubtype;
import static st.orm.spi.SqlOperation.DELETE;
import static st.orm.spi.SqlOperation.INSERT;
import static st.orm.spi.SqlOperation.SELECT;
import static st.orm.spi.SqlOperation.UPDATE;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.ListIterator;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.jspecify.annotations.Nullable;
import st.orm.BindVars;
import st.orm.Data;
import st.orm.DbTable;
import st.orm.DefaultJoinType;
import st.orm.Element;
import st.orm.Entity;
import st.orm.FK;
import st.orm.JoinType;
import st.orm.Metamodel;
import st.orm.Navigable;
import st.orm.PK;
import st.orm.Ref;
import st.orm.SelectMode;
import st.orm.SqlFunction;
import st.orm.SqlTemplateException;
import st.orm.core.spi.ORMReflection;
import st.orm.core.spi.Providers;
import st.orm.core.template.Query;
import st.orm.core.template.SqlTemplate;
import st.orm.core.template.TemplateString;
import st.orm.core.template.impl.AliasMapper.Place;
import st.orm.core.template.impl.Elements.Alias;
import st.orm.core.template.impl.Elements.Column;
import st.orm.core.template.impl.Elements.Columns;
import st.orm.core.template.impl.Elements.Cursor;
import st.orm.core.template.impl.Elements.Delete;
import st.orm.core.template.impl.Elements.DerivedSelect;
import st.orm.core.template.impl.Elements.Distinct;
import st.orm.core.template.impl.Elements.Expression;
import st.orm.core.template.impl.Elements.Fetch;
import st.orm.core.template.impl.Elements.From;
import st.orm.core.template.impl.Elements.Insert;
import st.orm.core.template.impl.Elements.JoinedTables;
import st.orm.core.template.impl.Elements.ObjectExpression;
import st.orm.core.template.impl.Elements.PathExpression;
import st.orm.core.template.impl.Elements.PositionExpression;
import st.orm.core.template.impl.Elements.RankingExpression;
import st.orm.core.template.impl.Elements.SearchExpression;
import st.orm.core.template.impl.Elements.Select;
import st.orm.core.template.impl.Elements.SelectedRows;
import st.orm.core.template.impl.Elements.Source;
import st.orm.core.template.impl.Elements.Subquery;
import st.orm.core.template.impl.Elements.SubtypeRows;
import st.orm.core.template.impl.Elements.Table;
import st.orm.core.template.impl.Elements.TableSource;
import st.orm.core.template.impl.Elements.TableTarget;
import st.orm.core.template.impl.Elements.Target;
import st.orm.core.template.impl.Elements.TemplateExpression;
import st.orm.core.template.impl.Elements.TemplateSource;
import st.orm.core.template.impl.Elements.TemplateTarget;
import st.orm.core.template.impl.Elements.Update;
import st.orm.core.template.impl.Elements.UpdateTarget;
import st.orm.core.template.impl.Elements.Where;
import st.orm.core.template.impl.Elements.WrittenTable;
import st.orm.core.template.impl.SqlTemplateImpl.ElementNode;
import st.orm.core.template.impl.SqlTemplateImpl.Wrapped;
import st.orm.mapping.RecordField;
import st.orm.mapping.RecordType;
import st.orm.spi.SqlOperation;

/**
 * Prepares a {@link TemplateString} for compilation and binding.
 *
 * <p>This class performs three responsibilities:</p>
 *
 * <ul>
 *   <li><b>Preprocessing</b>: determines the {@link SqlOperation} and resolves raw template values into {@link Element}
 *   instances with context-aware rules.</li>
 *   <li><b>Post-processing</b>: derives table aliases and join structure, and registers join mappings required for
 *   expression compilation and record mapping.</li>
 *   <li><b>Preparation</b>: produces a {@link TemplateProcessor} and a {@link CompilationContext} that can be compiled
 *   once and then bound repeatedly.</li>
 * </ul>
 *
 * <p>Preparation is per template invocation. A prepared template can be correlated with a parent processor when nested
 * subqueries must share alias resolution and hint ordering.</p>
 *
 * @since 1.8
 */
class TemplatePreparation {

    /**
     * Reflection helper used to interpret runtime classes and supported types.
     */
    private static final ORMReflection REFLECTION = Providers.getORMReflection();

    /**
     * The template being prepared.
     */
    private final SqlTemplate template;

    /**
     * Builder for resolving ORM models used during post-processing and query model creation.
     */
    private final ModelBuilder modelBuilder;

    /**
     * Dialect helper used for constructing SQL fragments such as join conditions.
     */
    private final SqlDialectTemplate dialectTemplate;

    /**
     * Factory for creating the optional {@link QueryModel} used by expression compilation and alias resolution.
     */
    private final QueryModelFactory queryModelFactory;

    /**
     * Creates a new preparation instance for a specific {@link SqlTemplate}.
     *
     * @param template     the template to prepare.
     * @param modelBuilder the model builder used for resolving record and table metadata.
     */
    TemplatePreparation(SqlTemplate template, ModelBuilder modelBuilder) {
        this.template = template;
        this.modelBuilder = modelBuilder;
        this.dialectTemplate = new SqlDialectTemplate(template.dialect());
        this.queryModelFactory = new QueryModelFactory(template, modelBuilder);
    }

    /**
     * Binding context produced by {@link #preprocess(TemplateString)}.
     *
     * <p>This context contains the raw template fragments, resolved elements (not yet post-processed), and the SQL
     * operation determined from the template string.</p>
     *
     * @param fragments  the template fragments.
     * @param elements   resolved elements corresponding to template values.
     * @param operation  the SQL operation inferred from the template.
     */
    record BindingContext(List<String> fragments, List<Element> elements, SqlOperation operation) { }

    /**
     * Compilation context produced by {@link #prepare(BindingContext)}.
     *
     * <p>This context contains the fragments and post-processed elements used by
     * {@link TemplateProcessor#compile(CompilationContext, boolean)}.</p>
     *
     * @param fragments   the template fragments.
     * @param elements    post-processed elements, possibly containing {@link Wrapped} nodes to inject joins.
     * @param operation   the SQL operation inferred from the template.
     * @param groupedKeys the keys the statement names in place of a foreign key column, from the element at which it
     *                    does.
     */
    record CompilationContext(List<String> fragments, List<Element> elements, SqlOperation operation,
                              GroupedKeys groupedKeys) { }

    /**
     * Prepared template consisting of a processor and its compilation context.
     *
     * <p>The returned processor can be compiled once and then bound multiple times. When preparation is performed as a
     * child of another processor, compilation state is shared via the parent-child processor relationship.</p>
     *
     * @param processor the processor responsible for compilation and binding.
     * @param context   the compilation context to compile.
     */
    record PreparedTemplate(TemplateProcessor processor, CompilationContext context) { }

    /**
     * Preprocesses a template string into fragments and resolved elements.
     *
     * <p>This step determines the {@link SqlOperation} and resolves each raw value into an {@link Element} based on
     * operation, surrounding SQL fragments, and template configuration.</p>
     *
     * @param templateString the template string to preprocess.
     * @return the binding context.
     * @throws SqlTemplateException if a value cannot be resolved in the given context.
     */
    BindingContext preprocess(TemplateString templateString) throws SqlTemplateException {
        var fragments = templateString.fragments();
        var values = templateString.values();
        var operation = getSqlOperation(templateString, template.dialect());
        var elements = resolveElements(operation, values, fragments);
        assert values.size() == elements.size();
        return new BindingContext(fragments, elements, operation);
    }

    /**
     * Prepares a binding context for compilation without correlation.
     *
     * @param bindingContext the binding context.
     * @return the prepared template.
     * @throws SqlTemplateException if preparation fails.
     */
    PreparedTemplate prepare(BindingContext bindingContext) throws SqlTemplateException {
        return prepare(bindingContext, StatementFacts.NONE);
    }

    /**
     * Prepares a statement's template with the facts its builder asserts, which the processor applies as it compiles.
     *
     * @param bindingContext the binding context.
     * @param facts what the builder asserts about the statement.
     * @return the prepared template.
     * @throws SqlTemplateException if preparation fails.
     */
    PreparedTemplate prepare(BindingContext bindingContext, StatementFacts facts) throws SqlTemplateException {
        return prepare(bindingContext, null, false, facts);
    }

    /**
     * Prepares a binding context for compilation and binding.
     *
     * <p>This method performs post-processing (aliases, joins, mapping availability) and creates the processor to compile
     * and bind the statement. When {@code correlate} is true, aliases may be shared with the parent processor.</p>
     *
     * @param bindingContext  the binding context.
     * @param parentProcessor the parent processor used for correlated nested preparation, or {@code null}.
     * @param correlate       whether the preparation should correlate with the parent processor.
     * @return the prepared template.
     * @throws SqlTemplateException if preparation fails.
     */
    PreparedTemplate prepare(
            BindingContext bindingContext,
            @Nullable TemplateProcessor parentProcessor,
            boolean correlate
    ) throws SqlTemplateException {
        return prepare(bindingContext, parentProcessor, correlate, StatementFacts.NONE);
    }

    private PreparedTemplate prepare(
            BindingContext bindingContext,
            @Nullable TemplateProcessor parentProcessor,
            boolean correlate,
            StatementFacts facts
    ) throws SqlTemplateException {
        assert !correlate || parentProcessor != null;
        var tableUse = new TableUse();
        var tableMapper = new TableMapper();
        var queryTables = QueryTables.of(bindingContext.elements());
        var aliasMapper = new AliasMapper(
                tableUse,
                queryTables,
                template.tableAliasResolver(),
                template.tableNameResolver(),
                template.schemaResolver(),
                correlate ? parentProcessor.aliasMapper() : null
        );
        var postProcessedElements = postProcessElements(bindingContext.operation(), bindingContext.elements(), queryTables, aliasMapper, tableMapper);
        var groupedKeys = resolveColumns(postProcessedElements, queryTables);
        requireSubtypeRows(bindingContext.fragments(), postProcessedElements);
        var flattened = postProcessedElements.stream()
                .flatMap(e -> e instanceof Wrapped(var elements) ? elements.stream().map(ElementNode::element) : Stream.of(e))
                .toList();
        var queryModel = queryModelFactory.getQueryModel(flattened, queryTables, tableMapper, aliasMapper).orElse(null);
        TemplateProcessor processor;
        if (parentProcessor == null) {
            processor = new TemplateProcessor(template, this, bindingContext.operation(), modelBuilder, tableUse, aliasMapper, queryModel, facts);
        } else {
            processor = parentProcessor.child(this, bindingContext.operation(), modelBuilder, tableUse, aliasMapper, queryModel);
        }
        return new PreparedTemplate(processor,
                new CompilationContext(bindingContext.fragments(), postProcessedElements, bindingContext.operation(), groupedKeys));
    }

    /**
     * Resolves a {@link BindVars} value into an appropriate element based on operation and surrounding fragment.
     *
     * <p>{@link BindVars} must appear in specific locations, for example after WHERE, SET, or VALUES. This method converts
     * a raw bind vars value into an element that encodes the correct target clause.</p>
     *
     * @param operation         the SQL operation.
     * @param previousFragment  the fragment before the value.
     * @param bindVars          the bind vars value.
     * @return the resolved element.
     * @throws SqlTemplateException if the bind vars value is not valid in the given context.
     */
    private Element resolveBindVarsElement(
            SqlOperation operation,
            String previousFragment,
            BindVars bindVars
    ) throws SqlTemplateException {
        String previous = removeComments(previousFragment, template.dialect()).stripTrailing().toUpperCase();
        return switch (operation) {
            case SELECT, DELETE, UNDEFINED -> {
                if (endsWithKeyword(previous, "WHERE")) {
                    yield where(bindVars);
                }
                throw new SqlTemplateException("BindVars element expected after WHERE.");
            }
            case INSERT -> {
                if (endsWithKeyword(previous, "WHERE")) {
                    yield where(bindVars);
                }
                if (endsWithKeyword(previous, "VALUES")) {
                    yield values(bindVars);
                }
                throw new SqlTemplateException("BindVars element expected after VALUES or WHERE.");
            }
            case UPDATE -> {
                if (endsWithKeyword(previous, "SET")) {
                    yield set(bindVars);
                }
                if (endsWithKeyword(previous, "WHERE")) {
                    yield where(bindVars);
                }
                throw new SqlTemplateException("BindVars element expected after SET or WHERE.");
            }
        };
    }

    /**
     * Resolves a raw object value into an element based on operation and surrounding fragment.
     *
     * <p>Objects after WHERE are treated as where-objects (and must be non-null). Records after VALUES or SET are treated
     * as record value sources. All other objects become parameters.</p>
     *
     * @param operation         the SQL operation.
     * @param previousFragment  the fragment before the value.
     * @param o                 the value to resolve.
     * @return the resolved element.
     * @throws SqlTemplateException if the object is invalid in the given context.
     */
    private Element resolveObjectElement(
            SqlOperation operation,
            String previousFragment,
            @Nullable Object o
    ) throws SqlTemplateException {
        String previous = removeComments(previousFragment, template.dialect()).stripTrailing().toUpperCase();
        return switch (operation) {
            case SELECT, DELETE, UNDEFINED -> whereOrParam(previous, o);
            case INSERT -> {
                if (endsWithKeyword(previous, "VALUES")) {
                    if (o instanceof Data r) {
                        yield values(r);
                    }
                    throw new SqlTemplateException("Record expected after VALUES.");
                }
                yield whereOrParam(previous, o);
            }
            case UPDATE -> {
                if (endsWithKeyword(previous, "SET")) {
                    if (o instanceof Data r) {
                        yield set(r);
                    }
                    throw new SqlTemplateException("Record expected after SET.");
                }
                yield whereOrParam(previous, o);
            }
        };
    }

    /**
     * Resolves an object in a position where a where-object is accepted: after WHERE the object becomes a
     * where-element (and must be non-null), anywhere else it becomes a parameter.
     */
    private Element whereOrParam(String previous, @Nullable Object o) throws SqlTemplateException {
        if (endsWithKeyword(previous, "WHERE")) {
            if (o != null) {
                return where(o);
            }
            throw new SqlTemplateException("Non-null object expected after WHERE.");
        }
        return param(o);
    }

    /**
     * Resolves an array value into an element.
     *
     * <p>Arrays are treated like iterables and may be used for IN-like constructs or as parameter collections depending on
     * context.</p>
     *
     * @param operation         the SQL operation.
     * @param previousFragment  the fragment before the value.
     * @param array             the array to resolve.
     * @return the resolved element.
     * @throws SqlTemplateException if the array is invalid in the given context.
     */
    private Element resolveArrayElement(
            SqlOperation operation,
            String previousFragment,
            Object[] array
    ) throws SqlTemplateException {
        return resolveIterableElement(operation, previousFragment, List.of(array));
    }

    /**
     * Resolves an iterable value into an element based on operation and surrounding fragment.
     *
     * <p>Iterables after WHERE become where-iterables. Iterables after VALUES in INSERT must contain only records. In all
     * other contexts they are treated as parameter values.</p>
     *
     * @param operation         the SQL operation.
     * @param previousFragment  the fragment before the value.
     * @param iterable          the iterable to resolve.
     * @return the resolved element.
     * @throws SqlTemplateException if the iterable is invalid in the given context.
     */
    @SuppressWarnings("unchecked")
    private Element resolveIterableElement(
            SqlOperation operation,
            String previousFragment,
            Iterable<?> iterable
    ) throws SqlTemplateException {
        String previous = removeComments(previousFragment, template.dialect()).stripTrailing().toUpperCase();
        return switch (operation) {
            case SELECT, UPDATE, DELETE, UNDEFINED -> {
                if (endsWithKeyword(previous, "WHERE")) {
                    yield where(iterable);
                }
                yield param(iterable);
            }
            case INSERT -> {
                if (endsWithKeyword(previous, "VALUES")) {
                    if (StreamSupport.stream(iterable.spliterator(), false).allMatch(it -> it instanceof Data)) {
                        yield values((Iterable<? extends Data>) iterable);
                    }
                    throw new SqlTemplateException("Records expected after VALUES.");
                }
                if (endsWithKeyword(previous, "WHERE")) {
                    yield where(iterable);
                }
                yield param(iterable);
            }
        };
    }

    /**
     * Resolves a table type into an element based on operation and surrounding fragments.
     *
     * <p>Depending on where the type is used in the template, it can represent FROM, JOIN, SELECT projection, INTO, UPDATE
     * target, DELETE target, or alias access.</p>
     *
     * @param operation         the SQL operation.
     * @param first             the first statement element (Select/Insert/Update/Delete), if already seen.
     * @param previousFragment  the fragment before the value.
     * @param nextFragment      the fragment after the value.
     * @param recordType        the record type to resolve.
     * @return the resolved element.
     * @throws SqlTemplateException if the type cannot be used in the given context.
     */
    private Element resolveTypeElement(
            SqlOperation operation,
            @Nullable Element first,
            String previousFragment,
            String nextFragment,
            Class<? extends Data> recordType
    ) throws SqlTemplateException {
        if (nextFragment.startsWith(".")) {
            return new Alias(recordType, CASCADE);
        }
        String next = removeComments(nextFragment, template.dialect()).stripLeading().toUpperCase();
        String previous = removeComments(previousFragment, template.dialect()).stripTrailing().toUpperCase();
        return switch (operation) {
            case SELECT -> {
                if (endsWithKeyword(previous, "FROM")) {
                    boolean autoJoin = first instanceof Select select
                            && isTypePresent(recordType, QueryTables.of(recordType).heldType(select.table()));
                    yield from(recordType, autoJoin);
                }
                if (endsWithKeyword(previous, "JOIN")) {
                    yield table(recordType);
                }
                yield select(recordType);
            }
            case INSERT -> {
                if (endsWithKeyword(previous, "INTO")) {
                    yield insert(recordType);
                }
                yield table(recordType);
            }
            case UPDATE -> {
                if (endsWithKeyword(previous, "UPDATE")) {
                    yield update(recordType);
                }
                yield table(recordType);
            }
            case DELETE -> {
                if (startsWithKeyword(next, "FROM")) {
                    yield delete(recordType);
                }
                if (endsWithKeyword(previous, "FROM")) {
                    yield from(recordType, false);
                }
                yield table(recordType);
            }
            case UNDEFINED -> table(recordType);
        };
    }

    /**
     * Resolves raw template values into {@link Element} instances.
     *
     * <p>The resolution is context-aware: the operation, fragments, and template configuration influence how values are
     * interpreted. For example, a {@link Data} instance after VALUES becomes a {@code values(record)} element, while the
     * same instance elsewhere becomes a parameter.</p>
     *
     * <p>This method also enforces constraints such as single statement element usage (Select/Insert/Update/Delete) and
     * record support configuration.</p>
     *
     * @param sqlOperation the operation inferred from the template.
     * @param values       the raw template values.
     * @param fragments    the template fragments.
     * @return resolved elements corresponding one-to-one with {@code values}.
     * @throws SqlTemplateException if a value cannot be resolved or violates statement rules.
     */
    List<Element> resolveElements(
            SqlOperation sqlOperation,
            List<?> values,
            List<String> fragments
    ) throws SqlTemplateException {
        List<Element> resolvedValues = new ArrayList<>();
        Element first = null;
        From from = null;
        List<Class<? extends Data>> named = new ArrayList<>();
        for (int i = 0; i < values.size(); i++) {
            var v = values.get(i);
            // Most values of a built query are elements already.
            Element element = v instanceof Element it
                    ? requireAllowed(it, sqlOperation, first)
                    : resolveValue(v, sqlOperation, first, fragments.get(i), fragments.get(i + 1));
            if (first == null && (element instanceof Select || element instanceof Insert || element instanceof Update
                    || element instanceof UpdateTarget || element instanceof Delete)) {
                first = element;
            }
            if (element instanceof From it) {
                from = it;
            } else if (element instanceof Table(var table, var ignore)) {
                named.add(table);
            }
            resolvedValues.add(ProjectionPaths.atSource(element));
        }
        if (from != null && from.source() instanceof TableSource(var table)) {
            for (var type : named) {
                String message = ProjectionPaths.validateNamed(type, table, from.autoJoin());
                if (!message.isEmpty()) {
                    throw new SqlTemplateException(message);
                }
            }
        }
        return resolvedValues;
    }

    /**
     * Returns the element when the statement allows it: the element that opens a statement belongs to one kind of
     * statement and occurs once in it, except that a statement can select more than one record, and an element that
     * names a record needs record support.
     *
     * @param element   the element.
     * @param operation the SQL operation.
     * @param first     the element that opens the statement, if already seen.
     * @return the element.
     * @throws SqlTemplateException if the statement does not allow the element.
     */
    private Element requireAllowed(Element element, SqlOperation operation, @Nullable Element first)
            throws SqlTemplateException {
        if (element instanceof Select it) {
            requireOpening("Select", SELECT, operation);
            requireRecordSupport(it.table());
        } else if (element instanceof Insert it) {
            requireOpening("Insert", INSERT, operation);
            requireRecordSupport(it.table());
            requireSingle("Insert", first);
        } else if (element instanceof Update it) {
            requireOpening("Update", UPDATE, operation);
            requireRecordSupport(it.table());
            requireSingle("Update", first);
        } else if (element instanceof UpdateTarget) {
            requireOpening("Update target", UPDATE, operation);
            requireSingle("Update target", first);
        } else if (element instanceof Delete it) {
            requireOpening("Delete", DELETE, operation);
            requireRecordSupport(it.table());
            requireSingle("Delete", first);
        } else if (element instanceof Table it) {
            requireRecordSupport(it.table());
        }
        return element;
    }

    private static void requireOpening(String name, SqlOperation expected, SqlOperation operation)
            throws SqlTemplateException {
        if (operation != expected) {
            throw new SqlTemplateException("%s element is only allowed for %s statements."
                    .formatted(name, expected.name().toLowerCase(Locale.ROOT)));
        }
    }

    private static void requireSingle(String name, @Nullable Element first) throws SqlTemplateException {
        if (first != null) {
            throw new SqlTemplateException("Only a single %s element is allowed.".formatted(name));
        }
    }

    private void requireRecordSupport(Class<?> type) throws SqlTemplateException {
        if (!template.supportRecords()) {
            throw new SqlTemplateException("Records are not supported in this configuration: '%s'."
                    .formatted(type.getSimpleName()));
        }
    }

    /**
     * Resolves a raw template value into the element that stands for it.
     *
     * @param value            the raw template value.
     * @param sqlOperation     the operation inferred from the template.
     * @param first            the element that opens the statement, if already seen.
     * @param previousFragment the fragment before the value.
     * @param nextFragment     the fragment after the value.
     * @return the resolved element.
     * @throws SqlTemplateException if the value cannot be resolved.
     */
    private Element resolveValue(
            @Nullable Object value,
            SqlOperation sqlOperation,
            @Nullable Element first,
            String previousFragment,
            String nextFragment
    ) throws SqlTemplateException {
        return switch (value) {
            case Expression e -> new Cacheable(e);
            case Navigable<?, ?> m when m.isColumn() -> new Column(toColumnMetamodel(m), CASCADE);
            case Navigable<?, ?> ignore -> throw new SqlTemplateException(
                    "Path does not reference a column. Use a column-level path (e.g., User_.name) rather than a table-level path.");
            case Class<?> c -> {
                if (isRecord(c)) {
                    requireRecordSupport(c);
                }
                yield resolveTypeElement(sqlOperation, first, previousFragment, nextFragment, REFLECTION.getDataType(c));
            }
            case BindVars b -> resolveBindVarsElement(sqlOperation, previousFragment, b);
            case Subqueryable t -> new Subquery(t.getSubquery(), true);
            case Object[] a -> resolveArrayElement(sqlOperation, previousFragment, a);
            case Iterable<?> l -> resolveIterableElement(sqlOperation, previousFragment, l);
            case Object k when REFLECTION.isSupportedType(k) ->
                    resolveTypeElement(sqlOperation, first, previousFragment, nextFragment, REFLECTION.getDataType(k));
            case TemplateString ignore -> throw new SqlTemplateException("TemplateString not allowed as string template value.");
            case Stream<?> ignore -> throw new SqlTemplateException("Stream not supported as string template value.");
            case Query ignore -> throw new SqlTemplateException("Query not supported as string template value. Use QueryBuilder instead.");
            case Object o -> resolveObjectElement(sqlOperation, previousFragment, o);
            case null -> param(value);
        };
    }

    /**
     * Post-processes elements to derive aliases, joins, and mapping availability.
     *
     * <p>This step mutates the element list. In particular, it may replace the FROM element by a {@link Wrapped} node
     * containing the FROM node and additional join nodes, while preserving fragment alignment.</p>
     *
     * @param sqlOperation the statement operation.
     * @param elements     the resolved elements to post-process.
     * @param queryTables  the tables the statement holds.
     * @param aliasMapper  alias mapper used for alias derivation and lookups.
     * @param tableMapper  table mapper used for primary key and foreign key mapping availability.
     * @return the list of elements, which {@link #resolveColumns(List, QueryTables)} completes.
     * @throws SqlTemplateException if post-processing fails.
     */
    private List<Element> postProcessElements(
            SqlOperation sqlOperation,
            List<Element> elements,
            QueryTables queryTables,
            AliasMapper aliasMapper,
            TableMapper tableMapper
    ) throws SqlTemplateException {
        var mutableElements = new ArrayList<>(elements);
        if (postProcessWrittenTable(mutableElements, aliasMapper, tableMapper)) {
            return mutableElements;
        }
        switch (sqlOperation) {
            case SELECT -> postProcessSelect(mutableElements, queryTables, aliasMapper, tableMapper);
            case UPDATE -> postProcessUpdate(mutableElements, queryTables, aliasMapper, tableMapper);
            case DELETE -> postProcessDelete(mutableElements, queryTables, aliasMapper, tableMapper);
            default -> postProcessUndefined(mutableElements, queryTables, aliasMapper, tableMapper);
        }
        return mutableElements;
    }

    /**
     * Resolves each {@link Columns} and {@link Cursor} element to the metamodels its columns are read from, and returns
     * the keys that every other element names from the grouping on.
     *
     * <p>A path naming the key of a table reached through a foreign key normally collapses to the foreign key field,
     * so it resolves to the foreign key column on the referencing table and no join is needed. The two columns hold
     * the same value, guaranteed by the constraint, so which is named is only ever a question of the statement the
     * database accepts.</p>
     *
     * <p>Grouping is where it becomes one. Functional dependency is resolved syntactically and per table, so a
     * statement has to group by the same column it selects: grouping the referencing table's foreign key column while
     * selecting the referenced table's key leaves that key ungrouped, and grouping the referenced key while selecting
     * the foreign key column leaves that column ungrouped. Either way a strict dialect rejects it. So a grouped path
     * stays uncollapsed exactly when the select list carries the referenced table.</p>
     *
     * <p>What is computed for a group names the same column: the ordering, the cursor of a scroll and a condition of
     * HAVING. The ordering of a distinct select names the column of the select list, as it can name no other. The lists
     * of an ordering and the cursor hold their paths, which are resolved here. A path in a condition, a template or a
     * subquery is resolved when it is compiled, by the keys this method returns. They apply by the order of the clauses
     * in SQL: all that follows the GROUP BY list is computed for a group, and in a distinct select without a grouping,
     * all that follows FROM and WHERE is its ordering.</p>
     *
     * <p>This runs over the whole element list, where the select list is known and fixed, rather than while an
     * individual element renders: the choice is a property of the statement, and asking for it during rendering
     * would mean reading state that rendering itself mutates.</p>
     */
    private static GroupedKeys resolveColumns(List<Element> mutableElements,
                                              QueryTables queryTables) throws SqlTemplateException {
        // A select list can hold more than one record, and each of them selects the key of its table.
        var selected = new ArrayList<Class<? extends Data>>();
        for (var element : mutableElements) {
            if (element instanceof Select select) {
                selected.add(select.table());
            }
        }
        int lastGrouping = -1;
        int lastRows = -1;
        boolean distinct = false;
        var grouped = new ArrayList<Metamodel<?, ?>>();
        var keys = new HashMap<GroupedKeys.Path, Metamodel<?, ?>>();
        for (int i = 0; i < mutableElements.size(); i++) {
            if (mutableElements.get(i) instanceof Columns columns && columns.clause() == GROUP_BY) {
                var resolved = new ArrayList<Metamodel<?, ?>>();
                for (var field : columns.fields()) {
                    var collapsed = collapse(field);
                    var key = selectedKey(collapsed, selected);
                    if (key != null) {
                        keys.put(GroupedKeys.Path.of(collapsed), key);
                    }
                    resolved.add(key == null ? collapsed : key);
                }
                mutableElements.set(i, new Columns(resolved, columns.scope(), GROUP_BY));
                lastGrouping = i;
                grouped.addAll(resolved);
            } else if (decidesRows(mutableElements.get(i))) {
                lastRows = i;
            } else if (mutableElements.get(i) instanceof Distinct) {
                distinct = true;
            }
        }
        // What follows the grouping is computed for a group: a condition of HAVING and the ordering. Without a
        // grouping, what follows the clauses that decide the rows is the ordering.
        int from = (lastGrouping >= 0 ? lastGrouping : lastRows) + 1;
        if (distinct) {
            addDistinctKeys(mutableElements.subList(from, mutableElements.size()), selected, queryTables, keys);
        }
        var groupedKeys = keys.isEmpty() ? GroupedKeys.NONE : new GroupedKeys(keys, from);
        for (int i = 0; i < mutableElements.size(); i++) {
            switch (mutableElements.get(i)) {
                case Columns columns when columns.clause() != GROUP_BY -> mutableElements.set(i,
                        new Columns(resolve(columns.fields(), groupedKeys), columns.scope(), columns.clause()));
                case Cursor cursor -> mutableElements.set(i,
                        new Cursor(resolve(cursor.fields(), groupedKeys), cursor.expressions()));
                default -> { }
            }
        }
        if (lastGrouping >= 0) {
            completeGrouping(mutableElements, lastGrouping, grouped, selected, queryTables);
        }
        return groupedKeys;
    }

    /**
     * Returns whether the element is part of the clauses that decide the rows of a statement: FROM with its joins, and
     * WHERE.
     */
    private static boolean decidesRows(Element element) {
        return element instanceof From || element instanceof Wrapped || element instanceof Where;
    }

    /**
     * Adds the keys of the table occurrences the grouping determines but does not name.
     *
     * <p>A grouping states what one row stands for. Expressing that in SQL takes more columns than the caller wrote,
     * because functional dependency is resolved syntactically and per table: grouping an owner's key determines that
     * owner's city, since a foreign key is to-one, but no engine carries the dependency across the join. So every
     * occurrence the select list carries below a grouped one contributes its key too.</p>
     *
     * <p>Adding these cannot change what the statement returns. Each is reached from a grouped occurrence by to-one
     * edges alone, so it holds one value per group and splits nothing; it is the same grouping, spelled so an engine
     * accepts it.</p>
     */
    private static void completeGrouping(List<Element> mutableElements,
                                         int lastGrouping,
                                         List<Metamodel<?, ?>> grouped,
                                         List<Class<? extends Data>> selected,
                                         QueryTables queryTables) throws SqlTemplateException {
        var groupedPaths = new HashSet<String>();
        for (var field : grouped) {
            // Only an identity grouping determines anything: grouping a value says nothing about other tables.
            String identity = field instanceof SqlFunction.Call<?, ?> ? null : MetamodelFactory.identityPath(field);
            if (identity != null) {
                groupedPaths.add(identity);
            }
        }
        if (groupedPaths.isEmpty()) {
            return;
        }
        var root = grouped.getFirst().root();
        var completion = new ArrayList<Metamodel<?, ?>>();
        for (var type : selected) {
            completeGrouping(root, type, groupedPaths, completion, queryTables);
        }
        if (!completion.isEmpty()) {
            var columns = (Columns) mutableElements.get(lastGrouping);
            var fields = new ArrayList<>(columns.fields());
            fields.addAll(completion);
            mutableElements.set(lastGrouping, new Columns(fields, columns.scope(), columns.clause()));
        }
    }

    /**
     * Adds the keys of the occurrences that one selected record carries and the grouping determines without naming
     * them.
     *
     * @param root the table the grouping starts from.
     * @param selected the selected record.
     * @param groupedPaths the paths of the occurrences the grouping names, to which the added ones are added.
     * @param completion the keys to add to the grouping.
     * @throws SqlTemplateException if the record carries a table that the grouping neither names nor determines.
     */
    private static void completeGrouping(Class<? extends Data> root,
                                         Class<? extends Data> selected,
                                         Set<String> groupedPaths,
                                         List<Metamodel<?, ?>> completion,
                                         QueryTables queryTables) throws SqlTemplateException {
        var prefix = selectedPathOf(root, selected, queryTables);
        if (prefix == null) {
            return;
        }
        for (var occurrence : selectedOccurrences(selected).entrySet()) {
            String path = prefix.isEmpty() || occurrence.getKey().isEmpty()
                    ? prefix + occurrence.getKey()
                    : prefix + "." + occurrence.getKey();
            if (isDetermined(path, groupedPaths)) {
                if (!namesOccurrence(path, groupedPaths)) {
                    var key = keyOf(root, path);
                    if (key != null) {
                        completion.add(key);
                        groupedPaths.add(path);
                    }
                }
            } else if (!namesOccurrence(path, groupedPaths)
                    && findPkField(occurrence.getValue()).isPresent()) {
                // The select list carries this table and the grouping neither names it nor determines it, so the
                // statement asks for columns that hold many values per group. Reported here rather than left to the
                // database: the permissive products return an arbitrary row instead of refusing, and the model says
                // enough to know the query has no answer whichever product runs it.
                throw new SqlTemplateException(
                        ("Grouping does not determine %s, whose columns the select list carries. Group by %s as well, "
                                + "or select fewer columns. Grouped: %s.")
                                .formatted(occurrence.getValue().getSimpleName(),
                                        describePath(root, path),
                                        describeGrouped(root, groupedPaths)));
            }
        }
    }

    /** Renders a path the way a caller writes it, so the message names something they can paste back. */
    private static String describePath(Class<? extends Data> root, String path) {
        // A nested type's metamodel is nested in its enclosing type's: Clinic_.Pet_ for Clinic.Pet.
        String name = root.getName();
        String metamodel = name.substring(name.lastIndexOf('.') + 1).replace("$", "_.") + "_";
        return path.isEmpty()
                ? metamodel + "." + findPkField(root).map(RecordField::name).orElse("id")
                : metamodel + "." + path;
    }

    /** Renders the grouped identities, so the message states what the grouping does determine. */
    private static String describeGrouped(Class<? extends Data> root, Set<String> groupedPaths) {
        return groupedPaths.stream()
                .sorted()
                .map(path -> describePath(root, path))
                .collect(java.util.stream.Collectors.joining(", "));
    }

    /** Returns whether a grouped occurrence determines the occurrence at the given path. */
    private static boolean isDetermined(String path, Set<String> groupedPaths) {
        for (String grouped : groupedPaths) {
            if (path.equals(grouped) || (grouped.isEmpty() && !path.isEmpty()) || path.startsWith(grouped + ".")) {
                return true;
            }
        }
        return false;
    }

    /** Returns whether the grouping already names the occurrence at the given path. */
    private static boolean namesOccurrence(String path, Set<String> groupedPaths) {
        return groupedPaths.contains(path);
    }

    /** Returns the path of the selected table within the query root's selected graph, or {@code null} if ambiguous. */
    private static @Nullable String selectedPathOf(Class<? extends Data> root,
                                                   Class<? extends Data> selected,
                                                   QueryTables queryTables) throws SqlTemplateException {
        if (root == selected) {
            return "";
        }
        var held = queryTables.heldType(selected);
        String found = null;
        for (var occurrence : selectedOccurrences(root).entrySet()) {
            if (occurrence.getValue() == held) {
                if (found != null) {
                    return null;    // The table occurs more than once; the grouping has to name the occurrences.
                }
                found = occurrence.getKey();
            }
        }
        return found;
    }

    /** Returns the metamodel naming the key of the occurrence at the given path. */
    private static @Nullable Metamodel<?, ?> keyOf(Class<? extends Data> root, String path) {
        if (path.isEmpty()) {
            return null;    // The root's own key is named by the caller; nothing to complete.
        }
        return MetamodelFactory.referencedKey(MetamodelFactory.of(root, path));
    }

    /**
     * Adds the keys that a distinct select list names in place of a foreign key column. That is the key of the selected
     * table itself: a table the selected one refers to is selected with the foreign key column of the selected one.
     *
     * @param ordering the elements of the ordering, which name the paths.
     */
    private static void addDistinctKeys(List<Element> ordering, List<Class<? extends Data>> selected,
                                        QueryTables queryTables,
                                        Map<GroupedKeys.Path, Metamodel<?, ?>> keys) throws SqlTemplateException {
        for (var element : ordering) {
            var fields = switch (element) {
                case Columns columns -> columns.fields();
                case Column column -> List.<Metamodel<?, ?>>of(column.field());
                default -> List.<Metamodel<?, ?>>of();
            };
            for (var field : fields) {
                var collapsed = collapse(field);
                var key = selectedKey(collapsed, selected);
                if (key != null && isSelectedAt(collapsed, selected, queryTables)) {
                    keys.put(GroupedKeys.Path.of(collapsed), key);
                }
            }
        }
    }

    /**
     * Returns whether the query reads a selected table at the foreign key the given path names. A type has one place
     * in a query, which is at a foreign key held as a record or, where there is none, at a reference.
     */
    private static boolean isSelectedAt(Metamodel<?, ?> collapsed, List<Class<? extends Data>> selected,
                                        QueryTables queryTables) throws SqlTemplateException {
        if (!queryTables.selectedPathsTo(collapsed.root()).contains("")) {
            return false;
        }
        var place = Set.of(collapsed.fieldPath());
        for (var type : selected) {
            if (queryTables.selectedPathsTo(queryTables.heldType(type)).equals(place)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Resolves the fields that an ordering or a cursor names. A function call is applied to the column that the field
     * inside it resolves to.
     */
    private static List<Metamodel<?, ?>> resolve(List<Metamodel<?, ?>> fields, GroupedKeys groupedKeys) {
        var resolved = new ArrayList<Metamodel<?, ?>>();
        for (var field : fields) {
            resolved.add(FunctionCalls.map(field, column -> groupedKeys.resolve(MetamodelFactory.canonical(column))));
        }
        return resolved;
    }

    /**
     * Returns the metamodel the given field's columns are read from, where the key of a table reached through a
     * foreign key is the foreign key field.
     */
    private static Metamodel<?, ?> collapse(Metamodel<?, ?> field) throws SqlTemplateException {
        return field instanceof SqlFunction.Call<?, ?>
                ? FunctionCalls.map(field, MetamodelFactory::canonical)
                : MetamodelFactory.canonical(field);
    }

    /**
     * Returns the key of the table the given field refers to, or {@code null} when the field is no foreign key or the
     * select list does not carry that table.
     */
    private static @Nullable Metamodel<?, ?> selectedKey(Metamodel<?, ?> collapsed,
                                                         List<Class<? extends Data>> selected)
            throws SqlTemplateException {
        if (selected.isEmpty() || collapsed instanceof SqlFunction.Call<?, ?>) {
            // A function call groups by the value it computes, never by an identity.
            return null;
        }
        // Asked of the relationship, not of how the path was written: groupBy(Pet_.owner) and
        // groupBy(Pet_.owner.id) name the same thing and have to resolve to the same column.
        var referencedKey = MetamodelFactory.referencedKey(collapsed);
        if (referencedKey != null) {
            for (var type : selected) {
                if (isTypeSelected(type, referencedKey.tableType())) {
                    return referencedKey;
                }
            }
        }
        return null;
    }

    /**
     * Updates the element list to include table aliases and optional joins for SELECT statements.
     *
     * <p>If a FROM clause is present and references a table, this method ensures an alias exists for the root table and,
     * when auto-join is enabled, injects joins derived from the record type graph. If no FROM is present, only explicit
     * table aliases are registered.</p>
     *
     * @param mutableElements the mutable element list.
     * @param aliasMapper     alias mapper used for alias registration and generation.
     * @param tableMapper     table mapper used for mapping primary keys and foreign keys.
     * @throws SqlTemplateException if processing fails.
     */
    private void postProcessSelect(
            List<Element> mutableElements,
            QueryTables queryTables,
            AliasMapper aliasMapper,
            TableMapper tableMapper
    ) throws SqlTemplateException {
        final From from = mutableElements.stream()
                .filter(From.class::isInstance)
                .map(From.class::cast)
                .findAny()
                .orElse(null);
        final From effectiveFrom;
        if (from != null && from.source() instanceof TableSource(var table)) {
            validateDataType(table);
            var joinedParent = findJoinedSealedParent(table);
            if (joinedParent.isPresent()) {
                throw new SqlTemplateException("Cannot select from %1$s: its rows span the tables of the joined inheritance hierarchy %2$s, and a subtype reads its base table's columns only through the sealed type. Select %2$s and dispatch on %1$s."
                        .formatted(table.getSimpleName(), joinedParent.get().getSimpleName()));
            }
            applySubtypeDiscriminator(rowType(table, mutableElements, queryTables), mutableElements);
            String path = "";
            String alias;
            if (from.alias().isEmpty()) {
                alias = aliasMapper.generateAlias(table, path, template.dialect());
            } else {
                alias = from.alias();
                aliasMapper.setAlias(table, alias, path);
            }
            effectiveFrom = new From(sourceOf(table), alias, from.autoJoin());
            mutableElements.replaceAll(element -> element instanceof From ? effectiveFrom : element);
            addJoins(table, mutableElements, effectiveFrom, queryTables, aliasMapper, tableMapper);
        } else {
            addTableAliases(mutableElements, aliasMapper);
            // The statement has no table of its own and no joins, so nothing carries the discriminator of a subtype.
            for (var element : mutableElements) {
                var selected = selectedType(element);
                var held = selected == null ? null : queryTables.heldType(selected);
                if (held != null && isSingleTableSubtype(held)) {
                    throw discriminatorRequired(held);
                }
            }
        }
    }

    /**
     * Returns the type an element selects, or the type whose rows it counts or tests, and {@code null} for any other
     * element.
     */
    private static @Nullable Class<? extends Data> selectedType(Element element) {
        return switch (element) {
            case Select(var type, var ignore) -> type;
            case SelectedRows(var select, var ignore) -> select.table();
            default -> null;
        };
    }

    /** Returns what the rows of a type are read from: the query of a projection, and the table of any other type. */
    private static Source sourceOf(Class<? extends Data> type) {
        return findProjectionQuery(type)
                .<Source>map(query -> new TemplateSource(TemplateString.of(query.value()), type))
                .orElseGet(() -> new TableSource(type));
    }

    /**
     * Returns the type of the rows a query reads from its own table: the type of the table, or the subtype the query
     * selects from the table of a single-table hierarchy.
     *
     * @param table the query's own table.
     * @param elements the elements of the query.
     * @param queryTables the tables the query holds.
     * @throws SqlTemplateException if the query selects two subtypes, of which a row is one at most.
     */
    private static Class<? extends Data> rowType(Class<? extends Data> table,
                                                 List<Element> elements,
                                                 QueryTables queryTables) throws SqlTemplateException {
        Class<? extends Data> rowType = table;
        for (var element : elements) {
            var selected = selectedType(element);
            if (selected == null || selected == rowType || !queryTables.ownTableHolds(selected)) {
                continue;
            }
            if (rowType != table) {
                throw selectsBoth(rowType, selected, table);
            }
            rowType = selected;
        }
        return rowType;
    }

    /**
     * Returns the refusal of a statement that selects two subtypes from one occurrence of the table their hierarchy
     * shares.
     */
    private static SqlTemplateException selectsBoth(Class<? extends Data> first,
                                                    Class<? extends Data> second,
                                                    Class<? extends Data> hierarchy) {
        return new SqlTemplateException("Cannot select both %1$s and %2$s: a row of %3$s is one of them. Select %3$s and dispatch on the subtype."
                .formatted(first.getSimpleName(), second.getSimpleName(), hierarchy.getSimpleName()));
    }

    /**
     * Returns the refusal of a statement that selects a subtype of a single-table hierarchy from a table it names as
     * text. Only the WHERE clause of a statement on the hierarchy and the ON clause of a join element carry the
     * discriminator, without which the statement would read the rows of every subtype.
     */
    private static SqlTemplateException discriminatorRequired(Class<? extends Data> subtype) {
        return new SqlTemplateException("A statement that selects %1$s, a subtype of the single-table hierarchy %2$s, selects its rows by the discriminator, which the WHERE clause of a statement on %2$s or the ON clause of a join carries. Query %1$s through the query builder or its repository, or select it from %2$s with a from element and pass the condition as a where element."
                .formatted(subtype.getSimpleName(), findSingleTableSealedParent(subtype).orElseThrow().getSimpleName()));
    }

    /**
     * Marks the condition of a statement on a subtype of a single-table hierarchy with the discriminator, which
     * selects the subtype's rows among the other subtypes' in the shared table. A statement with neither a condition
     * nor an element in its place has nowhere to carry it and is refused: the query builder and the repositories
     * always supply one.
     *
     * @param rowType the type of the rows the statement reads or writes.
     * @param mutableElements the mutable element list, whose first WHERE element receives the discriminator.
     * @throws SqlTemplateException if the type is a single-table subtype and the statement has no WHERE element.
     */
    private static void applySubtypeDiscriminator(Class<? extends Data> rowType, List<Element> mutableElements)
            throws SqlTemplateException {
        var parent = findSingleTableSealedParent(rowType);
        if (parent.isEmpty()) {
            return;
        }
        for (ListIterator<Element> it = mutableElements.listIterator(); it.hasNext(); ) {
            Element condition = switch (it.next()) {
                case Where where -> where.withDiscriminator(rowType);
                case SubtypeRows ignore -> new SubtypeRows(rowType);
                default -> null;
            };
            if (condition != null) {
                it.set(condition);
                return;
            }
        }
        throw new SqlTemplateException("A statement on %1$s, a subtype of the single-table hierarchy %2$s, selects its rows by the discriminator, which its WHERE clause carries. Query %1$s through the query builder or its repository, or pass the condition as a where element."
                .formatted(rowType.getSimpleName(), parent.get().getSimpleName()));
    }

    /**
     * Refuses a statement whose WHERE clause can be true without the condition that carries the discriminator, as with
     * an OR beside it: the statement would read or write the rows of another subtype.
     */
    private void requireSubtypeRows(List<String> fragments, List<Element> elements) throws SqlTemplateException {
        for (int i = 0; i < elements.size(); i++) {
            if (!(elements.get(i) instanceof Where where) || where.subtype() == null) {
                continue;
            }
            boolean whole = endsWithKeyword(fragments.get(i).stripTrailing(), "WHERE")
                    && fragments.get(i + 1).isBlank() && i == elements.size() - 1;
            if (!whole && !isRequiredCondition(fragments, i, template.dialect())) {
                throw new SqlTemplateException("The WHERE clause of a statement on %1$s, a subtype of the single-table hierarchy %2$s, can be true without its where element, which selects the rows of %1$s by the discriminator. Write the whole condition in the where element, or join it to the rest by AND."
                        .formatted(where.subtype().getSimpleName(), findSingleTableSealedParent(where.subtype()).orElseThrow().getSimpleName()));
            }
            return;
        }
    }

    /**
     * Collects custom joins, optionally adds auto-joins derived from record types, and injects joins into the element list.
     *
     * <p>Custom joins are removed from their original positions and injected after the FROM element so join ordering can
     * be normalized. Custom joins that reference tables are converted to explicit table joins with assigned aliases and
     * registered mapping information.</p>
     *
     * @param fromTable       the root FROM table.
     * @param mutableElements the mutable element list.
     * @param from            the effective FROM element.
     * @param aliasMapper     alias mapper used for alias registration and generation.
     * @param tableMapper     table mapper used for mapping primary keys and foreign keys.
     * @throws SqlTemplateException if processing fails.
     */
    private void addJoins(
            Class<? extends Data> fromTable,
            List<Element> mutableElements,
            From from,
            QueryTables queryTables,
            AliasMapper aliasMapper,
            TableMapper tableMapper
    ) throws SqlTemplateException {
        List<Join> customJoins = new ArrayList<>();
        for (ListIterator<Element> it = mutableElements.listIterator(); it.hasNext(); ) {
            Element element = it.next();
            if (element instanceof Table(var table, var alias)) {
                aliasMapper.setAlias(table, alias, null);
            } else if (element instanceof Join j) {
                String path = "";
                if (j.source() instanceof TableSource ts) {
                    String alias;
                    if (j.sourceAlias().isEmpty()) {
                        alias = aliasMapper.generateAlias(ts.table(), null, template.dialect());
                    } else {
                        alias = j.sourceAlias();
                        aliasMapper.setAlias(ts.table(), j.sourceAlias(), null);
                    }
                    aliasMapper.addJoinAlias(ts.table(), alias);
                    customJoins.add(new Join(sourceOf(ts.table()), alias, j.target(), j.type()));
                    tableMapper.mapPrimaryKey(
                            fromTable,
                            ts.table(),
                            alias,
                            findPkField(ts.table()).orElseThrow(
                                    () -> new SqlTemplateException("No primary key found for table %s.".formatted(ts.table().getSimpleName()))
                            ),
                            ts.table(),
                            path
                    );
                    mapForeignKeys(tableMapper, alias, ts.table(), ts.table(), path);
                } else {
                    customJoins.add(j);
                }
                it.set(new Wrapped(List.of()));
            }
        }
        List<Join> joins = new ArrayList<>();
        ReferencedPaths referenced = collectReferencedTablePaths(fromTable, mutableElements, customJoins, queryTables);
        var joinedPaths = collectJoinedPaths(fromTable, mutableElements, customJoins, queryTables, from.autoJoin());
        // Always ensure joins exist for referenced metamodel paths (in SELECT, WHERE, ORDER BY, ...). With auto-join the
        // whole hydrated entity graph is joined eagerly; without it only the referenced foreign keys are joined on
        // demand, so a selected or filtered column beyond the root's own columns (in particular beyond a reference)
        // still resolves. Unreferenced auto-joins are pruned by JoinProcessor.
        addAutoJoins(fromTable, fromTable, customJoins, aliasMapper, tableMapper, joins,
                referenced.withJoined(redirectedPaths(joinedPaths)), !from.autoJoin());
        addJoinedPathJoins(fromTable, joinedPaths, aliasMapper, tableMapper, joins);
        boolean leading = true;
        for (var element : mutableElements) {
            var selected = selectedType(element);
            if (selected != null) {
                requireSelectedRows(fromTable, selected, element instanceof SelectedRows rows ? rows.leading() : leading,
                        joins, queryTables, aliasMapper);
                leading = false;
            }
        }
        var joinNodes = orderJoins(joins).stream().map(it -> new ElementNode(it, it.autoJoin())).toList();
        boolean placed = mutableElements.stream().anyMatch(JoinedTables.class::isInstance);
        mutableElements.replaceAll(element -> switch (element) {
            case From ignore when !placed && !joinNodes.isEmpty() ->
                    new Wrapped(Stream.concat(Stream.of(new ElementNode(from, false)), joinNodes.stream()).toList());
            // The element keeps its place before the joins, as it is bound there.
            case JoinedTables tables when !joinNodes.isEmpty() ->
                    new Wrapped(Stream.concat(Stream.of(new ElementNode(tables, false)), joinNodes.stream()).toList());
            default -> element;
        });
    }

    /**
     * Makes the query return the rows of a selected type. The query has to hold the type, the source of a projection, or
     * the hierarchy of a subtype. The rows come from one occurrence of the table, the one a select reads the columns of
     * the type from.
     *
     * <p>The first record a query selects is there in each row of its result, so no join returns a row without it: the
     * join of its occurrence is an inner join, unless it is a right join, which has a row of the table in each of its
     * own, and a right join of another occurrence is an inner join too. The records after the first can be absent, so
     * their joins keep their type.</p>
     *
     * <p>The join of a table that a single-table hierarchy shares matches the rows of the selected subtype, whether it
     * names the subtype, the hierarchy, or is derived from a foreign key. A join of two subtypes at once matches no row,
     * and is refused. A table the statement names as text has no join to carry the discriminator of a subtype, so the
     * subtype is not selected from it.</p>
     *
     * @param fromTable the root FROM table.
     * @param selected the selected type.
     * @param leading whether the type is the first one the query selects.
     * @param joins the joins of the statement, in which the join the rows are read from is replaced.
     * @param queryTables the tables the statement holds.
     * @param aliasMapper the alias mapper, in which the tables of the joins are registered.
     * @throws SqlTemplateException if the query does not hold the selected type, holds it more than once, or cannot
     *                              select its rows among those of the table it shares.
     */
    private static void requireSelectedRows(Class<? extends Data> fromTable,
                                            Class<? extends Data> selected,
                                            boolean leading,
                                            List<Join> joins,
                                            QueryTables queryTables,
                                            AliasMapper aliasMapper) throws SqlTemplateException {
        var held = queryTables.heldType(selected);
        if (held == fromTable || queryTables.ownTableHolds(held)) {
            return;
        }
        var subtype = isSingleTableSubtype(held) ? held : null;
        var hierarchy = subtype == null ? null : queryTables.hierarchyOf(subtype);
        var table = hierarchy == null ? held : hierarchy;
        if (!aliasMapper.isRegistered(table) || queryTables.isRootSource(table)) {
            throw notInQuery(selected, held, fromTable);
        }
        var alias = aliasMapper.withoutUse(() -> findSelectedAlias(table, aliasMapper)).orElse("");
        boolean joined = false;
        for (var it = joins.listIterator(); it.hasNext(); ) {
            var join = it.next();
            if (join.source().type() != table) {
                continue;
            }
            if (!join.sourceAlias().equals(alias)) {
                if (leading && join.type() == DefaultJoinType.RIGHT) {
                    it.set(join.selecting(DefaultJoinType.INNER, join.subtype()));
                }
                continue;
            }
            joined = true;
            if (!join.autoJoin() && findJoinedSealedParent(table).isPresent()) {
                throw new SqlTemplateException("Cannot select %1$s from a join of %1$s: its rows span the tables of the joined inheritance hierarchy %2$s, and the join reads one of them. Join %2$s instead."
                        .formatted(table.getSimpleName(), findJoinedSealedParent(table).get().getSimpleName()));
            }
            if (subtype != null && join.subtype() != null && join.subtype() != subtype) {
                throw selectsBoth(join.subtype(), subtype, table);
            }
            boolean optional = leading && join.type().isOuter() && join.type() != DefaultJoinType.RIGHT;
            if (optional || (subtype != null && join.subtype() == null)) {
                it.set(join.selecting(optional ? DefaultJoinType.INNER : join.type(), subtype));
                // The join decides which rows there are, so it is in use whether or not a column is read from it.
                findSelectedAlias(table, aliasMapper);
            }
        }
        if (subtype != null && !joined) {
            throw discriminatorRequired(subtype);
        }
    }

    /**
     * Returns the refusal to select a type the query does not hold. It names the ways to select the type that apply to
     * it: an entity and a type that names its table or query are not projections that miss their entity.
     *
     * @param selected the selected type.
     * @param held the type the query would hold for it: the source of a projection, or the type itself.
     * @param fromTable the root FROM table.
     */
    private static SqlTemplateException notInQuery(Class<? extends Data> selected,
                                                   Class<? extends Data> held,
                                                   Class<? extends Data> fromTable) {
        if (held != selected) {
            return new SqlTemplateException("Cannot select %1$s: it is a projection of %2$s, and %2$s is not part of this query rooted at %3$s. Join %2$s or select a projection of %3$s."
                    .formatted(selected.getSimpleName(), held.getSimpleName(), fromTable.getSimpleName()));
        }
        boolean namesRows = Entity.class.isAssignableFrom(selected) || selected.isAnnotationPresent(DbTable.class)
                || findProjectionQuery(selected).isPresent();
        return new SqlTemplateException("Cannot select %1$s: %1$s is not part of this query rooted at %2$s. Join %1$s or select a type the query holds.%3$s A class that is no table of the query is filled by position from a select list of its own: select(%1$s, template) or selectFrom(%2$s, %1$s, template)."
                .formatted(selected.getSimpleName(), fromTable.getSimpleName(),
                        namesRows ? "" : " A projection of an entity names that entity with @ProjectionOf."));
    }

    /**
     * Returns the alias of the occurrence the rows of a selected table are read from: the occurrence a select reads its
     * columns from, or the extension table of a subtype in a joined hierarchy, which holds a row for each row of the
     * subtype.
     *
     * @param table the table the rows are read from.
     * @param aliasMapper the alias mapper, in which the table is registered.
     * @throws SqlTemplateException if the query holds the table more than once.
     */
    private static Optional<String> findSelectedAlias(Class<? extends Data> table, AliasMapper aliasMapper)
            throws SqlTemplateException {
        return findJoinedSealedParent(table).isPresent()
                ? aliasMapper.findAlias(table, null, INNER)
                : aliasMapper.findAlias(table, table, "");
    }

    /**
     * The demand the query puts on an explicitly joined table: the paths from the joined table the query names,
     * whether the query selects the joined table as a record, and the foreign key the join equates to the query's
     * own table, when it does, so the paths through that key name the occurrence the query's own paths reach.
     *
     * @param join the explicit join.
     * @param table the joined table.
     * @param paths the paths from the joined table the query names.
     * @param hydrated whether the query selects the joined table as a record, which joins its eager foreign keys.
     * @param reused the foreign key of the joined table the join equates to the query's own table, or {@code null}
     *               when the join matches the tables otherwise.
     */
    private record JoinedPaths(Join join,
                               Class<? extends Data> table,
                               Set<String> paths,
                               boolean hydrated,
                               @Nullable RecordField reused) {}

    /**
     * Collects the demand the query puts on each explicitly joined table: see {@link JoinedPaths}. A foreign key the
     * join equates to the query's own table is reused when the root's graph is derived in full, which registers the
     * occurrences the paths through the key name.
     *
     * @param fromTable the root FROM table.
     * @param elements the statement elements, whose metamodels rooted at a joined table name the paths.
     * @param customJoins the explicit joins, with their aliases assigned.
     * @param queryTables the tables the statement holds.
     * @param autoJoin whether the root's foreign key graph is derived in full.
     * @return the demand per explicitly joined table the query names a path from or selects.
     * @throws SqlTemplateException if the keys of a join cannot be resolved.
     */
    private List<JoinedPaths> collectJoinedPaths(
            Class<? extends Data> fromTable,
            List<Element> elements,
            List<Join> customJoins,
            QueryTables queryTables,
            boolean autoJoin
    ) throws SqlTemplateException {
        var joinedPaths = new ArrayList<JoinedPaths>();
        for (Join join : customJoins) {
            var table = join.source().type();
            if (table == null) {
                continue;
            }
            Set<String> paths = new HashSet<>();
            Set<Class<? extends Data>> hydratedTables = new HashSet<>();
            for (Element element : elements) {
                collectReferencedTablePaths(table, element, paths, new HashSet<>(), hydratedTables, new HashSet<>());
            }
            boolean hydrated = hydratedTables.contains(table);
            for (var selected : hydratedTables) {
                if (selected != table && table != fromTable
                        && (queryTables.heldType(selected) == table || queryTables.hierarchyOf(selected) == table)) {
                    ProjectionPaths.addTablePaths(getRecordType(selected), "", paths);
                }
            }
            // The columns of a joined hierarchy are spread over its extension tables, so a column of its own needs a join.
            if (paths.isEmpty() && !hydrated && !isJoinedEntity(table)) {
                continue;
            }
            joinedPaths.add(new JoinedPaths(join, table, paths, hydrated, autoJoin ? reusedKey(table, fromTable, join) : null));
        }
        return joinedPaths;
    }

    /**
     * Returns the foreign key of the joined table the join equates to the query's own table: the key the join names,
     * or the one key of the joined table referencing the query's own table when the join resolves its keys from the
     * types and the query's own table holds no key referencing the joined table, which the join would match first.
     * Only a key the joined table declares itself is returned: a key of an inline record is reached by a longer path.
     *
     * @param table the joined table.
     * @param fromTable the root FROM table.
     * @param join the explicit join.
     * @return the key, or {@code null} when the join matches the tables otherwise.
     * @throws SqlTemplateException if the keys of the join cannot be resolved.
     */
    private static @Nullable RecordField reusedKey(Class<? extends Data> table,
                                                   Class<? extends Data> fromTable,
                                                   Join join) throws SqlTemplateException {
        if (!(join.target() instanceof TableTarget target)
                || target.table() != fromTable || target.targetKey() != null) {
            return null;
        }
        RecordField key = target.sourceKey();
        if (key == null) {
            if (!findRecordFields(getFkFields(fromTable).toList(), table).isEmpty()) {
                return null;
            }
            var keys = findRecordFields(getFkFields(table).toList(), fromTable);
            if (keys.size() != 1) {
                return null;
            }
            key = keys.getFirst();
        }
        var declaredKey = key;
        boolean declared = isSealedEntity(table)
                ? getSealedFields(table).stream().anyMatch(it -> it.field().equals(declaredKey))
                : getRecordType(table).fields().contains(key);
        return declared ? key : null;
    }

    /**
     * Returns the paths from the query's own table the paths through a reused key name, so the root's derivation
     * registers the occurrences they reach, beyond a reference included.
     */
    private static Set<String> redirectedPaths(List<JoinedPaths> joinedPaths) {
        Set<String> paths = new HashSet<>();
        for (var joined : joinedPaths) {
            if (joined.reused() == null) {
                continue;
            }
            String prefix = joined.reused().name() + ".";
            for (String path : joined.paths()) {
                if (path.startsWith(prefix)) {
                    paths.add(path.substring(prefix.length()));
                }
            }
        }
        return paths;
    }

    /**
     * Derives the joins the paths from the explicitly joined tables need, so a path from a joined table resolves as
     * a path from the root does: the tables it reaches are joined on demand, after the join the path starts from.
     * A joined table the query selects as a record is hydrated as the root is, so its eager foreign keys are joined
     * with it. The joins derived from a left join are left joins, since the joined row may be absent. The derived
     * joins are registered with the join's alias as their origin, which keeps them apart from the occurrences the
     * root's own paths reach. A foreign key the join equates to the query's own table is not joined again: the paths
     * through it name the query's own table and the occurrences its paths reach.
     *
     * @param fromTable       the root FROM table, which the mappings are registered against.
     * @param joinedPaths     the demand per explicitly joined table.
     * @param aliasMapper     alias mapper used for alias registration and generation.
     * @param tableMapper     table mapper used for mapping foreign keys.
     * @param joins           output list that receives the derived joins, after the joins they start from.
     * @throws SqlTemplateException if derivation fails.
     */
    private void addJoinedPathJoins(
            Class<? extends Data> fromTable,
            List<JoinedPaths> joinedPaths,
            AliasMapper aliasMapper,
            TableMapper tableMapper,
            List<Join> joins
    ) throws SqlTemplateException {
        for (var joined : joinedPaths) {
            var join = joined.join();
            var table = joined.table();
            Set<String> reused = Set.of();
            var key = joined.reused();
            if (key != null) {
                var fromAlias = aliasMapper.findAlias(fromTable, "", INNER).orElse(null);
                if (fromAlias != null) {
                    aliasMapper.addRedirect(join.sourceAlias(), key.name(), fromTable, fromAlias);
                    tableMapper.mapForeignKey(table, fromTable, join.sourceAlias(), key, fromTable, "");
                    reused = Set.of(key.name());
                }
            }
            var context = new AutoJoinContext(fromTable, aliasMapper, tableMapper, joins,
                    new ReferencedPaths(joined.paths(), Set.of()), join.sourceAlias(), reused, null);
            if (isSealedEntity(table)) {
                // The query reads the extension tables of its own hierarchy, which another join of it leaves as they are.
                Map<Class<?>, String> extensionAliases = Map.of();
                if (isJoinedEntity(table) && table != fromTable) {
                    // The extension tables follow the hierarchy's own table, so a join that follows can use them.
                    var extensionJoins = new ArrayList<Join>();
                    extensionAliases = addJoinedExtensionJoins(table, join.sourceAlias(), aliasMapper, extensionJoins);
                    joins.addAll(joins.indexOf(join) + 1, extensionJoins);
                }
                deriveSealedAutoJoins(table, join.sourceAlias(), extensionAliases, join.type().isOuter(),
                        !joined.hydrated(), context);
            } else {
                deriveAutoJoins(getRecordType(table), table, List.of(), join.sourceAlias(), join.type().isOuter(),
                        !joined.hydrated(), context);
            }
        }
    }

    /**
     * Orders joins so that outer joins come last to improve portability across databases, without breaking
     * declaration-order dependencies: a join whose ON clause references an outer-joined table must stay behind
     * that outer join.
     *
     * <p>Auto-joins reference their parent table's alias, so a derived join depends on its parent join. Custom
     * joins can reference any table in the join graph through their ON clause, so they are conservatively treated
     * as depending on every join that precedes them. Joins within the same group keep their relative order.</p>
     *
     * @param joins the joins in declaration order.
     * @return the ordered joins.
     */
    private static List<Join> orderJoins(List<Join> joins) {
        List<Join> ordered = new ArrayList<>(joins.size());
        List<Join> deferred = new ArrayList<>(joins.size());
        Set<String> deferredAliases = new HashSet<>();
        for (var join : joins) {
            boolean defer = join.type().isOuter()
                    || (join.autoJoin()
                            ? join.targetAlias() != null && deferredAliases.contains(join.targetAlias())
                            : !deferred.isEmpty());
            if (defer) {
                deferred.add(join);
                deferredAliases.add(join.sourceAlias());
            } else {
                ordered.add(join);
            }
        }
        ordered.addAll(deferred);
        return ordered;
    }

    /**
     * Computes auto-joins for a FROM table and merges them with any custom joins.
     *
     * <p>Auto-joins are derived from {@link FK} fields of the record type graph. The resulting list is in declaration
     * order: derived joins first, custom joins last. Ordering for portability is applied afterwards by
     * {@link #orderJoins(List)}.</p>
     *
     * @param table        the FROM table.
     * @param rootTable    the root table for mapping purposes.
     * @param customJoins  user-defined joins collected from the template.
     * @param aliasMapper  alias mapper used for alias registration and generation.
     * @param tableMapper  table mapper used for mapping foreign keys.
     * @param joins        output list that receives joins.
     * @throws SqlTemplateException if auto-join derivation fails.
     */
    private void addAutoJoins(
            Class<? extends Data> table,
            Class<? extends Data> rootTable,
            List<Join> customJoins,
            AliasMapper aliasMapper,
            TableMapper tableMapper,
            List<Join> joins,
            ReferencedPaths referenced,
            boolean requireOnly
    ) throws SqlTemplateException {
        // When requireOnly is set, only referenced foreign keys are joined (the hydrated graph is not expanded), so
        // the recursion starts already beyond the eager region.
        var context = new AutoJoinContext(rootTable, aliasMapper, tableMapper, joins, referenced, null, Set.of(), null);
        if (!isSealedEntity(table)) {
            deriveAutoJoins(getRecordType(table), table, List.of(), null, false, requireOnly, context);
        } else {
            // A sealed entity has the fields of its subtypes. For JOINED inheritance, each extension table (permitted
            // subclass with its own table) is joined on the primary key first, so that the foreign keys of its fields
            // can start from it.
            Map<Class<?>, String> extensionAliases = Map.of();
            if (isJoinedEntity(table)) {
                String alias = aliasMapper.findAlias(table, "", INNER).orElseThrow(() -> new SqlTemplateException(
                        "No alias found for base table %s.".formatted(table.getSimpleName())));
                extensionAliases = addJoinedExtensionJoins(table, alias, aliasMapper, joins);
            }
            deriveSealedAutoJoins(table, null, extensionAliases, false, requireOnly, context);
        }
        joins.addAll(customJoins);
    }

    /**
     * Derives the joins of a sealed entity from the union of its subtypes' fields. A field every subtype declares
     * joins as the field declares it; a field only some subtypes declare holds NULL in the rows of the others, so its
     * join is an outer join. In a joined hierarchy such a field lives in the declaring subtype's extension table,
     * from which its join starts; without the extension join the field is not reachable and derives no join.
     *
     * @param sealedType the sealed entity, the FROM table or an explicitly joined one.
     * @param joinAlias the alias of the explicit join of the sealed entity, or {@code null} for the FROM table.
     * @param extensionAliases the aliases of the joined extension tables by subtype, empty when none were joined.
     * @param outerJoin whether the sealed entity's row may be absent, as it may after an outer join.
     * @param beyondRef whether joins are demand-driven.
     * @param context the arguments that stay fixed across the recursion.
     */
    private void deriveSealedAutoJoins(
            Class<? extends Data> sealedType,
            @Nullable String joinAlias,
            Map<Class<?>, String> extensionAliases,
            boolean outerJoin,
            boolean beyondRef,
            AutoJoinContext context
    ) throws SqlTemplateException {
        boolean joined = isJoinedEntity(sealedType);
        for (var sealedField : getSealedFields(sealedType)) {
            String fromAlias = joinAlias;
            Class<? extends Data> fromTable = sealedType;
            var fieldContext = context;
            if (joined && !sealedField.common() && !sealedField.field().isAnnotationPresent(PK.class)) {
                fromTable = sealedField.owner();
                fromAlias = extensionAliases.get(sealedField.owner());
                if (fromAlias == null) {
                    continue;
                }
                fieldContext = context.startingAt(sealedField.owner());
            }
            deriveAutoJoin(sealedField.field(), getRecordType(sealedField.owner()), fromTable, List.of(), fromAlias,
                    outerJoin || !sealedField.common(), beyondRef, fieldContext);
        }
    }

    /**
     * Adds LEFT JOIN elements for extension tables in a JOINED sealed entity hierarchy.
     *
     * <p>Each permitted subclass with its own {@code @DbTable} gets a LEFT JOIN on the shared primary key, so that
     * extension columns are available in the result set. For example, for a sealed Vehicle with JoinedCar and
     * JoinedTruck subtypes, this produces the joins below. A join is pruned when no column of its table is read.</p>
     *
     * <pre>
     * LEFT JOIN joined_car jc ON jc.id = jv.id
     * LEFT JOIN joined_truck jt ON jt.id = jv.id
     * </pre>
     *
     * @param sealedType  the sealed entity interface, the FROM table or an explicitly joined one.
     * @param baseAlias   the alias of the hierarchy's own table.
     * @param aliasMapper alias mapper used for alias generation and registration.
     * @param joins       output list that receives the extension table joins.
     * @return the alias of each extension table by subtype.
     * @throws SqlTemplateException if extension join generation fails.
     */
    @SuppressWarnings("unchecked")
    private Map<Class<?>, String> addJoinedExtensionJoins(
            Class<? extends Data> sealedType,
            String baseAlias,
            AliasMapper aliasMapper,
            List<Join> joins
    ) throws SqlTemplateException {
        Class<?>[] permitted = sealedType.getPermittedSubclasses();
        if (permitted == null || permitted.length == 0) {
            return Map.of();
        }
        Map<Class<?>, String> extensionAliases = new HashMap<>();
        // Get PK column name(s) from the sealed hierarchy.
        RecordField pkField = findPkField(sealedType).orElseThrow(
                () -> new SqlTemplateException(
                        "No PK field found for sealed entity %s.".formatted(sealedType.getSimpleName())));
        var pkColumnNames = getPrimaryKeys(pkField, template.foreignKeyResolver(), template.columnNameResolver());
        for (Class<?> subtype : permitted) {
            Class<? extends Data> extensionType = (Class<? extends Data>) subtype;
            String extensionAlias = aliasMapper.generateExtensionAlias(extensionType, sealedType, baseAlias, template.dialect());
            extensionAliases.put(subtype, extensionAlias);
            // Build ON clause: extensionAlias.pk = baseAlias.pk (supports compound PKs). The extension table's PK
            // doubles as the FK to the base table, so the FK side goes first, consistent with JoinProcessor.
            StringBuilder onClause = new StringBuilder();
            for (int i = 0; i < pkColumnNames.size(); i++) {
                if (i > 0) {
                    onClause.append(" AND ");
                }
                String pkCol = pkColumnNames.get(i).qualified(template.dialect());
                onClause.append(dialectTemplate.process("\0.\0 = \0.\0",
                        extensionAlias, pkCol, baseAlias, pkCol));
            }
            joins.add(new Join(
                    new TableSource(extensionType),
                    extensionAlias,
                    new TemplateTarget(TemplateString.of(onClause.toString())),
                    baseAlias,
                    DefaultJoinType.LEFT
            ));
        }
        return extensionAliases;
    }

    /**
     * The arguments of an auto-join derivation that stay fixed across the recursion: the root the mappings are
     * registered against, the mappers that receive them, the output join list, the referenced paths the derivation
     * serves, the origin of the derived occurrences: the alias of the explicitly joined table the paths start
     * from, or {@code null} for the paths from the root, the paths of the foreign keys the join equates to the
     * query's own table, which are not joined again, and the subtype of a joined hierarchy whose extension table the
     * paths start at, or {@code null}. Bundling them leaves the genuinely varying traversal state visible in the
     * recursive signature.
     */
    private record AutoJoinContext(
            Class<? extends Data> rootTable,
            AliasMapper aliasMapper,
            TableMapper tableMapper,
            List<Join> joins,
            ReferencedPaths referenced,
            @Nullable String origin,
            Set<String> reused,
            @Nullable Class<? extends Data> subtype) {

        /** Returns the arguments for the fields a subtype has in its extension table. */
        AutoJoinContext startingAt(Class<? extends Data> subtype) {
            return new AutoJoinContext(rootTable, aliasMapper, tableMapper, joins, referenced, origin, reused, subtype);
        }
    }

    /**
     * Recursively derives joins and alias mappings for a record type graph.
     *
     * <p>{@link FK} fields trigger join generation. {@link Ref} foreign keys do not generate a join, but they register
     * mapping information so the ref component can be queried. Nested record fields that are not primary keys and have no
     * explicit converter are treated as inlined and are traversed.</p>
     *
     * @param type        the current record type.
     * @param table       the current table type.
     * @param path        the current record field path.
     * @param fkName      the alias to use as the join source for nested traversal, or {@code null}.
     * @param outerJoin   whether joins in this subtree must be outer joins due to a nullable ancestor.
     * @param beyondRef   whether the traversal is below a reference boundary, where joins are demand-driven.
     * @param context     the arguments that stay fixed across the recursion.
     * @throws SqlTemplateException if derivation fails.
     */
    private void deriveAutoJoins(
            RecordType type,
            Class<? extends Data> table,
            List<RecordField> path,
            @Nullable String fkName,
            boolean outerJoin,
            boolean beyondRef,
            AutoJoinContext context
    ) throws SqlTemplateException {
        for (var field : type.fields()) {
            deriveAutoJoin(field, type, table, path, fkName, outerJoin, beyondRef, context);
        }
    }

    /**
     * Derives the joins and alias mappings of one field of a record type graph: see
     * {@link #deriveAutoJoins(RecordType, Class, List, String, boolean, boolean, AutoJoinContext)}.
     *
     * @param field       the field.
     * @param type        the record type declaring the field.
     * @param table       the table the field belongs to: the sealed entity for a field of its subtype, unless the
     *                    subtype's extension table holds it.
     * @param path        the record field path to the field's record.
     * @param fkName      the alias to use as the join source, or {@code null} for the table's alias at {@code path}.
     * @param outerJoin   whether a join of the field must be an outer join due to a nullable ancestor, or because
     *                    only some subtypes of a sealed entity declare the field.
     * @param beyondRef   whether the traversal is below a reference boundary, where joins are demand-driven.
     * @param context     the arguments that stay fixed across the recursion.
     * @throws SqlTemplateException if derivation fails.
     */
    private void deriveAutoJoin(
            RecordField field,
            RecordType type,
            Class<? extends Data> table,
            List<RecordField> path,
            @Nullable String fkName,
            boolean outerJoin,
            boolean beyondRef,
            AutoJoinContext context
    ) throws SqlTemplateException {
        var rootTable = context.rootTable();
        var aliasMapper = context.aliasMapper();
        var tableMapper = context.tableMapper();
        var joins = context.joins();
        var referenced = context.referenced();
        var list = new ArrayList<>(path);
        String fkPath = toPathString(path);
        list.add(field);
        var copy = copyOf(list);
        String pkPath = toPathString(copy);
        if (field.isAnnotationPresent(FK.class)) {
            if (context.reused().contains(pkPath)) {
                // The join equates the key to the query's own table, whose occurrence the paths through it name.
                return;
            }
            if (Ref.class.isAssignableFrom(field.type())) {
                boolean navigated = isReferencedBeyond(referenced.joined(), pkPath);
                // A reference is never hydrated, so it contributes no eager join: it is selected as its foreign
                // key column, which keeps the entity graph optimized. In the eager (hydrated) region the reference
                // still registers its mapping so its foreign key component can be resolved, matching prior
                // behavior. Below a reference boundary the reference is only touched when a query element navigates
                // beyond it; then a filter-only join is materialized so the referenced table can be filtered,
                // joined, ordered, or selected. Gating on referenced paths bounds the recursion, which matters
                // because references can be cyclic (self-referencing foreign keys must be a Ref). Any ref join that
                // still ends up unreferenced is pruned by JoinProcessor.
                if (!beyondRef || navigated) {
                    String fromAlias = fkName != null ? fkName : aliasMapper.getAlias(
                            table,
                            fkPath,
                            INNER,
                            template.dialect(),
                            () -> new SqlTemplateException("Table %s for From not found at %s."
                                    .formatted(type.type().getSimpleName(), fkPath)));
                    tableMapper.mapForeignKey(table, getRefDataType(field), fromAlias, field, rootTable, fkPath);
                    if (navigated) {
                        RecordType fieldType = getRecordType(getRefDataType(field));
                        boolean effectiveOuterJoin = outerJoin || field.nullable();
                        String alias = addForeignKeyJoin(table, rootTable, field, fieldType, fromAlias, fkPath,
                                pkPath, effectiveOuterJoin, context);
                        deriveAutoJoins(fieldType, fieldType.requireDataType(), copy, alias,
                                effectiveOuterJoin, !referenced.hydrated().contains(pkPath), context);
                    }
                }
                return;
            }
            if (!isRecord(field.type())) {
                throw new SqlTemplateException("FK is only allowed on Ref and record types.");
            }
            if (field.type() == type.type()) {
                throw new SqlTemplateException(
                        "Self-referencing FK annotation is not allowed: %s. FK must be marked as Ref."
                                .formatted(type.type().getSimpleName())
                );
            }
            // Below a reference boundary nothing is hydrated, so entity foreign keys are demand-driven too:
            // only the ones a query element navigates to are joined. Above any reference (the hydrated graph)
            // every entity foreign key is joined eagerly, preserving the existing behavior.
            if (beyondRef && !isReferencedBeyond(referenced.joined(), pkPath)) {
                return;
            }
            String fromAlias = resolveFromAlias(fkName, table, fkPath, type, aliasMapper);
            RecordType fieldType = getRecordType(field.type());
            boolean effectiveOuterJoin = outerJoin || field.nullable();
            String alias = addForeignKeyJoin(table, rootTable, field, fieldType, fromAlias, fkPath,
                    pkPath, effectiveOuterJoin, context);
            deriveAutoJoins(fieldType, fieldType.requireDataType(), copy, alias, effectiveOuterJoin,
                    beyondRef && !referenced.hydrated().contains(pkPath), context);
        } else if (isRecord(field.type())) {
            if (field.isAnnotationPresent(PK.class) || getORMConverter(field).isPresent()) {
                return;
            }
            // Below a reference boundary, only recurse into an inline record when a query element navigates
            // through it; above any reference the whole hydrated graph is traversed, preserving prior behavior.
            if (beyondRef && !isReferencedBeyond(referenced.joined(), pkPath)) {
                return;
            }
            String fromAlias = resolveFromAlias(fkName, table, fkPath, type, aliasMapper);
            deriveAutoJoins(getRecordType(field.type()), table, copy, fromAlias, outerJoin, beyondRef, context);
        }
    }

    /**
     * Resolves the alias a derived join starts from: the enclosing foreign key's name when the traversal is inside
     * one, or the alias registered for the table at the foreign key path otherwise.
     */
    private String resolveFromAlias(
            @Nullable String fkName,
            Class<? extends Data> table,
            String fkPath,
            RecordType type,
            AliasMapper aliasMapper
    ) throws SqlTemplateException {
        if (fkName != null) {
            return fkName;
        }
        return aliasMapper.getAlias(
                table,
                fkPath,
                INNER,
                template.dialect(),
                () -> new SqlTemplateException("Table %s for From not found at path %s."
                        .formatted(type.type().getSimpleName(), fkPath))
        );
    }

    /**
     * Generates a foreign key join from {@code fromAlias} on {@code table} to the table backing {@code fieldType},
     * registers the new alias and foreign key mapping, and appends the join to the context's joins. The join is
     * marked as an auto-join so {@link JoinProcessor} prunes it when the target table is not referenced by the query.
     *
     * @return the alias generated for the joined table.
     */
    private String addForeignKeyJoin(
            Class<? extends Data> table,
            Class<? extends Data> rootTable,
            RecordField field,
            RecordType fieldType,
            String fromAlias,
            String fkPath,
            String pkPath,
            boolean effectiveOuterJoin,
            AutoJoinContext context
    ) throws SqlTemplateException {
        var aliasMapper = context.aliasMapper();
        var tableMapper = context.tableMapper();
        var joins = context.joins();
        String alias = aliasMapper.generateAlias(fieldType.requireDataType(),
                new Place(pkPath, context.origin(), context.subtype()), table, fromAlias, template.dialect());
        tableMapper.mapForeignKey(table, fieldType.requireDataType(), fromAlias, field, rootTable, fkPath);
        // The join type encodes the declared cardinality of the foreign key. A non-null foreign key asserts that the
        // relationship always resolves, so it is joined with INNER; a nullable foreign key, or any foreign key beneath
        // a nullable ancestor, is joined with LEFT because the child may be absent. INNER is the faithful encoding: a
        // LEFT join on a non-null field would admit a null that the record cannot hold, since a non-null component
        // cannot be constructed from a missing row. The consequence is that a parent whose non-null foreign key does
        // not resolve, either because the column is null or because it holds a value that points at a row that does
        // not exist, is excluded from the result. This filtering coincides with hydration: when the child table is not
        // referenced its auto-join is pruned and no parent row is dropped, which is correct because nothing is being
        // constructed from it. A field declared non-null over a column that permits null is a mapping error reported
        // separately by schema validation. A foreign key that must neither filter nor join is modeled as a Ref, which
        // selects the foreign key column without a join.
        JoinType joinType = effectiveOuterJoin ? DefaultJoinType.LEFT : DefaultJoinType.INNER;
        Source source = sourceOf(fieldType.requireDataType());
        Target target = source instanceof TableSource
                ? new TableTarget(table, null, field, null)
                : getTemplateTarget(
                fromAlias,
                alias,
                field,
                findPkField(fieldType.type()).orElseThrow(
                        () -> new SqlTemplateException("Failed to find primary key for table %s."
                                .formatted(fieldType.type().getSimpleName()))
                )
        );
        joins.add(new Join(source, alias, target, fromAlias, joinType));
        return alias;
    }

    /**
     * Returns whether a referenced table path reaches at or beyond the foreign key at {@code pkPath}, meaning a query
     * element (a filter, join, order-by, group-by, or selected column) navigates through it and therefore needs its
     * join to be present. Paths use record field names, matching those registered during join derivation.
     */
    private static boolean isReferencedBeyond(Set<String> referencedTablePaths, String pkPath) {
        if (pkPath.isEmpty()) {
            return false;
        }
        String prefix = pkPath + ".";
        for (String referenced : referencedTablePaths) {
            if (referenced.equals(pkPath) || referenced.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The table paths a query's elements name, split by what naming one requires. Every joined path needs its table
     * joined so its columns resolve. A hydrated path needs that and more: the query materializes the table's record,
     * so the foreign keys the record holds are joined with it, exactly as they are for the root.
     *
     * @param joined   every path whose table the query needs, hydrated paths included.
     * @param hydrated the paths whose table is materialized as a record.
     */
    private record ReferencedPaths(Set<String> joined, Set<String> hydrated) {

        /** Returns the paths with the specified paths joined as well. */
        ReferencedPaths withJoined(Set<String> paths) {
            if (paths.isEmpty()) {
                return this;
            }
            Set<String> union = new HashSet<>(joined);
            union.addAll(paths);
            return new ReferencedPaths(union, hydrated);
        }
    }

    /**
     * Collects the table paths, relative to the FROM {@code rootTable}, that the query's elements reference beyond the
     * root, so join derivation can materialize any joins those paths need (in particular, joins that traverse a Ref
     * boundary).
     *
     * <p>A query names a table in two ways. A metamodel names it by path, and only metamodels rooted at
     * {@code rootTable} contribute; a reference to the root table itself carries the empty path and is ignored. A
     * selected table, an aliased table, or a join target names it by type, which is resolved here to the path or paths
     * at which that type is reachable from the root. Both forms mean the query needs that table, so both have to reach
     * join derivation: without the type form, a table beyond a reference has no join and no alias to resolve
     * against.</p>
     */
    private ReferencedPaths collectReferencedTablePaths(Class<? extends Data> rootTable,
                                                        List<Element> elements,
                                                        List<Join> customJoins,
                                                        QueryTables queryTables) throws SqlTemplateException {
        Set<String> paths = new HashSet<>();
        Set<Class<? extends Data>> tables = new LinkedHashSet<>();
        Set<Class<? extends Data>> hydratedTables = new LinkedHashSet<>();
        Set<String> hydratedPaths = new HashSet<>();
        for (Element element : elements) {
            collectReferencedTablePaths(rootTable, element, paths, tables, hydratedTables, hydratedPaths);
        }
        hydratedPaths = pathsAtSource(elements, hydratedPaths);
        // Custom joins are lifted out of the element list before this runs, so their targets are inspected here.
        for (Join join : customJoins) {
            if (join.target() instanceof TableTarget target) {
                tables.add(target.table());
            }
        }
        Set<String> hydrated = new HashSet<>(hydratedPaths);
        for (Class<? extends Data> table : hydratedTables) {
            var held = queryTables.heldType(table);
            if (held == table) {
                if (table != rootTable) {
                    hydrated.addAll(queryTables.selectedPathsTo(table));
                }
            } else {
                // The projection selects the foreign keys it holds, which can be fewer than its source selects, and
                // can be a reference in the source.
                for (String path : queryTables.selectedPathsTo(held)) {
                    if (!path.isEmpty()) {
                        paths.add(path);
                    }
                    ProjectionPaths.addTablePaths(getRecordType(table), path, paths);
                }
            }
        }
        paths.addAll(hydrated);
        for (Class<? extends Data> table : tables) {
            var held = queryTables.heldType(table);
            if (held != rootTable) {
                paths.addAll(queryTables.selectedPathsTo(held));
            }
        }
        return new ReferencedPaths(paths, hydrated);
    }

    private void collectReferencedTablePaths(Class<? extends Data> rootTable,
                                             Element element,
                                             Set<String> paths,
                                             Set<Class<? extends Data>> tables,
                                             Set<Class<? extends Data>> hydratedTables,
                                             Set<String> hydratedPaths) {
        switch (element) {
            case Column column -> addReferencedTablePath(rootTable, MetamodelFactory.canonical(column.field()), paths);
            case Columns columns -> {
                for (var field : columns.fields()) {
                    addReferencedTablePath(rootTable, MetamodelFactory.canonical(field), paths);
                }
            }
            case Cursor cursor -> {
                for (var field : cursor.fields()) {
                    addReferencedTablePath(rootTable, MetamodelFactory.canonical(field), paths);
                }
                for (var expression : cursor.expressions()) {
                    collectReferencedTablePaths(rootTable, expression, paths, tables, hydratedTables, hydratedPaths);
                }
            }
            // A nested select materializes the table's record, so its own foreign keys are part of what is selected;
            // the other modes select columns of that table alone.
            case Select(var table, var mode) -> (mode == SelectMode.NESTED ? hydratedTables : tables).add(table);
            // A statement that counts or tests the rows of a select holds the tables the select holds.
            case SelectedRows(var select, var ignore) ->
                    collectReferencedTablePaths(rootTable, select, paths, tables, hydratedTables, hydratedPaths);
            case DerivedSelect(var table, var keys) -> {
                if (table != null) {
                    hydratedTables.add(table);
                }
                for (var key : keys) {
                    addReferencedTablePath(rootTable, MetamodelFactory.canonical(key), paths);
                }
            }
            // A resolved reference is materialized in its own right: the referenced table is joined, and the foreign
            // keys of the record it holds are joined with it. The paths of the plan are prefix-closed.
            case Fetch fetch -> hydratedPaths.addAll(fetch.plan().paths());
            case Alias alias -> tables.add(alias.table());
            case Where where -> {
                if (where.expression() != null) {
                    collectReferencedTablePaths(rootTable, where.expression(), paths, tables, hydratedTables, hydratedPaths);
                }
                if (where.bindVarsKey() != null) {
                    addReferencedTablePath(rootTable, where.bindVarsKey(), paths);
                }
            }
            case Cacheable cacheable ->
                    collectReferencedTablePaths(rootTable, cacheable.expression(), paths, tables, hydratedTables, hydratedPaths);
            case Elements.Set set -> {
                for (var metamodel : set.fields()) {
                    addReferencedTablePath(rootTable, metamodel, paths);
                }
            }
            case Wrapped wrapped -> {
                for (var node : wrapped.elements()) {
                    collectReferencedTablePaths(rootTable, node.element(), paths, tables, hydratedTables, hydratedPaths);
                }
            }
            default -> {
            }
        }
    }

    private void collectReferencedTablePaths(Class<? extends Data> rootTable,
                                             Expression expression,
                                             Set<String> paths,
                                             Set<Class<? extends Data>> tables,
                                             Set<Class<? extends Data>> hydratedTables,
                                             Set<String> hydratedPaths) {
        switch (expression) {
            case ObjectExpression objectExpression -> {
                if (objectExpression.metamodel() != null) {
                    addReferencedTablePath(rootTable, objectExpression.metamodel(), paths);
                }
            }
            case RankingExpression(var comparison) ->
                    collectReferencedTablePaths(rootTable, comparison, paths, tables, hydratedTables, hydratedPaths);
            case PositionExpression(var comparison) ->
                    collectReferencedTablePaths(rootTable, comparison, paths, tables, hydratedTables, hydratedPaths);
            case PathExpression pathExpression -> {
                addReferencedTablePath(rootTable, pathExpression.path(), paths);
                addReferencedTablePath(rootTable, pathExpression.other(), paths);
            }
            case SearchExpression searchExpression ->
                    addReferencedTablePath(rootTable, searchExpression.match().path(), paths);
            case TemplateExpression templateExpression ->
                    collectReferencedTablePaths(rootTable, templateExpression.template(), paths, tables, hydratedTables, hydratedPaths);
        }
    }

    private void collectReferencedTablePaths(Class<? extends Data> rootTable,
                                             TemplateString template,
                                             Set<String> paths,
                                             Set<Class<? extends Data>> tables,
                                             Set<Class<? extends Data>> hydratedTables,
                                             Set<String> hydratedPaths) {
        for (var value : template.values()) {
            switch (value) {
                case Metamodel<?, ?> metamodel -> addReferencedTablePath(rootTable, metamodel, paths);
                // A navigation-only node (one that navigates beyond a Ref) is rebuilt into a resolvable metamodel,
                // so the joins beyond the reference are derived for it.
                case Navigable<?, ?> navigable when navigable.isColumn() ->
                        addReferencedTablePath(rootTable, toColumnMetamodel(navigable), paths);
                case Expression expression ->
                        collectReferencedTablePaths(rootTable, expression, paths, tables, hydratedTables, hydratedPaths);
                case Element element -> collectReferencedTablePaths(rootTable, element, paths, tables, hydratedTables, hydratedPaths);
                case TemplateString nested ->
                        collectReferencedTablePaths(rootTable, nested, paths, tables, hydratedTables, hydratedPaths);
                case null, default -> {
                }
            }
        }
    }

    /**
     * Records the table path of a metamodel that is rooted at {@code rootTable}. The table path is the path up to the
     * table holding the referenced column; the demand-driven join gate expands it to every foreign key it crosses.
     */
    private void addReferencedTablePath(Class<? extends Data> rootTable,
                                        Metamodel<?, ?> metamodel,
                                        Set<String> paths) {
        if (OuterPaths.isOuter(metamodel)) {
            return;     // A path named in an enclosing query takes no join in this one.
        }
        metamodel = ProjectionPaths.atSource(metamodel);
        if (!isRootedAt(rootTable, metamodel.root())) {
            return;
        }
        String path = metamodel.path();
        if (!path.isEmpty()) {
            paths.add(path);
        }
    }

    /**
     * Returns the paths of the references a query resolves, from its own table. They are named from the type the query
     * selects, which can be a projection that maps them by path.
     */
    private static Set<String> pathsAtSource(List<Element> elements, Set<String> fetched) {
        if (fetched.isEmpty()) {
            return fetched;
        }
        return elements.stream()
                .map(TemplatePreparation::selectedType)
                .filter(type -> type != null && ProjectionPaths.mapsPaths(type))
                .findFirst()
                .map(type -> fetched.stream().map(path -> ProjectionPaths.sourcePath(type, path)).collect(toSet()))
                .orElse(fetched);
    }

    /**
     * Resolves a navigable used as a template value into a column metamodel. Full metamodels are used as-is; a
     * navigation-only node (one that navigates beyond a {@link Ref}) is rebuilt into a resolvable metamodel for its
     * path so it can be selected or filtered. The rebuilt metamodel is query-only and cannot extract a value.
     */
    static <T extends Data> Metamodel<T, ?> toColumnMetamodel(Navigable<T, ?> navigable) {
        return navigable instanceof Metamodel<T, ?> metamodel
                ? metamodel
                : Metamodel.of(navigable.root(), navigable.fieldPath());
    }

    /**
     * Builds a join target template for projection queries.
     *
     * <p>The join condition is generated by matching foreign key columns on the source field to primary key columns on the
     * target field. This supports compound keys by joining all corresponding columns.</p>
     *
     * @param fromAlias  alias of the source table.
     * @param toAlias    alias of the target table.
     * @param fromField  source record field containing FK columns.
     * @param toField    target record field containing PK columns.
     * @return a template target representing the join condition.
     * @throws SqlTemplateException if foreign key and primary key column counts do not match.
     */
    @SuppressWarnings("DuplicatedCode")
    private TemplateTarget getTemplateTarget(
            String fromAlias,
            String toAlias,
            RecordField fromField,
            RecordField toField
    ) throws SqlTemplateException {
        var foreignKeys = getForeignKeys(fromField, template.foreignKeyResolver(), template.columnNameResolver());
        var primaryKeys = getPrimaryKeys(toField, template.foreignKeyResolver(), template.columnNameResolver());
        if (foreignKeys.size() != primaryKeys.size()) {
            throw new SqlTemplateException("Mismatch between foreign keys and primary keys count.");
        }
        StringBuilder joinCondition = new StringBuilder();
        for (int i = 0; i < foreignKeys.size(); i++) {
            if (i > 0) {
                joinCondition.append(" AND ");
            }
            joinCondition.append(dialectTemplate.process("\0.\0 = \0.\0", fromAlias, foreignKeys.get(i), toAlias, primaryKeys.get(i)));
        }
        return new TemplateTarget(TemplateString.of(joinCondition.toString()));
    }

    /**
     * Registers aliases for explicit {@link Table} elements found in the statement.
     *
     * @param elements    the statement elements.
     * @param aliasMapper the alias mapper used for registration.
     * @throws SqlTemplateException if alias registration fails.
     */
    private void addTableAliases(List<Element> elements, AliasMapper aliasMapper) throws SqlTemplateException {
        for (Element element : elements) {
            if (element instanceof Table(var table, var alias)) {
                aliasMapper.setAlias(table, alias, null);
            }
        }
    }

    /**
     * Converts a record field path into a dot-separated path string.
     *
     * @param fields the record field path.
     * @return the dot-separated path string.
     */
    static String toPathString(List<RecordField> fields) {
        return fields.stream().map(RecordField::name).collect(joining("."));
    }

    /**
     * Registers the table of a statement that names the table it writes through a {@link WrittenTable}: its alias,
     * which the element carries from here on, and its foreign keys, which are columns of the table. The statement
     * joins no other table; a table an expression names itself, such as the one a subquery written by hand reads,
     * is registered under its alias.
     *
     * @param mutableElements the mutable element list.
     * @param aliasMapper     alias mapper used for alias generation.
     * @param tableMapper     table mapper used for mapping foreign keys.
     * @return {@code true} if the statement has such an element, {@code false} otherwise.
     * @throws SqlTemplateException if processing fails.
     */
    private boolean postProcessWrittenTable(
            List<Element> mutableElements,
            AliasMapper aliasMapper,
            TableMapper tableMapper
    ) throws SqlTemplateException {
        for (ListIterator<Element> it = mutableElements.listIterator(); it.hasNext(); ) {
            if (it.next() instanceof WrittenTable(var table, var ignore)) {
                validateDataType(table);
                String alias = aliasMapper.generateAlias(table, "", template.dialect());
                it.set(new WrittenTable(table, alias));
                applySubtypeDiscriminator(table, mutableElements);
                mapForeignKeys(tableMapper, alias, table, table, "");
                addTableAliases(mutableElements, aliasMapper);
                return true;
            }
        }
        return false;
    }

    /**
     * Updates the element list to handle alias registration and FK mapping availability for UPDATE statements.
     *
     * <p>Update statements may not support table aliases on all databases. When no explicit alias is provided, the empty
     * alias is registered. Foreign keys of the updated entity are registered for mapping.</p>
     *
     * <p>An UPDATE through other tables carries an {@link UpdateTarget} and a FROM element of the updated table instead
     * of an UPDATE element. The FROM element then gets an alias and the joins, as in a SELECT or DELETE, and the
     * target names the table the statement writes.</p>
     *
     * @param mutableElements the mutable element list.
     * @param aliasMapper     alias mapper used for alias registration.
     * @param tableMapper     table mapper used for mapping foreign keys.
     * @throws SqlTemplateException if processing fails.
     */
    private void postProcessUpdate(
            List<Element> mutableElements,
            QueryTables queryTables,
            AliasMapper aliasMapper,
            TableMapper tableMapper
    ) throws SqlTemplateException {
        final Update update = mutableElements.stream()
                .filter(Update.class::isInstance)
                .map(Update.class::cast)
                .findAny()
                .orElse(null);
        final UpdateTarget target = mutableElements.stream()
                .filter(UpdateTarget.class::isInstance)
                .map(UpdateTarget.class::cast)
                .findAny()
                .orElse(null);
        final From from = mutableElements.stream()
                .filter(From.class::isInstance)
                .map(From.class::cast)
                .filter(f -> f.source() instanceof TableSource)
                .findAny()
                .orElse(null);
        if (target != null) {
            // The FROM element renders the updated table with its alias and joins, where the database joins other
            // tables into an UPDATE; the target only names the table the statement writes.
            if (from == null || !(from.source() instanceof TableSource(var table))) {
                throw new SqlTemplateException("From element required when using an Update target element.");
            }
            if (target.table() != table) {
                throw new SqlTemplateException("Update entity %s does not match From table %s."
                        .formatted(target.table().getSimpleName(), table.getSimpleName()));
            }
            validateDataType(table);
            applySubtypeDiscriminator(table, mutableElements);
            String path = "";
            final From effectiveFrom;
            if (from.alias().isEmpty()) {
                String alias = aliasMapper.generateAlias(table, path, template.dialect());
                effectiveFrom = new From(new TableSource(table), alias, from.autoJoin());
                mutableElements.replaceAll(element -> element instanceof From ? effectiveFrom : element);
            } else {
                effectiveFrom = from;
                aliasMapper.setAlias(table, from.alias(), path);
            }
            addJoins(table, mutableElements, effectiveFrom, queryTables, aliasMapper, tableMapper);
            return;
        }
        if (update != null) {
            var table = update.table();
            validateDataType(table);
            applySubtypeDiscriminator(table, mutableElements);
            String path = "";
            String alias;
            if (update.alias().isEmpty()) {
                alias = "";
            } else {
                alias = update.alias();
                aliasMapper.setAlias(table, alias, path);
            }
            mapForeignKeys(tableMapper, alias, table, table, path);
        }
        addTableAliases(mutableElements, aliasMapper);
    }

    /**
     * Updates the element list to include aliases and optional joins for DELETE statements.
     *
     * <p>If a FROM clause is present, an alias is ensured for the FROM table, and joins may be injected similarly to
     * SELECT. If a DELETE element is present, it must match the FROM table. If a DELETE element is used without FROM,
     * this method fails because the target table is ambiguous.</p>
     *
     * @param mutableElements the mutable element list.
     * @param aliasMapper     alias mapper used for alias registration and generation.
     * @param tableMapper     table mapper used for mapping foreign keys.
     * @throws SqlTemplateException if processing fails.
     */
    private void postProcessDelete(
            List<Element> mutableElements,
            QueryTables queryTables,
            AliasMapper aliasMapper,
            TableMapper tableMapper
    ) throws SqlTemplateException {
        final Delete delete = mutableElements.stream()
                .filter(Delete.class::isInstance)
                .map(Delete.class::cast)
                .findAny()
                .orElse(null);
        final From from = mutableElements.stream()
                .filter(From.class::isInstance)
                .map(From.class::cast)
                .filter(f -> f.source() instanceof TableSource)
                .findAny()
                .orElse(null);
        final From effectiveFrom;
        if (from != null && from.source() instanceof TableSource(var table)) {
            validateDataType(table);
            applySubtypeDiscriminator(table, mutableElements);
            String path = "";
            String alias;
            if (from.alias().isEmpty()) {
                if (delete == null) {
                    aliasMapper.setAlias(table, "", path);
                    alias = "";
                } else {
                    alias = aliasMapper.generateAlias(table, path, template.dialect());
                }
                effectiveFrom = new From(new TableSource(table), alias, from.autoJoin());
                mutableElements.replaceAll(element -> element instanceof From ? effectiveFrom : element);
            } else {
                effectiveFrom = from;
                alias = from.alias();
                aliasMapper.setAlias(table, alias, path);
            }
            if (delete != null) {
                if (delete.table() != table) {
                    throw new SqlTemplateException("Delete entity %s does not match From table %s."
                            .formatted(delete.table().getSimpleName(), table.getSimpleName()));
                }
                if (delete.alias().isEmpty()) {
                    if (!effectiveFrom.alias().isEmpty()) {
                        mutableElements.replaceAll(element -> element instanceof Delete ? delete(table, alias) : element);
                    }
                }
            }
            addJoins(table, mutableElements, effectiveFrom, queryTables, aliasMapper, tableMapper);
        } else if (delete != null) {
            throw new SqlTemplateException("From element required when using Delete element.");
        } else {
            addTableAliases(mutableElements, aliasMapper);
        }
    }

    /**
     * Post-processes a statement when no primary table is present.
     *
     * <p>This path treats the statement similarly to SELECT and registers aliases and joins based on detected FROM usage.
     * It is used for templates where the operation is unknown or the primary table cannot be inferred.</p>
     *
     * @param mutableElements the mutable element list.
     * @param aliasMapper     alias mapper used for alias registration.
     * @param tableMapper     table mapper used for mapping availability.
     * @throws SqlTemplateException if processing fails.
     */
    private void postProcessUndefined(
            List<Element> mutableElements,
            QueryTables queryTables,
            AliasMapper aliasMapper,
            TableMapper tableMapper
    ) throws SqlTemplateException {
        postProcessSelect(mutableElements, queryTables, aliasMapper, tableMapper);
    }
}
