package cc.carm.plugin.intellij.quarkdown.lang.format

import cc.carm.plugin.intellij.quarkdown.lang.QuarkdownSource
import cc.carm.plugin.intellij.quarkdown.lang.contentEnd
import cc.carm.plugin.intellij.quarkdown.lang.function.CallEdits
import cc.carm.plugin.intellij.quarkdown.lang.heading.QuarkdownHeadingSyntax
import cc.carm.plugin.intellij.quarkdown.lang.list.ListItem
import cc.carm.plugin.intellij.quarkdown.lang.table.QuarkdownTableModificationUtils
import cc.carm.plugin.intellij.quarkdown.lang.table.QuarkdownTableParser

internal data class FormatOptions(
    val arguments: Boolean = true,
    val continuations: Boolean = true,
    val tables: Boolean = true,
    val headings: Boolean = true,
    val blankLines: Boolean = true,
    val lists: Boolean = true,
    val cjk: Boolean = false,
)

internal data class SourceChange(val start: Int, val end: Int, val value: String)

/**
 * Plan independent, whole-line edits. Partial selections never rewrite a neighbouring
 * line or half a table. Existing hard breaks, indentation-sensitive bodies and
 * whitespace inside braces are significant Quarkdown data.
 */
internal object QuarkdownFormatter {
    private val continued = Regex("""[ \t]*\\[ \t]*\n[ \t]*""")
    private val horizontal = Regex("""[ \t]+""")
    private val eastAsianBoundary =
        Regex("""(?<=[\p{IsHan}\p{IsHiragana}\p{IsKatakana}\p{IsHangul}])(?=[A-Za-z0-9])|(?<=[A-Za-z0-9])(?=[\p{IsHan}\p{IsHiragana}\p{IsKatakana}\p{IsHangul}])""")

    fun plan(
        source: QuarkdownSource,
        options: FormatOptions,
        allowed: (start: Int, end: Int) -> Boolean = { _, _ -> true },
    ): List<SourceChange> {
        val text = source.text
        if (text.isEmpty()) return emptyList()
        val lines = text.split('\n')
        val starts = IntArray(lines.size)
        for (i in 1 until lines.size) starts[i] = starts[i - 1] + lines[i - 1].length + 1
        fun end(i: Int) = starts[i] + lines[i].length
        fun row(offset: Int) = starts.binarySearch(offset).let { if (it < 0) -it - 2 else it }

        var disabled = false
        val editable = BooleanArray(lines.size) { i ->
            if ("@formatter:off" in lines[i]) disabled = true
            val ok = !disabled && allowed(starts[i], end(i)) &&
                !source.intersects(starts[i], maxOf(starts[i] + 1, end(i)))
            if ("@formatter:on" in lines[i]) disabled = false
            ok
        }
        val active = BooleanArray(lines.size)
        val edits = mutableListOf<SourceChange>()
        val tables = QuarkdownTableModificationUtils.findTableBlocks(text)
        for (block in tables) {
            val range = row(block.startOffset)..row(block.endOffset)
            for (i in range) active[i] = true
            if (!options.tables || range.any { !editable[it] } || !allowed(block.startOffset, block.endOffset)) continue
            val indent = lines[range.first].takeWhile { it == ' ' || it == '\t' }
            // A malformed or interrupted table can be ambiguous with prose. Never
            // turn a neighbouring pipe-containing sentence into a synthetic row.
            if (range.any {
                    val line = lines[it]
                    !line.startsWith("$indent|") || !line.trimEnd().endsWith('|') || line.endsWith("  ")
                }) continue
            val table = QuarkdownTableParser.parse(block.lines) ?: continue
            val formatted = QuarkdownTableParser.build(table)
            if (formatted.size != range.count() || QuarkdownTableParser.parse(formatted) != table) continue
            for ((index, value) in formatted.withIndex()) {
                val i = range.first + index
                if (lines[i] != indent + value) edits.add(SourceChange(starts[i], end(i), indent + value))
            }
        }

        val tableLines = active.copyOf()
        for (call in source.calls) {
            val first = row(call.start)
            val last = row(call.contentEnd.coerceAtMost(text.length))
            if (call.contentEnd > text.length) {
                for (i in first..last) active[i] = true
                continue
            }
            val skip = (first..last).any { tableLines[it] || !editable[it] }
            for (i in first..last) active[i] = true
            if (skip) continue
            var prev = call.nameEnd
            for (arg in call.args) {
                val gap = text.substring(prev, arg.fullStart)
                val replacement = when {
                    horizontal.matches(gap) && options.arguments -> " "
                    continued.matches(gap) && options.continuations -> CallEdits.continuation(text, call.start, "    ")
                    else -> gap
                }
                if (gap != replacement && allowed(prev, arg.fullStart)) {
                    edits.add(SourceChange(prev, arg.fullStart, replacement))
                }
                prev = arg.fullEnd
            }
        }

        fun heading(i: Int) = options.headings && !active[i] && editable[i] &&
            lines[i].startsWith('#') && QuarkdownHeadingSyntax.parseHeadingLine(lines[i]) != null

        for (i in lines.indices) {
            if (!editable[i] || active[i]) continue
            val line = lines[i]
            if (line.isBlank()) {
                if (options.blankLines && line.isEmpty() && i > 0 && i < lines.lastIndex &&
                    editable[i - 1] && !active[i - 1] && lines[i - 1].isEmpty() &&
                    allowed(starts[i], starts[i + 1])) {
                    edits.add(SourceChange(starts[i], starts[i + 1], ""))
                }
                continue
            }
            var formatted = line
            if (options.lists && line.startsWith('\t')) {
                val item = ListItem.parse(line)
                if (item != null) formatted = " ".repeat(item.columns) + line.drop(item.indent.length)
            }
            if (options.cjk && line.none { it in "[]{}()<>|`\\$" } && "://" !in line && '@' !in line &&
                line.firstOrNull()?.isWhitespace() != true) {
                formatted = eastAsianBoundary.replace(formatted, " ")
            }
            if (heading(i)) {
                if (i > 0 && editable[i - 1] && lines[i - 1].isNotBlank() &&
                    !lines[i - 1].trimEnd().endsWith('\\')) formatted = "\n$formatted"
                if (i < lines.lastIndex && editable[i + 1] && lines[i + 1].isNotBlank() && !heading(i + 1) &&
                    lines[i + 1].firstOrNull()?.isWhitespace() != true) formatted += "\n"
            }
            if (formatted != line) edits.add(SourceChange(starts[i], end(i), formatted))
        }
        return edits.sortedByDescending { it.start }
    }

    fun format(text: String, options: FormatOptions): String {
        val buffer = StringBuilder(text)
        plan(QuarkdownSource(text), options).forEach { buffer.replace(it.start, it.end, it.value) }
        return buffer.toString()
    }
}
