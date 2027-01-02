package io.github.meldgrove.health.core

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DaysTest {
    private val today = LocalDate.of(2026, 1, 31)
    private fun at(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 1, day, hour, minute).toInstant(ZoneOffset.UTC).toEpochMilli()
    private fun sleep(start: Long, end: Long, vararg stages: Stage) = Session(SessionType.SLEEP, start, end, 0, stages = stages.toList())

    @Test
    fun `a time belongs to the day on the clock there`() {
        assertEquals(LocalDate.of(2026, 1, 11), dayOf(at(10, 23, 30), 3600))
        assertEquals(LocalDate.of(2026, 1, 10), dayOf(at(10, 23, 30), 0))
        assertEquals(LocalDate.of(1969, 12, 31), dayOf(-1000, 0))
    }

    @Test
    fun `sources are not mixed within a day`() {
        val picked = pickSource(
            listOf(
                DayValue(today, "some.watch", 9000.0), DayValue(today, GADGETBRIDGE, 8000.0),
                DayValue(today.minusDays(1), "some.watch", 7000.0),
            ),
        )
        assertEquals(8000.0, picked.getValue(today).value, 0.0)
        assertEquals(7000.0, picked.getValue(today.minusDays(1)).value, 0.0)
    }

    @Test
    fun `a night belongs to the day it ends, and time awake is not sleep`() {
        val night = Night.of(listOf("a" to sleep(at(9, 23), at(10, 7), Stage(StageKind.LIGHT, at(9, 23), at(10, 3)), Stage(StageKind.AWAKE, at(10, 3), at(10, 4)))))
            .getValue(LocalDate.of(2026, 1, 10))
        assertEquals(7 * HOUR, night.asleep)
        assertEquals(4 * HOUR, night.total(StageKind.LIGHT))
        assertEquals(0, night.total(StageKind.REM))
    }

    @Test
    fun `getting up for a while does not split the night, and a nap is not the night`() {
        val nights = Night.of(listOf("a" to sleep(at(9, 23), at(10, 3)), "a" to sleep(at(10, 4), at(10, 7)), "a" to sleep(at(10, 14), at(10, 15))))
        val night = nights.values.single()
        assertEquals(at(9, 23) to at(10, 7), night.start to night.end)
        assertEquals("the hour up is not sleep", 7 * HOUR, night.asleep)
    }

    @Test
    fun `a night without sleep is no night of 0 minutes`() {
        val awake = sleep(at(9, 23), at(10, 7), Stage(StageKind.AWAKE, at(9, 23), at(10, 7)))
        assertEquals(emptyMap<LocalDate, Night>(), Night.of(listOf(GADGETBRIDGE to awake)))
        assertEquals("another source did measure sleep", "some.watch", Night.of(listOf(GADGETBRIDGE to awake, "some.watch" to sleep(at(9, 23), at(10, 7)))).values.single().source)
    }

    @Test
    fun `the same night from two sources is shown once`() {
        val nights = Night.of(listOf("some.watch" to sleep(at(9, 22), at(10, 8)), GADGETBRIDGE to sleep(at(9, 23), at(10, 7))))
        assertEquals(GADGETBRIDGE, nights.values.single().source)
    }

    @Test
    fun `usual needs a week of values and leaves today out`() {
        val values = (1L..6L).associate { today.minusDays(it) to 50.0 }
        assertNull(Usual.of(values + (today to 90.0), today))
        assertEquals(Usual(50.0, 50.0, 50.0, 50.0), Usual.of(values + (today.minusDays(7) to 50.0) + (today to 90.0), today))
        assertNull("too long ago", Usual.of(values.mapKeys { it.key.minusDays(100) } + values, today))
    }

    @Test
    fun `a trend leaves gaps and averages only what is there`() {
        val trend = Trend.of(mapOf(today to 60.0, today.minusDays(2) to 50.0), Period.MONTH, today)
        assertEquals(28, trend.points.size)
        assertEquals(listOf(50.0, null, 60.0), trend.points.takeLast(3).map { it.value })
        assertEquals(55.0, trend.average!!, 0.0)
        assertNull("nothing to compare with", trend.change)
        assertEquals("the days before the first value, and the one between two", listOf(0..24, 26..26), trend.gaps)
    }

    @Test
    fun `only what is measured every day has gaps`() {
        assertEquals(listOf(true, true, true), listOf(Measure.SLEEP, Measure.RECOVERY, Measure.STEPS).map { it.daily })
        assertEquals(listOf(false, false, false), listOf(Measure.WEIGHT, Measure.BLOOD_PRESSURE, Measure.ACTIVITIES).map { it.daily })
    }

    @Test
    fun `a scale has air, but a score none below 1 or above 100`() {
        assertEquals(47.0 to 103.0, Measure.HRV.scale(listOf(50.0, 100.0)))
        assertEquals(1.0 to 100.0, Measure.RECOVERY.scale(listOf(1.0, 99.0)))
        assertEquals("a single value still has a scale", 1.0 to 2.0, Measure.RECOVERY.scale(listOf(1.0)))
        assertEquals("no line at 99.5 that reads 100 too", listOf(99.0, 100.0), Measure.RECOVERY.ticks(99.0, 100.0))
        assertEquals("no line at 0", listOf(50.0, 100.0), Measure.RECOVERY.ticks(1.0, 100.0))
        assertEquals(listOf(74.0, 74.5, 75.0), Measure.WEIGHT.ticks(74.0, 75.2))
    }

    @Test
    fun `a trend compares with the period before`() {
        val values = (0L..55L).associate { today.minusDays(it) to if (it < 28) 52.0 else 50.0 }
        assertEquals(2.0, Trend.of(values, Period.MONTH, today).change!!, 1e-9)
        assertEquals(52, Trend.of(values, Period.YEAR, today).points.size)
    }

    @Test
    fun `no values give no average instead of zero`() {
        val trend = Trend.of(emptyMap(), Period.MONTH, today)
        assertNull(trend.average)
        assertEquals(28, trend.points.count { it.value == null })
    }

    @Test
    fun `zones count time and leave gaps out`() {
        val zones = Zones(200)
        assertEquals(listOf(0, 0, 1, 4), listOf(90.0, 119.0, 120.0, 180.0).map(zones::of))
        val readings = listOf(0 to 100.0, 1 to 150.0, 20 to 185.0).map { (m, v) -> Sample(Metric.HEART_RATE, m * MINUTE, m * MINUTE, 0, v) }
        assertEquals(listOf(MINUTE, 0, MINUTE, 0, MINUTE), zones.times(readings, 21 * MINUTE))
    }

    @Test
    fun `stages survive the database`() {
        val stages = listOf(Stage(StageKind.LIGHT, 1000, 61_000), Stage(StageKind.REM, 61_000, 90_000))
        assertEquals(stages, decodeStages(stages.encode(1000), 1000))
        assertEquals(emptyList<Stage>(), decodeStages("", 0))
    }

    @Test
    fun texts() {
        assertEquals("59 min", time(59 * MINUTE))
        assertEquals("7 h 0 min", time(7 * HOUR))
        assertEquals("7:05", Measure.SLEEP.short(7.0 * HOUR + 5 * MINUTE))
        assertEquals("6,240", Measure.STEPS.text(6240.0))
        assertEquals("7.6k", Measure.STEPS.short(7600.0))
        assertEquals("75.4 kg", Measure.WEIGHT.text(75.4))
        assertEquals("−0.4 vs. year before", Measure.WEIGHT.change(-.4, "year before"))
        assertEquals("same as year before", Measure.HRV.change(-.4, "year before"))
    }

    @Test
    fun `a device that measures every five minutes loses no zone time`() {
        val readings = (0L until 6).map { Sample(Metric.HEART_RATE, it * 5 * MINUTE, it * 5 * MINUTE, 0, 130.0) }
        assertEquals(listOf(0, 30 * MINUTE, 0, 0, 0), Zones(200).times(readings, 30 * MINUTE))
    }

    @Test
    fun `steps of a day that is not over do not lower the average`() {
        val today = LocalDate.of(2026, 3, 1)
        val values = (1L..5).associate { today.minusDays(it) to 8000.0 } + (today to 500.0)
        val trend = Trend.of(values, Period.MONTH, today, running = true)
        assertEquals(8000.0, trend.average)
        assertEquals(500.0, trend.points.last().value)
    }

    @Test
    fun `a range with two equal ends is one value`() {
        assertEquals("1:30", Measure.SLEEP.range(Usual(90.0 * MINUTE, 90.0 * MINUTE, 0.0, 1.0)))
        assertEquals("46 to 53", Measure.HRV.range(Usual(46.0, 53.0, 40.0, 60.0)))
    }

    @Test
    fun `skin temperature is compared with the days before, per source`() {
        val watch = (1L..7).map { DayValue(today.minusDays(it), "watch", if (it == 7L) 40.0 else 34.0) } + DayValue(today, "watch", 34.5)
        val ring = DayValue(today, "ring", 31.0)
        assertEquals("a week before today, and the odd day does not count much", listOf(DayValue(today, "watch", .5)), againstUsual(watch + ring))
        assertEquals("one night too few", emptyList<DayValue>(), againstUsual(watch.drop(1)))
        assertEquals(listOf("+0.5 °C", "−0.3 °C", "0.0 °C"), listOf(.5, -.3, -.04).map(Measure.SKIN::text))
        assertEquals("−0.2 to +0.3", Measure.SKIN.range(Usual(-.2, .3, -1.0, 1.0)))
    }

    @Test
    fun `time that two sessions of a night share counts once`() {
        fun stage(kind: StageKind, from: Int, to: Int) = Stage(kind, at(10, 0, from), at(10, 0, to))
        val first = sleep(at(10, 0), at(10, 0, 30), stage(StageKind.DEEP, 0, 20), stage(StageKind.AWAKE, 20, 30))
        val second = sleep(at(10, 0, 10), at(10, 0, 50), stage(StageKind.LIGHT, 10, 40), stage(StageKind.REM, 40, 50))
        val night = Night.of(listOf("a" to second, "a" to first)).values.single()
        assertEquals(listOf(40L, 20, 10, 10, 10).map { it * MINUTE }, listOf(night.asleep) + listOf(StageKind.DEEP, StageKind.AWAKE, StageKind.LIGHT, StageKind.REM).map(night::total))
        assertEquals(listOf(at(10, 0) to at(10, 0, 20), at(10, 0, 30) to at(10, 0, 50)), night.sleep)
        fun order(vararg all: Session) = Night.of(all.map { "a" to it }).values.single().sleep
        val same = sleep(at(10, 0), at(10, 0, 30), stage(StageKind.DEEP, 0, 15), stage(StageKind.AWAKE, 15, 30))
        assertEquals("whatever comes first", order(first, same), order(same, first))
        assertEquals("both are deleted", 2, night.sessions.size)
        fun pulse(minute: Int, bpm: Double) = Sample(Metric.HEART_RATE, at(10, 0, minute), at(10, 0, minute), 0, bpm)
        assertEquals("not while awake", 50.0, night.lowest(listOf(pulse(5, 50.0), pulse(20, 44.0), pulse(25, 45.0), pulse(35, 51.0)))!!.value, 0.0)
        assertEquals(null, night.lowest(listOf(pulse(25, 45.0))))
    }

    @Test
    fun `each end of a night has its own time zone`() {
        val zone = java.time.ZoneId.of("Europe/Berlin")
        // The clocks went back from 3:00 to 2:00, at 1:00 UTC.
        val change = LocalDateTime.of(2026, 10, 25, 1, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val home = Night("a", listOf(Session(SessionType.SLEEP, change - 3 * HOUR, change + 5 * HOUR, 3600, startOffset = 7200)))
        assertEquals(listOf(0L, 2 * HOUR + 59 * MINUTE, 2 * HOUR, 7 * HOUR), listOf(change - 3 * HOUR, change - MINUTE, change, change + 5 * HOUR).map { it + home.offsetAt(it, zone) * 1000L - home.day.toEpochDay() * 24 * HOUR })
        assertEquals(listOf(0.0, 7.0 * HOUR), listOf(Measure.FELL_ASLEEP, Measure.WOKE_UP).map { nightValues(mapOf(home.day to home)).getValue(it).values.single().value })
        val flight = Night("a", listOf(Session(SessionType.SLEEP, 0, 6 * HOUR, 9 * 3600, startOffset = 5 * 3600)))
        val arrived = java.time.ZoneId.of("Asia/Tokyo")
        assertEquals("the same wherever the phone is now", List(4) { flight.offsetAt((it + 1) * HOUR, zone) }, List(4) { flight.offsetAt((it + 1) * HOUR, arrived) })
        assertEquals("nobody knows when it changed: each half has that of its end", listOf(5, 5, 9, 9), listOf(0L, HOUR, 5 * HOUR, 6 * HOUR).map { flight.offsetAt(it, zone) / 3600 })
    }

    @Test
    fun `mindfulness adds up a day, but not two sources`() {
        fun session(hour: Int, minutes: Int) = Session(SessionType.MINDFULNESS, at(10, hour), at(10, hour, minutes), 0)
        val days = pickSource(timePerDay(listOf("a" to session(7, 10), "a" to session(20, 5), "b" to session(7, 12))))
        assertEquals(15.0 * MINUTE, days.values.single().value, 0.0)
        assertEquals("the same quarter of an hour twice", 15.0 * MINUTE, timePerDay(listOf("a" to session(7, 10), "a" to session(7, 15))).single().value, 0.0)
        assertEquals("15 min", Measure.MINDFULNESS.text(days.values.single().value))
    }

    @Test
    fun `blood pressure keeps every reading of one source per day`() {
        fun reading(source: String, day: Int, hour: Int, upper: Double) = BloodPressure(source, at(day, hour), 0, upper, 80.0)
        val picked = BloodPressure.pick(listOf(reading("b", 10, 8, 150.0), reading("a", 10, 8, 120.0), reading("a", 10, 20, 124.0), reading("b", 11, 8, 130.0)))
        assertEquals(listOf(120.0, 124.0, 130.0), picked.map { it.upper })
        assertEquals(mapOf(LocalDate.of(2026, 1, 10) to 122.0, LocalDate.of(2026, 1, 11) to 130.0), BloodPressure.average(picked) { it.upper })
        assertEquals("122/80 mmHg", BloodPressure.text(122.0, 80.0))
    }

    @Test
    fun `a period moves into the past and stops at the first value and at today`() {
        val first = today.minusDays(100)
        assertEquals(today.minusDays(28), Period.MONTH.earlier(today, first))
        assertEquals("the first 4 weeks are shown in full", first, Period.MONTH.start(Period.MONTH.earlier(today.minusDays(70), first)))
        assertEquals("nothing before", today, Period.YEAR.earlier(today, first))
        assertEquals(today, Period.MONTH.later(today.minusDays(3), today))

        val values = (0L..100).associate { today.minusDays(it) to it.toDouble() }
        val past = Trend.of(values, Period.MONTH, today, running = true, end = today.minusDays(28))
        assertEquals(today.minusDays(28), past.points.last().to)
        assertEquals(41.5, past.average!!, 1e-9)
        assertEquals(-28.0, past.change!!, 1e-9)
    }

    @Test
    fun `all years have a point per month and tell where another device began`() {
        val today = LocalDate.of(2026, 1, 1)
        val old = (0L until 40).associate { LocalDate.of(2024, 11, 10).plusDays(it) to 60.0 }
        val new = (0L..60).associate { today.minusDays(it) to 50.0 }
        val sources = old.mapValues { "old" } + new.mapValues { "new" }
        val trend = Trend.of(old + new, Period.ALL, today, sources = sources)
        assertEquals(15, trend.points.size)
        assertEquals(LocalDate.of(2024, 11, 1), trend.points.first().from)
        assertEquals(today, trend.points.last().to)
        assertEquals(listOf(2..11), trend.gaps)
        assertEquals("November 2025", listOf(12), trend.devices)
        assertNull("nothing before it to compare with", trend.change)
        assertEquals("a line needs two points", 2, Trend.of(mapOf(today to 1.0), Period.ALL, today).points.size)

        assertEquals(
            listOf(YearOfValues(2025, 60, 50.0, LocalDate.of(2025, 12, 31)), YearOfValues(2024, 40, 60.0, LocalDate.of(2024, 12, 19))),
            YearOfValues.of(old + new, today, running = true),
        )
        assertEquals(2026, YearOfValues.of(old + new, today).first().year)

        fun end(vararg days: LocalDate) = YearOfValues.of(days.associateWith { 1.0 }, today).single().end(today)
        assertEquals(LocalDate.of(2024, 12, 31), end(LocalDate.of(2024, 1, 2), LocalDate.of(2024, 1, 3)))
        assertEquals("or the chart would be empty", LocalDate.of(2024, 1, 2), end(LocalDate.of(2024, 1, 2)))
        assertEquals("not over yet", today, end(today))
    }

    @Test
    fun `a reading counts once for a night, also if its stretches overlap`() {
        fun beat(hour: Int, value: Double) = Sample(Metric.HRV, at(10, hour), at(10, hour), 0, value)
        val nights = Night.of(listOf("a" to sleep(at(10, 0), at(10, 7)))).values
        val readings = mapOf("a" to listOf(beat(1, 10.0), beat(2, 20.0), beat(3, 30.0), beat(5, 50.0), beat(6, 60.0)), "b" to listOf(beat(4, 40.0)))
        val day = LocalDate.of(2026, 1, 10)
        // The end is not part of a stretch, and they can come in any order.
        assertEquals(listOf(DayValue(day, "a", 27.5) to 4), during(readings, nights) { listOf(at(10, 5) to at(10, 6), at(10, 2) to at(10, 4), at(10, 1) to at(10, 3)) })
        assertEquals(setOf("a"), often(during(readings, nights) { it.sleep }))
        assertEquals("nothing is no 0", emptyList<Any>(), during(readings, nights) { listOf(at(10, 8) to at(10, 9)) })
        val breaths = mapOf("a" to listOf(beat(1, 15.0), beat(2, 15.0), beat(3, 15.3), beat(4, 15.3)))
        assertEquals("nothing gets lost, or it would show as 15.1", 15.15, during(breaths, nights) { it.sleep }.single().first.value, 0.0)
    }
}
