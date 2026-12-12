package cc.carm.plugin.intellij.quarkdown.lang.table

import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import cc.carm.plugin.intellij.quarkdown.settings.QuarkdownSettings
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.EditorKind
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.LightVirtualFile
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.awt.Point

class QuarkdownTableEditorProviderTest : BasePlatformTestCase() {

    private val provider get() = project.service<QuarkdownTableEditorProvider>()
    private lateinit var editor: Editor
    private val rows get() = editor.inlayModel.getInlineElementsInRange(
        0, editor.document.textLength, QuarkdownVerticalBarPresentation::class.java
    )
    private val columns get() = editor.inlayModel.getBlockElementsInRange(
        0, editor.document.textLength, QuarkdownHorizontalBarPresentation::class.java
    )

    private fun configureTable(text: String = "| H1 | H2 |\n| - | -: |\n| A | B |") {
        // A standalone editor exercises the inlay model without starting an external language server.
        val file = LightVirtualFile("table.qd", QuarkdownFileType.INSTANCE, text)
        val document = checkNotNull(FileDocumentManager.getInstance().getDocument(file))
        val factory = EditorFactory.getInstance()
        editor = factory.createEditor(document, project, EditorKind.MAIN_EDITOR)
        Disposer.register(testRootDisposable) { factory.releaseEditor(editor) }
        provider.refreshSettings()
        PlatformTestUtil.waitWithEventsDispatching("table handles", { rows.size == 3 && columns.size == 1 }, 5)
    }

    fun `test handles track edits without duplicating or applying stale actions`() {
        configureTable()
        val oldRow = rows.last()
        assertTrue(oldRow.renderer.hover(Point()))
        assertFalse(oldRow.renderer.hover(Point()))
        assertTrue(oldRow.renderer.hover(null))

        WriteCommandAction.runWriteCommandAction(project) { editor.document.insertString(0, "intro\n") }
        oldRow.renderer.click(Point(), doubleClick = true)
        assertFalse(editor.selectionModel.hasSelection())
        PlatformTestUtil.waitWithEventsDispatching("relocated table", {
            !oldRow.isValid && columns.singleOrNull()?.offset == 6 && rows.size == 3
        }, 5)
        assertEquals(listOf(6, 18, 29), rows.map { it.offset })
        rows.last().renderer.click(Point(), doubleClick = true)
        assertEquals("| A | B |", editor.selectionModel.selectedText)

        WriteCommandAction.runWriteCommandAction(project) { editor.document.setText("ordinary text") }
        PlatformTestUtil.waitWithEventsDispatching("removed table", { columns.isEmpty() && rows.isEmpty() }, 5)
    }

    fun `test double click selects edge columns with optional outer pipes`() {
        configureTable("Left | Right\n- | -\n  | A | B |")
        val bar = columns.single()
        bar.renderer.click(Point(bar.widthInPixels / 4, 2), doubleClick = true)
        PlatformTestUtil.waitWithEventsDispatching("first column", { editor.caretModel.caretCount == 3 }, 5)
        assertEquals(listOf("Left |", "- |", "| A |"), editor.caretModel.allCarets.map { it.selectedText })
        bar.renderer.click(Point(bar.widthInPixels * 3 / 4, 2), doubleClick = true)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        assertEquals(listOf("| Right", "| -", "| B |"), editor.caretModel.allCarets.map { it.selectedText })
    }

    fun `test disabling handles cancels queued column selection`() {
        configureTable()
        val bar = columns.single()
        val settings = QuarkdownSettings.getInstance(project).state
        try {
            bar.renderer.click(Point(bar.widthInPixels / 4, 2), doubleClick = true)
            settings.showTableHandles = false
            provider.refreshSettings()
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            assertEquals(1, editor.caretModel.caretCount)
            assertFalse(editor.selectionModel.hasSelection())
        } finally {
            settings.showTableHandles = true
            provider.refreshSettings()
        }
    }

    fun `test column double click and table setting`() {
        configureTable()
        val bar = columns.single()
        val point = Point(bar.widthInPixels / 4, 2)
        assertTrue(bar.renderer.hover(point))
        bar.renderer.click(point, doubleClick = true)
        PlatformTestUtil.waitWithEventsDispatching("column selection", { editor.caretModel.caretCount == 3 }, 5)
        assertEquals(listOf("| H1 |", "| - |", "| A |"), editor.caretModel.allCarets.map { it.selectedText })

        val settings = QuarkdownSettings.getInstance(project).state
        try {
            settings.showTableHandles = false
            provider.refreshSettings()
            assertEmpty(rows)
            assertEmpty(columns)
        } finally {
            settings.showTableHandles = true
            provider.refreshSettings()
        }
        PlatformTestUtil.waitWithEventsDispatching("restored handles", { columns.size == 1 && rows.size == 3 }, 5)
    }
}
