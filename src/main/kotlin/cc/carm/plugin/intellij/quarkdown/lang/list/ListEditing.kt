package cc.carm.plugin.intellij.quarkdown.lang.list

import cc.carm.plugin.intellij.quarkdown.lang.lexer.QuarkdownTokenTypes
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.util.TextRange

/** The marker, including its exact whitespace. Source offsets are relative to the line. */
internal data class ListItem(
    val indent: String,
    val digits: String,
    val marker: String,
    val gap: String,
    val check: String,
    val content: String,
) {
    val ordered get() = digits.isNotEmpty()
    val contentStart get() = indent.length + digits.length + marker.length + gap.length + check.length
    val number get() = digits.toIntOrNull()
    val columns get() = indent.sumOf { if (it == '\t') 4 else 1 }
    fun numberText(value: Int) = value.toString().padStart(if (digits.startsWith('0')) digits.length else 0, '0')

    fun nextPrefix(): String {
        val next = number?.let { numberText(it + 1) }.orEmpty()
        return indent + next + marker + gap + if (check.isEmpty()) "" else "[ ]" + check.drop(3)
    }

    companion object {
        private val pattern = Regex("""^([ \t]*)(?:([0-9]{1,9})([.)])|([-*+]))([ \t]+)(\[[ xX]][ \t]+)?(.*)$""")
        private val rule = Regex("""^(?:-[ \t]*){3,}$|^(?:\*[ \t]*){3,}$""")
        fun parse(line: String): ListItem? {
            val m = pattern.matchEntire(line) ?: return null
            if (line.trimStart().matches(rule)) return null
            val (indent, digits, sep, bullet, gap, check, rest) = m.destructured
            return ListItem(indent, digits, sep + bullet, gap, check, rest)
        }
    }
}

internal object ListEditing {
    fun line(document: Document, index: Int): String =
        document.getText(TextRange(document.getLineStartOffset(index), document.getLineEndOffset(index)))

    /** Consult the document highlighter so quoted examples in fenced code and call arguments stay literal. */
    fun item(editor: Editor, index: Int): ListItem? {
        val document = editor.document
        if (index !in 0 until document.lineCount) return null
        val parsed = ListItem.parse(line(document, index)) ?: return null
        val pos = document.getLineStartOffset(index) + parsed.indent.length
        val iterator = editor.highlighter.createIterator(pos)
        if (iterator.atEnd() || iterator.tokenType != QuarkdownTokenTypes.LIST_MARKER) return null
        return parsed
    }

    fun enter(editor: Editor, offset: Int): Boolean {
        if (editor.isViewer || editor.caretModel.caretCount != 1 || editor.selectionModel.hasSelection()) return false
        val doc = editor.document
        val row = doc.getLineNumber(offset)
        val item = item(editor, row) ?: return false
        val start = doc.getLineStartOffset(row)
        if (offset < start + item.contentStart) return false
        if (item.content.isBlank()) {
            doc.deleteString(start, doc.getLineEndOffset(row))
            editor.caretModel.moveToOffset(start)
        } else {
            val inserted = "\n" + item.nextPrefix()
            doc.insertString(offset, inserted)
            editor.caretModel.moveToOffset(offset + inserted.length)
            if (item.ordered) renumberFollowing(doc, row + 2, item, item.number!! + 2)
        }
        return true
    }

    /** Only peers of the same list are renumbered. Descendants keep their own sequence. */
    fun renumberFollowing(doc: Document, from: Int, model: ListItem, next: Int) {
        var n = next
        for (row in from until doc.lineCount) {
            val line = line(doc, row)
            val peer = ListItem.parse(line)
            if (peer == null) {
                if (line.isNotBlank() && line.takeWhile { it.isWhitespace() }.length > model.indent.length) continue
                break
            }
            if (peer.columns > model.columns) continue
            if (peer.columns < model.columns || peer.marker != model.marker) break
            val value = peer.numberText(n++)
            if (value == peer.digits) continue
            val start = doc.getLineStartOffset(row) + peer.indent.length
            doc.replaceString(start, start + peer.digits.length, value)
        }
    }

    /** Shift the item's subtree as a unit, including indented continuation lines. */
    fun shift(editor: Editor, out: Boolean): Boolean {
        val doc = editor.document
        val caret = editor.caretModel.currentCaret
        val row = doc.getLineNumber(caret.offset)
        val item = item(editor, row) ?: return false
        val previous = if (row > 0) item(editor, row - 1) else null
        val delta = if (out) {
            if (item.indent.isEmpty()) return false
            var parent = row - 1
            while (parent >= 0) {
                val peer = ListItem.parse(line(doc, parent)) ?: break
                if (peer.columns < item.columns) break
                parent--
            }
            val ancestor = if (parent >= 0) ListItem.parse(line(doc, parent)) else null
            when {
                ancestor != null && item.indent.startsWith(ancestor.indent) -> ancestor.indent.length - item.indent.length
                item.indent.endsWith('\t') -> -1
                else -> -minOf(item.indent.takeLastWhile { it == ' ' }.length, 2)
            }
        } else {
            if (previous != null && previous.columns == item.columns) {
                previous.contentStart - previous.indent.length - previous.check.length
            } else 2
        }
        var last = row
        for (i in row + 1 until doc.lineCount) {
            val nested = line(doc, i)
            if (nested.isBlank() || nested.takeWhile { it.isWhitespace() }.length <= item.indent.length) break
            last = i
        }
        val oldCaret = caret.offset
        for (i in last downTo row) {
            val start = doc.getLineStartOffset(i)
            if (delta > 0) doc.insertString(start, " ".repeat(delta))
            else doc.deleteString(start, start - delta)
        }
        caret.moveToOffset((oldCaret + delta).coerceAtLeast(doc.getLineStartOffset(row)))
        if (item.ordered) {
            if (!out) renumberFollowing(doc, last + 1, item, item.number!!)
            val shifted = ListItem.parse(line(doc, row)) ?: return true
            var next = 1
            for (i in row - 1 downTo 0) {
                val peer = ListItem.parse(line(doc, i)) ?: break
                if (peer.columns <= shifted.columns) {
                    if (peer.columns == shifted.columns && peer.marker == shifted.marker) next = peer.number!! + 1
                    break
                }
            }
            renumberFollowing(doc, row, shifted, next)
        }
        return true
    }
}
