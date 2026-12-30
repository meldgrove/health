package io.github.meldgrove.health.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/** "7 h 12 min" from milliseconds. */
fun time(millis: Long): String {
    val minutes = (millis + MINUTE / 2) / MINUTE
    return if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
}

fun number(value: Double, digits: Int = 0): String = "%,.${digits}f".format(Locale.ENGLISH, value)

private const val MINUS = "−"

/** "+0.3", "−0.3" or "0.0". */
private fun signed(value: Double, digits: Int): String {
    val amount = number(abs(value), digits)
    return if (amount == number(0.0, digits)) amount else (if (value > 0) "+" else MINUS) + amount
}

/**
 * What a trend or a row shows: a time, or one of the metrics. Times are in
 * milliseconds. An [optional] one is left out until its first value arrives.
 */
enum class Measure(val title: String, val metric: Metric?, private val unit: String, private val digits: Int, val optional: Boolean = false) {
    SLEEP("Sleep", null, "", 0),
    HRV("HRV (RMSSD)", Metric.HRV, " ms", 0),
    HRV_SDNN("HRV (SDNN)", Metric.HRV_SDNN, " ms", 0, true),
    RESTING("Resting heart rate", Metric.RESTING_HEART_RATE, " bpm", 0),
    BREATHING("Breathing rate", Metric.RESPIRATORY_RATE, " per min", 1, true),
    OXYGEN("Blood oxygen", Metric.OXYGEN_SATURATION, " %", 1, true),

    /** The difference from [againstUsual], not a temperature. */
    SKIN("Skin temperature", Metric.SKIN_TEMPERATURE, " °C", 1, true),
    VO2_MAX("VO₂ max", Metric.VO2_MAX, " ml/kg/min", 1, true),
    STEPS("Steps", Metric.STEPS, "", 0),
    MINDFULNESS("Mindfulness", null, "", 0, true),
    WEIGHT("Weight", Metric.WEIGHT, " kg", 1),
    BODY_FAT("Body fat", Metric.BODY_FAT, " %", 1),
    MUSCLE("Muscle", Metric.MUSCLE, " %", 1);

    private val isTime get() = metric == null

    /** Grows during the day, so today is not over yet. */
    val adds get() = this == STEPS || this == MINDFULNESS

    fun text(value: Double): String = when {
        isTime -> time(value.toLong())
        this == SKIN -> signed(value, digits) + unit
        else -> number(value, digits) + unit
    }

    /** Without the unit, for "6:51 to 7:42" under a value. */
    fun short(value: Double): String = when {
        isTime -> (value / MINUTE).roundToLong().let { "%d:%02d".format(Locale.ENGLISH, it / 60, it % 60) }
        this == STEPS -> if (value >= 1000) number(value / 1000, 1) + "k" else number(value)
        this == SKIN -> signed(value, digits)
        else -> number(value, digits)
    }

    /** "6:51 to 7:42", or one value if both ends look the same. */
    fun range(usual: Usual): String = listOf(short(usual.low), short(usual.high)).distinct().joinToString(" to ")

    fun change(value: Double, before: String): String {
        val amount = if (isTime) time(abs(value).toLong()) else number(abs(value), digits)
        val none = if (isTime) "0 min" else number(0.0, digits)
        return if (amount == none) "same as $before" else "${if (value > 0) "+" else MINUS}$amount vs. $before"
    }
}

fun records(count: Int): String = if (count == 1) "1 value" else "%,d values".format(Locale.ENGLISH, count)
