package io.github.meldgrove.health.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * One measurement from openScale's column `values_json` (provider API 3 and
 * newer): a list of values, each with an `identity` such as `builtin.muscle`,
 * a `unit` and the `value`. What the scale did not measure is null.
 */
data class BodyMeasurement(val weightKg: Double?, val fatPercent: Double?, val musclePercent: Double?) {
    companion object {
        /** Null if [json] is not in this format. */
        fun parse(json: String): BodyMeasurement? {
            val list = try {
                Json.parseToJsonElement(json) as? JsonArray
            } catch (_: SerializationException) {
                null
            } ?: return null
            val values = list.filterIsInstance<JsonObject>().associateBy { it.text("identity") }
            val weight = values["builtin.weight"]?.takeIf { it.text("unit") == "kg" }?.number()
            return BodyMeasurement(weight, values["builtin.body_fat"].percent(weight), values["builtin.muscle"].percent(weight))
        }

        /** openScale lets the user keep fat and muscle in kg as well. */
        private fun JsonObject?.percent(weightKg: Double?): Double? {
            val value = this?.number() ?: return null
            return when (text("unit")) {
                "%" -> value
                "kg" -> weightKg?.let { value / it * 100 }
                else -> null
            }
        }

        private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.content

        /** openScale leaves `value` out, or writes 0, when nothing was measured. */
        private fun JsonObject.number() = (get("value") as? JsonPrimitive)?.doubleOrNull?.takeIf { it > 0 }
    }
}
