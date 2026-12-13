package cc.carm.plugin.intellij.quarkdown.action.table

import cc.carm.plugin.intellij.quarkdown.QuarkdownEditorTestCase
import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import cc.carm.plugin.intellij.quarkdown.action.EditorInsertion
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.editor.actionSystem.EditorActionManager
import com.intellij.openapi.util.Disposer
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.nio.file.Files
import javax.swing.JTable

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
        assertEquals(SpreadsheetImport.Paste.TEXT, SpreadsheetImport.paste(myFixture.editor, "a\tb\nc\td"))
        assertEquals(SpreadsheetImport.Paste.OTHER, SpreadsheetImport.paste(myFixture.editor, "hello, there"))
        com.intellij.openapi.ide.CopyPasteManager.getInstance().setContents(java.awt.datatransfer.StringSelection("code"))
        myFixture.performEditorAction(IdeActions.ACTION_EDITOR_PASTE)
        myFixture.checkResult("```\ncodesample\n```")
    }

    fun testLiteralCellsWinOverBitmapWhenPastingCode() {
        val cells = "Name\tCount\nEast\t24"
        val contents = object : Transferable {
            override fun getTransferDataFlavors() = arrayOf(DataFlavor.stringFlavor, DataFlavor.imageFlavor)
            override fun isDataFlavorSupported(flavor: DataFlavor) = flavor in transferDataFlavors
            override fun getTransferData(flavor: DataFlavor): Any = when (flavor) {
                DataFlavor.stringFlavor -> cells
                DataFlavor.imageFlavor -> BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB)
                else -> throw UnsupportedFlavorException(flavor)
            }
        }
        myFixture.configureByText(QuarkdownFileType.INSTANCE, "```\n<caret>\n```")
        com.intellij.openapi.ide.CopyPasteManager.getInstance().setContents(contents)
        myFixture.performEditorAction(IdeActions.ACTION_EDITOR_PASTE)
        myFixture.checkResult("```\n$cells\n```")
    }

    fun testSpreadsheetDoesNotOpenInsideLiteralOrArgument() {
        for (input in listOf(
            "---\nkey: <caret>value\n---\n",
            "See `one <caret>two`.",
            "<!-- TODO <caret> -->",
            "$ x <caret>+ y $",
            ".ref {<caret>}",
            ".ref {ri<caret>ver}",
            "[Link](<caret>example.qd)",
            "![Photo](<caret>",
            "```csv\n<caret>",
            "<!-- draft <caret>",
            ".ref {<caret>",
            "[Web](https://example.com/<caret>)",
            "```csv\n<selection>name,value\n1,2</selection>\n```",
        )) {
            myFixture.configureByText(QuarkdownFileType.INSTANCE, input)
            assertTrue(input, SpreadsheetImport.prefersText(EditorInsertion(myFixture.editor)))
        }
    }

    fun testSpreadsheetOfferedInProseAndAfterClosedExamples() {
        for (input in listOf(
            "<caret>",
            "Plain text\n\n<caret>",
            "[Link](https://example.org)\n<caret>",
            "```\na,b\n```\n<caret>",
            ".ref {river}<caret>",
            "<!-- done -->\n<caret>",
        )) {
            myFixture.configureByText(QuarkdownFileType.INSTANCE, input)
            assertFalse(input, SpreadsheetImport.prefersText(EditorInsertion(myFixture.editor)))
        }
    }

    fun testViewportRoundingKeepsMatchingColumnsEqual() {
        // Vary both the spare pixels and the position of the short column, independent of font metrics.
        for (short in 0..2) {
            for (remainder in 0..2) {
                val table = JTable(1, 3)
                val columns = List(3) { table.columnModel.getColumn(it) }
                columns.forEach { it.preferredWidth = 140 }
                columns[short].preferredWidth = 24
                val available = columns.sumOf { it.preferredWidth } + 300 + remainder
                table.fillAvailableColumns(available)
                val longColumns = columns.filterIndexed { index, _ -> index != short }
                assertEquals(longColumns.first().width, longColumns.last().width)
                assertEquals(available, columns.sumOf { it.width })
                assertTrue(columns.all { it.width == it.preferredWidth })
            }
        }
    }

    fun testEqualColumnsLeaveIndivisiblePixelsUnusedAndKeepTheirSize() {
        val table = JTable(1, 3)
        val columns = List(3) { table.columnModel.getColumn(it) }
        columns.forEach { it.preferredWidth = 80 }
        for (available in listOf(302, 302, 260)) {
            table.fillAvailableColumns(available)
            assertEquals(listOf(100, 100, 100), columns.map { it.width })
            assertEquals(300, columns.sumOf { it.preferredWidth })
        }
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
