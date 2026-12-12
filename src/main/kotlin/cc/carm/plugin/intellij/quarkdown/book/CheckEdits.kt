package cc.carm.plugin.intellij.quarkdown.book

import cc.carm.plugin.intellij.quarkdown.lang.contentEnd
import cc.carm.plugin.intellij.quarkdown.lang.format.SourceChange

internal object CheckEdits {
    private val heading = Regex(""" {0,3}#{1,6}!?""")
    private val id = Regex("""[a-zA-Z0-9_-]+""")

    /** Edit the smallest token and leave every surrounding delimiter and attribute alone. */
    fun text(page: BookPage, finding: Finding, input: String): SourceChange? {
        val value = input.trim()
        if (value.isBlank() || value.any { it == '\n' || it == '\r' } || finding.path != page.path) return null
        val at = finding.offset
        when (finding.check) {
            Check.EMPTY_HEADING -> {
                val end = (heading.matchAt(page.text, at) ?: return null).range.last + 1
                return SourceChange(end, end, " $value")
            }
            Check.DUPLICATE_ID -> {
                if (!id.matches(value) || value.equals(finding.detail, true)) return null
                return SourceChange(at, at + finding.detail.length, value)
            }
            Check.IMAGE_DESCRIPTION, Check.IMAGE_CAPTION -> {
                val caption = finding.check == Check.IMAGE_CAPTION
                val call = page.source.calls.firstOrNull { it.start == at && it.name == "image" }
                if (call != null) {
                    if (value.any { it in "{}" }) return null
                    val name = if (caption) "title" else "label"
                    val arg = call.args.firstOrNull { it.paramName == name }
                        ?: call.args.getOrNull(if (caption) 2 else 1)?.takeUnless { it.isNamed }
                    if (arg != null) return SourceChange(arg.rawStart, arg.rawEnd, value)
                    return SourceChange(call.contentEnd, call.contentEnd, " $name:{$value}")
                }
                val image = page.outline.firstOrNull { it.start == at && it.path != null } ?: return null
                if (caption) {
                    if ('"' in value) return null
                    val pos = image.preview.lastIndexOf(')')
                    if (pos < 0) return null
                    val empty = Regex("""[ \t]+(["'])[ \t]*\1[ \t]*$""").find(image.preview.substring(0, pos))
                    return SourceChange(at + (empty?.range?.first ?: pos), at + pos, " \"$value\"")
                }
                if (value.any { it in "[]" }) return null
                val first = image.preview.indexOf('[')
                val last = image.preview.indexOf(']', first + 1)
                if (first < 0 || last < 0) return null
                return SourceChange(at + first + 1, at + last, value)
            }
            else -> return null
        }
    }
}
