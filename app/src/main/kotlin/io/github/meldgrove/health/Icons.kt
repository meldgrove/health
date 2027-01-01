package io.github.meldgrove.health

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.Group
import io.github.meldgrove.health.core.Measure

/** Lines on a square of 24 by 24. */
enum class Sign(val path: String) {
    SUN("M16 12a4 4 0 1 1-8 0a4 4 0 1 1 8 0M12 3v2M12 19v2M3 12h2M19 12h2M5.6 5.6L7 7M17 17l1.4 1.4M5.6 18.4L7 17M17 7l1.4-1.4"),
    GRID("M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z"),
    BOOK("M6 4h12v16H6zM9 9h6M9 13h6"),
    CHART("M4 5v14h16M7 15l4-5l3 3l5-7"),
    SETTINGS("M4 7h9M17 7h3M4 17h3M11 17h9M17 7a2 2 0 1 1-4 0a2 2 0 1 1 4 0M11 17a2 2 0 1 1-4 0a2 2 0 1 1 4 0"),
    MOON("M20 14.5A8.5 8.5 0 0 1 9.5 4a8.5 8.5 0 1 0 10.5 10.5z"),
    BED("M3 6v12M3 14h18v4M21 14v-2a3 3 0 0 0-3-3h-7v5"),
    WAKE("M4 18h16M7 18a5 5 0 0 1 10 0M12 5v4M5.5 9.5L7 11M18.5 9.5L17 11"),
    STAGES("M4 16h4v-5h4v7h4V8h4"),
    PULSE("M3 12h4l2.5-6l4 12l2.5-6h5"),
    HEART("M12 20s-7.500-4.600-7.500-10A4.300 4.300 0 0 1 12 7.300A4.300 4.300 0 0 1 19.500 10c0 5.400-7.500 10-7.500 10z"),
    BEATS("M4 9v6M8 6v12M12 9v6M16 4v16M20 9v6"),
    SHOE("M4 17v-3l6-1l3-7l3 1.5l-.5 4L21 14v3z"),
    BOAT("M3 14h18c-1 3-3.600 5-9 5s-8-2-9-5zM6 4l9 10M4.500 5.500l3-3"),
    SCALE("M8 4h8a4 4 0 0 1 4 4v8a4 4 0 0 1-4 4H8a4 4 0 0 1-4-4V8a4 4 0 0 1 4-4zM8.500 10a5 5 0 0 1 7 0L12 13z"),
    TAPE("M3 8h18v8H3zM7 8v3M11 8v4M15 8v3M19 8v4"),
    DROP("M12 4s6 6.200 6 10.200A6 6 0 0 1 6 14.200C6 10.200 12 4 12 4z"),
    ARM("M5 9v6M8 7v10M16 7v10M19 9v6M8 12h8"),
    BREATH("M3 9h10a2.500 2.500 0 1 0-2.500-2.500M3 13h15a2.500 2.500 0 1 1-2.500 2.500M3 17h7"),
    THERMOMETER("M10 14V5.500a2 2 0 0 1 4 0V14a4 4 0 1 1-4 0M12 9v8"),
    CUFF("M4 14a8 8 0 1 1 16 0M12 14l4-4M7 19h10"),
    CALM("M14.200 6a2.200 2.200 0 1 1-4.400 0a2.200 2.200 0 1 1 4.400 0M12 9v5M12 10l-5 4M12 10l5 4M4 19c3-4 13-4 16 0"),
    BACK("M14.500 5.500L8 12l6.500 6.500"),
    NEXT("M9.500 5.500L16 12l-6.500 6.500"),
    DOWN("M5.500 9.500L12 16l6.500-6.500"),
    UP("M5.500 14.500L12 8l6.500 6.500"),
    PLUS("M12 5v14M5 12h14"),
    MINUS("M5 12h14"),
    HANDLE("M5 9h14M5 15h14"),
    CHECK("M5 12.500l4.500 4.500L19 7.500"),
    CLOSE("M6 6l12 12M18 6L6 18"),
    GAUGE("M5.600 18.400a9 9 0 1 1 12.800 0M12 12l4-4"),
    BATTERY("M4 8h14v8H4zM21 11v2M7 11v2M10 11v2M13 11v2"),
    FLAME("M12 3c1 4 6 6 6 11a6 6 0 0 1-12 0c0-2 1-3.500 2-4.500c.5 1.500 1.500 2 2.500 2C10.500 8 10.500 5.500 12 3z"),
}

val Measure.sign
    get() = when (this) {
        Measure.RECOVERY -> Sign.BATTERY
        Measure.SLEEP, Measure.SLEEP_SCORE -> Sign.MOON
        Measure.EFFORT -> Sign.FLAME
        Measure.FELL_ASLEEP -> Sign.BED
        Measure.WOKE_UP -> Sign.WAKE
        Measure.DEEP, Measure.REM, Measure.LIGHT, Measure.AWAKE -> Sign.STAGES
        Measure.HEART_RATE -> Sign.PULSE
        Measure.RESTING -> Sign.HEART
        Measure.HRV, Measure.HRV_SDNN -> Sign.BEATS
        Measure.BLOOD_PRESSURE -> Sign.CUFF
        Measure.VO2_MAX, Measure.BREATHING -> Sign.BREATH
        Measure.OXYGEN -> Sign.DROP
        Measure.SKIN -> Sign.THERMOMETER
        Measure.MINDFULNESS -> Sign.CALM
        Measure.STEPS -> Sign.SHOE
        Measure.ACTIVITIES -> Sign.BOAT
        Measure.WEIGHT -> Sign.SCALE
        Measure.WAIST, Measure.NARROW_WAIST, Measure.CHEST, Measure.HIPS, Measure.NECK, Measure.WAIST_TO_HEIGHT, Measure.RIGHT_UPPER_ARM, Measure.LEFT_UPPER_ARM, Measure.RIGHT_THIGH, Measure.LEFT_THIGH -> Sign.TAPE
        Measure.BODY_FAT, Measure.BODY_FAT_ESTIMATE -> Sign.DROP
        Measure.MUSCLE -> Sign.ARM
    }

val Group.sign get() = if (this == Group.SCORES) Sign.GAUGE else measures.first().let { if (it == Measure.HEART_RATE) Sign.HEART else it.sign }

/** Only decoration: what it says always stands beside it or in the description of the button. */
@Composable
fun Icon(sign: Sign, color: Color = palette.ink, size: Dp = 20.dp) {
    val path = remember(sign) { PathParser().parsePathString(sign.path).toPath() }
    Canvas(Modifier.size(size)) {
        scale(this.size.width / 24, Offset.Zero) { drawPath(path, color, style = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
    }
}
