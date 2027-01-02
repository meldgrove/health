package io.github.meldgrove.health.core

import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Every score is a whole number from 1 to 100. */
private fun rounded(value: Double): Double = value.roundToInt().coerceIn(1, 100).toDouble()

private fun spread(values: List<Double>): Double = values.average().let { middle -> sqrt(values.sumOf { (it - middle) * (it - middle) } / values.size) }

/** The share of a normal distribution below [z]: Abramowitz and Stegun 26.2.17. */
internal fun below(z: Double): Double {
    val t = 1 / (1 + .2316419 * abs(z))
    val tail = exp(-z * z / 2) / sqrt(2 * PI) * t * (.319381530 + t * (-.356563782 + t * (1.781477937 + t * (-1.821255978 + t * 1.330274429))))
    return if (z > 0) 1 - tail else tail
}

/**
 * Where last night lies among the person's own nights: HRV and resting heart rate, half each.
 * 50 is their middle, 85 is higher than on 85 of 100 nights.
 */
object Recovery {
    const val ENOUGH = 14

    /** Days in milliseconds and beats differ this much without a reason, so a very even time does not make a small step look large. */
    private const val EVEN_HRV = .03
    private const val EVEN_RESTING = 1.0

    /** So many nights before [today] can be compared with the newest one, up to [ENOUGH] of which are needed. */
    fun nights(hrv: Map<LocalDate, DayValue>, resting: Map<LocalDate, DayValue>, today: LocalDate): Int =
        hrv.keys.filter { it <= today && pair(hrv, resting, it, it) != null }.maxOrNull()?.let { before(hrv, resting, today, it).size } ?: 0

    /** Only nights from the same devices are compared, because two devices do not measure the same. */
    private fun before(hrv: Map<LocalDate, DayValue>, resting: Map<LocalDate, DayValue>, day: LocalDate, like: LocalDate) =
        (1..Usual.DAYS).mapNotNull { pair(hrv, resting, day.minusDays(it), like) }

    /** Both values of a night, if they are from the devices of the night [like]. */
    private fun pair(hrv: Map<LocalDate, DayValue>, resting: Map<LocalDate, DayValue>, on: LocalDate, like: LocalDate): Pair<Double, Double>? {
        val a = hrv[on]?.takeIf { it.source == hrv[like]?.source && it.value > 0 } ?: return null
        val b = resting[on]?.takeIf { it.source == resting[like]?.source } ?: return null
        // HRV grows in ratios: from 30 to 40 is as much as from 60 to 80.
        return ln(a.value) to b.value
    }

    fun of(hrv: Map<LocalDate, DayValue>, resting: Map<LocalDate, DayValue>): Map<LocalDate, DayValue> = hrv.keys.mapNotNull { day ->
        val now = pair(hrv, resting, day, day) ?: return@mapNotNull null
        val before = before(hrv, resting, day, day)
        if (before.size < ENOUGH) return@mapNotNull null
        val (high, low) = before.unzip()
        val middle = high.average() to low.average()
        val width = maxOf(spread(high), EVEN_HRV) to maxOf(spread(low), EVEN_RESTING)
        fun both(it: Pair<Double, Double>) = ((it.first - middle.first) / width.first - (it.second - middle.second) / width.second) / 2
        // At least the spread of an average of two that have nothing to do with each other, or an even time would count as uneven after all.
        val all = maxOf(spread(before.map(::both)), sqrt(.5))
        day to DayValue(day, hrv.getValue(day).source, rounded(100 * below(both(now) / all)))
    }.toMap()
}

/**
 * What a sleep score is made of. Each part goes from 0 to 100, and the lowest one is the
 * score: a long night at the wrong time does not make up for the time, and the other way round.
 */
data class SleepParts(
    /** Asleep, and how much of it was needed: [need] with [catchUp] in it. */
    val asleep: Long, val need: Long, val catchUp: Long,
    /** Usually asleep from and to, in milliseconds from midnight, and the share of it that was slept. Null until it is known. */
    val hours: Pair<Double, Double>?, val inHours: Double?,
    /** The share asleep between falling asleep and waking. Null if the device does not tell when somebody was awake. */
    val undisturbed: Double?,
) {
    val length: Double get() = part(asleep.toDouble() / need)
    val timing: Double? get() = inHours?.let(::part)
    val quality: Double? get() = undisturbed?.let { part(it / WELL) }
    val score: Double get() = rounded(listOfNotNull(length, timing, quality).min())

    companion object {
        /** Until the person changes it: the middle of the 7 to 9 hours recommended for adults. */
        const val NEED = 8 * HOUR
        val NEEDS = 6 * HOUR..10 * HOUR

        /** How long the person needs to sleep. */
        fun need(profile: Profile): Long = (profile.sleepNeed ?: NEED).coerceIn(NEEDS)

        /** From this share on, sleep counts as good (National Sleep Foundation, 2017). */
        const val WELL = .85
        private const val LONGEST_CATCH_UP = HOUR

        /** All is 100, half or less is 0. */
        private fun part(share: Double) = (200 * share - 100).coerceIn(0.0, 100.0)

        /** For each night. [base] is what the person needs in a night when they have not slept too little before. */
        fun of(nights: Map<LocalDate, Night>, base: Long): Map<LocalDate, SleepParts> {
            val telling = nights.values.filter { it.total(StageKind.AWAKE) > 0 }.mapTo(mutableSetOf()) { it.source }
            return nights.mapValues { (day, night) ->
                val sleep = night.sleep
                val week = (1L..7).mapNotNull { nights[day.minusDays(it)] }
                val short = if (week.size < 4) 0 else week.map { base - it.asleep }.average().toLong().coerceIn(0, LONGEST_CATCH_UP)
                val before = (1L..14).mapNotNull { nights[day.minusDays(it)] }.filter { it.sleep.isNotEmpty() }
                val hours = if (before.size < Usual.ENOUGH) null else median(before.map { it.clock(it.fellAsleep).toDouble() })!! to median(before.map { it.clock(it.wokeUp).toDouble() })!!
                val inHours = hours?.takeIf { (from, to) -> to > from }?.let { (from, to) ->
                    night.clockAsleep.sumOf { (start, end) -> (minOf(end.toDouble(), to) - maxOf(start.toDouble(), from)).coerceAtLeast(0.0) } / (to - from)
                }
                val whole = night.wokeUp - night.fellAsleep
                // A source that tells when somebody was awake may not have done so in this night.
                val undisturbed = if (whole <= 0 || !night.told || night.source !in telling && night.asleep == whole) null else night.asleep.toDouble() / whole
                SleepParts(night.asleep, base + short, short, hours.takeIf { inHours != null }, inHours, undisturbed)
            }
        }
    }
}

/**
 * How much the heart had to do: each minute counts more, the closer the heart rate is to the
 * highest one (Banister's training impulse). Below 30 percent of the way from [resting] to
 * [highest] nothing counts, or sitting all day would add up.
 */
class Effort(private val resting: Double, private val highest: Int) {
    fun points(bpm: Double): Double = ((bpm - resting) / (highest - resting)).coerceAtMost(1.0).let { if (it < .3) 0.0 else it * .64 * exp(1.92 * it) }

    companion object {
        /** For one [day], with the middle [resting] heart rate of that time: a fitter heart must not change the days before. Null without one. */
        fun on(day: LocalDate, resting: Map<LocalDate, Double>, highest: Int): Effort? =
            median((0..Usual.DAYS).mapNotNull { resting[day.minusDays(it)] })?.takeIf { it < highest }?.let { Effort(it, highest) }

        /** Gets harder to climb towards 100, so no day is ever off the scale. */
        fun score(points: Double): Double = rounded(100 * (1 - exp(-points / 100)))
    }
}

/**
 * How the effort of each day adds up. The source of a day is the first one by [by]; while a chest strap measures,
 * that counts instead. [effort]: what counts on a day, because the resting heart rate changes. A day without it is left out.
 * [readings] hands over the heart rate per source, one day after the other: half a year of it does not fit into memory.
 */
class EffortTimes(private val today: LocalDate, private val by: Comparator<String>, effort: (LocalDate) -> Effort?, readings: ((LocalDate, Map<String, List<Sample>>) -> Unit) -> Unit) {
    private class Day(val source: String, val points: DoubleArray, val measured: DoubleArray, val passed: IntArray, val until: Int)

    private val all: Map<LocalDate, Day> = buildMap { readings { day, sources -> effort(day)?.let { add(day, sources, it) }?.let { put(day, it) } } }

    private fun add(day: LocalDate, sources: Map<String, List<Sample>>, effort: Effort): Day? {
        val main = sources.filterValues { it.isNotEmpty() }.keys.let { some -> some.filterNot(::isChestStrap).ifEmpty { some } }.minWithOrNull(by) ?: return null
        val strap = sources.keys.filter { it != main && isChestStrap(it) }.minWithOrNull(by)?.let(sources::getValue).orEmpty()
        val worn = mutableListOf<LongArray>()
        for ((it, length) in strap.withLengths()) {
            val end = it.start + (length * MINUTE).toLong()
            if (worn.isNotEmpty() && it.start <= worn.last()[1]) worn.last()[1] = maxOf(worn.last()[1], end) else worn += longArrayOf(it.start, end)
        }
        // Of a reading that lasts into the time of the strap only what is before and after it counts, or that time would count twice.
        val rest = ArrayList<Pair<Sample, Double>>(sources.getValue(main).size)
        for ((it, length) in sources.getValue(main).withLengths()) {
            val end = minOf(it.start + (length * MINUTE).toLong(), it.midnight)
            var from = it.start
            fun add(to: Long) { if (to > from) rest += (if (from == it.start) it else it.copy(start = from)) to (to - from).toDouble() / MINUTE }
            for ((begun, ended) in worn) if (begun < end && ended > it.start) {
                add(begun)
                from = ended
            }
            add(end)
        }
        val counted = if (strap.isEmpty()) rest else (strap.withLengths() + rest).sortedBy { (it, _) -> it.start }
        val points = DoubleArray(DAY + 1)
        val measured = DoubleArray(DAY + 1)
        // So many minutes have passed since midnight: an hour more or less than the clock says after it was changed.
        val passed = IntArray(DAY + 1) { if (it == 0) 0 else -1 }
        val first = counted.first().first.offset
        val until = (strap + sources.getValue(main)).maxOf(::minuteOf) + 1
        for ((it, length) in counted) {
            var minute = minuteOf(it) + 1
            passed[minute] = minute + (first - it.offset) / 60
            // Each of its minutes gets its part. Nothing is known yet of those after the last reading of today.
            var left = length
            var room = 1 - (it.start % MINUTE).toDouble() / MINUTE
            while (left > 0 && minute <= if (day == today) until else DAY) {
                val part = minOf(left, room)
                measured[minute] += part
                points[minute] += part * effort.points(it.value)
                left -= part
                room = 1.0
                minute++
            }
        }
        for (i in 1..DAY) {
            points[i] += points[i - 1]
            measured[i] += measured[i - 1]
            if (passed[i] < 0) passed[i] = passed[i - 1] + 1
        }
        return Day(main, points, measured, passed, until)
    }

    /** The minute up to which today was measured. */
    val until: Int = all[today]?.until ?: 0

    /** So many minutes of today were measured. */
    val measured: Int = all[today]?.measured?.last()?.roundToInt() ?: 0

    /** Whether today was measured long enough to stand next to other days. */
    val enough: Boolean get() = all[today]?.let { it.enough(until) } == true

    /** Whole days, and today up to now. A day that was measured for less than two thirds is left out: it would look calm. */
    val days: Map<LocalDate, DayValue> = all.filter { (day, it) -> day == today || it.enough(DAY) }.mapValues { (day, it) -> DayValue(day, it.source, Effort.score(it.points.last())) }

    /** What is usual up to a [minute] of the day. Days of another device, or on which the time before it was hardly measured, are left out too. */
    fun usual(minute: Int): Usual? =
        Usual.of(all.filterValues { it.source == all[today]?.source && it.enough(DAY) && it.enough(minute) }.mapValues { (_, it) -> Effort.score(it.points[minute]) }, today)

    private fun Day.enough(minute: Int) = measured[minute] * 3 >= passed[minute] * 2

    private companion object {
        const val DAY = 24 * 60

        /** So many minutes each reading counts. */
        fun List<Sample>.withLengths(): List<Pair<Sample, Double>> = lengths(this).mapIndexed { i, it -> this[i] to it.toDouble() / MINUTE }

        fun minuteOf(it: Sample) = Math.floorMod(it.start / MINUTE + it.offset / 60, DAY.toLong()).toInt()
    }
}

/** What was measured last night. [strain]: the side on which it is after strain, too little sleep, or before an illness. */
enum class Vital(val measure: Measure, val strain: State) {
    RESTING(Measure.RESTING, State.ABOVE), HRV(Measure.HRV, State.BELOW), BREATHING(Measure.BREATHING, State.ABOVE),
    SKIN(Measure.SKIN, State.ABOVE), OXYGEN(Measure.OXYGEN, State.BELOW);

    companion object {
        /**
         * The middle 90 percent of the last 60 nights. Wider than [Usual], because with five values at once
         * one would be outside of that on most days.
         */
        fun range(values: Map<LocalDate, Double>, today: LocalDate, sources: Map<LocalDate, String>? = null): Usual? = Usual.of(values, today, .05, Recovery.ENOUGH, sources)
    }
}

/** The place of each value in their order, from 0 on. Equal values share the middle of their places. */
internal fun ranks(values: List<Double>): List<Double> {
    val places = values.sorted().withIndex().groupBy({ it.value }, { it.index }).mapValues { it.value.average() }
    return values.map(places::getValue)
}

/** Whether a score fits how the person rated that morning. The two are never mixed. */
data class Agreement(val mornings: Int, private val together: Double?) {
    /** Null until there are [ENOUGH] mornings: with fewer, chance decides too much. Also if one of the two was always the same: then nothing can go along with it. */
    val fits: Boolean? get() = if (mornings < ENOUGH || together == null) null else together >= FITS

    companion object {
        const val ENOUGH = 90
        private const val FITS = .3

        /** Compares the order of both (Spearman), because nobody knows whether 8 is twice as good as 4. */
        fun of(scores: Map<LocalDate, Double>, rated: Map<LocalDate, Double>): Agreement {
            val both = scores.keys.filter { it in rated }
            val a = ranks(both.map(scores::getValue))
            val b = ranks(both.map(rated::getValue))
            val width = if (both.isEmpty()) 0.0 else spread(a) * spread(b)
            val middle = a.average() to b.average()
            val together = if (width == 0.0) null else a.zip(b).map { (x, y) -> (x - middle.first) * (y - middle.second) }.average() / width
            return Agreement(both.size, together)
        }
    }
}
