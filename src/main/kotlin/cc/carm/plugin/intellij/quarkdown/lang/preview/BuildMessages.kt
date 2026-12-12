package cc.carm.plugin.intellij.quarkdown.lang.preview

import cc.carm.plugin.intellij.quarkdown.book.BookGraph
import cc.carm.plugin.intellij.quarkdown.book.BookPaths
import cc.carm.plugin.intellij.quarkdown.book.BookService
import com.intellij.execution.filters.Filter
import com.intellij.execution.filters.HyperlinkInfo
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem

internal data class BuildLink(val start: Int, val end: Int, val file: String, val line: Int, val column: Int)

/** Match only the current build's sources. A filename or a call shared by chapters is ambiguous. */
internal class BuildMessages(private val main: String, graph: BookGraph) {
    private val pages = graph.order(main, subdocuments = true)
    private val paths = (pages.map { it.path } + main).distinct()
    private val files = paths.flatMap { path ->
        listOf(path, BookPaths.relative(main, path), path.substringAfterLast('/')).distinct().map { it to path }
    }.sortedByDescending { it.first.length }

    fun locate(line: String): BuildLink? {
        if (line.isBlank() || line.length > 32_768 || line.trimStart().startsWith("at ")) return null
        val clean = line.replace('\\', '/')
        for (pos in location.findAll(clean)) {
            val end = pos.range.first + 3
            val prefix = clean.substring(0, end)
            val matches = files.filter { (name, _) ->
                prefix.endsWith(name, true) && (prefix.length == name.length ||
                    prefix[prefix.length - name.length - 1] in " \t[:('\"")
            }
            val size = matches.firstOrNull()?.first?.length ?: continue
            val target = matches.takeWhile { it.first.length == size }.map { it.second }.distinct().singleOrNull() ?: continue
            val row = pos.groupValues[1].toIntOrNull()?.takeIf { it > 0 } ?: continue
            val column = pos.groupValues[2].toIntOrNull()?.takeIf { it > 0 } ?: 1
            return BuildLink(end - size, pos.range.last + 1, target, row - 1, column - 1)
        }
        val missingPath = missing.find(clean)?.groups?.get(1)
        if (missingPath != null) {
            val path = missingPath.value.trimEnd().trim('"', '\'')
            val found = pages.flatMap { page ->
                page.links.filter { link ->
                    link.path == path || link.assetPath(page.path, main)?.equals(path, true) == true
                }.map { page to it.start }
            }.singleOrNull()
            if (found != null) return atOffset(missingPath.range, found.first.path, found.first.text, found.second)
        }
        // Quarkdown 2.8 often emits only a function name, also in a strict-mode exception.
        val name = function.find(clean)?.groups?.get(1) ?: return null
        val (page, offset) = pages.flatMap { page ->
            page.source.calls.filter { it.name.equals(name.value, true) }.map { page to it.start }
        }.singleOrNull() ?: return null
        return atOffset(name.range, page.path, page.text, offset)
    }

    private fun atOffset(range: IntRange, file: String, text: String, offset: Int): BuildLink {
        val row = text.take(offset).count { it == '\n' }
        val column = offset - (text.lastIndexOf('\n', offset - 1) + 1)
        return BuildLink(range.first, range.last + 1, file, row, column)
    }

    private companion object {
        val location = Regex("""(?i)\.(?:qd|md)["']?\s*[:(]\s*(\d{1,8})(?:[:,]\s*(\d{1,7}))?\)?""")
        val missing = Regex("""(?i)\bfile\s+(.+?)\s+(?:does not exist|not found)\b""")
        val function = Regex("""(?i)(?:unresolved reference:\s*|cannot call function\s+)[.`"']?([a-z][a-z0-9]*)\b""")
    }
}

internal class BuildMessageFilter(project: Project, private val main: String) : Filter {
    private val books = BookService.get(project)
    private val messages by lazy { BuildMessages(main, books.current.graph) }

    override fun applyFilter(line: String, entireLength: Int): Filter.Result? {
        val target = messages.locate(line) ?: return null
        val base = entireLength - line.length
        if (base < 0) return null
        val link = HyperlinkInfo { project ->
            val file = books.current.files[target.file] ?: LocalFileSystem.getInstance().findFileByPath(target.file)
            if (file?.isValid == true && !file.isDirectory) {
                OpenFileDescriptor(project, file, target.line, target.column).navigate(true)
            }
        }
        return Filter.Result(base + target.start, base + target.end, link)
    }
}
