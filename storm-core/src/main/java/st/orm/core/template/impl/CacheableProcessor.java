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

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import st.orm.Data;
import st.orm.Operator;
import st.orm.Ref;
import st.orm.SqlTemplateException;
import st.orm.core.template.TemplateString;
import st.orm.core.template.impl.BindHint.NoBindHint;
import st.orm.core.template.impl.Elements.ObjectExpression;
import st.orm.core.template.impl.Elements.PathExpression;
import st.orm.core.template.impl.Elements.PositionExpression;
import st.orm.core.template.impl.Elements.RankingExpression;
import st.orm.core.template.impl.Elements.SearchExpression;
import st.orm.core.template.impl.Elements.TemplateExpression;

final class CacheableProcessor implements ElementProcessor<Cacheable> {

    /** The largest collection whose size is part of the key. */
    static final int MAX_ARITY = 2;
    private static final Class<?> CONSTANT_SHAPE = Object.class;

    /**
     * Returns a compilation key for the given element, optionally delegating to the provided {@code keyGenerator}
     * to compute keys for nested or derived {@link TemplateString} instances.
     *
     * <p>This variant allows an element to derive its compilation key from a sub-template, or from a transformed
     * view of the original template, while still participating in the same compilation cache. Implementations may
     * invoke {@code keyGenerator} for any {@link TemplateString} that contributes to the compiled shape.</p>
     *
     * <p>If this method returns {@code null}, the element is treated as non-cacheable.</p>
     *
     * @param cacheable the element to compute a key for.
     * @param keyGenerator a function that generates compilation keys for sub-templates.
     * @return an immutable key for caching, or {@code null} if the element or its compilation cannot be cached.
     * @throws SqlTemplateException if the key generation fails.
     */
    @Override
    public @Nullable Object getCompilationKey(
            Cacheable cacheable,
            Function<TemplateString, @Nullable Object> keyGenerator
    ) throws SqlTemplateException {
        return key(cacheable, keyGenerator, false);
    }

    /**
     * Returns the shape key: the compilation key with collection arity erased, so statements that differ only in
     * how far a collection expanded share it.
     */
    @Override
    public @Nullable Object getShapeKey(
            Cacheable cacheable,
            Function<TemplateString, @Nullable Object> keyGenerator
    ) throws SqlTemplateException {
        return key(cacheable, keyGenerator, true);
    }

    private @Nullable Object key(
            Cacheable cacheable,
            Function<TemplateString, @Nullable Object> keyGenerator,
            boolean ignoreArity
    ) throws SqlTemplateException {
        return switch(cacheable.expression()) {
            case TemplateExpression it -> keyGenerator.apply(it.template());
            // Two columns of the query compile the same whenever the paths and the operator are the same.
            case PathExpression(var path, var operator, var other) -> List.of(path, operator, other);
            case ObjectExpression it -> comparisonKey(it, ignoreArity);
            // A ranking comparison asks no index, and a position compares its value as read: each compiles apart
            // from the plain comparison.
            case RankingExpression(var it) -> keyOf(RankingExpression.class, comparisonKey(it, ignoreArity));
            case PositionExpression(var it) -> keyOf(PositionExpression.class, comparisonKey(it, ignoreArity));
            // A search word compiles the same for every word: the column and its match form are the shape. A word
            // that ranks the rows asks no index, so it compiles apart from one that selects them.
            case SearchExpression(var match, var ignore, var ranking) -> List.of(match, ranking);
        };
    }

    /**
     * Returns the key of a value comparison: the column, the operator and the shape of the value, or {@code null}
     * when the value has no shape the cache can key on.
     */
    private static @Nullable Object comparisonKey(ObjectExpression expression, boolean ignoreArity)
            throws SqlTemplateException {
        var objectShape = getObjectShape(expression.operator(), expression.object(), ignoreArity);
        if (objectShape == null) {
            return null;
        }
        if (expression.metamodel() == null) {
            return List.of(expression.operator(), objectShape);
        }
        return List.of(expression.metamodel(), expression.operator(), objectShape);
    }

    /**
     * Returns the key of a comparison of the given kind, or {@code null} when the comparison has none.
     */
    private static @Nullable Object keyOf(Class<?> kind, @Nullable Object comparisonKey) {
        return comparisonKey == null ? null : List.of(kind, comparisonKey);
    }

    /**
     * Returns the shape of the given object to the degree that it can impact the compiled SQL.
     *
     * @param operator the operator the object is compared with.
     * @param object the object to inspect.
     * @param ignoreArity whether collections of every size share their shape.
     * @return the shape of the object, or {@code null} when it has none the cache can key on.
     * @throws SqlTemplateException if the shape cannot be determined.
     */
    private static @Nullable Object getObjectShape(Operator operator, Object object, boolean ignoreArity)
            throws SqlTemplateException {
        return switch (object) {
            case Collection<?> c -> getCollectionShape(operator, c, ignoreArity);
            case Object[] a -> getCollectionShape(operator, Arrays.asList(a), ignoreArity);
            case Iterable<?> ignore -> null;    // We cannot get the size of an iterable.
            default -> getTypeShape(object);
        };
    }

    /**
     * Returns the shape of a value that a template holds by itself, to the degree that it can impact the compiled SQL.
     *
     * @param value the value to inspect.
     * @param ignoreArity whether collections of every size share their shape.
     * @return the shape of the value, or {@code null} when it has none the cache can key on.
     * @throws SqlTemplateException if the shape cannot be determined.
     */
    static @Nullable Object getValueShape(@Nullable Object value, boolean ignoreArity) throws SqlTemplateException {
        return switch (value) {
            case null -> CONSTANT_SHAPE;
            case Collection<?> c -> getArityShape(c.size(), ignoreArity);
            case Object[] a -> getArityShape(a.length, ignoreArity);
            case Iterable<?> ignore -> null;    // We cannot get the size of an iterable.
            default -> getTypeShape(value);
        };
    }

    private static @Nullable Object getArityShape(int size, boolean ignoreArity) {
        if (ignoreArity) {
            return List.of(ARITY_ERASED);
        }
        return size <= MAX_ARITY ? List.of(size) : null;
    }

    /**
     * Returns the shape of a collection: its size and the shape of its elements. Only sizes up to {@link #MAX_ARITY}
     * have a shape of their own, to prevent the cache from growing too large.
     *
     * <p>An {@code IN} list also has the type of its values in its shape, which decides whether it binds as one array.
     * Where it does, every length compiles the same, so the longer lists of a type share one shape. A statement that
     * renders such a list with a placeholder per value is
     * {@link TemplateCompiler#setLengthDependent() length dependent} and is not kept under it.</p>
     */
    private static @Nullable Object getCollectionShape(Operator operator, Collection<?> elements, boolean ignoreArity)
            throws SqlTemplateException {
        if (elements.isEmpty()) {
            return List.of(ignoreArity ? ARITY_ERASED : 0, CONSTANT_SHAPE);
        }
        var elementShape = getElementShape(elements);
        if (ignoreArity) {
            return List.of(ARITY_ERASED, elementShape);
        }
        boolean keyedBySize = elements.size() <= MAX_ARITY;
        if (!InListShape.applies(operator)) {
            return keyedBySize ? List.of(elements.size(), elementShape) : null;
        }
        var valueType = getValueType(elements);
        if (keyedBySize) {
            return List.of(elements.size(), elementShape, valueType == null ? CONSTANT_SHAPE : valueType);
        }
        return valueType == null ? null : List.of(ARITY_ERASED, elementShape, valueType);
    }

    /**
     * Returns the type all values of a list have, a ref counting as the key it holds and a {@code null} not counting,
     * or {@code null} when the values have no type in common.
     */
    private static @Nullable Class<?> getValueType(Collection<?> values) {
        Class<?> type = null;
        for (var element : values) {
            var value = element;
            while (value instanceof Ref<?> ref) {
                value = ref.id();
            }
            if (value == null) {
                continue;
            }
            // A constant with a body is of a class of its own.
            var valueType = value instanceof Enum<?> constant ? constant.getDeclaringClass() : value.getClass();
            if (type == null) {
                type = valueType;
            } else if (type != valueType) {
                return null;
            }
        }
        return type;
    }

    /**
     * Returns the shape of a collection's elements, from its first non-null element; a NULL among the values of a
     * list binds as NULL, and a list of nothing else is a constant.
     */
    private static Class<?> getElementShape(Collection<?> elements) throws SqlTemplateException {
        for (var element : elements) {
            if (element != null) {
                return getTypeShape(element);
            }
        }
        return CONSTANT_SHAPE;
    }

    /** Marker taking the place of a collection's size in a shape key, so every arity shares the key. */
    private static final String ARITY_ERASED = "*";

    /**
     * Ref and Data instances may impact the shape of the compiled SQL. All other objects are considered constant.
     *
     * @param object the object to inspect.
     * @return the shape of the object.
     * @throws SqlTemplateException if the shape cannot be determined.
     */
    private static Class<?> getTypeShape(Object object) throws SqlTemplateException {
        return switch (object) {
            case null -> throw new SqlTemplateException("Null value not allowed as a direct parameter in a WHERE clause. To check for NULL, use the IS_NULL operator instead (e.g., where(field, IS_NULL)).");
            case Ref<?> ref -> ref.type();
            case Data data -> data.getClass();
            default -> CONSTANT_SHAPE;
        };
    }

    /**
     * Compiles the given element into an {@link CompiledElement}.
     *
     * <p>This method is responsible for producing the compile-time representation of the element. It must not perform
     * runtime binding. Any binding should be deferred to {@link #bind(Cacheable, TemplateBinder, BindHint)}.</p>
     *
     * @param cacheable the element to compile.
     * @param compiler the active compiler context.
     * @return the compiled result for this element.
     */
    @Override
    public CompiledElement compile(Cacheable cacheable, TemplateCompiler compiler)
            throws SqlTemplateException {
        return new CompiledElement(
                compiler.getQueryModel().compileExpression(cacheable.expression(), cacheable.groupedKeys(), compiler),
                NoBindHint.INSTANCE);
    }

    /**
     * Performs post-processing after compilation, typically binding runtime values for the element.
     *
     * <p>This method is called after the element has been compiled. Typical responsibilities include binding
     * parameters, registering bind variables, or applying runtime-only adjustments that must not affect the compiled
     * SQL shape.</p>
     *
     * @param cacheable the element that was compiled.
     * @param binder the binder used to bind runtime values.
     * @param bindHint the bind hint for the element, providing additional context for binding.
     */
    @Override
    public void bind(Cacheable cacheable, TemplateBinder binder, BindHint bindHint) {
        binder.getQueryModel().bindExpression(cacheable.expression(), binder);
    }
}
