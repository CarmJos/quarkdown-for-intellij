package cc.carm.plugin.intellij.quarkdown.lang.completion

import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import cc.carm.plugin.intellij.quarkdown.book.BookReferences
import cc.carm.plugin.intellij.quarkdown.book.BookService
import cc.carm.plugin.intellij.quarkdown.lang.quarkdownSource
import cc.carm.plugin.intellij.quarkdown.ui.book.icon
import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionProvider
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.icons.AllIcons
import com.intellij.patterns.PlatformPatterns
import com.intellij.util.ProcessingContext

internal class BookCompletion : CompletionContributor() {
    init {
        extend(CompletionType.BASIC, PlatformPatterns.psiElement(), object : CompletionProvider<CompletionParameters>() {
            override fun addCompletions(parameters: CompletionParameters, context: ProcessingContext, result: CompletionResultSet) {
                val file = parameters.originalFile
                if (file.fileType !is QuarkdownFileType) return
                val doc = parameters.editor.document
                val field = BookReferences.fieldAt(doc.charsSequence, parameters.offset) ?: return
                if (field.function !in setOf("ref", "cite")) return
                val source = doc.quarkdownSource()
                if (source.intersects(field.start)) return
                val path = file.virtualFile?.path ?: return
                val snapshot = BookService.get(file.project).current
                val matches = result.withPrefixMatcher(field.prefix)
                if (field.function == "cite") {
                    for (entry in snapshot.entries(path).distinctBy { it.key }) {
                        if (entry.key in field.otherKeys) continue
                        matches.addElement(LookupElementBuilder.create(entry.key)
                            .withIcon(AllIcons.FileTypes.Text)
                            .withLookupStrings(listOf(entry.author, entry.year, entry.title) +
                                entry.description.split(' ', ',', '.').filter(String::isNotBlank))
                            .withTailText("  " + entry.description.take(88), true)
                            .withTypeText(entry.path.substringAfterLast('/'))
                            .withInsertHandler { ctx, _ ->
                                if (!field.closed && ctx.document.charsSequence.getOrNull(ctx.tailOffset) != '}') {
                                    ctx.document.insertString(ctx.tailOffset, "}")
                                }
                            })
                    }
                    return
                }
                val pages = BookReferences.pages(snapshot, path, source)
                val seen = mutableSetOf<String>()
                for (page in pages) for (item in page.outline) {
                    if (item.id.isBlank() || !seen.add(item.id)) continue
                    matches.addElement(LookupElementBuilder.create(item.id)
                        .withIcon(item.kind.icon)
                        .withLookupString(item.title)
                        .withTailText("  " + item.title.take(55), true)
                        .withTypeText(page.name)
                        .withInsertHandler { ctx, _ ->
                            if (!field.closed && ctx.document.charsSequence.getOrNull(ctx.tailOffset) != '}') {
                                ctx.document.insertString(ctx.tailOffset, "}")
                            }
                        })
                }
            }
        })
    }
}
