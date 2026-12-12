package cc.carm.plugin.intellij.quarkdown.project

import cc.carm.plugin.intellij.quarkdown.QuarkdownBundle.message

/** These palette values follow the bundled Quarkdown themes. The cards never load user content in a browser. */
internal enum class PagePalette(val id: String, val paper: Int, val ink: Int, val accent: Int) {
    PAPERWHITE("paperwhite", 0xffffff, 0x1b1818, 0xa80000),
    DARKO("darko", 0x242528, 0xdfdff0, 0x5fc7c7),
    GALACTIC("galactic", 0x17181c, 0xd0d2d9, 0xb2c7ff),
    BEAVER("beaver", 0xffffff, 0x0a0a0a, 0xbb271a),
}

internal enum class Starter(val type: String, val palette: PagePalette, val layout: String) {
    THESIS("paged", PagePalette.PAPERWHITE, "latex"),
    RESUME("paged", PagePalette.PAPERWHITE, "minimal"),
    BOOK("paged", PagePalette.PAPERWHITE, "hyperlegible"),
    SLIDES("slides", PagePalette.BEAVER, "beamer"),
    DOCS("docs", PagePalette.GALACTIC, "hyperlegible");

    val key get() = "qd.starter." + name.lowercase()
    val title get() = message(key)
    val sampleTitle get() = message("$key.example")
    val defaultFolder get() = "my-" + name.lowercase()

    fun generate(title: String, author: String): Map<String, String> {
        require(validField(title) && (author.isBlank() || validField(author)))
        fun msg(key: String) = message("qd.sample.$key")
        val by = author.trim()
        val preamble = buildString {
            appendLine(".docname {${title.trim()}}")
            if (by.isNotBlank()) appendLine(".docauthor {$by}")
            appendLine(".doctype {$type}")
            appendLine(".theme {${palette.id}} layout:{$layout}")
            if (type == "paged") appendLine(".pageformat size:{A4} margin:{20mm 22mm}")
            if (this@Starter == THESIS || this@Starter == BOOK) {
                appendLine()
                appendLine(".pagemargin {bottomcenter}")
                appendLine("    .currentpage / .totalpages")
            }
        }
        val files = linkedMapOf<String, String>()
        val body = when (this) {
            THESIS -> {
                files["chapters/introduction.qd"] = """
                    ## ${msg("intro")} {#intro}

                    ${msg("research")} .cite {lantern}.

                    ${msg("see")} .ref {results}.
                """
                files["chapters/results.qd"] = """
                    ## ${msg("results")} {#results}

                    ${msg("comparison")}

                    | ${msg("place")} | ${msg("visits")} |
                    | :--- | ---: |
                    | ${msg("east")} | 42 |
                    | ${msg("west")} | 29 |
                    "${msg("caption")}" {#counts}
                """
                files["references.bib"] = """
                    @misc{lantern,
                      title  = {Lantern Survey: Sample Data},
                      author = {River Walk Workshop},
                      year   = {2026}
                    }
                """
                """
                    # $title

                    **${msg("abstract")}** — ${msg("summary")}

                    .tableofcontents maxdepth:{2}

                    .include {chapters/introduction.qd}

                    .include {chapters/results.qd}

                    .bibliography {references.bib}
                """
            }
            RESUME -> {
                files["sections/experience.qd"] = """
                    ## ${msg("experience")}

                    **${msg("role")}** · 2024–2026

                    - ${msg("work.one")}
                    - ${msg("work.two")}
                """
                files["sections/skills.qd"] = """
                    ## ${msg("skills")}

                    Kotlin · Java · Quarkdown · Git

                    ## ${msg("education")}

                    ${msg("degree")} · 2024
                """
                """
                    # ${by.ifBlank { title }}

                    ${msg("specialty")} · me@example.com

                    .include {sections/experience.qd}

                    .include {sections/skills.qd}
                """
            }
            BOOK -> {
                files["chapters/01-river.qd"] = """
                    ## ${msg("river")} {#river}

                    ${msg("walk")}

                    > ${msg("quote")}
                """
                files["chapters/02-evening.qd"] = """
                    ## ${msg("evening")} {#evening}

                    ${msg("lanterns")}

                    ${msg("back")} .ref {river}.
                """
                """
                    # $title

                    .tableofcontents maxdepth:{2}

                    .pagebreak

                    .include {chapters/01-river.qd}

                    .pagebreak

                    .include {chapters/02-evening.qd}
                """
            }
            SLIDES -> {
                files["slides/route.qd"] = """
                    ## ${msg("itinerary")}

                    1. ${msg("river")}
                    2. ${msg("evening")}
                    3. ${msg("return")}
                """
                files["slides/closing.qd"] = """
                    ## ${msg("questions")}

                    ${msg("quote")}
                """
                """
                    # $title

                    ${by.ifBlank { msg("river") }}

                    <<<

                    .include {slides/route.qd}

                    <<<

                    .include {slides/closing.qd}
                """
            }
            DOCS -> {
                files["guide/start.qd"] = """
                    # ${msg("start")}

                    ${msg("create")}

                    ```shell
                    quarkdown compile main.qd --preview
                    ```

                    [${msg("syntax")}](syntax.qd)
                """
                files["guide/syntax.qd"] = """
                    # ${msg("syntax")}

                    ${msg("variables")}

                    ```quarkdown
                    .var {city} {Kyoto}
                    Welcome to .city!
                    ```
                """
                """
                    # $title

                    ${msg("docs")}

                    - [${msg("start")}](guide/start.qd)
                    - [${msg("syntax")}](guide/syntax.qd)
                """
            }
        }
        return buildMap {
            put("main.qd", preamble + "\n" + body.trimIndent() + "\n")
            for ((path, text) in files) put(path, text.trimIndent() + "\n")
        }
    }

    companion object {
        private val reserved = Regex("""(?i)^(?:con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\..*)?$""")
        private val function = Regex("""(?<![\p{L}\p{N}_])\.[a-zA-Z]""")

        fun validFolder(value: String): Boolean = value.isNotBlank() && value == value.trim() &&
            !value.endsWith('.') && !reserved.matches(value) && value.none { it in "\\/:*?\"<>|" || it.isISOControl() }

        fun validField(value: String): Boolean = value.isNotBlank() && !function.containsMatchIn(value) &&
            !value.contains("<!--") && value.none { it in "{}\\" || it.isISOControl() }
    }
}
