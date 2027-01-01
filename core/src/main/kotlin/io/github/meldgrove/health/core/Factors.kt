package io.github.meldgrove.health.core

import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.roundToLong

/** What one day has and another has not: an answer in the journal, or something the devices tell. */
sealed interface Factor {
    /** Is stored with a kept question and never changes. */
    val name: String

    /** Among others: "Alcohol". */
    val title: String

    /** In front of what goes along with it: "After alcohol". */
    val after: String

    companion object {
        val all: List<Factor> get() = Circumstance.entries.plus<Factor>(Question.entries)

        fun of(name: String): Factor? = all.find { it.name == name }
    }
}

/** What the app knows about a night without asking. */
enum class Circumstance(override val title: String, override val after: String) : Factor {
    WEEKEND("Weekend", "On weekends"), ACTIVITY("Activity", "After an activity"), HIGH_EFFORT("High effort", "After a high effort"),
    SHORT_NIGHT("Short night", "After short nights"), ASLEEP_LATE("Asleep late", "When asleep late")
}

/**
 * On which [side] a morning is, null if nobody knows, and what the sides are called. Where a side begins is chosen
 * by [mornings] alone. [detail] says what counts where the name of the factor does not: "14:00 or later".
 * [otherDevice]: so many mornings have no side because another device measured what decides it.
 */
internal class Split(val more: String, val less: String, val detail: String?, mornings: List<LocalDate>, val otherDevice: Int = 0, val side: (LocalDate) -> Boolean?) {
    /** Empty: the same every day. */
    val days: Map<LocalDate, Boolean> = mornings.mapNotNull { day -> side(day)?.let { day to it } }.toMap()
}

/** The mornings after something, to find them in a chart. [title] and [after] as in [Factor]. [detail]: what counts, where the title does not say it. */
data class Marks(val name: String, val title: String, val after: String, val detail: String?, val days: Set<LocalDate>) {
    companion object {
        /** What the person said comes first. With the same sides as the findings. Unusual nights are marked too, here they are only looked at. */
        fun of(values: Map<Measure, Map<LocalDate, DayValue>>, answers: Answers, today: LocalDate): List<Marks> {
            val mornings = (0 until Finding.DAYS).map(today::minusDays).sorted()
            val (unusual, usual) = mornings.partition { it in answers.unusual }
            return ((Question.entries + Circumstance.entries).mapNotNull { factor ->
                // What only happened on unusual nights is marked too.
                (factor.split(values, answers, usual)?.takeIf { it.days.isNotEmpty() } ?: factor.split(values, answers, mornings))?.let { split -> Marks(factor.name, factor.title, factor.after, split.detail, mornings.filterTo(mutableSetOf()) { split.side(it) == true }) }
            } + Marks(Metric.UNUSUAL_NIGHT.name, Metric.UNUSUAL_NIGHT.title, "Unusual nights", null, unusual.toSet())).filter { it.days.isNotEmpty() }
        }
    }
}

/** Questions the person wants to come back to, the newest first. Keeping one tests nothing more: all are compared anyway. */
data class Kept(val all: List<Pair<Factor, Outcome>> = emptyList()) {
    operator fun contains(question: Pair<Factor, Outcome>) = question in all

    fun add(question: Pair<Factor, Outcome>) = if (question in all) this else Kept(listOf(question) + all)

    fun remove(question: Pair<Factor, Outcome>) = Kept(all - question)

    fun encode(): String = all.joinToString(",") { (factor, outcome) -> "${factor.name}:${outcome.name}" }

    companion object {
        /** Leaves out what this version does not know. */
        fun decode(text: String) = Kept(
            text.split(',').mapNotNull { part ->
                val factor = Factor.of(part.substringBefore(':'))
                val outcome = Outcome.entries.find { it.name == part.substringAfter(':', "") }
                if (factor == null || outcome == null) null else factor to outcome
            }.distinct(),
        )
    }
}

/** Null if nothing is known about it. The mornings are those that count, and no night is looked at to choose where a side begins. */
internal fun Factor.split(values: Map<Measure, Map<LocalDate, DayValue>>, answers: Answers, mornings: List<LocalDate>): Split? = when (this) {
    is Question -> split(answers[metric].orEmpty(), mornings)
    Circumstance.WEEKEND -> Split("Sat and Sun", "Other nights", null, mornings) { it.dayOfWeek >= DayOfWeek.SATURDAY }
    // Before the first one, nobody knows whether there was none or whether it was not recorded.
    Circumstance.ACTIVITY -> values[Measure.ACTIVITIES].orEmpty().let { all ->
        all.keys.minOrNull()?.let { first -> Split("Recorded", "None recorded", null, mornings) { day -> day.minusDays(1).let { if (it < first) null else it in all } } }
    }
    // Times and lengths are split at the person's own middle, because a fixed one would fit few people.
    Circumstance.HIGH_EFFORT -> atMiddle(Measure.EFFORT, values, mornings, 1.0, before = 1) { "From ${Measure.EFFORT.text(it)} on" to "Less" }
    Circumstance.SHORT_NIGHT -> atMiddle(Measure.SLEEP, values, mornings, MINUTE.toDouble(), below = true) { "Under ${Measure.SLEEP.text(it)}" to "Longer" }
    Circumstance.ASLEEP_LATE -> atMiddle(Measure.FELL_ASLEEP, values, mornings, MINUTE.toDouble()) { "From ${Measure.FELL_ASLEEP.text(it)} on" to "Earlier" }
}

private fun Question.split(about: Map<LocalDate, Double>, mornings: List<LocalDate>): Split? {
    val answered = mornings.mapNotNull { about[it.minusDays(1)] }
    if (answered.isEmpty()) return null
    // So that both sides are as even as they can be.
    val cut = scale.answers.drop(1).map { it.value }.filter { cut -> answered.any { it >= cut } && answered.any { it < cut } }
        .maxByOrNull { cut -> answered.count { it >= cut }.let { minOf(it, answered.size - it) } } ?: return Split("", "", null, mornings) { null }
    val (more, less) = scale.sides(cut)
    return Split(more, less, more.takeIf { cut != scale.answers[1].value || scale == Scale.BEFORE_SLEEP }, mornings) { day -> about[day.minusDays(1)]?.let { it >= cut } }
}

/** [unit]: the smallest step that is shown, so that a value is on the side that somebody reads. [before]: so many days before the morning it is measured. */
private fun atMiddle(
    measure: Measure, values: Map<Measure, Map<LocalDate, DayValue>>, mornings: List<LocalDate>, unit: Double, before: Long = 0, below: Boolean = false, names: (Double) -> Pair<String, String>,
): Split? {
    val all = values[measure].orEmpty()
    val days = mornings.map { it.minusDays(before) }
    val source = sourceOf(all, days)
    fun shown(day: LocalDate) = all[day]?.takeIf { it.source == source }?.let { (it.value / unit).roundToLong() * unit }
    val known = days.mapNotNull(::shown)
    val middle = median(known)?.let { (it / unit).roundToLong() * unit } ?: return null
    // Many equal values at the middle go to the side that makes both as even as they can be.
    val limit = listOfNotNull(middle, known.filter { it > middle }.minOrNull()).maxBy { limit -> known.count { it >= limit }.let { minOf(it, known.size - it) } }
    fun more(value: Double) = if (below) value < limit else value >= limit
    val same = known.map(::more).distinct().size < 2
    val (more, less) = names(limit)
    return Split(more, less, more, mornings, days.count { it in all } - known.size) { day -> if (same) null else shown(day.minusDays(before))?.let(::more) }
}

/** Two devices do not measure the same, so a new one would look like a difference. The one with the most of these [days] counts. */
private fun sourceOf(values: Map<LocalDate, DayValue>, days: Collection<LocalDate>): String? =
    days.mapNotNull(values::get).groupingBy { it.source }.eachCount().maxByOrNull { it.value }?.key

/** Only what the source with the most of these [days] says. */
internal fun fromOneSource(values: Map<LocalDate, DayValue>, days: Collection<LocalDate>): Map<LocalDate, Double> =
    sourceOf(values, days).let { source -> days.mapNotNull(values::get).filter { it.source == source }.associate { it.day to it.value } }
