package cc.carm.plugin.intellij.quarkdown.ui.math

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.QuarkdownFileType
import cc.carm.plugin.intellij.quarkdown.action.AuthoringAction
import cc.carm.plugin.intellij.quarkdown.action.authoringTask
import cc.carm.plugin.intellij.quarkdown.action.editorMessage
import cc.carm.plugin.intellij.quarkdown.lang.QuarkdownSource
import cc.carm.plugin.intellij.quarkdown.lang.latex.FormulaIndex
import cc.carm.plugin.intellij.quarkdown.settings.QuarkdownSettings
import cc.carm.plugin.intellij.quarkdown.ui.preview.FormulaImages
import cc.carm.plugin.intellij.quarkdown.ui.preview.JcefSupport
import cc.carm.plugin.intellij.quarkdown.ui.preview.formulaAssetRoot
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.EditorKind
import com.intellij.openapi.editor.colors.EditorColorsListener
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.editor.event.EditorFactoryEvent
import com.intellij.openapi.editor.event.EditorFactoryListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.datatransfer.StringSelection

internal class MathViewGroup : DefaultActionGroup(message("qd.math.title"), true) {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
}

internal abstract class MathToggle(private val inline: Boolean) : AuthoringAction(
    message(if (inline) "qd.math.inline.on" else "qd.math.hover.on"),
) {
    override fun update(e: AnActionEvent) {
        super.update(e)
        val project = e.project ?: return
        val state = QuarkdownSettings.getInstance(project).state
        e.presentation.text = if (inline) message(if (state.inlineMath) "qd.math.inline.off" else "qd.math.inline.on")
            else message(if (state.hoverMath) "qd.math.hover.off" else "qd.math.hover.on")
    }

    override fun perform(project: Project, editor: Editor, file: VirtualFile) {
        val state = QuarkdownSettings.getInstance(project).state
        val enable = !(if (inline) state.inlineMath else state.hoverMath)
        fun apply() {
            if (inline) state.inlineMath = enable else state.hoverMath = enable
            project.service<FormulaPreviews>().update()
        }
        if (!enable) return apply()
        if (!TrustedProjects.isProjectTrusted(project)) return project.editorMessage(message("qd.math.trust"))
        if (!JcefSupport.isAvailable()) return project.editorMessage(message("quarkdown.math.preview.jcef.unavailable"))
        val path = state.quarkdownPath
        project.authoringTask {
            val assets = formulaAssetRoot(path)
            if (project.isDisposed || state.quarkdownPath != path) return@authoringTask
            if (assets == null) project.editorMessage(message("quarkdown.math.preview.assets.missing")) else apply()
        }
    }
}

internal class InlineMathAction : MathToggle(true)
internal class HoverMathAction : MathToggle(false)

internal class CopyFormulaAction : AuthoringAction(message("qd.math.copy")) {
    override fun perform(project: Project, editor: Editor, file: VirtualFile) {
        val offset = editor.caretModel.offset
        val stamp = editor.document.modificationStamp
        val source = editor.document.immutableCharSequence
        project.authoringTask {
            val formula = withContext(Dispatchers.Default) { FormulaIndex(QuarkdownSource(source.toString())).at(offset) }
            if (editor.isDisposed || stamp != editor.document.modificationStamp) return@authoringTask
            if (formula == null) project.editorMessage(message("qd.math.missing"))
            else copyTeX(formula.tex)
        }
    }
}

internal fun copyTeX(tex: String) = CopyPasteManager.getInstance().setContents(StringSelection(tex))

@Service(Service.Level.PROJECT)
internal class FormulaPreviews(private val project: Project, private val scope: CoroutineScope) : Disposable, EditorFactoryListener {
    private val editors = mutableMapOf<Editor, FormulaEditor>()
    private val images = FormulaImages(project, this)

    fun install() {
        EditorFactory.getInstance().addEditorFactoryListener(this, this)
        project.messageBus.connect(this).subscribe(EditorColorsManager.TOPIC, EditorColorsListener { update() })
        update()
    }

    fun update(reset: Boolean = false) {
        EditorFactory.getInstance().allEditors.forEach { attach(it)?.refresh(reset) }
    }

    private fun attach(editor: Editor): FormulaEditor? {
        if (editor.isDisposed || editor.project !== project || editor.editorKind != EditorKind.MAIN_EDITOR ||
            editor.isViewer || FileDocumentManager.getInstance().getFile(editor.document)?.fileType !is QuarkdownFileType) return null
        if (!TrustedProjects.isProjectTrusted(project)) return null
        return editors.getOrPut(editor) {
            FormulaEditor(editor, scope, images, QuarkdownSettings.getInstance(project).state)
                .also { Disposer.register(this, it) }
        }
    }

    override fun editorCreated(event: EditorFactoryEvent) {
        attach(event.editor)?.refresh()
    }

    override fun editorReleased(event: EditorFactoryEvent) {
        editors.remove(event.editor)?.let(Disposer::dispose)
    }

    override fun dispose() = editors.clear()
}
