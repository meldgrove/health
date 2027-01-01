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
 * On which side each morning is, and what the sides are called. [detail] says what counts where the name of the
 * factor does not: "14:00 or later". Empty [days]: the same every day.
 */
internal class Split(val more: String, val less: String, val detail: String?, val days: Map<LocalDate, Boolean>)

/** The mornings after something, to find them in a chart. [title] and [after] as in [Factor]. [detail]: what counts, where the title does not say it. */
data class Marks(val name: String, val title: String, val after: String, val detail: String?, val days: Set<LocalDate>) {
    companion object {
        /** What the person said comes first. With the same sides as the findings. Unusual nights are marked too, here they are only looked at. */
        fun of(values: Map<Measure, Map<LocalDate, DayValue>>, answers: Answers, today: LocalDate): List<Marks> {
            val mornings = (0 until Finding.DAYS).map(today::minusDays)
            val unusual = answers.unusual.filterTo(mutableSetOf()) { it in mornings }
            return ((Question.entries + Circumstance.entries).mapNotNull { factor ->
                factor.split(values, answers, mornings)?.let { Marks(factor.name, factor.title, factor.after, it.detail, it.days.filterValues { more -> more }.keys) }
            } + Marks(Metric.UNUSUAL_NIGHT.name, Metric.UNUSUAL_NIGHT.title, "Unusual nights", null, unusual)).filter { it.days.isNotEmpty() }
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
    Circumstance.WEEKEND -> Split("Sat and Sun", "Other nights", null, mornings.associateWith { it.dayOfWeek >= DayOfWeek.SATURDAY })
    // Before the first one, nobody knows whether there was none or whether it was not recorded.
    Circumstance.ACTIVITY -> values[Measure.ACTIVITIES].orEmpty().let { all ->
        all.keys.minOrNull()?.let { first -> Split("Recorded", "None recorded", null, mornings.filter { it.minusDays(1) >= first }.associateWith { it.minusDays(1) in all }) }
    }
    // Times and lengths are split at the person's own middle, because a fixed one would fit few people.
    Circumstance.HIGH_EFFORT -> values[Measure.EFFORT].orEmpty().let { all ->
        atMiddle(mornings.mapNotNull { day -> all[day.minusDays(1)]?.let { day to it.value } }.toMap(), 1.0) { "From ${Measure.EFFORT.text(it)} on" to "Less" }
    }
    Circumstance.SHORT_NIGHT -> atMiddle(fromOneSource(values[Measure.SLEEP].orEmpty(), mornings), MINUTE.toDouble(), below = true) { "Under ${Measure.SLEEP.text(it)}" to "Longer" }
    Circumstance.ASLEEP_LATE -> atMiddle(fromOneSource(values[Measure.FELL_ASLEEP].orEmpty(), mornings), MINUTE.toDouble()) { "From ${Measure.FELL_ASLEEP.text(it)} on" to "Earlier" }
}

private fun Question.split(about: Map<LocalDate, Double>, mornings: List<LocalDate>): Split? {
    val answered = mornings.filter { it.minusDays(1) in about }.associateWith { about.getValue(it.minusDays(1)) }
    if (answered.isEmpty()) return null
    // So that both sides are as even as they can be.
    val cut = scale.answers.drop(1).map { it.value }.filter { cut -> answered.values.any { it >= cut } && answered.values.any { it < cut } }
        .maxByOrNull { cut -> answered.values.count { it >= cut }.let { minOf(it, answered.size - it) } } ?: return Split("", "", null, emptyMap())
    val (more, less) = scale.sides(cut)
    return Split(more, less, more.takeIf { cut != scale.answers[1].value || scale == Scale.BEFORE_SLEEP }, answered.mapValues { it.value >= cut })
}

/** [unit]: the smallest step that is shown, so that the limit is the one somebody reads. */
private fun atMiddle(values: Map<LocalDate, Double>, unit: Double, below: Boolean = false, names: (Double) -> Pair<String, String>): Split? {
    val limit = median(values.values.toList())?.let { (it / unit).roundToLong() * unit } ?: return null
    val (more, less) = names(limit)
    return values.mapValues { if (below) it.value < limit else it.value >= limit }.let { Split(more, less, more, if (it.values.distinct().size < 2) emptyMap() else it) }
}

/** Two devices do not measure the same, so a new one would look like a difference. The one with the most of these [days] counts. */
internal fun fromOneSource(values: Map<LocalDate, DayValue>, days: Collection<LocalDate>): Map<LocalDate, Double> {
    val all = days.mapNotNull(values::get)
    val source = all.groupingBy { it.source }.eachCount().maxByOrNull { it.value }?.key
    return all.filter { it.source == source }.associate { it.day to it.value }
}
