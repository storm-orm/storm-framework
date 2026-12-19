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

import st.orm.template.TemplateString;

/**
 * Hands the templates of the Java API to the template engine.
 */
public final class TemplateStrings {

    private TemplateStrings() {
    }

    /**
     * Returns the template engine's form of a template.
     *
     * @param template the template of the Java API.
     * @return the same fragments and values as the template engine reads them.
     */
    public static st.orm.core.template.TemplateString convert(TemplateString template) {
        return st.orm.core.template.TemplateString.of(template.fragments(), template.values());
    }
}
