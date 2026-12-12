package cc.carm.plugin.intellij.quarkdown.settings

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import cc.carm.plugin.intellij.quarkdown.lang.format.FormatOptions
import cc.carm.plugin.intellij.quarkdown.lang.format.QuarkdownFormatter
import cc.carm.plugin.intellij.quarkdown.lang.format.formatOptions
import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.project.Project
import com.intellij.ui.EditorTextField
import com.intellij.util.ui.JBUI
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import net.miginfocom.swing.MigLayout
import javax.swing.JComponent
import javax.swing.JPanel

internal class QuarkdownFormattingConfigurable(private val project: Project) : SearchableConfigurable {
    private val settings get() = QuarkdownSettings.getInstance(project).state
    private var form: FormatForm? = null

    override fun getId() = "Settings.Language.Quarkdown.Formatting"
    override fun getDisplayName() = message("qd.format.title")
    override fun createComponent(): JComponent = FormatForm(project, settings.formatOptions()).also { form = it }
    override fun isModified() = form?.let { it.options() != settings.formatOptions() } == true
    override fun reset() { form?.reset(settings.formatOptions()) }
    override fun disposeUIResources() { form = null }

    override fun apply() {
        val options = form?.options() ?: return
        settings.apply {
            formatArguments = options.arguments
            formatContinuations = options.continuations
            formatTables = options.tables
            formatHeadings = options.headings
            formatBlankLines = options.blankLines
            formatLists = options.lists
            formatCjk = options.cjk
        }
    }
}

private class FormatForm(project: Project, initial: FormatOptions) :
    JPanel(MigLayout("insets 0, fill, wrap 2", "[grow,fill,sg column]14[grow,fill,sg column]")) {
    private val arguments = JBCheckBox(message("qd.format.arguments"))
    private val continuations = JBCheckBox(message("qd.format.continuations"))
    private val tables = JBCheckBox(message("qd.format.tables"))
    private val headings = JBCheckBox(message("qd.format.headings"))
    private val blanks = JBCheckBox(message("qd.format.blanks"))
    private val lists = JBCheckBox(message("qd.format.lists"))
    private val cjk = JBCheckBox(message("qd.format.cjk"))
    private val sample = "# Notes\nQuarkdown排版\n\n\n.multiply   {6}   by:{3}\n.sum \\\n {1} \\\n {2}\n\n- A\n\t- B\n\n|City|Count|\n|:-|-:|\n|Oslo|42|"
    private val result = preview(project, sample)

    init {
        for (box in listOf(arguments, continuations, tables, lists, headings, blanks, cjk)) {
            box.addActionListener { refresh() }
            add(box, if (box == cjk) "span 2" else "")
        }
        add(JBLabel(message("qd.format.before")), "gaptop 12")
        add(JBLabel(message("qd.format.after")), "gaptop 12")
        add(preview(project, sample), "grow, push, width 140:240, height 180:320")
        add(result, "grow, push, width 140:240, height 180:320")
        reset(initial)
    }

    private fun preview(project: Project, sample: String) = EditorTextField(sample, project, QuarkdownFileType.INSTANCE).apply {
        setOneLineMode(false)
        setViewer(true)
        setBorder(JBUI.Borders.empty(6, 8))
    }

    private fun refresh() {
        result.text = QuarkdownFormatter.format(sample, options())
    }

    fun options() = FormatOptions(arguments.isSelected, continuations.isSelected, tables.isSelected,
        headings.isSelected, blanks.isSelected, lists.isSelected, cjk.isSelected)

    fun reset(options: FormatOptions) {
        arguments.isSelected = options.arguments
        continuations.isSelected = options.continuations
        tables.isSelected = options.tables
        headings.isSelected = options.headings
        blanks.isSelected = options.blankLines
        lists.isSelected = options.lists
        cjk.isSelected = options.cjk
        refresh()
    }
}
