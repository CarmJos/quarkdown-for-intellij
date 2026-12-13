package cc.carm.plugin.intellij.quarkdown.action.table

import cc.carm.plugin.intellij.quarkdown.QuarkdownEditorTestCase
import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import cc.carm.plugin.intellij.quarkdown.action.EditorInsertion
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.editor.actionSystem.EditorActionManager
import com.intellij.openapi.util.Disposer
import java.nio.file.Files

class SpreadsheetImportTest : QuarkdownEditorTestCase() {
    fun testQuotedRowsFromDroppedFileAndCharsetDetection() {
        val file = Files.createTempFile("sheet", ".tsv").toFile()
        Disposer.register(testRootDisposable) { file.delete() }
        file.writeText("列名\t示例\r\n城市\t\"上\n海\"\r\n", Charsets.UTF_16)
        assertEquals(listOf("城市", "上\n海"), SpreadsheetImport.readSheet(file)?.second?.last())
        file.writeBytes(byteArrayOf(-61, 40))
        assertNull(SpreadsheetImport.readSheet(file))
    }

    fun testModalInsertionAndChangedSelection() {
        myFixture.configureByText(QuarkdownFileType.INSTANCE, "before<selection>selected</selection>after")
        val insertion = EditorInsertion(myFixture.editor)
        assertTrue(insertion.replace("Paste table", "| A |\n| - |", block = true))
        myFixture.checkResult("before\n\n| A |\n| - |\n\nafter")
        assertFalse(insertion.isCurrent)
        val changed = EditorInsertion(myFixture.editor)
        myFixture.editor.caretModel.moveToOffset(0)
        assertFalse(changed.isCurrent)
    }

    fun testImportBetweenTableCaptionAndProseKeepsBothBlocksSeparate() {
        val first = "| X |\n| - |\n| 1 |\n\"Sample\" {#table}"
        val following = "Notes below."
        for (table in listOf("| A |\n| - |\n| 2 |", ".tablebyrows {\n    - A\n}\n    - - 2")) {
            for (lines in 1..2) {
                val gap = "\n".repeat(lines)
                myFixture.configureByText(QuarkdownFileType.INSTANCE, "$first$gap<caret>$gap$following")
                assertTrue(EditorInsertion(myFixture.editor).replace("Import", table, block = true))
                myFixture.checkResult("$first\n\n$table<caret>\n\n$following")
            }
        }
    }

    fun testNoExtraSpaceAtDocumentEdgesOrInPlainText() {
        val table = "| A |\n| - |"
        for ((input, expected) in listOf(
            "<caret>" to table,
            "<caret>Next" to "$table\n\nNext",
            "Before\n<caret>" to "Before\n\n$table",
            "Before\n \n<caret>\n\t\nNext" to "Before\n \n$table\n\t\nNext",
        )) {
            myFixture.configureByText(QuarkdownFileType.INSTANCE, input)
            assertTrue(EditorInsertion(myFixture.editor).replace("Import", table, block = true))
            myFixture.checkResult(expected)
        }
        myFixture.configureByText(QuarkdownFileType.INSTANCE, "abc<caret>def")
        assertTrue(EditorInsertion(myFixture.editor).replace("Plain text", "1\t2\n3\t4"))
        myFixture.checkResult("abc1\t2\n3\t4def")
    }

    fun testPlainPasteAndFencedCodeUsePlatformHandler() {
        myFixture.configureByText(QuarkdownFileType.INSTANCE, "```\n<caret>sample\n```")
        assertFalse(SpreadsheetImport.paste(myFixture.editor, "a\tb\nc\td"))
        assertFalse(SpreadsheetImport.paste(myFixture.editor, "hello, there"))
        com.intellij.openapi.ide.CopyPasteManager.getInstance().setContents(java.awt.datatransfer.StringSelection("code"))
        myFixture.performEditorAction(IdeActions.ACTION_EDITOR_PASTE)
        myFixture.checkResult("```\ncodesample\n```")
    }

    fun testHandlerChainAndDialog() {
        assertNotNull(EditorActionManager.getInstance().getActionHandler(IdeActions.ACTION_EDITOR_PASTE))
        val dialog = SpreadsheetDialog(project, listOf(listOf("x", "a"), listOf("b", "2")))
        assertEquals(SheetOutput.MARKDOWN, dialog.output)
        assertTrue(dialog.hasHeader)
        assertTrue(dialog.alignNumbers)
        dialog.close(1)
    }
}
