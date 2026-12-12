package cc.carm.plugin.intellij.quarkdown.book

import cc.carm.plugin.intellij.quarkdown.QuarkdownEditorTestCase
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.vfs.VirtualFile

class StoredSourceTest : QuarkdownEditorTestCase() {
    private fun file(name: String, text: String): VirtualFile {
        val target = myFixture.tempDirFixture.createFile(name)
        WriteCommandAction.runWriteCommandAction(project) { target.setBinaryContent(text.toByteArray()) }
        return target
    }

    fun testClosedChapterHasTheSameAnchorsAsTheEditor() {
        val raw = "# Outline\r\n\r\n## First\n\n### Canal {#canal}\r\n"
        val chapter = file("chapter.qd", raw)
        val page = BookPage(chapter.path, storedSource(chapter))
        val editorText = FileDocumentManager.getInstance().getDocument(chapter)!!.text
        assertEquals(editorText, page.text)
        assertEquals(editorText.indexOf("### Canal"), page.headings.last().start)
        assertEquals(raw, chapter.contentsToByteArray().toString(Charsets.UTF_8))
    }

    fun testClosedBibliographyKeysHaveEditorOffsets() {
        val bib = file("references.bib", "@misc{one, title={A}}\r\n\r\n@misc{two, title={B}}\r\n")
        val entry = Bibliography.parse(bib.path, storedSource(bib)).last()
        val editorText = FileDocumentManager.getInstance().getDocument(bib)!!.text
        assertEquals(editorText.indexOf("two"), entry.offset)
    }
}
