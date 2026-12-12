package cc.carm.plugin.intellij.quarkdown.book

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.action.AuthoringAction
import cc.carm.plugin.intellij.quarkdown.action.editorMessage
import com.intellij.notification.NotificationType
import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile

internal class AuthoringGroup : DefaultActionGroup("Quarkdown", true) {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.getData(CommonDataKeys.VIRTUAL_FILE)?.fileType is QuarkdownFileType &&
            e.getData(CommonDataKeys.EDITOR)?.isViewer == false
    }
}

internal class MainDocumentGroup : DefaultActionGroup(message("qd.book.main"), true) {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
}

internal class SetMainDocumentAction : AuthoringAction(message("qd.book.setMain")) {
    override fun perform(project: Project, editor: Editor, file: VirtualFile) {
        val books = BookService.get(project)
        books.chooseMain(file)
        project.editorMessage(message("qd.book.chosen", books.pathInProject(file.path)), NotificationType.INFORMATION)
    }
}

internal class AutoMainDocumentAction : AuthoringAction(message("qd.book.auto")) {
    override fun perform(project: Project, editor: Editor, file: VirtualFile) {
        BookService.get(project).chooseMain(null)
        project.editorMessage(message("qd.book.auto.enabled"), NotificationType.INFORMATION)
    }
}

internal class FollowEditorAction : AuthoringAction(message("qd.book.followEditor")) {
    override fun perform(project: Project, editor: Editor, file: VirtualFile) {
        BookService.get(project).followMain(false)
        project.editorMessage(message("qd.book.follow.enabled"), NotificationType.INFORMATION)
    }
}
