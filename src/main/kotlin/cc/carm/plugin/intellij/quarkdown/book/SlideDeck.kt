package cc.carm.plugin.intellij.quarkdown.book

import cc.carm.plugin.intellij.quarkdown.lang.heading.QuarkdownHeadingSyntax
import cc.carm.plugin.intellij.quarkdown.project.PageField
import cc.carm.plugin.intellij.quarkdown.project.PagePalette
import cc.carm.plugin.intellij.quarkdown.project.PageSource

internal data class Slide(
    val number: Int,
    val path: String,
    val offset: Int,
    val position: Int,
    val title: String,
    val lines: List<String>,
)

/** Structural slide thumbnails. No compilation, script execution or browser required. */
internal class SlideDeck private constructor(
    private val flow: BookFlow,
    val slides: List<Slide>,
    val palette: PagePalette,
    val layout: String,
) {
    fun at(path: String, offset: Int): Slide? {
        val position = flow.position(path, offset) ?: return null
        val i = slides.binarySearchBy(position) { it.position }
        return slides.getOrNull(if (i >= 0) i else (-i - 2).coerceAtLeast(0))
    }

    companion object {
        private val setup = Regex("""^\.(docname|docauthor|docdate|doctype|doclang|theme|font|pageformat|pagemargin|footer|slides|slideconfig|var|function|include|includeall|texmacro|notes|speakernote)\b""")
        private val breakLine = Regex("""<{3,}""")
        private val punctuation = Regex("""[*_`]""")

        fun create(graph: BookGraph, root: String, existingFlow: BookFlow? = null): SlideDeck? {
            val main = graph.pages[root] ?: return null
            if (main.source.calls.none { it.name == "doctype" }) return null
            val page = PageSource(main.source)
            if (!page[PageField.TYPE].equals("slides", true)) return null
            val palette = PagePalette.entries.find { it.id.equals(page[PageField.COLOR], true) } ?: PagePalette.PAPERWHITE
            val layout = page[PageField.LAYOUT]
            val flow = existingFlow ?: BookFlow(graph, root)
            val slides = mutableListOf<Slide>()
            var depth = 2
            var fresh = true
            var canBreak = true
            var skipBody = false
            for (part in flow.slices) {
                val document = part.page
                val text = document.text
                var pos = part.start
                while (pos < part.end) {
                    val start = pos
                    val end = text.indexOf('\n', pos).let { if (it < 0) part.end else minOf(part.end, it) }
                    pos = end + 1
                    val raw = text.substring(start, end)
                    val line = raw.trim()
                    if (line.isEmpty()) {
                        canBreak = true
                        continue
                    }
                    val indent = raw.indexOfFirst { !it.isWhitespace() }
                    if (indent > 0 && skipBody) continue
                    skipBody = false
                    val offset = start + indent
                    val literal = document.source.intersects(offset)
                    if (literal && (offset < document.source.frontMatterEnd || document.source.inComment(offset))) continue
                    val standalone = !literal && indent <= 3
                    if (standalone && line.startsWith(".autopagebreak")) {
                        val call = document.source.calls.firstOrNull { it.start == offset && it.name == "autopagebreak" }
                        call?.args?.firstOrNull()?.raw?.trim()?.toIntOrNull()?.let { depth = it.coerceIn(0, 6) }
                        continue
                    }
                    if (standalone && line == ".noautopagebreak") {
                        depth = 0
                        continue
                    }
                    if (standalone && (line == ".pagebreak" || canBreak && breakLine.matches(line))) {
                        fresh = true
                        canBreak = true
                        continue
                    }
                    if (standalone && setup.containsMatchIn(line)) {
                        skipBody = true
                        continue
                    }
                    val heading = if (standalone) QuarkdownHeadingSyntax.parseHeadingLine(line) else null
                    if (heading != null && !heading.decorative && heading.level <= depth) fresh = true
                    canBreak = heading != null
                    val value = (heading?.content ?: line).take(160).replace(punctuation, "").trim()
                    if (value.isEmpty()) continue
                    if (fresh) {
                        slides.add(Slide(slides.size + 1, document.path, offset, part.position(offset), value, emptyList()))
                        fresh = false
                    } else {
                        val last = slides.last()
                        if (last.lines.size < 4) slides[slides.lastIndex] = last.copy(lines = last.lines + value)
                    }
                }
            }
            return SlideDeck(flow, slides, palette, layout)
        }
    }
}
