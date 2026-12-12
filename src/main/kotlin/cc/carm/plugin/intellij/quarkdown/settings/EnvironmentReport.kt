package cc.carm.plugin.intellij.quarkdown.settings

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message
import cc.carm.plugin.intellij.quarkdown.lang.lsp.QuarkdownLanguageServerConnectionProvider as Lsp
import cc.carm.plugin.intellij.quarkdown.lang.lsp.QuarkdownLspServerManager
import cc.carm.plugin.intellij.quarkdown.lang.preview.QuarkdownCli
import cc.carm.plugin.intellij.quarkdown.ui.preview.JcefSupport
import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.project.Project
import com.redhat.devtools.lsp4ij.LanguageServersRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import org.jetbrains.annotations.Nls
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

internal enum class Readiness { READY, CHECK, UNAVAILABLE }

internal data class EnvironmentRow(
    @Nls val name: String,
    val status: Readiness,
    @Nls val summary: String,
    val location: String? = null,
)

/** Local, read-only probes. Never run project arguments, compile the open document or contact a package service. */
internal object EnvironmentReport {
    private val ansi = Regex("""\u001B\[[\d;]*m""")
    private val version = Regex("""(?i)\bversion\s*:?\s*["']?(\d[\w.+-]*)""")

    fun version(text: String): String? = version.find(text.replace(ansi, ""))?.groupValues?.get(1)

    fun pdfFromDoctor(text: String): Pair<String, String>? {
        val section = text.replace(ansi, "").lineSequence().dropWhile { !it.contains("PDF export", true) }
            .drop(1).takeWhile { it.isBlank() || it.first().isWhitespace() }.map { it.trim() }.toList()
        fun field(key: String) = section.firstOrNull { it.startsWith("$key:", true) }?.substringAfter(':')?.trim()
        val path = field("path")?.takeIf(String::isNotBlank) ?: return null
        return path to field("version").orEmpty()
    }

    fun chromePath(args: String?, env: String?): String? {
        val options = QuarkdownCli.tokenizeArguments(args)
        for ((index, token) in options.withIndex().reversed()) {
            if (token.startsWith("--chrome-path=")) return token.substringAfter('=')
            if (token == "--chrome-path") return options.getOrNull(index + 1).orEmpty()
        }
        return env?.takeIf { it.isNotBlank() }
    }

    fun asText(rows: List<EnvironmentRow>, base: String?, home: String?): String {
        val roots = listOf(base to "<project>", home to "<home>").filterNot { it.first.isNullOrBlank() }
            .sortedByDescending { it.first?.length }
        return rows.joinToString("\n") { row ->
            var path = row.location.orEmpty().replace('\\', '/')
            for ((root, token) in roots) {
                val value = root?.replace('\\', '/')?.trimEnd('/') ?: continue
                if (path == value || path.startsWith("$value/")) {
                    path = token + path.drop(value.length)
                    break
                }
            }
            listOf(row.name, row.summary, path).filter(String::isNotBlank).joinToString(" · ")
        }
    }

    suspend fun inspect(project: Project): List<EnvironmentRow> = coroutineScope {
        val trusted = TrustedProjects.isProjectTrusted(project)
        val settings = QuarkdownSettings.getInstance(project).state
        val launcher = QuarkdownCli.resolveExecutable(project)
        val home = Lsp.resolveQuarkdownHome(project)
        val java = home?.let(Lsp::resolveJavaExecutable)
        val cli = async { if (trusted) run(launcher, "--version") else null }
        val runtime = async { if (trusted) run(java, "-version") else null }
        val doctor = async { if (trusted) run(launcher, "doctor", "env") else null }
        val registered = LanguageServersRegistry.getInstance().getServerDefinition("quarkdownLspServer")
        val enabled = registered?.isEnabled(project) == true
        val libraries = home != null && Lsp.hasLspLibraries(home)
        val started = QuarkdownLspServerManager.getInstance(project).isRunning
        val jcef = JcefSupport.isAvailable()
        val cliVersion = cli.await()?.let(::version)
        val javaVersion = runtime.await()?.let(::version)
        val explicit = chromePath(settings.compileCliArgs, null)
        val detected = doctor.await()?.let(::pdfFromDoctor)
        val chrome = explicit ?: detected?.first ?: chromePath(null, System.getenv("QD_CHROME_PATH"))
        val browser = chrome?.takeIf(String::isNotBlank)?.let { path ->
            val f = File(path)
            if (f.isAbsolute) f.normalize() else File(project.basePath, path).normalize()
        }
        buildList {
            if (!trusted) add(EnvironmentRow(message("qd.env.safe"), Readiness.CHECK, message("qd.env.trust")))
            val missing = Readiness.UNAVAILABLE
            val check = Readiness.CHECK
            val ok = Readiness.READY
            val configured = settings.quarkdownPath
            val invalidHome = !configured.isNullOrBlank() && QuarkdownPathDetector.resolveHome(configured) == null
            add(EnvironmentRow("Quarkdown CLI", when {
                launcher == null -> missing
                cliVersion == null || invalidHome -> check
                else -> ok
            }, when {
                launcher == null -> message("qd.env.install")
                invalidHome -> message("qd.env.fallback")
                !trusted -> message("qd.env.pathOnly")
                cliVersion == null -> message("qd.env.cliFail")
                else -> message("qd.env.version", cliVersion)
            }, launcher?.absolutePath ?: configured))
            add(EnvironmentRow(message("qd.env.java"), when {
                java == null -> missing
                javaVersion == null -> check
                else -> ok
            }, when {
                java == null -> message("qd.env.javaFail")
                !trusted -> message("qd.env.pathOnly")
                javaVersion == null -> message("qd.env.javaFail")
                else -> message("qd.env.version", javaVersion)
            }, java?.absolutePath))
            add(EnvironmentRow("LSP4IJ", when {
                !enabled || !libraries || java == null -> missing
                !started -> check
                else -> ok
            }, when {
                !enabled -> message("qd.env.lspOff")
                !libraries || java == null -> message("qd.env.lspLib")
                !started -> message("qd.env.idle")
                else -> message("qd.env.running")
            }, home))
            add(EnvironmentRow("JCEF", if (!jcef || settings.disableBuiltinPreview) check else ok, when {
                !jcef -> message("qd.env.noJcef")
                settings.disableBuiltinPreview -> message("qd.env.disabled")
                else -> message("qd.env.preview")
            }))
            val found = browser?.isFile == true
            add(EnvironmentRow(message("qd.env.pdf"), if (found) ok else check, when {
                !found -> message("qd.env.chromeFail")
                explicit != null -> message("qd.env.customChrome")
                !detected?.second.isNullOrBlank() -> detected.second
                else -> message("qd.env.pathOnly")
            }, browser?.absolutePath))
        }
    }

    private suspend fun run(executable: File?, vararg options: String): String? = runInterruptible(Dispatchers.IO) {
        if (executable == null) return@runInterruptible null
        val process = try {
            GeneralCommandLine(executable.absolutePath, *options)
                .withRedirectErrorStream(true).withWorkDirectory(executable.parentFile).createProcess()
        } catch (_: ExecutionException) {
            return@runInterruptible null
        }
        try {
            process.outputStream.close()
            if (process.waitFor(10, TimeUnit.SECONDS) && process.exitValue() == 0) {
                process.inputStream.use { it.readNBytes(32 * 1024).toString(Charsets.UTF_8) }
            } else null
        } catch (_: IOException) {
            null
        } finally {
            if (process.isAlive) QuarkdownCli.killProcessTree(process)
        }
    }
}
