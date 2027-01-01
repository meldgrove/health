package io.github.meldgrove.health.core

import java.util.Locale
import kotlin.math.roundToInt

/**
 * The kinds of activity this app knows by name: all that Health Connect tells apart, and
 * kinds of strength training that only the person can choose.
 * [id] is what the database holds and never changes.
 */
enum class Sport(val id: Int, val title: String, private val pacePer: Int? = null, private val inMeters: Boolean = false) {
    OTHER(0, "Activity"),
    ROWING(1, "Rowing", 500, true),
    STRENGTH(2, "Strength training"),
    WALKING(3, "Walking", 1000),
    RUNNING(4, "Running", 1000),
    CYCLING(5, "Cycling"),
    HIKING(6, "Hiking", 1000),

    /** Only from earlier versions, which did not store where somebody swam. */
    SWIMMING(7, "Swimming", 100, true),
    YOGA(8, "Yoga"),
    ROWING_MACHINE(9, "Rowing machine", 500, true),
    TREADMILL(10, "Treadmill", 1000),
    INDOOR_CYCLING(11, "Indoor cycling"),
    POOL_SWIMMING(12, "Pool swimming", 100, true),
    OPEN_WATER_SWIMMING(13, "Open water swimming", 100, true),
    WEIGHTLIFTING(14, "Weightlifting"),

    INTERVAL_TRAINING(15, "Interval training (HIIT)"),
    ELLIPTICAL(16, "Elliptical"),
    STAIR_CLIMBING(17, "Stair climbing"),
    STAIR_MACHINE(18, "Stair machine"),
    CALISTHENICS(19, "Calisthenics"),
    BOOT_CAMP(20, "Boot camp"),
    EXERCISE_CLASS(21, "Exercise class"),
    STRETCHING(22, "Stretching"),
    GYMNASTICS(23, "Gymnastics"),
    PILATES(24, "Pilates"),
    DANCING(25, "Dancing"),
    GUIDED_BREATHING(26, "Guided breathing"),
    WHEELCHAIR(27, "Wheelchair"),

    SOCCER(28, "Soccer"),
    BASKETBALL(29, "Basketball"),
    VOLLEYBALL(30, "Volleyball"),
    HANDBALL(31, "Handball"),
    RUGBY(32, "Rugby"),
    AMERICAN_FOOTBALL(33, "American football"),
    AUSTRALIAN_FOOTBALL(34, "Australian football"),
    BASEBALL(35, "Baseball"),
    SOFTBALL(36, "Softball"),
    CRICKET(37, "Cricket"),
    ICE_HOCKEY(38, "Ice hockey"),
    ROLLER_HOCKEY(39, "Roller hockey"),
    WATER_POLO(40, "Water polo"),
    FRISBEE(41, "Frisbee"),

    TENNIS(42, "Tennis"),
    TABLE_TENNIS(43, "Table tennis"),
    BADMINTON(44, "Badminton"),
    SQUASH(45, "Squash"),
    RACQUETBALL(46, "Racquetball"),

    BOXING(47, "Boxing"),
    MARTIAL_ARTS(48, "Martial arts"),
    FENCING(49, "Fencing"),

    PADDLING(50, "Paddling"),
    SAILING(51, "Sailing"),
    SURFING(52, "Surfing"),
    SCUBA_DIVING(53, "Scuba diving"),

    SKIING(54, "Skiing"),
    SNOWBOARDING(55, "Snowboarding"),
    SNOWSHOEING(56, "Snowshoeing", 1000),
    ICE_SKATING(57, "Ice skating"),
    SKATING(58, "Skating"),

    ROCK_CLIMBING(59, "Rock climbing"),
    GOLF(60, "Golf"),
    PARAGLIDING(61, "Paragliding"),

    BODYBUILDING(62, "Bodybuilding"),
    POWERLIFTING(63, "Powerlifting"),
    FUNCTIONAL_TRAINING(64, "Functional training");

    val speedTitle get() = if (pacePer == null) "speed" else "pace"

    /** From meters per second: "2:05 /500 m", or "24.3 km/h" where nobody counts in pace. */
    fun speed(value: Double): String {
        if (pacePer == null) return number(value * 3.6, 1) + " km/h"
        // Slower than an hour per kilometer no pace is easy to read.
        if (value < 1 / 3.6) return if (value * 3.6 < .05) "standing" else number(value * 3.6, 1) + " km/h"
        val seconds = (pacePer / value).roundToInt()
        return "%d:%02d /%s".format(Locale.ENGLISH, seconds / 60, seconds % 60, if (pacePer == 1000) "km" else "$pacePer m")
    }

    fun distance(meters: Double): String = if (inMeters || meters < 1000) number(meters) + " m" else number(meters / 1000, 2) + " km"

    companion object {
        val OF_STRENGTH = listOf(STRENGTH, BODYBUILDING, POWERLIFTING, WEIGHTLIFTING, FUNCTIONAL_TRAINING)

        /** All that can be chosen: strength first, then by name. */
        val CHOICES = OF_STRENGTH + (entries - OF_STRENGTH - OTHER - SWIMMING).sortedBy { it.title }

        /** What the person can choose from, by what the source says. Where that says enough, nothing. */
        fun choices(own: Sport): List<Sport> = when (own) {
            OTHER -> CHOICES
            in OF_STRENGTH -> OF_STRENGTH
            else -> emptyList()
        }
    }
}

/** What belongs together and is only shown from one source. */
enum class Detail(val title: String, val metrics: List<Metric>) {
    DISTANCE("distance", listOf(Metric.DISTANCE, Metric.SPEED)),
    POWER("power", listOf(Metric.POWER)),
    CADENCE("cadence", listOf(Metric.CYCLING_CADENCE, Metric.STEP_CADENCE)),
    ELEVATION("elevation", listOf(Metric.ELEVATION_GAINED)),
    CALORIES("calories", listOf(Metric.ACTIVE_CALORIES, Metric.TOTAL_CALORIES));

    companion object {
        fun of(metric: Metric) = entries.first { metric in it.metrics }
    }
}

/** What one source measured during an activity, besides heart rate. */
class Workout(val source: String, val session: Session, private val samples: Map<Metric, List<Sample>>, chosen: Sport? = null) {
    data class Fact(val detail: Detail, val name: String, val value: String)

    /** What the source says it was. */
    val own: Sport = samples[Metric.SPORT]?.firstOrNull()?.let { kind -> Sport.entries.find { it.id == kind.value.toInt() } } ?: Sport.OTHER

    /** What it counts as: a run counts in pace, also if only the person says that it was one. */
    val sport: Sport = chosen ?: own

    /** The same, in the units of another sport. */
    fun of(sport: Sport) = Workout(source, session, samples, sport)

    val details: Set<Detail> = Detail.entries.filterTo(mutableSetOf()) { detail -> detail.metrics.any { !samples[it].isNullOrEmpty() } }

    fun readings(metric: Metric): List<Sample> = samples[metric].orEmpty()

    private val stretches = counted(readings(Metric.DISTANCE))
    private val distance = sum(stretches)

    /** For so long the distance was measured, if that is less than two thirds of the time. */
    val distanceTime: Long? = stretches.sumOf { it.end - it.start }.takeIf { it > 0 && it * 3 < (session.end - session.start) * 2 }

    /** Whether the average speed is distance divided by time, and not from speed readings. */
    val speedFromDistance = distance != null && session.end > session.start

    /** Only what was measured: nothing here stands for a missing value. */
    val facts: List<Fact> = buildList {
        fun put(detail: Detail, name: String, value: Double?, text: (Double) -> String) { if (value != null) add(Fact(detail, name, text(value))) }
        put(Detail.DISTANCE, "Distance", distance, sport::distance)
        val speed = if (speedFromDistance) distance!! / ((distanceTime ?: (session.end - session.start)) / 1000.0) else average(Metric.SPEED)
        put(Detail.DISTANCE, "Average ${sport.speedTitle}", speed, sport::speed)
        put(Detail.POWER, "Average power", average(Metric.POWER)) { number(it) + " W" }
        put(Detail.CADENCE, "Average cadence", average(Metric.CYCLING_CADENCE)) { number(it) + " rpm" }
        put(Detail.CADENCE, "Average cadence", average(Metric.STEP_CADENCE)) { number(it) + " steps/min" }
        put(Detail.ELEVATION, "Elevation gained", total(readings(Metric.ELEVATION_GAINED))) { number(it) + " m" }
        put(Detail.CALORIES, "Active calories", total(readings(Metric.ACTIVE_CALORIES))) { number(it) + " kcal" }
        put(Detail.CALORIES, "Total calories", total(readings(Metric.TOTAL_CALORIES))) { number(it) + " kcal" }
    }

    private fun average(metric: Metric): Double? = average(readings(metric), session.end, REST)
}

/** An activity as its [lead] measured it. What that did not measure comes from the first of the others that did. */
class Combined(val lead: Workout, others: List<Workout> = emptyList()) {
    private val from: Map<Detail, Workout> = buildMap {
        for (it in listOf(lead) + others.map { it.of(lead.sport) }) for (detail in it.details) putIfAbsent(detail, it)
    }

    val session get() = lead.session
    val sport get() = lead.sport
    val facts: List<Workout.Fact> = Detail.entries.flatMap { detail -> from[detail]?.facts.orEmpty().filter { it.detail == detail } }
    val speedFromDistance get() = from[Detail.DISTANCE]?.speedFromDistance == true

    /** See [Workout.distanceTime]. */
    val distanceTime: Long? get() = from[Detail.DISTANCE]?.distanceTime

    /** The time that speed is over, if another recording measured the distance and took longer or shorter. */
    val speedTime: Long? = from[Detail.DISTANCE]?.session?.let { it.end - it.start }?.takeIf { it != session.end - session.start }

    /** Within the time of the lead, because all curves have the same axis. */
    fun readings(metric: Metric): List<Sample> = from[Detail.of(metric)]?.readings(metric).orEmpty().filter { it.start >= session.start && it.start <= session.end }

    /** What other sources measured. */
    val borrowed: Map<String, List<Detail>> = from.entries.filter { it.value.source != lead.source }.groupBy({ it.value.source }, { it.key })
}

/**
 * What each stretch of one source adds. Some apps write a total and its parts: what lies inside a stretch
 * that is already counted does not count again, and of one that lasts longer only the rest does.
 */
class Uncounted {
    private var until = Long.MIN_VALUE

    /** What is new in the next one. They have to come in the order in which they begin, the longest first. */
    fun of(next: Sample): Sample? {
        val from = maxOf(next.start, until)
        if (next.start < until && next.end <= until) return null
        until = next.end
        return if (from == next.start) next else next.copy(start = from, value = next.value * (next.end - from) / (next.end - next.start))
    }
}

/** The [stretches] of one source, without what would count twice. */
fun counted(stretches: List<Sample>): List<Sample> = Uncounted().let { new -> stretches.sortedWith(compareBy({ it.start }, { -it.end })).mapNotNull(new::of) }

/** Adds up stretches of one source. Null without any. */
fun total(stretches: List<Sample>): Double? = sum(counted(stretches))

private fun sum(stretches: List<Sample>): Double? = if (stretches.isEmpty()) null else stretches.sumOf { it.value }
