package io.github.meldgrove.health.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkoutTest {
    private val session = Session(SessionType.ACTIVITY, 0, 30 * MINUTE, 0, "Rudern")
    private fun sample(metric: Metric, from: Long, to: Long, value: Double) = Sample(metric, from * MINUTE, to * MINUTE, 0, value)
    private fun workout(vararg samples: Sample) = Workout("a", session, samples.groupBy { it.metric })
    private fun sport(it: Sport) = sample(Metric.SPORT, 0, 30, it.id.toDouble())

    @Test
    fun `a total and its parts do not count twice`() {
        val parts = (0L until 30).map { sample(Metric.DISTANCE, it, it + 1, 200.0) }
        assertEquals(6000.0, total(parts)!!, 0.0)
        assertEquals(6000.0, total(parts.drop(1) + sample(Metric.DISTANCE, 0, 30, 6000.0))!!, 0.0)
        assertEquals("only the rest of one that lasts longer", 300.0, total(listOf(sample(Metric.DISTANCE, 0, 10, 200.0), sample(Metric.DISTANCE, 5, 15, 200.0)))!!, 0.0)
        assertNull(total(emptyList()))
    }

    @Test
    fun `rowing counts in meters and pace per 500 meters`() {
        val rowing = workout(sport(Sport.ROWING), sample(Metric.DISTANCE, 0, 30, 7200.0), sample(Metric.POWER, 1, 1, 0.0), sample(Metric.POWER, 2, 2, 200.0))
        assertEquals(
            listOf(Workout.Fact(Detail.DISTANCE, "Distance", "7,200 m"), Workout.Fact(Detail.DISTANCE, "Average pace", "2:05 /500 m"), Workout.Fact(Detail.POWER, "Average power", "100 W")), rowing.facts,
        )
    }

    @Test
    fun `without a distance the pace comes from the readings`() {
        val run = workout(sport(Sport.RUNNING), sample(Metric.SPEED, 1, 1, 3.0), sample(Metric.SPEED, 2, 2, 3.5))
        assertEquals(listOf(Workout.Fact(Detail.DISTANCE, "Average pace", "5:08 /km")), run.facts)
        assertEquals(false, run.speedFromDistance)
    }

    @Test
    fun `a distance of only a part of the time gives the pace of that part`() {
        fun run(until: Long) = workout(sport(Sport.RUNNING), sample(Metric.DISTANCE, 0, until, 2000.0))
        assertEquals(listOf("5:00 /km", "15:00 /km"), listOf(10L, 20L).map { run(it).facts.last().value })
        assertEquals(listOf(10 * MINUTE, null), listOf(10L, 20L).map { run(it).distanceTime })
    }

    @Test
    fun `what the lead did not measure comes from the next one that did`() {
        val rower = workout(sport(Sport.ROWING), sample(Metric.DISTANCE, 0, 30, 7200.0), sample(Metric.TOTAL_CALORIES, 0, 30, 400.0))
        val band = Workout("band", session, listOf(sample(Metric.DISTANCE, 0, 30, 90.0), sample(Metric.ACTIVE_CALORIES, 0, 30, 300.0), sample(Metric.SPEED, 1, 1, 1.0), sample(Metric.STEP_CADENCE, 1, 1, 24.0)).groupBy { it.metric })
        val both = Combined(rower, listOf(band))
        assertEquals("never two kinds of calories from two devices", listOf("7,200 m", "2:05 /500 m", "24 steps/min", "400 kcal"), both.facts.map { it.value })
        assertEquals(mapOf("band" to listOf(Detail.CADENCE)), both.borrowed)
        assertNull("the same time", Combined(workout(), listOf(rower)).speedTime)
        assertEquals("over the time of the one that measured the distance", 30 * MINUTE, Combined(Workout("b", session.copy(end = 20 * MINUTE), emptyMap()), listOf(rower)).speedTime)
        assertEquals("no curve from another device than the distance", emptyList<Sample>(), both.readings(Metric.SPEED))
        assertEquals("in the units of the lead", listOf("8:20 /500 m"), Combined(workout(sport(Sport.ROWING)), listOf(Workout("band", session, mapOf(Metric.SPEED to listOf(sample(Metric.SPEED, 1, 1, 1.0)))))).facts.map { it.value })
    }

    @Test
    fun `nothing measured shows nothing instead of zero`() = assertEquals(emptyList<Workout.Fact>(), workout().facts)

    @Test
    fun `speed is written as the sport counts`() {
        assertEquals("36.0 km/h", Sport.CYCLING.speed(10.0))
        assertEquals("1:40 /100 m", Sport.SWIMMING.speed(1.0))
        assertEquals(listOf("standing", "0.6 km/h"), listOf(0.0, 200 / 1200.0).map(Sport.RUNNING::speed))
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
        assertEquals("12.0 km/h", Workout("a", session, unknown).facts.last().value)
        val run = Workout("a", session, unknown, Sport.RUNNING)
        assertEquals(Workout.Fact(Detail.DISTANCE, "Average pace", "5:00 /km"), run.facts.last())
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
