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
/**
 * The checks on the SQL text of a template that the Kotlin and the Java compiler plugin share. Both plugins compile
 * these sources, so a template is judged by the same rules in both languages.
 *
 * <p>Null-marked: type uses are non-null unless annotated {@code @Nullable}.</p>
 */
@NullMarked
package st.orm.plugin;

import org.jspecify.annotations.NullMarked;
