package io.github.meldgrove.health.core

import java.util.Locale
import kotlin.math.roundToInt

/** The kinds of activity this app knows by name. [id] is what the database holds and never changes. */
enum class Sport(val id: Int, val title: String, private val pacePer: Int? = null, private val inMeters: Boolean = false) {
    OTHER(0, "Activity"),
    ROWING(1, "Rowing", 500, true),
    STRENGTH(2, "Strength training"),
    WALKING(3, "Walking", 1000),
    RUNNING(4, "Running", 1000),
    CYCLING(5, "Cycling"),
    HIKING(6, "Hiking", 1000),
    SWIMMING(7, "Swimming", 100, true),
    YOGA(8, "Yoga");

    val speedTitle get() = if (pacePer == null) "speed" else "pace"

    /** From meters per second: "2:05 /500 m", or "24.3 km/h" where nobody counts in pace. */
    fun speed(value: Double): String {
        if (pacePer == null) return number(value * 3.6, 1) + " km/h"
        // Slower than an hour per kilometer.
        if (value < 1 / 3.6) return "standing"
        val seconds = (pacePer / value).roundToInt()
        return "%d:%02d /%s".format(Locale.ENGLISH, seconds / 60, seconds % 60, if (pacePer == 1000) "km" else "$pacePer m")
    }

    fun distance(meters: Double): String = if (inMeters || meters < 1000) number(meters) + " m" else number(meters / 1000, 2) + " km"
}

/** What the source of an activity measured during it, besides heart rate. */
class Workout(val session: Session, private val samples: Map<Metric, List<Sample>>) {
    data class Fact(val name: String, val value: String)

    val sport: Sport = samples[Metric.SPORT]?.firstOrNull()?.let { kind -> Sport.entries.find { it.id == kind.value.toInt() } } ?: Sport.OTHER

    fun readings(metric: Metric): List<Sample> = samples[metric].orEmpty()

    private val distance = total(readings(Metric.DISTANCE))

    /** Whether the average speed is distance divided by time, and not from speed readings. */
    val speedFromDistance = distance != null && session.end > session.start

    /** Only what was measured: nothing here stands for a missing value. */
    val facts: List<Fact> = buildList {
        fun put(name: String, value: Double?, text: (Double) -> String) { if (value != null) add(Fact(name, text(value))) }
        put("Distance", distance, sport::distance)
        val speed = if (speedFromDistance) distance!! / ((session.end - session.start) / 1000.0) else average(Metric.SPEED)
        put("Average ${sport.speedTitle}", speed, sport::speed)
        put("Average power", average(Metric.POWER)) { number(it) + " W" }
        put("Average cadence", average(Metric.CYCLING_CADENCE)) { number(it) + " rpm" }
        put("Average cadence", average(Metric.STEP_CADENCE)) { number(it) + " steps/min" }
        put("Elevation gained", total(readings(Metric.ELEVATION_GAINED))) { number(it) + " m" }
        put("Active calories", total(readings(Metric.ACTIVE_CALORIES))) { number(it) + " kcal" }
        put("Total calories", total(readings(Metric.TOTAL_CALORIES))) { number(it) + " kcal" }
    }

    private fun average(metric: Metric): Double? = readings(metric).ifEmpty { null }?.map { it.value }?.average()
}

/**
 * Adds up stretches of one source. Some apps write a total and its parts: what
 * lies inside a stretch that is already counted does not count again.
 */
fun total(stretches: List<Sample>): Double? {
    var until = Long.MIN_VALUE
    val counted = stretches.sortedWith(compareBy({ it.start }, { -it.end })).filter { (it.start >= until).also { counts -> if (counts) until = it.end } }
    return if (counted.isEmpty()) null else counted.sumOf { it.value }
}
