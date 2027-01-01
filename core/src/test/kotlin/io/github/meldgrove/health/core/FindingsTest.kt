package io.github.meldgrove.health.core

import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FindingsTest {
    private val today = LocalDate.of(2026, 12, 31)
    private val mornings = (0L until Finding.DAYS).map(today::minusDays)

    /** By the morning after the day. */
    private fun answers(question: Question, answer: (Int) -> Double?) =
        question.metric to mornings.mapIndexedNotNull { i, day -> answer(i)?.let { day.minusDays(1) to it } }.toMap()

    private fun nights(source: (Int) -> String = { "band" }, value: (Int) -> Double) = mornings.mapIndexed { i, day -> day to DayValue(day, source(i), value(i)) }.toMap()

    private fun List<Finding>.of(question: Question, outcome: Outcome) = single { it.question == question }.compared.single { it.outcome == outcome }

    @Test
    fun `shows what is clearly different, and the rest as not clear`() {
        val random = Random(1)
        val drinks = List(mornings.size) { if (it % 6 == 0) 3.0 else 0.0 }
        val found = Finding.of(
            mapOf(Measure.HRV to nights { 50 - 4 * drinks[it] + random.nextInt(-8, 9) }, Measure.RESTING to nights { 50.0 + random.nextInt(-5, 6) }),
            mapOf(answers(Question.ALCOHOL, drinks::get)), today,
        )
        val hrv = found.of(Question.ALCOHOL, Outcome.HRV)
        assertEquals(true, hrv.clear)
        assertEquals(listOf("0.5 or more" to 30, "None" to 150), listOf(hrv.more, hrv.less).map { it.name to it.values.size })
        assertTrue(hrv.more.middle!! < hrv.less.middle!!)
        assertEquals(false, found.of(Question.ALCOHOL, Outcome.RESTING).clear)
        assertNull("nothing measured", found.of(Question.ALCOHOL, Outcome.SLEEP).clear)
        assertEquals(listOf(Outcome.HRV), found.single().clear.map { it.outcome })
    }

    @Test
    fun `a difference that turns out too small does not hide another`() {
        /** So many of both sides are rated 8, the others 7, evenly over the time. */
        fun rated(question: Question, rating: Rating, from: Int, more: Int, less: Int): Map<Metric, Map<LocalDate, Double>> {
            val days = mornings.subList(from, from + 90)
            val (with, without) = days.withIndex().partition { it.index % 9 == 4 }.let { (a, b) -> a.map { it.value } to b.map { it.value } }
            fun eight(side: List<LocalDate>, count: Int) = side.withIndex().associate { (i, day) -> day to if ((i + 1) * count / side.size > i * count / side.size) 8.0 else 7.0 }
            return mapOf(question.metric to days.associate { it.minusDays(1) to if (it in with) 1.0 else 0.0 }, rating.metric to eight(with, more) + eight(without, less))
        }
        // Estimated, sauna comes first with .016, but counted it is .031: too much while two are open. The nap has .021.
        val found = Finding.of(emptyMap(), rated(Question.SAUNA, Rating.FEELING, 0, 7, 25) + rated(Question.NAP, Rating.READINESS, 90, 8, 32), today)
        assertEquals(true, found.of(Question.NAP, Outcome.READINESS).clear)
        assertEquals("and then only one is open", true, found.of(Question.SAUNA, Outcome.FEELING).clear)
    }

    @Test
    fun `chance alone is a finding for at most one in twenty`() {
        val wrong = (1..200).count { seed ->
            val random = Random(seed)
            val values = listOf(Measure.SLEEP, Measure.HRV, Measure.RESTING).associateWith { nights { random.nextInt(300, 500) * MINUTE.toDouble() } }
            val answers = Question.entries.associate { question -> answers(question) { question.scale.answers.random(random).value } } +
                Rating.entries.associate { rating -> rating.metric to mornings.associateWith { listOf(6.0, 7.0, 7.0, 7.0, 8.0, 8.0).random(random) } }
            val found = Finding.of(values, answers, today)
            assertEquals("all are tested", Question.entries.size * Outcome.entries.size, found.sumOf { it.clear.size + it.unclear.size })
            found.any { it.clear.isNotEmpty() }
        }
        // One in twenty is allowed. Of 1000 it was 21.
        assertTrue("$wrong of 200 people", wrong <= 10)
    }

    @Test
    fun `needs nights on both sides and in both halves`() {
        fun clear(stress: (Int) -> Double) =
            Finding.of(mapOf(Measure.HRV to nights { if (stress(it) > 0) 30.0 + it % 7 else 50.0 + it % 7 }), mapOf(answers(Question.STRESS, stress)), today).of(Question.STRESS, Outcome.HRV).clear
        assertNull("9 nights", clear { if (it % 20 == 0) 2.0 else 0.0 })
        assertEquals(true, clear { if (it % 18 == 0) 2.0 else 0.0 })
        assertNull("only lately", clear { if (it < 40) 2.0 else 0.0 })
        assertNull("always the same answer", Finding.of(mapOf(Measure.HRV to nights { 50.0 }), mapOf(answers(Question.STRESS) { 0.0 }), today).single().compared.firstOrNull())
    }

    @Test
    fun `a difference in only one half is not clear`() {
        // 10 lower in the newer half, 2 higher in the older one.
        fun hrv(older: Int) = nights { 50.0 + it % 7 + if (it % 3 > 0) 0 else if (it < 90) -10 else older }
        fun clear(older: Int) = Finding.of(mapOf(Measure.HRV to hrv(older)), mapOf(answers(Question.SAUNA) { if (it % 3 == 0) 1.0 else 0.0 }), today).of(Question.SAUNA, Outcome.HRV).clear
        assertEquals(false, clear(2))
        assertEquals(true, clear(-2))
    }

    @Test
    fun `unusual nights count on no side`() {
        val answers = mapOf(
            answers(Question.SAUNA) { if (it % 3 == 0) 1.0 else 0.0 },
            Metric.UNUSUAL_NIGHT to mapOf(mornings[0] to Disturbance.NOISE.value, mornings[1] to Disturbance.NONE.value),
        )
        assertEquals(setOf(mornings[0]), answers.unusual)
        val hrv = Finding.of(mapOf(Measure.HRV to nights { 50.0 }), answers, today).of(Question.SAUNA, Outcome.HRV)
        assertEquals(59 to 120, hrv.more.values.size to hrv.less.values.size)
        assertEquals("all equal", false, hrv.clear)
    }

    @Test
    fun `a new device is no difference`() {
        val sauna = mapOf(answers(Question.SAUNA) { if (it % 3 == 0) 1.0 else 0.0 })
        val hrv = Finding.of(mapOf(Measure.HRV to nights({ if (it < 60) "new" else "old" }) { 50.0 }), sauna, today).of(Question.SAUNA, Outcome.HRV)
        assertEquals(120, hrv.more.values.size + hrv.less.values.size)
        val lately = mapOf(answers(Question.SAUNA) { if (it > 40) null else if (it % 3 == 0) 1.0 else 0.0 }, answers(Question.STRESS) { 0.0 })
        assertEquals("the one worn since this was asked", 41, Finding.of(mapOf(Measure.HRV to nights({ if (it < 60) "new" else "old" }) { 50.0 }), lately, today).of(Question.SAUNA, Outcome.HRV).let { it.more.values.size + it.less.values.size })
    }

    @Test
    fun `many equal ratings do not make chance look small`() {
        /** So many nights with each rating from 6 on. */
        fun chance(more: List<Int>, less: List<Int>) =
            Finding.counted(listOf(true to more, false to less).flatMap { (side, counts) -> counts.flatMapIndexed { i, count -> List(count) { side to 6.0 + i } } })
        // Counted with a program of its own.
        assertEquals(.09165, chance(listOf(2, 8), listOf(48, 42)), .00001)
        assertEquals(.00298, chance(listOf(5, 5), listOf(82, 8)), .00001)
        assertEquals("the other way round", .00298, chance(listOf(82, 8), listOf(5, 5)), .00001)
        assertEquals(.06325, chance(listOf(14, 24, 0, 0), listOf(24, 12, 1, 1)), .00001)
        assertEquals("all different", 2 / 184_756.0, Finding.counted(List(20) { (it < 10) to it.toDouble() }), 1e-12)
        assertEquals(1.0, chance(listOf(10), listOf(10)), 0.0)
    }

    @Test
    fun `the sides have names`() {
        fun names(scale: Scale) = scale.answers.drop(1).map { scale.sides(it.value).first }
        assertEquals(listOf("Yes"), names(Scale.YES_NO))
        assertEquals(listOf("Light or more", "Medium or more", "Strong"), names(Scale.LEVEL))
        assertEquals(listOf("0.5 or more", "1 or more"), names(Scale.DRINKS).take(2))
        assertEquals(listOf("Any", "10:00 or later"), names(Scale.CLOCK).take(2))
        assertEquals(listOf("Any", "30 min or more", "1 h or more", "2 h or more"), names(Scale.MINUTES))
        assertEquals(listOf("Any", "3 h or more", "6 h or more"), names(Scale.ON_THE_WAY))
        assertEquals("12 h or more" to "No", Scale.FASTED.sides(12.0))
        assertEquals("2 h or more" to "Less", Scale.BEFORE_SLEEP.sides(2.0))
        assertEquals("30 min or more" to "< 30 min", Scale.BEFORE_SLEEP.sides(.5))
        assertEquals("14:00 or later" to "Earlier or none", Scale.CLOCK.sides(14.0))
    }
}
