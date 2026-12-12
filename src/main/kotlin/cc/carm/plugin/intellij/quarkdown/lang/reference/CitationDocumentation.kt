package cc.carm.plugin.intellij.quarkdown.lang.reference

import cc.carm.plugin.intellij.quarkdown.book.BibEntry
import cc.carm.plugin.intellij.quarkdown.book.BookService
import cc.carm.plugin.intellij.quarkdown.ui.book.escapeMarkup
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile

/** Keep the IDE's normal documentation provider intact. Only the key under the mouse gets this tooltip. */
internal class CitationAnnotator : Annotator {
    override fun annotate(element: PsiElement, holder: AnnotationHolder) {
        if (element !is PsiFile) return
        val path = element.virtualFile?.path ?: return
        val snapshot = BookService.get(element.project).current
        if (snapshot.bibliographies.isEmpty()) return
        val entries = snapshot.entries(path).groupBy { it.key }
        if (entries.isEmpty()) return
        for (anchor in QuarkdownReferenceAnchors.of(element)) {
            if (anchor.referenceType != "cite") continue
            val matches = entries[anchor.referenceText] ?: continue
            val html = matches.take(4).joinToString("<hr>", "<html>", "</html>") { CitationDocumentation(it).html() }
            holder.newSilentAnnotation(HighlightSeverity.INFORMATION)
                .range(TextRange(anchor.start, anchor.end)).tooltip(html).create()
        }
    }
}

internal class CitationDocumentation(private val entry: BibEntry) {
    internal fun html() = buildString {
        append("<div><b>").append(escapeMarkup(entry.title.ifBlank { entry.key })).append("</b></div>")
        append("<div>")
        for (line in listOf(entry.author, listOf(entry.publication, entry.year).filter(String::isNotBlank)
            .joinToString(" · "), entry.doi.takeIf(String::isNotBlank)?.let { "DOI $it" }.orEmpty())) {
            if (line.isNotBlank()) append(escapeMarkup(line)).append("<br>")
        }
        append("<code>").append(escapeMarkup(entry.key)).append("</code> · ")
        append(escapeMarkup(entry.path.substringAfterLast('/'))).append("</div>")
    }
}
