package cc.carm.plugin.intellij.quarkdown.book

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.action.AuthoringAction
import cc.carm.plugin.intellij.quarkdown.action.EditorInsertion
import cc.carm.plugin.intellij.quarkdown.action.authoringTask
import cc.carm.plugin.intellij.quarkdown.action.editorMessage
import cc.carm.plugin.intellij.quarkdown.lang.format.SourceChange
import com.intellij.openapi.application.readAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.ScrollType
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.miginfocom.swing.MigLayout
import org.jetbrains.annotations.Nls
import java.io.IOException
import javax.swing.JComponent
import javax.swing.JPanel

internal object ChapterWriter {
    fun move(project: Project, page: BookPage, item: BookElement, target: BookElement) {
        val move = SectionEdits.move(page, item, target) ?: return
        val file = BookService.get(project).current.files[page.path]?.takeIf { it.isValid } ?: return
        OpenFileDescriptor(project, file, item.start).navigate(true)
        val editor = FileEditorManager.getInstance(project).selectedTextEditor ?: return
        if (apply(editor, page, move.change, message("qd.chapter.move"))) {
            editor.caretModel.moveToOffset(move.caret)
            editor.scrollingModel.scrollToCaret(ScrollType.MAKE_VISIBLE)
        }
    }

    fun apply(
        editor: Editor,
        page: BookPage,
        change: SourceChange,
        @Nls name: String,
        create: (() -> Unit)? = null,
    ): Boolean {
        val project = editor.project ?: return false
        val doc = editor.document
        if (editor.isDisposed || editor.isViewer || doc.text != page.text ||
            FileDocumentManager.getInstance().getFile(doc)?.path != page.path) {
            project.editorMessage(message("qd.edit.stale"))
            return false
        }
        val psi = PsiDocumentManager.getInstance(project).getPsiFile(doc) ?: return false
        var applied = false
        try {
            val action = WriteCommandAction.writeCommandAction(psi).withName(name)
            if (create != null) action.withGlobalUndo()
            action.run<IOException> {
                // Create and populate first. A name collision or I/O error must leave the original intact.
                create?.invoke()
                doc.replaceString(change.start, change.end, change.value)
                editor.caretModel.moveToOffset(change.start)
                editor.selectionModel.removeSelection()
                applied = true
            }
        } catch (e: IOException) {
            project.editorMessage(message("qd.chapter.error", e.localizedMessage.orEmpty()))
        }
        return applied
    }
}

internal class ExtractChapterAction : AuthoringAction(message("qd.chapter.extract")) {
    override fun perform(project: Project, editor: Editor, file: VirtualFile) {
        val target = EditorInsertion(editor)
        val parent = file.parent ?: return
        val page = BookPage(file.path, editor.document.text)
        val heading = SectionEdits.at(page, target.start) ?: return project.editorMessage(message("qd.chapter.noHeading"))
        val dialog = ExtractChapterDialog(project, parent, heading)
        if (!dialog.showAndGet()) return
        if (!target.isCurrent) return project.editorMessage(message("qd.edit.stale"))
        val relative = dialog.relative
        val path = BookPaths.resolve(page.path, relative) ?: return
        val plan = SectionEdits.extract(page, heading, path) ?: return
        ChapterWriter.apply(editor, page, plan.replacement, message("qd.chapter.extract.title")) {
            val dir = relative.substringBeforeLast('/', "")
            val folder = if (dir.isEmpty()) parent else VfsUtil.createDirectoryIfMissing(parent, dir)
            if (folder == null) throw IOException(message("qd.chapter.invalid"))
            val name = relative.substringAfterLast('/')
            if (folder.findChild(name) != null) throw IOException(message("qd.chapter.exists"))
            val child = folder.createChildData(this, name)
            VfsUtil.saveText(child, plan.content)
        }
    }
}

internal class InlineChapterAction : AuthoringAction(message("qd.chapter.inline")) {
    override fun perform(project: Project, editor: Editor, file: VirtualFile) {
        val target = EditorInsertion(editor)
        val page = BookPage(file.path, editor.document.text)
        val link = SectionEdits.standaloneInclude(page, target.start)
            ?: return project.editorMessage(message("qd.chapter.noInclude"))
        val books = BookService.get(project)
        val path = link.target(page.path) ?: return
        val child = books.current.files[path]?.takeIf { it.isValid && it != file }
            ?: return project.editorMessage(message("qd.chapter.unavailable"))
        project.authoringTask {
            val document = readAction { FileDocumentManager.getInstance().getDocument(child) }
                ?: return@authoringTask project.editorMessage(message("qd.chapter.unavailable"))
            val childStamp = document.modificationStamp
            val text = document.text
            val edit = withContext(Dispatchers.Default) { SectionEdits.inline(page, target.start, BookPage(path, text)) }
                ?: return@authoringTask project.editorMessage(message("qd.chapter.unavailable"))
            if (!confirm(project, link.path, document)) return@authoringTask
            if (!target.isCurrent || !child.isValid || childStamp != document.modificationStamp || child.path != path) {
                return@authoringTask project.editorMessage(message("qd.edit.stale"))
            }
            ChapterWriter.apply(editor, page, edit, message("qd.chapter.inline.title"))
        }
    }

    private fun confirm(project: Project, path: String, document: Document) = object : DialogWrapper(project) {
        init {
            title = message("qd.chapter.inline.title")
            setOKButtonText(message("qd.chapter.inline.ok"))
            init()
        }

        override fun createCenterPanel() = JPanel(MigLayout("insets 0, wrap 1, fillx", "[grow,fill]")).apply {
            add(JBLabel(message("qd.chapter.inline.info", path, document.lineCount)))
            add(JBLabel(message("qd.chapter.keep")))
            val excerpt = document.text.take(1600)
            add(JBScrollPane(JBTextArea(if (excerpt.length < document.textLength) "$excerpt…" else excerpt).apply {
                isEditable = false
                lineWrap = true
                wrapStyleWord = true
                border = JBUI.Borders.empty(8)
                caretPosition = 0
            }), "width 320:420, height 100:172:220, gaptop 6")
        }
    }.showAndGet()
}

private class ExtractChapterDialog(
    project: Project,
    private val parentDir: VirtualFile,
    heading: BookElement,
) : DialogWrapper(project) {
    private val path = JBTextField("chapters/${heading.anchor.take(70).ifBlank { "chapter" }}.qd")
    val relative: String get() = path.text.trim().replace('\\', '/')

    init {
        title = message("qd.chapter.extract.title")
        setOKButtonText(message("qd.chapter.extract.ok"))
        init()
        path.select(path.text.lastIndexOf('/') + 1, path.text.lastIndexOf('.'))
    }

    override fun getPreferredFocusedComponent() = path

    override fun doValidate(): ValidationInfo? {
        val value = relative
        if (!value.endsWith(".qd", true) || value.split('/').any { part ->
                part.isBlank() || part.trim() != part || part.endsWith('.') || part.equals(".qd", true) ||
                    part.any { it in "<>:\"|?*{}#" || it.isISOControl() }
            }) return ValidationInfo(message("qd.chapter.invalid"), path)
        if (parentDir.findFileByRelativePath(value) != null) return ValidationInfo(message("qd.chapter.exists"), path)
        return null
    }

    override fun createCenterPanel(): JComponent = JPanel(MigLayout("insets 0, wrap 1, fillx", "[grow,fill]")).apply {
        add(JBLabel(message("qd.chapter.path")).apply { labelFor = path })
        add(path, "width 320:420")
        add(JBLabel(message("qd.chapter.extract.info")))
    }
}
