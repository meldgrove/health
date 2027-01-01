package io.github.meldgrove.health.core

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SitesTest {
    private val today = LocalDate.of(2026, 3, 1)

    /** When each value was measured last, in days before today. */
    private fun newest(vararg ago: Pair<Measure, Long>): (Measure) -> LocalDate? = { measure -> ago.toMap()[measure]?.let(today::minusDays) }

    @Test
    fun `numbers with a point or a comma, and no typing mistakes`() {
        assertEquals(listOf(82.0, 82.5, 82.5, 82.0), listOf("82", "82.5", " 82,5 ", "82,").map(Site.WAIST::parse))
        for (text in listOf("", "8.2", "820", "-82", "82.555", "8 2", "1e2", "NaN", "82d", "٨٢")) assertNull(text, Site.WAIST.parse(text))
        assertEquals("33 cm is an arm, but no waist", listOf(33.0, null), listOf(Site.UPPER_ARM, Site.WAIST).map { it.parse("33") })
    }

    @Test
    fun `every value has a place, and only the tape its unit`() {
        for (site in Site.entries) for (measure in site.measures) {
            assertEquals(site, Site.of(measure))
            assertTrue(measure.text(50.0), measure.text(50.0).endsWith(" ${site.unit}"))
            assertEquals(site != Site.WEIGHT, measure.tape)
            assertEquals("one tape value before is enough to compare with", if (measure.tape) 1 else 7, measure.enough(Period.MONTH))
        }
        assertNull(Site.of(Measure.MUSCLE))
    }

    @Test
    fun `a value is due again after its days`() {
        val asked = Asked()
        fun due(site: Site, vararg ago: Pair<Measure, Long>) = asked.due(site, today, newest(*ago))
        assertTrue("every time, even twice a day", due(Site.WEIGHT, Measure.WEIGHT to 0))
        assertTrue("never measured", due(Site.WAIST))
        assertFalse(due(Site.WAIST, Measure.WAIST to 6))
        assertTrue(due(Site.WAIST, Measure.WAIST to 7))
        assertFalse(due(Site.CHEST, Measure.CHEST to 27))
        assertTrue(due(Site.CHEST, Measure.CHEST to 28))
        assertFalse(asked.set(Site.WAIST, Rhythm.NEVER).due(Site.WAIST, today, newest()))
    }

    @Test
    fun `one arm is enough, unless both are wanted`() {
        val right = newest(Measure.RIGHT_UPPER_ARM to 1)
        assertEquals(listOf(Measure.RIGHT_UPPER_ARM), Asked().measures(Site.UPPER_ARM))
        assertFalse(Asked().due(Site.UPPER_ARM, today, right))
        val left = Asked().set(Site.UPPER_ARM, side = Side.LEFT)
        assertEquals(listOf(Measure.LEFT_UPPER_ARM), left.measures(Site.UPPER_ARM))
        assertTrue(left.due(Site.UPPER_ARM, today, right))
        val both = left.set(Site.UPPER_ARM, side = Side.BOTH)
        assertEquals(Site.UPPER_ARM.measures, both.measures(Site.UPPER_ARM))
        assertTrue(both.due(Site.UPPER_ARM, today, right))
        assertEquals("the rhythm stays", Rhythm.MONTHLY, both.rhythm(Site.UPPER_ARM))
    }

    @Test
    fun `reminds only of what somebody measures`() {
        assertEquals("nobody who only looks is asked to measure", emptyList<Site>(), Asked().overdue(today, null, newest()))
        val some = newest(Measure.WEIGHT to 9, Measure.WAIST to 9, Measure.CHEST to 9, Measure.RIGHT_THIGH to 40, Measure.LEFT_UPPER_ARM to 40)
        assertEquals("not of what is asked every time", listOf(Site.WAIST, Site.THIGH), Asked().overdue(today, null, some))
        assertEquals("only the side that is measured", emptyList<Site>(), Asked().set(Site.UPPER_ARM, side = Side.BOTH).overdue(today, null, newest(Measure.RIGHT_UPPER_ARM to 1)))
        assertEquals(listOf(Site.WEIGHT, Site.THIGH), Asked().set(Site.WEIGHT, Rhythm.WEEKLY).set(Site.WAIST, Rhythm.NEVER).overdue(today, null, some))
    }

    @Test
    fun `the narrowest waist is only for the formula for women`() {
        val old = newest(Measure.NARROW_WAIST to 40, Measure.NECK to 40)
        assertEquals(listOf(Site.NARROW_WAIST, Site.NECK), Asked().overdue(today, Sex.FEMALE, old))
        for (sex in listOf(null, Sex.MALE)) assertEquals(listOf(Site.NECK), Asked().overdue(today, sex, old))
    }

    @Test
    fun `the choice is kept`() {
        val asked = Asked().set(Site.UPPER_ARM, Rhythm.WEEKLY, Side.BOTH).set(Site.CHEST, Rhythm.NEVER)
        assertEquals("UPPER_ARM:WEEKLY:BOTH,CHEST:NEVER:RIGHT", asked.encode())
        assertEquals(asked, Asked.decode(asked.encode()))
        assertEquals(Asked(), Asked.decode(""))
        assertEquals("what this version does not know", Asked().set(Site.HIPS, Rhythm.WEEKLY), Asked.decode("CALF:WEEKLY:RIGHT,WAIST:DAILY:RIGHT,HIPS:WEEKLY"))
    }
}
