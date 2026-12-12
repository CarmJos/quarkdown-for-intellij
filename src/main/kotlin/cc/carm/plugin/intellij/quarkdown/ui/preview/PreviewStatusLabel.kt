package cc.carm.plugin.intellij.quarkdown.ui.preview

import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent

/** Keep the full message accessible even in a narrow side panel. */
internal class PreviewStatusLabel : JBLabel() {
    private var variants = emptyList<String>()

    init {
        border = JBUI.Borders.empty(2, 6)
        foreground = UIUtil.getContextHelpForeground()
        addComponentListener(object : ComponentAdapter() {
            override fun componentResized(e: ComponentEvent) = fit()
        })
    }

    fun display(detail: String, vararg shorter: String) {
        toolTipText = detail
        getAccessibleContext().accessibleName = detail
        variants = listOf(detail, *shorter)
        fit()
    }

    internal fun fit() {
        val available = width - insets.left - insets.right
        val metrics = getFontMetrics(font)
        text = variants.firstOrNull { metrics.stringWidth(it) <= available } ?: variants.lastOrNull().orEmpty()
    }
}
