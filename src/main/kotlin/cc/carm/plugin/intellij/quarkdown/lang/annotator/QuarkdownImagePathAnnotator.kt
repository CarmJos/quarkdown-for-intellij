package cc.carm.plugin.intellij.quarkdown.lang.annotator

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle
import cc.carm.plugin.intellij.quarkdown.book.BookService
import cc.carm.plugin.intellij.quarkdown.book.DocumentLinks
import cc.carm.plugin.intellij.quarkdown.book.LinkKind
import cc.carm.plugin.intellij.quarkdown.lang.QuarkdownSource
import cc.carm.plugin.intellij.quarkdown.lang.reference.QuarkdownPathUtil
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile

/**
 * Annotates non-existent image paths in Quarkdown files.
 *
 * Scans the file text for image syntax `!(size)[alt](path)` and checks
 * whether the referenced file actually exists on disk. If the file is
 * not found, a WARNING annotation is created.
 *
 * Skips external URLs (http://, https://) and data URIs.
 */
class QuarkdownImagePathAnnotator : Annotator {

    override fun annotate(element: PsiElement, holder: AnnotationHolder) {
        if (element !is PsiFile) return
        val text = element.text
        if (text.isEmpty()) return

        val project = element.project
        val virtualFile = element.virtualFile ?: return

        val snapshot = BookService.get(project).current
        val page = snapshot.graph.pages[virtualFile.path]?.takeIf { it.text == text }
        val links = page?.links ?: DocumentLinks.parse(QuarkdownSource(text))
        for (link in links) {
            if (link.kind != LinkKind.IMAGE || link.isPublic && page == null) continue
            val path = link.path
            val pathStart = link.start
            val pathEnd = link.end

            val resolved = QuarkdownPathUtil.resolveToVirtualFile(project, virtualFile, path)
            if (resolved == null || !resolved.exists() || resolved.isDirectory) {
                holder.newAnnotation(
                    HighlightSeverity.WARNING,
                    QuarkdownBundle.message("quarkdown.annotator.image.not.found", path)
                ).range(TextRange(pathStart, pathEnd)).create()
            }
        }
    }
}
