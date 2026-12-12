package cc.carm.plugin.intellij.quarkdown.lang.list

import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.codeInsight.template.TemplateManager
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Caret
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.actionSystem.EditorActionHandler
import com.intellij.openapi.fileEditor.FileDocumentManager

/** Registered handlers participate in the platform chain and are removed with the plugin. */
internal abstract class ListActionHandler(protected val next: EditorActionHandler) : EditorActionHandler() {
    override fun isEnabledForCaret(editor: Editor, caret: Caret, dataContext: DataContext?) =
        next.isEnabled(editor, caret, dataContext)

    override fun executeInCommand(editor: Editor, dataContext: DataContext?) = next.executeInCommand(editor, dataContext)

    protected fun accepts(editor: Editor) = !editor.isViewer && editor.document.isWritable &&
        editor.caretModel.caretCount == 1 && FileDocumentManager.getInstance().getFile(editor.document)?.fileType is QuarkdownFileType
}

internal open class ListIndentHandler(next: EditorActionHandler) : ListActionHandler(next) {
    protected open val out = false

    override fun doExecute(editor: Editor, caret: Caret?, dataContext: DataContext?) {
        val project = editor.project
        if (project != null && accepts(editor) && !editor.selectionModel.hasSelection() &&
            LookupManager.getActiveLookup(editor) == null && TemplateManager.getInstance(project).getActiveTemplate(editor) == null &&
            ListEditing.item(editor, editor.caretModel.logicalPosition.line) != null
        ) {
            var handled = false
            WriteCommandAction.runWriteCommandAction(project) { handled = ListEditing.shift(editor, out) }
            if (handled) return
        }
        next.execute(editor, caret, dataContext)
    }
}

internal class ListOutdentHandler(next: EditorActionHandler) : ListIndentHandler(next) {
    override val out = true
}

internal class ListDeleteHandler(next: EditorActionHandler) : ListActionHandler(next) {
    override fun doExecute(editor: Editor, caret: Caret?, dataContext: DataContext?) {
        if (!accepts(editor)) return next.execute(editor, caret, dataContext)
        val document = editor.document
        val current = caret ?: editor.caretModel.currentCaret
        val row = document.getLineNumber(current.selectionStart)
        val entry = ListEditing.item(editor, row)
        val lines = document.lineCount
        next.execute(editor, caret, dataContext)
        if (entry?.ordered != true || lines <= document.lineCount || editor.isDisposed || row >= document.lineCount) return
        WriteCommandAction.runWriteCommandAction(editor.project) {
            ListEditing.renumberFollowing(document, row, entry, entry.number!!)
        }
    }
}
