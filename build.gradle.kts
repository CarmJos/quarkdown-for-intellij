import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.testing.Test
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion
import java.io.File
import java.net.Proxy
import java.net.ProxySelector
import java.net.URI
import java.time.Instant
import java.util.zip.ZipInputStream

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.intellij.platform")
    id("org.jetbrains.changelog")
}

// Kotlin's default JVM-default mode generates a *bridge* method in every implementing class for each
// member a Kotlin interface implements by default. The platform's `ToolWindowFactory` implements
// several members that are `@ApiStatus.Internal` (`manage`, `anchor`, `icon`), so the bridges
// generated for `QuarkdownPreviewToolWindowFactory` made the Plugin Verifier report internal API
// usages — and fail `verifyPlugin` — for code this plugin never wrote.
//
// `no-compatibility` compiles interface members to plain JVM default methods without `DefaultImpls`,
// so no bridges are generated and the verifier only sees the API the plugin actually calls. Nothing
// outside this module implements the plugin's interfaces (there is exactly one), so dropping the
// compatibility bridges has no effect on consumers.
kotlin {
    compilerOptions {
        // Match the API baseline for build 252. Targeting 2.3+ also emits coroutine
        // debug metadata that older IDE runtimes cannot read (KT-79354).
        apiVersion = KotlinVersion.KOTLIN_2_1
        jvmDefault = JvmDefaultMode.NO_COMPATIBILITY
    }
}

// ── Auto-generation of code block languages JSON from highlight.js ──

abstract class GenerateCodeBlockLanguagesTask : DefaultTask() {

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val markdownContent: String? = try {
            URI("https://raw.githubusercontent.com/highlightjs/highlight.js/main/SUPPORTED_LANGUAGES.md").toURL()
                .readText()
        } catch (e: Exception) {
            logger.warn("Failed to download highlight.js language list: ${e.message}. Using fallback.")
            null
        }

        val languages = if (markdownContent != null) {
            parseSupportedLanguages(markdownContent)
        } else {
            emptyList()
        }

        generateJsonFile(languages, outputDir.get().asFile)
    }

    private fun parseSupportedLanguages(markdown: String): List<Pair<String, List<String>>> {
        val result = mutableListOf<Pair<String, List<String>>>()
        val lines = markdown.lines()

        var inTable = false
        for (line in lines) {
            if (line.contains("<!-- LANGLIST -->")) {
                inTable = true
                continue
            }
            if (line.contains("<!-- LANGLIST_END -->")) {
                break
            }
            if (!inTable) continue

            if (line.matches(Regex("^\\|\\s*:?-+.*$"))) continue

            val trimmed = line.trim()
            if (trimmed.startsWith("|")) {
                val content = trimmed.removeSurrounding("|").trim()
                val cells = content.split("|").map { it.trim() }
                if (cells.size >= 2) {
                    val name = sanitizeLanguageName(cells[0])
                    val aliasesStr = cells.getOrElse(1) { "" }

                    if (name.equals("Language", ignoreCase = true)) continue
                    if (name.matches(Regex(":?[-\\s]+"))) continue

                    val aliases = aliasesStr
                        .split(",")
                        .map { it.trim() }
                        .filter { it.isNotEmpty() && !it.equals(name, ignoreCase = true) }
                    if (name.isNotEmpty()) {
                        result.add(name to aliases)
                    }
                }
            }
        }
        return result
    }

    private fun sanitizeLanguageName(name: String): String {
        return name.replace(Regex("\\[([^]]+)]\\([^)]+\\)"), "$1")
            .trim()
    }

    private fun generateJsonFile(languages: List<Pair<String, List<String>>>, outputDir: File) {
        val targetDir = File(outputDir, "cc/carm/plugin/intellij/quarkdown/lang/codeblock")
        targetDir.mkdirs()
        val file = File(targetDir, "code-block-languages.json")

        val langList = if (languages.isEmpty()) {
            FALLBACK_LANGUAGES
        } else {
            languages
        }

        val jsonContent = buildString {
            appendLine("[")
            for ((index, pair) in langList.withIndex()) {
                val (name, aliases) = pair
                val aliasesJson = aliases.joinToString(", ") { "\"${escapeJson(it)}\"" }
                append("  {\"name\": \"${escapeJson(name)}\", \"aliases\": [$aliasesJson]}")
                if (index < langList.size - 1) append(",")
                appendLine()
            }
            appendLine("]")
        }

        file.writeText(jsonContent)
        logger.lifecycle(
            "Generated code block languages JSON: ${file.absolutePath} (${langList.size} languages)"
        )
    }

    private fun escapeJson(value: String): String {
        return value.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
    }

    companion object {
        private val FALLBACK_LANGUAGES = listOf(
            "plaintext" to listOf("txt", "text"),
            "java" to listOf("jsp"),
            "python" to listOf("py", "gyp"),
            "javascript" to listOf("js", "jsx"),
            "typescript" to listOf("ts", "tsx"),
            "kotlin" to listOf("kt"),
            "cpp" to listOf("hpp", "cc", "hh", "cxx", "hxx"),
            "csharp" to listOf("cs"),
            "go" to listOf("golang"),
            "rust" to listOf("rs"),
            "sql" to emptyList(),
            "html" to listOf("xml", "xhtml", "svg"),
            "css" to emptyList(),
            "bash" to listOf("sh", "zsh"),
        )
    }
}

// ── End of task class definition ────────────────────────────────────

// ── Auto-generate code block languages JSON from highlight.js ───────
val generatedLanguagesDir = layout.buildDirectory.dir("generated/resources/quarkdown-codeblock-languages")

val generateCodeBlockLanguages = tasks.register<GenerateCodeBlockLanguagesTask>("generateCodeBlockLanguages") {
    description = "Downloads SUPPORTED_LANGUAGES.md from highlight.js and generates CodeBlockLanguage JSON data"
    group = "quarkdown"

    outputDir.set(generatedLanguagesDir)
}

// Add generated resources to main resource set (bundled into JAR)
sourceSets.main.get().resources.srcDir(generatedLanguagesDir)

// Ensure the generation task runs before resources are processed
tasks.named("processResources") {
    dependsOn(generateCodeBlockLanguages)
}

// ── End of auto-generation configuration ────────────────────────────

// ── Quarkdown installation path detection ──────────────────────────
// Resolves a local Quarkdown installation home. A home is only considered valid when it
// contains the stdlib and language server (recent distributions use a -jvm suffix).
// Candidates are checked in order:
//   1. the QUARKDOWN_HOME environment variable,
//   2. well-known install locations (scoop, Program Files, brew, /opt, …),
//   3. a `quarkdown` launcher found on PATH (its home is resolved by walking up the
//      directory chain until `lib/` is found — this handles both `<home>/bin` and
//      scoop-style shims correctly).

val localQuarkdownHome: File? = resolveQuarkdownHome()

fun resolveQuarkdownHome(): File? =
    validQuarkdownHome(System.getenv("QUARKDOWN_HOME"))
        ?: findDefaultInstallations()
        ?: findQuarkdownFromPath()

fun findQuarkdownFromPath(): File? {
    val path = System.getenv("PATH") ?: return null
    // Only consider launcher names that exist on the current OS (Windows ships
    // .cmd/.bat, macOS/Linux a bare shell script) so a `.bat` is never picked on Unix.
    val launcherNames = if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
        listOf("quarkdown.cmd", "quarkdown.bat", "quarkdown")
    } else {
        listOf("quarkdown")
    }
    val pathDirs = path.split(File.pathSeparator)
    for (dir in pathDirs) {
        if (dir.isBlank()) continue
        val hasLauncher = launcherNames.any { File(dir, it).exists() }
        if (!hasLauncher) continue
        // The launcher is usually in `<home>/bin` or in a shim directory (e.g. scoop's
        // `shims/`). Walk up the directory chain and return the first ancestor that is a
        // valid Quarkdown home (contains `lib/quarkdown-stdlib.jar`).
        var candidate = File(dir).absoluteFile
        while (candidate != null) {
            val home = validQuarkdownHome(candidate.absolutePath)
            if (home != null) return home
            candidate = candidate.parentFile
        }
    }
    return null
}

fun findDefaultInstallations(): File? {
    val userHome = System.getProperty("user.home")
    val os = System.getProperty("os.name").lowercase()
    val defaultPaths = when {
        os.contains("win") -> listOf(
            // Windows scoop
            "${userHome}/scoop/apps/quarkdown/current",
            // Windows default
            "C:/Program Files/Quarkdown",
        )

        os.contains("mac") -> listOf(
            // macOS Homebrew: Apple Silicon (/opt/homebrew) and Intel (/usr/local).
            // The keg layout is <keg>/bin (wrapper) + <keg>/libexec/{bin,lib}.
            "/opt/homebrew/Cellar/quarkdown/current/libexec",
            "/usr/local/Cellar/quarkdown/current/libexec",
            "/opt/quarkdown",
            "/usr/local/share/quarkdown",
        )

        else -> listOf(
            // Linux Homebrew and generic unpack locations.
            "/home/linuxbrew/.linuxbrew/Cellar/quarkdown/current/libexec",
            "/opt/quarkdown",
            "/usr/local/share/quarkdown",
            "/usr/local/lib/quarkdown",
        )
    }

    for (path in defaultPaths) {
        validQuarkdownHome(path)?.let { return it }
    }
    return null
}

/** Accept the original and multiplatform JVM distributions. */
fun validQuarkdownHome(path: String?): File? {
    if (path.isNullOrBlank()) return null
    val home = File(path.trim())
    return home.takeIf(DownloadQuarkdownSdkTask::hasSdk)
}

// ── Quarkdown SDK auto-download for tests ──────────────────────────
// The LSP integration tests launch a real `quarkdown language-server` (see
// `QuarkdownLspServerIntegrationTest`), which requires the official Quarkdown CLI
// distribution. Instead of relying on a local installation (which CI does not have),
// the distribution is downloaded from the GitHub releases and extracted into the
// project's `build/` directory. A locally installed Quarkdown (QUARKDOWN_HOME or a
// default install location) is preferred when present to avoid re-downloading.

/** Directory under `build/` where the downloaded/extracted Quarkdown SDK is stored. */
val quarkdownSdkCacheDir: File = layout.buildDirectory.dir("quarkdown-sdk").get().asFile

/** Asset name of the Quarkdown release zip for the current platform. */
fun quarkdownSdkPlatformAsset(): String {
    val os = System.getProperty("os.name").lowercase()
    val arch = System.getProperty("os.arch").lowercase()
    return when {
        os.contains("win") -> "quarkdown-windows-x64.zip"
        os.contains("mac") -> if (arch.contains("aarch64") || arch.contains("arm")) "quarkdown-macos-aarch64.zip" else "quarkdown-macos-x64.zip"
        os.contains("linux") -> "quarkdown-linux-x64.zip"
        else -> error("Unsupported platform: os=$os arch=$arch")
    }
}

/**
 * Downloads and extracts the Quarkdown CLI distribution (only `lib/` and `docs/` are
 * kept; the bundled runtime JRE is not needed by the tests). The result is cached under
 * `build/quarkdown-sdk` so subsequent builds don't re-download it.
 */
abstract class DownloadQuarkdownSdkTask : DefaultTask() {

    companion object {
        fun hasSdk(home: File): Boolean = listOf("stdlib", "lsp").all { module ->
            File(home, "lib/quarkdown-$module.jar").isFile || File(home, "lib/quarkdown-$module-jvm.jar").isFile
        }
    }

    @get:Input
    abstract val assetName: Property<String>

    @get:Input
    abstract val forceRefresh: Property<Boolean>

    @get:Input
    abstract val skipDownload: Property<Boolean>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        if (skipDownload.get()) {
            logger.lifecycle("Skipping Quarkdown SDK download (local installation available)")
            return
        }
        val home = outputDir.get().asFile
        if (hasSdk(home) && !forceRefresh.get()) {
            logger.lifecycle("Quarkdown SDK already present at {}", home)
            return
        }
        if (hasSdk(home)) home.deleteRecursively()

        val asset = assetName.get()
        val url = "https://github.com/iamgio/quarkdown/releases/download/latest/$asset"
        val uri = URI(url)
        val zip = File(outputDir.get().asFile.parentFile, asset)
        logger.lifecycle("Downloading {} ...", url)
        zip.parentFile.mkdirs()
        try {
            // Use the system proxy configuration (ProxySelector.getDefault()) so the
            // download works in proxied environments without hard-coding a proxy.
            val connection: java.net.HttpURLConnection =
                ProxySelector.getDefault()
                    ?.select(uri)
                    ?.firstOrNull { it.type() != Proxy.Type.DIRECT }
                    ?.let { proxy ->
                        logger.lifecycle("Using system proxy {}", proxy.address())
                        uri.toURL().openConnection(proxy) as java.net.HttpURLConnection
                    }
                    ?: uri.toURL().openConnection() as java.net.HttpURLConnection
            connection.instanceFollowRedirects = true
            connection.connectTimeout = 60_000
            connection.readTimeout = 600_000
            connection.setRequestProperty("User-Agent", "quarkdown-for-intellij-gradle")
            connection.connect()
            val responseCode = connection.responseCode
            if (responseCode !in 200..299) {
                error("Failed to download Quarkdown SDK: HTTP $responseCode for $url")
            }
            connection.inputStream.use { input ->
                zip.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
            }
        } catch (e: Exception) {
            zip.delete()
            throw e
        }

        logger.lifecycle("Extracting {} ...", asset)
        home.mkdirs()
        ZipInputStream(zip.inputStream().buffered()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val name = entry.name.removePrefix("quarkdown/")
                if (!entry.isDirectory && (name.startsWith("lib/") || name.startsWith("docs/"))) {
                    val target = File(home, name)
                    target.parentFile.mkdirs()
                    target.outputStream().use { zis.copyTo(it) }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        zip.delete()
        logger.lifecycle("Quarkdown SDK ready at {}", home)
    }
}

fun quarkdownTestHome(): File = localQuarkdownHome ?: quarkdownSdkCacheDir

// `-Pquarkdown.sdk.force=true` forces a fresh download even when a local install exists.
val quarkdownSdkForce: Boolean =
    providers.gradleProperty("quarkdown.sdk.force").map { it.toBoolean() }.orElse(false).get()

// `-Pquarkdown.test.offline=true` disables the Quarkdown SDK download. The LSP
// integration tests skip themselves when no local installation is available, so the
// rest of the suite can still run without network access.
val quarkdownTestOffline: Boolean =
    providers.gradleProperty("quarkdown.test.offline").map { it.toBoolean() }.orElse(false).get()

val downloadQuarkdownSdk = tasks.register<DownloadQuarkdownSdkTask>("downloadQuarkdownSdk") {
    group = "quarkdown"
    description = "Downloads and extracts the Quarkdown SDK used by the tests"
    assetName.set(quarkdownSdkPlatformAsset())
    forceRefresh.set(quarkdownSdkForce)
    skipDownload.set(!quarkdownSdkForce && (localQuarkdownHome != null || quarkdownTestOffline))
    outputDir.set(quarkdownSdkCacheDir)
}

tasks.named<Test>("test") {
    // Offline mode: when no local Quarkdown is present the download would fail (or
    // waste time); instead let the LSP tests skip and run everything else normally.
    if (!quarkdownTestOffline || localQuarkdownHome != null) {
        dependsOn(downloadQuarkdownSdk)
    }
    systemProperty("quarkdown.test.home", quarkdownTestHome().absolutePath)
    systemProperty("quarkdown.test.offline", quarkdownTestOffline.toString())
}

dependencies {
    testImplementation("junit:junit:4.13.2")

    // IntelliJ Platform Gradle Plugin Dependencies Extension
    // read more: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-dependencies-extension.html
    intellijPlatform {
        intellijIdea("2025.2.6.2")
        testFramework(TestFrameworkType.Platform)

        // Plugin dependencies - bundled plugins
        bundledPlugin("com.intellij.java")
        bundledPlugin("com.intellij.platform.images")

        // LSP4IJ provides the Language Server Protocol client and works in ALL IntelliJ
        // products (unlike com.intellij.modules.lsp, which is only bundled with the
        // commercial IDEs). The version must match a published JetBrains Marketplace build.
        plugin("com.redhat.devtools.lsp4ij:0.20.1")

    }

    // The Quarkdown standard-library classes are never referenced at compile time:
    // the plugin only talks to the official `quarkdown language-server` over LSP
    // (stdio), so no quarkdown jars are needed on the compile classpath. Bundling them
    // also couples the plugin to the Kotlin runtime of a specific CLI distribution.
}

// Project metadata and developer information
allprojects {
    apply(plugin = "java")

    java {
        withSourcesJar()
        withJavadocJar()
    }

    // Configure JAR manifest with project metadata
    tasks.withType<Jar> {
        manifest {
            attributes(
                "Implementation-Title" to project.name,
                "Implementation-Version" to project.version,
                "Implementation-Vendor" to "CarmJos",
                "Built-By" to "CarmJos",
                "Build-Jdk" to System.getProperty("java.version"),
                "Build-Timestamp" to Instant.now().toString()
            )
        }
    }
}

// Fix searchable options builder locale issue on non-English systems
tasks.named<JavaExec>("buildSearchableOptions") {
    jvmArgs("-Duser.language=en", "-Duser.country=US")
}

// Ensure sourcesJar picks up the generated code block languages
tasks.named("sourcesJar") {
    dependsOn(generateCodeBlockLanguages)
}

// Print Quarkdown detection result
println("Quarkdown test SDK: ${quarkdownTestHome()}")

// ── Plugin metadata & JetBrains Marketplace configuration ────────────
// Values declared here are patched into META-INF/plugin.xml at build time
// by the IntelliJ Platform Gradle Plugin (see the `patchPluginXml` task).
intellijPlatform {
    pluginConfiguration {
        vendor {
            name = "CarmJos"
            url = "https://github.com/CarmJos/quarkdown-for-intellij"
        }
    }

    // IntelliJ Plugin Verifier configuration.
    // By default `verifyPlugin` verifies against the "recommended" list of recent IDE
    // versions, each of which is a ~1.5 GB distribution that must be downloaded in CI
    // (and re-downloaded on every run because the CI cache is read-only). That makes the
    // `verify` job hang for a very long time. Instead, verify against the IDE the plugin
    // is built with (`current()` reuses the already-resolved 2025.2.6.2 distribution),
    // which is exactly what the plugin declares as its minimum supported version.
    //
    // The failure level uses the plugin verifier's defaults
    // (COMPATIBILITY_PROBLEMS + INTERNAL_API_USAGES + OVERRIDE_ONLY_API_USAGES), which is
    // exactly what the JetBrains Marketplace enforces on submission. Internal API usages
    // must therefore stay at zero: see the `jvmDefault` note at the top of this file, which
    // is what keeps Kotlin's generated interface bridges out of the report.
    pluginVerification {
        ides {
            current()
        }
    }

    // Publish to JetBrains Marketplace via `./gradlew publishPlugin`.
    // Requires the PUBLISH_TOKEN environment variable (set in CI secrets).
    publishing {
        token = providers.environmentVariable("PUBLISH_TOKEN")
        channels = listOf("default")
    }

    // Plugin signing (required by JetBrains Marketplace since 2021).
    // Credentials are read from environment variables (set in CI secrets).
    signing {
        certificateChain = providers.environmentVariable("CERTIFICATE_CHAIN")
        privateKey = providers.environmentVariable("PRIVATE_KEY")
        password = providers.environmentVariable("PRIVATE_KEY_PASSWORD")
    }
}
