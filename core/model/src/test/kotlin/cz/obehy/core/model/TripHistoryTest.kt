package cz.obehy.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

class TripHistoryTest {
    // Wednesday to the Tuesday after next.
    private val since = LocalDate.of(2026, 11, 25)
    private val until = LocalDate.of(2026, 12, 8)

    private fun run(date: LocalDate): PastRun {
        val delay = PastDelay(1, Punctuality.OnTime)
        return PastRun(date, cancelled = false, delay, delay, delay)
    }

    @Test
    fun `a history that starts midweek still has its weeks from Monday`() {
        val ran = run(since.plusDays(5))
        val weeks = TripHistory(since, until, null, 0, listOf(ran), emptyList()).weeks()

        assertEquals(3, weeks.size)
        assertEquals(setOf(7), weeks.map { it.size }.toSet())
        assertEquals(listOf(null, null, since), weeks.first().take(3).map { it?.date })
        assertEquals(listOf(until) + List(5) { null }, weeks.last().drop(1).map { it?.date })
        weeks.forEach { week ->
            week.forEachIndexed { index, day -> day?.let { assertEquals(DayOfWeek.entries[index], it.date.dayOfWeek) } }
        }
        assertEquals(ran, weeks[1].first()?.run)
        assertNull(weeks[1].last()?.run)
    }
}
