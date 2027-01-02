package io.github.meldgrove.health

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.APPLE
import io.github.meldgrove.health.core.Factor
import io.github.meldgrove.health.core.Finding
import io.github.meldgrove.health.core.Group
import io.github.meldgrove.health.core.Journal
import io.github.meldgrove.health.core.Mailbox
import io.github.meldgrove.health.core.Measure
import io.github.meldgrove.health.core.Outcome
import io.github.meldgrove.health.core.Period
import io.github.meldgrove.health.core.TYPED
import io.github.meldgrove.health.core.ZEPP
import io.github.meldgrove.health.core.sourceText
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class Tab(val title: String, val sign: Sign) { TODAY("Today", Sign.SUN), JOURNAL("Journal", Sign.BOOK), INSIGHTS("Insights", Sign.CHART), DATA("Data", Sign.GRID) }

private const val SETTINGS = "SETTINGS"
private const val SOURCES = "SOURCES"
private const val HEALTH_CONNECT = "HEALTH_CONNECT"
private const val OPENSCALE = "OPENSCALE"
private const val FROM_ZEPP = "FROM_ZEPP"
private const val FROM_APPLE = "FROM_APPLE"
private const val FIRST_SOURCE = "FIRST_SOURCE"
private const val COPY = "COPY"
private val BEFORE_VALUES = setOf(SETTINGS, SOURCES, HEALTH_CONNECT, OPENSCALE, FROM_ZEPP, FROM_APPLE, FIRST_SOURCE, COPY)
private const val PROFILE = "PROFILE"
private const val ASKED = "ASKED"

/** Followed by the day, and what to begin with if something was chosen. */
private const val TYPE = "TYPE"

/** Followed by the morning. */
private const val JOURNAL = "JOURNAL"
private const val QUESTIONS = "QUESTIONS"

/** Followed by the name of the factor and the value to begin with. */
private const val FINDING = "FINDING"

/** Followed by the name of the value. */
private const val CHANGE = "CHANGE"
private const val SIDE_BY_SIDE = "SIDE_BY_SIDE"
private const val ASK = "ASK_ABOUT"

class MainActivity : ComponentActivity() {
    private val app get() = application as HealthApp

    /** Whether Android had been asked before and still shows the question. */
    private var asksAgain = false

    private val launcher = registerForActivityResult(RequestMultiplePermissions()) { answers ->
        // After two refusals Android no longer asks, so only the settings help.
        // Health Connect's own page for one app is closed to normal apps.
        if (!asksAgain && answers.isNotEmpty() && answers.none { (permission, allowed) -> allowed || shouldShowRequestPermissionRationale(permission) }) {
            openSettings()
        }
    }

    private fun openSettings() = startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

    private val picker = registerForActivityResult(OpenDocument()) { uri -> uri?.let(app.zepp::open) }

    private val applePicker = registerForActivityResult(OpenDocument()) { uri -> uri?.let(app.apple::open) }

    private val restorePicker = registerForActivityResult(OpenDocument()) { uri -> uri?.let(app.restore::open) }

    private fun ask(permissions: List<String>) {
        val missing = permissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        asksAgain = missing.any(::shouldShowRequestPermissionRationale)
        launcher.launch(missing.toTypedArray())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.isNavigationBarContrastEnforced = false
        setContent { Theme { Content() } }
    }

    /** Why pasting did not work. */
    private var pasteProblem by mutableStateOf<String?>(null)

    /** Android's own note about the clipboard covers a toast, so a problem is shown on the page. */
    private fun paste() {
        val text = getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        app.offered = Mailbox.find(text)?.let(::Offer)
        pasteProblem = when {
            app.offered != null -> null
            text.isBlank() -> "Nothing is copied on this phone."
            else -> "What is copied on this phone is not the whole link. It starts with ${Mailbox.SCHEME}://pair."
        }
    }

    /** When the app was opened last. After a night, the values on the screen are still those of the day before. */
    private var now by mutableStateOf(LocalDateTime.now())

    /** Also runs after a permission dialog. */
    override fun onResume() {
        super.onResume()
        now = LocalDateTime.now()
        app.read()
    }

    /** Pages are opened on top of a tab: the name of a value, or one of the names above. */
    @Composable
    private fun Content() = Column(Modifier.fillMaxSize().background(palette.ground).statusBarsPadding()) {
        var tab by rememberSaveable { mutableStateOf(Tab.TODAY) }
        var path by rememberSaveable { mutableStateOf("") }
        var period by rememberSaveable { mutableStateOf(Period.MONTH) }
        // The last day that charts show. Null: today, also after midnight. Once all pages are closed it is today again.
        var chosenEnd by rememberSaveable { mutableStateOf<LocalDate?>(null) }
        val states = rememberSaveableStateHolder()
        val page = path.substringAfterLast('/')
        // Going back finds a page as it was left. Opened anew, it starts at the top.
        fun leave() { states.removeState("$tab$path"); path = path.substringBeforeLast('/', "") }
        fun close() { leave(); if (path.isEmpty()) chosenEnd = null }
        fun open(page: String) { path += "/$page" }
        fun open(measure: Measure) = open(measure.name)
        fun type(day: LocalDate, first: Measure? = null) = open("$TYPE:${day.toEpochDay()}:${first?.name.orEmpty()}")
        fun write(morning: LocalDate) = open("$JOURNAL:${morning.toEpochDay()}")
        fun open(finding: Finding, outcome: Outcome) = open("$FINDING:${finding.factor.name}:${outcome.name}")
        val settings = { open(SETTINGS) }
        var adding by rememberSaveable { mutableStateOf(false) }
        fun choose(next: Tab) {
            while (path.isNotEmpty()) close()
            tab = next
        }
        LaunchedEffect(app.offered) {
            if (app.offered != null) {
                // The question must not wait behind the sheet.
                adding = false
                if (page != COPY) open(COPY)
            }
        }
        BackHandler(path.isNotEmpty() || tab != Tab.TODAY) { if (path.isNotEmpty()) close() else tab = Tab.TODAY }
        Box(Modifier.weight(1f)) {
            val data = app.snapshot
            // These work before the values are there.
            if (page in BEFORE_VALUES || data != null) states.SaveableStateProvider("$tab$path") {
                val measure = Measure.entries.find { it.name == page }
                val end = data?.let { minOf(chosenEnd ?: it.today, it.today) } ?: LocalDate.now()
                val move = { day: LocalDate -> chosenEnd = day.takeIf { it != data?.today } }
                when {
                    page == SOURCES -> SourcesScreen(app, { open(HEALTH_CONNECT) }, { open(OPENSCALE) }, { open(FROM_ZEPP) }, { open(FROM_APPLE) }, { open(FIRST_SOURCE) }, ::close)
                    page == HEALTH_CONNECT -> HealthConnectScreen(app, ::sourceName, { ask(HealthConnect.Type.entries.map { it.permission } + HealthConnect.HISTORY) }, ::close)
                    page == OPENSCALE -> OpenScaleScreen(app, ::sourceName, { ask(listOf(OpenScale.PERMISSION)) }, ::close)
                    // Some apps hand over a ZIP without saying that it is one.
                    page == FROM_ZEPP -> ZeppScreen(app, { picker.launch(arrayOf("*/*")) }, ::close)
                    page == FROM_APPLE -> AppleScreen(app, { applePicker.launch(arrayOf("*/*")) }, ::close)
                    page == FIRST_SOURCE -> FirstSourceScreen(app, ::sourceName, ::appName, ::close)
                    page == COPY -> CopyScreen(
                        app,
                        onAllowNetwork = { ask(listOf(Manifest.permission.INTERNET)) },
                        onAllowBackground = { ask(listOf(HealthConnect.BACKGROUND)) },
                        onOpenSettings = ::openSettings,
                        onPickRestore = { restorePicker.launch(arrayOf("*/*")) },
                        offered = app.offered, pasteProblem = pasteProblem, onPaste = ::paste,
                        onAnswer = { yes ->
                            app.offered?.takeIf { yes }?.let {
                                app.turnSyncOn(it.mailbox)
                                if (!app.sync.networkAllowed) ask(listOf(Manifest.permission.INTERNET))
                            }
                            app.offered = null
                            pasteProblem = null
                        },
                        onBack = ::leave,
                    )
                    page == SETTINGS -> SettingsScreen(app, { open(PROFILE) }, { open(SOURCES) }, { open(COPY) }, { open(QUESTIONS) }, { open(ASKED) }, ::close)
                    data == null -> {}
                    page == PROFILE -> ProfileScreen(app, data, ::open, ::close)
                    page.startsWith(JOURNAL) -> JournalScreen(app, data.today, LocalDate.ofEpochDay(page.substringAfter(':').toLong()), { open(QUESTIONS) }, ::close)
                    page == QUESTIONS -> QuestionsScreen(app, ::close) { choose(Tab.TODAY) }
                    page == ASKED -> AskedScreen(app.asked, app.profile.sex, app::ask, ::close)
                    page.startsWith(TYPE) -> page.split(':').let { (_, day, first) ->
                        TypeScreen(data, app, Measure.entries.find { it.name == first }, LocalDate.ofEpochDay(day.toLong()), { open(ASKED) }, ::close)
                    }
                    page.startsWith(FINDING) -> page.split(':').let { (_, name, outcome) ->
                        val factor = Factor.of(name)!!
                        FindingScreen(data, factor, app.insights?.findings?.find { it.factor == factor }, Outcome.valueOf(outcome), ::close)
                    }
                    page.startsWith(CHANGE) -> Measure.valueOf(page.substringAfter(':')).let { of -> ChangeScreen(app.insights?.changes?.find { it.measure == of }, of, ::open, ::close) }
                    page == SIDE_BY_SIDE -> SideBySideScreen(data, app.insights?.marks.orEmpty(), ::close)
                    page == ASK -> AskScreen(app.insights?.findings.orEmpty(), app.kept, app::keep, ::open, { open(QUESTIONS) }, ::close)
                    measure == Measure.SLEEP -> SleepScreen(data, app, end, move, ::sourceName, ::open, ::open, { choose(Tab.INSIGHTS) }, ::close)
                    measure?.group == Group.SCORES -> ScoreScreen(measure, data, app, period, end, { period = it }, move, { leave(); open(it) }, ::open, { open(PROFILE) }, { open(QUESTIONS) }, ::close)
                    measure != null -> MeasureScreen(measure, data, app, period, end, ::sourceName, ::appName, { period = it }, move, { leave(); open(it) }, ::type, ::close)
                    tab == Tab.TODAY -> TodayScreen(data, app, maxOf(now, LocalDateTime.now()), notice(data), settings, ::open, { type(data.today) }, { write(Journal.morning(LocalDateTime.now())) }, { open(QUESTIONS) }, ::open)
                    tab == Tab.JOURNAL -> JournalTab(app, Journal.morning(maxOf(now, LocalDateTime.now())), ::write, { open(QUESTIONS) }, settings)
                    tab == Tab.INSIGHTS -> InsightsScreen(data, app.insights, app.journal.on == true, ::open, { open("$CHANGE:${it.measure.name}") }, { open(SIDE_BY_SIDE) }, app.kept.all.size, { open(ASK) }, { open(QUESTIONS) }, settings)
                    else -> DataScreen(data, app, settings, ::open)
                }
            }
        }
        // The keyboard or the button to save needs the room.
        if (!page.startsWith(TYPE) && !page.startsWith(JOURNAL)) Tabs(tab, ::choose) {
            // Without a journal there is only one thing to add.
            if (app.journal.on == true) adding = true else app.snapshot?.let { type(it.today) }
        }
        val today = app.snapshot?.today
        if (adding && today != null) Sheet("Add", { adding = false }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Way("Journal", "This morning") { adding = false; write(Journal.morning(LocalDateTime.now())) }
                Way("Measurement", "Weight, waist and more") { adding = false; type(today) }
            }
        }
    }

    /** Why there is nothing to see. Null when all is well. */
    @Composable
    private fun notice(data: Snapshot): Notice? {
        val change = app.changes.collectAsState().value
        val types = HealthConnect.Type.entries.filter { app.healthConnect.allowed(it.permission) }.map { it.name }
        val allowed = types.size
        val failed by produceState(false, change) { value = withContext(Dispatchers.IO) { app.store.failed(types) } }
        fun sources(text: String, button: String = "Choose sources") = Notice(text, button, SOURCES)
        return when {
            data.empty && app.reading && allowed > 0 -> sources("Reading your data for the first time. This can take a few minutes.")
            data.empty && allowed == 0 -> sources("Health shows sleep, heart rate, steps, weight and activities from your other apps in one place. Choose what it may read, or type in your own measurements with +.")
            data.empty -> sources("No data yet. The apps that measure have to write to Health Connect first. Your own measurements you can type in with +.")
            failed -> sources("Some data could not be read.", "Open sources")
            else -> app.sync.state?.error?.let { Notice(it, "Open encrypted copy", COPY) }
        }
    }

    private fun sourceName(source: String): String = sourceText(source, appName = ::appName)

    private fun appName(app: String): String = if (app == TYPED) "your own entries" else if (app == ZEPP) "Zepp export" else if (app == APPLE) "Apple Health" else try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(app, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        app
    }
}

@Composable
private fun Tabs(chosen: Tab, onChoose: (Tab) -> Unit, onAdd: () -> Unit) = SideBySideText {
    Column(Modifier.background(palette.card)) {
        Hairline()
        Row(Modifier.fillMaxWidth().navigationBarsPadding().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
            for (tab in Tab.entries) {
                // In the middle, where both thumbs reach it.
                if (tab.ordinal == Tab.entries.size / 2) Box(Modifier.weight(1f), Alignment.Center) {
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).background(palette.ink).clickable(role = Role.Button, onClick = onAdd).semantics { contentDescription = "Add" },
                        Alignment.Center,
                    ) { Icon(Sign.PLUS, palette.card) }
                }
                Column(
                    Modifier.weight(1f).heightIn(min = 60.dp).selectable(tab == chosen, role = Role.Tab) { onChoose(tab) }.padding(vertical = 8.dp),
                    Arrangement.spacedBy(3.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
                ) {
                    val color = if (tab == chosen) palette.ink else palette.soft
                    Icon(tab.sign, color, 22.dp)
                    Label(tab.title, 12, weight = if (tab == chosen) FontWeight.SemiBold else FontWeight.Medium, color = color)
                }
            }
        }
    }
}
