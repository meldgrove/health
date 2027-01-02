package io.github.meldgrove.health

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.meldgrove.health.core.Group
import io.github.meldgrove.health.core.Meaning
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Period
import io.github.meldgrove.health.core.StageKind
import io.github.meldgrove.health.core.State
import java.time.LocalDate

/** Each color stands for one thing, the same on every screen. */
@Immutable
class Palette(
    val ground: Color, val card: Color, val ink: Color, val soft: Color, val hair: Color, val band: Color, val warn: Color, val good: Color,
    val sleep: Color, val heart: Color, val steps: Color, val body: Color,
    val awake: Color, val rem: Color, val light: Color, val deep: Color, val zones: List<Color>,
) {
    fun of(measure: Measure) = when (measure) {
        Measure.DEEP -> deep
        Measure.REM -> rem
        Measure.LIGHT -> light
        Measure.AWAKE, Measure.EFFORT -> awake
        Measure.SLEEP_SCORE -> sleep
        else -> when (measure.group) {
            Group.SCORES -> steps
            Group.SLEEP -> sleep
            Group.HEART -> heart
            Group.MOVEMENT -> if (measure == Measure.ACTIVITIES) heart else steps
            Group.BODY -> body
        }
    }

    /** For "Higher than usual". A difference that is neither good nor bad has the color of normal text. */
    fun of(measure: Measure, state: State?) = if (state == null || state == State.USUAL) soft else of(measure.meaning(state))

    fun of(meaning: Meaning) = when (meaning) {
        Meaning.GOOD -> good
        Meaning.BAD -> warn
        Meaning.OPEN -> ink
    }

    fun of(stage: StageKind) = when (stage) {
        StageKind.AWAKE, StageKind.AWAKE_SOMETIME -> awake
        StageKind.REM -> rem
        StageKind.LIGHT -> light
        StageKind.DEEP -> deep
        StageKind.ASLEEP -> sleep
    }
}

private val Day = Palette(
    ground = Color(0xFFF2F1EE), card = Color.White, ink = Color(0xFF191817), soft = Color(0xFF67635D), hair = Color(0xFFE2DFD9), band = Color(0xFFE1E0DD), warn = Color(0xFFA3390A), good = Color(0xFF0A7350),
    sleep = Color(0xFF3E63DD), heart = Color(0xFFDC3E42), steps = Color(0xFF0B8A60), body = Color(0xFF8145B5),
    awake = Color(0xFFDE7A2A), rem = Color(0xFF0E9C8B), light = Color(0xFF7C9CF0), deep = Color(0xFF3E52C9),
    zones = listOf(0xFFA7B0BD, 0xFF5AA9E6, 0xFF3DB57A, 0xFFF0A02E, 0xFFE5484D).map(::Color),
)
private val Dark = Palette(
    ground = Color(0xFF121110), card = Color(0xFF1E1C1A), ink = Color(0xFFF5F2ED), soft = Color(0xFFA39D94), hair = Color(0xFF35322D), band = Color(0xFF2E2B28), warn = Color(0xFFFFB374), good = Color(0xFF5FD6A0),
    sleep = Color(0xFF7C9BFF), heart = Color(0xFFFF7B7E), steps = Color(0xFF3ECF9B), body = Color(0xFFC099EA),
    awake = Color(0xFFE8954A), rem = Color(0xFF25B09D), light = Color(0xFF94ABF8), deep = Color(0xFF5C70EE),
    zones = listOf(0xFF7D8794, 0xFF5AA9E6, 0xFF3DB57A, 0xFFF0A02E, 0xFFFF7073).map(::Color),
)

private val LocalPalette = compositionLocalOf { Day }
val palette: Palette @Composable get() = LocalPalette.current

@Composable
fun Theme(content: @Composable () -> Unit) = CompositionLocalProvider(LocalPalette provides if (isSystemInDarkTheme()) Dark else Day, content)

@Composable
fun Label(
    text: String, size: Int, modifier: Modifier = Modifier, weight: FontWeight = FontWeight.Normal, color: Color = palette.ink, align: TextAlign = TextAlign.Start,
) = BasicText(text, modifier, style(size, weight, color, align))

fun style(size: Int, weight: FontWeight, color: Color, align: TextAlign = TextAlign.Start) =
    TextStyle(
        color = color, fontSize = size.sp, lineHeight = (size * if (size > 24) 1.1 else 1.3).sp, fontWeight = weight, textAlign = align,
        fontFamily = Sans, letterSpacing = if (size > 24) (-.03).em else 0.em,
    )

@OptIn(ExperimentalTextApi::class)
private val Sans = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold).map {
        Font(R.font.instrument_sans, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight)))
    },
)

@Composable
fun Soft(text: String, modifier: Modifier = Modifier, size: Int = 14, align: TextAlign = TextAlign.Start) = Label(text, size, modifier, color = palette.soft, align = align)

/** A name on the left and what it is on the right, or below it if the text is large. */
@Composable
fun Line(name: String, modifier: Modifier = Modifier, size: Int = 15, value: @Composable () -> Unit) =
    FlowRow(modifier.fillMaxWidth(), Arrangement.SpaceBetween, Arrangement.Center, Alignment.CenterVertically) {
        Label(name, size, Modifier.padding(end = 12.dp))
        value()
    }

/** How much of what is needed is there. */
@Composable
fun Progress(share: Float, color: Color, modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(palette.band)) {
    Box(Modifier.fillMaxWidth(share.coerceIn(0f, 1f)).height(8.dp).clip(CircleShape).background(color))
}

/** A value with large digits and small units, such as "7 h 12 min". */
@Composable
fun Value(text: String, modifier: Modifier = Modifier, size: Int = 24, after: String = "") =
    BasicText(units("$text$after", (size * .6f).coerceAtLeast(14f)), modifier, style(size, FontWeight.SemiBold, palette.ink))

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
fun Screen(question: Any? = null, scroll: ScrollState = rememberScrollState(), content: @Composable ColumnScope.() -> Unit) {
    LaunchedEffect(question) { if (question != null) scroll.scrollTo(0) }
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

@Composable
fun Title(title: String, below: String? = null, end: @Composable () -> Unit = {}) = Row(
    Modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp, bottom = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
        Label(title, 30, Modifier.semantics { heading() }, FontWeight.SemiBold)
        if (below != null) Soft(below, size = 15)
    }
    end()
}

/** The top of a page that was opened from another one. */
@Composable
fun PageTitle(title: String, below: String, onBack: () -> Unit) = Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    IconButton(Sign.BACK, "Back", Modifier.offset(x = (-8).dp), onClick = onBack)
    Column(Modifier.weight(1f)) {
        Label(title, 21, Modifier.semantics { heading() }, FontWeight.SemiBold)
        if (below.isNotEmpty()) Soft(below)
    }
}

private val CARD = RoundedCornerShape(24.dp)

@Composable
fun Card(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().clip(CARD).background(palette.card).then(if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)).padding(16.dp),
    content = content,
)

/** For what is missing. */
@Composable
fun DashedCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val color = palette.soft
    Column(
        modifier.fillMaxWidth().drawBehind {
            val line = 1.5.dp.toPx()
            drawRoundRect(
                color, Offset(line / 2, line / 2), Size(size.width - line, size.height - line), CornerRadius(24.dp.toPx()),
                Stroke(line, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))),
            )
        }.padding(16.dp),
        content = content,
    )
}

/** Between the cards of a page. */
@Composable
fun Heading(text: String, modifier: Modifier = Modifier) = Label(text, 19, modifier.semantics { heading() }, FontWeight.SemiBold)

/** A name on the left, a short text on the right. */
@Composable
fun Head(name: String, right: String, modifier: Modifier = Modifier, touch: Touch? = null) = Row(modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Label(name, 16, Modifier.weight(1f), FontWeight.SemiBold)
    // A share of its own, or a long text leaves the name no room when the text is large.
    if (touch?.value != null && right.isNotEmpty()) Chosen(right, touch, Modifier.weight(1.2f), Arrangement.End) else if (right.isNotEmpty()) Soft(right, Modifier.weight(1.2f), align = TextAlign.End)
}

/** What is chosen on a chart, with a cross. A tap on it goes back to everything. */
@Composable
fun Chosen(text: String, touch: Touch, modifier: Modifier = Modifier, side: Arrangement.Horizontal = Arrangement.Start, size: Int = 14) = Row(
    modifier.clickable(onClickLabel = "Choose nothing", role = Role.Button) { touch.value = null }, side, Alignment.CenterVertically,
) {
    Soft(text, Modifier.weight(1f, fill = false).padding(end = 6.dp), size)
    Icon(Sign.CLOSE, palette.soft, 14.dp)
}

@Composable
fun Hairline(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().heightIn(min = 1.dp, max = 1.dp).background(palette.hair))

@Composable
fun Note(text: String) = Soft(text, Modifier.padding(horizontal = 4.dp))

@Composable
fun Button(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) = Box(
    modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(if (enabled) palette.ink else palette.band)
        .clickable(enabled, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
    Alignment.Center,
) { Label(text, 16, weight = FontWeight.Medium, color = if (enabled) palette.ground else palette.soft) }

@Composable
fun QuietButton(text: String, modifier: Modifier = Modifier, warn: Boolean = false, onClick: () -> Unit) = Box(
    modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(palette.band)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
    Alignment.Center,
) { Label(text, 16, weight = FontWeight.Medium, color = if (warn) palette.warn else palette.ink) }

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
        Modifier.fillMaxWidth().clip(CARD).background(palette.card).verticalScroll(rememberScrollState()).padding(16.dp),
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

/** One of several, all visible side by side. */
@Composable
fun <T> Switch(all: List<Pair<T, String>>, chosen: T, onChoose: (T) -> Unit) = SideBySideText {
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(15.dp)).background(palette.band).padding(3.dp).selectableGroup(), Arrangement.spacedBy(2.dp),
    ) {
        for ((it, title) in all) Box(
            // Of five, the longer words need more room on a narrow phone.
            Modifier.weight(if (all.size < 5) 1f else 3f + title.length).fillMaxHeight().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).background(if (it == chosen) palette.card else Color.Transparent)
                .selectable(it == chosen, role = Role.Tab) { onChoose(it) }.padding(horizontal = 2.dp),
            Alignment.Center,
        ) { Label(title, 14, weight = if (it == chosen) FontWeight.SemiBold else FontWeight.Medium, align = TextAlign.Center) }
    }
}

/** For words that have to fit side by side: their text grows by a third at most, or they would break. */
@Composable
fun SideBySideText(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalDensity provides LocalDensity.current.let { Density(it.density, minOf(it.fontScale, 1.3f)) }, content)

@Composable
fun PeriodBar(period: Period, onChoose: (Period) -> Unit) = Switch(Period.entries.map { it to it.title }, period, onChoose)

/**
 * The stretch of time that a chart shows, and arrows to the ones before and after it. [first]: where the values begin,
 * as far as they are read. [older]: there can be others before it that are not read yet. All years have no arrows.
 */
@Composable
fun Stretch(data: Snapshot, period: Period, end: LocalDate, first: LocalDate?, older: Boolean, onEnd: (LocalDate) -> Unit) {
    if (period == Period.ALL) return
    val start = period.start(end)
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        IconButton(Sign.BACK, "${period.title} before", enabled = older || first != null && start > first) { onEnd(if (older) end.minusDays(period.days.toLong()) else period.earlier(end, first!!)) }
        val from = start.format(if (start.year == end.year) DAY_MONTH else DAY_MONTH_YEAR)
        Label("$from to ${if (end == data.today) "today" else end.format(DAY_MONTH_YEAR)}", 15, Modifier.weight(1f), FontWeight.SemiBold, align = TextAlign.Center)
        IconButton(Sign.NEXT, "${period.title} after", enabled = end < data.today) { onEnd(period.later(end, data.today)) }
    }
}

@Composable
fun BackToToday(data: Snapshot, end: LocalDate, onEnd: (LocalDate) -> Unit) {
    if (end != data.today) Box(Modifier.fillMaxWidth(), Alignment.Center) {
        Box(Modifier.clip(CircleShape).clickable(role = Role.Button) { onEnd(data.today) }) { Chip("Back to today", false) }
    }
}

/** A small round button with a text, filled when it is [on]. */
@Composable
fun Chip(text: String, on: Boolean, modifier: Modifier = Modifier, sides: Dp = 14.dp) = Box(
    modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp)).background(if (on) palette.ink else palette.band).padding(horizontal = sides, vertical = 6.dp), Alignment.Center,
) { Label(text, 14, weight = FontWeight.Medium, color = if (on) palette.ground else palette.ink, align = TextAlign.Center) }

/** Text that leads to another page. */
@Composable
fun Link(text: String, onClick: () -> Unit) = Row(
    Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick), Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
) {
    // The sign keeps its place where the text needs two lines.
    Label(text, 15, Modifier.weight(1f, false), FontWeight.SemiBold)
    Icon(Sign.NEXT, size = 16.dp)
}

@Composable
fun IconButton(sign: Sign, description: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) = Box(
    modifier.size(48.dp).clip(CircleShape).clickable(enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = description }, Alignment.Center,
) { Icon(sign, if (enabled) palette.ink else palette.hair, 22.dp) }

/** The name of a value with its sign. */
@Composable
fun Name(measure: Measure, modifier: Modifier = Modifier, title: String = measure.title) = Row(modifier, Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
    Icon(measure.sign, palette.of(measure), 19.dp)
    Label(title, 15, weight = FontWeight.SemiBold)
}

/** Leads to another page. */
@Composable
fun Way(title: String, below: String, onClick: () -> Unit) = Ways(listOf(WayTo(title, below, onClick = onClick)))

/** One of several [Ways]. [warn]: what stands [below] needs the person. */
class WayTo(val title: String, val below: String, val warn: Boolean = false, val onClick: () -> Unit)

/** Lead to other pages, in one card. */
@Composable
fun Ways(ways: List<WayTo>) = Column(Modifier.fillMaxWidth().clip(CARD).background(palette.card)) {
    ways.forEachIndexed { i, way ->
        if (i > 0) Hairline(Modifier.padding(horizontal = 16.dp))
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = way.onClick).heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Label(way.title, 16, weight = FontWeight.SemiBold)
                if (way.below.isNotEmpty()) Label(way.below, 13, color = if (way.warn) palette.warn else palette.soft)
            }
            Icon(Sign.NEXT, size = 18.dp)
        }
    }
}

/** At the top of every tab. */
@Composable
fun SettingsButton(onClick: () -> Unit) = IconButton(Sign.SETTINGS, "Settings", Modifier.background(palette.card, CircleShape), onClick = onClick)

/** Comes up from below, over the page. A tap beside it closes it. */
@Composable
fun Sheet(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
    Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Close", onClick = onClose), Alignment.BottomCenter) {
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(top = 96.dp).clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(palette.ground)
                // A tap between the rows does not close it.
                .pointerInput(Unit) { detectTapGestures {} },
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Heading(title)
                IconButton(Sign.CLOSE, "Close", onClick = onClose)
            }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding(), content = content)
        }
    }
}
