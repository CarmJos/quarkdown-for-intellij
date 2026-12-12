package cc.carm.plugin.intellij.quarkdown.ui.book

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.action.AuthoringAction
import cc.carm.plugin.intellij.quarkdown.action.EditorInsertion
import cc.carm.plugin.intellij.quarkdown.action.authoringTask
import cc.carm.plugin.intellij.quarkdown.action.editorMessage
import cc.carm.plugin.intellij.quarkdown.book.BibEntry
import cc.carm.plugin.intellij.quarkdown.book.BookReferences
import cc.carm.plugin.intellij.quarkdown.book.BookService
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.ui.ColorUtil
import com.intellij.ui.SearchTextField
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.miginfocom.swing.MigLayout
import java.awt.BorderLayout
import java.awt.Font
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.DefaultListModel
import javax.swing.JPanel
import javax.swing.SwingUtilities

internal class InsertCitationAction : AuthoringAction(message("qd.cite.open")) {
    override fun perform(project: Project, editor: Editor, file: VirtualFile) {
        val insertion = EditorInsertion(editor)
        val text = editor.document.text
        val field = BookReferences.fieldAt(text, insertion.start)?.takeIf { it.function == "cite" }
        val service = BookService.get(project)
        project.authoringTask {
            val entries = withContext(Dispatchers.Default) {
                service.current.entries(file.path).filterNot { it.key in field?.otherKeys.orEmpty() }
            }
            if (!insertion.isCurrent) return@authoringTask
            val dialog = CitationPicker(project, entries, field?.prefix.orEmpty())
            if (!dialog.showAndGet()) return@authoringTask
            val keys = dialog.selected.map { it.key }.distinct()
            if (keys.isEmpty()) return@authoringTask
            if (!insertion.isCurrent || !service.current.entries(file.path).map { it.key }.containsAll(keys)) {
                return@authoringTask project.editorMessage(message("qd.edit.stale"))
            }
            val change = BookReferences.replacement(text, insertion.start, insertion.end, keys.joinToString(", "), "cite")
            val doc = editor.document
            val psi = PsiDocumentManager.getInstance(project).getPsiFile(doc) ?: return@authoringTask
            WriteCommandAction.writeCommandAction(psi).withName(message("qd.cite.title")).run<RuntimeException> {
                if (!insertion.isCurrent) return@run
                doc.replaceString(change.start, change.end, change.value)
                editor.selectionModel.removeSelection()
                editor.caretModel.moveToOffset(change.start + change.value.length)
            }
        }
    }
}

private class CitationPicker(
    project: Project,
    private val entries: List<BibEntry>,
    prefix: String,
) : DialogWrapper(project, true) {
    private val search = SearchTextField(false)
    private val model = DefaultListModel<BibEntry>()
    private val list = JBList(model)
    private val status = JBLabel()
    val selected: List<BibEntry> get() = list.selectedValuesList

    init {
        title = message("qd.cite.title")
        setOKButtonText(message("qd.cite.title"))
        list.emptyText.text = message(if (entries.isEmpty()) "qd.cite.none" else "qd.cite.empty")
        val name = JBLabel().apply { font = font.deriveFont(Font.BOLD) }
        val detail = JBLabel()
        val row = JPanel(BorderLayout(0, JBUI.scale(2))).apply {
            border = JBUI.Borders.empty(5, 10)
            add(name, BorderLayout.NORTH)
            add(detail)
        }
        list.setCellRenderer { view, value, _, chosen, _ ->
            row.background = if (chosen) view.selectionBackground else view.background
            name.foreground = if (chosen) view.selectionForeground else view.foreground
            detail.foreground = if (chosen) view.selectionForeground else ColorUtil.mix(view.background, view.foreground, 0.8)
            name.putClientProperty("html.disable", true)
            detail.putClientProperty("html.disable", true)
            name.text = value.title.ifBlank { value.key }
            detail.text = listOf(value.key, value.author, value.year, value.path.substringAfterLast('/'))
                .filter(String::isNotBlank).joinToString("    ·    ")
            row.toolTipText = "<html>${escapeMarkup(value.description)}</html>"
            row
        }
        list.addListSelectionListener { if (!it.valueIsAdjusting) updateStatus() }
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2 && SwingUtilities.isLeftMouseButton(e) && !list.isSelectionEmpty) doOKAction()
            }
        })
        search.text = prefix
        search.textEditor.accessibleContext.accessibleName = message("qd.cite.search")
        search.textEditor.onTextChanged { filter() }
        search.textEditor.navigateList(list)
        init()
        isResizable = true
        filter()
    }

    override fun getPreferredFocusedComponent() = search.textEditor

    override fun createCenterPanel() = JPanel(MigLayout("insets 0, fill, wrap 1", "[fill,grow]")).apply {
        add(JBLabel(message("qd.cite.search")).apply { labelFor = search.textEditor })
        add(search)
        add(JBScrollPane(list), "width 340:550, height 130:260, grow, push")
        add(status, "width 0:420")
    }

    private fun filter() {
        val query = search.text.trim()
        model.clear()
        model.addAll(entries.filter { query.isEmpty() || it.matches(query) }.sortedBy { !it.key.equals(query, true) })
        if (!model.isEmpty) {
            list.selectedIndex = 0
            list.ensureIndexIsVisible(0)
        }
        updateStatus()
    }

    private fun updateStatus() {
        isOKActionEnabled = !list.isSelectionEmpty
        status.text = message("qd.cite.status", selected.map { it.key }.distinct().size, model.size)
    }
}
