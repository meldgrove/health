package io.github.meldgrove.health.core

import java.time.LocalDate
import kotlin.math.roundToLong

/** The same value on two kinds of days. Shows what goes along with what, never why. */
data class Connection(val measure: Measure, val first: Side, val second: Side) {
    data class Side(val name: String, val values: List<Double>) {
        val middle: Double? get() = median(values)
    }

    /** Whether each side has enough days to be shown at all. */
    val enough get() = minOf(first.values.size, second.values.size) >= ENOUGH

    /** Whether one side has so few days that chance decides much. */
    val few get() = minOf(first.values.size, second.values.size) < FEW

    companion object {
        const val DAYS = 90L
        const val ENOUGH = 5
        const val FEW = 10

        /**
         * The last [DAYS] days up to [today]. Times and lengths are split at the
         * person's own middle, so both sides get about the same number of days.
         * [unusual]: nights that count on no side, because what made them so is not in the data.
         */
        fun of(values: Map<Measure, Map<LocalDate, Double>>, today: LocalDate, unusual: Set<LocalDate> = emptySet()): List<Connection> {
            val days = (0 until DAYS).map(today::minusDays) - unusual
            fun split(measure: Measure, kind: (LocalDate) -> Boolean?, first: String, second: String): Connection {
                val sides = days.mapNotNull { day -> kind(day)?.let { side -> values[measure]?.get(day)?.let { side to it } } }.groupBy({ it.first }, { it.second })
                return Connection(measure, Side(first, sides[true].orEmpty()), Side(second, sides[false].orEmpty()))
            }
            fun middle(measure: Measure): Double? = median(days.mapNotNull { values[measure]?.get(it) })?.let { (it / MINUTE).roundToLong() * MINUTE.toDouble() }

            val asleep = middle(Measure.FELL_ASLEEP)
            val length = middle(Measure.SLEEP)
            return listOf(
                split(Measure.SLEEP, { values[Measure.ACTIVITIES].orEmpty().containsKey(it.minusDays(1)) }, "Nights after an activity", "Other nights"),
                split(
                    Measure.HRV, { day -> asleep?.let { limit -> values[Measure.FELL_ASLEEP]?.get(day)?.let { it >= limit } } },
                    asleep?.let { "Asleep from ${Measure.FELL_ASLEEP.text(it)} on" } ?: "Asleep later", "Asleep earlier",
                ),
                split(
                    Measure.RESTING, { day -> length?.let { limit -> values[Measure.SLEEP]?.get(day)?.let { it < limit } } },
                    length?.let { "Nights under ${Measure.SLEEP.text(it)}" } ?: "Shorter nights", "Longer nights",
                ),
            )
        }
    }
}

fun median(values: List<Double>): Double? =
    if (values.isEmpty()) null else values.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }
