package cc.carm.plugin.intellij.quarkdown.ui.math

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.lang.QuarkdownSource
import cc.carm.plugin.intellij.quarkdown.lang.latex.Formula
import cc.carm.plugin.intellij.quarkdown.lang.latex.FormulaIndex
import cc.carm.plugin.intellij.quarkdown.lang.latex.FormulaKey
import cc.carm.plugin.intellij.quarkdown.settings.QuarkdownSettings
import cc.carm.plugin.intellij.quarkdown.ui.focus.writingFocus
import cc.carm.plugin.intellij.quarkdown.ui.preview.FormulaImages
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.FoldRegion
import com.intellij.openapi.editor.Inlay
import com.intellij.openapi.editor.InlayProperties
import com.intellij.openapi.editor.event.CaretEvent
import com.intellij.openapi.editor.event.CaretListener
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.editor.event.EditorMouseEvent
import com.intellij.openapi.editor.event.EditorMouseEventArea
import com.intellij.openapi.editor.event.EditorMouseListener
import com.intellij.openapi.editor.event.EditorMouseMotionListener
import com.intellij.openapi.editor.event.SelectionEvent
import com.intellij.openapi.editor.event.SelectionListener
import com.intellij.openapi.editor.event.VisibleAreaEvent
import com.intellij.openapi.editor.event.VisibleAreaListener
import com.intellij.openapi.editor.ex.FoldingModelEx
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.Disposer
import com.intellij.ui.awt.RelativePoint
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.Point
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import java.awt.image.BufferedImage
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.SwingUtilities

/** Own only the folds created here. Never hide source until a matching render is available. */
internal class FormulaEditor(
    private val editor: Editor,
    private val scope: CoroutineScope,
    private val images: FormulaImages,
    private val state: QuarkdownSettings.State,
) : Disposable, CaretListener, DocumentListener, EditorMouseMotionListener, EditorMouseListener,
    VisibleAreaListener, SelectionListener {

    private data class Rendered(val fold: FoldRegion, val inlay: Inlay<FormulaPresentation>)
    private val rendered = mutableListOf<Rendered>()
    private val doc = editor.document
    private var revision = -1L
    private var cached: FormulaIndex? = null
    private var renderJob: Job? = null
    private var hoverJob: Job? = null
    private var popup: JBPopup? = null
    private var hovered: Formula? = null
    private var closed = false
    private var changing = false
    private val hierarchy = HierarchyListener {
        if (it.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) refresh()
    }

    init {
        editor.caretModel.addCaretListener(this, this)
        editor.selectionModel.addSelectionListener(this, this)
        editor.scrollingModel.addVisibleAreaListener(this, this)
        doc.addDocumentListener(this, this)
        editor.addEditorMouseListener(this, this)
        editor.addEditorMouseMotionListener(this, this)
        editor.contentComponent.addHierarchyListener(hierarchy)
    }

    private suspend fun index(): FormulaIndex? {
        val stamp = doc.modificationStamp
        if (stamp == revision) return cached
        val source = doc.immutableCharSequence
        val next = withContext(Dispatchers.Default) { FormulaIndex(QuarkdownSource(source.toString())) }
        if (closed || editor.isDisposed || stamp != doc.modificationStamp) return null
        revision = stamp
        cached = next
        return next
    }

    fun refresh(reset: Boolean = false) {
        cancelHover()
        renderJob?.cancel()
        if (closed || editor.isDisposed) return
        if (reset || !state.inlineMath) removeIf { true }
        if (!state.inlineMath) return
        request(80)
    }

    private fun request(wait: Long) {
        if (changing || closed || !state.inlineMath || !editor.contentComponent.isShowing) return
        renderJob?.cancel()
        renderJob = scope.launch(Dispatchers.EDT) {
            delay(wait)
            if (closed || editor.isDisposed || !editor.contentComponent.isShowing) return@launch
            removeIf { item ->
                !item.fold.isValid || !item.inlay.isValid || item.fold.isExpanded ||
                    editing(item.fold.startOffset, item.fold.endOffset)
            }
            val index = index() ?: return@launch
            val area = editor.scrollingModel.visibleArea
            val from = editor.logicalPositionToOffset(editor.xyToLogicalPosition(Point(0, (area.y - area.height).coerceAtLeast(0))))
            val to = editor.logicalPositionToOffset(editor.xyToLogicalPosition(Point(0, area.y + area.height * 2)))
                .let { if (it >= doc.getLineStartOffset(doc.lineCount - 1)) doc.textLength else it }
            val desired = index.formulas.asSequence().filter { it.touches(from, to) && !editing(it.start, it.end) }
                .take(48).associateBy { it.start }
            removeIf { item ->
                val formula = desired[item.fold.startOffset]
                formula == null || formula.end != item.fold.endOffset || key(formula, index) != item.inlay.renderer.key
            }
            for (formula in desired.values) {
                if (rendered.any { it.fold.startOffset == formula.start }) continue
                if (editor.foldingModel.isOffsetCollapsed(formula.start)) continue
                val key = key(formula, index)
                val image = images.image(key) ?: continue
                if (closed || editor.isDisposed || revision != doc.modificationStamp || !state.inlineMath) break
                if (!editing(formula.start, formula.end)) install(formula, key, image)
            }
        }
    }

    private fun key(formula: Formula, index: FormulaIndex): FormulaKey {
        val scheme = editor.colorsScheme
        return formula.signature(index.macros, scheme.defaultForeground.rgb, scheme.defaultBackground.rgb)
    }

    private fun editing(start: Int, end: Int) =
        editor.caretModel.allCarets.any { it.selectionStart <= end && it.selectionEnd >= start }

    private fun install(formula: Formula, key: FormulaKey, image: BufferedImage) {
        // A regular manual fold is serialized by the IDE on tab close. Only create
        // transient presentation folds, otherwise an empty placeholder can be
        // restored before a new image, or even when preview is disabled.
        val model = editor.foldingModel as? FoldingModelEx ?: return
        val start = formula.start
        if (model.isOffsetCollapsed(start) || model.getFoldRegion(start, formula.end) != null) return
        val placeholder = when {
            !formula.block -> ""
            formula.label.isNotBlank() -> "TeX  ·  #${formula.label}"
            else -> "TeX"
        }
        changing = true
        try {
            // Inlays must be created outside the folding batch, after visual line offsets settle.
            // Anchor both kinds just outside our own fold. An enclosing chapter fold
            // then hides the image along with the rest of the chapter.
            var added: FoldRegion? = null
            model.runBatchFoldingOperationDoNotCollapseCaret {
                val fold = model.createFoldRegion(start, formula.end, placeholder, null, true)
                    ?: return@runBatchFoldingOperationDoNotCollapseCaret
                fold.isExpanded = false
                added = fold
            }
            val fold = added ?: return
            val renderer = FormulaPresentation(key, image)
            val inlay = if (formula.block) {
                editor.inlayModel.addBlockElement(start, InlayProperties().showAbove(true), renderer)
            } else editor.inlayModel.addInlineElement(formula.end, false, renderer)
            if (inlay == null || fold.isExpanded || inlay.bounds == null) {
                if (inlay != null) Disposer.dispose(inlay)
                model.runBatchFoldingOperation { if (fold.isValid) model.removeFoldRegion(fold) }
                return
            }
            rendered.add(Rendered(fold, inlay))
        } finally {
            changing = false
        }
    }

    private fun removeIf(remove: (Rendered) -> Boolean) {
        val gone = rendered.filter(remove)
        if (gone.isEmpty()) return
        changing = true
        try {
            rendered.removeAll(gone.toSet())
            for (item in gone) if (item.inlay.isValid) Disposer.dispose(item.inlay)
            editor.foldingModel.runBatchFoldingOperation {
                for (item in gone) if (item.fold.isValid) editor.foldingModel.removeFoldRegion(item.fold)
            }
        } finally {
            changing = false
        }
    }

    override fun documentChanged(event: DocumentEvent) {
        cancelHover()
        request(170)
    }

    override fun caretPositionChanged(event: CaretEvent) {
        if (!changing) {
            cancelHover()
            request(20)
        }
    }
    override fun selectionChanged(e: SelectionEvent) = request(20)
    override fun caretAdded(event: CaretEvent) = request(20)
    override fun caretRemoved(event: CaretEvent) = request(20)

    override fun visibleAreaChanged(e: VisibleAreaEvent) {
        if (changing) return
        cancelHover()
        request(100)
    }

    override fun mouseClicked(event: EditorMouseEvent) {
        if (event.area != EditorMouseEventArea.EDITING_AREA || !SwingUtilities.isLeftMouseButton(event.mouseEvent)) return
        val item = rendered.find { it.inlay == event.inlay || it.fold == event.collapsedFoldRegion } ?: return
        if (!item.fold.isValid) return
        val offset = item.fold.startOffset
        removeIf { it === item }
        editor.caretModel.moveToOffset(offset)
        event.consume()
    }

    override fun mouseMoved(event: EditorMouseEvent) {
        if (closed || editor.isDisposed || !state.hoverMath || editor.writingFocus ||
            event.area != EditorMouseEventArea.EDITING_AREA || editor.selectionModel.hasSelection()) {
            cancelHover()
            return
        }
        val offset = event.inlay?.takeIf { it.renderer is FormulaPresentation }?.offset ?: event.offset
        if (hovered?.touches(offset, offset) == true && popup?.isVisible == true) return
        cancelHover()
        if (!event.isOverText && event.inlay == null && event.collapsedFoldRegion == null) return
        val point = event.mouseEvent.point
        hoverJob = scope.launch(Dispatchers.EDT) {
            delay(550)
            if (closed || !editor.contentComponent.isShowing) return@launch
            val index = index() ?: return@launch
            val formula = index.at(offset) ?: return@launch
            val image = images.image(key(formula, index)) ?: return@launch
            if (!closed && revision == doc.modificationStamp && editor.contentComponent.isShowing) show(formula, image, point)
        }
    }

    override fun mouseExited(event: EditorMouseEvent) {
        hoverJob?.cancel()
    }

    private fun show(formula: Formula, image: BufferedImage, point: Point) {
        val panel = JPanel(BorderLayout()).apply {
            border = JBUI.Borders.empty(8, 8, 4, 8)
            background = editor.colorsScheme.defaultBackground
            add(FormulaPicture(image))
            add(JPanel(FlowLayout(FlowLayout.RIGHT, 4, 2)).apply {
                isOpaque = false
                add(JButton(message("qd.math.copy")).apply {
                    addActionListener {
                        copyTeX(formula.tex)
                        cancelHover()
                    }
                })
                add(JButton(message("qd.math.edit")).apply {
                    addActionListener {
                        cancelHover()
                        removeIf { it.fold.isValid && it.fold.startOffset == formula.start }
                        editor.caretModel.moveToOffset(formula.start)
                        editor.contentComponent.requestFocusInWindow()
                    }
                })
            }, BorderLayout.SOUTH)
        }
        val anchor = Point(point.x, point.y + editor.lineHeight / 2 + 4)
        hovered = formula
        popup = JBPopupFactory.getInstance().createComponentPopupBuilder(panel, null)
            .setFocusable(false).setRequestFocus(false).setCancelOnClickOutside(true).setCancelKeyEnabled(true)
            .setCancelOnWindowDeactivation(true).setCancelOnOtherWindowOpen(true)
            .setCancelOnMouseOutCallback { event ->
                val current = SwingUtilities.convertPoint(event.component, event.point, editor.contentComponent)
                current.distance(point) > editor.lineHeight
            }.createPopup().also { it.show(RelativePoint(editor.contentComponent, anchor)) }
    }

    private fun cancelHover() {
        hoverJob?.cancel()
        popup?.cancel()
        popup = null
        hovered = null
    }

    override fun dispose() {
        closed = true
        renderJob?.cancel()
        cancelHover()
        editor.contentComponent.removeHierarchyListener(hierarchy)
        if (!editor.isDisposed) removeIf { true }
        rendered.clear()
        cached = null
    }
}
