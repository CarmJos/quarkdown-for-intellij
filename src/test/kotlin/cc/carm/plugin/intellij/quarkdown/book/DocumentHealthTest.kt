package cc.carm.plugin.intellij.quarkdown.book

import cc.carm.plugin.intellij.quarkdown.lang.reference.QuarkdownReferenceParser
import org.junit.Assert.*
import org.junit.Test

class DocumentHealthTest {
    private val path = "project/main.qd"
    private fun inspect(text: String, additional: Map<String, String> = emptyMap(), files: List<String> = emptyList(),
                        bib: Map<String, List<BibEntry>> = emptyMap()): List<Finding> {
        val graph = BookGraph.parse(additional + (path to text))
        val resources = BookResources(path, graph, (files + bib.keys).map { ResourceFile(it, 10) })
        return DocumentHealth.inspect(graph, resources, bib)
    }

    @Test fun referencesBelongToOneCompilationAndUseExplicitLabels() {
        val issues = inspect("""
            # Book {#book}
            .include {part.qd}
            .ref id:{part} .ref {only-in-site}
            [Home](#book) [Valid slug](#implicit) [Miss](#missing)
            [Page](site.qd#only-in-site)
            # Implicit
            .var {used} {hello}
            .var {spare} {hello}
            .include {paper}
        """.trimIndent(), mapOf(
            "project/part.qd" to "## Chapter {#part}\n\n.used\n\n### Duplicate {#part}",
            "project/site.qd" to "# Site {#only-in-site}",
        ))
        assertEquals(setOf(Check.DUPLICATE_ID, Check.MISSING_ID, Check.UNUSED_VAR, Check.FRAGMENT),
            issues.map { it.check }.toSet())
        assertEquals("only-in-site", issues.single { it.check == Check.MISSING_ID }.detail)
        assertEquals("spare", issues.single { it.check == Check.UNUSED_VAR }.detail)
        assertEquals("missing", issues.single { it.check == Check.FRAGMENT }.detail)
    }

    @Test fun markersAvoidCodeCommentsEscapesMetadataAndEmoji() {
        val text = "---\ntext: TODO\n---\n# Start\n\n####! Jump {#used}\n\n#\n" +
            "\n<!-- TODO finish this .ref {not-here} -->\n\n`FIXME` 👨‍👩‍👦\n" +
            "```kotlin \"Snippet\" {#example}\n// TODO .ref {fake} {#fake} \u200B\n```\n\n" +
            "See .ref {example} .ref {used}.\n\\{#literal} .ref {lost}\nhel\u200Blo"
        val issues = inspect(text)
        assertEquals(1, issues.count { it.check == Check.TODO })
        assertEquals("lost", issues.single { it.check == Check.MISSING_ID }.detail)
        assertFalse(issues.toString(), issues.any { it.check == Check.UNUSED_ID })
        assertEquals(1, issues.count { it.check == Check.EMPTY_HEADING })
        val changes = issues.mapNotNull { it.fix }.sortedByDescending { it.start }
        assertEquals(2, changes.size)
        val result = changes.fold(text) { s, c -> s.replaceRange(c.start, c.end, c.value) }
        assertEquals(text.replace("####!", "##!").replace("hel\u200Blo", "hello"), result)
    }

    @Test fun distinguishBrokenPathsFromPassthroughFontsAndLibraries() {
        val issues = inspect("""
            .font {assets/local.ttf} heading:{GoogleFonts:Roboto} code:{Arial}
            ![](@/logo.png)
            ![View](images/view.png)
            .image url:{detail.jpg} label:{Image} title:{Zoom} ref:{lens}
            .ref {lens}
            [External](https://example.invalid/)
            .csv {data.csv}
            .include {paper}
            .read {.buildpath {test}}
            .read {../shared.txt}
            .include {child.qd}
        """.trimIndent(), mapOf("project/child.qd" to ".include {main.qd}"),
            listOf("project/assets/local.ttf", "project/images/view.png", "project/public/logo.png",
                "project/public/icon.png", "project/data.csv", "shared.txt", "project/unused.webp"))
        assertEquals("detail.jpg", issues.single { it.check == Check.MISSING_FILE }.detail)
        assertEquals("unused.webp", issues.single { it.check == Check.UNUSED_RESOURCE }.detail)
        assertEquals(1, issues.count { it.check == Check.IMAGE_DESCRIPTION })
        assertEquals(1, issues.count { it.check == Check.IMAGE_CAPTION })
        assertEquals(1, issues.count { it.check == Check.OUTSIDE_ROOT })
        assertEquals(1, issues.count { it.check == Check.CYCLE })
        assertFalse(issues.toString(), issues.any { it.check == Check.MISSING_ID || it.check == Check.UNUSED_ID })
    }

    @Test fun bibliographyDiagnosticsPreserveKeysAndAvoidUnsupportedFormats() {
        val entries = Bibliography.parse("project/books.bib", "@book{X,}\n@book{X,}\n@book{Y,}")
        val issues = inspect(".cite {X, miss}\n.bibliography {books.bib}", bib = mapOf("project/books.bib" to entries))
        assertEquals(setOf(Check.DUPLICATE_CITE, Check.MISSING_CITE, Check.UNUSED_CITE), issues.map { it.check }.toSet())
        assertEquals("miss", issues.single { it.check == Check.MISSING_CITE }.detail)
        assertEquals(entries[1].offset, issues.single { it.check == Check.DUPLICATE_CITE }.offset)
        assertEquals("Y", issues.single { it.check == Check.UNUSED_CITE }.detail)
        assertEquals(Check.NO_BIB, inspect(".cite {X}").single().check)
        assertTrue(inspect(".cite {X}\n.bibliography {refs.json}", files = listOf("project/refs.json")).isEmpty())
    }

    @Test fun resourceListGroupsAllUsagesAndCanInsertNewOnes() {
        val graph = BookGraph.parse(mapOf(
            path to "![Path](plot.png)\n.include {sub/part.qd}\n.css {.read {styles.css}}",
            "project/sub/part.qd" to "![Path](../plot.png)\n.font heading:{../font.woff2}",
            "project/other.qd" to "![A](other.jpg)",
        ))
        val files = listOf("plot.png", "styles.css", "font.woff2", "other.jpg", "new (2).png", "public/logo.png")
            .map { ResourceFile("project/$it", 9) }
        val items = BookResources(path, graph, files).items.associateBy { it.name }
        assertEquals(2, items.getValue("plot.png").uses.size)
        assertEquals(".css {.read {styles.css}}", items.getValue("styles.css").markup(path, path))
        assertEquals(".font {../font.woff2}", items.getValue("font.woff2").markup("project/sub/part.qd", path))
        assertFalse("other.jpg" in items)
        assertEquals("![logo](@/logo.png)", items.getValue("logo.png").markup("project/sub/part.qd", path))
        assertEquals(listOf("new (2).png"), items.values.filter { it.unused }.map { it.name })
        val unused = items.values.single { it.unused }
        val page = BookPage(path, unused.markup(path, path))
        assertEquals(unused.path, page.links.single().target(path))
    }

    @Test fun explicitFunctionImageCanBeReferencedAndRelocated() {
        val text = ".image {pic.png} label:{A} ref:{first}\n\n.ref id:{first}"
        val anchors = QuarkdownReferenceParser.computeAnchors(text).filter { it.referenceText == "first" }
        assertEquals(setOf("label", "ref"), anchors.map { it.referenceType }.toSet())
        for (anchor in anchors) assertEquals("first", text.substring(anchor.start, anchor.end))
        val fresh = BookPage(path, ".image {pic.png} label:{A}")
        val edit = BookReferences.addLabel(fresh, fresh.outline.single(), "added")!!
        assertEquals(" ref:{added}", edit.value)
        val page = BookPage(path, ".include {sub/part.qd}")
        val chapter = BookPage("project/sub/part.qd", ".include {paper}\n![L](@/logo.png)\n.font {local.ttf}")
        assertEquals(".include {paper}\n![L](@/logo.png)\n.font {sub/local.ttf}",
            SectionEdits.inline(page, 0, chapter)!!.value)
    }
}
