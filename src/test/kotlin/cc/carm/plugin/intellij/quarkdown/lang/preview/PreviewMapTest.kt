package cc.carm.plugin.intellij.quarkdown.lang.preview

import cc.carm.plugin.intellij.quarkdown.book.BookGraph
import org.junit.Assert.*
import org.junit.Test

class PreviewMapTest {
    private val files = mapOf(
        "main.qd" to "# First\n\n.include {other.qd}\n\n## Last\n\nEnd",
        "other.qd" to "## Bank {#pier}\n\n![Path](pic.jpg) {#fig}\n\n.include {table.qd}\n\n$ a + b $ {#eq}\n",
        "table.qd" to "| A | B |\n| - | - |\n| C | D |\n\"Data\" {#table}\n\n.include {main.qd}",
        "outside.qd" to "# Unrelated",
    )

    @Test fun includePositionsAndKindsFollowPrintedOrderEvenInACycle() {
        val map = PreviewMap(BookGraph.parse(files), "main.qd")
        assertEquals(listOf("h1", "h2", "img", "table", "formula", "h2"), map.stops.map { it.kind })
        assertEquals(listOf(0, 0, 0, 0, 0, 1), map.stops.map { it.ordinal })
        assertEquals(1, map.resolve("other.qd", 2)?.index)
        assertEquals(2, map.resolve("other.qd", files.getValue("other.qd").indexOf("pic"))?.index)
        assertEquals(3, map.resolve("table.qd", 1)?.index)
        assertEquals(5, map.resolve("main.qd", files.getValue("main.qd").indexOf("Last"))?.index)
        assertNull(map.resolve("outside.qd", 0))
        assertTrue(map.descriptors.contains("""["h2","pier",0]"""))
        assertFalse(map.descriptors.contains("main.qd"))
    }

    @Test fun preciseOrdinalOnlyFromCurrentGeneration() {
        val map = PreviewMap(BookGraph.parse(files), "main.qd")
        assertEquals("table.qd", map.target("fresh:3", "fresh")?.owner)
        for (value in listOf("old:3", "fresh:../../../secrets", "fresh:-1", "fresh:6", "fresh:4.0", "fresh:3:0")) {
            assertNull(map.target(value, "fresh"))
        }
    }

    @Test fun noSourceTextBecomesScript() {
        val map = PreviewMap(BookGraph.parse(mapOf("p" to "# Test {#a');alert(1);//}\n\n# </script>")), "p")
        for (unsafe in listOf("<", ">", "'", ";", "/", "alert(")) assertFalse(map.descriptors.contains(unsafe))
    }

    @Test fun noHeadingsUsesProgressAndNestedIncludeAllAppearsInPlace() {
        val plain = PreviewMap(BookGraph.parse(mapOf("p" to "abcdefghij")), "p")
        assertEquals(PreviewMap.Position(-1, 0.5, 0.5), plain.resolve("p", 5))
        val graph = BookGraph.parse(mapOf(
            "main.qd" to "# A\n\n.includeall\n    - two.qd\n    - three.qd\n\n# D",
            "two.qd" to "# B", "three.qd" to "# C",
        ))
        val map = PreviewMap(graph, "main.qd")
        assertEquals(listOf("A", "B", "C", "D"), map.stops.map { it.target.title })
    }
}
