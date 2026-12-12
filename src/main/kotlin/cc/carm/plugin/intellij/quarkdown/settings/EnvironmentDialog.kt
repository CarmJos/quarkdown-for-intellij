package cc.carm.plugin.intellij.quarkdown.settings

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.action.authoringTask
import cc.carm.plugin.intellij.quarkdown.lang.lsp.QuarkdownLspServerManager
import com.intellij.icons.AllIcons
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.ColorUtil
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import net.miginfocom.swing.MigLayout
import java.awt.Font
import java.awt.datatransfer.StringSelection
import javax.swing.Action
import javax.swing.JButton
import javax.swing.JPanel

internal class CheckEnvironmentAction : DumbAwareAction(message("qd.env.action")) {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) { e.presentation.isEnabledAndVisible = e.project != null }
    override fun actionPerformed(e: AnActionEvent) {
        e.project?.let { EnvironmentDialog(it).show() }
    }
}

private class EnvironmentDialog(private val project: Project) : DialogWrapper(project, true, IdeModalityType.MODELESS) {
    private val status = JBLabel().apply { font = font.deriveFont(Font.BOLD, font.size2D + JBUI.scale(2)) }
    private val rows = JPanel(MigLayout("insets 12, fillx, wrap 2", "[]10[grow,fill]"))
    private val check = JButton(message("qd.env.refresh"))
    private val copy = JButton(message("qd.env.copy"))
    private val settings = JButton(message("qd.env.settings"))
    private val restart = JButton(message("qd.env.restart"))
    private var job: Job? = null
    private var results = emptyList<EnvironmentRow>()

    init {
        title = message("qd.env.title")
        setOKButtonText(message("qd.env.close"))
        check.addActionListener { inspect() }
        copy.addActionListener {
            val report = EnvironmentReport.asText(results, project.basePath, System.getProperty("user.home"))
            CopyPasteManager.getInstance().setContents(StringSelection(report))
            copy.text = message("qd.env.copied")
        }
        settings.addActionListener {
            ShowSettingsUtil.getInstance().showSettingsDialog(project, QuarkdownSettingsConfigurable::class.java)
            inspect()
        }
        restart.addActionListener {
            if (TrustedProjects.isProjectTrusted(project)) {
                QuarkdownLspServerManager.getInstance(project).restart()
                inspect(1200)
            }
        }
        init()
        isResizable = true
        inspect()
    }

    override fun createActions(): Array<Action> = arrayOf(okAction)
    override fun createCenterPanel() = JPanel(MigLayout("insets 0, fill, wrap 3", "[][][grow,fill]")).apply {
        add(status, "span 2, growx")
        add(check, "align right, grow 0")
        add(JBScrollPane(rows), "span 3, grow, push, width 370:550, height 220:415, gaptop 6, gapbottom 4")
        add(settings)
        add(restart)
        add(copy, "align right, grow 0")
    }

    private fun inspect(wait: Long = 0) {
        job?.cancel()
        status.text = message("qd.env.scanning")
        copy.text = message("qd.env.copy")
        check.isEnabled = false
        restart.isEnabled = false
        copy.isEnabled = false
        job = project.authoringTask {
            delay(wait)
            try {
                results = withContext(Dispatchers.IO) { EnvironmentReport.inspect(project) }
                if (isDisposed) return@authoringTask
                display()
            } catch (e: Exception) {
                if (e is CancellationException || e is ProcessCanceledException) throw e
                Logger.getInstance(EnvironmentDialog::class.java).warn("Unable to check the environment", e)
                status.text = message("qd.env.fail")
            } finally {
                if (!isDisposed) check.isEnabled = true
            }
        }
    }

    private fun display() {
        status.text = message("qd.env.summary", results.count { it.status == Readiness.READY }, results.size)
        copy.isEnabled = true
        restart.isEnabled = TrustedProjects.isProjectTrusted(project)
        rows.removeAll()
        for ((i, item) in results.withIndex()) {
            val icon = when (item.status) {
                Readiness.READY -> AllIcons.General.InspectionsOK
                Readiness.CHECK -> AllIcons.General.Warning
                Readiness.UNAVAILABLE -> AllIcons.General.Error
            }
            rows.add(JBLabel(icon), "aligny top" + if (i > 0) ", gaptop 10" else "")
            rows.add(JBLabel(item.name).apply { font = font.deriveFont(Font.BOLD) }, if (i > 0) "gaptop 10" else "")
            rows.add(JBTextArea(item.summary).apply {
                isOpaque = false
                isEditable = false
                lineWrap = true
                wrapStyleWord = true
                font = status.font.deriveFont(Font.PLAIN, status.font.size2D - JBUI.scale(2))
            }, "skip, width 0:420, growx")
            if (!item.location.isNullOrBlank()) {
                rows.add(JBLabel(item.location).apply {
                    putClientProperty("html.disable", true)
                    toolTipText = item.location
                    foreground = ColorUtil.mix(rows.background, foreground, 0.8)
                }, "skip, width 0:420")
            }
        }
        rows.revalidate()
        rows.repaint()
    }

    override fun dispose() {
        job?.cancel()
        super.dispose()
    }
}
