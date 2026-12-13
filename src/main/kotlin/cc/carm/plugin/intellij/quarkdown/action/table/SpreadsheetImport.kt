package cc.carm.plugin.intellij.quarkdown.action.table

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.action.AuthoringAction
import cc.carm.plugin.intellij.quarkdown.action.EditorInsertion
import cc.carm.plugin.intellij.quarkdown.action.authoringTask
import cc.carm.plugin.intellij.quarkdown.action.editorMessage
import cc.carm.plugin.intellij.quarkdown.lang.QuarkdownSource
import cc.carm.plugin.intellij.quarkdown.lang.lexer.QuarkdownTokenTypes
import cc.carm.plugin.intellij.quarkdown.lang.quarkdownSource
import cc.carm.plugin.intellij.quarkdown.lang.table.DelimitedTable
import cc.carm.plugin.intellij.quarkdown.lang.table.QuarkdownTableByRows
import cc.carm.plugin.intellij.quarkdown.lang.table.QuarkdownTableParser
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.miginfocom.swing.MigLayout
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JTable
import javax.swing.table.AbstractTableModel

internal class ImportSpreadsheetAction : AuthoringAction(message("qd.sheet.import")) {
    override fun perform(project: Project, editor: Editor, file: VirtualFile) {
        val descriptor = FileChooserDescriptorFactory.singleFile()
            .withExtensionFilter(message("qd.sheet.files"), "csv", "tsv")
            .withTitle(message("qd.sheet.import"))
        FileChooser.chooseFile(descriptor, project, editor.contentComponent, file.parent) { selected ->
            SpreadsheetImport.file(editor, File(selected.path))
        }
    }
}

internal object SpreadsheetImport {
    fun supports(file: File) = file.extension.lowercase() in setOf("csv", "tsv")

    fun file(editor: Editor, source: File) {
        val project = editor.project ?: return
        val target = EditorInsertion(editor)
        project.authoringTask {
            val input = withContext(Dispatchers.IO) { readSheet(source) }
            if (editor.isDisposed) return@authoringTask
            when {
                !target.isCurrent -> project.editorMessage(message("qd.edit.stale"))
                input == null -> project.editorMessage(message("qd.sheet.invalid"))
                else -> show(target, input.first, input.second)
            }
        }
    }

    /** Support UTF-8 and BOM-marked UTF-16 exports. Refuse malformed data instead of replacing characters. */
    internal fun readSheet(source: File): Pair<String, List<List<String>>>? {
        if (!supports(source) || !source.isFile || source.length() > DelimitedTable.MAX_BYTES) return null
        val raw = try {
            val bytes = source.inputStream().use { it.readNBytes(DelimitedTable.MAX_BYTES + 1) }
            if (bytes.size > DelimitedTable.MAX_BYTES) return null
            val charset = when (bytes.take(2)) {
                listOf((-1).toByte(), (-2).toByte()), listOf((-2).toByte(), (-1).toByte()) -> Charsets.UTF_16
                else -> Charsets.UTF_8
            }
            charset.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
        } catch (_: IOException) {
            return null
        }
        val delimiter = if (source.extension.equals("tsv", true)) '\t' else ','
        val rows = if (delimiter == '\t') DelimitedTable.parse(raw, delimiter)
        else DelimitedTable.detect(raw, explicit = true) ?: DelimitedTable.parse(raw, delimiter)
        return raw to (rows ?: return null)
    }

    enum class Paste { OTHER, TEXT, HANDLED }

    /** A spreadsheet may advertise both cells and a bitmap. Literal contexts need the cells as text. */
    fun paste(editor: Editor, text: String): Paste {
        if (!text.contains('\n') && !text.contains('\r')) return Paste.OTHER
        val rows = DelimitedTable.detect(text) ?: return Paste.OTHER
        if (editor.isViewer || editor.caretModel.caretCount > 1 || !editor.document.isWritable) return Paste.TEXT
        val target = EditorInsertion(editor)
        if (prefersText(target)) return Paste.TEXT
        show(target, text, rows)
        return Paste.HANDLED
    }

    // A link being edited may have an empty URL or no closing parenthesis yet.
    private val linkPrefix = Regex("""][ \t]*\([^)]*$""")
    private val argumentTokens = setOf(
        QuarkdownTokenTypes.FUNCTION_PARAMS, QuarkdownTokenTypes.FUNCTION_BRACE_CLOSE, QuarkdownTokenTypes.ID_TAG,
    )

    internal fun prefersText(target: EditorInsertion): Boolean {
        val doc = target.editor.document
        // Give an unfinished fence or comment at EOF a character at the insertion point to classify.
        val atEnd = target.start == doc.textLength
        val source = if (atEnd) QuarkdownSource(doc.text + " ") else doc.quarkdownSource()
        if (source.intersects(target.start, maxOf(target.start + 1, target.end))) return true
        val lineStart = doc.getLineStartOffset(doc.getLineNumber(target.start))
        if (linkPrefix.containsMatchIn(doc.charsSequence.subSequence(lineStart, target.start))) return true
        if (atEnd && target.start == 0) return false
        val iterator = target.editor.highlighter.createIterator(if (atEnd) target.start - 1 else target.start)
        if (iterator.atEnd()) return false
        val type = iterator.tokenType
        return if (atEnd) type == QuarkdownTokenTypes.FUNCTION_BRACE_OPEN || type == QuarkdownTokenTypes.FUNCTION_PARAMS
        else type in argumentTokens
    }

    private fun show(target: EditorInsertion, raw: String, rows: List<List<String>>) {
        val project = target.editor.project ?: return
        val choice = SpreadsheetDialog(project, rows)
        if (!choice.showAndGet()) return
        val table = DelimitedTable.toTable(rows, choice.hasHeader, choice.alignNumbers)
        val text = when (choice.output) {
            SheetOutput.TEXT -> raw.replace("\r\n", "\n").replace('\r', '\n')
            SheetOutput.MARKDOWN -> QuarkdownTableParser.build(table).joinToString("\n")
            SheetOutput.BY_ROWS -> QuarkdownTableByRows.build(
                table.copy(rows = table.rows.ifEmpty { listOf(List(table.columnCount) { "" }) })
            ).joinToString("\n")
            SheetOutput.GRID -> {
                val dialog = TableEditorDialog(project, liveFormatting = false)
                dialog.loadMarkdownTable(table, null, "")
                if (!dialog.showAndGet()) return
                dialog.buildReplacementLines().joinToString("\n")
            }
        }
        target.replace(message("qd.sheet.insert"), text, block = choice.output != SheetOutput.TEXT)
    }
}

internal enum class SheetOutput { MARKDOWN, BY_ROWS, GRID, TEXT }

internal class SpreadsheetDialog(
    project: Project, private val rows: List<List<String>>
) : DialogWrapper(project) {
    private val columns = rows.maxOf { it.size }
    private val formats = ComboBox(arrayOf(
        message("quarkdown.dialog.table.format.markdown"), message("quarkdown.dialog.table.format.tablebyrows"),
        message("qd.sheet.open.grid"), message("qd.sheet.plain")
    ))
    private val header = JBCheckBox(message("qd.sheet.header"), rows.size > 1)
    private val numbers = JBCheckBox(message("qd.sheet.numbers"), true)
    private val sample = JBTable(object : AbstractTableModel() {
        override fun getRowCount() = minOf(rows.size, 50)
        override fun getColumnCount() = columns
        override fun getValueAt(rowIndex: Int, columnIndex: Int) = rows[rowIndex].getOrNull(columnIndex).orEmpty()
    })

    val output get() = SheetOutput.entries[formats.selectedIndex]
    val hasHeader get() = header.isSelected
    val alignNumbers get() = numbers.isEnabled && numbers.isSelected

    init {
        title = message("qd.sheet.title")
        setOKButtonText(message("qd.sheet.insert"))
        formats.addActionListener {
            setOKButtonText(message(if (output == SheetOutput.GRID) "qd.sheet.next" else "qd.sheet.insert"))
            header.isEnabled = output != SheetOutput.TEXT
            numbers.isEnabled = output == SheetOutput.MARKDOWN || output == SheetOutput.GRID
        }
        init()
    }

    override fun getPreferredFocusedComponent() = formats

    override fun createCenterPanel(): JComponent {
        sample.autoResizeMode = JTable.AUTO_RESIZE_OFF
        sample.tableHeader.reorderingAllowed = false
        sample.cellSelectionEnabled = true
        sample.setShowGrid(true)
        sample.rowHeight = JBUI.scale(25)
        for (c in 0 until columns) {
            val metrics = sample.getFontMetrics(sample.font)
            sample.columnModel.getColumn(c).preferredWidth = (0 until sample.rowCount)
                .maxOf { metrics.stringWidth(sample.getValueAt(it, c).toString().take(60)) + JBUI.scale(22) }
                .coerceIn(JBUI.scale(94), JBUI.scale(260))
        }
        sample.fillAvailableColumns(JBUI.scale(510))
        sample.preferredScrollableViewportSize = JBUI.size(510, (sample.rowCount * 25).coerceIn(75, 240))
        return JPanel(MigLayout("insets 0, fillx, wrap 1", "[grow,fill]")).apply {
            add(JBLabel(message("qd.sheet.size", rows.size, columns)))
            add(JBScrollPane(sample), "grow, push")
            if (rows.size > sample.rowCount) add(JBLabel(message("qd.sheet.sample", sample.rowCount)))
            add(JPanel(MigLayout("insets 0, fillx", "[][grow,fill]")).apply {
                add(JBLabel(message("quarkdown.dialog.table.output.format")).apply { labelFor = formats })
                add(formats)
            }, "gaptop 8")
            add(header)
            add(numbers)
        }
    }
}

/** Preserve relative content widths and manual resizing, use empty space when the data is narrow. */
internal fun JTable.fillAvailableColumns(available: Int) {
    if (columnCount == 0) return
    val columns = (0 until columnCount).map { columnModel.getColumn(it) }
    val gap = available - columns.sumOf { it.preferredWidth }
    if (gap <= 0) return
    val extra = gap / columns.size
    var spare = gap % columns.size
    // Round equal widths together. Smaller groups can use pixels left over by larger groups.
    val groups = columns.groupBy { it.preferredWidth }.values.sortedByDescending { it.size }
    for (group in groups) {
        val bonus = if (spare >= group.size) 1 else 0
        spare -= bonus * group.size
        for (column in group) {
            column.preferredWidth += extra + bonus
            column.width = column.preferredWidth
        }
    }
}
