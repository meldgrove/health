package io.github.meldgrove.health

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.HOUR
import io.github.meldgrove.health.core.MINUTE
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Profile
import io.github.meldgrove.health.core.Sex
import io.github.meldgrove.health.core.Side
import io.github.meldgrove.health.core.SleepParts
import io.github.meldgrove.health.core.listed
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val BIRTHDAY: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)

private enum class Entry { BIRTHDAY, HEIGHT }

/** What the app needs to know about the person, asked once. */
@Composable
fun ProfileScreen(app: HealthApp, data: Snapshot, onOpen: (Measure) -> Unit, onBack: () -> Unit) = Screen {
    val profile = app.profile
    var entry by rememberSaveable { mutableStateOf<Entry?>(null) }
    PageTitle("Profile", "You can leave out anything", onBack)
    Card {
        Told("Birthday", profile.birthday?.format(BIRTHDAY)) { entry = Entry.BIRTHDAY }
        Hairline()
        Told("Height", profile.height?.let { "${plain(it)} cm" }) { entry = Entry.HEIGHT }
        Hairline()
        Label("Sex", 16, Modifier.padding(top = 14.dp, bottom = 8.dp))
        Switch(Sex.entries.map { it to it.title } + (null to "Not set"), profile.sex) { app.tell(profile.copy(sex = it)) }
        Soft("For the estimate of body fat: its formula only knows these two. It also decides where the waist is measured for it.", Modifier.padding(top = 8.dp))
    }
    WorkedOut(data, onOpen)
    SleepNeed(app)
    HighestHeartRate(app, data.today)
    Card {
        Label("Medicine that lowers the heart rate", 16, Modifier.padding(bottom = 8.dp))
        Switch(listOf(false to "No", true to "Yes", null to "Not set"), profile.heartMedicine) { app.tell(profile.copy(heartMedicine = it)) }
        Soft("Such as beta blockers. Effort and heart rate zones then say less.", Modifier.padding(top = 8.dp))
    }
    Card {
        Label("Dominant hand", 16, Modifier.padding(bottom = 8.dp))
        Switch(Side.entries.map { it to it.title } + (null to "Not set"), profile.hand) { app.tell(profile.copy(hand = it)) }
        Soft("Explains why one arm is often larger.", Modifier.padding(top = 8.dp))
    }
    Note(if (app.sync.state == null) "All of this stays on this phone." else "All of this is part of the encrypted copy.")
    when (entry) {
        Entry.BIRTHDAY -> BirthdayQuestion(profile.birthday, data.today, { entry = null }) { entry = null; app.tell(profile.copy(birthday = it)) }
        Entry.HEIGHT -> HeightQuestion(profile.height, { entry = null }) { entry = null; app.tell(profile.copy(height = it)) }
        null -> {}
    }
}

/** A tap changes it. */
@Composable
private fun Told(name: String, value: String?, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Change", onClick = onClick).heightIn(min = 52.dp).padding(vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
) {
    Label(name, 16, Modifier.weight(1f))
    if (value == null) Soft("Not set", size = 16) else Label(value, 16, Modifier.weight(1.4f), FontWeight.SemiBold, align = TextAlign.End)
    Icon(Sign.NEXT, size = 18.dp)
}

@Composable
private fun BirthdayQuestion(birthday: LocalDate?, today: LocalDate, onCancel: () -> Unit, onTell: (LocalDate?) -> Unit) = Question("Birthday", onCancel) {
    var day by rememberSaveable { mutableStateOf(birthday?.dayOfMonth?.toString().orEmpty()) }
    var month by rememberSaveable { mutableStateOf(birthday?.monthValue?.toString().orEmpty()) }
    var year by rememberSaveable { mutableStateOf(birthday?.year?.toString().orEmpty()) }
    val (toDay, toMonth, toYear) = remember { List(3) { FocusRequester() } }
    LaunchedEffect(Unit) { toDay.requestFocus() }
    val found = Profile.birthday(day, month, year, today)
    val wrong = found == null && year.length >= 4
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        Part("Day", Modifier.weight(1f)) { NumberField("Day", "", day, wrong, toMonth, Modifier.fillMaxWidth().focusRequester(toDay), false) { day = it } }
        Part("Month", Modifier.weight(1f)) { NumberField("Month", "", month, wrong, toYear, Modifier.fillMaxWidth().focusRequester(toMonth), false) { month = it } }
        Part("Year", Modifier.weight(1.4f)) { NumberField("Year", "", year, wrong, null, Modifier.fillMaxWidth().focusRequester(toYear), false) { year = it } }
    }
    if (wrong) Label("There is no such day, or it is not a birthday.", 14, color = palette.warn)
    Button("Save", enabled = found != null) { onTell(found) }
    if (birthday != null) QuietButton("Delete") { onTell(null) }
}

@Composable
private fun Part(name: String, modifier: Modifier, field: @Composable () -> Unit) = Column(modifier, Arrangement.spacedBy(4.dp)) {
    Soft(name)
    field()
}

@Composable
private fun HeightQuestion(height: Double?, onCancel: () -> Unit, onTell: (Double?) -> Unit) = Question("Height", onCancel) {
    var text by rememberSaveable { mutableStateOf(height?.let(::plain).orEmpty()) }
    val found = Profile.height(text)
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { field.requestFocus() }
    NumberField("Height in cm", "cm", text, found == null && text.length > 2, null, Modifier.fillMaxWidth().focusRequester(field)) { text = it }
    if (found == null && text.length > 2) Label("A number from ${Profile.HEIGHTS.first} to ${Profile.HEIGHTS.last} cm, please.", 14, color = palette.warn)
    Button("Save", enabled = found != null) { onTell(found) }
    if (height != null) QuietButton("Delete") { onTell(null) }
}

/** What the app makes of the height and the tape, or what it still needs for that. */
@Composable
private fun WorkedOut(data: Snapshot, onOpen: (Measure) -> Unit) = Card {
    Heading("Worked out from it")
    Measure.entries.filter { it.fromTape }.forEachIndexed { i, measure ->
        if (i > 0) Hairline()
        val last = data.newest(measure)
        Row(
            Modifier.fillMaxWidth().then(if (last == null) Modifier else Modifier.clickable(role = Role.Button) { onOpen(measure) }).heightIn(min = 60.dp).padding(vertical = 8.dp),
            Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Label(measure.title, 16)
                listOfNotNull(last?.takeIf { it != data.today }?.let { "on ${it.format(DAY_MONTH)}" }, data.needs(measure)).forEach { Soft(it, size = 13) }
            }
            if (last != null) {
                Value(measure.text(data.values.getValue(measure).getValue(last)), size = 19)
                Icon(Sign.NEXT, size = 18.dp)
            }
        }
    }
}

/** Why there is no value, or no newer one. Null if nothing is missing. */
fun Snapshot.needs(measure: Measure): String? {
    val missing = shape.missing(measure)
    return when {
        missing.isNotEmpty() -> (if (newest(measure) == null) "Still needs: " else "For a newer value it needs: ") + listed(missing)
        newest(measure) == null -> "Your numbers do not fit together. Please check them"
        else -> null
    }
}

@Composable
private fun SleepNeed(app: HealthApp) = Card {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Label("Sleep you need", 16, Modifier.weight(1f))
        RoundButton("−", "Less", app.sleepNeed > SleepParts.NEEDS.first) { app.needSleep(app.sleepNeed - 15 * MINUTE) }
        Label("%d:%02d".format(Locale.ENGLISH, app.sleepNeed / HOUR, app.sleepNeed % HOUR / MINUTE), 18, Modifier.widthIn(min = 52.dp), FontWeight.SemiBold, align = TextAlign.Center)
        RoundButton("+", "More", app.sleepNeed < SleepParts.NEEDS.last) { app.needSleep(app.sleepNeed + 15 * MINUTE) }
    }
    Soft("Hours in a night when the ones before were long enough. Counts for the sleep score.", Modifier.padding(top = 4.dp))
}

@Composable
private fun HighestHeartRate(app: HealthApp, today: LocalDate) = Card {
    val highest = app.zones.highest
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Label("Highest heart rate", 16, Modifier.weight(1f))
        RoundButton("−", "Lower") { app.setHighestHeartRate(highest - 1) }
        Label("$highest", 18, Modifier.widthIn(min = 44.dp), FontWeight.SemiBold, align = TextAlign.Center)
        RoundButton("+", "Higher") { app.setHighestHeartRate(highest + 1) }
    }
    Soft("Zones 2 to 5 start at 60, 70, 80 and 90 percent of it. Counts for the effort too.", Modifier.padding(top = 4.dp))
    val usual = app.profile.highestHeartRate(today)
    if (usual != null && usual != highest) {
        Soft("About $usual is usual at your age, but people differ by 10 and more. If you have measured yours, keep that.", Modifier.padding(top = 8.dp, bottom = 10.dp))
        QuietButton("Use $usual") { app.setHighestHeartRate(usual) }
    }
}
