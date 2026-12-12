package cc.carm.plugin.intellij.quarkdown.lang.format

import cc.carm.plugin.intellij.quarkdown.QuarkdownEditorTestCase
import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import cc.carm.plugin.intellij.quarkdown.lang.QuarkdownSource
import cc.carm.plugin.intellij.quarkdown.settings.QuarkdownFormattingConfigurable
import cc.carm.plugin.intellij.quarkdown.settings.QuarkdownSettings
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.codeStyle.CodeStyleManager

class QuarkdownFormatterTest : QuarkdownEditorTestCase() {
    fun testIdempotentWithMixedContent() {
        val source = "Intro\n# Title {#sec}\n中文ABC  \n\n\n.sum   { a   b }    {2}\n" +
            ".subtract  \\\n {3} \\\n      {2}\n\n- A\n\t- B\n\n|A|B|\n|:-|-:|\n|123|4|"
        val options = FormatOptions(cjk = true)
        val result = QuarkdownFormatter.format(source, options)
        assertTrue(result, result.startsWith("Intro\n\n# Title {#sec}\n\n中文 ABC  \n\n.sum { a   b } {2}"))
        assertTrue(result, ".subtract \\\n    {3} \\\n    {2}" in result)
        assertTrue(result, "- A\n    - B" in result)
        assertTrue(result, "| 123 " in result && "| :--- | ---: |" in result)
        assertEquals(result, QuarkdownFormatter.format(result, options))
    }

    fun testLiteralAndDisabledRegionsStayByteIdentical() {
        val text = "---\ntitle: 文ABC\n---\n" +
            "```qd\n# A\n.multiply    {2} {3}\n\n\n```\n" +
            "<!-- @formatter:off -->\n.multiply    {2} {3}\n<!-- @formatter:on -->\n" +
            "`.multiply    {2} {3}`\n$ \\text{文ABC} $\n" +
            "[文ABC](foo)\n.foo {文ABC\n\n\ncontinued}\n\n" +
            "| a | b |\n| :- | -: |\nThis is prose | really."
        assertEquals(text, QuarkdownFormatter.format(text, FormatOptions(cjk = true)))
    }

    fun testPartialTableAndSelectionBoundaries() {
        val text = "Title\n# A\n.multiply   {1}  {2}\n|H|\n|-|\n|A|"
        val changes = QuarkdownFormatter.plan(QuarkdownSource(text), FormatOptions()) { start, end ->
            start >= text.indexOf('.') && end < text.lastIndex
        }
        assertEquals(2, changes.size)
        assertTrue(changes.all { it.start in text.indexOf('.') until text.indexOf('|') })
    }

    fun testNativeFormatterAndProjectSetting() {
        val text = "Hello中文\n\n.multiply    {6}   by:{3}"
        myFixture.configureByText(QuarkdownFileType.INSTANCE, text)
        fun reformat() = WriteCommandAction.runWriteCommandAction(project) {
            CodeStyleManager.getInstance(project).reformatText(myFixture.file, 0, myFixture.editor.document.textLength)
        }
        reformat()
        myFixture.checkResult("Hello中文\n\n.multiply {6} by:{3}")
        val state = QuarkdownSettings.getInstance(project).state
        state.formatCjk = true
        try {
            reformat()
            myFixture.checkResult("Hello 中文\n\n.multiply {6} by:{3}")
        } finally {
            state.formatCjk = false
        }
    }

    fun testSettingsPreviewFreshAndUnmodified() {
        val configurable = QuarkdownFormattingConfigurable(project)
        try {
            configurable.createComponent()
            configurable.reset()
            assertFalse(configurable.isModified)
        } finally {
            configurable.disposeUIResources()
        }
    }
}
