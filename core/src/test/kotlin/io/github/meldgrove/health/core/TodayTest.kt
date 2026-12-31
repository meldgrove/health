package io.github.meldgrove.health.core

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TodayTest {
    private val today = LocalDate.of(2026, 3, 1)
    private fun days(vararg values: Double, from: Long = 1) = values.withIndex().associate { today.minusDays(it.index + from) to it.value }
    private fun hours(value: Double) = value * HOUR
    private fun steps(hour: Int, value: Double, minutes: Long = 60) = (hour * HOUR).let { Sample(Metric.STEPS, it, it + minutes * MINUTE, 0, value) }

    @Test
    fun `a value that looks like the edge of the range does not differ`() {
        val usual = Usual(18.96, 19.4, 18.0, 20.0)
        assertEquals("19.0 to 19.4", Measure.BODY_FAT.range(usual))
        assertEquals(State.USUAL, usual.state(Measure.BODY_FAT, 18.96))
        assertEquals(State.BELOW, usual.state(Measure.BODY_FAT, 18.9))
        assertEquals(State.ABOVE, usual.state(Measure.BODY_FAT, 19.5))
        assertEquals("71.1 is more than 71.0", State.ABOVE, Usual(70.0, 71.0, 0.0, 1.0).state(Measure.WEIGHT, 71.05))
        assertEquals("501 to 520", Measure.STEPS.range(Usual(501.0, 520.0, 0.0, 1.0)))
        assertEquals("both are 6.7k", State.USUAL, Usual(6740.0, 9000.0, 0.0, 1.0).state(Measure.STEPS, 6660.0))
    }

    @Test
    fun `what differs most comes first, and the rest stays out`() {
        val values = mapOf(
            Measure.SLEEP to days(*DoubleArray(20) { hours(7 + it % 2.0) }) + (today to hours(6.0)),
            Measure.HRV to days(*DoubleArray(20) { 45.0 + it % 11 }) + (today to 30.0),
            Measure.RESTING to days(*DoubleArray(20) { 50.0 + it % 5 }) + (today to 52.0),
            Measure.WEIGHT to days(70.0, 71.0) + (today to 90.0),
        )
        val check = DayCheck(values, today)
        assertEquals(listOf(Measure.HRV, Measure.SLEEP), check.differs(DayCheck.MAIN))
        assertEquals(listOf(Measure.RESTING), check.same(DayCheck.MAIN))
        assertEquals("Shorter than usual", Measure.SLEEP.word(check.state(Measure.SLEEP)!!))
        assertNull("two values are not usual yet", check.state(Measure.WEIGHT))
    }

    @Test
    fun `a difference is good, bad or neither`() {
        fun both(measure: Measure) = measure.meaning(State.BELOW) to measure.meaning(State.ABOVE)
        assertEquals("more is better", Meaning.BAD to Meaning.GOOD, both(Measure.HRV))
        assertEquals("less is better", Meaning.GOOD to Meaning.BAD, both(Measure.RESTING))
        assertEquals("only faster says something", Meaning.OPEN to Meaning.BAD, both(Measure.BREATHING))
        assertEquals("depends on the person", Meaning.OPEN to Meaning.OPEN, both(Measure.WEIGHT))
        for (measure in Measure.entries) assertEquals(Meaning.OPEN, measure.meaning(State.USUAL))
    }

    @Test
    fun `a value that never changed can still differ`() {
        val values = mapOf(Measure.RESTING to days(*DoubleArray(10) { 50.0 }) + (today to 53.0))
        assertEquals(listOf(Measure.RESTING), DayCheck(values, today).differs(DayCheck.MAIN))
        assertEquals(3.0, Usual(50.0, 50.0, 50.0, 50.0).distance(Measure.RESTING, 53.0), 0.0)
    }

    @Test
    fun `only what is there on most days is missing`() {
        val values = mapOf(
            Measure.HRV to days(*DoubleArray(10) { 50.0 }),
            Measure.SLEEP to days(*DoubleArray(10) { 50.0 }) + (today to 50.0),
            Measure.WEIGHT to mapOf(today.minusDays(3) to 70.0, today.minusDays(10) to 71.0),
        )
        val check = DayCheck(values, today)
        assertEquals(listOf(Measure.HRV), check.missing(DayCheck.MAIN))
        assertEquals(today.minusDays(3) to 70.0, check.last(Measure.WEIGHT))
        assertNull(check.last(Measure.MUSCLE))
    }

    @Test
    fun `an average that is not over and activities are never compared`() {
        val values = listOf(Measure.HEART_RATE, Measure.ACTIVITIES).associateWith { days(*DoubleArray(20) { 60.0 }) + (today to 90.0) }
        assertEquals(emptyList<Measure>(), DayCheck(values, today).differs(Measure.entries))
    }

    @Test
    fun `steps are compared with the same time of other days`() {
        val before = (1L..10).associate { today.minusDays(it) to listOf(steps(9, 1000.0), steps(18, 7000.0)) }
        val samples = before + (today to listOf(steps(9, 1000.0)))
        val totals = mapOf(Measure.STEPS to samples.mapValues { (_, all) -> all.sumOf { it.value } })
        assertEquals(State.BELOW, DayCheck(totals, today).state(Measure.STEPS))
        assertEquals(State.USUAL, DayCheck(totals, today, StepTimes(samples, today, 12 * 60)).state(Measure.STEPS))
        assertEquals(State.BELOW, DayCheck(totals, today, StepTimes(samples, today, 20 * 60)).state(Measure.STEPS))
    }

    @Test
    fun `the same steps at the same minute are as usual`() {
        val samples = (0L..8).associate { today.minusDays(it) to listOf(steps(9, 500.0, 5)) }
        val check = DayCheck(mapOf(Measure.STEPS to samples.mapValues { 500.0 }), today, StepTimes(samples, today, 9 * 60 + 5))
        assertEquals(Usual(500.0, 500.0, 500.0, 500.0), check.usual(Measure.STEPS))
        assertEquals(State.USUAL, check.state(Measure.STEPS))

        // Records that begin and end within a minute, and more steps later on the other days.
        val half = MINUTE / 2
        val first = steps(9, 500.0, 5).let { it.copy(end = it.end + half) }
        val short = Sample(Metric.STEPS, first.start, first.start + half, 0, 40.0)
        val later = Sample(Metric.STEPS, first.end, first.end + MINUTE, 0, 100.0)
        val times = StepTimes(mapOf(today to listOf(first, short, later)), today, 0)
        assertEquals(listOf(40.0, 540.0, 640.0), listOf(9 * 60, 9 * 60 + 5, 9 * 60 + 6).map { times.at(today, it) })
        assertEquals("a sum of sixty parts", 1150.0, StepTimes(mapOf(today to listOf(steps(9, 1150.0))), today, 0).at(today, 600)!!, 0.0)
    }

    @Test
    fun `steps of a long record are spread over its time`() {
        val times = StepTimes(mapOf(today to listOf(steps(9, 600.0), steps(23, 60.0, 120))), today, 0)
        assertEquals(listOf(0.0, 50.0, 300.0, 600.0), listOf(9 * 60, 9 * 60 + 5, 9 * 60 + 30, 12 * 60).map { times.at(today, it)!! }.map { Math.round(it).toDouble() })
        assertEquals("nothing is lost at midnight", 660.0, times.at(today, 24 * 60)!!, 1e-6)
        assertNull(times.at(today.minusDays(1), 600))
    }

    @Test
    fun `the usual day has one source per day`() {
        val values = (1L..7).flatMap { listOf(SlotValue(today.minusDays(it), GADGETBRIDGE, 1, 60.0), SlotValue(today.minusDays(it), "other", 1, 90.0), SlotValue(today.minusDays(it), "other", 2, 90.0)) }
        assertEquals(listOf(null, Usual(60.0, 60.0, 60.0, 60.0), null), usualByTime(values, 3, today))
    }

    @Test
    fun `a trend compares each day with what was usual then`() {
        val values = (0L..60).associate { today.minusDays(it) to if (it < 28) 60.0 else 50.0 }
        val points = Trend.of(values, Period.MONTH, today).points
        assertEquals(50.0, points.first().usual!!.high, 0.0)
        assertEquals(60.0, points.last().usual!!.high, 0.0)
    }

    @Test
    fun `the day in a few words`() {
        fun headline(vararg now: Pair<Measure, Double?>) =
            DayCheck(now.associate { (measure, value) -> measure to days(*DoubleArray(20) { 50.0 }) + listOfNotNull(value?.let { today to it }) }, today).headline()
        assertEquals("1 value differs from usual", headline(Measure.HRV to 40.0, Measure.RESTING to null, Measure.WEIGHT to null))
        assertEquals("2 values differ from usual", headline(Measure.HRV to 40.0, Measure.RESTING to 60.0))
        assertEquals("Everything is as usual", headline(Measure.HRV to 50.0, Measure.RESTING to null))
        assertEquals("2 values are missing today", headline(Measure.HRV to null, Measure.RESTING to null, Measure.WEIGHT to 50.0))
        assertEquals("1 value is missing today", headline(Measure.HRV to null))
        assertEquals("nothing is usual yet", "Today", DayCheck(mapOf(Measure.HRV to mapOf(today to 50.0)), today).headline())
    }

    @Test
    fun tiles() {
        val tiles = Tiles.decode("STEPS,SLEEP:wide,STEPS:wide,SOMETHING_NEW")
        assertEquals(listOf(Tile(Measure.STEPS), Tile(Measure.SLEEP, true)), tiles.all)
        assertEquals("STEPS,SLEEP:wide", tiles.encode())
        assertEquals("nobody's choice is overwritten", emptyList<Tile>(), Tiles.decode("").all)
        assertEquals(Tiles.DEFAULT, Tiles.decode(Tiles.DEFAULT.encode()))
        val three = tiles.add(Measure.HEART_RATE).add(Measure.STEPS)
        assertEquals("STEPS,SLEEP:wide,HEART_RATE:wide", three.encode())
        assertEquals("HEART_RATE:wide,STEPS,SLEEP:wide", three.move(Measure.HEART_RATE, Measure.STEPS).encode())
        assertEquals("SLEEP:wide,HEART_RATE:wide,STEPS", three.move(Measure.STEPS, Measure.HEART_RATE).encode())
        assertEquals("SLEEP:wide,STEPS,HEART_RATE:wide", three.move(Measure.STEPS, 1).encode())
        assertEquals("nowhere to go", three, three.move(Measure.STEPS, -1))
        assertEquals("STEPS:wide", tiles.remove(Measure.SLEEP).resize(Measure.STEPS).encode())
        assertTrue(Measure.STEPS in tiles)
        assertFalse(Measure.HRV in tiles)
    }

    @Test
    fun `connections split nights at the person's own middle`() {
        val nights = (0L until 40).associate { today.minusDays(it) to if (it % 2 == 0L) -hours(1.0) else hours(.52) }
        val connections = Connection.of(
            mapOf(
                Measure.FELL_ASLEEP to nights,
                Measure.SLEEP to nights.mapValues { hours(8.0) - it.value },
                Measure.HRV to nights.mapValues { if (it.value < 0) 55.0 else 45.0 } + (today.minusDays(200) to 10.0),
                Measure.ACTIVITIES to mapOf(today.minusDays(1) to hours(1.0)),
            ),
            today,
        )
        val (sleep, hrv, resting) = connections
        assertEquals(listOf(hours(9.0)), sleep.first.values)
        assertFalse(sleep.enough)
        assertEquals("Asleep from 23:46 on", hrv.first.name)
        assertEquals(45.0 to 55.0, hrv.first.middle to hrv.second.middle)
        assertTrue(hrv.enough && !hrv.few)
        assertNull(resting.first.middle)
    }

    @Test
    fun `nights that differ little still make two groups, and none make no numbers`() {
        val nights = (0L until 20).associate { today.minusDays(it) to if (it % 2 == 0L) hours(7.0) else hours(7.0) + 10 * MINUTE }
        val resting = Connection.of(mapOf(Measure.SLEEP to nights, Measure.RESTING to nights.mapValues { 50.0 }), today).last()
        assertEquals(listOf("Nights under 7 h 5 min" to 10, "Longer nights" to 10), listOf(resting.first, resting.second).map { it.name to it.values.size })
        assertEquals(listOf("Nights after an activity", "Asleep later", "Shorter nights"), Connection.of(emptyMap(), today).map { it.first.name })
    }

    @Test
    fun `the times and stages of a night`() {
        val midnight = today.toEpochDay() * 24 * HOUR
        fun night(source: String, day: Long, vararg stages: Pair<StageKind, LongRange>): Pair<LocalDate, Night> {
            val list = stages.map { (kind, minutes) -> Stage(kind, midnight - day * 24 * HOUR + minutes.first * MINUTE, midnight - day * 24 * HOUR + minutes.last * MINUTE) }
            return today.minusDays(day) to Night(source, list.first().start, list.last().end, 0, list, listOf(Session(SessionType.SLEEP, list.first().start, list.last().end, 0, stages = list)))
        }
        val values = nightValues(
            mapOf(
                night("a", 0, StageKind.AWAKE to -40L..-30L, StageKind.LIGHT to -30L..300L, StageKind.AWAKE to 300L..310L),
                night("a", 1, StageKind.LIGHT to 0L..200L, StageKind.DEEP to 200L..260L),
                night("b", 2, StageKind.ASLEEP to 0L..200L),
                night("c", 3, StageKind.ASLEEP to 0L..100L, StageKind.AWAKE to 100L..130L, StageKind.ASLEEP to 130L..200L),
            ),
        )
        fun text(measure: Measure) = values.getValue(measure).toSortedMap().values.map { measure.text(it.value) }
        assertEquals(listOf("00:00", "00:00", "00:00", "23:30"), text(Measure.FELL_ASLEEP))
        assertEquals(listOf("03:20", "03:20", "04:20", "05:00"), text(Measure.WOKE_UP))
        assertEquals("measured, and there was none", listOf("1 h 0 min", "0 min"), text(Measure.DEEP))
        assertEquals("the device does not know REM", emptyList<String>(), text(Measure.REM))
        assertEquals(listOf("30 min", "0 min", "20 min"), text(Measure.AWAKE))
    }

    @Test
    fun `words and names`() {
        assertEquals("sleep, HRV (RMSSD) and resting heart rate", listed(listOf(Measure.SLEEP, Measure.HRV, Measure.RESTING).map { it.inText }))
        assertEquals("Later than usual", Measure.FELL_ASLEEP.word(State.ABOVE))
        assertEquals("+5 min vs. year before", Measure.WOKE_UP.change(5.0 * MINUTE, "year before"))
        assertEquals("23:17 to 00:21", Measure.FELL_ASLEEP.range(Usual(-43.0 * MINUTE, 21.0 * MINUTE, 0.0, 1.0)))
    }

    @Test
    fun `sessions of a day that is not over are not compared`() {
        val values = mapOf(Measure.MINDFULNESS to days(*DoubleArray(20) { 20.0 * MINUTE }) + (today to 5.0 * MINUTE))
        assertEquals(null, DayCheck(values, today).state(Measure.MINDFULNESS))
        assertEquals(listOf("HRV (RMSSD)", "VO₂ max", "blood oxygen"), listOf(Measure.HRV, Measure.VO2_MAX, Measure.OXYGEN).map { it.inText })
    }
}
