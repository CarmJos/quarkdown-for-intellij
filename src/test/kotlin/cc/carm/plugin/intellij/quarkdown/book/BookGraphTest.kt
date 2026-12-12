package cc.carm.plugin.intellij.quarkdown.book

import org.junit.Assert.*
import org.junit.Test

class BookGraphTest {
    private val files = linkedMapOf(
        "book/main.qd" to ".include {chapters/one.qd}\n\n.includeall\n    - two.qd\n    - third.qd\n\n" +
            "[Glossary](glossary.qd#words)\n\n.subdocument {about.md}",
        "book/chapters/one.qd" to ".include file:{part.qd}\n\n.include {../third.qd}",
        "book/chapters/part.qd" to "# Test",
        "book/two.qd" to ".include {absent.qd}",
        "book/third.qd" to "Text",
        "book/glossary.qd" to "[Back](main.qd)",
        "book/about.md" to "[Home](main.qd)",
    )

    @Test fun includesResolveAgainstTheirOwnFile() {
        val graph = BookGraph.parse(files)
        val selection = graph.select("book/chapters/part.qd")
        assertEquals("book/main.qd", selection.main)
        assertFalse(selection.ambiguous)
        assertEquals(listOf("main.qd", "one.qd", "part.qd", "third.qd", "two.qd"),
            graph.order(selection.main).map { it.name })
        assertEquals(7, graph.order(selection.main, true).size)
        assertTrue(graph.cycles(selection.main).isEmpty())
        assertEquals("book/glossary.qd", graph.select("book/glossary.qd").main)
        assertNull(graph.edges("book/two.qd").single().to)
        assertEquals("words", graph.edges(selection.main).first { it.to == "book/glossary.qd" }.link.fragment)
    }

    @Test fun sharedChapterNeedsAnExplicitChoice() {
        val graph = BookGraph.parse(files + ("appendix.qd" to ".include {book/third.qd}"))
        val chapter = "book/third.qd"
        assertTrue(graph.select(chapter).ambiguous)
        assertEquals(chapter, graph.select(chapter).main)
        assertEquals("book/main.qd", graph.select(chapter, "book/main.qd").main)
        assertEquals(chapter, graph.select(chapter, "book/about.md").main)
        assertEquals("book/main.qd", graph.select("book/two.qd", "appendix.qd").main)
    }

    @Test fun includeCyclesAreDifferentFromLinkCycles() {
        val graph = BookGraph.parse(files + ("book/third.qd" to ".include {./main.qd}"))
        assertEquals("book/third.qd", graph.cycles("book/main.qd").single().from)
        assertEquals("book/main.qd", graph.select("book/main.qd").main)
        assertEquals(7, graph.order("book/main.qd", true).size)
    }

    @Test fun skipExamplesCommentsAndComputedPaths() {
        val source = "`.include {code.qd}`\n<!-- [X](x.qd) -->\n```qd\n.include {example.qd}\n```\n" +
            ".include {.filepath}\n.includeall {.listfiles {parts}}\n\n" +
            ".includeall {\n    - a.qd\n    - chapters/b.qd\n}\n" +
            "!(60%)[Alt](assets/x.png \"Photo\") {#figure}\n[Local](#figure)\n" +
            "![Remote](https://example.org/img.png)\n.bibliography {sources.bib}\n.read {code.txt}"
        val page = BookPage("main.qd", source)
        assertEquals(listOf("a.qd", "chapters/b.qd", "assets/x.png", "", "sources.bib", "code.txt"),
            page.links.map { it.path })
        for (link in page.links) assertEquals(link.path, source.substring(link.start, link.end))
    }

    @Test fun largeBooksDoNotRecurseThroughTheStack() {
        val count = 2100
        val graph = BookGraph.parse((0 until count).associate { "$it.qd" to ".include {${(it + 1) % count}.qd}" })
        assertEquals(count, graph.order("0.qd").size)
        assertEquals(1, graph.cycles("0.qd").size)
    }
}
