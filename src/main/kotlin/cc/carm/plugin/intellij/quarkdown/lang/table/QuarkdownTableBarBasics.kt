package cc.carm.plugin.intellij.quarkdown.lang.table

import cc.carm.plugin.intellij.quarkdown.lang.table.QuarkdownGraphicsUtils.useCopy
import com.intellij.codeInsight.hint.HintManager
import com.intellij.codeInsight.hint.HintManagerImpl
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorCustomElementRenderer
import com.intellij.openapi.editor.Inlay
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.ui.JBColor
import com.intellij.ui.LightweightHint
import com.intellij.util.ui.GraphicsUtil
import com.intellij.util.ui.UIUtil
import java.awt.*
import java.awt.geom.Arc2D
import java.awt.geom.Rectangle2D
import javax.swing.JComponent
import javax.swing.SwingUtilities

internal object QuarkdownTableInlayProperties {
    const val barSize = 6
    const val topDownPadding = 2
    const val leftRightPadding = 2
    val barColor: Color get() = UIUtil.toAlpha(JBColor.DARK_GRAY, 50)
    val barHoverColor: Color get() = UIUtil.toAlpha(JBColor.BLUE, 50)
    val circleColor: Color get() = barColor
}

internal object QuarkdownGraphicsUtils {
    private fun Graphics2D.clearShapeOverEditor(drawShape: Graphics2D.() -> Unit) {
        val originalComposite = composite
        val originalPaint = paint
        composite = AlphaComposite.Src
        color = EditorColorsManager.getInstance().globalScheme.defaultBackground
        drawShape.invoke(this)
        paint = originalPaint
        composite = originalComposite
    }

    fun Graphics2D.clearOvalOverEditor(x: Int, y: Int, width: Int, height: Int) =
        clearShapeOverEditor { fillOval(x, y, width, height) }

    fun Graphics2D.clearHalfOvalOverEditor(x: Int, y: Int, width: Int, height: Int, upper: Boolean) =
        clearShapeOverEditor { fillHalfOval(x, y, width, height, upper) }

    fun Graphics2D.fillHalfOval(x: Int, y: Int, width: Int, height: Int, upperHalf: Boolean) {
        val start = if (upperHalf) 180.0 else 0.0
        val arc = Arc2D.Double(x.toDouble(), y.toDouble(), width.toDouble(), height.toDouble(), start, 180.0, Arc2D.PIE)
        fill(arc)
    }

    fun <T> Graphics2D.useCopy(block: (Graphics2D) -> T): T {
        val local = create() as Graphics2D
        try {
            return block(local)
        } finally {
            local.dispose()
        }
    }
}

/** InlayModel supplies editor coordinates for painting and mouse events. */
internal abstract class QuarkdownTableBar(
    protected val editor: Editor,
    protected val block: QuarkdownTableModificationUtils.TableBlock,
    private val paddingX: Int,
    private val paddingY: Int
) : EditorCustomElementRenderer {
    private var stamp = editor.document.modificationStamp
    private var owner: Inlay<*>? = null
    private var activeHint: LightweightHint? = null

    fun markCurrent(inlay: Inlay<*>) {
        owner = inlay
        stamp = editor.document.modificationStamp
    }

    fun detach() {
        owner = null
        activeHint?.hide()
    }

    protected val isCurrent: Boolean
        get() = !editor.isDisposed && owner?.isValid == true && editor.document.modificationStamp == stamp

    protected fun showToolbarHint(content: JComponent, x: Int, hideKey: Int) {
        val bounds = owner?.bounds ?: return
        val hint = LightweightHint(content)
        hint.setForceShowAsPopup(true)
        val target = SwingUtilities.convertPoint(
            editor.contentComponent, bounds.x + x, bounds.y - content.preferredSize.height - 2,
            HintManagerImpl.getExternalComponent(editor)
        )
        val manager = HintManagerImpl.getInstanceImpl()
        manager.hideAllHints()
        activeHint = hint
        hint.addHintListener { if (activeHint === hint) activeHint = null }
        val flags = hideKey or HintManager.HIDE_BY_SCROLLING or HintManager.HIDE_BY_CARET_MOVE or HintManager.HIDE_BY_TEXT_CHANGE
        manager.showEditorHint(hint, editor, target, flags, 0, false)
    }

    override fun paint(inlay: Inlay<*>, g: Graphics2D, targetRegion: Rectangle2D, textAttributes: TextAttributes) {
        g.useCopy { local ->
            local.translate(targetRegion.x + paddingX, targetRegion.y + paddingY)
            GraphicsUtil.setupAntialiasing(local)
            GraphicsUtil.setupRoundedBorderAntialiasing(local)
            paintBar(local)
        }
    }

    fun localPoint(point: Point, bounds: Rectangle) =
        Point(point.x - bounds.x - paddingX, point.y - bounds.y - paddingY)

    protected abstract fun paintBar(graphics: Graphics2D)
    abstract fun hover(point: Point?): Boolean
    abstract fun click(point: Point, doubleClick: Boolean)
}
