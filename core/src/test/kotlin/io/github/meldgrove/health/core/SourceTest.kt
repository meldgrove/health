package io.github.meldgrove.health.core

import org.junit.Assert.assertEquals
import org.junit.Test

class SourceTest {
    private val strap = "$GADGETBRIDGE/Amazfit Helio Strap"
    private val rower = "rowing.app/Concept2 PM5"
    private fun source(maker: String?, model: String?, chestStrap: Boolean = false, manual: Boolean = false) = sourceOf("app", maker, model, chestStrap, manual)
    private fun text(source: String, beside: String? = null) = sourceText(source, beside, ::appName)

    @Test
    fun `a source is the app, and the device if one is named`() {
        assertEquals("app/Amazfit Helio Strap", source("Amazfit", "Helio Strap"))
        assertEquals("named once", "app/Polar H10", source("Polar", "Polar H10"))
        assertEquals("app/Polar", source("Polar", null))
        assertEquals("app", source(null, " "))
        assertEquals("app/Polar H10/strap", source("Polar", "H10", chestStrap = true))
        assertEquals("app//strap", source(null, null, chestStrap = true))
        assertEquals("a manual entry is no measurement of a device", "app//manual", source("Polar", "H10", manual = true))
        assertEquals("app/Watch ＃2∕3", source(null, "Watch #2/3"))
        assertEquals("only a name", listOf(false, false), listOf(isChestStrap(source(null, "strap")), isManual(source(null, "manual"))))
    }

    @Test
    fun `a source is named by its device and app`() {
        assertEquals("Amazfit Helio Strap, through Gadgetbridge", text(strap))
        assertEquals("Gadgetbridge", text(GADGETBRIDGE))
        assertEquals("a manual entry in Gadgetbridge", text("$GADGETBRIDGE//manual"))
        assertEquals("a chest strap, through Gadgetbridge", text("$GADGETBRIDGE//strap"))
        assertEquals("the app only once", "Polar H10", text("rowing.app/Polar H10/strap", rower))
        assertEquals("Amazfit Helio Strap, through Gadgetbridge", text(strap, rower))
    }

    @Test
    fun `the source with values on the most days comes first, after what was typed and openScale`() {
        val order = Order.automatic(mapOf("weight" to mapOf("a" to 3, strap to 20, OPEN_SCALE to 1)))
        assertEquals(listOf(OPEN_SCALE, strap, "a"), order.lists["weight"])
        assertEquals(listOf(TYPED, OPEN_SCALE, strap, "a", "unknown"), listOf("unknown", "a", strap, TYPED, OPEN_SCALE).sortedWith(order.of(Metric.WEIGHT)))
        val steps = Order.automatic(mapOf("steps" to mapOf(ZEPP to 80, strap to 20))).of(Metric.STEPS)
        assertEquals("an export comes after one that stopped long ago too", listOf(strap, "a", ZEPP), listOf(ZEPP, "a", strap).sortedWith(steps))
        assertEquals("another type has its own order", listOf(strap, "a"), listOf("a", strap).sortedWith(order.of(Metric.STEPS)))
    }

    @Test
    fun `what the person puts first comes before the others, except what was typed`() {
        val order = Order.automatic(mapOf("weight" to mapOf("a" to 3, strap to 20, OPEN_SCALE to 1, TYPED to 2), "steps" to mapOf("a" to 1)))
        val own = order.preferring(mapOf("weight" to listOf("a", "before")))
        assertEquals(listOf("a", "before", OPEN_SCALE, strap, TYPED), own.lists["weight"])
        assertEquals(listOf(TYPED, "a", OPEN_SCALE), listOf(OPEN_SCALE, "a", TYPED).sortedWith(own.of(Metric.WEIGHT)))
        assertEquals(order.lists, order.preferring(emptyMap()).lists)
        assertEquals(setOf("weight") to emptySet<String>(), own.chosen to order.chosen)
    }

    @Test
    fun `the line below an activity names every device`() {
        fun part(source: String, metric: Metric) = Workout(source, Session(SessionType.ACTIVITY, 0, HOUR, 0), mapOf(metric to listOf(Sample(metric, 0, HOUR, 0, 100.0))))
        val alone = Combined(part(rower, Metric.DISTANCE))
        fun line(activity: Combined, heartRate: String?) = originText(activity, heartRate, ::appName)
        assertEquals("From Concept2 PM5, through Rowing.", line(alone, null))
        assertEquals("From Concept2 PM5, through Rowing.", line(alone, rower))
        assertEquals("From Concept2 PM5, through Rowing. Heart rate from Polar H10.", line(alone, "rowing.app/Polar H10/strap"))
        assertEquals(
            "From Concept2 PM5, through Rowing. Heart rate and calories from Amazfit Helio Strap, through Gadgetbridge.",
            line(Combined(part(rower, Metric.DISTANCE), listOf(part(strap, Metric.DISTANCE), part(strap, Metric.ACTIVE_CALORIES))), strap),
        )
    }

    private fun appName(app: String) = if (app == GADGETBRIDGE) "Gadgetbridge" else "Rowing"
}
