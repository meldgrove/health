package io.github.meldgrove.health

import androidx.test.core.app.ApplicationProvider
import io.github.meldgrove.health.core.APPLE
import io.github.meldgrove.health.core.BloodPressure
import io.github.meldgrove.health.core.Detail
import io.github.meldgrove.health.core.GADGETBRIDGE
import io.github.meldgrove.health.core.HOUR
import io.github.meldgrove.health.core.MINUTE
import io.github.meldgrove.health.core.Metric
import io.github.meldgrove.health.core.Night
import io.github.meldgrove.health.core.OPEN_SCALE
import io.github.meldgrove.health.core.Order
import io.github.meldgrove.health.core.Record
import io.github.meldgrove.health.core.Sample
import io.github.meldgrove.health.core.Session
import io.github.meldgrove.health.core.SessionType
import io.github.meldgrove.health.core.Sheet
import io.github.meldgrove.health.core.SlotValue
import io.github.meldgrove.health.core.Sport
import io.github.meldgrove.health.core.Stage
import io.github.meldgrove.health.core.StageKind
import io.github.meldgrove.health.core.StepSums
import io.github.meldgrove.health.core.TYPED
import io.github.meldgrove.health.core.ZEPP
import io.github.meldgrove.health.core.pickSource
import java.time.LocalDate
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class StoreTest {
    private val store = Store(ApplicationProvider.getApplicationContext(), null)

    private val by = Order().of(Metric.HEART_RATE)

    @After
    fun close() = store.close()

    private fun beats(id: String, minutes: IntRange, source: String = GADGETBRIDGE) =
        Record(source, id, minutes.map { one(Metric.HEART_RATE, it * MINUTE, 60.0 + it) })

    private fun one(metric: Metric, time: Long, value: Double) = Sample(metric, time, time, 0, value)

    /** What the source has deleted, on one page. */
    private fun gone(ids: List<String>, store: Store = this.store) {
        store.gone(ids)
        store.corrected(ids)
    }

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
        assertEquals((0..14).map { it * MINUTE }, store.heartRate(0, HOUR, by).map { it.start })
    }

    @Test
    fun `the usual day is averaged per part of a day`() {
        val offset = 3600
        store.put(listOf(Record(GADGETBRIDGE, "a", (0 until 40).map { it to if (it < 10) 50.0 else if (it < 20) 60.0 else 90.0 }.map { (m, v) -> Sample(Metric.HEART_RATE, 24 * HOUR + m * MINUTE, 24 * HOUR + m * MINUTE, offset, v) })))
        val day = LocalDate.of(1970, 1, 2)
        assertEquals(listOf(SlotValue(day, GADGETBRIDGE, 3, 55.0), SlotValue(day, GADGETBRIDGE, 4, 90.0)), store.heartRateByTime(0, 20).sortedBy { it.slot })
    }

    @Test
    fun `each minute counts once in a part of a day`() {
        store.put(listOf(Record(GADGETBRIDGE, "a", (0 until 15).map { one(Metric.HEART_RATE, it * MINUTE, 60.0) } + (15 * 60 until 20 * 60).map { one(Metric.HEART_RATE, it * 1000L, 120.0) })))
        assertEquals(listOf(SlotValue(LocalDate.of(1970, 1, 1), GADGETBRIDGE, 0, 75.0)), store.heartRateByTime(0, 20))
    }

    @Test
    fun `the average heart rate comes per day and source, without those measured too little`() {
        fun beats(source: String, day: Int, hours: IntRange, bpm: Double) = Record(source, "$source $day", hours.flatMap { hour -> (0 until 60 step 10).map { one(Metric.HEART_RATE, (day * 24 + hour) * HOUR + it * MINUTE, bpm) } })
        store.put(listOf(beats("a", 0, 0..23, 60.0), beats("b", 0, 0..23, 70.0), beats("a", 1, 0..9, 65.0), beats("b", 1, 5..23, 75.0), beats("a", 2, 7..7, 80.0)))
        val all = store.averageHeartRates(0, LocalDate.ofEpochDay(2)).associate { (it.source to it.day.toEpochDay()) to it.value }
        assertEquals(mapOf(("a" to 0L) to 60.0, ("b" to 0L) to 70.0, ("b" to 1L) to 75.0, ("a" to 2L) to 80.0), all)
    }

    @Test
    fun `steps count up to where their source has delivered`() {
        store.put(listOf(steps("s", HOUR, 2 * HOUR, 100.0), beats("b", 200..210, "a"), beats("c", 300..310, "other")))
        assertEquals(210 * MINUTE, store.until("a", 0))
        assertNull(store.until("a", 24 * HOUR))
        assertEquals(listOf("a" to 100.0), store.steps(0).map { (source, it) -> source to it.value })
        store.put(listOf(steps("over midnight", 23 * HOUR, 25 * HOUR, 60.0)))
        assertEquals("what began yesterday counts up to its end", 25 * HOUR, store.until("a", 24 * HOUR))
    }

    @Test
    fun `overlapping steps count once, and each day gets its own`() {
        store.put(listOf(steps("a", 22 * HOUR, 26 * HOUR, 400.0), steps("b", 23 * HOUR, 24 * HOUR, 100.0), beats("c", 600..610, "a")))
        assertEquals(listOf(200.0, 200.0), store.days(Metric.STEPS, 0).map { it.value })
        assertEquals(mapOf((LocalDate.of(1970, 1, 1) to "a") to 600), store.begins(0))
    }

    private fun session(type: SessionType, id: String, start: Long, end: Long) = Record(GADGETBRIDGE, id, sessions = listOf(Session(type, start, end, 0)))

    private fun steps(id: String, start: Long, end: Long, value: Double) = Record("a", id, listOf(Sample(Metric.STEPS, start, end, 0, value)))

    private fun ends() = store.sessions(SessionType.SLEEP, 0).map { it.second.end }

    @Test
    fun `what the source deletes stays`() {
        store.put(listOf(beats("a", 0..9), session(SessionType.SLEEP, "n", 0, HOUR), Record("b", "w", listOf(one(Metric.WEIGHT, HOUR, 75.0))), steps("s", 0, HOUR, 100.0)))
        gone(listOf("a", "n", "w", "s", "unknown"))
        assertEquals(10, count(Metric.HEART_RATE))
        assertEquals(listOf(HOUR), ends())
        assertEquals(1, count(Metric.WEIGHT))
        assertEquals(listOf(100.0), store.days(Metric.STEPS, 0).map { it.value })
    }

    @Test
    fun `a correction under a new id replaces the old record, whatever comes first`() {
        store.put(listOf(session(SessionType.SLEEP, "old", 0, 7 * HOUR), steps("old steps", 0, HOUR, 100.0)))
        store.put(listOf(session(SessionType.SLEEP, "new", HOUR, 8 * HOUR), steps("new steps", 0, 2 * HOUR, 150.0)))
        gone(listOf("old", "old steps"))
        assertEquals(listOf(8 * HOUR), ends())
        assertEquals(listOf(150.0), store.days(Metric.STEPS, 0).map { it.value })

        gone(listOf("new", "new steps"))
        store.put(listOf(session(SessionType.SLEEP, "newest", 0, 9 * HOUR), steps("newest steps", MINUTE, HOUR, 120.0)))
        assertEquals(listOf(9 * HOUR), ends())
        assertEquals(listOf(120.0), store.days(Metric.STEPS, 0).map { it.value })
    }

    @Test
    fun `other times, types and sources replace nothing`() {
        store.put(listOf(session(SessionType.SLEEP, "n", 0, HOUR), steps("s", 0, HOUR, 100.0)))
        gone(listOf("n", "s"))
        store.put(
            listOf(
                session(SessionType.SLEEP, "later", HOUR, 2 * HOUR), session(SessionType.ACTIVITY, "activity", 0, HOUR), steps("later steps", HOUR, 2 * HOUR, 10.0),
                Record("other", "n", listOf(Sample(Metric.STEPS, 0, HOUR, 0, 5.0)), listOf(Session(SessionType.SLEEP, 0, HOUR, 0))),
            ),
        )
        assertEquals(3, ends().size)
        assertEquals(mapOf("a" to 110.0, "other" to 5.0), store.days(Metric.STEPS, 0).associate { it.source to it.value })
    }

    @Test
    fun `records deleted together all stay, even if they overlap`() {
        store.put(listOf(session(SessionType.SLEEP, "a", 0, 2 * HOUR), session(SessionType.SLEEP, "b", HOUR, 3 * HOUR)))
        gone(listOf("a", "b"))
        assertEquals(2, ends().size)
    }

    @Test
    fun `what was deleted here does not come back`() {
        val night = session(SessionType.SLEEP, "n", 0, HOUR)
        val weights = listOf(7, 8).map { Record("scale", "$it", listOf(one(Metric.WEIGHT, it * HOUR, 70.0 + it), one(Metric.BODY_FAT, it * HOUR, 18.0))) }
        store.put(weights + night + session(SessionType.SLEEP, "next", 30 * HOUR, 31 * HOUR))
        store.delete(GADGETBRIDGE, night.sessions)
        store.delete(store.measurements(LocalDate.ofEpochDay(0)).first())
        repeat(2) {
            assertEquals(listOf(31 * HOUR), ends())
            assertEquals(listOf(Measurement("scale", 8 * HOUR, 0, mapOf(Metric.WEIGHT to 78.0, Metric.BODY_FAT to 18.0))), store.measurements(LocalDate.ofEpochDay(0)))
            // Even a longer version of the night, and even after the source has deleted it.
            gone(listOf("n"))
            store.put(weights + session(SessionType.SLEEP, "n", 0, 2 * HOUR))
        }
    }

    @Test
    fun `what was typed can be changed and deleted, one value per day`() {
        val day = LocalDate.ofEpochDay(1)
        fun type(hour: Int, vararg values: Pair<Metric, Double?>) = store.type(day, hour * HOUR, 0, mapOf(*values))
        fun typed(metric: Metric) = store.days(metric, 0).filter { it.source == TYPED }.map { it.value }
        store.put(listOf(Record(OPEN_SCALE, "w", listOf(one(Metric.WEIGHT, 40 * HOUR, 76.0)))))
        type(30, Metric.WEIGHT to 75.0, Metric.WAIST to 84.0)
        assertEquals("before openScale, even if that is newer", 75.0, pickSource(store.days(Metric.WEIGHT, 0)).getValue(day).value, 0.0)
        type(32, Metric.WEIGHT to 75.5)
        assertEquals(listOf(75.5) to listOf(84.0), typed(Metric.WEIGHT) to typed(Metric.WAIST))
        type(33, Metric.WEIGHT to null, Metric.HIPS to null)
        assertEquals(emptyList<Double>() to listOf(84.0), typed(Metric.WEIGHT) to typed(Metric.WAIST))
        assertEquals("openScale's own stays", 1, count(Metric.WEIGHT))

        type(33, Metric.WAIST to null)
        assertEquals(emptyList<Double>(), typed(Metric.WAIST))
        type(34, Metric.WAIST to 83.0)
        assertEquals("deleted is not forbidden", listOf(83.0), typed(Metric.WAIST))
        assertEquals("the copy hears of the deleted weight too", listOf("waist 1 1", "weight 1 0", "weight 1 1"), send().sorted())
    }

    @Test
    fun `another person's measurements are put aside and come back`() {
        fun weigh(time: Int, value: Double) = store.put(listOf(Record(OPEN_SCALE, "$time", listOf(one(Metric.WEIGHT, time * HOUR, value)))))
        fun shown() = store.days(Metric.WEIGHT, 0).map { it.value }
        val ada = Person(1, "Ada B")
        val ben = Person(2, "Ben")
        assertNull(store.person())
        store.setPerson(ada, listOf(ada, ben))
        assertEquals(ada, store.person())
        weigh(1, 60.0)
        store.setPerson(ben, listOf(ada, ben))
        assertEquals(emptyList<Double>(), shown())
        assertEquals(emptyList<Delivered>(), store.delivered(Metric.WEIGHT))
        weigh(1, 80.0)
        store.setPerson(ada, listOf(ada, ben))
        assertEquals(listOf(60.0), shown())

        // openScale was reset, and the two were created again the other way round.
        val now = listOf(Person(1, "Ben"), Person(2, "Ada B"))
        store.setPerson(now[1], now)
        assertEquals(listOf(60.0), shown())
        store.setPerson(now[0], now)
        assertEquals(listOf(80.0), shown())
        store.setPerson(Person(1, "Benjamin"), listOf(Person(1, "Benjamin"), now[1]))
        assertEquals(listOf(80.0), shown())

        // Reset again, and only the other one was created, under the number of the one shown.
        val alone = Person(1, "Ada B")
        store.setPerson(alone, listOf(alone))
        assertEquals(listOf(60.0), shown())
    }

    @Test
    fun `an update keeps everything and finds openScale's measurements again`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val old = context.openOrCreateDatabase("old.db", 0, null)
        for (it in VERSION_1.split(";")) old.execSQL(it)
        old.version = 1
        old.close()
        Store(context, "old.db").use { store ->
            assertEquals(emptyList<String>(), send(store))
            store.sendAll()
            assertEquals(2, send(store).size)
            assertEquals("everything is read once more", Progress("token", 5, false, null, again = true), store.progress("WEIGHT"))
            store.put(listOf(Record(OPEN_SCALE, "$HOUR", listOf(one(Metric.WEIGHT, HOUR, 76.0)))))
            gone(listOf("uuid"), store)
            assertEquals(mapOf(OPEN_SCALE to 76.0, "other" to 80.0), store.days(Metric.WEIGHT, 0).associate { it.source to it.value })
            // Under the old number, so the deletion holds.
            store.delete(Measurement(OPEN_SCALE, HOUR, 0, emptyMap()))
            store.put(listOf(Record(OPEN_SCALE, "$HOUR", listOf(one(Metric.WEIGHT, HOUR, 75.0)))))
            assertEquals(listOf("other"), store.delivered(Metric.WEIGHT).map { it.source })
        }
    }

    @Test
    fun `sources stay side by side and are not mixed`() {
        store.put(listOf(beats("a", 0..9), beats("a", 0..9, "other.app")))
        assertEquals(20, count(Metric.HEART_RATE))
        assertEquals(10, store.heartRate(0, HOUR, by).size)
    }

    private val rower = "$GADGETBRIDGE/Concept2 PM5"
    private val strap = "$GADGETBRIDGE/Amazfit Helio Strap"

    @Test
    fun `two devices of one app overwrite, add up and correct nothing of each other`() {
        store.put(listOf(beats("a", 0..9, rower), beats("b", 0..9, strap)))
        assertEquals(mapOf(rower to 10, strap to 10), store.heartRates(0, HOUR).mapValues { it.value.size })
        store.put(listOf(rower, strap).map { Record(it, "steps $it", listOf(Sample(Metric.STEPS, 0, MINUTE, 0, 100.0))) })
        assertEquals(listOf(100.0, 100.0), store.days(Metric.STEPS, 0).map { it.value })
        store.put(listOf(rower, strap).map { Record(it, "row $it", sessions = listOf(Session(SessionType.ACTIVITY, 0, HOUR, 0))) })
        gone(listOf("row $rower"))
        assertEquals(2, store.sessions(SessionType.ACTIVITY, 0).size)
    }

    @Test
    fun `reading again puts a record under its device, and what was deleted stays deleted`() {
        val night = session(SessionType.SLEEP, "n", 0, HOUR)
        val nap = session(SessionType.SLEEP, "nap", 5 * HOUR, 6 * HOUR)
        store.put(listOf(beats("a", 0..9), night, nap, beats("a", 0..4, "other.app")))
        store.delete(GADGETBRIDGE, nap.sessions)
        send()
        store.put(listOf(beats("a", 0..9, strap), night.copy(source = strap), nap.copy(source = strap)))
        assertEquals(mapOf(strap to 10, "other.app" to 5), store.heartRates(0, HOUR).mapValues { it.value.size })
        assertEquals(listOf(strap to night.sessions.single()), store.sessions(SessionType.SLEEP, 0))
        assertEquals("the copy moves too", listOf("heart_rate 0 0", "heart_rate 0 10", "sleep 0 0", "sleep 0 1"), send().sorted())
    }

    @Test
    fun `the source with values on the most days counts, for each type`() {
        fun steps(source: String, day: Int) = Record(source, "$source $day", listOf(Sample(Metric.STEPS, day * 24 * HOUR, day * 24 * HOUR + MINUTE, 0, 9.0)))
        store.put(listOf(steps(strap, 1), steps(rower, 1), steps(rower, 2), session(SessionType.SLEEP, "n", 0, HOUR).copy(source = strap)))
        assertEquals(listOf(rower, strap), store.order(0).lists["steps"])
        assertEquals("only what is newer counts", listOf(rower), store.order(48 * HOUR).lists["steps"])
        assertEquals(listOf(strap), store.order(0).lists["sleep"])
    }

    @Test
    fun `a night of HRV is one day, and openScale stays first without new values`() {
        fun hrv(source: String, vararg hours: Int) = Record(source, "$source $hours", hours.map { one(Metric.HRV, it * HOUR, 50.0) })
        store.put(listOf(hrv(strap, 23, 25), hrv(rower, 25, 49), Record(OPEN_SCALE, "1", listOf(one(Metric.WEIGHT, 0, 75.0))), Record("other", "1", listOf(one(Metric.WEIGHT, 48 * HOUR, 75.0)))))
        assertEquals(listOf(rower, strap), store.order(0).lists["hrv"])
        assertEquals(listOf(OPEN_SCALE, "other"), store.order(24 * HOUR).lists["weight"])
        assertEquals("the evening before belongs to the first day", listOf(rower, strap), store.order(24 * HOUR).lists["hrv"])
        store.put(listOf(session(SessionType.SLEEP, "early", 22 * HOUR, 23 * HOUR), session(SessionType.SLEEP, "late", 24 * HOUR, 31 * HOUR), session(SessionType.SLEEP, "b", 24 * HOUR, 31 * HOUR).copy(source = "b"), session(SessionType.SLEEP, "b2", 48 * HOUR, 55 * HOUR).copy(source = "b")))
        assertEquals("two parts of one night are not two nights", listOf("b", GADGETBRIDGE), store.order(0).lists["sleep"])
    }

    @Test
    fun `of two that overlap and are both deleted, none is a correction of the other`() {
        store.put(listOf(steps("s", 0, HOUR, 100.0), steps("t", MINUTE, HOUR, 90.0)))
        for (id in listOf("s", "t")) store.gone(listOf(id))
        store.corrected(listOf("s", "t"))
        assertEquals(listOf(100.0, 90.0), store.steps(0).map { it.second.value })
    }

    @Test
    fun `once each record is under its device, a deleted one stays beside that of another device`() {
        val mine = steps("s", 0, HOUR, 100.0).copy(source = GADGETBRIDGE)
        val other = steps("t", MINUTE, HOUR, 90.0).copy(source = GADGETBRIDGE)
        store.put(listOf(mine, other))
        store.put(listOf(other.copy(source = rower)))
        gone(listOf("s"))
        assertEquals(setOf(GADGETBRIDGE to 100.0, rower to 90.0), store.steps(0).map { (source, it) -> source to it.value }.toSet())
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
    fun `an older file does not undo what a newer one brought`() {
        fun day(version: Long, value: Double) = Record(ZEPP, "readiness 0", listOf(one(Metric.HRV, 0, value)), version = version)
        for ((version, value) in listOf(1L to 40.0, 3L to 50.0, 2L to 45.0)) store.put(listOf(day(version, value)))
        assertEquals(listOf(50.0), store.days(Metric.HRV, 0).map { it.value })
        store.put(listOf(day(3, 51.0)))
        assertEquals("the same one again counts", listOf(51.0), store.days(Metric.HRV, 0).map { it.value })
    }

    @Test
    fun `a night with two time zones keeps both, also through the copy`() {
        val night = Session(SessionType.SLEEP, 0, 8 * HOUR, 3600, startOffset = 7200)
        val plain = Session(SessionType.SLEEP, 24 * HOUR, 32 * HOUR, 3600)
        store.put(listOf(Record(ZEPP, "a", sessions = listOf(night)), Record(ZEPP, "b", sessions = listOf(plain))))
        val sheets = store.waiting(1_000_000).map { it.sheet }
        assertEquals("only where they differ", listOf("\"\",\"\"]]}", "\"\",\"\",7200]]}"), sheets.map { it.json().substringAfterLast("3600,") })
        Store(ApplicationProvider.getApplicationContext(), null).use { other ->
            other.restore(sheets)
            assertEquals(listOf(plain, night), other.sessions(SessionType.SLEEP, 0).map { it.second })
        }
    }

    @Test
    fun `an update finds the nights in which the clocks were changed`() {
        val zone = java.util.TimeZone.getDefault()
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Europe/Berlin"))
        try {
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            val change = java.time.Instant.parse("2026-10-25T01:00:00Z").toEpochMilli()
            context.openOrCreateDatabase("clock.db", 0, null).use { old ->
                for (it in VERSION_1.split(";")) old.execSQL(it)
                for ((id, start, offset) in listOf(Triple(11, change - 3 * HOUR, 3600), Triple(12, change + 21 * HOUR, 3600), Triple(13, change - 2 * HOUR, 32_400))) {
                    old.execSQL("INSERT INTO record VALUES ($id, 'n$id', 2)")
                    old.execSQL("INSERT INTO session VALUES ($id, ${SessionType.SLEEP.id}, 2, $start, ${start + 7 * HOUR}, $offset, '', '')")
                }
                old.version = 1
            }
            Store(context, "clock.db").use { store ->
                assertEquals("not where somebody was elsewhere", listOf(7200, 32_400, 3600), store.sessions(SessionType.SLEEP, 0).map { it.second }.sortedBy { it.start }.map { it.startOffset })
                assertEquals(1, store.waiting(1_000_000).size)
            }
        } finally {
            java.util.TimeZone.setDefault(zone)
        }
    }

    @Test
    fun `HRV measured all day counts only while asleep, and one value for a night always`() {
        val night = Night.of(listOf("a" to Session(SessionType.SLEEP, 23 * HOUR, 31 * HOUR, 0, stages = listOf(Stage(StageKind.AWAKE, 25 * HOUR, 26 * HOUR))))).values
        fun hrv(source: String, vararg at: Pair<Double, Double>) = Record(source, "hrv", at.map { (hour, value) -> one(Metric.HRV, (hour * HOUR).toLong(), value) })
        store.put(listOf(hrv("often", 20.0 to 20.0, 24.0 to 50.0, 25.0 to 20.0, 25.5 to 20.0, 27.0 to 60.0, 28.0 to 50.0, 29.0 to 60.0, 35.0 to 20.0), hrv("once", 24.0 - 1.5 to 44.0)))
        assertEquals(mapOf("often" to 55.0, "once" to 44.0), store.asleep(Metric.HRV, night).associate { it.source to it.value })
        val two = Night.of(listOf("a" to Session(SessionType.SLEEP, 23 * HOUR, 26 * HOUR, 0), "a" to Session(SessionType.SLEEP, 27 * HOUR, 31 * HOUR, 0))).values
        store.put(listOf(hrv("gap", 20.0 to 20.0, 24.0 to 50.0, 26.5 to 20.0, 28.0 to 50.0, 29.0 to 56.0)))
        assertEquals("a reading between two sessions shows how often it measures", 52.0, store.asleep(Metric.HRV, two).single { it.source == "gap" }.value, 0.0)

        val later = Night.of(listOf("a" to Session(SessionType.SLEEP, 47 * HOUR, 55 * HOUR, 0, stages = listOf(Stage(StageKind.AWAKE, 50 * HOUR, 51 * HOUR))))).values
        store.put(listOf(Record("often", "later", listOf(48.0 to 60.0, 50.5 to 100.0).map { (hour, value) -> one(Metric.HRV, (hour * HOUR).toLong(), value) })))
        fun often(all: Collection<Night>) = store.asleep(Metric.HRV, later, all = all).single { it.source == "often" && it.day == later.single().day }.value
        assertEquals("one night alone looks like a source that sums up", 80.0, often(later), 0.0)
        assertEquals("an older night shows how often it measures", 60.0, often(night + later), 0.0)
    }

    @Test
    fun `a corrected time leaves no old value behind`() {
        store.put(listOf(Record("scale", "7", listOf(one(Metric.WEIGHT, HOUR, 75.0)))))
        store.put(listOf(Record("scale", "7", listOf(one(Metric.WEIGHT, 2 * HOUR, 75.0)))))
        assertEquals(1, count(Metric.WEIGHT))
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
    fun `the two kinds of HRV never mix`() {
        store.put(listOf(Record("a", "1", listOf(one(Metric.HRV, HOUR, 40.0), one(Metric.HRV_SDNN, HOUR, 90.0)))))
        assertEquals(listOf(40.0), store.days(Metric.HRV, 0).map { it.value })
        assertEquals(listOf(90.0), store.days(Metric.HRV_SDNN, 0).map { it.value })
    }

    @Test
    fun `only readings during sleep count, not those while up between two sessions`() {
        val night = Night.of(listOf("a" to Session(SessionType.SLEEP, 23 * HOUR, 27 * HOUR, 0), "a" to Session(SessionType.SLEEP, 28 * HOUR, 31 * HOUR, 0)))
        store.put(listOf(Record("a", "1", listOf(one(Metric.SKIN_TEMPERATURE, 22 * HOUR, 30.0), one(Metric.SKIN_TEMPERATURE, 24 * HOUR, 34.0), one(Metric.SKIN_TEMPERATURE, 27 * HOUR + MINUTE, 20.0), one(Metric.SKIN_TEMPERATURE, 31 * HOUR, 35.0)))))
        assertEquals(listOf(1L to 34.5), store.asleep(Metric.SKIN_TEMPERATURE, night.values).map { it.day.toEpochDay() to it.value })
        assertEquals(emptyList<Any>(), store.asleep(Metric.OXYGEN_SATURATION, night.values))
        val overlapping = Night.of(listOf("a" to Session(SessionType.SLEEP, 23 * HOUR, 25 * HOUR, 0), "a" to Session(SessionType.SLEEP, 24 * HOUR, 31 * HOUR, 0)))
        store.put(listOf(Record("a", "2", listOf(one(Metric.OXYGEN_SATURATION, 24 * HOUR, 90.0), one(Metric.OXYGEN_SATURATION, 30 * HOUR, 96.0)))))
        assertEquals("a reading in two sessions counts once", listOf(93.0), store.asleep(Metric.OXYGEN_SATURATION, overlapping.values).map { it.value })
    }

    @Test
    fun `blood pressure needs both halves from the same source`() {
        store.put(
            listOf(
                Record("a", "1", listOf(one(Metric.SYSTOLIC, HOUR, 120.0), one(Metric.DIASTOLIC, HOUR, 80.0))),
                Record("a", "2", listOf(one(Metric.SYSTOLIC, 2 * HOUR, 130.0))),
                Record("b", "3", listOf(one(Metric.DIASTOLIC, 2 * HOUR, 85.0))),
            ),
        )
        assertEquals(listOf(BloodPressure("a", HOUR, 0, 120.0, 80.0)), store.bloodPressure(0))
    }

    @Test
    fun `a deleted blood pressure reading does not come back`() {
        val readings = listOf(1L, 2L).map { Record("a", "$it", listOf(one(Metric.SYSTOLIC, it * HOUR, 120.0 + it), one(Metric.DIASTOLIC, it * HOUR, 80.0))) }
        store.put(readings)
        store.delete(store.bloodPressure(0).first())
        store.put(readings)
        assertEquals(listOf(121.0), store.bloodPressure(0).map { it.upper })
    }

    @Test
    fun `a corrected distance replaces the old one`() {
        store.put(listOf(Record("a", "old", listOf(Sample(Metric.DISTANCE, 0, HOUR, 0, 5000.0)))))
        gone(listOf("old"))
        store.put(listOf(Record("a", "new", listOf(Sample(Metric.DISTANCE, MINUTE, HOUR, 0, 4800.0)))))
        assertEquals(listOf(4800.0), store.workout(listOf("a" to Session(SessionType.ACTIVITY, 0, HOUR, 0))).readings(Metric.DISTANCE).map { it.value })
    }

    @Test
    fun `a workout takes only what its own source measured during it`() {
        fun distance(from: Long, to: Long, meters: Double) = Sample(Metric.DISTANCE, from, to, 0, meters)
        val session = Session(SessionType.ACTIVITY, HOUR, 2 * HOUR, 0, "Laufen")
        store.put(
            listOf(
                Record("a", "1", listOf(Sample(Metric.SPORT, HOUR, 2 * HOUR, 0, Sport.RUNNING.id.toDouble())), listOf(session)),
                Record("a", "2", listOf(distance(HOUR, 2 * HOUR, 9000.0))), Record("a", "3", listOf(distance(2 * HOUR - MINUTE, 2 * HOUR + MINUTE, 50.0))),
                Record("b", "4", listOf(distance(HOUR, 2 * HOUR, 8000.0))),
            ),
        )
        assertEquals(listOf(9000.0), store.workout(listOf("a" to session)).readings(Metric.DISTANCE).map { it.value })
        assertEquals(Sport.RUNNING, store.workout(listOf("a" to session)).sport)
        store.put(listOf(Record("a/Pod", "5", listOf(distance(HOUR, 2 * HOUR, 7000.0), Sample(Metric.STEP_CADENCE, HOUR, HOUR, 0, 160.0)))))
        val both = store.workout(listOf("a" to session))
        assertEquals("another device of the app only adds what is missing", listOf(9000.0) to listOf(160.0), both.readings(Metric.DISTANCE).map { it.value } to both.readings(Metric.STEP_CADENCE).map { it.value })
    }

    @Test
    fun `two recordings of a workout are one, led by the one that measured more`() {
        val band = Session(SessionType.ACTIVITY, 0, 40 * MINUTE, 0, "Rudern")
        val row = Session(SessionType.ACTIVITY, 5 * MINUTE, 37 * MINUTE, 0, "Rowing")
        val calories = Sample(Metric.ACTIVE_CALORIES, 0, 40 * MINUTE, 0, 290.0)
        store.put(listOf(
            Record(strap, "1", listOf(calories, Sample(Metric.DISTANCE, 0, 40 * MINUTE, 0, 90.0)), listOf(band)),
            Record("rowing.app", "2", listOf(Sample(Metric.DISTANCE, row.start, row.end, 0, 7000.0), Sample(Metric.POWER, row.start, row.start, 0, 150.0), Sample(Metric.STEP_CADENCE, row.start, row.start, 0, 24.0)), listOf(row)),
        ))
        val recordings = store.workouts(0).single()
        assertEquals(listOf("rowing.app" to row, strap to band), recordings)
        val both = store.workout(recordings)
        assertEquals(listOf("7.00 km", "290 kcal"), both.facts.filter { it.name in listOf("Distance", "Active calories") }.map { it.value })
        assertEquals("over its own time, which begins earlier", mapOf(strap to listOf(Detail.CALORIES)), both.borrowed)

        store.put(listOf(Record(rower, "3", listOf(Sample(Metric.DISTANCE, row.start, row.end, 0, 7000.0), Sample(Metric.POWER, row.start, row.start, 0, 150.0)))))
        val alone = listOf(strap to band)
        assertEquals("another device of the same app adds something", mapOf(rower to listOf(Detail.POWER)), store.workout(alone).borrowed)
        val own = Session(SessionType.ACTIVITY, 30 * MINUTE, 39 * MINUTE, 0)
        store.put(listOf(Record(rower, "4", sessions = listOf(own))))
        assertEquals("but not if it has a recording of its own", emptyMap<String, List<Detail>>(), store.workout(alone).borrowed)
        store.delete(rower, listOf(own))
        val before = Session(SessionType.ACTIVITY, 0, 4 * MINUTE, 0)
        store.put(listOf(Record(rower, "5", sessions = listOf(before))))
        assertEquals("also if that is only during a part that the lead does not have", emptyMap<String, List<Detail>>(), store.workout(listOf("watch" to row, strap to band)).borrowed.filterKeys { it == rower })
        store.delete(rower, listOf(before))

        store.choose(listOf(band), Sport.BODYBUILDING)
        store.choose(listOf(row, band), Sport.POWERLIFTING)
        assertEquals("one choice for both", mapOf((row.start to row.end) to Sport.POWERLIFTING), store.chosen())
        store.delete("rowing.app", listOf(row))
        assertEquals("the other recording stays", listOf(listOf(strap to band)), store.workouts(0))
    }

    @Test
    fun `the person chooses the kind of an activity, and its source keeps its own`() {
        val session = Session(SessionType.ACTIVITY, HOUR, 2 * HOUR, 0, "Kraft")
        fun put(id: String, source: String = "a", end: Long = 2 * HOUR) =
            store.put(listOf(Record(source, id, listOf(Sample(Metric.SPORT, HOUR, end, 0, Sport.STRENGTH.id.toDouble())), listOf(session.copy(end = end)))))
        put("1")
        send()
        store.choose(listOf(session), Sport.POWERLIFTING)
        store.choose(listOf(session), Sport.BODYBUILDING)
        assertEquals(listOf("sport 0 1"), send())
        put("1", end = 3 * HOUR)
        assertEquals("after reading a longer one again", mapOf((HOUR to 3 * HOUR) to Sport.BODYBUILDING), store.chosen())
        assertEquals(listOf("Kraft"), store.sessions(SessionType.ACTIVITY, 0).map { it.second.title })
        assertEquals(Sport.STRENGTH, store.workout(listOf("a" to session.copy(end = 3 * HOUR))).sport)

        store.choose(listOf(session), null)
        assertEquals(emptyMap<Pair<Long, Long>, Sport>(), store.chosen())

        store.choose(listOf(session), Sport.POWERLIFTING)
        put("2", "b")
        store.delete("a", listOf(session.copy(end = 3 * HOUR)))
        assertEquals("the other app's stays", 1, store.chosen().size)
        store.delete("b", listOf(session))
        assertEquals(emptyMap<Pair<Long, Long>, Sport>(), store.chosen())
    }

    @Test
    fun `what begins as an activity ends belongs to the next one`() {
        val warmup = Session(SessionType.ACTIVITY, 0, 30 * MINUTE, 0)
        fun power(at: Long) = Sample(Metric.POWER, at, at, 0, 200.0)
        store.put(listOf(Record(strap, "1", listOf(power(30 * MINUTE)), listOf(warmup)), Record("watch", "2", listOf(power(29 * MINUTE)), listOf(warmup))))
        assertEquals(listOf("watch", strap), store.workouts(0).single().map { it.first })
        assertEquals(setOf("watch", strap), store.recorders(0, MINUTE))
        assertEquals(emptySet<String>(), store.recorders(30 * MINUTE, HOUR))
    }

    @Test
    fun `a choice does not spread to another activity with the same start`() {
        val gym = Session(SessionType.ACTIVITY, HOUR, HOUR + 90 * MINUTE, 0, "Kraft")
        val rowing = Session(SessionType.ACTIVITY, HOUR + MINUTE, HOUR + 21 * MINUTE, 0, "Rowing")
        val manual = Session(SessionType.ACTIVITY, HOUR, HOUR + 20 * MINUTE, 0, "Rudern")
        store.put(listOf(Record("a", "1", sessions = listOf(gym)), Record("b", "2", sessions = listOf(rowing)), Record("c//manual", "3", sessions = listOf(manual))))
        val chosen = mapOf((gym.start to gym.end) to Sport.POWERLIFTING)
        store.choose(listOf(gym), Sport.POWERLIFTING)
        assertEquals(chosen, store.chosen())
        store.choose(listOf(rowing, manual), null)
        assertEquals("taking back that of the other one", chosen, store.chosen())
        store.choose(listOf(manual, rowing), Sport.WEIGHTLIFTING)
        assertEquals("one for each", chosen + ((rowing.start to rowing.end) to Sport.WEIGHTLIFTING), store.chosen())
        store.delete("b", rowing, listOf(manual), Sport.WEIGHTLIFTING)
        assertEquals("not in the place of the other one", chosen, store.chosen())
        store.put(listOf(Record("b", "4", sessions = listOf(rowing))))
        store.choose(listOf(manual, rowing), Sport.WEIGHTLIFTING)
        store.delete("c//manual", manual, listOf(rowing), Sport.WEIGHTLIFTING)
        assertEquals(2, store.chosen().size)
        store.delete("a", listOf(gym))
        assertEquals(1, store.chosen().size)
    }

    @Test
    fun `progress is kept per path`() {
        assertNull(store.progress("STEPS"))
        val progress = Progress("token", 5, true, null)
        store.save("STEPS", progress.copy(again = true))
        assertEquals(true, store.progress("STEPS")?.again)
        store.save("STEPS", progress.copy(token = null, error = "x"))
        store.save("STEPS", progress)
        assertEquals(progress, store.progress("STEPS"))
    }

    private fun weight(id: String, hour: Int, value: Double = 75.0) = Record("scale", id, listOf(one(Metric.WEIGHT, hour * HOUR, value)))

    /** Sends all that waits and returns it as "type day rows". */
    private fun send(store: Store = this.store): List<String> = store.waiting(1_000_000).also(store::sent).map { "${it.sheet.type} ${it.sheet.day} ${it.sheet.rows.size}" }

    @Test
    fun `changed days wait until they are sent, the newest first`() {
        store.put(listOf(weight("a", 1), weight("b", 30), weight("c", 31), beats("d", 0..9)))
        assertEquals(listOf("weight 1 2", "heart_rate 0 10", "weight 0 1"), send())
        assertEquals(emptyList<String>(), send())
        store.put(listOf(weight("c", 31, 74.0)))
        assertEquals(listOf("weight 1 2"), send())
    }

    @Test
    fun `the same values stored again are not sent again`() {
        store.put(listOf(weight("a", 1), beats("b", 0..9)))
        send()
        store.put(listOf(weight("a", 1), beats("b", 0..9)))
        gone(listOf("a"))
        assertEquals(emptyList<String>(), send())
    }

    @Test
    fun `a day without values is sent empty, and a moved value on both days`() {
        store.put(listOf(weight("a", 1), weight("b", 30)))
        send()
        store.delete(store.measurements(LocalDate.ofEpochDay(0)).single())
        assertEquals(listOf("weight 0 0"), send())
        store.put(listOf(weight("b", 50)))
        assertEquals(listOf("weight 2 1", "weight 1 0"), send())
    }

    @Test
    fun `what changes while it is being sent stays on the list`() {
        store.put(listOf(weight("a", 1)))
        val sending = store.waiting(1_000_000)
        store.put(listOf(weight("a", 1, 74.0)))
        store.sent(sending)
        assertEquals(listOf("weight 0 1"), send())
    }

    @Test
    fun `packages stay small, and together hold everything`() {
        store.put((0..199).map { weight("$it", it * 24) })
        var packages = 0
        val days = mutableSetOf<Long>()
        while (true) {
            val sheets = store.waiting(1000).ifEmpty { break }
            packages++
            days += sheets.map { it.sheet.day }
            store.sent(sheets)
        }
        assertEquals((0L..199L).toSet(), days)
        assertEquals(true, packages in 10..50)
    }

    @Test
    fun `a new mailbox gets everything`() {
        store.put(listOf(weight("a", 1), Record(GADGETBRIDGE, "n", sessions = listOf(Session(SessionType.SLEEP, 0, HOUR, 0)))))
        send()
        store.sendAll()
        assertEquals(setOf("weight 0 1", "sleep 0 1"), send().toSet())
    }

    @Test
    fun `another person's days replace the ones before, and those put aside are not sent`() {
        fun weigh(hour: Int) = store.put(listOf(Record(OPEN_SCALE, "$hour", listOf(one(Metric.WEIGHT, hour * HOUR, 70.0)))))
        val people = listOf(Person(1, "Ada"), Person(2, "Ben"))
        store.setPerson(people[0], people)
        weigh(1)
        weigh(25)
        send()
        store.setPerson(people[1], people)
        weigh(26)
        assertEquals(listOf("weight 1 1", "weight 0 0"), send())
        store.sendAll()
        assertEquals(listOf("weight 1 1", "weight 0 0"), send())
        store.setPerson(people[0], people)
        assertEquals(listOf("weight 1 1", "weight 0 1"), send())
    }

    private companion object {
        /** The tables of the first release, with a weight from openScale under its own number 7. */
        const val VERSION_1 = """
            CREATE TABLE source (id INTEGER PRIMARY KEY, name TEXT NOT NULL UNIQUE);
            CREATE TABLE record (id INTEGER PRIMARY KEY, record_id TEXT NOT NULL, source INTEGER NOT NULL, UNIQUE (record_id, source));
            CREATE TABLE sample (
              type INTEGER NOT NULL, start INTEGER NOT NULL, source INTEGER NOT NULL, end INTEGER NOT NULL,
              offset_s INTEGER NOT NULL, value REAL NOT NULL, record INTEGER NOT NULL,
              PRIMARY KEY (type, start, source)
            ) WITHOUT ROWID;
            CREATE INDEX sample_record ON sample (record);
            CREATE TABLE session (
              record INTEGER PRIMARY KEY, type INTEGER NOT NULL, source INTEGER NOT NULL, start INTEGER NOT NULL,
              end INTEGER NOT NULL, offset_s INTEGER NOT NULL, title TEXT NOT NULL, stages TEXT NOT NULL
            );
            CREATE INDEX session_time ON session (type, end);
            CREATE TABLE progress (
              path TEXT PRIMARY KEY, token TEXT, read_at INTEGER NOT NULL, history INTEGER NOT NULL, error TEXT
            ) WITHOUT ROWID;
            INSERT INTO source VALUES (1, 'com.health.openscale'), (2, 'other');
            INSERT INTO record VALUES (1, '7', 1), (2, 'uuid', 2);
            INSERT INTO sample VALUES (5, 3600000, 1, 3600000, 0, 75.0, 1), (5, 7200000, 2, 7200000, 0, 80.0, 2);
            INSERT INTO progress VALUES ('WEIGHT', 'token', 5, 1, NULL)
        """
    }

    @Test
    fun `an import can be taken back, also on the server`() {
        store.put(listOf(beats("a", 0..9, ZEPP), beats("b", 0..4)))
        store.sent(store.waiting(1_000_000))
        assertEquals(true, store.has(ZEPP))
        store.remove(ZEPP)
        assertEquals(false, store.has(ZEPP))
        assertEquals(listOf(GADGETBRIDGE), store.delivered(Metric.HEART_RATE).map { it.source })
        assertEquals(listOf(ZEPP to 0), store.waiting(1_000_000).map { it.sheet.source to it.sheet.rows.size })
        store.put(listOf(beats("a", 0..9, ZEPP)))
        assertEquals("the same file again", 15, count(Metric.HEART_RATE))
    }

    /** All that [store] would send. */
    private fun sheets(store: Store = this.store) = store.apply { sendAll() }.waiting(10_000_000).map { it.sheet }.filter { it.rows.isNotEmpty() }.toSet()

    @Test
    fun `a new phone gets everything back, and the same file again changes nothing`() {
        val night = Session(SessionType.SLEEP, 23 * HOUR, 30 * HOUR, 3600, stages = listOf(Stage(StageKind.DEEP, 23 * HOUR, 24 * HOUR)))
        store.put(listOf(
            beats("a", 0..9), Record(OPEN_SCALE, "s", listOf(one(Metric.WEIGHT, HOUR, 75.5), one(Metric.BODY_FAT, HOUR, 18.0))), Record(GADGETBRIDGE, "n", sessions = listOf(night)),
            Record("cuff", "p", listOf(one(Metric.SYSTOLIC, HOUR, 120.0), one(Metric.DIASTOLIC, HOUR, 80.0))),
            Record(GADGETBRIDGE, "t", listOf(Sample(Metric.STEPS, 0, HOUR, 0, 100.0), Sample(Metric.STEPS, 0, 2 * HOUR, 0, 50.0).copy(start = HOUR))),
            Record(GADGETBRIDGE, "w", sessions = listOf(Session(SessionType.ACTIVITY, 5 * HOUR, 6 * HOUR, 0, "Row"))),
        ))
        store.type(LocalDate.ofEpochDay(1), 36 * HOUR, 0, mapOf(Metric.WAIST to 84.0, Metric.ALCOHOL to 0.0))
        store.choose(store.sessions(SessionType.ACTIVITY, 0).map { it.second }, Sport.ROWING)
        val all = sheets()
        val phone = Store(ApplicationProvider.getApplicationContext(), null)
        assertEquals(all.sumOf { it.rows.size }, phone.restore(all.toList()))
        assertEquals(all, sheets(phone))
        assertEquals(0, phone.restore(all.toList()))
        assertEquals(all, sheets(phone))
        assertEquals("what was typed can be changed", 85.0, phone.apply { type(LocalDate.ofEpochDay(1), 40 * HOUR, 0, mapOf(Metric.WAIST to 85.0)) }.days(Metric.WAIST, 0).single().value, 0.0)
        assertEquals(mapOf((5 * HOUR to 6 * HOUR) to Sport.ROWING), phone.chosen())
        // Deleted here, it does not come back with the same file.
        phone.delete(phone.measurements(LocalDate.ofEpochDay(0)).first { it.source == OPEN_SCALE })
        phone.delete(phone.bloodPressure(0).single())
        assertEquals(0, phone.restore(all.toList()))
        assertEquals(emptyList<BloodPressure>(), phone.bloodPressure(0))
        phone.close()
    }

    @Test
    fun `what was deleted after a restore stays away when its source delivers it`() {
        val row = Session(SessionType.ACTIVITY, 5 * HOUR, 6 * HOUR, 0, "Row")
        val all = listOf(
            Record(OPEN_SCALE, "s", listOf(one(Metric.WEIGHT, HOUR, 75.5), one(Metric.BODY_FAT, HOUR, 18.0))),
            Record(GADGETBRIDGE, "n", sessions = listOf(Session(SessionType.SLEEP, 1 * HOUR, 4 * HOUR, 0))),
            Record(GADGETBRIDGE, "w", listOf(Sample(Metric.SPORT, row.start, row.end, 0, Sport.ROWING.id.toDouble())), listOf(row)),
        )
        store.put(all)
        val file = sheets().toList()
        val phone = Store(ApplicationProvider.getApplicationContext(), null)
        phone.restore(file)
        phone.delete(phone.measurements(LocalDate.ofEpochDay(0)).single())
        phone.delete(GADGETBRIDGE, phone.sessions(SessionType.SLEEP, 0).map { it.second })
        phone.delete(GADGETBRIDGE, listOf(row))
        assertEquals("also the kind of activity", emptySet<Sheet>(), sheets(phone))
        phone.put(all)
        phone.put(all)
        assertEquals(emptySet<Sheet>(), sheets(phone))
        phone.close()
    }

    @Test
    fun `the server learns that a day of the file is empty here`() {
        fun steps(id: String, from: Long, to: Long) = listOf(Record(GADGETBRIDGE, id, listOf(Sample(Metric.STEPS, from, to, 0, 100.0))))
        store.put(steps("a", 24 * HOUR, 24 * HOUR + 5 * MINUTE))
        val phone = Store(ApplicationProvider.getApplicationContext(), null)
        phone.put(steps("b", 24 * HOUR - 10 * MINUTE, 24 * HOUR + 10 * MINUTE))
        assertEquals("the same time", 0, phone.restore(sheets().toList()))
        phone.sendAll()
        assertEquals(mapOf(0L to 1, 1L to 0), phone.waiting(10_000).associate { it.sheet.day to it.sheet.rows.size })
        phone.close()
    }

    @Test
    fun `what is here and in the file counts once, whichever comes first`() {
        fun steps(id: String, vararg hours: Pair<Int, Int>) = Record(GADGETBRIDGE, id, hours.map { (from, to) -> Sample(Metric.STEPS, from * HOUR, to * HOUR, 0, 100.0) })
        fun night(id: String, from: Int, to: Int) = Record(GADGETBRIDGE, id, sessions = listOf(Session(SessionType.SLEEP, from * HOUR, to * HOUR, 0)))
        store.put(listOf(beats("a", 0..9), steps("s1", 8 to 9, 9 to 10), night("n1", 1, 7)))
        val file = sheets().toList()
        for (first in listOf(true, false)) {
            val phone = Store(ApplicationProvider.getApplicationContext(), null)
            // The same hour in two records, the night a bit longer, and new values.
            val here = listOf(beats("x", 5..14), Record(GADGETBRIDGE, "y", listOf(Sample(Metric.STEPS, 9 * HOUR, 9 * HOUR + 30 * MINUTE, 0, 60.0), Sample(Metric.STEPS, 9 * HOUR + 30 * MINUTE, 10 * HOUR, 0, 50.0), Sample(Metric.STEPS, 12 * HOUR, 13 * HOUR, 0, 10.0))), night("z", 1, 8))
            if (first) phone.put(here)
            phone.restore(file)
            if (!first) phone.put(here)
            assertEquals(15, phone.heartRate(0, HOUR, by).size)
            assertEquals(listOf(100.0, 60.0, 50.0, 10.0), phone.steps(0).map { it.second }.sortedBy { it.start }.map { it.value })
            assertEquals(listOf(1 * HOUR to 8 * HOUR), phone.sessions(SessionType.SLEEP, 0).map { it.second.start to it.second.end })
            phone.restore(file)
            assertEquals(220.0, phone.steps(0).sumOf { it.second.value }, 0.0)
            phone.close()
        }
    }

    @Test
    fun `a part does not take the place of the whole, whichever comes first`() {
        fun steps(id: String, vararg parts: Triple<Double, Double, Double>) = Record(GADGETBRIDGE, id, parts.map { (from, to, value) -> Sample(Metric.STEPS, (from * HOUR).toLong(), (to * HOUR).toLong(), 0, value) })
        fun night(id: String, from: Int, to: Int) = Record(GADGETBRIDGE, id, sessions = listOf(Session(SessionType.SLEEP, from * HOUR, to * HOUR, 0)))
        store.put(listOf(steps("s", Triple(8.0, 10.0, 200.0)), night("n", 1, 7)))
        val file = sheets().toList()
        for (part in listOf(8.0 to 9.0, 8.5 to 9.0)) for (first in listOf(true, false)) {
            val phone = Store(ApplicationProvider.getApplicationContext(), null)
            fun count() = StepSums().also { sums -> phone.steps(0).sortedBy { it.second.start }.forEach { (source, it) -> sums.add(source, it) } }.days.single().value
            val here = listOf(steps("x", Triple(part.first, part.second, 50.0)), night("y", 5, 8))
            if (first) phone.put(here)
            phone.restore(file)
            if (!first) phone.put(here)
            assertEquals("$part $first", 200.0, count(), 0.0)
            assertEquals(listOf(1 * HOUR to 7 * HOUR, 5 * HOUR to 8 * HOUR), phone.sessions(SessionType.SLEEP, 0).map { it.second.start to it.second.end }.sortedBy { it.first })
            // The rest arrives.
            phone.put(listOf(steps("x", Triple(8.0, 9.0, 90.0)), steps("z", Triple(9.0, 10.0, 120.0)), night("y", 1, 8)))
            assertEquals(210.0, phone.steps(0).sumOf { it.second.value }, 0.0)
            assertEquals(listOf(1 * HOUR to 8 * HOUR), phone.sessions(SessionType.SLEEP, 0).map { it.second.start to it.second.end })
            phone.close()
        }
    }

    @Test
    fun `a record that moves does not count where it was`() {
        fun steps(id: String, from: Long, to: Long) = Record(GADGETBRIDGE, id, listOf(Sample(Metric.STEPS, from * MINUTE, to * MINUTE, 0, (to - from).toDouble())))
        store.put(listOf(steps("whole", 0, 120)))
        val phone = Store(ApplicationProvider.getApplicationContext(), null)
        phone.restore(sheets().toList())
        phone.put(listOf(steps("y", 60, 90)))
        phone.put(listOf(steps("x", 0, 60), steps("y", 90, 120)))
        assertEquals("60 to 90 is only in the whole", 120.0, StepSums().also { sums -> phone.steps(0).sortedBy { it.second.start }.forEach { (source, it) -> sums.add(source, it) } }.days.single().value, 0.0)
        phone.close()
    }

    @Test
    fun `the file says whose openScale's measurements are`() {
        val people = listOf(Person(1, "Ada B"), Person(2, "Ben"))
        fun shown(store: Store) = store.days(Metric.WEIGHT, 0).map { it.value }
        store.put(listOf(Record(OPEN_SCALE, "s", listOf(one(Metric.WEIGHT, HOUR, 60.0).copy(offset = 7200)))))
        assertEquals("the time zone it had stays", mapOf(HOUR to 7200), store.scaleOffsets())
        val file = sheets().toList()
        val phone = Store(ApplicationProvider.getApplicationContext(), null)
        phone.setPerson(people[1], people)
        phone.restore(file, people[0])
        assertEquals("somebody else is chosen here", people[1] to emptyList<Double>(), phone.person() to shown(phone))
        phone.setPerson(people[0], people)
        assertEquals(listOf(60.0), shown(phone))
        phone.close()
        val empty = Store(ApplicationProvider.getApplicationContext(), null)
        empty.restore(file, people[0])
        assertEquals(people[0] to listOf(60.0), empty.person() to shown(empty))
        empty.close()
    }

    @Test
    fun `the journal knows no from not answered`() {
        fun answer(day: Long, vararg values: Pair<Metric, Double?>) = store.type(LocalDate.ofEpochDay(day), day * 24 * HOUR + 12 * HOUR, 0, mapOf(*values))
        answer(1, Metric.ALCOHOL to 0.0, Metric.STRESS to 2.0)
        answer(2, Metric.ALCOHOL to .5, Metric.FEELING to 7.0, Metric.UNUSUAL_NIGHT to 1.0, Metric.WEIGHT to 75.0)
        answer(1, Metric.STRESS to null)
        val days = (0L..2).map(LocalDate::ofEpochDay)
        assertEquals(mapOf(Metric.ALCOHOL to mapOf(days[1] to 0.0, days[2] to .5), Metric.FEELING to mapOf(days[2] to 7.0), Metric.UNUSUAL_NIGHT to mapOf(days[2] to 1.0)), store.answers())
        assertEquals("goes into the copy", listOf("alcohol", "feeling", "unusual_night"), store.waiting(10_000).map { it.sheet.type }.filter { it != "weight" && it != "stress" }.distinct().sorted())
    }

    @Test
    fun `from when to when a source has values`() {
        val zepp = { source: String -> source == ZEPP }
        assertNull(store.span(zepp))
        val run = Session(SessionType.ACTIVITY, 3 * HOUR, 5 * HOUR, 0, "Run")
        store.put(listOf(
            beats("a", 60..70, ZEPP),
            Record(ZEPP, "b", listOf(Sample(Metric.DISTANCE, 3 * HOUR, 5 * HOUR, 0, 9.0)), listOf(run)),
            Record(ZEPP, "c", listOf(one(Metric.WEIGHT, 2 * HOUR, 70.0))),
            beats("d", 0..999),
        ))
        assertEquals(HOUR to 5 * HOUR, store.span(zepp))
        assertEquals(0L to 999 * MINUTE, store.span { it != ZEPP })
        assertEquals(listOf("Heart rate" to HOUR, "Weight" to 2 * HOUR, "Activities" to 3 * HOUR), store.since(zepp))
        assertEquals(setOf(GADGETBRIDGE, ZEPP), store.sources(Metric.HEART_RATE).toSet())
        assertEquals(listOf(ZEPP), store.sources(SessionType.ACTIVITY))
    }

    @Test
    fun `an import goes with all of its devices, and counts after everything else`() {
        fun steps(source: String, value: Double) = Record(source, "STEPS $source 0", listOf(Sample(Metric.STEPS, 0, HOUR, 0, value)), version = 1)
        store.put(listOf(steps("$APPLE/A Phone", 1.0), steps("$APPLE/A Watch", 2.0), steps("a.app", 3.0)))
        assertEquals(true, store.has(APPLE))
        assertEquals(listOf("a.app", "$APPLE/A Watch", "$APPLE/A Phone"), store.sources(Metric.STEPS).sortedWith(store.order(0).of(Metric.STEPS)))
        store.put(listOf(steps("$APPLE/A Watch", 9.0).copy(version = 0)))
        assertEquals("an older export replaces nothing", 2.0, store.steps(0).single { it.first == "$APPLE/A Watch" }.second.value, 0.0)
        store.remove(APPLE)
        assertEquals(false, store.has(APPLE))
        assertEquals(listOf("a.app"), store.sources(Metric.STEPS))
    }

    @Test
    fun `what the person chose stays with the other recording when an import goes`() {
        fun activity(source: String, start: Long, minutes: Int) = Record(source, "$start", sessions = listOf(Session(SessionType.ACTIVITY, start, start + minutes * MINUTE, 0, "Other")))
        val own = activity("$APPLE/A Watch", 5 * HOUR, 90)
        store.put(listOf(own, activity("a.app", 5 * HOUR + MINUTE, 89), activity("b.app", 5 * HOUR, 20), activity("$APPLE/A Watch", 9 * HOUR, 30)))
        store.choose(own.sessions, Sport.POWERLIFTING)
        store.choose(listOf(Session(SessionType.ACTIVITY, 9 * HOUR, 9 * HOUR + 30 * MINUTE, 0, "Other")), Sport.YOGA)
        store.remove(APPLE)
        assertEquals(
            mapOf((5 * HOUR + MINUTE to 6 * HOUR + 30 * MINUTE) to Sport.POWERLIFTING, (9 * HOUR to 9 * HOUR + 30 * MINUTE) to Sport.YOGA), store.chosen(),
        )
    }

    @Test
    fun `packed days say the same as single values, whatever changes afterwards`() {
        val today = LocalDate.now()
        val midnight = today.toEpochDay() * 24 * HOUR
        val sources = listOf("a", "a/Watch", "b//manual")
        val metrics = listOf(Metric.HEART_RATE, Metric.STEPS, Metric.HRV, Metric.SKIN_TEMPERATURE)
        for (seed in 1..6) Store(ApplicationProvider.getApplicationContext(), null).use { packed ->
            Store(ApplicationProvider.getApplicationContext(), null).use { plain ->
                val random = Random(seed)
                fun both(change: Store.() -> Unit) { packed.change(); plain.change() }
                repeat(12) { round ->
                    // Trips, clocks that were changed, a day with hardly anything, steps over midnight and into each other.
                    val records = List(25) {
                        val metric = metrics.random(random)
                        val offset = listOf(3600, 7200, -43_200, 50_400, 20_700, -64_800, 64_800).random(random)
                        val start = midnight - random.nextLong(50 * 24 * 60) * MINUTE + random.nextLong(3) * 1000
                        val every = listOf(1, 5, 15).random(random) * MINUTE
                        Record(sources.random(random), "${random.nextInt(150)}", List(if (metric == Metric.STEPS) 4 else random.nextInt(0, 120)) {
                            val from = start + it * every
                            Sample(metric, from, if (metric == Metric.STEPS) from + random.nextLong(40 * 60) * MINUTE else from, offset, if (random.nextBoolean()) random.nextInt(40, 180).toDouble() else random.nextDouble(200.0))
                        }.distinctBy { it.start })
                    }
                    both { put(records) }
                    val ids = List(5) { "${random.nextInt(150)}" }
                    if (round % 3 == 1) both { gone(ids); corrected(ids) }
                    if (round == 7) both { remove("b") }
                    // Also while the clock of the phone is ahead or behind.
                    if (round % 4 != 3) packed.pack(today.plusDays(random.nextLong(-3, 2)))
                    val sleep = (0L..50).flatMap { ago -> listOf("a" to Session(SessionType.SLEEP, midnight - ago * 24 * HOUR - HOUR, midnight - ago * 24 * HOUR + 7 * HOUR, 3600, stages = listOf(Stage(StageKind.AWAKE, midnight - ago * 24 * HOUR + HOUR, midnight - ago * 24 * HOUR + 2 * HOUR)))) }
                    val nights = Night.of(sleep)
                    for (since in listOf(0, midnight - 20 * 24 * HOUR - 3 * HOUR - 1, midnight - HOUR)) {
                        val to = since + random.nextLong(60 * 24) * HOUR
                        val some = nights.filterKeys { it >= LocalDate.ofEpochDay(since / (24 * HOUR)) }.values
                        fun Store.all() = listOf(
                            averageHeartRates(since, today).sortedBy { "$it" }, heartRates(since, to).toSortedMap(), steps(since).sortedBy { "$it" }, days(Metric.STEPS, since).sortedBy { "$it" }, begins(since),
                            heartRateByTime(since, 20).sortedBy { "$it" }, order(since).lists, asleep(Metric.HRV, some, since, nights.values).sortedBy { "$it" }, asleep(Metric.SKIN_TEMPERATURE, some, all = nights.values).sortedBy { "$it" },
                            metrics.map { delivered(it).map { it.toString() }.sorted() }, span { it != "a" }, since { true },
                        )
                        plain.all().zip(packed.all()).forEachIndexed { i, (expected, actual) -> assertEquals("$seed, $round, $since, $i", expected, actual) }
                    }
                }
            }
        }
    }

    @Test
    fun `only a change counts as one`() {
        val weight = Record(OPEN_SCALE, "w", listOf(one(Metric.WEIGHT, HOUR, 75.0), one(Metric.BODY_FAT, HOUR, 20.0)))
        fun changes(work: Store.() -> Unit): Boolean = store.version.let { before -> store.work(); store.version != before }
        assertEquals(true, changes { put(listOf(weight)) })
        assertEquals("the same list again", false, changes { put(listOf(weight)); put(emptyList()); gone(emptyList()); corrected(emptyList()) })
        assertEquals(false, changes { sendAll(); sent(waiting(1000)); pack(LocalDate.now()); save("x", Progress(null, 0, false, null)) })
        assertEquals(true, changes { put(listOf(weight.copy(samples = weight.samples.take(1)))) })
        assertEquals(listOf(0), listOf(count(Metric.BODY_FAT)))
        assertEquals(true, changes { setPerson(Person(1, "Ada"), emptyList()) })
        assertEquals(false, changes { setPerson(Person(1, "Ada"), listOf(Person(1, "Ada"))) })
        assertEquals("a whole import, once others see it", true, changes { together { put(listOf(weight)) } })
    }

    @Test
    fun `many changes together count once, and none if they fail`() {
        val before = store.version
        store.together { store.put(listOf(beats("a", 0..3))); store.put(listOf(beats("b", 5..8))) }
        assertEquals(before + 1, store.version)
        assertThrows(IllegalStateException::class.java) { store.together { store.put(listOf(beats("c", 10..12))); error("stop") } }
        assertEquals(before + 1, store.version)
    }

    @Test
    fun `of two records at the same time the same one counts each time`() {
        val both = listOf(Record("x", "a", listOf(one(Metric.WEIGHT, HOUR, 60.0))), Record("x", "b", listOf(one(Metric.WEIGHT, HOUR, 90.0))))
        repeat(3) {
            store.put(both)
            assertEquals(listOf(90.0), store.days(Metric.WEIGHT, 0).map { it.value })
        }
    }

    @Test
    fun `what is deleted does not stay in the packed days`() {
        fun packed() = store.readableDatabase.rawQuery("SELECT count(*) FROM packed", null).use { it.moveToFirst(); it.getInt(0) }
        store.put(listOf(beats("a", 0..9)))
        store.pack(LocalDate.now())
        assertEquals(1, packed())
        store.remove("x")
        assertEquals(1, packed())
        store.remove(beats("a", 0..9).source)
        assertEquals(0, packed())
    }

    @Test
    fun `also the first days of all are packed`() {
        store.put(listOf(Record("x", "a", listOf(Sample(Metric.HEART_RATE, 0, 0, -3600, 60.0), Sample(Metric.HEART_RATE, -50 * HOUR, -50 * HOUR, -64_800, 70.0), Sample(Metric.HEART_RATE, 36 * HOUR + 1, 36 * HOUR + 1, -46_800, 80.0)))))
        fun all() = store.delivered(Metric.HEART_RATE) to store.heartRates(-100 * HOUR, 100 * HOUR)
        val before = all()
        assertEquals(3, before.first.single().count)
        store.pack(LocalDate.now())
        assertEquals(before, all())
        store.put(listOf(Record("x", "b", listOf(Sample(Metric.HEART_RATE, -65 * HOUR, -65 * HOUR, -64_800, 90.0)))))
        assertEquals(4, all().second.getValue("x").size)
    }

    @Test
    fun `what is still to come is known`() {
        store.put(listOf(beats("a", 0..9)))
        assertEquals(listOf(true, false), listOf(8, 9).map { store.ahead(it * MINUTE) })
    }

    @Test
    fun `nights keep their order, or averages would round differently`() {
        fun night(source: String, day: Long) = source to Session(SessionType.SLEEP, day * 24 * HOUR, day * 24 * HOUR + 8 * HOUR, 0)
        val nights = Night.of(listOf(night("b", 103), night("b", 104), night("a", 101), night("a", 102))).values
        store.put((101L..104).flatMap { day -> listOf("b", "a").map { source -> Record(source, "$day", List(5) { one(Metric.RESPIRATORY_RATE, day * 24 * HOUR + it * HOUR, 14.0 + it) }) } })
        val before = store.asleep(Metric.RESPIRATORY_RATE, nights)
        assertEquals((101L..104).flatMap { day -> listOf(day to "b", day to "a") }, before.map { it.day.toEpochDay() to it.source })
        store.pack(LocalDate.now())
        assertEquals(before, store.asleep(Metric.RESPIRATORY_RATE, nights))
    }
}
