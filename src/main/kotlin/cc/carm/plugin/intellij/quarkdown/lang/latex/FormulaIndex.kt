package cc.carm.plugin.intellij.quarkdown.lang.latex

import cc.carm.plugin.intellij.quarkdown.lang.QuarkdownSource
import cc.carm.plugin.intellij.quarkdown.lang.latex.QuarkdownEquationRegions.Kind

/** All offsets refer to the same immutable editor revision, including delimiters and labels. */
internal data class Formula(
    val start: Int,
    val end: Int,
    val tex: String,
    val block: Boolean,
    val label: String,
) {
    fun touches(left: Int, right: Int) = left <= end && right >= start
    fun signature(macros: Map<String, String>, color: Int, background: Int) =
        FormulaKey(tex, block, macros, color, background)
}

internal data class FormulaKey(
    val tex: String,
    val block: Boolean,
    val macros: Map<String, String>,
    val color: Int,
    val background: Int,
)

internal class FormulaIndex(source: QuarkdownSource) {
    val macros = if (".texmacro" in source.visible) QuarkdownLatexPreviewSource.macros(source.visible) else emptyMap()

    val formulas: List<Formula> = buildList {
        val text = source.text
        for (region in source.equations) {
            if (region.kind == Kind.TEX_MACRO || region.isEmpty || region.excluded.isNotEmpty()) continue
            val start = region.spanStart
            val end = region.spanEnd
            if (start < 0 || end > text.length || end <= start || start < (lastOrNull()?.end ?: 0)) continue
            val tex = text.substring(region.contentStart, region.contentEnd).trim()
            if (tex.isEmpty()) continue
            val block = region.kind == Kind.BLOCK || region.kind == Kind.MULTILINE || '\n' in tex
            val label = if (!block) "" else {
                val before = text.substring(start, region.contentStart)
                val after = text.substring(region.contentEnd, end)
                id.find(before + after)?.groupValues?.get(1).orEmpty()
            }
            add(Formula(start, end, tex, block, label))
        }
    }

    fun at(offset: Int): Formula? {
        val i = formulas.binarySearchBy(offset) { it.start }
        return formulas.getOrNull(if (i >= 0) i else -i - 2)?.takeIf { offset <= it.end }
    }

    private companion object {
        val id = Regex("""\{#([^}\r\n]+)}""")
    }
}
