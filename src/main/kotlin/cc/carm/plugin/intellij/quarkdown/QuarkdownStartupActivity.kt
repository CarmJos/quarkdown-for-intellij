package cc.carm.plugin.intellij.quarkdown

import cc.carm.plugin.intellij.quarkdown.lang.lsp.QuarkdownLspServerManager
import cc.carm.plugin.intellij.quarkdown.lang.table.QuarkdownTableEditorProvider
import cc.carm.plugin.intellij.quarkdown.settings.QuarkdownPathDetector
import cc.carm.plugin.intellij.quarkdown.settings.QuarkdownSettings
import cc.carm.plugin.intellij.quarkdown.ui.floating.FloatingToolbarCustomizer
import cc.carm.plugin.intellij.quarkdown.ui.math.FormulaPreviews
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class QuarkdownStartupActivity : ProjectActivity {

    private val logger = Logger.getInstance(QuarkdownStartupActivity::class.java)

    override suspend fun execute(project: Project) {
        // Completion/typed-handler extensions are declared declaratively in plugin.xml
        // and must NOT be registered programmatically (a manually constructed EP has a
        // null plugin descriptor, which crashes the IDE). No bootstrapping is needed here.

        // Install the floating formatting toolbar via the public EditorFactoryListener API
        // (replaces the internal TextEditorCustomizer extension point).
        FloatingToolbarCustomizer.install()
        withContext(Dispatchers.EDT) {
            project.service<QuarkdownTableEditorProvider>().install()
            project.service<FormulaPreviews>().install()
        }

        val settings = QuarkdownSettings.getInstance(project)
        val path = settings.state.quarkdownPath

        // The official Quarkdown Language Server is launched lazily when a .qd file is
        // opened by LSP4IJ (see QuarkdownLanguageServerFactory); the startup activity only
        // persists the detected installation path so the LSP connection provider can find it.
        if (path.isNullOrEmpty()) {
            val detected = QuarkdownPathDetector.detect()
            if (detected != null) {
                logger.info("Auto-detected Quarkdown at: $detected")
                settings.state.quarkdownPath = detected
            }
        } else if (QuarkdownPathDetector.resolveHome(path) == null) {
            // The stored path does not point at a valid installation (e.g. it was moved
            // or uninstalled). Replace it with an auto-detected home so the LSP server
            // does not fail to start on the next IDE launch.
            val detected = QuarkdownPathDetector.detect()
            if (detected != null) {
                logger.warn("Replacing invalid Quarkdown path '$path' with auto-detected home: $detected")
                settings.state.quarkdownPath = detected
            } else {
                logger.warn("Configured Quarkdown path '$path' is invalid and no installation could be auto-detected")
            }
        } else {
            logger.info("Using existing Quarkdown path: $path")
        }

        // Activate the LSP lifecycle watcher: it retries a crashed/failed language server
        // and restarts it whenever the Quarkdown home path changes. Lifecycle events are
        // delivered through the connection provider's unexpected-stop handler and the
        // LSP4IJ language client (see QuarkdownLspServerManager).
        QuarkdownLspServerManager.getInstance(project)
    }
}
