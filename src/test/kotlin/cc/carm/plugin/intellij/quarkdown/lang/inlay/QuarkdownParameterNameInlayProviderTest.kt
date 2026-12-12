package cc.carm.plugin.intellij.quarkdown.lang.inlay

import cc.carm.plugin.intellij.quarkdown.disableFixtureServer
import cc.carm.plugin.intellij.quarkdown.lang.function.QuarkdownCallParser
import cc.carm.plugin.intellij.quarkdown.lang.lsp.QuarkdownLspFunctionSignatureCache
import com.intellij.codeInsight.hints.declarative.DeclarativeInlayHintsSettings
import com.intellij.openapi.application.WriteAction
import com.intellij.testFramework.utils.inlays.declarative.DeclarativeInlayHintsProviderTestCase

class QuarkdownParameterNameInlayProviderTest : DeclarativeInlayHintsProviderTestCase() {

    private val provider = QuarkdownParameterNameInlayProvider()
    private val cache get() = QuarkdownLspFunctionSignatureCache.getInstance(project)

    override fun setUp() {
        super.setUp()
        disableFixtureServer(project, testRootDisposable)
        cache.seedSignature("multiply", listOf("a", "by"))
        cache.seedSignature("docauthor", listOf("author"))
        cache.seedSignature("pageformat", listOf("side", "pages", "size", "orientation", "width", "height", "margin"))
    }

    fun `test positional args get parameter name inlays`() {
        doTestProvider("c.qd", ".multiply /*<# a: #>*/{6} by:{3}", provider)
    }

    fun `test docauthor positional arg gets author inlay`() {
        doTestProvider("c.qd", ".docauthor /*<# author: #>*/{CarmJos}", provider)
    }

    fun `test first positional arg maps to first parameter`() {
        doTestProvider("c.qd", ".pageformat /*<# side: #>*/{a4}", provider)
    }

    fun `test named args skip positional slots`() {
        doTestProvider("c.qd", ".multiply by:{3} /*<# a: #>*/{6}", provider)
    }

    fun `test provider annotates chained arguments and ignores code examples`() {
        cache.seedSignature("sum", listOf("a", "b"))
        doTestProvider("c.qd", "`.multiply {3} {4}`\n.sum /*<# a: #>*/{2} /*<# b: #>*/{3}::multiply /*<# by: #>*/{4}", provider)
    }

    fun `test chained value reserves the first parameter`() {
        val prefix = ".sum {10} {5}::multiply "
        val call = checkNotNull(QuarkdownCallParser.parseCall("${prefix}{2}", prefix.indexOf("::")))
        val hints = buildList {
            forEachArgumentHint(call, listOf("a", "by")) { offset, name -> add(offset to name) }
        }
        assertEquals(listOf(prefix.length to "by"), hints)
    }

    fun `test editor refreshes hints after the signature changes and honors the IDE setting`() {
        val source = ".multiply {6} by:{3}"
        myFixture.configureByText("c.qd", source)
        val providerId = "quarkdown.parameter.name.hints"
        val settings = DeclarativeInlayHintsSettings.getInstance()
        val originalEnabled = settings.isProviderEnabled(providerId)
        val inlayModel = myFixture.editor.inlayModel

        try {
            WriteAction.run<RuntimeException> { settings.setProviderEnabled(providerId, true) }
            cache.seedSignature("multiply", emptyList())
            myFixture.doHighlighting()
            assertEmpty(inlayModel.getInlineElementsInRange(0, source.length))

            cache.seedSignature("multiply", listOf("a", "by"))
            checkNotNull(cache.onSignaturesUpdated).invoke()
            myFixture.doHighlighting()
            assertEquals(listOf(source.indexOf('{')), inlayModel.getInlineElementsInRange(0, source.length).map { it.offset })

            WriteAction.run<RuntimeException> { settings.setProviderEnabled(providerId, false) }
            checkNotNull(cache.onSignaturesUpdated).invoke()
            myFixture.doHighlighting()
            assertEmpty(inlayModel.getInlineElementsInRange(0, source.length))
        } finally {
            WriteAction.run<RuntimeException> {
                if (originalEnabled == null) {
                    settings.state.providerIdToEnabled.remove(providerId)
                } else {
                    settings.setProviderEnabled(providerId, originalEnabled)
                }
            }
        }
    }
}
