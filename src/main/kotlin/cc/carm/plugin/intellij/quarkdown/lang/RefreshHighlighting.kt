package cc.carm.plugin.intellij.quarkdown.lang

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.openapi.application.ApplicationManager
import com.intellij.psi.PsiFile
import java.lang.reflect.InvocationTargetException

/** From 2026.2 the per-file restart takes a reason. The 2025.2 SDK only provides the old overload. */
internal fun refreshHighlighting(file: PsiFile, reason: String) {
    // Asynchronous passes can hold on to Windows fixture files beyond teardown.
    if (ApplicationManager.getApplication().isUnitTestMode || !file.isValid) return
    val daemon = DaemonCodeAnalyzer.getInstance(file.project)
    val method = perFileRestart ?: return
    try {
        if (method.parameterCount == 2) method.invoke(daemon, file, reason)
        else method.invoke(daemon, file)
    } catch (e: InvocationTargetException) {
        throw e.targetException
    }
}

private val perFileRestart by lazy {
    DaemonCodeAnalyzer::class.java.methods.filter {
        it.name == "restart" && it.parameterTypes.firstOrNull() == PsiFile::class.java &&
            (it.parameterCount == 1 || it.parameterCount == 2 && it.parameterTypes[1].isAssignableFrom(String::class.java))
    }.maxByOrNull { it.parameterCount }
}
