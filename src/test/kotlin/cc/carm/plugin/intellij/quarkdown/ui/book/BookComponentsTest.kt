package cc.carm.plugin.intellij.quarkdown.ui.book

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.QuarkdownEditorTestCase
import java.awt.Color
import java.awt.image.BufferedImage
import javax.swing.ImageIcon

class BookComponentsTest : QuarkdownEditorTestCase() {
    fun testCompactSearchKeepsItsHelpAndRestoresTheFullPrompt() {
        val hint = "Find a chapter by title, ID or path"
        val search = bookSearch(hint)
        val input = search.textEditor
        for (width in listOf(800, 96, 800)) {
            search.setSize(width, 32)
            search.doLayout()
            assertEquals(if (width == 96) message("qd.book.search") else hint, input.emptyText.text)
            assertEquals(hint, input.accessibleContext.accessibleName)
            assertEquals(hint, input.toolTipText)
        }
    }

    fun testResizingKeepsBothEdgesOfAWideImage() {
        val original = BufferedImage(400, 100, BufferedImage.TYPE_INT_RGB)
        val g = original.createGraphics()
        try {
            g.color = Color.RED
            g.fillRect(0, 0, 40, 100)
            g.color = Color.BLUE
            g.fillRect(360, 0, 40, 100)
        } finally {
            g.dispose()
        }
        val label = ThumbnailLabel(ImageIcon(original))
        for (width in listOf(400, 100, 400)) {
            label.setSize(width, 100)
            val result = BufferedImage(width, 100, BufferedImage.TYPE_INT_RGB)
            val canvas = result.createGraphics()
            try {
                label.paint(canvas)
            } finally {
                canvas.dispose()
            }
            assertEquals(Color.RED.rgb, result.getRGB(2, 50))
            assertEquals(Color.BLUE.rgb, result.getRGB(width - 3, 50))
            if (width == 100) assertFalse(Color.RED.rgb == result.getRGB(2, 5))
        }
    }
}
