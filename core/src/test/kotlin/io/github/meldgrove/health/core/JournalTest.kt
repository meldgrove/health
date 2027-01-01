package io.github.meldgrove.health.core

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JournalTest {
    private val today = LocalDate.of(2026, 3, 10)
    private val yesterday = today.minusDays(1)
    private val morning = today.atTime(7, 0)
    private val journal = Journal(true, setOf(Question.STRESS, Question.ALCOHOL))

    @Test
    fun `a larger value is more, longer or later`() {
        for (it in Scale.entries) assertEquals(it.name, it.answers.map { answer -> answer.value }.distinct().sorted(), it.answers.map { answer -> answer.value })
        for (it in Question.entries) it.none?.let { none -> assertTrue(it.name, it.scale.answers.first().let { first -> first.value == none && first.text in listOf("No", "None") }) }
        assertNull("nobody knows when somebody ate", Question.MEAL_TO_SLEEP.none)
        assertNull("0 is less than half an hour here", Question.SCREEN_TO_SLEEP.none)
    }

    @Test
    fun `each question has a type of its own`() =
        assertEquals(Question.entries.size + 4, (Question.entries.map { it.metric } + Journal.MORNING).distinct().size)

    @Test
    fun `asks for the morning and the day before it`() {
        assertEquals(Journal.MORNING + Metric.ALCOHOL + Metric.STRESS, journal.open(today, emptyMap()))
        val answers = mapOf(Metric.FEELING to mapOf(yesterday to 6.0), Metric.ALCOHOL to mapOf(yesterday to 0.0), Metric.STRESS to mapOf(today to 1.0))
        assertEquals("no is an answer", Journal.MORNING + Metric.STRESS, journal.open(today, answers))
    }

    @Test
    fun `hides the values until the morning is answered or the day is done`() {
        val rated = Journal.MORNING.associateWith { mapOf(today to 0.0) }
        assertTrue(journal.hides(morning, emptyMap(), yesterday))
        assertFalse("other questions may wait", journal.hides(morning, rated, null))
        assertTrue("seeing the values would change the rating", journal.hides(morning, rated - Metric.READINESS, null))
        assertFalse("also when an answer was deleted later", journal.hides(morning, emptyMap(), today))
        assertFalse(journal.copy(on = false).hides(morning, emptyMap(), null))
        assertFalse(Journal().hides(morning, emptyMap(), null))
    }

    @Test
    fun `the day begins at four`() {
        assertFalse(journal.hides(today.atTime(3, 59), emptyMap(), null))
        assertTrue(journal.hides(today.atTime(4, 0), emptyMap(), null))
        assertEquals(yesterday, Journal.morning(today.atTime(1, 0)))
    }

    @Test
    fun `remembers what is asked`() {
        assertEquals(journal, Journal.decode(journal.encode()))
        assertEquals(Journal(false, emptySet()), Journal.decode(Journal(false, emptySet()).encode()))
        assertEquals("from a newer version", Journal(true, setOf(Question.SEX)), Journal.decode("on:SOMETHING,SEX"))
        assertEquals("no longer asked", Journal(true, setOf(Question.ALCOHOL)), Journal.decode("on:ALCOHOL,LAST_MEAL"))
    }
}
