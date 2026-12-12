package cc.carm.plugin.intellij.quarkdown.lang.function

import cc.carm.plugin.intellij.quarkdown.lang.QuarkdownSource
import cc.carm.plugin.intellij.quarkdown.lang.contentEnd
import cc.carm.plugin.intellij.quarkdown.lang.function.QuarkdownCallParser.Call
import cc.carm.plugin.intellij.quarkdown.lang.lsp.QuarkdownFunctionSignature

internal enum class ArgumentChange { NAME, POSITIONAL, EXPAND, COLLAPSE, ADD_REQUIRED }

internal data class CallEdit(val start: Int, val end: Int, val replacement: String, val caret: Int)

/** All offsets refer to the original document. No rewriting or evaluation of argument values. */
internal object CallEdits {
    private val separator = Regex("""[ \t]*(?:\\[ \t]*\r?\n[ \t]*)?""")

    fun callAt(source: QuarkdownSource, caret: Int): Call? {
        if (source.intersects(caret)) return null
        val call = source.calls.lastOrNull { caret in it.start..it.contentEnd } ?: return null
        if (call.contentEnd > source.text.length) return null
        var pos = call.nameEnd
        for (arg in call.args) {
            if (!separator.matches(source.text.substring(pos, arg.fullStart))) return null
            pos = arg.fullEnd
        }
        return call
    }

    fun plan(
        text: String,
        call: Call,
        caret: Int,
        change: ArgumentChange,
        signature: QuarkdownFunctionSignature? = null,
        indent: String = "    ",
    ): CallEdit? {
        val names = signature?.takeIf { call.name == it.name }?.parameterNames.orEmpty()
        val named = names.map { it.lowercase() }
        val implicit = if (call.isChained) 1 else 0
        val first = call.args.indexOfFirst { caret <= it.fullEnd }.coerceAtLeast(0)
        val expanding = change == ArgumentChange.EXPAND
        val layout = expanding || change == ArgumentChange.COLLAPSE
        if (layout) {
            if (call.args.size < 2) return null
            val multiline = text.indexOf('\n', call.nameEnd) in call.nameEnd until call.contentEnd
            if (multiline == expanding || call.args.any { '\n' in it.raw }) return null
        } else {
            if (names.isEmpty() || names.size != named.distinct().size) return null
            // Neither a skipped optional argument nor reordered named arguments can
            // safely be turned into positional arguments without changing evaluation.
            val taken = named.take(implicit).toMutableSet()
            var sawNamed = false
            for ((i, arg) in call.args.withIndex()) {
                val expected = named.getOrNull(i + implicit) ?: return null
                val key = arg.paramName ?: expected
                if (key !in named || !taken.add(key) || (!arg.isNamed && sawNamed)) return null
                if (change == ArgumentChange.POSITIONAL && key != expected) return null
                sawNamed = sawNamed || arg.isNamed
            }
            if (change == ArgumentChange.ADD_REQUIRED) {
                val header = signature?.signatureText?.trim() ?: return null
                val parsed = QuarkdownCallParser.parseCall(header, 0) ?: return null
                if (parsed.name != call.name || parsed.args.map { it.paramName } != named ||
                    parsed.contentEnd > header.length) return null
                // A block body supplies the final argument. When its type is ambiguous,
                // avoid silently moving it to another parameter.
                if (call.hasBodyArgument && !taken.add(named.last())) return null
                val missing = names.filterIndexed { i, _ ->
                    val spec = parsed.args[i].raw.trim()
                    named[i] !in taken && spec.isNotEmpty() && '=' !in spec && '?' !in spec && "..." !in spec
                }
                if (missing.isEmpty()) return null
                val prefix = if (text.indexOf('\n', call.nameEnd) in call.nameEnd until call.contentEnd) {
                    continuation(text, call.start, indent)
                } else " "
                val addition = missing.joinToString(prefix, prefix) { "$it:{}" }
                return CallEdit(call.contentEnd, call.contentEnd, addition, call.contentEnd + addition.indexOf('{') + 1)
            }
        }

        val space = if (expanding) continuation(text, call.start, indent) else " "
        var prev = call.nameEnd
        val result = StringBuilder()
        var newCaret = caret
        for ((index, arg) in call.args.withIndex()) {
            if (layout) result.append(space) else result.append(text, prev, arg.fullStart)
            when {
                change == ArgumentChange.NAME && !arg.isNamed && index >= first ->
                    result.append(names[index + implicit]).append(':')
                change != ArgumentChange.POSITIONAL -> result.append(text, arg.fullStart, arg.braceStart)
            }
            val brace = call.nameEnd + result.length
            if (caret > prev && caret <= arg.fullEnd) {
                newCaret = if (caret < arg.braceStart) brace else brace + caret - arg.braceStart
            }
            result.append(text, arg.braceStart, arg.fullEnd)
            prev = arg.fullEnd
        }
        val value = result.toString()
        if (value == text.substring(call.nameEnd, call.contentEnd)) return null
        return CallEdit(call.nameEnd, call.contentEnd, value, newCaret)
    }

    internal fun continuation(text: String, start: Int, indent: String): String {
        val beginning = text.lastIndexOf('\n', start - 1) + 1
        return " \\\n" + text.substring(beginning, start).takeWhile { it == ' ' || it == '\t' } + indent
    }
}
