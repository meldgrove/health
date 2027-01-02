package io.github.meldgrove.health

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import io.github.meldgrove.health.core.Change
import io.github.meldgrove.health.core.Group
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Period
import io.github.meldgrove.health.core.Recovery
import io.github.meldgrove.health.core.State
import io.github.meldgrove.health.core.Trend
import io.github.meldgrove.health.core.Usual
import io.github.meldgrove.health.core.state
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

val DAY_MONTH: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
val DAY_MONTH_YEAR: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val LONG_DAY_YEAR = DateTimeFormatter.ofPattern("EEE, d MMMM yyyy", Locale.ENGLISH)
private val WHOLE_MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)

/** With the year, if the same day has come around again since. */
fun LocalDate.text(today: LocalDate): String = format(if (this > today.minusYears(1)) DAY_MONTH else DAY_MONTH_YEAR)

fun LocalDate.long(today: LocalDate): String = format(if (this > today.minusYears(1)) LONG_DAY else LONG_DAY_YEAR)

/** Draws inside a chart: the plot is [plot] high and [wide] wide, below it is room for the axis. */
class Plot(private val scope: DrawScope, private val measurer: TextMeasurer, val colors: Palette, val plot: Float, val wide: Float) : DrawScope by scope {
    enum class Align { START, MIDDLE, END }

    private val written = mutableListOf<Rect>()

    /** Left out where it would cover an earlier text, which happens with large text. */
    fun write(text: String, x: Float, y: Float, align: Align = Align.MIDDLE, above: Boolean = false) {
        val laid = measurer.measure(text, style(12, FontWeight.Normal, colors.soft))
        val left = when (align) { Align.START -> x; Align.MIDDLE -> x - laid.size.width / 2; Align.END -> x - laid.size.width }
        val place = Rect(Offset(left.coerceIn(0f, (size.width - laid.size.width).coerceAtLeast(0f)), if (above) (y - laid.size.height).coerceAtLeast(0f) else y), laid.size.toSize())
        if (written.any { it.inflate(2.dp.toPx()).overlaps(place) }) return
        written += place
        drawText(laid, topLeft = place.topLeft)
    }

    /**
     * Below the plot, two texts that point away from each other: the [left] one ends and the [right] one starts
     * close to its place. They move apart where they would touch. The one of [strong] is what matters.
     */
    fun apart(left: Pair<Float, String>, right: Pair<Float, String>, strong: String) {
        fun laid(text: String) = measurer.measure(text, if (text == strong) style(13, FontWeight.SemiBold, colors.ink) else style(13, FontWeight.Normal, colors.soft))
        val (first, last) = laid(left.second) to laid(right.second)
        val between = 8.dp.toPx() + first.size.width
        val near = 5.dp.toPx()
        val end = (right.first - near).coerceAtLeast((left.first + near - first.size.width).coerceAtLeast(0f) + between).coerceAtMost(size.width - last.size.width)
        drawText(first, topLeft = Offset((left.first + near - first.size.width).coerceAtMost(end - between).coerceAtLeast(0f), plot + 2.dp.toPx()))
        drawText(last, topLeft = Offset(end, plot + 2.dp.toPx()))
    }

    /** Below the plot: the first text starts at the left edge, the last ends at the right one. */
    fun axis(ticks: List<Pair<Float, String>>) {
        val y = plot + 4.dp.toPx()
        ticks.first().let { (x, text) -> write(text, x, y, Align.START) }
        ticks.last().let { (x, text) -> write(text, x, y, Align.END) }
        ticks.drop(1).dropLast(1).forEach { (x, text) -> write(text, x, y) }
    }

    fun grid(y: Float, text: String? = null) {
        drawLine(colors.hair, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
        if (text != null) write(text, size.width, y - 1.dp.toPx(), Align.END, above = true)
    }

    /** One stretch without gaps; a single value becomes a dot. */
    fun line(points: List<Offset>, color: Color) {
        if (points.size == 1) return drawCircle(color, 2.5.dp.toPx(), points.single())
        val path = Path().apply { points.forEachIndexed { i, it -> if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
        drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }

    /** Behind days without a value, or an empty place would look like a low one. */
    fun gap(from: Float, to: Float) = drawRect(colors.soft.copy(alpha = GAP), Offset(from, 0f), Size(to - from, plot))

    /** A day to look for: a thin line with a dot at the top, so that it is no gap. */
    fun mark(x: Float) {
        drawLine(colors.ink.copy(alpha = .35f), Offset(x, 3.dp.toPx()), Offset(x, plot), 1.5.dp.toPx())
        drawCircle(colors.ink, 3.dp.toPx(), Offset(x, 3.dp.toPx()))
    }

    /** What is chosen: a line over the whole height. */
    fun cursor(x: Float) = drawLine(colors.ink, Offset(x, 0f), Offset(x, plot), 1.dp.toPx())

    /** From here on another device measured. */
    fun device(x: Float) = drawLine(colors.soft, Offset(x, 0f), Offset(x, plot), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))

    /** The usual range as a band behind a line, open where nothing was usual. From left to right: x, upper and lower end. */
    fun band(places: List<Triple<Float, Float, Float>?>, color: Color) = stretches(places) { run ->
        val path = Path().apply {
            run.forEachIndexed { i, (x, top, _) -> if (i == 0) moveTo(x, top) else lineTo(x, top) }
            run.reversed().forEach { (x, _, bottom) -> lineTo(x, bottom) }
            close()
        }
        drawPath(path, color.copy(alpha = BAND))
    }

    /** Lines through all points, open where one is missing. */
    fun lines(points: List<Offset?>, color: Color) = stretches(points) { line(it, color) }

    private fun <T : Any> stretches(all: List<T?>, draw: (List<T>) -> Unit) {
        var run = mutableListOf<T>()
        for (it in all + null) if (it != null) run += it else if (run.isNotEmpty()) { draw(run); run = mutableListOf() }
    }

    /** The newest value, with a ring in the color of the card around it. */
    fun end(at: Offset, color: Color) = dot(at, color, 4.5.dp)

    fun dot(at: Offset, color: Color, radius: Dp) {
        drawCircle(colors.card, (radius + 2.dp).toPx(), at)
        drawCircle(color, radius.toPx(), at)
    }

    /** A value outside the usual range. */
    fun ring(at: Offset, color: Color) {
        drawCircle(colors.card, 3.5.dp.toPx(), at)
        drawCircle(color, 3.dp.toPx(), at, style = Stroke(1.6.dp.toPx()))
    }

    fun bar(x: Float, y: Float, width: Float, height: Float, color: Color, radius: Dp = 3.dp) =
        drawRoundRect(color, Offset(x, y), Size(width, height), CornerRadius(minOf(radius.toPx(), width / 2, height / 2)))
}

private const val BAND = .15f
private const val GAP = .13f

/** What is chosen on a chart, as a place from 0 to 1 in both directions. Null if nothing is. Charts that share it are read together. */
typealias Touch = MutableState<Offset?>

/**
 * A chart. With a [touch], a tap or dragging sideways chooses a place, which stays chosen;
 * dragging up or down still scrolls the page. Without, it is only a picture.
 * [edge]: so much is left free beside the first and the last value.
 * [line]: at the place itself. A chart of single values draws it where the value is.
 */
@Composable
fun Chart(description: String, height: Dp, touch: Touch?, axis: Dp = 20.dp, right: Dp = 0.dp, edge: Dp = 0.dp, line: Boolean = true, draw: Plot.() -> Unit) {
    val colors = palette
    val measurer = rememberTextMeasurer()
    // The text below and beside the plot grows with the text size of the phone.
    val larger = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val beside = right * larger
    val below = if (axis == 0.dp) 0.dp else axis + 16.dp * (larger - 1)
    Canvas(
        Modifier.fillMaxWidth().height(height + below).semantics { contentDescription = description }.then(
            if (touch == null) Modifier else Modifier.pointerInput(touch, beside) {
                val wide = size.width - beside.toPx()
                fun show(at: Offset) { touch.value = Offset(((at.x - edge.toPx()) / (wide - 2 * edge.toPx())).coerceIn(0f, 1f), (at.y / height.toPx()).coerceIn(0f, 1f)) }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    // A slanted swipe that goes more up or down than sideways is for the page, to its end: the chart then moves along with the finger.
                    var scrolls = false
                    val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                        val (x, y) = change.position - down.position
                        if (abs(y) > abs(x)) scrolls = true
                        if (!scrolls) { change.consume(); show(change.position) }
                    }
                    if (drag != null) horizontalDrag(drag.id) { it.consume(); show(it.position) }
                    // Scrolling the page ends here too, but without lifting the finger.
                    else if (!scrolls && currentEvent.changes.any { it.id == down.id && it.changedToUp() }) show(down.position)
                }
            },
        ),
    ) {
        val plot = Plot(this, measurer, colors, height.toPx(), size.width - beside.toPx())
        plot.draw()
        if (line) touch?.value?.let { at -> plot.cursor(edge.toPx() + at.x * (plot.wide - 2 * edge.toPx())) }
    }
}

/** What the grey in a [TrendChart] says. Null if there is none. */
fun gapNote(measure: Measure, trend: Trend): String? = when {
    !measure.daily || trend.gaps.isEmpty() -> null
    measure == Measure.RECOVERY -> "Grey: no score. It needs HRV, resting heart rate and ${Recovery.ENOUGH} nights before"
    else -> "Grey: no value"
}

@Composable
fun rememberTouch(vararg keys: Any?): Touch = remember(*keys) { mutableStateOf(null) }

/** Maps values to the height of a plot, with some air at both ends. */
class Scale(private val low: Double, private val high: Double, private val height: Float, private val air: Float) {
    fun y(value: Double): Float = air + (height - 2 * air) * (1 - (value - low) / (high - low)).toFloat()
}

/** Which point is chosen. */
fun Trend.at(touch: Offset): Int = (touch.x * points.lastIndex + .5f).toInt()

/** "12 Dec", "Week to 12 Dec", or "March 2021" where a point is a month. */
fun Trend.time(i: Int): String = points[i].let { if (period == Period.ALL) it.to.format(WHOLE_MONTH) else (if (it.from == it.to) "" else "Week to ") + it.to.format(DAY_MONTH) }

/** The chosen value, such as "12 Dec · 48 ms". */
fun Trend.reading(touch: Offset, measure: Measure): String = at(touch).let { "${time(it)} · ${points[it].value?.let(measure::text) ?: "no value"}" }

/** Values over time in front of what was usual on each day. What differed has a ring. A [second] trend shares the scale. [today]: the trend ends today. */
@Composable
fun TrendChart(
    trend: Trend, measure: Measure, height: Dp, touch: Touch?, dates: Boolean = true, second: Trend? = null, average: String? = trend.average?.let(measure::text),
    marks: Set<LocalDate> = emptySet(), today: Boolean = true,
) {
    val points = trend.points
    val color = palette.of(measure)
    val weeks = points.first().from != points.first().to
    val title = "${measure.title}, ${points.first().from.format(DAY_MONTH_YEAR)} to ${points.last().to.format(DAY_MONTH_YEAR)}: " + (average?.let { "average $it" } ?: "no values")
    Chart(title, height, touch, axis = if (dates) 20.dp else 0.dp, right = 40.dp, edge = EDGE, line = false) {
        val trends = listOfNotNull(trend, second)
        val values = trends.flatMap { it.points }.flatMap { listOf(it.value, it.usual?.low, it.usual?.high) }.filterNotNull()
        val edge = EDGE.toPx()
        fun x(i: Int) = edge + (wide - 2 * edge) * i / points.lastIndex
        val half = (x(1) - x(0)) / 2
        if (measure.daily) for (it in trend.gaps) gap((x(it.first) - half).coerceAtLeast(0f), (x(it.last) + half).coerceAtMost(wide))
        if (!weeks) points.forEachIndexed { i, it -> if (it.to in marks) mark(x(i)) }
        for (i in trend.devices) device(x(i) - half)
        val chosen = touch?.value?.let(trend::at)
        if (chosen != null) cursor(x(chosen))
        if (values.isEmpty()) return@Chart
        val (low, high) = measure.scale(values)
        val scale = Scale(low, high, plot, 5.dp.toPx())
        for (it in measure.ticks(low, high)) grid(scale.y(it), measure.short(it))
        // A day that is not over would look like a fall, so it stands alone.
        val open = measure.running && !weeks && today
        for ((points) in trends) {
            band(points.mapIndexed { i, it -> it.usual?.let { usual -> Triple(x(i), scale.y(usual.high), scale.y(usual.low)) } }, color)
            val places = points.mapIndexed { i, it -> it.value?.let { value -> Offset(x(i), scale.y(value)) } }
            // What hardly changes is measured now and then, so the line goes on to the next value.
            lines(if (open) places.dropLast(1) else if (measure.lasting) places.filterNotNull() else places, color)
            if (!weeks && points.size <= 31) points.forEachIndexed { i, it ->
                val usual = it.usual
                if (it.value != null && usual != null && usual.state(measure, it.value!!) != State.USUAL && !(open && i == points.lastIndex)) ring(places[i]!!, color)
            }
            (if (measure.lasting) places.lastOrNull { it != null } else places.last())?.let { if (open) ring(it, colors.soft) else end(it, color) }
            if (chosen != null) places[chosen]?.let { end(it, colors.ink) }
        }
        if (dates) axis(
            listOf(0f to points.first().from, wide / 2 to points[points.size / 2].from).map { (x, day) -> x to day.format(if (weeks) MONTH_YEAR else DAY_MONTH) } + (wide to if (today) "today" else points.last().to.format(if (weeks) MONTH_YEAR else DAY_MONTH)),
        )
    }
}

/** So that the first and the last point of a trend are not cut. */
private val EDGE = 5.dp

private val MONTH_YEAR = DateTimeFormatter.ofPattern("MMM yy", Locale.ENGLISH)

/** The middle of each week, open where one has too few values. With [scale] it says what the height stands for. */
@Composable
fun WeeksChart(change: Change, height: Dp, scale: Boolean) {
    val measure = change.measure
    val color = palette.of(measure)
    Chart("${measure.title} per week, from ${measure.text(change.before)} to ${measure.text(change.now)}", height, null, axis = if (scale) 20.dp else 0.dp, right = if (scale) 40.dp else 0.dp) {
        val (low, high) = measure.scale(change.weeks.mapNotNull { it.value })
        val y = Scale(low, high, plot, 6.dp.toPx())
        val edge = 6.dp.toPx()
        fun x(i: Int) = edge + (wide - 2 * edge) * i / change.weeks.lastIndex
        if (scale) for (it in measure.ticks(low, high)) grid(y.y(it), measure.short(it))
        val places = change.weeks.mapIndexed { i, it -> it.value?.let { value -> Offset(x(i), y.y(value)) } }
        lines(if (measure.lasting) places.filterNotNull() else places, color)
        places.last { it != null }?.let { end(it, color) }
        if (scale) axis(listOf(0f to change.since.format(DAY_MONTH), wide / 2 to change.weeks[change.weeks.size / 2].from.format(DAY_MONTH), wide to "this week"))
    }
}

/** A small trend beside a value, without any text. */
@Composable
fun Spark(trend: Trend, usual: Usual?, measure: Measure, modifier: Modifier) {
    val color = palette.of(measure)
    val ground = palette.card
    val measurer = rememberTextMeasurer()
    val colors = palette
    if (measure.sessions) return Canvas(modifier) {
        // Days with nothing to join: a bar each.
        val high = trend.points.maxOfOrNull { it.value ?: 0.0 }?.takeIf { it > 0 } ?: return@Canvas
        val slot = size.width / trend.points.size
        val gap = minOf(1.5.dp.toPx(), slot / 4)
        trend.points.forEachIndexed { i, it ->
            val tall = ((it.value ?: return@forEachIndexed) / high * size.height * .85f).toFloat()
            drawRoundRect(color, Offset(i * slot + gap / 2, size.height - tall), Size(slot - gap, tall), CornerRadius(gap))
        }
    }
    Canvas(modifier) {
        // Today is not over. Weeks and months leave it out already.
        val points = if (measure.running && trend.period.step == 1) trend.points.dropLast(1) else trend.points
        val values = points.mapNotNull { it.value } + listOfNotNull(usual?.low, usual?.high)
        if (points.none { it.value != null }) return@Canvas
        val air = if (values.max() > values.min()) 0.0 else 1.0
        val scale = Scale(values.min() - air, values.max() + air, size.height, 4.dp.toPx())
        val edge = 4.dp.toPx()
        fun x(i: Int) = edge + (size.width - 2 * edge) * i / points.lastIndex
        Plot(this, measurer, colors, size.height, size.width).apply {
            if (usual != null) drawRoundRect(color.copy(alpha = BAND), Offset(0f, scale.y(usual.high)), Size(size.width, (scale.y(usual.low) - scale.y(usual.high)).coerceAtLeast(2.dp.toPx())), CornerRadius(3.dp.toPx()))
            val places = points.mapIndexed { i, it -> it.value?.let { value -> Offset(x(i), scale.y(value)) } }
            lines(if (measure.lasting) places.filterNotNull() else places, color)
            (if (measure.lasting) places.lastOrNull { it != null } else places.last())?.let { drawCircle(ground, 5.dp.toPx(), it); drawCircle(color, 3.5.dp.toPx(), it) }
        }
    }
}

/** The usual range as a bar, and a value as a dot on it. The thin line goes from the lowest to the highest value of the last 60 days. */
@Composable
fun Meter(measure: Measure, value: Double, usual: Usual, modifier: Modifier = Modifier, color: Color = palette.of(measure), dot: Color = color) {
    val colors = palette
    Canvas(modifier.fillMaxWidth().height(20.dp)) {
        val edge = 7.dp.toPx()
        val middle = size.height / 2
        val low = minOf(usual.min, value)
        val span = (maxOf(usual.max, value) - low).takeIf { it > 0 } ?: 1.0
        fun x(v: Double) = edge + (size.width - 2 * edge) * ((v - low) / span).toFloat()
        fun bar(from: Float, to: Float, height: Float, color: Color) = drawRoundRect(color, Offset(from, middle - height / 2), Size(to - from, height), CornerRadius(height / 2))
        bar(0f, size.width, 4.dp.toPx(), colors.hair)
        bar(x(usual.low) - edge / 2, x(usual.high) + edge / 2, 8.dp.toPx(), color.copy(alpha = .4f))
        drawCircle(colors.card, 8.dp.toPx(), Offset(x(value), middle))
        drawCircle(dot, 6.dp.toPx(), Offset(x(value), middle))
    }
}

/** So many weeks touch each day of a year: [YearCard] has a column for each. */
private const val WEEKS = 53

/** What [YearCard] shows begins at most so many days before its end. */
const val CALENDAR = WEEKS * 7L

/** The year up to [end] as a calendar with a column per week, darker for more. A day without a value is an outline. */
@Composable
fun YearCard(values: Map<LocalDate, Double>, measure: Measure, today: LocalDate, end: LocalDate) {
    val first = end.minusDays((WEEKS - 1) * 7L + end.dayOfWeek.value - 1)
    // What still grows would look like a low day.
    val open = today.takeIf { measure.running }
    val shown = remember(values, end) { values.filterKeys { it >= first && it <= end && it != open }.values.sorted() }
    if (shown.isEmpty()) return
    val color = palette.of(measure)
    // One odd day would make all others look the same.
    val low = shown[(shown.lastIndex * .04).toInt()]
    val high = shown[(shown.lastIndex * .96).toInt()]
    val touch = rememberTouch(values, end)
    val chosen = touch.value?.let { first.plusDays((it.x * WEEKS).toInt().coerceAtMost(WEEKS - 1) * 7L + (it.y * 7).toInt().coerceAtMost(6)) }?.takeIf { it <= end }
    val text = chosen?.let { "${it.format(DAY_MONTH)} · ${values[it]?.let(measure::text) ?: "no value"}${if (it == open && it in values) " so far" else ""}" }
    Card {
        Heading(if (measure.group == Group.SLEEP) "Every night of the year" else "Every day of the year", Modifier.padding(bottom = 10.dp))
        BoxWithConstraints {
            val cell = maxWidth / WEEKS
            Chart("${measure.title} on ${shown.size} days of the year to ${end.format(DAY_MONTH_YEAR)}, from ${measure.text(shown.first())} to ${measure.text(shown.last())}", cell * 7, touch, line = false) {
                val side = wide / WEEKS
                val gap = 1.dp.toPx()
                var month = first.month
                var day = first
                while (day <= end) {
                    val i = (day.toEpochDay() - first.toEpochDay()).toInt()
                    val at = Offset(i / 7 * side, i % 7 * side)
                    val value = values[day].takeIf { day != open }
                    if (value == null) drawRect(colors.hair, at + Offset(gap, gap), Size(side - 2 * gap, side - 2 * gap), style = Stroke(gap))
                    else drawRoundRect(
                        color.copy(alpha = .12f + .88f * (if (high > low) (value - low) / (high - low) else 1.0).coerceIn(0.0, 1.0).toFloat()),
                        at + Offset(gap / 2, gap / 2), Size(side - gap, side - gap), CornerRadius(gap),
                    )
                    if (day == chosen) drawRect(colors.ink, at - Offset(gap / 2, gap / 2), Size(side + gap, side + gap), style = Stroke(1.5.dp.toPx()))
                    if (i % 7 == 0 && day.month != month) {
                        month = day.month
                        if (month.value % 2 == 1) write(day.format(MONTH), at.x, plot + 4.dp.toPx(), Plot.Align.START)
                    }
                    day = day.plusDays(1)
                }
            }
        }
        // Below, because a long one wraps when the text is large, and the days must not move under the finger.
        Reading(touch, text, if (measure.group == Group.SLEEP) "Tap a night for its value" else "Tap a day for its value", Modifier.padding(top = 6.dp))
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Soft(measure.text(low), size = 13)
            Box(Modifier.width(56.dp).height(8.dp).clip(RoundedCornerShape(4.dp)).background(Brush.horizontalGradient(listOf(color.copy(alpha = .12f), color))))
            Soft(measure.text(high), size = 13)
        }
        Soft(if (open == null || end != today) "An outline is a day without a value." else "An outline is a day without a value, or today: it is not over.", Modifier.padding(top = 2.dp), 13)
    }
}

private val MONTH = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)
