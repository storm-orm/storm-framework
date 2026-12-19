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
package st.orm.template.impl;

import static java.util.Objects.requireNonNull;

import java.util.function.Function;
import st.orm.template.TemplateString;

/**
 * Hands the templates of the Java API to the template engine.
 *
 * <p>A template does not expose its fragments and values. {@link TemplateString} installs the conversion when it
 * loads, so the engine's form is reachable from here and from nowhere else.
 */
public final class TemplateStrings {

    private static volatile Function<TemplateString, st.orm.core.template.TemplateString> conversion;

    private TemplateStrings() {
    }

    /**
     * Installs the conversion to the template engine's form. {@link TemplateString} calls this once, when it loads.
     *
     * @param conversion the conversion.
     * @throws IllegalStateException if a conversion is installed already.
     */
    public static synchronized void install(Function<TemplateString, st.orm.core.template.TemplateString> conversion) {
        if (TemplateStrings.conversion != null) {
            throw new IllegalStateException("The template conversion is installed already.");
        }
        TemplateStrings.conversion = requireNonNull(conversion, "conversion");
    }

    /**
     * Returns the template engine's form of a template.
     *
     * @param template the template of the Java API.
     * @return the same fragments and values as the template engine reads them.
     */
    public static st.orm.core.template.TemplateString convert(TemplateString template) {
        // A caller that holds a template has loaded its class, which installed the conversion.
        requireNonNull(template, "template");
        return conversion.apply(template);
    }
}
