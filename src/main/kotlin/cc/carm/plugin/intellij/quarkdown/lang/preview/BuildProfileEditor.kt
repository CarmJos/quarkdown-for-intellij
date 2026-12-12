package cc.carm.plugin.intellij.quarkdown.lang.preview

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.action.AuthoringAction
import cc.carm.plugin.intellij.quarkdown.book.BookService
import cc.carm.plugin.intellij.quarkdown.settings.QuarkdownSettings
import com.intellij.execution.RunManager
import com.intellij.icons.AllIcons
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import net.miginfocom.swing.MigLayout
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.event.DocumentEvent

internal class NewBuildProfileAction : AuthoringAction(message("qd.build.new")) {
    override fun perform(project: Project, editor: Editor, file: VirtualFile) {
        val main = BookService.get(project).current.main(file)
        val manager = RunManager.getInstance(project)
        val base = "Quarkdown · " + main.nameWithoutExtension
        var name = base
        var count = 1
        while (manager.findConfigurationByName(name) != null) name = "$base (${++count})"
        val dialog = ProfileDialog(project, name, BuildProfile.pathFor(project, main.path))
        if (!dialog.showAndGet()) return
        val factory = QuarkdownBuildConfigurationType.getInstance().configurationFactories.first()
        val configuration = manager.createConfiguration(dialog.name, factory)
        (configuration.configuration as QuarkdownBuildRunConfiguration).profile = dialog.profile
        configuration.isTemporary = false
        manager.addConfiguration(configuration)
        manager.selectedConfiguration = configuration
    }
}

private class ProfileDialog(private val project: Project, defaultName: String, source: String) : DialogWrapper(project) {
    private val nameField = JBTextField(defaultName)
    private val fields = BuildFields(project)
    val name get() = nameField.text.trim()
    val profile get() = fields.value

    init {
        title = message("qd.build.title")
        setOKButtonText(message("qd.build.save"))
        fields.value = BuildProfile(source)
        init()
        isResizable = true
    }

    override fun getPreferredFocusedComponent() = nameField

    override fun createCenterPanel() = JPanel(MigLayout("insets 0, fillx, wrap 1", "[grow,fill]")).apply {
        add(JBLabel(message("qd.build.name")).apply { labelFor = nameField })
        add(nameField)
        add(fields, "gaptop 8, width 360:540")
    }

    override fun doValidate(): ValidationInfo? {
        if (name.isEmpty() || RunManager.getInstance(project).findConfigurationByName(name) != null) {
            return ValidationInfo(message("qd.build.unique"), nameField)
        }
        return profile.validation(project)?.let { ValidationInfo(it) }
    }
}

internal class BuildProfileEditor(project: Project) : SettingsEditor<QuarkdownBuildRunConfiguration>() {
    private val fields = BuildFields(project)
    override fun createEditor(): JPanel = fields
    override fun resetEditorFrom(s: QuarkdownBuildRunConfiguration) { fields.value = s.profile }
    override fun applyEditorTo(s: QuarkdownBuildRunConfiguration) { s.profile = fields.value }
}

private class BuildFields(private val project: Project) : JPanel(MigLayout("insets 0, fillx, wrap 3", "[grow,fill][][]")) {
    private val source = JBTextField()
    private val format = ComboBox(arrayOf("PDF", "HTML"))
    private val output = JBTextField()
    private val inherit = JBCheckBox(message("qd.build.inherit"))
    private val args = JBTextField()
    private var customArguments = ""
    private val hint = JBLabel(message("qd.build.hint"))
    private val current = JButton(message("qd.build.current"))

    var value: BuildProfile
        get() = BuildProfile(BuildProfile.pathFor(project, source.text), format.selectedIndex == 0,
            BuildProfile.pathFor(project, output.text), inherit.isSelected,
            if (inherit.isSelected) customArguments else args.text.trim())
        set(profile) {
            source.text = profile.source
            format.selectedIndex = if (profile.pdf) 0 else 1
            output.text = profile.output
            inherit.isSelected = profile.inheritArguments
            customArguments = profile.arguments
            sync()
        }

    init {
        source.emptyText.text = message("qd.build.sourceHint")
        output.emptyText.text = QuarkdownSettings.getInstance(project).state.outputDirectory
            ?.takeIf(String::isNotBlank) ?: message("qd.build.outputHint")
        current.addActionListener {
            val file = FileEditorManager.getInstance(project).selectedFiles.firstOrNull { it.extension.equals("qd", true) }
            if (file != null) source.text = BuildProfile.pathFor(project, BookService.get(project).current.main(file).path)
        }
        inherit.addActionListener {
            if (inherit.isSelected) customArguments = args.text.trim()
            sync()
        }
        add(JBLabel(message("qd.build.source")).apply { labelFor = source }, "span 3")
        add(source, "width 80:260")
        add(current)
        add(browse(source, directory = false))
        add(JBLabel(message("qd.build.output")).apply { labelFor = output }, "span 3, gaptop 8")
        add(output, "span 2, growx, width 80:280")
        add(browse(output, directory = true))
        add(JBLabel(message("qd.build.format")).apply { labelFor = format }, "span 3, gaptop 8")
        add(format, "span 3, width 110:160:200, wrap")
        add(inherit, "span 3, gaptop 10")
        add(args, "span 3, growx, width 120:340")
        add(hint, "span 3")
        format.addActionListener { updateHint() }
        args.document.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) = updateHint()
        })
    }

    private fun updateHint() {
        val issue = value.argumentError(project)
        hint.icon = if (issue == null) null else AllIcons.General.Warning
        hint.text = issue ?: message("qd.build.hint")
    }

    private fun sync() {
        args.isEnabled = !inherit.isSelected
        args.text = if (inherit.isSelected) QuarkdownSettings.getInstance(project).state.compileCliArgs.orEmpty()
            else customArguments
        args.emptyText.text = if (inherit.isSelected) message("qd.build.defaultArgs") else "--strict --out-name \"My Book\""
        args.accessibleContext.accessibleName = message("qd.build.args")
        updateHint()
    }

    private fun browse(field: JBTextField, directory: Boolean) = JButton(message("qd.build.browse")).apply {
        addActionListener {
            val chooser = if (directory) FileChooserDescriptorFactory.singleDir()
                else FileChooserDescriptorFactory.singleFile().withExtensionFilter("Quarkdown / Markdown", "qd", "md")
            chooser.withTitle(message(if (directory) "qd.build.output" else "qd.build.source"))
            val file = FileEditorManager.getInstance(project).selectedFiles.firstOrNull()
            FileChooser.chooseFile(chooser, project, this, file?.parent) { chosen ->
                field.text = BuildProfile.pathFor(project, chosen.path)
            }
        }
    }
}
