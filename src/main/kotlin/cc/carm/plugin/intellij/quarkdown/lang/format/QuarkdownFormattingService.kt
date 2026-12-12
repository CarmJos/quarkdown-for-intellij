package cc.carm.plugin.intellij.quarkdown.lang.format

import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import cc.carm.plugin.intellij.quarkdown.lang.quarkdownSource
import cc.carm.plugin.intellij.quarkdown.settings.QuarkdownSettings
import com.intellij.formatting.FormattingContext
import com.intellij.formatting.service.AbstractDocumentFormattingService
import com.intellij.formatting.service.FormattingService.Feature
import com.intellij.openapi.editor.Document
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile

internal fun QuarkdownSettings.State.formatOptions() = FormatOptions(
    formatArguments, formatContinuations, formatTables, formatHeadings, formatBlankLines, formatLists, formatCjk,
)

internal class QuarkdownFormattingService : AbstractDocumentFormattingService() {
    override fun getFeatures() = setOf(Feature.FORMAT_FRAGMENTS)
    override fun canFormat(file: PsiFile) = file.fileType is QuarkdownFileType

    override fun formatDocument(
        document: Document,
        formattingRanges: List<TextRange>,
        formattingContext: FormattingContext,
        canChangeWhiteSpaceOnly: Boolean,
        quickFormat: Boolean,
    ) {
        val source = document.quarkdownSource()
        val options = QuarkdownSettings.getInstance(formattingContext.project).state.formatOptions()
        val edits = QuarkdownFormatter.plan(source, options) { start, end ->
            formattingRanges.any { it.startOffset <= start && it.endOffset >= end }
        }
        for (edit in edits) {
            val old = source.text.substring(edit.start, edit.end)
            if (canChangeWhiteSpaceOnly && old.filterNot(Char::isWhitespace) != edit.value.filterNot(Char::isWhitespace)) continue
            val prefix = old.commonPrefixWith(edit.value).length
            val suffix = old.drop(prefix).commonSuffixWith(edit.value.drop(prefix)).length
            document.replaceString(edit.start + prefix, edit.end - suffix, edit.value.substring(prefix, edit.value.length - suffix))
        }
    }
}
