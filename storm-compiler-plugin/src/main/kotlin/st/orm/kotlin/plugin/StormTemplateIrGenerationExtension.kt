package st.orm.kotlin.plugin

import org.jetbrains.kotlin.backend.common.extensions.IrGenerationExtension
import org.jetbrains.kotlin.backend.common.extensions.IrPluginContext
import org.jetbrains.kotlin.cli.common.messages.MessageCollector
import org.jetbrains.kotlin.ir.declarations.IrModuleFragment
import org.jetbrains.kotlin.ir.visitors.transformChildrenVoid

/**
 * IR generation extension that rewrites string template interpolations inside `TemplateBuilder` lambdas. Delegates to
 * [StormTemplateIrTransformer] for the actual transformation. Diagnostics, e.g. for folded constants that cannot be
 * split back into template text and values, are reported through the collector [messageCollector] returns for the
 * plugin context of the module being compiled.
 */
class StormTemplateIrGenerationExtension(
    private val messageCollector: (IrPluginContext) -> MessageCollector,
) : IrGenerationExtension {

    override fun generate(moduleFragment: IrModuleFragment, pluginContext: IrPluginContext) {
        moduleFragment.transformChildrenVoid(StormTemplateIrTransformer(pluginContext, messageCollector(pluginContext)))
    }
}
