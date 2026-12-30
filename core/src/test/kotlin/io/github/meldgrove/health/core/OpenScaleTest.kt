package io.github.meldgrove.health.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpenScaleTest {
    private fun value(identity: String, unit: String, value: String) =
        """{"identity":"$identity","name":"x","unit":"$unit","inputType":"FLOAT","isDerived":false$value}"""

    @Test
    fun `reads weight, fat and muscle and ignores the rest`() {
        val json = listOf(
            value("builtin.weight", "kg", ""","value":70.0"""),
            value("builtin.body_fat", "%", ""","value":20.5"""),
            value("builtin.muscle", "%", ""","value":41.0"""),
            value("builtin.bmi", "1", ""","value":22.0"""),
        ).joinToString(",", "[", "]")
        assertEquals(BodyMeasurement(70.0, 20.5, 41.0), BodyMeasurement.parse(json))
    }

    @Test
    fun `turns fat and muscle in kg into percent`() {
        val json = "[${value("builtin.muscle", "kg", ""","value":35.0""")},${value("builtin.weight", "kg", ""","value":70.0""")}]"
        assertEquals(BodyMeasurement(70.0, null, 50.0), BodyMeasurement.parse(json))
    }

    @Test
    fun `what was not measured is missing, not zero`() {
        val json = "[${value("builtin.weight", "kg", ""","value":70.0""")},${value("builtin.body_fat", "%", "")},${value("builtin.muscle", "%", ""","value":0.0""")}]"
        assertEquals(BodyMeasurement(70.0, null, null), BodyMeasurement.parse(json))
    }

    @Test
    fun `other formats give null`() {
        assertNull(BodyMeasurement.parse("{}"))
        assertNull(BodyMeasurement.parse("no json"))
    }
}
