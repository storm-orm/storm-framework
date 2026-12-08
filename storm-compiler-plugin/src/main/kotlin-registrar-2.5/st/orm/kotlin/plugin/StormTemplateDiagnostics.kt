package st.orm.kotlin.plugin

import org.jetbrains.kotlin.cli.common.messages.CompilerMessageSeverity
import org.jetbrains.kotlin.cli.common.messages.CompilerMessageSourceLocation
import org.jetbrains.kotlin.cli.common.messages.MessageCollector
import org.jetbrains.kotlin.diagnostics.KtDiagnosticFactoryToRendererMap
import org.jetbrains.kotlin.diagnostics.KtDiagnosticsContainer
import org.jetbrains.kotlin.diagnostics.errorWithoutSource
import org.jetbrains.kotlin.diagnostics.infoWithoutSource
import org.jetbrains.kotlin.diagnostics.rendering.BaseDiagnosticRendererFactory
import org.jetbrains.kotlin.diagnostics.rendering.BaseSourcelessDiagnosticRendererFactory
import org.jetbrains.kotlin.diagnostics.warningWithoutSource
import org.jetbrains.kotlin.ir.IrDiagnosticReporter

/**
 * The diagnostics of the Storm Template compiler plugin, one per severity. Each carries the message and the source
 * location the transformer reports it with.
 */
internal object StormTemplateDiagnostics : KtDiagnosticsContainer() {

    val STORM_TEMPLATE_ERROR by errorWithoutSource()
    val STORM_TEMPLATE_WARNING by warningWithoutSource()
    val STORM_TEMPLATE_INFO by infoWithoutSource()

    override fun getRendererFactory(): BaseDiagnosticRendererFactory = Messages

    private object Messages : BaseSourcelessDiagnosticRendererFactory() {
        override val MAP: KtDiagnosticFactoryToRendererMap by KtDiagnosticFactoryToRendererMap("StormTemplate") { map ->
            map.put(STORM_TEMPLATE_ERROR, MESSAGE_PLACEHOLDER)
            map.put(STORM_TEMPLATE_WARNING, MESSAGE_PLACEHOLDER)
            map.put(STORM_TEMPLATE_INFO, MESSAGE_PLACEHOLDER)
        }
    }
}

/**
 * Hands the messages of the transformer to the diagnostic reporter of the plugin context, as the
 * [StormTemplateDiagnostics] entry of their severity.
 */
internal class DiagnosticReporterMessageCollector(
    private val diagnosticReporter: IrDiagnosticReporter,
) : MessageCollector {

    override fun clear() {
    }

    override fun hasErrors(): Boolean = diagnosticReporter.hasErrors

    override fun report(
        severity: CompilerMessageSeverity,
        message: String,
        location: CompilerMessageSourceLocation?,
    ) {
        val factory = when {
            severity.isError -> StormTemplateDiagnostics.STORM_TEMPLATE_ERROR
            severity.isWarning -> StormTemplateDiagnostics.STORM_TEMPLATE_WARNING
            else -> StormTemplateDiagnostics.STORM_TEMPLATE_INFO
        }
        diagnosticReporter.report(factory, message, location)
    }
}
