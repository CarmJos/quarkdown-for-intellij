package cc.carm.plugin.intellij.quarkdown.project

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.QuarkdownIcons
import cc.carm.plugin.intellij.quarkdown.action.authoringTask
import cc.carm.plugin.intellij.quarkdown.action.editorMessage
import cc.carm.plugin.intellij.quarkdown.book.BookService
import cc.carm.plugin.intellij.quarkdown.ui.book.BookList
import cc.carm.plugin.intellij.quarkdown.ui.book.BookRow
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.readAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.miginfocom.swing.MigLayout
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.event.DocumentEvent

internal class NewQuarkdownProjectAction : DumbAwareAction(message("qd.project.new"), null, QuarkdownIcons.FILE) {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val selected = e.getData(CommonDataKeys.VIRTUAL_FILE)
        val folder = if (selected?.isDirectory == true) selected else selected?.parent
        project.authoringTask {
            val roots = readAction { ProjectRootManager.getInstance(project).contentRoots.toList() }
            val initial = folder?.takeIf { it.within(roots) } ?: roots.firstOrNull { it.within(roots) }
            val dialog = StarterDialog(project, initial, roots)
            if (!dialog.showAndGet()) return@authoringTask
            val parent = dialog.parentFolder ?: return@authoringTask
            val name = dialog.folderName
            val files = dialog.files
            if (!readAction { parent.isValid && ProjectFileIndex.getInstance(project).isInContent(parent) }) {
                return@authoringTask project.editorMessage(message("qd.project.location"))
            }
            val target = parent.toNioPath().resolve(name)
            if (!withContext(Dispatchers.IO) { Files.notExists(target, LinkOption.NOFOLLOW_LINKS) }) {
                return@authoringTask project.editorMessage(message("qd.project.exists"))
            }
            try {
                val main = WriteCommandAction.writeCommandAction(project)
                    .withName(message("qd.project.create")).withGlobalUndo().compute<VirtualFile, IOException> {
                        if (!parent.within(roots)) throw IOException(message("qd.project.location"))
                        if (parent.findChild(name) != null) throw IOException(message("qd.project.exists"))
                        val root = parent.createChildDirectory(this, name)
                        root.createChildDirectory(this, "assets")
                        for ((path, text) in files) {
                            val sub = path.substringBeforeLast('/', "")
                            val dir = if (sub.isBlank()) root else root.findChild(sub) ?: root.createChildDirectory(this, sub)
                            VfsUtil.saveText(dir.createChildData(this, path.substringAfterLast('/')), text)
                        }
                        checkNotNull(root.findChild("main.qd"))
                    }
                BookService.get(project).refresh()
                OpenFileDescriptor(project, main).navigate(true)
            } catch (e: IOException) {
                project.editorMessage(message("qd.project.failed", e.localizedMessage.orEmpty()))
            }
        }
    }
}

private fun VirtualFile.within(roots: List<VirtualFile>) = isValid && isInLocalFileSystem && isDirectory &&
    isWritable && roots.any { VfsUtilCore.isAncestor(it, this, false) }

private class StarterDialog(
    private val project: Project,
    initial: VirtualFile?,
    private val roots: List<VirtualFile>,
) : DialogWrapper(project) {
    var parentFolder = initial
        private set
    private var selected = Starter.THESIS
    private val templates = BookList<Starter> {
        val icon = when (it) {
            Starter.THESIS -> QuarkdownIcons.EQUATION_MARKER
            Starter.RESUME -> QuarkdownIcons.HEADING_MARKER
            Starter.BOOK -> QuarkdownIcons.FILE
            Starter.SLIDES -> QuarkdownIcons.IMAGE_MARKER
            Starter.DOCS -> QuarkdownIcons.CODE_MARKER
        }
        BookRow(it.title, message("${it.key}.detail"), icon)
    }
    private val parentPath = JBTextField(initial?.presentableUrl.orEmpty()).apply {
        isEditable = false
        toolTipText = text
    }
    private val folder = JBTextField(selected.defaultFolder)
    private val heading = JBTextField(selected.sampleTitle)
    private val author = JBTextField()
    private val fileNames = JPanel(MigLayout("insets 0, gap 18 2, wrap 2", "[grow,fill][grow,fill]"))
    private val preview = PageSketch(sketch())

    val folderName get() = folder.text
    val files get() = selected.generate(heading.text.trim(), author.text.trim())

    init {
        title = message("qd.project.title")
        setOKButtonText(message("qd.project.create"))
        templates.replace(Starter.entries) { a, b -> a == b }
        templates.visibleRowCount = Starter.entries.size
        templates.addListSelectionListener {
            val next = templates.selectedValue ?: return@addListSelectionListener
            if (it.valueIsAdjusting || next == selected) return@addListSelectionListener
            if (folderName == selected.defaultFolder) folder.text = next.defaultFolder
            if (heading.text == selected.sampleTitle) heading.text = next.sampleTitle
            selected = next
            refresh()
        }
        val changed = object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) { preview.value = sketch() }
        }
        author.emptyText.text = message("qd.project.optional")
        author.document.addDocumentListener(changed)
        heading.document.addDocumentListener(changed)
        refresh()
        init()
        isResizable = true
    }

    private fun sketch() = Sketch(heading.text, selected.palette, selected.layout, selected.type, author = author.text)

    private fun refresh() {
        preview.value = sketch()
        fileNames.removeAll()
        val paths = selected.generate(selected.sampleTitle, "").keys + "assets/"
        for (path in paths) fileNames.add(JBLabel(path))
        fileNames.revalidate()
        fileNames.repaint()
    }

    override fun getPreferredFocusedComponent() = templates

    override fun createCenterPanel() = JPanel(MigLayout("insets 0, fill, wrap 2", "[grow,fill]16[grow,fill]", "[grow,fill][]")).apply {
        add(templates.pane, "width 245:275")
        add(preview, "width 205:265")
        add(JPanel(MigLayout("insets 0, fillx, wrap 3", "[][grow,fill][]")).apply {
            fun label(key: String, field: JBTextField) {
                add(JBLabel(message("qd.project.$key")).apply { labelFor = field })
            }
            label("where", parentPath)
            add(parentPath, "width 100:215")
            add(JButton(message("qd.build.browse")).apply {
                addActionListener {
                    FileChooser.chooseFile(FileChooserDescriptorFactory.singleDir(), project, this, parentFolder) { file ->
                        parentFolder = file
                        parentPath.text = file.presentableUrl
                        parentPath.toolTipText = file.presentableUrl
                    }
                }
            })
            label("folder", folder)
            add(folder, "span 2, growx")
            label("name", heading)
            add(heading, "span 2, growx")
            label("author", author)
            add(author, "span 2, growx")
        }, "span 2, gaptop 8")
        add(JPanel(MigLayout("insets 0, fillx", "[]16[grow,fill]")).apply {
            add(JBLabel(message("qd.project.files")), "aligny top")
            add(fileNames, "hmin 62")
        }, "span 2, gaptop 6")
    }

    override fun doValidate(): ValidationInfo? {
        val parent = parentFolder
        return when {
            parent == null || !parent.within(roots) -> ValidationInfo(message("qd.project.location"), parentPath)
            !Starter.validFolder(folderName) -> ValidationInfo(message("qd.project.badFolder"), folder)
            parent.findChild(folderName) != null -> ValidationInfo(message("qd.project.exists"), folder)
            !Starter.validField(heading.text) -> ValidationInfo(message("qd.project.badField"), heading)
            author.text.isNotBlank() && !Starter.validField(author.text) -> ValidationInfo(message("qd.project.badField"), author)
            else -> null
        }
    }
}
