package cc.carm.plugin.intellij.quarkdown.ui.book

import cc.carm.plugin.intellij.quarkdown.book.BookPaths
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.ui.components.JBLabel
import kotlinx.coroutines.CancellationException
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO
import javax.swing.ImageIcon
import javax.swing.SwingConstants
import kotlin.math.max
import kotlin.math.roundToInt

/** Keep the original decoded thumbnail when a dock or dialog changes size. */
internal class ThumbnailLabel(icon: ImageIcon? = null) : JBLabel(icon, SwingConstants.CENTER) {
    override fun paintComponent(g: Graphics) {
        val photo = icon as? ImageIcon ?: return super.paintComponent(g)
        if (photo.iconWidth <= width && photo.iconHeight <= height) return super.paintComponent(g)
        if (width <= 0 || height <= 0) return
        val scale = minOf(width.toDouble() / photo.iconWidth, height.toDouble() / photo.iconHeight)
        val w = (photo.iconWidth * scale).roundToInt().coerceAtLeast(1)
        val h = (photo.iconHeight * scale).roundToInt().coerceAtLeast(1)
        val copy = g.create() as Graphics2D
        try {
            copy.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            copy.drawImage(photo.image, (width - w) / 2, (height - h) / 2, w, h, this)
        } finally {
            copy.dispose()
        }
    }
}

/** Local images only. Read dimensions before decoding so a thumbnail never allocates the full raster. */
internal object LocalThumbnail {
    fun load(path: String, width: Int, height: Int): ImageIcon? {
        if (BookPaths.external(path) || width <= 0 || height <= 0) return null
        val file = File(path)
        if (file.extension.lowercase() !in setOf("jpg", "jpeg", "png", "gif", "bmp", "webp")) return null
        return try {
            if (!file.isFile || file.length() > 32L * 1024 * 1024) return null
            ImageIO.createImageInputStream(file)?.use { input ->
                val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: return null
                try {
                    reader.setInput(input, true, true)
                    val w = reader.getWidth(0)
                    val h = reader.getHeight(0)
                    if (w <= 0 || h <= 0 || w.toLong() * h > 128_000_000L) return null
                    val sample = max(1, max(w / width, h / height))
                    val source = reader.read(0, reader.defaultReadParam.apply { setSourceSubsampling(sample, sample, 0, 0) })
                    val scale = minOf(width.toDouble() / w, height.toDouble() / h, 1.0)
                    val result = BufferedImage((w * scale).roundToInt().coerceAtLeast(1),
                        (h * scale).roundToInt().coerceAtLeast(1), BufferedImage.TYPE_INT_ARGB)
                    val g = result.createGraphics()
                    try {
                        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
                        g.drawImage(source, 0, 0, result.width, result.height, null)
                    } finally {
                        g.dispose()
                    }
                    ImageIcon(result)
                } finally {
                    reader.dispose()
                }
            }
        } catch (_: IOException) {
            null
        } catch (e: RuntimeException) {
            if (e is ProcessCanceledException || e is CancellationException) throw e
            null
        }
    }
}
