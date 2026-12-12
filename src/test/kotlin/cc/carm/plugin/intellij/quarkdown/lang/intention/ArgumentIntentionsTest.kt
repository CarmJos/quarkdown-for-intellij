package cc.carm.plugin.intellij.quarkdown.lang.intention

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.QuarkdownEditorTestCase
import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import cc.carm.plugin.intellij.quarkdown.lang.QuarkdownSource
import cc.carm.plugin.intellij.quarkdown.lang.function.ArgumentChange
import cc.carm.plugin.intellij.quarkdown.lang.function.CallEdits
import cc.carm.plugin.intellij.quarkdown.lang.lsp.QuarkdownFunctionSignature
import cc.carm.plugin.intellij.quarkdown.lang.lsp.QuarkdownLspFunctionSignatureCache

class ArgumentIntentionsTest : QuarkdownEditorTestCase() {
    private fun configure(text: String) {
        myFixture.configureByText(QuarkdownFileType.INSTANCE, text)
        QuarkdownLspFunctionSignatureCache.getInstance(project).seedSignature("multiply", listOf("a", "by"))
    }

    private fun applyChange(key: String, expected: String) {
        myFixture.launchAction(myFixture.findSingleIntention(message(key)))
        myFixture.checkResult(expected)
    }

    fun testNamedAtCaretAndBack() {
        configure("Example .multiply {6} {<caret>3}.")
        applyChange("qd.call.name", "Example .multiply {6} by:{<caret>3}.")
        applyChange("qd.call.positional", "Example .multiply {6} {<caret>3}.")
    }

    fun testChainSkipsImplicitArgument() {
        configure(".sum {1} {2}::multiply {<caret>4}")
        applyChange("qd.call.name", ".sum {1} {2}::multiply by:{<caret>4}")
    }

    fun testExpandAndCollapsePreserveValuesAndFollowingLine() {
        configure("  .mul<caret>tiply { .sum {1} {2} } by:{4}\nNext")
        applyChange("qd.call.expand", "  .mul<caret>tiply \\\n      { .sum {1} {2} } \\\n      by:{4}\nNext")
        applyChange("qd.call.collapse", "  .mul<caret>tiply { .sum {1} {2} } by:{4}\nNext")
    }

    fun testAmbiguousCallsAreNotRewritten() {
        for (text in listOf(".multiply by:{4}", ".multiply by:{4} a:{3}", ".multiply by:{4} by:{4}")) {
            configure("<caret>$text")
            assertFalse(PositionalArgumentsIntention().isAvailable(project, myFixture.editor, myFixture.file))
        }
    }

    fun testLiteralTextAndIncompleteArgumentsAreIgnored() {
        for (text in listOf("`.multiply {3} {4}`", "```qd\n.multiply {3} {4}", "<!-- .multiply {3} {4} -->",
            "$ .multiply {3} {4} $", "\\.multiply {3} {4}", ".multiply {3} {4", ".multiply {3}\n{4}",
            "---\ntitle: .multiply {3} {4}\n---\nText", "````\n```\n.multiply {3} {4}\n````")) {
            assertNull(text, CallEdits.callAt(QuarkdownSource(text), text.indexOf("multiply")))
        }
    }

    fun testRequiredParametersUseHoverTypesAndPreserveBody() {
        val sig = QuarkdownFunctionSignature("foo", ".foo a:{String} opt:{String? = null} b:{Int} body:{Any} -> Any",
            listOf("a", "opt", "b", "body"))
        val source = QuarkdownSource(".foo {A}\n    Text")
        val edit = CallEdits.plan(source.text, source.calls.single(), 1, ArgumentChange.ADD_REQUIRED, sig)!!
        assertEquals(".foo {A} b:{}\n    Text", source.text.replaceRange(edit.start, edit.end, edit.replacement))
        assertEquals(".foo {A} b:{".length, edit.caret)
    }
}
