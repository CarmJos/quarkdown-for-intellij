package cc.carm.plugin.intellij.quarkdown.book

import cc.carm.plugin.intellij.quarkdown.lang.QuarkdownSource
import cc.carm.plugin.intellij.quarkdown.lang.contentEnd
import cc.carm.plugin.intellij.quarkdown.lang.function.QuarkdownCallParser.Call
import java.nio.file.InvalidPathException
import java.nio.file.Path

internal enum class LinkKind { INCLUDE, SUBDOCUMENT, IMAGE, BIBLIOGRAPHY, READ, LINK, ASSET }

/** Absolute source offsets cover just the path, excluding quotes, title and fragment. */
internal data class DocumentLink(
    val kind: LinkKind,
    val path: String,
    val start: Int,
    val end: Int,
    val fragment: String? = null,
    val call: Call? = null,
) {
    val isSource get() = kind == LinkKind.INCLUDE || kind == LinkKind.SUBDOCUMENT
    val isLibrary get() = kind == LinkKind.INCLUDE && path.none { it == '.' || it == '/' || it == '\\' }
    val isPublic get() = path.startsWith("@/")

    fun assetPath(owner: String, main: String): String? = when {
        isLibrary -> null
        path.isEmpty() -> owner
        else -> BookPaths.asset(owner, main, path)
    }

    fun target(owner: String): String? = if (path.isEmpty()) owner else BookPaths.resolve(owner, path)
}

internal object BookPaths {
    private val network = Regex("""^(?:[a-zA-Z][a-zA-Z0-9+.-]+:|//|\\\\)""")
    private val drive = Regex("""^[a-zA-Z]:[\\/]""")
    fun external(value: String) = network.containsMatchIn(value) && !drive.containsMatchIn(value)

    /** Public files belong to the compiled root, including inside nested chapters. */
    fun asset(owner: String, main: String, path: String): String? {
        val value = path.trim().removeSurrounding("\"").removeSurrounding("'")
        return if (value.startsWith("@/")) resolve(main, "public/" + value.drop(2)) else resolve(owner, value)
    }

    fun resolve(owner: String, path: String): String? {
        if (external(path) || '\u0000' in path || path.isBlank()) return null
        return try {
            val relative = path.replace('\\', '/').replace("%20", " ").replace("%28", "(").replace("%29", ")")
            Path.of(owner).resolveSibling(relative).normalize().toString().replace('\\', '/')
        } catch (_: InvalidPathException) {
            null
        }
    }

    fun relative(owner: String, target: String): String = try {
        val directory = Path.of(owner).parent ?: Path.of("")
        directory.relativize(Path.of(target)).toString().replace('\\', '/')
    } catch (_: IllegalArgumentException) {
        target
    }
}

/** Static references only. Never execute user functions to discover project files. */
internal object DocumentLinks {
    private val mdStart = Regex("""(![ \t]*(?:\([^\n)]*\)[ \t]*)?)?\[([^]\n]*)][ \t]*\([ \t]*""")
    private val item = Regex("""[ \t]*[-*+][ \t]+(.+?)[ \t]*""")
    private val functions = mapOf(
        "include" to LinkKind.INCLUDE,
        "subdocument" to LinkKind.SUBDOCUMENT,
        "bibliography" to LinkKind.BIBLIOGRAPHY,
        "read" to LinkKind.READ,
        "csv" to LinkKind.READ,
        "image" to LinkKind.IMAGE,
    )

    fun parse(source: QuarkdownSource): List<DocumentLink> = buildList {
        val text = source.text
        for (call in source.calls) {
            if (call.contentEnd > text.length || call.isChained) continue
            val argument = call.args.firstOrNull { !it.isNamed || it.paramName in pathNames }
            if (call.name == "includeall") {
                if (argument != null) {
                    addItems(text, call, argument.rawStart, argument.rawEnd, body = false)
                } else if (call.hasBodyArgument) {
                    val start = text.indexOf('\n', call.contentEnd)
                    if (start >= 0) addItems(text, call, start + 1, text.length, body = true)
                }
                continue
            }
            if (call.name == "font") {
                for (arg in call.args) {
                    if (arg.isNamed && arg.paramName !in fontNames) continue
                    val link = literal(LinkKind.ASSET, arg.raw, arg.rawStart, call) ?: continue
                    if (link.path.substringAfterLast('.').lowercase() in fontExtensions) add(link)
                }
                continue
            }
            val kind = functions[call.name] ?: continue
            if (argument != null) literal(kind, argument.raw, argument.rawStart, call)?.let(::add)
        }
        for (match in mdStart.findAll(source.visible)) {
            val start = match.range.first
            if (source.intersects(start) || source.isEscaped(start)) continue
            val image = match.groups[1] != null
            val open = match.range.last + 1
            val angled = text.getOrNull(open) == '<'
            var pos = if (angled) open + 1 else open
            val pathStart = pos
            var depth = 0
            while (pos < text.length) {
                val c = text[pos]
                if (c == '\n' || c == '\r' || (angled && c == '>')) break
                if (!angled) {
                    if (c.isWhitespace() || (c == ')' && depth == 0)) break
                    if (c == '(') depth++
                    if (c == ')') depth--
                }
                pos++
            }
            val path = text.substring(pathStart, pos)
            if (path.isBlank() || BookPaths.external(path)) continue
            if (angled && text.getOrNull(pos++) != '>') continue
            if (text.getOrNull(pos) != ')' && linkClose.matchAt(text, pos) == null) continue
            val kind = when {
                image -> LinkKind.IMAGE
                path.substringBefore('#').substringAfterLast('.').lowercase() in documentExtensions -> LinkKind.SUBDOCUMENT
                else -> LinkKind.LINK
            }
            literal(kind, path, pathStart, null)?.let(::add)
        }
    }.sortedBy { it.start }

    val fontExtensions = setOf("ttf", "otf", "ttc", "woff", "woff2")
    private val fontNames = setOf("main", "heading", "code")
    private val pathNames = setOf("file", "files", "path", "paths", "source", "src", "url")
    private val documentExtensions = setOf("qd", "md")
    private val linkClose = Regex("""[ \t]+(?:(?:"[^"\n]*"|'[^'\n]*')[ \t]*)?\)""")

    private fun MutableList<DocumentLink>.addItems(text: String, call: Call, start: Int, end: Int, body: Boolean) {
        val callLine = text.lastIndexOf('\n', call.start - 1) + 1
        val indent = text.substring(callLine, call.start).takeWhile(Char::isWhitespace).length
        var pos = start
        while (pos < end) {
            val next = text.indexOf('\n', pos).let { if (it < 0) end else minOf(it, end) }
            val line = text.substring(pos, next)
            if (line.isNotBlank()) {
                if (body && line.takeWhile(Char::isWhitespace).length <= indent) break
                val value = item.matchEntire(line)?.groups?.get(1) ?: break
                literal(LinkKind.INCLUDE, value.value, pos + value.range.first, call)?.let(::add)
            }
            pos = next + 1
        }
    }

    private fun literal(kind: LinkKind, raw: String, offset: Int, call: Call?): DocumentLink? {
        val value = raw.trim().removeSurrounding("\"").removeSurrounding("'")
        if (value.isEmpty() || value.any { it in "{}\r\n" } || BookPaths.external(value)) return null
        if (value.startsWith('.') && !value.startsWith("./") && !value.startsWith("../") &&
            !value.startsWith(".\\") && !value.startsWith("..\\")) return null
        val hasFragment = kind == LinkKind.LINK || kind == LinkKind.SUBDOCUMENT
        val path = if (hasFragment) value.substringBefore('#') else value
        val anchor = if (hasFragment && '#' in value) value.substringAfter('#') else null
        val start = offset + raw.indexOf(value)
        return DocumentLink(kind, path, start, start + path.length, anchor, call)
    }
}
