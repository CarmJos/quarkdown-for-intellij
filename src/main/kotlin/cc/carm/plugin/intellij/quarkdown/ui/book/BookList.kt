package cc.carm.plugin.intellij.quarkdown.ui.book

import com.intellij.ui.ColorUtil
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.event.ActionEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.AbstractAction
import javax.swing.DefaultListModel
import javax.swing.Icon
import javax.swing.JPanel
import javax.swing.KeyStroke
import javax.swing.ListSelectionModel
import javax.swing.ScrollPaneConstants
import javax.swing.SwingUtilities

internal data class BookRow(val title: String, val detail: String, val icon: Icon)

/** Render untrusted file text as text and keep both lines readable with a narrow dock. */
internal class BookList<T : Any>(
    private val rows: DefaultListModel<T> = DefaultListModel(),
    describe: (T) -> BookRow,
) : JBList<T>(rows) {
    val pane = JBScrollPane(this).apply {
        border = JBUI.Borders.empty()
        horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
    }

    init {
        val title = JBLabel().apply { putClientProperty("html.disable", true) }
        val subtitle = JBLabel().apply { putClientProperty("html.disable", true) }
        val icon = JBLabel()
        val row = JPanel(BorderLayout(JBUI.scale(9), 0)).apply {
            border = JBUI.Borders.empty(5, 10)
            add(icon, BorderLayout.WEST)
            add(JPanel(BorderLayout(0, JBUI.scale(2))).apply {
                isOpaque = false
                add(title, BorderLayout.NORTH)
                add(subtitle)
            })
        }
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        setCellRenderer { list, value, _, selected, _ ->
            val item = describe(value)
            row.background = if (selected) list.selectionBackground else list.background
            title.foreground = if (selected) list.selectionForeground else list.foreground
            subtitle.foreground = if (selected) list.selectionForeground else ColorUtil.mix(list.background, list.foreground, 0.78)
            title.text = item.title
            subtitle.text = item.detail
            icon.icon = item.icon
            row.toolTipText = "<html>${escapeMarkup(item.title)}<br>${escapeMarkup(item.detail)}</html>"
            row
        }
    }

    fun replace(next: List<T>, same: (T, T) -> Boolean) {
        val old = selectedValue
        val index = selectedIndex
        rows.clear()
        rows.addAll(next)
        if (next.isNotEmpty()) {
            val previous = old?.let { last -> next.indexOfFirst { same(last, it) } } ?: -1
            selectedIndex = if (previous >= 0) previous else index.coerceIn(0, next.lastIndex)
            ensureIndexIsVisible(selectedIndex)
        }
    }

    fun onOpen(perform: (T) -> Unit) {
        getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke("ENTER"), "qd.open")
        actionMap.put("qd.open", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) { selectedValue?.let(perform) }
        })
        addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(event: MouseEvent) {
                if (event.clickCount != 2 || !SwingUtilities.isLeftMouseButton(event)) return
                val index = locationToIndex(event.point)
                if (index >= 0 && getCellBounds(index, index).contains(event.point)) perform(rows[index])
            }
        })
    }
}
