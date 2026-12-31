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

    @Test
    fun `nothing gives nothing`() = assertEquals(emptyList<List<Sample>>(), runs(emptyList()))
}
