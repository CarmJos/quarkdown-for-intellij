package cc.carm.plugin.intellij.quarkdown

import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.redhat.devtools.lsp4ij.LanguageServersRegistry

/** Editor fixtures are local. The separate integration suite starts the real CLI explicitly. */
abstract class QuarkdownEditorTestCase : BasePlatformTestCase() {
    override fun setUp() {
        super.setUp()
        val server = LanguageServersRegistry.getInstance().getServerDefinition("quarkdownLspServer") ?: return
        val testProject = project
        if (server.isEnabled(testProject)) {
            server.setEnabled(false, testProject)
            Disposer.register(testRootDisposable) { server.setEnabled(true, testProject) }
        }
    }
}
