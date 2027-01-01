package io.github.meldgrove.health.core

/**
 * Splits readings where values are missing, so a chart shows a gap instead of
 * a line across it. Devices measure every minute or every half hour, so the
 * usual distance decides what a gap is, but nothing shorter than [shortest].
 */
fun runs(readings: List<Sample>, shortest: Long = 20 * MINUTE): List<List<Sample>> {
    if (readings.isEmpty()) return emptyList()
    val runs = mutableListOf(mutableListOf(readings.first()))
    for (i in 1..readings.lastIndex) {
        val distance = readings[i].start - readings[i - 1].start
        if (distance > shortest && distance > 3 * readings.usualDistance(i - 1)) runs += mutableListOf(readings[i]) else runs.last() += readings[i]
    }
    return runs
}

/**
 * How long each reading counts: until the next one, or until [end]. Before a gap, and at the end
 * without an [end], it counts as long as the one before it did.
 */
fun lengths(readings: List<Sample>, end: Long? = null): List<Long> {
    var before = Long.MAX_VALUE
    return readings.mapIndexed { i, it ->
        val distance = ((if (i < readings.lastIndex) readings[i + 1].start else end) ?: Long.MAX_VALUE) - it.start
        val length = if (distance <= 2 * MINUTE) distance.coerceAtLeast(0) else readings.usualDistance(i).let { usual -> if (distance <= 2 * usual) distance else minOf(before, usual.coerceAtLeast(1)) }
        length.also { before = it }
    }
}

/** The average over time: a device may measure every minute and then every second, and each minute counts the same. */
fun average(readings: List<Sample>): Double? {
    val lengths = lengths(readings)
    val whole = lengths.sum()
    return if (readings.isEmpty()) null else if (whole == 0L) readings.map { it.value }.average() else readings.indices.sumOf { readings[it].value * lengths[it] } / whole
}

private const val NEAR = 5

/**
 * The usual time between two readings next to the one after the reading [i]: the middle of the five
 * before it or after it, whichever is longer, because a device that measures every ten minutes may
 * do so every second during a workout. An hour at most, and a minute if there are no others.
 */
private fun List<Sample>.usualDistance(i: Int): Long {
    fun middle(near: IntRange) = near.filter { it >= 0 && it < lastIndex }.map { this[it + 1].start - this[it].start }.sorted().let { it.getOrNull((it.size - 1) / 2) }
    return (listOfNotNull(middle(i - NEAR until i), middle(i + 1..i + NEAR)).maxOrNull() ?: MINUTE).coerceAtMost(HOUR)
}

/** The reading closest to [time], or null inside a gap, more than [within] away from it. */
fun closest(runs: List<List<Sample>>, time: Long, within: Long = 5 * MINUTE): Sample? {
    fun away(run: List<Sample>) = maxOf(run.first().start - time, time - run.last().start, 0)
    val run = runs.minByOrNull(::away)?.takeIf { away(it) <= within } ?: return null
    return run.minBy { kotlin.math.abs(it.start - time) }
}
