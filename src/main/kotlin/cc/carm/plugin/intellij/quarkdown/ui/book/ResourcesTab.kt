package cc.carm.plugin.intellij.quarkdown.ui.book

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import cc.carm.plugin.intellij.quarkdown.action.EditorInsertion
import cc.carm.plugin.intellij.quarkdown.action.authoringTask
import cc.carm.plugin.intellij.quarkdown.action.editorMessage
import cc.carm.plugin.intellij.quarkdown.book.BookPaths
import cc.carm.plugin.intellij.quarkdown.book.ResourceItem
import cc.carm.plugin.intellij.quarkdown.book.ResourceKind
import cc.carm.plugin.intellij.quarkdown.book.ResourceUse
import com.intellij.icons.AllIcons
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.SearchTextField
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import net.miginfocom.swing.MigLayout
import java.awt.BorderLayout
import java.awt.datatransfer.StringSelection
import javax.swing.DefaultComboBoxModel
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.SwingConstants

internal class ResourcesTab(project: Project, reader: BookReportReader) : ReportTab(project, message("qd.asset.title"), reader) {
    private val summary = JBLabel()
    private val search = SearchTextField(false)
    private val kind = ComboBox((listOf(message("qd.asset.all"), message("qd.asset.missing"), message("qd.asset.unused")) +
        ResourceKind.entries.map { message(it.key) }).toTypedArray())
    private val listing = BookList<ResourceItem> { item ->
        val status = when {
            item.missing -> message("qd.asset.missing")
            item.unused -> message("qd.asset.unused")
            item.uses.isEmpty() -> message("qd.asset.public")
            item.uses.size == 1 -> message("qd.asset.once")
            else -> message("qd.asset.usages", item.uses.size)
        }
        val icon = when {
            item.missing -> AllIcons.General.Warning
            item.kind == ResourceKind.IMAGE -> AllIcons.FileTypes.Image
            else -> report?.files?.get(item.path)?.fileType?.icon ?: AllIcons.FileTypes.Text
        }
        val path = report?.resources?.main?.let { BookPaths.relative(it, item.path) } ?: item.path
        BookRow(item.name, "$status   ·   $path", icon)
    }
    private val preview = JBLabel("", SwingConstants.CENTER)
    private val info = JBLabel()
    private val usage = ComboBox<String>()
    private val visit = JButton(message("qd.check.go"))
    private val relink = JButton(message("qd.asset.relink"))
    private val insert = JButton(message("qd.asset.insert"))
    private val copy = JButton(message("qd.asset.copy"))
    private val open = JButton(message("qd.asset.open"))
    private var thumbnail: Job? = null

    init {
        add(JPanel(MigLayout("insets 8 10 5 10, fillx, wrap 2", "[grow,fill][]")).apply {
            add(summary, "width 0:200")
            add(toolbar("QuarkdownBookAssets", bookAction(message("qd.outline.refresh"), AllIcons.Actions.Refresh) {
                books.refresh()
            }), "align right")
            add(search, "width 40:150")
            add(kind, "width 80:130")
        }, BorderLayout.NORTH)
        add(listing.pane)
        add(JPanel(MigLayout("insets 8 10 10 10, fillx, wrap 3", "[grow,fill][][]")).apply {
            add(preview, "span 3, growx, width 0:230, height 64:112:124, hidemode 3")
            add(info, "span 3, width 0:260, growx")
            add(usage, "width 55:135")
            add(visit)
            add(relink)
            add(open)
            add(copy)
            add(insert)
        }, BorderLayout.SOUTH)
        search.textEditor.emptyText.text = message("qd.asset.search")
        search.textEditor.onTextChanged { populate() }
        search.textEditor.navigateList(listing)
        kind.addActionListener { populate() }
        listing.onOpen { item -> if (!item.missing) go(item.path, 0) else selectedUse()?.let { go(it.owner, it.link.start) } }
        listing.addListSelectionListener { if (!it.valueIsAdjusting) showItem() }
        visit.addActionListener { selectedUse()?.let { go(it.owner, it.link.start) } }
        relink.addActionListener {
            val use = selectedUse() ?: return@addActionListener
            val page = report?.source?.graph?.pages?.get(use.owner) ?: return@addActionListener
            relink(page, use.link)
        }
        copy.addActionListener {
            val item = listing.selectedValue ?: return@addActionListener
            val main = view.main ?: return@addActionListener
            CopyPasteManager.getInstance().setContents(StringSelection(item.relative(view.current ?: main, main)))
        }
        insert.addActionListener { insertSelected() }
        open.addActionListener { listing.selectedValue?.let { go(it.path, 0) } }
        populate()
    }

    override fun populate() {
        val items = report?.resources?.items.orEmpty()
        val query = search.text.trim()
        val index = kind.selectedIndex
        val filtered = items.filter { item ->
            val include = when (index) {
                0 -> true
                1 -> item.missing
                2 -> item.unused
                else -> item.kind == ResourceKind.entries.getOrNull(index - 3)
            }
            include && (query.isBlank() || item.path.substringAfterLast('/').contains(query, true) ||
                item.uses.any { it.link.path.contains(query, true) || it.owner.substringAfterLast('/').contains(query, true) })
        }
        summary.text = message("qd.asset.count", items.size, items.count { it.missing }, items.count { it.unused })
        summary.toolTipText = if (report?.resources?.incomplete == true) message("qd.outline.partial") else summary.text
        listing.emptyText.text = when {
            view.main == null -> message("qd.outline.empty")
            report == null -> message("qd.check.wait")
            items.isEmpty() -> message("qd.asset.empty")
            else -> message("qd.outline.noMatches")
        }
        listing.replace(filtered) { previous, item -> previous.path == item.path }
        showItem()
    }

    private fun selectedUse(): ResourceUse? = listing.selectedValue?.uses?.getOrNull(usage.selectedIndex)

    private fun showItem() {
        thumbnail?.cancel()
        val item = listing.selectedValue
        preview.icon = null
        preview.text = ""
        preview.isVisible = item?.kind == ResourceKind.IMAGE && !item.missing
        val uses = item?.uses.orEmpty()
        usage.model = DefaultComboBoxModel(uses.map { report?.location(it.owner, it.link.start) ?: it.owner }.toTypedArray())
        usage.isEnabled = uses.isNotEmpty()
        visit.isEnabled = usage.isEnabled
        relink.isEnabled = usage.isEnabled
        insert.isEnabled = item?.canInsert == true
        open.isEnabled = item?.file != null
        copy.isEnabled = item != null
        info.text = if (item == null) "" else listOfNotNull(message(item.kind.key),
            item.file?.let { StringUtil.formatFileSize(it.size, " ", 1) },
            if (item.unused) message("qd.asset.review") else null).joinToString("   ·   ")
        info.toolTipText = info.text
        if (item != null && preview.isVisible) {
            val width = (this.width - JBUI.scale(24)).coerceIn(JBUI.scale(180), JBUI.scale(540))
            val height = JBUI.scale(110)
            thumbnail = project.authoringTask {
                val image = withContext(Dispatchers.IO) { LocalThumbnail.load(item.path, width, height) }
                if (listing.selectedValue === item) {
                    preview.icon = image
                    if (image == null) preview.text = message("qd.asset.noPreview")
                }
            }
        }
        revalidate()
        repaint()
    }

    private fun insertSelected() {
        val item = listing.selectedValue?.takeIf { it.canInsert } ?: return
        val editor = FileEditorManager.getInstance(project).selectedTextEditor
        val file = editor?.let { FileDocumentManager.getInstance().getFile(it.document) }
        if (editor == null || file?.fileType !is QuarkdownFileType || file.path != view.current) {
            return project.editorMessage(message("qd.asset.selectEditor"))
        }
        val main = view.main ?: return
        if (report?.files?.get(item.path)?.isValid != true) return books.refresh()
        val markup = item.markup(file.path, main)
        if (EditorInsertion(editor).replace(message("qd.asset.insert"), markup, block = markup.startsWith('.'))) {
            open(file.path, editor.caretModel.offset)
        }
    }

    override fun dispose() {
        thumbnail?.cancel()
        super.dispose()
    }
}
