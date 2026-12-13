package cc.carm.plugin.intellij.quarkdown.lang.function

import cc.carm.plugin.intellij.quarkdown.lang.QuarkdownSource
import cc.carm.plugin.intellij.quarkdown.lang.contentEnd

internal object SelectionEdits {
    val identifier = Regex("[A-Za-z][A-Za-z0-9]*")
    private val markup = Regex("""!?\[[^]\n]*]\([^)\n]*\)|\{#[^}\n]+}|<[^>\n]+>|(?:https?://|mailto:)\S+""")

    fun canWrap(source: QuarkdownSource, start: Int, end: Int): Boolean {
        val text = source.text
        if (start >= end || start < source.frontMatterEnd || end > text.length || source.intersects(start, end)) return false
        if (text.getOrNull(start - 1)?.let { it.isLetterOrDigit() || it in "._\\" } == true) return false
        val value = text.substring(start, end)
        if (value.isBlank() || "\n\n" in value) return false
        // Wrapping half of an expression must not consume its neighbour's closing brace.
        return QuarkdownCallParser.findClosingBrace("{$value}", 0) == value.length + 1
    }

    fun canExtract(source: QuarkdownSource, start: Int, end: Int): Boolean {
        if (!canWrap(source, start, end) || end - start > 1024) return false
        val value = source.text.substring(start, end)
        if (value != value.trim() || value.any { it in "\n\r{}[]`\\" }) return false
        if (QuarkdownCallParser.findAllCallStarts(value).isNotEmpty()) return false
        return isProse(source, start, end)
    }

    private fun isProse(source: QuarkdownSource, start: Int, end: Int): Boolean {
        val text = source.text
        if (text.getOrNull(end)?.let { it.isLetterOrDigit() || it == '_' || it == '{' } == true) return false
        if (text.startsWith("::", end) || source.calls.any { it.start < end && it.contentEnd > start }) return false
        val line = text.lastIndexOf('\n', start - 1) + 1
        val lineEnd = text.indexOf('\n', end).takeIf { it >= 0 } ?: text.length
        return markup.findAll(text.substring(line, lineEnd)).none {
            it.range.first + line < end && it.range.last + line >= start
        }
    }

    fun occurrences(source: QuarkdownSource, start: Int, end: Int): List<Int> {
        if (!canExtract(source, start, end)) return emptyList()
        val value = source.text.substring(start, end)
        return buildList {
            var i = 0
            while (true) {
                i = source.text.indexOf(value, i)
                if (i < 0) break
                val matchEnd = i + value.length
                val overlapsSelection = i != start && i < end && matchEnd > start
                if (!overlapsSelection && canExtract(source, i, matchEnd)) {
                    add(i)
                    i = matchEnd
                } else i++
            }
        }
    }

    fun conflict(source: QuarkdownSource, name: String): Boolean =
        name.equals("var", true) || source.calls.any { it.name.equals(name, true) } ||
            name.lowercase() in QuarkdownCallParser.findVarDeclarations(source.visible)

    fun extract(source: QuarkdownSource, start: Int, end: Int, name: String, all: Boolean): List<CallEdit> {
        if (!identifier.matches(name) || conflict(source, name) || !canExtract(source, start, end)) return emptyList()
        val positions = if (all) occurrences(source, start, end) else listOf(start)
        val declaration = ".var {$name} {${source.text.substring(start, end)}}\n\n"
        val pos = source.frontMatterEnd
        return positions.asReversed().map { CallEdit(it, it + end - start, ".$name", it + name.length + 1) } +
            CallEdit(pos, pos, declaration, pos + declaration.length)
    }
}
