package io.github.meldgrove.health.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RunsTest {
    private fun at(vararg minutes: Int) = minutes.map { Sample(Metric.HEART_RATE, it * MINUTE, it * MINUTE, 0, 60.0 + it) }

    @Test
    fun `a gap splits the line`() {
        val runs = runs(at(0, 1, 2, 60, 61))
        assertEquals(listOf(3, 2), runs.map { it.size })
        assertNull(closest(runs, 30 * MINUTE))
        assertEquals(62.0, closest(runs, 4 * MINUTE)!!.value, 0.0)
    }

    @Test
    fun `a rest splits a line with a short gap`() {
        val row = at(0, 1, 2, 6, 7)
        assertEquals(1, runs(row).size)
        val rounds = runs(row, shortest = MINUTE)
        assertEquals(listOf(3, 2), rounds.map { it.size })
        assertEquals(66.0, closest(rounds, 6 * MINUTE)!!.value, 0.0)
        assertNull(closest(rounds, 4 * MINUTE, within = MINUTE))
    }

    @Test
    fun `a device that measures twice an hour has no gaps`() = assertEquals(1, runs(at(0, 30, 60, 90)).size)

    /** Every [every] minutes at 60, but every second at 150 during the last of so many [hours]. */
    private fun day(every: Int, hours: Int = 24) = (0 until (hours - 1) * 60 step every).map { it * 60 to 60.0 }.plus(((hours - 1) * 3600 until hours * 3600).map { it to 150.0 })
        .map { (second, value) -> Sample(Metric.HEART_RATE, second * 1000L, second * 1000L, 0, value) }

    @Test
    fun `a workout measured every second changes nothing for the rest of the day`() {
        for (every in listOf(1, 5, 10, 30)) {
            val day = day(every)
            assertEquals("every $every minutes", 1, runs(day).size)
            assertEquals(24 * HOUR, lengths(day).sum())
            assertEquals((23 * 60 + 150) / 24.0, average(day)!!, .001)
        }
    }

    @Test
    fun `the last reading of a workout does not last into the rest after it`() {
        val workout = (0 until 3600).map { Sample(Metric.HEART_RATE, it * 1000L, it * 1000L, 0, 150.0) }
        val rest = (3..8).map { Sample(Metric.HEART_RATE, it * HOUR / 2, it * HOUR / 2, 0, 60.0) }
        val lengths = lengths(workout + rest)
        assertEquals(HOUR, lengths.take(3600).sum())
        assertEquals(List(6) { HOUR / 2 }, lengths.drop(3600))
    }

    @Test
    fun `a device that measures more rarely after a workout is noticed at once`() {
        val workout = (0 until 600).map { Sample(Metric.HEART_RATE, it * 1000L, it * 1000L, 0, 150.0) }
        val rest = (1..3).map { Sample(Metric.HEART_RATE, it * 10 * MINUTE, it * 10 * MINUTE, 0, 60.0) }
        assertEquals("only of the first nobody knows how long it held", listOf(1000L, 10 * MINUTE, 10 * MINUTE), lengths(workout + rest, end = 40 * MINUTE).drop(600))
        assertEquals("nor does the line", listOf(601, 2), runs(workout + rest, 2 * MINUTE).map { it.size })
    }

    @Test
    fun `a rest is no time of a workout's cadence`() {
        val strides = (0 until 60).map { it to 150.0 } + (120 until 180).map { it to 60.0 }
        assertEquals(105.0, average(strides.map { (second, value) -> Sample(Metric.STEP_CADENCE, second * 1000L, second * 1000L, 0, value) }, 180_000, REST)!!, .001)
    }

    @Test
    fun `the line breaks where time is not measured`() {
        val readings = at(0, 1, 2, 5, 6, 7)
        assertEquals(6 * MINUTE, lengths(readings, end = 8 * MINUTE).sum())
        assertEquals(listOf(3, 3), runs(readings, 2 * MINUTE).map { it.size })
    }

    @Test
    fun `two readings count the time between them`() = assertEquals(listOf(HOUR / 2, HOUR / 2), lengths(at(0, 30), end = HOUR))

    @Test
    fun `an average counts the last reading until the end`() =
        assertEquals((60 * 2 + 150 / 6.0) / (2 + 1 / 6.0), average(listOf(60.0, 60.0, 150.0).mapIndexed { i, it -> Sample(Metric.HEART_RATE, i * MINUTE, i * MINUTE, 0, it) }, 2 * MINUTE + 10_000)!!, .001)

    @Test
    fun `a gap counts as long as the reading before it, also in a part with many readings`() {
        val seconds = (0..59).map { Sample(Metric.HEART_RATE, it * 1000L, it * 1000L, 0, 180.0) }
        assertEquals(MINUTE, lengths(seconds, end = HOUR).sum())
        assertEquals(MINUTE, lengths(seconds).sum())
        assertEquals(listOf(MINUTE, MINUTE, MINUTE), lengths(at(0, 1, 50)))
    }

    @Test
    fun `two readings far apart are no line`() {
        val runs = runs(at(0, 480))
        assertEquals(2, runs.size)
        assertNull(closest(runs, 240 * MINUTE))
    }

    @Test
    fun `no readings have no average`() {
        assertNull(average(emptyList()))
        assertEquals(60.0, average(at(0))!!, 0.0)
    }

    @Test
    fun `nothing gives nothing`() = assertEquals(emptyList<List<Sample>>(), runs(emptyList()))
}
