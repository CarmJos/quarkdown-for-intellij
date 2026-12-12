package cc.carm.plugin.intellij.quarkdown.lang.reference

import cc.carm.plugin.intellij.quarkdown.book.BibEntry
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile
import com.intellij.psi.impl.FakePsiElement

/** An exact navigation target even when the IDE opens the .bib file as a single plain-text leaf. */
internal class CitationTarget(private val file: PsiFile, val entry: BibEntry) : FakePsiElement() {
    override fun getParent() = file
    override fun getContainingFile() = file
    override fun getLanguage() = file.language
    override fun getName() = entry.key
    override fun getText() = entry.key
    override fun getTextLength() = entry.key.length
    override fun getTextOffset() = entry.offset
    override fun getTextRange() = TextRange.from(entry.offset, entry.key.length)
    override fun getNavigationElement() = this
    override fun isValid(): Boolean {
        if (!file.isValid) return false
        val text = FileDocumentManager.getInstance().getCachedDocument(file.virtualFile)?.charsSequence
            ?: file.viewProvider.contents
        return textRange.endOffset <= text.length && text.subSequence(entry.offset, textRange.endOffset).toString() == entry.key
    }
    override fun canNavigate() = isValid
    override fun canNavigateToSource() = canNavigate()
    override fun navigate(requestFocus: Boolean) {
        if (isValid) OpenFileDescriptor(file.project, file.virtualFile, entry.offset).navigate(requestFocus)
    }
}
