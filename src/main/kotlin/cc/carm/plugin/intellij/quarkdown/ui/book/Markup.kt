package cc.carm.plugin.intellij.quarkdown.ui.book

/** Never interpret a document's title, bibliography or filesystem name as IDE HTML. */
internal fun escapeMarkup(value: String): String = value.replace("&", "&amp;").replace("<", "&lt;")
    .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")
