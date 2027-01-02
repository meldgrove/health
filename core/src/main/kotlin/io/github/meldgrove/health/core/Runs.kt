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
        if (distance > shortest && readings.isGap(i - 1, distance)) runs += mutableListOf(readings[i]) else runs.last() += readings[i]
    }
    return runs
}

/**
 * How long each reading counts: until the next one, or until [end]. Before a gap, and at the end
 * without an [end], it counts as long as the one before it did. Nothing shorter than [shortest] is a gap.
 */
fun lengths(readings: List<Sample>, end: Long? = null, shortest: Long = 2 * MINUTE): List<Long> {
    var before = Long.MAX_VALUE
    val lengths = LongArray(readings.size)
    for (i in readings.indices) {
        val distance = (if (i < readings.lastIndex) readings[i + 1].start else end ?: Long.MAX_VALUE) - readings[i].start
        before = if (distance <= shortest || !readings.isGap(i, distance)) distance.coerceAtLeast(0) else minOf(before, readings.usualDistance(i).coerceAtLeast(1))
        lengths[i] = before
    }
    return lengths.asList()
}

/** The average over time: a device may measure every minute and then every second, and each minute counts the same. */
fun average(readings: List<Sample>, end: Long? = null, shortest: Long = 2 * MINUTE): Double? {
    val lengths = lengths(readings, end, shortest)
    val whole = lengths.sum()
    return if (whole == 0L) null else readings.indices.sumOf { readings[it].value * lengths[it] } / whole
}

/** Rows and strides come every few seconds, so a longer pause is a rest. */
const val REST = MINUTE / 6

private const val NEAR = 5

private fun List<Sample>.isGap(i: Int, distance: Long) = distance > 2 * usualDistance(i) || slowsDown(i, distance)

/**
 * The usual time between two readings next to the one after the reading [i]: the middle of the five
 * before it or after it, whichever is longer, because a device that measures every ten minutes may
 * do so every second during a workout. Or the time between three readings next to it at regular
 * distances, where a device has just begun to measure more rarely. An hour at most. Of only two
 * readings it is the time between them, and of a single one a minute.
 */
private fun List<Sample>.usualDistance(i: Int): Long =
    (listOfNotNull(middleDistance(i - NEAR until i), middleDistance(i + 1..i + NEAR), regularDistance(i)).maxOrNull() ?: getOrNull(i + 1)?.let { it.start - this[i].start } ?: MINUTE).coerceAtMost(HOUR)

private fun List<Sample>.middleDistance(near: IntRange): Long? =
    near.filter { it >= 0 && it < lastIndex }.map { this[it + 1].start - this[it].start }.sorted().let { it.getOrNull((it.size - 1) / 2) }

private fun List<Sample>.regularDistance(i: Int): Long? = (i - 2..i).filter { it >= 0 && it + 2 <= lastIndex }.mapNotNull {
    val (one, two) = this[it + 1].start - this[it].start to this[it + 2].start - this[it + 1].start
    maxOf(one, two).takeIf { longer -> 10 * minOf(one, two) >= 9 * longer }
}.maxOrNull()

/** Whether a device measures more rarely from the reading [i] on: the last one of a workout says nothing about the rest after it. */
private fun List<Sample>.slowsDown(i: Int, distance: Long): Boolean =
    i > 0 && distance > 2 * maxOf(middleDistance(i - NEAR until i) ?: 0, this[i].start - this[i - 1].start)

/** The reading closest to [time], or null inside a gap, more than [within] away from it. */
fun closest(runs: List<List<Sample>>, time: Long, within: Long = 5 * MINUTE): Sample? {
    fun away(run: List<Sample>) = maxOf(run.first().start - time, time - run.last().start, 0)
    val run = runs.minByOrNull(::away)?.takeIf { away(it) <= within } ?: return null
    return run.minBy { kotlin.math.abs(it.start - time) }
}
