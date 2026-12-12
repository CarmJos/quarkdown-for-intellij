package cc.carm.plugin.intellij.quarkdown.book

import cc.carm.plugin.intellij.quarkdown.lang.format.SourceChange
import cc.carm.plugin.intellij.quarkdown.lang.reference.QuarkdownReferenceLabelResolver.Kind

internal enum class Level { ERROR, WARNING, NOTE }

internal enum class Check(val level: Level) {
    CYCLE(Level.ERROR), MISSING_FILE(Level.ERROR), MISSING_ID(Level.ERROR), DUPLICATE_ID(Level.ERROR),
    MISSING_CITE(Level.ERROR), DUPLICATE_CITE(Level.ERROR), NO_BIB(Level.ERROR),
    HEADING_JUMP(Level.WARNING), EMPTY_HEADING(Level.WARNING), IMAGE_DESCRIPTION(Level.WARNING),
    FRAGMENT(Level.WARNING), INVISIBLE(Level.WARNING), OUTSIDE_ROOT(Level.WARNING),
    UNUSED_ID(Level.NOTE), UNUSED_VAR(Level.NOTE), UNUSED_CITE(Level.NOTE), UNUSED_RESOURCE(Level.NOTE),
    TODO(Level.NOTE), IMAGE_CAPTION(Level.NOTE), PARTIAL(Level.NOTE);

    val key get() = "qd.check." + name.lowercase()
}

internal data class Finding(
    val check: Check,
    val path: String,
    val offset: Int,
    val detail: String,
    val fix: SourceChange? = null,
    val link: DocumentLink? = null,
)

/** Static checks for one compilation, with independent label namespaces for linked subdocuments. */
internal object DocumentHealth {
    private val id = Regex("""[a-zA-Z0-9_-]+""")
    private val tag = Regex("""\{#([a-zA-Z0-9_-]+)}""")
    private val todo = Regex("""(?i)\b(?:TODO|FIXME)\b""")
    private val emptyHeading = Regex("""(?m)^ {0,3}#{1,6}!?(?:[ \t]+\{#[^}\r\n]+})?[ \t]*\r?$""")
    private val hidden = Regex("""[\u200B\uFEFF\u2060]""")
    private val alt = Regex("""^![ \t]*(?:\([^)]*\)[ \t]*)?\[([^]]*)]""")
    private val name = Regex("[a-zA-Z][a-zA-Z0-9]*")
    private const val MAX_FINDINGS = 2500

    fun inspect(
        graph: BookGraph,
        resources: BookResources,
        bibliographies: Map<String, List<BibEntry>> = emptyMap(),
    ): List<Finding> {
        val main = resources.main
        val chapters = graph.order(main)
        val result = arrayListOf<Finding>()
        var truncated = false
        fun report(item: Finding) {
            if (result.size < MAX_FINDINGS) result.add(item) else truncated = true
        }
        for (edge in graph.cycles(main)) {
            report(Finding(Check.CYCLE, edge.from, edge.link.start, edge.link.path))
        }

        val labels = linkedMapOf<String, MutableList<Location>>()
        val references = mutableListOf<Location>()
        val used = mutableSetOf<String>()
        val variables = mutableListOf<Location>()
        val calls = mutableSetOf<String>()
        val anchors = chapters.flatMap { it.outline }.mapTo(hashSetOf()) { it.anchor }
        val knownBib = chapters.flatMap { it.links.filter { link -> link.kind == LinkKind.BIBLIOGRAPHY }
            .mapNotNull { link -> link.target(it.path) } }.distinct()
        val entries = knownBib.flatMap { bibliographies[it].orEmpty() }.groupBy { it.key }
        val cited = mutableSetOf<String>()
        val canCheckKeys = knownBib.isNotEmpty() && knownBib.all { it in bibliographies }
        val partial = graph.incomplete || resources.incomplete

        for (page in chapters) {
            val source = page.source
            val path = page.path
            for (loc in declarations(page)) {
                labels.getOrPut(loc.key.lowercase()) { mutableListOf() }.add(loc)
                anchors.add(loc.key)
            }
            for (call in source.calls) {
                calls.add(call.name)
                if (call.isChained) continue
                if (call.name == "ref" || call.name == "var") {
                    val arg = call.args.firstOrNull { !it.isNamed || it.paramName in setOf("id", "name") } ?: continue
                    if (arg.rawEnd >= page.text.length) continue
                    val key = arg.raw.trim()
                    val loc = Location(path, arg.rawStart + arg.raw.indexOf(key), key)
                    when {
                        call.name == "ref" && id.matches(key) -> {
                            references.add(loc)
                            used.add(key.lowercase())
                        }
                        call.name == "var" && name.matches(key) -> variables.add(loc)
                    }
                }
            }
            for (cite in page.citations) {
                cited.add(cite.key)
                if (canCheckKeys && cite.key !in entries) report(Finding(Check.MISSING_CITE, path, cite.start, cite.key))
                if (knownBib.isEmpty() && !partial) report(Finding(Check.NO_BIB, path, cite.start, cite.key))
            }
            inspectContent(page, ::report)
        }
        for (page in chapters) {
            for (link in page.links) {
                val target = link.assetPath(page.path, main) ?: continue
                if (link.path.isNotEmpty()) {
                    val file = resources.file(target)
                    if (graph.canonical(target) == null && (file == null || file.directory && link.kind != LinkKind.LINK)) {
                        report(Finding(Check.MISSING_FILE, page.path, link.start, link.path, link = link))
                        continue
                    }
                    val relative = BookPaths.relative(main, target)
                    if (link.kind != LinkKind.LINK && (relative.startsWith("../") || relative.getOrNull(1) == ':')) {
                        report(Finding(Check.OUTSIDE_ROOT, page.path, link.start, link.path, link = link))
                    }
                }
                val fragment = link.fragment?.takeIf(String::isNotBlank) ?: continue
                val targetPage = graph.canonical(target)?.let(graph.pages::get) ?: continue
                val local = link.path.isEmpty() || targetPage.path == main
                if (local) used.add(fragment.lowercase())
                val exists = if (local) fragment in anchors else targetPage.outline.any { it.anchor == fragment } ||
                    declarations(targetPage).any { it.key == fragment }
                if (!exists && !partial) report(Finding(Check.FRAGMENT, page.path, link.end + 1, fragment, link = link))
            }
        }
        for ((key, declarations) in labels) {
            for ((index, location) in declarations.withIndex()) {
                if (index > 0) report(location.finding(Check.DUPLICATE_ID))
                else if (key !in used && !partial) report(location.finding(Check.UNUSED_ID))
            }
        }
        for (reference in references) {
            if (reference.key.lowercase() !in labels && !partial) report(reference.finding(Check.MISSING_ID))
        }
        for (variable in variables) {
            if (variable.key.lowercase() !in calls && !partial) report(variable.finding(Check.UNUSED_VAR))
        }
        for ((key, matches) in entries) {
            for ((index, entry) in matches.withIndex()) {
                val check = when {
                    index > 0 -> Check.DUPLICATE_CITE
                    key !in cited && !partial -> Check.UNUSED_CITE
                    else -> continue
                }
                report(Finding(check, entry.path, entry.offset, key))
            }
        }
        for (item in resources.items) {
            if (item.unused) report(Finding(Check.UNUSED_RESOURCE, item.path, 0, BookPaths.relative(main, item.path)))
        }
        if (partial || truncated) result.add(Finding(Check.PARTIAL, main, 0, ""))
        return result.sortedWith(compareBy<Finding> { it.check.level }.thenBy { it.path }.thenBy { it.offset })
    }

    internal data class Location(val path: String, val offset: Int, val key: String) {
        fun finding(check: Check) = Finding(check, path, offset, key)
    }

    /** Include labels on code fences and equations, but never examples inside their contents. */
    fun declarations(page: BookPage): List<Location> = buildList {
        val offsets = hashSetOf<Int>()
        for (match in tag.findAll(page.source.visible)) {
            if (page.source.intersects(match.range.first) || page.source.isEscaped(match.range.first)) continue
            val key = match.groups[1]!!
            offsets.add(key.range.first)
            add(Location(page.path, key.range.first, key.value))
        }
        for (call in page.source.calls) {
            val ref = call.args.firstOrNull { it.paramName == "ref" } ?: continue
            val key = ref.raw.trim()
            if (!id.matches(key)) continue
            val start = ref.rawStart + ref.raw.indexOf(key)
            if (offsets.add(start)) add(Location(page.path, start, key))
        }
        for (element in page.outline) {
            if (element.id.isBlank()) continue
            val line = page.text.substring(element.start, element.end.coerceAtMost(page.text.length))
            val tagStart = line.indexOf("{#${element.id}}")
            if (tagStart < 0) continue
            val start = element.start + tagStart + 2
            if (offsets.add(start)) add(Location(page.path, start, element.id))
        }
    }

    private fun inspectContent(page: BookPage, report: (Finding) -> Unit) {
        for (match in emptyHeading.findAll(page.source.visible)) {
            val at = match.range.first
            if (!page.source.intersects(at, match.range.last + 1)) report(Finding(Check.EMPTY_HEADING, page.path, at, ""))
        }
        var lastLevel = 0
        for (heading in page.headings) {
            if (lastLevel > 0 && heading.level > lastLevel + 1) {
                val marker = page.text.indexOf('#', heading.start)
                val fix = SourceChange(marker, marker + heading.level, "#".repeat(lastLevel + 1))
                report(Finding(Check.HEADING_JUMP, page.path, marker, heading.title, fix))
            }
            lastLevel = heading.level
        }
        for (image in page.outline) {
            if (image.kind != Kind.FIGURE) continue
            val missing = alt.find(image.preview)?.groupValues?.get(1)?.isBlank()
                ?: page.source.calls.firstOrNull { it.start == image.start }?.args?.let { args ->
                    (args.firstOrNull { it.paramName == "label" } ?: args.getOrNull(1)?.takeUnless { it.isNamed })
                        ?.raw.isNullOrBlank()
                } ?: false
            when {
                missing -> report(Finding(Check.IMAGE_DESCRIPTION, page.path, image.start, image.path.orEmpty()))
                image.caption.isBlank() -> report(Finding(Check.IMAGE_CAPTION, page.path, image.start, image.title))
            }
        }
        for (match in hidden.findAll(page.source.visible)) {
            val start = match.range.first
            if (page.source.intersects(start) || start == 0 && match.value == "\uFEFF") continue
            val code = match.value[0].code.toString(16).uppercase().padStart(4, '0')
            report(Finding(Check.INVISIBLE, page.path, start, "U+$code", SourceChange(start, start + 1, "")))
        }
        for (match in todo.findAll(page.text)) {
            val start = match.range.first
            if (page.source.intersects(start) && !page.source.inComment(start)) continue
            val snippet = page.text.substring(start, minOf(page.text.length, start + 90))
                .substringBefore('\n').substringBefore("-->").trim()
            report(Finding(Check.TODO, page.path, start, snippet))
        }
    }
}
