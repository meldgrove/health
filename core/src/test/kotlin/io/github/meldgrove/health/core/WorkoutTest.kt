package io.github.meldgrove.health.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkoutTest {
    private val session = Session(SessionType.ACTIVITY, 0, 30 * MINUTE, 0, "Rudern")
    private fun sample(metric: Metric, from: Long, to: Long, value: Double) = Sample(metric, from * MINUTE, to * MINUTE, 0, value)
    private fun workout(vararg samples: Sample) = Workout(session, samples.groupBy { it.metric })
    private fun sport(it: Sport) = sample(Metric.SPORT, 0, 30, it.id.toDouble())

    @Test
    fun `a total and its parts do not count twice`() {
        val parts = (0L until 30).map { sample(Metric.DISTANCE, it, it + 1, 200.0) }
        assertEquals(6000.0, total(parts)!!, 0.0)
        assertEquals(6000.0, total(parts.drop(1) + sample(Metric.DISTANCE, 0, 30, 6000.0))!!, 0.0)
        assertNull(total(emptyList()))
    }

    @Test
    fun `rowing counts in meters and pace per 500 meters`() {
        val rowing = workout(sport(Sport.ROWING), sample(Metric.DISTANCE, 0, 30, 7200.0), sample(Metric.POWER, 1, 1, 0.0), sample(Metric.POWER, 2, 2, 200.0))
        assertEquals(
            listOf(Workout.Fact("Distance", "7,200 m"), Workout.Fact("Average pace", "2:05 /500 m"), Workout.Fact("Average power", "100 W")), rowing.facts,
        )
    }

    @Test
    fun `without a distance the pace comes from the readings`() {
        val run = workout(sport(Sport.RUNNING), sample(Metric.SPEED, 1, 1, 3.0), sample(Metric.SPEED, 2, 2, 3.5))
        assertEquals(listOf(Workout.Fact("Average pace", "5:08 /km")), run.facts)
        assertEquals(false, run.speedFromDistance)
    }

    @Test
    fun `nothing measured shows nothing instead of zero`() = assertEquals(emptyList<Workout.Fact>(), workout().facts)

    @Test
    fun `speed is written as the sport counts`() {
        assertEquals("36.0 km/h", Sport.CYCLING.speed(10.0))
        assertEquals("1:40 /100 m", Sport.SWIMMING.speed(1.0))
        assertEquals("standing", Sport.RUNNING.speed(0.0))
        assertEquals(listOf("850 m", "12.35 km"), listOf(850.0, 12_345.0).map(Sport.RUNNING::distance))
    }

    @Test
    fun `indoors counts as outdoors does`() {
        for ((inside, outside) in listOf(Sport.TREADMILL to Sport.RUNNING, Sport.INDOOR_CYCLING to Sport.CYCLING, Sport.ROWING_MACHINE to Sport.ROWING, Sport.POOL_SWIMMING to Sport.OPEN_WATER_SWIMMING)) {
            assertEquals(outside.speed(2.0), inside.speed(2.0))
            assertEquals(outside.distance(1500.0), inside.distance(1500.0))
        }
    }

    @Test
    fun `the person can say what the source does not know`() {
        assertEquals(Sport.OF_STRENGTH, Sport.choices(Sport.WEIGHTLIFTING))
        assertEquals(emptyList<Sport>(), Sport.choices(Sport.RUNNING))
        val all = Sport.choices(Sport.OTHER)
        assertEquals(Sport.OF_STRENGTH + Sport.AMERICAN_FOOTBALL, all.take(6))
        assertEquals(Sport.entries.toSet() - Sport.OTHER - Sport.SWIMMING, all.toSet())
    }

    @Test
    fun `an activity counts as what the person chose`() {
        val unknown = mapOf(Metric.SPORT to listOf(sport(Sport.OTHER)), Metric.DISTANCE to listOf(sample(Metric.DISTANCE, 0, 30, 6000.0)))
        assertEquals("12.0 km/h", Workout(session, unknown).facts.last().value)
        val run = Workout(session, unknown, Sport.RUNNING)
        assertEquals(Workout.Fact("Average pace", "5:00 /km"), run.facts.last())
        assertEquals(Sport.OTHER, run.own)
    }

    @Test
    fun `the stored numbers stay the same`() {
        assertEquals(Sport.entries.size, Sport.entries.map { it.id }.toSet().size)
        assertEquals(
            listOf(Sport.OTHER, Sport.ROWING, Sport.STRENGTH, Sport.WALKING, Sport.RUNNING, Sport.CYCLING, Sport.HIKING, Sport.SWIMMING, Sport.YOGA),
            (0..8).map { id -> Sport.entries.first { it.id == id } },
        )
    }
}
