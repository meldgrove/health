package io.github.meldgrove.health

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import io.github.meldgrove.health.core.DayCheck
import io.github.meldgrove.health.core.Group
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Period
import io.github.meldgrove.health.core.Tile
import io.github.meldgrove.health.core.Tiles
import io.github.meldgrove.health.core.Trend
import io.github.meldgrove.health.core.Zones
import io.github.meldgrove.health.core.time

/**
 * Two columns. A wide one takes both, and so does a small one without a
 * neighbor. With large text there is one column.
 */
@Composable
fun Grid(wide: List<Boolean>, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val single = LocalDensity.current.fontScale > 1.4f
    Layout(content, modifier) { measurables, constraints ->
        val gap = 10.dp.roundToPx()
        val half = (constraints.maxWidth - gap) / 2
        val places = mutableListOf<Triple<Placeable, Int, Int>>()
        var y = 0
        var i = 0
        while (i < measurables.size) {
            if (i > 0) y += gap
            val pair = !single && !wide[i] && i < measurables.lastIndex && !wide[i + 1]
            val row = measurables.subList(i, if (pair) i + 2 else i + 1)
            val width = if (pair) half else constraints.maxWidth
            val height = row.maxOf { it.maxIntrinsicHeight(width) }
            val placed = row.map { it.measure(Constraints(width, width, height, Constraints.Infinity)) }
            placed.forEachIndexed { column, it -> places += Triple(it, column * (half + gap), y) }
            y += placed.maxOf { it.height }
            i += row.size
        }
        layout(constraints.maxWidth, y) { places.forEach { (it, x, top) -> it.place(x, top) } }
    }
}

/** A tile that follows the finger while the others make room. Places are those on the screen. */
private class Drag(private val onMove: (Measure, Measure) -> Unit) {
    var moved by mutableStateOf<Measure?>(null)
        private set
    private var finger by mutableStateOf(Offset.Zero)
    private var held = Offset.Zero
    private var passed: Measure? = null
    val slots = mutableMapOf<Measure, Rect>()
    val height get() = finger.y

    fun start(measure: Measure, at: Offset) {
        moved = measure
        finger = at
        held = at - (slots[measure]?.topLeft ?: at)
    }

    fun to(at: Offset) {
        finger = at
        settle()
    }

    /** Trades places with the tile under the finger, once until the finger has left it: the two may differ in size. */
    fun settle() {
        val measure = moved ?: return
        val under = slots.entries.find { it.key != measure && finger in it.value }?.key
        if (under != null && under != passed) onMove(measure, under)
        passed = under
    }

    fun end() {
        moved = null
        passed = null
    }

    /** How far the tile is from its place in the grid. It never leaves the sides of the grid, even if it has become wide. */
    fun shift(measure: Measure, slot: Rect): Offset {
        if (measure != moved) return Offset.Zero
        val by = finger - held - slot.topLeft
        return by.copy(x = by.x.coerceIn(minOf(0f, slots.values.minOf { it.left } - slot.left), maxOf(0f, slots.values.maxOf { it.right } - slot.right)))
    }
}

@Composable
fun YourTiles(data: Snapshot, tiles: Tiles, zones: Zones, scroll: ScrollState, page: () -> Rect, onArrange: (Tiles) -> Unit, onOpen: (Measure) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    val above = data.check.differs(DayCheck.MAIN)
    val shown = if (editing) tiles.all else tiles.all.filter { it.measure !in above }

    Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Heading("Your tiles", Modifier.weight(1f))
        Box(Modifier.clip(CircleShape).clickable(role = Role.Button) { editing = !editing }) { Chip(if (editing) "Done" else "Edit", editing) }
    }
    if (!editing) Grid(shown.map { it.wide }) {
        for (tile in shown) key(tile.measure) { TileCard(tile, Modifier.clip(TILE).clickable(role = Role.Button) { onOpen(tile.measure) }) { Content(data, tile, zones) } }
    } else {
        val current by rememberUpdatedState(tiles)
        val arrange by rememberUpdatedState(onArrange)
        val drag = remember { Drag { measure, other -> arrange(current.move(measure, other)) } }
        drag.slots.keys.retainAll(shown.mapTo(mutableSetOf()) { it.measure })
        val edge = with(LocalDensity.current) { 56.dp.toPx() }
        LaunchedEffect(drag.moved) {
            if (drag.moved == null) return@LaunchedEffect
            while (true) {
                withFrameNanos {}
                // Near the edge of the page, it scrolls on.
                val by = when {
                    drag.height < page().top + edge -> -edge / 7
                    drag.height > page().bottom - edge -> edge / 7
                    else -> continue
                }
                if (scroll.scrollBy(by) != 0f) drag.settle()
            }
        }
        Grid(shown.map { it.wide }, Modifier.zIndex(if (drag.moved == null) 0f else 1f)) {
            for (tile in shown) key(tile.measure) { EditTile(data, tile, tile.measure in above, zones, tiles, drag, onArrange) }
        }
    }
    if (editing || shown.isEmpty()) Box(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(TILE).border(1.5.dp, palette.hair, TILE).clickable(role = Role.Button) { adding = true }, Alignment.Center,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Sign.PLUS)
            Label("Add a tile", 15, weight = FontWeight.SemiBold)
        }
    }
    if (adding) AddSheet(data, tiles, onArrange) { adding = false }
}

private val TILE = RoundedCornerShape(24.dp)

@Composable
private fun TileCard(tile: Tile, modifier: Modifier, content: @Composable () -> Unit) = Column(
    modifier.background(palette.card).padding(16.dp).heightIn(min = 104.dp), Arrangement.spacedBy(6.dp),
) {
    Name(tile.measure)
    content()
}

/** What a tile shows below its name. */
@Composable
private fun Content(data: Snapshot, tile: Tile, zones: Zones) {
    val measure = tile.measure
    val value = data.check.value(measure)
    when {
        measure == Measure.HEART_RATE -> {
            val pulse = data.pulse
            if (pulse == null) Missing() else Value(measure.text(pulse.value), size = 26)
            if (tile.wide) PulseChart(data, 84.dp, null)
            Soft(if (pulse == null) data.heartRate.lastOrNull()?.let { "${measure.text(it.value)} at ${clock(it.start, it.offset)} yesterday" } ?: data.last(measure) else "at ${clock(pulse.start, pulse.offset)}", size = 13)
        }
        measure == Measure.ACTIVITIES -> {
            val newest = data.activities.firstOrNull() ?: return Missing("None so far")
            Label(newest.session.title, 24, weight = FontWeight.SemiBold)
            if (newest.heartRate.isNotEmpty()) ZoneBar(zones.times(newest.heartRate, newest.session.end))
            Soft("${day(newest.session, data.today)}, ${time(newest.session.end - newest.session.start)}", size = 13)
        }
        measure == Measure.BLOOD_PRESSURE -> {
            val newest = data.pressure
            if (newest == null) Missing() else Value(newest.text, size = 26)
            if (tile.wide) PressureChart(data, Period.MONTH, 72.dp, null)
            Soft(if (newest == null) data.last(measure) else "at ${clock(newest.time, newest.offset)}", size = 13)
        }
        value == null && measure.lasting && data.check.last(measure) != null -> {
            val (day, last) = data.check.last(measure)!!
            Value(measure.text(last), size = 26)
            if (tile.wide) TrendChart(remember(data) { data.trend(measure, Period.MONTH) }, measure, 72.dp, null)
            Soft("on ${day.format(DAY_MONTH)}", size = 13)
        }
        value == null -> {
            Missing()
            Soft(data.last(measure), size = 13)
        }
        else -> {
            Value(measure.text(value), size = 26)
            val usual = data.check.usual(measure)
            if (tile.wide) {
                if (measure == Measure.STEPS) StepsChart(data, 84.dp, null)
                else TrendChart(remember(data) { data.trend(measure, Period.MONTH) }, measure, 72.dp, null)
            } else if (usual != null) Meter(measure, value, usual)
            val differs = data.differs(measure)
            Label(data.word(measure) ?: data.usually(measure), 13, weight = if (differs) FontWeight.SemiBold else FontWeight.Normal, color = if (differs) palette.warn else palette.soft)
        }
    }
}

@Composable
fun Missing(text: String = "No value today") = Label(text, 17, color = palette.soft)

fun Snapshot.trend(measure: Measure, period: Period) =
    Trend.of(values.getValue(measure), period, today, measure.running, if (measure.tape) 1 else period.days / 4)

/** While editing: what the tile shows, and below it a handle, its size, and a button to remove it. */
@Composable
private fun EditTile(data: Snapshot, tile: Tile, above: Boolean, zones: Zones, tiles: Tiles, drag: Drag, onArrange: (Tiles) -> Unit) {
    val measure = tile.measure
    var slot by remember { mutableStateOf(Rect.Zero) }
    val moving = drag.moved == measure
    Column(
        Modifier.zIndex(if (moving) 1f else 0f)
            .onGloballyPositioned { slot = Rect(it.positionInRoot(), it.size.toSize()); drag.slots[measure] = slot }
            .graphicsLayer { drag.shift(measure, slot).let { translationX = it.x; translationY = it.y } }
            .clip(TILE).background(palette.card).border(if (moving) 2.5.dp else 0.dp, if (moving) palette.ink else palette.card, TILE).padding(8.dp),
    ) {
        Column(Modifier.padding(8.dp), Arrangement.spacedBy(6.dp)) {
            Name(measure)
            Column(Modifier.alpha(.5f), Arrangement.spacedBy(6.dp)) { if (above) Soft("Differs today, so it is shown at the top", size = 13) else Content(data, tile, zones) }
        }
        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(palette.ground), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Handle(measure, tiles, drag, onArrange)
            Box(
                Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Button) { onArrange(tiles.resize(measure)) }
                    .semantics { contentDescription = "Make ${measure.title} ${if (tile.wide) "small" else "wide"}" },
                Alignment.Center,
            ) { Label(if (tile.wide) "Small" else "Wide", 14, weight = FontWeight.SemiBold) }
            IconButton(Sign.MINUS, "Remove ${measure.title}") { onArrange(tiles.remove(measure)) }
        }
    }
}

/** Dragged with a finger, moved with the arrow keys, or with the actions of a screen reader. */
@Composable
private fun Handle(measure: Measure, tiles: Tiles, drag: Drag, onArrange: (Tiles) -> Unit) {
    var place by remember { mutableStateOf<LayoutCoordinates?>(null) }
    fun move(by: Int): Boolean = true.also { onArrange(tiles.move(measure, by)) }
    Box(
        Modifier.size(48.dp).onGloballyPositioned { place = it }.pointerInput(measure) {
            detectDragGestures(
                onDragStart = { at -> place?.takeIf { it.isAttached }?.let { drag.start(measure, it.localToRoot(at)) } },
                onDragEnd = drag::end, onDragCancel = drag::end,
            ) { change, _ ->
                change.consume()
                place?.takeIf { it.isAttached }?.let { drag.to(it.localToRoot(change.position)) }
            }
        }.onKeyEvent {
            if (it.type != KeyEventType.KeyDown) return@onKeyEvent false
            when (it.key) {
                Key.DirectionUp, Key.DirectionLeft -> move(-1)
                Key.DirectionDown, Key.DirectionRight -> move(1)
                else -> false
            }
        }.focusable().semantics {
            contentDescription = "Move ${measure.title}"
            customActions = listOf(CustomAccessibilityAction("Move up") { move(-1) }, CustomAccessibilityAction("Move down") { move(1) })
        },
        Alignment.Center,
    ) { Icon(Sign.HANDLE) }
}

/** Every value in its group. A tap adds it as a tile or takes it away. */
@Composable
private fun AddSheet(data: Snapshot, tiles: Tiles, onArrange: (Tiles) -> Unit, onClose: () -> Unit) = Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
    Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Close", onClick = onClose), Alignment.BottomCenter) {
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(top = 96.dp).clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(palette.ground)
                // A tap between the rows does not close it.
                .pointerInput(Unit) { detectTapGestures {} },
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Heading("Add a tile")
                IconButton(Sign.CLOSE, "Close", onClick = onClose)
            }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding()) {
                for (group in Group.entries) {
                    Label(group.title, 14, Modifier.padding(start = 4.dp, top = 12.dp, bottom = 6.dp), FontWeight.SemiBold, palette.soft)
                    Column(Modifier.clip(RoundedCornerShape(18.dp)).background(palette.card)) {
                        data.shown(group.measures).forEachIndexed { i, measure ->
                            if (i > 0) Hairline()
                            val on = measure in tiles
                            Row(
                                Modifier.fillMaxWidth().toggleable(on, role = Role.Switch) { onArrange(if (on) tiles.remove(measure) else tiles.add(measure)) }.heightIn(min = 52.dp).padding(horizontal = 14.dp),
                                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                            ) {
                                Icon(measure.sign, palette.of(measure))
                                Label(measure.title, 16, Modifier.weight(1f), FontWeight.Medium)
                                Box(Modifier.size(30.dp).clip(CircleShape).background(if (on) palette.steps else palette.band), Alignment.Center) {
                                    Icon(if (on) Sign.CHECK else Sign.PLUS, if (on) palette.card else palette.ink, 18.dp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Adds a value to Today or takes it away. */
@Composable
fun PinButton(measure: Measure, tiles: Tiles, onArrange: (Tiles) -> Unit) {
    val on = measure in tiles
    Row(
        Modifier.heightIn(min = 44.dp).clip(CircleShape).background(if (on) palette.steps.copy(alpha = .14f) else palette.band)
            .toggleable(on, role = Role.Switch) { onArrange(if (on) tiles.remove(measure) else tiles.add(measure)) }.padding(start = 12.dp, end = 15.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
    ) {
        Icon(if (on) Sign.CHECK else Sign.PLUS, size = 17.dp)
        Label(if (on) "On Today" else "Show on Today", 14, weight = FontWeight.SemiBold)
    }
}
