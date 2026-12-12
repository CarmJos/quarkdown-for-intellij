package cc.carm.plugin.intellij.quarkdown.book

import cc.carm.plugin.intellij.quarkdown.lang.contentEnd
import kotlin.math.ceil

internal data class WordStats(val words: Int = 0, val cjk: Int = 0) {
    val total get() = words + cjk
    val minutes get() = ceil(words / 220.0 + cjk / 350.0).toInt()
    operator fun plus(other: WordStats) = WordStats(words + other.words, cjk + other.cjk)

    companion object {
        private val label = Regex("""\{#[^}\n]+}|</?[^>\n]+>""")
        private val cjkScripts = setOf(Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA,
            Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HANGUL)
        private val metadata = setOf("var", "docname", "docauthor", "doclang", "doctype", "ref", "cite",
            "include", "includeall", "subdocument", "bibliography", "read", "pageformat", "theme", "font")

        fun count(page: BookPage): WordStats = countProse(prose(page))

        /** Disjoint top-level sections, with nested headings counted with their parent. */
        fun sections(page: BookPage): List<Pair<BookElement, WordStats>> {
            val level = page.headings.minOfOrNull { it.level } ?: return emptyList()
            val headings = page.headings.filter { it.level == level }
            val value = prose(page)
            return headings.mapIndexed { index, heading ->
                val end = headings.getOrNull(index + 1)?.start ?: value.length
                heading to countProse(value.substring(heading.start, end))
            }
        }

        private fun prose(page: BookPage): String {
            val source = page.source
            val chars = source.visible.toCharArray()
            fun omit(start: Int, end: Int) {
                if (start >= 0 && start < end) chars.fill(' ', start, minOf(end, chars.size))
            }
            source.equations.forEach { omit(it.spanStart, it.spanEnd) }
            source.calls.forEach { call ->
                omit(call.start, if (call.name in metadata) call.contentEnd else call.nameEnd)
                call.args.filter { it.isNamed }.forEach { omit(it.nameStart, it.braceStart) }
            }
            page.links.forEach { omit(it.start, it.end + (it.fragment?.length?.plus(1) ?: 0)) }
            label.findAll(source.visible).forEach { omit(it.range.first, it.range.last + 1) }
            return chars.concatToString()
        }

        fun countProse(text: String): WordStats {
            var words = 0
            var cjk = 0
            var inWord = false
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i)
                i += Character.charCount(cp)
                when {
                    Character.UnicodeScript.of(cp) in cjkScripts && Character.isLetter(cp) -> {
                        cjk++
                        inWord = false
                    }
                    Character.isLetterOrDigit(cp) -> {
                        if (!inWord) words++
                        inWord = true
                    }
                    cp == '\''.code || cp == '’'.code || Character.getType(cp) == Character.NON_SPACING_MARK.toInt() -> Unit
                    else -> inWord = false
                }
            }
            return WordStats(words, cjk)
        }
    }
}
