package cc.carm.plugin.intellij.quarkdown.lang.preview

import cc.carm.plugin.intellij.quarkdown.QuarkdownEditorTestCase
import cc.carm.plugin.intellij.quarkdown.settings.QuarkdownSettings
import com.intellij.execution.RunManager
import org.jdom.Element
import java.io.File

class BuildProfileTest : QuarkdownEditorTestCase() {
    fun testPersistentSettingsRoundTripAndCloneAreIndependent() {
        val type = QuarkdownBuildConfigurationType.getInstance()
        val factory = type.configurationFactories.first()
        fun instance() = RunManager.getInstance(project).createConfiguration("Test", factory)
            .configuration as QuarkdownBuildRunConfiguration
        val original = instance()
        val value = BuildProfile("docs/My File.qd", false, "out/site", false, "--strict --out-name \"A B\"")
        original.profile = value
        val xml = Element("configuration")
        original.writeExternal(xml)
        val saved = instance().apply { readExternal(xml) }
        assertEquals(value, saved.profile)
        val cloned = saved.clone() as QuarkdownBuildRunConfiguration
        cloned.profile = value.copy(pdf = true)
        assertEquals(value, saved.profile)
        assertTrue(cloned.profile.pdf)
        assertTrue(instance().profile.pdf)
    }

    fun testBuildSettingsKeepArgumentsButRespectFormatAndOutput() {
        val settings = QuarkdownSettings.getInstance(project).state
        settings.compileCliArgs = "--out=legacy --timeout 8 --pdf"
        val exe = File("qd")
        val html = BuildProfile("paper.qd", false, "my site")
        val command = html.command(project, exe)
        assertTrue(command.toString(), command.contains("--timeout"))
        assertFalse(command.contains("--pdf"))
        assertFalse(command.any { "legacy" in it })
        assertTrue(command.contains(BuildProfile.resolve(project.basePath, "my site").absolutePath))
        val custom = html.copy(inheritArguments = false, arguments = "-o other --pretty --out-name \"My Book\"")
        val args = custom.command(project, exe)
        assertTrue(args.containsAll(listOf("My Book", "--pretty")))
        assertFalse(args.contains("other") || args.contains("--timeout"))
        val legacy = BuildProfile("paper.qd").command(project, exe)
        assertEquals(1, legacy.count { it == "--pdf" })
        assertTrue("--out=legacy" in legacy)
    }

    fun testPdfRequiresAnHtmlWrapperInBothArgumentModes() {
        val settings = QuarkdownSettings.getInstance(project).state
        settings.compileCliArgs = "--strict --nowrap"
        val pdf = BuildProfile("guide.qd")
        assertNotNull(pdf.argumentError(project))
        assertNull(pdf.copy(pdf = false).argumentError(project))
        val own = pdf.copy(inheritArguments = false, arguments = "--out-name \"My --nowrap example\"")
        assertNull(own.argumentError(project))
        assertNotNull(own.copy(arguments = "--nowrap").argumentError(project))
    }

    fun testMissingMainCannotRunAndPathsRemainPortable() {
        assertNotNull(BuildProfile().validation(project))
        assertNotNull(BuildProfile("not-an-input.qd").validation(project))
        val base = requireNotNull(project.basePath)
        val file = File(base, "docs/file.qd")
        assertEquals("docs/file.qd", BuildProfile.pathFor(project, file.absolutePath))
        assertEquals(file.absoluteFile, BuildProfile.resolve(base, "docs/../docs/file.qd"))
    }
}
