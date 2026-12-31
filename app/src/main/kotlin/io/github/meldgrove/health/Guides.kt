package io.github.meldgrove.health

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Site

/**
 * How to measure so that values can be compared later. The places are those of
 * the NHANES and NIHR Southampton manuals, except the waist: the navel is
 * easier to find again than the middle between two bones.
 */
private val Site.steps: List<String>
    get() = when (this) {
        Site.WEIGHT -> listOf(
            "In the morning, after the toilet and before you eat or drink.",
            "Without clothes, or always in the same ones.",
            "Put the scale on a hard, level floor.",
        )
        Site.WAIST -> listOf(
            "Stand relaxed. Do not pull in your belly.",
            "Put the tape around your body at the height of your navel, level all the way round. A mirror helps.",
            "Breathe out normally and read the tape before you breathe in again.",
        )
        Site.CHEST -> listOf(
            "Lift your arms and put the tape around your chest at the height of the nipples, level across your back.",
            "Let your arms hang down again.",
            "Breathe out normally and read the tape before you breathe in again.",
        )
        Site.HIPS -> listOf(
            "Stand with your feet together.",
            "Put the tape around the widest part of your buttocks, level all the way round. Look from the side in a mirror to find it.",
        )
        Site.UPPER_ARM -> listOf(
            "Bend your elbow to a right angle. Mark the middle between the bony tip of your shoulder and the tip of your elbow.",
            "Let the arm hang down loosely. Do not tense the muscle.",
            "Put the tape around the arm at the mark.",
        )
        Site.THIGH -> listOf(
            "Sit down. Mark the middle between the crease of your groin and the upper edge of your kneecap.",
            "Stand up with your weight on both feet and your muscles loose.",
            "Put the tape around the thigh at the mark, level all the way round.",
        )
    }

private val Site.note: String
    get() = when (this) {
        Site.WEIGHT -> "Weight often changes by a kilogram from one day to the next. Look at the average."
        Site.WAIST -> "Doctors often measure at another height, so compare this only with your own values."
        Site.UPPER_ARM, Site.THIGH -> "Always measure the same side, or both."
        else -> ""
    }

const val EVERY_TAPE = "With a tape: on bare skin, touching it all around without pressing in. Measure twice. If the two differ by more than 1 cm, measure again."

/** The text beside a drawing, or below it with large text. */
@Composable
fun Guide(site: Site, measures: List<Measure>) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(palette.ground).padding(14.dp), Arrangement.spacedBy(10.dp),
) {
    val drawing = site != Site.WEIGHT
    val beside = drawing && LocalDensity.current.fontScale <= 1.4f
    if (drawing && !beside) Drawing(site, measures, Modifier.width(180.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (beside) Drawing(site, measures, Modifier.width(112.dp))
        Column(Modifier.weight(1f), Arrangement.spacedBy(8.dp)) {
            site.steps.forEachIndexed { i, step -> Label("${i + 1}. $step", 14) }
        }
    }
    if (site.note.isNotEmpty()) Soft(site.note)
}

/** What a drawing shows of the [FIGURE], and where the tape lies: from the left to the right end at one height. */
private class View(val part: Rect, val left: Float, val right: Float, val height: Float, val bend: Float, val dots: List<Offset>, val rule: Boolean = false)

private fun view(site: Site) = when (site) {
    Site.CHEST -> View(Rect(40f, 50f, 160f, 190f), 65f, 135f, 120f, 5f, listOf(Offset(82f, 121f), Offset(118f, 121f)))
    Site.HIPS -> View(Rect(40f, 140f, 160f, 280f), 61.5f, 138.5f, 216f, 5f, emptyList())
    Site.UPPER_ARM -> View(Rect(4f, 60f, 100f, 172f), 43f, 62.5f, 124f, 2f, listOf(Offset(51f, 87f), Offset(39f, 160f)), true)
    Site.THIGH -> View(Rect(36f, 196f, 156f, 336f), 63.5f, 94.5f, 267f, 3f, listOf(Offset(78f, 222f), Offset(80f, 312f)), true)
    Site.WAIST, Site.WEIGHT -> View(Rect(40f, 95f, 160f, 235f), 70.5f, 129.5f, 176f, 5f, listOf(Offset(100f, 176f)))
}

@Composable
private fun Drawing(site: Site, measures: List<Measure>, modifier: Modifier) {
    val colors = palette
    val figure = remember { PathParser().parsePathString(FIGURE).toPath() }
    val view = view(site)
    // Seen from the front, so the right side of the body is on the left. The other side is the same drawing turned over.
    val right = !site.sides || site.measures.first() in measures
    Canvas(modifier.aspectRatio(view.part.width / view.part.height).clipToBounds().semantics { contentDescription = "Drawing: ${site.title}, seen from the front, with the tape" }) {
        val by = size.width / view.part.width
        scale(by, by, Offset.Zero) {
            scale(if (right) 1f else -1f, 1f, Offset(view.part.width / 2, 0f)) {
                translate(-view.part.left, -view.part.top) {
                    drawPath(figure, colors.hair)
                    tape(view, colors)
                }
            }
        }
    }
}

private fun DrawScope.tape(view: View, colors: Palette) {
    if (view.rule) drawLine(colors.ink, view.dots.first(), view.dots.last(), 1.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3f)))
    for (it in view.dots) drawCircle(colors.ink, 2.6f, it)
    val path = Path().apply {
        moveTo(view.left, view.height)
        quadraticTo((view.left + view.right) / 2, view.height + 2 * view.bend, view.right, view.height)
    }
    drawPath(path, colors.body, style = Stroke(4.5f, cap = StrokeCap.Round))
}

/** A person from the front, 200 wide and 420 high. */
private const val FIGURE =
    "M100 56C100 56 106.5 53.33 108 55C109.5 56.67 107.5 62.83 109 66C110.5 69.17 112.8 71.83 117 74C121.2 76.17 129 76.83 134 79" +
    "C139 81.17 143.8 82.83 147 87C150.2 91.17 151.5 97.17 153 104C154.5 110.8 154.7 120 156 128C157.3 136 159.2 144 161 152C162.8 160 165.3 168 167 176" +
    "C168.7 184 169.8 193 171 200C172.2 207 173.2 212.3 174 218C174.8 223.7 176.3 229.3 176 234C175.7 238.7 173.7 244.2 172 246" +
    "C170.3 247.8 167.5 247.3 166 245C164.5 242.7 163.7 236.8 163 232C162.3 227.2 163.2 222 162 216C160.8 210 158.2 203 156 196C153.8 189 151 181.3 149 174" +
    "C147 166.7 145.5 159.3 144 152C142.5 144.7 141.3 136.7 140 130C138.7 123.3 136 112 136 112C136 112 135 125.3 134 132C133 138.7 131 146 130 152" +
    "C129 158 127.8 162 128 168C128.2 174 129.7 181.3 131 188C132.3 194.7 134.7 201.3 136 208C137.3 214.7 138.7 220.3 139 228" +
    "C139.3 235.7 138.8 245.3 138 254C137.2 262.7 135.5 271.7 134 280C132.5 288.3 130.2 297.3 129 304C127.8 310.7 126.8 313.7 127 320" +
    "C127.2 326.3 130 334.3 130 342C130 349.7 128.7 357.7 127 366C125.3 374.3 121.3 386 120 392C118.7 398 118.2 398.8 119 402" +
    "C119.8 405.2 124.7 408.8 125 411C125.3 413.2 123.8 414.5 121 415C118.2 415.5 110.7 415.8 108 414C105.3 412.2 105.2 408.7 105 404" +
    "C104.8 399.3 106.8 393 107 386C107.2 379 106.3 369.7 106 362C105.7 354.3 104.7 347 105 340C105.3 333 107.7 326.7 108 320" +
    "C108.3 313.3 107.5 308.3 107 300C106.5 291.7 105.8 280 105 270C104.2 260 102.8 247.3 102 240C101.2 232.7 100 226 100 226C100 226 98.83 232.7 98 240" +
    "C97.17 247.3 95.83 260 95 270C94.17 280 93.5 291.7 93 300C92.5 308.3 91.67 313.3 92 320C92.33 326.7 94.67 333 95 340C95.33 347 94.33 354.3 94 362" +
    "C93.67 369.7 92.83 379 93 386C93.17 393 95.17 399.3 95 404C94.83 408.7 94.67 412.2 92 414C89.33 415.8 81.83 415.5 79 415" +
    "C76.17 414.5 74.67 413.2 75 411C75.33 408.8 80.17 405.2 81 402C81.83 398.8 81.33 398 80 392C78.67 386 74.67 374.3 73 366C71.33 357.7 70 349.7 70 342" +
    "C70 334.3 72.83 326.3 73 320C73.17 313.7 72.17 310.7 71 304C69.83 297.3 67.5 288.3 66 280C64.5 271.7 62.83 262.7 62 254C61.17 245.3 60.67 235.7 61 228" +
    "C61.33 220.3 62.67 214.7 64 208C65.33 201.3 67.67 194.7 69 188C70.33 181.3 71.83 174 72 168C72.17 162 71 158 70 152C69 146 67 138.7 66 132" +
    "C65 125.3 64 112 64 112C64 112 61.33 123.3 60 130C58.67 136.7 57.5 144.7 56 152C54.5 159.3 53 166.7 51 174C49 181.3 46.17 189 44 196" +
    "C41.83 203 39.17 210 38 216C36.83 222 37.67 227.2 37 232C36.33 236.8 35.5 242.7 34 245C32.5 247.3 29.67 247.8 28 246C26.33 244.2 24.33 238.7 24 234" +
    "C23.67 229.3 25.17 223.7 26 218C26.83 212.3 27.83 207 29 200C30.17 193 31.33 184 33 176C34.67 168 37.17 160 39 152C40.83 144 42.67 136 44 128" +
    "C45.33 120 45.5 110.8 47 104C48.5 97.17 49.83 91.17 53 87C56.17 82.83 61 81.17 66 79C71 76.83 78.83 76.17 83 74C87.17 71.83 89.5 69.17 91 66" +
    "C92.5 62.83 90.5 56.67 92 55C93.5 53.33 100 56 100 56ZM100 10C112 10 119 19 119 32C119 47 110 59 100 59C90 59 81 47 81 32C81 19 88 10 100 10Z"
