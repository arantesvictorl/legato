package dev.legato.android

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import dev.legato.android.ui.components.LocalResumeTick
import dev.legato.android.ui.screens.LegatoRoot
import dev.legato.android.ui.theme.LegatoTheme
import dev.legato.android.update.Updater

/** The settings app: the Mac's settings window as a phone screen. Dictation itself lives in the service. */
class MainActivity : ComponentActivity() {
    // Bumped on every resume, so the screens re-read permissions the user changed elsewhere.
    private var resumes by mutableIntStateOf(0)

    // Bumped when an update notice was tapped; the screens answer by showing the About tab.
    private var updateRequests by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        Graph.init(application)
        // A recreated activity keeps the intent it was started with; only a fresh start counts.
        if (savedInstanceState == null && wantsUpdate(intent)) updateRequests += 1
        setContent {
            LegatoTheme {
                CompositionLocalProvider(LocalResumeTick provides resumes) {
                    LegatoRoot(updateRequests = updateRequests)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (wantsUpdate(intent)) updateRequests += 1
    }

    override fun onResume() {
        super.onResume()
        resumes += 1
        Graph.models.refresh()
        // A download the user asked for stops when Android freezes or ends the process in the
        // background. It carries on from where it was once the app is back.
        Graph.models.resumeWanted()
        Graph.updater.setForeground(true)
        // Throttled by the updater itself, so asking on every resume is cheap.
        Graph.updater.check(force = false)
    }

    override fun onPause() {
        Graph.updater.setForeground(false)
        super.onPause()
    }

    private fun wantsUpdate(intent: Intent?): Boolean =
        intent?.getBooleanExtra(Updater.EXTRA_SHOW_UPDATE, false) == true
}
