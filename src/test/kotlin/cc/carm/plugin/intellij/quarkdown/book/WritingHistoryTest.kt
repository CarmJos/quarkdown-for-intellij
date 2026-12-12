package cc.carm.plugin.intellij.quarkdown.book

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class WritingHistoryTest {
    @Test fun dailyNetChangeIsPerBookAndSurvivesRestart() {
        val history = WritingHistory()
        val date = LocalDate.of(2026, 12, 1)
        history.goal = 1200
        assertEquals(0, history.delta("one", 1000, date))
        assertEquals(20, history.delta("one", 1020, date))
        assertEquals(0, history.delta("two", 30, date))
        val restored = WritingHistory().apply { loadState(history.state) }
        assertEquals(1200, restored.goal)
        assertEquals(-5, restored.delta("one", 995, date))
        assertEquals(0, restored.delta("one", 995, date.plusDays(1)))
    }

    @Test fun sectionsIncludeNestedHeadingsWithoutDoubleCounting() {
        val page = BookPage("one.qd", "# First\n\nABC\n\n## Part\n\n中\n\n# Second\n\n123")
        assertEquals(listOf(4, 2), page.sections.map { it.second.total })
        assertEquals(page.stats.total, page.sections.sumOf { it.second.total })
    }
}
