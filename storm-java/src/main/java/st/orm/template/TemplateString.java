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
package st.orm.template;

import static java.util.Collections.unmodifiableList;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.jspecify.annotations.Nullable;
import st.orm.core.template.TemplateBuilder;
import st.orm.template.impl.TemplateStrings;

/**
 * A SQL template: the SQL text, split into fragments, and the values that go between the fragments.
 *
 * <p>The template engine never concatenates a value into the SQL. A type expands to its columns, a metamodel field
 * resolves to its column and everything else becomes a bind variable.
 *
 * <p>This is the model of Java's string templates (JEP 430): a template is not a string but a value that keeps its
 * text and its values apart, and the library that receives it decides what happens to each value. Storm is designed
 * to accept the template value of the language, with the same fragments and values, once Java delivers the feature.
 *
 * <p>Application code does not create a template itself; it writes one with {@link Templates#sql(String)}:
 *
 * <pre>{@code
 * orm.query(sql("""
 *         SELECT ${User.class}
 *         FROM ${User.class}
 *         WHERE ${User_.city.name} = ${name}"""));
 * }</pre>
 *
 * @since 1.17
 */
public final class TemplateString {

    static {
        TemplateStrings.install(template ->
                st.orm.core.template.TemplateString.of(template.fragments, template.values));
    }

    private final List<String> fragments;
    private final List<@Nullable Object> values;

    TemplateString(List<String> fragments, List<@Nullable Object> values) {
        if (fragments.size() != values.size() + 1) {
            throw new IllegalArgumentException("A template has one more fragment than it has values, but got %d and %d."
                    .formatted(fragments.size(), values.size()));
        }
        this.fragments = List.copyOf(fragments);
        this.values = unmodifiableList(new ArrayList<>(values));
    }

    /** The SQL text around the values; one more than there are values. */
    List<String> fragments() {
        return fragments;
    }

    /** The values of the template, in order. */
    List<@Nullable Object> values() {
        return values;
    }

    /** A template from SQL text with a NUL character for each value. */
    static TemplateString parse(String template, @Nullable Object... values) {
        var parsed = TemplateBuilder.create(template, values);
        return new TemplateString(parsed.fragments(), parsed.values());
    }

    /** A template that is only SQL text. */
    static TemplateString text(String sql) {
        return new TemplateString(List.of(sql), List.of());
    }

    /** A template that is a single value. */
    static TemplateString value(@Nullable Object value) {
        return new TemplateString(List.of("", ""), Collections.singletonList(value));
    }

    /** Joins templates end to end. */
    static TemplateString combine(List<TemplateString> templates) {
        List<String> fragments = new ArrayList<>(List.of(""));
        List<@Nullable Object> values = new ArrayList<>();
        for (TemplateString template : templates) {
            int last = fragments.size() - 1;
            fragments.set(last, fragments.get(last) + template.fragments().getFirst());
            fragments.addAll(template.fragments().subList(1, template.fragments().size()));
            values.addAll(template.values());
        }
        return new TemplateString(fragments, values);
    }

    /** Joins templates end to end. */
    static TemplateString combine(TemplateString... templates) {
        return combine(Arrays.asList(templates));
    }
}
