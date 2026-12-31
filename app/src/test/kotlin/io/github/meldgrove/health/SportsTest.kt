package io.github.meldgrove.health

import android.health.connect.datatypes.ExerciseSessionType
import io.github.meldgrove.health.core.Sport
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class SportsTest {
    private val types = ExerciseSessionType::class.java.fields.filter { it.name.startsWith("EXERCISE_SESSION_TYPE_") }.associate { it.name.removePrefix("EXERCISE_SESSION_TYPE_") to it.getInt(null) }

    @Test
    fun `every kind Health Connect knows has its own name`() {
        val named = types - setOf("UNKNOWN", "OTHER_WORKOUT")
        assertEquals(60, named.size)
        assertEquals(emptyList<String>(), named.filter { sport(it.value) == Sport.OTHER }.keys.toList())
        assertEquals(60, named.values.map(::sport).toSet().size)
    }

    @Test
    fun `what has no kind stays an activity`() =
        assertEquals(listOf(Sport.OTHER, Sport.OTHER, Sport.OTHER), listOf(types.getValue("UNKNOWN"), types.getValue("OTHER_WORKOUT"), 9999).map(::sport))

    @Test
    fun `indoors and outdoors are told apart`() = assertEquals(
        listOf("Running", "Treadmill", "Cycling", "Indoor cycling", "Rowing", "Rowing machine", "Open water swimming", "Pool swimming"),
        listOf("RUNNING", "RUNNING_TREADMILL", "BIKING", "BIKING_STATIONARY", "ROWING", "ROWING_MACHINE", "SWIMMING_OPEN_WATER", "SWIMMING_POOL").map { sport(types.getValue(it)).title },
    )
}
