package st.orm.kotlin.plugin

import org.jetbrains.kotlin.AbstractKtSourceElement
import org.jetbrains.kotlin.cli.common.messages.CompilerMessageLocation
import org.jetbrains.kotlin.cli.common.messages.CompilerMessageSeverity
import org.jetbrains.kotlin.cli.common.messages.CompilerMessageSourceLocation
import org.jetbrains.kotlin.diagnostics.KtSourcelessDiagnosticFactory
import org.jetbrains.kotlin.ir.IrDiagnosticReporter
import org.jetbrains.kotlin.ir.IrElement
import org.jetbrains.kotlin.ir.declarations.IrFile
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Tests that the collector of the Kotlin 2.5 registrar hands each message to the diagnostic reporter under the
 * diagnostic of its severity, with its text and location.
 */
class DiagnosticReporterMessageCollectorTest {

    private data class Reported(
        val factory: KtSourcelessDiagnosticFactory,
        val message: String,
        val location: CompilerMessageSourceLocation?,
    )

    private class RecordingReporter(override var hasErrors: Boolean = false) : IrDiagnosticReporter {
        val reported = mutableListOf<Reported>()

        override fun report(
            factory: KtSourcelessDiagnosticFactory,
            message: String,
            location: CompilerMessageSourceLocation?,
        ) {
            reported += Reported(factory, message, location)
        }

        override fun at(
            irElement: IrElement,
            containingIrFile: IrFile,
            sourceElement: AbstractKtSourceElement?,
        ): IrDiagnosticReporter.IrDiagnosticContext = throw UnsupportedOperationException()

        override fun atPotentiallyNonSource(
            irElement: IrElement,
            containingIrFile: IrFile?,
        ): IrDiagnosticReporter.IrDiagnosticContext = throw UnsupportedOperationException()
    }

    @Test
    fun `an error is reported as the error diagnostic with its location`() {
        val reporter = RecordingReporter()
        val location = CompilerMessageLocation.create("Test.kt", 5, 69, null)
        DiagnosticReporterMessageCollector(reporter).report(CompilerMessageSeverity.ERROR, "refused", location)
        val expected = Reported(StormTemplateDiagnostics.STORM_TEMPLATE_ERROR, "refused", location)
        assertEquals(listOf(expected), reporter.reported)
    }

    @Test
    fun `a warning is reported as the warning diagnostic`() {
        val reporter = RecordingReporter()
        DiagnosticReporterMessageCollector(reporter).report(CompilerMessageSeverity.WARNING, "unverified", null)
        val expected = Reported(StormTemplateDiagnostics.STORM_TEMPLATE_WARNING, "unverified", null)
        assertEquals(listOf(expected), reporter.reported)
    }

    @Test
    fun `an informational message is reported as the info diagnostic`() {
        val reporter = RecordingReporter()
        DiagnosticReporterMessageCollector(reporter).report(CompilerMessageSeverity.INFO, "noted", null)
        val expected = Reported(StormTemplateDiagnostics.STORM_TEMPLATE_INFO, "noted", null)
        assertEquals(listOf(expected), reporter.reported)
    }

    @Test
    fun `errors are those of the reporter and clearing leaves it untouched`() {
        val reporter = RecordingReporter()
        val collector = DiagnosticReporterMessageCollector(reporter)
        assertFalse(collector.hasErrors())
        reporter.hasErrors = true
        collector.clear()
        assertTrue(collector.hasErrors())
        assertTrue(reporter.reported.isEmpty())
    }

    @Test
    fun `every diagnostic renders the message it is reported with`() {
        val renderers = StormTemplateDiagnostics.getRendererFactory().MAP
        for (factory in listOf(
            StormTemplateDiagnostics.STORM_TEMPLATE_ERROR,
            StormTemplateDiagnostics.STORM_TEMPLATE_WARNING,
            StormTemplateDiagnostics.STORM_TEMPLATE_INFO,
        )) {
            assertTrue(renderers.containsKey(factory), factory.name)
        }
    }
}
