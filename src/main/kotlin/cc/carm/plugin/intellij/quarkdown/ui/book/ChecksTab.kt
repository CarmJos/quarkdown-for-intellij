package cc.carm.plugin.intellij.quarkdown.ui.book

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.action.editorMessage
import cc.carm.plugin.intellij.quarkdown.book.Check
import cc.carm.plugin.intellij.quarkdown.book.CheckEdits
import cc.carm.plugin.intellij.quarkdown.book.Finding
import cc.carm.plugin.intellij.quarkdown.book.Level
import cc.carm.plugin.intellij.quarkdown.lang.format.SourceChange
import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ui.SearchTextField
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextArea
import net.miginfocom.swing.MigLayout
import java.awt.BorderLayout
import javax.swing.JButton
import javax.swing.JPanel

internal class ChecksTab(project: Project, reader: BookReportReader) : ReportTab(project, message("qd.check.title"), reader) {
    private val summary = JBLabel()
    private val search = SearchTextField(false)
    private val severity = ComboBox(arrayOf(message("qd.check.all"), message("qd.check.errors"),
        message("qd.check.warnings"), message("qd.check.notes")))
    private val navigate = JButton(message("qd.check.go"))
    private val repair = JButton()
    private val description = JBTextArea(3, 10).apply {
        isEditable = false
        isOpaque = false
        wrapStyleWord = true
        lineWrap = true
        font = summary.font
    }
    private val findings = BookList<Finding> { issue ->
        val location = report?.location(issue.path, issue.offset).orEmpty()
        val detail = listOf(location, issue.detail.take(140)).filter(String::isNotBlank).distinct().joinToString("   ·   ")
        val icon = when (issue.check.level) {
            Level.ERROR -> AllIcons.General.Error
            Level.WARNING -> AllIcons.General.Warning
            Level.NOTE -> AllIcons.General.Information
        }
        BookRow(message(issue.check.key), detail, icon)
    }

    init {
        add(JPanel(MigLayout("insets 8 10 5 10, fillx, wrap 2", "[grow,fill][]")).apply {
            add(summary, "width 0:210")
            add(toolbar("QuarkdownBookChecks", bookAction(message("qd.outline.refresh"), AllIcons.Actions.Refresh) {
                books.refresh()
            }), "align right")
            add(search, "width 50:160")
            add(severity, "width 70:110")
        }, BorderLayout.NORTH)
        add(findings.pane)
        add(JPanel(MigLayout("insets 10, fillx, wrap 2", "[][grow]")).apply {
            add(description, "span 2, width 0:260, growx, height 46:58:76")
            add(navigate)
            add(repair, "width 60:pref, align right")
        }, BorderLayout.SOUTH)
        search.textEditor.emptyText.text = message("qd.check.search")
        search.textEditor.onTextChanged { populate() }
        search.textEditor.navigateList(findings)
        severity.addActionListener { populate() }
        findings.onOpen { go(it.path, it.offset) }
        findings.addListSelectionListener { if (!it.valueIsAdjusting) updateActions() }
        navigate.addActionListener { findings.selectedValue?.let { go(it.path, it.offset) } }
        repair.addActionListener { fix() }
        populate()
    }

    override fun populate() {
        val issues = report?.findings.orEmpty()
        val counts = issues.groupingBy { it.check.level }.eachCount()
        val level = Level.entries.getOrNull(severity.selectedIndex - 1)
        val query = search.text.trim()
        val matches = issues.filter {
            (level == null || level == it.check.level) && (query.isBlank() || it.detail.contains(query, true) ||
                it.path.substringAfterLast('/').contains(query, true) || message(it.check.key).contains(query, true))
        }
        summary.text = message("qd.check.count", counts[Level.ERROR] ?: 0, counts[Level.WARNING] ?: 0, counts[Level.NOTE] ?: 0)
        summary.toolTipText = summary.text
        findings.emptyText.text = when {
            view.main == null -> message("qd.outline.empty")
            report == null -> message("qd.check.wait")
            issues.isEmpty() -> message("qd.check.clean")
            else -> message("qd.outline.noMatches")
        }
        findings.replace(matches) { a, b -> a.check == b.check && a.path == b.path && a.offset == b.offset }
        updateActions()
    }

    private fun updateActions() {
        val item = findings.selectedValue
        navigate.isEnabled = item != null && item.check != Check.PARTIAL
        val action = when (item?.check) {
            Check.INVISIBLE -> "qd.check.remove"
            Check.HEADING_JUMP -> "qd.check.adjust"
            Check.MISSING_FILE -> "qd.asset.relink"
            Check.MISSING_ID, Check.MISSING_CITE, Check.FRAGMENT -> "qd.check.pick"
            Check.EMPTY_HEADING, Check.DUPLICATE_ID, Check.IMAGE_DESCRIPTION, Check.IMAGE_CAPTION -> "qd.check.edit"
            else -> null
        }
        repair.isVisible = action != null
        if (action != null) repair.text = message(action)
        description.text = if (item == null) "" else message(item.check.key + ".help") +
            item.detail.takeIf { it.isNotBlank() }?.let { "\n$it" }.orEmpty()
        description.caretPosition = 0
        description.toolTipText = description.text.takeIf(String::isNotEmpty)?.let {
            "<html>${escapeMarkup(it).replace("\n", "<br>")}</html>"
        }
        revalidate()
    }

    private fun fix() {
        val item = findings.selectedValue ?: return
        val report = report ?: return
        val page = report.source.graph.pages[item.path] ?: return
        item.fix?.let { applyEdit(page, it); return }
        when (item.check) {
            Check.MISSING_FILE -> item.link?.let { relink(page, it) }
            Check.MISSING_ID, Check.MISSING_CITE, Check.FRAGMENT -> {
                val options = when (item.check) {
                    Check.MISSING_ID -> report.labels
                    Check.MISSING_CITE -> report.source.snapshot.entries(page.path).map { it.key }.distinct()
                    else -> {
                        val target = item.link?.target(page.path)
                        val pages = if (item.link?.path.isNullOrEmpty()) report.source.chapters
                            else listOfNotNull(report.source.graph.pages[target])
                        pages.flatMap { it.outline }.map { it.anchor }.filter(String::isNotBlank).distinct()
                    }
                }
                if (options.isEmpty()) return project.editorMessage(message("qd.check.none"))
                JBPopupFactory.getInstance().createPopupChooserBuilder(options)
                    .setTitle(message("qd.check.pickTitle"))
                    .setNamerForFiltering { it }
                    .setItemChosenCallback {
                        applyEdit(page, SourceChange(item.offset, item.offset + item.detail.length, it))
                    }.createPopup().showUnderneathOf(repair)
            }
            else -> {
                val value = Messages.showInputDialog(project, message(item.check.key + ".help"),
                    message(item.check.key), null, item.detail.takeIf { item.check == Check.DUPLICATE_ID }, null) ?: return
                val change = CheckEdits.text(page, item, value)
                if (change == null || item.check == Check.DUPLICATE_ID && report.labels.any { it.equals(change.value, true) }) {
                    return project.editorMessage(message("qd.check.invalid"))
                }
                applyEdit(page, change)
            }
        }
    }
}
