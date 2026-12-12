package cc.carm.plugin.intellij.quarkdown.book

import cc.carm.plugin.intellij.quarkdown.QuarkdownEditorTestCase
import cc.carm.plugin.intellij.quarkdown.lang.reference.CitationDocumentation
import cc.carm.plugin.intellij.quarkdown.lang.reference.CitationTarget
import cc.carm.plugin.intellij.quarkdown.lang.reference.QuarkdownReferenceParser

class BibliographyTest : QuarkdownEditorTestCase() {
    fun testBibTeXMetadataAndExactOffsets() {
        val text = """
            % @book{ignore, author={Hidden}}
            @comment{ @misc{inner, title={Nested}} }
            @string{journal = "A & " # "B"}
            @article{mori,
              title={A {Kotlin} <img> guide, part 1},
              author = "Lin, Wei and Yuki Mori", date = {2024-02-01},
              journal = journal, doi={10.1010/abs}
            }
            @Book(second, editor={沈明}, year=2025, title="灯光与夜行者")
            @book{second, author={Duplicate}}
            @article{unfinished,
            @article{after, title={Last}}
        """.trimIndent()
        val entries = Bibliography.parse("citations.bib", text)
        assertEquals(listOf("mori", "second", "second", "after"), entries.map { it.key })
        assertTrue(entries.all { text.startsWith(it.key, it.offset) })
        val first = entries.first()
        assertEquals("A Kotlin <img> guide, part 1", first.title)
        assertEquals("A & B", first.publication)
        assertEquals("2024", first.year)
        assertTrue(first.matches("mORI 2024 10.1010"))
        assertTrue(entries[1].matches("沈 2025 行者"))
        assertFalse(entries[1].matches("Kotlin"))
        val html = CitationDocumentation(first).html()
        assertFalse(html.contains("<img>"))
        assertTrue(html.contains("&lt;img&gt;") && html.contains("A &amp; B"))
    }

    fun testIndividualCitationsAndPathsExcludeExamples() {
        val text = "See .cite {a, b:2, x-y}.\n.cite key:{alone}\n.bibliography {papers/lib.bib}\n" +
            "`.cite {ignore}`\n```\n.cite {code}\n```\n.cite {.dynamic}\n.cite {unfinished"
        val refs = QuarkdownReferenceParser.computeAnchors(text)
        assertEquals(listOf("a", "b:2", "x-y", "alone"), refs.filter { it.referenceType == "cite" }.map { it.referenceText })
        assertTrue(refs.all { text.substring(it.start, it.end) == it.referenceText })
        assertEquals("papers/lib.bib", refs.single { it.referenceType == "bibliography" }.referenceText)
        val field = BookReferences.fieldAt(text, text.indexOf("b:2") + 1)!!
        assertEquals(setOf("a", "x-y"), field.otherKeys)
        assertEquals("b", field.prefix)
    }

    fun testStaleKeyCannotNavigateAfterEdit() {
        val bib = "@misc{entry, title={Hi}}"
        val file = myFixture.addFileToProject("src/b.bib", bib)
        val target = CitationTarget(file, Bibliography.parse(file.virtualFile.path, bib).single())
        assertEquals(bib.indexOf("entry"), target.textOffset)
        assertTrue(target.isValid)
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        myFixture.editor.caretModel.moveToOffset(0)
        myFixture.type("!")
        assertFalse(target.isValid)
    }

    fun testPathCompletionFiltersOutUnrelatedFiles() {
        myFixture.addFileToProject("library/papers.bib", "")
        myFixture.addFileToProject("library/notes.csl.json", "")
        myFixture.addFileToProject("library/other.qd", "")
        val file = myFixture.addFileToProject("library/manuscript.qd", ".bibliography path:{}")
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        myFixture.editor.caretModel.moveToOffset(file.text.indexOf('}'))
        val keys = myFixture.completeBasic().orEmpty().map { it.lookupString }
        assertTrue(keys.toString(), keys.any { "papers.bib" in it } && keys.any { "notes.csl.json" in it })
        assertFalse(keys.toString(), keys.any { "other.qd" in it })
    }
}
