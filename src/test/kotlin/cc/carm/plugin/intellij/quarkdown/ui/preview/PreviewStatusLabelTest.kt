package cc.carm.plugin.intellij.quarkdown.ui.preview

import cc.carm.plugin.intellij.quarkdown.QuarkdownEditorTestCase

class PreviewStatusLabelTest : QuarkdownEditorTestCase() {
    fun testResizeSelectsTheLongestStatusThatFitsAndKeepsAccessibleDetail() {
        val label = PreviewStatusLabel()
        val detail = "Preview running at http://localhost:19286/"
        val short = "localhost:19286"
        label.display(detail, short, "19286")
        fun fit(value: String) {
            val width = label.getFontMetrics(label.font).stringWidth(value) + label.insets.left + label.insets.right
            label.setSize(width, 24)
            label.fit()
            assertEquals(value, label.text)
            assertEquals(detail, label.toolTipText)
            assertEquals(detail, label.accessibleContext.accessibleName)
        }
        fit(short)
        fit("19286")
        fit(detail)
    }
}
