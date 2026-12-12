package cc.carm.plugin.intellij.quarkdown

import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.redhat.devtools.lsp4ij.LanguageServersRegistry

/** Editor fixtures are local. The separate integration suite starts the real CLI explicitly. */
abstract class QuarkdownEditorTestCase : BasePlatformTestCase() {
    override fun setUp() {
        super.setUp()
        disableFixtureServer(project, testRootDisposable)
    }
}

internal fun disableFixtureServer(project: Project, disposable: Disposable) {
    val server = LanguageServersRegistry.getInstance().getServerDefinition("quarkdownLspServer") ?: return
    if (server.isEnabled(project)) {
        server.setEnabled(false, project)
        Disposer.register(disposable) { server.setEnabled(true, project) }
    }
}
