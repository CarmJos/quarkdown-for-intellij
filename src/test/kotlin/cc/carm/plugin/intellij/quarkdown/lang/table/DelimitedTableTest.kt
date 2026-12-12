package cc.carm.plugin.intellij.quarkdown.lang.table

import cc.carm.plugin.intellij.quarkdown.lang.table.QuarkdownTableParser.Alignment
import org.junit.Assert.*
import org.junit.Test

class DelimitedTableTest {
    @Test fun excelAndQuotedCsv() {
        val raw = "\uFEFFName,Note,Value,\r\n\"Abc, Ltd\",\"one\r\n\"\"two\"\"\",0009,\r\n"
        val parsed = checkNotNull(DelimitedTable.detect(raw))
        assertEquals(listOf("Abc, Ltd", "one\n\"two\"", "0009", ""), parsed[1])
        val table = DelimitedTable.toTable(parsed, hasHeader = true, alignNumbers = true)
        assertEquals(listOf(Alignment.NONE, Alignment.NONE, Alignment.RIGHT, Alignment.NONE), table.alignments)
        assertEquals(parsed, DelimitedTable.parse(DelimitedTable.toTsv(parsed), '\t'))
        assertTrue(QuarkdownTableParser.build(table).last().contains("one .br \"two\""))
    }

    @Test fun noImplicitImportForAmbiguousOrMalformedText() {
        assertNull(DelimitedTable.detect("Hello, world"))
        assertNull(DelimitedTable.detect("hello, there\nordinary prose"))
        assertNull(DelimitedTable.detect("A\tB\n\"unclosed\tsecond"))
        assertNull(DelimitedTable.parse("x,".repeat(260), ','))
        assertNull(DelimitedTable.detect("foo\nbar"))
        assertNotNull(DelimitedTable.detect("A;B\n1;2\n"))
        assertNotNull(DelimitedTable.detect("A\tB\n1\t\n"))
        assertEquals(listOf("A", "B"), DelimitedTable.detect("A,B", explicit = true)?.single())
    }

    @Test fun escapedPipesSurviveAnEdit() {
        val matrix = listOf(listOf("X", "Y"), listOf("a|b", "c\\|d"))
        val lines = QuarkdownTableParser.build(DelimitedTable.toTable(matrix, true, false))
        val table = checkNotNull(QuarkdownTableParser.parse(lines))
        assertEquals(2, table.columnCount)
        assertEquals(listOf("a\\|b", "c\\|d"), table.rows.single())
        assertEquals(lines, QuarkdownTableParser.build(table))
    }

    @Test fun headerlessAndRagged() {
        val matrix = listOf(listOf("x"), listOf("y", "12"))
        val table = DelimitedTable.toTable(matrix, false, false)
        assertEquals(listOf("", ""), table.headers)
        assertEquals(listOf("x", ""), table.rows.first())
        assertEquals(listOf(listOf("x", "y"), listOf("", "12")), DelimitedTable.transpose(matrix))
    }

    @Test fun stableNumericSort() {
        val matrix = listOf("Score", "", "10", "2", "02").map { listOf(it) }
        assertEquals(listOf("Score", "2", "02", "10", ""), DelimitedTable.sort(matrix, 0, false).flatten())
        assertEquals(listOf("Score", "10", "2", "02", ""), DelimitedTable.sort(matrix, 0, true).flatten())
    }
}
