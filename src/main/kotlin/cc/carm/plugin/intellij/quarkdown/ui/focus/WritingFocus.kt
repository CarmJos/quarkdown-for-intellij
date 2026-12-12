package cc.carm.plugin.intellij.quarkdown.ui.focus

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.action.AuthoringAction
import cc.carm.plugin.intellij.quarkdown.lang.heading.QuarkdownHeadingSyntax
import cc.carm.plugin.intellij.quarkdown.lang.list.ListItem
import cc.carm.plugin.intellij.quarkdown.lang.table.QuarkdownTableEditorProvider
import cc.carm.plugin.intellij.quarkdown.statusbar.QuarkdownStatsWidgetFactory
import cc.carm.plugin.intellij.quarkdown.ui.floating.FloatingToolbarCustomizer
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.EditorKind
import com.intellij.openapi.editor.colors.EditorColorsListener
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.event.CaretEvent
import com.intellij.openapi.editor.event.CaretListener
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.editor.event.EditorFactoryEvent
import com.intellij.openapi.editor.event.EditorFactoryListener
import com.intellij.openapi.editor.event.SelectionEvent
import com.intellij.openapi.editor.event.SelectionListener
import com.intellij.openapi.editor.markup.HighlighterLayer
import com.intellij.openapi.editor.markup.HighlighterTargetArea
import com.intellij.openapi.editor.markup.RangeHighlighter
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.WindowManager
import com.intellij.ui.ColorUtil
import java.awt.Font

private val active = Key.create<Boolean>("quarkdown.focus.writing")
internal val Editor.writingFocus get() = getUserData(active) == true

internal class WritingFocusAction : AuthoringAction(message("qd.focus.enter")) {
    override fun update(e: AnActionEvent) {
        super.update(e)
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return
        if (editor.editorKind != EditorKind.MAIN_EDITOR) e.presentation.isEnabledAndVisible = false
        e.presentation.text = message(if (editor.writingFocus) "qd.focus.exit" else "qd.focus.enter")
    }

    override fun perform(project: Project, editor: Editor, file: VirtualFile) {
        project.service<WritingFocus>().toggle(editor)
    }
}

/** Per split and per tab. Never change the IDE defaults, color scheme or saved author preferences. */
@Service(Service.Level.PROJECT)
internal class WritingFocus(private val project: Project) : Disposable, EditorFactoryListener {
    private val writers = mutableMapOf<Editor, FocusSession>()

    init {
        EditorFactory.getInstance().addEditorFactoryListener(this, this)
    }

    fun toggle(editor: Editor) {
        val previous = writers.remove(editor)
        if (previous == null) {
            editor.putUserData(active, true)
            val session = FocusSession(editor)
            Disposer.register(this, session)
            writers[editor] = session
            FloatingToolbarCustomizer.hide(editor)
        } else {
            Disposer.dispose(previous)
        }
        project.service<QuarkdownTableEditorProvider>().refreshEditor(editor)
        WindowManager.getInstance().getStatusBar(project)?.updateWidget(QuarkdownStatsWidgetFactory.ID)
    }

    override fun editorReleased(event: EditorFactoryEvent) {
        writers.remove(event.editor)?.let(Disposer::dispose)
    }

    override fun dispose() = writers.clear()
}

internal object FocusParagraph {
    fun lines(doc: Document, line: Int): IntRange {
        val chars = doc.immutableCharSequence
        fun content(i: Int) = chars.subSequence(doc.getLineStartOffset(i), doc.getLineEndOffset(i)).toString()
        fun separate(value: String) = value.isBlank() || QuarkdownHeadingSyntax.parseHeadingLine(value) != null ||
            ListItem.parse(value) != null || value.startsWith("<<<")
        if (separate(content(line))) return line..line
        var first = line
        var last = line
        while (first > 0 && !separate(content(first - 1))) first--
        while (last < doc.lineCount - 1 && !separate(content(last + 1))) last++
        return first..last
    }
}

internal class FocusSession(private val editor: Editor) : Disposable, CaretListener, DocumentListener, SelectionListener {
    private val highlighters = mutableListOf<RangeHighlighter>()
    private val settings = editor.settings
    private val margin = settings.isRightMarginShown
    private val guides = settings.isIndentGuidesShown
    private val folding = settings.isFoldingOutlineShown
    private val markers = settings.isLineMarkerAreaShown
    private val numbers = settings.isLineNumbersShown
    private val row = settings.isCaretRowShown
    private var refreshQueued = false
    private var closed = false
    private var lastLine = -1

    init {
        settings.isRightMarginShown = false
        settings.isIndentGuidesShown = false
        settings.isFoldingOutlineShown = false
        settings.isLineMarkerAreaShown = false
        settings.isLineNumbersShown = false
        settings.isCaretRowShown = false
        editor.caretModel.addCaretListener(this, this)
        editor.document.addDocumentListener(this, this)
        editor.selectionModel.addSelectionListener(this, this)
        ApplicationManager.getApplication().messageBus.connect(this)
            .subscribe(EditorColorsManager.TOPIC, EditorColorsListener { requestUpdate() })
        requestUpdate()
    }

    override fun caretPositionChanged(event: CaretEvent) {
        if (event.oldPosition.line != event.newPosition.line || event.caret?.visualPosition?.line != lastLine) requestUpdate()
    }
    override fun caretAdded(event: CaretEvent) = requestUpdate()
    override fun caretRemoved(event: CaretEvent) = requestUpdate()
    override fun documentChanged(event: DocumentEvent) = requestUpdate()
    override fun selectionChanged(e: SelectionEvent) = requestUpdate()

    private fun requestUpdate() {
        if (refreshQueued || closed) return
        refreshQueued = true
        ApplicationManager.getApplication().invokeLater {
            refreshQueued = false
            if (!closed && !editor.isDisposed) refresh()
        }
    }

    private fun refresh() {
        clear()
        if (editor.caretModel.caretCount != 1 || editor.selectionModel.hasSelection()) return
        val doc = editor.document
        val caret = editor.caretModel
        val lines = FocusParagraph.lines(doc, caret.logicalPosition.line.coerceIn(0, doc.lineCount - 1))
        val scheme = editor.colorsScheme
        val muted = ColorUtil.mix(scheme.defaultBackground, scheme.defaultForeground, 0.55)
        val style = TextAttributes(muted, null, null, null, Font.PLAIN)
        fun dim(from: Int, to: Int) {
            if (from >= to) return
            highlighters += editor.markupModel.addRangeHighlighter(
                from, to, HighlighterLayer.ADDITIONAL_SYNTAX + 1, style, HighlighterTargetArea.EXACT_RANGE,
            )
        }
        dim(0, doc.getLineStartOffset(lines.first))
        dim(doc.getLineEndOffset(lines.last), doc.textLength)
        val visual = caret.visualPosition.line
        if (lastLine != visual && editor.contentComponent.isShowing) {
            lastLine = visual
            // ScrollType.CENTER places the caret at the upper third on some IDE builds.
            val area = editor.scrollingModel.visibleArea
            val y = editor.visualPositionToXY(caret.visualPosition).y
            editor.scrollingModel.scrollVertically((y - (area.height - editor.lineHeight) / 2).coerceAtLeast(0))
        }
    }

    private fun clear() {
        highlighters.forEach { if (it.isValid) editor.markupModel.removeHighlighter(it) }
        highlighters.clear()
    }

    override fun dispose() {
        closed = true
        editor.putUserData(active, null)
        if (editor.isDisposed) return
        clear()
        settings.isRightMarginShown = margin
        settings.isIndentGuidesShown = guides
        settings.isFoldingOutlineShown = folding
        settings.isLineMarkerAreaShown = markers
        settings.isLineNumbersShown = numbers
        settings.isCaretRowShown = row
    }
}
