package cc.carm.plugin.intellij.quarkdown.lang.intention

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import cc.carm.plugin.intellij.quarkdown.lang.function.ArgumentChange
import cc.carm.plugin.intellij.quarkdown.lang.function.CallEdit
import cc.carm.plugin.intellij.quarkdown.lang.function.CallEdits
import cc.carm.plugin.intellij.quarkdown.lang.lsp.QuarkdownLspFunctionSignatureCache
import cc.carm.plugin.intellij.quarkdown.lang.quarkdownSource
import com.intellij.codeInsight.intention.IntentionAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.psi.PsiFile
import java.util.concurrent.TimeUnit

internal abstract class ArgumentIntention(private val change: ArgumentChange) : IntentionAction {
    override fun getText() = when (change) {
        ArgumentChange.NAME -> message("qd.call.name")
        ArgumentChange.POSITIONAL -> message("qd.call.positional")
        ArgumentChange.EXPAND -> message("qd.call.expand")
        ArgumentChange.COLLAPSE -> message("qd.call.collapse")
        ArgumentChange.ADD_REQUIRED -> message("qd.call.required")
    }

    override fun getFamilyName() = text
    override fun startInWriteAction() = true
    override fun isAvailable(project: Project, editor: Editor?, file: PsiFile?) =
        editor != null && file != null && file.fileType is QuarkdownFileType &&
            !editor.isViewer && !editor.selectionModel.hasSelection() && editor.caretModel.caretCount == 1 &&
            plan(project, editor, file) != null

    private fun plan(project: Project, editor: Editor, file: PsiFile): CallEdit? {
        val source = editor.document.quarkdownSource()
        val caret = editor.caretModel.offset
        val call = CallEdits.callAt(source, caret) ?: return null
        val cache = QuarkdownLspFunctionSignatureCache.getInstance(project)
        val signature = cache.getSignature(call.name)
        if (signature == null && change == ArgumentChange.ADD_REQUIRED && file.isPhysical) {
            // A call with no arguments may never be visited by the parameter-hint provider.
            // Never wait for the language server in the intention pass.
            val now = System.nanoTime()
            val last = file.getUserData(lastRequest)
            if (last == null || last.first != call.name || now - last.second > TimeUnit.SECONDS.toNanos(5)) {
                file.putUserData(lastRequest, call.name to now)
                cache.requestSignatures(listOf(call.name), file)
            }
        }
        return CallEdits.plan(source.text, call, caret, change, signature)
    }

    override fun invoke(project: Project, editor: Editor, file: PsiFile) {
        val edit = plan(project, editor, file) ?: return
        editor.document.replaceString(edit.start, edit.end, edit.replacement)
        editor.caretModel.moveToOffset(edit.caret)
    }

    private companion object {
        val lastRequest = Key.create<Pair<String, Long>>("quarkdown.intention.request")
    }
}

internal class NameArgumentsIntention : ArgumentIntention(ArgumentChange.NAME)
internal class PositionalArgumentsIntention : ArgumentIntention(ArgumentChange.POSITIONAL)
internal class ExpandArgumentsIntention : ArgumentIntention(ArgumentChange.EXPAND)
internal class CollapseArgumentsIntention : ArgumentIntention(ArgumentChange.COLLAPSE)
internal class AddRequiredArgumentsIntention : ArgumentIntention(ArgumentChange.ADD_REQUIRED)
