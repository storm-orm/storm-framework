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
import st.orm.core.template.TemplateString;
import st.orm.core.template.impl.StringTemplates;
import st.orm.template.impl.TemplateAccess;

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
public final class Template {

    static {
        TemplateAccess.install(Template::engineForm);
    }

    private final List<String> fragments;
    private final List<@Nullable Object> values;
    private final boolean nests;

    Template(List<String> fragments, List<@Nullable Object> values) {
        if (fragments.size() != values.size() + 1) {
            throw new IllegalArgumentException("A template has one more fragment than it has values, but got %d and %d."
                    .formatted(fragments.size(), values.size()));
        }
        this.fragments = List.copyOf(fragments);
        this.values = unmodifiableList(new ArrayList<>(values));
        boolean nests = false;
        for (Object value : this.values) {
            if (value instanceof Template) {
                nests = true;
                break;
            }
        }
        this.nests = nests;
    }

    /** The SQL text around the values; one more than there are values. */
    List<String> fragments() {
        return fragments;
    }

    /** The values of the template, in order. */
    List<@Nullable Object> values() {
        return values;
    }

    /** The template as the template engine reads it. A template among the values becomes part of this one. */
    private TemplateString engineForm() {
        if (!nests) {
            return TemplateString.of(fragments, values);
        }
        List<@Nullable Object> engineValues = new ArrayList<>(values.size());
        for (Object value : values) {
            engineValues.add(value instanceof Template nested ? nested.engineForm() : value);
        }
        return StringTemplates.flatten(TemplateString.of(fragments, engineValues));
    }

    /** A template from SQL text with a NUL character for each value. */
    static Template parse(String template, @Nullable Object... values) {
        var parsed = TemplateBuilder.create(template, values);
        return new Template(parsed.fragments(), parsed.values());
    }

    /** A template that is only SQL text. */
    static Template raw(String sql) {
        return new Template(List.of(sql), List.of());
    }

    /** A template that is a single value. */
    static Template wrap(@Nullable Object value) {
        return new Template(List.of("", ""), Collections.singletonList(value));
    }

    /** Joins templates end to end. */
    static Template combine(List<Template> templates) {
        List<String> fragments = new ArrayList<>(List.of(""));
        List<@Nullable Object> values = new ArrayList<>();
        for (Template template : templates) {
            int last = fragments.size() - 1;
            fragments.set(last, fragments.get(last) + template.fragments().getFirst());
            fragments.addAll(template.fragments().subList(1, template.fragments().size()));
            values.addAll(template.values());
        }
        return new Template(fragments, values);
    }

    /** Joins templates end to end. */
    static Template combine(Template... templates) {
        return combine(Arrays.asList(templates));
    }
}
