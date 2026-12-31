package io.github.meldgrove.health.core

/** Something measured as one number at one time. [id] is what the database holds and never changes. */
enum class Metric(val id: Int, val title: String) {
    STEPS(1, "Steps"),
    HEART_RATE(2, "Heart rate"),
    RESTING_HEART_RATE(3, "Resting heart rate"),

    /** HRV as RMSSD, which Health Connect has. It can't be compared with [HRV_SDNN], so the two never share a type. */
    HRV(4, "HRV (RMSSD)"),
    WEIGHT(5, "Weight"),
    BODY_FAT(6, "Body fat"),
    MUSCLE(7, "Muscle"),

    /** HRV as SDNN. Health Connect has no type for it; it can only come from an import. */
    HRV_SDNN(8, "HRV (SDNN)"),
    RESPIRATORY_RATE(9, "Breathing rate"),

    /** In °C as measured on the skin. What the screens show is worked out from it: see [againstUsual]. */
    SKIN_TEMPERATURE(10, "Skin temperature"),
    OXYGEN_SATURATION(11, "Blood oxygen"),
    VO2_MAX(12, "VO₂ max"),

    /** Upper and lower blood pressure in mmHg. Only shown together: see [BloodPressure]. */
    SYSTOLIC(13, "Blood pressure, upper"),
    DIASTOLIC(14, "Blood pressure, lower"),

    // From here on for activities, in m, m/s, W, turns or steps per minute, and kcal.
    DISTANCE(15, "Distance"),
    SPEED(16, "Speed"),
    POWER(17, "Power"),
    CYCLING_CADENCE(18, "Cycling cadence"),
    STEP_CADENCE(19, "Step cadence"),
    ELEVATION_GAINED(20, "Elevation gained"),
    ACTIVE_CALORIES(21, "Active calories"),
    TOTAL_CALORIES(22, "Total calories"),

    /** What kind of activity it was, as the id of a [Sport]. */
    SPORT(23, "Sport"),

    // Measured with a tape and typed in, in cm. Each side is its own type: see [Site].
    WAIST(24, "Waist"),
    CHEST(25, "Chest"),
    HIPS(26, "Hips"),
    RIGHT_UPPER_ARM(27, "Right upper arm"),
    LEFT_UPPER_ARM(28, "Left upper arm"),
    RIGHT_THIGH(29, "Right thigh"),
    LEFT_THIGH(30, "Left thigh"),
}

/** Something with a beginning, an end and parts. */
enum class SessionType(val id: Int, val title: String) { SLEEP(1, "Sleep"), ACTIVITY(2, "Activities"), MINDFULNESS(3, "Mindfulness") }

/** Times are milliseconds since 1970 (UTC). [offset] is the time zone at that moment, in seconds. */
data class Sample(val metric: Metric, val start: Long, val end: Long, val offset: Int, val value: Double)

data class Session(
    val type: SessionType,
    val start: Long,
    val end: Long,
    val offset: Int,
    val title: String = "",
    val stages: List<Stage> = emptyList(),
)

enum class StageKind(val code: Char, val title: String) {
    AWAKE('A', "Awake"), REM('R', "REM"), LIGHT('L', "Light"), DEEP('D', "Deep"),

    /** Asleep, but the source does not say how deep. */
    ASLEEP('S', "Asleep"),
}

data class Stage(val kind: StageKind, val start: Long, val end: Long) {
    val length get() = end - start
}

/** One record as its source delivered it. [recordId] is the source's own id. */
data class Record(val source: String, val recordId: String, val samples: List<Sample> = emptyList(), val sessions: List<Session> = emptyList())

/** Stages as text for the database, relative to the session's start: "L0-1800,D1800-3600" in seconds. */
fun List<Stage>.encode(start: Long): String =
    joinToString(",") { "${it.kind.code}${(it.start - start) / 1000}-${(it.end - start) / 1000}" }

fun decodeStages(text: String, start: Long): List<Stage> = text.split(',').filter { it.isNotEmpty() }.mapNotNull { part ->
    val kind = StageKind.entries.find { it.code == part[0] }
    val (from, to) = part.drop(1).split('-').map { it.toLong() }
    kind?.let { Stage(it, start + from * 1000, start + to * 1000) }
}

/** What the person has typed into this app. The same for every build of it. */
const val TYPED = "io.github.meldgrove.health"
const val OPEN_SCALE = "com.health.openscale"
const val GADGETBRIDGE = "nodomain.freeyourgadget.gadgetbridge"

/**
 * Two sources can measure the same thing. Their values are never added up: per
 * day, the first source in this order that has values wins. Sources that are
 * not listed follow by name, so the choice does not change between two reads.
 */
fun rank(source: String): String = when {
    source == TYPED -> "0"
    source.startsWith(OPEN_SCALE) -> "1"
    source == GADGETBRIDGE -> "2"
    else -> "3$source"
}
