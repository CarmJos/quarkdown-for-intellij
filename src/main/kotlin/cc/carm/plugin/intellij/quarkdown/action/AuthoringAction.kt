package cc.carm.plugin.intellij.quarkdown.action

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.EDT
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.annotations.Nls
import javax.swing.Icon

/** Keep editor and project references in the invocation, never in an application-wide action. */
internal abstract class AuthoringAction(@Nls name: String, icon: Icon? = null) :
    DumbAwareAction(name, null, icon) {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val editor = e.getData(CommonDataKeys.EDITOR)
        e.presentation.isEnabledAndVisible = editor != null && !editor.isDisposed && !editor.isViewer &&
            editor.project != null && FileDocumentManager.getInstance().getFile(editor.document)?.fileType is QuarkdownFileType
    }

    final override fun actionPerformed(e: AnActionEvent) {
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return
        val project = editor.project ?: return
        val file = FileDocumentManager.getInstance().getFile(editor.document) ?: return
        if (file.fileType is QuarkdownFileType && !editor.isDisposed && !editor.isViewer) perform(project, editor, file)
    }

    protected abstract fun perform(project: Project, editor: Editor, file: VirtualFile)
}

/** Project lifetime for background operations that return to the editor. */
@Service(Service.Level.PROJECT)
internal class AuthoringTasks(private val scope: CoroutineScope) {
    fun launch(block: suspend CoroutineScope.() -> Unit): Job = scope.launch(Dispatchers.EDT, block = block)
}

internal fun Project.authoringTask(block: suspend CoroutineScope.() -> Unit) = service<AuthoringTasks>().launch(block)

internal fun Project.editorMessage(@Nls content: String, type: NotificationType = NotificationType.WARNING) {
    if (!isDisposed) NotificationGroupManager.getInstance().getNotificationGroup("Quarkdown")
        .createNotification(content, type).notify(this)
}

/**
 * Quarkdown can parse a block inserted right after a table caption as more caption text.
 * Reuse blank lines on both sides of the insertion without consuming any existing whitespace.
 */
internal fun blockGap(source: CharSequence, offset: Int, before: Boolean): String {
    val step = if (before) -1 else 1
    val first = if (before) offset - 1 else offset
    if (first !in source.indices) return ""
    var i = first
    var breaks = 0
    while (i in source.indices && breaks < 2) {
        when (source[i]) {
            '\n' -> breaks++
            ' ', '\t' -> Unit
            else -> return "\n".repeat(2 - breaks)
        }
        i += step
    }
    // Even on a whitespace-only line, keep a new block at column zero.
    return if (source[first] == '\n') "" else "\n"
}

/** An asynchronous chooser must not overwrite a selection made after it opened. */
internal class EditorInsertion(val editor: Editor) {
    private val document = editor.document
    private val stamp = document.modificationStamp
    val start = editor.selectionModel.selectionStart
    val end = editor.selectionModel.selectionEnd

    val isCurrent: Boolean
        get() = !editor.isDisposed && editor.document === document && stamp == document.modificationStamp &&
            editor.selectionModel.selectionStart == start && editor.selectionModel.selectionEnd == end

    fun replace(@Nls command: String, text: String, block: Boolean = false, caret: Int = text.length): Boolean {
        val project = editor.project ?: return false
        if (!isCurrent || editor.isViewer) {
            project.editorMessage(message("qd.edit.stale"))
            return false
        }
        val source = document.charsSequence
        val before = if (block) blockGap(source, start, before = true) else ""
        val after = if (block) blockGap(source, end, before = false) else ""
        var written = false
        val file = PsiDocumentManager.getInstance(project).getPsiFile(document) ?: return false
        WriteCommandAction.writeCommandAction(file).withName(command).run<RuntimeException> {
            if (!isCurrent) return@run
            document.replaceString(start, end, before + text + after)
            editor.selectionModel.removeSelection()
            editor.caretModel.moveToOffset(start + before.length + caret.coerceIn(0, text.length))
            written = true
        }
        return written
    }
}
