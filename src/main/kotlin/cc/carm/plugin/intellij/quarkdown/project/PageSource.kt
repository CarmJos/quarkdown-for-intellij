package cc.carm.plugin.intellij.quarkdown.project

import cc.carm.plugin.intellij.quarkdown.lang.QuarkdownSource
import cc.carm.plugin.intellij.quarkdown.lang.contentEnd
import cc.carm.plugin.intellij.quarkdown.lang.format.SourceChange
import cc.carm.plugin.intellij.quarkdown.lang.function.QuarkdownCallParser.Arg
import cc.carm.plugin.intellij.quarkdown.lang.function.QuarkdownCallParser.Call

internal enum class PageField(val function: String, val parameter: String) {
    TYPE("doctype", "type"),
    COLOR("theme", "color"),
    LAYOUT("theme", "layout"),
    SIZE("pageformat", "size"),
    ORIENTATION("pageformat", "orientation"),
    MARGIN("pageformat", "margin"),
    MAIN("font", "main"),
    HEADING("font", "heading"),
    CODE("font", "code"),
    POINTS("font", "size"),
    HEADER("pagemargin", "topcenter"),
    FOOTER("pagemargin", "bottomcenter");

    val key get() = "qd.page." + name.lowercase()
    val isMarginContent get() = function == "pagemargin"

    /** Only accept single-line values. Allow the page counters in running text. */
    fun accepts(input: String): Boolean {
        val value = input.trim()
        if (value.isEmpty()) return true
        if (input.any { it.isISOControl() || it in "{}\\" } || value.contains("<!--")) return false
        return when (this) {
            TYPE -> value.lowercase() in types
            COLOR, LAYOUT -> theme.matches(value)
            SIZE -> value.lowercase() in sizes
            ORIENTATION -> value.lowercase() in orientations
            MARGIN -> value.split(Regex(" +")).let { parts -> parts.size in 1..4 && parts.all(length::matches) }
            POINTS -> length.matches(value) && value.takeWhile { it.isDigit() || it == '.' }.toDoubleOrNull()?.let { it > 0 } == true
            HEADER, FOOTER -> Starter.validField(counter.replace(value, "1"))
            MAIN, HEADING, CODE -> !value.startsWith('.') || value.startsWith("./") || value.startsWith("../")
        }
    }

    companion object {
        val types = listOf("plain", "paged", "slides", "docs")
        val sizes = (0..10).map { "a$it" } + (0..5).map { "b$it" } + listOf("letter", "legal", "ledger")
        val orientations = listOf("portrait", "landscape")
        val layouts = listOf("latex", "hyperlegible", "minimal", "focus", "beamer")
        private val theme = Regex("[a-zA-Z0-9_-]+")
        private val length = Regex("""(?:0|[0-9]+(?:\.[0-9]+)?(?:mm|cm|in|pt|px|em|rem|%))""")
        private val counter = Regex("""\.(?:currentpage|totalpages)\b""")
    }
}

/**
 * A source-preserving form. Scoped rules (odd/even pages, ranges), nested calls, fallback
 * fonts and independent margin positions belong to the author. Show the last global value
 * per field and apply only the edits the user actually made.
 */
internal class PageSource(private val source: QuarkdownSource) {
    constructor(text: String) : this(QuarkdownSource(text))

    private val text = source.text
    private val rules = mutableListOf<Rule>()
    private val owners = mutableMapOf<PageField, Rule>()
    private val blocked = mutableSetOf<PageField>()
    private val newline = if ("\r\n" in text) "\r\n" else "\n"
    private var insertion = source.frontMatterEnd
    var title: String = ""
        private set

    private data class Rule(
        val call: Call,
        val parameters: List<String>,
        val fields: Map<PageField, Arg>,
        val end: Int,
    )

    init {
        var enclosing = 0
        for (call in source.calls) {
            val nested = call.start < enclosing
            enclosing = maxOf(enclosing, call.contentEnd)
            if (nested || call.isChained || (call.start > 0 && text[call.start - 1] != '\n')) continue
            if (call.name == "docname") title = call.args.firstOrNull()?.raw.orEmpty()
            if (call.name in setOf("docname", "docauthor", "doctype") && !call.hasBodyArgument) {
                insertion = afterLine(call.contentEnd)
            }
            val params = signatures[call.name] ?: continue
            val names = call.args.mapIndexed { i, arg -> arg.paramName ?: params.getOrNull(i).orEmpty() }
            val fields = PageField.entries.filter { it.function == call.name }
            val end = lineEnd(call.contentEnd)
            val simple = call.contentEnd <= text.length && text.substring(call.contentEnd, end).isBlank() &&
                '\n' !in text.substring(call.start, call.contentEnd) && names.distinct().size == names.size
            if (call.name == "pagemargin" || call.name == "footer") {
                val key = if (call.name == "footer") "bottomcenter"
                    else call.args.getOrNull(names.indexOf("position"))?.raw?.trim()?.lowercase()
                val field = PageField.entries.find { it.isMarginContent && it.parameter == key } ?: continue
                val content = if (call.hasBodyArgument) body(end) else call.args.getOrNull(names.indexOf("content"))
                if (!simple || content == null || !field.accepts(content.raw) || names.any { it !in params }) {
                    blocked.add(field)
                } else {
                    add(Rule(call, names, mapOf(field to content), maxOf(content.rawEnd, end)))
                }
                continue
            }
            if (call.name == "pageformat") {
                if ("side" in names || "pages" in names) continue
                if ("width" in names || "height" in names) blocked.add(PageField.SIZE)
            }
            if (call.args.isEmpty() && !call.hasBodyArgument) continue
            if (!simple || call.hasBodyArgument || "" in names) {
                blocked.addAll(fields)
                continue
            }
            val args = fields.mapNotNull { field ->
                val arg = call.args.getOrNull(names.indexOf(field.parameter)) ?: return@mapNotNull null
                if (!field.accepts(arg.raw)) blocked.add(field)
                field to arg
            }.toMap()
            add(Rule(call, names, args, end))
        }
    }

    private fun add(rule: Rule) {
        rules.add(rule)
        for (field in rule.fields.keys) owners[field] = rule
    }

    private fun lineEnd(offset: Int): Int {
        val end = text.indexOf('\n', offset).let { if (it < 0) text.length else it }
        return if (end > offset && text[end - 1] == '\r') end - 1 else end
    }

    private fun afterLine(offset: Int) = text.indexOf('\n', offset).let { if (it < 0) text.length else it + 1 }

    /** A single indented line can be edited in place. A richer body stays in source. */
    private fun body(end: Int): Arg? {
        val start = afterLine(end)
        val stop = lineEnd(start)
        val value = text.substring(start, stop).trimStart()
        if (value.isBlank()) return null
        var next = afterLine(stop)
        while (next < text.length && text.substring(next, lineEnd(next)).isBlank()) next = afterLine(next)
        if (text.getOrNull(next)?.isWhitespace() == true) return null
        return Arg(null, value, stop - value.length, stop, start, stop)
    }

    fun canEdit(field: PageField): Boolean = field !in blocked
    operator fun get(field: PageField): String = owners[field]?.fields?.get(field)?.raw?.trim().orEmpty()

    fun changes(values: Map<PageField, String>): List<SourceChange> {
        val requested = values.mapValues { it.value.trim() }.filter { (field, value) -> canEdit(field) && value != get(field) }
        require(requested.all { (k, v) -> k.accepts(v) })
        val changes = mutableListOf<SourceChange>()
        val byRule = linkedMapOf<Rule?, MutableMap<PageField, String>>()
        for ((key, value) in requested) {
            val owner = owners[key] ?: rules.lastOrNull { !key.isMarginContent && it.call.name == key.function }
            byRule.getOrPut(owner) { linkedMapOf() }[key] = value
        }
        for ((rule, edits) in byRule) {
            if (rule == null) {
                val block = newRules(edits)
                val prefix = if (insertion > 0 && text[insertion - 1] != '\n') newline else ""
                val suffix = if (insertion < text.length && text[insertion] !in "\r\n.") newline else ""
                changes.add(SourceChange(insertion, insertion, prefix + block + newline + suffix))
            } else if (edits.keys.first().isMarginContent) {
                val content = rule.fields.values.single()
                val value = edits.values.single()
                changes.add(if (value.isEmpty()) remove(rule) else SourceChange(content.rawStart, content.rawEnd, value))
            } else {
                changes.add(rewrite(rule, edits))
            }
        }
        return changes.sortedWith(compareByDescending<SourceChange> { it.start }.thenByDescending { it.end })
    }

    private fun remove(rule: Rule) = SourceChange(rule.call.start, afterLine(rule.end), "")

    private fun newRules(edits: Map<PageField, String>): String = buildList {
        for ((function, fields) in PageField.entries.filter { it in edits }.groupBy { it.function }) {
            if (function == "pagemargin") {
                for (field in fields) add(".pagemargin {${field.parameter}}$newline    ${edits[field]}")
            } else {
                val first = signatures.getValue(function).first()
                add(".$function" + fields.joinToString("") { field ->
                    val name = if (field.parameter == first && function != "pageformat") "" else "${field.parameter}:"
                    " $name{${edits[field]}}"
                })
            }
        }
    }.joinToString(newline)

    private fun rewrite(rule: Rule, edits: Map<PageField, String>): SourceChange {
        val call = rule.call
        val replacement = StringBuilder(text.substring(call.start, call.nameEnd))
        var previous = call.nameEnd
        var removedPositional = false
        for ((i, arg) in call.args.withIndex()) {
            val key = rule.fields.entries.find { it.value == arg }?.key
            val value = key?.let { edits[it] }
            if (value == "") {
                if (!arg.isNamed) removedPositional = true
            } else {
                replacement.append(text, previous, arg.fullStart)
                if (removedPositional && !arg.isNamed) replacement.append(rule.parameters[i]).append(':')
                replacement.append(text, arg.fullStart, arg.rawStart)
                replacement.append(value ?: arg.raw).append('}')
            }
            previous = arg.braceEnd
        }
        for ((field, value) in edits) if (field !in rule.fields) {
            replacement.append(" ${field.parameter}:{$value}")
        }
        if (replacement.length == call.nameEnd - call.start) return remove(rule)
        return SourceChange(call.start, call.contentEnd, replacement.toString())
    }

    private companion object {
        val signatures = mapOf(
            "doctype" to listOf("type"),
            "theme" to listOf("color", "layout"),
            "font" to listOf("main", "heading", "code", "size"),
            "pageformat" to listOf("size", "side", "pages", "orientation", "width", "height", "margin"),
            "pagemargin" to listOf("position", "content"),
            "footer" to listOf("content"),
        )
    }
}
