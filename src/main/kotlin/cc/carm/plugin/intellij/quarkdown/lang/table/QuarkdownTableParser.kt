package cc.carm.plugin.intellij.quarkdown.lang.table

/**
 * Parses and builds Quarkdown table syntax.
 *
 * Kept free of IntelliJ dependencies so it can be unit-tested in isolation.
 *
 * Table syntax (CommonMark/GFM-style, as used by Quarkdown):
 * ```
 * | Header 1 | Header 2 | Header 3 |
 * |:---------|:--------:|---------:|
 * | Cell 1   | Cell 2   | Cell 3   |
 * ```
 *
 * The separator row encodes per-column alignment:
 *  - `:---`  → left-aligned
 *  - `:---:` → centered
 *  - `---:`  → right-aligned
 *  - `---`   → no explicit alignment
 *
 * A cell only needs **one** dash, exactly like GFM: `-`, `:-`, `-:` and `:-:` are valid
 * separator cells (Quarkdown renders them all), so a table such as
 * `| :-------: | ---: | :-------: | -: |` is recognised even though one cell is short.
 */
object QuarkdownTableParser {

    enum class Alignment(val separator: String) {
        NONE("---"),
        LEFT(":---"),
        CENTER(":---:"),
        RIGHT("---:");

        companion object {
            fun fromSeparator(raw: String): Alignment {
                val s = raw.trim()
                return when {
                    s.startsWith(":") && s.endsWith(":") -> CENTER
                    s.startsWith(":") -> LEFT
                    s.endsWith(":") -> RIGHT
                    else -> NONE
                }
            }
        }
    }

    /** A parsed Quarkdown table. */
    data class Table(
        val headers: List<String>,
        val rows: List<List<String>>,
        val alignments: List<Alignment>
    ) {
        val columnCount: Int get() = headers.size
        val rowCount: Int get() = rows.size
    }

    /** True when [line] looks like a table separator row (`| --- | :---: |`). */
    private val separatorRegex = Regex("""^\|?\s*(?::?-+:?)(?:\s*\|\s*(?::?-+:?))*\s*\|?$""")

    /**
     * True when [line] is a table separator row: cells made of one or more dashes with
     * optional alignment colons (`| --- | :---: |`, or the GFM minimum `| - |`).
     *
     * Shared by the parser, the gutter marker, the floating table editor and the status
     * bar so the rule cannot drift between them. Quarkdown (CommonMark/GFM) renders a
     * separator cell with a single dash, so requiring more than one hid every table that
     * used one — including a whole appendix of them.
     */
    fun isSeparatorRow(line: CharSequence): Boolean = separatorRegex.matches(line.trim())

    /** Count preceding backslashes so escaped pipes do not create phantom columns. */
    internal fun isDelimiter(line: String, index: Int): Boolean {
        if (line.getOrNull(index) != '|') return false
        var previous = index - 1
        while (previous >= 0 && line[previous] == '\\') previous--
        return (index - previous) % 2 == 1
    }

    private fun sourceCell(cell: String): String {
        val value = DelimitedTable.sourceCell(cell)
        if ('|' !in value) return value
        return buildString {
            for ((index, c) in value.withIndex()) {
                if (isDelimiter(value, index)) append('\\')
                append(c)
            }
        }
    }

    /**
     * Parses the given table lines (typically the consecutive `|`-containing lines of
     * a document). Returns `null` when [lines] does not form a valid table
     * (missing header or separator).
     *
     * Every cell is preserved: when a data row is wider than the header, the header is
     * widened with blank names instead of the extra cells being dropped.
     */
    fun parse(lines: List<String>): Table? {
        val cleaned = lines.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.size < 2) return null

        // First line is the header, second the separator.
        val headerLine = cleaned[0]
        if (!headerLine.contains('|')) return null
        val separatorLine = cleaned[1]
        if (!isSeparatorRow(separatorLine)) return null

        val headers = splitCells(headerLine)
        if (headers.isEmpty()) return null

        val alignments = splitCells(separatorLine).map { Alignment.fromSeparator(it) }

        // Remaining lines are data rows; skip any table separators just in case.
        val dataRows = cleaned.drop(2).filter { !isSeparatorRow(it) }
            .map { splitCells(it).toMutableList() }
        // Unify the table width: every row must fit, so the header is *widened* rather
        // than longer rows being truncated — dropping cells beyond the header count
        // would silently lose content when the table is edited or converted.
        val width = maxOf(headers.size, dataRows.maxOfOrNull { it.size } ?: 0)
        val widenedHeaders = headers + List(width - headers.size) { "" }
        for (row in dataRows) {
            while (row.size < width) row.add("")
        }
        val rows = dataRows.map { it.toList() }

        return Table(widenedHeaders, rows, alignments)
    }

    /** Splits a table row into cells, removing the outer pipes. */
    private fun splitCells(line: String): List<String> {
        val trimmed = line.trim()
        var start = if (trimmed.startsWith('|')) 1 else 0
        return buildList {
            for (i in start until trimmed.length) {
                if (!isDelimiter(trimmed, i)) continue
                add(trimmed.substring(start, i).trim())
                start = i + 1
            }
            if (start < trimmed.length) add(trimmed.substring(start).trim())
        }
    }

    /**
     * Builds the Quarkdown table source lines from the given data. Cells are padded to
     * a common column width so the source stays aligned and readable.
     *
     * Each column is at least as wide as its alignment marker (e.g. `:---:`), and the
     * separator row is built from the alignment so every cell matches the header/data
     * column width exactly (e.g. a centered column of width 8 renders as `:------:`).
     */
    fun build(table: Table): List<String> {
        val headers = table.headers.map(::sourceCell)
        val rows = table.rows.map { it.map(::sourceCell) }
        val columns = table.columnCount
        val alignments = table.alignments.padTo(columns, Alignment.NONE)
        val colWidths = IntArray(columns) { 0 }
        for (c in 0 until columns) {
            var width = headers[c].length
            for (row in rows) {
                if (c < row.size) width = maxOf(width, row[c].length)
            }
            // The separator marker must always fit into the column.
            // One very long field in a large CSV must not pad every row to megabytes.
            val limit = (4_000_000L / (rows.size + 2) / maxOf(columns, 1)).toInt()
            colWidths[c] = maxOf(minOf(width, limit), alignments[c].separator.length)
        }

        val lines = mutableListOf<String>()

        // Header row.
        val headerRow = headers.mapIndexed { c, h -> padCell(h, colWidths[c]) }.joinToString(" | ", "| ", " |")
        lines += headerRow

        // Separator row with alignment markers, matching the column widths exactly.
        val sepRow = (0 until columns).map { c -> buildSeparatorCell(alignments[c], colWidths[c]) }
            .joinToString(" | ", "| ", " |")
        lines += sepRow

        // Data rows.
        for (row in rows) {
            val cells = (0 until columns).map { c ->
                val value = if (c < row.size) row[c] else ""
                padCell(value, colWidths[c])
            }.joinToString(" | ", "| ", " |")
            lines += cells
        }

        return lines
    }

    /**
     * Builds a single separator cell that fills [width] and encodes [alignment]:
     *  - NONE   → `-----`
     *  - LEFT   → `:----`
     *  - RIGHT  → `----:`
     *  - CENTER → `:----:`
     *
     * [width] is guaranteed to be at least the marker's minimum length, so the
     * produced cell always re-parses to the same [alignment].
     */
    private fun buildSeparatorCell(alignment: Alignment, width: Int): String = when (alignment) {
        Alignment.NONE -> "-".repeat(width)
        Alignment.LEFT -> ":" + "-".repeat(width - 1)
        Alignment.RIGHT -> "-".repeat(width - 1) + ":"
        Alignment.CENTER -> ":" + "-".repeat(width - 2) + ":"
    }

    private fun padCell(text: String, width: Int): String =
        if (text.length >= width) text else text + " ".repeat(width - text.length)

    private fun <T> List<T>.padTo(size: Int, value: T): List<T> {
        if (this.size >= size) return this
        return this + List(size - this.size) { value }
    }
}
