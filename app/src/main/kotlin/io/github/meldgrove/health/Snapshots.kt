package io.github.meldgrove.health

import io.github.meldgrove.health.core.Answers
import io.github.meldgrove.health.core.BloodPressure
import io.github.meldgrove.health.core.DayValue
import io.github.meldgrove.health.core.Effort
import io.github.meldgrove.health.core.EffortTimes
import io.github.meldgrove.health.core.Finding
import io.github.meldgrove.health.core.Group
import io.github.meldgrove.health.core.HOUR
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Metric
import io.github.meldgrove.health.core.Night
import io.github.meldgrove.health.core.Order
import io.github.meldgrove.health.core.Profile
import io.github.meldgrove.health.core.Recovery
import io.github.meldgrove.health.core.Sample
import io.github.meldgrove.health.core.Session
import io.github.meldgrove.health.core.SessionType
import io.github.meldgrove.health.core.Shape
import io.github.meldgrove.health.core.SleepParts
import io.github.meldgrove.health.core.Sport
import io.github.meldgrove.health.core.StepTimes
import io.github.meldgrove.health.core.Usual
import io.github.meldgrove.health.core.Zones
import io.github.meldgrove.health.core.againstUsual
import io.github.meldgrove.health.core.heartRateSource
import io.github.meldgrove.health.core.nightValues
import io.github.meldgrove.health.core.ownHeartRateSource
import io.github.meldgrove.health.core.pickSource
import io.github.meldgrove.health.core.timeActive
import io.github.meldgrove.health.core.timePerDay
import java.time.LocalDate
import java.time.ZoneId

/**
 * All that a [Snapshot] is worked out from, next to what is stored. As long as both are the same, the screens are right, except for what depends on the time of day.
 * [first]: the sources that the person has put first, by type, the last choice first. [everything]: also values older than those of two years.
 */
data class Basis(val today: LocalDate, val zone: ZoneId, val zones: Zones, val profile: Profile, val first: Map<String, List<String>>, val everything: Boolean) {
    /** When a day began. */
    fun daysAgo(days: Long): Long = today.minusDays(days).atStartOfDay(zone).toInstant().toEpochMilli()
}

/** Works out from the [store] what the screens show. */
class Snapshots(private val store: Store) {
    /** Which source counts, for every type. */
    fun order(basis: Basis): Order = store.order(basis.daysAgo(Order.DAYS - 1)).preferring(basis.first)

    /** [quick]: enough for Today, because every heart rate reading takes a moment: older days have no average heart rate and no effort. */
    fun of(basis: Basis, answers: Answers, now: Long = System.currentTimeMillis(), quick: Boolean = false): Snapshot = store.atOnce {
        val today = basis.today
        fun daysAgo(days: Long) = basis.daysAgo(days)
        val older = !basis.everything && store.since { true }.firstOrNull()?.let { (_, first) -> first < daysAgo(ALL) } == true
        val since = if (older) daysAgo(ALL) else 0
        val order = order(basis)
        val allNights = Night.of(store.sessions(SessionType.SLEEP, 0), order.of(SessionType.SLEEP))
        val nights = if (older) allNights.filterKeys { it >= today.minusDays(ALL) } else allNights
        val workouts = store.workouts(0)
        val asleep = nightValues(nights)
        val measured = Measure.entries.filter { it.group != Group.SCORES && !it.fromTape }.associateWith { measure ->
            if (measure == Measure.ACTIVITIES) timeActive(workouts.map { it.first() }) else asleep[measure] ?: pickSource(
                when (measure) {
                    Measure.MINDFULNESS -> timePerDay(store.sessions(SessionType.MINDFULNESS, since))
                    Measure.HEART_RATE -> store.averageHeartRates(if (quick) daysAgo(RECENT) else since, today)
                    Measure.HRV, Measure.HRV_SDNN, Measure.BREATHING, Measure.OXYGEN -> store.asleep(measure.metric!!, nights.values, since, allNights.values)
                    Measure.SKIN -> againstUsual(store.asleep(Metric.SKIN_TEMPERATURE, nights.values, all = allNights.values))
                    // Two numbers are no value of a day: see [Snapshot.bloodPressure].
                    Measure.BLOOD_PRESSURE -> emptyList()
                    else -> store.days(measure.metric!!, since)
                },
                measure.metric?.let(order::of) ?: order.of(SessionType.MINDFULNESS),
            )
        }
        val sleep = SleepParts.of(nights, SleepParts.need(basis.profile))
        val resting = measured.getValue(Measure.RESTING).mapValues { it.value.value }
        val effort = EffortTimes(today, order.of(Metric.HEART_RATE), { Effort.on(it, resting, basis.zones.highest) }) { use -> store.eachHeartRateDay(daysAgo(if (quick) EFFORT else Finding.DAYS + 1), use) }
        val shape = Shape(basis.profile, measured)
        val days = measured + Measure.entries.filter { it.fromTape }.associateWith(shape::days) + mapOf(
            Measure.RECOVERY to Recovery.of(measured.getValue(Measure.HRV), measured.getValue(Measure.RESTING)),
            Measure.SLEEP_SCORE to sleep.mapValues { (day, parts) -> DayValue(day, nights.getValue(day).source, parts.score) },
            Measure.EFFORT to effort.days,
        )
        val bloodPressure = BloodPressure.pick(store.bloodPressure(since), order.of(Metric.SYSTOLIC))
        val arrived = Measure.entries.filterTo(mutableSetOf()) { days.getValue(it).isNotEmpty() || it.metric?.let(store::has) == true }
        // Also if all of it is older than what is read.
        if (store.sources(Metric.SYSTOLIC).isNotEmpty()) arrived += Measure.BLOOD_PRESSURE
        if (store.sources(SessionType.MINDFULNESS).isNotEmpty()) arrived += Measure.MINDFULNESS
        // From 22:00 the evening before, or earlier for an early night.
        val evening = daysAgo(0) - 2 * HOUR
        val from = minOf(evening, nights[today]?.start ?: evening)
        Snapshot(
            today, today.minusDays(ALL).takeIf { older }, nights, days, arrived, bloodPressure, steps(days.getValue(Measure.STEPS), basis, now), sleep, effort,
            // The heart rate of older ones is read when somebody looks at them. Today shows the newest one.
            activities(workouts.take(ACTIVITIES).filterIndexed { i, it -> i == 0 || it.first().second.start >= daysAgo(ALL) }), workouts,
            // One source per day, so an app that has stopped does not hide today's values of another.
            from, order.of(Metric.HEART_RATE).let { by -> store.heartRate(from, daysAgo(0), by) + store.heartRate(daysAgo(0), now, by) }, order, answers, shape,
        )
    }

    /** Some of [Snapshot.workouts] with their heart rate and what the person said they were. */
    fun activities(workouts: List<List<Pair<String, Session>>>): List<Activity> = store.chosen().let { chosen ->
        workouts.map { all -> activity(all, all.firstNotNullOfOrNull { chosen[it.second.start to it.second.end] }) }
    }

    /** The first recording gets the best heart rate, the others only their own. */
    private fun activity(recordings: List<Pair<String, Session>>, chosen: Sport?): Activity {
        fun activity(source: String, session: Session, others: List<Activity>, pick: (Map<String, List<Sample>>) -> String?): Activity {
            val readings = store.heartRates(session.start, session.end)
            val best = pick(readings)
            return Activity(source, session, readings[best].orEmpty(), best, chosen, others)
        }
        val others = recordings.drop(1).map { (source, session) -> activity(source, session, emptyList()) { ownHeartRateSource(it, source, store.recorders(session.start, session.end)) } }
        val (source, session) = recordings.first()
        return activity(source, session, others) { heartRateSource(it, source) }
    }

    private fun steps(days: Map<LocalDate, DayValue>, basis: Basis, now: Long): StepTimes? {
        val source = days[basis.today]?.source ?: return null
        val midnight = basis.daysAgo(0)
        // One day more: what began on it can reach into the first one that counts.
        val since = basis.daysAgo(Usual.DAYS + 1)
        val from = store.begins(since).filterKeys { (day, by) -> days[day]?.source == by }.mapKeys { it.key.first }
        val until = minOf(store.until(source, midnight) ?: midnight, now)
        return StepTimes.of(store.steps(since), days, basis.today, minuteOfDay(until, basis.zone), from)
    }

    private companion object {
        const val ACTIVITIES = 50

        /** A year and the year before, and what was usual before these, which scores are worked out from. */
        const val ALL = 2 * 364L + 1 + Usual.DAYS

        /** So many days get their average heart rate at first. */
        const val RECENT = 30L

        /** The effort of four weeks on Today, and what was usual before each of their days. All others take a moment: every heart rate reading is read. */
        const val EFFORT = 28 + Usual.DAYS
    }
}
