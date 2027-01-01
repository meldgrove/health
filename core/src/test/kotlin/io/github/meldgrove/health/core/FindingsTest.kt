package io.github.meldgrove.health.core

import java.time.LocalDate
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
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

    private fun List<Finding>.of(question: Question, outcome: Outcome) = single { it.factor == question }[outcome]!!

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
        assertEquals(listOf(Question.ALCOHOL to listOf(Outcome.HRV)), found.filter { it.clear.isNotEmpty() }.map { it.factor to it.clear.map { it.outcome } })
        assertEquals("13 ms lower" to Meaning.BAD, hrv.difference to hrv.meaning)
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
        // Sauna is estimated at .005, but counted it is .014: too much while four are open. The nap has .011, and then three are.
        val found = Finding.of(emptyMap(), rated(Question.SAUNA, Rating.FEELING, 0, 5, 11) + rated(Question.NAP, Rating.READINESS, 90, 7, 22), today)
        assertEquals(true, found.of(Question.NAP, Outcome.READINESS).clear)
        assertEquals("and then one less is open", true, found.of(Question.SAUNA, Outcome.FEELING).clear)
    }

    /** Somebody whose values have nothing to do with their days. [alike]: how much a night resembles the last one. [drift]: how far values and habits move over the months. */
    private fun person(seed: Int, alike: Double, drift: Double): Pair<Map<Measure, Map<LocalDate, DayValue>>, Answers> {
        val random = Random(seed)
        fun normal() = List(12) { random.nextDouble() }.sum() - 6
        fun row(alike: Double): List<Double> {
            var last = normal()
            var moved = 0.0
            val begin = random.nextDouble(6.28)
            val waves = random.nextDouble(1.0, 3.0)
            return mornings.indices.map { i ->
                last = alike * last + sqrt(1 - alike * alike) * normal()
                moved += normal() / sqrt(mornings.size.toDouble())
                last + drift * (.7 * sin(6.28 * waves * i / mornings.size + begin) + .9 * moved)
            }
        }
        fun measured(middle: Double, width: Double) = row(alike).let { row -> nights { (middle + width * row[it]).roundToInt().toDouble() } }
        fun minutes(middle: Double, width: Double) = measured(middle, width).mapValues { (_, it) -> it.copy(value = it.value * MINUTE) }
        val active = row(.2)
        val values = mapOf(
            Measure.SLEEP to minutes(470.0, 40.0), Measure.FELL_ASLEEP to minutes(-30.0, 40.0), Measure.HRV to measured(50.0, 7.0), Measure.RESTING to measured(54.0, 3.0),
            Measure.EFFORT to measured(40.0, 15.0), Measure.ACTIVITIES to nights { active[it] }.filterValues { it.value > 0 },
        )
        val answers = Question.entries.associate { question ->
            // Some come in rows of days, such as an illness.
            val row = row(listOf(0.0, .3, .8).random(random))
            val sorted = row.sorted()
            val from = sorted[(mornings.size * random.nextDouble(.5, .9)).toInt()]
            answers(question) { i -> question.scale.answers[if (row[i] < from) 0 else 1].value }
        } + Rating.entries.associate { rating -> rating.metric to row(alike * .7).let { row -> mornings.withIndex().associate { (i, day) -> day to (7 + row[i]).roundToInt().coerceIn(1, 10).toDouble() } } }
        return values to answers
    }

    private fun wrong(people: Int, alike: Double, drift: Double) = (1..people).count { seed ->
        val (values, answers) = person(seed, alike, drift)
        val found = Finding.of(values, answers, today)
        assertEquals("sleep is not compared with itself", Factor.all.size * Outcome.entries.size - 1, found.sumOf { it.compared.size })
        found.any { it.clear.isNotEmpty() }
    }

    @Test
    fun `chance alone is a finding for at most one in twenty`() = assertTrue(wrong(150, 0.0, 0.0) <= 7)

    @Test
    fun `values and habits that move over the months do not look as if they belonged together`() {
        // Compared as they are, without what was usual around each night, it was most of them.
        val wrong = wrong(150, .5, 1.0)
        assertTrue("$wrong of 150 people", wrong <= 7)
    }

    @Test
    fun `a difference is found although the value moves over the months`() {
        val (values, _) = person(1, .5, 1.0)
        val sauna = mornings.indices.filter { Random(it).nextInt(5) == 0 }.toSet()
        val hrv = values.getValue(Measure.HRV).let { all -> nights { all.getValue(mornings[it]).value - if (it in sauna) 10 else 0 } }
        assertEquals(true, Finding.of(values + (Measure.HRV to hrv), mapOf(answers(Question.SAUNA) { if (it in sauna) 1.0 else 0.0 }), today).of(Question.SAUNA, Outcome.HRV).clear)
    }

    @Test
    fun `what the devices tell splits the nights too`() {
        val asleep = nights { if (it % 2 == 0) -60.0 * MINUTE else 31.0 * MINUTE }
        val found = Finding.of(
            mapOf(
                Measure.FELL_ASLEEP to asleep, Measure.SLEEP to asleep.mapValues { (_, it) -> it.copy(value = 480.0 * MINUTE - it.value) },
                Measure.RESTING to nights { 50.0 }, Measure.ACTIVITIES to nights { 1.0 }.filterKeys { it <= mornings[3] && it >= mornings[30] && it.dayOfMonth % 2 == 0 },
            ), emptyMap(), today,
        ).associateBy { it.factor }
        fun names(factor: Factor) = found.getValue(factor)[Outcome.RESTING]!!.let { listOf(it.moreName, it.lessName) }
        assertEquals(Circumstance.entries - Circumstance.HIGH_EFFORT, found.keys.toList())
        assertEquals(listOf("From 23:46 on", "Earlier"), names(Circumstance.ASLEEP_LATE))
        assertEquals(listOf("Under 8 h 15 min", "Longer"), names(Circumstance.SHORT_NIGHT))
        assertEquals("it stands below the title", "Under 8 h 15 min" to null, found.getValue(Circumstance.SHORT_NIGHT).detail to found.getValue(Circumstance.WEEKEND).detail)
        assertNull("sleep with itself", found.getValue(Circumstance.SHORT_NIGHT)[Outcome.SLEEP])
        val activity = found.getValue(Circumstance.ACTIVITY)[Outcome.RESTING]!!
        assertTrue("before the first one nobody knows", activity.nights.minOf { it.day } > mornings[30])
        assertEquals(setOf(6, 7), found.getValue(Circumstance.WEEKEND)[Outcome.RESTING]!!.nights.filter { it.more }.map { it.day.dayOfWeek.value }.toSet())
    }

    @Test
    fun `needs nights on both sides and in both halves`() {
        fun clear(stress: (Int) -> Double) =
            Finding.of(mapOf(Measure.HRV to nights { if (stress(it) > 0) 30.0 + it % 7 else 50.0 + it % 7 }), mapOf(answers(Question.STRESS, stress)), today).of(Question.STRESS, Outcome.HRV).clear
        assertNull("9 nights", clear { if (it % 20 == 0) 2.0 else 0.0 })
        assertEquals(true, clear { if (it % 18 == 0) 2.0 else 0.0 })
        assertNull("only lately", clear { if (it < 40) 2.0 else 0.0 })
        assertNull("always the same answer", Finding.of(mapOf(Measure.HRV to nights { 50.0 }), mapOf(answers(Question.STRESS) { 0.0 }), today).single { it.factor == Question.STRESS }.compared.firstOrNull())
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
        assertTrue("fewer nights count if they are alike", Finding.counted(List(20) { (it < 10) to it.toDouble() }, 1.5) > .001)
    }

    @Test
    fun `says how far both sides are apart`() {
        assertEquals("+4" to "bpm", Outcome.RESTING.signed(57.4, 52.6) to Outcome.RESTING.unit)
        assertEquals("−48", Outcome.SLEEP.signed(432.0 * MINUTE, 480.0 * MINUTE))
        assertEquals(listOf("+1.5", "−2"), listOf(Outcome.FEELING.signed(7.0, 5.5), Outcome.FEELING.signed(5.0, 7.0)))
        val sauna = mapOf(answers(Question.SAUNA) { if (it % 3 == 0) 1.0 else 0.0 })
        val hrv = Finding.of(mapOf(Measure.HRV to nights { if (it % 3 == 0 && it < 90) 45.0 else 50.0 }), sauna, today).of(Question.SAUNA, Outcome.HRV)
        assertEquals("the older half first", listOf("no difference", "5 ms lower"), hrv.inHalves)
    }

    @Test
    fun `what needs the fewest nights comes next`() {
        fun some(question: Question, yes: Int, no: Int) = answers(question) { if (it < yes) 1.0 else if (it < yes + no) 0.0 else null }
        val values = mapOf(Measure.HRV to nights { 50.0 + it % 3 })
        val found = Finding.of(values, mapOf(some(Question.SAUNA, 2, 30), some(Question.NAP, 7, 9), some(Question.SEX, 0, 40), answers(Question.COMPANY) { it % 2.0 }), today)
        assertEquals("not what is compared already, nor what is always the same", listOf(Question.NAP to 7, Question.SAUNA to 2), Finding.next(found).map { (finding, it) -> finding.factor to it.smaller })
    }

    @Test
    fun `marks the mornings after something`() {
        val answers = mapOf(
            answers(Question.ALCOHOL) { if (it == 2 || it == 5) 2.0 else if (it < 20) 0.0 else null }, answers(Question.STRESS) { 0.0 },
            Metric.UNUSUAL_NIGHT to mapOf(mornings[5] to Disturbance.NOISE.value, today.minusDays(Finding.DAYS) to Disturbance.NOISE.value),
        )
        val marks = Marks.of(emptyMap(), answers, today).associateBy { it.name }
        assertEquals("not what never happened", listOf("ALCOHOL", "WEEKEND", "UNUSUAL_NIGHT"), marks.keys.toList())
        assertEquals("an unusual one too", setOf(mornings[2], mornings[5]), marks.getValue("ALCOHOL").days)
        assertEquals(setOf(mornings[5]), marks.getValue("UNUSUAL_NIGHT").days)
    }

    @Test
    fun `marks the side that the finding compares`() {
        // Without the unusual nights 2 drinks split them most evenly, with them it would be 1.
        val drinks = answers(Question.ALCOHOL) { if (it < 60) 0.0 else if (it < 100) 1.0 else if (it < 170) 2.0 else 0.5 }
        val answers = mapOf(drinks, Metric.UNUSUAL_NIGHT to mornings.take(60).associateWith { Disturbance.NOISE.value })
        val compared = Finding.of(mapOf(Measure.HRV to nights { 50.0 }), answers, today).of(Question.ALCOHOL, Outcome.HRV)
        val marks = Marks.of(emptyMap(), answers, today).single { it.name == "ALCOHOL" }
        assertEquals("2 or more" to "2 or more", compared.moreName to marks.detail)
        assertEquals(compared.nights.filter { it.more }.map { it.day }.toSet(), marks.days)
    }

    @Test
    fun `a new device is no high effort`() {
        val effort = nights({ if (it < 90) "new" else "old" }) { if (it < 90) 60.0 else 30.0 }
        val found = Finding.of(mapOf(Measure.EFFORT to effort, Measure.HRV to nights { if (it < 90) 40.0 + it % 5 else 60.0 + it % 5 }), emptyMap(), today)
        assertEquals("each measured the same every day", emptyList<Finding.Compared>(), found.single { it.factor == Circumstance.HIGH_EFFORT }.compared)
    }

    @Test
    fun `a day of effort from another device is not missing`() {
        val effort = nights({ if (it < 60) "new" else "old" }) { 30.0 + it % 9 }.filterKeys { it > today.minusDays(90) }
        val compared = Finding.of(mapOf(Measure.EFFORT to effort, Measure.HRV to nights { 50.0 }), emptyMap(), today).single { it.factor == Circumstance.HIGH_EFFORT }[Outcome.HRV]!!
        assertEquals("of 89 days, as today's effort is about tomorrow", 89, compared.nights.size + compared.otherDevice)
        assertTrue(compared.otherDevice > 0)
    }

    @Test
    fun `marks what only happened on an unusual night`() {
        val answers = mapOf(answers(Question.SAUNA) { if (it == 3) 1.0 else 0.0 }, Metric.UNUSUAL_NIGHT to mapOf(mornings[3] to Disturbance.NOISE.value))
        assertEquals(setOf(mornings[3]), Marks.of(emptyMap(), answers, today).single { it.name == "SAUNA" }.days)
    }

    @Test
    fun `a night is on the side that somebody reads`() {
        // Half of them a few seconds under 7 hours, all shown as 7 h 0 min.
        val sleep = nights { 420.0 * MINUTE - if (it % 2 == 0) 20_000 else 0 }
        // Two of three nights have the middle itself, and none is shorter.
        val often = nights { if (it % 3 == 0) 8.0 * HOUR else 7.0 * HOUR }
        val split = Finding.of(mapOf(Measure.SLEEP to often, Measure.HRV to nights { 50.0 + it % 2 }), emptyMap(), today).single { it.factor == Circumstance.SHORT_NIGHT }[Outcome.HRV]!!
        assertEquals(listOf("Under 8 h 0 min" to 120, "Longer" to 60), listOf(split.more, split.less).map { it.name to it.values.size })
        assertEquals(emptyList<Finding.Compared>(), Finding.of(mapOf(Measure.SLEEP to sleep, Measure.HRV to nights { 50.0 }), emptyMap(), today).single { it.factor == Circumstance.SHORT_NIGHT }.compared)
    }

    @Test
    fun `nights with too few around them are counted as such`() {
        val hrv = nights { 50.0 }.filterKeys { it > today.minusDays(6) }
        val compared = Finding.of(mapOf(Measure.HRV to hrv), emptyMap(), today).single { it.factor == Circumstance.WEEKEND }[Outcome.HRV]!!
        assertEquals(0 to 6, compared.nights.size to compared.alone)
    }

    @Test
    fun `keeps questions, the newest first`() {
        val kept = Kept().add(Question.ALCOHOL to Outcome.HRV).add(Circumstance.WEEKEND to Outcome.SLEEP).add(Question.ALCOHOL to Outcome.HRV)
        assertEquals("WEEKEND:SLEEP,ALCOHOL:HRV", kept.encode())
        assertEquals(kept, Kept.decode(kept.encode()))
        assertEquals(Kept(listOf(Question.ALCOHOL to Outcome.HRV)), kept.remove(Circumstance.WEEKEND to Outcome.SLEEP))
        assertEquals("what a newer version stored is left out", kept, Kept.decode("WEEKEND:SLEEP,MOON:HRV,NAP:HAPPINESS,NAP,ALCOHOL:HRV"))
        assertEquals(Kept(), Kept.decode(""))
    }

    @Test
    fun `names of factors are stored, so each is there once`() = assertEquals(Factor.all.size, Factor.all.map { it.name }.toSet().size)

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
