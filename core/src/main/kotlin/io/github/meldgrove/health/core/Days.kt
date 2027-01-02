package io.github.meldgrove.health.core

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToLong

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

/** In one part for each day by the clock, as if it was spread evenly. */
private fun Sample.perDay(): List<Sample> {
    if (end <= midnight) return listOf(this)
    fun part(from: Long, to: Long) = copy(start = from, end = to, value = value * (to - from) / (end - start))
    return listOf(part(start, midnight)) + part(midnight, end).perDay()
}

/** What each record of steps of one source adds to each day. Every part is whole, and together they are as many as there were. */
internal class WholeSteps {
    private val new = Uncounted()
    private var sum = 0.0

    /** Records have to come in the order in which they begin, the longest first. */
    fun of(record: Sample): List<Sample> {
        val added = new.of(record) ?: return emptyList()
        // Rounded as a sum for as long as records overlap, or each of them could add half a step.
        if (added.start == record.start) sum = 0.0
        return added.perDay().map { part ->
            val before = sum.roundToLong()
            sum += part.value
            part.copy(value = (sum.roundToLong() - before).toDouble())
        }
    }
}

/** The steps of each day and source. */
class StepSums {
    private val new = mutableMapOf<String, WholeSteps>()
    private val sums = linkedMapOf<Pair<LocalDate, String>, Double>()

    /** Records have to come in the order in which they begin, the longest first. */
    fun add(source: String, record: Sample) {
        for (it in new.getOrPut(source, ::WholeSteps).of(record)) sums.merge(dayOf(it.start, it.offset) to source, it.value, Double::plus)
    }

    val days: List<DayValue> get() = sums.map { (key, sum) -> DayValue(key.first, key.second, sum) }
}

/** The time of all sessions that begin on a day, per source. */
fun timePerDay(sessions: List<Pair<String, Session>>): List<DayValue> = sessions.groupBy { it.first }.flatMap { (_, own) -> timeOfAll(own).values }

/** The time of all [sessions] by the day on which they begin. Time that two of them share counts once. */
internal fun timeOfAll(sessions: List<Pair<String, Session>>): Map<LocalDate, DayValue> {
    val days = sortedMapOf<LocalDate, DayValue>()
    var until = Long.MIN_VALUE
    for ((source, it) in sessions.sortedBy { it.second.start }) {
        val time = it.end - maxOf(it.start, until)
        if (time <= 0) continue
        until = it.end
        val day = dayOf(it.start, it.offset)
        days[day] = DayValue(day, days[day]?.source ?: source, (days[day]?.value ?: 0.0) + time)
    }
    return days
}

/**
 * The values of each night of something that may be measured all day. [asleep]: the average while asleep.
 * [inNight]: from its start to its end, with the number of readings. [whole]: as if the source sums it up. A source that measures
 * often counts only while asleep. One that sums up a night in a single value may write it at any time.
 */
fun nightly(asleep: List<DayValue>, inNight: List<Pair<DayValue, Int>>, whole: List<DayValue>): List<DayValue> {
    val often = often(inNight)
    return asleep.filter { it.source in often } + whole.filter { it.source !in often }
}

/**
 * The average in some [stretches] of each night per source, and how many readings there are. One counts once, also if stretches
 * overlap. The [readings] of each source have to come in the order in which they begin.
 */
fun during(readings: Map<String, List<Sample>>, nights: Collection<Night>, stretches: (Night) -> List<Pair<Long, Long>>): List<Pair<DayValue, Int>> = nights.flatMap { night ->
    val ordered = stretches(night).sortedBy { it.first }
    readings.mapNotNull { (source, all) ->
        var next = 0
        var sum = 0.0
        // What gets lost in the sum, added at the end: 15, 15, 15.3 and 15.3 are 15.15, as in SQLite, and not a bit less, which would show as 15.1.
        var lost = 0.0
        var count = 0
        for ((start, end) in ordered) {
            next = maxOf(next, all.binarySearch { if (it.start < start) -1 else 1 }.inv())
            while (next < all.size && all[next].start < end) {
                val value = all[next++].value
                val more = sum + value
                lost += if (abs(sum) > abs(value)) sum - more + value else value - more + sum
                sum = more
                count++
            }
        }
        if (count == 0) null else DayValue(night.day, source, (sum + lost) / count) to count
    }
}

/** The sources that measure often in any of these nights, by the number of their readings. */
fun often(nights: List<Pair<DayValue, Int>>): Set<String> = nights.filter { (_, readings) -> readings >= 4 }.mapTo(mutableSetOf()) { (it, _) -> it.source }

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
data class Night(val source: String, val sessions: List<Session>) {
    private val ordered = sessions.sortedWith(FIRST)
    val start = ordered.first().start
    val end = sessions.maxOf { it.end }

    /** The time zone at the end, and at the start. */
    val offset = ordered.maxBy { it.end }.offset
    private val startOffset = ordered.first().startOffset

    /** Without the time that two sessions share: there the one that began first counts. */
    private val parts: List<Session> = buildList {
        var until = Long.MIN_VALUE
        for (it in ordered) {
            val from = maxOf(it.start, until)
            if (it.end <= from) continue
            until = it.end
            add(it.copy(start = from, stages = it.stages.mapNotNull { stage -> stage.copy(start = maxOf(stage.start, from)).takeIf { it.end > it.start } }.sortedBy { it.start }))
        }
    }
    private val awakeSometime = parts.sumOf { part -> part.stages.filter { it.kind == StageKind.AWAKE_SOMETIME }.sumOf { it.length } }
    val stages: List<Stage> = parts.flatMap { it.stages }.filter { it.kind != StageKind.AWAKE_SOMETIME }

    /** The stretches asleep: all but the time awake, as far as the source tells it. */
    val sleep: List<Pair<Long, Long>> = parts.flatMap { part ->
        var from = part.start
        val before = part.stages.filter { it.kind == StageKind.AWAKE && it.start < part.end }.map { awake -> (from to awake.start).also { from = maxOf(from, awake.end) } }
        (before + (from to part.end)).filter { (start, end) -> end > start }
    }

    /** The day it ends. */
    val day: LocalDate get() = dayOf(end, offset)

    /** Whether the source tells how deep the sleep was. */
    val staged: Boolean get() = stages.any { it.kind != StageKind.ASLEEP && it.kind != StageKind.AWAKE }

    /** Whether it tells when or how long somebody was awake, if its source ever does. */
    val told: Boolean get() = stages.isNotEmpty() || awakeSometime > 0

    /** Without time awake; the time between two sessions is no sleep either. */
    val asleep: Long get() = sleep.sumOf { (start, end) -> end - start } - awakeSometime

    /** Some sources let a night begin before sleep and end after it. */
    val fellAsleep: Long get() = sleep.firstOrNull()?.first ?: start
    val wokeUp: Long get() = sleep.lastOrNull()?.second ?: end

    fun total(kind: StageKind): Long = stages.filter { it.kind == kind }.sumOf { it.length } + if (kind == StageKind.AWAKE) awakeSometime else 0

    /** The time zone at a [time] of the night. Between its ends the phone knows when the clocks were changed, if it was there. */
    fun offsetAt(time: Long, zone: ZoneId = ZoneId.systemDefault()): Int = when {
        startOffset == offset || time >= end -> offset
        time <= start -> startOffset
        listOf(start, end).map { at(it, zone) } == listOf(startOffset, offset) -> at(time, zone)
        else -> if (time - start < end - time) startOffset else offset
    }

    private fun at(time: Long, zone: ZoneId) = zone.rules.getOffset(Instant.ofEpochMilli(time)).totalSeconds

    /** The lowest of some [readings] while asleep. */
    fun lowest(readings: List<Sample>): Sample? = readings.filter { one -> sleep.any { (start, end) -> one.start in start until end } }.minByOrNull { it.value }

    /** What the clock showed, in milliseconds from the midnight of its [day]. Before it less than 0. */
    fun clock(time: Long): Long = time + offsetAt(time) * 1000L - day.toEpochDay() * 24 * HOUR

    /** From when to when the clock showed times at which somebody was asleep. After the clocks went back, an hour comes again: it is there once. */
    val clockAsleep: List<Pair<Long, Long>> by lazy {
        val parts = if (offset >= startOffset) sleep.map { (from, to) -> clock(from) to clock(to) } else {
            var change = start
            var after = end
            while (after - change > 1) ((change + after) / 2).let { if (offsetAt(it) == offset) after = it else change = it }
            val shift = -day.toEpochDay() * 24 * HOUR
            sleep.flatMap { (from, to) -> listOf(Triple(from, minOf(to, after), startOffset), Triple(maxOf(from, after), to, offset)) }
                .filter { (from, to) -> to > from }.map { (from, to, offset) -> from + offset * 1000L + shift to to + offset * 1000L + shift }
        }
        var until = Long.MIN_VALUE
        parts.sortedBy { it.first }.mapNotNull { (from, to) -> (maxOf(from, until) to to).takeIf { to > it.first }?.also { until = to } }
    }

    companion object {
        const val GAP = 90 * MINUTE

        /** Which of two sessions counts where they overlap. The last four only so that it is always the same one. */
        private val FIRST = compareBy<Session>({ it.start }, { -it.end }, { -it.stages.size }, { it.stages.encode(it.start) }, { it.offset }, { it.startOffset })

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
            return groups.map { Night(source, it) }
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
    fun stage(kind: StageKind) = of { night -> if (night.total(kind) > 0 || night.staged && kind in known.getValue(night.source)) night.total(kind) else null }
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

        /**
         * [today] itself does not count, or it would be compared with itself. [outside]: this share on each side is not usual.
         * With [sources], only days count that the device of [today] measured, or of the newest day before it: two never measure the same.
         */
        fun of(values: Map<LocalDate, Double>, today: LocalDate, outside: Double = .15, enough: Int = ENOUGH, sources: Map<LocalDate, String>? = null): Usual? {
            val source = sources?.let { (0..DAYS).firstNotNullOfOrNull { ago -> it[today.minusDays(ago)] } }
            val sorted = (1..DAYS).map(today::minusDays).filter { sources?.get(it) == source }.mapNotNull(values::get).sorted()
            if (sorted.size < enough) return null
            fun at(share: Double) = sorted[((sorted.size - 1) * share).toInt()]
            return Usual(at(outside), at(1 - outside), sorted.first(), sorted.last())
        }
    }
}

/** The middle of the last [Usual.DAYS] nights of the newest source: how long, and from when to when, as in [Measure.FELL_ASLEEP]. */
data class UsualNight(val asleep: Double, val from: Double, val to: Double, val nights: Int) {
    companion object {
        /** Null with fewer than [Usual.ENOUGH] nights. */
        fun of(values: Map<Measure, Map<LocalDate, DayValue>>, today: LocalDate): UsualNight? {
            val nights = (0 until Usual.DAYS).mapNotNull { values[Measure.SLEEP].orEmpty()[today.minusDays(it)] }
            val asleep = nights.filter { it.source == nights.first().source }
            fun middle(measure: Measure) = median(asleep.mapNotNull { values[measure].orEmpty()[it.day]?.value })
            return if (asleep.size < Usual.ENOUGH) null else UsualNight(median(asleep.map { it.value })!!, middle(Measure.FELL_ASLEEP) ?: return null, middle(Measure.WOKE_UP) ?: return null, asleep.size)
        }
    }
}

enum class Period(val title: String, val days: Int, val step: Int, val before: String) {
    MONTH("4 weeks", 28, 1, "4 weeks before"),
    QUARTER("3 months", 91, 1, "3 months before"),
    YEAR("Year", 364, 7, "year before"),

    /** From the first value on, so it has no length and nothing before it. */
    ALL("All", 0, 0, "");

    fun start(end: LocalDate): LocalDate = end.minusDays(days - 1L)

    /** The end of the period before this one, or of the first one that is full. */
    fun earlier(end: LocalDate, first: LocalDate): LocalDate = minOf(end, maxOf(end.minusDays(days.toLong()), first.plusDays(days - 1L)))

    fun later(end: LocalDate, today: LocalDate): LocalDate = minOf(end.plusDays(days.toLong()), today)
}

/** A year with values: on how many [days], their average, and the [newest] day. */
data class YearOfValues(val year: Int, val days: Int, val average: Double, val newest: LocalDate) {
    /** Where [Period.YEAR] ends to show this year. It is a day or two shorter, so it ends earlier if only the first days have values. */
    fun end(today: LocalDate): LocalDate = minOf(LocalDate.of(year, 12, 31), today).let { if (newest < Period.YEAR.start(it)) newest else it }

    companion object {
        /** The newest first. With [running], today is not over yet and does not count. */
        fun of(values: Map<LocalDate, Double>, today: LocalDate, running: Boolean = false): List<YearOfValues> =
            values.entries.filter { it.key < today || it.key == today && !running }.groupBy { it.key.year }
                .map { (year, all) -> YearOfValues(year, all.size, all.map { it.value }.average(), all.maxOf { it.key }) }.sortedByDescending { it.year }
    }
}

/**
 * The values of a [period] from old to new: a year as weekly averages, all years as those of months. Null where there is no value.
 * [devices]: the points from which on another device measured. Only all years tell.
 */
data class Trend(val points: List<Point>, val average: Double?, val change: Double?, val period: Period, val devices: List<Int> = emptyList()) {
    /** [usual]: what was usual on that day, not what is usual now. */
    data class Point(val from: LocalDate, val to: LocalDate, val value: Double?, val usual: Usual?)

    /** The stretches of points without a value. */
    val gaps: List<IntRange> get() = points.indices.filter { points[it].value == null }.fold(emptyList()) { all, i ->
        if (all.lastOrNull()?.last == i - 1) all.dropLast(1).plusElement(all.last().first..i) else all.plusElement(i..i)
    }

    companion object {
        /**
         * With [running], a sum that still grows, such as steps, today is shown but not averaged. [end]: the last day of the period.
         * Compared only when this period and the one before have [enough] values to say something, with [sources] from the newest one.
         */
        fun of(
            values: Map<LocalDate, Double>, period: Period, today: LocalDate, running: Boolean = false, enough: Int = period.days / 4,
            sources: Map<LocalDate, String>? = null, end: LocalDate = today,
        ): Trend {
            val whole = if (running) values - today else values
            if (period == Period.ALL) return all(whole, today, sources)
            val points = (period.days / period.step - 1 downTo 0).map { i ->
                val to = end.minusDays(i.toLong() * period.step)
                val from = to.minusDays(period.step - 1L)
                Point(from, to, average(if (from == to) values else whole, from, to), Usual.of(values, to, sources = sources))
            }
            val start = points.first().from
            val source = sources?.filterKeys { it <= end }?.maxByOrNull { it.key }?.value
            val alike = whole.filterKeys { sources?.get(it) == source }
            fun side(from: LocalDate, to: LocalDate) = if (alike.keys.count { it in from..to } < enough) null else average(alike, from, to)
            val now = side(start, end)
            val before = side(start.minusDays(period.days.toLong()), start.minusDays(1))
            return Trend(points, average(whole, start, end), if (now != null && before != null) now - before else null, period)
        }

        /** Two months at least, or there would be no line. */
        private fun all(values: Map<LocalDate, Double>, today: LocalDate, sources: Map<LocalDate, String>?): Trend {
            val last = YearMonth.from(today)
            val first = minOf(values.keys.filter { it <= today }.minOrNull()?.let(YearMonth::from) ?: last, last.minusMonths(1))
            val points = generateSequence(first) { it.plusMonths(1) }.takeWhile { it <= last }
                .map { month -> minOf(month.atEndOfMonth(), today).let { Point(month.atDay(1), it, average(values, month.atDay(1), it), null) } }.toList()
            // Two devices can take turns, so the one with the most days stands for a month.
            val most = points.map { point ->
                generateSequence(point.from) { it.plusDays(1) }.takeWhile { it <= point.to }.filter { it in values }.mapNotNull { sources?.get(it) }
                    .groupingBy { it }.eachCount().entries.minWithOrNull(compareBy({ -it.value }, { it.key }))?.key
            }
            val known = most.withIndex().filter { it.value != null }
            return Trend(points, average(values, points.first().from, today), null, Period.ALL, known.zipWithNext().filter { (a, b) -> a.value != b.value }.map { it.second.index })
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

    /** Time per zone, without gaps; see [lengths]. */
    fun times(readings: List<Sample>, end: Long): List<Long> {
        val times = LongArray(5)
        lengths(readings, end).forEachIndexed { i, it -> times[of(readings[i].value)] += it }
        return times.toList()
    }

    companion object {
        const val DEFAULT = 190

        /** What is missing from a [length] in the [times] of its zones. 0 if it is less than a tenth. */
        fun missing(times: List<Long>, length: Long): Long = (length - times.sum()).let { if (it * 10 >= length) maxOf(it, 0) else 0 }

        private val SHARES = listOf(.6, .7, .8, .9)
    }
}
