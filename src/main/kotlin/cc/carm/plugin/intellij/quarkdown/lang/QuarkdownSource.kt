package cc.carm.plugin.intellij.quarkdown.lang

import cc.carm.plugin.intellij.quarkdown.lang.codeblock.QuarkdownCodeBlockSyntax
import cc.carm.plugin.intellij.quarkdown.lang.function.QuarkdownCallParser
import cc.carm.plugin.intellij.quarkdown.lang.function.QuarkdownCallParser.Call
import cc.carm.plugin.intellij.quarkdown.lang.latex.QuarkdownEquationRegions

/**
 * Offset-preserving view shared by authoring tools. Never treat source examples, metadata,
 * comments or TeX as executable Quarkdown. The original text remains the only edit target.
 */
internal class QuarkdownSource(val text: String) {
    val fences = QuarkdownCodeBlockSyntax.findFenceRanges(text, includeUnclosed = true)
    val frontMatterEnd = if (text.startsWith("---\n") || text.startsWith("---\r\n")) {
        metadataEnd.find(text, 4)?.range?.last?.plus(1) ?: 0
    } else 0

    private val literals = buildList {
        if (frontMatterEnd > 0) add(0 until frontMatterEnd)
        var i = frontMatterEnd
        var fence = 0
        while (i < text.length) {
            while (fence < fences.size && fences[fence].last < i) fence++
            val block = fences.getOrNull(fence)
            when {
                block != null && i in block -> {
                    add(block)
                    i = block.last + 1
                }
                text[i] == '\\' && text.getOrNull(i + 1) != '\n' -> i += 2
                text[i] == '<' && text.startsWith("<!--", i) -> {
                    val close = text.indexOf("-->", i + 4)
                    val end = if (close < 0) text.length else close + 3
                    add(i until end)
                    i = end
                }
                text[i] == '`' -> {
                    val start = i
                    while (text.getOrNull(i) == '`') i++
                    val count = i - start
                    var cursor = i
                    while (cursor < text.length && text[cursor] != '\n') {
                        if (text[cursor] != '`') {
                            cursor++
                            continue
                        }
                        val close = cursor
                        while (text.getOrNull(cursor) == '`') cursor++
                        if (cursor - close == count) {
                            add(start until cursor)
                            i = cursor
                            break
                        }
                    }
                }
                else -> i++
            }
        }
    }

    val visible: String by lazy(LazyThreadSafetyMode.PUBLICATION) {
        if (literals.isEmpty()) text else {
            val chars = text.toCharArray()
            for (range in literals) for (i in range) {
                if (chars[i] != '\n' && chars[i] != '\r') chars[i] = ' '
            }
            chars.concatToString()
        }
    }

    val equations by lazy(LazyThreadSafetyMode.PUBLICATION) { QuarkdownEquationRegions.find(visible).regions }

    private val protectedRanges by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val sorted = (literals + equations.map { it.span }).sortedBy { it.first }
        val merged = ArrayList<IntRange>()
        for (range in sorted) {
            val prev = merged.lastOrNull()
            if (prev == null || prev.last < range.first) merged.add(range)
            else if (prev.last < range.last) merged[merged.lastIndex] = prev.first..range.last
        }
        merged
    }

    fun intersects(start: Int, end: Int = start + 1): Boolean =
        protectedRanges.binarySearch {
            when {
                it.last < start -> -1
                it.first >= end -> 1
                else -> 0
            }
        } >= 0

    /** Includes only real chain segments, never a free-standing Foo::bar in prose. */
    val calls: List<Call> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        buildList {
            for (start in QuarkdownCallParser.findAllCallStarts(visible)) {
                if (intersects(start) || isEscaped(start) || text.getOrNull(start - 1) == '.') continue
                var call = QuarkdownCallParser.parseCall(text, start) ?: continue
                add(call)
                while (text.startsWith("::", call.end) && !intersects(call.end)) {
                    call = QuarkdownCallParser.parseCall(text, call.end) ?: break
                    add(call)
                }
            }
        }.sortedBy { it.start }
    }

    fun inComment(offset: Int): Boolean {
        val index = literals.binarySearch {
            when {
                it.last < offset -> -1
                it.first > offset -> 1
                else -> 0
            }
        }
        return index >= 0 && text.startsWith("<!--", literals[index].first)
    }

    fun isEscaped(offset: Int): Boolean {
        var i = offset
        while (i > 0 && text[i - 1] == '\\') i--
        return (offset - i) % 2 != 0
    }

    private companion object {
        val metadataEnd = Regex("""(?m)^(?:---|\.\.\.)[ \t]*\r?(?:\n|$)""")
    }
}

internal val Call.contentEnd: Int get() = args.lastOrNull()?.braceEnd ?: nameEnd
