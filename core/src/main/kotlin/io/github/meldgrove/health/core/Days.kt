package io.github.meldgrove.health.core

import java.time.LocalDate

const val MINUTE = 60_000L
const val HOUR = 60 * MINUTE

/** The value of one source on one day. */
data class DayValue(val day: LocalDate, val source: String, val value: Double)

fun median(values: List<Double>): Double? =
    if (values.isEmpty()) null else values.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }

/** The day of a time, on the clock of that place and moment. */
fun dayOf(time: Long, offset: Int): LocalDate = LocalDate.ofEpochDay(Math.floorDiv(time / 1000 + offset, 86_400L))

/** One source per day; see [Order]. */
fun pickSource(values: List<DayValue>, by: Comparator<String> = compareBy(::rank)): Map<LocalDate, DayValue> =
    values.groupBy { it.day }.mapValues { (_, sameDay) -> sameDay.fromBest(by) { it.source }.first() }

/** The time of all sessions that begin on a day, per source. */
fun timePerDay(sessions: List<Pair<String, Session>>): List<DayValue> = sessions
    .groupBy { (source, it) -> dayOf(it.start, it.offset) to source }
    .map { (key, own) -> DayValue(key.first, key.second, own.sumOf { (_, it) -> it.end - it.start }.toDouble()) }

/**
 * How far each day is from what was usual before it: the median of the
 * [Usual.DAYS] days before. Days with fewer than [Usual.ENOUGH] values before
 * them are left out. Per source, because two devices never measure the same skin.
 */
fun againstUsual(values: List<DayValue>): List<DayValue> = values.groupBy { it.source }.values.flatMap { own ->
    val days = own.associate { it.day to it.value }
    own.mapNotNull {
        val before = (1..Usual.DAYS).mapNotNull { ago -> days[it.day.minusDays(ago)] }.sorted()
        if (before.size < Usual.ENOUGH) null else it.copy(value = it.value - (before[(before.size - 1) / 2] + before[before.size / 2]) / 2)
    }
}

/** One reading in mmHg. Upper and lower belong together and are never shown alone. */
data class BloodPressure(val source: String, val time: Long, val offset: Int, val upper: Double, val lower: Double) {
    val day: LocalDate get() = dayOf(time, offset)

    companion object {
        fun text(upper: Double, lower: Double) = "${number(upper)}/${number(lower)} mmHg"

        /** All readings of one source per day; see [Order]. */
        fun pick(readings: List<BloodPressure>, by: Comparator<String> = compareBy(::rank)): List<BloodPressure> =
            readings.groupBy { it.day }.values.flatMap { sameDay -> sameDay.fromBest(by) { it.source } }

        fun average(readings: List<BloodPressure>, part: (BloodPressure) -> Double): Map<LocalDate, Double> =
            readings.groupBy { it.day }.mapValues { (_, sameDay) -> sameDay.map(part).average() }
    }
}

/**
 * One night: the sleep sessions of a source with less than [GAP] between them,
 * because some devices end a session when somebody gets up for a while.
 */
data class Night(val source: String, val start: Long, val end: Long, val offset: Int, val stages: List<Stage>, val sessions: List<Session>) {
    /** The day it ends. */
    val day: LocalDate get() = dayOf(end, offset)

    /** Whether the source tells how deep the sleep was. */
    val staged: Boolean get() = stages.any { it.kind != StageKind.ASLEEP && it.kind != StageKind.AWAKE }

    /** Without time awake; the time between two sessions is no sleep either. */
    val asleep: Long get() = sessions.sumOf { it.end - it.start } - total(StageKind.AWAKE)

    /** Some sources let a night begin before sleep and end after it. */
    val fellAsleep: Long get() = stages.firstOrNull { it.kind != StageKind.AWAKE }?.start ?: start
    val wokeUp: Long get() = stages.lastOrNull { it.kind != StageKind.AWAKE }?.end ?: end

    fun total(kind: StageKind): Long = stages.filter { it.kind == kind }.sumOf { it.length }

    companion object {
        const val GAP = 90 * MINUTE

        /**
         * The longest night per day: a nap in the afternoon is not the night. One without a
         * minute of sleep is none, such as when a device only saw somebody awake in bed.
         */
        fun of(sessions: List<Pair<String, Session>>, by: Comparator<String> = compareBy(::rank)): Map<LocalDate, Night> = sessions
            .groupBy({ it.first }, { it.second })
            .flatMap { (source, own) -> join(source, own.sortedBy { it.start }) }
            .filter { it.asleep >= MINUTE }
            .groupBy { it.day }
            .mapValues { (_, nights) -> nights.fromBest(by) { it.source }.maxBy { it.asleep } }

        private fun join(source: String, sessions: List<Session>): List<Night> {
            val groups = mutableListOf<MutableList<Session>>()
            for (session in sessions) {
                val group = groups.lastOrNull()
                if (group != null && session.start - group.maxOf { it.end } < GAP) group += session else groups += mutableListOf(session)
            }
            return groups.map { group ->
                val last = group.maxBy { it.end }
                Night(source, group.first().start, last.end, last.offset, group.flatMap { it.stages }.sortedBy { it.start }, group)
            }
        }
    }
}

/**
 * The values of each night: sleep, its times and its stages. A stage counts only
 * if the source has ever reported it: a device that does not know REM did not
 * measure 0 minutes of it. What it did report always counts.
 */
fun nightValues(nights: Map<LocalDate, Night>): Map<Measure, Map<LocalDate, DayValue>> {
    val known = nights.values.groupBy { it.source }.mapValues { (_, own) -> own.flatMapTo(mutableSetOf()) { night -> night.stages.map { it.kind } } }
    fun of(value: (Night) -> Long?) = nights.entries.mapNotNull { (day, night) -> value(night)?.let { day to DayValue(day, night.source, it.toDouble()) } }.toMap()
    fun Night.clock(time: Long) = time + offset * 1000L - day.toEpochDay() * 24 * HOUR
    fun stage(kind: StageKind) = of { night -> if (night.stages.any { it.kind == kind } || night.staged && kind in known.getValue(night.source)) night.total(kind) else null }
    return mapOf(
        Measure.SLEEP to of { it.asleep },
        Measure.FELL_ASLEEP to of { it.clock(it.fellAsleep) },
        Measure.WOKE_UP to of { it.clock(it.wokeUp) },
        Measure.DEEP to stage(StageKind.DEEP), Measure.REM to stage(StageKind.REM), Measure.LIGHT to stage(StageKind.LIGHT), Measure.AWAKE to stage(StageKind.AWAKE),
    )
}

/** What is usual: the middle 70 percent of the last [DAYS] days. Null with fewer than [ENOUGH] values. */
data class Usual(val low: Double, val high: Double, val min: Double, val max: Double) {
    companion object {
        const val DAYS = 60L
        const val ENOUGH = 7

        /** [today] itself does not count, or it would be compared with itself. [outside]: this share on each side is not usual. */
        fun of(values: Map<LocalDate, Double>, today: LocalDate, outside: Double = .15, enough: Int = ENOUGH): Usual? {
            val sorted = (1..DAYS).mapNotNull { values[today.minusDays(it)] }.sorted()
            if (sorted.size < enough) return null
            fun at(share: Double) = sorted[((sorted.size - 1) * share).toInt()]
            return Usual(at(outside), at(1 - outside), sorted.first(), sorted.last())
        }
    }
}

/** The middle of the last [Usual.DAYS] nights of one source: how long, and from when to when, as in [Measure.FELL_ASLEEP]. */
data class UsualNight(val asleep: Double, val from: Double, val to: Double, val nights: Int) {
    companion object {
        /** Null with fewer than [Usual.ENOUGH] nights. */
        fun of(values: Map<Measure, Map<LocalDate, DayValue>>, today: LocalDate): UsualNight? {
            val asleep = fromOneSource(values[Measure.SLEEP].orEmpty(), (0 until Usual.DAYS).map(today::minusDays))
            fun middle(measure: Measure) = median(asleep.keys.mapNotNull { values[measure].orEmpty()[it]?.value })
            return if (asleep.size < Usual.ENOUGH) null else UsualNight(median(asleep.values.toList())!!, middle(Measure.FELL_ASLEEP) ?: return null, middle(Measure.WOKE_UP) ?: return null, asleep.size)
        }
    }
}

enum class Period(val title: String, val days: Int, val step: Int, val before: String) {
    MONTH("4 weeks", 28, 1, "4 weeks before"),
    QUARTER("3 months", 91, 1, "3 months before"),
    YEAR("Year", 364, 7, "year before"),
}

/** The values of a period from old to new, a year as weekly averages. Null where there is no value. */
data class Trend(val points: List<Point>, val average: Double?, val change: Double?) {
    /** [usual]: what was usual on that day, not what is usual now. */
    data class Point(val from: LocalDate, val to: LocalDate, val value: Double?, val usual: Usual?)

    /** The stretches of points without a value. */
    val gaps: List<IntRange> get() = points.indices.filter { points[it].value == null }.fold(emptyList()) { all, i ->
        if (all.lastOrNull()?.last == i - 1) all.dropLast(1).plusElement(all.last().first..i) else all.plusElement(i..i)
    }

    companion object {
        /**
         * With [running], a sum that still grows, such as steps, today is shown but not averaged.
         * Compared only when the period before has [enough] values to say something.
         */
        fun of(values: Map<LocalDate, Double>, period: Period, today: LocalDate, running: Boolean = false, enough: Int = period.days / 4): Trend {
            val whole = if (running) values - today else values
            val points = (period.days / period.step - 1 downTo 0).map { i ->
                val to = today.minusDays(i.toLong() * period.step)
                val from = to.minusDays(period.step - 1L)
                Point(from, to, average(if (from == to) values else whole, from, to), Usual.of(values, to))
            }
            val start = points.first().from
            val now = average(whole, start, today)
            val old = start.minusDays(period.days.toLong())
            val before = values.keys.count { it >= old && it < start }.takeIf { it >= enough }?.let { average(values, old, start.minusDays(1)) }
            return Trend(points, now, if (now != null && before != null) now - before else null)
        }

        private fun average(values: Map<LocalDate, Double>, from: LocalDate, to: LocalDate): Double? {
            val some = generateSequence(from) { it.plusDays(1) }.takeWhile { it <= to }.mapNotNull(values::get).toList()
            return if (some.isEmpty()) null else some.average()
        }
    }
}

/** Heart rate zones 1 to 5 as shares of the highest heart rate: up to 60, 70, 80, 90 percent and above. */
data class Zones(val highest: Int) {
    fun of(bpm: Double): Int = SHARES.count { bpm >= highest * it }

    /**
     * Time per zone. A reading counts until the next one, but at most twice the
     * usual distance between two readings: after that there is a gap.
     */
    fun times(readings: List<Sample>, end: Long): List<Long> {
        val times = LongArray(5)
        val longest = (2 * (usualDistance(readings) ?: 0)).coerceIn(2 * MINUTE, 10 * MINUTE)
        readings.forEachIndexed { i, it ->
            val next = readings.getOrNull(i + 1)?.start ?: end
            times[of(it.value)] += (next - it.start).coerceIn(0, longest)
        }
        return times.toList()
    }

    companion object {
        const val DEFAULT = 190
        private val SHARES = listOf(.6, .7, .8, .9)
    }
}
