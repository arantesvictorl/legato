package dev.legato.android

import android.app.Application
import android.content.ComponentCallbacks2

class LegatoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Graph.init(this)
        // The process often starts for the bubble alone, without the settings app ever opening.
        Graph.updater.check(force = false)
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // The speech model is by far the largest thing in memory, and it reloads in seconds.
        // Hand it back when the system is about to start killing processes.
        val critical = level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        if (critical && !Graph.dictation.isRecording && Graph.dictation.inFlight.value.isEmpty()) {
            Graph.localEngine.unload()
        }
    }
}
