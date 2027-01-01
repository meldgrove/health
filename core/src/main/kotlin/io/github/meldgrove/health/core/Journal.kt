package io.github.meldgrove.health.core

import java.time.LocalDate
import java.time.LocalDateTime

/** One possible answer. [value] is stored and never changes its meaning. */
data class Answer(val value: Double, val text: String)

/**
 * What can be answered. For a range, the value is where it begins, or 1 for the
 * lowest one after "none", so a larger value is always more, longer or later.
 */
enum class Scale(vararg answers: Pair<Number, String>) {
    YES_NO(0 to "No", 1 to "Yes"),

    /** For what nobody can count. */
    LEVEL(0 to "None", 1 to "Light", 2 to "Medium", 3 to "Strong"),
    DRINKS(0 to "None", .5 to "0.5", 1 to "1", 2 to "2", 3 to "3", 4 to "4", 5 to "5", 6 to "6 or more"),
    CUPS(0 to "None", 1 to "1", 2 to "2", 3 to "3", 4 to "4", 5 to "5 or more"),
    TIMES(0 to "None", 1 to "1 or 2", 3 to "3 to 5", 6 to "6 to 10", 11 to "More"),
    CLOCK(0 to "None", 1 to "Before 10:00", 10 to "10 to 12", 12 to "12 to 14", 14 to "14 to 16", 16 to "16 to 18", 18 to "18 to 20", 20 to "20 to 22", 22 to "After 22:00"),

    /** Hours until falling asleep. Its 0 is less than half an hour, not none. Up to 0.1.0-rc.13, 0 was under 1 h and 4 was over 4 h. */
    BEFORE_SLEEP(0 to "< 30 min", .5 to "30-60 min", 1 to "1-2 h", 2 to "2-3 h", 3 to "3-4 h", 4 to "4-5 h", 5 to "5-6 h", 6 to "> 6 h"),
    FASTED(0 to "No", 12 to "12 h", 14 to "14 h", 16 to "16 h", 18 to "18 h", 20 to "20 h or more"),
    ON_THE_WAY(0 to "No", 1 to "Under 3 h", 3 to "3 to 6 h", 6 to "Over 6 h"),
    MINUTES(0 to "None", 1 to "Under 30 min", 30 to "30 to 60 min", 60 to "1 to 2 h", 120 to "Over 2 h");

    val answers = answers.map { (value, text) -> Answer(value.toDouble(), text) }

    /** What the answers from [cut] on are called, and those below it. */
    fun sides(cut: Double): Pair<String, String> {
        val from = if (cut % 1 == 0.0) "${cut.toInt()}" else "$cut"
        val lowest = cut == answers[1].value
        val more = when (this) {
            YES_NO -> "Yes"
            LEVEL -> answers.first { it.value == cut }.text.let { if (cut == answers.last().value) it else "$it or more" }
            DRINKS, CUPS, TIMES -> "$from or more"
            CLOCK -> if (lowest) "Any" else "$from:00 or later"
            BEFORE_SLEEP -> if (cut < 1) "${(cut * 60).toInt()} min or more" else "$from h or more"
            FASTED -> "$from h or more"
            ON_THE_WAY -> if (lowest) "Any" else "$from h or more"
            MINUTES -> if (lowest) "Any" else time((cut * MINUTE).toLong()).removeSuffix(" 0 min") + " or more"
        }
        val less = when {
            lowest -> answers.first().text
            this == CLOCK -> "Earlier or none"
            else -> "Less"
        }
        return more to less
    }
}

enum class Topic(val title: String) {
    FOOD("Food and drink"), NIGHT("Evening and night"), DAY("The day"), RECOVERY("Recovery"), SUBSTANCES("Substances"), BODY("Body and private life")
}

/**
 * What the journal can ask about the day before. [hint] says what counts, so
 * that the same day always gets the same answer.
 */
enum class Question(val metric: Metric, val topic: Topic, val scale: Scale, override val after: String, val hint: String = "") : Factor {
    ALCOHOL(Metric.ALCOHOL, Topic.FOOD, Scale.DRINKS, "After alcohol", "Drinks: a small beer, a glass of wine or a shot. A bottle of wine is 5."),
    CAFFEINE(Metric.CAFFEINE, Topic.FOOD, Scale.CUPS, "After caffeine", "Cups of coffee or tea, or cans"),
    LAST_CAFFEINE(Metric.LAST_CAFFEINE, Topic.FOOD, Scale.CLOCK, "After caffeine", "When you had the last one"),
    MEAL_TO_SLEEP(Metric.MEAL_TO_SLEEP, Topic.FOOD, Scale.BEFORE_SLEEP, "After an early last meal", "From the last bite, snacks too"),
    INTERMITTENT_FASTING(Metric.INTERMITTENT_FASTING, Topic.FOOD, Scale.FASTED, "After intermittent fasting", "Hours in a row without food"),
    WATER_FASTING(Metric.WATER_FASTING, Topic.FOOD, Scale.YES_NO, "After water fasting", "Only water all day"),
    SCREEN_TO_SLEEP(Metric.SCREEN_TO_SLEEP, Topic.NIGHT, Scale.BEFORE_SLEEP, "After turning screens off early", "Phone, computer or TV"),
    READ_IN_BED(Metric.READ_IN_BED, Topic.NIGHT, Scale.YES_NO, "After reading in bed"),
    SHARED_BED(Metric.SHARED_BED, Topic.NIGHT, Scale.YES_NO, "In a shared bed"),
    SLEPT_AWAY(Metric.SLEPT_AWAY, Topic.NIGHT, Scale.YES_NO, "Away from home"),
    STRESS(Metric.STRESS, Topic.DAY, Scale.LEVEL, "After stress"),
    DAYLIGHT(Metric.DAYLIGHT, Topic.DAY, Scale.MINUTES, "After daylight"),
    COMPANY(Metric.COMPANY, Topic.DAY, Scale.YES_NO, "After time with friends or family"),
    WORKED_FROM_HOME(Metric.WORKED_FROM_HOME, Topic.DAY, Scale.YES_NO, "After working from home"),
    TRAVEL(Metric.TRAVEL, Topic.DAY, Scale.ON_THE_WAY, "After travel", "Hours on the way, not to work and back"),
    NAP(Metric.NAP, Topic.RECOVERY, Scale.MINUTES, "After a nap"),
    SAUNA(Metric.SAUNA, Topic.RECOVERY, Scale.YES_NO, "After a sauna"),
    COLD_BATH(Metric.COLD_BATH, Topic.RECOVERY, Scale.YES_NO, "After a cold bath or shower"),
    STRETCHING(Metric.STRETCHING, Topic.RECOVERY, Scale.YES_NO, "After stretching"),
    NICOTINE(Metric.NICOTINE, Topic.SUBSTANCES, Scale.TIMES, "After nicotine", "How many times"),
    CANNABIS(Metric.CANNABIS, Topic.SUBSTANCES, Scale.YES_NO, "After cannabis"),
    MELATONIN(Metric.MELATONIN, Topic.SUBSTANCES, Scale.YES_NO, "After melatonin"),
    MAGNESIUM(Metric.MAGNESIUM, Topic.SUBSTANCES, Scale.YES_NO, "After magnesium"),
    PAINKILLERS(Metric.PAINKILLERS, Topic.SUBSTANCES, Scale.YES_NO, "After painkillers"),
    ILLNESS(Metric.ILLNESS, Topic.BODY, Scale.LEVEL, "When ill"),
    PAIN(Metric.PAIN, Topic.BODY, Scale.LEVEL, "With pain"),
    HEADACHE(Metric.HEADACHE, Topic.BODY, Scale.LEVEL, "With a headache"),
    PERIOD(Metric.PERIOD, Topic.BODY, Scale.YES_NO, "During your period"),
    SEX(Metric.SEX, Topic.BODY, Scale.YES_NO, "After sex");

    override val title get() = metric.title

    /** What "No to the rest" answers. Null where that would be a guess: everybody falls asleep at some time. */
    val none: Double? get() = 0.0.takeIf { scale != Scale.BEFORE_SLEEP }

    companion object {
        val SUGGESTED = setOf(ALCOHOL, LAST_CAFFEINE, MEAL_TO_SLEEP, STRESS, ILLNESS)
    }
}

/** What is asked every morning, from 1 to 10. The general one comes first, so that the others do not change it. */
enum class Rating(val metric: Metric, val question: String, val hint: String) {
    FEELING(Metric.FEELING, "How did you feel after waking up?", "1 is very bad, 10 is very good."),
    SLEEP(Metric.SLEEP_RATING, "How well did you sleep?", "1 is very badly, 10 is very well."),
    READINESS(Metric.READINESS, "How ready do you feel for a demanding day?", "1 is not at all, 10 is fully.");

    companion object {
        val SCALE = 1..10
    }
}

/** What disturbed a night and is not in the data. The numbers are only names, none is more than another. */
enum class Disturbance(val value: Double, val text: String) {
    NONE(0.0, "No"), NOISE(1.0, "Noise"), TEMPERATURE(2.0, "Heat or cold"), WOKEN(3.0, "Somebody woke me"), OTHER(4.0, "Something else");

    companion object {
        val answers = entries.map { Answer(it.value, it.text) }
    }
}

/** Answers by the day they are about. Those in [Journal.MORNING] are about a morning, a [Question] about the day before it. */
typealias Answers = Map<Metric, Map<LocalDate, Double>>

/** The mornings after a night that something unusual disturbed. Not answered is not unusual. */
val Answers.unusual: Set<LocalDate> get() = this[Metric.UNUSUAL_NIGHT].orEmpty().filterValues { it != Disturbance.NONE.value }.keys

/** What the person wants to be asked. [on]: null until they have decided. */
data class Journal(val on: Boolean? = null, val asked: Set<Question> = Question.SUGGESTED) {
    /** In the order in which they are asked. */
    val questions get() = Question.entries.filter { it in asked }

    fun open(morning: LocalDate, answers: Answers): List<Metric> =
        MORNING.filter { answers[it]?.containsKey(morning) != true } +
            questions.map { it.metric }.filter { answers[it]?.containsKey(morning.minusDays(1)) != true }

    /**
     * Whether the values of today wait, so that they do not change the answer. Not at night, before the
     * day has begun, and not again on a day that is [done]: saved or skipped, whatever became of the answer.
     */
    fun hides(now: LocalDateTime, answers: Answers, done: LocalDate?): Boolean =
        now.toLocalDate().let { on == true && morning(now) == it && done != it && open(it, answers).any(MORNING::contains) }

    fun encode(): String = (if (on == true) "on" else "off") + ":" + questions.joinToString(",") { it.name }

    companion object {
        /** What is asked about the morning and its night, whatever else somebody chose. */
        val MORNING = Rating.entries.map { it.metric } + Metric.UNUSUAL_NIGHT

        /** Until then somebody who is still awake is asked about the morning before. */
        private const val BEGINS = 4L

        /** The newest morning that can be asked about. */
        fun morning(now: LocalDateTime): LocalDate = now.minusHours(BEGINS).toLocalDate()

        /** Leaves out what this version does not know. */
        fun decode(text: String): Journal {
            val names = text.substringAfter(':', "").split(',')
            return Journal(text.substringBefore(':') == "on", Question.entries.filterTo(mutableSetOf()) { it.name in names })
        }
    }
}
