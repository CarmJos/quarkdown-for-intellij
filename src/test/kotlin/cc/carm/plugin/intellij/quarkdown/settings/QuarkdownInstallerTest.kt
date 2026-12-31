package cc.carm.plugin.intellij.quarkdown.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QuarkdownInstallerTest {

    @Test
    fun `download URL preserves the v prefix from the GitHub release tag`() {
        val json = """{"tag_name":"v2.8.0","name":"Quarkdown 2.8.0"}"""
        val tag = requireNotNull(QuarkdownInstaller.parseTagName(json))
        assertEquals(
            "https://github.com/iamgio/quarkdown/releases/download/v2.8.0/${QuarkdownInstaller.platformAssetName()}",
            QuarkdownInstaller.downloadUrl(tag)
        )
    }

    @Test
    fun `download URL leaves unprefixed release tags unchanged`() {
        val tag = requireNotNull(QuarkdownInstaller.parseTagName("""{"tag_name":"2.8.0"}"""))
        assertEquals(
            "https://github.com/iamgio/quarkdown/releases/download/2.8.0/${QuarkdownInstaller.platformAssetName()}",
            QuarkdownInstaller.downloadUrl(tag)
        )
    }

    @Test
    fun `displays release versions without the optional v prefix`() {
        assertEquals("2.8.0", QuarkdownInstaller.displayVersion("v2.8.0"))
        assertEquals("2.8.0", QuarkdownInstaller.displayVersion("2.8.0"))
    }

    @Test
    fun `returns null for missing tag name`() {
        assertNull(QuarkdownInstaller.parseTagName("""{"name":"no version here"}"""))
        assertNull(QuarkdownInstaller.parseTagName(""))
    }

    @Test
    fun `platform asset name is never blank`() {
        val name = QuarkdownInstaller.platformAssetName()
        assertEquals(true, name.endsWith(".zip"))
    }
}
