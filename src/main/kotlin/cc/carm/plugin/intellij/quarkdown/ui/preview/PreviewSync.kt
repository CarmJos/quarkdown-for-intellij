package cc.carm.plugin.intellij.quarkdown.ui.preview

import cc.carm.plugin.intellij.quarkdown.action.authoringTask
import cc.carm.plugin.intellij.quarkdown.book.BookService
import cc.carm.plugin.intellij.quarkdown.book.BookSnapshot
import cc.carm.plugin.intellij.quarkdown.lang.preview.PreviewMap
import cc.carm.plugin.intellij.quarkdown.lang.preview.QuarkdownPreviewService
import cc.carm.plugin.intellij.quarkdown.settings.QuarkdownSettings
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.readAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.event.CaretEvent
import com.intellij.openapi.editor.event.CaretListener
import com.intellij.openapi.editor.event.VisibleAreaEvent
import com.intellij.openapi.editor.event.VisibleAreaListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.Disposer
import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.ui.jcef.JBCefBrowserBase
import com.intellij.ui.jcef.JBCefJSQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import java.awt.Point
import java.util.UUID
import javax.swing.Timer

/** One bridge per embedded preview. The external browser never sees this code. */
internal class PreviewSync(
    private val project: Project,
    private val browser: JBCefBrowser,
    private val service: QuarkdownPreviewService,
) : Disposable, CaretListener, VisibleAreaListener, FileEditorManagerListener {
    private val settings = QuarkdownSettings.getInstance(project).state
    private val books = BookService.get(project)
    private val query = JBCefJSQuery.create(browser as JBCefBrowserBase)
    private var closed = false
    private var pending: Job? = null
    private var token = ""
    private var map: PreviewMap? = null
    private var snapshot: BookSnapshot? = null
    private var preferCaret = true
    private val timer = Timer(90) {
        ApplicationManager.getApplication().invokeLater { follow() }
    }.apply { isRepeats = false }

    var enabled: Boolean
        get() = settings.syncPreview
        set(value) {
            if (!value) execute("window.__quarkdownAuthoring?.dispose()")
            settings.syncPreview = value
            reload()
        }

    init {
        Disposer.register(this, query)
        query.addHandler { request ->
            if (request.length <= 48) ApplicationManager.getApplication().invokeLater { navigate(request) }
            null
        }
        val events = EditorFactory.getInstance().eventMulticaster
        events.addCaretListener(this, this)
        events.addVisibleAreaListener(this, this)
        project.messageBus.connect(this).subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER, this)
        books.listen(this) { if (enabled && it !== snapshot) reload() }
    }

    private fun available() = !closed && !project.isDisposed && enabled && !service.builtinPreviewDisabled &&
        service.state == QuarkdownPreviewService.State.RUNNING

    private fun local() = available() &&
        browser.cefBrowser.url?.substringBefore('#')?.trimEnd('/') == service.viewUrl().trimEnd('/')

    private fun execute(script: String) {
        if (local()) browser.cefBrowser.executeJavaScript(script, service.viewUrl(), 0)
    }

    fun reload() {
        pending?.cancel()
        timer.stop()
        token = ""
        map = null
        snapshot = null
        if (!local()) return
        val path = service.previewFile?.path ?: return
        val book = books.current
        if (path !in book.graph.pages) return
        val id = UUID.randomUUID().toString()
        val origin = "http://localhost:${service.port}"
        val queryCall = query.inject("message")
        pending = project.authoringTask {
            val (index, code) = withContext(Dispatchers.Default) {
                val index = PreviewMap(book.graph, path)
                val code = script.replace("__ORIGIN__", origin).replace("__TOKEN__", id)
                    .replace("__QUERY__", queryCall).replace("__ENTRIES__", index.descriptors)
                index to code
            }
            if (!local() || path != service.previewFile?.path || books.current !== book) return@authoringTask
            token = id
            snapshot = book
            map = index
            execute(code)
            schedule(caret = true)
        }
    }

    private fun schedule(caret: Boolean) {
        if (map == null || !available()) return
        preferCaret = caret || (timer.isRunning && preferCaret)
        timer.restart()
    }

    override fun selectionChanged(event: FileEditorManagerEvent) = schedule(caret = true)
    override fun caretPositionChanged(event: CaretEvent) {
        if (available() && event.editor.project === project && event.editor.contentComponent.isShowing) schedule(caret = true)
    }

    override fun visibleAreaChanged(e: VisibleAreaEvent) {
        if (!available() || e.editor.project !== project || !e.editor.contentComponent.isShowing) return
        if (e.oldRectangle?.y != e.newRectangle.y) schedule(caret = false)
    }

    private fun follow() {
        if (!local()) return
        val editor = FileEditorManager.getInstance(project).selectedTextEditor ?: return
        if (editor.isDisposed || !editor.contentComponent.isShowing) return
        val file = FileDocumentManager.getInstance().getFile(editor.document) ?: return
        val offset = if (preferCaret) editor.caretModel.offset else leadingLine(editor)
        val position = map?.resolve(file.path, offset) ?: return
        execute("window.__quarkdownAuthoring?.move(${position.index},${position.between},${position.progress},${position.slide})")
    }

    private fun leadingLine(editor: Editor): Int {
        val area = editor.scrollingModel.visibleArea
        return editor.logicalPositionToOffset(editor.xyToLogicalPosition(Point(0, area.y + editor.lineHeight)))
    }

    private fun navigate(request: String) {
        if (!local()) return
        val item = map?.target(request, token) ?: return
        val book = snapshot?.takeIf { it === books.current } ?: return
        val file = book.files[item.owner]?.takeIf { it.isValid && it.isInLocalFileSystem } ?: return
        val page = book.graph.pages[item.owner] ?: return
        project.authoringTask {
            val current = readAction {
                if (!file.isValid || !ProjectFileIndex.getInstance(project).isInContent(file)) return@readAction false
                val document = FileDocumentManager.getInstance().getDocument(file) ?: return@readAction false
                document.immutableCharSequence.contentEquals(page.text)
            }
            if (current && local() && snapshot === book && file.isValid) {
                OpenFileDescriptor(project, file, item.start).navigate(true)
            }
        }
    }

    override fun dispose() {
        closed = true
        pending?.cancel()
        timer.stop()
        map = null
        snapshot = null
    }

    private companion object {
        val script: String by lazy {
            checkNotNull(PreviewSync::class.java.getResourceAsStream("/preview/source-sync.js"))
                .bufferedReader().use { it.readText() }
        }
    }
}
