package st.orm.kotlin.plugin

import org.jetbrains.kotlin.backend.common.extensions.IrGenerationExtension
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlin.config.CompilerConfiguration

/**
 * Entry point for the Storm Template compiler plugin.
 *
 * Registers an IR extension that auto-wraps string interpolations inside
 * `TemplateBuilder` lambdas with `t()` calls.
 *
 * Without the plugin, users write:
 * ```kotlin
 * orm.query { "SELECT ${t(User::class)} FROM ${t(User::class)} WHERE id = ${t(id)}" }
 * ```
 *
 * With the plugin, the explicit `t()` wrapping is no longer needed:
 * ```kotlin
 * orm.query { "SELECT ${User::class} FROM ${User::class} WHERE id = $id" }
 * ```
 *
 * The plugin inserts the `t()` calls at compile time, producing identical runtime behavior.
 */
@OptIn(ExperimentalCompilerApi::class)
class StormTemplatePluginRegistrar : CompilerPluginRegistrar() {

    override val pluginId: String get() = "st.orm.kotlin.storm-template-plugin"

    override val supportsK2: Boolean get() = true

    override fun ExtensionStorage.registerExtensions(configuration: CompilerConfiguration) {
        // This registrar serves the 2.5 compiler, which closes the configuration's message collector to plugins. The
        // diagnostics go through the reporter of the plugin context instead.
        IrGenerationExtension.registerExtension(
            StormTemplateIrGenerationExtension { DiagnosticReporterMessageCollector(it.diagnosticReporter) },
        )
    }
}
