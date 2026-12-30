package io.github.meldgrove.health

import androidx.test.core.app.ApplicationProvider
import io.github.meldgrove.health.core.GADGETBRIDGE
import io.github.meldgrove.health.core.HOUR
import io.github.meldgrove.health.core.MINUTE
import io.github.meldgrove.health.core.Metric
import io.github.meldgrove.health.core.Record
import io.github.meldgrove.health.core.Sample
import io.github.meldgrove.health.core.Session
import io.github.meldgrove.health.core.SessionType
import io.github.meldgrove.health.core.Stage
import io.github.meldgrove.health.core.StageKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class StoreTest {
    private val store = Store(ApplicationProvider.getApplicationContext(), null)

    @After
    fun close() = store.close()

    private fun beats(id: String, minutes: IntRange, source: String = GADGETBRIDGE) =
        Record(source, id, minutes.map { one(Metric.HEART_RATE, it * MINUTE, 60.0 + it) })

    private fun one(metric: Metric, time: Long, value: Double) = Sample(metric, time, time, 0, value)

    private fun count(metric: Metric) = store.delivered(metric).sumOf { it.count }

    @Test
    fun `reading twice changes nothing`() {
        repeat(2) { store.put(listOf(beats("a", 0..9))) }
        assertEquals(10, count(Metric.HEART_RATE))
    }

    @Test
    fun `readings grouped into other records stay single`() {
        store.put(listOf(beats("a", 0..9)))
        store.put(listOf(beats("b", 5..14)))
        assertEquals(15, count(Metric.HEART_RATE))
        assertEquals((0..14).map { it * MINUTE }, store.heartRate(0, HOUR).map { it.start })
    }

    @Test
    fun `a deleted heart rate record names the time to read again`() {
        store.put(listOf(beats("a", 0..9)))
        store.put(listOf(beats("b", 5..14)))
        assertEquals(listOf(5 * MINUTE..14 * MINUTE), store.delete(listOf("b", "unknown")))
        store.put(listOf(beats("a", 0..9)))
        assertEquals(10, count(Metric.HEART_RATE))
    }

    @Test
    fun `sources stay side by side and are not mixed`() {
        store.put(listOf(beats("a", 0..9), beats("a", 0..9, "other.app")))
        assertEquals(20, count(Metric.HEART_RATE))
        assertEquals(10, store.heartRate(0, HOUR).size)
    }

    @Test
    fun `a night that grows replaces itself`() {
        fun night(end: Long) = Record(GADGETBRIDGE, "n", sessions = listOf(Session(SessionType.SLEEP, 0, end, 3600, stages = listOf(Stage(StageKind.DEEP, 0, end)))))
        store.put(listOf(night(HOUR)))
        store.put(listOf(night(7 * HOUR)))
        val (source, session) = store.sessions(SessionType.SLEEP, 0).single()
        assertEquals(GADGETBRIDGE, source)
        assertEquals(night(7 * HOUR).sessions.single(), session)
    }

    @Test
    fun `a corrected time leaves no old value behind`() {
        store.put(listOf(Record("scale", "7", listOf(one(Metric.WEIGHT, HOUR, 75.0)))))
        store.put(listOf(Record("scale", "7", listOf(one(Metric.WEIGHT, 2 * HOUR, 75.0)))))
        assertEquals(1, count(Metric.WEIGHT))
    }

    @Test
    fun `replacing drops what is gone, but an empty answer drops nothing`() {
        fun weight(id: Int) = Record("scale", "$id", listOf(one(Metric.WEIGHT, id * HOUR, 75.0)))
        store.put(listOf(Record("other", "1", listOf(one(Metric.WEIGHT, 0, 80.0)))))
        store.replace("scale", listOf(weight(1), weight(2)))
        store.replace("scale", listOf(weight(2), weight(3)))
        store.replace("scale", emptyList())
        assertEquals(mapOf("scale" to 2, "other" to 1), store.delivered(Metric.WEIGHT).associate { it.source to it.count })
    }

    @Test
    fun `days add up steps, average HRV and take the last weight`() {
        val day = 24 * HOUR
        store.put(
            listOf(
                Record("a", "1", listOf(one(Metric.STEPS, 8 * HOUR, 100.0), one(Metric.STEPS, 9 * HOUR, 200.0), one(Metric.STEPS, day, 50.0))),
                Record("a", "2", listOf(one(Metric.HRV, 23 * HOUR, 40.0), one(Metric.HRV, day + HOUR, 60.0))),
                Record("a", "3", listOf(one(Metric.WEIGHT, 7 * HOUR, 75.0), one(Metric.WEIGHT, 20 * HOUR, 76.0))),
            ),
        )
        assertEquals(listOf(300.0, 50.0), store.days(Metric.STEPS, 0).map { it.value })
        assertEquals("the evening belongs to the next day", listOf(1L to 50.0), store.days(Metric.HRV, 0).map { it.day.toEpochDay() to it.value })
        assertEquals(listOf(76.0), store.days(Metric.WEIGHT, 0).map { it.value })
    }

    @Test
    fun `progress is kept per path`() {
        assertNull(store.progress("STEPS"))
        val progress = Progress("token", 5, true, null)
        store.save("STEPS", progress.copy(token = null, error = "x"))
        store.save("STEPS", progress)
        assertEquals(progress, store.progress("STEPS"))
    }
}
