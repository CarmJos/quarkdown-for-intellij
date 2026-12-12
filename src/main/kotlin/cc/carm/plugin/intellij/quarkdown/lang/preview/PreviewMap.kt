package cc.carm.plugin.intellij.quarkdown.lang.preview

import cc.carm.plugin.intellij.quarkdown.book.BookElement
import cc.carm.plugin.intellij.quarkdown.book.BookFlow
import cc.carm.plugin.intellij.quarkdown.book.BookGraph
import cc.carm.plugin.intellij.quarkdown.book.SlideDeck
import cc.carm.plugin.intellij.quarkdown.lang.reference.QuarkdownReferenceLabelResolver.Kind

/** Only inert identifiers, structural kinds and ordinals cross into Chromium. */
internal class PreviewMap(graph: BookGraph, root: String) {
    private val flow = BookFlow(graph, root)
    private val deck = SlideDeck.create(graph, root, flow)
    data class Stop(val target: BookElement, val kind: String, val ordinal: Int, val position: Int)
    val stops: List<Stop> = buildList {
        val counts = mutableMapOf<String, Int>()
        val visited = mutableSetOf<String>()
        for (slice in flow.slices) {
            if (!visited.add(slice.page.path)) continue
            for (item in slice.page.outline) {
                val kind = when (item.kind) {
                    Kind.SECTION -> "h${item.level}"
                    Kind.TABLE -> "table"
                    Kind.FIGURE -> "img"
                    Kind.CODE -> "pre"
                    Kind.EQUATION -> "formula"
                }
                val at = flow.position(item.owner, item.start) ?: continue
                add(Stop(item, kind, 0, at))
            }
        }
        sortBy { it.position }
        for (index in indices) {
            val stop = this[index]
            val count = counts[stop.kind] ?: 0
            set(index, stop.copy(ordinal = count))
            counts[stop.kind] = count + 1
        }
    }

    val descriptors: String = stops.joinToString(",", "[", "]") { stop ->
        // Ignore custom IDs containing control characters, quotes or markup. The ordinal still works.
        val id = stop.target.anchor.takeIf { it.length <= 256 && safeId.matches(it) }.orEmpty()
        """["${stop.kind}","$id",${stop.ordinal}]"""
    }

    data class Position(val index: Int, val between: Double, val progress: Double, val slide: Int = -1)

    fun resolve(path: String, offset: Int): Position? {
        val pos = flow.position(path, offset) ?: return null
        val found = stops.binarySearchBy(pos) { it.position }
        val index = if (found >= 0) found else -found - 2
        val current = stops.getOrNull(index)
        val start = current?.let { it.position + it.target.end - it.target.start } ?: 0
        val end = stops.getOrNull(index + 1)?.position ?: flow.length
        val fraction = ((pos - start).toDouble() / (end - start).coerceAtLeast(1)).coerceIn(0.0, 1.0)
        val slide = deck?.at(path, offset)?.number ?: 0
        return Position(index, fraction, pos.toDouble() / flow.length.coerceAtLeast(1), slide - 1)
    }

    fun target(message: String, token: String): BookElement? {
        if (message.length > token.length + 10 || !message.startsWith("$token:")) return null
        val index = message.substringAfter(':').toIntOrNull() ?: return null
        return stops.getOrNull(index)?.target
    }

    private companion object {
        val safeId = Regex("""[\p{L}\p{N}_.:-]+""")
    }
}
