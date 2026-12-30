package io.github.meldgrove.health.core

/** One tile on Today, chosen by the person. */
data class Tile(val measure: Measure, val wide: Boolean = false)

/** The tiles on Today in their order, each value once. */
data class Tiles(val all: List<Tile>) {
    operator fun contains(measure: Measure) = all.any { it.measure == measure }

    /** Heart rate begins wide, because it is a chart of the day. */
    fun add(measure: Measure) = if (measure in this) this else Tiles(all + Tile(measure, measure == Measure.HEART_RATE))

    fun remove(measure: Measure) = Tiles(all.filter { it.measure != measure })

    fun resize(measure: Measure) = Tiles(all.map { if (it.measure == measure) it.copy(wide = !it.wide) else it })

    /** To the place of [other], which moves on. */
    fun move(measure: Measure, other: Measure): Tiles {
        val from = all.indexOfFirst { it.measure == measure }
        val to = all.indexOfFirst { it.measure == other }
        return if (from < 0 || to < 0) this else Tiles(all.toMutableList().apply { add(to, removeAt(from)) })
    }

    /** By so many places, as far as there are any. */
    fun move(measure: Measure, by: Int): Tiles = all.indexOfFirst { it.measure == measure }.let { from ->
        if (from < 0) this else move(measure, all[(from + by).coerceIn(all.indices)].measure)
    }

    fun encode(): String = all.joinToString(",") { it.measure.name + if (it.wide) ":wide" else "" }

    companion object {
        val DEFAULT = Tiles(
            listOf(Tile(Measure.HEART_RATE, true)) + listOf(Measure.STEPS, Measure.ACTIVITIES, Measure.SLEEP, Measure.WEIGHT, Measure.MUSCLE).map { Tile(it) },
        )

        /** Leaves out what this version does not know. */
        fun decode(text: String) = Tiles(
            text.split(',').mapNotNull { part -> Measure.entries.find { it.name == part.substringBefore(':') }?.let { Tile(it, part.endsWith(":wide")) } }.distinctBy { it.measure },
        )
    }
}
