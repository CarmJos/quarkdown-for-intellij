package cc.carm.plugin.intellij.quarkdown.project

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.action.AuthoringAction
import cc.carm.plugin.intellij.quarkdown.action.authoringTask
import cc.carm.plugin.intellij.quarkdown.action.editorMessage
import cc.carm.plugin.intellij.quarkdown.book.BookService
import com.intellij.openapi.application.readAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class PageSetupAction : AuthoringAction(message("qd.page.action")) {
    override fun perform(project: Project, editor: Editor, file: VirtualFile) {
        val main = BookService.get(project).current.main(file)
        project.authoringTask {
            val doc = readAction { FileDocumentManager.getInstance().getDocument(main) } ?: return@authoringTask
            val stamp = doc.modificationStamp
            val original = doc.immutableCharSequence
            val form = withContext(Dispatchers.Default) { PageSource(original.toString()) }
            if (editor.isDisposed || !main.isValid) return@authoringTask
            val path = main.parent?.let { it.name + "/" + main.name } ?: main.name
            val dialog = PageSetupDialog(project, form, path)
            if (!dialog.showAndGet()) return@authoringTask
            val changes = form.changes(dialog.values)
            if (changes.isEmpty()) return@authoringTask
            if (!main.isValid || stamp != doc.modificationStamp) {
                return@authoringTask project.editorMessage(message("qd.edit.stale"))
            }
            if (main != file) OpenFileDescriptor(project, main).navigate(true)
            val psi = PsiDocumentManager.getInstance(project).getPsiFile(doc) ?: return@authoringTask
            WriteCommandAction.writeCommandAction(psi).withName(message("qd.page.apply")).run<RuntimeException> {
                if (stamp != doc.modificationStamp) return@run
                for (change in changes) doc.replaceString(change.start, change.end, change.value)
            }
        }
    }
}
