package io.github.meldgrove.health.core

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProfileTest {
    private val today = LocalDate.of(2026, 3, 1)

    @Test
    fun `what was told is kept, and what was not stays open`() {
        for (profile in listOf(Profile(), Profile(LocalDate.of(1988, 4, 12), Sex.FEMALE, 170.5, false, Side.BOTH, 7 * HOUR))) assertEquals(profile, Profile.decode(profile.json().toString()))
        assertEquals("what this version does not know", Profile(height = 180.0), Profile.decode("""{"sex":"other","height":180,"birthday":"soon","hand":3,"eyes":"blue"}"""))
        assertNull(Profile.decode("nothing"))
        assertEquals(Profile(sex = Sex.MALE, height = 180.0, heartMedicine = false), Profile(height = 180.0, heartMedicine = false).filledFrom(Profile(sex = Sex.MALE, height = 170.0, heartMedicine = true)))
    }

    @Test
    fun `no typing mistakes`() {
        assertEquals(LocalDate.of(1988, 4, 2), Profile.birthday(" 2", "04", "1988", today))
        assertEquals("a leap day", LocalDate.of(1988, 2, 29), Profile.birthday("29", "2", "1988", today))
        for ((day, month, year) in listOf(listOf("29", "2", "1989"), listOf("2", "3", "2026"), listOf("1", "1", "88"), listOf("1", "", "1988"), listOf("1", "1", "1890"))) assertNull("$day.$month.$year", Profile.birthday(day, month, year, today))
        assertEquals(listOf(180.0, 170.5, null, null, null), listOf("180", "170,5", "1.8", "18", "").map(Profile::height))
    }

    @Test
    fun `the highest heart rate goes by the age`() {
        val born = Profile(LocalDate.of(1986, 3, 2))
        assertEquals("39 until tomorrow", listOf(39, 40), listOf(today, today.plusDays(1)).map(born::age))
        assertEquals(180, born.highestHeartRate(today.plusDays(1)))
        assertNull(born.copy(heartMedicine = true).highestHeartRate(today))
        assertNull(Profile().highestHeartRate(today))
    }

    private fun shape(profile: Profile, vararg ago: Triple<Measure, Long, Double>) =
        Shape(profile, ago.groupBy { it.first }.mapValues { (_, all) -> all.associate { (_, days, value) -> today.minusDays(days).let { it to DayValue(it, TYPED, value) } } })

    @Test
    fun `says what is missing`() {
        val man = Profile(sex = Sex.MALE, height = 180.0)
        assertEquals(listOf("your height", "your sex"), shape(Profile()).missing(Measure.BODY_FAT_ESTIMATE))
        assertEquals(listOf("your height", "waist"), shape(Profile()).missing(Measure.WAIST_TO_HEIGHT))
        assertEquals(listOf("narrowest waist", "hips", "neck"), shape(man.copy(sex = Sex.FEMALE), Triple(Measure.WAIST, 0, 80.0)).missing(Measure.BODY_FAT_ESTIMATE))
        val close = shape(man, Triple(Measure.WAIST, 0, 90.0), Triple(Measure.NECK, 28, 38.0))
        assertEquals(emptyList<String>() to setOf(today), close.missing(Measure.BODY_FAT_ESTIMATE) to close.days(Measure.BODY_FAT_ESTIMATE).keys)
        val apart = shape(man, Triple(Measure.WAIST, 0, 90.0), Triple(Measure.NECK, 29, 38.0))
        assertEquals(listOf("neck") to emptySet<LocalDate>(), apart.missing(Measure.BODY_FAT_ESTIMATE) to apart.days(Measure.BODY_FAT_ESTIMATE).keys)
    }

    @Test
    fun `a share has two digits, also on a chart`() {
        assertEquals("0.49", Measure.WAIST_TO_HEIGHT.text(.4861))
        assertEquals(listOf("0.48", "0.50", "0.52"), Measure.WAIST_TO_HEIGHT.ticks(.47, .525).map(Measure.WAIST_TO_HEIGHT::short))
    }
}
