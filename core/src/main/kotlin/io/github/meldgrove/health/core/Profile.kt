package io.github.meldgrove.health.core

import java.time.DateTimeException
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/** As the formula for body fat knows it. The names are stored and never change. */
enum class Sex(val title: String) { FEMALE("Female"), MALE("Male") }

/** What hardly ever changes about a person. Null: not told. [height] in cm, [sleepNeed] in milliseconds. */
data class Profile(
    val birthday: LocalDate? = null, val sex: Sex? = null, val height: Double? = null, val heartMedicine: Boolean? = null, val hand: Side? = null, val sleepNeed: Long? = null,
) {
    fun age(today: LocalDate): Int? = birthday?.let { ChronoUnit.YEARS.between(it, today).toInt() }

    /**
     * What is usual at this age (Tanaka 2001): people of the same age differ by 10 and more. Null
     * with a medicine that holds the heart rate down.
     */
    fun highestHeartRate(today: LocalDate): Int? = if (heartMedicine == true) null else age(today)?.let { (208 - .7 * it).roundToInt() }

    /** What is not told here comes from the [other] one. */
    fun filledFrom(other: Profile) = Profile(
        birthday ?: other.birthday, sex ?: other.sex, height ?: other.height, heartMedicine ?: other.heartMedicine, hand ?: other.hand, sleepNeed ?: other.sleepNeed,
    )

    fun json(): JsonObject = JsonObject(mapOf(
        "birthday" to JsonPrimitive(birthday?.toString()), "sex" to JsonPrimitive(sex?.name?.lowercase()), "height" to JsonPrimitive(height),
        "heartMedicine" to JsonPrimitive(heartMedicine), "hand" to JsonPrimitive(hand?.name?.lowercase()), "sleepNeed" to JsonPrimitive(sleepNeed),
    ))

    companion object {
        /** In cm. Anything else is a typing mistake. */
        val HEIGHTS = 100..250
        private const val OLDEST = 120L

        /** Leaves out what this version does not know. */
        fun of(json: JsonObject): Profile {
            fun value(name: String) = json[name] as? JsonPrimitive
            fun <T : Enum<T>> List<T>.named(name: String) = find { it.name.lowercase() == value(name)?.contentOrNull }
            return Profile(
                value("birthday")?.contentOrNull?.let { try { LocalDate.parse(it) } catch (_: DateTimeException) { null } }, Sex.entries.named("sex"), value("height")?.doubleOrNull,
                value("heartMedicine")?.booleanOrNull, Side.entries.named("hand"), value("sleepNeed")?.longOrNull,
            )
        }

        fun decode(text: String): Profile? = try { (Json.parseToJsonElement(text) as? JsonObject)?.let(::of) } catch (_: SerializationException) { null }

        /** Null if there is no such day, or nobody living was born on it. */
        fun birthday(day: String, month: String, year: String, today: LocalDate): LocalDate? {
            val (y, m, d) = listOf(year, month, day).map { text -> text.trim().takeIf { NUMBER.matches(it) }?.toInt() ?: return null }
            return try { LocalDate.of(y, m, d) } catch (_: DateTimeException) { null }?.takeIf { it <= today && it > today.minusYears(OLDEST) }
        }

        fun height(text: String): Double? = decimal(text)?.takeIf { it >= HEIGHTS.first && it <= HEIGHTS.last }

        private val NUMBER = Regex("[0-9]{1,4}")
    }
}

/**
 * What this app works out from the height and a tape. Every day on which one of the numbers was
 * measured gets a value, with the newest of the others, unless one of them is more than [APART] days older.
 */
class Shape(private val profile: Profile, private val values: Map<Measure, Map<LocalDate, DayValue>>) {
    /** What has to be measured. Empty while the sex is not known, if that decides it. */
    fun parts(measure: Measure): List<Measure> = when {
        measure == Measure.WAIST_TO_HEIGHT -> listOf(Measure.WAIST)
        profile.sex == Sex.MALE -> listOf(Measure.WAIST, Measure.NECK)
        profile.sex == Sex.FEMALE -> listOf(Measure.NARROW_WAIST, Measure.HIPS, Measure.NECK)
        else -> emptyList()
    }

    /** What a value of now still needs, in words: what was never told or measured, or too long before the rest. */
    fun missing(measure: Measure): List<String> {
        val parts = parts(measure)
        val newest = parts.associateWith { values[it]?.keys?.maxOrNull() }
        val last = newest.values.filterNotNull().maxOrNull()
        return listOfNotNull("your height".takeIf { profile.height == null }, "your sex".takeIf { parts.isEmpty() }) +
            parts.filter { part -> newest[part].let { it == null || it < last!!.minusDays(APART) } }.map { it.inText }
    }

    fun days(measure: Measure): Map<LocalDate, DayValue> {
        val height = profile.height ?: return emptyMap()
        val parts = parts(measure).map { values[it].orEmpty().toSortedMap() }
        return parts.flatMap { it.keys }.distinct().mapNotNull { day ->
            val (numbers, sources) = parts.map { all ->
                (0..APART).firstNotNullOfOrNull { all[day.minusDays(it)] } ?: return@mapNotNull null
            }.let { found -> found.map { it.value } to found.map { it.source } }
            val value = when {
                measure == Measure.WAIST_TO_HEIGHT -> numbers[0] / height
                profile.sex == Sex.MALE -> bodyFatOfMen(height, numbers[0], numbers[1])
                else -> bodyFatOfWomen(height, numbers[0], numbers[1], numbers[2])
            }
            value?.let { day to DayValue(day, sources.first(), it) }
        }.toMap()
    }

    companion object {
        const val APART = 28L
    }
}

/** In percent, all else in cm: the formulas of the US Navy (Hodgdon and Beckett 1984). Null if the numbers can't belong to one person. */
private fun bodyFatOfMen(height: Double, waist: Double, neck: Double): Double? = bodyFat(1.0324, .19077, waist - neck, .15456, height)
private fun bodyFatOfWomen(height: Double, waist: Double, hips: Double, neck: Double): Double? = bodyFat(1.29579, .35004, waist + hips - neck, .221, height)

private fun bodyFat(base: Double, forGirth: Double, girth: Double, forHeight: Double, height: Double): Double? =
    if (girth <= 0) null else (495 / (base - forGirth * log10(girth) + forHeight * log10(height)) - 450).takeIf { it >= 2 && it <= 70 }
