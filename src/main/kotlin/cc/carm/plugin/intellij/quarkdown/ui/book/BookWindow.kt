package cc.carm.plugin.intellij.quarkdown.ui.book

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import cc.carm.plugin.intellij.quarkdown.QuarkdownIcons
import cc.carm.plugin.intellij.quarkdown.action.authoringTask
import cc.carm.plugin.intellij.quarkdown.book.BookPage
import cc.carm.plugin.intellij.quarkdown.book.BookSelection
import cc.carm.plugin.intellij.quarkdown.book.BookService
import cc.carm.plugin.intellij.quarkdown.book.BookSnapshot
import cc.carm.plugin.intellij.quarkdown.book.SlideDeck
import cc.carm.plugin.intellij.quarkdown.book.WordStats
import cc.carm.plugin.intellij.quarkdown.lang.reference.QuarkdownReferenceLabelResolver.Kind
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.SearchTextField
import com.intellij.ui.content.ContentFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import org.jetbrains.annotations.Nls
import java.awt.BorderLayout
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.text.JTextComponent

internal const val BOOK_WINDOW = "Quarkdown Book"

internal class BookWindowFactory : ToolWindowFactory {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val reports = BookReportReader(project)
        val tabs = listOf<BookTab>(
            OutlineTab(project),
            ChecksTab(project, reports),
            ResourcesTab(project, reports),
            StatisticsTab(project),
            SlidesTab(project),
        )
        val contents = toolWindow.contentManager
        for (tab in tabs) {
            val content = ContentFactory.getInstance().createContent(tab, tab.title, false)
            content.setDisposer(tab)
            contents.addContent(content)
        }
        val workspace = BookWorkspace(project, tabs)
        Disposer.register(toolWindow.disposable, workspace)
    }
}

internal class OpenBookAction : DumbAwareAction(message("qd.book.open"), null, QuarkdownIcons.FILE) {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        ToolWindowManager.getInstance(project).getToolWindow(BOOK_WINDOW)?.activate(null)
    }
}

/** One computation per document revision, shared by all tool window tabs. */
internal data class BookView(
    val snapshot: BookSnapshot,
    val current: String?,
    val selection: BookSelection?,
    val chapters: List<BookPage>,
    val documents: List<BookPage>,
    val stats: WordStats,
    val deck: SlideDeck?,
) {
    val main get() = selection?.main
    val graph get() = snapshot.graph

    companion object {
        fun create(snapshot: BookSnapshot, current: String?): BookView {
            val selection = current?.let(snapshot::selection)
            val chapters = selection?.let { snapshot.graph.order(it.main) }.orEmpty()
            val documents = selection?.let { snapshot.graph.order(it.main, subdocuments = true) }.orEmpty()
            documents.forEach { it.outline }
            chapters.forEach { it.sections }
            val stats = chapters.fold(WordStats()) { sum, page -> sum + page.stats }
            val deck = selection?.let { SlideDeck.create(snapshot.graph, it.main) }
            return BookView(snapshot, current, selection, chapters, documents, stats, deck)
        }
    }
}

private class BookWorkspace(private val project: Project, private val tabs: List<BookTab>) : Disposable {
    private val books = BookService.get(project)
    private var active = FileEditorManager.getInstance(project).selectedFiles.firstOrNull { it.fileType is QuarkdownFileType }
    private var update: Job? = null

    init {
        books.listen(this) { refresh() }
        project.messageBus.connect(this).subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER,
            object : FileEditorManagerListener {
                override fun selectionChanged(event: FileEditorManagerEvent) {
                    val file = event.newFile
                    if (file != null && file.fileType is QuarkdownFileType) {
                        active = file
                        refresh()
                    }
                }
            })
    }

    private fun refresh() {
        update?.cancel()
        val snapshot = books.current
        val current = active?.takeIf { it.isValid }?.path ?: snapshot.preferred ?: snapshot.files.keys.firstOrNull()
        update = project.authoringTask {
            val next = withContext(Dispatchers.Default) { BookView.create(snapshot, current) }
            tabs.forEach { it.accept(next) }
        }
    }

    override fun dispose() { update?.cancel() }
}

internal abstract class BookTab(val project: Project, @Nls val title: String) : JPanel(BorderLayout()), Disposable {
    protected val books = BookService.get(project)
    protected var view = BookView.create(BookSnapshot(), null)
        private set

    fun accept(next: BookView) {
        view = next
        render()
    }

    protected abstract fun render()
    protected fun open(path: String, offset: Int, focus: Boolean = true) {
        val file = view.snapshot.files[path]?.takeIf { it.isValid } ?: return
        OpenFileDescriptor(project, file, offset).navigate(focus)
    }

    protected fun toolbar(place: String, vararg actions: AnAction): JComponent =
        ActionManager.getInstance().createActionToolbar(place, DefaultActionGroup(*actions), true).apply {
            targetComponent = this@BookTab
        }.component

    override fun dispose() = Unit
}

internal fun bookAction(@Nls text: String, icon: Icon, enabled: () -> Boolean = { true }, perform: () -> Unit): AnAction =
    object : DumbAwareAction(text, null, icon) {
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
        override fun update(e: AnActionEvent) { e.presentation.isEnabled = enabled() }
        override fun actionPerformed(e: AnActionEvent) { if (enabled()) perform() }
    }

/** Keep search help available to assistive tools even when the full prompt cannot fit in the dock. */
internal fun bookSearch(@Nls hint: String): SearchTextField = object : SearchTextField(false) {
    private val short = message("qd.book.search")

    init {
        textEditor.accessibleContext.accessibleName = hint
        textEditor.toolTipText = hint
        textEditor.emptyText.text = short
    }

    override fun doLayout() {
        super.doLayout()
        val field = textEditor
        val space = field.width - field.insets.left - field.insets.right
        val prompt = if (space >= field.getFontMetrics(field.font).stringWidth(hint)) hint else short
        if (field.emptyText.text != prompt) field.emptyText.text = prompt
    }
}

internal fun JTextComponent.onTextChanged(block: () -> Unit) {
    document.addDocumentListener(object : DocumentListener {
        override fun insertUpdate(e: DocumentEvent) = block()
        override fun removeUpdate(e: DocumentEvent) = block()
        override fun changedUpdate(e: DocumentEvent) = block()
    })
}

internal val Kind.icon: Icon get() = when (this) {
    Kind.SECTION -> QuarkdownIcons.HEADING_MARKER
    Kind.FIGURE -> QuarkdownIcons.IMAGE_MARKER
    Kind.TABLE -> QuarkdownIcons.TABLE_MARKER
    Kind.CODE -> QuarkdownIcons.CODE_MARKER
    Kind.EQUATION -> QuarkdownIcons.EQUATION_MARKER
}
