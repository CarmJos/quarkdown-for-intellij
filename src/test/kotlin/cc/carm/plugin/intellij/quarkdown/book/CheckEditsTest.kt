package cc.carm.plugin.intellij.quarkdown.book

import org.junit.Assert.*
import org.junit.Test

class CheckEditsTest {
    private fun change(text: String, check: Check, value: String, at: Int = 0, key: String = ""): String? {
        val page = BookPage("main.qd", text)
        val fix = CheckEdits.text(page, Finding(check, page.path, at, key), value) ?: return null
        return text.replaceRange(fix.start, fix.end, fix.value)
    }

    @Test fun onlyTheIntendedTokenChanges() {
        assertEquals("##! New {#a}", change("##! {#a}", Check.EMPTY_HEADING, "New"))
        assertEquals("## Title {#new}", change("## Title {#old}", Check.DUPLICATE_ID, "new", 11, "old"))
        assertEquals("!(80%)[A bridge](b.png) {#x}",
            change("!(80%)[](b.png) {#x}", Check.IMAGE_DESCRIPTION, "A bridge"))
        assertEquals("![Alt](b.png \"Caption\") {#x}",
            change("![Alt](b.png) {#x}", Check.IMAGE_CAPTION, "Caption"))
        assertEquals(".image {b.png} label:{Alt} width:{20px} title:{夜游}",
            change(".image {b.png} label:{Alt} width:{20px}", Check.IMAGE_CAPTION, "夜游"))
        assertEquals(".image {b.png} label:{New} ref:{x}",
            change(".image {b.png} label:{} ref:{x}", Check.IMAGE_DESCRIPTION, "New"))
        assertNull(change("![Alt](b.png)", Check.IMAGE_CAPTION, "quote\""))
        assertNull(change("![](b.png)", Check.IMAGE_DESCRIPTION, "bracket]"))
        assertNull(change("##", Check.EMPTY_HEADING, "\t"))
    }
}
