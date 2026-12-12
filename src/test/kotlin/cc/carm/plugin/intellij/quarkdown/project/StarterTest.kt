package cc.carm.plugin.intellij.quarkdown.project

import cc.carm.plugin.intellij.quarkdown.QuarkdownEditorTestCase
import cc.carm.plugin.intellij.quarkdown.book.BookGraph
import cc.carm.plugin.intellij.quarkdown.book.LinkKind
import cc.carm.plugin.intellij.quarkdown.lang.QuarkdownSource

class StarterTest : QuarkdownEditorTestCase() {
    fun testEveryLocalTargetExistsAndChaptersAreReachable() {
        for (starter in Starter.entries) {
            val files = starter.generate(starter.sampleTitle, "Lin Chen")
            val graph = BookGraph.parse(files.filterKeys { it.endsWith(".qd") })
            val root = files.getValue("main.qd")
            assertTrue(root.contains(".doctype {${starter.type}}"))
            assertTrue(root.contains(".theme {${starter.palette.id}} layout:{${starter.layout}}"))
            assertEquals("docname", QuarkdownSource(root).calls.first().name)
            assertEquals(graph.pages.keys, graph.order("main.qd", true).map { it.path }.toSet())
            assertTrue(graph.cycles("main.qd").isEmpty())
            for (page in graph.pages.values) for (link in page.links) {
                if (link.kind !in setOf(LinkKind.INCLUDE, LinkKind.SUBDOCUMENT, LinkKind.BIBLIOGRAPHY)) continue
                assertTrue(link.path, files.containsKey(link.target(page.path)))
            }
            assertTrue(files.values.all { it.endsWith('\n') })
        }
    }

    fun testNoFolderEscapeAndPlainInlineFields() {
        for (invalid in listOf("", ".", "..", "foo/bar", "dir\\file", "C:one", "NUL", "com1.qd", "ending. ", "bad\n")) {
            assertFalse(invalid, Starter.validFolder(invalid))
        }
        for (valid in listOf("Example 1", "River-2", "试验册")) assertTrue(Starter.validFolder(valid))
        for (invalid in listOf("\nNext", "name}", ".include {file}", ".read", "A <!-- B")) {
            assertFalse(invalid, Starter.validField(invalid))
        }
        assertTrue(Starter.validField("A. B. Smith"))
        assertFalse(Starter.BOOK.generate("示例", "").getValue("main.qd").contains(".docauthor"))
    }
}
