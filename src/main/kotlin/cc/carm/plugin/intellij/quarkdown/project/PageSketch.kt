package cc.carm.plugin.intellij.quarkdown.project

import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import java.awt.Color
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.RoundRectangle2D
import javax.swing.JPanel
import kotlin.math.min
import kotlin.math.roundToInt

/** Local layout sketch used before a file exists or a CLI is installed. */
internal data class Sketch(
    val title: String,
    val palette: PagePalette,
    val layout: String,
    val type: String,
    val header: String = "",
    val footer: String = "",
    val ratio: Double = if (type == "slides") 16.0 / 9 else if (type == "docs") 1.5 else 0.73,
    val margin: Double = 0.1,
    val author: String = "",
    val headingFont: String = "",
    val lines: List<String>? = null,
)

internal class PageSketch(initial: Sketch) : JPanel() {
    var value = initial
        set(next) {
            field = next
            getAccessibleContext().accessibleName = next.title
            repaint()
        }

    init {
        preferredSize = JBUI.size(270, 225)
        minimumSize = JBUI.size(120, 100)
        background = JBColor(0xe6e8eb, 0x202124)
        getAccessibleContext().accessibleName = initial.title
    }

    override fun paintComponent(g: Graphics) {
        super.paintComponent(g)
        val gfx = g.create() as Graphics2D
        try {
            gfx.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            gfx.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            draw(gfx)
        } finally {
            gfx.dispose()
        }
    }

    private fun draw(g: Graphics2D) {
        val p = value
        val pad = JBUI.scale(if (p.lines == null) 12 else 5)
        val w = min(width - 2 * pad, ((height - 2 * pad) * p.ratio).toInt())
        val h = (w / p.ratio).toInt()
        if (w < 50 || h < 50) return
        g.translate((width - w) / 2, (height - h) / 2)
        g.color = Color(0, 0, 0, 42)
        g.fillRoundRect(1, JBUI.scale(3), w, h, 5, 5)
        val paper = Color(p.palette.paper)
        val ink = Color(p.palette.ink)
        val accent = Color(p.palette.accent)
        g.color = paper
        g.fillRoundRect(0, 0, w, h, 4, 4)
        g.clip(RoundRectangle2D.Double(0.0, 0.0, w.toDouble(), h.toDouble(), 4.0, 4.0))
        val side = (w * p.margin.coerceIn(0.045, 0.30)).roundToInt()
        var x = side
        val docs = p.type == "docs"
        val slide = p.type == "slides"
        val band = p.layout == "beamer"
        val scale = min(w, h)
        val small = (scale * .068).roundToInt().coerceAtLeast(9)
        val headline = (scale * if (p.layout == "focus") .127 else .092).roundToInt().coerceIn(10, 30)
        val family = if (p.layout == "latex") Font.SERIF else Font.SANS_SERIF
        fun line(x: Int, y: Int, width: Int, height: Int, color: Color) {
            g.color = color
            g.fillRoundRect(x, y, width.coerceAtLeast(1), height, 2, 2)
        }
        val muted = ColorUtil.mix(paper, ink, .34)
        if (docs) {
            line(0, 0, w, h / 8, ColorUtil.mix(paper, ink, .08))
            line(side / 2, h / 16, w / 6, 3, accent)
            line(0, h / 8, w / 4, h, ColorUtil.mix(paper, ink, .045))
            repeat(6) { i -> line(w / 22, h / 5 + i * h / 12, w / 6 - i % 3 * 5, 2, if (i == 1) accent else muted) }
            x = w / 4 + side / 2
        }
        val usable = w - x - side
        fun text(s: String, y: Int, size: Int, color: Color, bold: Boolean = false, center: Boolean = false) {
            if (s.isBlank()) return
            var font = Font(if (bold) p.headingFont.ifBlank { family } else family, if (bold) Font.BOLD else Font.PLAIN, size)
            if (font.canDisplayUpTo(s) >= 0) font = this.font.deriveFont(font.style, size.toFloat())
            g.font = font
            g.color = color
            val fm = g.fontMetrics
            var label = s.take(80)
            if (fm.stringWidth(label) > usable) {
                while (label.isNotEmpty() && fm.stringWidth(label + "…") > usable) label = label.dropLast(1)
                label += "…"
            }
            g.drawString(label, if (center) x + (usable - fm.stringWidth(label)) / 2 else x, y)
        }
        val titleY = when {
            band -> h / 6
            docs -> h / 3
            slide -> h / 3
            else -> (h * p.margin.coerceIn(.09, .26)).roundToInt() + headline
        }
        if (band) line(0, 0, w, titleY + small, accent)
        if (!docs && !band) text(p.header, small + 3, small, ink, center = true)
        text(p.title, titleY, headline, if (band) paper else ink, bold = true, center = slide && !band)
        var y = titleY + small + 4
        if (p.author.isNotBlank()) {
            text(p.author, y, small, if (band) ink else accent, center = slide)
            y += small + 4
        }
        val lineHeight = (scale * .018).toInt().coerceAtLeast(2)
        val step = (scale * .05).toInt().coerceAtLeast(5)
        if (p.layout != "minimal" && !band) line(x, y, usable / 4, lineHeight, accent)
        y += step * 2
        if (p.lines != null) {
            for (content in p.lines) {
                if (y >= h - small - 8) break
                text(content, y, small, ink)
                y += small + 3
            }
        } else {
            for (length in listOf(.98, .86, .94, .57)) {
                if (y < h - step * 2) line(x, y, (usable * length).toInt(), lineHeight, muted)
                y += step
            }
        }
        if (!slide && y + step * 5 < h) {
            y += step
            val rail = ColorUtil.mix(paper, accent, .12)
            line(x, y, usable, step * 4, rail)
            line(x, y, lineHeight, step * 4, accent)
            line(x + step, y + step, usable * 3 / 4, lineHeight, ink)
            line(x + step, y + step * 2, usable / 2, lineHeight, muted)
        }
        if (band) line(0, h - small - 6, w, small + 6, accent)
        text(p.footer.replace(".currentpage", "1").replace(".totalpages", "6"), h - 4, small,
            if (band) paper else ink, center = true)
    }
}
