package io.github.meldgrove.health.core

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

/** What the answers about a day are compared with: the night after it, and how the person rated the morning. */
enum class Outcome(val title: String, val measure: Measure? = null, val rating: Rating? = null) {
    SLEEP("Sleep", Measure.SLEEP), HRV("HRV", Measure.HRV), RESTING("Resting heart rate", Measure.RESTING),
    FEELING("Your feeling", rating = Rating.FEELING), SLEEP_RATING("Your sleep rating", rating = Rating.SLEEP), READINESS("Your readiness", rating = Rating.READINESS);

    fun text(value: Double): String = measure?.text(value) ?: "${number(value, if (value % 1 == 0.0) 0 else 1)} of ${Rating.SCALE.last}"
}

/** One question of the journal. Shows what goes along with the answers, never why. */
data class Finding(val question: Question, val compared: List<Compared>) {
    /** [clear]: whether it can be told from chance. Null: too few nights to say. */
    data class Compared(val outcome: Outcome, val more: Connection.Side, val less: Connection.Side, val clear: Boolean?)

    val clear get() = compared.filter { it.clear == true }
    val unclear get() = compared.filter { it.clear == false }

    /** So many nights the smaller side has, where there are most. */
    val nights get() = compared.maxOfOrNull { minOf(it.more.values.size, it.less.values.size) } ?: 0

    companion object {
        /** Longer than for a [Connection], because both halves have to show the same. */
        const val DAYS = 180L

        /** So many nights each side needs, and in each half of these nights. */
        const val ENOUGH = 10
        private const val ENOUGH_IN_HALF = 3

        /** How likely chance may make even one of all differences look clear. */
        private const val CHANCE = .05

        /** Up to so many nights on the smaller side chance is counted, not estimated. */
        private const val COUNTED = 30

        /** [likely]: how often chance alone makes such a difference. Null with too few nights. */
        private class Test(val question: Question, val outcome: Outcome, val more: Connection.Side, val less: Connection.Side, val likely: Double?, val same: Boolean)

        /** Every question that was answered in the last [DAYS] days up to [today]. Unusual nights count on no side. */
        fun of(values: Map<Measure, Map<LocalDate, DayValue>>, answers: Answers, today: LocalDate): List<Finding> {
            val mornings = (0 until DAYS).map(today::minusDays) - answers.unusual
            val tests = Question.entries.mapNotNull { question ->
                val about = answers[question.metric].orEmpty()
                val answered = mornings.filter { it.minusDays(1) in about }.sorted().associateWith { about.getValue(it.minusDays(1)) }
                if (answered.isEmpty()) return@mapNotNull null
                val cut = cut(question.scale, answered.values) ?: return@mapNotNull question to emptyList()
                question to Outcome.entries.map { outcome ->
                    val of = outcome.rating?.let { answers[it.metric].orEmpty() } ?: fromOneSource(values[outcome.measure].orEmpty(), answered.keys)
                    test(question, outcome, cut, answered.filterKeys { it in of }.map { (day, answer) -> (answer >= cut) to of.getValue(day) })
                }
            }
            // Holm: of many differences some look large by chance, so the more there are, the larger one has to be.
            val tested = tests.flatMap { it.second }.filter { it.likely != null }.sortedBy { it.likely }
            val clear = tested.withIndex().takeWhile { (i, it) -> it.likely!! <= CHANCE / (tested.size - i) }.map { it.value }.toSet()
            return tests.map { (question, all) ->
                Finding(question, all.map { Compared(it.outcome, it.more, it.less, if (it.likely == null) null else it in clear && it.same) })
            }
        }

        /** Two devices do not measure the same, so a new one would look like a difference. */
        private fun fromOneSource(values: Map<LocalDate, DayValue>, days: Set<LocalDate>): Map<LocalDate, Double> {
            val all = days.mapNotNull(values::get)
            val source = all.groupingBy { it.source }.eachCount().maxByOrNull { it.value }?.key
            return all.filter { it.source == source }.associate { it.day to it.value }
        }

        /** From which answer on a day counts as "more", so that both sides are as even as they can be. It does not look at the nights. */
        private fun cut(scale: Scale, answers: Collection<Double>): Double? = scale.answers.drop(1).map { it.value }
            .filter { cut -> answers.any { it >= cut } && answers.any { it < cut } }
            .maxByOrNull { cut -> answers.count { it >= cut }.let { minOf(it, answers.size - it) } }

        /** [nights]: whether it is on the side with more, and the value, from the oldest on. */
        private fun test(question: Question, outcome: Outcome, cut: Double, nights: List<Pair<Boolean, Double>>): Test {
            fun side(name: String, more: Boolean) = Connection.Side(name, nights.filter { it.first == more }.map { it.second })
            val (moreName, lessName) = question.scale.sides(cut)
            val more = side(moreName, true)
            val less = side(lessName, false)
            val halves = listOf(nights.take(nights.size / 2), nights.drop(nights.size / 2))
            fun enough(nights: List<Pair<Boolean, Double>>, each: Int) = nights.count { it.first }.let { minOf(it, nights.size - it) } >= each
            if (!enough(nights, ENOUGH) || halves.any { !enough(it, ENOUGH_IN_HALF) }) return Test(question, outcome, more, less, null, false)
            val higher = lead(nights).sign
            val middles = more.middle!! to less.middle!!
            // A difference that disappears when it is rounded is none that anybody would notice.
            val same = halves.all { lead(it).sign == higher } && (middles.first - middles.second).sign == higher && outcome.text(middles.first) != outcome.text(middles.second)
            return Test(question, outcome, more, less, likely(nights), same)
        }

        /** How much further up the side with more is than it would be if the answer did not matter, in places. */
        private fun lead(nights: List<Pair<Boolean, Double>>): Double {
            val places = ranks(nights.map { it.second })
            return nights.indices.filter { nights[it].first }.sumOf { places[it] - (nights.size - 1) / 2.0 }
        }

        /**
         * How often the sides would differ at least this much if the nights were dealt out to them at
         * random (Wilcoxon's rank sum). It goes by the order, so one very bad night counts no more than a bad one.
         */
        internal fun likely(nights: List<Pair<Boolean, Double>>): Double {
            val places = ranks(nights.map { it.second })
            val all = nights.size.toDouble()
            val more = nights.count { it.first }
            val ties = nights.groupingBy { it.second }.eachCount().values.sumOf { it.toDouble() * it * it - it }
            val width = sqrt(more * (all - more) / 12 * (all + 1 - ties / (all * (all - 1))))
            // Half of the smallest step there is: with many equal values the steps are large.
            val step = places.distinct().sorted().zipWithNext { a, b -> b - a }.minOrNull() ?: return 1.0
            val about = (2 * below(-(abs(lead(nights)) - step / 2) / width)).coerceAtMost(1.0)
            val few = more * 2 <= nights.size
            val smaller = places.filterIndexed { i, _ -> nights[i].first == few }
            return if (about > CHANCE || smaller.size > COUNTED) about else counted(places, smaller)
        }

        /** The same without the normal distribution, which makes chance look up to five times too small on a small side: counts every way to deal the places out. */
        private fun counted(places: List<Double>, side: List<Double>): Double {
            // Equal values share a place that can end in a half, so all are doubled.
            val doubled = places.map { (2 * it).roundToInt() }
            val largest = doubled.sortedDescending().take(side.size).sum()
            val ways = Array(side.size + 1) { DoubleArray(largest + 1) }
            ways[0][0] = 1.0
            for (place in doubled) for (size in side.size downTo 1) for (sum in largest downTo place) ways[size][sum] += ways[size - 1][sum - place]
            val middle = side.size * (places.size - 1)
            val off = abs((2 * side.sum()).roundToInt() - middle)
            return ways.last().let { all -> all.indices.filter { abs(it - middle) >= off }.sumOf(all::get) / all.sum() }
        }
    }
}
