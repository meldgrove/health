package io.github.meldgrove.health.core

import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScoresTest {
    private val today = LocalDate.of(2026, 3, 1)
    private fun values(count: Int, source: String = "band", value: (Int) -> Double) = (1..count).associate { today.minusDays(it.toLong()).let { day -> day to DayValue(day, source, value(it)) } }
    private fun now(value: Double, source: String = "band") = today to DayValue(today, source, value)

    // Recovery

    /** Middle 50 ms and 50 bpm, one spread is 5 ms (about 10 percent) and 2 bpm. */
    private val hrv = values(40) { if (it % 2 == 0) 45.0 else 55.0 }
    private val resting = values(40) { if (it / 2 % 2 == 0) 48.0 else 52.0 }
    private fun recovery(ms: Double, bpm: Double) = Recovery.of(hrv + now(ms), resting + now(bpm))[today]?.value

    @Test
    fun `the own middle is about 50, and both values move the score`() {
        assertEquals(50.0, recovery(49.75, 50.0)!!, 1.0)
        assertTrue("higher HRV is better", recovery(60.0, 50.0)!! > 70)
        assertTrue("a higher heart rate is worse", recovery(50.0, 54.0)!! < 30)
        assertEquals("they can make up for each other", 50.0, recovery(55.0, 52.0)!!, 3.0)
    }

    @Test
    fun `a score stays between 1 and 100`() {
        assertEquals(1.0, recovery(10.0, 90.0)!!, 0.0)
        assertEquals(100.0, recovery(200.0, 30.0)!!, 0.0)
    }

    @Test
    fun `recovery needs both values, 14 nights, and the same devices`() {
        assertNull(Recovery.of(hrv + now(50.0), resting)[today])
        assertNull(Recovery.of(values(13) { 50.0 } + now(50.0), values(13) { 50.0 } + now(50.0))[today])
        assertEquals(50.0, Recovery.of(values(14) { 50.0 } + now(50.0), values(14) { 50.0 } + now(50.0)).getValue(today).value, 0.0)
        assertNull("another device has another middle", Recovery.of(hrv + now(50.0, "ring"), resting + now(50.0))[today])
    }

    @Test
    fun `after a very even time, one beat more is not a bad day`() {
        val even = Recovery.of(values(30) { 50.0 } + now(50.0), values(30) { 50.0 } + now(51.0)).getValue(today).value
        assertTrue("$even", even in 20.0..40.0)
    }

    @Test
    fun `after a change of device the nights are counted from anew`() {
        val ring = (0L..2).associate { today.minusDays(it).let { day -> day to DayValue(day, "ring", 50.0) } }
        assertEquals(40, Recovery.nights(hrv, resting, today))
        assertEquals("two before the last one", 2, Recovery.nights(hrv + ring, resting + ring, today))
        assertEquals(0, Recovery.nights(hrv, emptyMap(), today))
    }

    // Sleep

    private fun at(day: LocalDate, hour: Double) = day.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() + (hour * HOUR).toLong()

    /** A night to [day], awake from [up] for so many hours. Times are hours from midnight. */
    private fun night(day: LocalDate, from: Double, to: Double, up: Double = 3.0, awake: Double = 0.1) = Night.of(
        listOf(
            "band" to Session(
                SessionType.SLEEP, at(day, from), at(day, to), 0,
                stages = listOf(Stage(StageKind.LIGHT, at(day, from), at(day, up)), Stage(StageKind.AWAKE, at(day, up), at(day, up + awake)), Stage(StageKind.DEEP, at(day, up + awake), at(day, to))),
            ),
        ),
    )

    private fun sleep(vararg last: Pair<LocalDate, Night>, usual: Double = 7.1, days: Int = 20) =
        SleepParts.of((1L..days).fold(mapOf<LocalDate, Night>()) { all, ago -> all + night(today.minusDays(ago), -1.0, usual) } + last, SleepParts.NEED)

    @Test
    fun `a usual night that is long enough is 100`() {
        val parts = sleep(*night(today, -1.0, 7.1).toList().toTypedArray()).getValue(today)
        assertEquals(8 * HOUR, parts.asleep)
        assertEquals(listOf(100.0, 98.0, 100.0), listOf(parts.length, Math.rint(parts.timing!!), parts.quality))
        assertEquals("the lowest part counts", 98.0, parts.score, 0.0)
    }

    @Test
    fun `length, time and quality each can lower the score alone`() {
        fun last(from: Double, to: Double, awake: Double = 0.1) = sleep(*night(today, from, to, 3.5, awake).toList().toTypedArray()).getValue(today)
        val late = last(3.0, 11.1)
        assertEquals("long enough, but half of it at another time", 100.0, late.length, 0.0)
        assertTrue("${late.timing}", late.timing!! < 5)
        assertEquals(late.timing!!.coerceAtLeast(1.0), late.score, .5)
        val broken = last(-3.0, 9.0, 4.0)
        assertEquals(100.0, broken.length, 0.0)
        assertEquals("8 of 12 hours", 2.0 / 3, broken.undisturbed!!, .001)
        assertEquals(100 * (2 * (2.0 / 3) / .85 - 1), broken.quality!!, .001)
        assertEquals("half of what is needed is nothing", 1.0, last(0.0, 4.1).score, 0.0)
    }

    @Test
    fun `after short nights more sleep is needed, an hour at most`() {
        fun need(usual: Double) = sleep(*night(today, -1.0, 7.1).toList().toTypedArray(), usual = usual).getValue(today).let { it.need to it.catchUp }
        assertEquals(8 * HOUR to 0L, need(7.1))
        assertEquals("long nights before need no less", 8 * HOUR to 0L, need(9.0))
        assertEquals(8 * HOUR + 30 * MINUTE to 30 * MINUTE, need(6.6))
        assertEquals(9 * HOUR to HOUR, need(4.1))
    }

    @Test
    fun `an hour that the clock shows twice counts once`() {
        val before = (1L..7).map { "a" to Session(SessionType.SLEEP, at(today.minusDays(it), 2.0), at(today.minusDays(it), 9.0), 0) }
        val stages = listOf(Stage(StageKind.AWAKE, at(today, 3.9), at(today, 4.1)))
        val all = Night.of(before + ("a" to Session(SessionType.SLEEP, at(today, 0.0), at(today, 8.0), 3600, stages = stages, startOffset = 7200)))
        assertEquals(1.0, SleepParts.of(all, SleepParts.NEED).getValue(today).inHours!!, .001)
        // From midnight by the clock, which goes back from 3:00 to 2:00: awake from 2:10 to 2:20, and from 2:50 to the second 2:05.
        val zone = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Europe/Berlin"))
            val start = java.time.LocalDate.of(2026, 10, 25).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            val awake = listOf(130 to 140, 170 to 185).map { (from, to) -> Stage(StageKind.AWAKE, start + from * MINUTE, start + to * MINUTE) }
            val night = Night("a", listOf(Session(SessionType.SLEEP, start, start + 8 * HOUR, 3600, stages = awake, startOffset = 7200)))
            assertEquals(listOf(7 * HOUR, 0L, 7 * HOUR), listOf(night.clockAsleep.sumOf { (from, to) -> to - from }, night.clockAsleep.first().first, night.clockAsleep.last().second))
        } finally {
            java.util.TimeZone.setDefault(zone)
        }
    }

    @Test
    fun `what is not known is left out and does not count as bad`() {
        val first = sleep(*night(today, -1.0, 7.1).toList().toTypedArray(), days = 3).getValue(today)
        assertNull("no usual hours yet", first.timing)
        assertEquals("nothing to catch up yet", 0L, first.catchUp)
        assertEquals(100.0, first.score, 0.0)
        val plain = SleepParts.of(Night.of(listOf("a" to Session(SessionType.SLEEP, at(today, 0.0), at(today, 8.0), 0))), SleepParts.NEED).getValue(today)
        assertNull("the device does not tell when somebody was awake", plain.quality)
    }

    @Test
    fun `what the device does not tell apart counts as asleep, but never the time awake`() {
        val mixed = Night.of(listOf(today to true, today.minusDays(1) to false).map { (day, told) ->
            "a" to Session(SessionType.SLEEP, at(day, 0.0), at(day, 8.0), 0, stages = if (told) listOf(Stage(StageKind.AWAKE, at(day, 2.0), at(day, 3.0))) else emptyList())
        })
        assertEquals("nothing is told for one night", listOf(.875, null), SleepParts.of(mixed, SleepParts.NEED).let { all -> listOf(today, today.minusDays(1)).map { all.getValue(it).undisturbed } })
        val sometime = Night.of(listOf("a" to Session(SessionType.SLEEP, at(today, 0.0), at(today, 8.0), 0, stages = listOf(Stage(StageKind.AWAKE_SOMETIME, at(today, 0.0), at(today, 2.0))))))
        assertEquals("awake, but nobody knows when", .75, SleepParts.of(sometime, SleepParts.NEED).getValue(today).undisturbed!!, .001)
        fun parts(vararg stages: Stage) = SleepParts.of(Night.of(listOf("a" to Session(SessionType.SLEEP, at(today, 0.0), at(today, 8.0), 0, stages = stages.toList()))), SleepParts.NEED).getValue(today)
        val twice = Night.of(listOf(0.0 to 3.0, 4.0 to 8.0).map { (from, to) -> "a" to Session(SessionType.SLEEP, at(today, from), at(today, to), 0) })
        assertNull("the time between two sessions is not all of the time awake", SleepParts.of(twice, SleepParts.NEED).getValue(today).undisturbed)
        val awake = Stage(StageKind.AWAKE, at(today, 2.0), at(today, 4.0))
        assertEquals("only the time awake is told", .75, parts(awake).undisturbed!!, .001)
        val partly = parts(Stage(StageKind.DEEP, at(today, 1.0), at(today, 2.0)), awake)
        assertEquals(6 * HOUR, partly.asleep)
        assertEquals("stages for a part of the night", .75, partly.undisturbed!!, .001)
        val nights = (0L..7).flatMap { ago ->
            val day = today.minusDays(ago)
            val late = if (ago == 0L) 2.0 else 0.0
            Night.of(listOf("a" to Session(SessionType.SLEEP, at(day, late), at(day, late + 8), 0, stages = listOf(Stage(StageKind.DEEP, at(day, late + 1), at(day, late + 2)))))).toList()
        }.toMap()
        assertEquals("the usual hours are those of the whole nights", .75, SleepParts.of(nights, SleepParts.NEED).getValue(today).inHours!!, .001)
    }

    // Effort

    private val effort = Effort(50.0, 190)

    /** A reading per minute, [hard] minutes at 150 from 12:00 on, until [until] hours. */
    private fun day(day: LocalDate, hard: Int, until: Int = 24, from: Int = 0) =
        (from * 60 until until * 60).map { minute -> at(day, 0.0).let { Sample(Metric.HEART_RATE, it + minute * MINUTE, it + minute * MINUTE, 0, if (minute in 720 until 720 + hard) 150.0 else 70.0) } }

    private fun times(days: Map<LocalDate, Map<String, List<Sample>>>) = EffortTimes(today, compareBy(::rank), { effort }) { use -> days.forEach(use) }
    private val before = (1..20).associate { today.minusDays(it.toLong()).let { day -> day to mapOf("band" to day(day, 10 + it)) } }

    @Test
    fun `only a raised heart rate counts, and high minutes count more`() {
        assertEquals(0.0, effort.points(90.0), 0.0)
        assertTrue(effort.points(170.0) > 2 * effort.points(130.0))
        assertEquals("more than the highest counts as the highest", effort.points(190.0), effort.points(230.0), 0.0)
        assertEquals(listOf(1.0, 63.0, 95.0, 100.0), listOf(0.0, 100.0, 300.0, 5000.0).map(Effort::score))
    }

    @Test
    fun `the last reading of today counts only up to its own minute`() {
        fun effort(every: Int) = (0..720 step every).map { at(today, 0.0).let { start -> Sample(Metric.HEART_RATE, start + it * MINUTE, start + it * MINUTE, 0, if (it == 720) 150.0 else 70.0) } }
            .let { times(mapOf(today to mapOf("band" to it))) }.days.getValue(today).value
        assertEquals(effort(1), effort(30), 0.0)
    }

    @Test
    fun `what a strap measures counts once, also when it ends before the next reading of the band`() {
        fun beats(minutes: IntProgression, bpm: (Int) -> Double) = minutes.map { at(today, 0.0).let { start -> Sample(Metric.HEART_RATE, start + it * MINUTE, start + it * MINUTE, 0, bpm(it)) } }
        val day = mapOf("band" to beats(0..720 step 30) { if (it == 720) 150.0 else 70.0 }, "app/Polar H10/strap" to beats(720..729) { 150.0 })
        assertEquals(Effort.score(10 * effort.points(150.0)), times(mapOf(today to day)).days.getValue(today).value, 0.0)
    }

    @Test
    fun `the last reading of a day lasts until midnight at most`() {
        val day = today.minusDays(1)
        val readings = (0..31).map { at(day, 0.0).let { start -> Sample(Metric.HEART_RATE, start + (509 + it * 30) * MINUTE, start + (509 + it * 30) * MINUTE, 0, 70.0) } }
        assertEquals("931 minutes are less than two thirds", emptySet<LocalDate>(), times(mapOf(day to mapOf("band" to readings))).days.keys)
    }

    @Test
    fun `effort is compared with the same time of day`() {
        val morning = times(before + (today to mapOf("band" to day(today, 30, 10))))
        assertEquals(1.0, morning.days.getValue(today).value, 0.0)
        assertEquals(600, morning.until)
        assertEquals("nobody has done anything by ten", 1.0, morning.usual(morning.until)!!.high, 0.0)
        val evening = times(before + (today to mapOf("band" to day(today, 60, 18))))
        assertTrue(evening.enough)
        assertTrue(evening.days.getValue(today).value > evening.usual(evening.until)!!.high)
        assertEquals(Effort.score(60 * effort.points(150.0)), evening.days.getValue(today).value, 0.0)
    }

    @Test
    fun `each day has the resting heart rate of its time, and only days of the same device are usual`() {
        val readings = before + (today to mapOf("band" to day(today, 30)))
        val fitter = today.minusDays(5)
        // The middle of both is 50.
        val resting = mapOf(today.minusDays(18) to 65.0, fitter to 35.0)
        val times = EffortTimes(today, compareBy(::rank), { Effort.on(it, resting, 190) }) { use -> readings.forEach(use) }
        assertEquals("without one a day has no effort", today.minusDays(18), times.days.keys.min())
        assertNull("higher than the highest", Effort.on(today, resting, 40))
        assertEquals(Effort.score(16 * Effort(65.0, 190).points(150.0)), times.days.getValue(today.minusDays(6)).value, 0.0)
        assertEquals(Effort.score(15 * effort.points(150.0)), times.days.getValue(fitter).value, 0.0)
        assertTrue(times.usual(24 * 60) != null)
        assertNull(times(before + (today to mapOf("new band" to day(today, 30)))).usual(24 * 60))
    }

    @Test
    fun `a day that was hardly measured does not look calm`() {
        val yesterday = today.minusDays(1)
        val times = times(before + (yesterday to mapOf("band" to day(yesterday, 0, 8))) + (today to mapOf("band" to day(today, 30, 18, 11))))
        assertFalse(yesterday in times.days)
        assertTrue("today shows what there is", today in times.days)
        assertFalse(times.enough)
        assertEquals(7 * 60, times.measured)
    }

    @Test
    fun `while a chest strap measures, only that counts`() {
        val strap = day(today, 30).filter { it.start in at(today, 12.0) until at(today, 12.5) }.map { it.copy(value = 170.0) }
        val both = times(mapOf(today to mapOf("band" to day(today, 30), "app/Polar H10/strap" to strap)))
        assertEquals(Effort.score(30 * effort.points(170.0)), both.days.getValue(today).value, 0.0)
        assertEquals("band", both.days.getValue(today).source)
        assertEquals("a day has no more minutes than it has", 24 * 60, both.measured)
    }

    @Test
    fun `what a reading of the band lasts into the next day does not count at the start of its own`() {
        val day = today.minusDays(1)
        fun beats(minutes: IntProgression, bpm: (Int) -> Double) = minutes.map { at(day, 0.0) + it * MINUTE to bpm(it) }.map { (time, value) -> Sample(Metric.HEART_RATE, time, time, 0, value) }
        val both = mapOf("band" to beats(15..1425 step 30) { if (it == 1425) 150.0 else 70.0 }, "app/Polar H10/strap" to beats(1430..1439) { 60.0 })
        assertEquals("only 23:45 to 23:50", Effort.score(5 * effort.points(150.0)), times(mapOf(day to both)).days.getValue(day).value, 0.0)
    }

    @Test
    fun `a reading of the band counts only until the strap starts`() {
        val band = (0 until 288).map { at(today, 0.0) + (it * 5 - 2) * MINUTE }.drop(1).map { Sample(Metric.HEART_RATE, it, it, 0, 150.0) }
        val strap = (720 until 750).map { at(today, 0.0) + it * MINUTE }.map { Sample(Metric.HEART_RATE, it, it, 0, 150.0) }
        val alone = times(mapOf(today to mapOf("band" to band)))
        val both = times(mapOf(today to mapOf("band" to band, "app/Polar H10/strap" to strap)))
        // Minute 718 to 720 is the band's, and 748 to 753 is cut to the time after the strap.
        assertEquals(alone.measured, both.measured)
        assertEquals(alone.days.getValue(today).value, both.days.getValue(today).value, 0.0)
    }

    @Test
    fun `a day without its morning is no comparison for a morning`() {
        val late = (1..20).associate { today.minusDays(it.toLong()).let { day -> day to mapOf("band" to day(day, 30, from = 8)) } }
        val times = times(late + (today to mapOf("band" to day(today, 30, 10))))
        assertEquals("the whole days are measured long enough", 21, times.days.size)
        assertNull(times.usual(times.until))
        assertTrue(times.usual(24 * 60) != null)
    }

    @Test
    fun `a day with a clock change is as long as it is`() {
        fun changed(day: LocalDate, by: Int, measured: Int): Boolean {
            // From midnight, at a reading per minute. The clock changes after two hours.
            val readings = (0 until measured).map { (at(day, 0.0) + it * MINUTE).let { time -> Sample(Metric.HEART_RATE, time, time, if (it < 120) 0 else by * 3600, 70.0) } }
            return day in times(mapOf(day to mapOf("band" to readings))).days
        }
        val day = today.minusDays(1)
        assertEquals("two thirds of 23 hours are 920 minutes", listOf(false, true), listOf(919, 920).map { changed(day, 1, it) })
        assertEquals("two thirds of 25 hours are 1000 minutes", listOf(false, true), listOf(999, 1000).map { changed(day, -1, it) })
    }

    @Test
    fun `one hour measured every second does not hide the rest of the day`() {
        for (every in listOf(1, 5, 10, 30)) {
            val calm = day(today, 60).filter { it.start / MINUTE % every == 0L }
            val dense = calm.filter { it.start >= at(today, 1.0) } + (0 until 3600).map { (at(today, 0.0) + it * 1000L).let { time -> Sample(Metric.HEART_RATE, time, time, 0, 70.0) } }
            // Of the last reading, and the last one before the slower part, nobody knows how long it held.
            for ((readings, least) in listOf(calm to 24 * 60 - every + 1, dense.sortedBy { it.start } to 24 * 60 - 2 * every + 1)) times(mapOf(today to mapOf("band" to readings))).let {
                assertTrue("every $every minutes", it.measured in least..24 * 60)
                assertEquals(Effort.score(60 * effort.points(150.0)), it.days.getValue(today).value, 0.0)
            }
        }
    }

    @Test
    fun `a gap does not count`() {
        val gap = day(today, 30).filter { it.start < at(today, 12.1) || it.start >= at(today, 12.4) }
        assertTrue(times(mapOf(today to mapOf("band" to gap))).measured in 24 * 60 - 18..24 * 60 - 16)
    }

    // Vitals and the journal

    @Test
    fun `vitals have a wider range than usual, from 14 nights on`() {
        val days = (1L..60).associate { today.minusDays(it) to it.toDouble() }
        assertEquals(3.0 to 57.0, Vital.range(days, today)!!.let { it.low to it.high })
        assertNull(Vital.range(days.filterValues { it < 14 }, today))
    }

    @Test
    fun `whether a score fits the feeling is only said after 90 mornings`() {
        val scores = (1L..100).associate { today.minusDays(it) to (it * 37 % 100).toDouble() }
        assertNull(Agreement.of(scores, scores.filterKeys { it >= today.minusDays(89) }).fits)
        assertEquals(true, Agreement.of(scores, scores.mapValues { 1 + (it.value / 10).toInt().toDouble() }).fits)
        assertEquals("the other way round is no fit", false, Agreement.of(scores, scores.mapValues { -it.value }).fits)
        assertNull("always the same answer tells nothing", Agreement.of(scores, scores.mapValues { 7.0 }).fits)
        assertEquals(0, Agreement.of(scores, emptyMap()).mornings)
    }
}
