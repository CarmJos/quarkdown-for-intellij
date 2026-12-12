package cc.carm.plugin.intellij.quarkdown.lang.inlay

import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import cc.carm.plugin.intellij.quarkdown.lang.function.QuarkdownCallParser
import cc.carm.plugin.intellij.quarkdown.lang.lsp.QuarkdownLspFunctionSignatureCache
import com.intellij.codeInsight.hints.declarative.HintColorKind
import com.intellij.codeInsight.hints.declarative.HintFormat
import com.intellij.codeInsight.hints.declarative.InlayHintsCollector
import com.intellij.codeInsight.hints.declarative.InlayHintsProvider
import com.intellij.codeInsight.hints.declarative.InlayTreeSink
import com.intellij.codeInsight.hints.declarative.InlineInlayPosition
import com.intellij.codeInsight.hints.declarative.OwnBypassCollector
import com.intellij.codeInsight.hints.declarative.impl.DeclarativeInlayHintsPassFactory
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.psi.PsiFile

/**
 * Shows parameter names before positional arguments. Signatures from the Quarkdown
 * language server refresh the hints when they reach the cache.
 */
class QuarkdownParameterNameInlayProvider : InlayHintsProvider {

    override fun createCollector(file: PsiFile, editor: Editor): InlayHintsCollector? =
        Collector.takeIf { file.fileType is QuarkdownFileType }

    private object Collector : OwnBypassCollector {
        private val hintFormat = HintFormat.default.withColorKind(HintColorKind.Parameter)

        override fun collectHintsForFile(file: PsiFile, sink: InlayTreeSink) {
            val text = file.text
            val calls = QuarkdownCallParser.findAllCallStarts(text)
                .mapNotNull { QuarkdownCallParser.parseCall(text, it) }
                .filter { it.args.isNotEmpty() }
            if (calls.isEmpty()) return

            val project = file.project
            val cache = QuarkdownLspFunctionSignatureCache.getInstance(project)
            cache.onSignaturesUpdated = {
                if (!project.isDisposed) {
                    val documentManager = FileDocumentManager.getInstance()
                    for (editor in EditorFactory.getInstance().allEditors) {
                        if (editor.project === project && documentManager.getFile(editor.document)?.fileType is QuarkdownFileType) {
                            // Signature changes do not modify PSI. Invalidate the pass for this editor as well.
                            DeclarativeInlayHintsPassFactory.scheduleRecompute(editor, project)
                        }
                    }
                }
            }
            cache.requestSignatures(calls.mapTo(mutableSetOf()) { it.name }, file)

            for (call in calls) {
                val parameterNames = cache.getParameterNames(call.name) ?: continue
                forEachArgumentHint(call, parameterNames) { offset, parameterName ->
                    sink.addPresentation(InlineInlayPosition(offset, relatedToPrevious = false), hintFormat = hintFormat) {
                        text("$parameterName:")
                    }
                }
            }
        }
    }
}

internal inline fun forEachArgumentHint(
    call: QuarkdownCallParser.Call,
    parameterNames: List<String>,
    addHint: (offset: Int, parameterName: String) -> Unit,
) {
    // A chained call receives the previous result as its implicit first argument.
    var positionalIndex = if (call.isChained) 1 else 0
    for (arg in call.args) {
        if (arg.isNamed) continue
        val parameterName = parameterNames.getOrNull(positionalIndex) ?: break
        addHint(arg.braceStart, parameterName)
        positionalIndex++
    }
}
