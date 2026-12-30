package io.github.meldgrove.health

import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.meldgrove.health.core.Mailbox
import io.github.meldgrove.health.core.Period

private enum class Tab(val title: String) { TODAY("Today"), TRENDS("Trends"), SLEEP("Sleep"), BODY("Body"), ACTIVITY("Activity") }

class MainActivity : ComponentActivity() {
    private val app get() = application as HealthApp

    /** Whether Android had been asked before and still shows the question. */
    private var asksAgain = false

    private val launcher = registerForActivityResult(RequestMultiplePermissions()) { answers ->
        // After two refusals Android no longer asks, so only the settings help.
        // Health Connect's own page for one app is closed to normal apps.
        if (!asksAgain && answers.isNotEmpty() && answers.none { (permission, allowed) -> allowed || shouldShowRequestPermissionRationale(permission) }) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
    }

    private fun ask(permissions: List<String>) {
        val missing = permissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        asksAgain = missing.any(::shouldShowRequestPermissionRationale)
        launcher.launch(missing.toTypedArray())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.isNavigationBarContrastEnforced = false
        if (savedInstanceState == null) open(intent)
        setContent { Theme { Content() } }
    }

    /** The link of a mailbox. Anyone can make such a link, so nothing happens before the person agrees. */
    private var offered by mutableStateOf<Mailbox?>(null)
    private var sources by mutableStateOf(false)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        open(intent)
    }

    private fun open(intent: Intent) {
        offer(intent.dataString ?: return)
        sources = true
    }

    private fun offer(link: String) {
        offered = Mailbox.parse(link)
        if (offered == null) Toast.makeText(this, "This is not a link for the encrypted copy.", Toast.LENGTH_LONG).show()
    }

    /** Android itself shows that the app reads the clipboard. */
    private fun paste() = offer(getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty())

    /** Also runs after a permission dialog. */
    override fun onResume() {
        super.onResume()
        app.read()
    }

    @Composable
    private fun Content() = Column(Modifier.fillMaxSize().background(palette.ground).statusBarsPadding()) {
        var tab by rememberSaveable { mutableStateOf(Tab.TODAY) }
        var period by rememberSaveable { mutableStateOf(Period.MONTH) }
        BackHandler(sources || tab != Tab.TODAY) { if (sources) sources = false else tab = Tab.TODAY }
        Box(Modifier.weight(1f)) {
            val data = app.snapshot
            if (sources) SourcesScreen(
                app, ::sourceName,
                onAllowHealthConnect = { ask(HealthConnect.Type.entries.map { it.permission } + HealthConnect.HISTORY) },
                onAllowOpenScale = { ask(listOf(OpenScale.PERMISSION)) },
                onAllowBackground = { ask(listOf(HealthConnect.BACKGROUND)) },
                offered = offered, onPaste = ::paste, onAnswer = { yes -> offered?.takeIf { yes }?.let(app::turnSyncOn); offered = null },
                onBack = { sources = false },
            ) else if (data != null) key(tab) {
                when (tab) {
                    Tab.TODAY -> TodayScreen(data, notice(data)) { sources = true }
                    Tab.TRENDS -> TrendsScreen(data, period) { period = it }
                    Tab.SLEEP -> SleepScreen(data, app.store, ::sourceName) { night -> app.delete { delete(night.source, night.sessions) } }
                    Tab.BODY -> BodyScreen(data, app.store, period, ::sourceName, { app.delete { delete(it) } }, { app.delete { delete(it) } }) { period = it }
                    Tab.ACTIVITY -> ActivitiesScreen(data, app.store, app.zones, ::sourceName) { app.delete { delete(it.source, listOf(it.session)) } }
                }
            }
        }
        if (!sources) Tabs(tab) { tab = it }
    }

    /** Why there is nothing to see. Null when all is well. */
    @Composable
    private fun notice(data: Snapshot): String? {
        app.changes.collectAsState().value
        val allowed = HealthConnect.Type.entries.count { app.healthConnect.allowed(it.permission) }
        return when {
            data.empty && app.reading && allowed > 0 -> "Reading your data for the first time. This can take a few minutes."
            data.empty && allowed == 0 -> "Health shows sleep, heart rate, steps, weight and activities from your other apps in one place. Choose what it may read."
            data.empty -> "No data yet. The apps that measure have to write to Health Connect first."
            HealthConnect.Type.entries.any { app.healthConnect.allowed(it.permission) && app.store.progress(it.name)?.error != null } -> "Some data could not be read."
            else -> app.sync.state?.error
        }
    }

    private fun sourceName(source: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(source, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        source
    }
}

/** The five names have to fit side by side, so their text grows by a third at most. */
@Composable
private fun Tabs(chosen: Tab, onChoose: (Tab) -> Unit) = CompositionLocalProvider(
    LocalDensity provides LocalDensity.current.let { Density(it.density, minOf(it.fontScale, 1.3f)) },
) { TabRow(chosen, onChoose) }

@Composable
private fun TabRow(chosen: Tab, onChoose: (Tab) -> Unit) = Row(Modifier.fillMaxWidth().background(palette.card).navigationBarsPadding().padding(6.dp)) {
    for (tab in Tab.entries) Box(
        Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(if (tab == chosen) palette.band else Color.Transparent)
            .selectable(tab == chosen, role = Role.Tab) { onChoose(tab) },
        Alignment.Center,
    ) { Label(tab.title, 13, weight = if (tab == chosen) FontWeight.SemiBold else FontWeight.Normal, color = if (tab == chosen) palette.ink else palette.soft) }
}
