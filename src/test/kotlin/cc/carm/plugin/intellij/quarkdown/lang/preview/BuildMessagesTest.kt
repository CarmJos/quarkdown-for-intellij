package cc.carm.plugin.intellij.quarkdown.lang.preview

import cc.carm.plugin.intellij.quarkdown.book.BookGraph
import org.junit.Assert.*
import org.junit.Test

class BuildMessagesTest {
    private val root = "C:/My Book/main.qd"
    private val child = "C:/My Book/part one/intro.qd"
    private val graph = BookGraph.parse(mapOf(
        root to ".include {part one/intro.qd}\n.include {other/intro.qd}",
        child to "# Intro\n\nThis .unknown {oops} was wrong.\n\n.include {absent.qd}",
        "C:/My Book/other/intro.qd" to "## Intro\n",
        "C:/Else/book.qd" to ".unknown {unrelated}",
    ))
    private val messages = BuildMessages(root, graph)

    @Test fun recognizePathsWithoutGuessing() {
        val text = "Error at C:\\My Book\\part one\\intro.qd:12:4: message"
        val link = messages.locate(text)!!
        assertEquals(child, link.file)
        assertEquals(11, link.line)
        assertEquals(3, link.column)
        assertEquals("C:\\My Book\\part one\\intro.qd:12:4", text.substring(link.start, link.end))
        assertEquals(child, messages.locate("part one/intro.qd(2, 4) warning")!!.file)
        assertEquals(root, messages.locate("main.qd:7")!!.file)
        assertNull(messages.locate("intro.qd:4:4"))
        assertNull(messages.locate("C:/outside/main.qd:1"))
        assertNull(messages.locate("unrelated.qd:23:4"))
        assertNull(messages.locate("at com.quarkdown.core.Lexer(lexer.kt:12)"))
    }

    @Test fun resolveActualCompilerOutputFromNestedSource() {
        val text = "com.quarkdown.core.function.error.UnresolvedReferenceException: Unresolved reference: unknown"
        val link = messages.locate(text)!!
        assertEquals("unknown", text.substring(link.start, link.end))
        assertEquals(child, link.file)
        assertEquals(2, link.line)
        assertEquals(5, link.column)
        val other = "Cannot call function include(String path) with arguments (absent.qd): " +
            "File C:\\My Book\\part one\\absent.qd does not exist."
        assertEquals(child, messages.locate(other)!!.file)
        assertEquals(4, messages.locate(other)!!.line)
        assertNull(messages.locate("Cannot call function include(String path)"))
        assertNull(messages.locate("Unresolved reference: abc"))
    }
}
