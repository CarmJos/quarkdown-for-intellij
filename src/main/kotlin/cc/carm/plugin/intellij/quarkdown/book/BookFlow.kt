package cc.carm.plugin.intellij.quarkdown.book

import cc.carm.plugin.intellij.quarkdown.lang.contentEnd

/** Static source order, including text before and after an include in the same file. */
internal class BookFlow(graph: BookGraph, root: String) {
    internal data class Slice(val page: BookPage, val start: Int, val end: Int, val base: Int) {
        fun position(offset: Int) = base + offset.coerceIn(start, end) - start
    }

    private data class Part(val page: BookPage, val start: Int = 0, val end: Int = page.text.length, val expand: Boolean = true)

    val slices: List<Slice>
    val length: Int
    private val byFile: Map<String, List<Slice>>

    init {
        val stack = ArrayDeque<Part>()
        val seen = mutableSetOf<String>()
        graph.pages[root]?.let { stack.add(Part(it)) }
        val result = mutableListOf<Slice>()
        var total = 0
        while (stack.isNotEmpty()) {
            val part = stack.removeLast()
            val page = part.page
            if (!part.expand) {
                result += Slice(page, part.start, part.end, total)
                total += part.end - part.start
                continue
            }
            // Resolve a repeated inclusion at its first occurrence. Bound cycles and diamonds.
            if (!seen.add(page.path)) continue
            var end = page.text.length
            val groups = graph.edges(page.path).filter { it.link.kind == LinkKind.INCLUDE && it.to != null }
                .groupBy { it.link.call }.entries.sortedByDescending { it.key?.start }
            for ((call, links) in groups) {
                if (call == null || call.start >= end) continue
                val after = maxOf(call.contentEnd, links.maxOf { it.link.end }).coerceAtMost(end)
                stack.add(Part(page, after, end, expand = false))
                for (link in links.asReversed()) graph.pages[link.to]?.let { stack.add(Part(it)) }
                end = call.start
            }
            stack.add(Part(page, 0, end, expand = false))
        }
        slices = result
        length = total
        byFile = slices.groupBy { it.page.path }
    }

    /** Map an editor offset to its position in reading order. An include points at its first child. */
    fun position(path: String, offset: Int): Int? {
        val ranges = byFile[path] ?: return null
        val found = ranges.binarySearchBy(offset) { it.start }
        return ranges[if (found >= 0) found else (-found - 2).coerceAtLeast(0)].position(offset)
    }
}
