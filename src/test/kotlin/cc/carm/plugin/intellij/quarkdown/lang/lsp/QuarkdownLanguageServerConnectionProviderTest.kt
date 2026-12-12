package cc.carm.plugin.intellij.quarkdown.lang.lsp

import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import java.io.File

/** Both the original and multiplatform CLI distributions ship the language server. */
internal fun quarkdownLspTestHome(): String? {
    val home = System.getProperty("quarkdown.test.home")
        ?: System.getenv("QUARKDOWN_HOME")
        ?: System.getenv("QUARKDOWN_LSP_HOME")
        ?: return null
    return home.takeIf {
        File(it, "lib/quarkdown-lsp.jar").isFile || File(it, "lib/quarkdown-lsp-jvm.jar").isFile
    }
}

/**
 * Unit tests for the LSP server connection provider — verifies the command line the plugin
 * would launch without starting an actual process (that is covered by
 * [QuarkdownLspServerIntegrationTest]).
 */
class QuarkdownLanguageServerConnectionProviderTest {

    @Test
    fun `resolveJavaExecutable finds the bundled JRE or a system java`() {
        val home = quarkdownLspTestHome()
        if (home == null) {
            Assume.assumeTrue("quarkdown home not configured, skipping", false)
            return
        }
        val java = QuarkdownLanguageServerConnectionProvider.resolveJavaExecutable(home)
        assertTrue("java executable should resolve, got null", java != null)
        assertTrue("java executable must exist", java!!.isFile)
    }
}
