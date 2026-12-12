package cc.carm.plugin.intellij.quarkdown.ui.book

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.book.WordStats
import cc.carm.plugin.intellij.quarkdown.book.WritingHistory
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import net.miginfocom.swing.MigLayout
import java.awt.BorderLayout
import java.awt.Font
import java.awt.event.ActionEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.AbstractAction
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JProgressBar
import javax.swing.JSpinner
import javax.swing.KeyStroke
import javax.swing.ListSelectionModel
import javax.swing.SpinnerNumberModel
import javax.swing.SwingUtilities
import javax.swing.table.AbstractTableModel
import javax.swing.table.DefaultTableCellRenderer

internal class StatisticsTab(project: Project) : BookTab(project, message("qd.stats.title")) {
    private data class Row(val path: String, val offset: Int, val name: String, val stats: WordStats, val file: Boolean)
    private val history = project.service<WritingHistory>()
    private val total = JBLabel().apply { font = font.deriveFont(Font.BOLD, font.size2D + JBUI.scale(5)) }
    private val detail = JBLabel()
    private val daily = JBLabel()
    private val goal = JSpinner(SpinnerNumberModel(history.goal, 1, 1_000_000, 100))
    private val progress = JProgressBar()
    private val rows = mutableListOf<Row>()
    private val model = object : AbstractTableModel() {
        override fun getRowCount() = rows.size
        override fun getColumnCount() = 3
        override fun getColumnName(column: Int) = message(when (column) {
            0 -> "qd.stats.chapter"
            1 -> "qd.stats.count"
            else -> "qd.stats.minutes"
        })

        override fun getColumnClass(columnIndex: Int) = if (columnIndex == 0) String::class.java else Int::class.javaObjectType
        override fun getValueAt(rowIndex: Int, columnIndex: Int): Any = with(rows[rowIndex]) {
            when (columnIndex) {
                0 -> if (file) name else "    $name"
                1 -> stats.total
                else -> stats.minutes
            }
        }
    }
    private val table = JBTable(model)

    init {
        add(JPanel(MigLayout("insets 12, fillx, wrap 2", "[grow,fill][]")).apply {
            add(total, "span 2, width 0:200")
            add(detail, "span 2, width 0:200")
            add(JBLabel(message("qd.stats.goal")).apply {
                labelFor = goal
                toolTipText = text
            }, "width 0:pref, gaptop 10")
            add(goal, "width 80:108, gaptop 10")
            add(progress, "span 2, growx")
            add(daily, "span 2, width 0:200")
        }, BorderLayout.NORTH)
        goal.addChangeListener {
            history.goal = goal.value as Int
            refreshGoal()
        }

        table.tableHeader.reorderingAllowed = false
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
        table.rowHeight = JBUI.scale(27)
        table.setShowGrid(false)
        table.columnModel.getColumn(0).preferredWidth = JBUI.scale(200)
        for (c in 1..2) table.columnModel.getColumn(c).apply {
            val header = table.tableHeader
            minWidth = header.getFontMetrics(header.font).stringWidth(model.getColumnName(c)) + JBUI.scale(18)
            preferredWidth = maxOf(minWidth, JBUI.scale(68))
            maxWidth = maxOf(minWidth, JBUI.scale(88))
        }
        table.columnModel.getColumn(0).cellRenderer = object : DefaultTableCellRenderer() {
            override fun getTableCellRendererComponent(t: javax.swing.JTable, value: Any?, selected: Boolean,
                                                       focus: Boolean, row: Int, column: Int): java.awt.Component {
                super.getTableCellRendererComponent(t, value, selected, focus, row, column)
                font = t.font.deriveFont(if (rows[row].file) Font.BOLD else Font.PLAIN)
                toolTipText = books.pathInProject(rows[row].path)
                return this
            }
        }
        table.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (SwingUtilities.isLeftMouseButton(e)) navigate(table.rowAtPoint(e.point))
            }
        })
        table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke("ENTER"), "qd.chapter")
        table.actionMap.put("qd.chapter", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) { navigate(table.selectedRow) }
        })
        add(JBScrollPane(table).apply { border = JBUI.Borders.empty() }, BorderLayout.CENTER)
        add(JBLabel(message("qd.stats.note")).apply {
            border = JBUI.Borders.empty(8, 10)
            toolTipText = text
        }, BorderLayout.SOUTH)
    }

    private fun navigate(index: Int) {
        val row = rows.getOrNull(index) ?: return
        open(row.path, row.offset)
    }

    private fun refreshGoal() {
        val main = view.main
        val known = main != null && main in view.graph.pages && !view.graph.incomplete
        val delta = if (known) history.delta(books.pathInProject(main!!), view.stats.total) else 0
        progress.maximum = history.goal
        progress.value = delta.coerceAtLeast(0)
        daily.text = if (known) message("qd.stats.today", delta, history.goal) else "—"
        daily.toolTipText = message("qd.stats.baseline")
    }

    override fun render() {
        total.text = message("qd.stats.total", view.stats.total, view.stats.minutes)
        total.toolTipText = total.text
        detail.text = message("qd.stats.breakdown", view.stats.cjk, view.stats.words)
        detail.toolTipText = detail.text
        refreshGoal()
        rows.clear()
        for (page in view.chapters) {
            rows.add(Row(page.path, 0, page.name, page.stats, true))
            for ((heading, stats) in page.sections) {
                rows.add(Row(page.path, heading.start, heading.title.ifBlank { message("qd.outline.untitled") }, stats, false))
            }
        }
        model.fireTableDataChanged()
    }
}
