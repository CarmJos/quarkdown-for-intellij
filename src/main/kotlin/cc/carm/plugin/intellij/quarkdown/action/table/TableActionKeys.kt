package cc.carm.plugin.intellij.quarkdown.action.table

import cc.carm.plugin.intellij.quarkdown.lang.table.QuarkdownTableModificationUtils
import com.intellij.openapi.actionSystem.DataKey
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.editor.Document

/** Captured at click time, before asynchronous toolbar population. */
internal class TableSnapshot(private val source: Document, private val block: QuarkdownTableModificationUtils.TableBlock) {
    private val stamp = source.modificationStamp

    fun currentBlock(document: Document) = block.takeIf { document === source && document.modificationStamp == stamp }
}

internal object TableActionKeys {
    val TABLE = DataKey.create<TableSnapshot>("QuarkdownTableBarSnapshot")
    val ROW_INDEX = DataKey.create<Int>("QuarkdownTableBarRowIndex")
    val COLUMN_INDEX = DataKey.create<Int>("QuarkdownTableBarColumnIndex")
    fun putRowSnapshot(sink: DataSink, snapshot: TableSnapshot, rowIndex: Int) {
        sink[TABLE] = snapshot
        sink[ROW_INDEX] = rowIndex
    }

    fun putColumnSnapshot(sink: DataSink, snapshot: TableSnapshot, columnIndex: Int) {
        sink[TABLE] = snapshot
        sink[COLUMN_INDEX] = columnIndex
    }
}

internal object TableActionPlaces {
    const val TABLE_INLAY_TOOLBAR = "QuarkdownTableInlayToolbar"
}
