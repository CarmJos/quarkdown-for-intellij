package cc.carm.plugin.intellij.quarkdown.lang

import com.intellij.openapi.editor.Document
import com.intellij.openapi.util.Key

private data class Snapshot(val stamp: Long, val source: QuarkdownSource)
private val sourceKey = Key.create<Snapshot>("quarkdown.authoring.source")

/** Called with read access. Reuse the same immutable parse across actions on one revision. */
internal fun Document.quarkdownSource(): QuarkdownSource {
    val stamp = modificationStamp
    getUserData(sourceKey)?.takeIf { it.stamp == stamp }?.let { return it.source }
    return QuarkdownSource(text).also { putUserData(sourceKey, Snapshot(stamp, it)) }
}
