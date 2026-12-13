package cc.carm.plugin.intellij.quarkdown.ui.preview

import cc.carm.plugin.intellij.quarkdown.lang.latex.FormulaKey
import cc.carm.plugin.intellij.quarkdown.lang.latex.QuarkdownLatexPreviewSource.cssColor
import cc.carm.plugin.intellij.quarkdown.lang.latex.QuarkdownLatexWebAssets
import cc.carm.plugin.intellij.quarkdown.settings.QuarkdownPathDetector
import cc.carm.plugin.intellij.quarkdown.settings.QuarkdownSettings
import com.google.gson.Gson
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.ui.jcef.JBCefBrowser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.cef.browser.CefBrowser
import org.cef.handler.CefDisplayHandlerAdapter
import java.awt.Color
import java.awt.Dimension
import java.awt.image.BufferedImage
import java.io.File

internal suspend fun formulaAssetRoot(path: String?): File? = withContext(Dispatchers.IO) {
    val home = QuarkdownPathDetector.resolveHome(path) ?: QuarkdownPathDetector.detect()
    QuarkdownLatexWebAssets.assetRoot(home?.let(::File))
}

/** Use a single, lazily created off-screen KaTeX document for a project. */
internal class FormulaImages(private val project: Project, private val parent: Disposable) {
    private val cache = LinkedHashMap<FormulaKey, BufferedImage>(32, .75f, true)
    private val lock = Mutex()
    private val failures = LinkedHashMap<FormulaKey, Long>()
    private var assetsMissingAt: Long? = null
    private var pixels = 0L
    private var instance: FormulaBrowser? = null
    private var configured: String? = null

    suspend fun image(key: FormulaKey): BufferedImage? = withContext(Dispatchers.EDT) {
        if (key.tex.length > 8192 || key.macros.size > 256 || key.macros.values.sumOf { it.length } > 65536) {
            return@withContext null
        }
        lock.withLock {
            val path = QuarkdownSettings.getInstance(project).state.quarkdownPath
            if (configured != path) {
                configured = path
                instance?.let(Disposer::dispose)
                instance = null
                pixels = 0
                cache.clear()
                failures.clear()
                assetsMissingAt = null
            }
            cache[key]?.let { return@withLock it }
            // Avoid re-parsing broken TeX on each caret move. Edits and new macros
            // have different keys, and temporary renderer failures are retried.
            val now = System.nanoTime()
            if (failures[key]?.let { now - it < 10_000_000_000L } == true) return@withLock null
            if (assetsMissingAt?.let { now - it < 10_000_000_000L } == true) return@withLock null
            try {
                if (instance == null) {
                    if (!JcefSupport.isAvailable()) return@withLock null
                    val root = formulaAssetRoot(path)
                    if (root == null) {
                        assetsMissingAt = now
                        return@withLock null
                    }
                    assetsMissingAt = null
                    if (project.isDisposed) return@withLock null
                    val created = FormulaBrowser(root)
                    if (!Disposer.tryRegister(parent, created)) {
                        Disposer.dispose(created)
                        return@withLock null
                    }
                    instance = created
                }
                val image = instance?.render(key)
                if (image == null) {
                    failures[key] = now
                    if (failures.size > 64) failures.remove(failures.keys.first())
                    return@withLock null
                }
                failures.remove(key)
                cache[key] = image
                pixels += image.width.toLong() * image.height
                while (pixels > 4_000_000 || cache.size > 96) {
                    val first = cache.entries.iterator()
                    val removed = first.next().value
                    first.remove()
                    pixels -= removed.width.toLong() * removed.height
                }
                image
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.getInstance(FormulaImages::class.java).debug("Formula preview unavailable", e)
                null
            } catch (e: LinkageError) {
                // JCEF is an optional plugin in recent IDEs.
                Logger.getInstance(FormulaImages::class.java).debug("Formula renderer unavailable", e)
                null
            }
        }
    }
}

private class FormulaBrowser(root: File) : Disposable {
    private val browser = JBCefBrowser.createBuilder().setOffScreenRendering(true).build()
    private val server = try {
        QuarkdownLatexAssetServer(root, page)
    } catch (e: Exception) {
        Disposer.dispose(browser)
        throw e
    }
    private val ready = CompletableDeferred<Boolean>()
    @Volatile private var request: Request? = null
    private var serial = 0
    private var closed = false
    private class Request(val id: Int, val result: CompletableDeferred<Dimension> = CompletableDeferred())

    init {
        Disposer.register(this, server)
        Disposer.register(this, browser)
        val cef = browser.cefBrowser
        browser.jbCefClient.addDisplayHandler(object : CefDisplayHandlerAdapter() {
            override fun onTitleChange(browser: CefBrowser, title: String) {
                if (title == "ready" || title == "unavailable") {
                    ready.complete(title == "ready")
                    return
                }
                val pending = request ?: return
                val parts = title.split(':')
                if (parts.size != 3 || parts.first().toIntOrNull() != pending.id) return
                pending.result.complete(Dimension(parts[1].toIntOrNull() ?: 0, parts[2].toIntOrNull() ?: 0))
            }
        }, cef)
        browser.component.setSize(WIDTH, HEIGHT)
        browser.component.doLayout()
        cef.uiComponent.setSize(WIDTH, HEIGHT)
        // JCEF only wires display handlers that were present at browser creation.
        browser.createImmediately()
        browser.loadURL(server.baseUrl)
    }

    suspend fun render(key: FormulaKey): BufferedImage? {
        if (closed || withTimeoutOrNull(5000) { ready.await() } != true) return null
        val next = Request(++serial)
        request = next
        try {
            val call = "window.renderFormula(${next.id},${gson.toJson(key.tex)},${key.block}," +
                "${gson.toJson(key.macros)},'${cssColor(Color(key.color))}','${cssColor(Color(key.background))}');"
            browser.cefBrowser.executeJavaScript(call, server.baseUrl, 0)
            val size = withTimeoutOrNull(2500) { next.result.await() } ?: return null
            if (size.width !in 8..WIDTH || size.height !in 1..(HEIGHT - HEADER)) return null
            // The title describes layout, not the frame JCEF has painted. Match the
            // off-screen frame marker before caching or replacing any editor text.
            val frame = BufferedImage(size.width, size.height + HEADER, BufferedImage.TYPE_INT_RGB)
            val marker = next.id * 0x79a735 and 0xffffff
            repeat(24) {
                delay(20)
                if (closed) return null
                val g = frame.createGraphics()
                try {
                    browser.component.printAll(g)
                } finally {
                    g.dispose()
                }
                val frameMarker = frame.getRGB(3, 3) and 0xffffff
                if (frameMarker != marker) return@repeat
                val image = frame.getSubimage(0, HEADER, size.width, size.height)
                val blank = image.getRGB(0, 0)
                for (y in 0 until image.height) for (x in 0 until image.width) {
                    if (image.getRGB(x, y) != blank) return image
                }
            }
            return null
        } finally {
            request = null
        }
    }

    override fun dispose() {
        closed = true
        ready.complete(false)
        request?.result?.complete(Dimension())
    }

    private companion object {
        const val HEADER = 8
        const val WIDTH = 1600
        const val HEIGHT = 440
        val gson = Gson()
        val page by lazy {
            checkNotNull(FormulaBrowser::class.java.getResourceAsStream("/preview/formula.html"))
                .bufferedReader().use { it.readText() }
        }
    }
}
