package io.github.meldgrove.health.core

import java.time.LocalDate
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangesTest {
    private val today = LocalDate.of(2026, 12, 31)

    private fun days(count: Int, source: (Int) -> String = { "band" }, value: (Int) -> Double) = (0 until count).associate { ago -> today.minusDays(ago.toLong()).let { it to DayValue(it, source(ago), value(ago)) } }

    private fun resting(days: Map<LocalDate, DayValue>) = Change.of(mapOf(Measure.RESTING to days), today).singleOrNull()

    /** Down by 4 within half a year. */
    private fun falling(ago: Int) = (52 + ago / 45.0 + (ago * 7 % 5) - 2).roundToInt().toDouble()

    @Test
    fun `shows what has moved over months`() {
        val change = resting(days(182, value = ::falling))!!
        assertEquals("4 bpm lower" to Meaning.GOOD, change.difference to change.meaning)
        assertEquals(26, change.weeks.size)
        assertEquals(today.minusDays(181), change.since)
        assertEquals("steady", null, resting(days(182) { 52.0 + it * 7 % 5 }))
        assertEquals("too short", null, resting(days(70, value = ::falling)))
    }

    @Test
    fun `a new device is no change`() {
        assertEquals(null, resting(days(182, { if (it < 60) "new" else "old" }) { if (it < 60) 50.0 else 60.0 }))
        val change = resting(days(182, { if (it < 120) "new" else "old" }, ::falling))!!
        assertEquals("only since then", today.minusDays(118), change.since)
        assertEquals("the device is no longer worn", null, resting(days(182, value = ::falling).filterKeys { it < today.minusDays(20) }))
    }

    @Test
    fun `a week without enough values is missing, and today's steps do not count yet`() {
        val change = resting(days(182, value = ::falling) - (30L..36).map(today::minusDays).toSet())!!
        assertEquals(1, change.weeks.count { it.value == null })
        val steps = Change.of(mapOf(Measure.STEPS to days(183) { if (it == 0) 10.0 else 9000.0 - 15 * it + it * 7 % 5 }), today).single()
        assertEquals(today.minusDays(1), steps.weeks.last().from.plusDays(6))
        assertEquals("2,309 more", steps.difference)
        assertEquals("as exact as the values beside it", "22 more", Measure.STEPS.difference(7998.0, 7976.0))
    }

    @Test
    fun `chance alone is a change for at most one in twenty`() {
        val wrong = (1..400).count { seed ->
            val random = Random(seed)
            fun row() = List(12) { random.nextDouble() }.sum().minus(6).let { first ->
                generateSequence(first) { .6 * it + sqrt(1 - .36) * (List(12) { random.nextDouble() }.sum() - 6) }.take(182).toList()
            }
            Change.of(listOf(Measure.RESTING, Measure.HRV, Measure.SLEEP, Measure.STEPS, Measure.WEIGHT).associateWith { row().let { row -> days(182) { 60 + 3 * row[it] } } }, today).isNotEmpty()
        }
        assertTrue("$wrong of 400", wrong <= 20)
    }
}
