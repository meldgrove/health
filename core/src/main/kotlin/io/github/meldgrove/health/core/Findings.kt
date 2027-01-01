package io.github.meldgrove.health.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

/** What is compared: values of the night, and how the person rated the morning. [short] stands above a narrow column. */
enum class Outcome(val title: String, val short: String, val measure: Measure? = null, val rating: Rating? = null) {
    RESTING("Resting heart rate", "Heart rate", Measure.RESTING), HRV("HRV", "HRV", Measure.HRV), SLEEP("Sleep", "Sleep", Measure.SLEEP),
    FEELING("Your feeling", "Feeling", rating = Rating.FEELING), SLEEP_RATING("Your sleep rating", "Sleep rating", rating = Rating.SLEEP),
    READINESS("Your readiness", "Ready", rating = Rating.READINESS);

    fun text(value: Double): String = measure?.text(value) ?: "${short(value)} of ${Rating.SCALE.last}"

    /** Without the unit. */
    fun short(value: Double): String = measure?.short(value) ?: number(value, if (value % 1 == 0.0) 0 else 1)

    /** "4 bpm higher": how far [value] is from [other], as both are shown. */
    fun difference(value: Double, other: Double): String = measure?.difference(value, other)
        ?: (value - other).let { "${short(abs(it))} ${if (abs(it) == 1.0) "point" else "points"} ${if (it > 0) "higher" else "lower"}" }

    /** "+4", in [unit]: for a narrow column. */
    fun signed(value: Double, other: Double): String = when {
        measure != null -> (measure.rounded(value) - measure.rounded(other)).let { (if (it > 0) "+" else "−") + number(abs(it)) }
        else -> (value - other).let { (if (it > 0) "+" else "−") + short(abs(it)) }
    }

    val unit get() = when (this) {
        RESTING -> "bpm"
        HRV -> "ms"
        SLEEP -> "min"
        else -> "points"
    }

    /** Whether more of it is mostly good or bad. */
    fun meaning(value: Double, other: Double): Meaning = (if (value > other) State.ABOVE else State.BELOW).let { measure?.meaning(it) ?: if (it == State.ABOVE) Meaning.GOOD else Meaning.BAD }
}

/** What goes along with a [factor], never why. [detail]: see [Split]. Without [compared], it was the same every day. */
data class Finding(val factor: Factor, val detail: String?, val compared: List<Compared>) {
    data class Side(val name: String, val values: List<Double>) {
        val middle: Double? get() = median(values)
    }

    /** A night that counts. [more]: on the side with more. */
    data class Counted(val day: LocalDate, val more: Boolean, val value: Double)

    /**
     * [clear]: whether it can be told from chance. Null: too few nights to say.
     * [strength]: from 0 to 1, how rarely the two sides overlap. Only sorts findings; it is never shown.
     * [otherDevice]: nights left out because another device measured them. [alone]: those with too few nights around them.
     */
    data class Compared(val outcome: Outcome, val moreName: String, val lessName: String, val nights: List<Counted>, val otherDevice: Int, val alone: Int, val clear: Boolean?, val strength: Double) {
        val more = Side(moreName, nights.filter { it.more }.map { it.value })
        val less = Side(lessName, nights.filter { !it.more }.map { it.value })

        /** From the older to the newer one. */
        val halves get() = listOf(nights.take(nights.size / 2), nights.drop(nights.size / 2))

        /** Each of the [halves] in words. Null where a side has no night. */
        val inHalves: List<String?> get() = halves.map { half ->
            val (more, less) = half.partition { it.more }.let { (a, b) -> median(a.map { it.value }) to median(b.map { it.value }) }
            if (more == null || less == null) null else if (outcome.text(more) == outcome.text(less)) "no difference" else outcome.difference(more, less)
        }

        /** Only for a difference that is [clear]. */
        val difference get() = outcome.difference(more.middle!!, less.middle!!)
        val meaning get() = outcome.meaning(more.middle!!, less.middle!!)

        /** So many nights the smaller side has. */
        val smaller get() = minOf(more.values.size, less.values.size)
    }

    val clear get() = compared.filter { it.clear == true }.sortedByDescending { it.strength }
    val strength get() = clear.maxOfOrNull { it.strength } ?: 0.0

    operator fun get(outcome: Outcome): Compared? = compared.find { it.outcome == outcome }

    companion object {
        const val DAYS = 180L

        /** So many nights each side needs, and in each half of these nights. */
        const val ENOUGH = 10
        const val ENOUGH_IN_HALF = 3

        /** How likely chance may make even one of all differences look clear. */
        private const val CHANCE = .05

        /** So many days before and after a night show what was usual around it. */
        private const val AROUND = 14L

        /** So many days later, a night or an answer can still resemble an earlier one. */
        private const val ALIKE = 7L

        /** A night once as it was, and once as [far] from those around it. */
        private class Place(val day: LocalDate, val more: Boolean, val value: Double, val far: Double)

        /** [chance]: an estimate of how often it alone makes such a difference. Null with too few nights. */
        private class Test(val compared: Compared, places: List<Place>, val chance: Double?, alike: Double) {
            val counted by lazy { counted(places.map { it.more to it.far }, alike) }
        }

        /** Every [Factor] that is known for the last [DAYS] days up to [today]. Unusual nights count on no side. */
        fun of(values: Map<Measure, Map<LocalDate, DayValue>>, answers: Answers, today: LocalDate): List<Finding> {
            val mornings = ((0 until DAYS).map(today::minusDays) - answers.unusual).sorted()
            val usual = mutableMapOf<Pair<Outcome, String?>, Map<LocalDate, Double>>()
            val tests = Factor.all.mapNotNull { factor ->
                val split = factor.split(values, answers, mornings) ?: return@mapNotNull null
                if (split.days.isEmpty()) return@mapNotNull Triple(factor, split, emptyList())
                Triple(factor, split, Outcome.entries.filter { factor != Circumstance.SHORT_NIGHT || it != Outcome.SLEEP }.map { outcome ->
                    val all = outcome.rating?.let { rating -> answers[rating.metric].orEmpty().mapValues { (day, it) -> DayValue(day, TYPED, it) } } ?: values[outcome.measure].orEmpty()
                    val own = fromOneSource(all, split.days.keys)
                    val far = own.keys.firstOrNull()?.let { all.getValue(it).source }.let { source ->
                        usual.getOrPut(outcome to source) { fromAround(all.filterValues { it.source == source && it.day > today.minusDays(DAYS + AROUND) && it.day <= today }.mapValues { it.value.value }) }
                    }
                    test(outcome, split, own.keys.filter { it in far }.sorted().map { Place(it, split.days.getValue(it), own.getValue(it), far.getValue(it)) }, split.otherDevice + split.days.keys.count { it in all && it !in own }, own.keys.count { it !in far })
                })
            }
            // Holm: of many differences some look large by chance, so the more there are, the larger one has to be.
            // Counting takes long, so it is left out where the estimate already says no.
            val tested = tests.flatMap { it.third }.filter { it.chance != null }
            val clear = mutableSetOf<Test>()
            while (true) {
                val limit = CHANCE / (tested.size - clear.size)
                clear += tested.firstOrNull { it !in clear && it.chance!! <= limit && it.counted <= limit } ?: break
            }
            return tests.map { (factor, split, all) -> Finding(factor, split.detail, all.map { it.compared.copy(clear = if (it.chance == null) null else it in clear) }) }
        }

        /** What can be compared next: of each factor the value with the most nights, those first that need the fewest. */
        fun next(findings: List<Finding>): List<Pair<Finding, Compared>> = findings
            .filter { finding -> finding.compared.isNotEmpty() && finding.compared.all { it.clear == null } }
            .map { finding -> finding to finding.compared.maxBy { minOf(it.smaller, ENOUGH) * 1000 + it.nights.size } }
            .sortedByDescending { (_, it) -> minOf(it.smaller, ENOUGH) * 1000 + it.nights.size }

        /**
         * How far each night is from the person's middle in the four weeks around it. Values move over the months,
         * and so does what people do. Compared as they are, both would look like they belong together.
         */
        private fun fromAround(values: Map<LocalDate, Double>): Map<LocalDate, Double> = values.mapNotNull { (day, value) ->
            val near = (-AROUND..AROUND).mapNotNull { values[day.plusDays(it)] }
            if (near.size < Usual.ENOUGH) null else day to value - median(near)!!
        }.toMap()

        private fun test(outcome: Outcome, split: Split, places: List<Place>, otherDevice: Int, alone: Int): Test {
            val nights = places.map { it.more to it.far }
            val size = places.count { it.more } * places.count { !it.more }
            val compared = Compared(outcome, split.more, split.less, places.map { Counted(it.day, it.more, it.value) }, otherDevice, alone, null, if (size == 0) 0.0 else abs(lead(nights)) / size * 2)
            val halves = listOf(places.take(places.size / 2), places.drop(places.size / 2))
            fun enough(places: List<Place>, each: Int) = places.count { it.more }.let { minOf(it, places.size - it) } >= each
            if (!enough(places, ENOUGH) || halves.any { !enough(it, ENOUGH_IN_HALF) }) return Test(compared, places, null, 1.0)
            val higher = lead(nights).sign
            val middles = compared.more.middle!! to compared.less.middle!!
            // What somebody reads on the screen has to say the same: a difference that disappears when it is rounded is none that anybody would notice.
            val same = halves.all { half -> lead(half.map { it.more to it.far }).sign == higher } &&
                compared.halves.all { half -> (median(half.filter { it.more }.map { it.value })!! - median(half.filter { !it.more }.map { it.value })!!).sign != -higher } &&
                (middles.first - middles.second).sign == higher && outcome.text(middles.first) != outcome.text(middles.second)
            val alike = alike(places)
            return Test(compared, places, if (same) estimated(nights, alike) else 1.0, alike)
        }

        /** How much further up the side with more is than it would be if the factor did not matter, in places. */
        private fun lead(nights: List<Pair<Boolean, Double>>): Double {
            val places = ranks(nights.map { it.second })
            return nights.indices.filter { nights[it].first }.sumOf { places[it] - (nights.size - 1) / 2.0 }
        }

        /**
         * After a bad night often comes another one, and after an evening with stress too. Two such rows of days meet by
         * chance more easily than single days. So much wider, at least 1, chance spreads the [lead] (Bartlett).
         */
        private fun alike(nights: List<Place>): Double {
            val share = nights.count { it.more } / nights.size.toDouble()
            val places = ranks(nights.map { it.far }).map { it - (nights.size - 1) / 2.0 }
            val all = places.sumOf { it * it } * share * (1 - share)
            if (all == 0.0) return 1.0
            val at = nights.indices.associateBy { nights[it].day.toEpochDay() }
            return sqrt((1 + 2 * (1..ALIKE).sumOf { later ->
                val pairs = nights.indices.mapNotNull { i -> at[nights[i].day.toEpochDay() - later]?.let { i to it } }
                fun side(i: Int) = (if (nights[i].more) 1 else 0) - share
                if (pairs.isEmpty()) 0.0 else pairs.sumOf { (a, b) -> side(a) * side(b) } * pairs.sumOf { (a, b) -> places[a] * places[b] } / all / pairs.size
            }).coerceAtLeast(1.0))
        }

        /** [counted] as the normal distribution estimates it. Fast, but too small when many values are equal. */
        private fun estimated(nights: List<Pair<Boolean, Double>>, alike: Double): Double {
            val places = ranks(nights.map { it.second })
            val more = nights.count { it.first }
            val width = sqrt(more * (nights.size - more.toDouble()) / (nights.size - 1) * places.sumOf { (it - (nights.size - 1) / 2.0).let { off -> off * off } } / nights.size)
            return if (width == 0.0) 1.0 else 2 * below(-abs(lead(nights)) / width / alike)
        }

        /**
         * How often the sides would differ at least this much if the nights were dealt out to them at random
         * (Wilcoxon's rank sum), from all ways to do so. It goes by the order, so one very bad night counts no more than a bad one.
         */
        internal fun counted(nights: List<Pair<Boolean, Double>>, alike: Double = 1.0): Double {
            // Equal values share a place that can end in a half, so all are doubled.
            val places = ranks(nights.map { it.second }).map { (2 * it).roundToInt() }.sorted()
            val side = nights.count { it.first }.let { minOf(it, nights.size - it) }
            // By how many nights are dealt out to the side, and the sum of their places.
            val ways = Array(side + 1) { DoubleArray(places.takeLast(it).sum() + 1) }
            ways[0][0] = 1.0
            places.forEachIndexed { i, place ->
                for (size in minOf(side, i + 1) downTo 1) {
                    val from = ways[size - 1]
                    val to = ways[size]
                    for (sum in 0..minOf(from.size - 1, to.size - 1 - place, (size - 1) * place)) to[sum + place] += from[sum]
                }
            }
            val lead = (2 * abs(lead(nights))).roundToInt() / alike
            return ways[side].let { all -> all.indices.filter { abs(it - side * (nights.size - 1)) >= lead }.sumOf(all::get) / all.sum() }
        }
    }
}
