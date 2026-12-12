package cc.carm.plugin.intellij.quarkdown.ui.math

import cc.carm.plugin.intellij.quarkdown.QuarkdownEditorTestCase
import cc.carm.plugin.intellij.quarkdown.settings.QuarkdownSettings
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.testFramework.PlatformTestUtil
import java.awt.datatransfer.DataFlavor

class FormulaActionsTest : QuarkdownEditorTestCase() {
    fun testCopyTeXDoesNotRequireBrowserOrIncludeTheLabel() {
        val input = "$$$ {#speed}\n\\frac{d}{<caret>t}\n$$$\n"
        myFixture.configureByText("copy.qd", input)
        myFixture.performEditorAction("Quarkdown.CopyTeX")
        PlatformTestUtil.waitWithEventsDispatching("copy TeX", {
            CopyPasteManager.getInstance().getContents<String>(DataFlavor.stringFlavor) == "\\frac{d}{t}"
        }, 5)
        myFixture.checkResult(input)
    }

    fun testTurningPreviewsOffLeavesOtherFoldsIntact() {
        myFixture.configureByText("fold.qd", "Intro\n\n$ z^2 $\n\nOther paragraph\n")
        val editor = myFixture.editor
        val model = editor.foldingModel
        val state = QuarkdownSettings.getInstance(project).state
        val original = state.inlineMath
        val text = editor.document.text
        val start = text.indexOf("Other")
        try {
            state.inlineMath = true
            model.runBatchFoldingOperation {
                model.addFoldRegion(start, start + 5, "…")!!.isExpanded = false
            }
            myFixture.performEditorAction("Quarkdown.InlineMath")
            assertFalse(state.inlineMath)
            assertTrue(model.isOffsetCollapsed(start + 1))
            myFixture.checkResult(text)
        } finally {
            state.inlineMath = original
        }
    }
}
