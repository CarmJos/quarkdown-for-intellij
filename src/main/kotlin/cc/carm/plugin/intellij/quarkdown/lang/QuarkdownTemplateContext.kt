package cc.carm.plugin.intellij.quarkdown.lang

import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import com.intellij.codeInsight.template.TemplateActionContext
import com.intellij.codeInsight.template.TemplateContextType

internal class QuarkdownTemplateContext : TemplateContextType("Quarkdown") {
    override fun isInContext(templateActionContext: TemplateActionContext): Boolean {
        val file = templateActionContext.file
        if (file.fileType !is QuarkdownFileType) return false
        val offset = templateActionContext.startOffset
        val source = file.viewProvider.document?.quarkdownSource() ?: return false
        return !source.intersects(offset) && !source.isEscaped(offset)
    }
}
