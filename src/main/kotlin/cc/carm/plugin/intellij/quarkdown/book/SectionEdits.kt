package cc.carm.plugin.intellij.quarkdown.book

import cc.carm.plugin.intellij.quarkdown.lang.contentEnd
import cc.carm.plugin.intellij.quarkdown.lang.format.SourceChange
import java.nio.file.Path

internal data class ChapterExtraction(val replacement: SourceChange, val content: String)
internal data class SectionMove(val change: SourceChange, val caret: Int)

internal object SectionEdits {
    fun at(page: BookPage, offset: Int): BookElement? =
        page.headings.lastOrNull { it.start <= offset && page.text.getOrNull(it.start) == '#' }

    fun end(page: BookPage, heading: BookElement): Int =
        page.headings.firstOrNull { it.start > heading.start && it.level <= heading.level }?.start ?: page.text.length

    fun siblings(page: BookPage, heading: BookElement): List<BookElement> {
        val entries = page.headings
        val first = entries.lastOrNull { it.start < heading.start && it.level < heading.level }?.start ?: -1
        val last = entries.firstOrNull { it.start > heading.start && it.level < heading.level }?.start ?: page.text.length
        return entries.filter { it.start > first && it.start < last && it.level == heading.level }
    }

    /** Reorder sibling sections as whole units while keeping the receiving slots' trailing newlines. */
    fun move(page: BookPage, from: BookElement, to: BookElement): SectionMove? {
        val siblings = siblings(page, from)
        val a = siblings.indexOf(from)
        val b = siblings.indexOf(to)
        if (a < 0 || b < 0 || a == b) return null
        val lo = minOf(a, b)
        val hi = maxOf(a, b)
        val sections = siblings.subList(lo, hi + 1)
        if (sections.any { page.text[it.start] != '#' }) return null
        val last = end(page, sections.last())
        val values = sections.mapIndexed { i, item ->
            page.text.substring(item.start, sections.getOrNull(i + 1)?.start ?: last)
        }
        val bodies = values.map { it.trimEnd('\n') }.toMutableList()
        val separators = values.mapIndexed { i, value -> value.substring(bodies[i].length) }
        bodies.add(b - lo, bodies.removeAt(a - lo))
        val start = sections.first().start
        val result = StringBuilder()
        var caret = start
        for (i in bodies.indices) {
            if (i == b - lo) caret += result.length
            result.append(bodies[i]).append(separators[i])
        }
        return SectionMove(SourceChange(start, last, result.toString()), caret)
    }

    fun extract(page: BookPage, heading: BookElement, target: String): ChapterExtraction? {
        if (heading !in page.headings || page.text[heading.start] != '#' || target == page.path) return null
        val path = BookPaths.relative(page.path, target)
        if (path.any { it in "{}\n\r" }) return null
        val body = page.text.substring(heading.start, end(page, heading)).trimEnd('\n')
        val content = relocate(page.path, target, body)
        return ChapterExtraction(
            SourceChange(heading.start, heading.start + body.length, ".include {$path}"),
            "$content\n",
        )
    }

    fun standaloneInclude(page: BookPage, offset: Int): DocumentLink? {
        val lineStart = page.text.lastIndexOf('\n', offset - 1) + 1
        val lineEnd = page.text.indexOf('\n', offset).takeIf { it >= 0 } ?: page.text.length
        return page.links.firstOrNull { link ->
            val call = link.call ?: return@firstOrNull false
            link.kind == LinkKind.INCLUDE && call.name == "include" && call.start == lineStart &&
                call.args.size == 1 && call.contentEnd <= lineEnd && page.text.substring(call.contentEnd, lineEnd).isBlank()
        }
    }

    fun inline(page: BookPage, offset: Int, chapter: BookPage): SourceChange? {
        val link = standaloneInclude(page, offset) ?: return null
        if (link.target(page.path) != chapter.path || chapter.path == page.path || chapter.text.isBlank()) return null
        val call = link.call ?: return null
        return SourceChange(call.start, call.contentEnd, relocate(chapter.path, page.path, chapter.text.trimEnd('\n')))
    }

    /** Only rewrite literal paths. Tags, fragments, quotes and code examples remain byte-identical. */
    private fun relocate(from: String, to: String, body: String): String {
        if (Path.of(from).parent == Path.of(to).parent) return body
        val content = StringBuilder(body)
        for (link in BookPage(from, body).links.asReversed()) {
            if (link.isPublic || link.isLibrary || link.path.isEmpty()) continue
            if (Path.of(link.target(from) ?: continue).root != Path.of(to).root) continue
            if (link.path.startsWith('/') || link.path.startsWith('\\') || link.path.getOrNull(1) == ':') continue
            val path = BookPaths.relative(to, link.target(from) ?: continue)
            val escaped = if (link.call == null && body.getOrNull(link.start - 1) != '<') path.replace(" ", "%20") else path
            content.replace(link.start, link.end, escaped)
        }
        return content.toString()
    }
}
