package cc.carm.plugin.intellij.quarkdown.book

import cc.carm.plugin.intellij.quarkdown.lang.QuarkdownSource
import java.io.File

internal class BookPage(val path: String, val text: String) {
    val source = QuarkdownSource(text)
    val links = DocumentLinks.parse(source)
    val citations by lazy(LazyThreadSafetyMode.PUBLICATION) { Bibliography.citations(source) }
    val outline: List<BookElement> by lazy(LazyThreadSafetyMode.PUBLICATION) { BookOutline.scan(this) }
    val headings by lazy(LazyThreadSafetyMode.PUBLICATION) { outline.filter { it.level > 0 } }
    val stats by lazy(LazyThreadSafetyMode.PUBLICATION) { WordStats.count(this) }
    val sections by lazy(LazyThreadSafetyMode.PUBLICATION) { WordStats.sections(this) }
    val name: String get() = path.substringAfterLast('/')
}

internal data class BookEdge(val from: String, val link: DocumentLink, val to: String?)

internal data class BookSelection(
    val main: String,
    val candidates: List<String>,
    val manual: Boolean,
) {
    val ambiguous get() = candidates.size > 1 && !manual
}

/**
 * An immutable graph of project sources. An inclusion shares the parent document.
 * Subdocuments have independent labels and may link to one another cyclically.
 * Keep these relationships separate even when they point to the same file.
 */
internal class BookGraph(
    val pages: Map<String, BookPage>,
    val incomplete: Boolean = false,
) {
    private val insensitive = File.separatorChar == '\\'
    private val lookup = if (insensitive) pages.keys.associateBy { it.lowercase() } else emptyMap()
    private val outgoing = pages.mapValues { (path, page) ->
        page.links.filter { it.isSource }.map { link ->
            BookEdge(path, link, link.target(path)?.let(::canonical))
        }
    }
    private val parents = buildMap<String, MutableSet<String>> {
        for ((path, links) in outgoing) {
            for (edge in links) {
                if (edge.link.kind == LinkKind.INCLUDE && edge.to != null) {
                    getOrPut(edge.to) { linkedSetOf() }.add(path)
                }
            }
        }
    }

    fun canonical(path: String): String? = when {
        path in pages -> path
        insensitive -> lookup[path.lowercase()]
        else -> null
    }

    fun edges(path: String): List<BookEdge> = outgoing[path].orEmpty()

    /** Ambiguous chapters stay on the current file until the writer chooses a main file. */
    fun select(path: String, preferred: String? = null): BookSelection {
        val owners = linkedSetOf<String>()
        val queue = ArrayDeque<String>()
        queue.add(path)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (owners.add(current)) queue.addAll(parents[current].orEmpty())
        }
        val candidates = owners.filter { parents[it].isNullOrEmpty() }.sorted()
        val manual = preferred?.let(::canonical)?.takeIf { it in owners }
        return BookSelection(manual ?: candidates.singleOrNull() ?: path, candidates, manual != null)
    }

    /** Ordered first visits. Each chapter counts once even in a diamond or an accidental cycle. */
    fun order(root: String, subdocuments: Boolean = false): List<BookPage> {
        val visited = linkedSetOf<String>()
        val stack = ArrayDeque<String>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val path = stack.removeLast()
            if (!visited.add(path)) continue
            for (edge in edges(path).asReversed()) {
                if (edge.to != null && (subdocuments || edge.link.kind == LinkKind.INCLUDE)) stack.add(edge.to)
            }
        }
        return visited.mapNotNull(pages::get)
    }

    /** Back edges in the include-only graph. Avoid recursion for generated books with deep trees. */
    fun cycles(root: String): List<BookEdge> = buildList {
        val visited = mutableSetOf<String>()
        val active = mutableSetOf<String>()
        val stack = ArrayDeque<Pair<String, Iterator<BookEdge>>>()
        fun enter(path: String) {
            visited.add(path)
            active.add(path)
            stack.add(path to edges(path).iterator())
        }
        for (page in order(root, subdocuments = true)) {
            if (page.path in visited) continue
            enter(page.path)
            while (stack.isNotEmpty()) {
                val (path, iterator) = stack.last()
                if (!iterator.hasNext()) {
                    stack.removeLast()
                    active.remove(path)
                    continue
                }
                val edge = iterator.next()
                val to = edge.to ?: continue
                if (edge.link.kind != LinkKind.INCLUDE) continue
                if (to in active) add(edge) else if (to !in visited) enter(to)
            }
        }
    }

    companion object {
        val EMPTY = BookGraph(emptyMap())

        fun parse(files: Map<String, String>) = BookGraph(files.mapValues { BookPage(it.key, it.value) })
    }
}
