package cc.carm.plugin.intellij.quarkdown.ui.book

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.QuarkdownIcons
import cc.carm.plugin.intellij.quarkdown.book.BookElement
import cc.carm.plugin.intellij.quarkdown.book.BookPage
import cc.carm.plugin.intellij.quarkdown.book.ChapterWriter
import cc.carm.plugin.intellij.quarkdown.book.SectionEdits
import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.ColoredTreeCellRenderer
import com.intellij.ui.SearchTextField
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.ui.JBUI
import net.miginfocom.swing.MigLayout
import java.awt.BorderLayout
import java.awt.GraphicsEnvironment
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.event.ActionEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.AbstractAction
import javax.swing.DefaultComboBoxModel
import javax.swing.DropMode
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JTree
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.TransferHandler
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel
import javax.swing.tree.TreePath
import javax.swing.tree.TreeSelectionModel

internal class OutlineTab(project: Project) : BookTab(project, message("qd.outline.title")) {
    private data class Entry(val page: BookPage, val element: BookElement? = null) {
        val key get() = page.path + ":" + (element?.anchor?.takeIf { it.isNotBlank() } ?: element?.start ?: -1)
        override fun toString() = element?.title ?: page.name
    }

    private data class Choice(val label: String, val path: String? = null, val follow: Boolean = true) {
        override fun toString() = label
    }

    private val roots = ComboBox<Choice>()
    private val search = SearchTextField(false)
    private val tree = Tree(DefaultMutableTreeNode())
    private val summary = JBLabel()
    private var rendering = false
    private var modelRoot: String? = null
    private var modelQuery = ""
    private val selected get() = entry(tree.selectionPath)

    init {
        roots.toolTipText = message("qd.book.main")
        roots.addActionListener {
            if (!rendering) {
                val choice = roots.selectedItem as? Choice ?: return@addActionListener
                if (choice.follow) books.chooseMain(view.snapshot.files[choice.path]) else books.followMain(false)
            }
        }
        search.textEditor.emptyText.text = message("qd.outline.search")
        search.textEditor.onTextChanged { rebuild() }
        val tools = toolbar("QuarkdownBookOutline",
            bookAction(message("qd.outline.up"), AllIcons.Actions.MoveUp, { sibling(-1) != null }) { move(-1) },
            bookAction(message("qd.outline.down"), AllIcons.Actions.MoveDown, { sibling(1) != null }) { move(1) },
            bookAction(message("qd.outline.expand"), AllIcons.Actions.Expandall) { expandAll() },
            bookAction(message("qd.outline.collapse"), AllIcons.Actions.Collapseall) {
                for (row in tree.rowCount - 1 downTo 0) tree.collapseRow(row)
            },
            bookAction(message("qd.outline.refresh"), AllIcons.Actions.Refresh) { books.refresh() },
        )
        add(JPanel(MigLayout("insets 8 8 0 8, fillx, wrap 1", "[grow,fill]")).apply {
            add(roots, "width 80:200")
            add(search, "width 80:200")
            add(tools)
        }, BorderLayout.NORTH)

        tree.isRootVisible = false
        tree.showsRootHandles = true
        tree.selectionModel.selectionMode = TreeSelectionModel.SINGLE_TREE_SELECTION
        tree.cellRenderer = Renderer()
        tree.rowHeight = JBUI.scale(25)
        tree.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (SwingUtilities.isLeftMouseButton(e) && tree.getPathForLocation(e.x, e.y) != null) {
                    navigate(e.clickCount > 1)
                }
            }
        })
        tree.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("ENTER"), "qd.open")
        tree.actionMap.put("qd.open", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) { navigate(true) }
        })
        if (!GraphicsEnvironment.isHeadless()) {
            tree.dragEnabled = true
            tree.dropMode = DropMode.ON
            tree.transferHandler = Reorder()
        }
        add(JBScrollPane(tree).apply { border = JBUI.Borders.empty() }, BorderLayout.CENTER)
        summary.border = JBUI.Borders.empty(7, 10)
        add(summary, BorderLayout.SOUTH)
    }

    override fun render() {
        rendering = true
        try {
            val choice = view.selection
            val candidates = view.current?.let { view.graph.select(it).candidates }.orEmpty()
            val auto = candidates.singleOrNull() ?: view.current
            val items = mutableListOf(
                Choice(message("qd.outline.auto", auto?.substringAfterLast('/') ?: "—")),
                Choice(message("qd.outline.editor"), follow = false),
            )
            val manual = view.snapshot.preferred
            val choices = (candidates + listOfNotNull(view.current, manual)).distinct()
            for (path in choices) if (path in view.snapshot.files) items.add(Choice(books.pathInProject(path), path))
            roots.model = DefaultComboBoxModel(items.toTypedArray())
            roots.selectedItem = if (!view.snapshot.follow) items[1] else {
                items.firstOrNull { it.path == manual && choice?.manual == true } ?: items[0]
            }
            roots.isEnabled = view.documents.isNotEmpty()
            summary.text = when {
                view.graph.incomplete -> message("qd.outline.partial")
                choice?.ambiguous == true -> message("qd.outline.shared")
                else -> message("qd.outline.stats", view.chapters.size, view.stats.total, view.stats.minutes)
            }
            summary.toolTipText = summary.text
            rebuild()
        } finally {
            rendering = false
        }
    }

    private fun rebuild() {
        val query = search.text.trim()
        val preserve = view.main == modelRoot && modelQuery == query
        val previous = selected?.key
        val collapsed = if (preserve) (0 until tree.rowCount).mapNotNull { row ->
            if (tree.isCollapsed(row)) entry(tree.getPathForRow(row))?.key else null
        }.toSet() else emptySet()
        modelRoot = view.main
        modelQuery = query
        val root = DefaultMutableTreeNode()
        var selection: TreePath? = null
        val pending = mutableListOf<TreePath>()
        for (page in view.documents) {
            val file = DefaultMutableTreeNode(Entry(page))
            val levels = mutableListOf<Pair<Int, DefaultMutableTreeNode>>()
            val all = query.isEmpty() || page.name.contains(query, true)
            for (element in page.outline) {
                if (!all && !element.title.contains(query, true) && !element.id.contains(query.removePrefix("#"), true)) continue
                if (element.level != 0) while (levels.isNotEmpty() && levels.last().first >= element.level) {
                    levels.removeAt(levels.lastIndex)
                }
                val item = DefaultMutableTreeNode(Entry(page, element))
                (levels.lastOrNull()?.second ?: file).add(item)
                if (element.level > 0) levels.add(element.level to item)
            }
            if (!all && file.childCount == 0) continue
            root.add(file)
            val nodes = file.preorderEnumeration()
            while (nodes.hasMoreElements()) {
                val node = nodes.nextElement() as DefaultMutableTreeNode
                val key = (node.userObject as Entry).key
                if (key == previous) selection = TreePath(node.path)
                if (key in collapsed) pending.add(TreePath(node.path))
            }
        }
        tree.emptyText.text = message(if (query.isEmpty()) "qd.outline.empty" else "qd.outline.noMatches")
        tree.model = DefaultTreeModel(root)
        if (root.childCount <= 80 || query.isNotEmpty()) expandAll()
        for (path in pending.asReversed()) tree.collapsePath(path)
        if (selection != null && tree.isVisible(selection)) tree.selectionPath = selection
    }

    private fun expandAll() {
        var row = 0
        while (row < tree.rowCount) tree.expandRow(row++)
    }

    private fun entry(path: TreePath?): Entry? =
        (path?.lastPathComponent as? DefaultMutableTreeNode)?.userObject as? Entry

    private fun navigate(focus: Boolean) {
        val item = selected ?: return
        open(item.page.path, item.element?.start ?: 0, focus)
    }

    private fun sibling(delta: Int): BookElement? {
        val item = selected ?: return null
        val heading = item.element?.takeIf { it.level > 0 } ?: return null
        val entries = SectionEdits.siblings(item.page, heading)
        val index = entries.indexOf(heading)
        return if (index < 0) null else entries.getOrNull(index + delta)
    }

    private fun move(delta: Int) {
        val item = selected ?: return
        ChapterWriter.move(project, item.page, item.element ?: return, sibling(delta) ?: return)
    }

    private inner class Reorder : TransferHandler() {
        private var dragging: Entry? = null
        override fun getSourceActions(c: JComponent) = MOVE
        override fun createTransferable(c: JComponent): Transferable? {
            val row = selected?.takeIf { (it.element?.level ?: 0) > 0 } ?: return null
            dragging = row
            return StringSelection(row.toString())
        }

        override fun exportDone(source: JComponent, data: Transferable?, action: Int) { dragging = null }
        override fun canImport(support: TransferSupport): Boolean {
            val start = dragging ?: return false
            if (!support.isDrop || support.component !== tree) return false
            val target = entry((support.dropLocation as? JTree.DropLocation)?.path) ?: return false
            val from = start.element ?: return false
            val to = target.element ?: return false
            return start.page === target.page && from != to && to in SectionEdits.siblings(start.page, from)
        }

        override fun importData(support: TransferSupport): Boolean {
            if (!canImport(support)) return false
            val start = dragging ?: return false
            val target = entry((support.dropLocation as JTree.DropLocation).path)?.element ?: return false
            val from = start.element ?: return false
            SwingUtilities.invokeLater { if (!project.isDisposed) ChapterWriter.move(project, start.page, from, target) }
            return true
        }
    }

    private inner class Renderer : ColoredTreeCellRenderer() {
        override fun customizeCellRenderer(tree: JTree, value: Any?, selected: Boolean, expanded: Boolean, leaf: Boolean,
                                           row: Int, hasFocus: Boolean) {
            val entry = (value as? DefaultMutableTreeNode)?.userObject as? Entry ?: return
            val item = entry.element
            if (item == null) {
                icon = QuarkdownIcons.FILE
                append(entry.page.name, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
                val suffix = if (entry.page in view.chapters) message("qd.stats.words", entry.page.stats.total) else message("qd.outline.linked")
                append("   $suffix", SimpleTextAttributes.GRAYED_ATTRIBUTES)
            } else {
                icon = item.kind.icon
                append(item.title.ifBlank { message("qd.outline.untitled") }.take(100))
                if (item.id.isNotBlank()) append("   #${item.id}", SimpleTextAttributes.GRAYED_ATTRIBUTES)
            }
        }
    }
}
