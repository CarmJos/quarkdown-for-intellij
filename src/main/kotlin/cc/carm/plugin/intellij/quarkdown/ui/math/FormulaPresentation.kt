package cc.carm.plugin.intellij.quarkdown.ui.math

import cc.carm.plugin.intellij.quarkdown.lang.latex.FormulaKey
import com.intellij.openapi.editor.EditorCustomElementRenderer
import com.intellij.openapi.editor.Inlay
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.ui.ColorUtil
import com.intellij.util.ui.JBUI
import java.awt.Color
import java.awt.Dimension
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Rectangle2D
import java.awt.image.BufferedImage
import javax.swing.JComponent
import kotlin.math.min
import kotlin.math.roundToInt

internal class FormulaPresentation(val key: FormulaKey, private val image: BufferedImage) : EditorCustomElementRenderer {
    private val pad = if (key.block) JBUI.scale(9) else 0

    private fun scale(inlay: Inlay<*>): Double {
        val height = inlay.editor.lineHeight
        val maxHeight = if (key.block) height * 8 else height
        val maxWidth = (inlay.editor.scrollingModel.visibleArea.width - 2 * pad - 24).coerceAtLeast(144)
        val target = if (key.block) height / 41.0 else height / 49.0
        return min(target, min(maxHeight.toDouble() / image.height, maxWidth.toDouble() / image.width))
    }

    override fun calcWidthInPixels(inlay: Inlay<*>) = (image.width * scale(inlay)).roundToInt().coerceAtLeast(1) + pad * 2
    override fun calcHeightInPixels(inlay: Inlay<*>) = (image.height * scale(inlay)).roundToInt().coerceAtLeast(1) + pad * 2

    override fun paint(inlay: Inlay<*>, g: Graphics2D, targetRegion: Rectangle2D, textAttributes: TextAttributes) {
        val copy = g.create() as Graphics2D
        try {
            val width = (image.width * scale(inlay)).roundToInt().coerceAtLeast(1)
            val height = (image.height * scale(inlay)).roundToInt().coerceAtLeast(1)
            val x = targetRegion.x.roundToInt()
            val y = targetRegion.centerY.roundToInt() - height / 2
            if (key.block) {
                copy.color = ColorUtil.mix(Color(key.background), Color(key.color), .28)
                copy.fillRoundRect(x, y, JBUI.scale(2), height, 2, 2)
            }
            copy.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            copy.drawImage(image, x + pad, y, width, height, null)
        } finally {
            copy.dispose()
        }
    }
}

internal class FormulaPicture(private val image: BufferedImage) : JComponent() {
    init {
        val ratio = min(JBUI.scale(520).toDouble() / image.width, JBUI.scale(67) / 100.0)
        preferredSize = Dimension((image.width * ratio).roundToInt(), (image.height * ratio).roundToInt())
    }

    override fun paintComponent(g: java.awt.Graphics) {
        val copy = g.create() as Graphics2D
        try {
            copy.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            val w = min(preferredSize.width, width)
            val h = (w.toDouble() * image.height / image.width).roundToInt()
            copy.drawImage(image, (width - w) / 2, (height - h) / 2, w, h, null)
        } finally {
            copy.dispose()
        }
    }
}
