package cc.carm.plugin.intellij.quarkdown.ui.book

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.action.AuthoringAction
import cc.carm.plugin.intellij.quarkdown.action.EditorInsertion
import cc.carm.plugin.intellij.quarkdown.action.authoringTask
import cc.carm.plugin.intellij.quarkdown.action.editorMessage
import cc.carm.plugin.intellij.quarkdown.book.BookElement
import cc.carm.plugin.intellij.quarkdown.book.BookPage
import cc.carm.plugin.intellij.quarkdown.book.BookPaths
import cc.carm.plugin.intellij.quarkdown.book.BookReferences
import cc.carm.plugin.intellij.quarkdown.book.BookService
import cc.carm.plugin.intellij.quarkdown.lang.latex.QuarkdownLatexPreviewSource
import cc.carm.plugin.intellij.quarkdown.lang.quarkdownSource
import cc.carm.plugin.intellij.quarkdown.lang.reference.QuarkdownReferenceLabelResolver.Kind
import cc.carm.plugin.intellij.quarkdown.lang.table.QuarkdownTableParser
import cc.carm.plugin.intellij.quarkdown.ui.preview.JcefSupport
import cc.carm.plugin.intellij.quarkdown.ui.preview.QuarkdownLatexPreviewView
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.SearchTextField
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.miginfocom.swing.MigLayout
import java.awt.BorderLayout
import java.awt.event.ActionEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.AbstractAction
import javax.swing.DefaultListModel
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.KeyStroke
import javax.swing.ListSelectionModel
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import javax.swing.table.DefaultTableModel

internal class InsertReferenceAction : AuthoringAction(message("qd.ref.open")) {
    override fun perform(project: Project, editor: Editor, file: VirtualFile) {
        val insertion = EditorInsertion(editor)
        val source = editor.document.quarkdownSource()
        val snapshot = BookService.get(project).current
        val prefix = BookReferences.fieldAt(source.text, insertion.start)?.takeIf { it.function == "ref" }?.prefix.orEmpty()
        project.authoringTask {
            val pages = withContext(Dispatchers.Default) {
                BookReferences.pages(snapshot, file.path, source).onEach { it.outline }
            }
            if (!insertion.isCurrent) return@authoringTask
            val dialog = ReferencePicker(project, pages, snapshot.graph.select(file.path, snapshot.preferred).main, prefix)
            if (!dialog.showAndGet()) return@authoringTask
            val item = dialog.chosen ?: return@authoringTask
            val id = dialog.identifier
            val page = pages.first { it.path == item.owner }
            val targetFile = if (item.owner == file.path) file else snapshot.files[item.owner]
            val target = targetFile?.takeIf { it.isValid && it.path == item.owner }
                ?.let { FileDocumentManager.getInstance().getDocument(it) }
            if (!insertion.isCurrent || target == null || target.text != page.text) {
                return@authoringTask project.editorMessage(message("qd.edit.stale"))
            }
            val change = BookReferences.replacement(source.text, insertion.start, insertion.end, id)
            val label = BookReferences.addLabel(page, item, id)
            val doc = editor.document
            if (label == null && item.id.isBlank() || target === doc && label != null && label.start in change.start..change.end) {
                return@authoringTask project.editorMessage(message("qd.ref.overlap"))
            }
            val manager = PsiDocumentManager.getInstance(project)
            val affected = if (label != null && target !== doc) listOf(doc, target) else listOf(doc)
            val psi = affected.map { manager.getPsiFile(it) ?: return@authoringTask }
            WriteCommandAction.writeCommandAction(project, psi).withName(message("qd.ref.title")).run<RuntimeException> {
                if (!insertion.isCurrent) return@run
                doc.replaceString(change.start, change.end, change.value)
                var caret = change.start + change.value.length
                if (label != null) {
                    val same = target === doc
                    val shift = if (same && label.start > change.end) change.value.length - (change.end - change.start) else 0
                    target.insertString(label.start + shift, label.value)
                    if (same && label.start < change.start) caret += label.value.length
                }
                editor.selectionModel.removeSelection()
                editor.caretModel.moveToOffset(caret)
            }
        }
    }
}

private class ReferencePicker(
    private val project: Project,
    private val pages: List<BookPage>,
    private val main: String,
    prefix: String,
) : DialogWrapper(project, true) {
    private val items = pages.flatMap { it.outline }.filter { it.id.isNotBlank() || it.labelOffset != null }
    private val existing = items.map { it.id.lowercase() }.toSet()
    private val search = SearchTextField(false)
    private val kind = ComboBox((listOf(message("qd.ref.allKinds")) + Kind.entries.map { message(it.labelKey) }).toTypedArray())
    private val chapter = ComboBox((listOf(message("qd.ref.allFiles")) +
        pages.map { BookService.get(project).pathInProject(it.path) }).toTypedArray())
    private val model = DefaultListModel<BookElement>()
    private val list = JBList(model)
    private val preview = JPanel(BorderLayout())
    private val label = JBTextField()
    private val note = JBLabel()
    private val formula by lazy { QuarkdownLatexPreviewView(project, disposable) }

    val chosen: BookElement? get() = list.selectedValue
    val identifier: String get() = chosen?.id?.takeIf { it.isNotBlank() } ?: label.text.trim()

    init {
        title = message("qd.ref.title")
        setOKButtonText(message("qd.ref.insert"))
        list.selectionMode = ListSelectionModel.SINGLE_SELECTION
        list.fixedCellHeight = JBUI.scale(28)
        list.emptyText.text = message("qd.ref.empty")
        list.cellRenderer = object : ColoredListCellRenderer<BookElement>() {
            override fun customizeCellRenderer(list: JList<out BookElement>, value: BookElement, index: Int,
                                               selected: Boolean, hasFocus: Boolean) {
                icon = value.kind.icon
                append(value.title.ifBlank { message("qd.outline.untitled") }.take(50))
                val suffix = if (value.id.isBlank()) message("qd.ref.new") else "#${value.id}"
                append("   $suffix", SimpleTextAttributes.GRAYED_ATTRIBUTES)
                append("   " + value.owner.substringAfterLast('/'), SimpleTextAttributes.GRAYED_ATTRIBUTES)
            }
        }
        list.addListSelectionListener { if (!it.valueIsAdjusting) showPreview() }
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2 && SwingUtilities.isLeftMouseButton(e) && chosen != null) doOKAction()
            }
        })
        search.text = prefix
        search.textEditor.emptyText.text = message("qd.ref.search")
        search.textEditor.onTextChanged { filter() }
        search.textEditor.navigateList(list)
        kind.addActionListener { filter() }
        chapter.addActionListener { filter() }
        init()
        isResizable = true
        filter()
    }

    override fun getPreferredFocusedComponent() = search.textEditor

    override fun createCenterPanel() = JPanel(MigLayout("insets 0, fill, wrap 2", "[grow,fill]10[grow,fill]")).apply {
        add(search, "span 2, growx")
        add(kind, "width 120:230")
        add(chapter, "width 120:260")
        add(JBScrollPane(list), "span 2, width 390:550, height 110:190, grow, push")
        add(preview, "span 2, growx, width 0:500, height 90:125:165, gaptop 4")
        add(note, "span 2, growx, width 0:400")
        add(label, "span 2, growx")
    }

    override fun doValidate(): ValidationInfo? = when {
        chosen == null -> ValidationInfo(message("qd.ref.empty"), list)
        chosen?.id?.isNotBlank() == true -> null
        !identifier.matches(Regex("[a-zA-Z0-9_-]+")) -> ValidationInfo(message("qd.ref.invalid"), label)
        identifier.lowercase() in existing -> ValidationInfo(message("qd.ref.taken"), label)
        else -> null
    }

    private fun filter() {
        val previous = chosen?.takeIf { search.text.isBlank() }
        val type = Kind.entries.getOrNull(kind.selectedIndex - 1)
        val path = pages.getOrNull(chapter.selectedIndex - 1)?.path
        val text = search.text
        val filtered = items.filter { item ->
            (type == null || item.kind == type) && (path == null || item.owner == path) && BookReferences.matches(item, text)
        }.sortedBy { BookReferences.rank(it, text) }
        model.clear()
        model.addAll(filtered)
        if (filtered.isNotEmpty()) {
            list.selectedIndex = filtered.indexOf(previous).coerceAtLeast(0)
            list.ensureIndexIsVisible(list.selectedIndex)
        } else showPreview()
    }

    private fun showPreview() {
        preview.removeAll()
        val item = chosen
        isOKActionEnabled = item != null
        val create = item != null && item.id.isBlank()
        label.isEditable = create
        label.text = item?.let { BookReferences.propose(it, existing) }.orEmpty()
        note.text = when {
            item == null -> message("qd.ref.empty")
            create -> message("qd.ref.create", item.owner.substringAfterLast('/'))
            else -> message("qd.ref.existing", item.owner.substringAfterLast('/'))
        }
        note.toolTipText = note.text
        if (item != null) {
            val raw = item.preview.ifBlank { item.title }
            preview.add(JBScrollPane(JBTextArea(raw.take(1200)).apply {
                isEditable = false
                lineWrap = true
                wrapStyleWord = true
                border = JBUI.Borders.empty(8)
                caretPosition = 0
            }))
            when (item.kind) {
                Kind.TABLE -> QuarkdownTableParser.parse(raw.lines())?.let { table ->
                    val model = object : DefaultTableModel(table.headers.toTypedArray(), 0) {
                        override fun isCellEditable(row: Int, column: Int) = false
                    }
                    for (row in table.rows) model.addRow(row.toTypedArray())
                    preview.removeAll()
                    preview.add(JBScrollPane(JBTable(model)))
                }
                Kind.FIGURE -> loadImage(item)
                Kind.EQUATION -> if (TrustedProjects.isProjectTrusted(project) && JcefSupport.isAvailable() && formula.canRender) {
                    preview.removeAll()
                    preview.add(formula.component)
                    formula.render(raw, QuarkdownLatexPreviewSource.macros(pages.first { it.path == item.owner }.text), true)
                }
                else -> Unit
            }
        }
        preview.revalidate()
        preview.repaint()
    }

    private fun loadImage(item: BookElement) {
        val path = BookPaths.asset(item.owner, main, item.path ?: return) ?: return
        val app = ApplicationManager.getApplication()
        val modality = ModalityState.current()
        val width = JBUI.scale(420)
        val height = JBUI.scale(116)
        app.executeOnPooledThread {
            val icon = LocalThumbnail.load(path, width, height) ?: return@executeOnPooledThread
            app.invokeLater({
                if (!isDisposed && chosen === item) {
                    preview.removeAll()
                    preview.add(JBLabel(icon, SwingConstants.CENTER))
                    preview.revalidate()
                    preview.repaint()
                }
            }, modality)
        }
    }
}

/** Keep typing in the filter while stepping through its results with the keyboard. */
internal fun JComponent.navigateList(list: JList<*>) {
    for ((key, step) in listOf("UP" to -1, "DOWN" to 1)) {
        val action = "quarkdown.navigate.$key"
        getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key), action)
        actionMap.put(action, object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) {
                if (list.model.size == 0) return
                list.selectedIndex = (list.selectedIndex + step).coerceIn(0, list.model.size - 1)
                list.ensureIndexIsVisible(list.selectedIndex)
            }
        })
    }
}
