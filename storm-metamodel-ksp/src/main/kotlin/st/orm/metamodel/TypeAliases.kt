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
package st.orm.metamodel

import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeAlias

/**
 * Returns the type that an alias stands for, and any other type itself. The arguments are those of the type it stands for,
 * and it is nullable when the alias or its use is.
 */
internal fun actual(type: KSType): KSType {
    val alias = type.declaration as? KSTypeAlias ?: return type
    val aliased = actual(alias.type.resolve())
    // The use of an alias with parameters holds the arguments of the type it stands for.
    val actual = if (alias.typeParameters.isEmpty()) aliased else aliased.replace(type.arguments)
    return if (type.isMarkedNullable) actual.makeNullable() else actual
}
