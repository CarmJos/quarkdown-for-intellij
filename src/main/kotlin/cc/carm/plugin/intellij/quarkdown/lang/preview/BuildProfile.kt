package cc.carm.plugin.intellij.quarkdown.lang.preview

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.book.BookPaths
import cc.carm.plugin.intellij.quarkdown.settings.QuarkdownSettings
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.project.Project
import java.io.File

/** Paths in a saved configuration are project-relative where possible, including for included chapters. */
internal data class BuildProfile(
    val source: String = "",
    val pdf: Boolean = true,
    val output: String = "",
    val inheritArguments: Boolean = true,
    val arguments: String = "",
) {
    fun sourceFile(project: Project) = resolve(project.basePath, source)

    private fun arguments(project: Project) = if (inheritArguments) {
        QuarkdownSettings.getInstance(project).state.compileCliArgs
    } else arguments

    fun argumentError(project: Project): String? = if (pdf && "--nowrap" in QuarkdownCli.tokenizeArguments(arguments(project))) {
        message("qd.build.nowrap")
    } else null

    fun validation(project: Project): String? = when {
        source.isBlank() -> message("qd.build.selectSource")
        !sourceFile(project).isFile -> message("qd.build.noSource", source)
        output.isNotBlank() && resolve(project.basePath, output).isFile -> message("qd.build.noDir", output)
        else -> argumentError(project)
    }

    fun command(project: Project, executable: File): List<String> {
        val args = arguments(project)
        val directory = if (output.isBlank()) defaultOutput(project) else resolve(project.basePath, output)
        return QuarkdownCli.buildRunArgs(executable, sourceFile(project), directory, args,
            pdf = pdf, forceOutput = output.isNotBlank())
    }

    companion object {
        fun pathFor(project: Project, value: String): String {
            val file = File(value.trim())
            if (!file.isAbsolute) return value.trim().replace('\\', '/')
            val base = project.basePath ?: return value.trim()
            val relative = BookPaths.relative("$base/main.qd", file.absolutePath)
            return if (relative.startsWith("../")) file.absolutePath else relative
        }

        fun resolve(base: String?, path: String): File {
            val f = File(path.trim())
            return if (f.isAbsolute) f.normalize()
            else File(base ?: System.getProperty("user.home"), path.trim()).absoluteFile.normalize()
        }

        fun defaultOutput(project: Project): File {
            val configured = QuarkdownSettings.getInstance(project).state.outputDirectory
            if (!configured.isNullOrBlank()) return resolve(project.basePath, configured)
            val name = project.name.replace(Regex("[^\\p{Alnum}._-]"), "-").ifBlank { "document" }
            return File(PathManager.getSystemPath(), "quarkdown/$name")
        }
    }
}
