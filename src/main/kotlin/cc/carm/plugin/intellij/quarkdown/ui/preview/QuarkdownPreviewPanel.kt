package cc.carm.plugin.intellij.quarkdown.ui.preview

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle
import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import cc.carm.plugin.intellij.quarkdown.QuarkdownIcons
import cc.carm.plugin.intellij.quarkdown.lang.preview.BuildMessageFilter
import cc.carm.plugin.intellij.quarkdown.lang.preview.QuarkdownPreviewService
import com.intellij.execution.filters.TextConsoleBuilderFactory
import com.intellij.execution.ui.ConsoleViewContentType
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionToolbar
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogBuilder
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.NioFiles
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.handler.CefLoadHandler
import org.cef.network.CefRequest
import java.awt.BorderLayout
import java.awt.Cursor
import java.awt.FlowLayout
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.GridBagLayout
import java.io.File
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JProgressBar
import javax.swing.Timer
import kotlin.math.roundToInt

/**
 * The Quarkdown live-preview panel shown inside the `Quarkdown` tool window.
 *
 * Layout:
 *  - toolbar row: preview actions (start/stop, view, refresh, clean, build, watch) on
 *    the left and a **file selector** (text field + browse button) on the right,
 *  - an indeterminate progress bar (visible while the server starts or the page loads),
 *  - a [JBCefBrowser] rendering `http://localhost:<port>/`,
 *  - a bottom bar: log icon button (left), status label (center) and compact zoom
 *    controls (right). Ctrl+wheel over the preview zooms it.
 */
class QuarkdownPreviewPanel(private val project: Project) : Disposable {

    private val logger = Logger.getInstance(QuarkdownPreviewPanel::class.java)
    private val service = QuarkdownPreviewService.getInstance(project)

    private val root = JPanel(BorderLayout())

    // Probed through JcefSupport: the JCEF classes may be missing from the classpath entirely
    // (since 2026.2 they live in the optional "Web Browser (JCEF)" module), and touching them
    // directly here would throw NoClassDefFoundError while this class is being linked.
    private val browser: JBCefBrowser? = JcefSupport.createBrowser()

    private val sync = browser?.let { PreviewSync(project, it, service) }
    private val syncToggle = JBCheckBox(QuarkdownBundle.message("qd.preview.sync")).apply {
        isSelected = sync?.enabled == true
        toolTipText = QuarkdownBundle.message("qd.preview.sync.hint")
        addActionListener { sync?.enabled = isSelected }
    }

    private val progressBar = JProgressBar().apply {
        isIndeterminate = true
        isVisible = false
    }

    private val statusLabel = PreviewStatusLabel()
    private val browserButton = JButton(QuarkdownBundle.message("quarkdown.preview.builtin.disabled.open.browser")).apply {
        addActionListener { service.openInBrowser() }
    }

    /** Text field + browse button for the previewed file. Empty text = "auto". */
    private val fileField = TextFieldWithBrowseButton()

    private var toolbar: ActionToolbar? = null

    @Volatile
    private var updatingFileField = false

    // Debounce applying the typed path so intermediate keystrokes don't restart the server.
    private val fileApplyDebounce = Timer(400) { applyFileFieldText() }.apply { isRepeats = false }

    // Zoom state (JBCefBrowser.setZoomLevel, 1.0 = 100%).
    @Volatile
    private var zoomLevel = 1.0

    private val zoomLabel = JBLabel("100%").apply {
        border = JBUI.Borders.empty(0, 3)
        foreground = UIUtil.getContextHelpForeground()
    }

    private val zoomControls = createZoomControls()

    /** Container swapped between the embedded browser and the "preview in a browser" prompt. */
    private val contentContainer = JPanel(BorderLayout())

    /** The browser wrapper is created only when JCEF is present. */
    private val browserWrapper: JComponent by lazy { createContent() }

    /** Prompt shown without JCEF or while the built-in preview is disabled in Settings. */
    private val builtinDisabledPanel: JComponent by lazy { createBuiltinDisabledPanel() }

    /** Which component [contentContainer] currently holds; `null` until first populated. */
    private var contentShowsPrompt: Boolean? = null

    private val listener = object : QuarkdownPreviewService.Listener {
        override fun onStateChanged(state: QuarkdownPreviewService.State) {
            updateForState(state)
        }

        override fun onPreviewFileChanged(file: VirtualFile?) {
            updateForFile(file)
        }

        override fun onBusyChanged(busy: Boolean) {
            updateProgressBar()
        }

        override fun onPreviewModeChanged() {
            // Re-render: the built-in preview may have just been enabled/disabled in Settings.
            updateForState(service.state)
        }
    }

    init {
        // Toolbar row + progress bar strip on top, content in the middle, bottom bar at the bottom.
        val north = JPanel(BorderLayout())
        north.add(createToolbarRow(), BorderLayout.NORTH)
        north.add(progressBar, BorderLayout.SOUTH)
        root.add(north, BorderLayout.NORTH)
        root.add(contentContainer, BorderLayout.CENTER)
        root.add(createBottomBar(), BorderLayout.SOUTH)

        val jcefBrowser = browser
        if (jcefBrowser != null) {
            val client = jcefBrowser.jbCefClient
            val cefBrowser = jcefBrowser.cefBrowser
            client.addLoadHandler(object : CefLoadHandler {
                override fun onLoadingStateChange(
                    browser: CefBrowser,
                    isLoading: Boolean,
                    canGoBack: Boolean,
                    canGoForward: Boolean,
                ) {
                    // No-op. Watch-mode auto-refreshes reload the page in JCEF without
                    // restarting the server; the progress bar is driven exclusively by
                    // `service.busy` (see updateProgressBar) so these reloads never make
                    // the preview "jump".
                }

                override fun onLoadStart(
                    browser: CefBrowser,
                    frame: CefFrame,
                    transitionType: CefRequest.TransitionType
                ) = Unit

                override fun onLoadEnd(browser: CefBrowser, frame: CefFrame, httpStatusCode: Int) {
                    if (frame.isMain && httpStatusCode in 200..299) {
                        ApplicationManager.getApplication().invokeLater { sync?.reload() }
                    }
                }

                override fun onLoadError(
                    browser: CefBrowser,
                    frame: CefFrame,
                    errorCode: CefLoadHandler.ErrorCode,
                    errorText: String,
                    failedUrl: String,
                ) {
                    if (frame.isMain && failedUrl.startsWith("http://localhost:") && errorCode != CefLoadHandler.ErrorCode.ERR_ABORTED) {
                        ApplicationManager.getApplication().invokeLater {
                            if (service.state == QuarkdownPreviewService.State.RUNNING) {
                                statusLabel.display(QuarkdownBundle.message(
                                    "quarkdown.preview.status.load.error",
                                    errorText.ifBlank { errorCode.name },
                                ), QuarkdownBundle.message("qd.preview.error"))
                            }
                        }
                    }
                }
            }, cefBrowser)

            // Ctrl + wheel over the preview zooms it (Chromium's built-in gesture is
            // disabled in JCEF, so we implement it ourselves).
            jcefBrowser.component.addMouseWheelListener { e ->
                if (e.isControlDown) {
                    zoomBy(-e.wheelRotation * 0.1)
                    e.consume()
                }
            }
        }

        service.addListener(listener)
        browser?.let { Disposer.register(this, it) }
        sync?.let { Disposer.register(this, it) }
        Disposer.register(this) { service.removeListener(listener) }

        updateForState(service.state)
        updateForFile(service.previewFile)
        updateProgressBar()
    }

    /** The top-level component to embed into the tool window. */
    val component: JComponent get() = root

    // ------------------------------------------------------------------
    // UI construction
    // ------------------------------------------------------------------

    private fun createToolbarRow(): JComponent {
        val layout = BorderLayout()
        val panel = JPanel(layout)
        val selector = createFileSelector()
        panel.add(createToolbar(), BorderLayout.WEST)
        panel.add(selector, BorderLayout.CENTER)
        panel.addComponentListener(object : ComponentAdapter() {
            override fun componentResized(e: ComponentEvent) {
                val position = if (panel.width < JBUI.scale(440)) BorderLayout.SOUTH else BorderLayout.CENTER
                if (layout.getConstraints(selector) == position) return
                // Reflow without detaching the text field or losing its caret.
                layout.removeLayoutComponent(selector)
                layout.addLayoutComponent(selector, position)
                panel.revalidate()
                panel.repaint()
            }
        })
        return panel
    }

    private fun createToolbar(): JComponent {
        val actionManager = ActionManager.getInstance()
        val group = actionManager.getAction(PREVIEW_ACTIONS_ID) as? ActionGroup
            ?: run {
                logger.warn("Preview actions group not found: $PREVIEW_ACTIONS_ID")
                return JPanel()
            }
        toolbar = actionManager.createActionToolbar("QuarkdownPreviewToolbar", group, true)
        toolbar?.targetComponent = root
        return toolbar?.component ?: JPanel()
    }

    private fun createFileSelector(): JComponent {
        val label = JBLabel(QuarkdownBundle.message("quarkdown.preview.file.selector"))
        label.border = JBUI.Borders.empty(0, 4)
        label.labelFor = fileField.textField

        val descriptor = FileChooserDescriptorFactory.singleFile()
            .withExtensionFilter(QuarkdownFileType.INSTANCE)
            .withTitle(QuarkdownBundle.message("quarkdown.preview.file.selector.browse"))
        fileField.apply {
            textField.columns = 30
            preferredSize = JBUI.size(300, 28)
            maximumSize = JBUI.size(340, 28)
            (textField as? JBTextField)?.emptyText?.text = autoFileText()
            val application = ApplicationManager.getApplication()
            if (!application.isUnitTestMode && !application.isHeadlessEnvironment) {
                FileChooserFactory.getInstance()?.installFileCompletion(
                    textField, descriptor, true, this@QuarkdownPreviewPanel,
                )
            }
            addActionListener {
                applyFileFieldText()
                FileChooser.chooseFile(descriptor, project, textField, initialBrowseFile()) { chosenFile ->
                    text = chosenFile.presentableUrl
                }
            }
            textField.document.addDocumentListener(object : javax.swing.event.DocumentListener {
                override fun insertUpdate(e: javax.swing.event.DocumentEvent) = scheduleFileApply()
                override fun removeUpdate(e: javax.swing.event.DocumentEvent) = scheduleFileApply()
                override fun changedUpdate(e: javax.swing.event.DocumentEvent) = scheduleFileApply()
            })
        }

        val panel = JPanel(BorderLayout())
        panel.border = JBUI.Borders.empty(0, 4, 0, 8)
        panel.add(label, BorderLayout.WEST)
        panel.add(fileField, BorderLayout.CENTER)
        return panel
    }

    private fun initialBrowseFile(): VirtualFile? {
        val fileSystem = LocalFileSystem.getInstance()
        var path = NioFiles.toPath(fileField.textField.text.trim())?.takeIf { it.isAbsolute }
        while (path != null) {
            fileSystem.findFileByNioFile(path)?.let { return it }
            path = path.parent
        }
        return project.basePath?.let(fileSystem::findFileByPath)
    }

    private fun createContent(): JComponent = JPanel(BorderLayout()).apply {
        browser?.let { add(it.component, BorderLayout.CENTER) }
    }

    private fun createBuiltinDisabledPanel(): JComponent {
        val unavailable = browser == null
        val title = if (unavailable) "qd.preview.missing" else "quarkdown.preview.builtin.disabled.message"
        val column = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
        }
        fun row(component: JComponent) {
            if (column.componentCount > 0) column.add(Box.createVerticalStrut(JBUI.scale(10)))
            component.alignmentX = JComponent.CENTER_ALIGNMENT
            column.add(component)
        }
        row(JBLabel(QuarkdownBundle.message(title)))
        if (unavailable) {
            row(JBLabel(QuarkdownBundle.message("qd.preview.missing.hint")).apply {
                foreground = UIUtil.getContextHelpForeground()
            })
        }
        row(browserButton)
        if (!unavailable) {
            row(JButton(QuarkdownBundle.message("quarkdown.preview.builtin.disabled.enable")).apply {
                addActionListener { service.setBuiltinPreviewDisabled(false) }
            })
        }
        return JPanel(GridBagLayout()).apply {
            isOpaque = false
            add(column)
        }
    }

    /**
     * Swaps the center content between the embedded JCEF browser and the "preview in a
     * browser" prompt, based on the "Do not use the built-in preview browser" setting.
     */
    private fun updateBuiltinPreviewMode() {
        val showPrompt = browser == null || service.builtinPreviewDisabled
        if (contentShowsPrompt == showPrompt) return
        contentShowsPrompt = showPrompt
        contentContainer.removeAll()
        contentContainer.add(if (showPrompt) builtinDisabledPanel else browserWrapper, BorderLayout.CENTER)
        contentContainer.revalidate()
        contentContainer.repaint()
    }

    private fun createBottomBar(): JComponent {
        val bar = JPanel(BorderLayout())
        bar.border = JBUI.Borders.empty(2, 0)
        bar.add(JPanel(FlowLayout(FlowLayout.LEFT, 2, 0)).apply {
            add(createLogButton())
            add(syncToggle)
        }, BorderLayout.WEST)
        bar.add(statusLabel, BorderLayout.CENTER)
        bar.add(zoomControls, BorderLayout.EAST)
        return bar
    }

    private fun createLogButton(): JButton = JButton(QuarkdownIcons.PREVIEW_LOG).apply {
        toolTipText = QuarkdownBundle.message("quarkdown.preview.view.log")
        preferredSize = JBUI.size(30, 28)
        isContentAreaFilled = false
        accessibleContext.accessibleName = toolTipText
        border = JBUI.Borders.empty(2, 2, 2, 6)
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        addActionListener { showFullLog() }
    }

    private fun createZoomControls(): JComponent {
        val panel = JPanel(FlowLayout(FlowLayout.RIGHT, 0, 0))
        panel.add(createSeparator())
        panel.add(createZoomButton(QuarkdownIcons.PREVIEW_ZOOM_OUT, QuarkdownBundle.message("quarkdown.preview.zoom.out")) { zoomBy(-0.1) })
        panel.add(zoomLabel)
        panel.add(createZoomButton(QuarkdownIcons.PREVIEW_ZOOM_IN, QuarkdownBundle.message("quarkdown.preview.zoom.in")) { zoomBy(0.1) })
        panel.add(createZoomButton(QuarkdownIcons.PREVIEW_ZOOM_RESET, QuarkdownBundle.message("quarkdown.preview.zoom.reset")) { setZoom(1.0) })
        return panel
    }

    private fun createSeparator(): JComponent =
        JBLabel("|").apply {
            border = JBUI.Borders.empty(0, 3)
            foreground = UIUtil.getContextHelpForeground()
        }

    private fun createZoomButton(icon: Icon, tooltip: String, action: () -> Unit): JButton =
        JButton(icon).apply {
            this.toolTipText = tooltip
            preferredSize = JBUI.size(30, 28)
            isContentAreaFilled = false
            accessibleContext.accessibleName = tooltip
            border = JBUI.Borders.empty(2, 1)
            addActionListener { action() }
        }

    // ------------------------------------------------------------------
    // File selector
    // ------------------------------------------------------------------

    private fun scheduleFileApply() {
        if (updatingFileField) return
        fileApplyDebounce.restart()
    }

    private fun applyFileFieldText() {
        if (updatingFileField) return
        val text = fileField.text.trim()
        if (text.isEmpty()) {
            // Empty = "auto" (follow the active editor); the hint shows the current file.
            service.setSelectedFile(null)
            renderStatus(service.state)
            return
        }
        val file = resolveQdFile(text)
        if (file == null) {
            statusLabel.display(QuarkdownBundle.message("quarkdown.preview.file.selector.invalid", text),
                QuarkdownBundle.message("qd.preview.invalid"))
            return
        }
        service.setSelectedFile(file)
        renderStatus(service.state)
    }

    private fun resolveQdFile(text: String): VirtualFile? {
        var f = File(text)
        if (!f.isAbsolute) {
            val base = project.basePath
            f = if (base != null) File(base, text) else f
        }
        if (!f.isFile) return null
        val vf = LocalFileSystem.getInstance().findFileByIoFile(f) ?: return null
        return vf.takeIf { it.fileType == QuarkdownFileType.INSTANCE }
    }

    private fun autoFileText(): String {
        val current = service.previewFile
        return if (current == null) {
            QuarkdownBundle.message("quarkdown.preview.file.selector.auto")
        } else {
            QuarkdownBundle.message("quarkdown.preview.file.selector.auto.file", current.name)
        }
    }

    // ------------------------------------------------------------------
    // Zoom
    // ------------------------------------------------------------------

    private fun zoomBy(delta: Double) = setZoom(zoomLevel + delta)

    private fun setZoom(level: Double) {
        zoomLevel = level.coerceIn(0.25, 4.0)
        browser?.setZoomLevel(zoomLevel)
        zoomLabel.text = "${(zoomLevel * 100).roundToInt()}%"
    }

    // ------------------------------------------------------------------
    // Log dialog
    // ------------------------------------------------------------------

    private fun showFullLog() {
        val log = service.fullLogText().ifBlank { QuarkdownBundle.message("quarkdown.preview.view.log.empty") }
        val builder = DialogBuilder(project)
        builder.setTitle(QuarkdownBundle.message("quarkdown.preview.view.log.title"))
        val console = TextConsoleBuilderFactory.getInstance().createBuilder(project).apply {
            setViewer(true)
            service.previewFile?.let { addFilter(BuildMessageFilter(project, it.path)) }
        }.console
        builder.addDisposable(console)
        val tools = ActionManager.getInstance().createActionToolbar(
            "QuarkdownPreviewLog", DefaultActionGroup(*console.createConsoleActions()), true)
        tools.targetComponent = console.component
        builder.setCenterPanel(JPanel(BorderLayout()).apply {
            preferredSize = JBUI.size(760, 420)
            add(tools.component, BorderLayout.NORTH)
            add(console.component)
        })
        builder.addOkAction()
        console.print(log + "\n", ConsoleViewContentType.NORMAL_OUTPUT)
        builder.showNotModal()
    }

    // ------------------------------------------------------------------
    // State rendering
    // ------------------------------------------------------------------

    private fun renderStatus(state: QuarkdownPreviewService.State): String {
        val text = when (state) {
            QuarkdownPreviewService.State.STOPPED ->
                if (service.previewFile == null) {
                    QuarkdownBundle.message("quarkdown.preview.status.no.file")
                } else {
                    QuarkdownBundle.message("quarkdown.preview.status.stopped")
                }

            QuarkdownPreviewService.State.STARTING ->
                QuarkdownBundle.message("quarkdown.preview.status.starting", service.port.toString())

            QuarkdownPreviewService.State.RUNNING ->
                QuarkdownBundle.message("quarkdown.preview.status.running", service.port.toString())

            QuarkdownPreviewService.State.ERROR ->
                service.lastError ?: QuarkdownBundle.message("quarkdown.preview.status.error.generic")
        }
        val port = service.port.toString()
        when (state) {
            QuarkdownPreviewService.State.RUNNING -> statusLabel.display(
                text, QuarkdownBundle.message("qd.preview.running", port), "localhost:$port", port)
            QuarkdownPreviewService.State.STARTING -> statusLabel.display(text, QuarkdownBundle.message("qd.preview.starting"))
            QuarkdownPreviewService.State.ERROR -> statusLabel.display(text, QuarkdownBundle.message("qd.preview.error"))
            QuarkdownPreviewService.State.STOPPED -> statusLabel.display(text,
                QuarkdownBundle.message(if (service.previewFile == null) "qd.preview.empty" else "qd.preview.stopped"))
        }
        return text
    }

    private fun updateForState(state: QuarkdownPreviewService.State) {
        val text = renderStatus(state)
        val embedded = sync != null && !service.builtinPreviewDisabled
        syncToggle.isVisible = embedded
        zoomControls.isVisible = embedded
        if (state != QuarkdownPreviewService.State.RUNNING || service.builtinPreviewDisabled) sync?.reload()

        updateBuiltinPreviewMode()

        // While the built-in preview is disabled the panel shows the prompt, so there is no
        // need to load the page into the (hidden) embedded browser.
        val b = browser
        if (b != null && !service.builtinPreviewDisabled) {
            when (state) {
                QuarkdownPreviewService.State.STOPPED -> b.loadHTML(placeholderHtml(text))
                QuarkdownPreviewService.State.STARTING -> b.loadHTML(startingHtml(service.port))
                QuarkdownPreviewService.State.RUNNING -> b.loadURL(service.viewUrl())
                QuarkdownPreviewService.State.ERROR -> b.loadHTML(placeholderHtml(text))
            }
        }
        toolbar?.updateActionsAsync()
    }

    private fun updateForFile(file: VirtualFile?) {
        updatingFileField = true
        try {
            val pinned = service.pinnedFile
            fileField.text = pinned?.path ?: ""
            (fileField.textField as? JBTextField)?.emptyText?.text = autoFileText()
        } finally {
            updatingFileField = false
        }
        fileField.textField.toolTipText = file?.presentableUrl ?: autoFileText()
        browserButton.isEnabled = file != null
        renderStatus(service.state)
        toolbar?.updateActionsAsync()
    }

    private fun updateProgressBar() {
        // Only the server-level busy state drives the bar. Watch-mode auto-refreshes
        // reload the page in JCEF without restarting the server; showing the bar for
        // every such reload made the top of the preview flash blue and the layout jump.
        progressBar.isVisible = service.busy
    }

    // ------------------------------------------------------------------
    // HTML helpers
    // ------------------------------------------------------------------

    /** Renders a friendly centered placeholder inside the browser. */
    private fun placeholderHtml(message: String): String = """
        <!DOCTYPE html>
        <html lang="en">
        <head>
          <meta charset="UTF-8">
          <style>
            html, body { height: 100%; margin: 0; }
            body {
              display: flex; align-items: center; justify-content: center;
              font-family: system-ui, -apple-system, 'Segoe UI', sans-serif;
              background: transparent; color: #9aa0a6;
            }
            p { max-width: 30em; text-align: center; line-height: 1.6; }
          </style>
        </head>
        <body><p>${escapeHtml(message)}</p></body>
        </html>
    """.trimIndent()

    /** Renders a spinner + "starting…" page while the preview server boots. */
    private fun startingHtml(port: Int): String = """
        <!DOCTYPE html>
        <html lang="en">
        <head>
          <meta charset="UTF-8">
          <style>
            html, body { height: 100%; margin: 0; }
            body {
              display: flex; flex-direction: column; align-items: center; justify-content: center;
              font-family: system-ui, -apple-system, 'Segoe UI', sans-serif;
              background: transparent; color: #9aa0a6; gap: 14px;
            }
            .spinner {
              width: 28px; height: 28px;
              border: 3px solid rgba(154, 160, 166, 0.25);
              border-top-color: #4c8bf5;
              border-radius: 50%;
              animation: spin 0.9s linear infinite;
            }
            @keyframes spin { to { transform: rotate(360deg); } }
            p { margin: 0; text-align: center; line-height: 1.5; }
          </style>
        </head>
        <body>
          <div class="spinner"></div>
          <p>${escapeHtml(QuarkdownBundle.message("quarkdown.preview.status.starting", port.toString()))}</p>
        </body>
        </html>
    """.trimIndent()

    private fun escapeHtml(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")

    override fun dispose() {
        fileApplyDebounce.stop()
        service.removeListener(listener)
    }

    companion object {
        private const val PREVIEW_ACTIONS_ID = "Quarkdown.PreviewActions"
    }
}
