package cc.carm.plugin.intellij.quarkdown.lang.table

import cc.carm.plugin.intellij.quarkdown.action.table.TableActionKeys
import cc.carm.plugin.intellij.quarkdown.action.table.TableActionPlaces
import cc.carm.plugin.intellij.quarkdown.action.table.TableSnapshot
import cc.carm.plugin.intellij.quarkdown.lang.table.QuarkdownGraphicsUtils.clearHalfOvalOverEditor
import cc.carm.plugin.intellij.quarkdown.lang.table.QuarkdownGraphicsUtils.fillHalfOval
import cc.carm.plugin.intellij.quarkdown.ui.QuarkdownActionToolbarUtils
import com.intellij.codeInsight.hint.HintManager
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.command.executeCommand
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.Inlay
import java.awt.Graphics2D
import java.awt.Point
import java.awt.Rectangle

internal class QuarkdownVerticalBarPresentation(
    editor: Editor,
    block: QuarkdownTableModificationUtils.TableBlock,
    private val rowIndex: Int
) : QuarkdownTableBar(editor, block, QuarkdownTableInlayProperties.leftRightPadding, 0) {
    private var hovered = false
    private enum class RowLocation { FIRST, LAST, OTHER }

    private val rowLocation: RowLocation = when (rowIndex) {
        0 -> RowLocation.FIRST
        block.lines.lastIndex -> RowLocation.LAST
        else -> RowLocation.OTHER
    }
    private val height: Int get() = editor.lineHeight

    override fun calcWidthInPixels(inlay: Inlay<*>) =
        barWidth + 2 * QuarkdownTableInlayProperties.leftRightPadding

    override fun hover(point: Point?): Boolean {
        val active = point != null
        if (hovered == active) return false
        hovered = active
        return true
    }

    private fun calculateBarRect(location: RowLocation): Rectangle = when (location) {
        RowLocation.OTHER -> Rectangle(0, 0, barWidth, height)
        RowLocation.FIRST -> Rectangle(0, barWidth / 2, barWidth, height - barWidth / 2)
        RowLocation.LAST -> Rectangle(0, 0, barWidth, height - barWidth / 2)
    }

    override fun paintBar(graphics: Graphics2D) {
        val location = rowLocation
        val rect = calculateBarRect(location)
        actuallyPaintBar(graphics, rect, hovered)
        graphics.color = QuarkdownTableInlayProperties.circleColor
        when (location) {
            RowLocation.OTHER -> paintOtherCircles(graphics, rect)
            RowLocation.FIRST -> paintFirstCircles(graphics, rect)
            RowLocation.LAST -> paintLastCircles(graphics, rect)
        }
    }

    private fun paintOtherCircles(graphics: Graphics2D, rect: Rectangle) {
        repeat(2) {
            graphics.fillHalfOval(rect.x, rect.y - barWidth / 2, barWidth, barWidth, upperHalf = true)
            graphics.fillHalfOval(rect.x, rect.y + rect.height - barWidth / 2, barWidth, barWidth, upperHalf = false)
        }
    }

    private fun paintFirstCircles(graphics: Graphics2D, rect: Rectangle) {
        repeat(2) {
            graphics.fillOval(rect.x, rect.y - barWidth / 2, barWidth, barWidth)
            graphics.fillHalfOval(rect.x, rect.y + rect.height - barWidth / 2, barWidth, barWidth, upperHalf = false)
        }
    }

    private fun paintLastCircles(graphics: Graphics2D, rect: Rectangle) {
        repeat(2) {
            graphics.fillHalfOval(rect.x, rect.y - barWidth / 2, barWidth, barWidth, upperHalf = true)
            graphics.fillOval(rect.x, rect.y + rect.height - barWidth / 2, barWidth, barWidth)
        }
    }

    private fun actuallyPaintBar(graphics: Graphics2D, rect: Rectangle, hover: Boolean) {
        graphics.color =
            if (hover) QuarkdownTableInlayProperties.barHoverColor else QuarkdownTableInlayProperties.barColor
        graphics.fillRect(rect.x, rect.y, rect.width, rect.height)
        graphics.clearHalfOvalOverEditor(rect.x, rect.y - barWidth / 2, barWidth, barWidth, upper = true)
        graphics.clearHalfOvalOverEditor(rect.x, rect.y + rect.height - barWidth / 2, barWidth, barWidth, upper = false)
    }

    override fun click(point: Point, doubleClick: Boolean) {
        if (!isCurrent) return
        if (doubleClick) {
            executeCommand(editor.project) {
                QuarkdownTableModificationUtils.selectRow(editor.project, editor, block, rowIndex)
            }
        } else {
            showToolbar()
        }
    }

    private fun showToolbar() {
        // Public-API replacement for the internal ToolbarUtils.createTargetComponent.
        val snapshot = TableSnapshot(editor.document, block)
        val targetComponent = QuarkdownActionToolbarUtils.createTargetComponent(editor) { sink ->
            TableActionKeys.putRowSnapshot(sink, snapshot, rowIndex)
        }
        // Public-API replacement for ToolbarUtils.createImmediatelyUpdatedToolbar.
        val toolbar = QuarkdownActionToolbarUtils.createToolbar(
            TableActionPlaces.TABLE_INLAY_TOOLBAR, rowActionGroup, true, targetComponent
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
            showToolbarHint(content, 0, HintManager.HIDE_BY_ESCAPE)
        }
    }

    companion object {
        const val barWidth = QuarkdownTableInlayProperties.barSize
        private val rowActionGroup: ActionGroup
            get() = ActionManager.getInstance().getAction("Quarkdown.TableRowActions") as ActionGroup
    }
}
