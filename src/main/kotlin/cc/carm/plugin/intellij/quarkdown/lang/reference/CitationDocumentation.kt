package cc.carm.plugin.intellij.quarkdown.lang.reference

import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import cc.carm.plugin.intellij.quarkdown.book.BibEntry
import cc.carm.plugin.intellij.quarkdown.book.BookService
import cc.carm.plugin.intellij.quarkdown.ui.book.escapeMarkup
import com.intellij.model.Pointer
import com.intellij.platform.backend.documentation.DocumentationResult
import com.intellij.platform.backend.documentation.DocumentationTarget
import com.intellij.platform.backend.documentation.DocumentationTargetProvider
import com.intellij.platform.backend.presentation.TargetPresentation
import com.intellij.psi.PsiFile

internal class CitationDocumentationProvider : DocumentationTargetProvider {
    override fun documentationTargets(file: PsiFile, offset: Int): List<DocumentationTarget> {
        if (file.fileType !is QuarkdownFileType) return emptyList()
        val path = file.virtualFile?.path ?: return emptyList()
        val cite = QuarkdownReferenceAnchors.of(file).firstOrNull {
            it.referenceType == "cite" && offset in it.start..it.end
        } ?: return emptyList()
        return BookService.get(file.project).current.entries(path)
            .filter { it.key == cite.referenceText }.map { CitationDocumentation(it) }
    }
}

internal data class CitationDocumentation(private val entry: BibEntry) : DocumentationTarget {
    override fun createPointer() = Pointer.hardPointer(this)
    override fun computePresentation() = TargetPresentation.builder(entry.key).presentation()
    override fun computeDocumentationHint() = escapeMarkup(entry.description)
    override fun computeDocumentation() = DocumentationResult.documentation(html())

    internal fun html() = buildString {
        append("<div class='definition'><b>").append(escapeMarkup(entry.title.ifBlank { entry.key })).append("</b></div>")
        append("<div class='content'>")
        for (line in listOf(entry.author, listOf(entry.publication, entry.year).filter(String::isNotBlank)
            .joinToString(" · "), entry.doi.takeIf(String::isNotBlank)?.let { "DOI $it" }.orEmpty())) {
            if (line.isNotBlank()) append(escapeMarkup(line)).append("<br>")
        }
        append("<code>").append(escapeMarkup(entry.key)).append("</code> · ")
        append(escapeMarkup(entry.path.substringAfterLast('/'))).append("</div>")
    }
}
