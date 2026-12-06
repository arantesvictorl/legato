package dev.legato.android

import android.app.Application
import android.util.Log
import dev.legato.android.audio.Player
import dev.legato.android.audio.Recorder
import dev.legato.android.data.HistoryRepository
import dev.legato.android.data.Secrets
import dev.legato.android.data.SettingsStore
import dev.legato.android.dictation.DictationController
import dev.legato.core.Settings
import dev.legato.android.engine.ApiEngine
import dev.legato.android.engine.LocalEngine
import dev.legato.android.engine.ModelStore
import dev.legato.android.update.Updater
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient

/**
 * The app's long-lived pieces, built once per process. The settings screens and the
 * accessibility service share them, so both see the same state.
 */
object Graph {
    private var ready = false

    /** Lives as long as the process. A failure in one job is logged and stays in that job. */
    val appScope: CoroutineScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, failure -> Log.e("Legato", "Background work failed", failure) }
    )

    lateinit var app: Application
        private set
    lateinit var http: OkHttpClient
        private set
    lateinit var settings: SettingsStore
        private set
    lateinit var secrets: Secrets
        private set
    lateinit var history: HistoryRepository
        private set
    lateinit var models: ModelStore
        private set
    lateinit var localEngine: LocalEngine
        private set
    lateinit var apiEngine: ApiEngine
        private set
    lateinit var recorder: Recorder
        private set
    lateinit var player: Player
        private set
    lateinit var dictation: DictationController
        private set

    lateinit var updater: Updater
        private set

    /** Builds everything. Safe to call more than once; only the first call does the work. */
    @Synchronized
    fun init(app: Application) {
        if (ready) return
        this.app = app
        http = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
        settings = SettingsStore(File(app.filesDir, "settings.json")) {
            // A first run dictates in the phone's language, not in a fixed one.
            val locales = app.resources.configuration.locales
            Settings(language = Settings.languageFor(List(locales.size()) { locales[it].toLanguageTag() }))
        }
        secrets = Secrets(app)
        history = HistoryRepository(File(app.filesDir, "history"))
        models = ModelStore(app, appScope, http)
        localEngine = LocalEngine(app, models, settings, appScope)
        apiEngine = ApiEngine(app, http)
        recorder = Recorder(app)
        player = Player(appScope)
        dictation = DictationController(
            app, appScope, settings, secrets, history, models, localEngine, apiEngine, recorder,
        )
        updater = Updater(
            app, appScope, http,
            autoCheckEnabled = { settings.current.autoUpdateCheck },
            getLastCheck = { settings.current.lastUpdateCheck },
            setLastCheck = { time -> settings.update { it.copy(lastUpdateCheck = time) } },
        )
        ready = true
    }
}
