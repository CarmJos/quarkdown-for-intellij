package cc.carm.plugin.intellij.quarkdown.lang.intention

import cc.carm.plugin.intellij.quarkdown.QuarkdownEditorTestCase
import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import cc.carm.plugin.intellij.quarkdown.lang.QuarkdownSource
import cc.carm.plugin.intellij.quarkdown.lang.function.SelectionEdits
import com.intellij.codeInsight.template.TemplateManager
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.command.WriteCommandAction

class SelectionIntentionsTest : QuarkdownEditorTestCase() {
    fun testExtractSkipsMetadataCodeReferencesAndEmbeddedWords() {
        val header = "---\ntitle: Apple\n---\n"
        val tail = "\nAppleton `Apple` [Apple](Apple) .ref {Apple} {#Apple} <!-- Apple --> $ Apple $"
        val text = header + "Apple or Apple?" + tail
        val source = QuarkdownSource(text)
        val start = text.indexOf("Apple?")
        val edits = SelectionEdits.extract(source, start, start + 5, "fruit", true)
        val result = edits.fold(text) { value, edit -> value.replaceRange(edit.start, edit.end, edit.replacement) }
        assertEquals(header + ".var {fruit} {Apple}\n\n.fruit or .fruit?" + tail, result)
    }

    fun testExtractPrefersSelectionOverOverlappingMatches() {
        val source = QuarkdownSource("a a a a a a a")
        assertEquals(listOf(0, 6, 10), SelectionEdits.occurrences(source, 6, 9))
    }

    fun testVariableNameDoesNotShadowAnotherUse() {
        val source = QuarkdownSource("Apple\n.var {fruit} {pear}\n.uppercase {A}")
        for (bad in listOf("fruit", "FRUIT", "123", "a-b", "uppercase")) {
            assertEmpty(SelectionEdits.extract(source, 0, 5, bad, false))
        }
    }

    fun testSelectionExposesBothIntentions() {
        myFixture.configureByText(QuarkdownFileType.INSTANCE, "<selection>Test</selection> Test")
        assertTrue(ExtractVariableIntention().accepts(myFixture.editor))
        assertTrue(WrapFunctionIntention().accepts(myFixture.editor))
    }

    fun testLiveTemplateExpandsInQuarkdown() {
        myFixture.configureByText(QuarkdownFileType.INSTANCE, "qdref<caret>")
        WriteCommandAction.runWriteCommandAction(project) {
            TemplateManager.getInstance(project).startTemplate(myFixture.editor, '\t')
        }
        assertEquals(".ref {section}", myFixture.editor.document.text)
        assertEquals("section", myFixture.editor.selectionModel.selectedText)
        assertNotNull(TemplateManager.getInstance(project).getActiveTemplate(myFixture.editor))
    }

    fun testAuthoringTemplatesExpandToUsableQuarkdown() {
        val expansions = mapOf(
            "qdvar" to ".var {myValue} {Text}\n\n.myValue",
            "qdsection" to "# Title {#section}\n\n",
            "qdrow" to ".row gap:{1cm}\n    Left\n\n    Right",
            "qdcolumn" to ".column gap:{1cm}\n    Top\n\n    Bottom",
            "qdcolumns" to ".pageformat columns:{2}\n\n",
            "qdimage" to "![Description](assets/figure.png \"Figure\") {#figure}",
            "qdtable" to "| Name | Value |\n| :--- | ---: |\n| A | 1 |",
            "qdrows" to ".tablebyrows {\n    - Name\n    - Value\n}\n    - - A\n      - 1",
            "qdeq" to "$ E = mc^2 $",
            "qdinclude" to ".include {chapters/chapter.qd}",
            "qdcall" to ".uppercase {Text}",
        )
        val templates = TemplateManager.getInstance(project)
        for ((name, expected) in expansions) {
            myFixture.configureByText(QuarkdownFileType.INSTANCE, "$name<caret>")
            WriteCommandAction.runWriteCommandAction(project) {
                templates.startTemplate(myFixture.editor, '\t')
            }
            assertEquals(name, expected, myFixture.editor.document.text)
            assertTrue(name, myFixture.editor.selectionModel.hasSelection())
            myFixture.performEditorAction(IdeActions.ACTION_EDITOR_ESCAPE)
        }
    }

    fun testTemplateIsDisabledInFencedCode() {
        myFixture.configureByText(QuarkdownFileType.INSTANCE, "```\nqdref<caret>\n```")
        WriteCommandAction.runWriteCommandAction(project) {
            TemplateManager.getInstance(project).startTemplate(myFixture.editor, '\t')
        }
        assertNull(TemplateManager.getInstance(project).getActiveTemplate(myFixture.editor))
        assertTrue("qdref" in myFixture.editor.document.text)
    }
}
