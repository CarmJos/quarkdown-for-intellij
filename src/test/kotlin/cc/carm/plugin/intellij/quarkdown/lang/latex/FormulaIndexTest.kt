package cc.carm.plugin.intellij.quarkdown.lang.latex

import cc.carm.plugin.intellij.quarkdown.lang.QuarkdownSource
import org.junit.Assert.*
import org.junit.Test

class FormulaIndexTest {
    @Test fun previewUsesWholeSpansAndCopiesBareTeX() {
        val source = "At $ x^2 $, then\n\n$ y + 1 $ {#plus}\n\n$$$ {#frac}\n\\frac{d}{t}\n$$$\n\n.math {a+b}"
        val index = FormulaIndex(QuarkdownSource(source))
        assertEquals(listOf("x^2", "y + 1", "\\frac{d}{t}", "a+b"), index.formulas.map { it.tex })
        assertFalse(index.formulas.first().block)
        assertTrue(index.formulas[2].block)
        assertEquals("frac", index.formulas[2].label)
        assertEquals("plus", index.formulas[1].label)
        assertEquals("x^2", index.at(source.indexOf("x^2"))?.tex)
        assertNull(index.at(0))
        assertEquals("a+b", index.at(source.lastIndex)?.tex)
        assertTrue(index.formulas.first().touches(0, source.length))
    }

    @Test fun skipsCodeDeclarationsAndDynamicMathCalls() {
        val source = ".texmacro {\\wiggle} {\\sim}\n\n` $ ignored $ `\n\n" +
            "```qd\n$ nope $\n```\n\n<!-- $ hidden $ -->\n\n$ a \\wiggle b $\n\n.math {n = .count}"
        val index = FormulaIndex(QuarkdownSource(source))
        assertEquals(mapOf("\\wiggle" to "\\sim"), index.macros)
        assertEquals(listOf("a \\wiggle b"), index.formulas.map { it.tex })
    }
}
