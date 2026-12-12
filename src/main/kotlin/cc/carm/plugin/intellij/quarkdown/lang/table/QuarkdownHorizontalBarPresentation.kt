package cc.carm.plugin.intellij.quarkdown.lang.table

import cc.carm.plugin.intellij.quarkdown.action.table.TableActionKeys
import cc.carm.plugin.intellij.quarkdown.action.table.TableActionPlaces
import cc.carm.plugin.intellij.quarkdown.action.table.TableSnapshot
import cc.carm.plugin.intellij.quarkdown.lang.table.QuarkdownGraphicsUtils.clearOvalOverEditor
import cc.carm.plugin.intellij.quarkdown.ui.QuarkdownActionToolbarUtils
import com.intellij.codeInsight.hint.HintManager
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.application.invokeLater
import com.intellij.openapi.command.executeCommand
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.Inlay
import com.intellij.openapi.editor.colors.EditorFontType
import java.awt.*

internal class QuarkdownHorizontalBarPresentation(
    editor: Editor,
    block: QuarkdownTableModificationUtils.TableBlock
) : QuarkdownTableBar(editor, block, leftPadding, QuarkdownTableInlayProperties.topDownPadding) {
    private var lastSelectedIndex: Int? = null
    private var barsModel = emptyList<Rectangle>()

    override fun calcWidthInPixels(inlay: Inlay<*>): Int {
        val metrics = obtainFontMetrics(editor)
        val header = block.lines.first()
        val positions = mutableListOf<Int>()
        var x = 0
        for ((index, ch) in header.withIndex()) {
            val width = metrics.charWidth(ch)
            if (QuarkdownTableParser.isDelimiter(header, index)) positions += x + width / 2
            x += width
        }
        // The outer pipes are optional in Markdown tables.
        if (!header.trimStart().startsWith('|')) positions.add(0, 0)
        if (!QuarkdownTableParser.isDelimiter(header, header.trimEnd().lastIndex)) positions.add(x)
        barsModel = positions.zipWithNext { left, right ->
            Rectangle(left - barHeight / 2, 0, right - left + barHeight, barHeight)
        }
        return leftPadding + x + barHeight / 2
    }

    override fun calcHeightInPixels(inlay: Inlay<*>) =
        barHeight + 2 * QuarkdownTableInlayProperties.topDownPadding

    override fun hover(point: Point?): Boolean {
        val index = point?.let { p -> barsModel.indexOfFirst { it.contains(p) }.takeIf { it >= 0 } }
        if (lastSelectedIndex == index) return false
        lastSelectedIndex = index
        return true
    }

    override fun click(point: Point, doubleClick: Boolean) {
        if (!isCurrent) return
        val column = barsModel.indexOfFirst { it.contains(point) }
        if (column < 0) return
        if (doubleClick) {
            invokeLater {
                if (!isCurrent) return@invokeLater
                executeCommand(editor.project) {
                    QuarkdownTableModificationUtils.selectColumn(editor.project, editor, block, column, withBorders = true)
                }
            }
        } else {
            showToolbar(column)
        }
    }

    private fun showToolbar(columnIndex: Int) {
        // Public-API replacement for the internal ToolbarUtils.createTargetComponent:
        // a component that provides the table snapshot data to the toolbar's actions.
        val snapshot = TableSnapshot(editor.document, block)
        val targetComponent = QuarkdownActionToolbarUtils.createTargetComponent(editor) { sink ->
            TableActionKeys.putColumnSnapshot(sink, snapshot, columnIndex)
        }
        // Public-API replacement for ToolbarUtils.createImmediatelyUpdatedToolbar.
        val toolbar = QuarkdownActionToolbarUtils.createToolbar(
            TableActionPlaces.TABLE_INLAY_TOOLBAR, columnActionGroup, true, targetComponent
        )
        // The toolbar must be attached to a container AND populated before its actions are
        // usable; populateImmediately waits for the (possibly asynchronous) toolbar update to
        // complete before invoking the callback (see QuarkdownActionToolbarUtils). The panel
        // below becomes the hint content and is only shown once the toolbar has buttons.
        val content = com.intellij.util.ui.components.BorderLayoutPanel().apply {
            addToCenter(toolbar.component)
        }
        QuarkdownActionToolbarUtils.populateImmediately(toolbar, editor.contentComponent) {
            if (!isCurrent || snapshot.currentBlock(editor.document) == null || !editor.contentComponent.isShowing) return@populateImmediately
            if (!it.hasVisibleActions()) return@populateImmediately
            val rect = barsModel.getOrNull(columnIndex) ?: return@populateImmediately
            showToolbarHint(content, leftPadding + rect.x, HintManager.HIDE_BY_ANY_KEY)
        }
    }

    private fun actuallyPaintBars(graphics: Graphics2D, rect: Rectangle, hover: Boolean) {
        graphics.color =
            if (hover) QuarkdownTableInlayProperties.barHoverColor else QuarkdownTableInlayProperties.barColor
        graphics.fillRoundRect(rect.x, 0, rect.width, barHeight, barHeight, barHeight)
        graphics.clearOvalOverEditor(rect.x, 0, barHeight, barHeight)
        graphics.clearOvalOverEditor(rect.x + rect.width - barHeight, 0, barHeight, barHeight)
    }

    override fun paintBar(graphics: Graphics2D) {
        val currentBarsModel = barsModel
        for ((index, rect) in currentBarsModel.withIndex()) {
            actuallyPaintBars(graphics, rect, hover = lastSelectedIndex == index)
        }
        repeat(2) {
            for (rect in currentBarsModel) {
                graphics.color = QuarkdownTableInlayProperties.barColor
                graphics.fillOval(rect.x, 0, barHeight, barHeight)
                graphics.fillOval(rect.x + rect.width - barHeight, 0, barHeight, barHeight)
            }
        }
    }

    companion object {
        const val barHeight = QuarkdownTableInlayProperties.barSize
        const val leftPadding =
            QuarkdownVerticalBarPresentation.barWidth + QuarkdownTableInlayProperties.leftRightPadding * 2
        private val columnActionGroup: ActionGroup
            get() = ActionManager.getInstance().getAction("Quarkdown.TableColumnActions") as ActionGroup

        private fun obtainFontMetrics(editor: Editor): FontMetrics {
            val font = editor.colorsScheme.getFont(EditorFontType.PLAIN)
            return editor.contentComponent.getFontMetrics(font)
        }
    }
}
