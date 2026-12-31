package cc.carm.plugin.intellij.quarkdown.settings

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle
import cc.carm.plugin.intellij.quarkdown.lang.lsp.QuarkdownLspServerManager
import cc.carm.plugin.intellij.quarkdown.lang.preview.QuarkdownCli
import cc.carm.plugin.intellij.quarkdown.lang.preview.QuarkdownPreviewService
import cc.carm.plugin.intellij.quarkdown.lang.table.QuarkdownTableEditorProvider
import cc.carm.plugin.intellij.quarkdown.settings.QuarkdownInstaller.displayVersion
import cc.carm.plugin.intellij.quarkdown.ui.math.FormulaPreviews
import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.components.service
import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.BoundSearchableConfigurable
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogPanel
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.*
import java.io.File
import java.nio.charset.Charset
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.SwingUtilities

class QuarkdownSettingsConfigurable(private val project: Project) :
    BoundSearchableConfigurable(
        QuarkdownBundle.message("quarkdown.settings.name"),
        "Quarkdown",
        "Settings.Language.Quarkdown"
    ) {

    val settings: QuarkdownSettings
        get() = QuarkdownSettings.getInstance(project)

    /** The Quarkdown home path when the settings dialog was (last) opened/reset. */
    private var pathAtOpen: String? = null

    /** Captures the baseline path whenever the dialog is (re)opened or reset. */
    override fun reset() {
        super.reset()
        pathAtOpen = settings.state.quarkdownPath
    }

    /**
     * Restarts the LSP server whenever the Quarkdown home path was changed, so the new
     * installation is picked up without reopening the project or restarting the IDE.
     *
     * The comparison is done against the baseline captured in [reset], because the
     * "Download &amp; Install" flow also mutates the stored path directly while the
     * dialog is open — a plain before/after `apply()` comparison would miss it.
     */
    override fun apply() {
        super.apply()
        val newPath = settings.state.quarkdownPath
        if (pathAtOpen != newPath) {
            pathAtOpen = newPath
            QuarkdownLspServerManager.getInstance(project).restart()
            project.service<FormulaPreviews>().update(reset = true)
        }
        // Preview-mode toggles (auto-open browser / disable built-in preview) must reach the
        // preview panel immediately, without waiting for a server state change.
        QuarkdownPreviewService.getInstance(project).notifySettingsChanged()
        project.service<QuarkdownTableEditorProvider>().refreshSettings()
    }

    private var checkButton: JButton? = null
    private var checkResultLabel: JLabel? = null
    private var homeField: TextFieldWithBrowseButton? = null
    private var installButton: JButton? = null
    private var latestVersionLabel: JLabel? = null

    private fun Row.pathField(descriptor: FileChooserDescriptor) =
        cell(TextFieldWithBrowseButton().apply { addBrowseFolderListener(project, descriptor) })

    override fun createPanel(): DialogPanel {
        return panel {
            group(QuarkdownBundle.message("quarkdown.settings.installation")) {
                row(QuarkdownBundle.message("quarkdown.settings.installation.path")) {
                    pathField(FileChooserDescriptorFactory.createSingleFolderDescriptor())
                        .bindText(
                            { settings.state.quarkdownPath.orEmpty() },
                            { settings.state.quarkdownPath = it }
                        )
                        .align(AlignX.FILL)
                        .applyToComponent {
                            homeField = this
                            textField.columns = 40
                            if (text.isEmpty()) {
                                val detected = QuarkdownPathDetector.detect()
                                if (detected != null) {
                                    (textField as? JBTextField)?.emptyText?.text =
                                        QuarkdownBundle.message("quarkdown.settings.installation.auto.detected", detected)
                                } else {
                                    (textField as? JBTextField)?.emptyText?.text =
                                        QuarkdownBundle.message("quarkdown.settings.installation.not.found.detail")
                                }
                            }
                            // Re-evaluate install-button visibility whenever the user
                            // edits the path field (e.g. after typing a valid home).
                            (textField as? JBTextField)?.document?.addDocumentListener(
                                object : javax.swing.event.DocumentListener {
                                    override fun insertUpdate(e: javax.swing.event.DocumentEvent?) = refreshInstallState()
                                    override fun removeUpdate(e: javax.swing.event.DocumentEvent?) = refreshInstallState()
                                    override fun changedUpdate(e: javax.swing.event.DocumentEvent?) = refreshInstallState()
                                }
                            )
                        }
                    button(QuarkdownBundle.message("quarkdown.settings.installation.check")) {
                        doVersionCheck()
                    }.applyToComponent {
                        checkButton = this
                    }
                }
                row {
                    label("").applyToComponent {
                        checkResultLabel = this
                        isVisible = false
                    }
                }
                row {
                    button(QuarkdownBundle.message("quarkdown.settings.installation.download")) {
                        doDownloadAndInstall()
                    }.applyToComponent {
                        installButton = this
                        isVisible = false
                    }
                    label("").applyToComponent {
                        latestVersionLabel = this
                        isVisible = false
                    }
                }
                row {
                    button(QuarkdownBundle.message("quarkdown.settings.installation.help")) {
                        BrowserUtil.browse("https://quarkdown.com/#install")
                    }
                }
            }

            refreshInstallState()

            group(QuarkdownBundle.message("quarkdown.settings.editor")) {
                row {
                    checkBox(QuarkdownBundle.message("quarkdown.settings.editor.table.handles"))
                        .bindSelected(settings.state::showTableHandles)
                }
            }
            group(QuarkdownBundle.message("quarkdown.settings.compile")) {
                row(QuarkdownBundle.message("quarkdown.settings.compile.cli.args")) {
                    textField()
                        .bindText(
                            { settings.state.compileCliArgs.orEmpty() },
                            { settings.state.compileCliArgs = it }
                        )
                        .align(AlignX.FILL)
                        .comment(QuarkdownBundle.message("quarkdown.settings.compile.cli.args.comment"))
                }
                row(QuarkdownBundle.message("quarkdown.settings.compile.output.dir")) {
                    pathField(FileChooserDescriptorFactory.createSingleFolderDescriptor())
                        .bindText(
                            { settings.state.outputDirectory.orEmpty() },
                            { settings.state.outputDirectory = it }
                        )
                        .align(AlignX.FILL)
                }
            }

            group(QuarkdownBundle.message("quarkdown.settings.preview")) {
                row(QuarkdownBundle.message("quarkdown.settings.preview.cli.args")) {
                    textField()
                        .bindText(
                            { settings.state.previewCliArgs.orEmpty() },
                            { settings.state.previewCliArgs = it }
                        )
                        .align(AlignX.FILL)
                        .comment(QuarkdownBundle.message("quarkdown.settings.preview.cli.args.comment"))
                }
                row(QuarkdownBundle.message("quarkdown.settings.preview.browser")) {
                    pathField(FileChooserDescriptorFactory.createSingleFileOrExecutableAppDescriptor())
                        .bindText(
                            { settings.state.previewBrowser.orEmpty() },
                            { settings.state.previewBrowser = it }
                        )
                        .align(AlignX.FILL)
                        .comment(QuarkdownBundle.message("quarkdown.settings.preview.browser.hint"))
                }
                row {
                    checkBox(QuarkdownBundle.message("quarkdown.settings.preview.auto.open.browser"))
                        .bindSelected(settings.state::autoOpenBrowser)
                        .comment(QuarkdownBundle.message("quarkdown.settings.preview.auto.open.browser.comment"))
                }
                row {
                    checkBox(QuarkdownBundle.message("quarkdown.settings.preview.disable.builtin"))
                        .bindSelected(settings.state::disableBuiltinPreview)
                        .comment(QuarkdownBundle.message("quarkdown.settings.preview.disable.builtin.comment"))
                }
                row(QuarkdownBundle.message("quarkdown.settings.preview.port")) {
                    intTextField().bindIntText(settings.state::previewPort)
                        .applyToComponent { columns = 6 }
                }
                row {
                    checkBox(QuarkdownBundle.message("quarkdown.settings.preview.watch.changes"))
                        .bindSelected(settings.state::watchChanges)
                }
                row {
                    checkBox(QuarkdownBundle.message("quarkdown.settings.preview.autosave"))
                        .bindSelected(settings.state::autoSavePreviewFiles)
                        .comment(QuarkdownBundle.message("quarkdown.settings.preview.autosave.comment"))
                }
            }

            group(QuarkdownBundle.message("quarkdown.settings.documentation")) {
                row {
                    link(QuarkdownBundle.message("quarkdown.settings.documentation.homepage")) {
                        BrowserUtil.browse("https://quarkdown.com/")
                    }
                    link(QuarkdownBundle.message("quarkdown.settings.documentation.wiki")) {
                        BrowserUtil.browse("https://quarkdown.com/wiki")
                    }
                    link(QuarkdownBundle.message("quarkdown.settings.documentation.code.doc")) {
                        BrowserUtil.browse("https://quarkdown.com/docs/")
                    }
                }
            }
        }
    }

    private fun doVersionCheck() {
        var path = homeField?.text.orEmpty()
        if (path.isBlank()) {
            path = QuarkdownPathDetector.detect().orEmpty()
        }
        checkButton?.isEnabled = false
        checkButton?.text = QuarkdownBundle.message("quarkdown.settings.installation.checking")

        // Notify the user of a cached latest version (if any) right away.
        QuarkdownInstaller.cachedLatestVersion()?.let { cached ->
            showCheckResult(
                true,
                QuarkdownBundle.message("quarkdown.settings.installation.latest.cached", displayVersion(cached))
            )
        }

        Thread {
            try {
                val homeDir = File(path)
                if (!homeDir.isDirectory) {
                    SwingUtilities.invokeLater {
                        showCheckResult(
                            false,
                            QuarkdownBundle.message("quarkdown.settings.installation.error.directory", path)
                        )
                        resetCheckButton()
                    }
                    return@Thread
                }

                val executable = resolveExecutable(homeDir)
                if (executable == null) {
                    SwingUtilities.invokeLater {
                        showCheckResult(
                            false,
                            QuarkdownBundle.message("quarkdown.settings.installation.error.executable", path)
                        )
                        resetCheckButton()
                    }
                    return@Thread
                }

                val process = ProcessBuilder(executable.absolutePath, "--version")
                    .redirectErrorStream(true)
                    .start()

                val output = process.inputStream.bufferedReader(Charset.forName("UTF-8")).readText().trim()
                val exitCode = process.waitFor()

                SwingUtilities.invokeLater {
                    try {
                        if (exitCode == 0 && output.isNotBlank()) {
                            val version = extractVersion(output)
                            showCheckResult(
                                true,
                                QuarkdownBundle.message("quarkdown.settings.installation.version", version)
                            )
                        } else {
                            val noOutput = QuarkdownBundle.message("quarkdown.settings.installation.error.no.output")
                            showCheckResult(
                                false,
                                QuarkdownBundle.message(
                                    "quarkdown.settings.installation.error.command",
                                    exitCode,
                                    output.ifBlank { noOutput }
                                )
                            )
                        }
                    } finally {
                        resetCheckButton()
                    }
                }
            } catch (e: Throwable) {
                SwingUtilities.invokeLater {
                    try {
                        showCheckResult(
                            false,
                            QuarkdownBundle.message(
                                "quarkdown.settings.installation.error.generic",
                                e.message ?: e.javaClass.simpleName
                            )
                        )
                    } finally {
                        resetCheckButton()
                    }
                }
            }
        }.apply { isDaemon = true }.start()

        // Asynchronously fetch the latest version so it can be cached for later checks.
        Thread {
            val latest = QuarkdownInstaller.fetchLatestVersion()
            SwingUtilities.invokeLater {
                showLatestVersion(latest)
            }
        }.apply { isDaemon = true }.start()
    }

    /** Shows the latest-version hint next to the install button. */
    private fun showLatestVersion(latest: String?) {
        latestVersionLabel?.let {
            if (latest != null) {
                it.text = QuarkdownBundle.message("quarkdown.settings.installation.latest", displayVersion(latest))
            } else {
                it.text = QuarkdownBundle.message("quarkdown.settings.installation.latest.failed")
            }
            it.isVisible = true
        }
    }

    /**
     * Downloads the latest Quarkdown release into a user-selected directory and
     * configures it as the Quarkdown home.
     */
    private fun doDownloadAndInstall() {
        val descriptor = FileChooserDescriptorFactory.createSingleFolderDescriptor()
            .apply { title = QuarkdownBundle.message("quarkdown.settings.installation.download.choose") }
        val chosen = com.intellij.openapi.fileChooser.FileChooser.chooseFile(descriptor, project, null)
        val targetDir = chosen?.toNioPath()?.toFile() ?: return

        val tagName = QuarkdownInstaller.fetchLatestVersion()
        if (tagName == null) {
            Messages.showErrorDialog(
                project,
                QuarkdownBundle.message("quarkdown.settings.installation.download.version.failed"),
                QuarkdownBundle.message("quarkdown.settings.installation.download")
            )
            return
        }

        val version = displayVersion(tagName)
        installButton?.isEnabled = false
        installButton?.text = QuarkdownBundle.message("quarkdown.settings.installation.downloading")

        ProgressManager.getInstance().run(
            object : Task.Backgroundable(project, QuarkdownBundle.message("quarkdown.settings.installation.download.progress", version)) {
                override fun run(indicator: com.intellij.openapi.progress.ProgressIndicator) {
                    val home = QuarkdownInstaller.downloadAndInstall(tagName, targetDir)
                    SwingUtilities.invokeLater {
                        try {
                            if (home != null && home.isDirectory) {
                                settings.state.quarkdownPath = home.absolutePath
                                homeField?.text = home.absolutePath
                                showCheckResult(
                                    true,
                                    QuarkdownBundle.message(
                                        "quarkdown.settings.installation.download.success",
                                        version,
                                        home.absolutePath
                                    )
                                )
                            } else {
                                showCheckResult(
                                    false,
                                    QuarkdownBundle.message(
                                        "quarkdown.settings.installation.download.failed",
                                        "download or extraction failed"
                                    )
                                )
                            }
                        } finally {
                            installButton?.isEnabled = true
                            installButton?.text = QuarkdownBundle.message("quarkdown.settings.installation.download")
                        }
                    }
                }
            }
        )
    }

    /** Refreshes the visibility/state of the install-related controls. */
    private fun refreshInstallState() {
        val configured = homeField?.text.isNullOrBlank() && QuarkdownPathDetector.detect() == null
        installButton?.isVisible = configured
    }

    private fun resolveExecutable(homeDir: File): File? = QuarkdownCli.findLauncherIn(homeDir)

    private fun extractVersion(output: String): String =
        output.split("\\s+".toRegex()).lastOrNull() ?: output

    private fun showCheckResult(success: Boolean, message: String) {
        checkResultLabel?.let {
            it.icon = if (success) AllIcons.General.InspectionsOK else AllIcons.General.BalloonError
            it.text = message
            it.isVisible = true
        }
    }

    private fun resetCheckButton() {
        checkButton?.isEnabled = true
        checkButton?.text = QuarkdownBundle.message("quarkdown.settings.installation.check")
    }

    override fun disposeUIResources() {
        checkResultLabel = null
        homeField = null
        checkButton = null
        installButton = null
        latestVersionLabel = null
        super.disposeUIResources()
    }
}
