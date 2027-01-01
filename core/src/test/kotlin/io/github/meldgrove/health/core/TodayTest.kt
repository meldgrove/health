package io.github.meldgrove.health.core

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TodayTest {
    @Test
    fun `the usual night is the middle of the last ones`() {
        val day = LocalDate.of(2026, 12, 31)
        fun values(nights: Int) = mapOf(Measure.SLEEP to 470.0, Measure.FELL_ASLEEP to -30.0, Measure.WOKE_UP to 445.0)
            .mapValues { (_, middle) -> (0L until nights).associate { day.minusDays(it) to DayValue(day.minusDays(it), "band", (middle + if (it == 0L) 200 else it.toInt() % 3 - 1) * MINUTE) } }
        assertEquals(null, UsualNight.of(values(6), day))
        assertEquals(UsualNight(470.0 * MINUTE, -30.0 * MINUTE, 445.0 * MINUTE, 7), UsualNight.of(values(7), day))
        val two = values(8).mapValues { (_, all) -> all.mapValues { (at, it) -> if (at > day.minusDays(4)) it.copy(source = "new") else it } }
        assertEquals("two devices with 4 nights each", null, UsualNight.of(two, day))
        val newer = values(20).mapValues { (_, all) -> all.mapValues { (at, it) -> if (at > day.minusDays(7)) it.copy(source = "new") else it } }
        assertEquals("the newest counts, not the one with the most nights", 7, UsualNight.of(newer, day)!!.nights)
    }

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
    fun `a morning that was not measured is not one without steps`() {
        val samples = (1L..8).associate { today.minusDays(it) to listOf(steps(9, 500.0), steps(18, 500.0)) }
        assertEquals(500.0, StepTimes(samples, today, 0).usual(12 * 60)!!.low, 0.0)
        val late = StepTimes(samples, today, 0, mapOf(today.minusDays(1) to 13 * 60, today.minusDays(2) to 0, today.minusDays(3) to 14 * 60))
        assertNull("six days are too few", late.usual(12 * 60))
        assertEquals(1000.0, late.usual(20 * 60)!!.low, 0.0)
    }

    @Test
    fun `a record counts on both sides of midnight, and shared time once`() {
        val before = steps(23, 101.0, 120).let { it.copy(start = it.start + (today.toEpochDay() - 1) * 24 * HOUR, end = it.end + (today.toEpochDay() - 1) * 24 * HOUR) }
        val days = listOf(today.minusDays(1), today).associateWith { DayValue(it, "a", 0.0) }
        val times = StepTimes.of(listOf("a" to before, "a" to before.copy(start = before.start + HOUR / 2, value = 75.0), "b" to before), days, today, 60, emptyMap())
        assertEquals("no step more than there were", listOf(51.0, 50.0), listOf(times.at(today.minusDays(1), 24 * 60), times.at(today, 60)))
    }

    @Test
    fun `steps of a long record are spread over its time`() {
        val times = StepTimes(mapOf(today to listOf(steps(9, 600.0))), today, 0)
        assertEquals(listOf(0.0, 50.0, 300.0, 600.0), listOf(9 * 60, 9 * 60 + 5, 9 * 60 + 30, 12 * 60).map { times.at(today, it)!! }.map { Math.round(it).toDouble() })
        assertNull(times.at(today.minusDays(1), 600))
    }

    @Test
    fun `what another device measured is not compared`() {
        // The new one shows 10 more.
        val values = (0L..60).associate { today.minusDays(it) to if (it < 5) 70.0 else 60.0 }
        fun sources(days: Long) = values.mapValues { (day, _) -> if (day > today.minusDays(days)) "new" else "old" }
        fun check(days: Long) = DayCheck(mapOf(Measure.RESTING to values), today, sources = mapOf(Measure.RESTING to sources(days))).state(Measure.RESTING)
        assertEquals(State.ABOVE, DayCheck(mapOf(Measure.RESTING to values), today).state(Measure.RESTING))
        assertNull("four days of the new one before today", check(5))
        assertEquals("seven of them, three with 60", State.USUAL, check(8))
        assertEquals("the band of an earlier day is that of its own device", 60.0, Trend.of(values, Period.MONTH, today, sources = sources(5)).points[20].usual!!.high, 0.0)

        fun change(days: Long) = Trend.of(values, Period.MONTH, today, sources = sources(days)).change
        assertNull("the new one has nothing in the weeks before", change(5))
        assertEquals("both periods from the new one", 50.0 / 28, change(40)!!, 1e-9)
        assertNull("two values say nothing about four weeks", Trend.of(values.filterKeys { it <= today.minusDays(26) }, Period.MONTH, today).change)
    }

    @Test
    fun `steps are compared with days of the same device`() {
        fun on(ago: Long, source: String) = source to steps(9, if (source == "new") 2000.0 else 1000.0).let { it.copy(start = it.start + today.minusDays(ago).toEpochDay() * 24 * HOUR, end = it.end + today.minusDays(ago).toEpochDay() * 24 * HOUR) }
        fun usual(changed: Long): Usual? {
            val all = (20L downTo 0).map { on(it, if (it < changed) "new" else "old") }
            val days = all.associate { (source, it) -> dayOf(it.start, 0).let { day -> day to DayValue(day, source, it.value) } }
            return StepTimes.of(all.map { (source, it) -> source to it }, days, today, 12 * 60, emptyMap()).usual(12 * 60)
        }
        assertNull(usual(5))
        assertEquals(2000.0, usual(8)!!.low, 0.0)
    }

    @Test
    fun `the usual day is that of one source`() {
        val values = (1L..8).flatMap { listOf(SlotValue(today.minusDays(it), GADGETBRIDGE, 1, 60.0), SlotValue(today.minusDays(it), "other", 1, 90.0), SlotValue(today.minusDays(it), "other", 2, 90.0)) }
        fun usual(now: String?, all: List<SlotValue> = values) = usualByTime(all, 3, today, compareBy(::rank), now)
        val none = listOf(null, null, null)
        assertEquals(listOf(null, Usual(60.0, 60.0, 60.0, 60.0), null), usual(GADGETBRIDGE))
        assertEquals("another device since today", none, usual("new"))
        assertEquals("one that did not count on the days before", none, usual("other"))
        assertEquals("nothing yet today", usual(GADGETBRIDGE), usual(null))
        assertEquals("nothing yet today, another device since yesterday", none, usual(null, values.filter { it.day < today.minusDays(1) } + SlotValue(today.minusDays(1), "new", 1, 90.0)))
    }

    @Test
    fun `a trend compares each day with what was usual then`() {
        val values = (0L..60).associate { today.minusDays(it) to if (it < 28) 60.0 else 50.0 }
        val points = Trend.of(values, Period.MONTH, today).points
        assertEquals(50.0, points.first().usual!!.high, 0.0)
        assertEquals(60.0, points.last().usual!!.high, 0.0)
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
    fun `the times and stages of a night`() {
        val midnight = today.toEpochDay() * 24 * HOUR
        fun night(source: String, day: Long, vararg stages: Pair<StageKind, LongRange>): Pair<LocalDate, Night> {
            val list = stages.map { (kind, minutes) -> Stage(kind, midnight - day * 24 * HOUR + minutes.first * MINUTE, midnight - day * 24 * HOUR + minutes.last * MINUTE) }
            return today.minusDays(day) to Night(source, listOf(Session(SessionType.SLEEP, list.first().start, list.last().end, 0, stages = list)))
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

    @Test
    fun `the average heart rate needs two thirds of a day, but not today`() {
        val today = LocalDate.of(2026, 3, 1)
        fun day(ago: Long, minutes: IntRange, every: Int = 1, hard: IntRange = IntRange.EMPTY) = today.minusDays(ago).let { day ->
            val start = day.toEpochDay() * 24 * HOUR
            day to minutes.filter { it % every == 0 || it in hard }.map { Sample(Metric.HEART_RATE, start + it * MINUTE, start + it * MINUTE, 0, if (it in hard) 170.0 else 60.0) }
        }
        fun of(vararg days: Pair<LocalDate, List<Sample>>) = days.mapNotNull { (day, own) -> heartRateOfDay(day, own, today)?.let { today.toEpochDay() - day.toEpochDay() to it } }.toMap()
        assertEquals(mapOf(3L to 60.0, 0L to 60.0), of(day(3, 0 until 960), day(2, 0 until 959), day(1, 600..660, hard = 600..660), day(0, 0..0)))
        // A workout from 12:29 to 13:00, whatever the device does during the rest of the day.
        for (every in listOf(1, 5, 30)) assertEquals("every $every minutes", 62.4, of(day(1, 0 until 1440, every, 749 until 780)).getValue(1), .1)
    }

    @Test
    fun `how often a device measures does not change the average, neither today nor at a time of the day`() {
        val start = today.toEpochDay() * 24 * HOUR
        fun beats(from: Int, until: Int, every: Int, bpm: Double) = (from * 60 until until * 60 step every).map { Sample(Metric.HEART_RATE, start + it * 1000L, start + it * 1000L, 0, bpm) }
        for (every in listOf(1, 60)) assertEquals("every $every s", 105.0, heartRateOfDay(today, beats(0, 5, 60, 60.0) + beats(5, 10, every, 150.0), today)!!, .2)
        for (every in listOf(1, 5, 10)) {
            fun workout(from: Int) = heartRateByTime(today, "band", beats(0, from, every * 60, 60.0) + beats(from, from + 10, 1, 150.0) + beats(from + 10, 80, every * 60, 60.0), 20).associate { it.slot to it.value }
            assertEquals("every $every minutes", listOf(60.0, 105.0, 60.0), listOf(0, 1, 3).map(workout(30)::get))
            assertEquals("every $every minutes, and nobody knows how long the last reading of a workout holds", every < 10, 1 in workout(20))
        }
    }
}
