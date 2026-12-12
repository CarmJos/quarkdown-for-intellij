package cc.carm.plugin.intellij.quarkdown.project

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.project.PageField.*
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import net.miginfocom.swing.MigLayout
import java.awt.Color
import java.awt.Component
import java.awt.Graphics
import javax.swing.ButtonGroup
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JToggleButton
import javax.swing.SwingConstants
import javax.swing.event.DocumentEvent

internal class PageSetupDialog(
    project: Project,
    private val source: PageSource,
    private val path: String,
) : DialogWrapper(project) {
    private val current = PageField.entries.associateWith { source[it] }.toMutableMap()
    private val controls = mutableMapOf<PageField, JComponent>()
    private val preview = PageSketch(sketch())
    val values: Map<PageField, String> get() = current

    init {
        title = message("qd.page.title", path)
        setOKButtonText(message("qd.page.apply"))
        init()
        isResizable = true
    }

    private fun change(field: PageField, value: String) {
        current[field] = value
        preview.value = sketch()
    }

    private fun sketch(): Sketch {
        val type = current.getValue(TYPE).lowercase().ifEmpty { "plain" }
        val color = PagePalette.entries.find { it.id.equals(current[COLOR], true) } ?: PagePalette.PAPERWHITE
        val ratio = when (current[SIZE]?.lowercase()) {
            "letter" -> 8.5 / 11
            "legal" -> 8.5 / 14
            "ledger" -> 11.0 / 17
            "" -> when (type) {
                "slides" -> 9.0 / 16
                "docs" -> 2.0 / 3
                else -> 0.707
            }
            else -> 0.707
        }
        val landscape = current.getValue(ORIENTATION).lowercase().let {
            if (it.isEmpty()) type == "slides" || type == "docs" else it == "landscape"
        }
        val margin = current.getValue(MARGIN).trim().substringBefore(' ')
        val amount = margin.takeWhile { it.isDigit() || it == '.' }.toDoubleOrNull()
        val factor = when {
            margin.endsWith("mm") -> 1.0 / 210
            margin.endsWith("cm") -> 1.0 / 21
            margin.endsWith("in") -> 1.0 / 8.27
            margin.endsWith("%") -> 1.0 / 100
            margin.endsWith("em") -> 1.0 / 50
            else -> 1.0 / 750
        }
        return Sketch(source.title.ifBlank { path.substringAfterLast('/') }, color, current.getValue(LAYOUT), type,
            current.getValue(HEADER), current.getValue(FOOTER), if (landscape) 1 / ratio else ratio,
            amount?.times(factor) ?: .1, headingFont = current.getValue(HEADING).ifBlank { current.getValue(MAIN) })
    }

    private class Option(val value: String, val title: String) {
        override fun toString() = title
    }

    private fun choice(field: PageField, items: List<String>): ComboBox<Option> {
        val original = source[field]
        val options = (listOf("") + items + original).distinctBy { it.lowercase() }.map { item ->
            val label = when {
                item.isEmpty() -> message("qd.page.default")
                item !in items -> item.take(28)
                field == TYPE || field == ORIENTATION -> message("qd.page.$item")
                field == SIZE && item.first() in "ab" -> item.uppercase()
                else -> item.replaceFirstChar { it.uppercase() }
            }
            Option(if (field == SIZE && item.firstOrNull() in setOf('a', 'b')) item.uppercase() else item, label)
        }
        return ComboBox(options.toTypedArray()).apply {
            selectedIndex = options.indexOfFirst { it.value.equals(original, true) }
            addActionListener {
                val value = options.getOrNull(selectedIndex)?.value.orEmpty()
                change(field, if (value.equals(original, true)) original else value)
            }
        }
    }

    private fun field(key: PageField, hint: String) = JBTextField().apply {
        emptyText.text = hint
        toolTipText = when (key) {
            MARGIN -> message("qd.page.units")
            MAIN, HEADING, CODE -> message("qd.page.fontHint")
            HEADER, FOOTER -> message("qd.page.center")
            else -> hint
        }
        text = source[key]
        document.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) = change(key, text)
        })
    }

    private fun palettePicker() = JPanel(MigLayout("insets 0, fillx, gapx 4")).apply {
        val group = ButtonGroup()
        val previous = source[COLOR]
        val choices = listOf("") + PagePalette.entries.map { it.id } + previous
        for (name in choices.distinctBy { it.lowercase() }) {
            val palette = PagePalette.entries.find { it.id == name }
            val label = if (name.isEmpty()) message("qd.page.default") else name.take(18).replaceFirstChar { it.uppercase() }
            val button = JToggleButton(label, palette?.let(::Swatch)).apply {
                fun markSelection() {
                    border = if (isSelected) JBUI.Borders.customLine(JBColor(0x3574f0, 0x79abff), 2)
                        else JBUI.Borders.customLine(JBColor.border(), 1)
                    repaint()
                }
                isSelected = previous.equals(name, true)
                markSelection()
                addItemListener { markSelection() }
                isEnabled = source.canEdit(COLOR)
                if (!isEnabled) toolTipText = message("qd.page.custom")
                horizontalTextPosition = SwingConstants.CENTER
                verticalTextPosition = SwingConstants.BOTTOM
                putClientProperty("html.disable", true)
                addActionListener { change(COLOR, if (previous.equals(name, true)) previous else name) }
            }
            group.add(button)
            add(button, "grow, push, width 82:104, height 61!")
        }
    }

    override fun createCenterPanel() = JPanel(MigLayout("insets 0, fillx, wrap 2", "[grow,fill]16[grow,fill]")).apply {
        add(JBLabel(message(COLOR.key)), "span 2")
        add(palettePicker(), "span 2, growx")
        val fields = JPanel(MigLayout("insets 0, wrap 2, fillx", "[][grow,fill]"))
        fun row(key: PageField, component: JComponent, gap: Int = 0) {
            fields.add(JBLabel(message(key.key)).apply { labelFor = component }, "gaptop $gap")
            controls[key] = component
            if (!source.canEdit(key)) {
                component.isEnabled = false
                component.toolTipText = message("qd.page.custom")
            }
            fields.add(component, "gaptop $gap, width 120:200")
        }
        row(TYPE, choice(TYPE, PageField.types))
        row(LAYOUT, choice(LAYOUT, PageField.layouts))
        row(SIZE, choice(SIZE, PageField.sizes), 5)
        row(ORIENTATION, choice(ORIENTATION, PageField.orientations))
        row(MARGIN, field(MARGIN, "20mm 22mm"))
        row(MAIN, field(MAIN, "Arial"), 5)
        row(HEADING, field(HEADING, "Georgia"))
        row(CODE, field(CODE, "JetBrains Mono"))
        row(POINTS, field(POINTS, "12pt"))
        add(fields, "gaptop 6")
        val footer = field(FOOTER, message("qd.page.center"))
        val header = field(HEADER, message("qd.page.center"))
        controls[HEADER] = header
        controls[FOOTER] = footer
        for ((key, component) in listOf(HEADER to header, FOOTER to footer)) {
            component.isEnabled = source.canEdit(key)
            if (!component.isEnabled) component.toolTipText = message("qd.page.custom")
        }
        add(JPanel(MigLayout("insets 0, fill, wrap 1", "[grow,fill]", "[grow,fill][][][][][]")).apply {
            add(preview, "height 115:185")
            add(JBLabel(message("qd.page.preview"), SwingConstants.CENTER))
            add(JBLabel(message(HEADER.key)).apply { labelFor = header })
            add(header, "width 120:250")
            add(JBLabel(message(FOOTER.key)).apply { labelFor = footer }, "split 2")
            add(JButton(message("qd.page.counter")).apply {
                isEnabled = source.canEdit(FOOTER)
                addActionListener {
                    footer.requestFocusInWindow()
                    footer.replaceSelection(".currentpage / .totalpages")
                }
            }, "alignx right")
            add(footer, "width 120:250")
        }, "gaptop 6, growy")
        val hint = if (PageField.entries.all(source::canEdit)) "qd.page.rules" else "qd.page.blocked"
        add(JBLabel(message(hint)), "span 2, gaptop 6")
    }

    override fun doValidate(): ValidationInfo? {
        for ((key, value) in current) {
            if (!source.canEdit(key) || value == source[key] || key.accepts(value)) continue
            val reason = when (key) {
                MARGIN -> "qd.page.invalidMargin"
                POINTS -> "qd.page.invalidSize"
                else -> "qd.page.invalid"
            }
            return ValidationInfo(message(reason), controls[key])
        }
        return null
    }
}

private class Swatch(private val palette: PagePalette) : Icon {
    override fun getIconWidth() = JBUI.scale(62)
    override fun getIconHeight() = JBUI.scale(25)
    override fun paintIcon(c: Component, g: Graphics, x: Int, y: Int) {
        val w = iconWidth
        val h = iconHeight
        g.color = Color(palette.paper)
        g.fillRoundRect(x, y, w, h, 4, 4)
        g.color = Color(palette.accent)
        g.fillRoundRect(x + w / 10, y + h / 5, w / 3, h / 7, 2, 2)
        g.color = Color(palette.ink)
        g.fillRect(x + w / 10, y + h / 2, w * 4 / 5, h / 11)
        g.fillRect(x + w / 10, y + h * 7 / 10, w / 2, h / 11)
    }
}
