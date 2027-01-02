package io.github.meldgrove.health

import androidx.test.core.app.ApplicationProvider
import io.github.meldgrove.health.core.GADGETBRIDGE
import io.github.meldgrove.health.core.HOUR
import io.github.meldgrove.health.core.MINUTE
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Metric
import io.github.meldgrove.health.core.Period
import io.github.meldgrove.health.core.Profile
import io.github.meldgrove.health.core.Record
import io.github.meldgrove.health.core.Sample
import io.github.meldgrove.health.core.Session
import io.github.meldgrove.health.core.SessionType
import io.github.meldgrove.health.core.Usual
import io.github.meldgrove.health.core.Zones
import java.time.LocalDate
import java.time.ZoneId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class SnapshotsTest {
    private val store = Store(ApplicationProvider.getApplicationContext(), null)
    private val today = LocalDate.of(2026, 11, 20)
    private val basis = Basis(today, ZoneId.of("UTC"), Zones(190), Profile(), emptyMap(), everything = false)

    @After
    fun close() = store.close()

    private fun at(ago: Long, minutes: Long = 0) = basis.daysAgo(ago) + minutes * MINUTE

    /** At 20:00. */
    private fun snapshot(basis: Basis = this.basis, quick: Boolean = false) = Snapshots(store).of(basis, emptyMap(), at(0, 20 * 60), quick)

    private fun put(id: String, metric: Metric, ago: Long, minutes: Iterable<Int>, value: Double, source: String = GADGETBRIDGE, length: Long = 0) =
        store.put(listOf(Record(source, "$source $metric $id $ago", minutes.map { Sample(metric, at(ago, it.toLong()), at(ago, it + length), 0, value) })))

    private fun night(ago: Long, hours: Long = 7) =
        store.put(listOf(Record(GADGETBRIDGE, "night $ago", sessions = listOf(Session(SessionType.SLEEP, at(ago), at(ago, hours * 60), 0)))))

    private fun run(ago: Long) =
        store.put(listOf(Record(GADGETBRIDGE, "run $ago", sessions = listOf(Session(SessionType.ACTIVITY, at(ago, 1080), at(ago, 1110), 0, "Running")))))

    @Test
    fun `older values wait until somebody wants them, and the others stay the same`() {
        for (ago in 0L..900) {
            night(ago)
            // Long ago the device measured all night, later once, and now and then also after getting up.
            put("asleep", Metric.HRV, ago, if (ago > 800) 30..400 step 30 else 60..60, 50.0 + ago % 7)
            if (ago % 2 == 0L) put("awake", Metric.HRV, ago, 600..600, 90.0)
        }
        val some = snapshot()
        val all = snapshot(basis.copy(everything = true))
        assertNull(all.since)
        assertEquals(901, all.nights.size)
        assertEquals(some.since, some.nights.keys.min())
        for ((day, value) in some.days.getValue(Measure.HRV)) assertEquals(value, all.days.getValue(Measure.HRV)[day])
    }

    @Test
    fun `all is read at once if nothing is older`() {
        night(0)
        night(700)
        assertNull(snapshot().since)
    }

    @Test
    fun `what the person says counts on all days`() {
        for (ago in 0L..3) {
            night(ago)
            put("resting", Metric.RESTING_HEART_RATE, ago, 400..400, 55.0)
            put("rest", Metric.HEART_RATE, ago, 0..1190 step 5, 60.0)
            put("effort", Metric.HEART_RATE, ago, 601..629 step 2, 130.0)
            put("watch", Metric.STEPS, ago, 600..600, 1000.0, length = 30)
            if (ago < 2) put("phone", Metric.STEPS, ago, 600..600, 700.0, "phone.app", length = 30)
        }
        val before = snapshot()
        fun Snapshot.yesterday(measure: Measure) = values.getValue(measure)[today.minusDays(1)]
        assertEquals(1000.0, before.yesterday(Measure.STEPS))

        val highest = snapshot(basis.copy(zones = Zones(160)))
        assertNotNull(highest.yesterday(Measure.EFFORT))
        assertNotEquals(before.yesterday(Measure.EFFORT), highest.yesterday(Measure.EFFORT))

        val need = snapshot(basis.copy(profile = Profile(sleepNeed = 10 * HOUR)))
        assertNotNull(need.yesterday(Measure.SLEEP_SCORE))
        assertNotEquals(before.yesterday(Measure.SLEEP_SCORE), need.yesterday(Measure.SLEEP_SCORE))

        val phone = snapshot(basis.copy(first = mapOf("steps" to listOf("phone.app"))))
        assertEquals(700.0, phone.yesterday(Measure.STEPS))
        assertEquals("a day without it keeps the other", 1000.0, phone.values.getValue(Measure.STEPS)[today.minusDays(3)])
    }

    @Test
    fun `an app that has stopped does not hide today's heart rate of another`() {
        for (ago in 1L..5) put("old", Metric.HEART_RATE, ago, 0..1439 step 10, 60.0)
        put("new", Metric.HEART_RATE, 0, 0..600 step 10, 70.0, "other.app")
        val data = snapshot()
        assertEquals(70.0, data.pulse?.value)
        assertEquals("from 22:00 the evening before", at(1, 22 * 60), data.heartRate.first().start)
        assertEquals(setOf(60.0, 70.0), data.heartRate.map { it.value }.toSet())
    }

    @Test
    fun `the quick one shows the same today`() {
        for (ago in 0L..100) {
            night(ago)
            put("resting", Metric.RESTING_HEART_RATE, ago, 400..400, 55.0 + ago % 3)
            put("day", Metric.HEART_RATE, ago, 0..1190 step 10, 90.0 + ago % 5)
            put("steps", Metric.STEPS, ago, 600..600, 1000.0 + ago, length = 30)
        }
        val quick = snapshot(quick = true)
        val all = snapshot()
        for (measure in Measure.entries) {
            assertEquals(measure.title, all.values.getValue(measure)[today], quick.values.getValue(measure)[today])
            assertEquals(measure.title, all.check.usual(measure), quick.check.usual(measure))
        }
        fun effort(data: Snapshot) = data.values.getValue(Measure.EFFORT).filterKeys { it >= today.minusDays(28 + Usual.DAYS) }
        assertEquals("four weeks, and what was usual before them", 89, effort(quick).size)
        assertEquals(effort(all), effort(quick))
        assertEquals(all.heartRate, quick.heartRate)
        assertEquals(all.steps?.until, quick.steps?.until)
        assertTrue(quick.values.getValue(Measure.HEART_RATE).size < all.values.getValue(Measure.HEART_RATE).size)
    }

    @Test
    fun `what is optional is shown once it has a value, also before one can be worked out`() {
        assertTrue(snapshot().empty)
        night(0)
        put("night", Metric.SKIN_TEMPERATURE, 0, 60..180 step 30, 33.5)
        val data = snapshot()
        assertEquals("nothing to compare with yet", emptyMap<LocalDate, Double>(), data.values.getValue(Measure.SKIN))
        assertEquals(listOf(Measure.SKIN), data.shown(listOf(Measure.SKIN, Measure.OXYGEN, Measure.BLOOD_PRESSURE)))
    }

    @Test
    fun `steps of today count up to now, and without any there are none`() {
        put("steps", Metric.STEPS, 1, 600..600, 1000.0, length = 30)
        assertNull(snapshot().steps)
        put("steps", Metric.STEPS, 0, 600..600, 500.0, length = 30)
        assertEquals(630, snapshot().steps?.until)
        put("later", Metric.HEART_RATE, 0, 1300..1300, 60.0)
        assertEquals("not later than it is", 20 * 60, snapshot().steps?.until)
    }

    @Test
    fun `an activity from long ago comes with its heart rate only if it is the newest`() {
        run(900)
        run(950)
        assertEquals(listOf(at(900, 1080)), snapshot().activities.map { it.session.start })
        run(3)
        val data = snapshot()
        assertEquals(listOf(at(3, 1080)), data.activities.map { it.session.start })
        assertEquals(3, data.workouts.size)
        assertEquals(3, Snapshots(store).activities(data.workouts).size)
    }

    @Test
    fun `a period waits for older values until all that it needs is read`() {
        for (ago in 0L..900) night(ago)
        put("scale", Metric.WEIGHT, 850, 400..400, 75.0)
        put("scale", Metric.WEIGHT, 10, 400..400, 75.0)
        val data = snapshot()
        val since = data.since!!
        fun ends(period: Period?) = generateSequence(since) { it.plusDays(1) }.first { data.reads(Measure.SLEEP, it, period) }

        // Each time 60 days for what was usual, and before them the longer one of the period before and the calendar.
        assertEquals(since.plusDays(60 + 2 * 364 - 1), ends(Period.YEAR))
        assertEquals(since.plusDays(60 + CALENDAR), ends(Period.MONTH))
        assertEquals("a night needs what was usual before it, and what that is worked out from", since.plusDays(120), ends(null))

        for (period in Period.entries) assertEquals(period.title, period != Period.ALL, data.reads(Measure.SLEEP, today, period))
        assertTrue(data.reads(Measure.SLEEP, today))
        assertTrue("nothing waits on today, also without any value", data.reads(Measure.RESTING, today, Period.MONTH))
        assertTrue(data.reads(Measure.WEIGHT, today.minusDays(5), Period.MONTH))
        assertFalse("an older value may be the last one before that day", data.reads(Measure.WEIGHT, today.minusDays(20), Period.MONTH))

        val all = snapshot(basis.copy(everything = true))
        for (period in Period.entries + null) assertTrue(all.reads(Measure.WEIGHT, today.minusDays(895), period))
    }
}
