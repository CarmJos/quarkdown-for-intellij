package cc.carm.plugin.intellij.quarkdown.book

import cc.carm.plugin.intellij.quarkdown.lang.QuarkdownSource

internal data class BibEntry(
    val path: String,
    val offset: Int,
    val key: String,
    val type: String,
    val author: String,
    val title: String,
    val year: String,
    val publication: String,
    val doi: String,
) {
    val description: String get() = listOf(author, year, title).filter(String::isNotBlank).joinToString(" · ")
    fun matches(query: String): Boolean {
        val content = "$key $description $publication $doi"
        return query.trim().split(' ').all { content.contains(it, ignoreCase = true) }
    }
}

internal data class Citation(val key: String, val start: Int, val end: Int)

/** Tolerant structural reader for editor discovery. Keep duplicate keys and exact source offsets. */
internal object Bibliography {
    private val command = Regex("""@([a-zA-Z]+)\s*([({])""")
    private val fieldName = Regex("""([a-zA-Z][a-zA-Z0-9_.:-]*)\s*=\s*""")
    private const val MAX_FIELD = 4096
    private val spaces = Regex("""\s+""")
    private val citationKey = Regex("""[^,\s{}]+""")

    fun citations(source: QuarkdownSource): List<Citation> = buildList {
        for (call in source.calls) {
            if (call.name != "cite" || call.isChained) continue
            val arg = call.args.firstOrNull { !it.isNamed || it.paramName in setOf("key", "keys") } ?: continue
            if (arg.rawEnd >= source.text.length || arg.raw.contains('{') || arg.raw.trimStart().startsWith('.')) continue
            for (match in citationKey.findAll(arg.raw)) {
                val start = arg.rawStart + match.range.first
                add(Citation(match.value, start, start + match.value.length))
            }
        }
    }

    fun parse(path: String, text: String): List<BibEntry> = buildList {
        val strings = mutableMapOf<String, String>()
        var cursor = 0
        while (cursor < text.length) {
            val match = command.find(text, cursor) ?: break
            val lineStart = text.lastIndexOf('\n', match.range.first - 1) + 1
            if ((lineStart until match.range.first).any { text[it] == '%' }) {
                cursor = text.indexOf('\n', match.range.first).takeIf { it >= 0 } ?: text.length
                continue
            }
            val type = match.groupValues[1].lowercase()
            val open = match.range.last
            val end = close(text, open, text.length)
            if (end >= text.length) {
                // Incomplete entry while typing: try the next declaration.
                cursor = open + 1
                continue
            }
            cursor = end + 1
            if (type == "preamble" || type == "comment") continue
            if (type == "string") {
                strings.putAll(fields(text, open + 1, end, strings))
                continue
            }
            val comma = (open + 1 until end).firstOrNull { text[it] == ',' } ?: continue
            val key = text.substring(open + 1, comma).trim()
            if (key.isBlank() || key.any { it.isWhitespace() || it in "{}" }) continue
            val values = fields(text, comma + 1, end, strings)
            fun content(vararg names: String) = names.firstNotNullOfOrNull { values[it] }.orEmpty()
            add(BibEntry(path, text.indexOf(key, open + 1), key, type, content("author", "editor"),
                content("title"), content("year", "date").take(4),
                content("journal", "booktitle", "publisher", "institution"), content("doi")))
        }
    }

    private fun fields(text: String, start: Int, end: Int, strings: Map<String, String>): Map<String, String> = buildMap {
        var i = start
        while (i < end) {
            if (text[i].isWhitespace() || text[i] == ',') {
                i++
                continue
            }
            if (text[i] == '%') {
                i = text.indexOf('\n', i).takeIf { it >= 0 } ?: end
                continue
            }
            val field = fieldName.matchAt(text, i) ?: break
            i = field.range.last + 1
            val result = StringBuilder()
            while (i < end) {
                if (text[i] == '{' || text[i] == '"') {
                    val next = close(text, i, end)
                    result.append(text, i + 1, minOf(next, i + 1 + MAX_FIELD - result.length))
                    i = next + 1
                } else {
                    val first = i
                    while (i < end && text[i] !in ",#" && !text[i].isWhitespace()) i++
                    val value = text.substring(first, i)
                    // Bound string expansion, including user-defined, recursive concatenations.
                    result.append((strings[value.lowercase()] ?: value).take(MAX_FIELD - result.length))
                }
                while (i < end && text[i].isWhitespace()) i++
                if (i >= end || text[i] != '#') break
                i++
                while (i < end && text[i].isWhitespace()) i++
            }
            put(field.groupValues[1].lowercase(), result.toString().replace("{", "").replace("}", "")
                .replace("\\\"", "\"").replace(spaces, " ").trim())
        }
    }

    /** Balanced braces inside quoted fields and commas in values do not terminate entries. */
    private fun close(text: String, start: Int, end: Int): Int {
        val opener = text[start]
        var depth = 0
        var quote = false
        var i = start + 1
        while (i < end) {
            when (text[i]) {
                '\\' -> i++
                '{' -> depth++
                '}' -> if (depth > 0) depth-- else if (!quote && opener == '{') return i
                ')' -> if (depth == 0 && !quote && opener == '(') return i
                '"' -> if (depth == 0) {
                    if (opener == '"') return i
                    quote = !quote
                }
            }
            i++
        }
        return end
    }
}
