package io.github.meldgrove.health.core

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * A value that has moved over months. [weeks]: the middle of each, null with too few values.
 * [before] and [now]: the middle of the first and the last four weeks.
 */
data class Change(val measure: Measure, val weeks: List<Week>, val before: Double, val now: Double, val strength: Double) {
    data class Week(val from: LocalDate, val value: Double?)

    val since: LocalDate get() = weeks.first().from
    val difference get() = measure.difference(now, before)
    val meaning get() = measure.meaning(if (now > before) State.ABOVE else State.BELOW)

    companion object {
        /** Half a year at most, and less than three months says little. */
        private const val WEEKS = 26
        private const val ENOUGH = 12

        /** So many weeks at each end are compared. */
        private const val ENDS = 4

        /** In a week, so many values are needed, or one of what hardly changes from day to day. */
        private const val IN_WEEK = 4

        /** Lower than for a [Finding], because weeks that resemble each other are harder to tell from a change. */
        private const val CHANCE = .025

        private val MEASURES = listOf(Measure.RESTING, Measure.HRV, Measure.SLEEP, Measure.STEPS, Measure.WEIGHT)

        /** What has clearly gone up or down, as far back as the newest device measures. */
        fun of(values: Map<Measure, Map<LocalDate, DayValue>>, today: LocalDate): List<Change> {
            val all = MEASURES.mapNotNull { measure -> rows(measure, values[measure].orEmpty(), today) }
            return all.filter { (_, weeks) -> chance(weeks.map { it.value }) <= CHANCE / all.size }.mapNotNull { (measure, weeks, days) ->
                fun side(from: LocalDate) = days.filterKeys { it >= from && it < from.plusDays(7L * ENDS) }.values.toList()
                val (first, last) = side(weeks.first().from) to side(weeks.last().from.minusDays(7L * (ENDS - 1)))
                val before = median(first)
                val now = median(last)
                // The ends have to say the same as all weeks together, and visibly so.
                if (before == null || now == null || (now - before).sign != rise(weeks.map { it.value }).sign || measure.text(now) == measure.text(before)) null
                else Change(measure, weeks, before, now, abs(last.sumOf { a -> first.sumOf { b -> (a - b).sign } }) / (first.size * last.size))
            }
        }

        private fun rows(measure: Measure, values: Map<LocalDate, DayValue>, today: LocalDate): Triple<Measure, List<Week>, Map<LocalDate, Double>>? {
            // A day that is not over would pull the last week down.
            val end = if (measure.running) today.minusDays(1) else today
            val source = values.values.filter { it.day <= end }.maxByOrNull { it.day }?.source
            val own = values.values.filter { it.source == source && it.day <= end }.associate { it.day to it.value }
            val weeks = (WEEKS - 1 downTo 0).map { ago ->
                val from = end.minusDays(7L * ago + 6)
                val week = (0L..6).mapNotNull { own[from.plusDays(it)] }
                Week(from, if (week.size < if (measure.lasting) 1 else IN_WEEK) null else median(week))
            }.dropWhile { it.value == null }
            val there = weeks.count { it.value != null }
            return if (there < ENOUGH || there < weeks.size * .75 || weeks.takeLast(2).all { it.value == null }) null else Triple(measure, weeks, own)
        }

        private fun pairs(weeks: List<Double?>) = weeks.indices.flatMap { i -> (i + 1..weeks.lastIndex).map { i to it } }.filter { (a, b) -> weeks[a] != null && weeks[b] != null }

        /** How many pairs of weeks go up, less those that go down. */
        private fun rise(weeks: List<Double?>): Double = pairs(weeks).sumOf { (a, b) -> (weeks[b]!! - weeks[a]!!).sign }

        /** How often weeks without any direction would go up or down this much (Mann and Kendall), wider if a week resembles the one before. */
        private fun chance(weeks: List<Double?>): Double {
            val slope = median(pairs(weeks).map { (a, b) -> (weeks[b]!! - weeks[a]!!) / (b - a) })!!
            val flat = weeks.mapIndexed { i, it -> it?.let { it - slope * i } }
            val middle = flat.filterNotNull().average()
            val all = flat.filterNotNull().sumOf { (it - middle) * (it - middle) }
            val alike = if (all == 0.0) 0.0 else flat.zipWithNext { a, b -> if (a == null || b == null) 0.0 else (a - middle) * (b - middle) }.sum() / all
            val n = flat.count { it != null }.toDouble()
            val width = sqrt(n * (n - 1) * (2 * n + 5) / 18 * (1 + 2 * (1 - 1 / n) * alike).coerceAtLeast(1.0))
            return (2 * below(-(abs(rise(weeks)) - 1) / width)).coerceAtMost(1.0)
        }
    }
}
