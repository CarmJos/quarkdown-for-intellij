package cc.carm.plugin.intellij.quarkdown.ui.book

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.book.Slide
import cc.carm.plugin.intellij.quarkdown.project.PagePalette
import cc.carm.plugin.intellij.quarkdown.project.PageSketch
import cc.carm.plugin.intellij.quarkdown.project.Sketch
import com.intellij.icons.AllIcons
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.event.CaretEvent
import com.intellij.openapi.editor.event.CaretListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.ui.ColorUtil
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import net.miginfocom.swing.MigLayout
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Font
import java.awt.event.ActionEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.AbstractAction
import javax.swing.DefaultListModel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.KeyStroke
import javax.swing.ListCellRenderer
import javax.swing.ListSelectionModel
import javax.swing.ScrollPaneConstants
import javax.swing.SwingUtilities

internal class SlidesTab(project: Project) : BookTab(project, message("qd.slides.title")), CaretListener {
    private val search = bookSearch(message("qd.slides.search"))
    private val rows = DefaultListModel<Slide>()
    private val items = JBList(rows)
    private val counter = JBLabel()

    init {
        search.textEditor.onTextChanged { render() }
        items.selectionMode = ListSelectionModel.SINGLE_SELECTION
        items.cellRenderer = SlideCard()
        items.fixedCellHeight = JBUI.scale(114)
        items.getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke("ENTER"), "qd.slide")
        items.actionMap.put("qd.slide", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) = jump(items.selectedIndex)
        })
        items.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e) || e.clickCount != 1) return
                val index = items.locationToIndex(e.point)
                if (index >= 0 && items.getCellBounds(index, index).contains(e.point)) jump(index)
            }
        })
        items.addListSelectionListener { if (!it.valueIsAdjusting) updateCount() }
        val buttons = toolbar("QuarkdownSlides",
            bookAction(message("qd.slides.prev"), AllIcons.Actions.MoveUp, { items.selectedIndex > 0 }) {
                jump(items.selectedIndex - 1)
            },
            bookAction(message("qd.slides.next"), AllIcons.Actions.MoveDown, { items.selectedIndex + 1 < rows.size }) {
                jump(items.selectedIndex + 1)
            },
        )
        add(JPanel(MigLayout("insets 6 8 6 8, fillx", "[grow,fill][][]")).apply {
            add(search, "width 65:180")
            add(counter)
            add(buttons, "width pref!")
        }, BorderLayout.NORTH)
        add(JBScrollPane(items).apply {
            border = JBUI.Borders.empty()
            horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        })
        EditorFactory.getInstance().eventMulticaster.addCaretListener(this, this)
    }

    override fun render() {
        val deck = view.deck
        val query = search.text.trim()
        val filtered = deck?.slides.orEmpty().filter { slide ->
            query.isEmpty() || slide.number.toString() == query || slide.title.contains(query, true) ||
                slide.path.substringAfterLast('/').contains(query, true) || slide.lines.any { it.contains(query, true) }
        }
        rows.clear()
        rows.addAll(filtered)
        items.emptyText.text = message(if (deck == null) "qd.slides.help" else "qd.slides.empty")
        if (!rows.isEmpty) {
            items.selectedIndex = 0
            follow()
        }
        updateCount()
    }

    private fun jump(index: Int) {
        if (index !in 0 until rows.size) return
        val slide = rows[index]
        items.selectedIndex = index
        items.ensureIndexIsVisible(index)
        open(slide.path, slide.offset)
    }

    private fun updateCount() {
        val total = view.deck?.slides?.size ?: 0
        counter.text = if (total == 0) "" else "${items.selectedValue?.number ?: "–"} / $total"
    }

    override fun caretPositionChanged(event: CaretEvent) {
        if (event.editor.project == project && isShowing && event.editor.contentComponent.isShowing) follow()
    }

    private fun follow() {
        val deck = view.deck ?: return
        val editor = FileEditorManager.getInstance(project).selectedTextEditor ?: return
        val file = FileDocumentManager.getInstance().getFile(editor.document) ?: return
        val current = deck.at(file.path, editor.caretModel.offset) ?: return
        if (current == items.selectedValue) return
        val index = rows.indexOf(current)
        if (index >= 0) {
            items.selectedIndex = index
            items.ensureIndexIsVisible(index)
        }
    }

    private inner class SlideCard : JPanel(BorderLayout(JBUI.scale(12), 0)), ListCellRenderer<Slide> {
        private val preview = PageSketch(Sketch("", PagePalette.PAPERWHITE, "", "slides"))
        private val headline = plainLabel().apply { font = font.deriveFont(Font.BOLD) }
        private val excerpt = plainLabel()
        private val path = plainLabel()

        private fun plainLabel() = JBLabel().apply { putClientProperty("html.disable", true) }

        init {
            border = JBUI.Borders.empty(5, 10)
            preview.preferredSize = JBUI.size(166, 104)
            add(preview, BorderLayout.WEST)
            add(JPanel(MigLayout("insets 0, fill, wrap 1, gapy 3", "[grow,fill]", "[]push[][]")).apply {
                isOpaque = false
                add(headline, "gaptop 9, width 0:110")
                add(excerpt, "width 0:110")
                add(path, "gapbottom 9, width 0:110")
            })
        }

        override fun getListCellRendererComponent(
            list: JList<out Slide>, value: Slide, index: Int, selected: Boolean, focused: Boolean,
        ): Component {
            val width = if (list.width <= 0) JBUI.scale(166)
                else (list.width - JBUI.scale(146)).coerceIn(JBUI.scale(114), JBUI.scale(166))
            if (preview.preferredSize.width != width) preview.preferredSize = java.awt.Dimension(width, JBUI.scale(104))
            background = if (selected) list.selectionBackground else list.background
            headline.foreground = if (selected) list.selectionForeground else list.foreground
            excerpt.foreground = headline.foreground
            path.foreground = ColorUtil.mix(background, headline.foreground, .78)
            val deck = view.deck ?: return this
            val name = value.path.substringAfterLast('/')
            headline.text = "${value.number}.  ${value.title}"
            excerpt.text = value.lines.firstOrNull().orEmpty()
            path.text = name
            toolTipText = "<html>${escapeMarkup(value.title)}<br>${escapeMarkup(name)}</html>"
            preview.value = Sketch(value.title, deck.palette, deck.layout, "slides", footer = value.number.toString(),
                lines = value.lines)
            return this
        }
    }
}
