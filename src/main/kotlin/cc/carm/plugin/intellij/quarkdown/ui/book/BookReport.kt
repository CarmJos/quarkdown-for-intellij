package cc.carm.plugin.intellij.quarkdown.ui.book

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.action.authoringTask
import cc.carm.plugin.intellij.quarkdown.action.editorMessage
import cc.carm.plugin.intellij.quarkdown.book.BookPage
import cc.carm.plugin.intellij.quarkdown.book.BookPaths
import cc.carm.plugin.intellij.quarkdown.book.BookResources
import cc.carm.plugin.intellij.quarkdown.book.DocumentHealth
import cc.carm.plugin.intellij.quarkdown.book.DocumentLink
import cc.carm.plugin.intellij.quarkdown.book.Finding
import cc.carm.plugin.intellij.quarkdown.book.ResourceFile
import cc.carm.plugin.intellij.quarkdown.book.ResourceKind
import cc.carm.plugin.intellij.quarkdown.lang.format.SourceChange
import com.intellij.icons.AllIcons
import com.intellij.openapi.application.readAction
import com.intellij.openapi.application.smartReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.vfs.VFileProperty
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiDocumentManager
import com.intellij.ui.SearchTextField
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.miginfocom.swing.MigLayout
import org.jetbrains.annotations.Nls
import java.awt.event.HierarchyEvent
import javax.swing.JComboBox
import javax.swing.JPanel

internal data class BookReport(
    val source: BookView,
    val resources: BookResources,
    val files: Map<String, VirtualFile>,
    val findings: List<Finding>,
    val locations: Map<String, IntArray>,
    val labels: List<String>,
) {
    fun location(path: String, offset: Int): String {
        val index = locations[path]?.binarySearch(offset)
        val name = BookPaths.relative(resources.main, path)
        return if (index == null) name else name + ":" + if (index < 0) -index - 1 else index + 1
    }
}

/** Shared by the two tabs. Scan the local book folder only when a report is visible.
 * A text edit can change references without changing the inventory of project files. */
internal class BookReportReader(private val project: Project) {
    private data class Directory(
        val root: VirtualFile,
        val revision: Long,
        val files: Map<String, VirtualFile>,
        val incomplete: Boolean,
    )

    @Volatile private var directory: Directory? = null

    suspend fun read(view: BookView): BookReport? {
        val main = view.main ?: return null
        val source = view.snapshot.files[main] ?: return null
        val folder = source.parent ?: return null
        val revision = VirtualFileManager.getInstance().structureModificationCount
        val cached = directory?.takeIf { it.root == folder && it.revision == revision } ?: smartReadAction(project) {
            val index = ProjectFileIndex.getInstance(project)
            val result = linkedMapOf<String, VirtualFile>()
            val ignored = setOf("build", "dist", "out", "output", "target", "node_modules", "vendor")
            var count = 0
            val complete = index.iterateContentUnderDirectory(folder, { file ->
                ProgressManager.checkCanceled()
                if (!file.isDirectory && ResourceKind.of(file.name) != ResourceKind.FILE) result[file.path] = file
                ++count < 20_000
            }, { file ->
                file == folder || !file.name.startsWith('.') && !file.`is`(VFileProperty.SYMLINK) &&
                    (!file.isDirectory || file.name !in ignored)
            })
            Directory(folder, revision, result, !complete)
        }.also { directory = it }

        val paths = view.documents.flatMapTo(linkedSetOf()) { page ->
            page.links.mapNotNull { it.assetPath(page.path, main) }.filterNot { it in view.graph.pages }
        }
        val files = cached.files.toMutableMap()
        for (chunk in paths.chunked(128)) {
            files.putAll(readAction {
                chunk.mapNotNull { path ->
                    val file = source.fileSystem.findFileByPath(path) ?: return@mapNotNull null
                    if (file.isValid) path to file else null
                }
            })
        }
        val metadata = files.values.filter { it.isValid }.map { ResourceFile(it.path, it.length, it.isDirectory) }
        val resources = BookResources(main, view.graph, metadata, cached.incomplete)
        val issues = DocumentHealth.inspect(view.graph, resources, view.snapshot.bibliographies.mapValues { it.value.entries })
        val locations = view.chapters.associate { page ->
            page.path to buildList {
                add(0)
                page.text.forEachIndexed { i, c -> if (c == '\n') add(i + 1) }
            }.toIntArray()
        }
        val labels = view.chapters.flatMap { DocumentHealth.declarations(it) }.map { it.key }.distinct()
        return BookReport(view, resources, files, issues, locations, labels)
    }
}

internal abstract class ReportTab(
    project: Project,
    @Nls title: String,
    private val reader: BookReportReader,
) : BookTab(project, title) {
    private var pending: Job? = null
    protected var report: BookReport? = null
        private set

    init {
        addHierarchyListener {
            if (it.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) render()
        }
    }

    final override fun render() {
        pending?.cancel()
        if (!isShowing) return
        if (view.main != report?.resources?.main) {
            report = null
            populate()
        }
        val source = view
        pending = project.authoringTask {
            val data = withContext(Dispatchers.Default) { reader.read(source) }
            ensureActive()
            if (view !== source || !isShowing) return@authoringTask
            report = data
            populate()
        }
    }

    protected abstract fun populate()

    // The summary shares its row with just Refresh. A wide filter must not truncate the counts above it.
    protected fun reportHeader(place: String, summary: JBLabel, search: SearchTextField, filter: JComboBox<*>) =
        JPanel(MigLayout("insets 8 10 5 10, fillx, wrap 2, gapx 5", "[grow,fill][]")).apply {
            summary.font = JBUI.Fonts.smallFont()
            add(summary, "span 2, split 2, width 0:210, growx, pushx")
            add(toolbar(place, bookAction(message("qd.outline.refresh"), AllIcons.Actions.Refresh) {
                books.refresh()
            }), "width pref!, wrap")
            add(search, "width 48:155")
            filter.toolTipText = filter.selectedItem?.toString()
            filter.addActionListener { filter.toolTipText = filter.selectedItem?.toString() }
            add(filter, "width 110:pref")
        }

    protected fun go(path: String, offset: Int) {
        val file = view.snapshot.files[path] ?: view.snapshot.bibliographies[path]?.file ?: report?.files?.get(path)
        if (file?.isValid == true) OpenFileDescriptor(project, file, offset).navigate(true)
    }

    protected fun relink(page: BookPage, link: DocumentLink) {
        val owner = view.snapshot.files[page.path] ?: return
        val descriptor = FileChooserDescriptorFactory.singleFile().withTitle(message("qd.asset.relink"))
        val initial = link.assetPath(page.path, view.main ?: page.path)?.let { report?.files?.get(it) }
        FileChooser.chooseFile(descriptor, project, this, initial ?: owner.parent) { chosen ->
            val path = BookPaths.relative(page.path, chosen.path)
            if (path.any { it in "{}\n\r" }) {
                project.editorMessage(message("qd.asset.badPath"))
                return@chooseFile
            }
            val value = if (link.call == null && page.text.getOrNull(link.start - 1) != '<')
                path.replace(" ", "%20").replace("(", "%28").replace(")", "%29") else path
            applyEdit(page, SourceChange(link.start, link.end, value))
        }
    }

    protected fun applyEdit(page: BookPage, change: SourceChange) {
        val file = view.snapshot.files[page.path] ?: return
        val doc = FileDocumentManager.getInstance().getDocument(file) ?: return
        val psi = PsiDocumentManager.getInstance(project).getPsiFile(doc) ?: return
        if (!file.isValid || file.path != page.path || doc.text != page.text) {
            project.editorMessage(message("qd.edit.stale"))
            books.refresh()
            return
        }
        val manager = FileEditorManager.getInstance(project)
        if (manager.selectedTextEditor?.document !== doc) go(page.path, change.start)
        val editor = manager.selectedTextEditor?.takeIf { it.document === doc }
        WriteCommandAction.writeCommandAction(psi).withName(message("qd.check.apply")).run<RuntimeException> {
            if (doc.text != page.text) return@run
            doc.replaceString(change.start, change.end, change.value)
            // The caret belongs to this undo unit. Moving it later makes the first Undo only jump back.
            editor?.selectionModel?.removeSelection()
            editor?.caretModel?.moveToOffset(change.start)
        }
        go(page.path, change.start)
    }

    override fun dispose() { pending?.cancel() }
}
