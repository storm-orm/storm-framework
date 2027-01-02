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
package st.orm.template

import st.orm.core.template.TemplateString
import st.orm.core.template.impl.StringTemplates
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.reflect.KClass

/**
 * A SQL template: the SQL text and the values that go between its parts.
 *
 * A template is written as a [TemplateBuilder] lambda. Most of the API takes the lambda itself; [Templates.sql]
 * turns one into a `Template` value that can be stored, passed on and used as a value of another template, where
 * it becomes part of that template.
 *
 * ```
 * val active = sql { "${User_.active} = ${true}" }
 * orm.query { "SELECT ${User::class} FROM ${User::class} WHERE $active" }.getResultList(User::class)
 * ```
 *
 * The template engine never concatenates a value into the SQL. A type expands to its columns, a metamodel field
 * resolves to its column and everything else becomes a bind variable.
 *
 * @since 1.17
 * @see Templates.sql
 * @see TemplateBuilder
 * @see TemplateContext
 */
public sealed interface Template

/** A template that is only SQL text. */
internal fun raw(sql: String): Template = TemplateHolder(TemplateString.of(sql))

/** A template that is a single value. */
internal fun wrap(value: Any?): Template = TemplateHolder(TemplateString.wrap(engineValue(value)))

/** Returns the value as the template engine takes it, which names a type by its Java class. */
private fun engineValue(value: Any?): Any? = if (value is KClass<*>) value.java else value

/** Joins templates end to end. */
internal fun combine(vararg templates: Template): Template = TemplateHolder(TemplateString.combine(*templates.map { it.unwrap }.toTypedArray()))

/**
 * A function type alias for building SQL template strings. The receiver [TemplateContext] provides the [t][TemplateContext.t]
 * function used to interpolate values, types, and elements into the template.
 *
 * ```
 * val builder: TemplateBuilder = { "SELECT ${t(User::class)} FROM ${t(User::class)}" }
 * ```
 *
 * @see TemplateContext
 * @see Template
 */
public typealias TemplateBuilder = TemplateContext.() -> String

/**
 * Provides the interpolation context for building SQL template strings.
 *
 * Within a [TemplateBuilder] lambda, use [t] (or its longer form [interpolate]) to interpolate values, types,
 * and SQL elements into the template. The interpolated objects are processed by the Storm template engine,
 * which resolves them into the appropriate SQL fragments and bind variables based on their position in the query.
 *
 * @see TemplateBuilder
 * @see Template
 */
@SqlDsl
public interface TemplateContext {

    /**
     * Interpolates the given object into the SQL template. Shorthand for [interpolate].
     *
     * @param o the object to interpolate (a value, [KClass][kotlin.reflect.KClass], [Element][st.orm.Element], record, etc.).
     * @return a placeholder string that the template engine replaces with the appropriate SQL fragment.
     */
    public fun t(o: Any?): String = interpolate(o)

    /**
     * Interpolates the given object into the SQL template.
     *
     * @param o the object to interpolate.
     * @return a placeholder string that the template engine replaces with the appropriate SQL fragment.
     */
    public fun interpolate(o: Any?): String

    /**
     * Signals that the Storm compiler plugin has processed this lambda and automatically wrapped all string
     * interpolations in [t] calls. This method is injected by the compiler plugin at the start of every
     * [TemplateBuilder] lambda it transforms. It should not be called manually.
     *
     * At runtime, Storm uses this signal to verify interpolation safety: if a [TemplateBuilder] lambda executes
     * without this method being called, Storm cannot verify that all string interpolations are wrapped and acts
     * based on the `storm.validation.interpolation_mode` system property: `fail` (default) throws an
     * [IllegalStateException], `warn` logs a warning once per JVM, and `none` disables the check entirely. Any other
     * value fails with an [IllegalStateException].
     */
    public fun autoInterpolation() {}
}

/**
 * Builds this [TemplateBuilder] into a [Template] ready for use with the Storm query engine.
 *
 * This method validates interpolation safety by checking whether the Storm compiler plugin processed the lambda
 * (via [TemplateContext.autoInterpolation]). Explicit [TemplateContext.t]/[TemplateContext.interpolate] calls do not
 * satisfy the check, because they cannot prove that every interpolation in the template is wrapped. If the plugin
 * marker is absent, the behavior depends on the `storm.validation.interpolation_mode` system property: `fail`
 * (default) throws an [IllegalStateException], `warn` logs a warning once per JVM, and `none` disables the check.
 * Any other value fails with an [IllegalStateException].
 */
public fun TemplateBuilder.build(): Template {
    var autoInterpolation = false
    var nests = false
    val coreTemplate = st.orm.core.template.TemplateBuilder.create { ctx ->
        with(
            object : TemplateContext {
                // A template among the values becomes part of this one.
                override fun interpolate(o: Any?): String {
                    if (o is Template) {
                        nests = true
                        return ctx.interpolate(o.unwrap)
                    }
                    return ctx.interpolate(engineValue(o))
                }
                override fun autoInterpolation() {
                    autoInterpolation = true
                }
            },
            this,
        )
    }
    if (!autoInterpolation) {
        // The plugin marker is the only reliable safety signal. A raw interpolation is plain string concatenation
        // by the time the lambda runs, so explicit t() calls cannot prove that the remaining interpolations are
        // wrapped, and a pure literal is indistinguishable from a string with concatenated values. Without the
        // marker, the configured mode decides how to act.
        val message = "TemplateBuilder lambda executed without the Storm compiler plugin. Storm cannot verify " +
            "that every string interpolation is wrapped in a t() or interpolate() call; an unwrapped " +
            "interpolation concatenates its value directly into the SQL, risking SQL injection. Add " +
            "storm-compiler-plugin-<Kotlin major.minor> to the Kotlin compiler (the Storm Gradle plugin adds it), " +
            "or, when every interpolation is wrapped by hand, set -Dstorm.validation.interpolation_mode=none. " +
            "See https://orm.st/string-templates for setup instructions."
        val mode = InterpolationMode.mode
        when (mode.trim().lowercase()) {
            "fail" -> throw IllegalStateException(message)
            // One warning identifies the problem and the remedy is global (apply the plugin), so repeating it for
            // every template would only flood the logs of applications that wrap interpolations manually.
            "warn" -> if (InterpolationMode.warned.compareAndSet(false, true)) {
                InterpolationMode.logger.log(System.Logger.Level.WARNING, message)
            }
            "none" -> {}
            else -> throw IllegalStateException(
                "Invalid storm.validation.interpolation_mode: '$mode'. Valid values are: warn, fail, none.",
            )
        }
    }
    return TemplateHolder(if (nests) StringTemplates.flatten(coreTemplate) else coreTemplate)
}

private object InterpolationMode {
    val logger: System.Logger = System.getLogger("st.orm.template")
    val mode: String get() = System.getProperty("storm.validation.interpolation_mode", "fail")
    val warned: AtomicBoolean = AtomicBoolean()
}

internal data class TemplateHolder(
    val templateString: TemplateString,
) : Template

internal val Template.unwrap: TemplateString get() =
    (this as TemplateHolder).templateString
