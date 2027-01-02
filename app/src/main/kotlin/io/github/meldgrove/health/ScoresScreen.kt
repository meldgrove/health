package io.github.meldgrove.health

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.Agreement
import io.github.meldgrove.health.core.Group
import io.github.meldgrove.health.core.MINUTE
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Rating
import io.github.meldgrove.health.core.Period
import io.github.meldgrove.health.core.Recovery
import io.github.meldgrove.health.core.SleepParts
import io.github.meldgrove.health.core.Sport
import io.github.meldgrove.health.core.State
import io.github.meldgrove.health.core.Usual
import io.github.meldgrove.health.core.Vital
import io.github.meldgrove.health.core.dayOf
import io.github.meldgrove.health.core.number
import io.github.meldgrove.health.core.time
import java.time.LocalDate
import kotlin.math.cos
import kotlin.math.sin

/** The three scores of today. Recovery is the largest, because the other two are partly in the person's own hands. */
@Composable
fun Scores(data: Snapshot, onOpen: (Measure) -> Unit) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
    Dial(data, Measure.RECOVERY, "Recovery", 220.dp, Modifier, onOpen)
    Row(Modifier.fillMaxWidth()) {
        Dial(data, Measure.SLEEP_SCORE, "Sleep", 132.dp, Modifier.weight(1f), onOpen)
        Dial(data, Measure.EFFORT, "Effort", 132.dp, Modifier.weight(1f), onOpen)
    }
}

/** A score on an arc from 1 to 100: the wide part is the usual range, the dot is today. */
@Composable
private fun Dial(data: Snapshot, measure: Measure, name: String, size: Dp, modifier: Modifier, onOpen: (Measure) -> Unit) = SideBySideText {
    val value = data.check.value(measure)
    val usual = data.check.usual(measure)
    val word = data.scoreWord(measure)
    // Below the sleep score stands how long it was, which is neither good nor bad by itself.
    val color = if (measure == Measure.SLEEP_SCORE) palette.soft else palette.of(measure, data.check.state(measure))
    val said = "$name: ${value?.let(::number) ?: "no value"}. $word." + (usual?.let { " Usually ${measure.range(it)}." } ?: "")
    val large = size > 200.dp
    Column(
        modifier.clip(RoundedCornerShape(28.dp)).clickable(role = Role.Button) { onOpen(measure) }.clearAndSetSemantics {
            contentDescription = said
            role = Role.Button
            onClick { onOpen(measure); true }
        }.padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // The arc is open below, so the square ends there.
        Box(Modifier.size(size, size * if (large) .9f else 1f)) {
            // What is too high goes over the end below. Centered, the dot would be cut off at the top.
            val whole = Modifier.wrapContentSize(Alignment.TopCenter, unbounded = true).size(size)
            Arc(value, usual, palette.of(measure), whole, if (large) 20.dp else 14.dp)
            Column(whole, Arrangement.Center, Alignment.CenterHorizontally) {
                Label(value?.let(::number) ?: "–", if (large) 76 else 38, weight = FontWeight.SemiBold, color = if (value == null) palette.soft else palette.ink)
                if (large) {
                    Label(name, 17, weight = FontWeight.SemiBold)
                    Label(word, 14, color = color, align = TextAlign.Center)
                }
            }
        }
        // Into the opening of the arc.
        if (!large) Column(Modifier.offset(y = (-14).dp).widthIn(max = 160.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Label(name, 15, weight = FontWeight.SemiBold)
            Label(word, 14, color = color, align = TextAlign.Center)
        }
    }
}

@Composable
private fun Arc(value: Double?, usual: Usual?, color: Color, modifier: Modifier, thick: Dp) {
    val track = palette.band
    val ground = palette.ground
    Canvas(modifier) {
        val wide = thick.toPx()
        val radius = (size.minDimension - wide * 1.5f) / 2 - 2.dp.toPx()
        val corner = Offset(center.x - radius, center.y - radius)
        fun angle(score: Double) = 135f + 270f * (score / 100).toFloat()
        fun arc(from: Double, to: Double, color: Color, width: Float) =
            drawArc(color, angle(from), angle(to) - angle(from), false, corner, Size(2 * radius, 2 * radius), style = Stroke(width, cap = StrokeCap.Round))
        arc(0.0, 100.0, track, wide * .55f)
        // A range of one single value is still seen.
        if (usual != null) arc(usual.low, maxOf(usual.high, usual.low + .5), color.copy(alpha = .42f), wide * .9f)
        if (value != null) {
            val turn = Math.toRadians(angle(value).toDouble())
            val at = Offset(center.x + radius * cos(turn).toFloat(), center.y + radius * sin(turn).toFloat())
            drawCircle(ground, wide * .75f + 3.dp.toPx(), at)
            drawCircle(color, wide * .75f, at)
        }
    }
}

/** A few words below a score. For sleep it is the time asleep, which says more than "as usual". */
private fun Snapshot.scoreWord(measure: Measure): String {
    if (check.value(measure) == null) return if (measure == Measure.RECOVERY && recoveryNights < Recovery.ENOUGH) "After ${Recovery.ENOUGH} nights" else "No value"
    if (measure == Measure.SLEEP_SCORE) return Measure.SLEEP.text(check.value(Measure.SLEEP)!!)
    val end = if (measure == Measure.EFFORT) "so far" else "for you"
    return when (check.state(measure)) {
        State.BELOW -> "Low $end"
        State.USUAL -> "As usual"
        State.ABOVE -> "High $end"
        null -> if (measure == Measure.EFFORT && !effort.enough) "${time(effort.measured * MINUTE)} measured" else "So far"
    }
}

/** What was measured during the night, each in front of its own range. */
@Composable
fun Vitals(data: Snapshot, onOpen: (Measure) -> Unit) {
    val vitals = data.vitals
    if (vitals.isEmpty()) return
    val there = vitals.filter { it.value != null }
    val out = there.filter { it.out }
    Card {
        Heading("Vitals last night")
        Label(
            when {
                there.isEmpty() -> "No values from last night"
                there.all { it.range == null } -> "Your ranges show after ${Recovery.ENOUGH} nights"
                out.isEmpty() -> "No sign of strain"
                else -> "${out.size} of ${there.count { it.range != null }} ${if (out.size == 1) "points" else "point"} to strain"
            },
            // One alone is common. Several together are rare.
            14, Modifier.padding(top = 2.dp, bottom = 4.dp), if (out.size > 1) FontWeight.SemiBold else FontWeight.Normal, if (out.size > 1) palette.warn else palette.soft,
        )
        if (out.size > 1) Soft("Little sleep, alcohol, hard training, a warm room or an infection can do this. The app can't tell which.", Modifier.padding(bottom = 4.dp), 13)
        for ((vital, value, range, unusual) in vitals) VitalRow(vital.measure, value, range, unusual) { onOpen(vital.measure) }
        if (there.any { it.range != null }) Soft("Band: 9 of 10 of your last 60 nights", Modifier.padding(top = 8.dp), 13)
    }
}

@Composable
private fun VitalRow(measure: Measure, value: Double?, range: Usual?, unusual: Boolean, onClick: () -> Unit) = Column(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(top = 10.dp), Arrangement.spacedBy(2.dp),
) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Label(measure.title, 15, Modifier.weight(1f))
        if (value == null) Soft("No value") else Label(measure.text(value), 15, weight = FontWeight.SemiBold, color = if (unusual) palette.warn else palette.ink)
    }
    if (value != null && range != null) Meter(measure, value, range, color = palette.soft, dot = if (unusual) palette.warn else palette.ink)
}

/** One score: what it is made of, how it went over time, and what it can't see. */
@Composable
fun ScoreScreen(measure: Measure, data: Snapshot, app: HealthApp, period: Period, end: LocalDate, onPeriod: (Period) -> Unit, onEnd: (LocalDate) -> Unit, onSwitch: (Measure) -> Unit, onOpen: (Measure) -> Unit, onSettings: () -> Unit, onJournal: () -> Unit, onBack: () -> Unit) = Screen {
    PageTitle(measure.title, data.today.format(LONG_DAY), onBack)
    Siblings(measure, Group.SCORES.measures, onSwitch)
    Card {
        val value = data.check.value(measure)
        if (value == null) Missing() else Value(number(value), size = 64)
        if (value != null) Label(data.word(measure) ?: data.scoreWord(measure), 15, weight = FontWeight.SemiBold, color = palette.of(measure, data.check.state(measure)))
        val usual = data.check.usual(measure)
        // On the whole scale, like the dial.
        if (value != null && usual != null) Meter(measure, value, usual.copy(min = 1.0, max = 100.0), Modifier.padding(top = 12.dp, bottom = 4.dp))
        Soft(
            when {
                measure == Measure.RECOVERY && data.recoveryNights < Recovery.ENOUGH && value == null -> "Shows after ${Recovery.ENOUGH} nights with HRV and resting heart rate from the same device. So far: ${data.recoveryNights}"
                measure == Measure.EFFORT && value == null -> if (data.pulse == null) "No heart rate today" else "It needs your resting heart rate"
                measure == Measure.EFFORT && !data.effort.enough -> "Measured for too short a time today to compare it"
                value == null -> data.last(measure)
                else -> data.usually(measure)
            },
        )
        Soft("Calculated by this app, from 1 to 100", Modifier.padding(top = 2.dp), 13)
    }
    when (measure) {
        Measure.RECOVERY -> OfRecovery(data, onOpen)
        Measure.SLEEP_SCORE -> OfSleep(data, onSettings) { onOpen(Measure.SLEEP) }
        else -> OfEffort(data, app.profile.heartMedicine == true, onSettings) { onOpen(Measure.ACTIVITIES) }
    }
    if (measure != Measure.EFFORT) Felt(measure, data, app, onJournal)
    val periods = Period.entries.filter { measure != Measure.EFFORT || it < Period.YEAR }
    val shown = if (period in periods) period else periods.last()
    Switch(periods.map { it to it.title }, shown, onPeriod)
    History(data, app, measure, shown, end, onPeriod, onEnd)
}

@Composable
private fun OfRecovery(data: Snapshot, onOpen: (Measure) -> Unit) {
    Card {
        Heading("What it is made of")
        for (part in listOf(Measure.HRV, Measure.RESTING)) VitalRow(part, data.check.value(part), data.check.usual(part), false) { onOpen(part) }
        Soft("Each counts half. A higher HRV raises the score, a higher heart rate lowers it. 50 is the middle of your last 60 nights.", Modifier.padding(top = 8.dp))
    }
    Card {
        Heading("What it can't see")
        Soft("Sore or tired muscles. After strength training they can need longer than your heart. A few points more or less say nothing.", Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun OfSleep(data: Snapshot, onSettings: () -> Unit, onNight: () -> Unit) {
    val parts = data.sleep[data.today]
    Card {
        Heading("What it is made of")
        Soft("The lowest of the three is your score. A long night does not make up for the wrong time or a broken one.", Modifier.padding(top = 4.dp, bottom = 4.dp))
        if (parts != null) {
            Part("Long enough", "${time(parts.asleep)} of ${time(parts.need)}", parts.length)
            Part("At your usual hours", parts.hours?.let { (from, to) -> "${number(parts.inHours!! * 100)} % of ${Measure.FELL_ASLEEP.text(from)} to ${Measure.WOKE_UP.text(to)}" } ?: "Shows after ${Usual.ENOUGH} nights", parts.timing)
            Part("Undisturbed", parts.undisturbed?.let { "${number(it * 100)} % asleep. From ${number(SleepParts.WELL * 100)} % on it is good" } ?: "Your device does not tell when you were awake", parts.quality)
        }
        Link("Stages and heart rate of the night", onNight)
    }
    if (parts != null) Card {
        Heading("How much you need")
        Soft(
            (if (parts.catchUp < MINUTE) "${time(parts.need)}. After short nights it grows, by an hour at most."
            else "${time(parts.need - parts.catchUp)}, and ${time(parts.catchUp)} more because your last nights were shorter.") +
                " To find your own need, sleep some free days without an alarm: after a few nights the length settles there.",
            Modifier.padding(top = 4.dp),
        )
        Link("Change your need", onSettings)
    }
}

@Composable
private fun Part(name: String, details: String, value: Double?) = Column {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Label(name, 16, weight = FontWeight.Medium)
            Soft(details, size = 13)
        }
        if (value == null) Soft("–", size = 19) else Value(number(value), size = 19)
    }
    Hairline()
}

@Composable
private fun OfEffort(data: Snapshot, medicine: Boolean, onSettings: () -> Unit, onActivities: () -> Unit) {
    Card {
        val touch = rememberTouch(data)
        Heading("Heart rate")
        Reading(touch, touch.value?.let(data::pulseAt)?.let { (time, pulse) -> "$time · ${pulse ?: "no value"}" }, "Since the evening before")
        PulseChart(data, 130.dp, touch)
        Link("Activities", onActivities)
    }
    Card {
        Heading("How it is calculated")
        Soft("How long and how far your heart rate was raised, between your resting and your highest one. High minutes count more than easy ones, and it gets harder to climb towards 100.", Modifier.padding(top = 4.dp))
        Link("Change your highest heart rate", onSettings)
    }
    Card {
        Heading("What it can't see")
        val lifted = data.activities.any { dayOf(it.session.start, it.session.offset) == data.today && (it.chosen in Sport.OF_STRENGTH || it.strength) }
        Soft((if (lifted) "You did strength training today, so the score is too low: " else "Strength training counts too little: ") + "it tires the muscles without raising the heart rate for long.", Modifier.padding(top = 4.dp))
        if (medicine) Soft("Your medicine holds the heart rate down, so this score is less reliable. Only compare days on the same dose.", Modifier.padding(top = 8.dp))
    }
}

/** Whether the score is worth anything to this person. */
@Composable
private fun Felt(measure: Measure, data: Snapshot, app: HealthApp, onJournal: () -> Unit) {
    val rating = if (measure == Measure.RECOVERY) Rating.READINESS else Rating.SLEEP
    val rated = app.answers[rating.metric].orEmpty()
    val agreement = remember(data, rated) { Agreement.of(data.values.getValue(measure), rated) }
    val own = if (rating == Rating.READINESS) "how ready you felt" else "how well you slept"
    Card {
        Heading("Does it fit your own rating?")
        Soft(
            when (agreement.fits) {
                null -> if (agreement.mornings >= Agreement.ENOUGH) "Nobody can tell. On all ${agreement.mornings} mornings your rating or the score was the same." else "${agreement.mornings} of ${Agreement.ENOUGH} mornings on which you said $own. Before that, chance decides too much."
                true -> "Yes. Over ${agreement.mornings} mornings your own rating was mostly higher when the score was higher."
                false -> "No. Over ${agreement.mornings} mornings the score hardly went along with $own. Trust your own rating more than this number."
            },
            Modifier.padding(top = 4.dp),
        )
        if (agreement.mornings < Agreement.ENOUGH) Progress(agreement.mornings / Agreement.ENOUGH.toFloat(), palette.of(measure), Modifier.padding(top = 10.dp))
        if (app.journal.on != true) Link("Turn on the journal", onJournal)
    }
}

/** One of the [Vital] values of today. [range] is null until there are enough nights. */
data class VitalNow(val vital: Vital, val value: Double?, val range: Usual?, val out: Boolean)
