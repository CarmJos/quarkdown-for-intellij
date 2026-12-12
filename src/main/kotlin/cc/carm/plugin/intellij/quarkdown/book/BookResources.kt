package cc.carm.plugin.intellij.quarkdown.book

import java.io.File

internal enum class ResourceKind(val key: String) {
    IMAGE("qd.asset.image"), FONT("qd.asset.font"), STYLE("qd.asset.style"),
    BIBLIOGRAPHY("qd.asset.bib"), DATA("qd.asset.data"), FILE("qd.asset.file");

    companion object {
        private val pictures = setOf("png", "jpg", "jpeg", "gif", "bmp", "svg", "webp", "avif")
        fun of(path: String, link: LinkKind? = null) = when (path.substringAfterLast('.').lowercase()) {
            in pictures -> IMAGE
            in DocumentLinks.fontExtensions -> FONT
            "css" -> STYLE
            "bib", "ris", "enl", "enw" -> BIBLIOGRAPHY
            "csv", "tsv" -> DATA
            else -> when (link) {
                LinkKind.IMAGE -> IMAGE
                LinkKind.BIBLIOGRAPHY -> BIBLIOGRAPHY
                else -> FILE
            }
        }
    }
}

internal data class ResourceUse(val owner: String, val link: DocumentLink)
internal data class ResourceFile(val path: String, val size: Long, val directory: Boolean = false)
internal data class ResourceItem(
    val path: String,
    val kind: ResourceKind,
    val file: ResourceFile?,
    val uses: List<ResourceUse>,
    val unused: Boolean = false,
) {
    val name get() = path.substringAfterLast('/')
    val missing get() = file == null
    val canInsert get() = file != null && !file.directory && path.none { it in "{}\r\n" }

    fun relative(owner: String, main: String): String {
        val root = BookPaths.relative(main, path)
        return if (root.startsWith("public/")) "@/" + root.removePrefix("public/") else BookPaths.relative(owner, path)
    }

    fun markup(owner: String, main: String): String {
        val link = relative(owner, main)
        val url = link.replace(" ", "%20").replace("(", "%28").replace(")", "%29")
        val label = name.substringBeforeLast('.').replace("[", "\\[").replace("]", "\\]")
        return when {
            link.startsWith("@/") && kind != ResourceKind.IMAGE -> "[$label]($url)"
            kind == ResourceKind.IMAGE -> "![$label]($url)"
            kind == ResourceKind.FONT -> ".font {$link}"
            kind == ResourceKind.STYLE -> ".css {.read {$link}}"
            kind == ResourceKind.BIBLIOGRAPHY -> ".bibliography {$link}"
            kind == ResourceKind.DATA && link.endsWith(".csv", true) -> ".csv {$link}"
            else -> "[$label]($url)"
        }
    }
}

/** Files in public/ are shipped even without a direct reference. Unknown files are never flagged for removal. */
internal class BookResources(
    val main: String,
    graph: BookGraph,
    files: Collection<ResourceFile>,
    val incomplete: Boolean = false,
) {
    private val known = files.associateBy { normalized(it.path) }
    val items: List<ResourceItem>

    fun file(path: String) = known[normalized(path)]

    init {
        val linked = linkedMapOf<String, MutableList<ResourceUse>>()
        val names = linkedMapOf<String, String>()
        val otherBooks = mutableSetOf<String>()
        val documents = graph.order(main, subdocuments = true).mapTo(hashSetOf()) { it.path }
        for (page in graph.pages.values) {
            for (link in page.links) {
                if (link.path.isEmpty() || link.isSource) continue
                val target = link.assetPath(page.path, main) ?: continue
                val key = normalized(target)
                if (page.path in documents) {
                    names[key] = target
                    linked.getOrPut(key) { mutableListOf() }.add(ResourceUse(page.path, link))
                } else if (!link.isPublic) otherBooks.add(key)
            }
        }
        items = buildList {
            for ((key, uses) in linked) {
                val actual = known[key]
                val path = actual?.path ?: names.getValue(key)
                add(ResourceItem(path, ResourceKind.of(path, uses.first().link.kind), actual, uses))
            }
            for ((key, file) in known) {
                if (key in linked || key in otherBooks || file.directory) continue
                val kind = ResourceKind.of(file.path)
                if (kind == ResourceKind.FILE) continue
                val relative = BookPaths.relative(main, file.path)
                if (relative.startsWith("../") || relative.startsWith('/') || relative.getOrNull(1) == ':') continue
                val shipped = relative.startsWith("public/")
                add(ResourceItem(file.path, kind, file, emptyList(), unused = !shipped && !graph.incomplete && !incomplete))
            }
        }.sortedWith(compareBy<ResourceItem> { !it.missing }.thenBy { it.name.lowercase() }.thenBy { it.path })
    }

    companion object {
        private val insensitive = File.separatorChar == '\\'
        fun normalized(path: String): String = if (insensitive) path.lowercase() else path
    }
}
