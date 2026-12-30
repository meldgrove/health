package io.github.meldgrove.health

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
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
import io.github.meldgrove.health.core.Period
import io.github.meldgrove.health.core.Trend
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

val DAY_MONTH: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

/** Draws inside a chart: the plot is [plot] high and [wide] wide, below it is room for the axis. */
class Plot(private val scope: DrawScope, private val measurer: TextMeasurer, val colors: Palette, val plot: Float, val wide: Float) : DrawScope by scope {
    enum class Align { START, MIDDLE, END }

    private val written = mutableListOf<Rect>()

    /** Left out where it would cover an earlier text, which happens with large text. */
    fun write(text: String, x: Float, y: Float, align: Align = Align.MIDDLE, above: Boolean = false) {
        val laid = measurer.measure(text, style(12, FontWeight.Normal, colors.soft))
        val left = when (align) { Align.START -> x; Align.MIDDLE -> x - laid.size.width / 2; Align.END -> x - laid.size.width }
        val place = Rect(Offset(left.coerceIn(0f, (size.width - laid.size.width).coerceAtLeast(0f)), if (above) y - laid.size.height else y), laid.size.toSize())
        if (written.any { it.inflate(2.dp.toPx()).overlaps(place) }) return
        written += place
        drawText(laid, topLeft = place.topLeft)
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

    fun bar(x: Float, y: Float, width: Float, height: Float, color: Color, radius: Dp = 3.dp) =
        drawRoundRect(color, Offset(x, y), Size(width, height), CornerRadius(minOf(radius.toPx(), width / 2, height / 2)))
}

/**
 * A chart that shows single values while a finger is on it. [onTouch] gets the
 * place from 0 to 1 along the plot, or null when the finger leaves. Dragging
 * up or down still scrolls the page.
 */
@Composable
fun Chart(description: String, height: Dp, onTouch: (Float?) -> Unit, axis: Dp = 20.dp, right: Dp = 0.dp, draw: Plot.() -> Unit) {
    val colors = palette
    val measurer = rememberTextMeasurer()
    var touch by remember { mutableStateOf<Float?>(null) }
    val current by rememberUpdatedState(onTouch)
    // The text below and beside the plot grows with the text size of the phone.
    val larger = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val beside = right * larger
    Canvas(
        Modifier.fillMaxWidth().height(height + axis + 16.dp * (larger - 1)).semantics { contentDescription = description }.pointerInput(beside) {
            val wide = size.width - beside.toPx()
            fun show(x: Float?) { touch = x?.let { (it / wide).coerceIn(0f, 1f) }; current(touch) }
            awaitEachGesture {
                val down = awaitFirstDown()
                show(down.position.x)
                val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume(); show(change.position.x) }
                if (drag != null) horizontalDrag(drag.id) { it.consume(); show(it.position.x) }
                show(null)
            }
        },
    ) {
        val plot = Plot(this, measurer, colors, height.toPx(), size.width - beside.toPx())
        plot.draw()
        touch?.let { drawLine(colors.soft, Offset(it * plot.wide, 0f), Offset(it * plot.wide, plot.plot), 1.dp.toPx()) }
    }
}

/** Maps values to the height of a plot, with some air at both ends. */
class Scale(private val low: Double, private val high: Double, private val height: Float, private val air: Float) {
    fun y(value: Double): Float = air + (height - 2 * air) * (1 - (value - low) / (high - low)).toFloat()
}

/** Several [trends] of the same period share one scale. */
@Composable
fun TrendChart(trends: List<Trend>, period: Period, bars: Boolean, color: Color, height: Dp, description: String, onTouch: (Trend.Point?) -> Unit) {
    val points = trends.first().points
    Chart(description, height, { at -> onTouch(at?.let { points[(it * points.lastIndex + .5f).toInt()] }) }) {
        val values = trends.flatMap { it.points }.mapNotNull { it.value }
        if (bars) {
            val slot = wide / points.size
            val width = minOf(24.dp.toPx(), slot - 2.dp.toPx())
            grid(plot)
            points.forEachIndexed { i, it -> it.value?.let { v -> (v / values.max() * plot).toFloat().let { h -> bar(i * slot + (slot - width) / 2, plot - h, width, h, color) } } }
        } else if (values.isNotEmpty()) {
            val edge = 4.dp.toPx()
            val pad = ((values.max() - values.min()) * .1).takeIf { it > 0 } ?: 1.0
            val scale = Scale(values.min() - pad, values.max() + pad, plot, 6.dp.toPx())
            fun x(i: Int) = edge + (wide - 2 * edge) * i / points.lastIndex
            for (trend in trends) {
                trend.average?.let { grid(scale.y(it)) }
                var run = mutableListOf<Offset>()
                trend.points.forEachIndexed { i, it ->
                    val value = it.value
                    if (value != null) run += Offset(x(i), scale.y(value))
                    if ((value == null || i == points.lastIndex) && run.isNotEmpty()) { line(run, color); run = mutableListOf() }
                }
                val last = trend.points.indexOfLast { it.value != null }
                if (last < 0) continue
                val end = Offset(x(last), scale.y(trend.points[last].value!!))
                drawCircle(colors.card, 6.dp.toPx(), end)
                drawCircle(color, 4.dp.toPx(), end)
            }
        }
        axis(listOf(0f to points.first().from, wide / 2 to points[points.size / 2].from, wide to points.last().to).map { (x, day) -> x to label(day, period) })
    }
}

private fun label(day: LocalDate, period: Period) =
    if (period == Period.YEAR) day.format(DateTimeFormatter.ofPattern("MMM yy", Locale.ENGLISH)) else day.format(DAY_MONTH)
