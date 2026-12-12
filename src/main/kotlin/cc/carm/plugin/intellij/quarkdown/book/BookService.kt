package cc.carm.plugin.intellij.quarkdown.book

import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import cc.carm.plugin.intellij.quarkdown.settings.QuarkdownSettings
import cc.carm.plugin.intellij.quarkdown.lang.refreshHighlighting
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.openapi.application.smartReadAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.psi.PsiManager
import com.intellij.psi.search.FileTypeIndex
import com.intellij.psi.search.GlobalSearchScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** VFS preserves CRLF (and mixed endings). PSI and editor offsets always use LF. */
internal fun storedSource(file: VirtualFile): String = StringUtil.convertLineSeparators(VfsUtilCore.loadText(file))

internal data class BibFile(
    val file: VirtualFile,
    val stamp: Long,
    val fromEditor: Boolean,
    val entries: List<BibEntry>,
)

internal data class BookSnapshot(
    val graph: BookGraph = BookGraph.EMPTY,
    val files: Map<String, VirtualFile> = emptyMap(),
    val preferred: String? = null,
    val follow: Boolean = true,
    val revision: Long = 0L,
    val bibliographies: Map<String, BibFile> = emptyMap(),
) {
    fun entries(path: String): List<BibEntry> =
        scope(path).flatMap { page ->
            page.links.filter { it.kind == LinkKind.BIBLIOGRAPHY }.mapNotNull { it.target(page.path) }
        }.distinct().flatMap { bibliographies[it]?.entries.orEmpty() }

    fun selection(path: String): BookSelection =
        if (follow) graph.select(path, preferred) else BookSelection(path, emptyList(), false)

    fun main(file: VirtualFile): VirtualFile =
        files[selection(file.path).main]?.takeIf { it.isValid && it.fileType is QuarkdownFileType } ?: file

    fun scope(path: String, subdocuments: Boolean = false): List<BookPage> =
        graph.order(graph.select(path, preferred).main, subdocuments)
}

/**
 * The editor, preview and tools read an immutable snapshot. Index lookup, file reads
 * and parsing run off the EDT. Unchanged chapters are reused between typing bursts.
 */
@Service(Service.Level.PROJECT)
internal class BookService(private val project: Project, private val scope: CoroutineScope) : Disposable {
    private data class CachedPage(val stamp: Long, val fromEditor: Boolean, val page: BookPage)
    private val requests = MutableStateFlow(1L)
    private val snapshots = MutableStateFlow(BookSnapshot())
    private var cache = emptyMap<String, CachedPage>()
    val current: BookSnapshot get() = snapshots.value
    private val settings get() = QuarkdownSettings.getInstance(project).state

    init {
        EditorFactory.getInstance().eventMulticaster.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                val file = FileDocumentManager.getInstance().getFile(event.document) ?: return
                if (file.path in current.files || file.fileType is QuarkdownFileType || file.extension.equals("bib", true)) {
                    refresh()
                }
            }
        }, this)
        ApplicationManager.getApplication().messageBus.connect(this).subscribe(
            VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
                override fun after(events: List<VFileEvent>) {
                    if (events.any { event ->
                            event.path in current.files || event.path.substringAfterLast('.').lowercase() in watched ||
                                event.file?.isDirectory == true && current.files.keys.any { it.startsWith(event.path + "/") }
                        }) refresh()
                }
            },
        )
        scope.launch(Dispatchers.Default) {
            requests.collectLatest { revision ->
                if (revision > 1) delay(240)
                val (graph, files) = readProject()
                currentCoroutineContext().ensureActive()
                val bibs = readBibliographies(graph, files)
                currentCoroutineContext().ensureActive()
                val refreshCitations = bibs != current.bibliographies ||
                    bibs.isNotEmpty() && graph.pages.any { (path, page) ->
                        val old = current.graph.pages[path]
                        old !== page && old?.links != page.links
                    }
                snapshots.value = BookSnapshot(graph, files, preferredPath(), settings.followMainDocument, revision, bibs)
                if (refreshCitations) {
                    val open = withContext(Dispatchers.EDT) { FileEditorManager.getInstance(project).openFiles }
                    for (file in open) {
                        val page = graph.pages[file.path] ?: continue
                        if (page.citations.isEmpty()) continue
                        readAction {
                            if (file.isValid) PsiManager.getInstance(project).findFile(file)?.let {
                                refreshHighlighting(it, "quarkdown bibliography changed")
                            }
                        }
                    }
                }
            }
        }
    }

    fun refresh() { requests.update { it + 1 } }

    fun listen(parent: Disposable, block: (BookSnapshot) -> Unit) {
        val job = scope.launch(Dispatchers.EDT) { snapshots.collect { block(it) } }
        Disposer.register(parent, Disposable { job.cancel() })
    }

    fun chooseMain(file: VirtualFile?) {
        settings.mainDocument = file?.let { pathInProject(it.path) }
        settings.followMainDocument = true
        snapshots.update { it.copy(preferred = preferredPath(), follow = true) }
    }

    fun followMain(enabled: Boolean) {
        settings.followMainDocument = enabled
        snapshots.update { it.copy(follow = enabled) }
    }

    fun pathInProject(path: String): String = project.basePath?.let { path.removePrefix("$it/") } ?: path

    private fun preferredPath(): String? {
        val value = settings.mainDocument ?: return null
        val base = project.basePath ?: return value
        return BookPaths.resolve("$base/main.qd", value)
    }

    internal suspend fun readProject(): Pair<BookGraph, Map<String, VirtualFile>> {
        val indexed = smartReadAction(project) {
            FileTypeIndex.getFiles(QuarkdownFileType.INSTANCE, GlobalSearchScope.projectScope(project))
                .filter { it.isValid }.sortedBy { it.path }
        }
        val queue = ArrayDeque(indexed)
        val pages = linkedMapOf<String, CachedPage>()
        val files = linkedMapOf<String, VirtualFile>()
        var remaining = MAX_TOTAL_CHARS
        var incomplete = false
        while (queue.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val file = queue.removeFirst()
            val path = file.path
            if (path in files) continue
            val page = readPage(file, path, minOf(MAX_PAGE_CHARS, remaining))
            if (page == null) {
                incomplete = true
                continue
            }
            remaining -= page.page.text.length
            files[path] = file
            pages[path] = page
            // Markdown is a valid subdocument. Only follow explicitly linked files
            // within project content instead of indexing all Markdown in the project.
            for (link in page.page.links) {
                if (!link.isSource || !link.path.endsWith(".md", true)) continue
                val target = readAction {
                    val parent = file.parent ?: return@readAction null
                    val child = parent.findFileByRelativePath(link.path.replace('\\', '/').replace("%20", " "))
                    child?.takeIf { it.isValid && !it.isDirectory && ProjectFileIndex.getInstance(project).isInContent(it) }
                }
                if (target != null && target.path !in files) queue.add(target)
            }
        }
        cache = pages
        return BookGraph(pages.mapValues { it.value.page }, incomplete) to files
    }

    private suspend fun readBibliographies(graph: BookGraph, files: Map<String, VirtualFile>): Map<String, BibFile> {
        val result = linkedMapOf<String, BibFile>()
        val previous = current.bibliographies
        var remaining = MAX_TOTAL_CHARS.toLong()
        for (page in graph.pages.values) {
            val owner = files[page.path] ?: continue
            for (link in page.links) {
                if (link.kind != LinkKind.BIBLIOGRAPHY || !link.path.endsWith(".bib", true)) continue
                val path = link.target(page.path) ?: continue
                if (path in result) continue
                currentCoroutineContext().ensureActive()
                val data = try {
                    readAction {
                        val file = owner.fileSystem.findFileByPath(path) ?: return@readAction null
                        if (!file.isValid || file.isDirectory || file.length > minOf(remaining, MAX_PAGE_CHARS * 2L) ||
                            !ProjectFileIndex.getInstance(project).isInContent(file)) return@readAction null
                        val document = FileDocumentManager.getInstance().getCachedDocument(file)
                        val stamp = document?.modificationStamp ?: file.modificationStamp
                        val old = previous[path]
                        if (old != null && old.file == file && old.stamp == stamp && old.fromEditor == (document != null)) {
                            return@readAction old to null
                        }
                        BibFile(file, stamp, document != null, emptyList()) to (document?.text ?: storedSource(file))
                    }
                } catch (e: IOException) {
                    Logger.getInstance(BookService::class.java).debug("Cannot read bibliography $path", e)
                    null
                } ?: continue
                val (file, text) = data
                remaining -= file.file.length
                result[path] = if (text == null) file else file.copy(entries = Bibliography.parse(path, text))
            }
        }
        return result
    }

    private suspend fun readPage(file: VirtualFile, path: String, limit: Int): CachedPage? {
        var reused: CachedPage? = null
        val data = try {
            readAction {
                if (!file.isValid || file.isDirectory || file.length > MAX_PAGE_CHARS * 4L) return@readAction null
                val document = FileDocumentManager.getInstance().getCachedDocument(file)
                val stamp = document?.modificationStamp ?: file.modificationStamp
                val old = cache[path]
                if (old != null && old.fromEditor == (document != null) && old.stamp == stamp &&
                    old.page.text.length <= limit) {
                    reused = old
                    return@readAction null
                }
                val text = document?.text ?: storedSource(file)
                if (text.length > limit) return@readAction null
                Triple(stamp, document != null, text)
            }
        } catch (e: IOException) {
            Logger.getInstance(BookService::class.java).debug("Cannot read $path", e)
            null
        }
        return data?.let { CachedPage(it.first, it.second, BookPage(path, it.third)) } ?: reused
    }

    override fun dispose() = Unit

    companion object {
        private const val MAX_PAGE_CHARS = 4_000_000
        private const val MAX_TOTAL_CHARS = 32_000_000
        private val watched = setOf("qd", "md", "bib", "json", "yml", "yaml", "ris", "css", "csv", "tsv",
            "png", "jpg", "jpeg", "bmp", "svg", "gif", "avif", "webp") + DocumentLinks.fontExtensions
        fun get(project: Project): BookService = project.service()
    }
}
