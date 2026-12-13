package cc.carm.plugin.intellij.quarkdown.lang.table

import cc.carm.plugin.intellij.quarkdown.lang.table.QuarkdownTableParser.Alignment
import cc.carm.plugin.intellij.quarkdown.lang.table.QuarkdownTableParser.Table

/**
 * CSV and spreadsheet clipboard data. Keep the fields as strings: leading zeroes,
 * trailing empty cells and embedded newlines must survive a trip through the grid.
 */
internal object DelimitedTable {
    const val MAX_BYTES = 2 * 1024 * 1024
    const val MAX_ROWS = 10_000
    const val MAX_COLUMNS = 256
    const val MAX_CELLS = 100_000

    fun fits(rows: Int, columns: Int) =
        rows in 1..MAX_ROWS && columns in 1..MAX_COLUMNS && rows * columns <= MAX_CELLS

    /** Conservative automatic detection. A single line of commas is usually prose or code. */
    fun detect(raw: String, explicit: Boolean = false): List<List<String>>? {
        if (raw.length > MAX_BYTES || raw.isBlank()) return null
        for (delimiter in listOf('\t', ',', ';')) {
            if (delimiter !in raw) continue
            val rows = parse(raw, delimiter) ?: continue
            val width = rows.maxOf { it.size }
            if (width < 2) continue
            if (!explicit && (rows.size < 2 || rows.any { it.size != width })) continue
            if (!explicit && delimiter != '\t' && rows.all { it.first().isBlank() }) continue
            return rows
        }
        return null
    }

    /** RFC 4180 quoting, also used by spreadsheet programs for multi-line TSV fields. */
    fun parse(raw: String, delimiter: Char): List<List<String>>? {
        if (raw.isEmpty() || raw.length > MAX_BYTES) return null
        val data = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var closed = false
        var width = 0
        var i = 0
        while (i <= data.length) {
            val eof = i == data.length
            val ch = if (eof) '\n' else data[i]
            when {
                quoted && eof -> return null
                quoted && ch == '"' -> {
                    if (data.getOrNull(i + 1) == '"') {
                        field.append('"')
                        i++
                    } else {
                        quoted = false
                        closed = true
                    }
                }
                quoted -> field.append(ch)
                ch == delimiter || ch == '\n' -> {
                    if (eof && row.isEmpty() && field.isEmpty() && !closed) break
                    if (row.size >= MAX_COLUMNS) return null
                    row += field.toString()
                    field.clear()
                    closed = false
                    if (ch == '\n') {
                        width = maxOf(width, row.size)
                        if (!fits(rows.size + 1, width)) return null
                        rows += row
                        row = mutableListOf()
                    }
                }
                closed && ch != ' ' -> return null
                closed -> Unit
                ch == '"' && field.isEmpty() -> quoted = true
                else -> field.append(ch)
            }
            i++
        }
        return rows.takeIf { it.isNotEmpty() }
    }

    fun toTsv(matrix: List<List<String>>): String = matrix.joinToString("\n") { row ->
        row.joinToString("\t") { cell ->
            // One-column TSV has no tab marker. Quote ambiguous values so it cannot be mistaken for CSV.
            val single = row.size == 1 && (cell.isEmpty() || matrix.size > 1 && cell.any { it == ',' || it == ';' })
            if (single || cell.any { it in "\t\n\r\"" }) {
                "\"" + cell.replace("\"", "\"\"") + "\""
            } else cell
        }
    }

    fun toTable(matrix: List<List<String>>, hasHeader: Boolean, alignNumbers: Boolean): Table {
        val columns = matrix.maxOf { it.size }
        val padded = matrix.map { it + List(columns - it.size) { "" } }
        val headers = if (hasHeader) padded.first() else List(columns) { "" }
        val body = if (hasHeader) padded.drop(1) else padded
        val alignments = List(columns) { col ->
            if (alignNumbers && isNumeric(body, col)) Alignment.RIGHT else Alignment.NONE
        }
        return Table(headers, body, alignments)
    }

    private fun isNumeric(rows: List<List<String>>, column: Int): Boolean {
        val values = rows.map { it.getOrNull(column).orEmpty().trim() }.filter { it.isNotEmpty() }
        return values.isNotEmpty() && values.all { it.toBigDecimalOrNull() != null }
    }

    fun transpose(rows: List<List<String>>): List<List<String>> =
        List(rows.maxOfOrNull { it.size } ?: 0) { column -> rows.map { it.getOrNull(column).orEmpty() } }

    /** Keep the heading and put empty values at the bottom in both directions. */
    fun sort(rows: List<List<String>>, column: Int, descending: Boolean): List<List<String>> {
        val body = rows.drop(1)
        val numeric = isNumeric(body, column)
        val sorted = body.sortedWith { a, b ->
            val x = a.getOrNull(column).orEmpty().trim()
            val y = b.getOrNull(column).orEmpty().trim()
            when {
                x.isEmpty() || y.isEmpty() -> x.isEmpty().compareTo(y.isEmpty())
                else -> {
                    val order = if (numeric) x.toBigDecimal().compareTo(y.toBigDecimal()) else x.compareTo(y, ignoreCase = true)
                    if (descending) -order else order
                }
            }
        }
        return rows.take(1) + sorted
    }

    /** Rows are line-oriented in both Quarkdown syntaxes. */
    fun sourceCell(value: String): String =
        value.replace("\r\n", "\n").replace('\r', '\n').replace("\n", " .br ")
}
