package cc.carm.plugin.intellij.quarkdown.book

import cc.carm.plugin.intellij.quarkdown.lang.reference.QuarkdownReferenceLabelResolver.Kind
import org.junit.Assert.*
import org.junit.Test

class BookContentTest {
    @Test fun outlineUsesOnlyRealElementsAndKeepsExplicitIdsSeparate() {
        val text = "# Hello_World\n\n# Hello.World\n\n##! 中文 {#intro}\n\n" +
            "!(50%)[Alt](fig.png \"A figure\") {#fig}\n\n| A | B |\n| - | - |\n| 1 | 2 |\n\"Costs\" {#tab}\n\n" +
            "```qd \"Code\" {#code}\n# Fake\n```\n\n$ x^2 $ {#eq}\n\n$$$ {#multi}\nE=mc^2\n$$$"
        val page = BookPage("book.qd", text)
        assertEquals(listOf("helloworld", "helloworld-2", "intro"), page.headings.map { it.anchor })
        assertEquals(listOf("intro", "fig", "tab", "code", "eq", "multi"), page.outline.map { it.id }.filter { it.isNotBlank() })
        assertEquals("A figure", page.outline.single { it.kind == Kind.FIGURE }.title)
        assertEquals("Costs", page.outline.single { it.kind == Kind.TABLE }.title)
        assertEquals("E=mc^2", page.outline.last().preview)
        assertEquals("_2-中文", BookOutline.fragment("2. 中文"))
    }

    @Test fun movesIncludeTheirChildrenAndPreserveFinalNewlineStyle() {
        val page = BookPage("doc.qd", "# Before\n\n## One\n\n### Item\n\nText\n\n## Two\n\n## Three")
        val (change, caret) = SectionEdits.move(page, page.headings[1], page.headings.last())!!
        val result = page.text.replaceRange(change.start, change.end, change.value)
        assertEquals("# Before\n\n## Two\n\n## Three\n\n## One\n\n### Item\n\nText", result)
        assertEquals(result.indexOf("## One"), caret)
        assertNull(SectionEdits.move(page, page.headings.first(), page.headings.last()))
    }

    @Test fun extractionAndInliningRoundTripRelativePathsAndIds() {
        val text = "# First {#id}\n\n![Path](assets/test.png \"Caption\") {#image}\n\n" +
            "[Doc](notes.qd#top)\n\n.include {extra.qd}\n\n`.include {example.qd}`\n\n[Web](https://example.net)\n\n# Last"
        val page = BookPage("project/main.qd", text)
        val target = "project/chapters/chapter.qd"
        val (edit, content) = SectionEdits.extract(page, page.headings.first(), target)!!
        assertTrue(content, "../assets/test.png" in content && "../notes.qd#top" in content && "../extra.qd" in content)
        assertTrue(content, "`.include {example.qd}`" in content && "{#id}" in content)
        val parent = BookPage(page.path, text.replaceRange(edit.start, edit.end, edit.value))
        assertEquals(".include {chapters/chapter.qd}\n\n# Last", parent.text)
        val reverse = SectionEdits.inline(parent, 5, BookPage(target, content))!!
        assertEquals(text, parent.text.replaceRange(reverse.start, reverse.end, reverse.value))
        assertNull(SectionEdits.standaloneInclude(BookPage("x.qd", ".include {test.qd} sandbox:{scope}"), 3))
    }

    @Test fun countsCjkCodePointsAndSkipsMetadataLinksAndCode() {
        val page = BookPage("doc.qd", ".docname {Title}\n\n# 标题 {#sec}\n\nIt's nice 你好.world\n\n" +
            "[Link](some-thing.qd) `x y` $ a + b $\n\n```\nsecret\n```\n")
        // It's, nice, world and Link are prose. The filename, label and code are excluded.
        assertEquals(WordStats(4, 4), page.stats)
        assertEquals(1, page.stats.minutes)
        assertEquals(WordStats(0, 1), WordStats.countProse("𠀋"))
    }
}
