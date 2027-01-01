package io.github.meldgrove.health.core

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToLong

/** "7 h 12 min" from milliseconds. */
fun time(millis: Long): String {
    val minutes = (millis + MINUTE / 2) / MINUTE
    return if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
}

/** Rounded as it is shown. */
private fun decimal(value: Double, digits: Int): BigDecimal = BigDecimal.valueOf(value).setScale(digits, RoundingMode.HALF_UP)

fun number(value: Double, digits: Int = 0): String = "%,.${digits}f".format(Locale.ENGLISH, decimal(value, digits))

/** "+0.3", "−0.3" or "0.0". */
private fun signed(value: Double, digits: Int): String {
    val amount = number(abs(value), digits)
    return if (amount == number(0.0, digits)) amount else (if (value > 0) "+" else "−") + amount
}

/** Where a value stands on the page with all data. */
enum class Group(val title: String) {
    SCORES("Scores"), SLEEP("Sleep"), HEART("Heart"), MOVEMENT("Movement"), BODY("Body");

    val measures get() = Measure.entries.filter { it.group == this }
}

/** How a value is counted. [TIME] is in milliseconds, [CLOCK] in milliseconds from midnight, negative before it. */
enum class Kind { NUMBER, TIME, CLOCK }

/** What a difference from usual mostly stands for. [OPEN]: neither, or it depends on the person. */
enum class Meaning { GOOD, BAD, OPEN }

/**
 * Every value the screens show, one per day. The [main] ones can stand under
 * "differs from usual"; the parts of a night only do so on its own page. The
 * names are stored for the tiles on Today and never change. An [optional] one is
 * left out until its first value arrives.
 */
enum class Measure(
    val title: String, val group: Group, val metric: Metric?, val kind: Kind, private val unit: String, private val digits: Int,
    private val less: String, private val more: String, val main: Boolean = false, val optional: Boolean = false,
) {
    /** From 1 to 100, worked out by this app: see [Recovery], [SleepParts] and [EffortTimes]. */
    RECOVERY("Recovery", Group.SCORES, null, Kind.NUMBER, "", 0, "Lower", "Higher"),
    SLEEP_SCORE("Sleep score", Group.SCORES, null, Kind.NUMBER, "", 0, "Lower", "Higher"),
    EFFORT("Effort", Group.SCORES, null, Kind.NUMBER, "", 0, "Lower", "Higher"),
    SLEEP("Sleep", Group.SLEEP, null, Kind.TIME, "", 0, "Shorter", "Longer", true),
    FELL_ASLEEP("Fell asleep", Group.SLEEP, null, Kind.CLOCK, "", 0, "Earlier", "Later"),
    WOKE_UP("Woke up", Group.SLEEP, null, Kind.CLOCK, "", 0, "Earlier", "Later"),
    DEEP("Deep", Group.SLEEP, null, Kind.TIME, "", 0, "Less", "More"),
    REM("REM", Group.SLEEP, null, Kind.TIME, "", 0, "Less", "More"),
    LIGHT("Light", Group.SLEEP, null, Kind.TIME, "", 0, "Less", "More"),
    AWAKE("Awake", Group.SLEEP, null, Kind.TIME, "", 0, "Less", "More"),
    BREATHING("Breathing rate", Group.SLEEP, Metric.RESPIRATORY_RATE, Kind.NUMBER, " per min", 1, "Lower", "Higher", optional = true),
    OXYGEN("Blood oxygen", Group.SLEEP, Metric.OXYGEN_SATURATION, Kind.NUMBER, " %", 1, "Lower", "Higher", optional = true),

    /** The difference from [againstUsual], not a temperature. */
    SKIN("Skin temperature vs. usual", Group.SLEEP, Metric.SKIN_TEMPERATURE, Kind.NUMBER, " °C", 1, "Lower", "Higher", optional = true),
    HEART_RATE("Heart rate", Group.HEART, Metric.HEART_RATE, Kind.NUMBER, " bpm", 0, "Lower", "Higher"),
    RESTING("Resting heart rate", Group.HEART, Metric.RESTING_HEART_RATE, Kind.NUMBER, " bpm", 0, "Lower", "Higher", true),
    HRV("HRV (RMSSD)", Group.HEART, Metric.HRV, Kind.NUMBER, " ms", 0, "Lower", "Higher", true),
    HRV_SDNN("HRV (SDNN)", Group.HEART, Metric.HRV_SDNN, Kind.NUMBER, " ms", 0, "Lower", "Higher", optional = true),

    /** Two numbers, so it has no value of its own here: see [BloodPressure]. */
    BLOOD_PRESSURE("Blood pressure", Group.HEART, null, Kind.NUMBER, " mmHg", 0, "Lower", "Higher", optional = true),
    VO2_MAX("VO₂ max", Group.HEART, Metric.VO2_MAX, Kind.NUMBER, " ml/kg/min", 1, "Lower", "Higher", optional = true),
    STEPS("Steps", Group.MOVEMENT, Metric.STEPS, Kind.NUMBER, "", 0, "Fewer", "More", true),
    ACTIVITIES("Activities", Group.MOVEMENT, null, Kind.TIME, "", 0, "Less", "More"),
    MINDFULNESS("Mindfulness", Group.MOVEMENT, null, Kind.TIME, "", 0, "Less", "More", optional = true),
    WEIGHT("Weight", Group.BODY, Metric.WEIGHT, Kind.NUMBER, " kg", 1, "Lower", "Higher", true),
    WAIST("Waist", Group.BODY, Metric.WAIST, Kind.NUMBER, " cm", 1, "Smaller", "Larger", true, true),
    /** Where the formula for the body fat of women needs it. [WAIST] is measured at the navel, so the two never share a type. */
    NARROW_WAIST("Narrowest waist", Group.BODY, Metric.NARROW_WAIST, Kind.NUMBER, " cm", 1, "Smaller", "Larger", optional = true),
    CHEST("Chest", Group.BODY, Metric.CHEST, Kind.NUMBER, " cm", 1, "Smaller", "Larger", optional = true),
    HIPS("Hips", Group.BODY, Metric.HIPS, Kind.NUMBER, " cm", 1, "Smaller", "Larger", optional = true),
    NECK("Neck", Group.BODY, Metric.NECK, Kind.NUMBER, " cm", 1, "Smaller", "Larger", optional = true),
    RIGHT_UPPER_ARM("Right upper arm", Group.BODY, Metric.RIGHT_UPPER_ARM, Kind.NUMBER, " cm", 1, "Smaller", "Larger", optional = true),
    LEFT_UPPER_ARM("Left upper arm", Group.BODY, Metric.LEFT_UPPER_ARM, Kind.NUMBER, " cm", 1, "Smaller", "Larger", optional = true),
    RIGHT_THIGH("Right thigh", Group.BODY, Metric.RIGHT_THIGH, Kind.NUMBER, " cm", 1, "Smaller", "Larger", optional = true),
    LEFT_THIGH("Left thigh", Group.BODY, Metric.LEFT_THIGH, Kind.NUMBER, " cm", 1, "Smaller", "Larger", optional = true),

    /** Worked out by this app: see [Shape]. */
    WAIST_TO_HEIGHT("Waist to height", Group.BODY, null, Kind.NUMBER, "", 2, "Lower", "Higher", optional = true),
    BODY_FAT_ESTIMATE("Body fat estimate", Group.BODY, null, Kind.NUMBER, " %", 1, "Lower", "Higher", optional = true),

    /** Most scales only estimate these two from weight, height and age, so they are not [main]. */
    BODY_FAT("Body fat", Group.BODY, Metric.BODY_FAT, Kind.NUMBER, " %", 1, "Lower", "Higher", optional = true),
    MUSCLE("Muscle", Group.BODY, Metric.MUSCLE, Kind.NUMBER, " %", 1, "Lower", "Higher", optional = true);

    /** Inside a sentence: "HRV", but "sleep". */
    val inText get() = if (title[1].isUpperCase()) title else title.replaceFirstChar(Char::lowercase)

    /** The time of what somebody does on some days. A day without it is no value. */
    val sessions get() = this == ACTIVITIES || this == MINDFULNESS

    /** Hardly changes from one day to the next, so the newest value still tells something days later. */
    val lasting get() = group == Group.BODY

    /** Measured every day by what somebody wears, so a day without a value is a gap. The others come now and then. */
    val daily get() = !lasting && !sessions && this != BLOOD_PRESSURE && this != VO2_MAX

    /** Worked out from what was measured with a tape, so it never looks like a measured one. */
    val fromTape get() = this == WAIST_TO_HEIGHT || this == BODY_FAT_ESTIMATE

    /** Measured with a tape or worked out from it, about once a week or less. */
    val tape get() = unit == " cm" || fromTape

    /** So many values a period and the one before need to be compared. */
    fun enough(period: Period): Int = if (tape) 1 else period.days / 4

    /** Grows until midnight, so today is not over yet. */
    val running get() = this == STEPS || this == EFFORT || this == HEART_RATE || sessions

    /**
     * Whether today can stand next to the usual range. The average heart rate
     * of half a day says nothing, and neither do sessions before the day is over.
     */
    val comparable get() = this != HEART_RATE && this != BLOOD_PRESSURE && !sessions

    fun text(value: Double): String = when (kind) {
        Kind.TIME -> time(value.toLong())
        Kind.CLOCK -> onClock(value)
        Kind.NUMBER -> short(value, digits) + unit
    }

    /** Without the unit, for "6:51 to 7:42" under a value. */
    fun short(value: Double): String = when {
        kind == Kind.TIME -> (value / MINUTE).roundToLong().let { "%d:%02d".format(Locale.ENGLISH, it / 60, it % 60) }
        kind == Kind.CLOCK -> onClock(value)
        inThousands(value) -> number(value / 1000, 1) + "k"
        else -> short(value, digits)
    }

    private fun short(value: Double, digits: Int) = if (this == SKIN) signed(value, digits) else number(value, digits)

    private fun inThousands(value: Double) = this == STEPS && decimal(value, 0).toInt() >= 1000

    /** The smallest difference that can be seen in [short]. */
    internal fun unit(value: Double): Double = when {
        kind != Kind.NUMBER -> MINUTE.toDouble()
        inThousands(value) -> 100.0
        digits == 2 -> .01
        digits == 1 -> .1
        else -> 1.0
    }

    /** As it is shown, so that a value never differs from a range that looks the same. */
    internal fun rounded(value: Double): Double = when {
        kind != Kind.NUMBER -> (value / MINUTE).roundToLong().toDouble()
        inThousands(value) -> decimal(value / 1000, 1).toDouble() * 1000
        else -> decimal(value, digits).toDouble()
    }

    /**
     * The ends of a chart's scale, with some air around the values. A score never goes below 1
     * or above 100: next to a line at 0, a low one would look like none.
     */
    fun scale(values: List<Double>): Pair<Double, Double> {
        val air = (values.max() - values.min()).takeIf { it > 0 }?.let { it * .06 } ?: if (digits == 2) .1 else 1.0
        val ends = values.min() - air to values.max() + air
        return if (group == Group.SCORES) maxOf(ends.first, 1.0) to minOf(ends.second, 100.0) else ends
    }

    /** Round values between two others, at most three, and never so close that two look the same. */
    fun ticks(low: Double, high: Double): List<Double> {
        val unit = if (kind == Kind.NUMBER) 1.0 else MINUTE.toDouble()
        val steps = if (kind == Kind.NUMBER) listOf(.01, .02, .05, .1, .2, .5, 1.0, 2.0, 5.0, 10.0, 20.0, 50.0, 100.0, 200.0, 500.0, 1000.0, 2000.0, 5000.0, 10_000.0)
        else listOf(1.0, 2.0, 5.0, 10.0, 15.0, 30.0, 60.0, 120.0, 240.0, 480.0)
        val step = (steps.find { (high - low) / (it * unit) <= 3 && it * unit >= unit(high) } ?: steps.last()) * unit
        return generateSequence(ceil(low / step) * step) { it + step }.takeWhile { it <= high }.toList()
    }

    /** "6:51 to 7:42", or one value if both ends look the same. */
    fun range(usual: Usual): String = listOf(short(usual.low), short(usual.high)).distinct().joinToString(" to ")

    /** "Shorter than usual". */
    fun word(state: State): String = when (state) {
        State.BELOW -> "$less than usual"
        State.USUAL -> "As usual"
        State.ABOVE -> "$more than usual"
    }

    /**
     * Whether a value on this side of the usual range is mostly good or bad.
     * Weight and body fat depend on what somebody wants, times on their day, and
     * skin temperature on the room and the menstrual cycle.
     */
    fun meaning(state: State): Meaning = if (state == State.USUAL) Meaning.OPEN else when (this) {
        RECOVERY, SLEEP_SCORE, SLEEP, DEEP, REM, OXYGEN, HRV, HRV_SDNN, VO2_MAX, STEPS, MUSCLE -> if (state == State.ABOVE) Meaning.GOOD else Meaning.BAD
        AWAKE, RESTING -> if (state == State.ABOVE) Meaning.BAD else Meaning.GOOD
        // Faster can come from an illness or strain; slower says little.
        BREATHING -> if (state == State.ABOVE) Meaning.BAD else Meaning.OPEN
        else -> Meaning.OPEN
    }

    /** "+5 min", or null if both look the same. */
    fun change(value: Double): String? {
        val amount = if (kind == Kind.NUMBER) number(abs(value), digits) else time(abs(value).toLong())
        val none = if (kind == Kind.NUMBER) number(0.0, digits) else "0 min"
        return if (amount == none) null else "${if (value > 0) "+" else "−"}$amount"
    }

    /** "47 min longer": how far [value] is from [other], as both are shown, so that the three numbers fit together. */
    fun difference(value: Double, other: Double): String {
        fun shown(it: Double) = if (kind == Kind.NUMBER) decimal(it, digits).toDouble() else rounded(it)
        val off = shown(value) - shown(other)
        return (if (kind == Kind.NUMBER) number(abs(off), digits) + unit else time((abs(off) * MINUTE).toLong())) + " " + (if (off > 0) more else less).lowercase()
    }

    fun change(value: Double, before: String): String = change(value)?.let { "$it vs. $before" } ?: "same as $before"
}

private fun onClock(value: Double): String =
    Math.floorMod((value / MINUTE).roundToLong(), 24 * 60L).let { "%02d:%02d".format(Locale.ENGLISH, it / 60, it % 60) }

/** "sleep, HRV and steps". */
fun listed(names: List<String>): String = if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString() + " and " + names.last()

fun records(count: Int): String = if (count == 1) "1 value" else "%,d values".format(Locale.ENGLISH, count)
