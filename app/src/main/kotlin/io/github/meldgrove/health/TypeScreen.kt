package io.github.meldgrove.health

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.Asked
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Metric
import io.github.meldgrove.health.core.Rhythm
import io.github.meldgrove.health.core.Sex
import io.github.meldgrove.health.core.Side
import io.github.meldgrove.health.core.Site
import io.github.meldgrove.health.core.TYPED
import io.github.meldgrove.health.core.listed
import java.math.BigDecimal
import java.time.LocalDate

/** What the person has typed for a day. Typed values come before all others, so they are always the ones shown. */
private fun Snapshot.typed(measure: Measure, day: LocalDate): Double? = days.getValue(measure)[day]?.takeIf { it.source == TYPED }?.value

/** 75 instead of 75.0. */
fun plain(value: Double): String = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()

/** Only what was changed: the name of a value and its text. */
private val TEXTS = mapSaver<SnapshotStateMap<String, String>>(
    save = { it.toMap() },
    restore = { saved -> mutableStateMapOf<String, String>().apply { for ((name, text) in saved) put(name, text as String) } },
)

/**
 * Asks for what is due on a day; everything else is behind "More values". An
 * empty field changes nothing, unless there was a value: then it deletes that.
 */
@Composable
fun TypeScreen(data: Snapshot, app: HealthApp, first: Measure?, start: LocalDate, onChoose: () -> Unit, onDone: () -> Unit) {
    // The day itself, so that it stays the same after midnight.
    var on by rememberSaveable { mutableLongStateOf(start.toEpochDay()) }
    val day = LocalDate.ofEpochDay(on)
    val ago = data.today.toEpochDay() - on
    val texts = rememberSaveable(saver = TEXTS) { mutableStateMapOf() }
    var more by rememberSaveable { mutableStateOf(false) }
    var checked by rememberSaveable { mutableStateOf(false) }
    val asked = app.asked

    // What was chosen or is being typed stays in sight, whatever is asked.
    fun shows(measure: Measure) = measure == first || measure.name in texts || data.typed(measure, day) != null
    fun measures(site: Site) = site.measures.filter { it in asked.measures(site) || shows(it) }.sortedBy { it != first }
    val sites = Site.entries.filter { it.suits(app.profile.sex) || it.measures.any(::shows) }
    fun text(measure: Measure) = texts[measure.name] ?: data.typed(measure, day)?.let(::plain) ?: ""
    fun wrong(site: Site, measure: Measure) = text(measure).isNotBlank() && site.parse(text(measure)) == null
    fun move(by: Long) {
        on += by
        // A number goes along to the right day, but never over or away with the value there.
        texts.entries.removeAll { (name, text) -> text.isBlank() || data.typed(Measure.valueOf(name), day.plusDays(by)) != null }
    }
    // Decided once per day, so that nothing jumps while somebody is typing.
    val now = remember(day, asked) {
        sites.filter { site -> asked.due(site, day) { data.newest(it, day) } || site.measures.any(::shows) }.sortedBy { first !in it.measures }
    }
    val rest = sites - now.toSet()
    val shown = if (more) now + rest else now
    val changed = Site.entries.flatMap { site -> site.measures.map { site to it } }.filter { (site, it) ->
        it.name in texts && (wrong(site, it) || site.parse(text(it)) != data.typed(it, day))
    }

    fun save() {
        checked = true
        if (changed.any { (site, it) -> wrong(site, it) }) return
        app.type(day, changed.associate { (site, it) -> it.metric!! to site.parse(text(it)) })
        onDone()
    }

    // "Next" on the keyboard goes from number to number, not to what is between them.
    val fields = remember { Measure.entries.associateWith { FocusRequester() } }
    val order = shown.flatMap(::measures)
    LaunchedEffect(Unit) { order.firstOrNull()?.let { fields.getValue(it).requestFocus() } }
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        Box(Modifier.weight(1f)) {
            Screen {
                PageTitle("Add measurement", "Leave out what you have not measured", onDone)
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    IconButton(Sign.BACK, "Day before", enabled = ago < DAYS_BACK) { move(-1) }
                    Label(if (ago == 0L) "Today" else day.format(LONG_DAY), 15, Modifier.weight(1f), FontWeight.SemiBold, align = TextAlign.Center)
                    IconButton(Sign.NEXT, "Next day", enabled = ago > 0) { move(1) }
                }
                if (shown.isEmpty()) Note("Nothing is due. You can still add a value.")
                for (site in shown) key(site) { SiteCard(site, measures(site), data, day, ::text, { measure, text -> texts[measure.name] = text }, { checked && wrong(site, it) }, fields, order) }
                if (shown.size < sites.size) QuietButton("More values: ${listed(rest.map { it.title.lowercase() })}") { more = true }
                if (shown.any { it != Site.WEIGHT }) Note(EVERY_TAPE)
                if (app.sync.state == null) Note("What you type is only on this phone and is deleted with the app. To keep a copy, turn on the encrypted copy in the settings.")
                Link("Choose what is asked", onChoose)
            }
        }
        Hairline()
        // The field itself can be further up or down.
        val problems = if (checked) changed.filter { (site, it) -> wrong(site, it) }.map { it.second.inText } else emptyList()
        if (problems.isNotEmpty()) Label("Please check: ${listed(problems)}", 14, Modifier.padding(start = 20.dp, top = 10.dp, end = 20.dp), color = palette.warn)
        Button("Save", Modifier.padding(horizontal = 16.dp, vertical = 10.dp), enabled = changed.isNotEmpty(), onClick = ::save)
    }
}

/** As far as the screens look back. */
private const val DAYS_BACK = 2 * 364L

@Composable
private fun SiteCard(
    site: Site, measures: List<Measure>, data: Snapshot, day: LocalDate, text: (Measure) -> String, onText: (Measure, String) -> Unit, wrong: (Measure) -> Boolean, fields: Map<Measure, FocusRequester>, order: List<Measure>,
) = Card {
    // Shown without asking until there is a first value.
    var open by rememberSaveable { mutableStateOf(site.measures.all { data.newest(it) == null }) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (measure in measures) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Label(measure.title, 17, weight = FontWeight.SemiBold)
                    Soft(before(data, measure, day))
                }
                val next = order.getOrNull(order.indexOf(measure) + 1)?.let(fields::getValue)
                NumberField("${measure.title} in ${site.unit}", site.unit, text(measure), wrong(measure), next, Modifier.width(132.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.3f)).focusRequester(fields.getValue(measure)), start = measure to day) { onText(measure, it) }
            }
            if (wrong(measure)) Label("A number from ${site.low} to ${site.high} ${site.unit}, please.", 14, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = palette.warn)
            else if (text(measure).isBlank() && data.typed(measure, day) != null) Label("Saving deletes the value of this day.", 14, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = palette.warn)
        }
    }
    Row(
        Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { open = !open }, Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
    ) {
        Label(if (site == Site.WEIGHT) "How to weigh" else "Where to measure", 15, weight = FontWeight.Medium)
        Icon(if (open) Sign.UP else Sign.DOWN, size = 16.dp)
    }
    if (open) Guide(site, measures)
}

/** The value before this one, so that a typing mistake stands out. */
private fun before(data: Snapshot, measure: Measure, day: LocalDate): String {
    val (last, value) = data.days.getValue(measure).filter { (it, value) -> it < day || it == day && value.source != TYPED }.maxByOrNull { it.key } ?: return "No value before"
    return "Last ${measure.text(value.value)}, " + if (last == data.today) "today" else last.format(DAY_MONTH)
}

/** [start]: when this changes, it begins anew, with all of its text selected. */
@Suppress("DEPRECATION") // Its successor keeps the text itself, but the page owns the texts of all fields.
@Composable
fun NumberField(name: String, unit: String, text: String, wrong: Boolean, next: FocusRequester?, modifier: Modifier, decimal: Boolean = true, start: Any? = null, onText: (String) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    var selection by remember { mutableStateOf(TextRange.Zero) }
    // A new number replaces the one before.
    LaunchedEffect(focused, start) { if (focused) selection = TextRange(0, text.length) }
    val shape = RoundedCornerShape(14.dp)
    BasicTextField(
        TextFieldValue(text, selection), { selection = it.selection; if (it.text != text) onText(it.text) },
        modifier.onFocusChanged { focused = it.isFocused }.semantics { contentDescription = name },
        textStyle = style(22, FontWeight.SemiBold, palette.ink, TextAlign.End), singleLine = true, cursorBrush = SolidColor(palette.ink),
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number, imeAction = if (next == null) ImeAction.Done else ImeAction.Next),
        keyboardActions = KeyboardActions(onNext = { next?.requestFocus() }),
    ) { field ->
        Row(
            Modifier.heightIn(min = 52.dp).background(palette.ground, shape).border(if (wrong || focused) 2.dp else 1.dp, if (wrong) palette.warn else if (focused) palette.ink else palette.hair, shape).padding(horizontal = 12.dp),
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f), Alignment.CenterEnd) { field() }
            if (unit.isNotEmpty()) Soft(unit)
        }
    }
}

/** How often each value is asked for, and which side. */
@Composable
fun AskedScreen(asked: Asked, sex: Sex?, onAsk: (Asked) -> Unit, onBack: () -> Unit) = Screen {
    PageTitle("What is asked", "When you add a measurement", onBack)
    Note("Arms and legs change slowly and a tape is only exact to about 1 cm, so every 4 weeks is enough. All values can be added at any time.")
    for (site in Site.entries.filter { it.suits(sex) }) Card {
        Label(site.title, 17, Modifier.padding(bottom = 10.dp), FontWeight.SemiBold)
        Switch(Rhythm.entries.map { it to it.title }, asked.rhythm(site)) { onAsk(asked.set(site, rhythm = it)) }
        if (site.sides) Box(Modifier.padding(top = 8.dp)) { Switch(Side.entries.map { it to it.title }, asked.side(site)) { onAsk(asked.set(site, side = it)) } }
    }
}

/** What has not been measured for too long. Only what the person has measured before. */
@Composable
fun Overdue(data: Snapshot, asked: Asked, sex: Sex?, onType: () -> Unit) {
    val sites = asked.overdue(data.today, sex, data::newest)
    if (sites.isEmpty()) return
    Card {
        Label("Time to measure: ${listed(sites.map { it.title.lowercase() })}", 16, weight = FontWeight.SemiBold)
        val last = sites.flatMap(asked::measures).mapNotNull(data::newest).min()
        Soft(if (sites.size == 1) "Last measured on ${last.format(DAY_MONTH)}" else "The oldest value is from ${last.format(DAY_MONTH)}")
        Button("Add measurement", Modifier.padding(top = 12.dp), onClick = onType)
    }
}
