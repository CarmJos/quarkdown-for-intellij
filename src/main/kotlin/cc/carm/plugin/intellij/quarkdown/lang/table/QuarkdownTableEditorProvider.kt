package cc.carm.plugin.intellij.quarkdown.lang.table

import cc.carm.plugin.intellij.quarkdown.ui.focus.writingFocus
import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import cc.carm.plugin.intellij.quarkdown.lang.table.QuarkdownTableModificationUtils.TableBlock
import cc.carm.plugin.intellij.quarkdown.settings.QuarkdownSettings
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.EditorKind
import com.intellij.openapi.editor.Inlay
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.editor.event.EditorFactoryEvent
import com.intellij.openapi.editor.event.EditorFactoryListener
import com.intellij.openapi.editor.event.EditorMouseEvent
import com.intellij.openapi.editor.event.EditorMouseEventArea
import com.intellij.openapi.editor.event.EditorMouseListener
import com.intellij.openapi.editor.event.EditorMouseMotionListener
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Cursor
import javax.swing.SwingUtilities
import kotlin.time.Duration.Companion.milliseconds

/** One set of table handles per editor, including split editors and restored tabs. */
@Service(Service.Level.PROJECT)
internal class QuarkdownTableEditorProvider(
    private val project: Project,
    private val scope: CoroutineScope
) : EditorFactoryListener, Disposable {
    private val editors = mutableMapOf<Editor, TableHandles>()

    fun install() {
        val factory = EditorFactory.getInstance()
        factory.addEditorFactoryListener(this, this)
        refreshSettings()
    }

    fun refreshSettings() {
        if (QuarkdownSettings.getInstance(project).state.showTableHandles) {
            EditorFactory.getInstance().allEditors.forEach(::attach)
        } else {
            editors.values.forEach(Disposer::dispose)
            editors.clear()
        }
    }

    override fun editorCreated(event: EditorFactoryEvent) {
        if (event.editor.project === project && QuarkdownSettings.getInstance(project).state.showTableHandles) {
            attach(event.editor)
        }
    }

    fun refreshEditor(editor: Editor) {
        if (editor.writingFocus) editors.remove(editor)?.let(Disposer::dispose)
        else if (QuarkdownSettings.getInstance(project).state.showTableHandles) attach(editor)
    }

    private fun attach(editor: Editor) {
        if (editor.writingFocus) return
        if (editor.project !== project || editor.isDisposed || editor.editorKind != EditorKind.MAIN_EDITOR) return
        if (editor in editors || FileDocumentManager.getInstance().getFile(editor.document)?.fileType !is QuarkdownFileType) return
        val handles = TableHandles(editor, scope)
        Disposer.register(this, handles)
        editors[editor] = handles
    }

    override fun editorReleased(event: EditorFactoryEvent) {
        editors.remove(event.editor)?.let(Disposer::dispose)
    }

    override fun dispose() = editors.clear()
}

/** Parse a single immutable snapshot off the EDT and discard obsolete results after edits. */
internal class TableHandles(
    private val editor: Editor,
    private val scope: CoroutineScope
) : Disposable, DocumentListener, EditorMouseListener, EditorMouseMotionListener {
    private var pending: Job? = null
    private val handles = mutableMapOf<TableBlock, List<Inlay<out QuarkdownTableBar>>>()
    private var hovered: Inlay<out QuarkdownTableBar>? = null

    init {
        editor.document.addDocumentListener(this, this)
        editor.addEditorMouseListener(this, this)
        editor.addEditorMouseMotionListener(this, this)
        refresh()
    }

    override fun documentChanged(event: DocumentEvent) = refresh()

    private fun refresh() {
        pending?.cancel()
        pending = scope.launch(Dispatchers.EDT) {
            delay(100.milliseconds)
            if (editor.isDisposed) return@launch
            val document = editor.document
            val stamp = document.modificationStamp
            val text = document.immutableCharSequence
            val tables = withContext(Dispatchers.Default) {
                QuarkdownTableModificationUtils.findTableBlocks(text)
                    .filterTo(linkedSetOf()) { QuarkdownTableParser.parse(it.lines) != null }
            }
            if (!editor.isDisposed && stamp == document.modificationStamp) update(tables)
        }
    }

    private fun update(tables: Set<TableBlock>) {
        val model = editor.inlayModel
        // Unrelated edits must not disturb existing inlays or their hover state.
        handles.entries.removeIf { (block, bars) ->
            if (block in tables && bars.all { it.isValid }) {
                bars.forEach { it.renderer.markCurrent(it) }
                false
            } else {
                if (hovered in bars) clearHover()
                bars.forEach(::removeBar)
                true
            }
        }
        for (block in tables) {
            if (block in handles) continue
            val bars = buildList<Inlay<out QuarkdownTableBar>> {
                val top = QuarkdownHorizontalBarPresentation(editor, block)
                model.addBlockElement(block.startOffset, false, true, -1, top)?.let(::add)
                block.lineStarts.forEachIndexed { index, offset ->
                    model.addInlineElement(offset, QuarkdownVerticalBarPresentation(editor, block, index))?.let(::add)
                }
            }
            bars.forEach { it.renderer.markCurrent(it) }
            handles[block] = bars
        }
    }

    private fun removeBar(bar: Inlay<out QuarkdownTableBar>) {
        bar.renderer.detach()
        Disposer.dispose(bar)
    }

    private fun barAt(event: EditorMouseEvent): Inlay<out QuarkdownTableBar>? {
        if (event.area != EditorMouseEventArea.EDITING_AREA) return null
        return editor.inlayModel.getElementAt(event.mouseEvent.point, QuarkdownTableBar::class.java)
    }

    override fun mouseMoved(event: EditorMouseEvent) {
        val bar = barAt(event)
        if (bar !== hovered) {
            clearHover()
            if (bar == null) return
            hovered = bar
            (editor as? EditorEx)?.setCustomCursor(this, Cursor.getDefaultCursor())
        }
        val bounds = bar?.bounds ?: return
        if (bar.renderer.hover(bar.renderer.localPoint(event.mouseEvent.point, bounds))) bar.repaint()
    }

    override fun mouseExited(event: EditorMouseEvent) = clearHover()

    private fun clearHover() {
        val previous = hovered ?: return
        hovered = null
        if (editor.isDisposed) return
        (editor as? EditorEx)?.setCustomCursor(this, null)
        if (previous.isValid && previous.renderer.hover(null)) previous.repaint()
    }

    override fun mouseClicked(event: EditorMouseEvent) {
        val mouse = event.mouseEvent
        if (!SwingUtilities.isLeftMouseButton(mouse)) return
        val bar = barAt(event) ?: return
        val bounds = bar.bounds ?: return
        bar.renderer.click(bar.renderer.localPoint(mouse.point, bounds), mouse.clickCount % 2 == 0)
        event.consume()
    }

    override fun dispose() {
        pending?.cancel()
        clearHover()
        handles.values.forEach { it.forEach(::removeBar) }
        handles.clear()
    }
}
