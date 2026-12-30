package io.github.meldgrove.health

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.Modifier

/** What Health Connect opens when someone taps the privacy policy of this app. */
class PrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            Theme {
                Box(Modifier.background(palette.ground).safeDrawingPadding()) {
                    Screen {
                        Title("Privacy")
                        Label("Health reads the types you allow and keeps a copy on this phone, so that old values stay when another app deletes them after a while.", 16)
                        Label("It connects to nothing unless you turn on the encrypted copy. Then it sends the data, encrypted, only to the address in the link you accepted. Only your own server can read it. There is no account, no analytics and no crash report.", 16)
                        Label("Uninstalling the app deletes its copy. The data in Health Connect and openScale stays.", 16)
                    }
                }
            }
        }
    }
}
