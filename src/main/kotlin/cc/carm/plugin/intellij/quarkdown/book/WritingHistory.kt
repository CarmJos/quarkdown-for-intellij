package cc.carm.plugin.intellij.quarkdown.book

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import java.time.LocalDate

/** Per-user, per-project writing progress. Counts only, no prose is persisted. */
@State(name = "QuarkdownWritingHistory", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
@Service(Service.Level.PROJECT)
internal class WritingHistory : PersistentStateComponent<WritingHistory.Values> {
    class Values {
        var day: String = ""
        var goal: Int = 500
        var baselines: MutableMap<String, Int> = mutableMapOf()
    }

    private var current = Values()
    override fun getState(): Values = current
    override fun loadState(state: Values) { current = state }

    var goal: Int
        get() = current.goal.coerceIn(1, 1_000_000)
        set(value) { current.goal = value.coerceIn(1, 1_000_000) }

    /** Net change since this book was first observed today. Undo and deletions are reflected. */
    fun delta(path: String, count: Int, date: LocalDate = LocalDate.now()): Int {
        val today = date.toString()
        if (current.day != today) {
            current.day = today
            current.baselines.clear()
        }
        return count - current.baselines.getOrPut(path) { count }
    }
}
