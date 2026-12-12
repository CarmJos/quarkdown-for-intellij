package cc.carm.plugin.intellij.quarkdown.book

import cc.carm.plugin.intellij.quarkdown.QuarkdownEditorTestCase
import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType

class BookReferencesTest : QuarkdownEditorTestCase() {
    fun testReplaceOneKeyOrUnclosedReference() {
        val text = "See .cite {first, sec, third} now"
        val change = BookReferences.replacement(text, text.indexOf("sec") + 1, text.indexOf("sec") + 1, "second", "cite")
        assertEquals("See .cite {first, second, third} now", text.replaceRange(change.start, change.end, change.value))
        val incomplete = "See .ref {al"
        val r = BookReferences.replacement(incomplete, incomplete.length, incomplete.length, "alpha")
        assertEquals("See .ref {alpha}", incomplete.replaceRange(r.start, r.end, r.value))
        assertNull(BookReferences.fieldAt("prefix.ref {", 12))
    }

    fun testPickingInsideAnUnclosedFieldPreservesTheRestOfTheLine() {
        for (function in listOf("ref", "cite")) {
            for (tail in listOf(" for more.", " and .ref {next}", " for more, see below.", " here, then continue.", "\r\nAnother line")) {
                val prefix = "See .$function {al"
                val input = prefix + tail
                val edit = BookReferences.replacement(input, prefix.length, prefix.length, "alpha", function)
                assertEquals("See .$function {alpha}$tail", input.replaceRange(edit.start, edit.end, edit.value))
            }
        }
    }

    fun testPublicPictureBelongsToBookAndRegularPictureToChapter() {
        val main = "book/main.qd"
        val chapter = "book/chapters/child.qd"
        assertEquals("book/public/one two.png", BookPaths.asset(chapter, main, "@/one%20two.png"))
        assertEquals("book/chapters/one.png", BookPaths.asset(chapter, main, "one.png"))
        assertNull(BookPaths.asset(chapter, main, "https://example.org/photo.png"))
    }

    fun testExactTitleOrIdRanksAheadOfParentPreview() {
        val page = BookPage("chapter.qd", "## Main\n\n### Water traffic\n\n![Bridge](bridge.png) {#bridge}")
        for (query in listOf("Water traffic", "bridge")) {
            val best = page.outline.filter { BookReferences.matches(it, query) }.minBy { BookReferences.rank(it, query) }
            assertTrue(best.title == query || best.id == query)
        }
    }

    fun testNewLabelAndTablePlacement() {
        val page = BookPage("notes.qd", "# Hello\n\n| X |\n| - |\n| 1 |")
        val heading = page.headings.single()
        assertEquals("hello-2", BookReferences.propose(heading, setOf("hello")))
        assertEquals(" {#hello}", BookReferences.addLabel(page, heading, "hello")!!.value)
        val table = page.outline.last()
        assertEquals("\n{#items}", BookReferences.addLabel(page, table, "items")!!.value)
    }

    fun testRealCompletionUsesTitlesAndExistingLabels() {
        myFixture.configureByText(QuarkdownFileType.INSTANCE,
            "# Hello {#alpha}\n\n# Missing\n\n## World {#beta}\n\n```\n# Fake {#hidden}\n```\n\n.ref {<caret>}")
        val items = myFixture.completeBasic().orEmpty().map { it.lookupString }
        assertTrue(items.toString(), "alpha" in items && "beta" in items)
        assertFalse("hidden" in items || "missing" in items)
    }
}
