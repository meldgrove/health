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

/** What a trend or a row shows: sleep, or one of the metrics. Sleep is counted in milliseconds. */
enum class Measure(val title: String, val metric: Metric?, private val unit: String, private val digits: Int) {
    SLEEP("Sleep", null, "", 0),
    HRV("HRV", Metric.HRV, " ms", 0),
    RESTING("Resting heart rate", Metric.RESTING_HEART_RATE, " bpm", 0),
    STEPS("Steps", Metric.STEPS, "", 0),
    WEIGHT("Weight", Metric.WEIGHT, " kg", 1),
    BODY_FAT("Body fat", Metric.BODY_FAT, " %", 1),
    MUSCLE("Muscle", Metric.MUSCLE, " %", 1);

    fun text(value: Double): String = if (this == SLEEP) time(value.toLong()) else number(value, digits) + unit

    /** Without the unit, for "6:51 to 7:42" under a value. */
    fun short(value: Double): String = when (this) {
        SLEEP -> (value / MINUTE).roundToLong().let { "%d:%02d".format(Locale.ENGLISH, it / 60, it % 60) }
        STEPS -> if (value >= 1000) number(value / 1000, 1) + "k" else number(value)
        else -> number(value, digits)
    }

    /** "6:51 to 7:42", or one value if both ends look the same. */
    fun range(usual: Usual): String = listOf(short(usual.low), short(usual.high)).distinct().joinToString(" to ")

    fun change(value: Double, before: String): String {
        val amount = if (this == SLEEP) time(abs(value).toLong()) else number(abs(value), digits)
        val none = if (this == SLEEP) "0 min" else number(0.0, digits)
        return if (amount == none) "same as $before" else "${if (value > 0) "+" else "−"}$amount vs. $before"
    }
}

fun records(count: Int): String = if (count == 1) "1 value" else "%,d values".format(Locale.ENGLISH, count)
