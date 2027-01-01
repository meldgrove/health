package io.github.meldgrove.health.core

import java.time.LocalDate
import kotlin.math.max
import kotlin.math.roundToLong

/** Where a value lies next to the usual range. */
enum class State { BELOW, USUAL, ABOVE }

fun Usual.state(measure: Measure, value: Double): State = when {
    measure.rounded(value) < measure.rounded(low) -> State.BELOW
    measure.rounded(value) > measure.rounded(high) -> State.ABOVE
    else -> State.USUAL
}

/** How far outside the usual range, in widths of that range. Only sorts values; it is never shown. */
internal fun Usual.distance(measure: Measure, value: Double): Double =
    max(low - value, value - high).coerceAtLeast(0.0) / max(high - low, measure.unit(value))

/**
 * One day next to what was usual before it. Steps and effort are compared with what is
 * usual at the same time of day: see [StepTimes] and [EffortTimes]. [sources]: see [Usual.of].
 */
class DayCheck(
    private val values: Map<Measure, Map<LocalDate, Double>>, val day: LocalDate, steps: StepTimes? = null, effort: EffortTimes? = null,
    sources: Map<Measure, Map<LocalDate, String>> = emptyMap(),
) {
    private val usual = Measure.entries.filter { it.comparable }.associateWith { measure ->
        when {
            measure == Measure.STEPS && steps != null -> steps.usual(steps.until)
            measure == Measure.EFFORT && effort != null -> if (effort.enough) effort.usual(effort.until) else null
            else -> Usual.of(values[measure].orEmpty(), day, sources = sources[measure])
        }
    }

    fun value(measure: Measure): Double? = values[measure]?.get(day)

    fun usual(measure: Measure): Usual? = usual[measure]

    /** Null without a value, or while nothing is usual yet. */
    fun state(measure: Measure): State? = value(measure)?.let { usual(measure)?.state(measure, it) }

    /** The newest value before this day. */
    fun last(measure: Measure): Pair<LocalDate, Double>? = values[measure]?.filterKeys { it < day }?.maxByOrNull { it.key }?.toPair()

    /** What differs of [measures], the furthest first. */
    fun differs(measures: List<Measure>): List<Measure> = measures
        .filter { state(it).let { state -> state != null && state != State.USUAL } }
        .sortedByDescending { usual(it)!!.distance(it, value(it)!!) }

    fun same(measures: List<Measure>): List<Measure> = measures.filter { state(it) == State.USUAL }

    /** What was there on most of the last 14 days, but not on this one. Somebody who steps on the scale once a week misses nothing. */
    fun missing(measures: List<Measure>): List<Measure> = measures.filter { measure ->
        value(measure) == null && (1L..14).count { values[measure]?.containsKey(day.minusDays(it)) == true } > 7
    }

    companion object {
        val MAIN = Measure.entries.filter { it.main }
    }
}

/**
 * How the steps of each day added up. [until] is the minute of today up to
 * which the source has delivered: later, its count would look too low.
 * [from]: the minute at which the source began to measure on a day, if it is known.
 */
class StepTimes(days: Map<LocalDate, List<Sample>>, private val today: LocalDate, val until: Int, private val from: Map<LocalDate, Int> = emptyMap()) {
    private val sums = days.mapValues { (_, samples) -> sums(samples) }

    /** The steps of a [day] up to a [minute] of it. Null for a day without steps. */
    fun at(day: LocalDate, minute: Int): Double? = sums[day]?.let { it[minute.coerceAtMost(it.lastIndex)].roundToLong().toDouble() }

    /** What is usual up to a [minute] of the day. Days on which nothing was measured before it are left out: that is not 0 steps. */
    fun usual(minute: Int): Usual? = Usual.of(sums.keys.filter { (from[it] ?: 0) <= minute }.associateWith { at(it, minute)!! }, today)

    companion object {
        /** [all]: every record with its source. Only days count that have their value in [days] from the same one as today. */
        fun of(all: List<Pair<String, Sample>>, days: Map<LocalDate, DayValue>, today: LocalDate, until: Int, from: Map<LocalDate, Int>): StepTimes {
            val source = days[today]?.source
            val parts = WholeSteps().let { all.filter { (by) -> by == source }.flatMap { (_, record) -> it.of(record) } }.filter { days[dayOf(it.start, it.offset)]?.source == source }
            return StepTimes(parts.groupBy { dayOf(it.start, it.offset) }, today, until, from)
        }

        /** The steps up to each minute of the day. A record can cover hours, so its steps are spread over its time. */
        private fun sums(samples: List<Sample>): DoubleArray {
            val sums = DoubleArray(24 * 60 + 1)
            for (it in samples) {
                val from = Math.floorMod(it.start / MINUTE + it.offset / 60, 24 * 60L).toInt()
                // Whole minutes for both ends, as for [until]: what ends within a minute is there at that minute.
                val to = from + (it.end / MINUTE - it.start / MINUTE).toInt()
                val minutes = if (to > from) from + 1..to else to..to
                for (minute in minutes) sums[minute.coerceAtMost(sums.lastIndex)] += it.value / minutes.count()
            }
            for (i in 1..sums.lastIndex) sums[i] += sums[i - 1]
            return sums
        }
    }
}

/** The average of one source in one part of a day. */
data class SlotValue(val day: LocalDate, val source: String, val slot: Int, val value: Double)

/**
 * The average heart rate of a day over time, from the [readings] of one source. Null if it was measured for less than
 * two thirds of the day, or one with only a workout would look like a hard day. Not so today, because it is not over.
 */
fun heartRateOfDay(day: LocalDate, readings: List<Sample>, today: LocalDate): Double? {
    // Nobody knows yet how long the last one of today holds.
    val lengths = if (day == today) lengths(readings).let { it.dropLast(1) + it.last().coerceAtMost(MINUTE) } else lengths(readings, readings.last().midnight)
    // An hour more or less after the clocks were changed.
    val whole = 24 * HOUR + (readings.first().offset - readings.last().offset) * 1000L
    return if (day != today && lengths.sum() * 3 < whole * 2) null else readings.indices.sumOf { readings[it].value * lengths[it] } / lengths.sum()
}

/**
 * The average heart rate over time in each stretch of so many [minutes] of a [day], from the [readings] of one source.
 * One that was measured for less than two thirds is left out: nobody knows when the heart calms down after a workout.
 */
fun heartRateByTime(day: LocalDate, source: String, readings: List<Sample>, minutes: Int): List<SlotValue> {
    val size = minutes * MINUTE
    val beats = DoubleArray(((24 * HOUR + size - 1) / size).toInt())
    val measured = LongArray(beats.size)
    lengths(readings, readings.last().midnight).forEachIndexed { i, length ->
        var time = readings[i].clock
        val end = minOf(time + length, 24 * HOUR)
        while (time < end) {
            val slot = (time / size).toInt()
            val part = minOf(end, (slot + 1) * size) - time
            beats[slot] += readings[i].value * part
            measured[slot] += part
            time += part
        }
    }
    return beats.indices.filter { measured[it] * 3 >= size * 2 }.map { SlotValue(day, source, it, beats[it] / measured[it]) }
}

/** The time since midnight by the clock. */
private val Sample.clock get() = Math.floorMod(start + offset * 1000L, 24 * HOUR)

/** When the day of a reading ends. */
internal val Sample.midnight get() = start + 24 * HOUR - clock

/**
 * What is usual at each time of the day, with one source per day, and only from days of the same source as today.
 * [now]: that one. Null if today has none yet: then the source of the newest day.
 */
fun usualByTime(values: List<SlotValue>, slots: Int, today: LocalDate, by: Comparator<String>, now: String?): List<Usual?> {
    val picked = values.groupBy { it.day }.values.flatMap { sameDay -> sameDay.fromBest(by) { it.source } }
    val source = now ?: picked.maxByOrNull { it.day }?.source
    val same = picked.filter { it.source == source }.groupBy { it.slot }
    return List(slots) { slot -> Usual.of(same[slot].orEmpty().associate { it.day to it.value }, today) }
}
