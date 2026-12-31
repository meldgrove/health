package io.github.meldgrove.health.core

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which sessions are one workout is in vectors/numbers.json. */
class RecordingsTest {
    private fun session(from: Long, to: Long) = Session(SessionType.ACTIVITY, from * MINUTE, to * MINUTE, 0)

    @Test
    fun `time that two workouts share counts once, whoever recorded them`() {
        val day = LocalDate.ofEpochDay(0)
        val time = timeActive(listOf("b" to session(300, 330), "a" to session(100, 160), "b" to session(150, 170), "b" to session(110, 120), "a" to session(1440, 1450)))
        assertEquals(mapOf(day to 100.0 * MINUTE, day.plusDays(1) to 10.0 * MINUTE), time.mapValues { it.value.value })
    }

    @Test
    fun `a choice between sources has short names`() {
        val names = listOf("app", "app/Concept2 PM5", "app/Polar H10/strap", "app//manual").map { source -> shortText(source) { "App" } }
        assertEquals(listOf("App", "Concept2 PM5", "Polar H10", "Manual entry"), names)
    }
}
