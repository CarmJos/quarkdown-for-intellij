package cc.carm.plugin.intellij.quarkdown.book

import cc.carm.plugin.intellij.quarkdown.lang.QuarkdownSource
import cc.carm.plugin.intellij.quarkdown.lang.format.SourceChange
import cc.carm.plugin.intellij.quarkdown.lang.reference.QuarkdownReferenceLabelResolver.Kind

/** The identifier currently being edited. In a citation, other comma-separated keys stay intact. */
internal data class ReferenceField(
    val function: String,
    val start: Int,
    val end: Int,
    val prefix: String,
    val closed: Boolean,
    val otherKeys: Set<String> = emptySet(),
)

internal object BookReferences {
    private val field = Regex("""(?i)(?<![\p{L}\d_\\])\.(ref|cite|bibliography)\s*(?:[a-z][a-z0-9]*\s*:\s*)?\{([^{}\r\n]*)$""")
    private val notId = Regex("[^a-z0-9_-]+")

    fun fieldAt(text: CharSequence, offset: Int): ReferenceField? {
        if (offset !in 1..text.length) return null
        val start = (offset - 2048).coerceAtLeast(0)
        val match = field.find(text.subSequence(start, offset)) ?: return null
        val function = match.groupValues[1].lowercase()
        val raw = match.groupValues[2]
        val prefix = if (function == "cite") raw.substringAfterLast(',').trimStart() else raw.trimStart()
        var end = offset
        while (end < text.length && text[end] !in "{}\r\n" && (function != "cite" || text[end] != ',')) end++
        // An unclosed field in the middle of a sentence does not own the rest
        // of the line. Keep prose and any following call outside the edit.
        val delimiter = text.getOrNull(end)
        val closed = delimiter == '}' || (function == "cite" && delimiter == ',' &&
            text.subSequence(offset, end).trimEnd().none(Char::isWhitespace))
        if (!closed) end = offset
        val others = if (function == "cite") {
            val previous = raw.substringBeforeLast(',', "")
            var stop = end
            while (stop < text.length && text[stop] != '}' && text[stop] != '\n' && stop - end < 2048) stop++
            val following = if (text.getOrNull(end) == ',') text.subSequence(end, stop) else ""
            (previous + following).split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        } else emptySet()
        return ReferenceField(function, offset - prefix.length, end, prefix, closed, others)
    }

    fun replacement(text: String, start: Int, end: Int, id: String, function: String = "ref"): SourceChange {
        val field = fieldAt(text, start)
        if (field?.function == function && end <= field.end) {
            return SourceChange(field.start, field.end, id + if (field.closed) "" else "}")
        }
        val space = if (text.getOrNull(start - 1)?.let { it.isLetterOrDigit() || it == '_' } == true) " " else ""
        return SourceChange(start, end, "$space.$function {$id}")
    }

    fun propose(item: BookElement, taken: Set<String>): String {
        if (item.id.isNotBlank()) return item.id
        val base = item.title.lowercase().replace(notId, "-").trim('-').take(48)
            .ifBlank { item.kind.name.lowercase() }
        var id = base
        var i = 1
        while (id in taken) id = "$base-${++i}"
        return id
    }

    fun addLabel(page: BookPage, item: BookElement, id: String): SourceChange? {
        if (item.id.isNotBlank() || item.owner != page.path) return null
        val at = item.labelOffset ?: return null
        if (item.kind == Kind.FIGURE && item.preview.startsWith(".image")) {
            return SourceChange(at, at, " ref:{$id}")
        }
        val before = if (item.kind == Kind.TABLE && item.caption.isBlank()) "\n" else " "
        return SourceChange(at, at, "$before{#$id}")
    }

    fun pages(snapshot: BookSnapshot, path: String, source: QuarkdownSource): List<BookPage> {
        val current = snapshot.graph.pages[path]?.takeIf { it.text == source.text } ?: BookPage(path, source.text)
        return listOf(current) + snapshot.scope(path).filter { it.path != path }
    }

    fun rank(element: BookElement, query: String): Int {
        val q = query.trim().removePrefix("#")
        return when {
            q.isBlank() -> 0
            element.id.equals(q, true) -> 0
            element.title.equals(q, true) -> 1
            element.title.startsWith(q, true) || element.id.startsWith(q, true) -> 2
            element.title.contains(q, true) || element.id.contains(q, true) -> 3
            else -> 4
        }
    }

    fun matches(element: BookElement, query: String): Boolean =
        query.trim().split(' ').all { word ->
            word.isBlank() || element.title.contains(word, true) || element.id.contains(word.removePrefix("#"), true) ||
                element.owner.substringAfterLast('/').contains(word, true) || element.preview.contains(word, true)
        }
}
