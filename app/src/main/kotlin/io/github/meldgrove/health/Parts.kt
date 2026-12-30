package io.github.meldgrove.health

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Period
import io.github.meldgrove.health.core.StageKind

/** Each color stands for one thing, the same on every screen. */
@Immutable
class Palette(
    val ground: Color, val card: Color, val ink: Color, val soft: Color, val hair: Color, val band: Color, val warn: Color,
    val sleep: Color, val heart: Color, val steps: Color, val body: Color, val night: Color,
    val awake: Color, val rem: Color, val light: Color, val deep: Color,
) {
    fun of(measure: Measure) = when (measure) {
        Measure.SLEEP -> sleep
        Measure.HRV, Measure.HRV_SDNN, Measure.RESTING, Measure.VO2_MAX -> heart
        Measure.BREATHING, Measure.OXYGEN, Measure.SKIN -> night
        Measure.STEPS, Measure.MINDFULNESS -> steps
        Measure.WEIGHT, Measure.BODY_FAT, Measure.MUSCLE -> body
    }

    fun of(stage: StageKind) = when (stage) {
        StageKind.AWAKE -> awake
        StageKind.REM -> rem
        StageKind.LIGHT -> light
        StageKind.DEEP -> deep
        StageKind.ASLEEP -> sleep
    }
}

private val Day = Palette(
    ground = Color(0xFFF0F3F8), card = Color.White, ink = Color(0xFF121826), soft = Color(0xFF586174), hair = Color(0xFFDFE4EC), band = Color(0xFFDDE4EE), warn = Color(0xFF9A3B12),
    sleep = Color(0xFF257DE0), heart = Color(0xFFEC4647), steps = Color(0xFF00B894), body = Color(0xFF6A4CE2), night = Color(0xFFB47A00),
    awake = Color(0xFFF47230), rem = Color(0xFF338CED), light = Color(0xFF84B9F3), deep = Color(0xFF1757AC),
)
private val Dark = Palette(
    ground = Color(0xFF12161F), card = Color(0xFF1B202B), ink = Color(0xFFEDF0F6), soft = Color(0xFFA0A9BA), hair = Color(0xFF2C3341), band = Color(0xFF323A4A), warn = Color(0xFFF5A77F),
    sleep = Color(0xFF338CED), heart = Color(0xFFEB6263), steps = Color(0xFF00A888), body = Color(0xFF9887EF), night = Color(0xFFCF9A2C),
    awake = Color(0xFFE76624), rem = Color(0xFF338CED), light = Color(0xFF9DC8F7), deep = Color(0xFF1F66C4),
)
val ZoneColors = listOf(0xFFA9B7BC, 0xFF4FB4F2, 0xFF4CCB74, 0xFFFFAE2B, 0xFFFF6B57).map(::Color)

private val LocalPalette = compositionLocalOf { Day }
val palette: Palette @Composable get() = LocalPalette.current

@Composable
fun Theme(content: @Composable () -> Unit) = CompositionLocalProvider(LocalPalette provides if (isSystemInDarkTheme()) Dark else Day, content)

@Composable
fun Label(
    text: String, size: Int, modifier: Modifier = Modifier, weight: FontWeight = FontWeight.Normal, color: Color = palette.ink, align: TextAlign = TextAlign.Start,
) = BasicText(text, modifier, style(size, weight, color, align))

fun style(size: Int, weight: FontWeight, color: Color, align: TextAlign = TextAlign.Start) =
    TextStyle(color = color, fontSize = size.sp, lineHeight = (size * 1.3).sp, fontWeight = weight, textAlign = align)

@Composable
fun Soft(text: String, modifier: Modifier = Modifier, size: Int = 14, align: TextAlign = TextAlign.Start) = Label(text, size, modifier, color = palette.soft, align = align)

/** A value with large digits and small units, such as "7 h 12 min". */
@Composable
fun Value(text: String, modifier: Modifier = Modifier, size: Int = 24, after: String = "") =
    BasicText(units("$text$after", (size * .6f).coerceAtLeast(16f)), modifier, style(size, FontWeight.SemiBold, palette.ink))

private fun units(text: String, small: Float): AnnotatedString = buildAnnotatedString {
    text.split(' ').forEachIndexed { i, part ->
        if (i > 0) append(' ')
        if (part.first().isDigit() || part.first() in "+−") append(part) else withStyle(SpanStyle(fontSize = small.sp, fontWeight = FontWeight.Normal)) { append(part) }
    }
}

@Composable
fun Dot(color: Color, square: Boolean = false) = Box(Modifier.size(if (square) 12.dp else 9.dp).clip(if (square) RoundedCornerShape(3.dp) else CircleShape).background(color))

/** [question]: something at the top that needs an answer. When it comes, the screen scrolls there. */
@Composable
fun Screen(question: Any? = null, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    LaunchedEffect(question) { if (question != null) scroll.scrollTo(0) }
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable
fun Title(title: String, below: String? = null, end: @Composable () -> Unit = {}) = Row(
    Modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp, bottom = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Label(title, 26, Modifier.semantics { heading() }, FontWeight.SemiBold)
        if (below != null) Soft(below)
    }
    end()
}

@Composable
fun Card(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(palette.card).padding(horizontal = 16.dp, vertical = 14.dp), content = content,
)

/** A name on the left, a short text on the right. */
@Composable
fun Head(name: String, right: String, modifier: Modifier = Modifier) = Row(modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Label(name, 16, Modifier.weight(1f), FontWeight.SemiBold)
    // A share of its own, or a long text leaves the name no room when the text is large.
    if (right.isNotEmpty()) Soft(right, Modifier.weight(1.2f), align = TextAlign.End)
}

@Composable
fun Hairline() = Box(Modifier.fillMaxWidth().padding(vertical = 0.dp).heightIn(min = 1.dp, max = 1.dp).background(palette.hair))

@Composable
fun Note(text: String) = Soft(text, Modifier.padding(horizontal = 4.dp))

@Composable
fun Button(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) = Box(
    modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(if (enabled) palette.ink else palette.band)
        .clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
    Alignment.Center,
) { Label(text, 16, weight = FontWeight.Medium, color = if (enabled) palette.ground else palette.soft) }

@Composable
fun QuietButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) = Box(
    modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(palette.band)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
    Alignment.Center,
) { Label(text, 16, weight = FontWeight.Medium) }

@Composable
fun TextButton(text: String, onClick: () -> Unit) = Box(
    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(palette.card).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 18.dp),
    Alignment.Center,
) { Label(text, 15, weight = FontWeight.Medium) }

/** A quiet button that asks before it deletes. [what] stands in the question, as in "Delete this night?" */
@Composable
fun DeleteButton(what: String, details: String, modifier: Modifier = Modifier, onDelete: () -> Unit) {
    var asking by remember(details) { mutableStateOf(false) }
    Box(
        modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { asking = true },
        Alignment.CenterStart,
    ) { Label("Delete $what", 15, weight = FontWeight.Medium, color = palette.warn) }
    if (asking) Question("Delete $what?", { asking = false }) {
        Label(details, 16)
        Soft(STAYS_AWAY)
        Button("Delete") { asking = false; onDelete() }
    }
}

const val STAYS_AWAY = "This can't be undone. Only Health deletes it, and does not read it again."

/** A small window over the screen, with "Cancel" at the end. */
@Composable
fun Question(title: String, onCancel: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Dialog(onCancel) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(palette.card).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Label(title, 20, Modifier.semantics { heading() }, FontWeight.SemiBold)
        content()
        Box(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(palette.band).clickable(role = Role.Button, onClick = onCancel).padding(horizontal = 16.dp, vertical = 12.dp),
            Alignment.Center,
        ) { Label("Cancel", 16, weight = FontWeight.Medium) }
    }
}

/** A round button with a sign, read out as [description]. */
@Composable
fun RoundButton(sign: String, description: String, enabled: Boolean = true, onClick: () -> Unit) = Box(
    Modifier.size(48.dp).clip(CircleShape).background(palette.card).clickable(enabled, role = Role.Button, onClick = onClick).clearAndSetSemantics {
        contentDescription = description
        role = Role.Button
        if (enabled) onClick { onClick(); true } else disabled()
    },
    Alignment.Center,
) { Label(sign, 22, color = if (enabled) palette.ink else palette.band) }

@Composable
fun PeriodBar(period: Period, onChoose: (Period) -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(palette.band).padding(3.dp), Arrangement.spacedBy(2.dp),
) {
    for (it in Period.entries) Box(
        Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(9.dp)).background(if (it == period) palette.card else Color.Transparent)
            .selectable(it == period, role = Role.Tab) { onChoose(it) },
        Alignment.Center,
    ) { Label(it.title, 15, weight = if (it == period) FontWeight.SemiBold else FontWeight.Normal) }
}
