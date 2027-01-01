package io.github.meldgrove.health.core

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** How often a value is asked for. [days]: so many after the last time it is due again. Null: never. */
enum class Rhythm(val title: String, val days: Long?) { ALWAYS("Every time", 0), WEEKLY("Weekly", 7), MONTHLY("4 weeks", 28), NEVER("Never", null) }

enum class Side(val title: String) { RIGHT("Right"), LEFT("Left"), BOTH("Both") }

/**
 * What somebody can measure and type in. With two [measures], the right side is
 * the first one. A number outside [low] and [high] is a typing mistake. The
 * names are stored and never change.
 */
enum class Site(val title: String, val measures: List<Measure>, val rhythm: Rhythm, val low: Int, val high: Int) {
    WEIGHT("Weight", listOf(Measure.WEIGHT), Rhythm.ALWAYS, 20, 400),
    WAIST("Waist", listOf(Measure.WAIST), Rhythm.WEEKLY, 40, 250),
    NARROW_WAIST("Narrowest waist", listOf(Measure.NARROW_WAIST), Rhythm.MONTHLY, 40, 250),
    CHEST("Chest", listOf(Measure.CHEST), Rhythm.MONTHLY, 40, 250),
    HIPS("Hips", listOf(Measure.HIPS), Rhythm.MONTHLY, 40, 250),
    NECK("Neck", listOf(Measure.NECK), Rhythm.MONTHLY, 20, 80),
    UPPER_ARM("Upper arm", listOf(Measure.RIGHT_UPPER_ARM, Measure.LEFT_UPPER_ARM), Rhythm.MONTHLY, 10, 100),
    THIGH("Thigh", listOf(Measure.RIGHT_THIGH, Measure.LEFT_THIGH), Rhythm.MONTHLY, 20, 150);

    val sides get() = measures.size > 1
    val unit get() = if (this == WEIGHT) "kg" else "cm"

    /** The number in [text] with a point or a comma. Null if it is none, or not one of this site. */
    fun parse(text: String): Double? = decimal(text)?.takeIf { it in low.toDouble()..high.toDouble() }

    /** Only the formula for women needs the waist at its narrowest place. */
    fun suits(sex: Sex?) = this != NARROW_WAIST || sex == Sex.FEMALE

    companion object {
        fun of(measure: Measure): Site? = entries.find { measure in it.measures }
    }
}

private val NUMBER = Regex("[0-9]{1,3}([.,][0-9]{0,2})?")

/** A number as somebody types it, with a point or a comma. */
internal fun decimal(text: String): Double? = text.trim().takeIf(NUMBER::matches)?.replace(',', '.')?.toDouble()

/** What the person wants to be asked for. */
data class Asked(private val all: Map<Site, Pair<Rhythm, Side>> = emptyMap()) {
    fun rhythm(site: Site): Rhythm = all[site]?.first ?: site.rhythm

    fun side(site: Site): Side = all[site]?.second ?: Side.RIGHT

    fun set(site: Site, rhythm: Rhythm = rhythm(site), side: Side = side(site)) = Asked(all + (site to (rhythm to side)))

    fun measures(site: Site): List<Measure> = when {
        !site.sides || side(site) == Side.BOTH -> site.measures
        else -> listOf(site.measures[side(site).ordinal])
    }

    /** Whether to ask on a [day]. [newest]: when each value was measured last, up to that day. */
    fun due(site: Site, day: LocalDate, newest: (Measure) -> LocalDate?): Boolean {
        val days = rhythm(site).days ?: return false
        return measures(site).any { measure -> newest(measure).let { it == null || ChronoUnit.DAYS.between(it, day) >= days } }
    }

    /** What Today reminds of. Not what is asked every time anyway, and nothing the person has never measured, also not the other arm. */
    fun overdue(day: LocalDate, sex: Sex?, newest: (Measure) -> LocalDate?): List<Site> =
        Site.entries.filter { site -> site.suits(sex) && rhythm(site) != Rhythm.ALWAYS && measures(site).any { newest(it) != null } && due(site, day) { newest(it) ?: day } }

    fun encode(): String = all.entries.joinToString(",") { (site, it) -> "${site.name}:${it.first.name}:${it.second.name}" }

    companion object {
        /** Leaves out what this version does not know. */
        fun decode(text: String) = Asked(
            text.split(',').mapNotNull { part ->
                val names = part.split(':')
                val site = Site.entries.find { it.name == names[0] } ?: return@mapNotNull null
                val rhythm = Rhythm.entries.find { it.name == names.getOrNull(1) } ?: return@mapNotNull null
                site to (rhythm to (Side.entries.find { it.name == names.getOrNull(2) } ?: Side.RIGHT))
            }.toMap(),
        )
    }
}
