package io.github.meldgrove.health.core

/**
 * Splits readings where values are missing, so a chart shows a gap instead of
 * a line across it. Devices measure every minute or every half hour, so the
 * usual distance decides what a gap is, but nothing shorter than [shortest].
 */
fun runs(readings: List<Sample>, shortest: Long = 20 * MINUTE): List<List<Sample>> {
    if (readings.isEmpty()) return emptyList()
    val gap = maxOf(shortest, 3 * (usualDistance(readings) ?: 0))
    val runs = mutableListOf(mutableListOf(readings.first()))
    readings.zipWithNext { a, b -> if (b.start - a.start > gap) runs += mutableListOf(b) else runs.last() += b }
    return runs
}

/** The median time between two readings. */
internal fun usualDistance(readings: List<Sample>): Long? =
    readings.zipWithNext { a, b -> b.start - a.start }.sorted().let { it.getOrNull((it.size - 1) / 2) }

/** The reading closest to [time], or null inside a gap, more than [within] away from it. */
fun closest(runs: List<List<Sample>>, time: Long, within: Long = 5 * MINUTE): Sample? {
    fun away(run: List<Sample>) = maxOf(run.first().start - time, time - run.last().start, 0)
    val run = runs.minByOrNull(::away)?.takeIf { away(it) <= within } ?: return null
    return run.minBy { kotlin.math.abs(it.start - time) }
}
