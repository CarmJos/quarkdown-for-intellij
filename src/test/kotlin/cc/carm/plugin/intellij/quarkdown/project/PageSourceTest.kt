package cc.carm.plugin.intellij.quarkdown.project

import cc.carm.plugin.intellij.quarkdown.project.PageField.*
import org.junit.Assert.*
import org.junit.Test

class PageSourceTest {
    private fun update(text: String, vararg values: Pair<PageField, String>) = PageSource(text).changes(values.toMap())
        .fold(text) { original, change -> original.replaceRange(change.start, change.end, change.value) }

    @Test fun createAfterMetadataAndNeverTouchExamples() {
        val meta = "---\ntitle: Who\n---\n.docname {Who}\n"
        val rest = "\n# Overview\n\n```qd\n.theme {beaver}\n```\n<!-- .pageformat size:{A0} -->\n"
        val fields = arrayOf(TYPE to "paged", COLOR to "darko", LAYOUT to "minimal", SIZE to "A5", MARGIN to "1cm 2cm",
            HEADER to "Who", FOOTER to ".currentpage / .totalpages", CODE to "Courier New", POINTS to "12pt")
        val result = update(meta + rest, *fields)
        assertEquals(meta + ".doctype {paged}\n.theme {darko} layout:{minimal}\n.pageformat size:{A5} margin:{1cm 2cm}\n" +
            ".font code:{Courier New} size:{12pt}\n.pagemargin {topcenter}\n    Who\n.pagemargin {bottomcenter}\n" +
            "    .currentpage / .totalpages\n" + rest, result)
        assertTrue(PageSource(result).changes(fields.toMap()).isEmpty())
        assertEquals("Who", PageSource(result).title)
        assertEquals("Who", PageSource(result)[HEADER])
    }

    @Test fun existingGlobalRulesKeepScopesFormattingAndOtherArguments() {
        val text = ".doctype {paged}\n.theme   {paperwhite} layout: {latex}\n.pageformat {A4}  columns:{2}\n" +
            ".pageformat margin:{2cm} background:{cyan}\n.pageformat side:{left} margin:{3cm}\n" +
            ".pageformat pages:{2..5} margin:{1cm}\n.font {Arial}\n.font {Georgia} code:{Menlo}\n\n# Title\n"
        val source = PageSource(text)
        assertEquals("2cm", source[MARGIN])
        assertEquals("Georgia", source[MAIN])
        assertEquals(text.replace("{paperwhite}", "{beaver}").replace("A4", "A5")
            .replace("{2cm}", "{1cm 4cm}").replace("Georgia", "Times New Roman")
            .replace("code:{Menlo}", "code:{Menlo} size:{14pt}"),
            update(text, COLOR to "beaver", SIZE to "A5", MARGIN to "1cm 4cm", MAIN to "Times New Roman", POINTS to "14pt"))
    }

    @Test fun removingPositionalFieldsDoesNotShiftFollowingValues() {
        val text = ".font {Arial} {Georgia} {Menlo} size:{15pt}\n.theme {beaver} {beamer}\n.pageformat size:{A4}\n\n# Title"
        assertEquals(".font heading:{Georgia} code:{Menlo} size:{15pt}\n.theme layout:{beamer}\n\n# Title",
            update(text, MAIN to "", COLOR to "", SIZE to ""))
    }

    @Test fun bodyAndShorthandMarginContentRespectOtherPositionsAndLineEndings() {
        val text = ".pagemargin {topright}\r\n    .docname\r\n.pagemargin {topcenter}\r\n    River\r\n.footer {.currentpage}\r\n\r\n# Hi"
        assertEquals(".currentpage", PageSource(text)[FOOTER])
        val value = update(text, HEADER to "春江", FOOTER to "")
        assertEquals(text.replace("River", "春江").replace(".footer {.currentpage}\r\n", ""), value)
        assertEquals(".theme {beaver}\r\n$value", update(value, COLOR to "beaver"))
    }

    @Test fun customBodiesDynamicFieldsAndNestedCallsStayProtected() {
        val text = ".font {.family} heading:{Georgia}\n.theme {darko} \\\n  layout:{focus}\n" +
            ".pagemargin {topcenter}\n    First\n    Second\n\n.pageformat width:{20cm}\n" +
            ".call {something\n.doctype {slides}\n}\n"
        val source = PageSource(text)
        for (field in listOf(MAIN, COLOR, LAYOUT, HEADER, SIZE)) assertFalse(field.name, source.canEdit(field))
        assertTrue(source.canEdit(HEADING))
        assertEquals("", source[TYPE])
        assertEquals(text, update(text, MAIN to "Arial", COLOR to "paperwhite", HEADER to "", SIZE to "A4"))
    }

    @Test fun unclosedCallsDoNotThrowOrGetRewritten() {
        val broken = ".pageformat size:{A"
        assertEquals(broken, update(broken, SIZE to "A4"))
        assertFalse(PageSource(".theme {darko} layout:{").canEdit(LAYOUT))
    }

    @Test fun guardedInputs() {
        assertTrue(MARGIN.accepts("0 1cm 25.4mm 7%"))
        assertFalse(MARGIN.accepts("1cm 2cm 3cm 4cm 5cm"))
        assertFalse(MARGIN.accepts("1 inch"))
        assertFalse(POINTS.accepts("0pt"))
        assertTrue(FOOTER.accepts("Page .currentpage of .totalpages"))
        assertFalse(HEADER.accepts(".include {files}"))
        assertFalse(MAIN.accepts("Arial}\n.quit"))
        assertTrue(MAIN.accepts("fonts/inter.ttf"))
        assertTrue(MAIN.accepts("GoogleFonts:Roboto"))
    }

    @Test fun combineInsertAndDeleteAtSharedBoundary() {
        val text = ".docname {A}\n.theme {darko}\n\n# Title"
        val updated = update(text, COLOR to "", TYPE to "slides")
        assertEquals(".docname {A}\n.doctype {slides}\n\n# Title", updated)
        assertEquals(".docname {A}\n.doctype {paged}\n", update(".docname {A}", TYPE to "paged"))
    }
}
