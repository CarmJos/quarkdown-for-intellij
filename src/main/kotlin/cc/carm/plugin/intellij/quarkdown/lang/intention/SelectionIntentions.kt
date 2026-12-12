package cc.carm.plugin.intellij.quarkdown.lang.intention

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import cc.carm.plugin.intellij.quarkdown.action.AuthoringAction
import cc.carm.plugin.intellij.quarkdown.action.EditorInsertion
import cc.carm.plugin.intellij.quarkdown.action.editorMessage
import cc.carm.plugin.intellij.quarkdown.lang.QuarkdownSource
import cc.carm.plugin.intellij.quarkdown.lang.function.SelectionEdits
import cc.carm.plugin.intellij.quarkdown.lang.quarkdownSource
import com.intellij.codeInsight.intention.IntentionAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import net.miginfocom.swing.MigLayout
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

internal abstract class SelectionIntention(private val extract: Boolean) : IntentionAction {
    override fun getText() = message(if (extract) "qd.extract" else "qd.wrap")
    override fun getFamilyName() = text
    override fun startInWriteAction() = false

    override fun isAvailable(project: Project, editor: Editor?, file: PsiFile?) =
        file?.fileType is QuarkdownFileType && editor != null && accepts(editor)

    fun accepts(editor: Editor): Boolean {
        if (editor.isViewer || editor.caretModel.caretCount != 1 || !editor.selectionModel.hasSelection()) return false
        val range = editor.selectionModel
        val source = editor.document.quarkdownSource()
        return if (extract) SelectionEdits.canExtract(source, range.selectionStart, range.selectionEnd)
        else SelectionEdits.canWrap(source, range.selectionStart, range.selectionEnd)
    }

    override fun invoke(project: Project, editor: Editor, file: PsiFile) {
        if (!accepts(editor)) return
        val target = EditorInsertion(editor)
        val source = editor.document.quarkdownSource()
        val selection = source.text.substring(target.start, target.end)
        val count = if (extract) SelectionEdits.occurrences(source, target.start, target.end).size else 1
        val dialog = SelectionDialog(project, source, selection, extract, count)
        if (!dialog.showAndGet()) return
        if (!target.isCurrent) return project.editorMessage(message("qd.edit.stale"))
        val name = dialog.identifier
        if (!extract) {
            target.replace(text, ".$name {$selection}")
            return
        }
        val edits = SelectionEdits.extract(source, target.start, target.end, name, dialog.replaceAll)
        if (edits.isEmpty()) return
        WriteCommandAction.writeCommandAction(file).withName(text).run<RuntimeException> {
            if (!target.isCurrent) return@run
            var caret = target.start + name.length + 1
            for (edit in edits) {
                editor.document.replaceString(edit.start, edit.end, edit.replacement)
                if (edit.start < target.start || edit.start == edit.end) {
                    caret += edit.replacement.length - (edit.end - edit.start)
                }
            }
            editor.selectionModel.removeSelection()
            editor.caretModel.moveToOffset(caret)
        }
    }
}

internal class ExtractVariableIntention : SelectionIntention(true)
internal class WrapFunctionIntention : SelectionIntention(false)

internal abstract class SelectionAction(private val intention: SelectionIntention) : AuthoringAction(intention.text) {
    override fun update(e: AnActionEvent) {
        super.update(e)
        if (e.presentation.isEnabled) {
            e.presentation.isEnabledAndVisible = e.getData(CommonDataKeys.EDITOR)?.let(intention::accepts) == true
        }
    }

    override fun perform(project: Project, editor: Editor, file: VirtualFile) {
        val psi = PsiDocumentManager.getInstance(project).getPsiFile(editor.document) ?: return
        intention.invoke(project, editor, psi)
    }
}

internal class ExtractVariableAction : SelectionAction(ExtractVariableIntention())
internal class WrapFunctionAction : SelectionAction(WrapFunctionIntention())

private class SelectionDialog(
    project: Project,
    private val source: QuarkdownSource,
    selection: String,
    private val extract: Boolean,
    private val count: Int,
) : DialogWrapper(project) {
    private val name = JBTextField(if (extract) "myValue" else "uppercase")
    private val all = JBCheckBox(message("qd.extract.all", count), count > 1)
    private val sample = selection.replace('\n', ' ').let { if (it.length > 55) it.take(54) + "…" else it }
    private val preview = JBTextArea().apply {
        lineWrap = true
        wrapStyleWord = true
        isEditable = false
        isFocusable = false
        border = JBUI.Borders.empty(8)
        rows = if (extract) 3 else 2
        columns = 35
    }
    val identifier: String get() = name.text.trim().removePrefix(".")
    val replaceAll: Boolean get() = extract && all.isSelected

    init {
        title = message(if (extract) "qd.extract.title" else "qd.wrap.title")
        setOKButtonText(message(if (extract) "qd.extract.ok" else "qd.wrap.ok"))
        name.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = refresh()
            override fun removeUpdate(e: DocumentEvent) = refresh()
            override fun changedUpdate(e: DocumentEvent) = refresh()
        })
        refresh()
        init()
        name.selectAll()
    }

    private fun refresh() {
        preview.text = if (extract) ".var {$identifier} {$sample}\n.$identifier" else ".$identifier {$sample}"
    }

    override fun getPreferredFocusedComponent() = name

    override fun doValidate(): ValidationInfo? = when {
        !SelectionEdits.identifier.matches(identifier) -> ValidationInfo(message("qd.selection.invalid"), name)
        extract && SelectionEdits.conflict(source, identifier) -> ValidationInfo(message("qd.extract.duplicate"), name)
        else -> null
    }

    override fun createCenterPanel(): JComponent = JPanel(MigLayout("insets 0, wrap 1, fillx", "[grow,fill]")).apply {
        add(JBLabel(message(if (extract) "qd.extract.name" else "qd.wrap.name")).apply { labelFor = this@SelectionDialog.name })
        add(this@SelectionDialog.name)
        if (extract && count > 1) add(all)
        add(preview, "width 320:380, gaptop 6")
    }
}
