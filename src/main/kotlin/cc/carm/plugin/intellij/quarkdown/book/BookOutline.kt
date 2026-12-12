package cc.carm.plugin.intellij.quarkdown.book

import cc.carm.plugin.intellij.quarkdown.lang.codeblock.QuarkdownCodeBlockSyntax
import cc.carm.plugin.intellij.quarkdown.lang.contentEnd
import cc.carm.plugin.intellij.quarkdown.lang.equation.QuarkdownEquationSyntax
import cc.carm.plugin.intellij.quarkdown.lang.heading.QuarkdownHeadingSyntax
import cc.carm.plugin.intellij.quarkdown.lang.latex.QuarkdownEquationRegions
import cc.carm.plugin.intellij.quarkdown.lang.reference.QuarkdownReferenceLabelResolver.Kind
import cc.carm.plugin.intellij.quarkdown.lang.table.QuarkdownTableByRows
import cc.carm.plugin.intellij.quarkdown.lang.table.QuarkdownTableModificationUtils
import cc.carm.plugin.intellij.quarkdown.lang.table.QuarkdownTableParser

/** Offsets and preview content are from the same immutable revision as the page. */
internal data class BookElement(
    val owner: String,
    val start: Int,
    val end: Int,
    val kind: Kind,
    val title: String,
    val id: String = "",
    val level: Int = 0,
    val preview: String = "",
    val path: String? = null,
    val anchor: String = id,
    val labelOffset: Int? = null,
    val caption: String = "",
)

internal object BookOutline {
    private val image = Regex("""![ \t]*(?:\([^\n)]*\)[ \t]*)?\[([^]\n]*)][ \t]*\([ \t]*(<[^>\n]+>|[^\s)]+)(?:[ \t]+["']([^"'\n]*)["'])?[ \t]*\)(?:[ \t]*\{#([^}\n]+)})?""")
    private val caption = Regex("""^\s*["']([^"'\n]+)["']""")
    private val punctuation = Regex("""[^\p{L}\p{N}\s-]""")
    private val spaces = Regex("""[\s-]+""")

    /** HTML fragment ids are distinct from explicit Quarkdown .ref labels. */
    fun fragment(title: String): String {
        val value = title.lowercase().replace(punctuation, "").replace(spaces, "-").trim('-')
        return if (value.firstOrNull()?.isDigit() == true) "_$value" else value
    }

    fun scan(page: BookPage): List<BookElement> = buildList {
        val text = page.text
        val source = page.source
        val anchors = mutableSetOf<String>()
        val openings = source.fences.associateBy { it.first }
        var offset = 0
        for (line in text.lineSequence()) {
            val start = offset
            val end = start + line.length
            offset = end + 1
            if (line.isBlank()) continue
            val fence = openings[start]
            if (fence != null) {
                val code = QuarkdownCodeBlockSyntax.parseFenceLine(line) ?: continue
                add(BookElement(page.path, start, fence.last + 1, Kind.CODE, code.caption.ifEmpty { code.language },
                    code.id, preview = text.substring(start, minOf(fence.last + 1, start + 480)),
                    labelOffset = end, caption = code.caption))
                continue
            }
            val marker = start + line.indexOfFirst { !it.isWhitespace() }
            if (source.intersects(marker)) continue
            val heading = QuarkdownHeadingSyntax.parseHeadingLine(line)
            if (heading != null) {
                val base = heading.id.ifBlank { fragment(heading.content) }
                var anchor = base
                var number = 1
                while (!anchors.add(anchor)) anchor = "$base-${++number}"
                val preview = text.substring(offset.coerceAtMost(text.length), minOf(text.length, offset + 300)).trim()
                add(BookElement(page.path, start, end, Kind.SECTION, heading.content, heading.id, heading.level,
                    preview.substringBefore("\n\n"), anchor = anchor, labelOffset = start + line.trimEnd().length))
                continue
            }
            val code = QuarkdownCodeBlockSyntax.parseCodeFunctionLine(line)
            if (code != null) {
                add(BookElement(page.path, start, end, Kind.CODE, code.caption.ifEmpty { code.language }, code.id,
                    preview = line, caption = code.caption))
            }
            for (m in image.findAll(line)) {
                val pos = start + m.range.first
                if (source.intersects(pos) || source.isEscaped(pos)) continue
                val src = m.groupValues[2].removeSurrounding("<", ">")
                val title = m.groupValues[3]
                val after = start + m.range.last + 1
                add(BookElement(page.path, pos, after, Kind.FIGURE,
                    title.ifBlank { m.groupValues[1] }.ifBlank { src.substringAfterLast('/') }, m.groupValues[4],
                    preview = m.value, path = src, labelOffset = after, caption = title))
            }
        }

        for (call in source.calls) {
            if (call.name != "image" || call.isChained) continue
            fun param(name: String, index: Int) = (call.args.firstOrNull { it.paramName == name }
                ?: call.args.getOrNull(index)?.takeUnless { it.isNamed })?.raw?.trim().orEmpty()
            val url = param("url", 0)
            if (url.isBlank() || call.contentEnd > text.length) continue
            val title = param("title", 2)
            val id = param("ref", 5)
            add(BookElement(page.path, call.start, call.contentEnd, Kind.FIGURE,
                title.ifBlank { param("label", 1) }.ifBlank { url.substringAfterLast('/') }, id,
                preview = text.substring(call.start, call.contentEnd), path = url, caption = title,
                labelOffset = if (id.isEmpty() && call.args.none { it.paramName == "ref" }) call.contentEnd else null))
        }

        for (region in source.equations) {
            if (region.kind == QuarkdownEquationRegions.Kind.TEX_MACRO || region.isEmpty) continue
            val latex = text.substring(region.contentStart, region.contentEnd).trim()
            val first = text.substring(region.spanStart, minOf(region.spanEnd, text.length)).substringBefore('\n')
            val id = QuarkdownEquationSyntax.parseInlineEquationLine(first)?.id
                ?: QuarkdownEquationSyntax.parseFenceEquationLine(first)?.id.orEmpty()
            val label = when (region.kind) {
                QuarkdownEquationRegions.Kind.MULTILINE -> region.spanStart + first.trimEnd().length
                QuarkdownEquationRegions.Kind.BLOCK -> region.spanEnd
                else -> null
            }
            add(BookElement(page.path, region.spanStart, region.spanEnd, Kind.EQUATION,
                latex.lineSequence().first().take(80), id, preview = latex, labelOffset = label))
        }
        for (block in QuarkdownTableModificationUtils.findTableBlocks(text)) {
            if (source.intersects(block.startOffset)) continue
            val cells = QuarkdownTableParser.parse(block.lines)?.headers.orEmpty()
            val title = caption.find(block.labelLine.orEmpty())?.groupValues?.get(1).orEmpty()
            val id = QuarkdownTableModificationUtils.parseLabelLineId(block.labelLine)
            val end = maxOf(block.endOffset, block.fullEndOffset)
            add(BookElement(page.path, block.startOffset, end, Kind.TABLE,
                title.ifBlank { cells.joinToString(" · ") }, id, preview = block.lines.take(6).joinToString("\n"),
                labelOffset = end, caption = title))
        }
        for (block in QuarkdownTableByRows.findBlocks(text)) {
            if (source.intersects(block.startOffset)) continue
            add(BookElement(page.path, block.startOffset, block.endOffset, Kind.TABLE,
                block.headerItems.joinToString(" · ").ifBlank { ".tablebyrows" },
                preview = block.lines.take(8).joinToString("\n")))
        }
    }.sortedBy { it.start }
}
