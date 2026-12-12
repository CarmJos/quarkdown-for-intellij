package cc.carm.plugin.intellij.quarkdown.ui.focus

import cc.carm.plugin.intellij.quarkdown.QuarkdownEditorTestCase
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.markup.HighlighterLayer
import com.intellij.testFramework.PlatformTestUtil

class WritingFocusTest : QuarkdownEditorTestCase() {
    fun testFocusMatchesParagraphHeadingsListsAndBlankLines() {
        myFixture.configureByText("focus.qd", "# A\nSome\nmore.\n\n1. One\n2. Two\n##! New\nAnother\nEnd\n")
        val doc = myFixture.editor.document
        val expected = listOf(0..0, 1..2, 1..2, 3..3, 4..4, 5..5, 6..6, 7..8, 7..8, 9..9)
        for ((i, range) in expected.withIndex()) assertEquals(range, FocusParagraph.lines(doc, i))
    }

    fun testSelectionAndExitRestoreEditor() {
        val content = "Earlier.\n\nCurrent.\n\nLater."
        myFixture.configureByText("focus.qd", content)
        val editor = myFixture.editor
        val settings = editor.settings
        val focus = project.service<WritingFocus>()
        settings.isLineNumbersShown = false
        settings.isRightMarginShown = true
        editor.caretModel.moveToOffset(content.indexOf("Current"))
        fun count() = editor.markupModel.allHighlighters.count { it.layer == HighlighterLayer.ADDITIONAL_SYNTAX + 1 }
        val before = count()
        focus.toggle(editor)
        try {
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            assertTrue(editor.writingFocus)
            assertFalse(settings.isRightMarginShown)
            assertEquals(before + 2, count())
            editor.selectionModel.setSelection(0, content.length)
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            assertEquals(before, count())
        } finally {
            focus.toggle(editor)
        }
        assertFalse(editor.writingFocus)
        assertEquals(before, count())
        assertFalse(settings.isLineNumbersShown)
        assertTrue(settings.isRightMarginShown)
        assertEquals(content, editor.document.text)
    }
}
