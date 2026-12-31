package io.github.meldgrove.health.core

import java.time.LocalDate
import kotlin.math.abs

/**
 * Several devices can record the same workout. Sessions of different sources are one if they
 * share at least half of the longer one, each with each other. Newest first. In a workout the
 * first recording is the one with the most kinds of [details]; a manual entry comes last.
 */
fun workouts(sessions: List<Pair<String, Session>>, details: (String, Session) -> Int): List<List<Pair<String, Session>>> {
    val done = mutableListOf<List<Pair<String, Session>>>()
    var open = listOf<MutableList<Pair<String, Session>>>()
    for (new in sessions.sortedWith(compareBy({ it.second.start }, { rank(it.first) }, { it.second.end }))) {
        val (past, still) = open.partition { group -> group.all { it.second.end <= new.second.start } }
        done += past
        val group = still.filter { group -> group.all { it.first != new.first && same(it.second, new.second) } }.maxByOrNull { shared(it.first().second, new.second) }
        if (group != null) group += new
        open = if (group != null) still else still + listOf(mutableListOf(new))
    }
    return (done + open).map { group ->
        if (group.size == 1) group
        else group.map { it to details(it.first, it.second) }.sortedWith(compareBy({ isManual(it.first.first) }, { -it.second }, { rank(it.first.first) })).map { it.first }
    }.sortedByDescending { it.first().second.end }
}

private fun shared(a: Session, b: Session) = minOf(a.end, b.end) - maxOf(a.start, b.start)

private fun same(a: Session, b: Session) = shared(a, b).let { it > 0 && it * 2 >= maxOf(a.end - a.start, b.end - b.start) }

/**
 * What the person said about an activity belongs to one that starts at the same time. If several
 * do, it is the one that ends closest to the [end] it had then: a source may correct the end.
 */
fun meant(end: Long, ends: Collection<Long>): Long = ends.minWith(compareBy({ abs(it - end) }, { it }))

/** The active time of each day, by the day a workout begins. Time that two of them share counts once. */
fun timeActive(workouts: List<Pair<String, Session>>): Map<LocalDate, DayValue> = workouts.groupBy { (_, it) -> dayOf(it.start, it.offset) }.mapValues { (day, all) ->
    var until = Long.MIN_VALUE
    val time = all.sortedBy { it.second.start }.sumOf { (_, it) -> (it.end - maxOf(it.start, until)).coerceAtLeast(0).also { _ -> until = maxOf(until, it.end) } }
    DayValue(day, all.first().first, time.toDouble())
}
