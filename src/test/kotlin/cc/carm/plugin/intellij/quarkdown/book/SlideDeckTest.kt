package cc.carm.plugin.intellij.quarkdown.book

import org.junit.Assert.*
import org.junit.Test

class SlideDeckTest {
    private fun deck(text: String, children: Map<String, String> = emptyMap()): SlideDeck {
        val graph = BookGraph.parse(children + ("main.qd" to ".doctype {slides}\n$text"))
        return checkNotNull(SlideDeck.create(graph, "main.qd"))
    }

    @Test fun crossFileSlidesShareBreaksAndJumpToChild() {
        val slides = deck(".theme {darko} layout:{beamer}\n\n# Start\n\n<<<\n\n.include {route.qd}\n\n" +
            "## Schedule\n\n.pagebreak\n\n##! End\nQuestions?", mapOf("route.qd" to "## Route\n\nA\n\n### East\n"))
        assertEquals(listOf("Start", "Route", "Schedule", "End"), slides.slides.map { it.title })
        assertEquals(listOf("A", "East"), slides.slides[1].lines)
        assertEquals("route.qd", slides.slides[1].path)
        assertEquals(2, slides.at("route.qd", 9)?.number)
        assertEquals(4, slides.at("main.qd", 200)?.number)
        assertEquals(1, slides.at("main.qd", 0)?.number)
        assertEquals("darko", slides.palette.id)
        assertEquals("beamer", slides.layout)
    }

    @Test fun explicitBreaksDecorationsAndDepthOverride() {
        val slides = deck(".noautopagebreak\n# One\n\n## Second\n\n<<<<\n\nPlain slide\n\n" +
            ".autopagebreak maxdepth:{3}\n### Third\n\n#! Same slide\n\n#### Same too")
        assertEquals(listOf("One", "Plain slide", "Third"), slides.slides.map { it.title })
        assertEquals(listOf("Same slide", "Same too"), slides.slides.last().lines)
    }

    @Test fun skipSetupCodeAndLazyBreaks() {
        val slides = deck(".pagemargin {topcenter}\n    Header\n\n# Demo\n\nParagraph\n<<<\nNext line\n\n" +
            "```qd\n# Example\n\n<<<\n.pagebreak\n```\n\n<!--\n# Hidden\n-->\n\n## End")
        assertEquals(listOf("Demo", "End"), slides.slides.map { it.title })
    }

    @Test fun speakerNotesDoNotCreateSlidesOrLeakIntoThumbnails() {
        val slides = deck("# Cover\n\n.speakernote\n    Secret\n    # Hidden\n\n## Start")
        assertEquals(listOf("Cover", "Start"), slides.slides.map { it.title })
        assertTrue(slides.slides.first().lines.isEmpty())
    }

    @Test fun onlyStaticSlideDocuments() {
        assertNull(SlideDeck.create(BookGraph.parse(mapOf("file" to ".doctype {paged}\n# Chapter")), "file"))
        assertNull(SlideDeck.create(BookGraph.parse(mapOf("file" to "`.doctype {slides}`")), "file"))
        assertTrue(deck(".theme {beaver}\n\n").slides.isEmpty())
    }
}
