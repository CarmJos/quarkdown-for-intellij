package cc.carm.plugin.intellij.quarkdown.lang.list

import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import com.intellij.openapi.actionSystem.IdeActions
import cc.carm.plugin.intellij.quarkdown.QuarkdownEditorTestCase

class ListEditingTest : QuarkdownEditorTestCase() {
    private fun edit(input: String, key: String, expected: String) {
        myFixture.configureByText(QuarkdownFileType.INSTANCE, input)
        myFixture.performEditorAction(key)
        myFixture.checkResult(expected)
    }

    fun testEnterSplitsAndNumbersPeersOnly() = edit(
        "8. a<caret>b\n   1. nested\n9. c\n\n4. other", IdeActions.ACTION_EDITOR_ENTER,
        "8. a\n9. <caret>b\n   1. nested\n10. c\n\n4. other"
    )

    fun testEnterAfterTaskResetsState() = edit(
        "  + [x] done<caret>", IdeActions.ACTION_EDITOR_ENTER, "  + [x] done\n  + [ ] <caret>"
    )

    fun testExitEmptyItem() = edit("1. abc\n2. <caret>", IdeActions.ACTION_EDITOR_ENTER, "1. abc\n<caret>")

    fun testIndentNestedTree() = edit(
        "- abc\n- d<caret>ef\n  - child\n- ghi", IdeActions.ACTION_EDITOR_TAB,
        "- abc\n  - d<caret>ef\n    - child\n- ghi"
    )

    fun testShiftTabMovesChildToParent() = edit(
        "- abc\n  - x<caret>", IdeActions.ACTION_EDITOR_UNINDENT_SELECTION, "- abc\n- x<caret>"
    )

    fun testShiftTabMatchesOrderedParentIndent() = edit(
        "3. top\n   1. sub<caret>\n4. next", IdeActions.ACTION_EDITOR_UNINDENT_SELECTION,
        "3. top\n4. sub<caret>\n5. next"
    )

    fun testShiftTabFindsPreviousPeerAcrossNestedItems() = edit(
        "3. top\n   1. first\n      - nested\n   2. second<caret>\n4. next", IdeActions.ACTION_EDITOR_UNINDENT_SELECTION,
        "3. top\n   1. first\n      - nested\n4. second<caret>\n5. next"
    )

    fun testShiftTabDoesNotContinuePastDifferentMarker() = edit(
        "3. first\n- other\n  7. child<caret>", IdeActions.ACTION_EDITOR_UNINDENT_SELECTION,
        "3. first\n- other\n1. child<caret>"
    )

    fun testDeleteLineUpdatesPeers() = edit(
        "1. abc\n2. d<caret>ef\n3. ghi", IdeActions.ACTION_EDITOR_DELETE_LINE, "1. abc\n2. ghi"
    )

    fun testSkipsFencedExamples() = edit(
        "```md\n1. text<caret>\n```", IdeActions.ACTION_EDITOR_ENTER, "```md\n1. text\n<caret>\n```"
    )

    fun testPrefixGrammar() {
        assertEquals("\t010) ", ListItem.parse("\t009) item")?.nextPrefix())
        assertEquals("* ", ListItem.parse("* something")?.nextPrefix())
        assertEquals("- [ ] ", ListItem.parse("- [X] yes")?.nextPrefix())
        assertNull(ListItem.parse("* * *"))
        assertNull(ListItem.parse("- - -"))
        assertNull(ListItem.parse("2.75"))
    }
}
